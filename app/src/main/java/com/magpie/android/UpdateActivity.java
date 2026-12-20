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
    private Button check;
    private Button updateNow;
    private Button openPage;
    private Button rollback;
    private Button changeSource;
    private Button testSource;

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
        setContentView(R.layout.activity_update);
        setTitle(R.string.update_title);

        int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (sbId > 0) {
            View page = findViewById(R.id.update_root);
            page.setPadding(page.getPaddingLeft(),
                    getResources().getDimensionPixelSize(sbId) + page.getPaddingTop(),
                    page.getPaddingRight(), page.getPaddingBottom());
        }

        curVersion = findViewById(R.id.cur_version);
        latestVersion = findViewById(R.id.latest_version);
        status = findViewById(R.id.update_status);
        notes = findViewById(R.id.notes);
        progress = findViewById(R.id.progress);
        check = findViewById(R.id.check);
        updateNow = findViewById(R.id.update_now);
        openPage = findViewById(R.id.open_page);
        rollback = findViewById(R.id.rollback);
        changeSource = findViewById(R.id.change_source);
        testSource = findViewById(R.id.test_source);

        android.widget.Button tipBtn = findViewById(R.id.toggle_tip);
        tipBtn.setText(Prefs.kernelUpdateTip(this) ? R.string.update_tip_on : R.string.update_tip_off);
        tipBtn.setOnClickListener(v -> {
            boolean now = !Prefs.kernelUpdateTip(this);
            Prefs.setKernelUpdateTip(this, now);
            tipBtn.setText(now ? R.string.update_tip_on : R.string.update_tip_off);
        });

        check.setOnClickListener(v -> checkForUpdates(true));
        updateNow.setOnClickListener(v -> installNow());
        openPage.setOnClickListener(v -> {
            String url = Updater.RELEASES_PAGE;
            Updater.Release r = Updater.lastChecked();
            if (r != null && r.page.length() > 0) {
                url = r.page;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(this, url, Toast.LENGTH_LONG).show();
            }
        });
        rollback.setOnClickListener(v -> confirmRollback());
        changeSource.setOnClickListener(v -> UpdateMirror.showPicker(this,
                () -> checkForUpdates(true)));
        testSource.setOnClickListener(v -> {
            status.setText(R.string.update_testing);
            UpdateMirror.testCurrentAsync(this, this::showTestResult);
        });

        theme = new Ui(this);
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

    /** M3：surface 底，两组数字 + 说明文字按令牌上色，四个按钮分别是
     *  filled / filled / outlined / text。 */
    private void applyTheme() {
        int[] c = M3.current(this);
        findViewById(R.id.update_root).setBackgroundColor(M3.pageBg(this, c));

        int[][] texts = {{R.id.label_current, M3.ON_SURFACE_VARIANT},
                {R.id.label_latest, M3.ON_SURFACE_VARIANT},
                {R.id.label_notes, M3.ON_SURFACE_VARIANT},
                {R.id.cur_version, M3.ON_SURFACE},
                {R.id.latest_version, M3.ON_SURFACE},
                {R.id.update_status, M3.ON_SURFACE_VARIANT},
                {R.id.notes, M3.ON_SURFACE_VARIANT}};
        for (int[] pair : texts) {
            ((TextView) findViewById(pair[0])).setTextColor(c[pair[1]]);
        }

        // 检查更新：白底次按钮，但文字用主色（区别于其余纯次要动作）
        outlined(check, c);
        check.setTextColor(c[M3.PRIMARY]);
        filled(updateNow, c);
        outlined(openPage, c);
        outlined(rollback, c);
        outlined(changeSource, c);
        outlined(testSource, c);
        // 新加的「内核更新提示」按钮也统一样式（圆角描边蓝字），否则是系统默认灰
        Button tip = findViewById(R.id.toggle_tip);
        if (tip != null) {
            outlined(tip, c);
        }

        progress.setProgressTintList(ColorStateList.valueOf(c[M3.PRIMARY]));
        progress.setProgressBackgroundTintList(
                ColorStateList.valueOf(c[M3.SURFACE_CONTAINER_HIGHEST]));
    }

    /**
     * 主要动作：柔和主色底 + 主色文字。
     *
     * <p>原来是实心 {@code PRIMARY} 蓝块，整页看下来和别的页面（白卡 + 发丝边 +
     * 近黑字）不像同一套设计。全站主按钮本来就是「主色容器与底色各半」的浅底，
     * 这里对齐过来。
     */
    private void filled(Button b, int[] c) {
        // 主动作：柔和主色底 + 1dp 主色细边 + 主色粗体。
        // 只把底色调到页面底色附近（上一版）就"有字没有底"，看不出是按钮；
        // 加一圈细边把形状找回来，又不至于像原来的实心蓝块那么重。
        GradientDrawable bg = round(mix(c[M3.PRIMARY_CONTAINER], c[M3.SURFACE], 0.55f), 14);
        bg.setStroke(dp(1), mix(c[M3.PRIMARY], c[M3.SURFACE], 0.35f));
        b.setBackground(bg);
        b.setTextColor(c[M3.PRIMARY]);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setAlpha(b.isEnabled() ? 1f : 0.45f);
        sizeButton(b);
    }

    /** 次要动作：和页面里其它可点区域一致（浅容器底 + 次要文字），不再画蓝描边。 */
    /**
     * 次动作：白底 + 1dp 发丝边（和全站卡片同一套），文字用正文色。
     *
     * <p>上一版把底色换成 {@code SURFACE_CONTAINER_HIGH}，它和页面底色几乎一样，
     * 结果六个按钮全变成"飘着的字"。
     */
    private void outlined(Button b, int[] c) {
        GradientDrawable bg = round(c[M3.SURFACE], 14);
        bg.setStroke(dp(1), c[M3.OUTLINE_VARIANT]);
        b.setBackground(bg);
        b.setTextColor(c[M3.ON_SURFACE]);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        sizeButton(b);
    }

    /** 统一成 48dp 高的实心按钮：XML 里的 wrap_content 会被 Button 样式拉成一整行。 */
    private void sizeButton(Button b) {
        ViewGroup.LayoutParams lp = b.getLayoutParams();
        if (lp != null) {
            lp.height = dp(48);
            b.setLayoutParams(lp);
        }
        b.setPadding(0, 0, 0, 0);
        b.setGravity(android.view.Gravity.CENTER);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                theme.spPx(Ui.SP_BODY_LG));
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(Math.round(radiusDp)));
        return bg;
    }

    /** 两个颜色按比例混（t=0 取 a，t=1 取 b）。 */
    private static int mix(int a, int b, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int aa = (int) (((a >>> 24) & 0xFF) * (1 - k) + ((b >>> 24) & 0xFF) * k);
        int rr = (int) (((a >>> 16) & 0xFF) * (1 - k) + ((b >>> 16) & 0xFF) * k);
        int gg = (int) (((a >>> 8) & 0xFF) * (1 - k) + ((b >>> 8) & 0xFF) * k);
        int bb = (int) ((a & 0xFF) * (1 - k) + (b & 0xFF) * k);
        return (aa << 24) | (rr << 16) | (gg << 8) | bb;
    }

    /** 「下载并安装」启用态 + alpha 一起改：只 setEnabled 不改 alpha 会一直半灰。 */
    private void setUpdateEnabled(boolean on) {
        updateNow.setEnabled(on);
        updateNow.setAlpha(on ? 1f : 0.45f);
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
            if (notesView == null) {
                notesView = PluginMarkdown.renderView(this, theme, md);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(6);
                ViewGroup parent = (ViewGroup) notes.getParent();
                parent.addView(notesView, parent.indexOfChild(notes) + 1, lp);
                // 原 TextView 只保留 id，不再显示
                notes.setVisibility(View.GONE);
            } else {
                ViewGroup parent = (ViewGroup) notesView.getParent();
                int idx = parent.indexOfChild(notesView);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) notesView.getLayoutParams();
                parent.removeView(notesView);
                notesView = PluginMarkdown.renderView(this, theme, md);
                parent.addView(notesView, idx, lp);
            }
        } catch (Throwable t) {
            // 兜底：渲染崩了就退回纯文本，别让更新页打不开
            notes.setVisibility(View.VISIBLE);
            notes.setText(md);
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
        check.setEnabled(false);
        check.setAlpha(0.45f);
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
                check.setEnabled(true);
                check.setAlpha(1f);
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
            check.setEnabled(false);
            check.setAlpha(0.45f);
            return;
        }
        // 非运行态：确保「检查更新」是可用的实色按钮（曾因 setEnabled(false) 后未复位而变灰）
        check.setEnabled(true);
        check.setAlpha(1f);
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
