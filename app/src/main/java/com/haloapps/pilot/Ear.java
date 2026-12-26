package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.SystemClock;
import android.util.Log;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayDeque;

/**
 * Hears speech with small models on the phone. Nothing it hears is stored or leaves the phone from here.
 * A tiny model decides whether someone is speaking; only then the speech model works. A third one knows the user's voice.
 */
final class Ear extends Thread {
    /** `voice`: what the speaker sounds like, for comparing. */
    record Heard(String text, float seconds, float[] voice) { }

    interface To {
        /** Someone starts to speak. */ void began();
        void partly(String text, float loud);
        /** `last`: they have been silent for longer, so nothing more comes. True when it was enough. */ boolean said(Heard h, boolean last);
        void note(String what);
        void broken(String why);
    }

    // 32 ms a step.
    private static final int RATE = 16000, STEP = 512, SOON = 15, LATE = 27, BEFORE = 16, LONGEST = 400;
    private final Context c;
    private final To to;
    volatile boolean off, asleep, held;
    /** While the phone itself is speaking. */
    volatile boolean mute;

    Ear(Context c, To to) { super("ear"); this.c = c; this.to = to; }

    private static OnlineRecognizer model(Context c) {
        OnlineTransducerModelConfig t = new OnlineTransducerModelConfig();
        t.setEncoder("ear/encoder.onnx"); t.setDecoder("ear/decoder.onnx"); t.setJoiner("ear/joiner.onnx");
        OnlineModelConfig m = new OnlineModelConfig();
        m.setTransducer(t); m.setTokens("ear/tokens.txt"); m.setNumThreads(2);
        OnlineRecognizerConfig r = new OnlineRecognizerConfig();
        r.setModelConfig(m); r.setEnableEndpoint(false);
        return new OnlineRecognizer(c.getAssets(), r);
    }

    private static Vad detector(Context c) {
        SileroVadModelConfig s = new SileroVadModelConfig();
        s.setModel("ear/speech.onnx"); s.setWindowSize(STEP);
        VadModelConfig v = new VadModelConfig();
        v.setSileroVadModelConfig(s); v.setSampleRate(RATE); v.setNumThreads(1); v.setProvider("cpu");
        return new Vad(c.getAssets(), v);
    }

    static float like(float[] a, float[] b) { double x = 0, p = 0, q = 0; for (int i = 0; i < a.length && i < b.length; i++) { x += a[i] * b[i]; p += a[i] * a[i]; q += b[i] * b[i]; } return p == 0 || q == 0 ? 0 : (float) (x / Math.sqrt(p * q)); }

    private volatile boolean silenced;
    @SuppressLint("MissingPermission") // The switch asks for it first.
    private AudioRecord mic() {
        int least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord a = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(least, RATE));
        if (a.getState() != AudioRecord.STATE_INITIALIZED) { a.release(); return null; }
        // Where the phone can, it takes its own sound out of what the microphone hears.
        try { if (AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler e = AcousticEchoCanceler.create(a.getAudioSessionId()); if (e != null) e.setEnabled(true); } } catch (RuntimeException ignored) { }
        a.registerAudioRecordingCallback(Runnable::run, new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(java.util.List<AudioRecordingConfiguration> l) {
                AudioRecordingConfiguration x = a.getState() == AudioRecord.STATE_INITIALIZED ? a.getActiveRecordingConfiguration() : null;
                boolean now = x != null && x.isClientSilenced();
                if (now != silenced) { silenced = now; to.note(now ? "Another app is using the microphone" : "The microphone is free again"); }
            }
        });
        a.startRecording();
        return a;
    }

    private short[] pretend;
    private int at;
    /** Test build only: plays a recording into the ear in place of the microphone. */
    private void pretend(short[] b) {
        if (!BuildConfig.DEBUG) return;
        File f = new File(c.getFilesDir(), "say.pcm");
        if (pretend == null && f.exists()) try { byte[] all = Files.readAllBytes(f.toPath()); f.delete(); pretend = new short[all.length / 2]; ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pretend); at = 0; Brain.log("ear: playing"); } catch (java.io.IOException e) { return; }
        if (pretend == null) return;
        for (int i = 0; i < b.length; i++) b[i] = at < pretend.length ? pretend[at++] : 0;
        if (at >= pretend.length) { pretend = null; Brain.log("ear: played"); }
    }

    @Override public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        OnlineRecognizer r; Vad vad; SpeakerEmbeddingExtractor who;
        try {
            r = model(c); vad = detector(c);
            who = new SpeakerEmbeddingExtractor(c.getAssets(), new SpeakerEmbeddingExtractorConfig("ear/voice.onnx", 2, false, "cpu"));
        } catch (Throwable e) { Log.e("halo", "no ear", e); to.broken("The speech model did not start."); return; }
        Brain.log("ear: ready");
        AudioManager audio = c.getSystemService(AudioManager.class);
        AudioRecord mic = null;
        OnlineStream s = null;
        short[] b = new short[STEP];
        ArrayDeque<float[]> before = new ArrayDeque<>();
        float[] all = new float[RATE * 10];
        int length = 0, speech = 0, still = 0, tick = 0, failed = 0, long_ = 0, dead = 0;
        float level = 0;
        boolean call = false, checked = false;
        while (!off) {
            if (tick++ % 30 == 0) { int m = audio.getMode(); call = m != AudioManager.MODE_NORMAL; }
            if (asleep || held || call) {
                if (mic != null) { mic.stop(); mic.release(); mic = null; }
                if (s != null) { s.release(); s = null; }
                before.clear(); speech = 0;
                SystemClock.sleep(50);
                continue;
            }
            if (mic == null && (mic = mic()) == null) { if (++failed > 60) { to.broken("The microphone is not available."); break; } SystemClock.sleep(500); continue; }
            failed = 0;
            int n = mic.read(b, 0, STEP);
            if (n < STEP) { mic.release(); mic = null; SystemClock.sleep(200); continue; }
            pretend(b);
            if (mute) { if (s != null) { s.release(); s = null; vad.reset(); } before.clear(); speech = 0; continue; }
            float[] x = new float[STEP];
            double sum = 0;
            for (int i = 0; i < STEP; i++) { x[i] = b[i] / 32768f; sum += x[i] * x[i]; }
            // A microphone that only gives zeros has been cut off. Opening it again often brings it back.
            dead = sum == 0 ? dead + 1 : 0;
            if (dead > 900 && !BuildConfig.DEBUG) { dead = 0; mic.release(); mic = null; continue; }
            float e = (float) Math.sqrt(sum / STEP), p = vad.compute(x);
            boolean speaks = p > (s == null ? .5f : .35f);
            if (s == null) {
                before.add(x);
                if (before.size() > BEFORE) before.poll();
                speech = speaks ? speech + 1 : 0;
                if (speech < 2) continue;
                level = 0;
                int k = 0;
                for (float[] q : before) if (k++ >= before.size() - 4) level = Math.max(level, rms(q));
                s = r.createStream("");
                to.began();
                s.acceptWaveform(new float[4800], RATE);
                length = 0;
                for (float[] q : before) { lift(q, level); s.acceptWaveform(q, RATE); length = add(all, length, q); }
                before.clear(); still = 0; long_ = 0; checked = false;
            } else {
                level = Math.max(level * .999f, e);
                lift(x, level);
                s.acceptWaveform(x, RATE);
                length = add(all, length, x);
                still = speaks ? 0 : still + 1;
                if (speaks) checked = false;
            }
            while (r.isReady(s)) r.decode(s);
            boolean full = ++long_ > LONGEST;
            if (still < SOON && !full) { String t = r.getResult(s).getText().trim(); if (!t.isEmpty()) to.partly(t, Math.min(1, e / Math.max(level, .001f))); continue; }
            boolean last = full || still >= LATE;
            if (checked && !last) continue;
            if (!checked) {
                // Silence made here, so that the last word comes out now and not a second later.
                checked = true;
                s.acceptWaveform(new float[20000], RATE);
                while (r.isReady(s)) r.decode(s);
            }
            String t = r.getResult(s).getText().trim();
            boolean enough = t.isEmpty() || to.said(new Heard(t, (length - still * STEP) / (float) RATE, sound(who, all, Math.max(STEP, length - Math.max(0, still - 4) * STEP))), last);
            if (enough || last) { s.release(); s = null; speech = 0; vad.reset(); }
        }
        if (s != null) s.release();
        if (mic != null) { mic.stop(); mic.release(); }
        r.release(); vad.release(); who.release();
        Brain.log("ear: off");
    }

    private static float rms(float[] q) { double s = 0; for (float v : q) s += v * v; return (float) Math.sqrt(s / q.length); }
    /** Makes a voice from across the room as loud as one close by. */
    private static void lift(float[] q, float level) { float g = Math.min(30, .07f / Math.max(level, .002f)); for (int i = 0; i < q.length; i++) q[i] = Math.max(-1, Math.min(1, q[i] * g)); }
    private static int add(float[] all, int n, float[] q) { if (n + q.length > all.length) { System.arraycopy(all, q.length, all, 0, all.length - q.length); n = all.length - q.length; } System.arraycopy(q, 0, all, n, q.length); return n + q.length; }
    private static float[] sound(SpeakerEmbeddingExtractor who, float[] all, int n) { OnlineStream v = who.createStream(); try { v.acceptWaveform(java.util.Arrays.copyOf(all, Math.min(n, all.length)), RATE); v.inputFinished(); return who.isReady(v) ? who.compute(v) : new float[0]; } finally { v.release(); } }
}
