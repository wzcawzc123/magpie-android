package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.os.Build;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 「运行环境检查」面板：内核 / bun 运行时 / App 三样分别是什么版本、缺什么、能不能在这里补。
 *
 * <p>原来是「设备兼容性」，只回答「本机能不能跑 bun」这一个问题。改成检查清单后，
 * 用户一眼能看出「哪一样没到位」，并且能在这一页直接把缺的补上：
 *
 * <ul>
 *   <li><b>内核</b>：壳可以直接下载安装（复用 {@link Updater}），装完不用重装 App</li>
 *   <li><b>bun 运行时</b>：内置 bun 版随安装包自带，<b>不支持在这里单独下载</b>；
 *       非内置版由内核在需要时自行准备，这里只能催一次并回读状态</li>
 *   <li><b>App</b>：走现有的检查更新流程（下载完拉起安装器）</li>
 * </ul>
 *
 * <p>另保留一句硬性说明：Android 11 及以下（API ≤ 30）的内核缺少
 * {@code close_range}（arm64 系统调用 436，Linux 5.9 才有），bun 启动时
 * 被 seccomp 直接 SIGSYS 杀掉，进程秒退 —— 这是系统内核限制，App 侧绕不过。
 */
final class DeviceCompatSheet {

    private DeviceCompatSheet() {
    }

    /** 插件运行时是否可用（Android 12 / API 31 起）。 */
    static boolean pluginRuntimeOk() {
        return Build.VERSION.SDK_INT >= 31;
    }

    static void show(final Activity act, final Ui ui) {
        final int sdk = Build.VERSION.SDK_INT;

        SheetPanel.show(act, ui, "运行环境检查",
                "Android " + android.os.Build.VERSION.RELEASE
                        + "（API " + sdk + "）· " + Build.MODEL,
                new SheetPanel.Body() {
                    @Override
                    public void build(final LinearLayout list, final Dialog dlg) {

                        // ---------- 内核 ----------
                        final boolean kernelOk = GatewayService.kernelInstalled(act);
                        String kernelVer = "";
                        try {
                            kernelVer = Updater.localVersion(act);
                        } catch (Throwable ignored) {
                        }
                        envCard(ui, list, "内核",
                                kernelOk
                                        ? ("已安装" + (kernelVer.isEmpty() ? "" : " · v" + kernelVer))
                                        : "未安装（没有内核跑不起来）",
                                kernelOk,
                                kernelOk ? "检查并更新" : "下载安装",
                                v -> downloadKernel(act, ui, (TextView) v));

                        // ---------- bun 运行时 ----------
                        final boolean bundled = GatewayService.isBundledBun(act);
                        final boolean runtimeOk = sdk >= 31;
                        final TextView bunStatus = envCard(ui, list, "bun 运行时",
                                bundled ? "已内置（随安装包）" : "读取中…",
                                true,
                                bundled ? "不支持下载" : "下载",
                                v -> downloadBun(act, ui, bundled, (TextView) v, list));
                        // 非内置版：读一次 /api/plugins 拿真实 bun / bunVersion
                        if (!bundled) {
                            refreshBunStatus(act, ui, bunStatus);
                        }

                        // ---------- App ----------
                        final String appVer = ShellUpdater.localVersion(act);
                        // bun 版不支持在这里更新：它的安装包是单独的产物
                        // （targetSdk 34、带内置运行时），和轻量包/完整版不是一条线，
                        // 在这里直接下轻量包会把内置运行时顶掉，所以只提示去手动下。
                        envCard(ui, list, "App",
                                "v" + appVer + (bundled ? " · bun 版" : ""),
                                true,
                                bundled ? "手动下载" : "下载",
                                v -> {
                                    if (bundled) {
                                        sayBunNoDirectUpdate(act);
                                    } else {
                                        checkAppUpdate(act, ui, (TextView) v);
                                    }
                                });

                        // ---------- 说明 ----------
                        if (!runtimeOk) {
                            list.addView(ui.groupTitle(R.drawable.ic_battery, "为什么插件跑不起来"));
                            TextView why = ui.text(
                                    "Android 11 及以下的系统内核缺少 close_range 系统调用"
                                            + "（arm64 编号 436，Linux 5.9 才加入）。"
                                            + "bun 一启动就要用它批量关闭文件描述符，"
                                            + "被系统的 seccomp 安全策略直接终止（SIGSYS），进程秒退。\n\n"
                                            + "实测 bun 1.0.30 / 1.1.38 / 1.4.2 的二进制里都含这个调用，"
                                            + "降级内核或换 bun 版本都没用。这是系统限制，App 绕不过。",
                                    Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
                            why.setLineSpacing(ui.dp(4), 1f);
                            list.addView(why, ui.matchWrap(12));
                        }

                        list.addView(ui.groupTitle(R.drawable.ic_check, "其它说明"));
                        TextView tip = ui.text(
                                "· 内核与 bun 都是独立的，换内核不用重装 App\n"
                                        + "· 内置 bun 版的 bun 打包在安装包里，只能整包升级\n"
                                        + "· App 更新走系统安装器，装完自动覆盖",
                                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
                        tip.setLineSpacing(ui.dp(3), 1f);
                        list.addView(tip, ui.matchWrap(8));
                    }
                });
    }

    /**
     * 一行环境：名字 + 状态大字 + 右侧按钮。返回状态那行 TextView，调用方可以后续更新它。
     */
    private static TextView envCard(Ui ui, LinearLayout list, String name,
                                    String status, boolean ok, String btnLabel,
                                    android.view.View.OnClickListener onBtn) {
        LinearLayout card = ui.card();
        // 竖排：名字 / 状态 / 按钮。横排把状态挤在名字右边时，
        // 「未安装（没有内核跑不起来）」这种长文案会被压成两行很难看。
        card.addView(ui.text(name, Ui.SP_TITLE, M3.ON_SURFACE, true), ui.matchWrap());
        TextView statusTv = ui.text(status, Ui.SP_BODY,
                ok ? M3.TERTIARY : M3.ERROR, false);
        statusTv.setLineSpacing(ui.dp(2), 1f);
        LinearLayout.LayoutParams slp = ui.matchWrap();
        slp.topMargin = ui.dp(4);
        card.addView(statusTv, slp);

        LinearLayout btn = ui.actionButton(0, btnLabel, 0, true);
        LinearLayout.LayoutParams blp = ui.wrap();
        blp.topMargin = ui.dp(10);
        // 回调里拿到的应该是状态那一行（调用方要改它），不是按钮本身
        btn.setOnClickListener(v -> onBtn.onClick(statusTv));
        card.addView(btn, blp);

        LinearLayout.LayoutParams clp = ui.matchWrap(8);
        list.addView(card, clp);
        return statusTv;
    }

    /**
     * bun 版不支持在这类面板里直接下载/更新。
     *
     * <p>为什么：bun 版的 APK 是单独产物（targetSdk 34、内置 libmagpiebun.so，
     * 体积 200MB 级），和轻量包/完整版不是同一条发布线。在这里下到的是普通包，
     * 装上去会把内置运行时顶掉，反而更难用。所以只引导到 Release 页手动选包。
     */
    private static void sayBunNoDirectUpdate(final Activity act) {
        new android.app.AlertDialog.Builder(act)
                .setTitle("bun 版不支持在这里下载")
                .setMessage("你装的是内置 bun 版：它的安装包是单独的产物"
                        + "（自带运行时、体积也大），和这里的通用包不是一条线。"
                        + "在这里下到的包会把内置运行时顶掉，所以不提供直接下载。\n\n"
                        + "要升级请到 Release 页手动下载名字里带 bun 的那个包。")
                .setPositiveButton("打开 Release 页", (d, w) -> {
                    try {
                        act.startActivity(new android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(Updater.RELEASES_PAGE)));
                    } catch (Throwable ignored) {
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** 内核下载/更新：直接复用 Updater 的完整流程，装完不用重装 App。 */
    private static void downloadKernel(final Activity act, final Ui ui, final TextView status) {
        if (Updater.isRunning()) {
            status.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
            status.setText("已经有一个内核更新在跑");
            return;
        }
        status.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
        status.setText("正在检查内核新版本…");
        new Thread(() -> {
            String err = null;
            String found = "";
            try {
                Updater.Release rel = Updater.latest(act);
                final String ver = rel.version;
                found = ver;
                String local = Updater.localVersion(act);
                if (!Updater.newer(rel.version, local)) {
                    final String v = local;
                    act.runOnUiThread(() -> {
                        status.setTextColor(ui.col(M3.TERTIARY));
                        status.setText("已是最新 · v" + v);
                    });
                    return;
                }
                act.runOnUiThread(() -> status.setText("正在下载内核 v" + ver + "…"));
                Updater.install(act, rel, new Updater.Step() {
                    @Override
                    public void status(String text) {
                        act.runOnUiThread(() -> status.setText(text));
                    }

                    @Override
                    public void progress(long done, long total) {
                        // 内核包 100MB 级，给个百分比让用户知道在动
                        if (total <= 0) {
                            return;
                        }
                        final int p = (int) Math.min(100, done * 100 / total);
                        act.runOnUiThread(() -> status.setText("正在下载内核 " + p + "%"));
                    }
                });
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String e = err;
            final String v2 = found;
            act.runOnUiThread(() -> {
                if (e != null) {
                    status.setTextColor(ui.col(M3.ERROR));
                    status.setText("更新失败：" + e);
                } else {
                    status.setTextColor(ui.col(M3.TERTIARY));
                    status.setText("已安装内核 v" + v2);
                    android.widget.Toast.makeText(act, "内核已更新，正在重启网关…",
                            android.widget.Toast.LENGTH_SHORT).show();
                    try {
                        GatewayService.restart(act);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }, "compat-kernel-dl").start();
    }

    /** 读一次 /api/plugins，把真实 bun 状态写进那一行。 */
    private static void refreshBunStatus(final Activity act, final Ui ui,
                                         final TextView status) {
        if (!GatewayService.isAlive()) {
            status.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
            status.setText("未检测（网关没在跑）");
            return;
        }
        new Thread(() -> {
            String text;
            boolean ok;
            try {
                MagpieApi.Result r = MagpieApi.get(act, "/api/plugins",
                        MagpieApi.CONNECT_MS, MagpieApi.READ_MS);
                boolean has = r != null && r.ok() && r.json() != null
                        && r.json().optBoolean("bun", false);
                String ver = (r != null && r.json() != null)
                        ? r.json().optString("bunVersion", "") : "";
                if (has) {
                    ok = true;
                    text = ver.isEmpty() ? "已就绪" : ("已就绪 · Bun " + ver);
                } else {
                    ok = false;
                    text = pluginRuntimeOk()
                            ? "未安装（装插件时内核会自动下载）"
                            : "系统不支持（Android 11 及以下）";
                }
            } catch (Throwable t) {
                text = "读取失败";
                ok = false;
            }
            final String tx = text;
            final boolean fok = ok;
            act.runOnUiThread(() -> {
                if (act.isFinishing()) {
                    return;
                }
                status.setTextColor(ui.col(fok ? M3.TERTIARY : M3.ERROR));
                status.setText(tx);
            });
        }, "compat-bun-read").start();
    }

    /**
     * 下载 bun。
     *
     * <p>内置 bun 版**不支持**在这里单独下载：bun 是打包在 APK 里的
     * （lib/arm64-v8a/libmagpiebun.so），单独换一份会和包内那份打架，
     * 只能整包升级。非内置版由内核在装插件时自己准备，这里只能催一次
     * 并回读状态，不假装能“下载”。
     */
    private static void downloadBun(final Activity act, final Ui ui,
                                    final boolean bundled, final TextView status,
                                    final LinearLayout list) {
        if (bundled) {
            android.widget.Toast.makeText(act,
                    "当前是内置 bun 版：bun 已随安装包内置，不支持在这里单独下载",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (!pluginRuntimeOk()) {
            status.setTextColor(ui.col(M3.ERROR));
            status.setText("系统不支持（需要 Android 12 及以上）");
            return;
        }
        if (!GatewayService.isAlive()) {
            android.widget.Toast.makeText(act, "先启动网关，再让内核准备运行时",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        status.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
        status.setText("正在让内核准备运行时…");
        new Thread(() -> {
            try {
                MagpieApi.post(act, "/api/plugins/check", "{}", MagpieApi.READ_SLOW_MS);
            } catch (Throwable ignored) {
            }
            // 回读一次看有没有变化
            String text;
            boolean ok;
            try {
                MagpieApi.Result r = MagpieApi.get(act, "/api/plugins",
                        MagpieApi.CONNECT_MS, MagpieApi.READ_MS);
                boolean has = r != null && r.ok() && r.json() != null
                        && r.json().optBoolean("bun", false);
                String ver = (r != null && r.json() != null)
                        ? r.json().optString("bunVersion", "") : "";
                ok = has;
                text = has
                        ? (ver.isEmpty() ? "已就绪" : "已就绪 · Bun " + ver)
                        : "还没就绪：内核会在安装插件时自动下载";
            } catch (Throwable t) {
                ok = false;
                text = "读取失败";
            }
            final String tx = text;
            final boolean fok = ok;
            act.runOnUiThread(() -> {
                if (act.isFinishing()) {
                    return;
                }
                status.setTextColor(ui.col(fok ? M3.TERTIARY : M3.ON_SURFACE_VARIANT));
                status.setText(tx);
                if (!fok) {
                    android.widget.Toast.makeText(act,
                            "运行时由内核在装插件时自行下载；也可以到控制后台触发一次",
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }, "compat-bun-prepare").start();
    }

    /** App 更新：走现有检查更新流程（检查 → 下载 → 拉起安装器）。 */
    private static void checkAppUpdate(final Activity act, final Ui ui,
                                       final TextView status) {
        status.setTextColor(ui.col(M3.ON_SURFACE_VARIANT));
        status.setText("正在检查 App 新版本…");
        ShellUpdater.check(act, r -> {
            if (act.isFinishing()) {
                return;
            }
            if (!r.ok()) {
                status.setTextColor(ui.col(M3.ERROR));
                status.setText("检查失败：" + r.error);
                return;
            }
            String local = ShellUpdater.localVersion(act);
            if (!ShellUpdater.newer(r.latestTag, local)) {
                status.setTextColor(ui.col(M3.TERTIARY));
                status.setText("已是最新 · v" + local);
                return;
            }
            status.setTextColor(ui.col(M3.PRIMARY));
            status.setText("发现新版本 " + r.latestTag + "，正在准备下载…");
            if (!r.hasApk()) {
                android.widget.Toast.makeText(act, "这个版本没有可直接下载的包，打开 Release 页",
                        android.widget.Toast.LENGTH_LONG).show();
                try {
                    act.startActivity(new android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(r.page)));
                } catch (Throwable ignored) {
                }
                return;
            }
            String mirror = Prefs.shellMirror(act);
            ShellUpdateFlow.downloadAndInstall(act,
                    ShellUpdater.mirrored(mirror, r.downloadUrl),
                    dlg -> {
                        if (dlg.getWindow() != null) {
                            dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
                        }
                    });
        });
    }
}
