using System.Diagnostics;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Threading;

namespace HaloPilot;

public enum Mode { Idle, Listening, Thinking, Working, Asking, Done }

/// <summary>Everything comes together here: what was heard or typed, what Windows can do by itself, and what goes to Claude.</summary>
public sealed class Hub : Ear.ITo
{
    public static Hub? On;
    public readonly Skills Skills = new(Program.Read("skills.txt"));
    readonly Dispatcher ui; readonly OrbWindow orb; public readonly Speech Voices = new(); readonly Ducker ducker = new();
    Ear? ear; Runner? runner; readonly System.Collections.Concurrent.BlockingCollection<Action> work = new();
    volatile string saying = ""; long session, called, fresh, wasSaying; string wasSaid = "";
    volatile Action<string>? asked; volatile bool onlyClick;
    public event Action? Changed; public event Action<string, string>? Heard_;
    public string Last { get; private set; } = "";

    public Hub(Dispatcher ui)
    {
        On = this; this.ui = ui; orb = new OrbWindow(this);
        new Thread(() => { foreach (var a in work.GetConsumingEnumerable()) try { a(); } catch (Exception e) { Log.Write("crash: " + e); Finish(null, "That did not work.", true, false); } }) { IsBackground = true, Name = "work" }.Start();
        Task.Run(() => Apps.All());
        Claude.Warm(Claude.Fast);
        if (Store.D.Listen) Listen(true);
    }
    public OrbWindow Orb => orb;
    static long Now => Environment.TickCount64;

    // ---- The live view

    volatile Live? live; volatile Watcher? watcher;
    public Live? Live => live; public bool Busy => runner != null; public bool Sees => live != null || watcher != null;
    public void GoLive()
    {
        if (live is { } l) { l.Touch(); return; }
        if (Claude.Where() == null) throw new Device.No("The live view needs Claude Code on this computer. Open Halo Pilot to set it up.");
        Log.Write("live: on"); live = new Live(this); Looks();
        if (ear == null && !Program.Testing) ui.BeginInvoke(() => Listen(true));
    }
    public void EndLive(string why)
    {
        if (!Sees) return;
        var l = live; live = null; var w = watcher; watcher = null; l?.Close(runner != null); w?.Dispose(); Log.Write("live: off, " + why); Looks();
    }
    public void Watch(Watcher.Order o) { var w = watcher; watcher = new Watcher(this, o); w?.Dispose(); Looks(); }
    /// <summary>What it watched for has happened, or it gives up.</summary>
    public void Seen(Watcher w, string say, string then, bool again)
    {
        if (watcher != w) return;
        if (!again) { watcher = null; Looks(); }
        Finish(null, say, false, true); if (then.Length > 0) Do(then, true);
    }
    void Looks() => ui.BeginInvoke(() => { orb.Eye(Sees); Changed?.Invoke(); });

    // ---- The ear

    public bool Listening => ear != null; public Ear? Ears => ear;
    public void Listen(bool on, bool deaf = false)
    {
        if (on == (ear != null)) return;
        if (on) { ear = new Ear(this) { Deaf = deaf }; ear.Start(); if (Store.D.Dip && !Sharp.There && !Program.Testing) _ = Sharp.Fetch(); } else { var e = ear!; ear = null; Task.Run(e.Dispose); ducker.Up(); }
        if (!deaf) { Store.D.Listen = on; Store.Save(); }
        Changed?.Invoke();
    }
    public void Broken(string why) { ui.BeginInvoke(() => { var e = ear; ear = null; if (e != null) Task.Run(e.Dispose); Store.D.Listen = false; Store.Save(); Changed?.Invoke(); }); Finish(null, why, true, false); }
    public void Level(float v) { if (asked != null || Now - called < 8000 || Now < session) orb.Voice(v); }
    public void Voice() { if (Store.D.Dip && Now > quietUntil) { if (!ducker.Is) { if (Now - dipsFrom > 60_000) { dipsFrom = Now; dips = 0; } if (++dips > 5) { quietUntil = Now + 45_000; dips = 0; return; } } ducker.Down(2200); } }
    long quietUntil, dipsFrom; int dips;

    public void Partly(string text, bool music, float loud)
    {
        if (saying.Length > 0) { if (HaloPilot.Voice.Echo(text, saying)) return; if (HaloPilot.Voice.Wake(text, music) != null || HaloPilot.Voice.Stop(text)) Quiet(); }
        var w = HaloPilot.Voice.Wake(text, music);
        if (w != null) { ducker.Down(7000); dips = 0; }
        if (asked != null || runner != null && w == null) return;
        if (w == null && (music || Now > session && live == null || HaloPilot.Voice.Meant(text, Known) != HaloPilot.Voice.For.Me)) return;
        Show(Mode.Listening, w == "" ? "Listening" : w ?? text);
    }

    bool Known(string x) => Skills.Understand(x).Count > 0 || Skills.Sum(x) != null;
    const string Aside = "Not for me, you were talking to someone";

    public void Heard(string text, string small, bool music)
    {
        bool unsure = false;
        var own = saying.Length > 0 ? saying : Now - wasSaying < 1500 ? wasSaid : "";
        string Judge(string t, out string? order)
        {
            order = null; unsure = false;
            if (asked == null && HaloPilot.Voice.Echo(t, own) || asked != null && saying.Length > 0 && HaloPilot.Voice.Shares(t, saying)) return "Halo's own voice";
            var w = HaloPilot.Voice.Wake(t, music);
            if (w == null && asked == null) w = HaloPilot.Voice.Amid(t, Known);
            if (w is { Length: > 0 }) w = HaloPilot.Voice.Order(w, Known);
            // The live view: a correction counts without the name.
            if (w == null && live != null && runner != null && asked == null && !music && HaloPilot.Voice.Steers(t)) { order = HaloPilot.Voice.Tidy(t); return "Doing it"; }
            var to = w == null ? HaloPilot.Voice.Meant(t, Known) : HaloPilot.Voice.For.Me;
            if (to == HaloPilot.Voice.For.Others && (asked == null ? live != null || Now < session || Now - called < 9000 : HaloPilot.Voice.Answer(t) == null)) return Aside;
            // Halfway into a song the name is easily lost: the order right after it was turned down counts too.
            if (asked != null) { order = w is { Length: > 0 } ? w : HaloPilot.Voice.Tidy(t); return "Answer"; }
            if (w != null) { order = w; return w.Length == 0 ? "Listening" : "Doing it"; }
            bool clear = to == HaloPilot.Voice.For.Me; t = HaloPilot.Voice.Order(t, Known);
            if (Now - called < 9000 && (clear || t.Contains(' '))) { order = HaloPilot.Voice.Tidy(t); return "Doing it"; }
            if (runner != null && live == null) return "Busy: say “Halo” first";
            if (live != null && Now < session && !clear && !music && t.Contains(' ')) { order = HaloPilot.Voice.Tidy(t); unsure = true; return "Doing it"; }
            if ((Now < session || live != null) && clear && !music) { order = HaloPilot.Voice.Tidy(t); return "Doing it"; }
            return "No “Halo”";
        }
        var how = Judge(text, out var o);
        if (o == null && how != "Halo's own voice" && how != Aside && small != text) { var h2 = Judge(small, out var o2); if (o2 != null) { how = h2; o = o2; } }
        Log.Write($"ear: \"{text}\"{(small != text ? $" (\"{small}\")" : "")} -> {how}"); Heard_?.Invoke(text, how);
        if (o == null) { if (runner == null && asked == null) ui.BeginInvoke(orb.Rest); return; }
        if (asked is { } a) { a(o); return; }
        if (o.Length == 0) { called = Now; Show(Mode.Listening, "Listening"); return; }
        called = 0; ducker.Up(); live?.Touch(); Do(o, true, unsure);
    }

    /// <summary>A click on the ring: the next words count without the name.</summary>
    public void Call()
    {
        if (runner != null) { Stop(); return; }
        if (ear == null) { Listen(true); }
        called = Now + 1500; Quiet(); Show(Mode.Listening, "Listening");
    }

    // ---- What to do

    /// <summary>What was said or typed.</summary>
    public void Do(string text, bool spoken, bool unsure = false)
    {
        Last = text; Log.Write((spoken ? "said: " : "typed: ") + text);
        Quiet();
        if (HaloPilot.Voice.Stop(text)) { Stop(); return; }
        // What the PC does by itself is done at once, beside the task.
        if (!Known(text) && runner is { } r && r.Say(text)) { if (!unsure) Show(Mode.Thinking, text); return; }
        work.Add(() =>
        {
            if (Skills.Teach(text) is { } how) { Finish(null, how, false, spoken); return; }
            if (Skills.Sum(text) is { } sum) { Finish(null, "That's " + sum + ".", false, spoken); return; }
            var l = Skills.Understand(text);
            if (l.Count == 0) { Think(text, spoken, unsure); return; }
            string say = ""; bool aloud = false;
            foreach (var (o, i) in l.Select((o, i) => (o, i)))
            {
                var w = Stopwatch.StartNew();
                try
                {
                    var s = One(o, spoken, out var tell);
                    if (s == null) { if (i == 0) Think(text, spoken); else Think(text + " (these are done already: " + string.Join(", ", l.Take(i).Select(x => x.Skill.Name)) + ")", spoken); return; }
                    if (s == "no") return;
                    say = s.Length > 0 ? s : o.Skill.Name; aloud |= tell; Log.Write($"does {o.Does}{(o.Text.Length > 0 ? ":" + o.Text : "")}: {say} after {w.ElapsedMilliseconds} ms");
                }
                catch (Device.No e) { Finish(null, e.Message, true, spoken); return; }
                catch (Exception e) when (e is System.Runtime.InteropServices.COMException or InvalidOperationException or System.ComponentModel.Win32Exception) { Log.Write("skill: " + e); Finish(null, "Windows did not let me do that.", true, spoken); return; }
                if (i + 1 < l.Count) Thread.Sleep(o.Skill.Does is "open" or "web" or "site" ? 900 : 250);
            }
            Finish(null, say, false, spoken && aloud);
        });
    }

    void Think(string text, bool spoken, bool unsure = false)
    {
        if (Claude.Where() == null) { Finish(null, "That needs Claude Code on this computer. Open Halo Pilot to set it up.", true, spoken); return; }
        if (runner is { } old && old.Say(text)) return;
        var r = new Runner(this, text, spoken, unsure); runner = r; Changed?.Invoke(); r.Start();
    }

    static readonly Dictionary<string, string> Sites = new() { ["youtube"] = "www.youtube.com", ["gmail"] = "mail.google.com", ["google"] = "www.google.com", ["google maps"] = "maps.google.com", ["maps"] = "maps.google.com", ["facebook"] = "www.facebook.com", ["instagram"] = "www.instagram.com", ["amazon"] = "www.amazon.ca", ["netflix"] = "www.netflix.com", ["linkedin"] = "www.linkedin.com", ["twitter"] = "x.com", ["reddit"] = "www.reddit.com", ["github"] = "github.com", ["wikipedia"] = "www.wikipedia.org", ["google drive"] = "drive.google.com", ["google docs"] = "docs.google.com", ["google calendar"] = "calendar.google.com", ["chatgpt"] = "chatgpt.com", ["claude"] = "claude.ai", ["whatsapp"] = "web.whatsapp.com", ["prime video"] = "www.primevideo.com", ["ebay"] = "www.ebay.ca" };
    /// <summary>Windows opens it with whatever belongs to it.</summary>
    public static void Shell(string what) { using var p = Process.Start(new ProcessStartInfo(what) { UseShellExecute = true }); }
    static string Url(string s) => Uri.EscapeDataString(s);

    bool Front() { var h = Win.Front(); return Win.GetForegroundWindow() == h || Win.Raise(h); }

    /// <summary>Does one thing. Gives back what to show ("" for its name), null when Claude should do it, "no" when the user said no.</summary>
    string? One(Order o, bool spoken, out bool tell)
    {
        tell = false; var does = o.Does; var at = does.IndexOf(' '); var kind = at < 0 ? does : does[..at]; var rest = at < 0 ? "" : does[(at + 1)..]; var t = o.Text;
        if (kind != "halo") Show(Mode.Working, o.Skill.Name);
        if (o.Skill.Asks)
        {
            var risk = kind == "keys" || rest == "emptybin" ? Rules.Delete : Rules.Settings;
            if (Approve(risk, o.Skill.Name + "?", kind == "keys" ? "What is marked in " + Eyes.Clean(Win.Title(Win.Front()), 60) : rest == "emptybin" ? "What is in it is gone for good" : "Save your work first", CancellationToken.None) != true) { Finish(null, "Okay, I left it.", false, false); return "no"; }
        }
        switch (kind)
        {
            case "keys": case "keysn": if (!rest.StartsWith("win")) Front(); return Win.Press(rest) ? "" : throw new Device.No("Windows did not take the keys.");
            case "do": tell = rest is "battery" or "time" or "date" or "storage" or "ip" or "abort"; { var s = Device.Do(rest); return s.Length == 0 ? "" : s; }
            case "media": return Win.Press(rest switch { "playpause" => "playpause", "next" => "next", "prev" => "prev", _ => "stop" }) ? "" : null;
            case "settings": Shell("ms-settings:" + (rest == "home" ? "" : rest)); return "";
            case "wheel": { var h = Win.Front(); Front(); if (Win.GetWindowRect(h, out var r)) { Win.GetCursorPos(out var p); if (p.X < r.L || p.X > r.R || p.Y < r.T || p.Y > r.B) Win.SetCursorPos(r.L + r.W / 2, r.T + r.H / 2); } Win.Wheel(int.Parse(rest)); return ""; }
            case "hwheel": Front(); Win.Wheel(int.Parse(rest), true); return "";
            case "mouse": Win.Click(int.MinValue, 0, rest); return "";
            case "move":
            {
                Win.GetCursorPos(out var p); int by = o.Number > 0 ? o.Number : t.Contains("little") || t.Contains(" bit") ? 40 : t.Contains(" lot") ? 400 : 150;
                Win.SetCursorPos(p.X + (t.Contains(" left") ? -by : t.Contains(" right") ? by : 0), p.Y + (t.Contains(" up") ? -by : t.Contains(" down") ? by : 0)); return "";
            }
            case "folder":
                Shell(rest switch { "downloads" => "shell:Downloads", "documents" => "shell:Personal", "pictures" => "shell:My Pictures", "desktop" => "shell:Desktop", "music" => "shell:My Music", "videos" => "shell:My Video", _ => "shell:RecycleBinFolder" }); return "";
            case "type": if (Eyes.SecretFocus()) throw new Device.No("That is a password box. Please type it yourself."); Front(); Win.Type(t); return "Typed";
            case "enter": Front(); Win.Press("enter"); return "";
            case "find": Front(); Win.Press("ctrl+f"); Thread.Sleep(250); Win.Type(t); Thread.Sleep(80); Win.Press("enter"); return "Looking for " + t;
            case "findfile": Shell("search-ms:query=" + Url(t) + "&crumb=location:" + Url(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile))); return "Looking for " + t;
            case "web": { var no = Apps.Web("https://www.google.com/search?q=" + Url(t)); return no.Length == 0 ? "Searching for " + t : throw new Device.No(no); }
            case "youtube": { var no = Apps.Web("https://www.youtube.com/results?search_query=" + Url(t)); return no.Length == 0 ? "Searching YouTube" : throw new Device.No(no); }
            case "site": { var no = Apps.Web(t); return no.Length == 0 ? "Opening " + t : throw new Device.No(no); }
            case "private": { var b = Win.App(Win.Front()); if (b is not ("chrome" or "msedge" or "firefox" or "brave")) { var no = Apps.Open("chrome"); if (no.Length > 0) throw new Device.No(no); Thread.Sleep(600); b = Win.App(Win.Front()); } Front(); Win.Press(b == "firefox" ? "ctrl+shift+p" : "ctrl+shift+n"); return ""; }
            case "open":
            {
                if (Apps.Find(t) == null && Apps.Window(t) == null) { if (Sites.TryGetValue(t, out var u)) { Apps.Web(u); return "Opening " + t; } return null; }
                var no = Apps.Open(t); return no.Length == 0 ? "Opened " + (Apps.Find(t)?.Name ?? t) : throw new Device.No(no);
            }
            case "switch": { var w = Apps.Window(t); if (w == null) { if (Apps.Find(t) == null) return null; var no = Apps.Open(t); return no.Length == 0 ? "Opened " + (Apps.Find(t)?.Name ?? t) : throw new Device.No(no); } if (Rules.Never(w.App, w.Title)) throw new Device.No("That window is off limits for Halo."); Win.Raise(w.Handle); return ""; }
            case "close": { var w = Apps.Window(t); if (w == null) return Apps.Find(t) != null ? throw new Device.No(t + " is not open.") : null; Win.PostMessage(w.Handle, 0x10, 0, 0); return "Closing " + (Apps.Find(t)?.Name ?? t); }
            case "minimize": { var w = Apps.Window(t); if (w == null) return null; Win.ShowWindow(w.Handle, 6); return ""; }
            case "ontop": { var h = Win.Front(); bool is_ = (Win.GetWindowLongPtr(h, -20) & 8) != 0; Win.SetWindowPos(h, is_ ? -2 : -1, 0, 0, 0, 0, 0x13); return is_ ? "No longer on top" : "Stays on top"; }
            case "click":
            {
                var s = Eyes.Look(); var name = Regex.Replace(t, @" (?:button|link|tab|icon|box|menu|option)$", "");
                if (Rules.Never(s.App, s.Title)) throw new Device.No("That window is off limits for Halo.");
                var i = Eyes.Find(s, t, false) ?? Eyes.Find(s, name, false) ?? Eyes.Find(s, name, true);
                if (i == null) return null;
                // Whoever names the button wants it pressed. Only what costs money or deletes is asked once more.
                var risk = Rules.Risk(i.Label, i.Button, i.OnOff, s.App);
                if (risk is Rules.Pay or Rules.Delete && Approve(risk, i.Label + "?", "In " + Eyes.Clean(s.Title, 60), CancellationToken.None) != true) { Finish(null, "Okay, I left it.", false, false); return "no"; }
                Ring(i.Box, ""); return Eyes.Press(i) ? "Clicked " + i.Label : throw new Device.No("Windows did not take the click.");
            }
            case "timer":
            {
                int sec = Skills.Seconds(t); if (sec < 1) return null;
                var n = DateTime.Now.AddSeconds(sec); tell = true;
                _ = Task.Delay(sec * 1000).ContinueWith(_ => { for (int i = 0; i < 3; i++) { System.Media.SystemSounds.Exclamation.Play(); Thread.Sleep(500); } Finish(null, "Your timer is done: " + t + ".", false, true); });
                return $"Timer for {t}, until {n:h:mm tt}.";
            }
            case "halo":
                switch (rest)
                {
                    case "stop": Stop(); return "no";
                    case "live": { bool was = live != null; GoLive(); tell = true; return was ? "I still see your screen" : "I see your screen. Just talk to me."; }
                    case "unlive": { bool was = Sees; EndLive("by voice"); tell = true; return was ? "I stopped looking" : "I'm not looking at your screen"; }
                    case "off": ui.BeginInvoke(() => Listen(false)); return "Hands-free is off. Click the ring to talk to me.";
                    case "learn": ui.BeginInvoke(() => Program.Open(true)); return "Here is all you can say";
                    default: ui.BeginInvoke(() => Program.Open(false)); return "";
                }
        }
        return null;
    }

    public void Stop() { var r = runner; Quiet(); ducker.Up(); if (r != null) r.Stop(); else Finish(null, "", false, false); }

    // ---- What the user sees and hears

    public void Show(Mode m, string text) => ui.BeginInvoke(() => orb.Show(m, text));
    public void Hide() => ui.Invoke(orb.Vanish);
    public void Ring(Rect box, string text) => ui.BeginInvoke(() => RingWindow.At(box, text));

    public void Finish(Runner? r, string text, bool trouble, bool aloud)
    {
        if (r != null && r.Left() is { Length: > 0 } left) work.Add(() => Do(left, aloud));
        if (r != null && r == runner) { runner = null; ui.BeginInvoke(() => Changed?.Invoke()); }
        session = Now + 12_000;
        ui.BeginInvoke(() => { if (text.Length == 0) orb.Rest(); else orb.End(text, trouble); });
        if (text.Length > 0) { Log.Write((trouble ? "trouble: " : "ends: ") + text); if (aloud && Store.D.Speak) Aloud(text, () => session = Now + 12_000); }
    }
    void Aloud(string text, Action then)
    {
        saying = text; if (ear is { } e) e.Speaking = true; Log.Write("says: " + text);
        if (Program.Testing) { Thread.Sleep(50); Said(); then(); return; }
        Voices.Say(text, () => { if (saying == text) { Said(); then(); } });
    }
    void Said() { wasSaid = saying; wasSaying = Now; saying = ""; if (ear is { } e) e.Speaking = false; }
    void Quiet() { if (saying.Length > 0) { Voices.Hush(); Said(); } }

    /// <summary>Waits for the user's yes: true, false, or null without an answer. Money, deleting and settings need a click; a message can also be allowed by voice.</summary>
    public bool? Approve(string risk, string ask, string detail, CancellationToken stop)
    {
        using var got = new ManualResetEventSlim(); bool? yes = null; onlyClick = risk != Rules.Send;
        void Answer(bool v) { yes = v; got.Set(); }
        Log.Write($"asks: {ask} | {detail.Replace("\n", " | ")}");
        asked = t => { var a = HaloPilot.Voice.Answer(t); if (a == true && onlyClick) { ui.BeginInvoke(() => orb.Note("Please click it, so that I am sure")); return; } if (a != null) Answer(a.Value); };
        ui.BeginInvoke(() => orb.Ask(risk, ask, detail, Answer));
        if (Listening && Store.D.Speak) Aloud(ask, () => { });
        try { got.Wait(90_000, stop); } finally { asked = null; ui.BeginInvoke(orb.Asked); }
        Log.Write("answer: " + (yes?.ToString() ?? "none")); return yes;
    }
    public string Question(string text, CancellationToken stop)
    {
        using var got = new ManualResetEventSlim(); var x = "";
        void Answer(string v) { x = v; got.Set(); }
        Log.Write("question: " + text); asked = Answer; ui.BeginInvoke(() => orb.Question(text, Answer));
        if (Store.D.Speak) Aloud(text, () => { });
        try { got.Wait(180_000, stop); } finally { asked = null; ui.BeginInvoke(orb.Asked); }
        return x;
    }
}
