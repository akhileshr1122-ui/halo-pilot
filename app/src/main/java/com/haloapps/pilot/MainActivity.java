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
import android.os.Handler;
import android.os.PersistableBundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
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
    private enum Page { NONE, SETUP, HOME, SAFETY, ROUTINES, APPS, VOICES, LESSON, LATER, HEARD, KNOWS, CHECK, FILMS, TROUBLES, PHRASE }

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
        wants(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); wants(i); }
    /** A notice about a routine leads to the routines. */
    private void wants(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra("routines", false)) root.postDelayed(this::routines, 300);
        // Test build only: a file that was put there by the test.
        String f = BuildConfig.DEBUG ? i.getStringExtra("routinefile") : null;
        if (f != null) root.postDelayed(() -> { try { take(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(f))); } catch (IOException e) { Brain.log("routine: " + e); } }, 600);
    }

    @Override protected void onResume() {
        super.onResume();
        if (PilotService.on != null) PilotService.on.tidy();
        if (store.handsFree() && mic() && WakeService.on == null) try { WakeService.turn(this, true); } catch (RuntimeException e) { Brain.log("not listening: " + e); }
        if (hey != null && hey.isChecked() != store.handsFree()) { page = Page.NONE; shown = ""; }
        if (page == Page.SAFETY) { safety(); return; }
        if (page.ordinal() > Page.HOME.ordinal()) return;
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
                Helper.post(store, "/ready", Helper.who(this, store, true));
            } catch (Helper.Problem p) { say = p.getMessage(); }
            String s = say;
            runOnUiThread(() -> { if (isDestroyed() || page.ordinal() > Page.HOME.ordinal()) return; next(); if (s != null) status(s, false); });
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

    /** Tells the start screen that the live view went on or off. */
    static Runnable seen;
    private static boolean sees() { PilotService s = PilotService.on; return s != null && s.live() != null; }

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
        Switch hey = toggle("Listen for “" + store.calls() + "”", "Say it in any app. No taps.", store.handsFree(), on -> { sub.setText(sub(on)); if (on) handsFree(); else WakeService.turn(this, false); });
        hey.setBackground(ui.box(Ui.FIELD, 22));
        hey.setPadding(ui.dp(20), ui.dp(12), ui.dp(16), ui.dp(12));
        this.hey = hey;
        l.addView(hey, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 0));
        Switch sees = toggle("Live view", "I see your screen while we talk.", sees(), on -> {
            PilotService s = PilotService.on;
            if (s == null || on == sees()) return;
            if (!on) { s.endLive("by a tap"); return; }
            if (!store.handsFree()) handsFree();
            s.goLive(false);
        });
        sees.setBackground(ui.box(Ui.FIELD, 22));
        sees.setPadding(ui.dp(20), ui.dp(12), ui.dp(16), ui.dp(12));
        l.addView(sees, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        seen = () -> { if (sees.isChecked() != sees()) sees.setChecked(sees()); };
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

    private String sub(boolean on) { return on ? "Say “" + store.calls() + "” and what you want, in any app." : "Tap and say it. I'll use your phone for you."; }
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
        if (!told && missing().length > 0) { told = true; requestPermissions(missing(), 3); return; }
        WakeService.turn(this, true);
        // Samsung puts apps to sleep that listen for long. This asks Android to leave Halo alone.
        if (!getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", getPackageName(), null))); } catch (RuntimeException e) { Brain.log("no battery question: " + e); }
    }

    private String[] missing() { List<String> l = new ArrayList<>(); for (String p : Device.ASKS) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) l.add(p); return l.toArray(new String[0]); }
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
        step(l, 3, "Phone control", three ? "On" : "Turn on " + App.NAME + " under Accessibility, Installed apps. This lets it see the screen and tap." + (one && two ? "\n\nIf Android says it is restricted: open App info, tap the three dots at the top, then Allow restricted settings." : ""), three, one && two, "Open Accessibility", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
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

    private void copy() { if (copy(this, store)) { opened = true; setup(); } }
    /** Copies the line for Termux, and opens it. */
    static boolean copy(Activity a, Store store) {
        try {
            String all = Helper.setup(a, store);
            if (BuildConfig.DEBUG) java.nio.file.Files.write(new java.io.File(a.getFilesDir(), "setup.txt").toPath(), all.getBytes());
            ClipData d = ClipData.newPlainText("" + App.NAME + " setup", all);
            PersistableBundle x = new PersistableBundle();
            x.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            d.getDescription().setExtras(x);
            a.getSystemService(ClipboardManager.class).setPrimaryClip(d);
            Intent i = a.getPackageManager().getLaunchIntentForPackage(Helper.TERMUX);
            if (i != null) a.startActivity(i);
            return true;
        } catch (IOException e) { android.util.Log.e("halo", "no setup line", e); return false; }
    }

    @Override public void onRequestPermissionsResult(int code, String[] what, int[] got) {
        boolean yes = got.length > 0 && got[0] == PackageManager.PERMISSION_GRANTED;
        if (code == 1) { denied = !yes && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO); next(); }
        else if (code == 2) copy();
        else if (code == 3) handsFree();
        else if (code == 4) safety();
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
        l.addView(toggle("Fast mode", "Quick model for small things, a smarter one for the rest. Off: the smartest one, slower and with more of your plan.", store.fast(), store::fast), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        l.addView(toggle("Speak answers", "Says questions and results aloud when hands-free.", store.speaks(), store::speaks), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        l.addView(toggle("Listen when locked", "For calls, texts, alarms, music and questions. Uses more battery.", store.whenLocked(), on -> { store.whenLocked(on); if (WakeService.on != null) WakeService.on.rest(); }), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        if (store.voice() != null) l.addView(toggle("Only my voice", "Ignores other people, music and videos.", store.onlyMe(), store::onlyMe), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        l.addView(row(store.voice() == null ? "Teach Halo your voice" : "Teach your voice again", store.voice() == null ? "Six short lines, so it only listens to you" : "Halo knows your voice", this::lesson), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Wake-up phrase", "Now “" + store.calls() + "”. Choose what you say", this::phrase), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Halo's voice", "Choose how Halo sounds", this::voices), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("What Halo knows", "Facts about you that it uses", this::knows), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        List<String> tvs = Tv.names(this);
        l.addView(row("Your TV", tvs.isEmpty() ? "Find it once, then say “turn off the TV”" : String.join(", ", tvs), () -> { status2("Looking for TVs, about ten seconds"); new Thread(() -> { Tv.Said r = Tv.send(this, "find", 1, "", x -> { }); runOnUiThread(() -> { if (!isDestroyed()) { status2(r.text); if (page == Page.SAFETY) safety(); } }); }).start(); }), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Halo TV", Films.signedIn(this) ? "Signed in to " + Films.service(this) : "Sign in once, then say “play the movie …”", this::films), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Routines", Routines.all(this).isEmpty() ? "Work you taught on the laptop, done here too" : Routines.all(this).size() + " from your laptop", this::routines), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Browser and downloads", "No ads, download buttons, repairs itself", () -> startActivity(new Intent(this, BrowserActivity.class))), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Alarms and reminders", "See and cancel them", this::later), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        if (Sharp.fits(this)) {
            View b = row("Better hearing", Sharp.says(this), () -> { if (!Sharp.there(this) && !Sharp.busy()) LoadService.start(this); });
            l.addView(b, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
            follow(b, (TextView) ((ViewGroup) ((ViewGroup) b).getChildAt(0)).getChildAt(1), "");
        }
        l.addView(row("Test hearing with music", "Finds the best way for this phone", this::hearing), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        int bad = Store.troubles(this).length();
        l.addView(row("Problems", bad == 0 ? "What failed, why, and try again" : bad == 1 ? "1 thing that did not work" : bad + " things that did not work", this::troubles), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("What Halo heard", "Find out why it did or did not listen", this::heard), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(toggle("Lower music when I speak", store.voice() == null ? "Works after you teach Halo your voice, above." : "Only for your own voice. Videos and other people never change the volume.", store.dips(), on -> store.dips(on)), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 6));
        if (missing().length > 0) l.addView(row("Allow calls, texts, calendar and camera", "Needed to do those by voice", () -> { if (tried) details(); else { tried = true; requestPermissions(missing(), 4); } }), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        if (!android.os.Environment.isExternalStorageManager()) l.addView(row("Allow files", "So Halo can find and edit your documents", () -> { try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", getPackageName(), null))); } catch (RuntimeException e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } }), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(row("Choose blocked apps", "Halo never opens or reads these", this::apps), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        l.addView(new View(this), ui.at(1, 26, 0, 0, 0, 0));
        list(l, "Always asks you first", Ui.TICK, Ui.BLUE, "Sending or posting", "Paying or ordering", "Deleting", "Installing or changing settings");
        list(l, "Never touches", Ui.CROSS, Ui.RED, "Banking apps", "Password boxes", "Permission pop-ups");
    }

    private boolean tried;
    private void status2(String t) { android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show(); }

    /** Keeps the line about the download true for as long as it can be seen. */
    private void follow(View row, TextView line, String was) {
        String now = Sharp.says(this);
        if (!now.equals(was)) { line.setText(now); if (!BuildConfig.DEBUG) row.setContentDescription("Better hearing. " + now); else if (!now.replaceAll("\\d+", "").equals(was.replaceAll("\\d+", ""))) Brain.log("sharp row: " + now); }
        row.postDelayed(() -> { if (!isDestroyed() && row.isAttachedToWindow()) follow(row, line, now); }, 500);
    }

    private View row(String name, String more, Runnable does) {
        LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL);
        r.setBackground(ui.box(Ui.FIELD, 22));
        r.setPadding(ui.dp(20), ui.dp(13), ui.dp(16), ui.dp(13));
        LinearLayout w = ui.stack(true, Gravity.NO_GRAVITY);
        w.addView(ui.text(name, 16, 22, 600, Ui.INK));
        if (!more.isEmpty()) w.addView(ui.text(more, 14, 20, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 2, 0, 0));
        r.addView(w, ui.rest(Ui.WRAP));
        r.addView(ui.mark(Ui.NEXT, Ui.SOFT, 18), ui.at(18, 18, 8, 0, 0, 0));
        r.setClickable(true); r.setFocusable(true);
        r.setContentDescription(name + ". " + more);
        r.setOnClickListener(v -> does.run());
        if (BuildConfig.DEBUG) { r.setContentDescription(name); Ui.spot(r); }
        return r;
    }

    // ---- The voice lesson

    private static final String[][] LINES = {{"Halo, open the clock", "open"}, {"Halo, scroll down", "scr"}, {"Halo, what time is it?", "wh"}, {"Halo, set a timer for ten minutes", "set"}, {"Halo, call my brother", "cal"}, {"Halo, turn on the flashlight", "tur"}};

    private void lesson() {
        if (WakeService.on == null) { WakeService.turn(this, true); }
        LinearLayout l = page(Page.LESSON, false);
        head(l, "Your voice", this::endLesson);
        LinearLayout mid = ui.stack(true, Gravity.CENTER);
        HaloView halo = new HaloView(this);
        halo.mode(HaloView.Mode.LISTENING);
        mid.addView(halo, ui.at(220, 220, 0, 0, 0, 0));
        TextView count = ui.text("", 15, 21, 600, Ui.SOFT), say = ui.text("", 28, 36, 600, Ui.INK), note = ui.text("", 15, 22, 400, Ui.SOFT);
        for (TextView t : new TextView[] {count, say, note}) t.setGravity(Gravity.CENTER);
        mid.addView(count); mid.addView(say, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 10)); mid.addView(note, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 0));
        l.addView(mid, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        List<float[]> got = new ArrayList<>();
        java.util.Set<String> names = new java.util.HashSet<>();
        int[] at = {0};
        Runnable show = () -> { count.setText("Say line " + (at[0] + 1) + " of " + LINES.length); say.setText("“" + LINES[at[0]][0].replaceFirst("^Halo", store.calls()) + "”"); if (at[0] == 0) note.setText("Hold the phone as you usually do and speak normally. Your voice stays on this phone."); };
        show.run();
        say.postDelayed(new Runnable() { @Override public void run() {
            if (page != Page.LESSON) return;
            if (WakeService.on == null) { say.postDelayed(this, 300); return; }
            Brain.log("lesson: starts");
            WakeService.on.teach(h -> {
                if (page != Page.LESSON) return;
                String t = Voice.tidy(h.text()), low = t.toLowerCase(java.util.Locale.ROOT);
                int cut = low.indexOf(LINES[at[0]][1]);
                Brain.log("lesson: \"" + t + "\" " + h.seconds());
                if (h.voice().length == 0 || h.seconds() < .7f || !t.contains(" ")) { note.setText("I did not get that. Once more, please."); return; }
                got.add(h.voice());
                // How the phone writes "Halo" when this user says it.
                String name = cut > 0 ? Voice.tidy(low.substring(0, cut)) : "";
                if (store.phrase().isEmpty() ? name.length() >= 3 && name.length() <= 9 && !name.contains(" ") && name.matches("[a-z]*l[a-z]*") : Voice.like(name)) names.add(store.phrase().isEmpty() ? name : name.replaceAll("[^a-z']", ""));
                note.setText("Got it");
                if (++at[0] < LINES.length) { show.run(); return; }
                float[] mean = new float[got.get(0).length];
                for (float[] v : got) { float n = 0; for (float x : v) n += x * x; n = (float) Math.sqrt(n); for (int i = 0; i < mean.length; i++) mean[i] += v[i] / n / got.size(); }
                float worst = 1;
                for (float[] v : got) worst = Math.min(worst, Ear.like(mean, v));
                Brain.log("lesson: done, " + names + ", least alike " + worst);
                WakeService.on.teach(null);
                if (worst < .35f) { say.setText("That sounded like two people"); note.setText("Try again in a quiet place."); count.setText(""); return; }
                store.voice(mean, names);
                halo.mode(HaloView.Mode.DONE);
                count.setText(""); say.setText("I know your voice now"); note.setText("Halo ignores other people, music and videos. You can change that in Settings.");
            });
        } }, 300);
    }
    /** Tries both ways of taking the music out, with the user's own song and voice, and keeps the better one. */
    private void hearing() {
        if (WakeService.on == null) WakeService.turn(this, true);
        LinearLayout l = page(Page.CHECK, false);
        head(l, "Hearing test", this::endCheck);
        LinearLayout mid = ui.stack(true, Gravity.CENTER);
        HaloView halo = new HaloView(this);
        mid.addView(halo, ui.at(200, 200, 0, 0, 0, 0));
        TextView say = ui.text("Play a song", 28, 36, 600, Ui.INK), note = ui.text("As loud as you usually do, on this phone's speaker. Then come back here.", 15, 22, 400, Ui.SOFT);
        for (TextView t : new TextView[] {say, note}) t.setGravity(Gravity.CENTER);
        mid.addView(say, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 10)); mid.addView(note, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 0));
        l.addView(mid, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        Ear.Way[] ways = {Ear.Way.HALO, Ear.Way.PHONE, Ear.Way.CALL};
        String[] tells = {"", "", ""};
        int[] hits = {0, 0, 0}, at = {-1, 0};
        float[] takes = {0, 0, 0};
        say.postDelayed(new Runnable() { @Override public void run() {
            if (page != Page.CHECK || isDestroyed()) return;
            WakeService w = WakeService.on;
            if (w == null || at[0] < 0 && !w.plays()) { say.postDelayed(this, 500); return; }
            int t = at[1]++;
            if (at[0] < 0 || t >= 19) {
                if (at[0] >= 0) { takes[at[0]] = w.takes(); tells[at[0]] = w.tells(); }
                at[1] = 0;
                if (++at[0] == 3) { done(w); return; }
                w.way(ways[at[0]]);
                int now = at[0];
                w.teach(h -> { String x = h.text(); Brain.log("check: \"" + x + "\""); if (Voice.within(x) != null || Voice.guess(x) != null || Voice.wake(x) != null) hits[now]++; });
                halo.mode(HaloView.Mode.THINKING);
                say.setText("Listening to your song"); note.setText("Test " + (at[0] + 1) + " of 3. Leave the music on.");
            } else if (t == 6 || t == 12) { halo.mode(HaloView.Mode.LISTENING); say.setText((t == 6 ? "Say “" : "Once more: “") + store.calls() + ", what time is it?”"); note.setText("From where you usually are, in your normal voice."); }
            say.postDelayed(this, 1000);
        }
        private void done(WakeService w) {
            w.teach(null);
            int best = 0;
            // As in a call Android lowers all other sound, so that is only used when it is the one way that hears more.
            for (int i = 1; i < 3; i++) if (hits[i] > hits[best] || i < 2 && hits[i] == hits[best] && takes[i] > takes[best] + 3) best = i;
            boolean none = hits[0] + hits[1] + hits[2] == 0;
            store.way(none ? Ear.Way.AUTO : ways[best]); w.way(store.way());
            halo.mode(none ? HaloView.Mode.IDLE : HaloView.Mode.DONE);
            say.setText(none ? "I could not hear you over it" : "Done, I use the better one");
            note.setText("Halo's own way: heard you " + Math.min(2, hits[0]) + " of 2 times, " + tells[0] + ".\n\nThe phone's filter: " + Math.min(2, hits[1]) + " of 2, " + tells[1] + ".\n\nAs in a call, like Duet: " + Math.min(2, hits[2]) + " of 2, " + tells[2] + "." + (!none && best == 2 ? "\n\nThis one makes your videos and music quieter while Halo listens. Android does that in calls." : "")
                + (hits[best] < 2 ? "\n\nWhat helps most: turn the music down a little, and in the phone's Settings turn on Accessibility, Hearing enhancements, Mono audio. Then both speakers play the same, and I can take it out better." : ""));
            Brain.log("check: done " + hits[0] + " " + hits[1] + " " + hits[2] + " " + store.way());
        } }, 500);
    }
    private void endCheck() { WakeService w = WakeService.on; if (w != null) { w.teach(null); w.way(store.way()); } safety(); }

    private void endLesson() { if (WakeService.on != null) WakeService.on.teach(null); safety(); }

    // ---- Halo's voice

    private android.speech.tts.TextToSpeech player;
    private void voices() {
        LinearLayout l = page(Page.VOICES, true);
        head(l, "Halo's voice", () -> { quiet(); safety(); });
        LinearLayout pace = ui.stack(false, Gravity.CENTER_VERTICAL);
        String[] names = {"Slow", "Normal", "Fast"}; float[] rates = {.9f, 1.15f, 1.4f};
        for (int i = 0; i < 3; i++) { float r = rates[i]; boolean is = Math.abs(store.pace() - r) < .05f; LinearLayout.LayoutParams p = ui.rest(48); p.leftMargin = i == 0 ? 0 : ui.dp(8); pace.addView(ui.button(names[i], is ? Ui.INK : Ui.FIELD, is ? Ui.WHITE : Ui.INK, 24, () -> { store.pace(r); fresh(); quiet(); voices(); }), p); }
        l.addView(pace, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 16));
        LinearLayout list = ui.stack(true, Gravity.NO_GRAVITY);
        l.addView(list);
        list.addView(ui.text("Looking for voices", 15, 22, 400, Ui.SOFT));
        l.addView(row("Get more voices", "Opens Android's speech settings", () -> { try { startActivity(new Intent("com.android.settings.TTS_SETTINGS")); } catch (RuntimeException e) { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } }), ui.at(Ui.FILL, Ui.WRAP, 0, 16, 0, 0));
        engine(list, null, new ArrayList<>(), true);
    }
    /** Goes through the speech engines on the phone, one after the other; Samsung and Google each bring their own voices. */
    private void engine(LinearLayout list, String name, List<String> more, boolean first) {
        android.speech.tts.TextToSpeech[] t = {null};
        t[0] = new android.speech.tts.TextToSpeech(this, is -> root.post(() -> {
            if (page != Page.VOICES || isDestroyed()) { t[0].shutdown(); return; }
            String me = name == null ? t[0].getDefaultEngine() : name;
            if (first) { list.removeAllViews(); for (android.speech.tts.TextToSpeech.EngineInfo e : t[0].getEngines()) if (!e.name.equals(me)) more.add(e.name); }
            if (is == android.speech.tts.TextToSpeech.SUCCESS) {
                List<android.speech.tts.Voice> all = Speech.voices(t[0]);
                String brand = me != null && me.contains("samsung") ? "Samsung" : me != null && me.contains("google") ? "Google" : store.name(me == null ? "" : me);
                java.util.Map<String, Integer> n = new java.util.HashMap<>();
                for (android.speech.tts.Voice v : all) {
                    String land = v.getLocale().getDisplayCountry(java.util.Locale.ENGLISH), key = me + "|" + v.getName();
                    int k = n.merge(land, 1, Integer::sum);
                    boolean mine = store.speaker().equals(key);
                    LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL);
                    r.setBackground(ui.box(mine ? 0xFFE9EDFE : Ui.WHITE, 18));
                    r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
                    LinearLayout w = ui.stack(true, Gravity.NO_GRAVITY);
                    w.addView(ui.text((land.isEmpty() ? "English" : land) + " " + k, 17, 23, mine ? 600 : 400, Ui.INK));
                    w.addView(ui.text(brand + (v.isNetworkConnectionRequired() ? ", needs internet" : ", works offline"), 13, 18, 400, Ui.SOFT));
                    r.addView(w, ui.rest(Ui.WRAP));
                    if (mine) r.addView(ui.mark(Ui.TICK, Ui.BLUE, 20), ui.at(20, 20, 0, 0, 0, 0));
                    r.setClickable(true); r.setFocusable(true);
                    r.setOnClickListener(x -> { store.speaker(key); fresh(); sample(me, v); voices2(list, more); });
                    list.addView(r);
                }
            }
            t[0].shutdown();
            if (!more.isEmpty()) engine(list, more.remove(0), more, false);
            else if (list.getChildCount() == 0) list.addView(ui.text("No voices yet. Tap Get more voices and install English for Google or Samsung speech.", 15, 22, 400, Ui.SOFT));
        }), name);
    }
    private void voices2(LinearLayout list, List<String> more) { root.postDelayed(() -> { if (page == Page.VOICES) { list.removeAllViews(); engine(list, null, new ArrayList<>(), true); } }, 200); }
    private void sample(String engine, android.speech.tts.Voice v) {
        quiet();
        android.speech.tts.TextToSpeech[] t = {null};
        t[0] = new android.speech.tts.TextToSpeech(this, is -> { if (is == 0 && t[0] != null) { t[0].setVoice(v); t[0].setSpeechRate(store.pace()); t[0].speak("Hi, I'm Halo. What can I do for you?", 0, null, "x"); } }, engine);
        player = t[0];
    }
    private void quiet() { if (player != null) { player.shutdown(); player = null; } }
    private void fresh() { if (WakeService.on != null) WakeService.on.newVoice(); }

    // ---- Routines from the laptop

    private String sure = "", timing = "", open = "";
    private void routines() {
        LinearLayout l = page(Page.ROUTINES, true); head(l, "Routines", this::safety); List<Routines.One> all = Routines.all(this); RunService works = RunService.on;
        l.addView(ui.text(all.isEmpty() ? "Teach a routine once on the laptop. There, press “For the phone”, send that file to this phone, and add it here. Then it also runs while the laptop is off, in a browser of its own." : "They run in a browser of their own, also with the screen off.", 16, 23, 400, Ui.SOFT));
        l.addView(ui.button("Add from a file", Ui.INK, Ui.WHITE, 26, () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 9)), ui.at(Ui.FILL, 52, 0, 16, 0, 6));
        for (Routines.One o : all) {
            LinearLayout c = ui.stack(true, Gravity.NO_GRAVITY); c.setBackground(ui.box(Ui.FIELD, 22)); c.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(12)); boolean now = works != null && works.name.equals(o.name());
            c.addView(ui.text(o.name(), 19, 26, 600, Ui.INK)); if (!o.sum().isEmpty()) c.addView(ui.text(o.sum(), 15, 21, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 2, 0, 0)); String last = now ? works.state : o.last(); if (!last.isEmpty()) c.addView(ui.text(last, 15, 21, 500, now ? Ui.GREEN : Ui.INK), ui.at(Ui.FILL, Ui.WRAP, 0, 8, 0, 0));
            if (!now) { List<String> notes = o.texts("Notes"); for (int k = 0; k < Math.min(6, notes.size()); k++) c.addView(ui.text(k == 5 && notes.size() > 6 ? "and " + (notes.size() - 5) + " more" : notes.get(k), 14, 20, 400, Ui.RED), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 0)); } if (!o.when().isEmpty()) { java.time.LocalDateTime t = Later.time(o.due()); c.addView(ui.text("By itself " + o.when() + ". Next: " + Parse.day(t.toLocalDate(), java.time.LocalDate.now()) + ", " + Parse.clock(t.toLocalTime()), 14, 20, 500, Ui.BLUE), ui.at(Ui.FILL, Ui.WRAP, 0, 6, 0, 0)); } List<String> says = o.texts("Says"); if (!says.isEmpty()) c.addView(ui.text("“" + store.calls() + ", " + says.get(0) + "”", 14, 20, 500, Ui.BLUE), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 0));
            LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL); android.widget.Button go = now ? ui.button("Open its page", Ui.INK, Ui.WHITE, 24, () -> startActivity(new Intent(this, RunActivity.class))) : ui.button("Run", Ui.BLUE, Ui.WHITE, 24, () -> { RunService.start(this, o.name()); root.postDelayed(() -> { if (page == Page.ROUTINES) routines(); }, 900); }); if (!now) go.setContentDescription("Run " + o.name()); r.addView(go, ui.rest(48)); LinearLayout.LayoutParams g = ui.rest(48); g.leftMargin = ui.dp(8); r.addView(ui.button(o.when().isEmpty() ? "Schedule" : "Change time", Ui.WHITE, Ui.INK, 24, () -> { timing = timing.equals(o.name()) ? "" : o.name(); routines(); }), g); c.addView(r, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 0));
            if (timing.equals(o.name())) { EditText e = box("every weekday at 9 am", 0); e.setBackground(ui.box(Ui.WHITE, 22)); e.setText(o.when()); c.addView(e, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 8)); TextView no = ui.text("Leave it empty for never.", 14, 20, 400, Ui.SOFT); c.addView(ui.button("Save the time", Ui.INK, Ui.WHITE, 24, () -> { if (Routines.plan(this, o, e.getText().toString())) { timing = ""; routines(); } else { no.setText("I don't understand that. Try: every weekday at 9:30 am"); no.setTextColor(Ui.RED); } }), ui.at(Ui.FILL, 48, 0, 0, 0, 6)); c.addView(no); }
            LinearLayout z = ui.stack(false, Gravity.CENTER_VERTICAL); if (!o.texts("Allow").isEmpty()) z.addView(ui.button("Ask me again", Ui.CLEAR, Ui.SOFT, 24, () -> { o.open(); o.allow.clear(); o.keep(); routines(); }), ui.rest(48)); if (!now) z.addView(ui.button(sure.equals(o.name()) ? "Really delete it" : "Delete", Ui.CLEAR, Ui.RED, 24, () -> { if (sure.equals(o.name())) { Routines.delete(this, o); sure = ""; } else sure = o.name(); routines(); }), ui.rest(48)); c.addView(z); l.addView(c, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        }
        if (works != null) root.postDelayed(() -> { if (page == Page.ROUTINES && timing.isEmpty()) { RunService w = RunService.on; String is = w == null ? "" : w.state; if (!is.equals(open)) { open = is; routines(); } else if (w != null) later1(); } }, 1200);
    }
    private void later1() { root.postDelayed(() -> { if (page != Page.ROUTINES || !timing.isEmpty()) return; RunService w = RunService.on; String is = w == null ? "" : w.state; if (!is.equals(open)) { open = is; routines(); } else if (w != null) later1(); }, 1200); }
    private void take(byte[] b) { String no = Routines.add(this, new String(b, java.nio.charset.StandardCharsets.UTF_8)); routines(); if (!no.isEmpty()) android.widget.Toast.makeText(this, no, android.widget.Toast.LENGTH_LONG).show(); }
    @Override protected void onActivityResult(int code, int result, Intent i) {
        super.onActivityResult(code, result, i); if (code != 9 || result != RESULT_OK || i == null || i.getData() == null) return; android.net.Uri u = i.getData();
        new Thread(() -> { byte[] b; try (java.io.InputStream in = getContentResolver().openInputStream(u)) { b = in == null ? new byte[0] : in.readNBytes(5_000_000); } catch (IOException | SecurityException e) { b = new byte[0]; } byte[] x = b; runOnUiThread(() -> { if (!isDestroyed()) take(x); }); }).start();
    }

    // ---- Alarms and reminders; what was heard

    private void later() {
        LinearLayout l = page(Page.LATER, true);
        head(l, "Alarms and reminders", this::safety);
        List<Later.One> all = Later.all(this);
        if (all.isEmpty()) l.addView(ui.text("Nothing set. Say “" + store.calls() + ", wake me at 7” or “" + store.calls() + ", remind me to call mom at 5”.", 16, 23, 400, Ui.SOFT));
        for (Later.One o : all) {
            LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL);
            LinearLayout w = ui.stack(true, Gravity.NO_GRAVITY);
            java.time.LocalDateTime t = Later.time(o.at());
            w.addView(ui.text(Parse.clock(t.toLocalTime()), 24, 30, 600, Ui.INK));
            w.addView(ui.text((o.kind().equals("timer") ? "Timer, " + o.text() : o.kind().equals("alarm") ? "Alarm" : Later.name(o)) + ", " + Parse.day(t.toLocalDate(), java.time.LocalDate.now()), 15, 21, 400, Ui.SOFT));
            r.addView(w, ui.rest(Ui.WRAP));
            r.addView(ui.button("Cancel", Ui.FIELD, Ui.INK, 24, () -> { Later.drop(this, o); later(); }), ui.at(Ui.WRAP, 48, 0, 0, 0, 0));
            l.addView(r, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 10));
        }
    }

    private EditText box(String hint, int kind) {
        EditText e = new EditText(this);
        ui.look(e, "", 17, 24, 400, Ui.INK);
        e.setBackground(ui.box(Ui.FIELD, 22)); e.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14)); e.setHint(hint); e.setHintTextColor(Ui.SOFT); e.setSingleLine(true); e.setInputType(InputType.TYPE_CLASS_TEXT | kind);
        e.setContentDescription(hint);
        Ui.spot(e);
        return e;
    }

    // ---- What wakes it up

    /** Heard well by the speech model with twelve different voices each: these were right 11 or 12 times, "Halo" 9 times. */
    private static final String[][] PHRASES = {{"Halo", "The first one. Short, so sometimes heard as “Hello”"}, {"Hey Halo", "Fewer false starts than “Halo”"}, {"Optimus", "Heard best in my tests, also from across the room"}, {"Jarvis", "Heard very well"}, {"Captain", "Heard very well"}, {"Computer", "Heard very well, but people say it more often"}};

    private void phrase() {
        if (WakeService.on != null) WakeService.on.teach(null);
        LinearLayout l = page(Page.PHRASE, true);
        head(l, "Wake-up phrase", this::safety);
        l.addView(ui.text("Say this first, then what you want. Change it whenever you like, also by voice: “change the wake word to Jarvis”.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 14));
        String now = store.calls();
        boolean known = false;
        for (String[] x : PHRASES) { boolean is = x[0].equals(now); known |= is; l.addView(row(x[0] + (is ? "  ✓" : ""), is ? "This one is on" : x[1], () -> choose(x[0])), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0)); }
        if (!known) l.addView(row(now + "  ✓", "Your own. This one is on", () -> choose(now)), ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
        EditText own = box("Or your own phrase", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        l.addView(own, ui.at(Ui.FILL, Ui.WRAP, 0, 22, 0, 10));
        TextView no = ui.text("", 14, 20, 400, Ui.RED);
        l.addView(ui.button("Use my phrase", Ui.BLUE, Ui.WHITE, 26, () -> { String x = own.getText().toString().trim(), why = Voice.unfit(x); if (why != null) { no.setText(why); Brain.log("phrase: no: " + why); } else choose(x); }), ui.at(Ui.FILL, 52, 0, 0, 0, 0));
        l.addView(no, ui.at(Ui.FILL, Ui.WRAP, 4, 12, 4, 0));
    }

    /** Takes it at once, and then listens to how this phone writes it when the user says it. */
    private void choose(String x) {
        store.phrase(x);
        Brain.log("phrase: " + store.calls());
        if (WakeService.on == null) WakeService.turn(this, true); else WakeService.on.named();
        LinearLayout l = page(Page.PHRASE, false);
        head(l, store.calls(), this::phrase);
        LinearLayout mid = ui.stack(true, Gravity.CENTER);
        HaloView halo = new HaloView(this);
        halo.mode(HaloView.Mode.LISTENING);
        mid.addView(halo, ui.at(220, 220, 0, 0, 0, 0));
        TextView say = ui.text("Say “" + store.calls() + ", what time is it?”", 28, 36, 600, Ui.INK), note = ui.text("Three times, the way you normally speak. It is already on, so you can also skip this.", 15, 22, 400, Ui.SOFT);
        for (TextView t : new TextView[] {say, note}) { t.setGravity(Gravity.CENTER); mid.addView(t, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0)); }
        l.addView(mid, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        TextView done = (TextView) ui.button("Skip", Ui.FIELD, Ui.INK, 26, this::phrase);
        l.addView(done, ui.at(Ui.FILL, 52, 0, 0, 0, 0));
        java.util.Set<String> names = new java.util.HashSet<>(store.aliases());
        int[] n = {0, 0};
        say.postDelayed(new Runnable() { @Override public void run() {
            if (page != Page.PHRASE || !say.isAttachedToWindow()) return;
            if (WakeService.on == null) { say.postDelayed(this, 300); return; }
            Brain.log("phrase: listens");
            WakeService.on.teach(h -> {
                if (page != Page.PHRASE || !say.isAttachedToWindow()) return;
                String t = Voice.tidy(h.text()), low = t.toLowerCase(java.util.Locale.ROOT);
                Brain.log("phrase: \"" + t + "\"");
                int cut = low.indexOf("what");
                String name = cut > 0 ? Voice.tidy(low.substring(0, cut)) : "";
                boolean right = Voice.wake(t) != null;
                if (!right && !Voice.like(name)) { note.setText("I heard “" + t + "”. Once more, please."); if (++n[1] == 4) note.setText("I keep hearing “" + t + "”. Another phrase would work better."); return; }
                if (!right || store.phrase().isEmpty() && name.matches("[a-z]*l[a-z]*") && name.length() > 2 && name.length() < 10) names.add(store.phrase().isEmpty() ? name : name.replaceAll("[^a-z']", ""));
                note.setText(++n[0] < 3 ? "Got it. " + (3 - n[0]) + " more" : "I know it now. Say it in any app.");
                if (n[0] < 3) return;
                store.aliases(names);
                Brain.log("phrase: done " + names);
                WakeService.on.teach(null);
                halo.mode(HaloView.Mode.DONE); say.setText("“" + store.calls() + "” is on"); done.setText("Done");
            });
        } }, 300);
    }

    /** The same sign-in as in Halo TV. */
    private void films() {
        LinearLayout l = page(Page.FILMS, true);
        head(l, "Halo TV", this::safety);
        boolean in = Films.signedIn(this);
        l.addView(ui.text(in ? "Signed in to " + Films.service(this) + ". Say “play the movie …” for this phone, or “play … on the TV” for your Fire TV." : "Use the same three things as in Halo TV. You do this once. They stay locked on this phone and never go to Claude.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 18));
        if (in) { l.addView(ui.button("Sign out", Ui.FIELD, Ui.INK, 26, () -> { Films.signOut(this); films(); }), ui.at(Ui.FILL, 52, 0, 0, 0, 0)); return; }
        EditText server = box("Server address", InputType.TYPE_TEXT_VARIATION_URI), user = box("Username", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS), pass = box("Password", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (EditText e : new EditText[] {server, user, pass}) l.addView(e, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 10));
        TextView no = ui.text("", 14, 20, 400, Ui.RED);
        TextView[] go = {null};
        go[0] = (TextView) ui.button("Sign in", Ui.BLUE, Ui.WHITE, 26, () -> {
            go[0].setText("Signing in …"); go[0].setEnabled(false);
            String s = server.getText().toString(), u = user.getText().toString(), p = pass.getText().toString();
            new Thread(() -> { String why = Films.signIn(this, s, u, p); Brain.log("films: signed in: " + (why == null)); runOnUiThread(() -> { if (isDestroyed() || page != Page.FILMS) return; if (why == null) { films(); return; } no.setText(why); go[0].setText("Sign in"); go[0].setEnabled(true); }); }).start();
        });
        l.addView(go[0], ui.at(Ui.FILL, 52, 0, 4, 0, 0));
        l.addView(no, ui.at(Ui.FILL, Ui.WRAP, 4, 12, 4, 0));
    }

    /** What went wrong lately, with the log, to try again or to send on. */
    private void troubles() {
        LinearLayout l = page(Page.TROUBLES, true);
        head(l, "Problems", this::safety);
        org.json.JSONArray all = Store.troubles(this);
        l.addView(ui.text(all.length() == 0 ? "Nothing failed lately. When something does, Halo first looks into it and tries another way by itself. What still does not work is kept here." : "Halo already tried these a second time in another way. The log stays on this phone unless you copy it.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 14));
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            String task = o.optString("task"), log = o.optString("log");
            LinearLayout r = ui.stack(true, Gravity.NO_GRAVITY);
            r.addView(ui.text("“" + task + "”", 17, 24, 600, Ui.INK));
            r.addView(ui.text(new java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.ENGLISH).format(new java.util.Date(o.optLong("at"))) + ". " + o.optString("why"), 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 4, 0, 0));
            TextView full = ui.text(log, 12, 17, 400, Ui.SOFT);
            full.setVisibility(View.GONE); full.setTextIsSelectable(true); full.setBackground(ui.box(Ui.FIELD, 16)); full.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
            LinearLayout b = ui.stack(false, Gravity.CENTER_VERTICAL);
            b.addView(ui.button("Try again", Ui.BLUE, Ui.WHITE, 22, () -> { if (PilotService.on == null) { status2("Phone control is off"); return; } PilotService.on.start(task); }), ui.rest(44));
            LinearLayout.LayoutParams p1 = ui.rest(44), p2 = ui.rest(44); p1.leftMargin = p2.leftMargin = ui.dp(8);
            b.addView(ui.button("Log", Ui.FIELD, Ui.INK, 22, () -> full.setVisibility(full.getVisibility() == View.GONE ? View.VISIBLE : View.GONE)), p1);
            b.addView(ui.button("Copy", Ui.FIELD, Ui.INK, 22, () -> { getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("" + App.NAME + " " + BuildConfig.VERSION_NAME, "" + App.NAME + " " + BuildConfig.VERSION_NAME + ", Android " + android.os.Build.VERSION.RELEASE + ", " + android.os.Build.MODEL + "\nTask: " + task + "\nProblem: " + o.optString("why") + "\n\n" + log)); status2("Copied. You can paste it to Claude."); }), p2);
            for (int k = 0; k < b.getChildCount(); k++) { TextView x = (TextView) b.getChildAt(k); x.setPadding(ui.dp(4), 0, ui.dp(4), 0); x.setMaxLines(1); x.setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP); }
            r.addView(b, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 0));
            r.addView(full, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 0));
            l.addView(r, ui.at(Ui.FILL, Ui.WRAP, 0, 12, 0, 16));
            l.addView(line());
        }
        if (all.length() > 0) l.addView(ui.button("Clear all", Ui.FIELD, Ui.INK, 26, () -> { Store.untrouble(this); troubles(); }), ui.at(Ui.FILL, 52, 0, 16, 0, 0));
    }

    private void knows() {
        LinearLayout l = page(Page.KNOWS, true);
        head(l, "What Halo knows", this::safety);
        l.addView(ui.text("Kept on this phone and sent to Claude with a task. Useful: your name, address, phone, email, and how you like things done. Never passwords, card or ID numbers.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 18));
        EditText e = new EditText(this);
        ui.look(e, "", 17, 24, 400, Ui.INK);
        e.setBackground(ui.box(Ui.FIELD, 22)); e.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16)); e.setHint("My phone number is ..."); e.setHintTextColor(Ui.SOFT); e.setMaxLines(4); e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        l.addView(e);
        TextView no = ui.text("That looks like a password, card or ID number. Halo does not keep those.", 14, 20, 400, Ui.RED);
        no.setVisibility(View.GONE);
        l.addView(no, ui.at(Ui.FILL, Ui.WRAP, 4, 8, 0, 0));
        l.addView(ui.button("Add", Ui.BLUE, Ui.WHITE, 26, () -> { String t = e.getText().toString().trim(); if (t.isEmpty()) return; if (store.learn(t)) knows(); else no.setVisibility(View.VISIBLE); }), ui.at(Ui.FILL, 52, 0, 10, 0, 18));
        List<String> all = store.knows();
        for (String k : all) {
            LinearLayout r = ui.stack(false, Gravity.CENTER_VERTICAL);
            r.addView(ui.text(k, 16, 23, 400, Ui.INK), ui.rest(Ui.WRAP));
            r.addView(ui.icon("Forget", Ui.CROSS, Ui.FIELD, Ui.INK, () -> { List<String> x = store.knows(); x.remove(k); store.knows(x); knows(); }), ui.at(44, 44, 12, 0, 0, 0));
            l.addView(r, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 10));
            l.addView(line());
        }
    }

    private void heard() {
        LinearLayout l = page(Page.HEARD, true);
        head(l, "What Halo heard", this::safety);
        l.addView(ui.text("Only kept until Halo is closed, and only on this phone.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 14));
        List<String[]> all;
        synchronized (WakeService.heard) { all = new ArrayList<>(WakeService.heard); }
        if (all.isEmpty()) l.addView(ui.text("Nothing yet.", 16, 23, 400, Ui.INK));
        for (String[] h : all) {
            LinearLayout w = ui.stack(true, Gravity.NO_GRAVITY);
            w.addView(ui.text("“" + h[1] + "”", 16, 23, 400, Ui.INK));
            w.addView(ui.text(h[0] + "  " + h[2], 14, 20, 600, h[2].equals("Doing it") || h[2].equals("Listening") || h[2].equals("Answer") ? Ui.GREEN : Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, 2, 0, 0));
            l.addView(w, ui.at(Ui.FILL, Ui.WRAP, 0, 10, 0, 10));
            l.addView(line());
        }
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
        l.addView(ui.text("" + App.NAME + " never opens or reads these. Money and password apps are always blocked.", 15, 22, 400, Ui.SOFT), ui.at(Ui.FILL, Ui.WRAP, 0, -10, 0, 14));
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
        if (page == Page.PHRASE && WakeService.on != null) WakeService.on.teach(null);
        if (page == Page.LESSON) endLesson();
        else if (page == Page.CHECK) endCheck();
        else if (page.ordinal() > Page.SAFETY.ordinal()) { quiet(); safety(); }
        else if (page == Page.SAFETY) leave();
        else { View f = getCurrentFocus(); if (f instanceof EditText) { root.getChildAt(0).requestFocus(); return; } super.onBackPressed(); }
    }
}
