package com.haloapps.pilot;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The live view: about two pictures a second of the app in front, while the user talks with Halo about it. They stay in the memory of
 * the phone. With each thing the user says, Claude gets the newest one and a strip of what moved before it, all in one conversation.
 * Nothing is taken from apps that are off limits, from lock screens, or while a password box is on the screen.
 */
final class Live implements Runnable {
    private static final long KEEP = 90_000, IDLE = 15 * 60_000, WATCH = 90 * 60_000;
    private static final int LOOKS = 240, SMALL = 300;
    /** `then`: a task to start when it happens; "" when the user only wants to hear of it. `again`: every time, not only once. */
    record Watch(String what, String then, int every, boolean again, String app, String name, long since) { }
    private record Moment(long at, Bitmap small, float moved) { }

    private final PilotService s;
    private final Store store;
    private final Eyes eyes;
    /** Started only for something to watch: then it ends with that. */
    final boolean brief;
    private final ArrayDeque<Moment> moments = new ArrayDeque<>();
    private final ExecutorService side = Executors.newSingleThreadExecutor();
    private volatile boolean off;
    private volatile long used = SystemClock.uptimeMillis();
    private Bitmap now;
    private long nowAt;
    private int window = -1;
    private byte[] kept, last, lookedAt;

    // One conversation with Claude for all tasks while this is on.
    volatile String talk;
    volatile long talked;
    volatile long sent;

    Live(PilotService s, boolean brief) { this.s = s; this.brief = brief; store = new Store(s); eyes = new Eyes(s, store); new Thread(this, "live").start(); }

    boolean on() { return !off; }
    void touch() { used = SystemClock.uptimeMillis(); }

    void end() {
        if (off) return;
        off = true;
        synchronized (this) { moments.clear(); now = null; }
        String a = talk, b = beside;
        talk = beside = null; watch = null;
        side.execute(() -> { for (String t : new String[] {a, b}) if (t != null) try { Helper.post(store, "/end", new JSONObject().put("task", t)); } catch (Helper.Problem | JSONException ignored) { } });
        side.shutdown();
    }

    @Override public void run() {
        String app = "";
        long read = 0;
        int dark = 0, count = 0;
        boolean secret = false;
        while (!off) {
            long at = SystemClock.uptimeMillis();
            boolean good = false;
            try {
                Eyes.Screen r = eyes.who();
                if (r.is == Eyes.Is.LOCKED) { s.main.post(() -> s.endLive("locked")); return; }
                if (r.is == Eyes.Is.FINE) {
                    if (read == 0 || s.changed >= read || !r.app.equals(app)) { read = at; secret = eyes.secret(); }
                    r.secret = secret;
                    Bitmap b = secret ? null : eyes.picture(r);
                    if (b != null) { good = true; see(b, r, at); if (++count == 1) Brain.log("live: sees " + r.app + ", " + b.getWidth() + " by " + b.getHeight()); }
                    // Films and some private pages are kept back by Android itself.
                    if (b == null && !secret && ++dark == 4) Brain.log("live: " + r.app + " gives no picture");
                    if (b != null) dark = 0;
                    if (!r.app.equals(app)) { app = r.app; dark = 0; }
                }
            } catch (RuntimeException e) { Brain.log("live: " + e); }
            if (!good) synchronized (this) { now = null; window = -1; }
            Watch w = watch;
            if (w != null) due(w);
            if (w == null && SystemClock.uptimeMillis() - used > IDLE) { s.main.post(() -> s.endLive("nothing said for a while")); return; }
            boolean calm = SystemClock.uptimeMillis() - movedAt > 3000;
            SystemClock.sleep(Math.max(30, (calm ? 900 : 450) - (SystemClock.uptimeMillis() - at)));
        }
    }

    private volatile long movedAt = SystemClock.uptimeMillis();

    private synchronized void see(Bitmap b, Eyes.Screen r, long at) {
        if (off) return;
        Bitmap tiny = Bitmap.createScaledBitmap(b, 96, 192, true);
        int[] px = new int[96 * 192];
        tiny.getPixels(px, 0, 96, 0, 0, 96, 192);
        byte[] p = Strip.print(px, 96, 192);
        if (Strip.apart(p, last) >= .0015f) movedAt = at;
        last = p;
        float moved = Strip.apart(p, kept);
        if (moved >= .02f) {
            kept = p;
            moments.add(new Moment(at, Bitmap.createScaledBitmap(b, SMALL, Math.max(1, Math.round(SMALL * (float) b.getHeight() / b.getWidth())), true), moved));
            while (moments.size() > 40 || !moments.isEmpty() && at - moments.peek().at > KEEP) moments.poll();
        }
        now = b; nowAt = at; window = r.window;
    }

    /** The screen as it is now: the newest picture when nothing has changed since, else a new one. */
    Bitmap fresh(Eyes.Screen r) {
        synchronized (this) { if (now != null && window == r.window && nowAt > s.changed && SystemClock.uptimeMillis() - nowAt < 1200) return now; }
        return eyes.picture(r);
    }

    /** What moved between then and now, side by side in one picture, with the words for it. Null when nothing did. */
    record Film(Bitmap picture, String words) { }
    synchronized Film film(long from) {
        List<Moment> all = new ArrayList<>(moments);
        long t = SystemClock.uptimeMillis();
        long[] at = new long[all.size()]; float[] moved = new float[all.size()];
        for (int i = 0; i < at.length; i++) { at[i] = all.get(i).at; moved[i] = all.get(i).moved; }
        List<Integer> k = Strip.pick(at, moved, Math.max(from, t - KEEP), t - 250, 5);
        if (k.isEmpty()) return null;
        int high = 0;
        for (int i : k) high = Math.max(high, all.get(i).small.getHeight());
        Bitmap b = Bitmap.createBitmap(k.size() * (SMALL + 10) - 10, high, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFFFF00FF);
        int x = 0;
        for (int i : k) { c.drawBitmap(all.get(i).small, x, 0, null); x += SMALL + 10; }
        return new Film(b, (k.size() == 1 ? "The first picture is a moment from the live view, " : "The first picture shows " + k.size() + " moments from the live view, left to right: ") + Strip.ago(at, k, t) + ".");
    }

    static JSONObject image(Bitmap b) throws JSONException { return new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Eyes.jpeg(b))); }

    // ---- Something to watch for

    private volatile Watch watch;
    private volatile String beside;
    private volatile boolean looking;
    private volatile long next;
    private int looks, failed, gap;
    boolean watches() { return watch != null; }

    void watch(Watch w) {
        looks = failed = 0; gap = w.every * 1000; next = SystemClock.uptimeMillis() + 1500; lookedAt = null;
        watch = w; touch();
        Brain.log("live: watches for " + w.what + " in " + w.app + (w.then.isEmpty() ? "" : ", then " + w.then));
    }

    private void due(Watch w) {
        long t = SystemClock.uptimeMillis();
        if (looking || t < next || s.busy()) return;
        byte[] p;
        synchronized (this) { p = now == null ? null : last; }
        // Only when there is something new to see. That costs nothing while the screen stands still.
        if (p == null || Strip.apart(p, lookedAt) < .0015f && s.changed <= lookedTime) return;
        if (looks >= LOOKS || t - w.since > WATCH) { over(w, "I stopped watching. It has not happened yet.", false); return; }
        looking = true;
        side.execute(() -> { try { look(w, p); } finally { looking = false; } });
    }
    private long lookedTime;

    private void look(Watch w, byte[] p) {
        try {
            Eyes.Screen r = eyes.read();
            if (off || watch != w || r.is != Eyes.Is.FINE || r.secret || !r.app.equals(w.app)) { next = SystemClock.uptimeMillis() + 2000; return; }
            Bitmap b = fresh(r);
            if (b == null) { next = SystemClock.uptimeMillis() + 3000; return; }
            // Pictures fill Claude's memory, so it starts anew now and then.
            if (beside == null || looks % 12 == 0) beside = Helper.post(store, "/begin", Helper.who(s, store, true).put("aside", true)).getString("task");
            Film f = film(lookedTime);
            long at = SystemClock.uptimeMillis();
            JSONArray c = new JSONArray();
            if (f != null) c.put(image(f.picture));
            c.put(image(b));
            c.put(new JSONObject().put("type", "text").put("text", "WATCHING FOR: " + w.what + "\nYou have been watching for " + (at - w.since) / 1000 + " seconds. It is " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ENGLISH).format(new java.util.Date()) + ". " + (f == null ? "The picture shows the screen now." : f.words + " The second one shows the screen now.")
                + "\n<screen>\nApp in front: " + Eyes.clean(r.name, 60) + "\n" + r.words.substring(0, Math.min(3000, r.words.length())) + "\n</screen>"));
            lookedAt = p; lookedTime = at; looks++;
            String text = Helper.post(store, "/step", new JSONObject().put("task", beside).put("content", c)).getString("text");
            if (off || watch != w) return;
            JSONObject a = new JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
            failed = 0;
            boolean seen = a.optBoolean("seen");
            Brain.log("live: look " + looks + " after " + (SystemClock.uptimeMillis() - at) + " ms: " + (seen ? "seen: " + a.optString("say") : "not yet"));
            gap = seen ? w.every * 1000 : Math.min(Math.max(20_000, w.every * 1000), Math.round(gap * 1.2f));
            next = SystemClock.uptimeMillis() + gap;
            if (seen) over(w, Eyes.clean(a.optString("say", "It happened."), 300), true);
        } catch (Helper.Problem | JSONException | RuntimeException e) {
            Brain.log("live: look failed: " + e.getMessage());
            beside = null; next = SystemClock.uptimeMillis() + 4000L * (failed + 1);
            if (++failed >= 4 && !off && watch == w) over(w, "I had to stop watching. " + (e instanceof Helper.Problem ? e.getMessage() : "Claude's answers could not be understood."), false);
        }
    }

    /** It happened, or it is given up. */
    private void over(Watch w, String say, boolean seen) {
        touch();
        if (seen && w.again) { s.main.post(() -> s.seen(say, "")); return; }
        watch = null;
        s.main.post(() -> { s.seen(say, seen ? w.then : ""); if (brief && !s.busy()) s.endLive("nothing left to watch"); });
    }
}
