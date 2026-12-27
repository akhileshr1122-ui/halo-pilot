package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.haloapps.downloader.data.Category;
import com.haloapps.downloader.data.FileTypes;
import com.haloapps.downloader.data.LinkItem;
import com.haloapps.downloader.ui.BrowserGuard;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

/**
 * Halo's own browser, made after the one in Halo Downloader: no ads and no pages that open by themselves, and download buttons on
 * videos, pictures and files. Web lets Claude work in it; the user can use it too, and signs in here himself.
 */
public final class BrowserActivity extends Activity {
    static volatile BrowserActivity on;
    private Ui ui;
    private FrameLayout room;
    private EditText address;
    private TextView state;
    WebView web;
    /** 100 when the page is there. `moved`: when something last happened. */
    volatile int loaded = 100;
    volatile long moved;
    volatile String url = "", title = "";
    private final String token = UUID.randomUUID().toString();
    /** What went wrong, for finding out why. The newest is last. */
    private final ArrayDeque<String> troubles = new ArrayDeque<>();
    /** Files that the page itself loaded, such as a video that plays. */
    private final java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
    private int again;

    void trouble(String t) { synchronized (troubles) { troubles.add(Eyes.clean(t, 300)); while (troubles.size() > 40) troubles.poll(); } Brain.log("web: " + t); }
    String troubles() { synchronized (troubles) { return String.join("\n", troubles); } }
    List<String> seen() { synchronized (seen) { return new java.util.ArrayList<>(seen); } }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        LinearLayout all = ui.stack(true, Gravity.NO_GRAVITY);
        all.setBackgroundColor(Ui.WHITE);
        getWindow().setDecorFitsSystemWindows(false);
        all.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); v.setPadding(in.left, in.top, in.right, in.bottom); return WindowInsets.CONSUMED; });
        LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL);
        top.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextSize(15);
        address.setTextColor(Ui.INK);
        address.setHint("Search or type an address");
        address.setSelectAllOnFocus(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setBackground(ui.box(Ui.FIELD, 22));
        address.setPadding(ui.dp(18), 0, ui.dp(18), 0);
        address.setOnEditorActionListener((v, a, e) -> { go(FileTypes_target(address.getText().toString())); web.requestFocus(); return true; });
        top.addView(address, ui.rest(44));
        top.addView(ui.icon("Close", Ui.CROSS, Ui.FIELD, Ui.INK, this::finish), ui.at(44, 44, 8, 0, 0, 0));
        all.addView(top);
        state = ui.text("", 13, 18, 500, Ui.SOFT);
        state.setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(6));
        state.setVisibility(android.view.View.GONE);
        all.addView(state);
        room = new FrameLayout(this);
        all.addView(room, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        LinearLayout foot = ui.stack(false, Gravity.CENTER_VERTICAL);
        foot.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        foot.addView(ui.button("Back", Ui.FIELD, Ui.INK, 24, this::onBackPressed), ui.rest(48));
        LinearLayout.LayoutParams p = ui.rest(48);
        p.leftMargin = ui.dp(8);
        foot.addView(ui.button("Files on this page", Ui.BLUE, Ui.WHITE, 24, this::files), p);
        all.addView(foot);
        setContentView(all);
        make();
        on = this;
        String u = getIntent().getStringExtra("url");
        go(u == null || u.isEmpty() ? "https://duckduckgo.com" : u);
    }
    private static String FileTypes_target(String t) { return com.haloapps.downloader.data.FileTypesKt.browserTarget(t.trim()); }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); String u = i.getStringExtra("url"); if (u != null && !u.isEmpty()) go(u); }
    @Override protected void onResume() { super.onResume(); on = this; }
    @Override protected void onDestroy() { if (on == this) on = null; if (web != null) { web.destroy(); web = null; } super.onDestroy(); }
    @Override public void onBackPressed() { if (web != null && web.canGoBack()) web.goBack(); else finish(); }

    void go(String u) { again = 0; load(u); }
    private void load(String u) { synchronized (seen) { seen.clear(); } loaded = 0; moved = android.os.SystemClock.uptimeMillis(); url = u; web.loadUrl(u); }
    void say(String t) { runOnUiThread(() -> { state.setText(t); state.setVisibility(t.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE); }); }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"}) // Web pages need scripts. The bridge only takes a download, and only with the token of this window.
    private void make() {
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Some sites turn away anything that says it is a part of an app.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replaceAll("Version/[\\d.]+ ", ""));
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "HaloB");
        web.setDownloadListener((u, agent, how, type, length) -> {
            Brain.log("web: download " + u);
            if (u.startsWith("blob:") || u.startsWith("data:")) { blob(u); return; }
            LinkItem i = FileTypes.INSTANCE.itemFor(u, "", url, true, null);
            if (i == null) i = new LinkItem(u, "download", Category.OTHER, "", url, -1, null);
            fetch(FileTypes.INSTANCE.refine(i, type, how, length));
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String k = String.valueOf(u.getScheme());
                if (!k.equals("http") && !k.equals("https")) { trouble("the page wanted to open another app: " + k); return true; }
                // A page may only move on to another site when the user or Claude pressed something.
                if (BrowserGuard.INSTANCE.isBlocked(u) || r.isForMainFrame() && !r.hasGesture() && !r.isRedirect() && android.os.SystemClock.uptimeMillis() - pressed > 4000 && loaded == 100 && !BrowserGuard.INSTANCE.sameSite(url, u.toString())) { trouble("stopped a page that opened by itself: " + u.getHost()); return true; }
                return false;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (BrowserGuard.INSTANCE.isBlocked(r.getUrl())) return BrowserGuard.INSTANCE.blockedResponse();
                String u = r.getUrl().toString(), end = FileTypes.INSTANCE.extOf(String.valueOf(r.getUrl().getLastPathSegment()));
                if (end.matches("mp4|m4v|webm|mkv|mov|mp3|m4a|aac|ogg|wav|flac|pdf|zip|m3u8")) synchronized (seen) { if (seen.size() < 200) seen.add(u); }
                return null;
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap i) { loaded = 0; moved = android.os.SystemClock.uptimeMillis(); url = u; if (!address.hasFocus()) address.setText(u); }
            @Override public void onPageFinished(WebView v, String u) { loaded = 100; moved = android.os.SystemClock.uptimeMillis(); url = u; title = String.valueOf(v.getTitle()); v.evaluateJavascript(asset("download_buttons.js").replace("__BRIDGE__", "HaloB").replace("__TOKEN__", token), null); }
            @Override public void doUpdateVisitedHistory(WebView v, String u, boolean r) { url = u; moved = android.os.SystemClock.uptimeMillis(); if (!address.hasFocus()) address.setText(u); }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame()) return;
                trouble("the page did not load: " + e.getDescription());
                String u = r.getUrl().toString();
                // The most common reasons, one after the other.
                String next = again == 0 ? u : again == 1 && u.startsWith("http://") ? "https://" + u.substring(7) : again <= 2 ? u.contains("://www.") ? u.replaceFirst("://www\\.", "://") : u.replaceFirst("://", "://www.") : null;
                again++;
                if (next == null || e.getErrorCode() == ERROR_UNSUPPORTED_SCHEME) { loaded = 100; return; }
                trouble("trying " + (next.equals(u) ? "once more" : next));
                v.postDelayed(() -> { if (web != null) load(next); }, 1200);
            }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse e) { if (r.isForMainFrame()) trouble("the server answered " + e.getStatusCode() + " for " + r.getUrl()); }
            @Override public void onReceivedSslError(WebView v, SslErrorHandler h, android.net.http.SslError e) { h.cancel(); again = 9; loaded = 100; trouble("the site's certificate is not valid, so it was not opened: " + Uri.parse(e.getUrl()).getHost()); }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                trouble("the page used too much memory; opened again");
                room.removeView(v); v.destroy(); String u = url; make(); go(u);
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) { moved = android.os.SystemClock.uptimeMillis(); }
            @Override public boolean onConsoleMessage(ConsoleMessage m) { if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) trouble("script: " + m.message()); return true; }
        });
        room.addView(web, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
    }
    volatile long pressed;

    String asset(String n) { try (java.io.InputStream i = getAssets().open(n)) { return new String(i.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); } catch (java.io.IOException e) { return ""; } }

    private void blob(String u) {
        web.evaluateJavascript("(function(){fetch(" + org.json.JSONObject.quote(u) + ").then(function(r){return r.blob()}).then(function(b){if(b.size>4e7)return;var f=new FileReader();f.onload=function(){HaloB.blob('" + token + "',b.type||'',String(f.result).split(',')[1]||'')};f.readAsDataURL(b)})})()", null);
    }

    /** The answer of the last download that the page itself started. */
    volatile String got = "";
    volatile int busy;
    private void fetch(LinkItem i) {
        busy++;
        new Thread(() -> {
            Fetch.Got g = Fetch.get(this, List.of(i), this::say);
            got = g.say + "\n" + g.log;
            if (!g.failed.isEmpty()) trouble("download failed: " + g.log);
            say(g.say);
            busy--;
        }, "fetch").start();
    }

    private void files() {
        web.evaluateJavascript("document.documentElement.outerHTML", h -> {
            String u = url, t = title;
            say("Looking for files");
            new Thread(() -> {
                try {
                    List<LinkItem> l = Fetch.find(u, String.valueOf(new org.json.JSONTokener(h).nextValue()), t, seen(), false);
                    say("");
                    runOnUiThread(() -> choose(l));
                } catch (Exception e) { trouble("no list: " + e); say("That did not work: " + e.getMessage()); }
            }).start();
        });
    }
    private void choose(List<LinkItem> l) {
        if (isFinishing() || isDestroyed()) return;
        if (l.isEmpty()) { say("Nothing to download was found on this page."); return; }
        String[] names = l.stream().map(i -> i.getFileName() + "  ·  " + i.getCategory().getLabel()).toArray(String[]::new);
        boolean[] want = new boolean[names.length];
        new android.app.AlertDialog.Builder(this).setTitle(l.size() + " files").setMultiChoiceItems(names, want, (d, i, is) -> want[i] = is)
            .setPositiveButton("Download", (d, w) -> { List<LinkItem> go = new java.util.ArrayList<>(); for (int i = 0; i < want.length; i++) if (want[i]) go.add(l.get(i)); if (go.isEmpty()) return; new Thread(() -> say(Fetch.get(this, go, this::say).say)).start(); })
            .setNeutralButton("All", (d, w) -> new Thread(() -> say(Fetch.get(this, l, this::say).say)).start()).setNegativeButton("Cancel", null).show();
    }

    /** What the download buttons on the page may ask for. */
    private final class Bridge {
        private boolean mine(String t) { return token.equals(t); }
        @JavascriptInterface public void download(String t, String u, String name) { if (!mine(t) || u == null || !u.startsWith("http")) return; LinkItem i = FileTypes.INSTANCE.itemFor(u, "", url, true, name == null || name.isEmpty() ? null : name); if (i != null) fetch(i); }
        @JavascriptInterface public void stream(String t) { if (mine(t)) runOnUiThread(BrowserActivity.this::files); }
        @JavascriptInterface public void found(String t, int n) { }
        @JavascriptInterface public void tap(String t, boolean is) { }
        @JavascriptInterface public void record(String t, String j) { }
        @JavascriptInterface public void blob(String t, String type, String data) {
            if (!mine(t)) return;
            try {
                byte[] b = android.util.Base64.decode(data, android.util.Base64.DEFAULT);
                java.io.File f = java.io.File.createTempFile("blob", "", getCacheDir());
                java.nio.file.Files.write(f.toPath(), b);
                String name = FileTypes.INSTANCE.withExtension("download " + new java.text.SimpleDateFormat("HHmmss", java.util.Locale.ENGLISH).format(new java.util.Date()), type);
                boolean ok = com.haloapps.downloader.data.DownloadsKt.saveToDownloads(BrowserActivity.this, f, "Downloader/" + FileTypes.INSTANCE.sanitize(com.haloapps.downloader.data.FileTypesKt.hostOf(url)), name, type);
                f.delete();
                got = ok ? name + " is downloaded. It is in Downloads, in the folder Downloader." : "The file could not be saved.";
                say(got);
            } catch (java.io.IOException | IllegalArgumentException e) { trouble("the file the page made could not be saved: " + e); }
        }
    }
}
