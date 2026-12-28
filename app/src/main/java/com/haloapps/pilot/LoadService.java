package com.haloapps.pilot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Keeps the download of the large speech model going when the app is closed, also with hands-free off, and shows how far it is. */
public class LoadService extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;

    /** Only from a tap: Android allows this while the app is on the screen. */
    static void start(Context c) {
        WakeService w = WakeService.on;
        if (w != null) w.sharpen(true); else Sharp.fetch(c.getApplicationContext(), true, () -> { });
        if (Sharp.busy()) c.startForegroundService(new Intent(c, LoadService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("load", "Downloads", NotificationManager.IMPORTANCE_LOW));
        try { startForeground(3, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); }
        catch (RuntimeException e) { Brain.log("sharp: no notice: " + e); stopSelf(); return START_NOT_STICKY; }
        if (awake == null) { awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "halo:load"); awake.acquire(3 * 3600_000L); main.post(this::tick); }
        return START_NOT_STICKY;
    }

    private void tick() {
        if (!Sharp.busy()) { stopForeground(STOP_FOREGROUND_REMOVE); getSystemService(NotificationManager.class).notify(4, notice()); stopSelf(); return; }
        getSystemService(NotificationManager.class).notify(3, notice());
        main.postDelayed(this::tick, 1000);
    }

    private Notification notice() {
        boolean busy = Sharp.busy();
        Notification.Builder b = new Notification.Builder(this, "load").setSmallIcon(R.drawable.tile).setContentTitle("Better hearing").setContentText(Sharp.says(this))
            .setContentIntent(PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).setOngoing(busy).setAutoCancel(!busy).setOnlyAlertOnce(true);
        if (busy) b.setProgress(100, Math.max(0, Sharp.percent), Sharp.percent < 0).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    @Override public void onTimeout(int id, int type) { stopSelf(); }

    @Override public void onDestroy() { main.removeCallbacksAndMessages(null); if (awake != null && awake.isHeld()) awake.release(); super.onDestroy(); }
}
