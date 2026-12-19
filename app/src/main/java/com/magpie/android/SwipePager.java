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

    /** 切页回调：dir -1 = 看上一个（手指右滑），+1 = 看下一个（手指左滑）。 */
    interface OnSwipe {
        /**
         * 拖动中，手指每移动一次回调一次。
         *
         * @param dx    手指相对按下的横向位移（px，负 = 往左拖）
         * @param width 本容器宽度，用来换算进度
         */
        void onDrag(float dx, float width);

        /**
         * 松手。
         *
         * @param cut 位移够不够切页
         * @param dir 要切的方向（+1 下一页 / -1 上一页）
         */
        void onRelease(boolean cut, int dir);
    }

    private static final float HORIZONTAL_BIAS = 1.8f;

    private final int touchSlop;
    /** 甩动切页的横向速度阈值（px/s）。 */
    private final float flingVelocity;
    private final float minDistance;

    private OnSwipe onSwipe;

    private float downX, downY;
    /** 抬手时的横向速度（px/s），用来「甩一下就切」 */
    private android.view.VelocityTracker velocity;
    private int width;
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
        this.flingVelocity = ViewConfiguration.get(ctx).getScaledMaximumFlingVelocity() / 3f;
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
                width = getWidth();
                claimed = false;
                if (velocity == null) {
                    velocity = android.view.VelocityTracker.obtain();
                }
                velocity.clear();
                velocity.addMovement(e);
                blocked = horizontalSensitive(this, e.getX(), e.getY());
                // 不从 DOWN 就拦：让子 view（按钮、可点卡片）先拿到按下反馈
                return false;
            case MotionEvent.ACTION_MOVE:
                if (claimed || blocked || onSwipe == null) {
                    return false;
                }
                if (velocity != null) {
                    velocity.addMovement(e);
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
                if (claimed && onSwipe != null) {
                    float dx = e.getX() - downX;
                    // 跟手：把位移实时交给宿主，由它平移当前页
                    onSwipe.onDrag(clamp(dx), width > 0 ? width : getWidth());
                }
                if (velocity != null) {
                    velocity.addMovement(e);
                }
                return claimed;
            case MotionEvent.ACTION_UP:
                if (claimed && onSwipe != null) {
                    float dx = e.getX() - downX;
                    float vx = 0f;
                    if (velocity != null) {
                        velocity.addMovement(e);
                        velocity.computeCurrentVelocity(1000);
                        vx = velocity.getXVelocity();
                    }
                    // 够远，或者甩得够快（速度也能切页，短距离快划不用拖很远）
                    boolean far = Math.abs(dx) >= minDistance;
                    boolean fling = Math.abs(vx) > flingVelocity;

                    // 方向判定：
                    // · 位移够远 → 按位移方向
                    // · 只有速度够快（短距离快划）→ 按速度方向
                    // · 两者都有但方向相反（先往左拖、再快速往右甩回）→
                    //   以速度为准，因为用户最后的意图是回甩。
                    // 原来只看 dx 的符号，回甩会按左拖方向切页，方向判反。
                    int dir;
                    if (fling && Math.abs(vx) > 0f) {
                        dir = (vx < 0 ? 1 : -1);
                    } else {
                        dir = (dx < 0 ? 1 : -1);
                    }
                    onSwipe.onRelease(far || fling, dir);
                }
                claimed = false;
                blocked = false;
                recycleVelocity();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (claimed && onSwipe != null) {
                    onSwipe.onRelease(false, 0);   // 取消：弹回原位
                }
                claimed = false;
                blocked = false;
                recycleVelocity();
                return true;
            default:
                return claimed;
        }
    }

    /** 拖动时把位移夹在 ±width 内，别让页面滑出屏幕后还能继续拖。 */
    private float clamp(float dx) {
        float w = width > 0 ? width : getWidth();
        if (w <= 0) {
            return dx;
        }
        return Math.max(-w, Math.min(w, dx));
    }

    private void recycleVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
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
            // 把父容器坐标换算成子 view 的本地坐标（含滚动偏移与平移）。
            // 平移必须算：切页 strip 是靠 translationX 移的，不算的话
            // 第 2 页起横滚标签行永远测不中，整页跟着一起滑。
            float cx = x + parent.getScrollX() - child.getLeft()
                    - child.getTranslationX();
            float cy = y + parent.getScrollY() - child.getTop()
                    - child.getTranslationY();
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
            // 这个子 view 不敏感，继续往更下层的兄弟找 ——
            // 原来这里直接 return false：一个盖在横滚区上面的浮层徽标
            // 就能让下面真正的横滚控件测不中，整页跟着滑。
            // （z 序：后面的 child 在上层，所以从后往前遍历是对的。）
        }
        return false;
    }

    private static boolean sensitive(View v) {
        if (v instanceof HorizontalScrollView
                || v instanceof Ui.AreaChart
                || v instanceof Ui.BarChart
                || v instanceof EditText) {
            return true;
        }
        // 需要横向手势的自定义控件统一用这个 tag 声明，避免每加一种
        // 控件都要回来改这里（开关、滑杆、拖动排序手柄都属于此类）
        return v.getTag(R.id.tag_horizontal_gesture) != null;
    }
}
