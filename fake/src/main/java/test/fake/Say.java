package test.fake;
public final class Say extends android.content.BroadcastReceiver {
    @Override public void onReceive(android.content.Context c, android.content.Intent i) { c.getSharedPreferences("s", 0).edit().putString("say", i.getStringExtra("say")).commit(); }
}
