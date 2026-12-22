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
 * 保活策略实验室：只读诊断 + 可选的省电 / 防冻结开关。
 *
 * <p>历史：这一页原来整套是按小米 / 澎湃OS 写的 —— 读
 * {@code com.miui.powerkeeper} 的 bgControl、写 MILLET 名单、调 Shizuku
 * 改库。在 ColorOS / OPPO 系上这些组件一个都不存在，面板上只会出现
 * 「读不到（需要 root）」，既没用又误导。
 *
 * <p>现在只留真正跨 ROM 通用的四块：
 * <ol>
 *   <li>保活实况：交给 {@link KeepAliveProbe}，只显示这台手机读得到的项</li>
 *   <li>息屏省电：闲置后释放唤醒锁，省电又不至于断流</li>
 *   <li>防冻结：静音音频 + 无障碍通道（都是 AOSP 层可用的手段）</li>
 *   <li>自动恢复：定时自检 + 精确唤醒</li>
 * </ol>
 */
final class PowerLab {

    private static final String TAG = "MagpiePowerLab";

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
                KeepAliveProbe.isOplus()
                        ? "已识别为 ColorOS / OPPO 系系统。下面只显示这台手机真的能读到的状态，"
                        + "读不到的不会摆出来占位置。"
                        : "只显示这台手机真的能读到的状态，读不到的不显示。");
        root.addView(intro);

        // ================= 卡片 1：保活实况 =================
        root.addView(ui.groupTitle(R.drawable.ic_activity, "保活实况"));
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
                act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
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

        // ---- 行为 ----
        final Runnable load = () -> loadStatus(act, ui, statusBox);
        refresh.setOnClickListener(v -> load.run());
        load.run();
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

    // ==================================================================
    // 只读诊断
    // ==================================================================

    private static void loadStatus(final Activity act, final Ui ui, final LinearLayout box) {
        box.removeAllViews();
        TextView loading = ui.text("正在读取…", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        box.addView(loading);

        final boolean deep = KeepAliveProbe.hasRoot(act);
        new Thread(() -> {
            final java.util.List<KeepAliveProbe.Item> items = KeepAliveProbe.run(act, deep);
            act.runOnUiThread(() -> {
                box.removeAllViews();
                box.addView(row(act, ui, "本机", Build.BRAND + " / " + Build.MANUFACTURER));
                for (KeepAliveProbe.Item it : items) {
                    box.addView(row(act, ui, it.name, it.value));
                }
                if (!deep) {
                    TextView note = ui.text("没检测到 root：上面是无需权限就能读的部分。"
                                    + "授权 root 后重新读取，会多出 AppOps 后台权限的真实值。",
                            Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
                    note.setLineSpacing(ui.dp(2), 1f);
                    note.setPadding(0, ui.dp(8), 0, 0);
                    box.addView(note);
                }
            });
        }, "magpie-keepalive-probe").start();
    }

    /**
     * 一行「键 —— 值」，值靠右，下方带一条分隔线。
     *
     * <p>注意：分隔线必须加在外层的纵向容器里，不能加进横向 row ——
     * 加进 row 会变成「横排里的一个 MATCH_PARENT 宽 1px 的子项」，
     * 把整行撑高、文字被挤到角落（2026-12-22 实测踩过）。
     */
    private static LinearLayout row(Activity act, Ui ui, String k, String v) {
        LinearLayout wrap = ui.column();

        LinearLayout r = ui.row();
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(0, ui.dp(12), 0, ui.dp(12));
        TextView key = ui.text(k, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        r.addView(key, ui.weight(1));
        TextView val = ui.textColor(v, Ui.SP_BODY_LG, valueColor(act, v), true);
        val.setGravity(android.view.Gravity.END);
        val.setTextIsSelectable(true);
        r.addView(val);
        wrap.addView(r, ui.matchWrap());

        View d = new View(act);
        d.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        d.setAlpha(0.4f);
        wrap.addView(d, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1))));
        return wrap;
    }

    /** 值的语义色：allow / 豁免 / 运行中 = 绿；deny / 未 / 未运行 = 橙；其它灰。 */
    private static int valueColor(Activity act, String v) {
        if (v == null) {
            return uiColor(act, M3.ON_SURFACE_VARIANT);
        }
        String s = v.toLowerCase(Locale.US);
        if (s.contains("allow") || s.contains("已豁免") || s.contains("运行中")
                || s.contains("exempted") || s.contains("active")) {
            return Pastel.fg(act, Pastel.MINT);
        }
        if (s.contains("deny") || s.contains("ignore") || s.contains("未豁免")
                || s.contains("未运行") || s.contains("restricted") || s.contains("rare")) {
            return Pastel.fg(act, Pastel.SAND);
        }
        return uiColor(act, M3.ON_SURFACE);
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

    private static int uiColor(Activity act, int role) {
        return M3.current(act)[role];
    }

    // ==================================================================
    // root：读 / 写 MIUI 省电策略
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
