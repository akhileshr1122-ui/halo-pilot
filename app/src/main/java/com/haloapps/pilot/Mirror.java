package com.haloapps.pilot;

import android.media.audiofx.Visualizer;
import android.os.SystemClock;

/**
 * Knows what the phone is playing at this moment, so that Echo can take it out of the microphone. Android gives every app with
 * microphone permission a rough look at the sound that leaves the phone, meant for moving pictures to music: 1024 points at a time.
 * Asked often enough, these pieces overlap and can be put together again. Nothing of it is stored or sent.
 */
final class Mirror extends Thread {
    private static final int SIZE = 1024;
    private final Echo echo;
    volatile boolean off;
    /** Whether the music is loud enough to be seen well: at a low volume only a few of the 256 steps are used, but then it is also no trouble. */
    volatile boolean sees;
    private volatile int fits, breaks, loudest;
    private long ended;

    /** `ended`: when the last mirror stopped, so that the time in between is not lost. */
    Mirror(Echo echo, long ended) { super("mirror"); this.echo = echo; this.ended = ended; }

    String tells() { return "loudness " + loudest + " of 128, " + breaks + " gaps"; }

    @Override public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        Visualizer v = null;
        try {
            v = new Visualizer(0);
            v.setEnabled(false);
            v.setCaptureSize(Math.min(SIZE, Visualizer.getCaptureSizeRange()[1]));
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            v.setEnabled(true);
            Puzzle p = new Puzzle(v.getCaptureSize(), v.getSamplingRate() / 1000, echo);
            if (ended > 0) p.pause((SystemClock.elapsedRealtimeNanos() - ended) / 1e9);
            byte[] b = new byte[v.getCaptureSize()];
            while (!off) {
                long at = SystemClock.elapsedRealtimeNanos();
                if (v.getWaveForm(b) == Visualizer.SUCCESS) p.piece(b, at);
                loudest = p.loudest; fits = p.fits; breaks = p.breaks; sees |= p.sound;
                SystemClock.sleep(6);
            }
        } catch (RuntimeException | UnsatisfiedLinkError e) { Brain.log("mirror: " + e); }
        finally { if (v != null) try { v.release(); } catch (RuntimeException ignored) { } }
    }

    /** Puts overlapping pieces together and brings them to 16000 a second. No Android in here. */
    static final class Puzzle {
        private final Echo echo;
        private final int size, rate;
        private final byte[] was;
        private long wasAt = -1;
        int fits, breaks;
        boolean sound;
        int loudest;
        private double owed;

        Puzzle(int size, int rate, Echo echo) { this.size = size; this.rate = rate; this.echo = echo; was = new byte[size]; }

        void pause(double seconds) { echo.hole((long) (seconds * 16000)); }

        void piece(byte[] b, long at) {
            if (wasAt < 0) { put(b, 0); keep(b, at); return; }
            double want = (at - wasAt) / 1e9 * rate + owed;
            int d = flat(b) && flat(was) ? (int) Math.round(Math.max(0, Math.min(want, size))) : where(b, want);
            if (d < 0) {
                breaks++;
                // Missed something. The clock tells how much.
                int lost = (int) Math.round(want) - size;
                for (int i = 0; i < lost && i < rate; i++) next(0);
                put(b, lost >= 0 ? 0 : (int) Math.max(0, size - Math.max(0, want)));
                owed = 0; keep(b, at);
                return;
            }
            fits++;
            // The phone moves on in steps, so the clock and the pieces may differ for a moment.
            owed = want - d;
            if (Math.abs(owed) > rate / 5.) owed = 0;
            put(b, size - d);
            keep(b, at);
        }
        private void keep(byte[] b, long at) { System.arraycopy(b, 0, was, 0, size); wasAt = at; }
        private static boolean flat(byte[] b) { for (byte x : b) if (Math.abs((x & 255) - 128) > 1) return false; return true; }

        /** How far the new piece is ahead of the last one, or -1 when they do not touch. */
        private int where(byte[] b, double want) {
            int best = -1; double near = 1e9;
            for (int d = 0; d <= size - 48; d++) {
                double far = Math.abs(d - want);
                if (far >= near) continue;
                int n = Math.min(size - d, 256), i = 0;
                // The newest part of the old piece; the oldest of the new one may be cut off by the phone.
                int from = size - d - n;
                while (i < n && was[d + from + i] == b[from + i]) i++;
                if (i == n) { best = d; near = far; }
            }
            // Some phones change the numbers a little from one look to the next, such as while they adjust the sound.
            if (best < 0) for (int d = (int) Math.max(0, want - 260); d <= Math.min(size - 200, want + 260); d++) {
                int n = Math.min(size - d, 320), from = size - d - n, off = 0, loud = 0;
                for (int i = 0; i < n && off <= n; i++) { int x = was[d + from + i] & 255, y = b[from + i] & 255; off += Math.abs(x - y); loud += Math.abs(x - 128); }
                if (off <= n && loud > n * 5 && Math.abs(d - want) < near) { best = d; near = Math.abs(d - want); }
            }
            return best;
        }

        private void put(byte[] b, int from) { for (int i = from; i < size; i++) { int x = (b[i] & 255) - 128; loudest = Math.max(loudest, Math.abs(x)); sound |= Math.abs(x) > 5; next(x / 128f); } if (n > 0) { echo.song(out, n); n = 0; } }

        // A short, soft filter on the way to 16000 a second.
        private static final int TAPS = 48;
        private final float[] line = new float[TAPS];
        private int at;
        private long in;
        private double due;
        private final float[] out = new float[4096];
        private int n;
        private void next(float x) {
            line[at] = x; at = (at + 1) % TAPS; in++;
            while (due < in) {
                double c = in - 1 - due; // How long ago the wanted moment is, in steps of the input.
                double s = 0, w = 0, cut = 2 * 7000. / rate;
                for (int k = 0; k < TAPS; k++) { double t = k - TAPS / 2. + (1 - c) , h = t == 0 ? 1 : Math.sin(Math.PI * cut * t) / (Math.PI * cut * t); h *= .5 + .5 * Math.cos(Math.PI * Math.max(-1, Math.min(1, t / (TAPS / 2.)))); s += h * line[(at + TAPS - 1 - k) % TAPS]; w += h; }
                if (n == out.length) { echo.song(out, n); n = 0; }
                out[n++] = (float) (s / w);
                due += rate / 16000.;
            }
        }
    }
}
