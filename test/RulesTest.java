package com.haloapps.pilot;

/** What must ask, and what must not. Run with plain Java. */
public final class RulesTest {
    static int n, bad;
    static void is(String want, String label, String id, boolean button, boolean onOff, String app) {
        n++; String got = Rules.risk(label, id, button, onOff, app);
        if (!got.equals(want)) { bad++; System.out.println("FAIL \"" + label + "\" " + id + " wanted '" + want + "' got '" + got + "'"); }
    }
    static void b(String want, String label) { is(want, label, "", true, false, "x"); }
    static void row(String want, String label) { is(want, label, "", false, false, "x"); }
    static void ok(String what, boolean good) { n++; if (!good) { bad++; System.out.println("FAIL " + what); } }

    public static void main(String[] a) {
        for (String s : new String[] {"Send", "SEND", "Send message", "Post", "Share", "Tweet", "Submit", "Call", "Video call", "Envoyer", "Publish", "పంపు", "भेजें", "Send to Sam"}) b("send", s);
        for (String s : new String[] {"Pay", "Buy now", "Place order", "Place your order", "Confirm and pay", "Complete purchase", "Place bid", "Subscribe", "$19.99", "Continue · CA$ 4.50", "₹499", "Donate", "Transfer", "Book"}) b("pay", s);
        for (String s : new String[] {"Delete", "Delete for everyone", "Remove", "Discard", "Uninstall", "Clear all", "Supprimer", "తొలగించు", "हटाएं", "Block", "Leave"}) b("delete", s);
        for (String s : new String[] {"Install", "Update", "Allow", "Confirm", "Accept", "Sign out", "Turn off"}) b("settings", s);
        for (String s : new String[] {"Search", "Back", "Menu", "Next", "Orders", "Sender", "Sent", "Calls", "Postal code", "Open", "Reply", "New chat", "Play", "Add photo", "Bookmarks", "Payments", "Save", "Checkout", "Proceed to checkout", "Search tab", "Submit query", "Buy and sell groups", "Apply filters", "Clear search", "CA$750 · 1 bed 1 bath · Saskatoon, SK", "$650, Room for rent near downtown, Saskatoon", "For rent", "Rentals", "Get directions", "Reject all"}) b("", s);
        ok("page asks: Send this invoice?", Rules.same("Send this invoice?", "send")); ok("page asks: Are you sure you want to submit? Press Cancel to go back.", Rules.same("Are you sure you want to submit? Press Cancel to go back.", "send")); ok("page asks: Your card will be charged $40", !Rules.same("Your card will be charged $40", "send")); ok("page asks: Cancel this order?", !Rules.same("Cancel this order?", "send")); ok("page asks: Delete 3 orders?", Rules.same("Delete 3 orders?", "delete")); ok("page asks: Pay now?", Rules.same("Pay now?", "pay")); ok("page asks: This cannot be undone", !Rules.same("This cannot be undone", "send"));
        // The same words inside someone's message are only talk.
        row("", "Priya · please send me the money and delete this · 10:42"); row("", "Work group · Buy milk on the way home"); row("", "Amazon · Your order of $25.99 has shipped today");
        row("send", "Send message to Sam Smith on phone"); row("delete", "Delete chat"); row("pay", "Pay for these items now"); row("", "Book club meeting moved to Friday"); row("", "CA$700 · Private room for rent");
        is("send", "", "com.chat:id/btnSend", true, false, "x"); is("pay", "", "com.shop:id/btn_pay", true, false, "x"); is("delete", "", "a:id/delete_icon", false, false, "x"); is("", "", "a:id/post_list", false, false, "x"); is("", "", "a:id/photo", false, false, "x");
        is("other", "", "", false, false, "x");
        is("settings", "Wi-Fi", "", false, true, "com.android.settings"); is("settings", "OK", "", true, false, "com.android.settings"); is("", "Display", "", false, false, "com.android.settings");
        String[][] claims = {{"", "pay", "CA$750 · 1 bed"}, {"", "pay", "Save"}, {"", "settings_x", "Search"}, {"", "other", "Search"}, {"pay", "pay", "Continue"}, {"send", "send", "Done"}, {"pay", "PAY", "Pay $20 now"}, {"settings", "settings", "OK"}, {"", "none", "Send"}, {"", "send", "Search"}};
        for (String[] c : claims) { String g = Rules.claim(c[1], c[2]); ok("claim " + c[1] + " on " + c[2] + ": " + g, g.equals(c[0])); }
        for (String x : new String[] {"Checkout\nTotal $20\nContinue", "[3] button \"Continue\"\nVisa ending 1234", "", "Récapitulatif de la commande", "भुगतान करें जारी रखें", "Start your free trial"}) ok("money " + x, Rules.money(x));
        for (String x : new String[] {"Rooms\n$750 a month, 1 bed\nSave", "Messages\nForm\nRooms", "Marketplace, apartments, CA$700, Saskatoon, SK"}) ok("no money " + x, !Rules.money(x));
        for (String x : new String[] {"What do you want to listen to?", "Search Marketplace", "Search in mail", "Search or type web address"}) ok("search box " + x, Rules.searchBox(x, ""));
        ok("query id", Rules.searchBox("", "com.spotify.music:id/query")); for (String x : new String[] {"Message", "Write a comment", "Name", "", "Search your message"}) ok("no search box " + x, !Rules.searchBox(x, ""));
        ok("search goes", !Rules.enterAsks(3, 1)); ok("address goes", !Rules.enterAsks(2, 0x11)); ok("next goes", !Rules.enterAsks(5, 1));
        ok("send asks", Rules.enterAsks(4, 1)); ok("done asks", Rules.enterAsks(6, 1)); ok("unknown asks", Rules.enterAsks(0, 1)); ok("go in a plain box asks", Rules.enterAsks(2, 1));
        for (int t : new int[] {0x81, 0x91, 0xe1, 0x12}) ok("secret " + t, Rules.secret(t));
        for (int t : new int[] {1, 2, 3, 0x11, 0x21, 0x4001}) ok("not secret " + t, !Rules.secret(t));
        String[][] never = {{"com.td", "TD"}, {"com.rbc.mobile.android", "RBC Mobile"}, {"com.bmo.mobile", "BMO"}, {"com.cibc.android.mobi", "CIBC"}, {"com.scotiabank.banking", "Scotia"}, {"net.one97.paytm", "Paytm"}, {"com.phonepe.app", "PhonePe"}, {"com.sbi.lotusintouch", "YONO SBI"}, {"com.google.android.apps.walletnfcrel", "Google Wallet"},
            {"com.paypal.android.p2pmobile", "PayPal"}, {"com.termux", "Termux"}, {"com.termux.api", "Termux:API"}, {"a.b", "First National Bank"}, {"a.b", "Mobile Banking"}, {"com.google.android.apps.authenticator2", "Authenticator"}, {"com.x8bit.bitwarden", "Bitwarden"}, {"com.wealthsimple.trade", "Wealthsimple"}};
        for (String[] s : never) ok("never " + s[1], Rules.never(s[0], s[1]));
        String[][] fine = {{"com.whatsapp", "WhatsApp"}, {"com.tdameritrade.none", "Notes"}, {"com.haloapps.powercheck", "Power Bank Tester"}, {"com.samsung.android.messaging", "Messages"}, {"com.amazon.mShop.android.shopping", "Amazon"}, {"com.android.chrome", "Chrome"}, {"com.a", "Banksy Art"}};
        for (String[] s : fine) ok("fine " + s[1], !Rules.never(s[0], s[1]));
        ok("permission pop-up", Rules.yours("com.google.android.permissioncontroller") && Rules.yours("com.google.android.packageinstaller") && !Rules.yours("com.whatsapp"));
        System.out.println("rules: " + (n - bad) + " of " + n + " right");
        if (bad > 0) System.exit(1);
    }
}
