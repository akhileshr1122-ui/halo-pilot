using System.Runtime.CompilerServices;
using M = System.Runtime.CompilerServices.MethodImplAttribute;

namespace HaloPilot;

/// <summary>Takes the sound that the computer plays out of what its microphone hears, as smart speakers do. The same as in the phone app; here the sound is known exactly.</summary>
public sealed class Echo {
    const int B = 256, N = 512, BINS = B + 1, PARTS = 12, HOLD = 1024, REACH = 8000, LOOK = 32768, AHEAD = 384;
    float[] refs = new float[1 << 17];
    /// <summary>How many samples of the song, and of the microphone, there have been.</summary>
    long refEnd, micEnd;
    float[] mics = new float[1 << 17];
    const int MASK = (1 << 17) - 1;
    /// <summary>The song is this many samples earlier in its stream than its sound is in the microphone's.</summary>
    int late = int.MinValue, candidate, votes;
    long looked, lookedAt;
    readonly float[][] xr = Grid(), xi = Grid(), wr = Grid(), wi = Grid(), p = Grid();
    static float[][] Grid() => Enumerable.Range(0, PARTS).Select(_ => new float[BINS]).ToArray();
    float[] noise = new float[BINS], left = new float[BINS];
    int head, turn;
    float[] re = new float[N], im = new float[N], tail = new float[B];
    float before, after;
    bool helps;

    public Echo() { forget(); }

    void forget() {
        for (int i = 0; i < PARTS; i++) { Array.Fill(wr[i], 0f); Array.Fill(wi[i], 0f); Array.Fill(p[i], 1f); Array.Fill(xr[i], 0f); Array.Fill(xi[i], 0f); }
        Array.Fill(noise, 1e-3f); before = after = 0;
    }

    /// <summary>The next piece of the song.</summary>
    [M(MethodImplOptions.Synchronized)] public void song(float[] x, int n) { for (int i = 0; i < n; i++) refs[(int) (refEnd++ & MASK)] = x[i]; }
    /// <summary>The song had a hole; what comes next does not follow on.</summary>
    [M(MethodImplOptions.Synchronized)] public void hole(long n) { if (n <= 0) return; if (n > MASK) Array.Fill(refs, 0f); else for (long i = 0; i < n; i++) refs[(int) (refEnd + i & MASK)] = 0; refEnd += n; }

    public bool knows() { return late != int.MinValue; }
    /// <summary>How much of the sound it takes away at the moment, in decibels.</summary>
    public float gain() { return after <= 0 ? 0 : (float) (10 * Math.Log10((before + 1e-9) / (after + 1e-9))); }
    /// <summary>From the player to the microphone, in samples.</summary>
    [M(MethodImplOptions.Synchronized)] public int delay() { return knows() ? (int) (late - (micEnd - refEnd)) : -1; }

    /// <summary>Takes 512 samples of the microphone and gives 512 back, 64 ms later.</summary>
    [M(MethodImplOptions.Synchronized)] public float[] clean(float[] x) {
        foreach (var v in x) mics[(int) (micEnd++ & MASK)] = v;
        float[] @out = new float[x.Length];
        if (micEnd - looked >= LOOK / 4 && micEnd > LOOK / 2 && refEnd > LOOK / 2) { looked = micEnd; if (refEnd - lookedAt > LOOK / 8) look(); lookedAt = refEnd; }
        for (int o = 0; o + B <= x.Length; o += B) block(@out, o, micEnd - x.Length - HOLD + o);
        return @out;
    }

    void block(float[] @out, int o, long from) {
        // Not started yet.
        if (from < 0) return;
        float[] d = new float[B];
        for (int i = 0; i < B; i++) d[i] = mics[(int) (from + i & MASK)];
        long r = from - (knows() ? late : 0) + AHEAD;
        if (!knows() || r + B > refEnd || r - B < Math.Max(0, refEnd - MASK)) { Array.Copy(d, 0, @out, o, B); return; }
        head = (head + PARTS - 1) % PARTS;
        float loud = 0;
        for (int i = 0; i < N; i++) { re[i] = refs[(int) (r - B + i & MASK)]; im[i] = 0; loud += re[i] * re[i]; }
        fft(re, im, false);
        Array.Copy(re, 0, xr[head], 0, BINS); Array.Copy(im, 0, xi[head], 0, BINS);
        // What the song should sound like here.
        float[] yr = new float[N], yi = new float[N];
        for (int q = 0; q < PARTS; q++) { float[] a = xr[(head + q) % PARTS], b = xi[(head + q) % PARTS], c = wr[q], e = wi[q]; for (int k = 0; k < BINS; k++) { yr[k] += a[k] * c[k] - b[k] * e[k]; yi[k] += a[k] * e[k] + b[k] * c[k]; } }
        mirror(yr, yi); fft(yr, yi, true);
        float[] er = new float[N], ei = new float[N];
        float was = 0, @is = 0;
        for (int i = 0; i < B; i++) { float v = d[i] - yr[B + i]; er[B + i] = v; was += d[i] * d[i]; @is += v * v; }
        before = .97f * before + .03f * was; after = .97f * after + .03f * @is;
        // Only used while it really takes something away; else the plain sound is better.
        helps = helps ? before > after * 1.25f : before > after * 1.6f;
        // Worse than nothing for a while: start again.
        if (after > before * 1.8f && before > 1e-4f) { forget(); Array.Copy(d, 0, @out, o, B); return; }
        for (int i = 0; i < B; i++) @out[o + i] = @is > was * 1.2f || !helps ? d[i] : er[B + i];
        if (loud < 1e-4f) return;
        fft(er, ei, false);
        for (int k = 0; k < BINS; k++) left[k] = er[k] * er[k] + ei[k] * ei[k];
        float a2 = .9992f * .9992f;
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
                p[q][k] = a2 * Math.Max(0, 1 - .5f * g * x2) * p[q][k] + (1 - a2) * (wr[q][k] * wr[q][k] + wi[q][k] * wi[q][k]) + 1e-9f;
            }
        }
        // Keeps each part of the learned room as short as it must be; one or two parts each time are enough.
        for (int j = 0; j < 3; j++) { tidy(turn); turn = (turn + 1) % PARTS; }
    }

    void tidy(int q) {
        float[] a = new float[N], b = new float[N];
        Array.Copy(wr[q], 0, a, 0, BINS); Array.Copy(wi[q], 0, b, 0, BINS);
        mirror(a, b); fft(a, b, true);
        for (int i = 0; i < N; i++) { if (i >= B) a[i] = 0; b[i] = 0; }
        fft(a, b, false);
        Array.Copy(a, 0, wr[q], 0, BINS); Array.Copy(b, 0, wi[q], 0, BINS);
    }

    /// <summary>Finds how long the sound takes from the player through the air to the microphone.</summary>
    void look() {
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
            int f = Math.Min(k, n - k) * 16000 / n;
            float x = ar[k] * br[k] + ai[k] * bi[k], y = ai[k] * br[k] - ar[k] * bi[k], g = f < 250 || f > 6000 ? 0 : 1f / ((float) Math.Sqrt(x * x + y * y) + 1e-9f);
            ar[k] = x * g; ai[k] = y * g;
        }
        fft(ar, ai, true);
        // m + i lies over r + j where the match is best: ar[l] stands for i - j = l.
        // A song repeats itself, so once the delay is known the place is looked for nearby first.
        float best = 0, near = 0; int at = 0, by = 0; double all = 0; int seen = 0;
        for (int l = -LOOK + 1; l < LOOK / 2; l++) {
            long shift = m + l - r;
            if (Math.Abs(shift - (micEnd - refEnd)) > REACH) continue;
            float v = Math.Abs(ar[l & n - 1]); all += v * v; seen++;
            if (v > best) { best = v; at = (int) shift; }
            if (knows() && Math.Abs(shift - late) < 2400 && v > near) { near = v; by = (int) shift; }
        }
        double usual = Math.Sqrt(all / Math.Max(1, seen));
        bool here = near / usual > 8;
        if (here) { best = near; at = by; }
        sharp = (float) (best / usual);
        if (sharp < 9) return;
        if (Math.Abs(at - late) <= 4) { votes = 0; return; }
        if (knows()) {
            if (Math.Abs(at - candidate) > 32) { candidate = at; votes = 0; }
            if (++votes < (here ? sharp > 15 ? 1 : 2 : 5)) return;
        }
        // The room is still the same after a hole in the song, only the counting was off.
        if (knows()) foreach (var q in p) for (int k = 0; k < BINS; k++) q[k] = Math.Max(q[k], .02f); else forget();
        late = at; votes = 0;
    }
    /// <summary>How clearly the song was found in the microphone; under 9 it was not.</summary>
    float sharp;

    static void mirror(float[] r, float[] i) { for (int k = 1; k < B; k++) { r[N - k] = r[k]; i[N - k] = -i[k]; } }

    static readonly System.Collections.Concurrent.ConcurrentDictionary<int, float[]> TURNS = new();
    static void fft(float[] r, float[] i, bool back) {
        int n = r.Length;
        float[] t = TURNS.GetOrAdd(n, m => { float[] a = new float[m]; for (int k = 0; k < m / 2; k++) { a[2 * k] = (float) Math.Cos(2 * Math.PI * k / m); a[2 * k + 1] = (float) -Math.Sin(2 * Math.PI * k / m); } return a; });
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
