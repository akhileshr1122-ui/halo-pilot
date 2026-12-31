package com.haloapps.pilot;

import android.Manifest;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.view.KeyEvent;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Does what Parse understood. No internet needed, and most of it works while the phone is locked. */
final class Device {
    static final String[] ASKS = {Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR, Manifest.permission.CAMERA};

    /** `ask`: a question to put to the user; `next` gets the answer. `yes`: it is a yes-or-no question. */
    record Reply(String say, boolean ask, boolean yes, String title, String body, java.util.function.Function<String, Reply> next) {
        Reply(String say) { this(say, false, false, "", "", null); }
    }

    private final Context c;
    Device(Context c) { this.c = c; }

    private boolean may(String p) { return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
    private static Reply need(String what) { return new Reply("I may not use " + what + " yet. Open " + App.NAME + ", then Settings, and tap Allow."); }

    /** Null when Claude or the screen is needed after all. Not on the main thread. */
    Reply run(Parse.Act a) {
        LocalDateTime now = LocalDateTime.now();
        switch (a.kind()) {
            case "math": return new Reply(a.text());
            case "time": return new Reply("It's " + Parse.clock(now.toLocalTime()));
            case "date": return new Reply("It's " + now.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.ENGLISH)));
            case "battery": { BatteryManager b = c.getSystemService(BatteryManager.class); return new Reply("Your battery is at " + b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent" + (b.isCharging() ? " and charging" : "")); }
            case "timer":
                if (a.number() <= 0) return new Reply("For how long?", true, false, "", "", s -> { long n = Parse.length(s); return n > 0 ? timer(n) : new Reply("I did not get the time. Say it like: timer for ten minutes."); });
                return timer(Math.round(a.number()));
            case "alarm": return a.at() == null ? new Reply("For what time?", true, false, "", "", s -> { Parse.When w = Parse.when(s, LocalDateTime.now(), true); return w == null ? new Reply("I did not get the time. Say it like: alarm for seven AM.") : alarm(w.at()); }) : alarm(a.at());
            case "remind":
                if (a.text().isEmpty()) return new Reply("What should I remind you of?", true, false, "", "", s -> run(Parse.act("remind me to " + s, LocalDateTime.now())));
                return a.at() == null ? new Reply("When should I remind you?", true, false, "", "", s -> { Parse.When w = Parse.when(s, LocalDateTime.now(), false); return w == null ? new Reply("I did not get the time, so I set nothing.") : remind(a.text(), w.at()); }) : remind(a.text(), a.at());
            case "event":
                if (!may(Manifest.permission.WRITE_CALENDAR)) return need("your calendar");
                return a.at() == null ? new Reply("On which day and time?", true, false, "", "", s -> { Parse.When w = Parse.when(s, LocalDateTime.now(), false); return w == null ? new Reply("I did not get the day, so I added nothing.") : event(a.text(), w.at(), !w.exact()); }) : event(a.text(), a.at(), a.number() == 1);
            case "list": return list(a.name());
            case "cancel": return cancel(a.name(), a.text().equals("all"));
            case "doc": {
                String[] x = a.text().split("\\|", -1);
                return new Reply(Work.document(c, a.name(), List.of(x[0]), (int) a.number(), "", x[1], "").say);
            }
            case "volume": return volume(a);
            case "media": return media(a.name());
            case "call": return call(a.name());
            case "text": return text(a.text());
            case "set": return a.name().equals("torch") ? torch(a.number() == 1) : null;
            default: return null;
        }
    }

    private Reply timer(long s) { if (s > 86400) return new Reply("A timer can be 24 hours at most. Ask for an alarm or a reminder instead."); Later.add(c, "timer", Parse.length(s), System.currentTimeMillis() + s * 1000); return new Reply("Timer set for " + Parse.length(s)); }
    private static String when(LocalDateTime t) { return Parse.clock(t.toLocalTime()) + " " + Parse.day(t.toLocalDate(), LocalDate.now()); }
    private Reply alarm(LocalDateTime t) { Later.add(c, "alarm", "", Later.ms(t)); return new Reply("Alarm set for " + when(t)); }
    private Reply remind(String what, LocalDateTime t) { Later.add(c, "remind", what, Later.ms(t)); return new Reply("I'll remind you to " + what + " at " + when(t)); }

    private Reply event(String what, LocalDateTime t, boolean day) {
        long id = -1;
        String[] cols = {CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY};
        try (Cursor q = c.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, cols, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=" + CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR + " AND " + CalendarContract.Calendars.VISIBLE + "=1", null, CalendarContract.Calendars.IS_PRIMARY + " DESC")) { if (q != null && q.moveToFirst()) id = q.getLong(0); }
        if (id < 0) return new Reply("There is no calendar on this phone that I can write to.");
        String name = what.isEmpty() ? "Event" : Character.toUpperCase(what.charAt(0)) + what.substring(1);
        ContentValues v = new ContentValues();
        long at = day ? t.toLocalDate().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() : Later.ms(t);
        v.put(CalendarContract.Events.CALENDAR_ID, id); v.put(CalendarContract.Events.TITLE, name); v.put(CalendarContract.Events.DTSTART, at); v.put(CalendarContract.Events.DTEND, at + (day ? 86_400_000L : 3_600_000L));
        v.put(CalendarContract.Events.EVENT_TIMEZONE, day ? "UTC" : java.util.TimeZone.getDefault().getID()); v.put(CalendarContract.Events.ALL_DAY, day ? 1 : 0);
        Uri u = c.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, v);
        if (u == null) return new Reply("The calendar did not take it.");
        ContentValues r = new ContentValues();
        r.put(CalendarContract.Reminders.EVENT_ID, ContentUris.parseId(u)); r.put(CalendarContract.Reminders.MINUTES, 30); r.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
        c.getContentResolver().insert(CalendarContract.Reminders.CONTENT_URI, r);
        Brain.log("calendar: " + name + " " + t + (day ? " all day" : ""));
        return new Reply(name + " is in your calendar " + (day ? Parse.day(t.toLocalDate(), LocalDate.now()) : "for " + when(t)));
    }

    private static String word(String kind, int n) { return (kind.equals("remind") ? "reminder" : kind) + (n == 1 ? "" : "s"); }
    private static String tell(Later.One o) { return o.kind().equals("timer") ? Parse.length(Math.max(1, (o.at() - System.currentTimeMillis()) / 1000)) + " left" : (o.kind().equals("remind") ? o.text() + ", " : "") + when(Later.time(o.at())); }
    private Reply list(String kind) {
        List<Later.One> l = new ArrayList<>();
        for (Later.One o : Later.all(c)) if (o.kind().equals(kind)) l.add(o);
        if (l.isEmpty()) return new Reply("You have no " + word(kind, 2) + " set here");
        StringBuilder b = new StringBuilder("You have " + l.size() + " " + word(kind, l.size()) + ": ");
        for (int i = 0; i < Math.min(5, l.size()); i++) b.append(i > 0 ? "; " : "").append(tell(l.get(i)));
        return new Reply(b.toString());
    }
    private Reply cancel(String kind, boolean all) {
        if (Later.hush(c)) return new Reply("Stopped");
        List<Later.One> l = new ArrayList<>();
        for (Later.One o : Later.all(c)) if (o.kind().equals(kind)) l.add(o);
        if (l.isEmpty()) return new Reply("You have no " + word(kind, 2) + " set here");
        if (l.size() > 1 && !all) l = l.subList(0, 1);
        for (Later.One o : l) Later.drop(c, o);
        return new Reply(l.size() == 1 ? "Cancelled your " + word(kind, 1) + (kind.equals("timer") ? "" : " for " + tell(l.get(0))) : "Cancelled " + l.size() + " " + word(kind, 2));
    }

    private Reply volume(Parse.Act a) {
        AudioManager m = c.getSystemService(AudioManager.class);
        int s = AudioManager.STREAM_MUSIC, most = m.getStreamMaxVolume(s);
        try {
            if (a.name().equals("to")) m.setStreamVolume(s, (int) Math.round(Math.min(100, a.number()) / 100 * most), AudioManager.FLAG_SHOW_UI);
            else for (int i = 0; i < Math.max(1, most / 8); i++) m.adjustStreamVolume(s, a.name().equals("up") ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException e) { return new Reply("Do Not Disturb does not let me change that."); }
        return new Reply("Volume " + Math.round(100f * m.getStreamVolume(s) / most) + " percent");
    }

    private Reply media(String what) {
        int k = switch (what) { case "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; case "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; case "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; default -> KeyEvent.KEYCODE_MEDIA_PLAY; };
        AudioManager m = c.getSystemService(AudioManager.class);
        long t = SystemClock.uptimeMillis();
        m.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, k, 0));
        m.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, k, 0));
        return new Reply(switch (what) { case "pause" -> "Paused"; case "next" -> "Next"; case "previous" -> "Previous"; default -> "Playing"; });
    }

    /** Asks a music app to find and play this. False when there is none that can. */
    boolean play(String app, String what) {
        AudioManager m = c.getSystemService(AudioManager.class);
        if (m.isMusicActive()) { media("pause"); for (int i = 0; i < 10 && m.isMusicActive(); i++) SystemClock.sleep(150); }
        String[] all = app.equals("youtube music") ? new String[] {"com.google.android.apps.youtube.music"} : app.equals("spotify") ? new String[] {"com.spotify.music"} : new String[] {"com.spotify.music", "com.google.android.apps.youtube.music", ""};
        for (String a : all) {
            Intent i = new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").putExtra(android.app.SearchManager.QUERY, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (!a.isEmpty()) i.setPackage(a);
            try { c.startActivity(i); return true; } catch (android.content.ActivityNotFoundException | SecurityException e) { Brain.log("no music app " + a); }
        }
        return false;
    }

    private Reply torch(boolean on) {
        CameraManager m = c.getSystemService(CameraManager.class);
        try { for (String id : m.getCameraIdList()) if (Boolean.TRUE.equals(m.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) { m.setTorchMode(id, on); return new Reply("Flashlight " + (on ? "on" : "off")); } }
        catch (CameraAccessException | IllegalArgumentException e) { return new Reply("The camera is in use, so the flashlight can't be switched."); }
        return new Reply("This phone has no flashlight.");
    }

    // ---- People

    private record Person(String name, String number) { }

    /** The people this name fits, best first; the same person once, with the mobile number if there is one. */
    private List<Person> people(String said) {
        String want = plain(said);
        Map<String, Person> same = new LinkedHashMap<>(), part = new LinkedHashMap<>();
        String[] cols = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE};
        if (want.isEmpty()) return List.of();
        try (Cursor q = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols, null, null, null)) {
            while (q != null && q.moveToNext()) {
                String name = q.getString(0), is = plain(name);
                if (name == null || q.getString(1) == null) continue;
                Map<String, Person> to = is.equals(want) ? same : (" " + is + " ").contains(" " + want + " ") ? part : null;
                if (to != null && (!to.containsKey(is) || q.getInt(2) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)) to.put(is, new Person(name, q.getString(1)));
            }
        }
        return new ArrayList<>((same.isEmpty() ? part : same).values());
    }
    private static String plain(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim(); }

    private Reply which(List<Person> p, java.util.function.Function<Person, Reply> then) {
        StringBuilder b = new StringBuilder("Which one: ");
        for (int i = 0; i < Math.min(4, p.size()); i++) b.append(i > 0 ? ", or " : "").append(p.get(i).name);
        return new Reply(b + "?", true, false, "", "", s -> { List<Person> l = new ArrayList<>(); String w = plain(s); for (Person x : p) if (plain(x.name).equals(w) || (" " + plain(x.name) + " ").contains(" " + w + " ")) l.add(x); return l.size() == 1 ? then.apply(l.get(0)) : new Reply("I'm not sure who you mean, so I did nothing."); });
    }

    private Reply call(String who) {
        if (!may(Manifest.permission.CALL_PHONE) || !may(Manifest.permission.READ_CONTACTS)) return need("calls and contacts");
        String digits = Parse.digits(who).replaceAll("[ -]", "");
        if (digits.matches("\\+?\\d{3,15}")) return yes(new Person(digits, digits));
        List<Person> p = people(who);
        if (p.isEmpty()) return new Reply("I found no " + who + " in your contacts.");
        return p.size() > 1 ? which(p, this::dial) : dial(p.get(0));
    }
    private Reply yes(Person p) { return new Reply("Call " + p.name + "?", true, true, "Call " + p.name + "?", "", s -> dial(p)); }
    private Reply dial(Person p) {
        try { c.getSystemService(TelecomManager.class).placeCall(Uri.fromParts("tel", p.number, null), new Bundle()); Brain.log("calls " + p.name); return new Reply("Calling " + p.name); }
        catch (SecurityException e) { return need("calls"); }
    }

    private Reply text(String rest) {
        if (!may(Manifest.permission.SEND_SMS) || !may(Manifest.permission.READ_CONTACTS)) return need("texts and contacts");
        String[] w = rest.trim().split(" ");
        // The name is as many of the first words as fit someone.
        for (int n = Math.min(3, w.length); n > 0; n--) {
            String who = String.join(" ", java.util.Arrays.copyOf(w, n)), what = Parse.message(String.join(" ", java.util.Arrays.copyOfRange(w, n, w.length)));
            List<Person> p = people(who);
            if (p.isEmpty()) continue;
            return p.size() > 1 ? which(p, x -> compose(x, what)) : compose(p.get(0), what);
        }
        return new Reply("I found no one called " + w[0] + " in your contacts.");
    }
    private Reply compose(Person p, String what) {
        if (what.isEmpty()) return new Reply("What should I say to " + p.name + "?", true, false, "", "", s -> compose(p, Parse.message(s)));
        return new Reply("Text " + p.name + ": " + what + ". Send it?", true, true, "Text " + p.name + "?", what, s -> s.isEmpty() ? send(p, what) : compose(p, change(s)));
    }
    /** "Make it eight" cannot be worked out here, so the whole text is asked for again. */
    private static String change(String s) { return s.replaceFirst("(?i)^(?:no )?(?:change it to|change to|make it|say|write|instead|use) ", "").replaceFirst("(?i) instead$", ""); }
    private Reply send(Person p, String what) {
        SmsManager m = c.getSystemService(SmsManager.class);
        try { ArrayList<String> parts = m.divideMessage(what); m.sendMultipartTextMessage(p.number, null, parts, null, null); Brain.log("texts " + p.name + ": " + what); return new Reply("Sent to " + p.name); }
        catch (SecurityException e) { return need("texts"); } catch (RuntimeException e) { return new Reply("The text could not be sent."); }
    }
}
