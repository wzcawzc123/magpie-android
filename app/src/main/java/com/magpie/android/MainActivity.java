package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.database.Cursor;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebChromeClient.FileChooserParams;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.PopupMenu;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * magpie's window on a phone: a WebView pointed at the Web UI the gateway
 * process serves on its own loopback port, with the page's API, the model
 * picker and the agent keys all behind it.

 * Nothing in here knows anything about magpie's internals — the Activity
 * only polls a TCP port and loads an URL, so a newer magpie needs no change
 * to the wrapper.
 */
public class MainActivity extends Activity implements MenuSheet.Host, ChromeLoginSheet.Host {

    /** 上一次返回键的弹层判定还没回结果，挡住连按。 */
    private boolean overlayBusy = false;

    private static final String TAG = "MagpieActivity";

    /** 打开时直接落到哪一页（"plugins" / "providers" / "usage" …）。 */
    static final String EXTRA_VIEW = "view";
    /** 从网页界面退出/切走时的时间戳：原生首页据此判断「从网页返回」要强刷。 */
    public static volatile long webReturnAt = 0;
    private static final int REQ_SETTINGS = 1;
    private static final int REQ_FILE = 2;
    private static final int REQ_UPDATE = 3;
    /** 导入本地插件：SAF 选文件夹。 */
    /** 自动查更新的间隔：一天问一次就够了，别每次开 App 都跑流量。 */
    private static final long AUTO_CHECK_EVERY = 24L * 60 * 60 * 1000;

    private WebView web;
    /** 当前页面是否内部页（magpie 网页），用于 JS 桥只对内部页开放。 */
    private volatile boolean lastInternal = false;
    private View overlay;
    private TextView statusTitle;
    private TextView statusBody;
    private Button retry;
    private Button showLog;
    private Button statusSettings;
    private ScrollView overlayScroll;

    // 顶栏卡片
    private View webCard;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Set<String> internalHosts = new HashSet<>();

    private volatile boolean loaded;
    private volatile boolean polling;
    private volatile ValueCallback<Uri[]> fileCallback;
    /** 文件选择器是否已经在前台：防止同时弹出两个 chooser 抢同一个回调。 */
    private volatile boolean fileChooserActive;

    /** 「跳转到某页」的轮次号与待撤销的定时任务：页面重载/销毁时整体作废。 */
    private int jumpGen;
    private final java.util.ArrayList<Runnable> jumpTasks = new java.util.ArrayList<>();
    /** 重建 WebView 期间挡住重复回调，别一次死两个进程建出三个页面。 */
    private volatile boolean webRebuilding;
    /** 上次看到的 MagpieApi 自愈时间戳：变了就重载 WebView。 */
    private long lastSeenHealAt;
    /** Activity 不可见后，按设置延迟释放 WebView；不碰 GatewayService。 */
    private boolean appInBackground;
    private boolean webReleased;
    private final Runnable releaseWebTask = this::releaseWebForBackground;

    // ------------------------------------------------------------------

    /** 当前 APK 是否 debuggable（等价于 BuildConfig.DEBUG，手工构建也能用）。 */
    private boolean isDebuggableBuild() {
        try {
            return (getApplicationInfo().flags
                    & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        } catch (Throwable t) {
            return false;   // 拿不到就当发布版，宁可不给调试
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        DiagServer.currentActivity = this; // 供诊断端口 /views 抓视图树
        Prefs.webKey(this);
        setContentView(R.layout.activity_main);
        // 按设置决定是否从系统「最近任务」隐藏（防手滑划掉）
        NativeHome.applyHideFromRecents(this, Prefs.hideFromRecents(this));

        web = findViewById(R.id.web);
        overlay = findViewById(R.id.overlay);
        overlayScroll = findViewById(R.id.overlay);
        statusTitle = findViewById(R.id.status_title);
        statusBody = findViewById(R.id.status_body);
        retry = findViewById(R.id.status_retry);
        showLog = findViewById(R.id.status_show_log);
        statusSettings = findViewById(R.id.status_settings);
        webCard = findViewById(R.id.web_card);

        statusBody.setMovementMethod(new ScrollingMovementMethod());

        setupImmersive();
        applyTheme();

        setupWebView(savedInstanceState);

        retry.setOnClickListener(v -> startGatewayAndWait());
        showLog.setOnClickListener(v -> showLog());
        statusSettings.setOnClickListener(v -> openSettings());

        startGatewayAndWait();
        // 更新检查、后台保活引导、Marvis / 插件导入等壳侧动作都在原生主界面做
    }

    // ------------------------------------------------------------------
    // 沉浸：状态栏/导航栏透明，内容铺到屏幕边
    // ------------------------------------------------------------------

    private void setupImmersive() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        applySystemBars(M3.current(this)[M3.SURFACE]);

        // 没有壳顶栏了：WebView 直接让出状态栏，底部让出导航条。
        //
        // 这里必须用 WindowInsets 的真实值，不能用反射来的 status_bar_height /
        // navigation_bar_height：那些资源值是「三键导航」的固定高度（48dp = 132px），
        // 手势导航下系统条实际只有 16dp（44px），按 48dp 留就会在底栏下面多出
        // 约 32dp 的空白（用户实测「底栏和导航条离太远」）。
        // insets 由系统按当前导航方式给出，旋转/分屏/切三键也会自动更新。
        installInsetsPadding();
    }

    /** 用真实 WindowInsets 给 WebView 区域和错误页留系统栏空间。 */
    private void installInsetsPadding() {
        final View target = webCard;
        if (target == null) {
            int sb = barHeight("status_bar_height");
            int nav = barHeight("navigation_bar_height");
            overlay.setPadding(0, sb, 0, nav);
            return;
        }
        // 先按老办法铺一次兜底：万一 listener 因为窗口还没 attach 而不触发，
        // 界面至少是正确的（只是底部可能多留一点），不会压到系统条下面。
        int sbf = barHeight("status_bar_height");
        int navf = barHeight("navigation_bar_height");
        target.setPadding(0, sbf, 0, navf);
        if (overlay != null) {
            overlay.setPadding(0, sbf, 0, navf);
        }
        target.setOnApplyWindowInsetsListener((v, ins) -> {
            applyBarInsets(ins);
            return ins;
        });
        target.requestApplyInsets();
        // listener 在「窗口还没 attach」时不会回调，这里主动读一次；
        // onResume 还会再读，覆盖旋转/分屏/切导航方式的情况。
        applyInsetsNow();
    }

    /** 主动从当前窗口读一次 insets（不依赖 listener 是否触发）。 */
    private void applyInsetsNow() {
        if (webCard == null) {
            return;
        }
        try {
            android.view.WindowInsets ins =
                    getWindow().getDecorView().getRootWindowInsets();
            if (ins != null) {
                applyBarInsets(ins);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 按「WindowInsets − 网页 env」算出真正该由壳补的留白。 */
    private void applyBarInsets(android.view.WindowInsets ins) {
        if (webCard == null) {
            return;
        }
        int[] r = systemBarInsets(ins);
        // 极少数 ROM 会给 0：退回反射值，宁可多留也不要压在系统条下面。
        if (r[0] <= 0) {
            r[0] = barHeight("status_bar_height");
        }
        if (r[3] <= 0) {
            r[3] = barHeight("navigation_bar_height");
        }
        int top = r[0];
        int bottom = r[3];
        // 减去网页已经用 env() 留掉的那部分，保证「网页 + 壳」加起来只有一份。
        if (envTopCss >= 0) {
            top = Math.max(0, r[0] - Math.round(envTopCss * density()));
        }
        if (envBottomCss >= 0) {
            bottom = Math.max(0, r[3] - Math.round(envBottomCss * density()));
        }
        android.util.Log.i("MagpieInsets",
                "insets t=" + r[0] + " b=" + r[3] + " | env t=" + envTopCss + " b=" + envBottomCss
                        + " | pad t=" + top + " b=" + bottom);
        webCard.setPadding(r[1], top, r[2], bottom);
        if (overlay != null) {
            overlay.setPadding(r[1], r[0], r[2], r[3]);   // 错误页不认 env，用全额
        }
    }

    /**
     * 系统栏真实占位（px）：{top, left, right, bottom}。
     *
     * <p>只用 systemBars / stable inset，**不含输入法**——键盘弹出交给
     * adjustResize 缩窗口，这里再算一次 IME 高度就会双份。
     */
    private static int[] systemBarInsets(android.view.WindowInsets ins) {
        if (ins == null) {
            return new int[]{0, 0, 0, 0};
        }
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = ins.getInsets(
                    android.view.WindowInsets.Type.systemBars());
            return new int[]{i.top, i.left, i.right, i.bottom};
        }
        return new int[]{ins.getStableInsetTop(), ins.getStableInsetLeft(),
                ins.getStableInsetRight(), ins.getStableInsetBottom()};
    }

    /** 系统栏高度（给别的界面复用，避免各自反射一遍）。 */
    static int barHeightOf(android.content.Context ctx, String name) {
        int id = ctx.getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? ctx.getResources().getDimensionPixelSize(id)
                : Math.round(24 * ctx.getResources().getDisplayMetrics().density);
    }

    private int barHeight(String name) {
        int id = getResources().getIdentifier(name, "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private float density() {
        return getResources().getDisplayMetrics().density;
    }

    // ------------------------------------------------------------------
    // 外观：莫奈取色 / 自定义背景色
    // ------------------------------------------------------------------

    static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg2 = (b >> 8) & 0xff, bb = b & 0xff;
        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg2 - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        return Color.rgb(r, g, bl);
    }

    static boolean darkColor(int c) {
        double lum = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0;
        return lum < 0.5;
    }

    /** 一块 M3 圆角底。 */
    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    /** M3 filled tonal 按钮：secondary container 底 + on-secondary container 字。 */
    private void tonalButton(Button b, int[] s) {
        b.setBackground(rounded(s[M3.SECONDARY_CONTAINER], 20));
        b.setTextColor(s[M3.ON_SECONDARY_CONTAINER]);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setPadding(dp(24), dp(12), dp(24), dp(12));
    }

    /**
     * 只给错误页上色：整个界面就是一个 WebView，magpie 自己的配色由它决定，
     * 壳不越权改。
     */
    private void applyTheme() {
        int[] s = M3.current(this);
        int surface = s[M3.SURFACE];

        // 网页已经报过主题色时用它：onResume 重跑 applyTheme 不会把状态栏跳回壳底色。
        int page = webThemeColor != 0 ? webThemeColor : surface;
        findViewById(R.id.root).setBackgroundColor(page);
        if (webCard != null) {
            webCard.setBackgroundColor(page);
        }
        overlay.setBackgroundColor(surface);   // 错误页始终用壳底色

        applySystemBars(page);

        statusTitle.setTextColor(s[M3.ON_SURFACE]);
        statusBody.setTextColor(s[M3.ON_SURFACE_VARIANT]);
        tonalButton(retry, s);
        tonalButton(showLog, s);
        tonalButton(statusSettings, s);
    }

    /** 网页最近一次上报的 --bg；0 = 还没报过（用壳主题色兜底）。 */
    private int webThemeColor = 0;

    /** 已经为「登录页」自动重载过几次；最多两次，避免死循环。 */
    private int signInRetries;

    /**
     * 网页自己用 env(safe-area-inset-*) 留了多少（CSS px，-1 = 还没报）。
     *
     * <p>这个值必须减掉：magpie 的 app.css 里
     * {@code body.web:not(.panel){--tabbar:calc(50.5px + env(safe-area-inset-bottom))}}、
     * {@code .top{padding-top:calc(6px + env(safe-area-inset-top))}}，
     * 网页已经在算系统条了。壳再按 WindowInsets 全额补一遍就是双份——
     * 用户看到的「底栏离导航条太远」正是这么来的。
     */
    private float envTopCss = -1f;
    private float envBottomCss = -1f;

    /**
     * 网页主题色变化：同步 WebView 背后的底色 + 状态栏/导航栏图标明暗。
     *
     * <p>为什么读的是 CSS 变量 {@code --bg} 而不是 {@code getComputedStyle(body).backgroundColor}：
     * magpie 的 app.css 从不给 body 画背景（只有 body.panel 才画），body 的 computed
     * background 是 {@code rgba(0,0,0,0)}。按颜色解析会得到纯黑，把壳和状态栏全涂黑
     * ——PR #4 就栽在这里。
     */
    private void applyWebThemeColor(String cssColor) {
        int color = parseCssColor(cssColor);
        if (color == 0) {
            return;   // 透明/解析失败：保持现状，绝不拿黑顶上去
        }
        webThemeColor = color;
        findViewById(R.id.root).setBackgroundColor(color);
        if (webCard != null) {
            webCard.setBackgroundColor(color);
        }
        applySystemBars(color);
    }

    /**
     * 解析 #rgb / #rrggbb / #rrggbbaa / rgb() / rgba()；无法解析或 alpha≈0 返回 0。
     *
     * <p>alpha 这一条是刻意加的：透明色当成颜色用会把界面涂黑。
     */
    private static int parseCssColor(String s) {
        if (s == null) {
            return 0;
        }
        s = s.trim();
        if (s.isEmpty()) {
            return 0;
        }
        try {
            if (s.startsWith("#")) {
                String h = s.substring(1);
                if (h.length() == 3) {
                    h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1)
                            + h.charAt(2) + h.charAt(2);
                }
                if (h.length() == 8) {
                    int a = Integer.parseInt(h.substring(6, 8), 16);
                    if (a <= 2) {
                        return 0;
                    }
                    h = h.substring(0, 6);
                }
                return h.length() == 6
                        ? Color.rgb(Integer.parseInt(h.substring(0, 2), 16),
                                    Integer.parseInt(h.substring(2, 4), 16),
                                    Integer.parseInt(h.substring(4, 6), 16)) : 0;
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("rgba?\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)"
                            + "(?:\\s*,\\s*([0-9.]+))?")
                    .matcher(s);
            if (m.find()) {
                String a = m.group(4);
                if (a != null && Double.parseDouble(a) <= 0.01) {
                    return 0;
                }
                return Color.rgb(Integer.parseInt(m.group(1)),
                                 Integer.parseInt(m.group(2)),
                                 Integer.parseInt(m.group(3)));
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private static String hex(int c) {
        return String.format("#%06X", 0xFFFFFF & c);
    }




    /** 状态栏/导航栏透明，图标颜色按背景深浅翻。 */
    private void applySystemBars(int pageColor) {
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        boolean light = !darkColor(pageColor);
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }


    @Override
    protected void onResume() {
        super.onResume();
        appInBackground = false;
        DiagServer.currentActivity = this; // 回前台重新登记（WebView 页也能看）
        ui.removeCallbacks(releaseWebTask);
        // 回前台若页面还活着就重新起心跳（幂等：先撤再加，别叠两份）
        ui.removeCallbacks(heartbeat);
        if (loaded && web != null) {
            ui.postDelayed(heartbeat, 15000);
        }
        // 旋转、分屏、三键↔手势切换后重新量一次系统栏（listener 本身也会回调，
        // 这里只是保证从后台回来时也刷新）。
        applyInsetsNow();
        ui.removeCallbacks(loginRequestPoll);
        ui.postDelayed(loginRequestPoll, 500);
        // MagpieApi 自愈成功了（web key 已对齐）→ 用新 ?k= 重新加载 WebView，别停在 Sign in 页
        if (MagpieApi.webHealAt > lastSeenHealAt) {
            lastSeenHealAt = MagpieApi.webHealAt;
            if (web != null && isInternal(web.getUrl())) {
                web.reload();
            }
        }
        if (webReleased && web == null) {
            rebuildWeb(false);
            webReleased = false;
        }
        // 从设置页回来可能换了背景/莫奈色，重画一遍
        applyTheme();
        GatewayService.syncNotification(this, GatewayService.isAlive());
        String patchNote = GatewayService.takePatchNote();
        if (patchNote != null && !patchNote.isEmpty()) {
            Toast.makeText(this, patchNote, Toast.LENGTH_LONG).show();
        }
        if (!loaded && !polling && GatewayService.isAlive()) {
            poll();
        }
    }

    private final Runnable heartbeat = new Runnable() {
        @Override
        public void run() {
            if (!loaded) {
                return;
            }
            if (!GatewayService.isAlive()) {
                showStatus();
            } else {
                ui.postDelayed(this, 15000);
            }
        }
    };

    /** 每秒看插件是否请求壳开网页登录（HOME/magpie-browser-login-request.json）；前台才跑。 */
    private final Runnable loginRequestPoll = new Runnable() {
        @Override
        public void run() {
            if (appInBackground) {
                return;
            }
            String[] r = WebLoginActivity.takeLoginRequest(MainActivity.this);
            if (r != null) {
                startActivity(new Intent(MainActivity.this, WebLoginActivity.class)
                        .putExtra(WebLoginActivity.EXTRA_PROVIDER, r[0])
                        .putExtra(WebLoginActivity.EXTRA_URL, r[1]));
            }
            ui.postDelayed(this, 1000);
        }
    };

    /**
     * 通知点击在 singleTask Activity 已存在时走这里，而不是再创建一个窗口。
     * 只刷新壳状态；不重启网关、不重新 loadUrl，避免打断正在进行的页面操作。
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        GatewayService.syncNotification(this, GatewayService.isAlive());
        // 已经有一扇 MainActivity 在栈上（singleTop）时，若这次带 view，按新 URL 重新加载一次
        String v = sanitizeView(intent == null ? null : intent.getStringExtra(EXTRA_VIEW));
        if (v != null && web != null) {
            loaded = false;
            loadPage();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(heartbeat);
        ui.removeCallbacks(loginRequestPoll);
        webReturnAt = System.currentTimeMillis();
    }

    @Override
    protected void onStop() {
        super.onStop();
        appInBackground = true;
        // 退后台收掉文件选择回调，别让 WebView/页面挂着等结果（否则泄漏/卡死）
        clearFileCallback();
        ui.removeCallbacks(releaseWebTask);
        int minutes = Prefs.webReleaseMinutes(this);
        if (minutes > 0 && !isChangingConfigurations()) {
            long delay = minutes * 60_000L;
            Log.i(TAG, "后台页面释放计时开始：" + minutes + " 分钟");
            ui.postDelayed(releaseWebTask, delay);
        }
    }

    @Override
    protected void onDestroy() {
        // 诊断端口别攥着已销毁的 Activity（会连带整棵 View 树一起泄漏）
        if (DiagServer.currentActivity == this) {
            DiagServer.currentActivity = null;
        }
        webReturnAt = System.currentTimeMillis();
        ui.removeCallbacks(releaseWebTask);
        ui.removeCallbacks(heartbeat);
        clearFileCallback();
        destroyWeb();
        super.onDestroy();
    }

    /** 关掉网页里的二级页面（#modal / 插件自带的弹层）。命中返回 true。 */
    private static final String CLOSE_OVERLAY_JS =
            "(function(){"
                    // magpie 所有二级页面（供应商详情、模型设置、插件详情…）
                    // 全部渲染进同一个静态容器 #modal，由 app.js 的 closeModal() 收尾。
                    + "var m=document.getElementById('modal');"
                    + "if(m&&!m.hidden){"
                    // 用官方函数：它会加 .out 播退场动画、恢复背景、清表单状态、
                    // 动画结束才 hidden=true。自己写 hidden 会留下 out 类和悬挂的
                    // Promise，下次打开时状态互相打架。
                    + "if(typeof closeModal==='function'){closeModal();return '1';}"
                    + "m.hidden=true;return '1';}"
                    // 插件自己造的弹层（不是 #modal）
                    + "var d=document.querySelector('[role=\"dialog\"]:not([hidden]),"
                    + "[aria-modal=\"true\"]');"
                    + "if(!d||!d.getClientRects().length)return '0';"
                    + "var b=d.querySelector('[aria-label*=\"关闭\"],[aria-label*=\"lose\"],"
                    + "[data-close],button.close');"
                    + "if(b){b.click();return '1';}"
                    + "var all=d.querySelectorAll('button');"
                    + "for(var i=0;i<all.length;i++){"
                    + "if(/^(关闭|Close|取消|Cancel)$/.test(all[i].textContent.trim()))"
                    + "{all[i].click();return '1';}}"
                    + "return '0';})()";

    /**
     * 返回键：先试着关网页里的二级页面，没有才走 WebView 历史 / 退出。
     *
     * <p>为什么需要这段：magpie 的二级页面是单页状态（{@code #modal} 的显隐），
     * 打开和关闭都<b>不产生浏览器历史条目</b>，于是 {@code web.canGoBack()} 是 false，
     * 返回键直接落到 {@code super.onKeyDown} → Activity 关闭 → 退回原生界面。
     * 用户看到的就是「弹层还开着，却跳回了 App 主界面」。
     *
     * <p>{@code evaluateJavascript} 是异步的，回调时 key 事件早已返回，所以这里
     * 一律先 {@code return true} 拦下，等脚本告诉结果：没有弹层再自己补一次后退/退出。
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && !overlayBusy) {
            overlayBusy = true;
            try {
                web.evaluateJavascript(CLOSE_OVERLAY_JS, v -> {
                    overlayBusy = false;
                    // evaluateJavascript 返回的是 JSON 字面量：关掉了是 "1"，没关是 "0"
                    String r = v == null ? "" : v.trim().replace("\"", "");
                    boolean closed = "1".equals(r);
                    if (closed) {
                        return;
                    }
                    if (web != null && web.canGoBack()) {
                        web.goBack();
                    } else {
                        finish();
                    }
                });
            } catch (Throwable t) {
                overlayBusy = false;
                if (web.canGoBack()) {
                    web.goBack();
                } else {
                    finish();
                }
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SETTINGS) {
            if (resultCode == RESULT_OK) {
                // 设置页自己会在端口/局域网/更新源变化时重启网关；这里**不再**
                // 重启第二遍 —— 以前两边各重启一次，日志里就是连着两条 exec 启动，
                // 两个进程抢同一个端口，正在跑的请求也被打断。
                loaded = false;
                poll();
            }
        } else if (requestCode == REQ_UPDATE) {
            if (resultCode == RESULT_OK) {
                // 更新页换掉了二进制并重启了网关：丢掉旧页面，等新进程上线
                loaded = false;
                GatewayService.resetState();
                startGatewayAndWait();
            }
        } else if (requestCode == REQ_FILE) {
            fileChooserActive = false;
            ValueCallback<Uri[]> cb = fileCallback;
            fileCallback = null;
            if (cb != null) {
                cb.onReceiveValue(data != null && data.getData() != null
                        ? new Uri[]{data.getData()} : null);
            }
        } else if (requestCode == PluginTools.REQ_PLUGIN_DIR) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                PluginTools.onFolderPicked(this, data.getData(), this::styleDialog);
            }
        } else if (requestCode == FileManager.REQ_IMPORT_FILE) {
            if (resultCode == RESULT_OK && data != null) {
                FileManager.onFilePicked(this, new Ui(this), data.getData());
            }
        } else if (requestCode == BackupCenter.REQ_RESTORE
                || requestCode == BackupCenter.REQ_MAGPIE_RESTORE) {
            // 备份恢复也要能在网页上发起：这两个面板现在就地弹在 MainActivity 上
            if (resultCode == RESULT_OK && data != null) {
                BackupCenter.onPicked(this, requestCode, resultCode, data);
            }
        }
    }

    // ------------------------------------------------------------------
    // WebView
    // ------------------------------------------------------------------

    private void setupWebView(Bundle saved) {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // 网页里的「原生菜单」按钮 → 打开原生菜单（仅内部页可用，见 openNativeMenuFromWeb 二次校验）
        web.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void openNativeMenu() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        openNativeMenuFromWeb();
                    }
                });
            }

            @android.webkit.JavascriptInterface
            public void openE2SciLogin() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        openE2SciLoginFromWeb();
                    }
                });
            }

            /**
             * 网页把 --bg 的实际值报上来，壳据此决定状态栏/导航栏图标的明暗。
             *
             * <p>只动「图标明暗 + WebView 背后的底色」，不动错误页（overlay）——
             * 错误页是原生内容，跟着壳主题走，混进网页色会出现深底深字。
             * 和安全相关的一样，只有内部页才受理。
             */
            /**
             * 网页上报它自己用 env(safe-area-inset-*) 留了多少（CSS px）。
             * 壳按「WindowInsets 减去这个值」来补，避免双份留白。
             */
            @android.webkit.JavascriptInterface
            public void setWebSafeArea(final String topCss, final String bottomCss) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            envTopCss = Float.parseFloat(topCss);
                            envBottomCss = Float.parseFloat(bottomCss);
                        } catch (Exception ignored) {
                            return;
                        }
                        android.util.Log.i("MagpieInsets",
                                "网页 env: top=" + envTopCss + "px bottom=" + envBottomCss + "px");
                        if (webCard != null) {
                            webCard.requestApplyInsets();
                        }
                    }
                });
            }

            @android.webkit.JavascriptInterface
            public void setWebThemeColor(final String cssColor) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!lastInternal || web == null || !isInternal(web.getUrl())) {
                            return;
                        }
                        applyWebThemeColor(cssColor);
                    }
                });
            }
        }, "MagpieAndroid");
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        // 让网页自己的 <meta name="viewport" content="width=device-width"> 生效：
        // useWideViewPort=true = 支持 viewport meta；loadWithOverviewMode=true = 按该宽度铺满屏幕。
        // **不设**这两项时 WebView 退回默认宽视口（约 980px），magpie 网页
        // @media(max-width:760px) 的手机适配不命中，就会出现「App 内是桌面版、底部 tab
        // 挤成一行，浏览器打开却正常」——正是这里必须设的原因。（旧注释把因果写反了。）
        s.setUseWideViewPort(true);
        // 初始关掉 overview：WebView 一开加载的就是 magpie 自己的后台页，
        // 而它有正确的 viewport meta（width=device-width, initial-scale=1）。
        // overview 的「按宽视口布局再缩小铺满」只在页面**没有** viewport meta 时
        // 才帮得上忙；内页被它套上，旧 WebView（安卓 12 以下，组件常年不更新）
        // 会按约 980 CSS px 布局，@media(max-width:760px) 不命中 →
        // 桌面版布局被缩进手机屏，底部 tab 挤成一行。浏览器（新版 Chrome）
        // 自己会补上缺失的 initial-scale，所以只在 App 内复现。
        // 外部页面（插件文档等）在 onPageStarted 里再打开它（见那里）。
        s.setLoadWithOverviewMode(false);
        s.setTextZoom(100);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cm.setAcceptFileSchemeCookies(true);
        }

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                lastInternal = isInternal(url);
                try {
                    // 内页：它自己有正确的 viewport meta，不需要 overview。
                    // 外部/插件页：保留 overview，宽桌面页缩小铺满比横向滚动好。
                    view.getSettings().setLoadWithOverviewMode(!lastInternal);
                } catch (Throwable ignored) {
                }
                if (lastInternal) {
                    hideOverlay();
                }
            }

            /**
             * 页面渲染进程被系统回收（内存压力、长时间后台、渲染崩溃）时，
             * 不接管的话 Android 会把整个 App 一起杀掉 —— 表现为闪退。
             * 返回 true 表示自己处理：丢掉这个 WebView，重建一个再加载。
             */
            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    return false;
                }
                boolean crashed = detail != null && detail.didCrash();
                Log.w(TAG, "WebView 渲染进程结束（didCrash=" + crashed + "），准备重建");
                ui.post(() -> rebuildWeb(crashed));
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                if (isInternal(u)) {
                    return false;
                }
                String scheme = schemeOf(u);
                if (!"http".equals(scheme) && !"https".equals(scheme) && !"intent".equals(scheme)) {
                    // javascript:/about:/data:/blob: 是页面自己的动作（复制、下载、
                    // 打开面板都靠它们），交给外部 Activity 会把页面打断；留在
                    // WebView 里由页面自己处理。
                    return false;
                }
                openExternal(u);
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()
                        && isInternal(request.getUrl().toString())) {
                    confirmGatewayDown();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse response) {
                if (request != null && request.isForMainFrame()
                        && isInternal(request.getUrl().toString())
                        && response.getStatusCode() >= 500) {
                    confirmGatewayDown();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isInternal(url)) {
                    loaded = true;
                    lastInternal = true;
                    injectNativeMenuButton();
                    injectAndroidCss();
                    injectViewportFix(view);
                    probeViewportOnce(view);
                    // 记住控制后台最后停留的完整地址（含 ?k=），供菜单「复制上次网页地址」用
                    try {
                        Prefs.setLastWebUrl(MainActivity.this,
                                view != null ? view.getUrl() : url);
                    } catch (Exception ignored) {
                    }
                    hideOverlay();
                    jumpToRequestedView();
                    detectSignInPage();
                    if (!GatewayService.isAlive()) {
                        confirmGatewayDown();
                    } else {
                        ui.postDelayed(heartbeat, 15000);
                    }
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(view.getTitle())
                        .setMessage(message)
                        .setCancelable(false)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle(view.getTitle())
                        .setMessage(message)
                        .setCancelable(false)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                      JsPromptResult result) {
                AlertDialog.Builder b = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(view.getTitle())
                        .setMessage(message)
                        .setCancelable(false);
                final android.widget.EditText input = new android.widget.EditText(MainActivity.this);
                input.setText(defaultValue);
                b.setView(input);
                b.setPositiveButton(android.R.string.ok, (d, w) -> result.confirm(input.getText().toString()));
                b.setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel());
                b.setOnCancelListener(d -> result.cancel());
                // 和全站弹窗统一：白底 + 发丝边 + 大圆角（系统默认是直角白框）
                android.app.AlertDialog promptDlg = b.create();
                Ui.style(MainActivity.this, promptDlg);
                promptDlg.show();
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                                          android.os.Message resultMsg) {
                WebView.HitTestResult hit = view.getHitTestResult();
                String extra = hit == null ? null : hit.getExtra();
                if (extra != null && !extra.isEmpty() && !isInternal(extra)) {
                    String scheme = schemeOf(extra);
                    if ("http".equals(scheme) || "https".equals(scheme) || "intent".equals(scheme)) {
                        openExternal(extra);
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // magpie's page asks for the microphone and the camera for its
                // agent tools; nothing on this device is worth capturing, so
                // the request is answered so it does not sit there forever
                request.deny();
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                                                           GeolocationPermissions.Callback callback) {
                callback.invoke(origin, false, false);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileChooserActive) {
                    // 已经有一个选择器在前台：拒绝这次重复请求，避免两个 chooser 抢回调
                    callback.onReceiveValue(null);
                    return true;
                }
                fileChooserActive = true;
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                // accept 写的是 MIME（"text/plain"）还是扩展名（".md,.txt"）？
                // 扩展名列表不是合法 MIME，setType 后系统选择器要么打不开、要么
                // 什么都选不了（插件页的 accept=".md,.markdown,.txt,.json,.zip"
                // 就踩的这条）。扩展名一律放 */* —— 让用户选任何文件，类型检查由
                // 网页自己的 JS 做（file.name 后缀、file.text() 解析都在页面里）。
                String type = "*/*";
                if (params != null) {
                    String[] mime = params.getAcceptTypes();
                    if (mime != null && mime.length > 0 && mime[0] != null
                            && mime[0].contains("/") && !mime[0].startsWith(".")) {
                        type = mime[0];
                    }
                }
                intent.setType(type);
                try {
                    startActivityForResult(intent, REQ_FILE);
                } catch (Exception e) {
                    Log.w(TAG, "no file picker: " + e);
                    callback.onReceiveValue(null);
                    fileCallback = null;
                    fileChooserActive = false;
                }
                return true;
            }
        });

        web.setDownloadListener((url, userAgent, contentDisposition, mimetype, rowId) -> {
            // the page's own fetch handles its downloads; anything else goes
            // to the browser, which is where a link belongs
            if (isInternal(url)) {
                return;
            }
            openExternal(url);
        });

        web.setPadding(0, 0, 0, 0);
        // 只隐藏滚动条，不禁用网页及其嵌套列表的滚动（PR #4 的 ②，唯一直接可用的一条）。
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        // 只在 debuggable 构建里开远程调试。
        // 原来无条件 true：release 包同样生效，只要接通一台已授权的 USB 电脑，
        // 就能经 DevTools 对全部 WebView（后台 + 登录页共享同一 profile）
        // 执行任意 JS、读 Cookie/localStorage，等于接管后台和第三方登录态。
        // 本项目手工构建、没有 BuildConfig，所以直接读 ApplicationInfo 的标志。
        WebView.setWebContentsDebuggingEnabled(isDebuggableBuild());

        if (saved != null && saved.containsKey("magpie_web_state")) {
            web.restoreState(saved);
        }
    }

    /**
     * 到时只释放页面：不 stop/restart 服务、不碰 magpie ELF、不影响 3425 上的请求。
     * 回到前台时 onResume 发现 web=null，再创建新的 WebView。
     */
    private void releaseWebForBackground() {
        if (!appInBackground || web == null || webRebuilding || isChangingConfigurations()) {
            return;
        }
        Log.i(TAG, "后台超时，释放 WebView；网关继续运行");
        destroyWeb();
        webReleased = true;
    }

    /** 彻底销毁当前 WebView 并置空（后台释放与 Activity 销毁共用，避免泄漏）。 */
    private void destroyWeb() {
        // 页面要销毁/重建：作废所有待跑的跳转重试
        jumpGen++;
        cancelJumpTasks();
        WebView w = web;
        if (w == null) {
            return;
        }
        try {
            ViewGroup parent = (ViewGroup) w.getParent();
            if (parent != null) {
                parent.removeView(w);
            }
        } catch (Exception ignored) {
        }
        try {
            w.setWebViewClient(null);
            w.setWebChromeClient(null);
            w.stopLoading();
            w.destroy();
        } catch (Exception e) {
            Log.w(TAG, "销毁 WebView 失败", e);
        }
        web = null;
    }

    /** 清掉挂起的文件选择回调（退后台/销毁时调用），否则页面/WebView 挂住不释放。 */
    private void clearFileCallback() {
        fileChooserActive = false;
        ValueCallback<Uri[]> cb = fileCallback;
        fileCallback = null;
        if (cb != null) {
            try {
                cb.onReceiveValue(null);
            } catch (Exception ignored) {
            }
        }
    }


    /**
     * 渲染进程没了：旧 WebView 实例已经作废（不能复用），销毁后在同一个
     * FrameLayout 里新建一个，重新绑定客户端再加载页面。
     *
     * <p>不 restoreState —— 页面状态本来就存在那个死掉的渲染进程里，
     * 直接重新加载首页最可靠。网关的数据不受影响。
     */
    private void rebuildWeb(final boolean crashed) {
        if (webRebuilding) {
            return;
        }
        webRebuilding = true;
        try {
            ViewGroup parent = (ViewGroup) webCard;
            try {
                web.setWebViewClient(null);
            } catch (Exception ignored) {
            }
            parent.removeView(web);
            try {
                web.destroy();
            } catch (Exception ignored) {
            }

            web = new WebView(this);
            web.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            parent.addView(web);

            setupWebView(null);
            web.setBackgroundColor(M3.current(this)[M3.SURFACE]);

            loaded = false;
            Toast.makeText(this, crashed ? R.string.web_render_crashed : R.string.web_restarted,
                    Toast.LENGTH_LONG).show();
            if (GatewayService.isAlive()) {
                loadPage();
            } else {
                showStatus();
            }
        } catch (Exception e) {
            Log.e(TAG, "重建 WebView 失败", e);
            loaded = false;
            showStatus();
        } finally {
            webRebuilding = false;
        }
    }

    /**
     * 真正的 magpie 页面 = http(s) + 本机主机 + magpie 自己的端口。
     *
     * <p>复制按钮、下载、剪贴板这些页面内动作会用到 {@code javascript:}、
     * {@code about:}、{@code blob:}、{@code data:} 之类的地址：它们既不该被当成
     * "外部链接"交给系统浏览器，也不该被当成"我们的页面出错"。以前只按 host
     * 判断（这些地址的 host 是空的就落到 else 分支），一次复制就可能把整页顶成
     * 网关错误页。这里把协议和端口都算进来。
     */
    /**
     * 量一次内页的视口参数，写进 AppTrace / 诊断。
     *
     * <p>为什么：安卓 12 以下的旧 WebView（组件常年不更新）会在 overview
     * 模式下按约 980 CSS px 布局，使 {@code @media(max-width:760px)} 不命中，
     * 后台页就变成「桌面版布局缩进手机屏」。这里把 innerWidth /
     * devicePixelRatio / viewport meta / WebView 组件版本记下来：
     * 正常应 innerWidth ≈ 屏幕 CSS 宽（常见 360~430）。
     * 只记一次，避免每次加载都刷日志。
     */
    /**
     * 给内页补全 viewport：只补「缺 initial-scale」或「整个 meta 缺失」的情况。
     *
     * <p>为什么只补不改：magpie 不同版本的页面字符串里两种写法都存在
     * （{@code width=device-width} 和带 {@code initial-scale=1} 的）。
     * 旧版 WebView（安卓 12 以下）碰到缺 initial-scale 的写法会退回
     * 约 980 CSS px 的宽视口，媒体查询不命中 → 桌面版布局挤进手机屏。
     * 已经有 initial-scale 的页面一个字都不动，避免把正常机型改坏。
     */
    private void injectViewportFix(WebView view) {
        if (view == null) {
            return;
        }
        final String js =
                "(function(){try{"
                        + "if(!/Android/i.test(navigator.userAgent))return 'skip';"
                        + "var m=document.querySelector('meta[name=viewport]');"
                        + "if(!m){"
                        + "  m=document.createElement('meta');"
                        + "  m.setAttribute('name','viewport');"
                        + "  m.setAttribute('content','width=device-width, initial-scale=1');"
                        + "  document.head.appendChild(m);"
                        + "  window.dispatchEvent(new Event('resize'));"
                        + "  return 'created';"
                        + "}"
                        + "var c=m.getAttribute('content')||'';"
                        + "if(/initial-scale/i.test(c))return 'ok';"
                        + "m.setAttribute('content', c"
                        + "  + (c.trim()?', ':'') + 'initial-scale=1');"
                        + "window.dispatchEvent(new Event('resize'));"
                        + "return 'patched';"
                        + "}catch(e){return 'fail:'+e;}})()";
        try {
            view.evaluateJavascript(js, value -> {
                if (value != null && !"\"ok\"".equals(value) && !"\"skip\"".equals(value)) {
                    AppTrace.add("webview", "viewport fix: " + value);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private boolean viewportProbed;

    private void probeViewportOnce(WebView view) {
        if (viewportProbed || view == null) {
            return;
        }
        viewportProbed = true;
        final String js =
                "(function(){try{"
                        + "var m=document.querySelector('meta[name=viewport]');"
                        + "var sheets=document.styleSheets, rules=0, sheetsN=sheets.length;"
                        + "for(var i=0;i<sheetsN;i++){try{rules+=sheets[i].cssRules.length}catch(e){}}"
                        + "var bar=document.querySelector('.bar')||document.querySelector('nav');"
                        + "var bs=bar?getComputedStyle(bar):null;"
                        + "var n=bar?bar.querySelectorAll('button,a').length:-1;"
                        + "var first=bar?bar.querySelector('button,a'):null;"
                        + "return 'iw='+window.innerWidth"
                        + "+',dpr='+window.devicePixelRatio"
                        + "+',sw='+screen.width"
                        + "+',vp='+(m?m.getAttribute('content'):'(none)')"
                        + "+',sheets='+sheetsN+'/'+rules"
                        + "+',fine='+matchMedia('(hover:hover) and (pointer:fine)').matches"
                        + "+',coarse='+matchMedia('(pointer:coarse)').matches"
                        + "+',barDisp='+(bs?bs.display+'/'+bs.position+'/'+bs.flexDirection:'(none)')"
                        + "+',barH='+(bar?bar.getBoundingClientRect().height:-1)"
                        + "+',navN='+n"
                        + "+',itemW='+(first?Math.round(first.getBoundingClientRect().width):-1)"
                        + "+',cm='+CSS.supports('color','color-mix(in srgb,red,blue)')"
                        + "+',where='+CSS.supports('selector(:where(a))');"
                        + "}catch(e){return 'probe failed: '+e;}})()";
        try {
            view.evaluateJavascript(js, value -> {
                String pkg = "";
                try {
                    if (Build.VERSION.SDK_INT >= 26) {
                        android.content.pm.PackageInfo pi =
                                android.webkit.WebView.getCurrentWebViewPackage();
                        if (pi != null) {
                            pkg = pi.packageName + "/" + pi.versionName;
                        }
                    }
                } catch (Throwable ignored) {
                }
                String line = "webview viewport: " + value + " pkg=" + pkg;
                AppTrace.add("webview", line);
                Log.i(TAG, line);
            });
            // 第二段：把 .bar 相关的 CSS 规则原文抓出来（只抓一次）
            view.evaluateJavascript(
                    "(function(){try{var out=[],n=0;"
                            + "var sheets=document.styleSheets;"
                            + "for(var i=0;i<sheets.length;i++){var rs=null;"
                            + "try{rs=sheets[i].cssRules}catch(e){continue}"
                            + "if(!rs)continue;"
                            + "for(var j=0;j<rs.length;j++){var r=rs[j];"
                            + "var t=r.cssText||'';"
                            + "if(t.indexOf('.bar')>=0){out.push(t);n++;if(n>=40)break}}"
                            + "if(n>=40)break}"
                            + "var item=document.querySelector('.bar button, .bar a');"
                            + "var kids=item?item.children:[];"
                            + "var info='kids=';"
                            + "for(var k=0;k<kids.length;k++){var cs=getComputedStyle(kids[k]);"
                            + "info+=kids[k].tagName+':'+cs.display+'/'+cs.fontSize+';'}"
                            + "return info+'||RULES||'+out.join('\n');"
                            + "}catch(e){return 'cssprobe failed: '+e;}})()",
                    v2 -> {
                        String l2 = "webview cssprobe: " + v2;
                        if (l2.length() > 3500) {
                            l2 = l2.substring(0, 3500);
                        }
                        AppTrace.add("webview", l2);
                        Log.i(TAG, l2);
                    });
        } catch (Throwable ignored) {
        }
    }

    private boolean isInternal(String url) {
        String scheme = schemeOf(url);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return false;
        }
        String host = hostOf(url);
        if (host.isEmpty()) {
            return false;
        }
        boolean local = host.equals("127.0.0.1") || host.equals("localhost")
                || host.equals("0.0.0.0") || host.equals("::1")
                || host.equals("magpie") || host.endsWith(".magpie")
                || internalHosts.contains(host);
        if (!local) {
            return false;
        }
        int port = portOf(url);
        return port == GatewayService.webPort(this) || port == GatewayService.gatewayPort(this);
    }

    /** 在网页左上角 logo 右侧注入「原生菜单」按钮（单击弹原生菜单；幂等）。 */
    private void injectNativeMenuButton() {
        if (web == null) {
            return;
        }
        String js = "(function(){if(document.getElementById('magpie-native-menu-btn'))return;"
                + "var b=document.createElement('button');b.id='magpie-native-menu-btn';b.type='button';"
                + "b.className='icon';"
                + "b.title='原生菜单';b.setAttribute('aria-label','原生菜单');"
                + "b.innerHTML='<svg viewBox=\"0 0 16 16\" width=\"15\" height=\"15\" aria-hidden=\"true\">'"
                + "+'<path d=\"M2.75 7.2 8 2.75l5.25 4.45V13a.75.75 0 0 1-.75.75H3.5a.75.75 0 0 1-.75-.75Z\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>'"
                + "+'<path d=\"M6.25 13.75v-4h3.5v4\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>'"
                + "+'</svg>';"
                + "b.style.cssText=['position:absolute','left:100%','top:50%','transform:translateY(-50%)',"
                + "'margin-left:2px','width:26px','height:26px','border-radius:7px',"
                + "'background:rgba(128,128,128,0.12)','z-index:2147483647','--wails-draggable:no-drag'].join(';');"
                + "b.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();try{MagpieAndroid.openNativeMenu();}catch(_){ }});"
                + "var brand=document.querySelector('header.top .brand');"
                + "if(brand){brand.style.position='relative';brand.appendChild(b);return;}"
                + "b.style.cssText+='position:fixed;top:8px;right:12px;';"
                + "document.body.appendChild(b);})();";
        try {
            web.evaluateJavascript(js, null);
        } catch (Throwable ignored) {
        }
    }

    /** 去多余空白 + 防 magpie 文字被更新按钮压扁（flex-shrink:0）。 */
    /**
     * 认出 magpie 的 Sign in 页并自愈。
     *
     * <p>为什么要这一步：magpie 在部分内核上不采纳 MAGPIE_WEB_KEY，自己另生成一个
     * key。界面这边如果先用旧 key 把页面加载了，就会落到登录页；而 key 对齐之后
     * 没有任何东西叫 WebView 重载 —— 用户不切后台就永远停在登录框。
     *
     * <p>识别依据（实测）：正常页 {@code body.class} 含 {@code web}
     * （{@code window web masked}）；登录页的 body 没有 class，且有
     * {@code input[type=password]}、正文含 "Sign in"。
     *
     * <p>页面是 JS 渲染的，{@code onPageFinished} 时可能还没画完，所以隔几个时间点
     * 各查一次（0 / 400 / 1200 / 2400ms），任一次命中就处理。
     */
    private void detectSignInPage() {
        final String js = "(function(){try{"
                + "var b=document.body;if(!b)return 'unknown';"
                + "if(b.classList&&b.classList.contains('web'))return 'ok';"
                + "if(document.querySelector('input[type=password]'))return 'signin';"
                + "var t=(b.innerText||'').slice(0,240);"
                + "if(t.indexOf('Sign in')>=0||t.indexOf('Paste the key')>=0)return 'signin';"
                + "return 'unknown';"
                + "}catch(e){return 'unknown';}})();";
        for (long delay : new long[]{0L, 400L, 1200L, 2400L}) {
            ui.postDelayed(() -> {
                WebView w = web;
                if (w == null || isFinishing() || isDestroyed()) {
                    return;
                }
                try {
                    w.evaluateJavascript(js, value -> {
                        if (value == null) {
                            return;
                        }
                        if (value.contains("signin")) {
                            onSignInDetected();
                        } else if (value.contains("ok")) {
                            // 正常页：清掉计数，下次再出问题还能自愈
                            signInRetries = 0;
                        }
                    });
                } catch (Throwable ignored) {
                }
            }, delay);
        }
    }

    /**
     * 确认落在登录页：先把 key 从日志对齐，再用新 key 重载；最多两次。
     *
     * <p>不对齐就直接重载是没用的 —— 同一个 key 再加载一次还是登录页。
     * 所以先 {@link GatewayService#resyncKeyFromLog}，它返回 true 说明 key 变了。
     * 如果 key 本来就是最新的（说明日志里也没有别的 key），重载两次后停在状态页
     * 并说明原因，不再空转。
     */
    private void onSignInDetected() {
        if (signInRetries >= 2) {
            return;
        }
        boolean changed = GatewayService.resyncKeyFromLog(this);
        if (!changed) {
            // key 已经是最新的却还是登录页：可能日志里还没有横幅（magpie 还没打印完）。
            // 等一会儿再看一次，不立刻判失败。
            if (signInRetries == 0) {
                signInRetries++;
                ui.postDelayed(() -> {
                    if (GatewayService.resyncKeyFromLog(this)) {
                        reloadWithCurrentKey();
                    }
                }, 1500);
            }
            return;
        }
        signInRetries++;
        reloadWithCurrentKey();
    }

    /** 用当前 Prefs 里的 key 重新拼 URL 加载（不动网关进程）。 */
    private void reloadWithCurrentKey() {
        WebView w = web;
        if (w == null || isFinishing() || isDestroyed()) {
            return;
        }
        loaded = false;
        lastSeenHealAt = MagpieApi.webHealAt;
        loadPage();
    }

    private void injectAndroidCss() {
        if (web == null) {
            return;
        }
        String js = "(function(){"
                + "if(document.getElementById('magpie-android-css'))return;"
                + "var st=document.createElement('style');"
                + "st.id='magpie-android-css';"
                + "st.textContent=''"
                // 这条以前是给「顶部大块空白」打的补丁，把 .top 的 padding-top 压成 4px。
                // 现在壳按「insets − 网页 env」补偿，网页自己那份 padding 必须留着，
                // 再压成 4px 就会把 header 顶进状态栏（用户实测 12:14 和 magpie 重叠）。
                + "+'body.web .top .brand{flex-shrink:0 !important;}'"
                + "+'body.web .top .actions{flex-shrink:0 !important;}'"
                // 隐藏 DOM 层滚动条（Java 侧 setVerticalScrollBarEnabled 只管 WebView 自身那一层，
                // .view / 代码块这些嵌套滚动容器要靠 CSS）。滚动本身完全保留。
                + "+'html,html *{scrollbar-width:none !important;}'"
                + "+'html::-webkit-scrollbar,html *::-webkit-scrollbar{display:none !important;width:0 !important;height:0 !important;}'"
                // 左右对称 padding：个别 WebView 会谎报一个很大的 env(safe-area-inset-right)，
                // 页面按 max(12px, env(right)) 只给右边加，内容就整体偏左。
                // 只在「左右真的不等」时才加 .magpie-asym-fix 覆盖，正常机型一点不碰
                // （否则会把网页自己的 16px 边距压成 12px——实测过）。
                + "+'@media (max-width:760px){html.magpie-asym-fix body.web .view{padding-left:max(12px,env(safe-area-inset-left)) !important;padding-right:max(12px,env(safe-area-inset-left)) !important;}}'"
                // 顶栏别被长内容挤成两行：允许收缩、强制单行内容区
                + "+'body.web .top{min-width:0 !important;max-width:100% !important;}'"
                + "+'body.web .top .brand{min-width:0 !important;}'"
                + "+'body.web .top .actions{min-width:0 !important;max-width:100% !important;}'"
                // 更新胶囊浮起来：下载标签再长也不会把顶栏撑成第二行
                // （不加 pointer-events:none，保持可点）
                + "+'body.web .update-wrap{position:fixed !important;left:50% !important;top:calc(env(safe-area-inset-top) + 6px) !important;transform:translateX(-50%) !important;z-index:60;min-width:0;max-width:min(86vw,560px);margin:0 !important;}'"
                // 库 / 插件页的吸顶子标题：顶部那条半透明缝补成实色（只影响这两页）
                + "+'body.web #view-library .lib-head,body.web #view-plugins .pm-head{position:sticky !important;top:0 !important;}'"
                + "+'body.web #view-library .lib-head::before,body.web #view-plugins .pm-head::before{opacity:1 !important;top:-16px !important;bottom:-6px !important;background:var(--bg) !important;-webkit-backdrop-filter:none !important;backdrop-filter:none !important;}';"
                + "document.head.appendChild(st);"
                + "})();";
        try {
            web.evaluateJavascript(js, null);
        } catch (Throwable ignored) {
        }
        injectThemeSync();
    }

    /**
     * 主题同步：把页面 {@code --bg} 的实际值报给壳（只做一次，靠 MutationObserver 跟随）。
     *
     * <p>为什么不用轮询：切主题只改 {@code <html data-theme>}，一个属性观察器就够，
     * 不需要 setInterval 去反复读样式。
     */
    private void injectThemeSync() {
        if (web == null) {
            return;
        }
        String js = "(function(){"
                + "if(window.__magpieThemeSync)return;"
                + "window.__magpieThemeSync=true;"
                + "var last='';"
                + "function read(){try{"
                + "var v=getComputedStyle(document.documentElement).getPropertyValue('--bg');"
                + "if(!v)return;v=v.trim();"
                + "if(!v||v===last)return;last=v;"
                + "if(window.MagpieAndroid&&MagpieAndroid.setWebThemeColor)MagpieAndroid.setWebThemeColor(v);"
                + "}catch(e){}}"
                + "read();"
                + "try{new MutationObserver(read).observe(document.documentElement,"
                + "{attributes:true,attributeFilter:['data-theme','style','class']});}catch(e){}"
                + "try{window.addEventListener('resize',read);}catch(e){}"
                // 左右安全区若不等（WebView 谎报），才开修复类；相等就不碰页面 padding。
                + "function asym(){try{"
                + "var p=document.createElement('div');"
                + "p.style.cssText='position:fixed;left:0;top:0;width:0;height:0;visibility:hidden;padding-left:env(safe-area-inset-left);padding-right:env(safe-area-inset-right);';"
                + "(document.body||document.documentElement).appendChild(p);"
                + "var cs=getComputedStyle(p);var l=parseFloat(cs.paddingLeft)||0,r=parseFloat(cs.paddingRight)||0;"
                + "p.remove();"
                + "document.documentElement.classList.toggle('magpie-asym-fix',Math.abs(l-r)>1);"
                + "}catch(e){}}"
                + "asym();"
                + "try{window.addEventListener('resize',asym);}catch(e){}"
                // 把网页自己用 env() 留掉的安全区报给壳：壳按「WindowInsets - 这个值」补，
                // 否则网页和壳各留一份，底栏下面就会空出一截（用户实测）。
                + "function safe(){try{"
                + "var p=document.createElement('div');"
                + "p.style.cssText='position:fixed;left:0;top:0;width:0;height:0;visibility:hidden;padding-top:env(safe-area-inset-top);padding-bottom:env(safe-area-inset-bottom);';"
                + "(document.body||document.documentElement).appendChild(p);"
                + "var cs=getComputedStyle(p);var t=parseFloat(cs.paddingTop)||0,b=parseFloat(cs.paddingBottom)||0;"
                + "p.remove();"
                + "if(window.MagpieAndroid&&MagpieAndroid.setWebSafeArea)MagpieAndroid.setWebSafeArea(''+t,''+b);"
                + "}catch(e){}}"
                + "safe();"
                + "try{window.addEventListener('resize',safe);}catch(e){}"
                + "})();";
        try {
            web.evaluateJavascript(js, null);
        } catch (Throwable ignored) {
        }
    }

    /** JS 桥回调：只有当前是内部页时才打开原生菜单，否则忽略（安全二次校验）。 */
    private void openNativeMenuFromWeb() {
        try {
            if (!lastInternal || web == null || !isInternal(web.getUrl())) {
                return;
            }
            // 直接在网页上盖原生菜单，不跳回 NativeHome
            MenuSheet.show(this, new Ui(this), this);
        } catch (Throwable ignored) {
        }
    }

    /** MenuSheet.Host：优先把动作交给存活的 NativeHome 实例；没有就带 extra 拉起它执行。 */
    @Override
    /**
     * 菜单动作的分发。
     *
     * <p><b>为什么要就地弹</b>：以前这里一律把动作转给 {@link NativeHome}
     * （{@code cur.runMenuAction(...)}），而 NativeHome 通常还活着（只是被网页盖住），
     * 于是它把面板弹在自己身上 —— 用户明明在看 magpie 网页，却被推回了原生界面。
     *
     * <p>现在先试「就地弹」：这些面板本身都是 {@code Dialog} / {@code SheetPanel}，
     * 宿主只需要一个 {@code Activity}，用 MainActivity 完全够。只有真正要跳页面的
     * （检查更新、更新设置）才转发给 NativeHome。
     */
    public void onMenuAction(int group, int index, String title) {
        try {
            if (showLocally(group, index, title)) {
                return;
            }
            NativeHome cur = NativeHome.CURRENT == null ? null : NativeHome.CURRENT.get();
            if (cur != null && !cur.isFinishing() && !cur.isDestroyed()) {
                cur.runMenuAction(group, index, title);
                return;
            }
            Intent i = new Intent(this, NativeHome.class);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            i.putExtra(NativeHome.EXTRA_RUN_MENU_ACTION, group * 1000 + index);
            // 本进程签发一次性 nonce：NativeHome 是 LAUNCHER（必须 exported），
            // 不校验的话任何本机 App 都能发这个 extra 触发菜单动作
            i.putExtra(NativeHome.EXTRA_NONCE, NativeHome.issueNonce());
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 能在网页上直接弹的面板就地弹掉。
     *
     * @return true = 已经就地处理；false = 这一项必须跳到原生页面
     */
    private boolean showLocally(int group, int index, String title) {
        Ui u = new Ui(this);
        switch (group) {
            case 0: // 控制台
                switch (index) {
                    case 0:   // 赞赏作者
                        DonateSheet.show(this, this::styleDialog);
                        return true;
                    case 2:   // 界面主题
                        ThemeSheet.show(this, u);
                        return true;
                    default:
                        return false;
                }
            case 2: // 插件
                switch (index) {
                    case 0:   // 导入本地插件（走系统文件夹选择器，回来由 onActivityResult 接）
                        PluginTools.pickFolder(this);
                        return true;
                    case 1:   // 插件 Chrome 登录
                        ChromeLoginSheet.show(this, u);
                        return true;
                    case 2:   // 文件与存储
                        FileManager.open(this, u, FileManager.root(this));
                        return true;
                    case 3:   // 存储分析
                        CacheCleaner.show(this, u);
                        return true;
                    default:
                        return false;
                }
            case 7:   // 备份与恢复
                BackupCenter.show(this, u, this);
                return true;
            case 8:   // 运行条件
                RunConditions.show(this, u, this);
                return true;
            case 9:   // 后台保活中心
                KeepAliveCenter.show(this, u, this);
                return true;
            default:
                return false;
        }
    }

    // ChromeLoginSheet.Host：网页壳也能直接打开这三条登录通道
    @Override
    public void chromeLoginMarvis() {
        PluginTools.promptMarvisCallback(this, new Ui(this), this::styleDialog);
    }

    @Override
    public void chromeLoginE2Sci() {
        startActivity(new Intent(this, WebLoginActivity.class)
                .putExtra(WebLoginActivity.EXTRA_URL, WebLoginActivity.URL_E2SCI)
                .putExtra(WebLoginActivity.EXTRA_PROVIDER, "e2sci"));
    }

    @Override
    public void chromeLoginChatExcel() {
        startActivity(new Intent(this, WebLoginActivity.class)
                .putExtra(WebLoginActivity.EXTRA_URL, WebLoginActivity.URL_CHATEXCEL)
                .putExtra(WebLoginActivity.EXTRA_PROVIDER, "chatexcel"));
    }

    /** JS 桥回调：内部页时直接打开 E2Sci 网页登录（MainActivity 不 finish，回来还在网页）。 */
    private void openE2SciLoginFromWeb() {
        try {
            if (!lastInternal || web == null || !isInternal(web.getUrl())) {
                return;
            }
            startActivity(new Intent(this, WebLoginActivity.class)
                    .putExtra(WebLoginActivity.EXTRA_URL, WebLoginActivity.URL_E2SCI));
        } catch (Throwable ignored) {
        }
    }

    private static String schemeOf(String url) {
        if (url == null) {
            return "";
        }
        int colon = url.indexOf(':');
        return colon <= 0 ? "" : url.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
    }

    private static int portOf(String url) {
        String host = hostOf(url);
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return -1;
        }
        String rest = url.substring(scheme + 3);
        String hostPart = rest;
        int slash = hostPart.indexOf('/');
        if (slash >= 0) {
            hostPart = hostPart.substring(0, slash);
        }
        int at = hostPart.lastIndexOf('@');
        if (at >= 0) {
            hostPart = hostPart.substring(at + 1);
        }
        int colon = hostPart.lastIndexOf(':');
        if (colon < 0 || colon < hostPart.length() - 6) {
            return -1;
        }
        try {
            return Integer.parseInt(hostPart.substring(colon + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String hostOf(String url) {
        if (url == null) {
            return "";
        }
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return "";
        }
        String rest = url.substring(scheme + 3);
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            rest = rest.substring(0, slash);
        }
        int at = rest.lastIndexOf('@');
        if (at >= 0) {
            rest = rest.substring(at + 1);
        }
        int colon = rest.indexOf(':');
        if (colon >= 0) {
            rest = rest.substring(0, colon);
        }
        return rest.toLowerCase();
    }

    private void openExternal(String url) {
        // 安全：外部链接只当普通 ACTION_VIEW「查看」处理。禁止 intent: 伪协议
        // 把任意 action/component/extras 透传给别的 App（intent-redirection）。
        try {
            Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
            if (i != null && (i.getAction() == null
                    || Intent.ACTION_VIEW.equals(i.getAction()))) {
                i.setAction(Intent.ACTION_VIEW);
                i.setComponent(null);
                i.setSelector(null);
                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "cannot open " + url + ": " + e);
        }
    }

    // ------------------------------------------------------------------
    // starting and waiting
    // ------------------------------------------------------------------

    private void startGatewayAndWait() {
        hideOverlay();
        try {
            Intent i = new Intent(this, GatewayService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(i);
            } else {
                startService(i);
            }
        } catch (Exception e) {
            Log.e(TAG, "cannot start the service", e);
        }
        poll();
    }

    private void poll() {
        if (polling) {
            return;
        }
        polling = true;
        String host = Prefs.browserHost(this);
        int port = GatewayService.webPort(this);
        ui.post(() -> statusTitle.setText(R.string.status_starting));
        new Thread(() -> {
            // 不能只看「端口通了」就加载页面。
            //
            // magpie 在部分内核版本上不采纳 MAGPIE_WEB_KEY（实测 0.1.6011：
            // 界面传 b37e86b7，magpie 自己生成了 f71d1e3b），所以端口刚打开那一刻
            // 本地 key 很可能还是错的。这时 loadUrl 会落到 magpie 的 Sign in 页，
            // 而之后即使 syncKeyFromLine 把 key 对齐了，也没人叫 WebView 重载 ——
            // 用户就一直卡在登录框（除非切后台再回来触发 onResume）。
            //
            // 所以这里等「端口通 + key 校验通过」两个条件都满足。
            // gatewayIsOurs() 就是带 Cookie 打 /api/state 的鉴权校验，
            // key 被 syncKeyFromLine 对齐后它自然会变成 true。
            boolean portUp = false;
            int keyWaited = 0;
            for (int i = 0; i < 400; i++) {
                if (GatewayService.portOpen(host, port)) {
                    portUp = true;
                    if (GatewayService.gatewayIsOursPublic(this, port)) {
                        break;   // 端口通 + key 对得上：最理想，直接加载
                    }
                    // 端口通了但 key 还没对上（magpie 还没打印横幅）。最多再等约 6 秒，
                    // 等不到就照常加载 —— 交给下面的登录页检测去自愈。
                    // 不能无限等：万一端口被别的应用占着，gatewayIsOurs 每次都要等超时，
                    // 一直等下去会让用户看到的是「网关未就绪」而不是真正的原因。
                    if (++keyWaited >= 20) {
                        break;
                    }
                }
                GatewayService.sleep(300);
            }
            final boolean go = portUp;
            ui.post(() -> {
                polling = false;
                if (go) {
                    loadPage();
                } else {
                    showStatus();
                }
            });
        }, "magpie-wait").start();
    }

    /** 只允许 [a-z0-9_-]{1,32}，其余当空（防注入 / 防拼坏 URL）。 */
    static String sanitizeView(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (s.isEmpty() || s.length() > 32) {
            return null;
        }
        return s.matches("[a-z0-9_-]{1,32}") ? s : null;
    }

    /**
     * 把「要落的 view」拼进 magpie 网页 URL：{@code ...?k=<key>&view=<v>#view=<v>}。
     * 网页路由认 query {@code view=} + hash {@code #view=}，直接按 URL 打开即可落到目标页。
     */
    static String withView(Context ctx, String view) {
        String base = GatewayService.webUrl(ctx);
        String v = sanitizeView(view);
        if (v == null || v.isEmpty()) {
            return base;
        }
        try {
            String enc = java.net.URLEncoder.encode(v, "UTF-8");
            return base + "&view=" + enc + "#view=" + enc;
        } catch (Exception e) {
            return base;
        }
    }

    private void loadPage() {
        if (loaded) {
            return;
        }
        loaded = true;
        hideOverlay();
        String view = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_VIEW);
        String url = withView(this, view);
        Log.i(TAG, "loading " + url);
        web.loadUrl(url);
    }

    /**
     * 如果是从「插件」胶囊点进来的，加载完就切到那一页。
     *
     * <p>magpie 的网页是自绘的单页应用，`show(view)` 是模块内的局部函数、
     * 不在 window 上，调不到；手机版底栏还会被它自己重新分组。所以这里
     * 分三步试：
     * <ol>
     *   <li>直接点 `#nav` 里 `data-view` 匹配的按钮</li>
     *   <li>找不到就点「更多」，展开后再点</li>
     *   <li>还没有就按按钮上的文字找（中文/英文都试）</li>
     * </ol>
     * 全都失败就留在原页，不报错。
     */
    private void jumpToRequestedView() {
        String want = sanitizeView(getIntent() == null ? null
                : getIntent().getStringExtra(EXTRA_VIEW));
        if (want == null || want.isEmpty()) {
            return;
        }
        // 已经按 ?view=/#view= 直接打开了目标页：无需再模拟点击
        // （下面 6 轮点击只作为 URL 未带 view= 时的兜底）
        try {
            String cur = web == null ? null : web.getUrl();
            if (cur != null && cur.contains("view=")) {
                if (getIntent() != null) {
                    getIntent().removeExtra(EXTRA_VIEW);
                }
                return;
            }
        } catch (Exception ignored) {
        }
        final String w = want;
        final String[] texts = textsFor(w);
        // 新一轮：作废上一轮所有待跑任务，然后按 [200,600,1200,2000,3000,4500]ms 依次尝试
        final int gen = ++jumpGen;
        cancelJumpTasks();
        final long[] delays = {200, 600, 1200, 2000, 3000, 4500};
        for (int i = 0; i < delays.length; i++) {
            final int attempt = i;
            Runnable r = () -> attemptJump(gen, w, texts, attempt);
            jumpTasks.add(r);
            ui.postDelayed(r, delays[i]);
        }
    }

    /** 一次尝试：先执行「hash + data-view 点击 + 文字匹配」的 JS，320ms 后再校验是否到位。 */
    private void attemptJump(final int gen, final String want, final String[] texts,
                             final int attempt) {
        if (gen != jumpGen || web == null || isFinishing() || isDestroyed()) {
            return;
        }
        try {
            web.evaluateJavascript(jumpActionJs(want, texts), null);
        } catch (Exception e) {
            Log.w(TAG, "跳转动作失败(" + want + "): " + e);
            return;
        }
        ui.postDelayed(() -> verifyJump(gen, want, texts, attempt), 320);
    }

    /** 校验目标页是否已经显示；成功就停掉后续重试并清掉 EXTRA_VIEW。 */
    private void verifyJump(final int gen, final String want, final String[] texts,
                            final int attempt) {
        if (gen != jumpGen || web == null || isFinishing() || isDestroyed()) {
            return;
        }
        try {
            web.evaluateJavascript(jumpVerifyJs(want, texts), value -> {
                if (gen != jumpGen) {
                    return;
                }
                if (isJsTrue(value)) {
                    // 确认到位：清掉 extra，作废剩余轮次
                    jumpGen++;
                    cancelJumpTasks();
                    if (getIntent() != null) {
                        getIntent().removeExtra(EXTRA_VIEW);
                    }
                    Log.i(TAG, "已跳到 " + want + "（第 " + (attempt + 1) + " 轮确认）");
                }
            });
        } catch (Exception e) {
            Log.w(TAG, "校验跳转失败(" + want + "): " + e);
        }
    }

    private void cancelJumpTasks() {
        for (Runnable r : jumpTasks) {
            ui.removeCallbacks(r);
        }
        jumpTasks.clear();
    }

    private static boolean isJsTrue(String v) {
        if (v == null) {
            return false;
        }
        return v.trim().startsWith("true");
    }

    /** 各 view 的中/英文文案（按文字匹配按钮时用）。 */
    private static String[] textsFor(String want) {
        switch (want) {
            case "library": return new String[]{"资源库", "Library"};
            case "plugins": return new String[]{"插件", "Plugins"};
            case "providers": return new String[]{"供应商", "Providers"};
            case "usage": return new String[]{"用量", "Usage"};
            case "routing": return new String[]{"路由", "Routing"};
            case "masking": return new String[]{"脱敏", "Masking"};
            default: return new String[]{want};
        }
    }

    /** 执行动作的 JS：hash → data-view 点击/展开更多 → 文字匹配。 */
    private static String jumpActionJs(String want, String[] texts) {
        return "(function(){\n"
                + "var want=" + jsStr(want) + ";\n"
                + "var txt=" + jsStrArray(texts) + ";\n"
                + "try{ if(location.hash!=='#view='+want){ location.hash='view='+want;\n"
                + "  try{window.dispatchEvent(new HashChangeEvent('hashchange'));}catch(e){}\n"
                + "} }catch(e){}\n"
                + "var found=false;\n"
                + "var bs=document.querySelectorAll('[data-view]');\n"
                + "for(var i=0;i<bs.length;i++){ if(bs[i].getAttribute('data-view')===want){\n"
                + "  try{bs[i].click();found=true;}catch(e){} break; } }\n"
                + "if(!found){ var more=document.querySelector('#nav .nav-more')||document.querySelector('#nav [data-more]');\n"
                + "  if(more){ try{more.click();}catch(e){} } }\n"
                + "var all=document.querySelectorAll('button, a, [role=button]');\n"
                + "for(var i=0;i<all.length;i++){ var s=(all[i].textContent||'').trim();\n"
                + "  for(var k=0;k<txt.length;k++){ if(s===txt[k]){ try{all[i].click();}catch(e){} } } }\n"
                + "return true;\n"
                + "})();";
    }

    /** 校验的 JS：nav 选中态 / 目标容器可见 / 标题文字 / hash —— 任一命中即 true。 */
    private static String jumpVerifyJs(String want, String[] texts) {
        return "(function(){\n"
                + "var want=" + jsStr(want) + ";\n"
                + "var txt=" + jsStrArray(texts) + ";\n"
                + "function active(el){ var c=(el.className||'')+' '+(el.getAttribute&&el.getAttribute('class')||'');\n"
                + "  return /(^|\\s)(active|selected|current|is-active)(\\s|$)/.test(c) || el.getAttribute('aria-selected')==='true'; }\n"
                + "var bs=document.querySelectorAll('[data-view]');\n"
                + "for(var i=0;i<bs.length;i++){ if(bs[i].getAttribute('data-view')===want && active(bs[i])) return true; }\n"
                + "var el=document.querySelector('#view-'+want)||document.querySelector('[data-page=\"'+want+'\"]')||document.getElementById(want);\n"
                + "if(el){ var st=getComputedStyle(el);\n"
                + "  if(st.display!=='none'&&st.visibility!=='hidden'&&el.offsetParent!==null) return true; }\n"
                + "var heads=document.querySelectorAll('h1,h2,h3,[role=heading]');\n"
                + "for(var i=0;i<heads.length;i++){ var s=(heads[i].textContent||'').trim();\n"
                + "  for(var k=0;k<txt.length;k++){ if(s===txt[k]) return true; } }\n"
                + "if(location.hash.indexOf('view='+want)>=0) return true;\n"
                + "return false;\n"
                + "})();";
    }

    private static String jsStrArray(String[] arr) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(jsStr(arr[i]));
        }
        return sb.append(']').toString();
    }

    /** Java 字符串 → JS 字符串字面量（只用来塞 view 名，很短）。 */
    private static String jsStr(String s) {
        StringBuilder sb = new StringBuilder("'");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '\'') {
                sb.append('\\').append(c);
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c < 0x20) {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.append('\'').toString();
    }

    private void hideOverlay() {
        if (overlay != null && overlay.getVisibility() != View.GONE) {
            overlay.setVisibility(View.GONE);
        }
    }

    // ------------------------------------------------------------------
    // the overlay
    // ------------------------------------------------------------------

    /**
     * 页面报错不等于网关死了：子资源 404、复制动作失败、WebView 的一次空导航
     * 都会走到这里。先真的去连一次 Web UI 端口，连不上才盖错误页。
     */
    private void confirmGatewayDown() {
        final String host = Prefs.browserHost(this);
        final int port = GatewayService.webPort(this);
        new Thread(() -> {
            boolean up = false;
            for (int i = 0; i < 6 && !up; i++) {
                up = GatewayService.portOpen(host, port);
                if (!up) {
                    GatewayService.sleep(250);
                }
            }
            final boolean alive = up;
            ui.post(() -> {
                if (!alive) {
                    showStatus();
                }
            });
        }, "magpie-check").start();
    }

    private void showStatus() {
        loaded = false;
        statusTitle.setText(getString(GatewayService.isAlive()
                ? R.string.status_not_answering
                : R.string.status_not_running));
        statusBody.setText(statusText());
        overlay.setVisibility(View.VISIBLE);
        if (overlayScroll != null) {
            overlayScroll.post(() -> overlayScroll.fullScroll(View.FOCUS_UP));
        }
    }

    private String statusText() {
        StringBuilder sb = new StringBuilder();
        sb.append("网关地址  ").append(GatewayService.bindHost(this))
                .append(':').append(GatewayService.gatewayPort(this)).append('\n');
        sb.append("界面地址  http://127.0.0.1:").append(GatewayService.webPort(this))
                .append("/?k=…\n");
        if (Prefs.lan(this)) {
            sb.append("已开启局域网：同一 Wi-Fi 的电脑可用\n")
                    .append("  http://<本机IP>:").append(GatewayService.gatewayPort(this)).append('\n');
        }
        sb.append('\n');
        sb.append("数据目录  ").append(GatewayService.dataDir(this)).append('\n');
        sb.append("二进制    ").append(GatewayService.binary(this))
                .append(GatewayService.binary(this).exists() ? "" : "（尚未释放）").append('\n');
        sb.append("日志      ").append(GatewayService.logFile(this)).append('\n');
        if (GatewayService.bootError() != null && !GatewayService.bootError().isEmpty()) {
            sb.append('\n').append("启动错误  ").append(GatewayService.bootError()).append('\n');
        }
        int code = GatewayService.exitCode();
        if (code >= 0) {
            sb.append("退出码    ").append(code).append('\n');
        }
        sb.append("\n── magpie 最近输出 ──────────────\n");
        String log = GatewayService.lastLog(60);
        if (log == null || log.trim().isEmpty()) {
            sb.append("(空)\n");
        } else {
            sb.append(log).append('\n');
        }
        return sb.toString();
    }




    private TextView label(int[] c, int text, boolean bright) {
        TextView t = new TextView(this);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(this, 12f));
        t.setText(text);
        t.setTextColor(c[bright ? M3.ON_SURFACE : M3.ON_SURFACE_VARIANT]);
        t.setPadding(0, dp(12), 0, 0);
        return t;
    }

    /** 把回调地址交给插件：写到 magpie 子进程的 HOME 下，插件读完即删。 */
    private boolean writeMarvisCallback(String url) {
        try {
            java.io.File dir = GatewayService.homeDir(this);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return false;
            }
            java.io.File f = new java.io.File(dir, "marvis-login-url.txt");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                out.write(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "marvis callback write failed: " + e);
            return false;
        }
    }

    private void showLog() {
        String tail = GatewayService.lastLog(0);
        if (tail == null || tail.isEmpty()) {
            tail = "(还没有输出)";
        }
        final String log = tail;
        AlertDialog logDialog = new AlertDialog.Builder(this)
                .setTitle("magpie 日志（" + GatewayService.logFile(this).getAbsolutePath() + "）")
                .setMessage(log)
                .setNeutralButton("复制", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("magpie", log));
                    }
                })
                .setPositiveButton("关闭", null)
                .create();
        styleDialog(logDialog);
        logDialog.show();
    }

    private void openSettings() {
        Intent i = new Intent(this, SettingsActivity.class);
        startActivityForResult(i, REQ_SETTINGS);
    }

    private void openUpdate() {
        Intent i = new Intent(this, UpdateActivity.class);
        startActivityForResult(i, REQ_UPDATE);
    }


    /** 给系统 AlertDialog 换上 M3 的容器色，并把标题/正文/按钮刷成对应前景。 */
    private void styleDialog(AlertDialog dlg) {
        int[] c = M3.current(this);
        int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
        GradientDrawable dbg = rounded(M3.pageBg(this, c), 28);
        dbg.setStroke(Math.max(1, dp(2)), stroke);
        dlg.setOnShowListener(x -> {
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(dbg);
            }
            int alertTitleId = getResources().getIdentifier("alertTitle", "id", "android");
            TextView title = alertTitleId > 0 ? dlg.findViewById(alertTitleId) : null;
            if (title != null) {
                title.setTextColor(c[M3.ON_SURFACE]);
            }
            TextView msg = dlg.findViewById(android.R.id.message);
            if (msg != null) {
                msg.setTextColor(c[M3.ON_SURFACE_VARIANT]);
            }
            GradientDrawable btnBg = rounded(0x00000000, 999);
            btnBg.setStroke(Math.max(1, dp(1)), stroke);
            for (int id : new int[]{AlertDialog.BUTTON_POSITIVE,
                    AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE}) {
                Button b = dlg.getButton(id);
                if (b != null) {
                    b.setTextColor(c[M3.PRIMARY]);
                    b.setBackground(btnBg);
                }
            }
        });
    }

    /**
     * 页面是 magpie 自带的 Web UI，排版全由它自己的 CSS 响应式决定：
     * 窄屏下设置 tab 行要横滑（“同步与备份”“关于”在右边外面），
     * 宽屏下就跟你截图里在电脑浏览器看到的一样全铺开。
     * 桌面模式 = 报桌面 UA + 改宽视口，页面自己就会按宽屏排。
     */
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";


    // ------------------------------------------------------------------
    // 壳（APK）自更新：方案一 —— App 内下载 + 拉起系统安装器，不跳浏览器
    // ------------------------------------------------------------------



    private String mirrorLabel(String mirror) {
        if (mirror == null || mirror.isEmpty()) {
            return getString(R.string.shell_mirror_official);
        }
        return mirror;
    }




    // ------------------------------------------------------------------
    // 导入本地插件：SAF 选文件夹 → 拷进沙箱 → 调 magpie API 加载
    // ------------------------------------------------------------------



    private String folderNameOf(Uri tree, String docId) {
        String name = null;
        Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
        Cursor nc = getContentResolver().query(docUri,
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
        if (nc != null) {
            try {
                if (nc.moveToFirst()) {
                    name = nc.getString(0);
                }
            } finally {
                nc.close();
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = docId.substring(docId.lastIndexOf('/') + 1);
        }
        return name;
    }
}
