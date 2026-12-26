package com.haloapps.pilot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.InputMethod;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.inputmethod.EditorInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Presses, types and scrolls. Every method says whether the phone took it. Parts of this follow Joyride (MIT, see LICENSE-joyride). */
final class Hands {
    private final PilotService s;
    private static volatile long busyUntil;

    Hands(PilotService s) { this.s = s; }

    private static volatile long pressed = -10_000;

    /**
     * Whether a touch on the screen was ours and not the user's. After an app presses something, Android itself tells every
     * floating window that it was touched outside. That message comes from no touch screen: its device is 0.
     */
    static boolean ours(int device) {
        if (SystemClock.uptimeMillis() < busyUntil) return true;
        if (device != 0 || SystemClock.uptimeMillis() - pressed > 4000) return false;
        pressed = -10_000;
        return true;
    }

    static boolean click(AccessibilityNodeInfo n, int action) { pressed = SystemClock.uptimeMillis(); return n.performAction(action); }

    /** The item itself, or what around it takes presses. */
    static AccessibilityNodeInfo pressable(AccessibilityNodeInfo n) {
        for (AccessibilityNodeInfo x = n; x != null; x = x.getParent()) if (x.isClickable() || x.isEditable()) return x;
        return null;
    }

    boolean press(AccessibilityNodeInfo n, boolean hold) {
        AccessibilityNodeInfo on = hold ? n : pressable(n);
        // Pressing the item itself cannot land on something that moved in front of it.
        if (on != null && on.isEnabled() && click(on, hold ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK)) return true;
        if (on != null) return false;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        return touch(b.exactCenterX(), b.exactCenterY(), hold ? 650 : 45);
    }

    boolean touch(float x, float y, int ms) { Path p = new Path(); p.moveTo(x, y); return stroke(p, ms); }

    private boolean stroke(Path p, int ms) {
        busyUntil = SystemClock.uptimeMillis() + ms + 1500;
        s.through(true);
        boolean[] ok = {false};
        CountDownLatch wait = new CountDownLatch(1);
        try {
            Thread.sleep(60);
            boolean took = s.dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { ok[0] = true; wait.countDown(); }
                @Override public void onCancelled(GestureDescription g) { wait.countDown(); }
            }, s.main);
            if (took) wait.await(ms + 1000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        s.through(false);
        busyUntil = SystemClock.uptimeMillis() + 250;
        return ok[0];
    }

    /** Puts the text in the box in place of what was there. */
    boolean type(AccessibilityNodeInfo n, String text) {
        if (!n.isFocused() && !n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) click(n, AccessibilityNodeInfo.ACTION_CLICK);
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b) && holds(n, text)) return true;
        // Some boxes only take text from a keyboard.
        click(n, AccessibilityNodeInfo.ACTION_CLICK);
        for (int i = 0; i < 10; i++) {
            SystemClock.sleep(150);
            InputMethod m = s.getInputMethod();
            EditorInfo info = m == null ? null : m.getCurrentInputEditorInfo();
            if (info == null || !m.getCurrentInputStarted() || m.getCurrentInputConnection() == null) continue;
            if (Rules.secret(info.inputType) || !String.valueOf(n.getPackageName()).equals(info.packageName)) return false;
            m.getCurrentInputConnection().performContextMenuAction(android.R.id.selectAll);
            m.getCurrentInputConnection().commitText(text.replaceAll("\\s*\\n\\s*", " "), 1, null);
            return holds(n, text);
        }
        return false;
    }

    private static boolean holds(AccessibilityNodeInfo n, String text) {
        String want = text.replaceAll("\\s+", "");
        for (int i = 0; i < 8; i++) {
            SystemClock.sleep(80);
            if (n.refresh() && Eyes.typed(n).replaceAll("\\s+", "").equals(want)) return true;
        }
        return false;
    }

    /** Whether Enter would do more than search or move on. True when that is not known. */
    boolean enterAsks(AccessibilityNodeInfo n) {
        InputMethod m = s.getInputMethod();
        EditorInfo i = m == null ? null : m.getCurrentInputEditorInfo();
        if (i == null || !m.getCurrentInputStarted() || !String.valueOf(n.getPackageName()).equals(i.packageName)) return true;
        return (i.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 || Rules.enterAsks(i.imeOptions & EditorInfo.IME_MASK_ACTION, i.inputType);
    }

    boolean enter(AccessibilityNodeInfo n) { return n.performAction(AccessibilityAction.ACTION_IME_ENTER.getId()); }

    boolean scroll(Eyes.Screen r, AccessibilityNodeInfo n, String way) {
        AccessibilityAction exact = switch (way) { case "up" -> AccessibilityAction.ACTION_SCROLL_UP; case "left" -> AccessibilityAction.ACTION_SCROLL_LEFT; case "right" -> AccessibilityAction.ACTION_SCROLL_RIGHT; default -> AccessibilityAction.ACTION_SCROLL_DOWN; };
        boolean updown = way.equals("up") || way.equals("down");
        if (n != null) {
            if (n.getActionList().contains(exact)) return n.performAction(exact.getId());
            if (updown) return n.performAction(way.equals("up") ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        }
        // A sideways swipe can delete a mail, so that one is never made by touch.
        if (n != null || !updown) return false;
        return swipe(r.box, way.equals("down"));
    }

    /** Like a thumb. Feeds such as Instagram only follow this. A bit beside the middle, where fewer buttons are. */
    boolean swipe(Rect box, boolean down) {
        float x = box.left + box.width() * .42f, a = box.top + box.height() * (down ? .74f : .42f), b = box.top + box.height() * (down ? .26f : .88f);
        Path p = new Path();
        p.moveTo(x, a);
        p.lineTo(x, b);
        return stroke(p, 260);
    }

    private record App(ResolveInfo info, String name) { }
    private static volatile List<App> apps = List.of();
    private static volatile long known = -1_000_000;

    /** Reading all the names takes a moment, so they are kept for a while. */
    private List<App> apps() {
        if (SystemClock.uptimeMillis() - known < 600_000) return apps;
        PackageManager m = s.getPackageManager();
        List<App> all = new ArrayList<>();
        for (ResolveInfo i : m.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) all.add(new App(i, i.loadLabel(m).toString().toLowerCase(Locale.ROOT).trim()));
        apps = all;
        known = SystemClock.uptimeMillis();
        return all;
    }

    /** The apps whose name fits best, at least as well as `least`: 4 is the same name, 3 a whole part of it. */
    List<ResolveInfo> find(String name, int least) {
        String want = name.toLowerCase(Locale.ROOT).trim();
        List<ResolveInfo> best = new ArrayList<>();
        int score = Math.max(0, least - 1);
        for (App a : apps()) {
            ResolveInfo i = a.info();
            String is = a.name();
            int fits = want.isEmpty() ? 0 : is.equals(want) || is.replace(" ", "").equals(want.replace(" ", "")) ? 4 : is.startsWith(want + " ") || is.endsWith(" " + want) ? 3 : is.contains(want) ? 2 : want.contains(is) && is.length() > 3 ? 1 : 0;
            if (fits > score) { best.clear(); score = fits; }
            if (fits > 0 && fits == score && !(best.isEmpty() && fits < least)) best.add(i);
        }
        return best;
    }

    /** Null when it opened. Otherwise what to tell Claude; a name that starts with "!" is an app that is off limits. */
    String open(Store store, String name) {
        PackageManager m = s.getPackageManager();
        List<ResolveInfo> best = find(name, 1);
        if (best.isEmpty()) return "No app is called \"" + Eyes.clean(name, 60) + "\". Open the home screen to look for it, or stop.";
        for (ResolveInfo i : best) if (store.offLimits(i.activityInfo.packageName)) return "!" + i.loadLabel(m);
        if (best.size() > 1) { StringBuilder b = new StringBuilder("Several apps fit. Name one of these: "); for (ResolveInfo i : best) b.append(Eyes.clean(i.loadLabel(m), 40)).append("; "); return b.toString(); }
        try {
            s.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(best.get(0).activityInfo.packageName, best.get(0).activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            return null;
        } catch (RuntimeException e) { return "Android did not open it."; }
    }
}
