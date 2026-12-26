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
    boolean whenLocked() { return p.getBoolean("whenLocked", true); }
    void whenLocked(boolean is) { p.edit().putBoolean("whenLocked", is).apply(); }
    /** Engine and voice, with a bar between them. Empty: what the phone uses. */
    String speaker() { return p.getString("speaker", ""); }
    void speaker(String s) { p.edit().putString("speaker", s).apply(); }
    float pace() { return p.getFloat("pace", 1.15f); }
    void pace(float f) { p.edit().putFloat("pace", f).apply(); }

    private float[] voice;
    private String raw = "";
    /** What the user sounds like, or null when that was never learned. It stays on the phone. */
    synchronized float[] voice() {
        String s = p.getString("voice", "");
        if (s.isEmpty()) return null;
        if (voice == null || !s.equals(raw)) { raw = s; java.nio.FloatBuffer b = java.nio.ByteBuffer.wrap(Base64.decode(s, 0)).asFloatBuffer(); voice = new float[b.remaining()]; b.get(voice); }
        return voice;
    }
    synchronized void voice(float[] v, Set<String> names) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(v.length * 4);
        b.asFloatBuffer().put(v);
        voice = v;
        p.edit().putString("voice", Base64.encodeToString(b.array(), Base64.NO_WRAP)).putStringSet("aliases", names).putBoolean("onlyMe", true).commit();
    }
    Set<String> aliases() { return p.getStringSet("aliases", Set.of()); }
    boolean onlyMe() { return p.getBoolean("onlyMe", false) && voice() != null; }
    void onlyMe(boolean is) { p.edit().putBoolean("onlyMe", is).apply(); }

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
