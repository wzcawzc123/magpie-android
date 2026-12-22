package com.magpie.android;

import android.content.Context;
import android.text.Layout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 顶栏：按完整文案选择排法，再一次性应用。菜单固定，不横滚。 */
final class TopBarView extends ViewGroup {
    enum Priority { HIGH, MEDIUM, LOW, LOWEST }

    private View avatar, menu, dot;
    private TextView title, status;
    private final LinearLayout titles, stateRow, pillRow;
    private final List<Pill> pills = new ArrayList<>();
    private boolean showBrand;
    private int statusGap;
    private int step;

    TopBarView(Context ctx) {
        super(ctx);
        setPadding(dp(14), dp(6), dp(6), dp(6));
        titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        stateRow = new LinearLayout(ctx);
        stateRow.setGravity(Gravity.CENTER_VERTICAL);
        pillRow = new LinearLayout(ctx);
        addView(titles, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        addView(pillRow, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    void setLeading(View icon, TextView name, View indicator, TextView state,
                    boolean showName, Ui ui) {
        avatar = icon;
        title = name;
        dot = indicator;
        status = state;
        showBrand = showName;
        statusGap = ui.dp(4);
        addView(avatar);
        // 竖向 LinearLayout 默认给子项 MATCH_PARENT。两行均须按自身内容测量，
        // 否则较短的状态行会决定整列宽度，品牌名即使旁边有空位也只剩 Ma…。
        title.setSingleLine(true);
        title.setEllipsize(null);
        status.setSingleLine(true);
        titles.addView(title, ui.wrap());
        stateRow.addView(dot, ui.dp(6), ui.dp(6));
        LinearLayout.LayoutParams textParams = ui.wrap();
        textParams.leftMargin = statusGap;
        stateRow.addView(status, textParams);
        titles.addView(stateRow, ui.wrap());
    }

    void setTrailing(View action) {
        menu = action;
        addView(menu);
    }

    private static final class Pill {
        final TextView view;
        final Priority priority;
        final String compact;
        final int drawableGap;
        String label;
        int fullWidth, shortWidth, iconWidth;

        Pill(TextView view, Priority priority, String compact) {
            this.view = view;
            this.priority = priority;
            this.compact = compact;
            label = view.getText().toString();
            drawableGap = view.getCompoundDrawablePadding();
        }

        void measureLabels() {
            android.graphics.drawable.Drawable icon = view.getCompoundDrawables()[0];
            iconWidth = icon == null ? 0 : icon.getBounds().width();
            int prefix = iconWidth + (icon == null ? 0 : drawableGap);
            fullWidth = prefix + textWidth(view, label);
            shortWidth = compact == null ? fullWidth : prefix + textWidth(view, compact);
        }
    }

    void addPill(TextView view, Priority priority, String compact) {
        view.setSingleLine(true);
        pills.add(new Pill(view, priority, compact));
        pillRow.addView(view, LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    void setPillLabel(TextView view, String label) {
        for (Pill p : pills) {
            if (p.view == view && !TextUtils.equals(p.label, label)) {
                p.label = label;
                requestLayout();
                return;
            }
        }
    }

    private static int textWidth(TextView v, CharSequence text) {
        return (int) Math.ceil(Layout.getDesiredWidth(text, v.getPaint()));
    }

    /** 只用像素宽度做选择。上次是否隐藏、状态行曾经多宽，都不参与这次判断。 */
    static final class Fit {
        static final int COMPACT = 1, DOT = 2, TIGHT = 3, ICONS = 6, LAST = 7;

        static int labelWidth(int brand, int state, int dot, int gap, int level) {
            return level >= DOT ? dot : Math.max(brand, dot + gap + state);
        }

        static boolean visible(Priority priority, int level) {
            switch (priority) {
                case LOWEST: return level < 4;
                case LOW: return level < 5;
                case MEDIUM: return level < LAST;
                default: return true;
            }
        }

        static int choose(int available, int brand, int state, int dot, int gap, int[] widths) {
            for (int level = 0; level <= LAST; level++) {
                if (labelWidth(brand, state, dot, gap, level) + widths[level] <= available) {
                    return level;
                }
            }
            return LAST;
        }
    }

    private final int[] widths = new int[Fit.LAST + 1];

    private int pillPadding(int level) { return dp(level >= Fit.TIGHT ? 6 : 10); }
    private int pillGap(int level) { return dp(level >= Fit.TIGHT ? 2 : 4); }

    private void measureCandidates() {
        for (Pill p : pills) p.measureLabels();
        for (int level = 0; level <= Fit.LAST; level++) {
            int total = 0;
            for (Pill p : pills) {
                if (!Fit.visible(p.priority, level)) continue;
                int body = level >= Fit.ICONS ? p.iconWidth
                        : level >= Fit.COMPACT ? p.shortWidth : p.fullWidth;
                if (total > 0) total += pillGap(level);
                total += Math.max(p.view.getMinimumWidth(), body + 2 * pillPadding(level));
            }
            widths[level] = total;
        }
    }

    private void applyLayout(int level) {
        boolean dotOnly = level >= Fit.DOT;
        boolean icons = level >= Fit.ICONS;
        title.setVisibility(showBrand && !dotOnly ? VISIBLE : GONE);
        status.setVisibility(dotOnly ? GONE : VISIBLE);
        if (dotOnly && !TextUtils.equals(dot.getContentDescription(), status.getText())) {
            dot.setContentDescription(status.getText());
        } else if (!dotOnly && dot.getContentDescription() != null) {
            dot.setContentDescription(null);
        }
        LinearLayout.LayoutParams row = (LinearLayout.LayoutParams) stateRow.getLayoutParams();
        int margin = title.getVisibility() == VISIBLE ? dp(2) : 0;
        if (row.topMargin != margin) {
            row.topMargin = margin;
            stateRow.setLayoutParams(row);
        }
        pillRow.setGravity(Gravity.CENTER_VERTICAL | (dotOnly ? Gravity.CENTER_HORIZONTAL : Gravity.END));
        int gap = 0;
        for (Pill p : pills) {
            TextView v = p.view;
            boolean visible = Fit.visible(p.priority, level);
            v.setVisibility(visible ? VISIBLE : GONE);
            if (!visible) continue;
            String label = level >= Fit.COMPACT && p.compact != null ? p.compact : p.label;
            String text = icons ? "" : label;
            if (!TextUtils.equals(v.getText(), text)) v.setText(text);
            String description = icons ? p.label : null;
            if (!TextUtils.equals(v.getContentDescription(), description)) {
                v.setContentDescription(description);
            }
            int iconGap = icons ? 0 : p.drawableGap;
            if (v.getCompoundDrawablePadding() != iconGap) v.setCompoundDrawablePadding(iconGap);
            int pad = pillPadding(level);
            if (v.getPaddingLeft() != pad || v.getPaddingRight() != pad) {
                v.setPadding(pad, v.getPaddingTop(), pad, v.getPaddingBottom());
            }
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            if (lp.leftMargin != gap) {
                lp.leftMargin = gap;
                v.setLayoutParams(lp);
            }
            gap = pillGap(level);
        }
    }

    private static int exact(int size) { return MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY); }
    private static final int FREE = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);

    private static void measureAction(View v) {
        LayoutParams lp = v.getLayoutParams();
        v.measure(lp.width > 0 ? exact(lp.width) : FREE, lp.height > 0 ? exact(lp.height) : FREE);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        measureAction(menu);
        measureAction(avatar);
        int available = Math.max(0, w - getPaddingLeft() - getPaddingRight()
                - menu.getMeasuredWidth() - avatar.getMeasuredWidth() - 2 * dp(4) - dp(2));
        int brand = showBrand ? textWidth(title, title.getText()) + title.getCompoundPaddingLeft()
                + title.getCompoundPaddingRight() : 0;
        int state = textWidth(status, status.getText()) + status.getCompoundPaddingLeft()
                + status.getCompoundPaddingRight();
        int dotWidth = dot.getLayoutParams().width;
        measureCandidates();
        step = Fit.choose(available, brand, state, dotWidth, statusGap, widths);
        // 仅对最终方案改文字/显隐。实测宽度还会计入系统字体和背景的最小宽度。
        // 一旦标题让位，立即重测整列，把释放的空间还给按钮，再判断是否还要隐藏。
        while (true) {
            applyLayout(step);
            titles.measure(FREE, FREE);
            pillRow.measure(FREE, FREE);
            if (titles.getMeasuredWidth() + pillRow.getMeasuredWidth() <= available
                    || step == Fit.LAST) break;
            step++;
        }
        int space = Math.max(0, available - titles.getMeasuredWidth());
        pillRow.measure(exact(space), FREE);
        int content = Math.max(Math.max(avatar.getMeasuredHeight(), menu.getMeasuredHeight()),
                Math.max(titles.getMeasuredHeight(), pillRow.getMeasuredHeight()));
        int h = Math.max(dp(60), content + getPaddingTop() + getPaddingBottom());
        setMeasuredDimension(w, resolveSize(h, heightSpec));
    }

    private static void place(View v, int x, int cy) {
        int top = cy - v.getMeasuredHeight() / 2;
        v.layout(x, top, x + v.getMeasuredWidth(), top + v.getMeasuredHeight());
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int cy = (b - t) / 2;
        int x = getPaddingLeft();
        place(avatar, x, cy);
        x += avatar.getMeasuredWidth() + dp(4);
        place(titles, x, cy);
        place(pillRow, x + titles.getMeasuredWidth() + dp(4), cy);
        place(menu, r - l - getPaddingRight() - menu.getMeasuredWidth(), cy);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 自检用实际的标题/状态布局、带图标的按钮，覆盖同一实例变窄再变宽。 */
    static String selfCheck(Context ctx) {
        Ui ui = new Ui(ctx);
        String[] labels = {"网关", "插件", "后台", "局域网"};
        Priority[] priorities = {Priority.HIGH, Priority.MEDIUM, Priority.LOWEST, Priority.LOW};
        int[] icons = {R.drawable.ic_gauge, R.drawable.ic_plug,
                R.drawable.ic_monitor_cog, R.drawable.ic_radio};
        int count = 0;
        String result;
        try {
            for (float scale : new float[]{1f, 1.15f, 1.3f}) {
                for (int n = 0; n <= 4; n++) {
                    TopBarView bar = new TopBarView(ctx);
                    View bird = new View(ctx);
                    bird.setLayoutParams(new LayoutParams(ui.dp(30), ui.dp(30)));
                    TextView title = ui.textFixed("Magpie", 16f * scale, M3.ON_SURFACE, true);
                    TextView status = ui.textFixed("运行中", 11f * scale, M3.ON_SURFACE_VARIANT, false);
                    bar.setLeading(bird, title, new View(ctx), status, true, ui);
                    View action = new View(ctx);
                    action.setLayoutParams(new LayoutParams(ui.dp(44), ui.dp(44)));
                    bar.setTrailing(action);
                    for (int i = 0; i < n; i++) {
                        TextView pill = ui.textFixed(labels[i], Ui.SP_CAPTION * scale,
                                M3.ON_SURFACE_VARIANT, false);
                        ui.pastelPill(pill, icons[i], Pastel.SKY);
                        pill.setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5));
                        bar.addPill(pill, priorities[i], i == 0 ? "网关" : null);
                    }
                    for (int width : new int[]{360, 320, 340, 393, 430, 360}) {
                        int px = bar.dp(width);
                        bar.measure(exact(px), FREE);
                        bar.layout(0, 0, px, bar.getMeasuredHeight());
                        count++;
                        Layout layout = title.getLayout();
                        if (title.getVisibility() == VISIBLE && (layout == null
                                || layout.getLineCount() != 1 || layout.getEllipsisCount(0) != 0
                                || title.getWidth() < textWidth(title, title.getText())
                                || title.getRight() > bar.titles.getWidth())) {
                            throw new IllegalStateException("标题不完整");
                        }
                        if (action.getRight() > px || action.getWidth() != ui.dp(44)
                                || bar.pillRow.getRight() > action.getLeft()
                                || bar.dot.getWidth() != ui.dp(6)) {
                            throw new IllegalStateException("菜单或状态点越界");
                        }
                        if (n == 0 && title.getVisibility() != VISIBLE) {
                            throw new IllegalStateException("宽度恢复后标题仍被隐藏");
                        }
                    }
                }
            }
            result = "顶栏自检通过：" + count + " 组（含宽度恢复）";
        } catch (RuntimeException e) {
            result = "顶栏自检失败，第 " + count + " 组：" + e;
        }
        AppTrace.add("topbar", result);
        return result;
    }
}
