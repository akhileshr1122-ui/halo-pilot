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

    Brain(PilotService s, Store store, String task) { this.s = s; this.store = store; this.task = task; eyes = new Eyes(s, store); hands = new Hands(s); }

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
    void touched(int device) { if (!stopped && !paused && !asking && !hands.ours(device)) pause("You have control", "Tap to continue"); }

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
            String n = Helper.post(store, "/begin", Helper.who(s)).getString("task");
            name = n;
            if (stopped) { Helper.post(store, "/end", new JSONObject().put("task", n)); return; }
            settle(300);
            loop();
        } catch (Over e) { // The user stopped it.
        } catch (End | Helper.Problem e) { if (!stopped) { log("ended: " + e.getMessage()); s.pill(p -> p.failed(e.getMessage())); }
        } catch (Exception e) { if (!stopped) { Log.e("halo", "task failed", e); s.pill(p -> p.failed("Something went wrong in Halo Pilot. Nothing more was done.")); }
        } finally { stop(); s.finished(this); }
    }

    private void loop() throws End, Helper.Problem, JSONException {
        String result = "TASK: " + task + "\nIt is " + new SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(new Date()) + ".";
        int garbled = 0, stuck = 0;
        for (int step = 1; ; step++) {
            if (held()) result += "\nThe user used the phone in between. The screen may be different now.";
            if (step % STEPS == 0) {
                pause("Still working on it", "Tap to go on, or stop");
                held();
            }
            Eyes.Screen r = look();
            StringBuilder m = new StringBuilder(result).append("\n<screen>\nApp in front: ").append(Eyes.clean(r.name, 60)).append(r.keyboard ? "\nThe keyboard is open.\n" : "\n").append(r.words.isEmpty() ? "(No items could be read here. Use look to get a picture.)\n" : r.words).append("</screen>");
            JSONObject say = new JSONObject().put("task", name);
            if (picture != null) say.put("content", new JSONArray()
                .put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Eyes.jpeg(picture))))
                .put(new JSONObject().put("type", "text").put("text", m.toString())));
            else say.put("content", m.toString());
            long at = SystemClock.uptimeMillis();
            String text = Helper.post(store, "/step", say).getString("text");
            log("step " + step + " after " + (SystemClock.uptimeMillis() - at) + " ms: " + text);
            // The user took over while Claude was thinking: this step was meant for another screen.
            if (held()) { result = "RESULT: Not done, because the user used the phone in between."; picture = null; continue; }
            JSONObject a;
            int from = text.indexOf('{'), to = text.lastIndexOf('}');
            try { a = new JSONObject(text.substring(from, to + 1)); a.getString("do"); garbled = 0; }
            catch (JSONException | IndexOutOfBoundsException e) {
                if (++garbled >= 3) throw new End("Claude's answers could not be understood. Nothing more was done.");
                result = "RESULT: That was not one JSON object with \"do\" and \"say\". Answer again in that form.";
                continue;
            }
            String line = Eyes.clean(a.optString("say"), 600);
            switch (a.getString("do")) {
                case "done" -> { log("done: " + line); s.pill(p -> p.done(line.isEmpty() ? "Done" : line)); return; }
                case "stop" -> throw new End(line.isEmpty() ? "I could not do this." : line);
                case "question" -> { String said = question(line); result = said.isEmpty() ? "RESULT: The user did not answer." : "USER: " + said; picture = null; continue; }
                default -> { }
            }
            s.pill(p -> p.working(line));
            Bitmap before = picture;
            picture = null;
            result = "RESULT: " + act(a, r, before, line);
            log(result);
            stuck = result.startsWith("RESULT: Not done") ? stuck + 1 : 0;
            if (stuck >= 6) throw new End("I got stuck on this screen, so I stopped.");
            settle(a.getString("do").equals("open") ? 900 : 350);
            s.pill(p -> p.thinking(line));
        }
    }

    /** Reads the screen. Waits for the user where only the user may act, and ends the task in apps that are off limits. */
    private Eyes.Screen look() throws End {
        while (true) {
            Eyes.Screen r = eyes.read();
            if (stopped) throw new Over();
            switch (r.is) {
                case BLOCKED -> throw new End(r.name + " is off limits for Halo Pilot. I stopped, and read nothing there.");
                case LOCKED -> throw new End("The phone was locked, so I stopped.");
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
            for (int i = 0; i < 25 && SystemClock.uptimeMillis() - s.changed < 350; i++) Thread.sleep(100);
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
                if (area == null) for (Eyes.Item i : r.items) if (i.scrolls && (area == null || i.box.width() * (long) i.box.height() > area.box.width() * (long) area.box.height())) area = i;
                return hands.scroll(r, area == null ? null : area.node, a.optString("dir", "down")) ? "Scrolled." : "It does not scroll further that way.";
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
        String said = wait(new Pill.Sheet(ask.isEmpty() ? title : ask, where, shown, yes, true));
        if (said == null) { log("refused by the user"); return false; }
        if (!said.isEmpty()) { note = "Not done. The user wants a change first. USER: " + said; return false; }
        // The panel is gone now; the screen under it must still be what the user saw.
        settle(150);
        boolean text = box == null || box.refresh() && Eyes.typed(box).equals(typed);
        if (eyes.who().is != Eyes.Is.FINE || !same.is() || !text) { note = "Not done. The screen changed while the user was asked. Check it and try again."; return false; }
        log("approved: " + kind);
        return true;
    }

    private String question(String q) { String said = wait(new Pill.Sheet(q, "", "", "", false)); return said == null ? "" : said; }

    /** Empty: yes. Null: no. Otherwise what the user wrote. */
    private String wait(Pill.Sheet sheet) {
        String[] got = {null};
        boolean[] in = {false};
        asking = true;
        log("asks: " + sheet.title() + " | " + sheet.where() + " | " + sheet.text());
        s.pill(p -> p.ask(sheet, said -> { synchronized (gate) { got[0] = said; in[0] = true; gate.notifyAll(); } }));
        synchronized (gate) { while (!in[0] && !stopped) try { gate.wait(); } catch (InterruptedException e) { if (stopped) break; } }
        asking = false;
        if (stopped) throw new Over();
        return got[0];
    }
}
