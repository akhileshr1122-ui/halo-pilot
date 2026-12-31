package com.haloapps.pilot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small JSON as plain maps and lists, so that routines can be tested without a phone. */
final class Json {
    static final class Bad extends RuntimeException { Bad(String m) { super(m); } }
    private final String t; private int i, deep; private Json(String t) { this.t = t; }
    static Object read(String t) { Json j = new Json(t); Object v = j.value(); j.space(); if (j.i < t.length()) throw new Bad("There is more after the end."); return v; }
    private void space() { while (i < t.length() && Character.isWhitespace(t.charAt(i)) || i == 0 && !t.isEmpty() && t.charAt(0) == '\uFEFF') i++; }
    private char next() { space(); if (i >= t.length()) throw new Bad("It ends too early."); return t.charAt(i); }
    private Object value() {
        char c = next(); if (++deep > 200) throw new Bad("Too deep."); try {
            if (c == '{') { i++; Map<String, Object> m = new LinkedHashMap<>(); if (next() == '}') { i++; return m; } while (true) { if (next() != '"') throw new Bad("A name is missing."); String k = string(); if (next() != ':') throw new Bad("A colon is missing."); i++; m.put(k, value()); char e = next(); i++; if (e == '}') return m; if (e != ',') throw new Bad("A comma is missing."); } }
            if (c == '[') { i++; List<Object> l = new ArrayList<>(); if (next() == ']') { i++; return l; } while (true) { l.add(value()); char e = next(); i++; if (e == ']') return l; if (e != ',') throw new Bad("A comma is missing."); } }
            if (c == '"') return string(); int from = i; while (i < t.length() && ",]} \t\r\n".indexOf(t.charAt(i)) < 0) i++; String w = t.substring(from, i); if (w.equals("null")) return null; if (w.equals("true") || w.equals("false")) return w.equals("true"); if (!w.matches("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")) throw new Bad("“" + w + "” is nothing."); return w.matches("-?\\d{1,15}") ? (Object) Long.parseLong(w) : (Object) Double.parseDouble(w);
        } finally { deep--; }
    }
    private String string() {
        StringBuilder b = new StringBuilder(); i++; while (true) { if (i >= t.length()) throw new Bad("A text has no end."); char c = t.charAt(i++); if (c == '"') return b.toString(); if (c != '\\') { b.append(c); continue; } char e = t.charAt(i++); switch (e) { case 'n' -> b.append('\n'); case 't' -> b.append('\t'); case 'r' -> b.append('\r'); case 'b' -> b.append('\b'); case 'f' -> b.append('\f'); case 'u' -> { b.append((char) Integer.parseInt(t.substring(i, i + 4), 16)); i += 4; } default -> b.append(e); } }
    }
    static String text(java.nio.file.Path f) throws java.io.IOException { return new String(java.nio.file.Files.readAllBytes(f), java.nio.charset.StandardCharsets.UTF_8); }
    static void text(java.nio.file.Path f, String t) throws java.io.IOException { java.nio.file.Files.write(f, t.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    static String write(Object v) { StringBuilder b = new StringBuilder(); put(b, v); return b.toString(); }
    private static void put(StringBuilder b, Object v) {
        if (v == null) b.append("null"); else if (v instanceof Map<?, ?> m) { b.append('{'); String s = ""; for (Map.Entry<?, ?> e : m.entrySet()) { b.append(s); put(b, String.valueOf(e.getKey())); b.append(':'); put(b, e.getValue()); s = ","; } b.append('}'); } else if (v instanceof Iterable<?> l) { b.append('['); String s = ""; for (Object x : l) { b.append(s); put(b, x); s = ","; } b.append(']'); } else if (v instanceof Number || v instanceof Boolean) b.append(v);
        else { b.append('"'); for (char c : v.toString().toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c == '\n') b.append("\\n"); else if (c < 32 || c == '\u2028' || c == '\u2029') b.append(String.format("\\u%04x", (int) c)); else b.append(c); } b.append('"'); }
    }
    @SuppressWarnings("unchecked") static Map<String, Object> map(Object v) { return v instanceof Map ? (Map<String, Object>) v : null; }
    @SuppressWarnings("unchecked") static List<Object> list(Object v) { return v instanceof List ? (List<Object>) v : null; }
    /** A value by its name, in capitals or not; numbers without a needless ".0". */
    static Object get(Map<String, Object> m, String k) { if (m == null) return null; if (m.containsKey(k)) return m.get(k); for (Map.Entry<String, Object> e : m.entrySet()) if (e.getKey().equalsIgnoreCase(k)) return e.getValue(); return null; }
    static String s(Map<String, Object> m, String k) { Object v = get(m, k); return v == null || v instanceof Map || v instanceof List ? "" : v instanceof Double d && d == Math.rint(d) ? String.valueOf(d.longValue()) : v.toString(); }
}
