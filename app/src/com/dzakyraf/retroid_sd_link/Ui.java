package com.dzakyraf.retroid_sd_link;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Design tokens and view factories: a dark, card-based look in the spirit of Termius. */
final class Ui {
    static final int BG = 0xFF0E1015, SURFACE = 0xFF171A21, SURFACE2 = 0xFF1F232C, STROKE = 0xFF2A2F3A;
    static final int TEXT = 0xFFE8EAF0, DIM = 0xFF8B93A5;
    static final int ACCENT = 0xFF4C8DFF, ACCENT_DIM = 0xFF1B2F55;
    static final int OK = 0xFF34D399, WARN = 0xFFFBBF24, BAD = 0xFFF87171;
    static final int PRIMARY = 0, SECONDARY = 1, DANGER = 2;

    private final Context c;
    private final float d;

    Ui(Context c) {
        this.c = c;
        this.d = c.getResources().getDisplayMetrics().density;
    }

    int dp(float v) { return (int) (v * d + 0.5f); }

    static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    static <T extends View> T margin(T v, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = v.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) v.getLayoutParams() : lp(-2, -2);
        p.setMargins(l, t, r, b);
        v.setLayoutParams(p);
        return v;
    }

    static LinearLayout.LayoutParams margin(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(l, t, r, b);
        return p;
    }

    GradientDrawable shape(int fill, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    /** Pressed ripple + a visible accent ring when focused (for D-pad / controller use). */
    Drawable interactive(int fill, float radiusDp, int stroke) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, shape(fill, radiusDp, ACCENT, 2));
        s.addState(new int[]{}, shape(fill, radiusDp, stroke, 1));
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), s, null);
    }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView mono(String s, float sp, int color) {
        TextView t = text(s, sp, color, false);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        l.setBackground(shape(SURFACE, 16, STROKE, 1));
        l.setLayoutParams(lp(-1, -2));
        return l;
    }

    /** A card the whole of which is tappable. */
    LinearLayout tappableCard(View.OnClickListener l) {
        LinearLayout card = card();
        card.setBackground(interactive(SURFACE, 16, STROKE));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(l);
        return card;
    }

    TextView button(String label, int style, View.OnClickListener l) {
        TextView b = text(label, 14, style == PRIMARY ? 0xFFFFFFFF : style == DANGER ? BAD : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(44));
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setBackground(interactive(style == PRIMARY ? ACCENT : style == DANGER ? 0x00000000 : SURFACE2, 12,
                style == PRIMARY ? ACCENT : style == DANGER ? 0x55F87171 : STROKE));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(l);
        return b;
    }

    ImageView icon(int res, int tint, float sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setColorFilter(tint);
        v.setLayoutParams(lp(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    /** Small pill: coloured dot + label. */
    View chip(String label, int dot) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(10), dp(5), dp(12), dp(5));
        l.setBackground(shape(SURFACE2, 20, STROKE, 1));
        View dotView = new View(c);
        dotView.setBackground(shape(dot, 4, 0, 0));
        l.addView(dotView, margin(lp(dp(8), dp(8)), 0, 0, dp(7), 0));
        l.addView(text(label, 12, TEXT, false));
        return l;
    }

    /** Tag such as "EXT4 IMAGE": tinted text on a tinted background. */
    TextView tag(String label, int color) {
        TextView t = text(label, 10, color, true);
        t.setSingleLine();
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(shape((color & 0x00FFFFFF) | 0x26000000, 6, 0, 0));
        return t;
    }

    HorizontalScrollView hscroll(View inner) {
        HorizontalScrollView h = new HorizontalScrollView(c);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(inner);
        h.setLayoutParams(lp(-1, -2));
        return h;
    }

    /** App icon if we have one, otherwise a coloured letter tile. */
    View avatar(Drawable icon, String name, float sizeDp) {
        int size = dp(sizeDp);
        ViewOutlineProvider round = new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), size * 0.24f); }
        };
        if (icon != null) {
            ImageView i = new ImageView(c);
            i.setImageDrawable(icon);
            i.setOutlineProvider(round);
            i.setClipToOutline(true);
            i.setLayoutParams(lp(size, size));
            return i;
        }
        int[] palette = {0xFF6366F1, 0xFF14B8A6, 0xFFF59E0B, 0xFFEC4899, 0xFF22C55E, 0xFF8B5CF6};
        TextView t = text(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), sizeDp * 0.42f, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(palette[Math.abs(name.hashCode()) % palette.length], sizeDp * 0.24f, 0, 0));
        t.setLayoutParams(lp(size, size));
        return t;
    }

    /** Thin horizontal bar filled to a fraction. */
    View bar(float fraction, int color) {
        LinearLayout track = new LinearLayout(c);
        track.setBackground(shape(SURFACE2, 3, 0, 0));
        View fill = new View(c);
        fill.setBackground(shape(color, 3, 0, 0));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, Math.max(0.02f, fraction)));
        track.addView(new View(c), new LinearLayout.LayoutParams(0, -1, Math.max(0f, 1f - fraction)));
        track.setLayoutParams(lp(-1, dp(6)));
        return track;
    }
}
