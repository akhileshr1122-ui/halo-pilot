using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>
/// The user's devices together. Signed in with Google or Microsoft, bots, automations, rules and conversations are the same on all of them, and work that one device can't go on with is taken over by another.
/// Only the user's own rows can be seen with their sign-in. Never shared: passwords, the browser's sign-ins, keys of shops and of AIs.
/// </summary>
public static class Sync
{
    static string Url => Program.Testing && Environment.GetEnvironmentVariable("HALO_CLOUD") is { Length: > 0 } t ? t : "https://josnmcfhwgjbgblitqqb.supabase.co";
    // This key only says which project it is. What somebody may see is decided by their sign-in.
    const string Public = "sb_publishable_nd317zX55mGqKU_efpc-2Q_XDeN_dX2"; public const int Port = 47831;
    sealed class Session { public string Access { get; set; } = ""; public string Refresh { get; set; } = ""; public DateTime Until { get; set; } public string Email { get; set; } = ""; public string User { get; set; } = ""; }
    /// <summary>What was the same here and there the last time, so that a change on one side is known as one.</summary>
    sealed class State { public string Device { get; set; } = Guid.NewGuid().ToString(); public string User { get; set; } = ""; public string Things { get; set; } = ""; public string Lines { get; set; } = ""; public Dictionary<string, string> Same { get; set; } = new(); }
    public sealed class Device { public string Id = "", Kind = "", Name = ""; public DateTime Seen; public bool On => DateTime.UtcNow + skew - Seen < TimeSpan.FromSeconds(100); public bool Here => Id == state.Device; }
    /// <summary>The sign-in has ended, or the server said no.</summary>
    public sealed class No : Exception { public int Code; public No(int code, string m) : base(m) => Code = code; }

    static readonly HttpClient web = new() { Timeout = TimeSpan.FromSeconds(20) }; static readonly byte[] Salt = Encoding.UTF8.GetBytes("Halo devices"); static readonly string lockFile = Path.Combine(Log.Home, "account.dat"), stateFile = Path.Combine(Log.Home, "sync.json");
    static readonly object gate = new(), turn = new(); static Session? me; static State state = new(); static bool read; static TimeSpan skew; static List<Device> devices = new(); static HashSet<string>? told;
    public static event Action? Changed; public static string Problem { get; private set; } = ""; public static DateTime Last { get; private set; } public static bool Signing { get; private set; }
    public static bool On { get { Read(); return me != null; } } public static string Email { get { Read(); return me?.Email ?? ""; } } public static List<Device> Devices { get { lock (gate) return devices.ToList(); } } public static string Here { get { Read(); return state.Device; } }
    public static string Name(string id) => Devices.FirstOrDefault(d => d.Id == id) is { } d ? d.Name : "Another device";

    static void Read()
    {
        lock (gate)
        {
            if (read) return; read = true; try { state = JsonSerializer.Deserialize<State>(File.ReadAllText(stateFile)) ?? new(); } catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { }
            try { if (File.Exists(lockFile)) me = JsonSerializer.Deserialize<Session>(ProtectedData.Unprotect(File.ReadAllBytes(lockFile), Salt, DataProtectionScope.CurrentUser)); } catch (Exception e) when (e is IOException or JsonException or CryptographicException or UnauthorizedAccessException) { Log.Write("sync: " + e.Message); }
        }
    }
    static void Keep(bool account) { lock (gate) try { Directory.CreateDirectory(Log.Home); File.WriteAllText(stateFile + ".new", JsonSerializer.Serialize(state)); File.Move(stateFile + ".new", stateFile, true); if (!account) return; if (me == null) File.Delete(lockFile); else File.WriteAllBytes(lockFile, ProtectedData.Protect(JsonSerializer.SerializeToUtf8Bytes(me), Salt, DataProtectionScope.CurrentUser)); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("sync: not saved: " + e.Message); } }

    // ---- Signing in

    static string B64(byte[] b) => Convert.ToBase64String(b).TrimEnd('=').Replace('+', '-').Replace('/', '_');
    static CancellationTokenSource? asking; static string lately = "";
    /// <summary>The page where the user signs in. Halo Bot sees no password: it only gets told that they did.</summary>
    public static string Page(string provider, string challenge) => $"{Url}/auth/v1/authorize?provider={provider}&redirect_to={Uri.EscapeDataString($"http://localhost:{Port}/signed-in")}&code_challenge={challenge}&code_challenge_method=s256{(provider == "google" ? "&prompt=select_account" : "&scopes=email")}";
    public static void SignIn(string provider, Action<string>? open = null) => Task.Run(() =>
    {
        asking?.Cancel(); var stop = asking = new CancellationTokenSource(TimeSpan.FromMinutes(6)); Signing = true; Problem = ""; Changed?.Invoke(); var verifier = B64(RandomNumberGenerator.GetBytes(48));
        try
        {
            using var l = new HttpListener(); l.Prefixes.Add($"http://localhost:{Port}/"); for (int i = 0; ; i++) try { l.Start(); break; } catch (HttpListenerException) when (i < 6) { Thread.Sleep(300); } using var _ = stop.Token.Register(() => { try { l.Stop(); } catch (ObjectDisposedException) { } });
            var page = Page(provider, B64(SHA256.HashData(Encoding.ASCII.GetBytes(verifier)))); if (open != null) open(page); else Process.Start(new ProcessStartInfo(page) { UseShellExecute = true });
            while (true)
            {
                HttpListenerContext c; try { c = l.GetContext(); } catch (Exception e) when (e is HttpListenerException or ObjectDisposedException or InvalidOperationException) { throw new No(0, stop == asking ? "The sign-in took too long. Try again." : ""); }
                var code = c.Request.QueryString["code"]; var bad = c.Request.QueryString["error_description"] ?? c.Request.QueryString["error"]; bool ours = c.Request.Url!.AbsolutePath == "/signed-in" && (code != null || bad != null);
                var b = Encoding.UTF8.GetBytes($"<!doctype html><html lang=en><meta charset=utf-8><title>Halo Bot</title><body style=\"margin:0;height:100vh;display:grid;place-items:center;background:#0b0d13;color:#f1f3f8;font:18px Segoe UI,sans-serif;text-align:center\"><div><h1 style=\"font-size:28px\">{(!ours ? "Halo Bot" : bad != null ? "That did not work" : "You are signed in")}</h1><p>{(!ours ? "" : bad != null ? WebUtility.HtmlEncode(bad) : "You can close this page and go back to Halo Bot.")}</p></div>"); c.Response.StatusCode = ours ? 200 : 404; c.Response.ContentType = "text/html; charset=utf-8"; c.Response.OutputStream.Write(b); c.Response.Close();
                if (!ours) continue; if (bad != null) throw new No(0, Eyes.Clean(bad, 200)); Take(Auth("pkce", new JsonObject { ["auth_code"] = code, ["code_verifier"] = verifier })); break;
            }
            Log.Write("sync: signed in"); Signing = false; Changed?.Invoke(); Soon();
        }
        catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException or HttpListenerException or System.ComponentModel.Win32Exception) { if (stop != asking) return; Log.Write("sync: not signed in: " + e.Message); Problem = e.Message.Contains("provider is not enabled") ? "This way of signing in is not turned on in Supabase yet." : e.Message; Signing = false; Changed?.Invoke(); }
    });
    public static void Cancel() { asking?.Cancel(); Signing = false; Changed?.Invoke(); }
    /// <summary>Everything stays on this computer; it only is no longer shared.</summary>
    public static void SignOut() { var a = me?.Access; lock (gate) { me = null; devices = new(); state.Same.Clear(); state.Things = state.Lines = ""; } Keep(true); Log.Write("sync: signed out"); Changed?.Invoke(); if (a != null) Task.Run(() => { try { using var q = new HttpRequestMessage(HttpMethod.Post, Url + "/auth/v1/logout?scope=local"); q.Headers.Add("apikey", Public); q.Headers.Authorization = new AuthenticationHeaderValue("Bearer", a); web.Send(q).Dispose(); } catch (Exception e) when (e is HttpRequestException or TaskCanceledException) { } }); }
    static JsonNode Auth(string grant, JsonObject body) { using var q = new HttpRequestMessage(HttpMethod.Post, $"{Url}/auth/v1/token?grant_type={grant}") { Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json") }; q.Headers.Add("apikey", Public); return Read(q)!; }
    static void Take(JsonNode a)
    {
        var s = new Session { Access = a["access_token"]!.ToString(), Refresh = a["refresh_token"]!.ToString(), Until = DateTime.UtcNow.AddSeconds(a["expires_in"]?.GetValue<double>() ?? 3600), Email = a["user"]?["email"]?.ToString() ?? me?.Email ?? "", User = a["user"]?["id"]?.ToString() ?? me?.User ?? "" };
        lock (gate) { Read(); if (state.User.Length > 0 && state.User != s.User) { state.Same.Clear(); state.Things = state.Lines = ""; } state.User = s.User; me = s; } Keep(true);
    }
    static readonly object fresh = new();
    static string Token() { Read(); lock (fresh) { var s = me ?? throw new No(401, "Not signed in."); if (s.Until - DateTime.UtcNow > TimeSpan.FromSeconds(70)) return s.Access; try { Take(Auth("refresh_token", new JsonObject { ["refresh_token"] = s.Refresh })); } catch (No e) when (e.Code is 400 or 401 or 403) { lock (gate) me = null; Keep(true); Problem = "Please sign in again."; Changed?.Invoke(); throw; } return me!.Access; } }

    static JsonNode? Read(HttpRequestMessage q) { using var r = web.Send(q); var t = new StreamReader(r.Content.ReadAsStream(), Encoding.UTF8).ReadToEnd(); if (r.IsSuccessStatusCode) return t.Length == 0 ? null : JsonNode.Parse(t); string why = ""; try { var e = JsonNode.Parse(t); why = (e?["msg"] ?? e?["message"] ?? e?["error_description"])?.ToString() ?? ""; } catch (JsonException) { } throw new No((int)r.StatusCode, why.Length > 0 ? why : $"The server said {(int)r.StatusCode}."); }
    static JsonNode? Rest(HttpMethod how, string path, JsonNode? body = null, string prefer = "") { using var q = new HttpRequestMessage(how, Url + "/rest/v1/" + path); q.Headers.Add("apikey", Public); q.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Token()); if (prefer.Length > 0) q.Headers.Add("Prefer", prefer); if (body != null) q.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json"); return Read(q); }
    static JsonNode? Rpc(string f, JsonObject a) => Rest(HttpMethod.Post, "rpc/" + f, a);
    static bool Yes(JsonNode? n) => n is JsonValue v && v.TryGetValue<bool>(out var b) && b;
    static DateTime Time(JsonNode? n) => DateTime.TryParse(n?.ToString(), CultureInfo.InvariantCulture, DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out var d) ? d : default;
    static string Hash(string s) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(s)))[..20];

    // ---- What is shared

    static readonly JsonSerializerOptions O = new() { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping };
    /// <summary>The server may give the fields back in another order.</summary>
    static string Text(JsonNode? n) { static JsonNode? Sort(JsonNode? x) => x is JsonObject o ? new JsonObject(o.OrderBy(k => k.Key, StringComparer.Ordinal).Select(k => KeyValuePair.Create(k.Key, Sort(k.Value)))) : x is JsonArray a ? new JsonArray(a.Select(Sort).ToArray()) : x?.DeepClone(); return Sort(n)?.ToJsonString(O) ?? "null"; }
    static JsonObject Of(object x, params string[] not) { var o = JsonSerializer.SerializeToNode(x, O)!.AsObject(); foreach (var n in not) o.Remove(n); return o; }
    static JsonObject Of(Bot b) { lock (b) { var o = Of(b, "Chat", "Under", "Busy", "Seen"); return o; } }
    /// <summary>When it is due next is worked out by each device, and is no change. Up to 0.1.48 the conversation was in here as well ("Lines"), and two computers went on correcting each other.</summary>
    static string Mark(JsonObject o) { var c = o.DeepClone().AsObject(); c.Remove("Lines"); if (c["Plans"] is JsonArray p) foreach (var x in p) (x as JsonObject)?.Remove("Due"); return Hash(Text(c)); }
    /// <summary>Another version over there may not know a field yet, or know one more. What it does not know it has not changed.</summary>
    static void Fit(JsonObject there, JsonObject here) { foreach (var x in here) if (!there.ContainsKey(x.Key)) there[x.Key] = x.Value?.DeepClone(); foreach (var k in there.Select(x => x.Key).Where(k => !here.ContainsKey(k)).ToList()) there.Remove(k); }
    static Dictionary<string, JsonObject> Mine()
    {
        var o = new Dictionary<string, JsonObject>(); foreach (var b in Bot.All) o["bot/" + b.Id] = Of(b); foreach (var r in Routine.All) o["routine/" + r.Name] = Of(r, "When", "Ran", "Due", "Runs", "Fixes", "Last", "Notes"); foreach (var l in Logic.All) o["logic/" + l.Name] = Of(l); foreach (var t in Tables.All) o["setting/table:" + t.Name] = Of(t); return o;
    }
    static void Put(string kind, string id, JsonObject d, JsonObject? mine)
    {
        if (kind == "bot") Bot.Put(id, d); else if (kind == "routine") Routine.Put(id, d); else if (kind == "logic") { if (d.Deserialize<Logic>(Shelf.O) is { } l && l.Name == id && l.Copy() is var c && c.Check().Count == 0) c.Save(); } else if (id.StartsWith("table:") && d.Deserialize<Tables>(Shelf.O) is { } t && t.Name == id[6..]) { var old = Tables.Get(t.Name); old.Rows.Clear(); foreach (var x in t.Rows) old.Rows[x.Key] = x.Value; old.Save(); }
    }
    static void Gone(string kind, string id) { if (kind == "bot") Bot.All.FirstOrDefault(b => b.Id == id)?.Delete(); else if (kind == "routine") Routine.All.FirstOrDefault(r => r.Name == id)?.Delete(); else if (kind == "logic") Logic.Find(id)?.Delete(); else if (id.StartsWith("table:")) Tables.Find(id[6..])?.Delete(); }

    /// <summary>A little is read twice, because two devices that write at the same moment may arrive in the other order. That does no harm.</summary>
    static string From(string last, bool first) => first ? Stamp(Time(JsonValue.Create(last)).AddSeconds(-10)) : last;
    /// <summary>What changed there comes here, and what changed here goes there. Both at once: what was learned and allowed on either side is kept, for the rest the newer one on the server counts.</summary>
    static void Things()
    {
        for (bool first = true; ; first = false)
        {
            var got = (JsonArray)Rest(HttpMethod.Get, "things?select=kind,id,data,gone,changed&order=changed.asc&limit=200" + (state.Things.Length > 0 ? "&changed=gt." + Uri.EscapeDataString(From(state.Things, first)) : ""))!; if (got.Count == 0) break; var mine = Mine(); bool any = false;
            foreach (var x in got)
            {
                string kind = x!["kind"]!.ToString(), id = x["id"]!.ToString(), key = kind + "/" + id; state.Things = x["changed"]!.ToString(); var had = state.Same.GetValueOrDefault(key); mine.TryGetValue(key, out var here); var now = here == null ? "" : Mark(here);
                // Who deletes a thing means it, also when it was changed elsewhere meanwhile. Only something new that happens to have the same name stays.
                if (Yes(x["gone"])) { if (here != null && (had != null || kind == "bot")) { Gone(kind, id); any = true; } state.Same.Remove(key); continue; } if (here == null && had != null) continue;
                var d = x["data"]!.AsObject(); if (kind == "bot" && here != null) Fit(d, here); var there = Mark(d); if (there == now) { state.Same[key] = there; continue; } if (had == there) continue;
                if (here != null && now != had && had != null) foreach (var list in new[] { "Knows", "Done", "Autos", "Allow" }) if (here[list] is JsonArray a && d[list] is JsonArray b) foreach (var v in a) if (!b.Any(w => JsonNode.DeepEquals(w, v))) b.Add(v!.DeepClone());
                try { Put(kind, id, d.DeepClone().AsObject(), here); any = true; state.Same[key] = there; } catch (Exception e) when (e is JsonException or InvalidOperationException or IOException) { Log.Write($"sync: {key}: {e.Message}"); state.Same[key] = there; }
            }
            Keep(false); if (any) Bot.Tell(); if (got.Count < 200) break;
        }
        var all = Mine(); var send = new JsonArray(); foreach (var (key, d) in all) { var m = Mark(d); if (state.Same.GetValueOrDefault(key) == m) continue; int i = key.IndexOf('/'); send.Add(new JsonObject { ["kind"] = key[..i], ["id"] = key[(i + 1)..], ["data"] = d, ["gone"] = false, ["device"] = state.Device }); }
        foreach (var key in state.Same.Keys.Where(k => !all.ContainsKey(k)).ToList()) { int i = key.IndexOf('/'); send.Add(new JsonObject { ["kind"] = key[..i], ["id"] = key[(i + 1)..], ["data"] = new JsonObject(), ["gone"] = true, ["device"] = state.Device }); }
        if (send.Count == 0) return; Rest(HttpMethod.Post, "things?on_conflict=owner,kind,id", send, "resolution=merge-duplicates,return=minimal"); foreach (var x in send) { var key = $"{x!["kind"]}/{x["id"]}"; if (Yes(x["gone"])) state.Same.Remove(key); else state.Same[key] = Mark(x["data"]!.AsObject()); } Keep(false); Log.Write($"sync: sent {send.Count}: {string.Join(", ", send.Select(x => $"{x!["kind"]}/{x["id"]}").Take(6))}");
    }
    /// <summary>The conversations. A line never changes, so each goes over once.</summary>
    static void Lines()
    {
        told ??= new(); var bots = Bot.All; if (!asked) foreach (var b in bots) b.Save(); for (bool first = true; ; first = false)
        {
            // The first time, only what is recent.
            var got = (JsonArray)Rest(HttpMethod.Get, "lines?select=id,bot,data,at,changed&order=changed.asc&limit=500&changed=gt." + Uri.EscapeDataString(state.Lines.Length > 0 ? From(state.Lines, first) : DateTime.UtcNow.AddDays(-30).ToString("o")))!; if (got.Count == 0) break; bool any = false;
            foreach (var x in got) { state.Lines = x!["changed"]!.ToString(); var id = Guid.Parse(x["id"]!.ToString()).ToString("N"); told.Add(id); if (bots.FirstOrDefault(b => b.Id == x["bot"]!.ToString()) is { } b && x["data"]!.Deserialize<Bot.Line>(Shelf.O) is { } l) { l.Id = id; l.At = Time(x["at"]).ToLocalTime(); any |= b.Hear(l); } } Keep(false); if (any) Bot.Tell(); if (got.Count < 500) break;
        }
        // What was there before is asked for once, so that nothing goes over twice.
        if (told.Count == 0 || !asked) { asked = true; foreach (var x in (JsonArray)Rest(HttpMethod.Get, "lines?select=id&order=changed.desc&limit=5000")!) told.Add(Guid.Parse(x!["id"]!.ToString()).ToString("N")); }
        var send = new JsonArray(); foreach (var b in bots) foreach (var l in b.Lines.TakeLast(120)) if (!told.Contains(l.Id)) { var d = Of(l, "Id", "At"); if (l.Who == "file") d["Text"] = Path.GetFileName(l.Text); send.Add(new JsonObject { ["id"] = Guid.ParseExact(l.Id, "N").ToString(), ["bot"] = b.Id, ["data"] = d, ["at"] = l.At.ToUniversalTime().ToString("o") }); if (send.Count >= 400) break; }
        if (send.Count == 0) return; Rest(HttpMethod.Post, "lines?on_conflict=owner,id", send, "resolution=ignore-duplicates,return=minimal"); foreach (var x in send) told.Add(Guid.Parse(x!["id"]!.ToString()).ToString("N"));
    }
    static bool asked;

    // ---- Work: one device at a time

    const int Lease = 90; static readonly Dictionary<string, (Bot Bot, Bot.Work Work, Action Lost)> held = new();
    static string Stamp(DateTime utc) => utc.ToString("yyyy-MM-ddTHH:mm:ss.ffffffZ", CultureInfo.InvariantCulture);
    /// <summary>Work begins here. Planned work is made only once for all devices; false when another one has it already. Null: nobody can say now, there is no connection.</summary>
    internal static bool? Begin(Bot b, Bot.Work w, DateTime due, Action lost)
    {
        if (!On) return true; try
        {
            if (w.Job.Length > 0) { if (!Yes(Rpc("halo_hold", new() { ["p_device"] = Here, ["p_job"] = w.Job, ["p_work"] = Of(w), ["p_seconds"] = Lease })) && Rest(HttpMethod.Patch, $"jobs?id=eq.{w.Job}&state=eq.waiting", new JsonObject { ["state"] = "running", ["holder"] = Here, ["until"] = Stamp(DateTime.UtcNow + skew + TimeSpan.FromSeconds(Lease)) }, "return=representation") is not JsonArray { Count: 1 }) return false; lock (held) held[w.Job] = (b, w, lost); return true; }
            var id = Guid.NewGuid().ToString(); w.Job = id; var row = new JsonObject { ["id"] = id, ["bot"] = b.Id, ["task"] = w.Text, ["state"] = "running", ["work"] = Of(w) ?? new(), ["holder"] = Here, ["until"] = Stamp(DateTime.UtcNow + skew + TimeSpan.FromSeconds(Lease)) }; if (due != default && w.Plan.Length > 0) row["once"] = $"{b.Id}|{w.Plan}|{due:yyyy-MM-ddTHH:mm}";
            try { Rest(HttpMethod.Post, "jobs", row, "return=minimal"); } catch (No e) when (e.Code == 409) { w.Job = ""; return false; } lock (held) held[id] = (b, w, lost); return true;
        }
        catch (No e) when (e.Code is not (>= 500 or 429)) { Log.Write("sync: begin: " + e.Message); w.Job = ""; return true; } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { w.Job = ""; Log.Write("sync: begin: " + e.Message); return null; }
    }
    /// <summary>Just before something is sent: is this work still ours? What is about to go out is written down there first.</summary>
    internal static bool? Mine(Bot.Work w) { if (!On || w.Job.Length == 0) return true; try { return Yes(Rpc("halo_hold", new() { ["p_device"] = Here, ["p_job"] = w.Job, ["p_work"] = Of(w), ["p_seconds"] = Lease })); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { Log.Write("sync: hold: " + e.Message); return null; } }
    internal static void End(Bot.Work w, string how, string text) { if (w.Job.Length == 0) return; lock (held) held.Remove(w.Job); if (!On) return; var o = new JsonObject { ["p_device"] = Here, ["p_job"] = w.Job, ["p_state"] = how, ["p_text"] = text.Length > 4000 ? text[..4000] : text, ["p_work"] = Of(w) }; for (int i = 0; i < 3; i++) try { Rpc("halo_leave", o.DeepClone().AsObject()); break; } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { Log.Write("sync: end: " + e.Message); Thread.Sleep(1500); } Soon(); }
    /// <summary>Whether another device of the user is on, that could take over.</summary>
    public static bool Others => On && Devices.Any(d => d.On && !d.Here);
    /// <summary>Stops work on whichever device has it.</summary>
    internal static void Halt(string job) => Task.Run(() => { try { Rest(HttpMethod.Patch, $"jobs?id=eq.{job}&state=in.(waiting,running,asks)", new JsonObject { ["state"] = "stopped", ["result"] = "Stopped by you." }, "return=minimal"); Soon(); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { Log.Write("sync: halt: " + e.Message); } });
    /// <summary>Halo Bot is closed: another device may go on at once.</summary>
    public static void Leave() { if (!On) return; List<Bot.Work> mine; lock (held) { mine = held.Values.Select(h => h.Work).ToList(); held.Clear(); } if (mine.Count == 0 || !Others) return; Task.WaitAll(mine.Select(w => Task.Run(() => { try { Rpc("halo_leave", new() { ["p_device"] = Here, ["p_job"] = w.Job, ["p_state"] = "waiting", ["p_work"] = Of(w) }); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { } })).ToArray(), 5000); }
    /// <summary>Null when it is being written to just now; the next time then.</summary>
    static JsonObject? Of(Bot.Work w) { try { return Of((object)w); } catch (InvalidOperationException) { return null; } }
    /// <summary>A question can be answered on any device.</summary>
    internal static void Asks(Bot.Work w, Bot.Card c) { if (!On || w.Job.Length == 0) return; Task.Run(() => { try { var o = Of(w) ?? new(); o["Card"] = new JsonObject { ["Risk"] = c.Risk, ["Detail"] = c.Detail, ["Words"] = c.Words, ["SignIn"] = c.SignIn, ["CanAlways"] = c.CanAlways }; Rpc("halo_leave", new() { ["p_device"] = Here, ["p_job"] = w.Job, ["p_state"] = "asks", ["p_text"] = c.Ask, ["p_work"] = o }); while (!c.Answer.Task.Wait(Program.Testing ? 500 : 3000)) if (Rest(HttpMethod.Get, $"jobs?select=answer,holder&id=eq.{w.Job}") is JsonArray { Count: 1 } a && a[0]!["answer"] is { } said) c.Answer.TrySetResult(said.ToString()); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException or AggregateException) { Log.Write("sync: asks: " + e.Message); } try { Rest(HttpMethod.Patch, $"jobs?id=eq.{w.Job}&holder=eq.{Here}&state=eq.asks", new JsonObject { ["state"] = "running", ["question"] = "", ["until"] = Stamp(DateTime.UtcNow + skew + TimeSpan.FromSeconds(Lease)) }, "return=minimal"); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { Log.Write("sync: asks: " + e.Message); } }); }

    /// <summary>What other devices are doing, what they ask, and what lies there for this one.</summary>
    static void Jobs()
    {
        List<KeyValuePair<string, (Bot Bot, Bot.Work Work, Action Lost)>> mine; lock (held) mine = held.ToList(); foreach (var (id, h) in mine) if (!Yes(Rpc("halo_hold", new() { ["p_device"] = Here, ["p_job"] = id, ["p_work"] = Of(h.Work), ["p_seconds"] = Lease }))) { lock (held) if (!held.Remove(id)) continue; Log.Write($"sync: another device has “{h.Work.Text}” now"); h.Lost(); }
        var open = (JsonArray)Rest(HttpMethod.Get, "jobs?select=id,bot,task,state,question,work,holder,answer,until&state=in.(running,asks)&order=made.asc&limit=50")!; var now = DateTime.UtcNow + skew;
        foreach (var b in Bot.All) { var x = open.FirstOrDefault(x => x!["bot"]!.ToString() == b.Id && x["holder"]?.ToString() != Here && (Time(x["until"]) > now || (string?)x["state"] == "asks")); b.Away(x == null ? null : Name(x["holder"]?.ToString() ?? ""), x, a => Task.Run(() => { try { Rpc("halo_answer", new() { ["p_job"] = x!["id"]!.ToString(), ["p_answer"] = a }); } catch (Exception e) when (e is No or HttpRequestException or TaskCanceledException) { Log.Write("sync: answer: " + e.Message); } })); }
        while (Bot.Room && Rpc("halo_take", new() { ["p_device"] = Here, ["p_kind"] = "windows", ["p_seconds"] = Lease }) is JsonArray { Count: 1 } got)
        {
            var j = got[0]!; var b = Bot.All.FirstOrDefault(b => b.Id == j["bot"]!.ToString()); var w = j["work"]?.Deserialize<Bot.Work>(Shelf.O) ?? new(); w.Job = j["id"]!.ToString(); if (w.Text.Length == 0) w.Text = j["task"]!.ToString(); if (w.Who.Length == 0) w.Who = "you";
            if (b == null) { Rpc("halo_leave", new() { ["p_device"] = Here, ["p_job"] = w.Job, ["p_state"] = "stopped", ["p_text"] = "This bot is not there any more." }); continue; }
            Log.Write($"sync: takes “{w.Text}” of {b.Name}"); b.Take(w, j["answer"]?.ToString());
        }
    }

    // ---- Again and again

    static readonly AutoResetEvent soon = new(false); static Thread? loop; public static void Soon() => soon.Set();
    public static void Start() { if (loop != null) return; loop = new Thread(() => { Thread.Sleep(Program.Testing ? 100 : 1500); while (true) { if (On) Round(); soon.WaitOne(Program.Testing ? 1000 : Devices.Count(d => d.On) > 1 || Bot.All.Any(b => b.State != Bot.Is.Ready) ? 6000 : 15_000); } }) { IsBackground = true, Name = "sync" }; loop.Start(); }
    public static void Round()
    {
        lock (turn) try
        {
            var t = DateTime.UtcNow; var there = Time(Rpc("halo_here", new() { ["p_device"] = Here, ["p_kind"] = "windows", ["p_name"] = Environment.MachineName })); if (there != default) skew = there - t;
            var d = ((JsonArray)Rest(HttpMethod.Get, "devices?select=id,kind,name,seen&order=seen.desc&limit=20")!).Select(x => new Device { Id = x!["id"]!.ToString(), Kind = x["kind"]!.ToString(), Name = x["name"]!.ToString(), Seen = Time(x["seen"]) }).ToList(); lock (gate) devices = d;
            Things(); Lines(); Jobs(); Last = DateTime.Now; if (Problem.Length > 0) { Problem = ""; } Changed?.Invoke();
        }
        catch (No e) { if (e.Code is 404 || e.Message.Contains("schema cache")) Problem = "The database is not set up yet: run the setup in Supabase's SQL Editor."; else if (Problem.Length == 0) Problem = e.Message; Log.Write($"sync: {e.Code} {e.Message}"); Changed?.Invoke(); }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException) { Problem = "No connection. It goes on by itself."; Changed?.Invoke(); }
        catch (Exception e) when (e is JsonException or InvalidOperationException or KeyNotFoundException or NullReferenceException or FormatException) { Log.Write("crash: sync: " + e); Problem = "Something did not fit together. It tries again."; Changed?.Invoke(); }
    }
}
