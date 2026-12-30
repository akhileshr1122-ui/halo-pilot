using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace HaloPilot;

/// <summary>The bots: a list as in a messenger, the conversation with each, and its job, plans and memory.</summary>
public sealed class BotPanel
{
    enum View { List, New, Talk, About }
    readonly Hub hub; readonly StackPanel at; readonly Border foot; readonly ScrollViewer scroll; readonly TextBox write; View view = View.List; Bot? open; bool sure, all; string name = "", job = ""; public bool On { get; private set; }
    readonly StackPanel talk = new(); readonly StackPanel headRow = new();

    public BotPanel(Hub hub, StackPanel at, Border foot, ScrollViewer scroll)
    {
        this.hub = hub; this.at = at; this.foot = foot; this.scroll = scroll; write = Look.Box(Look.Ink, Look.Ink, "Message to the bot"); write.TextWrapping = TextWrapping.Wrap; write.AcceptsReturn = true; write.MaxHeight = 120;
        write.PreviewKeyDown += (_, e) => { if (e.Key == Key.Enter && (Keyboard.Modifiers & ModifierKeys.Shift) == 0) { e.Handled = true; Send(); } };
        var go = Look.Button(new System.Windows.Shapes.Path { Data = Geometry.Parse("M8,15 V1 M2,7 L8,1 L14,7"), Stroke = Look.White, StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round }, Look.Ink, Look.White, 20, Send, "Send to the bot"); go.Width = go.Height = 40; go.Padding = new Thickness(0); go.VerticalAlignment = VerticalAlignment.Bottom;
        var d = new DockPanel(); DockPanel.SetDock(go, Dock.Right); d.Children.Add(go); d.Children.Add(Look.Hint(write, "Message", Look.Soft)); foot.Child = d; foot.Background = Look.White; foot.CornerRadius = new CornerRadius(25); foot.Padding = new Thickness(18, 5, 5, 5); foot.Margin = new Thickness(28, 6, SystemParameters.WorkArea.Height < 900 ? 112 : 28, 18); foot.Visibility = Visibility.Collapsed;
        bool due = false; Bot.Changed += () => { lock (this) { if (due) return; due = true; } at.Dispatcher.BeginInvoke(async () => { await Task.Delay(120); lock (this) due = false; if (!On) return; if (view == View.List) Fill(); else if (view == View.Talk) Talk(false); }); };
    }
    static TextBlock T(string s, double size = 13.5, Brush? c = null, bool bold = false, double top = 0) { var t = Look.Text(s, size, c ?? Look.Soft, bold); t.Margin = new Thickness(0, top, 0, 0); return t; }
    static Button B(string s, Action a, Brush? back = null, Brush? ink = null, string? name = null) { var b = Look.Button(s, back ?? Look.White, ink ?? Look.Ink, 16, a, name ?? s); b.Margin = new Thickness(0, 0, 8, 6); b.Padding = new Thickness(14, 6, 14, 6); return b; }
    static Border Card(UIElement x) => new() { Background = Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(18, 14, 18, 14), Margin = new Thickness(0, 8, 0, 4), Child = x };
    static Border Field(TextBox t, string hint) { t.FontSize = 14.5; return new Border { Background = Look.Field, CornerRadius = new CornerRadius(12), Padding = new Thickness(12, 8, 12, 8), Margin = new Thickness(0, 4, 0, 0), Child = Look.Hint(t, hint, Look.Soft) }; }
    static WrapPanel Row(double top, params UIElement[] x) { var w = new WrapPanel { Margin = new Thickness(0, top, 0, 0) }; foreach (var e in x) w.Children.Add(e); return w; }

    static readonly Brush[] Faces = new uint[] { 0xFF2347F5, 0xFF0E7C86, 0xFF7A3FC2, 0xFFB4486B, 0xFF9A5B13, 0xFF2F6E3B }.Select(c => { var b = new SolidColorBrush(Color.FromRgb((byte)(c >> 16), (byte)(c >> 8), (byte)c)); b.Freeze(); return (Brush)b; }).ToArray();
    static Border Face(Bot b, double w) { var t = Look.Text(b.Name[..1].ToUpperInvariant(), w * .44, Look.White, true, false); t.HorizontalAlignment = HorizontalAlignment.Center; t.VerticalAlignment = VerticalAlignment.Center; return new Border { Width = w, Height = w, CornerRadius = new CornerRadius(w / 2), Background = Faces[b.Id.Sum(c => c) % Faces.Length], Child = t, VerticalAlignment = VerticalAlignment.Top }; }
    static (string Text, Brush Ink) Mood(Bot b) => b.State switch { Bot.Is.Needs => ("Needs you", Look.Red), Bot.Is.Works => ("Working", Look.Blue), Bot.Is.Waits => ("Waiting", Look.Soft), _ => b.Seen ? ("", Look.Soft) : ("New", Look.Green) };

    public bool Shows(Bot b) => On && view == View.Talk && open == b;
    public void Close() { On = false; foot.Visibility = Visibility.Collapsed; }
    /// <summary>The list, one bot, or the form for a new one.</summary>
    public void Open(Bot? b, bool fresh = false) { On = true; sure = false; if (fresh) { view = View.New; name = job = ""; } else if (b != null) { open = b; view = View.Talk; all = false; } else { open = null; view = View.List; } Fill(); }
    void Go(View v) { view = v; sure = false; Fill(); }
    void Send() { var t = write.Text.Trim(); if (t.Length == 0 || open == null) return; write.Clear(); open.Give(t); Talk(true); }

    public void Fill()
    {
        foot.Visibility = view == View.Talk ? Visibility.Visible : Visibility.Collapsed; at.Children.Clear();
        switch (view) { case View.New: Form(); scroll.ScrollToTop(); break; case View.Talk: at.Children.Add(headRow); at.Children.Add(talk); Talk(true); break; case View.About: About(); scroll.ScrollToTop(); break; default: List(); break; }
    }

    void List()
    {
        var l = Bot.All.OrderBy(b => b.State == Bot.Is.Needs ? 0 : b.State != Bot.Is.Ready ? 1 : 2).ThenByDescending(b => b.Lines.LastOrDefault()?.At ?? default).ToList();
        at.Children.Add(T("Coworkers with one job each. They work in browsers of their own while you do something else, remember what you tell them, and ask before they send, pay or delete.", 14, null, false, 12)); at.Children.Add(Row(12, B("New bot", () => { name = job = ""; Go(View.New); }, Look.Ink, Look.White)));
        foreach (var b in l)
        {
            var d = new DockPanel(); var f = Face(b, 42); f.Margin = new Thickness(0, 0, 14, 0); d.Children.Add(f); var (m, ink) = Mood(b); var last = b.Lines.LastOrDefault(); var side = new StackPanel { Margin = new Thickness(12, 2, 0, 0) }; DockPanel.SetDock(side, Dock.Right); if (m.Length > 0) side.Children.Add(Look.Text(m, 13, ink, true, false)); else if (last != null) side.Children.Add(Look.Text(When(last.At), 12.5, Look.Soft, false, false)); d.Children.Add(side);
            var s = new StackPanel(); s.Children.Add(Look.Text(b.Name, 15.5, Look.Ink, true)); var line = Look.Text(Eyes.Clean(b.State == Bot.Is.Needs ? b.Needs?.Ask ?? "" : b.State != Bot.Is.Ready ? b.Now : last == null ? b.Job : (last.Who == "you" ? "You: " : "") + (last.Who == "file" ? Path.GetFileName(last.Text) : last.Text), 130), 13.5, Look.Soft); line.MaxHeight = 38; line.TextTrimming = TextTrimming.CharacterEllipsis; s.Children.Add(line); if (b.Plans.Where(p => p.Due != default).OrderBy(p => p.Due).FirstOrDefault() is { } p) s.Children.Add(T($"Next: {p.Due:ddd h:mm tt}, {Eyes.Clean(p.What, 60)}", 12.5, Look.Blue)); d.Children.Add(s);
            var bt = Look.Button(d, Look.White, Look.Ink, 16, () => Open(b), "Open bot " + b.Name); bt.HorizontalContentAlignment = HorizontalAlignment.Stretch; bt.Padding = new Thickness(16, 13, 16, 13); bt.Margin = new Thickness(0, 6, 0, 2); d.Width = Math.Max(260, at.ActualWidth - 40); at.Children.Add(bt);
        }
        if (l.Count == 0) at.Children.Add(Card(T("No bots yet. Good first ones: a bot that watches your stock, one that tells you every morning which orders must ship, or one that makes the weekly report.", 14)));
        else at.Children.Add(T("By voice: “Halo, ask " + l[0].Name + " to …” or “Halo, what are my bots doing?” They work while this computer is on and awake.", 13, null, false, 14));
    }
    static string When(DateTime t) => t.Date == DateTime.Today ? t.ToString("h:mm tt") : t.Date > DateTime.Today.AddDays(-6) ? t.ToString("ddd") : t.ToString("d MMM");

    void Form()
    {
        at.Children.Add(Row(12, B("Back", () => Go(View.List)))); var s = new StackPanel(); var n = Look.Box(Look.Ink, Look.Ink, "Name of the bot"); n.Text = name; n.TextChanged += (_, _) => name = n.Text; var j = Look.Box(Look.Ink, Look.Ink, "Job of the bot"); j.Text = job; j.TextWrapping = TextWrapping.Wrap; j.AcceptsReturn = true; j.MinHeight = 96; j.VerticalContentAlignment = VerticalAlignment.Top; j.TextChanged += (_, _) => job = j.Text;
        s.Children.Add(T("New bot", 19, Look.Ink, true)); s.Children.Add(T("Begin with", 13, Look.Ink, true, 10)); var ideas = Row(6); foreach (var (a, b) in Bot.Ideas) ideas.Children.Add(B(a, () => { n.Text = a; j.Text = b; }, Look.Field, null, "Begin with " + a)); s.Children.Add(ideas);
        s.Children.Add(T("Name", 13, Look.Ink, true, 8)); s.Children.Add(Field(n, "Such as Stock")); s.Children.Add(T("Its job, in your words", 13, Look.Ink, true, 10)); s.Children.Add(Field(j, "What it looks after, where, and what you want to hear")); var no = T("", 13, Look.Red, true, 6);
        s.Children.Add(Row(12, B("Create", () => { if (name.Trim().Length == 0) { no.Text = "Please give it a name."; return; } if (job.Trim().Length < 5) { no.Text = "Please say what its job is."; return; } if (Rules.TooPrivate(job)) { no.Text = "Please leave passwords and numbers of cards or accounts out of it."; return; } Open(Bot.New(name, job)); write.Focus(); }, Look.Ink, Look.White, "Create the bot"))); s.Children.Add(no); at.Children.Add(Card(s));
    }

    string drawn = "";
    void Talk(bool down)
    {
        if (open is not { } b || !Bot.All.Contains(b)) { Go(View.List); return; } b.Seen = true; Program.Mark(); var l = b.Lines; var card = b.Needs; var print = $"{b.Id}|{l.Count}|{l.LastOrDefault()?.At.Ticks}|{b.State}|{b.Now}|{card?.GetHashCode()}|{all}|{b.Name}"; if (print == drawn && talk.Children.Count > 0 && !down) return; drawn = print; down |= scroll.VerticalOffset >= scroll.ScrollableHeight - 60;
        headRow.Children.Clear(); var h = new DockPanel { Margin = new Thickness(0, 12, 0, 4) }; var back = B("Back", () => { open = null; Go(View.List); }); h.Children.Add(back); var f = Face(b, 34); f.Margin = new Thickness(6, 0, 10, 0); h.Children.Add(f); var (m, ink) = Mood(b); var hs = new StackPanel { VerticalAlignment = VerticalAlignment.Center }; hs.Children.Add(Look.Text(b.Name, 17, Look.Ink, true, false)); hs.Children.Add(Look.Text(b.State == Bot.Is.Ready ? "Ready" : m, 12.5, b.State == Bot.Is.Ready ? Look.Soft : ink, true, false)); h.Children.Add(hs); headRow.Children.Add(h);
        var r = Row(4); if (b.State != Bot.Is.Ready) r.Children.Add(B("Stop", b.Stop, Look.White, Look.Red, "Stop the bot")); if (HaloBrowser.Has(b)) r.Children.Add(B("See its browser", () => HaloBrowser.For(hub, b).Forward())); r.Children.Add(B("Job, plans and memory", () => Go(View.About))); headRow.Children.Add(r);
        talk.Children.Clear(); int from = all ? 0 : Math.Max(0, l.Count - 80); if (from > 0) talk.Children.Add(Row(6, B("Show earlier", () => { all = true; Talk(false); })));
        DateTime day = default; for (int i = from; i < l.Count; i++)
        {
            var x = l[i]; if (x.At.Date != day) { day = x.At.Date; var t = T(day == DateTime.Today ? "Today" : day.ToString("dddd d MMMM"), 12.5, Look.Soft, true, 12); t.HorizontalAlignment = HorizontalAlignment.Center; talk.Children.Add(t); }
            // The steps of a piece of work in one place; only the last few while it is under way.
            if (x.Who == "step") { int e = i; while (e + 1 < l.Count && l[e + 1].Who == "step") e++; bool on = e == l.Count - 1 && b.State != Bot.Is.Ready; var part = l.GetRange(i, e - i + 1); var s = new StackPanel { Margin = new Thickness(4, 6, 0, 2) }; foreach (var y in on ? part.TakeLast(4) : part.TakeLast(part.Count > 4 ? 3 : 4)) s.Children.Add(T("·  " + y.Text, 13)); if (part.Count > s.Children.Count) s.Children.Insert(0, T($"{part.Count - s.Children.Count} steps before", 12.5)); talk.Children.Add(s); i = e; continue; }
            if (x.Who == "file") { var p = x.Text; talk.Children.Add(Row(6, B("Open " + Path.GetFileName(p), () => { try { if (File.Exists(p)) Hub.Shell(p); else hub.Finish(null, "That file is not there any more.", true, false); } catch (System.ComponentModel.Win32Exception) { hub.Finish(null, "No program here opens that file.", true, false); } }, Look.White, Look.Blue))); continue; }
            bool me = x.Who == "you"; var box = new TextBox { Text = x.Text, IsReadOnly = true, TextWrapping = TextWrapping.Wrap, BorderThickness = new Thickness(0), Background = Brushes.Transparent, Foreground = me ? Look.White : x.Bad ? Look.Red : Look.Ink, FontFamily = Look.Font, FontSize = 14.5, FocusVisualStyle = null }; System.Windows.Automation.AutomationProperties.SetName(box, (me ? "You" : b.Name) + " said"); var inner = new StackPanel(); if (x.Who is "plan" or "again" || x.Who.StartsWith('@')) inner.Children.Add(T(x.Who == "plan" ? "Planned" : x.Who == "again" ? "Goes on with" : "From " + x.Who[1..], 12.5, Look.Blue, true)); inner.Children.Add(box);
            talk.Children.Add(new Border { Background = me ? Look.Ink : Look.White, CornerRadius = new CornerRadius(16), Padding = new Thickness(13, 9, 13, 9), Margin = new Thickness(me ? 70 : 0, 6, me ? 0 : 40, 2), HorizontalAlignment = me ? HorizontalAlignment.Right : HorizontalAlignment.Left, Child = inner });
        }
        if (card != null) Asks(b, card); else if (b.State != Bot.Is.Ready && b.Now.Length > 0 && l.LastOrDefault() is not { Who: "step" }) talk.Children.Add(T("·  " + b.Now, 13, Look.Blue, false, 8));
        if (down) at.Dispatcher.BeginInvoke(() => { if (On && view == View.Talk) scroll.ScrollToEnd(); }, System.Windows.Threading.DispatcherPriority.Loaded);
    }
    void Asks(Bot b, Bot.Card c)
    {
        var s = new StackPanel(); s.Children.Add(T(c.Ask, 15.5, Look.Ink, true)); if (c.Detail.Length > 0) { var d = T(c.Detail, 13.5, Look.Soft, false, 5); d.MaxHeight = 220; s.Children.Add(d); }
        if (c.Words) s.Children.Add(T("Write your answer below.", 13, Look.Blue, true, 6));
        else if (c.SignIn) s.Children.Add(Row(12, B("Open its browser", () => HaloBrowser.For(hub, b).Forward(), Look.Ink, Look.White), B("I'm done", () => b.Answer("yes"), Look.Field), B("Not now", () => b.Answer("no"), Look.Field)));
        else { var r = Row(12, B(c.Risk switch { Rules.Pay => "Pay", Rules.Delete => "Delete", _ => "Allow once" }, () => b.Answer("yes"), c.Risk is Rules.Pay or Rules.Delete ? Look.Red : Look.Ink, Look.White, "Allow")); if (c.CanAlways) r.Children.Add(B("Always allow", () => b.Answer("always"), Look.Field)); r.Children.Add(B("No", () => b.Answer("no"), Look.Field)); if (HaloBrowser.Has(b)) r.Children.Add(B("See the page", () => HaloBrowser.For(hub, b).Forward(), Look.Field)); s.Children.Add(r); }
        var k = Card(s); k.BorderBrush = c.Risk is Rules.Pay or Rules.Delete ? Look.Red : Look.Blue; k.BorderThickness = new Thickness(2); talk.Children.Add(k);
    }

    void About()
    {
        var b = open!; at.Children.Add(Row(12, B("Back", () => Go(View.Talk)))); var s = new StackPanel(); var n = Look.Box(Look.Ink, Look.Ink, "Name of the bot"); n.Text = b.Name; var j = Look.Box(Look.Ink, Look.Ink, "Job of the bot"); j.Text = b.Job; j.TextWrapping = TextWrapping.Wrap; j.AcceptsReturn = true; j.VerticalContentAlignment = VerticalAlignment.Top; var ok = T("", 13, Look.Green, true, 6);
        s.Children.Add(T("Name", 13, Look.Ink, true)); s.Children.Add(Field(n, "Name")); s.Children.Add(T("Its job", 13, Look.Ink, true, 10)); s.Children.Add(Field(j, "Job")); s.Children.Add(Row(10, B("Save", () => { if (Rules.TooPrivate(j.Text)) { ok.Text = "Please leave passwords and numbers of cards or accounts out of it."; ok.Foreground = Look.Red; return; } b.Name = Bot.Free(n.Text, b); b.Job = j.Text.Trim(); b.Save(); n.Text = b.Name; ok.Foreground = Look.Green; ok.Text = "Saved"; }, Look.Ink, Look.White, "Save the bot"))); s.Children.Add(ok); at.Children.Add(Card(s));

        var p = new StackPanel(); p.Children.Add(T("What it does by itself", 15.5, Look.Ink, true)); foreach (var x in b.Plans.ToList()) p.Children.Add(Item($"{x.What}", $"{x.When}{(x.Due != default ? $", next {x.Due:dddd h:mm tt}" : "")}", () => { b.Plans.Remove(x); b.Save(); Go(View.About); }));
        var what = Look.Box(Look.Ink, Look.Ink, "What to do"); var when = Look.Box(Look.Ink, Look.Ink, "When to do it"); var no = T("", 13, Look.Red, true, 6); p.Children.Add(T("Add", 13, Look.Ink, true, 10)); p.Children.Add(Field(what, "What, such as: tell me which orders must ship today")); p.Children.Add(Field(when, "When, such as: every weekday at 8:30"));
        p.Children.Add(Row(10, B("Add it", () => { if (what.Text.Trim().Length == 0 || Times.Next(when.Text, DateTime.Now) is not { } due) { no.Text = what.Text.Trim().Length == 0 ? "Please say what to do." : "I don't understand that time. Try: every weekday at 8:30"; return; } b.Plans.Add(new Bot.Plan { What = what.Text.Trim(), When = when.Text.Trim(), Due = due }); b.Save(); Go(View.About); }, Look.Ink, Look.White, "Add the plan"))); p.Children.Add(no); p.Children.Add(T("This computer has to be on and awake then. What it missed is done as soon as Halo runs again.", 12.5)); at.Children.Add(Card(p));

        var k = new StackPanel(); k.Children.Add(T("What it remembers", 15.5, Look.Ink, true)); if (b.Knows.Count == 0) k.Children.Add(T("Nothing yet. It learns from what you tell it.")); foreach (var x in b.Knows.ToList()) k.Children.Add(Item(x, "", () => { b.Knows.Remove(x); b.Save(); Go(View.About); })); at.Children.Add(Card(k));
        if (b.Allow.Count > 0) { var a = new StackPanel(); a.Children.Add(T("What it may send without asking", 15.5, Look.Ink, true)); foreach (var x in b.Allow.ToList()) { var y = x[(x.IndexOf(':') + 1)..].Split('@', 2); a.Children.Add(Item($"“{y[0]}”", y.Length > 1 ? "on " + y[1] : "", () => { b.Allow.Remove(x); b.Save(); Go(View.About); })); } at.Children.Add(Card(a)); }
        at.Children.Add(Row(10, B(sure ? "Really delete it" : "Delete this bot", () => { if (!sure) { sure = true; Fill(); return; } var x = b; open = null; x.Delete(); HaloBrowser.Drop(x); Go(View.List); }, sure ? Look.Red : null, sure ? Look.White : Look.Red, "Delete the bot"))); if (sure) at.Children.Add(T("Its conversation, plans and memory go away. Files it made stay.", 13));
    }
    static UIElement Item(string text, string sub, Action gone) { var d = new DockPanel { Margin = new Thickness(0, 8, 0, 0) }; var x = Look.Button(Look.Text("✕", 13, Look.Soft, true, false), Brushes.Transparent, Look.Soft, 8, gone, "Remove " + text); x.Padding = new Thickness(8, 2, 8, 2); x.VerticalAlignment = VerticalAlignment.Top; DockPanel.SetDock(x, Dock.Right); d.Children.Add(x); var s = new StackPanel(); s.Children.Add(Look.Text(text, 14, Look.Ink)); if (sub.Length > 0) s.Children.Add(Look.Text(sub, 12.5, Look.Soft)); d.Children.Add(s); return d; }
}
