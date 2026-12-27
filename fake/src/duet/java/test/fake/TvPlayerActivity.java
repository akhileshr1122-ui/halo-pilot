package test.fake;

/** A film that runs: silent while it "loads", then with sound. */
public class TvPlayerActivity extends android.app.Activity {
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    @Override protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        android.widget.TextView t = new android.widget.TextView(this);
        t.setText("Loading " + getIntent().getStringExtra("title")); setContentView(t);
        android.util.Log.i("fake", "DUET LOADS " + getIntent().getStringExtra("title"));
        h.postDelayed(() -> { Say.music(true); t.setText("Playing"); android.util.Log.i("fake", "DUET PLAYS " + getIntent().getStringExtra("title")); }, 5000);
    }
    @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); Say.music(false); super.onDestroy(); }
}
