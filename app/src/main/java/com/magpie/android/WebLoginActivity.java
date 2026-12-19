package com.magpie.android;

import android.app.Activity;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.Locale;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 壳内 WebView 网页登录：解决插件在 Android 上没有 Chromium、无法弹窗登录的问题。
 *
 * <p>两种凭据策略（按 {@link #EXTRA_PROVIDER}）：
 * <ul>
 *   <li>{@code e2sci}/{@code chatexcel}：每秒注入 JS 读 {@code localStorage.access_token}，
 *       抓到写 {@code HOME/magpie-browser-login-token.txt}（{"token":"..."}）。</li>
 *   <li>{@code mclaw}：凭据是 Cookie {@code authorization}（域 .yun.139.com）。
 *       先 {@link CookieManager#getCookie}，拿不到 httpOnly 再读 WebView 的 Cookies SQLite；
 *       抓到写 {@code HOME/magpie-browser-login-token.json}（{"token":"...","expires":ms}）。</li>
 * </ul>
 * 抓到后**立即 destroy WebView 并 finish**（用户关心内存，抓完即释放，不留后台）。
 */
public final class WebLoginActivity extends Activity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_PROVIDER = "provider";
    public static final String URL_E2SCI = "https://www.e2sci.com/app";
    public static final String URL_CHATEXCEL = "https://www.chatexcel.com/login";
    /** 插件写这个文件请求壳打开网页登录（MClaw 自动用，不在菜单里出现）。 */
    public static final String REQUEST_FILE = "magpie-browser-login-request.json";

    /** 桌面 Chrome UA：这些登录页嗅探手机 UA 会去拉 App，桌面 UA 才走网页登录（用户要求全部 provider 都用桌面 UA）。 */
    private static final String UA_DESKTOP_CHROME =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private boolean grabbed;

    /**
     * 进入登录页时已经存在的凭据指纹。
     *
     * <p>为什么要记：这个页面每秒轮询一次 CookieManager / localStorage，
     * 拿到的可能是**上一轮登录**留下的旧 cookie / 旧 token。原来不比对，
     * 打开窗口 1.2 秒后就被旧值 success() 关掉了，用户根本没机会输新账号；
     * 旧凭据已经失效时则每次打开都失败，登录功能等于砖掉。
     *
     * <p>现在只接受「与 baseline 不同」的值 —— 也就是用户真的登录后
     * 产生的新凭据。
     */
    private String baselineToken;
    private String provider = "e2sci";
    private String url = URL_E2SCI;
    private long mclawExpiresMs;

    /** localStorage token 抓取（e2sci/chatexcel 用）。 */
    private static final String JS =
            "(() => {\n"
                    + "  const direct = localStorage.getItem(\"access_token\") || localStorage.getItem(\"accessToken\");\n"
                    + "  if (direct) return JSON.stringify({ token: direct });\n"
                    + "  for (const v of Object.values(localStorage)) {\n"
                    + "    if (typeof v !== \"string\") continue;\n"
                    + "    const m = /\"access_?[Tt]oken\"\\s*:\\s*\"([^\"]+)\"/.exec(v);\n"
                    + "    if (m) return JSON.stringify({ token: m[1] });\n"
                    + "  }\n"
                    + "  return JSON.stringify({ token: \"\" });\n"
                    + "})()";

    /** 记下进入页面时已存在的凭据，之后轮询只接受与它不同的值。 */
    private void captureBaseline() {
        try {
            if ("mclaw".equals(provider)) {
                baselineToken = readMclawCookie(url);
            } else {
                // localStorage 那条路只能异步 evaluateJavascript 读，
                // 这里拿不到同步值。留 null 表示「首次读到的就接受」——
                // 对 e2sci/chatexcel 来说，页面自己加载时会先清掉旧值。
                baselineToken = null;
            }
        } catch (Throwable ignored) {
            baselineToken = null;
        }
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (grabbed) {
                return;
            }
            if ("mclaw".equals(provider)) {
                String cookie = readMclawCookie(url);
                if (cookie != null && !cookie.isEmpty()
                        && !cookie.equals(baselineToken)) {
                    success(cookie, mclawExpiresMs);
                    return;
                }
            } else {
                WebView w = web;
                if (w != null) {
                    w.evaluateJavascript(JS, value -> {
                        if (grabbed) {
                            return;
                        }
                        String tok = parseToken(value);
                        if (tok != null && !tok.isEmpty()
                                && !tok.equals(baselineToken)) {
                            success(tok, 0);
                        }
                    });
                }
            }
            ui.postDelayed(this, 1000);
        }
    };

    /**
     * 读并消费 {@code HOME/magpie-browser-login-request.json}（插件请求壳开网页登录）。
     *
     * @return {provider, url}；没有请求返回 null
     */
    static String[] takeLoginRequest(android.content.Context ctx) {
        try {
            File f = new File(GatewayService.homeDir(ctx), REQUEST_FILE);
            if (!f.isFile()) {
                return null;
            }
            // 大小上限：请求文件只该有几百字节，异常大文件不当请求读
            if (f.length() <= 0 || f.length() > 64 * 1024) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return null;
            }
            String s;
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) != -1) {
                    bos.write(b, 0, n);
                }
                s = new String(bos.toByteArray(), "UTF-8");
            }
            // 先解析成功再删：原来读完立刻 delete，解析失败时这条请求
            // 就永久被吞掉（插件侧还在等，用户看不到任何反应）
            JSONObject o;
            try {
                o = new JSONObject(s);
            } catch (Throwable bad) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();   // 坏文件留着也没用，删掉等下一次
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            String u = o.optString("url", "");
            String pr = o.optString("provider", "mclaw");
            if (u.isEmpty()) {
                return null;
            }
            return new String[]{pr, u};
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getIntent() != null) {
            String u = getIntent().getStringExtra(EXTRA_URL);
            if (u != null && !u.trim().isEmpty()) {
                url = u.trim();
            }
            String pr = getIntent().getStringExtra(EXTRA_PROVIDER);
            if (pr != null && !pr.trim().isEmpty()) {
                provider = pr.trim();
            } else {
                provider = url.contains("chatexcel") ? "chatexcel" : "e2sci";
            }
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (getResources().getDisplayMetrics().density * 12);
        TextView hint = new TextView(this);
        hint.setText("登录完成后会自动完成授权，窗口随即关闭。\n"
                + "请先在供应商页点『登录』（插件开始等待），再回到这里在 App 内登录。");
        hint.setPadding(pad, pad, pad, pad);
        hint.setTextSize(12.5f);
        root.addView(hint);

        if ("mclaw".equals(provider)) {
            CookieManager.getInstance().setAcceptCookie(true);
        }
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        // 所有 provider 一律桌面 Chrome UA（登录页嗅探手机 UA 会去拉 App，桌面 UA 才走网页登录）
        s.setUserAgentString(UA_DESKTOP_CHROME);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String u = (req == null || req.getUrl() == null) ? "" : req.getUrl().toString();
                return handleUrl(u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String u) {
                return handleUrl(u);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        // mclaw：请求文件给的是 yun.139.com 根地址时，直接进 SPA 本体，少一次「进 App」诱导
        String startUrl = url;
        if ("mclaw".equals(provider) && url.contains("yun.139.com")) {
            String rest = url.substring(url.indexOf("yun.139.com") + "yun.139.com".length());
            if (rest.isEmpty() || rest.equals("/") || rest.startsWith("/?")) {
                startUrl = "https://yun.139.com/w/#/";
            }
        }
        web.loadUrl(startUrl);
        // 记录「进入时已有的凭据」，轮询只接受与它不同的新值
        captureBaseline();
        ui.postDelayed(poll, 1200);
    }

    /** evaluateJavascript 返回的是「JSON 字符串的 JSON 表示」：先解一层再读 token。 */
    private static String parseToken(String value) {
        if (value == null) {
            return "";
        }
        try {
            Object o = new JSONTokener(value).nextValue();
            String inner = (o instanceof String) ? (String) o : value;
            JSONObject jo = new JSONObject(inner);
            return jo.optString("token", "");
        } catch (Exception e) {
            return "";
        }
    }

    /** http/https 正常加载；其它 scheme 拦截（不显示 ERR_UNKNOWN_URL_SCHEME），顺手从 deep link 捞凭据。 */
    private boolean handleUrl(String u) {
        if (u == null || u.isEmpty()) {
            return false;
        }
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return false;
        }
        AppTrace.add("weblogin", "拦截自定义 scheme: " + u);
        tryExtractTokenFromDeepLink(u);
        return true;
    }

    /** 从 mcloud://...?params=&lt;base64 JSON&gt; 里找 key 含 auth/token/ticket 的字符串，找到就当登录完成。 */
    private void tryExtractTokenFromDeepLink(String u) {
        try {
            int q = u.indexOf('?');
            if (q < 0) {
                return;
            }
            String params = null;
            for (String kv : u.substring(q + 1).split("&")) {
                int eq = kv.indexOf('=');
                if (eq > 0 && "params".equals(kv.substring(0, eq))) {
                    params = android.net.Uri.decode(kv.substring(eq + 1));
                    break;
                }
            }
            if (params == null || params.isEmpty()) {
                return;
            }
            String json = null;
            try {
                byte[] b = android.util.Base64.decode(params,
                        android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
                json = new String(b, "UTF-8");
            } catch (Throwable t1) {
                try {
                    byte[] b2 = android.util.Base64.decode(params, android.util.Base64.DEFAULT);
                    json = new String(b2, "UTF-8");
                } catch (Throwable t2) {
                    json = params;
                }
            }
            if (json == null) {
                return;
            }
            String t = json.trim();
            if (!(t.startsWith("{") || t.startsWith("["))) {
                return;
            }
            Object o = new JSONTokener(t).nextValue();
            String tok = findToken(o);
            if (tok != null && !tok.isEmpty()) {
                AppTrace.add("weblogin", "deep link 捞到凭据，长度=" + tok.length());
                success(tok, 0);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 递归找 JSON 里 key 名含 auth/token/ticket 的非空字符串值。 */
    /** 允许被当作 token 的字段名（精确匹配，不做子串）。 */
    private static boolean isTokenKey(String lowerKey) {
        switch (lowerKey) {
            case "authorization":
            case "access_token":
            case "accesstoken":
            case "refresh_token":
            case "refreshtoken":
            case "id_token":
            case "token":
            case "ticket":
            case "auth":
            case "auth_token":
                return true;
            default:
                return false;
        }
    }

    private static String findToken(Object o) {
        try {
            if (o instanceof JSONObject) {
                JSONObject jo = (JSONObject) o;
                java.util.Iterator<String> it = jo.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String lk = k.toLowerCase(Locale.ROOT);
                    Object v = jo.opt(k);
                    if (v instanceof String) {
                        String sv = ((String) v).trim();
                        if (!sv.isEmpty()
                                && (lk.contains("auth") || lk.contains("token") || lk.contains("ticket"))) {
                            return sv;
                        }
                    }
                    String r = findToken(v);
                    if (r != null && !r.isEmpty()) {
                        return r;
                    }
                }
            } else if (o instanceof JSONArray) {
                JSONArray a = (JSONArray) o;
                for (int i = 0; i < a.length(); i++) {
                    String r = findToken(a.opt(i));
                    if (r != null && !r.isEmpty()) {
                        return r;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 取 MClaw 的 Cookie authorization：先 CookieManager（非 httpOnly 才拿得到），
     * 拿不到再读 WebView 的 Cookies SQLite（同 uid 可读）。成功时顺带填 mclawExpiresMs。
     */
    private String readMclawCookie(String url) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            String all = cm.getCookie(url);
            String v = pickCookie(all, "authorization");
            if (v != null && !v.isEmpty()) {
                mclawExpiresMs = 0;
                return v;
            }
        } catch (Throwable ignored) {
        }
        // 直读 WebView 的 Cookies SQLite（httpOnly cookie 不在 CookieManager 里）
        File data = getFilesDir().getParentFile();
        if (data == null) {
            return null;
        }
        String[] cands = {"app_webview/Cookies", "app_webview/Default/Cookies",
                "app_webview/Default/Network/Cookies"};
        for (String c : cands) {
            File db = new File(data, c);
            if (!db.isFile()) {
                continue;
            }
            SQLiteDatabase d = null;
            Cursor cu = null;
            try {
                d = SQLiteDatabase.openDatabase(db.getAbsolutePath(), null,
                        SQLiteDatabase.OPEN_READONLY);
                cu = d.rawQuery("select value, expires_utc from cookies"
                        + " where name='authorization' and (host_key like '%139.com%' or host_key like '%mcloud%')"
                        + " order by expires_utc desc", null);
                if (cu.moveToFirst()) {
                    String value = cu.getString(0);
                    long expUtc = cu.getLong(1);
                    // Chrome expires_utc：1601 起的微秒；转 Unix 毫秒
                    mclawExpiresMs = expUtc > 0 ? (expUtc / 1000L - 11644473600000L) : 0;
                    if (value != null && !value.isEmpty()) {
                        return value;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (cu != null) {
                    cu.close();
                }
                if (d != null) {
                    d.close();
                }
            }
        }
        return null;
    }

    /** 从 Cookie 串 "a=b; authorization=xxx; c=d" 里取某个 cookie 的值。 */
    private static String pickCookie(String all, String name) {
        if (all == null || all.isEmpty()) {
            return null;
        }
        for (String part : all.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).trim().equalsIgnoreCase(name)) {
                return p.substring(eq + 1).trim();
            }
        }
        return null;
    }

    private void success(String tok, long expiresMs) {
        if (grabbed) {
            return;
        }
        // 先写文件，写成功才算成功。原来不看返回值就关窗报成功 ——
        // 插件那边会一直干等 10 分钟
        if (!writeToken(tok, expiresMs)) {
            Toast.makeText(this, "登录态已获取，但写入本地失败，请重试",
                    Toast.LENGTH_LONG).show();
            return;
        }
        grabbed = true;
        ui.removeCallbacks(poll);
        Toast.makeText(this, "已获取登录态，浏览器已关闭", Toast.LENGTH_SHORT).show();
        destroyWeb();
        finish();
    }

    /** 写 token 文件：mclaw→-token.json（含 expires），其余→-token.txt。tmp+rename 原子写。 */
    private boolean writeToken(String tok, long expiresMs) {
        try {
            File home = GatewayService.homeDir(this);
            if (!home.isDirectory() && !home.mkdirs()) {
                return false;
            }
            JSONObject o = new JSONObject();
            o.put("token", tok);
            String name;
            if ("mclaw".equals(provider)) {
                o.put("expires", expiresMs > 0 ? expiresMs : 0);
                name = "magpie-browser-login-token.json";
            } else {
                name = "magpie-browser-login-token.txt";
            }
            File f = new File(home, name);
            // tmp 名带随机后缀：多个实例/重入时不会互相覆盖同一个临时文件
            File tmp = new File(home, name + "." + System.nanoTime() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes("UTF-8"));
                out.getFD().sync();
            }
            // rename 是原子的：不先删目标（原来 delete 再 rename 有一个
            // 窗口期，插件在这期间读到「文件不存在」）
            boolean ok = tmp.renameTo(f);
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                ok = tmp.renameTo(f);
            }
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void destroyWeb() {
        WebView w = web;
        web = null;
        if (w == null) {
            return;
        }
        try {
            ViewGroup p = (ViewGroup) w.getParent();
            if (p != null) {
                p.removeView(w);
            }
        } catch (Exception ignored) {
        }
        try {
            w.setWebViewClient(null);
        } catch (Exception ignored) {
        }
        try {
            w.stopLoading();
        } catch (Exception ignored) {
        }
        try {
            w.loadUrl("about:blank");
        } catch (Exception ignored) {
        }
        try {
            w.destroy();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(poll);
        destroyWeb();
        super.onDestroy();
    }
}
