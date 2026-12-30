using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace HaloPilot;

/// <summary>Pretend microphones that behave as the real ones do: they give sound in real time, and say "stopped" also when they are closed.</summary>
sealed class FakeMics : IMics
{
    public sealed class Dev { public string Id = "", Name = ""; public bool Dead, Stalled, Denied, Falls; public string Off = ""; public readonly Queue<float> Said = new(); public int Opens, Now; }
    public readonly List<Dev> Devs = new(); public string Main = "";
    public Dev Add(string id, string name) { var d = new Dev { Id = id, Name = name }; lock (Devs) Devs.Add(d); return d; }
    public List<(string Id, string Name)> All() { lock (Devs) return Devs.Select(d => (d.Id, d.Name)).ToList(); }
    public string Default() => Main; public string ForCalls() => Main;
    public string Against(string id) { lock (Devs) return Devs.FirstOrDefault(d => d.Id == id)?.Off ?? ""; }
    public IWaveIn Open(string id) { Dev d; lock (Devs) d = Devs.First(x => x.Id == id); if (d.Denied) throw new UnauthorizedAccessException("denied"); return new In(d); }
    sealed class In : IWaveIn
    {
        readonly Dev d; volatile bool on; Thread? t; public In(Dev d) { this.d = d; }
        public WaveFormat WaveFormat { get; set; } = WaveFormat.CreateIeeeFloatWaveFormat(48000, 2);
        public event EventHandler<WaveInEventArgs>? DataAvailable; public event EventHandler<StoppedEventArgs>? RecordingStopped;
        public void StartRecording()
        {
            on = true; d.Opens++; Interlocked.Increment(ref d.Now); d.Falls = d.Stalled = false;
            t = new Thread(() =>
            {
                var w = System.Diagnostics.Stopwatch.StartNew(); long n = 0; Exception? why = null;
                while (on)
                {
                    Thread.Sleep(10); if (d.Falls) { why = new InvalidOperationException("the device is gone"); break; }
                    while (on && n < w.ElapsedMilliseconds / 40)
                    {
                        n++; if (d.Stalled) { DataAvailable?.Invoke(this, new WaveInEventArgs(Array.Empty<byte>(), 0)); continue; }
                        // 40 ms: each sample of the voice (16000 a second) three times, on both channels.
                        var b = new byte[640 * 3 * 8]; lock (d.Said) for (int i = 0; i < 640; i++) { float v = d.Said.Count > 0 ? d.Said.Dequeue() : 0; if (d.Dead) v = 0; for (int k = 0; k < 6; k++) BitConverter.TryWriteBytes(b.AsSpan((i * 6 + k) * 4), v); }
                        DataAvailable?.Invoke(this, new WaveInEventArgs(b, b.Length));
                    }
                }
                Interlocked.Decrement(ref d.Now); t = null; RecordingStopped?.Invoke(this, new StoppedEventArgs(why));
            }) { IsBackground = true }; t.Start();
        }
        public void StopRecording() => on = false;
        public void Dispose() { on = false; t?.Join(1500); }
    }
}
