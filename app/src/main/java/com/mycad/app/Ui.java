package com.mycad.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours and small widget factories for the dark CAD theme (built in code, no XML layouts). */
final class Ui {
    private Ui() {}

    static final int BG_APP = 0xFF2B2F36;
    static final int BG_PANEL = 0xFF33383F;
    static final int BG_PANEL_DARK = 0xFF262A30;
    static final int BG_CANVAS = 0xFF1E2329;
    static final int BG_BUTTON = 0xFF3C424A;
    static final int BG_BUTTON_PRESSED = 0xFF4E5662;
    static final int ACCENT = 0xFF3FA9F5;
    static final int TEXT = 0xFFE6E8EB;
    static final int TEXT_DIM = 0xFF9AA3AD;
    static final int BORDER = 0xFF4A515B;
    static final int ON = 0xFF45D483;

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable rect(int color, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        if (strokePx > 0) g.setStroke(strokePx, strokeColor);
        return g;
    }

    static StateListDrawable buttonBg(Context c, int color) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, rect(BG_BUTTON_PRESSED, dp(c, 4), ACCENT, dp(c, 1)));
        s.addState(new int[]{}, rect(color, dp(c, 4), BORDER, 1));
        return s;
    }

    static TextView label(Context c, String text, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static TextView header(Context c, String text) {
        TextView t = label(c, text, 12, ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(c, 8), dp(c, 10), dp(c, 8), dp(c, 4));
        return t;
    }

    /** Compact tool button. */
    static TextView button(Context c, String text, View.OnClickListener l) {
        TextView b = label(c, text, 12, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(buttonBg(c, BG_BUTTON));
        int ph = dp(c, 10), pv = dp(c, 7);
        b.setPadding(ph, pv, ph, pv);
        b.setMinWidth(dp(c, 48));
        b.setClickable(true);
        b.setFocusable(false);
        b.setOnClickListener(l);
        return b;
    }

    /** Tool button with a drawn icon: beside the label (ribbon) or above it (palette). */
    static TextView iconButton(Context c, String text, String icon, boolean iconOnTop, View.OnClickListener l) {
        TextView b = button(c, text, l);
        if (icon != null && Icons.has(icon)) {
            Icons d = new Icons(icon, dp(c, iconOnTop ? 26 : 20));
            if (iconOnTop) b.setCompoundDrawablesWithIntrinsicBounds(null, d, null, null);
            else b.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
            b.setCompoundDrawablePadding(dp(c, iconOnTop ? 2 : 6));
        }
        return b;
    }

    static LinearLayout.LayoutParams wrap(Context c, int marginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        int m = dp(c, marginDp);
        p.setMargins(m, m, m, m);
        return p;
    }

    static LinearLayout.LayoutParams matchWidth(Context c, int marginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        int m = dp(c, marginDp);
        p.setMargins(m, m, m, m);
        return p;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** MEP-friendly preset colours (ACI 1–7 plus a few common shades). */
    static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF,
            0xFF808080, 0xFFC0C0C0, 0xFFFF7F00, 0xFF3FA9F5, 0xFF7F3F00, 0xFF00A050, 0xFFFF7F7F
    };
}
