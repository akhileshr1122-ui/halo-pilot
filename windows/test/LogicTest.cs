using System.Text.RegularExpressions;
namespace HaloPilot;
/// <summary>Understanding orders, without Windows. Every way of saying every command is tried as well.</summary>
public static class LogicTest
{
    static int n, bad;
    static void Ok(string what, bool is_) { n++; if (!is_) { bad++; Console.WriteLine("FAIL " + what); } }
    static Skills s = null!;
    static string Do(string said) => string.Join(" + ", s.Understand(said).Select(o => o.Does + (o.Text.Length > 0 && o.Skill.Free ? ":" + o.Text : "")));
    static void Is(string said, string want) { var g = Do(said); Ok($"{said} -> {want}, got {(g.Length == 0 ? "Claude" : g)}", g == want); }
    public static int Run(string file)
    {
        s = new Skills(File.ReadAllText(file));
        // Every example the window shows must do just what it stands for.
        foreach (var k in s.All) { var e = k.Example; var o = s.Understand(e); Ok($"example \"{e}\" is {k.Name}, got {(o.Count == 0 ? "Claude" : o[0].Skill.Name)}", o.Count == 1 && o[0].Skill == k); }
        Is("Refresh the page.", "keys f5"); Is("Can you refresh this page, please?", "keys f5"); Is("reload", "keys f5"); Is("Turn the volume up.", "do volume +10"); Is("Volume up", "do volume +10"); Is("Turn it down", "do volume -10"); Is("Set the volume to 40%.", "do volume 40"); Is("volume to twenty five", "do volume 25"); Is("Volume 30.", "do volume 30"); Is("Turn the volume up by 20", "do volume +20");
        Is("Increase brightness", "do brightness +15"); Is("Increase the brightness to 80 percent", "do brightness 80"); Is("Brightness 50", "do brightness 50"); Is("decrease the brightness by ten", "do brightness -10"); Is("Full brightness", "do brightness 100"); Is("Make the screen darker", "do brightness -15");
        Is("increased the brightness", "do brightness +15"); Is("Opened Chrome", "open:chrome"); Ok("played wakes", Voice.Wake("Hello played Dune on Netflix") == "played Dune on Netflix");
        Is("Copy that", "keys ctrl+c"); Is("paste", "keys ctrl+v"); Is("Undo.", "keys ctrl+z"); Is("select all", "keys ctrl+a"); Is("copy everything", "keys ctrl+a, ctrl+c"); Is("Save this", "keys ctrl+s"); Is("Take a screenshot", "keys win+printscreen"); Is("take a snip", "keys win+shift+s");
        Is("Open Chrome", "open:chrome"); Is("Open Notepad and type Hello there, Sam", "open:notepad + type:Hello there, Sam"); Is("Close Spotify", "close:spotify"); Is("switch to Excel", "switch:excel"); Is("open settings", "settings home"); Is("Open Wi-Fi settings", "settings network-wifi"); Is("turn off Bluetooth", "do bluetooth off"); Is("turn wi-fi on", "do wifi on");
        Is("Open a new tab", "keys ctrl+t"); Is("close this tab", "keys ctrl+w"); Is("close the window", "keys alt+f4"); Is("go to tab three", "keysn ctrl+3"); Is("next tab", "keys ctrl+tab"); Is("go back", "keys alt+left"); Is("Scroll down", "wheel -5"); Is("Scroll up a", ""); Is("go to the top of the page", "keys ctrl+home"); Is("zoom in", "keys ctrl+plus");
        Is("Search for cheap flights to Hyderabad", "web:cheap flights to Hyderabad"); Is("google weather in Saskatoon", "web:weather in Saskatoon"); Is("search YouTube for lo-fi music", "youtube:lo-fi music"); Is("play Naatu Naatu on YouTube", "youtube:Naatu Naatu"); Is("open youtube.com", "site:youtube.com"); Is("Find my file resume", "findfile:resume");
        Is("click Send", "click:send"); Is("Click on the Sign in button", "click:sign in button"); Is("double click", "mouse double"); Is("press enter", "enter"); Is("press escape", "keys esc"); Is("type I will be there by 7.", "type:I will be there by 7"); Is("type hello and press enter", "type:hello + enter");
        Is("lock the computer", "do lock"); Is("Shut down", "do shutdown"); Is("restart the laptop", "do restart"); Is("minimize everything", "keys win+d"); Is("snap it to the left", "keys win+left"); Is("maximize", "keys win+up"); Is("play", "media playpause"); Is("next song", "media next"); Is("mute", "do mute on"); Is("unmute", "do mute off"); Is("mute my mic", "do micmute on");
        Is("dark mode", "do dark on"); Is("turn off dark mode", "do dark off"); Is("what time is it?", "do time"); Is("set a timer for ten minutes", "timer:10 minutes"); Is("how much battery do I have left", ""); Is("battery level", "do battery"); Is("open downloads", "folder downloads"); Is("empty the recycle bin", "do emptybin"); Is("stop", "halo stop"); Is("what can you do", "halo learn");
        foreach (var c in new[] { "Reply to the last email from Sam and say yes", "open the email from IRCC", "find the cheapest laptop on Amazon and compare them", "summarize this page", "write a message to Priya", "open my last invoice and check the total", "why is my computer slow", "close all the tabs that are about shopping", "search for a red dress on Amazon", "delete the emails from LinkedIn", "make a table in Excel with my expenses" }) Is(c, "");
        Ok("shut down asks", s.Understand("shut down the computer")[0].Skill.Asks); Ok("empty bin asks", s.Understand("empty the trash")[0].Skill.Asks); Ok("delete asks", s.Understand("delete this file")[0].Skill.Asks); Ok("copy does not ask", !s.Understand("copy")[0].Skill.Asks);
        Ok("teach " + s.Teach("How do I take a screenshot?"), s.Teach("How do I take a screenshot?")!.StartsWith("Press Windows + PrtScn. Or say “take a screenshot”")); Ok("teach copy", s.Teach("what is the shortcut for copy")!.StartsWith("Press Ctrl + C.")); Ok("teach bright " + s.Teach("how can I increase the brightness"), s.Teach("how can I increase the brightness")!.StartsWith("Or say")); Ok("teach nothing", s.Teach("how do I bake bread") == null);
        void Sum(string q, string? w) => Ok($"{q} = {w}, got {Skills.Sum(q)}", Skills.Sum(q) == w);
        Sum("What is 15 percent of 80?", "12"); Sum("what's 12 times 12", "144"); Sum("2 plus 3 times 4", "14"); Sum("1,250 divided by 4", "312.5"); Sum("what is 15% of 200", "30"); Sum("what is love", null); Sum("100 - 45", "55"); Sum("3.5 times 2", null);
        Ok("ten minutes", Skills.Seconds("ten minutes") == 600); Ok("hour", Skills.Seconds("an hour") == 3600); Ok("mixed", Skills.Seconds("1 hour and 20 minutes") == 4800); Ok("none", Skills.Seconds("tea") == 0);
        void Wake(string h, string? w, bool m = false) => Ok($"{h} wakes {w ?? "not"}, got {Voice.Wake(h, m) ?? "not"}", Voice.Wake(h, m) == w);
        Wake("Halo, open Chrome.", "open Chrome"); Wake("Hey Halo refresh", "refresh"); Wake("Hello", ""); Wake("Hello, increase brightness.", "increase brightness"); Wake("Hello Sam how are you", null); Wake("Halloween is near", null); Wake("I said halo to him", null); Wake("la la love you Halo, next song", "next song", true); Wake("playing on Halo TV now", null, true); Wake("Hilo volume up", "volume up"); Wake("open Chrome", null);
        Ok("echo", Voice.Echo("volume is at forty", "The volume is at forty percent")); Ok("not echo", !Voice.Echo("Halo open Chrome", "Opening Notepad")); Ok("yes", Voice.Answer("Yes, send it.") == true); Ok("no", Voice.Answer("No don't") == false); Ok("neither", Voice.Answer("the blue one") == null);
        void Risk(string l, string w, bool b = true, string app = "chrome") => Ok($"{l}: {w}, got {Rules.Risk(l, b, false, app)}", Rules.Risk(l, b, false, app) == w);
        Risk("Send (Ctrl+Enter)", "send"); Risk("Send", "send"); Risk("Place your order", "pay"); Risk("Buy now", "pay"); Risk("Delete", "delete"); Risk("Search", ""); Risk("Checkout", ""); Risk("Install", "settings"); Risk("Bluetooth", "settings", true, "systemsettings"); Risk("Back", "", true, "systemsettings"); Risk("Post", "send"); Risk("Add to cart", ""); Risk("Pay $20.00", "pay"); Risk("Save", "");
        Ok("terminal", Rules.Never("powershell", "Windows PowerShell")); Ok("bank", Rules.Never("chrome", "TD Canada Trust EasyWeb Banking - Google Chrome")); Ok("power bank", !Rules.Never("chrome", "Anker power bank - Amazon")); Ok("chrome", !Rules.Never("chrome", "Gmail - Inbox")); Ok("own", Rules.Never("HaloPilot", "Halo Pilot"));
        Ok("enter in chat", Rules.EnterAsks("Type a message", true, "whatsapp")); Ok("enter in search", !Rules.EnterAsks("Search Google or type a URL", true, "chrome")); Ok("enter in notepad", !Rules.EnterAsks("Text editor", true, "notepad")); Ok("ctrl enter", Rules.Keys("ctrl+enter", "chrome") == "send"); Ok("password", Rules.Secret("Enter your password")); Ok("private", Rules.TooPrivate("card 4111 1111 1111 1111"));
        // The song goes, the voice stays.
        var rng = new Random(3); var echo = new Echo(); double left = 0, was = 0; var room = new float[2600]; for (int i = 0; i < room.Length; i++) room[i] = i < 900 ? 0 : (float)((rng.NextDouble() - .5) * Math.Exp(-(i - 900) / 260.0) * .3); room[900] = .5f;
        var song = new float[16000 * 14]; float lp = 0; for (int i = 0; i < song.Length; i++) { lp = lp * .6f + (float)(rng.NextDouble() - .5) * .4f; song[i] = lp * (float)(.6 + .4 * Math.Sin(i / 2600.0)); }
        for (int o = 0; o + 512 <= song.Length; o += 512) { var x = new float[512]; for (int i = 0; i < 512; i++) { float v = 0; for (int k = 900; k < room.Length && k <= o + i; k++) v += song[o + i - k] * room[k]; x[i] = v; } echo.song(song[o..(o + 512)], 512); var y = echo.clean(x); if (o > 16000 * 10) for (int i = 0; i < 512; i++) { was += x[i] * x[i]; left += y[i] * y[i]; } }
        double db = 10 * Math.Log10(was / Math.Max(left, 1e-12)); Ok($"takes the song out: {db:0} dB", db > 15);
        Console.WriteLine($"takes {db:0} dB of the song away"); Console.WriteLine($"logic: {n - bad} of {n} right, {s.All.Count} commands, {s.All.Sum(k => k.Say.Length)} ways of saying them");
        return bad;
    }
#if !WINDOWS
    public static int Main(string[] a) => Run(a[0]) > 0 ? 1 : 0;
#endif
}
