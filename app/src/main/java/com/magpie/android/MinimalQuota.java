package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * 极简模式里额度卡的公共读取逻辑：挑主窗口、算已用百分比、拼账号名与重置说明。
 */
final class MinimalQuota {

    private MinimalQuota() {
    }

    /** 从账号的一堆额度窗口里挑主窗口：优先 Total credits，其次 credits，再次任意有 limit 的。 */
    static JSONObject mainWindow(JSONObject q) {
        if (q == null) {
            return null;
        }
        JSONArray wins = NativeData.arr(q, "windows");
        JSONObject credits = null;
        JSONObject any = null;
        for (int i = 0; i < wins.length(); i++) {
            JSONObject w = NativeData.at(wins, i);
            if (w == null) {
                continue;
            }
            String name = NativeData.str(w, "name", "").toLowerCase(Locale.ROOT);
            boolean hasLimit = NativeData.dec(w, "limit") > 0 || w.has("used");
            if (!hasLimit) {
                continue;
            }
            if (name.contains("total") && name.contains("credit")) {
                return w;
            }
            if (name.contains("credit") && credits == null) {
                credits = w;
            }
            if (!name.contains("token") && any == null) {
                any = w;
            }
        }
        if (credits != null) {
            return credits;
        }
        if (any != null) {
            return any;
        }
        return wins.length() > 0 ? NativeData.at(wins, 0) : null;
    }

    /** 窗口已用百分比（0-100）。magpie 的 used 就是 0-100 的百分比。 */
    static double usedPct(JSONObject w) {
        if (w == null) {
            return -1;
        }
        double used = NativeData.dec(w, "used");
        if (w.has("used")) {
            if (used >= 0 && used <= 100) {
                return used;
            }
            double limit = NativeData.dec(w, "limit");
            if (limit > 0) {
                return clamp(used * 100.0 / limit);
            }
        }
        double limit = NativeData.dec(w, "limit");
        double amount = NativeData.dec(w, "amount");
        if (limit > 0) {
            return clamp((limit - amount) * 100.0 / limit);
        }
        return -1;
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(100, v));
    }

    static String accountLabel(JSONObject q) {
        if (q == null) {
            return "账号";
        }
        String user = NativeData.str(q, "user", "");
        if (user.isEmpty()) {
            user = NativeData.str(q, "alias", "");
        }
        if (user.isEmpty()) {
            user = NativeData.str(q, "name", NativeData.str(q, "provider", "账号"));
        }
        return user;
    }

    static String providerLabel(JSONObject q) {
        if (q == null) {
            return "";
        }
        return NativeData.str(q, "name", NativeData.str(q, "provider", ""));
    }

    static String windowTitle(JSONObject w) {
        if (w == null) {
            return "";
        }
        return NativeData.str(w, "name", "额度");
    }

    /** 数值说明：优先用 magpie 给的 display；否则 amount / limit。 */
    static String windowValue(JSONObject w) {
        if (w == null) {
            return "";
        }
        String d = NativeData.str(w, "display", "");
        if (!d.isEmpty()) {
            return d;
        }
        double limit = NativeData.dec(w, "limit");
        double amount = NativeData.dec(w, "amount");
        if (limit > 0) {
            return trim(amount) + " / " + trim(limit);
        }
        return "";
    }

    private static String trim(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.05) {
            return String.valueOf(Math.round(v));
        }
        return String.format(Locale.US, "%.1f", v);
    }

    /** 重置说明：优先「多久后重置」，没有具体时刻给「已重置」。 */
    static String resetLabel(JSONObject w) {
        if (w == null) {
            return "";
        }
        String at = NativeData.str(w, "resetsAt", "");
        if (at.isEmpty()) {
            at = NativeData.str(w, "runsOutAt", "");
        }
        if (at.isEmpty()) {
            return "";
        }
        String u = NativeData.until(at);
        if (u == null || u.isEmpty()) {
            return "";
        }
        if (u.startsWith("约 ") || u.contains("后")) {
            return u + "重置";
        }
        return "已重置";
    }

    /** 点额度行：极简风格明细弹窗（主窗口 + 进度条 + 明确的「知道了」按钮）。 */
    static void showDetail(Activity act, Ui ui, JSONObject q) {
        if (act == null || q == null) {
            return;
        }
        try {
            final Dialog dlg = new Dialog(act);
            int text = Minimal.text(act);
            int sub = Minimal.sub(act);
            int faint = Minimal.faint(act);
            int accent = Minimal.accent(act);
            int accentSoft = Minimal.accentSoft(act);
            int track = Minimal.track(act);

            FrameLayout outer = new FrameLayout(act);
            outer.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(24));
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Minimal.cardBg(ui));
            card.setClipToOutline(true);
            card.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
            card.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(18));

            TextView title = ui.textColor("账号额度", 19f, text, true);
            card.addView(title);

            String plan = NativeData.str(q, "plan", "");
            String provider = providerLabel(q);
            if (!provider.isEmpty()) {
                String head = plan.isEmpty() ? provider : provider + " · " + plan;
                TextView ph = ui.textColor(head, 12.5f, sub, false);
                ph.setLayoutParams(topMargin(ui, 8));
                card.addView(ph);
            }
            TextView acc = ui.textColor("账号：" + accountLabel(q), 13.5f, text, true);
            acc.setLayoutParams(topMargin(ui, provider.isEmpty() ? 8 : 3));
            card.addView(acc);

            JSONObject mw = mainWindow(q);
            if (mw != null) {
                LinearLayout panel = new LinearLayout(act);
                panel.setOrientation(LinearLayout.VERTICAL);
                panel.setBackground(ui.roundStroke(accentSoft, 16f, accentSoft, 1f));
                panel.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
                LinearLayout.LayoutParams plp = topMargin(ui, 14);

                LinearLayout head = new LinearLayout(act);
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.setGravity(Gravity.CENTER_VERTICAL);
                TextView wn = ui.textColor(windowTitle(mw), 13.5f, text, true);
                head.addView(wn, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String val = windowValue(mw);
                if (!val.isEmpty()) {
                    head.addView(ui.textColor(val, 12.5f, sub, false));
                }
                panel.addView(head);

                double pct = usedPct(mw);
                if (pct >= 0) {
                    String pctText = "已用 " + String.format(Locale.US, "%.1f%%", pct);
                    int pctColor = pct >= 90 ? Minimal.red(act) : pct >= 75 ? Minimal.amber(act) : sub;
                    TextView pv = ui.textColor(pctText, 12.5f, pctColor, true);
                    pv.setLayoutParams(topMargin(ui, 8));
                    panel.addView(pv);

                    LinearLayout bar = new LinearLayout(act);
                    bar.setOrientation(LinearLayout.HORIZONTAL);
                    bar.setBackground(Minimal.pill(ui, track));
                    bar.setClipToOutline(true);
                    float f = (float) Math.max(0, Math.min(1, pct / 100.0));
                    int h = ui.dp(6);
                    if (f > 0) {
                        View fill = new View(act);
                        fill.setBackground(Minimal.pill(ui,
                                pct >= 90 ? Minimal.red(act) : pct >= 75 ? Minimal.amber(act) : accent));
                        bar.addView(fill, new LinearLayout.LayoutParams(0, h, f));
                    }
                    if (f < 1) {
                        bar.addView(new View(act), new LinearLayout.LayoutParams(0, h, 1f - f));
                    }
                    LinearLayout.LayoutParams blp = topMargin(ui, 8);
                    panel.addView(bar, blp);
                }
                String reset = resetLabel(mw);
                if (!reset.isEmpty()) {
                    TextView rv = ui.textColor(reset, 11.5f, faint, false);
                    rv.setLayoutParams(topMargin(ui, 8));
                    panel.addView(rv);
                }
                card.addView(panel, plp);
            } else {
                TextView empty = ui.textColor("供应商未提供额度窗口", 12.5f, sub, false);
                empty.setLayoutParams(topMargin(ui, 14));
                card.addView(empty);
            }

            // 明确的实心「知道了」按钮：主色底 + 反色字 + 圆角 + 按压缩放
            TextView ok = ui.textColor("知道了", 14f, Minimal.onAccent(act), true);
            ok.setGravity(Gravity.CENTER);
            GradientDrawable okBg = ui.round(accent, 14f);
            ok.setBackground(okBg);
            ok.setPadding(0, ui.dp(13), 0, ui.dp(13));
            ok.setElevation(ui.dp(2));
            Motion.press(ok);
            ok.setOnClickListener(v -> dlg.dismiss());
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.topMargin = ui.dp(18);
            card.addView(ok, olp);

            outer.addView(card, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            dlg.setContentView(outer);
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT);
                w.setGravity(Gravity.CENTER);
            }
            dlg.show();
        } catch (Throwable ignored) {
        }
    }

    private static LinearLayout.LayoutParams topMargin(Ui ui, int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(dp);
        return lp;
    }
}
