package com.haloapps.pilot;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** How much of Claude each bot has used on this phone, day by day. */
final class Uses {
    private static Map<String, Object> all; private Uses() { }
    static final class Sum { long in, again, out, with, without; long all() { return in + again + out; } }
    private static File file() { return new File(Bot.home, "uses.json"); }
    private static synchronized Map<String, Object> open() { if (all == null) try { all = Json.map(Json.read(Files.readString(file().toPath()))); } catch (IOException | Json.Bad e) { all = new TreeMap<>(); } return all; }
    private static synchronized void put(String who, long in, long again, long out, long with, long without) {
        Map<String, Object> d = open(); @SuppressWarnings("unchecked") Map<String, Object> day = (Map<String, Object>) d.computeIfAbsent(LocalDate.now().toString(), k -> new LinkedHashMap<String, Object>()), m = (Map<String, Object>) day.computeIfAbsent(who, k -> new LinkedHashMap<String, Object>()); long[] v = {in, again, out, with, without}; String[] n = {"in", "again", "out", "with", "without"}; for (int i = 0; i < 5; i++) m.put(n[i], v[i] + num(m, n[i]));
        while (d.size() > 90) d.remove(new TreeMap<>(d).firstKey()); try { Files.writeString(file().toPath(), Json.write(d)); } catch (IOException e) { Bot.host.log("uses: " + e.getMessage()); }
    }
    private static long num(Map<String, Object> m, String k) { String s = Json.s(m, k); return s.matches("\\d{1,15}") ? Long.parseLong(s) : 0; }
    static void add(String who, BotRun.Said s) { put(who, s.in(), s.again(), s.out(), 0, 0); } static void did(String who, boolean claude) { put(who, 0, 0, 0, claude ? 1 : 0, claude ? 0 : 1); }
    static synchronized Map<String, Sum> last(int days) { Map<String, Sum> r = new TreeMap<>(); LocalDate from = LocalDate.now().minusDays(days - 1L); open().forEach((d, v) -> { if (LocalDate.parse(d).isBefore(from)) return; Json.map(v).forEach((w, x) -> { Sum s = r.computeIfAbsent(w, k -> new Sum()); Map<String, Object> m = Json.map(x); s.in += num(m, "in"); s.again += num(m, "again"); s.out += num(m, "out"); s.with += num(m, "with"); s.without += num(m, "without"); }); }); return r; }
    static String brief(long n) { return n < 1000 ? "" + n : n < 1_000_000 ? String.format(java.util.Locale.ROOT, "%.1f K", n / 1000.0) : String.format(java.util.Locale.ROOT, "%.1f M", n / 1e6); }
}
