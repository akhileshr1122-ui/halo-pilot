package com.haloapps.pilot;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** When a bot's work is due: "every hour", "every 3 days at 9", "in 2 hours". The same words and the same answers as in the Windows app, or two devices would not agree on what is one and the same work. */
final class Times {
    private static final List<String> DAYS = List.of("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday");
    private static final Map<String, String> NUMBERS = Map.ofEntries(Map.entry("one", "1"), Map.entry("two", "2"), Map.entry("three", "3"), Map.entry("four", "4"), Map.entry("five", "5"), Map.entry("six", "6"), Map.entry("seven", "7"), Map.entry("eight", "8"), Map.entry("ten", "10"), Map.entry("twelve", "12"), Map.entry("fifteen", "15"), Map.entry("twenty", "20"), Map.entry("thirty", "30"), Map.entry("other", "2"), Map.entry("second", "2"), Map.entry("couple of", "2"));
    private static final Pattern NUMBER = Pattern.compile("\\b(" + String.join("|", NUMBERS.keySet()) + ")\\b(?= (?:min|hour|hr|day|week|mon|tue|wed|thu|fri|sat|sun))");
    private static final Pattern LATER = Pattern.compile("^(?:once )?(?:in|after) (\\d{1,3}) ?(minutes?|mins?|hours?|hrs?|days?|weeks?)(?: from now)?$|^(\\d{1,3}) ?(minutes?|mins?|hours?|hrs?|days?|weeks?) from now$");
    private static final Pattern EACH = Pattern.compile("^(?:check |again )?(?:every|each) (?:(\\d{1,3}) ?)?(minutes?|mins?|hours?|hrs?|days?|weeks?|mon(?:days?)?|tue(?:s(?:days?)?)?|wed(?:nesdays?)?|thu(?:rs(?:days?)?)?|fri(?:days?)?|sat(?:urdays?)?|sun(?:days?)?)\\b(.*)$");
    private static final Pattern CLOCK = Pattern.compile("\\b(?:at |around )?(\\d{1,2})(?::(\\d\\d))? ?(am|pm)?\\s*$"), ISO = Pattern.compile("\\d{4}-\\d\\d-\\d\\d"), WINDOW = Pattern.compile("(?:from|between) (.+?) (?:to|and|until|till|-) (\\d{1,2}(?::\\d\\d)? ?(?:am|pm)?|noon)");
    private Times() { }

    private static String say(String when) {
        String t = when.toLowerCase(Locale.ROOT).replaceAll("(?<=[ap])\\.(?=m)|(?<=m)\\.|,", " ").replaceAll("\\s+", " ").trim().replaceAll("\\.+$", "").replaceAll("\\b([ap]) m\\b", "$1m");
        t = t.replaceAll("\\bhalf an hour\\b|\\bhalf hour\\b", "30 minutes").replaceAll("\\ban hour and a half\\b", "90 minutes").replaceAll("\\bhourly\\b", "every hour");
        return NUMBER.matcher(t).replaceAll(m -> NUMBERS.get(m.group())).replaceAll("\\b(?:a|an) (?=(?:min|hour|hr|day|week))", "1 ");
    }
    private static Duration length(int n, String unit) { return switch (unit.charAt(0)) { case 'm' -> Duration.ofMinutes(n); case 'h' -> Duration.ofHours(n); case 'd' -> Duration.ofDays(n); default -> Duration.ofDays(7L * n); }; }
    private static LocalTime clock(String t) {
        Matcher c = CLOCK.matcher(t); if (!c.find()) return t.matches("(?s).*\\bnoon$") ? LocalTime.NOON : null;
        int h = Integer.parseInt(c.group(1)), m = c.group(2) != null ? Integer.parseInt(c.group(2)) : 0; String a = c.group(3); if (a != null && (h < 1 || h > 12)) return null; if ("pm".equals(a) && h < 12) h += 12; if ("am".equals(a) && h == 12) h = 0; return h > 23 || m > 59 ? null : LocalTime.of(h, m);
    }
    private static Set<Integer> on(String t) { Set<Integer> s = new TreeSet<>(); for (int i = 0; i < 7; i++) { String d = DAYS.get(i); if (Pattern.compile("\\b" + d.substring(0, 3) + "(?:" + d.substring(3) + ")?s?\\b").matcher(t).find()) s.add(i + 1); } if (Pattern.compile("\\bweekdays?\\b|\\bworking days?\\b").matcher(t).find()) for (int i = 1; i < 6; i++) s.add(i); return s; }
    private static int day(LocalDateTime d) { return d.getDayOfWeek().getValue(); }

    /** It happens one time only: "in 1 hour", "tomorrow at 9", "on 2027-01-15 at 9". */
    static boolean once(String when) { String t = say(when); return LATER.matcher(t).find() || Pattern.compile("^(?:once |on )?(?:today|tonight|tomorrow|next [a-z]+day|\\d{4}-\\d\\d-\\d\\d)\\b").matcher(t).find(); }
    static LocalDateTime next(String when, LocalDateTime after) { return next(when, after, null); }
    /** `last` is when it was due before: "every 3 days" counts from there. Null when these words say no time. */
    static LocalDateTime next(String when, LocalDateTime after, LocalDateTime last) {
        String t = say(when); if (t.isEmpty()) return null; Matcher l = LATER.matcher(t);
        if (l.find()) { if (last != null) return null; int n = Integer.parseInt(l.group(1) != null ? l.group(1) : l.group(3)); return n == 0 ? null : after.plus(length(n, l.group(2) != null ? l.group(2) : l.group(4))); }
        if (once(t)) {
            LocalTime c = clock(ISO.matcher(t).replaceAll("")); if (last != null || c == null) return null; LocalDate d; Matcher iso = ISO.matcher(t), nd = Pattern.compile("\\bnext ([a-z]+day)\\b").matcher(t);
            if (iso.find()) try { d = LocalDate.parse(iso.group()); } catch (DateTimeParseException e) { return null; } else if (t.contains("tomorrow")) d = after.toLocalDate().plusDays(1); else if (nd.find()) { int k = DAYS.indexOf(nd.group(1)) + 1; if (k == 0) return null; d = after.toLocalDate().plusDays((k - day(after) + 6 + 7) % 7 + 1); } else d = after.toLocalDate();
            LocalDateTime x = d.atTime(c); return x.isAfter(after) ? x : null;
        }
        Matcher e = EACH.matcher(t); if (e.find()) {
            int n = e.group(1) != null ? Integer.parseInt(e.group(1)) : 1; String unit = e.group(2); if (unit.length() > 3) unit = unit.substring(0, 3); String rest = e.group(3).trim(); if (n == 0) return null;
            if (unit.matches("min|hou|hrs?")) {
                Duration step = length(n, unit); if (step.compareTo(Duration.ofMinutes(5)) < 0) return null; Matcher w = WINDOW.matcher(rest); LocalTime a = null, b = null; boolean win = w.find(); if (win) { a = clock(w.group(1)); b = clock(w.group(2)); if (a == null || b == null || !b.isAfter(a)) return null; }
                Set<Integer> days = on(win ? rest.substring(0, w.start()) + rest.substring(w.end()) : rest); if (!win && days.isEmpty() && !rest.isEmpty()) return null; LocalDateTime x = (last != null ? last : after).plus(step); while (!x.isAfter(after)) x = x.plus(step);
                for (int i = 0; i < 5000; i++) { boolean day = days.isEmpty() || days.contains(day(x)); LocalTime c = x.toLocalTime(); if (day && (a == null || !c.isBefore(a) && !c.isAfter(b))) return x; if (a != null && (c.isAfter(b) || !day)) x = x.toLocalDate().plusDays(1).atTime(a); else if (a != null && c.isBefore(a)) x = x.toLocalDate().atTime(a); else x = x.plus(step); } return null;
            }
            if (n > 1) {
                Set<Integer> on = new TreeSet<>(); if (!unit.matches("day|wee")) for (int i = 0; i < 7; i++) if (DAYS.get(i).startsWith(unit)) on.add(i + 1); on.addAll(on(rest)); if (on.size() > 1 || unit.equals("day") && !on.isEmpty()) return null; LocalTime c = clock(rest); if (c == null && !rest.isEmpty()) return null; int gap = unit.equals("day") ? n : 7 * n;
                if (last != null) { LocalDateTime y = last.toLocalDate().plusDays(gap).atTime(c != null ? c : last.toLocalTime()); while (!y.isAfter(after)) y = y.plusDays(gap); return y; }
                if (c == null) return after.plusDays(gap); for (int i = 0; i < 8; i++) { LocalDateTime y = after.toLocalDate().plusDays(i).atTime(c); if (y.isAfter(after) && (on.isEmpty() || on.contains(day(y)))) return y; } return null;
            }
            if (unit.equals("wee") && on(rest).isEmpty()) { LocalTime c = clock(rest); if (c == null && !rest.isEmpty()) return null; if (last != null) { LocalDateTime y = last; while (!y.isAfter(after)) y = y.plusDays(7); return y; } if (c == null) return after.plusDays(7); LocalDateTime y = after.toLocalDate().atTime(c); return y.isAfter(after) ? y : y.plusDays(1); }
        }
        if (Pattern.compile("\\b(?:every month|monthly)\\b").matcher(t).find() && !Pattern.compile("\\d(?:st|nd|rd|th)\\b").matcher(t).find()) t = t.replaceFirst("\\b(?:every month|monthly)\\b", "every month on the 1st");
        return Logic.next(t, after);
    }
}
