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
        using var one = new Mutex(true, "HaloPilot-one" + (Testing ? "-test" : ""), out var first);
        using var wake = new EventWaitHandle(false, EventResetMode.AutoReset, "HaloPilot-show" + (Testing ? "-test" : ""));
        if (!first) { wake.Set(); return 0; }
        AppDomain.CurrentDomain.UnhandledException += (_, e) => Log.Write("crash: " + e.ExceptionObject);
        var app = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
        app.DispatcherUnhandledException += (_, e) => { Log.Write("crash: " + e.Exception); e.Handled = !Testing; };
        app.Startup += (_, _) =>
        {
            Log.Write("Halo Pilot " + Version + ", " + Environment.OSVersion.VersionString);
            var hub = new Hub(app.Dispatcher); hub.Orb.Rest(); Keys(hub);
            tray = new System.Windows.Forms.NotifyIcon { Text = "Halo Pilot", Visible = true, Icon = new System.Drawing.Icon(Application.GetResourceStream(new Uri("pack://application:,,,/assets/halo.ico")).Stream) };
            tray.MouseClick += (_, e) => { if (e.Button == System.Windows.Forms.MouseButtons.Left) Open(false); };
            var m = new System.Windows.Forms.ContextMenuStrip(); m.Items.Add("Open Halo Pilot", null, (_, _) => Open(false)); var see = new System.Windows.Forms.ToolStripMenuItem("Live view", null, (_, _) => Eye(hub)); m.Items.Add(see); m.Opening += (_, _) => see.Checked = hub.Sees; m.Items.Add("What can I say?", null, (_, _) => Open(true)); m.Items.Add("Quit", null, (_, _) => Quit()); tray.ContextMenuStrip = m;
            new Thread(() => { while (wake.WaitOne()) app.Dispatcher.BeginInvoke(() => Open(false)); }) { IsBackground = true }.Start();
            if (!args.Contains("--quiet")) Open(false);
            if (Testing) new Thread(() => { int bad; try { bad = Test.Run(hub, app.Dispatcher); } catch (Exception e) { Test.Say("CRASH " + e); bad = 99; } Environment.Exit(bad > 0 ? 1 : 0); }) { IsBackground = true }.Start();
        };
        return app.Run();
    }
    public static void Quit() { if (tray != null) tray.Visible = false; Hub.On?.EndLive("Halo closes"); Claude.Cool(); if (Hub.On?.Listening == true) Hub.On.Ears!.Dispose(); Application.Current.Shutdown(); }
    public static void Open(bool learn) { Main_ ??= new MainWindow(Hub.On!); Main_.Show(); if (Main_.WindowState == WindowState.Minimized) Main_.WindowState = WindowState.Normal; Main_.Activate(); if (learn) Main_.Learn(); }

    /// <summary>Turns the live view on, or off.</summary>
    public static void Eye(Hub hub) { if (hub.Sees) { hub.EndLive("by a click"); return; } try { hub.GoLive(); } catch (Device.No e) { hub.Finish(null, e.Message, true, false); } }
    /// <summary>Ctrl+Alt+Space: type to Halo. Ctrl+Alt+H: talk to it. Ctrl+Alt+L: the live view.</summary>
    static void Keys(Hub hub)
    {
        var s = new HwndSource(new HwndSourceParameters("Halo keys") { ParentWindow = -3 });
        s.AddHook((nint _, int m, nint w, nint _, ref bool done) => { if (m == 0x312) { done = true; if (w == 1) hub.Orb.Type(); else if (w == 3) Eye(hub); else hub.Call(); } return 0; });
        if (!Win.RegisterHotKey(s.Handle, 1, 0x4003, 0x20)) Log.Write("Ctrl+Alt+Space belongs to another program"); if (!Win.RegisterHotKey(s.Handle, 2, 0x4003, 0x48)) Log.Write("Ctrl+Alt+H belongs to another program");
        if (!Win.RegisterHotKey(s.Handle, 3, 0x4003, 0x4C)) Log.Write("Ctrl+Alt+L belongs to another program");
        keep = s; SystemEvents.SessionSwitch += (_, e) => { if (e.Reason is SessionSwitchReason.SessionLock or SessionSwitchReason.ConsoleDisconnect) hub.EndLive("the computer was locked"); };
    }
    static HwndSource? keep;
    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    public static bool WithWindows { get { using var k = Registry.CurrentUser.OpenSubKey(RunKey); return k?.GetValue("HaloPilot") != null; } set { using var k = Registry.CurrentUser.CreateSubKey(RunKey); if (value) k.SetValue("HaloPilot", $"\"{Environment.ProcessPath}\" --quiet"); else k.DeleteValue("HaloPilot", false); } }
}

/// <summary>The window: on the left what to do now, on the right everything that can be said.</summary>
public sealed class MainWindow : Window
{
    readonly Hub hub; readonly TextBox find, task; readonly StackPanel list = new(); readonly CheckBox listen, view; readonly TextBlock status, better; readonly Border dot; readonly StackPanel setup = new() { Visibility = Visibility.Collapsed }; bool quiet;
    public MainWindow(Hub hub)
    {
        this.hub = hub; Title = "Halo Pilot"; Width = 1040; Height = 760; MinWidth = 820; MinHeight = 600; Background = Look.White; FontFamily = Look.Font; WindowStartupLocation = WindowStartupLocation.CenterScreen; UseLayoutRounding = true; Icon = Look.Image("halo.ico");
        var g = new Grid(); g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(400) }); g.ColumnDefinitions.Add(new ColumnDefinition()); Content = g;
        var left = new StackPanel { Margin = new Thickness(32, 22, 32, 20) };
        left.Children.Add(new HaloRing(196) { HorizontalAlignment = HorizontalAlignment.Center });
        var h = Look.Text("What should I do?", 27, Look.Ink, true); h.TextAlignment = TextAlignment.Center; h.Margin = new Thickness(0, 0, 0, 4); left.Children.Add(h);
        var sub = Look.Text("Say “Halo” and what you want, or type it. I'll use your computer for you.", 14, Look.Soft); sub.TextAlignment = TextAlignment.Center; sub.Margin = new Thickness(0, 0, 0, 16); left.Children.Add(sub);
        task = Look.Box(Look.Ink, Look.Ink, "Type a task"); var send = Look.Button(new System.Windows.Shapes.Path { Data = Geometry.Parse("M8,15 V1 M2,7 L8,1 L14,7"), Stroke = Look.White, StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round }, Look.Ink, Look.White, 20, Go, "Do it"); send.Width = send.Height = 40; send.Padding = new Thickness(0);
        var row = new DockPanel(); DockPanel.SetDock(send, Dock.Right); row.Children.Add(send); row.Children.Add(Look.Hint(task, "Type a task", Look.Soft)); left.Children.Add(Card(row, new Thickness(18, 5, 5, 5), 25)); task.KeyDown += (_, e) => { if (e.Key == Key.Enter) Go(); };
        listen = Look.Switch(hub.Listening, "Listen for Halo", on => { if (!quiet) hub.Listen(on); });
        var rows = new StackPanel(); rows.Children.Add(Row("Listen for “Halo”", "Stays on in every program. Speech stays on this computer.", listen)); view = Look.Switch(hub.Sees, "Live view", on => { if (!quiet && on != hub.Sees) { Program.Eye(hub); Now_(); } }); rows.Children.Add(Row("Live view", "I see the window in front while we talk. Ctrl+Alt+L", view)); left.Children.Add(Card(rows, new Thickness(18, 10, 16, 10), 18));
        var more = new StackPanel();
        better = Look.Text("", 12.5, Look.Soft); var b = Look.Button("Get it", Look.White, Look.Ink, 14, () => _ = Sharp.Fetch(), "Get better hearing"); b.Tag = "better"; more.Children.Add(Row("Better hearing", null, b, better)); getIt = b;
        more.Children.Add(Row("Lower other sound when I speak", null, Look.Switch(Store.D.Dip, "Lower other sound when I speak", on => { Store.D.Dip = on; Store.Save(); })));
        more.Children.Add(Row("Say answers aloud", null, Look.Switch(Store.D.Speak, "Say answers aloud", on => { Store.D.Speak = on; Store.Save(); })));
        more.Children.Add(Row("Start with Windows", null, Look.Switch(Program.WithWindows, "Start with Windows", on => Program.WithWindows = on)));
        left.Children.Add(Card(more, new Thickness(18, 6, 16, 6), 18));
        dot = new Border { Width = 9, Height = 9, CornerRadius = new CornerRadius(5), Margin = new Thickness(0, 0, 8, 0), VerticalAlignment = VerticalAlignment.Center }; status = Look.Text("", 13, Look.Soft);
        var foot = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 14, 0, 0) }; foot.Children.Add(dot); foot.Children.Add(status); left.Children.Add(foot);
        setup.Margin = new Thickness(0, 10, 0, 0); setup.Children.Add(Look.Text("For anything beyond the list on the right, Halo uses Claude Code with your own plan. Open PowerShell, paste this line, press Enter, then type claude and sign in.", 13, Look.Soft)); var cp = Look.Button("Copy the line", Look.Ink, Look.White, 18, () => Clipboard.SetText("irm https://claude.ai/install.ps1 | iex")); cp.HorizontalAlignment = HorizontalAlignment.Left; cp.Margin = new Thickness(0, 8, 0, 0); setup.Children.Add(cp); left.Children.Add(setup);
        var log = Look.Button("Copy the log", Brushes.Transparent, Look.Soft, 14, () => { try { Clipboard.SetText(Log.Text); status.Text = "Copied. Paste it to Claude"; } catch (System.Runtime.InteropServices.COMException) { } }); log.HorizontalAlignment = HorizontalAlignment.Center; log.Margin = new Thickness(0, 4, 0, 0); left.Children.Add(log);
        g.Children.Add(new ScrollViewer { Content = left, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Focusable = false });
        var right = new DockPanel { Background = Look.Field }; Grid.SetColumn(right, 1); g.Children.Add(right);
        var top = new StackPanel { Margin = new Thickness(28, 26, 28, 8) }; DockPanel.SetDock(top, Dock.Top); top.Children.Add(Look.Text("What you can say", 21, Look.Ink, true)); find = Look.Box(Look.Ink, Look.Ink, "Search commands"); find.TextChanged += (_, _) => Fill();
        top.Children.Add(new Border { Background = Look.White, CornerRadius = new CornerRadius(20), Padding = new Thickness(16, 8, 16, 8), Margin = new Thickness(0, 10, 0, 0), Child = Look.Hint(find, $"Search {hub.Skills.All.Count} commands, such as brightness", Look.Soft) }); right.Children.Add(top);
        right.Children.Add(new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, Padding = new Thickness(28, 0, 28, 20), Focusable = false }); Fill(); Now_();
        hub.Changed += () => Dispatcher.BeginInvoke(Now_); Sharp.Changed += () => Dispatcher.BeginInvoke(Now_); Closing += (_, e) => { if (!Program.Testing) { e.Cancel = true; Hide(); } }; Activated += (_, _) => Now_();
    }
    readonly Button getIt;
    static Border Card(UIElement c, Thickness pad, double r) => new() { Background = Look.Field, CornerRadius = new CornerRadius(r), Padding = pad, Margin = new Thickness(0, 0, 0, 12), Child = c };
    static UIElement Row(string head, string? sub, FrameworkElement end, TextBlock? line = null) { var d = new DockPanel { Margin = new Thickness(0, 7, 0, 7) }; DockPanel.SetDock(end, Dock.Right); end.Margin = new Thickness(12, 0, 0, 0); d.Children.Add(end); var s = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; s.Children.Add(Look.Text(head, 14.5, Look.Ink, true)); if (sub != null) s.Children.Add(Look.Text(sub, 12.5, Look.Soft)); if (line != null) s.Children.Add(line); d.Children.Add(s); return d; }
    void Go() { var t = task.Text.Trim(); if (t.Length == 0) return; task.Clear(); WindowState = WindowState.Minimized; hub.Do(t, false); }
    void Now_()
    {
        quiet = true; listen.IsChecked = hub.Listening; view.IsChecked = hub.Sees; quiet = false; var c = Claude.Where() != null; dot.Background = c ? Look.Green : Look.Red; status.Text = c ? "Claude Code is ready" : "Claude Code is not set up"; setup.Visibility = c ? Visibility.Collapsed : Visibility.Visible;
        better.Text = Sharp.There ? "On. A large speech model hears names better" : Sharp.State.Length > 0 ? Sharp.State : "A large speech model, 488 MB, once"; getIt.Visibility = Sharp.There || Sharp.Loading ? Visibility.Collapsed : Visibility.Visible;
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
