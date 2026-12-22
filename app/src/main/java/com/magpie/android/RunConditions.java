package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「运行条件」：识别当前手机品牌，逐项检查后台被限制的原因，并给出直接跳转的入口。
 *
 * <p>为什么要有它：网关被杀/被冻结的根因在各家 ROM 里都不一样（OPPO 的「睡眠待机优化」、
 * 小米的「省电策略」、华为的「应用启动管理」……），用户在自己手机里找不到那几项设置。
 * 这里把能自动查的查出来，查不到的写成品牌专属路径，配「去设置」一键跳过去。
 *
 * <p>查得到的（真正读取系统状态）：
 * <ul>
 *   <li>电池优化是否已豁免（PowerManager.isIgnoringBatteryOptimizations）</li>
 *   <li>通知是否开启（NotificationManager.areNotificationsEnabled）</li>
 *   <li>后台是否被系统限制（ActivityManager.isBackgroundRestricted，API 28+）</li>
 *   <li>系统省电模式是否打开</li>
 *   <li>网关前台服务当前是否在运行</li>
 * </ul>
 * 查不到的（各家私有开关，没有公开 API）：「自启动」「关联启动」「后台运行」——
 * 这些只能给路径让用户自己确认。
 */
final class RunConditions {

    /** 0 = 已满足；1 = 有问题；2 = 查不到，需要用户自己确认。 */
    static final int OK = 0, WARN = 1, UNKNOWN = 2;

    static final class Check {
        final String name;
        int state;
        String hint;
        Intent action;
        String actionLabel;

        Check(String name, int state, String hint) {
            this.name = name;
            this.state = state;
            this.hint = hint;
        }
    }

    private RunConditions() {
    }

    // ------------------------------------------------------------------
    // 机型识别
    // ------------------------------------------------------------------

    static String brandOf() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        if (m.isEmpty()) {
            return "Android";
        }
        return m.substring(0, 1).toUpperCase(Locale.US) + m.substring(1);
    }

    static String deviceLabel() {
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        return brandOf() + " " + model + " · Android " + Build.VERSION.RELEASE;
    }

    /** 按品牌给「后台保活」的具体设置路径。 */
    static String[] brandGuide() {
        String b = brandOf().toLowerCase(Locale.US);
        if (b.contains("oppo") || b.contains("realme") || b.contains("oneplus")
                || b.contains("oplus")) {
            return new String[]{
                    "① 设置 → 电池 → 应用耗电管理 → magpie：允许后台运行 / 自启动 / 关联启动",
                    "② 设置 → 电池 → 更多设置 → 睡眠待机优化：关闭（或把 magpie 加入不受限制）",
                    "③ 设置 → 电池 → 应用速冻：把 magpie 移出速冻名单",
                    "④ 多任务界面下拉 magpie 卡片（或点 ⋮）→ 锁定",
            };
        }
        if (b.contains("xiaomi") || b.contains("redmi") || b.contains("poco")) {
            return new String[]{
                    "① 设置 → 应用 → magpie → 省电策略：无限制",
                    "② 同一页 → 允许自启动 / 允许后台活动",
                    "③ 通知栏长按 magpie 的常驻通知 → 锁定",
                    "④ 多任务界面下拉 magpie 卡片 → 锁定",
            };
        }
        if (b.contains("huawei") || b.contains("honor")) {
            return new String[]{
                    "① 设置 → 电池 → 应用启动管理 → magpie：改成「手动管理」",
                    "② 手动管理里打开：允许自启动 / 允许关联启动 / 允许后台活动",
                    "③ 多任务界面下拉 magpie 卡片 → 锁定",
            };
        }
        if (b.contains("vivo") || b.contains("iqoo")) {
            return new String[]{
                    "① 设置 → 电池 → 后台高耗电 → magpie：允许",
                    "② 设置 → 应用与权限 → 权限管理 → 自启动 → magpie：打开",
                    "③ 多任务界面下拉 magpie 卡片 → 锁定",
            };
        }
        if (b.contains("samsung")) {
            return new String[]{
                    "① 设置 → 电池 → 后台使用限制 → 将 magpie 加入「永不休眠的应用」",
                    "② 设置 → 应用程序 → magpie → 电池 → 不受限制",
            };
        }
        return new String[]{
                "① 设置 → 应用 → magpie → 电池 / 省电：设为「无限制」",
                "② 允许自启动、允许后台活动",
                "③ 多任务界面锁定 magpie，避免被一键清理",
        };
    }

    // ------------------------------------------------------------------
    // 检查项
    // ------------------------------------------------------------------

    private static Intent appDetails(Context ctx) {
        try {
            return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + ctx.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } catch (Throwable t) {
            return null;
        }
    }

    static List<Check> checks(Context ctx) {
        List<Check> out = new ArrayList<>();

        // 1) 电池优化豁免
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean ok = Build.VERSION.SDK_INT >= 23 && pm != null
                    && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            Check c = new Check("电池优化已豁免", ok ? OK : WARN,
                    ok ? "系统不会因为省电把网关杀掉"
                            : "系统还在「优化」本应用，息屏一段时间可能被限制");
            if (!ok) {
                try {
                    c.action = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + ctx.getPackageName()));
                    c.actionLabel = "去豁免";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 2) 通知
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean ok = nm != null && nm.areNotificationsEnabled();
            Check c = new Check("通知权限", ok ? OK : WARN,
                    ok ? "常驻通知能正常显示（保活的关键）"
                            : "通知被关了，前台服务会被降级，后台更容易被杀");
            if (!ok) {
                try {
                    c.action = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.actionLabel = "去开启";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 3) 系统是否限制了后台（API 28+）
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager)
                        ctx.getSystemService(Context.ACTIVITY_SERVICE);
                boolean restricted = am != null && am.isBackgroundRestricted();
                Check c = new Check("系统后台限制", restricted ? WARN : OK,
                        restricted ? "系统把这个应用的后台限制住了，切走就会被停"
                                : "系统没有对本应用做后台限制");
                if (restricted) {
                    c.action = appDetails(ctx);
                    c.actionLabel = "去设置";
                }
                out.add(c);
            } catch (Throwable ignored) {
            }
        }

        // 4) 省电模式
        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean saver = pm != null && pm.isPowerSaveMode();
            Check c = new Check("省电模式", saver ? WARN : OK,
                    saver ? "系统开着省电模式，会限制后台网络和唤醒"
                            : "没开省电模式");
            if (saver) {
                try {
                    c.action = new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.actionLabel = "去设置";
                } catch (Throwable ignored) {
                }
            }
            out.add(c);
        } catch (Throwable ignored) {
        }

        // 5) 网关前台服务
        boolean ready = GatewayService.isReady();
        boolean alive = GatewayService.isAlive();
        boolean starting = GatewayService.isStarting();
        String gwHint;
        int gwState;
        if (ready) {
            gwState = OK;
            gwHint = "网关正在运行";
        } else if (starting) {
            gwState = WARN;
            gwHint = "网关正在启动，稍等一会儿";
        } else if (alive) {
            gwState = WARN;
            gwHint = "进程还在但网关没起来，去「重启网关」试试";
        } else {
            gwState = WARN;
            gwHint = "网关没有在运行";
        }
        out.add(new Check("网关状态", gwState, gwHint));

        // 6) 悬浮球保活（能查）
        boolean ball = Prefs.ballEnabled(ctx);
        out.add(new Check("悬浮球保活", ball ? OK : UNKNOWN,
                ball ? "已开启，系统不太容易把它当成纯后台进程"
                        : "没开。设了无限制仍被杀时，加个悬浮球通常能稳住（菜单 → 保活）"));

        // 7~9) 各家私有开关：查不到，只能给路径
        Check auto = new Check("自启动 / 关联启动", UNKNOWN,
                "系统不提供查询接口，只能自己看一眼下面这行的路径是否已允许");
        auto.action = appDetails(ctx);
        auto.actionLabel = "去应用设置";
        out.add(auto);

        Check kill = new Check("最近任务勿划掉", UNKNOWN,
                "从多任务里划掉会直接停掉网关；可开启「隐藏最近任务」防止手滑");
        out.add(kill);

        Check module = new Check("后台保活模块", UNKNOWN,
                "国产系统限制太狠时，装 LSPosed 保活模块能显著改善（菜单 → 关于 里有下载）");
        out.add(module);

        return out;
    }

    // ------------------------------------------------------------------
    // 界面
    // ------------------------------------------------------------------

    static void show(final Activity act, final Ui ui) {
        show(act, ui, null);
    }

    /** @param host 返回设置页时要用它分发点击；为 null 时返回键只关掉本页。 */
    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // 返回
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
            if (host != null) {
                MenuAllSheet.show(act, ui, host);
            }
        });
        bar.addView(backHit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = ui.text("运行条件", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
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

        // 机型
        TextView dev = ui.text(deviceLabel(), 13, M3.ON_SURFACE_VARIANT, false);
        dev.setPadding(ui.dp(8), 0, 0, ui.dp(8));
        list.addView(dev);

        // 检查结果
        List<Check> list2 = checks(act);
        LinearLayout card = ui.column();
        card.setBackground(ui.card(18));
        for (int i = 0; i < list2.size(); i++) {
            if (i > 0) {
                card.addView(divider(act, ui));
            }
            card.addView(checkRow(act, ui, dialog, list2.get(i)));
        }
        LinearLayout.LayoutParams clp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        list.addView(card, clp2);

        // 品牌专属路径
        TextView gh = ui.text("按你这台手机，需要确认这些", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, true);
        gh.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.setMargins(ui.dp(8), ui.dp(16), 0, ui.dp(8));
        list.addView(gh, glp);

        LinearLayout guide = ui.column();
        guide.setBackground(ui.card(18));
        guide.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        for (String line : brandGuide()) {
            TextView t = ui.text(line, Ui.SP_BODY, M3.ON_SURFACE, false);
            t.setLineSpacing(ui.dp(4), 1f);
            t.setLayoutParams(ui.matchWrap(6));
            guide.addView(t);
        }
        LinearLayout.LayoutParams glp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        list.addView(guide, glp2);

        TextView tip = ui.text("每次更新 App（尤其是卸载重装过的）都要回来重新看一遍 —— "
                + "很多系统会在应用更新后把这些权限重置成默认值。", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(4), 1f);
        LinearLayout.LayoutParams tlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp2.setMargins(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(8));
        list.addView(tip, tlp2);

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                if (host != null) {
                    MenuAllSheet.show(act, ui, host);
                }
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        Ui.clearSystemBarContrast(dialog.getWindow());
        dialog.show();
    }

    private static View divider(Activity act, Ui ui) {
        View line = new View(act);
        line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(50);
        line.setLayoutParams(lp);
        return line;
    }

    private static View checkRow(final Activity act, final Ui ui, final Dialog parent,
                                 final Check c) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12));

        // 状态点：绿=OK、橙=有问题、灰=查不到
        int color = c.state == OK ? M3.TERTIARY
                : c.state == WARN ? M3.ERROR : M3.OUTLINE_VARIANT;
        View dot = new View(act);
        dot.setBackground(ui.round(ui.col(color), 999));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dlp.rightMargin = ui.dp(12);
        dlp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(dot, dlp);

        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView name = ui.text(c.name, Ui.SP_TITLE, M3.ON_SURFACE, false);
        texts.addView(name);
        TextView hint = ui.text(c.hint, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(ui.dp(1.5f), 1f);
        hint.setLayoutParams(ui.matchWrap(2));
        texts.addView(hint);

        if (c.action != null) {
            TextView go = ui.text(c.actionLabel == null ? "去设置" : c.actionLabel,
                    Ui.SP_BODY, M3.PRIMARY, true);
            go.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            go.setOnClickListener(v -> {
                try {
                    act.startActivity(c.action);
                } catch (Throwable t) {
                    try {
                        act.startActivity(new Intent(Settings.ACTION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) {
                    }
                }
            });
            LinearLayout.LayoutParams glp = ui.wrap();
            glp.leftMargin = ui.dp(8);
            row.addView(go, glp);
        }
        return row;
    }
}
