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
    /** `again`: the same words as the large model hears them; empty when there is none. `voice`: what the speaker sounds like, for comparing. `mixed`: the phone itself made sound meanwhile. */
    record Heard(String text, float seconds, float[] voice, boolean mixed, java.util.function.Supplier<String> again) {
        Heard with(String t) { return new Heard(t, seconds, voice, mixed, () -> ""); }
    }

    interface To {
        /** Someone starts to speak. */ void began();
        void partly(String text, float loud, boolean mixed);
        /** `last`: they have been silent for longer, so nothing more comes. True when it was enough. */ boolean said(Heard h, boolean last);
        void note(String what);
        /** Someone talks over the music. Comes again and again while they do. `mine`: how much they sound like the user; the voices in a video do not. */ void voice(java.util.function.Function<float[], Float> mine);
        void broken(String why);
    }

    // 32 ms a step.
    private static final int RATE = 16000, STEP = 512, SOON = 15, LATE = 27, BEFORE = 16, LONGEST = 400;
    private final Context c;
    private final To to;
    volatile boolean off, asleep, held;
    /** While music, a video or Halo's own voice plays. Then the phone takes its own sound out of what the microphone hears, as in a call. */
    volatile boolean music, speaking;
    /** How the phone's own sound is taken out: by Halo, which knows the song, or by the phone's own filter for calls. Some phones cut the user's voice with that one too. CALL: the same filter with the whole phone in call mode, as Duet does; Samsung's only works then. */
    enum Way { AUTO, HALO, PHONE, CALL }
    volatile Way way = Way.AUTO;
    /** What the last seconds of music were like, for the hearing check. */
    volatile String tells = "";
    volatile float takes;
    private volatile boolean named;
    /** The name was just said: what the speaker sounds like is judged from here on, without the song before it. */
    void named() { named = true; }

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
    private AudioRecord mic(boolean clean) {
        int least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord a = new AudioRecord(clean ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(least, RATE * 8));
        if (a.getState() != AudioRecord.STATE_INITIALIZED) { a.release(); return null; }
        // The whole room, not only whoever is right in front.
        try { a.setPreferredMicrophoneFieldDimension(-1f); a.setPreferredMicrophoneDirection(android.media.MicrophoneDirection.MIC_DIRECTION_UNSPECIFIED); } catch (RuntimeException ignored) { }
        // This way the phone subtracts what its own speaker plays. Samsung and others only do that for the microphone that calls use.
        if (clean) try { if (AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler e = AcousticEchoCanceler.create(a.getAudioSessionId()); if (e != null) e.setEnabled(true); } } catch (RuntimeException ignored) { }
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

    // ---- Call mode, only while music comes out of the phone's own loudspeaker

    /** Whether this app has put the phone into call mode. */
    private boolean ours;
    private void callMode(AudioManager m, boolean is) {
        if (ours == is) return;
        try {
            if (is) {
                m.setMode(AudioManager.MODE_IN_COMMUNICATION);
                for (android.media.AudioDeviceInfo d : m.getAvailableCommunicationDevices()) if (d.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) { m.setCommunicationDevice(d); break; }
            } else { m.clearCommunicationDevice(); m.setMode(AudioManager.MODE_NORMAL); }
            ours = is;
            Brain.log("ear: call mode " + (is ? "on" : "off"));
        } catch (RuntimeException e) { ours = false; Brain.log("ear: no call mode: " + e); }
    }
    /** A real call, or one in another app, always comes first. */
    private boolean calls(AudioManager m) {
        int now = m.getMode();
        if (!ours) return now != AudioManager.MODE_NORMAL;
        if (now != AudioManager.MODE_IN_COMMUNICATION && now != AudioManager.MODE_NORMAL) return true;
        int n = 0;
        for (AudioRecordingConfiguration x : m.getActiveRecordingConfigurations()) if (x.getClientAudioSource() == MediaRecorder.AudioSource.VOICE_COMMUNICATION) n++;
        return n > 1;
    }
    /** With earphones or a speaker elsewhere the filter has nothing to do, and call mode would only spoil the sound. */
    private static boolean loudspeaker(AudioManager m) {
        try { for (android.media.AudioDeviceInfo d : m.getAudioDevicesForAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())) if (d.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return true; } catch (RuntimeException e) { return false; }
        return false;
    }

    private final Echo echo = new Echo();
    private Mirror mirror;
    private long mirrored;
    private boolean blind;
    /** Watches what is played while something is played. */
    private void watch(boolean sound) {
        if (sound && mirror == null) { mirror = new Mirror(echo, mirrored); mirror.start(); }
        if (!sound && mirror != null) { mirror.off = true; mirrored = SystemClock.elapsedRealtimeNanos(); mirror = null; }
    }

    @Override public void run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        OnlineRecognizer r; Vad vad; SpeakerEmbeddingExtractor who;
        try {
            r = model(c); vad = detector(c);
            who = new SpeakerEmbeddingExtractor(c.getAssets(), new SpeakerEmbeddingExtractorConfig("ear/voice.onnx", 2, false, "cpu"));
        } catch (Throwable e) { Log.e("halo", "no ear", e); to.broken("The speech model did not start."); return; }
        Brain.log("ear: ready");
        openSharp();
        AudioManager audio = c.getSystemService(AudioManager.class);
        AudioRecord mic = null;
        OnlineStream s = null;
        short[] b = new short[STEP];
        ArrayDeque<float[]> before = new ArrayDeque<>();
        float[] all = said = new float[RATE * 15];
        voice = who;
        int length = 0, speech = 0, still = 0, tick = 0, failed = 0, long_ = 0, dead = 0;
        float level = 0, usual = 0, was = 0, peak = 0;
        int from = 0, quiet = 0;
        boolean call = false, checked = false, mixed = false, clean = false, own = false;
        int plays = 0, tried = 0, talk = 0, asked = 0;
        // Loudness of the song in the plain microphone and in call mode, and what is left of it between the words.
        float plain = 0, filtered = 0, rest = 0, share = 1;
        Store store = new Store(c);
        boolean broke = false;
        // Test build only: the emulator has no loudspeaker beside its microphone.
        boolean sham = false;
        boolean helps = System.currentTimeMillis() - store.callFailed() > 6 * 3600_000L;
        int useless = 0;
        while (!off) {
            if (tick++ % 30 == 0) { call = calls(audio); if (call) callMode(audio, false); }
            if (asleep || held || call) {
                if (mic != null) { mic.stop(); mic.release(); mic = null; }
                if (s != null) { s.release(); s = null; }
                before.clear(); speech = 0; watch(false); callMode(audio, false);
                SystemClock.sleep(50);
                continue;
            }
            boolean sound = music || speaking;
            // Going back can wait a while; music often has a pause.
            quiet = sound ? 0 : quiet + 1;
            watch(sound || mirror != null && quiet < 150);
            // Halo's own voice can be silent for a moment, so only music tells whether it can be seen.
            if (plays == 0 && music) blind = false;
            plays = music ? plays + 1 : 0;
            // After three seconds of music that Halo cannot see, the phone's own way is all there is.
            if (plays == 95) { boolean sees = mirror != null && mirror.sees; Brain.log("ear: " + (sees ? "sees the music" : "cannot see the music") + (mirror == null ? "" : ", " + mirror.tells())); blind = !sees; }
            // The first second of a song is heard plainly, to know what the filter does to it.
            if (plays == 0 && quiet > 150) { tried = 0; plain = filtered = 0; }
            if (BuildConfig.DEBUG && plays == 1) { sham = new File(c.getFilesDir(), "callhelps").exists(); helps |= sham; }
            // Songs get louder and softer by themselves, so the microphone is measured against the song.
            if (plays > 0 && plays % 8 == 0) { float song = echo.loudness(); share = song < .004f ? 0 : usual / song; }
            if (plays > 16 && !ours && tried == 0 && share > 0) plain = plain == 0 ? share : plain * .95f + share * .05f;
            boolean calling = !broke && (way == Way.CALL || sham && helps) && (ours ? quiet < 150 : music && plays > 48 && s == null && loudspeaker(audio));
            if (calling != ours && (s == null || !calling)) { callMode(audio, calling); tried = calling ? 1 : tried; if (calling && !ours) { helps = false; broke = true; } }
            if (ours && music && ++tried > 90) {
                if (share > 0) filtered = filtered == 0 ? share : filtered * .97f + share * .03f;
                if (tried == 220 && way == Way.AUTO) {
                    float dB = sham ? 12 : 20 * (float) Math.log10(Math.max(plain, 1e-5f) / Math.max(filtered, 1e-5f));
                    Brain.log("ear: call mode takes " + Math.round(dB) + " dB");
                    // Without a song to measure against, nobody can tell: then it stays on.
                    if (plain == 0 || filtered == 0) takes = 6;
                    else if (dB >= 4) useless = 0;
                    else if (++useless >= 3) { helps = false; useless = 0; store.callFailed(System.currentTimeMillis()); }
                }
            }
            own = !ours && (way == Way.HALO || way == Way.AUTO && !blind);
            boolean want = !own && (sound || clean && quiet < 150 || ours);
            if (want != clean && (s == null || want)) {
                clean = want;
                if (mic != null) { mic.stop(); mic.release(); mic = null; }
                if (clean) { was = music ? usual : 0; }
                Brain.log("ear: " + (clean ? "takes the phone's own sound out" : "plain microphone"));
            }
            if (mic == null && (mic = mic(clean)) == null) { if (++failed > 60) { to.broken("The microphone is not available."); break; } SystemClock.sleep(500); continue; }
            failed = 0;
            int n = mic.read(b, 0, STEP);
            if (n < STEP) { mic.release(); mic = null; SystemClock.sleep(200); continue; }
            pretend(b);
            float[] x = new float[STEP];
            double sum = 0;
            for (int i = 0; i < STEP; i++) x[i] = b[i] / 32768f;
            // Always the same way, so that nothing is lost or heard twice when a song begins or ends.
            if (own) x = echo.clean(x);
            for (float v : x) sum += v * v;
            if (plays > 0 && plays % 32 == 0) {
                takes = own ? echo.gain() : ours ? plain == 0 || filtered == 0 ? tried > 220 ? 6 : 0 : Math.max(0, 20 * (float) Math.log10(plain / Math.max(filtered, 1e-5f))) : Math.max(0, 20 * (float) Math.log10(was / Math.max(usual, .0001f)));
                tells = own ? (echo.knows() ? Math.round(takes) + " dB quieter, delay " + echo.delay() / 16 + " ms" : "still looking for the song") + ", " + (mirror == null ? "" : mirror.tells()) : Math.round(takes) + " dB quieter";
                if (plays % 320 == 0) Brain.log("ear: " + tells);
            }
            // A microphone that only gives zeros has been cut off. Opening it again often brings it back.
            dead = sum == 0 ? dead + 1 : 0;
            if (dead > 900 && !BuildConfig.DEBUG) { dead = 0; mic.release(); mic = null; continue; }
            float e = (float) Math.sqrt(sum / STEP);
            // A voice from across the room is faint; what decides whether someone speaks hears it louder.
            peak = Math.max(e, peak * .985f);
            float up = Math.max(1, Math.min(8, .05f / Math.max(peak, 1e-4f)));
            float[] near = x;
            if (up > 1.1f) { near = new float[STEP]; for (int i = 0; i < STEP; i++) near[i] = Math.max(-1, Math.min(1, x[i] * up)); }
            float p = vad.compute(near);
            usual = usual * .95f + e * .05f;
            // Tells the user, once per song, how well it goes.
            if (plays == 640) to.note("Music is on. " + tells);
            boolean speaks = p > (s == null ? .5f : .35f);
            // As in Duet: whoever talks over the music gets it turned down at once, before a word is understood.
            if (music && ours && (takes >= 4 || sham) && tried > 90 || music && own && takes >= 8) {
                if (p < .2f) rest = rest == 0 ? e : rest * .98f + e * .02f;
                talk = p > .6f && e > Math.max(.004f, rest * 1.8f) ? talk + 1 : Math.max(0, talk - 1);
                if (talk >= 4) { talk = Math.min(talk, 8); if (s != null && ++asked % 10 == 0) to.voice(this::mine); }
            } else talk = 0;
            if (s == null) {
                before.add(x);
                if (before.size() > BEFORE) before.poll();
                speech = speaks ? speech + 1 : 0;
                if (speech < 2) continue;
                level = 0;
                int k = 0;
                for (float[] q : before) if (k++ >= before.size() - 4) level = Math.max(level, rms(q));
                s = r.createStream("");
                mixed = false; named = false; from = 0;
                to.began();
                s.acceptWaveform(new float[4800], RATE);
                length = 0;
                for (float[] q : before) { lift(q, level); s.acceptWaveform(q, RATE); length = add(all, length, q); }
                still = 0; long_ = 0; checked = false; until = length;
            } else {
                before.add(x.clone());
                if (before.size() > BEFORE) before.poll();
                level = Math.max(level * (mixed ? .99f : .999f), e);
                lift(x, level);
                s.acceptWaveform(x, RATE);
                if (length + STEP > all.length) from = Math.max(0, from - STEP);
                length = add(all, length, x); until = length;
                still = speaks ? 0 : still + 1;
                if (speaks) checked = false;
            }
            mixed |= sound;
            if (named) { named = false; from = Math.max(0, length - RATE * 4 / 5); }
            while (r.isReady(s)) r.decode(s);
            boolean full = ++long_ > LONGEST;
            if (still < SOON && !full) { String t = r.getResult(s).getText().trim(); if (!t.isEmpty()) to.partly(t, Math.min(1, e / Math.max(level, .001f)), mixed); continue; }
            boolean last = full || still >= LATE;
            if (checked && !last) continue;
            if (!checked) {
                // Silence made here, so that the last word comes out now and not a second later.
                checked = true;
                s.acceptWaveform(new float[20000], RATE);
                while (r.isReady(s)) r.decode(s);
            }
            String t = r.getResult(s).getText().trim();
            int whole = Math.max(STEP, length - Math.max(0, still - 6) * STEP);
            Sharp q2 = long_ * STEP < all.length - RATE ? sharp : null;
            String[] once = new String[1];
            boolean enough = t.isEmpty() || to.said(new Heard(t, (length - still * STEP) / (float) RATE, sound(who, all, Math.max(from, length - RATE * 10), Math.max(from + STEP, length - Math.max(0, still - 4) * STEP)), mixed, () -> {
                if (once[0] == null) { long at = SystemClock.uptimeMillis(); try { once[0] = q2 == null ? "" : q2.hear(all, whole); } catch (RuntimeException x2) { once[0] = ""; } if (q2 != null) Brain.log("sharp: \"" + once[0] + "\" after " + (SystemClock.uptimeMillis() - at) + " ms"); }
                return once[0];
            }), last);
            // A song never stops to breathe: the next piece begins with the end of this one, so a name at the seam is not lost.
            if (enough || last) { s.release(); s = null; if (full && !enough) speech = 2; else { speech = 0; before.clear(); vad.reset(); } }
        }
        if (s != null) s.release();
        if (mic != null) { mic.stop(); mic.release(); }
        watch(false); callMode(audio, false);
        r.release(); vad.release(); who.release();
        Sharp z = sharp; sharp = null; if (z != null) z.close();
        Brain.log("ear: off");
    }

    // Only used on the ear's own thread.
    private float[] said;
    private int until;
    private SpeakerEmbeddingExtractor voice;
    /** How much the one who is speaking right now sounds like `me`: 0 when it is too early to tell. For use while the ear is calling. */
    float mine(float[] me) { return until < RATE * 7 / 10 ? 0 : like(me, sound(voice, said, Math.max(0, until - RATE * 2), until)); }

    private volatile Sharp sharp;
    /** As soon as the large model is on the phone, in the background. */
    void openSharp() { new Thread(() -> { synchronized (this) { if (sharp != null || off) return; Sharp x = Sharp.open(c); if (off && x != null) x.close(); else sharp = x; } }, "sharp").start(); }

    private static float rms(float[] q) { double s = 0; for (float v : q) s += v * v; return (float) Math.sqrt(s / q.length); }
    /** Makes a voice from across the room as loud as one close by. */
    private static void lift(float[] q, float level) { float g = Math.min(30, .07f / Math.max(level, .002f)); for (int i = 0; i < q.length; i++) q[i] = Math.max(-1, Math.min(1, q[i] * g)); }
    private static int add(float[] all, int n, float[] q) { if (n + q.length > all.length) { System.arraycopy(all, q.length, all, 0, all.length - q.length); n = all.length - q.length; } System.arraycopy(q, 0, all, n, q.length); return n + q.length; }
    private static float[] sound(SpeakerEmbeddingExtractor who, float[] all, int from, int n) { OnlineStream v = who.createStream(); try { v.acceptWaveform(java.util.Arrays.copyOfRange(all, Math.min(from, all.length - STEP), Math.min(n, all.length)), RATE); v.inputFinished(); return who.isReady(v) ? who.compute(v) : new float[0]; } finally { v.release(); } }
}
