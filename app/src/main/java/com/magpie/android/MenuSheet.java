package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 原生菜单面板（原生首页与网页宿主共用）：三组数组 + 卡片渲染 + 底部弹层。 */
public final class MenuSheet {

    /** 菜单项点击回调：由宿主分发到具体动作。 */
    public interface Host {
        void onMenuAction(int group, int index, String title);
    }

    private MenuSheet() {
    }

    /**
     * 菜单弹层：3 项固定入口 + 用户在「设置 → 自定义菜单」里勾的项。
     *
     * <p>为什么这么改：原来一打开就是二十多张卡片，常用的那五六项被淹在中间，
     * 每次都要滚。现在固定项只有「打开控制后台 / 赞赏作者 / 设置」，
     * 其余由用户自己挑（默认勾上「关于 / 新手引导」，和改造前一致）。
     *
     * <p>固定三项刻意不可配置：前两个是最常用的动作，第三个是唯一能进到
     * 完整列表的入口，任何一个能删掉都会让用户把自己锁在外面。
     */
    static void show(final android.app.Activity act, final Ui ui, final Host host) {
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        float r = ui.dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // 拖拽条：整条可点，点一下关闭
        FrameLayout handleWrap = new FrameLayout(act);
        handleWrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(28)));
        View handle = new View(act);
        handle.setBackground(ui.round(ui.col(M3.OUTLINE_VARIANT), 2));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ui.dp(32), ui.dp(4));
        hlp.gravity = Gravity.CENTER;
        handleWrap.addView(handle, hlp);
        handleWrap.setOnClickListener(v -> dialog.dismiss());
        root.addView(handleWrap);

        TextView title = ui.text("菜单", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        title.setPadding(ui.dp(4), 0, 0, ui.dp(4));
        root.addView(title);

        TextView sub = ui.text("网关 " + Prefs.browserHost(act) + ":"
                        + GatewayService.gatewayPort(act) + " · 网页 "
                        + GatewayService.webPort(act),
                12.5f, M3.ON_SURFACE_VARIANT, false);
        sub.setPadding(ui.dp(4), 0, 0, ui.dp(12));
        root.addView(sub);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 固定三项 ----
        list.addView(menuCard(act, ui, R.drawable.ic_monitor_cog, "打开控制后台",
                MenuAllSheet.desc(MenuAllSheet.KEY_CONSOLE),
                () -> {
                    dialog.dismiss();
                    host.onMenuAction(0, 1, "打开控制后台");
                }));

        list.addView(menuCard(act, ui, R.drawable.ic_hand_heart, "赞赏作者",
                MenuAllSheet.desc(MenuAllSheet.KEY_DONATE),
                () -> {
                    dialog.dismiss();
                    host.onMenuAction(0, 0, "赞赏作者");
                }));

        list.addView(menuCard(act, ui, R.drawable.ic_settings, "设置",
                MenuAllSheet.desc(MenuAllSheet.KEY_SETTINGS),
                () -> {
                    dialog.dismiss();
                    MenuAllSheet.show(act, ui, host);
                }));

        // 固定第 4 项：后台保活中心。和上面三项一样不可自定义去掉 ——
        // 网关被杀是最高频的问题，这一页必须在随手够得到的地方。
        list.addView(menuCard(act, ui, R.drawable.ic_aperture, "后台保活中心",
                MenuAllSheet.desc("kacenter"),
                () -> {
                    dialog.dismiss();
                    KeepAliveCenter.show(act, ui, host);
                }));

        // ---- 用户勾的额外项（按勾选顺序） ----
        for (final MenuAllSheet.Item it : MenuAllSheet.menuExtras(act)) {
            Runnable run = () -> MenuAllSheet.perform(act, ui, host, dialog, it);
            if (it.hasSwitch) {
                Toggle sw = ui.toggle(false);
                sw.setChecked(Prefs.hideFromRecents(act));
                sw.setOnClickListener(v -> run.run());
                list.addView(menuCard(act, ui, it.icon, it.title,
                        MenuAllSheet.desc(it.key), run, sw));
            } else {
                list.addView(menuCard(act, ui, it.icon, it.title,
                        MenuAllSheet.desc(it.key), run));
            }
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            // 和 MenuAllSheet 一致：窗口铺到系统栏区域，否则弹层背景到导航条上沿
            // 就断了，露出后面被压暗的页面，看着「下灰上白」两截。
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            // 系统会在透明系统栏底下垫对比度遮罩，白底上显成黑边 —— 关掉。
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            }
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.88f);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(maxH, act.getResources().getDisplayMetrics().heightPixels));
        }
        dialog.show();
        // 系统栏图标跟着弹层底色翻黑白（弹层铺满了整个屏幕，图标画在我们这层上面）
        applySystemBarTint(act, ui);
    }

    /**
     * 系统栏图标跟着弹层底色翻黑白。
     *
     * <p>弹层铺满整个屏幕（含状态栏区域），状态栏图标画在我们这层上面，
     * 所以必须按我们的底色定，而不是按后面那个页面 —— 否则浅色弹层上
     * 会出现看不见的白图标。
     */
    private static void applySystemBarTint(Activity act, Ui ui) {
        try {
            int page = ui.pageBg();
            int lum = (((page >> 16) & 0xFF) * 299 + ((page >> 8) & 0xFF) * 587
                    + (page & 0xFF) * 114) / 1000;
            boolean light = lum > 140;
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (light && android.os.Build.VERSION.SDK_INT >= 23) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (light && android.os.Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            act.getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {
        }
    }

    /** 菜单里一张可点的卡片：图标底块 + 标题 + 说明，带描边和涟漪。 */
    static View menuCard(android.app.Activity act, Ui ui, int iconRes, String title, String sub, Runnable action) {
        return menuCard(act, ui, iconRes, title, sub, action, null);
    }

    /** 菜单行；trailing 非空时放在最右侧（如「隐藏最近任务」的开关）。 */
    static View menuCard(android.app.Activity act, Ui ui, int iconRes, String title, String sub, Runnable action, View trailing) {
        LinearLayout row = ui.row();
        // 卡片：近白底 + 22dp 圆角 + 不描边（浅色主题），靠明度和阴影分层
        GradientDrawable cardBg = ui.card(22);
        ui.clickable(row, cardBg);
        if (ui.style.elevationDp > 0) {
            row.setElevation(ui.dp(ui.style.elevationDp));
        } else {
            row.setElevation(ui.dp(1));
        }
        row.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = ui.dp(8);
        row.setLayoutParams(rlp);

        // 图标：柔和马卡龙渐变圆底 + 同色相单色符号（按功能语义分配色相）
        View iconBox = Pastel.iconBox(act, ui, iconRes, Pastel.hueFor(title), 40, 20);
        row.addView(iconBox, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(12);
        row.addView(texts, tlp);

        TextView t = ui.text(title, Ui.SP_TITLE, M3.ON_SURFACE, true);
        t.setSingleLine(true);
        texts.addView(t);

        TextView st = ui.text(sub, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        st.setLineSpacing(ui.dp(1.5f), 1f);
        st.setLayoutParams(ui.matchWrap(3));
        texts.addView(st);

        if (trailing != null) {
            LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trlp.leftMargin = ui.dp(8);
            trlp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(trailing, trlp);
        }

        row.setOnClickListener(v -> action.run());
        return row;
    }


}
