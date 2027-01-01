using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>What needs the user's yes, and what is off limits. Decided here by the app, whatever Claude says. The same words as in the phone app.</summary>
public static class Rules
{
    public const string None = "", Send = "send", Pay = "pay", Delete = "delete", Settings = "settings";
    const RegexOptions O = RegexOptions.IgnoreCase | RegexOptions.CultureInvariant;
    static Regex Starts(string w) => new("^(?:" + w + ")(?![\\p{L}\\p{M}\\p{N}]).*", O);
    static readonly Regex Pays = Starts("pay|pay now|quick pay|swipe to pay|slide to pay|confirm (?:and|&) pay|(?:confirm|complete|finish|make) (?:the |your )?(?:order|purchase|payment|booking|reservation)|agree (?:and|&) (?:pay|book|subscribe)|1-click|one-click|buy|purchase|order now|place (?:my |your |an? |the )?(?:order|bid)|bid|subscribe|book now|book|book (?:it|and pay)|reserve|reserve now|donate|send (?:money|payment)|request money|transfer|withdraw|deposit|add money|top up|start (?:my |your )?(?:free )?trial|payer|acheter|commander|(?:issue |process |confirm |approve |make )?(?:a |the )?refund(?! (?:policy|status|request|details|history|reason|info))|réserver|pagar|comprar|भुगतान|खरीदें|చెల్లించండి|కొనండి");
    static readonly Regex Deletes = Starts("delete|remove|erase|discard|trash|move to (?:trash|bin)|unsend|uninstall|clear (?:all|data|history|storage|chat)|empty (?:bin|trash)|format|factory reset|reset|block|unfriend|leave|supprimer|retirer|effacer|eliminar|borrar|हटाएं|हटाएँ|मिटाएं|తొలగించు");
    static readonly Regex Sends = Starts("send|post|share|publish|tweet|submit|call|video call|voice call|dial|go live|invite|apply now|submit application|envoyer|publier|partager|appeler|enviar|publicar|compartir|भेजें|भेजो|साझा करें|कॉल|పంపు|పంపండి|షేర్|కాల్");
    static readonly Regex Changes = Starts("install|update|enable|disable|turn on|turn off|allow|accept|agree|i agree|confirm|sign out|log out|logout|grant|activate|deactivate|installer|installeren|instalar|इंस्टॉल|ఇన్‌స్టాల్");
    static readonly Regex Harmless = new("^(?:" + "^(?:submit (?:query|search)|(?:remove|clear|reset|delete) (?:the |all |this )?(?:filters?|search|text|query|input|field|sort)|clear|buy (?:and|&) sell.*|post(?:al)? (?:code|office).*|call of .*|book (?:club|details?|cover|\\d).*|books?(?:, (?:tab|category).*)|share(?:d)? with.*|posts?, tab.*|format(?:ted|ting)? .*|block \\d.*|leave (?:a )?(?:review|comment|note)|update(?:s|d)?,? (?:tab|\\d|on|at).*|subscribe(?:d|rs?).*|transfer(?:red|s).*|(?:accept|reject|allow) (?:only )?(?:essential|necessary|no) cookies|reject all|decline.*)$" + ")$", O);
    static readonly Regex Spends = new("(?is).*\\b(?:check ?out|payments?|pay|paying|order (?:total|summary|now)|place (?:your |my )?order|sub ?total|total(?: due| amount)?:?|billing|card (?:number|ending)|credit card|debit card|visa|mastercard|paypal|google pay|apple pay|interac|e-?transfer|upi|wallet|purchase|subscri(?:be|ption)|free trial|donate|tip|bid|paiement|payer|commande|caisse|carte de cr[ée]dit|pago|pagar|tarjeta)\\b.*", O);
    static readonly Regex OnlyPrice = new("^(?:(?:continue|get|try|from)?[ ·:,-]*)?(?:[a-z]{0,3}\\s?[$€£₹]|(?:cad|usd|inr|rs)\\.?)\\s?[\\d.,]+(?:\\s?/ ?\\w+)?$", O);

    /// <summary>What a page's own question is about: money, deleting, or just sending.</summary>
    public static string Said(string text) => Regex.IsMatch(text, "\\b(?:pay|pays|payment|charge|charged|purchase|buy|debit|debited)\\b", RegexOptions.IgnoreCase) ? Pay : Regex.IsMatch(text, "\\b(?:delete|deleted|remove|removed|erase|erased|permanently|undone|discard|cancel (?:this|the|your|all|order|po))\\b", RegexOptions.IgnoreCase) ? Delete : Send;
    /// <summary>The user's yes to a click covers the page's own question, unless that turns out to be about money or deleting.</summary>
    public static bool Same(string text, string risk) => Said(text) is var s && (s == Send || s == risk);
    /// <summary>Why pressing this needs the user's yes, or None. `label`: what a person sees on it.</summary>
    public static string Risk(string label, bool button, bool onOff, string app)
    {
        var s = Regex.Replace(label.ToLowerInvariant(), "\\s+", " ").Trim();
        // Windows puts the keys behind the name: "Send (Ctrl+Enter)".
        s = Regex.Replace(s, " ?\\((?:ctrl|alt|shift|win|⌘|\u200e)[^)]*\\)$", "").Trim();
        if (app is "systemsettings" or "control" or "mmc" && (onOff || button) && !Regex.IsMatch(s, "^(?:back|home|system|minimi[sz]e|maximi[sz]e|restore|close|search|find a setting|more|show|expand|collapse|related|help|get help|give feedback|open navigation)\\b")) return Settings;
        if (s.Length == 0) return None;
        if (Harmless.IsMatch(s)) return None;
        int n = s.Split(' ').Length;
        if (n > 7 || s.Contains(" · ") && n > 4) return button && n < 14 && Regex.IsMatch(s, "^(?:pay|place (?:your )?order|confirm and pay|delete|send)\\b") ? s.StartsWith("delete") ? Delete : s.StartsWith("send") ? Send : Pay : None;
        if (Pays.IsMatch(s) || button && OnlyPrice.IsMatch(s)) return Pay;
        if (Deletes.IsMatch(s)) return Delete;
        if (Sends.IsMatch(s)) return Send;
        if (Changes.IsMatch(s)) return Settings;
        return None;
    }

    /// <summary>What Claude says a step does, when the words on the button say nothing.</summary>
    public static string Claim(string claimed, string label)
    {
        var c = claimed.ToLowerInvariant().Trim();
        if (c is not (Send or Pay or Delete or Settings)) return None;
        return c != Settings && Regex.IsMatch(label, "^(?:save|saved|unsave|bookmark|like|favou?rite|add to (?:wish ?list|favou?rites|saved|cart|basket)|search|open|view|see|show|next|back|close|menu|more|filters?|sort|play|details?|photo|image)\\b", O) ? None : c;
    }
    static readonly Regex Graves = new("(?:delete|remove|close|deactivate|cancel|erase|wipe|reset|supprimer|eliminar)\\b.{0,30}\\b(?:accounts?|all|everything|stores?|shops?|users?|workspaces?|subscriptions?|databases?|websites?|sites?)|permanently|for good|factory reset|(?:can(?:not|[\\'’]t| not)|won[\\'’]t be able to) (?:be )?(?:undone|undo|recovered?|restored?)|(?:accept|agree|sign)\\b.{0,30}\\b(?:terms|contracts?|agreements?)|(?:grant|give)\\b.{0,25}\\b(?:access|permission)|^(?:uninstall|format|factory|install)\\b|\\brefund(?:s|ed)? (?:the |this |an? )?(?:order|customer|payment|amount|[$€£₹]|[\\d.,]+ )", O);
    /// <summary>What a bot asks about even when it works on its own, besides money: what cannot be taken back, or gives something away for long.</summary>
    public static bool Grave(string text) => Graves.IsMatch(text);
    public static bool Money(string screen) => screen.Length == 0 || Spends.IsMatch(screen);

    public static bool SearchBox(string label) => Regex.IsMatch(label, "\\b(?:search|find|look ?up|filter|address|url|where to|enter (?:a )?(?:location|city)|query|file name|go to|rechercher|buscar)\\b", O) && !Regex.IsMatch(label, "\\b(?:message|reply|comment|caption|mail|subject)\\b", O);

    /// <summary>Whether pressing Enter may send something: only searching and plain writing go without asking.</summary>
    public static bool EnterAsks(string box, bool typed, string app) => typed && !SearchBox(box) && app is not ("notepad" or "winword" or "excel" or "powerpnt" or "onenote" or "wordpad" or "code" or "devenv" or "explorer" or "searchhost" or "notepad++" or "soffice" or "acrobat");

    /// <summary>Keys that Claude may not press without a yes.</summary>
    public static string Keys(string keys, string app)
    {
        var k = keys.ToLowerInvariant().Replace(" ", "");
        if (k is "ctrl+enter" or "ctrl+shift+enter" || k is "alt+s" && app is "outlook" or "olk") return Send;
        if (k is "delete" or "shift+delete" or "ctrl+d" && app is "explorer") return Delete;
        return None;
    }

    static readonly string[] Off = { "cmd", "powershell", "pwsh", "windowsterminal", "openconsole", "conhost", "wt", "regedit", "bash", "wsl", "mintty", "putty", "taskschd", "gpedit", "secpol", "1password", "bitwarden", "lastpass", "dashlane", "keepass", "keepassxc", "nordpass", "protonpass", "authy", "authy desktop", "credentialuibroker", "consent", "logonui", "ledger live", "exodus", "coinbase", "turbotax", "quickbooks" };
    static readonly Regex Bank = new("(?<![\\p{L}])(?:bank|banks|banking|banque|credit union|wallet|authenticator|password manager|easyweb|wealthsimple|questrade|interac|paypal|robinhood|coinbase|binance|tangerine|desjardins|scotiabank|cibc|bmo|rbc|zerodha|phonepe|paytm)(?![\\p{L}])", O), Power = new("power\\s?bank|food bank|blood bank|piggy bank|memory bank|west bank", O);
    /// <summary>Always off limits: money, passwords, and windows in which anything could be run.</summary>
    public static bool Never(string app, string title) => Off.Contains(app.ToLowerInvariant()) || Regex.IsMatch(title, "^(?:administrator: |windows powershell|command prompt|registry editor)", O) || Bank.IsMatch(title) && !Power.IsMatch(title) && !Regex.IsMatch(title, "(?:google search|bing|duckduckgo|wikipedia)", O) || app.Equals("haloPilot", StringComparison.OrdinalIgnoreCase);

    /// <summary>Never typed by Halo.</summary>
    public static bool Secret(string label) => Regex.IsMatch(label, "\\b(?:password|passcode|passwort|mot de passe|pin|cvv|cvc|security code|card number|one[- ]time|otp|verification code|social insurance|account number)\\b", O);
    public static bool TooPrivate(string t) => Regex.IsMatch(t, "\\b(?:password|passcode|pin (?:is|code|number)|my pin|cvv|cvc|security code|otp|one[- ]time code|card number|account number|sin (?:is|number)|social insurance|social security|passport number|aadhaar)\\b", O) || Regex.IsMatch(Regex.Replace(t, "[ -]", ""), "\\d{13,19}");
}
