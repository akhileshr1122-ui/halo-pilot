package com.haloapps.pilot;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** The user's devices together, the phone's side. See Sync.cs and cloud/setup.sql: the same rows, the same rules. Passwords, sign-ins of the browser and keys are never in here. */
final class Sync {
    static String url = "https://josnmcfhwgjbgblitqqb.supabase.co"; private static final String KEY = "sb_publishable_nd317zX55mGqKU_efpc-2Q_XDeN_dX2"; static final String BACK = "halobot://signed-in"; static final int LEASE = 90;
    record Device(String id, String kind, String name, Instant seen) { boolean on() { return Duration.between(seen, Instant.now().plus(skew)).toSeconds() < 100; } boolean here() { return id.equals(Sync.here()); } }
    static final class No extends IOException { final int code; No(int code, String m) { super(m); this.code = code; } }
    private static Map<String, Object> me, state; private static final Map<String, String> same = new HashMap<>(); private static Duration skew = Duration.ZERO; private static volatile List<Device> devices = List.of(); private static final Set<String> told = new HashSet<>(); private static boolean asked; static volatile String problem = ""; static volatile long last; static volatile boolean signing;
    private Sync() { }

    private static File file(String n) { return new File(Bot.home, n); }
    private static synchronized void open() {
        if (state != null) return; state = new LinkedHashMap<>(); try { state = Json.map(Json.read(Json.text(file("sync.json").toPath()))); Map<String, Object> s = Json.map(state.get("same")); if (s != null) s.forEach((k, v) -> same.put(k, String.valueOf(v))); } catch (IOException | RuntimeException e) { state = new LinkedHashMap<>(); } if (Json.s(state, "device").isEmpty()) state.put("device", UUID.randomUUID().toString());
        try { if (file("account").exists()) { String t = Bot.host.open(Json.text(file("account").toPath())); if (t != null) me = Json.map(Json.read(t)); } } catch (IOException | RuntimeException e) { Bot.host.log("sync: account unreadable: " + e.getMessage()); }
    }
    private static synchronized void keep(boolean account) { try { Bot.home.mkdirs(); state.put("same", new TreeMap<>(same)); Json.text(file("sync.json").toPath(), Json.write(state)); if (!account) return; if (me == null) file("account").delete(); else Json.text(file("account").toPath(), Bot.host.lock(Json.write(me))); } catch (IOException e) { Bot.host.log("sync: not saved: " + e.getMessage()); } }
    static synchronized boolean on() { open(); return me != null; } static synchronized String email() { open(); return Json.s(me, "email"); } static synchronized String here() { open(); return Json.s(state, "device"); } static List<Device> devices() { return devices; }
    /** Whether another device of the user is on, that could do the work. */
    static boolean others() { if (!on()) return false; for (Device d : devices) if (d.on() && !d.here()) return true; return false; }
    static String name(String id) { for (Device d : devices) if (d.id.equals(id)) return d.name; return "another device"; }

    // ---- Signing in: the user does it on Google's page in the browser, which comes back to the app with a word that is good once

    static String page(String provider) {
        byte[] b = new byte[48]; new SecureRandom().nextBytes(b); String v = Base64.getUrlEncoder().withoutPadding().encodeToString(b); synchronized (Sync.class) { open(); state.put("verifier", v); keep(false); } signing = true; problem = "";
        try { return url + "/auth/v1/authorize?provider=" + provider + "&redirect_to=" + enc(BACK) + "&code_challenge=" + Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.US_ASCII))) + "&code_challenge_method=s256" + (provider.equals("google") ? "&prompt=select_account" : "&scopes=email"); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    static void back(String code, String bad) {
        String v; synchronized (Sync.class) { open(); v = Json.s(state, "verifier"); state.remove("verifier"); keep(false); } signing = false; if (code == null || code.isEmpty() || v.isEmpty()) { problem = bad != null && !bad.isEmpty() ? bad : "The sign-in did not come through. Try again."; Bot.host.changed(); return; }
        try { took(auth("pkce", Map.of("auth_code", code, "code_verifier", v))); problem = ""; Bot.host.log("sync: signed in"); } catch (IOException e) { problem = e instanceof No ? e.getMessage() : "No connection. Try again."; Bot.host.log("sync: not signed in: " + e.getMessage()); } Bot.host.changed(); soon();
    }
    static void out() { String t; synchronized (Sync.class) { open(); t = me == null ? null : Json.s(me, "access"); me = null; same.clear(); state.remove("things"); state.remove("lines"); devices = List.of(); asked = false; told.clear(); keep(true); } Bot.host.changed(); if (t != null) new Thread(() -> { try { call("POST", "/auth/v1/logout?scope=local", null, "", t); } catch (IOException ignored) { } }).start(); }
    private static Map<String, Object> auth(String grant, Map<String, Object> body) throws IOException { return Json.map(call("POST", "/auth/v1/token?grant_type=" + grant, body, "", null)); }
    private static synchronized void took(Map<String, Object> a) {
        Map<String, Object> u = Json.map(a.get("user")), s = new LinkedHashMap<>(); s.put("access", Json.s(a, "access_token")); s.put("refresh", Json.s(a, "refresh_token")); String e = Json.s(a, "expires_in"); s.put("until", System.currentTimeMillis() + (e.isEmpty() ? 3600 : (long) Double.parseDouble(e)) * 1000); s.put("email", u != null ? Json.s(u, "email") : Json.s(me, "email")); s.put("user", u != null ? Json.s(u, "id") : Json.s(me, "user"));
        if (!Json.s(state, "user").isEmpty() && !Json.s(state, "user").equals(Json.s(s, "user"))) { same.clear(); state.remove("things"); state.remove("lines"); asked = false; told.clear(); } state.put("user", Json.s(s, "user")); me = s; keep(true);
    }
    private static final Object FRESH = new Object();
    private static String token() throws IOException {
        synchronized (FRESH) { Map<String, Object> s; synchronized (Sync.class) { open(); s = me; } if (s == null) throw new No(401, "Not signed in."); if (Long.parseLong(Json.s(s, "until")) - System.currentTimeMillis() > 70_000) return Json.s(s, "access"); try { took(auth("refresh_token", Map.of("refresh_token", Json.s(s, "refresh")))); } catch (No e) { if (e.code == 400 || e.code == 401 || e.code == 403) { synchronized (Sync.class) { me = null; keep(true); } problem = "Please sign in again."; Bot.host.changed(); } throw e; } synchronized (Sync.class) { return Json.s(me, "access"); } }
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static Object call(String how, String path, Object body, String prefer, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(url + path).toURL().openConnection(); c.setConnectTimeout(15_000); c.setReadTimeout(20_000); c.setUseCaches(false);
        // Java's client knows no PATCH; the server takes it by this name.
        if (how.equals("PATCH")) { try { c.setRequestMethod("PATCH"); } catch (java.net.ProtocolException e) { c.setRequestMethod("POST"); c.setRequestProperty("X-HTTP-Method-Override", "PATCH"); } } else c.setRequestMethod(how); c.setRequestProperty("apikey", KEY); if (token != null) c.setRequestProperty("Authorization", "Bearer " + token); if (!prefer.isEmpty()) c.setRequestProperty("Prefer", prefer);
        if (body != null) { byte[] b = Json.write(body).getBytes(StandardCharsets.UTF_8); c.setRequestProperty("Content-Type", "application/json"); c.setDoOutput(true); c.setFixedLengthStreamingMode(b.length); c.getOutputStream().write(b); } int code = c.getResponseCode(); String t; try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) { t = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        Object o = null; try { if (!t.isBlank()) o = Json.read(t); } catch (Json.Bad e) { if (code < 400) throw new IOException("The answer is not understood."); } if (code < 300) return o; Map<String, Object> m = Json.map(o); String why = m == null ? "" : Json.s(m, "msg") + (Json.s(m, "msg").isEmpty() ? Json.s(m, "message") : ""); throw new No(code, why.isEmpty() ? "The server said " + code + "." : why);
    }
    private static Object rest(String how, String path, Object body, String prefer) throws IOException { return call(how, "/rest/v1/" + path, body, prefer, token()); }
    private static Object rpc(String f, Object... kv) throws IOException { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]); return rest("POST", "rpc/" + f, m, ""); }
    private static List<Map<String, Object>> rows(Object o) { List<Map<String, Object>> r = new ArrayList<>(); List<Object> l = Json.list(o); if (l != null) for (Object x : l) r.add(Json.map(x)); return r; }
    static String stamp(Instant t) { return DateTimeFormatter.ISO_INSTANT.format(t.truncatedTo(ChronoUnit.MICROS)); }
    /** A little is read twice, because two devices that write at the same moment may arrive in the other order. */
    private static String from(String last, boolean first) { return first ? stamp(Bot.utc(last).minusSeconds(10)) : last; }

    // ---- What is shared

    private static Object sorted(Object o, boolean plans) { if (o instanceof Map<?, ?> m) { Map<String, Object> t = new TreeMap<>(); m.forEach((k, v) -> { if (!(plans && k.equals("Due"))) t.put(String.valueOf(k), sorted(v, k.equals("Plans"))); }); return t; } if (o instanceof List<?> l) { List<Object> r = new ArrayList<>(); for (Object x : l) r.add(sorted(x, plans)); return r; } return o; }
    /** When it is due next is worked out by each device, and is no change. */
    /** Up to 0.1.48 Windows had the conversation in here as well, and two computers went on correcting each other. */
    private static Map<String, Object> bare(Map<String, Object> d) { if (!d.containsKey("Lines")) return d; Map<String, Object> m = new LinkedHashMap<>(d); m.remove("Lines"); return m; }
    static String mark(Map<String, Object> d) { try { byte[] h = MessageDigest.getInstance("SHA-256").digest(Json.write(sorted(bare(d), false)).getBytes(StandardCharsets.UTF_8)); StringBuilder b = new StringBuilder(); for (int i = 0; i < 10; i++) b.append(String.format("%02x", h[i])); return b.toString(); } catch (GeneralSecurityException e) { throw new IllegalStateException(e); } }
    private static Map<String, Map<String, Object>> mine() { synchronized (Bot.class) { Map<String, Map<String, Object>> m = new TreeMap<>(); Bot.things().forEach((k, v) -> m.put(k, Json.map(Json.read(Json.write(v))))); return m; } }
    /** What came is taken as it is, but steps that are not known here are not, and never a leave to pay or delete. */
    private static boolean put(String key, Map<String, Object> d, Map<String, Object> here) {
        if (key.startsWith("routine/")) { List<Object> s = Json.list(Json.get(d, "Steps")); if (s == null || s.isEmpty() || !Json.s(d, "Name").equals(key.substring(8))) return false; } if (key.startsWith("bot/") && Json.s(d, "Name").isBlank()) return false;
        List<Object> a = Json.list(Json.get(d, "Allow")); if (a != null) a.removeIf(x -> !String.valueOf(x).startsWith("send:"));
        if (key.startsWith("bot/") && here != null) { List<Object> p = Json.list(Json.get(d, "Plans")), q = Json.list(Json.get(here, "Plans")); if (p != null && q != null) for (Object x : p) for (Object y : q) if (Json.s(Json.map(x), "What").equals(Json.s(Json.map(y), "What")) && Json.s(Json.map(x), "When").equals(Json.s(Json.map(y), "When")) && !Json.s(Json.map(y), "Due").isEmpty()) Json.map(x).put("Due", Json.map(y).get("Due")); }
        Bot.put(key, bare(d)); return true;
    }
    private static void things() throws IOException {
        for (boolean first = true; ; first = false) {
            String c = Json.s(state, "things"); List<Map<String, Object>> got = rows(rest("GET", "things?select=kind,id,data,gone,changed&order=changed.asc&limit=200" + (c.isEmpty() ? "" : "&changed=gt." + enc(from(c, first))), null, "")); if (got.isEmpty()) break; Map<String, Map<String, Object>> all = mine(); boolean any = false;
            for (Map<String, Object> x : got) {
                String key = Json.s(x, "kind") + "/" + Json.s(x, "id"), had = same.get(key); state.put("things", Json.s(x, "changed")); Map<String, Object> here = all.get(key), d = Json.map(x.get("data")); String now = here == null ? "" : mark(here); if (Json.s(x, "gone").equals("true")) { if (here != null && (had != null || key.startsWith("bot/"))) { Bot.drop(key); any = true; } same.remove(key); continue; } if (here == null && had != null) continue; // Who deletes a thing means it, also when it was changed elsewhere meanwhile.
                if (d == null) continue; if (here != null && key.startsWith("bot/")) { Map<String, Object> f = d; here.forEach((k, v) -> { if (!f.containsKey(k)) f.put(k, v); }); } String there = mark(d); if (there.equals(now)) { same.put(key, there); continue; } if (there.equals(had)) continue;
                if (here != null && had != null && !now.equals(had)) for (String k : new String[] {"Knows", "Done", "Autos", "Allow"}) { List<Object> a = Json.list(Json.get(here, k)), b = Json.list(Json.get(d, k)); if (a != null && b != null) for (Object v : a) if (!b.contains(v)) b.add(v); } if (put(key, d, here)) any = true; else Bot.host.log("sync: not taken: " + key); same.put(key, there);
            }
            if (any) { Bot.keep(); Bot.host.changed(); } keep(false); if (got.size() < 200) break;
        }
        Map<String, Map<String, Object>> all = mine(); List<Object> send = new ArrayList<>(); Map<String, String> marks = new HashMap<>(); all.forEach((k, d) -> { String m = mark(d); if (!m.equals(same.get(k))) { send.add(row(k, d, false)); marks.put(k, m); } }); for (String k : new ArrayList<>(same.keySet())) if (!all.containsKey(k)) { send.add(row(k, Map.of(), true)); marks.put(k, null); }
        if (send.isEmpty()) return; rest("POST", "things?on_conflict=owner,kind,id", send, "resolution=merge-duplicates,return=minimal"); marks.forEach((k, m) -> { if (m == null) same.remove(k); else same.put(k, m); }); keep(false); Bot.host.log("sync: sent " + marks.keySet());
    }
    private static Map<String, Object> row(String key, Map<String, Object> d, boolean gone) { int i = key.indexOf('/'); Map<String, Object> m = new LinkedHashMap<>(); m.put("kind", key.substring(0, i)); m.put("id", key.substring(i + 1)); m.put("data", d); m.put("gone", gone); m.put("device", here()); return m; }
    private static void lines() throws IOException {
        for (boolean first = true; ; first = false) {
            String c = Json.s(state, "lines"); List<Map<String, Object>> got = rows(rest("GET", "lines?select=id,bot,data,at,changed&order=changed.asc&limit=500&changed=gt." + enc(c.isEmpty() ? stamp(Instant.now().minus(Duration.ofDays(30))) : from(c, first)), null, "")); if (got.isEmpty()) break; Set<Bot> any = new HashSet<>();
            for (Map<String, Object> x : got) { state.put("lines", Json.s(x, "changed")); String id = Json.s(x, "id").replace("-", ""); told.add(id); Bot b = Bot.of(Json.s(x, "bot")); Map<String, Object> d = Json.map(x.get("data")); if (b != null && d != null && b.hear(new Bot.Line(id, Json.s(d, "Who"), Json.s(d, "Text"), Bot.utc(Json.s(x, "at")).toEpochMilli(), Json.s(d, "Bad").equals("true")))) any.add(b); } keep(false); any.forEach(Bot::save); if (!any.isEmpty()) Bot.host.changed(); if (got.size() < 500) break;
        }
        if (!asked) { for (Map<String, Object> x : rows(rest("GET", "lines?select=id&order=changed.desc&limit=5000", null, ""))) told.add(Json.s(x, "id").replace("-", "")); asked = true; }
        List<Object> send = new ArrayList<>(); List<String> ids = new ArrayList<>(); for (Bot b : Bot.all()) { List<Bot.Line> l = b.lines(); for (Bot.Line x : l.subList(Math.max(0, l.size() - 120), l.size())) if (!told.contains(x.id()) && x.id().length() == 32 && send.size() < 400) { Map<String, Object> d = new LinkedHashMap<>(), m = new LinkedHashMap<>(); d.put("Who", x.who()); d.put("Text", x.who().equals("file") ? new File(x.text()).getName() : x.text()); d.put("Bad", x.bad()); String u = x.id(); m.put("id", u.substring(0, 8) + "-" + u.substring(8, 12) + "-" + u.substring(12, 16) + "-" + u.substring(16, 20) + "-" + u.substring(20)); m.put("bot", b.id); m.put("data", d); m.put("at", stamp(Instant.ofEpochMilli(x.at()))); send.add(m); ids.add(u); } }
        if (send.isEmpty()) return; rest("POST", "lines?on_conflict=owner,id", send, "resolution=ignore-duplicates,return=minimal"); told.addAll(ids);
    }

    // ---- Work: one device at a time

    /** Work begins here. FALSE: another device has it. Null: nobody can say now. */
    static Boolean begin(BotRun r, String once) {
        if (!on()) return true; Map<String, Object> w = r.work(); String job = r.job(); try {
            if (!job.isEmpty()) return Boolean.TRUE.equals(rpc("halo_hold", "p_device", here(), "p_job", job, "p_work", w, "p_seconds", LEASE)) || rows(rest("PATCH", "jobs?id=eq." + job + "&state=eq.waiting", Map.of("state", "running", "holder", here(), "until", stamp(Instant.now().plus(skew).plusSeconds(LEASE))), "return=representation")).size() == 1;
            String id = UUID.randomUUID().toString(); r.job(id); Map<String, Object> m = new LinkedHashMap<>(); m.put("id", id); m.put("bot", r.bot.id); m.put("task", Json.s(w, "Text")); m.put("state", "running"); m.put("work", r.work()); m.put("holder", here()); m.put("until", stamp(Instant.now().plus(skew).plusSeconds(LEASE))); if (once != null) m.put("once", once);
            try { rest("POST", "jobs", m, "return=minimal"); return true; } catch (No e) { if (e.code != 409) throw e; r.job(""); return false; }
        } catch (No e) { Bot.host.log("sync: begin: " + e.code + " " + e.getMessage()); if (job.isEmpty()) r.job(""); return e.code >= 500 || e.code == 429 ? null : Boolean.TRUE; } catch (IOException e) { if (job.isEmpty()) r.job(""); return null; }
    }
    /** Just before something is sent: is this work still ours? */
    static Boolean hold(BotRun r) { if (!on() || r.job().isEmpty()) return true; try { return Boolean.TRUE.equals(rpc("halo_hold", "p_device", here(), "p_job", r.job(), "p_work", r.work(), "p_seconds", LEASE)); } catch (IOException e) { return null; } }
    static void end(BotRun r, String how, String text) { if (!on() || r.job().isEmpty()) return; for (int i = 0; i < 3; i++) try { rpc("halo_leave", "p_device", here(), "p_job", r.job(), "p_state", how, "p_text", text.length() > 4000 ? text.substring(0, 4000) : text, "p_work", r.work()); break; } catch (IOException e) { Bot.host.log("sync: end: " + e.getMessage()); try { Thread.sleep(1500); } catch (InterruptedException x) { break; } } soon(); }
    /** The phone can't do this one: the laptop shall. */
    static void giveBack(BotRun r) { if (!on() || r.job().isEmpty()) return; try { rest("PATCH", "jobs?id=eq." + r.job() + "&holder=eq." + here(), Map.of("place", "windows"), "return=minimal"); } catch (IOException e) { Bot.host.log("sync: back: " + e.getMessage()); } end(r, "waiting", ""); }
    static void asks(BotRun r, Bot.Card c) {
        if (!on() || r.job().isEmpty()) return; new Thread(() -> {
            try { Map<String, Object> w = new LinkedHashMap<>(r.work()), k = new LinkedHashMap<>(); k.put("Risk", c.risk); k.put("Detail", c.detail); k.put("Words", c.words); k.put("SignIn", c.signIn); k.put("CanAlways", c.always); w.put("Card", k); rpc("halo_leave", "p_device", here(), "p_job", r.job(), "p_state", "asks", "p_text", c.ask, "p_work", w);
                while (!c.answer.isDone()) { Thread.sleep(fast ? 300 : 4000); if (c.answer.isDone()) break; List<Map<String, Object>> a = rows(rest("GET", "jobs?select=answer,holder&id=eq." + r.job(), null, "")); if (a.size() == 1 && a.get(0).get("answer") != null) c.answer.complete(Json.s(a.get(0), "answer")); } } catch (IOException e) { Bot.host.log("sync: asks: " + e.getMessage()); } catch (InterruptedException e) { return; }
            c.answer.handle((a, e) -> { new Thread(() -> { try { rest("PATCH", "jobs?id=eq." + r.job() + "&holder=eq." + here() + "&state=eq.asks", Map.of("state", "running", "question", "", "until", stamp(Instant.now().plus(skew).plusSeconds(LEASE))), "return=minimal"); } catch (IOException x) { Bot.host.log("sync: asks: " + x.getMessage()); } }).start(); return null; });
        }, "asks").start();
    }
    static void answer(String job, String a) { new Thread(() -> { try { rpc("halo_answer", "p_job", job, "p_answer", a); } catch (IOException e) { Bot.host.log("sync: answer: " + e.getMessage()); } }).start(); }
    static void halt(String job) { new Thread(() -> { try { rest("PATCH", "jobs?id=eq." + job + "&state=in.(waiting,running,asks)", Map.of("state", "stopped", "result", "Stopped by you."), "return=minimal"); soon(); } catch (IOException e) { Bot.host.log("sync: halt: " + e.getMessage()); } }).start(); }
    private static void jobs() throws IOException {
        BotRun r = Bot.run(); if (r != null && !r.job().isEmpty() && Boolean.FALSE.equals(hold(r)) && Bot.run() == r && r.began()) { Bot.host.log("sync: another device has it now"); r.lost(); }
        List<Map<String, Object>> open = rows(rest("GET", "jobs?select=id,bot,task,state,question,work,holder,answer,until&state=in.(running,asks)&order=made.asc&limit=50", null, "")); Instant now = Instant.now().plus(skew); working = false;
        for (Bot b : Bot.all()) { Map<String, Object> x = null; for (Map<String, Object> j : open) if (Json.s(j, "bot").equals(b.id) && !Json.s(j, "holder").equals(here()) && (Bot.utc(Json.s(j, "until")).isAfter(now) || Json.s(j, "state").equals("asks"))) { x = j; break; } if (x != null) working = true; b.away(x == null ? null : name(Json.s(x, "holder")), x); }
        if (!Bot.room()) return; List<Map<String, Object>> got = rows(rpc("halo_take", "p_device", here(), "p_kind", "android", "p_seconds", LEASE)); if (got.isEmpty()) return; Map<String, Object> j = got.get(0), w = Json.map(j.get("work")); w = w == null ? new LinkedHashMap<>() : w; w.put("Job", Json.s(j, "id")); if (Json.s(w, "Text").isEmpty()) w.put("Text", Json.s(j, "task")); if (Json.s(w, "Who").isEmpty()) w.put("Who", "you"); w.remove("Card"); Bot b = Bot.of(Json.s(j, "bot"));
        if (b == null) { rpc("halo_leave", "p_device", here(), "p_job", Json.s(j, "id"), "p_state", "stopped", "p_text", "This bot is not there any more.", "p_work", null); return; } String a = Json.s(j, "answer"); if (!a.isEmpty()) BotRun.did(w).add("The question to the user was answered: " + a); Bot.host.log("sync: takes “" + Json.s(w, "Text") + "” of " + b.name()); b.take(w);
    }
    /** Whether something is under way on another device, so that looking more often makes sense. */
    static volatile boolean working; static boolean fast;

    // ---- Again and again

    static Runnable soon = () -> { }; static void soon() { soon.run(); } private static final Object TURN = new Object();
    static void round() {
        if (!on()) return; synchronized (TURN) { try {
            Instant t = Instant.now(); Object there = rpc("halo_here", "p_device", here(), "p_kind", "android", "p_name", Bot.host.device()); if (there != null) skew = Duration.between(t, Bot.utc(String.valueOf(there))); List<Device> d = new ArrayList<>(); for (Map<String, Object> x : rows(rest("GET", "devices?select=id,kind,name,seen&order=seen.desc&limit=20", null, ""))) d.add(new Device(Json.s(x, "id"), Json.s(x, "kind"), Json.s(x, "name"), Bot.utc(Json.s(x, "seen")))); devices = d;
            things(); lines(); jobs(); last = System.currentTimeMillis(); problem = "";
        } catch (No e) { Bot.host.log("sync: " + e.code + " " + e.getMessage()); if (e.code == 404) problem = "The database is not set up yet."; else if (problem.isEmpty()) problem = e.getMessage(); } catch (IOException e) { problem = "No connection. It goes on by itself."; } catch (RuntimeException e) { Bot.host.log("sync: crash " + e); problem = "Something did not fit together. It tries again."; } } Bot.host.changed();
    }
}
