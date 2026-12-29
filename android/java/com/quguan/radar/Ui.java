package com.quguan.radar;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** UI 小工具：颜色、圆角背景、快捷创建 TextView/LinearLayout、渐变头像 */
public final class Ui {

    public static final int BG = 0xFF08080C;
    public static final int CARD = 0xFF15151E;
    public static final int CARD_HI = 0xFF1B1B26;
    public static final int TEXT = 0xFFF4F4F7;
    public static final int TEXT2 = 0xFFA0A0B0;
    public static final int TEXT3 = 0xFF70707F;
    public static final int RED = 0xFFFE2C55;
    public static final int CYAN = 0xFF25F4EE;
    public static final int GREEN = 0xFF2DD4A7;
    public static final int AMBER = 0xFFF5B942;
    public static final int LINE = 0x14FFFFFF;

    private Ui() {}

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable round(int fill, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable roundStroke(int fill, float radiusDp, int stroke, float strokeDp, Context c) {
        GradientDrawable g = round(fill, radiusDp, c);
        g.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        return g;
    }

    public static GradientDrawable grad(int c1, int c2, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable oval(int c1, int c2) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setShape(GradientDrawable.OVAL);
        return g;
    }

    public static RippleDrawable ripple(Drawable content, int color) {
        return new RippleDrawable(ColorStateList.valueOf(color), content, null);
    }

    /** 由 Activity 注入，供仅传文字的便捷重载使用 */
    public static Context ctx;

    public static TextView tv(CharSequence text, float sizeSp, int color, boolean bold) {
        return tv(ctx, text, sizeSp, color, bold);
    }

    public static TextView tv(Context c, CharSequence text, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    public static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static void margin(View v, Context c, float l, float t, float r, float b) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) p;
            m.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
            v.setLayoutParams(m);
        }
    }

    public static View space(Context c, float h) {
        View v = new View(c);
        v.setLayoutParams(lp(1, dp(c, h)));
        return v;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(0x12FFFFFF);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.5f))));
        return v;
    }

    public static TextView chip(Context c, String text) {
        TextView t = tv(c, text, 12f, TEXT2, false);
        t.setPadding(dp(c, 11), dp(c, 6), dp(c, 11), dp(c, 6));
        t.setBackground(roundStroke(0x0BFFFFFF, 999, LINE, 0.7f, c));
        return t;
    }

    public static String firstChar(String s) {
        if (s == null) return "?";
        s = s.trim();
        if (s.isEmpty()) return "?";
        return s.substring(0, 1).toUpperCase();
    }

    private static final int[][] GRADS = {
            {0xFFFF5F6D, 0xFFFFC371}, {0xFF4FACFE, 0xFF00F2FE}, {0xFFA18CD1, 0xFFFBC2EB}, {0xFF43E97B, 0xFF38F9D7},
            {0xFFFA709A, 0xFFFEE140}, {0xFF667EEA, 0xFF764BA2}, {0xFFF093FB, 0xFFF5576C}, {0xFF30CFD0, 0xFF330867}
    };

    public static int[] gradFor(String name) {
        int h = 0;
        String s = name == null ? "?" : name;
        for (int i = 0; i < s.length(); i++) h = (h * 31 + s.charAt(i)) & 0x7FFFFFFF;
        return GRADS[h % GRADS.length];
    }

    /** 首字渐变圆形头像 */
    public static TextView avatar(Context c, String name, int sizeDp) {
        TextView t = new TextView(c);
        int s = dp(c, sizeDp);
        t.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        t.setGravity(Gravity.CENTER);
        t.setText(firstChar(name));
        t.setTextColor(Color.WHITE);
        t.setTextSize(sizeDp * 0.38f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        int[] g = gradFor(name);
        t.setBackground(oval(g[0], g[1]));
        return t;
    }
}
