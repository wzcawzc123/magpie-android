package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * 「后台保活中心」：把保活相关的东西收在一页里。
 *
 * <p>页面结构照搬 All-in（xunianooo/All-in）的保活中心，但每一项都接我们自己的实现：
 * 静音音频走 {@link SilentAudio}、无障碍通道走 {@link AccessibilityKeepAlive}、
 * 悬浮球走 {@link FloatingBall}、自检走 {@link GatewayService}、15 分钟巡检走 {@link AutoRevive}、
 * Root 三档走 {@link KeepAliveRoot}。
 */
final class KeepAliveCenter {

    private KeepAliveCenter() {
    }

    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        // ---- 顶栏 ----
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
        bar.addView(backHit);
        TextView title = ui.text("后台保活中心", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(4);
        bar.addView(title, tlp);

        final TextView selfCheck = ui.text("立即自检", Ui.SP_BODY, M3.ON_PRIMARY, true);
        selfCheck.setGravity(Gravity.CENTER);
        selfCheck.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        selfCheck.setBackground(ui.round(ui.col(M3.PRIMARY), 999));
        selfCheck.setClickable(true);
        bar.addView(selfCheck);
        root.addView(bar);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout list = ui.column();
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Hero ----
        LinearLayout hero = ui.column();
        hero.setBackground(ui.card(20));
        hero.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        hero.addView(ui.text("KEEP-ALIVE CENTER", Ui.SP_TINY, M3.PRIMARY, true));
        TextView h1 = ui.text("让网关在后台活下来", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        LinearLayout.LayoutParams h1lp = ui.matchWrap(4);
        h1lp.topMargin = ui.dp(8);
        hero.addView(h1, h1lp);
        TextView h2 = ui.text("系统权限或省电策略没放行时，切出前台就容易断连。下面按「能不能自动查」"
                + "分开列，查不到的给路径让你手动确认。", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        h2.setLineSpacing(ui.dp(2), 1f);
        hero.addView(h2, ui.matchWrap(12));

        LinearLayout stats = ui.row();
        stats.addView(statCell(act, ui, "异常停滞",
                Prefs.runAbnormalLog(act).isEmpty() ? "0 次"
                        : Prefs.runAbnormalLog(act).split("\n").length + " 次", "累计"), statLp(ui, 8));
        stats.addView(statCell(act, ui, "唤醒锁",
                SilentAudio.isRunning() ? "音频保活" : "按需", "策略"), statLp(ui, 8));
        stats.addView(statCell(act, ui, "健康探测",
                Prefs.kaLastProbeAt(act) == 0 ? "未测"
                        : (Prefs.kaLastProbeOk(act) ? "HTTP 200" : "失败"), "最近"), statLp(ui, 0));
        hero.addView(stats, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addFull(list, hero);

        // ---- 保活策略实验室（原 PowerLab 直接并进来，不再单独开一页）----
        list.addView(sectionTitle(act, ui, "保活策略实验室", "按需开启"));
        PowerLab.buildInto(act, ui, list);

        // ---- 桌面悬浮球（实验室里没有，单独留一格）----
        list.addView(sectionTitle(act, ui, "桌面悬浮球", "实验"));
        LinearLayout ch = card(act, ui);
        ch.addView(switchRow(act, ui,
                "桌面悬浮球",
                "保留桌面悬浮身份，适合极限后台管控机型；无悬浮窗权限时会引导授权",
                Prefs.ballEnabled(act),
                on -> {
                    Prefs.setBallEnabled(act, on);
                    if (on && !FloatingBall.canDraw(act)) {
                        FloatingBall.requestPermission(act);
                    }
                    try {
                        FloatingBall.sync(act);
                    } catch (Throwable ignored) {
                    }
                }));
        addFull(list, ch);

        // ---- 掉线提示 ----
        list.addView(sectionTitle(act, ui, "掉线提示", "可关"));
        LinearLayout tipCard = card(act, ui);
        tipCard.addView(switchRow(act, ui,
                "网关掉线时弹窗提醒",
                "网关被系统清掉、或回到前台发现没在运行时会弹一次。关掉后不再提醒；开着时点「知道了」也会当天不再弹",
                Prefs.keepAliveTipOn(act),
                on -> Prefs.setKeepAliveTipOn(act, on)));
        addFull(list, tipCard);

        // ---- Root 完全保活 ----
        list.addView(sectionTitle(act, ui, "Root 完全保活", "可选 · 需 root"));
        LinearLayout rc = card(act, ui);
        final TextView rootState = ui.text("未检测", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        rootState.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(2));
        rc.addView(rootState);
        rc.addView(actionRow(act, ui,
                "档位 A · 系统级白名单",
                "Doze 白名单 + AppOps 后台全放行 + 待机分桶拉高 · 零常驻零额外耗电",
                "应用", v -> {
                    toast(act, "正在应用…");
                    KeepAliveRoot.applyWhitelist(act, (ok, msg) ->
                            act.runOnUiThread(() -> {
                                if (alive(act)) {
                                    toast(act, ok ? "已应用白名单" : "执行失败：" + msg);
                                }
                            }));
                }));
        rc.addView(divider(act, ui));
        rc.addView(actionRow(act, ui,
                "档位 B · 独立守护进程",
                "脱离 App 独立运行；网关进程没了或被杀冻结，20 秒内自动拉起/解冻",
                KeepAliveRoot.watcherRunning(act) ? "停止守护" : "启动守护", v -> {
                    final Runnable reopen = () -> {
                        dialog.dismiss();
                        // 心跳文件可能有延迟，稍等一下再重建，否则按钮文字还是旧的
                        act.getWindow().getDecorView().postDelayed(
                                () -> KeepAliveCenter.show(act, ui, host), 400);
                    };
                    if (KeepAliveRoot.watcherRunning(act)) {
                        KeepAliveRoot.stopWatcher(act, (ok, msg) -> act.runOnUiThread(() -> {
                            if (alive(act)) {
                                toast(act, msg);
                                reopen.run();   // 重建页面，按钮文字跟着变
                            }
                        }));
                    } else {
                        toast(act, "正在启动…");
                        KeepAliveRoot.startWatcher(act, (ok, msg) -> act.runOnUiThread(() -> {
                            if (alive(act)) {
                                toast(act, msg);
                                reopen.run();
                            }
                        }));
                    }
                }));
        rc.addView(divider(act, ui));
        rc.addView(actionRow(act, ui,
                "档位 C · 开机自启模块",
                "向 Magisk / KernelSU / APatch 装开机模块，解决重启后自启动被拦",
                "安装模块", v -> {
                    try {
                        act.startActivity(new Intent(Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://wwbcx.lanzout.com/ix8bu4j3d1qh"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable ignored) {
                    }
                }));
        rc.addView(actionRow(act, ui,
                "检测 Root", "点一下看当前是否有 root 授权", "检测", v ->
                        KeepAliveRoot.detectAsync(act, name -> act.runOnUiThread(() ->
                                rootState.setText(name.isEmpty() ? "未检测到 root（或未授权）"
                                        : "已检测到 root：" + name)))));
        addFull(list, rc);

        // ---- 系统权限与限制实测 ----
        list.addView(sectionTitle(act, ui, "系统权限与限制实测", "自动读取"));
        LinearLayout pc = card(act, ui);
        List<RunConditions.Check> checks = RunConditions.checks(act);
        boolean first = true;
        for (RunConditions.Check c : checks) {
            if (!first) {
                pc.addView(divider(act, ui));
            }
            first = false;
            pc.addView(permRow(act, ui, c));
        }
        // 精确闹钟
        boolean exact = canScheduleExact(act);
        pc.addView(divider(act, ui));
        RunConditions.Check ex = new RunConditions.Check("精确闹钟权限（定时拉活）",
                exact ? RunConditions.OK : RunConditions.WARN,
                exact ? "已授权，定时自检能按点跑" : "未授权时 Android 12+ 会大幅推迟后台定时自检");
        if (!exact && Build.VERSION.SDK_INT >= 31) {
            try {
                // 编译目标是 android-30，常量与 API 用字面量 / 反射，避免编译期找不到
                ex.action = new Intent("android.settings.REQUEST_SCHEDULE_EXACT_ALARM",
                        android.net.Uri.parse("package:" + act.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ex.actionLabel = "去授权";
            } catch (Throwable ignored) {
            }
        }
        pc.addView(permRow(act, ui, ex));
        // 后台流量
        RunConditions.Check data = new RunConditions.Check("后台流量权限",
                backgroundDataAllowed(act) ? RunConditions.OK : RunConditions.WARN,
                backgroundDataAllowed(act) ? "允许后台正常联网"
                        : "系统限制了后台流量，息屏后网关连不上上游");
        pc.addView(divider(act, ui));
        pc.addView(permRow(act, ui, data));
        addFull(list, pc);

        // ---- 本地网关服务状态 ----
        list.addView(sectionTitle(act, ui, "本地网关服务状态", "实时"));
        LinearLayout sc = card(act, ui);
        sc.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        TextView st = ui.text(gatewayStatusText(act), 12, M3.ON_SURFACE_VARIANT, false);
        st.setLineSpacing(ui.dp(4), 1f);
        sc.addView(st);
        addFull(list, sc);

        TextView note = ui.text("说明：自检成功只代表「这一刻」网关可用，不保证系统之后不冻结它。"
                + "国产系统限制太狠时，建议上 Root 档位或装保活模块。", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        note.setLineSpacing(ui.dp(2), 1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(8));
        list.addView(note, nlp);

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 立即自检
        selfCheck.setOnClickListener(v -> {
            selfCheck.setText("自检中…");
            new Thread(() -> {
                boolean ok;
                try {
                    ok = GatewayService.gatewayIsOursPublic(act, GatewayService.webPort(act));
                } catch (Throwable t) {
                    ok = false;
                }
                final boolean okf = ok;
                Prefs.setKaProbe(act, okf);
                act.runOnUiThread(() -> {
                    if (act.isFinishing() || (Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) {
                        return;
                    }
                    selfCheck.setText("立即自检");
                    toast(act, okf ? "网关正常（HTTP 200）" : "网关无响应，去「重启网关」试试");
                    st.setText(gatewayStatusText(act));
                });
            }).start();
        });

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

    // ------------------------------------------------------------------
    // 组件
    // ------------------------------------------------------------------

    interface OnToggle {
        void on(boolean checked);
    }

    private static View sectionTitle(Activity act, Ui ui, String text, String tail) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(ui.dp(8), ui.dp(16), ui.dp(8), ui.dp(8));
        TextView t = ui.text(text, Ui.SP_BODY_LG, M3.ON_SURFACE, true);
        row.addView(t, ui.weight(1));
        if (tail != null) {
            TextView p = ui.text(tail, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
            row.addView(p);
        }
        LinearLayout wrap = ui.column();
        wrap.addView(row, lp);
        return wrap;
    }

    private static void addFull(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (parent.getResources().getDisplayMetrics().density * 6);
        parent.addView(v, lp);
    }

    private static LinearLayout card(Activity act, Ui ui) {
        LinearLayout c = ui.column();
        c.setBackground(ui.card(18));
        return c;
    }

    /** 统计格：等分宽度 + 右侧间距（最后一个传 0）。 */
    private static LinearLayout.LayoutParams statLp(Ui ui, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = ui.dp(rightMarginDp);
        return lp;
    }

    private static View statCell(Activity act, Ui ui, String label, String value, String caption) {
        LinearLayout box = ui.column();
        box.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_LOWEST), 14));
        box.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        // 宽度/权重由调用方 addView 时的 LayoutParams 决定，这里不再自设（会被覆盖）
        box.addView(ui.text(value, Ui.SP_SUBTITLE, M3.ON_SURFACE, true));
        TextView l = ui.text(label, Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
        l.setLayoutParams(ui.matchWrap(1));
        box.addView(l);
        return box;
    }

    private static View switchRow(Activity act, Ui ui, String title, String desc,
                                  boolean checked, final OnToggle cb) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(ui.text(title, Ui.SP_BODY_LG, M3.ON_SURFACE, false));
        TextView d = ui.text(desc, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        d.setLineSpacing(ui.dp(1.5f), 1f);
        d.setLayoutParams(ui.matchWrap(2));
        texts.addView(d);

        Toggle sw = ui.toggle(false);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, v) -> cb.on(v));
        row.addView(sw, ui.wrap());
        return row;
    }

    private static View actionRow(Activity act, Ui ui, String title, String desc,
                                  String label, View.OnClickListener onClick) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(ui.text(title, Ui.SP_BODY_LG, M3.ON_SURFACE, false));
        TextView d = ui.text(desc, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        d.setLineSpacing(ui.dp(1.5f), 1f);
        d.setLayoutParams(ui.matchWrap(2));
        texts.addView(d);

        TextView btn = ui.text(label, Ui.SP_BODY, M3.ON_PRIMARY, true);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        btn.setBackground(ui.round(ui.col(M3.PRIMARY), 999));
        btn.setClickable(true);
        btn.setOnClickListener(onClick);
        LinearLayout.LayoutParams blp = ui.wrap();
        blp.leftMargin = ui.dp(8);
        row.addView(btn, blp);
        return row;
    }

    private static View permRow(Activity act, Ui ui, final RunConditions.Check c) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12));

        int color = c.state == RunConditions.OK ? M3.TERTIARY
                : c.state == RunConditions.WARN ? M3.ERROR : M3.OUTLINE_VARIANT;
        View dot = new View(act);
        dot.setBackground(ui.round(ui.col(color), 999));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dlp.rightMargin = ui.dp(12);
        dlp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(dot, dlp);

        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(ui.text(c.name, Ui.SP_BODY_LG, M3.ON_SURFACE, false));
        TextView hint = ui.text(c.hint, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(ui.dp(1.5f), 1f);
        hint.setLayoutParams(ui.matchWrap(1));
        texts.addView(hint);

        if (c.action != null) {
            TextView go = ui.text(c.actionLabel == null ? "去设置" : c.actionLabel,
                    Ui.SP_BODY, M3.PRIMARY, true);
            go.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            go.setOnClickListener(v -> {
                try {
                    act.startActivity(c.action);
                } catch (Throwable ignored) {
                }
            });
            LinearLayout.LayoutParams glp = ui.wrap();
            glp.leftMargin = ui.dp(8);
            row.addView(go, glp);
        }
        return row;
    }

    private static View divider(Activity act, Ui ui) {
        View line = new View(act);
        line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(16);
        line.setLayoutParams(lp);
        return line;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    static boolean canScheduleExact(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) {
            return true;
        }
        try {
            android.app.AlarmManager am =
                    (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return false;
            }
            java.lang.reflect.Method m = android.app.AlarmManager.class
                    .getMethod("canScheduleExactAlarms");
            return Boolean.TRUE.equals(m.invoke(am));
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean backgroundDataAllowed(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT < 24) {
                return true;
            }
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm == null
                    || cm.getRestrictBackgroundStatus()
                    != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED;
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean accessibilityEnabled(Context ctx) {
        try {
            int enabled = Settings.Secure.getInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            if (enabled != 1) {
                return false;
            }
            String flat = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null || flat.trim().isEmpty()) {
                return false;
            }
            ComponentName target = new ComponentName(ctx, AccessibilityKeepAlive.class);
            String full = target.flattenToString();
            String shortName = target.flattenToShortString();
            TextUtils.SimpleStringSplitter sp = new TextUtils.SimpleStringSplitter(':');
            sp.setString(flat);
            while (sp.hasNext()) {
                String e = sp.next();
                if (full.equalsIgnoreCase(e) || shortName.equalsIgnoreCase(e)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void openAccessibilitySettings(Activity act) {
        try {
            act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            toast(act, "找到 magpie 的「无障碍防冻结」并开启");
        } catch (Throwable t) {
            toast(act, "打不开无障碍设置，请手动进 设置 → 无障碍");
        }
    }

    static String gatewayStatusText(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("服务运行：").append(GatewayService.isAlive() ? "是" : "否");
        sb.append(" · 就绪：").append(GatewayService.isReady() ? "是" : "否");
        if (GatewayService.isStarting()) {
            sb.append(" · 启动中");
        }
        sb.append('\n');
        sb.append("端口：网关 ").append(GatewayService.gatewayPort(ctx))
                .append(" · 网页 ").append(GatewayService.webPort(ctx)).append('\n');
        // 配置目录：换包类型时数据会落到不同位置，写出来用户自己能判断。
        sb.append("配置目录：").append(InstallMismatch.statusLine(ctx)).append('\n');
        sb.append("重启次数：").append(Prefs.kaRestartCount(ctx)).append('\n');
        sb.append("静音音频：").append(SilentAudio.isRunning()
                ? (SilentAudio.isYielding() ? "让路中" : "运行中") : "关").append('\n');
        sb.append("无障碍通道：").append(AccessibilityKeepAlive.isConnected() ? "已连接" : "未连接").append('\n');
        sb.append("独立守护：").append(KeepAliveRoot.watcherRunning(ctx) ? "运行中" : "未开").append('\n');
        long at = Prefs.kaLastProbeAt(ctx);
        if (at > 0) {
            long sec = Math.max(0, (System.currentTimeMillis() - at) / 1000);
            sb.append("上次探测：").append(sec).append(" 秒前 · ")
                    .append(Prefs.kaLastProbeOk(ctx) ? "HTTP 200" : "失败");
        } else {
            sb.append("上次探测：未测");
        }
        return sb.toString();
    }

    private static boolean alive(Activity act) {
        return act != null && !act.isFinishing()
                && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed());
    }

    private static void toast(Context ctx, String s) {
        try {
            android.widget.Toast.makeText(ctx, s, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }
}
