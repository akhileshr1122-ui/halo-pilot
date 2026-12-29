package com.haloapps.pilot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads .csv and .xlsx, writes .csv. */
final class Sheets {
    static List<Map<String, String>> read(String name, byte[] b) throws IOException { return table(name.matches("(?i).*\\.xls[xm]") ? excel(b) : csv(new String(b, StandardCharsets.UTF_8))); }
    static List<Map<String, String>> table(List<List<String>> l) {
        List<Map<String, String>> o = new ArrayList<>(); l.removeIf(r -> r.stream().allMatch(String::isBlank)); if (l.size() < 2) return o; List<String> h = l.get(0);
        for (List<String> r : l.subList(1, l.size())) { Map<String, String> m = new LinkedHashMap<>(); for (int i = 0; i < h.size(); i++) if (!h.get(i).isBlank()) m.putIfAbsent(h.get(i).trim(), i < r.size() ? r.get(i).trim() : ""); o.add(m); } return o;
    }
    static List<List<String>> csv(String t) {
        List<List<String>> l = new ArrayList<>(); if (t.startsWith("\uFEFF")) t = t.substring(1); String first = t.split("\n", 2)[0]; long tabs = first.chars().filter(c -> c == '\t').count(), commas = first.chars().filter(c -> c == ',').count(), semis = first.chars().filter(c -> c == ';').count(); char sep = semis > commas ? ';' : tabs > commas ? '\t' : ',';
        List<String> row = new ArrayList<>(); StringBuilder b = new StringBuilder(); boolean q = false;
        for (int i = 0; i < t.length(); i++) { char c = t.charAt(i); if (q) { if (c == '"') { if (i + 1 < t.length() && t.charAt(i + 1) == '"') { b.append('"'); i++; } else q = false; } else b.append(c); } else if (c == '"' && b.length() == 0) q = true; else if (c == sep) { row.add(b.toString()); b.setLength(0); } else if (c == '\n') { row.add(b.toString()); b.setLength(0); l.add(row); row = new ArrayList<>(); } else if (c != '\r') b.append(c); }
        if (b.length() > 0 || !row.isEmpty()) { row.add(b.toString()); l.add(row); } return l;
    }
    private static String plain(String x) { return x.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#10;", "\n").replace("&amp;", "&"); }
    private static String words(String x) { StringBuilder b = new StringBuilder(); Matcher m = Pattern.compile("<(?:\\w+:)?t(?: [^>]*)?>([^<]*)</").matcher(x); while (m.find()) b.append(plain(m.group(1))); return b.toString(); }
    static List<List<String>> excel(byte[] file) throws IOException {
        String shared = "", sheet = null; try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(file))) { for (ZipEntry e; (e = z.getNextEntry()) != null; ) { boolean one = e.getName().equals("xl/worksheets/sheet1.xml"); if (!one && !e.getName().equals("xl/sharedStrings.xml") && !(sheet == null && e.getName().startsWith("xl/worksheets/sheet"))) continue; ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536]; for (int n; (n = z.read(b)) > 0; ) { o.write(b, 0, n); if (o.size() > 60_000_000) throw new IOException("The file is too large."); } String x = o.toString("UTF-8"); if (e.getName().startsWith("xl/shared")) shared = x; else sheet = x; } }
        List<String> texts = new ArrayList<>(); Matcher m = Pattern.compile("<(?:\\w+:)?si(?:>| [^>]*>)(.*?)</(?:\\w+:)?si>|<(?:\\w+:)?si/>", Pattern.DOTALL).matcher(shared); while (m.find()) texts.add(m.group(1) == null ? "" : words(m.group(1))); List<List<String>> l = new ArrayList<>(); if (sheet == null) return l;
        Matcher r = Pattern.compile("<(?:\\w+:)?row(?: [^>]*)?>(.*?)</(?:\\w+:)?row>", Pattern.DOTALL).matcher(sheet); Pattern cell = Pattern.compile("<(?:\\w+:)?c((?: [^>]*?)?)(?:/>|>(.*?)</(?:\\w+:)?c>)", Pattern.DOTALL);
        while (r.find()) { List<String> row = new ArrayList<>(); Matcher c = cell.matcher(r.group(1)); while (c.find()) { Matcher a = Pattern.compile(" r=\"([A-Z]+)").matcher(c.group(1)); int col = row.size() + 1; if (a.find()) { col = 0; for (char ch : a.group(1).toCharArray()) col = col * 26 + ch - 64; } while (row.size() < col - 1) row.add(""); String in = c.group(2) == null ? "" : c.group(2), v; Matcher x = Pattern.compile("<(?:\\w+:)?v>([^<]*)<").matcher(in); v = x.find() ? plain(x.group(1)) : words(in); if (c.group(1).contains(" t=\"s\"") && v.matches("\\d+") && Integer.parseInt(v) < texts.size()) v = texts.get(Integer.parseInt(v)); row.add(v); } l.add(row); } return l;
    }
    static byte[] write(List<Map<String, String>> rows) {
        Set<String> h = new LinkedHashSet<>(); for (Map<String, String> r : rows) h.addAll(r.keySet()); StringBuilder b = new StringBuilder("\uFEFF"); line(b, new ArrayList<>(h)); for (Map<String, String> r : rows) { List<String> v = new ArrayList<>(); for (String k : h) v.add(r.getOrDefault(k, "")); line(b, v); } return b.toString().getBytes(StandardCharsets.UTF_8);
    }
    private static void line(StringBuilder b, List<String> v) { for (int i = 0; i < v.size(); i++) { String c = v.get(i); if (c.matches("(?s)[=+@].*|-(?![\\d.]).*")) c = "'" + c; if (i > 0) b.append(','); b.append(c.matches("(?s).*[,\"\r\n].*") ? "\"" + c.replace("\"", "\"\"") + "\"" : c); } b.append("\r\n"); }
}
