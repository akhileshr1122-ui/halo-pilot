using System.Text.Json;

namespace HaloPilot;

/// <summary>What Halo keeps, in one small file on this computer.</summary>
public static class Store
{
    public sealed class Data { public bool Listen { get; set; } public bool Speak { get; set; } = true; public bool Dip { get; set; } = true; public string? Mic { get; set; } public bool Start { get; set; } public bool Seen { get; set; } /// <summary>The first start was gone through: signing in, an AI, and Halo Pilot.</summary>
        public bool Welcomed { get; set; } public double X { get; set; } = -1; public double Y { get; set; } = -1; public List<string> Knows { get; set; } = new(); public List<string> Past { get; set; } = new(); }
    static readonly string file = Path.Combine(Log.Home, "settings.json");
    static readonly object gate = new();
    public static readonly Data D = Load();
    static Data Load() { try { return JsonSerializer.Deserialize<Data>(File.ReadAllText(file)) ?? new(); } catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { return new(); } }
    public static void Save() { lock (gate) try { Directory.CreateDirectory(Log.Home); var t = file + ".new"; File.WriteAllText(t, JsonSerializer.Serialize(D, new JsonSerializerOptions { WriteIndented = true })); File.Move(t, file, true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("settings not saved: " + e.Message); } }

    public static List<string> Knows { get { lock (gate) return D.Knows.ToList(); } }
    public static string Past { get { lock (gate) return string.Join("\n", D.Past); } }
    public static void Learn(string fact) { fact = Eyes.Clean(fact, 200); if (fact.Length < 4 || Rules.TooPrivate(fact)) return; lock (gate) { if (D.Knows.Contains(fact)) return; D.Knows.Add(fact); while (D.Knows.Count > 60) D.Knows.RemoveAt(0); } Log.Write("remember: " + fact); Save(); }
    public static void Did(string task, string end) { if (Rules.TooPrivate(task + " " + end)) return; lock (gate) { D.Past.Add("- " + Eyes.Clean(task, 160) + " => " + Eyes.Clean(end, 260)); while (D.Past.Count > 8) D.Past.RemoveAt(0); } Save(); }
}
