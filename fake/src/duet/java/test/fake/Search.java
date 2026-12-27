package test.fake;

/** Stands in for a Halo TV that cannot be asked for a film: only its search page. */
public class Search extends android.app.Activity {
    @Override protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        android.widget.EditText t = new android.widget.EditText(this);
        t.setHint("Films, shows, channels");
        t.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) { }
            @Override public void onTextChanged(CharSequence s, int a, int n, int m) { }
            @Override public void afterTextChanged(android.text.Editable s) { android.util.Log.i("fake", "DUET TYPED " + s); }
        });
        setContentView(t);
        t.requestFocus();
    }
}
