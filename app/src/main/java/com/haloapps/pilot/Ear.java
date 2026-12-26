package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayDeque;

/**
 * Hears speech with a small model on the phone. Nothing it hears is stored or leaves the phone from here.
 * The model only works while there is a voice; in silence the phone only measures how loud it is.
 */
final class Ear extends Thread {
    interface To { /** Someone starts to speak. */ void began(); void partly(String text, float loud); /** `last`: the user has been silent for longer, so nothing more comes. True when it was enough. */ boolean said(String text, boolean last); void broken(String why); }

    private static final int RATE = 16000, STEP = 800, SOON = 11, LATE = 19, BEFORE = 10;
    private final Context c;
    private final To to;
    volatile boolean off, asleep, held;
    /** Until when the phone itself is speaking. */
    volatile boolean mute;

    Ear(Context c, To to) { super("ear"); this.c = c; this.to = to; }

    static OnlineRecognizer model(Context c) {
        OnlineTransducerModelConfig t = new OnlineTransducerModelConfig();
        t.setEncoder("ear/encoder.onnx"); t.setDecoder("ear/decoder.onnx"); t.setJoiner("ear/joiner.onnx");
        OnlineModelConfig m = new OnlineModelConfig();
        m.setTransducer(t); m.setTokens("ear/tokens.txt"); m.setNumThreads(2);
        OnlineRecognizerConfig r = new OnlineRecognizerConfig();
        r.setModelConfig(m); r.setEnableEndpoint(false);
        return new OnlineRecognizer(c.getAssets(), r);
    }

    @SuppressLint("MissingPermission") // The switch asks for it first.
    private static AudioRecord mic() {
        int least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord a = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(least, RATE));
        if (a.getState() != AudioRecord.STATE_INITIALIZED) { a.release(); return null; }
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
        OnlineRecognizer r;
        try { r = model(c); } catch (Throwable e) { Log.e("halo", "no ear", e); to.broken("The speech model did not start."); return; }
        Brain.log("ear: ready");
        AudioManager audio = c.getSystemService(AudioManager.class);
        AudioRecord mic = null;
        OnlineStream s = null;
        short[] b = new short[STEP];
        ArrayDeque<float[]> before = new ArrayDeque<>();
        float floor = .004f;
        int loudFor = 0, still = 0, tick = 0, failed = 0;
        boolean call = false, checked = false;
        String shown = "";
        while (!off) {
            if (tick++ % 20 == 0) call = audio.getMode() != AudioManager.MODE_NORMAL;
            if (asleep || held || call) {
                if (mic != null) { mic.stop(); mic.release(); mic = null; }
                if (s != null) { s.release(); s = null; }
                before.clear(); loudFor = 0;
                SystemClock.sleep(50);
                continue;
            }
            if (mic == null && (mic = mic()) == null) { if (++failed > 40) { to.broken("The microphone is not available."); break; } SystemClock.sleep(500); continue; }
            failed = 0;
            int n = mic.read(b, 0, STEP);
            if (n < STEP) { mic.release(); mic = null; SystemClock.sleep(200); continue; }
            pretend(b);
            if (mute) { if (s != null) { s.release(); s = null; } before.clear(); loudFor = 0; continue; }
            float[] x = new float[STEP];
            double sum = 0;
            for (int i = 0; i < STEP; i++) { x[i] = b[i] / 32768f; sum += x[i] * x[i]; }
            float e = (float) Math.sqrt(sum / STEP);
            boolean loud = e > Math.max(.006f, floor * 3);
            floor = Math.min(.05f, loud ? floor * 1.0005f : floor * .995f + e * .005f);
            if (s == null) {
                before.add(x);
                if (before.size() > BEFORE) before.poll();
                loudFor = loud ? loudFor + 1 : 0;
                if (loudFor < 2) continue;
                s = r.createStream("");
                to.began();
                s.acceptWaveform(new float[4800], RATE);
                for (float[] p : before) s.acceptWaveform(p, RATE);
                before.clear(); still = 0; checked = false; shown = "";
            } else { s.acceptWaveform(x, RATE); still = loud ? 0 : still + 1; if (loud) checked = false; }
            while (r.isReady(s)) r.decode(s);
            if (still < SOON) { String t = r.getResult(s).getText().trim(); if (!t.isEmpty()) { to.partly(t, Math.min(1, e * 12)); shown = t; } continue; }
            if (still >= SOON && !checked) {
                // Silence made here, so that the last word comes out now and not a second later.
                checked = true;
                s.acceptWaveform(new float[20000], RATE);
                while (r.isReady(s)) r.decode(s);
                String t = r.getResult(s).getText().trim();
                if (t.isEmpty() || to.said(t, false)) { s.release(); s = null; loudFor = 0; }
            } else if (still >= LATE) { to.said(r.getResult(s).getText().trim(), true); s.release(); s = null; loudFor = 0; }
        }
        if (s != null) s.release();
        if (mic != null) { mic.stop(); mic.release(); }
        r.release();
        Brain.log("ear: off");
    }
}
