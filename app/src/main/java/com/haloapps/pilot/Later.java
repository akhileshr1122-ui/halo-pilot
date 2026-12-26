package com.haloapps.pilot;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Alarms, timers and reminders. They ring without internet, with the phone locked, and after a restart. */
public final class Later extends BroadcastReceiver {
    record One(int id, String kind, String text, long at) { }

    private static final String RING = "ring", STOP = "stop", SNOOZE = "snooze";
    /** What is ringing now, so that "stop" can end it. */
    static volatile int ringing = -1;

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("later", Context.MODE_PRIVATE); }

    static synchronized List<One> all(Context c) {
        List<One> l = new ArrayList<>();
        try { JSONArray a = new JSONArray(p(c).getString("all", "[]")); for (int i = 0; i < a.length(); i++) { JSONObject o = a.getJSONObject(i); l.add(new One(o.getInt("id"), o.getString("kind"), o.getString("text"), o.getLong("at"))); } }
        catch (JSONException e) { android.util.Log.e("halo", "alarms unreadable", e); }
        l.sort((x, y) -> Long.compare(x.at, y.at));
        return l;
    }

    private static synchronized void keep(Context c, List<One> l) {
        JSONArray a = new JSONArray();
        try { for (One o : l) a.put(new JSONObject().put("id", o.id).put("kind", o.kind).put("text", o.text).put("at", o.at)); } catch (JSONException e) { throw new IllegalStateException(e); }
        p(c).edit().putString("all", a.toString()).commit();
    }

    static long ms(LocalDateTime t) { return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); }
    static LocalDateTime time(long ms) { return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()); }

    static void add(Context c, String kind, String text, long at) {
        int id = p(c).getInt("next", 100);
        p(c).edit().putInt("next", id + 1).commit();
        One o = new One(id, kind, text, at);
        List<One> l = all(c);
        l.add(o);
        keep(c, l);
        set(c, o);
    }

    private static PendingIntent does(Context c, String what, int id) { return PendingIntent.getBroadcast(c, id, new Intent(c, Later.class).setAction(what + "." + id).putExtra("what", what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT); }

    private static void set(Context c, One o) {
        PendingIntent show = PendingIntent.getActivity(c, 3, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(AlarmManager.class).setAlarmClock(new AlarmManager.AlarmClockInfo(o.at, show), does(c, RING, o.id));
        Brain.log("later: " + o.kind + " \"" + o.text + "\" in " + (o.at - System.currentTimeMillis()) / 1000 + " s");
    }

    static void drop(Context c, One o) {
        List<One> l = all(c);
        l.removeIf(x -> x.id == o.id);
        keep(c, l);
        c.getSystemService(AlarmManager.class).cancel(does(c, RING, o.id));
    }

    /** Ends what rings now. False when nothing does. */
    static boolean hush(Context c) {
        int id = ringing;
        if (id < 0) return false;
        ringing = -1;
        c.getSystemService(NotificationManager.class).cancel(id);
        Brain.log("later: hushed");
        return true;
    }

    @Override public void onReceive(Context c, Intent i) {
        String what = i.getStringExtra("what");
        if (what == null) {
            // The phone was restarted or its clock was changed: Android has forgotten the alarms, this list has not.
            long now = System.currentTimeMillis();
            for (One o : all(c)) set(c, o.at > now ? o : new One(o.id, o.kind, o.text, now + 2000));
            return;
        }
        int id = i.getIntExtra("id", -1);
        if (what.equals(STOP) || what.equals(SNOOZE)) {
            hush(c);
            if (what.equals(SNOOZE)) add(c, "alarm", i.getStringExtra("text") == null ? "" : i.getStringExtra("text"), System.currentTimeMillis() + 9 * 60_000);
            return;
        }
        One o = all(c).stream().filter(x -> x.id == id).findFirst().orElse(null);
        if (o == null) return;
        drop(c, o);
        ring(c, o);
    }

    static String name(One o) { return switch (o.kind) { case "timer" -> "Timer is done"; case "alarm" -> "Alarm"; default -> o.text.isEmpty() ? "Reminder" : Character.toUpperCase(o.text.charAt(0)) + o.text.substring(1); }; }

    private static void ring(Context c, One o) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        boolean soft = o.kind.equals("remind");
        AudioAttributes loud = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        NotificationChannel a = new NotificationChannel("alarm", "Alarms and timers", NotificationManager.IMPORTANCE_HIGH);
        a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), loud); a.enableVibration(true); a.setBypassDnd(true); a.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationChannel r = new NotificationChannel("remind", "Reminders", NotificationManager.IMPORTANCE_HIGH);
        r.enableVibration(true);
        m.createNotificationChannel(a); m.createNotificationChannel(r);
        PendingIntent open = PendingIntent.getActivity(c, 3, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(c, soft ? "remind" : "alarm").setSmallIcon(R.drawable.tile).setContentTitle(name(o)).setContentText(soft ? "Reminder" : "Say “stop” or tap Stop").setCategory(soft ? Notification.CATEGORY_REMINDER : Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open).setDeleteIntent(does(c, STOP, o.id)).setAutoCancel(true).setColor(0xFF2347F5);
        if (!soft) b.addAction(new Notification.Action.Builder(null, "Stop", does(c, STOP, o.id)).build()).setFullScreenIntent(open, true).setTimeoutAfter(10 * 60_000);
        if (o.kind.equals("alarm")) b.addAction(new Notification.Action.Builder(null, "Snooze 9 minutes", does(c, SNOOZE, o.id)).build());
        Notification n = b.build();
        if (!soft) { n.flags |= Notification.FLAG_INSISTENT; ringing = o.id; }
        m.notify(o.id, n);
        Brain.log("later: rings: " + name(o));
        WakeService w = WakeService.on;
        if (soft && w != null) w.remind("Reminder: " + name(o));
    }
}
