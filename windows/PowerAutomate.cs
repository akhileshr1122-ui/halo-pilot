using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>
/// Reads steps that were copied in Power Automate for desktop (Ctrl+A, Ctrl+C in a flow gives them as text) and makes Halo's steps of them.
/// What it does not know stays in as a remark, and Claude can fill that in.
/// </summary>
public static class PowerAutomate
{
    public sealed record Made(JsonArray Steps, List<string> Open, int Lines);
    public static bool Is(string t) => Regex.IsMatch(t, @"(?m)^\s*(?:(?:WebAutomation|UIAutomation|Excel|File|Folder|Text|DateTime|MouseAndKeyboard|Display|Variables|System|Clipboard|Email|Outlook|Database|Pdf|Web|XML|Scripting|Workstation|WebRequests)\.\w+(?:\.\w+)*\b|LOOP (?:FOREACH|WHILE)\b|LOOP \w+ FROM\b|SET \w+ TO\b|FUNCTION \w+ GLOBAL|\*\*REGION)");

    sealed class Line { public string Head = "", Text = ""; public Dictionary<string, string> In = new(StringComparer.OrdinalIgnoreCase), Out = new(StringComparer.OrdinalIgnoreCase); }
    sealed class Flow
    {
        public readonly List<string> Lines; public int At; public readonly List<string> Open = new(); public int Count; readonly Dictionary<string, JsonObject> places; readonly Dictionary<string, List<string>> subs; readonly Stack<string> calls = new();
        /// <summary>What each name means here: a table that was read, a date, the item of a loop.</summary>
        readonly Dictionary<string, string> kind = new(StringComparer.OrdinalIgnoreCase), file = new(StringComparer.OrdinalIgnoreCase);
        public Flow(List<string> lines, Dictionary<string, JsonObject> places, Dictionary<string, List<string>> subs) { Lines = lines; this.places = places; this.subs = subs; }

        static JsonObject Do(string d, params (string K, JsonNode? V)[] x) { var o = new JsonObject { ["do"] = d }; foreach (var (k, v) in x) if (v != null) o[k] = v; return o; }
        JsonObject Unknown(string l) { l = l.Trim(); if (l.Length > 200) l = l[..200] + "…"; Open.Add(l); return Do("say", ("text", "TO DO: " + l.Replace('{', '(').Replace('}', ')'))); }

        /// <summary>A block, up to its END.</summary>
        public JsonArray Block(params string[] ends)
        {
            var l = new JsonArray();
            while (At < Lines.Count)
            {
                var t = Lines[At].Trim(); if (t.Length == 0 || Regex.IsMatch(t, @"^(?:#|@@|@SENSITIVE|\*\*(?:REGION|ENDREGION)|/\*|\*/|LABEL )")) { At++; continue; }
                if (ends.Any(e => t == e || t.StartsWith(e + " "))) return l; At++; Count++;
                Match m;
                if ((m = Regex.Match(t, @"^LOOP FOREACH (\S+) IN (.+)$")).Success)
                {
                    var name = Name(m.Groups[1].Value); var from = m.Groups[2].Value.Trim(); var list = Name(from); bool table = kind.GetValueOrDefault(list) == "table"; kind[name] = table ? "row" : "item"; var steps = Block("END"); At++;
                    if (table && file.TryGetValue(list, out var f)) l.Add((JsonNode)Do("rows", ("file", f), ("as", name), ("steps", steps))); else l.Add((JsonNode)Do("rows", ("table", list), ("as", name), ("steps", steps)));
                }
                else if ((m = Regex.Match(t, @"^LOOP WHILE (.+)$")).Success) { var c = Cond(m.Groups[1].Value); var steps = Block("END"); At++; l.Add((JsonNode)(c.At != null ? Do("while", ("at", c.At), ("steps", steps)) : Do("while", ("when", c.When), ("steps", steps)))); if (c.At == null && c.When == "always") Open.Add(t); }
                else if ((m = Regex.Match(t, @"^LOOP (\S+) FROM (.+?) TO (.+?) STEP (.+)$")).Success)
                {
                    var name = Name(m.Groups[1].Value); var a = Value(m.Groups[2].Value); var b = Value(m.Groups[3].Value); var by = m.Groups[4].Value.Trim(); kind[name] = "number"; var steps = Block("END"); At++; if (by != "1") Open.Add(t);
                    string times; if (int.TryParse(a, out var x) && int.TryParse(b, out var y)) times = Math.Max(0, y - x + 1).ToString(); else { l.Add((JsonNode)Do("set", ("as", name + "s"), ("value", $"{Say(m.Groups[3].Value)} - {Say(m.Groups[2].Value)} + 1"))); times = "{" + name + "s}"; }
                    var o = Do("loop", ("times", times), ("as", name), ("steps", steps)); if (int.TryParse(a, out x) && x != 1) o["from"] = x.ToString(); l.Add((JsonNode)o);
                }
                else if ((m = Regex.Match(t, @"^IF (.+?) THEN$")).Success) l.Add((JsonNode)If(m.Groups[1].Value));
                else if ((m = Regex.Match(t, @"^SWITCH (.+)$")).Success) l.Add((JsonNode)Switch(m.Groups[1].Value));
                else if ((m = Regex.Match(t, @"^SET (\S+) TO (.+)$")).Success) l.Add((JsonNode)Set(Name(m.Groups[1].Value), m.Groups[2].Value.Trim()));
                else if (t.StartsWith("BLOCK")) { bool all = false; while (At < Lines.Count && Regex.IsMatch(Lines[At].Trim(), "^(?:ON BLOCK ERROR|ON ERROR)")) { all = true; At++; while (At < Lines.Count && Lines[At].Trim() != "END") At++; At++; } var steps = Block("END"); At++; if (all) l.Add((JsonNode)Do("try", ("steps", steps), ("else", new JsonArray(Do("say", ("text", "One part did not work: {problem}")))))); else foreach (var s in steps.ToList()) { steps.Remove(s); l.Add(s); } }
                else if ((m = Regex.Match(t, @"^ON ERROR(?: REPEAT (\d+) TIMES WAIT (\d+))?")).Success)
                {
                    // It belongs to the step before it.
                    bool goes = false; while (At < Lines.Count && Lines[At].Trim() != "END") { if (Regex.IsMatch(Lines[At].Trim(), "^(?:NEXT ACTION|GOTO|CALL|SET)")) goes = true; At++; } At++;
                    if (l.Count > 0) { var last = l[^1]!; l.RemoveAt(l.Count - 1); var o = Do("try", ("steps", new JsonArray(last))); if (m.Groups[1].Success) { o["times"] = (int.Parse(m.Groups[1].Value) + 1).ToString(); o["wait"] = m.Groups[2].Value; } if (goes) o["else"] = new JsonArray(); l.Add((JsonNode)o); }
                }
                else if (t == "NEXT LOOP") l.Add((JsonNode)Do("next")); else if (t == "EXIT LOOP") l.Add((JsonNode)Do("leave")); else if (Regex.IsMatch(t, "^(?:EXIT|STOP)(?: |$)")) l.Add((JsonNode)Do("stop", ("text", "It ends here."))); else if (t == "EXIT FUNCTION") l.Add((JsonNode)Unknown(t));
                else if ((m = Regex.Match(t, @"^WAIT (\d+(?:\.\d+)?)$")).Success) l.Add((JsonNode)Do("pause", ("seconds", Math.Max(1, (int)Math.Ceiling(double.Parse(m.Groups[1].Value, System.Globalization.CultureInfo.InvariantCulture))).ToString())));
                else if ((m = Regex.Match(t, @"^WAIT \((.+)\)(?: FOR (\d+))?$")).Success || (m = Regex.Match(t, @"^WAIT ((?:Web|UI|File)\w*\..+?)(?: FOR (\d+))?$")).Success) l.Add((JsonNode)Until(m.Groups[1].Value, m.Groups[2].Value, t));
                else if ((m = Regex.Match(t, @"^CALL '?([^']+)'?$")).Success) { var n = m.Groups[1].Value.Trim(); if (subs.TryGetValue(n, out var body) && !calls.Contains(n) && calls.Count < 8) { calls.Push(n); var f = new Flow(body, places, subs); foreach (var kv in kind) f.kind[kv.Key] = kv.Value; foreach (var kv in file) f.file[kv.Key] = kv.Value; foreach (var c in calls) f.calls.Push(c); var x = f.Block(); foreach (var kv in f.kind) kind[kv.Key] = kv.Value; foreach (var kv in f.file) file[kv.Key] = kv.Value; Open.AddRange(f.Open); Count += f.Count; foreach (var s in x.ToList()) { x.Remove(s); l.Add(s); } calls.Pop(); } else l.Add((JsonNode)Unknown(t)); }
                else if (Regex.IsMatch(t, @"^\w+(?:\.\w+)+")) foreach (var s in Action(Parse(t))) l.Add((JsonNode)s);
                else l.Add((JsonNode)Unknown(t));
            }
            return l;
        }

        JsonObject If(string cond)
        {
            var c = Cond(cond); var steps = Block("ELSE IF", "ELSE", "END"); var o = c.At != null ? Do("if", ("at", c.At), ("steps", steps)) : Do("if", ("when", c.When), ("steps", steps)); if (c.Gone) o["gone"] = "true"; var t = At < Lines.Count ? Lines[At++].Trim() : "END";
            var m = Regex.Match(t, @"^ELSE IF (.+?) THEN$"); if (m.Success) o["else"] = new JsonArray(If(m.Groups[1].Value)); else if (t == "ELSE") { o["else"] = Block("END"); At++; } return o;
        }
        JsonObject Switch(string of)
        {
            var s = Say(of); Block("CASE", "DEFAULT", "END"); var l = new List<(string? When, JsonArray Do)>();
            while (At < Lines.Count) { var t = Lines[At++].Trim(); if (t == "END") break; if (t.StartsWith("DEFAULT")) { l.Add((null, Block("CASE", "DEFAULT", "END"))); continue; } var m = Regex.Match(t, @"^CASE\s*(.+)$"); if (!m.Success) continue; var c = m.Groups[1].Value.Trim(); if (Regex.IsMatch(c, @"^(?:=|<>|<=|>=|<|>)")) c = of + " " + c; else c = of + " = " + c; l.Add((Cond(c).When, Block("CASE", "DEFAULT", "END"))); }
            JsonArray rest = l.FirstOrDefault(x => x.When == null).Do ?? new(); foreach (var (w, d) in l.Where(x => x.When != null).Reverse()) rest = new JsonArray(Do("if", ("when", w), ("steps", d), ("else", rest.Count > 0 ? rest : null))); return rest.Count == 1 && rest[0] is JsonObject o ? (JsonObject)o.DeepClone() : Do("if", ("when", "always"), ("steps", rest));
        }

        // ---- Values

        static string Name(string s) { s = s.Trim().Trim('%').Trim('\''); s = Regex.Replace(s, @"[^\p{L}\p{N}_]", "_"); return s.Length > 0 && (char.IsLetter(s[0])) ? s : "v" + s; }
        /// <summary>'text', $'''text with %Name%''', Name, 5: as a text with {name}.</summary>
        public string Value(string v)
        {
            v = v.Trim(); var m = Regex.Match(v, @"^\$?'''(.*)'''$", RegexOptions.Singleline); if (!m.Success) m = Regex.Match(v, @"^\$?'(.*)'$", RegexOptions.Singleline);
            if (!m.Success) return Regex.IsMatch(v, @"^-?\d+(?:\.\d+)?$") ? v : Hole(v);
            var t = Regex.Replace(m.Groups[1].Value, @"\\(['""\\])", "$1").Replace("\\r\\n", "\n").Replace("\\n", "\n").Replace("\\t", "\t"); t = t.Replace("{", "(").Replace("}", ")"); return Regex.Replace(t, "%([^%]+)%", x => Hole(x.Groups[1].Value));
        }
        readonly Dictionary<string, string> dates = new(StringComparer.OrdinalIgnoreCase);
        string Hole(string e)
        {
            e = e.Trim(); var m = Regex.Match(e, @"^([\p{L}_][\w]*)((?:\[[^\]]+\]|\.\w+)*)$"); if (!m.Success) return "{" + Name(e) + "}"; var n = m.Groups[1].Value; var rest = m.Groups[2].Value; if (rest.Length == 0) return "{" + (dates.GetValueOrDefault(n) ?? Name(n)) + "}";
            var c = Regex.Match(rest, @"^\[\s*\$?'*([^'\]]+)'*\s*\]$"); if (c.Success) { var k = c.Groups[1].Value.Trim(); return kind.GetValueOrDefault(n) == "row" && int.TryParse(k, out var i) ? $"{{{Name(n)}.{Column(i)}}}" : $"{{{Name(n)}.{k}}}"; } return "{" + Name(n) + rest.Replace("[", ".").Replace("]", "").Replace("'", "") + "}";
        }
        /// <summary>Columns by number, when the sheet was read without its headings.</summary>
        static string Column(int i) => "#" + (i + 1);
        /// <summary>For conditions: values in braces, texts in quotes.</summary>
        string Say(string v)
        {
            v = v.Trim(); while (v.StartsWith('(') && v.EndsWith(')') && Matching(v)) v = v[1..^1].Trim(); if (Regex.IsMatch(v, @"^-?\d+(?:\.\d+)?$")) return v; if (v is "True" or "False") return v == "True" ? "yes" : "no";
            if (Regex.IsMatch(v, @"^\$?'")) { var t = Value(v); if (!t.Contains('{')) return "\"" + t.Replace("\"", "'") + "\""; var one = Regex.Match(t, @"^\{[^{}]+\}$"); if (one.Success) return t; return "join(" + string.Join(", ", Regex.Split(t, @"(\{[^{}]+\})").Where(p => p.Length > 0).Select(p => p[0] == '{' ? p : "\"" + p.Replace("\"", "'") + "\"")) + ")"; }
            var calc = Regex.Split(v, @"\s+([+\-*/])\s+"); if (calc.Length > 2) return string.Concat(calc.Select((p, i) => i % 2 == 1 ? $" {p} " : Say(p))); return Hole(v);
        }
        static bool Matching(string v) { int d = 0; for (int i = 0; i < v.Length; i++) { if (v[i] == '(') d++; else if (v[i] == ')' && --d == 0) return i == v.Length - 1; } return false; }
        static List<string> Cut(string t, string by) { var l = new List<string>(); int d = 0, from = 0; bool q = false; for (int i = 0; i < t.Length; i++) { if (t[i] == '\'' && (i == 0 || t[i - 1] != '\\')) q = !q; if (q) continue; if (t[i] == '(') d++; else if (t[i] == ')') d--; else if (d == 0 && i + by.Length <= t.Length && string.CompareOrdinal(t, i, by, 0, by.Length) == 0) { l.Add(t[from..i]); i += by.Length - 1; from = i + 1; } } l.Add(t[from..]); return l; }

        (string When, JsonObject? At, bool Gone) Cond(string t)
        {
            t = t.Trim(); while (t.StartsWith('(') && t.EndsWith(')') && Matching(t)) t = t[1..^1].Trim();
            foreach (var (word, op) in new[] { (" OR ", " or "), (" AND ", " and ") }) { var p = Cut(t, word); if (p.Count > 1) return (string.Join(op, p.Select(x => { var c = Cond(x); if (c.At != null) { Open.Add(x.Trim()); return "always"; } return p.Count > 1 && c.When.Contains(" or ") ? "(" + c.When + ")" : c.When; })), null, false); }
            if (t.StartsWith("NOT ")) { var c = Cond(t[4..]); return c.At != null ? (c.When, c.At, !c.Gone) : ("not (" + c.When + ")", null, false); }
            var f = Regex.Match(t, @"^(IsEmpty|IsNotEmpty|IsBlank|IsNotBlank|Contains|NotContains|StartsWith|NotStartsWith|EndsWith|NotEndsWith)\((.+)\)$");
            if (f.Success) { var a = Cut(f.Groups[2].Value, ","); var x = Say(a[0]); return (f.Groups[1].Value switch { "IsEmpty" or "IsBlank" => x + " is empty", "IsNotEmpty" or "IsNotBlank" => x + " is not empty", "Contains" => $"{x} contains {Say(a[1])}", "NotContains" => $"{x} does not contain {Say(a[1])}", "StartsWith" => $"{x} starts with {Say(a[1])}", "NotStartsWith" => $"{x} does not start with {Say(a[1])}", "EndsWith" => $"{x} ends with {Say(a[1])}", _ => $"{x} does not end with {Say(a[1])}" }, null, false); }
            if (Regex.IsMatch(t, @"^(?:WebAutomation|UIAutomation|File|Folder)\."))
            {
                var l = Parse(t); bool gone = Regex.IsMatch(l.Head, "Not|Disappear"); if (l.In.TryGetValue("Control", out var c) || l.In.TryGetValue("Element", out c) || l.In.TryGetValue("Window", out c) && l.Head.StartsWith("UI")) return ("", Place(c), gone);
                if (l.In.TryGetValue("Text", out var x)) return ("", new JsonObject { ["like"] = Regex.Escape(Value(x)).Replace(@"\{", "{").Replace("\\ ", " ") }, gone); Open.Add(t); return ("always", null, false);
            }
            foreach (var op in new[] { "<>", "<=", ">=", "=", "<", ">" }) { var p = Cut(t, " " + op + " "); if (p.Count == 2) return ($"{Say(p[0])} {op} {Say(p[1])}", null, false); }
            var w = Say(t); return (w + " is yes", null, false);
        }

        JsonObject Set(string n, string v)
        {
            v = v.Trim(); if (v.StartsWith('{') || v.StartsWith("[")) { kind[n] = "list"; return Unknown($"SET {n} TO {v}"); } if (kind.TryGetValue(Name(v), out var k)) { kind[n] = k; if (file.TryGetValue(Name(v), out var f)) file[n] = f; }
            bool sum = !Regex.IsMatch(v, @"^\$?'") && Regex.IsMatch(v, @"\s[+\-*/]\s") || Regex.IsMatch(v, @"^\$?'*%[^%]+\s*[+\-*/]\s*[^%]+%'*$"); if (sum) return Do("set", ("as", n), ("value", Say(Regex.Replace(Regex.Replace(v.Trim('$', '\''), "^%|%$", ""), @"\s*([+\-*/])\s*", " $1 ")))); return Do("set", ("as", n), ("text", Value(v)));
        }
        JsonObject Until(string c, string most, string all)
        {
            var l = Parse(c); if (c.StartsWith("File.")) return Do("file", ("how", "wait"), ("file", Value(l.In.GetValueOrDefault("File", l.In.GetValueOrDefault("Path", "")))));
            var x = Cond(c); if (x.At == null) { return x.When != "always" ? Do("while", ("when", "not (" + x.When + ")"), ("steps", new JsonArray(Do("pause", ("seconds", "2"))))) : Unknown(all); } var o = Do("wait", ("at", x.At)); if (x.Gone) o["gone"] = "true"; if (most.Length > 0) o["most"] = most; return o;
        }

        // ---- Things on the screen

        /// <summary>appmask['Web Page ...']['Button \'Submit\'']: with the selector that was copied along, and else by its name.</summary>
        JsonObject Place(string c)
        {
            var parts = Regex.Matches(c, @"\['((?:\\'|[^'])*)'\]").Select(m => m.Groups[1].Value.Replace("\\'", "'")).ToList(); if (parts.Count == 0) return Selector(Value(c), "", "");
            var key = string.Join("|", parts); if (places.TryGetValue(key, out var p)) return (JsonObject)p.DeepClone(); if (places.TryGetValue(parts[^1], out p)) return (JsonObject)p.DeepClone(); return ByName(parts[^1], "");
        }
        public static JsonObject ByName(string n, string type)
        {
            var m = Regex.Match(n, @"^(.*?)\s*'(.+)'\s*$"); var kind = Kind((m.Success ? m.Groups[1].Value : type.Length > 0 ? type : n) + ""); var name = m.Success ? m.Groups[2].Value.Trim() : ""; var o = new JsonObject(); if (kind.Length > 0) o["kind"] = kind;
            if (name.Length > 0) { if (name.EndsWith('…') || name.EndsWith("...")) o["like"] = "^" + Regex.Escape(name.TrimEnd('…', '.')).Replace("\\ ", " "); else if (kind == "text box") o["near"] = name; else o["name"] = name; } else if (kind.Length == 0) o["name"] = n; else o["nth"] = "1"; return o;
        }
        static string Kind(string t) => t.Trim().ToLowerInvariant() switch { "button" or "input button" or "submit" => "button", "anchor" or "a" or "link" or "hyperlink" => "link", "input text" or "inputtext" or "input" or "textarea" or "text area" or "edit" or "input password" or "email" or "search" => "text box", "input checkbox" or "checkbox" or "check box" => "check box", "input radio" or "radio" or "radio button" => "choice", "select" or "combobox" or "combo box" or "drop-down" => "drop-down", "tab item" or "tab" => "tab", "menu item" => "menu item", "list item" => "list item", "span" or "div" or "label" or "h1" or "h2" or "h3" or "p" or "text" or "td" => "text", _ => "" };
        /// <summary>A CSS-like selector, as Power Automate writes them.</summary>
        public static JsonObject Selector(string s, string name, string type)
        {
            var last = Regex.Split(s, @"\s+>\s+|\s+(?=[\w*]*\[)").Last().Trim(); var tag = Regex.Match(last, @"^[\w:-]+").Value; string A(string a) => Regex.Match(last, $@"\[{a}[*^$]?=""((?:\\""|[^""])*)""\]", RegexOptions.IgnoreCase).Groups[1].Value.Replace("\\\"", "\""); var o = ByName(name, type); if (Kind(tag.Replace("a", tag == "a" ? "a" : "a")) is { Length: > 0 } k && !o.ContainsKey("kind")) o["kind"] = k;
            var text = A("Text"); if (text.Length == 0) text = Regex.Match(last, @":(?:contains|text)\(""((?:\\""|[^""])*)""\)").Groups[1].Value.Replace("\\\"", "\""); if (text.Length == 0) text = A("Name") is { Length: > 0 } n && !Regex.IsMatch(tag, "^(?:input|select|textarea|a|button|div|span)$") ? n : ""; if (text.Length == 0) text = A("aria-label"); if (text.Length == 0) text = A("title"); var id = A("Id"); if (id.Length == 0) id = Regex.Match(last, @"#([\w-]+)").Groups[1].Value;
            bool good = id.Length > 0 && !Regex.IsMatch(id, @"\d{3,}|^:|[0-9a-f]{8}"); if (text.Length > 0 && text.Length < 120) { o.Remove("near"); o.Remove("nth"); o.Remove("like"); o["name"] = text.Trim(); } else if (good) { o.Remove("near"); o.Remove("name"); o.Remove("nth"); o.Remove("like"); o["id"] = id; }
            else if (A("placeholder") is { Length: > 0 } ph) { o.Remove("nth"); o.Remove("near"); o["name"] = ph; } var eq = Regex.Match(last, @":eq\((\d+)\)"); if (o.Count == (o.ContainsKey("kind") ? 1 : 0) && eq.Success) o["nth"] = (int.Parse(eq.Groups[1].Value) + 1).ToString(); if (o.Count == 0) o["name"] = name.Length > 0 ? name : last; return o;
        }

        // ---- The actions

        static readonly Dictionary<string, string> Keys = new(StringComparer.OrdinalIgnoreCase) { ["Return"] = "enter", ["Enter"] = "enter", ["Tab"] = "tab", ["Escape"] = "esc", ["Back"] = "backspace", ["Delete"] = "delete", ["Space"] = "space", ["Up"] = "up", ["Down"] = "down", ["Left"] = "left", ["Right"] = "right", ["Home"] = "home", ["End"] = "end", ["PageUp"] = "pageup", ["PageDown"] = "pagedown", ["Next"] = "pagedown", ["Prior"] = "pageup" };
        IEnumerable<JsonObject> Action(Line l)
        {
            string I(string k) => l.In.TryGetValue(k, out var v) ? Value(v) : ""; string O(params string[] k) { foreach (var x in k) if (l.Out.TryGetValue(x, out var v)) return Name(v); return l.Out.Count > 0 ? Name(l.Out.Values.First()) : "value"; }
            JsonObject At() => Place(l.In.GetValueOrDefault("Control") ?? l.In.GetValueOrDefault("Element") ?? l.In.GetValueOrDefault("TextBox") ?? l.In.GetValueOrDefault("Button") ?? l.In.GetValueOrDefault("Checkbox") ?? l.In.GetValueOrDefault("DropDownList") ?? l.In.GetValueOrDefault("RadioButton") ?? l.In.GetValueOrDefault("Tab") ?? "''"); var h = l.Head;
            if (Regex.IsMatch(h, @"^WebAutomation\.(?:LaunchEdge|LaunchChrome|LaunchFirefox|LaunchInternetExplorer)\.(?:Attach|Launch)")) { var u = I("Url").Length > 0 ? I("Url") : I("TabUrl"); if (u.Length == 0) yield return Unknown(l.Text); else yield return Do("web", ("url", Regex.IsMatch(u, @"^(?:https?:|\{)") ? u : "https://" + u)); }
            else if (h.StartsWith("WebAutomation.GoToWebPage.GoToWebPage")) { var u = I("Url"); yield return u.Length == 0 ? Unknown(l.Text) : Do("web", ("url", Regex.IsMatch(u, @"^(?:https?:|\{)") ? u : "https://" + u)); } else if (h.StartsWith("WebAutomation.GoToWebPage.")) yield return Do("keys", ("keys", h.Contains("Back") ? "alt+left" : h.Contains("Forward") ? "alt+right" : "f5")); else if (h.StartsWith("WebAutomation.CreateNewTab")) yield return Do("web", ("url", I("Url").Length > 0 ? I("Url") : "https://www.google.com"));
            else if (h.StartsWith("WebAutomation.CloseWebBrowser")) yield break;
            else if (Regex.IsMatch(h, @"^(?:WebAutomation\.(?:Click|PressButton|ClickDownloadLink)|UIAutomation\.(?:Click|PressButton|SelectTab|SelectMenuOption))\b")) { var o = Do("click", ("at", At())); if (l.Text.Contains("DoubleClick")) o["how"] = "double"; if (l.Text.Contains("RightClick")) o["how"] = "right"; yield return o; }
            else if (Regex.IsMatch(h, @"PopulateTextField|PopulateText\b|FillTextField")) { if (Regex.IsMatch(l.Text, "(?i)password|SecureText")) { yield return Unknown("Password box: you type it yourself. " + Regex.Match(l.Text, @"appmask\S+").Value); yield break; } var o = Do("type", ("at", At()), ("text", I("Text").Length > 0 ? I("Text") : I("TextToFillIn"))); if (l.Text.Contains("Mode.Append")) o["add"] = "true"; yield return o; }
            else if (Regex.IsMatch(h, "SetCheckbox")) yield return Do("tick", ("at", At()), ("on", l.Text.Contains(".Unchecked") ? "false" : "true")); else if (Regex.IsMatch(h, "SelectRadioButton")) yield return Do("click", ("at", At()));
            else if (Regex.IsMatch(h, "SetDropDownListValue|SetDropDown|SelectDropDown")) { var x = I("OptionNames").Length > 0 ? I("OptionNames") : I("Option").Length > 0 ? I("Option") : I("Options"); yield return x.Length == 0 || h.Contains("ByIndex") ? Unknown(l.Text) : Do("choose", ("at", At()), ("option", x)); }
            else if (Regex.IsMatch(h, @"GetDetailsOfElement|GetElementDetails|GetDetailsOfTheUIElement|ExtractData\.ExtractSingleValue|GetSelectedText|ExtractSingleValue")) { var a = O("AttributeValue", "ExtractedData"); kind[a] = "text"; yield return l.In.ContainsKey("Control") || l.In.ContainsKey("Element") ? Do("read", ("at", At()), ("as", a)) : Unknown(l.Text); }
            else if (Regex.IsMatch(h, @"^WebAutomation\.ExtractData")) { kind[O("ExtractedData")] = "table"; yield return Unknown(l.Text); }
            else if (Regex.IsMatch(h, @"^WebAutomation\.(?:FocusTextField|HoverOverElement|Focus)|^UIAutomation\.(?:FocusTextField|HoverMouse|Windows\.(?:Focus|SetWindowState|Resize|Move))|^MouseAndKeyboard\.(?:MoveMouse|SetKeyState)")) yield break;
            else if (h.StartsWith("MouseAndKeyboard.SendKeys"))
            {
                var t = I("TextToSend"); var rest = t; while (rest.Length > 0) { var m = Regex.Match(rest, @"^(?:\((?:Control|LControlKey|Ctrl)\)|\((?:Shift|LShiftKey)\)|\((?:Alt|LMenu)\))+(?:\(+([^()]+)\)+|(.))", RegexOptions.IgnoreCase); if (m.Success) { var mods = (Regex.IsMatch(m.Value, "(?i)\\((?:control|lcontrolkey|ctrl)\\)") ? "ctrl+" : "") + (Regex.IsMatch(m.Value, "(?i)\\((?:alt|lmenu)\\)") ? "alt+" : "") + (Regex.IsMatch(m.Value, "(?i)\\((?:shift|lshiftkey)\\)") ? "shift+" : ""); var k = m.Groups[1].Success ? Keys.GetValueOrDefault(m.Groups[1].Value, m.Groups[1].Value.ToLowerInvariant()) : m.Groups[2].Value.ToLowerInvariant(); yield return Do("keys", ("keys", mods + k)); rest = rest[m.Length..]; continue; } m = Regex.Match(rest, @"^\((\w+)\)"); if (m.Success && (Keys.ContainsKey(m.Groups[1].Value) || Regex.IsMatch(m.Groups[1].Value, "^[Ff]\\d+$"))) { yield return Do("keys", ("keys", Keys.GetValueOrDefault(m.Groups[1].Value, m.Groups[1].Value.ToLowerInvariant()))); rest = rest[m.Length..]; continue; } yield return Unknown(l.Text); break; }
            }
            else if (Regex.IsMatch(h, @"^Excel\.(?:LaunchExcel|Launch)\.LaunchAndOpen")) { sheet[O("Instance")] = I("Path"); yield break; } else if (Regex.IsMatch(h, @"^Excel\.(?:Attach|LaunchExcel|Launch|SetActiveWorksheet|SetActiveWorkSheet|ActivateWorksheet|GetFirstFreeRow|GetFreeRow|CloseExcel|Close|GetAllWorksheets)")) { if (Regex.IsMatch(h, "SetActive|Activate")) Open.Add("Halo reads the first sheet of a file: " + l.Text); yield break; }
            else if (Regex.IsMatch(h, @"^Excel\.ReadFromExcel\.(?:ReadCells|ReadAllCells|Read)")) { var a = O("RangeValue"); kind[a] = "table"; file[a] = sheet.GetValueOrDefault(Name(l.In.GetValueOrDefault("Instance", "")), sheet.Values.FirstOrDefault() ?? "orders.xlsx"); if (l.Text.Contains("FirstLineIsHeader: False")) Open.Add("Halo needs headings in the first row of " + file[a]); yield break; }
            else if (Regex.IsMatch(h, @"^File\.ReadFromCSVFile|^File\.ReadCSV")) { var a = O("CSVTable"); kind[a] = "table"; file[a] = I("CSVFile"); yield break; } else if (Regex.IsMatch(h, @"^File\.WriteToCSVFile|^File\.WriteCSV")) yield return Do("save", ("rows", Name(l.In.GetValueOrDefault("VariableToWrite", "rows"))), ("file", I("CSVFile")));
            else if (Regex.IsMatch(h, @"^File\.(?:Copy|Move)")) yield return Do("file", ("how", h.Contains("Copy") ? "copy" : "move"), ("file", I("Files").Length > 0 ? I("Files") : I("File")), ("to", I("Destination"))); else if (h.StartsWith("File.RenameFiles")) yield return I("NewName").Length > 0 ? Do("file", ("how", "move"), ("file", I("Files")), ("to", I("NewName"))) : Unknown(l.Text);
            else if (Regex.IsMatch(h, @"^DateTime\.GetCurrentDateTime")) { var a = O("CurrentDateTime"); kind[a] = "date"; dates[a] = "today"; yield return Do("set", ("as", a), ("value", h.Contains("Date") && l.Text.Contains("DateTimeFormat.DateOnly") ? "today" : "now")); dates.Remove(a); }
            else if (h.StartsWith("DateTime.Add")) { var a = O("ResultedDate"); kind[a] = "date"; var u = Regex.Match(l.Text, @"TimeUnit\.(\w+)").Groups[1].Value.ToLowerInvariant(); yield return Do("set", ("as", a), ("value", $"{Say(l.In.GetValueOrDefault("DateTime", "now"))} + {Say(l.In.GetValueOrDefault("TimeToAdd", "0"))} {(u.Length > 0 ? u : "days")}".Replace("+ -", "- "))); }
            else if (h.StartsWith("DateTime.Subtract")) yield return Do("set", ("as", O("TimeDifference")), ("value", $"days({Say(l.In.GetValueOrDefault("ToDate", "today"))}, {Say(l.In.GetValueOrDefault("FromDate", "today"))})"));
            else if (Regex.IsMatch(h, @"^Text\.ConvertDateTimeToText")) yield return Do("set", ("as", O("Result", "FormattedDateTime")), ("value", $"text({Say(l.In.GetValueOrDefault("DateTime", "now"))}, \"{(I("CustomFormat").Length > 0 ? I("CustomFormat") : "yyyy-MM-dd")}\")")); else if (Regex.IsMatch(h, @"^Text\.ConvertTextToDateTime")) yield return Do("set", ("as", O("DateTime")), ("value", $"date({Say(l.In.GetValueOrDefault("Text", "''"))})")); else if (Regex.IsMatch(h, @"^Text\.(?:ConvertTextToNumber|ToNumber)")) yield return Do("set", ("as", O("Number")), ("value", $"number({Say(l.In.GetValueOrDefault("Text", "''"))})")); else if (Regex.IsMatch(h, @"^Text\.ConvertNumberToText")) yield return Do("set", ("as", O("FormattedNumber")), ("value", $"text({Say(l.In.GetValueOrDefault("Number", "0"))}, \"{new string('0', 1)}{(int.TryParse(I("DecimalPlaces"), out var dp) && dp > 0 ? "." + new string('0', dp) : "")}\")"));
            else if (h.StartsWith("Text.Replace")) yield return l.Text.Contains("IsRegEx: True") ? Unknown(l.Text) : Do("set", ("as", O("Result", "Replaced")), ("value", $"replace({Say(l.In.GetValueOrDefault("Text", "''"))}, {Say(l.In.GetValueOrDefault("TextToFind", "''"))}, {Say(l.In.GetValueOrDefault("ReplaceWith", l.In.GetValueOrDefault("ReplacementText", "''")))})")); else if (h.StartsWith("Text.Trim")) yield return Do("set", ("as", O("TrimmedText")), ("value", $"trim({Say(l.In.GetValueOrDefault("Text", "''"))})")); else if (Regex.IsMatch(h, @"^Text\.(?:ChangeCase|ChangeTextCase)")) yield return Do("set", ("as", O("Result", "TextWithNewCase")), ("value", $"{(l.Text.Contains("Lower") ? "lower" : "upper")}({Say(l.In.GetValueOrDefault("Text", "''"))})"));
            else if (Regex.IsMatch(h, @"^Text\.GetSubtext")) { var x = Say(l.In.GetValueOrDefault("Text", "''")); var from = l.In.GetValueOrDefault("CharacterPosition", "0"); yield return Do("set", ("as", O("Subtext")), ("value", $"mid({x}, {Say(from)} + 1, {Say(l.In.GetValueOrDefault("NumberOfChars", "1000"))})")); }
            else if (Regex.IsMatch(h, @"^Text\.ParseText|^Text\.Parse")) yield return l.Text.Contains("IsRegEx: True") || l.Text.Contains("RegexParse") ? Do("set", ("as", O("Match")), ("value", $"find({Say(l.In.GetValueOrDefault("Text", "''"))}, {Say(l.In.GetValueOrDefault("TextToFind", "''"))})")) : Unknown(l.Text);
            else if (Regex.IsMatch(h, @"^Variables\.(?:IncreaseVariable|DecreaseVariable)")) { var a = Name(l.In.GetValueOrDefault("Value", "")); yield return Do("set", ("as", a), ("value", $"{{{a}}} {(h.Contains("Inc") ? "+" : "-")} {Say(l.In.GetValueOrDefault("IncrementValue", l.In.GetValueOrDefault("DecrementValue", "1")))}")); } else if (h.StartsWith("Variables.TruncateNumber")) yield return Do("set", ("as", O("Result")), ("value", $"{(l.Text.Contains("RoundNumber") ? "round" : "down")}({Say(l.In.GetValueOrDefault("Number", "0"))})"));
            else if (Regex.IsMatch(h, @"^Variables\.(?:CreateNewList|CreateNewDatatable|CreateDataTable)")) { kind[O("List", "DataTable")] = "table"; yield break; } else if (Regex.IsMatch(h, @"^Variables\.(?:AddItemToList)")) yield return Do("add", ("to", Name(l.In.GetValueOrDefault("List", "list"))), ("row", new JsonObject { ["Item"] = I("Item") }));
            else if (Regex.IsMatch(h, @"^Display\.ShowMessageDialog|^Display\.ShowMessage")) yield return Do("say", ("text", I("Message"))); else if (Regex.IsMatch(h, @"^Display\.InputDialog")) yield return Do("ask", ("text", I("Message").Length > 0 ? I("Message") : I("Title")), ("as", O("UserInput"))); else if (Regex.IsMatch(h, @"^Display\.Select(?:File|Folder)")) yield return Do("ask", ("text", (I("Title").Length > 0 ? I("Title") : "Which file?") + " (the whole path)"), ("as", O("SelectedFile", "SelectedFolder")));
            else if (h.StartsWith("Clipboard.GetText")) yield return Unknown(l.Text); else if (h.StartsWith("Clipboard.SetText")) { clip = I("Text"); yield return Do("set", ("as", "clipboard"), ("text", clip)); }
            else if (h.StartsWith("System.RunApplication")) { var p = I("ApplicationPath"); yield return Do("open", ("app", Path.GetFileNameWithoutExtension(p.Split('\\').Last()))); }
            else yield return Unknown(l.Text);
        }
        readonly Dictionary<string, string> sheet = new(StringComparer.OrdinalIgnoreCase); string clip = "";
    }

    /// <summary>"Name.Of.Action Param: value Other: value Result=> Name".</summary>
    static Line Parse(string t)
    {
        var l = new Line { Text = t }; var m = Regex.Match(t, @"^[\w.]+"); l.Head = m.Value; int i = m.Length; string? key = null; bool gives = false; int from = 0; bool q = false; int deep = 0;
        void End(int to) { if (key != null) (gives ? l.Out : l.In)[key] = t[from..to].Trim(); }
        for (; i < t.Length; i++)
        {
            if (string.CompareOrdinal(t, i, "'''", 0, 3) == 0) { int e = t.IndexOf("'''", i + 3, StringComparison.Ordinal); while (e >= 0 && t[e - 1] == '\\' && e > i + 3) e = t.IndexOf("'''", e + 1, StringComparison.Ordinal); if (e >= 0) { i = e + 2; continue; } }
            if (t[i] == '\'' && t[i - 1] != '\\') q = !q; if (q) continue; if (t[i] is '[' or '(' or '{') deep++; else if (t[i] is ']' or ')' or '}') deep--; if (deep > 0 || t[i] != ' ') continue;
            var k = Regex.Match(t[(i + 1)..], @"^(\w+)(: |=> ?)"); if (!k.Success) continue; End(i); key = k.Groups[1].Value; gives = k.Groups[2].Value.StartsWith("="); from = i + 1 + k.Length; i = from - 1;
        }
        End(t.Length); return l;
    }

    public static Made Read(string text)
    {
        text = text.Replace("\r\n", "\n"); var places = new Dictionary<string, JsonObject>(); var at = Regex.Match(text, @"(?m)^# ?\[ControlRepository\]"); string flow = at.Success ? text[..at.Index] : text; if (at.Success) Repository(text[at.Index..], places);
        // A text can go over several lines.
        var lines = new List<string>(); string? open = null; foreach (var x in flow.Split('\n')) { var l = open == null ? x : open + "\n" + x; if (Regex.Matches(l, "'''").Count % 2 == 1) { open = l; continue; } open = null; lines.Add(l); } if (open != null) lines.AddRange(open.Split('\n'));
        var subs = new Dictionary<string, List<string>>(StringComparer.OrdinalIgnoreCase); var main = new List<string>(); List<string>? into = null; foreach (var l in lines) { var m = Regex.Match(l.Trim(), @"^FUNCTION '?([^']+?)'?(?: GLOBAL| LOCAL)?$"); if (m.Success) { into = subs[m.Groups[1].Value.Trim()] = new(); if (m.Groups[1].Value.Trim() is "Main_copy" or "Main") into = main; continue; } if (l.Trim() == "END FUNCTION") { into = null; continue; } (into ?? main).Add(l); }
        if (main.All(l => l.Trim().Length == 0) && subs.Count > 0) main = subs.Values.First(); var f = new Flow(main, places, subs); var steps = f.Block(); while (f.At < main.Count) { f.At++; foreach (var s in f.Block().ToList()) { s!.Parent!.AsArray().Remove(s); steps.Add(s); } } return new Made(steps, f.Open.Distinct().ToList(), f.Count);
    }
    /// <summary>The things on the screen come along as a list with their selectors.</summary>
    static void Repository(string t, Dictionary<string, JsonObject> places)
    {
        try
        {
            int a = t.IndexOf('{'), b = t.LastIndexOf('}'); if (a < 0 || b < a) return; var root = JsonNode.Parse(t[a..(b + 1)]); foreach (var s in root?["ControlRepositorySymbols"] as JsonArray ?? new()) { var rep = s?["Repository"]; var o = rep is JsonValue v ? JsonNode.Parse(v.ToString()) : rep; foreach (var screen in o?["Screens"] as JsonArray ?? new()) foreach (var c in screen?["Controls"] as JsonArray ?? new()) { var n = c?["Name"]?.ToString() ?? ""; var type = c?["ElementTypeName"]?.ToString() ?? ""; var x = (c?["Selectors"] as JsonArray)?.FirstOrDefault(); var css = x?["CustomSelector"]?.ToString() ?? ""; if (css.Length == 0 && (x?["Elements"] as JsonArray)?.LastOrDefault(e => e?["Ignore"]?.ToString() != "true") is { } e1) css = (e1["Tag"]?.ToString() ?? "") + string.Concat((e1["Attributes"] as JsonArray ?? new()).Where(q => q?["Ignore"]?.ToString() != "true" && (q?["Value"]?.ToString() ?? "").Length > 0).Select(q => $"[{q!["Name"]}=\"{q["Value"]}\"]")); var p = css.Length > 0 ? Flow.Selector(css, n, type) : Flow.ByName(n, type); places.TryAdd($"{screen?["Name"]}|{n}", p); places.TryAdd(n, p); } }
        }
        catch (JsonException e) { Log.Write("power automate: the list of elements can't be read: " + e.Message); }
    }
}
