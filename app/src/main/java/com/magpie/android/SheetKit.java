package com.magpie.android;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 底部面板共用的行组件（菜单第三版风格），供 {@code SheetPanel} 的各张面板用。
 *
 * <p>为什么要有它：菜单重设计时定下的样子（白卡 + 分隔线 + 语义分色图标块 +
 * 单行标题 + 开关/分段选择）不能只留在 {@code MenuSheet} 里，否则每张面板
 * 各写一套，又会丑得各不相同。这里只放「样子」，不放业务逻辑：
 * 开关点下去做什么、分段选了写哪个 Prefs，全是调用方的事。
 */
final class SheetKit {

    /** 分段选择的选中回调。 */
    interface OnSelect {
        void onSelect(int index);
    }

    private SheetKit() {
    }

    /** 信息白卡：和菜单组体同一套（18 圆角 + 同样阴影规则）。 */
    static LinearLayout whiteCard(Activity act, Ui ui) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        // 必须是 MATCH_PARENT：默认 wrap 时里面的行（MATCH_PARENT）会把它量成 0 宽，
        // 整张卡塌成一条细线——主题列表「出不来」就是这个原因。
        card.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        card.setBackground(ui.card(18));
        if (ui.style.elevationDp > 0) {
            card.setElevation(ui.dp(ui.style.elevationDp));
        } else {
            card.setElevation(ui.dp(1));
        }
        card.setPadding(0, ui.dp(4), 0, ui.dp(4));
        return card;
    }

    /** 行间细分隔线：只占 1px，左右留出图标位，不贴边。 */
    static View divider(Activity act, Ui ui) {
        View v = new View(act);
        v.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(54);
        lp.rightMargin = ui.dp(12);
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * 一行：图标块 + 标题 + 一行副标题 + 右侧 trailing。
     * 几何和 {@code MenuSheet.menuRow} 同一套：30dp 图标块、14.5sp 粗标题、12sp 副标题。
     * 不挂点击，调用方自己挂（开关行要点整行也能切）。
     */
    static LinearLayout iconRow(Activity act, Ui ui, int iconRes, int hue,
                                String title, String sub, View trailing) {
        LinearLayout row = ui.row();
        ui.clickable(row, ui.round(0x00000000, 12));
        row.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row.setLayoutParams(rlp);

        View iconBox = Pastel.iconBox(act, ui, iconRes, hue, 30, 15);
        row.addView(iconBox, new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)));

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(11);
        row.addView(texts, tlp);
        TextView t = ui.text(title, Ui.SP_TITLE, M3.ON_SURFACE, true);
        t.setSingleLine(true);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = ui.text(sub, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(s);
        }

        if (trailing != null) {
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trlp.leftMargin = ui.dp(8);
            trlp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(trailing, trlp);
        }
        return row;
    }

    /** 首字色块：muse 设计稿里每行左侧那个「网 / 插 / 局 / 控 / 简」方块。 */
    static View charTile(Activity act, Ui ui, String ch, int hue, int sizeDp, float sp) {
        LinearLayout tile = new LinearLayout(act);
        tile.setGravity(Gravity.CENTER);
        if (hue >= 0) {
            tile.setBackground(Pastel.rounded(act, hue, sizeDp * 0.32f, ui));
        } else {
            tile.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGH), sizeDp * 0.32f));
        }
        TextView t = new TextView(act);
        t.setText(ch);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.spPx(sp));
        t.setTextColor(hue >= 0 ? Pastel.fg(act, hue) : ui.col(M3.ON_SURFACE_VARIANT));
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        tile.addView(t);
        return tile;
    }

    /**
     * 一行（首字色块版）：和设计稿一致——色块 + 标题 + 一行副标题 + 右侧 trailing。
     * {@code hue < 0} 时色块是中性灰。
     */
    static LinearLayout charRow(Activity act, Ui ui, String label, int hue,
                                String title, String sub, View trailing) {
        LinearLayout row = ui.row();
        ui.clickable(row, ui.round(0x00000000, 12));
        row.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row.addView(charTile(act, ui, label, hue, 34, 15f),
                new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(11);
        row.addView(texts, tlp);
        TextView t = ui.text(title, Ui.SP_TITLE, M3.ON_SURFACE, true);
        t.setSingleLine(true);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s2 = ui.text(sub, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            s2.setSingleLine(true);
            s2.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(s2);
        }

        if (trailing != null) {
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trlp.leftMargin = ui.dp(8);
            trlp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(trailing, trlp);
        }
        return row;
    }

    /**
     * 开关：全站唯一的 iOS 风格开关（见 {@link ToggleSwitch}）。
     * 打开 = 蓝轨道 + 白圆钮 + 轨道里白字 ON；关闭 = 浅色轨道 + 蓝圆钮 + 蓝字 OFF。
     * 行为和原来那只平台 Switch 一模一样（点按自翻、setChecked、监听、enable），
     * 只是样子换了；各处原来的 Prefs / 回调一个字不用改。
     */
    static ToggleSwitch tintedSwitch(Activity act, Ui ui, boolean checked) {
        return new ToggleSwitch(act, ui, checked);
    }

    /**
     * 分段选择：中性灰底容器里的等宽药丸。选中是白底 + 轻阴影 + 深字，
     * 未选中是透明底 + 浅字。点已选中的那项不回调。
     */
    static LinearLayout segmented(Activity act, Ui ui, String[] labels, int selected,
                                  final OnSelect onSelect) {
        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGHEST), 12));
        box.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));

        final TextView[] btns = new TextView[labels.length];
        final int[] cur = {selected};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView b = ui.text(labels[i], Ui.SP_BODY_LG,
                    idx == cur[0] ? M3.ON_SURFACE : M3.ON_SURFACE_VARIANT, true);
            b.setGravity(Gravity.CENTER);
            // 分段标签一律单行、不换行；窄格子里宁可省略也不折成两行
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            b.setLayoutParams(lp);
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (idx == cur[0]) {
                    return;
                }
                cur[0] = idx;
                refreshSegmented(ui, btns, cur[0]);
                if (onSelect != null) {
                    onSelect.onSelect(idx);
                }
            });
            btns[i] = b;
            box.addView(b);
        }
        refreshSegmented(ui, btns, cur[0]);
        return box;
    }

    private static void refreshSegmented(Ui ui, TextView[] btns, int selected) {
        for (int i = 0; i < btns.length; i++) {
            TextView b = btns[i];
            if (i == selected) {
                b.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_LOWEST), 9));
                b.setElevation(ui.dp(1));
                b.setTextColor(ui.col(M3.ON_SURFACE));
            } else {
                b.setBackground(null);
                b.setElevation(0);
                b.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
            }
        }
    }
}
