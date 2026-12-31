using System.Diagnostics;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>Other AIs that a bot can think with, beside Claude: ChatGPT with the user's own plan (through OpenAI's Codex program), or with a key: OpenAI, Gemini, or any service that speaks the same way. Like Claude they get no tools. They only answer; what needs a yes is decided by Halo.</summary>
public static class Brains
{
    public sealed class Link
    {
        public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8]; /// <summary>codex, openai, gemini or other.</summary>
        public string Kind { get; set; } = "other"; public string Name { get; set; } = ""; public string Base { get; set; } = ""; public string Key { get; set; } = ""; public string Model { get; set; } = "";
        internal string Open() { if (Key.Length == 0) return ""; try { return Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(Key), Salt, DataProtectionScope.CurrentUser)); } catch (Exception e) when (e is CryptographicException or FormatException) { throw new Claude.Problem($"The key of {Name} can't be opened on this computer. Please connect it again."); } }
        /// <summary>How a bot remembers it.</summary>
        public string Full(string? model = null) => $"@{Id}/{model ?? Model}";
    }
    static readonly byte[] Salt = Encoding.UTF8.GetBytes("Halo brains"); static readonly string file = Path.Combine(Log.Home, "brains.json"); static List<Link>? all; static readonly object gate = new();
    static readonly HttpClient web = new() { Timeout = TimeSpan.FromSeconds(180) };
    public static List<Link> All { get { lock (gate) { if (all == null) try { all = JsonSerializer.Deserialize<List<Link>>(File.ReadAllText(file)); } catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { } return (all ??= new()).ToList(); } } }
    static void Save() { try { Directory.CreateDirectory(Log.Home); File.WriteAllText(file + ".new", JsonSerializer.Serialize(all)); File.Move(file + ".new", file, true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("brains: not saved: " + e.Message); } }
    public static void Keep(Link l) { _ = All; lock (gate) { all!.RemoveAll(x => x.Id == l.Id); all.Add(l); Save(); } }
    public static void Drop(Link l) { _ = All; lock (gate) { all!.RemoveAll(x => x.Id == l.Id); Save(); } }
    public static Link? Of(string model) => model.StartsWith('@') ? All.FirstOrDefault(l => model.StartsWith("@" + l.Id + "/")) : null;
    /// <summary>"Gemini, gemini-3.8-flash", for people.</summary>
    public static string Say(string model) => Of(model) is { } l ? l.Name + (model[(l.Id.Length + 2)..] is { Length: > 0 } m ? ", " + m : "") : model.StartsWith('@') ? model[(model.IndexOf('/') + 1)..] is { Length: > 0 } old ? old : "An AI that was removed" : model;

    public static readonly (string Name, string Base, string Get)[] Known = { ("Grok", "https://api.x.ai/v1", "https://console.x.ai"), ("Mistral", "https://api.mistral.ai/v1", "https://console.mistral.ai"), ("DeepSeek", "https://api.deepseek.com/v1", "https://platform.deepseek.com"), ("OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/keys"), ("Ollama on this computer", "http://localhost:11434/v1", "https://ollama.com") };
    public static Link Make(string kind, string name = "", string at = "") => kind switch { "openai" => new() { Kind = kind, Name = "OpenAI", Base = "https://api.openai.com/v1" }, "gemini" => new() { Kind = kind, Name = "Gemini", Base = "https://generativelanguage.googleapis.com/v1beta/openai" }, "codex" => new() { Kind = kind, Name = "ChatGPT" }, _ => new() { Kind = "other", Name = name.Trim(), Base = at.Trim().TrimEnd('/') } };
    /// <summary>Tries the key, and gives the models that can talk, the newest first.</summary>
    public static List<string> Try(Link l, string key)
    {
        if (!Uri.TryCreate(l.Base, UriKind.Absolute, out var u) || u.Scheme != "https" && !(u.Scheme == "http" && u.IsLoopback)) throw new Claude.Problem("The address has to begin with https://.");
        if (key.Length > 0) l.Key = Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(key), Salt, DataProtectionScope.CurrentUser));
        var a = Call(l, HttpMethod.Get, "/models", null, CancellationToken.None); var list = (a["data"] ?? a["models"]) as JsonArray ?? new JsonArray();
        var names = list.Select(m => (Name: Regex.Replace((m?["id"] ?? m?["name"])?.ToString() ?? "", "^models/", ""), When: m?["created"] is JsonValue v && v.TryGetValue<double>(out var d) ? d : 0)).Where(m => m.Name.Length > 0 && !Regex.IsMatch(m.Name, "(?i)embed|tts|whisper|audio|realtime|image|moderation|dall|sora|veo|imagen|transcri|live|aqa|lyria|babbage|davinci|instruct|robotics|computer-use")).ToList();
        return names.OrderByDescending(m => m.When).ThenByDescending(m => m.Name, StringComparer.OrdinalIgnoreCase).Select(m => m.Name).Distinct().ToList();
    }
    internal static JsonNode Call(Link l, HttpMethod how, string path, JsonNode? body, CancellationToken stop)
    {
        for (int i = 0; ; i++)
        {
            using var q = new HttpRequestMessage(how, l.Base + path); if (l.Open() is { Length: > 0 } k) q.Headers.Authorization = new AuthenticationHeaderValue("Bearer", k); if (body != null) q.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
            string t; System.Net.HttpStatusCode s; TimeSpan wait; try { using var r = web.Send(q, stop); t = new StreamReader(r.Content.ReadAsStream(stop), Encoding.UTF8).ReadToEnd(); s = r.StatusCode; wait = r.Headers.RetryAfter?.Delta ?? TimeSpan.FromSeconds(8 * (i + 1)); } catch (HttpRequestException e) { throw new Claude.Problem($"{l.Name} can't be reached: {Eyes.Clean(e.Message, 160)}"); } catch (TaskCanceledException) when (!stop.IsCancellationRequested) { throw new Claude.Problem($"{l.Name} took too long. Try again."); }
            if ((int)s is >= 200 and < 300) try { return JsonNode.Parse(t) ?? throw new JsonException(); } catch (JsonException) { throw new Claude.Problem($"{l.Name} gave an answer that is not understood. Is the address right?"); }
            // Free keys allow only so many a minute: a short wait is no reason to give up.
            if ((int)s is 429 or 503 or 529 && i < 3 && wait <= TimeSpan.FromSeconds(70)) { Log.Write($"brains: {l.Name} says {(int)s}, waits {wait.TotalSeconds:0} s"); if (stop.WaitHandle.WaitOne(wait)) stop.ThrowIfCancellationRequested(); continue; }
            string why = ""; try { var e = JsonNode.Parse(t); if (e is JsonArray { Count: > 0 } x) e = x[0]; why = (e?["error"] is JsonObject o ? o["message"] : e?["error"] ?? e?["message"])?.ToString() ?? ""; } catch (Exception e) when (e is JsonException or InvalidOperationException) { }
            throw new Claude.Problem((int)s switch { 401 or 403 => $"{l.Name} does not accept the key.", 429 => $"{l.Name} has reached its limit for now.", 404 when path != "/models" => $"{l.Name} does not have this model. Choose another one.", 404 => $"There is no AI at that address.", _ => $"{l.Name} said {(int)s}." } + (why.Length > 0 && (int)s is not 401 ? " " + Eyes.Clean(why, 220) : ""));
        }
    }

    // ---- ChatGPT with the user's plan

    static string? codex;
    public static string? Codex()
    {
        if (codex != null && File.Exists(codex)) return codex; var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile); var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        var dirs = new[] { Path.Combine(home, ".local", "bin"), Path.Combine(home, ".codex", "bin"), Path.Combine(local, "Programs", "codex"), Path.Combine(local, "Programs", "OpenAI", "Codex", "bin"), Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "npm") }.Concat((Environment.GetEnvironmentVariable("PATH", EnvironmentVariableTarget.User) + ";" + Environment.GetEnvironmentVariable("PATH")).Split(';', StringSplitOptions.RemoveEmptyEntries).Select(x => x.Trim('"', ' ')));
        foreach (var d in dirs) foreach (var n in new[] { "codex.exe", "codex.cmd" }) try { var f = Path.Combine(d, n); if (File.Exists(f)) return codex = f; } catch (ArgumentException) { }
        return null;
    }
    internal static ProcessStartInfo Run(string args, bool seen = false) { var exe = Codex() ?? throw new Claude.Problem("Codex, OpenAI's program for ChatGPT plans, is not on this computer yet."); var cmd = exe.EndsWith(".cmd", StringComparison.OrdinalIgnoreCase); var dir = Path.Combine(Log.Home, "empty"); Directory.CreateDirectory(dir); return new(cmd ? "cmd.exe" : exe, cmd ? $"/d /s /c \"\"{exe}\" {args}\"" : args) { UseShellExecute = false, CreateNoWindow = !seen, WorkingDirectory = dir }; }
    /// <summary>Whether ChatGPT is signed in there.</summary>
    public static bool Signed() { try { var i = Run("login status"); i.RedirectStandardError = i.RedirectStandardOutput = true; using var p = Process.Start(i)!; p.OutputDataReceived += (_, _) => { }; p.ErrorDataReceived += (_, _) => { }; p.BeginErrorReadLine(); p.BeginOutputReadLine(); if (!p.WaitForExit(15_000)) { p.Kill(true); return false; } return p.ExitCode == 0; } catch (Exception e) when (e is Claude.Problem or System.ComponentModel.Win32Exception or InvalidOperationException) { return false; } }
    /// <summary>The user signs in on OpenAI's own page. Halo sees nothing of it.</summary>
    public static void SignIn() => Process.Start(Run("login", true));

    // ---- A conversation

    /// <summary>One conversation with one of them.</summary>
    internal sealed class Talk : IDisposable
    {
        readonly Link l; readonly string model, prompt; readonly JsonArray said = new(); string thread = ""; Usage.Sum before = new(); CancellationTokenSource cut = new(); Process? now; public bool Over;
        // Codex could use the computer by itself. All of that is off: it may only answer.
        static readonly string Off = string.Join(" ", new[] { "shell_tool", "unified_exec", "apps", "browser_use", "browser_use_external", "computer_use", "code_mode_host", "multi_agent", "image_generation", "plugins", "hooks", "goals", "view_image", "tool_suggest", "skill_mcp_dependency_install" }.Select(x => "--disable " + x));
        public Talk(string model, string prompt) { l = Of(model) ?? throw new Claude.Problem("The AI of this bot was removed. Choose another one in its details."); this.model = model[(l.Id.Length + 2)..]; this.prompt = prompt; if (l.Kind != "codex") said.Add(new JsonObject { ["role"] = "system", ["content"] = Program.Read(prompt) }); }
        public void Cut() { try { cut.Cancel(); } catch (ObjectDisposedException) { } }
        public string Ask(JsonNode content, CancellationToken stop, out Usage.Sum used)
        {
            cut = new(); using var both = CancellationTokenSource.CreateLinkedTokenSource(stop, cut.Token); used = new();
            try { return l.Kind == "codex" ? Codex_(content, both.Token, out used) : Http(content, both.Token, out used); } catch (OperationCanceledException) when (!stop.IsCancellationRequested) { return ""; }
        }
        static (string Text, List<string> Pictures) Parts(JsonNode c) => c is JsonArray a ? (string.Join("\n", a.Where(x => (string?)x!["type"] == "text").Select(x => x!["text"]!.ToString())), a.Where(x => (string?)x!["type"] == "image").Select(x => $"data:{x!["source"]!["media_type"]};base64,{x["source"]!["data"]}").ToList()) : (c.ToString(), new());
        string Http(JsonNode content, CancellationToken stop, out Usage.Sum used)
        {
            // Pictures are looked at once; later only that there was one.
            foreach (var m in said) if (m!["content"] is JsonArray old) m["content"] = string.Join("\n", old.Where(x => (string?)x!["type"] == "text").Select(x => x!["text"]!.ToString())) + "\n(There was a picture here.)";
            var (text, pics) = Parts(content); JsonNode c = pics.Count == 0 ? JsonValue.Create(text)! : new JsonArray(pics.Select(p => (JsonNode)new JsonObject { ["type"] = "image_url", ["image_url"] = new JsonObject { ["url"] = p } }).Append(new JsonObject { ["type"] = "text", ["text"] = text }).ToArray()); var mine = new JsonObject { ["role"] = "user", ["content"] = c }; said.Add(mine);
            JsonNode a; try { a = Call(l, HttpMethod.Post, "/chat/completions", new JsonObject { ["model"] = model, ["messages"] = said.DeepClone() }, stop); } catch { said.Remove(mine); throw; }
            var t = a["choices"]?[0]?["message"]?["content"] is { } x ? x is JsonArray parts ? string.Concat(parts.Select(p => p?["text"]?.ToString())) : x.ToString() : ""; if (t.Length == 0) { said.Remove(mine); throw new Claude.Problem($"{l.Name} gave no answer. Try again."); }
            t = Regex.Replace(t, @"(?s)^\s*<think>.*?</think>\s*", ""); said.Add(new JsonObject { ["role"] = "assistant", ["content"] = t }); var u = a["usage"]; long N(params string[] path) { JsonNode? n = u; foreach (var p in path) n = (n as JsonObject)?[p]; return n is JsonValue v && v.TryGetValue<double>(out var d) ? (long)d : 0; } var again = N("prompt_tokens_details", "cached_tokens"); used = new() { In = Math.Max(0, N("prompt_tokens") - again), Again = again, Out = N("completion_tokens"), Asks = 1 }; return t;
        }
        string Codex_(JsonNode content, CancellationToken stop, out Usage.Sum used)
        {
            var file = Path.Combine(Log.Home, prompt[..^4] + "-codex.txt"); File.WriteAllText(file, "You are not working on code here. You have no tools and need none: only answer, in exactly the form that is asked for.\n\n" + Program.Read(prompt), new UTF8Encoding(false)); var (text, pics) = Parts(content); var shots = new List<string>();
            try
            {
                foreach (var p in pics) { var f = Path.Combine(Path.GetTempPath(), "halo-" + Guid.NewGuid().ToString("N") + (p.Contains("image/png") ? ".png" : ".jpg")); File.WriteAllBytes(f, Convert.FromBase64String(p[(p.IndexOf(',') + 1)..])); shots.Add(f); }
                var args = $"exec --json --sandbox read-only --skip-git-repo-check --web-search disabled {(thread.Length == 0 ? "--no-subagents " : "")}{Off} -c approval_policy=never -c project_doc_max_bytes=0 -c \"model_instructions_file='{file}'\"" + (model.Length > 0 ? $" --model \"{Regex.Replace(model, @"[^\w.:/-]", "")}\"" : "") + (thread.Length > 0 ? " resume " + thread : "") + string.Concat(shots.Select(f => $" -i \"{f}\"")) + " -";
                var i = Run(args); i.RedirectStandardError = i.RedirectStandardInput = i.RedirectStandardOutput = true; i.StandardInputEncoding = new UTF8Encoding(false); i.StandardOutputEncoding = i.StandardErrorEncoding = Encoding.UTF8; Process q; try { q = Process.Start(i)!; } catch (System.ComponentModel.Win32Exception e) { throw new Claude.Problem("Codex does not start: " + e.Message); }
                using (q) using (stop.Register(() => { try { q.Kill(true); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception or AggregateException) { } }))
                {
                    now = q; var err = new StringBuilder(); q.ErrorDataReceived += (_, e) => { if (e.Data != null) lock (err) err.Append(e.Data).Append('\n'); }; q.BeginErrorReadLine(); try { q.StandardInput.Write(text); q.StandardInput.Close(); } catch (IOException) { } string answer = "", why = ""; Usage.Sum sum = new();
                    while (q.StandardOutput.ReadLine() is { } line)
                    {
                        JsonNode? e; try { e = JsonNode.Parse(line); } catch (JsonException) { continue; }
                        switch ((string?)e?["type"]) { case "thread.started": thread = Regex.Replace(e!["thread_id"]?.ToString() ?? "", "[^0-9a-fA-F-]", ""); break; case "item.completed": { var it = e!["item"] as JsonObject; if (it != null && it["type"]?.ToString() == "agent_message") answer = it["text"]?.ToString() ?? ""; break; } case "turn.failed": why = e!["error"]?["message"]?.ToString() ?? "it failed"; break; case "error": why = e!["message"]?.ToString() ?? "it failed"; break;
                            case "turn.completed": { why = ""; var u = e!["usage"]; long N(string k) => u?[k] is JsonValue v && v.TryGetValue<double>(out var d) ? (long)d : 0; var all = new Usage.Sum { Again = N("cached_input_tokens"), Out = N("output_tokens") }; all.In = Math.Max(0, N("input_tokens") - all.Again); var was = all.In < before.In ? new() : before; before = all; sum = new() { In = all.In - was.In, Again = Math.Max(0, all.Again - was.Again), Out = Math.Max(0, all.Out - was.Out), Asks = 1 }; break; } }
                    }
                    q.WaitForExit(10_000); now = null; stop.ThrowIfCancellationRequested(); used = sum; if (answer.Length > 0 && why.Length == 0) return answer; lock (err) if (why.Length == 0) why = err.ToString(); var low = why.ToLowerInvariant();
                    throw new Claude.Problem(low.Contains("not logged in") || low.Contains("401") || low.Contains("sign in again") ? "ChatGPT is signed out. Open AI connections in Halo Bot and sign in." : low.Contains("unexpected argument") || low.Contains("unknown feature") ? "Your Codex is too old. Open a terminal and type: codex update" : low.Contains("limit") ? "Your ChatGPT plan has reached its limit for now: " + Eyes.Clean(why, 220) : "ChatGPT said: " + Eyes.Clean(why.Length > 0 ? why : "nothing. Try again.", 240));
                }
            }
            finally { foreach (var f in shots) try { File.Delete(f); } catch (IOException) { } }
        }
        public void Dispose() { Over = true; Cut(); try { now?.Kill(true); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception or AggregateException) { } }
    }
}
