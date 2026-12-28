package com.haloapps.pilot;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import java.util.function.Consumer;

/** Android's door to the screen. It does nothing until the user starts a task. */
public final class PilotService extends AccessibilityService {
    static volatile PilotService on;
    final Handler main = new Handler(Looper.getMainLooper());
    volatile long changed, scrolled;
    private Pill pill;
    private volatile Brain brain;
    private final BroadcastReceiver dark = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { Brain b = brain; endLive("the screen went dark"); if (b == null || !b.blind()) stop(); } };

    @Override protected void onServiceConnected() {
        pill = new Pill(this);
        on = this;
        registerReceiver(dark, new IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED);
        Brain.log("ready");
    }

    @Override public boolean onUnbind(Intent i) { close(); return super.onUnbind(i); }
    @Override public void onDestroy() { close(); super.onDestroy(); }

    private void close() {
        if (on != this) return;
        on = null;
        endLive("off");
        stop();
        unregisterReceiver(dark);
    }

    @Override public void onInterrupt() { }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        // Our own moving panel is not a change of the screen.
        if (watching && e.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED && !getPackageName().contentEquals(e.getPackageName() == null ? "" : e.getPackageName())) scrolled = SystemClock.uptimeMillis();
        if ((brain != null || watching || live != null) && !getPackageName().contentEquals(e.getPackageName() == null ? "" : e.getPackageName())) changed = SystemClock.uptimeMillis();
    }

    /** On the main thread. */
    void start(String task) { start(task, false); }

    /** `free`: the user speaks, so questions may be answered and results told aloud. */
    void start(String task, boolean free) { start(task, free, false); }

    /** `blind`: Claude first gets only the words, not the screen. For questions, and while the phone is locked. */
    void start(String task, boolean free, boolean blind) { start(task, free, blind, false); }

    /** `unsure`: said without the name, maybe to someone else. Then nothing shows until Claude has found it is meant for Halo. */
    void start(String task, boolean free, boolean blind, boolean unsure) {
        Brain old = brain;
        if (old != null) old.stop();
        changed = SystemClock.uptimeMillis();
        Brain.log("task: " + task);
        brain = new Brain(this, new Store(this), task, free, blind, unsure);
        if (live != null) live.touch();
        pill.calm = free;
        brain.start();
    }

    // ---- Live view

    private volatile Live live;
    Live live() { Live l = live; return l != null && l.on() ? l : null; }

    /** On the main thread. */
    void goLive(boolean brief) {
        if (live() != null) { live.touch(); return; }
        Brain.log("live: on");
        changed = SystemClock.uptimeMillis();
        live = new Live(this, brief);
        WakeService w = WakeService.on;
        if (w != null) w.stay();
        if (!busy()) pill.orb();
        if (MainActivity.seen != null) MainActivity.seen.run();
    }

    void endLive(String why) {
        Live l = live;
        if (l == null) return;
        live = null;
        l.end();
        Brain.log("live: off, " + why);
        main.post(() -> { if (live != null) return; WakeService w = WakeService.on; if (w != null) { w.named(); if (!busy()) w.end(); } pill.unlive(); if (MainActivity.seen != null) MainActivity.seen.run(); });
    }

    void watch(Live.Watch w) { if (live() == null) goLive(true); live.watch(w); pill.awake(); }

    /** What it watched for has happened. */
    void seen(String say, String then) {
        WakeService w = WakeService.on;
        if (!then.isEmpty() && !busy()) { start(then, true, false); return; }
        pill.calm = true;
        if (!busy()) pill.done(say);
        if (w != null) w.say(say, w::more);
    }

    /** The user says something while Halo works. */
    void steer(String words) { Brain b = brain; if (b == null || !b.steer(words)) start(words, true, false); }

    void stop() {
        Brain b = brain;
        if (b != null) { b.stop(); Brain.log("stopped"); }
        brain = null;
        WakeService w = WakeService.on;
        if (w != null) w.answered();
        main.post(pill::hide);
    }

    void finished(Brain b) { main.post(() -> { if (brain == b) brain = null; }); }

    // ---- Hands-free

    private final java.util.concurrent.ExecutorService side = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** What the ear hears right now. */
    void hearing(String text, float loud) { if (!busy()) { pill.calm = true; pill.hearing(text, loud); } }
    void anythingElse() { if (!pill.asks()) hearing("Anything else?", 0); }
    void unhear() { if (!busy() && pill.hears()) pill.hide(); }
    void orb() { if (!busy() && !pill.asks()) pill.orb(); }
    void brief(String text) { pill.calm = true; pill.done(text); }
    void ask(Pill.Sheet q, Consumer<String> out) { pill.calm = true; pill.ask(q, out); }
    void unask() { pill.hide(); }
    private volatile boolean watching;
    void tell(String text) { pill.calm = true; pill.failed(text); }

    /** Whether an app that shows photos is in front. */
    boolean gallery() {
        try { Eyes.Screen r = new Eyes(this, new Store(this)).who(); return r.is == Eyes.Is.FINE && r.app.matches("(?i).*(?:gallery|photos|album|myfiles|files|whatsapp|instagram|facebook|snapchat|telegram|messag|chrome|browser|pinterest|image|com\\.haloapps\\.(?:forever|duet)).*"); }
        catch (RuntimeException e) { return false; }
    }
    /** Cuts the photo out of a picture of the screen: bars and plain edges go. Gives the file, or null when there is no photo. */
    private String photo(android.graphics.Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] c = Look.busy(px, w, h);
        if (c == null) return null;
        java.io.File f = new java.io.File(getCacheDir(), "screen.png");
        try (java.io.OutputStream o = new java.io.FileOutputStream(f)) { android.graphics.Bitmap.createBitmap(b, c[0], c[1], c[2] - c[0], c[3] - c[1]).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); return f.getPath(); }
        catch (java.io.IOException e) { return null; }
    }
    /** Paints the photo that is on the screen. */
    void paint(String idea) {
        pill.hide();
        side.execute(() -> {
            SystemClock.sleep(350);
            Eyes eyes = new Eyes(this, new Store(this));
            Eyes.Screen r = eyes.who();
            android.graphics.Bitmap b = r.is == Eyes.Is.FINE ? eyes.whole(r) : null;
            String file = b == null ? null : photo(b);
            Brain.log("paints " + (file == null ? "from the camera" : "what is on the screen"));
            android.content.Intent i = new android.content.Intent(this, PaintActivity.class).putExtra("idea", idea).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            if (file != null) i.putExtra("photo", file);
            main.post(() -> startActivity(i));
        });
    }

    boolean hasApp(String name) { return new Hands(this).find(name, 3).size() == 1; }

    /** The small things the phone does by itself. The same apps stay off limits. */
    void quick(Voice.Quick q) {
        long at = SystemClock.uptimeMillis();
        pill.calm = true;
        WakeService w = WakeService.on;
        side.execute(() -> {
            Store store = new Store(this);
            Hands hands = new Hands(this);
            Eyes eyes = new Eyes(this, store);
            String say, no = null;
            boolean ok = true;
            if (q.what().equals("open")) { no = hands.open(store, q.name()); ok = no == null; say = "Opened " + q.name(); if (no != null && no.startsWith("!")) no = no.substring(1) + " is off limits for Halo Pilot."; }
            else if (q.what().equals("home")) { ok = performGlobalAction(GLOBAL_ACTION_HOME); say = "Home"; }
            else {
                Eyes.Screen r = eyes.who();
                if (r.is != Eyes.Is.FINE) { ok = false; no = "I leave this screen to you."; say = ""; }
                else if (q.what().equals("back")) { ok = performGlobalAction(GLOBAL_ACTION_BACK); say = "Back"; }
                else {
                    watching = true;
                    scrolled = 0;
                    long from = SystemClock.uptimeMillis();
                    ok = hands.swipe(r.box, q.what().equals("down"));
                    for (int i = 0; i < 10 && scrolled < from; i++) SystemClock.sleep(50);
                    if (scrolled < from) {
                        // Nothing moved under the thumb. Some lists only follow the other way.
                        r = eyes.read();
                        Eyes.Item area = null;
                        for (Eyes.Item i : r.items) if (i.scrolls && (area == null || i.box.width() * (long) i.box.height() > area.box.width() * (long) area.box.height())) area = i;
                        // Pages in a browser move without telling. Then the thumb has done it.
                        ok = area == null ? changed >= from : hands.scroll(r, area.node, q.what());
                    }
                    watching = false;
                    say = "Scrolled " + q.what(); no = "It does not scroll further.";
                }
            }
            String text = ok ? say : no == null ? "Android did not take it." : no;
            Brain.log("quick: " + q.what() + " " + q.name() + ": " + text + " after " + (SystemClock.uptimeMillis() - at) + " ms");
            boolean good = ok;
            main.post(() -> { if (busy()) return; if (good) { pill.brief(text); if (w != null) w.more(); } else { pill.failed(text); if (w != null) w.say(text, w::more); } });
        });
    }

    void touched(int device) {
        Brain b = brain;
        if (b != null && b.running()) { b.touched(device); return; }
        if (Hands.ours(device)) return;
        // With the live view on the user goes on using the phone, and Halo stays.
        if (live() != null) { pill.outside(); return; }
        WakeService w = WakeService.on;
        if (w != null) w.end();
        pill.outside();
    }
    void go() { Brain b = brain; if (b != null) { pill.thinking("Carrying on"); b.go(); } }
    /** The user closed the capsule. */
    void dismiss() { WakeService w = WakeService.on; if (w != null) { w.quietNow(); w.end(); } pill.hide(); }
    /** Closes what is left of the last task. */
    void tidy() { if (!busy()) pill.hide(); }
    boolean busy() { Brain b = brain; return b != null && b.running(); }

    /** Changes the panel, from any thread. A task that was stopped no longer may. */
    void pill(Consumer<Pill> does) { Brain by = brain; main.post(() -> { if (by != null && by == brain && !by.hushed()) does.accept(pill); }); }

    /** Lets our own touches pass through the panel. */
    void through(boolean is) { main.post(() -> pill.through(is)); }
}
