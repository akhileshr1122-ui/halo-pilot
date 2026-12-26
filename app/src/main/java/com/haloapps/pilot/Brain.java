package com.haloapps.pilot;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One task: look at the screen, ask Claude for one step, check it, do it, again. */
final class Brain implements Runnable {
    private static final int STEPS = 40;
    private static final class Over extends RuntimeException { }
    /** Ends the task with something to tell the user. */
    private static final class End extends Exception { End(String say) { super(say); } }

    private final PilotService s;
    private final Store store;
    private final Eyes eyes;
    private final Hands hands;
    private final String task;
    private final Object gate = new Object();
    private volatile boolean stopped, paused, asking;
    private volatile String name;
    private Thread thread;
    // The last picture Claude got, for "point".
    private Bitmap picture;
    private Rect pictured;
    private int picturedWindow;

    private final boolean spoken;

    private volatile boolean blind;
    boolean blind() { return blind; }

    Brain(PilotService s, Store store, String task, boolean spoken, boolean blind) { this.spoken = spoken; this.blind = blind; this.s = s; this.store = store; this.task = task; eyes = new Eyes(s, store); hands = new Hands(s); }

    void start() { thread = new Thread(this, "brain"); thread.start(); }
    boolean running() { return !stopped; }

    void stop() {
        if (stopped) return;
        stopped = true;
        String n = name;
        // This also ends an answer that Claude is still working on.
        if (n != null) new Thread(() -> { try { Helper.post(store, "/end", new JSONObject().put("task", n)); } catch (Helper.Problem | JSONException ignored) { } }).start();
        synchronized (gate) { gate.notifyAll(); }
        if (thread != null) thread.interrupt();
    }

    /** The user touched the screen. */
    void touched(int device) { if (!stopped && !paused && !asking && !blind && !Hands.ours(device)) pause("You have control", "Tap to continue"); }

    void pause(String title, String more) { paused = true; log("paused: " + title); s.pill(p -> p.paused(title, more)); }

    void go() { paused = false; synchronized (gate) { gate.notifyAll(); } }

    /** Waits while paused. True when it was. */
    private boolean held() {
        boolean was = false;
        synchronized (gate) {
            while (paused && !stopped) { was = true; try { gate.wait(); } catch (InterruptedException e) { if (stopped) throw new Over(); } }
        }
        if (stopped) throw new Over();
        return was;
    }

    static void log(String t) { if (BuildConfig.DEBUG) Log.i("halo", t); }

    @Override public void run() {
        try {
            s.pill(p -> p.thinking(null));
            Helper.wake(s, store);
            String n = Helper.post(store, "/begin", Helper.who(s, store)).getString("task");
            name = n;
            if (stopped) { Helper.post(store, "/end", new JSONObject().put("task", n)); return; }
            if (!spoken) settle(300);
            loop();
        } catch (Over e) { // The user stopped it.
        } catch (End | Helper.Problem e) { if (!stopped) { log("ended: " + e.getMessage()); s.pill(p -> p.failed(e.getMessage())); tell(e.getMessage()); }
        } catch (Exception e) { if (!stopped) { Log.e("halo", "task failed", e); s.pill(p -> p.failed("Something went wrong in Halo Pilot. Nothing more was done.")); }
        } finally { stop(); s.finished(this); warm(s, store); }
    }

    private void loop() throws End, Helper.Problem, JSONException {
        String result = (spoken ? "TASK (heard by the phone, so a word may be wrong): " : "TASK: ") + task + "\nIt is " + new SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(new Date()) + ".";
        int garbled = 0, stuck = 0;
        for (int step = 1; ; step++) {
            if (held()) { plan.clear(); result += "\nThe user used the phone in between. The screen may be different now."; }
            if (step % STEPS == 0) {
                pause("Still working on it", "Tap to go on, or stop");
                held();
            }
            Eyes.Screen r = blind ? null : look();
            JSONObject a = blind ? null : next(r);
            // The rest of a plan runs straight away; Claude is only asked again when there is nothing left of it.
            if (a == null) {
                r = blind ? null : seen;
                StringBuilder m = new StringBuilder(result).append(skipped);
                if (blind) m.append("\n(You do not see the screen, and cannot use the phone yet.)");
                else m.append("\n<screen>\nApp in front: ").append(Eyes.clean(r.name, 60)).append(r.keyboard ? "\nThe keyboard is open.\n" : "\n").append(r.words.isEmpty() ? "(No items could be read here. Use look to get a picture.)\n" : r.words).append("</screen>");
                skipped = "";
                JSONObject say = new JSONObject().put("task", name);
                if (picture != null) say.put("content", new JSONArray()
                    .put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Eyes.jpeg(picture))))
                    .put(new JSONObject().put("type", "text").put("text", m.toString())));
                else say.put("content", m.toString());
                long at = SystemClock.uptimeMillis();
                String text = Helper.post(store, "/step", say).getString("text");
                log("step " + step + " after " + (SystemClock.uptimeMillis() - at) + " ms: " + text);
                result = "RESULT:";
                // The user took over while Claude was thinking: this step was meant for another screen.
                if (held()) { result = "RESULT: Not done, because the user used the phone in between."; picture = null; continue; }
                int from = text.indexOf('{'), to = text.lastIndexOf('}');
                try {
                    a = new JSONObject(text.substring(from, to + 1));
                    JSONArray all = a.optJSONArray("steps");
                    if (all != null) { for (int k = 0; k < Math.min(8, all.length()); k++) plan.add(all.getJSONObject(k)); a = plan.poll(); if (a == null) throw new JSONException("empty"); }
                    a.getString("do"); garbled = 0;
                } catch (JSONException | IndexOutOfBoundsException e) {
                    plan.clear();
                    if (++garbled >= 3) throw new End("Claude's answers could not be understood. Nothing more was done.");
                    result = "RESULT: That was not one JSON object with \"do\" and \"say\", or with \"steps\". Answer again in that form.";
                    continue;
                }
                if (blind && !java.util.Set.of("done", "question", "stop", "ignore").contains(a.getString("do"))) {
                    // This needs the phone after all.
                    log("needs the phone");
                    plan.clear();
                    unlock();
                    blind = false;
                    result = "You can see and use the phone now. Go on with the task.";
                    continue;
                }
                if (a.has("find") && !a.has("id") && !place(a, r)) { plan.clear(); result = "RESULT: Not done. There is not exactly one item called \"" + Eyes.clean(a.optString("find"), 60) + "\"."; continue; }
            } else r = seen;
            String line = Eyes.clean(a.optString("say"), 600);
            switch (a.optString("do")) {
                case "done" -> {
                    log("done: " + line);
                    s.pill(p -> p.done(line.isEmpty() ? "Done" : line));
                    WakeService w = WakeService.on;
                    if (spoken && w != null) s.main.post(() -> w.say(line, w::more));
                    return;
                }
                case "ignore" -> { log("ignored"); if (spoken) { s.pill(Pill::hide); return; } throw new End("I did not understand that. Try it in other words."); }
                case "stop" -> throw new End(line.isEmpty() ? "I could not do this." : line);
                case "question" -> { plan.clear(); String said = question(line); result = said.isEmpty() ? "RESULT: The user did not answer." : "USER: " + said; picture = null; continue; }
                default -> { }
            }
            s.pill(p -> p.working(line));
            Bitmap before = picture;
            picture = null;
            String did = act(a, r, before, line);
            log("RESULT: " + did);
            result += (result.endsWith(":") ? " " : "\n" + (line.isEmpty() ? a.optString("do") : line) + ": ") + did;
            if (!did.matches("(Done|Typed|Opened|Scrolled|Waited)\\.")) plan.clear();
            stuck = did.startsWith("Not done") ? stuck + 1 : 0;
            if (stuck >= 6) throw new End("I got stuck on this screen, so I stopped.");
            switch (a.optString("do")) { case "open" -> settle(350); case "type", "look" -> settle(60); case "scroll" -> settle(150); default -> settle(220); }
            if (plan.isEmpty()) s.pill(p -> p.thinking(line));
        }
    }

    // ---- A plan: steps that Claude gave ahead. They name an item by its words, because its number is not known yet.

    private final java.util.ArrayDeque<JSONObject> plan = new java.util.ArrayDeque<>();
    private Eyes.Screen seen;
    private String skipped = "";

    /** The next planned step with its item found on the screen, or null. `seen` is the screen it belongs to. */
    private JSONObject next(Eyes.Screen r) throws End, JSONException {
        seen = r;
        JSONObject a = plan.poll();
        if (a == null) return null;
        for (int i = 0; ; i++) {
            if (ready(a, seen)) return a;
            // A new screen may still be filling up.
            if (i == 8) break;
            try { Thread.sleep(200); } catch (InterruptedException e) { if (stopped) throw new Over(); }
            seen = look();
        }
        skipped = "\nThe planned step \"" + Eyes.clean(a.optString("say"), 60) + "\" and those after it were not done: " + (a.has("if") ? "the screen does not show \"" + Eyes.clean(a.optString("if"), 80) + "\"." : "there is not exactly one item called \"" + Eyes.clean(a.optString("find"), 60) + "\".");
        log("plan ends:" + skipped.replace('\n', ' '));
        plan.clear();
        return null;
    }

    private static boolean ready(JSONObject a, Eyes.Screen r) throws JSONException {
        String d = a.optString("do");
        // Done is only true when the screen shows it. What is still in a text box does not count.
        if (d.equals("done")) { String want = squash(a.optString("if")); if (want.isEmpty()) return false; for (Eyes.Item i : r.items) if (!i.text && squash(i.label).contains(want)) return true; return false; }
        if (d.equals("tap") || d.equals("hold") || d.equals("type")) { a.remove("id"); return place(a, r); }
        return !d.isEmpty() && !d.equals("point") && !a.has("id");
    }

    private static String squash(String t) { return t.toLowerCase(Locale.ROOT).replaceAll("[\\s’'‘]+", " ").trim(); }

    /** Puts the number of the one item with these words in the step. False when there is none, or more than one. */
    private static boolean place(JSONObject a, Eyes.Screen r) throws JSONException {
        String want = squash(a.optString("find"));
        boolean type = a.optString("do").equals("type");
        int same = 0, first = 0, sames = 0, firsts = 0, boxes = 0, box = 0;
        for (int i = 0; i < r.items.size(); i++) {
            Eyes.Item t = r.items.get(i);
            if (t.text && !t.secret) { boxes++; box = i + 1; }
            if (type != t.text || t.label.isEmpty() || want.isEmpty()) continue;
            String is = squash(t.label);
            if (is.equals(want)) { same = i + 1; sames++; } else if (is.split(" · |, ")[0].equals(want)) { first = i + 1; firsts++; }
        }
        int id = sames == 1 ? same : sames == 0 && firsts == 1 ? first : type && boxes == 1 ? box : 0;
        if (id > 0) a.put("id", id);
        return id > 0;
    }

    /** Has one Claude started ahead. Not on the main thread's time. */
    static void warm(android.content.Context c, Store store) {
        if (!store.connected()) return;
        new Thread(() -> { try { Helper.wake(c, store); Helper.post(store, "/ready", Helper.who(c, store)); } catch (Helper.Problem e) { log("not warm: " + e.getMessage()); } }).start();
    }

    /** Waits until the user has unlocked the phone. Without that no app can be used; that is Android's rule. */
    private void unlock() throws End {
        android.app.KeyguardManager k = s.getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager w = s.getSystemService(android.os.PowerManager.class);
        if (!k.isKeyguardLocked() && w.isInteractive()) return;
        boolean was = blind;
        blind = true; // The screen going on or off does not end the task now.
        if (k.isDeviceLocked()) tell("Unlock your phone and I'll carry on");
        s.main.post(() -> WakeService.askUnlock(s));
        try {
            for (int i = 0; i < 300 && (k.isKeyguardLocked() || !w.isInteractive()); i++) Thread.sleep(200);
            if (k.isKeyguardLocked()) throw new End("I need the phone unlocked for that, so I stopped.");
            Thread.sleep(500);
        } catch (InterruptedException e) { if (stopped) throw new Over(); }
        blind = was;
    }

    /** Reads the screen. Waits for the user where only the user may act, and ends the task in apps that are off limits. */
    private Eyes.Screen look() throws End {
        while (true) {
            Eyes.Screen r = eyes.read();
            if (stopped) throw new Over();
            switch (r.is) {
                case BLOCKED -> throw new End(r.name + " is off limits for Halo Pilot. I stopped, and read nothing there.");
                case LOCKED -> { if (!spoken) throw new End("The phone was locked, so I stopped."); unlock(); settle(300); }
                case YOURS -> { pause("This one is yours to answer", "Then tap to continue"); held(); settle(300); }
                case NOTHING -> throw new End("I cannot see this screen, so I stopped.");
                default -> { return r; }
            }
        }
    }

    /** Waits until the screen has been still for a moment. */
    private void settle(int least) {
        try {
            Thread.sleep(least);
            for (int i = 0; i < 40 && SystemClock.uptimeMillis() - s.changed < 180; i++) Thread.sleep(40);
        } catch (InterruptedException e) { if (stopped) throw new Over(); }
    }

    private String act(JSONObject a, Eyes.Screen r, Bitmap seen, String line) throws End {
        // The app in front may have changed while Claude was thinking.
        Eyes.Screen now = eyes.who();
        if (now.is != Eyes.Is.FINE) { look(); return "Not done. The screen changed."; }
        String what = a.optString("do");
        Eyes.Item t = a.has("id") ? r.item(a.optInt("id")) : null;
        if (a.has("id") && t == null) return "Not done. There is no item " + a.optInt("id") + " on the screen.";
        if (t != null && !(t.node.refresh() && t.node.isVisibleToUser() && (t.secret || Eyes.label(t.node).equals(t.label)))) return "Not done. That item has changed or is gone.";
        switch (what) {
            case "open": {
                String no = hands.open(store, a.optString("app"));
                if (no != null && no.startsWith("!")) throw new End(no.substring(1) + " is off limits for Halo Pilot, so I did not open it.");
                return no == null ? "Opened." : no;
            }
            case "tap": case "hold": {
                if (t == null) return "Not done. Say which item, with \"id\".";
                if (t.secret) return "Not done. Password boxes are off limits. Use stop and let the user sign in.";
                Eyes.Item it = t;
                boolean hold = what.equals("hold");
                AccessibilityNodeInfo on = hold ? null : Hands.pressable(t.node);
                String risk = risk(t);
                if (risk.isEmpty() && on != null && !on.equals(t.node)) { on.refresh(); risk = t.text ? Rules.NONE : Rules.risk(Eyes.label(on), id(on), Eyes.button(on), Eyes.onOff(on, 0), t.app); }
                if (risk.isEmpty()) risk = claims(a);
                if (!risk.isEmpty() && !approved(risk, a, r, t.label.isEmpty() ? Rules.idWords(t.id) : t.label, () -> it.node.refresh() && it.node.isVisibleToUser() && Eyes.label(it.node).equals(it.label))) return refused();
                Rect b = new Rect();
                t.node.getBoundsInScreen(b);
                s.pill(p -> p.point(b.centerX(), b.centerY()));
                return hands.press(t.node, hold) ? "Done." : "Android did not take it. Try another way.";
            }
            case "point": {
                if (seen == null || now.window != picturedWindow) return "Not done. Use look first; the picture must be of this screen.";
                float x = pictured.left + (float) a.optDouble("x", -1) * pictured.width() / seen.getWidth(), y = pictured.top + (float) a.optDouble("y", -1) * pictured.height() / seen.getHeight();
                if (!pictured.contains((int) x, (int) y)) return "Not done. That place is outside the picture.";
                Eyes.Item under = null;
                for (Eyes.Item i : r.items) if (i.box.contains((int) x, (int) y) && (i.presses || !i.label.isEmpty() && !i.scrolls) && (under == null || i.box.width() * (long) i.box.height() <= under.box.width() * (long) under.box.height())) under = i;
                if (under != null && under.secret) return "Not done. Password boxes are off limits.";
                // Where nothing says what is there, only the user can tell.
                String risk = under == null ? Rules.OTHER : risk(under);
                if (risk.isEmpty()) risk = claims(a);
                String window = now.app;
                if (!risk.isEmpty()) s.pill(p -> p.mark(Math.round(x), Math.round(y)));
                else s.pill(p -> p.point(Math.round(x), Math.round(y)));
                if (!risk.isEmpty() && !approved(risk, a, r, under == null ? "the place marked with a blue ring" : under.label, () -> eyes.who().app.equals(window))) return refused();
                return hands.touch(x, y, 45) ? "Done." : "Android did not take it.";
            }
            case "type": {
                String text = a.optString("text");
                if (t == null) for (Eyes.Item i : r.items) if (i.text && i.node.isFocused()) t = i;
                if (t == null || !t.text) return "Not done. Say which text box, with \"id\".";
                if (t.secret) return "Not done. Password boxes are off limits. Use stop and let the user sign in.";
                if (text.length() > 4000) return "Not done. The text is too long.";
                return hands.type(t.node, text) ? "Typed." : "The text did not arrive in the box as it should. Look at what is there now.";
            }
            case "enter": {
                if (t == null) for (Eyes.Item i : r.items) if (i.text && i.node.refresh() && i.node.isFocused()) t = i;
                if (t == null) return "Not done. No text box is in use.";
                if (t.secret) return "Not done. Password boxes are off limits.";
                Eyes.Item box = t;
                String risk = claims(a);
                if (risk.isEmpty() && hands.enterAsks(t.node)) risk = Rules.SEND;
                String text = Eyes.typed(t.node);
                if (!risk.isEmpty() && !approved(risk, a, r, "Enter", () -> box.node.refresh() && Eyes.typed(box.node).equals(text))) return refused();
                return hands.enter(t.node) ? "Done." : "Android did not take it. Look for a button instead.";
            }
            case "scroll": {
                Eyes.Item area = t != null && t.scrolls ? t : null;
                String way = a.optString("dir", "down");
                if (area == null && !way.equals("up") && !way.equals("down")) for (Eyes.Item i : r.items) if (i.scrolls && (area == null || i.box.width() * (long) i.box.height() > area.box.width() * (long) area.box.height())) area = i;
                return hands.scroll(r, area == null ? null : area.node, way) ? "Scrolled." : "It does not scroll further that way.";
            }
            case "back": return s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) ? "Done." : "Android did not take it.";
            case "home": return s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ? "Done." : "Android did not take it.";
            case "wait": settle(1500); return "Waited.";
            case "look": {
                picture = eyes.picture(r);
                if (picture == null) return r.secret ? "No picture is taken while a password box is on the screen." : "This app does not allow pictures of its screen.";
                pictured = r.box; picturedWindow = r.window;
                return "Here is the picture, " + picture.getWidth() + " by " + picture.getHeight() + " pixels.";
            }
            default: return "Not done. \"" + Eyes.clean(what, 30) + "\" is not a step.";
        }
    }

    private String note = "";
    private String refused() { String n = note; note = ""; return n.isEmpty() ? "The user said no. Do not try this again; use stop or ask what to do instead." : n; }

    private static String id(AccessibilityNodeInfo n) { return n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName(); }
    private static String risk(Eyes.Item t) { return t.text ? Rules.NONE : Rules.risk(t.label, t.id, t.button, t.onOff, t.app); }
    /** Claude can only add a question, never take one away. */
    private static String claims(JSONObject a) { String c = a.optString("risk").toLowerCase(Locale.ROOT); return c.isEmpty() || c.equals("none") || c.equals("null") ? Rules.NONE : c.equals(Rules.SEND) || c.equals(Rules.PAY) || c.equals(Rules.DELETE) || c.equals(Rules.SETTINGS) ? c : Rules.OTHER; }

    private interface Same { boolean is(); }

    /** Shows the real text from the screen and waits for the user's yes. Then checks that nothing changed meanwhile. */
    private boolean approved(String kind, JSONObject a, Eyes.Screen r, String presses, Same same) {
        String typed = "";
        AccessibilityNodeInfo box = null;
        for (Eyes.Item i : r.items) if (i.text && !i.secret && i.node.refresh()) { String in = Eyes.typed(i.node); if (in.trim().length() > typed.trim().length()) { typed = in; box = i.node; } }
        String title = switch (kind) { case Rules.SEND -> "Send this?"; case Rules.PAY -> "Pay or order this?"; case Rules.DELETE -> "Delete this?"; case Rules.SETTINGS -> "Change this?"; default -> "Tap here?"; };
        String ask = Eyes.clean(a.optString("ask"), 90), yes = switch (kind) { case Rules.SEND -> "Send"; case Rules.PAY -> "Yes, go ahead"; case Rules.DELETE -> "Delete"; default -> "Yes"; };
        String shown = typed.trim();
        String where = "In " + r.name + ", by pressing " + (presses.equals("Enter") || presses.startsWith("the place") ? presses : "“" + Eyes.clean(presses, 80) + "”");
        String said = wait(new Pill.Sheet(ask.isEmpty() ? title : ask, where, shown, yes, true), kind);
        if (said == null) { log("refused by the user"); return false; }
        if (!said.isEmpty()) { note = "Not done. The user wants a change first. USER: " + said; return false; }
        // The panel is gone now; the screen under it must still be what the user saw.
        settle(150);
        boolean text = box == null || box.refresh() && Eyes.typed(box).equals(typed);
        if (eyes.who().is != Eyes.Is.FINE || !same.is() || !text) { note = "Not done. The screen changed while the user was asked. Check it and try again."; return false; }
        log("approved: " + kind);
        return true;
    }

    private String question(String q) { String said = wait(new Pill.Sheet(q, "", "", "", false), Rules.NONE); return said == null ? "" : said; }

    private void tell(String text) { WakeService w = WakeService.on; if (spoken && w != null) s.main.post(() -> w.say(text, () -> { })); }

    /** Asks aloud and takes the answer from the user's voice. Paying, deleting and settings still need a tap. */
    private void aloud(Pill.Sheet q, String kind) {
        WakeService w = WakeService.on;
        if (!spoken || w == null) return;
        String text = q.title() + (q.text().isEmpty() || q.text().length() > 160 ? "" : " " + q.text());
        if (q.risky() && !kind.equals(Rules.SEND)) { s.main.post(() -> w.say(text + " Please tap your answer.", () -> { })); return; }
        s.main.post(() -> w.ask(text, said -> {
            if (!q.risky()) { w.answered(); s.pill(p -> p.answer(said)); return; }
            switch (Voice.answer(said)) {
                case YES -> { w.answered(); log("yes by voice"); s.pill(p -> p.answer("")); }
                case NO -> { w.answered(); log("no by voice"); s.pill(p -> p.answer(null)); }
                case CHANGE -> { w.answered(); s.pill(p -> p.answer(said)); }
                default -> log("not an answer: " + said);
            }
        }));
    }

    /** Empty: yes. Null: no. Otherwise what the user wrote. */
    private String wait(Pill.Sheet sheet, String kind) {
        String[] got = {null};
        boolean[] in = {false};
        asking = true;
        log("asks: " + sheet.title() + " | " + sheet.where() + " | " + sheet.text());
        s.pill(p -> p.ask(sheet, said -> { synchronized (gate) { got[0] = said; in[0] = true; gate.notifyAll(); } }));
        aloud(sheet, kind);
        synchronized (gate) { while (!in[0] && !stopped) try { gate.wait(); } catch (InterruptedException e) { if (stopped) break; } }
        asking = false;
        WakeService w = WakeService.on;
        if (w != null) s.main.post(() -> { w.answered(); w.quietNow(); });
        if (stopped) throw new Over();
        return got[0];
    }
}
