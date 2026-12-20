package com.magpie.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * 签到站自动执行：App 一启动就检查一遍，缺什么补什么；有失败 3 分钟后再试。
 *
 * <p>只在「自动」模式（Prefs.wbAuto）下运行。顺序按依赖来：
 * 签到 → 领/派旅行（含 Buddy 领养）→ 开盲盒 → 抽奖。
 * 每项结果写进 {@link WbLog}，供「任务积分明细」查看。
 */
final class WbAuto {

    /** 第一次重试延迟。 */
    private static final long RETRY_MS = 3 * 60 * 1000L;
    /** 最多重试次数（不含首次）。 */
    private static final int MAX_RETRY = 3;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static int retryCount = 0;
    private static boolean running = false;

    private WbAuto() {
    }

    /** 今天（yyyyMMdd，本地时区）—— 和 WbLog 的 day 同一个格式。 */
    private static String today() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    /** 今天的自动任务已经全部成功过 → 今天不再发任何检查请求。 */
    private static boolean doneToday(Context ctx) {
        return today().equals(Prefs.wbAutoDay(ctx));
    }

    /** App 启动时调用。 */
    static void onLaunch(final Context ctx) {
        if (!Prefs.wbAuto(ctx) || doneToday(ctx)) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        Prefs.setWbLastRun(app, System.currentTimeMillis());
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!runOnce(app)) {
                    scheduleRetry(app);
                } else {
                    retryCount = 0;
                }
            }
        }, "wb-auto-launch").start();
    }

    /**
     * 从后台回到前台时调用。
     *
     * <p>手机上 App 常驻后台，不一定会重新走 onCreate；只靠启动那一次的话，
     * 隔天回前台就什么都不做了。这里在「自动」模式下补一次，但 30 分钟内不重复。
     */
    static void onResume(final Context ctx) {
        if (!Prefs.wbAuto(ctx) || doneToday(ctx)) {
            return;
        }
        long last = Prefs.wbLastRun(ctx);
        if (System.currentTimeMillis() - last < 30 * 60 * 1000L) {
            return;
        }
        Prefs.setWbLastRun(ctx, System.currentTimeMillis());
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!runOnce(app)) {
                    scheduleRetry(app);
                }
            }
        }, "wb-auto-resume").start();
    }

    private static void scheduleRetry(final Context ctx) {
        if (retryCount >= MAX_RETRY) {
            AppTrace.add("wb", "自动执行已重试 " + MAX_RETRY + " 次，放弃本轮");
            return;
        }
        retryCount++;
        AppTrace.add("wb", "自动执行有失败，3 分钟后第 " + retryCount + " 次重试");
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        if (!runOnce(ctx)) {
                            scheduleRetry(ctx);
                        } else {
                            retryCount = 0;
                        }
                    }
                }, "wb-auto-retry").start();
            }
        }, RETRY_MS);
    }

    /**
     * 跑一轮。
     *
     * @return true 表示所有「该做的」都成功，不需要重试
     */
    static boolean runOnce(Context ctx) {
        synchronized (WbAuto.class) {
            if (running) {
                return true;
            }
            running = true;
        }
        try {
            // 自动任务永远跑「全部账号」，不受界面上当前选中的单账号影响。
            // （用户停在某个账号详情页时，自动任务也必须把所有账号都做一遍）
            if (doneToday(ctx)) {
                return true;     // 今天已全部成功：不再发任何检查请求
            }
            List<String> keys = WbApi.accountKeys(ctx);
            if (keys.isEmpty()) {
                return true;
            }
            // 新加的账号当天不自动跑：第一次见到的账号记下日期，当天跳过
            java.util.Set<String> skipNew = newAccountsToday(ctx, keys);
            boolean allOk = true;
            // 用户在「自动签到跑哪些？」里勾的项；没勾的一律跳过
            java.util.Set<String> tasks = Prefs.wbAutoTasks(ctx);
            for (String k : keys) {
                if (skipNew.contains(k)) {
                    AppTrace.add("wb", "新账号当天不自动跑 " + WbApi.nameFor(ctx, k));
                    continue;
                }
                String name = WbApi.nameFor(ctx, k);
                try {
                    // 今天已经成功过的任务不再重复请求，避免无意义的接口调用
                    // （用户的担心是对的：没次数还硬试会堆出大量失败请求）
                    boolean signedDone = WbLog.doneToday(ctx, name, "每日签到");
                    boolean boxDone = WbLog.doneToday(ctx, name, "开启能量盲盒");
                    boolean drawDone = WbLog.doneToday(ctx, name, "限时抽奖");
                    boolean travelDone = WbLog.doneToday(ctx, name, "派遣猫猫旅行");
                    if (tasks.contains("签到") && !signedDone
                            && !WbLog.exhaustedToday(ctx, name, "每日签到")) {
                        JSONObject sign = WbApi.postFor(ctx, k,
                                "/v2/billing/meter/checkin-activity-status", new JSONObject());
                        boolean signed = "true".equals(WbApi.pick(sign, "data", "today_checked_in"));
                        if (!signed) {
                            JSONObject r = WbApi.postFor(ctx, k,
                                    "/v2/billing/meter/daily-checkin", new JSONObject());
                            boolean good = r != null && r.optInt("code", -1) == 0;
                            int rw = good ? num(WbApi.pick(r, "data", "credit")) : 0;
                            WbLog.add(ctx, name, "每日签到", good, rw);
                            if (!good) {
                                allOk = false;
                            }
                        }
                    }

                    // 自动对话：活跃热力图靠它计分，Buddy 领养的前置也是它。
                    // 必须排在旅行之前 —— 没聊过的话 buddy/first 会被服务端拒。
                    boolean chatDone = WbLog.doneToday(ctx, name, "自动对话");
                    // 「自动对话」还要图2 那个单独开关（默认关）：没开就不跑。
                    if (tasks.contains("对话") && Prefs.wbAutoChat(ctx) && !chatDone
                            && !WbLog.exhaustedToday(ctx, name, "自动对话")) {
                        String txt = WbApi.chat(ctx, k, "你好");
                        boolean good = txt != null && !txt.isEmpty();
                        WbLog.add(ctx, name, "自动对话", good, 0);
                        if (!good) {
                            allOk = false;
                        }
                        AppTrace.add("wb", "auto 对话 " + name
                                + (good ? " 成功" : " 失败"));
                    }

                    // 旅行：整块受勾选控制（领取和派遣都算「旅行」这一项）
                    boolean travelBlocked = WbLog.exhaustedToday(ctx, name, "领取旅行礼物")
                            && WbLog.exhaustedToday(ctx, name, "派遣猫猫旅行");
                    boolean travelBothDone = WbLog.doneToday(ctx, name, "领取旅行礼物")
                            && WbLog.doneToday(ctx, name, "派遣猫猫旅行");
                    if (tasks.contains("旅行") && !travelBlocked && !travelBothDone) {
                    JSONObject travel = WbApi.getFor(ctx, k,
                            "/v2/activity/growth/buddy/travel/status");
                    String st = WbApi.pick(travel, "data", "state");
                    if ("arrived".equals(st)) {
                        JSONObject b = new JSONObject();
                        b.put("record_id", WbApi.pick(travel, "data", "record_id"));
                        JSONObject r = WbApi.postFor(ctx, k,
                                "/v2/activity/growth/buddy/travel/claim", b);
                        boolean good = r != null && r.optInt("code", -1) == 0;
                        int rw = good ? num(WbApi.pick(r, "data", "reward_credit")) : 0;
                        WbLog.add(ctx, name, "领取旅行礼物", good, rw);
                        if (!good) {
                            allOk = false;
                        }
                    } else if ("idle".equals(st) && !travelDone
                            && !"true".equals(WbApi.pick(travel, "data", "daily_limit_reached"))) {
                        String bud = ensureBuddy(ctx, k);
                        if (bud.isEmpty()) {
                            JSONObject cfg = WbApi.getFor(ctx, k,
                                    "/v2/activity/growth/buddy/travel/config");
                            int locId = 0;
                            try {
                                JSONArray a = cfg.optJSONObject("data")
                                        .optJSONArray("locations");
                                if (a != null && a.length() > 0) {
                                    locId = a.getJSONObject(0).optInt("id", 0);
                                }
                            } catch (Throwable ignored) {
                            }
                            if (locId > 0) {
                                JSONObject b = new JSONObject();
                                b.put("location_id", locId);
                                JSONObject r = WbApi.postFor(ctx, k,
                                        "/v2/activity/growth/buddy/travel/depart", b);
                                boolean good = r != null && r.optInt("code", -1) == 0;
                                WbLog.add(ctx, name, "派遣猫猫旅行", good, 0);
                                if (!good) {
                                    allOk = false;
                                }
                            }
                        }
                    }
                    }

                    if (tasks.contains("盲盒") && !boxDone
                            && !WbLog.exhaustedToday(ctx, name, "开启能量盲盒")) {
                        JSONObject quota = WbApi.getFor(ctx, k,
                                "/v2/activity/growth/buddy/quota");
                        String aff = WbApi.pick(quota, "data", "affordable");
                        if (!aff.isEmpty() && !"0".equals(aff)) {
                            JSONObject b = new JSONObject();
                            b.put("count", 1);
                            JSONObject r = WbApi.postFor(ctx, k,
                                    "/v2/activity/growth/buddy/open", b);
                            boolean good = r != null && r.optInt("code", -1) == 0;
                            WbLog.add(ctx, name, "开启能量盲盒", good, 0);
                            if (!good) {
                                allOk = false;
                            }
                        }
                    }

                    // 连登兑换：把够档的活跃连签换成抽奖次数。放在抽奖前面，
                    // 这样换来的次数当轮就能用掉。
                    if (tasks.contains("连登") && !WbLog.doneToday(ctx, name, "连登兑换")
                            && !WbLog.exhaustedToday(ctx, name, "连登兑换")) {
                        JSONObject st = WbApi.getFor(ctx, k, "/v2/activity/growth/streak");
                        String tier = WbCenter.redeemableTier(st);
                        if (!tier.isEmpty()) {
                            JSONObject b = new JSONObject();
                            b.put("tier", tier);
                            b.put("client_token", "redeem-" + tier + "-"
                                    + java.util.UUID.randomUUID());
                            JSONObject r = WbApi.postFor(ctx, k,
                                    "/v2/activity/growth/redeem", b);
                            boolean good = r != null && r.optInt("code", -1) == 0;
                            WbLog.add(ctx, name, "连登兑换", good, 0);
                            if (!good) {
                                allOk = false;
                            }
                        }
                    }

                    if (tasks.contains("抽奖") && !drawDone
                            && !WbLog.exhaustedToday(ctx, name, "限时抽奖")) {
                        JSONObject lot = WbApi.getFor(ctx, k,
                                "/v2/activity/growth/lottery/chances");
                        String lb = WbApi.pick(lot, "data", "balance");
                        if (!lb.isEmpty() && !"0".equals(lb)) {
                            JSONObject b = new JSONObject();
                            b.put("client_token", "draw-" + java.util.UUID.randomUUID());
                            JSONObject r = WbApi.postFor(ctx, k,
                                    "/v2/activity/growth/lottery/draw", b);
                            boolean good = r != null && r.optInt("code", -1) == 0;
                            WbLog.add(ctx, name, "限时抽奖", good, 0);
                            if (!good) {
                                allOk = false;
                            }
                        }
                    }
                } catch (Throwable t) {
                    allOk = false;
                    AppTrace.add("wb", "auto " + name + " " + t.getClass().getSimpleName());
                }
            }
            if (allOk) {
                // 全部成功 → 今天不再查询（onLaunch/onResume/进页面都会提前 return）
                Prefs.setWbAutoDay(ctx, today());
            }
            AppTrace.add("wb", "自动执行一轮结束 allOk=" + allOk);
            return allOk;
        } finally {
            synchronized (WbAuto.class) {
                running = false;
            }
        }
    }

    /**
     * 新加的账号当天不自动执行自动任务。
     *
     * <p>第一次见到的账号（不在「首次见面日」表里）：记下今天的日期，当天跳过；
     * 明天起恢复正常。首次启用本功能时把当前所有账号当作老账号登记（升级当天不跳）。
     */
    private static java.util.Set<String> newAccountsToday(Context ctx, java.util.List<String> keys) {
        java.util.Set<String> skip = new java.util.HashSet<>();
        String raw = Prefs.wbAutoFirstSeen(ctx);
        String t = today();
        if (raw == null || raw.isEmpty()) {
            // 首次启用：把现有账号都当老账号（日期留空），不跳
            try {
                org.json.JSONObject base = new org.json.JSONObject();
                for (String k : keys) {
                    base.put(k, "");
                }
                Prefs.setWbAutoFirstSeen(ctx, base.toString());
            } catch (Throwable ignored) {
            }
            return skip;
        }
        try {
            org.json.JSONObject seen = new org.json.JSONObject(raw);
            boolean changed = false;
            for (String k : keys) {
                if (!seen.has(k)) {
                    seen.put(k, t);      // 第一次见到 = 新账号
                    changed = true;
                }
                if (t.equals(seen.optString(k, ""))) {
                    skip.add(k);
                }
            }
            if (changed) {
                Prefs.setWbAutoFirstSeen(ctx, seen.toString());
            }
        } catch (Throwable ignored) {
        }
        return skip;
    }

    /** 没 Buddy 就先领养（agreement → first → 轮询 has_buddy）。 */
    private static String ensureBuddy(Context ctx, String key) {
        try {
            JSONObject vis = WbApi.getFor(ctx, key, "/v2/activity/growth/buddy/visible");
            if ("true".equals(WbApi.pick(vis, "data", "has_buddy"))) {
                return "";
            }
            JSONObject ag = new JSONObject();
            ag.put("agree", true);
            WbApi.postFor(ctx, key, "/v2/activity/growth/buddy/agreement", ag);
            Thread.sleep(600);
            JSONObject r = WbApi.postFor(ctx, key, "/v2/activity/growth/buddy/first",
                    new JSONObject());
            if (r != null && r.optInt("code", -1) == 0) {
                for (int i = 0; i < 4; i++) {
                    Thread.sleep(1500);
                    JSONObject v2 = WbApi.getFor(ctx, key,
                            "/v2/activity/growth/buddy/visible");
                    if ("true".equals(WbApi.pick(v2, "data", "has_buddy"))) {
                        return "";
                    }
                }
            }
            return "无 Buddy";
        } catch (Throwable t) {
            return t.getClass().getSimpleName();
        }
    }

    private static int num(String v) {
        try {
            return (int) Double.parseDouble(v);
        } catch (Throwable t) {
            return 0;
        }
    }
}
