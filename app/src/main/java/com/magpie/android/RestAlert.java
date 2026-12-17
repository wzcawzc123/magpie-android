package com.magpie.android;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 账号/模型的限额警报（对应 magpie 网页端 gateway keys.js 的 restLineOf）。
 *
 * <p>数据来自 core 的 {@code /api/providers} → {@code providers[].accountRests}，
 * 按账号 user（小写）分组，每项是一个 {@code provider.KeyRest}：
 * {@code why/status/until/key/model/error/rate/notice/by/vendor/probed/at}。
 * 网页端把它画成一枚橙色小胶囊（11px、amber 字、amber-soft 底、单行省略），
 * 这里用同样的口径和样式画一行自适应文本。
 */
final class RestAlert {

    private static final int AMBER = 0xFFB45309;
    private static final int AMBER_SOFT = 0xFFFBF0DF;

    private RestAlert() {
    }

    private static String s(JSONObject o, String k) {
        if (o == null) {
            return "";
        }
        return o.optString(k, "").trim();
    }

    /** 该账号当前生效的警报列表（对应网页端 restShown 过滤）。 */
    static List<JSONObject> shown(JSONObject provider, String user) {
        List<JSONObject> out = new ArrayList<>();
        if (provider == null || user == null || user.isEmpty()) {
            return out;
        }
        JSONObject map = provider.optJSONObject("accountRests");
        if (map == null) {
            return out;
        }
        JSONArray rs = map.optJSONArray(user.toLowerCase(Locale.US));
        if (rs == null) {
            // 偶尔键不是全小写，线性找一遍
            java.util.Iterator<String> it = map.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.equalsIgnoreCase(user)) {
                    rs = map.optJSONArray(k);
                    break;
                }
            }
        }
        if (rs == null) {
            return out;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < rs.length(); i++) {
            JSONObject r = rs.optJSONObject(i);
            if (r != null && isShown(r, now)) {
                out.add(r);
            }
        }
        return out;
    }

    /** 网页端 restShown：在生效的暂停，或提醒（notice，until 无效或未到）。 */
    static boolean isShown(JSONObject r, long now) {
        boolean notice = r.optBoolean("notice");
        long until = parseTime(s(r, "until"));
        if (notice && until <= 0) {
            return true;
        }
        return until > now;
    }

    /** 网页端 keyFail 的中文对应。 */
    static String keyFail(JSONObject r) {
        String why = s(r, "why");
        if ("quota".equals(why) && r.optBoolean("rate")) {
            return "限流";
        }
        switch (why) {
            case "rate":
                return "限流";
            case "credit":
                return "余额不足";
            case "quota":
                return "额度用尽";
            case "auth":
                return "需要重新登录";
            case "verify":
                return "账号需验证";
            case "refused":
                return "被安全过滤拒绝";
            case "proxy":
                return "代理连不上";
            case "slow":
                return "迟迟未开始";
            case "suspended":
                return "被服务商停用";
            case "restricted":
                return "被服务商限制";
            case "other":
            default:
                return "失败";
        }
    }

    /** 与网页端 restLineOf 相同的文案（中文）。 */
    static String line(JSONObject r) {
        if (r == null) {
            return "";
        }
        boolean notice = r.optBoolean("notice");
        boolean off = "disabled".equals(s(r, "by")) && !notice;
        if (off) {
            String vendor = s(r, "vendor");
            return "已被 " + (vendor.isEmpty() ? "服务商" : vendor) + " 停用";
        }
        long until = parseTime(s(r, "until"));
        boolean e = until > 0;
        String why = "";
        int status = r.optInt("status", 0);
        if (status > 0) {
            why = status + " ";
        }
        why += keyFail(r);
        String time = "?";
        long when = notice && !e ? parseTime(s(r, "at")) : until;
        if (when > 0) {
            time = timeText(when);
        }
        String model = s(r, "model");
        String base;
        if (notice) {
            base = (model.isEmpty() ? "" : model + " ") + why
                    + " · " + time + (e ? " 重置" : " 起");
        } else if (model.isEmpty()) {
            base = "暂停使用 · " + why + " · " + time + " 恢复";
        } else {
            base = model + " 暂停使用 · " + why + " · " + time + " 恢复";
        }
        if (r.optBoolean("probed")) {
            base += " · 后台自动检测，恢复即用";
        }
        return base;
    }

    /** 网页端 restBack：当天只写 HH:mm，跨天加 M月d日。 */
    static String timeText(long ms) {
        Date d = new Date(ms);
        Calendar a = Calendar.getInstance();
        Calendar b = Calendar.getInstance();
        a.setTime(d);
        boolean sameDay = a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
        SimpleDateFormat f = new SimpleDateFormat(sameDay ? "HH:mm" : "M月d日 HH:mm",
                Locale.CHINA);
        return f.format(d);
    }

    /** 解析 Go 的 RFC3339 时间（可能带纳秒）；0 表示无效/零值。 */
    static long parseTime(String iso) {
        if (iso == null) {
            return 0;
        }
        String t = iso.trim();
        if (t.isEmpty() || t.startsWith("0001-01-01")) {
            return 0;
        }
        t = t.replaceAll("\\.\\d+", "");
        if (t.endsWith("Z")) {
            t = t.substring(0, t.length() - 1) + "+0000";
        } else if (t.length() > 6) {
            char c = t.charAt(t.length() - 6);
            if (c == '+' || c == '-') {
                t = t.substring(0, t.length() - 6)
                        + t.substring(t.length() - 6).replace(":", "");
            }
        }
        for (String pat : new String[]{"yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss"}) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pat, Locale.US);
                f.setLenient(false);
                Date d = f.parse(t);
                if (d != null) {
                    return d.getTime();
                }
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    /** 与网页端 .acc .key-rest 相同的橙色小胶囊：11sp、单行自适应省略。 */
    static TextView chip(Activity act, Ui ui, JSONObject r) {
        TextView t = ui.textColor(line(r), 11f, AMBER, false);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMaxLines(1);
        t.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
        t.setBackground(ui.round(AMBER_SOFT, 5));
        return t;
    }

    /** 给一行里加一枚警报（已有参数名的兼容封装）。 */
    static LinearLayout.LayoutParams lp(Ui ui, int leftMarginDp, int topDp) {
        LinearLayout.LayoutParams p = ui.matchWrap(topDp);
        p.leftMargin = ui.dp(leftMarginDp);
        return p;
    }
}
