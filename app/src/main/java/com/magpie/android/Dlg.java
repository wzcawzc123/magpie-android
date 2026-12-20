package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 复用的居中弹窗（菜单第三版风格）。
 *
 * <p>为什么要有它：以前各处直接 {@code new AlertDialog.Builder()} 拼
 * {@code setTitle/setMessage}，出来是系统排版——标题左上、正文一大坨、
 * 三个按钮挤在右下角一行，复制网关那张就是这么丑的。这里统一成：
 * 22 号粗标题、可选一行副标题、白卡里的信息行、主操作是满宽渐变按钮、
 * 次操作是一行等宽白底描边按钮。颜色只走 M3 令牌。
 *
 * <p>用法：
 * <pre>
 *   Dlg.show(act, ui, "网关信息", "本机调用无需密钥", body -> {
 *       body.addView(Dlg.monoBox(act, ui, url, "复制", () -> copyGateway()));
 *   }, "复制网关地址", () -> copyGateway(),
 *   new String[]{"复制密钥", "关闭"}, new Runnable[]{copySecret, null});
 * </pre>
 *
 * <p>点按钮时先跑 runnable（比如先复制到剪贴板、再 toast），跑完才关弹窗；
 * runnable 是 null 时只关弹窗。{@code styleDialog()} 保持不动，别的调用方还用它。
 */
final class Dlg {

    /** 弹窗正文的构建回调：往给定的竖向容器里加内容。 */
    interface Body {
        void build(LinearLayout body);
    }

    private Dlg() {
    }

    /** 主操作渐变：PRIMARY → TERTIARY，和菜单主卡同一条渐变。 */
    /**
     * 弹层主按钮的底：柔和主色 + 1dp 细边（不再是蓝→青渐变）。
     *
     * <p>方法名保留（调用点和语义都是"主按钮底"），但改成和全站按钮同一套语言：
     * 浅底 + 主色文字。渐变是旧主题的残留，在现在的浅色卡片界面里很跳。
     */
    static GradientDrawable primaryGradient(Ui ui, float radiusDp) {
        int soft = ui.blend(ui.col(M3.PRIMARY_CONTAINER), ui.col(M3.SURFACE), 0.55f);
        int edge = ui.blend(ui.col(M3.PRIMARY), ui.col(M3.SURFACE), 0.35f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(soft);
        bg.setCornerRadius(ui.dp(radiusDp));
        bg.setStroke(ui.dp(1), edge);
        return bg;
    }

    /**
     * 只允许点对话框里的按钮结束：点外部空白、返回键都不响应。
     *
     * <p>给「更新提醒」这类必须让用户明确表态的提示用——误点一下外面就没了，
     * 用户根本不知道刚弹过什么。
     */
    static Dialog buttonsOnly(Dialog dlg) {
        if (dlg != null) {
            dlg.setCanceledOnTouchOutside(false);
            dlg.setCancelable(false);
        }
        return dlg;
    }

    static Dialog show(final Activity act, final Ui ui, String title, String sub,
                       Body body, String primaryLabel, final Runnable onPrimary,
                       String[] secondaryLabels, final Runnable[] onSecondary) {
        final Dialog dlg = new Dialog(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));

        if (title != null && !title.isEmpty()) {
            TextView t = ui.text(title, Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
            root.addView(t);
        }
        if (sub != null && !sub.isEmpty()) {
            TextView s = ui.text(sub, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            s.setLineSpacing(ui.dp(2), 1f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = ui.dp(8);
            root.addView(s, slp);
        }

        LinearLayout bodyBox = new LinearLayout(act);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = ui.dp(16);
        root.addView(bodyBox, blp);
        if (body != null) {
            try {
                body.build(bodyBox);
            } catch (Throwable t) {
                AppTrace.add("ui", "dlg !! " + t.getClass().getSimpleName());
            }
        }

        if (primaryLabel != null && !primaryLabel.isEmpty()) {
            TextView primary = ui.textColor(primaryLabel, Ui.SP_TITLE,
                    ui.col(M3.PRIMARY), true);
            primary.setBackground(primaryGradient(ui, 14));
            primary.setGravity(Gravity.CENTER);
            primary.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = ui.dp(16);
            primary.setLayoutParams(plp);
            primary.setClickable(true);
            primary.setOnClickListener(v -> {
                try {
                    if (onPrimary != null) {
                        onPrimary.run();
                    }
                } finally {
                    dlg.dismiss();
                }
            });
            root.addView(primary);
        }

        if (secondaryLabels != null && secondaryLabels.length > 0) {
            LinearLayout row = ui.row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = ui.dp(8);
            row.setLayoutParams(rlp);
            for (int i = 0; i < secondaryLabels.length; i++) {
                final int idx = i;
                TextView b = ui.text(secondaryLabels[i], Ui.SP_BODY_LG, M3.ON_SURFACE, true);
                b.setBackground(ui.card(14));
                b.setGravity(Gravity.CENTER);
                b.setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12));
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i > 0) {
                    bl.leftMargin = ui.dp(8);
                }
                b.setLayoutParams(bl);
                b.setClickable(true);
                b.setOnClickListener(v -> {
                    try {
                        if (onSecondary != null && idx < onSecondary.length
                                && onSecondary[idx] != null) {
                            onSecondary[idx].run();
                        }
                    } finally {
                        dlg.dismiss();
                    }
                });
                row.addView(b);
            }
            root.addView(row);
        }

        dlg.setContentView(root);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(ui.dialogBg());
            int width = (int) (act.getResources().getDisplayMetrics().widthPixels * 0.92f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
        }
        dlg.show();
        return dlg;
    }

    /** 信息白卡：一张卡里放若干行，行间只有细分隔线。 */
    static LinearLayout infoCard(Ui ui) {
        LinearLayout card = new LinearLayout(ui.ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        // 同 SheetKit.whiteCard：默认宽度必须 MATCH_PARENT，否则行会把它量成 0 宽
        card.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        card.setBackground(ui.card(18));
        if (ui.style.elevationDp > 0) {
            card.setElevation(ui.dp(ui.style.elevationDp));
        } else {
            card.setElevation(ui.dp(1));
        }
        card.setPadding(0, ui.dp(4), 0, ui.dp(4));
        return card;
    }

    /** 行间细分隔线：只占 1px，左右留出图标位，不贴边。 */
    static void addDivider(LinearLayout parent, Ui ui) {
        View v = new View(ui.ctx);
        v.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(54);
        lp.rightMargin = ui.dp(12);
        v.setLayoutParams(lp);
        parent.addView(v);
    }

    /** 一行信息：图标块 + 标题 + 一行副标题。不带点击，纯展示。 */
    static LinearLayout infoRow(Activity act, Ui ui, int iconRes, int hue,
                                String title, String sub) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        View iconBox = Pastel.iconBox(act, ui, iconRes, hue, 34, 17);
        row.addView(iconBox, new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)));

        LinearLayout texts = ui.column();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = ui.dp(12);
        row.addView(texts, tlp);
        TextView t = ui.text(title, Ui.SP_TITLE, M3.ON_SURFACE, true);
        t.setSingleLine(true);
        texts.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = ui.text(sub, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(s);
        }
        return row;
    }

    /** 等宽地址框 + 右侧复制小药丸。点复制只跑 onCopy，不关弹窗。 */
    static View monoBox(Activity act, Ui ui, String text, String copyLabel,
                        final Runnable onCopy) {
        LinearLayout row = ui.row();
        row.setBackground(ui.round(ui.col(M3.SURFACE_CONTAINER_HIGHEST), 12));
        row.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        TextView t = ui.text(text, Ui.SP_BODY_LG, M3.ON_SURFACE, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(t, tlp);
        if (copyLabel != null && !copyLabel.isEmpty()) {
            TextView copy = ui.textColor(copyLabel, Ui.SP_BODY,
                    ui.col(M3.ON_PRIMARY_CONTAINER), true);
            copy.setBackground(ui.round(ui.col(M3.PRIMARY_CONTAINER), 999));
            copy.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = ui.dp(8);
            copy.setLayoutParams(clp);
            copy.setClickable(true);
            copy.setOnClickListener(v -> {
                if (onCopy != null) {
                    onCopy.run();
                }
            });
            row.addView(copy);
        }
        return row;
    }
}
