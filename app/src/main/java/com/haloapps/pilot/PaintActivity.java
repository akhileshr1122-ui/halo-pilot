package com.haloapps.pilot;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Random;

/**
 * Show Halo a picture and it paints it, stroke by stroke. Claude looks at the picture once and decides how to see it: what matters,
 * the light, the colours, the brush. The painting itself happens on the phone. An exact copy needs no Claude. The photo is not kept.
 */
public final class PaintActivity extends Activity {
    static volatile PaintActivity on;
    private static final int LONG = 1500, SECONDS = 30;
    private Ui ui;
    private LinearLayout page;
    private TextureView eye;
    private CameraDevice camera;
    private Easel easel;
    private boolean shot;
    /** What the user wants it to be like, in their words. */
    private String idea = "";
    /** The picture in front of the camera, only while its painting is on the screen. */
    private Bitmap photo;
    private Thread thinks;
    /** A picture from the gallery, in place of the camera. */
    private Bitmap held;
    /** Behind the easel: turns Claude's drawing into a picture, and looks things up. */
    private android.webkit.WebView desk;
    /** The picture on the easel with Claude, who can change it further. */
    private Scene work;
    /** In front of the easel while Claude works: what it looks up and draws, as it comes. */
    private android.widget.ImageView board;
    private TextView note;
    private boolean free;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        page = ui.stack(true, Gravity.NO_GRAVITY);
        page.setBackgroundColor(Ui.WHITE);
        page.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); v.setPadding(in.left + ui.dp(20), in.top + ui.dp(16), in.right + ui.dp(20), in.bottom + ui.dp(20)); return WindowInsets.CONSUMED; });
        setContentView(page);
        take(getIntent());
    }

    @Override protected void onNewIntent(android.content.Intent i) { super.onNewIntent(i); setIntent(i); take(i); if (on == this) open(); }
    /** With a wish, and with a picture that was on the screen. Both can be missing. */
    private void take(android.content.Intent i) {
        String wish = String.valueOf(i.getStringExtra("idea")).replaceAll("^null$", ""), file = i.getStringExtra("photo");
        shot = false; idea = "";
        held = file == null ? null : BitmapFactory.decodeFile(file);
        if (file != null) new File(file).delete();
        idea = wish;
        look();
        if (held != null) page.post(() -> paint(true));
    }
    @Override protected void onDestroy() { super.onDestroy(); leave(); if (easel != null) easel.stop(); if (desk != null) desk.destroy(); }
    private void leave() { Scene w = work; work = null; if (w != null) new Thread(w::end).start(); if (thinks != null) thinks.interrupt(); }

    @Override protected void onResume() { super.onResume(); on = this; if (!shot) open(); }
    @Override protected void onPause() { super.onPause(); if (on == this) on = null; close(); }

    /** What the user says while this is open. False when it is meant for something else. */
    boolean said(String text) {
        String t = Voice.tidy(text).toLowerCase(java.util.Locale.ROOT).replaceAll("[,.!?]", "").replaceAll("^(?:okay|ok|please|now) (?=\\w)|(?<=\\w) (?:now|please)$", "");
        if (!shot && t.matches("(?:(?:make |paint )?(?:an? )?(?:exact )?copy(?: it| this)?|exactly(?: like (?:this|it))?|(?:paint|copy) it exactly)")) { paint(false); return true; }
        // "Paint it like a stormy night", "make it warmer", "more colour": also after it is done, with the same picture.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:(?:paint|make|do|try) (?:it|this|that)(?: again)? |(?:again|try again|once more) (?:but )?|(?:paint|draw|make|show) (?=(?:me|us|her|him|them|(?:this|that|the|my) \\w+|as if|as though|like) ))(.{3,})|((?:more|less|like|in|as|without|with) .{3,})").matcher(t);
        if (m.matches()) { String x = m.group(1) != null ? m.group(1) : m.group(2); wish(m.group(2) != null && m.group(2).equals(t) ? t : x); return true; }
        if (!shot && t.matches("(?:now|go|yes|ready|i'm ready|take it|paint|paint it|paint this|paint this picture|start|okay|ok|capture|take the picture)")) { paint(true); return true; }
        if (shot && t.matches("(?:save|save it|save that|save this|save the painting|keep it)")) { save(); return true; }
        if (shot && t.matches("(?:another|another one|again|paint another|paint another one|next|next one|new one)")) { look(); open(); return true; }
        if (t.matches("(?:close|done|exit|stop|finish|go back|back)")) { finish(); return true; }
        return false;
    }

    /** How to paint it, or what to change in what is painted. In front of the camera it takes the picture. */
    void wish(String x) {
        x = x.trim();
        if (x.isEmpty()) return;
        Brain.log("paint: wish: " + x);
        boolean more = shot && !idea.isEmpty();
        idea = more ? idea + ", now " + x : x;
        if (!shot) paint(true); else change(x);
    }

    /** The line to type a wish in. */
    private void prompt(String hint) {
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        android.widget.EditText box = new android.widget.EditText(this);
        box.setHint(hint); box.setTextSize(16); box.setTextColor(Ui.INK); box.setHintTextColor(Ui.SOFT); box.setTypeface(Ui.font(this, 400));
        box.setBackground(ui.box(Ui.FIELD, 26)); box.setPadding(ui.dp(20), ui.dp(12), ui.dp(12), ui.dp(12)); box.setMinHeight(ui.dp(52));
        box.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        box.setHorizontallyScrolling(false); box.setMaxLines(3);
        box.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        Runnable send = () -> {
            String x = box.getText().toString().trim();
            if (x.isEmpty()) { box.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(box, 0); return; }
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(box.getWindowToken(), 0);
            box.setText(""); box.clearFocus();
            wish(x);
        };
        box.setOnEditorActionListener((v, a, e) -> { if (e != null && e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true; send.run(); return true; });
        box.setContentDescription("How to paint it");
        Ui.spot(box);
        row.addView(box, ui.rest(Ui.WRAP));
        LinearLayout.LayoutParams p = ui.at(52, 52, 0, 0, 0, 0);
        p.leftMargin = ui.dp(8);
        row.addView(ui.icon("Send", SEND, Ui.BLUE, Ui.WHITE, send), p);
        LinearLayout.LayoutParams l = ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 10);
        page.addView(row, l);
    }
    private static final String SEND = "M12 19V5M5.5 11.5L12 5L18.5 11.5";

    private void head(String title) {
        LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL);
        top.addView(ui.text(title, 28, 35, 600, Ui.INK), ui.rest(Ui.WRAP));
        top.addView(ui.icon("Close", Ui.CROSS, Ui.FIELD, Ui.INK, this::finish), ui.at(44, 44, 0, 0, 0, 0));
        page.addView(top);
    }

    private static void round(View v, float r) { v.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View x, Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), r); } }); v.setClipToOutline(true); }

    /** Keeps three to four, as the camera does. */
    private FrameLayout frame(View in) {
        FrameLayout f = new FrameLayout(this) {
            @Override protected void onMeasure(int w, int h) { int a = MeasureSpec.getSize(w), b = MeasureSpec.getSize(h), x = Math.min(a, b * 3 / 4); super.onMeasure(MeasureSpec.makeMeasureSpec(x, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(x * 4 / 3, MeasureSpec.EXACTLY)); }
        };
        f.setBackgroundColor(Ui.NIGHT);
        f.addView(in, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        round(f, ui.dp(28));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.FILL, 0, 1);
        p.gravity = Gravity.CENTER_HORIZONTAL; p.topMargin = ui.dp(18); p.bottomMargin = ui.dp(18);
        FrameLayout room = new FrameLayout(this);
        room.addView(f, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        page.addView(room, p);
        return f;
    }

    private void look() {
        if (shot) idea = "";
        shot = false; photo = null; board = null;
        leave();
        if (desk != null) { android.webkit.WebView old = desk; desk = null; page.post(old::destroy); }
        if (easel != null) { easel.stop(); easel = null; }
        page.removeAllViews();
        head(held == null ? "Show me a picture" : "Your photo");
        eye = new TextureView(this);
        eye.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { open(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        if (held == null) frame(eye);
        else { android.widget.ImageView i = new android.widget.ImageView(this); i.setImageBitmap(held); i.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER); i.setContentDescription("Your photo"); frame(i); }
        page.addView(ui.text(!idea.isEmpty() ? "I'll paint: " + idea + "." + (WakeService.on != null ? " Say “now”." : "") : held == null ? "Fill the frame with it. " + (WakeService.on != null ? "Say how to paint it, or type it." : "Then say below how to paint it.") : WakeService.on != null ? "Say how to paint it, or type it." : "Type how to paint it.", 16, 23, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 4, 0, 4, 12));
        prompt("In a white saree, black shirt…");
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button(held == null ? "Choose a photo" : "Use the camera", Ui.FIELD, Ui.INK, 26, () -> {
            if (held != null) { held = null; look(); open(); return; }
            try { startActivityForResult(new android.content.Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), 2); } catch (RuntimeException e) { Brain.log("no photo picker"); }
        }), ui.rest(52));
        LinearLayout.LayoutParams p = ui.rest(52);
        p.leftMargin = ui.dp(10);
        row.addView(ui.button("Exact copy", Ui.FIELD, Ui.INK, 26, () -> paint(false)), p);
        page.addView(row);
        page.addView(ui.button("Paint it", Ui.BLUE, Ui.WHITE, 28, () -> paint(true)), ui.at(Ui.FILL, 56, 0, 10, 0, 0));
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] got) { super.onRequestPermissionsResult(code, p, got); if (got.length > 0 && got[0] == PackageManager.PERMISSION_GRANTED) open(); else finish(); }

    @Override protected void onActivityResult(int code, int result, android.content.Intent i) {
        super.onActivityResult(code, result, i);
        if (code != 2 || result != RESULT_OK || i == null || i.getData() == null) return;
        try {
            held = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(), i.getData()), (d, info, src) -> {
                d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                float k = (float) LONG / Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (k < 1) d.setTargetSize(Math.round(info.getSize().getWidth() * k), Math.round(info.getSize().getHeight() * k));
            });
            String keep = idea;
            close(); look(); idea = keep;
        } catch (IOException | RuntimeException e) { Brain.log("paint: no photo: " + e); android.widget.Toast.makeText(this, "That photo could not be opened.", android.widget.Toast.LENGTH_LONG).show(); }
    }

    private boolean opening;
    @SuppressLint("MissingPermission")
    private void open() {
        if (held != null || eye == null || !eye.isAvailable() || camera != null || opening || shot) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[] {Manifest.permission.CAMERA}, 1); return; }
        CameraManager m = getSystemService(CameraManager.class);
        try {
            String id = null;
            for (String i : m.getCameraIdList()) { Integer f = m.getCameraCharacteristics(i).get(CameraCharacteristics.LENS_FACING); if (id == null || f != null && f == CameraCharacteristics.LENS_FACING_BACK) { id = i; if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) break; } }
            if (id == null) { trouble(); return; }
            opening = true;
            m.openCamera(id, getMainExecutor(), new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice c) { opening = false; camera = c; if (isDestroyed() || eye == null || !eye.isAvailable()) { close(); return; } stream(); }
                @Override public void onDisconnected(CameraDevice c) { opening = false; close(); }
                @Override public void onError(CameraDevice c, int e) { opening = false; Brain.log("camera error " + e); close(); trouble(); }
            });
        } catch (CameraAccessException | RuntimeException e) { opening = false; Brain.log("no camera: " + e); trouble(); }
    }

    private void trouble() { Brain.log("paint: no camera"); if (BuildConfig.DEBUG) return; android.widget.Toast.makeText(this, "The camera is in use by another app.", android.widget.Toast.LENGTH_LONG).show(); }

    @SuppressWarnings("deprecation") // The short form is enough for one plain preview.
    private void stream() {
        try {
            SurfaceTexture t = eye.getSurfaceTexture();
            t.setDefaultBufferSize(1440, 1080);
            Surface s = new Surface(t);
            CaptureRequest.Builder r = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            r.addTarget(s);
            r.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            camera.createCaptureSession(List.of(s), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession x) { try { x.setRepeatingRequest(r.build(), null, null); Brain.log("paint: sees"); } catch (CameraAccessException | IllegalStateException e) { Brain.log("camera: " + e); } }
                @Override public void onConfigureFailed(CameraCaptureSession x) { trouble(); }
            }, new android.os.Handler(getMainLooper()));
        } catch (CameraAccessException | RuntimeException e) { Brain.log("camera: " + e); }
    }

    private void close() { CameraDevice c = camera; camera = null; if (c != null) c.close(); }

    private void paint(boolean free) {
        if (shot || eye == null && held == null) return;
        Bitmap b = null;
        // Test build only: a given picture in place of the camera's.
        File given = new File(getFilesDir(), "picture.png");
        if (BuildConfig.DEBUG && given.exists()) b = BitmapFactory.decodeFile(given.getPath());
        else if (held != null) b = held;
        else if (eye.isAvailable()) b = eye.getBitmap(LONG * 3 / 4, LONG);
        if (b == null) return;
        shot = true;
        close();
        float k = (float) LONG / Math.max(b.getWidth(), b.getHeight());
        paint(Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true), free);
    }

    private void paint(Bitmap photo, boolean free) {
        if (photo == null) return;
        this.photo = photo;
        this.free = free;
        if (easel != null) easel.stop();
        leave();
        page.removeAllViews();
        eye = null;
        if (free && !Scene.decent(idea)) { undressed(); return; }
        head("Painting");
        easel = new Easel(photo);
        FrameLayout f = frame(easel);
        if (desk != null) desk.destroy();
        desk = null;
        if (free) { desk = Scene.desk(this); f.addView(desk, 0, new FrameLayout.LayoutParams(Scene.W, Scene.H)); }
        board = new android.widget.ImageView(this);
        board.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        board.setContentDescription("What I'm working on");
        board.setImageBitmap(photo);
        f.addView(board, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        note = ui.text(free ? "I'm looking at it and thinking how to paint it" : "One moment, I'm looking at it", 16, 23, 400, Ui.SOFT);
        note.setMaxLines(4);
        page.addView(note, ui.at(Ui.FILL, Ui.WRAP, 4, 0, 4, 12));
        prompt("Change something…");
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button("Paint another", Ui.FIELD, Ui.INK, 28, () -> { look(); open(); }), ui.rest(56));
        LinearLayout.LayoutParams p = ui.rest(56);
        p.leftMargin = ui.dp(10);
        row.addView(ui.button("Save", Ui.BLUE, Ui.WHITE, 28, this::save), p);
        page.addView(row);
        if (!free) { think(null); return; }
        Scene mine = new Scene(this, new Store(this), desk, photo, x -> runOnUiThread(() -> { if (note != null) note.setText(x); }), b -> runOnUiThread(() -> show(b)));
        work = mine;
        think(null);
    }

    private void undressed() {
        Brain.log("paint: not that"); idea = ""; leave();
        page.removeAllViews();
        head("Painting");
        page.addView(ui.text("I paint people dressed, so not that one. Tell me another way to paint it.", 18, 26, 400, Ui.INK), ui.at(Ui.FILL, Ui.WRAP, 0, 24, 0, 24));
        page.addView(ui.button("Back", Ui.FIELD, Ui.INK, 28, () -> { look(); open(); }), ui.at(Ui.FILL, 56, 0, 0, 0, 0));
        easel = null; board = null;
    }

    /** What Claude has in hand right now, in front of the easel. */
    private void show(Bitmap b) {
        if (board == null || !shot || b == null) return;
        board.animate().cancel(); board.setAlpha(1f); board.setVisibility(View.VISIBLE);
        board.setImageBitmap(b);
    }

    /** Something else about the picture that is there already. */
    private void change(String x) {
        if (!Scene.decent(x)) { undressed(); return; }
        if (work == null || thinks != null && thinks.isAlive() && work.plan == null || !free) { paint(photo, true); return; }
        if (thinks != null) thinks.interrupt();
        if (easel != null) easel.stop();
        show(work.now);
        note.setText("Okay, I'm changing that");
        think(x);
    }

    /** Has Claude plan it, then paints it. `change`: only this is new. */
    private void think(String change) {
        Easel mine = easel;
        Scene scene = work;
        Bitmap photo = this.photo;
        String wish = idea;
        thinks = new Thread(() -> {
            String[] name = {""};
            Painter.Plan plan = Painter.Plan.COPY;
            float[] matter = null;
            Bitmap from = photo;
            if (scene != null) try {
                long at = SystemClock.uptimeMillis();
                if (!new Store(this).connected()) throw new Helper.Problem("not connected");
                if (change == null || !scene.change(change)) scene.begin(wish);
                plan = plan(scene.plan, name, at);
                from = scene.now; matter = scene.matter;
            } catch (Helper.Problem | org.json.JSONException | RuntimeException e) {
                if (Thread.interrupted() || easel != mine || scene != work) return;
                Brain.log("paint: no plan, " + e.getMessage());
                name[0] = "That did not come through, so this one is a copy. " + (e instanceof Helper.Problem ? e.getMessage() : "");
            }
            if (Thread.interrupted() || easel != mine || scene != work || isDestroyed()) return;
            int w = from.getWidth(), h = from.getHeight();
            int[] x = new int[w * h];
            from.getPixels(x, 0, w, 0, 0, w, h);
            String words = name[0];
            runOnUiThread(() -> { if (easel == mine && !words.isEmpty()) note.setText(words); });
            long at = SystemClock.uptimeMillis();
            List<Painter.Stroke> all;
            if (plan == Painter.Plan.COPY) all = new Painter(x, w, h, plan).paint();
            else {
                // Nothing of a photo is left: first planes of paint, then the brush goes over all of it, the face as well.
                float[] keep = new float[w * h];
                for (float[] f : plan.focus()) if (f[2] * f[3] < .16f) for (int v = Math.round(f[1] * h); v < Math.min(h, (f[1] + f[3]) * h); v++) for (int u = Math.round(f[0] * w); u < Math.min(w, (f[0] + f[2]) * w); u++) keep[v * w + u] = 1;
                Look.soften(keep, w, h, Math.max(4, w / 60));
                x = Look.planes(x, w, h, Math.max(3, Math.round(Math.max(w, h) / 250f)), keep);
                all = new Painter(x, w, h, plan, matter).paint();
            }
            int cloth = plan.cloth();
            Brain.log("paint: " + all.size() + " strokes after " + (SystemClock.uptimeMillis() - at) + " ms");
            List<Painter.Stroke> strokes = all;
            runOnUiThread(() -> {
                if (easel != mine || scene != work || isDestroyed()) return;
                mine.start(w, h, strokes, cloth, () -> { note.setText((words.isEmpty() ? "Done." : words) + (WakeService.on != null ? free ? " Say “save it”, or what to change." : " Say “save it” or “another one”." : "")); Brain.log("paint: done"); });
                if (words.isEmpty()) note.setText("Watch");
                android.widget.ImageView b = board;
                if (b != null) b.animate().alpha(0).setDuration(900).withEndAction(() -> b.setVisibility(View.GONE));
            });
        }, "painter");
        thinks.start();
    }

    private static int color(String s, int other) { return s.matches("#[0-9a-fA-F]{6}") ? 0xFF000000 | Integer.parseInt(s.substring(1), 16) : other; }
    private static float in(double v, double least, double most, double other) { return (float) (Double.isNaN(v) ? other : Math.max(least, Math.min(most, v))); }

    /** Claude's plan for the brush. Everything it says is checked and cut to size. */
    private Painter.Plan plan(JSONObject r, String[] name, long at) {
        java.util.List<float[]> focus = new java.util.ArrayList<>();
        JSONArray l = r.optJSONArray("focus");
        for (int i = 0; l != null && i < Math.min(8, l.length()); i++) {
            JSONArray f = l.optJSONArray(i);
            if (f == null || f.length() < 4) continue;
            float x = in(f.optDouble(0), 0, .98, 0), y = in(f.optDouble(1), 0, .98, 0);
            focus.add(new float[] {x, y, in(f.optDouble(2), .02, 1 - x, .2), in(f.optDouble(3), .02, 1 - y, .2)});
        }
        java.util.List<Integer> pal = new java.util.ArrayList<>();
        l = r.optJSONArray("palette");
        for (int i = 0; l != null && i < Math.min(10, l.length()); i++) { int c = color(l.optString(i), 0); if (c != 0) pal.add(c); }
        java.util.List<Painter.Stroke> extra = new java.util.ArrayList<>();
        l = r.optJSONArray("extra");
        for (int i = 0; l != null && i < Math.min(80, l.length()); i++) {
            JSONObject e = l.optJSONObject(i);
            JSONArray p = e == null ? null : e.optJSONArray("line");
            if (p == null || p.length() < 4 || p.length() > 60 || p.length() % 2 == 1) continue;
            float[] xy = new float[p.length()];
            for (int j = 0; j < xy.length; j++) xy[j] = in(p.optDouble(j), -.1, 1.1, .5);
            extra.add(new Painter.Stroke(in(e.optDouble("width"), .001, .08, .006), color(e.optString("color"), 0xFFFFFFFF), xy));
        }
        String brush = r.optString("brush");
        name[0] = Eyes.clean(r.optString("name"), 60);
        String why = Eyes.clean(r.optString("say"), 160);
        if (!why.isEmpty() && !why.matches("(?s).*[.!?…]")) why += ".";
        name[0] = name[0].isEmpty() ? why : "“" + name[0] + "”. " + why;
        Brain.log("paint: plan after " + (SystemClock.uptimeMillis() - at) + " ms: " + brush + ", " + focus.size() + " places, " + pal.size() + " colours, " + extra.size() + " own strokes, " + name[0]);
        return new Painter.Plan(focus.toArray(new float[0][]), pal.stream().mapToInt(i -> i).toArray(), in(r.optDouble("pull"), 0, .9, .5), brush, in(r.optDouble("detail"), 0, 1, .5), in(r.optDouble("contrast"), .7, 1.8, 1.25), in(r.optDouble("light"), -1, 1, 0), in(r.optDouble("warm"), -1, 1, 0), color(r.optString("canvas"), Painter.CLOTH), extra);
    }

    private void save() {
        if (easel == null) return;
        Bitmap b = easel.whole();
        new Thread(() -> {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "Halo painting " + new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.ENGLISH).format(new java.util.Date()) + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Halo");
            Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            boolean ok = false;
            if (u != null) try (OutputStream o = getContentResolver().openOutputStream(u)) { ok = b.compress(Bitmap.CompressFormat.JPEG, 95, o); } catch (IOException e) { Brain.log("not saved: " + e); }
            Brain.log("paint: " + (ok ? "saved" : "not saved"));
            String t = ok ? "Saved in your gallery, in the album Halo" : "It could not be saved";
            runOnUiThread(() -> android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show());
        }).start();
    }

    /** The canvas. Strokes are added a few at a time; what is there already is one picture, so it stays quick. */
    private final class Easel extends View {
        private Bitmap done;
        private Canvas on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), show = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Random dice = new Random(3);
        private List<Painter.Stroke> all;
        private int next;
        private long began;
        private Runnable end;

        Easel(Bitmap photo) {
            super(PaintActivity.this);
            done = Bitmap.createBitmap(photo.getWidth(), photo.getHeight(), Bitmap.Config.ARGB_8888);
            on = new Canvas(done);
            on.drawColor(Painter.CLOTH);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            setContentDescription("The painting");
        }

        void start(int w, int h, List<Painter.Stroke> all, int cloth, Runnable end) { if (w != done.getWidth() || h != done.getHeight()) { done = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); on = new Canvas(done); } on.drawColor(cloth); this.all = all; this.end = end; next = 0; began = SystemClock.uptimeMillis(); invalidate(); }
        void stop() { all = null; }
        /** The finished painting, also when it is still being painted. */
        Bitmap whole() { if (all != null) while (next < all.size()) stroke(all.get(next++)); invalidate(); return done; }

        private void stroke(Painter.Stroke s) {
            float[] a = s.xy();
            Path f = new Path();
            f.moveTo(a[0], a[1]);
            for (int i = 2; i + 3 < a.length; i += 2) f.quadTo(a[i], a[i + 1], (a[i] + a[i + 2]) / 2, (a[i + 1] + a[i + 3]) / 2);
            f.lineTo(a[a.length - 2], a[a.length - 1]);
            p.setStrokeWidth(s.width()); p.setColor(s.color() & 0xFFFFFF | 0xF0000000);
            on.drawPath(f, p);
            // The hairs of the brush leave lines, a little lighter or darker.
            int hairs = s.width() > 9 ? 5 : s.width() > 5 ? 2 : 0;
            float dx = a[2] - a[0], dy = a[3] - a[1], l = Math.max(.01f, (float) Math.hypot(dx, dy));
            for (int i = 0; i < hairs; i++) {
                float off = (dice.nextFloat() - .5f) * s.width() * .8f;
                int up = dice.nextInt(37) - 18, c = s.color();
                p.setStrokeWidth(Math.max(1, s.width() * .07f));
                p.setColor(0x6E000000 | some((c >> 16 & 255) + up) << 16 | some((c >> 8 & 255) + up) << 8 | some((c & 255) + up));
                on.save(); on.translate(-dy / l * off, dx / l * off); on.drawPath(f, p); on.restore();
            }
        }
        private int some(int v) { return Math.max(0, Math.min(255, v)); }

        @Override protected void onDraw(Canvas c) {
            if (all != null && next < all.size()) {
                // Slow and big at first, then faster and finer.
                float t = Math.min(1, (SystemClock.uptimeMillis() - began) / (SECONDS * 1000f));
                int to = t >= 1 ? all.size() : (int) (all.size() * Math.pow(t, 2.6));
                for (int k = 0; next < Math.max(to, 1) && k < 400; k++) stroke(all.get(next++));
                if (next >= all.size() && end != null) { Runnable e = end; end = null; post(e); }
            }
            float k = Math.max((float) getWidth() / done.getWidth(), (float) getHeight() / done.getHeight());
            c.translate((getWidth() - done.getWidth() * k) / 2, (getHeight() - done.getHeight() * k) / 2);
            c.scale(k, k);
            c.drawBitmap(done, 0, 0, show);
            if (all != null && next < all.size()) postInvalidateOnAnimation();
        }
    }
}
