using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Automation;

namespace HaloPilot;

/// <summary>What is on the screen: the front window as a numbered list, or as a picture.</summary>
public static class Eyes
{
    public sealed class Item
    {
        public string Label = "", Kind = "", Value = ""; public System.Windows.Rect Box; public bool Text, Button, OnOff, On, Secret, Page; public AutomationElement? E;
        public int X => (int)(Box.X + Box.Width / 2); public int Y => (int)(Box.Y + Box.Height / 2);
    }
    public sealed class Screen { public nint Window; public string App = "", Title = "", Words = ""; public List<Item> Items = new(); }

    /// <summary>One line, short, and nothing that could look like the end of a block.</summary>
    public static string Clean(string? t, int most) { t = Regex.Replace(Regex.Replace(t ?? "", @"[\p{Cc}\p{Cf}]+", " "), @"\s+", " ").Trim().Replace("</", "< /"); return t.Length > most ? t[..most] + "…" : t; }

    static readonly Dictionary<ControlType, string> Kinds = new()
    {
        [ControlType.Button] = "button", [ControlType.SplitButton] = "button", [ControlType.Hyperlink] = "link", [ControlType.Edit] = "text box", [ControlType.Document] = "page", [ControlType.CheckBox] = "check box", [ControlType.RadioButton] = "choice", [ControlType.ComboBox] = "drop-down", [ControlType.ListItem] = "list item", [ControlType.MenuItem] = "menu item",
        [ControlType.TabItem] = "tab", [ControlType.TreeItem] = "tree item", [ControlType.DataItem] = "row", [ControlType.Slider] = "slider", [ControlType.Text] = "text", [ControlType.Image] = "picture", [ControlType.HeaderItem] = "column", [ControlType.Spinner] = "number box",
    };

    public static Screen Look() => Look(Win.Front());
    public static Screen Look(nint h)
    {
        var s = new Screen { Window = h, App = Win.App(h), Title = Win.Title(h) };
        if (h == 0 || Rules.Never(s.App, s.Title)) return s;
        // A program that hangs must not hang Halo.
        var t = Task.Run(() => Read(h));
        try { if (t.Wait(6000)) s.Items = t.Result; else Log.Write("eyes: " + s.App + " takes too long"); } catch (AggregateException e) { Log.Write("eyes: " + e.InnerException?.Message); }
        var b = new StringBuilder();
        for (int i = 0; i < s.Items.Count; i++)
        {
            var x = s.Items[i];
            b.Append('[').Append(i + 1).Append("] ").Append(x.Secret ? "password box" : x.Kind);
            if (x.Label.Length > 0) b.Append(" \"").Append(x.Label).Append('"');
            if (x.OnOff) b.Append(x.On ? " (on)" : " (off)");
            if (x.Value.Length > 0 && !x.Secret) b.Append(" contains \"").Append(x.Value).Append('"');
            b.Append('\n');
        }
        s.Words = b.ToString();
        return s;
    }

    static List<Item> Read(nint h)
    {
        var l = new List<Item>();
        var c = new CacheRequest { AutomationElementMode = AutomationElementMode.Full, TreeScope = TreeScope.Element };
        foreach (var p in new[] { AutomationElement.NameProperty, AutomationElement.ControlTypeProperty, AutomationElement.BoundingRectangleProperty, AutomationElement.IsPasswordProperty, AutomationElement.IsEnabledProperty, AutomationElement.IsKeyboardFocusableProperty, AutomationElement.HelpTextProperty, ValuePattern.ValueProperty, TogglePattern.ToggleStateProperty, SelectionItemPattern.IsSelectedProperty, AutomationElement.IsInvokePatternAvailableProperty }) c.Add(p);
        AutomationElementCollection all;
        using (c.Activate())
            all = AutomationElement.FromHandle(h).FindAll(TreeScope.Descendants, new AndCondition(new PropertyCondition(AutomationElement.IsControlElementProperty, true), new PropertyCondition(AutomationElement.IsOffscreenProperty, false)));
        Win.GetWindowRect(h, out var w);
        var seen = new HashSet<string>();
        int texts = 0, papers = 0;
        foreach (AutomationElement e in all)
        {
            if (l.Count >= 320) break;
            var i = e.Cached;
            if (!Kinds.TryGetValue(i.ControlType, out var kind) && !(i.ControlType == ControlType.Custom && (bool)e.GetCachedPropertyValue(AutomationElement.IsInvokePatternAvailableProperty))) continue;
            var r = i.BoundingRectangle;
            if (r.IsEmpty || r.Width < 3 || r.Height < 3 || r.Right < w.L || r.Left > w.R || r.Bottom < w.T || r.Top > w.B) continue;
            var x = new Item { E = e, Box = r, Kind = kind ?? "button", Label = Clean(i.Name.Length > 0 ? i.Name : i.HelpText, 160), Secret = i.IsPassword };
            x.Text = i.ControlType == ControlType.Edit || i.ControlType == ControlType.Document && i.IsKeyboardFocusable && e.TryGetCurrentPattern(ValuePattern.Pattern, out var vp) && !((ValuePattern)vp).Current.IsReadOnly || i.ControlType == ControlType.Document && Win.App(h) is "notepad" or "winword" or "wordpad";
            x.Page = i.ControlType == ControlType.Document;
            if (x.Page && !x.Text) continue;
            if (x.Text && x.Page) x.Kind = "writing area";
            x.Button = i.ControlType == ControlType.Button || i.ControlType == ControlType.SplitButton || i.ControlType == ControlType.MenuItem || i.ControlType == ControlType.Hyperlink || kind == null;
            var o = e.GetCachedPropertyValue(TogglePattern.ToggleStateProperty, true);
            if (o is ToggleState on) { x.OnOff = true; x.On = on == ToggleState.On; }
            else if (e.GetCachedPropertyValue(SelectionItemPattern.IsSelectedProperty, true) is bool sel && i.ControlType == ControlType.RadioButton) { x.OnOff = true; x.On = sel; }
            if ((x.Text || kind == "drop-down") && !x.Secret && e.GetCachedPropertyValue(ValuePattern.ValueProperty, true) is string v) x.Value = Clean(v, 300);
            if (Rules.Secret(x.Label) && x.Text) { x.Secret = true; x.Value = ""; }
            // Notepad and Word do not give their text as a value.
            if (x.Text && !x.Secret && x.Value.Length == 0 && ++papers < 5 && e.TryGetCurrentPattern(TextPattern.Pattern, out var tp)) x.Value = Clean(((TextPattern)tp).DocumentRange.GetText(300), 300);
            if (x.Label.Length == 0 && !x.Text && !x.Button) continue;
            // The words on a button come a second time as text.
            if (x.Kind is "text" or "picture") { if (++texts > 170 || !seen.Add(x.Label) || x.Label.Length < 2) continue; } else seen.Add(x.Label);
            if (!i.IsEnabled) x.Kind += " (greyed out)";
            l.Add(x);
        }
        return l;
    }

    /// <summary>Everything that is written in the front window, further than can be seen.</summary>
    public static string All(nint h)
    {
        var t = Task.Run(() =>
        {
            var root = AutomationElement.FromHandle(h);
            foreach (AutomationElement d in root.FindAll(TreeScope.Descendants, new OrCondition(new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Document), new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Edit))))
                if (!d.Current.IsPassword && d.TryGetCurrentPattern(TextPattern.Pattern, out var p)) { var s = ((TextPattern)p).DocumentRange.GetText(60_000); if (s.Trim().Length > 60) return s; }
            return string.Join("\n", root.FindAll(TreeScope.Descendants, new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Text)).Cast<AutomationElement>().Take(900).Select(e => e.Current.Name).Where(n => n.Length > 1));
        });
        try { return t.Wait(9000) ? Regex.Replace(t.Result, @"(?:\r?\n\s*){2,}", "\n").Replace("</page", "< /page") : ""; } catch (AggregateException) { return ""; }
    }

    /// <summary>Whether a password box, or one for a code or a card, is in the window. When that cannot be found out, it counts as one.</summary>
    public static bool Secrets(nint h)
    {
        var t = Task.Run(() =>
        {
            var c = new CacheRequest { AutomationElementMode = AutomationElementMode.None, TreeScope = TreeScope.Element }; c.Add(AutomationElement.NameProperty); c.Add(AutomationElement.IsPasswordProperty);
            var root = AutomationElement.FromHandle(h);
            using (c.Activate())
                foreach (AutomationElement e in root.FindAll(TreeScope.Descendants, new AndCondition(new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Edit), new PropertyCondition(AutomationElement.IsOffscreenProperty, false))))
                    if (e.Cached.IsPassword || Rules.Secret(Clean(e.Cached.Name, 160))) return true;
            return false;
        });
        try { if (t.Wait(3000)) return t.Result; Log.Write("eyes: could not check for a password box in time"); return true; } catch (AggregateException e) { Log.Write("eyes: could not check for a password box: " + e.InnerException?.Message); return true; }
    }

    public sealed record Shot(string Jpeg, int W, int H, int Left, int Top, double Scale, nint Window);
    /// <summary>One window as it looks, also when another one lies over it. Nothing else that is open gets into the picture. Null when it gives none, such as a protected film.</summary>
    public static Bitmap? Grab(nint h, out Win.Rect r)
    {
        if (!Win.GetWindowRect(h, out r) || r.W < 20 || r.H < 20 || Win.IsIconic(h) || Win.IsHungAppWindow(h)) return null;
        var a = new Bitmap(r.W, r.H, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(a)) { var dc = g.GetHdc(); bool ok; try { ok = Win.PrintWindow(h, dc, 2); } finally { g.ReleaseHdc(dc); } if (ok && !Flat(a)) return a; }
        // Some old programs do not draw themselves on request. Then what is on the screen there, unless something off limits lies over it.
        if (Win.Front() == h && !Covered(h, r))
            try { using var g = Graphics.FromImage(a); g.CopyFromScreen(r.L, r.T, 0, 0, new Size(r.W, r.H)); if (!Flat(a)) return a; } catch (System.ComponentModel.Win32Exception) { }
        a.Dispose(); return null;
    }
    static bool Flat(Bitmap a) { var c = a.GetPixel(a.Width / 2, a.Height / 2); for (int y = 1; y < 24; y++) for (int x = 1; x < 24; x++) if (a.GetPixel(a.Width * x / 24, a.Height * y / 24) != c) return false; return true; }
    static bool Covered(nint h, Win.Rect r) { for (var w = Win.GetWindow(h, 3); w != 0; w = Win.GetWindow(w, 3)) if (Win.IsWindowVisible(w) && Win.GetWindowRect(w, out var o) && o.L < r.R && o.R > r.L && o.T < r.B && o.B > r.T && Rules.Never(Win.App(w), Win.Title(w))) return true; return false; }
    public static Bitmap Smaller(Bitmap a, double k) { var b = new Bitmap(Math.Max(1, (int)(a.Width * k)), Math.Max(1, (int)(a.Height * k)), PixelFormat.Format24bppRgb); using var g = Graphics.FromImage(b); g.InterpolationMode = InterpolationMode.HighQualityBicubic; g.DrawImage(a, 0, 0, b.Width, b.Height); return b; }
    public static string Jpeg(Bitmap b) { using var m = new MemoryStream(); using var q = new EncoderParameters(1); q.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, 78L); b.Save(m, ImageCodecInfo.GetImageEncoders().First(e => e.MimeType == "image/jpeg"), q); return Convert.ToBase64String(m.ToArray()); }
    public static System.Text.Json.Nodes.JsonObject Image(string jpeg) => new() { ["type"] = "image", ["source"] = new System.Text.Json.Nodes.JsonObject { ["type"] = "base64", ["media_type"] = "image/jpeg", ["data"] = jpeg } };
    public static Shot? Picture(nint h)
    {
        using var a = Grab(h, out var r); if (a == null) return null;
        double k = Math.Min(1, 1400.0 / Math.Max(a.Width, a.Height)); using var b = Smaller(a, k);
        return new Shot(Jpeg(b), b.Width, b.Height, r.L, r.T, k, h);
    }

    static string Low(string s) => Regex.Replace(s.ToLowerInvariant(), @"[\s’'‘]+", " ").Trim();
    /// <summary>The one item with these words, or null when there is none or more than one.</summary>
    public static Item? Find(Screen s, string words, bool text)
    {
        var want = Low(words);
        if (want.Length == 0) return null;
        var l = s.Items.Where(i => i.Text == text && i.Label.Length > 0).ToList();
        foreach (var f in new Func<string, bool>[] { x => x == want, x => Regex.Replace(x, @" ?\([^)]*\)$", "") == want, x => x.Split(" · ")[0].Split(", ")[0] == want, x => x.StartsWith(want + " ") && x.Length < want.Length + 40 })
        {
            var m = l.Where(i => f(Low(i.Label))).ToList();
            // A button and the words on it are one thing.
            if (m.Count > 1) { var a = m.Where(i => i.Kind is not ("text" or "picture")).ToList(); if (a.Count > 0) m = a; }
            if (m.Count > 1) { var a = m.Where(i => i.Button).ToList(); if (a.Count == 1) m = a; }
            if (m.Count == 1) return m[0];
            if (m.Count > 1) return null;
        }
        if (text) { var one = s.Items.Where(i => i.Text && !i.Secret).ToList(); if (one.Count == 1) return one[0]; }
        return null;
    }

    static bool Quick(Action a) { try { return Task.Run(a).Wait(1500) || true; } catch (AggregateException e) { Log.Write("press: " + e.InnerException?.GetType().Name); return false; } }
    /// <summary>Presses an item as a person would.</summary>
    public static bool Press(Item i, string how = "left")
    {
        var e = i.E!;
        if (how == "left")
        {
            if (e.TryGetCurrentPattern(InvokePattern.Pattern, out var p)) { if (Quick(() => ((InvokePattern)p).Invoke())) return true; }
            else if (e.TryGetCurrentPattern(TogglePattern.Pattern, out p)) { if (Quick(() => ((TogglePattern)p).Toggle())) return true; }
            else if (i.Kind.StartsWith("tab") || i.Kind == "choice") { if (e.TryGetCurrentPattern(SelectionItemPattern.Pattern, out p) && Quick(() => ((SelectionItemPattern)p).Select())) return true; }
            else if (i.Kind.StartsWith("menu") && e.TryGetCurrentPattern(ExpandCollapsePattern.Pattern, out p)) { if (Quick(() => ((ExpandCollapsePattern)p).Expand())) return true; }
        }
        Win.GetCursorPos(out var was);
        var ok = Win.Click(i.X, i.Y, how);
        if (how == "left") { Thread.Sleep(40); Win.SetCursorPos(was.X, was.Y); }
        return ok;
    }
    /// <summary>Writes into a text box. `add`: behind what is there.</summary>
    public static bool Write(Item i, string text, bool add)
    {
        try { i.E!.SetFocus(); } catch (Exception e) when (e is InvalidOperationException or ElementNotAvailableException) { Win.Click(i.X, i.Y); }
        Thread.Sleep(80);
        try { if (!AutomationElement.FocusedElement.Current.HasKeyboardFocus || AutomationElement.FocusedElement.Current.IsPassword) { if (AutomationElement.FocusedElement.Current.IsPassword) return false; Win.Click(i.X, i.Y); Thread.Sleep(80); } } catch (ElementNotAvailableException) { }
        if (!Win.Press(add ? "ctrl+end" : "ctrl+a")) return false;
        if (text.Length == 0) return Win.Press("delete");
        return Win.Type(text);
    }
    /// <summary>Whether the cursor stands in a password box.</summary>
    public static bool SecretFocus() { try { var t = Task.Run(() => { var c = AutomationElement.FocusedElement?.Current; return c is { } f && (f.IsPassword || Rules.Secret(f.Name)); }); return t.Wait(1200) && t.Result; } catch (AggregateException) { return false; } }
    /// <summary>The name of the text box in which the cursor stands.</summary>
    public static string Focus() { try { var t = Task.Run(() => AutomationElement.FocusedElement?.Current.Name ?? ""); return t.Wait(1200) ? Clean(t.Result, 120) : ""; } catch (AggregateException) { return ""; } }
}
