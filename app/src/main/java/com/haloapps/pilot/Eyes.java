package com.haloapps.pilot;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.util.Base64;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Reads what is on the screen, as a numbered list. Nothing is read from apps that are off limits. */
final class Eyes {
    enum Is { FINE, BLOCKED, YOURS, LOCKED, NOTHING }

    static final class Item {
        AccessibilityNodeInfo node; String label, id, app; boolean button, onOff, text, secret, presses, scrolls; Rect box;
    }

    static final class Screen {
        Is is = Is.FINE;
        String app = "", name = "", words = "";
        int window = -1;
        boolean keyboard, secret;
        Rect box = new Rect();
        final List<Item> items = new ArrayList<>();
        Item item(int id) { return id >= 1 && id <= items.size() ? items.get(id - 1) : null; }
    }

    private static final int MOST = 170, LONG = 11000;
    private final PilotService s;
    private final Store store;

    Eyes(PilotService s, Store store) { this.s = s; this.store = store; }

    private boolean locked() { return s.getSystemService(KeyguardManager.class).isKeyguardLocked(); }

    /** Looks only at whose screen it is, not at what is on it. */
    Screen who() {
        Screen r = new Screen();
        if (locked()) { r.is = Is.LOCKED; return r; }
        boolean any = false;
        for (AccessibilityWindowInfo w : s.getWindows()) {
            if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) r.keyboard = true;
            if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null) continue;
            String app = root.getPackageName().toString();
            if (Rules.yours(app)) { r.is = Is.YOURS; r.app = app; return r; }
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            if (store.offLimits(app)) { r.is = Is.BLOCKED; r.app = app; r.name = store.name(app); return r; }
            if (!any || w.isActive()) { r.app = app; r.window = w.getId(); w.getBoundsInScreen(r.box); }
            any = true;
        }
        if (!any) r.is = Is.NOTHING;
        else r.name = store.name(r.app);
        return r;
    }

    Screen read() {
        Screen r = who();
        // While an app is still opening there is nothing to see.
        for (int i = 0; i < 60 && r.is == Is.NOTHING; i++) { try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return r; } r = who(); }
        if (r.is != Is.FINE) return r;
        StringBuilder out = new StringBuilder();
        for (AccessibilityWindowInfo w : s.getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null || root.getPackageName() == null) continue;
            String app = root.getPackageName().toString();
            if (store.offLimits(app) || Rules.yours(app)) { r.items.clear(); r.is = store.offLimits(app) ? Is.BLOCKED : Is.YOURS; r.app = app; r.name = store.name(app); return r; }
            if (app.equals(s.getPackageName())) { out.append("(" + App.NAME + "'s own screen. Open the app you need.)\n"); continue; }
            if (w.getId() != r.window) out.append("Also on the screen: ").append(clean(store.name(app), 60)).append('\n');
            visit(root, app, r, out, 0);
        }
        if (r.items.size() >= MOST || out.length() >= LONG) out.append("(More is not shown. Scroll to see it.)\n");
        r.words = out.toString();
        return r;
    }

    static String clean(CharSequence t, int most) {
        if (t == null) return "";
        String x = t.toString().replaceAll("[\\s\\p{Cntrl}\\p{Cf}]+", " ").replace("</screen", "< /screen").trim();
        return x.length() > most ? x.substring(0, most) + "…" : x;
    }

    private static boolean secret(AccessibilityNodeInfo n) { return n.isPassword() || n.isEditable() && Rules.secret(n.getInputType()); }

    /** What a person sees or hears for this item. For a text box: its name, not what is typed in it. */
    static String label(AccessibilityNodeInfo n) {
        if (n.isEditable()) return clean(n.getHintText() != null ? n.getHintText() : n.getContentDescription(), 120);
        String own = clean(n.getText(), 400), says = clean(n.getContentDescription(), 400);
        String all = own.isEmpty() ? says : says.isEmpty() || says.equals(own) ? own : own + ", " + says;
        if (!all.isEmpty()) return all;
        StringBuilder b = new StringBuilder();
        inside(n, b, 0);
        return clean(b, 400);
    }

    private static void inside(AccessibilityNodeInfo n, StringBuilder b, int deep) {
        for (int i = 0; i < n.getChildCount() && b.length() < 400 && deep < 8; i++) {
            AccessibilityNodeInfo k = n.getChild(i);
            if (k == null || !k.isVisibleToUser() || secret(k)) continue;
            String t = clean(k.getText() != null && k.getText().length() > 0 ? k.getText() : k.getContentDescription(), 300);
            if (!t.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(t);
            else inside(k, b, deep + 1);
        }
    }

    private static boolean presses(AccessibilityNodeInfo n) { return n.isClickable() || n.isLongClickable() || n.isCheckable() || n.isEditable(); }

    static boolean onOff(AccessibilityNodeInfo n, int deep) {
        if (n.isCheckable()) return true;
        for (int i = 0; i < n.getChildCount() && deep < 6; i++) { AccessibilityNodeInfo k = n.getChild(i); if (k != null && onOff(k, deep + 1)) return true; }
        return false;
    }

    static boolean button(AccessibilityNodeInfo n) { return n.getClassName() != null && n.getClassName().toString().matches(".*(Button|MenuItem.*)$") && !n.getClassName().toString().endsWith("RadioButton"); }

    private void visit(AccessibilityNodeInfo n, String app, Screen r, StringBuilder out, int deep) { visit(n, app, r, out, deep, false); }

    private void visit(AccessibilityNodeInfo n, String app, Screen r, StringBuilder out, int deep, boolean told) {
        if (n == null || !n.isVisibleToUser() || deep > 60 || r.items.size() >= MOST || out.length() >= LONG) return;
        Rect box = new Rect();
        n.getBoundsInScreen(box);
        boolean presses = presses(n), secret = secret(n);
        String label = secret ? "password box" : presses || n.getChildCount() == 0 ? label(n) : clean(n.getText() != null && n.getText().length() > 0 ? n.getText() : n.getContentDescription(), 400);
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
        boolean show = (presses || n.isScrollable() || !label.isEmpty() && !told) && box.width() > 1 && box.height() > 1;
        if (show) {
            Item t = new Item();
            t.node = n; t.label = label; t.id = id; t.app = app; t.box = box; t.text = n.isEditable(); t.secret = secret; t.presses = presses; t.scrolls = n.isScrollable(); t.button = button(n); t.onOff = onOff(n, 0);
            r.items.add(t);
            r.secret |= secret;
            out.append('[').append(r.items.size()).append("] ").append(t.text ? "text box" : t.button ? "button" : n.isCheckable() ? "switch" : presses ? "item" : n.isScrollable() ? "scroll area" : "text");
            if (!label.isEmpty()) out.append(" \"").append(clean(label, 260)).append('"');
            else if (!id.isEmpty()) out.append(" (").append(clean(Rules.idWords(id), 60)).append(')');
            if (t.text && !secret) { String in = typed(n); out.append(in.isEmpty() ? " empty" : " contains \"" + clean(in, 500) + "\""); }
            if (n.isCheckable()) out.append(n.isChecked() ? " on" : " off");
            if (n.isSelected()) out.append(" selected");
            if (n.isFocused() && t.text) out.append(" focused");
            if (!n.isEnabled()) out.append(" disabled");
            if (presses && n.isScrollable()) out.append(" scrolls");
            out.append('\n');
        }
        // What an item is named after is not listed again under it.
        boolean covers = told || presses && !n.isEditable() && !n.isScrollable() && !label.isEmpty();
        for (int i = 0; i < n.getChildCount(); i++) visit(n.getChild(i), app, r, out, deep + 1, covers);
    }

    /** What is typed in a text box. The grey hint does not count. */
    static String typed(AccessibilityNodeInfo n) { return n.isShowingHintText() || n.getText() == null ? "" : n.getText().toString(); }

    /** A picture of the app in front, or null. Never while a password box is on the screen. */
    Bitmap picture(Screen r) {
        Bitmap b = whole(r);
        if (b == null) return null;
        int w = Math.min(560, b.getWidth()), h = Math.round(w * (float) b.getHeight() / b.getWidth());
        return Bitmap.createScaledBitmap(b, w, h, true);
    }
    /** Whether a password box is on the screen. Looks at nothing else. */
    boolean secret() {
        for (AccessibilityWindowInfo w : s.getWindows()) if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && secrets(w.getRoot(), new int[] {0}, 0)) return true;
        return false;
    }
    private static boolean secrets(AccessibilityNodeInfo n, int[] count, int deep) {
        if (n == null || deep > 60) return false;
        // More than can be checked: then it counts as one.
        if (++count[0] > 2500) return true;
        if (n.isVisibleToUser() && secret(n)) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (secrets(n.getChild(i), count, deep + 1)) return true;
        return false;
    }

    private static final Object ONE = new Object();
    private static long shotAt;
    /** The same in full size. Android gives at most three a second, so they are taken one after the other. */
    Bitmap whole(Screen r) {
        synchronized (ONE) {
            long wait = shotAt + 350 - android.os.SystemClock.uptimeMillis();
            if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            shotAt = android.os.SystemClock.uptimeMillis();
            return shoot(r);
        }
    }
    private Bitmap shoot(Screen r) {
        if (r.secret || r.window < 0) return null;
        Bitmap[] got = {null};
        CountDownLatch wait = new CountDownLatch(1);
        AccessibilityService.TakeScreenshotCallback back = new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onSuccess(AccessibilityService.ScreenshotResult x) {
                try (android.hardware.HardwareBuffer b = x.getHardwareBuffer()) { Bitmap hard = Bitmap.wrapHardwareBuffer(b, x.getColorSpace()); if (hard != null) got[0] = hard.copy(Bitmap.Config.ARGB_8888, false); }
                wait.countDown();
            }
            @Override public void onFailure(int code) { android.util.Log.i("halo", "no picture: " + code); wait.countDown(); }
        };
        try {
            if (Build.VERSION.SDK_INT >= 34) s.takeScreenshotOfWindow(r.window, Runnable::run, back);
            else s.takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, back);
            wait.await(4, TimeUnit.SECONDS);
        } catch (RuntimeException e) { return null; } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return got[0];
    }

    static String jpeg(Bitmap b) { ByteArrayOutputStream o = new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 78, o); return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP); }
}
