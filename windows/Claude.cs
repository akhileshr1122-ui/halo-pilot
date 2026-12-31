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
    public const string Fast = "claude-haiku-5-5", Careful = "claude-sonnet-5-6", Strong = "claude-opus-5-6";
    /// <summary>For whom it works: that is how its use is counted.</summary>
    public string Who = App.IsBot ? "This computer" : "Halo Pilot"; Usage.Sum counted = new(); static bool shown;
    static string? found; /// <summary>For the tests: as if it was not on this computer.</summary>
    internal static bool Missing;

    /// <summary>Where Claude Code is, or null.</summary>
    public static string? Where()
    {
        if (Missing) return null;
        if (found != null && File.Exists(found)) return found;
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        var dirs = new[] { Path.Combine(home, ".local", "bin"), Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "npm"), Path.Combine(home, ".claude", "local") }
            .Concat((Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.User) + ";" + Environment.GetEnvironmentVariable("PATH")).Split(';', StringSplitOptions.RemoveEmptyEntries).Select(x => x.Trim('"', ' ')));
        foreach (var d in dirs) foreach (var n in new[] { "claude.exe", "claude.cmd" }) try { var f = Path.Combine(d, n); if (File.Exists(f)) return found = f; } catch (ArgumentException) { }
        return null;
    }

    /// <summary>Whether Claude Code is signed in. Only a clear no counts as one.</summary>
    public static bool Signed()
    {
        if (Where() is not { } exe) return false; try { using var q = Process.Start(Line(exe, "auth status", false))!; var t = q.StandardOutput.ReadToEndAsync(); if (!q.WaitForExit(15_000)) { q.Kill(true); return true; } return !(q.ExitCode != 0 && System.Text.RegularExpressions.Regex.IsMatch(t.Result, "\"loggedIn\"\\s*:\\s*false")); }
        catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException or AggregateException) { return true; }
    }
    static ProcessStartInfo Line(string exe, string args, bool seen) { bool cmd = exe.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase); return new(cmd ? "cmd.exe" : exe, cmd ? $"/d /s /c \"\"{exe}\" {args}\"" : args) { UseShellExecute = false, CreateNoWindow = !seen, RedirectStandardOutput = !seen }; }
    /// <summary>The user signs in on Anthropic's own page. Halo sees nothing of it.</summary>
    public static void SignIn() { if (Where() is not { } exe) return; Process.Start(Line(exe, "auth login", true))?.Dispose(); }

    readonly Process p; readonly BlockingCollection<string?> lines = new(); readonly StringBuilder err = new(); readonly SemaphoreSlim turn = new(1);
    readonly DateTime born = DateTime.UtcNow; readonly string model; readonly object pen = new(); volatile bool cutting; int owed;
    /// <summary>Another AI that the user connected, in Claude's place.</summary>
    readonly Brains.Talk? other;
    /// <summary>Whether this can think now: Claude Code is here, or the other AI is connected.</summary>
    public static bool Ready(string model) => model.StartsWith('@') ? Brains.Of(model) != null : Where() != null;
    /// <summary>Whether anything was said in it yet.</summary>
    public bool Used { get; private set; }

    Claude(string model, string? effort = null, string prompt = "pilot.txt")
    {
        this.model = model; if (model.StartsWith('@')) { other = new Brains.Talk(model, prompt); p = null!; return; }
        var exe = Where() ?? throw new Problem("Claude Code is not on this computer yet. Open Halo to set it up.");
        var text = Program.Read(prompt);
        Directory.CreateDirectory(Path.Combine(Log.Home, "empty"));
        var file = Path.Combine(Log.Home, prompt[..^4] + "-" + Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(text)))[..12] + ".txt");
        if (!File.Exists(file)) File.WriteAllText(file, text, new UTF8Encoding(false));
        var args = $"-p --input-format stream-json --output-format stream-json --verbose --safe-mode --tools \"\" --disallowedTools \"*\" --permission-prompts none --no-session-persistence --model {model} --effort {effort ?? (model == Fast ? "low" : "medium")} --system-prompt-file \"{file}\"";
        var cmd = exe.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase);
        var i = new ProcessStartInfo(cmd ? "cmd.exe" : exe, cmd ? $"/d /s /c \"\"{exe}\" {args}\"" : args)
        { UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true, StandardInputEncoding = new UTF8Encoding(false), StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8, WorkingDirectory = Path.Combine(Log.Home, "empty") };
        try { p = Process.Start(i)!; } catch (System.ComponentModel.Win32Exception e) { throw new Problem("Claude Code does not start: " + e.Message); }
        p.OutputDataReceived += (_, e) => lines.Add(e.Data); p.ErrorDataReceived += (_, e) => { if (e.Data != null) lock (err) err.Append(e.Data).Append('\n'); };
        p.BeginOutputReadLine(); p.BeginErrorReadLine();
    }

    static readonly object gate = new(); static Claude? spare;
    public bool Alive { get { if (other != null) return !other.Over; try { return !p.HasExited; } catch (InvalidOperationException) { return false; } } }
    /// <summary>Keeps one started ahead, so that an order never waits for that.</summary>
    public static void Warm(string model) => Task.Run(() => { lock (gate) { if (spare is { Alive: true } && spare.model == model && DateTime.UtcNow - spare.born < TimeSpan.FromMinutes(40)) return; spare?.Dispose(); spare = null; try { spare = new Claude(model); } catch (Problem e) { Log.Write("claude: " + e.Message); } } });
    public static Claude Begin(string model) { lock (gate) { var c = spare; spare = null; if (c is { Alive: true } && c.model == model) return c; c?.Dispose(); return new Claude(model); } }
    /// <summary>One of its own, for a conversation that lasts.</summary>
    public static Claude New(string model, string effort, string prompt = "pilot.txt") => new(model, effort, prompt);
    public static void Cool() { lock (gate) { spare?.Dispose(); spare = null; } }

    void Send(JsonNode m) { lock (pen) try { p.StandardInput.WriteLine(m.ToJsonString()); p.StandardInput.Flush(); } catch (Exception e) when (e is IOException or InvalidOperationException) { } }
    /// <summary>Ends the answer it is working on, but not the conversation.</summary>
    public void Cut() { if (turn.CurrentCount > 0) return; if (other != null) { other.Cut(); return; } cutting = true; Interrupt(); }
    void Interrupt() => Send(new JsonObject { ["type"] = "control_request", ["request_id"] = Guid.NewGuid().ToString("N"), ["request"] = new JsonObject { ["subtype"] = "interrupt" } });

    /// <summary>One step: what the computer shows goes in, Claude's text comes out.</summary>
    public string Ask(JsonNode content, CancellationToken stop)
    {
        turn.Wait(stop); bool waits = false;
        try
        {
            if (other != null) { Used = true; var t = other.Ask(content, stop, out var used); if (used.Asks > 0) Usage.Add(Who, model, used); return t; }
            // An answer that nobody waited for any more comes first.
            for (; owed > 0; owed--) for (var until = Environment.TickCount64 + 20_000; ;) { if (Environment.TickCount64 > until || !lines.TryTake(out var o, 20_000, stop) || o == null) { Dispose(); throw new Problem("Claude did not come back. Try again."); } if (o.Contains("\"type\":\"result\"")) { try { if (JsonNode.Parse(o) is { } late) Usage.Add(Who, model, Usage.Read(late, ref counted)); } catch (JsonException) { } break; } }
            cutting = false; Used = true;
            var m = new JsonObject { ["type"] = "user", ["message"] = new JsonObject { ["role"] = "user", ["content"] = content.DeepClone() } };
            Send(m); waits = true;
            while (true)
            {
                if (!lines.TryTake(out var l, 150_000, stop)) { Dispose(); throw new Problem("Claude took too long. Try again."); }
                if (l == null) { Thread.Sleep(200); lines.Add(null); lock (err) throw new Problem(Explain(err.ToString())); }
                JsonNode? e; try { e = JsonNode.Parse(l); } catch (JsonException) { continue; }
                if ((string?)e?["type"] == "rate_limit_event") { Usage.Limit(e!); continue; }
                if ((string?)e?["type"] != "result") continue;
                if (!shown) { shown = true; Log.Write("claude: counts " + (e["modelUsage"] ?? e["usage"])?.ToJsonString()); } Usage.Add(Who, model, Usage.Read(e, ref counted));
                waits = false; var r = e["result"]?.ToString() ?? "";
                // The user said something else meanwhile: what there is so far is of no use.
                if (cutting && (e["is_error"]?.GetValue<bool>() == true || (string?)e["subtype"] != "success")) return "";
                if (e["is_error"]?.GetValue<bool>() == true) throw new Problem(Explain(r.Length > 0 ? r : e["errors"]?.ToString() ?? ""));
                return r;
            }
        }
        catch (OperationCanceledException) { if (waits) { owed++; Interrupt(); } throw; }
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

    public void Dispose() { if (other != null) { other.Dispose(); return; } try { if (!p.HasExited) p.Kill(true); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception or AggregateException) { } }
}
