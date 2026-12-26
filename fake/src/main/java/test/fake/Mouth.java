package test.fake;
import android.media.AudioFormat;
import android.speech.tts.*;
import java.util.*;
/** A voice that makes no sound but takes as long as a real one. */
public final class Mouth extends TextToSpeechService {
    private volatile boolean stop;
    @Override protected int onIsLanguageAvailable(String l, String c, String v) { return TextToSpeech.LANG_COUNTRY_AVAILABLE; }
    @Override protected String[] onGetLanguage() { return new String[] {"eng", "USA", ""}; }
    @Override protected int onLoadLanguage(String l, String c, String v) { return TextToSpeech.LANG_COUNTRY_AVAILABLE; }
    @Override public String onGetDefaultVoiceNameFor(String l, String c, String v) { return "anna"; }
    @Override public int onLoadVoice(String n) { return TextToSpeech.SUCCESS; }
    @Override public int onIsValidVoiceName(String n) { return TextToSpeech.SUCCESS; }
    @Override public List<Voice> onGetVoices() { List<Voice> l = new ArrayList<>(); Object[][] a = {{"anna", Locale.US}, {"ben", Locale.US}, {"cara", Locale.UK}, {"dev", new Locale("en", "IN")}}; for (Object[] x : a) l.add(new Voice((String) x[0], (Locale) x[1], Voice.QUALITY_HIGH, Voice.LATENCY_LOW, false, new HashSet<>())); return l; }
    @Override protected void onStop() { stop = true; }
    @Override protected void onSynthesizeText(SynthesisRequest r, SynthesisCallback c) {
        stop = false; String t = r.getCharSequenceText().toString(); android.util.Log.i("fake", "SAYS " + t); c.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1);
        byte[] b = new byte[3200]; int n = t.length() * 65 / 100; for (int i = 0; i < n && !stop; i++) if (c.audioAvailable(b, 0, b.length) != TextToSpeech.SUCCESS) stop = true;
        android.util.Log.i("fake", stop ? "SPEECH CUT" : "SPEECH OVER"); c.done();
    }
}
