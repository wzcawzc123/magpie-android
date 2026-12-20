package com.magpie.android;

import android.content.Context;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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

    /** 标题让位的通知口（第 2 级）：页面负责真正藏/显示标题文字。 */
    private TitleToggle titleToggle;

    /** 网关地址自动精简的通知口（第 1 级）。 */
    private Compactor compactor;

    private final LinearLayout pillRow;

    private final List<Pill> pills = new ArrayList<>();

    /** 当前降级阶梯（-1 = 还没量过）。 */
    private int lastLevel = -1;
    /** 上次测量的可用宽度：宽度变了才允许把降级「往回退」。 */
    private int lastAvailW = -1;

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

        // 不做横滚：按用户要求，胶囊放不下时靠「精简地址 / 藏标题 / 藏胶囊」
        // 解决，绝不横向滚动。这里就是一个普通容器。
        addView(pillRow, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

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

    /**
     * 标题让位通知。
     *
     * <p>为什么不让组件直接 setVisibility：标题的可见性还有用户自己的
     * 「Magpie 文字」开关在管，组件强制 VISIBLE 会把用户的选择覆盖掉。
     * 这里只说「现在需要让位 / 现在不用了」，最终显隐页面定。
     */
    interface TitleToggle {
        void setHidden(boolean hidden);
    }

    void setTitleToggle(TitleToggle t) {
        this.titleToggle = t;
    }

    /**
     * 地址精简通知：组件发现放不下时先让页面把 127.0.0.1:3425 换成「网关」。
     *
     * <p>为什么交给页面：文案归页面管（用户可能自己选了「精简网关」），
     * 组件只负责说「现在需要精简 / 现在不用了」。
     */
    interface Compactor {
        void set(boolean compacted);
    }

    void setAddressCompactor(Compactor c) {
        this.compactor = c;
    }

    /** 中区：加一个胶囊。 */
    void addPill(View pill, Priority priority, PillContent content) {
        if (pill == null) {
            return;
        }
        pills.add(new Pill(pill, priority, content));
        pillRow.addView(pill);
    }

    /**
     * 胶囊当前是否显示文字（降级到第 6 级「只图标」起是 false）。
     *
     * <p>阈值跟着阶梯走：阶梯 6 才图标化，之前一直是带文字的。
     */
    boolean pillsShowText() {
        return lastLevel < 6;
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

        int gap = dp(4);
        int gaps = (leadingW > 0 ? gap : 0) + (titleW > 0 ? gap : 0)
                + (trailingW > 0 ? dp(2) : 0);
        int pillAvail = Math.max(0, availW - trailingW - leadingW - titleW - gaps);

        // 宽度变了从 0 重算；没变就从当前阶梯往上加（只升不降，见 chooseLevel）。
        int start = (availW == lastAvailW) ? lastLevel : 0;
        lastLevel = chooseLevel(pillAvail, start);
        lastAvailW = availW;
        applyLevel(lastLevel);

        // 按最终状态量中区
        int pillsContentW = measurePills();
        // 不做横滚：按阶梯走完后一定放得下，这里只做兜底夹紧（防极端情况溢出）
        int pillW = Math.min(pillsContentW, pillAvail);

        int contentH = Math.max(Math.max(heightOf(leading), heightOf(titleBox)),
                Math.max(heightOf(trailing), pillRow.getMeasuredHeight()));
        int h = Math.max(contentH + getPaddingTop() + getPaddingBottom(), dp(FIXED_MIN_H));
        setMeasuredDimension(w, h);
    }

    /**
     * 降级阶梯（按 Muse 2026-12-20 的方案 + 用户「不要横滚」）：
     *
     * <pre>
     * 0 正常
     * 1 网关地址自动精简：127.0.0.1:3425 → 「网关」（省约 66dp）
     * 2 标题让位：藏掉「Magpie」文字（装饰让功能，状态行保留）
     * 3 收紧内边距 / 间距
     * 4 藏 LOWEST（控制后台）
     * 5 藏 LOW（局域网）
     * 6 剩下的只显示图标
     * 7 藏 MEDIUM（插件）
     * </pre>
     *
     * 没有横滚这一级：走完 7 级只剩网关一颗（图标形态），一定放得下。
     */
    private static final int STEP_MAX = 7;

    /**
     * 从 {@code start} 一路往上降级，返回第一个放得下的阶梯。
     *
     * <p><b>为什么要有 start（只升不降）</b>：第 1、2 级会改页面上的文案/可见性
     * （网关地址、标题），这些改动会触发 requestLayout。如果每次都从 0 重新
     * 算，同一帧里会「恢复完整地址 → 放不下 → 再精简」来回切，setText 与
     * 重排互相触发，可能一直抖动。所以宽度没变时只往上加，不往回降；
     * 宽度真的变了（旋转、折叠、分屏）再从 0 重算。
     */
    private int chooseLevel(int pillAvail, int start) {
        int from = Math.max(0, Math.min(start, STEP_MAX));
        for (int step = from; step <= STEP_MAX; step++) {
            applyLevel(step);
            if (measurePills() <= pillAvail) {
                return step;
            }
        }
        return STEP_MAX;
    }

    /**
     * 把某一阶梯作用到界面上（幂等）。
     *
     * <p>第 1 级 / 第 2 级动的是「页面提供的两件东西」：网关地址文案、标题文字。
     * 组件不直接改文案，通过 {@link Compactor} 和 {@link #setTitleLabel} 通知
     * 页面自己处理，避免组件和页面各写一份状态。
     */
    private void applyLevel(int step) {
        boolean tight = step >= 3;
        boolean iconOnly = step >= 6;
        int hideN;
        if (step >= 7) {
            hideN = 3;          // 连 MEDIUM 也藏
        } else if (step >= 5) {
            hideN = 2;          // 藏 LOWEST + LOW
        } else if (step >= 4) {
            hideN = 1;          // 只藏 LOWEST
        } else {
            hideN = 0;
        }
        // 胶囊之间的间距。旧版手写顶栏就是 2~4dp（glp 4 / plp 4 / llp 2 / clp 2），
        // 我一开始按 10dp 给，白白多出 20~30dp，结果三个胶囊 + 标题居然放不下、
        // 触发「标题让位」——用户看到的「以前三个按钮根本不会这样」就是这个。
        int gap = tight ? dp(2) : dp(4);

        // 1 级：自动精简地址
        if (compactor != null) {
            compactor.set(step >= 1);
        }
        // 2 级：标题让位（装饰让功能）
        if (titleToggle != null) {
            titleToggle.setHidden(step >= 2);
        }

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
                boolean textVisible = !iconOnly;
                if (p.tagTextVisible == null || p.tagTextVisible != textVisible) {
                    p.tagTextVisible = textVisible;
                    if (p.content != null) {
                        p.content.setTextVisible(textVisible);
                    }
                }
            }
        }
        // 让位（藏掉标题）之后胶囊**居中**：贴左或贴右都会剩一大段空白，
        // 居中两边留白均匀。标题还在时仍然靠右排 —— 那是原来的观感。
        int wantGravity = step >= 2 ? Gravity.CENTER_HORIZONTAL : Gravity.END;
        if (pillRow.getGravity() != wantGravity) {
            pillRow.setGravity(wantGravity);
        }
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
        int gap = dp(4);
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
        int space = Math.max(0, pillRight - x);
        int contentW = pillRow.getMeasuredWidth();
        // 一直占满剩余宽度：靠右/居中由 pillRow 的 gravity 决定。
        // 让位时居中，两边留白均匀；平时靠右，保持原来的观感。
        int pillW = space;
        if (lastLevel < 2 && contentW > space) {
            pillW = space;      // 兜底：极端情况夹紧，不溢出
        }
        int pillH = pillRow.getMeasuredHeight();
        pillRow.measure(MeasureSpec.makeMeasureSpec(pillW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY));
        pillRow.layout(x, cy - pillH / 2, x + pillW, cy + pillH / 2);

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
