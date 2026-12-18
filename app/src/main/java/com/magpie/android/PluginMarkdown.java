package com.magpie.android;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 插件 README 的 markdown 渲染：按 magpie 核心 {@code pluginmd.js} 的规则
 * 把文本渲染成块级 View（标题/段落/列表/代码块/引用/表格/分隔线），
 * 样式对齐网页端 {@code .pm-md}。
 *
 * <p>块级 View 而不是单个 TextView：表格要画成真正的网格、代码块要能横向滚动。
 */
final class PluginMarkdown {

    private static final Pattern INLINE = Pattern.compile(
            "(`[^`]+`)"                                             // 1 行内代码
            + "|\\*\\*(.{1,1000}?)\\*\\*"                            // 2 粗体 **
            + "|__(.{1,1000}?)__"                                    // 3 粗体 __
            + "|\\*([^*\\s][^*]*)\\*"                                // 4 斜体 *
            + "|!\\[[^\\[\\]]*\\]\\([^()\\[\\]]*\\)"                // 5 图片(剥离)
            + "|\\[([^\\[\\]]+)\\]\\(([^()\\[\\]\\s]+)[^()\\[\\]]*\\)" // 6/7 链接
            + "|<(https?://[^<>\\s]+)>"                              // 8 裸链接
            + "|<\\/?[a-zA-Z][^<>]*>");                             // 9 裸 HTML(剥离)

    private static final Pattern H = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern LI = Pattern.compile("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$");
    private static final Pattern QUOTE = Pattern.compile("^\\s*>\\s?(.*)$");
    private static final Pattern HR = Pattern.compile("^\\s*([-*_])\\s*(?:\\1\\s*){2,}$");
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\]\\s*(.*)$");
    private static final Pattern SEP_CELL = Pattern.compile("^:?-{2,}:?$");

    private final Activity act;
    private final Ui ui;
    private final float baseSp;
    private final int bodyColor;
    private final int headColor;
    private final int muted;
    private final int lineColor;
    private final int codeBg;
    private final int codeFg;
    private final int linkColor;
    private final int cardBg;
    private final int headBg;

    private LinearLayout root;
    private int blockCount = 0;

    private PluginMarkdown(Activity act, Ui ui, float baseSp) {
        this.act = act;
        this.ui = ui;
        this.baseSp = baseSp;
        this.bodyColor = ui.col(M3.ON_SURFACE_VARIANT);
        this.headColor = ui.col(M3.ON_SURFACE);
        this.muted = ui.col(M3.ON_SURFACE_VARIANT);
        this.lineColor = ui.col(M3.OUTLINE_VARIANT);
        this.codeBg = ui.col(M3.SURFACE_CONTAINER_HIGH);
        this.codeFg = ui.col(M3.ON_SURFACE);
        this.linkColor = ui.col(M3.PRIMARY);
        this.cardBg = ui.col(M3.SURFACE_CONTAINER_LOWEST);
        this.headBg = ui.col(M3.SURFACE_CONTAINER_LOW);
    }

    /** 渲染 markdown 成块级 View（失败时回退成纯文本 TextView）。 */
    static View renderView(Activity act, Ui ui, String md) {
        return renderView(act, ui, md, 12.5f);
    }

    static View renderView(Activity act, Ui ui, String md, float baseSp) {
        if (md == null) md = "";
        try {
            String safe = md.length() > 20000 ? md.substring(0, 20000) : md;
            return new PluginMarkdown(act, ui, baseSp).parse(safe);
        } catch (Throwable t) {
            TextView tv = ui.textColor(md.length() > 6000 ? md.substring(0, 6000) : md,
                    baseSp, ui.col(M3.ON_SURFACE_VARIANT), false);
            tv.setLineSpacing(0, 1.45f);
            return tv;
        }
    }

    private LinearLayout parse(String src) {
        root = ui.column();
        String[] lines = src.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            int before = i;
            String line = lines[i];

            // 围栏代码块
            int fence = fenceChar(line);
            if (fence != 0) {
                List<String> code = new ArrayList<>();
                i++;
                while (i < lines.length && !isFenceClose(lines[i], fence)) {
                    code.add(lines[i++]);
                }
                i++;
                addCodeBlock(String.join("\n", code));
                continue;
            }

            // 标题（核心 h=min(6,n+2)）
            Matcher hm = H.matcher(line);
            if (hm.matches()) {
                addHeading(hm.group(2), hm.group(1).length());
                i++;
                continue;
            }

            // 表格
            if (isTableStart(lines, i)) {
                i = addTable(lines, i);
                continue;
            }

            // 水平线
            if (HR.matcher(line).matches()) {
                addHr();
                i++;
                continue;
            }

            // 引用
            if (QUOTE.matcher(line).matches()) {
                List<String> parts = new ArrayList<>();
                while (i < lines.length) {
                    Matcher m = QUOTE.matcher(lines[i]);
                    if (!m.matches()) break;
                    parts.add(m.group(1));
                    i++;
                }
                addBlockquote(String.join(" ", parts));
                continue;
            }

            // 列表
            if (LI.matcher(line).matches()) {
                i = addList(lines, i);
                continue;
            }

            // 空行
            if (line.trim().isEmpty()) {
                i++;
                continue;
            }

            // 段落：连续非块级行合并
            List<String> para = new ArrayList<>();
            while (i < lines.length && !lines[i].trim().isEmpty()
                    && !isBlockStart(lines, i)) {
                para.add(lines[i]);
                i++;
            }
            if (!para.isEmpty()) {
                addParagraph(para);
            }
            if (i == before) i++;
        }
        return root;
    }

    // ------------------------------------------------------------------
    // 块级构建
    // ------------------------------------------------------------------

    private void addBlock(View v, int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(blockCount == 0 ? 0 : topDp);
        lp.bottomMargin = ui.dp(bottomDp);
        root.addView(v, lp);
        blockCount++;
    }

    private TextView newBody(float sp) {
        TextView tv = ui.textColor("", sp, bodyColor, false);
        tv.setLineSpacing(0, 1.45f);
        return tv;
    }

    private void addParagraph(List<String> lines) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        boolean hasLink = false;
        for (int k = 0; k < lines.size(); k++) {
            if (k > 0) sb.append(' ');
            hasLink |= inline(lines.get(k).trim(), sb, 0);
        }
        TextView tv = newBody(baseSp);
        tv.setText(sb);
        if (hasLink) tv.setMovementMethod(LinkMovementMethod.getInstance());
        addBlock(tv, 0, 9);
    }

    private void addHeading(String text, int level) {
        int lv = Math.min(6, level + 2);
        float size = lv <= 3 ? 15f : lv == 4 ? 13.5f : 12.5f;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        boolean hasLink = inline(text, sb, 0);
        TextView tv = ui.textColor("", size, headColor, true);
        tv.setText(sb);
        tv.setLineSpacing(0, 1.3f);
        if (hasLink) tv.setMovementMethod(LinkMovementMethod.getInstance());
        addBlock(tv, 16, 6);
    }

    private void addCodeBlock(String code) {
        TextView tv = ui.textColor(code, Ui.SP_CAPTION, codeFg, false);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(0, 1.35f);
        tv.setHorizontallyScrolling(true);
        tv.setPadding(ui.dp(11), ui.dp(9), ui.dp(11), ui.dp(9));
        tv.setBackground(ui.roundStroke(cardBg, 8, lineColor, 1));
        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.addView(tv, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addBlock(hsv, 0, 10);
    }

    private void addBlockquote(String text) {
        String joined = text.replaceFirst("^\\[!(\\w+)\\]\\s*", "$1: ");
        SpannableStringBuilder sb = new SpannableStringBuilder();
        boolean hasLink = inline(joined, sb, 0);
        TextView tv = newBody(baseSp);
        tv.setText(sb);
        tv.setPadding(ui.dp(11), ui.dp(7), ui.dp(11), ui.dp(7));
        tv.setBackground(ui.round(cardBg, 8));
        if (hasLink) tv.setMovementMethod(LinkMovementMethod.getInstance());
        addBlock(tv, 0, 9);
    }

    private void addHr() {
        View v = new View(act);
        v.setBackgroundColor(lineColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.topMargin = ui.dp(blockCount == 0 ? 0 : 12);
        lp.bottomMargin = ui.dp(12);
        root.addView(v, lp);
        blockCount++;
    }

    private static final class ListItem {
        int level;
        String marker;
        String text;
        boolean task;
        boolean checked;
        ListItem(int level, String marker, String text, boolean task, boolean checked) {
            this.level = level;
            this.marker = marker;
            this.text = text;
            this.task = task;
            this.checked = checked;
        }
    }

    private int addList(String[] lines, int i) {
        List<ListItem> items = new ArrayList<>();
        while (i < lines.length) {
            String line = lines[i];
            Matcher m = LI.matcher(line);
            if (m.matches()) {
                int indent = leadingSpaces(m.group(1));
                int level = Math.min(3, indent / 2);
                String marker = m.group(2);
                String text = m.group(3);
                boolean task = false, checked = false;
                Matcher tm = TASK.matcher(text);
                if (tm.matches()) {
                    task = true;
                    checked = !" ".equals(tm.group(1));
                    text = tm.group(2);
                }
                items.add(new ListItem(level, marker, text, task, checked));
                i++;
                continue;
            }
            // 续行：缩进的普通文本并入上一项
            if (!items.isEmpty() && !line.trim().isEmpty()
                    && leadingSpaces(line) >= 2 && !isBlockStart(lines, i)) {
                ListItem last = items.get(items.size() - 1);
                last.text = last.text + " " + line.trim();
                i++;
                continue;
            }
            break;
        }
        LinearLayout box = ui.column();
        for (int k = 0; k < items.size(); k++) {
            ListItem it = items.get(k);
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            row.setPadding(ui.dp(it.level * 16), 0, 0, 0);
            String mark;
            if (it.task) mark = it.checked ? "✓" : "☐";
            else if (Character.isDigit(it.marker.charAt(0))) mark = it.marker;
            else mark = it.level == 0 ? "•" : "◦";
            TextView bullet = ui.textColor(mark, baseSp, muted, false);
            bullet.setGravity(Gravity.CENTER_HORIZONTAL);
            row.addView(bullet, new LinearLayout.LayoutParams(
                    ui.dp(18), ViewGroup.LayoutParams.WRAP_CONTENT));
            SpannableStringBuilder sb = new SpannableStringBuilder();
            boolean hasLink = inline(it.text, sb, 0);
            TextView content = newBody(baseSp);
            content.setText(sb);
            if (hasLink) content.setMovementMethod(LinkMovementMethod.getInstance());
            row.addView(content, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (k > 0) rlp.topMargin = ui.dp(2);
            box.addView(row, rlp);
        }
        addBlock(box, 0, 9);
        return i;
    }

    private boolean isTableStart(String[] lines, int i) {
        if (i + 1 >= lines.length) return false;
        String line = lines[i].trim();
        if (!line.startsWith("|") || !line.endsWith("|")) return false;
        String next = lines[i + 1].trim();
        if (!next.contains("-")) return false;
        String[] cells = cells(next);
        if (cells.length == 0) return false;
        for (String c : cells) {
            if (!SEP_CELL.matcher(c).matches()) return false;
        }
        return true;
    }

    private int addTable(String[] lines, int i) {
        String[] head = cells(lines[i]);
        i += 2;
        List<String[]> rows = new ArrayList<>();
        while (i < lines.length) {
            String line = lines[i].trim();
            if (!line.startsWith("|") || !line.endsWith("|")) break;
            rows.add(cells(line));
            i++;
        }
        int cols = head.length;
        for (String[] r : rows) cols = Math.max(cols, r.length);
        if (cols <= 0) return i;

        FrameLayout frame = new FrameLayout(act);
        frame.setBackground(ui.roundStroke(lineColor, 10, lineColor, 1));
        frame.setClipToOutline(true);
        int border = Math.max(1, ui.dp(1));
        frame.setPadding(border, border, border, border);

        LinearLayout table = ui.column();
        table.setBackground(ui.round(cardBg, 9));
        table.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        table.setDividerDrawable(dividerDrawable());
        table.addView(tableRow(head, cols, true));
        for (String[] r : rows) {
            table.addView(tableRow(r, cols, false));
        }
        frame.addView(table, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addBlock(frame, 0, 10);
        return i;
    }

    private View tableRow(String[] cells, int cols, boolean header) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(header ? headBg : cardBg);
        row.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        row.setDividerDrawable(dividerDrawable());
        for (int c = 0; c < cols; c++) {
            String cell = c < cells.length ? cells[c] : "";
            SpannableStringBuilder sb = new SpannableStringBuilder();
            boolean hasLink = inline(cell, sb, 0);
            TextView tv = ui.textColor("", Ui.SP_BODY, header ? headColor : bodyColor, header);
            tv.setText(sb);
            tv.setLineSpacing(0, 1.35f);
            tv.setPadding(ui.dp(9), ui.dp(6), ui.dp(9), ui.dp(6));
            if (hasLink) tv.setMovementMethod(LinkMovementMethod.getInstance());
            row.addView(tv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    private GradientDrawable dividerDrawable() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(lineColor);
        d.setSize(Math.max(1, ui.dp(1)), Math.max(1, ui.dp(1)));
        return d;
    }

    private static String[] cells(String line) {
        String s = line.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        String[] parts = s.split("\\|", -1);
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
        return parts;
    }

    private static int leadingSpaces(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ') n++;
            else if (c == '\t') n += 4;
            else break;
        }
        return n;
    }

    private boolean isBlockStart(String[] lines, int i) {
        String line = lines[i];
        if (line.trim().isEmpty()) return true;
        if (H.matcher(line).matches()) return true;
        if (LI.matcher(line).matches()) return true;
        if (QUOTE.matcher(line).matches()) return true;
        if (HR.matcher(line).matches()) return true;
        if (fenceChar(line) != 0) return true;
        if (isTableStart(lines, i)) return true;
        return false;
    }

    private int fenceChar(String line) {
        String s = line.trim();
        if (s.length() < 3) return 0;
        char c = s.charAt(0);
        if (c != '`' && c != '~') return 0;
        int n = 0;
        while (n < s.length() && s.charAt(n) == c) n++;
        return n >= 3 ? c : 0;
    }

    private boolean isFenceClose(String line, int ch) {
        String s = line.trim();
        int n = 0;
        while (n < s.length() && s.charAt(n) == ch) n++;
        return n >= 3 && s.substring(n).trim().isEmpty();
    }

    // ------------------------------------------------------------------
    // 行内解析（对应 pluginmd.js 的 spans）
    // ------------------------------------------------------------------

    private boolean inline(String text, SpannableStringBuilder out, int depth) {
        boolean hasLink = false;
        if (depth > 8 || text.length() > 4000) {
            out.append(text);
            return false;
        }
        Matcher m = INLINE.matcher(text);
        int at = 0;
        while (m.find()) {
            if (m.start() > at) out.append(text.substring(at, m.start()));
            if (m.group(1) != null) {
                String code = m.group(1).substring(1, m.group(1).length() - 1);
                int st = out.length();
                out.append(code);
                if (out.length() > st) {
                    out.setSpan(new CodePillSpan(code, codeBg, codeFg,
                                    ui.spPx(11.5f), ui.dp(4), ui.dp(1), ui.dp(2)),
                            st, out.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (m.group(2) != null || m.group(3) != null) {
                int st = out.length();
                String inner = m.group(2) != null ? m.group(2) : m.group(3);
                hasLink |= inline(inner, out, depth + 1);
                if (out.length() > st) {
                    out.setSpan(new StyleSpan(Typeface.BOLD), st, out.length(),
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (m.group(4) != null) {
                int st = out.length();
                hasLink |= inline(m.group(4), out, depth + 1);
                if (out.length() > st) {
                    out.setSpan(new StyleSpan(Typeface.ITALIC), st, out.length(),
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            } else if (m.group(5) != null && m.group(6) != null) {
                String label = m.group(5);
                String url = m.group(6);
                int st = out.length();
                out.append(label);
                if (out.length() > st) {
                    out.setSpan(new ForegroundColorSpan(linkColor), st, out.length(),
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        out.setSpan(new URLSpan(url), st, out.length(),
                                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                        hasLink = true;
                    }
                }
            } else if (m.group(7) != null) {
                String url = m.group(7);
                int st = out.length();
                out.append(url);
                out.setSpan(new ForegroundColorSpan(linkColor), st, out.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new URLSpan(url), st, out.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                hasLink = true;
            }
            at = m.end();
        }
        if (at < text.length()) out.append(text.substring(at));
        return hasLink;
    }

    /** 行内代码药丸：圆角底色 + 内边距 + 等宽字（对应 .pm-md code）。 */
    private static final class CodePillSpan extends ReplacementSpan {
        private final String text;
        private final int bg, fg;
        private final float size;
        private final int padH, padV, radius;

        CodePillSpan(String text, int bg, int fg, float size, int padH, int padV, int radius) {
            this.text = text;
            this.bg = bg;
            this.fg = fg;
            this.size = size;
            this.padH = padH;
            this.padV = padV;
            this.radius = radius;
        }

        @Override
        public int getSize(Paint paint, CharSequence t, int start, int end,
                           Paint.FontMetricsInt fm) {
            Paint p = new Paint(paint);
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextSize(size);
            if (fm != null) {
                Paint.FontMetrics m = p.getFontMetrics();
                fm.ascent = (int) Math.floor(m.ascent) - padV;
                fm.descent = (int) Math.ceil(m.descent) + padV;
                fm.top = (int) Math.floor(m.top) - padV;
                fm.bottom = (int) Math.ceil(m.bottom) + padV;
                fm.leading = 0;
            }
            return (int) Math.ceil(p.measureText(text)) + padH * 2;
        }

        @Override
        public void draw(Canvas canvas, CharSequence t, int start, int end,
                         float x, int top, int y, int bottom, Paint paint) {
            Paint p = new Paint(paint);
            p.setTypeface(Typeface.MONOSPACE);
            p.setTextSize(size);
            p.setAntiAlias(true);
            float w = p.measureText(text);
            Paint.FontMetrics m = p.getFontMetrics();
            float l = x;
            float r = x + w + padH * 2;
            float tp = y + m.ascent - padV;
            float bt = y + m.descent + padV;
            Paint bgp = new Paint(Paint.ANTI_ALIAS_FLAG);
            bgp.setColor(bg);
            canvas.drawRoundRect(new RectF(l, tp, r, bt), radius, radius, bgp);
            p.setColor(fg);
            canvas.drawText(text, x + padH, y, p);
        }
    }
}
