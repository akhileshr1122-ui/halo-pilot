package com.haloapps.pilot;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Conditions and sums, just as in the Windows app: {status} is "Unshipped" and {ship by} is on or before today + 1 business day. */
final class Expr {
    /** It cannot be answered with what is there. */
    static class Unclear extends RuntimeException { Unclear(String m) { super(m); } }
    /** It is about something that is not given at all. */
    static final class Missing extends Unclear { Missing(String m) { super(m); } }
    static final class Wrong extends RuntimeException { Wrong(String m) { super(m); } }
    private static final Object UNKNOWN = new Object();
    private record Tok(char t, String s) { }
    private static final Pattern SPLIT = Pattern.compile("\\s*(?:\\{(?<v>[^{}]+)\\}|\"(?<q>[^\"]*)\"|“(?<q2>[^”]*)”|'(?<q3>[^']*)'|(?<d>\\d{4}-\\d\\d?-\\d\\d?(?:[T ]\\d\\d?:\\d\\d(?::\\d\\d)?)?|\\d\\d?/\\d\\d?/\\d{4})|(?<n>[$€£]?\\d+(?:\\.\\d+)?%?)|(?<o><=|>=|<>|!=|==|[=<>+\\-*/(),])|(?<w>[\\p{L}_][\\p{L}\\p{N}_']*))");
    private static final String[] OPS = { "is not one of", "is one of", "is not empty", "is empty", "is not a po box", "is a po box", "is not a weekend", "is a weekend", "is not a number", "is a number", "is not a date", "is a date", "is on or before", "is on or after", "is before", "is after", "is at least", "is at most", "is more than", "is less than", "is over", "is under", "is not", "is", "does not contain", "contains", "does not start with", "starts with", "does not end with", "ends with", "does not match", "matches" };
    private static final Pattern NAMES = Pattern.compile("\\{([^{}]+)\\}");
    static List<String> names(String t) { LinkedHashSet<String> l = new LinkedHashSet<>(); Matcher m = NAMES.matcher(t); while (m.find()) l.add(m.group(1).trim()); return new ArrayList<>(l); }

    private final List<Tok> l = new ArrayList<>(); private int at, skip, gone; private final Function<String, String> look; private final LocalDateTime now; private String lacks = "";
    /** The table "Holidays" of the user, for working days. */
    static List<LocalDate> holidays = List.of();

    private Expr(String t, Function<String, String> look, LocalDateTime now) {
        this.look = look; this.now = now; t = t.stripTrailing(); int i = 0; Matcher m = SPLIT.matcher(t);
        while (i < t.length()) {
            if (!m.region(i, t.length()).lookingAt()) throw new Wrong("I don't understand “" + cut(t.substring(i)) + "”."); i = m.end();
            if (m.group("v") != null) l.add(new Tok('v', m.group("v").trim())); else if (m.group("q") != null) l.add(new Tok('q', m.group("q"))); else if (m.group("q2") != null) l.add(new Tok('q', m.group("q2"))); else if (m.group("q3") != null) l.add(new Tok('q', m.group("q3"))); else if (m.group("d") != null) l.add(new Tok('d', m.group("d"))); else if (m.group("n") != null) l.add(new Tok('n', m.group("n"))); else if (m.group("o") != null) l.add(new Tok('o', m.group("o"))); else l.add(new Tok('w', m.group("w")));
        }
        if (l.isEmpty()) throw new Wrong("There is nothing here.");
    }
    private static String cut(String s) { return s.length() > 40 ? s.substring(0, 40) + "…" : s; }
    static boolean is(String t, Function<String, String> look, LocalDateTime now) { return sure(whole(t, look, now), t); }
    static String text(String t, Function<String, String> look, LocalDateTime now) { return show(whole(t, look, now)); }
    private static Object whole(String t, Function<String, String> look, LocalDateTime now) { Expr e = new Expr(t, look, now); Object v = e.or(); if (e.at < e.l.size()) throw new Wrong("I don't understand “" + e.l.get(e.at).s + "” there."); if (v == UNKNOWN) throw new Missing("There is no {" + e.lacks + "}"); return v; }

    private boolean more(char t) { return at < l.size() && l.get(at).t == t; }
    private boolean word(String w) { if (more('w') && l.get(at).s.equalsIgnoreCase(w)) { at++; return true; } return false; }
    private boolean sign(String s) { if (more('o') && l.get(at).s.equals(s)) { at++; return true; } return false; }
    private static boolean sure(Object v, String what) { if (v instanceof Boolean b) return b; Boolean y = yes(show(v)); if (y == null) throw new Unclear("“" + cut(what) + "” is neither yes nor no: “" + show(v) + "”"); return y; }
    private boolean idle() { return skip > 0 || gone > 0; }
    private interface Part { Object get(); }
    private Object or() { Object a = and(); while (word("or")) a = both(a, this::and, true); return a; }
    private Object and() { Object a = not(); while (word("and")) a = both(a, this::not, false); return a; }
    private Object both(Object a, Part next, boolean ends) {
        if (idle()) { next.get(); return true; } Boolean x = a == UNKNOWN ? null : (Boolean) sure(a, "this");
        if (x != null && x == ends) { skip++; try { next.get(); } finally { skip--; } return ends; }
        Object b = next.get(); Boolean y = b == UNKNOWN ? null : (Boolean) sure(b, "this"); return y != null && y == ends ? (Object) ends : x == null || y == null ? UNKNOWN : (Object) !ends;
    }
    private Object not() { if (word("not")) { Object v = not(); return idle() ? (Object) true : v == UNKNOWN ? UNKNOWN : (Object) !sure(v, "this"); } int g = gone; gone = 0; Object c = compare(); boolean lost = gone > 0; gone = g; return lost ? UNKNOWN : c; }

    private Object compare() {
        if (word("always")) return true; if (word("never")) return false; Object a = sum(); if (at >= l.size()) return a; String op = null;
        if (more('o') && l.get(at).s.matches("=|==|<>|!=|<|>|<=|>=")) op = l.get(at++).s;
        else if (more('w')) for (String o : OPS) { String[] p = o.split(" "); boolean fits = at + p.length <= l.size(); for (int i = 0; fits && i < p.length; i++) fits = l.get(at + i).t == 'w' && l.get(at + i).s.equalsIgnoreCase(p[i]); if (fits) { at += p.length; op = o; break; } }
        if (op == null) return a;
        switch (op) {
            case "is empty": return show(a).isEmpty(); case "is not empty": return !show(a).isEmpty(); case "is a po box": return poBox(show(a)); case "is not a po box": return !poBox(show(a));
            case "is a weekend", "is not a weekend": { if (idle()) return true; LocalDateTime d = date(a); if (d == null) throw new Unclear("“" + show(a) + "” is no date"); return (d.getDayOfWeek().getValue() > 5) == op.equals("is a weekend"); }
            case "is a number": return num(a) != null; case "is not a number": return num(a) == null; case "is a date": return date(a) != null; case "is not a date": return date(a) == null;
            case "is one of", "is not one of": {
                List<Object> x = new ArrayList<>(); if (sign("(")) { do x.add(sum()); while (sign(",")); if (!sign(")")) throw new Wrong("A “)” is missing after the list."); } else for (String s : show(sum()).split("[,;]")) x.add(s.trim());
                boolean hit = false; for (Object y : x) hit |= same(a, y); return hit == op.equals("is one of");
            }
            default:
        }
        if (op.matches("is|is not|=|==") && more('w') && l.get(at).s.matches("(?i)yes|no")) { boolean want = l.get(at++).s.equalsIgnoreCase("yes"); Boolean is = yes(show(a)); boolean eq = is != null && is == want; return op.equals("is not") != eq; }
        Object b = sum(); if (idle()) return true; String s1 = show(a), s2 = show(b), l1 = s1.toLowerCase(Locale.ROOT), l2 = s2.toLowerCase(Locale.ROOT);
        switch (op) {
            case "is", "=", "==": return same(a, b); case "is not", "<>", "!=": return !same(a, b); case "contains": return !l2.isEmpty() && l1.contains(l2); case "does not contain": return l2.isEmpty() || !l1.contains(l2);
            case "starts with": return l1.startsWith(l2); case "does not start with": return !l1.startsWith(l2); case "ends with": return l1.endsWith(l2); case "does not end with": return !l1.endsWith(l2);
            case "matches", "does not match": try { return Pattern.compile(s2, Pattern.CASE_INSENSITIVE).matcher(s1).find() == op.equals("matches"); } catch (PatternSyntaxException e) { throw new Wrong("“" + s2 + "” is no pattern."); }
            default:
        }
        int c; BigDecimal n1 = num(a), n2 = num(b); LocalDateTime d1 = date(a), d2 = date(b); if (n1 != null && n2 != null) c = n1.compareTo(n2); else if (d1 != null && d2 != null) c = d1.toLocalTime().equals(LocalTime.MIDNIGHT) || d2.toLocalTime().equals(LocalTime.MIDNIGHT) ? d1.toLocalDate().compareTo(d2.toLocalDate()) : d1.compareTo(d2); else throw new Unclear("I can't compare “" + cut(s1) + "” with “" + cut(s2) + "”");
        return switch (op) { case "<", "is less than", "is under", "is before" -> c < 0; case "<=", "is at most", "is on or before" -> c <= 0; case ">", "is more than", "is over", "is after" -> c > 0; default -> c >= 0; };
    }
    private static boolean zero(String x) { return x.length() > 1 && x.charAt(0) == '0' && x.charAt(1) != '.'; }
    private static boolean same(Object a, Object b) {
        String x = show(a).trim(), y = show(b).trim(); if (x.equalsIgnoreCase(y)) return true; if (x.isEmpty() || y.isEmpty()) return false; BigDecimal n = num(a), m = num(b); if (n != null && m != null) return n.compareTo(m) == 0 && !zero(x) && !zero(y);
        LocalDateTime d = date(a), e = date(b); return d != null && e != null && d.toLocalDate().equals(e.toLocalDate());
    }

    private Object sum() {
        Object a = times();
        while (more('o') && l.get(at).s.matches("[+-]")) {
            boolean plus = l.get(at++).s.equals("+"); Object b = times(); String u = unit();
            if (u != null) { if (idle()) continue; LocalDateTime d = date(a); BigDecimal n = num(b); if (d == null) throw new Unclear("“" + show(a) + "” is no date"); if (n == null) throw new Unclear("“" + show(b) + "” is no number"); a = move(d, (plus ? 1 : -1) * n.intValue(), u); continue; }
            if (idle()) continue; BigDecimal n = num(a), m = num(b); LocalDateTime d1 = date(a), d2 = date(b);
            if (n != null && m != null) a = plus ? n.add(m) : n.subtract(m); else if (a instanceof LocalDateTime d && m != null) a = d.plusDays(plus ? m.longValue() : -m.longValue()); else if (plus) a = show(a) + show(b); else if (d1 != null && d2 != null) a = BigDecimal.valueOf(ChronoUnit.DAYS.between(d2.toLocalDate(), d1.toLocalDate())); else throw new Unclear("I can't take “" + cut(show(b)) + "” from “" + cut(show(a)) + "”");
        }
        return a;
    }
    private String unit() { if (more('w')) { String w = l.get(at).s.toLowerCase(Locale.ROOT); if (w.matches("business|working") && at + 1 < l.size() && l.get(at + 1).s.toLowerCase(Locale.ROOT).matches("days?")) { at += 2; return "business"; } if (w.matches("(?:day|hour|week|month|minute)s?")) { at++; return w.replaceAll("s$", ""); } } return null; }
    private static LocalDateTime move(LocalDateTime d, int n, String u) { switch (u) { case "day": return d.plusDays(n); case "hour": return d.plusHours(n); case "minute": return d.plusMinutes(n); case "week": return d.plusWeeks(n); case "month": return d.plusMonths(n); default: int s = Integer.signum(n); for (int i = 0; i < Math.abs(n);) { d = d.plusDays(s); if (works(d.toLocalDate())) i++; } return d; } }
    private static LocalDate nth(int y, int m, DayOfWeek w, int n) { LocalDate x = LocalDate.of(y, m, 1); while (x.getDayOfWeek() != w) x = x.plusDays(1); return x.plusDays(7L * (n - 1)); }
    static boolean works(LocalDate d) {
        if (d.getDayOfWeek().getValue() > 5 || holidays.contains(d)) return false; LocalDate may = LocalDate.of(d.getYear(), 5, 31); while (may.getDayOfWeek() != DayOfWeek.MONDAY) may = may.minusDays(1); int md = d.getMonthValue() * 100 + d.getDayOfMonth();
        return !(md == 101 || md == 704 || md == 1225 || d.equals(may) || d.equals(nth(d.getYear(), 9, DayOfWeek.MONDAY, 1)) || d.equals(nth(d.getYear(), 11, DayOfWeek.THURSDAY, 4)));
    }
    private static BigDecimal need(Object v) { BigDecimal n = num(v); if (n == null) throw new Unclear("“" + cut(show(v)) + "” is no number"); return n; }
    private static LocalDateTime needDate(Object v) { LocalDateTime d = date(v); if (d == null) throw new Unclear("“" + cut(show(v)) + "” is no date"); return d; }
    private Object times() {
        Object a = one(); while (more('o') && l.get(at).s.matches("[*/]")) { boolean mul = l.get(at++).s.equals("*"); Object b = one(); if (idle()) continue; BigDecimal n = need(a), m = need(b); if (!mul && m.signum() == 0) throw new Unclear("I can't divide by nothing"); a = mul ? n.multiply(m) : n.divide(m, MathContext.DECIMAL64); } return a;
    }
    private Object one() {
        if (at >= l.size()) throw new Wrong("Something is missing at the end."); Tok t = l.get(at++);
        switch (t.t) {
            case 'q': return t.s; case 'n': return num(t.s); case 'd': return date(t.s); case 'v': { String v = look.apply(t.s); if (v == null && skip == 0) { gone++; lacks = t.s; } return v == null ? "" : v; }
            case 'o': if (t.s.equals("(")) { Object v = or(); if (v == UNKNOWN) { gone++; v = ""; } if (!sign(")")) throw new Wrong("A “)” is missing."); return v; } if (t.s.equals("-")) { Object v = one(); return idle() ? BigDecimal.ZERO : need(v).negate(); } break;
            default:
                String w = t.s.toLowerCase(Locale.ROOT); if (sign("(")) { List<Object> x = new ArrayList<>(); if (!sign(")")) { do { Object v = or(); if (v == UNKNOWN) { gone++; v = ""; } x.add(v); } while (sign(",")); if (!sign(")")) throw new Wrong("A “)” is missing after " + t.s + "."); } return call(w, x); }
                switch (w) { case "today": return now.toLocalDate().atStartOfDay(); case "now": return now; case "tomorrow": return now.toLocalDate().plusDays(1).atStartOfDay(); case "yesterday": return now.toLocalDate().minusDays(1).atStartOfDay(); case "yes": return true; case "no": return false; default: }
                if (at < 2 && l.size() > 1 || w.matches("and|or|not|is")) throw new Wrong("Write {" + t.s + "} for a value, or “" + t.s + "” in quotes for the word."); return t.s;
        }
        throw new Wrong("I don't understand “" + t.s + "” there.");
    }

    private Object call(String f, List<Object> x) {
        int[] k = switch (f) { case "min", "max", "join", "first" -> new int[] {1, 20}; case "round", "text" -> new int[] {1, 2}; case "up", "down", "abs", "number", "lower", "upper", "trim", "length", "date", "weekday", "digits", "zip", "state" -> new int[] {1, 1}; case "left", "right", "find", "days", "business_days", "fits" -> new int[] {2, 2}; case "mid", "replace", "part", "if" -> new int[] {3, 3}; default -> throw new Wrong("There is no function “" + f + "”."); };
        if (x.size() < k[0] || x.size() > k[1]) throw new Wrong(f + "(…) needs " + (k[0] == k[1] ? "" + k[0] : k[0] + " to " + k[1]) + " values."); if (idle()) return "1"; Object a = x.get(0); String s = show(a);
        switch (f) {
            case "min": return x.stream().map(Expr::need).min(BigDecimal::compareTo).get(); case "max": return x.stream().map(Expr::need).max(BigDecimal::compareTo).get(); case "round": return need(a).setScale(x.size() > 1 ? Math.max(0, Math.min(10, need(x.get(1)).intValue())) : 0, RoundingMode.HALF_UP); case "up": return need(a).setScale(0, RoundingMode.CEILING); case "down": return need(a).setScale(0, RoundingMode.FLOOR); case "abs": return need(a).abs(); case "number": return need(a);
            case "text": if (x.size() == 1) return s; try { if (!(a instanceof LocalDateTime) && num(a) != null) return new java.text.DecimalFormat(show(x.get(1)), java.text.DecimalFormatSymbols.getInstance(Locale.ROOT)) {{ setRoundingMode(RoundingMode.HALF_UP); }}.format(num(a)); return format(needDate(a), show(x.get(1))); } catch (IllegalArgumentException e) { throw new Unclear("“" + show(x.get(1)) + "” is no format"); }
            case "lower": return s.toLowerCase(Locale.ROOT); case "upper": return s.toUpperCase(Locale.ROOT); case "trim": return s.trim(); case "length": return BigDecimal.valueOf(s.length()); case "left": return s.substring(0, clamp(need(x.get(1)).intValue(), s.length())); case "right": return s.substring(s.length() - clamp(need(x.get(1)).intValue(), s.length())); case "mid": { int i = clamp(need(x.get(1)).intValue() - 1, s.length()); return s.substring(i, i + clamp(need(x.get(2)).intValue(), s.length() - i)); }
            case "replace": return show(x.get(1)).isEmpty() ? s : Pattern.compile(Pattern.quote(show(x.get(1))), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(s).replaceAll(Matcher.quoteReplacement(show(x.get(2)))); case "part": { String by = show(x.get(1)); String[] p = by.isEmpty() ? new String[] {s} : s.split(Pattern.quote(by), -1); int i = need(x.get(2)).intValue(); i = i < 0 ? p.length + i : i - 1; return i >= 0 && i < p.length ? p[i].trim() : ""; } case "join": { StringBuilder b = new StringBuilder(); for (Object o : x) b.append(show(o)); return b.toString(); }
            case "find": try { Matcher m = Pattern.compile(show(x.get(1)), Pattern.CASE_INSENSITIVE).matcher(s); return !m.find() ? "" : m.groupCount() > 0 ? m.group(1) == null ? "" : m.group(1) : m.group(); } catch (PatternSyntaxException e) { throw new Wrong("“" + show(x.get(1)) + "” is no pattern."); }
            case "date": return needDate(a); case "days": return BigDecimal.valueOf(ChronoUnit.DAYS.between(needDate(a).toLocalDate(), needDate(x.get(1)).toLocalDate())); case "business_days": { LocalDate p = needDate(a).toLocalDate(), q = needDate(x.get(1)).toLocalDate(); long n = ChronoUnit.DAYS.between(p, q); if (Math.abs(n) > 4000) throw new Unclear("Those days are too far apart"); int g = Long.signum(n), c = 0; while (!p.equals(q)) { p = p.plusDays(g); if (works(p)) c += g; } return BigDecimal.valueOf(c); }
            case "weekday": return needDate(a).getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH); case "if": return sure(a, "this") ? x.get(1) : x.get(2); case "first": for (Object o : x) if (!show(o).isBlank()) return o; return ""; case "digits": return s.replaceAll("\\D", "");
            case "fits": { String list = show(x.get(1)); if (list.isBlank()) return true; for (String e : list.split("[,;]")) { e = e.trim(); if (e.equalsIgnoreCase("any")) return true; if (e.isEmpty()) continue; boolean all = true; for (String p : e.split(" ")) all &= Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(p) + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE).matcher(s).find(); if (all) return true; } return false; }
            case "zip": return zip(s); default: return state(s);
        }
    }
    private static int clamp(int i, int most) { return Math.max(0, Math.min(i, most)); }
    /** The formats are written as in the Windows app: MM/dd/yyyy, ddd, tt. */
    static String format(LocalDateTime d, String f) { String j = f.replace("tt", "a").replace("dddd", "\u0001").replace("ddd", "\u0002").replace("\u0001", "EEEE").replace("\u0002", "EEE").replace("yyyy", "uuuu").replaceAll("(?<!u)yy(?!y)", "uu"); return DateTimeFormatter.ofPattern(j, Locale.ENGLISH).format(d); }

    // ---- What things are

    static String show(Object v) { if (v == null) return ""; if (v instanceof Boolean b) return b ? "yes" : "no"; if (v instanceof BigDecimal d) { d = d.setScale(Math.min(12, Math.max(0, d.scale())), RoundingMode.HALF_UP).stripTrailingZeros(); return d.signum() == 0 ? "0" : d.toPlainString(); } if (v instanceof LocalDateTime t) return DateTimeFormatter.ofPattern(t.toLocalTime().equals(LocalTime.MIDNIGHT) ? "uuuu-MM-dd" : "uuuu-MM-dd HH:mm").format(t); return v.toString(); }
    private static Boolean yes(String s) { return switch (s.trim().toLowerCase(Locale.ROOT)) { case "yes", "true", "1", "y", "on", "checked" -> true; case "no", "false", "0", "n", "off", "unchecked" -> false; default -> null; }; }
    private static final Pattern MONEY = Pattern.compile("^(?:CA|US|C|A)?\\$|^[€£₹]|^(?:USD|CAD|INR|EUR|GBP|Rs\\.?)\\s*|\\s*(?:USD|CAD|INR|EUR|GBP|%|lbs?|kg|oz|units?|pcs|pieces|cases?|each|ea|days?|in|cm)\\.?$", Pattern.CASE_INSENSITIVE);
    static BigDecimal num(Object v) {
        if (v instanceof BigDecimal d) return d; if (v == null || v instanceof LocalDateTime || v instanceof Boolean) return null; String s = show(v).trim(); if (s.isEmpty() || s.length() > 40) return null; boolean neg = s.startsWith("(") && s.endsWith(")"); if (neg) s = s.substring(1, s.length() - 1); s = MONEY.matcher(s).replaceAll("").trim();
        if (!s.matches("-?\\$?(?:\\d{1,3}(?:,\\d{3})+|\\d+)?(?:\\.\\d+)?") || !s.matches(".*\\d.*")) return null; BigDecimal d = new BigDecimal(s.replace(",", "").replace("$", "")); return neg ? d.negate() : d;
    }
    private static final List<DateTimeFormatter> DAYS = new ArrayList<>(), LATE = new ArrayList<>(); private static final int YEAR = LocalDate.now().getYear();
    private static DateTimeFormatter made(String p) { DateTimeFormatterBuilder b = new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p); if (!p.contains("u")) b.parseDefaulting(ChronoField.YEAR, YEAR); return b.toFormatter(Locale.ENGLISH); }
    static { for (String d : new String[] { "uuuu-M-d", "uuuu/M/d", "M/d/uuuu", "M/d/uu", "MMM d, uuuu", "MMMM d, uuuu", "MMM d uuuu", "MMMM d uuuu", "d MMM uuuu", "d MMMM uuuu", "d-MMM-uuuu", "d-MMM-uu", "MMM d", "MMMM d", "d MMM", "uuuuMMdd" }) DAYS.add(made(d)); for (String d : new String[] { "d/M/uuuu", "d-M-uuuu", "d.M.uuuu" }) LATE.add(made(d)); }
    private static final Pattern TIME = Pattern.compile("(?:[T ]|, )(\\d{1,2}):(\\d\\d)(?::(\\d\\d))?(?: ?([AP]M))?$", Pattern.CASE_INSENSITIVE);
    static LocalDateTime date(Object v) {
        if (v instanceof LocalDateTime d) return d; if (v == null || v instanceof BigDecimal || v instanceof Boolean) return null; String s = show(v).trim().replaceAll("\\s+", " "); if (s.length() < 5 || s.length() > 48 || !s.matches(".*\\d.*")) return null;
        s = s.replaceAll("(?:\\.\\d+)?(?: ?(?:[PMCE][SD]?T|UTC|GMT|Z|[+-]\\d\\d:?\\d\\d))$", "").replaceAll("(\\d)(?:st|nd|rd|th)\\b", "$1").replace("a.m.", "AM").replace("p.m.", "PM").replace(" at ", " ").replaceAll("\\bSept\\b", "Sep"); if (s.matches("\\d+(?:\\.\\d+)?") && !s.matches("20\\d{6}")) return null;
        LocalTime t = LocalTime.MIDNIGHT; Matcher m = TIME.matcher(s); if (m.find()) { int h = Integer.parseInt(m.group(1)), mi = Integer.parseInt(m.group(2)); if (m.group(4) != null) h = h % 12 + (m.group(4).equalsIgnoreCase("PM") ? 12 : 0); if (h > 23 || mi > 59) return null; t = LocalTime.of(h, mi, m.group(3) == null ? 0 : Math.min(59, Integer.parseInt(m.group(3)))); s = s.substring(0, m.start()); }
        s = s.replaceFirst("(?i)^(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*,? ", ""); for (List<DateTimeFormatter> k : List.of(DAYS, LATE)) for (DateTimeFormatter f : k) try { return LocalDate.parse(s, f).atTime(t); } catch (DateTimeParseException ignored) { } return null;
    }
    private static final Pattern BOX = Pattern.compile("\\bp\\s*\\.?\\s*o\\s*\\.?\\s*(?:box|bx|b\\.)\\s*(?:#|no\\.?\\s*)?\\s*[\\dA-Z]*\\d|\\bpost(?:al)?\\s+(?:office\\s+)?box\\b|\\bpob\\s*#?\\d|^\\s*box\\s+#?\\d+|[,\\n]\\s*box\\s+#?\\d+|\\b(?:APO|FPO|DPO)\\b,?\\s*(?:AA|AE|AP)\\b|\\bcasier\\s+postal\\b|\\bC\\.\\s?P\\.\\s*\\d|\\bCP\\s+\\d{2,}\\b|\\bstn\\s+main\\b.*\\bbox\\b", Pattern.CASE_INSENSITIVE);
    static boolean poBox(String a) { return BOX.matcher(a).find(); }
    private static String zip(String a) { Matcher m = Pattern.compile("\\b([A-Z]\\d[A-Z])[ -]?(\\d[A-Z]\\d)\\b", Pattern.CASE_INSENSITIVE).matcher(a); if (m.find()) return (m.group(1) + " " + m.group(2)).toUpperCase(Locale.ROOT); m = Pattern.compile("\\b(\\d{5})(?:-\\d{4})?\\b(?!.*\\b\\d{5}\\b)", Pattern.DOTALL).matcher(a); return m.find() ? m.group(1) : ""; }
    private static final Map<String, String> STATES = new TreeMap<>(); static { for (String x : "AL Alabama,AK Alaska,AZ Arizona,AR Arkansas,CA California,CO Colorado,CT Connecticut,DE Delaware,DC District of Columbia,FL Florida,GA Georgia,HI Hawaii,ID Idaho,IL Illinois,IN Indiana,IA Iowa,KS Kansas,KY Kentucky,LA Louisiana,ME Maine,MD Maryland,MA Massachusetts,MI Michigan,MN Minnesota,MS Mississippi,MO Missouri,MT Montana,NE Nebraska,NV Nevada,NH New Hampshire,NJ New Jersey,NM New Mexico,NY New York,NC North Carolina,ND North Dakota,OH Ohio,OK Oklahoma,OR Oregon,PA Pennsylvania,RI Rhode Island,SC South Carolina,SD South Dakota,TN Tennessee,TX Texas,UT Utah,VT Vermont,VA Virginia,WA Washington,WV West Virginia,WI Wisconsin,WY Wyoming,PR Puerto Rico,GU Guam,VI Virgin Islands,AS American Samoa,MP Northern Mariana Islands,AA Armed Forces Americas,AE Armed Forces Europe,AP Armed Forces Pacific,AB Alberta,BC British Columbia,MB Manitoba,NB New Brunswick,NL Newfoundland and Labrador,NS Nova Scotia,NT Northwest Territories,NU Nunavut,ON Ontario,PE Prince Edward Island,QC Quebec,SK Saskatchewan,YT Yukon".split(",")) STATES.put(x.substring(0, 2), x.substring(3)); }
    private static String state(String a) {
        Matcher m = Pattern.compile("\\b([A-Za-z]{2})\\.?,?\\s+(?:\\d{5}(?:-\\d{4})?|[A-Za-z]\\d[A-Za-z][ -]?\\d[A-Za-z]\\d)\\b").matcher(a); if (m.find() && STATES.containsKey(m.group(1).toUpperCase(Locale.ROOT))) return m.group(1).toUpperCase(Locale.ROOT); String t = a.trim().toUpperCase(Locale.ROOT); if (t.length() == 2 && STATES.containsKey(t)) return t;
        String best = ""; int where = -1, len = 0; for (Map.Entry<String, String> s : STATES.entrySet()) { Matcher q = Pattern.compile("\\b" + s.getValue() + "\\b", Pattern.CASE_INSENSITIVE).matcher(a); while (q.find()) if (q.start() > where || q.start() == where && s.getValue().length() > len) { where = q.start(); len = s.getValue().length(); best = s.getKey(); } } return best;
    }
}
