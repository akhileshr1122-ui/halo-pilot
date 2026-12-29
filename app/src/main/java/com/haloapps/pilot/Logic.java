package com.haloapps.pilot;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A list of rules, read from the top: the first that fits decides. The same as in the Windows app. */
final class Logic {
    record Rule(String when, Map<String, String> then, String why, boolean more, boolean off) { }
    record Result(String action, String why, int rule, Map<String, String> then) { }
    static final String DOUBT = "Check";
    final String name; final List<String> fields = new ArrayList<>(); final Map<String, String> settings = map(); final List<Rule> rules = new ArrayList<>(); final List<Map<String, String>> samples = new ArrayList<>(); final Map<String, Object> raw;
    static Map<String, String> map() { return new TreeMap<>(String.CASE_INSENSITIVE_ORDER); }
    static Map<String, String> texts(Object o) { Map<String, String> r = map(); Map<String, Object> m = Json.map(o); if (m != null) for (String k : m.keySet()) r.put(k, Json.s(m, k)); return r; }
    Logic(Map<String, Object> m) {
        raw = m; name = Json.s(m, "name"); settings.putAll(texts(Json.get(m, "settings"))); List<Object> l = Json.list(Json.get(m, "fields")); if (l != null) for (Object f : l) fields.add(Json.s(Json.map(f), "name")); l = Json.list(Json.get(m, "samples")); if (l != null) for (Object s : l) samples.add(texts(s));
        l = Json.list(Json.get(m, "rules")); if (l != null) for (Object o : l) { Map<String, Object> r = Json.map(o); rules.add(new Rule(Json.s(r, "when"), texts(Json.get(r, "then")), Json.s(r, "why"), Json.s(r, "more").equals("true"), Json.s(r, "off").equals("true"))); }
    }
    static final Pattern HOLES = Pattern.compile("\\{([^{}\\d,][^{}]*)\\}");
    interface Look { String of(String name); }
    static String fill(String t, Look look) { Matcher m = HOLES.matcher(t); StringBuilder b = new StringBuilder(); int at = 0; while (m.find()) { b.append(t, at, m.start()).append(look.of(m.group(1).trim())); at = m.end(); } return b.append(t.substring(at)).toString(); }
    Result decide(Map<String, String> given, LocalDateTime now) {
        Map<String, String> g = map(); g.putAll(given); Look look = n -> { String v = g.get(n); if (v == null) v = settings.get(n); return v != null ? v : date(n, now); }; Look sure = n -> { String v = look.of(n); return v == null ? "" : v; }; Map<String, String> then = map(); List<String> why = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            Rule r = rules.get(i); if (r.off) continue; boolean fits; try { fits = Expr.is(r.when, look::of, now); } catch (Expr.Missing e) { continue; } catch (Expr.Unclear | Expr.Wrong e) { return new Result(DOUBT, e.getMessage() + ". That is needed for rule " + (i + 1) + ", “" + r.when + "”.", i, then); }
            if (!fits) continue; for (Map.Entry<String, String> e : r.then.entrySet()) if (r.more || !then.containsKey(e.getKey()) || e.getKey().equalsIgnoreCase("action")) then.put(e.getKey(), fill(e.getValue(), sure)); if (!r.why.isEmpty()) why.add(fill(r.why, sure)); if (!r.more) return new Result(then.getOrDefault("action", DOUBT), String.join(". ", why), i, then);
        }
        return new Result(DOUBT, "No rule fits", -1, then);
    }

    // ---- Dates in texts, and when a routine is due

    private static final List<String> DAYS = List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday");
    static String date(String what, LocalDateTime now) {
        Matcher m = Pattern.compile("^([a-z ]+?)\\s*(?:([+-])\\s*(\\d{1,3}))?(?::(.+))?$", Pattern.CASE_INSENSITIVE).matcher(what.trim()); if (!m.find()) return null; String w = m.group(1).toLowerCase(Locale.ROOT).trim(), f = m.group(4) != null ? m.group(4) : "yyyy-MM-dd"; LocalDate d = now.toLocalDate(); LocalDateTime r;
        switch (w) {
            case "today": r = d.atStartOfDay(); break; case "now": r = now; if (m.group(4) == null) f = "HH:mm"; break; case "yesterday": r = d.minusDays(1).atStartOfDay(); break; case "tomorrow": r = d.plusDays(1).atStartOfDay(); break; case "first of month", "first of this month": r = d.withDayOfMonth(1).atStartOfDay(); break; case "first of last month": r = d.withDayOfMonth(1).minusMonths(1).atStartOfDay(); break; case "end of last month": r = d.withDayOfMonth(1).minusDays(1).atStartOfDay(); break; case "end of month": r = d.with(TemporalAdjusters.lastDayOfMonth()).atStartOfDay(); break; case "week": return String.valueOf(d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            default: boolean last = w.startsWith("last "), next = w.startsWith("next "); int k = DAYS.indexOf(last || next ? w.substring(5) : w); if (k < 0) return null; DayOfWeek day = DayOfWeek.of(k + 1); r = (last ? d.with(TemporalAdjusters.previous(day)) : next ? d.with(TemporalAdjusters.next(day)) : d.with(TemporalAdjusters.previousOrSame(day))).atStartOfDay();
        }
        if (m.group(3) != null) r = r.plusDays(Integer.parseInt(m.group(3)) * (m.group(2).equals("-") ? -1L : 1L)); try { return Expr.format(r, f); } catch (IllegalArgumentException | java.time.DateTimeException e) { return null; }
    }
    static LocalDateTime next(String when, LocalDateTime after) {
        String t = when.toLowerCase(Locale.ROOT).replaceAll("[,.]", " ").trim(); if (t.isEmpty()) return null; Matcher c = Pattern.compile("\\b(?:at |around )?(\\d{1,2})(?::(\\d\\d))? ?(am|pm|a m|p m)?\\s*$").matcher(t); boolean clock = c.find(); if (!clock && !t.contains("noon")) return null;
        int h = clock ? Integer.parseInt(c.group(1)) : 12, m = clock && c.group(2) != null ? Integer.parseInt(c.group(2)) : 0; String ap = clock && c.group(3) != null ? c.group(3) : ""; if (ap.startsWith("p") && h < 12) h += 12; if (ap.startsWith("a") && h == 12) h = 0; if (h > 23 || m > 59) return null; String head = clock ? t.substring(0, c.start()) : t;
        List<Integer> days = new ArrayList<>(); for (int i = 0; i < 7; i++) if (Pattern.compile("\\b" + DAYS.get(i).substring(0, 3) + "(?:" + DAYS.get(i).substring(3) + ")?s?\\b").matcher(head).find()) days.add(i + 1); if (Pattern.compile("\\bweekdays?\\b|\\bworking days?\\b").matcher(head).find()) for (int i = 1; i < 6; i++) days.add(i);
        Matcher mo = Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)\\b").matcher(head); int on = mo.find() ? Integer.parseInt(mo.group(1)) : 0; if (days.isEmpty() && on == 0 && !Pattern.compile("\\b(?:every ?day|daily|each day|every morning|every evening|every night)\\b").matcher(head).find()) return null;
        for (int i = 0; i < 400; i++) { LocalDateTime d = after.toLocalDate().plusDays(i).atTime(h, m); if (!d.isAfter(after)) continue; if (on > 0 ? d.getDayOfMonth() == Math.min(on, d.toLocalDate().lengthOfMonth()) : days.isEmpty() || days.contains(d.getDayOfWeek().getValue())) return d; } return null;
    }
}
