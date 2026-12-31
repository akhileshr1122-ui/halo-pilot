using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using System.Windows.Automation;

namespace HaloPilot;

/// <summary>
/// Watches the user do a piece of work once: what they click, type and choose, and what the pages look like. Claude makes a routine of
/// that, one time; from then on Halo does it alone. Never kept: what is typed in password boxes, and anything in windows that are off limits.
/// </summary>
public sealed class Lesson : IDisposable
{
    delegate nint Hook(int code, nint w, nint l);
    [StructLayout(LayoutKind.Sequential)] struct MouseAt { public int X, Y; public uint Data, Flags, Time; public nint Extra; }
    [StructLayout(LayoutKind.Sequential)] struct KeyAt { public uint Vk, Scan, Flags, Time; public nint Extra; }
    [DllImport("user32.dll", SetLastError = true)] static extern nint SetWindowsHookEx(int id, Hook h, nint module, uint thread);
    [DllImport("user32.dll")] static extern bool UnhookWindowsHookEx(nint h);
    [DllImport("user32.dll")] static extern nint CallNextHookEx(nint h, int code, nint w, nint l);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern nint GetModuleHandle(string? n);
    [DllImport("user32.dll")] static extern short GetAsyncKeyState(int vk);
    sealed record Raw(char What, int X, int Y, int Vk, bool Ctrl, bool Alt, bool Shift, bool Win, Task<Hit>? On = null, Task<string>? Held = null, nint Front = 0);
    /// <summary>What lay under the mouse, and how many milliseconds after the click that was known.</summary>
    sealed record Hit(bool Mine, Thing? T, long Ms);

    readonly BlockingCollection<Raw> raw = new(); readonly StringBuilder trace = new(); /// <summary>The pages as they were, for the dry run.</summary>
    public Copies Copies { get; } = new(); (int Page, Thing On, string Row)? went; readonly object gate = new(); readonly Action<int> counts; readonly Hook mouse, keys; volatile bool off; System.Windows.Forms.ApplicationContext? loop; readonly Thread worker; readonly DateTime began = DateTime.Now;
    List<Thing> latest = new(); nint window; long seen, took, hot; HashSet<string> names = new(); string held = ""; string page = "", title = ""; int steps, pages; volatile Thing? typing; AutomationElement? combo; string comboWas = ""; bool never;
    public int Steps => steps;

    /// <summary>In Halo's own browser the page itself tells what happens.</summary>
    public Lesson(Action<int> counts, bool web) { this.counts = counts; mouse = OnMouse; keys = OnKey; worker = new Thread(() => { foreach (var a in told.GetConsumingEnumerable()) try { a(); } catch (Exception e) { Log.Write("lesson: " + e.GetType().Name + " " + e.Message); } }) { IsBackground = true, Name = "lesson" }; worker.Start(); Log.Write("lesson: begins in Halo's browser"); }
    readonly BlockingCollection<Action> told = new();
    public void Told(string what, int i, string text, string url, string title, List<Thing> page_) { if (!off && !told.IsAddingCompleted) told.Add(() => Web(what, i, text, url, title, page_)); }
    void Web(string what, int i, string text, string url, string title, List<Thing> now)
    {
        if (Rules.Never("", title) || Rules.Never("", url.Split('/').Skip(2).FirstOrDefault("").Replace('.', ' '))) return; latest = now; var t = i >= 0 && i < now.Count ? now[i] : null;
        bool Private(string v) => Rules.TooPrivate(v) && !Regex.IsMatch(v.Trim(), @"^\d{8,14}$");
        switch (what)
        {
            case "page": NewPage("halo", title, url); break;
            case "secret": Add("types a password (not kept)"); break;
            case "click": case "right": if (t == null) break; if (t.Secret) { Add("click a password box"); break; } if (what == "click" && Copies.Pages.Count > 0) went = (Copies.Pages.Count - 1, t, Player.Row(t, latest)); if (t.Text) break; Add((what == "right" ? "right-click " : "click ") + Tell(t) + (t.Kind is "check box" or "choice" ? t.Value == "on" ? " (was on)" : " (was off)" : "")); break;
            case "type": if (t != null) Add(t.Secret ? "types a password (not kept)" : Private(text) ? $"type in {Tell(t)} (what was typed is not known)" : $"type in {Tell(t)}; it now holds \"{Eyes.Clean(text, 400)}\""); break;
            case "choose": if (t != null) Add($"choose \"{Eyes.Clean(text, 120)}\" in {Tell(t)}"); break; case "file": if (t != null) Add($"choose the file \"{Eyes.Clean(text, 200)}\" in {Tell(t)}"); break;
            case "key": Add("press " + text); break; case "copy": if (!Private(text)) Add($"press ctrl+c; copied \"{Eyes.Clean(text, 300)}\""); break; case "download": Add($"a file is downloaded: \"{Eyes.Clean(text, 200)}\"", false); break;
        }
    }
    void NewPage(string app, string t, string url)
    {
        pages++; if (Copies.Pages.Count < 30) { Copies.Pages.Add(new Copies.Page { App = app, Title = Eyes.Clean(t, 200), Url = url, Things = latest.Take(1500).Select(x => x with { E = null }).ToList() }); if (went is { } g) Copies.Moves.Add(new Copies.Move { From = g.Page, On = g.On with { E = null }, Row = g.Row, To = Copies.Pages.Count - 1 }); went = null; }
        Add($"PAGE program {app}, window \"{Eyes.Clean(t, 140)}\"" + (url.Length > 0 ? ", address " + url : ""), false); if (pages <= 14) lock (gate) trace.Append("<screen>\n").Append(Lines(latest, pages <= 5 ? 6000 : 3000)).Append("\n</screen>\n");
    }

    public Lesson(Action<int> counts)
    {
        this.counts = counts; mouse = OnMouse; keys = OnKey;
        new Thread(() =>
        {
            nint a = SetWindowsHookEx(14, mouse, GetModuleHandle(null), 0), b = SetWindowsHookEx(13, keys, GetModuleHandle(null), 0); if (a == 0 || b == 0) Log.Write("lesson: no hooks, " + Marshal.GetLastWin32Error());
            loop = new(); if (!off) System.Windows.Forms.Application.Run(loop); UnhookWindowsHookEx(a); UnhookWindowsHookEx(b);
        }) { IsBackground = true, Name = "lesson hooks" }.Start();
        worker = new Thread(Work) { IsBackground = true, Name = "lesson" }; worker.Start(); Log.Write("lesson: begins");
    }
    public void Dispose() { off = true; loop?.ExitThread(); }

    // These two only note what happened. Anything slow here would make the mouse slow. What is clicked, and what stands in a box, is looked up at once, beside it: a moment later the page may be gone.
    static Task<string>? Now(Thing? t) => t == null || t.Secret ? null : Task.Run(() => Value(t));
    nint OnMouse(int c, nint w, nint l) { if (c >= 0 && !off && (int)w is 0x201 or 0x204 && c >= 0) { var m = Marshal.PtrToStructure<MouseAt>(l); var now = Environment.TickCount64; if (m.Extra != Win.Mine || Program.Testing) raw.Add(new((int)w == 0x201 ? 'c' : 'r', m.X, m.Y, 0, false, false, false, false, Task.Run(() => At(m.X, m.Y, now)), Now(typing), Win.GetForegroundWindow())); } return CallNextHookEx(0, c, w, l); }
    nint OnKey(int c, nint w, nint l) { if (c >= 0 && !off && (int)w is 0x100 or 0x104 && c >= 0) { var k = Marshal.PtrToStructure<KeyAt>(l); if (k.Extra != Win.Mine || Program.Testing) { bool D(int v) => GetAsyncKeyState(v) < 0; raw.Add(new('k', 0, 0, (int)k.Vk, D(0x11), D(0x12), D(0x10), D(0x5B) || D(0x5C), null, k.Vk is 0x0D or 0x09 ? Now(typing) : null)); } } return CallNextHookEx(0, c, w, l); }

    void Add(string s, bool step = true) { lock (gate) { if (trace.Length < 120_000) trace.Append((DateTime.Now - began).TotalSeconds.ToString("0", System.Globalization.CultureInfo.InvariantCulture)).Append("s ").Append(s).Append('\n'); } if (step) { steps++; counts(steps); } }
    /// <summary>What the user says meanwhile helps to understand it.</summary>
    public void Note(string said) { Add("THE USER SAYS: " + Eyes.Clean(said, 300), false); Log.Write("lesson: note"); }
    /// <summary>Everything, when the user is done.</summary>
    public string End() { Thread.Sleep(250); told.CompleteAdding(); raw.CompleteAdding(); worker.Join(9000); off = true; loop?.ExitThread(); Log.Write($"lesson: ends with {steps} steps and {pages} pages"); lock (gate) return trace.ToString(); }

    void Work()
    {
        try
        {
            while (true)
            {
                if (raw.TryTake(out var r, 250)) { try { One(r); } catch (Exception e) { Log.Write("lesson: " + e.GetType().Name + " " + e.Message); } continue; }
                if (raw.IsCompleted) break; try { if (typing is { Secret: false } b && Value(b) is { Length: > 0 } v) held = v; Look(false); } catch (Exception e) { Log.Write("lesson: " + e.GetType().Name + " " + e.Message); }
            }
            foreach (var a in new Action[] { () => Typed(), Chosen, () => Look(true) }) try { a(); } catch (Exception e) { Log.Write("lesson: " + e.GetType().Name + " " + e.Message); }
        }
        catch (Exception e) { Log.Write("crash: " + e); }
    }

    /// <summary>Keeps up with what is on the screen, so that it is known what was there at the moment of a click.</summary>
    void Look(bool now)
    {
        var h = Win.Front(); var t = Win.Title(h); if (h == 0) return; bool other = h != window || t != title;
        if (!now && !other && Environment.TickCount64 - seen < (Environment.TickCount64 < hot ? took * 2 : 1500 + took * 4)) return;
        if (Rules.Never(Win.App(h), t)) { if (!never) { never = true; Add("(a window that is off limits for Halo; nothing of it is kept)", false); } latest = new(); window = h; title = t; return; }
        never = false; var t0 = Environment.TickCount64; latest = RealWorld.Things(h); seen = Environment.TickCount64; took = seen - t0; Chosen(); var url = Url(latest); var p = Win.App(h) + "|" + t + "|" + url; 
        // A page can change without another title or address: signing in does that.
        var said_ = latest.Where(x => !x.Off && x.Name.Length > 0).Select(x => x.Name).ToHashSet(); bool same = said_.Count == 0 || names.Count == 0 || 2.0 * said_.Intersect(names).Count() / (said_.Count + names.Count) > .7; if (p == page && same) { window = h; title = t; return; }
        // Only when it has finished loading.
        Thread.Sleep(350); if (Win.Front() == h) latest = RealWorld.Things(h); names = latest.Where(x => !x.Off && x.Name.Length > 0).Select(x => x.Name).ToHashSet(); t = Win.Title(h); url = Url(latest); window = h; title = t; page = Win.App(h) + "|" + t + "|" + url;
        NewPage(Win.App(h), t, url);
    }
    static string Url(List<Thing> l) => l.FirstOrDefault(t => t.Text && Regex.IsMatch(t.Name, @"^(?:address and search bar|address|search or enter address|search with .* or enter address)$", RegexOptions.IgnoreCase))?.Value ?? "";

    /// <summary>The screen as lines, each with what stands beside each other.</summary>
    public static string Lines(List<Thing> l, int most)
    {
        var b = new StringBuilder(); var rest = l.Where(t => t.Kind != "picture" && (t.Name.Length > 0 || t.Text)).OrderBy(t => t.Mid).ToList(); var said = new HashSet<string>();
        for (int i = 0; i < rest.Count && b.Length < most;)
        {
            var first = rest[i]; var row = new List<Thing>(); while (i < rest.Count && Math.Abs(rest[i].Mid - first.Mid) < 7) row.Add(rest[i++]);
            var words = row.Where(t => t.Kind != "text").Select(t => t.Name).ToHashSet();
            var s = string.Join("  ", row.OrderBy(t => t.X).Where(t => t.Kind != "text" || !words.Contains(t.Name)).Select(One).Distinct().Take(24)); if (s.Length > 0 && said.Add(s)) b.Append(s).Append('\n');
        }
        return b.Length > most ? b.ToString(0, most) + "…" : b.ToString();
    }
    static string One(Thing t) => (t.Secret ? "password box" : t.Kind == "text" ? "" : t.Kind + " ") + "\"" + Eyes.Clean(t.Name, 90) + "\"" + (t.Value.Length > 0 ? "=\"" + Eyes.Clean(t.Value, 60) + "\"" : "") + (t.Enabled ? "" : " (greyed out)");

    /// <summary>A thing as a routine can find it again.</summary>
    string Tell(Thing t) => Tell(t, latest);
    internal static string Tell(Thing t, List<Thing> latest)
    {
        var x = latest.FirstOrDefault(o => o.Kind == t.Kind && o.Name == t.Name && Math.Abs(o.X - t.X) < 6 && Math.Abs(o.Y - t.Y) < 6) ?? t; int same = latest.Count(o => o.Kind == t.Kind && o.Name == t.Name);
        var s = $"{t.Kind} \"{t.Name}\"" + (t.Id.Length is > 0 and < 60 ? $" id={t.Id}" : ""); var near = t.Text || t.Kind == "drop-down" ? Player.Near(x, latest) : ""; if (near.Length > 0 && near != t.Name) s += $" near \"{near}\"";
        if (same > 1) s += $" ({same} have this name)"; var row = Player.Row(x, latest); return s + (row.Length > 0 ? $" row: {Eyes.Clean(row, 260)}" : "");
    }

    static readonly HashSet<string> Real = new() { "button", "link", "menu item", "tab", "check box", "choice", "drop-down", "list item", "tree item", "text box", "number box", "column" };
    /// <summary>Asks a window something that may take long, or go away meanwhile.</summary>
    static T? Soon<T>(int ms, Func<T?> f) { try { var t = Task.Run(f); return t.Wait(ms) ? t.Result : default; } catch (AggregateException e) { Log.Write("lesson: " + e.InnerException?.GetType().Name); return default; } }
    /// <summary>What was meant by a click: the button, not the words on it.</summary>
    static Hit At(int x, int y, long from)
    {
        bool mine = false; var t = Soon<Thing>(2500, () =>
        {
            var e = AutomationElement.FromPoint(new System.Windows.Point(x, y)); if (e == null) return null; if (e.Current.ProcessId == Environment.ProcessId) { mine = true; return null; } Thing? first = null;
            for (int i = 0; i < 6 && e != null; i++) { var q = RealWorld.Of(e, false); first ??= q; if (q != null && Real.Contains(q.Kind)) return q; if (e.Current.ControlType == ControlType.Window || e.Current.ControlType == ControlType.Document) break; e = TreeWalker.ControlViewWalker.GetParent(e); }
            return first;
        });
        return new Hit(mine, t, Environment.TickCount64 - from);
    }
    /// <summary>A click often takes the page away before anyone can ask what was clicked. Then the last look at the page tells.</summary>
    Thing? Clicked(Raw r)
    {
        var a = r.On!.Result; if (a.Mine) return null; if (a.T is { Secret: true } || a.Ms <= 50 && a.T != null && Real.Contains(a.T.Kind) || r.Front != window) return a.T;
        var was = latest.Where(t => !t.Off && Real.Contains(t.Kind) && r.X >= t.X && r.X <= t.X + t.W && r.Y >= t.Y && r.Y <= t.Y + t.H).OrderBy(t => t.W * t.H).FirstOrDefault();
        return was ?? a.T;
    }

    void One(Raw r)
    {
        if (r.What is 'c' or 'r')
        {
            var t = Clicked(r); hot = Environment.TickCount64 + 3000; Typed(r.Held); if (t == null) return; if (Rules.Never(Win.App(Win.Front()), Win.Title(Win.Front()))) return; Chosen(); if (t.Secret) { Add("click a password box"); return; }
            if (t.Kind == "drop-down") { combo = t.E as AutomationElement; comboWas = t.Value; } else if (t.Kind == "list item" && combo != null) { Thread.Sleep(200); Chosen(); return; }
            if (r.What == 'c' && Copies.Pages.Count > 0) { var on = latest.FirstOrDefault(o => o.Kind == t.Kind && o.Name == t.Name && Math.Abs(o.X - t.X) < 6 && Math.Abs(o.Y - t.Y) < 6) ?? t; went = (Copies.Pages.Count - 1, on, Player.Row(on, latest)); }
            Add((r.What == 'r' ? "right-click " : "click ") + Tell(t) + (t.Kind is "check box" or "choice" && latest.FirstOrDefault(o => o.Kind == t.Kind && o.Name == t.Name) is { } o1 ? o1.Value == "on" ? " (was on)" : " (was off)" : "")); return;
        }
        if (Rules.Never(Win.App(Win.Front()), Win.Title(Win.Front()))) return; var name = Name(r.Vk); if (name == null) return; bool writes = name.Length == 1 || name == "space" || name is "backspace" or "delete";
        if ((r.Ctrl || r.Alt || r.Win) && !(r.Ctrl && r.Alt))
        {
            var k = (r.Ctrl ? "ctrl+" : "") + (r.Alt ? "alt+" : "") + (r.Shift ? "shift+" : "") + (r.Win ? "win+" : "") + name;
            if (k is "ctrl+v" or "shift+insert") { Focus(); Add("paste (ctrl+v)"); return; } Typed(); Add("press " + k); if (k is "ctrl+c" or "ctrl+x") { Thread.Sleep(180); var c = Copied(); if (c.Length > 0) Add($"  copied \"{c}\"", false); } return;
        }
        if (writes) { Focus(); return; }
        if (name is "enter" or "tab" or "esc" || name[0] == 'f' && name.Length > 1) { Typed(r.Held); if (name != "tab") Add("press " + name); } else if (typing == null) Add("press " + name);
    }
    static string? Name(int vk) => vk switch { >= 0x30 and <= 0x39 or >= 0x41 and <= 0x5A => ((char)vk).ToString().ToLowerInvariant(), >= 0x60 and <= 0x6F or >= 0xBA and <= 0xE2 => "x", 0xE7 => "x", 0x20 => "space", 0x08 => "backspace", 0x2E => "delete", 0x0D => "enter", 0x09 => "tab", 0x1B => "esc", 0x21 => "pageup", 0x22 => "pagedown", 0x23 => "end", 0x24 => "home", 0x25 => "left", 0x26 => "up", 0x27 => "right", 0x28 => "down", >= 0x70 and <= 0x7B => "f" + (vk - 0x6F), _ => null };
    static string Copied() { string s = ""; var t = new Thread(() => { try { s = System.Windows.Clipboard.GetText(); } catch (COMException) { } }); t.SetApartmentState(ApartmentState.STA); t.Start(); t.Join(1500); return Rules.TooPrivate(s) && !Regex.IsMatch(s.Trim(), @"^\d{8,14}$") ? "" : Eyes.Clean(s, 300); }

    static string Value(Thing t) => Soon<string>(1500, () => { var e = (AutomationElement)t.E!; if (e.TryGetCurrentPattern(ValuePattern.Pattern, out var p)) return ((ValuePattern)p).Current.Value ?? ""; if (e.TryGetCurrentPattern(TextPattern.Pattern, out p)) return ((TextPattern)p).DocumentRange.GetText(600); return ""; }) ?? "";
    void Focus() => typing ??= Soon<Thing>(1500, () => AutomationElement.FocusedElement is { } e && e.Current.ProcessId != Environment.ProcessId ? RealWorld.Of(e, false) ?? new Thing { Kind = "page", Name = Eyes.Clean(e.Current.Name, 100), E = e, Secret = e.Current.IsPassword } : null);
    /// <summary>The user is done with a box: what does it hold now?</summary>
    void Typed(Task<string>? now = null)
    {
        var t = typing; typing = null; if (t == null || combo != null && t.Kind is "list item" or "drop-down" && t.Kind.Length > 0) return; if (t.Secret) { Add("types a password (not kept)"); return; }
        var v = now is { } n && n.Wait(1500) ? n.Result : Value(t); if (v.Length == 0) v = held; held = "";
        if (Regex.IsMatch(t.Name, "^address and search bar$", RegexOptions.IgnoreCase)) { Add($"type the address \"{Eyes.Clean(v, 300)}\""); return; }
        Add(v.Length > 0 && !(Rules.TooPrivate(v) && !Regex.IsMatch(v.Trim(), @"^\d{8,14}$")) ? $"type in {Tell(t)}; it now holds \"{Eyes.Clean(v, 400)}\"" : $"type in {Tell(t)} (what was typed is not known)");
    }
    void Chosen() { var c = combo; if (c == null) return; try { if (!c.TryGetCurrentPattern(ValuePattern.Pattern, out var p)) { combo = null; return; } var v = ((ValuePattern)p).Current.Value ?? ""; if (v == comboWas) return; comboWas = v; if (RealWorld.Of(c, false) is { } t) Add($"choose \"{Eyes.Clean(v, 120)}\" in {Tell(t)}"); } catch (Exception e) when (e is ElementNotAvailableException or InvalidOperationException) { combo = null; } }

    // ---- What Claude makes of it

    public static JsonObject? Json(string t) { int a = t.IndexOf('{'), b = t.LastIndexOf('}'); return a < 0 || b < a ? null : JsonNode.Parse(t[a..(b + 1)]) as JsonObject; }
    /// <summary>The rule lists there are, for Claude.</summary>
    static string Lists()
    {
        var own = Logic.All; var all = own.Concat(Logic.Ready(Logic.Source!).Where(r => !own.Any(o => o.Name.Equals(r.Name, StringComparison.OrdinalIgnoreCase))));
        return string.Join("\n", all.Select(l => $"- \"{l.Name}\": {l.About} Fields: {string.Join(", ", l.Fields.Select(f => f.Name))}. Actions: {string.Join(", ", l.Rules.Select(r => r.Then.GetValueOrDefault("action", "")).Where(a => a.Length > 0).Distinct())}."));
    }
    static string Head => $"It is {DateTime.Now:dddd yyyy-MM-dd HH:mm}.\nThe user's routines: {(Routine.All.Count == 0 ? "none" : string.Join(", ", Routine.All.Select(r => r.Name)))}\nThe rule lists there are:\n{Lists()}\nThe tables there are: {(Tables.All.Count == 0 ? "none" : string.Join(", ", Tables.All.Select(t => t.Name)))}\nConnected shops: {Shops()}\n";
    static string Shops() { var l = Shop.All; return l.Count == 0 ? "none" : string.Join("; ", l.Select(s => $"\"{s.Name}\" ({s.Kind}): {string.Join(", ", Shop.Gives[s.Kind])}")) + $". Headings of orders: {Shop.OrderHeads}. Of order items: {Shop.ItemHeads}. Of inventory: {Shop.StockHeads}. A status is one of Unshipped, Partially shipped, Shipped, Pending, Cancelled for Amazon, Created, Acknowledged, Shipped, Delivered, Cancelled for Walmart, Unfulfilled, Partially shipped, Fulfilled, Cancelled for Shopify. Amazon's reports: {string.Join(", ", Shop.Reports.Keys)}"; }
    /// <summary>The routine for what was shown. Asks the user what only they know.</summary>
    public static Routine Learn(string trace, Copies copies, string about, Hub hub, CancellationToken stop) => Make("LESSON\n" + Head + (about.Length > 0 ? "What the user calls it: " + about + "\n" : "") + "<trace>\n" + trace + "\n</trace>", copies, null, hub, stop);
    /// <summary>A flow that was copied in Power Automate. When everything in it is known, no Claude is needed.</summary>
    public static Routine Paste(string text, string name, Hub hub, CancellationToken stop)
    {
        var m = PowerAutomate.Read(text); if (m.Lines == 0 || m.Steps.Count == 0) throw new Claude.Problem("I find no steps in that. In Power Automate, open the flow, press Ctrl+A and Ctrl+C, then paste it here."); Log.Write($"power automate: {m.Lines} lines, {m.Open.Count} open: {string.Join(" | ", m.Open)}");
        var plain = new Routine { Name = name, Sum = "From Power Automate.", Says = new(), Steps = m.Steps }; bool whole = m.Open.Count == 0 && Routine.Check(m.Steps, Win.Knows).Count == 0; if (whole) return plain;
        if (Claude.Where() == null) { if (Routine.Check(m.Steps, Win.Knows).Count > 0) throw new Claude.Problem("Some of these steps I don't know, and Claude Code is not set up to help."); plain.Sum += " Steps marked TO DO are missing."; return plain; }
        // Passwords and the long list of selectors stay here.
        var flow = Regex.Split(text, @"(?m)^# ?\[ControlRepository\]")[0]; flow = string.Join("\n", flow.Split('\n').Select(l => Regex.IsMatch(l, "(?i)password|SecureText|@SENSITIVE") ? Regex.Replace(l, @"(?s)(Text\w*|Password): .*$", "$1: (left out)") : l)); if (flow.Length > 60_000) flow = flow[..60_000];
        return Make($"POWER AUTOMATE\n{Head}Name of the flow: {name}\nLines that Halo does not know:\n- {string.Join("\n- ", m.Open.DefaultIfEmpty("none"))}\nHalo's steps so far: {m.Steps.ToJsonString()}\n<flow>\n{flow}\n</flow>", null, null, hub, stop);
    }
    /// <summary>The user wants something different in a routine.</summary>
    public static Routine Change(Routine r, string wish, Hub hub, CancellationToken stop) => Make($"CHANGE\n{Head}THE USER WANTS: {wish}\nThe routine: {new JsonObject { ["name"] = r.Name, ["sum"] = r.Sum, ["says"] = new JsonArray(r.Says.Select(x => (JsonNode)x).ToArray()), ["steps"] = r.Steps.DeepClone() }.ToJsonString()}" + (Copies.Load(r.Name) is { Pages.Count: > 0 } c ? "\nThe pages it works on:\n" + string.Join("\n", c.Pages.Take(8).Select(p => $"<screen> {p.Title} {p.Url}\n{Lines(p.Things, 3000)}\n</screen>")) : ""), Copies.Load(r.Name), r, hub, stop);

    /// <summary>From what a bot did with Claude: the same work as plain steps, for all the next times. Throws when it needs Claude's judgement each time.</summary>
    public static Routine FromBot(string trace, Copies copies, string task, string answer, string who, string got, Hub hub, CancellationToken stop) => Make($"BOT\n{Head}THE TASK: {task}\n{(got.Length > 0 ? "The automation there was got stuck: " + got + "\n" : "")}What was told to the user at the end:\n<answer>\n{answer}\n</answer>\n<trace>\n{trace}\n</trace>", copies, null, hub, stop, who);

    static Routine Make(string first, Copies? copies, Routine? was, Hub hub, CancellationToken stop, string? bot = null)
    {
        using var c = Claude.New(bot != null && Bot.Find(bot) is { } own && own.Model.StartsWith('@') ? own.Model : Claude.Careful, "medium", "teach.txt"); if (bot != null) c.Who = bot; string say = first, before = ""; int asked = 0, dry = 0;
        for (int i = 0; i < 12; i++)
        {
            var text = c.Ask(JsonValue.Create(say)!, stop); JsonObject? a; try { a = Json(text); } catch (JsonException e) { a = null; Log.Write("lesson: " + e.Message); }
            if (a == null) { say = "That was not JSON. Answer with one JSON object only."; continue; }
            if (a["question"] is { } q && asked++ < 4) { var x = bot != null ? "" : hub.Question(Eyes.Clean(q.ToString(), 300), stop); say = x.Length > 0 ? "USER: " + x : "The user gave no answer. Take what is most sensible, or use an ask step."; continue; }
            if (a["stop"] is { } no) throw new Claude.Problem(Eyes.Clean(no.ToString(), 300));
            // Its own rule lists come first: the steps name them.
            var bad = new List<string>(); var lists = new List<Logic>(); foreach (var l in a["logic"] as JsonArray ?? new()) try { if (l.Deserialize<Logic>(Shelf.O) is { } g) { g = g.Copy(); var b = g.Check().Concat(g.Wrong(DateTime.Now)).ToList(); bad.AddRange(b.Select(x => $"Rule list \"{g.Name}\": {x}")); if (b.Count == 0) lists.Add(g); } } catch (JsonException e) { bad.Add("A rule list is wrong: " + e.Message); }
            using var _ = Logic.With(lists); bad.AddRange(Routine.Check(a["steps"], Win.Knows)); if (Routine.S(a, "name").Length == 0) bad.Add("\"name\" is missing.");
            if (bad.Count > 0) { Log.Write("lesson: " + string.Join("; ", bad)); say = "These things are wrong. Give the whole answer again, corrected:\n- " + string.Join("\n- ", bad.Take(20)); continue; }
            var name = Eyes.Clean(Routine.S(a, "name"), 60); var did = (a["did"] as JsonArray)?.Select(x => name + "/" + Eyes.Clean(x?.ToString(), 120)).ToHashSet() ?? new(); var steps = (JsonArray)a["steps"]!.DeepClone();
            var r = was ?? new Routine(); if (was == null) { r.Name = name; r.Done = did; }
            if (copies is { Pages.Count: > 0 } && dry < 2 && steps.ToJsonString() != before)
            {
                if (bot == null) hub.Show(Mode.Thinking, "Trying it on copies of the pages"); before = steps.ToJsonString(); var o = Paper.Try(new Routine { Name = name, Steps = steps }, copies, DateTime.Now); Log.Write($"lesson: dry run {(o.Good ? "good" : "stuck")}: {o.End}");
                if (!o.Good) { dry++; say = $"Tried on the copies of the pages, it got stuck: {o.End}{(o.Lost.Length > 0 ? $" The page after {o.Lost} was never shown." : "")}\nWhat it did:\n{string.Join("\n", o.Lines.TakeLast(25))}\nCorrect it, or give the same answer again when only a page is missing."; continue; }
            }
            foreach (var l in lists) l.Save(); r.Sum = Eyes.Clean(Routine.S(a, "sum"), 300); r.Says = (a["says"] as JsonArray)?.Select(x => Eyes.Clean(x?.ToString(), 80)).Where(x => x.Length > 3).Take(6).ToList() ?? r.Says; r.Steps = steps; return r;
        }
        throw new Claude.Problem(was != null ? "I could not make that change." : "I could not make sense of that. Please show it once more, a little slower.");
    }

    /// <summary>A rule list, new or changed, from what the user said. Every one of its cases has to come out right.</summary>
    public static Logic Written(Logic? now, string wish, Hub hub, CancellationToken stop)
    {
        using var c = Claude.New(Claude.Careful, "medium", "logic.txt"); string say = $"It is {DateTime.Now:dddd yyyy-MM-dd}.\nTHE USER SAYS: {wish}\nThe list now: {(now == null ? "none" : JsonSerializer.Serialize(now, Shelf.O))}"; int asked = 0;
        for (int i = 0; i < 8; i++)
        {
            JsonObject? a; try { a = Json(c.Ask(JsonValue.Create(say)!, stop)); } catch (JsonException) { a = null; } if (a == null) { say = "That was not JSON. Answer with one JSON object only."; continue; }
            if (a["question"] is { } q && asked++ < 3) { var x = hub.Question(Eyes.Clean(q.ToString(), 300), stop); say = x.Length > 0 ? "USER: " + x : "The user gave no answer. Leave that part as it is."; continue; }
            Logic l; try { l = a.Deserialize<Logic>(Shelf.O)!.Copy(); } catch (JsonException e) { say = "That is wrong: " + e.Message; continue; }
            var bad = l.Check().Concat(l.Wrong(DateTime.Now)).ToList(); if (bad.Count == 0) return l; Log.Write("logic: " + string.Join("; ", bad)); say = "These things are wrong. Give the whole list again, corrected:\n- " + string.Join("\n- ", bad.Take(20));
        }
        throw new Claude.Problem("I could not turn that into rules. Try it in other words.");
    }
}
