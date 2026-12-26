package com.haloapps.pilot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.app.KeyguardManager;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;
import java.util.function.Consumer;

/** Hands-free: hears "Halo" in any app, until the user turns it off. It rests while the screen is off or locked, and during calls. */
public final class WakeService extends Service implements Ear.To {
    static volatile WakeService on;
    private static final String OFF = "off";
    private static final int OPEN_MS = 7000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Store store;
    private Ear ear;
    private TextToSpeech voice;
    private boolean canSpeak, clearOnly;
    private volatile long openUntil;
    private volatile Consumer<String> asked;
    private Runnable afterSpeech;
    private int spoken;
    private final Runnable close = this::shut;
    private final Runnable warm = this::keepWarm;
    private final BroadcastReceiver screen = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { rest(); } };

    static void turn(Context c, boolean is) {
        new Store(c).handsFree(is);
        if (is) c.startForegroundService(new Intent(c, WakeService.class)); else c.stopService(new Intent(c, WakeService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && OFF.equals(i.getAction())) { turnOff(); return START_NOT_STICKY; }
        if (ear != null) return START_STICKY;
        store = new Store(this);
        NotificationManager m = getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("ear", "Hands-free", NotificationManager.IMPORTANCE_LOW));
        PendingIntent off = PendingIntent.getService(this, 1, new Intent(this, WakeService.class).setAction(OFF), PendingIntent.FLAG_IMMUTABLE), open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "ear").setSmallIcon(R.drawable.tile).setContentTitle("Say “Halo” and what you want").setContentText("Speech stays on this phone. Only your command goes to Claude.").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.tile), "Turn off", off).build()).build();
        // After a restart of the phone Android only allows this once the app has been opened.
        try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); }
        catch (RuntimeException e) { Brain.log("not allowed to listen yet"); stopSelf(); return START_NOT_STICKY; }
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON); f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f, RECEIVER_NOT_EXPORTED);
        voice = new TextToSpeech(this, is -> main.post(() -> {
            canSpeak = is == TextToSpeech.SUCCESS && voice != null && voice.setLanguage(Locale.getDefault().getLanguage().equals("en") ? Locale.getDefault() : Locale.US) >= 0;
            if (canSpeak) { voice.setSpeechRate(1.15f); voice.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String u) { }
                @Override public void onDone(String u) { main.postDelayed(() -> spoke(u), 150); }
                @Override public void onError(String u) { main.post(() -> spoke(u)); }
            }); }
        }));
        ear = new Ear(this, this);
        ear.start();
        on = this;
        rest();
        keepWarm();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        on = null;
        main.removeCallbacksAndMessages(null);
        if (ear != null) { ear.off = true; unregisterReceiver(screen); }
        if (voice != null) { voice.shutdown(); voice = null; }
        super.onDestroy();
    }

    private void turnOff() {
        store = new Store(this);
        store.handsFree(false);
        if (PilotService.on != null) PilotService.on.stop();
        Brain.log("hands-free off");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void rest() {
        ear.asleep = !getSystemService(PowerManager.class).isInteractive() || getSystemService(KeyguardManager.class).isKeyguardLocked();
        if (ear.asleep) { openUntil = 0; asked = null; } else keepWarm();
        // The lock can fall away a moment after the screen comes on.
        if (ear.asleep && getSystemService(PowerManager.class).isInteractive()) main.postDelayed(this::rest, 1500);
    }

    /** Another part of the app needs the microphone. */
    void hold(boolean is) { if (ear != null) ear.held = is; }

    /** Keeps one Claude started ahead, so that a command never waits for that. */
    private void keepWarm() {
        main.removeCallbacks(warm);
        if (ear == null || ear.asleep) return;
        PilotService p = PilotService.on;
        if (p == null || !p.busy()) Brain.warm(this, store);
        if (p != null) new Thread(() -> p.hasApp("")).start();
        main.postDelayed(warm, 8 * 60_000);
    }

    // ---- What was heard. The ear has its own thread.

    // What counts is when the user started to speak, not when they were done.
    private volatile boolean inTime;
    @Override public void began() { inTime = open(); }
    private boolean welcome() { return inTime || open(); }

    @Override public void partly(String text, float loud) { main.post(() -> {
        PilotService p = PilotService.on;
        if (p == null || p.busy()) return;
        String w = Voice.wake(text);
        if (w == null && !welcome()) return;
        String t = w == null ? text : w;
        p.hearing(t.isEmpty() ? "Listening" : t, loud);
        if (welcome()) stay(OPEN_MS);
    }); }

    private boolean open() { return SystemClock.uptimeMillis() < openUntil; }

    @Override public boolean said(String text, boolean last) {
        // Short commands and answers go at once. A longer one waits a moment, in case the user is only thinking.
        String w = Voice.wake(text), t = w == null ? text : w;
        boolean now = last || asked != null && Voice.answer(t) != Voice.Say.UNCLEAR || Voice.stop(t) || (w != null || welcome()) && (t.isEmpty() || Voice.quick(t) != null && !Voice.quick(t).what().equals("open") || known(t)) || Voice.hello(text);
        if (now) main.post(() -> take(text));
        return now;
    }

    private boolean known(String t) { Voice.Quick q = Voice.quick(t); PilotService p = PilotService.on; return q != null && p != null && p.hasApp(q.name()); }

    private void take(String text) {
        PilotService p = PilotService.on;
        if (text.isBlank()) return;
        String w = Voice.wake(text), t = Voice.tidy(w == null ? text : w);
        Brain.log("ear: " + (w == null ? "\"" + text + "\"" : "Halo, \"" + w + "\"") + (welcome() ? " (open)" : ""));
        if (p == null) return;
        if (asked != null) { if (!t.isEmpty()) asked.accept(t); return; }
        if (p.busy()) {
            if (Voice.stop(t)) { p.stop(); say("Stopped", () -> { }); }
            else if (w != null && !w.isEmpty()) command(p, t);
            return;
        }
        if (w != null) { if (t.isEmpty()) listen("Listening", false); else command(p, t); return; }
        if (welcome()) { if (clearOnly ? Voice.command(t) : t.contains(" ") || Voice.quick(t) != null) command(p, t); else shut(); }
        else if (Voice.hello(text)) listen("Listening", true);
    }

    private void command(PilotService p, String t) {
        main.removeCallbacks(close);
        openUntil = 0;
        inTime = false;
        Voice.Quick q = Voice.quick(t);
        if (q != null) switch (q.what()) {
            case "off": turnOff(); return;
            case "stop": p.stop(); return;
            case "open": if (!p.hasApp(q.name())) break;
            default: p.quick(q); return;
        }
        p.start(t, true);
    }

    /** Listens for a command without the name. */
    void listen(String title, boolean onlyClear) {
        clearOnly = onlyClear;
        PilotService p = PilotService.on;
        if (p != null) p.hearing(title, 0);
        stay(OPEN_MS);
    }

    /** After a task: more can be asked without the name. The result stays in view for a moment. */
    void more() {
        clearOnly = false;
        stay(OPEN_MS + 1500);
        main.postDelayed(() -> { PilotService p = PilotService.on; if (open() && p != null && !p.busy()) p.anythingElse(); }, 1500);
    }

    private void stay(int ms) { openUntil = SystemClock.uptimeMillis() + ms; main.removeCallbacks(close); main.postDelayed(close, ms); }

    void shut() { openUntil = 0; main.removeCallbacks(close); PilotService p = PilotService.on; if (p != null) p.unhear(); }

    // ---- Speaking and asking

    /** Says it aloud if the user wants that, then goes on. The ear is closed meanwhile, so it does not hear the phone. */
    void say(String text, Runnable then) {
        if (!canSpeak || !store.speaks() || text.isBlank()) { then.run(); return; }
        String id = "u" + ++spoken;
        ear.mute = true;
        afterSpeech = then;
        voice.speak(text, TextToSpeech.QUEUE_FLUSH, null, id);
        // Should the voice never report back, the ear opens again anyway.
        main.postDelayed(() -> spoke(id), 3000 + text.length() * 110L);
    }

    private void spoke(String id) {
        if (!id.equals("u" + spoken) || afterSpeech == null) return;
        Runnable then = afterSpeech;
        afterSpeech = null;
        if (ear != null) ear.mute = false;
        then.run();
    }

    void quietNow() { if (voice != null) voice.stop(); spoke("u" + spoken); }

    /** The next words are an answer. */
    void ask(String aloud, Consumer<String> answer) { say(aloud, () -> { asked = answer; Brain.log("ear: waits for an answer"); }); }
    void answered() { asked = null; }

    @Override public void broken(String why) { main.post(() -> { Brain.log("ear: broken: " + why); PilotService p = PilotService.on; if (p != null) p.tell(why); turnOff(); }); }
}
