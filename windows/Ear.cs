using System.Diagnostics;
using System.Collections.Concurrent;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using SherpaOnnx;

namespace HaloPilot;

/// <summary>
/// Hears speech with models on this computer. Nothing it hears is stored or leaves the computer from here. A tiny model decides whether
/// someone speaks, a small one follows the words, and a large one hears an order once more when it is complete.
/// </summary>
public sealed class Ear : IDisposable
{
    const int Rate = 16000, Step = 512, Late = 24, Before = 14, Longest = 430;
    public interface ITo { void Partly(string text, bool music, float loud); void Heard(string text, string small, bool music); bool Wants(string small, bool music, float seconds); void Broken(string why); void Level(float v); }
    readonly ITo to; volatile bool off; Thread? t;
    /// <summary>Halo itself is speaking.</summary>
    public volatile bool Speaking;
    /// <summary>How well the computer's own sound is taken out, in decibels.</summary>
    public float Takes { get; private set; }
    public bool Ready { get; private set; }
    public Ear(ITo to) { this.to = to; }
    public void Start() { t = new Thread(Run) { IsBackground = true, Name = "ear", Priority = ThreadPriority.AboveNormal }; t.Start(); }
    public void Dispose() { off = true; t?.Join(3000); }

    static string Dir => Path.Combine(AppContext.BaseDirectory, "ear") + Path.DirectorySeparatorChar;

    static OnlineRecognizer Small()
    {
        var c = new OnlineRecognizerConfig();
        c.ModelConfig.Transducer.Encoder = Dir + "encoder.onnx"; c.ModelConfig.Transducer.Decoder = Dir + "decoder.onnx"; c.ModelConfig.Transducer.Joiner = Dir + "joiner.onnx";
        c.ModelConfig.Tokens = Dir + "tokens.txt"; c.ModelConfig.NumThreads = 2; c.EnableEndpoint = 0;
        return new OnlineRecognizer(c);
    }
    static VoiceActivityDetector Detector()
    {
        var c = new VadModelConfig();
        c.SileroVad.Model = Dir + "speech.onnx"; c.SileroVad.Threshold = .42f; c.SileroVad.MinSpeechDuration = .06f; c.SileroVad.MinSilenceDuration = .06f; c.SileroVad.WindowSize = Step; c.SampleRate = Rate; c.NumThreads = 1;
        return new VoiceActivityDetector(c, 4);
    }

    /// <summary>Brings any sound to one channel at 16000 a second.</summary>
    sealed class Down
    {
        const int Taps = 48; readonly float[] line = new float[Taps]; int at; long n; double due; readonly double rate; readonly WaveFormat f; readonly float[] win = new float[Taps + 1];
        public Down(WaveFormat f) { this.f = f; rate = f.SampleRate; }
        public float[] Take(byte[] b, int bytes)
        {
            var o = new List<float>(bytes / Math.Max(1, f.BlockAlign) / 2 + 8);
            bool real = f.Encoding == WaveFormatEncoding.IeeeFloat || f is WaveFormatExtensible { SubFormat: var g } && g == new Guid("00000003-0000-0010-8000-00aa00389b71");
            int size = f.BitsPerSample / 8;
            for (int i = 0; i + f.BlockAlign <= bytes; i += f.BlockAlign)
            {
                float v = 0; int ch = Math.Min(f.Channels, 2);
                for (int c = 0; c < ch; c++) { int p = i + c * size; v += real ? BitConverter.ToSingle(b, p) : size == 2 ? BitConverter.ToInt16(b, p) / 32768f : size == 3 ? ((b[p] | b[p + 1] << 8 | (sbyte)b[p + 2] << 16) / 8388608f) : BitConverter.ToInt32(b, p) / 2147483648f; }
                line[at] = v / ch; at = (at + 1) % Taps; n++;
                while (due < n)
                {
                    double back = n - 1 - due, s = 0, w = 0, cut = Math.Min(1, 2 * 7200.0 / rate);
                    for (int k = 0; k < Taps; k++) { double x = k - Taps / 2.0 + (1 - back), h = x == 0 ? 1 : Math.Sin(Math.PI * cut * x) / (Math.PI * cut * x); h *= .5 + .5 * Math.Cos(Math.PI * Math.Clamp(x / (Taps / 2.0), -1, 1)); s += h * line[(at + Taps - 1 - k) % Taps]; w += h; }
                    o.Add((float)(s / w)); due += rate / Rate;
                }
            }
            return o.ToArray();
        }
    }

    readonly BlockingCollection<float[]> mic = new(400); readonly Echo echo = new();
    long played; float loud; readonly Stopwatch clock = Stopwatch.StartNew(); long songs;
    volatile float song;

    /// <summary>For the tests: this is heard in place of the microphone.</summary>
    public void Pretend(float[] x) { for (int i = 0; i < x.Length; i += 1600) mic.Add(x[i..Math.Min(x.Length, i + 1600)]); }
    public bool Deaf;

    IDisposable? Listen()
    {
        if (Deaf) return null;
        using var e = new MMDeviceEnumerator(); var d = Pick(e);
        used = d.ID; Mic = d.FriendlyName; loudest = 0; opened = clock.ElapsedMilliseconds; follows = Default(e);
        var c = new WasapiCapture(d, false, 40); var z = new Down(c.WaveFormat);
        c.DataAvailable += (_, a) => { if (a.BytesRecorded == 0) return; var x = z.Take(a.Buffer, a.BytesRecorded); float top = 0; foreach (var v in x) top = Math.Max(top, Math.Abs(v)); loudest = Math.Max(loudest, top); Level = Math.Max(top, Level * .8f); if (!mic.TryAdd(x)) dropped++; };
        c.RecordingStopped += (_, a) => { if (!off) { Log.Write("ear: microphone stopped " + a.Exception?.Message); lost = true; } };
        c.StartRecording(); Log.Write("ear: " + d.FriendlyName + ", " + c.WaveFormat.SampleRate); return c;
    }
    volatile bool lost; volatile float loudest; string used = "", follows = ""; long opened; int dropped; readonly HashSet<string> silent = new();
    /// <summary>The microphone in use, and how loud it is right now, 0 to 1.</summary>
    public string Mic { get; private set; } = ""; public float Level { get; private set; }
    static string Default(MMDeviceEnumerator e) { try { return e.GetDefaultAudioEndpoint(DataFlow.Capture, Role.Console).ID; } catch (System.Runtime.InteropServices.COMException) { return ""; } }
    /// <summary>The one the user chose; else the one Windows uses, then the one for calls, then any that gives sound.</summary>
    MMDevice Pick(MMDeviceEnumerator e)
    {
        var all = e.EnumerateAudioEndPoints(DataFlow.Capture, DeviceState.Active).ToList();
        var want = new List<string?> { Store.D.Mic, Default(e) }; try { want.Add(e.GetDefaultAudioEndpoint(DataFlow.Capture, Role.Communications).ID); } catch (System.Runtime.InteropServices.COMException) { }
        foreach (var w in want) if (w is { Length: > 0 } && !silent.Contains(w) && all.FirstOrDefault(d => d.ID == w) is { } d) return d;
        return all.FirstOrDefault(d => !silent.Contains(d.ID) && !d.FriendlyName.Contains("Stereo Mix", StringComparison.OrdinalIgnoreCase)) ?? all.FirstOrDefault(d => d.ID == Default(e)) ?? all.FirstOrDefault() ?? e.GetDefaultAudioEndpoint(DataFlow.Capture, Role.Console);
    }
    /// <summary>All microphones: name and whether it is the one in use.</summary>
    public static List<(string Id, string Name)> Mics() { try { using var e = new MMDeviceEnumerator(); return e.EnumerateAudioEndPoints(DataFlow.Capture, DeviceState.Active).Select(d => (d.ID, d.FriendlyName)).ToList(); } catch (System.Runtime.InteropServices.COMException) { return new(); } }
    public void Change() { silent.Clear(); lost = true; }
    /// <summary>A microphone that gives nothing but silence is not the right one. And a headset that was plugged in should be used.</summary>
    void Watchful()
    {
        if (Deaf || lost) return;
        if (loudest < 1e-5f && clock.ElapsedMilliseconds - opened > 4000 && silent.Add(used)) { Log.Write("ear: " + Mic + " gives no sound at all, trying another"); lost = true; return; }
        using var e = new MMDeviceEnumerator(); var d = Default(e); if (d.Length > 0 && d != follows) { Log.Write("ear: Windows uses another microphone now"); silent.Clear(); lost = true; }
    }

    // What was said waits here for the large model, so that the ear never does.
    readonly BlockingCollection<(List<float> Sound, string Small, bool Mixed, bool Big, long At)> spoken = new();
    void Understand()
    {
        foreach (var (sound, small, mixed, big, at) in spoken.GetConsumingEnumerable())
            try { var t = big && spoken.Count < 2 ? Sharp.Hear(sound) : ""; to.Heard(t.Length > 0 ? t : small, small, mixed); if (clock.ElapsedMilliseconds - at > 2500) Log.Write($"ear: understood after {clock.ElapsedMilliseconds - at} ms"); } catch (Exception e) { Log.Write("crash: " + e); }
    }

    /// <summary>What the computer plays, exactly as it goes to the speaker.</summary>
    IDisposable? Watch()
    {
        if (Deaf) return null;
        try
        {
            var c = new WasapiLoopbackCapture(); var z = new Down(c.WaveFormat);
            c.DataAvailable += (_, a) =>
            {
                if (a.BytesRecorded == 0) return;
                var x = z.Take(a.Buffer, a.BytesRecorded);
                // Windows gives nothing at all while nothing plays; the clock tells how long that was.
                long now = clock.ElapsedMilliseconds * 16, gap = now - songs - x.Length;
                if (gap > 2400) { echo.hole(gap); songs += gap; }
                echo.song(x, x.Length); songs += x.Length;
                double s = 0; foreach (var v in x) s += v * v; song = Math.Max(song * .9f, (float)Math.Sqrt(s / Math.Max(1, x.Length))); if (song > .003f) Interlocked.Exchange(ref played, clock.ElapsedMilliseconds);
            };
            c.StartRecording(); return c;
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or InvalidOperationException) { Log.Write("ear: cannot hear what is played: " + e.Message); return null; }
    }
    bool Sound => clock.ElapsedMilliseconds - Interlocked.Read(ref played) < 900;

    static float Rms(float[] q) { double s = 0; foreach (var v in q) s += v * v; return (float)Math.Sqrt(s / q.Length); }
    static float[] Lift(float[] q, float level) { float g = Math.Min(25, .07f / Math.Max(level, .002f)); var o = new float[q.Length]; for (int i = 0; i < q.Length; i++) o[i] = Math.Clamp(q[i] * g, -1, 1); return o; }

    void Run()
    {
        OnlineRecognizer r; VoiceActivityDetector vad; IDisposable? m = null, w = null;
        try { r = Small(); vad = Detector(); } catch (Exception e) { Log.Write("ear: " + e); to.Broken("The speech model did not start."); return; }
        Task.Run(Sharp.Open);
        try { m = Listen(); } catch (Exception e) when (e is System.Runtime.InteropServices.COMException or UnauthorizedAccessException) { Log.Write("ear: " + e.Message); to.Broken("I can't use the microphone. In Windows Settings, open Privacy, Microphone, and allow desktop apps."); return; }
        w = Watch(); Ready = true; Log.Write("ear: ready"); new Thread(Understand) { IsBackground = true, Name = "understands" }.Start(); long looked = 0, behind = 0;
        var before = new Queue<float[]>(); var rest = Array.Empty<float>(); OnlineStream? s = null; var all = new List<float>(); int still = 0, len = 0, speech = 0; float level = 0; bool mixed = false; string last = "";
        while (!off)
        {
            if (lost) { lost = false; m?.Dispose(); w?.Dispose(); Thread.Sleep(700); try { m = Listen(); w = Watch(); } catch (Exception e) when (e is System.Runtime.InteropServices.COMException) { lost = true; Thread.Sleep(1500); continue; } }
            if (clock.ElapsedMilliseconds - looked > 5000) { looked = clock.ElapsedMilliseconds; try { Watchful(); } catch (System.Runtime.InteropServices.COMException) { } if (mic.Count > 40 && looked - behind > 20_000) { behind = looked; Log.Write($"ear: {mic.Count * 40} ms behind, {dropped} pieces lost"); } }
            if (!mic.TryTake(out var got, 500)) continue;
            rest = rest.Length == 0 ? got : rest.Concat(got).ToArray();
            int o = 0;
            for (; o + Step <= rest.Length; o += Step)
            {
                var x = echo.clean(rest[o..(o + Step)]); bool sound = Sound; Takes = echo.gain();
                float e = Rms(x); vad.AcceptWaveform(e < .02f ? Lift(x, Math.Max(e, .006f)) : x); bool speaks = vad.IsSpeechDetected(); while (!vad.IsEmpty()) vad.Pop();
                if (sound) mixed = true;
                before.Enqueue(x); while (before.Count > Before) before.Dequeue();
                if (s == null)
                {
                    speech = speaks ? speech + 1 : 0; if (speech < 2) continue;
                    s = r.CreateStream(); level = before.TakeLast(4).Max(Rms); s.AcceptWaveform(Rate, new float[4800]); all.Clear(); mixed = sound; still = len = 0; last = "";
                    foreach (var q in before) { var l = Lift(q, level); s.AcceptWaveform(Rate, l); all.AddRange(l); }
                }
                else { level = Math.Max(level * (mixed ? .99f : .999f), e); var l = Lift(x, level); s.AcceptWaveform(Rate, l); all.AddRange(l); still = speaks ? 0 : still + 1; }
                to.Level(Math.Min(1, e / Math.Max(level, .001f)));
                bool full = ++len > Longest, end = full || still >= Late;
                if (end) s.AcceptWaveform(Rate, new float[20000]);
                while (r.IsReady(s)) r.Decode(s);
                var text = r.GetResult(s).Text.Trim();
                if (!end) { if (text != last) { last = text; if (text.Length > 0) to.Partly(text, mixed, e); } continue; }
                s.Dispose(); s = null; speech = 0; before.Clear();
                if (text.Length > 0) spoken.Add((new List<float>(all), text, mixed, len < Longest && to.Wants(text, mixed, len * Step / (float)Rate), clock.ElapsedMilliseconds));
            }
            rest = o == 0 ? rest : rest[o..];
        }
        spoken.CompleteAdding(); m?.Dispose(); w?.Dispose(); s?.Dispose(); vad.Dispose(); r.Dispose(); Log.Write("ear: off");
    }
}

/// <summary>The large speech model (NVIDIA Parakeet TDT 0.6b v3, CC BY 4.0). Loaded once from the internet, then it works without.</summary>
public static class Sharp
{
    const string From = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"; const long Size = 488140948;
    static readonly Dictionary<string, string> Sums = new() {
        ["encoder.int8.onnx"] = "d3b34b1c10a55f1346d8d7d9ab20e162ecda65dc128c3eb46cc80580d5e126ec",
        ["encoder.int8.weights"] = "20ae5418d9d0a91e0ebe711d1c308dc01b63995aa7e46da42ab2b4e53106e98f",
        ["decoder.int8.onnx"] = "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5",
        ["joiner.int8.onnx"] = "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98",
        ["tokens.txt"] = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"
    };
    static string Home => Path.Combine(Log.Home, "sharp"); static string Mark => Path.Combine(Home, "whole");
    static OfflineRecognizer? r; static readonly object gate = new(); static int busy;
    public static string State = ""; public static event Action? Changed;
    public static bool There => File.Exists(Mark); public static bool Loading => busy == 1;
    static void Tell(string s) { if (s == State) return; State = s; Changed?.Invoke(); }

    public static void Open()
    {
        if (!There) return;
        lock (gate)
        {
            if (r != null) return;
            try
            {
                var w = Stopwatch.StartNew(); var c = new OfflineRecognizerConfig(); var d = Home + Path.DirectorySeparatorChar;
                c.ModelConfig.Transducer.Encoder = d + "encoder.int8.onnx"; c.ModelConfig.Transducer.Decoder = d + "decoder.int8.onnx"; c.ModelConfig.Transducer.Joiner = d + "joiner.int8.onnx"; c.ModelConfig.Tokens = d + "tokens.txt"; c.ModelConfig.ModelType = "nemo_transducer"; c.ModelConfig.NumThreads = Math.Clamp(Environment.ProcessorCount / 2, 2, 6);
                var x = new OfflineRecognizer(c); using var s = x.CreateStream(); s.AcceptWaveform(16000, new float[16000]); x.Decode(s); r = x; Log.Write($"sharp: ready after {w.ElapsedMilliseconds} ms");
            }
            catch (Exception e) { Log.Write("sharp: does not start: " + e.Message); }
        }
    }
    public static string Hear(List<float> sound)
    {
        lock (gate)
        {
            if (r == null) return "";
            var w = Stopwatch.StartNew(); var x = new float[sound.Count + 9600]; sound.CopyTo(x, 4800);
            using var s = r.CreateStream(); s.AcceptWaveform(16000, x); r.Decode(s); var t = s.Result.Text.Trim(); Log.Write($"sharp: \"{t}\" after {w.ElapsedMilliseconds} ms"); return t;
        }
    }

    public static async Task Fetch()
    {
        if (There || Interlocked.Exchange(ref busy, 1) == 1) return;
        var pack = Path.Combine(Log.Home, "sharp.tbz");
        try
        {
            Directory.CreateDirectory(Home); Tell("Downloading");
            if (new DriveInfo(Path.GetPathRoot(Log.Home)!).AvailableFreeSpace < 1_300_000_000) { Tell("Needs 1.3 GB of free space"); return; }
            using var h = new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
            for (int n = 0; new FileInfo(pack) is var i && (!i.Exists || i.Length < Size); n++)
                try
                {
                    long had = i.Exists ? i.Length : 0; using var q = new HttpRequestMessage(HttpMethod.Get, From); if (had > 0) q.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(had, null);
                    using var a = await h.SendAsync(q, HttpCompletionOption.ResponseHeadersRead); a.EnsureSuccessStatusCode(); bool more = a.StatusCode == System.Net.HttpStatusCode.PartialContent; if (!more) had = 0;
                    await using var i2 = await a.Content.ReadAsStreamAsync(); await using var o = new FileStream(pack, more ? FileMode.Append : FileMode.Create); var b = new byte[1 << 17]; int k;
                    while ((k = await i2.ReadAsync(b)) > 0) { await o.WriteAsync(b.AsMemory(0, k)); had += k; Tell($"Downloading, {had / 1_000_000 / 4 * 4} of {Size / 1_000_000} MB"); }
                }
                catch (Exception e) when (e is HttpRequestException or IOException) { Log.Write("sharp: " + e.Message); if (n >= 8) throw; await Task.Delay(3000); }
            Tell("Unpacking");
            // Windows brings this program along.
            var tar = Path.Combine(Environment.SystemDirectory, "tar.exe");
            using (var p = Process.Start(new ProcessStartInfo(tar, $"-xjf \"{pack}\" -C \"{Home}\" --strip-components=1") { CreateNoWindow = true, UseShellExecute = false })!) { await p.WaitForExitAsync(); if (p.ExitCode != 0) { File.Delete(pack); throw new IOException("it could not be unpacked"); } }
            foreach (var (f, sum) in Sums) { await using var x = File.OpenRead(Path.Combine(Home, f)); if (!Convert.ToHexString(await System.Security.Cryptography.SHA256.HashDataAsync(x)).Equals(sum, StringComparison.OrdinalIgnoreCase)) { x.Close(); File.Delete(pack); throw new IOException(f + " arrived damaged"); } }
            File.Delete(pack); File.WriteAllText(Mark, ""); Tell(""); Log.Write("sharp: loaded"); Open();
        }
        catch (Exception e) when (e is HttpRequestException or IOException or UnauthorizedAccessException or System.ComponentModel.Win32Exception) { Log.Write("sharp: not loaded: " + e.Message); Tell("Stopped. Click to go on"); }
        finally { busy = 0; Changed?.Invoke(); }
    }
}

/// <summary>Halo's voice: the one that Windows is set to.</summary>
public sealed class Speech
{
    WaveOutEvent? now; readonly object gate = new();
    /// <summary>Says it, then goes on. Comes back at once.</summary>
    public void Say(string text, Action then)
    {
        Hush();
        Task.Run(async () =>
        {
            try
            {
                using var v = new global::Windows.Media.SpeechSynthesis.SpeechSynthesizer(); v.Options.SpeakingRate = 1.12;
                var s = await v.SynthesizeTextToStreamAsync(text); var m = new MemoryStream(); using (var i = s.AsStreamForRead()) await i.CopyToAsync(m); m.Position = 0;
                var o = new WaveOutEvent { DesiredLatency = 120 }; o.Init(new WaveFileReader(m)); var done = new TaskCompletionSource(); o.PlaybackStopped += (_, _) => done.TrySetResult();
                lock (gate) now = o; o.Play(); await Task.WhenAny(done.Task, Task.Delay(4000 + text.Length * 110)); lock (gate) { if (now == o) now = null; } o.Dispose();
            }
            catch (Exception e) { Log.Write("speech: " + e.Message); }
            finally { then(); }
        });
    }
    public void Hush() { lock (gate) { now?.Stop(); now = null; } }
}
