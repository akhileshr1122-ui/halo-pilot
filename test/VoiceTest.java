package com.haloapps.pilot;

/** What wakes Halo and what does not. The lines are what the speech model wrote for real recordings. */
public final class VoiceTest {
    static int n, bad;
    static void ok(String what, Object want, Object got) { n++; if (!java.util.Objects.equals(want, got)) { bad++; System.out.println("FAIL " + what + ": wanted " + want + ", got " + got); } }
    static void wake(String heard, String want) { ok("\"" + heard + "\"", want, Voice.wake(heard)); }
    static void quick(String said, String what, String name) { ok("quick \"" + said + "\"", what == null ? null : new Voice.Quick(what, name), Voice.quick(said)); }

    public static void main(String[] a) {
        wake("Halo, open the clock", "open the clock"); wake("Halo open WhatsApp.", "open WhatsApp"); wake("Halotext Sam that I will be there", "text Sam that I will be there"); wake("Halo's search for running shoes", "search for running shoes");
        wake("Hey Halo, scroll down", "scroll down"); wake("Halo", ""); wake("Halo.", ""); wake("Halo, what is the weather", "what is the weather"); wake("Hallo, go back", "go back"); wake("HaloSearch for shoes", "Search for shoes");
        wake("Hello, open the clock", "open the clock"); wake("Hello go back", "go back"); wake("Kello opened the clock", "opened the clock"); wake("Palo text Sam that", "text Sam that"); wake("Hey low, open the cloth", "open the cloth"); wake("Helo scroll down", "scroll down"); wake("Hilo stop", "stop");
        for (String s : new String[] {"Hello, how are you today?", "Hello", "Hey, hello there, open the door", "I play halo on my Xbox", "The hollow tree fell down", "How long is it?", "Hello, is this the pharmacy?", "She said hello to everyone", "A low price is good", "All of them came home", "Halloween party tonight", "Hello, look at this", "Hello, tell me", "Hallway lights", "Open the door", "Hello, go on", "Half of it"}) wake(s, null);
        ok("hello", true, Voice.hello("Hello.")); ok("hello how", false, Voice.hello("Hello, how are you")); ok("command", true, Voice.command("open the clock")); ok("talk", false, Voice.command("I was at home yesterday"));
        quick("open the clock", "open", "clock"); quick("opened the clock", "open", "clock"); quick("Open WhatsApp", "open", "whatsapp"); quick("open the camera app", "open", "camera"); quick("Go back.", "back", ""); quick("go home", "home", ""); quick("home", "home", ""); quick("scroll down", "down", ""); quick("Scrolled up a little", "up", "");
        quick("turn off", "off", ""); quick("stop listening", "off", ""); quick("stop", "stop", ""); quick("Stock.", "stop", ""); quick("never mind", "stop", ""); quick("turn off the lights", null, ""); quick("text Sam that I'm late", null, ""); quick("open WhatsApp and send Sam a photo of it", null, "");
        for (String s : new String[] {"Yes", "Yes, send it.", "yeah", "Send it", "Okay", "go ahead", "Yes please"}) ok(s, Voice.Say.YES, Voice.answer(s));
        for (String s : new String[] {"No", "No.", "Don't send it", "cancel", "no thanks", "stop", "never mind"}) ok(s, Voice.Say.NO, Voice.answer(s));
        for (String s : new String[] {"Change it to eight", "make it eight instead", "No, say eight o'clock"}) ok(s, Voice.Say.CHANGE, Voice.answer(s));
        for (String s : new String[] {"yes but not now", "send the other one", "I said yes to him", "what", "", "yesterday", "no yes", "okay so then"}) ok(s, Voice.Say.UNCLEAR, Voice.answer(s));
        for (String t : new String[] {"scroll", "next post", "swipe up", "scroll more", "next reel", "scrawl down"}) quick(t, "down", "");
        quick("previous post", "up", "");
        java.util.Set<String> own = java.util.Set.of("hello"); ok("own", "what is the time", Voice.wake("Hello, what is the time", own)); ok("own hello", "", Voice.wake("Hello", own)); ok("own hellos", null, Voice.wake("Helloween", own));
        ok("in a song", "pause the music", Voice.within("baby I can see your halo, pause the music")); ok("last one", "stop", Voice.within("Halo halo halo stop")); ok("song", null, Voice.within("I want to dance with somebody")); ok("hallway", null, Voice.within("down the hallway we go"));
        for (String q : new String[] {"What is the capital of France", "who was Gandhi", "how tall is Everest", "explain inflation", "tell me about Mars"}) ok(q, true, Voice.question(q));
        for (String q : new String[] {"what is this", "what's on my screen", "open YouTube", "how is the weather", "what are my messages", "text Sam"}) ok(q, false, Voice.question(q));
        wake("Hello, what time is it", "what time is it"); wake("Hilo turn off Bluetooth", "turn off Bluetooth"); wake("Hello wake me up at seven AM", "wake me up at seven AM"); wake("Hello, who was Isaac Newton", "who was Isaac Newton");
        for (String no : new String[] {"Hello, how are you today", "Hello, who is this", "Hello, is anybody there", "Hello, I will call you later", "Hello my friend", "He will be there at five", "Hello, what are you doing"}) wake(no, null);
        ok("yes, sin did", Voice.Say.YES, Voice.answer("Yes, sin did")); ok("yes sent it", Voice.Say.YES, Voice.answer("Yes sent it")); ok("yes but", Voice.Say.UNCLEAR, Voice.answer("Yes but not now"));
        ok("echo", true, Voice.echo("remind you to call the bank", "I'll remind you to call the bank at 5 PM")); ok("no echo", false, Voice.echo("Halo stop talking", "I'll remind you to call the bank at 5 PM")); ok("no echo 2", false, Voice.echo("open Instagram", "You have three new messages"));
        ok("simple", true, Voice.simple("turn the TV volume up")); ok("not simple", false, Voice.simple("find rooms below 800 and bookmark them")); ok("not simple 2", false, Voice.simple("look for emails from IRCC")); ok("wants", true, Voice.wants("look for emails from IRCC")); ok("wants not", false, Voice.wants("play some music on Spotify"));
        ok("hello in a song", "open messages test", Voice.within("Open messages test. Hello open messages test")); ok("sung hello", null, Voice.within("hello from the other side hello can you hear me"));
        n++; if (!"turn off the TV".equals(Voice.wake("Health turn off the TV"))) { bad++; System.out.println("FAIL health"); }
        n++; if (Voice.wake("Health is more important than money") != null) { bad++; System.out.println("FAIL health talk"); }
        for (String x : new String[] {"Healer set the", "I think Kale", "the sky hello", "Hill what", "oh payl quick"}) { n++; if (!Voice.nearly(x)) { bad++; System.out.println("FAIL nearly " + x); } }
        for (String x : new String[] {"I will always love you", "the budget should stay", "help me", "while I wait for you", "all of the lights", "halogen lamps are on now here"}) { n++; if (Voice.nearly(x)) { bad++; System.out.println("FAIL not nearly " + x); } }
        n++; if (!"play the matrix on the TV".equals(Voice.wake("Hey, we'll play the matrix on the TV"))) { bad++; System.out.println("FAIL hey we'll"); }
        n++; if (Voice.wake("Hey, we'll see you there tomorrow") != null) { bad++; System.out.println("FAIL hey we'll see"); }
        String[][] g = {{"my love Healer set a timer for ten minutes", "set a timer for ten minutes"}, {"Hill what time is it", "what time is it"}, {"Hillopen Messages test", "open Messages test"}, {"take me to the hill and back again", null}, {"Payl turn on Bluetooth", "turn on Bluetooth"}};
        for (String[] x : g) { n++; if (!java.util.Objects.equals(Voice.guess(x[0]), x[1])) { bad++; System.out.println("FAIL guess " + x[0] + " -> " + Voice.guess(x[0])); } }
        n++; if (!"be slow, please".equals(Voice.wake("Kalo, be slow, please"))) { bad++; System.out.println("FAIL kalo"); }
        Voice.answersTo("Jarvis", java.util.Set.of("jarviz"));
        String[][] j = {{"Jarvis, open the clock", "open the clock"}, {"Jarvis", ""}, {"Hey Jarvis what time is it", "what time is it"}, {"Jervis, open the clock", "open the clock"}, {"Jarviz play music", "play music"}, {"Jarvisopen the clock", "open the clock"}, {"Jar vis, open the clock", "open the clock"},
            {"Halo, open the clock", null}, {"Hello", null}, {"I told Jarvis to go", null}, {"Harvest is late this year", null}, {"Travis is here", null}, {"Service, what time is it", null}, {"Open the clock", null}, {"", null}};
        for (String[] x : j) { n++; if (!java.util.Objects.equals(Voice.wake(x[0]), x[1])) { bad++; System.out.println("FAIL jarvis " + x[0] + " -> " + Voice.wake(x[0])); } }
        n++; if (!"pause the music".equals(Voice.within("love me baby Jarvis, pause the music"))) { bad++; System.out.println("FAIL jarvis in a song"); }
        n++; if (Voice.within("baby I love you hello can you hear me") != null) { bad++; System.out.println("FAIL jarvis song"); }
        n++; if (Voice.hello("Hello")) { bad++; System.out.println("FAIL jarvis hello"); }
        Voice.answersTo("hey halo", java.util.Set.of());
        String[][] h = {{"Hey Halo, open the clock", "open the clock"}, {"Hey hello, open the clock", "open the clock"}, {"Halo, open the clock", null}, {"Hello there", null}, {"Hey Halo", ""}, {"Hey, how are you", null}};
        for (String[] x : h) { n++; if (!java.util.Objects.equals(Voice.wake(x[0]), x[1])) { bad++; System.out.println("FAIL hey halo " + x[0] + " -> " + Voice.wake(x[0])); } }
        for (String x : new String[] {"Jarvis", "Optimus", "Hey Halo", "Captain", "Computer", "Phoenix", "hey buddy", "Rowdy"}) { n++; if (Voice.unfit(x) != null) { bad++; System.out.println("FAIL unfit " + x + ": " + Voice.unfit(x)); } }
        for (String x : new String[] {"", "Bob", "hello", "Alexa", "hey Siri", "stop", "open", "హలో", "a very long phrase indeed", "okay"}) { n++; if (Voice.unfit(x) == null) { bad++; System.out.println("FAIL fits " + x); } }
        Voice.answersTo("", java.util.Set.of());
        n++; if (!"open the clock".equals(Voice.wake("Halo, open the clock"))) { bad++; System.out.println("FAIL back to halo"); }
        System.out.println("voice: " + (n - bad) + " of " + n + " right");
        if (bad > 0) System.exit(1);
    }
}
