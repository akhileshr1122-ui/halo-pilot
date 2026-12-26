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
    volatile long changed;
    private Pill pill;
    private volatile Brain brain;
    private final BroadcastReceiver dark = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { stop(); } };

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
        stop();
        unregisterReceiver(dark);
    }

    @Override public void onInterrupt() { }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        // Our own moving panel is not a change of the screen.
        if (brain != null && !getPackageName().contentEquals(e.getPackageName() == null ? "" : e.getPackageName())) changed = SystemClock.uptimeMillis();
    }

    /** On the main thread. */
    void start(String task) {
        Brain old = brain;
        if (old != null) old.stop();
        changed = SystemClock.uptimeMillis();
        Brain.log("task: " + task);
        brain = new Brain(this, new Store(this), task);
        brain.start();
    }

    void stop() {
        Brain b = brain;
        if (b != null) { b.stop(); Brain.log("stopped"); }
        brain = null;
        main.post(pill::hide);
    }

    void finished(Brain b) { main.post(() -> { if (brain == b) brain = null; }); }

    void touched(int device) { Brain b = brain; if (b != null) b.touched(device); }
    void go() { Brain b = brain; if (b != null) { pill.thinking("Carrying on"); b.go(); } }
    /** Closes what is left of the last task. */
    void tidy() { if (!busy()) pill.hide(); }
    boolean busy() { Brain b = brain; return b != null && b.running(); }

    /** Changes the panel, from any thread. A task that was stopped no longer may. */
    void pill(Consumer<Pill> does) { Brain by = brain; main.post(() -> { if (by != null && by == brain) does.accept(pill); }); }

    /** Lets our own touches pass through the panel. */
    void through(boolean is) { main.post(() -> pill.through(is)); }
}
