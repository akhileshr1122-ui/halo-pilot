package test.fake;
public final class Say extends android.content.BroadcastReceiver {
    private static android.media.AudioTrack t;
    /** Plays a tone as if it were music. */
    private static void music(boolean on) {
        if (t != null) { t.stop(); t.release(); t = null; }
        if (!on) return;
        short[] b = new short[16000];
        for (int i = 0; i < b.length; i++) b[i] = (short) (3000 * Math.sin(i * 440 * 2 * Math.PI / 16000));
        t = new android.media.AudioTrack.Builder().setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()).setAudioFormat(new android.media.AudioFormat.Builder().setSampleRate(16000).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setChannelMask(4).build()).setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(b.length * 2).build();
        t.write(b, 0, b.length); t.setLoopPoints(0, b.length, -1); t.play(); android.util.Log.i("fake", "music plays");
    }
    @Override public void onReceive(android.content.Context c, android.content.Intent i) { if (i.hasExtra("music")) { music(i.getBooleanExtra("music", false)); return; } c.getSharedPreferences("s", 0).edit().putString("say", i.getStringExtra("say")).commit(); }
}
