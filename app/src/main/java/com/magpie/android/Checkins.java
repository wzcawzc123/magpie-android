package com.magpie.android;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * 签到：上游各家「每日签到」在壳里的入口。
 *
 * <p>上游没有总开关——每家供应商一个（WorkBuddy / Trae CN / MiniMax Code /
 * Qoder 四家内置 + 插件型若干），各走各的 API。这里把开关与手动签到
 * 收拢成一个模块，账号页与弹层共用。
 *
 * <p>API 对照（上游 v0.1.4738）：
 * <ul>
 *   <li>开关：POST /api/settings/&lt;vendor&gt;-checkin {on}；插件型
 *       POST /api/settings/plugin-checkin {provider, on}</li>
 *   <li>立即签：POST /api/usage/&lt;vendor&gt;-checkin；插件型
 *       POST /api/usage/plugin-checkin {provider}，返回 WorkBuddyCheckin[]</li>
 *   <li>今日状态：/api/state 的 workbuddyCheckins / traeCheckins /
 *       minimaxCheckins / qoderCheckins（outcome claimed|done=已签）与
 *       checkinPlugins[i].checkins</li>
 * </ul>
 *
 * <p>「今天」按北京时间算（上游的 Beijing day）：供应商的签到日以
 * Asia/Shanghai 为准，不跟手机时区走。
 */
final class Checkins {

    private static final String TAG = "MagpieCheckin";

    /** 内置四家的 API 名与 state 字段名。 */
    static final String[][] BUILTIN = {
            {"workbuddy", "workbuddyCheckins"},
            {"trae", "traeCheckins"},
            {"minimax", "minimaxCheckins"},
            {"qoder", "qoderCheckins"},
    };

    static final String[] VENDOR_TITLES = {
            "WorkBuddy", "Trae CN", "MiniMax Code", "Qoder",
    };

    private Checkins() {
    }

    /** 供应商 id（provider id 或 by）→ 它属于哪家签到（内置 vendor 名或 "plugin:<id>"）。 */
    static String vendorOf(String providerId) {
        String p = providerId == null ? "" : providerId.toLowerCase(Locale.US);
        // 内置四家 & 它们的变体 id（上游 PLUGIN_CHECKIN_INHERITS 同款映射）
        switch (p) {
            // 只有国内版 workbuddy 有签到。国际版 workbuddy-ai 在上游
            // /api/state → settings.pluginCheckins 里根本不出现，说明它没有
            // 签到能力；以前这里把两者并成同一个 vendor，导致国际版也冒出
            // 一个「签到」按钮，点了必然失败。
            case "workbuddy":
                return "workbuddy";
            case "workbuddy-ai":
                return "plugin:workbuddy-ai";
            case "trae":
            case "trae-cn":
                return "trae";
            case "minimax-code":
            case "minimax-code-global":
            case "minimax":
                return "minimax";
            case "qoder":
            case "qoder-cn":
                return "qoder";
            default:
                return "plugin:" + providerId;
        }
    }

    /** 内置 vendor 对应的插件层 provider id 列表（读有效值/写双层共用）。 */
    static String[] inheritedIdsOf(String vendor) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String[] m : INHERITED_PLUGIN_IDS) {
            if (m[0].equals(vendor)) {
                out.add(m[1]);
            }
        }
        return out.toArray(new String[0]);
    }

    /** 这家供应商有没有签到能力（内置四家，或插件层里出现过）。 */
    static boolean isCheckinVendor(JSONObject state, String providerId) {
        String vendor = vendorOf(providerId);
        if (builtinApi(vendor) != null) {
            return true;
        }
        JSONObject st = state.optJSONObject("settings");
        JSONObject pc = st == null ? null : st.optJSONObject("pluginCheckins");
        if (pc != null && pc.has(vendor.substring("plugin:".length()))) {
            return true;
        }
        JSONArray ps = state.optJSONArray("checkinPlugins");
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                JSONObject p = NativeData.at(ps, i);
                if (p != null && vendor.equals("plugin:" + NativeData.str(p, "id", ""))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 内置 vendor 的 API 名（workbuddy/trae/minimax/qoder → 同名；plugin 型返回 null）。 */
    static String builtinApi(String vendor) {
        for (String[] b : BUILTIN) {
            if (b[0].equals(vendor)) {
                return b[0];
            }
        }
        return null;
    }

    /** 北京时间今天，yyyy-MM-dd。 */
    static String todayBeijing() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    /**
     * 这家供应商今天的签到状态。
     *
     * @return "done"=已签（claimed/done），"due"=今天还没签，
     *         "none"=这家没有可签的账号，"off"=自动签到关着（仍可手动签）
     */
    static String statusOf(JSONObject state, String providerId) {
        String vendor = vendorOf(providerId);
        String api = builtinApi(vendor);
        String today = todayBeijing();
        try {
            JSONArray arr = null;
            if (api != null) {
                for (String[] b : BUILTIN) {
                    if (b[0].equals(api)) {
                        arr = state.optJSONArray(b[1]);
                    }
                }
            } else {
                JSONArray ps = state.optJSONArray("checkinPlugins");
                if (ps != null) {
                    String id = vendor.substring("plugin:".length());
                    for (int i = 0; i < ps.length(); i++) {
                        JSONObject pc = NativeData.at(ps, i);
                        if (pc != null && id.equals(NativeData.str(pc, "id", ""))) {
                            arr = pc.optJSONArray("checkins");
                            break;
                        }
                    }
                }
            }
            if (arr == null || arr.length() == 0) {
                // 没有记录：内置四家当作「今天还没签」，插件型才判 none
                return api != null ? "due" : "none";
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = NativeData.at(arr, i);
                if (c == null) {
                    continue;
                }
                String day = NativeData.str(c, "day", "");
                String outcome = NativeData.str(c, "outcome", "");
                boolean again = NativeData.flag(c, "again");
                // 口径统一到 notClaimed：captcha / own-app / ineligible 之类
                // 都不是「已签到」，以前只认 failed 会把它们当签完（01 #P2-9）
                if (today.equals(day) && !notClaimed(outcome) && !again) {
                    return "done";
                }
            }
            return "due";
        } catch (Exception e) {
            Log.w(TAG, "statusOf: " + e.getMessage());
            return "none";
        }
    }

    /** 立即签到这家。返回 null=成功（结果已写进 state），否则错误文案。 */
    static String checkinNow(Context ctx, String providerId, JSONObject[] stateOut) {
        String vendor = vendorOf(providerId);
        String api = builtinApi(vendor);
        String path;
        String body = null;
        if (api != null) {
            path = "/api/usage/" + api + "-checkin";
        } else {
            path = "/api/usage/plugin-checkin";
            try {
                body = new JSONObject().put("provider",
                        vendor.substring("plugin:".length())).toString();
            } catch (Exception e) {
                return e.getMessage();
            }
        }
        MagpieApi.Result r = MagpieApi.post(ctx, path, body, MagpieApi.WRITE_MS);
        if (!r.ok()) {
            return r.why();
        }
        // 200 不等于签到成功：插件型签到在响应体里**逐账号**回报。
        //
        // 关键坑：内核 `/api/usage/plugin-checkin` 返回的是**顶层 JSON 数组**
        // （[{"user":…,"outcome":"failed","msg":…}, …]），而 Result.json()
        // 只能解析对象 —— 数组解析出来是 null，于是 checkinFailure(null) 返回
        // 空串，UI 一律 toast「签到完成」。百度/讯飞明明 failed 却报成功就是这条。
        String fail;
        org.json.JSONArray arr = r.array();
        if (arr != null) {
            fail = checkinFailureArray(arr);
        } else {
            fail = checkinFailure(r.json());
        }
        if (!fail.isEmpty()) {
            return fail;
        }
        // 签完重读 state（今天状态变了）
        MagpieApi.Result s = MagpieApi.stateLast(ctx);
        if (s.ok() && s.json() != null) {
            stateOut[0] = s.json();
        }
        return null;
    }

    /**
     * 从签到响应里找出第一个失败原因；都成功返回空串。
     *
     * <p>兼容几种形状：直接是数组、{@code {"results":[...]}}、
     * 或单个对象里的 {@code ok:false} / {@code outcome:"failed"}。
     */
    /** 数组形状的签到结果（内核 plugin-checkin 就是这种）。 */
    static String checkinFailureArray(org.json.JSONArray arr) {
        return scanFailed(arr);
    }

    /**
     * 这个 outcome 是不是「没签成功」。
     *
     * <p>不能只认 failed：内核还会回报 captcha（要过验证码）、own-app（只能
     * 在官方 App 里签）、inactive / ineligible（这账号没有可签活动）、
     * need-session（缺网页会话）、expired（登录过期）。这些都不是「已签到」，
     * 但旧代码只把 failed 当失败，其余一律算成功 —— ZCode 那种 captcha 会
     * 被显示成「已签到」，用户以为签完了其实没有。
     */
    static boolean notClaimed(String outcome) {
        if (outcome == null) {
            return false;
        }
        String o = outcome.trim().toLowerCase(java.util.Locale.US);
        if (o.isEmpty()) {
            return false;
        }
        for (String bad : NOT_CLAIMED) {
            if (o.equals(bad)) {
                return true;
            }
        }
        return false;
    }

    private static final String[] NOT_CLAIMED = {
            "failed", "fail", "error", "captcha", "own-app", "ownapp", "inactive",
            "ineligible", "need-session", "needsession", "expired", "blocked",
            "unsupported", "no-plan", "noplan", "skipped", "pending"
    };

    static String checkinFailure(org.json.JSONObject o) {
        if (o == null) {
            return "";
        }
        if (o.has("ok") && !o.optBoolean("ok", true)) {
            String m = firstNonEmpty(o, "error", "msg", "message");
            return m.isEmpty() ? "签到失败（核心未说明原因）" : m;
        }
        org.json.JSONArray arr = o.optJSONArray("results");
        if (arr == null) {
            arr = o.optJSONArray("checkins");
        }
        if (arr == null) {
            arr = o.optJSONArray("items");
        }
        String bad = scanFailed(arr);
        if (!bad.isEmpty()) {
            return bad;
        }
        // 有些插件把单个结果直接放在顶层
        String single = failedReason(o);
        return single;
    }

    private static String scanFailed(org.json.JSONArray arr) {
        if (arr == null) {
            return "";
        }
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject it = arr.optJSONObject(i);
            if (it == null) {
                continue;
            }
            String why = failedReason(it);
            if (!why.isEmpty()) {
                String who = firstNonEmpty(it, "provider", "name", "id", "user");
                return who.isEmpty() ? why : (who + "：" + why);
            }
        }
        return "";
    }

    /** 单条结果是否失败（outcome/status/ok 三种口径都认）。 */
    private static String failedReason(org.json.JSONObject it) {
        if (it == null) {
            return "";
        }
        boolean failed = notClaimed(it.optString("outcome", ""));
        String status = it.optString("status", "");
        if (notClaimed(status)) {
            failed = true;
        }
        if (it.has("failed") && it.optBoolean("failed", false)) {
            failed = true;
        }
        if (it.has("ok") && !it.optBoolean("ok", true)) {
            failed = true;
        }
        if (!failed) {
            return "";
        }
        String m = firstNonEmpty(it, "error", "msg", "message", "reason", "detail");
        return m.isEmpty() ? "签到失败" : m;
    }

    private static String firstNonEmpty(org.json.JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return "";
    }

    /**
     * 读自动签到开关（内置四家 + 插件型），**有效值**。
     *
     * <p>对齐上游 {@code PluginCheckinOn} 的优先级：插件层的显式值
     * （settings.pluginCheckins["trae-cn"] 这类）**优先于**供应商级
     * （settings.traeCheckin）。网页 provider 详情里那两行是两个独立开关，
     * 用户关掉下面那行（插件层）时上面那行（供应商级）不变——壳如果只读
     * 供应商级，就会「网页关了壳没反应」。所以这里按有效值读。
     */
    static Map<String, Boolean> switches(JSONObject state) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        try {
            JSONObject st = state.optJSONObject("settings");
            JSONObject pc = st == null ? null : st.optJSONObject("pluginCheckins");
            for (String[] b : BUILTIN) {
                String key = b[0] + "Checkin";
                boolean on = st != null && st.optBoolean(key, false);
                // 插件层显式值优先（内置四家对应的插件 provider id）
                if (pc != null) {
                    String[] ids = inheritedIdsOf(b[0]);
                    for (String id : ids) {
                        if (pc.has(id)) {
                            on = pc.optBoolean(id, on);
                        }
                    }
                }
                out.put(b[0], on);
            }
            JSONArray ps = state.optJSONArray("checkinPlugins");
            if (ps != null) {
                for (int i = 0; i < ps.length(); i++) {
                    JSONObject p = NativeData.at(ps, i);
                    if (p == null) {
                        continue;
                    }
                    String id = NativeData.str(p, "id", "");
                    // 上游规则：显式 false 优先，其次 checkinPlugins.on，
                    // 都没有时内置四家的插件跟内置开关走
                    boolean on;
                    if (pc != null && pc.has(id)) {
                        on = pc.optBoolean(id, false);
                    } else {
                        on = p.optBoolean("on", false);
                    }
                    out.put("plugin:" + id, on);
                }
            }
            // 补：pluginCheckins 里有、但 checkinPlugins 数组里没出现过的。
            // 上游 PluginCheckins() 会跳过「没声明 auth.checkin」和「正在移动
            // （插件更新中）」的 provider，那些插件就不在数组里。可是用户在
            // 网页里明明把它的开关打开了——不补这一段，壳就只能显示成关。
            if (pc != null) {
                java.util.Iterator<String> it = pc.keys();
                while (it.hasNext()) {
                    String id = it.next();
                    String key = "plugin:" + id;
                    if (!out.containsKey(key)) {
                        out.put(key, pc.optBoolean(id, false));
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "switches: " + e.getMessage());
        }
        return out;
    }

    /**
     * 内置 vendor → 它在网页「供应商设置」里的插件层 id（上游
     * PLUGIN_CHECKIN_INHERITS 的反向：那些行的开关就是 pluginCheckins[id]）。
     *
     * <p>为什么要有这张表：Trae CN 这类供应商有**两层**开关——供应商级
     * （settings.traeCheckin）和插件层（settings.pluginCheckins["trae-cn"]）。
     * 上游的继承规则是「插件层没显式设置时跟供应商层」，网页 UI 里两层是
     * 两行独立开关。壳只写供应商级的话，网页里那行（如果用户曾碰过它，
     * 显式值优先）看起来完全没反应——就是爸爸碰到的「双向都不同步」。
     * 所以壳切内置四家的开关时**两层一起写**，保证任何一处看都一致。
     */
    private static final String[][] INHERITED_PLUGIN_IDS = {
            {"workbuddy", "workbuddy"},
            {"trae", "trae-cn"},
            {"minimax", "minimax-code"},
            {"minimax", "minimax-code-global"},
            {"qoder", "qoder"},
            {"qoder", "qoder-cn"},
    };

    /**
     * 这家有多少个账号被单独关掉了（settings.checkinOff 里 "vendor|account"）。
     *
     * <p>网页里每个账号自己还有一行「每日自动签到」开关，关掉就写进
     * checkinOff。壳的弹窗原来只显示供应商级开关，账号级关掉了完全看不出来。
     */
    static int offAccountCount(JSONObject state, String vendor) {
        return offAccountCount(state, vendor, null);
    }

    /**
     * 这家有多少个**当前真实存在**的账号被单独关掉了。
     *
     * <p>settings.checkinOff 是历史累积的数组，删掉的账号留下的记录**不会
     * 自动清理**。所以不能只按 vendor 前缀数条数——那会把早就删掉的账号
     * 也算成「已关闭」（WorkBuddy 一度报「10 个账号已单独关闭」，实际只有
     * 2 个账号且都开着）。正确做法是拿 quotas 里每个账号的 checkinKey
     * （形如 {@code workbuddy|workbuddy#gms2eq}）去和 checkinOff 求交集。
     *
     * @param list 这家供应商的 quota 条目；为 null 时退回按前缀计数
     */
    static int offAccountCount(JSONObject state, String vendor,
                               java.util.List<org.json.JSONObject> list) {
        try {
            JSONObject st = state.optJSONObject("settings");
            JSONArray off = st == null ? null : st.optJSONArray("checkinOff");
            if (off == null || off.length() == 0) {
                return 0;
            }
            java.util.Set<String> offSet = new java.util.HashSet<String>();
            for (int i = 0; i < off.length(); i++) {
                String k = off.optString(i, "");
                if (!k.isEmpty()) {
                    offSet.add(k);
                }
            }
            // 有真实账号清单：只数交集（口径最准，忽略已删账号的残留记录）
            if (list != null && !list.isEmpty()) {
                int n = 0;
                for (org.json.JSONObject q : list) {
                    String key = NativeData.str(q, "checkinKey", "");
                    if (!key.isEmpty() && offSet.contains(key)) {
                        n++;
                    }
                }
                return n;
            }
            // 没有清单：退回按前缀计数（旧行为，可能含残留）
            java.util.Set<String> pre = diskPrefixes(vendor);
            int n = 0;
            for (String k : offSet) {
                int bar = k.indexOf('|');
                if (bar > 0 && pre.contains(k.substring(0, bar))) {
                    n++;
                }
            }
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 设自动签到开关。返回 null=成功。内置四家会两层（供应商级+插件层）一起写。 */
    static String setSwitch(Context ctx, String vendor, boolean on, JSONObject[] stateOut) {
        try {
            String err = null;
            if (vendor.startsWith("plugin:")) {
                err = postCheckinSwitch(ctx, "/api/settings/plugin-checkin",
                        new JSONObject()
                                .put("provider", vendor.substring("plugin:".length()))
                                .put("on", on).toString());
            } else {
                // 供应商级
                err = postCheckinSwitch(ctx, "/api/settings/" + vendor + "-checkin",
                        new JSONObject().put("on", on).toString());
                if (err == null) {
                    // 插件层一起写（存在与否都写：上游只存 map，不校验 provider）
                    for (String[] m : INHERITED_PLUGIN_IDS) {
                        if (m[0].equals(vendor)) {
                            String e2 = postCheckinSwitch(ctx, "/api/settings/plugin-checkin",
                                    new JSONObject().put("provider", m[1])
                                            .put("on", on).toString());
                            if (err == null && e2 != null) {
                                err = e2;
                            }
                        }
                    }
                }
            }
            if (err != null) {
                return err;
            }
            // 以 /api/state?last=1 为准重读
            MagpieApi.Result s = MagpieApi.stateLast(ctx);
            if (s.ok() && s.json() != null) {
                stateOut[0] = s.json();
            }
            return null;
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    private static String postCheckinSwitch(Context ctx, String path, String body) {
        MagpieApi.Result r = MagpieApi.post(ctx, path, body, MagpieApi.WRITE_MS);
        return r.ok() ? null : r.why();
    }

    /**
     * 这家有没有能签的账号。
     *
     * <p>判定顺序：① checkinAccounts 里有它的账号（正常情况）→ 有；
     * ② 内置四家（WorkBuddy/Trae/MiniMax/Qoder）即使账号清单读空也算有
     * ——上游 checkinAccounts 要求账号已登录且供应商在线，读空时不该让
     * 整个签到按钮消失（爸爸 2026-11-24 实测：checkinAccounts 为空，
     * 卡片上就什么按钮都没有了）。
     */
    static boolean hasAccounts(JSONObject state, String providerId) {
        return hasAccounts(state, providerId, null);
    }

    /**
     * 带落盘记录的版本：插件型（dumate / loomy 这些）在 state 里没有
     * checkinAccounts 记录，但 plugin-checkin.json 里有它们的签到记录，
     * 说明确实能签 —— 这时也该给签到按钮。
     */
    static boolean hasAccounts(JSONObject state, String providerId, org.json.JSONObject diskRecs) {
        String vendor = vendorOf(providerId);
        JSONArray arr = state.optJSONArray("checkinAccounts");
        if (arr == null) {
            // checkinAccounts 读空/缺失时，内置四家照样算有账号，别让签到按钮消失
            return builtinApi(vendor) != null;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = NativeData.at(arr, i);
            if (a == null) {
                continue;
            }
            String by = NativeData.str(a, "by", "");
            // 上游 WorkBuddy 的 by 是空字符串（checkiner.by 注释："" for WorkBuddy），
            // 其余各家才是 workbuddy 之外的名字；两种都认
            if ("workbuddy".equals(vendor)) {
                if (by.isEmpty() || "workbuddy".equals(by)) {
                    return true;
                }
            } else if (vendor.equals(by)) {
                return true;
            }
        }
        // 清单读空时的兜底：内置四家照样给签到按钮
        if (builtinApi(vendor) != null) {
            return true;
        }
        // 插件型：落盘里有这家的记录 → 它确实有可签账号
        return diskHasVendor(diskRecs, vendor);
    }

    /** 落盘记录里有没有这家 vendor 的任意一条。 */
    private static boolean diskHasVendor(org.json.JSONObject recs, String vendor) {
        if (recs == null) {
            return false;
        }
        try {
            java.util.Set<String> pre = diskPrefixes(vendor);
            java.util.Iterator<String> it = recs.keys();
            while (it.hasNext()) {
                String k = it.next();
                int bar = k.indexOf('|');
                if (bar > 0 && pre.contains(k.substring(0, bar))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ---------- 从内核落盘的 plugin-checkin.json 判断（state 里没有签到记录数组） ----------

    /** 读 data/plugin-checkin.json，key = "vendor|account"。读不到返回 null。 */
    static org.json.JSONObject diskRecords(Context ctx) {
        try {
            java.io.File f = new java.io.File(GatewayService.dataDir(ctx), "plugin-checkin.json");
            if (!f.isFile()) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            } finally {
                r.close();
            }
            return new org.json.JSONObject(sb.toString());
        } catch (Throwable t) {
            return null;
        }
    }

    /** provider 可能对应的文件前缀（Trae 落盘用的是 trae-cn）。 */
    static java.util.Set<String> diskPrefixes(String providerId) {
        java.util.Set<String> pre = new java.util.HashSet<String>();
        String vendor = vendorOf(providerId);
        pre.add(vendor);
        if (vendor.startsWith("plugin:")) {
            pre.add(vendor.substring(7));
        }
        if ("trae".equals(vendor)) {
            pre.add("trae-cn");
        }
        // 只有国内版 workbuddy 需要兼容 workbuddy-ai 前缀：历史上它俩
        // 曾被当成同一家，落盘文件可能混用。国际版自己就是 plugin:workbuddy-ai，
        // 上面那句已经加过了，这里不要重复。
        pre.add(providerId);
        return pre;
    }

    /** 今天签没签：done / due / none；recs 为 null 时返回 null（无法判断）。 */
    static String diskStatus(org.json.JSONObject recs, String providerId) {
        if (recs == null) {
            return null;
        }
        try {
            String today = todayBeijing();
            java.util.Set<String> pre = diskPrefixes(providerId);
            boolean any = false;
            boolean done = false;
            java.util.Iterator<String> it = recs.keys();
            while (it.hasNext()) {
                String k = it.next();
                int bar = k.indexOf('|');
                if (bar <= 0 || !pre.contains(k.substring(0, bar))) {
                    continue;
                }
                org.json.JSONObject r = recs.optJSONObject(k);
                if (r == null) {
                    continue;
                }
                any = true;
                String day = NativeData.str(r, "day", "");
                String outcome = NativeData.str(r, "outcome", "");
                if (today.equals(day) && !notClaimed(outcome)) {
                    done = true;
                    break;
                }
            }
            if (done) {
                return "done";
            }
            return any ? "due" : "none";
        } catch (Throwable t) {
            return null;
        }
    }

    /** 今天这一签的时间（磁盘记录里取）。 */
    static String diskAt(org.json.JSONObject recs, String providerId) {
        if (recs == null) {
            return null;
        }
        try {
            String today = todayBeijing();
            java.util.Set<String> pre = diskPrefixes(providerId);
            java.util.Iterator<String> it = recs.keys();
            while (it.hasNext()) {
                String k = it.next();
                int bar = k.indexOf('|');
                if (bar <= 0 || !pre.contains(k.substring(0, bar))) {
                    continue;
                }
                org.json.JSONObject r = recs.optJSONObject(k);
                if (r == null) {
                    continue;
                }
                if (today.equals(NativeData.str(r, "day", ""))
                        && !notClaimed(NativeData.str(r, "outcome", ""))) {
                    return NativeData.str(r, "at", "");
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
