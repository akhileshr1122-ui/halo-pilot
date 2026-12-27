package com.haloapps.pilot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the film or series that was meant when a speech model wrote its name the way it sounded: "Prema Lu", "Durandor".
 * The names are a list on the phone: 14,000 films and series from Wikidata (CC0), Telugu, Hindi, Tamil, Malayalam, Kannada and English.
 */
final class Titles {
    /** `near`: 1 when it sounds the same. `rank`: the same, with well-known ones a little ahead. */
    record Hit(String name, float near, float rank) { }
    private record Name(String text, String sound, float known) { }
    private final List<Name> all = new ArrayList<>();

    /** Lines of name, how it sounds and how well known it is, as made by `make`. */
    Titles(Reader in) throws IOException {
        try (BufferedReader r = new BufferedReader(in)) { for (String l; (l = r.readLine()) != null; ) { String[] x = l.split("\t"); all.add(new Name(x[0], x[1], Float.parseFloat(x[2]))); } }
    }

    /** Makes that list, before the app is built, from lines of name, year, how many Wikipedias know it, and language. */
    static List<String> make(List<String> from) {
        Set<String> had = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String l : from) {
            String[] x = l.split("\t");
            float known = (float) Math.log10(1 + Integer.parseInt(x[2])) * (x[3].equals("en") || x[3].equals("tv") ? .03f : .045f) + (Integer.parseInt(x[1]) >= 2015 ? .02f : 0);
            // People say "Pushpa" for "Pushpa: The Rise" and "Kalki" for "Kalki 2898 AD".
            String brief = x[0].replaceFirst("(?: ?[:–—]| - | \\().*$", "").replaceFirst(" (?:\\d{3,}.*|Chapter .*|Part .*)$", "").trim();
            for (String t : brief.equals(x[0]) || brief.length() < 3 ? new String[] {x[0]} : new String[] {x[0], brief}) { String s = sound(t); if (s.length() > 1 && had.add(s)) out.add(t + "\t" + s + "\t" + String.format(Locale.ROOT, "%.3f", known)); }
        }
        return out;
    }

    private static final String[] DIGITS = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"};
    /** Roughly how it sounds, so that different ways of writing it come out alike. */
    static String sound(String t) {
        String s = Normalizer.normalize(t, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("\\p{M}+", "").replace("&", " and ");
        for (int i = 10; i >= 0; i--) s = s.replaceAll("\\b" + i + "\\b", DIGITS[i]);
        s = s.replaceAll("(?<=[a-z])(?=\\d)", " ").replaceAll("^(?:the|a) (?=\\w{3})", "").replaceAll("[^a-z0-9]", "");
        if (s.matches("(.)\\1*")) return s;  // RRR
        return s.replace("two", "tu").replace("eight", "eit").replace("tion", "sn").replace("sch", "s").replace("ph", "f").replace("ght", "t").replace("kn", "n").replace("wr", "r")
            .replace("ch", "C").replaceAll("[sz]h", "s").replaceAll("([bdgjkt])h", "$1").replace("ck", "k").replaceAll("c(?=[eiy])", "s").replace('c', 'k').replace('C', 'c').replace("q", "k").replace("x", "ks").replace('w', 'v').replace('z', 's')
            .replaceAll("(?<=[^aeiou])e$", "").replaceAll("ee|ea|ie|ey", "i").replaceAll("oo|ou|ew|ue", "u").replaceAll("aa|ah", "a").replaceAll("ai|ay", "e").replaceAll("au|av(?![aeiou])|oa|ov(?![aeiou])", "o").replace('y', 'i').replaceAll("(.)\\1+", "$1");
    }

    private static final String VOWELS = "aeiou", PAIRS = "td dt pb bp kg gk vf fv mn nm lr rl sj js cj jc sc cs bv vb dn nd tc ct";
    private static final float[][] SWAP = new float[128][128];
    static { for (char a = 0; a < 128; a++) for (char b = 0; b < 128; b++) SWAP[a][b] = apart(a, b); }
    private static float swap(char a, char b) { return a < 128 && b < 128 ? SWAP[a][b] : a == b ? 0 : 1; }
    private static float apart(char a, char b) { return a == b ? 0 : VOWELS.indexOf(a) >= 0 && VOWELS.indexOf(b) >= 0 ? .4f : PAIRS.contains("" + a + b) ? .5f : 1; }
    private static float drop(char a) { return a == 'a' || a == 'e' || a == 'i' || a == 'o' || a == 'u' ? .45f : a == 'h' ? .35f : .85f; }
    /** 1 for the same sound, 0 for nothing in common. */
    static float near(String a, String b) {
        int n = b.length();
        float most = Math.max(1, Math.max(a.length(), n) * .8f) * .56f;
        float[] d = new float[n + 1];
        for (int j = 1; j <= n; j++) d[j] = d[j - 1] + drop(b.charAt(j - 1));
        for (int i = 1; i <= a.length(); i++) {
            char p = a.charAt(i - 1);
            float was = d[0], out = drop(p), least = d[0] += out;
            for (int j = 1; j <= n; j++) { char q = b.charAt(j - 1); float x = d[j]; d[j] = Math.min(Math.min(x + out, d[j - 1] + drop(q)), was + swap(p, q)); was = x; least = Math.min(least, d[j]); }
            if (least > most) return 0;
        }
        return Math.max(0, 1 - d[n] / Math.max(1, Math.max(a.length(), n) * .8f));
    }

    /** How much of `part` can be heard inside `whole`, from 0 to 1. For telling Halo's own voice, badly understood, from the user's. */
    static float inside(String part, String whole) {
        String a = sound(Parse.digits(part)), b = sound(Parse.digits(whole));
        if (a.isEmpty() || b.isEmpty()) return 0;
        int n = b.length();
        float[] d = new float[n + 1];
        for (int i = 1; i <= a.length(); i++) {
            float was = d[0]; d[0] += drop(a.charAt(i - 1));
            for (int j = 1; j <= n; j++) { float x = d[j]; d[j] = Math.min(Math.min(d[j] + drop(a.charAt(i - 1)), d[j - 1] + drop(b.charAt(j - 1))), was + swap(a.charAt(i - 1), b.charAt(j - 1))); was = x; }
        }
        float best = d[0];
        for (float x : d) best = Math.min(best, x);
        return Math.max(0, 1 - best / (a.length() * .7f));
    }

    /** The names that sound most like any of the ways in which it was heard, best first. */
    List<Hit> like(int most, String... heard) {
        List<Hit> l = new ArrayList<>();
        Set<String> q = new HashSet<>();
        for (String h : heard) if (h != null) { String s = sound(h); if (s.length() > 1) q.add(s); }
        for (Name n : all) {
            float best = 0;
            for (String s : q) if (Math.abs(s.length() - n.sound.length()) <= 4 + s.length() / 4) best = Math.max(best, near(s, n.sound));
            if (best > .45f) l.add(new Hit(n.text, best, best + n.known));
        }
        l.sort(Comparator.comparingDouble((Hit h) -> -h.rank));
        return l.size() > most ? l.subList(0, most) : l;
    }

    /** The one that was meant, when there is no real doubt; else null. */
    static Hit sure(List<Hit> l) {
        if (l.isEmpty()) return null;
        Hit a = l.get(0);
        return a.near >= .9f && sound(a.name).length() > 2 && a.name.length() > 3 && (l.size() < 2 || a.rank - l.get(1).rank > .08f) ? a : null;
    }
}
