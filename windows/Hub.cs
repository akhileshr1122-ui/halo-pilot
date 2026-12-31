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
    volatile Action<string>? asked; volatile bool onlyClick, wide;
    public event Action? Changed; public event Action<string, string>? Heard_;
    public string Last { get; private set; } = ""; /// <summary>What a bot is being told right now, word by word.</summary>
    public event Action<Bot, string>? Hears;

    public Hub(Dispatcher ui)
    {
        On = this; this.ui = ui; orb = new OrbWindow(this);
        new Thread(() => { foreach (var a in work.GetConsumingEnumerable()) try { a(); } catch (Exception e) { Log.Write("crash: " + e); Finish(null, "That did not work.", true, false); } }) { IsBackground = true, Name = "work" }.Start();
        Task.Run(() => Apps.All());
        Claude.Warm(Claude.Fast);
        if (Store.D.Listen) Listen(true);
        clock = new Timer(_ => { try { Tick(); } catch (Exception e) { Log.Write("crash: " + e); } }, null, 20_000, 20_000);
    }
    public OrbWindow Orb => orb;
    static long Now => Environment.TickCount64;

    // ---- The live view

    volatile Live? live; volatile Watcher? watcher;
    public Live? Live => live; public bool Busy => runner != null || job != null; public bool Sees => live != null || watcher != null;
    public void GoLive()
    {
        if (live is { } l) { l.Touch(); return; }
        if (Claude.Where() == null) throw new Device.No("The live view needs Claude Code on this computer. Open Halo to set it up.");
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
    /// <summary>The ear can't hear. It goes on trying by itself; the switch stays as the user set it.</summary>
    public void Broken(string why, bool ends) { if (ends) ui.BeginInvoke(() => { var e = ear; ear = null; if (e != null) Task.Run(e.Dispose); Changed?.Invoke(); }); Finish(null, "I can't hear you. " + why + ".", true, false); }
    public void Level(float v) { if (asked != null || Now - called < 8000 || Now < session) orb.Voice(v); }
    /// <summary>Whether the large model should hear it once more. Not for talk and videos that have nothing to do with Halo: that only costs time.</summary>
    public bool Wants(string small, bool music, float seconds) => TalksTo != null || asked != null || Now < session + 3000 || Now - called < 12_000 || live != null || HaloPilot.Voice.Perhaps(small) || !music && seconds < 5;

    public void Partly(string text, bool music, float loud)
    {
        if (TalksTo is { } tb) { if (saying.Length > 0 && HaloPilot.Voice.Echo(text, saying)) return; if (saying.Length > 0) Quiet(); Hears?.Invoke(tb, text); return; }
        if (saying.Length > 0) { if (HaloPilot.Voice.Echo(text, saying)) return; if (HaloPilot.Voice.Wake(text, music) != null || HaloPilot.Voice.Stop(text)) Quiet(); }
        var w = HaloPilot.Voice.Wake(text, music);
        // Only the name turns other sound down. Voices in a video never do.
        if (w != null && Store.D.Dip) ducker.Down(7000);
        if (asked != null || runner != null && w == null) return;
        if (w == null && (music || Now > session && live == null || HaloPilot.Voice.Meant(text, Known) != HaloPilot.Voice.For.Me)) return;
        Show(Mode.Listening, w == "" ? "Listening" : w ?? text);
    }

    /// <summary>The bot that hears everything the user says now.</summary>
    public Bot? TalksTo { get; private set; }
    public void TalkTo(Bot? b) { if (b != null && ear == null && !Program.Testing) Listen(true); if (b == null) Quiet(); TalksTo = b; Log.Write("talks to " + (b?.Name ?? "nobody")); Changed?.Invoke(); }
    /// <summary>A bot is done or needs the user. Said once, and only when its conversation is not open already.</summary>
    public void Told(Bot b, string what, string text)
    {
        if (TalksTo == b) { if (Store.D.Speak) Aloud(text.Length > 420 ? text[..text.LastIndexOfAny(new[] { '.', '\n', ' ' }, 420)] : text, () => { }); return; }
        if (Program.Watching(b)) return; bool need = what == "needs you"; var first = Regex.Split(text.Trim(), @"\n|(?<=[.!?]) ")[0]; if (first.Length > 160) first = first[..160] + "…";
        if (Busy || asked != null || lesson != null) { Log.Write($"bot: told later: {b.Name} {what}"); Program.Mark(); return; } Finish(null, $"{b.Name} {what}{(first.Length > 0 ? ": " + first : "")}", what == "could not finish", need || Listening); Program.Mark();
    }
    bool Known(string x) => (App.IsBot || Program.Testing) && Bot.Wants(x).W != Bot.Wish.None || Skills.Understand(x).Count > 0 || Skills.Sum(x) != null || Routine.Wants(x).W != Routine.Wish.None || lesson != null && Routine.Over(x) != null;
    const string Aside = "Not for me, you were talking to someone";

    public void Heard(string text, string small, bool music)
    {
        // The microphone in a bot's conversation: all words go there, without the name.
        if (TalksTo is { } tb && asked == null) { if (!(saying.Length > 0 ? HaloPilot.Voice.Mostly(text, saying) : Now - wasSaying < 1500 && HaloPilot.Voice.Tail(text, wasSaid))) { Quiet(); var said = HaloPilot.Voice.Tidy(text); Log.Write($"ear: \"{text}\" -> {tb.Name}"); if (said.Length > 1) tb.Give(said); } return; }
        bool unsure = false;
        var own = saying.Length > 0 ? saying : Now - wasSaying < 1500 ? wasSaid : "";
        string Judge(string t, out string? order)
        {
            order = null; unsure = false;
            if (asked == null && HaloPilot.Voice.Echo(t, own) || asked != null && saying.Length > 0 && HaloPilot.Voice.Shares(t, saying)) return "Halo's own voice";
            var w = HaloPilot.Voice.Wake(t, music);
            if (w == null && asked == null) w = HaloPilot.Voice.Amid(t, Known);
            if (w == null && asked == null && !music) w = HaloPilot.Voice.Loose(t, Known);
            if (w is { Length: > 0 }) w = HaloPilot.Voice.Order(w, Known);
            // The live view: a correction counts without the name.
            if (w == null && live != null && runner != null && asked == null && !music && HaloPilot.Voice.Steers(t)) { order = HaloPilot.Voice.Tidy(t); return "Doing it"; }
            var to = w == null ? HaloPilot.Voice.Meant(t, Known) : HaloPilot.Voice.For.Me;
            if (to == HaloPilot.Voice.For.Others && (asked == null ? live != null || Now < session || Now - called < 9000 : HaloPilot.Voice.Answer(t) == null && !(wide && (t.Split(' ').Length < 5 || System.Text.RegularExpressions.Regex.IsMatch(t, "^(?:yes|no|yeah|nope|always|never|only|it's|use|the|all)\\b", System.Text.RegularExpressions.RegexOptions.IgnoreCase))))) return Aside;
            // Halfway into a song the name is easily lost: the order right after it was turned down counts too.
            if (asked != null) { order = w is { Length: > 0 } ? w : HaloPilot.Voice.Tidy(t); return "Answer"; }
            if (w != null) { order = w; return w.Length == 0 ? "Listening" : "Doing it"; }
            bool clear = to == HaloPilot.Voice.For.Me; t = HaloPilot.Voice.Order(t, Known);
            if (Now - called < 9000 && (clear || t.Contains(' '))) { order = HaloPilot.Voice.Tidy(t); return "Doing it"; }
            if (Busy && live == null || lesson != null) return "Busy: say “Halo” first";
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
        if (Busy) { Stop(); return; }
        if (ear == null) { Listen(true); }
        called = Now + 1500; Quiet(); Show(Mode.Listening, "Listening");
    }

    // ---- Routines: shown once, then done without Claude

    volatile Lesson? lesson; volatile CancellationTokenSource? job; readonly Timer clock; string about = ""; volatile bool locked, owned;
    public bool Teaching => lesson != null; public string Playing { get; private set; } = "";
    public void Locked(bool is_) => locked = is_;
    [System.Runtime.InteropServices.DllImport("kernel32.dll")] static extern uint SetThreadExecutionState(uint f);

    /// <summary>What was said to a bot, or about them. False when it was something else.</summary>
    bool Bots(string text, bool spoken)
    {
        if (!App.IsBot && !Program.Testing) return false;
        var (w, b, x) = Bot.Wants(text); switch (w)
        {
            case Bot.Wish.None: return false;
            case Bot.Wish.Give: b!.Give(x); Finish(null, $"{b.Name} is on it.", false, spoken); break;
            case Bot.Wish.Status: Finish(null, Bot.Status(), false, spoken); break;
            case Bot.Wish.New: ui.BeginInvoke(() => Program.Bots(null, true)); Finish(null, "Give it a name and a job", false, spoken); break;
            default: ui.BeginInvoke(() => Program.Bots(b)); Finish(null, "", false, false); break;
        }
        return true;
    }
    /// <summary>What was said about routines. False when it was something else.</summary>
    bool Routines(string text, bool spoken)
    {
        var (w, r, x) = Routine.Wants(text); if (w == Routine.Wish.None) return false;
        // The computer's own commands keep their meaning, unless a routine is called just that.
        if (w == Routine.Wish.Run && Skills.Understand(text).Count > 0 && !r!.Called(text)) return false;
        switch (w)
        {
            case Routine.Wish.Learn: Teach(x); break;
            case Routine.Wish.List: ui.BeginInvoke(() => Program.Routines(null)); Finish(null, Routine.All.Count == 0 ? "I know no routines yet. Say “Halo, learn this” and show me one." : "Here is what I have learned", false, spoken); break;
            case Routine.Wish.When: Plan(r!, x); Finish(null, $"{r!.Name}, {x}. Next time {r.Due:dddd h:mm tt}.", false, spoken); break;
            default: Play(r!, spoken); break;
        }
        return true;
    }
    public bool Plan(Routine r, string when) { when = when.Trim().TrimEnd('.'); if (when.Length == 0) { r.When = ""; r.Due = default; } else { if (Times.Next(when, DateTime.Now) is not { } d) return false; r.When = when; r.Due = d; } r.Save(); Changed?.Invoke(); return true; }

    /// <summary>Begins to watch the user do it.</summary>
    public void Teach(string what, bool own = false)
    {
        if (lesson != null) return; if (job != null || runner != null) { Finish(null, "Let me finish this first.", true, false); return; }
        if (Claude.Where() == null) { Finish(null, "To learn something new I need Claude Code once. Open Halo to set it up.", true, true); return; }
        about = what; EndLive("a lesson begins"); if (ear == null && !Program.Testing) ui.BeginInvoke(() => Listen(true));
        ui.Invoke(() => { Program.Main_?.Aside(); orb.Teach(() => EndLesson(true), () => EndLesson(false)); }); if (own)
        {
            var b = HaloBrowser.Get(this); b.Forward(); var w = lesson = new Lesson(n => ui.BeginInvoke(() => orb.Steps(n)), true); b.Got = f => w.Told("download", -1, Path.GetFileName(f), b.At, b.Name_, new());
            b.Teaching(o => w.Told(o["what"]?.ToString() ?? "", int.TryParse(o["i"]?.ToString(), out var i) ? i : -1, o["text"]?.ToString() ?? "", o["page"]?["url"]?.ToString() ?? "", o["page"]?["title"]?.ToString() ?? "", HaloBrowser.Things(o["page"])));
        }
        else { var f = Win.Front(); if (f != 0) Win.Raise(f); lesson = new Lesson(n => ui.BeginInvoke(() => orb.Steps(n))); } owned = own; Changed?.Invoke(); if (Store.D.Speak && Listening) Aloud("I'm watching. Do it once, from the beginning.", () => { });
    }
    void EndLesson(bool keep)
    {
        var l = lesson; if (l == null) return; lesson = null; bool own = owned; if (own) { var b = HaloBrowser.Get(this); b.Teaching(null); b.Got = null; } ui.BeginInvoke(orb.Asked);
        if (!keep) { l.Dispose(); Changed?.Invoke(); Finish(null, "Okay, I forgot it.", false, false); return; }
        var stop = new CancellationTokenSource(); job = stop; Changed?.Invoke();
        new Thread(() =>
        {
            string say; bool bad = true; Routine? r = null;
            try
            {
                Show(Mode.Thinking, "Working out the steps. This takes a minute or two"); var trace = l.End(); if (Program.Testing) File.WriteAllText(Path.Combine(Log.Home, "lesson.txt"), trace);
                if (l.Steps == 0) say = "I saw nothing to learn. Say “Halo, learn this” and then do it."; else { r = Lesson.Learn(trace, l.Copies, about, this, stop.Token); r.Own = own; r.Save(); l.Copies.Save(r.Name); Log.Write("routine: learned " + r.Name + ": " + r.Steps.ToJsonString()); say = $"I've learned it. Say “Halo, {(r.Says.FirstOrDefault() ?? "run " + r.Name)}” and I do it by myself."; bad = false; }
            }
            catch (OperationCanceledException) { say = "Stopped"; } catch (Claude.Problem e) { say = e.Message; } catch (Exception e) { Log.Write("crash: " + e); say = "That did not work."; }
            finally { l.Dispose(); job = null; Changed?.Invoke(); }
            Finish(null, say, bad, true); if (r != null) ui.BeginInvoke(() => Program.Routines(r));
        }) { IsBackground = true, Name = "lesson end" }.Start();
    }

    /// <summary>Does a routine, on its own.</summary>
    public void Play(Routine r, bool spoken)
    {
        if (job != null || runner != null || lesson != null) { Finish(null, "Let me finish this first.", true, false); return; }
        var stop = new CancellationTokenSource(); job = stop; Playing = r.Name; Changed?.Invoke(); Show(Mode.Working, r.Name);
        new Thread(() =>
        {
            string say; bool bad = true; var p = new Player(r, r.Own ? new BrowserWorld(this, r, stop.Token) : new RealWorld(this, r, stop.Token)); int fixes = r.Fixes; var began = DateTime.Now; Log.Write($"routine: {r.Name} begins"); SetThreadExecutionState(0x80000003); ui.Invoke(() => Program.Main_?.Aside());
            try { say = p.Run(); bad = false; r.Runs++; if (r.Fixes > fixes) say += " One step had changed. I found it, and now I know the new way."; }
            catch (Player.Stuck e) { say = $"{r.Name}: {e.Message}{(p.Did > 0 ? $" {p.Did} are done." : "")}{(p.Failed.Count > 0 ? $" {p.Failed.Count} did not work." : "")}"; Log.Write("routine: stuck for good: " + e.Message); }
            catch (OperationCanceledException) { say = p.Did > 0 ? $"Stopped. {p.Did} are done." : "Stopped"; bad = false; } catch (Exception e) { Log.Write("crash: " + e); say = "That did not work."; }
            finally { SetThreadExecutionState(0x80000000); job = null; Playing = ""; }
            r.Ran = DateTime.Now; r.Last = Eyes.Clean(say, 200); r.Notes = p.Look.Concat(p.Failed.Select(f => "Did not work: " + f)).Take(200).ToList(); r.Save(); Log.Write($"routine: {r.Name} ends after {(DateTime.Now - began).TotalSeconds:0} s, {p.Did} done"); Finish(null, say, bad, true); Changed?.Invoke();
        }) { IsBackground = true, Name = "routine" }.Start();
    }
    /// <summary>Something that Claude works out, with the user watching the ring: a pasted flow, a change, a rule.</summary>
    public void Work(string what, Func<CancellationToken, string> does)
    {
        if (job != null || runner != null || lesson != null) { Finish(null, "Let me finish this first.", true, false); return; } var stop = new CancellationTokenSource(); job = stop; Changed?.Invoke(); Show(Mode.Thinking, what);
        new Thread(() => { string say; bool bad = true; try { say = does(stop.Token); bad = false; } catch (OperationCanceledException) { say = "Stopped"; } catch (Claude.Problem e) { say = e.Message; } catch (Exception e) { Log.Write("crash: " + e); say = "That did not work."; } finally { job = null; } Finish(null, say, bad, false); Changed?.Invoke(); }) { IsBackground = true, Name = "work out" }.Start();
    }
    /// <summary>Whether a routine is due.</summary>
    void Tick()
    {
        if (App.IsBot || Program.Testing) Bot.Tick(DateTime.Now);
        if (job != null || runner != null || lesson != null || asked != null) return; var now = DateTime.Now; var r = Routine.All.FirstOrDefault(r => (!locked || r.Own) && r.When.Length > 0 && r.Due != default && r.Due <= now); if (r == null) return;
        var due = r.Due; r.Due = Times.Next(r.When, now, due) ?? default; if (r.Due == default) r.When = ""; r.Save(); Changed?.Invoke(); Log.Write($"routine: {r.Name} is due since {due:HH:mm}");
        if (now - due > TimeSpan.FromMinutes(15)) { if (Approve("", $"Do “{r.Name}” now?", $"It was due {due:dddd h:mm tt}, and the computer was off or busy.", CancellationToken.None) == true) Play(r, false); else Finish(null, "Okay, next time.", false, false); return; }
        var stop = new CancellationTokenSource(); job = stop; for (int i = 10; i > 0; i--) { Show(Mode.Working, $"{r.Name} starts in {i}. Click me to stop it"); if (stop.Token.WaitHandle.WaitOne(1000)) { job = null; Finish(null, "Okay, not now.", false, false); return; } } job = null; Play(r, false);
    }

    // ---- What to do

    /// <summary>What was said or typed.</summary>
    public void Do(string text, bool spoken, bool unsure = false)
    {
        Last = text; Log.Write((spoken ? "said: " : "typed: ") + text);
        Quiet();
        if (lesson is { } w) { if (Routine.Over(text) is { } keep) EndLesson(keep); else { w.Note(text); ui.BeginInvoke(() => orb.Note("Noted: " + text)); } return; }
        if (HaloPilot.Voice.Stop(text)) { Stop(); return; }
        if (job != null) { Show(Mode.Working, "Say “Halo, stop” first. I'm at your routine"); return; }
        // What the PC does by itself is done at once, beside the task.
        if (!Known(text) && runner is { } r && r.Say(text)) { if (!unsure) Show(Mode.Thinking, text); return; }
        work.Add(() =>
        {
            if (Bots(text, spoken) || Routines(text, spoken)) return;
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
        if (Claude.Where() == null) { Finish(null, "That needs Claude Code on this computer. Open Halo to set it up.", true, spoken); return; }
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

    public void Stop() { var r = runner; Quiet(); ducker.Up(); if (job is { } j) { Log.Write("routine: stopped by the user"); j.Cancel(); } else if (r != null) r.Stop(); else Finish(null, "", false, false); }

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
    public bool? Approve(string risk, string ask, string detail, CancellationToken stop) => Approve(risk, ask, detail, stop, out _, false);
    /// <summary>`routine`: with a button that allows it for good in this routine. A risk of "" is only a question, such as whether to go on.</summary>
    public bool? Approve(string risk, string ask, string detail, CancellationToken stop, out bool always, bool routine)
    {
        using var got = new ManualResetEventSlim(); bool? yes = null; bool good = false; onlyClick = risk.Length > 0 && risk != Rules.Send;
        void Answer(bool v) { yes = v; got.Set(); }
        Log.Write($"asks: {ask} | {detail.Replace("\n", " | ")}");
        asked = t => { var a = HaloPilot.Voice.Answer(t); if (a == true && onlyClick) { ui.BeginInvoke(() => orb.Note("Please click it, so that I am sure")); return; } if (a != null) Answer(a.Value); };
        ui.BeginInvoke(() => orb.Ask(risk, ask, detail, Answer, routine && risk is Rules.Send or Rules.Settings && routine ? () => { good = true; Answer(true); } : null));
        if (Listening && Store.D.Speak) Aloud(ask, () => { });
        try { got.Wait(risk.Length == 0 || routine ? 900_000 : 90_000, stop); } finally { asked = null; ui.BeginInvoke(orb.Asked); }
        Log.Write("answer: " + (yes?.ToString() ?? "none") + (good ? ", always here" : "")); always = good; return yes;
    }
    public string Question(string text, CancellationToken stop)
    {
        using var got = new ManualResetEventSlim(); var x = "";
        void Answer(string v) { x = v; got.Set(); }
        Log.Write("question: " + text); wide = true; asked = Answer; ui.BeginInvoke(() => orb.Question(text, Answer));
        if (Store.D.Speak) Aloud(text, () => { });
        try { got.Wait(180_000, stop); } finally { asked = null; wide = false; ui.BeginInvoke(orb.Asked); }
        return x;
    }
}
