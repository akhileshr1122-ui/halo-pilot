using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

namespace HaloPilot;

/// <summary>Keys, mouse and windows: what goes straight to Windows.</summary>
public static class Win
{
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int L, T, R, B; public readonly int W => R - L; public readonly int H => B - T; }
    [StructLayout(LayoutKind.Sequential)] public struct Point { public int X, Y; }
    [StructLayout(LayoutKind.Sequential)] struct Mouse { public int dx, dy; public int data; public uint flags, time; public nint extra; }
    [StructLayout(LayoutKind.Sequential)] struct Key { public ushort vk, scan; public uint flags, time; public nint extra; }
    [StructLayout(LayoutKind.Explicit)] struct Both { [FieldOffset(0)] public Mouse mi; [FieldOffset(0)] public Key ki; }
    [StructLayout(LayoutKind.Sequential)] struct Input { public uint type; public Both u; }

    [DllImport("user32.dll", SetLastError = true)] static extern uint SendInput(uint n, Input[] i, int size);
    [DllImport("user32.dll")] public static extern nint GetForegroundWindow();
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(nint h);
    [DllImport("user32.dll")] static extern bool BringWindowToTop(nint h);
    [DllImport("user32.dll")] public static extern bool ShowWindow(nint h, int how);
    [DllImport("user32.dll")] public static extern bool IsIconic(nint h);
    [DllImport("user32.dll")] public static extern bool IsWindow(nint h);
    [DllImport("user32.dll")] public static extern bool IsHungAppWindow(nint h);
    [DllImport("user32.dll")] public static extern bool PrintWindow(nint h, nint dc, uint f);
    [DllImport("user32.dll")] public static extern nint GetWindow(nint h, uint what);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(nint h);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(nint h, out uint pid);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(nint h, StringBuilder s, int n);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(nint h, StringBuilder s, int n);
    [DllImport("user32.dll")] public static extern bool GetWindowRect(nint h, out Rect r);
    delegate bool Each(nint h, nint l);
    [DllImport("user32.dll")] static extern bool EnumWindows(Each e, nint l);
    [DllImport("user32.dll")] public static extern bool PostMessage(nint h, uint m, nint w, nint l);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern nint SendMessageTimeout(nint h, uint m, nint w, string l, uint f, uint t, out nint r);
    [DllImport("user32.dll")] public static extern bool SetWindowPos(nint h, nint after, int x, int y, int w, int hh, uint f);
    [DllImport("user32.dll")] public static extern nint GetWindowLongPtr(nint h, int i);
    [DllImport("user32.dll")] public static extern nint SetWindowLongPtr(nint h, int i, nint v);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern bool GetCursorPos(out Point p);
    [DllImport("user32.dll")] public static extern bool LockWorkStation();
    [DllImport("user32.dll")] public static extern bool RegisterHotKey(nint h, int id, uint mod, uint vk);
    [DllImport("user32.dll")] public static extern bool UnregisterHotKey(nint h, int id);
    [DllImport("dwmapi.dll")] static extern int DwmGetWindowAttribute(nint h, int a, out int v, int size);
    [DllImport("user32.dll")] static extern short GetAsyncKeyState(int vk);
    [DllImport("user32.dll")] static extern short VkKeyScan(char c);
    [StructLayout(LayoutKind.Sequential)] struct Last { public uint size, time; }
    [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref Last l);

    const uint Up = 2, Uni = 4, Ext = 1;
    static readonly Dictionary<string, ushort> Names = new()
    {
        ["ctrl"] = 0xA2, ["shift"] = 0xA0, ["alt"] = 0xA4, ["win"] = 0x5B, ["enter"] = 0x0D, ["esc"] = 0x1B, ["escape"] = 0x1B, ["tab"] = 0x09, ["space"] = 0x20, ["backspace"] = 0x08, ["delete"] = 0x2E, ["insert"] = 0x2D,
        ["home"] = 0x24, ["end"] = 0x23, ["pageup"] = 0x21, ["pagedown"] = 0x22, ["left"] = 0x25, ["up"] = 0x26, ["right"] = 0x27, ["down"] = 0x28, ["printscreen"] = 0x2C, ["plus"] = 0xBB, ["minus"] = 0xBD, ["."] = 0xBE, [","] = 0xBC, ["/"] = 0xBF,
        ["playpause"] = 0xB3, ["next"] = 0xB0, ["prev"] = 0xB1, ["stop"] = 0xB2, ["menu"] = 0x5D,
    };
    static readonly HashSet<ushort> Extended = new() { 0x2E, 0x2D, 0x24, 0x23, 0x21, 0x22, 0x25, 0x26, 0x27, 0x28, 0x2C, 0x5B, 0x5D, 0xB0, 0xB1, 0xB2, 0xB3 };

    static ushort Code(string k)
    {
        k = k.Trim().ToLowerInvariant();
        if (Names.TryGetValue(k, out var v)) return v;
        if (k.Length > 1 && k[0] == 'f' && int.TryParse(k[1..], out var f) && f is > 0 and < 25) return (ushort)(0x6F + f);
        if (k.Length == 1 && char.IsLetterOrDigit(k[0])) return char.ToUpperInvariant(k[0]);
        return 0;
    }
    /// <summary>Whether these are keys that exist, such as "ctrl+shift+t".</summary>
    public static bool Knows(string keys) => keys.Split(',').All(c => c.Trim().Length > 0 && c.Trim().Split('+').All(k => Code(k) != 0));

    static Input K(ushort vk, bool up) => new() { type = 1, u = new Both { ki = new Key { vk = vk, flags = (up ? Up : 0) | (Extended.Contains(vk) ? Ext : 0), extra = Mine } } };
    /// <summary>Marks what comes from Halo.</summary>
    public static readonly nint Mine = 0x48414C4F;
    /// <summary>When Halo last did something itself, so that it is not taken for the user.</summary>
    static long acted;
    static bool Send(List<Input> l) { acted = Environment.TickCount64; return SendInput((uint)l.Count, l.ToArray(), Marshal.SizeOf<Input>()) == l.Count; }

    /// <summary>Whether the user moved the mouse or typed in the last moments.</summary>
    public static bool Busy(int ms) { var l = new Last { size = 8 }; if (!GetLastInputInfo(ref l)) return false; long ago = (uint)(Environment.TickCount - (int)l.time); return ago < ms && Environment.TickCount64 - acted > ago + 250; }

    /// <summary>Presses keys, such as "ctrl+a, ctrl+c".</summary>
    public static bool Press(string keys)
    {
        // A key the user still holds would change what these do.
        for (int i = 0; i < 20 && new[] { 0x10, 0x11, 0x12, 0x5B }.Any(v => GetAsyncKeyState(v) < 0); i++) Thread.Sleep(30);
        foreach (var c in keys.Split(','))
        {
            var k = c.Trim().Split('+').Select(Code).ToArray();
            if (k.Length == 0 || k.Contains((ushort)0)) return false;
            var l = new List<Input>();
            foreach (var v in k) l.Add(K(v, false));
            foreach (var v in k.Reverse()) l.Add(K(v, true));
            if (!Send(l)) return false;
            Thread.Sleep(60);
        }
        return true;
    }

    /// <summary>Writes any text, in any language.</summary>
    public static bool Type(string text)
    {
        foreach (var part in text.Replace("\r", "").Chunk(40))
        {
            var l = new List<Input>();
            foreach (var c in part)
            {
                // A new line inside of a chat must not send it.
                if (c == '\n') { l.Add(K(0xA0, false)); l.Add(K(0x0D, false)); l.Add(K(0x0D, true)); l.Add(K(0xA0, true)); continue; }
                foreach (var up in new[] { 0u, Up }) l.Add(new Input { type = 1, u = new Both { ki = new Key { scan = c, flags = Uni | up, extra = Mine } } });
            }
            if (!Send(l)) return false;
            Thread.Sleep(12);
        }
        return true;
    }

    static Input M(uint flags, int data = 0) => new() { type = 0, u = new Both { mi = new Mouse { flags = flags, data = data, extra = Mine } } };
    public static bool Click(int x, int y, string how = "left")
    {
        if (x != int.MinValue) { SetCursorPos(x, y); Thread.Sleep(25); }
        uint d = how == "right" ? 8u : how == "middle" ? 0x20u : 2u;
        var l = new List<Input> { M(d), M(d * 2) };
        if (how == "double") { l.Add(M(d)); l.Add(M(d * 2)); }
        return Send(l);
    }
    public static bool Drag(int x, int y, int x2, int y2)
    {
        SetCursorPos(x, y); Thread.Sleep(40); Send(new() { M(2) }); Thread.Sleep(80);
        for (int i = 1; i <= 20; i++) { SetCursorPos(x + (x2 - x) * i / 20, y + (y2 - y) * i / 20); Send(new() { M(1) }); Thread.Sleep(12); }
        Thread.Sleep(80); return Send(new() { M(4) });
    }
    public static bool Wheel(int steps, bool sideways = false) { bool ok = true; for (int i = 0; i < Math.Abs(steps); i++) { ok &= Send(new() { M(sideways ? 0x1000u : 0x800u, steps > 0 ? 120 : -120) }); Thread.Sleep(18); } return ok; }

    // ---- Windows

    public sealed record Open(nint Handle, string Title, string App, int Pid);

    public static string Title(nint h) { var s = new StringBuilder(512); GetWindowText(h, s, 512); return s.ToString(); }
    public static string Class(nint h) { var s = new StringBuilder(256); GetClassName(h, s, 256); return s.ToString(); }
    public static int Pid(nint h) { GetWindowThreadProcessId(h, out var p); return (int)p; }
    public static string App(nint h) { try { using var p = Process.GetProcessById(Pid(h)); return p.ProcessName.ToLowerInvariant(); } catch (Exception e) when (e is ArgumentException or InvalidOperationException) { return ""; } }
    static readonly int Me = Environment.ProcessId;
    public static bool Ours(nint h) => Pid(h) == Me;

    static nint before;
    /// <summary>The window the user works in. Halo's own do not count.</summary>
    public static nint Front()
    {
        var h = GetForegroundWindow();
        if (h != 0 && !Ours(h)) { before = h; return h; }
        if (before != 0 && IsWindow(before) && IsWindowVisible(before) && !IsIconic(before)) return before;
        return Windows().FirstOrDefault()?.Handle ?? h;
    }

    /// <summary>All windows that a person sees as open, the front one first.</summary>
    public static List<Open> Windows()
    {
        var l = new List<Open>();
        EnumWindows((h, _) =>
        {
            if (!IsWindowVisible(h) || Ours(h)) return true;
            var t = Title(h);
            if (t.Length == 0) return true;
            long ex = GetWindowLongPtr(h, -20);
            if ((ex & 0x80) != 0 && (ex & 0x40000) == 0) return true;
            if (DwmGetWindowAttribute(h, 14, out var cloaked, 4) == 0 && cloaked != 0) return true;
            var c = Class(h);
            if (c is "Progman" or "Shell_TrayWnd" or "Windows.UI.Core.CoreWindow") return true;
            l.Add(new Open(h, t, App(h), Pid(h)));
            return true;
        }, 0);
        return l;
    }

    public static bool Raise(nint h)
    {
        if (h == 0 || !IsWindow(h)) return false;
        if (IsIconic(h)) ShowWindow(h, 9);
        for (int i = 0; i < 4 && GetForegroundWindow() != h; i++)
        {
            // Windows only lets the program with the last key press do this.
            Send(new() { K(0xFC, false), K(0xFC, true) });
            BringWindowToTop(h); SetForegroundWindow(h); Thread.Sleep(60 + i * 60);
        }
        return GetForegroundWindow() == h;
    }
}
