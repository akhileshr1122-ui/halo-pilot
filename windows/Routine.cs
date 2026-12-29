using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>One thing in a window: a button, a link, a box, a word.</summary>
public sealed record Thing
{
    public string Name = "", Kind = "", Id = "", Value = ""; public double X, Y, W, H; public bool Off, Enabled = true, Secret, Text; public object? E;
    public double Mid => Y + H / 2; public double Centre => X + W / 2;
}

/// <summary>What a routine needs from the computer. The tests have a small world of their own.</summary>
public interface IWorld
{
    List<Thing> See(); string Place(); string App(); DateTime Now { get; }
    void Press(Thing t, string how); bool Write(Thing t, string text, bool add); bool Choose(Thing t, string option); void Keys(string keys); void Open(string app); void Web(string url);
    /// <summary>Waits; throws OperationCanceledException when the user has stopped it.</summary>
    void Wait(int ms); void Settle();
    /// <summary>true, false, or null without an answer. `always`: the user allows it for this routine from now on.</summary>
    bool? Approve(string risk, string ask, string detail, out bool always);
    string Ask(string text); void Tell(string text); void Show(string text); List<Dictionary<string, string>> Rows(string file);
    /// <summary>Another way to do a step that no longer works, or null.</summary>
    JsonArray? Repair(Routine r, JsonObject step, string why);
}

/// <summary>A piece of work that Halo has learned. It is kept as plain steps on this computer and runs without Claude.</summary>
public sealed class Routine
{
    public string Name { get; set; } = ""; public string Sum { get; set; } = ""; public List<string> Says { get; set; } = new(); public JsonArray Steps { get; set; } = new();
    /// <summary>What the user allowed for good, such as "send:submit". Paying and deleting are never in here.</summary>
    public HashSet<string> Allow { get; set; } = new();
    /// <summary>What was done already in lists that are worked off once.</summary>
    public HashSet<string> Done { get; set; } = new();
    public string When { get; set; } = ""; public DateTime Ran { get; set; } public DateTime Due { get; set; } public int Runs { get; set; } public int Fixes { get; set; } public string Last { get; set; } = "";

    static string Home => Path.Combine(Log.Home, "routines"); static readonly object gate = new(); static List<Routine>? all; string? file;
    static readonly JsonSerializerOptions O = new() { WriteIndented = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping };
    public static List<Routine> All
    {
        get
        {
            lock (gate)
            {
                if (all != null) return all.ToList(); all = new();
                if (Directory.Exists(Home)) foreach (var f in Directory.GetFiles(Home, "*.json").OrderBy(f => f)) try { if (JsonSerializer.Deserialize<Routine>(File.ReadAllText(f), O) is { } r && Check(r.Steps).Count == 0) { r.file = f; all.Add(r); } } catch (Exception e) when (e is IOException or JsonException) { Log.Write("routine: " + Path.GetFileName(f) + ": " + e.Message); }
                return all.ToList();
            }
        }
    }
    public void Save()
    {
        lock (gate)
        {
            _ = All; Directory.CreateDirectory(Home);
            if (file == null) { var n = Regex.Replace(Name.ToLowerInvariant(), "[^a-z0-9]+", "-").Trim('-'); if (n.Length == 0) n = "routine"; if (n.Length > 50) n = n[..50]; file = Path.Combine(Home, n + ".json"); for (int i = 2; File.Exists(file); i++) file = Path.Combine(Home, $"{n}-{i}.json"); }
            var t = file + ".new"; File.WriteAllText(t, JsonSerializer.Serialize(this, O)); File.Move(t, file, true); if (!all!.Contains(this)) all.Add(this);
        }
    }
    public void Delete() { lock (gate) { _ = All; all!.Remove(this); if (file != null) File.Delete(file); } }

    static string Plain(string s) => Regex.Replace(Regex.Replace(s.ToLowerInvariant(), @"[^\p{L}\p{N}]+", " "), @"^ | $|(?<= )(?:the|my|a) |^(?:please |can you |could you )?(?:(?:the|my|a) )?", "").Trim();
    /// <summary>The routine that these words ask for, or null.</summary>
    public static Routine? Asked(string said, IEnumerable<Routine>? among = null)
    {
        var t = Plain(said); if (t.Length == 0) return null; var bare = Regex.Replace(t, "^(?:run|start|do|begin|launch|play|repeat) (?:the |my )?| routine$", "").Trim(); Routine? best = null; double top = 0;
        foreach (var r in among ?? All)
        {
            double s = 0; var name = Plain(r.Name);
            if (t == name || bare == name) s = 1;
            foreach (var x in r.Says) { var y = Plain(x); if (t == y || bare == y) s = 1; else s = Math.Max(s, Alike(t, y)); }
            if (bare != t) s = Math.Max(s, Alike(bare, name));
            if (s > top) { top = s; best = r; }
        }
        return top >= .8 ? best : null;
    }
    /// <summary>What was said about routines: "learn", "list", "when" (with the routine and the time), "run", or "".</summary>
    public enum Wish { None, Learn, List, When, Run }
    static readonly Regex Learns = new(@"^(?:(?:please |can you |could you |i want you to )?(?:learn|watch and learn|watch me|watch what i do|learn from me|learn this|remember what i do)(?: (?:this|what i do|something|something new|a (?:new )?routine|(?:how|and) .+|do .+|while .+))?|(?:let me|i(?:'ll| will| want to| would like to|'d like to)|can i|i am going to|i'm going to) (?:teach|train) you(?: .+)?|teach you(?: .+)?|teach (?:a )?(?:new )?routine|(?:new|record a|add a|make a) routine)$", RegexOptions.IgnoreCase);
    static readonly Regex Lists = new(@"^(?:show|open|list|see|what are)(?: me)?(?: all)?(?: my| the| your)? routines$|^my routines$|^what (?:have you|did you) learn(?:ed|t)?$", RegexOptions.IgnoreCase);
    public static (Wish W, Routine? R, string When) Wants(string said, IEnumerable<Routine>? among = null)
    {
        var t = Regex.Replace(said.Trim().TrimEnd('.', '!', '?', ','), @"\s+", " "); t = Regex.Replace(t, "^(?:please|okay|ok|hey),? ", "", RegexOptions.IgnoreCase);
        if (Learns.IsMatch(t)) return (Wish.Learn, null, Regex.Match(t, @"\bhow (?:to|i|we) (.+)$|\byou (?:to|how to) (.+)$", RegexOptions.IgnoreCase) is { Success: true } m ? m.Groups[1].Value + m.Groups[2].Value : ""); if (Lists.IsMatch(t)) return (Wish.List, null, "");
        var w = Regex.Match(t, @"^(?:schedule )?(.+?),? (?:for )?((?:every|each|on (?:the|mon|tue|wed|thu|fri|sat|sun|week)|daily|weekdays|mondays|tuesdays|wednesdays|thursdays|fridays|saturdays|sundays)\b.+)$", RegexOptions.IgnoreCase);
        if (w.Success && Times.Next(w.Groups[2].Value, DateTime.Now) != null && Asked(w.Groups[1].Value, among) is { } r) return (Wish.When, r, w.Groups[2].Value);
        return Asked(t, among) is { } x ? (Wish.Run, x, "") : (Wish.None, null, "");
    }
    /// <summary>While Halo watches: "that's it" ends it, "forget it" too, without keeping anything.</summary>
    public static bool? Over(string said) { var t = Plain(said); return Regex.IsMatch(t, "^(?:that s it|that is it|that s all|that is all|done|i m done|i am done|done teaching|finished|i m finished|end|stop|stop watching|stop learning|stop recording|you got it|that s how it s done)$") ? true : Regex.IsMatch(t, "^(?:cancel|forget it|forget this|never mind|nevermind|start over)$") ? false : null; }
    /// <summary>Whether these are its very words.</summary>
    public bool Called(string said) { var t = Plain(said); var b = Regex.Replace(t, "^(?:run|start|do|begin|launch|play|repeat) (?:the |my )?| routine$", "").Trim(); return Says.Append(Name).Select(Plain).Any(x => x == t || x == b); }
    static double Alike(string a, string b) { var x = a.Split(' ').ToHashSet(); var y = b.Split(' ').ToHashSet(); if (x.Count < 2 || y.Count < 2) return 0; int n = x.Intersect(y).Count(); return 2.0 * n / (x.Count + y.Count); }

    // ---- Whether the steps make sense, before they are kept

    static readonly Dictionary<string, string[]> Needs = new() { ["open"] = new[] { "app" }, ["web"] = new[] { "url" }, ["click"] = new[] { "at" }, ["type"] = new[] { "at", "text" }, ["choose"] = new[] { "at", "option" }, ["tick"] = new[] { "at" }, ["keys"] = new[] { "keys" }, ["read"] = new[] { "at", "as" }, ["set"] = new[] { "as", "text" }, ["wait"] = new[] { "at" }, ["pause"] = Array.Empty<string>(), ["each"] = new[] { "of", "as", "there", "steps" }, ["rows"] = new[] { "file", "as", "steps" }, ["if"] = new[] { "steps" }, ["while"] = new[] { "at", "steps" }, ["ask"] = new[] { "text", "as" }, ["say"] = new[] { "text" }, ["stop"] = new[] { "text" } };
    static readonly string[] Places = { "name", "like", "id", "row", "near", "column", "item", "kind", "nth" };
    public static List<string> Check(JsonNode? steps, Func<string, bool>? keys = null)
    {
        var bad = new List<string>(); int n = 0; Walk(steps as JsonArray, "steps", new HashSet<string>(), 0); if (n == 0) bad.Add("There are no steps."); return bad;
        void Walk(JsonArray? l, string at, HashSet<string> known, int deep)
        {
            if (l == null) { bad.Add(at + " has to be a list of steps."); return; }
            if (deep > 6) { bad.Add(at + ": too many steps inside each other."); return; }
            for (int i = 0; i < l.Count; i++)
            {
                var p = $"{at}[{i}]"; if (l[i] is not JsonObject s) { bad.Add(p + " is not a step."); continue; }
                if (++n > 400) { bad.Add("Too many steps."); return; }
                var d = S(s, "do"); if (!Needs.TryGetValue(d, out var needs)) { bad.Add($"{p}: \"{d}\" is not a step that exists."); continue; }
                foreach (var x in needs) if (s[x] == null) bad.Add($"{p} ({d}) needs \"{x}\".");
                foreach (var x in new[] { "at", "of", "next", "there" }) if (s[x] is { } q) Place(q, $"{p}.{x}", known);
                foreach (var x in new[] { "text", "url", "app", "option", "file", "var" }) if (s[x] is JsonValue v) Vars(v.ToString(), p, known);
                foreach (var x in new[] { "match", "is" }) if (s[x] is JsonValue v) Re(v.ToString(), p);
                if (d == "keys" && s["keys"] is { } k && keys != null && !keys(k.ToString())) bad.Add($"{p}: \"{k}\" are not keys.");
                if (d == "if" && s["at"] == null && s["var"] == null) bad.Add(p + " (if) needs \"at\" or \"var\".");
                if (d == "web" && !Regex.IsMatch(S(s, "url"), @"^(?:https?://|\{)")) bad.Add(p + ": \"url\" has to begin with https://");
                if (s["as"] is { } a) { if (!Regex.IsMatch(a.ToString(), "^[a-z][a-z0-9_]*$", RegexOptions.IgnoreCase)) bad.Add($"{p}: \"as\" has to be one plain word."); known.Add(a.ToString().ToLowerInvariant()); }
                if (d is "each" or "rows" or "if" or "while") Walk(s["steps"] as JsonArray, p + ".steps", new HashSet<string>(known), deep + 1);
                if (s["else"] is JsonArray e) Walk(e, p + ".else", new HashSet<string>(known), deep + 1);
            }
        }
        void Place(JsonNode q, string p, HashSet<string> known)
        {
            if (q is not JsonObject o || !Places.Any(x => o[x] != null)) { bad.Add($"{p} has to tell where: with name, like, id, near, row or item."); return; }
            foreach (var x in o) if (!Places.Contains(x.Key)) bad.Add($"{p}: \"{x.Key}\" is not known there.");
            foreach (var x in new[] { "name", "id", "near", "column", "row", "like" }) if (o[x] is JsonValue v) Vars(v.ToString(), p, known);
            foreach (var x in new[] { "like", "row" }) if (o[x] is JsonValue v) Re(Times.Holes.Replace(v.ToString(), "x"), p);
            if (o["item"] is { } it && !known.Contains(it.ToString().ToLowerInvariant())) bad.Add($"{p}: there is no item \"{it}\" here.");
        }
        void Vars(string t, string p, HashSet<string> known) { foreach (Match m in Times.Holes.Matches(t)) { var v = m.Groups[1].Value.Trim(); var h = v.Split('.', ':')[0].ToLowerInvariant(); if (!known.Contains(h) && Times.Of(v, DateTime.Now) == null) bad.Add($"{p}: {{{v}}} is not known there."); } }
        void Re(string t, string p) { try { _ = new Regex(t); } catch (ArgumentException e) { bad.Add($"{p}: \"{t}\" is no regular expression: {e.Message}"); } }
    }
    public static string S(JsonObject o, string k) => o[k] is JsonValue v ? v.ToString() : "";

    // ---- In plain words, for the user

    public static List<string> Tell(JsonArray steps, int deep = 0)
    {
        var l = new List<string>(); var pad = new string(' ', deep * 4);
        foreach (var n in steps)
        {
            if (n is not JsonObject s) continue; string T(string k) => S(s, k); var at = s["at"] is JsonObject o ? Where(o) : ""; var d = T("do");
            l.Add(pad + d switch
            {
                "open" => "Open " + T("app"), "web" => "Go to " + T("url"), "click" => (T("how") == "double" ? "Double-click " : T("how") == "right" ? "Right-click " : "Click ") + at, "type" => $"Type “{T("text")}” in {at}", "choose" => $"Choose “{T("option")}” in {at}", "tick" => (T("on") == "false" ? "Untick " : "Tick ") + at,
                "keys" => "Press " + T("keys"), "read" => $"Read {at}, as {{{T("as")}}}", "set" => $"Keep “{T("text")}” as {{{T("as")}}}", "wait" => T("gone") == "true" ? $"Wait until {at} is gone" : $"Wait for {at}", "pause" => $"Wait {T("seconds")} seconds",
                "each" => $"For each {Where((JsonObject)s["of"]!)}, as {{{T("as")}}}" + (T("once") == "true" ? ", never the same one twice" : "") + ":", "rows" => $"For each row of {T("file")}, as {{{T("as")}}}:", "if" => $"If {(at.Length > 0 ? at + (T("gone") == "true" ? " is not there" : " is there") : T("var") + " is " + T("is"))}:", "while" => $"As long as {at} is there:",
                "ask" => $"Ask you: “{T("text")}”", "say" => $"Tell you: “{T("text")}”", "stop" => $"Stop: “{T("text")}”", _ => d
            });
            if (s["steps"] is JsonArray a) l.AddRange(Tell(a, deep + 1));
            if (s["else"] is JsonArray e) { l.Add(pad + "Otherwise:"); l.AddRange(Tell(e, deep + 1)); }
        }
        return l;
    }
    static string Where(JsonObject o)
    {
        var name = S(o, "item") is { Length: > 0 } i ? "{" + i + "}" : S(o, "name") is { Length: > 0 } n ? "“" + n + "”" : S(o, "like") is { Length: > 0 } k ? "“" + Regex.Replace(k, @"\\d\+?|\[0-9\]\+?", "123").Replace("\\", "").Replace("(", "").Replace(")", "").Trim('^', '$') + "”" : S(o, "near") is { Length: > 0 } e ? "“" + e + "”" : "";
        return ((S(o, "kind") + " " + name).Trim() + (S(o, "row") is { Length: > 0 } r ? $" in the row with “{r}”" : "") + (S(o, "column") is { Length: > 0 } c ? $" under “{c}”" : "")).Trim();
    }
}

/// <summary>Dates in the texts of a routine: {today}, {last monday:yyyy-MM-dd}, {today-7}, {first of last month}. And when a routine is due.</summary>
public static class Times
{
    public static readonly Regex Holes = new(@"\{([^{}\d,][^{}]*)\}");
    static readonly string[] Days = { "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday" };
    public static string? Of(string what, DateTime now)
    {
        var m = Regex.Match(what.Trim(), @"^([a-z ]+?)\s*(?:([+-])\s*(\d{1,3}))?(?::(.+))?$", RegexOptions.IgnoreCase); if (!m.Success) return null;
        var w = m.Groups[1].Value.ToLowerInvariant().Trim(); var d = now.Date; DateTime? r = null; string f = m.Groups[4].Success ? m.Groups[4].Value : "yyyy-MM-dd";
        DateTime Back(string day, bool today) { int k = Array.IndexOf(Days, day); int b = ((int)d.DayOfWeek - k + 7) % 7; if (b == 0 && !today) b = 7; return d.AddDays(-b); }
        if (w == "today") r = d; else if (w == "now") { r = now; if (!m.Groups[4].Success) f = "HH:mm"; } else if (w == "yesterday") r = d.AddDays(-1); else if (w == "tomorrow") r = d.AddDays(1);
        else if (w == "first of month" || w == "first of this month") r = new DateTime(d.Year, d.Month, 1); else if (w == "first of last month") r = new DateTime(d.Year, d.Month, 1).AddMonths(-1); else if (w == "end of last month") r = new DateTime(d.Year, d.Month, 1).AddDays(-1); else if (w == "end of month") r = new DateTime(d.Year, d.Month, 1).AddMonths(1).AddDays(-1);
        else if (w == "week") return ISOWeek.GetWeekOfYear(d).ToString(); else if (w.StartsWith("last ") && Days.Contains(w[5..])) r = Back(w[5..], false); else if (w.StartsWith("next ") && Days.Contains(w[5..])) r = Back(w[5..], true).AddDays(7); else if (Days.Contains(w)) r = Back(w, true);
        if (r == null) return null; if (m.Groups[3].Success) r = r.Value.AddDays(int.Parse(m.Groups[3].Value) * (m.Groups[2].Value == "-" ? -1 : 1));
        try { return r.Value.ToString(f, CultureInfo.InvariantCulture); } catch (FormatException) { return null; }
    }

    /// <summary>The next time for "every monday at 9", "weekdays at 8:30", "every day at 5 pm", "on the 1st at 9"; null when these words say no time.</summary>
    public static DateTime? Next(string when, DateTime after)
    {
        var t = Regex.Replace(when.ToLowerInvariant(), @"[,.]", " ").Trim(); if (t.Length == 0) return null;
        var c = Regex.Match(t, @"\b(?:at |around )?(\d{1,2})(?::(\d\d))? ?(am|pm|a m|p m)?\s*$"); if (!c.Success && !t.Contains("noon")) return null;
        int h = c.Success ? int.Parse(c.Groups[1].Value) : 12, m = c.Success && c.Groups[2].Success ? int.Parse(c.Groups[2].Value) : 0; var ap = c.Success ? c.Groups[3].Value : "";
        if (ap.StartsWith("p") && h < 12) h += 12; if (ap.StartsWith("a") && h == 12) h = 0; if (h > 23 || m > 59) return null;
        var head = c.Success ? t[..c.Index] : t; var days = Days.Where(d => Regex.IsMatch(head, $@"\b{d[..3]}(?:{d[3..]})?s?\b")).Select(d => (DayOfWeek)Array.IndexOf(Days, d)).ToHashSet();
        if (Regex.IsMatch(head, @"\bweekdays?\b|\bworking days?\b")) for (int i = 1; i < 6; i++) days.Add((DayOfWeek)i);
        var month = Regex.Match(head, @"\b(\d{1,2})(?:st|nd|rd|th)\b"); int? on = month.Success ? int.Parse(month.Groups[1].Value) : null;
        if (days.Count == 0 && on == null && !Regex.IsMatch(head, @"\b(?:every ?day|daily|each day|every morning|every evening|every night)\b")) return null;
        for (int i = 0; i < 400; i++) { var d = after.Date.AddDays(i).AddHours(h).AddMinutes(m); if (d <= after) continue; if (on != null ? d.Day == Math.Min(on.Value, DateTime.DaysInMonth(d.Year, d.Month)) : days.Count == 0 || days.Contains(d.DayOfWeek)) return d; }
        return null;
    }
}

/// <summary>Carries out a routine, step by step, without Claude.</summary>
public sealed class Player
{
    /// <summary>It cannot go on, and why.</summary>
    public sealed class Stuck : Exception { public Stuck(string m) : base(m) { } }
    /// <summary>It ends here, by its own steps or because the user said no.</summary>
    public sealed class Ends : Exception { public Ends(string m) : base(m) { } }

    readonly Routine r; readonly IWorld w; readonly Dictionary<string, string> vars = new(StringComparer.OrdinalIgnoreCase); readonly Dictionary<string, (JsonObject Of, string Key)> items = new(StringComparer.OrdinalIgnoreCase); int fixes, count; bool fixing; string wrote = "";
    /// <summary>What was worked off, for telling the user.</summary>
    public int Did { get; private set; } public string Said { get; private set; } = "";
    public Player(Routine r, IWorld w) { this.r = r; this.w = w; }
    static string S(JsonObject o, string k) => Routine.S(o, k); static int N(JsonObject o, string k, int d) => int.TryParse(S(o, k), out var n) ? n : d;

    /// <summary>All steps. Gives back what to tell the user.</summary>
    public string Run() { try { Do(r.Steps); } catch (Ends e) { return e.Message; } return Said.Length > 0 ? Said : Did > 0 ? $"{r.Name}: {Did} done." : r.Name + " is done."; }

    string Fill(string t, bool regex = false) => Times.Holes.Replace(t, m => { var k = m.Groups[1].Value.Trim(); var v = vars.TryGetValue(k, out var x) ? x : Times.Of(k, w.Now) ?? throw new Stuck($"There is no value for {{{k}}}."); return regex ? Regex.Escape(v) : v; });

    void Do(JsonArray steps)
    {
        for (int i = 0; i < steps.Count; i++)
        {
            var s = (JsonObject)steps[i]!; w.Wait(0); if (++count > 20_000) throw new Stuck("This goes on forever.");
            try { One(s); }
            catch (Stuck e) when (!fixing && fixes < 3)
            {
                fixes++; Log.Write($"routine: stuck at {s.ToJsonString()}: {e.Message}"); var other = w.Repair(r, s, e.Message);
                if (other == null || Routine.Check(other).Any(x => !x.Contains("is not known there") && !x.Contains("there is no item"))) throw;
                fixing = true; try { Do(other); } finally { fixing = false; }
                // It worked: that is how it is done from now on.
                steps.RemoveAt(i); for (int k = 0; k < other.Count; k++) steps.Insert(i + k, other[k]!.DeepClone()); i += other.Count - 1; r.Fixes++; r.Save(); Log.Write("routine: learned a new way for that step");
            }
        }
    }

    // ---- Finding things

    static string Low(string s) => Regex.Replace(s, @"\s+", " ").Trim().ToLowerInvariant();
    static bool Kind(string want, Thing t) { if (want.Length == 0) return true; var k = t.Kind; return k == want || want is "button" or "menu item" or "link" or "tab" && k is "button" or "link" or "menu item" or "tab" && k is "button" or "link" || want is "box" or "text box" or "field" && (t.Text || k == "number box") || want is "cell" or "text" && k is "row" or "text" or "cell"; }
    /// <summary>Everything written on the same line as this, from left to right.</summary>
    public static string Row(Thing t, List<Thing> all) => string.Join(" | ", all.Where(o => !ReferenceEquals(o, t) && !o.Secret && o.H < 200 && Math.Abs(o.Mid - t.Mid) < Math.Max(6, Math.Min(o.H, t.H) / 2) && (o.Name.Length > 0 || o.Value.Length > 0)).OrderBy(o => o.X).Select(o => o.Text || o.Name.Length == 0 ? (o.Name + " " + o.Value).Trim() : o.Name).Where(x => x.Length < 200).Distinct().Take(30));
    /// <summary>The word that a box without a name belongs to: left of it, or right above.</summary>
    public static string Near(Thing t, List<Thing> all)
    {
        var words = all.Where(o => o.Kind is "text" or "label" or "column" && o.Name.Length > 1 && o.Name.Length < 80).ToList();
        var left = words.Where(o => Math.Abs(o.Mid - t.Mid) < Math.Max(8, t.H / 2) && o.X + o.W <= t.X + 6).OrderByDescending(o => o.X + o.W).FirstOrDefault();
        var above = words.Where(o => o.Y + o.H <= t.Y + 4 && t.Y - (o.Y + o.H) < 60 && o.X < t.X + t.W && o.X + o.W > t.X).OrderByDescending(o => o.Y + o.H).FirstOrDefault();
        return left != null && (above == null || t.X - (left.X + left.W) < 160) ? left.Name : above?.Name ?? "";
    }
    public static List<Thing> Find(JsonObject at, List<Thing> all, Func<string, bool, string>? fill = null)
    {
        fill ??= (t, _) => t; IEnumerable<Thing> l = all; string V(string k) => S(at, k) is { Length: > 0 } v ? fill(v, k is "like" or "row") : "";
        var kind = S(at, "kind"); if (kind.Length > 0) l = l.Where(t => Kind(kind, t));
        if (V("id") is { Length: > 0 } id) l = l.Where(t => t.Id == id);
        if (V("name") is { Length: > 0 } name) { var n = Low(name); l = l.Where(t => Low(t.Name) == n); }
        if (V("like") is { Length: > 0 } like) { var x = new Regex(like, RegexOptions.IgnoreCase, TimeSpan.FromSeconds(1)); l = l.Where(t => x.IsMatch(t.Name) || !t.Text && t.Name.Length == 0 && x.IsMatch(t.Value)); }
        if (V("row") is { Length: > 0 } row) { var x = new Regex(row, RegexOptions.IgnoreCase, TimeSpan.FromSeconds(1)); l = l.ToList().Where(t => x.IsMatch(Row(t, all))); }
        if (V("near") is { Length: > 0 } near) { var n = Low(near).TrimEnd(':', ' ', '*'); l = l.ToList().Where(t => Low(Near(t, all)).TrimEnd(':', ' ', '*') == n || Low(t.Name).TrimEnd(':', ' ', '*') == n); }
        if (V("column") is { Length: > 0 } col) { var n = Low(col); var h = all.FirstOrDefault(t => Low(t.Name) == n && t.Kind is "column" or "text" or "row" or "link" or "button" && Low(t.Name) == n); l = h == null ? Enumerable.Empty<Thing>() : l.ToList().Where(t => t.Y > h.Y + h.H / 2 && (Math.Abs(t.Centre - h.Centre) < Math.Max(t.W, h.W) / 2 || Math.Abs(t.X - h.X) < 8)); }
        var o = l.OrderBy(t => t.Y).ThenBy(t => t.X).ToList();
        // A link and the words on it are one thing.
        if (kind.Length == 0 && o.Any(t => t.Kind is not ("text" or "picture"))) o = o.Where(t => t.Kind is not ("text" or "picture")).ToList();
        return N(at, "nth", 0) is > 0 and var k2 ? o.Skip(k2 - 1).Take(1).ToList() : o;
    }
    List<Thing> Found(JsonObject at, List<Thing> all)
    {
        if (S(at, "item") is not { Length: > 0 } i) return Find(at, all, Fill);
        if (!items.TryGetValue(i, out var it)) throw new Stuck($"There is no item {i} here.");
        return Keys(it.Of, all).Where(x => x.Key == it.Key).Select(x => x.T).ToList();
    }
    /// <summary>The things of a list, each with what tells it from the others: its name, or its row when all are called "View".</summary>
    List<(string Key, Thing T)> Keys(JsonObject of, List<Thing> all)
    {
        var l = Find(of, all, Fill); var like = S(of, "like") is { Length: > 0 } x ? new Regex(Fill(x, true), RegexOptions.IgnoreCase) : null;
        string Name(Thing t) => like?.Match(t.Name) is { Success: true } m && m.Groups.Count > 1 && m.Groups[1].Length > 0 ? m.Groups[1].Value : t.Name;
        // Whether they are all called the same shows best in the whole list, also in what is not wanted. Once seen, it stays so.
        var id = of.ToJsonString(); if (!alike.Contains(id)) { var whole = (JsonObject)of.DeepClone(); whole.Remove("row"); whole.Remove("nth"); var a = Find(whole, all, Fill).Select(Name).ToList(); if (a.Distinct().Count() < a.Count) alike.Add(id); }
        if (!alike.Contains(id)) return l.Select(t => (Name(t), t)).ToList();
        // The number in the row is what stays when its status changes.
        var rows = l.Select(t => Row(t, all)).ToList(); var short_ = rows.Select(x => x.Split(" | ").FirstOrDefault(p => p.Any(char.IsDigit)) ?? x).ToList(); bool clear = short_.Distinct().Count() == short_.Count;
        return l.Select((t, i) => (clear ? short_[i] : rows[i], t)).ToList();
    }
    readonly HashSet<string> alike = new();
    /// <summary>A sign-in stands in the way: the user does that. True when they have.</summary>
    bool SignIn(List<Thing> all) { if (!all.Any(t => t.Secret && !t.Off)) return false; if (w.Approve("", "Please sign in", "I never type passwords. When you are in, press Go on.", out _) != true) throw new Ends("Stopped, because nobody signed in."); return true; }
    Thing Need(JsonObject at, int seconds = 25)
    {
        List<Thing> l = new(); bool signed = false;
        for (int ms = 0; ; ms += 400)
        {
            var all = w.See(); l = Found(at, all).Where(t => t.Enabled).ToList();
            if (l.Count > 1) { var on = l.Where(t => !t.Off).ToList(); if (on.Count > 0) l = on; if (l.Count > 1 && l.Select(t => (t.Kind, Low(t.Name), Row(t, all))).Distinct().Count() == 1) l = l.Take(1).ToList(); }
            if (l.Count == 1) return l[0];
            if (ms >= 5000 && !signed && SignIn(all)) { signed = true; ms = 0; }
            if (ms >= seconds * 1000) break; w.Wait(400);
        }
        throw new Stuck(l.Count == 0 ? $"I can't find {Tell(at)}." : $"There are {l.Count} of {Tell(at)}, and I don't know which one.");
    }
    string Tell(JsonObject at) { var t = Routine.Tell(new JsonArray(new JsonObject { ["do"] = "click", ["at"] = at.DeepClone() }))[0][6..]; try { return Fill(t); } catch (Stuck) { return t; } }

    // ---- Doing things

    void Allowed(string risk, string label, string detail)
    {
        if (risk.Length == 0) return; var key = risk + ":" + Low(label);
        if (risk is Rules.Send or Rules.Settings && r.Allow.Contains(key)) return;
        var yes = w.Approve(risk, label + "?", $"{r.Name}: {detail}", out var always);
        if (yes == null) throw new Ends($"I stopped at “{label}”, because it needs your yes."); if (yes == false) throw new Ends("Okay, I stopped there.");
        if (always && risk is Rules.Send or Rules.Settings && always) { r.Allow.Add(key); r.Save(); }
    }
    static bool Card(string t) { var d = Regex.Replace(t, "[ -]", ""); if (!Regex.IsMatch(d, @"^(?:4\d{15}|5[1-5]\d{14}|2[2-7]\d{14}|3[47]\d{13}|6\d{15})$")) return false; int s = 0; for (int i = 0; i < d.Length; i++) { int n = d[d.Length - 1 - i] - '0'; if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9; } s += n; } return s % 10 == 0; }
    string About() => string.Join(", ", items.Values.Select(i => i.Key).TakeLast(2)) is { Length: > 0 } a ? a : w.Place();

    void One(JsonObject s)
    {
        JsonObject At(string k = "at") => (JsonObject)s[k]!; var d = S(s, "do");
        switch (d)
        {
            case "open": w.Show("Opening " + Fill(S(s, "app"))); w.Open(Fill(S(s, "app"))); w.Settle(); break;
            case "web": { var u = Fill(S(s, "url")); if (!Regex.IsMatch(u, "^https?://|^file:///")) throw new Stuck(u + " is no web address."); w.Show("Opening the page"); w.Web(u); w.Settle(); break; }
            case "click":
            {
                var t = Need(At()); if (t.Secret) throw new Stuck("That is a password box.");
                var risk = Rules.Risk(t.Name, t.Kind is "button" or "link" or "menu item", t.Kind is "check box" or "choice", w.App()); if (risk.Length == 0) risk = Rules.Claim(S(s, "risk"), t.Name);
                Allowed(risk, t.Name.Length > 0 ? t.Name : Tell(At()), About()); w.Press(t, S(s, "how") is "double" or "right" ? S(s, "how") : "left"); wrote = ""; w.Settle(); break;
            }
            case "type":
            {
                var t = Need(At()); var x = Fill(S(s, "text")); if (t.Secret || Rules.Secret(t.Name)) throw new Ends("That is a password box. Please type it yourself, then start me again."); if (Card(x)) throw new Ends("That looks like a card number. I never type those.");
                bool add = S(s, "add") == "true"; if (!w.Write(t, x, add)) throw new Stuck($"{Tell(At())} did not take the text."); wrote = t.Name.Length > 0 ? t.Name : "box"; break;
            }
            case "choose": { var t = Need(At()); var x = Fill(S(s, "option")); if (!w.Choose(t, x)) throw new Stuck($"I can't choose {x} in {Tell(At())}."); w.Settle(); break; }
            case "tick": { var t = Need(At()); bool on = S(s, "on") != "false"; if ((t.Value == "on") != on) { w.Press(t, "left"); w.Settle(); } break; }
            case "keys":
            {
                var k = S(s, "keys").ToLowerInvariant(); if (k is "win+r" or "win+x" or "win+l" or "ctrl+shift+esc") throw new Stuck("Those keys are off limits.");
                var risk = Rules.Keys(k, w.App()); if (risk.Length == 0 && k == "enter" && Rules.EnterAsks(wrote, wrote.Length > 0, w.App())) risk = Rules.Send; if (risk == Rules.Delete && w.App() is not ("explorer" or "outlook" or "olk")) risk = "";
                if (k == "ctrl+enter" && w.App() is "winword" or "excel" && k == "ctrl+enter") risk = ""; Allowed(risk, "Press " + k, About()); w.Keys(k); if (k.Contains("enter")) wrote = ""; w.Settle(); break;
            }
            case "read":
            {
                var t = Need(At()); if (t.Secret) throw new Stuck("I never read password boxes."); var x = t.Value.Length > 0 ? t.Value : t.Name;
                if (S(s, "match") is { Length: > 0 } m) { var g = Regex.Match(x, m, RegexOptions.IgnoreCase); if (!g.Success) throw new Stuck($"{Tell(At())} says “{x}”, and that is not what I look for."); x = g.Groups.Count > 1 ? g.Groups[1].Value : g.Value; }
                vars[S(s, "as")] = x.Trim(); break;
            }
            case "set": vars[S(s, "as")] = Fill(S(s, "text")); break;
            case "pause": w.Wait(Math.Clamp(N(s, "seconds", 2), 0, 600) * 1000); break;
            case "wait":
            {
                bool gone = S(s, "gone") == "true"; int most = Math.Clamp(N(s, "most", 60), 1, 3600);
                for (int ms = 0; Found(At(), w.See()).Count > 0 == gone; ms += 500) { if (ms >= most * 1000) throw new Stuck(gone ? $"{Tell(At())} does not go away." : $"{Tell(At())} does not come."); w.Wait(500); }
                break;
            }
            case "if":
            {
                bool yes; if (s["at"] is JsonObject at) { bool gone = S(s, "gone") == "true"; yes = false; for (int ms = 0; ms <= N(s, "most", 2) * 1000; ms += 400) { if (Found(at, w.See()).Count > 0) { yes = true; break; } w.Wait(400); } if (gone) yes = !yes; }
                else { var v = Fill(S(s, "var")); if (vars.TryGetValue(v, out var x)) v = x; yes = Regex.IsMatch(v, S(s, "is"), RegexOptions.IgnoreCase); }
                if (yes) Do((JsonArray)s["steps"]!); else if (s["else"] is JsonArray e) Do(e); break;
            }
            case "while": { int n = 0; while (Found(At(), w.See()).Count > 0) { if (++n > 500) throw new Stuck("This goes on forever."); Do((JsonArray)s["steps"]!); w.Settle(); } break; }
            case "each": Each(s); break;
            case "rows":
            {
                var a = S(s, "as"); var rows = w.Rows(Fill(S(s, "file"))); int n = 0, most = N(s, "most", 100_000);
                foreach (var row in rows)
                {
                    var key = $"{Path.GetFileName(S(s, "file"))}: {string.Join(" | ", row.Values)}"; if (S(s, "once") == "true" && r.Done.Contains(key)) continue; if (n >= most) break;
                    foreach (var k in vars.Keys.Where(k => k.StartsWith(a + ".", StringComparison.OrdinalIgnoreCase)).ToList()) vars.Remove(k); foreach (var (k, v) in row) vars[a + "." + k] = v; vars[a] = row.Values.FirstOrDefault() ?? "";
                    w.Show($"{++n} of {Math.Min(most, rows.Count)}"); Do((JsonArray)s["steps"]!); Did++; if (S(s, "once") == "true") { r.Done.Add(key); r.Save(); }
                }
                break;
            }
            case "ask": { var x = w.Ask(Fill(S(s, "text"))); if (x.Trim().Length == 0) throw new Ends("I stopped, because I got no answer."); vars[S(s, "as")] = x.Trim(); break; }
            case "say": Said = Fill(S(s, "text")); w.Tell(Said); break;
            case "stop": throw new Ends(Fill(S(s, "text")));
        }
    }

    void Each(JsonObject s)
    {
        var of = (JsonObject)s["of"]!; var a = S(s, "as"); bool once = S(s, "once") == "true"; int most = N(s, "most", 1000), pages = 0, n = 0, first = -1; var did = new HashSet<string>(); var there = (JsonObject)s["there"]!; bool signed = false;
        while (n < most)
        {
            List<(string Key, Thing T)> l = new(), all = new();
            // The list may still be loading. That it is empty only counts when the page itself is there.
            for (int ms = 0; ; ms += 400)
            {
                var see = w.See(); all = Keys(of, see); l = all.Where(x => !did.Contains(x.Key) && !(once && r.Done.Contains(r.Name + "/" + x.Key))).ToList();
                bool here = Find(there, see, Fill).Count > 0; if (here && l.Count > 0) break;
                if (here && ms >= 1200) break; if (ms >= 5000 && !signed && SignIn(see)) { signed = true; ms = 0; }
                if (ms >= 15_000) throw new Stuck(n > 0 ? $"I am not back at the list. {n} of {first} are done." : $"I can't find the list with {Tell(there)}.");
                w.Wait(400);
            }
            if (first < 0) { first = l.Count; Log.Write($"routine: {first} to do" + (all.Count > first ? $", {all.Count - first} were done before" : "")); }
            if (l.Count == 0)
            {
                if (s["next"] is JsonObject next && pages < 100 && Find(next, w.See(), Fill).FirstOrDefault(t => t.Enabled) is { } more) { pages++; w.Press(more, "left"); w.Settle(); w.Wait(600); var again = Keys(of, w.See()).Where(x => !did.Contains(x.Key)).ToList(); if (again.Count == 0) break; first += again.Count; continue; }
                break;
            }
            var (key, t) = l[0]; did.Add(key); items[a] = (of, key); vars[a] = key; vars[a + ".row"] = Row(t, w.See()); w.Show($"{key}: {++n} of {Math.Max(first, n)}"); Log.Write($"routine: {n} of {Math.Max(first, n)}: {key}");
            Do((JsonArray)s["steps"]!); Did++; if (once) { r.Done.Add(r.Name + "/" + key); r.Save(); } w.Settle();
        }
        items.Remove(a);
    }
}
