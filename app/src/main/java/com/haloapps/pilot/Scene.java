package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * A new picture to paint: the person from the photo somewhere else, doing something else, in other clothes. Claude draws it as SVG,
 * after looking up how such a pose or dress really looks when it wants to. It only ever becomes a painting, never a photo.
 */
final class Scene {
    static final int W = 900, H = 1200;
    private Scene() { }

    /** People are painted dressed. Claude refuses the rest as well; this one does not depend on it. */
    static boolean decent(String idea) {
        return !idea.toLowerCase(Locale.ROOT).matches("(?s).*\\b(?:nude|naked|nudity|topless|bottomless|undress(?:ed|ing)?|unclothed|strip(?:ped|ping|tease)?|lingerie|underwear|panties|bra|bikini|thong|see[- ]?through|transparent (?:dress|clothes|saree|sari|gown|top)|sexy|sexual|sex|seductive|erotic|porn\\w*|nsfw|(?:without|no|with no|minus|take off|remove)(?: (?:any|her|his|their|the|my))? (?:clothes|clothing|dress|saree|sari|shirt|top|gown|blouse))\\b.*");
    }

    static JSONObject json(String text) throws JSONException {
        int svg = text.indexOf("<svg");
        String t = svg < 0 ? text : text.substring(0, svg);
        return new JSONObject(t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1));
    }
    /** The drawing in an answer, without anything that could load or run. Null when there is none. */
    static String svg(String text) {
        int a = text.indexOf("<svg"), b = text.lastIndexOf("</svg>");
        if (a < 0 || b < a) return null;
        String s = text.substring(a, b + 6);
        if (s.length() > 200_000) return null;
        return s.replaceAll("(?is)<(script|foreignObject|style|iframe|image|animate\\w*|set|a)\\b.*?(?:</\\1>|/>)", "").replaceAll("(?i)\\son\\w+\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "").replaceAll("(?i)(href\\s*=\\s*[\"'])(?!#)[^\"']*", "$1#").replaceAll("(?i)url\\(\\s*[\"']?(?!#|[\"']#)[^)]*\\)", "none");
    }

    static String ask(Store store, String task, String words, int wait, Bitmap... pictures) throws Helper.Problem, JSONException {
        JSONArray c = new JSONArray();
        for (Bitmap b : pictures) c.put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Eyes.jpeg(b))));
        c.put(new JSONObject().put("type", "text").put("text", words));
        return Helper.post(store, "/step", new JSONObject().put("task", task).put("wait", wait).put("content", c)).getString("text");
    }

    /** Has Claude look things up, draw, look at its own drawing and make it better. `from[0]` becomes what is painted. */
    static JSONObject draw(Activity c, Store store, String task, JSONObject first, Bitmap photo, WebView desk, Bitmap[] from, Consumer<String> tell) throws Helper.Problem, JSONException {
        long at = SystemClock.uptimeMillis();
        java.util.List<Bitmap> seen = new java.util.ArrayList<>();
        StringBuilder found = new StringBuilder();
        JSONArray look = first.optJSONArray("look");
        for (int i = 0; look != null && i < Math.min(2, look.length()); i++) {
            String q = look.optString(i).replaceAll("[^\\p{L}\\p{N} ,-]", " ").replaceAll("\\s+", " ").trim();
            if (q.length() < 3 || q.length() > 90 || !decent(q)) continue;
            tell.accept("Looking up " + q);
            Bitmap b = lookUp(c, desk, q);
            Brain.log("paint: looked up " + q + ": " + (b != null));
            if (b != null) { seen.add(b); found.append("\n- picture ").append(seen.size()).append(": search results for ").append(q); }
        }
        tell.accept("I'm drawing it first. That takes a minute or two");
        String text = ask(store, task, "DRAW THE SCENE" + (found.length() == 0 ? "" : "\nWhat was found. Learn from them how the pose, the cloth and the place look. Copy none of them:" + found), 400, seen.toArray(new Bitmap[0]));
        JSONObject r = json(text);
        Bitmap b = picture(c, desk, svg(text), r, photo);
        if (b == null) throw new Helper.Problem("The drawing could not be read.");
        Brain.log("paint: drew it after " + (SystemClock.uptimeMillis() - at) + " ms");
        tell.accept("I'm looking at my drawing and correcting it");
        // What is there is good enough when the second look fails.
        try {
            String better = ask(store, task, "HOW YOUR DRAWING LOOKS NOW\nLook at it as a strict teacher: body, hands, feet, face, dress, light. If something is wrong, answer with the whole corrected answer, JSON and SVG. If it is right, answer {\"good\":true}.", 400, b);
            String s = svg(better);
            if (s != null) { JSONObject n = json(better); Bitmap m = picture(c, desk, s, n, photo); if (m != null) { b = m; r = n; } }
            Brain.log("paint: " + (s == null ? "keeps the drawing" : "corrected the drawing") + " after " + (SystemClock.uptimeMillis() - at) + " ms");
        } catch (Helper.Problem | JSONException | IndexOutOfBoundsException e) { Brain.log("paint: no second look: " + e.getMessage()); }
        from[0] = b;
        return r;
    }

    // ---- The desk: a web view behind the easel

    @SuppressLint("SetJavaScriptEnabled")
    static WebView desk(Activity c) {
        WebView v = new WebView(c);
        WebSettings s = v.getSettings();
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setSaveFormData(false); s.setGeolocationEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true); s.setJavaScriptCanOpenWindowsAutomatically(false);
        v.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null);
        v.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        v.setFocusable(false);
        return v;
    }

    /** Shows a page there and takes a picture of it. `rest`: how long it may go on loading. */
    @SuppressLint("SetJavaScriptEnabled")
    private static Bitmap shoot(Activity c, WebView v, String url, String page, int rest) {
        CountDownLatch l = new CountDownLatch(1);
        Bitmap[] out = {null};
        boolean web = page == null;
        c.runOnUiThread(() -> {
            if (c.isDestroyed() || !v.isAttachedToWindow()) { l.countDown(); return; }
            v.getSettings().setJavaScriptEnabled(web);
            v.getSettings().setBlockNetworkLoads(!web);
            Runnable take = () -> {
                if (l.getCount() == 0) return;
                try { Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); Canvas k = new Canvas(b); k.drawColor(0xFFFFFFFF); k.translate(-v.getScrollX(), -v.getScrollY()); v.draw(k); out[0] = b; } catch (RuntimeException e) { Brain.log("desk: " + e); }
                l.countDown();
            };
            v.setWebViewClient(new WebViewClient() {
                private boolean first = true;
                @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) { String s = String.valueOf(r.getUrl().getScheme()); return !s.equals("https") && !(BuildConfig.DEBUG && s.equals("http")); }
                @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest r) { return web || "data".equals(r.getUrl().getScheme()) ? null : new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0])); }
                @Override public void onPageFinished(WebView w, String u) { if (!first) return; first = false; w.postDelayed(() -> { if (c.isDestroyed() || !w.isAttachedToWindow()) { l.countDown(); return; } w.postVisualStateCallback(1, new WebView.VisualStateCallback() { @Override public void onComplete(long id) { w.postDelayed(take, 120); } }); w.postDelayed(take, 2500); }, rest); }
                @Override public boolean onRenderProcessGone(WebView w, android.webkit.RenderProcessGoneDetail d) { l.countDown(); return true; }
            });
            if (web) v.loadUrl(url); else v.loadDataWithBaseURL("https://halo.invalid/", page, "text/html", "utf-8", null);
        });
        try { if (!l.await(web ? 20 : 15, TimeUnit.SECONDS)) new Handler(Looper.getMainLooper()).post(v::stopLoading); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return out[0];
    }

    /** Pictures from the web, with the strict filter on. Only what to look for goes there, never the photo. */
    private static Bitmap lookUp(Activity c, WebView v, String q) {
        String at = "https://www.bing.com/images/search?adlt=strict&safeSearch=strict&q=";
        java.io.File test = new java.io.File(c.getFilesDir(), "lookup");
        if (BuildConfig.DEBUG && test.exists()) try { at = new String(java.nio.file.Files.readAllBytes(test.toPath())).trim(); } catch (java.io.IOException ignored) { }
        return shoot(c, v, at + Uri.encode(q), null, 2500);
    }

    /** The drawing as a picture, with the face from the photo in its place. */
    private static Bitmap picture(Activity c, WebView v, String svg, JSONObject r, Bitmap photo) {
        if (svg == null) return null;
        Bitmap b = shoot(c, v, null, "<!doctype html><meta name=viewport content='width=device-width'><style>html,body{margin:0;height:100%;overflow:hidden;background:#fff}svg{display:block;width:100vw;height:100vh}</style>" + svg, 200);
        if (b == null) return null;
        // The same size as a photo from the camera.
        Bitmap big = Bitmap.createScaledBitmap(b, W * 5 / 4, H * 5 / 4, true);
        if (!big.isMutable()) big = big.copy(Bitmap.Config.ARGB_8888, true);
        JSONArray f = r.optJSONArray("faces");
        int n = 0;
        for (int i = 0; f != null && i < Math.min(4, f.length()); i++) if (face(big, photo, f.optJSONObject(i))) n++;
        Brain.log("paint: drawing of " + svg.length() + " letters, " + n + " faces");
        return big;
    }

    /** Lays the oval of a face from the photo softly on the drawn head. */
    private static boolean face(Bitmap on, Bitmap photo, JSONObject f) {
        JSONArray a = f == null ? null : f.optJSONArray("from"), t = f == null ? null : f.optJSONArray("to");
        if (a == null || t == null || a.length() < 4 || t.length() < 3) return false;
        float x = num(a, 0) * photo.getWidth(), y = num(a, 1) * photo.getHeight(), rx = num(a, 2) * photo.getWidth(), ry = num(a, 3) * photo.getHeight();
        float u = num(t, 0) * on.getWidth(), w = num(t, 1) * on.getHeight(), to = num(t, 2) * on.getHeight(), turn = (float) t.optDouble(3, 0);
        if (rx < 6 || ry < 6 || to < 6 || rx > photo.getWidth() || ry > photo.getHeight() || to > on.getHeight() / 2f) return false;
        if (Float.isNaN(turn)) turn = 0;
        float k = to / ry, wide = rx * k;
        int bw = Math.max(1, Math.round(wide * 2)), bh = Math.max(1, Math.round(to * 2));
        Bitmap oval = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(oval);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        Matrix m = new Matrix();
        m.postTranslate(-(x - rx), -(y - ry)); m.postScale(k, k);
        c.drawBitmap(photo, m, p);
        Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
        soft.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        RadialGradient g = new RadialGradient(0, 0, 1, new int[] {0xFFFFFFFF, 0xFFFFFFFF, 0x00FFFFFF}, new float[] {0, .8f, 1}, Shader.TileMode.CLAMP);
        Matrix s = new Matrix();
        s.setScale(bw / 2f, bh / 2f); s.postTranslate(bw / 2f, bh / 2f);
        g.setLocalMatrix(s);
        soft.setShader(g);
        c.drawRect(0, 0, bw, bh, soft);
        Canvas o = new Canvas(on);
        o.save(); o.translate(u, w); o.rotate(Math.max(-60, Math.min(60, turn))); o.drawBitmap(oval, -bw / 2f, -bh / 2f, p); o.restore();
        return true;
    }
    private static float num(JSONArray a, int i) { double v = a.optDouble(i); return Double.isNaN(v) ? 0 : (float) Math.max(0, Math.min(1, v)); }
}
