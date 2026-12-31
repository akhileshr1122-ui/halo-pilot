using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace HaloPilot;

/// <summary>How much of Claude each bot uses, day by day. Counted here, on this computer, from what Claude Code reports after every answer.</summary>
public static class Usage
{
    public sealed class Sum { public long In { get; set; } public long Again { get; set; } public long Out { get; set; } public double Worth { get; set; } public int Asks { get; set; } /// <summary>Pieces of work done with Claude, and without.</summary>
        public int With { get; set; } public int Without { get; set; } [System.Text.Json.Serialization.JsonIgnore] public long All => In + Again + Out; public void Add(Sum s) { In += s.In; Again += s.Again; Out += s.Out; Worth += s.Worth; Asks += s.Asks; With += s.With; Without += s.Without; } }
    /// <summary>Day, then who, then model.</summary>
    static readonly object gate = new(); static Dictionary<string, Dictionary<string, Dictionary<string, Sum>>>? days; static readonly string file = Path.Combine(Log.Home, "usage.json"); static long saved;
    public static event Action? Changed;
    /// <summary>What Claude Code says about the plan, when it says anything: which limit, how full, and when it begins anew.</summary>
    public static readonly Dictionary<string, (double? Full, DateTime? Anew, string State)> Limits = new();
    static Dictionary<string, Dictionary<string, Dictionary<string, Sum>>> Days { get { if (days != null) return days; try { days = JsonSerializer.Deserialize<Dictionary<string, Dictionary<string, Dictionary<string, Sum>>>>(File.ReadAllText(file)); } catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { } return days ??= new(); } }
    static Sum At(string who, string model) { var d = DateTime.Now.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture); if (!Days.TryGetValue(d, out var a)) { Days[d] = a = new(); foreach (var old in Days.Keys.OrderByDescending(x => x).Skip(92).ToList()) Days.Remove(old); } if (!a.TryGetValue(who, out var b)) a[who] = b = new(); if (!b.TryGetValue(model, out var s)) b[model] = s = new(); return s; }
    static void Keep(bool now) { var t = Environment.TickCount64; if (!now && t - saved < 3000) return; saved = t; try { Directory.CreateDirectory(Log.Home); File.WriteAllText(file + ".new", JsonSerializer.Serialize(Days)); File.Move(file + ".new", file, true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("usage: not saved: " + e.Message); } }
    public static void Add(string who, string model, Sum s) { lock (gate) { At(who, model).Add(s); Keep(false); } Changed?.Invoke(); }
    /// <summary>A piece of work is over.</summary>
    public static void Did(string who, bool claude) { lock (gate) { var s = At(who, claude ? "" : "none"); if (claude) s.With++; else s.Without++; Keep(true); } Changed?.Invoke(); }
    /// <summary>The last days, for each who and for each model.</summary>
    public static (Dictionary<string, Sum> Who, Dictionary<string, Sum> Model, Sum All) Last(int n)
    {
        var from = DateTime.Today.AddDays(1 - n).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture); var w = new Dictionary<string, Sum>(); var m = new Dictionary<string, Sum>(); var all = new Sum();
        lock (gate) foreach (var d in Days.Where(d => string.CompareOrdinal(d.Key, from) >= 0)) foreach (var a in d.Value) foreach (var b in a.Value) { if (!w.TryGetValue(a.Key, out var x)) w[a.Key] = x = new(); x.Add(b.Value); if (b.Key is not ("" or "none")) { if (!m.TryGetValue(b.Key, out var y)) m[b.Key] = y = new(); y.Add(b.Value); } all.Add(b.Value); }
        return (w, m, all);
    }
    /// <summary>All of each of the last days, oldest first.</summary>
    public static List<(DateTime Day, long All)> Bars(int n) { lock (gate) return Enumerable.Range(0, n).Select(i => DateTime.Today.AddDays(i + 1 - n)).Select(d => (d, Days.TryGetValue(d.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture), out var a) ? a.Values.SelectMany(b => b.Values).Sum(s => s.All) : 0)).ToList(); }

    static long L(JsonNode? n, params string[] keys) { foreach (var k in keys) if (n?[k] is JsonValue v && v.TryGetValue<double>(out var d)) return (long)d; return 0; }
    static double D(JsonNode? n, params string[] keys) { foreach (var k in keys) if (n?[k] is JsonValue v && v.TryGetValue<double>(out var d)) return d; return 0; }
    /// <summary>The end of an answer. Claude Code counts a whole conversation, so what was counted before is taken off.</summary>
    public static Sum Read(JsonNode result, ref Sum before)
    {
        var now = new Sum(); if (result["modelUsage"] is JsonObject all && all.Count > 0) { foreach (var x in all) { now.In += L(x.Value, "inputTokens") + L(x.Value, "cacheCreationInputTokens"); now.Again += L(x.Value, "cacheReadInputTokens"); now.Out += L(x.Value, "outputTokens"); now.Worth += D(x.Value, "costUSD"); } }
        else { var u = result["usage"]; var one = new Sum { In = L(u, "input_tokens") + L(u, "cache_creation_input_tokens"), Again = L(u, "cache_read_input_tokens"), Out = L(u, "output_tokens"), Asks = 1 }; return one; }
        var was = now.In < before.In || now.Out < before.Out ? new Sum() : before; before = now; return new Sum { In = now.In - was.In, Again = Math.Max(0, now.Again - was.Again), Out = now.Out - was.Out, Worth = Math.Max(0, now.Worth - was.Worth), Asks = 1 };
    }
    public static void Limit(JsonNode e)
    {
        var i = e["rate_limit_info"] ?? e; var kind = (i["rateLimitType"] ?? i["rate_limit_type"])?.ToString() ?? "plan"; double? full = null; foreach (var k in new[] { "utilization", "used" }) if (i[k] is JsonValue v && v.TryGetValue<double>(out var d)) full = d > 1 ? d / 100 : d; DateTime? anew = null; foreach (var k in new[] { "resetsAt", "resets_at" }) if (i[k] is JsonValue v && v.TryGetValue<double>(out var d) && d > 1e9) anew = DateTimeOffset.FromUnixTimeSeconds((long)(d > 1e12 ? d / 1000 : d)).LocalDateTime;
        lock (Limits) Limits[kind] = (full, anew, i["status"]?.ToString() ?? ""); Changed?.Invoke();
    }
    public static string Short(long n) => n >= 1_000_000 ? (n / 1e6).ToString("0.0", CultureInfo.InvariantCulture) + " M" : n >= 1000 ? (n / 1e3).ToString(n >= 100_000 ? "0" : "0.0", CultureInfo.InvariantCulture) + " K" : n.ToString();
    public static string Model(string id) => id == Claude.Fast ? "Haiku 5.5, fast" : id == Claude.Careful ? "Sonnet 5.6, careful" : id == Claude.Strong ? "Opus 5.6, strongest" : Brains.Say(id);
}
