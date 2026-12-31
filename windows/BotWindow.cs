using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace HaloPilot;

/// <summary>The bots in a window of their own: all of them on the left, the conversation in the middle, and what belongs to the bot on the right.</summary>
public sealed class BotWindow : Window
{
    // Night colours of Halo's ring.
    static Color C(uint c) => Color.FromRgb((byte)(c >> 16), (byte)(c >> 8), (byte)c); static Brush B(Color c) { var b = new SolidColorBrush(c); b.Freeze(); return b; } static Brush B(uint c) => B(C(c));
    static readonly Brush Side = B(0x0E1118), Back = B(0x0B0D13), Face = B(0x181C26), High = B(0x242A38), Line = B(0x262C3A), Text = B(0xF1F3F8), Soft = B(0xA3ABBC), Red = B(0xFF8A80), Clear = Brushes.Transparent, Go_ = B(0x2E5BFF);
    static Color A(Bot b) => HaloFace.Tints[((b.Tint % 8) + 8) % 8].A; static Brush Ink(Bot b) => B(HaloFace.Mix(A(b), Colors.White, .25));
    /// <summary>The bot's colour, dark enough for white words on it.</summary>
    static Brush Deep(Bot b) => B(HaloFace.Mix(A(b), C(0x0B0D13), .56));

    enum View { Empty, New, Talk, Part }
    readonly Hub hub; readonly StackPanel list = new(), talk = new() { Margin = new Thickness(26, 74, 26, 20) }, about = new() { Margin = new Thickness(16, 18, 16, 110) }; readonly ScrollViewer scroll, side; readonly Grid middle = new(); readonly TextBox write, find; readonly Border foot, searchBox; readonly ColumnDefinition right; readonly Button pill, down, mic; readonly System.Windows.Shapes.Rectangle veil;
    View view = View.Empty; Bot? open; bool files, sure, all, wants = true; string name = "", job = ""; int shape, tint; string drawn = "", listed = "", told = ""; readonly Dictionary<string, HaloFace> faces = new(); HaloFace? big; Image? screen; readonly System.Windows.Threading.DispatcherTimer beat; readonly TextBlock hears; readonly Dictionary<string, Button> nav = new(); readonly Border stage; string part = "";

    public BotWindow(Hub hub)
    {
        this.hub = hub; Title = App.Name; var w = SystemParameters.WorkArea; Width = Math.Min(1380, w.Width - 40); Height = Math.Min(860, w.Height - 30); MinWidth = 760; MinHeight = 520; Background = Back; FontFamily = Look.Font; Icon = Look.Image(App.Icon); WindowStartupLocation = WindowStartupLocation.CenterScreen; UseLayoutRounding = true; Resources.MergedDictionaries.Add(Thin);
        SourceInitialized += (_, _) => { int one = 1; _ = DwmSetWindowAttribute(new System.Windows.Interop.WindowInteropHelper(this).Handle, 20, ref one, 4); int c = 0x18110E; _ = DwmSetWindowAttribute(new System.Windows.Interop.WindowInteropHelper(this).Handle, 35, ref c, 4); };
        var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(280) }); g.ColumnDefinitions.Add(new ColumnDefinition { MinWidth = 340 }); g.ColumnDefinitions.Add(right = new ColumnDefinition { Width = new GridLength(300) }); Content = g;

        // Left: search, a new one, all bots, and the way to the rest of Halo.
        var l = new DockPanel { Background = Side }; g.Children.Add(l); var top = new DockPanel { Margin = new Thickness(14, 14, 14, 8), LastChildFill = true }; DockPanel.SetDock(top, Dock.Top); l.Children.Add(top);
        var plus = Round("M7,1 V13 M1,7 H13", "New bot", () => Open(null, true)); DockPanel.SetDock(plus, Dock.Right); top.Children.Add(plus); find = Box("Search bots", 14); searchBox = new Border { Background = Face, CornerRadius = new CornerRadius(19), Padding = new Thickness(14, 0, 12, 0), Height = 38, Margin = new Thickness(0, 0, 8, 0), Child = Look.Hint(find, "Search", Soft) }; top.Children.Add(searchBox); find.TextChanged += (_, _) => { listed = ""; List(); };
        var bottom = new StackPanel { Margin = new Thickness(8, 6, 8, 10) }; DockPanel.SetDock(bottom, Dock.Bottom); l.Children.Add(new Border { Height = 1, Background = Line, Margin = new Thickness(16, 4, 16, 0) }); DockPanel.SetDock(l.Children[^1], Dock.Bottom); l.Children.Remove(bottom); l.Children.Insert(l.Children.Count - 1, bottom);
        foreach (var (part, text, path) in new[] { ("routines", "Automations", "M2,4 A6,6 0 1 1 1.5,8 M2,1 V4.5 H5.5 M7,4.5 V7.5 L9.5,9"), ("rules", "Rules", "M1,3 H13 M1,7 H9 M1,11 H11"), ("shops", "Shops", "M1.5,5 L2.5,1.5 H11.5 L12.5,5 M2,5 V12.5 H12 V5 M1,5 H13 M5.5,12.5 V8.5 H8.5 V12.5"), ("pilot", "This computer", "M1,2 H13 V10 H1 Z M5,13 H9 M7,10 V13"), ("usage", "Claude usage", "M2,13 V8 M7,13 V2 M12,13 V5") })
        {
            var d = new DockPanel { Width = 242 }; var i = new System.Windows.Shapes.Path { Data = Geometry.Parse(path), Stroke = Soft, StrokeThickness = 1.5, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round, Width = 16, Height = 16, Margin = new Thickness(2, 0, 12, 0), VerticalAlignment = VerticalAlignment.Center, Stretch = Stretch.Uniform }; DockPanel.SetDock(i, Dock.Left); d.Children.Add(i); d.Children.Add(Look.Text(text, 14, Text, false, false)); var b = Look.Button(d, Clear, Text, 10, () => Section(part), text); b.Padding = new Thickness(9, 5, 5, 5); nav[part] = b; bottom.Children.Add(b);
        }
        l.Children.Add(new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false, Padding = new Thickness(8, 0, 8, 0) });

        // The middle: who it is, the conversation, and the line to write in.
        Grid.SetColumn(middle, 1); g.Children.Add(middle); var mid = new DockPanel(); middle.Children.Add(mid);
        write = Box("Message to the bot", 15); write.TextWrapping = TextWrapping.Wrap; write.AcceptsReturn = true; write.MaxHeight = 130; write.PreviewKeyDown += (_, e) => { if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Shift) == 0) { e.Handled = true; Send(); } };
        var clip = Round("M7,1 V13 M1,7 H13", "Give it a file", Attach, High); mic = Round("M7,1 A2.4,2.4 0 0 1 9.4,3.4 V7 A2.4,2.4 0 0 1 4.6,7 V3.4 A2.4,2.4 0 0 1 7,1 M2,6.5 V7 A5,5 0 0 0 12,7 V6.5 M7,12 V14", "Talk to the bot", () => hub.TalkTo(hub.TalksTo == open ? null : open), High); var go = Round("M7,14 V1 M1.5,6.5 L7,1 L12.5,6.5", "Send to the bot", Send, Go_); mic.Margin = new Thickness(8, 0, 6, 0); foreach (var x in new[] { clip, mic, go }) x.VerticalAlignment = VerticalAlignment.Bottom;
        var fd = new DockPanel(); DockPanel.SetDock(clip, Dock.Left); DockPanel.SetDock(go, Dock.Right); DockPanel.SetDock(mic, Dock.Right); fd.Children.Add(clip); fd.Children.Add(go); fd.Children.Add(mic); var hint = Look.Hint(write, "Message", Soft); hint.Margin = new Thickness(10, 0, 0, 0); fd.Children.Add(hint); hears = Look.Text("", 13, Soft); hears.Margin = new Thickness(50, 2, 10, 4); hears.Visibility = Visibility.Collapsed; var fs = new StackPanel(); fs.Children.Add(hears); fs.Children.Add(fd);
        foot = new Border { Background = Face, BorderBrush = Line, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(25), Padding = new Thickness(5), Margin = new Thickness(26, 4, 26, 16), MaxWidth = 860, Child = fs }; DockPanel.SetDock(foot, Dock.Bottom); mid.Children.Add(foot); talk.MaxWidth = 860; mid.Children.Add(scroll = new ScrollViewer { Content = talk, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false });
        // What scrolls by fades out behind the name.
        veil = new System.Windows.Shapes.Rectangle { Height = 78, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 0, 12, 0), IsHitTestVisible = false, Fill = new LinearGradientBrush(new GradientStopCollection { new(C(0x0B0D13), 0), new(C(0x0B0D13), .6), new(Color.FromArgb(0, 0x0B, 0x0D, 0x13), 1) }, 90) }; middle.Children.Add(veil);
        pill = Look.Button("", Face, Text, 24, () => { wants = right.Width.Value < 1; Fit(); }, "Job, plans and memory"); pill.HorizontalAlignment = HorizontalAlignment.Center; pill.VerticalAlignment = VerticalAlignment.Top; pill.Margin = new Thickness(0, 12, 0, 0); pill.Padding = new Thickness(12, 5, 18, 5); middle.Children.Add(pill);
        down = Round("M7,1 V13 M1.5,7.5 L7,13 L12.5,7.5", "To the newest", () => scroll.ScrollToEnd(), High); down.VerticalAlignment = VerticalAlignment.Bottom; down.HorizontalAlignment = HorizontalAlignment.Center; down.Margin = new Thickness(0, 0, 0, 84); down.Visibility = Visibility.Collapsed; middle.Children.Add(down); scroll.ScrollChanged += (_, _) => down.Visibility = view == View.Talk && scroll.VerticalOffset < scroll.ScrollableHeight - 160 ? Visibility.Visible : Visibility.Collapsed;

        // The right: what belongs to it.
        side = new ScrollViewer { Content = about, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false }; var rb = new Border { Background = Side, Child = side }; Grid.SetColumn(rb, 2); g.Children.Add(rb);

        // Halo Pilot is a part of this: its things are shown here, in the same look.
        stage = new Border { Background = Back, Visibility = Visibility.Collapsed }; Grid.SetColumn(stage, 1); Grid.SetColumnSpan(stage, 2); g.Children.Add(stage); if (Program.Main_ is { } m) { lent = m.Lend(); m.Part += p => { if (view == View.Part && part == p) return; Section(p, true); Front(); }; } Usage.Changed += () => Dispatcher.BeginInvoke(() => { if (IsVisible && view == View.Part && part == "usage" && Environment.TickCount64 - drawnAt > 1500) UsagePage(); });
        SizeChanged += (_, _) => Fit(); bool due = false; Bot.Changed += () => { lock (list) { if (due) return; due = true; } Dispatcher.BeginInvoke(async () => { await Task.Delay(100); lock (list) due = false; if (!IsVisible) return; List(); if (view == View.Talk) Talk(false); if (open != null) big?.Mood(open.State); }); };
        hub.Changed += () => Dispatcher.BeginInvoke(Mic); hub.Hears += (b, t) => Dispatcher.BeginInvoke(() => { if (b == open && hears.IsVisible) hears.Text = t; }); Closing += (_, e) => { e.Cancel = true; if (hub.TalksTo != null) hub.TalkTo(null); Hide(); };
        beat = new() { Interval = TimeSpan.FromSeconds(4) }; beat.Tick += (_, _) => Screen_(); beat.Start();
    }
    [System.Runtime.InteropServices.DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(nint h, int what, ref int v, int size);
    static readonly ResourceDictionary Thin = (ResourceDictionary)XamlReader.Parse("""
        <ResourceDictionary xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation" xmlns:x="http://schemas.microsoft.com/winfx/2006/xaml">
          <Style TargetType="ScrollBar"><Setter Property="Width" Value="10"/><Setter Property="MinWidth" Value="10"/><Setter Property="Template"><Setter.Value><ControlTemplate TargetType="ScrollBar">
            <Track x:Name="PART_Track" IsDirectionReversed="True"><Track.Thumb><Thumb><Thumb.Template><ControlTemplate TargetType="Thumb"><Border Background="#FF394154" CornerRadius="3" Margin="2,2,2,2"/></ControlTemplate></Thumb.Template></Thumb></Track.Thumb></Track>
          </ControlTemplate></Setter.Value></Setter></Style>
        </ResourceDictionary>
        """);

    readonly Grid? lent; long drawnAt;
    public void Front() { Show(); if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal; Activate(); }
    /// <summary>Automations, rules, shops, this computer, or Claude's use, in place of a conversation.</summary>
    public void Section(string p, bool there = false)
    {
        view = View.Part; part = p; if (hub.TalksTo != null) hub.TalkTo(null); open = null; listed = ""; List(); Middle();
        if (p == "usage") { stage.Child = null; UsagePage(); return; } if (lent == null || Program.Main_ is not { } m) return; if (stage.Child != lent) { stage.Child = null; stage.Child = lent; } if (there) return; if (p == "routines") m.Tab(true); else if (p == "rules") m.Rules(); else if (p == "shops") m.Shops(); else m.Tab(false);
    }
    void Lit() { foreach (var (k, b) in nav) b.Background = view == View.Part && part == k ? High : Clear; stage.Visibility = view == View.Part ? Visibility.Visible : Visibility.Collapsed; }

    int span = 7;
    /// <summary>How much of Claude each bot has used.</summary>
    void UsagePage()
    {
        drawnAt = Environment.TickCount64; var s = new StackPanel { Margin = new Thickness(34, 26, 34, 110), MaxWidth = 900 }; var keep = (stage.Child as ScrollViewer)?.VerticalOffset ?? 0; var sv = new ScrollViewer { Content = s, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false }; stage.Child = sv; sv.ScrollToVerticalOffset(keep);
        s.Children.Add(T("Claude usage", 24, Text, true)); s.Children.Add(T("Counted on this computer, for each bot by itself. Bots use your own Claude plan; there is no extra bill from Halo.", 14, null, false, 4)); s.Children.Add(Row(12, new[] { (1, "Today"), (7, "7 days"), (30, "30 days") }.Select(x => (UIElement)Pill(x.Item2, () => { span = x.Item1; UsagePage(); }, span == x.Item1 ? Go_ : High)).ToArray()));
        var (who, model, all) = Usage.Last(span); var tiles = new System.Windows.Controls.Primitives.UniformGrid { Rows = 1, Margin = new Thickness(-5, 6, -5, 0) }; void Tile(string big, string small, string more) { var k = new StackPanel(); k.Children.Add(T(small, 13)); k.Children.Add(T(big, 23, Text, true, 2)); k.Children.Add(T(more, 12.5, null, false, 1)); var c = Card(k, 0); c.Margin = new Thickness(5, 0, 5, 0); tiles.Children.Add(c); }
        Tile(Usage.Short(all.All), "Tokens", $"{Usage.Short(all.In + all.Again)} read, {Usage.Short(all.Out)} written"); Tile(all.With.ToString(), "Jobs with Claude", all.Worth > 0 ? $"Worth ${all.Worth:0.00} at API prices" : $"{all.Asks} answers"); Tile(all.Without.ToString(), "Jobs without Claude", all.With + all.Without > 0 ? $"{100.0 * all.Without / (all.With + all.Without):0}% of all jobs" : "Automations that run by themselves"); s.Children.Add(tiles);
        lock (Usage.Limits) if (Usage.Limits.Count > 0) { s.Children.Add(H("Your Claude plan, as Claude Code reports it")); var k = new StackPanel(); foreach (var (n, x) in Usage.Limits) { var name = n switch { "five_hour" => "5-hour limit", "seven_day" => "Weekly limit", "seven_day_opus" => "Weekly limit, Opus", "seven_day_sonnet" => "Weekly limit, Sonnet", _ => n.Replace('_', ' ') }; k.Children.Add(T($"{name}: {(x.Full is { } f ? $"{f * 100:0}% used" : x.State is "allowed" ? "fine" : x.State.Replace('_', ' '))}{(x.Anew is { } a ? $". Begins anew {a:ddd h:mm tt}" : "")}", 14, Text, false, 2)); } s.Children.Add(Card(k)); }
        // Which bot, as a table with a bar.
        s.Children.Add(H("By bot")); var g = new Grid(); foreach (var w in new[] { 1.5, 2.2, .8, .9, .9 }) g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(w, GridUnitType.Star) }); int row = 0; void Cell(int c, UIElement x) { Grid.SetColumn(x, c); Grid.SetRow(x, row); g.Children.Add(x); } void Next() { g.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); } TextBlock N(string t, Brush? c = null, bool end = true) { var x = Look.Text(t, 13.5, c ?? Text, false, false); x.Margin = new Thickness(0, 9, 0, 9); x.VerticalAlignment = VerticalAlignment.Center; if (end) x.HorizontalAlignment = HorizontalAlignment.Right; return x; }
        void Rule() { var l = new Border { Height = 1, Background = Line, VerticalAlignment = VerticalAlignment.Bottom }; Grid.SetColumnSpan(l, 5); Cell(0, l); }
        Next(); Cell(0, N("Bot", Soft, false)); Cell(2, N("Tokens", Soft)); Cell(3, N("With", Soft)); Cell(4, N("Without", Soft)); Rule(); long top = Math.Max(1, who.Values.Select(x => x.All).DefaultIfEmpty().Max());
        foreach (var (n, x) in who.OrderByDescending(x => x.Value.All).ThenByDescending(x => x.Value.Without)) { row++; Next(); var b = Bot.Find(n); var l = new StackPanel { Orientation = Orientation.Horizontal }; if (b != null) l.Children.Add(new HaloFace(b, 26) { Margin = new Thickness(0, 0, 8, 0) }); l.Children.Add(N(n, null, false)); Cell(0, l); var bar = new Grid { Margin = new Thickness(12, 0, 0, 0) }; double part_ = x.All / (double)top; bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(.002, part_), GridUnitType.Star) }); bar.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1 - part_ + .0001, GridUnitType.Star) }); bar.Children.Add(new Border { Height = 8, CornerRadius = new CornerRadius(4), Background = b != null ? B(A(b)) : B(0x5B6784) }); Cell(1, bar); Cell(2, N(Usage.Short(x.All))); Cell(3, N(x.With.ToString())); Cell(4, N(x.Without.ToString(), x.Without > 0 ? B(0x6FD7A4) : null)); Rule(); }
        if (who.Count == 0) { row++; Next(); var e = N("Nothing yet in this time.", Soft, false); Grid.SetColumnSpan(e, 5); Cell(0, e); } s.Children.Add(Card(g)); if (model.Count > 0) { s.Children.Add(H("By model")); var k = new StackPanel(); foreach (var (n, x) in model.OrderByDescending(x => x.Value.All)) k.Children.Add(T($"{Usage.Model(n)}: {Usage.Short(x.All)} tokens in {x.Asks} answers", 14, Text, false, 2)); s.Children.Add(Card(k)); }
        // Day by day.
        var days = Usage.Bars(14); long high = Math.Max(1, days.Max(d => d.All)); s.Children.Add(H("The last 14 days")); var u = new System.Windows.Controls.Primitives.UniformGrid { Rows = 1, Height = 118 }; foreach (var (d, n) in days) { var k = new DockPanel { ToolTip = $"{d:ddd d MMM}: {Usage.Short(n)} tokens", Background = Clear }; var t = Look.Text(d.ToString("dd"), 11.5, Soft, false, false); t.HorizontalAlignment = HorizontalAlignment.Center; DockPanel.SetDock(t, Dock.Bottom); k.Children.Add(t); k.Children.Add(new Border { Height = Math.Max(n > 0 ? 3 : 0, 92.0 * n / high), Background = d == DateTime.Today ? Go_ : B(0x5E7BD9), CornerRadius = new CornerRadius(4, 4, 0, 0), VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(5, 0, 5, 3) }); u.Children.Add(k); } s.Children.Add(Card(u));
    }

    // ---- Small parts

    static TextBox Box(string name, double size) { var t = Look.Box(Text, Text, name); t.FontSize = size; t.SelectionBrush = Go_; return t; }
    static TextBlock T(string s, double size = 13.5, Brush? c = null, bool bold = false, double top = 0) { var t = Look.Text(s, size, c ?? Soft, bold); t.Margin = new Thickness(0, top, 0, 0); return t; }
    static Button Round(string path, string name, Action a, Brush? back = null) { var b = Look.Button(new System.Windows.Shapes.Path { Data = Geometry.Parse(path), Stroke = Text, StrokeThickness = 1.7, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round }, back ?? Face, Text, 19, a, name); b.Width = b.Height = 38; b.Padding = new Thickness(0); b.ToolTip = name; return b; }
    static Button Pill(string s, Action a, Brush? back = null, Brush? ink = null, string? name = null) { var b = Look.Button(s, back ?? High, ink ?? Text, 17, a, name ?? s); b.Padding = new Thickness(15, 6, 15, 6); b.Margin = new Thickness(0, 0, 8, 6); return b; }
    static Border Card(UIElement x, double top = 6) => new() { Background = Face, CornerRadius = new CornerRadius(16), BorderBrush = Line, BorderThickness = new Thickness(1), Padding = new Thickness(15, 12, 15, 12), Margin = new Thickness(0, top, 0, 0), Child = x };
    static Border Field(TextBox t, string hint) => new() { Background = High, CornerRadius = new CornerRadius(11), Padding = new Thickness(11, 7, 11, 7), Margin = new Thickness(0, 5, 0, 0), Child = Look.Hint(t, hint, Soft) };
    static WrapPanel Row(double top, params UIElement[] x) { var w = new WrapPanel { Margin = new Thickness(0, top, 0, 0) }; foreach (var e in x) w.Children.Add(e); return w; }

    // ---- What is shown

    public bool Shows(Bot b) => view == View.Talk && open == b;
    public void Open(Bot? b, bool fresh = false)
    {
        Show(); if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal; Activate(); var before = open;
        if (fresh) { view = View.New; open = null; name = job = ""; (shape, tint) = Bot.Fresh(); } else { b ??= open is { } o && Bot.All.Contains(o) ? o : Sorted().FirstOrDefault(); open = b; view = b == null ? View.Empty : View.Talk; all = false; }
        if (hub.TalksTo != null && hub.TalksTo != open) hub.TalkTo(null); if (before != open) { sure = false; files = false; told = ""; screen = null; } drawn = listed = ""; List(); Middle(); if (view == View.Talk) write.Focus();
    }
    static List<Bot> Sorted() => Bot.All.OrderBy(b => b.State == Bot.Is.Needs ? 0 : b.State != Bot.Is.Ready ? 1 : 2).ThenByDescending(b => b.Lines.LastOrDefault()?.At ?? default).ToList();
    void Fit() { bool shows = open != null && view == View.Talk && wants && ActualWidth >= 950; right.Width = new GridLength(shows ? 300 : 0); foot.Margin = new Thickness(26, 4, !shows && SystemParameters.WorkArea.Width - Left - ActualWidth < 60 ? 104 : 26, 16); }
    public void Mark(int n) => Title = n == 0 ? App.Name : $"({n}) {App.Name}";

    void List()
    {
        var l = Sorted().Where(b => find.Text.Trim().Length == 0 || b.Name.Contains(find.Text.Trim(), StringComparison.OrdinalIgnoreCase) || b.Lines.Any(x => x.Who != "step" && x.Text.Contains(find.Text.Trim(), StringComparison.OrdinalIgnoreCase))).ToList(); string Under(Bot b) { var last = b.Lines.LastOrDefault(x => x.Who != "step"); return Eyes.Clean(b.State == Bot.Is.Needs ? b.Needs?.Ask ?? "" : b.State != Bot.Is.Ready ? b.Now : last == null ? b.Job : (last.Who == "you" ? "You: " : "") + (last.Who == "file" ? Path.GetFileName(last.Text) : last.Text), 90); }
        var print = string.Join("|", l.Select(b => $"{b.Id}{b.Name}{b.State}{b.Seen}{b.Shape}{b.Tint}{b == open}{Under(b)}")); if (print == listed) return; listed = print; list.Children.Clear(); foreach (var gone in faces.Keys.Except(Bot.All.Select(b => b.Id)).ToList()) faces.Remove(gone);
        foreach (var b in l)
        {
            if (!faces.TryGetValue(b.Id, out var f)) faces[b.Id] = f = new HaloFace(b, 46); (f.Parent as Panel)?.Children.Remove(f); f.Set(b.Shape, b.Tint); f.Mood(b.State); f.Margin = new Thickness(0, 0, 11, 0);
            var d = new DockPanel { Width = 240 }; DockPanel.SetDock(f, Dock.Left); d.Children.Add(f); if (b.State == Bot.Is.Ready && !b.Seen) { var dot = new System.Windows.Shapes.Ellipse { Width = 9, Height = 9, Fill = Ink(b), Margin = new Thickness(8, 0, 2, 0), VerticalAlignment = VerticalAlignment.Center }; DockPanel.SetDock(dot, Dock.Right); d.Children.Add(dot); }
            var s = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; s.Children.Add(Look.Text(b.Name, 15, Text, true, false)); s.Children.Add(Look.Text(Under(b), 13, b.State == Bot.Is.Needs ? B(0xFFC66B) : b.State != Bot.Is.Ready ? Ink(b) : Soft, false, false)); foreach (TextBlock t in s.Children) t.TextTrimming = TextTrimming.CharacterEllipsis; d.Children.Add(s);
            var bt = Look.Button(d, b == open ? High : Clear, Text, 14, () => Open(b), "Open bot " + b.Name); bt.Padding = new Thickness(8, 7, 6, 7); bt.Margin = new Thickness(0, 1, 0, 1); list.Children.Add(bt);
        }
        if (l.Count == 0 && find.Text.Length > 0) { var t = T("No bot like that", 13); t.Margin = new Thickness(14, 10, 0, 0); list.Children.Add(t); }
    }

    void Middle()
    {
        Lit(); bool is_ = view == View.Talk; foot.Visibility = veil.Visibility = pill.Visibility = is_ ? Visibility.Visible : Visibility.Collapsed; Fit(); talk.Children.Clear(); talk.Margin = new Thickness(26, is_ ? 74 : 14, 26, 14); down.Visibility = Visibility.Collapsed; Mic();
        if (is_) { var h = new StackPanel { Orientation = Orientation.Horizontal }; var f = new HaloFace(open!, 30) { Margin = new Thickness(0, 0, 9, 0) }; h.Children.Add(f); var n = Look.Text(open!.Name, 15, Text, true, false); n.VerticalAlignment = VerticalAlignment.Center; h.Children.Add(n); pill.Content = h; About(); Talk(true); } else if (view == View.Part) return; else if (view == View.New) { Form(); scroll.ScrollToTop(); } else Hello();
    }
    void Hello()
    {
        var f = new HaloFace(0, 0, 150) { HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 60, 0, 12) }; talk.Children.Add(f); var h = T("Who should work for you?", 26, Text, true); h.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(h); var s = T("A bot has one job. It works in a browser of its own while you do something else, remembers what you tell it, and asks before it sends, pays or deletes.", 14.5, Soft, false, 8); s.TextAlignment = TextAlignment.Center; s.HorizontalAlignment = HorizontalAlignment.Center; s.MaxWidth = 520; talk.Children.Add(s); var r = Row(18, Pill("Make your first bot", () => Open(null, true), Go_)); r.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(r);
    }

    void Form()
    {
        talk.Children.Clear(); var face = new HaloFace(shape, tint, 92) { HorizontalAlignment = HorizontalAlignment.Center }; talk.Children.Add(face); var head = T("New bot", 21, Text, true, 0); head.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(head);
        var n = Box("Name of the bot", 14.5); n.Text = name; n.TextChanged += (_, _) => name = n.Text; var j = Box("Job of the bot", 14.5); j.Text = job; j.TextWrapping = TextWrapping.Wrap; j.AcceptsReturn = true; j.MinHeight = 58; j.VerticalContentAlignment = VerticalAlignment.Top; j.TextChanged += (_, _) => job = j.Text; var s = new StackPanel();
        s.Children.Add(T("Begin with", 13, Text, true)); var ideas = Row(6); foreach (var (a, b) in Bot.Ideas) ideas.Children.Add(Pill(a, () => { n.Text = a; j.Text = b; }, High, null, "Begin with " + a)); s.Children.Add(ideas);
        s.Children.Add(T("Name", 13, Text, true, 8)); s.Children.Add(Field(n, "Such as Stock")); s.Children.Add(T("Its job, in your words", 13, Text, true, 10)); s.Children.Add(Field(j, "What it looks after, where, and what you want to hear"));
        s.Children.Add(T("Its halo", 13, Text, true, 12)); s.Children.Add(Choose(() => shape, () => tint, (a, b) => { shape = a; tint = b; face.Set(a, b); })); var no = T("", 13, Red, true, 4);
        s.Children.Add(Row(12, Pill("Create", () => { if (name.Trim().Length == 0) { no.Text = "Please give it a name."; return; } if (job.Trim().Length < 5) { no.Text = "Please say what its job is."; return; } if (Rules.TooPrivate(job)) { no.Text = "Please leave passwords and numbers of cards or accounts out of it."; return; } Open(Bot.New(name, job, shape, tint)); }, Go_, null, "Create the bot"), Pill("Cancel", () => Open(null), High))); s.Children.Add(no); var k = Card(s, 8); k.MaxWidth = 600; talk.Children.Add(k);
    }
    /// <summary>The eight movements and the eight colours.</summary>
    static StackPanel Choose(Func<int> shape, Func<int> tint, Action<int, int> set)
    {
        var o = new StackPanel(); void Draw()
        {
            o.Children.Clear(); var a = Row(6); for (int i = 0; i < 8; i++) { int k = i; var b = Look.Button(new HaloFace(k, tint(), 38), k == shape() ? High : Clear, Text, 12, () => { set(k, tint()); Draw(); }, "Movement " + HaloFace.Shapes[k]); b.Padding = new Thickness(4); b.Margin = new Thickness(0, 0, 3, 3); b.ToolTip = HaloFace.Shapes[k]; a.Children.Add(b); } o.Children.Add(a);
            var c = Row(4); for (int i = 0; i < 8; i++) { int k = i; var e = new System.Windows.Shapes.Ellipse { Width = 20, Height = 20, Fill = new LinearGradientBrush(HaloFace.Tints[k].A, HaloFace.Tints[k].B, 45), Stroke = k == tint() ? Text : null, StrokeThickness = 2 }; var b = Look.Button(e, Clear, Text, 12, () => { set(shape(), k); Draw(); }, "Colour " + HaloFace.Tints[k].Name); b.Padding = new Thickness(4); b.Margin = new Thickness(0, 0, 3, 0); b.ToolTip = HaloFace.Tints[k].Name; c.Children.Add(b); } o.Children.Add(c);
        } Draw(); return o;
    }

    // ---- The conversation

    void Send() { var t = write.Text.Trim(); if (t.Length == 0 || open == null) return; write.Clear(); open.Give(t); Talk(true); }
    void Attach()
    {
        if (open is not { } b) return; var d = new Microsoft.Win32.OpenFileDialog { Title = "A file for " + b.Name, Multiselect = false, Filter = "Tables and text|*.xlsx;*.xlsm;*.csv;*.txt;*.md;*.json;*.html|All files|*.*" }; if (d.ShowDialog(this) != true) return;
        try { var to = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Halo"); Directory.CreateDirectory(to); var f = Path.Combine(to, Path.GetFileName(d.FileName)); if (!string.Equals(f, d.FileName, StringComparison.OrdinalIgnoreCase)) { var stem = Path.ChangeExtension(f, null); for (int i = 2; File.Exists(f); i++) f = $"{stem} {i}{Path.GetExtension(d.FileName)}"; File.Copy(d.FileName, f); } write.Text = (write.Text.Trim() + $" [file: {Path.GetFileName(f)}] ").TrimStart(); write.CaretIndex = write.Text.Length; write.Focus(); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { hub.Finish(null, "I can't take that file: " + e.Message, true, false); }
    }
    void Mic() { bool on = open != null && hub.TalksTo == open; mic.Background = on ? Deep(open!) : High; hears.Visibility = on ? Visibility.Visible : Visibility.Collapsed; if (on && hears.Text.Length == 0 || !on) hears.Text = on ? "I'm listening. Just talk; click the microphone again to end it." : ""; }
    void Words(Bot b, TextBlock t, string s)
    {
        // Web addresses can be clicked; nothing else in the text does anything.
        int at = 0; foreach (System.Text.RegularExpressions.Match m in System.Text.RegularExpressions.Regex.Matches(s, @"https?://[^\s<>""')\]]+[^\s<>""')\].,;:!?]")) { if (m.Index > at) t.Inlines.Add(new Run(s[at..m.Index])); var u = m.Value; var h = new Hyperlink(new Run(u)) { Foreground = Ink(b) }; h.Click += (_, _) => Apps.Web(u); t.Inlines.Add(h); at = m.Index + m.Length; } if (at < s.Length) t.Inlines.Add(new Run(s[at..]));
    }

    void Talk(bool to)
    {
        if (open is not { } b || !Bot.All.Contains(b)) { open = null; Open(null); return; } if (IsActive && !b.Seen) { b.Seen = true; Program.Mark(); listed = ""; List(); } var l = b.Lines; var card = b.Needs; var print = $"{b.Id}|{l.Count}|{l.LastOrDefault()?.At.Ticks}|{b.State}|{b.Now}|{card?.GetHashCode()}|{all}|{b.Name}|{b.Tint}|{b.Learning}|{b.Last != null}"; if (print == drawn && !to) return; drawn = print; to |= scroll.VerticalOffset >= scroll.ScrollableHeight - 60; foreach (var f in ((pill.Content as StackPanel)?.Children.OfType<HaloFace>()) ?? Array.Empty<HaloFace>()) f.Mood(b.State); About();
        talk.Children.Clear(); int from = all ? 0 : Math.Max(0, l.Count - 80); if (from > 0) { var e = Row(0, Pill("Show earlier", () => { all = true; drawn = ""; Talk(false); })); e.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(e); }
        DateTime was = default; string by = ""; for (int i = from; i < l.Count; i++)
        {
            var x = l[i]; if (x.At - was > TimeSpan.FromMinutes(40)) { var t = T((x.At.Date == DateTime.Today ? "Today" : x.At.Date == DateTime.Today.AddDays(-1) ? "Yesterday" : x.At.ToString("dddd d MMMM")) + x.At.ToString(" h:mm tt"), 12.5, Soft, false, 14); t.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(t); by = ""; } was = x.At;
            // The steps of a piece of work in one place; only the last few while it is under way.
            if (x.Who == "step") { int e = i; while (e + 1 < l.Count && l[e + 1].Who == "step") e++; bool on = e == l.Count - 1 && b.State != Bot.Is.Ready; var part = l.GetRange(i, e - i + 1); int show = part.Count <= 4 ? part.Count : 3; var s = new StackPanel { Margin = new Thickness(12, 8, 0, 4) }; if (part.Count > show) s.Children.Add(T($"{part.Count - show} steps before", 12.5)); foreach (var y in part.TakeLast(show)) { var line = new DockPanel { Margin = new Thickness(0, 1, 0, 1) }; bool live = on && y == part[^1]; var dot = new System.Windows.Shapes.Ellipse { Width = 6, Height = 6, Fill = live ? Ink(b) : Line, Margin = new Thickness(0, 7, 9, 0), VerticalAlignment = VerticalAlignment.Top }; DockPanel.SetDock(dot, Dock.Left); line.Children.Add(dot); line.Children.Add(Look.Text(y.Text, 13, live ? Text : Soft)); s.Children.Add(line); } talk.Children.Add(s); i = e; by = ""; was = l[e].At; continue; }
            if (x.Who == "file") { talk.Children.Add(Doc(x.Text)); by = ""; continue; }
            bool me = x.Who == "you"; var w = Look.Text("", 15, me ? Brushes.White : x.Bad ? Red : Text); w.LineHeight = 21.5; Words(b, w, x.Text); System.Windows.Automation.AutomationProperties.SetName(w, (me ? "You" : b.Name) + " said: " + x.Text); var copy = new MenuItem { Header = "Copy" }; var text = x.Text; copy.Click += (_, _) => { try { Clipboard.SetText(text); } catch (System.Runtime.InteropServices.COMException) { } }; var inner = new StackPanel(); if (x.Who is "plan" or "again" or "auto" || x.Who.StartsWith('@')) inner.Children.Add(T(x.Who == "plan" ? "Planned" : x.Who == "auto" ? "Automation" : x.Who == "again" ? "Goes on with" : "From " + x.Who[1..], 12.5, Ink(b), true)); inner.Children.Add(w);
            bool same = by == x.Who; by = x.Who; talk.Children.Add(new Border { Background = me ? Deep(b) : Face, BorderBrush = me ? Clear : Line, BorderThickness = new Thickness(1), CornerRadius = me ? new CornerRadius(18, same ? 6 : 18, 18, 18) : new CornerRadius(same ? 6 : 18, 18, 18, 18), Padding = new Thickness(14, 9, 14, 10), Margin = new Thickness(me ? 90 : 0, same ? 3 : 10, me ? 0 : 60, 0), HorizontalAlignment = me ? HorizontalAlignment.Right : HorizontalAlignment.Left, Child = inner, ContextMenu = new ContextMenu { Items = { copy } } });
        }
        if (card != null) Asks(b, card); else if (b.State != Bot.Is.Ready) { var s = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(2, 10, 0, 0) }; s.Children.Add(new HaloFace(b, 34)); var t = Look.Text(b.Now.Length > 0 ? b.Now : "Starting", 13.5, Soft); t.Margin = new Thickness(10, 0, 12, 0); t.VerticalAlignment = VerticalAlignment.Center; s.Children.Add(t); s.Children.Add(Pill("Stop", b.Stop, High, Red, "Stop the bot")); talk.Children.Add(s); }
        if (card == null && b.State == Bot.Is.Ready) { if (b.Learning) talk.Children.Add(T("Working out how to do this without Claude…", 13, Ink(b), false, 10)); else if (b.Last != null && l.LastOrDefault(x => x.Who != "file") is { Who: "bot", Bad: false }) { var p = Pill("Do this without Claude next time", () => b.Learn(null), High, Ink(b)); p.HorizontalAlignment = HorizontalAlignment.Left; p.Margin = new Thickness(0, 8, 0, 0); p.ToolTip = "Claude writes the steps down once. After that they run without it."; talk.Children.Add(p); } }
        if (to) Dispatcher.BeginInvoke(() => { if (view == View.Talk) scroll.ScrollToEnd(); }, System.Windows.Threading.DispatcherPriority.Loaded);
    }
    Border Doc(string p, double top = 8)
    {
        var d = new DockPanel(); var icon = new Border { Width = 38, Height = 38, CornerRadius = new CornerRadius(10), Background = High, Margin = new Thickness(0, 0, 12, 0), Child = new TextBlock { Text = Path.GetExtension(p).TrimStart('.').ToUpperInvariant() is { Length: > 0 and < 5 } e ? e : "FILE", FontSize = 10, FontWeight = FontWeights.Bold, Foreground = Text, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center } }; DockPanel.SetDock(icon, Dock.Left); d.Children.Add(icon);
        var o = Pill("Open", () => { try { if (File.Exists(p)) Hub.Shell(p); else hub.Finish(null, "That file is not there any more.", true, false); } catch (System.ComponentModel.Win32Exception) { hub.Finish(null, "No program here opens that file.", true, false); } }, High, null, "Open " + Path.GetFileName(p)); o.Margin = new Thickness(12, 0, 0, 0); o.VerticalAlignment = VerticalAlignment.Center; DockPanel.SetDock(o, Dock.Right); d.Children.Add(o); var s = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; s.Children.Add(Look.Text(Path.GetFileName(p), 14, Text, true)); s.Children.Add(Look.Text("In Documents, Halo", 12.5, Soft)); d.Children.Add(s); var c = Card(d, top); c.HorizontalAlignment = HorizontalAlignment.Left; c.MaxWidth = 460; return c;
    }
    void Asks(Bot b, Bot.Card c)
    {
        var s = new StackPanel(); s.Children.Add(T(c.SignIn ? "Sign-in" : c.Words ? "Question" : "Needs your OK", 12.5, c.Risk is Rules.Pay or Rules.Delete ? Red : B(0xFFC66B), true)); s.Children.Add(T(c.Ask, 16, Text, true, 3)); if (c.Detail.Length > 0) { var d = T(c.Detail, 13.5, Soft, false, 6); d.LineHeight = 19.5; d.MaxHeight = 230; s.Children.Add(d); }
        if (c.Words) s.Children.Add(T("Write your answer below.", 13, Ink(b), true, 8));
        else if (c.SignIn) s.Children.Add(Row(12, Pill("Open its browser", () => HaloBrowser.For(hub, b).Forward(), Go_), Pill("I'm done", () => b.Answer("yes")), Pill("Not now", () => b.Answer("no"))));
        else { var r = Row(12, Pill(c.Risk switch { Rules.Pay => "Pay", Rules.Delete => "Delete", _ => "Allow once" }, () => b.Answer("yes"), c.Risk is Rules.Pay or Rules.Delete ? B(0xC8372D) : Go_, null, "Allow")); if (c.CanAlways) r.Children.Add(Pill("Always allow", () => b.Answer("always"))); r.Children.Add(Pill("No", () => b.Answer("no"))); if (HaloBrowser.Has(b)) r.Children.Add(Pill("See the page", () => HaloBrowser.For(hub, b).Forward())); s.Children.Add(r); }
        var k = Card(s, 12); k.BorderBrush = c.Risk is Rules.Pay or Rules.Delete ? Red : B(0x6E5A33); k.HorizontalAlignment = HorizontalAlignment.Left; k.MaxWidth = 600; k.Padding = new Thickness(18, 14, 18, 10); talk.Children.Add(k);
    }

    // ---- What belongs to the bot

    static TextBlock H(string s, double top = 18) => T(s, 13.5, Soft, false, top);
    void About(bool force = false)
    {
        if (open is not { } b) return; var made = b.Lines.Where(l => l.Who == "file").Select(l => l.Text).Reverse().Distinct().ToList(); var print = $"{b.Id}|{files}|{sure}|{b.Name}|{b.Job}|{b.Shape}|{b.Tint}|{b.Plans.Count}|{string.Join(",", b.Plans.Select(p => p.Due))}|{b.Knows.Count}|{b.Allow.Count}|{made.Count}|{b.Model}|{b.Learning}|{string.Join(",", b.Autos)}|{string.Join(",", b.Plans.Select(p => p.Auto + p.Learn + p.Good))}|{HaloBrowser.Has(b)}|{b.State == Bot.Is.Ready}"; if (print == told && !force) return;
        // Not while the user is writing in it.
        if (!force && told.StartsWith(b.Id) && about.IsKeyboardFocusWithin && Keyboard.FocusedElement is TextBox) return; told = print; about.Children.Clear();
        big = new HaloFace(b, 132) { HorizontalAlignment = HorizontalAlignment.Center }; about.Children.Add(big); var n = Look.Text(b.Name, 19, Text, true); n.TextAlignment = TextAlignment.Center; about.Children.Add(n); var m = T(b.State switch { Bot.Is.Needs => "Needs you", Bot.Is.Works => "Working", Bot.Is.Waits => "Waiting for the others", _ => "Ready" }, 13, b.State == Bot.Is.Ready ? Soft : Ink(b)); m.HorizontalAlignment = HorizontalAlignment.Center; about.Children.Add(m);
        var tabs = Row(10, Pill("Activity", () => { files = false; About(true); }, files ? Clear : High, files ? Soft : Text), Pill($"Files{(made.Count > 0 ? " " + made.Count : "")}", () => { files = true; About(true); }, files ? High : Clear, files ? Text : Soft, "Files")); tabs.HorizontalAlignment = HorizontalAlignment.Center; about.Children.Add(tabs);
        if (files) { if (made.Count == 0) about.Children.Add(T("No files yet. What it makes for you shows up here, and in Documents, Halo.", 13.5, null, false, 12)); foreach (var f in made.Take(40)) about.Children.Add(Doc(f, 6)); return; }

        about.Children.Add(H("What it does by itself", 8)); var p = new StackPanel(); foreach (var x in b.Plans.ToList())
        {
            p.Children.Add(Item(x.What, $"{char.ToUpper(x.When[0]) + x.When[1..]}{(x.Due != default ? $". Next {Day(x.Due)}" : "")}", () => { lock (b) b.Plans.Remove(x); b.Save(); About(true); }));
            var how = x.Auto.Length > 0 ? ("Runs without Claude" + (x.Good > 2 ? ", proven" : ""), B(0x6FD7A4)) : x.Learn ? (b.Learning ? "Learning it now" : "Claude does it once, then it runs without", Ink(b)) : ("Needs Claude each time", Soft); var tag = Look.Button(Look.Text(how.Item1, 12.5, how.Item2, false), Clear, Text, 8, () => { if (x.Auto.Length > 0) { x.Auto = ""; x.Learn = false; x.Why = ""; } else { x.Learn = !x.Learn; x.Why = ""; } b.Save(); About(true); }, "How it runs: " + x.What); tag.HorizontalAlignment = HorizontalAlignment.Left; tag.Padding = new Thickness(0); tag.Margin = new Thickness(-2, -7, 0, 8); tag.ToolTip = x.Why.Length > 0 ? x.Why : x.Auto.Length > 0 ? "Click to let Claude do it each time" : "Click to change"; p.Children.Add(tag);
        }
        var add = new StackPanel { Visibility = Visibility.Collapsed }; var what = Box("What to do", 13.5); what.TextWrapping = TextWrapping.Wrap; var no = T("", 12.5, Red, false, 4); string pick = ""; add.Children.Add(Field(what, "What should it do?")); var ready = Routine.All.Where(r => r.Own || r.Web).ToList(); if (ready.Count > 0) { add.Children.Add(T("Or one of your automations", 12.5, null, false, 8)); var chips = Row(4); foreach (var r in ready.Take(12)) { var c = Pill(r.Name, () => { pick = r.Name; what.Text = r.Name; }, High, null, "Automation " + r.Name); c.Padding = new Thickness(11, 4, 11, 4); chips.Children.Add(c); } add.Children.Add(chips); }
        add.Children.Add(T("When", 12.5, null, false, 6)); var (clock, when) = Clock(); add.Children.Add(clock); add.Children.Add(no); add.Children.Add(Row(6, Pill("Add", () => { var w = when(); if (what.Text.Trim().Length == 0 || Times.Next(w, DateTime.Now) is not { } due) { no.Text = what.Text.Trim().Length == 0 ? "Please say what to do." : "I don't understand that time."; return; } var a = pick.Length > 0 && pick == what.Text.Trim() ? pick : ""; if (a.Length > 0) Own(b, a); lock (b) b.Plans.Add(new Bot.Plan { What = what.Text.Trim(), When = w, Due = due, Auto = a }); b.Save(); About(true); }, Go_, null, "Add the plan")));
        var more = Link("Add a routine", () => { }); more.Click += (_, _) => { add.Visibility = Visibility.Visible; more.Visibility = Visibility.Collapsed; what.Focus(); }; p.Children.Add(more); p.Children.Add(add); if (b.Plans.Count > 0) p.Children.Add(T("This computer has to be on and awake then.", 12, null, false, 6)); about.Children.Add(Card(p));

        about.Children.Add(H("Automations, without Claude")); var q = new StackPanel(); foreach (var n1 in b.Autos.ToList())
        {
            var r = Routine.All.FirstOrDefault(r => r.Name == n1); if (r == null) { lock (b) b.Autos.Remove(n1); b.Save(); continue; } q.Children.Add(Item(r.Name, r.Ran == default ? "Not run yet" : $"{Day(r.Ran)}: {Eyes.Clean(r.Last, 90)}", () => { lock (b) b.Autos.Remove(n1); b.Save(); About(true); })); var run = Row(-2, Pill("Run", () => b.Play(r.Name), High, null, "Run " + r.Name), Pill("Steps", () => { Program.Routines(r); }, Clear, Soft, "Steps of " + r.Name)); foreach (Button z in run.Children) z.Padding = new Thickness(12, 3, 12, 3); q.Children.Add(run);
        }
        var others = Routine.All.Where(r => !b.Autos.Contains(r.Name)).ToList(); var choose = new StackPanel { Visibility = Visibility.Collapsed }; foreach (var r in others.Take(20)) { bool can = r.Own || r.Web; var z = Link(r.Name, () => { if (!can) return; Own(b, r.Name); b.Save(); About(true); }); z.IsEnabled = can; z.ToolTip = can ? r.Sum : "It opens programs on your screen, so a bot can't run it in its browser."; if (!can) z.Opacity = .5; choose.Children.Add(z); }
        choose.Children.Add(Link("Paste from Power Automate, or teach one", () => Section("routines"))); var give = Link("Add an automation", () => { }); give.Click += (_, _) => { choose.Visibility = Visibility.Visible; give.Visibility = Visibility.Collapsed; }; if (b.Autos.Count == 0) q.Children.Add(T("Flows from Power Automate, things you taught, and what Claude has worked out once.", 13)); q.Children.Add(give); q.Children.Add(choose); about.Children.Add(Card(q));

        about.Children.Add(H("Claude model")); var ms = new StackPanel(); foreach (var (id, t, sub) in new[] { ("", "Careful", "Sonnet 5.6. Best for most work"), (Claude.Fast, "Fast", "Haiku 5.5. Light on your plan, for simple work"), (Claude.Strong, "Strongest", "Opus 5.6. For hard work; uses your plan faster") }) { var d = new DockPanel { Width = 232 }; var dot = new Border { Width = 15, Height = 15, CornerRadius = new CornerRadius(8), BorderBrush = b.Model == id ? Go_ : Soft, BorderThickness = new Thickness(b.Model == id ? 5 : 1.5), Margin = new Thickness(0, 3, 10, 0), VerticalAlignment = VerticalAlignment.Top }; DockPanel.SetDock(dot, Dock.Left); d.Children.Add(dot); var st = new StackPanel(); st.Children.Add(Look.Text(t, 14, Text)); st.Children.Add(Look.Text(sub, 12.5, Soft)); d.Children.Add(st); var mb = Look.Button(d, Clear, Text, 10, () => { b.Model = id; b.Save(); About(true); }, "Model " + t); mb.Padding = new Thickness(2, 4, 2, 4); ms.Children.Add(mb); } about.Children.Add(Card(ms));

        about.Children.Add(H("Its browser")); var bd = new DockPanel(); var pic = new Border { Width = 92, Height = 60, CornerRadius = new CornerRadius(9), Background = High, Margin = new Thickness(10, 0, 0, 0), ClipToBounds = true }; screen = new Image { Stretch = Stretch.UniformToFill, Source = screen?.Source }; pic.Child = screen; pic.Clip = new RectangleGeometry(new Rect(0, 0, 92, 60), 9, 9); DockPanel.SetDock(pic, Dock.Right); bd.Children.Add(pic); var bs = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; bs.Children.Add(Look.Text(HaloBrowser.Has(b) ? "See what it does" : "Not open yet", 14, Text, true)); bs.Children.Add(Look.Text(b.State == Bot.Is.Ready ? "Resting" : "At work", 12.5, Soft)); bd.Children.Add(bs); var seeing = Look.Button(bd, Face, Text, 16, () => { if (HaloBrowser.Has(b)) HaloBrowser.For(hub, b).Forward(); }, "See its browser"); bd.Width = 234; seeing.Padding = new Thickness(14, 10, 14, 10); seeing.Margin = new Thickness(0, 6, 0, 0); about.Children.Add(seeing); Screen_();

        about.Children.Add(H("What it remembers")); var k = new StackPanel(); if (b.Knows.Count == 0) k.Children.Add(T("Nothing yet. It learns from what you tell it.", 13)); foreach (var x in b.Knows.ToList()) k.Children.Add(Item(x, "", () => { lock (b) b.Knows.Remove(x); b.Save(); About(true); })); about.Children.Add(Card(k));
        if (b.Allow.Count > 0) { about.Children.Add(H("What it may send without asking")); var a = new StackPanel(); foreach (var x in b.Allow.ToList()) { var y = x[(x.IndexOf(':') + 1)..].Split('@', 2); a.Children.Add(Item($"“{y[0]}”", y.Length > 1 ? "on " + y[1] : "", () => { lock (b) b.Allow.Remove(x); b.Save(); About(true); })); } about.Children.Add(Card(a)); }

        about.Children.Add(H("Name, job and halo")); var s = new StackPanel(); var nb = Box("Name of the bot", 14); nb.Text = b.Name; var j = Box("Job of the bot", 13.5); j.Text = b.Job; j.TextWrapping = TextWrapping.Wrap; j.AcceptsReturn = true; j.VerticalContentAlignment = VerticalAlignment.Top; var ok = T("", 12.5, Red, false, 4); s.Children.Add(Field(nb, "Name")); s.Children.Add(Field(j, "Job")); s.Children.Add(ok); s.Children.Add(Row(8, Pill("Save", () => { if (Rules.TooPrivate(j.Text)) { ok.Text = "Please leave passwords and numbers of cards or accounts out of it."; return; } b.Name = Bot.Free(nb.Text, b); b.Job = j.Text.Trim(); b.Save(); Open(b); }, Go_, null, "Save the bot")));
        s.Children.Add(Choose(() => b.Shape, () => b.Tint, (x, y) => { b.Shape = x; b.Tint = y; b.Save(); big?.Set(x, y); (pill.Content as StackPanel)?.Children.OfType<HaloFace>().FirstOrDefault()?.Set(x, y); listed = drawn = ""; told = ""; List(); })); about.Children.Add(Card(s));
        about.Children.Add(Row(14, Pill(sure ? "Really delete it" : "Delete this bot", () => { if (!sure) { sure = true; About(true); return; } open = null; b.Delete(); HaloBrowser.Drop(b); Open(null); }, sure ? B(0xC8372D) : Face, sure ? Text : Red, "Delete the bot"))); if (sure) about.Children.Add(T("Its conversation, routines and memory go away. Files it made stay.", 12.5));
    }
    static string Day(DateTime t) => (t.Date == DateTime.Today ? "today" : t.Date == DateTime.Today.AddDays(1) ? "tomorrow" : t.Date == DateTime.Today.AddDays(-1) ? "yesterday" : t.Date > DateTime.Today.AddDays(-7) && t.Date < DateTime.Today.AddDays(7) ? t.ToString("dddd") : t.ToString("d MMM")) + t.ToString(" h:mm tt");
    static void Own(Bot b, string auto) { lock (b) if (!b.Autos.Contains(auto)) b.Autos.Add(auto); if (Routine.All.FirstOrDefault(r => r.Name == auto) is { Own: false } r) { r.Own = true; r.Save(); } }
    /// <summary>Chooses when: how often, which day, what time. Gives back the words for it.</summary>
    static (StackPanel, Func<string>) Clock()
    {
        var o = new StackPanel(); string mode = "day"; int every = 1; int wd = 1; var n = Box("How many", 13.5); n.Text = "2"; var time = Box("What time", 13.5); time.Text = "9:00 am"; var own = Box("When, in words", 13.5); var next = T("", 12.5, B(0x6FD7A4), false, 6); var parts = new StackPanel(); var days = new[] { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" }; var full = new[] { "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday" };
        string Words() { int k = int.TryParse(n.Text.Trim(), out var x) ? x : 0; var t = time.Text.Trim(); return mode switch { "hour" => k == 1 ? "every hour" : $"every {k} hours", "min" => $"every {k} minutes", "day" => $"every day at {t}", "work" => $"every weekday at {t}", "week" => $"every {full[wd]} at {t}", "days" => $"every {k} days at {t}", "month" => $"every month on the {k}{(k % 10 == 1 && k != 11 ? "st" : k % 10 == 2 && k != 12 ? "nd" : k % 10 == 3 && k != 13 ? "rd" : "th")} at {t}", "once" => k == 1 ? "in 1 hour" : $"in {k} hours", _ => own.Text.Trim() }; }
        void Say() { var d = Times.Next(Words(), DateTime.Now); next.Text = d == null ? "That is no time I understand" : $"First time: {Day(d.Value)}"; next.Foreground = d == null ? Red : B(0x6FD7A4); }
        Border F(TextBox t, double w) { (t.Parent as Panel)?.Children.Clear(); return new Border { Background = High, CornerRadius = new CornerRadius(9), Padding = new Thickness(8, 4, 8, 4), Width = w, Margin = new Thickness(0, 0, 6, 0), Child = t }; } TextBlock L(string s) { var t = Look.Text(s, 13.5, Text, false, false); t.VerticalAlignment = VerticalAlignment.Center; t.Margin = new Thickness(0, 0, 6, 0); return t; }
        void Draw()
        {
            foreach (var t in new[] { n, time, own }) if (t.Parent is Border pb) pb.Child = null; o.Children.Clear(); var c = Row(4); foreach (var (id, t) in new[] { ("hour", "Every hour"), ("hours", "Every few hours"), ("min", "Every few minutes"), ("day", "Every day"), ("work", "Weekdays"), ("week", "Every week"), ("days", "Every few days"), ("month", "Every month"), ("once", "Once, after hours"), ("own", "In my words") }) { bool on = id == "hours" ? mode == "hour" && every == 2 : id == "hour" ? mode == "hour" && every == 1 : mode == id; var z = Pill(t, () => { every = id == "hours" ? 2 : 1; mode = id == "hours" ? "hour" : id; n.Text = id switch { "hour" => "1", "hours" => "2", "min" => "30", "days" => "3", _ => "1" }; Draw(); }, on ? Go_ : High, null, "When: " + t); z.Padding = new Thickness(10, 4, 10, 4); z.Margin = new Thickness(0, 0, 5, 5); c.Children.Add(z); } o.Children.Add(c); var r = Row(3);
            if (mode == "hour" && every == 2) { r.Children.Add(L("Every")); r.Children.Add(F(n, 44)); r.Children.Add(L("hours")); } else if (mode == "min") { r.Children.Add(L("Every")); r.Children.Add(F(n, 44)); r.Children.Add(L("minutes")); } else if (mode == "days") { r.Children.Add(L("Every")); r.Children.Add(F(n, 44)); r.Children.Add(L("days at")); r.Children.Add(F(time, 82)); } else if (mode == "month") { r.Children.Add(L("On day")); r.Children.Add(F(n, 44)); r.Children.Add(L("at")); r.Children.Add(F(time, 82)); } else if (mode == "once") { r.Children.Add(L("In")); r.Children.Add(F(n, 44)); r.Children.Add(L("hours")); } else if (mode == "own") r.Children.Add(F(own, 226)); else if (mode is "day" or "work" or "week") { r.Children.Add(L("At")); r.Children.Add(F(time, 82)); }
            if (mode == "week") { var w = Row(6); for (int i = 1; i <= 7; i++) { int k = i % 7; var z = Pill(days[k], () => { wd = k; Draw(); }, wd == k ? Go_ : High); z.Padding = new Thickness(8, 3, 8, 3); z.Margin = new Thickness(0, 0, 4, 4); w.Children.Add(z); } o.Children.Add(w); } o.Children.Add(r); o.Children.Add(next); Say();
        }
        foreach (var t in new[] { n, time, own }) t.TextChanged += (_, _) => Say(); Draw(); return (o, Words);
    }
    static Button Link(string s, Action a) { var b = Look.Button(Look.Text("+  " + s, 14, Text, false, false), Clear, Text, 10, a, s); b.HorizontalAlignment = HorizontalAlignment.Left; b.Padding = new Thickness(2, 3, 8, 3); b.Margin = new Thickness(0, 2, 0, 0); return b; }
    static UIElement Item(string text, string sub, Action gone) { var d = new DockPanel { Margin = new Thickness(0, 2, 0, 7) }; var x = Look.Button(Look.Text("✕", 12, Soft, true, false), Clear, Soft, 8, gone, "Remove " + text); x.Padding = new Thickness(6, 1, 6, 1); x.VerticalAlignment = VerticalAlignment.Top; DockPanel.SetDock(x, Dock.Right); d.Children.Add(x); var s = new StackPanel(); s.Children.Add(Look.Text(text, 13.5, Text)); if (sub.Length > 0) s.Children.Add(Look.Text(sub, 12.5, Soft)); d.Children.Add(s); return d; }

    bool shooting;
    /// <summary>A small picture of the page it is at. None while a password box is there.</summary>
    async void Screen_()
    {
        if (shooting || open is not { } b || screen is not { } at || !IsVisible || WindowState == WindowState.Minimized || right.Width.Value < 1 || !HaloBrowser.Has(b)) return; if (at.Source != null && b.State == Bot.Is.Ready) return; shooting = true;
        try { var w = HaloBrowser.For(hub, b); var jpg = await Task.Run(() => w.Empty || HaloBrowser.Things(w.Run("return __halo.see();")).Any(t => t.Secret) ? null : w.Shoot()); if (jpg == null || open != b) return; var i = new BitmapImage(); i.BeginInit(); i.StreamSource = new MemoryStream(Convert.FromBase64String(jpg)); i.DecodePixelWidth = 184; i.CacheOption = BitmapCacheOption.OnLoad; i.EndInit(); i.Freeze(); at.Source = i; }
        catch (Exception e) when (e is InvalidOperationException or System.Runtime.InteropServices.COMException or NotSupportedException or System.Text.Json.JsonException or OperationCanceledException) { Log.Write("bots: no picture: " + e.Message); }
        finally { shooting = false; }
    }
}
