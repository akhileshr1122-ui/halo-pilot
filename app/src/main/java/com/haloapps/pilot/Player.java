package com.haloapps.pilot;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Carries out a routine from the laptop, step by step, in Halo's own browser and without Claude. The same steps as in the Windows app. */
final class Player {
    /** One thing in a page: a button, a link, a box, a word. */
    static final class Thing { String name = "", kind = "", id = "", value = ""; double x, y, w, h; boolean off, enabled = true, secret, text; int at; double mid() { return y + h / 2; } double centre() { return x + w / 2; } }
    interface World {
        List<Thing> see() throws InterruptedException; String place(); LocalDateTime now(); void press(Thing t, String how) throws InterruptedException; boolean write(Thing t, String text, boolean add) throws InterruptedException; boolean choose(Thing t, String option) throws InterruptedException; void keys(String k) throws InterruptedException; void web(String url) throws InterruptedException; void pause(long ms) throws InterruptedException; void settle() throws InterruptedException;
        /** TRUE, FALSE or null without an answer. "always" only counts where it was offered. */
        Boolean approve(String risk, String ask, String detail, boolean[] always) throws InterruptedException; default void sure(String risk) { } String ask(String text) throws InterruptedException; void signIn() throws InterruptedException; void show(String text); void log(String text);
        List<Map<String, String>> rows(String file) throws InterruptedException; String save(String file, List<Map<String, String>> rows) ; String file(String how, String file, String to) throws InterruptedException; void upload(Thing t, String file) throws InterruptedException; Logic logic(String name); Map<String, String> table(String name); void keep();
    }
    static final class Stuck extends RuntimeException { Stuck(String m) { super(m); } }
    static final class Ends extends RuntimeException { Ends(String m) { super(m); } }
    private static final class Next extends RuntimeException { } private static final class Leave extends RuntimeException { }
    private record Item(Map<String, Object> of, String key) { } private record Hit(String key, Thing t) { }

    private final String name; private final List<Object> steps; private final Set<String> allow, done; private final World w; private final Map<String, String> vars = Logic.map(); private final Map<String, Item> items = new LinkedHashMap<>(); private final Set<String> picked = new HashSet<>(), loose = new HashSet<>(), alike = new HashSet<>(); private final Map<String, List<Map<String, String>>> tables = new HashMap<>(); private int count; private String page = "", said = "", wrote = "";
    int did; final List<String> look = new ArrayList<>(), failed = new ArrayList<>();
    Player(String name, List<Object> steps, Set<String> allow, Set<String> done, World w) { this.name = name; this.steps = steps; this.allow = allow; this.done = done; this.w = w; }
    private static String s(Map<String, Object> o, String k) { return Json.s(o, k); } private static Map<String, Object> m(Map<String, Object> o, String k) { return Json.map(Json.get(o, k)); } private static int n(Map<String, Object> o, String k, int d) { String v = s(o, k); return v.matches("-?\\d{1,9}") ? Integer.parseInt(v) : d; }

    String run() throws InterruptedException { String end; try { all(steps); end = !said.isEmpty() ? said : did > 0 ? name + ": " + did + " done." : name + " is done."; } catch (Ends e) { end = e.getMessage(); } if (!look.isEmpty()) end += " " + look.size() + (look.size() == 1 ? " needs you." : " need you."); if (!failed.isEmpty()) end += " " + failed.size() + " did not work."; return end; }
    /** What the phone cannot do, or "". Asked before a routine is kept. */
    static String cannot(Object n) {
        if (n instanceof List<?> l) { for (Object x : l) { String c = cannot(x); if (!c.isEmpty()) return c; } return ""; } Map<String, Object> o = Json.map(n); if (o == null) return ""; String d = s(o, "do"); if (d.equals("open")) return "It opens programs on the laptop."; if (d.equals("shop")) return "It asks a connected shop, and the phone has no shops yet.";
        if (!d.isEmpty() && !d.matches("web|click|type|choose|tick|keys|read|set|wait|pause|each|rows|if|while|ask|say|stop|decide|case|map|pick|loop|next|leave|try|add|save|file|upload|check")) return "It has a step that this version does not know: " + d + "."; List<Object> in = new ArrayList<>(); in.add(Json.get(o, "steps")); in.add(Json.get(o, "else")); if (m(o, "cases") != null) in.addAll(m(o, "cases").values()); for (Object x : in) { String c = cannot(x); if (!c.isEmpty()) return c; } return "";
    }
    private String value(String k) { String v = vars.get(k); if (v != null) return v; int i = k.indexOf('.'); if (i > 0 && loose.contains(k.substring(0, i).toLowerCase(Locale.ROOT))) return ""; return Logic.date(k, w.now()); }
    private String fill(String t) { return fill(t, false); }
    private String fill(String t, boolean regex) { return Logic.fill(t, k -> { String v = value(k); if (v == null) throw new Stuck("There is no value for {" + k + "}."); return regex ? Pattern.quote(v) : v; }); }
    private boolean is(String t) { try { return Expr.is(t, this::value, w.now()); } catch (Expr.Unclear | Expr.Wrong e) { throw new Stuck(e.getMessage() + "."); } }
    private void all(Object list) throws InterruptedException { List<Object> l = Json.list(list); if (l == null) return; for (Object x : l) { w.pause(0); if (++count > 20_000) throw new Stuck("This goes on forever."); one(Json.map(x)); } }
    private boolean round(Object l) throws InterruptedException { try { all(l); return true; } catch (Next e) { return true; } catch (Leave e) { return false; } }
    private void set(String n, Map<String, String> row) { vars.keySet().removeIf(k -> k.toLowerCase(Locale.ROOT).startsWith(n.toLowerCase(Locale.ROOT) + ".")); for (Map.Entry<String, String> e : row.entrySet()) vars.put(n + "." + e.getKey(), e.getValue()); }

    // ---- Finding things

    private static String low(String s) { return s.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT); } private static String bare(String s) { return low(s).replaceAll("[: *]+$", ""); }
    private static boolean kind(String want, Thing t) { String k = t.kind; return want.isEmpty() || k.equals(want) || want.matches("button|menu item|link") && k.matches("button|link|menu item|tab") || want.equals("tab") && k.matches("button|link") || want.matches("box|text box|field") && (t.text || k.equals("number box")) || want.matches("cell|text") && k.matches("row|text|cell"); }
    static String row(Thing t, List<Thing> all) { List<Thing> l = new ArrayList<>(); for (Thing o : all) if (o != t && !o.secret && o.h < 200 && Math.abs(o.mid() - t.mid()) < Math.max(6, Math.min(o.h, t.h) / 2) && !(o.name.isEmpty() && o.value.isEmpty())) l.add(o); l.sort(Comparator.comparingDouble(o -> o.x)); List<String> r = new ArrayList<>(); for (Thing o : l) { String x = o.text || o.name.isEmpty() ? (o.name + " " + o.value).trim() : o.name; if (x.length() < 200 && !r.contains(x) && r.size() < 30) r.add(x); } return String.join(" | ", r); }
    static String near(Thing t, List<Thing> all) {
        Thing left = null, above = null; for (Thing o : all) { if (!o.kind.matches("text|label|column") || o.name.length() < 2 || o.name.length() > 79) continue; if (Math.abs(o.mid() - t.mid()) < Math.max(8, t.h / 2) && o.x + o.w <= t.x + 6 && (left == null || o.x + o.w > left.x + left.w)) left = o; if (o.y + o.h <= t.y + 4 && t.y - (o.y + o.h) < 60 && o.x < t.x + t.w && o.x + o.w > t.x && (above == null || o.y + o.h > above.y + above.h)) above = o; }
        return left != null && (above == null || t.x - (left.x + left.w) < 160) ? left.name : above == null ? "" : above.name;
    }
    private static Pattern pattern(String p) { return Pattern.compile(p, Pattern.CASE_INSENSITIVE); }
    private List<Thing> find(Map<String, Object> at, List<Thing> all) {
        String kind = s(at, "kind"), id = fill(s(at, "id")), name = low(fill(s(at, "name"))), near = bare(fill(s(at, "near"))), col = fill(s(at, "column")); Pattern like = s(at, "like").isEmpty() ? null : pattern(fill(s(at, "like"), true)), row = s(at, "row").isEmpty() ? null : pattern(fill(s(at, "row"), true)); Thing h = null; if (!col.isEmpty()) for (Thing t : all) if (bare(t.name).equals(bare(col))) { h = t; break; }
        List<Thing> l = new ArrayList<>(); for (Thing t : all) {
            if (!kind(kind, t) || !id.isEmpty() && !t.id.equals(id) || !name.isEmpty() && !low(t.name).equals(name)) continue; if (like != null && !like.matcher(t.name).find() && !(!t.text && t.name.isEmpty() && like.matcher(t.value).find())) continue; if (row != null && !row.matcher(row(t, all)).find()) continue; if (!near.isEmpty() && !bare(near(t, all)).equals(near) && !bare(t.name).equals(near)) continue;
            if (!col.isEmpty() && (h == null || t.y <= h.y + h.h / 2 || Math.abs(t.centre() - h.centre()) >= Math.max(t.w, h.w) / 2 && Math.abs(t.x - h.x) >= 8)) continue; l.add(t);
        }
        l.sort(Comparator.<Thing>comparingDouble(t -> t.y).thenComparingDouble(t -> t.x)); if (kind.isEmpty() && l.stream().anyMatch(t -> !t.kind.matches("text|picture"))) l.removeIf(t -> t.kind.matches("text|picture")); int k = n(at, "nth", 0); return k <= 0 ? l : k <= l.size() ? new ArrayList<>(l.subList(k - 1, k)) : new ArrayList<>();
    }
    private List<Thing> found(Map<String, Object> at, List<Thing> all) { String i = s(at, "item"); if (i.isEmpty()) return find(at, all); Item it = items.get(i.toLowerCase(Locale.ROOT)); if (it == null) throw new Stuck("There is no item " + i + " here."); List<Thing> l = new ArrayList<>(); for (Hit h : keys(it.of, all)) if (h.key.equals(it.key)) l.add(h.t); return l; }
    /** The things of a list, each with what tells it from the others. */
    private List<Hit> keys(Map<String, Object> of, List<Thing> all) {
        Pattern like = s(of, "like").isEmpty() ? null : pattern(fill(s(of, "like"), true)); java.util.function.Function<Thing, String> nm = t -> { if (like != null) { Matcher m = like.matcher(t.name); if (m.find() && m.groupCount() > 0 && m.group(1) != null && !m.group(1).isEmpty()) return m.group(1); } return t.name; }; String id = Json.write(of);
        if (!alike.contains(id)) { Map<String, Object> whole = new LinkedHashMap<>(of); whole.remove("row"); whole.remove("nth"); Set<String> seen = new HashSet<>(); for (Thing t : find(whole, all)) if (!seen.add(nm.apply(t))) { alike.add(id); break; } } List<Thing> l = find(of, all); List<Hit> o = new ArrayList<>(); if (!alike.contains(id)) { for (Thing t : l) o.add(new Hit(nm.apply(t), t)); return o; }
        List<String> rows = new ArrayList<>(), shorts = new ArrayList<>(); for (Thing t : l) { String r = row(t, all), x = r; for (String p : r.split(" \\| ")) if (p.matches(".*\\d.*")) { x = p; break; } rows.add(r); shorts.add(x); } boolean clear = new HashSet<>(shorts).size() == shorts.size(); for (int i = 0; i < l.size(); i++) o.add(new Hit(clear ? shorts.get(i) : rows.get(i), l.get(i))); return o;
    }
    private Map<String, String> fields(Map<String, Object> f, Thing t, List<Thing> all) {
        Map<String, String> o = new LinkedHashMap<>(); if (f == null) return o; for (Map.Entry<String, Object> e : f.entrySet()) { Map<String, Object> c = Json.map(e.getValue()); String col = c != null ? s(c, "column") : String.valueOf(e.getValue()), x = c != null && col.isEmpty() ? t.name + " | " + row(t, all) : cell(t, col, all); if (c != null && !s(c, "match").isEmpty()) { Matcher g = pattern(s(c, "match")).matcher(x); x = !g.find() ? "" : g.groupCount() > 0 ? String.valueOf(g.group(1)) : g.group(); } o.put(e.getKey(), x.trim()); } return o;
    }
    private static String cell(Thing t, String col, List<Thing> all) { Thing h = null; for (Thing x : all) if (x.y < t.y && x.kind.matches("column|text|cell|button|link") && bare(x.name).equals(bare(col)) && (h == null || x.y > h.y)) h = x; if (h == null) throw new Stuck("There is no column “" + col + "”."); Thing b = null; double best = 1e9; for (Thing x : all) { if (x.secret || x.h >= 200 || Math.abs(x.mid() - t.mid()) >= Math.max(6, Math.min(x.h, t.h) / 2) || Math.abs(x.centre() - h.centre()) >= Math.max(x.w, h.w) / 2 && Math.abs(x.x - h.x) >= 8) continue; double d = Math.abs(x.x - h.x) + (x.kind.matches("text|cell") ? 0 : 1); if (d < best) { best = d; b = x; } } return b == null ? "" : b.value.isEmpty() ? b.name : b.value; }
    private boolean signIn(List<Thing> all) throws InterruptedException { boolean s = false; for (Thing t : all) s |= t.secret && !t.off; if (!s) return false; w.signIn(); return true; }
    private Thing need(Map<String, Object> at) throws InterruptedException {
        List<Thing> l = new ArrayList<>(); boolean signed = false; for (int ms = 0; ; ms += 400) {
            List<Thing> all = w.see(); l = found(at, all); l.removeIf(t -> !t.enabled); if (l.size() > 1) { List<Thing> on = new ArrayList<>(l); on.removeIf(t -> t.off); if (!on.isEmpty()) l = on; Set<String> d = new HashSet<>(); for (Thing t : l) d.add(t.kind + low(t.name) + row(t, all)); if (d.size() == 1) l = l.subList(0, 1); }
            if (l.size() == 1) return l.get(0); if (ms >= 5000 && !signed && signIn(all)) { signed = true; ms = 0; } if (ms >= 25_000) break; w.pause(400);
        }
        throw new Stuck(l.isEmpty() ? "I can't find " + tell(at) + "." : "There are " + l.size() + " of " + tell(at) + ", and I don't know which one.");
    }
    private String tell(Map<String, Object> o) { String i = s(o, "item"), x = !i.isEmpty() ? "{" + i + "}" : !s(o, "name").isEmpty() ? "“" + s(o, "name") + "”" : !s(o, "like").isEmpty() ? "“" + s(o, "like").replaceAll("\\(?\\\\d\\+?\\)?", "123").replaceAll("[\\\\()^$]", "") + "”" : !s(o, "near").isEmpty() ? "“" + s(o, "near") + "”" : ""; x = (s(o, "kind") + " " + x).trim(); try { return fill(x); } catch (Stuck e) { return x; } }
    private String about() { List<String> l = new ArrayList<>(); for (Map.Entry<String, Item> e : items.entrySet()) if (!picked.contains(e.getKey())) l.add(e.getValue().key); return l.isEmpty() ? w.place() : String.join(", ", l.subList(Math.max(0, l.size() - 2), l.size())); }

    // ---- Doing things

    private void allowed(String risk, String label) throws InterruptedException {
        if (risk.isEmpty()) return; String key = risk + ":" + low(label); boolean may = risk.equals(Rules.SEND) || risk.equals(Rules.SETTINGS); if (may && allow.contains(key)) return; boolean[] always = {false}; Boolean yes = w.approve(risk, label + "?", name + ": " + about(), may ? always : null);
        if (yes == null) throw new Ends("I stopped at “" + label + "”, because it needs your yes."); if (!yes) throw new Ends("Okay, I stopped there."); if (always[0] && may) { allow.add(key); w.keep(); }
    }
    static final Pattern SECRET = Pattern.compile("\\b(?:password|passcode|passwort|mot de passe|pin|cvv|cvc|security code|card number|one[- ]time|otp|verification code|social insurance|account number)\\b", Pattern.CASE_INSENSITIVE);
    private static boolean card(String t) { String d = t.replaceAll("[ -]", ""); if (!d.matches("(?:4\\d{15}|5[1-5]\\d{14}|2[2-7]\\d{14}|3[47]\\d{13}|6\\d{15})")) return false; int s = 0; for (int i = 0; i < d.length(); i++) { int n = d.charAt(d.length() - 1 - i) - '0'; if (i % 2 == 1) { n *= 2; if (n > 9) n -= 9; } s += n; } return s % 10 == 0; }

    private void one(Map<String, Object> s) throws InterruptedException {
        String d = s(s, "do"), as = s(s, "as"); Map<String, Object> at = m(s, "at"); Object in = Json.get(s, "steps"), other = Json.get(s, "else");
        switch (d) {
            case "web" -> { String u = fill(s(s, "url")); if (!u.matches("(?i)https?://.*")) throw new Stuck(u + " is no web address."); w.show("Opening the page"); page = u; w.web(u); w.settle(); }
            case "click" -> { Thing t = need(at); if (t.secret) throw new Stuck("That is a password box."); String r = Rules.risk(t.name, "", t.kind.matches("button|link|menu item"), t.kind.matches("check box|choice"), ""); if (r.isEmpty()) r = Rules.claim(s(s, "risk"), t.name); allowed(r, t.name.isEmpty() ? tell(at) : t.name); if (!r.isEmpty()) w.sure(r); String how = s(s, "how"); w.press(t, how.matches("double|right") ? how : "left"); wrote = ""; w.settle(); }
            case "type" -> { Thing t = need(at); String x = fill(s(s, "text")); if (t.secret || SECRET.matcher(t.name).find()) throw new Ends("That is a password box. Please type it yourself, then start me again."); if (card(x)) throw new Ends("That looks like a card number. I never type those."); if (!w.write(t, x, s(s, "add").equals("true"))) throw new Stuck(tell(at) + " did not take the text."); wrote = t.name.isEmpty() ? "box" : t.name; }
            case "choose" -> { Thing t = need(at); String x = fill(s(s, "option")); if (!w.choose(t, x)) throw new Stuck("I can't choose " + x + " in " + tell(at) + "."); w.settle(); }
            case "tick" -> { Thing t = need(at); if (t.value.equals("on") == s(s, "on").equals("false")) { w.press(t, "left"); w.settle(); } }
            case "keys" -> { String k = fill(s(s, "keys")).toLowerCase(Locale.ROOT); allowed(k.equals("ctrl+enter") || k.equals("enter") && !wrote.isEmpty() && !Rules.searchBox(wrote, "") ? Rules.SEND : "", "Press " + k); w.keys(k); if (k.contains("enter")) wrote = ""; w.settle(); }
            case "read" -> { Thing t = need(at); if (t.secret) throw new Stuck("I never read password boxes."); String x = t.value.isEmpty() ? t.name : t.value; if (!s(s, "match").isEmpty()) { Matcher g = pattern(s(s, "match")).matcher(x); if (!g.find()) throw new Stuck(tell(at) + " says “" + x + "”, and that is not what I look for."); x = g.groupCount() > 0 ? String.valueOf(g.group(1)) : g.group(); } vars.put(as, x.trim()); }
            case "set" -> { String e = s(s, "value"); if (e.isEmpty()) vars.put(as, fill(s(s, "text"))); else try { vars.put(as, Expr.text(e, this::value, w.now())); } catch (Expr.Unclear | Expr.Wrong x) { throw new Stuck(x.getMessage() + "."); } }
            case "decide" -> {
                Logic g = w.logic(s(s, "logic")); if (g == null) throw new Stuck("There is no logic “" + s(s, "logic") + "”."); Map<String, String> given = new HashMap<>(); for (Map.Entry<String, Object> e : m(s, "with").entrySet()) { String t = String.valueOf(e.getValue()); boolean miss = false; for (String n : Expr.names(t)) { int i = n.indexOf('.'); miss |= i > 0 && vars.containsKey(n.substring(0, i)) && value(n) == null; } if (!miss) given.put(e.getKey(), fill(t)); }
                Logic.Result z = g.decide(given, w.now()); set(as, z.then()); loose.add(as.toLowerCase(Locale.ROOT)); vars.put(as, z.action()); vars.put(as + ".action", z.action()); vars.put(as + ".why", z.why()); w.log("routine: " + about() + ": " + z.action() + ", rule " + (z.rule() + 1) + ": " + z.why()); if (z.action().equalsIgnoreCase(Logic.DOUBT)) look.add(about() + ": " + z.why());
            }
            case "case" -> { String v = fill(s(s, "of")).trim(); Object hit = null; boolean any = false; for (Map.Entry<String, Object> e : m(s, "cases").entrySet()) for (String k : e.getKey().split(",")) if (!any && k.trim().equalsIgnoreCase(v)) { any = true; hit = e.getValue(); } if (any) all(hit); else if (other != null) all(other); else if (!v.equalsIgnoreCase(Logic.DOUBT)) look.add(about() + ": nothing is planned for “" + v + "”"); }
            case "map" -> { String x = fill(s(s, "text")).trim(), tn = s(s, "table"); Map<String, String> t = w.table(tn); String y = t.get(x); if (y == null) { if (other instanceof String e) y = fill(e); else { y = w.ask("What is “" + x + "” in " + tn + "?").trim(); if (y.isEmpty()) throw new Stuck("“" + x + "” is not in the table " + tn + "."); t.put(x, y); w.keep(); } } vars.put(as, y); }
            case "pick" -> pick(s, as, other);
            case "loop" -> { BigDecimal k = Expr.num(fill(s(s, "times"))); if (k == null) throw new Stuck("“" + fill(s(s, "times")) + "” is no number."); if (k.intValue() > 5000) throw new Stuck("That is more than 5000 times."); for (int i = 0; i < k.intValue(); i++) { if (!as.isEmpty()) vars.put(as, String.valueOf(n(s, "from", 1) + i)); if (!round(in)) break; } }
            case "next" -> throw new Next(); case "leave" -> throw new Leave();
            case "try" -> { int most = Math.max(1, Math.min(20, n(s, "times", 1))); for (int i = 1; ; i++) try { all(in); break; } catch (Stuck e) { w.log("routine: try " + i + ": " + e.getMessage()); vars.put("problem", e.getMessage()); if (i < most) { w.pause(n(s, "wait", 2) * 1000L); continue; } if (other != null) { all(other); break; } throw e; } }
            case "add" -> { Map<String, String> r = new LinkedHashMap<>(); for (Map.Entry<String, Object> e : m(s, "row").entrySet()) r.put(e.getKey(), fill(String.valueOf(e.getValue()))); tables.computeIfAbsent(fill(s(s, "to")).toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(r); }
            case "save" -> { String f = w.save(fill(s(s, "file")), tables.getOrDefault(fill(s(s, "rows")).toLowerCase(Locale.ROOT), List.of())); if (!as.isEmpty()) vars.put(as, f); }
            case "file" -> { String f = w.file(s(s, "how"), fill(s(s, "file")), fill(s(s, "to"))); if (!as.isEmpty()) vars.put(as, f); }
            case "upload" -> { Thing t = need(at); w.upload(t, fill(s(s, "file"))); w.settle(); }
            case "check" -> { if (!is(s(s, "when"))) throw new Stuck(fill(s(s, "text"))); }
            case "pause" -> w.pause(Math.max(0, Math.min(600, n(s, "seconds", 2))) * 1000L);
            case "wait" -> { boolean gone = s(s, "gone").equals("true"); int most = Math.max(1, Math.min(3600, n(s, "most", 60))); for (int ms = 0; !found(at, w.see()).isEmpty() == gone; ms += 500) { if (ms >= most * 1000) throw new Stuck(tell(at) + (gone ? " does not go away." : " does not come.")); w.pause(500); } }
            case "if" -> { boolean yes = false; String c = s(s, "when"); if (!c.isEmpty()) yes = is(c); else if (at != null) { for (int ms = 0; ms <= n(s, "most", 2) * 1000; ms += 400) { if (!found(at, w.see()).isEmpty()) { yes = true; break; } w.pause(400); } if (s(s, "gone").equals("true")) yes = !yes; } else { String v = fill(s(s, "var")); if (vars.containsKey(v)) v = vars.get(v); yes = pattern(s(s, "is")).matcher(v).find(); } if (yes) all(in); else if (other != null) all(other); }
            case "while" -> { int k = 0; String c = s(s, "when"); while (!c.isEmpty() ? is(c) : !found(at, w.see()).isEmpty()) { if (++k > 500) throw new Stuck("This goes on forever."); if (!round(in)) break; w.settle(); } }
            case "each" -> each(s, as, in);
            case "rows" -> {
                String tab = s(s, "table"); List<Map<String, String>> rows = !tab.isEmpty() ? new ArrayList<>(tables.getOrDefault(fill(tab).toLowerCase(Locale.ROOT), List.of())) : w.rows(fill(s(s, "file"))); int k = 0, most = n(s, "most", 100_000); boolean once = s(s, "once").equals("true"); String file = s(s, "file").replaceAll("^.*[/\\\\]", "");
                for (Map<String, String> r : rows) { String key = file + ": " + String.join(" | ", r.values()); if (once && done.contains(key)) continue; if (k >= most) break; set(as, r); vars.put(as, r.isEmpty() ? "" : r.values().iterator().next()); if (!s(s, "when").isEmpty() && !is(s(s, "when"))) continue; w.show(++k + " of " + Math.min(most, rows.size())); try { if (!round(in)) break; } catch (Stuck e) { if (!s(s, "problem").equals("skip")) throw e; failed.add(vars.get(as) + ": " + e.getMessage()); continue; } did++; if (once) { done.add(key); w.keep(); } }
            }
            case "ask" -> { String x = w.ask(fill(s(s, "text"))).trim(); if (x.isEmpty()) throw new Ends("I stopped, because I got no answer."); vars.put(as, x); }
            case "say" -> said = fill(s(s, "text")); case "stop" -> throw new Ends(fill(s(s, "text"))); default -> throw new Stuck("I don't know the step “" + d + "”.");
        }
    }

    private void pick(Map<String, Object> s, String as, Object other) throws InterruptedException {
        Map<String, Object> of = m(s, "of"), f = m(s, "fields"); String best = s(s, "best"), no = ""; List<String> ks = new ArrayList<>(); List<Map<String, String>> vs = new ArrayList<>();
        if (of != null) { List<Hit> k = List.of(); for (int ms = 0; ms < 25_000 && (k = keys(of, w.see())).isEmpty(); ms += 400) w.pause(400); w.settle(); List<Thing> see = w.see(); for (Hit h : keys(of, see)) { ks.add(h.key); vs.add(fields(f, h.t, see)); } } else { List<Map<String, String>> l = tables.get(fill(s(s, "table")).toLowerCase(Locale.ROOT)); if (l == null) throw new Stuck("There is no list “" + s(s, "table") + "”."); for (int i = 0; i < l.size(); i++) { ks.add(String.valueOf(i)); vs.add(l.get(i)); } }
        int win = -1; Comparable<?> top = null; for (int i = 0; i < ks.size(); i++) {
            set(as, vs.get(i)); vars.put(as, ks.get(i)); try { if (!s(s, "when").isEmpty() && !Expr.is(s(s, "when"), this::value, w.now())) continue; } catch (Expr.Unclear e) { no = e.getMessage(); continue; } catch (Expr.Wrong e) { throw new Stuck(e.getMessage()); } if (best.isEmpty()) { win = i; break; }
            Map<String, String> v = Logic.map(); v.putAll(vs.get(i)); String b = v.getOrDefault(best, ""); BigDecimal n = Expr.num(b); LocalDateTime t = Expr.date(b); if (n == null && t == null) { no = best + " of " + ks.get(i) + " is “" + b + "”"; continue; } if (top != null && (top instanceof BigDecimal) != (n != null)) throw new Stuck("I can't compare the " + best + " of these."); int c = top == null ? -1 : n != null ? n.compareTo((BigDecimal) top) : t.compareTo((LocalDateTime) top); if (top != null && s(s, "order").equals("highest")) c = -c; if (c < 0) { top = n != null ? n : t; win = i; }
        }
        vars.remove(as); if (win < 0) { if (other != null) { all(other); return; } throw new Stuck(ks.isEmpty() ? "There is nothing to pick from." : "None of the " + ks.size() + " fits" + (no.isEmpty() ? "" : ": " + no) + "."); } set(as, vs.get(win)); vars.put(as, ks.get(win)); if (of != null) { items.put(as.toLowerCase(Locale.ROOT), new Item(of, ks.get(win))); picked.add(as.toLowerCase(Locale.ROOT)); } w.log("routine: picked " + ks.get(win) + " of " + ks.size());
    }

    private void each(Map<String, Object> s, String as, Object in) throws InterruptedException {
        Map<String, Object> of = m(s, "of"), there = m(s, "there"), next = m(s, "next"); boolean once = s(s, "once").equals("true"), signed = false, skip = s(s, "problem").equals("skip"); int most = n(s, "most", 1000), pages = 0, k = 0, first = -1; Set<String> did_ = new HashSet<>(); String home = page, low = as.toLowerCase(Locale.ROOT);
        while (k < most) {
            List<Hit> l = new ArrayList<>(); for (int ms = 0; ; ms += 400) {
                List<Thing> see = w.see(); l = keys(of, see); l.removeIf(h -> did_.contains(h.key) || once && done.contains(name + "/" + h.key)); boolean here = !find(there, see).isEmpty(); if (here && (!l.isEmpty() || ms >= 1200)) break;
                if (ms >= 5000 && !signed && signIn(see)) { signed = true; ms = 0; } if (ms >= 15_000) throw new Stuck(k > 0 ? "I am not back at the list. " + k + " of " + first + " are done." : "I can't find the list with " + tell(there) + "."); w.pause(400);
            }
            if (first < 0) { first = l.size(); w.log("routine: " + first + " to do"); }
            if (l.isEmpty()) { if (next == null || pages >= 100) break; List<Thing> n = find(next, w.see()); n.removeIf(t -> !t.enabled); if (n.isEmpty()) break; pages++; w.press(n.get(0), "left"); w.settle(); w.pause(600); int fresh = 0; for (Hit h : keys(of, w.see())) if (!did_.contains(h.key)) fresh++; if (fresh == 0) break; first += fresh; continue; }
            String key = l.get(0).key; List<Thing> now = w.see(); Thing t = l.get(0).t; for (Hit h : keys(of, now)) if (h.key.equals(key)) t = h.t; did_.add(key); set(as, fields(m(s, "fields"), t, now)); items.put(low, new Item(of, key)); vars.put(as, key); vars.put(as + ".row", row(t, now)); if (!s(s, "when").isEmpty() && !is(s(s, "when"))) continue; w.show(key + ": " + ++k + " of " + Math.max(first, k)); w.log("routine: " + k + " of " + Math.max(first, k) + ": " + key);
            boolean on; try { on = round(in); } catch (Stuck e) { if (!skip || failed.size() >= 25) throw e; w.log("routine: skips " + key + ": " + e.getMessage()); failed.add(key + ": " + e.getMessage()); if (find(there, w.see()).isEmpty()) { if (home.isEmpty()) throw e; w.web(home); w.settle(); } continue; }
            did++; if (once) { done.add(name + "/" + key); w.keep(); } if (!on) break; w.settle();
        }
        items.remove(low);
    }
}
