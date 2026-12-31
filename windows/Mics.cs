using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace HaloPilot;

/// <summary>The microphones of this computer. The tests put pretend ones in their place.</summary>
public interface IMics { List<(string Id, string Name)> All(); string Default(); string ForCalls(); IWaveIn Open(string id); /// <summary>What Windows itself has against it: muted, turned down, not allowed. "" when all is well.</summary>
    string Against(string id); }

public sealed class WindowsMics : IMics
{
    static string Of(Role r) { using var e = new MMDeviceEnumerator(); try { using var d = e.GetDefaultAudioEndpoint(DataFlow.Capture, r); return d.ID; } catch (COMException) { return ""; } }
    public List<(string Id, string Name)> All() { try { using var e = new MMDeviceEnumerator(); return e.EnumerateAudioEndPoints(DataFlow.Capture, DeviceState.Active).Select(d => { using (d) return (d.ID, d.FriendlyName); }).ToList(); } catch (COMException) { return new(); } }
    public string Default() => Of(Role.Console);
    public string ForCalls() => Of(Role.Communications);
    public IWaveIn Open(string id) { using var e = new MMDeviceEnumerator(); return new WasapiCapture(e.GetDevice(id), false, 40); }
    static bool Denied(string path) { using var k = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore\microphone" + path); return k?.GetValue("Value") as string == "Deny"; }
    public string Against(string id)
    {
        if (Denied("") || Denied(@"\NonPackaged")) return "Windows does not let programs use the microphone. Open Settings, Privacy & security, Microphone, and turn on “Let desktop apps access your microphone”";
        try { using var e = new MMDeviceEnumerator(); using var d = e.GetDevice(id); var v = d.AudioEndpointVolume; if (v.Mute) return "It is muted in Windows"; if (v.MasterVolumeLevelScalar < .02f) return "Its volume in Windows is at zero"; } catch (COMException) { }
        return "";
    }
}

/// <summary>
/// Keeps one microphone open, whatever happens to it: unplugged, asleep, taken away, or silent for good. It says in plain words what is wrong,
/// and never gives up. Only a microphone that stops by itself is opened again; one that was closed here is not.
/// </summary>
public sealed class Mouth : IDisposable
{
    sealed class Line : IDisposable
    {
        public readonly string Id, Name; public readonly Stopwatch Age = Stopwatch.StartNew(); readonly IWaveIn w; volatile bool ended;
        /// <summary>The loudest there was, the loudest lately, when sound came last, and whether it stopped by itself.</summary>
        public volatile float Top, Lately; public long Last; public volatile bool Fell; public volatile string Why = ""; public bool Came => Last > 0;
        public Line(string id, string name, IWaveIn w, Action<float[]>? to)
        {
            Id = id; Name = name; this.w = w; var z = new Ear.Down(w.WaveFormat);
            w.DataAvailable += (_, a) => { if (ended || a.BytesRecorded == 0) return; Interlocked.Exchange(ref Last, Math.Max(1, Age.ElapsedMilliseconds)); var x = z.Take(a.Buffer, a.BytesRecorded); float t = 0; foreach (var v in x) t = Math.Max(t, Math.Abs(v)); Top = Math.Max(Top, t); Lately = Math.Max(t, Lately * .97f); to?.Invoke(x); };
            // It also "stops" when it is closed here. That is no reason to open it again.
            w.RecordingStopped += (_, a) => { if (ended) return; Why = a.Exception?.Message ?? ""; Fell = true; };
            try { w.StartRecording(); } catch { ended = true; w.Dispose(); throw; }
        }
        public void Dispose() { if (ended) return; ended = true; var t = Task.Run(() => { try { w.Dispose(); } catch (Exception e) { Log.Write("ear: closing " + Name + ": " + e.Message); } }); t.Wait(2000); }
    }

    readonly IMics mics; readonly Action<float[]> to; readonly Func<string?> chosen; readonly Stopwatch clock = Stopwatch.StartNew();
    Line? line; readonly List<Line> tries = new(); string instead = "", wish = ""; long retry, looked, heldFrom; int falls; bool probed; volatile bool again;
    /// <summary>How long a silent microphone is waited for before others are tried beside it, and how long one may give nothing at all.</summary>
    public int Patience = 5000, Stall = 5000, Look = 2000;
    public string Name { get; private set; } = ""; public string Trouble { get; private set; } = ""; public int Opened { get; private set; }
    /// <summary>It works: sound came in the last seconds.</summary>
    public bool Open => line is { Fell: false, Came: true };
    /// <summary>So bad that the user should be told: it never gave a sound, and it is known why.</summary>
    public bool Grave => Trouble.Length > 0 && !Trouble.StartsWith("No sound") && !(line is { } l && l.Top >= Quiet);
    public Mouth(IMics mics, Func<string?> chosen, Action<float[]> to) { this.mics = mics; this.chosen = chosen; this.to = to; }
    public void Dispose() { line?.Dispose(); line = null; Quit(); }
    void Quit() { foreach (var t in tries) t.Dispose(); tries.Clear(); }
    /// <summary>The user chose another one.</summary>
    public void Change() { again = true; }

    /// <summary>The one the user chose; else the one that turned out to work; else the one Windows uses, then the one for calls.</summary>
    string Want(List<(string Id, string Name)> all)
    {
        foreach (var w in new[] { instead, chosen() ?? "", mics.Default(), mics.ForCalls() }) if (w.Length > 0 && all.Any(a => a.Id == w)) return w;
        return all.FirstOrDefault(a => !Odd.IsMatch(a.Name)).Id ?? all.FirstOrDefault().Id ?? "";
    }
    /// <summary>Not tried unasked: not real microphones, or headsets whose music would get worse by it.</summary>
    static readonly Regex Odd = new(@"stereo mix|virtual|cable|voicemeeter|hands-?free|bluetooth|phone link|line in|what u hear", RegexOptions.IgnoreCase);
    static string Say(Exception e) => e switch
    {
        UnauthorizedAccessException => "Windows does not let programs use the microphone. Open Settings, Privacy & security, Microphone, and turn on “Let desktop apps access your microphone”",
        COMException { HResult: unchecked((int)0x8889000A) } => "Another program keeps this microphone for itself",
        COMException { HResult: unchecked((int)0x88890004) } => "The microphone went away",
        _ => "The microphone does not open: " + e.Message
    };
    void Fail(string why) { if (Trouble != why && why.Length > 0) Log.Write("ear: " + why); Trouble = why; }

    /// <summary>Called again and again by the ear. Comes back at once when all is well.</summary>
    public void Watch()
    {
        long now = clock.ElapsedMilliseconds;
        if (again) { again = false; instead = ""; probed = false; falls = 0; retry = 0; line?.Dispose(); line = null; Quit(); Log.Write("ear: another microphone was chosen"); }
        if (line is { } l)
        {
            if (l.Fell) { Log.Write($"ear: {l.Name} stopped by itself {l.Why}"); Down(now, "The microphone stopped"); return; }
            if (l.Age.ElapsedMilliseconds - Interlocked.Read(ref l.Last) > Stall * Math.Min(6, 1 + falls)) { Log.Write($"ear: nothing comes from {l.Name} any more"); Down(now, "The microphone gives nothing"); return; }
            // Works for a while: earlier trouble is forgotten.
            if (l.Came && l.Age.ElapsedMilliseconds > 20_000) falls = 0;
            if (l.Top >= Quiet && Trouble.Length > 0 && l.Came) Fail("");
            if (l.Top >= Quiet && tries.Count > 0) Quit();
            if (tries.Count > 0 && l.Top < Quiet && tries.FirstOrDefault(t => t.Top > .03f) is { } good) { Log.Write($"ear: {l.Name} gives no sound at all, but {good.Name} does"); instead = good.Id; Quit(); line = null; l.Dispose(); retry = 0; }
            else if (tries.Count > 0 && now - heldFrom > 60_000) Quit();
        }
        if (now < looked + Look && line != null || line == null && now < retry) return;
        looked = now; var all = mics.All(); if (all.Count == 0) { line?.Dispose(); line = null; Fail("Windows shows no microphone"); retry = now + 3000; return; }
        if (instead.Length > 0 && all.All(a => a.Id != instead)) instead = "";
        var want = Want(all);
        // Something was plugged in or set in Windows since: the wishes count anew.
        var wishes = (chosen() ?? "") + "|" + mics.Default(); if (wish.Length > 0 && wishes != wish) { instead = ""; probed = false; want = Want(all); } wish = wishes;
        if (line != null && line.Id != want) { Log.Write("ear: goes to another microphone"); line.Dispose(); line = null; Quit(); }
        if (line == null)
        {
            var name = all.First(a => a.Id == want).Name;
            try { line = new Line(want, name, mics.Open(want), to); Name = name; Opened++; Log.Write("ear: " + name); }
            catch (Exception e) when (e is not OutOfMemoryException) { Name = name; Log.Write($"ear: {name}: {e.GetType().Name} {e.HResult:x} {e.Message}"); Down(now, Say(e)); }
            return;
        }
        if (line.Top >= Quiet) { if (Trouble.Length > 0) Fail(""); if (line.Lately < 1e-5f && mics.Against(line.Id) is { Length: > 0 } off) Fail(off); return; }
        // Not one sound since it was opened. Some give pure silence while the room is quiet, so it is never closed for that alone.
        if (line.Age.ElapsedMilliseconds < Patience) return;
        Fail(mics.Against(line.Id) is { Length: > 0 } why ? why : "No sound comes from it yet. Say something, or press Change");
        if (probed) return;
        probed = true; heldFrom = now;
        foreach (var (id, name) in all.Where(a => a.Id != line.Id && !Odd.IsMatch(a.Name)).Take(3)) try { tries.Add(new Line(id, name, mics.Open(id), null)); } catch (Exception e) when (e is not OutOfMemoryException) { Log.Write($"ear: {name}: {e.Message}"); }
        if (tries.Count > 0) Log.Write("ear: listens to " + string.Join(", ", tries.Select(t => t.Name)) + " as well, to find the one that works");
    }
    const float Quiet = 2e-5f;
    void Down(long now, string why) { line?.Dispose(); line = null; Quit(); falls++; Fail(why); retry = now + Math.Min(15_000, 400 * (1L << Math.Min(6, falls))); }
}
