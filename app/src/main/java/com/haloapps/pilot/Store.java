package com.haloapps.pilot;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.util.Base64;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

/** Settings. They stay as they are until the user changes them. */
final class Store {
    final SharedPreferences p;
    private final Context c;

    Store(Context c) { this.c = c.getApplicationContext(); p = c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    boolean connected() { return p.getBoolean("connected", false); }
    void connected(boolean is) { p.edit().putBoolean("connected", is).apply(); }

    boolean handsFree() { return p.getBoolean("handsFree", false); }
    void handsFree(boolean is) { p.edit().putBoolean("handsFree", is).apply(); }
    boolean speaks() { return p.getBoolean("speaks", true); }
    void speaks(boolean is) { p.edit().putBoolean("speaks", is).apply(); }
    boolean fast() { return p.getBoolean("fast", true); }
    void fast(boolean is) { p.edit().putBoolean("fast", is).apply(); }

    Set<String> blocked() { return new HashSet<>(p.getStringSet("blocked", Set.of())); }
    void block(String app, boolean on) { Set<String> s = blocked(); if (on) s.add(app); else s.remove(app); p.edit().putStringSet("blocked", s).apply(); }

    /** Off limits, because it is a money or password app or because the user said so. */
    boolean offLimits(String app) { return blocked().contains(app) || Rules.never(app, name(app)); }

    String name(String app) {
        try { PackageManager m = c.getPackageManager(); return m.getApplicationLabel(m.getApplicationInfo(app, 0)).toString(); }
        catch (PackageManager.NameNotFoundException e) { return app; }
    }

    /** Any app on the phone can knock on the helper's door; only this app knows the word. */
    synchronized String token() {
        String t = p.getString("token", "");
        if (t.isEmpty()) {
            byte[] b = new byte[24];
            new SecureRandom().nextBytes(b);
            t = Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            p.edit().putString("token", t).commit();
        }
        return t;
    }
}
