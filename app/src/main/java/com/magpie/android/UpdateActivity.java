package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;

/**
 * 更新页：问一次 GitHub（其实是 magpie 的发布清单），把新版拉下来换掉旧二进制。
 *
 * <p>magpie 本体是那个 ELF，不是这个 APK，所以更新完 Web UI 也跟着变新 ——
 * 重启网关就位。APK 里的 UI 只有这一页和设置页。
 */
public class UpdateActivity extends Activity {

    private static final String TAG = "MagpieUpdate";

    private TextView curVersion;
    private TextView latestVersion;
    private TextView status;
    private TextView notes;
    private ProgressBar progress;
    /** 操作行（整行可点，禁用时整行变淡）。 */
    private View rowCheck, rowUpdateNow, rowOpenPage, rowRollback, rowChangeSource, rowTestSource;
    private TextView tipLabel;
    /** 更新说明的容器（markdown 渲染进去）。 */
    private LinearLayout notesHost;

    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 主题计算用；按钮和 markdown 都从它取令牌。 */
    private Ui theme;
    /** 渲染出来的更新说明（markdown），替换掉 XML 里那个纯文本 TextView。 */
    private View notesView;
    private volatile boolean busy;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            paint();
            if (busy || Updater.isRunning()) {
                ui.postDelayed(this, 400);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 顺序要紧：theme 必须在 buildPage 之前建好，页面里的尺寸/颜色都从它取
        theme = new Ui(this);
        setContentView(buildPage());
        applyTheme();
        showLocalVersion();
        Updater.Release known = Updater.lastChecked();
        if (known != null) {
            showRelease(known);
        }
        if (Updater.isRunning()) {
            busy = true;
            ui.post(tick);
        } else if (known == null && System.currentTimeMillis() - Prefs.lastCheck(this) > 60_000) {
            checkForUpdates(false);
        }
    }

    /**
     * 页面结构照设置页：白卡 + 行 + 发丝分隔 + 右侧箭头。
     *
     * <p>原来是一串系统 Button，即便换了配色也还是"一整排按钮"，和设置页那种
     * 卡片行不是一套东西。这里改成行式：图标 + 标题 + 箭头，主次靠文字颜色区分。
     */
    private View buildPage() {
        int[] c = M3.current(this);
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.setFillViewport(true);
        sc.setBackgroundColor(M3.pageBg(this, c));

        LinearLayout col = theme.column();
        col.setPadding(theme.dp(16), theme.dp(12), theme.dp(16), theme.dp(28));

        // ---- 版本卡 ----
        LinearLayout verCard = cardBox(20);
        LinearLayout nums = theme.row();
        nums.setPadding(theme.dp(16), theme.dp(14), theme.dp(16), theme.dp(6));
        curVersion = versionCell(nums, R.string.update_current);
        latestVersion = versionCell(nums, R.string.update_latest);
        verCard.addView(nums);

        status = theme.text("", Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        status.setPadding(theme.dp(16), theme.dp(6), theme.dp(16), theme.dp(14));
        status.setLineSpacing(theme.dp(3), 1f);
        verCard.addView(status);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, theme.dp(4));
        plp.leftMargin = theme.dp(16);
        plp.rightMargin = theme.dp(16);
        plp.bottomMargin = theme.dp(12);
        verCard.addView(progress, plp);
        addBlock(col, verCard);

        // ---- 操作卡 ----
        LinearLayout actCard = cardBox(20);
        rowCheck = actionRow(actCard, "检查更新", R.drawable.ic_rotate_cw, M3.PRIMARY, true,
                v -> checkForUpdates(true));
        rowUpdateNow = actionRow(actCard, getString(R.string.update_now),
                R.drawable.ic_download, M3.ON_SURFACE, false,
                v -> installNow());
        rowOpenPage = actionRow(actCard, getString(R.string.update_page),
                R.drawable.ic_external_link, M3.ON_SURFACE, false, v -> openReleasePage());
        rowRollback = actionRow(actCard, getString(R.string.update_rollback),
                R.drawable.ic_arrow_down_to_line, M3.ON_SURFACE, false,
                v -> confirmRollback());
        rowChangeSource = actionRow(actCard, getString(R.string.update_change_source),
                R.drawable.ic_route, M3.ON_SURFACE, false,
                v -> UpdateMirror.showPicker(this, () -> checkForUpdates(true)));
        rowTestSource = actionRow(actCard, getString(R.string.update_test_source),
                R.drawable.ic_stethoscope, M3.ON_SURFACE, false, v -> {
                    status.setText(R.string.update_testing);
                    UpdateMirror.testCurrentAsync(this, this::showTestResult);
                });
        tipLabel = actionRow(actCard, tipText(), R.drawable.ic_bell, M3.ON_SURFACE, false,
                v -> {
                    boolean now = !Prefs.kernelUpdateTip(this);
                    Prefs.setKernelUpdateTip(this, now);
                    tipLabel.setText(tipText());
                });
        addBlock(col, actCard);

        // ---- 更新说明 ----
        TextView label = theme.section(getString(R.string.update_notes));
        label.setPadding(theme.dp(4), theme.dp(20), theme.dp(4), theme.dp(4));
        col.addView(label);
        notesHost = theme.column();
        col.addView(notesHost);

        sc.addView(col, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sc;
    }

    private String tipText() {
        return Prefs.kernelUpdateTip(this)
                ? getString(R.string.update_tip_on) : getString(R.string.update_tip_off);
    }

    private LinearLayout cardBox(float radiusDp) {
        LinearLayout box = theme.column();
        box.setBackground(theme.card(radiusDp));
        return box;
    }

    private void addBlock(LinearLayout col, View card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = theme.dp(12);
        col.addView(card, lp);
    }

    /** 版本卡里的一格：小标签 + 大数字，两格等分。 */
    private TextView versionCell(LinearLayout parent, int labelRes) {
        LinearLayout box = theme.column();
        TextView l = theme.text(getString(labelRes), Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        box.addView(l);
        TextView v = theme.text("—", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        box.addView(v, theme.wrap());
        parent.addView(box, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    /**
     * 一行操作：图标 + 标题 + 箭头，整行可点，行间一条发丝分隔。
     *
     * @param tint   标题颜色令牌
     * @param bold   主操作用粗体
     */
    private TextView actionRow(LinearLayout card, String title, int iconRes, int tint,
                               boolean bold, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(theme.dp(16), theme.dp(14), theme.dp(16), theme.dp(14));
        int ripple = selectableBg();
        if (ripple != 0) {
            row.setBackgroundResource(ripple);
        }
        row.setClickable(true);
        row.setOnClickListener(onClick);

        row.addView(theme.icon(iconRes, tint == M3.PRIMARY ? M3.PRIMARY : M3.ON_SURFACE_VARIANT,
                20));
        TextView t = theme.text(title, Ui.SP_BODY_LG, tint, bold);
        LinearLayout.LayoutParams tlp = theme.wrap();
        tlp.leftMargin = theme.dp(12);
        row.addView(t, tlp);
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        row.addView(theme.icon(R.drawable.ic_chevron_right, M3.ON_SURFACE_VARIANT, 18));

        if (card.getChildCount() > 0) {
            card.addView(divider());
        }
        card.addView(row);
        return t;
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(theme.col(M3.OUTLINE_VARIANT) & 0x33FFFFFF
                | (theme.col(M3.OUTLINE_VARIANT) & 0x00FFFFFF));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, theme.dp(0.5f)));
        lp.leftMargin = theme.dp(48);
        d.setLayoutParams(lp);
        return d;
    }

    private int selectableBg() {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    private void openReleasePage() {
        String url = Updater.RELEASES_PAGE;
        Updater.Release r = Updater.lastChecked();
        if (r != null && r.page != null && r.page.length() > 0) {
            url = r.page;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void applyTheme() {
        int[] c = M3.current(this);
        progress.setProgressTintList(ColorStateList.valueOf(c[M3.PRIMARY]));
        progress.setProgressBackgroundTintList(
                ColorStateList.valueOf(c[M3.SURFACE_CONTAINER_HIGHEST]));
    }

    /** 「下载并安装」启用态 + alpha 一起改：只 setEnabled 不改 alpha 会一直半灰。 */
    private void setUpdateEnabled(boolean on) {
        if (rowUpdateNow == null) {
            return;
        }
        rowUpdateNow.setEnabled(on);
        rowUpdateNow.setAlpha(on ? 1f : 0.45f);
        rowUpdateNow.setClickable(on);
    }

    private void showTestResult(String result) {
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(R.string.update_test_result)
                .setMessage(result)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        // 检测结果要让用户看到：点外部不再静默关掉
        d.setCanceledOnTouchOutside(false);
        d.setCancelable(false);
        d.show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Updater.isRunning() || busy) {
            ui.post(tick);
        } else {
            paint();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    // ------------------------------------------------------------------

    private void showLocalVersion() {
        String cached = Prefs.installedVersion(this);
        if (cached.length() > 0) {
            curVersion.setText(cached);
        }
        new Thread(() -> {
            String v = Updater.localVersion(this);
            if (v.length() == 0) {
                return;
            }
            ui.post(() -> curVersion.setText(v));
        }, "magpie-version").start();
    }

    private void checkForUpdates(boolean loud) {
        if (busy || Updater.isRunning()) {
            return;
        }
        busy = true;
        status.setText(R.string.update_checking);
        setUpdateEnabled(false);
        ui.post(tick);
        new Thread(() -> {
            try {
                Updater.Release rel = Updater.latest(this);
                String local = Updater.localVersion(this);
                if (local.length() == 0) {
                    local = Prefs.installedVersion(this);
                }
                boolean newer = Updater.newer(rel.version, local);
                Prefs.noteChecked(this, newer ? rel.version : "");
                final String localFinal = local;
                ui.post(() -> {
                    busy = false;
                    showRelease(rel);
                    curVersion.setText(localFinal.length() > 0 ? localFinal : "?");
                    setUpdateEnabled(rel.hasAsset());
                    boolean localNewer = Updater.newer(localFinal, rel.version);
                    if (newer) {
                        status.setText(R.string.update_available);
                    } else if (localNewer) {
                        status.setText(getString(R.string.update_local_newer, rel.version));
                    } else {
                        status.setText(R.string.update_up_to_date);
                    }
                    if (!rel.hasAsset() && newer) {
                        status.setText("这一版没有 " + Updater.assetName());
                    }
                    paint();
                });
            } catch (Throwable e) {
                // 不只 IOException：JSON 解析、OOM、SecurityException 都会逃出去，
                // 一逃出去 busy 就永远是 true，之后所有检查和下载都被挡死。
                final String why = e.getMessage() == null ? e.toString() : e.getMessage();
                ui.post(() -> {
                    busy = false;
                    status.setText("检查失败：" + why + "\n可点「更换更新源」换镜像后重试。");
                    paint();
                    if (loud) {
                        Toast.makeText(this, why, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "magpie-check").start();
    }

    private void showRelease(Updater.Release rel) {
        latestVersion.setText(rel.version);
        if (rel.notes != null && rel.notes.trim().length() > 0) {
            setNotes(rel.notes.trim());
        } else {
            setNotes("（这一版没有说明）");
        }
    }

    /**
     * 更新说明按 markdown 渲染。
     *
     * <p>发布说明是 markdown（{@code ##} 标题、列表、链接、行内代码）。原来直接
     * 塞进一个 monospace TextView，页面上就出现一堆 {@code ##} 和反引号。
     * 换成 {@link PluginMarkdown}：标题、列表、链接、代码块都按全站风格画，
     * 解析失败它会自己退回纯文本，不会白屏。
     */
    private void setNotes(String md) {
        try {
            notesHost.removeAllViews();
            notesHost.addView(PluginMarkdown.renderView(this, theme, md));
        } catch (Throwable t) {
            notesHost.addView(theme.text(md, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false));
        }
    }

    private void installNow() {
        if (busy || Updater.isRunning()) {
            Toast.makeText(this, R.string.update_working, Toast.LENGTH_SHORT).show();
            return;
        }
        Updater.Release rel = Updater.lastChecked();
        if (rel == null) {
            checkForUpdates(true);
            return;
        }
        busy = true;
        Updater.markRunning("准备下载…");
        setUpdateEnabled(false);
        rowCheck.setEnabled(false);
        rowCheck.setAlpha(0.45f);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        ui.post(tick);

        new Thread(() -> {
            String installed = null;
            String failure = null;
            try {
                installed = Updater.install(this, rel, new Updater.Step() {
                    @Override
                    public void status(String text) {
                        Updater.setStage(text);
                    }

                    @Override
                    public void progress(long done, long total) {
                        Updater.setProgress(done, total);
                    }
                });
            } catch (Throwable e) {
                // 同上：非 IOException 逃出去会留下 Updater.running=true，之后再也点不动
                failure = e.getMessage() == null ? e.toString() : e.getMessage();
                Log.e(TAG, "更新失败", e);
                Updater.markFailed(failure);
            }
            final String ok = installed;
            final String bad = failure;
            ui.post(() -> {
                busy = false;
                rowCheck.setEnabled(true);
                rowCheck.setAlpha(1f);
                if (ok != null) {
                    Updater.markDone();
                    curVersion.setText(ok);
                    latestVersion.setText(ok);
                    status.setText(R.string.update_done);
                    progress.setProgress(100);
                    // 换上的二进制要重启才跑得起来；重启完 WebView 会自己重新加载
                    GatewayService.restart(UpdateActivity.this);
                    Toast.makeText(this, "已更新到 " + ok, Toast.LENGTH_LONG).show();
                    setResult(RESULT_OK);
                    ui.postDelayed(this::finish, 1200);
                } else {
                    Updater.markFailed(bad);
                    status.setText("更新失败：" + bad);
                    progress.setVisibility(View.GONE);
                    setUpdateEnabled(true);
                }
                paint();
            });
        }, "magpie-install").start();
    }

    private void confirmRollback() {
        if (busy || Updater.isRunning()) {
            return;
        }
        AlertDialog d = new AlertDialog.Builder(this)
                .setMessage(R.string.update_confirm_rollback)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d2, w) -> doRollback())
                .create();
        // 回滚是不可逆操作：必须明确点「取消」或「确定」
        d.setCanceledOnTouchOutside(false);
        d.setCancelable(false);
        d.show();
    }

    private void doRollback() {
        busy = true;
        status.setText("回滚中…");
        new Thread(() -> {
            String failure = null;
            try {
                Updater.rollback(this);
            } catch (IOException e) {
                failure = e.getMessage();
            }
            final String bad = failure;
            ui.post(() -> {
                busy = false;
                if (bad == null) {
                    showLocalVersion();
                    status.setText(R.string.update_rollback_done);
                    GatewayService.restart(UpdateActivity.this);
                    setResult(RESULT_OK);
                } else {
                    status.setText("回滚失败：" + bad);
                }
            });
        }, "magpie-rollback").start();
    }

    // ------------------------------------------------------------------

    /** 把静态状态画到界面上；下载中重进这一页也能接着看。 */
    private void paint() {
        if (Updater.isRunning()) {
            progress.setVisibility(View.VISIBLE);
            String s = Updater.stage();
            long d = Updater.done();
            long t = Updater.total();
            if (t > 0 && d >= 0) {
                int pct = (int) Math.min(100, Math.max(0, d * 100 / t));
                progress.setProgress(pct);
                status.setText(String.format(Locale.ROOT, "%s  %s / %s", s, mb(d), mb(t)));
            } else {
                status.setText(s);
            }
            setUpdateEnabled(false);
            rowCheck.setEnabled(false);
            rowCheck.setAlpha(0.45f);
            return;
        }
        // 非运行态：确保「检查更新」是可用的实色按钮（曾因 setEnabled(false) 后未复位而变灰）
        rowCheck.setEnabled(true);
        rowCheck.setAlpha(1f);
        String err = Updater.error();
        if (err != null && err.length() > 0) {
            progress.setVisibility(View.GONE);
            status.setText("失败：" + err);
        }
    }

    private static String mb(long n) {
        if (n < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.0f KB", n / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", n / (1024.0 * 1024.0));
    }
}
