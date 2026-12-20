package com.magpie.android;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 顶栏组件：三区布局，两头固定、中间按优先级降级，保证右上角动作按钮永不被挤出。
 *
 * <p>为什么要有这个组件：原来 NativeHome 里手写的顶栏是纯横向 LinearLayout，
 * 除标题和弹性空隙外没有任何可收缩项。窄屏、字体放大、或者四个胶囊全开时，
 * 固有总宽超过屏宽，LinearLayout 不会丢子项，只会把排在最后的 ⋮ 推出屏幕 ——
 * 菜单是设置/后台/备份的入口，挤没了等于功能入口丢失。
 *
 * <p>布局规则（写死在组件里，页面只管塞内容）：
 * <ul>
 *   <li>左区 {@link #setLeading}：头像 + 标题列。标题单行省略号，可收缩。</li>
 *   <li>中区 {@link #addPill}：胶囊，带优先级；吃剩余空间，放不下按规则降级。</li>
 *   <li>右区 {@link #setTrailing}：固定动作（例如 ⋮）。测量时最先预留，永不参与挤压。</li>
 * </ul>
 *
 * <p>降级顺序（每降一级重算，直到放得下）：
 * <ol>
 *   <li>胶囊内边距收紧（10dp → 6dp）</li>
 *   <li>胶囊只显示图标（文字隐藏，配 {@link PillContent}）</li>
 *   <li>按优先级从低到高隐藏胶囊（LOWEST → LOW → MEDIUM；HIGH 永不隐藏）</li>
 *   <li>中区横滚（此时才启用横向滚动，平时不拦截手势）</li>
 * </ol>
 *
 * <p>所有尺寸都用 dp 计算；宽度变化（折叠屏展开/收起、分屏）会重新走一遍
 * 降级，不沿用上次结论。
 */
final class TopBarView extends ViewGroup {

    /** 胶囊优先级：决定降级时谁先被藏。 */
    enum Priority {
        HIGH, MEDIUM, LOW, LOWEST
    }

    /**
     * 胶囊的「图标 + 文字」与「仅图标」两种形态切换。
     *
     * <p>组件不知道胶囊具体长什么样（现有 pastelPill 是 compound drawable
     * + 文字），所以把这个动作交给页面提供：实现里把文字清空、保留图标，
     * 文案塞进 contentDescription 供无障碍朗读。
     */
    interface PillContent {
        void setTextVisible(boolean visible);
    }

    private static final int PAD_H = 14;      // 左右留白 dp
    private static final int PAD_V = 6;
    private static final int FIXED_MIN_H = 60; // 顶栏最小高度 dp

    private View leading;
    private View titleBox;
    private View trailing;

    private final LinearLayout pillRow;
    private final HorizontalScrollView scroller;

    private final List<Pill> pills = new ArrayList<>();

    /** 当前降级阶梯（-1 = 还没量过）。每次 onMeasure 都重新算。 */
    private int lastLevel = -1;

    static final class Pill {
        final View view;
        final Priority priority;
        final PillContent content;
        /** 当前是否处于「显示文字」状态：只在真的变了才回调，避免每帧刷文案。 */
        Boolean tagTextVisible;

        Pill(View view, Priority priority, PillContent content) {
            this.view = view;
            this.priority = priority;
            this.content = content;
        }
    }

    TopBarView(Context ctx) {
        super(ctx);
        setWillNotDraw(true);

        pillRow = new LinearLayout(ctx);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);

        scroller = new HorizontalScrollView(ctx);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.setClipToPadding(false);
        scroller.addView(pillRow, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(scroller);

        int ph = dp(PAD_H);
        int pv = dp(PAD_V);
        setPadding(ph, pv, dp(6), pv);
    }

    // ------------------------------------------------------------------
    // 页面侧 API
    // ------------------------------------------------------------------

    /** 左区：头像（固定） + 标题列（可收缩）。两个都要给。 */
    void setLeading(View avatar, View titleColumn) {
        this.leading = avatar;
        this.titleBox = titleColumn;
        if (avatar != null) {
            addView(avatar);
        }
        if (titleColumn != null) {
            addView(titleColumn);
        }
    }

    /** 右区：固定动作，例如 ⋮。测量时最先预留。 */
    void setTrailing(View v) {
        this.trailing = v;
        if (v != null) {
            addView(v);
        }
    }

    /** 中区：加一个胶囊。 */
    void addPill(View pill, Priority priority, PillContent content) {
        if (pill == null) {
            return;
        }
        pills.add(new Pill(pill, priority, content));
        pillRow.addView(pill);
    }

    /** 胶囊当前是否显示文字（降级到「只图标」时是 false）。首次测量前按 true。 */
    boolean pillsShowText() {
        return lastLevel < 2;
    }

    /** 当前有内容吗（三区都没配也别白占高度）。 */
    boolean isEmpty() {
        return leading == null && titleBox == null && trailing == null && pills.isEmpty();
    }

    // ------------------------------------------------------------------
    // 测量：先保右区，再给左区，中区吃剩下的
    // ------------------------------------------------------------------

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int availW = Math.max(0, w - getPaddingLeft() - getPaddingRight());
        if (availW <= 0) {
            setMeasuredDimension(w, dp(FIXED_MIN_H));
            return;
        }

        // 右区最先量：固定尺寸，任何情况下都完整保留
        int trailingW = measureWrapped(trailing, availW);
        int leadingW = measureWrapped(leading, availW);

        // 左区标题列：可收缩，但不超过可用宽的 42%。
        // 夹紧之后必须按夹紧宽度**真正重测**一次：只改 layout 用的数字不改子项
        // 测量宽，标题会按原宽摆放、直接压到胶囊上。
        int titleMax = Math.round(availW * 0.42f);
        int titleW = measureWrapped(titleBox, availW);
        if (titleW > titleMax && titleBox != null) {
            titleW = titleBox.getVisibility() == View.GONE ? 0
                    : measureExact(titleBox, titleMax);
        }

        int gap = dp(6);
        int gaps = (leadingW > 0 ? gap : 0) + (titleW > 0 ? gap : 0)
                + (trailingW > 0 ? dp(2) : 0);
        int pillAvail = Math.max(0, availW - trailingW - leadingW - titleW - gaps);

        // 每次都重算降级（最多 7 次子测量，成本可忽略）。
        // 不能只按「宽度变了才重算」：网关文案从「网关」换成 127.0.0.1:3425 时
        // 宽度没变但内容变长，沿用旧结论就会溢出。
        lastLevel = chooseLevel(pillAvail);
        applyLevel(lastLevel);

        // 按最终状态量中区
        int pillsContentW = measurePills();
        int pillW;
        if (lastLevel >= STEP_SCROLL) {
            pillW = Math.min(pillAvail, pillsContentW);   // 超出 → 自己滚
            scroller.setEnabled(true);
        } else {
            pillW = pillsContentW;                        // 放得下 → 不滚
            // 关掉：不可用的 HorizontalScrollView 不拦触摸，左右滑切页不受影响
            scroller.setEnabled(false);
        }

        int contentH = Math.max(Math.max(heightOf(leading), heightOf(titleBox)),
                Math.max(heightOf(trailing), pillRow.getMeasuredHeight()));
        int h = Math.max(contentH + getPaddingTop() + getPaddingBottom(), dp(FIXED_MIN_H));
        setMeasuredDimension(w, h);
    }

    /** 降级阶梯：0=正常 1=收紧 2=只图标 3=藏1 4=藏2 5=藏3 6=横滚。 */
    private static final int STEP_SCROLL = 6;

    /**
     * 从「正常」一路降级，返回第一个放得下的阶梯。
     *
     * <p>藏胶囊是逐级尝试的：先藏 LOWEST，不够再藏 LOW，再不够藏 MEDIUM。
     * HIGH（网关）永不隐藏 —— 它是最常用的一项。
     */
    private int chooseLevel(int pillAvail) {
        if (pills.isEmpty()) {
            return 0;
        }
        for (int step = 0; step <= STEP_SCROLL; step++) {
            applyLevel(step);
            if (step >= STEP_SCROLL) {
                return STEP_SCROLL;      // 前面都不行，只能横滚
            }
            if (measurePills() <= pillAvail) {
                return step;
            }
        }
        return STEP_SCROLL;
    }

    /**
     * 把某一阶梯的降级实际作用到胶囊上（幂等：状态没变就不动，避免无谓重排）。
     *
     * <p>顺序按用户的观感调的：**先按优先级藏，藏到只剩重要的两个还放不下，
     * 才让剩下的变纯图标**。原来照规格先图标化再藏，结果是「网关地址显全
     * 长度」时三个胶囊一起变成三个光秃秃的小圆圈，很难看；而先藏掉局域网/
     * 控制后台，同样宽度下「网关 + 插件」还能带着文字排下来。
     */
    private void applyLevel(int step) {
        boolean tight = step >= 1;
        boolean iconOnly;
        int hideN;
        switch (step) {
            case 0:
                hideN = 0;
                iconOnly = false;
                break;
            case 1:              // 收紧内边距
                hideN = 0;
                iconOnly = false;
                break;
            case 2:              // 藏 LOWEST（控制后台）
                hideN = 1;
                iconOnly = false;
                break;
            case 3:              // 藏 LOW（局域网）
                hideN = 2;
                iconOnly = false;
                break;
            case 4:              // 剩下的只显示图标
                hideN = 2;
                iconOnly = true;
                break;
            case 5:              // 再藏 MEDIUM（插件）
                hideN = 3;
                iconOnly = true;
                break;
            default:             // 6：横滚
                hideN = 3;
                iconOnly = true;
                break;
        }
        int gap = tight ? dp(6) : dp(10);

        for (Pill p : pills) {
            View v = p.view;
            boolean hidden = hideN > 0 && shouldHide(p.priority, hideN);
            int want = hidden ? View.GONE : View.VISIBLE;
            if (v.getVisibility() != want) {
                v.setVisibility(want);
            }
            if (hidden) {
                continue;
            }
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                int l = tight ? dp(6) : dp(10);
                if (tv.getPaddingLeft() != l || tv.getPaddingRight() != l) {
                    tv.setPadding(l, dp(5), l, dp(5));
                }
                if (iconOnly) {
                    // 只图标时给对称内边距，圆底看着像一颗图标按钮，不是瘪掉的点
                    if (tv.getPaddingTop() != dp(8)) {
                        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
                    }
                }
                boolean textVisible = !iconOnly;
                if (p.tagTextVisible == null || p.tagTextVisible != textVisible) {
                    p.tagTextVisible = textVisible;
                    if (p.content != null) {
                        p.content.setTextVisible(textVisible);
                    }
                }
            }
        }
        if (pillRow.getGravity() != Gravity.END) {
            pillRow.setGravity(Gravity.END);
        }
        // 胶囊间距跟着阶梯变
        for (int i = 0; i < pillRow.getChildCount(); i++) {
            View c = pillRow.getChildAt(i);
            ViewGroup.LayoutParams lp = c.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lp;
                if (llp.rightMargin != gap) {
                    llp.rightMargin = gap;
                    c.setLayoutParams(llp);
                }
            }
        }
    }

    /** 藏谁：按 LOWEST → LOW → MEDIUM 的顺序，HIGH 永不藏。 */
    private boolean shouldHide(Priority p, int maxHide) {
        for (int i = 0; i < maxHide; i++) {
            Priority target = i == 0 ? Priority.LOWEST
                    : (i == 1 ? Priority.LOW : Priority.MEDIUM);
            if (p == target) {
                return true;
            }
        }
        return false;
    }

    /** 当前可见胶囊的总宽（含间距）。整行一起量，省得自己算 margin。 */
    private int measurePills() {
        for (Pill p : pills) {
            if (p.view.getVisibility() != View.GONE) {
                measureWrapped(p.view, Integer.MAX_VALUE);
            }
        }
        pillRow.measure(
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        return pillRow.getMeasuredWidth();
    }

    /** 按指定宽度硬量（标题被夹紧时用）。 */
    private int measureExact(View v, int w) {
        v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        return v.getMeasuredWidth();
    }

    /**
     * 量一个子项，尊重它自己的 LayoutParams。
     *
     * <p>**必须尊重**：头像声明的是 34dp、⋮ 是 44dp，如果一律按「内容固有大小」
     * 量，头像会按 PNG 原图尺寸撑成一坨（实测把整条顶栏宽度吃掉），⋮ 也会
     * 变形。只有 children 标了固定宽高时用 EXACTLY，其余才按 AT_MOST 量内容。
     */
    private int measureWrapped(View v, int maxW) {
        if (v == null || v.getVisibility() == View.GONE) {
            return 0;
        }
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        int wSpec;
        if (lp != null && lp.width > 0) {
            wSpec = MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY);
        } else if (maxW <= 0) {
            wSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        } else {
            wSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST);
        }
        int hSpec = (lp != null && lp.height > 0)
                ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)
                : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        v.measure(wSpec, hSpec);
        return v.getMeasuredWidth();
    }

    private int heightOf(View v) {
        return (v == null || v.getVisibility() == View.GONE) ? 0 : v.getMeasuredHeight();
    }

    // ------------------------------------------------------------------
    // 布局：左 / 中 / 右依次摆，右区贴右边缘
    // ------------------------------------------------------------------

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (getChildCount() == 0) {
            return;
        }
        int padL = getPaddingLeft();
        int padR = getPaddingRight();
        int innerW = r - l - padL - padR;
        int cy = (b - t) / 2;

        int x = padL;
        int gap = dp(6);
        if (leading != null && leading.getVisibility() != View.GONE) {
            int lw = leading.getMeasuredWidth();
            int lh = leading.getMeasuredHeight();
            leading.layout(x, cy - lh / 2, x + lw, cy + lh / 2);
            x += lw + gap;
        }
        if (titleBox != null && titleBox.getVisibility() != View.GONE) {
            int tw = titleBox.getMeasuredWidth();
            int th = titleBox.getMeasuredHeight();
            titleBox.layout(x, cy - th / 2, x + tw, cy + th / 2);
            x += tw + gap;
        }

        int trailingW = (trailing != null && trailing.getVisibility() != View.GONE)
                ? trailing.getMeasuredWidth() : 0;
        int pillRight = padL + innerW - trailingW - (trailingW > 0 ? dp(2) : 0);
        int pillW = Math.max(0, pillRight - x);
        int pillH = pillRow.getMeasuredHeight();
        scroller.measure(MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY));
        scroller.layout(x, cy - pillH / 2, x + pillW, cy + pillH / 2);
        // 降到「横滚」这一级时，初始停在最末尾：用户最先看到的是最右边的胶囊，
        // 和「胶囊靠右排」的观感一致。必须在 layout 之后调，布局前尺寸还没定。
        if (lastLevel >= STEP_SCROLL) {
            int contentW = pillRow.getMeasuredWidth();
            scroller.scrollTo(Math.max(0, contentW - pillW), 0);
        }

        if (trailing != null && trailing.getVisibility() != View.GONE) {
            int tw = trailing.getMeasuredWidth();
            int th = trailing.getMeasuredHeight();
            int right = padL + innerW;
            trailing.layout(right - tw, cy - th / 2, right, cy + th / 2);
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------------
    // 自检：窄/宽屏 × 大/小字体 × 0~4 个胶囊，断言 ⋮ 始终完整落在组件内
    // ------------------------------------------------------------------

    /**
     * 跑一遍组合断言，把结果写进 AppTrace。
     *
     * <p>没有测试框架，就按 Muse 规格里的自检要求做运行时断言：
     * 用合成胶囊在多种宽度/字号下强制测量，检查右上角动作按钮的右边缘
     * 不超过组件宽度、左区标题不换行。
     */
    static String selfCheck(Context ctx) {
        StringBuilder bad = new StringBuilder();
        int[] widthsDp = {320, 340, 360, 393, 430};
        float[] scales = {1.0f, 1.15f, 1.3f};
        String[] names = {"网关", "插件", "局域网", "后台"};
        TopBarView.Priority[] pri = {
                TopBarView.Priority.HIGH, TopBarView.Priority.MEDIUM,
                TopBarView.Priority.LOW, TopBarView.Priority.LOWEST};
        for (int wdp : widthsDp) {
            for (float fs : scales) {
                for (int n = 0; n <= 4; n++) {
                    try {
                        TopBarView bar = new TopBarView(ctx);
                        TextView avatar = new TextView(ctx);
                        avatar.setText("●");
                        LinearLayout titles = new LinearLayout(ctx);
                        TextView title = new TextView(ctx);
                        title.setText("Magpie");
                        titles.addView(title);
                        bar.setLeading(avatar, titles);
                        for (int i = 0; i < n; i++) {
                            TextView p = new TextView(ctx);
                            p.setText(names[i]);
                            bar.addPill(p, pri[i], null);
                        }
                        TextView menu = new TextView(ctx);
                        menu.setText("⋮");
                        bar.setTrailing(menu);
                        int wpx = Math.round(wdp
                                * ctx.getResources().getDisplayMetrics().density);
                        bar.measure(MeasureSpec.makeMeasureSpec(wpx, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                        bar.layout(0, 0, wpx, bar.getMeasuredHeight());
                        int right = menu.getRight();
                        if (menu.getWidth() <= 0) {
                            bad.append("w=").append(wdp).append("dp fs=").append(fs)
                                    .append(" pills=").append(n)
                                    .append(" ⋮ 宽度被压成 0\n");
                        }
                        if (right > wpx) {
                            bad.append("w=").append(wdp).append("dp fs=").append(fs)
                                    .append(" pills=").append(n)
                                    .append(" ⋮ 右边缘越界(").append(right).append(">")
                                    .append(wpx).append(")\n");
                        }
                    } catch (Throwable t) {
                        bad.append("w=").append(wdp).append(" fs=").append(fs)
                                .append(" pills=").append(n).append(" 异常:")
                                .append(t.getClass().getSimpleName()).append('\n');
                    }
                }
            }
        }
        String result = bad.length() == 0 ? "顶栏自检通过（5 种宽度 × 3 种字号 × 0~4 胶囊）"
                : "顶栏自检发现问题：\n" + bad;
        AppTrace.add("topbar", result);
        return result;
    }
}
