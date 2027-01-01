package com.haloapps.pilot;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * A coworker with a name, one job, a conversation and work it does again and again. What it is, is the same text on the laptop and on the phone;
 * whatever the phone does not know in it is kept as it is. No Android in here, so that it can be tested by itself.
 */
final class Bot {
    enum Is { READY, WAITS, WORKS, NEEDS }
    /** One line of the conversation. Who: "you", "bot", "step", "file", "plan", "auto", or another bot after a "@". */
    record Line(String id, String who, String text, long at, boolean bad) { }
    /** Something only the user can answer. */
    static final class Card { String risk = "", ask = "", detail = ""; boolean words, signIn, always; final CompletableFuture<String> answer = new CompletableFuture<>(); }
    /** What the phone gives: the page, Claude, and where things are kept. */
    interface Host {
        void log(String t); boolean online(); void changed(); String lock(String t); String open(String t); String device();
        BotRun.Talk talk(String model, Bot b) throws BotRun.Problem; BotRun.Page page(BotRun r) throws InterruptedException; void over(BotRun r); boolean claude();
        /** The user should know: something ended, or an answer is needed. */
        void tell(Bot b, String text, boolean needs); void begin();
        String read(String asset);
        /** A bot is gone. Sign-ins that no other bot uses go too. */
        void forget();
    }

    static Host host; static File home; private static Map<String, Map<String, Object>> things; private static final Map<String, Bot> bots = new LinkedHashMap<>();
    final String id; private final List<Line> chat = new ArrayList<>(); private volatile String now = ""; private volatile Is state = Is.READY; volatile Card needs; boolean seen = true; String away = "", awayJob = "";
    private Bot(String id) { this.id = id; }

    // ---- What is shared: "bot/ab12", "routine/Ship orders", "logic/Orders to ship", "setting/table:Prices"

    static synchronized Map<String, Map<String, Object>> things() {
        if (things != null) return things; things = new TreeMap<>(); try { Map<String, Object> m = Json.map(Json.read(Json.text(new File(home, "things.json").toPath()))); if (m != null) m.forEach((k, v) -> { Map<String, Object> d = Json.map(v); if (d != null) things.put(k, d); }); } catch (IOException | Json.Bad e) { if (new File(home, "things.json").exists()) host.log("bots: unreadable: " + e.getMessage()); }
        for (String k : things.keySet()) if (k.startsWith("bot/")) load(k.substring(4)); return things;
    }
    private static void write(File f, String text) { try { f.getParentFile().mkdirs(); File n = new File(f.getPath() + ".new"); Json.text(n.toPath(), text); Files.move(n.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); } catch (IOException e) { host.log("bots: not saved: " + e.getMessage()); } }
    static synchronized void keep() { write(new File(home, "things.json"), Json.write(things())); }
    static synchronized void put(String key, Map<String, Object> d) { things().put(key, d); if (key.startsWith("bot/") && !bots.containsKey(key.substring(4))) load(key.substring(4)); }
    static synchronized void drop(String key) { things().remove(key); if (key.startsWith("bot/")) { Bot b = bots.remove(key.substring(4)); if (b != null) { b.stop(); b.file().delete(); host.forget(); } } }
    static synchronized List<Bot> all() { things(); return new ArrayList<>(bots.values()); }
    static Bot of(String id) { for (Bot b : all()) if (b.id.equals(id)) return b; return null; }
    static Bot find(String name) { for (Bot b : all()) if (b.name().equalsIgnoreCase(name.trim())) return b; return null; }
    private File file() { return new File(home, "chat-" + id.replaceAll("[^\\w-]", "") + ".json"); }
    private static void load(String id) {
        Bot b = new Bot(id); bots.put(id, b); try { Map<String, Object> m = Json.map(Json.read(Json.text(b.file().toPath()))); b.seen = !"false".equals(Json.s(m, "seen")); List<Object> l = Json.list(m.get("chat")); if (l != null) for (Object o : l) { Map<String, Object> x = Json.map(o); b.chat.add(new Line(Json.s(x, "id"), Json.s(x, "who"), Json.s(x, "text"), Long.parseLong(Json.s(x, "at")), "true".equals(Json.s(x, "bad")))); } Map<String, Object> u = Json.map(m.get("under")); if (u != null) b.under = u; } catch (IOException | RuntimeException e) { if (b.file().exists()) host.log("bots: conversation unreadable: " + e); }
    }
    void save() {
        List<Object> l = new ArrayList<>(); Map<String, Object> m = new LinkedHashMap<>(); synchronized (this) { while (chat.size() > 300) chat.remove(0); for (Line x : chat) { Map<String, Object> o = new LinkedHashMap<>(); o.put("id", x.id); o.put("who", x.who); o.put("text", x.text); o.put("at", x.at); if (x.bad) o.put("bad", true); l.add(o); } m.put("seen", seen); m.put("chat", l); if (under != null) m.put("under", under); write(file(), Json.write(m)); }
    }

    // ---- What it is

    Map<String, Object> d() { Map<String, Object> m = things().get("bot/" + id); return m == null ? new LinkedHashMap<>() : m; }
    String name() { return Json.s(d(), "Name"); } String job() { return Json.s(d(), "Job"); } String model() { return Json.s(d(), "Model"); } int shape() { return num("Shape"); } int tint() { return num("Tint"); }
    /** It asks before anything is sent, changed or removed. Without that it works on its own, and asks only about money and about what cannot be taken back. */
    boolean careful() { return Json.s(d(), "Careful").equals("true"); }
    boolean free(String risk, String text) { return !careful() && (risk.equals(Rules.SEND) || risk.equals(Rules.SETTINGS) || risk.equals(Rules.DELETE)) && !Rules.grave(text); }
    /** Whose sign-ins its browser has: its own, "shared", or those of another bot, by its id. */
    String profile() { String s = Json.s(d(), "Browser"); s = (s.isEmpty() ? id : s).replaceAll("[^0-9A-Za-z]", ""); return s.isEmpty() ? "shared" : s; }
    private int num(String k) { String s = Json.s(d(), k); return s.matches("\\d{1,4}") ? Integer.parseInt(s) : 0; }
    List<String> texts(String k) { List<String> o = new ArrayList<>(); List<Object> l = Json.list(Json.get(d(), k)); if (l != null) synchronized (Bot.class) { for (Object x : l) o.add(String.valueOf(x)); } return o; }
    void set(String k, Object v) { synchronized (Bot.class) { Map<String, Object> m = d(); m.put(k, v); keep(); } Sync.soon(); host.changed(); }
    void add(String k, String v) { List<String> l = texts(k); if (l.contains(v)) return; l.add(v); while (l.size() > 60) l.remove(0); set(k, l); }
    void drop(String k, String v) { List<String> l = texts(k); if (l.remove(v)) set(k, l); }
    List<Map<String, Object>> plans() { List<Map<String, Object>> o = new ArrayList<>(); List<Object> l = Json.list(Json.get(d(), "Plans")); if (l != null) for (Object x : l) if (Json.map(x) != null) o.add(Json.map(x)); return o; }
    void plan(String what, String when, LocalDateTime due, String auto) { List<Object> l = new ArrayList<>(plans()); l.removeIf(p -> Json.s(Json.map(p), "What").equalsIgnoreCase(what)); Map<String, Object> p = new LinkedHashMap<>(); p.put("What", what); p.put("When", when); p.put("Due", stamp(due)); p.put("Auto", auto); p.put("Learn", true); p.put("Why", ""); p.put("Good", 0L); l.add(p); set("Plans", l); }
    boolean unplan(String what) { List<Object> l = new ArrayList<>(plans()); boolean is = l.removeIf(p -> Json.s(Json.map(p), "What").toLowerCase(Locale.ROOT).contains(what.toLowerCase(Locale.ROOT))); if (is) set("Plans", l); return is; }
    static String stamp(LocalDateTime t) { return t.atZone(ZoneId.systemDefault()).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME); }
    static LocalDateTime time(String s) { try { return OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(); } catch (DateTimeParseException e) { try { return LocalDateTime.parse(s); } catch (DateTimeParseException f) { return null; } } }
    static Bot make(String name, String job) {
        String n = name.trim().isEmpty() ? "Bot" : name.trim(); if (n.length() > 40) n = n.substring(0, 40); String m = n; for (int i = 2; find(m) != null; i++) m = n + " " + i; int[] s = new int[8], t = new int[8]; for (Bot b : all()) { s[b.shape() % 8]++; t[b.tint() % 8]++; } int a = 0, c = 0; for (int i = 1; i < 8; i++) { if (s[i] < s[a]) a = i; if (t[i] < t[c]) c = i; }
        Map<String, Object> d = new LinkedHashMap<>(); String id = UUID.randomUUID().toString().substring(0, 8); d.put("Autos", new ArrayList<>()); d.put("Model", ""); d.put("Browser", ""); d.put("Careful", false); d.put("Id", id); d.put("Name", m); d.put("Job", job.trim()); d.put("Knows", new ArrayList<>()); d.put("Plans", new ArrayList<>()); d.put("Allow", new ArrayList<>()); d.put("Shape", (long) a); d.put("Tint", (long) c); synchronized (Bot.class) { put("bot/" + id, d); keep(); } Bot b = of(id); b.say("bot", "Hi, I'm " + m + ". Tell me what to do first. I ask you only before I pay, refund or delete something for good.", false); b.seen = true; Sync.soon(); return b;
    }
    void delete() { drop("bot/" + id); keep(); Sync.soon(); host.changed(); }
    static Map<String, Object> routine(String name) { for (Map.Entry<String, Map<String, Object>> e : new TreeMap<>(things()).entrySet()) if (e.getKey().startsWith("routine/") && Json.s(e.getValue(), "Name").equalsIgnoreCase(name.trim())) return e.getValue(); return null; }
    /** What runs in a browser alone, and so also on the phone. */
    static boolean runs(Map<String, Object> r) { List<Object> s = Json.list(Json.get(r, "Steps")); return s != null && !s.isEmpty() && Player.cannot(s).isEmpty(); }

    // ---- The conversation

    synchronized List<Line> lines() { return new ArrayList<>(chat); }
    void say(String who, String text, boolean bad) { synchronized (this) { chat.add(new Line(UUID.randomUUID().toString().replace("-", ""), who, text, System.currentTimeMillis(), bad)); if (!who.equals("you") && !who.equals("step")) seen = false; } save(); host.changed(); if (!who.equals("step")) Sync.soon(); }
    /** A line from another device, at its place in time. */
    boolean hear(Line l) { synchronized (this) { for (Line x : chat) if (x.id.equals(l.id)) return false; int i = chat.size(); while (i > 0 && chat.get(i - 1).at > l.at) i--; chat.add(i, l); if (l.who.equals("bot") && System.currentTimeMillis() - l.at < 20 * 3600_000L) seen = false; } return true; }
    void read() { if (!seen) { seen = true; save(); host.changed(); } }
    Is state() { return state; } String now() { return now; } void is(Is s, String n) { state = s; now = n; host.changed(); }

    // ---- Work. The phone has one browser, so one bot works at a time and the others wait.

    record Order(Bot bot, String who, String text, int deep, String plan, LocalDateTime due, Map<String, Object> from, String auto) { }
    private static final ArrayDeque<Order> next = new ArrayDeque<>(); private static BotRun run; Map<String, Object> under;
    static synchronized BotRun run() { return run; } static synchronized boolean room() { return run == null && next.isEmpty(); }
    boolean has(String job) { BotRun r = run(); return r != null && r.bot == this && r.job().equals(job); }
    private static void order(Order o) { synchronized (Bot.class) { if (run != null || !next.isEmpty()) { next.add(o); if (run == null || run.bot != o.bot) o.bot.is(Is.WAITS, "Waits for " + (run == null ? "its turn" : run.bot.name())); return; } start(o); } }
    private static void start(Order o) { run = new BotRun(o); o.bot.is(Is.WORKS, "Starting"); host.begin(); run.start(); }
    void over(BotRun r) { synchronized (Bot.class) { if (run != r) return; run = null; under = null; needs = null; state = Is.READY; now = ""; save(); host.over(r); if (!next.isEmpty()) start(next.poll()); } host.changed(); }
    void give(String text, String who, int deep) {
        text = text.trim(); if (text.isEmpty()) return; say(who, text, false); Card c = needs;
        if (who.equals("you")) {
            if (c != null && c.words) { c.answer.complete(text); return; } String t = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", "").trim(); if (t.matches("stop|cancel|halt|stop it|stop that|never mind")) { stop(); return; }
            if (c != null) { if (t.matches("no|nope|dont|do not|no thanks")) c.answer.complete("no"); else if (t.matches("yes|yes please|ok|okay|go ahead|send it|do it|sure") && (c.risk.equals(Rules.SEND) || c.risk.isEmpty()) && !c.signIn) c.answer.complete("yes"); else { BotRun r = run(); if (r != null && r.bot == this && r.say(text)) c.answer.complete("words"); } return; }
            BotRun r = run(); if (r != null && r.bot == this && r.say(text)) return; for (String a : texts("Autos")) if (a.equalsIgnoreCase(text)) { order(new Order(this, "auto", a, 0, "", null, null, a)); return; }
        }
        order(new Order(this, who, text, deep, "", null, null, ""));
    }
    void play(String auto) { say("auto", auto, false); order(new Order(this, "auto", auto, 0, "", null, null, auto)); }
    void stop() { BotRun r = run(); if (r != null && r.bot == this) r.stop(); else if (!awayJob.isEmpty()) { Sync.halt(awayJob); needs = null; } synchronized (Bot.class) { next.removeIf(o -> o.bot == this); } if (r == null || r.bot != this) if (awayJob.isEmpty()) is(Is.READY, ""); }
    /** What was under way when the app was closed goes on. */
    static void resume() { for (Bot b : all()) { Map<String, Object> u = b.under; if (u == null || run() != null && run().bot == b) continue; b.say("step", "Going on where I was stopped", false); order(new Order(b, Json.s(u, "Who"), Json.s(u, "Text"), 0, Json.s(u, "Plan"), null, u, Json.s(u, "Auto"))); } }
    /** Work that another device could not go on with. */
    void take(Map<String, Object> w) { say("step", BotRun.did(w).isEmpty() ? "The phone does it" : "The phone goes on with it", false); order(new Order(this, Json.s(w, "Who"), Json.s(w, "Text"), 0, Json.s(w, "Plan"), null, w, Json.s(w, "Auto"))); }

    /** Planned work that is due. When the laptop is on, it goes first: the phone only does what nobody took after two minutes. */
    static void tick(LocalDateTime t) {
        for (Bot b : all()) { boolean new_ = false; for (Map<String, Object> p : b.plans()) {
            LocalDateTime due = time(Json.s(p, "Due")); String when = Json.s(p, "When"); if (due == null || due.getYear() < 2000) { LocalDateTime n = Times.next(when, t); if (n != null) { p.put("Due", stamp(n)); new_ = true; } continue; }
            if (t.isBefore(Sync.others() ? due.plusMinutes(2) : due)) continue; LocalDateTime n = Times.next(when, t, due); String what = Json.s(p, "What"), auto = Json.s(p, "Auto"); if (n != null) p.put("Due", stamp(n)); else { List<Object> l = new ArrayList<>(b.plans()); l.remove(p); b.d().put("Plans", l); } new_ = true; b.say("plan", what, false); order(new Order(b, "plan", what, 0, what, due, null, auto));
        } if (new_) keep(); }
    }
    /** When something is due next, in milliseconds, or 0. */
    static long due() { long min = 0; for (Bot b : all()) for (Map<String, Object> p : b.plans()) { LocalDateTime d = time(Json.s(p, "Due")); if (d == null) continue; long x = (Sync.others() ? d.plusMinutes(2) : d).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(); if (min == 0 || x < min) min = x; } return min; }

    /** It works on another device just now, or no longer. A question from there can be answered here. */
    void away(String where, Map<String, Object> job) {
        BotRun r = run(); if (r != null && r.bot == this) { away = awayJob = ""; return; } if (where == null) { if (away.isEmpty()) return; away = awayJob = ""; needs = null; is(Is.READY, ""); return; }
        String j = Json.s(job, "id"), ask = Json.s(job, "question"); boolean asks = Json.s(job, "state").equals("asks") && Json.get(job, "answer") == null; String print = j + asks + ask; if (print.equals(away)) return; away = print; awayJob = j; if (!asks) { needs = null; is(Is.WORKS, "Working on " + where); return; }
        Map<String, Object> c = Json.map(Json.get(Json.map(Json.get(job, "work")), "Card")); Card k = new Card(); k.ask = ask; k.risk = Json.s(c, "Risk"); k.words = Json.s(c, "Words").equals("true"); k.signIn = Json.s(c, "SignIn").equals("true"); k.always = Json.s(c, "CanAlways").equals("true"); k.detail = k.signIn ? "Sign in on " + where + ", then press I'm done." : (Json.s(c, "Detail") + "\nOn " + where).trim(); needs = k; seen = false; is(Is.NEEDS, ask);
        k.answer.thenAccept(a -> { needs = null; is(Is.WORKS, "Working on " + where); Sync.answer(j, a); }); host.tell(this, ask, true);
    }
    static Instant utc(String s) { try { return OffsetDateTime.parse(s).toInstant(); } catch (DateTimeParseException e) { return Instant.EPOCH; } }
}
