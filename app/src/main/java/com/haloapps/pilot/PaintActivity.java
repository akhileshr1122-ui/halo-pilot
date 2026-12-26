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
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Random;

/** Show Halo a picture and it paints it, stroke by stroke. All of it happens on the phone; the photo is not kept. */
public final class PaintActivity extends Activity {
    static volatile PaintActivity on;
    private static final int LONG = 1200, SECONDS = 26;
    private Ui ui;
    private LinearLayout page;
    private TextureView eye;
    private CameraDevice camera;
    private Easel easel;
    private boolean shot;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        page = ui.stack(true, Gravity.NO_GRAVITY);
        page.setBackgroundColor(Ui.WHITE);
        page.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()); v.setPadding(in.left + ui.dp(20), in.top + ui.dp(16), in.right + ui.dp(20), in.bottom + ui.dp(20)); return WindowInsets.CONSUMED; });
        setContentView(page);
        look();
    }

    @Override protected void onResume() { super.onResume(); on = this; if (!shot) open(); }
    @Override protected void onPause() { super.onPause(); if (on == this) on = null; close(); }

    /** What the user says while this is open. False when it is meant for something else. */
    boolean said(String text) {
        String t = Voice.tidy(text).toLowerCase(java.util.Locale.ROOT).replaceAll("[,.!?]", "").replaceAll("^(?:okay|ok|please|now) (?=\\w)|(?<=\\w) (?:now|please)$", "");
        if (!shot && t.matches("(?:now|go|yes|ready|i'm ready|take it|paint|paint it|paint this|paint this picture|start|okay|ok|capture|take the picture)")) { paint(); return true; }
        if (shot && t.matches("(?:save|save it|save that|save this|save the painting|keep it)")) { save(); return true; }
        if (shot && t.matches("(?:another|another one|again|paint another|paint another one|next|next one|new one)")) { look(); open(); return true; }
        if (t.matches("(?:close|done|exit|stop|finish|go back|back)")) { finish(); return true; }
        return false;
    }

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
        shot = false;
        if (easel != null) { easel.stop(); easel = null; }
        page.removeAllViews();
        head("Show me a picture");
        eye = new TextureView(this);
        eye.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { open(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { close(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        frame(eye);
        page.addView(ui.text(WakeService.on != null ? "Fill the frame with it, then say “now”." : "Fill the frame with it, then tap the button.", 16, 23, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 4, 0, 4, 16));
        page.addView(ui.button("Paint it", Ui.BLUE, Ui.WHITE, 28, this::paint), ui.at(Ui.FILL, 56, 0, 0, 0, 0));
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] got) { super.onRequestPermissionsResult(code, p, got); if (got.length > 0 && got[0] == PackageManager.PERMISSION_GRANTED) open(); else finish(); }

    private boolean opening;
    @SuppressLint("MissingPermission")
    private void open() {
        if (eye == null || !eye.isAvailable() || camera != null || opening || shot) return;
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

    private void paint() {
        if (shot || eye == null) return;
        Bitmap b = null;
        // Test build only: a given picture in place of the camera's.
        File given = new File(getFilesDir(), "picture.png");
        if (BuildConfig.DEBUG && given.exists()) b = BitmapFactory.decodeFile(given.getPath());
        else if (eye.isAvailable()) b = eye.getBitmap(LONG * 3 / 4, LONG);
        if (b == null) return;
        shot = true;
        close();
        float k = (float) LONG / Math.max(b.getWidth(), b.getHeight());
        Bitmap photo = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * k), Math.round(b.getHeight() * k), true);
        page.removeAllViews();
        eye = null;
        head("Painting");
        easel = new Easel(photo);
        frame(easel);
        TextView note = ui.text("One moment, I'm looking at it", 16, 23, 400, Ui.SOFT);
        page.addView(note, ui.at(Ui.FILL, Ui.WRAP, 4, 0, 4, 16));
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button("Paint another", Ui.FIELD, Ui.INK, 28, () -> { look(); open(); }), ui.rest(56));
        LinearLayout.LayoutParams p = ui.rest(56);
        p.leftMargin = ui.dp(10);
        row.addView(ui.button("Save", Ui.BLUE, Ui.WHITE, 28, this::save), p);
        page.addView(row);
        Easel mine = easel;
        new Thread(() -> {
            int w = photo.getWidth(), h = photo.getHeight();
            int[] x = new int[w * h];
            photo.getPixels(x, 0, w, 0, 0, w, h);
            long at = SystemClock.uptimeMillis();
            List<Painter.Stroke> all = new Painter(x, w, h).paint();
            Brain.log("paint: " + all.size() + " strokes after " + (SystemClock.uptimeMillis() - at) + " ms");
            runOnUiThread(() -> { if (easel == mine) mine.start(all, () -> { note.setText(WakeService.on != null ? "Done. Say “save it” or “another one”." : "Done"); Brain.log("paint: done"); }); note.setText("Watch"); });
        }, "painter").start();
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
        private final Bitmap done;
        private final Canvas on;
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

        void start(List<Painter.Stroke> all, Runnable end) { this.all = all; this.end = end; began = SystemClock.uptimeMillis(); invalidate(); }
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
