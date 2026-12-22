package com.magpie.android;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 粘贴识别：从一段文本里拆 Base URL + Key（0.4.3 AddModels.parsePaste 的
 * Java 移植，口径对齐网页版 pastereader）。认三种形态：curl 命令、env 行、
 * 普通文本（URL + 像 Key 的词）。识别不了返回 null，调用方当普通搜索输入。
 * 任何异常都不许穿透——调用点在搜索框输入回调里。
 */
final class PasteParse {

    static final class Draft {
        String name = "";
        String api = "chat"; // chat / responses / anthropic / gemini
        String baseUrl = "";
        String key = "";
        String model;
        String placeholderKey;
        String note = "";
    }

    private static final Pattern URL_RE =
            Pattern.compile("https?://[^\\s\"'<>，。；、]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern STAND_IN = Pattern.compile(
            "^\\$|^%\\w+%$|^<.*>$|^\\{\\{.*\\}\\}$|^\\[.*\\]$|your[_-]?|api[_-]?key|x{6,}|\\.\\.\\.|…",
            Pattern.CASE_INSENSITIVE);

    private PasteParse() {
    }

    static String keyPrefixHint(String key) {
        String k = key == null ? "" : key.trim();
        if (k.startsWith("sk-ant-")) return "看起来是 Anthropic 的 Key（sk-ant-）";
        if (k.startsWith("sk-or-")) return "看起来是 OpenRouter 的 Key（sk-or-）";
        if (k.startsWith("sk-proj-")) return "看起来是 OpenAI 的 Key（sk-proj-）";
        if (k.startsWith("AIza")) return "看起来是 Google Gemini 的 Key（AIza）";
        if (k.startsWith("xai-")) return "看起来是 xAI 的 Key（xai-）";
        if (k.startsWith("gsk_")) return "看起来是 Groq 的 Key（gsk_）";
        if (k.startsWith("pplx-")) return "看起来是 Perplexity 的 Key（pplx-）";
        if (k.startsWith("fk-")) return "看起来是 Factory 的 Key（fk-），在订阅区走插件登录";
        if (k.startsWith("sk-")) return "sk- 开头的 Key（多家厂商都用这个前缀）";
        return null;
    }

    static String hostOf(String url) {
        if (url == null || url.trim().isEmpty()) return "";
        try {
            String h = new URI(url.trim()).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    private static String apiOfUrl(String url) {
        String path;
        try {
            path = new URI(url).getPath();
            if (path == null) path = url;
        } catch (Exception e) {
            path = url;
        }
        if (path.endsWith("/chat/completions")) return "chat";
        if (path.endsWith("/responses")) return "responses";
        if (path.endsWith("/messages")) return "anthropic";
        if (Pattern.compile("/(anthropic|claude)(/|$)").matcher(path).find()) {
            return "anthropic";
        }
        return "chat";
    }

    static String baseOfUrl(String url) {
        String u = url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        for (String suffix : new String[]{"/chat/completions", "/responses",
                "/v1/messages", "/messages"}) {
            if (u.toLowerCase(java.util.Locale.US).endsWith(suffix)) {
                u = u.substring(0, u.length() - suffix.length());
                while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
                break;
            }
        }
        return u;
    }

    static String siteNameOf(String url) {
        String host = hostOf(url);
        if (host.isEmpty()) return "";
        if (host.matches("[0-9.]+") || host.equals("localhost")) return host;
        String[] parts = host.split("\\.");
        int end = parts.length - 1;
        if (end > 1 && (parts[end - 1].equals("co") || parts[end - 1].equals("com")
                || parts[end - 1].equals("org") || parts[end - 1].equals("net")
                || parts[end - 1].equals("ac") || parts[end - 1].equals("gov")
                || parts[end - 1].equals("edu"))) {
            end--;
        }
        String word = host;
        for (int i = end - 1; i >= 0; i--) {
            String p = parts[i];
            if (!p.equals("www") && !p.equals("api") && !p.equals("open")
                    && !p.equals("openapi") && !p.equals("gateway") && !p.equals("llm")) {
                word = p;
                break;
            }
            word = p;
        }
        if (word.isEmpty()) return host;
        return Character.toUpperCase(word.charAt(0)) + word.substring(1);
    }

    static String slugOf(String name) {
        String s = name == null ? "" : name;
        if (s.length() > 200) s = s.substring(0, 200);
        s = s.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]+", "-");
        while (s.startsWith("-")) s = s.substring(1);
        while (s.endsWith("-")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static Draft parse(String raw) {
        try {
            return parseInner(raw);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Draft parseInner(String raw) {
        if (raw == null) return null;
        String text = raw.replaceAll("[\\u200b-\\u200d\\u2060\\ufeff]", "")
                .replaceAll("[\\u00a0\\u2000-\\u200a\\u202f\\u3000]", " ")
                .replace("＝", "=").replace("：", ":").trim();
        if (text.isEmpty() || text.length() > 8000) return null;

        // curl
        if (Pattern.compile("^curl(\\.exe)?\\s", Pattern.CASE_INSENSITIVE)
                .matcher(text).find()) {
            Matcher um = URL_RE.matcher(text);
            String url = um.find() ? trimTail(um.group()) : null;
            Matcher hm = Pattern.compile(
                    "(?:authorization|x-api-key|api-key)\\s*:\\s*(?:bearer\\s+)?([^\\s\"'\\\\]+)",
                    Pattern.CASE_INSENSITIVE).matcher(text);
            String headerKey = hm.find() ? hm.group(1) : null;
            Matcher mm = Pattern.compile("\"model\"\\s*:\\s*\"([^\"]+)\"").matcher(text);
            String model = mm.find() ? mm.group(1) : null;
            if (url == null && headerKey == null) return null;
            Draft d = new Draft();
            d.name = url != null ? siteNameOf(url) : "";
            d.api = url != null ? apiOfUrl(url) : "chat";
            d.baseUrl = url != null ? baseOfUrl(url) : "";
            d.placeholderKey = headerKey != null && STAND_IN.matcher(headerKey).find()
                    ? headerKey : null;
            d.key = d.placeholderKey == null && headerKey != null ? headerKey : "";
            d.model = model;
            d.note = "已从 curl 命令识别";
            return d;
        }

        // env 行
        Map<String, String> env = new LinkedHashMap<>();
        Pattern lineRe = Pattern.compile(
                "^\\s*(?:export\\s+|set\\s+|setx\\s+|env\\s+|\\$env:)?[\"']?([A-Za-z_][A-Za-z0-9_]*)[\"']?\\s*(?:=|:)\\s*(.*?)\\s*[;,]?$");
        for (String line : text.split("\n")) {
            Matcher m = lineRe.matcher(line);
            if (!m.find()) continue;
            String v = m.group(2).trim();
            if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\""))
                    || (v.startsWith("'") && v.endsWith("'")))) {
                v = v.substring(1, v.length() - 1);
            }
            if (!v.isEmpty() && !env.containsKey(m.group(1))) {
                env.put(m.group(1), v);
            }
        }
        String[][] baseNames = {
                {"ANTHROPIC_BASE_URL", "anthropic"}, {"ANTHROPIC_API_URL", "anthropic"},
                {"OPENAI_BASE_URL", "chat"}, {"OPENAI_API_BASE", "chat"},
                {"OPENAI_API_URL", "chat"}, {"GEMINI_BASE_URL", "gemini"},
                {"GOOGLE_GEMINI_BASE_URL", "gemini"}, {"BASE_URL", null},
                {"API_BASE", null}, {"API_URL", null}, {"ENDPOINT", null}};
        String[] keyNames = {"ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_API_KEY",
                "OPENAI_API_KEY", "GEMINI_API_KEY", "GOOGLE_API_KEY", "API_KEY",
                "API_TOKEN", "AUTH_TOKEN", "ACCESS_TOKEN"};
        String envBase = null, envApi = null, envKey = null, envModel = null;
        for (String[] bn : baseNames) {
            String v = getIgnoreCase(env, bn[0]);
            if (v != null) { envBase = v; envApi = bn[1]; break; }
        }
        for (String kn : keyNames) {
            String v = getIgnoreCase(env, kn);
            if (v != null) { envKey = v; break; }
        }
        for (Map.Entry<String, String> e : env.entrySet()) {
            if (e.getKey().equalsIgnoreCase("MODEL")
                    || e.getKey().toUpperCase(java.util.Locale.US).endsWith("_MODEL")) {
                envModel = e.getValue();
                break;
            }
        }
        if (envBase != null || envKey != null) {
            String url = envBase == null ? ""
                    : (envBase.contains("://") ? envBase : "https://" + envBase);
            Draft d = new Draft();
            d.name = url.isEmpty() ? "" : siteNameOf(url);
            d.api = envApi != null ? envApi : (url.isEmpty() ? "chat" : apiOfUrl(url));
            d.baseUrl = url.isEmpty() ? "" : baseOfUrl(url);
            d.placeholderKey = envKey != null && STAND_IN.matcher(envKey).find()
                    ? envKey : null;
            d.key = d.placeholderKey == null && envKey != null ? envKey : "";
            d.model = envModel;
            d.note = "已从环境变量识别";
            return d;
        }

        // 普通文本：URL + Key
        Matcher um = URL_RE.matcher(text);
        String url = null;
        String rest = text;
        if (um.find()) {
            url = trimTail(um.group());
            rest = text.substring(0, um.start()) + " " + text.substring(um.end());
        }
        String key = "";
        Matcher lm = Pattern.compile(
                "(?:key|token|secret|密钥|令牌|秘钥)\\s*[:=]?\\s*[\"'`]?([A-Za-z0-9][\\w.\\-~+/=]{11,})",
                Pattern.CASE_INSENSITIVE).matcher(rest);
        if (lm.find()) {
            key = lm.group(1);
        } else {
            for (String word : rest.split("[\\s\"'`,，;；|]+")) {
                String x = word.replaceAll("^[^A-Za-z0-9_-]+|[^A-Za-z0-9_-]+$", "");
                boolean looks = (Pattern.compile("^(sk|ak|pk|rk|cr|ms|tp|fk|key)[-_]",
                        Pattern.CASE_INSENSITIVE).matcher(x).find() && x.length() >= 12)
                        || (x.matches("[A-Za-z0-9][\\w.\\-]{31,}")
                        && x.matches(".*[0-9].*") && x.matches(".*[a-z].*"));
                if (looks) { key = x; break; }
            }
        }
        if (url == null && key.isEmpty()) return null;
        if (url != null && key.isEmpty()
                && !Pattern.compile("/(chat/completions|responses|messages)$")
                .matcher(url.replaceAll("/+$", "")).find()) {
            return null;
        }
        Draft d = new Draft();
        d.name = url != null ? siteNameOf(url) : "";
        d.api = url != null ? apiOfUrl(url) : "chat";
        d.baseUrl = url != null ? baseOfUrl(url) : "";
        d.placeholderKey = !key.isEmpty() && STAND_IN.matcher(key).find() ? key : null;
        d.key = d.placeholderKey == null ? key : "";
        d.note = url != null && !key.isEmpty() ? "已拆分地址与 Key"
                : url != null ? "已识别地址，还差 Key"
                : "已识别 Key，还差地址（或选一个预设填）";
        return d;
    }

    private static String getIgnoreCase(Map<String, String> map, String key) {
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }

    private static String trimTail(String s) {
        int end = s.length();
        while (end > 0 && "),;.'\"".indexOf(s.charAt(end - 1)) >= 0) end--;
        return s.substring(0, end);
    }
}
