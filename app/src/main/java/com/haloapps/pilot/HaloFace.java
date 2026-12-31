package com.haloapps.pilot;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;

/** The face of a bot: a small ring of light with a movement of its own, the same eight as on the laptop. Quick while the bot works, calm while it rests. */
final class HaloFace extends View {
    static final String[] SHAPES = {"Comet", "Petals", "Tide", "Twins", "Ripple", "Rays", "Ribbon", "Prism"};
    static final int[][] TINTS = {{0x35C7C0, 0x4C8DFF}, {0xFF7A66, 0xFFC24B}, {0x9B86FF, 0xFF7AC8}, {0xA7D94B, 0x2FC79A}, {0xFFB547, 0xFF6B5E}, {0xFF6FA8, 0xA77BFF}, {0x58A6FF, 0x5BE0E6}, {0x4BD69B, 0xC7E85A}};
    private int shape, tint; private Bot.Is mood = Bot.Is.READY; private double phase, speed = .5; private long last; private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final Path path = new Path(); private final boolean calm;
    HaloFace(Context c, int shape, int tint) { super(c); this.shape = shape; this.tint = tint; phase = shape * 1.7; p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); calm = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1) == 0; }
    HaloFace(Context c, Bot b) { this(c, b.shape(), b.tint()); mood(b.state()); }
    void mood(Bot.Is m) { if (mood == m) return; mood = m; invalidate(); } void set(int s, int t) { shape = s; tint = t; invalidate(); }
    static int mix(int a, int b, double k) { int r = 0; for (int i = 0; i < 24; i += 8) { int x = a >> i & 255, y = b >> i & 255; r |= (int) (x + (y - x) * k) << i; } return r; }
    private void fill(int c, double k) { p.setStyle(Paint.Style.FILL); p.setColor((int) (255 * Math.max(0, Math.min(1, k))) << 24 | c & 0xFFFFFF); } private void line(int c, double k, double w) { fill(c, k); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth((float) w); }
    private void dot(Canvas c, double x, double y, double r) { c.drawCircle((float) x, (float) y, (float) r, p); }
    @Override protected void onDraw(Canvas c) {
        double s = Math.min(getWidth(), getHeight()); if (s < 4) return; long now = SystemClock.uptimeMillis(); double dt = last == 0 ? 0 : Math.min(.2, (now - last) / 1000.0); last = now; double want = mood == Bot.Is.WORKS ? 2.4 : mood == Bot.Is.NEEDS ? 1.3 : mood == Bot.Is.WAITS ? .8 : .45; speed += (want - speed) * Math.min(1, dt * 3); if (!calm) phase += dt * speed; double t = phase;
        int a = TINTS[tint & 7][0], b = TINTS[tint & 7][1]; double r = s * .4, w = s * .085, m = s / 2; float f = (float) m, k0 = (float) (mood == Bot.Is.NEEDS ? 1 + .06 * Math.sin(t * 4) : 1 + .025 * Math.sin(t * 1.6)); c.save(); c.scale(k0, k0, f, f);
        fill(a, 1); p.setShader(new RadialGradient(f, f, f, 0x33000000 | a, a, Shader.TileMode.CLAMP)); dot(c, m, m, m); p.setShader(null);
        switch (shape & 7) {
            case 0 -> { line(a, .2, w * .5); dot(c, m, m, r * .84); for (int i = 26; i >= 0; i--) { double k = 1 - i / 26.0, an = t * 2.2 - i * .13; fill(mix(b, a, k), .15 + .85 * k); dot(c, m + Math.cos(an) * r * .84, m + Math.sin(an) * r * .84, w * (.25 + .75 * k)); } fill(mix(a, 0xFFFFFF, .75), 1); dot(c, m + Math.cos(t * 2.2) * r * .84, m + Math.sin(t * 2.2) * r * .84, w * .6); }
            case 1 -> { for (int i = 0; i < 6; i++) { double o = .5 + .5 * Math.sin(t * 1.5 + i * Math.PI / 3), x = m + r * (.42 + .16 * o), rx = r * (.42 + .06 * o), ry = r * .24; c.save(); c.rotate((float) (i * 60 + t * 22), f, f); fill(i % 2 == 0 ? a : b, .62); c.drawOval((float) (x - rx), (float) (m - ry), (float) (x + rx), (float) (m + ry), p); c.restore(); } fill(mix(a, 0xFFFFFF, .8), 1); dot(c, m, m, r * .15); }
            case 2 -> { for (int l = 0; l < 2; l++) { path.rewind(); for (int i = 0; i <= 72; i++) { double an = i * Math.PI / 36, q = r * (.8 + .13 * Math.sin(an * (l == 0 ? 5 : 4) + t * (l == 0 ? 2 : -1.6)) + .05 * Math.sin(an * 2 - t)); float x = (float) (m + Math.cos(an) * q), y = (float) (m + Math.sin(an) * q); if (i == 0) path.moveTo(x, y); else path.lineTo(x, y); } path.close(); line(l == 0 ? a : b, l == 0 ? 1 : .75, w * (l == 0 ? .9 : .6)); c.drawPath(path, p); } }
            case 3 -> { for (int l = 0; l < 2; l++) { int q = l == 0 ? a : b; c.save(); c.rotate(l == 0 ? 35 : -35, f, f); line(q, .28, w * .4); c.drawOval((float) (m - r), (float) (m - r * .45), (float) (m + r), (float) (m + r * .45), p); for (int i = 9; i >= 0; i--) { double an = t * 2.4 + l * Math.PI - i * .11, k = 1 - i / 9.0; fill(q, .12 + .88 * k); dot(c, m + Math.cos(an) * r, m + Math.sin(an) * r * .45, w * (.4 + .65 * k)); } c.restore(); } fill(mix(a, 0xFFFFFF, .7), 1); dot(c, m, m, w * .55); }
            case 4 -> { for (int i = 0; i < 3; i++) { double k = (t * .45 + i / 3.0) % 1; line(mix(a, b, k), Math.sin(Math.PI * Math.min(1, k * 1.05)) * .95, w * (1.1 - .6 * k)); dot(c, m, m, r * (.22 + .8 * k)); } fill(mix(a, 0xFFFFFF, .35), 1); dot(c, m, m, r * (.2 + .03 * Math.sin(t * 3))); }
            case 5 -> { for (int i = 0; i < 14; i++) { double an = i * Math.PI / 7 + t * .15, k = Math.pow(.5 + .5 * Math.cos(an * 2 - t * 2.6), 2), x = Math.cos(an), y = Math.sin(an); line(mix(b, a, k), .4 + .6 * k, w * .72); c.drawLine((float) (m + x * r * .46), (float) (m + y * r * .46), (float) (m + x * r * (.62 + .4 * k)), (float) (m + y * r * (.62 + .4 * k)), p); } }
            case 6 -> { int n = 72; double x0 = 0, y0 = 0; for (int i = 0; i <= n; i++) { double q = i * 2 * Math.PI / n, x = m + r * .98 * Math.sin(2 * q + t * .7), y = m + r * .92 * Math.cos(3 * q); if (i > 0) { double k = .5 + .5 * Math.sin(q * 2 + t * 2.2); line(mix(mix(0x0E1118, b, .7), a, k), 1, w * (.34 + .5 * k)); c.drawLine((float) x0, (float) y0, (float) x, (float) y, p); } x0 = x; y0 = y; } }
            default -> { for (int l = 0; l < 3; l++) { int sides = 3 + l; double turn = t * (l % 2 == 0 ? .8 : -.6) + l * .5, q = r * (.98 - l * .22); path.rewind(); for (int i = 0; i < sides; i++) { double an = turn + i * 2 * Math.PI / sides - Math.PI / 2; float x = (float) (m + Math.cos(an) * q), y = (float) (m + Math.sin(an) * q); if (i == 0) path.moveTo(x, y); else path.lineTo(x, y); } path.close(); int g = mix(a, b, l / 2.0); fill(g, .14); c.drawPath(path, p); line(g, 1 - l * .15, w * .62); c.drawPath(path, p); } }
        }
        c.restore(); if (mood == Bot.Is.NEEDS) { fill(0x0E1118, 1); dot(c, s * .86, s * .86, s * .15); fill(0xFFB547, 1); dot(c, s * .86, s * .86, s * .1); }
        if (!calm && isShown()) postInvalidateDelayed(mood == Bot.Is.READY ? 50 : 16);
    }
}
