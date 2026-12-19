package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 「正在做某件事」的弹窗：转圈 + 标题 + 说明（可选横条百分比）。
 *
 * <p>为什么自己画：系统 {@code ProgressDialog} 是白底方角、字号也不跟 App 搭，
 * 深色主题下更突兀，而且它那个圆形指示器在部分机型上会被压成一条细弧。
 * 这里用自绘内容 + AlertDialog 承载，配色走 M3 令牌，窗体背景交给调用方
 * 传进来的上色回调，和 App 其它弹窗一致。
 *
 * <p>用法：
 * <pre>
 *   BusyDialog d = BusyDialog.show(act, style, "导入插件", "正在导入…", true);
 *   d.progress(done, total);   // 可在后台线程调用
 *   d.dismiss();
 * </pre>
 */
final class BusyDialog {

    private final AlertDialog dlg;
    private final android.widget.ProgressBar bar;
    private final TextView pct;
    private int lastPct = -2;

    private BusyDialog(AlertDialog dlg, android.widget.ProgressBar bar, TextView pct) {
        this.dlg = dlg;
        this.bar = bar;
        this.pct = pct;
    }

    /**
     * 弹出来。
     *
     * @param determinate true = 显示横条 + 百分比；false = 只转圈
     * @param onStyle     窗体上色回调，可为 null
     */
    static BusyDialog show(Activity act, ShellUpdateFlow.Style onStyle,
                           String title, String message, boolean determinate) {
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
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Math.round(6 * d);
        box.addView(m, mlp);

        // 两种情况尺寸完全不同：横条要铺满（6dp 高），转圈要够大（36dp）。
        // 给转圈套横条的尺寸参数会把圆形指示器压成一条细弧。
        android.widget.ProgressBar bar;
        LinearLayout.LayoutParams blp;
        if (determinate) {
            bar = new android.widget.ProgressBar(act, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(false);
            bar.setMax(100);
            blp = new LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.round(6 * d));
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
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Math.round(4 * d);
        box.addView(pct, plp);
        if (!determinate) {
            pct.setVisibility(android.view.View.GONE);
        }

        AlertDialog dlg = new AlertDialog.Builder(act).setView(box).create();
        if (onStyle != null) {
            onStyle.apply(dlg);
        } else {
            // 没传上色回调（静态工具类里通常拿不到 Ui）：自己按 M3 令牌
            // 画一层圆角底，别退回系统那个白底方角。
            styleWindow(act, dlg);
        }
        dlg.setCanceledOnTouchOutside(false);
        dlg.setCancelable(false);
        try {
            if (!act.isFinishing()) {
                dlg.show();
            }
        } catch (Throwable ignored) {
        }
        return new BusyDialog(dlg, bar, pct);
    }

    /**
     * 不依赖 {@link Ui} 的窗体上色：圆角 + M3 面板色 + 1dp 发丝边。
     *
     * <p>和 {@code Ui.dialogBg()} 保持同一套取色规则（深色用 HIGH，浅色用
     * LOWEST 加半透明描边），只是这里没法读主题的圆角配置，用 20dp。
     */
    private static void styleWindow(Activity act, AlertDialog dlg) {
        try {
            if (dlg.getWindow() == null) {
                return;
            }
            int[] c = M3.current(act);
            boolean dark = M3.dark(act);
            int fill = dark ? c[M3.SURFACE_CONTAINER_HIGH] : c[M3.SURFACE_CONTAINER_LOWEST];
            int hair = dark ? c[M3.OUTLINE_VARIANT]
                    : ((c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x26000000);
            float d = act.getResources().getDisplayMetrics().density;
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(fill);
            bg.setCornerRadius(20 * d);
            bg.setStroke(Math.max(1, Math.round(d)), hair);
            dlg.getWindow().setBackgroundDrawable(bg);
        } catch (Throwable ignored) {
        }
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

    /** 直接把百分比写上去（0~100；<0 表示未知）。 */
    void percent(int p) {
        this.lastPct = p - 1;
        progress(p, 100);
    }

    /** 还在显示吗（调用方有时要先判断再 dismiss）。 */
    boolean isShowing() {
        try {
            return dlg.isShowing();
        } catch (Throwable t) {
            return false;
        }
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
