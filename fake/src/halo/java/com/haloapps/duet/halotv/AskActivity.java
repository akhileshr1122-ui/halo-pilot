package com.haloapps.duet.halotv;
import android.app.Activity; import android.content.Intent; import android.os.Bundle; import android.util.Log;
/** Answers as Halo TV inside Halo and Duet does, see AskActivity.kt there. */
public class AskActivity extends Activity {
    @Override protected void onCreate(Bundle b) { super.onCreate(b); android.widget.TextView t = new android.widget.TextView(this); t.setTextSize(40); t.setText("Halo TV (test)"); setContentView(t); ask(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); ask(i); }
    private void ask(Intent i) {
        String q = i.getStringExtra("ask"), id = i.getStringExtra("id"); if (q == null) return;
        Log.i("fake", "HALO APP ASKED " + q + " " + i.getIntExtra("season", 0) + " " + i.getIntExtra("episode", 0));
        Log.i("HaloTVAsk", id + (q.toLowerCase().contains("matrix") ? " playing|The Matrix (1999)" : " none|Something Else"));
    }
}
