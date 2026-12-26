package com.haloapps.pilot;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.HashMap;
import java.util.Map;

/** The look: white, black, one blue. */
final class Ui {
    static final int INK = 0xFF111318, SOFT = 0xFF5B606C, NIGHT = 0xFF07080D, MIST = 0xFFA9AFBE, FIELD = 0xFFF3F4F7, LINE = 0xFFE6E8ED, BLUE = 0xFF2347F5, RED = 0xFFC62F2F, GREEN = 0xFF1E7F51, WHITE = 0xFFFFFFFF, CLEAR = 0;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final Map<Integer, Typeface> fonts = new HashMap<>();
    final Context c;
    private final float d;

    Ui(Context c) { this.c = c; d = c.getResources().getDisplayMetrics().density; }

    int dp(float v) { return Math.round(v * d); }

    static synchronized Typeface font(Context c, int weight) {
        return fonts.computeIfAbsent(weight, w -> { Typeface t = new Typeface.Builder(c.getAssets(), "inter.ttf").setFontVariationSettings("'wght' " + w).build(); return t != null ? t : Typeface.create(Typeface.DEFAULT, w, false); });
    }

    GradientDrawable box(int color, float radius) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g; }

    private Drawable press(int color, float radius) { return new RippleDrawable(ColorStateList.valueOf(color == WHITE || color == FIELD || color == CLEAR ? 0x22000000 : 0x44FFFFFF), box(color, radius), box(WHITE, radius)); }

    TextView text(CharSequence s, float size, float line, int weight, int color) {
        TextView t = new TextView(c);
        look(t, s, size, line, weight, color);
        return t;
    }

    void look(TextView t, CharSequence s, float size, float line, int weight, int color) {
        t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); t.setTypeface(font(c, weight)); t.setTextColor(color); t.setIncludeFontPadding(false);
        t.setLineHeight(Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, line, c.getResources().getDisplayMetrics())));
    }

    Button button(CharSequence s, int back, int front, float radius, Runnable does) {
        Button b = new Button(c, null, 0);
        look(b, s, 16, 21, 600, front);
        b.setAllCaps(false); b.setGravity(Gravity.CENTER); b.setPadding(dp(18), dp(8), dp(18), dp(8)); b.setBackground(press(back, radius)); b.setStateListAnimator(null); b.setClickable(true); b.setFocusable(true);
        b.setOnClickListener(v -> does.run());
        spot(b);
        return b;
    }

    ImageButton icon(String says, String path, int back, int front, Runnable does) {
        ImageButton b = new ImageButton(c, null, 0);
        b.setContentDescription(says); b.setBackground(press(back, 22)); b.setImageDrawable(new Lines(path, front, dp(20), 2)); b.setClickable(true); b.setFocusable(true);
        b.setScaleType(ImageButton.ScaleType.CENTER);
        b.setOnClickListener(v -> does.run());
        spot(b);
        return b;
    }

    /** Test build only: tells the automatic test where a button is. */
    static void spot(View v) {
        if (!BuildConfig.DEBUG) return;
        Runnable tell = () -> {
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            String is = (v.getContentDescription() != null ? v.getContentDescription() : ((TextView) v).getText()) + " @ " + (at[0] + v.getWidth() / 2) + " " + (at[1] + v.getHeight() / 2);
            if (v.isShown() && v.getWidth() > 0 && !is.equals(v.getTag(R.mipmap.ic_launcher))) { v.setTag(R.mipmap.ic_launcher, is); android.util.Log.i("halo", "at " + is); }
        };
        v.getViewTreeObserver().addOnGlobalLayoutListener(tell::run);
        v.getViewTreeObserver().addOnScrollChangedListener(tell::run);
    }

    View mark(String path, int color, float size) { View v = new View(c); v.setBackground(new Lines(path, color, dp(size), 2.4f)); v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); return v; }

    LinearLayout stack(boolean down, int gravity) { LinearLayout l = new LinearLayout(c); l.setOrientation(down ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL); l.setGravity(gravity); return l; }

    /** Size and margins in dp. Below zero: FILL or WRAP. */
    LinearLayout.LayoutParams at(float w, float h, float left, float top, float right, float bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w < 0 ? (int) w : dp(w), h < 0 ? (int) h : dp(h));
        p.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return p;
    }

    LinearLayout.LayoutParams rest(float h) { return new LinearLayout.LayoutParams(0, h < 0 ? (int) h : dp(h), 1); }

    static final String TICK = "M5 12.5L9.5 17L19 7.5", CROSS = "M6 6L18 18M18 6L6 18", BACK = "M15 5L8 12L15 19", NEXT = "M9 5L16 12L9 19", UP = "M12 19V5M6 11L12 5L18 11",
        TUNE = "M4 7H13M19 7H20M4 17H5M11 17H20O16 7 2.6O8 17 2.6", MIC = "M5.5 11.5C5.5 15.1 8.4 18 12 18C15.6 18 18.5 15.1 18.5 11.5M12 18V21M9 6C9 4.3 10.3 3 12 3C13.7 3 15 4.3 15 6V11C15 12.7 13.7 14 12 14C10.3 14 9 12.7 9 11Z";

    /** Line icons on a 24 by 24 grid. M L H V C Z as in SVG, and O x y r for a circle. */
    private static final class Lines extends Drawable {
        private final Path path = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;

        Lines(String s, int color, int size, float width) {
            this.size = size;
            paint.setColor(color); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(width); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
            float x = 0, y = 0;
            for (String part : s.split("(?=[A-Z])")) {
                String[] n = part.substring(1).trim().split(" ");
                float[] f = new float[n.length];
                for (int i = 0; i < n.length; i++) f[i] = n[i].isEmpty() ? 0 : Float.parseFloat(n[i]);
                switch (part.charAt(0)) {
                    case 'M' -> path.moveTo(x = f[0], y = f[1]);
                    case 'L' -> path.lineTo(x = f[0], y = f[1]);
                    case 'H' -> path.lineTo(x = f[0], y);
                    case 'V' -> path.lineTo(x, y = f[0]);
                    case 'C' -> { path.cubicTo(f[0], f[1], f[2], f[3], f[4], f[5]); x = f[4]; y = f[5]; }
                    case 'O' -> path.addCircle(f[0], f[1], f[2], Path.Direction.CW);
                    default -> path.close();
                }
            }
        }

        @Override public void draw(Canvas c) { c.save(); c.translate(getBounds().exactCenterX() - size / 2f, getBounds().exactCenterY() - size / 2f); c.scale(size / 24f, size / 24f); c.drawPath(path, paint); c.restore(); }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
