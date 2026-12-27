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

    /**
     * How to see the picture, instead of copying it. Claude makes one after looking at the photo; all measures are parts of the picture, 0 to 1.
     * `focus`: boxes (x, y, wide, high) that matter and get fine strokes. `palette` with `pull`: the colours of this painting and how strongly they rule.
     * `brush`: short, long, dots, swirl or flat. `detail`: how much of the rest is worked out. `light` and `warm`: -1 to 1. `extra`: strokes of its own, painted last.
     */
    record Plan(float[][] focus, int[] palette, float pull, String brush, float detail, float contrast, float light, float warm, int cloth, List<Stroke> extra) {
        static final Plan COPY = new Plan(new float[0][], new int[0], 0, "", 1, 1.18f, 0, 0, CLOTH, List.of());
    }
    private final Plan plan;
    /** Where the picture matters, 0 to 1 for each point. */
    private final float[] matters;
    private final int w, h;
    private final int[] photo;
    private final Random dice = new Random(7);

    Painter(int[] photo, int w, int h) { this(photo, w, h, Plan.COPY); }
    /** `more`: how much each point matters at least, such as the person in it, or null. */
    Painter(int[] photo, int w, int h, Plan plan, float[] more) {
        this(photo, w, h, plan, more, true);
    }
    private Painter(int[] photo, int w, int h, Plan plan, float[] more, boolean x) { this.w = w; this.h = h; this.plan = plan; matters = matters(); if (more != null) for (int i = 0; i < matters.length; i++) matters[i] = Math.max(plan.focus.length == 0 ? 0 : matters[i], more[i]); this.photo = see(photo); }
    Painter(int[] photo, int w, int h, Plan plan) { this.w = w; this.h = h; this.plan = plan; matters = matters(); this.photo = plan == Plan.COPY ? photo : see(photo); }

    private float[] matters() {
        float[] m = new float[w * h];
        if (plan.focus.length == 0) { java.util.Arrays.fill(m, plan == Plan.COPY ? 1 : .55f); return m; }
        for (float[] f : plan.focus) {
            float cx = (f[0] + f[2] / 2) * w, cy = (f[1] + f[3] / 2) * h, rx = Math.max(8, f[2] * w / 2), ry = Math.max(8, f[3] * h / 2);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                float a = Math.abs(x - cx) / rx, b = Math.abs(y - cy) / ry, d = (float) Math.pow(a * a * a * a + b * b * b * b, .25), v = d < 1 ? 1 : Math.max(0, 1 - (d - 1) * 2.2f);
                if (v > m[y * w + x]) m[y * w + x] = v;
            }
        }
        return m;
    }

    /** The photo as this painting sees it: its light, its colours, and only what matters sharp. */
    private int[] see(int[] in) {
        int[] soft = blur(in, Math.max(1, Math.round(Math.max(w, h) / 900f * (1 + 7 * (1 - plan.detail))))), out = new int[in.length];
        int n = plan.palette.length;
        float[] pg = new float[n];
        for (int j = 0; j < n; j++) pg[j] = grey(plan.palette[j]);
        for (int i = 0; i < in.length; i++) {
            float m = matters[i], r = mix(soft[i] >> 16 & 255, in[i] >> 16 & 255, m), g = mix(soft[i] >> 8 & 255, in[i] >> 8 & 255, m), b = mix(soft[i] & 255, in[i] & 255, m);
            float l = .3f * r + .59f * g + .11f * b, dark = 1 - l / 255;
            // Light and contrast, without burning out what is bright already.
            float to = 128 + (l - 128) * (.6f + .4f * plan.contrast) + plan.light * 90 * (l / 255) * (1.4f - l / 255);
            float k = (Math.max(2, to) + 4) / (l + 4);
            r = r * k + plan.warm * 26 * (1 - dark * .5f); g = g * k + plan.warm * 5; b = b * k - plan.warm * 26 * (1 - dark * .5f);
            if (n > 0 && plan.pull > 0) {
                float sum = 0, pr = 0, pq = 0, pb = 0;
                for (int j = 0; j < n; j++) {
                    int c = plan.palette[j];
                    float dr = r - (c >> 16 & 255), dg = g - (c >> 8 & 255), db = b - (c & 255), d = dr * dr * .3f + dg * dg * .5f + db * db * .2f + 60, u = 1 / (d * d);
                    // Its colour, but at the brightness that this place needs.
                    float s = (l * k + 12) / (pg[j] + 12); s = 1 + (Math.max(.35f, Math.min(2.4f, s)) - 1) * .75f;
                    sum += u; pr += u * (c >> 16 & 255) * s; pq += u * (c >> 8 & 255) * s; pb += u * (c & 255) * s;
                }
                float p = plan.pull * (1 - .55f * m);
                r = mix(r, pr / sum, p); g = mix(g, pq / sum, p); b = mix(b, pb / sum, p);
            }
            out[i] = 0xFF000000 | side(r) << 16 | side(g) << 8 | side(b);
        }
        return out;
    }
    private static float mix(float a, float b, float t) { return a + (b - a) * t; }
    private static int side(float v) { return Math.max(0, Math.min(255, Math.round(v))); }

    /** Where the air moves in a swirling picture: around what matters, and in slow waves everywhere else. */
    private float[] wind(float x, float y) {
        float u = 0, v = 0;
        for (float[] f : plan.focus) { float cx = (f[0] + f[2] / 2) * w, cy = (f[1] + f[3] / 2) * h, dx = x - cx, dy = y - cy, d = dx * dx + dy * dy + 1, s = (float) Math.exp(-d / (.12f * w * h)); u += -dy / (float) Math.sqrt(d) * s * 1.5f; v += dx / (float) Math.sqrt(d) * s * 1.5f; }
        float q = (float) (2 * Math.PI / Math.max(w, h));
        double a = Math.sin(x * q * 1.7 + 1) + Math.cos(y * q * 2.3) + .7 * Math.sin((x + y) * q * 3.1);
        u += (float) Math.cos(a); v += (float) Math.sin(a) * .8f;
        float l = (float) Math.sqrt(u * u + v * v) + .001f;
        return new float[] {u / l, v / l};
    }

    /** All strokes, in the order to paint them. */
    List<Stroke> paint() {
        List<Stroke> all = new ArrayList<>();
        int[] canvas = new int[w * h];
        java.util.Arrays.fill(canvas, plan.cloth);
        float unit = Math.max(w, h) / 900f;
        int[] brushes = {44, 22, 11, 5, 3};
        int[] picky = {0, 34, 38, 40, 48};
        for (int b = 0; b < brushes.length; b++) {
            int r = Math.max(2, Math.round(brushes[b] * unit / 2));
            int[] like = blur(photo, Math.max(1, Math.round(r * .55f)));
            layer(all, canvas, like, r, picky[b], b);
        }
        // Once more over what matters, as fine as a small brush can: eyes, hands, letters.
        if (plan.focus.length > 0) layer(all, canvas, photo, Math.max(1, Math.round(1.3f * unit)), 34, 5);
        for (Stroke s : plan.extra) { float[] a = s.xy.clone(); for (int i = 0; i < a.length; i += 2) { a[i] *= w; a[i + 1] *= h; } all.add(new Stroke(Math.max(1.5f, s.width * Math.max(w, h)), s.color, a)); }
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
            float m = matters[Math.min(h - 1, y) * w + Math.min(w - 1, x)];
            // What does not matter is left broad, the more so the finer the brush gets.
            if (depth == 5 && m < .95f || depth > 2 && m < .2f && plan.detail < .5f) continue;
            float strict = plan == Plan.COPY ? picky : picky * (.55f + .45f * Math.min(1, light[wy * w + wx] / 110)) * (m > .9f ? .75f : 1 + (1 - m) * (1 - plan.detail) * (.4f + depth * .5f));
            if (depth == 0 || sum / Math.max(1, n) > strict) now.add(stroke(canvas, like, light, wx, wy, r, depth));
        }
        java.util.Collections.shuffle(now, dice);
        for (Stroke s : now) { all.add(s); mark(canvas, s); }
    }

    private Stroke stroke(int[] canvas, int[] like, float[] light, int x0, int y0, int r, int depth) {
        int c = like[y0 * w + x0];
        List<Float> p = new ArrayList<>();
        float x = x0, y = y0, dx = 0, dy = 0;
        p.add(x); p.add(y);
        float m = matters[y0 * w + x0];
        boolean swirl = plan.brush.equals("swirl"), dots = plan.brush.equals("dots") && m < .9f;
        int most = dots ? 1 : depth == 0 ? 7 : depth < 3 ? 10 : 8;
        if (m < .9f) { if (swirl || plan.brush.equals("long")) most *= 2; else if (plan.brush.equals("short")) most = Math.max(3, most / 2); }
        for (int i = 1; i < most; i++) {
            int u = Math.round(x), v = Math.round(y);
            if (i > 3 && apart(like[v * w + u], canvas[v * w + u]) < apart(like[v * w + u], c)) break;
            float gx = at(light, u + 1, v) - at(light, u - 1, v), gy = at(light, u, v + 1) - at(light, u, v - 1);
            // Nothing to follow in an even place: then a calm slanting stroke.
            float nx, ny, g = (float) Math.sqrt(gx * gx + gy * gy);
            if (g < 1.2f) { nx = dx == 0 && dy == 0 ? .86f : dx; ny = dx == 0 && dy == 0 ? -.5f : dy; } else { nx = -gy / g; ny = gx / g; }
            if (swirl && m < .85f) { float[] air = wind(x, y); float hold = Math.min(.75f, g / 60) * (.3f + m); if (nx * air[0] + ny * air[1] < 0) { nx = -nx; ny = -ny; } nx = nx * hold + air[0] * (1 - hold); ny = ny * hold + air[1] * (1 - hold); }
            if (plan.brush.equals("flat") && m < .85f) { nx = 1; ny = .06f; }
            if (dx * nx + dy * ny < 0) { nx = -nx; ny = -ny; }
            if (dx != 0 || dy != 0) { nx = .6f * nx + .4f * dx; ny = .6f * ny + .4f * dy; }
            float l = (float) Math.sqrt(nx * nx + ny * ny);
            if (l < .01f) break;
            dx = nx / l; dy = ny / l;
            x += r * dx; y += r * dy;
            if (x < 0 || y < 0 || x > w - 1 || y > h - 1) break;
            p.add(x); p.add(y);
        }
        if (p.size() < 4) { p.add(Math.min(w - 1, x0 + r * (dots ? .15f : .8f))); p.add(Math.max(0, y0 - r * (dots ? .1f : .5f))); }
        float[] xy = new float[p.size()];
        for (int i = 0; i < xy.length; i++) xy[i] = p.get(i);
        // Paint is never mixed quite the same twice, and a little stronger than a photo.
        int j = depth > 4 ? 2 : m > .9f && plan != Plan.COPY ? 5 : depth < 2 ? 9 : 6, all = dice.nextInt(2 * j + 1) - j;
        float mid = grey(c);
        int[] k = {c >> 16 & 255, c >> 8 & 255, c & 255};
        for (int i = 0; i < 3; i++) k[i] = Math.max(0, Math.min(255, Math.round(mid + (k[i] - mid) * plan.contrast) + all + dice.nextInt(7) - 3));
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
