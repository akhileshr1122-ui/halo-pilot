package com.haloapps.pilot;

import java.util.Locale;
import java.util.regex.Pattern;

/** What needs the user's yes, and what is off limits. Decided here by the app, whatever Claude says. */
final class Rules {
    static final String NONE = "", SEND = "send", PAY = "pay", DELETE = "delete", SETTINGS = "settings", OTHER = "other";

    private static Pattern words(String w) { return Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])(?:" + w + ")(?![\\p{L}\\p{M}\\p{N}])"); }

    private static final Pattern PAYS = words("pay|pay now|buy|buy now|purchase|order now|place order|place your order|place bid|bid|checkout|check out|subscribe|book|book now|reserve|donate|tip|top up|transfer|send money|request money|withdraw|deposit|rent|start trial|start free trial|payer|acheter|commander|réserver|pagar|comprar|भुगतान|खरीदें|చెల్లించండి|కొనండి");
    private static final Pattern DELETES = words("delete|remove|erase|discard|trash|unsend|uninstall|clear all|clear data|clear history|clear storage|clear chat|empty bin|empty trash|format|factory reset|reset|block|unfriend|leave|supprimer|retirer|effacer|eliminar|borrar|हटाएं|हटाएँ|मिटाएं|తొలగించు");
    private static final Pattern SENDS = words("send|post|share|publish|tweet|submit|call|video call|voice call|dial|go live|invite|envoyer|publier|partager|appeler|enviar|publicar|compartir|भेजें|भेजो|साझा करें|कॉल|పంపు|పంపండి|షేర్|కాల్");
    private static final Pattern CHANGES = words("install|update|get|enable|disable|turn on|turn off|allow|accept|agree|i agree|confirm|sign out|log out|logout|save|apply|grant|activate|deactivate|installer|installeren|instalar|इंस्टॉल|ఇన్‌స్టాల్");
    private static final Pattern PRICE = Pattern.compile("(?:[$€£₹]|\\b(?:cad|usd|inr|rs)\\b\\.?)\\s?\\d|\\d\\s?(?:[$€£₹]|\\b(?:cad|usd|inr)\\b)");
    private static final Pattern ID = words("send|sends|submit|pay|payment|buy|purchase|checkout|delete|remove|uninstall|publish|dial|install");

    /** The words in a view's name: "btnSend_message" is "btn send message". */
    static String idWords(String id) { return id.replaceAll("^.*/", "").replaceAll("(\\p{Ll})(\\p{Lu})", "$1 $2").replaceAll("[^\\p{L}\\p{N}]+", " ").trim().toLowerCase(Locale.ROOT); }

    /** Why pressing this needs the user's yes, or NONE. `label`: what a person sees or hears for it. */
    static String risk(String label, String id, boolean button, boolean onOff, String app) {
        String s = label.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim(), name = idWords(id);
        boolean settings = settingsApp(app);
        if (settings && (onOff || button)) return SETTINGS;
        if (s.isEmpty() && name.isEmpty()) return OTHER;
        // On a long line, such as a message in a list, these words are only talk. There, only the first words count.
        String look = button || s.split(" ").length <= 4 ? s : String.join(" ", java.util.Arrays.copyOf(s.split(" "), 2));
        if (PAYS.matcher(look).find() || button && PRICE.matcher(s).find()) return PAY;
        if (DELETES.matcher(look).find()) return DELETE;
        if (SENDS.matcher(look).find()) return SEND;
        if (CHANGES.matcher(look).find()) return SETTINGS;
        if (ID.matcher(name).find()) return name.matches(".*\\b(pay|payment|buy|purchase|checkout)\\b.*") ? PAY : name.matches(".*\\b(delete|remove|uninstall)\\b.*") ? DELETE : name.matches(".*\\binstall\\b.*") ? SETTINGS : SEND;
        return NONE;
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
