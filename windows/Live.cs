using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace HaloPilot;

/// <summary>
/// About three pictures a second of one window. They stay in the memory of this computer; only what Halo picks from them goes to Claude.
/// Nothing is taken of windows that are off limits, or while a password box is on the screen.
/// </summary>
public sealed class Reel : IDisposable
{
    const long Keep = 90_000; const int Small = 640;
    sealed record Moment(long At, Bitmap Picture, float Moved);
    readonly Func<nint> which; readonly LinkedList<Moment> moments = new(); readonly object gate = new(); volatile bool off;
    byte[]? kept; volatile byte[]? last; volatile bool good; int count;
    static long Now => Environment.TickCount64;

    public Reel(Func<nint> which, string name) { this.which = which; new Thread(() => Run(name)) { IsBackground = true, Name = name }.Start(); }
    /// <summary>What the window looks like now, as grey spots; null while it cannot or must not be seen.</summary>
    public byte[]? Print => good ? last : null;
    public int Count => count;
    public void Forget() { lock (gate) { foreach (var m in moments) m.Picture.Dispose(); moments.Clear(); kept = null; } }
    public void Dispose() { off = true; Forget(); }

    void Run(string name)
    {
        nint was = 0; string title = ""; long checkedAt = 0, movedAt = Now; bool secret = false; int dark = 0;
        while (!off)
        {
            var at = Now; bool fine = false;
            try
            {
                var h = which(); var t = h == 0 ? "" : Win.Title(h); var app = h == 0 ? "" : Win.App(h);
                if (h != 0 && !Win.IsIconic(h) && !Rules.Never(app, t))
                {
                    using var b = Eyes.Grab(h, out _);
                    if (b != null)
                    {
                        dark = 0; var p = Of(b); float moved = Strip.Apart(p, kept);
                        if (Strip.Apart(p, last, 4) > 0) movedAt = at;
                        // Looked for after the picture was taken: a box that came up meanwhile is found too.
                        if (h != was || t != title || moved >= .02f || at - checkedAt > 3000) { secret = Eyes.Secrets(h); checkedAt = at; was = h; title = t; }
                        if (secret) Forget();
                        else if (!Rules.Never(Win.App(h), Win.Title(h)))
                        {
                            fine = true; last = p; if (++count == 1) Log.Write($"live: {name} sees {app}, {b.Width} by {b.Height}, after {Now - at} ms");
                            if (moved >= .02f) lock (gate)
                            {
                                kept = p; double k = Math.Min(1, (double)Small / Math.Max(b.Width, b.Height));
                                if (!off) moments.AddLast(new Moment(at, Eyes.Smaller(b, k), moved));
                                while (moments.Count > 40 || moments.First is { } f && at - f.Value.At > Keep) { moments.First!.Value.Picture.Dispose(); moments.RemoveFirst(); }
                            }
                        }
                    }
                    else if (++dark == 5) Log.Write("live: " + app + " gives no picture");
                }
            }
            catch (Exception e) when (e is ExternalException or ArgumentException or InvalidOperationException or System.ComponentModel.Win32Exception) { Log.Write("live: " + e.Message); }
            good = fine;
            Thread.Sleep((int)Math.Max(60, (Now - movedAt > 4000 ? 900 : 330) - (Now - at)));
        }
    }

    static byte[] Of(Bitmap b)
    {
        using var s = new Bitmap(Strip.W * 2, Strip.H * 2, PixelFormat.Format32bppRgb);
        using (var g = Graphics.FromImage(s)) { g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBilinear; g.DrawImage(b, 0, 0, s.Width, s.Height); }
        var d = s.LockBits(new Rectangle(0, 0, s.Width, s.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb); var px = new byte[d.Stride * s.Height];
        try { Marshal.Copy(d.Scan0, px, 0, px.Length); } finally { s.UnlockBits(d); }
        return Strip.Print(px, s.Width, s.Height, d.Stride);
    }

    /// <summary>What moved since then, up to four moments in one picture, and the words for it. Null when nothing did.</summary>
    public (string Jpeg, string Words)? Film(long from)
    {
        lock (gate)
        {
            var l = moments.ToList(); var now = Now; var at = l.Select(m => m.At).ToArray();
            var k = Strip.Pick(at, l.Select(m => m.Moved).ToArray(), Math.Max(from, now - Keep), now - 250, 4);
            if (k.Count == 0) return null;
            var p = k.Select(i => l[i].Picture).ToList(); int across = k.Count == 1 ? 1 : 2, w = p.Max(x => x.Width), h = p.Max(x => x.Height), down = (k.Count + across - 1) / across;
            using var b = new Bitmap(across * (w + 10) - 10, down * (h + 10) - 10, PixelFormat.Format24bppRgb);
            using (var g = Graphics.FromImage(b)) { g.Clear(Color.Magenta); for (int i = 0; i < p.Count; i++) g.DrawImage(p[i], i % across * (w + 10), i / across * (h + 10), p[i].Width, p[i].Height); }
            return (Eyes.Jpeg(b), (k.Count == 1 ? "The first picture is a moment from the live view, " : $"The first picture shows {k.Count} moments from the live view, in reading order: ") + Strip.Ago(at, k, now) + ".");
        }
    }
}

/// <summary>The live view: Halo sees the window in front while the user talks, all in one conversation with Claude.</summary>
public sealed class Live : IDisposable
{
    readonly Hub hub; readonly Reel reel = new(Win.Front, "live view"); readonly System.Threading.Timer idle; readonly object gate = new(); Claude? talk; long used = Environment.TickCount64;
    /// <summary>Pictures that this conversation holds already. Too many of them make it slow, then a new one begins.</summary>
    public int Pictures; public bool Goes { get; private set; }
    public Live(Hub hub) { this.hub = hub; idle = new(_ => { if (Environment.TickCount64 - used > 15 * 60_000) hub.EndLive("nothing said for a while"); }, null, 60_000, 60_000); Task.Run(() => { try { Talk(); } catch (Claude.Problem e) { Log.Write("live: " + e.Message); } }); }
    public void Touch() => used = Environment.TickCount64;
    /// <summary>The conversation; `Goes` tells whether it is one that Claude was in before.</summary>
    public Claude Talk() { lock (gate) { if (off) throw new Claude.Problem("The live view has ended."); Goes = talk is { Alive: true, Used: true } && Pictures < 40; if (Goes || talk is { Alive: true, Used: false }) return talk; talk?.Dispose(); Pictures = 0; return talk = Claude.New(Claude.Careful, "low"); } }
    public bool Is(Claude? c) { lock (gate) return c != null && ReferenceEquals(c, talk); }
    public (string Jpeg, string Words)? Film(long from) => reel.Film(from);
    public void Forget() => reel.Forget();
    public int Count => reel.Count;
    bool off;
    public void Dispose() => Close(false);
    /// <summary>`works`: a task is still going on in the conversation. It ends that by itself.</summary>
    public void Close(bool works) { idle.Dispose(); reel.Dispose(); lock (gate) { off = true; if (!works) talk?.Dispose(); talk = null; } }
}

/// <summary>Keeps an eye on one window and tells when something happens there, also when the user works in another window meanwhile.</summary>
public sealed class Watcher : IDisposable
{
    const int Looks = 240; const long Most = 90 * 60_000;
    /// <summary>`Then`: a task to start at that moment, or empty. `Again`: every time, not only once.</summary>
    public sealed record Order(string What, string Then, int Every, bool Again, nint Window, string App);
    [DllImport("kernel32.dll")] static extern uint SetThreadExecutionState(uint s);
    readonly Hub hub; readonly Order o; readonly Reel reel; readonly CancellationTokenSource stop = new(); static long Now => Environment.TickCount64;
    public Watcher(Hub hub, Order o) { this.hub = hub; this.o = o; reel = new Reel(() => Win.IsWindow(o.Window) ? o.Window : 0, "watch"); Log.Write($"live: watches for {o.What} in {o.App}" + (o.Then.Length > 0 ? ", then " + o.Then : "")); new Thread(Run) { IsBackground = true, Name = "watcher" }.Start(); }
    public void Dispose() { stop.Cancel(); reel.Dispose(); }

    void Run()
    {
        // The computer stays awake for as long as there is something to watch.
        SetThreadExecutionState(0x80000003);
        Claude? c = null; long since = Now, lookedAt = 0; byte[]? looked = null; int looks = 0, failed = 0, gap = o.Every * 1000; string words = "";
        try
        {
            stop.Token.WaitHandle.WaitOne(1200);
            while (!stop.IsCancellationRequested)
            {
                if (!Win.IsWindow(o.Window)) { hub.Seen(this, "I stopped watching, because the window was closed.", "", false); return; }
                if (looks >= Looks || Now - since > Most) { hub.Seen(this, "I stopped watching. It has not happened yet.", "", false); return; }
                var p = reel.Print;
                // Nothing new to see costs nothing.
                if (p == null || hub.Busy || Strip.Apart(p, looked, 4) == 0) { stop.Token.WaitHandle.WaitOne(500); continue; }
                try
                {
                    var r = Eyes.Look(o.Window);
                    if (Rules.Never(r.App, r.Title) || r.Items.Any(i => i.Secret)) { stop.Token.WaitHandle.WaitOne(2000); continue; }
                    looked = p;
                    // The cursor blinks, a clock ticks: the words tell whether that matters.
                    var pic = Eyes.Picture(o.Window); if (pic == null) { stop.Token.WaitHandle.WaitOne(2000); continue; }
                    if (c == null || !c.Alive || looks % 12 == 0) { c?.Dispose(); c = Claude.New(Claude.Fast, "low"); }
                    var film = reel.Film(lookedAt); lookedAt = Now; looks++; words = r.Words.Length > 3000 ? r.Words[..3000] : r.Words;
                    var a = new JsonArray(); if (film is { } f) a.Add(Eyes.Image(f.Jpeg)); a.Add(Eyes.Image(pic.Jpeg));
                    a.Add(new JsonObject { ["type"] = "text", ["text"] = $"WATCHING FOR: {o.What}\nYou have been watching for {(Now - since) / 1000} seconds. It is {DateTime.Now:HH:mm:ss}. " + (film is { } g ? g.Words + " The second one shows the window now." : "The picture shows the window now.") + $"\n<screen>\nProgram: {Eyes.Clean(r.App, 40)}, window \"{Eyes.Clean(r.Title, 120)}\"\n{words}\n</screen>" });
                    var text = c.Ask(a, stop.Token); var x = JsonNode.Parse(text[text.IndexOf('{')..(text.LastIndexOf('}') + 1)])!.AsObject(); failed = 0;
                    bool seen = x["seen"]?.ToString() == "true"; var say = Eyes.Clean(x["say"]?.ToString(), 300); Log.Write($"live: look {looks} after {Now - lookedAt} ms: " + (seen ? "seen: " + say : "not yet"));
                    if (seen) { hub.Seen(this, say.Length > 0 ? say : "It happened.", o.Then, o.Again); if (!o.Again) return; }
                    gap = seen ? o.Every * 1000 : Math.Min(Math.Max(20_000, o.Every * 1000), (int)(gap * 1.2));
                }
                catch (Exception e) when (e is Claude.Problem or JsonException or ArgumentOutOfRangeException or InvalidOperationException or NullReferenceException or ExternalException)
                {
                    if (stop.IsCancellationRequested) return;
                    Log.Write("live: look failed: " + e.Message); c?.Dispose(); c = null; looked = null;
                    if (++failed >= 4) { hub.Seen(this, "I had to stop watching. " + (e is Claude.Problem ? e.Message : "Claude's answers could not be understood."), "", false); return; }
                }
                stop.Token.WaitHandle.WaitOne(gap);
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception e) { Log.Write("crash: " + e); }
        finally { c?.Dispose(); reel.Dispose(); SetThreadExecutionState(0x80000000); }
    }
}
