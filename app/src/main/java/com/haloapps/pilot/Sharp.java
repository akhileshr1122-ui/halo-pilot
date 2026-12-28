package com.haloapps.pilot;

import android.app.ActivityManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/**
 * The second, better hearing: a large speech model (NVIDIA Parakeet TDT 0.6b v3, CC BY 4.0) that hears an order once more when it is
 * complete. It works on the phone; nothing said leaves it. It is too large for the app, so the phone loads it once, over Wi-Fi.
 */
final class Sharp {
    private static final String FROM = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2";
    private static final long SIZE = 488140948L;
    /** What has to arrive, to the last bit. */
    private static final Map<String, String> FILES = Map.of(
        "encoder.int8.onnx", "d3b34b1c10a55f1346d8d7d9ab20e162ecda65dc128c3eb46cc80580d5e126ec",
        "encoder.int8.weights", "20ae5418d9d0a91e0ebe711d1c308dc01b63995aa7e46da42ab2b4e53106e98f",
        "decoder.int8.onnx", "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
        "joiner.int8.onnx", "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
        "tokens.txt", "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d");
    /** What it is doing, or why it stopped. Empty when nothing has happened yet. */
    private static volatile String state = "";
    /** How far the current step is. Below zero: not known yet. */
    static volatile int percent = -1;
    private static volatile boolean loading;
    private OfflineRecognizer r;

    private static File home(Context c) { return new File(c.getFilesDir(), "sharp"); }
    static boolean there(Context c) { return new File(home(c), "whole").exists(); }
    /** The model takes about 700 MB while Halo listens. */
    static boolean fits(Context c) { if (BuildConfig.DEBUG) return true; ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo(); c.getSystemService(ActivityManager.class).getMemoryInfo(m); return m.totalMem > 7_000_000_000L; }
    static boolean busy() { return loading; }

    /** One line for the settings page and the notification. */
    static String says(Context c) {
        if (there(c)) return "On. A large speech model on this phone hears names and titles better";
        String s = state;
        if (loading) return s;
        return s.isEmpty() ? "480 MB, once. Tap to download it" : s + " Tap to try again";
    }

    /** Loads it, once. `any`: also over mobile data, because the user asked for it now. `then` comes on another thread. */
    static void fetch(Context c, boolean any, Runnable then) {
        if (there(c) || !fits(c)) return;
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        if (m.getActiveNetwork() == null || !any && m.isActiveNetworkMetered()) { state = any ? "There is no internet connection." : "Waits for Wi-Fi."; return; }
        synchronized (Sharp.class) { if (loading) return; loading = true; state = "Starting"; percent = -1; }
        new Thread(() -> {
            try {
                load(c); state = ""; Brain.log("sharp: loaded"); then.run();
            } catch (IOException | RuntimeException e) {
                Brain.log("sharp: not loaded: " + e);
                state = why(c, e);
                if (any) Store.trouble(c, "Download Better hearing", state + " (" + e + ")");
            } finally { loading = false; }
        }, "sharp").start();
    }

    private static String why(Context c, Exception e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("ENOSPC")) return String.format(java.util.Locale.US, "Needs 1.3 GB of free space and there is %.1f GB.", c.getFilesDir().getUsableSpace() / 1e9);
        if (m.contains("damaged") || m.contains("missing") || e.getClass().getSimpleName().contains("Compress")) return "The download arrived damaged.";
        if (m.startsWith("the server says")) return "The download server refused (" + m.replaceAll("\\D+", "") + ").";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketException || e instanceof java.net.SocketTimeoutException) return "The internet connection dropped.";
        return "The download stopped: " + (m.length() > 80 ? m.substring(0, 80) : m) + ".";
    }

    private static void load(Context c) throws IOException {
        File d = home(c), pack = new File(c.getFilesDir(), "sharp.tbz");
        if (!there(c) && d.exists()) for (File f : d.listFiles()) f.delete();
        d.mkdirs();
        if (c.getFilesDir().getUsableSpace() < SIZE - pack.length() + 750_000_000L) throw new IOException("ENOSPC");
        // Goes on where it stopped when the Wi-Fi was lost.
        for (int n = 0; pack.length() < SIZE; n++) {
            long had = pack.length();
            try { part(pack); } catch (IOException e) { Brain.log("sharp: " + e); state = "Connection lost. Trying again"; if (n >= 8 && pack.length() == had) throw e; SystemClock.sleep(3000L * Math.min(n + 1, 5)); if (n > 60) throw e; }
        }
        state = "Unpacking"; percent = 0;
        long out = 0;
        Brain.log("sharp: unpacks");
        try (TarArchiveInputStream t = new TarArchiveInputStream(new BZip2CompressorInputStream(new BufferedInputStream(new FileInputStream(pack), 1 << 20)))) {
            byte[] b = new byte[1 << 18];
            for (TarArchiveEntry e; (e = t.getNextTarEntry()) != null; ) {
                String name = new File(e.getName()).getName(), sum = FILES.get(name);
                if (sum == null || !e.isFile()) continue;
                MessageDigest m;
                try { m = MessageDigest.getInstance("SHA-256"); } catch (java.security.NoSuchAlgorithmException x) { throw new IOException(x); }
                try (OutputStream o = new BufferedOutputStream(new FileOutputStream(new File(d, name)), 1 << 18)) { for (int k; (k = t.read(b)) > 0; ) { o.write(b, 0, k); m.update(b, 0, k); out += k; percent = (int) Math.min(99, out * 100 / 671_000_000L); state = "Unpacking, " + percent + "%"; } }
                StringBuilder s = new StringBuilder();
                for (byte x : m.digest()) s.append(String.format("%02x", x));
                if (!s.toString().equals(sum)) { pack.delete(); throw new IOException(name + " arrived damaged"); }
            }
        } catch (IOException e) { if (!String.valueOf(e.getMessage()).contains("ENOSPC")) pack.delete(); throw e; }
        for (String f : FILES.keySet()) if (!new File(d, f).exists()) { pack.delete(); throw new IOException(f + " is missing"); }
        pack.delete();
        new File(d, "whole").createNewFile();
    }

    private static void part(File pack) throws IOException {
        HttpURLConnection u = (HttpURLConnection) new URL(FROM).openConnection();
        u.setConnectTimeout(20_000); u.setReadTimeout(30_000);
        long had = pack.length();
        if (had > 0) u.setRequestProperty("Range", "bytes=" + had + "-");
        int code = u.getResponseCode();
        if (code != 200 && code != 206) throw new IOException("the server says " + code);
        if (code == 200) had = 0;
        try (InputStream i = u.getInputStream(); OutputStream o = new FileOutputStream(pack, had > 0)) {
            byte[] b = new byte[1 << 17];
            for (int k; (k = i.read(b)) > 0; ) { o.write(b, 0, k); had += k; percent = (int) (had * 100 / SIZE); state = "Downloading, " + had / 1_000_000 + " of " + SIZE / 1_000_000 + " MB"; }
        } finally { u.disconnect(); }
    }

    /** Null when it cannot be used now. Takes a second or two. */
    static Sharp open(Context c) {
        if (!there(c) || !fits(c)) return null;
        try {
            long at = SystemClock.uptimeMillis();
            String d = home(c).getPath() + "/";
            OfflineTransducerModelConfig t = new OfflineTransducerModelConfig();
            t.setEncoder(d + "encoder.int8.onnx"); t.setDecoder(d + "decoder.int8.onnx"); t.setJoiner(d + "joiner.int8.onnx");
            OfflineModelConfig m = new OfflineModelConfig();
            m.setTransducer(t); m.setTokens(d + "tokens.txt"); m.setNumThreads(4); m.setModelType("nemo_transducer");
            OfflineRecognizerConfig x = new OfflineRecognizerConfig();
            x.setModelConfig(m);
            Sharp s = new Sharp();
            s.r = new OfflineRecognizer(null, x);
            s.hear(new float[16000], 16000);
            Brain.log("sharp: ready after " + (SystemClock.uptimeMillis() - at) + " ms");
            return s;
        } catch (Throwable e) { android.util.Log.e("halo", "no second ear", e); Brain.log("sharp: does not start: " + e); return null; }
    }

    /** The words in the first `n` samples, at 16 kHz. */
    String hear(float[] sound, int n) {
        float[] x = new float[n + 12800];
        System.arraycopy(sound, 0, x, 4800, n);
        OfflineStream s = r.createStream();
        try { s.acceptWaveform(x, 16000); r.decode(s); return r.getResult(s).getText().trim(); } finally { s.release(); }
    }
    void close() { r.release(); }
}
