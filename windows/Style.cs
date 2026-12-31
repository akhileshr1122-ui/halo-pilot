using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using Path = System.Windows.Shapes.Path;

namespace HaloPilot;

/// <summary>The look: white, black, one blue. The same as on the phone.</summary>
public static class Look
{
    static Brush B(uint c) { var b = new SolidColorBrush(Color.FromArgb((byte)(c >> 24), (byte)(c >> 16), (byte)(c >> 8), (byte)c)); b.Freeze(); return b; }
    static Brush P(uint pilot, uint bot) => B(App.IsBot ? bot : pilot);
    public static readonly Brush Ink = P(0xFF111318, 0xFFF1F3F8), Soft = P(0xFF5B606C, 0xFFA3ABBC), Field = P(0xFFF3F4F7, 0xFF10131B), Line = P(0xFFE6E8ED, 0xFF2B3242), Blue = P(0xFF2347F5, 0xFF8FA8FF), Red = P(0xFFC62F2F, 0xFFFF8A80), Green = P(0xFF1E7F51, 0xFF6FD7A4), White = P(0xFFFFFFFF, 0xFF1A1F2A);
    /// <summary>The same in both: for the ring, which is always on black.</summary>
    public static readonly Brush Night = B(0xFF07080D), Mist = B(0xFFB4BAC8), Dusk = B(0xFF1D2029), Go = B(0xFF2347F5), Alarm = B(0xFFC62F2F);
    public static readonly FontFamily Font = new("Segoe UI Variable Text, Segoe UI"), Big = new("Segoe UI Variable Display, Segoe UI");
    static readonly System.Runtime.CompilerServices.ConditionalWeakTable<ScrollViewer, double[]> going = new();
    /// <summary>A touchpad sends many small movements, and Windows' own scrolling takes each of them for a whole turn of the wheel. Here each one moves the page as far as it says.</summary>
    public static void Scrolling() => EventManager.RegisterClassHandler(typeof(ScrollViewer), UIElement.MouseWheelEvent, new System.Windows.Input.MouseWheelEventHandler((o, e) =>
    {
        if (e.Handled || o is not ScrollViewer s || s.CanContentScroll || s.ScrollableHeight <= 0) return; if (!going.TryGetValue(s, out var at)) { going.Add(s, at = new[] { double.NaN }); var mine = at; s.ScrollChanged += (_, _) => mine[0] = double.NaN; }
        int lines = SystemParameters.WheelScrollLines; double turn = lines < 0 ? s.ViewportHeight * .9 : Math.Min(lines * 24, s.ViewportHeight), to = Math.Clamp((double.IsNaN(at[0]) ? s.VerticalOffset : at[0]) - e.Delta / 120.0 * turn, 0, s.ScrollableHeight); at[0] = to; s.ScrollToVerticalOffset(to); e.Handled = true;
    }));
    public static TextBlock Text(string s, double size, Brush c, bool bold = false, bool wrap = true) => new() { Text = s, FontSize = size, Foreground = c, FontFamily = size > 20 ? Big : Font, FontWeight = bold ? FontWeights.SemiBold : FontWeights.Normal, TextWrapping = wrap ? TextWrapping.Wrap : TextWrapping.NoWrap, TextTrimming = wrap ? TextTrimming.None : TextTrimming.CharacterEllipsis, LineHeight = size * 1.4, LineStackingStrategy = LineStackingStrategy.BlockLineHeight };
    public static ImageSource Image(string name) { var i = new BitmapImage(); i.BeginInit(); i.UriSource = new Uri("pack://application:,,,/assets/" + name); i.CacheOption = BitmapCacheOption.OnLoad; i.EndInit(); i.Freeze(); return i; }

    /// <summary>A flat, round button that shows where the keyboard is.</summary>
    public static Button Button(object content, Brush back, Brush front, double radius, Action does, string? name = null)
    {
        var t = new ControlTemplate(typeof(Button)); var b = new FrameworkElementFactory(typeof(Border), "b"); b.SetValue(Border.CornerRadiusProperty, new CornerRadius(radius)); b.SetBinding(Border.BackgroundProperty, new System.Windows.Data.Binding("Background") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent }); b.SetBinding(Border.PaddingProperty, new System.Windows.Data.Binding("Padding") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
        b.SetValue(Border.BorderThicknessProperty, new Thickness(2)); b.SetValue(Border.BorderBrushProperty, Brushes.Transparent);
        var p = new FrameworkElementFactory(typeof(ContentPresenter)); p.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Center); p.SetValue(FrameworkElement.VerticalAlignmentProperty, VerticalAlignment.Center); b.AppendChild(p); t.VisualTree = b;
        var over = new Trigger { Property = UIElement.IsMouseOverProperty, Value = true }; over.Setters.Add(new Setter(UIElement.OpacityProperty, .86, "b")); t.Triggers.Add(over);
        var focus = new Trigger { Property = UIElement.IsKeyboardFocusedProperty, Value = true }; focus.Setters.Add(new Setter(Border.BorderBrushProperty, Blue, "b")); t.Triggers.Add(focus);
        var x = new Button { Content = content is string s ? Text(s, 14, front, true, false) : content, Background = back, Template = t, Padding = new Thickness(16, 8, 16, 8), Cursor = Cursors.Hand, FocusVisualStyle = null };
        System.Windows.Automation.AutomationProperties.SetName(x, name ?? content as string ?? ""); x.Click += (_, _) => does(); return x;
    }
    public static CheckBox Switch(bool is_, string name, Action<bool> set)
    {
        var t = new ControlTemplate(typeof(CheckBox)); var g = new FrameworkElementFactory(typeof(Grid));
        var track = new FrameworkElementFactory(typeof(Border), "t"); track.SetValue(FrameworkElement.WidthProperty, 44.0); track.SetValue(FrameworkElement.HeightProperty, 26.0); track.SetValue(Border.CornerRadiusProperty, new CornerRadius(13)); track.SetValue(Border.BackgroundProperty, P(0xFFC4C8D2, 0xFF3A4254)); track.SetValue(Border.BorderThicknessProperty, new Thickness(2)); track.SetValue(Border.BorderBrushProperty, Brushes.Transparent);
        var dot = new FrameworkElementFactory(typeof(Ellipse), "d"); dot.SetValue(FrameworkElement.WidthProperty, 18.0); dot.SetValue(FrameworkElement.HeightProperty, 18.0); dot.SetValue(Shape.FillProperty, Brushes.White); dot.SetValue(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Left); dot.SetValue(FrameworkElement.MarginProperty, new Thickness(4, 0, 4, 0)); g.AppendChild(track); g.AppendChild(dot); t.VisualTree = g;
        var on = new Trigger { Property = ToggleButton.IsCheckedProperty, Value = true }; on.Setters.Add(new Setter(Border.BackgroundProperty, Go, "t")); on.Setters.Add(new Setter(FrameworkElement.HorizontalAlignmentProperty, HorizontalAlignment.Right, "d")); t.Triggers.Add(on);
        var focus = new Trigger { Property = UIElement.IsKeyboardFocusedProperty, Value = true }; focus.Setters.Add(new Setter(Border.BorderBrushProperty, Ink, "t")); t.Triggers.Add(focus);
        var c = new CheckBox { IsChecked = is_, Template = t, Cursor = Cursors.Hand, FocusVisualStyle = null, VerticalAlignment = VerticalAlignment.Center };
        System.Windows.Automation.AutomationProperties.SetName(c, name); c.Checked += (_, _) => set(true); c.Unchecked += (_, _) => set(false); return c;
    }
    public static TextBox Box(Brush front, Brush caret, string name) { var t = new TextBox { Background = Brushes.Transparent, BorderThickness = new Thickness(0), Foreground = front, CaretBrush = caret, FontFamily = Font, FontSize = 15, VerticalContentAlignment = VerticalAlignment.Center, FocusVisualStyle = null }; System.Windows.Automation.AutomationProperties.SetName(t, name); return t; }
    /// <summary>A grey hint that goes away with the first letter.</summary>
    public static Grid Hint(TextBox t, string hint, Brush c) { var g = new Grid(); var h = Text(hint, t.FontSize, c, false, false); h.IsHitTestVisible = false; if (t.Text.Length > 0) h.Visibility = Visibility.Hidden; h.VerticalAlignment = VerticalAlignment.Center; h.Margin = new Thickness(3, 0, 0, 0); g.Children.Add(h); g.Children.Add(t); t.TextChanged += (_, _) => h.Visibility = t.Text.Length == 0 ? Visibility.Visible : Visibility.Hidden; return g; }
    public static bool Calm => !SystemParameters.ClientAreaAnimation || Program.Testing;
}

/// <summary>The black disc with its corona of light. The light turns slowly; it runs around while Halo thinks and swells with the user's voice.</summary>
public sealed class HaloRing : Grid
{
    readonly Image light = new() { RenderTransformOrigin = new Point(.5, .5), Stretch = Stretch.Uniform }; readonly RotateTransform turn = new(); readonly ScaleTransform size = new(1, 1); Mode mode = (Mode)(-1); readonly Path sign = new() { Stroke = Brushes.White, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round, Stretch = Stretch.Uniform, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    static readonly Dictionary<string, ImageSource> pictures = new(); readonly double w;
    public HaloRing(double w)
    {
        this.w = w; Width = Height = w; IsHitTestVisible = false; light.RenderTransform = new TransformGroup { Children = { size, turn } }; Children.Add(light); sign.Width = sign.Height = w * .13; sign.StrokeThickness = Math.Max(1.6, w * .012); Children.Add(sign); Set(Mode.Idle);
    }
    public void Set(Mode m)
    {
        if (m == mode) return; mode = m;
        var n = m switch { Mode.Listening => "listen", Mode.Thinking or Mode.Working => "think", Mode.Asking => "ask", _ => "idle" };
        if (!pictures.TryGetValue(n, out var p)) pictures[n] = p = Look.Image(n + ".png"); light.Source = p;
        turn.BeginAnimation(RotateTransform.AngleProperty, null); size.BeginAnimation(ScaleTransform.ScaleXProperty, null); size.BeginAnimation(ScaleTransform.ScaleYProperty, null);
        sign.Data = m == Mode.Done ? Geometry.Parse("M4,12 L10,18 L20,6") : m is Mode.Idle or Mode.Listening ? Geometry.Parse("M12,3 A3,3 0 0 0 9,6 V11 A3,3 0 0 0 15,11 V6 A3,3 0 0 0 12,3 M6,10 V11 A6,6 0 0 0 18,11 V10 M12,17 V21") : null;
        if (Look.Calm) return;
        // A ring that rests costs nothing.
        if (m is Mode.Idle or Mode.Done) return;
        var a = new DoubleAnimation(turn.Angle, turn.Angle + 360, TimeSpan.FromSeconds(m switch { Mode.Thinking => 1.6, Mode.Working => 3.2, _ => 14 })) { RepeatBehavior = RepeatBehavior.Forever }; Timeline.SetDesiredFrameRate(a, 30); turn.BeginAnimation(RotateTransform.AngleProperty, a);
    }
    public void Voice(float v) { if (mode != Mode.Listening || Look.Calm) return; var a = new DoubleAnimation(1 + v * .14, TimeSpan.FromMilliseconds(110)); size.BeginAnimation(ScaleTransform.ScaleXProperty, a); size.BeginAnimation(ScaleTransform.ScaleYProperty, a); }
}

/// <summary>A window that never takes the keyboard away from what the user is doing.</summary>
public class QuietWindow : Window
{
    protected nint Handle; readonly bool through;
    public QuietWindow(bool through = false) { this.through = through; WindowStyle = WindowStyle.None; AllowsTransparency = true; Background = Brushes.Transparent; Topmost = true; ShowInTaskbar = false; ShowActivated = false; ResizeMode = ResizeMode.NoResize; }
    protected override void OnSourceInitialized(EventArgs e) { base.OnSourceInitialized(e); Handle = new WindowInteropHelper(this).Handle; Keyboard(false); }
    protected void Keyboard(bool takes) { var x = Win.GetWindowLongPtr(Handle, -20) | 0x80; x = takes ? x & ~0x08000000 : x | 0x08000000; if (through) x |= 0x20; Win.SetWindowLongPtr(Handle, -20, (nint)x); }
}

/// <summary>The floating halo with its black capsule: what Halo hears, does, asks and says.</summary>
public sealed class OrbWindow : QuietWindow
{
    readonly Hub hub; readonly HaloRing ring = new(104); readonly Border card = new() { Background = Look.Night, CornerRadius = new CornerRadius(26), Padding = new Thickness(20, 14, 20, 14), MaxWidth = 400, Margin = new Thickness(0, 0, -10, 0), VerticalAlignment = VerticalAlignment.Center, Visibility = Visibility.Collapsed };
    readonly Ellipse eye = new() { Width = 15, Height = 15, Fill = Look.Alarm, Stroke = Brushes.White, StrokeThickness = 2, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 21, 21, 0), IsHitTestVisible = false, Visibility = Visibility.Collapsed };
    /// <summary>A red light, as on any camera that is on.</summary>
    public void Eye(bool on) { eye.Visibility = on ? Visibility.Visible : Visibility.Collapsed; if (on && !IsVisible) base.Show(); }
    readonly StackPanel inside = new(); readonly System.Windows.Threading.DispatcherTimer rest = new(); bool asking; Point from; bool moved;
    public OrbWindow(Hub hub)
    {
        this.hub = hub; Title = "Halo"; SizeToContent = SizeToContent.WidthAndHeight; FontFamily = Look.Font; UseLayoutRounding = true;
        var hit = new Border { Background = Brushes.Transparent, Child = new Grid { Children = { ring, eye } }, VerticalAlignment = VerticalAlignment.Center, Cursor = Cursors.Hand, ToolTip = "Click and speak. Right-click to type. Drag to move." };
        System.Windows.Automation.AutomationProperties.SetName(hit, "Halo"); card.Child = inside;
        var row = new DockPanel { LastChildFill = false }; DockPanel.SetDock(hit, Dock.Right); DockPanel.SetDock(card, Dock.Right); row.Children.Add(hit); row.Children.Add(card); Content = row;
        hit.MouseLeftButtonDown += (_, e) => { from = PointToScreen(e.GetPosition(this)); moved = false; hit.CaptureMouse(); };
        hit.MouseMove += (_, e) => { if (!hit.IsMouseCaptured) return; var p = PointToScreen(e.GetPosition(this)); if (!moved && (p - from).Length < 6) return; moved = true; var d = Dip(p - from); Left += d.X; Top += d.Y; from = p; };
        hit.MouseLeftButtonUp += (_, _) => { hit.ReleaseMouseCapture(); if (moved) { corner = new Point(Left + ActualWidth, Top + ActualHeight / 2); Store.D.X = corner.X; Store.D.Y = corner.Y; Store.Save(); } else if (!asking) hub.Call(); };
        hit.MouseRightButtonUp += (_, _) => Type();
        rest.Tick += (_, _) => Rest(); SizeChanged += (_, _) => Place();
        var a = SystemParameters.WorkArea; corner = Store.D.X > 0 && Store.D.X <= SystemParameters.VirtualScreenLeft + SystemParameters.VirtualScreenWidth && Store.D.Y < SystemParameters.VirtualScreenHeight ? new Point(Store.D.X, Store.D.Y) : new Point(a.Right - 6, a.Bottom - 62);
    }
    Point corner; Vector Dip(Vector v) { var m = PresentationSource.FromVisual(this)?.CompositionTarget.TransformFromDevice ?? Matrix.Identity; return m.Transform(v); }
    /// <summary>The ring stays where it is while the capsule grows.</summary>
    void Place() { Left = corner.X - ActualWidth; Top = Math.Min(corner.Y - ActualHeight / 2, SystemParameters.WorkArea.Bottom - ActualHeight); }

    void Say(string text, Brush c, double size = 15) { inside.Children.Clear(); inside.Children.Add(Look.Text(text, size, c, true)); card.Visibility = text.Length == 0 ? Visibility.Collapsed : Visibility.Visible; }
    public new void Show(Mode m, string text) { if (asking) return; rest.Stop(); if (!IsVisible) base.Show(); Opacity = 1; ring.Set(m); Say(text, Brushes.White); if (m == Mode.Listening) After(9); }
    void After(double s) { rest.Stop(); rest.Interval = TimeSpan.FromSeconds(s); rest.Start(); }
    public void Rest() { rest.Stop(); if (asking) return; ring.Set(Mode.Idle); card.Visibility = Visibility.Collapsed; Keyboard(false); if (!IsVisible) base.Show(); Opacity = 1; }
    public void End(string text, bool trouble) { if (asking) return; if (!IsVisible) base.Show(); Opacity = 1; ring.Set(trouble ? Mode.Idle : Mode.Done); Say(text, Brushes.White); After(trouble ? 9 : Math.Clamp(1.6 + text.Length / 16.0, 2.2, 14)); }
    public void Vanish() { Opacity = 0; }
    public void Voice(float v) => Dispatcher.BeginInvoke(() => ring.Voice(v));

    Button Big(string s, Brush back, Brush front, Action a) { var b = Look.Button(s, back, front, 18, a); b.Margin = new Thickness(0, 0, 8, 0); b.MinWidth = 92; return b; }
    TextBlock? note;
    /// <summary>The question before something that cannot be taken back.</summary>
    public void Ask(string risk, string ask, string detail, Action<bool> answer, Action? always = null)
    {
        asking = true; rest.Stop(); if (!IsVisible) base.Show(); Opacity = 1; ring.Set(Mode.Asking); inside.Children.Clear();
        inside.Children.Add(Look.Text(ask, 17, Brushes.White, true)); var d = Look.Text(detail, 13, Look.Mist); d.MaxHeight = 180; d.TextTrimming = TextTrimming.CharacterEllipsis; d.Margin = new Thickness(0, 4, 0, 12); inside.Children.Add(d);
        var r = new StackPanel { Orientation = Orientation.Horizontal }; r.Children.Add(Big(risk switch { Rules.Send => "Send", Rules.Pay => "Pay", Rules.Delete => "Delete", "" => "Go on", _ => "Allow" }, risk is Rules.Delete or Rules.Pay ? Look.Alarm : Look.Go, Brushes.White, () => answer(true))); if (always != null) r.Children.Add(Big("Always here", Look.Dusk, Brushes.White, always)); r.Children.Add(Big(risk == Rules.Send ? "Don't send" : risk == "" ? "Stop" : "No", Look.Dusk, Brushes.White, () => answer(false))); inside.Children.Add(r);
        note = Look.Text(risk == Rules.Send && hub.Listening ? "Or say yes or no" : "", 12, Look.Mist); note.Margin = new Thickness(0, 8, 0, 0); note.Visibility = note.Text.Length > 0 ? Visibility.Visible : Visibility.Collapsed; inside.Children.Add(note); card.Visibility = Visibility.Visible;
    }
    TextBlock? count;
    /// <summary>While Halo watches the user do something.</summary>
    public void Teach(Action done, Action cancel)
    {
        asking = true; rest.Stop(); if (!IsVisible) base.Show(); Opacity = 1; ring.Set(Mode.Listening); inside.Children.Clear();
        inside.Children.Add(Look.Text("I'm watching. Do it as always", 17, Brushes.White, true)); var d = Look.Text("For a list, do one or two and go back to the list. Say “Halo” and what matters, such as “Halo, only the new ones”.", 13, Look.Mist); d.Margin = new Thickness(0, 4, 0, 6); inside.Children.Add(d);
        count = Look.Text("Nothing yet", 13, Brushes.White, true); count.Margin = new Thickness(0, 0, 0, 12); inside.Children.Add(count);
        var r = new StackPanel { Orientation = Orientation.Horizontal }; r.Children.Add(Big("That's it", Look.Go, Brushes.White, done)); r.Children.Add(Big("Cancel", Look.Dusk, Brushes.White, cancel)); inside.Children.Add(r);
        note = Look.Text("Passwords are never kept", 12, Look.Mist); note.Margin = new Thickness(0, 8, 0, 0); inside.Children.Add(note); card.Visibility = Visibility.Visible; eye.Visibility = Visibility.Visible;
    }
    public void Steps(int n) { if (count != null) count.Text = n == 1 ? "1 step" : n + " steps"; }
    public void Note(string t) { if (note != null) { note.Text = t; note.Visibility = Visibility.Visible; } }
    public void Asked() { asking = false; count = null; if (!hub.Sees) eye.Visibility = Visibility.Collapsed; card.Visibility = Visibility.Collapsed; ring.Set(Mode.Idle); Keyboard(false); }

    void Writing(string head, string hint, Action<string> does, Action leave)
    {
        rest.Stop(); if (!IsVisible) base.Show(); Opacity = 1; Win.Front(); inside.Children.Clear(); if (head.Length > 0) { var h = Look.Text(head, 15, Brushes.White, true); h.Margin = new Thickness(0, 0, 0, 10); inside.Children.Add(h); }
        var t = Look.Box(Brushes.White, Brushes.White, hint); t.Width = 320; t.Height = 26; inside.Children.Add(Look.Hint(t, hint, Look.Mist)); card.Visibility = Visibility.Visible;
        t.KeyDown += (_, e) => { if (e.Key == Key.Enter && t.Text.Trim().Length > 0) { e.Handled = true; var x = t.Text.Trim(); Keyboard(false); card.Visibility = Visibility.Collapsed; Win.Raise(Win.Front()); does(x); } else if (e.Key == Key.Escape) { e.Handled = true; Win.Raise(Win.Front()); leave(); } };
        Keyboard(true); Activate(); Win.Raise(Handle); Dispatcher.BeginInvoke(() => t.Focus(), System.Windows.Threading.DispatcherPriority.Input);
    }
    public void Question(string text, Action<string> answer) { asking = true; ring.Set(Mode.Asking); Writing(text, hub.Listening ? "Say it or type it" : "Type your answer", answer, () => answer("")); }
    /// <summary>For typing instead of talking.</summary>
    public void Type() { if (asking) return; ring.Set(Mode.Listening); Writing("", "What should I do?", x => hub.Do(x, false), Rest); }
}

/// <summary>A ring drawn around something on the screen, with a few words: for showing the user where to click.</summary>
public sealed class RingWindow : QuietWindow
{
    static RingWindow? last;
    RingWindow() : base(true) { }
    public static void At(Rect box, string text)
    {
        last?.Close(); var w = last = new RingWindow { Title = "Halo shows", SizeToContent = SizeToContent.WidthAndHeight }; const double pad = 9;
        var m = PresentationSource.FromVisual(Hub.On!.Orb)?.CompositionTarget.TransformFromDevice ?? Matrix.Identity; var a = m.Transform(new Point(box.Left, box.Top)); var z = m.Transform(new Point(box.Right, box.Bottom));
        var ring = new Border { Width = z.X - a.X + pad * 2, Height = z.Y - a.Y + pad * 2, CornerRadius = new CornerRadius(12), BorderThickness = new Thickness(4), BorderBrush = new LinearGradientBrush(Color.FromRgb(0x23, 0x47, 0xF5), Color.FromRgb(0x2F, 0xD6, 0xE8), 45), HorizontalAlignment = HorizontalAlignment.Left };
        var s = new StackPanel(); bool above = z.Y > SystemParameters.WorkArea.Bottom - 90; var words = new Border { Background = Look.Night, CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 8, 14, 8), Margin = new Thickness(0, above ? 0 : 8, 0, above ? 8 : 0), MaxWidth = 340, HorizontalAlignment = HorizontalAlignment.Left, Child = Look.Text(text, 15, Brushes.White, true) };
        if (text.Length > 0 && above) s.Children.Add(words); s.Children.Add(ring); if (text.Length > 0 && !above) s.Children.Add(words); w.Content = s; w.Left = a.X - pad; w.Top = a.Y - pad; w.Show();
        if (text.Length > 0 && above) { w.UpdateLayout(); w.Top = a.Y - pad - words.ActualHeight - 8; }
        var t = new System.Windows.Threading.DispatcherTimer { Interval = TimeSpan.FromSeconds(text.Length > 0 ? 8 : .9) }; t.Tick += (_, _) => { t.Stop(); w.Close(); if (last == w) last = null; }; t.Start();
    }
}
