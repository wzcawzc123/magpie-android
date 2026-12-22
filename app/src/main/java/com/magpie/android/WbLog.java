package com.magpie.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 签到站的任务执行记录（本地，按天）。
 *
 * <p>记录「哪个账号、什么时候、做了什么任务、成功没有、拿到多少奖励」，
 * 用于「任务积分明细」页。只保留最近 3 天，避免无限增长。
 */
final class WbLog {

    private static final int KEEP_DAYS = 3;

    static final class Item {
        String account, task, time;
        boolean ok;
        int reward;
    }

    private WbLog() {
    }

    private static String key() {
        return "day";
    }

    /** 手动与自动任务会并发写同一份记录：整段读改写必须串行，否则后写覆盖先写。 */
    private static final Object LOCK = new Object();

    static void add(Context ctx, String account, String task, boolean ok, int reward) {
        synchronized (LOCK) {
        try {
            JSONArray old = read(ctx);
            JSONObject o = new JSONObject();
            o.put("day", today());
            o.put("ts", System.currentTimeMillis());
            o.put("account", account == null ? "" : account);
            o.put("task", task == null ? "" : task);
            o.put("ok", ok);
            o.put("reward", reward);
            JSONArray arr = new JSONArray();
            arr.put(o);
            java.util.Set<String> keep = recentDays();
            for (int i = 0; i < old.length() && arr.length() < 400; i++) {
                JSONObject it = old.optJSONObject(i);
                if (it == null || !keep.contains(it.optString("day", ""))) {
                    continue;      // 早于「今天 - 2 天」的直接丢掉，不留死数据
                }
                arr.put(it);
            }
            Prefs.setWbLog(ctx, arr.toString());
        } catch (Throwable ignored) {
        }
        }
    }

    /**
     * 「今天」「昨天」「前天」三个 day 值，用来过滤记录。
     *
     * <p>格式必须和 {@link #today()} 完全一致（yyyyMMdd，没有横线）——
     * 用错格式会把所有历史记录都判成过期，直接清空。
     */
    private static java.util.Set<String> recentDays() {
        java.util.Set<String> out = new java.util.HashSet<>();
        java.text.SimpleDateFormat f =
                new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US);
        for (int i = 0; i < KEEP_DAYS; i++) {
            out.add(f.format(new java.util.Date(
                    System.currentTimeMillis() - i * 24L * 3600 * 1000)));
        }
        out.add(today());   // 兜底：时钟跨天抖动时今天这条不能被丢
        return out;
    }

    static List<Item> today(Context ctx) {
        List<Item> out = new ArrayList<Item>();
        String d = today();
        JSONArray arr = read(ctx);
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.getDefault());
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (!d.equals(o.optString("day", ""))) {
                    continue;
                }
                Item it = new Item();
                it.account = o.optString("account", "");
                it.task = o.optString("task", "");
                it.ok = o.optBoolean("ok", false);
                it.reward = o.optInt("reward", 0);
                it.time = f.format(new Date(o.optLong("ts", 0)));
                out.add(it);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 今天是否已经成功做过某个任务（用于自动模式判重）。 */
    static boolean doneToday(Context ctx, String account, String task) {
        String d = today();
        JSONArray arr = read(ctx);
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (d.equals(o.optString("day", ""))
                        && account.equals(o.optString("account", ""))
                        && task.equals(o.optString("task", ""))
                        && o.optBoolean("ok", false)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** 今天某个「账号+任务」失败过几次（ok=false 的记录条数）。 */
    static int failCountToday(Context ctx, String account, String task) {
        String d = today();
        JSONArray arr = read(ctx);
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (d.equals(o.optString("day", ""))
                        && account.equals(o.optString("account", ""))
                        && task.equals(o.optString("task", ""))
                        && !o.optBoolean("ok", false)) {
                    n++;
                }
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    /** 今天这个「账号+任务」已经失败满 2 次（且没成功）→ 今日不再执行、不再请求。 */
    static boolean exhaustedToday(Context ctx, String account, String task) {
        return !doneToday(ctx, account, task) && failCountToday(ctx, account, task) >= 2;
    }

    /** 今天有「还可以再试」的失败记录的账号名（去重；失败已满 2 次的不算）。 */
    static java.util.Set<String> retryableFailedAccountsToday(Context ctx) {
        java.util.Set<String> out = new java.util.HashSet<>();
        String d = today();
        JSONArray arr = read(ctx);
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (!d.equals(o.optString("day", "")) || o.optBoolean("ok", false)) {
                    continue;
                }
                String acct = o.optString("account", "");
                String task = o.optString("task", "");
                if (acct.isEmpty() || task.isEmpty()) {
                    continue;
                }
                if (!doneToday(ctx, acct, task) && failCountToday(ctx, acct, task) < 2) {
                    out.add(acct);
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 今天「还可以再试」的失败项列表：每项 {account, task}（去重，失败已满 2 次的不算）。 */
    static java.util.List<String[]> retryableFailuresToday(Context ctx) {
        java.util.List<String[]> out = new java.util.ArrayList<String[]>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        String d = today();
        JSONArray arr = read(ctx);
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (!d.equals(o.optString("day", "")) || o.optBoolean("ok", false)) {
                    continue;
                }
                String acct = o.optString("account", "");
                String task = o.optString("task", "");
                if (acct.isEmpty() || task.isEmpty()) {
                    continue;
                }
                if (doneToday(ctx, acct, task) || failCountToday(ctx, acct, task) >= 2) {
                    continue;
                }
                String k = acct + "\n" + task;
                if (seen.add(k)) {
                    out.add(new String[]{acct, task});
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 今天是否有失败已到上限的记录（有的话：今天不再请求）。 */
    static boolean hasExhaustedToday(Context ctx) {
        String d = today();
        JSONArray arr = read(ctx);
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                if (!d.equals(o.optString("day", "")) || o.optBoolean("ok", false)) {
                    continue;
                }
                String acct = o.optString("account", "");
                String task = o.optString("task", "");
                if (!acct.isEmpty() && !task.isEmpty() && exhaustedToday(ctx, acct, task)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static JSONArray read(Context ctx) {
        try {
            String s = Prefs.wbLog(ctx);
            if (s == null || s.isEmpty()) {
                return new JSONArray();
            }
            return new JSONArray(s);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private static String today() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }
}
