package com.haloapps.pilot;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;

/** Asks Android to unlock. With Extend Unlock, such as in the user's car, that needs no PIN; otherwise the user unlocks. */
public final class UnlockActivity extends Activity {
    private View v;
    private long asked;
    private int tries;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(v = new View(this));
        v.setOnClickListener(x -> ask());
        // Asked too early, while the screen is still coming on, Android drops the question.
        v.postDelayed(this::ask, 500);
        v.postDelayed(this::finish, 60_000);
    }

    private void ask() {
        KeyguardManager k = getSystemService(KeyguardManager.class);
        if (isFinishing()) return;
        if (!k.isKeyguardLocked()) { finish(); return; }
        asked = SystemClock.uptimeMillis();
        k.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissSucceeded() { Brain.log("unlocked"); finish(); }
            @Override public void onDismissCancelled() { again("cancelled"); }
            @Override public void onDismissError() { again("error"); }
        });
    }

    private void again(String why) {
        Brain.log("not unlocked: " + why + " after " + (SystemClock.uptimeMillis() - asked) + " ms");
        // Someone who goes back does not want to be asked again.
        if (SystemClock.uptimeMillis() - asked < 4000 && tries++ < 2) v.postDelayed(this::ask, 400); else finish();
    }
}
