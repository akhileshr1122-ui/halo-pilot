package com.haloapps.pilot;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The window of a routine at work: its page, for signing in or watching, and its question below. */
public final class RunActivity extends Activity {
    private Ui ui; private FrameLayout room; private LinearLayout foot; private TextView head; private RunService.Question shown; private boolean visible, drawn, late;
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); ui = new Ui(this); LinearLayout all = ui.stack(true, Gravity.NO_GRAVITY); all.setBackgroundColor(Ui.WHITE); getWindow().setDecorFitsSystemWindows(false); all.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime()); v.setPadding(in.left, in.top, in.right, in.bottom); return WindowInsets.CONSUMED; });
        LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL); top.setPadding(ui.dp(20), ui.dp(10), ui.dp(12), ui.dp(10)); head = ui.text("", 16, 22, 600, Ui.INK); top.addView(head, ui.rest(Ui.WRAP)); top.addView(ui.button("Stop", Ui.FIELD, Ui.RED, 22, () -> { if (RunService.on != null) RunService.on.quit(); finish(); }), ui.at(Ui.WRAP, 44, 0, 0, 8, 0)); top.addView(ui.icon("Close", Ui.CROSS, Ui.FIELD, Ui.INK, this::finish), ui.at(44, 44, 0, 0, 0, 0)); all.addView(top);
        room = new FrameLayout(this); all.addView(room, new LinearLayout.LayoutParams(Ui.FILL, 0, 1)); foot = ui.stack(true, Gravity.NO_GRAVITY); foot.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(16)); all.addView(foot); setContentView(all);
    }
    @Override protected void onStart() { super.onStart(); visible = true; drawn = late = false; shown = null; foot.removeAllViews(); RunService s = RunService.on; if (s == null || s.web == null) { finish(); return; } s.changed = this::fresh; WebView w = s.here(this); room.addView(w, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL)); wake(w); fresh(); }
    /** A page that worked out of sight only draws again once it has been hidden and shown in its new window. */
    private void wake(WebView w) {
        w.setVisibility(android.view.View.INVISIBLE); w.onPause(); w.post(() -> { if (!visible || w.getParent() != room) return; w.onResume(); w.setVisibility(android.view.View.VISIBLE); w.requestFocus();
            w.dispatchWindowFocusChanged(true); redraw(w, 0); w.postDelayed(() -> { if (!visible || drawn) return; drawn = late = true; fresh(); }, 8000);
            w.postVisualStateCallback(1, new WebView.VisualStateCallback() { @Override public void onComplete(long id) { w.invalidate(); w.postDelayed(() -> { if (!visible) return; drawn = true; fresh(); }, 350); Brain.log("routine: page drawn, " + w.getWidth() + " by " + w.getHeight() + ", holds " + w.getContentHeight() + ", at " + w.getScrollX() + " " + w.getScrollY()); } }); });
    }
    @Override protected void onStop() { super.onStop(); visible = false; RunService s = RunService.on; if (s != null) { s.changed = () -> { }; s.away(); } }
    /**
     * What a page drew out of sight reaches a new window one picture late: white, or even the page before. Nobody may say yes to that,
     * so while the window is open something unseen changes on the page again and again, and each time the newest picture comes through.
     */
    private void redraw(WebView w, int n) {
        if (!visible || w.getParent() != room) return;
        w.evaluateJavascript("(function(){var d=document.createElement('div');d.style.cssText='position:fixed;inset:0;background:rgba(0,0,0,.004);z-index:2147483647;pointer-events:none';document.documentElement.appendChild(d);setTimeout(function(){d.remove()},90)})()", null);
        w.invalidate(); w.postDelayed(w::invalidate, 60); w.postDelayed(w::invalidate, 160); w.postDelayed(() -> redraw(w, n + 1), n < 16 ? 200 : 700);
    }
    private void answer(String a) { RunService s = RunService.on; if (s != null) s.answer(a); finish(); }
    private void fresh() {
        RunService s = RunService.on; if (s == null) { if (visible) finish(); return; } if (visible && s.web != null && s.web.getParent() != room) { room.removeAllViews(); drawn = late = false; shown = null; WebView w = s.here(this); room.addView(w, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL)); wake(w); } head.setText(s.name + "\n" + s.state); RunService.Question q = s.question; if (q == shown) return; if (q != null && q.yes() != null && !drawn) { foot.removeAllViews(); foot.addView(ui.text(q.head(), 20, 27, 600, Ui.INK)); foot.addView(ui.text("One moment, the page is opening", 15, 21, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 12)); return; } shown = q; foot.removeAllViews(); if (q == null) return; foot.addView(ui.text(q.head(), 20, 27, 600, Ui.INK)); foot.addView(ui.text(late ? q.more() + "\nThe page can't be shown here. If you are not sure, press No." : q.more(), 15, 21, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 12));
        if (q.text()) { EditText e = new EditText(this); ui.look(e, "", 17, 24, 400, Ui.INK); e.setBackground(ui.box(Ui.FIELD, 22)); e.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12)); e.setSingleLine(true); e.setHint("Your answer"); e.setContentDescription("Your answer"); Ui.spot(e); foot.addView(e, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 10)); foot.addView(ui.button("Answer", Ui.BLUE, Ui.WHITE, 26, () -> { String t = e.getText().toString().trim(); if (!t.isEmpty()) answer(t); }), ui.at(Ui.FILL, 52, 0, 0, 0, 0)); return; }
        if (q.yes() == null) { if (s.bot != null) foot.addView(ui.button("Not now", Ui.FIELD, Ui.INK, 26, () -> answer("no")), ui.at(Ui.FILL, 48, 0, 0, 0, 8)); foot.addView(ui.button(s.bot != null ? "I'm done" : "Go on", Ui.BLUE, Ui.WHITE, 26, () -> answer("yes")), ui.at(Ui.FILL, 52, 0, 0, 0, 0)); return; } boolean red = q.yes().equals("Pay") || q.yes().equals("Delete"); foot.addView(ui.button(q.yes(), red ? Ui.RED : Ui.BLUE, Ui.WHITE, 26, () -> answer("yes")), ui.at(Ui.FILL, 52, 0, 0, 0, 8)); if (q.always() != null) foot.addView(ui.button(q.always(), Ui.FIELD, Ui.INK, 26, () -> answer("always")), ui.at(Ui.FILL, 52, 0, 0, 0, 8)); foot.addView(ui.button(q.no(), Ui.FIELD, Ui.INK, 26, () -> answer("no")), ui.at(Ui.FILL, 52, 0, 0, 0, 0));
    }
}
