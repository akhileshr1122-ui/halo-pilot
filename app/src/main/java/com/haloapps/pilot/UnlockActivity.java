package com.haloapps.pilot;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;

/** Asks Android to unlock. With Extend Unlock, such as in the user's car, that needs no PIN; otherwise the user unlocks. */
public final class UnlockActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getSystemService(KeyguardManager.class).requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissSucceeded() { Brain.log("unlocked"); finish(); }
            @Override public void onDismissCancelled() { Brain.log("not unlocked"); finish(); }
            @Override public void onDismissError() { Brain.log("unlock: error"); finish(); }
        });
    }
}
