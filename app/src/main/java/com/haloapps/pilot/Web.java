package com.haloapps.pilot;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import com.haloapps.downloader.data.LinkItem;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Claude's hands in Halo's own browser. It reads the page itself instead of the screen, which is faster and misses nothing. Not on the main thread. */
final class Web {
    private Web() { }
    private static List<LinkItem> files = List.of();
    private static JSONArray items = new JSONArray();

    /** Money and passwords stay the user's here too. */
    static boolean never(String url) {
        String h = String.valueOf(Uri.parse(url).getHost()).toLowerCase(java.util.Locale.ROOT);
        return h.matches("(?:.*\\.)?(?:paypal|venmo|wise|revolut|remitly|westernunion|coinbase|binance|kraken|robinhood|wealthsimple|questrade|td|tdcanadatrust|rbc|rbcroyalbank|bmo|cibc|scotiabank|tangerine|simplii|eqbank|desjardins|bnc|nbc-banque|hsbc|interac|neofinancial|koho|icicibank|hdfcbank|axisbank|kotak|onlinesbi|sbi|phonepe|paytm|zerodha|groww|chase|wellsfargo|bankofamerica|citi|capitalone|americanexpress|bitwarden|lastpass|1password|dashlane)\\.(?:com|ca|co\\.in|in|net|org|bank|sbi)") || h.contains("bank") && !h.matches(".*(?:foodbank|bloodbank|powerbank|databank|imagebank|bankrate).*") || h.matches("(?:pay|payments|wallet|passwords|myaccount)\\.google\\.com");
    }

    private static String js(BrowserActivity b, String code, int seconds) {
        String[] r = {null};
        CountDownLatch l = new CountDownLatch(1);
        b.runOnUiThread(() -> { if (b.web == null) { l.countDown(); return; } b.web.evaluateJavascript(code, v -> { r[0] = v; l.countDown(); }); });
        try { l.await(seconds, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        try { Object v = r[0] == null ? null : new JSONTokener(r[0]).nextValue(); return v == null || v == JSONObject.NULL ? "" : String.valueOf(v); } catch (JSONException e) { return ""; }
    }

    /** Until the page is there and has been still for a moment. */
    private static void still(BrowserActivity b, int most) {
        long until = SystemClock.uptimeMillis() + most;
        SystemClock.sleep(350);
        while (SystemClock.uptimeMillis() < until && (b.loaded < 100 || SystemClock.uptimeMillis() - b.moved < 600)) SystemClock.sleep(100);
    }

    private static String page(BrowserActivity b, boolean whole) {
        if (never(b.url)) { items = new JSONArray(); return "Not done. This is a page about money or passwords. It is off limits: the user does this one."; }
        String j = js(b, b.asset("web.js"), 10);
        try {
            JSONObject o = new JSONObject(j);
            items = o.getJSONArray("items");
            StringBuilder s = new StringBuilder("<page>\nTitle: ").append(Eyes.clean(o.optString("title"), 150)).append("\nAddress: ").append(Eyes.clean(o.optString("url"), 300)).append("\nSeen down to ").append(o.optInt("down")).append("%\n");
            for (int i = 0; i < items.length(); i++) {
                JSONObject x = items.getJSONObject(i);
                s.append('[').append(x.getInt("n")).append("] ").append(x.getString("kind").equals("secret") ? "secret box, only for the user" : x.getString("kind")).append(" \"").append(Eyes.clean(x.optString("label"), 110)).append('"');
                if (x.has("value") && !x.optString("value").isEmpty()) s.append(" contains \"").append(Eyes.clean(x.optString("value"), 200)).append('"');
                if (x.has("options")) s.append(" options: ").append(Eyes.clean(x.getJSONArray("options").join(", "), 500));
                if (x.has("must")) s.append(" (needed)");
                s.append('\n');
            }
            String t = o.optString("text");
            int most = whole ? 24_000 : 5_000;
            s.append("Text:\n").append(t, 0, Math.min(most, t.length()));
            if (o.optInt("whole") > most) s.append("\n(").append(o.optInt("whole") - Math.min(most, t.length())).append(" more letters").append(whole ? "" : "; use read for more").append(')');
            return s.toString().replace("</page", "< /page") + "\n</page>";
        } catch (JSONException e) { return "The page gives nothing to read." + why(b); }
    }
    private static String why(BrowserActivity b) { String t = b.troubles(); return t.isEmpty() ? "" : "\nWhat went wrong so far:\n" + (t.length() > 1500 ? t.substring(t.length() - 1500) : t); }

    /** What a numbered thing on the page is, to know whether pressing it needs a yes. Null when there is no such number. */
    static JSONObject item(int n) { for (int i = 0; i < items.length(); i++) if (items.optJSONObject(i).optInt("n") == n) return items.optJSONObject(i); return null; }

    private static final String[] ENGINES = {"https://duckduckgo.com/?q=", "https://www.bing.com/search?q=", "https://search.brave.com/search?q="};

    /** An address, or a search for words. Google turns away browsers inside apps, so its searches go to another engine. */
    static String target(String typed) {
        String u = com.haloapps.downloader.data.FileTypesKt.browserTarget(typed.trim());
        String w = u.matches("(?i)https?://(?:www\\.)?google\\.[a-z.]+/(?:search|sorry)\\b.*") ? words(u) : "";
        return w.isEmpty() ? u.matches("(?i)https?://(?:www\\.)?google\\.[a-z.]+/?") ? "https://duckduckgo.com" : u : ENGINES[0] + Uri.encode(w);
    }
    /** What a search page was asked for, or "". */
    private static String words(String u) {
        try { Uri x = Uri.parse(u); String h = String.valueOf(x.getHost()); if (!h.matches("(?i)(?:www\\.|html\\.|search\\.)?(?:google\\.[a-z.]+|duckduckgo\\.com|bing\\.com|brave\\.com|10\\.0\\.2\\.2)")) return ""; String q = x.getQueryParameter("q"); if (q == null && x.getQueryParameter("continue") != null) q = Uri.parse(x.getQueryParameter("continue")).getQueryParameter("q"); return q == null ? "" : q; } catch (RuntimeException e) { return ""; }
    }
    /** The page is not the results, but a doubt whether we are a person. That is left alone. */
    private static boolean away(BrowserActivity b) {
        if (b.url.contains("/sorry/")) return true;
        String t = js(b, "document.body?document.body.innerText.slice(0,1500):''", 5);
        return t.matches("(?is).*(?:unusual traffic|are you a robot|not a robot|bots use duckduckgo|verify you are (?:a )?human|one last step).*") ;
    }

    static String run(Context c, JSONObject a, java.util.function.Consumer<String> note) {
        String op = a.optString("op");
        BrowserActivity b = BrowserActivity.on;
        if (op.equals("open")) {
            String u = target(a.optString("url"));
            if (never(u)) return "Not done. Banks and other places for money are off limits.";
            c.startActivity(new Intent(c, BrowserActivity.class).putExtra("url", u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for (int i = 0; i < 40 && ((b = BrowserActivity.on) == null || b.web == null); i++) SystemClock.sleep(100);
            if (b == null) return "Not done. The browser did not open.";
            SystemClock.sleep(300);
            still(b, 20_000);
            // One search engine may turn us away; then another one gets the same words.
            String words = words(u);
            for (int i = 0; i < ENGINES.length && !words.isEmpty() && away(b); i++) { String next = ENGINES[i] + Uri.encode(words); BrowserActivity x = b; Brain.log("web: turned away, tries " + Uri.parse(next).getHost()); b.runOnUiThread(() -> x.go(next)); SystemClock.sleep(400); still(b, 20_000); }
            return "Done. " + page(b, false);
        }
        if (b == null || b.web == null) return "Not done. Halo's browser is not open. Use open with an address first.";
        BrowserActivity w = b;
        switch (op) {
            case "read": return "Done. " + page(b, true);
            case "log": { String t = b.troubles(); return "Done. " + (t.isEmpty() ? "Nothing went wrong so far." : t); }
            case "back": b.runOnUiThread(() -> { if (w.web.canGoBack()) w.web.goBack(); }); still(b, 12_000); return "Done. " + page(b, false);
            case "scroll": js(b, "window.scrollBy(0,(" + (a.optString("dir").equals("up") ? "-1" : "1") + ")*innerHeight*.85)", 3); SystemClock.sleep(700); return "Done. " + page(b, false);
            case "files": {
                if (never(b.url)) return "Not done. This page is off limits.";
                note.accept("Looking for files");
                try { files = Fetch.find(b.url, js(b, "document.documentElement.outerHTML", 15), b.title, b.seen(), a.optBoolean("follow")); }
                catch (java.io.IOException e) { return "Not done. " + e.getMessage(); }
                return files.isEmpty() ? "Done. No files were found on this page. A button may start the download, or follow:true looks into the linked pages too." : "Done. Files on this page:\n<page>\n" + Fetch.list(files.subList(0, Math.min(200, files.size()))) + "\n</page>";
            }
            case "get": {
                List<LinkItem> want = new ArrayList<>();
                JSONArray n = a.optJSONArray("n");
                if (a.optString("n").equals("all")) want.addAll(files);
                else for (int i = 0; n != null && i < n.length(); i++) { int k = n.optInt(i) - 1; if (k >= 0 && k < files.size()) want.add(files.get(k)); }
                if (!a.optString("url").isEmpty()) { LinkItem i = com.haloapps.downloader.data.FileTypes.INSTANCE.itemFor(a.optString("url"), "", b.url, true, null); if (i != null) want.add(i); }
                if (want.isEmpty()) return "Not done. Use files first, then get with their numbers.";
                Fetch.Got g = Fetch.get(c, want.subList(0, Math.min(200, want.size())), note);
                return (g.saved.isEmpty() ? "Not done. " : "Done. ") + g.say + (g.failed.isEmpty() ? "" : "\nWhat was tried:\n" + (g.log.length() > 4000 ? g.log.substring(g.log.length() - 4000) : g.log));
            }
            case "tap": case "type": {
                if (never(b.url)) return "Not done. This page is off limits.";
                int n = a.optInt("n");
                JSONObject x = item(n);
                if (x == null) return "Not done. There is no number " + n + " on the page as it was read last. Use read.";
                if (x.optString("kind").equals("secret")) return "Not done. Passwords, codes and card numbers are only for the user. Ask them with question to fill it in here and to say when it is done.";
                String e = "var e=document.querySelector('[data-halo-n=\"" + n + "\"]');if(!e)return 'gone';e.scrollIntoView({block:'center'});", r;
                b.pressed = SystemClock.uptimeMillis();
                b.got = "";
                int had = b.busy;
                if (op.equals("tap")) r = js(b, "(function(){" + e + "e.focus&&e.focus();e.click();return 'ok'})()", 8);
                else {
                    String v = JSONObject.quote(a.optString("text"));
                    r = js(b, "(function(){" + e + "var v=" + v + ";if(e.tagName=='SELECT'){for(var i=0;i<e.options.length;i++)if(e.options[i].text.trim().toLowerCase()==v.trim().toLowerCase()||e.options[i].text.toLowerCase().indexOf(v.trim().toLowerCase())>=0){e.selectedIndex=i;e.dispatchEvent(new Event('change',{bubbles:true}));return 'ok'}return 'no such option'}"
                        + "e.focus();if(e.isContentEditable){document.execCommand('selectAll');document.execCommand('insertText',false,v);return 'ok'}var p=e.tagName=='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;Object.getOwnPropertyDescriptor(p,'value').set.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));return e.value==v?'ok':'the box now holds: '+e.value})()", 8);
                }
                if (!r.equals("ok")) return "Not done. " + (r.equals("gone") ? "It is no longer on the page. Use read." : r.isEmpty() ? "The page did not answer." + why(b) : r);
                if (op.equals("type")) return "Done.";
                still(b, 15_000);
                // A download that this started is worth waiting for.
                for (int i = 0; b.busy > had && i < 1200 && !Thread.currentThread().isInterrupted(); i++) SystemClock.sleep(500);
                return "Done. " + (b.got.isEmpty() ? "" : b.got + "\n") + page(b, false);
            }
            default: return "Not done. op can be open, read, tap, type, scroll, back, files, get or log.";
        }
    }
}
