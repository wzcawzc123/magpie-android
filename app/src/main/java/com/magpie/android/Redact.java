package com.magpie.android;

import java.util.regex.Pattern;

/**
 * 密钥脱敏。凡是可能被**外发**的文本（公开 Issue、诊断包、日志导出）都要过这里。
 *
 * <p>为什么要单独一个类：原来只有 {@link AppTrace#sanitize} 里两条很窄的正则，
 * 而「上报问题」把网关日志**原文**拼进 GitHub Issue 的 body —— 内核自己的输出里
 * 会打印带完整 {@code ?k=<32位十六进制>} 的地址，等于把用户后台的访问密钥
 * 贴到公开仓库。诊断包（可导出/发邮件）同理。
 *
 * <p>策略是「宁可多打码」：日志里被打码的哈希之类不影响排查，泄一个 key 就直接
 * 把用户的后台暴露给同网段任何人。
 */
final class Redact {

    private static final String MASK = "***";

    /** 各条规则：第 1 组是保留的前缀，后面整段替换成 ***。 */
    private static final Pattern[] PREFIXED = {
            // URL 参数：?k= / &key= / token= …
            Pattern.compile("(?i)([?&](?:k|key|token|secret|passwd|password|apikey|api_key"
                    + "|access_token|refresh_token|auth|session)=)[^&\\s\"'<>]+"),
            // KV 形式：key= / key: / token= / Authorization:
            Pattern.compile("(?i)(\\b(?:k|key|token|secret|passwd|password|apikey|api_key"
                    + "|access_token|refresh_token|authorization|auth)\\s*[=:]\\s*)"
                    + "[\"']?[A-Za-z0-9_\\-+/=.:]{8,}[\"']?"),
            // JSON 里的 "k":"…"
            Pattern.compile("(?i)(\"(?:k|key|token|secret|password|apikey|api_key)\"\\s*:\\s*)\"[^\"]*\""),
            Pattern.compile("(?i)(bearer\\s+)[^\\s,\"'<>]+"),
            // Cookie：magpie_web_3430=<hex>
            Pattern.compile("(?i)(magpie_web_\\d+\\s*=\\s*)[^;\\s\"']+"),
            // OpenAI 风格的 sk-…
            Pattern.compile("(?i)(\\bsk-)[A-Za-z0-9_\\-]{16,}"),
            // MAGPIE_WEB_KEY=… 之类的环境变量
            Pattern.compile("(?i)(\\b[A-Z][A-Z0-9_]{2,}\\s*=\\s*)[A-Za-z0-9_\\-+/=]{16,}"),
    };

    /** 裸的 32 位以上十六进制串（webKey 就是 32 位 hex，日志里可能不带任何前缀）。 */
    private static final Pattern BARE_HEX = Pattern.compile("\\b[0-9a-fA-F]{32,}\\b");

    private Redact() {
    }

    /** 脱敏一段文本；null 安全。 */
    static String text(String s) {
        if (s == null || s.isEmpty()) {
            return s == null ? "" : s;
        }
        String out = s;
        for (Pattern p : PREFIXED) {
            out = p.matcher(out).replaceAll("$1" + MASK);
        }
        out = BARE_HEX.matcher(out).replaceAll(MASK);
        return out;
    }

    /**
     * 脱敏并加一句说明，用在发给用户看/贴出去的内容前面。
     *
     * <p>不保证百分之百干净 —— 规则是黑名单式的，遇到没预料到的写法仍可能漏。
     * 所以界面上要如实告诉用户「已尝试脱敏，贴出去前请自己扫一眼」。
     */
    static String withNotice(String s) {
        return "> 下面的日志已自动脱敏（密钥、令牌、Cookie 已替换成 " + MASK
                + "）。贴出去前建议自己再扫一眼。\n\n" + text(s);
    }
}
