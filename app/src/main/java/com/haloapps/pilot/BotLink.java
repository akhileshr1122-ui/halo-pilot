package com.haloapps.pilot;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Keeps the bots of the phone in step with the laptop, also with the screen off, and starts their work when it is due. */
public final class BotLink extends Service {
    private static HandlerThread thread; private static Handler hand; private static Context app; static volatile boolean seen; static final Set<Runnable> watch = new CopyOnWriteArraySet<>(); private static volatile BotLink on; private static final Handler main = new Handler(android.os.Looper.getMainLooper()); private static volatile long at;

    static synchronized void open(Context c) {
        if (app != null) return; app = c.getApplicationContext(); Bot.home = new File(app.getFilesDir(), "bots"); Bot.home.mkdirs(); Bot.host = new Host(); if (BuildConfig.DEBUG) { String t = Settings.Global.getString(app.getContentResolver(), "halo_cloud"); if (t != null && !t.isEmpty() && !t.equals("null")) { Sync.url = t; Sync.fast = true; } }
        thread = new HandlerThread("bots"); thread.start(); hand = new Handler(thread.getLooper()); Sync.soon = () -> soon(300); hand.post(() -> { Bot.resume(); beat.run(); }); main.postDelayed(() -> RunService.tidy(app), 4000);
    }
    static void soon(long ms) { if (hand == null) return; hand.removeCallbacks(beat); hand.postDelayed(beat, ms); }
    /** One round: what is due begins, and the devices tell each other what is new. */
    private static final Runnable beat = () -> {
        PowerManager.WakeLock w = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "halo:link"); w.acquire(60_000); try { if (System.currentTimeMillis() - at < 800) Thread.sleep(500); at = System.currentTimeMillis(); Bot.tick(LocalDateTime.now()); Sync.round(); } catch (InterruptedException e) { return; } catch (RuntimeException e) { Brain.log("bots: crash " + android.util.Log.getStackTraceString(e)); } finally { w.release(); } plan(); BotLink l = on; if (l != null) l.fresh(); };
    private static void plan() {
        boolean busy = Bot.run() != null, awake = app.getSystemService(PowerManager.class).isInteractive(); long due = Bot.due(), now = System.currentTimeMillis(), wait = Sync.on() ? seen ? 4000 : busy ? 12_000 : awake || Sync.working ? 25_000 : 75_000 : 15 * 60_000; if (Sync.fast) wait = Math.min(wait, 1500);
        hand.removeCallbacks(beat); hand.postDelayed(beat, wait); long next = Sync.on() ? now + wait : 0; if (due > 0) next = next == 0 ? Math.max(due, now + 1000) : Math.min(next, Math.max(due, now + 1000)); AlarmManager a = app.getSystemService(AlarmManager.class); PendingIntent p = PendingIntent.getBroadcast(app, 41, new Intent(app, Wake.class).setAction("beat"), PendingIntent.FLAG_IMMUTABLE); if (next == 0) a.cancel(p); else if (!awake || due > 0 && next >= due) a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, p);
    }
    /** Android's clock, a restart, or a new version. */
    public static final class Wake extends BroadcastReceiver { @Override public void onReceive(Context c, Intent i) { open(c); run(c); PendingResult r = goAsync(); hand.post(() -> { try { if (System.currentTimeMillis() - at > 3000) beat.run(); } finally { r.finish(); } }); } }
    static void run(Context c) { open(c); if (!Sync.on()) return; try { c.startForegroundService(new Intent(c, BotLink.class)); } catch (RuntimeException e) { Brain.log("bots: Android did not let the link start: " + e); } }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int flags, int id) { open(this); on = this; getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("link", "Connected devices", NotificationManager.IMPORTANCE_MIN)); try { startForeground(9, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); } catch (RuntimeException e) { Brain.log("bots: link: " + e); stopSelf(); return START_NOT_STICKY; } if (!Sync.on()) { stopSelf(); return START_NOT_STICKY; } soon(0); return START_STICKY; }
    @Override public void onDestroy() { if (on == this) on = null; super.onDestroy(); }
    private String shown = "";
    private String words() { String s = ""; for (Sync.Device d : Sync.devices()) if (!d.here()) s += (s.isEmpty() ? "" : ", ") + d.name() + (d.on() ? " is on" : " is off"); return s.isEmpty() ? "Ready" : s; }
    private Notification notice() { shown = words(); return new Notification.Builder(this, "link").setSmallIcon(R.drawable.tile).setContentTitle("Your bots are connected").setContentText(shown).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(PendingIntent.getActivity(this, 42, new Intent(this, BotActivity.class), PendingIntent.FLAG_IMMUTABLE)).setColor(0xFF2F6BFF).build(); }
    private void fresh() { if (!Sync.on()) { main.post(this::stopSelf); return; } if (!words().equals(shown)) getSystemService(NotificationManager.class).notify(9, notice()); }

    private static final class Host implements Bot.Host {
        @Override public void log(String t) { Brain.log(t); } @Override public void changed() { main.post(() -> watch.forEach(Runnable::run)); } @Override public String device() { String n = Settings.Global.getString(app.getContentResolver(), Settings.Global.DEVICE_NAME); return n == null || n.isBlank() ? Build.MODEL : n; }
        @Override public boolean online() { ConnectivityManager m = app.getSystemService(ConnectivityManager.class); NetworkCapabilities c = m.getNetworkCapabilities(m.getActiveNetwork()); return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && (BuildConfig.DEBUG || c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)); }
        private SecretKey key() throws GeneralSecurityException, IOException { KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); if (k.getKey("halo bot", null) instanceof SecretKey s) return s; KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"); g.init(new KeyGenParameterSpec.Builder("halo bot", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); return g.generateKey(); }
        @Override public String lock(String t) { try { Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); return Base64.getEncoder().encodeToString(c.getIV()) + " " + Base64.getEncoder().encodeToString(c.doFinal(t.getBytes(StandardCharsets.UTF_8))); } catch (GeneralSecurityException | IOException e) { throw new IllegalStateException(e); } }
        @Override public String open(String t) { try { String[] p = t.trim().split(" "); Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.getDecoder().decode(p[0]))); return new String(c.doFinal(Base64.getDecoder().decode(p[1])), StandardCharsets.UTF_8); } catch (GeneralSecurityException | IOException | RuntimeException e) { Brain.log("bots: the sign-in can't be opened: " + e); return null; } }
        @Override public void forget() { try { new File(app.getFilesDir(), "tidy").createNewFile(); } catch (IOException e) { Brain.log("bots: " + e); } main.postDelayed(() -> RunService.tidy(app), 1500); }
        @Override public String read(String asset) { try { return Helper.read(app, asset); } catch (IOException e) { throw new IllegalStateException(e); } }
        @Override public boolean claude() { return new Store(app).connected(); }
        @Override public void begin() { try { RunService.bots(app); } catch (RuntimeException e) { Brain.log("bots: " + e); } } @Override public BotRun.Page page(BotRun r) throws InterruptedException { return RunService.of(app, r); } @Override public void over(BotRun r) { RunService s = RunService.on; if (s != null) s.free(r); }
        @Override public BotRun.Talk talk(String model, Bot b) throws BotRun.Problem {
            Store s = new Store(app); try { Helper.wake(app, s); String t = Helper.post(s, "/begin", new JSONObject().put("model", model.isEmpty() ? Helper.CAREFUL : model).put("effort", "medium").put("system", Helper.read(app, "bot.txt")).put("lane", "bot")).getString("task"); return new Mind(s, t); } catch (Helper.Problem e) { throw new BotRun.Problem(e.getMessage()); } catch (JSONException | IOException e) { throw new BotRun.Problem("Claude could not be started."); }
        }
        @Override public void tell(Bot b, String text, boolean needs) {
            if (seen) return; NotificationManager m = app.getSystemService(NotificationManager.class); NotificationChannel q = new NotificationChannel(needs ? "botask" : "bot", needs ? "Questions of your bots" : "Results of your bots", needs ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT); m.createNotificationChannel(q);
            m.notify(b.id.hashCode(), new Notification.Builder(app, needs ? "botask" : "bot").setSmallIcon(R.drawable.tile).setContentTitle(b.name() + (needs ? " needs you" : "")).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setColor(0xFF2F6BFF).setContentIntent(PendingIntent.getActivity(app, b.id.hashCode(), new Intent(app, BotActivity.class).putExtra("bot", b.id), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        }
    }
    private record Mind(Store s, String task) implements BotRun.Talk {
        @Override public BotRun.Said ask(String text, byte[] picture) throws BotRun.Problem {
            try { Object c = text; if (picture != null) c = new JSONArray().put(new JSONObject().put("type", "image").put("source", new JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(picture)))).put(new JSONObject().put("type", "text").put("text", text)); JSONObject r = Helper.post(s, "/step", new JSONObject().put("task", task).put("content", c).put("wait", 120)); JSONArray u = r.optJSONArray("used"); return new BotRun.Said(r.getString("text"), u == null ? 0 : u.optLong(0), u == null ? 0 : u.optLong(1), u == null ? 0 : u.optLong(2)); } catch (Helper.Problem e) { throw new BotRun.Problem(e.getMessage(), e.over); } catch (JSONException e) { throw new BotRun.Problem("Claude's answer was not understood."); }
        }
        private void send(String p) { new Thread(() -> { try { Helper.post(s, p, new JSONObject().put("task", task)); } catch (Helper.Problem | JSONException ignored) { } }).start(); } @Override public void cut() { send("/cut"); } @Override public void close() { send("/end"); }
    }
}
