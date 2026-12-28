package com.haloapps.pilot;

import java.util.ArrayList;
import java.util.List;

/** Tells what moved on the screen, and which moments are worth keeping. No Android in here. */
final class Strip {
    static final int W = 24, H = 48;

    /** The picture as W by H grey spots. */
    static byte[] print(int[] px, int w, int h) {
        byte[] out = new byte[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            long sum = 0; int n = 0;
            for (int j = y * h / H; j < Math.max(y * h / H + 1, (y + 1) * h / H); j++) for (int i = x * w / W; i < Math.max(x * w / W + 1, (x + 1) * w / W); i++) { int c = px[j * w + i]; sum += (c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255); n++; }
            out[y * W + x] = (byte) (sum / 10 / n);
        }
        return out;
    }

    /** How much of the picture is different, 0 to 1. */
    static float apart(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != b.length) return 1;
        int n = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs((a[i] & 255) - (b[i] & 255)) > 7) n++;
        return n / (float) a.length;
    }

    /** Up to `most` of these moments, spread over the time, from each stretch the one with the most change. */
    static List<Integer> pick(long[] at, float[] moved, long from, long to, int most) {
        List<Integer> all = new ArrayList<>(), out = new ArrayList<>();
        for (int i = 0; i < at.length; i++) if (at[i] >= from && at[i] <= to) all.add(i);
        if (all.size() <= most) return all;
        long first = at[all.get(0)], span = Math.max(1, at[all.get(all.size() - 1)] - first + 1);
        Integer[] best = new Integer[most];
        for (int i : all) { int k = (int) ((at[i] - first) * most / span); if (best[k] == null || moved[i] > moved[best[k]]) best[k] = i; }
        for (Integer i : best) if (i != null) out.add(i);
        // Empty stretches leave room for what else moved a lot.
        while (out.size() < most) { int more = -1; for (int i : all) if (!out.contains(i) && (more < 0 || moved[i] > moved[more])) more = i; if (more < 0) break; out.add(more); }
        out.sort(null);
        return out;
    }

    /** "12 s, 5 s and 1 s ago" */
    static String ago(long[] at, List<Integer> which, long now) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < which.size(); k++) b.append(k == 0 ? "" : k == which.size() - 1 ? " and " : ", ").append(String.format(java.util.Locale.ROOT, now - at[which.get(k)] < 9500 ? "%.1f s" : "%.0f s", (now - at[which.get(k)]) / 1000f));
        return b.append(" ago").toString();
    }
}
