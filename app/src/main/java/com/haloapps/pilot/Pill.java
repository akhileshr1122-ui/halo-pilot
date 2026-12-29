package com.haloapps.pilot;

import android.animation.ValueAnimator;
import android.graphics.PixelFormat;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;

/** What floats over other apps during a task: the capsule with the halo, the panel that asks, and the ring where it presses. Main thread only. */
final class Pill {
    /** `text`: the real text from the screen. `risky`: yes, change or no. Otherwise a question to answer in words. */
    record Sheet(String title, String where, String text, String yes, boolean risky) { }

    private static final int WIDE = 350, TALL = 96, SHADE = 22;
    private final PilotService s;
    private final WindowManager wm;
    private final Ui ui;
    private final FrameLayout room;
    private final LinearLayout capsule;
    private final HaloView halo;
    private final TextView title, more;
    private final Button stop;
    private final LinearLayout words;
    private boolean tiny;
    private final LayoutParams at;
    private ValueAnimator grow;
    private boolean shown, paused, over;
    /** Hands-free: no moving in and out, so nothing waits for it. */
    boolean calm;
    private Consumer<String> open;
    private View sheet, ring;
    private final Runnable away = this::hide, back = this::back;
    private final View eye;
    /** The capsule tells that the live view is on, and Stop ends that. */
    private boolean card;

    Pill(PilotService s) {
        this.s = s;
        ui = new Ui(s);
        wm = s.getSystemService(WindowManager.class);
        room = new FrameLayout(s);
        room.setClipChildren(false);
        capsule = ui.stack(false, Gravity.CENTER_VERTICAL);
        capsule.setBackground(ui.box(Ui.NIGHT, TALL / 2f));
        capsule.setClipToOutline(true);
        capsule.setElevation(ui.dp(7));
        halo = new HaloView(s);
        capsule.addView(halo, ui.at(TALL, TALL, 0, 0, 0, 0));
        words = ui.stack(true, Gravity.CENTER_VERTICAL);
        title = ui.text("", 16, 21, 600, Ui.WHITE);
        title.setMaxLines(2); title.setEllipsize(TextUtils.TruncateAt.END);
        more = ui.text("", 14, 19, 400, Ui.MIST);
        more.setSingleLine(); more.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(title);
        words.addView(more, ui.at(Ui.WRAP, Ui.WRAP, 0, 3, 0, 0));
        capsule.addView(words, ui.rest(Ui.WRAP));
        stop = ui.button("Stop", Ui.RED, Ui.WHITE, 26, () -> { if (card) s.endLive("by a tap"); else s.stop(); });
        capsule.addView(stop, ui.at(Ui.WRAP, 52, 8, 0, 22, 0));
        room.addView(capsule, new FrameLayout.LayoutParams(ui.dp(WIDE), ui.dp(TALL), Gravity.CENTER));
        // A red light, as on any camera that is on.
        eye = new View(s);
        android.graphics.drawable.GradientDrawable d = ui.box(Ui.RED, 7);
        d.setStroke(ui.dp(2), Ui.WHITE);
        eye.setBackground(d); eye.setElevation(ui.dp(9)); eye.setVisibility(View.GONE);
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(ui.dp(15), ui.dp(15), Gravity.TOP | Gravity.END);
        corner.setMargins(0, ui.dp(10), ui.dp(10), 0);
        room.addView(eye, corner);
        capsule.setOnClickListener(v -> { if (tiny && s.live() != null) card(); else if (over) s.dismiss(); else if (paused) s.go(); else s.touched(1); });
        capsule.setOnTouchListener((v, m) -> drag(m));
        room.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE || e.getActionMasked() == MotionEvent.ACTION_DOWN) { if (BuildConfig.DEBUG) android.util.Log.i("halo", "touch " + e.getActionMasked() + " device " + e.getDeviceId()); s.touched(e.getActionMasked() == MotionEvent.ACTION_DOWN ? 1 : e.getDeviceId()); } return false; });
        at = params(ui.dp(WIDE + 2 * SHADE), ui.dp(TALL + 2 * SHADE), LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCH_MODAL | LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
        at.setTitle("Halo Pilot");
        at.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
    }

    private static LayoutParams params(int w, int h, int flags) {
        return new LayoutParams(w, h, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags | LayoutParams.FLAG_HARDWARE_ACCELERATED | LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
    }

    private void show() {
        s.main.removeCallbacks(away); s.main.removeCallbacks(back);
        closeSheet();
        over = hears = card = false;
        boolean typing = false;
        for (AccessibilityWindowInfo w : s.getWindows()) typing |= w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD;
        // The buttons for the PIN are at the bottom too.
        typing |= s.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked();
        // And away from the place it is showing.
        typing |= low && ring != null;
        // The keyboard sits at the bottom, so the capsule moves up for it.
        at.x = 0;
        int gravity = (typing ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        android.graphics.Insets in = wm.getCurrentWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        int y = (typing ? in.top : in.bottom);
        boolean moved = gravity != at.gravity || y != at.y || at.x != 0 || tiny;
        if (tiny) size(false);
        at.gravity = gravity; at.y = y;
        if (!shown) { wm.addView(room, at); shown = true; } else if (moved) wm.updateViewLayout(room, at);
    }

    private void size(boolean small) {
        tiny = small;
        int s = ui.dp(small ? 60 : TALL);
        halo.getLayoutParams().width = halo.getLayoutParams().height = s;
        capsule.getLayoutParams().width = s; capsule.getLayoutParams().height = s;
        words.setVisibility(small ? View.GONE : View.VISIBLE);
        halo.slow = small;
        eye.setVisibility(small && this.s.live() != null ? View.VISIBLE : View.GONE);
        at.width = ui.dp(small ? 76 : WIDE + 2 * SHADE); at.height = ui.dp(small ? 76 : TALL + 2 * SHADE);
        capsule.requestLayout();
    }

    /** Still listening, but small and in the corner, so that the app under it can be used. A touch ends it. */
    void orb() {
        if (sheet != null || tiny) return;
        show();
        over = hears = true;
        stop.setVisibility(View.GONE);
        if (grow != null) grow.cancel();
        size(true);
        halo.mode(HaloView.Mode.LISTENING);
        halo.voice(0);
        at.gravity = Gravity.BOTTOM | Gravity.END;
        at.y += ui.dp(72);
        // With the live view it stays while the user works, so it goes where they put it, at first beside the middle.
        if (s.live() != null) { android.graphics.Rect all = wm.getCurrentWindowMetrics().getBounds(); at.x = Math.max(0, Math.min(all.width() - at.width, spotX)); at.y = Math.max(0, Math.min(all.height() - at.height, spotY < 0 ? Math.round(all.height() * .36f) : spotY)); }
        wm.updateViewLayout(room, at);
        awake();
        Brain.log("orb" + (s.live() == null ? "" : " @ " + (wm.getCurrentWindowMetrics().getBounds().width() - at.x - at.width / 2) + " " + (wm.getCurrentWindowMetrics().getBounds().height() - at.y - at.height / 2)));
    }

    private int spotX, spotY = -1;
    private float fromX, fromY;
    private int wasX, wasY;
    private boolean drags;
    /** The small halo can be put anywhere. */
    private boolean drag(MotionEvent e) {
        if (!tiny || s.live() == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> { fromX = e.getRawX(); fromY = e.getRawY(); wasX = at.x; wasY = at.y; drags = false; }
            case MotionEvent.ACTION_MOVE -> {
                float dx = e.getRawX() - fromX, dy = e.getRawY() - fromY;
                if (!drags && Math.hypot(dx, dy) < ui.dp(10)) return true;
                drags = true;
                android.graphics.Rect all = wm.getCurrentWindowMetrics().getBounds();
                at.x = spotX = Math.max(0, Math.min(all.width() - at.width, Math.round(wasX - dx)));
                at.y = spotY = Math.max(0, Math.min(all.height() - at.height, Math.round(wasY - dy)));
                wm.updateViewLayout(room, at);
            }
            case MotionEvent.ACTION_UP -> { if (drags) Brain.log("orb put at " + at.x + " " + at.y); else capsule.performClick(); }
            default -> { }
        }
        return true;
    }

    /** While it watches for something, the screen must not go dark. */
    void awake() { Live l = s.live(); if (tiny) bright(l != null && l.watches()); }

    /** After anything else, the small halo returns for as long as the live view is on. */
    private void back() { if (s.live() != null && !shown && sheet == null && open == null && !s.busy()) orb(); }
    private void card() {
        show();
        over = card = true; paused = false;
        say(HaloView.Mode.LISTENING, "I see your screen", "Just talk to me");
        wide(true);
        stop.setVisibility(View.VISIBLE);
        s.main.postDelayed(away, 6000);
    }
    void unlive() { eye.setVisibility(View.GONE); if (tiny || card) hide(); }

    /** A touch beside it: what only tells something goes away. */
    void outside() { if ((over || light) && !(tiny && s.live() != null)) hide(); }

    /** The screen stays on while a task runs, not while Halo only listens. */
    private void bright(boolean is) { int f = is ? at.flags | LayoutParams.FLAG_KEEP_SCREEN_ON : at.flags & ~LayoutParams.FLAG_KEEP_SCREEN_ON; if (f != at.flags) { at.flags = f; if (shown) wm.updateViewLayout(room, at); } }

    private void wide(boolean is) {
        bright(!over);
        int to = ui.dp(is ? WIDE : TALL), from = capsule.getLayoutParams().width;
        title.setAlpha(is ? 1 : 0); more.setAlpha(is ? 1 : 0);
        stop.setVisibility(is && !over ? View.VISIBLE : View.GONE);
        if (grow != null) grow.cancel();
        if (from == to) return;
        if (calm) { capsule.getLayoutParams().width = to; capsule.requestLayout(); return; }
        grow = ValueAnimator.ofInt(from, to);
        grow.setDuration(520);
        grow.setInterpolator(new OvershootInterpolator(1.1f));
        grow.addUpdateListener(a -> { capsule.getLayoutParams().width = Math.min((int) a.getAnimatedValue(), ui.dp(WIDE + SHADE)); capsule.requestLayout(); });
        grow.start();
    }

    private void say(HaloView.Mode m, String big, String small) { halo.mode(m); title.setText(big); more.setText(small); more.setVisibility(small.isEmpty() ? View.GONE : View.VISIBLE); }

    /** Before the first step there is nothing to tell, so only the halo shows. */
    void thinking(String line) { show(); paused = false; say(HaloView.Mode.THINKING, line == null || line.isEmpty() ? "Thinking" : line, "Touch to take over"); wide(line != null); }
    void working(String line) { show(); paused = false; say(HaloView.Mode.WORKING, line.isEmpty() ? "Working" : line, "Touch to take over"); wide(true); }
    void paused(String big, String small) { show(); paused = true; say(HaloView.Mode.PAUSED, big, small); wide(true); }

    private boolean hears;
    boolean hears() { return hears; }
    boolean asks() { return sheet != null || open != null; }
    /** What the user is saying, while they say it. */
    void hearing(String text, float loud) {
        if (!(shown && hears) || tiny) { Consumer<String> keep = sheet == null ? open : null; show(); open = keep; paused = false; }
        over = hears = true;
        say(HaloView.Mode.LISTENING, text, text.equals("Listening") || text.equals("Anything else?") ? "Say what you want" : "");
        halo.voice(loud);
        wide(true);
    }

    /** A small thing is done. */
    void brief(String text) { show(); paused = false; over = true; say(HaloView.Mode.DONE, text, ""); wide(true); s.main.postDelayed(away, 1400); }

    /** Answers the open question by voice: "" is yes, null is no. */
    void answer(String said) { Consumer<String> o = open; if (o != null) { closeSheet(); o.accept(said); } }

    void done(String text) {
        if (calm && aloud()) { glance(HaloView.Mode.DONE, text, "Done"); return; }
        if (text.length() > 46) { hide(); result("Done", text); return; }
        show(); paused = false; over = true; say(HaloView.Mode.DONE, text, ""); wide(true);
        s.main.postDelayed(away, 5000);
    }

    void failed(String text) { if (calm && aloud()) { glance(HaloView.Mode.PAUSED, text, "That did not work"); return; } hide(); result("I stopped here", text); }

    /** Hands-free it is said aloud, so nothing has to be read or closed. With "Speak answers" off, only the card can tell it. */
    private boolean aloud() { return WakeService.on != null && WakeService.on.speaks(); }
    private void glance(HaloView.Mode m, String text, String brief) {
        hide(); show(); over = true;
        say(m, text.length() > 46 ? brief : text, "");
        wide(true);
        Brain.log("glance: " + title.getText());
        s.main.postDelayed(away, 3000);
    }

    void hide() {
        s.main.removeCallbacks(away);
        closeSheet();
        paused = over = hears = false;
        if (shown) { wm.removeView(room); shown = false; if (grow != null) grow.cancel(); if (tiny) size(false); capsule.getLayoutParams().width = ui.dp(TALL); halo.mode(HaloView.Mode.IDLE); }
        card = false;
        if (s.live() != null) { s.main.removeCallbacks(back); s.main.postDelayed(back, 500); }
    }

    void through(boolean is) {
        int f = is ? at.flags | LayoutParams.FLAG_NOT_TOUCHABLE : at.flags & ~LayoutParams.FLAG_NOT_TOUCHABLE;
        if (f != at.flags) { at.flags = f; if (shown) wm.updateViewLayout(room, at); }
    }

    /** A ring where it presses. Touches go through it. */
    void point(int x, int y) { low = false; ring(x, y, false); }
    /** Shows the user a place, long enough to find it. */
    void show(int x, int y) { low = y > wm.getCurrentWindowMetrics().getBounds().height() * .6f; ring(x, y, false); View v = ring; long until = SHOWS; s.main.removeCallbacks(unring); unring = () -> { if (ring == v) { wm.removeView(v); ring = null; } }; s.main.postDelayed(unring, until); }
    private static final int SHOWS = 6000;
    private Runnable unring = () -> { };
    private boolean low;

    private int[] marked;
    /** The next question is about this place: the ring stays there, on top, until the user has answered. */
    void mark(int x, int y) { marked = new int[] {x, y}; }

    private void ring(int x, int y, boolean stays) {
        if (ring != null) wm.removeView(ring);
        int size = ui.dp(44);
        View v = new View(s);
        android.graphics.drawable.GradientDrawable g = ui.box(0x242347F5, 22);
        g.setStroke(ui.dp(5), Ui.BLUE);
        v.setBackground(g);
        LayoutParams p = params(size, size, LayoutParams.FLAG_NOT_FOCUSABLE | LayoutParams.FLAG_NOT_TOUCHABLE | LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        p.gravity = Gravity.TOP | Gravity.LEFT; p.x = x - size / 2; p.y = y - size / 2;
        p.setFitInsetsTypes(0);
        wm.addView(v, p);
        ring = v;
        if (stays) { Brain.log("ring stays at " + x + " " + y); return; }
        s.main.removeCallbacks(unring); unring = () -> { if (ring == v) { wm.removeView(v); ring = null; } };
        s.main.postDelayed(unring, 700);
    }

    private boolean light;
    private void closeSheet() {
        open = null;
        light = false;
        if (sheet == null) return;
        s.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(sheet.getWindowToken(), 0);
        wm.removeView(sheet);
        sheet = null;
        if (ring != null) { wm.removeView(ring); ring = null; }
    }

    /** Hands-free cards that only tell or ask something: the app beside them stays usable, and a touch there closes them. */
    private LinearLayout open(boolean typing) { return open(typing, false); }

    private LinearLayout open(boolean typing, boolean beside) {
        FrameLayout all = new FrameLayout(s);
        light = beside;
        if (beside) all.setOnTouchListener((v, e) -> { if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) s.touched(e.getDeviceId()); return false; });
        else { all.setBackgroundColor(0x61111318); all.setClickable(true); }
        LinearLayout card = ui.stack(true, Gravity.NO_GRAVITY);
        card.setBackground(ui.box(Ui.WHITE, 36));
        card.setClickable(true);
        card.setPadding(ui.dp(24), ui.dp(28), ui.dp(24), ui.dp(22));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP, Gravity.BOTTOM);
        p.setMargins(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        all.addView(card, p);
        all.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout()); v.setPadding(in.left, in.top, in.right, in.bottom); return WindowInsets.CONSUMED; });
        LayoutParams w = params(Ui.FILL, beside ? Ui.WRAP : Ui.FILL, typing ? 0 : LayoutParams.FLAG_NOT_FOCUSABLE | (beside ? LayoutParams.FLAG_NOT_TOUCH_MODAL | LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH : 0));
        if (beside) w.gravity = Gravity.BOTTOM;
        w.setFitInsetsTypes(0);
        w.layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        w.softInputMode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE | (typing ? LayoutParams.SOFT_INPUT_STATE_VISIBLE : 0);
        if (!beside) w.flags |= LayoutParams.FLAG_KEEP_SCREEN_ON;
        w.setTitle("Halo Pilot asks");
        wm.addView(all, w);
        sheet = all;
        return card;
    }

    /** Long text scrolls, so the buttons always stay on the screen. */
    private void body(LinearLayout card, String text, boolean field) {
        TextView t = ui.text(text, 18, 26, 400, Ui.INK);
        ScrollView v = new ScrollView(s) { @Override protected void onMeasure(int w, int h) { super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(ui.dp(260), View.MeasureSpec.AT_MOST)); } };
        if (field) { v.setBackground(ui.box(Ui.FIELD, 22)); t.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18)); }
        v.addView(t);
        card.addView(v, ui.at(Ui.FILL, Ui.WRAP, 0, field ? 22 : 10, 0, 0));
    }

    private void result(String head, String text) {
        LinearLayout card = open(false, calm);
        if (calm) {
            LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL);
            HaloView h = new HaloView(s);
            h.mode(HaloView.Mode.LISTENING);
            top.setClipChildren(false); card.setClipChildren(false); card.setClipToPadding(false);
            top.addView(h, ui.at(64, 64, -12, -8, 6, -8));
            top.addView(ui.text(head.equals("Done") ? text.length() > 120 ? "Here you go" : text : head, 19, 26, 600, Ui.INK), ui.rest(Ui.WRAP));
            card.addView(top);
            if (!head.equals("Done") || text.length() > 120) body(card, text, false);
            card.addView(ui.text(WakeService.on != null ? "Still listening. Touch anywhere to close." : "Touch anywhere to close.", 14, 20, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 14, 0, 0));
            return;
        }
        card.addView(ui.text(head, 26, 32, 600, Ui.INK));
        body(card, text, false);
        card.addView(ui.button("Close", Ui.FIELD, Ui.INK, 28, this::hide), ui.at(Ui.FILL, 56, 0, 22, 0, 0));
    }

    /** `out` gets "" for yes, null for no, or the user's words. */
    void ask(Sheet q, Consumer<String> out) {
        int[] at = marked;
        marked = null;
        hide();
        if (!q.risky()) { if (calm) spoken(q.title(), out); else write(q.title(), "Answer", out); return; }
        LinearLayout card = open(false);
        card.addView(ui.text(q.title(), 26, 32, 600, Ui.INK));
        card.addView(ui.text(q.where(), 15, 21, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 0));
        if (!q.text().isEmpty()) body(card, q.text(), true);
        Consumer<String> end = said -> { closeSheet(); out.accept(said); };
        card.addView(ui.button(q.yes(), Ui.BLUE, Ui.WHITE, 28, () -> end.accept("")), ui.at(Ui.FILL, 56, 0, 22, 0, 0));
        card.addView(ui.button("Change it", Ui.FIELD, Ui.INK, 28, () -> { closeSheet(); if (WakeService.on != null) { WakeService w = WakeService.on; w.answered(); if (calm) { spoken("What should I say instead?", out); w.ask("What should I say instead?", said -> { w.answered(); answer(said); }); return; } } write("What should change?", "OK", out); }), ui.at(Ui.FILL, 56, 0, 10, 0, 0));
        card.addView(ui.button(q.yes().equals("Send") ? "Don't send" : "No", Ui.WHITE, Ui.SOFT, 24, () -> end.accept(null)), ui.at(Ui.FILL, 48, 0, 10, 0, 0));
        if (at != null) ring(at[0], at[1], true);
        open = out;
    }

    /** A question that the user answers by speaking. Typing is there for when that is not possible. */
    private void spoken(String head, Consumer<String> out) {
        // It is said aloud, and the answer as well: nothing has to be read, and nothing covers the screen.
        if (aloud()) { show(); open = out; paused = over = false; say(HaloView.Mode.ASKING, head.length() > 40 ? "Your answer?" : head, "Just say it"); wide(true); Brain.log("asks in the capsule"); return; }
        LinearLayout card = open(false, true);
        open = out;
        LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL);
        HaloView h = new HaloView(s);
        h.mode(HaloView.Mode.ASKING);
        top.setClipChildren(false); card.setClipChildren(false); card.setClipToPadding(false);
        top.addView(h, ui.at(64, 64, -12, -8, 4, -8));
        top.addView(ui.text(head, 20, 26, 600, Ui.INK), ui.rest(Ui.WRAP));
        card.addView(top);
        card.addView(ui.text("Just say it", 15, 21, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button("Cancel", Ui.FIELD, Ui.INK, 26, () -> { closeSheet(); out.accept(null); }), ui.rest(52));
        LinearLayout.LayoutParams p = ui.rest(52);
        p.leftMargin = ui.dp(10);
        row.addView(ui.button("Type instead", Ui.FIELD, Ui.INK, 26, () -> { closeSheet(); if (WakeService.on != null) WakeService.on.answered(); write(head, "OK", out); }), p);
        card.addView(row, ui.at(Ui.FILL, Ui.WRAP, 0, 18, 0, 0));
    }

    private void write(String head, String yes, Consumer<String> out) {
        LinearLayout card = open(true);
        open = out;
        card.addView(ui.text(head, 22, 29, 600, Ui.INK));
        EditText e = new EditText(s);
        ui.look(e, "", 17, 24, 400, Ui.INK);
        e.setBackground(ui.box(Ui.FIELD, 22)); e.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16)); e.setMaxLines(5); e.setHint("Type here"); e.setHintTextColor(Ui.SOFT);
        card.addView(e, ui.at(Ui.FILL, Ui.WRAP, 0, 18, 0, 0));
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button("Cancel", Ui.FIELD, Ui.INK, 26, () -> { closeSheet(); out.accept(null); }), ui.rest(52));
        LinearLayout.LayoutParams p = ui.rest(52);
        p.leftMargin = ui.dp(10);
        row.addView(ui.button(yes, Ui.BLUE, Ui.WHITE, 26, () -> { String t = e.getText().toString().trim(); if (!t.isEmpty()) { closeSheet(); out.accept(t); } }), p);
        card.addView(row, ui.at(Ui.FILL, Ui.WRAP, 0, 18, 0, 0));
        e.requestFocus();
    }
}
