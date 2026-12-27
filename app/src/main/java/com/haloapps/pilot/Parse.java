package com.haloapps.pilot;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Understands the simple things people ask a phone, without the internet: sums, times, dates, alarms, switches. */
final class Parse {
    /** kind: math, time, date, battery, alarm, timer, remind, event, cancel, list, set, volume, media, call, text. */
    record Act(String kind, String name, String text, LocalDateTime at, double number) {
        Act(String kind, String name) { this(kind, name, "", null, 0); }
    }

    // ---- Numbers in words

    private static final List<String> ONES = List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen");
    private static final List<String> TENS = List.of("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety");
    private static final java.util.Map<String, Long> BIG = java.util.Map.of("hundred", 100L, "thousand", 1000L, "lakh", 100_000L, "million", 1_000_000L, "crore", 10_000_000L, "billion", 1_000_000_000L);

    /** "two hundred and five point five" is 205.5; "seven thirty" stays two numbers. */
    static String digits(String t) {
        String[] w = t.toLowerCase(Locale.ROOT).replaceAll("(\\d),(\\d{3})\\b", "$1$2").replaceAll("(?<=[a-z])-(?=[a-z])", " ").trim().split("\\s+");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < w.length; ) {
            boolean a = (w[i].equals("a") || w[i].equals("an")) && i + 1 < w.length && BIG.containsKey(w[i + 1]);
            if (!a && small(w[i]) < 0) { out.add(w[i++]); continue; }
            double all = 0, part = a ? 1 : small(w[i]);
            boolean open = !a && part >= 20 && part < 100 && part % 10 == 0 && TENS.contains(w[i]);
            i++;
            while (i < w.length) {
                boolean and = w[i].equals("and") && i + 1 < w.length && small(w[i + 1]) >= 0 && (part >= 100 || all > 0) && part % 100 == 0;
                String x = and ? w[i + 1] : w[i];
                if (BIG.containsKey(x)) { long b = BIG.get(x); if (b == 100) part *= 100; else { all += part * b; part = 0; } open = false; i++; continue; }
                double n = small(x);
                if (n < 0) break;
                if (open && n > 0 && n < 10) { part += n; open = false; }
                else if (part % 100 == 0 && (part > 0 || all > 0) && n < 100) { part += n; open = n >= 20 && TENS.contains(x); }
                else break;
                i += and ? 2 : 1;
            }
            String s = show(all + part);
            if (i + 1 < w.length && w[i].equals("point") && small(w[i + 1]) >= 0) { i++; StringBuilder f = new StringBuilder(); while (i < w.length && small(w[i]) >= 0 && small(w[i]) == Math.rint(small(w[i]))) f.append((long) small(w[i++])); s += "." + f; }
            out.add(s);
        }
        return String.join(" ", out);
    }

    private static double small(String w) {
        int i = ONES.indexOf(w);
        if (i >= 0) return i;
        i = TENS.indexOf(w);
        if (i >= 2) return i * 10;
        return w.matches("\\d+(\\.\\d+)?") ? Double.parseDouble(w) : -1;
    }

    static String show(double n) {
        if (n == Math.rint(n) && Math.abs(n) < 1e15) return String.valueOf((long) n);
        java.math.BigDecimal b = new java.math.BigDecimal(n).round(new java.math.MathContext(Math.abs(n) >= 1 ? 8 : 4)).setScale(Math.abs(n) >= 1 ? 2 : 6, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        return b.toPlainString();
    }

    // ---- Sums

    private static final String N = "(-?\\d+(?:\\.\\d+)?)";

    /** The answer in words, or null when this is not a sum. */
    static String math(String said) {
        String t = digits(clean(said)).replaceFirst("^(?:what is|what's|whats|what are|how much is|how much are|calculate|compute|work out|tell me|solve|how many is) ", "").replaceAll("\\bthe\\b ?", "");
        Matcher m;
        if ((m = Pattern.compile(N + " ?(?:percent|%) off (?:of )?\\$?" + N + "(?: dollars)?").matcher(t)).matches()) return say(num(m, 2) * (1 - num(m, 1) / 100));
        if ((m = Pattern.compile("add " + N + " (?:and|to|plus) " + N).matcher(t)).matches()) return say(num(m, 1) + num(m, 2));
        if ((m = Pattern.compile("(?:subtract|take) " + N + " from " + N).matcher(t)).matches()) return say(num(m, 2) - num(m, 1));
        if ((m = Pattern.compile("(?:multiply) " + N + " (?:and|by|with|times) " + N).matcher(t)).matches()) return say(num(m, 1) * num(m, 2));
        if ((m = Pattern.compile("divide " + N + " by " + N).matcher(t)).matches()) return num(m, 2) == 0 ? "You can't divide by zero" : say(num(m, 1) / num(m, 2));
        String unit = units(t);
        if (unit != null) return unit;
        String e = " " + t.replaceAll("[?$=]", " ") + " ";
        e = e.replaceAll("\\bhalf of\\b", "0.5 *").replaceAll("\\bsquare root of ?" + N, "($1^0.5)").replaceAll("(?:percent|%) of\\b", "/ 100 *").replaceAll("\\b(?:to the )?power of\\b|\\braised to\\b", "^").replaceAll("\\bsquared\\b", "^ 2").replaceAll("\\bcubed\\b", "^ 3")
            .replaceAll("\\b(?:plus|added to)\\b", "+").replaceAll("\\bminus\\b", "-").replaceAll("\\b(?:times|multiplied by|multiply by|into)\\b|(?<=\\d) ?x ?(?=\\d)", "*").replaceAll("\\b(?:divided by|divide by|over)\\b|÷", "/").replaceAll("×", "*").replaceAll("\\b(?:dollars?|rupees|equals?(?: to)?)\\b", " ").trim();
        if (!e.matches("[-\\d.+*/^() ]+") || !e.matches(".*\\d.*[-+*/^].*\\d.*") || e.matches(".*\\d\\s+\\d.*")) return null;
        try { double v = new Sum(e.replace(" ", "")).all(); return Double.isFinite(v) ? say(v) : "You can't divide by zero"; } catch (RuntimeException x) { return null; }
    }

    private static double num(Matcher m, int g) { return Double.parseDouble(m.group(g)); }
    private static String say(double v) { return "That's " + show(v); }

    private static final class Sum {
        final String s; int i;
        Sum(String s) { this.s = s; }
        double all() { double v = add(); if (i < s.length()) throw new IllegalArgumentException(); return v; }
        double add() { double v = mul(); while (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) v = s.charAt(i++) == '+' ? v + mul() : v - mul(); return v; }
        double mul() { double v = pow(); while (i < s.length() && (s.charAt(i) == '*' || s.charAt(i) == '/')) v = s.charAt(i++) == '*' ? v * pow() : v / pow(); return v; }
        double pow() { double v = one(); if (i < s.length() && s.charAt(i) == '^') { i++; return Math.pow(v, pow()); } return v; }
        double one() {
            if (s.charAt(i) == '-') { i++; return -one(); }
            if (s.charAt(i) == '(') { i++; double v = add(); if (s.charAt(i++) != ')') throw new IllegalArgumentException(); return v; }
            int a = i; while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
            return Double.parseDouble(s.substring(a, i));
        }
    }

    private static final Object[][] UNITS = {{"kilometers?|kilometres?|kms?", 1000., "l", "kilometres"}, {"miles?", 1609.344, "l", "miles"}, {"centimeters?|centimetres?|cms?", .01, "l", "centimetres"}, {"meters?|metres?", 1., "l", "metres"}, {"inch(?:es)?", .0254, "l", "inches"}, {"feet|foot", .3048, "l", "feet"}, {"yards?", .9144, "l", "yards"},
        {"kilograms?|kilos?|kgs?", 1000., "w", "kilograms"}, {"grams?", 1., "w", "grams"}, {"pounds?|lbs?", 453.59237, "w", "pounds"}, {"ounces?", 28.349523, "w", "ounces"}, {"lit(?:er|re)s?", 1., "v", "litres"}, {"gallons?", 3.785411784, "v", "US gallons"}, {"cups?", .2365882365, "v", "cups"}, {"hours?", 60., "t", "hours"}, {"minutes?", 1., "t", "minutes"}, {"days?", 1440., "t", "days"}, {"celsius|centigrade", 0., "c", "degrees Celsius"}, {"fahrenheit", 0., "f", "degrees Fahrenheit"}};

    private static Object[] unit(String w) { for (Object[] u : UNITS) if (w.matches((String) u[0])) return u; return null; }

    private static String units(String t) {
        Matcher m = Pattern.compile("(?:convert )?" + N + " (?:degrees? )?([a-z]+) (?:in|to|into) (?:degrees? )?([a-z]+)").matcher(t), h = Pattern.compile("how many ([a-z]+) (?:are |is )?(?:there )?(?:in|is) (?:" + N + "|an?) (?:degrees? )?([a-z]+)").matcher(t);
        double v; Object[] a, b;
        if (m.matches()) { v = num(m, 1); a = unit(m.group(2)); b = unit(m.group(3)); }
        else if (h.matches()) { v = h.group(2) == null ? 1 : num(h, 2); b = unit(h.group(1)); a = unit(h.group(3)); }
        else return null;
        if (a == null || b == null) return null;
        if (a[2].equals("c") && b[2].equals("f")) return "That's " + show(Math.round((v * 9 / 5 + 32) * 10) / 10.) + " " + b[3];
        if (a[2].equals("f") && b[2].equals("c")) return "That's " + show(Math.round((v - 32) * 50 / 9) / 10.) + " " + b[3];
        return a[2].equals(b[2]) && !a[2].equals("c") && !a[2].equals("f") ? "That's " + show(v * (double) a[1] / (double) b[1]) + " " + b[3] : null;
    }

    // ---- Times

    /** A time in what was said, and what is left without it. `exact` is false when only a day was named. */
    record When(LocalDateTime at, String rest, boolean exact) { }

    private static final String MONTHS = "january|february|march|april|may|june|july|august|september|october|november|december", DAYS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday";

    private static String clean(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("\\b([ap])[. ]?m\\b\\.?", "$1m").replaceAll("[,!?]", " ").replaceAll("\\.(?=\\s|$)", " ").replace("o'clock", " ").replaceAll("(\\d)(am|pm)\\b", "$1 $2").replaceAll("\\s+", " ").trim();
    }

    /** `early`: seven means seven in the morning, as for an alarm. Null when no time was said. */
    static When when(String said, LocalDateTime now, boolean early) {
        String t = " " + digits(clean(said)).replaceAll("(\\d{1,2})(?:st|nd|rd|th)\\b", "$1") + " ";
        Matcher m = Pattern.compile(" (?:in|after|for) (?:(an?|half an|\\d+(?:\\.\\d+)?) (seconds?|minutes?|mins?|hours?|days?|weeks?)(?: and (?:(a half)|(\\d+) (minutes?|seconds?)))?|(\\d+) and a half (hours?|minutes?)) (?:from now )?").matcher(t);
        if (m.find()) {
            double secs = m.group(6) != null ? (Integer.parseInt(m.group(6)) + .5) * secs(m.group(7)) : ((m.group(1).equals("half an") ? .5 : m.group(1).startsWith("a") ? 1 : Double.parseDouble(m.group(1))) + (m.group(3) != null ? .5 : 0)) * secs(m.group(2)) + (m.group(4) != null ? Integer.parseInt(m.group(4)) * secs(m.group(5)) : 0);
            return new When(now.plusSeconds(Math.round(secs)), cut(t, m), true);
        }
        LocalDate day = null;
        Integer half = null; // 0 for am, 12 for pm, when only the part of the day was said
        if ((m = Pattern.compile(" (?:on )?(?:the )?(?:(" + MONTHS + ") (\\d{1,2})|(\\d{1,2}) (?:of )?(" + MONTHS + "))(?: (20\\d\\d))? ").matcher(t)).find()) {
            int mo = List.of(MONTHS.split("\\|")).indexOf(m.group(1) != null ? m.group(1) : m.group(4)) + 1, d = Integer.parseInt(m.group(1) != null ? m.group(2) : m.group(3));
            try { day = LocalDate.of(m.group(5) != null ? Integer.parseInt(m.group(5)) : now.getYear(), mo, d); } catch (java.time.DateTimeException e) { return null; }
            if (m.group(5) == null && day.isBefore(now.toLocalDate())) day = day.plusYears(1);
            t = " " + cut(t, m) + " ";
        } else if ((m = Pattern.compile(" (?:on |this |next )?(" + DAYS + ") ").matcher(t)).find()) {
            DayOfWeek w = DayOfWeek.of(List.of(DAYS.split("\\|")).indexOf(m.group(1)) + 1);
            day = now.toLocalDate().plusDays(1);
            while (day.getDayOfWeek() != w) day = day.plusDays(1);
            t = " " + cut(t, m) + " ";
        }
        if ((m = Pattern.compile(" (?:the )?day after tomorrow ").matcher(t)).find()) { day = now.toLocalDate().plusDays(2); t = " " + cut(t, m) + " "; }
        else if ((m = Pattern.compile(" tomorrow(?= )").matcher(t)).find()) { day = now.toLocalDate().plusDays(1); t = " " + cut(t, m) + " "; }
        else if ((m = Pattern.compile(" (today|tonight)(?= )").matcher(t)).find()) { day = now.toLocalDate(); if (m.group(1).equals("tonight")) half = 12; t = " " + cut(t, m) + " "; }
        if ((m = Pattern.compile(" (?:in the |this |at )?(morning|afternoon|evening|night)(?= )").matcher(t)).find()) { half = m.group(1).equals("morning") ? 0 : 12; t = " " + cut(t, m) + " "; }

        Integer h = null; int min = 0; boolean sure = false;
        if ((m = Pattern.compile(" (?:at |for )?(noon|midday|midnight) ").matcher(t)).find()) { h = m.group(1).equals("midnight") ? 0 : 12; sure = true; t = " " + cut(t, m) + " "; }
        else if ((m = Pattern.compile(" (?:at |for |by )?(half|quarter|\\d{1,2}(?: minutes)?) (past|after|to) (\\d{1,2})(?: (am|pm))? ").matcher(t)).find()) {
            int by = m.group(1).equals("half") ? 30 : m.group(1).equals("quarter") ? 15 : Integer.parseInt(m.group(1).split(" ")[0]);
            h = Integer.parseInt(m.group(3)); min = by;
            if (m.group(2).equals("to")) { h = h == 0 ? 23 : h - 1; if (h == 0) h = 12; min = 60 - by; }
            if (m.group(4) != null) half = m.group(4).equals("am") ? 0 : 12;
            t = " " + cut(t, m) + " ";
        } else if ((m = Pattern.compile(" (?:at |for |by |to )?(\\d{1,2})(?:[: ](\\d{2}))? (am|pm) ").matcher(t)).find() || (m = Pattern.compile(" (?:at |for |by |to )?(\\d{1,2}):(\\d{2})() ").matcher(t)).find() || (m = Pattern.compile(" (?:at|for|by) (\\d{1,2})(?: (\\d{2}))?() ").matcher(t)).find() || (day != null || half != null || early) && (m = Pattern.compile(" (\\d{1,2})(?: (\\d{2}))?() ").matcher(t)).find()) {
            h = Integer.parseInt(m.group(1)); min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (!m.group(3).isEmpty()) half = m.group(3).equals("am") ? 0 : 12;
            t = " " + cut(t, m) + " ";
        }
        if (h == null) {
            if (day == null && half == null) return null;
            LocalDate d = day == null ? now.toLocalDate() : day;
            LocalDateTime at = d.atTime(half == null || half == 0 ? 9 : said.toLowerCase(Locale.ROOT).matches(".*(night|evening).*") ? 20 : 15, 0);
            return new When(at.isAfter(now) ? at : at.plusDays(1), t.trim(), false);
        }
        if (h > 23 || min > 59) return null;
        if (!sure && h <= 12 && half != null) { h = h % 12 + half; sure = true; }
        if (h > 12 || h == 0) sure = true;
        if (sure) { LocalDateTime at = (day == null ? now.toLocalDate() : day).atTime(h, min); if (day == null && !at.isAfter(now)) at = at.plusDays(1); return new When(at, t.trim(), true); }
        int am = h % 12;
        if (day != null && !day.equals(now.toLocalDate())) return new When(day.atTime(early || am >= 7 ? am == 0 ? 12 : am : am + 12, min), t.trim(), true);
        // Seven, with nothing else said, is the next seven. Reminders do not go off in the middle of the night for that.
        for (int k = 0; ; k++) { LocalDateTime at = now.toLocalDate().atTime(am, min).plusHours(12L * k); if (at.isAfter(now) && (early || at.getHour() >= 6)) return new When(at, t.trim(), true); }
    }

    private static long secs(String u) { return u.startsWith("s") ? 1 : u.startsWith("m") ? 60 : u.startsWith("h") ? 3600 : u.startsWith("d") ? 86400 : 604800; }
    private static String cut(String t, Matcher m) { return (t.substring(0, m.start()) + " " + t.substring(m.end())).replaceAll("\\s+", " ").trim(); }

    /** "2 hours 10 minutes" in seconds, or 0. */
    static long length(String said) {
        String t = " " + digits(clean(said)).replaceAll("\\ban? (?=(?:second|minute|hour)s?\\b)", "1 ").replaceAll("\\bhalf an? hour\\b|\\bhalf 1 hour\\b|\\bhalf hour\\b", "30 minutes") + " ";
        double s = 0;
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)( and a half)?[ -](seconds?|secs?|minutes?|mins?|hours?)( and a half)?").matcher(t);
        while (m.find()) s += (Double.parseDouble(m.group(1)) + (m.group(2) != null || m.group(4) != null ? .5 : 0)) * secs(m.group(3));
        return Math.round(s);
    }

    static String clock(LocalTime t) { int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12; return h + (t.getMinute() == 0 ? "" : ":" + (t.getMinute() < 10 ? "0" : "") + t.getMinute()) + (t.getHour() < 12 ? " AM" : " PM"); }

    static String day(LocalDate d, LocalDate today) {
        long n = java.time.temporal.ChronoUnit.DAYS.between(today, d);
        if (n == 0) return "today";
        if (n == 1) return "tomorrow";
        String w = d.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH);
        return "on " + w + (n < 7 ? "" : ", " + d.getMonth().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " " + d.getDayOfMonth());
    }

    static String length(long s) {
        long h = s / 3600, m = s % 3600 / 60, x = s % 60;
        List<String> p = new ArrayList<>();
        if (h > 0) p.add(h + (h == 1 ? " hour" : " hours"));
        if (m > 0) p.add(m + (m == 1 ? " minute" : " minutes"));
        if (x > 0) p.add(x + (x == 1 ? " second" : " seconds"));
        return String.join(" ", p);
    }

    // ---- What to do

    private static final String[][] SWITCHES = {{"bluetooth|blue tooth", "bluetooth"}, {"mobile data|cellular data|cell data|cellular|data|mobile internet", "mobile data"}, {"wi-?fi|wi fi|why fi|wife i|wifi", "wifi"}, {"(?:airplane|aeroplane|flight|plane) mode", "airplane mode"}, {"(?:mobile |wifi )?hot ?spot", "hotspot"},
        {"location|gps|location services", "location"}, {"do not disturb|dnd|silent mode", "do not disturb"}, {"torch|flash ?light|flash light|light", "torch"}, {"auto ?rotate|screen rotation|rotation", "auto rotate"}, {"dark mode|night mode", "dark mode"}, {"(?:power|battery) sav(?:er|ing)(?: mode)?", "power saving"}};

    /** Repairs what the speech model often writes wrong in short orders. */
    private static String mend(String t) {
        return t.replaceFirst("^(?:tone|tune|tuna|turned|torn|switched|ton) (on|off)\\b", "turn $1").replaceFirst("^(?:said|sat|sent|sit) (?=an? |the |my )(?=.*\\b(?:timer|alarm|reminder)\\b)", "set ").replaceFirst("^(?:reminded|remained|remind) me\\b", "remind me").replaceFirst("^(?:called|calm|cold) (?=my |the )", "call ").replaceFirst("^(?:waked?|woke|week) me\\b", "wake me")
            .replaceFirst("(?<=\\b(?:on|off) )(?:the )?(?:blue? ?[a-z]?(?:ooth|outh|uth|oot|eeth|ooths)|bootooth|buteth|blue ?tooth|boot tooth)$", "bluetooth").replaceFirst("\\bflash (?:fight|lights?)$", "flashlight")
            // Halo TV as it is often heard, at the end of an order: "HelloTV", "Hello Davi", "Hill of TV", "halo tune".
            .replaceFirst("\\b(on|in|from) (?:h[aeiou]+[iy]?ll?(?:o|ow|a|er|or|of|u|oh)?|hail|hale)[ ,]*(?:t ?v|t ?d|d ?v|davi|dobby|tevye|teevee|t|tune|tv's)$", "$1 halo tv")
            .replaceFirst("^(?:played|playing|pay|lay|clay|plea|played|they|let|say|plays|place|please play|hello,? play|tle|pray) (?=.* (?:on|in) (?:halo|my|the) tv$)", "play ").replaceFirst(" (?:mui|muri|movi|mov|moovy|moving|muvi)(?= (?:on|in) (?:halo|my|the) tv$)", " movie")
            // The end of "AM" and "PM" gets lost easily.
            .replaceFirst("\\b(at|a) ((?:\\w+)(?: \\w+)?) p$", "at $2 pm").replaceFirst("\\b(at|a) ((?:\\w+)(?: \\w+)?) a$", "at $2 am");
    }

    /** What was asked, or null when the phone cannot do this by itself. */
    static Act act(String said, LocalDateTime now) {
        String t = mend(clean(said)).replaceFirst("^(?:please|can you|could you|will you|would you|i want you to|hey) ", "").replaceFirst(" (?:please|for me)$", "");
        Matcher m;
        String sum = math(t);
        if (sum != null) return new Act("math", "", sum, null, 0);
        // Before the TV: "change the wake word to Captain".
        // "Wake word" is often heard as "way chord", so then only the phrases on the settings page count.
        if ((m = Pattern.compile("changed? the w\\w+ ?(?:up )?(?:\\w+ )?to (hey halo|halo|hello|hallo|optimus|jarvis|captain|computer)").matcher(t)).matches()) return new Act("wake", "", m.group(1).replaceFirst("hello|hallo", "halo"), null, 0);
        if ((m = Pattern.compile("(?:(?:change|set|make|switch) (?:the |your |my )?(?:wake|wake ?up|wakeup|activation|hot) ?(?:word|phrase|name|words)|(?:change|set) your name|change what i call you) (?:to|into|as) (.+)|(?:i want to |i'll |let me )?call (?:you|yourself) (.+)|(?:your (?:new )?name is|answer to|listen (?:to|for)|wake up (?:to|when i say)) (?:the (?:name|word) )?(.+)").matcher(t)).matches()) {
            String x = m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3);
            x = x.replaceFirst("^(hey )?(?:hello|hallo|hollow|hallow|hilo)$", "$1halo");
            if (!x.matches("(?:the|a|an|my|this|that|it|me|music|when|if|back|later|tomorrow|now)\\b.*") && x.split(" ").length <= 3) return new Act("wake", "", x, null, 0);
        }
        Act tv = tv(t), doc = tv != null ? null : doc(t);
        if (tv != null) return tv;
        if (doc != null) return doc;
        if (t.matches("(?:what(?:'s| is)? (?:the )?time(?: is it)?(?: now)?|what time is it(?: now)?|(?:tell me )?the time|time|current time)")) return new Act("time", "");
        if (t.matches("(?:what(?:'s| is)? (?:the |today's |todays )?(?:date|day)(?: is it)?(?: today)?|what day is (?:it|today)(?: today)?|today's date|the date)")) return new Act("date", "");
        if (t.matches("(?:what(?:'s| is)? (?:my |the )?battery(?: level| percentage)?|how much battery(?: do i have)?(?: left)?|battery(?: level)?|check (?:my |the )?battery)")) return new Act("battery", "");

        if ((m = Pattern.compile("(?:turn|switch|put) (on|off) (?:the |my )?(.+)|(?:turn|switch|put) (?:the |my )?(.+?) (on|off)|(enable|disable|activate|deactivate|start|stop) (?:the |my )?(.+)").matcher(t)).matches()) {
            String w = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(6);
            boolean on = m.group(1) != null ? m.group(1).equals("on") : m.group(4) != null ? m.group(4).equals("on") : m.group(5).matches("enable|activate|start");
            for (String[] s : SWITCHES) if (w.matches("(?:" + s[0] + ")")) return new Act("set", s[1], "", null, on ? 1 : 0);
        }
        if (t.matches("(?:cancel|delete|remove|stop|clear|turn off) (?:the |my |all |all my |all the )?(alarms?|timers?|reminders?)(?: .*)?")) { m = Pattern.compile("(alarm|timer|reminder)").matcher(t); m.find(); return new Act("cancel", m.group(1).equals("reminder") ? "remind" : m.group(1), t.contains("all") || t.matches(".*(alarms|timers|reminders)\\b.*") ? "all" : "", null, 0); }
        if (t.matches(".*(?:what|which|show|list|how (?:much|many|long)|any|do i have).*\\b(?:alarms?|timers?|reminders?)\\b.*") && !t.startsWith("set")) { m = Pattern.compile("(alarm|timer|reminder)").matcher(t); m.find(); return new Act("list", m.group(1).equals("reminder") ? "remind" : m.group(1)); }
        if (t.matches("(?:set|start|create|make|begin|put)?(?: ?me)?(?: ?an?| ?the)? ?.*\\btimer\\b.*") && length(t) > 0) return new Act("timer", "", "", null, length(t));
        if (t.matches("(?:set|start) (?:a |the )?timer")) return new Act("timer", "", "", null, 0);
        if (t.matches("(?:set|create|make|put|add|schedule)?(?: ?an?| ?my| ?the)? ?alarm\\b.*|wake me(?: up)?\\b.*|.*\\bset .*\\balarm\\b.*")) { When w = when(t.replaceFirst("\\bup\\b", ""), now, true); return new Act("alarm", "", "", w == null || !w.exact() ? null : w.at(), 0); }
        if ((m = Pattern.compile("(?:set (?:a |up a )?reminder|remind me|add a reminder|create a reminder|make a reminder|reminder)\\b(.*)").matcher(t)).matches()) {
            When w = when(m.group(1), now, false);
            String what = label(w == null ? m.group(1) : w.rest());
            return new Act("remind", "", what, w == null ? null : w.at(), 0);
        }
        if ((m = Pattern.compile("(?:add|put|create|schedule|set(?: up)?|make|book) (?:an? |my )?(.+?) (?:to|in|on|into) (?:my |the )?calendar\\b(.*)|(?:add|create|schedule|set(?: up)?|make) (?:an? )?((?:event|meeting|appointment|date)\\b.*)").matcher(t)).matches()) {
            String all = m.group(1) != null ? m.group(1) + " " + m.group(2) : m.group(3);
            When w = when(all, now, false);
            return new Act("event", "", label((w == null ? all : w.rest()).replaceFirst("^event (?:called|named|for)? ?", "")), w == null ? null : w.at(), w != null && !w.exact() ? 1 : 0);
        }
        if ((m = Pattern.compile("(?:set |turn |change )?(?:the )?volume (?:to |at )?" + "(\\d+)(?: ?percent| ?%)?").matcher(digits(t))).matches()) return new Act("volume", "to", "", null, Double.parseDouble(m.group(1)));
        if (t.matches("(?:turn (?:it|the volume|the music|the sound) up|volume up|louder|increase (?:the )?volume|raise (?:the )?volume|turn up(?: the)? (?:volume|music))")) return new Act("volume", "up");
        if (t.matches("(?:turn (?:it|the volume|the music|the sound) down|volume down|quieter|lower (?:the )?volume|decrease (?:the )?volume|reduce (?:the )?volume|turn down(?: the)? (?:volume|music))")) return new Act("volume", "down");
        if (t.matches("(?:mute|silence)(?: (?:it|the phone|the music|the volume))?")) return new Act("volume", "to", "", null, 0);
        if (t.matches("(?:pause|stop)(?: the| my)? (?:music|song|songs|audio|video|podcast|playing|playback|spotify)|pause(?: it)?")) return new Act("media", "pause");
        if (t.matches("(?:play|resume|continue)(?: the| my| some)?(?: music| song| songs| playing| playback| podcast)?")) return new Act("media", "play");
        if (t.matches("(?:play )?(?:the )?(?:next|skip)(?: this| the)?(?: song| track| one)?|skip(?: this| it)?(?: song| track)?")) return new Act("media", "next");
        if (t.matches("(?:play )?(?:the )?(?:previous|last)(?: song| track| one)")) return new Act("media", "previous");
        if (t.matches("(?:paint|draw|sketch)(?: me)?(?: this| that| it| what you see| what (?:i am|i'm) showing(?: you)?| (?:this|a|the|my) (?:picture|photo|drawing|painting))?(?: (?:with|using|from) (?:the|your) camera)?|(?:open |start )(?:the )?(?:painter|painting)|look at this and (?:paint|draw)(?: it)?")) return new Act("paint", "");
        // "Pin this photo": the ear often misses the word "paint".
        t = t.replaceFirst("^(?:pin|pint|pain|paints|pains|point|pained|painted|paying|bent) (?=(?:(?:this|that|the|my) (?:photo|picture|pic|image|selfie)\\b|(?:me|him|her|them) (?:in|with|as|wearing) (?:an? |the )?\\w+(?: \\w+)* ?(?:shirt|saree|sari|gown|dress|suit|jacket|beach|style|hat)\\b))", "paint ");
        // "Paint this like a stormy night": the rest is the idea for it.
        if (t.matches("(?:open|start|show)(?: me)? (?:the |your |halo'?s? )?(?:own )?(?:browser|downloader|halo browser|halo downloader)")) return new Act("browser", "");
        if ((m = Pattern.compile("(?:paint|draw)(?: me)?(?: this| that| it| (?:this|a|the|my) (?:picture|photo|drawing|painting))(?: picture| photo)? ((?:like|as|in|with|but|so|more|very|using) .+)").matcher(t)).matches()) return new Act("paint", m.group(1));
        // "Paint her running on a beach in a saree", "paint as if the person is standing".
        if ((m = Pattern.compile("(?:paint|draw|sketch) (?:a (?:picture|painting) of )?((?:as (?:if|though)|like) .+|(?:me|us|her|him|them|(?:this|that|the|my) (?!picture|photo|drawing|painting|wall|walls|room|house|door|fence|car|nails|line|circle|dot)[\\p{L}]+(?: [\\p{L}]+)?) (?:as|like|in|on|at|with|wearing|running|standing|sitting|walking|dancing|riding|flying|holding|by|near|under|inside|while|smiling|looking|playing|jumping|swimming|cooking|reading)\\b.*)").matcher(t)).matches()) return new Act("paint", m.group(1));
        // A film, a series or a channel on this phone, from the user's own TV service.
        if ((m = Pattern.compile("(?:(?:play|put on|start|stream|show me) (?:me )?(?=(?:the |a )?(?:movie|film|series|tv show|channel|episode|season)\\b|.* (?:movie|film)$|.*\\bseason \\w+ episode\\b)|watch )(.+?)(?: (?:on|in|from) (?:my |the |this )?(?:phone|halo ?tv|here))?").matcher(t)).matches() && !m.group(1).matches("(?:my|me|this|that|it|out|how|for|over|him|her|them|the (?:news|time|road|kids|video|screen))\\b.*|.*\\b(?:songs?|music|soundtrack|trailer|video|clip)\\b.*")) { Act w = watch("", digits(m.group(1))); if (w != null) return new Act("film", "", w.text(), null, 1); }
        // A song, a singer or a film by name. "Play the second one" is about the screen and goes to Claude.
        if ((m = Pattern.compile("(?:play|put on|listen to)(?: me)?(?: some| the)? (.+?)(?: (?:on|in|from|with|using) (spotify|youtube music|yt music))?(?: app)?").matcher(t)).matches() && !m.group(1).matches("(?:(?:first|second|third|last|next|previous|this|that|it|one|video|game|chess|a game|movie|film|something else)\\b.*|.*\\b(?:on|in|using) (?:youtube|netflix|prime|tv|the tv|television|instagram|facebook|whatsapp|chrome|fire ?tv|my tv).*|.*\\b(?:video|trailer|episode|voice message|voicemail|recording)s?$)")) {
            String what = m.group(1).replaceFirst("^(?:music|songs?|soundtrack|album|tracks?) (?:from|of|by) (?:the )?(?:movie|film) (.+)$", "$1 soundtrack").replaceFirst("^(?:music|songs?|soundtrack|tracks?) (?:from|of|by) (?:the )?(.+?)(?: (?:movie|film))$", "$1 soundtrack").replaceFirst("^(?:music|songs?|tracks?) (?:from|of|by) (.+)$", "$1").replaceFirst("^(.+?) (?:movie|film) (?:songs?|music|soundtrack)$", "$1 soundtrack").replaceFirst("^(?:song|track|album) (?:called |named )?(?=.)", "");
            return new Act("play", m.group(2) == null ? "" : m.group(2).startsWith("y") ? "youtube music" : "spotify", what, null, 0);
        }
        if ((m = Pattern.compile("(?:call|phone|ring|dial)(?: up)? (?:my )?(.+)").matcher(t)).matches() && !m.group(1).matches(".*\\b(?:on|in|using|with|via) (?:whatsapp|instagram|messenger|telegram|zoom|teams|facetime|signal)\\b.*") && !m.group(1).matches("(?:back|it|off|a cab|an uber).*")) return new Act("call", m.group(1));
        if ((m = Pattern.compile("(?:text|sms|send (?:a |an )?(?:text|sms)(?: message)?(?: to)?|send a message to) (?:my )?(.+)").matcher(Voice.tidy(said).replaceAll("[,]", " ").replaceAll("\\s+", " "))).matches() || (m = Pattern.compile("(?i)(?:text|sms|send (?:a |an )?(?:text|sms)(?: message)?(?: to)?|send a message to) (?:my )?(.+)").matcher(Voice.tidy(said).replaceAll("[,]", " ").replaceAll("\\s+", " "))).matches())
            if (!m.group(1).toLowerCase(Locale.ROOT).matches(".*\\b(?:on|in|using|via) (?:whatsapp|instagram|messenger|telegram|teams|signal|facebook)\\b.*")) return new Act("text", "", m.group(1), null, 0);
        return null;
    }

    private static final Pattern TV = Pattern.compile("(?:\\b(?:on|in|of|for|to) )?(?:\\b(?:the|my|our) )?((?:(?:samsung|fire|amazon|lg|roku|google|android|sony|halo|bedroom|living room|kitchen|hall|basement|family room|small|big) )?)\\b(?:t ?v|t ?d|television|telly|fire ?stick)(?:'s)?\\b");
    private static final String[][] TV_APPS = {{"netflix", "netflix"}, {"you ?tube", "youtube"}, {"(?:amazon )?prime(?: video)?", "prime video"}, {"(?:jio ?|disney ?\\+? )?hot ?star", "hotstar"}, {"disney(?: ?\\+| plus)?", "disney"}, {"hbo(?: max)?", "hbo max"}, {"spotify", "spotify"}, {"apple tv", "apple tv"}, {"zee ?(?:5|five)", "zee5"}, {"sony ?liv(?:e)?", "sonyliv"}};

    /** Something for the TV. name: which TV, text: what to send, number: how often. Null when it is not, or when only Claude can work it out. */
    private static Act tv(String said) {
        String t = digits(said).replaceAll("\\bapple tv\\b(?= on)", "apple tee vee").replaceAll("\\bh[aeo]ll?ow? ?t ?v\\b", "halo tv");
        if (t.matches(".*\\b(?:samsung (?:smart )?(?:app|things)|smart ?things)\\b.*")) return null;
        if (t.matches("(?:find|look for|search for|connect (?:to )?|pair (?:with )?|set up) ?(?:the |my |our )?(?:tvs?|televisions?)(?: again)?")) return new Act("tv", "", "find", null, 1);
        Matcher m = TV.matcher(t);
        if (!m.find()) return null;
        String which = m.group(1).trim(), x = (t.substring(0, m.start()) + " " + t.substring(m.end())).replaceAll("\\bapple tee vee\\b", "apple tv").replaceAll("\\s+", " ").trim();
        boolean halo = which.equals("halo");
        if (halo) which = "";
        // "It's open, open the search bar and search for Premalu", "search Premalu on the TV".
        Matcher find = Pattern.compile("(?:(?:it )?(?:is|it's|its) (?:already |now )?(?:open|on|opened)[ ,]*)?(?:(?:and|then|now) )*(?:open (?:the |its )?search(?: bar| box| page)?[ ,]*)?(?:(?:and|then|now) )*(?:search|look|find)(?: for| up)? (.+)").matcher(x.replace(",", " ").replaceAll("\\s+", " "));
        if (find.matches() && !x.matches("(?:find|look)(?: for)? (?:an?|some|something|anything|any|good|new|cheap)\\b.*") && !find.group(1).matches("(?:the |a |my )?(?:movie|film|it|this|that|one|show|series|tvs?)(?: now)?")) return watch(which, find.group(1).replaceAll(" and (?:play|start|open)(?: it)?$", ""));
        // "Premalu movie on Halo TV", without a verb.
        if (halo && !x.isEmpty() && !x.matches("(?:open|start|launch|close|turn|go|press|is|the|on|off|up|down|left|right|volume|mute|pause|stop|play|back|home|ok|menu|find|what|why|how|can|do|does).*")) return watch(which, x);
        if (which.isEmpty() && m.group().contains("fire")) which = "fire";
        double n = 1;
        Matcher c = Pattern.compile("(.*?) (?:by )?(\\d{1,2})(?: times| steps| points)?").matcher(x);
        if (c.matches() && c.group(1).contains("volume")) { x = c.group(1); n = Double.parseDouble(c.group(2)); }
        String k = x.matches("(?:turn|switch|power|put) (?:it )?(?:on|off)|power(?: button)?|(?:shut|turn) (?:it )?(?:down|off)") ? "POWER"
            : x.matches("(?:turn |raise |increase |make )?(?:the |it )?(?:volume |sound )?(?:up|louder|raise|increase)(?: the)?(?: volume| sound)?|(?:raise|increase) (?:the )?(?:volume|sound)|volume up") && x.matches(".*(?:volume|sound|louder|turn).*") ? "VOL_UP"
            : x.matches("(?:turn |lower |decrease |make )?(?:the |it )?(?:volume |sound )?(?:down|quieter|lower|decrease)(?: the)?(?: volume| sound)?|(?:lower|decrease|reduce) (?:the )?(?:volume|sound)|volume down") && x.matches(".*(?:volume|sound|quieter|turn).*") ? "VOL_DOWN"
            : x.matches("(?:un)?mute(?: it| the sound)?|silence") ? "MUTE" : x.matches("(?:play|pause|resume|continue|stop)(?: it| the (?:movie|show|video|film))?") ? "PLAY_PAUSE"
            : x.matches("(?:next channel|channel up)") ? "CH_UP" : x.matches("(?:previous channel|last channel|channel down)") ? "CH_DOWN" : x.matches("(?:go |press )?(?:to )?(?:the )?home(?: screen)?") ? "HOME" : x.matches("(?:go |press )?back") ? "BACK"
            : x.matches("(?:press |hit |click )?(?:ok|okay|select|enter)") ? "OK" : x.matches("(?:go |press |move )?up") ? "UP" : x.matches("(?:go |press |move )?down") ? "DOWN" : x.matches("(?:go |press |move )?left") ? "LEFT" : x.matches("(?:go |press |move )?right") ? "RIGHT"
            : x.matches("(?:open |press |show )?(?:the )?menu") ? "MENU" : x.matches("(?:open |show )?(?:the )?settings") ? "SETTINGS" : x.matches("(?:change |switch )?(?:the )?(?:input|source|hdmi)") ? "INPUT" : x.matches("(?:fast )?forward") ? "FORWARD" : x.matches("rewind") ? "REWIND" : "";
        if (!k.isEmpty()) return new Act("tv", which, "key:" + k, null, n);
        if ((c = Pattern.compile("(?:go to |put on |switch to |change to |play )?channel (\\d{1,4})").matcher(x)).matches()) return new Act("tv", which, "channel:" + c.group(1), null, 1);
        if ((c = Pattern.compile("(?:open|launch|start|put on|play|go to|watch) (.+)").matcher(x)).matches()) for (String[] a : TV_APPS) if (c.group(1).matches(a[0])) return new Act("tv", which, "app:" + a[1], null, 1);
        // A film or a series by name: Halo TV has them.
        if ((c = Pattern.compile("(?:play|put on|watch|start|stream|show|show me|continue) (.+)").matcher(x)).matches()) return watch(which, c.group(1));
        if ((c = Pattern.compile("(?:type|write|enter) (.+)").matcher(x)).matches()) return new Act("tv", which, "text:" + c.group(1), null, 1);
        return null;
    }

    /** "Something funny", "a good movie with Tom Cruise": no title, so Claude has to think of one. */
    private static boolean vague(String t) { return (t + " ").matches("|(?:the |a |an |some |any |my |this |that |it|good|new|next|last|latest|best|something|anything|movies?|films?|shows?|series|episode|one|video|music|song|game|match|else|funny|scary|random| )+(?:(?:from|with|about|like|in|by) .*)?"); }
    /** text: "watch:title|season|episode". Null when no title was said. */
    private static Act watch(String which, String t) {
        if (t.matches(".*\\b(?:netflix|you ?tube|prime(?: video)?|disney|hot ?star|hbo|spotify|apple tv|zee ?(?:5|five)|sony ?liv|crave|crunchyroll|plex|vlc)\\b.*")) return null;
        String s = "", e = "";
        Matcher m = Pattern.compile("(?:,? ?\\bseason (\\d{1,2}))(?:,? (?:and )?episode (\\d{1,3}))?|\\bepisode (\\d{1,3})(?:,? (?:of )?season (\\d{1,2}))?").matcher(t);
        if (m.find()) {
            s = m.group(1) != null ? m.group(1) : m.group(4) != null ? m.group(4) : "";
            e = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : "";
            t = (t.substring(0, m.start()) + " " + t.substring(m.end())).replaceAll("\\s+", " ").trim().replaceAll("^(?:of|from) ", "").replaceAll(" (?:of|from)$", "");
        }
        if (vague(t)) return null;
        t = t.replaceAll("^(?:me )?(?:the |a )?(?:movie|film|series|tv show|channel)(?: called| named)? (?=\\w)", "").replaceAll(" (?:movie|film)$", "").trim();
        if (vague(t)) return null;
        return new Act("tv", which, "watch:" + t + "|" + s + "|" + e, null, 1);
    }

    private static final String DOC = "(?:pdfs?|word|documents?|files?|docs?|word files?|pdf files?)";
    /** Simple things with a document. name: what to do, text: "which file|more", number: how many files. */
    private static Act doc(String said) {
        String t = digits(said);
        Matcher m;
        if ((m = Pattern.compile("(?:merge|combine|join|put together) (?:my |the )?(?:last|latest|newest) (\\d) (?:pdfs?|documents?|files?|pdf files?)(?: .*)?").matcher(t)).matches()) return new Act("doc", "merge", "last pdf|", null, Double.parseDouble(m.group(1)));
        if ((m = Pattern.compile("(?:make|create) (?:a |an |1 )?pdf (?:from|of|out of|with) (?:my |the )?(?:last|latest|newest) ?(\\d*) ?(?:photos?|pictures?|images?|screenshots?)").matcher(t)).matches()) return new Act("doc", "to_pdf", "last photo|", null, m.group(1).isEmpty() ? 1 : Double.parseDouble(m.group(1)));
        if ((m = Pattern.compile("(?:compress|shrink|reduce the size of|make smaller) (?:my |the )?(.+?)(?: (?:to|under|below) (\\d+) ?(kb|mb|kilobytes|megabytes))?").matcher(t)).matches() && m.group(1).matches(".*\\b" + DOC + "$"))
            return new Act("doc", "compress", which(m.group(1)) + "|" + (m.group(2) == null ? "" : m.group(2) + (m.group(3).startsWith("k") ? " kb" : " mb")), null, 1);
        if ((m = Pattern.compile("(?:turn|convert|change|make) (?:my |the )?(.+?) (?:in ?to|to) (?:a |an |1 )?(pdf|word|excel|text|pictures|images)(?: file| document| sheet)?").matcher(t)).matches() && m.group(1).matches(".*\\b(?:" + DOC + "|photos?|pictures?)$"))
            return new Act("doc", "to_" + (m.group(2).equals("pictures") ? "images" : m.group(2)), which(m.group(1)) + "|", null, 1);
        return null;
    }
    /** "last pdf" stays, "resume word file" becomes "resume docx". */
    private static String which(String t) {
        String kind = t.matches(".*\\bword\\b.*") ? "docx" : t.matches(".*\\bpdfs?\\b.*") ? "pdf" : t.matches(".*\\b(?:photo|picture)s?\\b.*") ? "photo" : "";
        String name = t.replaceAll("\\b(?:" + DOC + "|called|named|photos?|pictures?)\\b", " ").replaceAll("\\s+", " ").trim();
        return (name.matches("|last|latest|newest|new") ? "last " : name + " ") + kind;
    }

    private static String label(String t) { return t.trim().replaceFirst("^(?:for|to|that|about|of|at|on)\\b ?(?:to |that )?", "").replaceFirst(" (?:at|on|for|to|by)$", "").trim(); }

    /** The words after the name in "Sam that I'm late". */
    static String message(String rest) { String t = rest.trim().replaceFirst("(?i)^(?:that|saying|and say|to say|and tell (?:him|her|them)(?: that)?|this)\\b ?", ""); return t.isEmpty() ? "" : Character.toUpperCase(t.charAt(0)) + t.substring(1); }
}
