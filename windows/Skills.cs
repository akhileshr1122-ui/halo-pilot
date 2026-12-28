using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>One thing Halo can do on Windows by itself. `Does`: such as "keys ctrl+c" or "do volume +10".</summary>
public sealed record Skill(string Group, string Name, string Does, bool Asks, string[] Say)
{
    internal List<Regex> Ways = new();
    internal bool Free;  // Takes any words.
    /// <summary>The keys as a person reads them, or "".</summary>
    public string Keys => Does.StartsWith("keys") ? string.Join(", then ", Does[(Does.IndexOf(' ') + 1)..].Split(", ").Distinct().Select(k => string.Join(" + ", k.Split('+').Select(Nice)))) : "";
    static string Nice(string k) => k switch { "ctrl" => "Ctrl", "win" => "Windows", "alt" => "Alt", "shift" => "Shift", "esc" => "Esc", "plus" => "Plus", "minus" => "Minus", "printscreen" => "PrtScn", "left" => "Left arrow", "right" => "Right arrow", "up" => "Up arrow", "down" => "Down arrow", "backspace" => "Backspace", "delete" => "Delete", "enter" => "Enter", "tab" => "Tab", "space" => "Space", "home" => "Home", "end" => "End", "{n}" => "1 to 9", _ => k.ToUpperInvariant() };
    /// <summary>One way to say it, for showing.</summary>
    public string Example { get { var s = Regex.Replace(Say[0], @"\[[^\]\[]*\]", ""); s = Regex.Replace(s, @"\[[^\]]*\]", ""); s = Regex.Replace(s, @"\(([^|)]*)\|[^)]*\)", "$1"); s = s.Replace("{n}", Name.Contains("by a") ? "20" : Name.StartsWith("Tab") ? "3" : "50").Replace("{t}", Does switch { "open" or "close" or "switch" or "minimize" => "Chrome", "click" => "Send", "type" => "good morning", "find" => "invoice", "findfile" => "resume", "web" => "weather in Saskatoon", "youtube" => "lo-fi music", "site" => "wikipedia", "timer" => "10 minutes", _ => "..." }); return Regex.Replace(s, @"\s+", " ").Trim(); } }
}

/// <summary>What was understood: the skill with its number and words.</summary>
public sealed record Order(Skill Skill, int Number, string Text)
{
    /// <summary>What it does, with the number filled in.</summary>
    public string Does => Skill.Does.Replace("{n}", Number.ToString(CultureInfo.InvariantCulture));
}

/// <summary>Understands orders for Windows without Claude and without the internet. Nothing of Windows in here, so it runs in plain tests.</summary>
public sealed class Skills
{
    public readonly List<Skill> All = new();

    public Skills(string text)
    {
        foreach (var line in text.Split('\n'))
        {
            var l = line.Trim();
            if (l.Length == 0 || l[0] == '#') continue;
            // A bar inside of brackets is a choice and not a column.
            var p = l.Split(" | ", 4);
            if (p.Length != 4) throw new FormatException(l);
            var asks = p[2].Trim().StartsWith('!');
            var s = new Skill(p[0].Trim(), p[1].Trim(), p[2].Trim().TrimStart('!'), asks, p[3].Split(';').Select(x => x.Trim()).Where(x => x.Length > 0).ToArray());
            foreach (var w in s.Say) s.Ways.Add(new Regex("^" + Pattern(w) + "$", RegexOptions.CultureInvariant));
            s.Free = p[3].Contains("{t}");
            All.Add(s);
        }
    }

    static string Pattern(string w)
    {
        // "italic[s]" is one word with or without its end.
        w = Regex.Replace(w, @"(\w+)\[(\w+)\]", "($1|$1$2)");
        var b = new StringBuilder();
        for (int i = 0; i < w.Length;)
        {
            char c = w[i];
            if (c == ' ') { i++; continue; }
            if (c == '[') { b.Append("(?:"); i++; continue; }
            if (c == ']') { b.Append(")?"); i++; continue; }
            if (c == '(') { b.Append("(?:"); i++; continue; }
            if (c == ')') { b.Append(')'); i++; continue; }
            if (c == '|') { b.Append('|'); i++; continue; }
            if (w.AsSpan(i).StartsWith("{n}")) { b.Append(@"(?<n>\d{1,3})(?:\s+|$)"); i += 3; continue; }
            if (w.AsSpan(i).StartsWith("{t}")) { b.Append(@"(?<t>\S.*?)(?:\s+|$)"); i += 3; continue; }
            int e = i;
            while (e < w.Length && " []()|{".IndexOf(w[e]) < 0) e++;
            b.Append(Regex.Escape(w[i..e])).Append(@"(?:\s+|$)");
            i = e;
        }
        return b.ToString();
    }

    static readonly string[] Ones = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".Split(' '), Tens = "x x twenty thirty forty fifty sixty seventy eighty ninety".Split(' ');

    /// <summary>Small letters, no punctuation, numbers as digits, without "please" and "can you".</summary>
    public static string Plain(string said)
    {
        var s = said.ToLowerInvariant().Replace('’', '\'').Replace("%", " percent ").Replace("wi-fi", "wi fi").Replace(".com", " dot com").Replace(".ca", " dot ca").Replace(".org", " dot org").Replace(".net", " dot net").Replace(".in ", " dot in ");
        s = Regex.Replace(s, @"(?<=\w)-(?=\w)", " ");
        s = Regex.Replace(s, @"[^\p{L}\p{M}\p{N}' ]+", " ");
        var w = s.Split(' ', StringSplitOptions.RemoveEmptyEntries).ToList();
        for (int i = 0; i < w.Count; i++)
        {
            int t = Array.IndexOf(Tens, w[i]), o = Array.IndexOf(Ones, w[i]);
            if (t > 1) { int n = t * 10; if (i + 1 < w.Count) { int u = Array.IndexOf(Ones, w[i + 1]); if (u is > 0 and < 10) { n += u; w.RemoveAt(i + 1); } } w[i] = n.ToString(CultureInfo.InvariantCulture); }
            else if (o >= 0 && !(o == 1 && !(i > 0 && w[i - 1] is "to" or "by" or "tab" or "number" or "at"))) w[i] = o.ToString(CultureInfo.InvariantCulture);
            if (i + 1 < w.Count && w[i + 1] == "hundred" && w[i] is "a" or "1" or "one") { w[i] = "100"; w.RemoveAt(i + 1); }
        }
        s = string.Join(' ', w);
        s = Regex.Replace(s, @"^(?:(?:please|okay|ok|hey|now|just|and|then|so) )+", "");
        s = Regex.Replace(s, @"^(?:can|could|would|will) you (?:please )?(?:just )?", "");
        s = Regex.Replace(s, @"^(?:i want you to|i want to|i need to|i would like to|i'd like to|let's|go ahead and) ", "");
        // The ear now and then makes "increased the brightness" of an order.
        s = Regex.Replace(s, @"^(increase|decrease|raise|reduce|close|mute|minimize|maximize|paste|save|type|resume|pause)d ", "$1 ");
        s = Regex.Replace(s, @"^(open|turn|lower|select|refresh|reload|click|press|search|play|scroll|lock|restart|launch|start)ed ", "$1 ");
        return Regex.Replace(s, @"(?: (?:please|for me|now|right now|thanks|thank you))+$", "").Trim();
    }

    /// <summary>The words as they were said, for typing and searching: case and punctuation stay.</summary>
    static string Real(string said, string plain)
    {
        var words = plain.Split(' ').Length;
        var all = Regex.Matches(said, @"\S+");
        for (int from = 0; from < all.Count; from++)
            for (int to = all.Count; to > from; to--)
            {
                if (to - from > words + 3) continue;
                var x = said[all[from].Index..(all[to - 1].Index + all[to - 1].Length)];
                if (Plain("x " + x) == "x " + plain) return x.Trim().TrimEnd('.', ',', ';').Trim();
            }
        return plain;
    }

    Order? One(string said)
    {
        var p = Plain(said);
        if (p.Length == 0 || p.Length > 300) return null;
        foreach (var free in new[] { false, true })
            foreach (var s in All)
            {
                if (s.Free != free) continue;
                foreach (var w in s.Ways)
                {
                    var m = w.Match(p);
                    if (!m.Success) continue;
                    int n = m.Groups["n"].Success ? int.Parse(m.Groups["n"].Value, CultureInfo.InvariantCulture) : 0;
                    if (s.Does.StartsWith("keysn") && n is < 1 or > 9 && s.Does.StartsWith("keysn")) continue;
                    var t = m.Groups["t"].Success ? m.Groups["t"].Value.Trim() : s.Does == "move" ? p : "";
                    if (free && t.Length == 0) continue;
                    // "The best laptop for me" is not an app, and "a mail to Sam" is a job for Claude.
                    if (s.Does is "open" or "close" or "switch" or "minimize" && (t.Split(' ').Length > 5 || Regex.IsMatch(t, @"^(?:a|an|my|this|that|it|new) |^(?:it|this|that|up)$| (?:and|then|with|from|in|on|to|called|named) "))) continue;
                    if (s.Does == "click" && (t.Split(' ').Length > 6 || Regex.IsMatch(t, @" (?:and|then) "))) continue;
                    if (s.Does is "web" && Regex.IsMatch(p, @"\b(?:and (?:tell|send|open|buy|book|save|compare)|on (?:amazon|ebay|facebook|marketplace|linkedin|spotify|gmail|outlook|instagram|maps))\b")) continue;
                    // The whole address, not only its name.
                    if (s.Does == "site") t = Regex.Replace(p, @"^(?:open|go to|visit) (?:the )?(?:website )?", "").Replace(" dot ", ".").Replace(" ", "");
                    return new Order(s, n, s.Does is "type" or "web" or "youtube" or "find" or "findfile" ? Real(said, t) : t);
                }
            }
        return null;
    }

    /// <summary>All orders in what was said, in turn ("open notepad and type hello"), or empty when it is something for Claude.</summary>
    public List<Order> Understand(string said)
    {
        var cut = Regex.Split(said.Trim(), @"(?:,)?\s+(?:and then|then|and)\s+", RegexOptions.IgnoreCase);
        if (cut.Length is > 1 and < 7)
        {
            var l = new List<Order>();
            foreach (var x in cut) { var o = One(x); if (o == null) { l.Clear(); break; } l.Add(o); }
            if (l.Count > 0) return l;
        }
        var one = One(said);
        return one == null ? new() : new() { one };
    }

    static readonly Regex How = new(@"^(?:(?:how (?:do|can|could|would) (?:i|you)|how to|teach me (?:how )?to|show me how to|what is the (?:shortcut|key|keys|keyboard shortcut) (?:to|for)|what's the (?:shortcut|key|keys|keyboard shortcut) (?:to|for)|shortcut (?:to|for)|which keys?) )(.+)$");
    /// <summary>For "how do I ...": how it is done by hand and what to say, or null.</summary>
    public string? Teach(string said)
    {
        var m = How.Match(Plain(said));
        if (!m.Success) return null;
        var o = One(Regex.Replace(m.Groups[1].Value, @"^(?:taking|making) ", "take "));
        if (o == null) return null;
        var k = o.Skill.Keys.Replace("1 to 9", "a number from 1 to 9");
        return (k.Length > 0 ? "Press " + k + ". " : o.Skill.Does.StartsWith("settings") ? "It is in Windows Settings. " : "") + "Or say “" + (o.Number > 0 || o.Text.Length > 0 ? o.Skill.Example : m.Groups[1].Value) + "” and I do it.";
    }

    /// <summary>A sum that was said, such as "what is 15 percent of 80", or null.</summary>
    public static string? Sum(string said)
    {
        var p = Plain(Regex.Replace(said, @"(?<=\d),(?=\d{3})", "").Replace("+", " plus ").Replace("×", " times ").Replace("*", " times ").Replace("÷", " divided by ").Replace("/", " divided by ").Replace(" - ", " minus ").Replace(".", "§"));
        p = Regex.Replace(p, @"^(?:what is|what's|how much is|calculate) ", "");
        var raw = Regex.Match(Regex.Replace(said.ToLowerInvariant(), @"(?<=\d),(?=\d{3})", ""), @"\d+\.\d+").Success;
        if (raw) return null;  // Decimals are left to Claude.
        var m = Regex.Match(p, @"^(\d+) percent of (\d+)$");
        if (m.Success) return Show(double.Parse(m.Groups[1].Value) * double.Parse(m.Groups[2].Value) / 100);
        m = Regex.Match(p, @"^(\d+)((?: (?:plus|minus|times|multiplied by|divided by|x|into) \d+)+)$");
        if (!m.Success) return null;
        // Times and divided by come before plus and minus.
        var n = new List<double> { double.Parse(m.Groups[1].Value) }; var plus = new List<char>();
        foreach (Match q in Regex.Matches(m.Groups[2].Value, @" (plus|minus|times|multiplied by|divided by|x|into) (\d+)"))
        {
            double v = double.Parse(q.Groups[2].Value);
            switch (q.Groups[1].Value) { case "plus": n.Add(v); break; case "minus": n.Add(-v); break; case "divided by": if (v == 0) return "that can't be divided by zero"; n[^1] /= v; break; default: n[^1] *= v; break; }
        }
        return Show(n.Sum());
    }
    static string Show(double d) => Math.Round(d, 4).ToString("#,0.####", CultureInfo.InvariantCulture);

    /// <summary>"ten minutes", "1 hour 30 minutes" or "90 seconds" in seconds, or 0.</summary>
    public static int Seconds(string t)
    {
        int s = 0; t = Regex.Replace(Plain("x " + t), "^x ", ""); t = Regex.Replace(t, @"\b(?:a|an|one)\b", "1").Replace("half 1 hour", "30 minutes").Replace("1 hour and 1 half", "90 minutes");
        foreach (Match m in Regex.Matches(t, @"(\d+) (second|minute|hour|sec|min)s?\b")) s += int.Parse(m.Groups[1].Value) * (m.Groups[2].Value[0] == 'h' ? 3600 : m.Groups[2].Value[0] == 'm' ? 60 : 1);
        return s;
    }
}
