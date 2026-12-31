package com.haloapps.pilot;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Base64;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;
import org.json.JSONException;
import org.json.JSONObject;

/** The way to the user's own Claude Code, which runs in Termux on this phone. See assets/helper.py. */
final class Helper {
    static final String TERMUX = "com.termux", MAY_START = "com.termux.permission.RUN_COMMAND", CAREFUL = "claude-sonnet-5-6", FAST = "claude-haiku-5-5", BEST = "claude-opus-5-6";
    static final int VERSION = 6;
    private static final String FILES = "/data/data/com.termux/files/";

    /** Something went wrong, in words the user can act on. */
    static final class Problem extends Exception { boolean over; Problem(String say) { super(say); } }

    static boolean termux(Context c) {
        try { c.getPackageManager().getPackageInfo(TERMUX, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    static boolean mayStart(Context c) { return c.checkSelfPermission(MAY_START) == PackageManager.PERMISSION_GRANTED; }

    static String read(Context c, String asset) throws IOException {
        try (InputStream in = c.getAssets().open(asset)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    private static String packed(Context c) throws IOException {
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (InputStream in = c.getAssets().open("helper.py"); GZIPOutputStream g = new GZIPOutputStream(z)) { in.transferTo(g); }
        return Base64.encodeToString(z.toByteArray(), Base64.NO_WRAP);
    }

    /** One line to paste in Termux. It installs the helper, lets this app start it, and asks Claude a test question. */
    static String setup(Context c, Store s) throws IOException {
        return "if [ \"$(id -u)\" = 0 ]; then echo 'You are inside Ubuntu. Type exit, press Enter, then paste this again.'; else "
            + "mkdir -p ~/.halopilot ~/.termux && echo " + packed(c) + " | base64 -d | gzip -d > ~/.halopilot/helper.py && "
            + "(umask 077; touch ~/.halopilot/token; grep -qxF -e " + s.token() + " ~/.halopilot/token || echo " + s.token() + " >> ~/.halopilot/token) && "
            + "(command -v python >/dev/null || pkg install -y python) && "
            + "(grep -qE '^ *allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null || printf '\\nallow-external-apps = true\\n' >> ~/.termux/termux.properties) && "
            + "python ~/.halopilot/helper.py setup; fi\n";
    }

    private static HttpURLConnection connect(Store s, String path, int wait) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:8378" + path).openConnection(java.net.Proxy.NO_PROXY);
        c.setConnectTimeout(2000);
        c.setReadTimeout(wait);
        c.setRequestProperty("x-halo", s.token());
        return c;
    }

    /** Hands a file to a job. */
    static void give(Store s, String project, String name, InputStream in, long size) throws Problem {
        try (in) {
            HttpURLConnection c = connect(s, "/give", 120_000);
            c.setRequestMethod("POST"); c.setDoOutput(true); c.setFixedLengthStreamingMode(size);
            c.setRequestProperty("x-project", android.net.Uri.encode(project)); c.setRequestProperty("x-name", android.net.Uri.encode(name));
            in.transferTo(c.getOutputStream());
            if (c.getResponseCode() != 200) throw new Problem("The helper did not take the file " + name + ".");
        } catch (IOException e) { throw new Problem("The file " + name + " could not be handed over."); }
    }

    /** Fetches a finished file of a job. */
    static void take(Store s, String project, String name, java.io.OutputStream out) throws IOException {
        HttpURLConnection c = connect(s, "/take", 120_000);
        c.setRequestMethod("POST"); c.setDoOutput(true);
        try { c.getOutputStream().write(new JSONObject().put("project", project).put("name", name).toString().getBytes(StandardCharsets.UTF_8)); } catch (JSONException e) { throw new IOException(e); }
        if (c.getResponseCode() != 200) throw new IOException("not there: " + name);
        try (InputStream in = c.getInputStream()) { in.transferTo(out); }
    }

    private static String all(InputStream in) throws IOException { if (in == null) return "{}"; try (in) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); } }

    /** What the helper says about itself, or null when it is not there. {"stranger":true} when it was set up for something else. */
    static JSONObject health(Store s) {
        try {
            HttpURLConnection c = connect(s, "/health", 4000);
            return c.getResponseCode() == 200 ? new JSONObject(all(c.getInputStream())) : new JSONObject().put("stranger", true);
        } catch (IOException | JSONException e) { return null; }
    }

    static JSONObject post(Store s, String path, JSONObject body) throws Problem { return post(s, path, body, false); }
    /** Tries again only when nothing answered at all, so no step is ever sent twice. */
    private static JSONObject post(Store s, String path, JSONObject body, boolean again) throws Problem {
        try {
            HttpURLConnection c = connect(s, path, Math.max(90, body.optInt("wait") + 20) * 1000);
            c.setRequestMethod("POST");
            // A connection kept from the last time may be dead by now.
            c.setRequestProperty("Connection", "close");
            c.setDoOutput(true);
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(b.length);
            c.getOutputStream().write(b);
            int code = c.getResponseCode();
            JSONObject r = new JSONObject(all(code == 200 ? c.getInputStream() : c.getErrorStream()));
            if (code == 200) return r;
            if (code == 410) { Problem p = new Problem("That conversation is over."); p.over = true; throw p; }
            throw new Problem(r.optString("say", "The helper in Termux did not accept this (" + code + ")."));
        } catch (java.net.ConnectException e) {
            if (again) throw new Problem("Claude stopped answering. Check that Termux is still open, then try again.");
            pause(1500);
            return post(s, path, body, true);
        } catch (IOException | JSONException e) { throw new Problem("Claude stopped answering. Check that Termux is still open, then try again."); }
    }

    /** Writes the helper that belongs to this version of the app, then runs it. */
    private static final String FRESH = "import sys,os,base64,gzip\np=sys.argv[1]\nopen(p,'wb').write(gzip.decompress(base64.b64decode(sys.argv[2])))\nos.execv(sys.executable,[sys.executable,p,'serve'])";

    /** Starts the helper if it is not running. Not on the main thread. */
    static void wake(Context c, Store s) throws Problem {
        JSONObject is = health(s);
        // Before the setup line has run, Termux would refuse and show an error of its own.
        if (!s.connected() && is == null) throw new Problem("Claude is not connected yet. Open " + App.NAME + " and follow step 2.");
        if (is != null && !is.optBoolean("stranger") && is.optInt("version") < VERSION && mayStart(c)) {
            post(s, "/quit", new JSONObject());
            pause(1200);
            is = null;
        }
        if (is == null && mayStart(c)) {
            try {
                // Termux is usually asleep, and Android then only accepts a foreground start.
                c.startForegroundService(new Intent("com.termux.RUN_COMMAND").setClassName(TERMUX, "com.termux.app.RunCommandService")
                    .putExtra("com.termux.RUN_COMMAND_PATH", FILES + "usr/bin/python")
                    .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[] {"-c", FRESH, FILES + "home/.halopilot/helper.py", packed(c)})
                    .putExtra("com.termux.RUN_COMMAND_WORKDIR", FILES + "home")
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true));
                for (int i = 0; i < 50 && is == null; i++) { pause(200); is = health(s); }
            } catch (IOException | RuntimeException e) { Log.w("halo", "Termux did not take the start request", e); }
        }
        if (is == null) throw new Problem("Claude is asleep. Open Termux once, then try again.");
        if (is.optBoolean("stranger")) throw new Problem("The helper in Termux belongs to another setup. Open " + App.NAME + " and copy the setup line again.");
    }

    private static void pause(int ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    /** Quick things go to a quick model, everything that needs thinking to a better one. */
    static JSONObject who(Context c, Store s, boolean simple) throws Problem {
        try { return new JSONObject().put("model", simple ? s.fast() ? FAST : CAREFUL : s.fast() ? CAREFUL : BEST).put("effort", simple ? "low" : "medium").put("system", read(c, "pilot.txt")); }
        catch (IOException | JSONException e) { throw new Problem("" + App.NAME + " is damaged. Install it again."); }
    }
}
