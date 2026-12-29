using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>
/// Conditions and sums as people write them: {status} is "Unshipped" and {ship by} is on or before today + 1 business day.
/// Nothing here can do anything but compare and compute.
/// </summary>
public sealed class Expr
{
    /// <summary>A rule cannot be answered with what is there, such as a total that is not a number.</summary>
    public class Unclear : Exception { public Unclear(string m) : base(m) { } }
    /// <summary>It is about something that is not given at all here.</summary>
    public sealed class Missing : Unclear { public Missing(string m) : base(m) { } }
    static readonly object Unknown = new();
    sealed record Tok(char T, string S);
    static readonly Regex Split = new("""\G\s*(?:\{(?<v>[^{}]+)\}|"(?<q>[^"]*)"|“(?<q>[^”]*)”|'(?<q>[^']*)'|(?<d>\d{4}-\d\d?-\d\d?(?:[T ]\d\d?:\d\d(?::\d\d)?)?|\d\d?/\d\d?/\d{4})|(?<n>[$€£]?\d+(?:\.\d+)?%?)|(?<o><=|>=|<>|!=|==|[=<>+\-*/(),])|(?<w>[\p{L}_][\p{L}\p{N}_']*))""", RegexOptions.CultureInvariant);
    static readonly string[] Ops = { "is not one of", "is one of", "is not empty", "is empty", "is not a po box", "is a po box", "is not a weekend", "is a weekend", "is not a number", "is a number", "is not a date", "is a date", "is on or before", "is on or after", "is before", "is after", "is at least", "is at most", "is more than", "is less than", "is over", "is under", "is not", "is", "does not contain", "contains", "does not start with", "starts with", "does not end with", "ends with", "does not match", "matches" };
    readonly List<Tok> l = new(); int at; readonly Func<string, string?> look; readonly DateTime now; readonly bool dry;
    /// <summary>Every name in braces that is used.</summary>
    public static List<string> Names(string t) => Regex.Matches(t, @"\{([^{}]+)\}").Select(m => m.Groups[1].Value.Trim()).Distinct(StringComparer.OrdinalIgnoreCase).ToList();

    Expr(string t, Func<string, string?> look, DateTime now, bool dry)
    {
        this.look = look; this.now = now; this.dry = dry; int i = 0; t = t.TrimEnd();
        while (i < t.Length)
        {
            var m = Split.Match(t, i); if (!m.Success) throw new FormatException($"I don't understand “{Cut(t[i..])}”."); i = m.Index + m.Length;
            foreach (var g in new[] { "v", "q", "d", "n", "o", "w" }) if (m.Groups[g].Success) { l.Add(new Tok(g[0], g == "q" ? m.Groups[g].Value : m.Groups[g].Value.Trim())); break; }
        }
        if (l.Count == 0) throw new FormatException("There is nothing here.");
    }
    static string Cut(string s) => s.Length > 40 ? s[..40] + "…" : s;

    public static bool True(string t, Func<string, string?> look, DateTime now) => Sure(Whole(t, look, now, false), t);
    public static string Text(string t, Func<string, string?> look, DateTime now) => Show(Whole(t, look, now, false));
    /// <summary>"" when it makes sense, else what is wrong.</summary>
    public static string Wrong(string t) { try { Whole(t, _ => "", new DateTime(2026, 1, 5), true); return ""; } catch (FormatException e) { return e.Message; } }
    static object? Whole(string t, Func<string, string?> look, DateTime now, bool dry) { var e = new Expr(t, look, now, dry); var v = e.Or(); if (e.at < e.l.Count) throw new FormatException($"I don't understand “{e.l[e.at].S}” there."); if (v == Unknown) throw new Missing($"There is no {{{e.lacks}}}"); return v; }

    bool Word(string w) { if (at < l.Count && l[at].T == 'w' && l[at].S.Equals(w, StringComparison.OrdinalIgnoreCase)) { at++; return true; } return false; }
    bool Sign(string s) { if (at < l.Count && l[at].T == 'o' && l[at].S == s) { at++; return true; } return false; }
    static bool Sure(object? v, string what) => v switch { bool b => b, _ => Yes(Show(v)) ?? throw new Unclear($"“{Cut(what)}” is neither yes nor no: “{Show(v)}”") };
    /// <summary>All parts are looked at, so that a mistake never hides behind the first answer. But what is decided already needs no unclear part.</summary>
    object? Or() { var a = And(); while (Word("or")) { a = Both(a, And, true); } return a; }
    object? And() { var a = Not(); while (Word("and")) { a = Both(a, Not, false); } return a; }
    object? Both(object? a, Func<object?> next, bool ends)
    {
        if (Idle) { next(); return true; } bool? x = a == Unknown ? null : Sure(a, "this");
        if (x == ends) { skip++; try { next(); } finally { skip--; } return ends; }
        var b = next(); bool? y = b == Unknown ? null : Sure(b, "this"); return y == ends ? ends : x == null || y == null ? Unknown : !ends;
    }
    int skip, gone; string lacks = ""; bool Idle => dry || skip > 0 || gone > 0;
    object? Not() { if (Word("not")) { var v = Not(); return Idle ? true : v == Unknown ? Unknown : !Sure(v, "this"); } int g = gone; gone = 0; var c = Compare(); bool lost = gone > 0; gone = g; return lost ? Unknown : c; }

    object? Compare()
    {
        if (Word("always")) return true; if (Word("never")) return false;
        var a = Sum(); if (at >= l.Count) return a;
        string? op = null; if (l[at].T == 'o' && l[at].S is "=" or "==" or "<>" or "!=" or "<" or ">" or "<=" or ">=" && l[at].T == 'o') op = l[at++].S;
        else if (l[at].T == 'w') foreach (var o in Ops) { var p = o.Split(' '); if (at + p.Length <= l.Count && p.Select((w, i) => l[at + i].T == 'w' && l[at + i].S.Equals(w, StringComparison.OrdinalIgnoreCase)).All(x => x)) { at += p.Length; op = o; break; } }
        if (op == null) return a;
        switch (op)
        {
            case "is empty": return Show(a).Length == 0; case "is not empty": return Show(a).Length > 0;
            case "is a po box": return PoBox(Show(a)); case "is not a po box": return !PoBox(Show(a));
            case "is a weekend": case "is not a weekend": { if (Idle) return true; var d = Date(a) ?? throw new Unclear($"“{Show(a)}” is no date"); return d.DayOfWeek is DayOfWeek.Saturday or DayOfWeek.Sunday == (op == "is a weekend"); }
            case "is a number": return Num(a) != null; case "is not a number": return Num(a) == null; case "is a date": return Date(a) != null; case "is not a date": return Date(a) == null;
            case "is one of": case "is not one of":
            {
                var x = new List<object?>(); if (Sign("(")) { do x.Add(Sum()); while (Sign(",")); if (!Sign(")")) throw new FormatException("A “)” is missing after the list."); } else { x.AddRange(Show(Sum()).Split(',', ';').Select(s => (object?)s.Trim())); }
                return x.Any(y => Same(a, y)) == (op == "is one of");
            }
        }
        // "is yes" also fits true, 1 and on.
        if (op is "is" or "is not" or "=" or "==" && at < l.Count && l[at].T == 'w' && l[at].S.ToLowerInvariant() is "yes" or "no" && at < l.Count && l[at].T == 'w') { bool want = l[at++].S.Equals("yes", StringComparison.OrdinalIgnoreCase); var is_ = Yes(Show(a)); return op == "is not" ? is_ != want : is_ == want; }
        var b = Sum(); if (Idle) return true; string s1 = Show(a), s2 = Show(b); const StringComparison C = StringComparison.OrdinalIgnoreCase;
        switch (op)
        {
            case "is": case "=": case "==": return Same(a, b); case "is not": case "<>": case "!=": return !Same(a, b);
            case "contains": return s2.Length > 0 && s1.Contains(s2, C); case "does not contain": return s2.Length == 0 || !s1.Contains(s2, C); case "starts with": return s1.StartsWith(s2, C); case "does not start with": return !s1.StartsWith(s2, C); case "ends with": return s1.EndsWith(s2, C); case "does not end with": return !s1.EndsWith(s2, C);
            case "matches": case "does not match": try { return Regex.IsMatch(s1, s2, RegexOptions.IgnoreCase, TimeSpan.FromSeconds(1)) == (op == "matches"); } catch (ArgumentException) { throw new FormatException($"“{s2}” is no pattern."); }
        }
        int c; if (Num(a) is { } n1 && Num(b) is { } n2) c = n1.CompareTo(n2); else if (Date(a) is { } d1 && Date(b) is { } d2) c = d1.TimeOfDay == TimeSpan.Zero || d2.TimeOfDay == TimeSpan.Zero ? d1.Date.CompareTo(d2.Date) : d1.CompareTo(d2);
        else throw new Unclear($"I can't compare “{Cut(s1)}” with “{Cut(s2)}”");
        return op switch { "<" or "is less than" or "is under" or "is before" => c < 0, "<=" or "is at most" or "is on or before" => c <= 0, ">" or "is more than" or "is over" or "is after" => c > 0, _ => c >= 0 };
    }
    static bool Same(object? a, object? b)
    {
        string x = Show(a).Trim(), y = Show(b).Trim(); if (x.Equals(y, StringComparison.OrdinalIgnoreCase)) return true; if (x.Length == 0 || y.Length == 0) return false;
        // "0012" and "12" are two different order numbers, but 5 and 5.00 are the same price.
        if (Num(a) is { } n && Num(b) is { } m) return n == m && !(x[0] == '0' && x.Length > 1 && x[1] != '.') && !(y[0] == '0' && y.Length > 1 && y[1] != '.');
        return (a is DateTime || b is DateTime || x.Any(char.IsLetter) == y.Any(char.IsLetter) || x.Any(char.IsDigit) && y.Any(char.IsDigit)) && Date(a) is { } d && Date(b) is { } e && d.Date == e.Date;
    }

    object? Sum()
    {
        var a = Times_();
        while (at < l.Count && l[at].T == 'o' && l[at].S is "+" or "-" && at < l.Count && l[at].T == 'o')
        {
            bool plus = l[at++].S == "+"; var b = Times_();
            if (Unit() is { } u) { if (Idle) continue; a = Move(Date(a) ?? throw new Unclear($"“{Show(a)}” is no date"), (plus ? 1 : -1) * (int)(Num(b) ?? throw new Unclear($"“{Show(b)}” is no number")), u); continue; }
            if (Idle) continue;
            if (Num(a) is { } n && Num(b) is { } m) a = plus ? n + m : n - m; else if (a is DateTime d && Num(b) is { } k) a = d.AddDays((double)(plus ? k : -k)); else if (plus) a = Show(a) + Show(b); else if (Date(a) is { } d1 && Date(b) is { } d2) a = (decimal)(d1.Date - d2.Date).Days; else throw new Unclear($"I can't take “{Cut(Show(b))}” from “{Cut(Show(a))}”");
        }
        return a;
    }
    string? Unit()
    {
        if (at < l.Count && l[at].T == 'w') { var w = l[at].S.ToLowerInvariant(); if (w is "business" or "working" && at + 1 < l.Count && l[at + 1].S.ToLowerInvariant() is "day" or "days" && at + 1 < l.Count) { at += 2; return "business"; } if (w.TrimEnd('s') is "day" or "hour" or "week" or "month" or "minute") { at++; return w.TrimEnd('s'); } }
        return null;
    }
    static DateTime Move(DateTime d, int n, string u) => u switch { "day" => d.AddDays(n), "hour" => d.AddHours(n), "minute" => d.AddMinutes(n), "week" => d.AddDays(7 * n), "month" => d.AddMonths(n), _ => Business(d, n) };
    static DateTime Business(DateTime d, int n) { int s = Math.Sign(n); for (int i = 0; i < Math.Abs(n);) { d = d.AddDays(s); if (Works(d)) i++; } return d; }
    public static bool Works(DateTime d) => d.DayOfWeek is not (DayOfWeek.Saturday or DayOfWeek.Sunday) && !Holiday(d);
    /// <summary>The days on which UPS and FedEx do not deliver, and what the user added to the table “Holidays”.</summary>
    static bool Holiday(DateTime d)
    {
        DateTime Nth(int m, DayOfWeek w, int n) { var x = new DateTime(d.Year, m, 1); while (x.DayOfWeek != w) x = x.AddDays(1); return x.AddDays(7 * (n - 1)); }
        var memorial = new DateTime(d.Year, 5, 31); while (memorial.DayOfWeek != DayOfWeek.Monday) memorial = memorial.AddDays(-1);
        return d is { Month: 1, Day: 1 } or { Month: 7, Day: 4 } or { Month: 12, Day: 25 } || d.Date == memorial || d.Date == Nth(9, DayOfWeek.Monday, 1) || d.Date == Nth(11, DayOfWeek.Thursday, 4) || Tables.Find("Holidays") is { } t && t.Rows.Keys.Any(k => Date(k) is { } x && x.Date == d.Date);
    }

    object? Times_()
    {
        var a = One();
        while (at < l.Count && l[at].T == 'o' && l[at].S is "*" or "/" && at < l.Count && l[at].T == 'o')
        {
            bool mul = l[at++].S == "*"; var b = One(); if (Idle) continue; decimal n = Num(a) ?? throw new Unclear($"“{Cut(Show(a))}” is no number"), m = Num(b) ?? throw new Unclear($"“{Cut(Show(b))}” is no number"); if (!mul && m == 0) throw new Unclear("I can't divide by nothing"); a = mul ? n * m : n / m;
        }
        return a;
    }
    object? One()
    {
        if (at >= l.Count) throw new FormatException("Something is missing at the end."); var t = l[at++];
        switch (t.T)
        {
            case 'q': return t.S; case 'n': return Num(t.S); case 'd': return Date(t.S);
            case 'v': { var v = look(t.S); if (v == null && !dry && skip == 0) { gone++; lacks = t.S; } return v ?? ""; }
            case 'o': if (t.S == "(") { var v = Or(); if (v == Unknown) { gone++; v = ""; } if (!Sign(")")) throw new FormatException("A “)” is missing."); return v; } if (t.S == "-") { var v = One(); return Idle ? 0m : -(Num(v) ?? throw new Unclear($"“{Show(v)}” is no number")); } break;
            case 'w':
            {
                var w = t.S.ToLowerInvariant(); if (Sign("(")) { var x = new List<object?>(); if (!Sign(")")) { do { var v = Or(); if (v == Unknown) { gone++; v = ""; } x.Add(v); } while (Sign(",")); if (!Sign(")")) throw new FormatException($"A “)” is missing after {t.S}."); } return Do(w, x); }
                switch (w) { case "today": return now.Date; case "now": return now; case "tomorrow": return now.Date.AddDays(1); case "yesterday": return now.Date.AddDays(-1); case "yes": return true; case "no": return false; }
                // A word by itself is just that word: {status} is Shipped.
                if (at < 2 && l.Count > 1 || w is "and" or "or" or "not" or "is") throw new FormatException($"Write {{{t.S}}} for a value, or “{t.S}” in quotes for the word."); return t.S;
            }
        }
        throw new FormatException($"I don't understand “{t.S}” there.");
    }

    static readonly Dictionary<string, (int Least, int Most)> Funs = new() { ["min"] = (1, 20), ["max"] = (1, 20), ["round"] = (1, 2), ["up"] = (1, 1), ["down"] = (1, 1), ["abs"] = (1, 1), ["number"] = (1, 1), ["text"] = (1, 2), ["lower"] = (1, 1), ["upper"] = (1, 1), ["trim"] = (1, 1), ["length"] = (1, 1), ["left"] = (2, 2), ["right"] = (2, 2), ["mid"] = (3, 3), ["replace"] = (3, 3), ["part"] = (3, 3), ["join"] = (1, 20), ["find"] = (2, 2), ["date"] = (1, 1), ["days"] = (2, 2), ["business_days"] = (2, 2), ["weekday"] = (1, 1), ["if"] = (3, 3), ["first"] = (1, 20), ["digits"] = (1, 1), ["zip"] = (1, 1), ["state"] = (1, 1), ["fits"] = (2, 2) };
    public static IEnumerable<string> Functions => Funs.Keys;
    object? Do(string f, List<object?> x)
    {
        if (!Funs.TryGetValue(f, out var k)) throw new FormatException($"There is no function “{f}”."); if (x.Count < k.Least || x.Count > k.Most) throw new FormatException($"{f}(…) needs {(k.Least == k.Most ? k.Least + "" : $"{k.Least} to {k.Most}")} values."); if (Idle) return "1";
        string S(int i) => Show(x[i]); decimal N(int i) => Num(x[i]) ?? throw new Unclear($"“{Cut(S(i))}” is no number"); DateTime D(int i) => Date(x[i]) ?? throw new Unclear($"“{Cut(S(i))}” is no date"); int I(int i) => (int)Math.Clamp(N(i), -100000, 100000);
        switch (f)
        {
            case "min": return x.Select((_, i) => N(i)).Min(); case "max": return x.Select((_, i) => N(i)).Max(); case "round": return Math.Round(N(0), x.Count > 1 ? Math.Clamp(I(1), 0, 10) : 0, MidpointRounding.AwayFromZero); case "up": return Math.Ceiling(N(0)); case "down": return Math.Floor(N(0)); case "abs": return Math.Abs(N(0)); case "number": return N(0);
            case "text": if (x.Count == 1) return S(0); try { return x[0] is not DateTime && Num(x[0]) is { } n ? n.ToString(S(1), CultureInfo.InvariantCulture) : D(0).ToString(S(1), CultureInfo.InvariantCulture); } catch (FormatException) { throw new Unclear($"“{S(1)}” is no format"); }
            case "lower": return S(0).ToLowerInvariant(); case "upper": return S(0).ToUpperInvariant(); case "trim": return S(0).Trim(); case "length": return (decimal)S(0).Length; case "left": return S(0)[..Math.Clamp(I(1), 0, S(0).Length)]; case "right": return S(0)[^Math.Clamp(I(1), 0, S(0).Length)..]; case "mid": { int a = Math.Clamp(I(1) - 1, 0, S(0).Length); return S(0).Substring(a, Math.Clamp(I(2), 0, S(0).Length - a)); }
            case "replace": return S(1).Length == 0 ? S(0) : S(0).Replace(S(1), S(2), StringComparison.OrdinalIgnoreCase); case "part": { var p = S(1).Length == 0 ? new[] { S(0) } : S(0).Split(S(1)); int i = I(2); i = i < 0 ? p.Length + i : i - 1; return i >= 0 && i < p.Length ? p[i].Trim() : ""; } case "join": return string.Concat(x.Select(Show));
            case "find": try { var m = Regex.Match(S(0), S(1), RegexOptions.IgnoreCase, TimeSpan.FromSeconds(1)); return m.Success ? m.Groups.Count > 1 ? m.Groups[1].Value : m.Value : ""; } catch (ArgumentException) { throw new FormatException($"“{S(1)}” is no pattern."); }
            case "date": return D(0); case "days": return (decimal)(D(1).Date - D(0).Date).Days; case "business_days": { var a = D(0).Date; var b = D(1).Date; int s = Math.Sign((b - a).Days), c = 0; if (Math.Abs((b - a).Days) > 4000) throw new Unclear("Those days are too far apart"); while (a != b) { a = a.AddDays(s); if (Works(a)) c += s; } return (decimal)c; }
            case "weekday": return D(0).ToString("dddd", CultureInfo.InvariantCulture); case "if": return Sure(x[0], "this") ? x[1] : x[2]; case "first": return x.FirstOrDefault(v => Show(v).Trim().Length > 0) ?? ""; case "digits": return new string(S(0).Where(char.IsDigit).ToArray());
            // Whether a service, such as "UPS 2nd Day Air", is one of "USPS, UPS air".
            case "fits": return S(1).Trim().Length == 0 || S(1).Split(',', ';').Any(e => e.Trim().Equals("any", StringComparison.OrdinalIgnoreCase) || e.Trim().Length > 0 && e.Trim().Split(' ').All(p => Regex.IsMatch(S(0), $@"(?<![\p{{L}}\p{{N}}]){Regex.Escape(p)}(?![\p{{L}}\p{{N}}])", RegexOptions.IgnoreCase)));
            case "zip": return Zip(S(0)); default: return State(S(0));
        }
    }

    // ---- What things are

    public static string Show(object? v) => v switch { null => "", string s => s, bool b => b ? "yes" : "no", decimal d => d.ToString("0.############", CultureInfo.InvariantCulture), DateTime t => t.ToString(t.TimeOfDay == TimeSpan.Zero ? "yyyy-MM-dd" : "yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture), _ => v.ToString() ?? "" };
    static bool? Yes(string s) => s.Trim().ToLowerInvariant() switch { "yes" or "true" or "1" or "y" or "on" or "checked" => true, "no" or "false" or "0" or "n" or "off" or "unchecked" => false, _ => null };
    public static decimal? Num(object? v)
    {
        if (v is decimal d) return d; if (v is DateTime or bool or null) return null; var s = Show(v).Trim(); if (s.Length == 0 || s.Length > 40) return null;
        bool neg = s.StartsWith('(') && s.EndsWith(')'); if (neg) s = s[1..^1]; s = Regex.Replace(s, @"^(?:CA|US|C|A)?\$|^[€£₹]|^(?:USD|CAD|INR|EUR|GBP|Rs\.?)\s*|\s*(?:USD|CAD|INR|EUR|GBP|%|lbs?|kg|oz|units?|pcs|pieces|cases?|each|ea|days?|in|cm)\.?$", "", RegexOptions.IgnoreCase).Trim();
        if (!Regex.IsMatch(s, @"^-?\$?(?:\d{1,3}(?:,\d{3})+|\d+)?(?:\.\d+)?$") || !s.Any(char.IsDigit)) return null; return decimal.TryParse(s.Replace(",", "").Replace("$", ""), NumberStyles.Number, CultureInfo.InvariantCulture, out d) ? neg ? -d : d : null;
    }
    static readonly string[] Formats = (from date in new[] { "yyyy-M-d", "yyyy/M/d", "M/d/yyyy", "M/d/yy", "MMM d, yyyy", "MMMM d, yyyy", "MMM d yyyy", "MMMM d yyyy", "d MMM yyyy", "d MMMM yyyy", "d-MMM-yyyy", "d-MMM-yy", "MMM d", "MMMM d", "d MMM", "yyyyMMdd" } from day in new[] { "", "ddd, ", "dddd, ", "ddd ", "dddd " } from time in new[] { "", " h:mm tt", " H:mm", " H:mm:ss", " h:mm:ss tt", "'T'H:mm:ss", "'T'H:mm", ", h:mm tt" } select day + date + time).ToArray();
    /// <summary>Dates are read as month/day, as in the United States and Canada, unless that cannot be: 25/12/2026.</summary>
    public static DateTime? Date(object? v)
    {
        if (v is DateTime d) return d; if (v is decimal or bool or null) return null; var s = Regex.Replace(Show(v).Trim(), @"\s+", " "); if (s.Length is < 5 or > 48 || !s.Any(char.IsDigit)) return null; s = Regex.Replace(s, @"(?:\.\d+)?(?: ?(?:[PMCE][SD]?T|UTC|GMT|Z|[+-]\d\d:?\d\d))$", ""); s = Regex.Replace(s, @"(\d)(?:st|nd|rd|th)\b", "$1").Replace("a.m.", "AM").Replace("p.m.", "PM").Replace(" at ", " "); s = Regex.Replace(s, "\\bSept\\b", "Sep");
        if (Regex.IsMatch(s, @"^\d+(?:\.\d+)?$") && !Regex.IsMatch(s, @"^20\d{6}$")) return null;
        if (DateTime.TryParseExact(s, Formats, CultureInfo.InvariantCulture, DateTimeStyles.None, out d)) return d;
        return DateTime.TryParseExact(s, new[] { "d/M/yyyy", "d-M-yyyy", "d.M.yyyy" }, CultureInfo.InvariantCulture, DateTimeStyles.None, out d) ? d : null;
    }
    /// <summary>A post office box: UPS and FedEx do not go there. Also APO, FPO and DPO, and the French “C.P.”.</summary>
    public static bool PoBox(string a) => Regex.IsMatch(a, @"\bp\s*\.?\s*o\s*\.?\s*(?:box|bx|b\.)\s*(?:#|no\.?\s*)?\s*[\dA-Z]*\d|\bpost(?:al)?\s+(?:office\s+)?box\b|\bpob\s*#?\d|^\s*box\s+#?\d+|[,\n]\s*box\s+#?\d+|\b(?:APO|FPO|DPO)\b,?\s*(?:AA|AE|AP)\b|\bcasier\s+postal\b|\bC\.\s?P\.\s*\d|\bCP\s+\d{2,}\b|\bstn\s+main\b.*\bbox\b", RegexOptions.IgnoreCase);
    static string Zip(string a) { var m = Regex.Match(a, @"\b([A-Z]\d[A-Z])[ -]?(\d[A-Z]\d)\b", RegexOptions.IgnoreCase); if (m.Success) return (m.Groups[1].Value + " " + m.Groups[2].Value).ToUpperInvariant(); m = Regex.Match(a, @"\b(\d{5})(?:-\d{4})?\b(?!.*\b\d{5}\b)", RegexOptions.Singleline); return m.Success ? m.Groups[1].Value : ""; }
    static readonly Dictionary<string, string> States = "AL Alabama,AK Alaska,AZ Arizona,AR Arkansas,CA California,CO Colorado,CT Connecticut,DE Delaware,DC District of Columbia,FL Florida,GA Georgia,HI Hawaii,ID Idaho,IL Illinois,IN Indiana,IA Iowa,KS Kansas,KY Kentucky,LA Louisiana,ME Maine,MD Maryland,MA Massachusetts,MI Michigan,MN Minnesota,MS Mississippi,MO Missouri,MT Montana,NE Nebraska,NV Nevada,NH New Hampshire,NJ New Jersey,NM New Mexico,NY New York,NC North Carolina,ND North Dakota,OH Ohio,OK Oklahoma,OR Oregon,PA Pennsylvania,RI Rhode Island,SC South Carolina,SD South Dakota,TN Tennessee,TX Texas,UT Utah,VT Vermont,VA Virginia,WA Washington,WV West Virginia,WI Wisconsin,WY Wyoming,PR Puerto Rico,GU Guam,VI Virgin Islands,AS American Samoa,MP Northern Mariana Islands,AA Armed Forces Americas,AE Armed Forces Europe,AP Armed Forces Pacific,AB Alberta,BC British Columbia,MB Manitoba,NB New Brunswick,NL Newfoundland and Labrador,NS Nova Scotia,NT Northwest Territories,NU Nunavut,ON Ontario,PE Prince Edward Island,QC Quebec,SK Saskatchewan,YT Yukon".Split(',').ToDictionary(x => x[..2], x => x[3..]);
    static string State(string a)
    {
        var m = Regex.Match(a, @"\b([A-Za-z]{2})\.?,?\s+(?:\d{5}(?:-\d{4})?|[A-Za-z]\d[A-Za-z][ -]?\d[A-Za-z]\d)\b"); if (m.Success && States.ContainsKey(m.Groups[1].Value.ToUpperInvariant())) return m.Groups[1].Value.ToUpperInvariant(); var t = a.Trim(); if (t.Length == 2 && States.ContainsKey(t.ToUpperInvariant())) return t.ToUpperInvariant();
        // "Washington" is a city as well: the last name counts.
        return States.Select(s => (s.Key, At: Regex.Match(a, $@"\b{s.Value}\b", RegexOptions.IgnoreCase | RegexOptions.RightToLeft))).Where(x => x.At.Success).OrderByDescending(x => x.At.Index).ThenByDescending(x => x.At.Length).Select(x => x.Key).FirstOrDefault() ?? "";
    }
}

/// <summary>Files with one thing each, in a folder of their own.</summary>
static class Shelf
{
    public static readonly JsonSerializerOptions O = new() { WriteIndented = true, PropertyNameCaseInsensitive = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping };
    public static string Name(string n) { n = Regex.Replace(n.ToLowerInvariant(), @"[^\p{L}\p{N}]+", "-").Trim('-'); return n.Length == 0 ? "x" : n.Length > 50 ? n[..50] : n; }
    public static List<T> Load<T>(string folder) { var l = new List<T>(); var d = Path.Combine(Log.Home, folder); if (Directory.Exists(d)) foreach (var f in Directory.GetFiles(d, "*.json").OrderBy(f => f)) try { if (JsonSerializer.Deserialize<T>(File.ReadAllText(f), O) is { } x) l.Add(x); } catch (Exception e) when (e is IOException or JsonException) { Log.Write($"{folder}: {Path.GetFileName(f)}: {e.Message}"); } return l; }
    public static void Save(string folder, string name, object x) { var d = Path.Combine(Log.Home, folder); Directory.CreateDirectory(d); var f = Path.Combine(d, Name(name) + ".json"); File.WriteAllText(f + ".new", JsonSerializer.Serialize(x, O)); File.Move(f + ".new", f, true); }
    public static void Delete(string folder, string name) { var f = Path.Combine(Log.Home, folder, Name(name) + ".json"); if (File.Exists(f)) File.Delete(f); }
}

/// <summary>A table that turns one name into another: "UPS Ground" is "03" in the portal. What is missing is asked once, and kept.</summary>
public sealed class Tables
{
    public string Name { get; set; } = ""; public Dictionary<string, string> Rows { get; set; } = new(StringComparer.OrdinalIgnoreCase);
    static List<Tables>? all; static readonly object gate = new();
    public static List<Tables> All { get { lock (gate) { if (all == null) { all = Shelf.Load<Tables>("tables"); foreach (var t in all) t.Rows = new(t.Rows, StringComparer.OrdinalIgnoreCase); } return all.ToList(); } } }
    public static Tables? Find(string name) => All.FirstOrDefault(t => t.Name.Equals(name.Trim(), StringComparison.OrdinalIgnoreCase));
    public static Tables Get(string name) { if (Find(name) is { } t) return t; t = new Tables { Name = name.Trim() }; lock (gate) all!.Add(t); return t; }
    public void Save() => Shelf.Save("tables", Name, this); public void Delete() { _ = All; lock (gate) all!.Remove(this); Shelf.Delete("tables", Name); }
}

/// <summary>A list of rules, read from the top: the first that fits decides. The user can read and change every one.</summary>
public sealed class Logic
{
    public sealed class Rule { public string When { get; set; } = "always"; public Dictionary<string, string> Then { get; set; } = new(StringComparer.OrdinalIgnoreCase); public string Why { get; set; } = ""; /// <summary>Adds what it says, and the rules below count as well.</summary>
        public bool More { get; set; } public bool Off { get; set; } }
    public sealed class Field { public string Name { get; set; } = ""; public string About { get; set; } = ""; public string Example { get; set; } = ""; }
    public string Name { get; set; } = ""; public string About { get; set; } = ""; public List<Field> Fields { get; set; } = new(); public Dictionary<string, string> Settings { get; set; } = new(StringComparer.OrdinalIgnoreCase); public List<Rule> Rules { get; set; } = new();
    /// <summary>Made-up cases to try it on. "want" is what should come out.</summary>
    public List<Dictionary<string, string>> Samples { get; set; } = new();
    public const string Doubt = "Check";

    static List<Logic>? all, ready; static readonly object gate = new();
    public static List<Logic> All { get { lock (gate) return (all ??= Shelf.Load<Logic>("logic").Select(Fit).ToList()).ToList(); } }
    public static List<Logic> Ready(Func<string> text) { lock (gate) return ready ??= JsonSerializer.Deserialize<List<Logic>>(text(), Shelf.O)!.Select(Fit).ToList(); }
    /// <summary>Where the ready-made ones come from.</summary>
    public static Func<string>? Source;
    /// <summary>The user's own one, else the ready-made one.</summary>
    [ThreadStatic] static List<Logic>? trial;
    /// <summary>Lists that are only tried out: they count until this is disposed.</summary>
    public static IDisposable With(List<Logic> l) { trial = l; return new End(); } sealed class End : IDisposable { public void Dispose() => trial = null; }
    public static Logic? Named(string name) => trial?.FirstOrDefault(l => l.Name.Equals(name.Trim(), StringComparison.OrdinalIgnoreCase)) ?? Find(name) ?? (Source == null ? null : Ready(Source).FirstOrDefault(l => l.Name.Equals(name.Trim(), StringComparison.OrdinalIgnoreCase)));
    static Logic Fit(Logic l) { l.Settings = new(l.Settings, StringComparer.OrdinalIgnoreCase); foreach (var r in l.Rules) r.Then = new(r.Then, StringComparer.OrdinalIgnoreCase); return l; }
    public static Logic? Find(string name) => All.FirstOrDefault(l => l.Name.Equals(name.Trim(), StringComparison.OrdinalIgnoreCase));
    public Logic Copy() => Fit(JsonSerializer.Deserialize<Logic>(JsonSerializer.Serialize(this, Shelf.O), Shelf.O)!);
    public void Save() { _ = All; lock (gate) { all!.RemoveAll(l => l != this && l.Name.Equals(Name, StringComparison.OrdinalIgnoreCase)); if (!all.Contains(this)) all.Add(this); } Shelf.Save("logic", Name, this); }
    public void Delete() { _ = All; lock (gate) all!.Remove(this); Shelf.Delete("logic", Name); }

    /// <summary>What is wrong with it, in plain words.</summary>
    public List<string> Check()
    {
        var bad = new List<string>(); var known = Fields.Select(f => f.Name).Concat(Settings.Keys).ToHashSet(StringComparer.OrdinalIgnoreCase); if (Name.Trim().Length == 0) bad.Add("It needs a name."); if (Rules.Count == 0) bad.Add("There are no rules.");
        for (int i = 0; i < Rules.Count; i++)
        {
            var r = Rules[i]; if (Expr.Wrong(r.When) is { Length: > 0 } w) bad.Add($"Rule {i + 1}: {w}"); foreach (var n in Expr.Names(r.When).Concat(r.Then.Values.SelectMany(Expr.Names))) if (!known.Contains(n) && Times.Of(n, DateTime.Now) == null) bad.Add($"Rule {i + 1}: {{{n}}} is neither a field nor a setting.");
            if (!r.More && !r.Then.ContainsKey("action")) bad.Add($"Rule {i + 1} says no action.");
        }
        return bad;
    }
    /// <summary>A case with its dates filled in.</summary>
    public static Dictionary<string, string> Case(Dictionary<string, string> s, DateTime now) => s.Where(x => x.Key != "want").ToDictionary(x => x.Key, x => Times.Holes.Replace(x.Value, m => Times.Of(m.Groups[1].Value, now) ?? m.Value));
    /// <summary>The cases that come out differently from what they should.</summary>
    public List<string> Wrong(DateTime now) => Samples.Where(s => s.ContainsKey("want")).Select(s => (S: s, R: Decide(Case(s, now), now))).Where(x => !x.R.Action.Equals(x.S["want"], StringComparison.OrdinalIgnoreCase)).Select(x => $"The case {string.Join(", ", x.S.Where(k => k.Key != "want").Select(k => k.Key + " = " + k.Value))} should give {x.S["want"]}, but gives {x.R.Action}{(x.R.Rule >= 0 ? $" by rule {x.R.Rule + 1}" : "")}: {x.R.Why}").ToList();
    public sealed record Result(string Action, string Why, int Rule, Dictionary<string, string> Then, List<int> Used);
    /// <summary>`given`: what is known about this case. A rule about something that this work does not give at all is left out. Something given that makes no sense stops it: better to ask than to guess.</summary>
    public Result Decide(IReadOnlyDictionary<string, string> given, DateTime now)
    {
        var g = new Dictionary<string, string>(given, StringComparer.OrdinalIgnoreCase); string? Look(string n) => g.TryGetValue(n, out var v) ? v : Settings.TryGetValue(n, out v) ? v : Times.Of(n, now); string Fill(string t) => Times.Holes.Replace(t, m => Look(m.Groups[1].Value.Trim()) ?? "");
        var then = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase); var used = new List<int>(); var why = new List<string>();
        for (int i = 0; i < Rules.Count; i++)
        {
            var r = Rules[i]; if (r.Off) continue; bool fits;
            try { fits = Expr.True(r.When, Look, now); } catch (Expr.Missing) { continue; } catch (Expr.Unclear e) { return new Result(Doubt, $"{e.Message}. That is needed for rule {i + 1}, “{r.When}”.", i, then, used); }
            if (!fits) continue; used.Add(i); foreach (var (k, v) in r.Then) if (r.More || !then.ContainsKey(k) || k.Equals("action", StringComparison.OrdinalIgnoreCase)) then[k] = Fill(v); if (r.Why.Length > 0) why.Add(Fill(r.Why)); if (!r.More) return new Result(then.GetValueOrDefault("action", Doubt), string.Join(". ", why), i, then, used);
        }
        return new Result(Doubt, "No rule fits", -1, then, used);
    }
    public IEnumerable<string> Unused(IEnumerable<string> given) { var g = given.Concat(Settings.Keys).ToHashSet(StringComparer.OrdinalIgnoreCase); return Rules.Where(r => !r.Off).SelectMany(r => Expr.Names(r.When)).Where(n => !g.Contains(n) && Times.Of(n, DateTime.Now) == null).Distinct(StringComparer.OrdinalIgnoreCase); }
}
