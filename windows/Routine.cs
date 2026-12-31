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
    /// <summary>Only a trial: nothing may be kept from it.</summary>
    bool Dry => false;
    void Press(Thing t, string how); /// <summary>The user has allowed the next click.</summary>
    void Sure(string why) { } bool Write(Thing t, string text, bool add); bool Choose(Thing t, string option); void Keys(string keys); void Open(string app); void Web(string url);
    /// <summary>Waits; throws OperationCanceledException when the user has stopped it.</summary>
    void Wait(int ms); void Settle();
    /// <summary>true, false, or null without an answer. `always`: the user allows it for this routine from now on.</summary>
    bool? Approve(string risk, string ask, string detail, out bool always);
    string Ask(string text); void Tell(string text); void Show(string text); List<Dictionary<string, string>> Rows(string file);
    /// <summary>Writes a list to a .csv or .xlsx file; gives back where. Never over a file that is there.</summary>
    string Save(string file, List<Dictionary<string, string>> rows, bool add);
    /// <summary>A list from Amazon, Walmart or Shopify.</summary>
    List<Dictionary<string, string>> Shop(string of, string get, Dictionary<string, string> with) => throw new Player.Stuck("No shop is connected here.");
    /// <summary>The user has to see the page now.</summary>
    void Forward() { }
    /// <summary>Puts a file into a box for files.</summary>
    void Upload(Thing t, string file) => throw new Player.Stuck("I can't hand over files here.");
    /// <summary>copy, move, wait (for a download), find, path.</summary>
    string Handle(string how, string file, string to);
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
    public string When { get; set; } = ""; /// <summary>In Halo's own browser, beside whatever the user does.</summary>
    public bool Own { get; set; } public DateTime Ran { get; set; } public DateTime Due { get; set; } public int Runs { get; set; } public int Fixes { get; set; } public string Last { get; set; } = ""; /// <summary>What the last run left for the user.</summary>
    public List<string> Notes { get; set; } = new();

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
    /// <summary>From another device. Only steps that are known here are taken; when it ran and its times stay as they are here.</summary>
    internal static void Put(string name, JsonObject d)
    {
        var n = d.Deserialize<Routine>(O)!; if (n.Name != name || name.Trim().Length == 0 || n.Steps.Count == 0) return; if (Check(n.Steps) is { Count: > 0 } bad) { Log.Write($"sync: routine {name} is not taken: {bad[0]}"); return; }
        n.Allow.RemoveWhere(a => !a.StartsWith("send:")); if (All.FirstOrDefault(r => r.Name == name) is { } r) { r.Sum = n.Sum; r.Says = n.Says; r.Steps = n.Steps; r.Allow = n.Allow; r.Done.UnionWith(n.Done); r.Own = n.Own; r.Save(); } else { n.When = ""; n.Save(); }
    }
    /// <summary>Everything the phone needs for it, in one text: the steps, its rule lists and its tables. No keys of shops and no copies of pages.</summary>
    public string Pack()
    {
        var logic = new List<Logic>(); var tables = new List<Tables>();
        void Look(JsonNode? n) { if (n is JsonArray a) foreach (var x in a) Look(x); else if (n is JsonObject o) { if (S(o, "do") == "decide" && Logic.Named(S(o, "logic")) is { } l && !logic.Contains(l)) logic.Add(l); if (S(o, "do") == "map" && Tables.Find(S(o, "table")) is { } t && !tables.Contains(t)) tables.Add(t); foreach (var x in o) Look(x.Value); } }
        Look(Steps); if (Tables.Find("Holidays") is { } h) tables.Add(h); return JsonSerializer.Serialize(new { halo = 1, routine = new { Name, Sum, Says, Steps, Allow, Done, When }, logic, tables }, O);
    }
    /// <summary>It works on web pages only, so it can run in Halo's browser, beside the user, and in a bot.</summary>
    public bool Web { get { var t = Steps.ToJsonString(); return t.Contains("\"do\":\"web\"") && !t.Contains("\"do\":\"open\""); } }
    /// <summary>What only works on the computer, or "".</summary>
    public string Bound() { var t = Steps.ToJsonString(); return t.Contains("\"do\":\"open\"") ? "It opens programs on this computer." : t.Contains("\"do\":\"shop\"") ? "It asks a connected shop, and the phone has no shops yet." : Regex.IsMatch(t, @"""file"":""(?:[A-Za-z]:|~|%)") ? "It uses files on this computer." : ""; }
    public void Delete() { lock (gate) { _ = All; all!.Remove(this); if (file != null) File.Delete(file); Copies.Delete(Name); } }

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

    static readonly Dictionary<string, string[]> Needs = new() { ["open"] = new[] { "app" }, ["web"] = new[] { "url" }, ["click"] = new[] { "at" }, ["type"] = new[] { "at", "text" }, ["choose"] = new[] { "at", "option" }, ["tick"] = new[] { "at" }, ["keys"] = new[] { "keys" }, ["read"] = new[] { "at", "as" }, ["set"] = new[] { "as" }, ["wait"] = new[] { "at" }, ["pause"] = Array.Empty<string>(), ["each"] = new[] { "of", "as", "there", "steps" }, ["rows"] = new[] { "as", "steps" }, ["if"] = new[] { "steps" }, ["while"] = new[] { "steps" }, ["ask"] = new[] { "text", "as" }, ["say"] = new[] { "text" }, ["stop"] = new[] { "text" }, ["decide"] = new[] { "logic", "with", "as" }, ["case"] = new[] { "of", "cases" }, ["map"] = new[] { "text", "table", "as" }, ["pick"] = new[] { "as" }, ["loop"] = new[] { "times", "steps" }, ["next"] = Array.Empty<string>(), ["leave"] = Array.Empty<string>(), ["try"] = new[] { "steps" }, ["add"] = new[] { "to", "row" }, ["save"] = new[] { "rows", "file" }, ["file"] = new[] { "how", "file" }, ["check"] = new[] { "when", "text" }, ["shop"] = new[] { "of", "get", "as" }, ["upload"] = new[] { "at", "file" } };
    static readonly string[] Places = { "name", "like", "id", "row", "near", "column", "item", "kind", "nth" };
    public static List<string> Check(JsonNode? steps, Func<string, bool>? keys = null)
    {
        var bad = new List<string>(); int n = 0; Walk(steps as JsonArray, "steps", new HashSet<string>(), 0); if (n == 0) bad.Add("There are no steps."); return bad;
        void Walk(JsonArray? l, string at, HashSet<string> known, int deep, bool loops = false)
        {
            if (l == null) { bad.Add(at + " has to be a list of steps."); return; }
            if (deep > 9) { bad.Add(at + ": too many steps inside each other."); return; }
            for (int i = 0; i < l.Count; i++)
            {
                var p = $"{at}[{i}]"; if (l[i] is not JsonObject s) { bad.Add(p + " is not a step."); continue; }
                if (++n > 400) { bad.Add("Too many steps."); return; }
                var d = S(s, "do"); if (!Needs.TryGetValue(d, out var needs)) { bad.Add($"{p}: \"{d}\" is not a step that exists."); continue; }
                foreach (var x in needs) if (s[x] == null) bad.Add($"{p} ({d}) needs \"{x}\".");
                if (d is not ("case" or "shop")) foreach (var x in new[] { "at", "of", "next", "there" }) if (s[x] is { } q) Place(q, $"{p}.{x}", known);
                foreach (var x in new[] { "text", "url", "app", "option", "file", "var", "to", "times" }.Append(d is "case" or "shop" ? "of" : "text").Distinct()) if (s[x] is JsonValue v) Vars(v.ToString(), p, known);
                foreach (var x in new[] { "match", "is" }) if (s[x] is JsonValue v) Re(v.ToString(), p);
                if (d == "keys" && s["keys"] is { } k && keys != null && !keys(Times.Holes.Replace(k.ToString(), "a"))) bad.Add($"{p}: \"{k}\" are not keys.");
                if (d is "if" or "while" && s["at"] == null && s["var"] == null && s["when"] == null) bad.Add($"{p} ({d}) needs \"when\" or \"at\".");
                if (d == "set" && s["text"] == null && s["value"] == null) bad.Add(p + " (set) needs \"text\" or \"value\"."); if (d == "rows" && s["file"] == null && s["table"] == null) bad.Add(p + " (rows) needs \"file\" or \"table\"."); if (d == "pick" && s["of"] == null && s["table"] == null) bad.Add(p + " (pick) needs \"of\" or \"table\".");
                // Inside of the thing itself its own fields are known as well.
                var here = new HashSet<string>(known); if (d is "each" or "rows" or "pick" && s["as"] is { } own) { here.Add(own.ToString().ToLowerInvariant()); }
                foreach (var x in new[] { "when", "value" }) if (s[x] is JsonValue v) { if (Expr.Wrong(v.ToString()) is { Length: > 0 } no) bad.Add($"{p}.{x}: {no}"); foreach (var name in Expr.Names(v.ToString())) Known(name, p, here); }
                foreach (var x in new[] { "with", "row" }) if (s[x] is JsonObject w) foreach (var kv in w) Vars(kv.Value?.ToString() ?? "", $"{p}.{x}.{kv.Key}", known); else if (s[x] != null && d is "decide" or "add" && s[x] is not JsonObject && s[x] != null) bad.Add($"{p}: \"{x}\" has to be an object.");
                if (s["fields"] is JsonObject fields) foreach (var kv in fields) { if (kv.Value is JsonObject fo) { if (S(fo, "column").Length == 0 && S(fo, "match").Length == 0) bad.Add($"{p}.fields.{kv.Key} needs \"column\" or \"match\"."); if (S(fo, "match") is { Length: > 0 } mm) Re(mm, p); } else if ((kv.Value?.ToString() ?? "").Length == 0) bad.Add($"{p}.fields.{kv.Key} needs the heading of its column."); }
                if (d == "decide") { var g = Logic.Named(S(s, "logic")); if (g == null) bad.Add($"{p}: there is no logic \"{S(s, "logic")}\"."); else if (s["with"] is JsonObject gw) foreach (var kv in gw) if (!g.Fields.Any(f => f.Name.Equals(kv.Key, StringComparison.OrdinalIgnoreCase))) bad.Add($"{p}: \"{g.Name}\" has no field \"{kv.Key}\". It has: {string.Join(", ", g.Fields.Select(f => f.Name))}."); }
                if (d == "case" && s["cases"] is JsonObject cs) { foreach (var kv in cs) Walk(kv.Value as JsonArray, $"{p}.cases.{kv.Key}", known, deep + 1, loops); } else if (d == "case" && s["cases"] != null) bad.Add(p + ": \"cases\" has to be an object with a list of steps for each answer.");
                if (d is "next" or "leave" && !loops) bad.Add($"{p}: \"{d}\" only makes sense inside of each, rows, loop or while."); if (d == "file" && S(s, "how") is not ("copy" or "move" or "wait" or "find" or "path")) bad.Add($"{p}: \"how\" is copy, move, wait, find or path."); if (d == "file" && S(s, "how") is "copy" or "move" && s["to"] == null && d == "file") bad.Add(p + " (file) needs \"to\".");
                if (d == "web" && !Regex.IsMatch(S(s, "url"), @"^(?:https?://|\{)")) bad.Add(p + ": \"url\" has to begin with https://");
                if (s["as"] is { } a) { if (!Regex.IsMatch(a.ToString(), "^[a-z][a-z0-9_]*$", RegexOptions.IgnoreCase)) bad.Add($"{p}: \"as\" has to be one plain word."); known.Add(a.ToString().ToLowerInvariant()); }
                if (d is "each" or "rows" or "if" or "while" or "loop" or "try") Walk(s["steps"] as JsonArray, p + ".steps", d is "each" or "rows" ? new HashSet<string>(known) : known, deep + 1, loops || d is "each" or "rows" or "while" or "loop");
                if (d == "try") known.Add("problem"); if (s["else"] is JsonArray e) Walk(e, p + ".else", known, deep + 1, loops);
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
        void Vars(string t, string p, HashSet<string> known) { foreach (Match m in Times.Holes.Matches(t)) { var v = m.Groups[1].Value.Trim(); Known(v, p, known); } }
        void Known(string v, string p, HashSet<string> known) { var h = v.Split('.', ':')[0].ToLowerInvariant(); if (!known.Contains(h) && Times.Of(v, DateTime.Now) == null) bad.Add($"{p}: {{{v}}} is not known there."); }
        void Re(string t, string p) { try { _ = new Regex(t); } catch (ArgumentException e) { bad.Add($"{p}: \"{t}\" is no regular expression: {e.Message}"); } }
    }
    public static string S(JsonObject o, string k) => o[k] is JsonValue v ? v.ToString() : "";

    // ---- In plain words, for the user

    public static List<string> Tell(JsonArray steps, int deep = 0)
    {
        var l = new List<string>(); var pad = new string(' ', deep * 4);
        foreach (var n in steps)
        {
            if (n is not JsonObject s) continue; string T(string k) => S(s, k); string Only() => T("when").Length > 0 && T("do") is "each" or "rows" or "pick" && T("when").Length > 0 ? ", only when " + T("when") : ""; var at = s["at"] is JsonObject o ? Where(o) : ""; var d = T("do");
            l.Add(pad + d switch
            {
                "open" => "Open " + T("app"), "web" => "Go to " + T("url"), "click" => (T("how") == "double" ? "Double-click " : T("how") == "right" ? "Right-click " : "Click ") + at, "type" => $"Type “{T("text")}” in {at}", "choose" => $"Choose “{T("option")}” in {at}", "tick" => (T("on") == "false" ? "Untick " : "Tick ") + at,
                "keys" => "Press " + T("keys"), "read" => $"Read {at}, as {{{T("as")}}}", "set" => $"Keep “{(T("value").Length > 0 ? T("value") : T("text"))}” as {{{T("as")}}}", "wait" => T("gone") == "true" ? $"Wait until {at} is gone" : $"Wait for {at}", "pause" => $"Wait {T("seconds")} seconds",
                "each" => $"For each {Where((JsonObject)s["of"]!)}, as {{{T("as")}}}" + (T("once") == "true" ? ", never the same one twice" : "") + Only() + ":", "rows" => $"For each row of {(T("file").Length > 0 ? T("file") : T("table"))}, as {{{T("as")}}}{Only()}:", "if" => $"If {(T("when").Length > 0 ? T("when") : at.Length > 0 ? at + (T("gone") == "true" ? " is not there" : " is there") : T("var") + " is " + T("is"))}:", "while" => $"As long as {(T("when").Length > 0 ? T("when") : at + " is there")}:", "decide" => $"Decide with “{T("logic")}”, as {{{T("as")}}}", "case" => $"Depending on {T("of")}:", "map" => $"Look up “{T("text")}” in the table “{T("table")}”, as {{{T("as")}}}", "pick" => $"Pick {(T("best").Length > 0 ? $"the one with the {(T("order") == "highest" ? "highest" : "lowest")} {T("best")}" : "the first one")}{Only()}, as {{{T("as")}}}", "loop" => $"{T("times")} times:", "next" => "Go on with the next one", "leave" => "Leave this loop", "try" => $"Try{(T("times").Length > 0 ? $", up to {T("times")} times" : "")}:", "add" => $"Add a row to “{T("to")}”: {string.Join(", ", (s["row"] as JsonObject)?.Select(x => $"{x.Key} = {x.Value}") ?? Array.Empty<string>())}", "save" => $"Save “{T("rows")}” as {T("file")}", "file" => T("how") switch { "wait" => $"Wait for the file {T("file")}", "copy" => $"Copy {T("file")} to {T("to")}", "move" => $"Move {T("file")} to {T("to")}", _ => $"Find the file {T("file")}" }, "shop" => $"Get {T("get")}{((s["with"] as JsonObject)?["report"] is { } rp ? $" “{rp}”" : "")} from {T("of")}, as the list “{T("as")}”", "upload" => $"Give the file {T("file")} to {at}", "check" => $"Make sure that {T("when")}, or stop: “{T("text")}”",
                "ask" => $"Ask you: “{T("text")}”", "say" => $"Tell you: “{T("text")}”", "stop" => $"Stop: “{T("text")}”", _ => d
            });
            if (s["steps"] is JsonArray a) l.AddRange(Tell(a, deep + 1)); if (s["cases"] is JsonObject cs) foreach (var kv in cs) { l.Add(pad + "    " + kv.Key + ":"); if (kv.Value is JsonArray ca) l.AddRange(ca.Count == 0 ? new() { pad + "        Nothing" } : Tell(ca, deep + 2)); }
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
    public static DateTime? Next(string when, DateTime after) => Next(when, after, null);
    static readonly Dictionary<string, string> Numbers = new() { ["one"] = "1", ["two"] = "2", ["three"] = "3", ["four"] = "4", ["five"] = "5", ["six"] = "6", ["seven"] = "7", ["eight"] = "8", ["ten"] = "10", ["twelve"] = "12", ["fifteen"] = "15", ["twenty"] = "20", ["thirty"] = "30", ["other"] = "2", ["second"] = "2", ["couple of"] = "2" };
    static string Say(string when)
    {
        var t = Regex.Replace(Regex.Replace(when.ToLowerInvariant(), @"(?<=[ap])\.(?=m)|(?<=m)\.|,", " "), @"\s+", " ").Trim().TrimEnd('.'); t = Regex.Replace(t, @"\b([ap]) m\b", "$1m");
        t = Regex.Replace(t, @"\bhalf an hour\b|\bhalf hour\b", "30 minutes"); t = Regex.Replace(t, @"\ban hour and a half\b", "90 minutes"); t = Regex.Replace(t, @"\bhourly\b", "every hour"); t = Regex.Replace(t, @"\b(" + string.Join('|', Numbers.Keys) + @")\b(?= (?:min|hour|hr|day|week|mon|tue|wed|thu|fri|sat|sun))", m => Numbers[m.Value]);
        return Regex.Replace(t, @"\b(?:a|an) (?=(?:min|hour|hr|day|week))", "1 ");
    }
    static readonly Regex Later = new(@"^(?:once )?(?:in|after) (\d{1,3}) ?(minutes?|mins?|hours?|hrs?|days?|weeks?)(?: from now)?$|^(\d{1,3}) ?(minutes?|mins?|hours?|hrs?|days?|weeks?) from now$"), Each = new(@"^(?:check |again )?(?:every|each) (?:(\d{1,3}) ?)?(minutes?|mins?|hours?|hrs?|days?|weeks?|mon(?:days?)?|tue(?:s(?:days?)?)?|wed(?:nesdays?)?|thu(?:rs(?:days?)?)?|fri(?:days?)?|sat(?:urdays?)?|sun(?:days?)?)\b(.*)$");
    static TimeSpan Long(int n, string unit) => unit[0] switch { 'm' => TimeSpan.FromMinutes(n), 'h' => TimeSpan.FromHours(n), 'd' => TimeSpan.FromDays(n), _ => TimeSpan.FromDays(7 * n) };
    static TimeSpan? Clock(string t) { var c = Regex.Match(t, @"\b(?:at |around )?(\d{1,2})(?::(\d\d))? ?(am|pm)?\s*$"); if (!c.Success) return Regex.IsMatch(t, @"\bnoon$") ? TimeSpan.FromHours(12) : null; int h = int.Parse(c.Groups[1].Value), m = c.Groups[2].Success ? int.Parse(c.Groups[2].Value) : 0; var a = c.Groups[3].Value; if (a.Length > 0 && h is < 1 or > 12 && a.Length > 0) return null; if (a == "pm" && h < 12) h += 12; if (a == "am" && h == 12) h = 0; return h > 23 || m > 59 ? null : new TimeSpan(h, m, 0); }
    static HashSet<DayOfWeek> On(string t) { var d = Days.Where(d => Regex.IsMatch(t, $@"\b{d[..3]}(?:{d[3..]})?s?\b")).Select(d => (DayOfWeek)Array.IndexOf(Days, d)).ToHashSet(); if (Regex.IsMatch(t, @"\bweekdays?\b|\bworking days?\b")) for (int i = 1; i < 6; i++) d.Add((DayOfWeek)i); return d; }
    /// <summary>It happens one time only: "in 1 hour", "tomorrow at 9", "on 2027-01-15 at 9".</summary>
    public static bool Once(string when) { var t = Say(when); return Later.IsMatch(t) || Regex.IsMatch(t, @"^(?:once |on )?(?:today|tonight|tomorrow|next [a-z]+day|\d{4}-\d\d-\d\d)\b"); }
    /// <summary>`last` is when it was due before: "every 3 days" counts from there. After a long time without the computer it goes on from now.</summary>
    public static DateTime? Next(string when, DateTime after, DateTime? last)
    {
        var t = Say(when); if (t.Length == 0) return null; if (Later.Match(t) is { Success: true } l) { if (last != null) return null; int n = int.Parse(l.Groups[1].Success ? l.Groups[1].Value : l.Groups[3].Value); return n == 0 ? null : after + Long(n, l.Groups[2].Success ? l.Groups[2].Value : l.Groups[4].Value); }
        if (Once(t)) { if (last != null || Clock(Regex.Replace(t, @"\d{4}-\d\d-\d\d", "")) is not { } c) return null; var day = Regex.Match(t, @"\d{4}-\d\d-\d\d") is { Success: true } iso ? DateTime.TryParseExact(iso.Value, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var p) ? p : (DateTime?)null : t.Contains("tomorrow") ? after.Date.AddDays(1) : Regex.Match(t, @"\bnext ([a-z]+day)\b") is { Success: true } nd ? Array.IndexOf(Days, nd.Groups[1].Value) is >= 0 and var k ? after.Date.AddDays(((k - (int)after.DayOfWeek + 6) % 7) + 1) : null : after.Date; return day + c is { } d && d > after ? d : null; }
        if (Each.Match(t) is { Success: true } e)
        {
            int n = e.Groups[1].Success ? int.Parse(e.Groups[1].Value) : 1; var unit = e.Groups[2].Value; if (unit.Length > 3) unit = unit[..3]; var rest = e.Groups[3].Value.Trim(); if (n == 0) return null;
            if (unit is "min" or "hou" or "hrs" or "hr")
            {
                var step = Long(n, unit); if (step < TimeSpan.FromMinutes(5)) return null; var w = Regex.Match(rest, @"(?:from|between) (.+?) (?:to|and|until|till|-) (\d{1,2}(?::\d\d)? ?(?:am|pm)?|noon)"); TimeSpan? a = null, b = null; if (w.Success) { a = Clock(w.Groups[1].Value); b = Clock(w.Groups[2].Value); if (a == null || b == null || b <= a) return null; } var days = On(w.Success ? rest.Remove(w.Index, w.Length) : rest); if (!w.Success && days.Count == 0 && rest.Length > 0) return null;
                bool Fits(DateTime d) => (days.Count == 0 || days.Contains(d.DayOfWeek)) && (a == null || d.TimeOfDay >= a && d.TimeOfDay <= b); var x = (last ?? after) + step; while (x <= after) x += step; for (int i = 0; i < 5000 && !Fits(x); i++) { if (a != null && (x.TimeOfDay > b || days.Count > 0 && !days.Contains(x.DayOfWeek))) x = x.Date.AddDays(1) + a.Value; else if (a != null && x.TimeOfDay < a) x = x.Date + a.Value; else x += step; } return Fits(x) ? x : null;
            }
            if (n > 1)
            {
                // "Every 3 days at 9", "every 2 weeks on monday at 9", "every other monday at 9".
                HashSet<DayOfWeek> on = new(); if (unit is not ("day" or "wee")) on = new() { (DayOfWeek)Array.FindIndex(Days, d => d.StartsWith(unit)) }; foreach (var d in On(rest)) on.Add(d); if (on.Count > 1 || unit == "day" && on.Count > 0) return null; var c = Clock(rest); if (c == null && rest.Length > 0) return null; int gap = unit == "day" ? n : 7 * n;
                if (last is { } z) { var y = z.Date.AddDays(gap) + (c ?? z.TimeOfDay); while (y <= after) y = y.AddDays(gap); return y; }
                if (c == null) return after.AddDays(gap); for (int i = 0; i < 8; i++) { var y = after.Date.AddDays(i) + c.Value; if (y > after && (on.Count == 0 || on.Contains(y.DayOfWeek))) return y; } return null;
            }
            if (unit == "wee" && On(rest).Count == 0) { var c = Clock(rest); if (c == null && rest.Length > 0) return null; if (last is { } z) { var y = z; while (y <= after) y = y.AddDays(7); return y; } return c == null ? after.AddDays(7) : after.Date + c > after ? after.Date + c : after.Date.AddDays(1) + c; }
        }
        return Fixed(t, after);
    }
    static DateTime? Fixed(string when, DateTime after)
    {
        var t = Regex.Replace(when.ToLowerInvariant(), @"[,.]", " ").Trim(); if (t.Length == 0) return null;
        var c = Regex.Match(t, @"\b(?:at |around )?(\d{1,2})(?::(\d\d))? ?(am|pm|a m|p m)?\s*$"); if (!c.Success && !t.Contains("noon")) return null;
        int h = c.Success ? int.Parse(c.Groups[1].Value) : 12, m = c.Success && c.Groups[2].Success ? int.Parse(c.Groups[2].Value) : 0; var ap = c.Success ? c.Groups[3].Value : "";
        if (ap.StartsWith("p") && h < 12) h += 12; if (ap.StartsWith("a") && h == 12) h = 0; if (h > 23 || m > 59) return null;
        var head = c.Success ? t[..c.Index] : t; var days = Days.Where(d => Regex.IsMatch(head, $@"\b{d[..3]}(?:{d[3..]})?s?\b")).Select(d => (DayOfWeek)Array.IndexOf(Days, d)).ToHashSet();
        if (Regex.IsMatch(head, @"\bweekdays?\b|\bworking days?\b")) for (int i = 1; i < 6; i++) days.Add((DayOfWeek)i);
        if (Regex.IsMatch(head, @"\b(?:every month|monthly)\b") && !Regex.IsMatch(head, @"\d(?:st|nd|rd|th)\b")) head += " 1st "; var month = Regex.Match(head, @"\b(\d{1,2})(?:st|nd|rd|th)\b"); int? on = month.Success ? int.Parse(month.Groups[1].Value) : null;
        if (days.Count == 0 && on == null && !Regex.IsMatch(head, @"\b(?:every ?day|daily|each day|every morning|every evening|every night|every month|monthly)\b")) return null;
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
    public string Run()
    {
        string end; try { Do(r.Steps); end = Said.Length > 0 ? Said : Did > 0 ? $"{r.Name}: {Did} done." : r.Name + " is done."; } catch (Ends e) { end = e.Message; }
        if (Look.Count > 0) end += $" {Look.Count} {(Look.Count == 1 ? "needs" : "need")} you."; if (Failed.Count > 0) end += $" {Failed.Count} did not work."; return end;
    }
    /// <summary>What the rules left for the user, and what did not work, each with why.</summary>
    public List<string> Look { get; } = new(); public List<string> Failed { get; } = new();
    sealed class Next : Exception { } sealed class Leave : Exception { }
    readonly Dictionary<string, List<Dictionary<string, string>>> tables = new(StringComparer.OrdinalIgnoreCase); string page = "";
    string? Value(string k) => vars.TryGetValue(k, out var x) ? x : k.IndexOf('.') is > 0 and var i && loose.Contains(k[..i]) ? "" : Times.Of(k, w.Now);
    /// <summary>What a decision did not say is just empty, such as {label.signature}.</summary>
    readonly HashSet<string> loose = new(StringComparer.OrdinalIgnoreCase);
    bool True(string t) { try { return Expr.True(t, Value, w.Now); } catch (Expr.Unclear e) { throw new Stuck(e.Message + "."); } }
    /// <summary>Its rows are the user's own list: here they are, and one after the other gets the name.</summary>
    void Set(string name, Dictionary<string, string> row) { foreach (var k in vars.Keys.Where(k => k.StartsWith(name + ".", StringComparison.OrdinalIgnoreCase)).ToList()) vars.Remove(k); foreach (var (k, v) in row) vars[name + "." + k] = v; }
    /// <summary>What stands in the row of a thing: under a heading, or found by a pattern.</summary>
    Dictionary<string, string> Fields(JsonObject? f, Thing t, List<Thing> all)
    {
        var o = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase); if (f == null) return o; var row = Row(t, all);
        foreach (var (k, v) in f)
        {
            var col = v is JsonObject c ? S(c, "column") : v?.ToString() ?? ""; var x = v is JsonObject && col.Length == 0 ? t.Name + " | " + row : Cell(t, col, all);
            if (v is JsonObject m && S(m, "match") is { Length: > 0 } re) { var g = Regex.Match(x, re, RegexOptions.IgnoreCase, TimeSpan.FromSeconds(1)); x = g.Success ? g.Groups.Count > 1 ? g.Groups[1].Value : g.Value : ""; } o[k] = x.Trim();
        }
        return o;
    }
    static string Cell(Thing t, string col, List<Thing> all)
    {
        var n = Low(col).TrimEnd(':', ' ', '*'); var h = all.Where(x => x.Y < t.Y && x.Kind is "column" or "text" or "cell" or "button" or "link" && x.Y < t.Y && Low(x.Name).TrimEnd(':', ' ', '*') == n).OrderByDescending(x => x.Y).FirstOrDefault() ?? throw new Stuck($"There is no column “{col}”.");
        var line = all.Where(x => !x.Secret && x.H < 200 && Math.Abs(x.Mid - t.Mid) < Math.Max(6, Math.Min(x.H, t.H) / 2) && (Math.Abs(x.Centre - h.Centre) < Math.Max(x.W, h.W) / 2 || Math.Abs(x.X - h.X) < 8)).ToList(); var b = line.OrderBy(x => Math.Abs(x.X - h.X) + (x.Kind is "text" or "cell" ? 0 : 1)).FirstOrDefault(); return b == null ? "" : b.Value.Length > 0 ? b.Value : b.Name;
    }

    void Keep() { if (!w.Dry) r.Save(); }
    string Fill(string t, bool regex = false) => Times.Holes.Replace(t, m => { var k = m.Groups[1].Value.Trim(); var v = Value(k) ?? throw new Stuck($"There is no value for {{{k}}}."); return regex ? Regex.Escape(v) : v; });

    void Do(JsonArray steps)
    {
        for (int i = 0; i < steps.Count; i++)
        {
            var s = (JsonObject)steps[i]!; w.Wait(0); if (++count > 20_000) throw new Stuck("This goes on forever.");
            try { One(s); }
            catch (Stuck e) when (!fixing && fixes < 3 && s["at"] != null && S(s, "do") is not ("if" or "while"))
            {
                fixes++; Log.Write($"routine: stuck at {s.ToJsonString()}: {e.Message}"); var other = w.Repair(r, s, e.Message);
                if (other == null || Routine.Check(other).Any(x => !x.Contains("is not known there") && !x.Contains("there is no item"))) throw;
                fixing = true; try { Do(other); } finally { fixing = false; }
                // It worked: that is how it is done from now on.
                steps.RemoveAt(i); for (int k = 0; k < other.Count; k++) steps.Insert(i + k, other[k]!.DeepClone()); i += other.Count - 1; r.Fixes++; Keep(); Log.Write("routine: learned a new way for that step");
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
    bool SignIn(List<Thing> all) { if (!all.Any(t => t.Secret && !t.Off)) return false; w.Forward(); if (w.Approve("", "Please sign in", "I never type passwords. When you are in, press Go on.", out _) != true) throw new Ends("Stopped, because nobody signed in."); return true; }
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
        if (always && risk is Rules.Send or Rules.Settings && always) { r.Allow.Add(key); Keep(); }
    }
    static bool Card(string t) { var d = Regex.Replace(t, "[ -]", ""); if (!Regex.IsMatch(d, @"^(?:4\d{15}|5[1-5]\d{14}|2[2-7]\d{14}|3[47]\d{13}|6\d{15})$")) return false; int s = 0; for (int i = 0; i < d.Length; i++) { int n = d[d.Length - 1 - i] - '0'; if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9; } s += n; } return s % 10 == 0; }
    readonly HashSet<string> picked = new(StringComparer.OrdinalIgnoreCase);
    string About() => string.Join(", ", items.Where(i => !picked.Contains(i.Key)).Select(i => i.Value.Key).TakeLast(2)) is { Length: > 0 } a ? a : w.Place();

    void One(JsonObject s)
    {
        JsonObject At(string k = "at") => (JsonObject)s[k]!; var d = S(s, "do");
        switch (d)
        {
            case "open": w.Show("Opening " + Fill(S(s, "app"))); w.Open(Fill(S(s, "app"))); w.Settle(); break;
            case "web": { var u = Fill(S(s, "url")); if (!Regex.IsMatch(u, "^https?://|^file:///")) throw new Stuck(u + " is no web address."); w.Show("Opening the page"); page = u; w.Web(u); w.Settle(); break; }
            case "click":
            {
                var t = Need(At()); if (t.Secret) throw new Stuck("That is a password box.");
                var risk = Rules.Risk(t.Name, t.Kind is "button" or "link" or "menu item", t.Kind is "check box" or "choice", w.App()); if (risk.Length == 0) risk = Rules.Claim(S(s, "risk"), t.Name);
                Allowed(risk, t.Name.Length > 0 ? t.Name : Tell(At()), About()); if (risk.Length > 0) w.Sure(risk); w.Press(t, S(s, "how") is "double" or "right" ? S(s, "how") : "left"); wrote = ""; w.Settle(); break;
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
                var k = Fill(S(s, "keys")).ToLowerInvariant(); if (k is "win+r" or "win+x" or "win+l" or "ctrl+shift+esc") throw new Stuck("Those keys are off limits.");
                var risk = Rules.Keys(k, w.App()); if (risk.Length == 0 && k == "enter" && Rules.EnterAsks(wrote, wrote.Length > 0, w.App())) risk = Rules.Send; if (risk == Rules.Delete && w.App() is not ("explorer" or "outlook" or "olk")) risk = "";
                if (k == "ctrl+enter" && w.App() is "winword" or "excel" && k == "ctrl+enter") risk = ""; Allowed(risk, "Press " + k, About()); w.Keys(k); if (k.Contains("enter")) wrote = ""; w.Settle(); break;
            }
            case "read":
            {
                var t = Need(At()); if (t.Secret) throw new Stuck("I never read password boxes."); var x = t.Value.Length > 0 ? t.Value : t.Name;
                if (S(s, "match") is { Length: > 0 } m) { var g = Regex.Match(x, m, RegexOptions.IgnoreCase); if (!g.Success) throw new Stuck($"{Tell(At())} says “{x}”, and that is not what I look for."); x = g.Groups.Count > 1 ? g.Groups[1].Value : g.Value; }
                vars[S(s, "as")] = x.Trim(); break;
            }
            case "set": if (S(s, "value") is { Length: > 0 } ex) { try { vars[S(s, "as")] = Expr.Text(ex, Value, w.Now); } catch (Expr.Unclear e) { throw new Stuck(e.Message + "."); } } else vars[S(s, "as")] = Fill(S(s, "text")); break;
            case "decide":
            {
                var g = Logic.Named(S(s, "logic")) ?? throw new Stuck($"There is no logic “{S(s, "logic")}”."); var given = new Dictionary<string, string>();
                // A column that this list does not have, such as the address without Amazon's role for it, is just not known.
                foreach (var x in (JsonObject)s["with"]!) { var t = x.Value?.ToString() ?? ""; if (Expr.Names(t).Any(n => n.IndexOf('.') is > 0 and var i && vars.ContainsKey(n[..i]) && Value(n) == null)) continue; given[x.Key] = Fill(t); } var z = g.Decide(given, w.Now); var a = S(s, "as");
                Set(a, z.Then); loose.Add(a); vars[a] = z.Action; vars[a + ".action"] = z.Action; vars[a + ".why"] = z.Why; Log.Write($"routine: {About()}: {z.Action}, rule {z.Rule + 1}: {z.Why}"); if (z.Action.Equals(Logic.Doubt, StringComparison.OrdinalIgnoreCase)) Look.Add($"{About()}: {z.Why}"); break;
            }
            case "case":
            {
                var v = Fill(S(s, "of")); var hit = ((JsonObject)s["cases"]!).FirstOrDefault(x => x.Key.Split(',').Any(k => k.Trim().Equals(v.Trim(), StringComparison.OrdinalIgnoreCase))); if (hit.Value is JsonArray l) Do(l); else if (s["else"] is JsonArray e) Do(e); else if (!v.Equals(Logic.Doubt, StringComparison.OrdinalIgnoreCase)) Look.Add($"{About()}: nothing is planned for “{v}”"); break;
            }
            case "map":
            {
                var x = Fill(S(s, "text")).Trim(); var t = Tables.Get(S(s, "table")); if (!t.Rows.TryGetValue(x, out var y)) { if (s["else"] is JsonValue el) y = Fill(el.ToString()); else { y = w.Ask($"What is “{x}” in {t.Name}?").Trim(); if (y.Length == 0) throw new Stuck($"“{x}” is not in the table {t.Name}."); if (w.Dry) { vars[S(s, "as")] = y; break; } t.Rows[x] = y; t.Save(); Log.Write($"routine: learned {x} = {y} for {t.Name}"); } }
                vars[S(s, "as")] = y; break;
            }
            case "pick":
            {
                var a = S(s, "as"); var best = S(s, "best"); var f = s["fields"] as JsonObject; var l = new List<(string Key, Dictionary<string, string> V)>(); var of = s["of"] as JsonObject; int all = 0;
                if (of != null) { List<(string Key, Thing T)> k = new(); List<Thing> see = new(); for (int ms = 0; ms < 25_000; ms += 400) { see = w.See(); k = Keys(of, see); if (k.Count > 0) break; w.Wait(400); } if (k.Count > 0) { w.Settle(); see = w.See(); k = Keys(of, see); } l = k.Select(x => (x.Key, Fields(f, x.T, see))).ToList(); } else l = (tables.GetValueOrDefault(Fill(S(s, "table"))) ?? throw new Stuck($"There is no list “{S(s, "table")}”.")).Select((x, i) => (i + "", x)).ToList();
                all = l.Count; var ok = new List<(string Key, Dictionary<string, string> V, IComparable By)>(); string no = "";
                foreach (var (key, v) in l)
                {
                    Set(a, v); vars[a] = key; try { if (S(s, "when") is { Length: > 0 } c && !Expr.True(c, Value, w.Now)) continue; if (best.Length == 0) { ok.Add((key, v, 0)); continue; } var b = v.GetValueOrDefault(best, ""); if (Expr.Num(b) is { } n) ok.Add((key, v, n)); else if (Expr.Date(b) is { } dt) ok.Add((key, v, dt)); else no = $"{best} of {key} is “{b}”"; } catch (Expr.Unclear e) { no = e.Message; }
                }
                if (no.Length > 0) Log.Write("routine: left out one: " + no); vars.Remove(a); if (ok.Select(o => o.By.GetType()).Distinct().Count() > 1) throw new Stuck($"I can't compare the {best} of these.");
                if (ok.Count == 0) { if (s["else"] is JsonArray e) { Do(e); break; } throw new Stuck(all == 0 ? "There is nothing to pick from." : $"None of the {all} fits{(no.Length > 0 ? ": " + no : "")}."); }
                var win = S(s, "order") == "highest" ? ok.OrderByDescending(o => o.By).First() : ok.OrderBy(o => o.By).First(); Set(a, win.V); vars[a] = win.Key; if (of != null) { items[a] = (of, win.Key); picked.Add(a); } Log.Write($"routine: picked {win.Key} of {all}{(best.Length > 0 ? $", {best} {win.By}" : "")}"); break;
            }
            case "loop": { var ts = Fill(S(s, "times")); int from = N(s, "from", 1), n = (int)(Expr.Num(ts) ?? throw new Stuck($"“{ts}” is no number.")); if (n > 5000) throw new Stuck("That is more than 5000 times."); for (int i = 0; i < n; i++) { if (S(s, "as").Length > 0) vars[S(s, "as")] = (from + i).ToString(); if (!Round((JsonArray)s["steps"]!)) break; } break; }
            case "next": throw new Next(); case "leave": throw new Leave();
            case "try": { for (int i = 1, most = Math.Clamp(N(s, "times", 1), 1, 20); ; i++) try { Do((JsonArray)s["steps"]!); break; } catch (Stuck e) { Log.Write($"routine: try {i}: {e.Message}"); vars["problem"] = e.Message; if (i < most) { w.Wait(N(s, "wait", 2) * 1000); continue; } if (s["else"] is JsonArray l) { Do(l); break; } throw; } break; }
            case "add": { var t = Fill(S(s, "to")); if (!tables.TryGetValue(t, out var l)) tables[t] = l = new(); l.Add(((JsonObject)s["row"]!).ToDictionary(x => x.Key, x => Fill(x.Value?.ToString() ?? ""))); break; }
            case "save": { var t = Fill(S(s, "rows")); var f = w.Save(Fill(S(s, "file")), tables.GetValueOrDefault(t) ?? new(), S(s, "add") == "true"); if (S(s, "as").Length > 0) vars[S(s, "as")] = f; Log.Write("routine: saved " + f); break; }
            case "file": { var f = w.Handle(S(s, "how"), Fill(S(s, "file")), Fill(S(s, "to"))); if (S(s, "as").Length > 0) vars[S(s, "as")] = f; break; }
            case "shop": { var l = w.Shop(Fill(S(s, "of")), Fill(S(s, "get")), (s["with"] as JsonObject)?.ToDictionary(x => x.Key, x => Fill(x.Value?.ToString() ?? "")) ?? new()); tables[S(s, "as")] = l; vars[S(s, "as")] = l.Count + ""; break; }
            case "upload": { var t = Need(At()); var f = w.Handle("path", Fill(S(s, "file")), ""); if (f.Length == 0) throw new Stuck($"There is no file {Fill(S(s, "file"))}."); w.Upload(t, f); w.Settle(); break; }
            case "check": if (!True(S(s, "when"))) throw new Stuck(Fill(S(s, "text"))); break;
            case "pause": w.Wait(Math.Clamp(N(s, "seconds", 2), 0, 600) * 1000); break;
            case "wait":
            {
                bool gone = S(s, "gone") == "true"; int most = Math.Clamp(N(s, "most", 60), 1, 3600);
                for (int ms = 0; Found(At(), w.See()).Count > 0 == gone; ms += 500) { if (ms >= most * 1000) throw new Stuck(gone ? $"{Tell(At())} does not go away." : $"{Tell(At())} does not come."); w.Wait(500); }
                break;
            }
            case "if":
            {
                bool yes; if (S(s, "when") is { Length: > 0 } c) yes = True(c); else if (s["at"] is JsonObject at) { bool gone = S(s, "gone") == "true"; yes = false; for (int ms = 0; ms <= N(s, "most", 2) * 1000; ms += 400) { if (Found(at, w.See()).Count > 0) { yes = true; break; } w.Wait(400); } if (gone) yes = !yes; }
                else { var v = Fill(S(s, "var")); if (vars.TryGetValue(v, out var x)) v = x; yes = Regex.IsMatch(v, S(s, "is"), RegexOptions.IgnoreCase); }
                if (yes) Do((JsonArray)s["steps"]!); else if (s["else"] is JsonArray e) Do(e); break;
            }
            case "while": { int n = 0; var c = S(s, "when"); while (c.Length > 0 ? True(c) : Found(At(), w.See()).Count > 0) { if (++n > 500) throw new Stuck("This goes on forever."); if (!Round((JsonArray)s["steps"]!)) break; w.Settle(); } break; }
            case "each": Each(s); break;
            case "rows":
            {
                var a = S(s, "as"); var rows = S(s, "table") is { Length: > 0 } tab ? (tables.GetValueOrDefault(Fill(tab)) ?? new()).ToList() : w.Rows(Fill(S(s, "file"))); int n = 0, most = N(s, "most", 100_000);
                foreach (var row in rows)
                {
                    var key = $"{Path.GetFileName(S(s, "file"))}: {string.Join(" | ", row.Values)}"; if (S(s, "once") == "true" && r.Done.Contains(key)) continue; if (n >= most) break;
                    Set(a, row); vars[a] = row.Values.FirstOrDefault() ?? ""; if (S(s, "when") is { Length: > 0 } only && !True(only)) continue;
                    w.Show($"{++n} of {Math.Min(most, rows.Count)}"); try { if (!Round((JsonArray)s["steps"]!)) break; } catch (Stuck e) when (S(s, "problem") == "skip") { Log.Write("routine: skips a row: " + e.Message); Failed.Add($"{vars[a]}: {e.Message}"); continue; } Did++; if (S(s, "once") == "true") { r.Done.Add(key); Keep(); }
                }
                break;
            }
            case "ask": { var x = w.Ask(Fill(S(s, "text"))); if (x.Trim().Length == 0) throw new Ends("I stopped, because I got no answer."); vars[S(s, "as")] = x.Trim(); break; }
            case "say": Said = Fill(S(s, "text")); w.Tell(Said); break;
            case "stop": throw new Ends(Fill(S(s, "text")));
        }
    }

    /// <summary>One round of a loop. False when it is to be left.</summary>
    bool Round(JsonArray l) { try { Do(l); return true; } catch (Next) { return true; } catch (Leave) { return false; } }

    void Each(JsonObject s)
    {
        var home = page; var fields = s["fields"] as JsonObject; var only = S(s, "when");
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
                if (s["next"] is JsonObject next && pages < 100 && Find(next, w.See(), Fill).FirstOrDefault(t => t.Enabled) is { } more) { pages++; w.Press(more, "left"); w.Settle(); w.Wait(600); if (S(s, "problem") == "skip") home = page; var again = Keys(of, w.See()).Where(x => !did.Contains(x.Key)).ToList(); if (again.Count == 0) break; first += again.Count; continue; }
                break;
            }
            var (key, t) = l[0]; var now = w.See(); t = Keys(of, now).FirstOrDefault(x => x.Key == key).T ?? t; did.Add(key); Set(a, Fields(fields, t, now)); items[a] = (of, key); vars[a] = key; vars[a + ".row"] = Row(t, now); if (only.Length > 0 && !True(only)) continue; w.Show($"{key}: {++n} of {Math.Max(first, n)}"); Log.Write($"routine: {n} of {Math.Max(first, n)}: {key}");
            bool on; try { on = Round((JsonArray)s["steps"]!); }
            catch (Stuck e) when (S(s, "problem") == "skip" && Failed.Count < 25)
            {
                Log.Write($"routine: skips {key}: {e.Message}"); Failed.Add($"{key}: {e.Message}"); if (Find(there, w.See(), Fill).Count == 0) { if (home.Length == 0) throw; w.Web(home); w.Settle(); } continue;
            }
            Did++; if (once) { r.Done.Add(r.Name + "/" + key); Keep(); } if (!on) break; w.Settle();
        }
        items.Remove(a);
    }
}
