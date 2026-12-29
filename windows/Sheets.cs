using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace HaloPilot;

/// <summary>Reads and writes .csv and .xlsx, without Excel.</summary>
public static class Sheets
{
    public static List<Dictionary<string, string>> Read(string name, Stream s) => Table(Regex.IsMatch(name, "(?i)\\.xls[xm]$") ? Excel(s) : Csv(new StreamReader(s).ReadToEnd()));
    public static List<Dictionary<string, string>> Table(List<List<string>> l) { l = l.Where(x => x.Any(c => c.Trim().Length > 0)).ToList(); if (l.Count < 2) return new(); var h = l[0].Select(c => c.Trim()).ToList(); return l.Skip(1).Select(x => { var d = new Dictionary<string, string>(); for (int i = 0; i < h.Count; i++) if (h[i].Length > 0) d.TryAdd(h[i], i < x.Count ? x[i].Trim() : ""); return d; }).ToList(); }
    /// <summary>Data in layers, such as a report by day and product: the largest list in it, with a column for each value.</summary>
    public static List<Dictionary<string, string>> Flat(System.Text.Json.Nodes.JsonNode n)
    {
        System.Text.Json.Nodes.JsonArray? best = null; void Look(System.Text.Json.Nodes.JsonNode? x) { if (x is System.Text.Json.Nodes.JsonArray a) { if (a.Count > 0 && a[0] is System.Text.Json.Nodes.JsonObject && a.Count >= (best?.Count ?? 1)) best = a; } else if (x is System.Text.Json.Nodes.JsonObject o) foreach (var kv in o) Look(kv.Value); } Look(n);
        void Put(System.Text.Json.Nodes.JsonObject o, string pre, Dictionary<string, string> d) { foreach (var kv in o) if (kv.Value is System.Text.Json.Nodes.JsonObject i) Put(i, pre + kv.Key + ".", d); else d[pre + kv.Key] = kv.Value?.ToString() ?? ""; }
        return best?.OfType<System.Text.Json.Nodes.JsonObject>().Select(o => { var d = new Dictionary<string, string>(); Put(o, "", d); return d; }).ToList() ?? new();
    }
    public static List<List<string>> Csv(string t)
    {
        // With tabs in between, quotes are just quotes: that is how Amazon writes its reports.
        var top = t.Split('\n')[0]; if (top.Count(c => c == '\t') > top.Count(c => c == ',') && !top.TrimStart('\uFEFF').StartsWith('"')) return t.TrimStart('\uFEFF').Split('\n').Select(l => l.TrimEnd('\r')).Where(l => l.Length > 0).Select(l => l.Split('\t').ToList()).ToList();
        var l = new List<List<string>>(); var row = new List<string>(); var b = new StringBuilder(); bool q = false; var first = t.Split('\n')[0]; char sep = first.Count(c => c == ';') > first.Count(c => c == ',') ? ';' : first.Contains('\t') ? '\t' : ',';
        for (int i = 0; i < t.Length; i++) { var c = t[i]; if (q) { if (c == '"') { if (i + 1 < t.Length && t[i + 1] == '"') { b.Append('"'); i++; } else q = false; } else b.Append(c); } else if (c == '"') q = true; else if (c == sep) { row.Add(b.ToString()); b.Clear(); } else if (c == '\n') { row.Add(b.ToString()); b.Clear(); l.Add(row); row = new(); } else if (c != '\r' && c != '\uFEFF') b.Append(c); }
        if (b.Length > 0 || row.Count > 0) { row.Add(b.ToString()); l.Add(row); } return l;
    }
    public static List<List<string>> Excel(Stream s)
    {
        using var z = new ZipArchive(s, ZipArchiveMode.Read); XDocument? X(string n) { var e = z.GetEntry(n); if (e == null) return null; using var i = e.Open(); return XDocument.Load(i); }
        var shared = X("xl/sharedStrings.xml")?.Root?.Elements().Select(e => string.Concat(e.Descendants().Where(d => d.Name.LocalName == "t").Select(d => d.Value))).ToList() ?? new();
        var sheet = X("xl/worksheets/sheet1.xml") ?? X(z.Entries.First(e => e.FullName.StartsWith("xl/worksheets/")).FullName)!; var l = new List<List<string>>();
        foreach (var r in sheet.Descendants().Where(e => e.Name.LocalName == "row"))
        {
            var row = new List<string>();
            foreach (var c in r.Elements().Where(e => e.Name.LocalName == "c")) { int col = 0; foreach (var ch in ((string?)c.Attribute("r") ?? "").TakeWhile(char.IsLetter)) col = col * 26 + ch - 64; while (row.Count < col - 1) row.Add(""); var v = c.Elements().FirstOrDefault(e => e.Name.LocalName == "v")?.Value ?? string.Concat(c.Descendants().Where(e => e.Name.LocalName == "t").Select(e => e.Value)); row.Add((string?)c.Attribute("t") == "s" && int.TryParse(v, out var n) && n < shared.Count ? shared[n] : v); }
            l.Add(row);
        }
        return l;
    }

    static List<string> Heads(List<Dictionary<string, string>> l) => l.SelectMany(r => r.Keys).Distinct().ToList();
    public static byte[] Write(string name, List<Dictionary<string, string>> rows)
    {
        var h = Heads(rows); var all = rows.Select(r => h.Select(k => r.GetValueOrDefault(k, "")).ToList()).Prepend(h).ToList();
        // A text that begins like a formula stays a text.
        if (!name.EndsWith(".xlsx", StringComparison.OrdinalIgnoreCase)) return Encoding.UTF8.GetPreamble().Concat(Encoding.UTF8.GetBytes(string.Concat(all.Select(r => string.Join(",", r.Select(c => { if (Regex.IsMatch(c, @"^[=+@]|^-(?![\d.])")) c = "'" + c; return c.IndexOfAny(new[] { ',', '"', '\n', '\r' }) >= 0 ? "\"" + c.Replace("\"", "\"\"") + "\"" : c; })) + "\r\n")))).ToArray();
        XNamespace m = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"; const string head = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";
        string Col(int i) { var s = ""; for (i++; i > 0; i = (i - 1) / 26) s = (char)('A' + (i - 1) % 26) + s; return s; }
        // Long numbers and those with a zero in front are names, not amounts: Excel would spoil them.
        bool Amount(string c) => Regex.IsMatch(c, @"^-?(?:0|[1-9]\d{0,10})(?:\.\d{1,10})?$");
        var data = new XElement(m + "worksheet", new XElement(m + "sheetViews", new XElement(m + "sheetView", new XAttribute("workbookViewId", 0), new XElement(m + "pane", new XAttribute("ySplit", 1), new XAttribute("topLeftCell", "A2"), new XAttribute("activePane", "bottomLeft"), new XAttribute("state", "frozen")))),
            new XElement(m + "cols", h.Select((_, i) => new XElement(m + "col", new XAttribute("min", i + 1), new XAttribute("max", i + 1), new XAttribute("width", Math.Clamp(all.Max(r => r[i].Length) + 2, 9, 60)), new XAttribute("customWidth", 1)))),
            new XElement(m + "sheetData", all.Select((r, y) => new XElement(m + "row", new XAttribute("r", y + 1), r.Select((c, x) => { var a = new XAttribute("r", Col(x) + (y + 1)); var st = new XAttribute("s", y == 0 ? 1 : 2); c = Regex.Replace(c, "[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", ""); return y > 0 && Amount(c) ? new XElement(m + "c", a, st, new XElement(m + "v", c)) : new XElement(m + "c", a, st, new XAttribute("t", "inlineStr"), new XElement(m + "is", new XElement(m + "t", new XAttribute(XNamespace.Xml + "space", "preserve"), c))); })))),
            all.Count > 1 ? new XElement(m + "autoFilter", new XAttribute("ref", $"A1:{Col(Math.Max(0, h.Count - 1))}{all.Count}")) : null);
        using var o = new MemoryStream(); using (var z = new ZipArchive(o, ZipArchiveMode.Create, true))
            foreach (var (n, x) in new[] { ("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>"),
                ("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"r1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"),
                ("xl/workbook.xml", $"<workbook xmlns=\"{m}\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Halo\" sheetId=\"1\" r:id=\"r1\"/></sheets></workbook>"),
                ("xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"r1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"r2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>"),
                ("xl/styles.xml", $"<styleSheet xmlns=\"{m}\"><fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts><fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE6E8ED\"/></patternFill></fill></fills><borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border><border><left style=\"thin\"><color rgb=\"FFB4BAC8\"/></left><right style=\"thin\"><color rgb=\"FFB4BAC8\"/></right><top style=\"thin\"><color rgb=\"FFB4BAC8\"/></top><bottom style=\"thin\"><color rgb=\"FFB4BAC8\"/></bottom><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"3\"><xf/><xf fontId=\"1\" fillId=\"2\" borderId=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"/><xf borderId=\"1\" applyBorder=\"1\"/></cellXfs></styleSheet>"), ("xl/worksheets/sheet1.xml", data.ToString(SaveOptions.DisableFormatting)) }) { using var t = new StreamWriter(z.CreateEntry(n).Open(), new UTF8Encoding(false)); t.Write(head + x); }
        return o.ToArray();
    }
}
