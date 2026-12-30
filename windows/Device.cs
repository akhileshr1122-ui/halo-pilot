using System.Diagnostics;
using System.Globalization;
using System.Management;
using System.Runtime.InteropServices;
using Microsoft.Win32;
using NAudio.CoreAudioApi;

namespace HaloPilot;

/// <summary>Volume, brightness, radios, power: what the computer itself can do. Each gives back what to tell, or "" when it can be seen or heard anyway.</summary>
public static class Device
{
    public sealed class No : Exception { public No(string why) : base(why) { } }

    static MMDevice Speaker() { using var e = new MMDeviceEnumerator(); try { return e.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia); } catch (COMException) { throw new No("I can't find a speaker on this computer."); } }
    public static int Volume { get { using var d = Speaker(); return (int)Math.Round(d.AudioEndpointVolume.MasterVolumeLevelScalar * 100); } }
    public static bool Muted { get { using var d = Speaker(); return d.AudioEndpointVolume.Mute; } }

    static int Aim(string v, int now) => Math.Clamp(v[0] is '+' or '-' ? now + int.Parse(v, CultureInfo.InvariantCulture) : int.Parse(v, CultureInfo.InvariantCulture), 0, 100);

    public static string Do(string what)
    {
        var p = what.Split(' '); var v = p.Length > 1 ? p[1] : "";
        switch (p[0])
        {
            case "volume": { using var d = Speaker(); int to = Aim(v, (int)Math.Round(d.AudioEndpointVolume.MasterVolumeLevelScalar * 100)); d.AudioEndpointVolume.MasterVolumeLevelScalar = to / 100f; if (to > 0 && d.AudioEndpointVolume.Mute) d.AudioEndpointVolume.Mute = false; return $"Volume {to}%"; }
            case "mute": { using var d = Speaker(); d.AudioEndpointVolume.Mute = v == "on"; return v == "on" ? "Muted" : "Sound on"; }
            case "micmute": { using var e = new MMDeviceEnumerator(); try { using var d = e.GetDefaultAudioEndpoint(DataFlow.Capture, Role.Communications); d.AudioEndpointVolume.Mute = v == "on"; } catch (COMException) { throw new No("I can't find a microphone."); } return v == "on" ? "Microphone off. I can't hear you now either: click the ring to turn it on." : "Microphone on"; }
            case "brightness": return $"Brightness {Bright(v)}%";
            case "dark": Dark(v == "on"); return v == "on" ? "Dark mode" : "Light mode";
            case "wifi": return Radio(global::Windows.Devices.Radios.RadioKind.WiFi, v == "on", "Wi-Fi");
            case "bluetooth": return Radio(global::Windows.Devices.Radios.RadioKind.Bluetooth, v == "on", "Bluetooth");
            case "lock": if (!Win.LockWorkStation()) throw new No("Windows did not let me lock it."); return "Locked";
            case "sleep": SetSuspendState(false, false, false); return "";
            case "screenoff": Win.PostMessage(0xFFFF, 0x112, 0xF170, 2); return "";
            case "shutdown": Run("shutdown", "/s /t 15"); return "Shutting down in 15 seconds. Say cancel the shutdown to stop it.";
            case "restart": Run("shutdown", "/r /t 15"); return "Restarting in 15 seconds. Say cancel the restart to stop it.";
            case "signout": Run("shutdown", "/l"); return "";
            case "abort": Run("shutdown", "/a"); return "Okay, it stays on.";
            case "emptybin": { int r = SHEmptyRecycleBin(0, null, 7); return r is 0 or -2147418113 ? "The Recycle Bin is empty" : throw new No("Windows did not empty it."); }
            case "battery": { var s = new PowerStatus(); if (!GetSystemPowerStatus(ref s) || s.flag is 128 or 255 || s.percent > 100) return "This computer has no battery."; return $"The battery is at {s.percent} percent{(s.line == 1 ? " and charging" : s.left > 0 ? $", about {Span(s.left)} left" : "")}."; }
            case "time": return "It's " + DateTime.Now.ToString("h:mm tt", CultureInfo.InvariantCulture) + ".";
            case "date": return "It's " + DateTime.Now.ToString("dddd, MMMM d, yyyy", CultureInfo.InvariantCulture) + ".";
            case "storage": { var d = new DriveInfo(Path.GetPathRoot(Environment.SystemDirectory)!); return $"{d.AvailableFreeSpace / 1_000_000_000} of {d.TotalSize / 1_000_000_000} gigabytes are free."; }
            case "ip": { try { using var s = new System.Net.Sockets.Socket(System.Net.Sockets.AddressFamily.InterNetwork, System.Net.Sockets.SocketType.Dgram, 0); s.Connect("192.0.2.1", 65530); return "Your address in this network is " + ((System.Net.IPEndPoint)s.LocalEndPoint!).Address + "."; } catch (System.Net.Sockets.SocketException) { throw new No("This computer is not connected."); } }
        }
        throw new No("I don't know how to do that.");
    }
    static string Span(int s) => s >= 7200 ? $"{Math.Round(s / 3600.0)} hours" : s >= 3600 ? "an hour" : $"{Math.Max(1, s / 60)} minutes";
    static void Run(string f, string a) { using var p = Process.Start(new ProcessStartInfo(f, a) { CreateNoWindow = true, UseShellExecute = false }); }

    [StructLayout(LayoutKind.Sequential)] struct PowerStatus { public byte line, flag, percent, saver; public int left, full; }
    [DllImport("kernel32.dll")] static extern bool GetSystemPowerStatus(ref PowerStatus s);
    [DllImport("powrprof.dll")] static extern bool SetSuspendState(bool hibernate, bool force, bool noWake);
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] static extern int SHEmptyRecycleBin(nint h, string? root, uint flags);

    // ---- Brightness: laptops by WMI, monitors on a cable by DDC/CI.

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct Physical { public nint handle; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string name; }
    delegate bool EachMonitor(nint m, nint dc, nint r, nint d);
    [DllImport("user32.dll")] static extern bool EnumDisplayMonitors(nint dc, nint clip, EachMonitor e, nint d);
    [DllImport("dxva2.dll")] static extern bool GetNumberOfPhysicalMonitorsFromHMONITOR(nint m, out uint n);
    [DllImport("dxva2.dll", CharSet = CharSet.Unicode)] static extern bool GetPhysicalMonitorsFromHMONITOR(nint m, uint n, [Out] Physical[] p);
    [DllImport("dxva2.dll")] static extern bool GetMonitorBrightness(nint h, out uint min, out uint now, out uint max);
    [DllImport("dxva2.dll")] static extern bool SetMonitorBrightness(nint h, uint v);
    [DllImport("dxva2.dll")] static extern bool DestroyPhysicalMonitors(uint n, Physical[] p);

    static int Bright(string v)
    {
        int? is_ = null;
        try
        {
            using var q = new ManagementObjectSearcher(@"root\WMI", "SELECT CurrentBrightness FROM WmiMonitorBrightness WHERE Active=TRUE");
            foreach (ManagementObject o in q.Get()) is_ = Convert.ToInt32(o["CurrentBrightness"]);
            if (is_ is int now)
            {
                int to = Aim(v, now);
                using var w = new ManagementObjectSearcher(@"root\WMI", "SELECT * FROM WmiMonitorBrightnessMethods WHERE Active=TRUE");
                foreach (ManagementObject o in w.Get()) o.InvokeMethod("WmiSetBrightness", new object[] { 1u, (byte)to });
                is_ = to;
            }
        }
        catch (Exception e) when (e is ManagementException or COMException or UnauthorizedAccessException) { }
        // The monitors on a cable follow.
        EnumDisplayMonitors(0, 0, (m, _, _, _) =>
        {
            if (!GetNumberOfPhysicalMonitorsFromHMONITOR(m, out var n) || n == 0) return true;
            var p = new Physical[n];
            if (!GetPhysicalMonitorsFromHMONITOR(m, n, p)) return true;
            foreach (var x in p) if (GetMonitorBrightness(x.handle, out var lo, out var at, out var hi) && hi > lo) { int to = Aim(v, (int)((at - lo) * 100 / (hi - lo))); if (SetMonitorBrightness(x.handle, (uint)(lo + (hi - lo) * to / 100))) is_ ??= to; }
            DestroyPhysicalMonitors(n, p);
            return true;
        }, 0);
        return is_ ?? throw new No("This screen does not let programs change its brightness. Use the buttons on the monitor.");
    }

    static void Dark(bool on)
    {
        using var k = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
        foreach (var n in new[] { "AppsUseLightTheme", "SystemUsesLightTheme" }) k.SetValue(n, on ? 0 : 1, RegistryValueKind.DWord);
        Win.SendMessageTimeout(0xFFFF, 0x1A, 0, "ImmersiveColorSet", 2, 400, out _);
    }

    static string Radio(global::Windows.Devices.Radios.RadioKind kind, bool on, string name)
    {
        return Task.Run(async () =>
        {
            if (await global::Windows.Devices.Radios.Radio.RequestAccessAsync() != global::Windows.Devices.Radios.RadioAccessStatus.Allowed) throw new No($"Windows did not let me switch {name}.");
            var all = (await global::Windows.Devices.Radios.Radio.GetRadiosAsync()).Where(r => r.Kind == kind).ToList();
            if (all.Count == 0) throw new No($"This computer has no {name}.");
            foreach (var r in all) await r.SetStateAsync(on ? global::Windows.Devices.Radios.RadioState.On : global::Windows.Devices.Radios.RadioState.Off);
            return name + (on ? " on" : " off");
        }).GetAwaiter().GetResult();
    }
}

/// <summary>Turns other programs down while someone speaks, as Duet does with music. Each program keeps its own place on the slider.</summary>
public sealed class Ducker
{
    readonly Dictionary<string, (SimpleAudioVolume Slider, float Was)> down = new();
    readonly object gate = new();
    Timer? up;
    public bool Is { get { lock (gate) return down.Count > 0; } }

    /// <summary>Down at once; back up when nobody asks for it again within `ms`.</summary>
    public void Down(int ms)
    {
        lock (gate)
        {
            if (down.Count == 0)
                try
                {
                    using var e = new MMDeviceEnumerator(); var d = e.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
                    var all = d.AudioSessionManager.Sessions;
                    for (int i = 0; i < all.Count; i++)
                    {
                        var s = all[i];
                        if (s.State != NAudio.CoreAudioApi.Interfaces.AudioSessionState.AudioSessionStateActive || s.GetProcessID == Environment.ProcessId) continue;
                        float was = s.SimpleAudioVolume.Volume;
                        if (was < .05f) continue;
                        s.SimpleAudioVolume.Volume = was * .12f;
                        down[s.GetSessionInstanceIdentifier] = (s.SimpleAudioVolume, was);
                    }
                    if (down.Count > 0) Log.Write("ear: other sound down");
                }
                catch (COMException) { }
            up?.Dispose(); up = new Timer(_ => Up(), null, ms, Timeout.Infinite);
        }
    }
    public void Up()
    {
        lock (gate)
        {
            up?.Dispose(); up = null;
            // Whoever moved the slider in between meant it.
            foreach (var (s, was) in down.Values) try { if (Math.Abs(s.Volume - was * .12f) < .02f) s.Volume = was; } catch (COMException) { }
            if (down.Count > 0) Log.Write("ear: other sound back");
            down.Clear();
        }
    }
}

/// <summary>What happened, for finding out why something failed. Only in memory and in one small file on this computer.</summary>
public static class Log
{
    static readonly LinkedList<string> all = new();
    public static readonly string Home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "HaloPilot");
    public static void Write(string s)
    {
        s = DateTime.Now.ToString("HH:mm:ss.fff ", CultureInfo.InvariantCulture) + s.Replace("\r", "").Replace("\n", " ⏎ ");
        lock (all)
        {
            all.AddLast(s); while (all.Count > (Program.Testing ? 20_000 : 600)) all.RemoveFirst();
            try { Directory.CreateDirectory(Home); var f = Path.Combine(Home, "log.txt"); if (File.Exists(f) && new FileInfo(f).Length > 2_000_000) File.Delete(f); File.AppendAllText(f, s + "\n"); } catch (IOException) { }
        }
        if (Program.Testing) Console.WriteLine(s);
    }
    public static string Text { get { lock (all) return string.Join("\n", all); } }
}
