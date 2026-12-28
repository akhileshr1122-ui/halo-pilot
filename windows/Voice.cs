using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>Whether what was heard is for Halo. The same rules as in the phone app.</summary>
public static class Voice
{
    const RegexOptions I = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;
    const string Verbs = "opened|played|increased|decreased|turned|closed|selected|open|launch|start|text|message|call|search|scroll|go|send|play|pause|set|turn|show|find|stop|cancel|take|read|write|check|look|add|make|create|reply|tell|ask|close|switch|remind|type|copy|paste|refresh|reload|increase|decrease|raise|lower|mute|unmute|minimi[sz]e|maximi[sz]e|click|press|save|print|undo|redo|select|delete|lock|shut|restart|volume|brightness|what|who|when|where|how|why|is|are|can|next|previous|new|zoom|snap|move|connect|help";
    static readonly Regex Name = new(@"^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:ha(?:l|ll|yl)ow?|kall?o)(?:'?s\b)?(?=$|[ ,.!?])[ ,.!?]*", I);
    static readonly Regex Near = new(@"^(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:h[aeiou]+[iy]?l+(?:o|ow|a|e|er|or|os|u)?|[gkpt]a[iy]?l+ow?|hale|health|hail)[ ,.!?]+(?=(?:please |can you |could you )?(?:" + Verbs + @")\b)", I);
    static readonly Regex Inside = new(@"(?<![\p{L}])(?:hey[ ,.]+)?ha(?:l|ll|yl)ow?[ ,.!?]+", I), InsideNear = new(@"(?<![\p{L}])h[aeiou]+[iy]?l+(?:o|ow)?[ ,.!?]+(?=(?:" + Verbs + @")\b)", I), Only = new(@"^(?:(?:hey|hi|ok|okay)[ ,.]+)?(?:h[aei]ll?ow?[ ,.!?]*){1,3}$", I);
    static readonly Regex NotMe = new(@"(?<=\p{L} )h[aei]ll?ow?,? ?(?:t[ .]?v|pilot)\b", I);

    public static string Tidy(string t) => Regex.Replace(Regex.Replace(t, @"\s+", " "), @"^[ ,.!?]+|[ ,.!?]+$", "");

    /// <summary>What follows the name; "" when it was only the name; null when the name was not said. `music`: it may stand in the middle of a song.</summary>
    public static string? Wake(string heard, bool music = false)
    {
        heard = heard.Trim();
        if (Only.IsMatch(heard)) return "";
        var m = Name.Match(heard);
        if (m.Success) return Tidy(heard[m.Length..]);
        m = Near.Match(heard);
        if (m.Success) return Tidy(heard[m.Length..]);
        if (!music) return null;
        var x = NotMe.Replace(heard, q => new string('_', q.Length));
        string? w = null;
        foreach (Match q in Inside.Matches(x)) w = Tidy(heard[(q.Index + q.Length)..]);
        if (w == null) foreach (Match q in InsideNear.Matches(x)) w = Tidy(heard[(q.Index + q.Length)..]);
        return w;
    }

    static string Words(string t) => Regex.Replace(Regex.Replace(t.ToLowerInvariant(), @"[^\p{L}\p{N}']+", " "), @"\s+", " ").Trim();
    /// <summary>Whether the ear only heard Halo's own voice.</summary>
    public static bool Echo(string heard, string saying)
    {
        if (saying.Length == 0) return false;
        var own = Words(saying).Split(' ').ToHashSet(); var w = Words(heard).Split(' ');
        var order = Wake(heard);
        return w.Count(own.Contains) >= Math.Ceiling(w.Length * (order is { Length: > 0 } ? .85 : .6));
    }
    public static bool Shares(string heard, string saying) { var own = Words(saying).Split(' ').ToHashSet(); return saying.Length > 0 && Words(heard).Split(' ').Any(own.Contains); }

    static readonly Regex YesWords = new(@"^(?:yes|yeah|yep|yup|sure|ok|okay|do it|go ahead|send it|send|please do|of course|absolutely|correct|right|confirm)(?: (?:please|yes|do it|send it|go ahead|halo))*$", I), NoWords = new(@"^(?:no|nope|don't|do not|stop|cancel|never ?mind|wait|not now|leave it)\b.*$", I);
    /// <summary>true, false, or null when it is neither.</summary>
    public static bool? Answer(string t) { t = Words(t); return NoWords.IsMatch(t) ? false : YesWords.IsMatch(t) ? true : null; }
    public static bool Stop(string t) => Regex.IsMatch(Words(t), @"^(?:stop|cancel|halt|never ?mind|be quiet|quiet|shut up|enough|stop (?:it|that|please))$", I);
    public static bool Question(string t) => Regex.IsMatch(Words(t), @"^(?:what|who|when|where|how|why|which|is|are|do|does|did|can i|tell me|explain)\b", I);
    /// <summary>A clear order, for when the name need not be said again.</summary>
    public static bool Command(string t) => Regex.IsMatch(Tidy(t), @"^(?:please |can you |could you )?(?:" + Verbs + @")\b", I);
}
