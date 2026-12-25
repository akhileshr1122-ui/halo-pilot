package com.haloapps.pilot;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings: say a task from inside any app. */
public final class StartTile extends TileService {
    @Override public void onStartListening() { Tile t = getQsTile(); if (t != null) { t.setState(PilotService.on != null ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE); t.updateTile(); } }

    @SuppressWarnings("deprecation") // The only way before Android 14.
    @Override public void onClick() {
        Intent i = new Intent(this, ListenActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
