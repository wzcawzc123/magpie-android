package com.magpie.android;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;

/**
 * 极简模式的色板与基础图形。
 *
 * <p>极简模式不跟随完整模式的主题配色：浅色是淡紫白底 + 纯白卡片 + 靛紫强调，
 * 深色是深靛黑底 + 提亮卡片 + 淡紫强调。只跟随「明暗」设置（跟随系统/深色/浅色）。
 */
final class Minimal {

    private Minimal() {
    }

    static boolean dark(Context ctx) {
        return M3.dark(ctx);
    }

    // ---- 页面底色 ----
    static int bgTop(Context c) {
        return dark(c) ? 0xFF141528 : 0xFFF6F3FF;
    }

    static int bgMid(Context c) {
        return dark(c) ? 0xFF11121F : 0xFFF5F6FE;
    }

    static int bgBottom(Context c) {
        return dark(c) ? 0xFF0E0F18 : 0xFFFDFDFF;
    }

    static int windowBg(Context c) {
        return bgMid(c);
    }

    // ---- 卡片 / 文字 ----
    static int card(Context c) {
        return dark(c) ? 0xFF1B1D2D : 0xFFFFFFFF;
    }

    static int cardStroke(Context c) {
        return dark(c) ? 0xFF2B2E45 : 0xFFEDECF7;
    }

    static int text(Context c) {
        return dark(c) ? 0xFFF2F3F9 : 0xFF151620;
    }

    static int sub(Context c) {
        return dark(c) ? 0xFFA5A8BF : 0xFF707388;
    }

    static int faint(Context c) {
        return dark(c) ? 0xFF7E8199 : 0xFF9CA0B4;
    }

    // ---- 强调色 ----
    static int accent(Context c) {
        return dark(c) ? 0xFFA99AFF : 0xFF6B5BF5;
    }

    static int accentSoft(Context c) {
        return dark(c) ? 0xFF2C2852 : 0xFFEDE9FF;
    }

    static int accentAlt(Context c) {
        return dark(c) ? 0xFF7C6FE0 : 0xFFB7AEFF;
    }

    static int onAccent(Context c) {
        return dark(c) ? 0xFF17142C : 0xFFFFFFFF;
    }

    // ---- 状态色 ----
    static int green(Context c) {
        return dark(c) ? 0xFF5CDDA9 : 0xFF129E6E;
    }

    static int greenSoft(Context c) {
        return dark(c) ? 0xFF18382E : 0xFFE4F6EE;
    }

    static int amber(Context c) {
        return dark(c) ? 0xFFF0C56B : 0xFFAD6E0C;
    }

    static int amberSoft(Context c) {
        return dark(c) ? 0xFF3C2F18 : 0xFFFFF2DD;
    }

    static int red(Context c) {
        return dark(c) ? 0xFFFF8585 : 0xFFD14949;
    }

    static int redSoft(Context c) {
        return dark(c) ? 0xFF3E2024 : 0xFFFCEAEA;
    }

    // ---- 线条 / 底轨 ----
    static int track(Context c) {
        return dark(c) ? 0xFF272A3E : 0xFFEFEFF7;
    }

    static int line(Context c) {
        return dark(c) ? 0xFF262940 : 0xFFEFEFF6;
    }

    static int navBg(Context c) {
        return dark(c) ? 0xFF1B1D2D : 0xFFFFFFFF;
    }

    static int navStroke(Context c) {
        return dark(c) ? 0xFF2C2F47 : 0xFFECEBF6;
    }

    static int brandBg(Context c) {
        return dark(c) ? 0xFF272A4A : 0xFF171827;
    }

    // ---- 图形 ----
    static GradientDrawable background(Context c) {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{bgTop(c), bgMid(c), bgBottom(c)});
    }

    static GradientDrawable round(Ui ui, int color, float radiusDp) {
        return ui.round(color, radiusDp);
    }

    static GradientDrawable cardBg(Ui ui) {
        return ui.roundStroke(card(ui.ctx), 24f, cardStroke(ui.ctx), 1f);
    }

    static GradientDrawable pill(Ui ui, int color) {
        return ui.round(color, 999f);
    }

    static GradientDrawable pillStroke(Ui ui, int color, int stroke) {
        return ui.roundStroke(color, 999f, stroke, 1f);
    }

    static GradientDrawable roundStroke(Ui ui, int color, float radiusDp, int stroke, float strokeDp) {
        return ui.roundStroke(color, radiusDp, stroke, strokeDp);
    }
}
