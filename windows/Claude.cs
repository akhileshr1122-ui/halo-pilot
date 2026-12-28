using System.Collections.Concurrent;
using System.Diagnostics;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace HaloPilot;

/// <summary>Claude Code on this computer, with the user's own plan. It gets no tools: it only answers, and Halo does the steps.</summary>
public sealed class Claude : IDisposable
{
    public sealed class Problem : Exception { public Problem(string m) : base(m) { } }
    public const string Fast = "claude-haiku-5-5", Careful = "claude-sonnet-5-6";
    static string? found;

    /// <summary>Where Claude Code is, or null.</summary>
    public static string? Where()
    {
        if (found != null && File.Exists(found)) return found;
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        var dirs = new[] { Path.Combine(home, ".local", "bin"), Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "npm"), Path.Combine(home, ".claude", "local") }
            .Concat((Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.User) + ";" + Environment.GetEnvironmentVariable("PATH")).Split(';', StringSplitOptions.RemoveEmptyEntries).Select(x => x.Trim('"', ' ')));
        foreach (var d in dirs) foreach (var n in new[] { "claude.exe", "claude.cmd" }) try { var f = Path.Combine(d, n); if (File.Exists(f)) return found = f; } catch (ArgumentException) { }
        return null;
    }

    readonly Process p; readonly BlockingCollection<string?> lines = new(); readonly StringBuilder err = new(); readonly SemaphoreSlim turn = new(1);
    readonly DateTime born = DateTime.UtcNow; readonly string model;

    Claude(string model)
    {
        this.model = model;
        var exe = Where() ?? throw new Problem("Claude Code is not on this computer yet. Open Halo Pilot to set it up.");
        var text = Program.Read("pilot.txt");
        Directory.CreateDirectory(Path.Combine(Log.Home, "empty"));
        var file = Path.Combine(Log.Home, "pilot-" + Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(text)))[..12] + ".txt");
        if (!File.Exists(file)) File.WriteAllText(file, text, new UTF8Encoding(false));
        var args = $"-p --input-format stream-json --output-format stream-json --verbose --safe-mode --tools \"\" --disallowedTools \"*\" --permission-prompts none --no-session-persistence --model {model} --effort {(model == Fast ? "low" : "medium")} --system-prompt-file \"{file}\"";
        var cmd = exe.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase);
        var i = new ProcessStartInfo(cmd ? "cmd.exe" : exe, cmd ? $"/d /s /c \"\"{exe}\" {args}\"" : args)
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true, StandardInputEncoding = new UTF8Encoding(false), StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8, WorkingDirectory = Path.Combine(Log.Home, "empty") };
        try { p = Process.Start(i)!; } catch (System.ComponentModel.Win32Exception e) { throw new Problem("Claude Code does not start: " + e.Message); }
        p.OutputDataReceived += (_, e) => lines.Add(e.Data); p.ErrorDataReceived += (_, e) => { if (e.Data != null) lock (err) err.Append(e.Data).Append('\n'); };
        p.BeginOutputReadLine(); p.BeginErrorReadLine();
    }

    static readonly object gate = new(); static Claude? spare;
    bool Alive { get { try { return !p.HasExited; } catch (InvalidOperationException) { return false; } } }
    /// <summary>Keeps one started ahead, so that an order never waits for that.</summary>
    public static void Warm(string model) => Task.Run(() => { lock (gate) { if (spare is { Alive: true } && spare.model == model && DateTime.UtcNow - spare.born < TimeSpan.FromMinutes(40)) return; spare?.Dispose(); spare = null; try { spare = new Claude(model); } catch (Problem e) { Log.Write("claude: " + e.Message); } } });
    public static Claude Begin(string model) { lock (gate) { var c = spare; spare = null; if (c is { Alive: true } && c.model == model) return c; c?.Dispose(); return new Claude(model); } }
    public static void Cool() { lock (gate) { spare?.Dispose(); spare = null; } }

    /// <summary>One step: what the computer shows goes in, Claude's text comes out.</summary>
    public string Ask(JsonNode content, CancellationToken stop)
    {
        turn.Wait(stop);
        try
        {
            var m = new JsonObject { ["type"] = "user", ["message"] = new JsonObject { ["role"] = "user", ["content"] = content.DeepClone() } };
            try { p.StandardInput.WriteLine(m.ToJsonString()); p.StandardInput.Flush(); } catch (Exception e) when (e is IOException or InvalidOperationException) { }
            while (true)
            {
                if (!lines.TryTake(out var l, 150_000, stop)) { Dispose(); throw new Problem("Claude took too long. Try again."); }
                if (l == null) { Thread.Sleep(200); lines.Add(null); lock (err) throw new Problem(Explain(err.ToString())); }
                JsonNode? e; try { e = JsonNode.Parse(l); } catch (JsonException) { continue; }
                if ((string?)e?["type"] != "result") continue;
                var r = e["result"]?.ToString() ?? "";
                if (e["is_error"]?.GetValue<bool>() == true) throw new Problem(Explain(r.Length > 0 ? r : e["errors"]?.ToString() ?? ""));
                return r;
            }
        }
        finally { turn.Release(); }
    }

    static string Explain(string t)
    {
        var l = t.ToLowerInvariant();
        if (new[] { "/login", "not logged in", "oauth", "authentication", "401" }.Any(l.Contains)) return "Claude Code is signed out. Open a terminal, type claude, and sign in.";
        if (l.Contains("unknown option")) return "Your Claude Code is too old. Open a terminal and type: claude update";
        t = Eyes.Clean(t, 260);
        if (l.Contains("limit") && (l.Contains("usage") || l.Contains("reached") || l.Contains("hit"))) return "Your Claude plan has reached its limit for now: " + t;
        return "Claude Code said: " + (t.Length > 0 ? t : "nothing, and stopped. Try again.");
    }

    public void Dispose() { try { if (!p.HasExited) p.Kill(true); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception or AggregateException) { } }
}
