package com.haloapps.pilot;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The routines that came over from the laptop, each in a file of this app, and when they are due. */
public final class Routines extends BroadcastReceiver {
    static final class One {
        final File file; final Map<String, Object> all, r; One(File f, Map<String, Object> m) { file = f; all = m; r = Json.map(m.get("routine")); }
        String name() { return Json.s(r, "Name"); } String sum() { return Json.s(r, "Sum"); } String when() { return Json.s(r, "When"); } String last() { return Json.s(r, "Last"); } long due() { String d = Json.s(r, "Due"); return d.isEmpty() ? 0 : Long.parseLong(d); }
        List<Object> steps() { List<Object> l = Json.list(Json.get(r, "Steps")); return l == null ? List.of() : l; } List<String> texts(String k) { List<String> o = new ArrayList<>(); List<Object> l = Json.list(Json.get(r, k)); if (l != null) for (Object x : l) o.add(String.valueOf(x)); return o; }
        final Set<String> allow = new LinkedHashSet<>(), done = new LinkedHashSet<>(); final Map<String, Logic> logic = new HashMap<>(); final Map<String, Map<String, String>> tables = new LinkedHashMap<>();
        One open() {
            allow.addAll(texts("Allow")); done.addAll(texts("Done")); List<Object> l = Json.list(Json.get(all, "logic")); if (l != null) for (Object o : l) { Logic g = new Logic(Json.map(o)); logic.put(g.name.toLowerCase(Locale.ROOT), g); } l = Json.list(Json.get(all, "tables")); if (l != null) for (Object o : l) tables.put(Json.s(Json.map(o), "Name"), Logic.texts(Json.get(Json.map(o), "Rows")));
            List<LocalDate> h = new ArrayList<>(); Map<String, String> t = tables.get("Holidays"); if (t != null) for (String k : t.keySet()) { LocalDateTime d = Expr.date(k); if (d != null) h.add(d.toLocalDate()); } Expr.holidays = h; return this;
        }
        void put(String k, Object v) { r.keySet().removeIf(x -> x.equalsIgnoreCase(k)); r.put(k, v); }
        void keep() { put("Allow", new ArrayList<>(allow)); put("Done", new ArrayList<>(done)); List<Object> l = new ArrayList<>(); tables.forEach((n, t) -> l.add(new LinkedHashMap<>(Map.of("Name", n, "Rows", new LinkedHashMap<>(t))))); all.put("tables", l); write(); }
        synchronized void write() { try { File n = new File(file.getPath() + ".new"); Files.write(n.toPath(), Json.write(all).getBytes(StandardCharsets.UTF_8)); Files.move(n.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); } catch (IOException e) { Brain.log("routine: not saved: " + e.getMessage()); } }
    }
    private static File dir(Context c) { File d = new File(c.getFilesDir(), "routines"); d.mkdirs(); return d; }
    static synchronized List<One> all(Context c) { List<One> l = new ArrayList<>(); File[] f = dir(c).listFiles((d, n) -> n.endsWith(".json")); if (f != null) { Arrays.sort(f); for (File x : f) try { l.add(new One(x, Json.map(Json.read(new String(Files.readAllBytes(x.toPath()), StandardCharsets.UTF_8))))); } catch (IOException | RuntimeException e) { Brain.log("routine: " + x.getName() + " is unreadable"); } } return l; }
    static One find(Context c, String name) { for (One o : all(c)) if (o.name().equals(name)) return o; return null; }
    /** Takes a file from the laptop. Gives back what is wrong, or "". A newer one takes the place of the old one, but what is done stays done. */
    static String add(Context c, String text) {
        One n; try { Map<String, Object> m = Json.map(Json.read(text)); if (m == null || !Json.s(m, "halo").equals("1") || Json.map(m.get("routine")) == null) return "This is no routine of Halo Pilot. On the laptop, press “For the phone” at the routine."; String name = Json.s(Json.map(m.get("routine")), "Name"); if (name.isBlank()) return "This routine has no name."; n = new One(new File(dir(c), name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-") + ".json"), m); } catch (RuntimeException e) { return "This file can't be read."; }
        String no = Player.cannot(n.steps()); if (n.steps().isEmpty()) no = "It has no steps."; if (!no.isEmpty()) return no; One old = find(c, n.name()); n.open(); if (old != null) { old.open(); n.done.addAll(old.done); n.put("When", old.when()); } n.keep(); plan(c, n, n.when()); Brain.log("routine: has " + n.name()); return "";
    }
    static void delete(Context c, One o) { cancel(c, o); o.file.delete(); }

    // ---- By voice

    private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("^(?:please |can you |could you )?(?:(?:the|my|a) )?", "").replaceAll("(?<= )(?:the|my|a) ", "").trim(); }
    static One asked(Context c, String said) {
        String t = plain(said), bare = t.replaceAll("^(?:run|start|do|begin|launch|play|repeat) (?:the |my )?| routine$", "").trim(); if (t.isEmpty()) return null; One best = null; double top = 0;
        for (One o : all(c)) { List<String> names = o.texts("Says"); names.add(o.name()); for (String n : names) { String y = plain(n); double s = t.equals(y) || bare.equals(y) ? 1 : Math.max(alike(t, y), bare.equals(t) ? 0 : alike(bare, y)); if (s > top) { top = s; best = o; } } } return top >= .8 ? best : null;
    }
    private static double alike(String a, String b) { Set<String> x = new HashSet<>(Arrays.asList(a.split(" "))), y = new HashSet<>(Arrays.asList(b.split(" "))); if (x.size() < 2 || y.size() < 2) return 0; int all = x.size() + y.size(); x.retainAll(y); return 2.0 * x.size() / all; }

    // ---- By the clock

    private static PendingIntent does(Context c, One o) { return PendingIntent.getBroadcast(c, o.name().hashCode(), new Intent(c, Routines.class).setAction("due").putExtra("name", o.name()), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT); }
    private static void cancel(Context c, One o) { c.getSystemService(AlarmManager.class).cancel(does(c, o)); }
    /** False when these words say no time. Empty words end it. */
    static boolean plan(Context c, One o, String when) {
        when = when.trim(); cancel(c, o); if (when.isEmpty()) { o.put("When", ""); o.put("Due", 0L); o.write(); return true; } LocalDateTime d = Logic.next(when, LocalDateTime.now()); if (d == null) return false;
        o.put("When", when); o.put("Due", Later.ms(d)); o.write(); c.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Later.ms(d), does(c, o)); Brain.log("routine: " + o.name() + " is due " + d); return true;
    }
    @Override public void onReceive(Context c, Intent i) {
        // After a restart Android has forgotten the times.
        if (!"due".equals(i.getAction())) { for (One o : all(c)) if (!o.when().isEmpty()) plan(c, o, o.when()); return; }
        One o = find(c, i.getStringExtra("name")); if (o == null || o.when().isEmpty()) return; plan(c, o, o.when()); RunService.start(c, o.name());
    }
}
