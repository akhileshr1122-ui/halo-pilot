package com.haloapps.pilot;

import java.util.Locale;
import java.util.regex.Pattern;

/** What needs the user's yes, and what is off limits. Decided here by the app, whatever Claude says. */
final class Rules {
    static final String NONE = "", SEND = "send", PAY = "pay", DELETE = "delete", SETTINGS = "settings", OTHER = "other";

    private static Pattern words(String w) { return Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])(?:" + w + ")(?![\\p{L}\\p{M}\\p{N}])"); }

    /** Words a button starts with when it does the thing itself. What only opens a page, such as "Checkout" or a listing with a price, is not here. */
    private static Pattern starts(String w) { return Pattern.compile("^(?:" + w + ")(?![\\p{L}\\p{M}\\p{N}]).*"); }

    private static final Pattern PAYS = starts("pay|pay now|quick pay|swipe to pay|slide to pay|confirm (?:and|&) pay|(?:confirm|complete|finish|make) (?:the |your )?(?:order|purchase|payment|booking|reservation)|agree (?:and|&) (?:pay|book|subscribe)|1-click|one-click|buy|purchase|order now|place (?:my |your |an? |the )?(?:order|bid)|bid|subscribe|book now|book|book (?:it|and pay)|reserve|reserve now|donate|send (?:money|payment)|request money|transfer|withdraw|deposit|add money|top up|start (?:my |your )?(?:free )?trial|payer|acheter|commander|(?:issue |process |confirm |approve |make )?(?:a |the )?refund(?! (?:policy|status|request|details|history|reason|info))|réserver|pagar|comprar|भुगतान|खरीदें|చెల్లించండి|కొనండి");
    private static final Pattern DELETES = starts("delete|remove|erase|discard|trash|move to (?:trash|bin)|unsend|uninstall|clear (?:all|data|history|storage|chat)|empty (?:bin|trash)|format|factory reset|reset|block|unfriend|leave|supprimer|retirer|effacer|eliminar|borrar|हटाएं|हटाएँ|मिटाएं|తొలగించు");
    private static final Pattern SENDS = starts("send|post|share|publish|tweet|submit|call|video call|voice call|dial|go live|invite|apply now|submit application|envoyer|publier|partager|appeler|enviar|publicar|compartir|भेजें|भेजो|साझा करें|कॉल|పంపు|పంపండి|షేర్|కాల్");
    private static final Pattern CHANGES = starts("install|update|enable|disable|turn on|turn off|allow|accept|agree|i agree|confirm|sign out|log out|logout|grant|activate|deactivate|installer|installeren|instalar|इंस्टॉल|ఇన్‌స్టాల్");
    /** These begin with one of the words above and still do no harm. */
    private static final Pattern HARMLESS = Pattern.compile("^(?:submit (?:query|search)|(?:remove|clear|reset|delete) (?:the |all |this )?(?:filters?|search|text|query|input|field|sort)|clear|buy (?:and|&) sell.*|post(?:al)? (?:code|office).*|call of .*|book (?:club|details?|cover|\\d).*|books?(?:, (?:tab|category).*)|share(?:d)? with.*|posts?, tab.*|format(?:ted|ting)? .*|block \\d.*|leave (?:a )?(?:review|comment|note)|update(?:s|d)?,? (?:tab|\\d|on|at).*|subscribe(?:d|rs?).*|transfer(?:red|s).*|(?:accept|reject|allow) (?:only )?(?:essential|necessary|no) cookies|reject all|decline.*)$");
    private static final Pattern PRICE = Pattern.compile("(?:[$€£₹]|\\b(?:cad|usd|inr|rs)\\b\\.?|[a-z]{2}\\$)\\s?\\d|\\d\\s?(?:[$€£₹]|\\b(?:cad|usd|inr)\\b)"), ONLY_PRICE = Pattern.compile("^(?:(?:continue|get|try|from)?[ ·:,-]*)?(?:[a-z]{0,3}\\s?[$€£₹]|(?:cad|usd|inr|rs)\\.?)\\s?[\\d.,]+(?:\\s?/ ?\\w+)?$");
    private static final Pattern ID = words("send|sends|submit|pay|payment|buy|purchase|delete|remove|uninstall|publish|dial|install");

    /** The words in a view's name: "btnSend_message" is "btn send message". */
    static String idWords(String id) { return id.replaceAll("^.*/", "").replaceAll("(\\p{Ll})(\\p{Lu})", "$1 $2").replaceAll("[^\\p{L}\\p{N}]+", " ").trim().toLowerCase(Locale.ROOT); }

    private static final Pattern COSTS = Pattern.compile("(?i)\\b(?:pay|pays|payment|charge|charged|purchase|buy|debit|debited)\\b"), GONE = Pattern.compile("(?i)\\b(?:delete|deleted|remove|removed|erase|erased|permanently|undone|discard|cancel (?:this|the|your|all|order|po))\\b");
    private static final Pattern GRAVES = Pattern.compile("(?i)(?:delete|remove|close|deactivate|cancel|erase|wipe|reset|supprimer|eliminar)\\b.{0,30}\\b(?:accounts?|all|everything|stores?|shops?|users?|workspaces?|subscriptions?|databases?|websites?|sites?)|permanently|for good|factory reset|(?:can(?:not|[\\'’]t| not)|won[\\'’]t be able to) (?:be )?(?:undone|undo|recovered?|restored?)|(?:accept|agree|sign)\\b.{0,30}\\b(?:terms|contracts?|agreements?)|(?:grant|give)\\b.{0,25}\\b(?:access|permission)|^(?:uninstall|format|factory|install)\\b|\\brefund(?:s|ed)? (?:the |this |an? )?(?:order|customer|payment|amount|[$€£₹]|[\\d.,]+ )");
    /** What a bot asks about even when it works on its own, besides money: what cannot be taken back, or gives something away for long. */
    static boolean grave(String text) { return GRAVES.matcher(text).find(); }
    /** What a page's own question is about: money, deleting, or just sending. */
    static String said(String text) { return COSTS.matcher(text).find() ? PAY : GONE.matcher(text).find() ? DELETE : SEND; }
    /** The user's yes to a click covers the page's own question, unless that turns out to be about money or deleting. */
    static boolean same(String text, String risk) { String s = said(text); return s.equals(SEND) || s.equals(risk); }

    /** Why pressing this needs the user's yes, or NONE. `label`: what a person sees or hears for it. */
    static String risk(String label, String id, boolean button, boolean onOff, String app) {
        String s = label.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim(), name = idWords(id);
        boolean settings = settingsApp(app);
        if (settings && (onOff || button)) return SETTINGS;
        if (s.isEmpty() && name.isEmpty()) return OTHER;
        if (HARMLESS.matcher(s).matches()) return NONE;
        int long_ = s.split(" ").length;
        // A listing, a message or a mail is long, whatever it starts with; a button that acts is short. Some apps call everything a button.
        boolean listing = long_ > 7 || s.contains(" · ") && long_ > 4;
        if (listing) return button && s.matches("^(?:pay|place (?:your )?order|confirm and pay|delete|send)\\b.*") && long_ < 14 ? (s.startsWith("delete") ? DELETE : s.startsWith("send") ? SEND : PAY) : NONE;
        if (PAYS.matcher(s).matches() || button && ONLY_PRICE.matcher(s).matches()) return PAY;
        if (DELETES.matcher(s).matches()) return DELETE;
        if (SENDS.matcher(s).matches()) return SEND;
        if (CHANGES.matcher(s).matches()) return SETTINGS;
        if (ID.matcher(name).find() && (s.isEmpty() || button && long_ < 4)) return name.matches(".*\\b(pay|payment|buy|purchase)\\b.*") ? PAY : name.matches(".*\\b(delete|remove|uninstall)\\b.*") ? DELETE : name.matches(".*\\binstall\\b.*") ? SETTINGS : SEND;
        return NONE;
    }

    /** What Claude says a step does, when the words on the button say nothing. Opening, looking and saving need no yes, even if Claude is careful. */
    static String claim(String claimed, String label) {
        String c = claimed.toLowerCase(Locale.ROOT), s = label.toLowerCase(Locale.ROOT).trim();
        if (c.isEmpty() || c.equals("none") || c.equals("null")) return NONE;
        if (c.equals(PAY) || c.equals(SEND) || c.equals(DELETE)) {
            if (s.matches("(?:save|saved|unsave|bookmark|like|favou?rite|add to (?:wish ?list|favou?rites|saved|cart|basket)|search|open|view|see|show|next|back|close|menu|more|filters?|sort|play|details?|photo|image)\\b.*") || PRICE.matcher(s).find() && s.split(" ").length > 2 && !PAYS.matcher(s).matches()) return NONE;
            return c;
        }
        return c.equals(SETTINGS) ? SETTINGS : NONE;
    }

    /** Money can only be spent where the screen speaks of paying. Then a claim that a step pays is not believed elsewhere, such as in a list of rooms. */
    private static final Pattern SPENDS = Pattern.compile("(?is).*\\b(?:check ?out|payments?|pay|paying|order (?:total|summary|now)|place (?:your |my )?order|sub ?total|total(?: due| amount)?:?|billing|card (?:number|ending)|credit card|debit card|visa|mastercard|paypal|google pay|apple pay|interac|e-?transfer|upi|wallet|purchase|subscri(?:be|ption)|free trial|donate|tip|bid|paiement|payer|commande|caisse|carte de cr[ée]dit|pago|pagar|tarjeta)\\b.*");
    static boolean money(String screen) {
        long other = screen.chars().filter(c -> c > 0x36f && Character.isLetter(c)).count(), all = screen.chars().filter(Character::isLetter).count();
        // Nothing to read, or a script that these words do not cover: then the claim counts.
        return screen.isBlank() || other * 8 > all || SPENDS.matcher(screen).matches();
    }

    /** Whether a box is for searching. Then Enter only looks something up. */
    static boolean searchBox(String label, String id) {
        return (label + " " + idWords(id)).toLowerCase(Locale.ROOT).matches(".*\\b(?:search|find|look ?up|filter|what do you want to (?:listen|play|watch).*|where to|enter (?:a )?(?:location|city|address|url)|url|omnibox|query|rechercher|buscar)\\b.*") && !label.toLowerCase(Locale.ROOT).matches(".*\\b(?:message|reply|comment|caption)\\b.*");
    }

    // android.view.inputmethod.EditorInfo and android.text.InputType, spelled out so that this file runs in plain tests.
    private static final int SEARCH = 3, GO = 2, NEXT = 5, PREVIOUS = 7;

    /** Enter can send a message. Only searching, moving to the next box and opening a web address go without asking. */
    static boolean enterAsks(int action, int inputType) {
        boolean address = (inputType & 0xf) == 1 && (inputType & 0xff0) == 0x10;
        return !(action == SEARCH || action == NEXT || action == PREVIOUS || action == GO && address);
    }

    /** Text boxes that hold a password or a PIN. */
    static boolean secret(int inputType) {
        int v = inputType & 0xfff;
        return v == 0x81 || v == 0x91 || v == 0xe1 || v == 0x12;
    }

    static boolean settingsApp(String app) { return app.equals("com.android.settings") || app.startsWith("com.samsung.android") && app.contains("setting") || app.equals("com.samsung.android.lool"); }

    /** Never kept in what Halo knows. */
    static boolean tooPrivate(String t) {
        return t.toLowerCase(Locale.ROOT).matches(".*\\b(?:password|passcode|pin (?:is|code|number)|my pin|cvv|cvc|security code|otp|one[- ]time code|card number|account number|sin (?:is|number)|social insurance|social security|passport number|aadhaar)\\b.*") || t.replaceAll("[ -]", "").matches(".*\\d{13,19}.*");
    }

    /** Pop-ups that ask for the phone's owner: permissions and installs. */
    static boolean yours(String app) { return app.endsWith(".permissioncontroller") || app.endsWith(".packageinstaller"); }

    private static final String[] MONEY = {"com.td", "com.rbc.", "com.bmo.", "com.cibc.", "com.scotiabank.", "ca.tangerine.", "ca.bnc.", "com.desjardins.", "ca.hsbc.", "com.eqbank.", "com.simplicite.", "com.wealthsimple", "com.neofinancial", "ca.koho",
        "com.questrade", "com.interac", "com.paypal.", "com.venmo", "com.squareup.cash", "com.transferwise", "com.revolut", "com.remitly", "com.westernunion", "com.robinhood", "com.coinbase", "com.binance", "co.mona.", "com.kraken", "io.metamask",
        "com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa", "com.samsung.android.spay", "net.one97.paytm", "com.phonepe.", "in.org.npci.", "in.amazon.mshop.pay", "com.dreamplug.", "com.mobikwik", "com.sbi.", "com.sbi", "com.csam.icici", "com.snapwork.hdfc", "com.hdfcbank", "com.axis.", "com.msf.kbank", "com.zerodha.", "com.nextbillion.groww"};
    private static final String[] KEYS = {"com.termux", "com.google.android.apps.authenticator", "com.azure.authenticator", "com.authy", "com.onepassword", "com.agilebits.onepassword", "com.x8bit.bitwarden", "com.lastpass", "com.dashlane", "com.samsung.android.samsungpass", "com.samsung.android.authfw", "org.keepass", "com.kunzisoft.keepass"};
    private static final Pattern BANK = words("bank|banks|banking|banque|credit union|wallet|authenticator|password manager|बैंक|బ్యాంక్"), POWER = words("power\\s?bank|food bank|blood bank");

    /** Always off limits: money apps, password apps, and Termux, which could run anything. */
    static boolean never(String app, String name) {
        String a = app.toLowerCase(Locale.ROOT), n = name.toLowerCase(Locale.ROOT);
        for (String m : MONEY) if (a.equals(m) || a.startsWith(m.endsWith(".") ? m : m + ".") || m.length() > 12 && a.startsWith(m)) return true;
        for (String k : KEYS) if (a.startsWith(k)) return true;
        return BANK.matcher(n).find() && !POWER.matcher(n).find();
    }
}
