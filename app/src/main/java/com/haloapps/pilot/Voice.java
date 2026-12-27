package com.haloapps.pilot;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Makes sense of what the ear heard: was it for Halo, and is it something the phone can do by itself. */
final class Voice {
    /** Something the phone does at once, without Claude. `what`: open, home, back, up, down, off or stop. */
    record Quick(String what, String name) { }

    private static final int I = Pattern.CASE_INSENSITIVE;
    private static final String VERBS = "open(?:ed)?|launch|text|message|call|search|scroll(?:ed)?|go|send|play|pause|set|turn|show|find|stop|cancel|start|take|read|write|check|look|add|make|create|book|order|reply|tell|ask|close|switch|navigate|remind|what|who|when|where|how (?:many|much)";
    // The name at the start. The next word is sometimes stuck to it, as in "Halotext Sam". "Halloween" is not the name.
    private static final Pattern NAME = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?ha(?:l|ll|yl)ow?(?:'?s\\b)?(?=$|[ ,.!?]|open|text|tech|search|scroll|go|send|call|stop|play)[ ,.!?]*", I);
    // Close to the name, "Hello" too: only with a clear command to a phone behind it.
    private static final Pattern NEAR = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:[hkgp][aeiy]{1,2}l+(?:o|ow|or|a|e)|hey,? (?:low|look|we'll|will|well)|hale)[ ,.!?]+(?=(?:open(?:ed)?|launch|text|message|call|search|scroll(?:ed)?|go (?:back|home|to)|send|play|pause|set|turn|stop|cancel|start|navigate|remind)\\b)", I);
    private static final Pattern LOOSE = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:(?<=hey[ ,.]{1,2})(?:we'll|will|well|low|look)|h[aei][iy]?l+(?:o|ow|a|e|er|or|os)?|health|[gkpt]a[iy]?l+ow?)[ ,.!?]+(.+)$", I), ASKS = Pattern.compile("(?:what|who|when|where|how (?:many|much|tall|old|far|long|big|do|does)) .*", I);
    private static final Pattern ONLY_HELLO = Pattern.compile("^(?:hey[ ,.]+)?h[ei]ll?ow?[ ,.!?]*$", I);
    private static final Pattern COMMAND = Pattern.compile("^(?:please |can you |could you )?(?:" + VERBS + ")\\b.*", I);

    static String tidy(String t) { return t.replaceAll("\\s+", " ").replaceAll("^[ ,.!?]+|[ ,.!?]+$", ""); }

    /** What was said after the name, "" when only the name was said, or null when this was not for Halo. */
    static String wake(String heard) {
        String t = heard.trim();
        for (Pattern p : new Pattern[] {NAME, NEAR}) { Matcher m = p.matcher(t); if (m.find()) return tidy(t.substring(m.end())); }
        // Many voices make it sound like "Hello". That counts when a clear order or question to a phone follows.
        Matcher m = LOOSE.matcher(t);
        if (m.matches() && (Parse.act(m.group(1), java.time.LocalDateTime.now()) != null || ASKS.matcher(m.group(1)).matches() && question(m.group(1)) && !m.group(1).matches("(?i).*\\byou\\b.*"))) return tidy(m.group(1));
        return null;
    }

    /** As above, and with the ways this phone has written the name in the user's own voice. */
    static String wake(String heard, java.util.Set<String> own) {
        String w = wake(heard), t = heard.trim(), low = t.toLowerCase(Locale.ROOT);
        if (w == null) for (String o : own) if (low.startsWith(o) && (low.length() == o.length() || !Character.isLetter(low.charAt(o.length())))) return tidy(t.substring(o.length()));
        return w;
    }

    private static final Pattern INSIDE = Pattern.compile("(?:^|[^\\p{L}])hal+ow?(?=$|[^\\p{L}]|open|text|play|stop|scroll)", I);
    /** What comes after the last time the name was said, also in the middle of a song. */
    static String within(String heard) {
        Matcher m = INSIDE.matcher(heard);
        String w = null;
        while (m.find()) w = tidy(heard.substring(m.end()));
        if (w != null) return w;
        // "Hello" is sung a lot. In the middle of a song it only counts with a clear order behind it.
        m = Pattern.compile("(?:^|[^\\p{L}])(h[aei][iy]?l+(?:o|ow|a|or|os)?)[ ,.!?]+(?=\\p{L})", I).matcher(heard);
        while (m.find()) { String x = wake(heard.substring(m.start(1))); if (x != null) w = x; }
        return w;
    }

    /** "Hillopen": the name and the next word in one. */
    private static final Pattern STUCK = Pattern.compile("\\b(h[aeiou]{1,2}ll?[ow]?)(open|play|pause|stop|scroll|text|call|set|turn|what|who)", I);
    private static final Pattern NEARLY = Pattern.compile("(?:^|[^\\p{L}])((?!hel[pd]|hol[deyi]|hal[ft]|halloween|hollywood|hulk|call)(?:h[aeiou]{1,3}[iy]?l+\\p{L}{0,3}|[pkcgt]a[iy]?l+(?:o|ow|a|e)?|health\\p{L}{0,2}))(?=$|[^\\p{L}])", I);
    /** Over music the name comes out mangled, as "Healer" or "Kale". Worth a moment of silence to hear better: only at the end of what was heard so far. */
    static boolean nearly(String heard) {
        String[] w = plain(STUCK.matcher(heard).replaceAll("$1 $2")).split(" ");
        return NEARLY.matcher(String.join(" ", java.util.Arrays.copyOfRange(w, Math.max(0, w.length - 3), w.length))).find();
    }
    /** The clear order after such a mangled name, or null. */
    static String guess(String heard) {
        heard = STUCK.matcher(heard).replaceAll("$1 $2");
        Matcher m = NEARLY.matcher(heard);
        String w = null;
        while (m.find()) { String t = tidy(heard.substring(m.end())); if (!t.isEmpty() && (quick(t) != null || Parse.act(t, java.time.LocalDateTime.now()) != null || t.contains(" ") && command(t))) w = t; }
        return w;
    }

    /** Whether the ear only heard Halo's own voice: nearly all words are ones it is saying. */
    static boolean echo(String heard, String saying) {
        if (saying.isEmpty()) return false;
        java.util.Set<String> own = new java.util.HashSet<>(java.util.Arrays.asList(plain(saying).split(" ")));
        String[] w = plain(heard).split(" ");
        int same = 0;
        for (String x : w) if (own.contains(x)) same++;
        return same >= Math.ceil(w.length * .6);
    }
    static boolean shares(String heard, String saying) { java.util.Set<String> own = new java.util.HashSet<>(java.util.Arrays.asList(plain(saying).split(" "))); for (String x : plain(heard).split(" ")) if (!x.isEmpty() && own.contains(x)) return true; return false; }
    private static String plain(String t) { return t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", "").replaceAll("\\s+", " ").trim(); }

    /** The user wants to be told something, not only have something done. */
    static boolean wants(String task) { return tidy(task).toLowerCase(Locale.ROOT).matches("(?:please |can you |could you )?(?:what|who|whose|when|where|why|which|how|is|are|was|were|does|do i|did|has|have|any|tell|read|check|look (?:for|up|at|in|through)|find|search|show me|list|compare|explain|summari[sz]e|see if|translate|count)\\b.*"); }

    /** Small things that need no thinking, for the quick model. */
    static boolean simple(String task) {
        String t = tidy(task).toLowerCase(Locale.ROOT);
        return t.split(" ").length <= 14 && !wants(t) && !t.matches(".*\\b(?:all|every|each|best|cheapest|compare|find|search|look|check|read|fill|form|apply|application|plan|book|bookmark|email|emails|document|pdf|word|code|program|website|write|summary|because|then|until|if|marketplace)\\b.*");
    }

    /** A question that is probably not about what is on the screen. */
    static boolean question(String t) {
        String s = tidy(t).toLowerCase(Locale.ROOT);
        return s.matches("(?:what|who|whose|when|where|why|which|how|is|are|was|were|does|do|did|can you (?:tell|explain)|tell me (?:about|a|what|who|why|how)|explain|define|translate|spell)\\b.*") && !s.matches(".*\\b(?:this|here|screen|these|my|open|app|whatsapp|instagram|message|email|weather|news|traffic)\\b.*");
    }

    /** People often sound like they say Hello. On its own that opens the ear, but then only a clear command counts. */
    static boolean hello(String heard) { return ONLY_HELLO.matcher(heard.trim()).matches(); }
    static boolean command(String t) { return COMMAND.matcher(tidy(t)).matches(); }

    static Quick quick(String said) {
        String t = tidy(said).toLowerCase(Locale.ROOT).replaceFirst("^(?:please|can you|could you) ", "").replaceFirst(" please$", "").replaceAll("[,.!?]", "");
        if (t.matches("(?:turn (?:yourself )?off|switch off|go to sleep|stop(?:ped)? listening|off|good ?night|turn off (?:hands ?free|halo|listening))")) return new Quick("off", "");
        if (stop(t)) return new Quick("stop", "");
        if (t.matches("(?:go |take me )?(?:to )?(?:the )?home(?: screen)?")) return new Quick("home", "");
        if (t.matches("(?:go )?back")) return new Quick("back", "");
        if (t.matches("(?:(?:scroll(?:ed)?|scrawl|school|page|go|move) (?:it )?down(?: a (?:bit|little)| more| again)?|scroll(?: more| again)?|swipe up|(?:go to )?(?:the )?next (?:post|reel|video|one|page)|down)")) return new Quick("down", "");
        if (t.matches("(?:(?:scroll(?:ed)?|page|go|move) (?:it )?up(?: a (?:bit|little)| more| again)?|swipe down|(?:go to )?(?:the )?previous (?:post|reel|video|one|page)|up)")) return new Quick("up", "");
        Matcher m = Pattern.compile("^(?:open(?:ed)?|launch|start|go to|switch to) (?:up )?(?:the |my )?(.+?)(?: app)?$").matcher(t);
        // The name is checked against the apps on the phone; anything else goes to Claude.
        return m.matches() && m.group(1).split(" ").length <= 4 ? new Quick("open", m.group(1)) : null;
    }

    static boolean stop(String said) { return tidy(said).toLowerCase(Locale.ROOT).replaceAll("[,.!?]", "").matches("(?:please )?(?:stop|stock|stopped|cancel|never ?mind|forget it|that's all|that is all|nothing|no thanks?|thanks?(?: you)?|stop it|stop that|stop now)"); }

    enum Say { YES, NO, CHANGE, UNCLEAR }

    /** An answer to "Send this?". Only plain words count as yes. */
    static Say answer(String said) {
        String t = tidy(said).toLowerCase(Locale.ROOT).replaceAll("[,.!?]", "");
        if (t.matches("(?:yes|yeah|yep|yup|sure|ok|okay)(?: (?:please|send|send it|send that|do it|go ahead|(?:said|sent|sin|son|and|end|then|cent|sand) (?:it|did|that|eat|at|id)|(?:sent|end|sand)))?|send|send it|send that|go ahead|do it|please send(?: it)?")) return Say.YES;
        if (t.matches("(?:no|nope|nah)(?: (?:thanks?|thank you|don't|do not|don't send(?: it)?|stop|cancel))?|don't(?: send(?: it| that)?)?|do not send(?: it| that)?|cancel|stop|never ?mind")) return Say.NO;
        if (t.matches("(?:no )?(?:change|make|say|write|instead|add|replace|use|remove) .{2,}")) return Say.CHANGE;
        return Say.UNCLEAR;
    }
}
