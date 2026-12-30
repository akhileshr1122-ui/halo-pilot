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

    const string Sounds = @"(?:(?:hey|ok|okay|hi)[ ,.]+)?(?:h?[aeiou]+[iy]?[lr]+(?:o|ow|a|e|er|or|os|u|oh)?|[fghjkpty][aeo][iy]?l+(?:o|ow|a)|he(?:y|e)? ?lo(?:w|ok)?|how low|a lot|aloha|allow|health|hail|hero|hollow|follow|fellow|yellow|hallway)";
    static readonly Regex Near2 = new("^" + Sounds + @"[ ,.!?]+(.+)$", I), Any = new(@"(?<![\p{L}])(?:h[aeiou]+[iy]?[lr]+(?:o|ow|a|e|er|or|os|u|oh)?|[aeo]l+(?:o|ow)|hey ?lo(?:w|ok)?)(?![\p{L}])", I);
    /// <summary>Something that sounds like the name, right before an order that the PC knows: "follow, open notepad".</summary>
    public static string? Loose(string heard, Func<string, bool> known) { var m = Near2.Match(heard.Trim()); if (!m.Success) return null; var r = Tidy(m.Groups[1].Value); return known(r) && Meant(r, known) == For.Me ? r : null; }
    /// <summary>Whether the name may be in it.</summary>
    public static bool Perhaps(string heard) => Any.IsMatch(heard) || Near2.IsMatch(heard.Trim());

    static string Words(string t) => Regex.Replace(Regex.Replace(t.ToLowerInvariant(), @"[^\p{L}\p{N}']+", " "), @"\s+", " ").Trim();
    /// <summary>Whether the ear only heard Halo's own voice.</summary>
    public static bool Echo(string heard, string saying)
    {
        if (saying.Length == 0) return false;
        var own = Words(saying).Split(' ').ToHashSet(); var w = Words(heard).Split(' ');
        var order = Wake(heard);
        return w.Count(own.Contains) >= Math.Ceiling(w.Length * (order is { Length: > 0 } ? .85 : .6));
    }
    /// <summary>While Halo speaks: nearly all words are from what it says.</summary>
    public static bool Mostly(string heard, string saying) { var own = Words(saying).Split(' ').ToHashSet(); var w = Words(heard).Split(' '); return w.Count(own.Contains) >= Math.Ceiling(w.Length * .8); }
    /// <summary>Just after Halo spoke: only its very words in a row are its own voice. "The small one" is an answer to "the small or the big box?".</summary>
    public static bool Tail(string heard, string said) => Words(heard) is { Length: > 0 } h && (" " + Words(said) + " ").Contains(" " + h + " ");
    public static bool Shares(string heard, string saying) { var own = Words(saying).Split(' ').ToHashSet(); return saying.Length > 0 && Words(heard).Split(' ').Any(own.Contains); }

    static readonly Regex YesWords = new(@"^(?:yes|yeah|yep|yup|sure|ok|okay|do it|go ahead|send it|send|please do|of course|absolutely|correct|right|confirm)(?: (?:please|yes|do it|send it|go ahead|halo))*$", I), NoWords = new(@"^(?:no|nope|don't|do not|stop|cancel|never ?mind|wait|not now|leave it)\b.*$", I);
    /// <summary>true, false, or null when it is neither.</summary>
    public static bool? Answer(string t) { t = Words(t); return NoWords.IsMatch(t) ? false : YesWords.IsMatch(t) ? true : null; }
    public static bool Stop(string t) => Regex.IsMatch(Words(t), @"^(?:stop|cancel|halt|never ?mind|be quiet|quiet|shut up|enough|stop (?:it|that|please))$", I);
    public static bool Question(string t) => Regex.IsMatch(Words(t), @"^(?:what|who|when|where|how|why|which|is|are|do|does|did|can i|tell me|explain)\b", I);
    /// <summary>A clear order, for when the name need not be said again.</summary>
    public static bool Command(string t) => Regex.IsMatch(Tidy(t), @"^(?:please |can you |could you )?(?:" + Verbs + @")\b", I);

    // ---- Meant for Halo, or for someone in the room? The same rules as in the phone app, and from Optimus AI before it.

    public enum For { Me, Maybe, Others }
    static readonly HashSet<string> Small = ("the of and to is it you that this these those we i they she him her his my your our their its what when where who why how which there here are were be been being have had does did done can could would should might must may not but if then than because for from with without about into onto over under after before between at by up out down off again just only very really actually also too now today tomorrow yesterday still even much many more most some any all every each other another same such few first second last next new good great right sure okay ok yes yeah well like know think want need get got getting go going went make made take give let tell told say said see look help use used using work works working thing things something anything nothing everything someone anyone people time way lot kind bit back one two three don doesn didn isn aren wasn weren won wouldn couldn shouldn haven hasn hadn ll ve re please thanks thank hi hello hey sorry maybe probably already always never through around while until them us").Split(' ').ToHashSet();
    /// <summary>Speech in another language: it lacks the small words of English.</summary>
    public static bool Foreign(string t)
    {
        int all = 0, small = 0;
        foreach (var x in Regex.Split(t.Trim(), @"\s+"))
        {
            if (x.Any(c => char.IsLetter(c) && c > 0x24F)) return true;
            var w = Regex.Replace(x.Split('\'', '’')[0].ToLowerInvariant(), @"[^\p{L}]", "");
            if (w.Length == 0) continue;
            all++; if (Small.Contains(w)) small++;
        }
        return all >= 5 && small < all * .15f;
    }
    static readonly Regex Filler = new(@"^(?:(?:yeah|yes|yep|no|nope|okay|ok|oh|ah|hmm+|um+|uh+|haha|well|so|but|and|then|because|anyway|really|right|exactly|sure|sorry|bye|hey|hi|hello|hang on|hold on|one (?:second|sec|minute)|wait|now|babe|baby|honey|dear|bro|dude|man|mom|mum|dad|amma|nanna|guys)\b[ ,.!?]*)+", I);
    static readonly Regex States = new(@"^(?:i|i'm|i've|i'll|i'd|we|we're|we've|we'll|they|they're|he|he's|he'll|she|she's|she'll|it|it's|that's|that|you|you're|you've|you'll|my|his|her|our|their|there's|this is|these are|let's|lets|nobody|everybody|everyone|someone|somebody|people)\b.*$", I);
    static readonly Regex Wishes = new(@"^(?:i (?:want|need|would like|wanna|wish)|i'd like|you (?:can|could|should|need to|have to))\b.*$", I);
    static readonly Regex AsksThem = new(@".*\b(?:(?:do|are|were|did|have|had|will|would|should|don't|didn't|aren't|won't|can't|haven't) you|you (?:say|said|mean|meant|want|eat|ate|come|coming|go|going|doing|did|remember|feel|like|done|ready|okay|hungry|tired|sure|there|guys|both|all))\b.*$", I);
    static readonly Regex Them = new(@".*\b(?:he|she|they|him|them|we|us|your|yours|yourself|you guys)\b.*", I);
    static readonly Regex ToThem = new(@"^(?:(?:call|ask|text) your\b|come|bring|pass|hurry|eat|drink|sit|stand|listen|guess|relax|calm|careful|give (?:me (?:a (?:second|sec|minute|moment|break|hug|hand)|that|your|one)|him|her|it)|take (?:it|care|your|a seat|this|that|him|her)|go (?:ahead|on|away|get|and|wash|eat|there|inside|outside|upstairs|downstairs|to (?:sleep|bed|your|the (?:kitchen|bathroom|door|car|shop|store)))|look (?:at (?:him|her|them|you|me|the (?:dog|cat|baby|kid|kids|bird|sky|car))|who)|what(?:'s| is) up|what happened|how (?:are|was) |how come|no way|are |were |did |have |do you|don't |why (?:not|did|are|do|is (?:he|she))|put (?:it|that|this|the|your|on your)|wash|clean|get (?:me|up|in|out|off|it|your)|leave (?:it|me|that)|let (?:me|him|her|us|them|it|go)|shut|stay|try (?:it|this|that)|tell me (?:honestly|again|later)).*$", I);
    static readonly Regex Things = new(@"^(?:open|close|take|make|check|start|set|turn|add|order|call|find|pause|show|play)\b.*\b(?:door|doors|window|fridge|gate|curtains?|tap|stove|oven|shoes|dishes|dinner|lunch|breakfast|tea|coffee|water|salt|plates?|chairs?|bag|car|keys|jacket|coat|baby|kids?|dog|cat|bed|outside|with (?:the|your|my) (?:dog|cat|kids?|friends?|toys?|brother|sister))$", I);
    static readonly Regex Clear = new(@"^(?:please )?(?:open|launch|search|scroll|play|pause|set|turn|show|find|start|read|write|check|add|make|create|book|order|reply|close|switch|navigate|remind|text|message|call|send|translate|summari[sz]e|explain|download|save|copy|delete|type|paint|draw|watch|compare|cancel|stop|google)\b.+$", I);

    /// <summary>For words without the name, when the user may be talking to other people as well. `known`: whether the PC can do it by itself.</summary>
    public static For Meant(string said, Func<string, bool> known)
    {
        var t = Tidy(said).ToLowerInvariant().Replace('’', '\'');
        if (Stop(t)) return For.Me;
        var r = Filler.Replace(t, "", 1);
        if (r.Length == 0) return For.Others;
        r = Regex.Replace(r, "^(?:can|could|will|would) you (?:please )?(?=(?:" + Verbs + @"|explain|translate|help|summari[sz]e|download|save)\b)", "");
        // Children are told that too.
        if (Regex.IsMatch(r, "^(?:go to sleep|good ?night)$")) return For.Others;
        bool act = known(r), order = act || Clear.IsMatch(r);
        if (!order && Foreign(r)) return For.Others;
        if (Regex.IsMatch(r, @"^(?:tell me (?:when|if|once|about|what|which|who|how|where|why|the)|let me know|warn me|notify me|alert me|keep an eye|help me|teach me)\b")) return Them.IsMatch(r) && !Regex.IsMatch(r, @"^(?:tell me (?:when|if|once)|let me know)\b") ? For.Others : For.Me;
        if (Things.IsMatch(r) || ToThem.IsMatch(r) && !act) return For.Others;
        bool letter = Regex.IsMatch(r, @"^(?:text|message|send|reply|write|type|email|remind|call|tell|search|translate|play|watch)\b.+");
        if (!letter && AsksThem.IsMatch(r)) return Regex.IsMatch(r, @"^(?:what|who|how|where|which) .*\byou (?:see|think|know)\b") ? For.Maybe : For.Others;
        if (!act && States.IsMatch(r)) return Wishes.IsMatch(r) && !Them.IsMatch(r) ? For.Maybe : For.Others;
        if (act) return For.Me;
        if (!letter && Them.IsMatch(r)) return For.Others;
        if (order) return For.Me;
        if (Regex.IsMatch(r, @"^(?:what|who|whose|when|where|which|how (?:many|much|long|old|far|tall|big|do i|do|does|to)|why|explain|define|is|does|can i)\b.+")) return For.Me;
        return r.Contains(' ') ? For.Maybe : For.Others;
    }

    /// <summary>The order in it. After one is given, people often go on talking to someone else in the same breath.</summary>
    public static string Order(string said, Func<string, bool> known)
    {
        var t = Tidy(said);
        if (Regex.IsMatch(t, @"^(?:please |can you |could you )?(?:text|message|send|reply|write|type|email|mail|remind|note|tell|translate|remember|add)\b", I)) return t;
        var p = Regex.Split(t, @"(?<=[.!?])\s+|,? (?=(?:yeah|yes|anyway|haha),? )|, (?=(?:so|and|but|because) (?:i|he|she|they|we|you)\b)", I);
        if (p.Length < 2 || Meant(p[0], known) != For.Me) return t;
        var b = p[0];
        for (int i = 1; i < p.Length; i++) { if (Meant(p[i], known) == For.Others) break; b += " " + p[i]; }
        return Tidy(b);
    }

    /// <summary>A word in between while Halo works: a correction or an addition, not talk.</summary>
    public static bool Steers(string said) { var t = Tidy(said).ToLowerInvariant().Replace('’', '\''); return Regex.IsMatch(t, @"^(?:(?:no[ ,.]+)?(?:not (?:that|this|the)|the (?:other|first|second|third|last|next|left|right|top|bottom|blue|red|green|cheaper|cheapest|bigger|smaller|newer|older)|instead|actually|also|use|choose|pick|select|skip|don't|do not|wrong|wait|undo|go back|try|tap|press|click|scroll|make it|change it|that one|this one|and then|then|only|under|below|above|with|without)\b.*)$") && !AsksThem.IsMatch(t) && !Them.IsMatch(t) && !Foreign(t); }

    /// <summary>The order after the name in the middle of other talk: "so I told him, Halo, pause the music". Only a clear one counts.</summary>
    public static string? Amid(string heard, Func<string, bool> known) { var w = Wake(heard, true); if (string.IsNullOrEmpty(w)) return null; w = Order(w, known); return (known(w) || Clear.IsMatch(w)) && Meant(w, known) == For.Me ? w : null; }
}
