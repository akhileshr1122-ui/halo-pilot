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
    boolean sharp() { return p.getBoolean("sharp", true); }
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
        p.edit().putString("voice", Base64.encodeToString(b.array(), Base64.NO_WRAP)).putStringSet("aliases" + phrase(), names).putBoolean("onlyMe", true).commit();
        Voice.answersTo(phrase(), names);
    }
    Set<String> aliases() { return p.getStringSet("aliases" + phrase(), Set.of()); }
    void aliases(Set<String> names) { p.edit().putStringSet("aliases" + phrase(), names).commit(); Voice.answersTo(phrase(), names); }

    /** The wake-up phrase in small letters, "" for Halo. */
    String phrase() { return p.getString("phrase", ""); }
    void phrase(String x) { x = x.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z' ]", "").replaceAll("\\s+", " ").trim(); p.edit().putString("phrase", x.equals("halo") ? "" : x).commit(); Voice.answersTo(phrase(), aliases()); }
    /** As it is shown: "Hey Jarvis". */
    String calls() { return calls(phrase()); }
    static String calls(String x) { if (x.isEmpty()) return "Halo"; StringBuilder b = new StringBuilder(); for (String w : x.split(" ")) b.append(b.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)); return b.toString(); }
    boolean onlyMe() { return p.getBoolean("onlyMe", false) && voice() != null; }
    void onlyMe(boolean is) { p.edit().putBoolean("onlyMe", is).apply(); }

    /** When call mode did not make the music quieter in the microphone. */
    long callFailed() { return p.getLong("callFailed", 0); }
    void callFailed(long at) { p.edit().putLong("callFailed", at).apply(); }
    /** The volume before it was turned down for a voice, or -1. Kept, so that it comes back even after a crash. */
    int volume() { return p.getInt("volume", -1); }
    void volume(int v) { p.edit().putInt("volume", v).apply(); }
    boolean dips() { return p.getBoolean("dips", true); }
    void dips(boolean is) { p.edit().putBoolean("dips", is).apply(); }
    Ear.Way way() { try { return Ear.Way.valueOf(p.getString("way3", "AUTO")); } catch (IllegalArgumentException e) { return Ear.Way.AUTO; } }
    void way(Ear.Way w) { p.edit().putString("way3", w.name()).apply(); }

    /** Something failed: kept with what led to it, for the page "Problems". The last five. */
    static void trouble(Context c, String task, String why) {
        SharedPreferences t = c.getSharedPreferences("troubles", Context.MODE_PRIVATE);
        synchronized (Store.class) {
            org.json.JSONArray l = troubles(c), n = new org.json.JSONArray();
            try {
                n.put(new org.json.JSONObject().put("at", System.currentTimeMillis()).put("task", Eyes.clean(task, 300)).put("why", Eyes.clean(why, 400)).put("log", Brain.trace(7000)));
                for (int i = 0; i < Math.min(4, l.length()); i++) n.put(l.get(i));
            } catch (org.json.JSONException e) { return; }
            t.edit().putString("list", n.toString()).apply();
        }
    }
    static org.json.JSONArray troubles(Context c) { try { return new org.json.JSONArray(c.getSharedPreferences("troubles", Context.MODE_PRIVATE).getString("list", "[]")); } catch (org.json.JSONException e) { return new org.json.JSONArray(); } }
    static void untrouble(Context c) { c.getSharedPreferences("troubles", Context.MODE_PRIVATE).edit().clear().apply(); }

    /** Facts the user wants Halo to know, one a line. They stay on the phone and go to Claude with a task. */
    static final String TV = "For the TV use the built-in OneBeam remote (the tv step), unless I say the Samsung app";
    synchronized java.util.List<String> knows() { String s = p.getString("knows", TV); return s.isEmpty() ? new java.util.ArrayList<>() : new java.util.ArrayList<>(java.util.Arrays.asList(s.split("\n"))); }
    synchronized void knows(java.util.List<String> l) { p.edit().putString("knows", String.join("\n", l)).commit(); }
    /** False when it is something that is never kept: passwords, codes, card and account numbers. */
    boolean learn(String fact) {
        String f = Eyes.clean(fact, 240);
        if (f.length() < 4 || Rules.tooPrivate(f)) return false;
        java.util.List<String> l = knows();
        if (!l.contains(f)) { l.add(f); while (l.size() > 80) l.remove(1); knows(l); }
        return true;
    }

    /** The last tasks and how they ended, so that "and the other one?" makes sense. Forgotten after a day. */
    synchronized void did(String task, String end) {
        java.util.List<String> l = new java.util.ArrayList<>(java.util.Arrays.asList(p.getString("did", "").split("\n")));
        l.removeIf(String::isEmpty);
        l.add(System.currentTimeMillis() + " " + Eyes.clean(task, 200) + " => " + Eyes.clean(end, 500));
        while (l.size() > 8) l.remove(0);
        p.edit().putString("did", String.join("\n", l)).apply();
    }
    synchronized String did() {
        StringBuilder b = new StringBuilder();
        for (String x : p.getString("did", "").split("\n")) { int i = x.indexOf(' '); if (i > 0 && System.currentTimeMillis() - Long.parseLong(x.substring(0, i)) < 86_400_000L) b.append("- ").append(x.substring(i + 1)).append('\n'); }
        return b.toString();
    }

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
