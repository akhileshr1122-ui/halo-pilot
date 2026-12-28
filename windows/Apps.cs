using System.Diagnostics;
using System.Text.RegularExpressions;

namespace HaloPilot;

/// <summary>The programs on this computer, as the Start menu lists them.</summary>
public static class Apps
{
    public sealed record App(string Name, string Id);
    static List<App> all = new(); static long read;
    static readonly object gate = new();

    public static List<App> All()
    {
        lock (gate)
        {
            if (all.Count > 0 && Environment.TickCount64 - read < 600_000) return all;
            // The shell only talks to a thread of this kind.
            var l = new List<App>();
            var t = new Thread(() =>
            {
                try
                {
                    dynamic shell = Activator.CreateInstance(Type.GetTypeFromProgID("Shell.Application")!)!;
                    foreach (dynamic i in shell.NameSpace("shell:AppsFolder").Items()) l.Add(new App((string)i.Name, (string)i.Path));
                }
                catch (Exception e) { Log.Write("apps: " + e.Message); }
            });
            t.SetApartmentState(ApartmentState.STA); t.IsBackground = true; t.Start(); t.Join(20_000);
            if (l.Count > 0) { all = l.ToList(); read = Environment.TickCount64; }
            return all;
        }
    }

    static readonly Dictionary<string, string> Also = new()
    {
        ["chrome"] = "google chrome", ["edge"] = "microsoft edge", ["word"] = "word", ["excel"] = "excel", ["powerpoint"] = "powerpoint", ["vs code"] = "visual studio code", ["code"] = "visual studio code", ["calc"] = "calculator", ["my calculator"] = "calculator", ["notes"] = "sticky notes", ["mail"] = "outlook", ["email"] = "outlook", ["store"] = "microsoft store", ["the store"] = "microsoft store", ["ms paint"] = "paint", ["teams"] = "microsoft teams", ["whats app"] = "whatsapp", ["one note"] = "onenote", ["one drive"] = "onedrive", ["note pad"] = "notepad", ["browser"] = "google chrome", ["power point"] = "powerpoint",
    };
    static string Plain(string s) => Regex.Replace(Regex.Replace(s.ToLowerInvariant(), @"[^\p{L}\p{M}\p{N}+#]+", " "), @"^(?:the|my) | (?:app|program|application)$", "").Trim();

    static int Far(string a, string b)
    {
        var d = Enumerable.Range(0, b.Length + 1).ToArray();
        for (int i = 1; i <= a.Length; i++) { int was = d[0]; d[0] = i; for (int j = 1; j <= b.Length; j++) { int x = d[j]; d[j] = Math.Min(Math.Min(d[j], d[j - 1]) + 1, was + (a[i - 1] == b[j - 1] ? 0 : 1)); was = x; } }
        return d[b.Length];
    }
    static int Fit(string want, string name)
    {
        var n = Plain(name);
        if (n == want) return 100;
        if (Regex.Replace(n, @"^(?:microsoft|google|adobe) | (?:\d{2,4}|desktop|classic|new)$", "") == want) return 95;
        if (n.Replace(" ", "") == want.Replace(" ", "")) return 93;
        if (n.StartsWith(want + " ")) return 80 - Math.Min(20, n.Length - want.Length);
        if ((" " + n + " ").Contains(" " + want + " ")) return 60 - Math.Min(20, n.Length - want.Length);
        // The ear can be a letter off.
        return want.Length > 4 && Far(want, n) <= want.Length / 5 ? 50 : 0;
    }

    public static App? Find(string name)
    {
        var w = Plain(name); if (w.Length == 0) return null;
        if (Also.TryGetValue(w, out var x)) w = x;
        var best = All().Select(a => (a, f: Fit(w, a.Name) - (Regex.IsMatch(a.Name, @"(?i)uninstall|readme|help|website|documentation|manual") ? 45 : 0))).Where(q => q.f > 25).OrderByDescending(q => q.f).ThenBy(q => q.a.Name.Length).FirstOrDefault().a;
        if (best == null && w == "google chrome") return Find("microsoft edge");
        return best;
    }

    public static Win.Open? Window(string name)
    {
        var w = Plain(name); if (Also.TryGetValue(w, out var x)) w = x;
        var l = Win.Windows();
        return l.FirstOrDefault(o => Fit(w, o.App) > 45 || Fit(w, Regex.Replace(o.Title, "^.* [-–—] ", "")) > 45) ?? l.FirstOrDefault(o => Plain(o.Title).Contains(w)) ?? l.FirstOrDefault(o => w.Split(' ').Last().Length > 3 && o.App.Contains(w.Split(' ').Last()));
    }

    /// <summary>Opens it, or brings it to the front when it is open. "" when all is well, else why not.</summary>
    public static string Open(string name, bool fresh = false)
    {
        var a = Find(name); var o = Window(name);
        if (Rules.Never(o?.App ?? "", name) || a != null && Rules.Never("", a.Name) || a != null && Regex.IsMatch(a.Name, @"(?i)^(?:command prompt|windows powershell.*|terminal|registry editor|powershell.*|git bash|git cmd|ubuntu.*|wsl)$")) return $"{a?.Name ?? name} is off limits for Halo. Please open it yourself.";
        if (o != null && !fresh) return Win.Raise(o.Handle) ? "" : $"{name} is open, but Windows did not bring it to the front.";
        if (a == null) return $"I can't find an app called {name}.";
        try { using var p = Process.Start(new ProcessStartInfo("explorer.exe", "\"shell:AppsFolder\\" + a.Id.Replace("\"", "") + "\"") { UseShellExecute = false }); } catch (System.ComponentModel.Win32Exception e) { return e.Message; }
        Log.Write("opens " + a.Name);
        var was = Win.GetForegroundWindow();
        for (int i = 0; i < 60; i++) { Thread.Sleep(150); var w = Window(a.Name); if (w != null) { if (Win.GetForegroundWindow() != w.Handle && i > 6) Win.Raise(w.Handle); if (Win.GetForegroundWindow() == w.Handle) return ""; } else if (i > 25 && Win.GetForegroundWindow() != was && !Win.Ours(Win.GetForegroundWindow())) return ""; }
        return "";
    }

    /// <summary>A web address in the user's own browser.</summary>
    public static string Web(string url)
    {
        if (!Regex.IsMatch(url, "^https?://", RegexOptions.IgnoreCase)) url = "https://" + url;
        if (!Uri.TryCreate(url, UriKind.Absolute, out var u) || u.Scheme is not ("http" or "https")) return "That is not a web address.";
        if (Rules.Never("", u.Host.Replace('.', ' '))) return "That site is off limits for Halo. Please open it yourself.";
        try { using var p = Process.Start(new ProcessStartInfo(u.AbsoluteUri) { UseShellExecute = true }); return ""; } catch (System.ComponentModel.Win32Exception e) { return e.Message; }
    }
}
