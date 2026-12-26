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
        for (AccessibilityWindowInfo w : s.getWindows()) { AccessibilityNodeInfo r = w.getRoot(); if (r != null && "com.android.systemui".contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) l.add(r); }
        return l;
    }

    private static String words(AccessibilityNodeInfo n) { return ((n.getContentDescription() == null ? "" : n.getContentDescription() + " ") + (n.getText() == null ? "" : n.getText() + " ") + (n.getStateDescription() == null ? "" : n.getStateDescription())).toLowerCase(Locale.ROOT).trim(); }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n, String name, int deep) {
        if (n == null || deep > 40 || !n.isVisibleToUser()) return null;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo f = find(n.getChild(i), name, deep + 1); if (f != null) return f; }
        String w = words(n);
        if (!w.startsWith(name)) return null;
        // The words may sit beside the button; the button is what can be pressed around them.
        for (AccessibilityNodeInfo x = n; x != null; x = x.getParent()) if (x.isClickable() || x.isCheckable()) return x;
        return null;
    }

    /** 1 on, 0 off, -1 when the button does not say. */
    private static int state(AccessibilityNodeInfo n, int deep) {
        if (n.isCheckable()) return n.isChecked() ? 1 : 0;
        String w = " " + words(n).replaceAll("[^a-z]+", " ") + " ";
        if (w.contains(" off ") || w.contains(" disabled ")) return 0;
        if (w.contains(" on ") || w.contains(" connected ") || w.contains(" enabled ")) return 1;
        for (int i = 0; i < n.getChildCount() && deep < 4; i++) { AccessibilityNodeInfo k = n.getChild(i); int v = k == null ? -1 : state(k, deep + 1); if (v >= 0) return v; }
        return -1;
    }

    private AccessibilityNodeInfo look(String what) { for (AccessibilityNodeInfo r : panel()) for (String n : names(what)) { AccessibilityNodeInfo f = find(r, n, 0); if (f != null) return f; } return null; }

    private static AccessibilityNodeInfo pages(AccessibilityNodeInfo n, int deep) {
        if (n == null || deep > 40) return null;
        if (n.isScrollable() && (n.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT) || String.valueOf(n.getClassName()).contains("ViewPager"))) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo f = pages(n.getChild(i), deep + 1); if (f != null) return f; }
        return null;
    }

    /** What to tell the user. Not on the main thread. */
    String set(String what, boolean on) {
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
        AccessibilityNodeInfo t = null;
        for (int i = 0; i < 14 && t == null; i++) { SystemClock.sleep(150); t = look(what); }
        for (int page = 0; page < 4 && t == null; page++) {
            AccessibilityNodeInfo p = null;
            for (AccessibilityNodeInfo r : panel()) if (p == null) p = pages(r, 0);
            if (p == null || !p.performAction(p.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT) ? AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId() : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break;
            SystemClock.sleep(700);
            t = look(what);
        }
        String name = Character.toUpperCase(what.charAt(0)) + what.substring(1), want = on ? "on" : "off";
        String say;
        if (t == null) { say = "I can't find a " + what + " button in quick settings. Add it there once, then I can use it."; Brain.log("tiles: " + seen()); }
        else {
            int is = state(t, 0);
            if (is == (on ? 1 : 0)) say = name + " is already " + want;
            else {
                Hands.click(t, AccessibilityNodeInfo.ACTION_CLICK);
                int now = is;
                for (int i = 0; i < 20; i++) { SystemClock.sleep(200); AccessibilityNodeInfo again = look(what); now = again == null ? now : state(again, 0); if (now == (on ? 1 : 0)) break; }
                say = now == (on ? 1 : 0) || is == -1 ? name + " is " + want : name + " did not switch. Android may want you to do it yourself.";
            }
        }
        s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        return say;
    }

    private String seen() { StringBuilder b = new StringBuilder(); for (AccessibilityNodeInfo r : panel()) list(r, b, 0); return b.length() > 900 ? b.substring(0, 900) : b.toString(); }
    private static void list(AccessibilityNodeInfo n, StringBuilder b, int deep) { if (n == null || deep > 40) return; if (n.isClickable()) b.append(words(n)).append(" | "); for (int i = 0; i < n.getChildCount(); i++) list(n.getChild(i), b, deep + 1); }
}
