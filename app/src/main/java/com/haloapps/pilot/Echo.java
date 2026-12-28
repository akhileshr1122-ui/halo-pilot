package com.haloapps.pilot;

import java.util.Arrays;

/**
 * Takes the music that the phone plays out of what its microphone hears, as smart speakers do: it knows the song, learns how the
 * room and the loudspeaker change it, and subtracts that. What is left is the user. 16000 samples a second, no Android in here.
 * The learning follows the partitioned Kalman filter of Kuech, Mabande and Enzner, which does not lose its way while someone speaks.
 */
final class Echo {
    private static final int B = 256, N = 512, BINS = B + 1, PARTS = 12, HOLD = 1024, REACH = 8000, LOOK = 32768, AHEAD = 384;
    private final float[] refs = new float[1 << 17];
    /** How many samples of the song, and of the microphone, there have been. */
    private long refEnd, micEnd;
    private final float[] mics = new float[1 << 17];
    private static final int MASK = (1 << 17) - 1;
    /** The song is this many samples earlier in its stream than its sound is in the microphone's. */
    private int late = Integer.MIN_VALUE, candidate, votes;
    private long looked, lookedAt;
    private final float[][] xr = new float[PARTS][BINS], xi = new float[PARTS][BINS], wr = new float[PARTS][BINS], wi = new float[PARTS][BINS], p = new float[PARTS][BINS];
    private final float[] noise = new float[BINS], left = new float[BINS];
    private int head, turn;
    private final float[] re = new float[N], im = new float[N], tail = new float[B];
    private float before, after;
    private boolean helps;

    Echo() { forget(); }

    private void forget() {
        for (int i = 0; i < PARTS; i++) { Arrays.fill(wr[i], 0); Arrays.fill(wi[i], 0); Arrays.fill(p[i], 1f); Arrays.fill(xr[i], 0); Arrays.fill(xi[i], 0); }
        Arrays.fill(noise, 1e-3f); before = after = 0;
    }

    /** The next piece of the song. */
    synchronized void song(float[] x, int n) { for (int i = 0; i < n; i++) refs[(int) (refEnd++ & MASK)] = x[i]; }
    /** The song had a hole; what comes next does not follow on. */
    synchronized void hole(long n) { if (n <= 0) return; if (n > MASK) Arrays.fill(refs, 0); else for (long i = 0; i < n; i++) refs[(int) (refEnd + i & MASK)] = 0; refEnd += n; }

    /** How loud the song itself has been in the last half second, whatever the microphone hears of it. 0 when it cannot be seen. */
    synchronized float loudness() { if (refEnd < 8000) return 0; double s = 0; for (int i = 1; i <= 8000; i++) { float v = refs[(int) (refEnd - i & MASK)]; s += v * v; } return (float) Math.sqrt(s / 8000); }
    boolean knows() { return late != Integer.MIN_VALUE; }
    /** How much of the sound it takes away at the moment, in decibels. */
    float gain() { return after <= 0 ? 0 : (float) (10 * Math.log10((before + 1e-9) / (after + 1e-9))); }
    /** From the player to the microphone, in samples. */
    synchronized int delay() { return knows() ? (int) (late - (micEnd - refEnd)) : -1; }

    /** Takes 512 samples of the microphone and gives 512 back, 64 ms later. */
    synchronized float[] clean(float[] x) {
        for (float v : x) mics[(int) (micEnd++ & MASK)] = v;
        float[] out = new float[x.length];
        if (micEnd - looked >= LOOK / 4 && micEnd > LOOK / 2 && refEnd > LOOK / 2) { looked = micEnd; if (refEnd - lookedAt > LOOK / 8) look(); lookedAt = refEnd; }
        for (int o = 0; o + B <= x.length; o += B) block(out, o, micEnd - x.length - HOLD + o);
        return out;
    }

    private void block(float[] out, int o, long from) {
        // Not started yet.
        if (from < 0) return;
        float[] d = new float[B];
        for (int i = 0; i < B; i++) d[i] = mics[(int) (from + i & MASK)];
        long r = from - (knows() ? late : 0) + AHEAD;
        if (!knows() || r + B > refEnd || r - B < Math.max(0, refEnd - MASK)) { System.arraycopy(d, 0, out, o, B); return; }
        head = (head + PARTS - 1) % PARTS;
        float loud = 0;
        for (int i = 0; i < N; i++) { re[i] = refs[(int) (r - B + i & MASK)]; im[i] = 0; loud += re[i] * re[i]; }
        fft(re, im, false);
        System.arraycopy(re, 0, xr[head], 0, BINS); System.arraycopy(im, 0, xi[head], 0, BINS);
        // What the song should sound like here.
        float[] yr = new float[N], yi = new float[N];
        for (int q = 0; q < PARTS; q++) { float[] a = xr[(head + q) % PARTS], b = xi[(head + q) % PARTS], c = wr[q], e = wi[q]; for (int k = 0; k < BINS; k++) { yr[k] += a[k] * c[k] - b[k] * e[k]; yi[k] += a[k] * e[k] + b[k] * c[k]; } }
        mirror(yr, yi); fft(yr, yi, true);
        float[] er = new float[N], ei = new float[N];
        float was = 0, is = 0;
        for (int i = 0; i < B; i++) { float v = d[i] - yr[B + i]; er[B + i] = v; was += d[i] * d[i]; is += v * v; }
        before = .97f * before + .03f * was; after = .97f * after + .03f * is;
        // Only used while it really takes something away; else the plain sound is better.
        helps = helps ? before > after * 1.25f : before > after * 1.6f;
        // Worse than nothing for a while: start again.
        if (after > before * 1.8f && before > 1e-4f) { forget(); System.arraycopy(d, 0, out, o, B); return; }
        for (int i = 0; i < B; i++) out[o + i] = is > was * 1.2f || !helps ? d[i] : er[B + i];
        if (loud < 1e-4f) return;
        fft(er, ei, false);
        for (int k = 0; k < BINS; k++) left[k] = er[k] * er[k] + ei[k] * ei[k];
        final float a2 = .9992f * .9992f;
        for (int k = 0; k < BINS; k++) {
            noise[k] = .85f * noise[k] + .15f * left[k];
            float s = 0;
            for (int q = 0; q < PARTS; q++) { int h = (head + q) % PARTS; s += p[q][k] * (xr[h][k] * xr[h][k] + xi[h][k] * xi[h][k]); }
            s = s * .5f + noise[k] + 1e-6f;
            for (int q = 0; q < PARTS; q++) {
                int h = (head + q) % PARTS;
                float g = p[q][k] / s, x2 = xr[h][k] * xr[h][k] + xi[h][k] * xi[h][k];
                wr[q][k] += g * (xr[h][k] * er[k] + xi[h][k] * ei[k]);
                wi[q][k] += g * (xr[h][k] * ei[k] - xi[h][k] * er[k]);
                p[q][k] = a2 * Math.max(0, 1 - .5f * g * x2) * p[q][k] + (1 - a2) * (wr[q][k] * wr[q][k] + wi[q][k] * wi[q][k]) + 1e-9f;
            }
        }
        // Keeps each part of the learned room as short as it must be; one or two parts each time are enough.
        for (int j = 0; j < 3; j++) { tidy(turn); turn = (turn + 1) % PARTS; }
    }

    private void tidy(int q) {
        float[] a = new float[N], b = new float[N];
        System.arraycopy(wr[q], 0, a, 0, BINS); System.arraycopy(wi[q], 0, b, 0, BINS);
        mirror(a, b); fft(a, b, true);
        for (int i = 0; i < N; i++) { if (i >= B) a[i] = 0; b[i] = 0; }
        fft(a, b, false);
        System.arraycopy(a, 0, wr[q], 0, BINS); System.arraycopy(b, 0, wi[q], 0, BINS);
    }

    /** Finds how long the sound takes from the player through the air to the microphone. */
    private void look() {
        int n = LOOK * 2;
        float[] ar = new float[n], ai = new float[n], br = new float[n], bi = new float[n];
        long m = micEnd - LOOK / 2, r = refEnd - LOOK;
        if (m < 0) return;
        float la = 0, lb = 0;
        for (int i = 0; i < LOOK / 2; i++) { ar[i] = mics[(int) (m + i & MASK)]; la += ar[i] * ar[i]; }
        for (int i = 0; i < LOOK; i++) { if (r + i < 0) continue; br[i] = refs[(int) (r + i & MASK)]; lb += br[i] * br[i]; }
        if (la < .002f || lb < .05f) return;
        fft(ar, ai, false); fft(br, bi, false);
        for (int k = 0; k < n; k++) {
            int f = Math.min(k, n - k) * 16000 / n;
            float x = ar[k] * br[k] + ai[k] * bi[k], y = ai[k] * br[k] - ar[k] * bi[k], g = f < 250 || f > 6000 ? 0 : 1f / ((float) Math.sqrt(x * x + y * y) + 1e-9f);
            ar[k] = x * g; ai[k] = y * g;
        }
        fft(ar, ai, true);
        // m + i lies over r + j where the match is best: ar[l] stands for i - j = l.
        // A song repeats itself, so once the delay is known the place is looked for nearby first.
        float best = 0, near = 0; int at = 0, by = 0; double all = 0; int seen = 0;
        for (int l = -LOOK + 1; l < LOOK / 2; l++) {
            long shift = m + l - r;
            if (Math.abs(shift - (micEnd - refEnd)) > REACH) continue;
            float v = Math.abs(ar[l & n - 1]); all += v * v; seen++;
            if (v > best) { best = v; at = (int) shift; }
            if (knows() && Math.abs(shift - late) < 2400 && v > near) { near = v; by = (int) shift; }
        }
        double usual = Math.sqrt(all / Math.max(1, seen));
        boolean here = near / usual > 8;
        if (here) { best = near; at = by; }
        sharp = (float) (best / usual);
        if (sharp < 9) return;
        if (Math.abs(at - late) <= 4) { votes = 0; return; }
        if (knows()) {
            if (Math.abs(at - candidate) > 32) { candidate = at; votes = 0; }
            if (++votes < (here ? sharp > 15 ? 1 : 2 : 5)) return;
        }
        // The room is still the same after a hole in the song, only the counting was off.
        if (knows()) for (float[] q : p) for (int k = 0; k < BINS; k++) q[k] = Math.max(q[k], .02f); else forget();
        late = at; votes = 0;
    }
    /** How clearly the song was found in the microphone; under 9 it was not. */
    float sharp;

    private static void mirror(float[] r, float[] i) { for (int k = 1; k < B; k++) { r[N - k] = r[k]; i[N - k] = -i[k]; } }

    private static final java.util.Map<Integer, float[]> TURNS = new java.util.concurrent.ConcurrentHashMap<>();
    static void fft(float[] r, float[] i, boolean back) {
        int n = r.length;
        float[] t = TURNS.computeIfAbsent(n, m -> { float[] a = new float[m]; for (int k = 0; k < m / 2; k++) { a[2 * k] = (float) Math.cos(2 * Math.PI * k / m); a[2 * k + 1] = (float) -Math.sin(2 * Math.PI * k / m); } return a; });
        for (int a = 1, b = 0; a < n; a++) { int bit = n >> 1; for (; (b & bit) != 0; bit >>= 1) b ^= bit; b ^= bit; if (a < b) { float x = r[a]; r[a] = r[b]; r[b] = x; x = i[a]; i[a] = i[b]; i[b] = x; } }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len / 2, step = n / len;
            for (int a = 0; a < n; a += len) for (int k = 0; k < half; k++) {
                float c = t[2 * k * step], s = back ? -t[2 * k * step + 1] : t[2 * k * step + 1];
                int u = a + k, v = u + half;
                float x = r[v] * c - i[v] * s, y = r[v] * s + i[v] * c;
                r[v] = r[u] - x; i[v] = i[u] - y; r[u] += x; i[u] += y;
            }
        }
        if (back) for (int a = 0; a < n; a++) { r[a] /= n; i[a] /= n; }
    }
}
