package com.haloapps.pilot;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

/** A black disc with a living corona of light. It shows what Halo Pilot is doing. */
final class HaloView extends View {
    enum Mode {
        IDLE(.34f, .16f, .30f, 0, 0, 0, 0), LISTENING(.62f, .22f, .95f, 0, 0, 0, 0), THINKING(.40f, 2.1f, .55f, 1, 0, 0, 0), WORKING(.42f, .55f, .60f, .55f, 0, 0, 0),
        ASKING(.52f, .12f, .35f, 0, 1, 0, 0), DONE(.30f, .10f, .25f, 0, 0, 0, 1), PAUSED(.10f, 0, .05f, 0, 0, 1, 0);
        final float[] to;
        Mode(float flare, float spin, float flow, float spark, float warm, float dim, float tick) { to = new float[] {flare, spin, flow, spark, warm, dim, tick}; }
    }

    private static String code;
    private static boolean broken;
    private RuntimeShader light;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Mode mode = Mode.IDLE;
    private float[] now;
    private float phase = 1.3f, flow = 4, since = 9, voice, heard;
    private long last;
    boolean slow;

    HaloView(Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

    void mode(Mode m) { if (m != mode) { mode = m; since = 0; invalidate(); } }

    /** How loud the user is, 0 to 1. */
    void voice(float v) { heard = Math.max(0, Math.min(1, v)); if (slow && heard > .05f) invalidate(); }

    private RuntimeShader light() {
        if (light == null && !broken) try {
            if (code == null) code = Helper.read(getContext(), "halo.agsl");
            light = new RuntimeShader(code);
        } catch (Exception e) { broken = true; Log.e("halo", "no light: " + e.getMessage()); }
        return light;
    }

    @Override protected void onDraw(Canvas canvas) {
        boolean moves = ValueAnimator.areAnimatorsEnabled();
        long t = SystemClock.uptimeMillis();
        float dt = moves ? Math.min(slow ? .12f : .05f, (t - last) / 1000f) : 0;
        last = t;
        if (now == null || !moves) now = mode.to.clone();
        since = moves ? since + dt : 9;
        float k = 1 - (float) Math.exp(-dt * 5.5f), kv = 1 - (float) Math.exp(-dt * 12);
        for (int i = 0; i < now.length; i++) now[i] += (mode.to[i] - now[i]) * k;
        voice += ((mode == Mode.LISTENING ? heard : 0) - voice) * kv;
        phase += dt * now[1];
        flow += dt * now[2];
        float w = Math.min(getWidth(), getHeight());
        RuntimeShader s = canvas.isHardwareAccelerated() ? light() : null;
        if (s == null) {
            // No shader here: a plain ring says the same, without the light.
            paint.setShader(null); paint.setColor(0xFF07080D); paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(w / 2, w / 2, w * .235f, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(w * .03f); paint.setColor(mode == Mode.ASKING ? 0xFFFFA020 : mode == Mode.PAUSED ? 0xFF9AA0AE : 0xFF3F7BFF);
            canvas.drawCircle(w / 2, w / 2, w * .235f, paint);
            return;
        }
        s.setFloatUniform("size", w); s.setFloatUniform("phase", phase % 628.3185f); s.setFloatUniform("flow", flow); s.setFloatUniform("time", t % 1_000_000 / 1000f);
        s.setFloatUniform("flare", now[0]); s.setFloatUniform("spark", now[3]); s.setFloatUniform("warm", now[4]); s.setFloatUniform("dim", now[5]); s.setFloatUniform("tick", now[6]);
        s.setFloatUniform("voice", voice); s.setFloatUniform("since", since);
        paint.setStyle(Paint.Style.FILL); paint.setColor(0xFF000000); paint.setShader(s);
        canvas.drawRect(0, 0, w, w, paint);
        // The small one stays for a long time: a few pictures a second are enough for it, and spare the battery.
        if (moves && isShown()) { if (slow && since > 1.5f && heard < .05f) postInvalidateDelayed(110); else postInvalidateOnAnimation(); }
    }

    @Override protected void onVisibilityChanged(View v, int is) { super.onVisibilityChanged(v, is); if (is == VISIBLE) invalidate(); }
}
