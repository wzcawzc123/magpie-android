package com.magpie.android;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;

import java.util.Iterator;
import java.util.List;

/**
 * WorkBuddy 登录保活：在 token 快到期前主动续期。
 *
 * <p><b>为什么壳里要做这件事</b>：magpie 在插件宿主重启后会做一次登录检查，
 * 那条路径<b>不先尝试 refresh</b>，直接拿旧 access token 去试，一遇 401 就标
 * {@code lapsed}（用户实测：12:57 宿主重启 → 12:58 两个账号被判掉登录）。
 * 插件自己的续期是「请求前」触发，赶不上这次检查。
 * 上游有同类 issue（yetone/magpie#8763、#8468），都还没修。
 *
 * <p>壳和 magpie 是同一个 App，{@code plugin-auth.json} 就在自己的私有目录里，
 * 所以不需要 root，也不用外部脚本——启动时顺手检查一下即可。
 *
 * <p><b>保守原则</b>：只在「剩余不足 {@link #MIN_LEFT_MS}」时刷新；
 * 任一账号刷新失败就整体不写；写回用临时文件 + rename 保证原子性。
 */
final class WbKeepalive {

    /** access token 剩这么多天以上就不动它（WorkBuddy 的 access 寿命 28 天）。 */
    private static final long MIN_LEFT_MS = 20L * 24 * 3600 * 1000;

    /** 两次检查的最小间隔，避免每次回到前台都跑一遍。 */
    private static final long CHECK_INTERVAL_MS = 6L * 3600 * 1000;

    private static final String SP = "wb_keepalive";
    private static final String KEY_LAST = "lastCheckAt";
    /** 调试用：覆盖 20 天阈值（天），0 或不存在时用默认值。 */
    private static final String KEY_FORCE_DAYS = "forceDays";

    private WbKeepalive() {
    }

    /** 启动/回前台时调用；内部自己判断要不要真跑，不阻塞调用方。 */
    static void maybeRun(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final SharedPreferences sp = app.getSharedPreferences(SP, Context.MODE_PRIVATE);
        long last = sp.getLong(KEY_LAST, 0L);
        if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) {
            return;
        }
        sp.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    doRun(app);
                } catch (Throwable t) {
                    AppTrace.add("wb", "保活失败 " + t.getClass().getSimpleName());
                }
            }
        }, "wb-keepalive").start();
    }

    private static void doRun(Context ctx) {
        JSONObject all = WbApi.allAuth(ctx);
        if (all == null) {
            log(ctx, "读不到 plugin-auth.json");
            return;
        }
        List<String> keys = WbApi.accountKeys(ctx);
        if (keys.isEmpty()) {
            log(ctx, "没有 WorkBuddy 账号");
            return;
        }
        // 阈值：默认 20 天；调试时可在 SharedPreferences 里设 forceDays 覆盖
        int forceDays = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
                .getInt(KEY_FORCE_DAYS, 0);
        long minLeft = forceDays > 0
                ? forceDays * 24L * 3600 * 1000 : MIN_LEFT_MS;
        log(ctx, "开始检查，账号 " + keys.size() + " 个，阈值 "
                + (minLeft / 86400000L) + " 天");
        long now = System.currentTimeMillis();
        // 本次真正续期成功的账号。失败的不再连累其他账号：
        // 前面的账号已经被服务端发过新 refresh（旧的作废），不写回就必掉登录。
        // 重读文件后只覆盖这些 key，避免用开头那份旧快照盖掉内核刚写入的内容。
        java.util.LinkedHashSet<String> done = new java.util.LinkedHashSet<>();
        for (String key : keys) {
            JSONObject a = all.optJSONObject(key);
            if (a == null) {
                continue;
            }
            // 只处理浏览器登录（oauth）且带 refresh 的
            if (!"oauth".equals(a.optString("type", ""))) {
                continue;
            }
            if (a.optString("refresh", "").isEmpty()) {
                continue;
            }
            long left = a.optLong("expires", 0L) - now;
            if (left <= 0) {
                log(ctx, "  " + key + "：已过期（剩 "
                        + (left / 86400000L) + " 天），需重新登录");
                continue;
            }
            if (left >= minLeft) {
                log(ctx, "  " + key + "：还剩 " + (left / 86400000L) + " 天，跳过");
                continue;
            }
            log(ctx, "  " + key + "：剩 " + (left / 86400000L) + " 天，开始刷新");
            JSONObject got = WbApi.refreshTokens(ctx, key);
            if (got == null || got.optString("accessToken", "").isEmpty()) {
                // 只记录并跳过：这条 refresh 可能已被消耗，但别的账号没受影响，
                // 不能因为一个账号失败就让全部账号一起掉登录。
                log(ctx, "  " + key + "：刷新失败，跳过（其它账号继续）");
                continue;
            }
            apply(a, got, now);
            done.add(key);
        }
        if (done.isEmpty()) {
            return;
        }
        // 重读文件再合并：续期这几秒里内核可能自己写过 plugin-auth.json，
        // 直接写开头那份快照等于把那几笔改动擦掉。
        JSONObject latest = WbApi.allAuth(ctx);
        JSONObject target = latest != null ? latest : all;
        for (String k : done) {
            JSONObject mine = all.optJSONObject(k);
            if (mine != null) {
                try {
                    target.put(k, mine);
                } catch (org.json.JSONException ignored) {
                }
            }
        }
        if (!WbApi.saveAuth(ctx, target)) {
            log(ctx, "续期成功但写回失败（" + done.size() + " 个账号）");
            return;
        }
        log(ctx, "保活完成：已写回 " + done.size() + " 个账号");
        // ★ 关键：magpie 内核（Go + bun）是独立子进程，启动时把 auth 读进了内存，
        // 之后不会再看文件。只写文件它们仍用旧 token（旧 refresh 已被服务端消耗），
        // 下次要刷新时会 invalid_grant → 掉登录。
        // 所以写回后必须让网关重载：restart 只需 1~2 秒，用户无感。
        if (GatewayService.isAlive() || GatewayService.isReady()) {
            log(ctx, "重启网关让 magpie 重读新 token");
            GatewayService.restart(ctx);
        } else {
            log(ctx, "网关未运行，下次启动自然读到新 token");
        }
    }

    /**
     * 保活日志：同时进 AppTrace（内存，诊断面板能看）和
     * magpie 的日志文件（落盘，adb / root 能查）。
     */
    private static void log(Context ctx, String msg) {
        AppTrace.add("wb", msg);
        try {
            File dir = new File(GatewayService.dataDir(ctx), "");
            java.io.FileOutputStream o = new java.io.FileOutputStream(
                    new File(dir, "wb-keepalive.log"), true);
            try {
                String line = new java.text.SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                        .format(new java.util.Date()) + " " + msg + "\n";
                o.write(line.getBytes("UTF-8"));
            } finally {
                o.close();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 把 refresh 的返回值合并进一个 auth 条目（字段名对齐插件自己的 merge）。 */
    private static void apply(JSONObject a, JSONObject got, long now) {
        try {
            a.put("access", got.optString("accessToken", a.optString("access", "")));
            String rt = got.optString("refreshToken", "");
            if (!rt.isEmpty()) {
                a.put("refresh", rt);
            }
            String dom = got.optString("domain", "");
            if (!dom.isEmpty()) {
                a.put("domain", dom);
            }
            String tt = got.optString("tokenType", "");
            if (!tt.isEmpty()) {
                a.put("tokenType", tt);
            }
            long expIn = got.optLong("expiresIn", 0L);
            if (expIn > 0) {
                a.put("expires", now + expIn * 1000L);
            }
            long rExpIn = got.optLong("refreshExpiresIn", 0L);
            if (rExpIn > 0) {
                a.put("refreshExpiresAt", now + rExpIn * 1000L);
            }
        } catch (Throwable ignored) {
        }
    }
}
