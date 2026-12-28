package com.haloapps.pilot;

import java.util.List;

/** Talk that is not for Halo, orders in the middle of talk, and what moved on the screen. */
public final class LiveTest {
    static int n, bad;
    static void ok(String what, Object want, Object got) { n++; if (!java.util.Objects.equals(want, got)) { bad++; System.out.println("FAIL " + what + ": wanted " + want + ", got " + got); } }

    public static void main(String[] a) {
        for (String t : new String[] {"Did you eat?", "Yeah, I was telling him the same thing", "What are you doing?", "How are you?", "Come here for a second", "He said he will come tomorrow", "Let's go", "Go ahead", "Give me a second", "Look at him", "Can you close the door?", "Close the window", "Open the fridge",
            "I think we should leave at five", "Okay", "Yeah yeah", "Haha no way", "Where are they?", "What did she say?", "Go to sleep", "Good night", "Take your shoes off", "Bring me some water", "It's really cold today", "She's coming at six", "Are you ready?", "Why did he do that?", "Put it on the table",
            "Nuvvu ekkada unnav ippudu bayataki vellava", "Tum kahan ho abhi mujhe thoda kaam hai", "నువ్వు ఎక్కడ ఉన్నావు", "Do you want some tea?", "Make some coffee", "Honey, where is your bag?", "What happened?", "No, we can do that later", "That's what I told her", "Don't worry about it", "Have you seen my keys?", "My mom called yesterday", "Wait, what?", "Turn off the stove", "Call your brother", "Play with the kids", "Tell me what he said", "Let me go"})
            ok("others: " + t, Voice.For.OTHERS, Voice.meant(t));
        for (String t : new String[] {"Open WhatsApp", "scroll down", "Go back", "Turn up the volume", "Play Dune on Halo TV", "Text Sam that I will be there", "Text Sam, are you coming tonight?", "Set a timer for five minutes", "What time is it?", "What's the weather tomorrow?", "Search for cheap flights to Hyderabad", "Can you open the camera?", "Could you play some music?",
            "Turn off Bluetooth", "Find the cheapest one", "Show me my photos", "Who is the president of France?", "What does this mean?", "How much is this?", "Okay, now open YouTube", "Pause the music", "Call mom", "Translate this page", "Summarize this", "Read this", "Go live", "Stop watching", "And then open Spotify", "Order a pizza", "How do I turn this off?", "Close this app", "Next video", "Play Premalu", "Make it as if she is running on a beach", "Paint her in a red saree", "Tell me when the download is done", "Let me know if the price drops", "Tell me when someone scores", "Help me fill this in"})
            ok("me: " + t, Voice.For.ME, Voice.meant(t));
        for (String t : new String[] {"I want to see my photos", "I need a taxi", "What do you see?", "tell mom about it"}) ok("not for sure: " + t, true, Voice.meant(t) != Voice.For.ME);
        ok("i want", Voice.For.MAYBE, Voice.meant("I want to see my photos")); ok("what do you see", Voice.For.MAYBE, Voice.meant("What do you see?"));
        ok("goes on talking", "Turn up the volume", Voice.only("Turn up the volume. Yeah so I was telling him")); ok("two orders", "Open YouTube. Search for cats", Voice.only("Open YouTube. Search for cats.")); ok("a message", "Text Sam I will be late. Are you home", Voice.only("Text Sam I will be late. Are you home?")); ok("one", "Open WhatsApp", Voice.only("Open WhatsApp."));
        ok("one then talk", "Pause the music", Voice.only("Pause the music. What did you say?"));
        ok("amid", "pause the music", Voice.amid("So I told him, Halo, pause the music")); ok("amid and on", "open YouTube", Voice.amid("Yeah he came, Halo, open YouTube. So what did you say")); ok("about it", null, Voice.amid("I made an app called Halo and he likes it")); ok("no name", null, Voice.amid("So he told me to pause the music"));
        // As the two models wrote the recordings.
        ok("rec 1", "go live", Voice.wake("Hilo go live")); ok("rec 2", "Go live", Voice.only("Go live."));
        ok("rec 3", "scrolled down", Voice.only(Voice.wake("Halo scrolled down, yeah, so I was telling him about it."))); ok("rec 4", "scroll down", Voice.only(Voice.wake("Hello scroll down. Yeah, so I was telling him about it")));
        for (String t : new String[] {"So I told him, hello, open messages test", "So I told him Helo, open messages test", "So I told him, halo, open messages test.", "So I told him Halo open messages test."}) ok(t, "open messages test", Voice.amid(t));
        for (String t : new String[] {"Did you read already?", "Did you eat", "Yao, I was telling him the same thing yesterday.", "Yeah, oh, I was telling him the same thing yesterday"}) ok(t, Voice.For.OTHERS, Voice.meant(t));
        for (String t : new String[] {"What was that", "What does this mean?", "Tell me when the download is done.", "Where do I send it?"}) ok(t, true, Voice.meant(t) != Voice.For.OTHERS);
        ok("two in one", "Open YouTube and play Dune", Voice.only("Open YouTube and play Dune"));
        for (String t : new String[] {"No, the other one", "not that one", "the blue one", "Use my work email", "Don't send it", "Wait, go back", "Actually Friday", "Also add milk"}) ok("steers: " + t, true, Voice.steers(t));
        for (String t : new String[] {"Did you eat?", "He is here", "What time is it", "Yeah", "Then he said no", "Wait, did you call them"}) ok("does not: " + t, false, Voice.steers(t));
        for (String t : new String[] {"go live", "Go life.", "start live view", "watch my screen", "look at my screen", "share my screen", "live view", "turn on live video", "turn live view on"}) ok(t, true, Voice.live(t));
        for (String t : new String[] {"stop live", "stop watching", "end live view", "stop looking at my screen", "turn off live view", "stop sharing my screen", "turn live view off"}) ok(t, false, Voice.live(t));
        for (String t : new String[] {"live cricket score", "watch Dune", "stop", "where do I live", "watch the news", "open live tv", "stop the music"}) ok(t, null, Voice.live(t));
        ok("foreign", true, Voice.foreign("Bueno pues mañana hablamos con ellos sobre el precio")); ok("english", false, Voice.foreign("Do you support Walmart, Target Plus and Mable inventory sync?"));
        // What moved.
        int w = 96, h = 192; int[] p = new int[w * h], q; java.util.Arrays.fill(p, 0xFFFFFFFF); q = p.clone();
        ok("same", 0f, Strip.apart(Strip.print(p, w, h), Strip.print(q, w, h)));
        for (int y = 100; y < 104; y++) for (int x = 10; x < 20; x++) q[y * w + x] = 0xFF2040F0;
        float small = Strip.apart(Strip.print(p, w, h), Strip.print(q, w, h)); ok("a small bar grows", true, small > .001 && small < .01);
        java.util.Arrays.fill(q, 0xFF000000); ok("another page", 1f, Strip.apart(Strip.print(p, w, h), Strip.print(q, w, h))); ok("nothing before", 1f, Strip.apart(null, Strip.print(q, w, h)));
        long[] at = new long[20]; float[] m = new float[20]; for (int i = 0; i < 20; i++) { at[i] = 1000 + i * 500; m[i] = .02f; } m[7] = .9f; m[13] = .5f;
        List<Integer> k = Strip.pick(at, m, 0, 99_999, 5); ok("five moments", 5, k.size()); ok("with the big changes", true, k.contains(7) && k.contains(13)); ok("in order", true, k.equals(k.stream().sorted().toList()));
        ok("only since then", List.of(18, 19), Strip.pick(at, m, 10_000, 99_999, 5)); ok("none", List.of(), Strip.pick(at, m, 50_000, 99_999, 5));
        for (int i = 0; i < 20; i++) at[i] = i < 19 ? 1000 + i : 60_000; ok("a burst and a late one", 5, Strip.pick(at, m, 0, 99_999, 5).size());
        ok("ago", "12 s, 5.0 s and 1.5 s ago", Strip.ago(new long[] {0, 7000, 10_500}, List.of(0, 1, 2), 12_000)); ok("one ago", "2.0 s ago", Strip.ago(new long[] {1000}, List.of(0), 3000));
        System.out.println(bad == 0 ? "live: all " + n + " checks passed" : bad + " of " + n + " failed"); if (bad > 0) System.exit(1);
    }
}
