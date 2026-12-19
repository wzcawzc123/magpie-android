package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 壳（APK）自更新流程：查最新 tag → 确认 → 下载 APK → 拉起系统安装器。
 *
 * <p>抽出来是为了让两个入口共用：原生主界面（{@link NativeHome}）和旧的
 * 网页壳（{@link MainActivity}）。两边逻辑一样，只有对话框配色不一样。
 */
final class ShellUpdateFlow {

    private static final String TAG = "MagpieShellUpdate";

    private ShellUpdateFlow() {
    }

    /**
     * 静默检查：24 小时一次，看到新版就问一句要不要装。
     *
     * @param onStyle 给对话框上色的回调，可以是 null
     */
    static void autoCheck(final Activity act, final Style onStyle) {
        if (!Prefs.shellAutoCheck(act)) {
            return;
        }
        if (System.currentTimeMillis() - Prefs.shellLastCheck(act)
                < 24L * 60 * 60 * 1000) {
            return;
        }
        ShellUpdater.check(act, r -> {
            if (!r.ok()) {
                return; // 网络失败这次不算，下次再试
            }
            Prefs.noteShellChecked(act, r.latestTag);
            if (!ShellUpdater.newer(r.latestTag, ShellUpdater.localVersion(act))) {
                return;
            }
            final String mirror = Prefs.shellMirror(act);
            AlertDialog dlg = new AlertDialog.Builder(act)
                    .setTitle(R.string.shell_update_title)
                    .setMessage(act.getString(R.string.shell_update_auto_found, r.latestTag)
                            + pkgNote(r))
                    .setPositiveButton(R.string.shell_download_install, (d, w) -> {
                        if (r.hasApk()) {
                            downloadAndInstall(act, ShellUpdater.mirrored(mirror, r.downloadUrl),
                                    onStyle);
                        } else {
                            openPage(act, r.page);
                        }
                    })
                    .setNeutralButton(R.string.shell_open_page, (d, w) -> openPage(act, r.page))
                    .setNegativeButton(android.R.string.cancel, null)
                    .create();
            if (onStyle != null) {
                onStyle.apply(dlg);
            }
                        // 更新提醒要用户明确表态：点外部或返回键不再静默关掉。
            // 六个提示都带按钮，不会出现「关不掉」。
            dlg.setCanceledOnTouchOutside(false);
            dlg.setCancelable(false);
            dlg.show();
        });
    }

    /** 手动检查壳更新（菜单里的「检查 App 更新」）。 */
    /**
     * 「正在做某件事」的弹窗。
     *
     * <p>为什么不用系统 ProgressDialog：它是白底方角、字号也跟 App 不搭，
     * 在深色主题下更突兀。这里改成自绘内容 + AlertDialog 承载，配色走
     * M3 令牌，窗体背景和按钮由 {@link Style} 统一上色，和 App 其它弹窗一致。
     *
     * <p>下载这种能算出进度的场景传 {@code determinate=true}，会显示横条 + 百分比。
     */
    private static final class Busy {
        final AlertDialog dlg;
        final android.widget.ProgressBar bar;
        final TextView pct;
        private int lastPct = -1;

        Busy(AlertDialog dlg, android.widget.ProgressBar bar, TextView pct) {
            this.dlg = dlg;
            this.bar = bar;
            this.pct = pct;
        }

        /** 更新进度（可在后台线程调用）。百分比不变就不动 UI。 */
        void progress(final long have, final long total) {
            int p;
            if (total <= 0) {
                p = -1;                 // 长度未知 → 保持转圈
            } else {
                p = (int) Math.min(100, Math.max(0, have * 100 / total));
            }
            if (p == lastPct) {
                return;
            }
            lastPct = p;
            final int fp = p;
            dlg.getWindow();   // 触发 window 创建，避免 post 时还没有 window
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                try {
                    if (fp < 0) {
                        bar.setIndeterminate(true);
                        pct.setText("");
                    } else {
                        bar.setIndeterminate(false);
                        bar.setProgress(fp);
                        pct.setText(fp + "%");
                    }
                } catch (Throwable ignored) {
                }
            });
        }

        void dismiss() {
            try {
                if (dlg.isShowing()) {
                    dlg.dismiss();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static Busy showBusy(Activity act, Style onStyle, String title, String message,
                                 boolean determinate) {
        float d = act.getResources().getDisplayMetrics().density;
        int[] c = M3.current(act);
        int fg = c[M3.ON_SURFACE];
        int sub = c[M3.ON_SURFACE_VARIANT];

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(20 * d);
        box.setPadding(p, Math.round(18 * d), p, Math.round(18 * d));

        TextView t = new TextView(act);
        t.setText(title);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15.5f);
        t.setTextColor(fg);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        box.addView(t);

        TextView m = new TextView(act);
        m.setText(message);
        m.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        m.setTextColor(sub);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Math.round(6 * d);
        box.addView(m, mlp);

        // 两种情况尺寸完全不同：横条要铺满（6dp 高），转圈要够大（36dp）。
        // 之前给转圈也套了 6dp 高的横条参数，圆形指示器被压成一条细弧。
        android.widget.ProgressBar bar;
        LinearLayout.LayoutParams blp;
        if (determinate) {
            bar = new android.widget.ProgressBar(act, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(false);
            bar.setMax(100);
            blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(6 * d));
        } else {
            bar = new android.widget.ProgressBar(act);
            bar.setIndeterminate(true);
            final int size = Math.round(36 * d);
            blp = new LinearLayout.LayoutParams(size, size);
            blp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        }
        try {
            bar.getIndeterminateDrawable().setColorFilter(c[M3.PRIMARY],
                    android.graphics.PorterDuff.Mode.SRC_IN);
            bar.getProgressDrawable().setColorFilter(c[M3.PRIMARY],
                    android.graphics.PorterDuff.Mode.SRC_IN);
        } catch (Throwable ignored) {
        }
        blp.topMargin = Math.round(determinate ? 14 * d : 16 * d);
        box.addView(bar, blp);

        TextView pct = new TextView(act);
        pct.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
        pct.setTextColor(c[M3.PRIMARY]);
        pct.setGravity(android.view.Gravity.END);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Math.round(4 * d);
        box.addView(pct, plp);
        if (!determinate) {
            // 没有百分比可显示时不要留一条空白，框会显得很高
            pct.setVisibility(android.view.View.GONE);
        }

        AlertDialog dlg = new AlertDialog.Builder(act).setView(box).create();
        if (onStyle != null) {
            onStyle.apply(dlg);
        }
        dlg.setCanceledOnTouchOutside(false);
        dlg.setCancelable(false);
        try {
            if (!act.isFinishing()) {
                dlg.show();
            }
        } catch (Throwable ignored) {
        }
        return new Busy(dlg, bar, pct);
    }

    /** 检查中弹窗至少显示这么久：结果来得太快时避免「闪一下」。 */
    private static final long MIN_SPIN_MS = 400;

    static void checkNow(final Activity act, final Style onStyle) {
        final String local = ShellUpdater.localVersion(act);

        // 检查要发好几个网络请求（清单→重定向→镜像→API），慢的时候一两秒
        // 才有结果。不给任何反馈的话用户不知道点上了没有，会反复点。
        final Busy spin = showBusy(act, onStyle, act.getString(R.string.shell_update_title),
                act.getString(R.string.shell_checking), false);
        final long started = System.currentTimeMillis();

        ShellUpdater.check(act, r -> {
            // 先收转圈，再弹结果 —— 两个对话框不能叠着
            long used = System.currentTimeMillis() - started;
            long wait = Math.max(0L, MIN_SPIN_MS - used);
            final Runnable showResult = () -> {
                spin.dismiss();          // 先收转圈，再弹结果，两个框不叠
                showResultDialog(act, onStyle, local, r);
            };
            if (wait <= 0) {
                showResult.run();
            } else {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(showResult, wait);
            }
        });
    }

    private static void dismissQuietly(android.app.Dialog d) {
        try {
            if (d != null && d.isShowing()) {
                d.dismiss();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 把结果（有新版 / 已最新 / 检查失败）弹出来。 */
    private static void showResultDialog(final Activity act, final Style onStyle,
                                         final String local, final ShellUpdater.Result r) {
        if (act.isFinishing() || act.isDestroyed()) {
            return;
        }

        // ① 检查失败
        if (!r.ok()) {
            AlertDialog dlg = new AlertDialog.Builder(act)
                    .setTitle(R.string.shell_update_title)
                    .setMessage(act.getString(R.string.shell_update_failed, r.error)
                            + "\n可换一个更新源（镜像）后重试。")
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.update_change_source,
                            (d, w) -> UpdateMirror.showPicker(act, null))
                    .create();
            showStrict(dlg, onStyle);
            return;
        }

        // ② 已是最新
        if (!ShellUpdater.newer(r.latestTag, local)) {
            AlertDialog dlg = new AlertDialog.Builder(act)
                    .setTitle(R.string.shell_update_title)
                    .setMessage(act.getString(R.string.shell_update_latest, local))
                    .setPositiveButton(android.R.string.ok, null)
                    .create();
            showStrict(dlg, onStyle);
            return;
        }

        // ③ 有新版本：没有可下 APK 就直接开网页
        final String mirror = Prefs.shellMirror(act);
        if (!r.hasApk()) {
            openPage(act, r.page);
            return;
        }
        final String url = ShellUpdater.mirrored(mirror, r.downloadUrl);
        String mirrorName = mirror == null || mirror.isEmpty()
                ? act.getString(R.string.shell_mirror_official) : mirror;
        AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle(R.string.shell_update_title)
                .setMessage(act.getString(R.string.shell_update_available_download,
                        r.latestTag, mirrorName) + pkgNote(r))
                .setPositiveButton(R.string.shell_download_install,
                        (d, w) -> downloadAndInstall(act, url, onStyle))
                .setNeutralButton(R.string.shell_open_page,
                        (d, w) -> openPage(act, r.page))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        showStrict(dlg, onStyle);
    }

    /**
     * 弹一个「必须明确表态」的对话框：点外部或返回键不再静默关掉。
     * 这几类提示都带按钮，不会出现「关不掉」。
     */
    private static void showStrict(AlertDialog dlg, final Style onStyle) {
        if (onStyle != null) {
            onStyle.apply(dlg);
        }
        dlg.setCanceledOnTouchOutside(false);
        dlg.setCancelable(false);
        dlg.show();
    }

    /** 提示本次下载哪种包：壳子包（不换内核）/ 完整包。没有可下 APK 时返回空串。 */
    private static String pkgNote(ShellUpdater.Result r) {
        if (r == null || !r.hasApk()) {
            return "";
        }
        return "\n\n本次下载：" + pkgKindLabel(r.downloadUrl);
    }

    private static boolean isShellApk(String url) {
        return url != null && url.toLowerCase(java.util.Locale.US).endsWith("-shell.apk");
    }

    private static String pkgKindLabel(String url) {
        return isShellApk(url) ? "壳子包（不换内核）" : "完整包";
    }

    private static void openPage(Activity act, String url) {
        // 统一走 Warn.open：http 明文链接会先提示一句（NSC 为了局域网
        // 没法全域收紧，见 network_security_config.xml 的说明）
        Warn.open(act, url);
    }

    /** 下载到 cacheDir/apk/ 再拉起安装器。 */
    static void downloadAndInstall(final Activity act, final String url, final Style onStyle) {
        // 明文源直接把安装权交给同网段任何人：拒绝，并告诉用户换官方源。
        if (!ShellUpdater.safeDownloadUrl(url)) {
            AlertDialog bad = new AlertDialog.Builder(act)
                    .setTitle(R.string.shell_update_title)
                    .setMessage("这个下载地址不是 https，为了安全不会下载：\n\n" + url
                            + "\n\n请在更新设置里换回官方源，或到 Release 页手动下载。")
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.shell_open_page,
                            (d, w) -> openPage(act, ShellUpdater.releasesPage()))
                    .create();
            if (onStyle != null) {
                onStyle.apply(bad);
            }
            bad.setCanceledOnTouchOutside(false);
            bad.show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            AlertDialog dlg = new AlertDialog.Builder(act)
                    .setTitle(R.string.shell_update_title)
                    .setMessage(R.string.shell_need_unknown_source)
                    .setPositiveButton(R.string.shell_go_settings, (d, w) -> {
                        try {
                            act.startActivity(new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + act.getPackageName())));
                        } catch (Exception e) {
                            Toast.makeText(act, R.string.shell_install_failed,
                                    Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .create();
            if (onStyle != null) {
                onStyle.apply(dlg);
            }
                        // 更新提醒要用户明确表态：点外部或返回键不再静默关掉。
            // 六个提示都带按钮，不会出现「关不掉」。
            dlg.setCanceledOnTouchOutside(false);
            dlg.setCancelable(false);
            dlg.show();
            return;
        }
        // 下载能算出进度：横条 + 百分比，比一直转圈清楚得多
        final Busy busy = showBusy(act, onStyle, act.getString(R.string.shell_update_title),
                act.getString(R.string.shell_downloading), true);
        new Thread(() -> {
            File apk = null;
            String error = null;
            try {
                File dir = new File(act.getCacheDir(), "apk");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    throw new IOException("无法创建下载目录");
                }
                apk = new File(dir, "magpie-update.apk");
                download(url, apk, busy::progress);
            } catch (IOException e) {
                error = e.getMessage();
                Log.w(TAG, "下载 APK 失败: " + e);
            }
            final File file = apk;
            final String why = error;
            act.runOnUiThread(() -> {
                // 下载可能几十秒，用户早退出了：这时再 dismiss/show 会 BadTokenException
                if (act.isFinishing()
                        || (android.os.Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) {
                    return;
                }
                busy.dismiss();
                if (why != null || file == null) {
                    AlertDialog dlg = new AlertDialog.Builder(act)
                            .setTitle(R.string.shell_update_title)
                            .setMessage(act.getString(R.string.shell_download_failed, why)
                                    + "\n\n可到 Release 页手动下载完整包（没装内核、或壳子包不适用时，请下完整包）。")
                            .setPositiveButton(android.R.string.ok, null)
                            .setNeutralButton(R.string.shell_open_page,
                                    (d, w) -> openPage(act, ShellUpdater.releasesPage()))
                            .create();
                    if (onStyle != null) {
                        onStyle.apply(dlg);
                    }
                                // 更新提醒要用户明确表态：点外部或返回键不再静默关掉。
            // 六个提示都带按钮，不会出现「关不掉」。
            dlg.setCanceledOnTouchOutside(false);
            dlg.setCancelable(false);
            dlg.show();
                    return;
                }
                // 安装前必须验包：更新地址可能来自第三方镜像或用户自填的源，
                // 而 Android 安装器只对「包名相同」强制同签名 —— 不验的话，
                // 攻击者能塞不同包名的恶意包让用户点装、或塞旧版诱导降级。
                ApkVerify.Result vr = ApkVerify.check(act, file);
                if (!vr.ok) {
                    Log.w(TAG, "更新包校验不通过: " + vr.reason);
                    deleteQuietly(file);
                    AlertDialog bad = new AlertDialog.Builder(act)
                            .setTitle("更新包校验不通过")
                            .setMessage("下载到的安装包没有通过校验，已丢弃：\n\n"
                                    + vr.reason
                                    + "\n\n这通常说明下载源被替换或文件损坏。"
                                    + "建议改用官方源，或到 Release 页手动下载。")
                            .setPositiveButton(android.R.string.ok, null)
                            .setNeutralButton(R.string.shell_open_page,
                                    (d, w) -> openPage(act, ShellUpdater.releasesPage()))
                            .create();
                    if (onStyle != null) {
                        onStyle.apply(bad);
                    }
                    bad.setCanceledOnTouchOutside(false);
                    bad.show();
                    return;
                }
                Toast.makeText(act, "已下载" + pkgKindLabel(url) + "，正在打开安装器…",
                        Toast.LENGTH_SHORT).show();
                install(act, file);
            });
        }, "magpie-apk-download").start();
    }

    private static void deleteQuietly(File f) {
        try {
            if (f != null && f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void install(Activity act, File apk) {
        try {
            // 走 "apk/<名>" 路径分段（ApkFileProvider 按第一段分发到 cacheDir/apk）。
            Uri uri = Uri.parse("content://" + ApkFileProvider.AUTHORITY + "/apk/" + apk.getName());
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "拉起安装器失败: " + e);
            Toast.makeText(act, R.string.shell_install_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** 下载进度回调（have/total，total<=0 表示长度未知）。 */
    interface Progress {
        void on(long have, long total);
    }

    private static void download(String url, File dest, Progress progress) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "magpie-android-shell");
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(60_000);
        try {
            int code = c.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            File tmp = new File(dest.getAbsolutePath() + ".tmp");
            final long total = c.getContentLength();   // -1 表示服务器没给
            // 上限 400MB：正常包最大 209MB（bun 版），超过就是异常。
            // 不设上限时，一个被劫持/伪造的源可以持续写盘把手机塞满（S24）。
            final long MAX = 400L * 1024 * 1024;
            if (total > MAX) {
                throw new IOException("安装包异常大（" + total + " 字节），已中止");
            }
            long have = 0;
            long lastPost = 0;
            if (progress != null) {
                progress.on(0, total);
            }
            try (InputStream in = c.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    have += n;
                    if (have > MAX) {
                        throw new IOException("下载超过 400MB，已中止");
                    }
                    // 每 1% 或每 300ms 报一次就够了 —— 每读一块就刷 UI 反而卡
                    if (progress != null
                            && (have - lastPost) * 100L >= Math.max(total, 1)
                            || (progress != null && total <= 0 && have - lastPost >= 512 * 1024)) {
                        lastPost = have;
                        progress.on(have, total);
                    }
                }
                out.flush();
            }
            if (progress != null) {
                progress.on(have, have > 0 ? have : total);
            }
            if (!tmp.renameTo(dest)) {
                throw new IOException("写不出目标文件");
            }
        } finally {
            c.disconnect();
        }
    }

    /** 对话框上色的回调（原生界面按 M3 令牌，旧壳也按令牌）。 */
    interface Style {
        void apply(AlertDialog dlg);
    }

    /** 给原生界面用的一份现成配色。 */
    static Style m3(final Context ctx, final Ui ui) {
        return dlg -> {
            try {
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
                }
                dlg.setOnShowListener(x -> {
                    for (int id : new int[]{AlertDialog.BUTTON_POSITIVE,
                            AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE}) {
                        android.widget.Button b = dlg.getButton(id);
                        if (b != null) {
                            b.setTextColor(ui.col(M3.PRIMARY));
                            b.setBackground(ui.dialogBtnBg());
                            ViewGroup.LayoutParams blp0 = b.getLayoutParams();
                            if (blp0 instanceof LinearLayout.LayoutParams) {
                                LinearLayout.LayoutParams blp =
                                        (LinearLayout.LayoutParams) blp0;
                                blp.setMargins(ui.dp(8), 0, ui.dp(8), 0);
                                b.setLayoutParams(blp);
                            }
                        }
                    }
                });
            } catch (Exception ignored) {
            }
        };
    }
}
