using System.Diagnostics;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace HaloPilot;

/// <summary>Runs the whole app on a real Windows computer: programs, keys, windows, hearing and Claude's steps. Only Claude's server is a stand-in.</summary>
public static class Test
{
    static readonly string Out = Environment.GetEnvironmentVariable("HALO_OUT") ?? Path.GetTempPath(); static int n, bad;
    public static void Say(string s) { File.AppendAllText(Path.Combine(Out, "test.txt"), s + "\n"); }
    static bool Ok(string what, bool is_, string more = "") { n++; if (!is_) bad++; Say((is_ ? "PASS " : "FAIL ") + what + (is_ || more.Length == 0 ? "" : " (" + more + ")")); return is_; }
    static int mark; static string Since => string.Join("\n", Log.Text.Split('\n').Skip(mark)); static void Clear() { mark = Log.Text.Length == 0 ? 0 : Log.Text.Split('\n').Length; }
    static bool Heard(string re, string what, int s = 12) { for (int i = 0; i < s * 10; i++) { if (Regex.IsMatch(Since, re)) return Ok(what, true); Thread.Sleep(100); } return Ok(what, false, "no " + re + " in: " + string.Join(" / ", Since.Split('\n').TakeLast(8).Select(x => x.Length > 230 ? x[..230] : x))); }
    static bool Until(Func<bool> f, int s = 8) { for (int i = 0; i < s * 10; i++) { try { if (f()) return true; } catch (Exception e) when (e is InvalidOperationException or System.Runtime.InteropServices.COMException) { } Thread.Sleep(100); } return false; }

    static void Shot(string name)
    {
        try { var v = System.Windows.Forms.SystemInformation.VirtualScreen; using var b = new System.Drawing.Bitmap(v.Width, v.Height); using (var g = System.Drawing.Graphics.FromImage(b)) g.CopyFromScreen(v.Left, v.Top, 0, 0, b.Size); b.Save(Path.Combine(Out, name + ".png")); } catch (Exception e) { Say("no picture: " + e.Message); }
    }

    public static int Run(Hub hub, Dispatcher ui)
    {
        T On<T>(Func<T> f) => ui.Invoke(f); void Un(Action a) => ui.Invoke(a);
        void Do(string s, bool spoken = false) { Clear(); hub.Do(s, spoken); }
        string Clip() => On(() => { try { return Clipboard.GetText(); } catch (System.Runtime.InteropServices.COMException) { return ""; } });
        string There() { var s = Eyes.Look(); return string.Join("|", s.Items.Where(i => i.Text).Select(i => i.Value)); }
        var file = Path.Combine(Out, "skills.txt"); File.WriteAllText(file, Program.Read("skills.txt")); File.WriteAllText(Path.Combine(Out, "logic.json"), Program.Read("logic.json")); bad += LogicTest.Run(file); Say("logic mistakes: " + bad);
        Thread.Sleep(2500); Shot("01-window"); Un(() => Program.Main_!.Search("bright")); Thread.Sleep(500); Shot("02-search"); Un(() => { Program.Main_!.Search(""); Program.Main_!.WindowState = WindowState.Minimized; });
        Ok("knows the programs here", Apps.All().Count > 10, Apps.All().Count + ""); Ok("Claude Code is found", Claude.Where() != null);

        Say("--- programs and keys");
        Do("open notepad"); Heard("ends: Opened Notepad", "opens Notepad", 25); Ok("it is in front", Until(() => Win.App(Win.GetForegroundWindow()) == "notepad"), Win.App(Win.GetForegroundWindow())); Shot("03-notepad");
        Do("Type Good morning, Sam. It is 7:30 already"); Heard("ends: Typed", "types"); Ok("the words are there", Until(() => There().Contains("Good morning, Sam. It is 7:30 already")), There());
        Do("copy everything"); Heard("ends: Copy everything", "copies"); Ok("it is in the clipboard", Until(() => Clip().Contains("Good morning, Sam")), Clip());
        Do("delete the last word"); Heard("ends: Delete the last word", "deletes a word"); Do("undo"); Heard("ends: Undo", "undoes"); 
        Do("press enter and type second line"); Heard("ends: Typed", "two orders in one"); Ok("both are done", Until(() => There().Contains("second line")), There());
        Do("type నమస్కారం and press enter"); Heard("ends: Press Enter", "types Telugu"); Ok("in its own letters", Until(() => There().Contains("నమస్కారం")), There());
        Do("maximize the window"); Heard("ends: Maximize", "maximizes"); Thread.Sleep(600); Win.GetWindowRect(Win.Front(), out var r1); Do("snap it to the left"); Heard("ends: Left half", "snaps"); Thread.Sleep(900); Win.GetWindowRect(Win.Front(), out var r2); Ok("it is smaller now", r2.W < r1.W * .8, $"{r1.W} {r2.W}");
        Do("minimize notepad"); Heard("ends: Minimize an app", "minimizes by name"); Do("switch to notepad"); Heard("ends: Go to an open app", "brings it back"); Ok("in front again", Until(() => Win.App(Win.GetForegroundWindow()) == "notepad"));

        Say("--- the computer");
        foreach (var (q, re) in new[] { ("what time is it", @"ends: It's \d+:\d\d [AP]M"), ("what's the date", @"ends: It's \w+day, "), ("how much storage is left", @"ends: \d+ of \d+ gigabytes"), ("battery level", "ends: (?:The battery is at|This computer has no battery)"), ("what is 15 percent of 80", "ends: That's 12"), ("what is my IP address", "ends: Your address"), ("how do I take a screenshot", @"ends: Press Windows \+ PrtScn") }) { Do(q); Heard(re, q); }
        bool sound; try { _ = Device.Volume; sound = true; } catch (Device.No) { sound = false; }
        if (sound) { Do("volume to 40"); Heard("ends: Volume 40%", "sets the volume"); Ok("it is 40", Math.Abs(Device.Volume - 40) < 2); Do("turn the volume up by 20"); Heard("ends: Volume 60%", "by a number"); Do("mute"); Heard("ends: Muted", "mutes"); Ok("it is silent", Device.Muted); Do("unmute"); Heard("ends: Sound on", "sound again"); }
        else { Do("volume up"); Heard("trouble: I can't find a speaker", "says when there is no speaker"); }
        Do("increase the brightness"); Heard("ends: Brightness|trouble: This screen does not let", "brightness, or why not");
        Do("dark mode"); Heard("ends: Dark mode", "dark mode"); Shot("04-dark"); using (var k = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize")) Ok("Windows is dark", k?.GetValue("AppsUseLightTheme") is 0); Do("light mode"); Heard("ends: Light mode", "and light again");
        Do("empty the recycle bin"); Heard("asks: Empty the Recycle Bin", "asks before emptying the bin"); Thread.Sleep(500); Shot("05-asks"); hub.Heard("yes", "yes", false); Thread.Sleep(800); Ok("a spoken yes is not enough for deleting", !Regex.IsMatch(Since, "answer: ")); Press("Delete"); Heard("ends: The Recycle Bin is empty", "a click is");
        void Press(string name) => Un(() => { var b = Find<System.Windows.Controls.Button>(hub.Orb, x => System.Windows.Automation.AutomationProperties.GetName(x) == name); if (b == null) Say("no button " + name); else b.RaiseEvent(new RoutedEventArgs(System.Windows.Controls.Primitives.ButtonBase.ClickEvent)); });

        Say("--- Claude's steps");
        var fake = Path.Combine(AppContext.BaseDirectory, "FakeApp.exe"); File.Copy(Environment.ProcessPath!, fake, true); Process.Start(fake, "--fake chat"); Ok("the test chat is open", Until(() => Win.Windows().Any(w => w.Title == "Messages Test")));
        Do("text Sam that I'll be there by 7"); Heard("asks: Send this to Sam", "writes, and asks before sending", 60); Thread.Sleep(700); Shot("06-send"); Ok("with the real words", Since.Contains("I'll be there by 7 |")); Ok("nothing is sent yet", !Sent().Contains("7")); Press("Send"); Heard("done: Sent to Sam", "sends after the yes", 40); Ok("it arrived", Sent().Contains("I'll be there by 7"), Sent());
        Do("text Sam that I'll be there by 9"); Heard("asks: Send this to Sam", "asks again", 60); hub.Heard("no", "no", false); Heard("trouble: Okay, I did not send it", "a spoken no is enough"); Ok("nothing was sent", !Sent().Contains("by 9"));
        Do("show me how to send"); Heard("RESULT: Shown", "shows where to click", 40); Thread.Sleep(500); Shot("07-shows"); Heard("done: ", "and explains"); 
        Do("be slow"); Heard("RESULT: Waited", "works", 40); hub.Do("make it nine instead", false); Heard("done: Nine it is", "can be steered while it works", 40);
        Do("be slow again"); Heard("RESULT: Waited", "works", 40); hub.Do("stop", false); Heard("stopped", "stops at once"); 
        Do("sign in for me"); Heard("trouble: This needs your password", "never types a password", 40); Ok("the password box is seen as one", File.ReadAllText(Path.Combine(Out, "requests.jsonl")).Contains("password box"));
        Do("look at the picture"); Heard("done: I see the picture", "gets a picture when it asks", 40);
        Do("who was Isaac Newton"); Heard("done: Isaac Newton was", "answers without the screen", 40);
        Process.Start(fake, "--fake bank"); Ok("the test bank is open", Until(() => Win.Title(Win.GetForegroundWindow()).Contains("My Test Bank"))); Do("tell me what this window says"); Heard("trouble: .*My Test Bank.* is off limits", "reads nothing in a bank", 30); Ok("nothing of it went to Claude", !File.ReadAllText(Path.Combine(Out, "requests.jsonl")).Contains("1234.56"));
        foreach (var p in Process.GetProcessesByName("FakeApp")) if (p.MainWindowTitle.Contains("Bank")) p.Kill();
        Do("open powershell"); Heard("trouble: .*off limits", "will not open a terminal", 20);

        Say("--- the live view");
        foreach (var p in Process.GetProcessesByName("FakeApp")) p.Kill(); Thread.Sleep(500);
        string Asked() => File.ReadAllText(Path.Combine(Out, "requests.jsonl")); int Asks() => Asked().Split('\n').Length; void Hear(string s) { Clear(); hub.Heard(s, s, false); }
        void Start(string what, string title) { Process.Start(fake, "--fake " + what); Ok("the window is open: " + title, Until(() => Win.Title(Win.GetForegroundWindow()) == title), Win.Title(Win.GetForegroundWindow())); }
        void End(string title) { foreach (var p in Process.GetProcessesByName("FakeApp")) if (p.MainWindowTitle == title) p.Kill(); Thread.Sleep(400); }
        double Cost(int s) { var me = Process.GetCurrentProcess(); var a = me.TotalProcessorTime; Thread.Sleep(s * 1000); me.Refresh(); return (me.TotalProcessorTime - a).TotalMilliseconds / (s * 10.0); }
        Start("sam", "Sam Test"); var before = Cost(5); Do("go live"); Heard("live: on", "goes on"); Heard("live: live view sees fakeapp, \\d+ by \\d+", "sees the window in front"); Thread.Sleep(3000); Shot("10-live"); var after = Cost(6); Say($"processor: {before:0.0}% of one core before, {after:0.0}% with the live view, {hub.Live?.Count} pictures"); Ok("it costs little", after < 30, after + "");
        int n0 = Asks(); Hear("What does this mean?"); Heard("done: Sam asks when you come", "asks without the name, and Claude sees the window", 40); Ok("one question, one answer", Asks() == n0 + 1, $"{n0} {Asks()}"); Shot("11-answer");
        Thread.Sleep(9000); Hear("Did you eat already?"); Heard("-> Not for me", "side talk is not for Halo"); Hear("Yeah, I was telling him the same thing"); Heard("-> Not for me", "nor is a story"); Thread.Sleep(1500); Ok("and nothing is sent", Asks() == n0 + 1);
        Hear("What does this mean?"); Heard("done: Sam", "asks again", 40); Hear("I want to see my photos"); Heard("step 1 .*ignore", "Claude decides when it is not sure", 30); Thread.Sleep(800); Ok("quietly", !Regex.IsMatch(Since, "meant for Halo|ends: |says: "));
        Hear("Where do I send it?"); Heard("RESULT: Shown", "puts a ring around it", 40); Thread.Sleep(500); Shot("12-shows"); Heard("done: Press Send", "and says it");
        Start("flash", "Flash Test"); Thread.Sleep(8500); Hear("What was that?"); Heard("done: Something red came and went", "sees what is gone already", 40); End("Flash Test");
        Hear("Explain it and think hard"); Heard("said: Explain it", "a long thought"); Thread.Sleep(2500); var sw = Stopwatch.StartNew(); Hear("No, not that one."); Heard("done: You said No, not that one", "a correction breaks in", 15); Ok("at once", sw.ElapsedMilliseconds < 7000, sw.ElapsedMilliseconds + " ms"); 
        Hear("Explain it and think hard"); Heard("said: Explain it", "another"); Thread.Sleep(2500); hub.Do("stop", false); Heard("stopped", "stops at once"); Thread.Sleep(500); Hear("What does this mean?"); Heard("done: Sam asks", "and the conversation goes on after that", 40);
        Ok("it is one conversation", Regex.Matches(Asked(), "\"n\": (\\d+)").Select(m => int.Parse(m.Groups[1].Value)).Max() > 5);
        End("Sam Test"); Start("chat", "Messages Test"); Thread.Sleep(1500); Hear("What does this mean?"); Heard("done: I see no picture", "no picture beside a password box", 40); End("Messages Test");
        Start("bank", "My Test Bank - Accounts"); Thread.Sleep(1500); n0 = Asks(); Hear("What does this mean?"); Heard("off limits", "a bank is off limits here too", 20); Ok("nothing of it goes to Claude", Asks() == n0 && !Asked().Contains("1234.56")); End("My Test Bank - Accounts");
        Say("--- watches for something");
        Start("load", "Load Test"); Hear("Tell me when the download is done"); Heard("live: watches for Download", "watches", 40); Heard("live: look \\d+ .*not yet", "looks by itself", 30); Start("sam", "Sam Test"); Win.SetWindowPos(Win.GetForegroundWindow(), 0, 100, 70, 900, 700, 0x40); Thread.Sleep(700); Shot("13-watches"); n0 = Asks();
        Heard("live: look \\d+ .*seen: The download is done", "sees it while another window lies over it", 70); Heard("says: The download is done", "and says so by itself"); Shot("14-seen"); Thread.Sleep(7000); n0 = Asks(); Thread.Sleep(7000); Ok("then it asks nothing more", Asks() == n0); End("Load Test");
        var red = Path.Combine(Out, "red.html"); File.WriteAllText(red, "<title>Red Test</title><body style='background:#e00000'>"); var edge = @"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe";
        if (File.Exists(edge))
        {
            Process.Start(edge, "--no-first-run --new-window \"file:///" + red.Replace('\\', '/') + "\""); nint ed = 0; Ok("Edge is open", Until(() => (ed = Win.Windows().FirstOrDefault(w => w.Title.StartsWith("Red Test"))?.Handle ?? 0) != 0, 30)); Thread.Sleep(3000);
            double Red() { using var b = Eyes.Grab(ed, out _); if (b == null) return -1; int c = 0; for (int y = 0; y < 20; y++) for (int x = 0; x < 20; x++) { var q = b.GetPixel(b.Width * x / 20, b.Height * y / 20); if (q.R > 170 && q.G < 80 && q.B < 80) c++; } return c / 400.0; }
            var open_ = Red(); Ok("sees a page in Edge", open_ > .4, open_ + ""); Start("sam", "Sam Test"); Thread.Sleep(600); var under = Red(); Ok("also under another window", under > .4, under + ""); foreach (var p in Process.GetProcessesByName("msedge")) try { p.Kill(); } catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException) { }
        }
        Hear("Stop watching"); Heard("live: off, by voice", "ends by voice"); Thread.Sleep(13_500); n0 = Asks(); Hear("What does this mean?"); Heard("-> No “Halo”", "then the name is needed again"); Ok("nothing is sent", Asks() == n0);
        foreach (var p in Process.GetProcessesByName("FakeApp")) p.Kill(); Un(() => Program.Open(false)); Thread.Sleep(900); Un(() => { var b = Find<System.Windows.Controls.CheckBox>(Program.Main_!, x => System.Windows.Automation.AutomationProperties.GetName(x) == "Live view"); b!.IsChecked = true; }); Ok("the switch turns it on", Until(() => hub.Live != null)); Thread.Sleep(1200); Shot("15-switch"); Un(() => Program.Eye(hub)); Ok("and it goes off", Until(() => !hub.Sees)); Un(() => Program.Main_!.WindowState = WindowState.Minimized);

        Lessons(hub, ui, edge);

        Say("--- hearing");
        Un(() => hub.Listen(true, true)); Ok("the ear starts", Until(() => hub.Ears?.Ready == true, 60)); var voices = Path.Combine(AppContext.BaseDirectory, "voice");
        void Speak(string f) { Clear(); var b = File.ReadAllBytes(Path.Combine(voices, f + ".pcm")); var x = new float[b.Length / 2 + 24000]; for (int i = 0; i < b.Length / 2; i++) x[i] = BitConverter.ToInt16(b, i * 2) / 32768f; hub.Ears!.Pretend(x); }
        Do("switch to notepad"); Heard("ends: Go to an open app", "Notepad again"); Speak("time"); Heard(@"ends: It's \d+:", "Halo, what time is it", 20); Speak("bright"); Heard("Brightness|does not let programs", "Halo, increase the brightness", 20); Speak("select"); Heard("ends: Select all", "Halo, select all", 20); Speak("notepad"); Heard("ends: Opened Notepad", "Halo, open Notepad", 25);
        Thread.Sleep(13_000); Speak("noname"); Heard("-> No “Halo”", "without the name nothing happens", 20); Ok("really nothing", !Regex.IsMatch(Since, "does |step ")); Shot("08-heard");
        if (Environment.GetEnvironmentVariable("HALO_BIG") == "1")
        {
            Sharp.Fetch().Wait(600_000); Ok("the large model is loaded", Sharp.There, Sharp.State); Speak("dhurandhar"); Heard("sharp: \".*Dh?urandh?ar", "it hears Dhurandhar", 40); Heard("said: play Dh?urandh?ar", "and the order is right", 20); hub.Stop();
        }
        Un(() => hub.Listen(false)); Do("close notepad"); Heard("ends: Closing Notepad", "closes Notepad"); foreach (var p in Process.GetProcessesByName("FakeApp")) p.Kill();
        Ok("no crash", !Log.Text.Contains("crash:")); File.WriteAllText(Path.Combine(Out, "log.txt"), Log.Text); foreach (var p in Process.GetProcessesByName("notepad")) p.Kill();
        Say($"windows: {n - bad} of {n} right"); return bad;
    }
    /// <summary>A pretend order portal, as real pages in a real browser.</summary>
    sealed class Portal
    {
        public sealed class Po { public int No, Qty, Times; public string Status = "New", Got = "", Carrier = "", Label = ""; }
        public readonly List<Po> Pos = new(); public string Submit = "Submit shipment"; public bool In; public readonly List<string> Files = new(); readonly System.Net.HttpListener l = new(); public const string At = "http://127.0.0.1:8099/";
        public Portal()
        {
            for (int i = 0; i < 34; i++) Pos.Add(new Po { No = 4501 + i, Qty = 12 + i * 7, Status = i is 0 or 1 or 4 or 30 or 33 ? "New" : "Shipped" });
            l.Prefixes.Add(At); l.Start(); new Thread(() => { while (true) { System.Net.HttpListenerContext c; try { c = l.GetContext(); } catch (Exception) { return; } try { One(c); } catch (Exception e) { Say("portal: " + e.Message); } } }) { IsBackground = true }.Start();
        }
        void One(System.Net.HttpListenerContext c)
        {
            var body = new StreamReader(c.Request.InputStream).ReadToEnd(); var f = body.Split('&').Select(x => x.Split('=')).Where(x => x.Length == 2).ToDictionary(x => x[0], x => Uri.UnescapeDataString(x[1].Replace('+', ' '))); var p = c.Request.Url!.AbsolutePath; string h, t = "Vendor Portal";
            void To(string u) { c.Response.StatusCode = 303; c.Response.RedirectLocation = u; c.Response.Close(); }
            if (p == "/login" && f.ContainsKey("pw")) { In = f["pw"] == "hunter2zz"; To("/orders"); return; }
            if (!In) { h = "<h1>Sign in</h1><form method=post action=/login><p><label>User <input name=u></label><p><label>Password <input type=password name=pw></label><p><button>Sign in</button></form>"; }
            else if (p.StartsWith("/po/"))
            {
                var o = Pos.First(x => x.No == int.Parse(p[4..])); if (c.Request.HttpMethod == "POST") { o.Got = f.GetValueOrDefault("q", ""); o.Carrier = f.GetValueOrDefault("c", ""); o.Label = f.GetValueOrDefault("l", ""); o.Status = "Shipped"; o.Times++; To("/sent/" + o.No); return; }
                t = "PO " + o.No; h = $"<h1>Purchase order {o.No}</h1><table><tr><td>Quantity ordered<td>{o.Qty} units</table><form method=post><p>Quantity shipped <input name=q><p><label>Carrier <select name=c><option>Choose<option>FedEx<option>UPS Ground<option>Purolator</select></label><p><label><input type=checkbox name=l> Label printed</label><p><button>{Submit}</button></form><p><a href=/orders>All orders</a>";
            }
            else if (p == "/orders.csv") { c.Response.AddHeader("Content-Disposition", "attachment; filename=orders.csv"); c.Response.ContentType = "text/csv"; c.Response.OutputStream.Write(System.Text.Encoding.UTF8.GetBytes("PO,Units\r\n4801,7\r\n4802,8\r\n")); c.Response.Close(); return; }
            else if (p == "/files") { if (c.Request.HttpMethod == "POST") { Files.Add(body); To("/files"); return; } h = $"<h1>Invoices</h1><p>{Files.Count} received</p><p><a href=/orders.csv>Get the list</a><form method=post enctype=multipart/form-data><p><label>Invoice <input type=file name=f></label><p><button onclick=\"return confirm('Send this invoice?')\">Send invoice</button></form>"; }
            else if (p.StartsWith("/sent/")) h = $"<h1>Shipment sent for {p[6..]}</h1><a href=/orders>All orders</a>";
            else h = "<h1>Open purchase orders</h1><table border=1 cellpadding=9><tr><th>PO number<th>Units<th>Status</tr>" + string.Concat(Pos.Select(o => $"<tr><td><a href=/po/{o.No}>PO {o.No}</a><td>{o.Qty}<td>{o.Status}</tr>")) + "</table>";
            var b = System.Text.Encoding.UTF8.GetBytes($"<!doctype html><html lang=en><title>{t}</title><style>body{{font:16px Segoe UI;margin:24px}}table{{border-collapse:collapse}}button{{padding:8px 16px}}</style>{h}"); c.Response.ContentType = "text/html; charset=utf-8"; c.Response.OutputStream.Write(b); c.Response.Close();
        }
    }

    /// <summary>Halo watches an order being worked off once, and then does the others without Claude.</summary>
    static void Lessons(Hub hub, Dispatcher ui, string edge)
    {
        Say("--- learns by watching"); if (!File.Exists(edge)) { Ok("Edge is here", false); return; }
        void Un(Action a) => ui.Invoke(a); string Asked() => File.ReadAllText(Path.Combine(Out, "requests.jsonl")); int Asks() => Asked().Split('\n').Length; void Hear(string s) { Clear(); hub.Heard(s, s, false); }
        void Press(string name) => Un(() => { var b = Find<System.Windows.Controls.Button>(hub.Orb, x => System.Windows.Automation.AutomationProperties.GetName(x) == name); if (b == null) Say("no button " + name + " on the capsule"); else b.RaiseEvent(new RoutedEventArgs(System.Windows.Controls.Primitives.ButtonBase.ClickEvent)); });
        Thing? At(string kind, string name) => RealWorld.Things(Win.Front()).FirstOrDefault(t => t.Kind == kind && t.Name == name);
        bool Click(string kind, string name) { Thing? t = null; if (!Until(() => (t = At(kind, name)) != null, 15)) { Say($"no {kind} {name} in {Win.Title(Win.Front())}: " + string.Join(" / ", RealWorld.Things(Win.Front()).Take(60).Select(x => x.Kind + " " + x.Name))); return false; } Win.Click((int)t!.Centre, (int)t.Mid); Thread.Sleep(900); return true; }
        var csv = Sheets.Csv("PO,Item,Qty\r\n4501,\"Oats, 1 kg\",12\r\n4502,\"5\"\" pan\",3\r\n"); Ok("reads a csv file", csv.Count == 3 && csv[1][1] == "Oats, 1 kg" && csv[2][1] == "5\" pan"); 
        using (var m = new MemoryStream())
        {
            using (var z = new System.IO.Compression.ZipArchive(m, System.IO.Compression.ZipArchiveMode.Create, true)) foreach (var (n, x) in new[] { ("xl/sharedStrings.xml", "<sst xmlns='x'><si><t>PO</t></si><si><r><t>Oats </t></r><r><t>1 kg</t></r></si></sst>"), ("xl/worksheets/sheet1.xml", "<worksheet xmlns='x'><sheetData><row><c r='A1' t='s'><v>0</v></c><c r='C1' t='inlineStr'><is><t>Qty</t></is></c></row><row><c r='A2' t='s'><v>1</v></c><c r='C2'><v>12</v></c></row></sheetData></worksheet>") }) { using var w = new StreamWriter(z.CreateEntry(n).Open()); w.Write(x); }
            m.Position = 0; var x2 = Sheets.Excel(m); Ok("reads an Excel file", x2.Count == 2 && x2[0].SequenceEqual(new[] { "PO", "", "Qty" }) && x2[1].SequenceEqual(new[] { "Oats 1 kg", "", "12" }), string.Join(" / ", x2.Select(r => string.Join(",", r))));
        }
        Un(() => Program.Routines(null)); Thread.Sleep(700); Shot("20-routines-empty");
        var web = new Portal(); Process.Start(edge, "--no-first-run --new-window " + Portal.At + "orders"); Ok("the portal is open", Until(() => Win.Title(Win.GetForegroundWindow()).StartsWith("Vendor Portal"), 30), Win.Title(Win.GetForegroundWindow())); Thread.Sleep(2500); Win.ShowWindow(Win.GetForegroundWindow(), 3); Thread.Sleep(1200);
        // Shown by hand: sign in, and one order.
        Hear("Halo, let me teach you how to ship my orders"); Heard("lesson: begins", "begins to watch"); Thread.Sleep(3500); Shot("21-watching");
        Click("text box", "User"); Win.Type("akilesh"); Thread.Sleep(300); var pw = RealWorld.Things(Win.Front()).FirstOrDefault(t => t.Secret); Ok("knows the password box", pw != null); if (pw != null) { Win.Click((int)pw.Centre, (int)pw.Mid); Thread.Sleep(300); Win.Type("hunter2zz"); Thread.Sleep(400); } Click("button", "Sign in"); Thread.Sleep(2500);
        Click("link", "PO 4501"); Thread.Sleep(2500); hub.Heard("Halo, only the ones that are new", "Halo, only the ones that are new", false);
        var box = RealWorld.Things(Win.Front()).FirstOrDefault(t => t.Text && !t.Name.StartsWith("Address")); if (box != null) { Win.Click((int)box.Centre, (int)box.Mid); Thread.Sleep(300); Win.Type("12"); Thread.Sleep(400); } Click("drop-down", "Carrier"); Win.Type("UPS"); Thread.Sleep(300); Win.Press("enter"); Thread.Sleep(500); Click("check box", "Label printed"); Click("button", "Submit shipment"); Thread.Sleep(2500); Shot("22-steps"); Click("link", "All orders"); Thread.Sleep(3000);
        Ok("the shown order went through", web.Pos[0] is { Times: 1, Got: "12", Carrier: "UPS Ground", Label: "on" }, $"{web.Pos[0].Times} {web.Pos[0].Got} {web.Pos[0].Carrier}");
        Hear("Halo, that's it"); Heard("lesson: ends with \\d+ steps", "ends by voice", 20); Heard("question: Is the carrier always UPS Ground", "asks what only the user knows", 60); Thread.Sleep(500); Shot("23-question"); hub.Heard("yes, always", "yes, always", false); if (!Heard("routine: learned Ship orders", "Claude makes a routine of it", 90)) { try { File.Copy(Path.Combine(Log.Home, "lesson.txt"), Path.Combine(Out, "lesson.txt"), true); } catch (IOException) { } foreach (var p in Process.GetProcessesByName("msedge")) try { p.Kill(); } catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException) { } return; } Thread.Sleep(2500); Shot("24-learned");
        var trace = ""; try { trace = File.ReadAllText(Path.Combine(Log.Home, "lesson.txt")); File.WriteAllText(Path.Combine(Out, "lesson.txt"), trace); } catch (IOException) { } Ok("tried on copies before it was kept", Log.Text.Contains("lesson: dry run good")); Ok("the password is nowhere", trace.Length > 0 && !trace.Contains("hunter2") && !Asked().Contains("hunter2") && !Log.Text.Contains("hunter2zz\"")); Ok("and it says so", trace.Contains("types a password (not kept)"));
        Ok("a wrong answer was sent back", Regex.IsMatch(Log.Text, "lesson: .*is not known there"));
        // The rest: by itself.
        int n0 = Asks(); void Front() { var w = Win.Windows().FirstOrDefault(w => w.App == "msedge"); if (w != null) Win.Raise(w.Handle); } Front(); var clock = Stopwatch.StartNew();
        Hear("Halo, ship my orders"); Heard("routine: Ship orders begins", "runs by its name"); Heard("asks: Submit shipment", "asks before the first one is sent", 60); Thread.Sleep(600); Shot("25-asks"); Ok("nothing is sent before", web.Pos.Sum(p => p.Times) == 1); Press("Always here");
        Heard("routine: Ship orders ends", "does all of them", 240); Say($"{(clock.Elapsed.TotalSeconds):0} s for 4 orders"); Shot("26-done"); string State() => string.Join(", ", web.Pos.Where(p => p.Times > 0).Select(p => $"{p.No}:{p.Got}/{p.Qty} {p.Carrier} {p.Label} x{p.Times}"));
        Ok("each once, with its own number, also those further down", web.Pos.Where((_, i) => i is 0 or 1 or 4 or 30 or 33).All(p => p.Times == 1 && p.Got == p.Qty + "" && p.Carrier == "UPS Ground" && p.Label == "on"), State()); Ok("the others are left alone", web.Pos.Count(p => p.Times > 0) == 5, State()); Ok("nothing went to Claude", Asks() == n0, $"{n0} {Asks()}"); Ok("it asked only once", Regex.Matches(Since, "asks: ").Count == 1);
        // A trial touches nothing.
        var first = Routine.All.First(r => r.Name == "Ship orders"); var sent = web.Pos.Sum(p => p.Times); Clear(); Un(() => { Program.Routines(first); Program.Main_!.Try(first); }); Heard("ends: It would work", "a trial on copies", 60); Thread.Sleep(900); Shot("30-trial"); Ok("sends nothing", web.Pos.Sum(p => p.Times) == sent && !Regex.IsMatch(Since, "asks: ")); Un(() => Program.Main_!.WindowState = WindowState.Minimized);
        // The page has changed, and the sign-in has run out.
        web.Pos.Add(new Portal.Po { No = 4601, Qty = 5 }); web.Pos.Add(new Portal.Po { No = 4602, Qty = 6 }); web.Submit = "Transmit ASN"; web.In = false; n0 = Asks(); Front(); Hear("Halo, ship my orders"); Heard("asks: Please sign in", "waits for the user to sign in", 60); Thread.Sleep(600); Shot("27-sign-in"); Front(); pw = RealWorld.Things(Win.Front()).FirstOrDefault(t => t.Secret); if (pw != null) { Win.Click((int)pw.Centre, (int)pw.Mid); Win.Type("hunter2zz"); Win.Press("enter"); Thread.Sleep(2500); } Press("Go on");
        Heard("asks: Transmit ASN", "asks for a button it has not pressed before", 60); Thread.Sleep(600); Press("Always here"); Heard("routine: learned a new way", "finds the button that is called something else now", 150); Heard("routine: Ship orders ends", "and goes on", 200); Ok("both are done, once", web.Pos.TakeLast(2).All(p => p.Times == 1 && p.Got == p.Qty + ""), State()); Ok("Claude was asked one time", Asks() == n0 + 1, $"{n0} {Asks()}");
        // By the clock.
        web.Pos.Add(new Portal.Po { No = 4701, Qty = 9 }); n0 = Asks(); var r = Routine.All.First(r => r.Name == "Ship orders"); Hear("Halo, ship my orders every weekday at 9 am"); Heard("ends: Ship orders, every weekday at 9 am. Next time", "takes a time"); r.Due = DateTime.Now.AddMinutes(-1); Front(); Heard("routine: Ship orders is due", "starts by the clock", 40); Thread.Sleep(1500); Shot("28-due"); Heard("routine: Ship orders ends", "does it", 120); Ok("with what it learned, without Claude", web.Pos[^1].Times == 1 && Asks() == n0, State()); Ok("and the next time is set", r.Due > DateTime.Now, r.Due + "");
        web.Pos.Add(new Portal.Po { No = 4702, Qty = 9 }); Front(); Hear("Halo, ship my orders"); Heard("routine: 1 of 1", "starts again", 60); hub.Heard("Halo, stop", "Halo, stop", false); Heard("routine: stopped by the user", "stops when told"); Heard("routine: Ship orders ends", "at once", 6); Ok("and that one was not sent", web.Pos[^1].Times == 0);
        // The user wants it different: small orders are left for them.
        web.Pos.Add(new Portal.Po { No = 4703, Qty = 20 }); n0 = Asks(); Clear(); hub.Work("Changing it", stop => { Lesson.Change(r, "Leave orders under 10 units for me", hub, stop).Save(); return "Changed"; }); Heard("ends: Changed", "changes a routine as told", 60); Front(); Hear("Halo, ship my orders"); Heard("routine: Ship orders ends", "runs with its new rules", 120); Ok("ships the big one", web.Pos[^1].Times == 1, State()); Ok("and leaves the small one", web.Pos[^2].Times == 0 && r.Notes.Any(x => x.Contains("4702: Only 9 units")), string.Join(" / ", r.Notes)); Ok("the rules are in the list", Logic.Find("Small orders") != null);
        Un(() => Program.Routines(r)); Thread.Sleep(900); Shot("29-routines");
        Say("--- rules and Power Automate"); Un(() => Program.Main_!.Rules()); Thread.Sleep(800); Shot("31-rules"); Un(() => Program.Main_!.Rules("Orders to ship")); Thread.Sleep(900); Shot("32-rule-list"); Un(() => Program.Main_!.Down(1500)); Thread.Sleep(500); Shot("33-try-a-case");
        Clear(); var lg = (Logic?)null; hub.Work("Writing the rules", stop => { lg = Lesson.Written(null, "Hold orders over 500 dollars", hub, stop); return "Done"; }); Heard("ends: Done", "rules from plain words", 60); Ok("a wrong list was sent back", Log.Text.Contains("logic: The case total = 501 should give Hold, but gives Ship by rule 1")); Ok("the right one came", lg?.Decide(new Dictionary<string, string> { ["total"] = "$612.00" }, DateTime.Now).Action == "Hold");
        const string flow = "WebAutomation.LaunchEdge.LaunchEdge Url: $'''http://127.0.0.1:8099/orders''' WindowState: WebAutomation.BrowserWindowState.Normal BrowserInstance=> Browser\nLOOP LoopIndex FROM 1 TO 2 STEP 1\n    WebAutomation.Click.Click BrowserInstance: Browser Control: appmask['Web Page']['Anchor \\\'All orders\\\'']\nEND\nWAIT 1"; n0 = Asks(); Clear(); Un(() => Program.Main_!.From(flow, "Pasted flow")); Heard("ends: Your flow is here now, with 4 steps", "takes a Power Automate flow", 30); Ok("without Claude", Asks() == n0); Thread.Sleep(700); Shot("34-power-automate");
        Clear(); Un(() => Program.Main_!.From(flow + "\nWebAutomation.PopulateTextField.PopulatePasswordField BrowserInstance: Browser Control: appmask['P']['Input password'] Text: $'''hunter2'''\nScripting.RunPowershellScript.RunPowershellScript Script: $'''Get-Date''' ScriptOutput=> Out", "Weekly")); Heard("ends: Your flow is here now, with 2 steps", "Claude fills in what is not known", 60); Ok("and gets no password", !Asked().Contains("hunter2'''"));
        Say("--- shops"); Dictionary<string, string> K(params string[] v) => v.Chunk(2).ToDictionary(x => x[0], x => x[1]); Shop New(string n, string kind, params string[] k) { var x = new Shop { Name = n, Kind = kind }; x.Lock(K(k)); x.Save(); return x; } string Rows(List<Dictionary<string, string>> l, params string[] c) => string.Join(" / ", l.Select(r => string.Join(" ", c.Select(k => r.GetValueOrDefault(k, "-"))))); string Fails(Func<object> f) { try { return "no: " + f(); } catch (Player.Stuck e) { return e.Message; } }
        var am = New("Eat Test", "amazon", "id", "amzn1.id", "secret", "s3cret-amz", "refresh", "Atzr|good"); var ol = am.Ask("orders", K("days", "7"), default); var got = Rows(ol, "order", "status", "ship by", "left", "cancel requested", "paid", "fulfilled by"); Ok("Amazon's orders, over two pages and after a busy answer: " + got, ol.Count == 4 && got.Contains("114-0000001-1 Unshipped 2026-12-20 2 no yes You") && got.Contains("114-0000002-1 Pending 2030-01-10 2 no no You") && got.Contains("114-0000004-1 Unshipped 2030-01-10 2 yes yes You")); Ok("no address column without the role for it", !ol[0].ContainsKey("address"));
        got = Rows(am.Ask("inventory", new(), default), "sku", "available", "inbound", "reserved", "unsellable", "total"); Ok("Amazon's stock: " + got, got == "OAT-1 40 12 6 2 60"); got = Rows(am.Ask("report", K("report", "restock"), default), "Merchant SKU", "Product Name", "Recommended replenishment qty"); Ok("a report: " + got, got == "OAT-1 Oats 12\" bag 120 / RYE-2 Café rye 0"); got = Rows(am.Ask("order items", K("status", "Unshipped"), default), "order", "sku", "price"); Ok("order items: " + got, got.StartsWith("114-0000001-1 OAT-1 27.10"));
        var wm = New("Walmart Test", "walmart", "id", "wid", "secret", "s3cret-wm"); got = Rows(wm.Ask("orders", new(), default), "order", "status", "total", "quantity", "address", "zip"); Ok("Walmart's orders: " + got, got == "2001 Acknowledged 22 3 PO Box 7, Reno, NV 89501 89501 / 2002 Shipped 22 3 5 Elm Rd, Reno, NV 89501 89501"); var sh = New("Shop Test", "shopify", "shop", "https://my-shop.myshopify.com/admin", "id", "sid", "secret", "s3cret-shp"); got = Rows(sh.Ask("orders", new(), default), "order", "status", "total", "currency", "left", "paid", "risk", "country"); Ok("Shopify's orders: " + got, got == "#1001 Unfulfilled 80.0 CAD 4 yes medium-high CA / #1000 Fulfilled 80.0 CAD 4 yes medium-high CA");
        got = Fails(() => New("Bad", "amazon", "id", "amzn1.id", "secret", "s3cret-amz", "refresh", "wrong").Ask("orders", new(), default)); Ok("says when the keys are wrong: " + got, got.Contains("does not accept the keys of Bad")); Shop.Find("Bad")!.Delete(); Ok("the keys are locked, and nowhere to read", !File.ReadAllText(Path.Combine(Log.Home, "shops", "eat-test.json")).Contains("s3cret") && !Log.Text.Contains("s3cret") && !Asked().Contains("s3cret") && !Log.Text.Contains("Atza|1"));
        var ship = new Routine { Name = "Morning orders", Sum = "What to ship today, from all shops.", Says = new() { "what do I have to ship today" }, Steps = (System.Text.Json.Nodes.JsonArray)System.Text.Json.Nodes.JsonNode.Parse("""[{"do":"shop","of":"Eat Test","get":"orders","with":{"days":"14"},"as":"orders"},{"do":"rows","table":"orders","as":"o","steps":[{"do":"decide","logic":"Orders to ship","with":{"status":"{o.status}","ship by":"{o.ship by}","total":"{o.total}","cancel requested":"{o.cancel requested}","address":"{o.address}"},"as":"todo"},{"do":"add","to":"list","row":{"Order":"{o.order}","Do":"{todo}","Priority":"{todo.priority}","Why":"{todo.why}"}}]},{"do":"save","rows":"list","file":"To ship {today}.xlsx","as":"file"},{"do":"say","text":"{orders} orders looked at."}]""")! }; Ok("a routine with a shop is right", Routine.Check(ship.Steps).Count == 0, string.Join("; ", Routine.Check(ship.Steps))); ship.Save();
        n0 = Asks(); Hear("Halo, what do I have to ship today"); Heard("ends: 4 orders looked at. 1 needs you", "sorts the orders by the rules, without a page and without Claude", 40); Ok("nothing went to Claude", Asks() == n0); var xl = Directory.GetFiles(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Halo"), "To ship *.xlsx").FirstOrDefault(); if (xl != null) { File.Copy(xl, Path.Combine(Out, "to-ship.xlsx"), true); using var fs = File.OpenRead(xl); got = Rows(Sheets.Read(xl, fs), "Order", "Do", "Priority"); } Ok("as a sheet: " + got, got.Contains("114-0000001-1 Ship 1 Late") && got.Contains("114-0000002-1 Wait") && got.Contains("114-0000003-1 Leave") && got.Contains("114-0000004-1 Check"));
        Un(() => { Program.Open(false); Program.Main_!.Shops(); }); Thread.Sleep(900); Shot("35-shops"); Un(() => { var b = Find<System.Windows.Controls.Button>(Program.Main_!, x => System.Windows.Automation.AutomationProperties.GetName(x) == "Amazon"); b!.RaiseEvent(new RoutedEventArgs(System.Windows.Controls.Primitives.ButtonBase.ClickEvent)); Program.Main_!.Down(2000); }); Thread.Sleep(700); Shot("36-connect");
 Un(() => Program.Routines(null)); Ok("it is kept on this computer", Directory.GetFiles(Path.Combine(Log.Home, "routines"), "*.json").Any(f => File.ReadAllText(f).Contains("Transmit ASN"))); Un(() => { Program.Main_!.Tab(false); Program.Main_.WindowState = WindowState.Minimized; });
        Say("--- Halo's own browser"); foreach (var p in Process.GetProcessesByName("msedge")) try { p.Kill(); } catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException) { }
        r = Routine.All.First(x => x.Name == "Ship orders"); r.Own = true; r.Save(); web.In = false; web.Pos.Add(new Portal.Po { No = 4801, Qty = 25 }); web.Pos.Add(new Portal.Po { No = 4802, Qty = 26 }); hub.Do("open notepad", false); Thread.Sleep(3000); Clear(); hub.Heard("Halo, ship my orders", "Halo, ship my orders", false);
        if (!Heard("asks: Please sign in", "opens, and waits for the sign-in", 90)) return; Thread.Sleep(1200); Shot("40-browser-sign-in"); var hb = HaloBrowser.Get(hub); Ok("its own window is in front", Win.Title(Win.GetForegroundWindow()).Contains("Halo browser"), Win.Title(Win.GetForegroundWindow())); hb.Run("document.querySelector('[type=password]').value='hunter2zz';document.querySelector('form').submit();return 1;"); Thread.Sleep(2500); hub.Do("switch to notepad", false); Thread.Sleep(500); Press("Go on"); Thread.Sleep(600); var note = Win.Windows().FirstOrDefault(w => w.App == "notepad"); if (note != null) Win.Raise(note.Handle); Win.GetCursorPos(out var c1); Heard("routine: Ship orders ends", "works them off", 120); Win.GetCursorPos(out var c2);
        Ok("each once, with its own number", web.Pos.TakeLast(2).All(p => p.Times == 1 && p.Got == p.Qty + "" && p.Carrier == "UPS Ground" && p.Label == "on"), State()); Ok("while the user stays in Notepad, and the mouse is free", Win.App(Win.GetForegroundWindow()) == "notepad" && c1.X == c2.X && c1.Y == c2.Y, Win.App(Win.GetForegroundWindow())); Shot("41-beside");
        // Files: one comes down, one goes up.
        foreach (var f in Directory.Exists(HaloBrowser.Downloads) ? Directory.GetFiles(HaloBrowser.Downloads) : Array.Empty<string>()) File.Delete(f); var pdf = Path.Combine(Out, "invoice 4801.txt"); File.WriteAllText(pdf, "INVOICE-4801-TOTAL"); var fr = new Routine { Name = "Invoices", Own = true, Steps = (System.Text.Json.Nodes.JsonArray)System.Text.Json.Nodes.JsonNode.Parse("""[{"do":"web","url":"http://127.0.0.1:8099/files"},{"do":"click","at":{"kind":"link","name":"Get the list"}},{"do":"file","how":"wait","file":"orders*.csv","as":"list"},{"do":"rows","file":"{list}","as":"o","when":"{o.Units} is 7","steps":[{"do":"upload","at":{"kind":"file box"},"file":"PDFDIR/invoice {o.PO}.txt"},{"do":"click","at":{"kind":"button","name":"Send invoice"},"risk":"send"},{"do":"wait","at":{"name":"1 received"}}]},{"do":"say","text":"Invoices are sent."}]""".Replace("PDFDIR", Out.Replace('\\', '/')))! }; fr.Allow.Add("send:send invoice"); fr.Save();
        Clear(); hub.Play(fr, false); Heard("ends: Invoices are sent", "takes a file down, reads it, and hands one over", 90); Ok("the file arrived whole", web.Files.Count == 1 && web.Files[0].Contains("INVOICE-4801-TOTAL"), web.Files.Count + ""); Ok("the page's own question is not asked twice", !Since.Contains("Say yes to the page"));
        // Taught in there, with real clicks.
        web.Submit = "Submit shipment"; web.Pos.First(p => p.No == 4501).Status = "New"; web.In = true; hb.Web("http://127.0.0.1:8099/orders"); Thread.Sleep(2500); Un(() => hub.Teach("", true)); Heard("lesson: begins in Halo's browser", "watches in there"); Thread.Sleep(2500); Shot("42-teach-in-browser");
        void Tap(string kind, string name) { Thing? t = null; Until(() => (t = HaloBrowser.Things(hb.Run("return __halo.see();")).FirstOrDefault(x => x.Kind == kind && x.Name == name)) != null, 10); if (t == null) { Say($"no {kind} {name} in Halo's browser"); return; } hb.Tap((int)t.E!); Thread.Sleep(1300); }
        Tap("link", "PO 4501"); Thread.Sleep(1500); hub.Heard("Halo, only the ones that are new", "Halo, only the ones that are new", false); Tap("text box", "Quantity shipped"); Tap("text box", ""); hb.Keys_("12"); Thread.Sleep(300); hb.Run("var e=[].find.call(document.querySelectorAll('select'),function(){return true});e.selectedIndex=2;e.dispatchEvent(new Event('change',{bubbles:true}));return 1;"); Tap("check box", "Label printed"); Tap("button", "Submit shipment"); Thread.Sleep(1500); Tap("link", "All orders"); Thread.Sleep(1800);
        Clear(); hub.Heard("Halo, that's it", "Halo, that's it", false); if (Heard("question: Is the carrier always UPS Ground", "sees all of it", 60)) { Thread.Sleep(700); hub.Heard("yes, always", "yes, always", false); Heard("routine: learned Ship orders", "and learns it", 60); Ok("for its own browser", Routine.All.Any(x => x.Own && x.Runs == 0 && x.Name.StartsWith("Ship orders"))); } try { File.Copy(Path.Combine(Log.Home, "lesson.txt"), Path.Combine(Out, "lesson-browser.txt"), true); } catch (IOException) { } Un(HaloBrowser.Leave);
    }
    static string Sent() { try { return File.ReadAllText(Path.Combine(Path.GetTempPath(), "halo-sent.txt")); } catch (IOException) { return ""; } }
    static T? Find<T>(DependencyObject o, Func<T, bool> f) where T : DependencyObject { for (int i = 0; i < VisualTreeHelper.GetChildrenCount(o); i++) { var c = VisualTreeHelper.GetChild(o, i); if (c is T t && f(t)) return t; if (Find(c, f) is { } x) return x; } return null; }

    /// <summary>Small programs to practise on.</summary>
    public static int Fake(string what)
    {
        var f = new System.Windows.Forms.Form { Text = what switch { "bank" => "My Test Bank - Accounts", "sam" => "Sam Test", "flash" => "Flash Test", "load" => "Load Test", _ => "Messages Test" }, Width = 620, Height = 460, StartPosition = System.Windows.Forms.FormStartPosition.Manual, Left = 120, Top = 90, Font = new System.Drawing.Font("Segoe UI", 11) };
        if (what == "bank") f.Controls.Add(new System.Windows.Forms.Label { Text = "Your balance is 1234.56 dollars", AutoSize = true, Left = 30, Top = 40 });
        else if (what == "flash")
        {
            f.BackColor = System.Drawing.Color.White; var t = new System.Windows.Forms.Timer { Interval = 4000 }; t.Tick += (_, _) => { if (f.BackColor == System.Drawing.Color.White) { f.BackColor = System.Drawing.Color.FromArgb(224, 0, 0); t.Interval = 1600; } else { f.BackColor = System.Drawing.Color.White; t.Stop(); } }; t.Start();
        }
        else if (what == "load")
        {
            var l = new System.Windows.Forms.Label { Text = "Download 0%", AutoSize = true, Left = 30, Top = 40 }; var bar = new System.Windows.Forms.ProgressBar { Left = 30, Top = 90, Width = 500 }; f.Controls.Add(l); f.Controls.Add(bar); int done = 0;
            var t = new System.Windows.Forms.Timer { Interval = 1500 }; t.Tick += (_, _) => { done = Math.Min(100, done + 4); l.Text = $"Download {done}%"; bar.Value = done; if (done == 100) t.Stop(); }; t.Start();
        }
        else
        {
            File.Delete(Path.Combine(Path.GetTempPath(), "halo-sent.txt")); var to = new System.Windows.Forms.Label { Text = "Chat with Sam", AutoSize = true, Left = 30, Top = 20 }; var last = new System.Windows.Forms.Label { Text = "Sam: when do you come?", AutoSize = true, Left = 30, Top = 60 };
            var box = new System.Windows.Forms.TextBox { Left = 30, Top = 330, Width = 400, AccessibleName = "Message" }; var send = new System.Windows.Forms.Button { Text = "Send", Left = 450, Top = 326, Width = 110, Height = 34 }; var pin = new System.Windows.Forms.TextBox { Left = 30, Top = 270, Width = 180, UseSystemPasswordChar = true, AccessibleName = "Unlock code" };
            send.Click += (_, _) => { File.AppendAllText(Path.Combine(Path.GetTempPath(), "halo-sent.txt"), box.Text + "\n"); last.Text = "You: " + box.Text; box.Text = ""; }; f.Controls.AddRange(new System.Windows.Forms.Control[] { to, last, box, send }); if (what != "sam") f.Controls.Add(pin);
        }
        System.Windows.Forms.Application.Run(f); return 0;
    }
}
