package com.magpie.android;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;

/**
 * 承载页面内容的容器：横向滑动切换 tab（方案 A：纯手势，抬手直接切，不做跟手拖动）。
 *
 * <p><b>为什么自己写</b>：这个壳零 androidx，用不了 ViewPager2 / ViewPager。
 *
 * <p><b>为什么不抢别人的横向手势</b>：页面里本来就有不少横向交互，抢了会坏：
 * <ul>
 *   <li>{@link HorizontalScrollView}：账号页工具栏、脱敏页两条胶囊行</li>
 *   <li>{@link Ui.AreaChart} / {@link Ui.BarChart}：长按出 tooltip 后左右拖动看不同时间点</li>
 *   <li>{@link EditText}：输入框里横向拖动是移光标 / 选字</li>
 * </ul>
 * 所以按下时会先做一次命中测试，落到这些区域里就整个手势交给它们，不参与切页。
 *
 * <p><b>判定规则</b>：横向位移超过 touchSlop 且绝对值大于纵向的 1.8 倍才算横滑——
 * 斜着滑（比如一边往下读一边偏一点）仍旧归纵向，免得读长页面时误切 tab。
 */
final class SwipePager extends FrameLayout {

    /** 切页回调：-1 = 看上一个（手指右滑），+1 = 看下一个（手指左滑）。 */
    interface OnSwipe {
        void onSwipe(int direction);
    }

    private static final float HORIZONTAL_BIAS = 1.8f;

    private final int touchSlop;
    private final float minDistance;

    private OnSwipe onSwipe;

    private float downX, downY;
    private boolean claimed;
    /** 这次手势落点是否在「要吃横向拖动」的子 view 上；是就全程不参与切页。 */
    private boolean blocked;

    SwipePager(Context ctx, Ui ui) {
        super(ctx);
        this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        // 抬手判定距离：屏幕宽的 12%，但不小于 48dp。
        // 用比例而不是固定值，窄屏和宽屏手感一致。
        float w = ctx.getResources().getDisplayMetrics().widthPixels;
        this.minDistance = Math.max(ui.dp(48), w * 0.12f);
    }

    void setOnSwipe(OnSwipe l) {
        this.onSwipe = l;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                claimed = false;
                blocked = horizontalSensitive(this, e.getX(), e.getY());
                // 不从 DOWN 就拦：让子 view（按钮、可点卡片）先拿到按下反馈
                return false;
            case MotionEvent.ACTION_MOVE:
                if (claimed || blocked || onSwipe == null) {
                    return false;
                }
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * HORIZONTAL_BIAS) {
                    claimed = true;
                    return true;   // 从这里开始由本容器接管，子 view 收到 CANCEL
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                // 没进入 MOVE 判定就抬手（点一下）：不算滑
                claimed = false;
                blocked = false;
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                return claimed;
            case MotionEvent.ACTION_UP:
                if (claimed) {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) >= minDistance && onSwipe != null) {
                        // 手指左滑（dx<0）= 往后翻一页；右滑 = 往前翻一页
                        onSwipe.onSwipe(dx < 0 ? 1 : -1);
                    }
                }
                claimed = false;
                blocked = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                claimed = false;
                blocked = false;
                return true;
            default:
                return claimed;
        }
    }

    /**
     * 命中测试：这个点下面有没有「要吃横向拖动」的 view。
     *
     * <p>递归往下找最深的那个；一旦碰上横向滚动容器 / 图表 / 输入框，
     * 整棵子树都算敏感（不再往下看）。
     */
    private boolean horizontalSensitive(ViewGroup parent, float x, float y) {
        for (int i = parent.getChildCount() - 1; i >= 0; i--) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != VISIBLE) {
                continue;
            }
            // 把父容器坐标换算成子 view 的本地坐标（含滚动偏移）
            float cx = x + parent.getScrollX() - child.getLeft();
            float cy = y + parent.getScrollY() - child.getTop();
            if (cx < 0 || cy < 0 || cx > child.getWidth() || cy > child.getHeight()) {
                continue;
            }
            if (sensitive(child)) {
                return true;
            }
            if (child instanceof ViewGroup) {
                if (horizontalSensitive((ViewGroup) child, cx, cy)) {
                    return true;
                }
            }
            // 命中的最上层子 view 都没说敏感，就不再往兄弟里找
            return false;
        }
        return false;
    }

    private static boolean sensitive(View v) {
        return v instanceof HorizontalScrollView
                || v instanceof Ui.AreaChart
                || v instanceof Ui.BarChart
                || v instanceof EditText;
    }
}
