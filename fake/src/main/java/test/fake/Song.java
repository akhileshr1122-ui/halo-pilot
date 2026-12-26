package test.fake;
/** A music app that plays what it is asked for by name. */
public final class Song extends android.app.Activity {
    @Override protected void onCreate(android.os.Bundle b) { super.onCreate(b); android.util.Log.i("fake", "PLAY " + getIntent().getStringExtra(android.app.SearchManager.QUERY)); getWindow().getDecorView().postDelayed(() -> { Say.music(true); finish(); }, 1200); }
}
