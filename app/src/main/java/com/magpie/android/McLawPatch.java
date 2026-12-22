package com.magpie.android;

/**
 * MClaw 插件（{@code @magpie-community/opencode-mclaw-auth/browser.mjs}）的 Android 接管补丁。
 *
 * <p><b>为什么要接管</b>：插件登录是「起一个本机 Chromium，人工登录后抓 Cookie」。
 * Android 上既没有 Chromium 可执行文件、也没有图形会话，于是它直接抛
 * 「找不到可用的 Chrome / Edge / Chromium / Brave」。壳这边有能力接管：
 * 用 App 内的 WebView 打开 yun.139.com，登录后抓 {@code authorization} Cookie，
 * 写进 {@code magpie-browser-login-token.json} 交给插件。
 *
 * <p><b>为什么不用「整段原文替换」</b>：老实现把插件源码的一整段抄成锚点，
 * 插件一改版（多一个参数、解构多一个字段）就再也命中不了 —— 2026-12-20 线上
 * 就是这样：两个补丁一个都没打上，用户点登录仍然报「找不到浏览器」。
 * 这里改成**按函数名定位**：
 * <ol>
 *   <li>{@code assertBrowserSigninPrerequisites}：整体降级为「永不抛」，失败返回 null；</li>
 *   <li>{@code startBrowserHarvest} 里那一处 {@code await open({... startUrl: 'https://yun.139.com/'})}：
 *       包一层 try/catch，抛错就改走壳内 WebView 登录并直接返回抓到的 Cookie。</li>
 * </ol>
 *
 * <p>纯字符串处理、不依赖 Android API，方便在桌面上用真实插件文件做回归。
 */
final class McLawPatch {

    private McLawPatch() {
    }

    /** 幂等标记：出现在补丁后的文件里。 */
    static final String MARK = "MAGPIE_MCLAW_WEBLOGIN_V2";
    static final String HELPER_MARK = "MAGPIE_MCLAW_WEBLOGIN_HELPER";

    /** 已经补过（两个标记都在）。 */
    static boolean looksPatched(String src) {
        return src != null && src.contains(MARK) && src.contains(HELPER_MARK);
    }

    /**
     * 应用补丁。找得到该改的位置就改，找不到就原样返回（调用方会提示「插件改版了」）。
     */
    static String apply(String src) {
        if (src == null || src.isEmpty()) {
            return src;
        }
        String out = src;
        if (!out.contains(MARK)) {
            out = patchAssert(out);
            out = patchHarvest(out);
        }
        if (!out.contains(HELPER_MARK)) {
            out = out + HELPER;
        }
        return out;
    }

    /** 补丁 1：断言函数永不抛（参数列表原样保留，只在函数名上做手脚）。 */
    private static String patchAssert(String src) {
        String renamed = renameExport(src, "assertBrowserSigninPrerequisites",
                "__magpieMclawAssertRaw");
        if (renamed == null) {
            return src;   // 找不到这个函数：不动
        }
        return renamed + ASSERT_SAFE;
    }

    /**
     * 补丁 2：把 {@code startBrowserHarvest} 里打开浏览器的调用包一层。
     *
     * <p>定位方式：先找函数头，再找函数体内 {@code startUrl: 'https://yun.139.com/'}
     * 那一行，从它往回找到最近的 {@code await open(}，再配平括号得到调用结尾，
     * 往前找到语句开头的 {@code const}。全部按结构定位，不依赖中间那些字段名。
     */
    private static String patchHarvest(String src) {
        int fn = src.indexOf("export function startBrowserHarvest");
        if (fn < 0) {
            fn = src.indexOf("function startBrowserHarvest");
        }
        if (fn < 0) {
            return src;
        }
        int urlAt = src.indexOf("startUrl: 'https://yun.139.com/'", fn);
        if (urlAt < 0) {
            return src;
        }
        int call = src.lastIndexOf("await open(", urlAt);
        if (call < 0) {
            return src;
        }
        int paren = call + "await open".length();
        int close = matchForward(src, paren, '(', ')');
        if (close < 0) {
            return src;
        }
        int stmt = src.lastIndexOf("const ", call);
        if (stmt < 0 || stmt < fn) {
            return src;
        }
        String args = src.substring(paren + 1, close);
        String replacement =
                "/* " + MARK + " */\n"
                        + "      const __magpieMclawOpen = await (async () => {\n"
                        + "        try { return { ok: await open(" + args + ") } } catch (e) { return { error: e } }\n"
                        + "      })()\n"
                        + "      if (__magpieMclawOpen.error) {\n"
                        + "        // Android：没有 Chromium，改走壳内 WebView 网页登录\n"
                        + "        const cookie = await waitWebLoginCookie()\n"
                        + "        phase = 'harvested'\n"
                        + "        return { cookie, profilePath, close: async () => { phase = 'accepted' } }\n"
                        + "      }\n"
                        + "      const { browser, profilePath: used } = __magpieMclawOpen.ok";
        return src.substring(0, stmt) + replacement + src.substring(close + 1);
    }

    /**
     * {@code export [async] function name} → {@code [async] function __x}。
     * 返回 null 表示文件里没有这个函数。
     */
    private static String renameExport(String src, String name, String newName) {
        String[] heads = {
                "export async function " + name,
                "export function " + name,
                "async function " + name,
                "function " + name,
        };
        for (String h : heads) {
            int at = src.indexOf(h);
            if (at < 0) {
                continue;
            }
            boolean async = h.contains("async function");
            String replacement = (async ? "async function " : "function ") + newName;
            return src.substring(0, at) + replacement + src.substring(at + h.length());
        }
        return null;
    }

    /** 从 {@code from}（指向开括号）配平到对应的闭括号。 */
    private static int matchForward(String s, int from, char open, char close) {
        if (from >= s.length() || s.charAt(from) != open) {
            return -1;
        }
        int depth = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = skipString(s, i, c);
                if (i < 0) {
                    return -1;
                }
                continue;
            }
            if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 跳过字符串字面量，返回结尾引号的下标。 */
    private static int skipString(String s, int start, char quote) {
        for (int i = start + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == quote) {
                return i;
            }
        }
        return -1;
    }

    /** 补齐出来的「永不抛」包装（函数名与原导出同名，模块内调用也会走到它）。 */
    private static final String ASSERT_SAFE = "\n\n/* " + MARK + " */\n"
            + "export async function assertBrowserSigninPrerequisites(opts = {}) {\n"
            + "  try { return await __magpieMclawAssertRaw(opts) } catch (e) { return null }\n"
            + "}\n";

    /** helper：先写请求文件，再等壳把 Cookie 写回来。 */
    private static final String HELPER = "\n\n/* " + HELPER_MARK + " */\n"
            + "async function waitWebLoginCookie() {\n"
            + "  const fs = await import(\"node:fs/promises\")\n"
            + "  const os = await import(\"node:os\")\n"
            + "  const path = await import(\"node:path\")\n"
            + "  const home = os.homedir()\n"
            + "  const reqFile = path.join(home, \"magpie-browser-login-request.json\")\n"
            + "  const tokFile = path.join(home, \"magpie-browser-login-token.json\")\n"
            + "  await fs.writeFile(reqFile, JSON.stringify({ provider: \"mclaw\", url: \"https://yun.139.com/\" }), \"utf8\").catch(() => {})\n"
            + "  const started = Date.now()\n"
            + "  while (Date.now() - started < 10 * 60_000) {\n"
            + "    try {\n"
            + "      const raw = (await fs.readFile(tokFile, \"utf8\")).trim()\n"
            + "      if (raw) {\n"
            + "        await fs.unlink(tokFile).catch(() => {})\n"
            + "        let o = {}\n"
            + "        try { o = JSON.parse(raw) } catch { o = { token: raw } }\n"
            + "        const v = String(o.token ?? \"\").trim()\n"
            + "        const exp = Number(o.expires) > 0 ? Number(o.expires) : 0\n"
            + "        if (v) return { name: \"authorization\", value: v, expiresMs: exp }\n"
            + "      }\n"
            + "    } catch {}\n"
            + "    await new Promise((r) => setTimeout(r, 500))\n"
            + "  }\n"
            + "  throw new Error(\"等待 App 内网页登录超时（10 分钟）。请重新点一次登录。\")\n"
            + "}\n";
}