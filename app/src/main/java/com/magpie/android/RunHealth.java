package com.magpie.android;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 后台被杀 / 被冻结的检测与提示。
 *
 * <p><b>怎么判断「上次是被系统杀的」</b>：正常退出（返回键、切主题重建、用户主动关掉）
 * 都会走 {@code onDestroy}，在那里把 {@code run_clean_exit} 置 true；进程被系统
 * 直接回收则拿不到 onDestroy，标志会停在 false。下次启动时读这个标志就知道
 * 「上一次没有好好结束」—— 十有八九是被杀了。
 *
 * <p><b>怎么判断「切回来时被冻结」</b>：离开前台超过 5 分钟再回来，先探一次
 * {@code /api/state}；连不上但内核进程还活着（{@code isAlive()} 为真），说明进程
 * 还在、只是被系统冻住了或者被切了网络。
 *
 * <p>两种情况都弹一个有品牌路径的对话框，并给「去检查」直达 {@link RunConditions}。
 * 为避免骚扰：同一种提示 6 小时内最多一次。
 */
final class RunHealth {

    private RunHealth() {
    }

    /** 启动时调（onCreate 里，setContentView 之后）。 */
    static void onLaunch(final NativeHome host) {
        final boolean wasClean = Prefs.runCleanExit(host);
        final long lastStop = Prefs.runLastStopAt(host);
        final long now = System.currentTimeMillis();

        // 先标记「本会话还没正常结束」，再判断上一次；
        // 同时把「上一次是否正常」存成只读结论，供诊断包展示（不受本会话中间态影响）
        Prefs.setRunCleanExit(host, false);
        Prefs.setRunLastExitClean(host, wasClean);

        if (wasClean || lastStop <= 0) {
            return;   // 上次正常退出 / 从没记录过（首装首启）
        }
        if (now - lastStop > 24L * 3600 * 1000) {
            return;   // 隔太久，别翻旧账
        }
        // 先记一条「异常退出」，不管这次弹不弹（诊断包里要用）
        recordAbnormal(host, lastStop, now);

        if (now - Prefs.runKillNoticeAt(host) < 6L * 3600 * 1000) {
            return;
        }
        Prefs.setRunKillNoticeAt(host, now);
        host.uiHandlerPostDelayed(() -> {
            if (!host.isFinishing() && !host.isDestroyed()) {
                showKilled(host);
            }
        }, 2600);
    }

    /**
     * 记一条异常退出：时间、版本、后台时长、当时内存。
     *
     * <p>写进 prefs，由「错误诊断」的 info.txt 读出来展示 —— 用户报「老是被杀」时，
     * 诊断包里直接能看到频率和当时的进程大小，不用再猜。
     */
    private static void recordAbnormal(NativeHome host, long lastStop, long now) {
        try {
            String ver = "?";
            int code = 0;
            try {
                android.content.pm.PackageInfo pi = host.getPackageManager()
                        .getPackageInfo(host.getPackageName(), 0);
                ver = pi.versionName == null ? "?" : pi.versionName;
                code = pi.versionCode;
            } catch (Throwable ignored) {
            }
            long memKb = Prefs.runLastStopMemKb(host);
            long durMin = Math.max(0, (now - lastStop) / 60000L);
            String dur = durMin >= 60
                    ? (durMin / 60) + " 小时 " + (durMin % 60) + " 分"
                    : durMin + " 分钟";
            String when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                    java.util.Locale.US).format(new java.util.Date(lastStop));
            String mem = memKb > 0 ? (memKb / 1024) + " MB" : "未知";
            Prefs.appendRunAbnormal(host, when + " · v" + ver + " (" + code
                    + ") · 当时内存 " + mem + " · 后台存活 " + dur);
        } catch (Throwable ignored) {
        }
    }

    /** 回到前台时调（onResume 末尾）：隔了很久回来，探一次网关。 */
    static void onForeground(final NativeHome host) {
        final long lastStop = Prefs.runLastStopAt(host);
        if (lastStop <= 0) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (now - lastStop < 5L * 60 * 1000) {
            return;   // 只离开了一小会儿，正常
        }
        if (now - Prefs.runFreezeNoticeAt(host) < 6L * 3600 * 1000) {
            return;
        }
        host.bg(() -> {
            boolean ok;
            try {
                ok = GatewayService.gatewayIsOursPublic(host, GatewayService.webPort(host));
            } catch (Throwable t) {
                ok = false;
            }
            // 网关正在启动 / 刚被重启时不报：那不是「被冻结」，是正常流程
            final boolean down = !ok && !GatewayService.isStarting()
                    && !GatewayService.isReady();
            host.post(() -> {
                if (!down || host.isFinishing() || host.isDestroyed()) {
                    return;
                }
                // 进程还在却没响应 = 大概率被冻结；进程不在 = 被杀
                boolean alive = GatewayService.isAlive();
                Prefs.setRunFreezeNoticeAt(host, System.currentTimeMillis());
                showFrozen(host, alive);
            });
        });
    }

    // ------------------------------------------------------------------

    private static void showKilled(final NativeHome host) {
        show(host,
                "上次网关是被系统清掉的",
                "离开 App 之后，这个进程没有正常结束（被系统回收，或者 App 崩了），网关跟着中断。\n\n"
                        + "你这台是 " + RunConditions.deviceLabel() + "。\n"
                        + "把下面几项设置好，就能明显减少被清：",
                true);
    }

    private static void showFrozen(final NativeHome host, boolean alive) {
        show(host,
                alive ? "网关可能被系统冻结了" : "回到前台时网关没在运行",
                (alive
                        ? "进程还在，但网关没响应——多半是息屏后被系统冻住或切断了后台网络。\n\n"
                        : "进程已经不在了，息屏期间被系统回收。\n\n")
                        + "你这台是 " + RunConditions.deviceLabel() + "。建议检查：",
                true);
    }

    private static void show(final NativeHome host, String title, String body,
                             boolean withGuide) {
        final Activity act = host;
        // 总开关关掉、或今天已经点过「知道了」→ 直接不弹，不再打扰
        if (Prefs.keepAliveTipMutedToday(act)) {
            AppTrace.add("runhealth", "跳过掉线提示（已关闭或今天已确认）：" + title);
            return;
        }
        final Ui ui = host.ui;
        final android.app.Dialog dlg = new android.app.Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        float r = ui.dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(ui.dp(20), ui.dp(20), ui.dp(20),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        TextView t = ui.text(title, Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        root.addView(t);

        TextView d = ui.text(body, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        d.setLineSpacing(ui.dp(4), 1f);
        d.setLayoutParams(ui.matchWrap(10));
        root.addView(d);

        if (withGuide) {
            LinearLayout guide = ui.column();
            guide.setBackground(ui.card(16));
            guide.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
            for (String line : RunConditions.brandGuide()) {
                TextView g = ui.text(line, Ui.SP_BODY, M3.ON_SURFACE, false);
                g.setLineSpacing(ui.dp(2), 1f);
                g.setLayoutParams(ui.matchWrap(5));
                guide.addView(g);
            }
            root.addView(guide);
        }

        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, ui.dp(16), 0, 0);

        TextView later = ui.text("知道了", Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
        later.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        later.setOnClickListener(v -> {
            // 「知道了」= 今天别再弹（两种提示共用同一天记录）
            Prefs.setKeepAliveTipDismissDay(act, Prefs.keepAliveTipDay());
            dlg.dismiss();
        });
        row.addView(later);

        row.addView(new android.view.View(act),
                new LinearLayout.LayoutParams(0, ui.dp(1), 1f));

        TextView go = ui.text("去检查运行条件", Ui.SP_BODY_LG, M3.ON_PRIMARY, true);
        go.setGravity(Gravity.CENTER);
        go.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        go.setBackground(ui.round(ui.col(M3.PRIMARY), 999));
        go.setClickable(true);
        go.setOnClickListener(v -> {
            dlg.dismiss();
            KeepAliveCenter.show(act, ui, host::runMenuAction);
        });
        row.addView(go);
        root.addView(row);

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        Ui.clearSystemBarContrast(dlg.getWindow());
        dlg.show();
    }
}
