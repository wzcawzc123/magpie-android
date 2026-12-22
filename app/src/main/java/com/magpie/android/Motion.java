package com.magpie.android;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import java.util.function.LongFunction;

/**
 * 全站唯一的动效语言：零新依赖，只用 android.animation（API 24 就有）。
 *
 * <p>原则：只改 translation / alpha / scale，永远不动 LayoutParams，
 * 所以不会触发重新测量，也不会让 40 秒那轮 refresh 闪一下。
 * 颜色、圆角、字号一律不动 —— 风格还是原版设计稿那套。
 */
final class Motion {

    /** 快：按压、切换选中态。 */
    /** 按压缩到多小。0.87 = 缩 13%（用户指定），再小会显得塌。 */
    static final float PRESS_SCALE = 0.87f;
    /** 按下多快到位。太快像闪一下，太慢感觉迟钝。 */
    static final long PRESS_IN_MS = 80;
    /** 松手弹回时长，比按下稍长，收尾更自然。 */
    static final long PRESS_OUT_MS = 140;

    static final long DUR_FAST = 120;
    /** 中：卡片入场、滑块滑动、数字滚动。 */
    static final long DUR_MED = 250;
    /** 慢：滑块弹簧回弹。 */
    static final long DUR_SPRING = 320;

    private Motion() {
    }

    /** FlClash 的 easeOutCubic 在 Android 里的近似：快出慢收。 */
    static PathInterpolator fastOutSlowIn() {
        return new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    }

    /** 回弹：滑块、选中态用。Overshoot 1.2 很克制，不会弹过头。 */
    static OvershootInterpolator spring() {
        return new OvershootInterpolator(1.2f);
    }

    /**
     * 按压回弹：按下缩到 0.97，松开弹回 1.0。
     * OnTouchListener 返回 false，所以原有的 OnClickListener 不受影响。
     */
    static void press(View v) {
        press(v, PRESS_SCALE, true);
    }

    /** 不震动的按压（列表行/卡片用：滚动时每张卡都震会很烦）。 */
    static void pressQuiet(View v, float scale) {
        press(v, scale, false);
    }

    /**
     * 按压缩放。
     *
     * @param scale 缩到多小。大卡片/列表行传 0.98~0.99（0.87 会把卡片
     *              捏扁，很怪）；小按钮/胶囊传 0.87
     * @param buzz  是否同时震动。卡片列表不要震
     */
    static void press(View v, final float scale, final boolean buzz) {
        if (v == null) {
            return;
        }
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    // 按下立刻缩 + 轻震：手指按下去的瞬间就有反馈，
                    // 比等视觉动画更能确认「点上了」。
                    // 缩放值见 PRESS_SCALE（用户指定 13%）。
                    view.animate().scaleX(scale).scaleY(scale)
                            .setDuration(PRESS_IN_MS)
                            .setInterpolator(new DecelerateInterpolator()).start();
                    // 触觉：VIRTUAL_KEY 是系统给虚拟按键的那种短促轻震，
                    // 比 KEYBOARD_TAP 重一点、比 LONG_PRESS 轻。
                    // 没有振动马达的设备上调用是无害的空操作。
                    if (buzz) {
                        haptic(view);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(PRESS_OUT_MS)
                            .setInterpolator(spring()).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /**
     * 触觉反馈：短促轻震。
     *
     * <p>为什么不用 {@code performHapticFeedback}：它对 View 有额外要求
     * （要在窗口里、hapticFeedbackEnabled 为 true、还要系统认那个常数），
     * 实测在 MIUI 上经常静默失效 —— 用户报「好像没震动」就是这个。
     * 直接拿 Vibrator 发一个 15ms 短震最可靠。
     *
     * <p>用 {@code VibrationEffect.createOneShot} 而不是废弃的 {@code vibrate(long)}，
     * 但 API 24-25 没有 createOneShot，那边退回老接口。
     *
     * @param v 用于取 Context 和判断是否允许震动
     */
    static void haptic(android.view.View v) {
        if (v == null || !v.isHapticFeedbackEnabled()) {
            return;
        }
        // 用户在 设置 → 控制台 里关掉「触感反馈」后就不再震
        if (!NativeData.hapticEnabled()) {
            return;
        }
        try {
            android.content.Context ctx = v.getContext();
            if (ctx == null) {
                return;
            }
            Object svc = ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (!(svc instanceof android.os.Vibrator)) {
                return;
            }
            android.os.Vibrator vib = (android.os.Vibrator) svc;
            if (!vib.hasVibrator()) {
                return;
            }
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(
                        15, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                // API 24-25：createOneShot 还不存在
                vib.vibrate(15);
            }
        } catch (Throwable ignored) {
            // 权限被拒、服务异常、系统关掉触感 —— 都不该影响点击
        }
    }

    /**
     * 一组卡片依次入场：alpha 0-&gt;1 + 上移 12dp-&gt;0，每张间隔 28ms。
     * 调用方只在首次渲染时调一次（NativePage.painted 还是 false 时），
     * refresh() 重建时不要调，否则 40 秒一轮就闪一次。
     */
    static void staggerIn(ViewGroup parent) {
        if (parent == null || parent.getTag() != null) {
            return;
        }
        parent.setTag("motion_staggered");
        int n = parent.getChildCount();
        for (int i = 0; i < n; i++) {
            View c = parent.getChildAt(i);
            if (c == null) {
                continue;
            }
            c.setAlpha(0f);
            c.setTranslationY(12f);
            c.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 28L)
                    .setDuration(DUR_MED)
                    .setInterpolator(fastOutSlowIn()).start();
        }
    }

    /** 数字从 from 滚到 to（450ms），只改 TextView 的文字，不动视图树。 */
    static void countTo(TextView tv, long from, long to, LongFunction<String> fmt) {
        if (tv == null || fmt == null) {
            return;
        }
        if (from == to) {
            tv.setText(fmt.apply(to));
            return;
        }
        ValueAnimator a = ValueAnimator.ofFloat((float) from, (float) to);
        a.setDuration(450);
        a.setInterpolator(fastOutSlowIn());
        a.addUpdateListener(anim -> tv.setText(fmt.apply((long) (float) anim.getAnimatedValue())));
        a.start();
    }

    /** 滑块水平滑动：translationX 从当前值到 toX，弹簧回弹。 */
    static void slideThumb(View thumb, float toX) {
        if (thumb == null) {
            return;
        }
        thumb.animate().cancel();
        thumb.animate().translationX(toX)
                .setDuration(DUR_SPRING)
                .setInterpolator(spring()).start();
    }

    /**
     * 呼吸点：scale 1-&gt;1.5 + alpha 1-&gt;0.35 循环，2 秒一次。
     * Animator 存在 dot 的 tag 里，stopPulse() 才能停掉，避免旧 dot 泄漏。
     * 只在“有请求在生成”时开，空闲立刻停。
     */
    static void startPulse(View dot) {
        if (dot == null) {
            return;
        }
        stopPulse(dot);
        ObjectAnimator sx = ObjectAnimator.ofFloat(dot, "scaleX", 1f, 1.5f);
        ObjectAnimator sy = ObjectAnimator.ofFloat(dot, "scaleY", 1f, 1.5f);
        ObjectAnimator al = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.35f);
        sx.setDuration(1000);
        sy.setDuration(1000);
        al.setDuration(1000);
        sx.setRepeatCount(ValueAnimator.INFINITE);
        sy.setRepeatCount(ValueAnimator.INFINITE);
        al.setRepeatCount(ValueAnimator.INFINITE);
        sx.setRepeatMode(ValueAnimator.REVERSE);
        sy.setRepeatMode(ValueAnimator.REVERSE);
        al.setRepeatMode(ValueAnimator.REVERSE);
        sx.start();
        sy.start();
        al.start();
        dot.setTag(new ObjectAnimator[]{sx, sy, al});
    }

    static void stopPulse(View dot) {
        if (dot == null || !(dot.getTag() instanceof ObjectAnimator[])) {
            return;
        }
        for (ObjectAnimator a : (ObjectAnimator[]) dot.getTag()) {
            a.cancel();
        }
        dot.setTag(null);
        dot.setScaleX(1f);
        dot.setScaleY(1f);
        dot.setAlpha(1f);
    }
}
