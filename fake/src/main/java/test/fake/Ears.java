package test.fake;
import android.content.Intent;
import android.os.*;
import android.speech.*;
import java.util.ArrayList;
import java.util.List;
/** Speech recognition that "hears" what the test told it. */
public final class Ears extends RecognitionService {
    private final Handler h = new Handler(Looper.getMainLooper());
    private static Bundle b(String s) { Bundle b = new Bundle(); b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(s))); return b; }
    @Override protected void onStartListening(Intent i, Callback c) {
        String say = getSharedPreferences("s", 0).getString("say", "");
        try {
            c.readyForSpeech(new Bundle()); c.beginningOfSpeech();
            for (int k = 0; k < 20; k++) { float v = 2 + k % 7; h.postDelayed(() -> { try { c.rmsChanged(v); } catch (RemoteException e) { } }, k * 100); }
            if (say.isEmpty()) { h.postDelayed(() -> { try { c.error(SpeechRecognizer.ERROR_NO_MATCH); } catch (RemoteException e) { } }, 1500); return; }
            h.postDelayed(() -> { try { c.partialResults(b(say.substring(0, say.length() / 2))); } catch (RemoteException e) { } }, 1000);
            h.postDelayed(() -> { try { c.endOfSpeech(); c.results(b(say)); } catch (RemoteException e) { } }, 2600);
        } catch (RemoteException e) { }
    }
    @Override protected void onStopListening(Callback c) { h.removeCallbacksAndMessages(null); }
    @Override protected void onCancel(Callback c) { h.removeCallbacksAndMessages(null); }
}
