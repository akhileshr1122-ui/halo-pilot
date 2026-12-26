package com.haloapps.pilot;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Switches Bluetooth, mobile data and the like. Android does not let apps do that, so this presses the button
 * in the quick settings panel, the way a finger would.
 */
final class Tiles {
    private final PilotService s;
    Tiles(PilotService s) { this.s = s; }

    private static String[] names(String what) {
        return switch (what) {
            case "bluetooth" -> new String[] {"bluetooth"};
            case "mobile data" -> new String[] {"mobile data", "cellular data", "mobile network"};
            case "wifi" -> new String[] {"wi-fi", "wifi", "wlan", "internet"};
            case "airplane mode" -> new String[] {"airplane mode", "aeroplane mode", "flight mode", "aeroplane", "airplane"};
            case "hotspot" -> new String[] {"mobile hotspot", "hotspot"};
            case "location" -> new String[] {"location"};
            case "do not disturb" -> new String[] {"do not disturb"};
            case "auto rotate" -> new String[] {"auto rotate", "auto-rotate", "portrait"};
            case "dark mode" -> new String[] {"dark mode", "dark theme"};
            case "power saving" -> new String[] {"power saving", "battery saver"};
            default -> new String[] {what};
        };
    }

    private List<AccessibilityNodeInfo> panel() {
        List<AccessibilityNodeInfo> l = new ArrayList<>();
        for (AccessibilityWindowInfo w : s.getWindows()) { AccessibilityNodeInfo r = w.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID); if (r != null && "com.android.systemui".contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) l.add(r); }
        return l;
    }

    private static String words(AccessibilityNodeInfo n) { return ((n.getContentDescription() == null ? "" : n.getContentDescription() + " ") + (n.getText() == null ? "" : n.getText() + " ") + (n.getStateDescription() == null ? "" : n.getStateDescription())).toLowerCase(Locale.ROOT).trim(); }

    /** 1 on, 0 off, -1 when the button does not say. */
    private static int state(AccessibilityNodeInfo n, int deep) {
        if (n.isCheckable()) return n.isChecked() ? 1 : 0;
        String w = " " + words(n).replaceAll("[^a-z]+", " ") + " ";
        if (w.contains(" off ") || w.contains(" disabled ")) return 0;
        if (w.contains(" on ") || w.contains(" connected ") || w.contains(" enabled ")) return 1;
        for (int i = 0; i < n.getChildCount() && deep < 4; i++) { AccessibilityNodeInfo k = n.getChild(i); int v = k == null ? -1 : state(k, deep + 1); if (v >= 0) return v; }
        return -1;
    }

    /** What the phone itself says: 1 on, 0 off, -1 unknown. */
    private int real(String what) {
        android.content.ContentResolver r = s.getContentResolver();
        try {
            return switch (what) {
                case "bluetooth" -> android.provider.Settings.Global.getInt(r, android.provider.Settings.Global.BLUETOOTH_ON, -1);
                case "wifi" -> Math.min(1, android.provider.Settings.Global.getInt(r, android.provider.Settings.Global.WIFI_ON, -1));
                case "airplane mode" -> android.provider.Settings.Global.getInt(r, android.provider.Settings.Global.AIRPLANE_MODE_ON, -1);
                case "do not disturb" -> s.getSystemService(android.app.NotificationManager.class).getCurrentInterruptionFilter() == android.app.NotificationManager.INTERRUPTION_FILTER_ALL ? 0 : 1;
                case "mobile data" -> s.getSystemService(android.telephony.TelephonyManager.class).isDataEnabled() ? 1 : 0;
                case "location" -> s.getSystemService(android.location.LocationManager.class).isLocationEnabled() ? 1 : 0;
                case "auto rotate" -> android.provider.Settings.System.getInt(r, android.provider.Settings.System.ACCELEROMETER_ROTATION, -1);
                case "dark mode" -> (s.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES ? 1 : 0;
                case "power saving" -> s.getSystemService(android.os.PowerManager.class).isPowerSaveMode() ? 1 : 0;
                default -> -1;
            };
        } catch (RuntimeException e) { return -1; }
    }

    private static boolean isSwitch(AccessibilityNodeInfo n) { String k = String.valueOf(n.getClassName()); return n.isCheckable() || k.endsWith("Switch") || k.endsWith("ToggleButton"); }

    /** The button itself. On some phones the words beside it open a page instead, so real switches come first. */
    private AccessibilityNodeInfo look(String what) {
        List<AccessibilityNodeInfo> l = new ArrayList<>();
        for (AccessibilityNodeInfo r : panel()) for (String n : names(what)) for (AccessibilityNodeInfo f : r.findAccessibilityNodeInfosByText(n)) if (f.isVisibleToUser() && words(f).startsWith(n))
            for (AccessibilityNodeInfo x = f; x != null; x = x.getParent()) if (x.isClickable() || x.isCheckable()) { if (!l.contains(x)) l.add(x); break; }
        for (AccessibilityNodeInfo n : l) if (isSwitch(n)) return n;
        for (AccessibilityNodeInfo n : l) if (state(n, 0) >= 0) return n;
        return l.isEmpty() ? null : l.get(0);
    }

    /** Newer Android opens a small window with the real switch in it. */
    private AccessibilityNodeInfo inner(String what) {
        AccessibilityNodeInfo best = null;
        for (AccessibilityNodeInfo r : panel()) {
            boolean about = false;
            for (String n : names(what)) about |= !r.findAccessibilityNodeInfosByText(n).isEmpty();
            if (about) { AccessibilityNodeInfo f = plain(r, 0); if (f != null) best = f; }
        }
        return best;
    }
    private static AccessibilityNodeInfo plain(AccessibilityNodeInfo n, int deep) {
        if (n == null || deep > 40 || !n.isVisibleToUser()) return null;
        if (String.valueOf(n.getClassName()).equals("android.widget.Switch") && n.isCheckable() && (n.getContentDescription() == null || String.valueOf(n.getViewIdResourceName()).contains("toggle"))) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo f = plain(n.getChild(i), deep + 1); if (f != null) return f; }
        return null;
    }

    private static AccessibilityNodeInfo pages(AccessibilityNodeInfo n, int deep) {
        if (n == null || deep > 40) return null;
        if (n.isScrollable() && (n.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT) || String.valueOf(n.getClassName()).contains("ViewPager"))) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo f = pages(n.getChild(i), deep + 1); if (f != null) return f; }
        return null;
    }

    /** What to tell the user. Not on the main thread. */
    String set(String what, boolean on) {
        String name = Character.toUpperCase(what.charAt(0)) + what.substring(1), word = on ? "on" : "off";
        int want = on ? 1 : 0, was = real(what);
        if (was == want) { Brain.log("tiles: " + what + " was " + word); return name + " is already " + word; }
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
        AccessibilityNodeInfo t = null;
        for (int i = 0; i < 24 && t == null; i++) {
            SystemClock.sleep(150);
            // While the panel is still closing from before, Android ignores the first request.
            if (i == 8 || i == 16) s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
            t = look(what);
        }
        for (int page = 0; page < 4 && t == null; page++) {
            AccessibilityNodeInfo p = null;
            for (AccessibilityNodeInfo r : panel()) if (p == null) p = pages(r, 0);
            if (p == null || !p.performAction(p.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT) ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId() : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break;
            SystemClock.sleep(700);
            t = look(what);
        }
        String say;
        if (t == null) { Brain.log("tiles: not among " + seen()); say = "I can't find a " + what + " button in quick settings. Add it there once, then I can use it."; }
        else {
            // The panel may still be sliding in.
            SystemClock.sleep(250);
            t.refresh();
            int is = state(t, 0);
            Brain.log("tiles: " + words(t) + " | " + t.getClassName() + " | " + is);
            if (was < 0 && is == want) say = name + " is already " + word;
            else {
                Hands.click(t, AccessibilityNodeInfo.ACTION_CLICK);
                boolean ok = false, inside = false;
                for (int i = 0; i < 24 && !ok; i++) {
                    SystemClock.sleep(200);
                    if (was >= 0) ok = real(what) == want;
                    else { AccessibilityNodeInfo again = look(what); ok = again != null && state(again, 0) == want; }
                    if (ok || inside || i < 4) continue;
                    AccessibilityNodeInfo in = inner(what);
                    if (in == null) continue;
                    inside = true;
                    Brain.log("tiles: switch inside, " + in.isChecked());
                    if (in.isChecked() != on) Hands.click(in, AccessibilityNodeInfo.ACTION_CLICK);
                }
                if (inside) { SystemClock.sleep(200); s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); }
                if (!ok) Brain.log("tiles: did not switch: " + seen());
                say = ok ? name + " is " + word : name + " did not switch. Your phone may want you to do it yourself.";
            }
        }
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        Brain.log("tiles: " + say);
        return say;
    }

    private String seen() { StringBuilder b = new StringBuilder(); for (AccessibilityNodeInfo r : panel()) list(r, b, 0); return b.length() > 900 ? b.substring(0, 900) : b.toString(); }
    private static void list(AccessibilityNodeInfo n, StringBuilder b, int deep) { if (n == null || deep > 40) return; if (n.isClickable()) b.append(words(n)).append(" | "); for (int i = 0; i < n.getChildCount(); i++) list(n.getChild(i), b, deep + 1); }
}
