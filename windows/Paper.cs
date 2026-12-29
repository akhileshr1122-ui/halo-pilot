using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>Copies of the pages the user went through while teaching, and which click led where. They stay on this computer.</summary>
public sealed class Copies
{
    public sealed class Page { public string App { get; set; } = ""; public string Title { get; set; } = ""; public string Url { get; set; } = ""; public List<Thing> Things { get; set; } = new(); }
    public sealed class Move { public int From { get; set; } public Thing On { get; set; } = new(); public string Row { get; set; } = ""; public int To { get; set; } }
    public List<Page> Pages { get; set; } = new(); public List<Move> Moves { get; set; } = new();
    static readonly JsonSerializerOptions O = new() { IncludeFields = true, DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingDefault, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping };
    static string At(string name) => Path.Combine(Log.Home, "pages", Shelf.Name(name) + ".json");
    public void Save(string name) { Directory.CreateDirectory(Path.Combine(Log.Home, "pages")); File.WriteAllText(At(name), JsonSerializer.Serialize(this, O)); }
    public static Copies? Load(string name) { try { return File.Exists(At(name)) ? JsonSerializer.Deserialize<Copies>(File.ReadAllText(At(name)), O) : null; } catch (Exception e) when (e is IOException or JsonException) { Log.Write("pages: " + e.Message); return null; } }
    public static void Delete(string name) { if (File.Exists(At(name))) File.Delete(At(name)); }
}

/// <summary>
/// A dry run: the routine works on the copies, and nothing real is touched. It clicks from copy to copy as the user did. For another order
/// than the one that was shown, the shown page stands in, with the other number in it.
/// </summary>
public sealed class Paper : IWorld
{
    readonly Copies c; int at; readonly Dictionary<string, string> boxes = new(); (string Was, string Now, int From)? other; readonly Func<string, string> ask; readonly Func<string, List<Dictionary<string, string>>> rows; readonly Func<string, string, Dictionary<string, string>, List<Dictionary<string, string>>> shop; int clock; string lost = "";
    /// <summary>What it would have done, one line each.</summary>
    public List<string> Said { get; } = new();
    public Paper(Copies c, DateTime now, Func<string, string>? ask = null, Func<string, List<Dictionary<string, string>>>? rows = null, Func<string, string, Dictionary<string, string>, List<Dictionary<string, string>>>? shop = null) { this.shop = shop ?? ((o, g, _) => throw new Player.Stuck($"I can't ask {o} in a dry run.")); this.c = c; Now = now; this.ask = ask ?? (_ => "example"); this.rows = rows ?? (f => throw new Player.Stuck($"I can't read {f} in a dry run.")); if (c.Pages.Count == 0) c.Pages.Add(new Copies.Page { Title = "Nothing" }); }
    public DateTime Now { get; } public bool Dry => true; public string App() => c.Pages[at].App; public string Place() => Put(c.Pages[at].Title);
    static string Shape(string s) => Regex.Replace(s.Trim().ToLowerInvariant(), @"\d+", "#"); static string Digits(string s) => Regex.Match(s, @"\d{2,}").Value;
    /// <summary>The list looked a little different each time the user came back to it, but it is the same page.</summary>
    bool Like(int i, int j) => i == j || c.Pages[i].App == c.Pages[j].App && (c.Pages[i].Url.Length > 0 ? Bare(c.Pages[i].Url) == Bare(c.Pages[j].Url) : c.Pages[i].Title == c.Pages[j].Title && c.Pages[j].Url.Length == 0) && c.Pages[i].Things.Any(t => t.Secret) == c.Pages[j].Things.Any(t => t.Secret);
    string Put(string s) => other is { } o && !Like(at, o.From) && s.Length > 0 ? Regex.Replace(s, $@"(?<!\d){Regex.Escape(o.Was)}(?!\d)", o.Now) : s;
    string Box(Thing t) => $"{at}|{t.Kind}|{t.Name}|{t.X:0}|{t.Y:0}";
    public List<Thing> See() => c.Pages[at].Things.Select(t => { var x = t with { Name = Put(t.Name), Value = boxes.GetValueOrDefault(Box(t), Put(t.Value)), Off = false }; x.E = t; return x; }).ToList();
    void Do(string s) { if (Said.Count < 3000) Said.Add(s); }
    static string Tell(Thing t) => t.Kind is "text box" or "number box" && t.Name.Length == 0 ? "a text box" : $"“{(t.Name.Length > 0 ? t.Name : t.Kind)}”";
    void Go(int to) { if (to != at) boxes.Clear(); at = to; if (other is { } o && Like(to, o.From)) other = null; }

    public void Press(Thing t, string how)
    {
        Do("click " + Tell(t)); var was = (Thing)t.E!; if (t.Kind is "check box" or "choice") { boxes[Box(was)] = t.Kind == "choice" || t.Value != "on" ? "on" : "off"; if (t.Kind == "check box") return; }
        var here = c.Moves.Where(m => m.From == at).Concat(c.Moves.Where(m => m.From != at && Like(m.From, at))).ToList(); var m = here.FirstOrDefault(m => Same(m.On, was)) ?? here.FirstOrDefault(m => m.On.Kind == was.Kind && m.On.Name == was.Name && Digits(was.Name).Length == 0 && Digits(m.Row).Length == 0); var row = Player.Row(was, c.Pages[at].Things);
        if (m == null)
        {
            // Another one of the same list: the page of the one that was shown stands in.
            m = here.FirstOrDefault(m => m.On.Kind == was.Kind && Shape(m.On.Name) == Shape(was.Name) && Digits(m.On.Name) is { Length: > 0 }); string a = "", b = ""; if (m != null) { a = Digits(m.On.Name); b = Digits(was.Name); }
            else { m = here.FirstOrDefault(m => m.On.Kind == was.Kind && m.On.Name == was.Name && Digits(m.Row).Length > 0 && Digits(row).Length > 0); if (m != null) { a = Digits(m.Row); b = Digits(row); } }
            if (m != null && a != b) other = (a, b, at);
        }
        if (m != null) { lost = ""; Go(m.To); } else if (t.Kind is "button" or "link" or "menu item" or "tab") { lost = Tell(t); Do($"   (I did not see what comes after {Tell(t)}, so I stay on this page)"); }
    }
    static bool Same(Thing a, Thing b) => a.Kind == b.Kind && a.Name == b.Name && Math.Abs(a.X - b.X) < 8 && Math.Abs(a.Y - b.Y) < 8;
    /// <summary>The last button whose page was never shown: why it may have got stuck.</summary>
    public string Lost => lost;
    public bool Write(Thing t, string text, bool add) { Do($"type “{text}” in {(t.Name.Length > 0 ? Tell(t) : "the box beside “" + Player.Near((Thing)t.E!, c.Pages[at].Things) + "”")}"); boxes[Box((Thing)t.E!)] = add ? t.Value + text : text; return true; }
    public bool Choose(Thing t, string o) { Do($"choose “{o}” in {Tell(t)}"); boxes[Box((Thing)t.E!)] = o; return true; }
    public void Keys(string k) => Do("press " + k); public void Open(string app) { Do("open " + app); int i = c.Pages.FindIndex(p => app.Contains(p.App, StringComparison.OrdinalIgnoreCase) || p.Title.Contains(app, StringComparison.OrdinalIgnoreCase)); if (i >= 0) Go(i); }
    static string Bare(string u) => Regex.Replace(u, @"^https?://|[?#].*$|/+$", "").ToLowerInvariant();
    public void Web(string url)
    {
        Do("go to " + url); other = null; var l = c.Pages.Select((p, i) => (p, i)).Where(x => x.p.Url.Length > 0 && Bare(x.p.Url) == Bare(url) && !x.p.Things.Any(t => t.Secret)).ToList();
        // The same address before signing in shows something else. The one with the most in it is the list.
        if (l.Count > 0) { Go(l.OrderByDescending(x => x.p.Things.Count).First().i); return; } int k = c.Pages.FindIndex(p => p.Url.Length > 0 && Shape(Bare(p.Url)) == Shape(Bare(url))); if (k >= 0) { Go(k); return; } throw new Player.Stuck($"I have no copy of {url}.");
    }
    public void Wait(int ms) { clock += ms; if (clock > 6 * 3600_000) throw new Player.Stuck("The dry run waits forever."); } public void Settle() { }
    public bool? Approve(string risk, string ask, string detail, out bool always) { Do("   (here I would ask you: " + ask + ")"); always = false; return true; }
    public string Ask(string t) { var a = ask(t); Do($"ask you “{t}”: {a}"); return a; } public void Tell(string t) => Do("say “" + t + "”"); public void Show(string t) { if (Regex.IsMatch(t, @"\d+ of \d+$")) Do("— " + t); }
    public List<Dictionary<string, string>> Rows(string f) { var l = rows(f); Do($"read {Path.GetFileName(f)}: {l.Count} rows"); return l; }
    public List<Dictionary<string, string>> Shop(string of, string get, Dictionary<string, string> with) { var l = shop(of, get, with); Do($"get {get} from {of}: {l.Count} rows"); return l; }
    public void Upload(Thing t, string file) => Do($"give the file {file} to {Tell(t)}"); public string Save(string f, List<Dictionary<string, string>> l, bool add) { Do($"save {l.Count} rows as {f}"); return f; } public string Handle(string how, string f, string to) { Do(how switch { "wait" => "wait for the file " + f, "copy" => $"copy {f} to {to}", "move" => $"move {f} to {to}", _ => "find the file " + f }); return to.Length > 0 ? to : f; }
    public JsonArray? Repair(Routine r, JsonObject step, string why) => null;

    public sealed record Outcome(bool Good, string End, List<string> Lines, string Lost);
    /// <summary>The whole routine on the copies.</summary>
    public static Outcome Try(Routine r, Copies c, DateTime now, Func<string, string>? ask = null, Func<string, List<Dictionary<string, string>>>? rows = null, Func<string, string, Dictionary<string, string>, List<Dictionary<string, string>>>? shop = null)
    {
        Paper? p = null; try { p = new Paper(c, now, ask, rows, shop); var a = new Player(new Routine { Name = r.Name, Steps = (JsonArray)r.Steps.DeepClone() }, p); var end = a.Run(); return new Outcome(a.Failed.Count == 0, end, p.Said.Concat(a.Look.Select(x => "you look at " + x)).Concat(a.Failed.Select(x => "did not work: " + x)).ToList(), p.Lost); }
        catch (Player.Stuck e) { return new Outcome(false, e.Message, p?.Said ?? new(), p?.Lost ?? ""); }
    }
}
