package com.haloapps.pilot;

import java.io.FileReader;
import java.time.LocalDateTime;
import java.util.List;

/** Film names as speech models write them, and Halo's own voice coming back. */
public final class TitlesTest {
    static int n, bad;
    static void ok(String what, boolean is) { n++; if (!is) { bad++; System.out.println("FAIL " + what); } }
    static Titles t;
    /** `sure`: it needs no second thought. Otherwise it has to be among the ones that Claude gets to see. */
    static void film(String want, boolean sure, String... heard) { List<Titles.Hit> l = t.like(8, heard); Titles.Hit s = Titles.sure(l); ok(String.join("/", heard) + " -> " + want + ", got " + (s == null ? "unsure " : "sure ") + l, sure ? s != null && s.name().equals(want) : (s == null || s.name().equals(want)) && l.stream().anyMatch(h -> h.name().equals(want))); }
    static void own(String heard, String said, boolean is) { ok(heard + " | own voice " + is + " " + Titles.inside(heard, said), Voice.echo(heard, said) == is); }
    static void order(String said, String want) { Parse.Act a = Parse.act(said, LocalDateTime.now()); ok(said + " -> " + want + ", got " + a, a != null && a.kind().equals("tv") && a.text().equals("watch:" + want + "||")); }

    public static void main(String[] x) throws Exception {
        java.nio.file.Path made = java.nio.file.Path.of("app/src/main/assets/films.tsv");
        List<String> now = Titles.make(java.nio.file.Files.readAllLines(java.nio.file.Path.of("test/films-source.tsv")));
        // After a change to how names are heard: java ... TitlesTest make
        if (x.length > 0) java.nio.file.Files.write(made, now);
        ok("the list in the app is the one made from the source", now.equals(java.nio.file.Files.readAllLines(made)));
        t = new Titles(new FileReader("app/src/main/assets/films.tsv"));
        film("Dhurandhar", true, "Dhurandhar"); film("Dhurandhar", true, "Durandhar"); film("Dhurandhar", true, "Dhurandar"); film("Dhurandhar", false, "duranda"); film("Dhurandhar", false, "deur undor"); film("Dhurandhar", false, "Thurandhar");
        film("Premalu", true, "Premalu"); film("Premalu", false, "Prema Lu"); film("Premalu", false, "praymaloo"); film("Premalu", false, "Primaloo"); film("Premalu", false, "Premlu");
        film("Dune", true, "Dune"); film("Dune", false, "dion"); film("Dune", false, "duel", "dune");
        film("Kalki", true, "Kalki"); film("Kalki", false, "calci"); film("Baahubali", false, "Bahubli"); film("Baahubali", false, "Bafu Bali"); film("Oppenheimer", true, "Oppenheimer"); film("Oppenheimer", false, "open him or"); film("Interstellar", true, "interstellar"); film("Pushpa 2", false, "Pushpa two"); film("The Matrix", true, "the matrix"); film("RRR", false, "RRR");
        ok("no film sounds like this", Titles.sure(t.like(8, "star sports one hindi")) == null);
        String s = "I started Premalu (2024, Telugu) in Halo TV, but it was still loading when I last looked.";
        own("The mouth Cassing. I started prima twenty twenty four in Tella goo in Halo TV, but it was still loading when I", s, true);
        own("Asking halo TV for Primalo", "Asking Halo TV for Premalu", true); own("play Dune movie on HelloDV", "Asking Halo TV for Dune. Opening Halo TV", false); own("Halo, play Dune on Halo TV", "I started Premalu on Halo TV", false); own("but Premalu is playing on TV", "I couldn't reach the TV and Halo TV isn't signed in on this phone, so I can't play Premalu.", false); own("play Dhurandhar movie on Halo TV", "Playing Premalu on Halo TV", false); own("turn the volume up", "I can't reach your Fire TV. It does not answer. Is it on?", false);
        ok("TV app is not the name", Voice.within("I started it in Halo TV, but it was still loading") == null); ok("the name before the TV app", "play Dune on Halo TV".equals(Voice.within("la la Halo, play Dune on Halo TV"))); ok("the name at the start", "TV volume up".equals(Voice.within("Halo TV volume up")));
        ok("after", "open the clock".equals(Voice.after("Hilo, open the clock."))); ok("after", "play Dune on the T V".equals(Voice.after("Hale play Dune on the T V."))); ok("not after", Voice.after("Play Dune on the TV") == null);
        order("Play Dhurandhar movie on Hello T V.", "dhurandhar"); order("play Dune movie on HelloDV", "dune"); order("Play the runa movie on Helo TV", "the runa"); order("Hello Davi".isEmpty() ? "" : "play Dune movie on Hello Davi", "dune"); order("Played Premalu on Halo Tv.", "premalu"); order("Play Dune Mui on Halo TV.", "dune"); order("play Pushpa 2 on my TV", "pushpa 2");
        System.out.println("titles: " + (n - bad) + " of " + n + " right"); if (bad > 0) System.exit(1);
    }
}
