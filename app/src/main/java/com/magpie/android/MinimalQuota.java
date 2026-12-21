package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;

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

    /** 点额度行：弹一个纯文本明细，列出该账号的主窗口。 */
    static void showDetail(Activity act, Ui ui, JSONObject q) {
        if (act == null || q == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        String plan = NativeData.str(q, "plan", "");
        String provider = providerLabel(q);
        if (!provider.isEmpty()) {
            sb.append(provider);
            if (!plan.isEmpty()) {
                sb.append(" · ").append(plan);
            }
            sb.append('\n');
        }
        String label = accountLabel(q);
        sb.append("账号：").append(label).append('\n');
        JSONObject mw = mainWindow(q);
        if (mw != null) {
            sb.append('\n').append(windowTitle(mw));
            String val = windowValue(mw);
            if (!val.isEmpty()) {
                sb.append("  ").append(val);
            }
            double pct = usedPct(mw);
            if (pct >= 0) {
                sb.append("\n已用 ").append(String.format(Locale.US, "%.1f%%", pct));
            }
            String reset = resetLabel(mw);
            if (!reset.isEmpty()) {
                sb.append("\n").append(reset);
            }
        } else {
            sb.append("\n供应商未提供额度窗口");
        }
        try {
            AlertDialog dlg = new AlertDialog.Builder(act)
                    .setTitle("账号额度")
                    .setMessage(sb.toString())
                    .setPositiveButton("知道了", null)
                    .create();
            Ui.style(act, dlg);
            dlg.show();
        } catch (Throwable ignored) {
        }
    }
}
