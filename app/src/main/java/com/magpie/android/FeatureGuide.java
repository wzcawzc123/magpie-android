package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 新手引导：气泡式（coach mark）逐步高亮界面元素。
 *
 * <p>用户反馈「长按左上角图标可自定义顶栏」「打开控制后台」这两个入口藏得太深，
 * 所以用指向式的气泡引导，第一次打开 App 时各走一遍。看过一次后不再自动弹，
 * 之后可以从「菜单 → 其他 → 新手引导」重新查看。
 */
final class FeatureGuide {

    /** 每一步：目标控件 + 标题 + 说明 + 指向方向（1=气泡在目标下方，-1=上方）。 */
    private static final int N = 4;

    private FeatureGuide() {
    }

    /** 启动时调用：没看过就自动弹（延后一点，等界面画好拿到控件坐标）。 */
    static void maybeShowOnLaunch(final NativeHome host) {
        if (Prefs.featureGuideSeen(host)) {
            return;
        }
        host.uiHandlerPostDelayed(new Runnable() {
            @Override
            public void run() {
                show(host, host.ui, 0);
            }
        }, 300);
    }

    /** 从菜单进入时调用：永远从头展示。 */
    static void showManually(final NativeHome host) {
        show(host, host.ui, 0);
    }

    private static View targetOf(NativeHome host, int idx) {
        if (idx == 0) {
            return host.guideAvatar();
        }
        if (idx == 2) {
            return host.guideTabBar();   // 底栏：长按 300ms 弹菜单
        }
        return host.guideMenu();
    }

    private static String titleOf(int idx) {
        if (idx == 0) {
            return "长按这里，自定义顶栏";
        }
        if (idx == 1) {
            return "点这里，打开控制后台";
        }
        if (idx == 2) {
            return "长按底栏，随时呼出菜单";
        }
        return "省电策略：别让系统冻结网关";
    }

    private static String descOf(int idx) {
        if (idx == 0) {
            return "长按左上角的喜鹊图标，可以勾选顶栏显示哪些东西："
                    + "网关地址 / 插件 / 局域网 / 控制后台，还能把地址缩成「网关」两个字。";
        }
        if (idx == 1) {
            return "点右上角的 ⋮，选「打开控制后台」，进入 magpie 完整网页控制台："
                    + "装插件、加供应商、改模型、看用量都在里面。";
        }
        if (idx == 2) {
            return "在这条底栏上按住约 0.3 秒（不用点进某个页签），"
                    + "就能直接呼出菜单：打开控制后台、设置、备份、关于都在里面，"
                    + "比先点右上角的 ⋮ 更快。";
        }
        return "小米等系统会在后台冻结 App，AI 会一直卡在「正在思考」。"
                + "在 ⋮ → 网关 → 保活策略实验室 里可以一键设成「无限制」。点下面直接带你过去。";
    }

    /** 目标还没布局好时等一会儿再试，返回 false 表示调用方直接 return。 */
    private static boolean ready(final NativeHome host, final View target, final Runnable retry) {
        if (target != null && target.getWidth() > 0) {
            return true;
        }
        if (!host.isFinishing()) {
            host.uiHandlerPostDelayed(retry, 200);
        }
        return false;
    }

    static void show(final NativeHome host, final Ui ui, final int idx) {
        final View target = targetOf(host, idx);
        if (!ready(host, target, () -> show(host, ui, idx))) {
            return;
        }
        final boolean last = idx == N - 1;
        renderTip(host, ui, target, titleOf(idx), descOf(idx),
                (idx + 1) + " / " + N, "跳过",
                last ? "去看看" : "下一步",
                () -> {
                    if (!last) {
                        show(host, ui, idx + 1);
                    } else {
                        Prefs.setFeatureGuideSeen(host, true);
                        // 直接跳到保活策略实验室，省得用户自己翻菜单
                        try {
                            host.openPowerLabGuide();
                        } catch (Throwable ignored) {
                        }
                    }
                },
                () -> Prefs.setFeatureGuideSeen(host, true));
    }

    /**
     * 单条气泡提示（没有 1/N 步骤条）。
     *
     * <p>给「升级后介绍新功能」用：{@link FeatureNudge} 会针对每个新版本调它一次。
     * 用户点「知道了」或点遮罩即算看过，{@code onDone} 负责记录。
     */
    static void showTip(final NativeHome host, final Ui ui, final View target,
                        final String title, final String desc, final Runnable onDone) {
        if (!ready(host, target, () -> showTip(host, ui, target, title, desc, onDone))) {
            return;
        }
        renderTip(host, ui, target, title, desc, null, null, "知道了",
                onDone, onDone);
    }

    /**
     * 画一圈高亮 + 一个气泡。
     *
     * @param stepText   左下角步骤文字（如 "2 / 4"），null = 不显示
     * @param leftLabel  左按钮文字，null = 不显示
     * @param rightLabel 右按钮文字
     * @param onRight    右按钮 / 点遮罩之外的动作（对话框已先 dismiss）
     * @param onSkip     左按钮 / 点遮罩的动作
     */
    private static void renderTip(final NativeHome host, final Ui ui, final View target,
                                  final String title, final String desc,
                                  final String stepText, final String leftLabel,
                                  final String rightLabel,
                                  final Runnable onRight, final Runnable onSkip) {
        final Activity act = host;
        final Dialog dlg = new Dialog(act,
                android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        FrameLayout root = new FrameLayout(act);
        root.setBackgroundColor(0xB3000000); // 半透明遮罩

        int[] loc = new int[2];
        target.getLocationOnScreen(loc);
        int tw = target.getWidth();
        int th = target.getHeight();
        int cx = loc[0] + tw / 2;

        int screenW = act.getResources().getDisplayMetrics().widthPixels;
        int screenH = act.getResources().getDisplayMetrics().heightPixels;

        // ---- 目标高亮圈 ----
        View ring = new View(act);
        GradientDrawable rg = new GradientDrawable();
        rg.setColor(Color.TRANSPARENT);
        rg.setCornerRadius(ui.dp(12));
        rg.setStroke(ui.dp(2), ui.col(M3.PRIMARY));
        ring.setBackground(rg);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(tw + ui.dp(12), th + ui.dp(12));
        rlp.leftMargin = loc[0] - ui.dp(6);
        rlp.topMargin = loc[1] - ui.dp(6);
        root.addView(ring, rlp);

        // ---- 气泡 ----
        LinearLayout bubble = new LinearLayout(act);
        bubble.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.col(M3.SURFACE));
        bg.setCornerRadius(ui.dp(18));
        bubble.setBackground(bg);
        bubble.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(14));

        TextView t = ui.text(title, Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        bubble.addView(t);
        TextView d = ui.text(desc, Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
        d.setLineSpacing(ui.dp(3), 1f);
        d.setLayoutParams(ui.matchWrap(10));
        bubble.addView(d);

        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (stepText != null) {
            row.addView(ui.text(stepText, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false));
        }
        row.addView(new View(act), new LinearLayout.LayoutParams(0, ui.dp(1), 1f));

        if (leftLabel != null) {
            TextView skip = ui.text(leftLabel, Ui.SP_BODY_LG, M3.ON_SURFACE_VARIANT, false);
            skip.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            skip.setOnClickListener(v -> {
                dlg.dismiss();
                if (onSkip != null) {
                    onSkip.run();
                }
            });
            row.addView(skip);
        }

        TextView next = ui.text(rightLabel, Ui.SP_BODY_LG, M3.ON_PRIMARY, true);
        next.setGravity(Gravity.CENTER);
        next.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10));
        next.setBackground(ui.round(ui.col(M3.PRIMARY), 999));
        next.setClickable(true);
        LinearLayout.LayoutParams nlp = ui.wrap();
        nlp.leftMargin = ui.dp(8);
        next.setOnClickListener(v -> {
            dlg.dismiss();
            if (onRight != null) {
                onRight.run();
            }
        });
        row.addView(next, nlp);
        bubble.addView(row);

        // 气泡宽度：屏幕左右各留 20dp
        int bubbleW = screenW - ui.dp(40);
        final FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                bubbleW, ViewGroup.LayoutParams.WRAP_CONTENT);

        // 默认放目标下方
        int below = loc[1] + th + ui.dp(16);
        boolean putBelow = below + ui.dp(180) < screenH;
        int left = Math.max(ui.dp(20), Math.min(cx - bubbleW / 2, screenW - bubbleW - ui.dp(20)));
        blp.leftMargin = left;
        blp.topMargin = putBelow ? below : Math.max(ui.dp(40),
                loc[1] - ui.dp(16) - ui.dp(170));

        // ---- 箭头（旋转 45° 的小方块）----
        View tail = new View(act);
        GradientDrawable tg = new GradientDrawable();
        tg.setColor(ui.col(M3.SURFACE));
        tg.setCornerRadius(ui.dp(3));
        tail.setBackground(tg);
        tail.setRotation(45f);
        int tailSize = ui.dp(16);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(tailSize, tailSize);
        tlp.leftMargin = cx - tailSize / 2;
        tlp.topMargin = (putBelow ? below : blp.topMargin) - tailSize / 2 + ui.dp(1);
        root.addView(tail, tlp);

        root.addView(bubble, blp);

        // 点遮罩空白处 = 跳过
        root.setOnClickListener(v -> {
            dlg.dismiss();
            if (onSkip != null) {
                onSkip.run();
            }
        });

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.setCanceledOnTouchOutside(true);
        dlg.show();
    }
}
