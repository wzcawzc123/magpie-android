package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.view.View;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.Locale;

/**
 * 保活策略实验室：只读诊断 + 可选的 root 一键修复。
 *
 * <p>为什么需要这个：MIUI 的 GreezeManager 会在 App 退到后台约 35 秒后
 * 冻结整个 uid（`cgroup.freeze=1`、`reason: greeze`），网关端口还在监听
 * 但一行代码都不执行，AI 智能体就卡在「正在思考」。实测把 App 设成
 * 「无限制」后不再冻结。
 *
 * <p>MIUI 把每应用的省电策略存在它自己的数据库里：
 * <pre>
 * /data/data/com.miui.powerkeeper/databases/user_configure.db
 *   userTable(pkgName, bgControl)
 *   bgControl = 'noRestrict'  → 界面上的「无限制」
 *   bgControl = 'miuiAuto'    → 「智能限制」（默认，会被 greeze 冻）
 * </pre>
 * 这是 AOSP 白名单（{@code isIgnoringBatteryOptimizations}）之外的另一层，
 * 标准 API 碰不到，所以只能靠 root 写库，或者用户手点设置页。
 *
 * <p>面板分三块：
 * <ol>
 *   <li>只读诊断：当前策略、AOSP 白名单、MILLET 名单</li>
 *   <li>可复制的 adb / Shizuku 命令（没 root 也能用）</li>
 *   <li>root 一键设「无限制」（改系统数据库，会先弹确认）</li>
 * </ol>
 */
final class PowerLab {

    private static final String TAG = "MagpiePowerLab";

    /** MIUI 省电策略数据库。 */
    private static final String PKG = "com.miui.powerkeeper";
    private static final String DB_PATH =
            "/data/data/" + PKG + "/databases/user_configure.db";

    /** 界面上的「无限制」。 */
    private static final String NO_RESTRICT = "noRestrict";

    private PowerLab() {
    }

    // ==================================================================
    // 面板
    // ==================================================================

    static void show(final Activity act, final Ui ui) {
        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = ui.dp(18);
        root.setPadding(pad, ui.dp(8), pad, pad);
        scroll.addView(root, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        buildInto(act, ui, root);

        AlertDialog dlg = new AlertDialog.Builder(act)
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .create();
        styleDialog(act, ui, dlg);
        dlg.show();
    }

    /**
     * 把「保活策略实验室」的全部内容画进调用方给的容器里（不含弹窗外壳）。
     *
     * <p>这样它既能自己弹窗（{@link #show}），也能被「后台保活中心」直接嵌进去，
     * 避免两套界面各写一份、以后改一处忘一处。
     *
     * <p>不接收对话框参数：{@code 一键设为无限制} 只用到状态区，不需要父对话框。
     * 以前传的是 {@code AlertDialog[]}，嵌入模式传空数组时点一下就数组越界崩溃。
     */
    static void buildInto(final Activity act, final Ui ui, final LinearLayout root) {
        View intro = ui.banner(R.drawable.ic_zap,
                "小米 / 澎湃OS 可能在后台冻结整个 App，端口还在却不执行代码。"
                        + "这里的开关用来降低被冻结/被清理的概率，按需开启。");
        root.addView(intro);

        // ================= 卡片 1：当前状态 =================
        root.addView(ui.groupTitle(R.drawable.ic_activity, "当前状态"));
        LinearLayout statusCard = card(act, ui);
        final LinearLayout statusBox = ui.column();
        statusCard.addView(statusBox, ui.matchWrap());
        LinearLayout refreshRow = ui.row();
        refreshRow.setGravity(android.view.Gravity.CENTER);
        refreshRow.setPadding(0, ui.dp(12), 0, 0);
        final TextView refresh = filledBtn(act, ui, "重新读取");
        refreshRow.addView(refresh, ui.wrap());
        statusCard.addView(refreshRow);
        root.addView(statusCard);

        // ================= 卡片 2：息屏省电 =================
        root.addView(ui.groupTitle(R.drawable.ic_battery, "息屏省电（实验）"));
        LinearLayout wsCard = card(act, ui);
        LinearLayout wsHead = ui.row();
        wsHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        wsHead.setPadding(0, ui.dp(12), 0, 0);
        TextView wsLab = ui.text("息屏闲置后释放 CPU 唤醒锁", Ui.SP_BODY_LG, M3.ON_SURFACE, false);
        wsHead.addView(wsLab, ui.weight(1));
        final Toggle wsSw = ui.toggle(false);
        wsSw.setChecked(Prefs.wakeSaverEnabled(act));
        wsHead.addView(wsSw);
        wsCard.addView(wsHead);
        final TextView wsStatus = ui.text("", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        wsStatus.setPadding(0, ui.dp(2), 0, ui.dp(8));
        wsCard.addView(wsStatus);
        final TextView wsMinBtn = outlinedBtn(act, ui, Prefs.wakeSaverMinutes(act) + " 分钟");
        LinearLayout wsBtnRow = ui.row();
        wsBtnRow.setPadding(0, 0, 0, ui.dp(8));
        wsBtnRow.addView(wsMinBtn, ui.wrap());
        wsCard.addView(wsBtnRow);
        final Runnable wsUpdate = () -> {
            boolean on = Prefs.wakeSaverEnabled(act);
            wsStatus.setText(on
                    ? "当前：超过 " + Prefs.wakeSaverMinutes(act) + " 分钟释放，亮屏恢复"
                    : "当前：关闭，网关一直持有唤醒锁");
            wsMinBtn.setEnabled(on);
            wsMinBtn.setAlpha(on ? 1f : 0.5f);
        };
        wsUpdate.run();
        wsSw.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setWakeSaverEnabled(act, checked);
            // 立刻生效，不用重启网关（原来只在启动时决定，开关要等重启）。
            // 放后台：里面会注册广播、可能 join 守夜线程最多 1 秒，别卡 UI。
            new Thread(() -> {
                try {
                    GatewayService.onWakeSaverChanged(act);
                } catch (Throwable ignored) {
                }
            }, "magpie-wakesaver-toggle").start();
            wsUpdate.run();
            toast(act, checked ? "已开启，重启网关后生效" : "已关闭");
        });
        wsMinBtn.setOnClickListener(v -> {
            final android.widget.EditText input = new android.widget.EditText(act);
            input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            input.setText(String.valueOf(Prefs.wakeSaverMinutes(act)));
            input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.spPx(13f));
            input.setHint("分钟（1-240）");
            AlertDialog dd = new AlertDialog.Builder(act)
                    .setTitle("闲置多少分钟后释放")
                    .setView(input)
                    .setPositiveButton("保存", (d, w) -> {
                        try {
                            int m = Integer.parseInt(input.getText().toString().trim());
                            Prefs.setWakeSaverMinutes(act, m);
                            wsMinBtn.setText(Prefs.wakeSaverMinutes(act) + " 分钟");
                            wsUpdate.run();
                        } catch (Exception ignored) {
                        }
                    })
                    .setNegativeButton("取消", null)
                    .create();
            styleDialog(act, ui, dd);
            dd.show();
        });
        divider(act, ui, wsCard);
        collapse(act, ui, wsCard, "pw_wakesaver",
                "代价：息屏期间第一个请求可能慢一点（等 CPU 醒），偶发超时重试一次即可。");
        root.addView(wsCard);

        // ================= 卡片 3：防冻结 =================
        root.addView(ui.groupTitle(R.drawable.ic_shield_check, "防冻结（实验）"));
        LinearLayout freezeCard = card(act, ui);
        final Toggle[] saRef = new Toggle[1];
        final TextView[] saSt = new TextView[1];
        freezeCard.addView(switchBlock(act, ui, "静音音频保活",
                Prefs.silentAudio(act), "", saRef, saSt));
        final Runnable saUpdate = () -> saSt[0].setText(silentAudioStatus(act));
        saUpdate.run();
        saRef[0].setOnCheckedChangeListener((b, checked) -> {
            Prefs.setSilentAudio(act, checked);
            if (checked) {
                SilentAudio.start(act);
            } else {
                SilentAudio.stop(act);
            }
            saUpdate.run();
            toast(act, checked ? "已开启静音音频保活" : "已关闭静音音频保活");
        });
        collapse(act, ui, freezeCard, "pw_silent",
                "会持续占用一个音频通道，有轻微耗电；检测到你在放音乐或通话时会自动让出，不会打断你。");
        divider(act, ui, freezeCard);

        final Toggle[] a11yRef = new Toggle[1];
        final TextView[] a11ySt = new TextView[1];
        freezeCard.addView(switchBlock(act, ui, "无障碍防冻结通道（不读屏）",
                Prefs.a11yKeepAlive(act), "", a11yRef, a11ySt));
        final TextView a11yBtn = outlinedBtn(act, ui, "去系统设置开启");
        LinearLayout a11yRow = ui.row();
        a11yRow.setPadding(0, ui.dp(2), 0, ui.dp(8));
        a11yRow.addView(a11yBtn, ui.wrap());
        freezeCard.addView(a11yRow);
        final Runnable a11yUpdate = () -> a11ySt[0].setText(a11yStatus(act));
        a11yUpdate.run();
        final Runnable openA11y = () -> {
            try {
                act.startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
                toast(act, "请在列表里找到 Magpie 并打开");
            } catch (Exception e) {
                toast(act, "打不开系统设置，请手动去 设置 → 无障碍");
            }
        };
        a11yRef[0].setOnCheckedChangeListener((b, checked) -> {
            Prefs.setA11yKeepAlive(act, checked);
            if (checked) {
                openA11y.run();
            } else {
                AccessibilityKeepAlive.disableSelfIfConnected();
                toast(act, "已关闭无障碍防冻结通道");
            }
            a11yUpdate.run();
        });
        a11yBtn.setOnClickListener(v -> openA11y.run());
        collapse(act, ui, freezeCard, "pw_a11y",
                "需要你手动去系统设置里勾选；此服务不读屏、不监听按键、不收集任何信息，部分系统会在通知栏常驻提示。");
        root.addView(freezeCard);

        // ================= 卡片 4：自动恢复 =================
        root.addView(ui.groupTitle(R.drawable.ic_rotate_cw, "自动恢复（实验）"));
        LinearLayout autoCard = card(act, ui);
        final Toggle[] jobRef = new Toggle[1];
        final TextView[] jobSt = new TextView[1];
        autoCard.addView(switchBlock(act, ui, "定时自检并自动重启",
                Prefs.autoReviveJob(act), "", jobRef, jobSt));
        final Runnable jobUpdate = () -> jobSt[0].setText(
                Prefs.autoReviveJob(act) ? "当前：每 15 分钟检查一次" : "当前：已关闭");
        jobUpdate.run();
        jobRef[0].setOnCheckedChangeListener((b, on) -> {
            Prefs.setAutoReviveJob(act, on);
            AutoRevive.apply(act);
            jobUpdate.run();
            toast(act, on ? "已开启定时自检" : "已关闭定时自检");
        });
        divider(act, ui, autoCard);
        final Toggle[] alarmRef = new Toggle[1];
        final TextView[] alarmSt = new TextView[1];
        autoCard.addView(switchBlock(act, ui, "精确唤醒（更准时，略耗电）",
                Prefs.autoReviveAlarm(act), "", alarmRef, alarmSt));
        final Runnable alarmUpdate = () -> alarmSt[0].setText(
                Prefs.autoReviveAlarm(act) ? "当前：每 15 分钟精确唤醒" : "当前：已关闭");
        alarmUpdate.run();
        alarmRef[0].setOnCheckedChangeListener((b, on) -> {
            Prefs.setAutoReviveAlarm(act, on);
            AutoRevive.apply(act);
            alarmUpdate.run();
            toast(act, on ? "已开启精确唤醒" : "已关闭精确唤醒");
        });
        divider(act, ui, autoCard);
        TextView guideTitle = ui.text("引导设置（做完这三项效果最好）", Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        guideTitle.setPadding(0, ui.dp(8), 0, ui.dp(8));
        autoCard.addView(guideTitle);
        final TextView btnBattery = outlinedBtn(act, ui, "电池 → 无限制");
        final TextView btnAuto = outlinedBtn(act, ui, "自启动 → 允许");
        LinearLayout guideRow1 = ui.row();
        guideRow1.setPadding(0, 0, 0, ui.dp(8));
        guideRow1.addView(btnBattery, ui.wrap());
        LinearLayout.LayoutParams ga = ui.wrap();
        ga.leftMargin = ui.dp(8);
        guideRow1.addView(btnAuto, ga);
        autoCard.addView(guideRow1);
        final TextView btnRecents = outlinedBtn(act, ui, "锁定最近任务");
        LinearLayout guideRow2 = ui.row();
        guideRow2.addView(btnRecents, ui.wrap());
        autoCard.addView(guideRow2);
        btnBattery.setOnClickListener(v -> ReviveGuide.openBattery(act));
        btnAuto.setOnClickListener(v -> ReviveGuide.openAutostart(act));
        btnRecents.setOnClickListener(v -> ReviveGuide.showRecentsTip(act));
        root.addView(autoCard);

        // ================= 卡片 5：adb / Shizuku 命令 =================
        root.addView(ui.groupTitle(R.drawable.ic_terminal, "adb / Shizuku 命令"));
        LinearLayout cmdCard = card(act, ui);
        TextView cmdHint = ui.text("没有 root 时，用 adb 或 Shizuku 执行下面这些。Shizuku 的「终端」里直接粘贴即可。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        cmdHint.setLineSpacing(ui.dp(2), 1f);
        cmdHint.setLayoutParams(ui.matchWrap(6));
        cmdCard.addView(cmdHint);
        final String diagCmd =
                "settings get system MILLET_NO_RESTRICT_APP\n"
                        + "dumpsys deviceidle whitelist | grep com.magpie.android\n"
                        + "dumpsys power | grep -i \"magpie\"";
        cmdCard.addView(cmdBlock(act, ui, "诊断（只读）", diagCmd));
        final String fixCmd =
                "settings put system MILLET_NO_RESTRICT_APP \"$(settings get system "
                        + "MILLET_NO_RESTRICT_APP),com.magpie.android\"";
        cmdCard.addView(cmdBlock(act, ui, "把包名加进 MILLET 名单（需 ADB/Shizuku）", fixCmd));
        final String cacheCmd =
                "device_config put activity_manager cached_apps_freezer disabled\n"
                        + "device_config put activity_manager max_cached_processes 1000\n"
                        + "cmd appops set com.magpie.android RUN_ANY_IN_BACKGROUND allow\n"
                        + "am set-standby-bucket com.magpie.android active";
        cmdCard.addView(cmdBlock(act, ui, "缓存冻结 / 进程上限 / 后台权限（通用，需 ADB/Shizuku）", cacheCmd));
        TextView fixNote = ui.text("注意：MILLET 名单只是镜像，真正的开关是 MIUI 省电策略里的「无限制」。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        fixNote.setLineSpacing(ui.dp(2), 1f);
        fixNote.setLayoutParams(ui.matchWrap(4));
        cmdCard.addView(fixNote);
        root.addView(cmdCard);

        // ================= 卡片 6：Shizuku =================
        root.addView(ui.groupTitle(R.drawable.ic_shield_check, "Shizuku（免 root 授权）"));
        LinearLayout szCard = card(act, ui);
        TextView szHint = ui.text("装了 Shizuku 并授权后，壳能以 shell 或 root 身份执行命令。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        szHint.setLineSpacing(ui.dp(2), 1f);
        szHint.setLayoutParams(ui.matchWrap(6));
        szCard.addView(szHint);
        final LinearLayout szBox = ui.column();
        szBox.setLayoutParams(ui.matchWrap(6));
        szCard.addView(szBox);
        LinearLayout szBtns = ui.row();
        szBtns.setPadding(0, ui.dp(4), 0, 0);
        final TextView szAuth = outlinedBtn(act, ui, "Shizuku 授权");
        szBtns.addView(szAuth, ui.wrap());
        final TextView szOpen = outlinedBtn(act, ui, "打开 Shizuku");
        LinearLayout.LayoutParams solp = ui.wrap();
        solp.leftMargin = ui.dp(8);
        szBtns.addView(szOpen, solp);
        final TextView szRun = filledBtn(act, ui, "一键执行命令");
        LinearLayout.LayoutParams srlp = ui.wrap();
        srlp.leftMargin = ui.dp(8);
        szRun.setOnClickListener(v -> runAdbCommands(act, ui, szBox));
        szBtns.addView(szRun, srlp);
        szCard.addView(szBtns);
        root.addView(szCard);

        // ================= 卡片 7：root 一键修复 =================
        root.addView(ui.groupTitle(R.drawable.ic_zap, "一键设为「无限制」"));
        LinearLayout rootCard = card(act, ui);
        TextView rootHint = ui.text("直接改 MIUI 的省电策略数据库，等于替你在设置里点了「无限制」。改完会尝试重启 PowerKeeper 重读。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        rootHint.setLineSpacing(ui.dp(2), 1f);
        rootHint.setLayoutParams(ui.matchWrap(6));
        rootCard.addView(rootHint);
        final TextView fix = filledBtn(act, ui, "设为无限制");
        LinearLayout fixRow = ui.row();
        fixRow.setGravity(android.view.Gravity.CENTER);
        fixRow.setPadding(0, ui.dp(8), 0, ui.dp(4));
        fixRow.addView(fix, ui.wrap());
        rootCard.addView(fixRow);
        final TextView openSettings = outlinedBtn(act, ui, "打开系统省电设置");
        LinearLayout openRow = ui.row();
        openRow.setGravity(android.view.Gravity.CENTER);
        openRow.addView(openSettings, ui.wrap());
        rootCard.addView(openRow);
        root.addView(rootCard);

        // ---- 行为 ----
        final Runnable load = () -> {
            loadStatus(act, ui, statusBox);
            loadShizuku(act, ui, szBox);
        };
        refresh.setOnClickListener(v -> load.run());
        load.run();

        szAuth.setOnClickListener(v -> {
            if (!ShizukuShell.available()) {
                toast(act, "Shizuku 未运行，请先安装并启动 Shizuku");
                ShizukuShell.openApp(act);
                return;
            }
            toast(act, "正在请求 Shizuku 授权…");
            ShizukuShell.request(act, granted -> act.runOnUiThread(() -> {
                toast(act, granted ? "Shizuku 已授权" : "授权被拒绝");
                load.run();
            }));
        });
        szOpen.setOnClickListener(v -> ShizukuShell.openApp(act));
        openSettings.setOnClickListener(v -> {
            try {
                act.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e) {
                toast(act, "打不开系统设置：" + e.getMessage());
            }
        });
        fix.setOnClickListener(v -> {
            toast(act, "准备修改省电策略…");
            try {
                confirmAndFix(act, ui, statusBox);
            } catch (Throwable e) {
                Log.w(TAG, "打开确认框失败", e);
                toast(act, "打不开确认框：" + e.getClass().getSimpleName());
            }
        });
    }

    private static LinearLayout card(Activity act, Ui ui) {
        LinearLayout c = ui.column();
        c.setBackground(ui.cardBg());
        int p = ui.dp(16);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = ui.matchWrap();
        lp.topMargin = ui.dp(8);
        c.setLayoutParams(lp);
        return c;
    }

    private static TextView filledBtn(Activity act, Ui ui, String s) {
        TextView t = ui.pill(s, M3.PRIMARY, M3.ON_PRIMARY);
        t.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        return t;
    }

    private static TextView outlinedBtn(Activity act, Ui ui, String s) {
        TextView t = ui.text(s, Ui.SP_BODY_LG, M3.ON_SURFACE, true);
        t.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        t.setBackground(ui.roundStroke(0x00000000, 12, ui.col(M3.OUTLINE), 1));
        t.setOnClickListener(null);
        return t;
    }

    private static void divider(Activity act, Ui ui, LinearLayout parent) {
        View d = new View(act);
        d.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        d.setAlpha(0.4f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(1));
        lp.topMargin = ui.dp(2);
        lp.bottomMargin = ui.dp(2);
        parent.addView(d, lp);
    }

    private static void collapse(Activity act, Ui ui, LinearLayout parent, String key, String bodyText) {
        boolean exp = Collapse.expanded(act, key, false);
        final TextView head = ui.text(exp ? "了解代价 ⌄" : "了解代价 ›", Ui.SP_CAPTION, M3.PRIMARY, false);
        head.setPadding(0, ui.dp(8), 0, 0);
        final TextView body = ui.text(bodyText, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        body.setLineSpacing(ui.dp(2), 1f);
        body.setPadding(0, ui.dp(4), 0, ui.dp(4));
        body.setVisibility(exp ? View.VISIBLE : View.GONE);
        head.setOnClickListener(v -> {
            boolean e = body.getVisibility() != View.VISIBLE;
            body.setVisibility(e ? View.VISIBLE : View.GONE);
            Collapse.setExpanded(act, key, e);
            head.setText(e ? "了解代价 ⌄" : "了解代价 ›");
        });
        parent.addView(head);
        parent.addView(body);
    }

    private static LinearLayout switchBlock(Activity act, Ui ui, String label, boolean on,
                                            String status, Toggle[] swRef, TextView[] stRef) {
        LinearLayout block = ui.column();
        LinearLayout head = ui.row();
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(0, ui.dp(12), 0, 0);
        TextView lab = ui.text(label, Ui.SP_BODY_LG, M3.ON_SURFACE, false);
        head.addView(lab, ui.weight(1));
        Toggle sw = ui.toggle(false);
        sw.setChecked(on);
        head.addView(sw);
        swRef[0] = sw;
        block.addView(head);
        TextView st = ui.text(status, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        st.setPadding(0, ui.dp(2), 0, ui.dp(8));
        block.addView(st);
        stRef[0] = st;
        return block;
    }

    private static TextView sectionTitle(Activity act, Ui ui, String s) {
        TextView t = ui.text(s, Ui.SP_BODY, M3.PRIMARY, true);
        t.setLayoutParams(ui.matchWrap(14));
        return t;
    }

    /** 一段可复制的等宽命令块。 */
    private static LinearLayout cmdBlock(final Activity act, final Ui ui,
                                         String label, final String cmd) {
        LinearLayout box = ui.column();
        box.setBackground(ui.roundStroke(ui.col(M3.SURFACE_CONTAINER), 12,
                ui.col(M3.OUTLINE_VARIANT), 1));
        int p = ui.dp(10);
        box.setPadding(p, p, p, p);
        box.setLayoutParams(ui.matchWrap(6));

        TextView l = ui.text(label, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        box.addView(l);

        TextView c = ui.mono(cmd, Ui.SP_TINY, M3.ON_SURFACE);
        c.setPadding(0, ui.dp(4), 0, 0);
        c.setTextIsSelectable(true);
        box.addView(c);

        TextView copy = ui.text("点这里复制", Ui.SP_CAPTION, M3.PRIMARY, true);
        copy.setPadding(0, ui.dp(8), 0, 0);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager)
                    act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("magpie", cmd));
            }
            toast(act, "已复制命令");
        });
        box.addView(copy);
        return box;
    }

    // ==================================================================
    // 只读诊断
    // ==================================================================

    private static void loadStatus(final Activity act, final Ui ui, final LinearLayout box) {
        box.removeAllViews();
        TextView loading = ui.text("正在读取…", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        box.addView(loading);

        new Thread(() -> {
            // 1) AOSP 白名单
            boolean aosp = false;
            try {
                PowerManager pm = (PowerManager) act.getSystemService(Context.POWER_SERVICE);
                aosp = pm != null && pm.isIgnoringBatteryOptimizations(act.getPackageName());
            } catch (Throwable ignored) {
            }

            // 2) MIUI 省电策略（需要 root 读另一个 App 的数据库）
            String bgControl = readBgControl(act);

            // 3) MILLET 名单
            String millet = execSu("settings get system MILLET_NO_RESTRICT_APP");

            // 4) greeze 相关系统键
            String freezeKey = execSu("settings get system perf_power_freeze_enable");

            final boolean fAosp = aosp;
            final String fBg = bgControl;
            final String fMillet = millet == null ? "" : millet.trim();
            final String fFreeze = freezeKey == null ? "" : freezeKey.trim();

            act.runOnUiThread(() -> {
                box.removeAllViews();
                addRow(act, ui, box, "本机品牌",
                        Build.BRAND + " / " + Build.MANUFACTURER);
                addRow(act, ui, box, "AOSP 白名单（忽略电池优化）",
                        fAosp ? "已在名单里" : "不在");
                addRow(act, ui, box, "MIUI 省电策略（bgControl）",
                        bgText(fBg));
                addRow(act, ui, box, "MILLET 名单里有本 App 吗",
                        fMillet.isEmpty() ? "读不到（需要 root）"
                                : (fMillet.contains(act.getPackageName()) ? "在" : "不在"));
                addRow(act, ui, box, "perf_power_freeze_enable",
                        fFreeze.isEmpty() ? "读不到" : fFreeze);
            });
        }, "magpie-powerlab").start();
    }

    private static String bgText(String bg) {
        if (bg == null) {
            return "读不到（需要 root）";
        }
        switch (bg) {
            case NO_RESTRICT:
                return "noRestrict（无限制 ✅ 不会被冻结）";
            case "miuiAuto":
                return "miuiAuto（智能限制 ⚠️ 会被 greeze 冻）";
            case "restrictAll":
                return "restrictAll（限制全部 ⚠️）";
            case "restrictBackground":
                return "restrictBackground（限制后台 ⚠️）";
            default:
                return bg;
        }
    }

    /** 无障碍防冻结通道的状态文案。 */
    private static String a11yStatus(Context act) {
        if (AccessibilityKeepAlive.isConnected()) {
            return "当前：已连接";
        }
        if (Prefs.a11yKeepAlive(act)) {
            return "当前：已在系统设置里开启但未连接";
        }
        return "当前：已关闭";
    }

    /** 静音音频保活的状态文案（给「防冻结（实验）」状态行用）。 */
    private static String silentAudioStatus(Context act) {
        if (!Prefs.silentAudio(act)) {
            return "当前：已关闭";
        }
        if (SilentAudio.isYielding()) {
            return "当前：已避让（检测到音乐或通话）";
        }
        if (SilentAudio.isRunning()) {
            return "当前：运行中";
        }
        return "当前：已关闭";
    }

    /** 读 Shizuku 状态并显示。 */
    private static void loadShizuku(final Activity act, final Ui ui, final LinearLayout box) {
        box.removeAllViews();
        new Thread(() -> {
            final String desc = ShizukuShell.describe();
            final int uid = ShizukuShell.uid();
            act.runOnUiThread(() -> {
                box.removeAllViews();
                addRow(act, ui, box, "Shizuku 状态", desc);
                if (uid >= 0) {
                    addRow(act, ui, box, "当前身份",
                            uid == 0 ? "root（可改 MIUI 省电策略）"
                                    : uid == 2000 ? "shell（不能读写别的 App 数据）"
                                    : "uid=" + uid);
                }
            });
        }, "magpie-shizuku-status").start();
    }

    private static void addRow(Activity act, Ui ui, LinearLayout box, String k, String v) {
        LinearLayout row = ui.row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, ui.dp(12), 0, ui.dp(12));
        TextView key = ui.text(k, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        row.addView(key, ui.weight(1));
        TextView val = ui.textColor(v, Ui.SP_BODY_LG, statusColor(act, v), true);
        val.setGravity(android.view.Gravity.END);
        val.setTextIsSelectable(true);
        row.addView(val);
        box.addView(row);
        View d = new View(act);
        d.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        d.setAlpha(0.4f);
        box.addView(d, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(1)));
    }

    /** 状态值的语义色：正常=绿、读不到/未加入=灰、需注意=橙。 */
    private static int statusColor(Activity act, String v) {
        if (v == null) {
            return act.getResources().getColor(android.R.color.darker_gray);
        }
        String s = v;
        if (s.contains("读不到") || s.contains("不在") || s.contains("未知")
                || s.contains("需要 root") || s.equals("不存在")) {
            return uiColor(act, M3.ON_SURFACE_VARIANT);
        }
        if (s.equals("在") || s.contains("已在名单") || s.contains("noRestrict")
                || s.contains("root（") || s.contains("shell（")) {
            return Pastel.fg(act, Pastel.MINT);
        }
        if (s.contains("⚠") || s.contains("限制") || s.contains("miuiAuto")
                || s.contains("restrict")) {
            return Pastel.fg(act, Pastel.SAND);
        }
        return uiColor(act, M3.ON_SURFACE);
    }

    private static int uiColor(Activity act, int role) {
        return M3.current(act)[role];
    }

    // ==================================================================
    // root：读 / 写 MIUI 省电策略
    // ==================================================================

    /** 读 magpie 的 bgControl。需要 root（数据库属于另一个 App）。 */
    private static String readBgControl(Context ctx) {
        File tmp = new File(ctx.getCacheDir(), "pl_user_configure.db");
        try {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            if (!execSuOk("cp " + DB_PATH + " " + tmp.getAbsolutePath())) {
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.setReadable(true);
            SQLiteDatabase db = SQLiteDatabase.openDatabase(
                    tmp.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            try {
                Cursor c = db.rawQuery(
                        "select bgControl from userTable where pkgName=?",
                        new String[]{ctx.getPackageName()});
                try {
                    return c.moveToFirst() ? c.getString(0) : null;
                } finally {
                    c.close();
                }
            } finally {
                db.close();
            }
        } catch (Throwable e) {
            Log.w(TAG, "读 bgControl 失败: " + e);
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** 弹确认，然后写库。 */
    private static void confirmAndFix(final Activity act, final Ui ui,
                                      final LinearLayout statusBox) {
        // 先确认权限：没有 su 也没有已授权的 Shizuku，改数据库一定失败，
        // 与其弹「确认修改」让人白点，不如直接说清楚该走哪条路。
        boolean canRoot = hasSuOrShizuku();
        if (!canRoot) {
            new AlertDialog.Builder(act)
                    .setTitle("需要 root 或 Shizuku")
                    .setMessage("一键修改要读写 MIUI 的省电策略数据库，必须有 root 授权"
                            + "（或已授权且以 root 身份运行的 Shizuku）。\n\n"
                            + "当前两者都不可用。可以：\n"
                            + "· 用「Shizuku 授权」装上并授权（以 root 启动最稳）\n"
                            + "· 或直接点下面「打开系统省电设置」，手动把 Magpie 设为「无限制」\n\n"
                            + "手动设置的效果和这里一键改完全一样。")
                    .setPositiveButton("打开系统省电设置", (d, w) -> {
                        try {
                            act.startActivity(new Intent(
                                    Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        } catch (Throwable ignored) {
                        }
                    })
                    .setNegativeButton("知道了", null)
                    .show();
            return;
        }
        new AlertDialog.Builder(act)
                .setTitle("修改系统省电策略？")
                .setMessage("这会直接改写 MIUI 的省电策略数据库：\n\n"
                        + DB_PATH + "\n\n"
                        + "把 " + act.getPackageName() + " 的 bgControl 改成 noRestrict（无限制），"
                        + "等于替你在系统设置里点了「无限制」。\n\n"
                        + "改完会尝试重启 PowerKeeper 让它重读。需要 root 授权。")
                .setPositiveButton("确认修改", (d, w) -> doFix(act, ui, statusBox))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void doFix(final Activity act, final Ui ui, final LinearLayout statusBox) {
        toast(act, "正在修改，请留意 root 授权弹窗…");
        new Thread(() -> {
            String err = null;
            try {
                File tmp = new File(act.getCacheDir(), "pl_user_configure.db");
                if (tmp.exists() && !tmp.delete()) {
                    throw new java.io.IOException("无法清理临时文件");
                }
                if (!execSuOk("cp " + DB_PATH + " " + tmp.getAbsolutePath())) {
                    throw new java.io.IOException("复制数据库失败（root 未授权？）");
                }
                if (!tmp.setReadable(true) || !tmp.setWritable(true)) {
                    throw new java.io.IOException("无法给临时数据库授权");
                }

                SQLiteDatabase db = SQLiteDatabase.openDatabase(
                        tmp.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
                try {
                    db.execSQL(
                            "insert or replace into userTable"
                                    + "(userId,pkgName,lastConfigured,bgControl)"
                                    + " values(0,?,?,?)",
                            new Object[]{act.getPackageName(),
                                    System.currentTimeMillis(), NO_RESTRICT});
                } finally {
                    db.close();
                }

                // 写回系统，恢复属主和权限（原本是 system:system 660）
                if (!execSuOk("cp " + tmp.getAbsolutePath() + " " + DB_PATH)) {
                    throw new java.io.IOException("写回数据库失败");
                }
                execSu("chown system:system " + DB_PATH);
                execSu("chmod 660 " + DB_PATH);
                // 让 PowerKeeper 重读
                execSu("am force-stop " + PKG);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            } catch (Throwable e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.w(TAG, "设为无限制失败: " + e, e);
            }
            final String ferr = err;
            act.runOnUiThread(() -> {
                if (ferr != null) {
                    new AlertDialog.Builder(act)
                            .setTitle("修改失败")
                            .setMessage(ferr + "\n\n可以改用「打开系统省电设置」手动设成无限制。")
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                    return;
                }
                toast(act, "已设为无限制，正在重新读取…");
                loadStatus(act, ui, statusBox);
            });
        }, "magpie-powerlab-fix").start();
    }

    /**
     * 用 Shizuku（或 su）把「adb / Shizuku 命令」区块里的那几条写操作跑掉。
     *
     * <p>为什么单独做这个按钮：这几条命令本来就是给「没有 magpie 自己的 root、
     * 但有 Shizuku」的用户准备的。既然 Shizuku 已授权（甚至是 root 身份），
     * 就没必要让人手动复制到终端里粘。
     */
    private static void runAdbCommands(final Activity act, final Ui ui,
                                       final LinearLayout statusBox) {
        if (!ShizukuShell.available()) {
            toast(act, "Shizuku 未运行，先安装并启动 Shizuku");
            ShizukuShell.openApp(act);
            return;
        }
        if (!ShizukuShell.granted()) {
            toast(act, "请先点「Shizuku 授权」");
            return;
        }
        toast(act, "正在通过 Shizuku 执行…");
        new Thread(() -> {
            final String pkg = act.getPackageName();
            String brand = (Build.BRAND + "/" + Build.MANUFACTURER).toLowerCase(Locale.US);
            boolean xiaomi = brand.contains("xiaomi") || brand.contains("redmi")
                    || brand.contains("poco") || brand.contains("mi");

            String millerCmd = "cur=$(settings get system MILLET_NO_RESTRICT_APP); "
                    + "case \",$cur,\" in *\"," + pkg + ",\"*) echo 已在名单;; "
                    + "*) settings put system MILLET_NO_RESTRICT_APP \"$cur," + pkg
                    + "\" && echo 已写入;; esac";

            java.util.List<String[]> cmds = new java.util.ArrayList<String[]>();
            if (xiaomi) {
                cmds.add(new String[]{"MILLET 免限制名单", millerCmd});
            }
            cmds.add(new String[]{"Doze 白名单", "cmd deviceidle whitelist +" + pkg});
            cmds.add(new String[]{"允许后台运行", "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow"});
            cmds.add(new String[]{"允许唤醒锁", "cmd appops set " + pkg + " WAKE_LOCK allow"});
            cmds.add(new String[]{"设为活跃 bucket", "am set-standby-bucket " + pkg + " active"});
            cmds.add(new String[]{"关闭缓存冻结", "device_config put activity_manager cached_apps_freezer disabled"});
            cmds.add(new String[]{"缓存进程上限 1000", "device_config put activity_manager max_cached_processes 1000"});

            java.util.List<String[]> results = new java.util.ArrayList<String[]>();
            boolean anyFail = false;
            for (String[] c : cmds) {
                ShizukuShell.Result r = ShizukuShell.exec(c[1] + " && echo OK");
                boolean ok = r != null && r.ok();
                if (!ok) {
                    anyFail = true;
                }
                String detail = "";
                if (r != null) {
                    if (r.out != null && !r.out.trim().isEmpty()) {
                        detail = r.out.trim();
                    } else if (!ok && r.error != null) {
                        detail = r.error;
                    }
                }
                results.add(new String[]{c[0], ok ? "1" : "0", detail});
            }
            final boolean fail = anyFail;
            final java.util.List<String[]> fr = results;
            act.runOnUiThread(() -> {
                showResultDialog(act, ui, fail ? "部分命令未成功" : "已执行",
                        fr,
                        "说明：MILLET 名单只是镜像；真正的开关是各厂商省电策略里的「无限制」。"
                                + "若仍被冻结，用上面的「设为无限制」或到系统设置里手动改。");
                loadStatus(act, ui, statusBox);
            });
        }, "magpie-powerlab-adb").start();
    }

    /** 美化的执行结果弹窗：图标 + 标题 + 逐条状态胶囊 + 说明 + 圆角按钮。 */
    private static void showResultDialog(Activity act, Ui ui, String title,
                                         java.util.List<String[]> rows, String note) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = ui.dp(20);
        box.setPadding(p, ui.dp(20), p, ui.dp(8));

        LinearLayout head = ui.row();
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        boolean fail = "部分命令未成功".equals(title);
        head.addView(ui.icon(fail ? R.drawable.ic_circle_alert : R.drawable.ic_check,
                fail ? M3.ERROR : M3.TERTIARY, 22));
        TextView tv = ui.text(title, Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        LinearLayout.LayoutParams tvlp = ui.wrap();
        tvlp.leftMargin = ui.dp(12);
        head.addView(tv, tvlp);
        box.addView(head);

        box.addView(ui.spacer(6));

        for (String[] r : rows) {
            boolean ok = "1".equals(r[1]);
            LinearLayout row = ui.row();
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(8));

            TextView label = ui.text(r[0], Ui.SP_BODY_LG, M3.ON_SURFACE, false);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView chip = ui.pill(ok ? "成功" : "失败",
                    ok ? M3.TERTIARY_CONTAINER : M3.ERROR_CONTAINER,
                    ok ? M3.ON_TERTIARY_CONTAINER : M3.ON_ERROR_CONTAINER);
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(act, 11.5f));
            chip.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4));
            row.addView(chip);
            box.addView(row);

            if (r.length > 2 && r[2] != null && !r[2].isEmpty()) {
                TextView det = ui.text(r[2], Ui.SP_TINY, M3.ON_SURFACE_VARIANT, false);
                det.setPadding(ui.dp(2), 0, 0, ui.dp(8));
                box.addView(det);
            }
            box.addView(ui.thinDivider());
        }

        TextView n = ui.text(note, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        n.setLineSpacing(ui.dp(2), 1f);
        n.setPadding(ui.dp(2), ui.dp(12), ui.dp(2), 0);
        box.addView(n);

        final AlertDialog dlg = new AlertDialog.Builder(act)
                .setView(box)
                .setPositiveButton("好", null)
                .create();
        dlg.setOnShowListener(d -> {
            try {
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
                    dlg.getWindow().setDimAmount(0.5f);
                }
                android.widget.Button b =
                        dlg.getButton(AlertDialog.BUTTON_POSITIVE);
                if (b != null) {
                    b.setTextColor(ui.col(M3.PRIMARY));
                    b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                            Ui.spPxOf(act, 14f));
                    b.setAllCaps(false);
                    b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
                    b.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12));
                    b.setBackground(ui.dialogBtnBg());
                }
            } catch (Throwable ignored) {
            }
        });
        dlg.show();
    }

    // ==================================================================
    // su 工具
    // ==================================================================

    /**
     * 跑一条特权命令：先用 Shizuku（免 root，需授权），不行再试 su。
     *
     * <p>顺序很重要：Shizuku 只要用户点一次授权就行，覆盖面比 root 大；
     * root 需要手机已 root 并弹 magisk 授权。
     */
    private static String execSu(String cmd) {
        // 1) Shizuku
        if (ShizukuShell.available() && ShizukuShell.granted()) {
            ShizukuShell.Result r = ShizukuShell.exec(cmd);
            if (r.ok() || r.code >= 0) {
                return r.out;
            }
        }
        // 2) su
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable e) {
            Log.w(TAG, "su 执行失败: " + cmd + " → " + e);
            return null;
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    /** 跑一条特权命令，只看退出码是否为 0。同样 Shizuku 优先。 */
    /** 是否有可用的提权通道（su 或已授权 Shizuku）。 */
    private static boolean hasSuOrShizuku() {
        try {
            if (ShizukuShell.available() && ShizukuShell.granted()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Throwable e) {
            return false;
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    private static boolean execSuOk(String cmd) {
        if (ShizukuShell.available() && ShizukuShell.granted()) {
            ShizukuShell.Result r = ShizukuShell.exec(cmd);
            if (r.ok()) {
                return true;
            }
            // Shizuku 明确失败（非 -1 不可用）就不再试 su，避免重复弹窗
            if (r.code > 0) {
                return false;
            }
        }
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Throwable e) {
            return false;
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    // ==================================================================

    private static void styleDialog(Activity act, Ui ui, AlertDialog dlg) {
        try {
            if (dlg.getWindow() != null) {
                dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
            }
        } catch (Exception ignored) {
        }
    }

    private static void toast(Activity act, String s) {
        android.widget.Toast.makeText(act, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
