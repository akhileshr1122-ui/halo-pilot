package com.haloapps.pilot;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** The black card that hears the task, over whatever app is open. The phone's own speech recognition does the listening. */
public final class ListenActivity extends Activity implements RecognitionListener {
    private Ui ui;
    private HaloView halo;
    private TextView state, words;
    private Button go;
    private SpeechRecognizer ear;
    private boolean listening, asked;
    private String heard = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        getWindow().setDecorFitsSystemWindows(false);
        FrameLayout all = new FrameLayout(this);
        all.setOnClickListener(v -> finish());
        all.setOnApplyWindowInsetsListener((v, i) -> { android.graphics.Insets in = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()); v.setPadding(in.left, in.top, in.right, in.bottom); return i; });
        LinearLayout card = ui.stack(true, Gravity.CENTER_HORIZONTAL);
        card.setBackground(ui.box(Ui.NIGHT, 40));
        card.setElevation(ui.dp(14));
        card.setClickable(true);
        card.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(24));
        halo = new HaloView(this);
        halo.setOnClickListener(v -> { if (!listening) listen(); });
        halo.setContentDescription("Speak again");
        halo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.addView(halo, ui.at(220, 220, 0, 0, 0, 0));
        state = ui.text("", 15, 21, 600, Ui.MIST);
        state.setGravity(Gravity.CENTER);
        card.addView(state);
        words = ui.text("", 24, 31, 500, Ui.WHITE);
        words.setGravity(Gravity.CENTER); words.setMaxLines(6); words.setMinLines(2);
        words.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(words, ui.at(Ui.FILL, Ui.WRAP, 0, 14, 0, 22));
        LinearLayout row = ui.stack(false, Gravity.CENTER_VERTICAL);
        row.addView(ui.button("Cancel", 0xFF20232D, Ui.WHITE, 26, this::finish), ui.rest(52));
        LinearLayout.LayoutParams p = ui.rest(52);
        p.leftMargin = ui.dp(10);
        go = ui.button("Do it", Ui.WHITE, Ui.INK, 26, this::go);
        row.addView(go, p);
        card.addView(row, ui.at(Ui.FILL, Ui.WRAP, 0, 0, 0, 0));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP, Gravity.BOTTOM);
        at.setMargins(ui.dp(20), 0, ui.dp(20), ui.dp(16));
        at.width = Math.min(getResources().getDisplayMetrics().widthPixels - ui.dp(40), ui.dp(420));
        at.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        all.addView(card, at);
        setContentView(all);
        said("");
    }

    private void said(String t) { heard = t; words.setText(t); go.setEnabled(!t.isBlank()); go.setAlpha(t.isBlank() ? .4f : 1); }

    @Override protected void onResume() {
        super.onResume();
        if (WakeService.on != null) WakeService.on.hold(true);
        if (PilotService.on == null) { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!asked) { asked = true; requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1); }
            else quiet("" + App.NAME + " may not use the microphone. Allow it in Android's settings, or type the task in the app.");
        } else if (!listening && heard.isEmpty()) listen();
    }

    private void listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { quiet("This phone has no speech recognition. Type the task in the app instead."); return; }
        if (ear != null) ear.destroy();
        ear = SpeechRecognizer.createSpeechRecognizer(this);
        ear.setRecognitionListener(this);
        said("");
        listening = true;
        state.setText("Listening");
        halo.mode(HaloView.Mode.LISTENING);
        ear.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1));
    }

    private void quiet(String why) { listening = false; halo.mode(HaloView.Mode.IDLE); state.setText(why); }

    private void go() {
        PilotService s = PilotService.on;
        String task = heard.trim();
        if (task.isEmpty()) return;
        if (ear != null) ear.cancel();
        finish();
        if (s != null) s.main.postDelayed(() -> s.start(task), 350);
    }

    @Override protected void onStop() { super.onStop(); if (WakeService.on != null) WakeService.on.hold(false); if (!isChangingConfigurations() && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) finish(); }
    @Override protected void onDestroy() { if (ear != null) ear.destroy(); super.onDestroy(); }

    private static String first(Bundle b) { ArrayList<String> l = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION); return l == null || l.isEmpty() || l.get(0) == null ? "" : l.get(0); }
    @Override public void onPartialResults(Bundle b) { String t = first(b); if (!t.isBlank()) said(t); }
    @Override public void onResults(Bundle b) { String t = first(b); if (!t.isBlank()) said(t); Brain.log("heard: " + heard); quiet(heard.isBlank() ? "I heard nothing. Tap the ring to try again." : "Tap the ring to say it again"); }
    @Override public void onRmsChanged(float db) { halo.voice((db + 1) / 10f); }
    @Override public void onError(int e) {
        Brain.log("speech error " + e);
        if (!heard.isBlank()) { quiet("Tap the ring to say it again"); return; }
        quiet(switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I heard nothing. Tap the ring to try again.";
            case SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "Speech recognition needs the internet right now. Tap the ring to try again.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Android did not let speech recognition use the microphone. Check that Google or Samsung voice input may use it, or type the task in the app.";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Your phone's language is not set up for speech. Check voice input in Android's settings.";
            default -> "The microphone did not start. Tap the ring to try again.";
        });
    }
    @Override public void onReadyForSpeech(Bundle b) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onEndOfSpeech() { halo.voice(0); }
    @Override public void onEvent(int t, Bundle b) { }
}
