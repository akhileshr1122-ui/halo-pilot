package com.haloapps.pilot;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import java.util.ArrayList;

/** Plays a film, an episode or a channel on the phone and goes on where it stopped last time. When one way fails it takes the next, and VLC at last. */
@OptIn(markerClass = UnstableApi.class)
public final class FilmActivity extends Activity {
    static volatile FilmActivity on;
    private ExoPlayer player;
    private PlayerView view;
    private ArrayList<String> urls;
    private String name, key;
    private int way, tries;

    static Intent of(android.content.Context c, Films.Film f) { return new Intent(c, FilmActivity.class).putExtra("name", f.name).putExtra("key", f.key).putStringArrayListExtra("urls", new ArrayList<>(f.urls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); }

    @SuppressLint("SourceLockedOrientationActivity")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new PlayerView(this);
        view.setBackgroundColor(0xFF000000);
        view.setShowNextButton(false); view.setShowPreviousButton(false); view.setShowSubtitleButton(true);
        setContentView(view, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent("HaloTV/1.0 (Linux; Android)").setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000);
        player = new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(http)).build();
        // Pauses when another app needs the sound, and when Halo listens.
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setHandleAudioBecomingNoisy(true);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) { if (s == Player.STATE_READY) { tries = 0; Brain.log("film: plays " + name); } if (s == Player.STATE_ENDED) { Films.stopped(FilmActivity.this, key, 0); finish(); } }
            @Override public void onPlayerError(PlaybackException e) { failed(e); }
        });
        view.setPlayer(player);
        on = this;
        play(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); keep(); play(i); }

    private void play(Intent i) {
        urls = i.getStringArrayListExtra("urls"); name = i.getStringExtra("name"); key = i.getStringExtra("key");
        if (urls == null || urls.isEmpty()) { finish(); return; }
        way = tries = 0;
        start(Films.stoppedAt(this, key));
    }
    private void start(long at) { player.setMediaItem(MediaItem.fromUri(urls.get(way)), Math.max(0, at)); player.prepare(); player.play(); }

    private void failed(PlaybackException e) {
        long at = player.getCurrentPosition();
        boolean net = e.errorCode >= 2000 && e.errorCode < 3000;
        Brain.log("film: way " + way + " failed: " + e.getErrorCodeName());
        // The connection: the same way again. The kind of file: another way.
        if (net && e.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && tries++ < 4) { view.postDelayed(() -> { if (player != null) start(at); }, 1000L * tries); return; }
        if (way + 1 < urls.size()) { way++; tries = 0; start(at); return; }
        Films.stopped(this, key, at);
        Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(urls.get(0)), "video/*").setPackage("org.videolan.vlc").putExtra("title", name).putExtra("position", at).putExtra("from_start", at == 0);
        try { startActivity(v); Brain.log("film: VLC takes over"); finish(); return; } catch (RuntimeException none) { Brain.log("film: no VLC"); }
        Store.trouble(this, "play " + name, "The film did not play: " + e.getErrorCodeName());
        String t = e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ? "Your TV service refused it. It may already be playing on another device." : net ? "The connection to your TV service broke off." : "This phone cannot play this kind of file by itself. Install VLC, then it works.";
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
        WakeService w = WakeService.on;
        if (w != null) w.say(t, () -> { });
        finish();
    }

    /** "Pause", "go on", "back 30 seconds" while a film is in front. */
    boolean said(String text) {
        String t = Voice.tidy(text).toLowerCase(java.util.Locale.ROOT);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:go |skip |jump )?(back|forward|ahead)(?: (\\w+) (second|minute)s?)?").matcher(t);
        if (t.matches("(?:pause|stop|hold on|wait)(?: it| the (?:film|movie|video))?")) { player.pause(); return true; }
        if (t.matches("(?:play|go on|continue|resume)(?: it| the (?:film|movie|video))?")) { player.play(); return true; }
        if (t.matches("(?:close|exit|quit)(?: it| the (?:film|movie|video|player))?")) { finish(); return true; }
        if (m.matches()) { String d0 = m.group(2) == null ? "30" : Parse.digits(m.group(2)); if (!d0.matches("\\d{1,3}")) return false; int n = Integer.parseInt(d0); long d = (long) (n * 1000 * (m.group(3) != null && m.group(3).equals("minute") ? 60 : 1)); player.seekTo(Math.max(0, player.getCurrentPosition() + (m.group(1).equals("back") ? -d : d))); return true; }
        return false;
    }

    private void keep() { if (player == null || key == null) return; long d = player.getDuration(), p = player.getCurrentPosition(); if (p > 15_000) Films.stopped(this, key, d > 0 && p > d * .95 ? 0 : p); }
    @Override protected void onPause() { super.onPause(); keep(); if (on == this) on = null; if (!isInPictureInPictureMode()) player.pause(); }
    @Override protected void onResume() { super.onResume(); on = this; }
    @Override protected void onDestroy() { if (player != null) { player.release(); player = null; } super.onDestroy(); }
}
