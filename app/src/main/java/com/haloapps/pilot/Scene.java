package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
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
 * One picture on the easel, from the first look to the last change. Claude looks at the photo and says how to paint it; when the wish needs more than
 * that, it gives clothes another colour, draws another place behind the person, or draws a whole new scene as SVG. It looks things up first when it wants to,
 * and looks at its own work before it is painted. It only ever becomes a painting, never a photo.
 */
final class Scene {
    static final int W = 900, H = 1200, LONG = 1500;

    /** People are painted dressed. Claude refuses the rest as well; this one does not depend on it. */
    static boolean decent(String idea) {
        return !idea.toLowerCase(Locale.ROOT).matches("(?s).*\\b(?:nude|naked|nudity|topless|bottomless|undress(?:ed|ing)?|unclothed|strip(?:ped|ping|tease)?|lingerie|underwear|panties|bra|bikini|thong|see[- ]?through|transparent (?:dress|clothes|saree|sari|gown|top)|sexy|sexual|sex|seductive|erotic|porn\\w*|nsfw|(?:without|no|with no|minus|take off|remove)(?: (?:any|her|his|their|the|my))? (?:clothes|clothing|dress|saree|sari|shirt|top|gown|blouse))\\b.*");
    }

    static JSONObject json(String text) throws JSONException {
        int svg = text.indexOf("<svg");
        String t = svg < 0 ? text : text.substring(0, svg);
        return new JSONObject(t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1));
    }
    /** The drawing with this id in an answer, without anything that could load or run. Null when there is none. One without an id lies behind. */
    static String svg(String text, String id) {
        for (int a = text.indexOf("<svg"); a >= 0; a = text.indexOf("<svg", a + 4)) {
            int b = text.indexOf("</svg>", a), h = text.indexOf('>', a);
            if (b < 0 || h < 0) return null;
            boolean front = text.substring(a, h).matches("(?s).*\\bid\\s*=\\s*[\"']front[\"'].*");
            if (front != id.equals("front")) continue;
            String s = text.substring(a, b + 6);
            if (s.length() > 200_000) return null;
            return safe(s);
        }
        return null;
    }
    private static String safe(String s) {
        return s.replaceAll("(?is)<(script|foreignObject|style|iframe|image|animate\\w*|set|a)\\b.*?(?:</\\1>|/>)", "").replaceAll("(?i)\\son\\w+\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "").replaceAll("(?i)(href\\s*=\\s*[\"'])(?!#)[^\"']*", "$1#").replaceAll("(?i)url\\(\\s*[\"']?(?!#|[\"']#)[^)]*\\)", "none");
    }

    /** What can be shown of an answer that is still being written: the last shape is cut off, open ends are closed. */
    static String half(String text) {
        int a = text.lastIndexOf("<svg");
        if (a < 0 || text.indexOf("</svg>", a) >= 0) return text;
        int b = text.lastIndexOf('>');
        return b < a ? text.substring(0, a) : text.substring(0, b + 1) + "</svg>";
    }

    private final Activity c;
    private final Store store;
    private final WebView desk;
    private final Consumer<String> tell;
    private final Consumer<Bitmap> show;
    final Bitmap photo;
    /** What is to be painted now, how much each point of it matters, and Claude's plan for it. */
    Bitmap now;
    float[] matter;
    JSONObject plan;
    private float[] person;
    private boolean looked;
    private String task;
    private volatile boolean over;

    Scene(Activity c, Store store, WebView desk, Bitmap photo, Consumer<String> tell, Consumer<Bitmap> show) { this.c = c; this.store = store; this.desk = desk; this.photo = photo; this.tell = tell; this.show = show; now = photo; }

    /** From here on nothing of this is wanted any more. Not on the main thread. */
    void end() { over = true; String t = task; task = null; if (t != null) try { Helper.post(store, "/end", new JSONObject().put("task", t)); } catch (Helper.Problem | JSONException ignored) { } }

    private static Bitmap fit(Bitmap b, int most) { float k = (float) most / Math.max(b.getWidth(), b.getHeight()); return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true); }
    private int wide() { return photo.getWidth() <= photo.getHeight() ? Math.round(1200f * photo.getWidth() / photo.getHeight()) : 1200; }
    private int high() { return photo.getWidth() <= photo.getHeight() ? 1200 : Math.round(1200f * photo.getHeight() / photo.getWidth()); }

    /** The photo with lines and numbers over it, so that places in it can be named exactly. */
    private Bitmap ruled() {
        Bitmap b = Bitmap.createScaledBitmap(photo, wide(), high(), true).copy(Bitmap.Config.ARGB_8888, true);
        Canvas k = new Canvas(b);
        Paint line = new Paint(), words = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(0xB0FFEE00); words.setColor(0xFFFFEE00); words.setTextSize(17); words.setShadowLayer(3, 0, 0, 0xFF000000);
        for (int x = 0; x < b.getWidth(); x += 100) { k.drawLine(x, 0, x, b.getHeight(), line); k.drawText("" + x, x + 3, 16, words); }
        for (int y = 0; y < b.getHeight(); y += 100) { k.drawLine(0, y, b.getWidth(), y, line); k.drawText("" + y, 3, y + 16, words); }
        return b;
    }

    /** Asks, and shows meanwhile what Claude has drawn so far. */
    private String ask(String words, Bitmap... pictures) throws Helper.Problem, JSONException {
        JSONArray l = new JSONArray();
        for (Bitmap b : pictures) l.put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Eyes.jpeg(b))));
        l.put(new JSONObject().put("type", "text").put("text", words));
        boolean[] done = {false};
        String mine = task;
        Thread watch = new Thread(() -> {
            int size = 0;
            while (!done[0] && !over) {
                SystemClock.sleep(1300);
                if (done[0] || over) return;
                try {
                    String soft = Helper.post(store, "/sofar", new JSONObject().put("task", mine)).optString("text");
                    // The first line says what is planned; then the shapes come one by one.
                    if (soft.length() < size + 160 || soft.indexOf('}') < 0) continue;
                    size = soft.length();
                    String t = half(soft);
                    if (svg(t, "back") == null && svg(t, "front") == null) continue;
                    int shapes = t.split("<(?:path|circle|ellipse|rect|polygon|polyline|line)\\b", -1).length - 1;
                    if (shapes == 0) continue;
                    Bitmap b = make(t, json(t), true);
                    if (b == null || done[0] || over) continue;
                    show.accept(b);
                    tell.accept("I'm drawing it: " + shapes + " shapes so far");
                    Brain.log("paint: shows " + shapes + " shapes");
                } catch (Helper.Problem | JSONException | RuntimeException ignored) { }
            }
        }, "sofar");
        if (desk != null) watch.start();
        try { return Helper.post(store, "/step", new JSONObject().put("task", task).put("wait", 400).put("content", l)).getString("text"); }
        finally { done[0] = true; }
    }

    /** The first look, with what the user wants, or "". */
    void begin(String idea) throws Helper.Problem, JSONException {
        Helper.wake(c, store);
        JSONObject who = Helper.who(c, store, false);
        // The best model sees and draws best. Only a painting in its own way is left to the quicker one, if the user wants things fast.
        if (!idea.isEmpty()) who.put("model", Helper.BEST);
        task = Helper.post(store, "/begin", who).getString("task");
        String size = wide() + " by " + high();
        String words = "PICTURE TO PAINT\nThe user wants it: " + (idea.isEmpty() ? "your own way" : Eyes.clean(idea, 500));
        if (idea.isEmpty()) { settle(ask(words, fit(photo, 900))); return; }
        settle(ask(words + "\nThe photo is " + size + ". The second picture is the same photo with a grid, to name places in it.", fit(photo, 1200), ruled()));
    }

    /** Another wish for the same picture. False when Claude has forgotten it and has to start anew. */
    boolean change(String wish) throws Helper.Problem, JSONException {
        if (task == null) return false;
        String text;
        try { text = ask("THE USER NOW WANTS: " + Eyes.clean(wish, 500) + "\nThis is how it looks now, before the brush. Answer completely again, with everything that stays and what changes.", fit(now, 900)); }
        catch (Helper.Problem e) { if (over) throw e; Brain.log("paint: starts anew: " + e.getMessage()); task = null; return false; }
        looked = false;
        settle(text);
        return true;
    }

    private void settle(String text) throws Helper.Problem, JSONException {
        JSONObject r;
        try { r = json(text); } catch (JSONException | IndexOutOfBoundsException e) { text = ask("That was not the JSON of a plan, with the drawing after it when there is one. Answer again in that form."); r = json(text); }
        JSONArray look = r.optJSONArray("look");
        if (look != null && look.length() > 0 && !r.has("brush") && !looked) {
            looked = true;
            java.util.List<Bitmap> seen = new java.util.ArrayList<>();
            StringBuilder found = new StringBuilder();
            for (int i = 0; i < Math.min(2, look.length()) && desk != null; i++) {
                String q = look.optString(i).replaceAll("[^\\p{L}\\p{N} ,-]", " ").replaceAll("\\s+", " ").trim();
                if (q.length() < 3 || q.length() > 90 || !decent(q)) continue;
                tell.accept("Looking up " + q);
                Bitmap b = lookUp(c, desk, q);
                Brain.log("paint: looked up " + q + ": " + (b != null));
                if (b != null) { seen.add(b); show.accept(b); found.append("\n- picture ").append(seen.size()).append(": search results for ").append(q); }
            }
            tell.accept("I'm drawing it");
            text = ask("WHAT WAS FOUND" + (found.length() == 0 ? "\nNothing. Go by what you know." : "\nLearn from it how the pose, the cloth and the place look. Copy none of it:" + found) + "\nNow give the plan and the drawing.", seen.toArray(new Bitmap[0]));
            r = json(text);
        }
        Bitmap b = make(text, r, false);
        if (b != null) {
            show.accept(b);
            tell.accept("I'm looking at it once more and correcting it");
            try {
                String better = ask("HOW IT LOOKS NOW\nLook at it as a strict teacher: is it what the user asked for? Body, hands, feet, head, clothes, edges, light. If something is wrong, answer completely again with it corrected. If it is right, answer {\"good\":true}.", fit(b, 1200));
                JSONObject n = json(better);
                if (!n.optBoolean("good")) { Bitmap m = make(better, n, false); if (m != null) { b = m; r = n; show.accept(m); } }
                Brain.log("paint: " + (n.optBoolean("good") ? "keeps the drawing" : "corrected the drawing"));
            } catch (Helper.Problem | JSONException | IndexOutOfBoundsException e) { Brain.log("paint: no second look: " + e.getMessage()); }
            now = b;
        } else { now = photo; matter = null; }
        plan = r;
    }

    // ---- Putting it together

    /** Makes the picture that an answer describes: the photo with changes, or a new scene. Null when it changes nothing. `quick`: only to be looked at. */
    private Bitmap make(String text, JSONObject r, boolean quick) {
        String back = svg(text, "back"), front = svg(text, "front");
        JSONArray dye = r.optJSONArray("recolor");
        boolean fresh = r.optString("base").equals("new") || r.optJSONArray("faces") != null && back != null;
        if (fresh && back == null || !fresh && back == null && front == null && (dye == null || dye.length() == 0)) return null;
        int w = fresh ? LONG * 3 / 4 : photo.getWidth(), h = fresh ? LONG : photo.getHeight(), heads = 0, dyed = 0;
        Bitmap b;
        float[] m = null;
        if (fresh) {
            b = drawn(back, w, h, false);
            if (b == null) return null;
            JSONArray f = r.optJSONArray("faces");
            for (int i = 0; f != null && i < Math.min(4, f.length()); i++) if (face(b, f.optJSONObject(i))) heads++;
        } else {
            int[] px = new int[w * h];
            photo.getPixels(px, 0, w, 0, 0, w, h);
            for (int i = 0; dye != null && i < Math.min(6, dye.length()); i++) {
                JSONObject o = dye.optJSONObject(i);
                JSONArray a = o == null ? null : o.optJSONArray("area");
                String color = o == null ? "" : o.optString("color");
                if (a == null || !color.matches("#[0-9a-fA-F]{6}")) continue;
                float[] xy = corners(a, w, h);
                if (xy.length < 6) continue;
                Look.dye(px, w, h, xy, 0xFF000000 | Integer.parseInt(color.substring(1), 16));
                dyed++;
            }
            float[] who = back == null ? null : person();
            if (back != null && who != null) {
                Bitmap k = drawn(back, w, h, false);
                if (k != null) {
                    int[] p = new int[w * h];
                    k.getPixels(p, 0, w, 0, 0, w, h);
                    for (int i = 0; i < px.length; i++) { float t = who[i]; if (t >= .99f) continue; int x = px[i], y = p[i]; px[i] = 0xFF000000 | mix(x >> 16 & 255, y >> 16 & 255, t) << 16 | mix(x >> 8 & 255, y >> 8 & 255, t) << 8 | mix(x & 255, y & 255, t); }
                    m = new float[px.length];
                    for (int i = 0; i < m.length; i++) m[i] = Math.max(.45f, who[i] * .88f);
                }
            }
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, w, 0, 0, w, h);
        }
        if (front != null) { Bitmap k = drawn(front, w, h, true); if (k != null) new Canvas(b).drawBitmap(k, 0, 0, null); }
        if (!quick) {
            if (m == null) { m = new float[w * h]; java.util.Arrays.fill(m, .6f); }
            matter = m;
            Brain.log("paint: drawing of " + ((back == null ? 0 : back.length()) + (front == null ? 0 : front.length())) + " letters, " + (fresh ? "new, " : "on the photo, ") + heads + " faces, " + dyed + " recoloured");
        }
        return b;
    }
    private static int mix(int a, int b, float t) { return Math.round(a * t + b * (1 - t)); }

    /** Corners as [[x,y],...] or [x,y,...], in the units of the grid, or in parts of the picture. */
    private float[] corners(JSONArray a, int w, int h) {
        java.util.List<Float> l = new java.util.ArrayList<>();
        for (int i = 0; i < a.length() && l.size() < 400; i++) { JSONArray p = a.optJSONArray(i); if (p != null) { l.add((float) p.optDouble(0)); l.add((float) p.optDouble(1)); } else l.add((float) a.optDouble(i)); }
        float[] xy = new float[l.size() / 2 * 2];
        float most = 0;
        for (int i = 0; i < xy.length; i++) { float v = l.get(i); xy[i] = Float.isNaN(v) ? 0 : v; most = Math.max(most, xy[i]); }
        boolean parts = most <= 1.5f;
        for (int i = 0; i < xy.length; i++) { boolean x = i % 2 == 0; xy[i] = Math.max(-w, Math.min(2 * w + h, xy[i] * (parts ? x ? w : h : x ? (float) w / wide() : (float) h / high()))); }
        return xy;
    }

    /** Where the people are in the photo, 1 for each point of them. Worked out on the phone. Null when nobody can be found. */
    private synchronized float[] person() {
        if (person != null) return person.length == 0 ? null : person;
        int w = photo.getWidth(), h = photo.getHeight();
        long at = SystemClock.uptimeMillis();
        try (com.google.mlkit.vision.segmentation.Segmenter s = com.google.mlkit.vision.segmentation.Segmentation.getClient(new com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.Builder().setDetectorMode(com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build())) {
            com.google.mlkit.vision.segmentation.SegmentationMask k = com.google.android.gms.tasks.Tasks.await(s.process(com.google.mlkit.vision.common.InputImage.fromBitmap(photo, 0)), 20, TimeUnit.SECONDS);
            java.nio.ByteBuffer f = k.getBuffer();
            f.rewind();
            float[] m = new float[w * h];
            int mw = k.getWidth(), mh = k.getHeight();
            float[] raw = new float[mw * mh];
            for (int i = 0; i < raw.length; i++) raw[i] = f.getFloat();
            double sum = 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                float u = Math.max(0, Math.min(mw - 1.001f, (x + .5f) * mw / w - .5f)), v = Math.max(0, Math.min(mh - 1.001f, (y + .5f) * mh / h - .5f));
                int i = (int) u, j = (int) v, i1 = Math.min(mw - 1, i + 1), j1 = Math.min(mh - 1, j + 1);
                float a = u - i, b = v - j, p = (raw[j * mw + i] * (1 - a) + raw[j * mw + i1] * a) * (1 - b) + (raw[j1 * mw + i] * (1 - a) + raw[j1 * mw + i1] * a) * b;
                // A clear edge that is still a little soft.
                m[y * w + x] = Math.max(0, Math.min(1, (p - .5f) * 3.5f + .5f));
                sum += m[y * w + x];
            }
            person = sum < w * h * .01 ? new float[0] : m;
            Brain.log("paint: people fill " + Math.round(100 * sum / (w * h)) + "% after " + (SystemClock.uptimeMillis() - at) + " ms");
        } catch (Exception | LinkageError e) { Brain.log("paint: nobody cut out: " + e); person = new float[0]; if (e instanceof InterruptedException) Thread.currentThread().interrupt(); }
        return person.length == 0 ? null : person;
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
    private static synchronized Bitmap shoot(Activity c, WebView v, String url, String page, int rest, boolean clear) {
        CountDownLatch l = new CountDownLatch(1);
        Bitmap[] out = {null};
        boolean web = page == null;
        c.runOnUiThread(() -> {
            if (c.isDestroyed() || !v.isAttachedToWindow()) { l.countDown(); return; }
            v.setBackgroundColor(clear ? 0 : 0xFFFFFFFF);
            v.getSettings().setJavaScriptEnabled(web);
            v.getSettings().setBlockNetworkLoads(!web);
            Runnable take = () -> {
                if (l.getCount() == 0) return;
                try { Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); Canvas k = new Canvas(b); if (!clear) k.drawColor(0xFFFFFFFF); k.translate(-v.getScrollX(), -v.getScrollY()); v.draw(k); out[0] = b; } catch (RuntimeException e) { Brain.log("desk: " + e); }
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
        return shoot(c, v, at + Uri.encode(q), null, 2500, false);
    }

    /** A drawing as a picture of this size. `clear`: with nothing where nothing is drawn. */
    private Bitmap drawn(String svg, int w, int h, boolean clear) {
        if (desk == null) return null;
        // Stretched over the whole desk, whatever its shape, and back to its own after that.
        int g = svg.indexOf('>');
        String s = svg.substring(0, g).replaceAll("\\s(?:width|height|preserveAspectRatio|style)\\s*=\\s*(?:\"[^\"]*\"|'[^']*')", "") + " preserveAspectRatio=\"none\"" + svg.substring(g);
        if (!s.substring(0, s.indexOf('>')).contains("viewBox")) s = s.replaceFirst("<svg", "<svg viewBox=\"0 0 " + (clear ? wide() + " " + high() : "900 1200") + "\"");
        Bitmap b = shoot(c, desk, null, "<!doctype html><meta name=viewport content='width=device-width'><style>html,body{margin:0;height:100%;overflow:hidden;background:" + (clear ? "transparent" : "#fff") + "}svg{display:block;width:100vw;height:100vh}</style>" + s, 60, clear);
        if (b == null) return null;
        Bitmap big = Bitmap.createScaledBitmap(b, w, h, true);
        return big.isMutable() ? big : big.copy(Bitmap.Config.ARGB_8888, true);
    }

    /** Puts the head from the photo, with its hair, on the drawn body. What is behind the head stays away. */
    private boolean face(Bitmap on, JSONObject f) {
        JSONArray a = f == null ? null : f.optJSONArray("from"), t = f == null ? null : f.optJSONArray("to");
        if (a == null || t == null || a.length() < 4 || t.length() < 3) return false;
        int pw = photo.getWidth(), ph = photo.getHeight();
        float x = num(a, 0) * pw, y = num(a, 1) * ph, rx = num(a, 2) * pw, ry = num(a, 3) * ph;
        float u = num(t, 0) * on.getWidth(), w = num(t, 1) * on.getHeight(), to = num(t, 2) * on.getHeight(), turn = (float) t.optDouble(3, 0);
        if (rx < 6 || ry < 6 || to < 6 || rx > pw || ry > ph || to > on.getHeight() / 2f) return false;
        if (Float.isNaN(turn)) turn = 0;
        float[] who = person();
        int x0 = Math.round(x - rx), y0 = Math.round(y - ry), bw = Math.round(2 * rx), bh = Math.round(2 * ry);
        int[] cut = new int[bw * bh], line = new int[pw];
        for (int j = 0; j < bh; j++) {
            int v = y0 + j;
            if (v < 0 || v >= ph) continue;
            photo.getPixels(line, 0, pw, 0, v, pw, 1);
            for (int i = 0; i < bw; i++) {
                int q = x0 + i;
                if (q < 0 || q >= pw) continue;
                float dx = (i + .5f - rx) / rx, dy = (j + .5f - ry) / ry, d = (float) Math.sqrt(dx * dx + dy * dy);
                float k = Math.max(0, Math.min(1, (1 - d) / .12f)) * (who == null ? 1 : who[v * pw + q]);
                cut[j * bw + i] = Math.round(k * 255) << 24 | line[q] & 0xFFFFFF;
            }
        }
        Bitmap head = Bitmap.createBitmap(cut, bw, bh, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.postTranslate(-rx, -ry); m.postScale(to / ry, to / ry); m.postRotate(Math.max(-60, Math.min(60, turn))); m.postTranslate(u, w);
        new Canvas(on).drawBitmap(head, m, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
        return true;
    }
    private static float num(JSONArray a, int i) { double v = a.optDouble(i); return Double.isNaN(v) ? 0 : (float) Math.max(0, Math.min(1, v)); }
}
