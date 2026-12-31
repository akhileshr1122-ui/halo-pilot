using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using Microsoft.Win32;

namespace HaloPilot;

public static class Program
{
    public static bool Testing; public static MainWindow? Main_; static System.Windows.Forms.NotifyIcon? tray;
    public static string Read(string name) { using var s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name)!; using var r = new StreamReader(s); return r.ReadToEnd(); }
    public static string Version => Assembly.GetExecutingAssembly().GetName().Version!.ToString(3);

    [STAThread]
    public static int Main(string[] args)
    {
        if (args.Length > 1 && args[0] == "--fake") return Test.Fake(args[1]);
        Testing = args.Contains("--test");
        if (!App.IsBot && !Testing && EventWaitHandle.TryOpenExisting("HaloBot-show", out var inside)) { using (inside) inside.Set(); return 0; }
        using var one = new Mutex(true, App.Key + "-one" + (Testing ? "-test" : ""), out var first);
        using var wake = new EventWaitHandle(false, EventResetMode.AutoReset, App.Key + "-show" + (Testing ? "-test" : ""));
        if (!first) { wake.Set(); return 0; }
        App.Alone(); App.Import(); using var leave = new EventWaitHandle(false, EventResetMode.AutoReset, App.Key + "-leave" + (Testing ? "-test" : ""));
        AppDomain.CurrentDomain.UnhandledException += (_, e) => Log.Write("crash: " + e.ExceptionObject);
        var app = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
        Look.Scrolling(); app.DispatcherUnhandledException += (_, e) => { Log.Write("crash: " + e.Exception); e.Handled = !Testing; };
        app.Startup += (_, _) =>
        {
            Logic.Source = () => Read("logic.json"); Log.Write(App.Name + " " + Version + ", " + Environment.OSVersion.VersionString);
            var hub = new Hub(app.Dispatcher); hub.Orb.Rest(); Keys(hub);
            tray = new System.Windows.Forms.NotifyIcon { Text = App.Name, Visible = true, Icon = new System.Drawing.Icon(Application.GetResourceStream(new Uri("pack://application:,,,/assets/" + App.Icon)).Stream) };
            tray.MouseClick += (_, e) => { if (e.Button == System.Windows.Forms.MouseButtons.Left) Open(false); };
            var m = new System.Windows.Forms.ContextMenuStrip(); m.Items.Add("Open " + App.Name, null, (_, _) => Open(false)); var see = new System.Windows.Forms.ToolStripMenuItem("Live view", null, (_, _) => Eye(hub)); m.Items.Add(see); m.Opening += (_, _) => see.Checked = hub.Sees; if (App.IsBot) m.Items.Add("My bots", null, (_, _) => Bots(null)); m.Items.Add("My routines", null, (_, _) => Routines(null)); m.Items.Add("What can I say?", null, (_, _) => Open(true)); m.Items.Add("Quit", null, (_, _) => Quit()); tray.ContextMenuStrip = m;
            new Thread(() => { while (wake.WaitOne()) app.Dispatcher.BeginInvoke(() => Open(false)); }) { IsBackground = true }.Start();
            new Thread(() => { leave.WaitOne(); app.Dispatcher.BeginInvoke(Quit); }) { IsBackground = true }.Start();
            if (!args.Contains("--quiet")) Open(false); if (App.IsBot && !Testing) { if (App.OldStart()) WithWindows = true; Bot.Resume(); Sync.Start(); }
            if (Testing) new Thread(() => { int bad; try { bad = Test.Run(hub, app.Dispatcher); } catch (Exception e) { Test.Say("CRASH " + e); bad = 99; } Environment.Exit(bad > 0 ? 1 : 0); }) { IsBackground = true }.Start();
        };
        return app.Run();
    }
    public static void Quit() { if (tray != null) tray.Visible = false; if (App.IsBot) Sync.Leave(); Hub.On?.EndLive("Halo closes"); HaloBrowser.Leave(); Claude.Cool(); if (Hub.On?.Listening == true) Hub.On.Ears!.Dispose(); Application.Current.Shutdown(); }
    public static void Open(bool learn)
    {
        if (!App.IsBot) { Main_ ??= new MainWindow(Hub.On!); Main_.Show(); if (Main_.WindowState == WindowState.Minimized) Main_.WindowState = WindowState.Normal; Main_.Activate(); if (learn) { Main_.Tab(false); Main_.Learn(); } return; }
        Main_ ??= new MainWindow(Hub.On!); if (Team == null) { Team = new BotWindow(Hub.On!); Team.Open(null); if (!Testing && !Store.D.Welcomed) Team.Welcome(); } else Team.Front(); if (learn) { Main_.Tab(false); Main_.Learn(); }
    }

    /// <summary>The bots, one of them, or the form for a new one.</summary>
    public static void Bots(Bot? b, bool fresh = false) { Main_ ??= new MainWindow(Hub.On!); Team ??= new BotWindow(Hub.On!); Team.Open(b, fresh); } public static BotWindow? Team;
    /// <summary>Whether the user is looking at the conversation with this bot.</summary>
    public static bool Watching(Bot b) => Application.Current.Dispatcher.Invoke(() => Team is { IsVisible: true, IsActive: true } m && m.WindowState != WindowState.Minimized && m.Shows(b));
    /// <summary>How many bots have something for the user, on the tab and at the clock.</summary>
    public static void Mark() => Application.Current.Dispatcher.BeginInvoke(() => { int n = Bot.All.Count(b => b.State == Bot.Is.Needs || !b.Seen); if (tray != null) tray.Text = n == 0 ? App.Name : $"{App.Name}: {n} {(n == 1 ? "bot has" : "bots have")} something for you"; Main_?.Mark(n); Team?.Mark(n); });
    public static void Routines(Routine? r) { Open(false); Main_!.Tab(true, r); }
    /// <summary>Turns the live view on, or off.</summary>
    public static void Eye(Hub hub) { if (hub.Sees) { hub.EndLive("by a click"); return; } try { hub.GoLive(); } catch (Device.No e) { hub.Finish(null, e.Message, true, false); } }
    /// <summary>Ctrl+Alt+Space: type to Halo. Ctrl+Alt+H: talk to it. Ctrl+Alt+L: the live view.</summary>
    static void Keys(Hub hub)
    {
        var s = new HwndSource(new HwndSourceParameters("Halo keys") { ParentWindow = -3 });
        s.AddHook((nint _, int m, nint w, nint _, ref bool done) => { if (m == 0x312) { done = true; if (w == 1) hub.Orb.Type(); else if (w == 3) Eye(hub); else hub.Call(); } return 0; });
        if (!Win.RegisterHotKey(s.Handle, 1, 0x4003, 0x20)) Log.Write("Ctrl+Alt+Space belongs to another program"); if (!Win.RegisterHotKey(s.Handle, 2, 0x4003, 0x48)) Log.Write("Ctrl+Alt+H belongs to another program");
        if (!Win.RegisterHotKey(s.Handle, 3, 0x4003, 0x4C)) Log.Write("Ctrl+Alt+L belongs to another program");
        keep = s; SystemEvents.SessionSwitch += (_, e) => { hub.Locked(e.Reason is SessionSwitchReason.SessionLock or SessionSwitchReason.ConsoleDisconnect); if (e.Reason is SessionSwitchReason.SessionLock or SessionSwitchReason.ConsoleDisconnect) hub.EndLive("the computer was locked"); };
    }
    static HwndSource? keep;
    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    public static bool WithWindows { get { using var k = Registry.CurrentUser.OpenSubKey(RunKey); return k?.GetValue(App.Key) != null; } set { using var k = Registry.CurrentUser.CreateSubKey(RunKey); if (value) k.SetValue(App.Key, $"\"{Environment.ProcessPath}\" --quiet"); else k.DeleteValue(App.Key, false); } }
}

/// <summary>The window: on the left what to do now, on the right everything that can be said.</summary>
public sealed class MainWindow : Window
{
    readonly Hub hub; readonly TextBox find, task; readonly StackPanel list = new(); readonly CheckBox listen, view; readonly TextBlock status, better; readonly Border dot; readonly StackPanel setup = new() { Visibility = Visibility.Collapsed }; bool quiet;
    public MainWindow(Hub hub)
    {
        this.hub = hub; Title = App.Name; Width = 1040; Height = 760; MinWidth = 820; MinHeight = 600; Background = Look.White; FontFamily = Look.Font; WindowStartupLocation = WindowStartupLocation.CenterScreen; UseLayoutRounding = true; Icon = Look.Image(App.Icon);
        var g = root = new Grid(); g.ColumnDefinitions.Add(leftCol = new ColumnDefinition { Width = new GridLength(400) }); g.ColumnDefinitions.Add(new ColumnDefinition()); Content = g;
        var left = new StackPanel { Margin = new Thickness(32, 22, 32, 20) };
        left.Children.Add(new HaloRing(196) { HorizontalAlignment = HorizontalAlignment.Center });
        var h = Look.Text("What should I do?", 27, Look.Ink, true); h.TextAlignment = TextAlignment.Center; h.Margin = new Thickness(0, 0, 0, 4); left.Children.Add(h);
        var sub = Look.Text("Say “Halo” and what you want, or type it. I'll use your computer for you.", 14, Look.Soft); sub.TextAlignment = TextAlignment.Center; sub.Margin = new Thickness(0, 0, 0, 16); left.Children.Add(sub);
        task = Look.Box(Look.Ink, Look.Ink, "Type a task"); var send = Look.Button(new System.Windows.Shapes.Path { Data = Geometry.Parse("M8,15 V1 M2,7 L8,1 L14,7"), Stroke = Look.White, StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round }, Look.Ink, Look.White, 20, Go, "Do it"); send.Width = send.Height = 40; send.Padding = new Thickness(0);
        var row = new DockPanel(); DockPanel.SetDock(send, Dock.Right); row.Children.Add(send); row.Children.Add(Look.Hint(task, "Type a task", Look.Soft)); left.Children.Add(Card(row, new Thickness(18, 5, 5, 5), 25)); task.KeyDown += (_, e) => { if (e.Key == Key.Enter) Go(); };
        listen = Look.Switch(hub.Listening, "Listen for Halo", on => { if (!quiet) hub.Listen(on); });
        var ears = Look.Text("", 12.5, Look.Soft); var rows = new StackPanel(); rows.Children.Add(Row("Listen for “Halo”", null, listen, ears)); view = Look.Switch(hub.Sees, "Live view", on => { if (!quiet && on != hub.Sees) { Program.Eye(hub); Now_(); } }); rows.Children.Add(Row("Live view", "I see the window in front while we talk. Ctrl+Alt+L", view)); left.Children.Add(Card(rows, new Thickness(18, 10, 16, 10), 18));
        var more = new StackPanel();
        better = Look.Text("", 12.5, Look.Soft); var b = Look.Button("Get it", Look.White, Look.Ink, 14, () => _ = Sharp.Fetch(), "Get better hearing"); b.Tag = "better"; more.Children.Add(Row("Better hearing", null, b, better)); getIt = b;
        var bar = new Border { Background = Look.Blue, Height = 4, CornerRadius = new CornerRadius(2), HorizontalAlignment = HorizontalAlignment.Left, Width = 0, Margin = new Thickness(0, 6, 0, 0) }; var mic = Look.Text("", 12.5, Look.Soft); heard = Look.Text("", 12.5, Look.Soft); heard.MaxHeight = 54;
        var change = Look.Button("Change", Look.White, Look.Ink, 14, () => { var l = Ear.Mics(); if (l.Count == 0) { mic.Text = "Windows shows no microphone"; return; } int at = Store.D.Mic == null ? -1 : l.FindIndex(x => x.Id == Store.D.Mic); Store.D.Mic = at + 1 < l.Count ? l[at + 1].Id : null; Store.Save(); if (hub.Ears == null) hub.Listen(true); else hub.Ears.Change(); }, "Change microphone");
        more.Children.Add(Row("Microphone", null, change, mic)); more.Children.Add(bar); more.Children.Add(heard);
        var beat = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromMilliseconds(120) }; beat.Tick += (_, _) => { if (!root.IsVisible || WindowState == WindowState.Minimized) return; var e = hub.Ears; bar.Width = e == null ? 0 : Math.Min(300, 300 * Math.Sqrt(Math.Min(1, e.Level * 2.2))); var now = e == null ? "Off" : !e.Ready || e.Mic.Length == 0 ? "Starting" : (Store.D.Mic == null ? "Chosen by Windows: " : "Chosen by you: ") + e.Mic; if (mic.Text != now) mic.Text = now;
            bool bad = e == null || e.Trouble.Length > 0; var how = e == null ? "Off. I hear nothing until you turn this on" : e.Trouble.Length > 0 ? e.Trouble : !e.Ready || !e.Hears ? "Starting" : "Listening in every program. Speech stays on this computer."; if (ears.Text != how) { ears.Text = how; ears.Foreground = bad ? Look.Red : Look.Soft; } }; beat.Start();
        hub.Heard_ += (t, how) => Dispatcher.BeginInvoke(() => heard.Text = $"Heard “{t}”: {how}");
        more.Children.Add(Row("Lower other sound when I say Halo", null, Look.Switch(Store.D.Dip, "Lower other sound when I say Halo", on => { Store.D.Dip = on; Store.Save(); })));
        more.Children.Add(Row("Say answers aloud", null, Look.Switch(Store.D.Speak, "Say answers aloud", on => { Store.D.Speak = on; Store.Save(); })));
        more.Children.Add(Row("Start with Windows", null, Look.Switch(Program.WithWindows, "Start with Windows", on => Program.WithWindows = on)));
        left.Children.Add(Card(more, new Thickness(18, 6, 16, 6), 18));
        dot = new Border { Width = 9, Height = 9, CornerRadius = new CornerRadius(5), Margin = new Thickness(0, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center }; status = Look.Text("", 13, Look.Soft);
        var foot = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 14, 0, 0) }; foot.Children.Add(dot); foot.Children.Add(status); left.Children.Add(foot);
        setup.Margin = new Thickness(0, 10, 0, 0); setup.Children.Add(Look.Text("For anything beyond the list on the right, Halo uses Claude Code with your own plan. Open PowerShell, paste this line, press Enter, then type claude and sign in.", 13, Look.Soft)); var cp = Look.Button("Copy the line", Look.Ink, Look.White, 18, () => Clipboard.SetText("irm https://claude.ai/install.ps1 | iex")); cp.HorizontalAlignment = HorizontalAlignment.Left; cp.Margin = new Thickness(0, 8, 0, 0); setup.Children.Add(cp); left.Children.Add(setup);
        var log = Look.Button("Copy the log", Brushes.Transparent, Look.Soft, 14, () => { try { Clipboard.SetText(Log.Text); status.Text = "Copied. Paste it to Claude"; } catch (System.Runtime.InteropServices.COMException) { } }); log.HorizontalAlignment = HorizontalAlignment.Center; log.Margin = new Thickness(0, 4, 0, 0); left.Children.Add(log);
        g.Children.Add(new ScrollViewer { Content = left, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false });
        var right = new DockPanel { Background = Look.Field }; Grid.SetColumn(right, 1); g.Children.Add(right);
        var tabs = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(22, 24, 28, 0) }; DockPanel.SetDock(tabs, Dock.Top); say = Look.Button("What you can say", Brushes.Transparent, Look.Ink, 18, () => Tab(false)); mine = Look.Button("My routines", Brushes.Transparent, Look.Ink, 18, () => Tab(true)); rules = Look.Button("Rules", Brushes.Transparent, Look.Ink, 18, () => Rules()); bots = Look.Button("Bots", Brushes.Transparent, Look.Ink, 18, () => Program.Bots(null)); if (App.IsBot) tabs.Visibility = Visibility.Collapsed; tabs.Children.Add(say); /* Halo Pilot by itself has no bots. */ tabs.Children.Add(mine); tabs.Children.Add(rules); shops = Look.Button("Shops", Brushes.Transparent, Look.Ink, 18, Shops); tabs.Children.Add(shops); foreach (var t in new[] { say, bots, mine, rules, shops }) t.Padding = new Thickness(12, 8, 12, 8); logic = new LogicPanel(hub, list); shop = new ShopPanel(hub, list); right.Children.Add(tabs);
        var top = new StackPanel { Margin = new Thickness(28, 6, 28, 8) }; DockPanel.SetDock(top, Dock.Top); head = top; find = Look.Box(Look.Ink, Look.Ink, "Search commands"); find.TextChanged += (_, _) => Fill();
        top.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(20), Padding = new Thickness(16, 8, 16, 8), Margin = new Thickness(0, 10, 0, 0), Child = Look.Hint(find, $"Search {hub.Skills.All.Count} commands, such as brightness", Look.Soft) }); right.Children.Add(top);
        right.Children.Add(scroll = new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(28, 0, 28, 20), Focusable = false }); Tab(false); Now_(); Program.Mark();
        hub.Changed += () => Dispatcher.BeginInvoke(() => { Now_(); if (routines && !editing) Mine(); }); Sharp.Changed += () => Dispatcher.BeginInvoke(Now_); Closing += (_, e) => { if (!Program.Testing) { e.Cancel = true; Hide(); } }; Activated += (_, _) => Now_();
    }
    readonly Button getIt; readonly TextBlock heard;
    static Border Card(UIElement c, Thickness pad, double r) => new() { Background = Look.Field, CornerRadius = new CornerRadius(r), Padding = pad, Margin = new Thickness(0, 0, 0, 12), Child = c };
    static UIElement Row(string head, string? sub, FrameworkElement end, TextBlock? line = null) { var d = new DockPanel { Margin = new Thickness(0, 7, 0, 7) }; DockPanel.SetDock(end, Dock.Right); end.Margin = new Thickness(12, 0, 0, 0); d.Children.Add(end); var s = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; s.Children.Add(Look.Text(head, 14.5, Look.Ink, true)); if (sub != null) s.Children.Add(Look.Text(sub, 12.5, Look.Soft)); if (line != null) s.Children.Add(line); d.Children.Add(s); return d; }
    void Go() { var t = task.Text.Trim(); if (t.Length == 0) return; task.Clear(); Aside(); hub.Do(t, false); }
    void Now_()
    {
        quiet = true; listen.IsChecked = hub.Listening; view.IsChecked = hub.Sees; quiet = false; var c = Claude.Where() != null; dot.Background = c ? Look.Green : Look.Red; status.Text = c ? "Claude Code is ready" : "Claude Code is not set up"; setup.Visibility = c ? Visibility.Collapsed : Visibility.Visible;
        better.Text = Sharp.There ? "On. A large speech model hears names better" : Sharp.State.Length > 0 ? Sharp.State : "A large speech model, 488 MB, once"; getIt.Visibility = Sharp.There || Sharp.Loading ? Visibility.Collapsed : Visibility.Visible;
    }
    readonly Button say, bots, mine, rules, shops; readonly LogicPanel logic; readonly ShopPanel shop; /// <summary>Amazon, Walmart and Shopify.</summary>
    public void Shops() { routines = false; editing = false; Light(shops); head.Visibility = Visibility.Collapsed; shop.Fill(); scroll.ScrollToTop(); Now("shops"); }
    bool pasting; Routine? changing, tried; List<string> trial = new();
    /// <summary>The rule lists.</summary>
    public void Rules(string? name = null) { routines = false; editing = false; if (name != null) logic.Open(name); Light(rules); head.Visibility = Visibility.Collapsed; logic.Fill(); scroll.ScrollToTop(); Now("rules"); }
    public void Down(double by) => scroll.ScrollToVerticalOffset(by);
    public void Mark(int n) => ((TextBlock)bots.Content).Text = n == 0 ? "Bots" : $"Bots ({n})";
    void Light(Button b) { foreach (var x in new[] { say, bots, mine, rules, shops }) { x.Background = x == b ? Look.White : Brushes.Transparent; ((TextBlock)x.Content).Foreground = x == b ? Look.Ink : Look.Soft; } }
    /// <summary>What would happen, on the copies of the pages.</summary>
    public void Try(Routine r)
    {
        tried = r; open = null; trial = new(); var c = Copies.Load(r.Name) ?? new Copies(); if (c.Pages.Count == 0 && r.Steps.ToJsonString().Contains("\"at\"")) { trial.Add("I have no copies of the pages. They are made while you teach."); Mine(); return; }
        hub.Work("Trying it without doing anything", stop => { var o = Paper.Try(r, c, DateTime.Now, q => hub.Question(q, CancellationToken.None), f => new RealWorld(hub, r, stop).Rows(f), (of, get, with) => new RealWorld(hub, r, stop).Shop(of, get, with)); Dispatcher.Invoke(() => { trial = o.Lines.Append((o.Good ? "It ends: " : "It got stuck: ") + o.End).ToList(); Mine(); }); return o.Good ? "It would work. Nothing was really done." : "It got stuck in the trial. Look at the last line."; });
    } readonly StackPanel head; readonly ScrollViewer scroll; bool routines, editing; Routine? open; Routine? sure;
    /// <summary>Out of the way, so that the work can be seen.</summary>
    public void Aside() { if (App.IsBot) { if (Program.Team is { IsVisible: true } t) t.WindowState = WindowState.Minimized; } else if (IsVisible) WindowState = WindowState.Minimized; }
    readonly Grid root; readonly ColumnDefinition leftCol; /// <summary>In Halo Bot, what this window holds is shown inside that one, one part at a time.</summary>
    public event Action<string>? Part; public Grid Lend() { Content = null; return root; } void Now(string part) { leftCol.Width = App.IsBot ? new GridLength(part == "pilot" ? 372 : 0) : new GridLength(400); Part?.Invoke(part); }
    public void Tab(bool r, Routine? show = null)
    {
        routines = r; editing = false; sure = null; if (show != null) open = show; pasting = false; changing = null; Light(r ? mine : say);
        head.Visibility = r ? Visibility.Collapsed : Visibility.Visible; if (r) Mine(); else Fill(); scroll.ScrollToTop(); Now(r ? "routines" : "pilot");
    }
    /// <summary>What Halo has learned.</summary>
    void Mine()
    {
        list.Children.Clear(); var teach = Look.Button("Teach a new routine", Look.Ink, Look.White, 20, () => hub.Teach("")); teach.HorizontalAlignment = HorizontalAlignment.Left; teach.Margin = new Thickness(0, 14, 0, 6); teach.IsEnabled = !hub.Busy; var top_ = new WrapPanel(); top_.Children.Add(teach); var pa = Look.Button("Paste from Power Automate", Look.White, Look.Ink, 20, () => { pasting = !pasting; editing = pasting; Mine(); }); pa.Margin = new Thickness(8, 14, 0, 6); top_.Children.Add(pa); var hb = Look.Button("Halo browser", Look.White, Look.Ink, 20, () => { var b = HaloBrowser.Get(hub); b.Forward(); if (b.Empty) b.Go("https://www.google.com"); }); hb.Margin = new Thickness(8, 14, 0, 6); top_.Children.Add(hb);
        var how = Look.Text("Show me a piece of work once. Claude works out the steps, that one time. From then on I do it by myself, on this computer, without Claude.", 14, Look.Soft); how.Margin = new Thickness(2, 12, 0, 0); list.Children.Add(how); list.Children.Add(top_); if (pasting) Paste(); var all = Routine.All.OrderBy(r => r == open ? 0 : 1).ThenBy(r => r.Name).ToList();
        if (all.Count == 0) { var e = Look.Text("Good ones to start with: a list of orders that you open one by one, a weekly report you send, a sheet you copy into a form.", 14, Look.Soft); e.Margin = new Thickness(2, 14, 0, 0); list.Children.Add(e); }
        foreach (var r in all)
        {
            var s = new StackPanel(); s.Children.Add(Look.Text(r.Name, 16.5, Look.Ink, true)); s.Children.Add(Look.Text(r.Sum, 13.5, Look.Soft)); var now = hub.Playing == r.Name;
            var line = now ? "Running now" : r.Ran == default ? "Not run yet" : $"{r.Ran:MMM d, h:mm tt}: {r.Last}"; var l = Look.Text(line, 13, now ? Look.Green : Look.Soft); l.Margin = new Thickness(0, 6, 0, 0); s.Children.Add(l);
            if (r.When.Length > 0) s.Children.Add(Look.Text($"By itself {r.When}. Next: {r.Due:dddd, MMM d, h:mm tt}", 13, Look.Blue)); if (r.Says.Count > 0) s.Children.Add(Look.Text("“Halo, " + r.Says[0] + "”", 13, Look.Blue));
            if (r.Allow.Count > 0) s.Children.Add(Look.Text("Does without asking: " + string.Join(", ", r.Allow.Select(a => a[(a.IndexOf(':') + 1)..])), 13, Look.Soft));
            var row = new WrapPanel { Margin = new Thickness(0, 10, 0, 0) }; void Add(string t, Brush b, Brush f, Action a) { var x = Look.Button(t, b, f, 16, a, t + " " + r.Name); x.Margin = new Thickness(0, 0, 8, 4); row.Children.Add(x); }
            if (now) Add("Stop", Look.Red, Look.White, hub.Stop); else Add("Run", Look.Blue, Look.White, () => hub.Play(r, false)); Add(open == r ? "Hide steps" : "Steps", Look.Field, Look.Ink, () => { open = open == r ? null : r; Mine(); });
            Add(r.Own ? "In Halo's browser" : "On your desktop", Look.Field, Look.Ink, () => { r.Own = !r.Own; r.Save(); Mine(); }); Add("Try without doing", Look.Field, Look.Ink, () => { if (tried == r) { tried = null; Mine(); } else Try(r); }); Add("Change", Look.Field, Look.Ink, () => { changing = changing == r ? null : r; editing = changing != null; Mine(); });
            Add(r.When.Length > 0 ? "Change time" : "Schedule", Look.Field, Look.Ink, () => Time(r, s)); if (!now) Add("For the phone", Look.Field, Look.Ink, () => { if (r.Bound() is { Length: > 0 } no) { hub.Finish(null, no, true, false); return; } var d = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Halo"); Directory.CreateDirectory(d); var f = Path.Combine(d, Shelf.Name(r.Name) + ".halo"); File.WriteAllText(f, r.Pack()); if (!Program.Testing) System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{f}\"")?.Dispose(); hub.Finish(null, "Saved. Send this file to your phone and open it with Halo.", false, false); }); if (r.Allow.Count > 0) Add("Ask me again", Look.Field, Look.Ink, () => { r.Allow.Clear(); r.Save(); Mine(); });
            if (!now) Add(sure == r ? "Really delete it" : "Delete", sure == r ? Look.Red : Look.Field, sure == r ? Look.White : Look.Red, () => { if (sure == r) { r.Delete(); sure = null; } else sure = r; Mine(); }); s.Children.Add(row);
            if (changing == r) { var w = Look.Box(Look.Ink, Look.Ink, "What should be different"); void Go() { var x = w.Text.Trim(); if (x.Length < 4) return; if (Claude.Where() == null) { hub.Finish(null, "For that I need Claude Code once.", true, false); return; } changing = null; editing = false; hub.Work("Changing it", stop => { Lesson.Change(r, x, hub, stop).Save(); Dispatcher.BeginInvoke(() => { open = r; Mine(); }); return "Changed. Look at its steps."; }); } w.KeyDown += (_, e) => { if (e.Key == Key.Enter) Go(); }; var b = Look.Button("Change it", Look.Ink, Look.White, 16, Go); var d = new DockPanel { Margin = new Thickness(0, 8, 0, 2) }; DockPanel.SetDock(b, Dock.Right); d.Children.Add(b); d.Children.Add(new Border { Background = Look.Field, CornerRadius = new CornerRadius(16), Padding = new Thickness(12, 7, 12, 7), Margin = new Thickness(0, 0, 8, 0), Child = Look.Hint(w, "Skip orders under 5 units", Look.Soft) }); s.Children.Add(d); }
            if (r.Notes.Count > 0) { s.Children.Add(Look.Text("For you to look at, from the last run:", 13, Look.Red, true)); foreach (var x in r.Notes.Take(12)) s.Children.Add(Look.Text(x, 13, Look.Ink)); if (r.Notes.Count > 12) s.Children.Add(Look.Text($"and {r.Notes.Count - 12} more", 13, Look.Soft)); }
            if (tried == r && trial.Count > 0) { var tb = new StackPanel(); tb.Children.Add(Look.Text("Tried on copies. Nothing was really done:", 13, Look.Green, true)); foreach (var x in trial.Take(150)) tb.Children.Add(Look.Text(x, 13, Look.Ink)); s.Children.Add(new Border { Background = Look.Field, CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 10, 14, 10), Margin = new Thickness(0, 8, 0, 0), Child = tb }); }
            if (open == r) { int n = 0; foreach (var t in Routine.Tell(r.Steps)) { int deep = (t.Length - t.TrimStart().Length) / 4; var x = Look.Text((++n) + ".  " + t.TrimStart(), 13.5, Look.Ink); x.Margin = new Thickness(deep * 22, n == 1 ? 8 : 3, 0, 0); s.Children.Add(x); } }
            list.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 14, 18, 12), Margin = new Thickness(0, 8, 0, 4), Child = s });
        }
    }
    void Paste()
    {
        var s = new StackPanel(); s.Children.Add(Look.Text("1. Open the flow in Power Automate for desktop.  2. Click a step, press Ctrl+A, then Ctrl+C.  3. Press “Paste and convert” here.", 13.5, Look.Soft)); var name = Look.Box(Look.Ink, Look.Ink, "Name of the routine"); s.Children.Add(new Border { Background = Look.Field, CornerRadius = new CornerRadius(16), Padding = new Thickness(12, 7, 12, 7), Margin = new Thickness(0, 10, 0, 8), Child = Look.Hint(name, "Name, such as Sam's Club POs", Look.Soft) }); var no = Look.Text("", 13, Look.Red);
        var b = Look.Button("Paste and convert", Look.Ink, Look.White, 16, () => { string t = ""; try { t = Clipboard.GetText(); } catch (System.Runtime.InteropServices.COMException) { } if (!PowerAutomate.Is(t)) { no.Text = "I find no Power Automate steps in what was copied."; return; } var n = name.Text.Trim(); if (n.Length == 0) { no.Text = "Give it a name first."; return; } pasting = false; editing = false; From(t, n); }); b.HorizontalAlignment = HorizontalAlignment.Left; s.Children.Add(b); s.Children.Add(no);
        list.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 14, 18, 14), Margin = new Thickness(0, 8, 0, 4), Child = s });
    }
    public void From(string text, string name) => hub.Work("Reading your flow", stop => { var r = Lesson.Paste(text, name, hub, stop); if (Routine.All.Any(x => x.Name == r.Name)) r.Name += " 2"; r.Own = r.Web; r.Save(); Dispatcher.BeginInvoke(() => Tab(true, r)); return $"Your flow is here now, with {Routine.Tell(r.Steps).Count} steps. Read them, then run it once while you watch."; });
    void Time(Routine r, StackPanel s)
    {
        if (editing) return; editing = true; var t = Look.Box(Look.Ink, Look.Ink, "When"); t.Text = r.When; var no = Look.Text("Leave it empty for never. The computer has to be on and unlocked.", 12.5, Look.Soft);
        void Save() { if (hub.Plan(r, t.Text)) { editing = false; Mine(); } else no.Text = "I don't understand that time. Try: every hour, every 3 days at 9, every weekday at 9:30 am"; }
        var b = Look.Button("Save", Look.Ink, Look.White, 16, Save); var d = new DockPanel { Margin = new Thickness(0, 8, 0, 2) }; DockPanel.SetDock(b, Dock.Right); d.Children.Add(b); d.Children.Add(new Border { Background = Look.Field, CornerRadius = new CornerRadius(16), Padding = new Thickness(12, 7, 12, 7), Margin = new Thickness(0, 0, 8, 0), Child = Look.Hint(t, "every monday at 9 am", Look.Soft) });
        t.KeyDown += (_, e) => { if (e.Key == Key.Enter) Save(); }; s.Children.Add(d); s.Children.Add(no); t.Focus();
    }
    public void Learn() { find.Focus(); }
    public void Search(string s) => find.Text = s;
    void Fill()
    {
        list.Children.Clear(); var q = Skills.Plain("x " + find.Text)[1..].Trim(); string group = "";
        foreach (var s in hub.Skills.All)
        {
            if (q.Length > 0 && !q.Split(' ').All(w => (s.Group + " " + s.Name + " " + string.Join(' ', s.Say) + " " + s.Keys).ToLowerInvariant().Contains(w))) continue;
            if (s.Group != group) { group = s.Group; var h = Look.Text(group, 14, Look.Soft, true); h.Margin = new Thickness(4, 16, 0, 6); list.Children.Add(h); }
            var d = new DockPanel(); if (s.Keys.Length > 0) { var k = Look.Text(s.Keys, 12.5, Look.Soft); k.MaxWidth = 210; k.TextAlignment = TextAlignment.Right; k.VerticalAlignment = VerticalAlignment.Center; k.Margin = new Thickness(12, 0, 0, 0); DockPanel.SetDock(k, Dock.Right); d.Children.Add(k); }
            var t = new StackPanel(); t.Children.Add(Look.Text(s.Name, 14.5, Look.Ink, true)); t.Children.Add(Look.Text("“" + s.Example + "”" + (s.Asks ? "  Asks first" : ""), 13, Look.Blue)); d.Children.Add(t);
            list.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(12), Padding = new Thickness(16, 9, 16, 9), Margin = new Thickness(0, 0, 0, 6), Child = d });
        }
        if (list.Children.Count == 0) list.Children.Add(Look.Text("No quick command for that. Just ask Halo: Claude can work out most things.", 14, Look.Soft));
    }
}
