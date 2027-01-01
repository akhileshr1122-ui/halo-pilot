using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.Wpf;

namespace HaloPilot;

/// <summary>
/// Halo's own browser. Routines run in it while the user goes on working in other windows. It keeps its sign-ins to itself, apart from
/// Edge and Chrome, and each bot has its own. It has no tricks against sites: what asks for a person waits for the user.
/// </summary>
public sealed class HaloBrowser : Window
{
    static HaloBrowser? one; readonly Hub hub; readonly TabControlLite tabs; readonly TextBox address; readonly Grid pages = new(); readonly TextBlock note; static Task<CoreWebView2Environment>? env; bool quit; readonly Bot? bot; static readonly Dictionary<string, HaloBrowser> bots = new();
    public static string Downloads => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Halo", "Downloads");
    /// <summary>What the page tells while the user teaches.</summary>
    public Action<JsonObject>? Tells; public Action<string>? Got; volatile bool loading; public bool Loading => loading; string script = Program.Read("page.js");

    public static HaloBrowser Get(Hub hub) => Application.Current.Dispatcher.Invoke(() => { one ??= new HaloBrowser(hub); if (!one.IsVisible) { one.ShowActivated = false; one.Show(); } return one; });
    /// <summary>The browser of a bot: a window of its own that stays out of sight until the user wants to see it. It has its own sign-ins, so that each bot can work in another account of the same site.</summary>
    public static HaloBrowser For(Hub hub, Bot bot) => Application.Current.Dispatcher.Invoke(() => { if (!bots.TryGetValue(bot.Id, out var b)) { bots[bot.Id] = b = new HaloBrowser(hub, bot); b.Hidden(); b.Show(); } return b; });
    public static bool Has(Bot bot) => bots.ContainsKey(bot.Id);
    /// <summary>Windows moves a window that is too far out, and the more so the larger everything is shown. So where it is says nothing about whether it is out of sight.</summary>
    bool away; void Hidden() { away = true; ShowActivated = false; ShowInTaskbar = false; WindowState = WindowState.Normal; Left = -9_000; Top = 0; Width = 1180; Height = 820; }
    /// <summary>Back out of sight; the bot goes on in it.</summary>
    public void Away() => Dispatcher.Invoke(() => { if (bot != null) Hidden(); });
    /// <summary>Whether the user can see it now.</summary>
    public bool Shown => Dispatcher.Invoke(() => bot == null ? IsVisible : !away);
    public static void Drop(Bot bot) => Application.Current.Dispatcher.Invoke(() => { if (bots.Remove(bot.Id, out var b)) { foreach (var v in b.tabs.All.ToList()) b.Close(v); b.quit = true; b.Close(); } });
    static string Folder(string profile) => Path.Combine(Log.Home, "browser", "EBWebView", "WV2Profile_" + profile);
    /// <summary>The bot is gone: its sign-ins go too, unless another bot works with them.</summary>
    public static void Forget(Bot bot) => Application.Current?.Dispatcher.BeginInvoke(() =>
    {
        var web = bots.GetValueOrDefault(bot.Id)?.Now?.CoreWebView2; var over = new[] { bot.Profile, Regex.Replace(bot.Id, "[^0-9A-Za-z]", "") }.Distinct().Where(p => p.Length >= 4 && p != "shared" && !Bot.All.Any(b => b != bot && b.Profile == p)).ToList();
        try { if (web != null && over.Contains(web.Profile.ProfileName)) { over.Remove(web.Profile.ProfileName); web.Profile.Delete(); } } catch (Exception e) when (e is System.Runtime.InteropServices.COMException or InvalidOperationException or NotImplementedException) { Log.Write("browser: sign-ins not deleted: " + e.Message); }
        Drop(bot); foreach (var p in over) try { if (Directory.Exists(Folder(p))) Directory.Delete(Folder(p), true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { Log.Write("browser: sign-ins not deleted: " + e.Message); }
    });
    /// <summary>A picture of the page.</summary>
    public string? Shoot() => On<string?>(async () => { if (Now?.CoreWebView2 is not { } c) return null; using var m = new MemoryStream(); try { await c.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Jpeg, m).WaitAsync(TimeSpan.FromSeconds(10)); } catch (Exception e) when (e is TimeoutException or System.Runtime.InteropServices.COMException or InvalidOperationException) { return null; } return Convert.ToBase64String(m.ToArray()); });

    /// <summary>The window comes to the front, such as for signing in.</summary>
    public void Forward() => Dispatcher.Invoke(() => { if (bot != null && (away || !Near)) { away = false; WindowState = WindowState.Normal; var a = SystemParameters.WorkArea; Width = Math.Min(1180, a.Width - 40); Height = Math.Min(820, a.Height - 30); Left = a.Left + (a.Width - Width) / 2; Top = a.Top + (a.Height - Height) / 2; ShowInTaskbar = true; UpdateLayout(); Log.Write($"browser: {bot.Name} in view{(Near ? "" : ", but on no screen")}"); } if (WindowState == WindowState.Minimized) WindowState = WindowState.Normal; Activate(); Win.Raise(new System.Windows.Interop.WindowInteropHelper(this).Handle); });
    /// <summary>Whether any of it is on a screen.</summary>
    public bool Near => Dispatcher.Invoke(() => MonitorFromWindow(new System.Windows.Interop.WindowInteropHelper(this).Handle, 0) != 0); [System.Runtime.InteropServices.DllImport("user32.dll")] static extern nint MonitorFromWindow(nint h, uint how);
    /// <summary>For the tests: where Windows puts a parked window on a screen with 200%.</summary>
    internal void Shift(double left) => Dispatcher.Invoke(() => Left = left);
    public static void Leave() { foreach (var b in bots.Values) { b.quit = true; b.Close(); } bots.Clear(); if (one != null) { one.quit = true; one.Close(); one = null; } }

    HaloBrowser(Hub hub, Bot? bot = null)
    {
        this.hub = hub; this.bot = bot; Title = "Halo browser"; Width = Math.Min(1180, SystemParameters.WorkArea.Width - 40); Height = Math.Min(820, SystemParameters.WorkArea.Height - 30); Background = Look.White; FontFamily = Look.Font; Icon = Look.Image(App.Icon); WindowStartupLocation = bot == null ? WindowStartupLocation.CenterScreen : WindowStartupLocation.Manual; UseLayoutRounding = true;
        var d = new DockPanel(); Content = d; var top = new DockPanel { Margin = new Thickness(10, 8, 10, 8) }; DockPanel.SetDock(top, Dock.Top); d.Children.Add(top); tabs = new(); DockPanel.SetDock(tabs, Dock.Top); d.Children.Add(tabs);
        Button B(string s, string n, Action a) { var b = Look.Button(Look.Text(s, 15, Look.Ink, true, false), Look.Field, Look.Ink, 14, a, n); b.Padding = new Thickness(11, 5, 11, 5); b.Margin = new Thickness(0, 0, 6, 0); return b; }
        foreach (var (s, n, a) in new (string, string, Action)[] { ("←", "Back", () => Now?.CoreWebView2?.GoBack()), ("→", "Forward", () => Now?.CoreWebView2?.GoForward()), ("↻", "Load again", () => Now?.CoreWebView2?.Reload()) }) { var b = B(s, n, a); DockPanel.SetDock(b, Dock.Left); top.Children.Add(b); }
        var teach = bot == null ? Look.Button("Teach here", Look.Ink, Look.White, 14, () => hub.Teach("", true)) : Look.Button("Back to work", Look.Ink, Look.White, 14, () => { if (bot.Needs is { SignIn: true }) bot.Answer("yes"); Away(); }); teach.Padding = new Thickness(14, 5, 14, 5); teach.Margin = new Thickness(8, 0, 0, 0); DockPanel.SetDock(teach, Dock.Right); top.Children.Add(teach);
        address = Look.Box(Look.Ink, Look.Ink, "Address"); address.KeyDown += (_, e) => { if (e.Key == System.Windows.Input.Key.Enter) Go(address.Text); }; top.Children.Add(new Border { Background = Look.Field, CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 5, 12, 5), Child = Look.Hint(address, "Address or search", Look.Soft) });
        note = Look.Text("", 14, Look.Soft); note.Margin = new Thickness(40); pages.Children.Add(note); d.Children.Add(pages); Closing += (_, e) => { if (!quit) { e.Cancel = true; if (bot != null) Away(); else Hide(); } }; tabs.Picked += Show; tabs.Closed += v => { if (tabs.All.Count() == 1) Add(); Close(v); }; tabs.Wanted += () => Add();
        PreviewKeyDown += (_, e) => { if ((System.Windows.Input.Keyboard.Modifiers & System.Windows.Input.ModifierKeys.Control) == 0) return; if (e.Key == System.Windows.Input.Key.T) { e.Handled = true; Add(); } else if (e.Key == System.Windows.Input.Key.W && Now is { } n) { e.Handled = true; if (tabs.All.Count() == 1) Add(); Close(n); } else if (e.Key == System.Windows.Input.Key.L) { e.Handled = true; address.Focus(); address.SelectAll(); } };
    }
    /// <summary>One more tab, beside the others.</summary>
    public async void Add(string u = "") { try { await Tab(); if (u.Length > 0) Go(u); else { address.Text = ""; address.Focus(); } } catch (Player.Stuck e) { hub.Finish(null, e.Message, true, false); } }
    /// <summary>For a bot: opens an address in a tab of its own.</summary>
    public void Beside(string u) => On(async () => { var v = await Tab(); loading = true; v.CoreWebView2.Navigate(u); return 0; });
    /// <summary>All tabs: number, title and address, and which one is in front.</summary>
    public List<(int N, string Title, string At, bool Front)> Tabs => Dispatcher.Invoke(() => tabs.All.Select((v, i) => (i + 1, Eyes.Clean(v.CoreWebView2?.DocumentTitle, 60), v.CoreWebView2?.Source ?? "", v == Now)).ToList());
    public bool Pick(int n) => Dispatcher.Invoke(() => { var v = tabs.All.ElementAtOrDefault(n - 1); if (v == null) return false; tabs.Pick(v); return true; });
    public bool Shut(int n) => Dispatcher.Invoke(() => { var v = tabs.All.ElementAtOrDefault(n - 1); if (v == null || tabs.All.Count() < 2) return false; Close(v); return true; });
    /// <summary>The page did not come: no internet, or no such address.</summary>
    public bool Failed { get; private set; }
    WebView2? Now => tabs.Current; void Show(WebView2 v) { foreach (var x in tabs.All) x.Visibility = x == v ? Visibility.Visible : Visibility.Hidden; address.Text = v.CoreWebView2?.Source ?? ""; var its = bot == null ? "Halo browser" : $"{bot.Name}, Halo browser"; Title = (v.CoreWebView2?.DocumentTitle ?? "") is { Length: > 0 } t ? t + " - " + its : its; }
    void Close(WebView2 v) { pages.Children.Remove(v); tabs.Remove(v); v.Dispose(); if (tabs.Current is { } n) Show(n); }

    async Task<WebView2> Tab()
    {
        CoreWebView2Environment here; { Directory.CreateDirectory(Downloads); try { here = await (env ??= CoreWebView2Environment.CreateAsync(null, Path.Combine(Log.Home, "browser"), new CoreWebView2EnvironmentOptions("--disable-features=CalculateNativeWinOcclusion --disable-background-timer-throttling --disable-renderer-backgrounding"))); } catch (Exception e) when (e is WebView2RuntimeNotFoundException or System.Runtime.InteropServices.COMException) { env = null; note.Text = "This needs Microsoft Edge WebView2, which Windows 11 has. It can be installed from Microsoft."; throw new Player.Stuck("Halo's browser needs Microsoft Edge WebView2, and it is not on this computer."); } }
        var v = new WebView2(); pages.Children.Add(v); CoreWebView2ControllerOptions? own = null; if (bot != null && bot.Profile != "shared") { own = here.CreateCoreWebView2ControllerOptions(); own.ProfileName = bot.Profile; }
        if (own == null) await v.EnsureCoreWebView2Async(here); else await v.EnsureCoreWebView2Async(here, own); var c = v.CoreWebView2; c.Settings.AreDefaultScriptDialogsEnabled = false; c.Settings.IsPasswordAutosaveEnabled = false; c.Settings.IsGeneralAutofillEnabled = false; c.Settings.IsStatusBarEnabled = false; c.Profile.DefaultDownloadFolderPath = Downloads;
        await c.AddScriptToExecuteOnDocumentCreatedAsync("if (window === window.top) {\n" + script + "\nif (window.chrome && chrome.webview) document.addEventListener('DOMContentLoaded', function () { chrome.webview.postMessage({ what: 'hello' }); });\n}");
        c.NavigationStarting += (_, e) => { loading = true; var u = e.Uri; if (Uri.TryCreate(u, UriKind.Absolute, out var x) && (x.Scheme is not ("http" or "https" or "about" or "data" or "blob") || Rules.Never("", x.Host.Replace('.', ' ')))) { e.Cancel = true; loading = false; Log.Write("browser: not opened, " + x.Host); if (bot == null) hub.Finish(null, "That address is off limits for Halo.", true, false); else Says = "That address is off limits for Halo."; } };
        c.NavigationCompleted += (_, e) => { loading = false; if (v == Now) Failed = !e.IsSuccess && e.WebErrorStatus is CoreWebView2WebErrorStatus.HostNameNotResolved or CoreWebView2WebErrorStatus.Disconnected or CoreWebView2WebErrorStatus.CannotConnect or CoreWebView2WebErrorStatus.ServerUnreachable or CoreWebView2WebErrorStatus.Timeout or CoreWebView2WebErrorStatus.ConnectionReset or CoreWebView2WebErrorStatus.ConnectionAborted; if (v == Now) Show(v); if (Tells != null) Watch(v); }; c.DocumentTitleChanged += (_, _) => { tabs.Name_(v, c.DocumentTitle); if (v == Now) Show(v); }; c.SourceChanged += (_, _) => { if (v == Now) address.Text = c.Source; };
        // A page that opens another one gets a tab for it.
        c.NewWindowRequested += async (_, e) => { var wait = e.GetDeferral(); try { var n = await Tab(); e.NewWindow = n.CoreWebView2; e.Handled = true; } finally { wait.Complete(); } }; c.WindowCloseRequested += (_, _) => Close(v);
        c.DownloadStarting += (_, e) => { var f = e.ResultFilePath; var o = Path.Combine(Downloads, Path.GetFileName(f)); for (int i = 2; File.Exists(o); i++) o = Path.Combine(Downloads, $"{Path.GetFileNameWithoutExtension(f)} {i}{Path.GetExtension(f)}"); e.ResultFilePath = o; e.Handled = true; Log.Write("browser: downloads " + Path.GetFileName(o)); e.DownloadOperation.StateChanged += (_, _) => { if (e.DownloadOperation.State == CoreWebView2DownloadState.Completed) { Log.Write("browser: has " + Path.GetFileName(o)); Got?.Invoke(o); } }; };
        c.PermissionRequested += (_, e) => { e.State = CoreWebView2PermissionState.Deny; e.Handled = true; };
        c.ScriptDialogOpening += (_, e) => { var w = e.GetDeferral(); var text = Eyes.Clean(e.Message, 300); Log.Write($"browser: the page says ({e.Kind}): {text}"); if (e.Kind is CoreWebView2ScriptDialogKind.Alert or CoreWebView2ScriptDialogKind.Beforeunload) { e.Accept(); Says = text; w.Complete(); return; } if (e.Kind == CoreWebView2ScriptDialogKind.Confirm && Environment.TickCount64 < allowed && Rules.Same(text, risk) && !(bot is { Careful: false } && Rules.Grave(text))) { e.Accept(); w.Complete(); return; } Task.Run(() => bot != null ? bot.Page(Rules.Said(text), text) : hub.Approve(Rules.Said(text), "Say yes to the page?", text, CancellationToken.None)).ContinueWith(t => Dispatcher.Invoke(() => { if (t.Result == true && e.Kind == CoreWebView2ScriptDialogKind.Confirm) e.Accept(); w.Complete(); })); };
        c.WebMessageReceived += (_, e) => { try { if (Tells is { } tell && v == Now && JsonNode.Parse(e.WebMessageAsJson) is JsonObject o && o["what"]?.ToString() != "hello") tell(o); } catch (JsonException) { } };
        c.ProcessFailed += (_, e) => Log.Write("browser: " + e.ProcessFailedKind); tabs.Add(v); Show(v); note.Text = ""; return v;
    }
    /// <summary>What a page said in a small window of its own.</summary>
    public string Says = ""; long allowed; string risk = ""; /// <summary>The user has just said yes to this click: the page's own “Are you sure?” is the same question.</summary>
    public void Sure(string why) { risk = why; allowed = Environment.TickCount64 + 8000; }
    public async void Go(string u) { u = u.Trim(); if (u.Length == 0) return; if (!Regex.IsMatch(u, "^https?://", RegexOptions.IgnoreCase)) u = Regex.IsMatch(u, @"^[^\s/]+\.[a-z]{2,}(?:[/:?].*)?$|^localhost", RegexOptions.IgnoreCase) ? "https://" + u : "https://www.google.com/search?q=" + Uri.EscapeDataString(u); try { await Open(u); } catch (Player.Stuck e) { hub.Finish(null, e.Message, true, false); } }
    async Task Open(string u) { var v = Now ?? await Tab(); loading = true; v.CoreWebView2.Navigate(u); }
    T On<T>(Func<Task<T>> f) => Dispatcher.InvokeAsync(f).Task.Unwrap().GetAwaiter().GetResult();
    public void Web(string u) => On(async () => { await Open(u); return 0; });
    public JsonNode? Run(string js) => On(async () => { if (Now?.CoreWebView2 is not { } c) return null; var r = JsonNode.Parse(await c.ExecuteScriptAsync("(function(){try{" + "if(!window.__halo){" + script + "}" + js + "}catch(e){return {error:String(e.message||e)}}})()")); return r; });
    void Watch(WebView2 v) => _ = v.CoreWebView2.ExecuteScriptAsync("window.__halo && __halo.watch(function (m) { chrome.webview.postMessage(m); })");
    public void Teaching(Action<JsonObject>? tells) => Dispatcher.Invoke(() => { Tells = tells; if (tells != null && Now is { } v) Watch(v); });
    public void Give(int i, string file) => On(async () => { var c = Now!.CoreWebView2; var o = JsonNode.Parse(await c.CallDevToolsProtocolMethodAsync("Runtime.evaluate", $"{{\"expression\":\"window.__halo.list[{i}]\"}}")); await c.CallDevToolsProtocolMethodAsync("DOM.setFileInputFiles", new JsonObject { ["files"] = new JsonArray(file), ["objectId"] = o?["result"]?["objectId"]?.ToString() }.ToJsonString()); return 0; });
    /// <summary>A real click and real typing in the page, for the tests of teaching.</summary>
    public void Tap(int i) => On(async () => { var c = Now!.CoreWebView2; var p = JsonNode.Parse(await c.ExecuteScriptAsync($"(function(){{var e=__halo.list[{i}];e.scrollIntoView({{block:'center'}});var r=e.getBoundingClientRect();return {{x:r.left+r.width/2,y:r.top+r.height/2}}}})()"))!; foreach (var t in new[] { "mousePressed", "mouseReleased" }) await c.CallDevToolsProtocolMethodAsync("Input.dispatchMouseEvent", $"{{\"type\":\"{t}\",\"x\":{p["x"]},\"y\":{p["y"]},\"button\":\"left\",\"clickCount\":1}}"); return 0; });
    public void Keys_(string text) => On(async () => { await Now!.CoreWebView2.CallDevToolsProtocolMethodAsync("Input.insertText", new JsonObject { ["text"] = text }.ToJsonString()); return 0; });
    public string Name_ => Dispatcher.Invoke(() => Now?.CoreWebView2?.DocumentTitle ?? ""); public string At => Dispatcher.Invoke(() => Now?.CoreWebView2?.Source ?? ""); public bool Empty => Dispatcher.Invoke(() => Now == null);
    public static List<Thing> Things(JsonNode? page) => (page?["things"] as JsonArray)?.OfType<JsonObject>().Select(o => { double D(string k) => o[k]?.GetValue<double>() ?? 0; bool Is(string k) => o[k]?.GetValue<bool>() == true; string S(string k) => o[k]?.ToString() ?? ""; var name = Eyes.Clean(S("n"), 200); bool secret = Is("s") || Is("t") && Rules.Secret(name); return new Thing { Name = name, Kind = S("k"), Id = S("id"), Value = secret ? "" : Eyes.Clean(S("v"), 400), X = D("x"), Y = D("y"), W = D("w"), H = D("h"), Off = Is("o"), Enabled = !Is("d"), Secret = secret, Text = Is("t"), E = (int)D("i") }; }).ToList() ?? new();
}

/// <summary>A plain row of tabs.</summary>
public sealed class TabControlLite : WrapPanel
{
    readonly List<(WebView2 V, Border B, TextBlock T)> l = new(); public WebView2? Current { get; private set; } public event Action<WebView2>? Picked, Closed; public event Action? Wanted; readonly System.Windows.Controls.Button more; public void Pick(WebView2 v) { Set(v); Picked?.Invoke(v); } public IEnumerable<WebView2> All => l.Select(x => x.V);
    public TabControlLite() { Margin = new Thickness(10, 0, 10, 6); more = Look.Button(Look.Text("+", 16, Look.Ink, true, false), Look.Field, Look.Ink, 10, () => Wanted?.Invoke(), "New tab"); more.Padding = new Thickness(9, 0, 9, 1); more.ToolTip = "New tab (Ctrl+T)"; Children.Add(more); }
    public void Add(WebView2 v)
    {
        var t = Look.Text("New page", 12.5, Look.Ink, false, false); t.MaxWidth = 190; t.VerticalAlignment = VerticalAlignment.Center; var x = Look.Button(Look.Text("✕", 11, Look.Soft, true, false), Brushes.Transparent, Look.Soft, 8, () => Closed?.Invoke(v), "Close tab"); x.Padding = new Thickness(5, 0, 5, 0); var s = new StackPanel { Orientation = Orientation.Horizontal }; s.Children.Add(t); s.Children.Add(x);
        var b = new Border { CornerRadius = new CornerRadius(10), Padding = new Thickness(11, 3, 4, 3), Margin = new Thickness(0, 0, 6, 0), Child = s, Cursor = System.Windows.Input.Cursors.Hand }; b.MouseLeftButtonUp += (_, _) => { Set(v); Picked?.Invoke(v); }; l.Add((v, b, t)); Children.Insert(Children.Count - 1, b); Set(v);
    }
    void Set(WebView2 v) { Current = v; foreach (var x in l) x.B.Background = x.V == v ? Look.Line : Look.Field; }
    public void Name_(WebView2 v, string n) { foreach (var x in l) if (x.V == v) x.T.Text = n; }
    public void Remove(WebView2 v) { int i = l.FindIndex(x => x.V == v); if (i < 0) return; Children.Remove(l[i].B); l.RemoveAt(i); if (Current == v) Current = null; if (l.Count > 0) Set(l[Math.Min(i, l.Count - 1)].V); }
}

/// <summary>Halo's browser, for routines. The user's mouse and keyboard are not needed.</summary>
public class BrowserWorld : RealWorld, IWorld
{
    readonly HaloBrowser b; protected HaloBrowser Page => b; public BrowserWorld(Hub hub, Routine r, CancellationToken stop, HaloBrowser? own = null) : base(hub, r, stop) => b = own ?? HaloBrowser.Get(hub);
    protected override bool Own => true; public void Forward() => b.Forward(); public virtual void Sure(string why) => b.Sure(why); public override string App() => "halo"; public override string Place() => Eyes.Clean(b.Name_, 80);
    JsonNode Js(string s) { stop.ThrowIfCancellationRequested(); var r = b.Run(s); if (r is JsonObject o && o["error"] is { } e) throw new Player.Stuck(e.ToString() switch { "gone" => "It went away before I could use it.", "password" => "That is a password box.", var x => "The page did not take that: " + Eyes.Clean(x, 120) }); return r ?? ""; }
    public override List<Thing> See() { stop.ThrowIfCancellationRequested(); if (b.Empty) return new(); var at = b.At; if (Rules.Never("", b.Name_) || Uri.TryCreate(at, UriKind.Absolute, out var u) && Rules.Never("", u.Host.Replace('.', ' '))) throw new Player.Ends("That page is off limits for Halo. I stopped, and read nothing there."); try { return HaloBrowser.Things(Js("return __halo.see();")); } catch (Player.Stuck) { return new(); } }
    /// <summary>Until the page is there and keeps still.</summary>
    public override void Settle() { Wait(250); string was = ""; for (int i = 0; i < 60; i++) { var l = See(); var now = b.Loading ? "…" + i : l.Count + "|" + string.Join("|", l.Take(200).Select(t => t.Name)); if (now == was && !b.Loading) return; was = now; Wait(250); } }
    public override void Press(Thing t, string how) { trail = "clicked " + t.Name; Js($"return __halo.press({t.E}, '{how}');"); }
    public override bool Write(Thing t, string text, bool add) { trail = "typed in " + t.Name; var got = Js($"return __halo.write({t.E}, {JsonSerializer.Serialize(text)}, {(add ? "true" : "false")});").ToString(); string N(string s) => Regex.Replace(s, @"[\s,]+", ""); return N(got).Length > 0 == N(text).Length > 0; }
    public override bool Choose(Thing t, string option)
    {
        trail = "chose in " + t.Name; var g = Js($"return __halo.choose({t.E}, {JsonSerializer.Serialize(option)});").ToString(); if (g != "custom") return g == "ok";
        // A list that the page draws by itself: open it, then press the entry.
        Press(t, "left"); for (int i = 0; i < 20; i++) { Wait(250); var hit = See().Where(x => x.Name.Equals(option, StringComparison.OrdinalIgnoreCase) && x.Kind is "list item" or "menu item" or "text" or "button" && x.Name.Equals(option, StringComparison.OrdinalIgnoreCase)).ToList(); if (hit.Count > 0) { Press(hit[^1], "left"); return true; } } return false;
    }
    public override void Keys(string k) { foreach (var x in k.Split(',').Select(x => x.Trim())) { if (x is "alt+left" or "f5") { Js(x == "f5" ? "location.reload();return 1;" : "history.back();return 1;"); continue; } if (Js($"return __halo.key('{Regex.Replace(x, "[^a-z0-9+]", "")}');").ToString() != "ok") throw new Player.Stuck($"The keys {x} don't work in Halo's browser."); Wait(100); } }
    public override void Open(string app) => throw new Player.Stuck($"Halo's browser can't open {app}. Let this routine run on the desktop instead.");
    public override void Web(string url) { trail = "opened " + url; b.Web(url); for (int i = 0; i < 160 && b.Loading; i++) Wait(250); }
    /// <summary>The page did not come.</summary>
    public bool Failed => b.Failed;
    public override void Upload(Thing t, string file) { trail = "gave the file " + file; if (t.Kind != "file box") { var l = See().Where(x => x.Kind == "file box").ToList(); if (l.Count != 1) throw new Player.Stuck("I don't find the box for files."); t = l[0]; } b.Give((int)t.E!, file); Js($"var e=__halo.list[{t.E}];e.dispatchEvent(new Event('change',{{bubbles:true}}));return 1;"); }
    public override string Handle(string how, string file, string to) { if (how == "wait" && !file.Contains('\\') && !file.Contains('/')) file = Path.Combine(HaloBrowser.Downloads, file); return base.Handle(how, file, to); }
}
