package com.haloapps.pilot;

import java.util.ArrayList;
import java.util.List;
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
    private static final Pattern NAME = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:ha(?:l|ll|yl)ow?|kall?o)(?:'?s\\b)?(?=$|[ ,.!?]|open|text|tech|search|scroll|go|send|call|stop|play)[ ,.!?]*", I);
    // Close to the name, "Hello" too: only with a clear command to a phone behind it.
    private static final Pattern NEAR = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:[hkgp][aeiy]{1,2}l+(?:o|ow|or|a|e)|hey,? (?:low|look|we'll|will|well)|hale)[ ,.!?]+(?=(?:open(?:ed)?|launch|text|message|call|search|scroll(?:ed)?|go (?:back|home|to|live|life)|send|play|pause|set|turn|stop|cancel|start|navigate|remind)\\b)", I);
    private static final Pattern LOOSE = Pattern.compile("^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:(?<=hey[ ,.]{1,2})(?:we'll|will|well|low|look)|h[aei][iy]?l+(?:o|ow|a|e|er|or|os)?|health|[gkpt]a[iy]?l+ow?)[ ,.!?]+(.+)$", I), ASKS = Pattern.compile("(?:what|who|when|where|how (?:many|much|tall|old|far|long|big|do|does)) .*", I);
    private static final Pattern ONLY_HELLO = Pattern.compile("^(?:hey[ ,.]+)?(?:h[aei]ll?ow?[ ,.!?]*){1,3}$", I);
    private static final Pattern COMMAND = Pattern.compile("^(?:please |can you |could you )?(?:" + VERBS + ")\\b.*", I);

    static String tidy(String t) { return t.replaceAll("\\s+", " ").replaceAll("^[ ,.!?]+|[ ,.!?]+$", ""); }

    // ---- A wake-up phrase of the user's own choice, instead of "Halo".

    /** In small letters; "" is Halo itself. */
    private static volatile String phrase = "";
    /** Other ways in which this phone writes it. */
    private static volatile java.util.Set<String> written = java.util.Set.of();
    static void answersTo(String p, java.util.Set<String> also) { p = plain(p); phrase = p.equals("halo") ? "" : p; written = java.util.Set.copyOf(also); }

    /** What is wrong with it as a wake-up phrase, or null when it is fine. */
    static String unfit(String p) {
        p = plain(p);
        String x = p.replaceFirst("^(?:hey|ok|okay|hi) ", "").replace(" ", "");
        if (p.isEmpty()) return "Type a word or two.";
        if (!p.matches("[a-z' ]+")) return "Use English letters only, written the way it sounds.";
        if (x.length() < 4) return "That is too short to hear reliably. Take four letters or more.";
        if (p.split(" ").length > 3 || x.length() > 18) return "That is too long. One to three words work best.";
        if (x.matches("alexa|siri|google|bixby|heygoogle|okgoogle")) return "That one would wake another assistant too.";
        if (command(p) || quick(p) != null || p.matches("(?:hello|okay|yeah|thanks?|thank you|please|really|right|good|well|what|that|this|there|here|then|when|with|have|just|like|know|maybe|sorry|never ?mind|good morning|good night|change|wait)")) return "People say that all the time, so I would wake up by mistake. Take a rarer word.";
        return null;
    }

    private static int apart(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j < d.length; j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int was = d[0]; d[0] = i;
            for (int j = 1; j < d.length; j++) { int x = d[j]; d[j] = Math.min(Math.min(d[j], d[j - 1]) + 1, was + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1)); was = x; }
        }
        return d[b.length()];
    }

    /** `end`: where it ends in the text. `far`: how many letters are wrong. */
    private record Found(int start, int end, int far) { }

    /** The chosen phrase in the text. `first`: only at the beginning. `slack`: letters that may be wrong. The last one counts. */
    private static Found chosen(String heard, boolean first, int slack) {
        String want = phrase.replace(" ", "");
        List<int[]> at = new ArrayList<>();
        Matcher m = Pattern.compile("[\\p{L}\\p{N}']+").matcher(heard);
        while (m.find()) at.add(new int[] {m.start(), m.end()});
        Found best = null;
        for (int i = 0; i < at.size(); i++) {
            if (first && i > 0 && !(i == 1 && !phrase.contains(" ") && plain(heard.substring(at.get(0)[0], at.get(0)[1])).matches("hey|hay|he|a|ok|okay|hi"))) break;
            Found here = null;
            StringBuilder b = new StringBuilder();
            for (int k = i; k < Math.min(at.size(), i + phrase.split(" ").length + 2); k++) {
                String word = plain(heard.substring(at.get(k)[0], at.get(k)[1]));
                b.append(word);
                String got = b.toString();
                int far = written.contains(got) ? 0 : apart(got, want);
                // One wrong letter in eight is a slip of the ear; "Hey Halo" and "Halo" are not the same.
                if (far <= slack && (here == null || far < here.far)) here = new Found(at.get(i)[0], at.get(k)[1], far);
                // The next word stuck to it: "Jarvisopen".
                if (here == null && got.length() > want.length() + 2 && got.startsWith(want) && got.substring(want.length()).matches("(?:open|play|pause|stop|scroll|text|call|set|turn|what|who).*")) here = new Found(at.get(i)[0], at.get(k)[1] - (got.length() - want.length()), 0);
            }
            if (here != null && (best == null || here.start >= best.end || here.far < best.far)) best = here;
        }
        return best;
    }
    /** Close enough to the chosen phrase to be another way of writing it. */
    static boolean like(String name) {
        String a = plain(name).replace(" ", ""), b = phrase.isEmpty() ? "halo" : phrase.replace(" ", "");
        return a.length() > 2 && a.length() <= b.length() + 4 && apart(a, b) <= b.length() / 2 && unfit(name.trim()) == null | a.length() < 4;
    }
    private static int slip() { return phrase.replace(" ", "").length() < 5 ? 0 : phrase.length() < 9 ? 1 : 2; }
    private static boolean clear(String t) { return !t.isEmpty() && (quick(t) != null || Parse.act(t, java.time.LocalDateTime.now()) != null || question(t) || t.contains(" ") && command(t)); }
    /** A little off is fine; more than that needs a clear order behind it. */
    private static String chosen(String heard, boolean first) {
        Found f = chosen(heard, first, slip());
        if (f != null) return tidy(heard.substring(f.end));
        f = chosen(heard, first, slip() + 1);
        String t = f == null ? "" : tidy(heard.substring(f.end));
        return clear(t) ? t : null;
    }

    /** What was said after the name, "" when only the name was said, or null when this was not for Halo. */
    static String wake(String heard) {
        if (!phrase.isEmpty()) return chosen(heard, true);
        String t = heard.trim();
        for (Pattern p : new Pattern[] {NAME, NEAR}) { Matcher m = p.matcher(t); if (m.find()) return tidy(t.substring(m.end())); }
        // Many voices make it sound like "Hello". That counts when a clear order or question to a phone follows.
        Matcher m = LOOSE.matcher(t);
        if (m.matches() && (Parse.act(m.group(1), java.time.LocalDateTime.now()) != null || ASKS.matcher(m.group(1)).matches() && question(m.group(1)) && !m.group(1).matches("(?i).*\\byou\\b.*"))) return tidy(m.group(1));
        return null;
    }

    /** What follows the first word (or "hey" and it), when that word looks at all like the name. */
    static String after(String heard) {
        Matcher m = Pattern.compile("^(?:hey|ok|okay|hi)?[ ,.]*([\\p{L}']+)[ ,.!?:]+(.+)$", I).matcher(heard.trim());
        return phrase.isEmpty() && m.matches() && m.group(1).length() < 8 && apart(plain(m.group(1)), "halo") <= 3 && !command(m.group(1)) ? tidy(m.group(2)) : null;
    }

    /** As above, and with the ways this phone has written the name in the user's own voice. */
    static String wake(String heard, java.util.Set<String> own) {
        String w = wake(heard), t = heard.trim(), low = t.toLowerCase(Locale.ROOT);
        if (!phrase.isEmpty()) return w;
        if (w == null) for (String o : own) if (low.startsWith(o) && (low.length() == o.length() || !Character.isLetter(low.charAt(o.length())))) return tidy(t.substring(o.length()));
        return w;
    }

    private static final Pattern INSIDE = Pattern.compile("(?:^|[^\\p{L}])hal+ow?(?=$|[^\\p{L}]|open|text|play|stop|scroll)", I);
    /** "On Halo TV" is the TV app, not the name. */
    private static final Pattern NOT_ME = Pattern.compile("(?<=\\p{L} )h[aei]ll?ow?,? ?(?:t[ .]?v|t ?d|pilot)\\b", I);
    /** What comes after the last time the name was said, also in the middle of a song. */
    static String within(String heard) {
        if (!phrase.isEmpty()) return chosen(heard, false);
        String all = heard;
        // Blanked out with the same length, so that the rest can still be cut from the text.
        heard = NOT_ME.matcher(heard).replaceAll(x -> "_".repeat(x.group().length()));
        Matcher m = INSIDE.matcher(heard);
        String w = null;
        while (m.find()) w = tidy(all.substring(m.end()));
        if (w != null) return w;
        // "Hello" is sung a lot. In the middle of a song it only counts with a clear order behind it.
        m = Pattern.compile("(?:^|[^\\p{L}])(h[aei][iy]?l+(?:o|ow|a|or|os)?)[ ,.!?]+(?=\\p{L})", I).matcher(heard);
        while (m.find()) { String x = wake(all.substring(m.start(1))); if (x != null) w = x; }
        return w;
    }

    /** "Hillopen": the name and the next word in one. */
    private static final Pattern STUCK = Pattern.compile("\\b(h[aeiou]{1,2}ll?[ow]?)(open|play|pause|stop|scroll|text|call|set|turn|what|who)", I);
    private static final Pattern NEARLY = Pattern.compile("(?:^|[^\\p{L}])((?!hel[pd]|hol[deyi]|hal[ft]|halloween|hollywood|hulk|call)(?:h[aeiou]{1,3}[iy]?l+\\p{L}{0,3}|[pkcgt]a[iy]?l+(?:o|ow|a|e)?|health\\p{L}{0,2}))(?=$|[^\\p{L}])", I);
    /** Over music the name comes out mangled, as "Healer" or "Kale". Worth a moment of silence to hear better: only at the end of what was heard so far. */
    static boolean nearly(String heard) {
        if (!phrase.isEmpty()) { String[] x = plain(heard).split(" "); int n = phrase.split(" ").length + 2; return chosen(String.join(" ", java.util.Arrays.copyOfRange(x, Math.max(0, x.length - n), x.length)), false, slip() + 2) != null; }
        String[] w = plain(STUCK.matcher(heard).replaceAll("$1 $2")).split(" ");
        return NEARLY.matcher(String.join(" ", java.util.Arrays.copyOfRange(w, Math.max(0, w.length - 3), w.length))).find();
    }
    /** The clear order after such a mangled name, or null. */
    static String guess(String heard) {
        if (!phrase.isEmpty()) { Found f = chosen(heard, false, slip() + 2); String t = f == null ? "" : tidy(heard.substring(f.end)); return clear(t) ? t : null; }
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
        // An order with the name in front is the user's, even when it has "on Halo TV" in it as well.
        String order = wake(heard);
        if (same >= Math.ceil(w.length * (order != null && command(order) ? .85 : .6))) return true;
        // The ear writes its words differently from how they were said, and adds some of its own.
        return w.length > 2 && Titles.inside(heard, saying) > (order == null ? .66f : .8f);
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
    static boolean hello(String heard) { return phrase.isEmpty() && ONLY_HELLO.matcher(heard.trim()).matches(); }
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

    // ---- Meant for Halo, or for someone in the room?

    enum For { ME, MAYBE, OTHERS }

    /** Small words of spoken English, without those that are common in other languages too. Side talk in another language lacks them. From Optimus AI. */
    private static final java.util.Set<String> SMALL = java.util.Set.of(("the of and to is it you that this these those we i they she him her his my your our their its what when where who why how which there here are were be been being have had does did done can could would should "
        + "might must may not but if then than because for from with without about into onto over under after before between at by up out down off again just only very really actually also too now today tomorrow yesterday still even much many more most some any all every each other another same such few first second last next new good great right sure okay ok yes yeah "
        + "well like know think want need get got getting go going went make made take give let tell told say said see look help use used using work works working thing things something anything nothing everything someone anyone people time way lot kind bit back one two three don doesn didn isn aren wasn weren won wouldn couldn shouldn haven hasn hadn ll ve re "
        + "please thanks thank hi hello hey sorry maybe probably already always never through around while until them us").split(" "));
    /** Speech in another language: the ear writes it as that language's words, or as nonsense that only looks like English. */
    static boolean foreign(String t) {
        int all = 0, small = 0;
        for (String x : t.trim().split("\\s+")) {
            if (x.codePoints().anyMatch(c -> Character.isLetter(c) && c > 0x24F)) return true;
            String w = x.split("['’]")[0].toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}]", "");
            if (w.isEmpty()) continue;
            all++; if (SMALL.contains(w)) small++;
        }
        return all >= 5 && small < all * .15f;
    }

    private static final Pattern FILLER = Pattern.compile("^(?:(?:yeah|yes|yep|no|nope|okay|ok|oh|ah|hmm+|um+|uh+|haha|well|so|but|and|then|because|anyway|really|right|exactly|sure|sorry|bye|hey|hi|hello|hang on|hold on|one (?:second|sec|minute)|wait|now|babe|baby|honey|dear|bro|dude|man|mom|mum|dad|amma|nanna|guys)\\b[ ,.!?]*)+"),
        STATES = Pattern.compile("^(?:i|i'm|i've|i'll|i'd|we|we're|we've|we'll|they|they're|he|he's|he'll|she|she's|she'll|it|it's|that's|that|you|you're|you've|you'll|my|his|her|our|their|there's|this is|these are|let's|lets|nobody|everybody|everyone|someone|somebody|people)\\b.*"),
        WISHES = Pattern.compile("^(?:i (?:want|need|would like|wanna|wish)|i'd like|you (?:can|could|should|need to|have to))\\b.*"),
        ASKS_THEM = Pattern.compile(".*\\b(?:(?:do|are|were|did|have|had|will|would|should|don't|didn't|aren't|won't|can't|haven't) you|you (?:say|said|mean|meant|want|eat|ate|come|coming|go|going|doing|did|remember|feel|like|done|ready|okay|hungry|tired|sure|there|guys|both|all))\\b.*"),
        THEM = Pattern.compile(".*\\b(?:he|she|they|him|them|we|us|your|yours|yourself|you guys)\\b.*"),
        TO_THEM = Pattern.compile("^(?:(?:call|ask|text) your\\b|come|bring|pass|hurry|eat|drink|sit|stand|listen|guess|relax|calm|careful|give (?:me (?:a (?:second|sec|minute|moment|break|hug|hand)|that|your|one)|him|her|it)|take (?:it|care|your|a seat|this|that|him|her)|go (?:ahead|on|away|get|and|wash|eat|there|inside|outside|upstairs|downstairs|to (?:sleep|bed|your|the (?:kitchen|bathroom|door|car|shop|store)))|look (?:at (?:him|her|them|you|me|the (?:dog|cat|baby|kid|kids|bird|sky|car))|who)|what(?:'s| is) up|what happened|how (?:are|was) |how come|no way|are |were |did |have |do you|don't |why (?:not|did|are|do|is (?:he|she))|put (?:it|that|this|the|your|on your)|wash|clean|get (?:me|up|in|out|off|it|your)|leave (?:it|me|that)|let (?:me|him|her|us|them|it|go)|shut|stay|try (?:it|this|that)|tell me (?:honestly|again|later)).*"),
        THINGS = Pattern.compile("^(?:open|close|take|make|check|start|set|turn|add|order|call|find|pause|show|play)\\b.*\\b(?:door|doors|window|fridge|gate|curtains?|tap|stove|oven|shoes|dishes|dinner|lunch|breakfast|tea|coffee|water|salt|plates?|chairs?|bag|car|keys|jacket|coat|baby|kids?|dog|cat|bed|outside|with (?:the|your|my) (?:dog|cat|kids?|friends?|toys?|brother|sister))$"),
        CLEAR = Pattern.compile("^(?:please )?(?:open|launch|search|scroll|play|pause|set|turn|show|find|start|read|write|check|add|make|create|book|order|reply|close|switch|navigate|remind|text|message|call|send|translate|summari[sz]e|explain|download|save|copy|delete|type|paint|draw|watch|compare|cancel|stop|google)\\b.+");

    /** For words without the name, when the user may be talking to other people as well. MAYBE is for Claude to decide, quietly. */
    static For meant(String said) {
        String t = tidy(said).toLowerCase(Locale.ROOT).replace('’', '\'');
        if (live(t) != null) return For.ME;
        Quick q = quick(t);
        // "Go to sleep" and "good night" are said to children too.
        if (q != null && q.what.equals("off")) return t.matches(".*\\b(?:listening|hands ?free|halo|yourself)\\b.*") ? For.ME : For.OTHERS;
        if (q != null && !q.what.equals("open")) return For.ME;
        String r = FILLER.matcher(t).replaceFirst("");
        if (r.isEmpty()) return For.OTHERS;
        r = r.replaceFirst("^(?:can|could|will|would) you (?:please )?(?=" + "(?:" + VERBS + "|explain|translate|help|summari[sz]e|download|save)\\b)", "");
        boolean act = Parse.act(r, java.time.LocalDateTime.now()) != null, order = act || q != null || quick(r) != null || CLEAR.matcher(r).matches();
        if (!order && foreign(r)) return For.OTHERS;
        if (r.matches("^(?:tell me (?:when|if|once|about|what|which|who|how|where|why|the)|let me know|warn me|notify me|alert me|keep an eye|help me)\\b.*")) return THEM.matcher(r).matches() && !r.matches("^(?:tell me (?:when|if|once)|let me know)\\b.*") ? For.OTHERS : For.ME;
        if (THINGS.matcher(r).matches() || TO_THEM.matcher(r).matches()) return For.OTHERS;
        // What is written or said to someone else in a message is full of "you" and "he".
        boolean letter = r.matches("^(?:text|message|send|reply|write|type|email|remind|call|tell|search|translate|play|watch|paint|draw|make it|make this)\\b.+");
        if (!letter && ASKS_THEM.matcher(r).matches()) return r.matches("^(?:what|who|how|where|which) .*\\byou (?:see|think|know)\\b.*") ? For.MAYBE : For.OTHERS;
        if (STATES.matcher(r).matches()) return WISHES.matcher(r).matches() && !THEM.matcher(r).matches() ? For.MAYBE : For.OTHERS;
        if (act) return For.ME;
        if (!letter && THEM.matcher(r).matches()) return r.matches("^who(?:'s| is| was) (?:he|she)\\b.*") ? For.MAYBE : For.OTHERS;
        if (order) return For.ME;
        if (r.matches("^(?:what|who|whose|when|where|which|how (?:many|much|long|old|far|tall|big|do i|do|does|to)|why|explain|define|is|does|can i)\\b.+")) return For.ME;
        return r.contains(" ") ? For.MAYBE : For.OTHERS;
    }

    /** What is an order in it. After one is given, people often go on talking to someone else in the same breath. */
    static String only(String said) {
        String t = tidy(said);
        // In a message, a note or a search everything belongs to it.
        if (t.toLowerCase(Locale.ROOT).matches("^(?:please |can you |could you )?(?:text|message|send|reply|write|type|email|mail|remind|note|tell|translate|paint|draw|remember|add)\\b.*")) return t;
        String[] p = t.split("(?<=[.!?])\\s+|,? (?=(?:yeah|yes|anyway|haha),? )|, (?=(?:so|and|but|because) (?:i|he|she|they|we|you)\\b)");
        if (p.length < 2 || !clear(tidy(p[0])) && meant(p[0]) != For.ME) return t;
        StringBuilder b = new StringBuilder(p[0]);
        for (int i = 1; i < p.length; i++) { if (meant(p[i]) == For.OTHERS) break; b.append(' ').append(p[i]); }
        return tidy(b.toString());
    }

    /** The order after the name in the middle of other talk: "so I told him, Halo, pause the music". Only a clear one counts. */
    static String amid(String heard) { String w = within(heard); if (w == null || w.isEmpty()) return null; w = only(w); return clear(w) && meant(w) == For.ME ? w : null; }

    /** A word in between while Halo works: a correction or an addition, not talk. */
    static boolean steers(String said) {
        String t = tidy(said).toLowerCase(Locale.ROOT).replace('’', '\'');
        return t.matches("(?:no[ ,.]+)?(?:not (?:that|this|the)|the (?:other|first|second|third|last|next|left|right|top|bottom|blue|red|green|cheaper|cheapest|bigger|smaller|newer|older)|instead|actually|also|use|choose|pick|select|skip|don't|do not|wrong|wait|undo|go back|try|tap|press|click|scroll|make it|change it|that one|this one|and then|then|only|under|below|above|with|without)\\b.*") && !ASKS_THEM.matcher(t).matches() && !THEM.matcher(t).matches() && !foreign(t);
    }

    /** Live view: true to start it, false to end it, null when this is about something else. */
    static Boolean live(String said) {
        String t = tidy(said).toLowerCase(Locale.ROOT).replaceAll("[,.!?]", "").replaceFirst("^(?:please|can you|could you) ", "").replaceFirst(" please$", "");
        String v = "(?:a?li[vf]e|live)(?: ?(?:view|video|mode|screen))?";
        if (t.matches("(?:stop|end|turn off|switch off|close|exit|leave|quit) (?:the |my )?(?:" + v + "|(?:watching|looking at|seeing)(?: (?:me|my screen|the screen))?|(?:screen )?sharing(?: (?:my|the) screen)?)|turn (?:the )?" + v + " off|" + v + " off|(?:don't|do not) (?:watch|look at) my screen(?: any ?more)?")) return false;
        if (t.matches("(?:go|start|turn on|switch on|begin|open) (?:the |a |my )?" + v + "(?: now| again)?|turn (?:the )?" + v + " on|(?:live|life) (?:view|video|mode)(?: on)?|(?:watch|see|look at|follow) (?:my|the) screen(?: (?:live|with me|now|and help(?: me)?|and tell me))?|(?:share|start sharing) (?:my |the )?screen(?: with you)?|start (?:screen ?sharing|watching(?: my screen)?)|(?:look|watch) (?:along )?with me")) return true;
        return null;
    }
}
