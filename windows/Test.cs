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
        var file = Path.Combine(Out, "skills.txt"); File.WriteAllText(file, Program.Read("skills.txt")); bad += LogicTest.Run(file); Say("logic mistakes: " + bad);
        Thread.Sleep(2500); Shot("01-window"); Un(() => Program.Main_!.Search("bright")); Thread.Sleep(500); Shot("02-search"); Un(() => { Program.Main_!.Search(""); Program.Main_!.WindowState = WindowState.Minimized; });
        Ok("knows the programs here", Apps.All().Count > 10, Apps.All().Count + ""); Ok("Claude Code is found", Claude.Where() != null);

        Say("--- programs and keys");
        Do("open notepad"); Heard("ends: Opened notepad", "opens Notepad", 25); Ok("it is in front", Until(() => Win.App(Win.GetForegroundWindow()) == "notepad"), Win.App(Win.GetForegroundWindow())); Shot("03-notepad");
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

        Say("--- hearing");
        Un(() => hub.Listen(true, true)); Ok("the ear starts", Until(() => hub.Ears?.Ready == true, 60)); var voices = Path.Combine(AppContext.BaseDirectory, "voice");
        void Speak(string f) { Clear(); var b = File.ReadAllBytes(Path.Combine(voices, f + ".pcm")); var x = new float[b.Length / 2 + 24000]; for (int i = 0; i < b.Length / 2; i++) x[i] = BitConverter.ToInt16(b, i * 2) / 32768f; hub.Ears!.Pretend(x); }
        Do("switch to notepad"); Heard("ends: Go to an open app", "Notepad again"); Speak("time"); Heard(@"ends: It's \d+:", "Halo, what time is it", 20); Speak("bright"); Heard("Brightness|does not let programs", "Halo, increase the brightness", 20); Speak("select"); Heard("ends: Select all", "Halo, select all", 20); Speak("notepad"); Heard("ends: Opened notepad", "Halo, open Notepad", 25);
        Thread.Sleep(13_000); Speak("noname"); Heard("-> No “Halo”", "without the name nothing happens", 20); Ok("really nothing", !Regex.IsMatch(Since, "does |step ")); Shot("08-heard");
        if (Environment.GetEnvironmentVariable("HALO_BIG") == "1")
        {
            Sharp.Fetch().Wait(600_000); Ok("the large model is loaded", Sharp.There, Sharp.State); Speak("dhurandhar"); Heard("sharp: \".*Dh?urandh?ar", "it hears Dhurandhar", 40); Heard("said: play Dh?urandh?ar", "and the order is right", 20); hub.Stop();
        }
        Un(() => hub.Listen(false)); Do("close notepad"); Heard("ends: Closing notepad", "closes Notepad"); foreach (var p in Process.GetProcessesByName("FakeApp")) p.Kill();
        Ok("no crash", !Log.Text.Contains("crash:")); File.WriteAllText(Path.Combine(Out, "log.txt"), Log.Text); foreach (var p in Process.GetProcessesByName("notepad")) p.Kill();
        Say($"windows: {n - bad} of {n} right"); return bad;
    }
    static string Sent() { try { return File.ReadAllText(Path.Combine(Path.GetTempPath(), "halo-sent.txt")); } catch (IOException) { return ""; } }
    static T? Find<T>(DependencyObject o, Func<T, bool> f) where T : DependencyObject { for (int i = 0; i < VisualTreeHelper.GetChildrenCount(o); i++) { var c = VisualTreeHelper.GetChild(o, i); if (c is T t && f(t)) return t; if (Find(c, f) is { } x) return x; } return null; }

    /// <summary>Small programs to practise on.</summary>
    public static int Fake(string what)
    {
        var f = new System.Windows.Forms.Form { Text = what == "bank" ? "My Test Bank - Accounts" : "Messages Test", Width = 620, Height = 460, StartPosition = System.Windows.Forms.FormStartPosition.Manual, Left = 120, Top = 90, Font = new System.Drawing.Font("Segoe UI", 11) };
        if (what == "bank") f.Controls.Add(new System.Windows.Forms.Label { Text = "Your balance is 1234.56 dollars", AutoSize = true, Left = 30, Top = 40 });
        else
        {
            File.Delete(Path.Combine(Path.GetTempPath(), "halo-sent.txt")); var to = new System.Windows.Forms.Label { Text = "Chat with Sam", AutoSize = true, Left = 30, Top = 20 }; var last = new System.Windows.Forms.Label { Text = "Sam: when do you come?", AutoSize = true, Left = 30, Top = 60 };
            var box = new System.Windows.Forms.TextBox { Left = 30, Top = 330, Width = 400, AccessibleName = "Message" }; var send = new System.Windows.Forms.Button { Text = "Send", Left = 450, Top = 326, Width = 110, Height = 34 }; var pin = new System.Windows.Forms.TextBox { Left = 30, Top = 270, Width = 180, UseSystemPasswordChar = true, AccessibleName = "Unlock code" };
            send.Click += (_, _) => { File.AppendAllText(Path.Combine(Path.GetTempPath(), "halo-sent.txt"), box.Text + "\n"); last.Text = "You: " + box.Text; box.Text = ""; }; f.Controls.AddRange(new System.Windows.Forms.Control[] { to, last, box, send, pin });
        }
        System.Windows.Forms.Application.Run(f); return 0;
    }
}
