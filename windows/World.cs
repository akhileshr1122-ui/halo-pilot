using System.IO.Compression;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using System.Windows.Automation;
using System.Xml.Linq;

namespace HaloPilot;

/// <summary>The real computer, for routines: the front window with everything in it, also what is further down the page.</summary>
public sealed class RealWorld : IWorld
{
    readonly Hub hub; readonly CancellationToken stop; bool opened; readonly Routine r; string trail = "";
    public RealWorld(Hub hub, Routine r, CancellationToken stop) { this.hub = hub; this.r = r; this.stop = stop; }
    public DateTime Now => DateTime.Now; public string App() => Win.App(Win.Front());
    public string Place() => Eyes.Clean(Win.Title(Win.Front()), 80);
    static bool Browser(string app) => app is "msedge" or "chrome" or "firefox" or "brave" or "opera" or "vivaldi";

    static readonly Dictionary<ControlType, string> Kinds = new()
    {
        [ControlType.Button] = "button", [ControlType.SplitButton] = "button", [ControlType.Hyperlink] = "link", [ControlType.Edit] = "text box", [ControlType.CheckBox] = "check box", [ControlType.RadioButton] = "choice", [ControlType.ComboBox] = "drop-down", [ControlType.ListItem] = "list item", [ControlType.MenuItem] = "menu item",
        [ControlType.TabItem] = "tab", [ControlType.TreeItem] = "tree item", [ControlType.DataItem] = "cell", [ControlType.Text] = "text", [ControlType.Image] = "picture", [ControlType.HeaderItem] = "column", [ControlType.Spinner] = "number box", [ControlType.Document] = "page",
    };
    /// <summary>All things in a window. Nothing of windows that are off limits, and never what is in a password box.</summary>
    public static List<Thing> Things(nint h)
    {
        var l = new List<Thing>(); if (h == 0 || Rules.Never(Win.App(h), Win.Title(h))) return l;
        var t = Task.Run(() =>
        {
            var o = new List<Thing>(); var c = new CacheRequest { AutomationElementMode = AutomationElementMode.Full, TreeScope = TreeScope.Element };
            foreach (var p in new[] { AutomationElement.NameProperty, AutomationElement.ControlTypeProperty, AutomationElement.BoundingRectangleProperty, AutomationElement.IsPasswordProperty, AutomationElement.IsEnabledProperty, AutomationElement.IsOffscreenProperty, AutomationElement.AutomationIdProperty, AutomationElement.HelpTextProperty, ValuePattern.ValueProperty, TogglePattern.ToggleStateProperty, SelectionItemPattern.IsSelectedProperty }) c.Add(p);
            var root = AutomationElement.FromHandle(h); AutomationElementCollection all; using (c.Activate()) all = root.FindAll(TreeScope.Descendants, new PropertyCondition(AutomationElement.IsControlElementProperty, true));
            foreach (AutomationElement e in all) { if (o.Count >= 4000) break; if (Of(e, true) is { } x) o.Add(x); }
            return o;
        });
        try { if (t.Wait(12_000)) return t.Result; Log.Write("routine: the window takes too long"); } catch (AggregateException e) { Log.Write("routine: " + e.InnerException?.Message); }
        return l;
    }
    public static Thing? Of(AutomationElement e, bool cached)
    {
        var i = cached ? e.Cached : e.Current; if (!Kinds.TryGetValue(i.ControlType, out var k)) return null; var b = i.BoundingRectangle; if (b.IsEmpty || b.Width < 2 || b.Height < 2) return null;
        object? P(AutomationProperty p) { var v = cached ? e.GetCachedPropertyValue(p, true) : e.GetCurrentPropertyValue(p, true); return v == AutomationElement.NotSupported ? null : v; }
        bool text = k is "text box" or "number box"; var name = Eyes.Clean(i.Name.Length > 0 ? i.Name : i.HelpText, 200); bool secret = i.IsPassword || text && Rules.Secret(name);
        if (k == "page") return null; if (name.Length == 0 && k is "text" or "picture" or "cell" && name.Length == 0) return null;
        var v = secret ? "" : k == "check box" ? P(TogglePattern.ToggleStateProperty) is ToggleState.On ? "on" : "off" : k == "choice" ? P(SelectionItemPattern.IsSelectedProperty) is true ? "on" : "off" : text || k == "drop-down" ? Eyes.Clean(P(ValuePattern.ValueProperty) as string, 400) : "";
        return new Thing { Name = name, Kind = k, Id = i.AutomationId, Value = v, X = b.X, Y = b.Y, W = b.Width, H = b.Height, Off = i.IsOffscreen, Enabled = i.IsEnabled, Secret = secret, Text = text, E = e };
    }

    public List<Thing> See()
    {
        stop.ThrowIfCancellationRequested(); var h = Win.Front(); if (Rules.Never(Win.App(h), Win.Title(h))) throw new Player.Ends($"{Eyes.Clean(Win.Title(h), 60)} is off limits for Halo. I stopped, and read nothing there.");
        return Things(h);
    }
    public void Wait(int ms) { stop.ThrowIfCancellationRequested(); if (ms > 0 && stop.WaitHandle.WaitOne(ms)) stop.ThrowIfCancellationRequested(); }
    /// <summary>The user is at the mouse or the keys: they come first.</summary>
    void Mine() { for (int i = 0; i < 600 && Win.Busy(700); i++) { if (i == 6) hub.Show(Mode.Working, "Waiting for you"); Wait(100); } var h = Win.Front(); if (Win.GetForegroundWindow() != h) Win.Raise(h); }
    static string Print(List<Thing> l) => l.Count + "|" + string.Join("|", l.Where(t => !t.Off).Take(120).Select(t => t.Name));
    public void Settle()
    {
        Wait(300); string was = ""; for (int i = 0; i < 24; i++) { var now = Win.Title(Win.Front()) + Print(See()); if (now == was) return; was = now; Wait(260); }
    }
    static Eyes.Item Item(Thing t) { var e = (AutomationElement)t.E!; var b = e.Current.BoundingRectangle; return new Eyes.Item { E = e, Box = b, Kind = t.Kind, Label = t.Name, Text = t.Text }; }
    static void Into(Thing t) { try { if (((AutomationElement)t.E!).TryGetCurrentPattern(ScrollItemPattern.Pattern, out var p)) ((ScrollItemPattern)p).ScrollIntoView(); } catch (Exception e) when (e is InvalidOperationException or ElementNotAvailableException) { } }
    public void Press(Thing t, string how)
    {
        Mine(); trail = "clicked " + t.Name;
        try { if (t.Off) { Into(t); Wait(150); } var i = Item(t); if (!i.Box.IsEmpty) hub.Ring(i.Box, ""); if (!Eyes.Press(i, how)) throw new Player.Stuck($"Windows did not take the click on {t.Name}."); }
        catch (ElementNotAvailableException) { throw new Player.Stuck($"{t.Name} went away before I could click it."); }
    }
    public bool Write(Thing t, string text, bool add)
    {
        Mine(); trail = "typed in " + t.Name;
        try
        {
            Into(t); if (!Eyes.Write(Item(t), text, add)) return false; Wait(120);
            // A box that says what it holds has to hold it now.
            if (add || !((AutomationElement)t.E!).TryGetCurrentPattern(ValuePattern.Pattern, out var p)) return true; string V() => Regex.Replace(((ValuePattern)p).Current.Value ?? "", @"[\s,]+", ""); var want = Regex.Replace(text, @"[\s,]+", "");
            for (int i = 0; i < 6; i++) { if (V().Equals(want, StringComparison.OrdinalIgnoreCase) || want.Length > 0 && V().Contains(want, StringComparison.OrdinalIgnoreCase)) return true; Wait(150); }
            ((ValuePattern)p).SetValue(text); Wait(150); return V().Length > 0 || want.Length == 0;
        }
        catch (Exception e) when (e is ElementNotAvailableException or InvalidOperationException) { return false; }
    }
    public bool Choose(Thing t, string option)
    {
        Mine(); trail = "chose in " + t.Name; var e = (AutomationElement)t.E!; string V() { try { return e.TryGetCurrentPattern(ValuePattern.Pattern, out var p) ? ((ValuePattern)p).Current.Value ?? "" : ""; } catch (Exception x) when (x is InvalidOperationException or ElementNotAvailableException) { return ""; } }
        bool Is() => V().Trim().Equals(option.Trim(), StringComparison.OrdinalIgnoreCase); if (Is()) return true;
        try
        {
            Into(t); e.SetFocus(); Wait(80);
            // Closed lists of web pages and of Windows alike go to an entry by its first letters.
            Win.Type(option.Length > 24 ? option[..24] : option); Wait(250); if (Is()) { Win.Press("tab"); return true; }
            if (e.TryGetCurrentPattern(ExpandCollapsePattern.Pattern, out var x)) { ((ExpandCollapsePattern)x).Expand(); Wait(350); }
            var o = AutomationElement.FromHandle(Win.Front()).FindAll(TreeScope.Descendants, new AndCondition(new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.ListItem), new PropertyCondition(AutomationElement.NameProperty, option)));
            if (o.Count > 0) { if (o[0].TryGetCurrentPattern(SelectionItemPattern.Pattern, out var q)) ((SelectionItemPattern)q).Select(); else { var b = o[0].Current.BoundingRectangle; Win.Click((int)(b.X + b.Width / 2), (int)(b.Y + b.Height / 2)); } Wait(250); }
            if (e.TryGetCurrentPattern(ExpandCollapsePattern.Pattern, out x) && ((ExpandCollapsePattern)x).Current.ExpandCollapseState == ExpandCollapseState.Expanded) Win.Press("enter"); Wait(150);
            return V().Length == 0 ? o.Count > 0 : Is();
        }
        catch (Exception y) when (y is InvalidOperationException or ElementNotAvailableException) { return false; }
    }
    public void Keys(string k) { Mine(); if (Eyes.SecretFocus()) throw new Player.Stuck("The cursor stands in a password box."); trail = "pressed " + k; if (!Win.Press(k)) throw new Player.Stuck("Windows did not take the keys."); Wait(120); }
    public void Open(string app) { Mine(); var no = Apps.Open(app); if (no.Length > 0) throw new Player.Stuck(no); Wait(900); opened = false; }
    public void Web(string url)
    {
        Mine(); if (Regex.IsMatch(url, "^file:")) throw new Player.Stuck("That is no web address.");
        // The first page gets a tab of its own; after that it stays in there.
        if (opened && Browser(App())) { Win.Press("ctrl+l"); Wait(120); Win.Type(url); Win.Press("enter"); } else { var no = Apps.Web(url); if (no.Length > 0) throw new Player.Stuck(no); for (int i = 0; i < 40 && !Browser(App()); i++) Wait(200); opened = true; }
        trail = "opened " + url; Wait(900);
    }
    public bool? Approve(string risk, string ask, string detail, out bool always) => hub.Approve(risk, ask, detail, stop, out always, true);
    public string Ask(string text) => hub.Question(text, stop); public void Tell(string text) { } public void Show(string text) => hub.Show(Mode.Working, text);

    // ---- Sheets

    public List<Dictionary<string, string>> Rows(string file)
    {
        file = Environment.ExpandEnvironmentVariables(file.Replace("~", Environment.GetFolderPath(Environment.SpecialFolder.UserProfile)));
        // "C:\Downloads\orders*.csv": the newest one.
        if (file.Contains('*')) { var d = Path.GetDirectoryName(file) ?? ""; file = Directory.Exists(d) ? Directory.GetFiles(d, Path.GetFileName(file)).Where(f => !Path.GetFileName(f).StartsWith("~$")).OrderByDescending(File.GetLastWriteTimeUtc).FirstOrDefault() ?? file : file; }
        if (!File.Exists(file)) throw new Player.Stuck($"There is no file {file}.");
        try { using var s = new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite); return Table(file.EndsWith(".xlsx", StringComparison.OrdinalIgnoreCase) || file.EndsWith(".xlsm", StringComparison.OrdinalIgnoreCase) ? Excel(s) : Csv(new StreamReader(s).ReadToEnd())); }
        catch (Exception e) when (e is IOException or InvalidDataException or UnauthorizedAccessException or System.Xml.XmlException) { throw new Player.Stuck($"I can't read {Path.GetFileName(file)}: {e.Message}"); }
    }
    static List<Dictionary<string, string>> Table(List<List<string>> l) { l = l.Where(x => x.Any(c => c.Trim().Length > 0)).ToList(); if (l.Count < 2) return new(); var h = l[0].Select(c => c.Trim()).ToList(); return l.Skip(1).Select(x => { var d = new Dictionary<string, string>(); for (int i = 0; i < h.Count; i++) if (h[i].Length > 0) d.TryAdd(h[i], i < x.Count ? x[i].Trim() : ""); return d; }).ToList(); }
    public static List<List<string>> Csv(string t)
    {
        var l = new List<List<string>>(); var row = new List<string>(); var b = new StringBuilder(); bool q = false; var first = t.Split('\n')[0]; char sep = first.Count(c => c == ';') > first.Count(c => c == ',') ? ';' : first.Contains('\t') ? '\t' : ',';
        for (int i = 0; i < t.Length; i++) { var c = t[i]; if (q) { if (c == '"') { if (i + 1 < t.Length && t[i + 1] == '"') { b.Append('"'); i++; } else q = false; } else b.Append(c); } else if (c == '"') q = true; else if (c == sep) { row.Add(b.ToString()); b.Clear(); } else if (c == '\n') { row.Add(b.ToString()); b.Clear(); l.Add(row); row = new(); } else if (c != '\r' && c != '\uFEFF') b.Append(c); }
        if (b.Length > 0 || row.Count > 0) { row.Add(b.ToString()); l.Add(row); } return l;
    }
    public static List<List<string>> Excel(Stream s)
    {
        using var z = new ZipArchive(s, ZipArchiveMode.Read); XDocument? X(string n) { var e = z.GetEntry(n); if (e == null) return null; using var i = e.Open(); return XDocument.Load(i); }
        var shared = X("xl/sharedStrings.xml")?.Root?.Elements().Select(e => string.Concat(e.Descendants().Where(d => d.Name.LocalName == "t").Select(d => d.Value))).ToList() ?? new();
        var sheet = X("xl/worksheets/sheet1.xml") ?? X(z.Entries.First(e => e.FullName.StartsWith("xl/worksheets/")).FullName)!; var l = new List<List<string>>();
        foreach (var r in sheet.Descendants().Where(e => e.Name.LocalName == "row"))
        {
            var row = new List<string>();
            foreach (var c in r.Elements().Where(e => e.Name.LocalName == "c")) { int col = 0; foreach (var ch in ((string?)c.Attribute("r") ?? "").TakeWhile(char.IsLetter)) col = col * 26 + ch - 64; while (row.Count < col - 1) row.Add(""); var v = c.Elements().FirstOrDefault(e => e.Name.LocalName == "v")?.Value ?? string.Concat(c.Descendants().Where(e => e.Name.LocalName == "t").Select(e => e.Value)); row.Add((string?)c.Attribute("t") == "s" && int.TryParse(v, out var n) && n < shared.Count ? shared[n] : v); }
            l.Add(row);
        }
        return l;
    }

    public JsonArray? Repair(Routine r, JsonObject step, string why)
    {
        if (Claude.Where() == null) return null; hub.Show(Mode.Thinking, "Something changed. Looking for another way");
        try
        {
            using var c = Claude.New(Claude.Careful, "medium", "teach.txt"); var things = See(); if (things.Any(t => t.Secret && !t.Off)) return null; var pic = Eyes.Picture(Win.Front());
            var text = $"REPAIR\nRoutine: {r.Name}. {r.Sum}\nAll its steps: {r.Steps.ToJsonString()}\nThis step no longer works: {step.ToJsonString()}\nWhy: {why}\nLast thing done: {trail}\n<screen>\nProgram: {App()}, window \"{Place()}\"\n{Lesson.Lines(things, 9000)}\n</screen>";
            JsonNode q = pic == null ? JsonValue.Create(text)! : new JsonArray(Eyes.Image(pic.Jpeg), new JsonObject { ["type"] = "text", ["text"] = text });
            var a = Lesson.Json(c.Ask(q, stop)); if (a?["steps"] is JsonArray s && s.Count > 0) { Log.Write("routine: repair " + s.ToJsonString()); return (JsonArray)s.DeepClone(); } Log.Write("routine: no repair: " + a?["say"]); return null;
        }
        catch (Exception e) when (e is Claude.Problem or JsonException) { Log.Write("routine: no repair: " + e.Message); return null; }
    }
}
