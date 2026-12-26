package com.haloapps.pilot;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Turns a photo into brush strokes, the way a painter works: big strokes first, then smaller ones only where they are needed,
 * always along the shapes. After Aaron Hertzmann, "Painterly Rendering with Curved Brush Strokes". No Android in here, so plain tests can run it.
 */
final class Painter {
    /** `xy`: the points of the line, two numbers each. */
    record Stroke(float width, int color, float[] xy) { }

    static final int CLOTH = 0xFFF3EEE4;
    private final int w, h;
    private final int[] photo;
    private final Random dice = new Random(7);

    Painter(int[] photo, int w, int h) { this.photo = photo; this.w = w; this.h = h; }

    /** All strokes, in the order to paint them. */
    List<Stroke> paint() {
        List<Stroke> all = new ArrayList<>();
        int[] canvas = new int[w * h];
        java.util.Arrays.fill(canvas, CLOTH);
        float unit = Math.max(w, h) / 900f;
        int[] brushes = {44, 22, 11, 5, 3};
        int[] picky = {0, 34, 38, 40, 48};
        for (int b = 0; b < brushes.length; b++) {
            int r = Math.max(2, Math.round(brushes[b] * unit / 2));
            int[] like = blur(photo, Math.max(1, Math.round(r * .55f)));
            layer(all, canvas, like, r, picky[b], b);
        }
        return all;
    }

    private void layer(List<Stroke> all, int[] canvas, int[] like, int r, int picky, int depth) {
        float[] light = new float[w * h];
        for (int i = 0; i < light.length; i++) light[i] = grey(like[i]);
        int step = Math.max(2, Math.round(r * (depth < 2 ? 1.05f : 1.3f)));
        List<Stroke> now = new ArrayList<>();
        for (int y = step / 2; y < h; y += step) for (int x = step / 2; x < w; x += step) {
            // Where in this little square is the painting most wrong?
            long sum = 0; int worst = -1, wx = x, wy = y, n = 0;
            for (int v = Math.max(0, y - step / 2); v < Math.min(h, y + step / 2 + 1); v++) for (int u = Math.max(0, x - step / 2); u < Math.min(w, x + step / 2 + 1); u++) { int d = apart(canvas[v * w + u], like[v * w + u]); sum += d; n++; if (d > worst) { worst = d; wx = u; wy = v; } }
            if (depth == 0 || sum / Math.max(1, n) > picky) now.add(stroke(canvas, like, light, wx, wy, r, depth));
        }
        java.util.Collections.shuffle(now, dice);
        for (Stroke s : now) { all.add(s); mark(canvas, s); }
    }

    private Stroke stroke(int[] canvas, int[] like, float[] light, int x0, int y0, int r, int depth) {
        int c = like[y0 * w + x0];
        List<Float> p = new ArrayList<>();
        float x = x0, y = y0, dx = 0, dy = 0;
        p.add(x); p.add(y);
        int most = depth == 0 ? 7 : depth < 3 ? 10 : 8;
        for (int i = 1; i < most; i++) {
            int u = Math.round(x), v = Math.round(y);
            if (i > 3 && apart(like[v * w + u], canvas[v * w + u]) < apart(like[v * w + u], c)) break;
            float gx = at(light, u + 1, v) - at(light, u - 1, v), gy = at(light, u, v + 1) - at(light, u, v - 1);
            // Nothing to follow in an even place: then a calm slanting stroke.
            float nx, ny, g = (float) Math.sqrt(gx * gx + gy * gy);
            if (g < 1.2f) { nx = dx == 0 && dy == 0 ? .86f : dx; ny = dx == 0 && dy == 0 ? -.5f : dy; } else { nx = -gy / g; ny = gx / g; }
            if (dx * nx + dy * ny < 0) { nx = -nx; ny = -ny; }
            if (dx != 0 || dy != 0) { nx = .6f * nx + .4f * dx; ny = .6f * ny + .4f * dy; }
            float l = (float) Math.sqrt(nx * nx + ny * ny);
            if (l < .01f) break;
            dx = nx / l; dy = ny / l;
            x += r * dx; y += r * dy;
            if (x < 0 || y < 0 || x > w - 1 || y > h - 1) break;
            p.add(x); p.add(y);
        }
        if (p.size() < 4) { p.add(Math.min(w - 1, x0 + r * .8f)); p.add(Math.max(0, y0 - r * .5f)); }
        float[] xy = new float[p.size()];
        for (int i = 0; i < xy.length; i++) xy[i] = p.get(i);
        // Paint is never mixed quite the same twice, and a little stronger than a photo.
        int j = depth < 2 ? 9 : 6, all = dice.nextInt(2 * j + 1) - j;
        float mid = grey(c);
        int[] k = {c >> 16 & 255, c >> 8 & 255, c & 255};
        for (int i = 0; i < 3; i++) k[i] = Math.max(0, Math.min(255, Math.round(mid + (k[i] - mid) * 1.18f) + all + dice.nextInt(7) - 3));
        return new Stroke(r * 2, 0xFF000000 | k[0] << 16 | k[1] << 8 | k[2], xy);
    }

    private float at(float[] g, int x, int y) { return g[Math.max(0, Math.min(h - 1, y)) * w + Math.max(0, Math.min(w - 1, x))]; }
    private static float grey(int c) { return .3f * (c >> 16 & 255) + .59f * (c >> 8 & 255) + .11f * (c & 255); }
    private static int apart(int a, int b) { int r = (a >> 16 & 255) - (b >> 16 & 255), g = (a >> 8 & 255) - (b >> 8 & 255), l = (a & 255) - (b & 255); return (int) Math.sqrt(r * r + g * g + l * l); }

    /** Keeps the inner picture up to date, so the next layer knows where it is still wrong. */
    private void mark(int[] canvas, Stroke s) {
        float r = s.width / 2, rr = r * r;
        for (int i = 0; i + 3 < s.xy.length; i += 2) {
            float ax = s.xy[i], ay = s.xy[i + 1], bx = s.xy[i + 2], by = s.xy[i + 3], vx = bx - ax, vy = by - ay, vv = Math.max(.001f, vx * vx + vy * vy);
            int x0 = (int) Math.max(0, Math.min(ax, bx) - r), x1 = (int) Math.min(w - 1, Math.max(ax, bx) + r), y0 = (int) Math.max(0, Math.min(ay, by) - r), y1 = (int) Math.min(h - 1, Math.max(ay, by) + r);
            for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) { float t = Math.max(0, Math.min(1, ((x - ax) * vx + (y - ay) * vy) / vv)), px = ax + t * vx - x, py = ay + t * vy - y; if (px * px + py * py <= rr) canvas[y * w + x] = s.color; }
        }
    }

    /** Three quick box blurs look like a soft lens. */
    private int[] blur(int[] in, int r) {
        int[] a = in.clone(), b = new int[in.length];
        for (int i = 0; i < 3; i++) { pass(a, b, w, h, 1, w, r); pass(b, a, h, w, w, 1, r); }
        return a;
    }
    private static void pass(int[] in, int[] out, int n, int lines, int next, int line, int r) {
        int k = 2 * r + 1;
        for (int l = 0; l < lines; l++) {
            int o = l * line, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) { int c = in[o + Math.max(0, Math.min(n - 1, i)) * next]; sr += c >> 16 & 255; sg += c >> 8 & 255; sb += c & 255; }
            for (int i = 0; i < n; i++) {
                out[o + i * next] = 0xFF000000 | sr / k << 16 | sg / k << 8 | sb / k;
                int add = in[o + Math.min(n - 1, i + r + 1) * next], sub = in[o + Math.max(0, i - r) * next];
                sr += (add >> 16 & 255) - (sub >> 16 & 255); sg += (add >> 8 & 255) - (sub >> 8 & 255); sb += (add & 255) - (sub & 255);
            }
        }
    }
}
