using System.Windows;
using System.Windows.Media;

namespace HaloPilot;

/// <summary>The face of a bot: a small ring of light with a movement of its own. It is quick while the bot works, and calm while it rests.</summary>
public sealed class HaloFace : FrameworkElement
{
    public static readonly string[] Shapes = { "Comet", "Petals", "Tide", "Twins", "Ripple", "Rays", "Ribbon", "Prism" };
    public static readonly (string Name, Color A, Color B)[] Tints = { ("Lagoon", C(0x35C7C0), C(0x4C8DFF)), ("Coral", C(0xFF7A66), C(0xFFC24B)), ("Violet", C(0x9B86FF), C(0xFF7AC8)), ("Lime", C(0xA7D94B), C(0x2FC79A)), ("Amber", C(0xFFB547), C(0xFF6B5E)), ("Rose", C(0xFF6FA8), C(0xA77BFF)), ("Sky", C(0x58A6FF), C(0x5BE0E6)), ("Mint", C(0x4BD69B), C(0xC7E85A)) };
    static Color C(int c) => Color.FromRgb((byte)(c >> 16), (byte)(c >> 8), (byte)c);
    public static Color Mix(Color a, Color b, double k) => Color.FromArgb((byte)(a.A + (b.A - a.A) * k), (byte)(a.R + (b.R - a.R) * k), (byte)(a.G + (b.G - a.G) * k), (byte)(a.B + (b.B - a.B) * k));
    static Color Fade(Color c, double k) => Color.FromArgb((byte)(255 * Math.Clamp(k, 0, 1)), c.R, c.G, c.B);
    static Brush Br(Color c) { var b = new SolidColorBrush(c); b.Freeze(); return b; }
    static Pen Pn(Color c, double w) { var p = new Pen(Br(c), w) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round, LineJoin = PenLineJoin.Round }; p.Freeze(); return p; }

    int shape, tint; double phase, speed = .5, want = .5; long last; int skip; Bot.Is mood; readonly bool still;
    public HaloFace(int shape, int tint, double size, bool still = false) { this.shape = shape; this.tint = tint; this.still = still; Width = Height = size; phase = shape * 1.7; IsHitTestVisible = false; IsVisibleChanged += (_, _) => Turn(IsVisible); Unloaded += (_, _) => Turn(false); Loaded += (_, _) => Turn(IsVisible); }
    public HaloFace(Bot b, double size) : this(b.Shape, b.Tint, size) => Mood(b.State);
    public void Mood(Bot.Is m) { mood = m; want = m switch { Bot.Is.Works => 2.4, Bot.Is.Needs => 1.3, Bot.Is.Waits => .8, _ => .45 }; if (Look.Calm) InvalidateVisual(); }
    public void Set(int shape, int tint) { this.shape = shape; this.tint = tint; InvalidateVisual(); }
    bool on; void Turn(bool to) { to &= !Look.Calm && !still; if (to == on) return; on = to; if (on) CompositionTarget.Rendering += Beat; else CompositionTarget.Rendering -= Beat; }
    void Beat(object? _, EventArgs e)
    {
        // Resting ones move slowly, and are drawn less often: that costs next to nothing.
        int every = mood == Bot.Is.Ready ? 4 : 2; if (++skip % every != 0) return; long now = Environment.TickCount64; double dt = last == 0 ? 0 : Math.Min(.2, (now - last) / 1000.0); last = now; if (Window.GetWindow(this) is { WindowState: WindowState.Minimized }) return; speed += (want - speed) * Math.Min(1, dt * 3); phase += dt * speed; InvalidateVisual();
    }
    protected override void OnRender(DrawingContext d) => Draw(d, shape, tint, phase, Math.Min(ActualWidth, ActualHeight), mood);

    /// <summary>One moment of it. `t` runs in seconds.</summary>
    public static void Draw(DrawingContext d, int shape, int tint, double t, double s, Bot.Is mood = Bot.Is.Ready)
    {
        if (s < 4) return; var (_, a, b) = Tints[((tint % Tints.Length) + Tints.Length) % Tints.Length]; double r = s * .4, w = s * .085; var m = new Point(s / 2, s / 2); Point At(double ang, double rad) => new(m.X + Math.Cos(ang) * rad, m.Y + Math.Sin(ang) * rad);
        // Asks for the user: it breathes.
        double breath = mood == Bot.Is.Needs ? 1 + .06 * Math.Sin(t * 4) : 1 + .025 * Math.Sin(t * 1.6); d.PushTransform(new ScaleTransform(breath, breath, m.X, m.Y));
        d.DrawEllipse(new RadialGradientBrush(Fade(a, .2), Fade(a, 0)), null, m, s * .5, s * .5);
        switch (((shape % 8) + 8) % 8)
        {
            case 0: // A comet that runs round its ring.
                d.DrawEllipse(null, Pn(Fade(a, .2), w * .5), m, r * .84, r * .84); for (int i = 26; i >= 0; i--) { double k = 1 - i / 26.0, an = t * 2.2 - i * .13; d.DrawEllipse(Br(Fade(Mix(b, a, k), .15 + .85 * k)), null, At(an, r * .84), w * (.25 + .75 * k), w * (.25 + .75 * k)); }
                d.DrawEllipse(Br(Mix(a, Colors.White, .75)), null, At(t * 2.2, r * .84), w * .6, w * .6); break;
            case 1: // Petals that open and close.
                for (int i = 0; i < 6; i++) { double open = .5 + .5 * Math.Sin(t * 1.5 + i * Math.PI / 3), an = i * 60 + t * 22; d.PushTransform(new RotateTransform(an, m.X, m.Y)); d.DrawEllipse(Br(Fade(i % 2 == 0 ? a : b, .62)), null, new Point(m.X + r * (.42 + .16 * open), m.Y), r * (.42 + .06 * open), r * .24); d.Pop(); } d.DrawEllipse(Br(Mix(a, Colors.White, .8)), null, m, r * .15, r * .15); break;
            case 2: // Two tides in one ring.
                for (int l = 0; l < 2; l++) { var g = new StreamGeometry(); using (var x = g.Open()) for (int i = 0; i <= 72; i++) { double an = i * Math.PI / 36, rr = r * (.8 + .13 * Math.Sin(an * (l == 0 ? 5 : 4) + t * (l == 0 ? 2 : -1.6)) + .05 * Math.Sin(an * 2 - t)); if (i == 0) x.BeginFigure(At(an, rr), false, true); else x.LineTo(At(an, rr), true, true); } g.Freeze(); d.DrawGeometry(null, Pn(l == 0 ? a : Fade(b, .75), w * (l == 0 ? .9 : .6)), g); } break;
            case 3: // Twins on crossed paths.
                for (int l = 0; l < 2; l++) { d.PushTransform(new RotateTransform(l == 0 ? 35 : -35, m.X, m.Y)); var c = l == 0 ? a : b; d.DrawEllipse(null, Pn(Fade(c, .28), w * .4), m, r, r * .45); for (int i = 9; i >= 0; i--) { double an = t * 2.4 + l * Math.PI - i * .11, k = 1 - i / 9.0; d.DrawEllipse(Br(Fade(c, .12 + .88 * k)), null, new Point(m.X + Math.Cos(an) * r, m.Y + Math.Sin(an) * r * .45), w * (.4 + .65 * k), w * (.4 + .65 * k)); } d.Pop(); } d.DrawEllipse(Br(Mix(a, Colors.White, .7)), null, m, w * .55, w * .55); break;
            case 4: // Rings that go out like on water.
                for (int i = 0; i < 3; i++) { double k = ((t * .45 + i / 3.0) % 1 + 1) % 1; d.DrawEllipse(null, Pn(Fade(Mix(a, b, k), Math.Sin(Math.PI * Math.Min(1, k * 1.05)) * .95), w * (1.1 - .6 * k)), m, r * (.22 + .8 * k), r * (.22 + .8 * k)); } d.DrawEllipse(Br(Mix(a, Colors.White, .35)), null, m, r * (.2 + .03 * Math.Sin(t * 3)), r * (.2 + .03 * Math.Sin(t * 3))); break;
            case 5: // Rays with a wave going round.
                for (int i = 0; i < 14; i++) { double an = i * Math.PI / 7 + t * .15, k = Math.Pow(.5 + .5 * Math.Cos(an * 2 - t * 2.6), 2); d.DrawLine(Pn(Fade(Mix(b, a, k), .4 + .6 * k), w * .72), At(an, r * .46), At(an, r * (.62 + .4 * k))); } break;
            case 6: // A ribbon that winds through itself.
                { Point P(double q) => new(m.X + r * .98 * Math.Sin(2 * q + t * .7), m.Y + r * .92 * Math.Cos(3 * q)); const int n = 90; for (int i = 0; i < n; i++) { double q = i * 2 * Math.PI / n, k = .5 + .5 * Math.Sin(q * 2 + t * 2.2); d.DrawLine(Pn(Mix(Mix(C(0x0E1118), b, .7), a, k), w * (.34 + .5 * k)), P(q), P(q + 2 * Math.PI / n)); } } break;
            default: // A crystal that turns against its shadow.
                for (int l = 0; l < 3; l++) { var g = new StreamGeometry(); int sides = 3 + l; double turn = t * (l % 2 == 0 ? .8 : -.6) + l * .5, rr = r * (.98 - l * .22); using (var x = g.Open()) for (int i = 0; i < sides; i++) { var p = At(turn + i * 2 * Math.PI / sides - Math.PI / 2, rr); if (i == 0) x.BeginFigure(p, true, true); else x.LineTo(p, true, true); } g.Freeze(); var c = Mix(a, b, l / 2.0); d.DrawGeometry(Br(Fade(c, .14)), Pn(Fade(c, 1 - l * .15), w * .62), g); } break;
        }
        d.Pop(); if (mood == Bot.Is.Needs) { var p = new Point(s * .86, s * .86); d.DrawEllipse(Br(C(0x0E1118)), null, p, s * .15, s * .15); d.DrawEllipse(Br(C(0xFFB547)), null, p, s * .1, s * .1); }
    }
    /// <summary>For the tests: all shapes at one moment, as a picture.</summary>
    public static BitmapFrameLike Sheet(double t, double size) { var v = new DrawingVisual(); using (var d = v.RenderOpen()) { d.DrawRectangle(Br(C(0x0E1118)), null, new Rect(0, 0, size * 8, size)); for (int i = 0; i < 8; i++) { d.PushTransform(new TranslateTransform(i * size + size * .1, size * .1)); Draw(d, i, i, t + i * 1.7, size * .8); d.Pop(); } } var b = new System.Windows.Media.Imaging.RenderTargetBitmap((int)(size * 8), (int)size, 96, 96, PixelFormats.Pbgra32); b.Render(v); return new BitmapFrameLike(b); }
    public sealed record BitmapFrameLike(System.Windows.Media.Imaging.RenderTargetBitmap Picture) { public void Save(string f) { var e = new System.Windows.Media.Imaging.PngBitmapEncoder(); e.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(Picture)); using var s = File.Create(f); e.Save(s); } }
}
