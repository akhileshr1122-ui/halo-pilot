package com.haloapps.pilot;

/** What is done to the picture before it is painted: another colour for a piece of clothing, and planes of paint in place of a photo. No Android in here. */
final class Look {
    private Look() { }

    private static float grey(int c) { return .3f * (c >> 16 & 255) + .59f * (c >> 8 & 255) + .11f * (c & 255); }
    private static int side(float v) { return Math.max(0, Math.min(255, Math.round(v))); }
    private static float far(int c, float[] k) { float r = (c >> 16 & 255) - k[0], g = (c >> 8 & 255) - k[1], b = (c & 255) - k[2]; return r * r + g * g + b * b; }

    /** Which points lie in the shape. `xy`: its corners, two numbers each, in points. */
    static boolean[] inside(float[] xy, int w, int h) {
        boolean[] in = new boolean[w * h];
        int n = xy.length / 2;
        float[] cut = new float[n];
        for (int y = 0; y < h; y++) {
            int k = 0;
            float v = y + .5f;
            for (int i = 0, j = n - 1; i < n; j = i++) { float a = xy[2 * i + 1], b = xy[2 * j + 1]; if (a > v != b > v) cut[k++] = xy[2 * i] + (v - a) / (b - a) * (xy[2 * j] - xy[2 * i]); }
            java.util.Arrays.sort(cut, 0, k);
            for (int i = 0; i + 1 < k; i += 2) for (int x = Math.max(0, Math.round(cut[i])); x < Math.min(w, Math.round(cut[i + 1])); x++) in[y * w + x] = true;
        }
        return in;
    }

    /** How far each point is from the edge of the shape, up to `most`: inside positive, outside negative. */
    private static int[] edge(boolean[] in, int w, int h, int most) {
        int[] d = new int[in.length], line = new int[in.length];
        int head = 0, tail = 0;
        for (int i = 0; i < in.length; i++) {
            int x = i % w, y = i / w;
            if (x > 0 && in[i - 1] != in[i] || x < w - 1 && in[i + 1] != in[i] || y > 0 && in[i - w] != in[i] || y < h - 1 && in[i + w] != in[i]) { d[i] = 1; line[tail++] = i; }
        }
        while (head < tail) {
            int i = line[head++], x = i % w, v = d[i] + 1;
            if (v > most) continue;
            for (int k = 0; k < 4; k++) {
                int j = k == 0 ? x > 0 ? i - 1 : -1 : k == 1 ? x < w - 1 ? i + 1 : -1 : k == 2 ? i - w : i + w;
                if (j >= 0 && j < d.length && d[j] == 0 && in[j] == in[i]) { d[j] = v; line[tail++] = j; }
            }
        }
        for (int i = 0; i < d.length; i++) { if (d[i] == 0) d[i] = most + 1; if (!in[i]) d[i] = -d[i]; }
        return d;
    }

    /** The six colours that stand best for the points where `d` is between the two. */
    private static float[][] colours(int[] px, int[] d, int from, int to) {
        int n = 0;
        for (int v : d) if (v >= from && v <= to) n++;
        if (n == 0) return new float[0][];
        int[] some = new int[Math.min(n, 4000)];
        int k = 0, seen = 0, every = Math.max(1, n / some.length);
        for (int i = 0; i < d.length && k < some.length; i++) if (d[i] >= from && d[i] <= to && seen++ % every == 0) some[k++] = px[i];
        float[][] c = new float[Math.min(6, k)][];
        for (int j = 0; j < c.length; j++) { int p = some[(int) ((j + .5f) * k / c.length)]; c[j] = new float[] {p >> 16 & 255, p >> 8 & 255, p & 255}; }
        for (int round = 0; round < 8; round++) {
            float[][] sum = new float[c.length][4];
            for (int i = 0; i < k; i++) { int best = 0; for (int j = 1; j < c.length; j++) if (far(some[i], c[j]) < far(some[i], c[best])) best = j; sum[best][0] += some[i] >> 16 & 255; sum[best][1] += some[i] >> 8 & 255; sum[best][2] += some[i] & 255; sum[best][3]++; }
            for (int j = 0; j < c.length; j++) if (sum[j][3] > 0) for (int q = 0; q < 3; q++) c[j][q] = sum[j][q] / sum[j][3];
        }
        return c;
    }
    private static float nearest(int p, float[][] c) { float b = Float.MAX_VALUE; for (float[] k : c) b = Math.min(b, far(p, k)); return b; }

    /**
     * Gives what lies in the shape another colour and keeps its folds, light and shadow. The shape may be a little off:
     * near its edge, a point belongs to it when its colour is more like the inside than like the outside.
     */
    static void dye(int[] px, int w, int h, float[] xy, int color) {
        int band = Math.max(4, Math.round(Math.max(w, h) / 65f));
        boolean[] in = inside(xy, w, h);
        int[] d = edge(in, w, h, band * 3);
        float[][] own = colours(px, d, band + 1, Integer.MAX_VALUE), other = colours(px, d, -band * 3, -band - 1);
        if (own.length == 0) own = colours(px, d, 1, Integer.MAX_VALUE);
        if (own.length == 0) return;
        float[] m = new float[px.length];
        double sum = 0; long n = 0;
        for (int i = 0; i < m.length; i++) {
            m[i] = d[i] > band ? 1 : d[i] < -band ? 0 : other.length == 0 ? d[i] > 0 ? 1 : 0 : nearest(px[i], own) * (d[i] > 0 ? .3f + .5f * (1 - (float) d[i] / band) : 1.8f - .8f * d[i] / band) < nearest(px[i], other) ? 1 : 0;
        }
        // Single points and small islands follow what is around them.
        soften(m, w, h, Math.max(2, Math.max(w, h) / 300));
        for (int i = 0; i < m.length; i++) {
            m[i] = Math.max(0, Math.min(1, (m[i] - .5f) * 4 + .5f));
            if (m[i] > 0) { sum += grey(px[i]); n++; }
        }
        if (n == 0) return;
        float mean = (float) (sum / n), to = grey(color);
        int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
        for (int i = 0; i < m.length; i++) {
            if (m[i] <= 0) continue;
            float l = grey(px[i]), k = (l + 6) / (mean + 6);
            // Folds: darker than the middle by its share; lighter with a soft shine, so that black cloth keeps its shape.
            float s = k < 1 ? .18f + .82f * k * k : 1 + (k - 1) * .75f, shine = Math.max(0, l - mean) * (to < 90 ? .42f : .12f);
            int p = px[i];
            px[i] = 0xFF000000 | side((p >> 16 & 255) * (1 - m[i]) + m[i] * (r * s + shine)) << 16 | side((p >> 8 & 255) * (1 - m[i]) + m[i] * (g * s + shine)) << 8 | side((p & 255) * (1 - m[i]) + m[i] * (b * s + shine * 1.06f));
        }
    }

    static void soften(float[] m, int w, int h, int r) {
        float[] t = new float[m.length];
        for (int round = 0; round < 2; round++) {
            for (int y = 0; y < h; y++) { float s = 0; for (int x = -r; x < w; x++) { if (x + r < w) s += m[y * w + x + r]; if (x - r - 1 >= 0) s -= m[y * w + x - r - 1]; if (x >= 0) t[y * w + x] = s / (Math.min(w - 1, x + r) - Math.max(0, x - r) + 1); } }
            for (int x = 0; x < w; x++) { float s = 0; for (int y = -r; y < h; y++) { if (y + r < h) s += t[(y + r) * w + x]; if (y - r - 1 >= 0) s -= t[(y - r - 1) * w + x]; if (y >= 0) m[y * w + x] = Math.max(0, Math.min(1, s / (Math.min(h - 1, y + r) - Math.max(0, y - r) + 1))); } }
        }
    }

    /**
     * Turns a photo into flat planes with clear edges, as with a loaded brush: skin loses its pores, cloth its weave.
     * Each point takes the mean of the calmest of the four squares around it (Kuwahara). Where `keep` is 1 it is left finer.
     */
    static int[] planes(int[] px, int w, int h, int r, float[] keep) {
        int[] out = one(px, w, h, r);
        if (keep == null) return out;
        int[] fine = one(px, w, h, Math.max(1, r / 2));
        for (int i = 0; i < out.length; i++) { float k = keep[i]; if (k <= 0) continue; int a = out[i], b = fine[i]; out[i] = 0xFF000000 | side((a >> 16 & 255) * (1 - k) + (b >> 16 & 255) * k) << 16 | side((a >> 8 & 255) * (1 - k) + (b >> 8 & 255) * k) << 8 | side((a & 255) * (1 - k) + (b & 255) * k); }
        return out;
    }
    private static int[] one(int[] px, int w, int h, int r) {
        int W = w + 1;
        // Row by row, only the rows that are needed: a whole table would take a lot of memory.
        int rows = 2 * r + 2;
        long[][] sr = new long[rows][W], sg = new long[rows][W], sb = new long[rows][W], ll = new long[rows][W], sl = new long[rows][W];
        int[] out = new int[px.length];
        int made = 0; // table rows made so far; row k holds the sums above line k
        for (int y = 0; y < h; y++) {
            int need = Math.min(h, y + r + 1);
            while (made < need) {
                made++;
                long[] r0 = sr[(made - 1) % rows], g0 = sg[(made - 1) % rows], b0 = sb[(made - 1) % rows], q0 = ll[(made - 1) % rows], l0 = sl[(made - 1) % rows], r1 = sr[made % rows], g1 = sg[made % rows], b1 = sb[made % rows], q1 = ll[made % rows], l1 = sl[made % rows];
                long a = 0, b = 0, c = 0, q = 0, l = 0;
                for (int x = 0; x < w; x++) { int p = px[(made - 1) * w + x], v = (int) (grey(p) + .5f); a += p >> 16 & 255; b += p >> 8 & 255; c += p & 255; q += v * v; l += v; r1[x + 1] = r0[x + 1] + a; g1[x + 1] = g0[x + 1] + b; b1[x + 1] = b0[x + 1] + c; q1[x + 1] = q0[x + 1] + q; l1[x + 1] = l0[x + 1] + l; }
            }
            for (int x = 0; x < w; x++) {
                double best = Double.MAX_VALUE;
                int c = px[y * w + x];
                for (int k = 0; k < 4; k++) {
                    int x0 = k % 2 == 0 ? Math.max(0, x - r) : x, x1 = k % 2 == 0 ? x + 1 : Math.min(w, x + r + 1), y0 = k < 2 ? Math.max(0, y - r) : y, y1 = k < 2 ? y + 1 : Math.min(h, y + r + 1);
                    int u = y0 % rows, d = y1 % rows, n = (x1 - x0) * (y1 - y0);
                    double l = sl[d][x1] - sl[u][x1] - sl[d][x0] + sl[u][x0], q = ll[d][x1] - ll[u][x1] - ll[d][x0] + ll[u][x0], var = q / n - l / n * (l / n);
                    if (var < best) { best = var; c = 0xFF000000 | (int) ((sr[d][x1] - sr[u][x1] - sr[d][x0] + sr[u][x0]) / n) << 16 | (int) ((sg[d][x1] - sg[u][x1] - sg[d][x0] + sg[u][x0]) / n) << 8 | (int) ((sb[d][x1] - sb[u][x1] - sb[d][x0] + sb[u][x0]) / n); }
                }
                out[y * w + x] = c;
            }
        }
        return out;
    }

    /** The biggest part of a screen that is a photo and not a plain surface: left, top, right, bottom. Null when there is none. */
    static int[] busy(int[] px, int w, int h) {
        int[] y = run(px, w, h, 0, w, true);
        if (y == null || y[1] - y[0] < h / 6) return null;
        int[] x = run(px, w, h, y[0], y[1], false);
        if (x == null || x[1] - x[0] < w / 3) return null;
        return new int[] {x[0], y[0], x[1], y[1]};
    }
    /** The longest stretch of lines that are not of one colour. A few plain ones in between do not end it. */
    private static int[] run(int[] px, int w, int h, int a, int b, boolean rows) {
        int n = rows ? h : w, best = 0, from = -1, last = -1, bf = 0, bl = 0;
        for (int i = 0; i <= n; i++) {
            boolean busy = false;
            if (i < n) {
                // How many neighbours differ, and in how many parts of the line: words are only in some, a photo is everywhere.
                int parts = 0, count = rows ? w : b - a;
                for (int k = 0; k < 12; k++) {
                    int lo = 255, hi = 0;
                    for (int j = count * k / 12; j < count * (k + 1) / 12; j += 2) { int g = (int) grey(rows ? px[i * w + j] : px[(a + j) * w + i]); lo = Math.min(lo, g); hi = Math.max(hi, g); }
                    if (hi - lo > 5) parts++;
                }
                busy = parts >= 7;
            }
            if (busy) { if (from < 0) from = i; last = i; }
            else if (from >= 0 && (i == n || i - last > n / 40)) { if (last - from > best) { best = last - from; bf = from; bl = last + 1; } from = -1; }
        }
        return best == 0 ? null : new int[] {bf, bl};
    }
}
