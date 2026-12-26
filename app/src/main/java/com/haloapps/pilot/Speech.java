package com.haloapps.pilot;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Halo's voice: one of the voices that are on the phone. */
final class Speech {
    private TextToSpeech t;
    private volatile boolean ready;

    Speech(Context c, Store s, Consumer<String> done) {
        String[] pick = s.speaker().split("\\|", 2);
        t = new TextToSpeech(c, is -> {
            TextToSpeech x = t;
            if (is != TextToSpeech.SUCCESS || x == null) return;
            x.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            boolean ok = false;
            if (pick.length == 2) for (Voice v : voices(x)) if (v.getName().equals(pick[1])) ok = x.setVoice(v) == TextToSpeech.SUCCESS;
            if (!ok) ok = x.setLanguage(Locale.getDefault().getLanguage().equals("en") ? Locale.getDefault() : Locale.US) >= 0;
            x.setSpeechRate(s.pace());
            x.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String u) { }
                @Override public void onDone(String u) { done.accept(u); }
                @Override public void onError(String u) { done.accept(u); }
                @Override public void onStop(String u, boolean cut) { done.accept(u); }
            });
            ready = ok;
            Brain.log("voice: " + (ok ? "ready, " + voices(x).size() + " to choose from" : "none"));
        }, pick.length == 2 && !pick[0].isEmpty() ? pick[0] : null);
    }

    /** English voices, those that work without internet first. */
    static List<Voice> voices(TextToSpeech t) {
        List<Voice> l = new ArrayList<>();
        try { for (Voice v : t.getVoices()) if (v.getLocale().getLanguage().equals("en") && !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) l.add(v); } catch (RuntimeException e) { return l; }
        l.sort((a, b) -> a.isNetworkConnectionRequired() != b.isNetworkConnectionRequired() ? (a.isNetworkConnectionRequired() ? 1 : -1) : (a.getLocale().toString() + a.getName()).compareTo(b.getLocale().toString() + b.getName()));
        return l;
    }

    boolean ready() { return ready; }
    void say(String text, String id) { t.speak(text, TextToSpeech.QUEUE_FLUSH, new Bundle(), id); }
    void hush() { if (ready) t.stop(); }
    void close() { ready = false; TextToSpeech x = t; t = null; if (x != null) x.shutdown(); }
}
