using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace HaloPilot;

/// <summary>The rule lists: what Halo ships, holds, leaves or asks about. Everything can be read and changed here, and tried out at once.</summary>
public sealed class LogicPanel
{
    readonly Hub hub; readonly StackPanel at; Logic? open; Tables? table; Dictionary<string, string> test = new(StringComparer.OrdinalIgnoreCase); bool changed; Action? show;
    public LogicPanel(Hub hub, StackPanel at) { this.hub = hub; this.at = at; }
    public void Open(string name) { open = Logic.Named(name)?.Copy(); changed = false; if (open != null) First(); }
    public bool Editing => open != null || table != null;

    static TextBlock T(string s, double size = 13.5, Brush? c = null, bool bold = false, double top = 0) { var t = Look.Text(s, size, c ?? Look.Soft, bold); t.Margin = new Thickness(0, top, 0, 0); return t; }
    static Button B(string s, Action a, bool main = false, Brush? ink = null) { var b = Look.Button(s, main ? Look.Ink : Look.White, main ? Look.White : ink ?? Look.Ink, 16, a, s); b.Margin = new Thickness(0, 0, 8, 6); b.Padding = new Thickness(14, 6, 14, 6); return b; }
    static WrapPanel Row(double top, params UIElement[] x) { var w = new WrapPanel { Margin = new Thickness(0, top, 0, 2) }; foreach (var e in x) w.Children.Add(e); return w; }
    static Border Card(UIElement x) => new() { Background = Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 14, 18, 14), Margin = new Thickness(0, 8, 0, 4), Child = x };
    /// <summary>A table with lines between all cells.</summary>
    static Grid Table(params double[] w) { var g = new Grid { Background = Look.White, Margin = new Thickness(0, 6, 0, 0), SnapsToDevicePixels = true }; foreach (var x in w) g.ColumnDefinitions.Add(new ColumnDefinition { Width = x < 0 ? new GridLength(-x, GridUnitType.Star) : new GridLength(x) }); return g; }
    static void Cells(Grid g, Brush? back, params UIElement[] x) { int r = g.RowDefinitions.Count; g.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); for (int i = 0; i < x.Length; i++) { var b = new Border { BorderBrush = Look.Mist, BorderThickness = new Thickness(i == 0 ? 1 : 0, r == 0 ? 1 : 0, 1, 1), Background = back ?? Look.White, Padding = new Thickness(7, 5, 7, 5), Child = x[i] }; Grid.SetRow(b, r); Grid.SetColumn(b, i); g.Children.Add(b); } }
    static UIElement[] Heads(params string[] h) => h.Select(x => (UIElement)Look.Text(x, 12.5, Look.Ink, true)).ToArray();
    static TextBox Cell(string text, string name, Action<string> set) { var t = Look.Box(Look.Ink, Look.Ink, name); t.Text = text; t.FontSize = 13; t.TextWrapping = TextWrapping.Wrap; t.VerticalContentAlignment = VerticalAlignment.Top; t.TextChanged += (_, _) => set(t.Text.Trim()); return t; }

    public void Fill()
    {
        at.Children.Clear(); show = null; if (table != null) { One(table); return; } if (open != null) { One(open); return; }
        at.Children.Add(T("Rules decide what Halo does with each order, PO, parcel or invoice. The first rule that fits counts. What no rule covers is always left for you.", 14, null, false, 12)); var own = Logic.All.OrderBy(l => l.Name).ToList(); var ready = Logic.Ready(Logic.Source!);
        at.Children.Add(Row(14, B("New rules in your own words", () => { open = new Logic { Name = "New rules", Rules = { new Logic.Rule { When = "always", Then = new(StringComparer.OrdinalIgnoreCase) { ["action"] = Logic.Doubt }, Why = "No rule for this yet" } } }; First(); changed = true; Fill(); }, true)));
        foreach (var (l, mine) in own.Select(l => (l, true)).Concat(ready.Where(r => !own.Any(o => o.Name.Equals(r.Name, StringComparison.OrdinalIgnoreCase))).Select(l => (l, false))))
        {
            var s = new StackPanel(); s.Children.Add(T(l.Name, 16, Look.Ink, true)); s.Children.Add(T(l.About)); var acts = l.Rules.Select(r => r.Then.GetValueOrDefault("action", "")).Where(a => a.Length > 0).Distinct(); s.Children.Add(T($"{l.Rules.Count} rules: {string.Join(", ", acts)}{(mine ? "" : "  ·  ready-made")}", 13, Look.Blue, false, 4));
            var used = Routine.All.Where(r => Uses(r.Steps, l.Name)).Select(r => r.Name).ToList(); if (used.Count > 0) s.Children.Add(T("Used by " + string.Join(", ", used), 13)); s.Children.Add(Row(10, Tint(B("Open", () => { open = l.Copy(); changed = false; First(); Fill(); })))); at.Children.Add(Card(s));
        }
        at.Children.Add(T("Tables", 14, Look.Soft, true, 18)); at.Children.Add(T("A table turns one name into another, such as your carrier names into the codes of a portal. When something is missing, Halo asks you once and keeps the answer.", 13.5, null, false, 2));
        foreach (var t in Tables.All.OrderBy(t => t.Name)) { var s = new StackPanel(); s.Children.Add(T(t.Name, 15.5, Look.Ink, true)); s.Children.Add(T($"{t.Rows.Count} entries")); s.Children.Add(Row(8, Tint(B("Open", () => { table = t; Fill(); })))); at.Children.Add(Card(s)); }
        at.Children.Add(Row(8, B("New table", () => { table = new Tables { Name = "Carrier codes" }; Fill(); })));
    }
    static bool Uses(System.Text.Json.Nodes.JsonNode? n, string name) => n switch { System.Text.Json.Nodes.JsonArray a => a.Any(x => Uses(x, name)), System.Text.Json.Nodes.JsonObject o => Routine.S(o, "logic").Equals(name, StringComparison.OrdinalIgnoreCase) || o.Any(x => Uses(x.Value, name)), _ => false };
    static Button Tint(Button b) { b.Background = Look.Field; return b; }
    void First() => test = open?.Samples.Count > 0 ? new(Logic.Case(open.Samples[0], DateTime.Now), StringComparer.OrdinalIgnoreCase) : new(StringComparer.OrdinalIgnoreCase);

    /// <summary>"Ship; priority = 1 Late": what a rule does, in one cell. Without an action it only adds something.</summary>
    public static string Then(Logic.Rule r) => string.Join("; ", (r.Then.TryGetValue("action", out var a) ? new[] { a } : Array.Empty<string>()).Concat(r.Then.Where(x => !x.Key.Equals("action", StringComparison.OrdinalIgnoreCase)).Select(x => $"{x.Key} = {x.Value}")));
    public static void Then(Logic.Rule r, string t) { r.Then = new(StringComparer.OrdinalIgnoreCase); foreach (var p in t.Split(';').Select(p => p.Trim()).Where(p => p.Length > 0)) { int i = p.IndexOf('='); if (i > 0) r.Then[p[..i].Trim()] = p[(i + 1)..].Trim(); else r.Then["action"] = p; } r.More = !r.Then.ContainsKey("action"); }

    void One(Logic l)
    {
        void Edit() { changed = true; show?.Invoke(); } void Again() { changed = true; Fill(); }
        at.Children.Add(Row(14, B("Back", () => { open = null; Fill(); }), B("Save", () => { var bad = l.Check(); if (bad.Count > 0) { hub.Finish(null, bad[0], true, false); return; } l.Save(); changed = false; hub.Finish(null, "Saved. Routines use it from now on.", false, false); Fill(); }, true), B("Copy as text", () => { try { Clipboard.SetText(System.Text.Json.JsonSerializer.Serialize(l, Shelf.O)); } catch (System.Runtime.InteropServices.COMException) { } })));
        if (Logic.Find(l.Name) != null) ((WrapPanel)at.Children[^1]).Children.Add(B(Logic.Ready(Logic.Source!).Any(r => r.Name == l.Name) ? "Back to ready-made" : "Delete", () => { Logic.Find(l.Name)?.Delete(); open = null; Fill(); }, false, Look.Red));
        var name = Look.Box(Look.Ink, Look.Ink, "Name of the rules"); name.Text = l.Name; name.FontSize = 20; name.FontWeight = FontWeights.SemiBold; name.TextChanged += (_, _) => { l.Name = name.Text.Trim(); changed = true; }; at.Children.Add(name); at.Children.Add(T(l.About));
        // In the user's own words.
        var wish = Look.Box(Look.Ink, Look.Ink, "Say a rule in your own words"); wish.TextWrapping = TextWrapping.Wrap; void Go() { var w = wish.Text.Trim(); if (w.Length < 4) return; if (Claude.Where() == null) { hub.Finish(null, "For that I need Claude Code. You can still write the rule into the table yourself.", true, false); return; } hub.Work("Writing the rules", stop => { var n = Lesson.Written(l.Rules.Count > 1 || l.Fields.Count > 0 ? l : null, w, hub, stop); at.Dispatcher.Invoke(() => { open = n; changed = true; First(); Fill(); }); return $"Done: {n.Rules.Count} rules. Look at them, try a case, then press Save."; }); }
        wish.KeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Enter) { e.Handled = true; Go(); } }; var d = new DockPanel { Margin = new Thickness(0, 12, 0, 0) }; var go = Look.Button("Write it", Look.Ink, Look.White, 16, Go); DockPanel.SetDock(go, Dock.Right); d.Children.Add(go); d.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(18), Padding = new Thickness(14, 8, 14, 8), Margin = new Thickness(0, 0, 8, 0), Child = Look.Hint(wish, "Say it in your own words: hold orders over $500 until I look", Look.Soft) }); at.Children.Add(d);

        at.Children.Add(T("Rules, from the top: the first that fits counts", 14, Look.Ink, true, 16)); var g = Table(30, -1.5, -.8, -1, 78); Cells(g, Look.Field, Heads("", "When", "Then", "Why", "")); var marks = new List<Border>(); var errors = new TextBlock[l.Rules.Count];
        for (int i = 0; i < l.Rules.Count; i++)
        {
            int k = i; var r = l.Rules[i]; var when = new StackPanel(); when.Children.Add(Cell(r.When, $"Rule {i + 1}: when", x => { r.When = x; Edit(); })); errors[i] = Look.Text("", 12, Look.Red); errors[i].Visibility = Visibility.Collapsed; when.Children.Add(errors[i]);
            Button S(string s, string n, Action a, Brush? c = null) { var b = Look.Button(Look.Text(s, 13, c ?? Look.Soft, true, false), Brushes.Transparent, Look.Soft, 8, a, $"{n} rule {k + 1}"); b.Padding = new Thickness(4, 0, 4, 0); return b; }
            var b = new StackPanel { Orientation = Orientation.Horizontal }; b.Children.Add(S("↑", "Move up", () => { if (k > 0) { (l.Rules[k - 1], l.Rules[k]) = (l.Rules[k], l.Rules[k - 1]); Again(); } })); b.Children.Add(S("↓", "Move down", () => { if (k + 1 < l.Rules.Count) { (l.Rules[k + 1], l.Rules[k]) = (l.Rules[k], l.Rules[k + 1]); Again(); } })); b.Children.Add(S("✕", "Delete", () => { l.Rules.RemoveAt(k); Again(); }, Look.Red));
            Cells(g, null, Look.Text(i + 1 + "", 12.5, Look.Soft), when, Cell(Then(r), $"Rule {i + 1}: then", x => { Then(r, x); Edit(); }), Cell(r.Why, $"Rule {i + 1}: why", x => { r.Why = x; Edit(); }), b); marks.Add((Border)g.Children[^5]);
        }
        at.Children.Add(g); at.Children.Add(Row(8, B("Add a rule", () => { l.Rules.Insert(Math.Max(0, l.Rules.Count - 1), new Logic.Rule { When = l.Fields.Count > 0 ? $"{{{l.Fields[0].Name}}} is \"\"" : "always", Then = new(StringComparer.OrdinalIgnoreCase) { ["action"] = Logic.Doubt } }); Again(); }))); at.Children.Add(T("In “Then” stands what to do, and after a semicolon what else counts: Ship; priority = 1. Only “signature = yes” adds that, and the rules below still count.", 12.5));

        if (l.Settings.Count > 0) { at.Children.Add(T("Limits", 14, Look.Ink, true, 16)); var sg = Table(-1, -1); foreach (var k in l.Settings.Keys.ToList()) Cells(sg, null, Look.Text(k, 13, Look.Ink), Cell(l.Settings[k], k, x => { l.Settings[k] = x; Edit(); })); at.Children.Add(sg); }

        // Try it: any value can be changed, and the answer comes at once.
        at.Children.Add(T("Try a case", 14, Look.Ink, true, 16)); var got = Look.Text("", 14.5, Look.Ink, true); var why = Look.Text("", 13, Look.Soft); var res = new StackPanel(); res.Children.Add(got); res.Children.Add(why); at.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 10, 14, 10), Margin = new Thickness(0, 6, 0, 0), Child = res });
        var tg = Table(-1, -1.2, -1.4); Cells(tg, Look.Field, Heads("Field", "Value", "What it is")); foreach (var f in l.Fields) Cells(tg, null, Look.Text(f.Name, 13, Look.Ink), Cell(test.GetValueOrDefault(f.Name, ""), f.Name, x => { if (x.Length == 0) test.Remove(f.Name); else test[f.Name] = x; show?.Invoke(); }), Look.Text(f.About, 12.5, Look.Soft)); at.Children.Add(tg); at.Children.Add(T("An empty value here means that it is not known in this work.", 12.5));
        var cases = new StackPanel(); at.Children.Add(cases);
        show = () =>
        {
            for (int i = 0; i < l.Rules.Count && i < errors.Length; i++) { var w = Expr.Wrong(l.Rules[i].When); errors[i].Text = w; errors[i].Visibility = w.Length > 0 ? Visibility.Visible : Visibility.Collapsed; marks[i].Background = Look.White; } cases.Children.Clear();
            try
            {
                var r = l.Decide(test.ToDictionary(x => x.Key, x => Logic.Case(new() { [x.Key] = x.Value }, DateTime.Now)[x.Key]), DateTime.Now); got.Text = r.Action + string.Concat(r.Then.Where(x => !x.Key.Equals("action", StringComparison.OrdinalIgnoreCase)).Select(x => $"  ·  {x.Key}: {x.Value}")); why.Text = (r.Rule >= 0 ? $"Rule {r.Rule + 1}. " : "") + r.Why; foreach (var u in r.Used.Append(r.Rule).Where(u => u >= 0 && u < marks.Count)) marks[u].Background = Hit;
                var bad = l.Wrong(DateTime.Now); int n = l.Samples.Count(s => s.ContainsKey("want")); if (n > 0) { cases.Children.Add(T(bad.Count == 0 ? $"All {n} test cases come out right" : $"{bad.Count} of {n} test cases come out differently now", 13.5, bad.Count == 0 ? Look.Green : Look.Red, true, 10)); foreach (var x in bad.Take(6)) cases.Children.Add(T(x, 12.5)); }
            }
            catch (FormatException e) { got.Text = "A rule has a mistake"; why.Text = e.Message; }
        };
        show();
    }
    static readonly Brush Hit = Fresh(0xFFE3EAFF); static Brush Fresh(uint c) { var b = new SolidColorBrush(Color.FromArgb((byte)(c >> 24), (byte)(c >> 16), (byte)(c >> 8), (byte)c)); b.Freeze(); return b; }

    void One(Tables t)
    {
        var name = Look.Box(Look.Ink, Look.Ink, "Name of the table"); name.Text = t.Name; name.FontSize = 20; name.FontWeight = FontWeights.SemiBold; var rows = t.Rows.Select(x => (A: x.Key, B: x.Value)).Append((A: "", B: "")).ToList(); var g = Table(-1, -1);
        void Draw() { g.Children.Clear(); g.RowDefinitions.Clear(); Cells(g, Look.Field, Heads("This name", "becomes")); for (int i = 0; i < rows.Count; i++) { int k = i; Cells(g, null, Cell(rows[i].A, $"Name {i + 1}", x => { rows[k] = (x, rows[k].B); if (k == rows.Count - 1 && x.Length > 0) { rows.Add(("", "")); at.Dispatcher.BeginInvoke(() => { Draw(); (((Border)g.Children[(k + 1) * 2 + 1]).Child as TextBox)?.Focus(); }); } }), Cell(rows[i].B, $"Becomes {i + 1}", x => rows[k] = (rows[k].A, x))); } }
        at.Children.Add(Row(14, B("Back", () => { table = null; Fill(); }), B("Save", () => { var n = name.Text.Trim(); if (n.Length == 0) return; if (n != t.Name || Tables.Find(n) != t) { if (Tables.Find(t.Name) == t) t.Delete(); t = Tables.Get(n); } t.Rows = new(StringComparer.OrdinalIgnoreCase); foreach (var (a, b) in rows.Where(x => x.A.Length > 0)) t.Rows[a] = b; t.Save(); table = null; Fill(); }, true), B("Paste from Excel", () => { try { foreach (var l in Clipboard.GetText().Split('\n').Select(l => l.TrimEnd('\r').Split('\t')).Where(l => l.Length > 1 && l[0].Trim().Length > 0)) { rows.RemoveAll(r => r.A.Equals(l[0].Trim(), StringComparison.OrdinalIgnoreCase)); rows.Insert(rows.Count - 1, (l[0].Trim(), l[1].Trim())); } } catch (System.Runtime.InteropServices.COMException) { } Draw(); })));
        if (Tables.Find(t.Name) == t) ((WrapPanel)at.Children[^1]).Children.Add(B("Delete", () => { t.Delete(); table = null; Fill(); }, false, Look.Red)); at.Children.Add(name); at.Children.Add(T("For “Paste from Excel”, copy two columns there first.", 13)); Draw(); at.Children.Add(g);
    }
}

/// <summary>The shops that are connected. Their keys are typed in here and stay on this computer.</summary>
public sealed class ShopPanel
{
    readonly Hub hub; readonly StackPanel at; string adding = ""; Shop? sure; string said = "";
    public ShopPanel(Hub hub, StackPanel at) { this.hub = hub; this.at = at; }
    static TextBlock T(string s, double size = 13.5, Brush? c = null, bool bold = false, double top = 0) { var t = Look.Text(s, size, c ?? Look.Soft, bold); t.Margin = new Thickness(0, top, 0, 0); return t; }
    static Button B(string s, Action a, Brush? back = null, Brush? ink = null, string? name = null) { var b = Look.Button(s, back ?? Look.Field, ink ?? Look.Ink, 16, a, name ?? s); b.Margin = new Thickness(0, 0, 8, 6); b.Padding = new Thickness(14, 6, 14, 6); return b; }
    static Border Card(UIElement x) => new() { Background = Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 14, 18, 12), Margin = new Thickness(0, 8, 0, 4), Child = x };
    static Border Field(Control c) { c.Background = Brushes.Transparent; c.BorderThickness = new Thickness(0); c.FontSize = 14; return new Border { Background = Look.Field, CornerRadius = new CornerRadius(12), Padding = new Thickness(10, 7, 10, 7), Margin = new Thickness(0, 3, 0, 0), Child = c }; }

    public void Fill()
    {
        at.Children.Clear(); at.Children.Add(T("Connected shops give Halo their orders, stock and reports directly, without opening a page. Halo only reads; it changes nothing there.", 14, null, false, 12)); var all = Shop.All; if (said.Length > 0) at.Children.Add(T(said, 13.5, Look.Green, true, 8));
        foreach (var x in all)
        {
            var s = new StackPanel(); var kind = Shop.Kinds.First(k => k.Kind == x.Kind); s.Children.Add(T(x.Name, 16, Look.Ink, true)); s.Children.Add(T(kind.Title + (x.Kind == "amazon" ? " " + x.Where : ""))); var row = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) };
            void Table(string title, string get, Dictionary<string, string> with) => row.Children.Add(B(title, () => hub.Work($"Asking {x.Name}", stop => { var l = x.Ask(get, with, stop); if (l.Count == 0) return $"{x.Name}: nothing there."; var f = new RealWorld(hub, new Routine { Name = "table" }, stop).Save($"{x.Name} {get} {DateTime.Now:yyyy-MM-dd HHmm}.xlsx", l, false); if (!Program.Testing) Hub.Shell(f); return $"{l.Count} rows of {get}, saved in Documents, Halo."; }), Look.Blue, Look.White, $"{title} {x.Name}"));
            Table("Orders of 7 days", "orders", new() { ["days"] = "7" }); Table("Stock", "inventory", new()); if (x.Kind == "amazon") Table("Restock report", "report", new() { ["report"] = "restock" });
            row.Children.Add(B(sure?.Name == x.Name ? "Really remove it" : "Remove", () => { if (sure?.Name == x.Name) { x.Delete(); sure = null; said = ""; } else sure = x; Fill(); }, sure?.Name == x.Name ? Look.Red : null, sure?.Name == x.Name ? Look.White : Look.Red, "Remove " + x.Name)); s.Children.Add(row); at.Children.Add(Card(s));
        }
        at.Children.Add(T("Connect", 14, Look.Soft, true, 18)); var add = new WrapPanel { Margin = new Thickness(0, 6, 0, 0) }; foreach (var k in Shop.Kinds) add.Children.Add(B(k.Title, () => { adding = adding == k.Kind ? "" : k.Kind; said = ""; Fill(); }, adding == k.Kind ? Look.Ink : Look.White, adding == k.Kind ? Look.White : Look.Ink)); at.Children.Add(add);
        if (adding.Length > 0) Form(Shop.Kinds.First(k => k.Kind == adding)); at.Children.Add(T("In routines, a step such as “Get orders from Eat Intact” uses this. Ask for it in your own words with Change, or while you teach.", 13, null, false, 14));
    }
    void Form((string Kind, string Title, (string Key, string Label, bool Secret)[] Asks, string How) k)
    {
        var s = new StackPanel(); s.Children.Add(T(k.How, 13)); var name = new TextBox(); System.Windows.Automation.AutomationProperties.SetName(name, "Name for this shop"); s.Children.Add(T("Name for this shop, such as Eat Intact", 13, Look.Ink, true, 10)); s.Children.Add(Field(name));
        ComboBox? where = null; if (k.Kind == "amazon") { where = new ComboBox { ItemsSource = Shop.Markets.Keys.ToList(), SelectedItem = "US" }; System.Windows.Automation.AutomationProperties.SetName(where, "Marketplace"); s.Children.Add(T("Marketplace", 13, Look.Ink, true, 8)); s.Children.Add(Field(where)); }
        var got = new Dictionary<string, Func<string>>(); foreach (var (key, label, secret) in k.Asks) { s.Children.Add(T(label, 13, Look.Ink, true, 8)); if (secret) { var p = new PasswordBox(); System.Windows.Automation.AutomationProperties.SetName(p, label); s.Children.Add(Field(p)); got[key] = () => p.Password.Trim(); } else { var t = new TextBox(); System.Windows.Automation.AutomationProperties.SetName(t, label); s.Children.Add(Field(t)); got[key] = () => t.Text.Trim(); } }
        var no = T("", 13, Look.Red, true, 6); var go = B("Connect", () =>
        {
            var n = name.Text.Trim(); if (n.Length == 0 || got.Any(g => g.Value().Length == 0)) { no.Text = "Please fill in everything."; return; } if (Shop.All.Any(x => x.Name.Equals(n, StringComparison.OrdinalIgnoreCase))) { no.Text = "There is a shop with this name already."; return; }
            var x = new Shop { Name = n, Kind = k.Kind, Where = where?.SelectedItem as string ?? "US" }; x.Lock(got.ToDictionary(g => g.Key, g => g.Value())); no.Text = "";
            // Kept only when it works.
            hub.Work($"Connecting {n}", stop => { try { var l = x.Ask("orders", new() { ["days"] = "2" }, stop); x.Save(); at.Dispatcher.BeginInvoke(() => { adding = ""; said = $"{n} is connected."; Fill(); }); return $"{n} is connected. {l.Count} orders in the last 2 days."; } catch (Player.Stuck e) { at.Dispatcher.BeginInvoke(() => no.Text = e.Message); throw new Claude.Problem(e.Message); } });
        }, Look.Ink, Look.White, "Connect " + k.Title); go.HorizontalAlignment = HorizontalAlignment.Left; go.Margin = new Thickness(0, 12, 0, 0); s.Children.Add(go); s.Children.Add(no); s.Children.Add(T("The keys are locked with your Windows account and stay on this computer. They never go to Claude.", 12.5, null, false, 6)); at.Children.Add(Card(s));
    }
}
