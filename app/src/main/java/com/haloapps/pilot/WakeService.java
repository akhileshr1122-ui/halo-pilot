package com.haloapps.pilot;

import android.app.KeyguardManager;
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
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Hands-free: hears "Halo" in any app, also with the phone locked, until the user turns it off.
 * After "Halo" it stays with the user until they touch the screen. During calls it rests.
 */
public final class WakeService extends Service implements Ear.To {
    static volatile WakeService on;
    private static final String OFF = "off";
    /** For this long after the last words, anything said is taken as meant for Halo; later only what sounds like a command. */
    private static final int FRESH = 9000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService side = Executors.newSingleThreadExecutor();
    private Store store;
    private Ear ear;
    private Speech speech;
    private PowerManager.WakeLock awake;
    private AudioManager audio;
    private volatile boolean session, media, locked;
    private volatile long talked;
    private volatile Consumer<String> asked;
    private volatile Consumer<Ear.Heard> pupil;
    private Runnable afterSpeech;
    private int spoken;
    private final Runnable warm = this::keepWarm, small = this::shrink, louder = this::unduck, watch = this::media;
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
        Voice.answersTo(store.phrase(), store.aliases());
        audio = getSystemService(AudioManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("ear", "Hands-free", NotificationManager.IMPORTANCE_LOW));
        // After a restart of the phone Android only allows this once the app has been opened.
        try { startForeground(1, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); }
        catch (RuntimeException e) { Brain.log("not allowed to listen yet"); stopSelf(); return START_NOT_STICKY; }
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON); f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f, RECEIVER_NOT_EXPORTED);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "halo:ear");
        awake.setReferenceCounted(false);
        speech = new Speech(this, store, u -> main.postDelayed(() -> spoke(u), 150));
        ear = new Ear(this, this);
        ear.way = store.way();
        if (store.volume() >= 0) rise();
        ear.start();
        on = this;
        rest();
        keepWarm();
        media();
        return START_STICKY;
    }

    /** Gets the large speech model, when it is not there yet. */
    void sharpen(boolean any) { Sharp.fetch(this, any, () -> { Ear e = ear; if (e != null) e.openSharp(); }); }

    private Notification notice() {
        PendingIntent off = PendingIntent.getService(this, 1, new Intent(this, WakeService.class).setAction(OFF), PendingIntent.FLAG_IMMUTABLE), open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "ear").setSmallIcon(R.drawable.tile).setContentTitle(sees() ? "Halo sees your screen" : "Say “" + store.calls() + "” and what you want").setContentText(sees() ? "Say “stop watching” or tap the small halo to end it." : "Speech stays on this phone. Only commands that need Claude are sent.").setContentIntent(open).setOngoing(true)
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.tile), "Turn off", off).build()).build();
    }
    /** After the wake-up phrase has changed. */
    void named() { getSystemService(NotificationManager.class).notify(1, notice()); }

    @Override public void onDestroy() {
        on = null;
        main.removeCallbacksAndMessages(null);
        if (ear != null) { rise(); ear.off = true; unregisterReceiver(screen); awake.release(); unduck(); speech.close(); }
        side.shutdown();
        far.shutdown();
        super.onDestroy();
    }

    private void turnOff() {
        new Store(this).handsFree(false);
        if (PilotService.on != null) PilotService.on.stop();
        Brain.log("hands-free off");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Fits the ear to the screen being on, off or locked. */
    void rest() {
        if (ear == null) return;
        boolean lit = getSystemService(PowerManager.class).isInteractive();
        locked = !lit || getSystemService(KeyguardManager.class).isKeyguardLocked();
        ear.asleep = locked && !store.whenLocked();
        if (ear.asleep) awake.release(); else awake.acquire();
        if (!lit && asked == null) end();
        if (!ear.asleep) keepWarm();
        // The lock can fall away a moment after the screen comes on.
        if (locked && lit) main.postDelayed(this::rest, 1500);
    }

    /** For the hearing check. */
    void way(Ear.Way w) { if (ear != null) ear.way = w; }
    boolean plays() { return ear != null && ear.music; }
    float takes() { return ear == null ? 0 : ear.takes; }
    String tells() { return ear == null ? "" : ear.tells; }

    /** Another part of the app needs the microphone. */
    void hold(boolean is) { if (ear != null) ear.held = is; }

    /** Keeps one Claude started ahead, so that a command never waits for that. */
    private void keepWarm() {
        main.removeCallbacks(warm);
        if (ear == null || ear.asleep) return;
        PilotService p = PilotService.on;
        if (p == null || !p.busy()) Brain.warm(this, store);
        side.execute(() -> Brain.names(this));
        if (p != null) side.execute(() -> p.hasApp(""));
        if (store.sharp() && !BuildConfig.DEBUG) sharpen(false);
        main.postDelayed(warm, 8 * 60_000);
    }

    // ---- The phone's own sound

    /** Pauses music while the user speaks to Halo: no filter is as good as silence. */
    private final AudioFocusRequest quiet = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
    /** Only turns it down while Halo says something. */
    private final AudioFocusRequest softer = focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
    private static AudioFocusRequest focus(int kind) { return new AudioFocusRequest.Builder(kind).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setOnAudioFocusChangeListener(x -> { }).build(); }
    private boolean ducked;
    private void media() { media = audio.isMusicActive() && !(ear != null && ear.speaking); if (ear != null) ear.music = media; main.postDelayed(watch, 300); }
    /** Turns music and videos down while the user is speaking to Halo. */
    private void duck() { if (!ducked && media) { ducked = audio.requestAudioFocus(quiet) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED; idle = 0; if (low >= 0) rise(); Brain.log("ear: music paused"); if (ear != null) ear.named(); } main.removeCallbacks(louder); main.postDelayed(louder, 4000); }
    private long doubted = -60_000;
    /** That may have been the name: two seconds of silence to find out, but not again and again in the same song. */
    private void perhaps() {
        if (ducked || !media || SystemClock.uptimeMillis() - doubted < 20_000) return;
        doubted = SystemClock.uptimeMillis();
        Brain.log("ear: was that the name?");
        duck();
        main.removeCallbacks(louder); main.postDelayed(louder, 2500);
    }
    private boolean doubts() { return SystemClock.uptimeMillis() - Math.max(doubted, dipped) < 9000; }

    /** Someone talks: the music goes down within a tenth of a second and comes back when they are done. */
    private volatile long dipped = -60_000;
    private int low = -1, idle;
    private long idleFrom, restUntil;
    private final Runnable rise = this::rise;
    /** Only the user's own voice turns anything down. People in a video, a song or the room never do. */
    @Override public void voice(java.util.function.Function<float[], Float> mine) {
        float[] me = store.voice();
        if (!store.dips() || me == null || ducked) return;
        float like = mine.apply(me);
        if (like >= .42f) main.post(this::dip); else if (low < 0) Brain.log("ear: a voice, not yours, " + Math.round(like * 100));
    }
    private void dip() {
        if (!store.dips() || ducked || ear == null || ear.speaking || pupil != null || !media && low < 0) return;
        long now = SystemClock.uptimeMillis();
        if (low < 0) {
            if (now < restUntil) return;
            int v = audio.getStreamVolume(AudioManager.STREAM_MUSIC), to = Math.max(audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) + 1, Math.round(v * .35f));
            if (to >= v) return;
            // People who only talk to each other should not have their music go up and down all the time.
            if (now - idleFrom > 60_000) { idleFrom = now; idle = 0; }
            if (++idle > 4) { restUntil = now + 45_000; idle = 0; Brain.log("ear: leaves the music alone for a while"); return; }
            store.volume(v); low = to;
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0); } catch (SecurityException e) { low = -1; store.volume(-1); return; }
            Brain.log("ear: a voice, music from " + v + " to " + to);
        }
        dipped = now;
        main.removeCallbacks(rise); main.postDelayed(rise, 1800);
    }
    private void rise() {
        main.removeCallbacks(rise);
        int v = store.volume();
        // Whoever changed the volume in between meant it.
        if (v >= 0 && (low < 0 || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == low)) try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); Brain.log("ear: music back to " + v); } catch (SecurityException ignored) { }
        store.volume(-1); low = -1;
    }
    private void unduck() { if (asked != null && ducked) { main.postDelayed(louder, 4000); return; } loud(); }
    private void loud() { main.removeCallbacks(louder); if (ducked) { audio.abandonAudioFocusRequest(quiet); ducked = false; } }

    // ---- What was heard. The ear has its own thread.

    /** The last things heard and what became of them. Only in memory, for the user to look at. */
    static final ArrayDeque<String[]> heard = new ArrayDeque<>();
    private static void remember(String text, String then) { synchronized (heard) { heard.addFirst(new String[] {Parse.clock(java.time.LocalTime.now()), text, then}); while (heard.size() > 50) heard.removeLast(); } Brain.log("ear: \"" + text + "\" -> " + then); }
    @Override public void note(String what) { remember(what, "Microphone"); }

    // What counts is when the user started to speak, not when they were done.
    private volatile boolean inTime, inFresh;
    /** What Halo was saying when this began. */
    private volatile String over = "";
    /** What Halo has said in the last seconds, and until when. A long piece of sound can begin before it and end after it. */
    private final ArrayDeque<Object[]> lately = new ArrayDeque<>();
    private volatile long since, called = -60_000;
    private String lately() { StringBuilder b = new StringBuilder(); synchronized (lately) { lately.removeIf(x -> SystemClock.uptimeMillis() - (long) x[1] > 20_000); for (Object[] x : lately) if ((long) x[1] > since) b.append(x[0]).append(". "); } return b.toString(); }
    private int tries;
    private float mine;
    @Override public void began() { tries = 0; mine = 0; since = SystemClock.uptimeMillis() - 700; over = ear.speaking ? saying : ""; inTime = session; inFresh = SystemClock.uptimeMillis() - talked < FRESH; }

    private String name(String text, boolean mine) { return Voice.wake(text, mine ? store.aliases() : java.util.Set.of()); }

    @Override public void partly(String text, float loud, boolean sound) {
        if (pupil != null || Voice.echo(text, saying)) return;
        String w = sound ? Voice.within(text) : name(text, false);
        boolean nearly = sound && media && w == null && Voice.nearly(text);
        // "Hello" in a video is not the user. Nothing is paused for it.
        if (media && (w != null || nearly) && !ducked) {
            float[] me = store.voice();
            if (me != null) {
                if (++tries % 8 == 1) mine = ear.mine(me);
                if (mine < (nearly ? .36f : .26f)) return;
            }
        }
        main.post(() -> {
            if (nearly) perhaps();
            PilotService p = PilotService.on;
            // Whoever says the name or stop while Halo speaks wants it to be quiet and listen.
            if (!saying.isEmpty() && (w != null || Voice.stop(text))) quietNow();
            if (w != null) duck();
            if (p == null || p.busy() || asked != null) return;
            // Talk with other people in the room neither shows nor keeps the ear open.
            if (w == null && (sound || !(session && (inFresh || sees())) || Voice.meant(text) != Voice.For.ME)) return;
            String t = w == null ? text : w;
            p.hearing(t.isEmpty() ? "Listening" : t, loud);
            if (session) talked = SystemClock.uptimeMillis();
        });
    }

    private static final String ASIDE = "Not for me, you were talking to someone";
    /** What to do with it: `text` is the command, or null with the reason in `why`. */
    private record Verdict(String text, boolean named, String why, boolean unsure) { Verdict(String text, boolean named, String why) { this(text, named, why, false); } }
    private static boolean sees() { PilotService p = PilotService.on; return p != null && p.live() != null; }

    private Verdict judge(Ear.Heard h) {
        float[] me = store.onlyMe() ? store.voice() : null;
        // 1 is the same voice; strangers are mostly below 0.4. Very short words say little about a voice.
        float like = me == null || h.voice().length == 0 ? 1 : Ear.like(me, h.voice());
        String sounds = me == null ? "" : " (" + Math.round(like * 100) + "% you)";
        boolean brief = h.seconds() < .9f, media = h.mixed();
        // The answer to a question may use its words, once it has been asked to the end.
        String own = asked != null ? "" : lately();
        if (own.isEmpty()) own = over.isEmpty() && media ? saying : over;
        // An answer must not share one word with the question Halo is just asking, or Halo could say yes to itself.
        if (Voice.echo(h.text(), own) || asked != null && Voice.shares(h.text(), own)) return new Verdict(null, false, "Halo's own voice");
        String w = media ? Voice.within(h.text()) : name(h.text(), like > .36f);
        if (w == null && media && doubts()) w = Voice.guess(h.text());
        // "So I told him, Halo, pause the music": the order counts, the talk around it does not.
        if (w == null && asked == null) w = Voice.amid(h.text());
        String t = w == null ? Voice.tidy(h.text()) : Voice.only(w);
        if (Later.ringing >= 0 && Voice.stop(t)) return new Verdict(t, true, "");
        PilotService p = PilotService.on;
        boolean busy = p != null && p.busy();
        if (!own.isEmpty() && asked == null && w == null && !Voice.stop(t) && (me == null || like < .35f)) return new Verdict(null, false, "Halo was speaking");
        if (asked != null && w == null && Voice.answer(t) == Voice.Say.UNCLEAR && Voice.meant(t) == Voice.For.OTHERS) return new Verdict(null, false, ASIDE);
        if (asked != null) return like < (media ? .05f : locked ? .25f : .12f) && !brief ? new Verdict(null, false, "Not your voice" + sounds) : new Verdict(t, w != null, "");
        if (busy) {
            if (Voice.stop(t)) return like < .15f ? new Verdict(null, false, "Not your voice" + sounds) : new Verdict(t, true, "");
            if (w == null && sees() && !media && me != null && like > .4f && Voice.steers(t)) return new Verdict(t, true, "");
            // "Halo" alone, and then the order.
            if (w == null) return SystemClock.uptimeMillis() - called < 9000 && like > .22f && (Voice.command(t) || Parse.act(t, LocalDateTime.now()) != null) ? new Verdict(t, true, "") : new Verdict(null, false, "Busy with a task");
        }
        if (w != null) {
            // Music mixes into the voice, so less is asked of it then. Locked, more is.
            if (!w.isEmpty() && like < (media ? .05f : locked ? .3f : .22f)) return new Verdict(null, true, "Not your voice" + sounds);
            return new Verdict(t, true, "");
        }
        // Only the name. Music changes how a voice sounds, so then it is enough to pause the music and listen: a song that says it costs a few seconds.
        if (Voice.hello(h.text()) && (media ? like > .07f : like > .3f)) return new Verdict("", media, "");
        if (!inTime) return new Verdict(null, false, "No “" + store.calls() + "”");
        if (like < (brief ? .3f : .4f)) return new Verdict(null, false, "Not your voice" + sounds);
        Voice.For to = Voice.meant(t);
        if (to == Voice.For.OTHERS && Later.ringing < 0 && !(PaintActivity.on != null && t.toLowerCase(java.util.Locale.ROOT).matches("(?:please )?(?:it|the|more|less|his|her|my|i (?:want|like)|make|put|paint|draw|change|add|turn|give|remove|as|like|with|without|in)\\b.*"))) return new Verdict(null, false, ASIDE);
        t = Voice.only(t);
        boolean clear = to == Voice.For.ME || PaintActivity.on != null && t.split(" ").length < 40 || FilmActivity.on != null && t.split(" ").length < 5;
        if (media && (me == null || !clear)) return new Verdict(null, false, "Music or video is playing: say “" + store.calls() + "” first");
        if (!clear && !inFresh) return new Verdict(null, false, "Not a command");
        // Not sure: Claude decides, and nothing shows until then.
        return new Verdict(t, false, "", !clear);
    }

    @Override public boolean said(Ear.Heard h, boolean last) {
        Consumer<Ear.Heard> u = pupil;
        if (u != null) { if (last) main.post(() -> u.accept(h)); return last; }
        Verdict v = judge(h);
        String text = h.text(), other = "";
        if (sharper(h, v)) {
            String s = h.again().get();
            if (!s.isEmpty()) {
                Verdict x = judge(h.with(s));
                if (x.text == null && "Halo's own voice".equals(x.why)) { v = x; text = s; }
                else if (v.text != null && !v.named && ASIDE.equals(x.why)) { v = x; text = s; }
                else if (x.text != null && !(x.text.isEmpty() && v.text != null && !v.text.isEmpty())) { other = v.text == null ? "" : v.text; v = x; text = s; }
                // It heard the order, but wrote the name in a way that is not known.
                else if (v.text != null && !v.text.isEmpty() && x.text == null && !ASIDE.equals(x.why)) { String t = v.named ? Voice.after(s) : Voice.tidy(s); if (t != null && !t.isEmpty()) { other = v.text; v = new Verdict(t, v.named, ""); text = s; } }
            }
        }
        // Short commands and answers go at once. A longer one waits a moment, in case the user is only thinking.
        if (!last) { if (v.text == null) return false; if (!(asked != null ? Voice.answer(v.text) != Voice.Say.UNCLEAR : v.text.isEmpty() || Voice.stop(v.text) || whole(v.text))) return false; }
        Verdict got = v; String words = text, small = other;
        main.post(() -> { second = small; take(words, got); });
        return true;
    }
    /** The last order as the small model heard it, when the large one heard it differently. */
    private String second = "";

    /** Whether it is worth hearing it once more with the large model: orders with names and words in them, and what may have been the name. */
    private boolean sharper(Ear.Heard h, Verdict v) {
        if (v.text == null) return ("Not a command".equals(v.why) || ASIDE.equals(v.why) && Voice.nearly(h.text()) || v.why.startsWith("No “")) && (inTime || Voice.nearly(String.join(" ", java.util.Arrays.copyOf(h.text().split(" "), Math.min(2, h.text().split(" ").length))))) && h.text().contains(" ");
        if (v.text.isEmpty() || Voice.stop(v.text) || asked != null && Voice.answer(v.text) != Voice.Say.UNCLEAR) return false;
        if (Voice.live(v.text) != null) return false;
        Voice.Quick q = Voice.quick(v.text);
        PilotService p = PilotService.on;
        if (q != null && (!q.what().equals("open") || p != null && p.hasApp(q.name()))) return false;
        Parse.Act a = Parse.act(v.text, LocalDateTime.now());
        return a == null || !java.util.Set.of("time", "date", "battery", "set", "volume", "media", "list", "cancel").contains(a.kind()) && !(a.kind().equals("tv") && !a.text().startsWith("watch:"));
    }

    /** Nothing can sensibly follow this. */
    private boolean whole(String t) {
        if (Voice.live(t) != null) return true;
        Voice.Quick q = Voice.quick(t);
        PilotService p = PilotService.on;
        Parse.Act a = Parse.act(t, LocalDateTime.now());
        if (a != null && a.kind().equals("tv")) return true;
        if (q != null) return !q.what().equals("open") || p != null && p.hasApp(q.name());
        return a != null && (java.util.Set.of("time", "date", "battery", "set", "volume", "media", "list", "cancel", "tv").contains(a.kind()) || a.kind().equals("timer") && a.number() > 0);
    }

    private void take(String text, Verdict v) {
        if (v.text == null) { remember(text, v.why); return; }
        remember(text, asked != null ? "Answer" : v.text.isEmpty() ? "Listening" : "Doing it");
        if (!saying.isEmpty()) quietNow();
        talked = SystemClock.uptimeMillis();
        if (Later.ringing >= 0 && Voice.stop(v.text)) { Later.hush(this); say("Stopped", () -> { }); return; }
        PilotService p = PilotService.on;
        if (asked != null) {
            if (v.text.isEmpty()) return;
            // "Halo" and a whole new command: the question is dropped, which means no.
            boolean fresh = v.named && Voice.answer(v.text) == Voice.Say.UNCLEAR && (Voice.command(v.text) || Voice.quick(v.text) != null || Parse.act(v.text, LocalDateTime.now()) != null);
            if (!fresh) { asked.accept(v.text); return; }
            Brain.log("drops the question");
            answered();
            if (p != null) { if (p.busy()) p.stop(); p.unask(); }
            command(v.text, false);
            return;
        }
        if (p != null && p.busy() && !v.text.isEmpty() && !Voice.stop(v.text)) {
            // "No, the blue one": the work goes on with it. What the phone does by itself, or a new task that needs no thinking, comes in its place.
            if (Voice.quick(v.text) == null && Parse.act(v.text, LocalDateTime.now()) == null && Voice.live(v.text) == null) { p.steer(v.text); return; }
            if (Voice.live(v.text) == null) p.stop();
        }
        if (p != null && p.busy() && Voice.stop(v.text)) { p.stop(); say("Stopped", this::more); return; }
        if (v.text.isEmpty()) called = talked;
        if (v.text.isEmpty() && v.named && media) duck();
        if (v.text.isEmpty()) { if (v.named || !session) listen("Listening"); if (!v.named) talked = 0; return; }
        command(v.text, v.unsure);
    }

    private void command(String t, boolean unsure) {
        PilotService p = PilotService.on;
        main.removeCallbacks(small);
        Voice.Quick q = Voice.quick(t);
        Boolean view = Voice.live(t);
        if (view != null) {
            if (p == null) { say("Phone control is off. Turn on " + App.NAME + " in Accessibility.", this::more); return; }
            if (view) unlocked(() -> { boolean was = sees(); p.goLive(false); named(); say(was ? "I still see your screen" : "I see your screen. Just talk to me.", this::more); });
            else { boolean was = sees(); p.endLive("by voice"); say(was ? "I stopped looking" : "I'm not looking at your screen", () -> { }); }
            return;
        }
        if (q != null && q.what().equals("off")) { turnOff(); return; }
        if (q != null && q.what().equals("stop")) { if (RunService.on != null) RunService.on.quit(); if (p != null) p.stop(); end(); return; }
        FilmActivity film = FilmActivity.on;
        if (film != null && film.said(t)) { loud(); if (p != null) p.unhear(); return; }
        PaintActivity paints = PaintActivity.on;
        if (paints != null && paints.said(t)) { session = true; if (p != null) p.unhear(); return; }
        String low = Voice.tidy(t).toLowerCase(java.util.Locale.ROOT);
        RunService runs = RunService.on; if (runs != null && low.matches("(?:stop|cancel|end) (?:the |that |this |my )?(?:routine|orders?)")) { runs.quit(); say("I stopped it", this::more); return; }
        Routines.One routine = q == null ? Routines.asked(this, low) : null; if (routine != null) { RunService.start(this, routine.name()); say("I'm on it. You'll hear from me", this::more); return; }
        if (Work.on != null && low.matches("(?:stop|cancel|end) (?:the |that |this |my )?(?:job|work|working|project|coding|document)")) { Work.stop(this); say("I stopped the job", this::more); return; }
        if (Work.on != null && low.matches("(?:how is|how's|how far is|what about|status of|check) (?:the |that |my )?(?:job|work|project|code|coding|document|pdf)(?: going| doing| coming along)?")) { reply(new Device.Reply(Work.on.tell())); return; }
        Parse.Act a = Parse.act(t, LocalDateTime.now());
        // "Open Netflix on the TV" is not an app of this phone.
        if (a != null && (a.kind().equals("tv") || a.kind().equals("doc"))) q = null; else if (q != null) a = null;
        // In front of the easel, everything that is not clearly meant for something else is about the painting.
        if (paints != null && q == null && (a == null && !low.matches("(?:open|call|text|send|message|search|google|look up|remind|play|go to|what|who|when|where|how|why|is|are|do|does|can|tell me)\\b.*") || a != null && a.kind().equals("paint") && !a.name().isEmpty())) { session = true; if (p != null) p.unhear(); paints.wish(a == null ? low : a.name()); return; }
        if (a != null) { act(t, a); return; }
        if (p == null) { say("Phone control is off. Turn on " + App.NAME + " in Accessibility.", this::more); return; }
        if (q != null && (!q.what().equals("open") || p.hasApp(q.name()))) { Voice.Quick does = q; unlocked(() -> p.quick(does)); return; }
        p.start(t, true, locked || Voice.question(t) && !sees(), unsure);
    }

    /** Things the phone does by itself, without Claude. */
    private void act(String t, Parse.Act a) {
        PilotService p = PilotService.on;
        long at = SystemClock.uptimeMillis();
        if (a.kind().equals("paint")) { unlocked(() -> {
            // "This photo", with a gallery in front, is the one on the screen.
            if (p != null && t.toLowerCase(java.util.Locale.ROOT).matches(".*\\b(?:this|the|that|my) (?:photo|picture|pic|image|selfie)\\b.*") && p.gallery()) { p.paint(a.name()); session = true; talked = SystemClock.uptimeMillis(); return; }
            Brain.log("paints"); (p == null ? this : p).startActivity(new Intent(this, PaintActivity.class).putExtra("idea", a.name()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); session = true; talked = SystemClock.uptimeMillis(); main.removeCallbacks(small); if (p != null) p.unhear(); }); return; }
        if (a.kind().equals("play")) { play(t, a); return; }
        if (a.kind().equals("tv")) { tv(a); return; }
        if (a.kind().equals("wake")) {
            String no = Voice.unfit(a.text());
            if (no == null) { store.phrase(a.text()); named(); Brain.log("wake: " + store.calls()); }
            reply(new Device.Reply(no == null ? "Okay. From now on, say " + store.calls() + "." : no));
            return;
        }
        if (a.kind().equals("film")) { film(t, a); return; }
        if (a.kind().equals("browser")) { unlocked(() -> { (p == null ? this : p).startActivity(new Intent(this, BrowserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); more(); }); return; }
        // The music goes on first; else it would come back by itself after a pause.
        if (a.kind().equals("media") || a.kind().equals("volume")) { loud(); if (low >= 0) rise(); }
        if (a.kind().equals("set") && !a.name().equals("torch")) {
            if (p == null) { say("Phone control is off, so I can't switch that.", this::more); return; }
            unlocked(() -> side.execute(() -> { String s = new Tiles(p).set(a.name(), a.number() == 1); main.post(() -> reply(new Device.Reply(s))); }));
            return;
        }
        side.execute(() -> {
            Device.Reply r;
            if (a.kind().equals("media")) SystemClock.sleep(400);
            try { r = new Device(this).run(a); } catch (RuntimeException e) { android.util.Log.e("halo", "device", e); r = new Device.Reply("That did not work."); }
            Device.Reply x = r;
            Brain.log("device: " + a.kind() + (x == null ? "" : ": " + x.say()) + " after " + (SystemClock.uptimeMillis() - at) + " ms");
            // What can be heard or seen anyway is not said aloud.
            if (x != null && !x.ask() && java.util.Set.of("media", "volume").contains(a.kind())) { main.post(() -> { if (p != null) p.brief(x.say()); more(); }); return; }
            main.post(() -> { if (x != null) reply(x); else if (p != null) p.start(t, true, locked); });
        });
    }

    /** A film from the user's TV service, on this phone. What is not there goes on to Claude. */
    private void film(String t, Parse.Act a) {
        PilotService p = PilotService.on;
        if (!Films.signedIn(this) && !t.toLowerCase(java.util.Locale.ROOT).matches(".*\\b(?:movie|film|episode|halo ?tv)\\b.*") && p != null) { p.start(t, true, locked); return; }
        String[] also = also(a.text());
        if (p != null) p.brief("Looking for " + a.text().substring(6).split("\\|", -1)[0]);
        far.execute(() -> {
            String[] x = Brain.title(this, store, a.text(), also).substring(6).split("\\|", -1);
            Films.Found f = Films.find(this, x[0], x[1].isEmpty() ? 0 : Integer.parseInt(x[1]), x[2].isEmpty() ? 0 : Integer.parseInt(x[2]));
            main.post(() -> {
                if (f.film == null) { if (p != null) p.tell(f.why); say(f.why, this::more); return; }
                unlocked(() -> { if (p != null) p.unhear(); (p == null ? this : p).startActivity(FilmActivity.of(this, f.film)); end(); });
            });
        });
    }

    private final ExecutorService far = Executors.newSingleThreadExecutor();
    /** The TV, over the home Wi-Fi. Works while the phone is locked. */
    private void tv(Parse.Act a) {
        String[] also = also(a.text());
        // A new order ends an older one that is still trying.
        int mine = ++Tv.turn;
        far.execute(() -> {
            if (mine != Tv.turn) return;
            Tv.Said r = Tv.send(this, a.text().startsWith("watch:") ? Brain.title(this, store, a.text(), also) : a.text(), (int) a.number(), a.name(), x -> main.post(() -> { PilotService p = PilotService.on; if (mine != Tv.turn) return; if (p != null) p.brief(x); say(x, () -> { }); }));
            if (mine == Tv.turn) told(r); else Brain.log("tv: dropped for a newer order");
        });
    }
    /** The title as the small model heard it. */
    private String[] also(String watch) {
        Parse.Act b = second.isEmpty() || !watch.startsWith("watch:") ? null : Parse.act(second, LocalDateTime.now());
        String t = b == null || !b.text().startsWith("watch:") ? "" : b.text().substring(6).split("\\|", -1)[0];
        return t.isEmpty() || watch.startsWith("watch:" + t + "|") ? new String[0] : new String[] {t};
    }
    private void told(Tv.Said r) {
        main.post(() -> {
            PilotService p = PilotService.on;
            Brain.log("tv says: " + r.text);
            // The TV has it open; from there on Claude looks at its picture and presses the buttons.
            if (!r.more.isEmpty() && p != null && store.connected()) { p.start(r.more, true, true); return; }
            if (r.code) { reply(new Device.Reply(r.text, true, false, "", "", s -> { told(Tv.code(this, s)); return null; })); return; }
            // What the TV does can be seen there; only trouble is said aloud.
            if (p != null) { if (r.good) p.brief(r.text); else p.tell(r.text); }
            if (r.good && !r.text.startsWith("I found") && !r.text.contains("connected")) more(); else say(r.text, this::more);
        });
    }

    /** Music by name: the music app is asked directly, which takes a second or two and no taps. Only when nothing plays then does Claude do it by hand. */
    private void play(String t, Parse.Act a) {
        PilotService p = PilotService.on;
        loud();
        unlocked(() -> side.execute(() -> {
            long at = SystemClock.uptimeMillis();
            boolean asked = new Device(this).play(a.name(), a.text()), plays = false;
            for (int i = 0; asked && i < 40 && !plays; i++) { SystemClock.sleep(250); plays = i > 3 && audio.isMusicActive(); }
            Brain.log("play: " + a.text() + ": " + (plays ? "plays" : asked ? "silent" : "no app") + " after " + (SystemClock.uptimeMillis() - at) + " ms");
            boolean good = plays;
            main.post(() -> { if (good) { if (p != null) p.brief("Playing " + a.text()); more(); } else if (p != null) p.start(t, true, false); else say("Phone control is off, so I can't do that.", this::more); });
        }));
    }

    private void reply(Device.Reply r) {
        PilotService p = PilotService.on;
        if (r == null) return;
        if (!r.ask()) { if (p != null) p.brief(r.say()); say(r.say(), this::more); return; }
        Consumer<String> got = said -> { answered(); if (p != null) p.unask(); if (said == null) { say("Okay, I won't", this::more); return; } side.execute(() -> { Device.Reply n; try { n = r.next().apply(said); } catch (RuntimeException e) { n = new Device.Reply("That did not work."); } Device.Reply x = n; main.post(() -> reply(x)); }); };
        if (p != null) p.ask(r.yes() ? new Pill.Sheet(r.title(), "Say yes or no, or tap", r.body(), r.title().startsWith("Call") ? "Call" : "Send", true) : new Pill.Sheet(r.say(), "", "", "", false), got);
        ask(r.say(), said -> {
            if (!r.yes()) { if (Voice.answer(said) == Voice.Say.NO) got.accept(null); else got.accept(said); return; }
            switch (Voice.answer(said)) { case YES -> got.accept(""); case NO -> got.accept(null); case CHANGE -> got.accept(said); default -> remember(said, "Not a yes or no"); }
        });
        // Nobody answers for a long time: then nothing happens.
        Consumer<String> mine = asked;
        main.postDelayed(() -> { if (asked == mine && mine != null) { answered(); if (p != null) p.unask(); remember("(no answer)", "Did nothing"); } }, 45_000);
    }

    private int waits;
    /** Runs it now, or as soon as the user has unlocked the phone. */
    private void unlocked(Runnable then) {
        KeyguardManager k = getSystemService(KeyguardManager.class);
        if (!k.isKeyguardLocked() && getSystemService(PowerManager.class).isInteractive()) { then.run(); return; }
        askUnlock(this);
        int mine = ++waits;
        if (k.isDeviceLocked()) { PilotService p = PilotService.on; if (p != null) p.hearing("Unlock to carry on", 0); say("Unlock your phone and I'll carry on", () -> { }); }
        long until = SystemClock.uptimeMillis() + 60_000;
        main.postDelayed(new Runnable() { @Override public void run() { if (mine != waits) return; if (!k.isKeyguardLocked()) { rest(); main.postDelayed(then, 400); } else if (SystemClock.uptimeMillis() < until) main.postDelayed(this, 300); } }, 300);
    }
    static void askUnlock(Context c) { Brain.log("asks to unlock"); c.startActivity(new Intent(c, UnlockActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)); }

    // ---- Staying with the user

    private void listen(String title) { session = true; talked = SystemClock.uptimeMillis(); PilotService p = PilotService.on; if (p != null) p.hearing(title, 0); main.removeCallbacks(small); main.postDelayed(small, FRESH); }

    /** After a task: more can be asked without the name, until the user touches the screen. */
    void more() {
        session = true;
        talked = SystemClock.uptimeMillis();
        main.removeCallbacks(small);
        main.postDelayed(() -> { PilotService p = PilotService.on; if (session && p != null && !p.busy() && asked == null) { if (sees()) p.orb(); else p.anythingElse(); } }, 1600);
        main.postDelayed(small, FRESH);
    }

    /** Still there, but out of the way. With the phone locked it is over: then every command needs the name. */
    private void shrink() { PilotService p = PilotService.on; if (locked) { end(); return; } if (session && p != null && !p.busy()) p.orb(); }

    boolean speaks() { return speech != null && speech.ready() && store.speaks(); }

    /** The live view is on: the name is not needed until it ends. */
    void stay() { session = true; named(); }

    void end() { if (sees() && !locked) { main.removeCallbacks(small); PilotService v = PilotService.on; v.orb(); return; } if (session) Brain.log("ear: needs the name again"); session = false; main.removeCallbacks(small); PilotService p = PilotService.on; if (p != null) p.unhear(); }

    // ---- Speaking and asking

    /** What Halo is saying right now, so that it does not listen to itself. */
    private volatile String saying = "";
    private Runnable forget = () -> saying = "";

    /** Says it aloud if the user wants that, then goes on. The ear stays open: the user can speak in between. */
    void say(String text, Runnable then) {
        if (!speech.ready() || !store.speaks() || text.isBlank()) { then.run(); return; }
        String id = "u" + ++spoken;
        main.removeCallbacks(forget);
        boolean music = audio.isMusicActive();
        saying = text;
        // Until it is known when it ends, it never does.
        synchronized (lately) { lately.add(new Object[] {text, SystemClock.uptimeMillis() + 3000 + text.length() * 90L, id}); while (lately.size() > 8) lately.poll(); }
        ear.speaking = true;
        if (music && !ducked) audio.requestAudioFocus(softer);
        afterSpeech = then;
        speech.say(text, id);
        // Should the voice never report back, the ear opens again anyway.
        main.postDelayed(() -> spoke(id), 3000 + text.length() * 110L);
    }

    private void spoke(String id) {
        if (!id.equals("u" + spoken) || afterSpeech == null) return;
        Runnable then = afterSpeech;
        afterSpeech = null;
        synchronized (lately) { for (Object[] x : lately) if (id.equals(x[2])) x[1] = Math.min((long) x[1], SystemClock.uptimeMillis() + 300); }
        if (ear != null) ear.speaking = false;
        audio.abandonAudioFocusRequest(softer);
        // Its last words are still on their way through the ear.
        main.postDelayed(forget, 1500);
        then.run();
    }

    void quietNow() { if (speech != null) speech.hush(); spoke("u" + spoken); }
    boolean loudNow() { return audio.isMusicActive(); }
    void remind(String text) { main.post(() -> say(text, () -> { })); }
    void newVoice() { speech.close(); speech = new Speech(this, store, u -> main.postDelayed(() -> spoke(u), 150)); }

    /** The next words are an answer. */
    void ask(String aloud, Consumer<String> answer) { main.removeCallbacks(small); asked = answer; say(aloud, () -> Brain.log("ear: waits for an answer")); }
    void answered() { asked = null; }

    /** Everything heard goes to the voice lesson. */
    void teach(Consumer<Ear.Heard> to) { pupil = to; }

    @Override public void broken(String why) { main.post(() -> { Brain.log("ear: broken: " + why); PilotService p = PilotService.on; if (p != null) p.tell(why); turnOff(); }); }
}
