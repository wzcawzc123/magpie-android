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

/** 原生菜单面板（原生首页与网页宿主共用）：三组数组 + 卡片渲染 + 底部弹层。 */
public final class MenuSheet {

    /** 菜单项点击回调：由宿主分发到具体动作。 */
    public interface Host {
        void onMenuAction(int group, int index, String title);
    }

    private MenuSheet() {
    }

    static void show(final android.app.Activity act, final Ui ui, final Host host) {
        // 第一组就是「打开控制后台」——最常用的一条，压在最上面，不用翻。
        final String[] groups = {"控制台", "网关", "插件", "更新", "其他"};
        final String[][] titles = {
                {"赞赏作者", "打开控制后台", "界面主题", "错误诊断", "AI 排查端口",
                        "布局/字体大小"},
                {"重启网关", "悬浮球保活", "保活策略实验室", "查看日志", "复制网关地址",
                        "安装 Antigravity CLI", "固定网关当前访问密钥（K值）", "隐藏最近任务（防误删）",
                        "设备兼容性", "自定义顶栏"},
                {"导入本地插件", "插件 Chrome 登录", "文件管理器", "存储分析"},
                {"检查 magpie 更新", "检查 App 更新", "更新设置"},
                {"复制网页登录链接", "用浏览器打开", "设置", "关于", "新手引导"},
        };
        final String[][] subs = {
                {"微信赞赏码 + 支付宝收款码；纯属自愿，不构成任何服务承诺",
                        "magpie 自己的完整网页界面：插件、脱敏、同步备份都在这里",
                        "原版 / 玻璃 / 仪器 / 墨 / 天光 五套观感，选完立刻生效",
                        "收集全局现场：日志、插件加载错误、流量归属、外部连接、进程资源，发作者排查",
                        "本机开一个诊断端口，手机上的 AI 软件或电脑都能直接连上来查",
                        "整站布局与字号：小 / 适中 / 大 / 自适应，选完立刻生效"},
                {"先停再起，改过密钥或配置后用得上",
                        "设了无限制仍被系统掐断？加个悬浮球通常就不断了（图标/大小可调）",
                        "诊断后台被冻结的原因，可一键设无限制（需 root）；含自动恢复/防冻结开关",
                        "网关最后写下的三百行输出", "把 …:3425/v1 复制到剪贴板",
                        "给 Antigravity 供应商装 CLI（下载约65MB，约 200MB 磁盘占用）；装好后去供应商页点重试登录",
                        "把当前的 k 锁住，之后不会自动变化（清除 App 数据除外）；用于固定网页访问链接",
                        "开启后，最近任务里看不到 magpie，防手滑划掉；想回 App 从桌面图标进",
                        "看本机能不能跑插件运行时，不能的话给出原因",
                        "选顶栏显示哪几个胶囊：精简网关 / 插件 / 局域网 / 控制后台"},
                {"从手机存储选文件夹，拷进沙箱并交给 magpie",
                        "粘贴 Marvis 回调 / E2Sci / ChatExcel 网页登录，都在这里",
                        "浏览、导入、删除、复制 magpie HOME 目录里的文件",
                        "删旧版 Bun、更新包残留、可重建的索引，实测能腾出几百 MB"},
                {"拉 GitHub 上的新版二进制，不用重装 APK", "下载新版 APK 并调系统安装器",
                        "内核与壳软件各自的稳定/测试渠道和更新源"},
                {"带 k= 的完整网页地址，粘到浏览器里直接登进去（绕过登录页）",
                        "交给系统浏览器，方便用电脑上的工具看",
                        "端口、局域网访问、外观与开机启动",
                        "官方仓库、移植作者与许可证",
                        "看一遍怎么用：长按图标自定义顶栏、打开控制后台"},
        };
        final int[][] icons = {
                // 控制台：赞赏 / 控制后台 / 界面主题 / 错误诊断 / AI 排查端口
                {R.drawable.ic_hand_heart, R.drawable.ic_monitor_cog,
                        R.drawable.ic_layout_dashboard, R.drawable.ic_stethoscope,
                        R.drawable.ic_bot, R.drawable.ic_layout_dashboard},
                // 网关：重启 / 悬浮球 / 保活实验室 / 日志 / 复制地址 / 安装 Antigravity CLI / 固定K / 隐藏 / 兼容 / 顶栏
                {R.drawable.ic_rotate_cw, R.drawable.ic_aperture,
                        R.drawable.ic_flask_conical, R.drawable.ic_file_text, R.drawable.ic_copy,
                        R.drawable.ic_download, R.drawable.ic_copy, R.drawable.ic_aperture,
                        R.drawable.ic_battery, R.drawable.ic_layout_dashboard},
                // 插件：导入 / 粘贴回调 / 文件管理器 / 存储分析 / E2Sci / ChatExcel 网页登录
                {R.drawable.ic_folder, R.drawable.ic_external_link,
                        R.drawable.ic_folder_open, R.drawable.ic_trash_2},
                // 更新：检查内核 / 检查App / 更新设置
                {R.drawable.ic_download, R.drawable.ic_arrow_down_to_line,
                        R.drawable.ic_settings_2},
                // 其他：复制登录链接 / 浏览器 / 设置 / 关于
                {R.drawable.ic_link, R.drawable.ic_external_link,
                        R.drawable.ic_settings, R.drawable.ic_info, R.drawable.ic_hand_heart},
        };

        // 「隐藏最近任务」的说明随开关状态动态显示（菜单一次性构建时读一次 Prefs）
        subs[1][7] = Prefs.hideFromRecents(act)
                ? "已开启 · 最近任务里不显示 magpie"
                : "关闭 · 开启后最近任务里看不到 magpie，防手滑划掉";

        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        float r = ui.dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(10), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // 拖拽条：整条可点，点一下关闭（用户反馈「小横条应该能关弹窗」）
        FrameLayout handleWrap = new FrameLayout(act);
        LinearLayout.LayoutParams hwlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(28));
        handleWrap.setLayoutParams(hwlp);
        View handle = new View(act);
        GradientDrawable hb = ui.round(ui.col(M3.OUTLINE_VARIANT), 2);
        handle.setBackground(hb);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ui.dp(32), ui.dp(4));
        hlp.gravity = Gravity.CENTER;
        handleWrap.addView(handle, hlp);
        handleWrap.setOnClickListener(v -> dialog.dismiss());
        root.addView(handleWrap);

        TextView title = ui.text("菜单", 21, M3.ON_SURFACE, true);
        title.setPadding(ui.dp(4), 0, 0, ui.dp(4));
        root.addView(title);

        TextView sub = ui.text("网关 " + Prefs.browserHost(act) + ":"
                        + GatewayService.gatewayPort(act) + " · 网页 "
                        + GatewayService.webPort(act),
                12.5f, M3.ON_SURFACE_VARIANT, false);
        sub.setPadding(ui.dp(4), 0, 0, ui.dp(10));
        root.addView(sub);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int g = 0; g < titles.length; g++) {
            TextView gh = ui.text(groups[g], 11.5f, M3.ON_SURFACE_VARIANT, true);
            gh.setLetterSpacing(0.06f);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.setMargins(ui.dp(6), ui.dp(12), 0, ui.dp(6));
            list.addView(gh, glp);

            for (int i = 0; i < titles[g].length; i++) {
                final int gg = g, ii = i;
                Runnable run = () -> {
                    dialog.dismiss();
                    host.onMenuAction(gg, ii, titles[gg][ii]);
                };
                // 「隐藏最近任务」这一行右侧带一个开关（其余项不加）
                if (g == 1 && i == 7) {
                    android.widget.Switch sw = new android.widget.Switch(act);
                    sw.setChecked(Prefs.hideFromRecents(act));
                    sw.setClickable(true);
                    try {
                        int blue = ui.col(M3.PRIMARY);   // 主题蓝
                        int red = ui.col(M3.ERROR);       // 红
                        android.content.res.ColorStateList track =
                                new android.content.res.ColorStateList(
                                        new int[][]{
                                                {android.R.attr.state_checked},
                                                {-android.R.attr.state_checked}},
                                        new int[]{blue, red});
                        sw.setTrackTintList(track);          // 打开=蓝、关闭=红
                        sw.setThumbTintList(
                                android.content.res.ColorStateList.valueOf(0xFFFFFFFF)); // thumb 白色
                    } catch (Exception ignored) {
                    }
                    sw.setOnClickListener(v -> run.run());
                    list.addView(menuCard(act, ui, icons[g][i], titles[g][i], subs[g][i], run, sw));
                } else {
                    list.addView(menuCard(act, ui, icons[g][i], titles[g][i], subs[g][i], run));
                }
            }
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.88f);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(maxH, act.getResources().getDisplayMetrics().heightPixels));
        }
        dialog.show();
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
        rlp.bottomMargin = ui.dp(9);
        row.setLayoutParams(rlp);

        // 图标：柔和马卡龙渐变圆底 + 同色相单色符号（按功能语义分配色相）
        View iconBox = Pastel.iconBox(act, ui, iconRes, Pastel.hueFor(title), 40, 20);
        row.addView(iconBox, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(12);
        row.addView(texts, tlp);

        TextView t = ui.text(title, 15.5f, M3.ON_SURFACE, true);
        t.setSingleLine(true);
        texts.addView(t);

        TextView st = ui.text(sub, 12.5f, M3.ON_SURFACE_VARIANT, false);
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
