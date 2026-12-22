package com.magpie.android;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 极简模式页面的公共骨架与小组件。
 *
 * <p>颜色全部走 {@link Minimal}，不依赖完整模式的 M3 主题令牌；
 * 加载/重试/下拉刷新仍复用 {@link NativePage} 的既有逻辑。
 */
abstract class MinimalPage extends NativePage {

    MinimalPage(NativeHome host) {
        super(host);
        scroll.setBackgroundColor(0);
        content.setBackgroundColor(0);
        content.setPadding(ui.dp(18), ui.dp(6), ui.dp(18),
                NativeHome.bottomInset(ui) + ui.dp(22));
    }

    // ---- 颜色快捷 ----
    int cText() { return Minimal.text(host); }
    int cSub() { return Minimal.sub(host); }
    int cFaint() { return Minimal.faint(host); }
    int cAccent() { return Minimal.accent(host); }
    int cAccentSoft() { return Minimal.accentSoft(host); }
    int cCard() { return Minimal.card(host); }
    int cCardStroke() { return Minimal.cardStroke(host); }
    int cTrack() { return Minimal.track(host); }
    int cLine() { return Minimal.line(host); }
    int cGreen() { return Minimal.green(host); }
    int cGreenSoft() { return Minimal.greenSoft(host); }
    int cAmber() { return Minimal.amber(host); }
    int cAmberSoft() { return Minimal.amberSoft(host); }
    int cRed() { return Minimal.red(host); }
    int cRedSoft() { return Minimal.redSoft(host); }

    // ---- 基础组件 ----
    TextView text(String s, float sp, int color, boolean bold) {
        return ui.textColor(s, sp, color, bold);
    }

    TextView bigNum(String s, float sp, int color) {
        TextView t = ui.textColor(s, sp, color, true);
        t.setFontFeatureSettings("tnum");
        t.setSingleLine(true);
        return t;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(host);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(host);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout c = column();
        c.setBackground(Minimal.cardBg(ui));
        int p = ui.dp(18);
        c.setPadding(p, ui.dp(16), p, ui.dp(16));
        c.setClipToOutline(true);
        c.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        return c;
    }

    LinearLayout cardMargin(int topDp) {
        LinearLayout c = card();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(topDp);
        c.setLayoutParams(lp);
        return c;
    }

    LinearLayout.LayoutParams matchWrap(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(topDp);
        return lp;
    }

    LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    /** 页面大标题 + 灰色副标题 + 右侧状态胶囊。 */
    LinearLayout pageHeader(String title, String subtitle, View trailing) {
        LinearLayout outer = row();
        outer.setGravity(Gravity.TOP);
        outer.setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(10));
        LinearLayout left = column();
        TextView t = text(title, 30f, cText(), true);
        left.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = text(subtitle, 13f, cSub(), false);
            LinearLayout.LayoutParams slp = wrap();
            slp.topMargin = ui.dp(5);
            left.addView(s, slp);
        }
        outer.addView(left, weight(1));
        if (trailing != null) {
            LinearLayout.LayoutParams tlp = wrap();
            tlp.topMargin = ui.dp(2);
            outer.addView(trailing, tlp);
        }
        return outer;
    }

    /** 状态胶囊：小圆点 + 文案。 */
    TextView statusPill(String label, int fg, int bg, boolean withDot) {
        TextView tv = text((withDot ? "● " : "") + label, 11.5f, fg, true);
        tv.setBackground(Minimal.pill(ui, bg));
        tv.setPadding(ui.dp(10), ui.dp(5), ui.dp(11), ui.dp(5));
        return tv;
    }

    /** 分组标题行：左标题 + 右侧说明。 */
    LinearLayout sectionHead(String title, String trailing) {
        LinearLayout r = row();
        r.setPadding(ui.dp(2), 0, ui.dp(2), 0);
        r.addView(text(title, 14.5f, cText(), true), weight(1));
        if (trailing != null && !trailing.isEmpty()) {
            r.addView(text(trailing, 11.5f, cSub(), false));
        }
        return r;
    }

    View dot(int color, int sizeDp) {
        View v = new View(host);
        v.setBackground(Minimal.pill(ui, color));
        v.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp)));
        return v;
    }

    /** 圆角进度条：track 上按比例填充。 */
    View bar(float fraction, int fillColor, int trackColor) {
        float f = Math.max(0f, Math.min(1f, fraction));
        LinearLayout track = new LinearLayout(host);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Minimal.pill(ui, trackColor));
        track.setClipToOutline(true);
        int h = ui.dp(6);
        if (f > 0f) {
            View fill = new View(host);
            fill.setBackground(Minimal.pill(ui, fillColor));
            track.addView(fill, new LinearLayout.LayoutParams(0, h, f));
        }
        if (f < 1f) {
            track.addView(new View(host), new LinearLayout.LayoutParams(0, h, 1f - f));
        }
        return track;
    }

    View divider() {
        View v = new View(host);
        v.setBackgroundColor(cLine());
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(0.7f))));
        return v;
    }

    GradientDrawable rounded(int color, float radiusDp) {
        return Minimal.round(ui, color, radiusDp);
    }
}
