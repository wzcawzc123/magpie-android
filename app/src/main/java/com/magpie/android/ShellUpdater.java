package com.magpie.android;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 检查这个 App（壳）自己在 GitHub 开源仓库里的新版本。
 *
 * <p>壳更新和内核更新是两回事：内核是 {@code filesDir/magpie/magpie} 那个 ELF，
 * 走 {@link Updater}；壳是安装的这个 APK，走这里。只做「提示 + 跳到 Release 页」，
 * 下载安装交给系统浏览器和安装器，壳不碰 APK 文件、不请求安装权限。
 *
 * <p>检查源有两级：先问 GitHub Releases API（结构好解析）；API 对未认证请求
 * 返回 403（2026-11 起 GitHub 收紧了匿名访问）时，回退到 {@code releases.atom}
 * —— 那是普通网页端点，匿名可读、不限流。两条都不带 token，避免把凭据写进 APK。
 */
public final class ShellUpdater {

    private static final String TAG = "MagpieShellUpdater";

    /** 开源仓库 owner。 */
    private static final String OWNER = "yqing004-boop";

    /** 开源仓库名。 */
    private static final String REPO = "magpie-android";

    /** 给「上报问题」用的仓库坐标。 */
    static String owner() {
        return OWNER;
    }

    static String repo() {
        return REPO;
    }

    /**
     * 当前 APK 是否「内置 bun」变体：APK 里带了 libmagpiebun.so 且已解到 nativeLibraryDir。
     * 内置版只能更新到内置版（Release tag 以 -bun 结尾），否则会被升级成普通版、bun 又没了。
     */
    static boolean bundledBun(Context ctx) {
        // 统一走 GatewayService 的判定，避免两处实现将来跑偏
        // （2026-12-13 事故中「变体判定不一致」是诱因之一）。
        return GatewayService.isBundledBun(ctx);
    }

    /** 内置镜像前缀（空串 = GitHub 官方直连）。用户可在设置页手动添加更多。 */
    public static final String[] MIRROR_PREFIXES = {
            "",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
    };

    public static final String[] MIRROR_NAMES = {
            "GitHub 官方",
            "gh-proxy.com",
            "ghproxy.net",
    };

    /** 测镜像用的固定样例 asset（1.8.52 壳子包，真实存在即可，只为连通性探测）。 */
    static final String SAMPLE_ASSET_URL =
            "https://github.com/yqing004-boop/magpie-android/releases/download/v1.8.52/"
                    + "magpie-android-1.8.52-shell.apk";

    /** 给 UI 的自定义镜像输入提示。 */
    public static final String CUSTOM_MIRROR_HINT = "例如 https://gh-proxy.com/ 或自建反代前缀";

    public interface Callback {
        void result(Result result);
    }

    /** 一次检查的结果。 */
    public static final class Result {
        public final String latestTag;
        public final String page;
        /** APK 的 GitHub 原始直链（未拼镜像）。 */
        public final String downloadUrl;
        public final String error;

        Result(String tag, String page, String downloadUrl, String error) {
            this.latestTag = tag;
            this.page = page;
            this.downloadUrl = downloadUrl;
            this.error = error;
        }

        public boolean ok() {
            return error == null && latestTag != null && !latestTag.isEmpty();
        }

        /** 是否有可下载的 APK。 */
        public boolean hasApk() {
            return downloadUrl != null && !downloadUrl.isEmpty();
        }
    }

    private ShellUpdater() {
    }

    public static String releasesPage() {
        return "https://github.com/" + OWNER + "/" + REPO + "/releases";
    }

    /** 本 App 的版本号（versionName），例如 "1.0.25"。 */
    public static String localVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** 后台查一次最新版本，结果回主线程。 */
    public static void check(Context ctx, Callback cb) {
        new Thread(() -> {
            Result result;
            try {
                result = fetch(ctx);
            } catch (IOException e) {
                Log.w(TAG, "检查壳更新失败: " + e);
                result = new Result("", "", "", e.getMessage());
            }
            final Result r = result;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> cb.result(r));
        }, "magpie-shell-update").start();
    }

    /** 单个来源的一次尝试：result!=null 表示拿到确定结果（成功或 404），否则 error 是失败原因。 */
    private static final class Attempt {
        final Result result;
        final String error;

        Attempt(Result result, String error) {
            this.result = result;
            this.error = error;
        }
    }

    /**
     * 依次尝试，第一个拿到确定结果就用它：
     *
     * <pre>
     * ① version.json（jsDelivr CDN）  ← 不限流、国内一般可达（首选）
     * ② releases/latest 的 302 重定向  ← 普通网页端点，没有 API 限额
     * ③ 用户自选镜像的 API / atom
     * ④ GitHub API（匿名，60 次/小时/IP）
     * ⑤ releases.atom（普通 RSS）
     * </pre>
     *
     * <p>为什么把 API 排到后面：GitHub 的匿名 API 按**出口 IP** 限流。
     * 挂 VPN 时出口是共享 IP，那 60 次/小时早被别人用光 → 403，
     * 于是「挂了代理反而查不到更新」。前两级都不碰 API，绕开这个限额。
     *
     * <p>全部失败时把每个来源的原因拼成一句可读错误（而非静默「GitHub 不可达」）。
     */
    private static Result fetch(Context ctx) throws IOException {
        StringBuilder err = new StringBuilder();
        String mirror = Prefs.shellMirror(ctx);

        // ① 版本清单（jsDelivr CDN）：不限流、国内一般可达。
        //    这是「GitHub API 403 匿名限流」的根本解法 —— 根本不碰 API。
        Attempt man = fetchManifest(ctx, "版本清单");
        if (man.result != null) {
            return man.result;
        }
        appendErr(err, man.error);

        // ② releases/latest 的 302 重定向：普通网页端点，同样没有 API 限额。
        Attempt lr = fetchLatestRedirect(ctx, mirror == null ? "" : mirror, "latest 重定向");
        if (lr.result != null) {
            return lr.result;
        }
        appendErr(err, lr.error);

        if (mirror != null && !mirror.trim().isEmpty()) {
            Attempt ma = fetchApi(ctx, mirror, "镜像 API");
            if (ma.result != null) {
                return ma.result;
            }
            appendErr(err, ma.error);
            Attempt mt = fetchAtom(ctx, mirror, "镜像 atom");
            if (mt.result != null) {
                return mt.result;
            }
            appendErr(err, mt.error);
        }
        Attempt da = fetchApi(ctx, "", "GitHub API");
        if (da.result != null) {
            return da.result;
        }
        appendErr(err, da.error);
        Attempt dt = fetchAtom(ctx, "", "atom");
        if (dt.result != null) {
            return dt.result;
        }
        appendErr(err, dt.error);
        String msg = err.length() == 0 ? "GitHub 不可达（API 与 atom 都没读到）" : err.toString();
        // 放宽到 220：原来截到 120 会把「403 说明」这类关键提示砍掉一半
        if (msg.length() > 220) {
            msg = msg.substring(0, 220) + "…";
        }
        return new Result("", "", "", msg);
    }

    private static void appendErr(StringBuilder sb, String e) {
        if (e == null || e.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("；");
        }
        sb.append(e);
    }

    /**
     * 「上次成功检查是什么时候、当时最新是哪个版本」。
     *
     * <p>为什么需要：检查失败时原来只报一句错误，用户完全不知道自己
     * 有没有落后。有了这行至少能判断「可能该升级了」，而不是一片空白。
     */
    static String lastKnownNote(Context ctx) {
        String tag = Prefs.shellKnownLatest(ctx);
        long at = Prefs.shellLastCheck(ctx);
        if (tag == null || tag.isEmpty() || at <= 0) {
            return "";
        }
        long mins = Math.max(0, (System.currentTimeMillis() - at) / 60000L);
        String when;
        if (mins < 60) {
            when = mins + " 分钟前";
        } else if (mins < 48 * 60) {
            when = (mins / 60) + " 小时前";
        } else {
            when = (mins / (24 * 60)) + " 天前";
        }
        return "上次成功检查：" + when + "，当时最新是 " + tag;
    }

    /**
     * 第零级：读仓库里的 version.json（放 CDN 上，不限流）。
     *
     * <p>为什么这是首选：GitHub 的**匿名 API** 按出口 IP 限流 60 次/小时。
     * 用户挂 VPN 时出口是共享 IP，那 60 次早就被人用光 → 403，
     * 于是「挂了代理反而查不到更新」。而 jsDelivr 是普通 CDN，
     * 没有这个限额，国内一般也能连上 —— 一次改动同时解决
     * 「API 被限流」和「直连不了 GitHub」两个问题。
     *
     * <p>清单只有几百字节，由构建脚本按当前版本生成：
     * {@code {"version":"1.8.362","tag":"v1.8.362"}}。
     * 允许带 {@code assets} 覆盖按命名约定拼出来的直链。
     */
    private static Attempt fetchManifest(Context ctx, String label) {
        // 两个入口：主域和备用域（主域被墙时经常另一个还活着）
        String[] urls = {
                "https://cdn.jsdelivr.net/gh/" + OWNER + "/" + REPO + "@main/version.json",
                "https://fastly.jsdelivr.net/gh/" + OWNER + "/" + REPO + "@main/version.json",
        };
        String lastErr = null;
        for (String url : urls) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", "magpie-android-shell");
                // CDN 会缓存，别让它拿太旧的
                c.setRequestProperty("Cache-Control", "no-cache");
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                int code = c.getResponseCode();
                if (code != 200) {
                    lastErr = label + " " + code;
                    continue;
                }
                String body = readAll(c.getInputStream());
                org.json.JSONObject o = new org.json.JSONObject(body);
                String ver = o.optString("version", "");
                String tag = o.optString("tag", "");
                if (tag.isEmpty() && !ver.isEmpty()) {
                    tag = "v" + ver;
                }
                if (ver.isEmpty() && tag.startsWith("v")) {
                    ver = versionOfTag(tag);
                }
                if (ver.isEmpty() || tag.isEmpty()) {
                    lastErr = label + " 内容不完整";
                    continue;
                }
                String page = o.optString("page",
                        "https://github.com/" + OWNER + "/" + REPO + "/releases/tag/" + tag);
                String dl = "";
                org.json.JSONObject assets = o.optJSONObject("assets");
                if (assets != null) {
                    String k = bundledBun(ctx) ? "bun"
                            : (GatewayService.kernelInstalled(ctx) ? "shell" : "full");
                    dl = assets.optString(k, "");
                    if (dl.isEmpty()) {
                        dl = assets.optString("full", "");
                    }
                }
                if (dl.isEmpty()) {
                    // 清单没给直链：按发布命名约定拼（见 class 注释）
                    String asset;
                    if (bundledBun(ctx)) {
                        asset = REPO + "-" + ver + "-bun.apk";
                    } else if (GatewayService.kernelInstalled(ctx)) {
                        asset = REPO + "-" + ver + "-shell.apk";
                    } else {
                        asset = REPO + "-" + ver + ".apk";
                    }
                    dl = "https://github.com/" + OWNER + "/" + REPO
                            + "/releases/download/" + tag + "/" + asset;
                }
                return new Attempt(new Result(ver, page, dl, null), null);
            } catch (Exception e) {
                lastErr = label + " " + describe(e);
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
        }
        return new Attempt(null, lastErr);
    }

    /**
     * 第一级：`releases/latest` 的 302 重定向。
     *
     * <p>它是个**普通网页端点**，不是 API，所以没有 60 次/小时的匿名限额。
     * 不跟随重定向，读 `Location` 头就能拿到最新 tag。
     */
    private static Attempt fetchLatestRedirect(Context ctx, String prefix, String label) {
        String url = withPrefix(prefix,
                "https://github.com/" + OWNER + "/" + REPO + "/releases/latest");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "magpie-android-shell");
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            if (loc == null || loc.isEmpty()) {
                return new Attempt(null, label + " " + code + "（没给重定向地址）");
            }
            // Location 形如 https://github.com/owner/repo/releases/tag/v1.8.362
            int i = loc.lastIndexOf("/tag/");
            if (i < 0) {
                return new Attempt(null, label + " 重定向里没有 tag");
            }
            String tag = loc.substring(i + "/tag/".length());
            int q = tag.indexOf('?');
            if (q > 0) {
                tag = tag.substring(0, q);
            }
            if (tag.isEmpty() || !tag.startsWith("v")) {
                return new Attempt(null, label + " tag 不合规");
            }
            String ver = versionOfTag(tag);
            String page = "https://github.com/" + OWNER + "/" + REPO
                    + "/releases/tag/" + tag;
            String asset;
            if (bundledBun(ctx)) {
                asset = REPO + "-" + ver + "-bun.apk";
            } else if (GatewayService.kernelInstalled(ctx)) {
                asset = REPO + "-" + ver + "-shell.apk";
            } else {
                asset = REPO + "-" + ver + ".apk";
            }
            String dl = "https://github.com/" + OWNER + "/" + REPO
                    + "/releases/download/" + tag + "/" + asset;
            return new Attempt(new Result(ver, page, dl, null), null);
        } catch (Exception e) {
            return new Attempt(null, label + " " + describe(e));
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /**
     * 第二级：GitHub Releases API（可带镜像前缀）。用 {@code /releases?per_page=30} 拿列表，
     * 按**变体**挑：内置版只认 tag 以 {@code -bun} 结尾的；普通版跳过 {@code -bun}（否则内置版
     * 发文后普通版会被误升级）。稳定版跳过 prerelease。失败不静默：返回 Attempt 写明原因。
     */
    private static Attempt fetchApi(Context ctx, String prefix, String label) {
        boolean bun = bundledBun(ctx);
        boolean stable = Prefs.shellStableChannel(ctx);
        String api = "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases?per_page=30";
        String url = withPrefix(prefix, api);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "magpie-android-shell");
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            int code = c.getResponseCode();
            if (code == 404) {
                return new Attempt(new Result("", "", "", "仓库还没有 Release"), null);
            }
            if (code != 200) {
                // 403 的真实含义要说清楚：GitHub 匿名 API 按「出口 IP」
                // 限流 60 次/小时，挂 VPN 时出口是共享 IP，配额早被人用光 ——
                // 所以「挂了代理反而查不到」不是代理坏了。
                String detail = code == 403
                        ? " 403（这个出口 IP 的匿名配额用完了；"
                        + "挂 VPN 时出口是共享 IP 很容易触发，换个节点或换镜像）"
                        : (" " + code);
                return new Attempt(null, label + detail);
            }
            String body = readAll(c.getInputStream());
            JSONArray arr;
            try {
                arr = new JSONArray(body);
            } catch (Exception e) {
                return new Attempt(null, label + " 解析失败（不是 Release 数组）");
            }
            if (arr.length() == 0) {
                return new Attempt(new Result("", "", "", "仓库还没有 Release"), null);
            }
            // 按「资产」选 Release（不再按 tag 区分变体）：从新到旧遍历，第一个含对应变体
            // 资产的 Release 就用它（这样普通版/内置版/壳包都挂在同一个 Release 也能各自选到自己的包）。
            JSONObject chosen = null;
            String chosenDl = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject j = arr.optJSONObject(i);
                if (j == null) {
                    continue;
                }
                if (stable && j.optBoolean("prerelease")) {
                    continue;
                }
                JSONArray assets = j.optJSONArray("assets");
                if (assets == null) {
                    continue;
                }
                String dl = bun ? pickBunAsset(assets)
                        : pickApkAsset(assets, GatewayService.kernelInstalled(ctx));
                if (dl == null || dl.isEmpty()) {
                    continue; // 这个 Release 没有对应变体的包，看更旧的
                }
                chosen = j;
                chosenDl = dl;
                break;
            }
            if (chosen == null) {
                return new Attempt(null, label + " 没有"
                        + (bun ? "内置版（-bun）" : "普通版") + " 资产");
            }
            String tag = chosen.optString("tag_name", "");
            String page = chosen.optString("html_url", releasesPage());
            return new Attempt(new Result(versionOfTag(tag), page, chosenDl, null), null);
        } catch (Exception e) {
            return new Attempt(null, label + " " + describe(e));
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /**
     * 从 assets 里挑一个 APK 下载直链：
     * <ul>
     *   <li>有内核（老用户）：优先 {@code -shell.apk}（壳子包，792K，不带内核）</li>
     *   <li>无内核（全新/清空）：优先完整包（{@code .apk} 且不以 {@code -shell.apk} 结尾）</li>
     *   <li>首选那种没有就退回另一种，再没有就退回第一个 .apk</li>
     * </ul>
     */
    private static String pickApkAsset(JSONArray assets, boolean hasKernel) {
        String firstApk = "";
        String shell = "";
        String whole = "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) {
                continue;
            }
            String name = a.optString("name", "");
            String low = name.toLowerCase(java.util.Locale.US);
            if (!low.endsWith(".apk")) {
                continue;
            }
            if (low.endsWith("-bun.apk")) {
                continue; // 普通版绝不拿内置版资产
            }
            String url = a.optString("browser_download_url", "");
            if (firstApk.isEmpty()) {
                firstApk = url;
            }
            if (low.endsWith("-shell.apk")) {
                if (shell.isEmpty()) {
                    shell = url;
                }
            } else {
                if (whole.isEmpty()) {
                    whole = url;
                }
            }
        }
        if (hasKernel) {
            if (!shell.isEmpty()) {
                return shell;
            }
            if (!whole.isEmpty()) {
                return whole;
            }
        } else {
            if (!whole.isEmpty()) {
                return whole;
            }
            if (!shell.isEmpty()) {
                return shell;
            }
        }
        return firstApk;
    }

    /** 内置版：挑 {@code -bun.apk} 资产（第一个）；没有返回 ""。 */
    private static String pickBunAsset(JSONArray assets) {
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) {
                continue;
            }
            String low = a.optString("name", "").toLowerCase(java.util.Locale.US);
            if (low.endsWith("-bun.apk")) {
                return a.optString("browser_download_url", "");
            }
        }
        return "";
    }

    /**
     * 第二级：从 releases.atom 读最新 tag（可带镜像前缀）。
     *
     * <p>atom 是普通网页端点，匿名可读；ghproxy.net 这类只转发 release 下载、不转发 API，
     * 会自动落到这里。里面没有 APK 直链，按发布脚本命名约定拼下载直链。
     * 失败不静默：返回 {@link Attempt}，{@code error} 写明 HTTP 码/超时/解析失败。
     */
    private static Attempt fetchAtom(Context ctx, String prefix, String label) {
        String url = withPrefix(prefix,
                "https://github.com/" + OWNER + "/" + REPO + "/releases.atom");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", "magpie-android-shell");
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            int code = c.getResponseCode();
            if (code == 404) {
                return new Attempt(new Result("", "", "", "仓库还没有 Release"), null);
            }
            if (code != 200) {
                return new Attempt(null, label + " " + code);
            }
            String body = readAll(c.getInputStream());
            boolean bun = bundledBun(ctx);
            boolean stable = Prefs.shellStableChannel(ctx);
            String marker = "Repository/";
            int idx = 0;
            String chosenTag = null;
            while (true) {
                int i = body.indexOf(marker, idx);
                if (i < 0) {
                    break;
                }
                int start = i + marker.length();
                int end = body.indexOf('<', start);
                if (end < 0) {
                    break;
                }
                String tag = body.substring(start, end).trim();
                idx = end;
                if (!tag.startsWith("v")) {
                    continue;
                }
                // atom 拿不到 assets 列表，只能按「tag + 发布命名约定」兜底（这是老行为）：
                // 内置版取最新 tag 拼 -bun.apk；普通版跳过老的「-bun 结尾」Release（那种只有内置包）。
                // 注：新发布方式是一个 Release 挂三个资产、tag 不带 -bun，内置版靠命名约定拼
                // magpie-android-<ver>-bun.apk 即可命中；API 那条路已能按资产精确选。
                if (!bun && isBunTag(tag)) {
                    continue;
                }
                // 稳定渠道：跳过预发布。atom 里没有 prerelease 字段，只能按 tag
                // 约定认（-rc / -beta / -alpha / -preview / -test / -nightly）。
                // 不认的话稳定版用户会被推上预发布包 —— API 那条路是过滤了的，
                // 只有 atom 兜底会漏。
                if (stable && isPreReleaseTag(tag)) {
                    continue;
                }
                chosenTag = tag;
                break;
            }
            if (chosenTag == null) {
                return new Attempt(null, label + " 没有"
                        + (bun ? "内置版（-bun）" : "普通版") + " Release");
            }
            String ver = versionOfTag(chosenTag);
            String page = "https://github.com/" + OWNER + "/" + REPO
                    + "/releases/tag/" + chosenTag;
            // atom 里没有 asset 列表，只能按发布脚本命名约定拼：
            // 内置版拼 -bun.apk；普通版有内核拼壳子包、无内核拼整包。
            String asset;
            if (bun) {
                asset = REPO + "-" + ver + "-bun.apk";
            } else {
                asset = GatewayService.kernelInstalled(ctx)
                        ? REPO + "-" + ver + "-shell.apk"
                        : REPO + "-" + ver + ".apk";
            }
            String dl = "https://github.com/" + OWNER + "/" + REPO
                    + "/releases/download/" + chosenTag + "/" + asset;
            return new Attempt(new Result(ver, page, dl, null), null);
        } catch (Exception e) {
            return new Attempt(null, label + " " + describe(e));
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    /** tag 看起来是不是预发布（atom 兜底用，atom 没有 prerelease 字段）。 */
    private static boolean isPreReleaseTag(String tag) {
        if (tag == null) {
            return false;
        }
        String t = tag.toLowerCase(java.util.Locale.US);
        for (String m : PRE_MARKERS) {
            if (t.contains(m)) {
                return true;
            }
        }
        return false;
    }

    private static final String[] PRE_MARKERS = {
            "-rc", "-beta", "-alpha", "-preview", "-test", "-nightly", "-dev", "-snapshot"
    };

    /** tag 里的 "v" 前缀去掉，好和 versionName 比较。 */
    static String stripV(String tag) {
        if (tag == null) {
            return "";
        }
        String t = tag.trim();
        return t.length() > 1 && (t.charAt(0) == 'v' || t.charAt(0) == 'V')
                && Character.isDigit(t.charAt(1)) ? t.substring(1) : t;
    }

    /** tag 是不是内置版（以 -bun 结尾，忽略大小写）。 */
    static boolean isBunTag(String tag) {
        return tag != null && tag.trim().toLowerCase(java.util.Locale.US).endsWith("-bun");
    }

    /** tag → 纯版本号：去 v 前缀、去 -bun 后缀（用于和 versionName 比较）。 */
    static String versionOfTag(String tag) {
        String t = stripV(tag);
        if (t.toLowerCase(java.util.Locale.US).endsWith("-bun")) {
            t = t.substring(0, t.length() - 4).trim();
        }
        return t;
    }

    /** 把镜像/反代前缀拼到一个完整 URL 前面；prefix 空则原样返回；prefix 不以 / 结尾时自动补一个。 */
    public static String mirrored(String prefix, String url) {
        return withPrefix(prefix, url);
    }

    /** 统一的前缀拼接：接受任意前缀（含用户手填的自建反代）；不以 / 结尾自动补 /，避免拼出 x.comhttps://…。
     *
     * <p>只接受 https 前缀：更新包是直接装到设备上的可执行内容，明文源下
     * 同网段任何人都能把响替换成别的 APK（S8）。用户手填的 http 前缀
     * 在这里被忽略，等于直连官方源。
     */
    private static String withPrefix(String prefix, String url) {
        if (prefix == null || prefix.isEmpty()) {
            return url;
        }
        String p = prefix.trim();
        if (!p.toLowerCase(java.util.Locale.US).startsWith("https://")) {
            Log.w(TAG, "忽略非 https 的更新源前缀: " + p);
            return url;
        }
        if (!p.endsWith("/")) {
            p = p + "/";
        }
        return p + url;
    }

    /** 这个下载地址能不能用来下更新包（必须 https）。 */
    static boolean safeDownloadUrl(String url) {
        if (url == null) {
            return false;
        }
        return url.trim().toLowerCase(java.util.Locale.US).startsWith("https://");
    }

    private static HttpURLConnection openConn(String url, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", "magpie-android-shell");
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        return c;
    }

    private static String secs(long t0) {
        return String.format(java.util.Locale.US, "%.1fs", (System.nanoTime() - t0) / 1e9);
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        if (t instanceof java.net.SocketTimeoutException) {
            return "超时";
        }
        if (t instanceof java.net.ConnectException) {
            return "无法连接";
        }
        if (t instanceof java.net.UnknownHostException) {
            return "域名解析失败";
        }
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }

    /**
     * 测一个更新/下载地址是否可达：先 HEAD，失败或非 2xx 再用 GET 拉首字节（Range 0-0）。
     * 10s 超时；调用方应在后台线程调（会阻塞到响应或超时）。
     *
     * @return 人类可读结果，如「HTTP 206 · 1.2s」「超时/无法连接：xxx」
     */
    public static String test(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "地址为空";
        }
        long t0 = System.nanoTime();
        String headErr = null;
        HttpURLConnection c = null;
        try {
            c = openConn(url, "HEAD");
            int code = c.getResponseCode();
            if (code >= 200 && code < 400) {
                return "HTTP " + code + " · " + secs(t0);
            }
            headErr = "HTTP " + code;
        } catch (Exception e) {
            headErr = describe(e);
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
        // HEAD 不行：GET 拉首字节（不少 CDN/重定向对 HEAD 不友好）
        c = null;
        try {
            c = openConn(url, "GET");
            c.setRequestProperty("Range", "bytes=0-0");
            int code = c.getResponseCode();
            if (code == 200 || code == 206) {
                InputStream in = c.getInputStream();
                if (in != null) {
                    try {
                        in.read();
                    } catch (Exception ignored) {
                    }
                    in.close();
                }
            }
            String suffix = headErr == null ? "" : "（HEAD：" + headErr + "）";
            return "HTTP " + code + " · " + secs(t0) + suffix;
        } catch (Exception e) {
            return "超时/无法连接：" + describe(e)
                    + (headErr == null ? "" : "（HEAD：" + headErr + "）");
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /** 测某个镜像前缀（拼已知样例 asset 后调 {@link #test}）。 */
    static String testMirror(String prefix) {
        return test(mirrored(prefix, SAMPLE_ASSET_URL));
    }

    /** 测当前内核更新源（{@link Updater#feed}）是否可达。 */
    static String testFeed(Context ctx) {
        String f;
        try {
            f = Updater.feed(ctx);
        } catch (Exception e) {
            return "取更新源失败：" + describe(e);
        }
        if (f == null || f.trim().isEmpty()) {
            return "更新源未设置";
        }
        return test(f);
    }

    /** 按 "1.0.25" 这种点分数字比较；latest > local 返回 true。 */
    public static boolean newer(String latest, String local) {
        if (latest == null || latest.isEmpty()) {
            return false;
        }
        if (local == null || local.isEmpty()) {
            return true;
        }
        String[] a = latest.split("\\.");
        String[] b = local.split("\\.");
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = i < a.length ? num(a[i]) : 0;
            int y = i < b.length ? num(b[i]) : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.trim().replaceAll("\\D.*$", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
