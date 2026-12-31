using System.Diagnostics;

namespace HaloPilot;

/// <summary>
/// Which of the two programs this is. Halo Bot has everything: the bots, the automations, and Halo Pilot inside it, in the same dark look.
/// Halo Pilot is only the voice and the hands for this computer, and has no bots. Each keeps its things in a folder of its own.
/// </summary>
public static class App
{
    public static readonly bool IsBot = Environment.GetEnvironmentVariable("HALO_APP") == "bot" || Path.GetFileNameWithoutExtension(Environment.ProcessPath ?? "").Equals("HaloBot", StringComparison.OrdinalIgnoreCase);
    public static string Name => IsBot ? "Halo Bot" : "Halo Pilot"; public static string Key => IsBot ? "HaloBot" : "HaloPilot"; public static string Icon => IsBot ? "bot.ico" : "halo.ico";
    static string Local(string key) => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), key);
    /// <summary>What Halo Pilot has already, such as the large speech model, is used and not fetched again.</summary>
    public static string Pilots(string what) => Path.Combine(Local("HaloPilot"), what);

    /// <summary>Only one of them listens. Halo Bot has Halo Pilot inside, so it takes its place.</summary>
    public static void Alone()
    {
        if (!IsBot || Program.Testing) return; foreach (var p in Process.GetProcessesByName("HaloPilot")) using (p) try { if (p.SessionId != Process.GetCurrentProcess().SessionId) continue; if (EventWaitHandle.TryOpenExisting("HaloPilot-leave", out var leave)) using (leave) leave.Set(); if (!p.WaitForExit(4000)) p.Kill(); Log.Write("Halo Pilot has left: it is part of Halo Bot"); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception) { }
    }
    /// <summary>Halo Pilot started with Windows. From now on Halo Bot does.</summary>
    public static bool OldStart() { using var k = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", true); if (k?.GetValue("HaloPilot") == null) return false; k.DeleteValue("HaloPilot", false); return true; }
    static readonly string[] Not = { "browser", "sharp", "sharp.tbz", "empty", "log.txt" };
    /// <summary>The first time, Halo Bot takes over what was made in Halo Pilot: bots, routines, rules, shops, settings and the sign-ins of its browser. Halo Pilot keeps its own copy.</summary>
    public static void Import()
    {
        var mark = Path.Combine(Log.Home, "imported"); var from = Local("HaloPilot"); if (!IsBot || File.Exists(mark)) return; Directory.CreateDirectory(Log.Home);
        try
        {
            if (Directory.Exists(from) && !File.Exists(Path.Combine(Log.Home, "settings.json"))) { foreach (var x in Directory.GetFileSystemEntries(from)) if (!Not.Contains(Path.GetFileName(x))) Copy(x, Path.Combine(Log.Home, Path.GetFileName(x))); foreach (var x in new[] { "Local State", @"Default\Network", @"Default\Local Storage", @"Default\IndexedDB", @"Default\Preferences" }) Copy(Path.Combine(from, "browser", "EBWebView", x), Path.Combine(Log.Home, "browser", "EBWebView", x)); Log.Write("took over what Halo Pilot had"); }
            File.WriteAllText(mark, DateTime.Now.ToString("s"));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("not taken over: " + e.Message); }
    }
    static void Copy(string a, string b)
    {
        if (File.Exists(a)) { Directory.CreateDirectory(Path.GetDirectoryName(b)!); try { File.Copy(a, b, true); } catch (IOException e) { Log.Write("not copied: " + Path.GetFileName(a) + ", " + e.Message); } return; }
        if (Directory.Exists(a)) foreach (var x in Directory.GetFileSystemEntries(a)) Copy(x, Path.Combine(b, Path.GetFileName(x)));
    }
}
