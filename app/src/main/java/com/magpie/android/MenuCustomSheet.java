package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 「自定义菜单」：挑哪些按钮出现在菜单弹层里。
 *
 * <p>规则（按用户要求）：
 * <ul>
 *   <li>「打开控制后台」「赞赏作者」「设置」三项**固定保留**，不在这个列表里，
 *       既不能移除也不能重复添加；</li>
 *   <li>其余设置页里的一级项都能勾，包括「网页地址 / 外观 / 诊断 / 保活 /
 *       文件与存储」这些带二级面板的项（勾上后菜单里点它就直接开那个面板）。</li>
 * </ul>
 *
 * <p>勾选结果按勾的先后顺序保存，菜单按这个顺序排列。
 */
final class MenuCustomSheet {

    private MenuCustomSheet() {
    }

    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        final List<MenuAllSheet.Item> all = MenuAllSheet.catalog(act);
        // 没有任何记录时，菜单用的是默认两项（关于 / 新手引导）；
        // 这里把它们先勾上，避免「明明菜单里有、这里却没勾」的割裂感。
        final Set<String> picked = new LinkedHashSet<>(Prefs.menuExtra(act));
        if (!Prefs.menuExtraChosen(act)) {
            for (String k : MenuAllSheet.DEFAULT_EXTRA) {
                picked.add(k);
            }
        }

        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        float r = ui.dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        FrameLayout handleWrap = new FrameLayout(act);
        handleWrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(24)));
        View handle = new View(act);
        handle.setBackground(ui.round(ui.col(M3.OUTLINE_VARIANT), 2));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ui.dp(32), ui.dp(4));
        hlp.gravity = Gravity.CENTER;
        handleWrap.addView(handle, hlp);
        handleWrap.setOnClickListener(v -> dialog.dismiss());
        root.addView(handleWrap);

        TextView t = ui.text("自定义菜单", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        t.setPadding(ui.dp(8), ui.dp(2), 0, ui.dp(4));
        root.addView(t);

        TextView hint = ui.text(
                "勾上的项会出现在菜单里，按勾选顺序排列。「打开控制后台」「赞赏作者」「设置」固定保留，不能移除。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(ui.dp(2), 1f);
        LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp2.setMargins(ui.dp(8), 0, ui.dp(8), ui.dp(12));
        root.addView(hint, hlp2);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = ui.column();
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout card = ui.column();
        card.setBackground(ui.card(18));
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) {
                View line = new View(act);
                line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
                llp.leftMargin = ui.dp(50);
                card.addView(line, llp);
            }
            card.addView(pickRow(act, ui, all.get(i), picked));
        }
        list.addView(card);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部：取消 / 保存
        LinearLayout btns = ui.row();
        btns.setGravity(Gravity.CENTER_VERTICAL);
        btns.setPadding(ui.dp(4), ui.dp(12), ui.dp(4), ui.dp(4));

        TextView reset = ui.text("恢复默认", Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
        reset.setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12));
        reset.setOnClickListener(v -> {
            // 直接落盘，别让用户以为点了没反应（以前只是把勾选重置在面板里，
            // 还得再按一次「保存」才生效）
            Set<String> d = new LinkedHashSet<>();
            for (String k : MenuAllSheet.DEFAULT_EXTRA) {
                d.add(k);
            }
            Prefs.setMenuExtra(act, d);
            dialog.dismiss();
            show(act, ui, host);
        });
        btns.addView(reset, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        btns.addView(new View(act), new LinearLayout.LayoutParams(0, ui.dp(1), 1f));

        TextView cancel = ui.text("取消", Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
        cancel.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        cancel.setOnClickListener(v -> dialog.dismiss());
        btns.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView save = ui.text("保存", Ui.SP_BODY_LG, M3.PRIMARY, true);
        save.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        save.setOnClickListener(v -> {
            Prefs.setMenuExtra(act, picked);
            dialog.dismiss();
            // 保存后直接回菜单，能立刻看到效果
            MenuSheet.show(act, ui, host);
        });
        btns.addView(save, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(btns);

        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                MenuAllSheet.show(act, ui, host);
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.92f);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(maxH, act.getResources().getDisplayMetrics().heightPixels));
        }
        Ui.clearSystemBarContrast(dialog.getWindow());
        dialog.show();
    }

    /** 一行：图标 + 标题 + 说明 + 勾选框。 */
    private static View pickRow(Activity act, Ui ui, final MenuAllSheet.Item it,
                                final Set<String> picked) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 二级项（key 带点）缩进一格，一眼看出它是上一项面板里的单个动作
        int left = it.key != null && it.key.contains(".") ? 40 : 16;
        row.setPadding(ui.dp(left), ui.dp(12), ui.dp(16), ui.dp(12));
        row.setClickable(true);
        row.setFocusable(true);
        Motion.press(row);

        if (it.icon != 0) {
            android.widget.ImageView ic = ui.icon(it.icon, M3.ON_SURFACE_VARIANT, 19);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19));
            ilp.rightMargin = ui.dp(16);
            row.addView(ic, ilp);
        }

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(texts, tlp);

        TextView t = ui.text(it.title, Ui.SP_TITLE, M3.ON_SURFACE, false);
        t.setSingleLine(true);
        texts.addView(t);

        String d = MenuAllSheet.desc(it.key);
        if (!d.isEmpty()) {
            TextView s = ui.text(d, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
            s.setMaxLines(1);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setLayoutParams(ui.matchWrap(2));
            texts.addView(s);
        }

        final android.widget.CheckBox cb = new android.widget.CheckBox(act);
        cb.setChecked(picked.contains(it.key));
        cb.setClickable(false);
        cb.setFocusable(false);
        try {
            cb.setButtonTintList(new android.content.res.ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{ui.col(M3.PRIMARY), ui.col(M3.OUTLINE)}));
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = ui.dp(8);
        row.addView(cb, clp);

        row.setOnClickListener(v -> {
            if (picked.contains(it.key)) {
                picked.remove(it.key);
                cb.setChecked(false);
            } else {
                picked.add(it.key);
                cb.setChecked(true);
            }
        });
        return row;
    }
}
