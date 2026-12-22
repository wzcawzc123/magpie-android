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
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 完整设置页：把原来挤在菜单弹层里的二十多项收进来。
 *
 * <p>为什么这么改：菜单弹层一打开就是二十多张卡片，日常只用到其中五六项，
 * 其余全在挡路。现在菜单默认只留 3 项固定入口（打开控制后台 / 赞赏作者 / 设置），
 * 其余由用户自己挑（设置 → 自定义菜单）。
 *
 * <p>样式对齐系统设置页的惯例：分组的白卡片 + 行内一条细分隔线，行是
 * 「线性图标 + 标题 + 右侧箭头」，比大卡片密得多，一屏能看十几项。
 *
 * <p>功能重合的项在这里已经合并过，点进去是二级小面板，不再各占一行：
 * <ul>
 *   <li>网页地址 → 复制登录链接 / 用浏览器打开</li>
 *   <li>外观 → 界面主题 / 布局与字号</li>
 *   <li>诊断 → 错误诊断 / AI 排查端口</li>
 *   <li>保活 → 悬浮球 / 保活策略实验室</li>
 *   <li>文件与存储 → 文件管理器 / 存储分析</li>
 *   <li>检查更新 → 内核 + App 一起查（原来两个入口）</li>
 * </ul>
 */
final class MenuAllSheet {

    /** 菜单里永远存在的三项：不能移除，也不需要勾选。 */
    static final String KEY_CONSOLE = "console";
    static final String KEY_DONATE = "donate";
    static final String KEY_SETTINGS = "settings";

    /** 默认勾选的额外菜单项（对齐改造前那 5 项）。 */
    static final String[] DEFAULT_EXTRA = {"about", "guide"};

    private MenuAllSheet() {
    }

    /** 一级行：点一下要么直接执行，要么开02级面板。 */
    static final class Item {
        final String key;
        final int icon;
        final String title;
        final String value;          // 右侧数值（如开关状态），可空
        final boolean hasSwitch;     // 右侧放开关而不是箭头
        final Item[] children;       // 非空 = 二级面板
        final int group, index;      // children 为空时的分发坐标
        final String actionTitle;    // 分发时回传给宿主
        /**
         * 点下去会不会跳到另一个页面（Activity）。
         *
         * <p>会跳页的项**不能**先把弹层关掉，否则用户从那边返回时直接落到
         * 主界面、回不到这个列表（实测反馈）。
         */
        final boolean keepsSheet;

        /**
         * 标题下面的小字说明（可空）。
         *
         * <p>为什么单独加：开关类的行原来只有标题 + 开关，用户看不出这个
         * 开关到底影响什么。这里有说明的行会把标题和小字竖着排。
         */
        String subtitle;

        /** 链式设置副标题。 */
        Item withSub(String sub) {
            this.subtitle = sub;
            return this;
        }

        Item(String key, int icon, String title, String value, boolean hasSwitch,
             Item[] children, int group, int index, String actionTitle, boolean keepsSheet) {
            this.key = key;
            this.icon = icon;
            this.title = title;
            this.value = value;
            this.hasSwitch = hasSwitch;
            this.children = children;
            this.group = group;
            this.index = index;
            this.actionTitle = actionTitle;
            this.keepsSheet = keepsSheet;
        }

        /** 留在本页弹层里的动作（弹窗、开关、复制之类）。 */
        static Item act(String key, int icon, int group, int index, String title) {
            return new Item(key, icon, title, null, false, null, group, index, title, false);
        }

        /** 会跳到别的页面的动作：不关弹层，返回时还在这里。 */
        static Item nav(String key, int icon, int group, int index, String title) {
            return new Item(key, icon, title, null, false, null, group, index, title, true);
        }

        static Item sub(String key, int icon, String title, Item... kids) {
            return new Item(key, icon, title, null, false, kids, 0, 0, title, false);
        }
    }

    /** 一个分组：标题 + 若干行。 */
    static final class Section {
        final String title;
        final Item[] items;

        Section(String title, Item... items) {
            this.title = title;
            this.items = items;
        }
    }

    /** 菜单卡片上的一句话说明（自定义菜单里勾上的项在菜单里也要有说明）。 */
    static String desc(String key) {
        switch (key) {
            case "console":
                return "magpie 自己的完整网页界面：插件、脱敏、同步备份都在这里";
            case "donate":
                return "微信赞赏码 + 支付宝收款码；纯属自愿，不构成任何服务承诺";
            case "settings":
                return "全部功能入口：网关、插件、更新、外观、诊断都在这里";
            case "webaddr":
                return "复制带 k= 的网页登录地址，或用系统浏览器打开";
            case "webaddr.copy":
                return "把带 k= 的完整网页地址复制到剪贴板";
            case "webaddr.browser":
                return "交给系统浏览器打开";
            case "look.theme":
                return "换界面主题（原版 / 玻璃 / 仪器 / 墨 / 天光）";
            case "look.layout":
                return "整站布局与字号";
            case "diag.error":
                return "收集全局现场，发作者排查";
            case "diag.port":
                return "本机开一个诊断端口给 AI 软件连";
            case "ballonly":
                return "开启桌面悬浮球：图标、大小、位置、能否拖出屏幕都在这一页";
            case "keepalive.ball":
                return "悬浮球保活，图标与大小可调";
            case "keepalive.lab":
                return "诊断后台被冻结的原因";
            case "runcond2":
                return "体检后台保活：按机型列出还差哪些权限没给，一键跳到设置";
            case "files.manager":
                return "浏览、导入、删除 HOME 里的文件";
            case "files.storage":
                return "删旧版 Bun、更新包残留等可重建内容";
            case "look":
                return "界面主题与布局字号，选完立刻生效";
            case "diag":
                return "错误诊断与 AI 排查端口";
            case "menu":
                return "挑哪些按钮出现在菜单里；打开控制后台、赞赏作者、设置固定保留";
            case "skillmcp":
                return "把资源库里的技能开放为 MCP 工具，支持 MCP 的 Agent 连接本机或同一局域网后可按需读取，无需复制技能文件";
            case "lan":
                return "同一 Wi-Fi 下的其他设备可以连上这台手机的网关";
            case "kacenter":
                return "保活总控：防冻结通道、Root 三档、权限实测、网关状态都在这一页";
            case "runcond":
                return "体检后台保活：按机型列出还差哪些权限没给，一键跳到设置";
            case "restart":
                return "先停再起，改过密钥或配置后用得上";
            case "keepalive":
                return "悬浮球与保活策略实验室";
            case "log":
                return "网关最后写下的三百行输出";
            case "copyaddr":
                return "把 …:3425/v1 复制到剪贴板";
            case "lockkey":
                return "把当前的 k 锁住，之后不会自动变化";
            case "hiderecent":
                return "开启后最近任务里看不到 magpie，防手滑划掉";
            case "topline":
                return "选顶栏显示哪几个胶囊";
            case "compat":
                return "检查内核、bun 运行时和 App 版本，缺的能在这里直接补";
            case "agy":
                return "给 Antigravity 供应商装 CLI";
            case "importplugin":
                return "从手机存储选文件夹或压缩包，拷进沙箱并交给 magpie";
            case "chromelogin":
                return "粘贴 Marvis 回调 / E2Sci / ChatExcel 网页登录";
            case "files":
                return "文件管理器与存储分析";
            case "backup":
                return "把配置打包导出到手机，或从 zip 恢复；不含插件本体与缓存";
            case "webbrowser":
                return "如果后台页面打不开请开启";
            case "update":
                return "查这个 App 的新版本（APK），有新的直接下";
            case "kernelupdate":
                return "查 magpie 内核的新版本，更新后不用重装 App";
            case "updatesettings":
                return "内核与 App 各自的稳定/测试渠道和更新源";
            case "appsettings":
                return "端口、局域网访问、后台释放与开机启动";
            case "about":
                return "官方仓库、移植作者与许可证";
            case "guide":
                return "看一遍怎么用：长按图标自定义顶栏、打开控制后台";
            default:
                return "";
        }
    }

    /** 设置页的所有分组。自定义菜单也从这里取目录。 */
    static Section[] sections(Activity act) {
        boolean hideOn = Prefs.hideFromRecents(act);
        return new Section[]{
                new Section("控制台",
                        Item.nav(KEY_CONSOLE, R.drawable.ic_monitor_cog, 0, 1, "打开控制后台"),
                        // 逃生口：旧版系统 WebView 渲染后台页会排版错乱，
                        // 而同一地址用浏览器打开正常。打开这个开关后，
                        // 所有「打开控制后台」的操作都交给系统浏览器。
                        new Item("webbrowser", R.drawable.ic_external_link,
                                "控制后台跳转浏览器",
                                Prefs.backendInBrowser(act) ? "已开启" : "关闭",
                                true, null, 6, 3, "控制后台跳转浏览器", false)
                                .withSub("后台页面打不开时打开这个开关："
                                        + "软件里所有打开控制后台的操作都改用系统浏览器"),
                        Item.act(KEY_DONATE, R.drawable.ic_hand_heart, 0, 0, "赞赏作者"),
                        Item.sub("webaddr", R.drawable.ic_link, "网页地址",
                                Item.act("webaddr.copy", R.drawable.ic_copy, 4, 0, "复制网页登录链接"),
                                Item.act("webaddr.browser", R.drawable.ic_external_link, 4, 1, "用浏览器打开")),
                        Item.sub("look", R.drawable.ic_layout_dashboard, "外观",
                                Item.act("look.theme", R.drawable.ic_layout_dashboard, 0, 2, "界面主题"),
                                Item.act("look.layout", R.drawable.ic_layout_dashboard, 0, 5, "布局/字体大小")),
                        Item.sub("diag", R.drawable.ic_stethoscope, "诊断",
                                Item.act("diag.error", R.drawable.ic_stethoscope, 0, 3, "错误诊断"),
                                Item.act("diag.port", R.drawable.ic_bot, 0, 4, "AI 排查端口")),
                        // 按压缩动的触感开关。有人不喜欢震动，给个总开关。
                        // 复用 lan / hiderecent 那套 Item 开关模式（带 Group/Index）。
                        new Item("haptic", R.drawable.ic_zap, "触感反馈",
                                Prefs.hapticOn(act) ? "已开启" : "关闭", true, null, 6, 1,
                                "触感反馈", false),
                        // 只有设置页里能进（菜单里不需要再放一个「自定义菜单」入口）
                        Item.act("menu", R.drawable.ic_layout_dashboard, 6, 0, "自定义菜单")),

                new Section("网关",
                        Item.act("runcond2", R.drawable.ic_battery, 8, 0, "运行条件"),
                        Item.act("restart", R.drawable.ic_rotate_cw, 1, 0, "重启网关"),
                        new Item("lan", R.drawable.ic_external_link, act.getString(R.string.settings_lan),
                                Prefs.lan(act) ? "已开启" : "关闭", true, null, 0, 0,
                                "允许局域网访问", false),
                        Item.act("ballonly", R.drawable.ic_aperture, 1, 1, "悬浮球"),
                        Item.act("kacenter", R.drawable.ic_shield_check, 9, 0, "后台保活中心"),
                        Item.act("keepalive.lab", R.drawable.ic_flask_conical, 1, 2, "保活策略实验室"),
                        Item.act("log", R.drawable.ic_file_text, 1, 3, "查看日志"),
                        Item.act("copyaddr", R.drawable.ic_copy, 1, 4, "复制网关地址"),
                        Item.act("lockkey", R.drawable.ic_copy, 1, 6, "固定访问密钥（K值）"),
                        new Item("hiderecent", R.drawable.ic_aperture, "隐藏最近任务",
                                hideOn ? "已开启" : "关闭", true, null, 1, 7, "隐藏最近任务", false),
                        Item.act("topline", R.drawable.ic_layout_dashboard, 1, 9, "自定义顶栏"),
                        Item.act("compat", R.drawable.ic_battery, 1, 8, "运行环境检查"),
                        Item.act("agy", R.drawable.ic_download, 1, 5, "安装 Antigravity CLI")),

                new Section("技能",
                        new Item("skillmcp", R.drawable.ic_package, "MCP 技能服务",
                                Prefs.skillMcpEnabled(act) ? "已开启" : "关闭",
                                false, null, 10, 0, "MCP 技能服务", false)
                                .withSub("把资源库里的技能开放为 MCP 工具，支持 MCP 的 Agent 连接本机或同一局域网后可按需读取，无需复制技能文件")),

                new Section("插件",
                        Item.act("importplugin", R.drawable.ic_folder, 2, 0, "导入本地插件"),
                        Item.act("chromelogin", R.drawable.ic_external_link, 2, 1, "插件 Chrome 登录"),
                        Item.sub("files", R.drawable.ic_folder_open, "文件与存储",
                                Item.act("files.manager", R.drawable.ic_folder, 2, 2, "文件管理器"),
                                Item.act("files.storage", R.drawable.ic_folder_open, 2, 3, "存储分析"))),

                new Section("备份",
                        Item.nav("backup", R.drawable.ic_folder_open, 7, 0, "备份与恢复")),

                new Section("更新与系统",
                        // 又拆回两行了：合并那次点一次会同时弹两个窗口（一个 App、
                        // 一个内核），用户分不清在看哪个；而且两者更新渠道、
                        // 失败原因完全不同，混在一起没法判断该换哪个源。
                        Item.nav("update", R.drawable.ic_download, 5, 0, "检查 App 更新"),
                        Item.nav("kernelupdate", R.drawable.ic_download, 5, 1, "检查内核更新"),
                        Item.nav("updatesettings", R.drawable.ic_settings_2, 3, 2, "更新设置"),
                        Item.nav("appsettings", R.drawable.ic_settings, 4, 2, "App 设置"),
                        Item.act("about", R.drawable.ic_info, 4, 3, "关于"),
                        Item.act("guide", R.drawable.ic_hand_heart, 4, 4, "新手引导")),
        };
    }

    /** 可以放进菜单的候选（除三个固定项之外的全部一级项）。 */
    /**
     * 可勾选的全部项：一级项 + 二级面板里的单独项。
     *
     * <p>为什么要展开子项：像「网页地址」这种合并成一行的，用户可能只想要其中
     * 一个动作（比如只要「复制链接」不要「用浏览器打开」）。展开后可以单独勾。
     */
    static List<Item> catalog(Activity act) {
        List<Item> out = new ArrayList<>();
        for (Section s : sections(act)) {
            for (Item it : s.items) {
                if (KEY_CONSOLE.equals(it.key) || KEY_DONATE.equals(it.key)
                        || KEY_SETTINGS.equals(it.key) || "kacenter".equals(it.key)
                        || "runcond2".equals(it.key)
                        || "menu".equals(it.key)) {
                    continue;   // 固定项 / 只在设置页出现的项，不参与自定义
                }
                out.add(it);
                if (it.children != null) {
                    for (Item c : it.children) {
                        if (c.key != null && !c.key.isEmpty()) {
                            out.add(c);
                        }
                    }
                }
            }
        }
        return out;
    }

    static Item byKey(Activity act, String key) {
        for (Item it : catalog(act)) {
            if (it.key.equals(key)) {
                return it;
            }
        }
        return null;
    }

    /**
     * 菜单里要显示的额外项：按用户勾的顺序，去掉已经失效的 key。
     *
     * <p>没有任何勾选记录时用默认两项，避免升级后菜单突然只剩 3 项。
     */
    static List<Item> menuExtras(Activity act) {
        Set<String> saved = Prefs.menuExtra(act);
        List<String> keys = new ArrayList<>();
        if (!Prefs.menuExtraChosen(act)) {
            // 从没配过：给和改造前一致的默认两项
            for (String k : DEFAULT_EXTRA) {
                keys.add(k);
            }
        } else {
            // 配过就完全按用户的选择来 —— 包括「一个都不勾」
            keys.addAll(new LinkedHashSet<>(saved));
        }
        List<Item> out = new ArrayList<>();
        for (String k : keys) {
            Item it = byKey(act, k);
            if (it != null) {
                // 父项（面板）已经勾了，就不再重复列它的子项
                if (k.contains(".")) {
                    String parent = k.substring(0, k.indexOf('.'));
                    if (keys.contains(parent)) {
                        continue;
                    }
                }
                out.add(it);
            }
        }
        return out;
    }

    /** 执行一行：面板类开二级，其它直接分发。菜单卡片和设置页共用这一份。 */
    static void perform(Activity act, Ui ui, MenuSheet.Host host, Dialog parent, Item it) {
        if (it.children != null) {
            if (parent != null) {
                parent.dismiss();
            }
            showSub(act, ui, host, it.title, it.children);
            return;
        }
        // 跳页的项不关弹层：从那边返回时还停在这个列表上，不会一下被弹回主界面
        if (parent != null && !it.keepsSheet) {
            parent.dismiss();
        }
        host.onMenuAction(it.group, it.index, it.actionTitle);
    }

    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        // 全屏页：不要圆角。原来那套「底部弹层 + 圆角 + 拖拽条」是给两三项的小面板用的，
        // 二十多项塞进去还留 8% 的空白很奇怪。
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // 标题行：左箭头「返回」回菜单（用户对设置页的预期就是能退回去）
        LinearLayout bar = ui.row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, ui.dp(2), 0, ui.dp(8));
        android.widget.ImageView back = ui.icon(R.drawable.ic_chevron_right, M3.ON_SURFACE, 20);
        back.setRotation(180f);
        LinearLayout backHit = ui.row();
        backHit.setGravity(Gravity.CENTER);
        backHit.setPadding(ui.dp(4), ui.dp(8), ui.dp(12), ui.dp(8));
        backHit.setClickable(true);
        backHit.setFocusable(true);
        backHit.addView(back, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        backHit.setOnClickListener(v -> {
            dialog.dismiss();
            MenuSheet.show(act, ui, host);
        });
        bar.addView(backHit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = ui.text("设置", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(4);
        bar.addView(title, tlp);
        root.addView(bar);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = ui.column();
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        boolean first = true;
        for (Section s : sections(act)) {
            TextView gh = ui.text(s.title, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, true);
            gh.setLetterSpacing(0.06f);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.setMargins(ui.dp(8), ui.dp(first ? 2 : 14), 0, ui.dp(8));
            first = false;
            list.addView(gh, glp);

            LinearLayout card = ui.column();
            card.setBackground(ui.card(18));
            if (ui.style.elevationDp > 0) {
                card.setElevation(ui.dp(ui.style.elevationDp));
            }
            for (int i = 0; i < s.items.length; i++) {
                if (i > 0) {
                    View line = new View(act);
                    line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
                    LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
                    llp.leftMargin = ui.dp(50);
                    card.addView(line, llp);
                }
                card.addView(row(act, ui, dialog, host, s.items[i]));
            }
            list.addView(card);
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 返回键：回菜单，而不是把整个流程关掉
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            // DOWN 也要吃掉：只吃 UP 的话，DOWN 那一下会先走 Dialog 默认的 cancel()，
            // 弹层已经关了，UP 再来就没意义了。
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                MenuSheet.show(act, ui, host);
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            // 弹层是不透明内容 + 透明窗口。系统栏区域由身后的 Activity 绘制，
            // 系统会在透明导航条/状态栏底下垫一层「对比度遮罩」，白底上就成黑边。
            // 显式关掉它，系统栏才真的透出我们的底色。
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            }
            // 铺到状态栏下面（含状态栏区域）：否则顶部那一条会露着被压暗的
            // 上层页面，看起来「上灰下白」两截。状态栏图标继续画在我们这层上面。
            //
            // 两个 flag 缺一不可：
            //  · LAYOUT_IN_SCREEN  窗口不再被系统栏「挤」到中间
            //  · LAYOUT_NO_LIMITS  允许窗口越出边界铺到导航条下面
            //    主题里 windowIsFloating=true，只加前者底部仍会留一条缝。
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
        // 打开设置页时和 magpie 对一次局域网开关：
        // 用户可能在 magpie 网页里改过，以那边为准回写壳（和旧设置页的行为一致）。
        syncLanFromMagpie(act);
        // 让内容从状态栏下面开始，而不是被状态栏压住
        root.setPadding(ui.dp(16),
                MainActivity.barHeightOf(act, "status_bar_height") + ui.dp(10),
                ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));
        // 状态栏图标跟着页面底色翻黑白：浅色页用深色图标，深色页用浅色图标。
        // 弹层铺满了整个屏幕（含状态栏区域），图标画在我们这层上面，所以必须按
        // 我们的底色来定，而不是按后面那个页面的底色。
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

    /** 读一份 /api/settings 快照；读不到返回 null。 */
    private static org.json.JSONObject settingsSnapshot(Activity act) {
        MagpieApi.Result r = MagpieApi.get(act, "/api/settings?last=1",
                MagpieApi.CONNECT_MS, MagpieApi.READ_MS);
        return r.ok() ? r.json() : null;
    }

    /**
     * 打开设置页时对一次：magpie 网页里改过局域网共享的话，以那边为准回写壳。
     *
     * <p>为什么保留这个：开关搬到了这里，但 magpie 网页那边也有一份。两边不同步时
     * 以 magpie 为准（它才是真正决定要不要对外服务的那个）。
     *
     * <p>例外：壳这边刚有过用户操作（{@link LanSync#hasPending()}），说明是我们刚
     * 推过去、还没落盘，这时不能用旧值覆盖。
     */
    private static void syncLanFromMagpie(final Activity act) {
        if (LanSync.hasPending()) {
            return;
        }
        final boolean shell = Prefs.lan(act);
        Thread t = new Thread(() -> {
            Boolean now = null;
            boolean consistent = true;
            try {
                // settings.lan 与「实际是否对外监听」不一致时（onNetwork=true 但 lan=false），
                // 说明 MAGPIE_ADDR 还是旧的、改完还没重启。这种中间态不能拿来覆盖壳 ——
                // 否则用户刚在壳里关掉，一进设置页又被网页的旧状态翻回去。
                org.json.JSONObject st = settingsSnapshot(act);
                if (st != null) {
                    boolean lan = st.optBoolean("lan", false);
                    boolean onNet = st.optBoolean("onNetwork", false);
                    consistent = (lan == onNet);
                    now = lan;
                }
            } catch (Throwable ignored) {
            }
            if (now == null || !consistent || now == shell) {
                return;
            }
            final boolean v = now;
            // 只回写壳这一侧；不反向推，避免和网页来回打架
            Prefs.setLan(act, v);
            act.runOnUiThread(() -> Toast.makeText(act,
                    v ? "已按 magpie 的设置开启局域网共享"
                            : "magpie 里的局域网共享是关的，已同步",
                    Toast.LENGTH_SHORT).show());
        }, "magpie-lan-read");
        t.setDaemon(true);
        t.start();
    }

    /** 一行：线性图标 + 标题 + 右侧（数值 / 开关 / 箭头）。 */
    private static View row(final Activity act, final Ui ui, final Dialog parent,
                            final MenuSheet.Host host, final Item it) {
        LinearLayout r = ui.row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        r.setClickable(true);
        r.setFocusable(true);
        Motion.press(r);

        if (it.icon != 0) {
            android.widget.ImageView ic = ui.icon(it.icon, M3.ON_SURFACE_VARIANT, 19);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19));
            ilp.rightMargin = ui.dp(16);
            r.addView(ic, ilp);
        }

        TextView t = ui.text(it.title, Ui.SP_TITLE, M3.ON_SURFACE, false);
        final LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (it.subtitle != null && !it.subtitle.isEmpty()) {
            // 标题 + 小字竖排，小字用说明色、不抢标题
            LinearLayout col = ui.column();
            t.setSingleLine(true);
            col.addView(t, ui.matchWrap());
            TextView st = ui.text(it.subtitle, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
            st.setLineSpacing(ui.dp(2), 1f);
            col.addView(st, ui.matchWrap(2));
            r.addView(col, tlp);
        } else {
            t.setSingleLine(true);
            r.addView(t, tlp);
        }

        if (it.hasSwitch) {
            final boolean isLan = "lan".equals(it.key);
            Toggle sw = ui.toggle(false);
            final boolean isHaptic = "haptic".equals(it.key);
            final boolean isWebBrowser = "webbrowser".equals(it.key);
            sw.setChecked(isLan ? Prefs.lan(act)
                    : isHaptic ? Prefs.hapticOn(act)
                    : isWebBrowser ? Prefs.backendInBrowser(act)
                    : Prefs.hideFromRecents(act));
            sw.setOnClickListener(v -> {
                if (isLan) {
                    // 局域网要两边一起写：壳决定下次启动的绑定地址（MAGPIE_ADDR），
                    // magpie 决定它自己的 settings.lan。
                    //
                    // 关键：光改 settings.lan 不够。内核 0.1.6011 起，真正决定
                    // 「是否对外监听」的是启动时传的 MAGPIE_ADDR，而它只在下一次
                    // 启动时才读。不重启的话 magpie 网页会显示：
                    //   「MAGPIE_ADDR=0.0.0.0:3425 让网关在网络上监听，与这里的设置无关」
                    // 并把那个开关锁成灰色 —— 用户看到的就是「软件关了、网页还开着」。
                    boolean now = !Prefs.lan(act);
                    LanSync.set(act, now);
                    // MCP 技能服务的监听地址跟随「允许局域网访问」：同步重开
                    try {
                        SkillMcp.sync(act);
                    } catch (Throwable ignored) {
                    }
                    sw.setChecked(now);
                    android.widget.Toast.makeText(act,
                            now ? "已开启局域网共享，正在重启网关生效"
                                    : "已关闭局域网共享，正在重启网关生效",
                            android.widget.Toast.LENGTH_SHORT).show();
                    // 绑定地址变了必须重启才生效；LanSync 的 POST 已经在跑，
                    // 稍等一下让它先落地，再重启（重启会重新读 Prefs.lan）。
                    act.getWindow().getDecorView().postDelayed(
                            () -> GatewayService.restart(act), 900);
                    return;
                }
                // 触感反馈开关：只改壳的偏好，立刻生效，不需要重启 / 弹窗
                if (isWebBrowser) {
                    boolean now = !Prefs.backendInBrowser(act);
                    Prefs.setBackendInBrowser(act, now);
                    sw.setChecked(now);
                    Toast.makeText(act, now
                                    ? "已开启：控制后台改用系统浏览器打开"
                                    : "已关闭：控制后台在 App 内打开",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                if ("haptic".equals(it.key)) {
                    boolean now = !Prefs.hapticOn(act);
                    Prefs.setHapticOn(act, now);
                    sw.setChecked(now);
                    // 打开时马上震一下作为示例，关掉时就不震了
                    if (now) {
                        Motion.haptic(sw);
                    }
                    return;
                }
                parent.dismiss();
                host.onMenuAction(it.group, it.index, it.actionTitle);
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = ui.dp(8);
            r.addView(sw, slp);
            r.setOnClickListener(v -> sw.performClick());
            return r;
        }

        if (it.value != null && !it.value.isEmpty()) {
            TextView v = ui.text(it.value, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            v.setSingleLine(true);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = ui.dp(8);
            r.addView(v, vlp);
        }

        android.widget.ImageView chev = ui.icon(R.drawable.ic_chevron_right,
                M3.ON_SURFACE_VARIANT, 15);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15));
        clp.leftMargin = ui.dp(8);
        r.addView(chev, clp);

        r.setOnClickListener(v -> perform(act, ui, host, parent, it));
        return r;
    }

    /** 二级小面板：同一个弹层样式，只列这一组里的两三个动作。 */
    static void showSub(final Activity act, final Ui ui,
                        final MenuSheet.Host host, String title, final Item[] kids) {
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

        TextView t = ui.text(title, Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        t.setPadding(ui.dp(8), ui.dp(2), 0, ui.dp(12));
        root.addView(t);

        LinearLayout card = ui.column();
        card.setBackground(ui.card(18));
        for (int i = 0; i < kids.length; i++) {
            if (i > 0) {
                View line = new View(act);
                line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
                llp.leftMargin = ui.dp(16);
                card.addView(line, llp);
            }
            final Item it = kids[i];
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            row.setClickable(true);
            row.setFocusable(true);
            TextView label = ui.text(it.actionTitle, Ui.SP_TITLE, M3.ON_SURFACE, false);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            android.widget.ImageView chev = ui.icon(R.drawable.ic_chevron_right,
                    M3.ON_SURFACE_VARIANT, 15);
            row.addView(chev, new LinearLayout.LayoutParams(ui.dp(15), ui.dp(15)));
            row.setOnClickListener(v -> {
                dialog.dismiss();
                host.onMenuAction(it.group, it.index, it.actionTitle);
            });
            card.addView(row);
        }
        root.addView(card);

        // 返回键：回到设置列表，不回主界面
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                show(act, ui, host);
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }
}
