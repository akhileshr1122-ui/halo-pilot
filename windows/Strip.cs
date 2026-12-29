namespace HaloPilot;

/// <summary>Tells what moved on the screen, and which moments are worth keeping. The same rules as in the phone app.</summary>
public static class Strip
{
    public const int W = 96, H = 60;
    /// <summary>The picture (4 bytes a pixel, blue first) as W by H grey spots.</summary>
    public static byte[] Print(byte[] px, int w, int h, int stride)
    {
        var o = new byte[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++)
        {
            long sum = 0; int n = 0;
            for (int j = y * h / H; j < Math.Max(y * h / H + 1, (y + 1) * h / H); j++) for (int i = x * w / W; i < Math.Max(x * w / W + 1, (x + 1) * w / W); i++) { int c = j * stride + i * 4; sum += px[c + 2] * 3 + px[c + 1] * 6 + px[c]; n++; }
            o[y * W + x] = (byte)(sum / 10 / n);
        }
        return o;
    }
    /// <summary>How much of the picture is different, 0 to 1.</summary>
    public static float Apart(byte[]? a, byte[]? b, int by = 7)
    {
        if (a == null || b == null || a.Length != b.Length) return 1;
        int n = 0; for (int i = 0; i < a.Length; i++) if (Math.Abs(a[i] - b[i]) > by) n++;
        return n / (float)a.Length;
    }
    /// <summary>Up to `most` moments between these times, spread out, from each stretch the one with the most change.</summary>
    public static List<int> Pick(long[] at, float[] moved, long from, long to, int most)
    {
        var all = Enumerable.Range(0, at.Length).Where(i => at[i] >= from && at[i] <= to).ToList();
        if (all.Count <= most) return all;
        long first = at[all[0]], span = Math.Max(1, at[all[^1]] - first + 1); var best = new int?[most];
        foreach (var i in all) { int k = (int)((at[i] - first) * most / span); if (best[k] is not { } b || moved[i] > moved[b]) best[k] = i; }
        var o = best.Where(i => i != null).Select(i => i!.Value).ToList();
        foreach (var i in all.Where(i => !o.Contains(i)).OrderByDescending(i => moved[i]).Take(most - o.Count).ToList()) o.Add(i);
        o.Sort(); return o;
    }
    /// <summary>"12 s, 5.0 s and 1.0 s ago"</summary>
    public static string Ago(long[] at, List<int> which, long now)
    {
        var l = which.Select(i => ((now - at[i]) / 1000.0).ToString(now - at[i] < 9500 ? "0.0" : "0", System.Globalization.CultureInfo.InvariantCulture) + " s").ToList();
        return (l.Count > 1 ? string.Join(", ", l.Take(l.Count - 1)) + " and " + l[^1] : l[0]) + " ago";
    }
}
