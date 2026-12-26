package com.haloapps.pilot;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.json.JSONObject;

/** Setup, the start screen, and what is off limits. */
public final class MainActivity extends Activity {
    private enum Page { NONE, SETUP, HOME, SAFETY, APPS }

    private Ui ui;
    private Store store;
    private FrameLayout root;
    private Page page = Page.NONE;
    private TextView status;
    private View dot;
    private boolean opened, denied;
    private String shown = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        store = new Store(this);
        getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.WHITE);
        root.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout()); v.setPadding(in.left, in.top, in.right, in.bottom); return WindowInsets.CONSUMED; });
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        if (PilotService.on != null) PilotService.on.tidy();
        if (store.handsFree() && mic() && WakeService.on == null) try { WakeService.turn(this, true); } catch (RuntimeException e) { Brain.log("not listening: " + e); }
        if (hey != null && hey.isChecked() != store.handsFree()) { page = Page.NONE; shown = ""; }
        if (page == Page.SAFETY || page == Page.APPS) return;
        next();
        check();
    }

    private boolean mic() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    private boolean control() { return PilotService.on != null; }

    private void next() { if (mic() && store.connected() && control()) home(); else setup(); }

    /** Asks the helper how it is, and starts it if needed. */
    private void check() {
        new Thread(() -> {
            JSONObject h = Helper.health(store);
            boolean good = h != null && h.optBoolean("tested");
            if (good && !store.connected()) store.connected(true);
            if (h != null && h.optBoolean("stranger")) store.connected(false);
            String say = null;
            if (store.connected()) try {
                if (!good) runOnUiThread(() -> status("Starting Claude in Termux", false));
                Helper.wake(this, store);
                runOnUiThread(() -> status("Claude is ready in Termux", true));
                Helper.post(store, "/ready", Helper.who(this, store));
            } catch (Helper.Problem p) { say = p.getMessage(); }
            String s = say;
            runOnUiThread(() -> { if (isDestroyed() || page == Page.SAFETY || page == Page.APPS) return; next(); if (s != null) status(s, false); });
        }).start();
    }

    private String line = "Checking Claude";
    private boolean fine;
    private void status(String s, boolean good) { line = s; fine = good; if (status != null) { status.setText(s); dot.setBackground(ui.box(good ? 0xFF1E8E5A : 0xFFE09A2B, 4)); } }

    private LinearLayout page(Page p, boolean scrolls) {
        page = p;
        status = null;
        root.removeAllViews();
        LinearLayout l = ui.stack(true, Gravity.NO_GRAVITY);
        l.setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(20));
        if (scrolls) { ScrollView v = new ScrollView(this); v.setFillViewport(true); v.setVerticalScrollBarEnabled(false); v.addView(l); root.addView(v); }
        else root.addView(l);
        return l;
    }

    // ---- Start screen

    private void home() {
        if (page == Page.HOME) return;
        LinearLayout l = page(Page.HOME, false);
        LinearLayout top = ui.stack(false, Gravity.CENTER_VERTICAL);
        top.addView(ui.text("Halo Pilot", 17, 23, 600, Ui.INK), ui.rest(Ui.WRAP));
        top.addView(ui.icon("Safety and settings", Ui.TUNE, Ui.FIELD, Ui.INK, this::safety), ui.at(44, 44, 0, 0, 0, 0));
        l.addView(top);
        LinearLayout mid = ui.stack(true, Gravity.CENTER);
        FrameLayout talk = new FrameLayout(this);
        // On a low screen, or with the keyboard open, the halo gives way.
        HaloView halo = new HaloView(this);
        talk.addView(halo, new FrameLayout.LayoutParams(ui.dp(320), ui.dp(320), Gravity.CENTER));
        ImageButton m = new ImageButton(this, null, 0);
        m.setContentDescription("Start talking");
        m.setBackground(ui.mark(Ui.MIC, Ui.WHITE, 52).getBackground());
        m.setClickable(true); m.setFocusable(true);
        m.setOnClickListener(v -> { startActivity(new Intent(this, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); moveTaskToBack(true); });
        Ui.spot(m);
        talk.addView(m, new FrameLayout.LayoutParams(ui.dp(150), ui.dp(150), Gravity.CENTER));
        mid.addView(talk, ui.at(Ui.FILL, 320, 0, 0, 0, 0));
        TextView head = ui.text("What should I do?", 28, 34, 600, Ui.INK), sub = ui.text(sub(store.handsFree()), 16, 23, 400, Ui.SOFT);
        head.setGravity(Gravity.CENTER); sub.setGravity(Gravity.CENTER);
        mid.addView(head);
        mid.addView(sub, ui.at(Ui.WRAP, Ui.WRAP, 0, 10, 0, 0));
        l.addView(mid, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        Switch hey = toggle("Listen for “Halo”", "Say it in any app. No taps.", store.handsFree(), on -> { sub.setText(sub(on)); if (on) handsFree(); else WakeService.turn(this, false); });
        hey.setBackground(ui.box(Ui.FIELD, 22));
        hey.setPadding(ui.dp(20), ui.dp(12), ui.dp(16), ui.dp(12));
        this.hey = hey;
        l.addView(hey, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 0));
        LinearLayout box = ui.stack(false, Gravity.CENTER_VERTICAL);
        box.setBackground(ui.box(Ui.FIELD, 28));
        box.setPadding(ui.dp(20), ui.dp(6), ui.dp(6), ui.dp(6));
        EditText e = new EditText(this);
        ui.look(e, "", 16, 22, 400, Ui.INK);
        e.setBackground(null); e.setPadding(0, ui.dp(8), ui.dp(8), ui.dp(8)); e.setHint("Or type a task"); e.setHintTextColor(Ui.SOFT); e.setMaxLines(4);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setHorizontallyScrolling(false); e.setMaxLines(4);
        e.setImeOptions(EditorInfo.IME_ACTION_GO);
        Runnable go = () -> {
            String t = e.getText().toString().trim();
            PilotService s = PilotService.on;
            if (t.isEmpty() || s == null) return;
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(e.getWindowToken(), 0);
            e.setText("");
            moveTaskToBack(true);
            s.main.postDelayed(() -> s.start(t), 500);
        };
        e.setOnEditorActionListener((v, a, k) -> { if (a == EditorInfo.IME_ACTION_GO || k != null && k.getKeyCode() == KeyEvent.KEYCODE_ENTER && k.getAction() == KeyEvent.ACTION_DOWN) { go.run(); return true; } return false; });
        e.setOnFocusChangeListener((v, has) -> { talk.setVisibility(has ? View.GONE : View.VISIBLE); });
        box.addView(e, ui.rest(Ui.WRAP));
        box.addView(ui.icon("Send task", Ui.UP, Ui.INK, Ui.WHITE, go), ui.at(44, 44, 0, 0, 0, 0));
        l.addView(box, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 16));
        LinearLayout foot = ui.stack(false, Gravity.CENTER);
        dot = new View(this);
        foot.addView(dot, ui.at(8, 8, 0, 0, 8, 0));
        status = ui.text("", 13, 18, 400, Ui.SOFT);
        foot.addView(status, ui.at(Ui.WRAP, Ui.WRAP, 0, 0, 0, 0));
        foot.setOnClickListener(v -> check());
        l.addView(foot, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 0));
        status(line, fine);
        l.setFocusableInTouchMode(true);
        l.requestFocus();
    }

    private static String sub(boolean on) { return on ? "Say “Halo” and what you want, in any app." : "Tap and say it. I'll use your phone for you."; }
    private Switch hey;

    private Switch toggle(String name, String more, boolean is, java.util.function.Consumer<Boolean> does) {
        Switch w = new Switch(this);
        android.text.SpannableString t = new android.text.SpannableString(name + "\n" + more);
        ui.look(w, t, 16, 22, 600, Ui.INK);
        t.setSpan(new android.text.style.RelativeSizeSpan(.88f), name.length(), t.length(), 0);
        t.setSpan(new android.text.style.ForegroundColorSpan(Ui.SOFT), name.length(), t.length(), 0);
        t.setSpan(new android.text.style.TypefaceSpan(Ui.font(this, 400)), name.length(), t.length(), 0);
        w.setText(t);
        w.setSwitchPadding(ui.dp(12));
        w.setChecked(is);
        w.setOnCheckedChangeListener((v, on) -> does.accept(on));
        if (BuildConfig.DEBUG) { w.setContentDescription(name); Ui.spot(w); }
        return w;
    }

    /** The notification is how the user sees and ends the listening, so Android is asked for it first. */
    private void handsFree() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !told) { told = true; requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 3); return; }
        WakeService.turn(this, true);
    }
    private boolean told;

    // ---- Setup

    private void setup() {
        String is = mic() + " " + store.connected() + " " + control() + " " + opened + " " + denied + " " + Helper.termux(this);
        if (page == Page.SETUP && is.equals(shown)) return;
        shown = is;
        LinearLayout l = page(Page.SETUP, true);
        l.addView(ui.text("Three things, once", 32, 39, 600, Ui.INK), ui.at(Ui.FILL, Ui.WRAP, 0, 24, 0, 24));
        boolean one = mic(), two = store.connected(), three = control(), here = Helper.termux(this);
        step(l, 1, "Microphone", one ? "On" : denied ? "Android will not ask again. Allow the microphone in the app's settings." : "So you can say what you want.", one, true, denied ? "Open settings" : "Allow", () -> { if (denied) details(); else requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); });
        l.addView(line());
        step(l, 2, "Connect Claude", two ? "On" : !here ? "This needs Termux with Ubuntu and Claude Code, the same ones Optimus AI uses. Install Termux first." : opened ? "Paste the line in Termux where it starts with ~ $ and press Enter. Come back when it says READY." : "Copy one line, paste it in Termux and press Enter. It uses your Claude plan.", two, one, !here ? "" : opened ? "Copy it again" : "Copy and open Termux", this::connect);
        l.addView(line());
        step(l, 3, "Phone control", three ? "On" : "Turn on Halo Pilot under Accessibility, Installed apps. This lets it see the screen and tap." + (one && two ? "\n\nIf Android says it is restricted: open App info, tap the three dots at the top, then Allow restricted settings." : ""), three, one && two, "Open Accessibility", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        if (!three && one && two) l.addView(ui.button("Open App info", Ui.FIELD, Ui.INK, 24, this::details), ui.at(Ui.WRAP, 48, 48, 0, 0, 0));
        l.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        TextView note = ui.text("During a task, what's on your screen is sent to Claude. Nothing is sent when no task is running.", 15, 22, 400, 0xFF343A46);
        note.setBackground(ui.box(Ui.FIELD, 22));
        note.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(18));
        l.addView(note, ui.at(Ui.FILL, Ui.WRAP, 0, 28, 0, 0));
    }

    private View line() { View v = new View(this); v.setBackgroundColor(Ui.LINE); v.setLayoutParams(ui.at(Ui.FILL, 1, 0, 0, 0, 0)); return v; }
    private void details() { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))); }

    private void step(LinearLayout to, int n, String name, String text, boolean done, boolean now, String button, Runnable does) {
        LinearLayout row = ui.stack(false, Gravity.TOP);
        View mark;
        if (done) { FrameLayout f = new FrameLayout(this); f.setBackground(ui.box(Ui.GREEN, 16)); f.setContentDescription("Done"); f.addView(ui.mark(Ui.TICK, Ui.WHITE, 17)); mark = f; }
        else { TextView t = ui.text(String.valueOf(n), 15, 20, 600, now ? Ui.WHITE : 0xFF454A55); t.setGravity(Gravity.CENTER); t.setBackground(ui.box(now ? Ui.BLUE : 0xFFEDEFF3, 16)); mark = t; }
        row.addView(mark, ui.at(32, 32, 0, 0, 16, 0));
        LinearLayout w = ui.stack(true, Gravity.NO_GRAVITY);
        w.addView(ui.text(name, 18, 26, 600, Ui.INK));
        w.addView(ui.text(text, 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 0));
        if (!done && now && !button.isEmpty()) w.addView(ui.button(button, Ui.INK, Ui.WHITE, 24, does), ui.at(Ui.WRAP, 48, 0, 14, 0, 0));
        row.addView(w, ui.rest(Ui.WRAP));
        to.addView(row, ui.at(Ui.FILL, Ui.WRAP, 0, 20, 0, 20));
    }

    /** First the permission to start Termux later, then the line, then Termux itself. */
    private void connect() { if (Helper.mayStart(this)) copy(); else requestPermissions(new String[] {Helper.MAY_START}, 2); }

    private void copy() {
        try {
            String all = Helper.setup(this, store);
            if (BuildConfig.DEBUG) java.nio.file.Files.write(new java.io.File(getFilesDir(), "setup.txt").toPath(), all.getBytes());
            ClipData d = ClipData.newPlainText("Halo Pilot setup", all);
            PersistableBundle x = new PersistableBundle();
            x.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            d.getDescription().setExtras(x);
            getSystemService(ClipboardManager.class).setPrimaryClip(d);
            opened = true;
            Intent i = getPackageManager().getLaunchIntentForPackage(Helper.TERMUX);
            if (i != null) startActivity(i);
            setup();
        } catch (IOException e) { android.util.Log.e("halo", "no setup line", e); }
    }

    @Override public void onRequestPermissionsResult(int code, String[] what, int[] got) {
        boolean yes = got.length > 0 && got[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 1) { denied = !yes && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO); next(); }
        else if (code == 2) copy();
        else if (code == 3) handsFree();
    }

    // ---- Safety

    private void head(LinearLayout l, String title, Runnable back) {
        l.addView(ui.icon("Back", Ui.BACK, Ui.FIELD, Ui.INK, back), ui.at(44, 44, 0, 0, 0, 0));
        l.addView(ui.text(title, 32, 39, 600, Ui.INK), ui.at(Ui.FILL, Ui.WRAP, 0, 14, 0, 26));
    }

    private void safety() {
        LinearLayout l = page(Page.SAFETY, true);
        head(l, "Settings", this::leave);
        l.addView(ui.text("Speed and voice", 15, 21, 600, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 6));
        l.addView(toggle("Fast mode", "Quicker, but takes less care. Turn off for tricky tasks.", store.fast(), store::fast), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        l.addView(toggle("Speak answers", "Says questions and results aloud when hands-free.", store.speaks(), store::speaks), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 26));
        list(l, "Always asks you first", Ui.TICK, Ui.BLUE, "Sending or posting", "Paying or ordering", "Deleting", "Installing or changing settings");
        list(l, "Never touches", Ui.CROSS, Ui.RED, "Banking apps", "Password boxes", "Permission pop-ups");
        l.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        android.widget.Button b = ui.button("Choose blocked apps", Ui.FIELD, Ui.INK, 22, this::apps);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setCompoundDrawablesWithIntrinsicBounds(null, null, ui.mark(Ui.NEXT, Ui.SOFT, 18).getBackground(), null);
        row.addView(b, ui.rest(60));
        l.addView(row);
    }

    private void leave() { page = Page.NONE; shown = ""; next(); check(); }

    private void list(LinearLayout l, String name, String mark, int color, String... lines) {
        l.addView(ui.text(name, 15, 21, 600, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 6));
        for (String s : lines) {
            LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL);
            r.addView(ui.mark(mark, color, 20), ui.at(20, 20, 0, 0, 12, 0));
            r.addView(ui.text(s, 17, 23, 400, Ui.INK), ui.rest(Ui.WRAP));
            r.setMinimumHeight(ui.dp(44));
            l.addView(r);
        }
        l.addView(new View(this), ui.at(1, 24, 0, 0, 0, 0));
    }

    private void apps() {
        LinearLayout l = page(Page.APPS, true);
        head(l, "Blocked apps", this::safety);
        l.addView(ui.text("Halo Pilot never opens or reads these. Money and password apps are always blocked.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 14));
        new Thread(() -> {
            PackageManager m = getPackageManager();
            TreeMap<String, String> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (ResolveInfo i : m.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
                if (!i.activityInfo.packageName.equals(getPackageName())) all.put(m.getApplicationLabel(i.activityInfo.applicationInfo) + "\n" + i.activityInfo.packageName, i.activityInfo.packageName);
            List<String[]> rows = new ArrayList<>();
            all.forEach((k, app) -> rows.add(new String[] {k.substring(0, k.lastIndexOf('\n')), app, Rules.never(app, k.substring(0, k.lastIndexOf('\n'))) ? "1" : ""}));
            rows.sort((a, b) -> b[2].compareTo(a[2]));
            runOnUiThread(() -> { if (page == Page.APPS) for (String[] r : rows) app(l, r[0], r[1], !r[2].isEmpty()); });
        }).start();
    }

    private void app(LinearLayout l, String name, String app, boolean always) {
        Switch w = new Switch(this);
        ui.look(w, name, 17, 23, 400, always ? Ui.SOFT : Ui.INK);
        w.setMinHeight(ui.dp(52));
        w.setChecked(always || store.blocked().contains(app));
        w.setEnabled(!always);
        w.setOnCheckedChangeListener((v, on) -> store.block(app, on));
        l.addView(w, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 0));
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (page == Page.APPS) safety();
        else if (page == Page.SAFETY) leave();
        else { View f = getCurrentFocus(); if (f instanceof EditText) { root.getChildAt(0).requestFocus(); return; } super.onBackPressed(); }
    }
}
