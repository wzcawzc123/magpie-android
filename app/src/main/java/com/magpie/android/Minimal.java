package com.magpie.android;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;

/**
 * 极简模式的色板与基础图形。
 *
 * <p>极简模式不跟随完整模式的主题配色：浅色是暖白纸底 + 纯白卡片 + 松石绿强调，
 * 深色是深墨绿黑底 + 提亮卡片 + 薄荷绿强调。只跟随「明暗」设置（跟随系统/深色/浅色）。
 */
final class Minimal {

    private Minimal() {
    }

    static boolean dark(Context ctx) {
        return M3.dark(ctx);
    }

    // ---- 页面底色 ----
    static int bgTop(Context c) {
        return dark(c) ? 0xFF0F1714 : 0xFFFBF8F1;
    }

    static int bgMid(Context c) {
        return dark(c) ? 0xFF0D1411 : 0xFFF7F5EE;
    }

    static int bgBottom(Context c) {
        return dark(c) ? 0xFF0B110E : 0xFFFFFDF8;
    }

    static int windowBg(Context c) {
        return bgMid(c);
    }

    // ---- 卡片 / 文字 ----
    static int card(Context c) {
        return dark(c) ? 0xFF17201C : 0xFFFFFFFF;
    }

    static int cardStroke(Context c) {
        return dark(c) ? 0xFF29352F : 0xFFEAE6DC;
    }

    static int text(Context c) {
        return dark(c) ? 0xFFF0F4F1 : 0xFF1A1D1A;
    }

    static int sub(Context c) {
        return dark(c) ? 0xFFA3ADA6 : 0xFF6D736C;
    }

    static int faint(Context c) {
        return dark(c) ? 0xFF7D8881 : 0xFF979D96;
    }

    // ---- 强调色 ----
    static int accent(Context c) {
        return dark(c) ? 0xFF5AD4B9 : 0xFF0E8A76;
    }

    static int accentSoft(Context c) {
        return dark(c) ? 0xFF1B3A33 : 0xFFE1F2EC;
    }

    static int accentAlt(Context c) {
        return dark(c) ? 0xFF3EA08C : 0xFF6BBFAE;
    }

    static int onAccent(Context c) {
        return dark(c) ? 0xFF08221D : 0xFFFFFFFF;
    }

    // ---- 状态色 ----
    static int green(Context c) {
        return dark(c) ? 0xFF5FD6A4 : 0xFF238A5C;
    }

    static int greenSoft(Context c) {
        return dark(c) ? 0xFF18382B : 0xFFE1F2E8;
    }

    static int amber(Context c) {
        return dark(c) ? 0xFFEDC26E : 0xFFA96A10;
    }

    static int amberSoft(Context c) {
        return dark(c) ? 0xFF3B2F18 : 0xFFFBF0DC;
    }

    static int red(Context c) {
        return dark(c) ? 0xFFFF8585 : 0xFFC94848;
    }

    static int redSoft(Context c) {
        return dark(c) ? 0xFF3E2024 : 0xFFFCEAEA;
    }

    // ---- 线条 / 底轨 ----
    static int track(Context c) {
        return dark(c) ? 0xFF222D27 : 0xFFEDEBE3;
    }

    static int line(Context c) {
        return dark(c) ? 0xFF232F29 : 0xFFECE9E0;
    }

    static int navBg(Context c) {
        return dark(c) ? 0xFF17201C : 0xFFFFFFFF;
    }

    static int navStroke(Context c) {
        return dark(c) ? 0xFF2B382F : 0xFFE6E2D8;
    }

    static int brandBg(Context c) {
        return dark(c) ? 0xFF23342D : 0xFF0E8A76;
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
