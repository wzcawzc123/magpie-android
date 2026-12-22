package com.magpie.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

/**
 * The handful of things the wrapper keeps: which address the gateway binds,
 * the key the Web UI signs a browser in with, and whether the service should
 * start itself on boot.
 *
 * Everything else magpie keeps — settings.json, providers.json, the agent
 * configs, the cache — lives under {@code filesDir}/magpie/data, because the
 * binary runs in portable mode (a {@code .portable} marker beside it).
 */
public final class Prefs {

    private static final String NAME = "magpie_prefs";

    public static final String HOST = "host";
    public static final String PORT = "port";
    public static final String WEBKEY = "webkey";
    /** 固定（锁定）的网关访问密钥：非空时 webKey() 永远优先用它，避免意外重置后 k 变化。 */
    public static final String WEBKEY_LOCKED = "webkey_locked";
    public static final String LAN = "lan";
    public static final String AUTOSTART = "autostart";
    public static final String UPDATE_FEED = "update_feed";
    /** 更新渠道：true=稳定版（?channel=stable），false=每个版本。 */
    public static final String STABLE_CHANNEL = "stable_channel";
    /** 壳（APK）更新渠道：true=稳定版，false=测试版（含 prerelease）。 */
    public static final String SHELL_STABLE_CHANNEL = "shell_stable_channel";
    /** 后台多久后释放 WebView（分钟）；0 = 从不。 */
    public static final String WEB_RELEASE_MINUTES = "web_release_minutes";
    /** 「释放时间已按新版默认值覆盖过」的标记，只迁移一次。 */
    public static final String WEB_RELEASE_MIGRATED = "web_release_migrated_v2";
    /** 后台运行检查卡被用户主动关闭过，别每次进设置都强提醒。 */
    public static final String BACKGROUND_GUIDE_DISMISSED = "background_guide_dismissed";
    /** 首次后台保活引导是否已经完成或被用户选择不再提示。 */
    public static final String BACKGROUND_GUIDE_SEEN = "background_guide_seen";
    /** 壳自己装过的版本，用它判断“是不是比本机的更新”，不用每次都跑二进制。 */
    public static final String INSTALLED_VERSION = "installed_version";
    /** 上次静默检查更新是几点（毫秒），别每次开 App 都问一遍网络。 */
    public static final String LAST_CHECK = "last_check";
    /** 上次检查时看到的新版本号，菜单上可以提示一句。 */
    public static final String KNOWN_LATEST = "known_latest";
    /** 壳更新：自动检查开关（默认开）。 */
    public static final String SHELL_AUTO_CHECK = "shell_auto_check";
    /** 壳更新：上次静默检查时间（毫秒）。 */
    public static final String SHELL_LAST_CHECK = "shell_last_check";
    /** 壳更新：上次检查时看到的新版本号。 */
    public static final String SHELL_KNOWN_LATEST = "shell_known_latest";
    /** 壳更新：当前下载镜像前缀（空串 = GitHub 官方直连）。 */
    public static final String SHELL_MIRROR = "shell_mirror";
    /** 壳更新：用户手动添加的镜像前缀列表。 */
    public static final String SHELL_CUSTOM_MIRRORS = "shell_custom_mirrors";
    /** 数字单位：0=英文 K/M/B，1=中文 万/亿。 */
    public static final String UNIT_MODE = "unit_mode";
    /** 主题模式：0=跟随系统，1=深色，2=浅色。 */
    public static final String THEME_MODE = "theme_mode";
    /** 界面风格下标：0=经典，1=紧凑（对应 M3.THEMES）。 */
    public static final String THEME_STYLE = "theme_style";
    /** 极简模式：true = 独立四页极简界面（下次启动生效）。 */
    public static final String MINIMAL_MODE = "minimal_mode";
    /** 本机 MCP 技能服务开关（默认关闭）与访问 token。 */
    public static final String SKILL_MCP_ENABLED = "skill_mcp_enabled";
    public static final String SKILL_MCP_TOKEN = "skill_mcp_token";
    /** 费用显示的币种符号：0 = $（美元），1 = ¥（人民币）。只换符号不改数值。 */
    public static final String CURRENCY = "currency_symbol";
    /** 按压缩动的触感反馈：默认开。有人不喜欢震动，给个总开关。 */
    public static final String HAPTIC = "haptic_feedback";
    /** 脱敏总开关（壳自己的闸）：false = 已把三个子开关全写 false 到 magpie。 */
    public static final String MASK_MASTER = "mask_master";
    /** 关总闸前对 redact/redactPersonal/redactWords/redactKinds 的快照（JSON），恢复用。 */
    public static final String MASK_SNAPSHOT = "mask_snapshot";
    /**
     * 网关是否「应当运行」：用户在磁贴或菜单里主动停止时写 false，
     * 之后磁贴/菜单再启动写回 true。root 保活模块（/data/adb/modules/magpie_keepalive）
     * 会读这个值，用户既然按了停止就别 4 秒后又把它拉起来。
     */
    public static final String GATEWAY_ON = "gateway_on";

    /** 网关应当运行（默认 true，老用户升级上来行为不变）。 */
    public static boolean gatewayOn(Context ctx) {
        return sp(ctx).getBoolean(GATEWAY_ON, true);
    }

    public static void setGatewayOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(GATEWAY_ON, on).apply();
    }

    /**
     * 「控制后台跳转浏览器」开关。
     *
     * <p>为什么有这个：magpie 的后台页是个网页。旧版系统 WebView
     * （安卓 12 以下、组件常年不更新）在渲染它时会出现底部按钮挤成一行、
     * 文字截断之类的排版问题，而同一个地址用系统浏览器打开就正常。
     * 之前试图在壳里修 WebView 的设置，实测无效（宽度和指针识别都正常，
     * 是页面自身的渲染差异），所以改成给用户一个逃生口：
     * 打开后所有「打开控制后台」的操作都交给系统浏览器。
     */
    private static final String BACKEND_IN_BROWSER = "backend_in_browser";

    public static boolean backendInBrowser(Context ctx) {
        return sp(ctx).getBoolean(BACKEND_IN_BROWSER, false);
    }

    public static void setBackendInBrowser(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(BACKEND_IN_BROWSER, on).apply();
    }

    /**
     * 诊断端口的独立密钥。
     *
     * <p>为什么不复用 webKey：DiagServer 有 {@code /exec}（能执行 sh 命令），
     * 而 webKey 会出现在网页 URL 里，截图、分享链接、日志都可能带出去。
     * 一把钥匙同时开「看后台」和「执行命令」两扇门，泄漏代价太大。
     * 这里给它一把独立的随机 key，首次使用时生成。
     */
    private static final String DIAG_KEY = "diag_key";

    public static String diagKey(Context ctx) {
        String k = sp(ctx).getString(DIAG_KEY, "");
        if (k != null && k.length() >= 16) {
            return k;
        }
        // 生成随机 16 字节 hex
        StringBuilder sb = new StringBuilder();
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        byte[] b = new byte[16];
        rnd.nextBytes(b);
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        k = sb.toString();
        sp(ctx).edit().putString(DIAG_KEY, k).apply();
        return k;
    }

    /** 重置诊断密钥（旧的立即失效）。 */
    public static String rotateDiagKey(Context ctx) {
        StringBuilder sb = new StringBuilder();
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        byte[] b = new byte[16];
        rnd.nextBytes(b);
        for (byte x : b) {
            sb.append(String.format("%02x", x));
        }
        String k = sb.toString();
        sp(ctx).edit().putString(DIAG_KEY, k).apply();
        return k;
    }

    /** /exec 的临时开关（epoch 毫秒；0 表示关闭）。 */
    private static final String DIAG_EXEC_UNTIL = "diag_exec_until";

    public static boolean diagExecEnabled(Context ctx) {
        return System.currentTimeMillis() < sp(ctx).getLong(DIAG_EXEC_UNTIL, 0L);
    }

    /** 打开 /exec 10 分钟。 */
    public static void enableDiagExec(Context ctx, long minutes) {
        sp(ctx).edit().putLong(DIAG_EXEC_UNTIL,
                System.currentTimeMillis() + minutes * 60_000L).apply();
    }

    public static void disableDiagExec(Context ctx) {
        sp(ctx).edit().putLong(DIAG_EXEC_UNTIL, 0L).apply();
    }

    /** 触感反馈开关，默认开。 */
    public static boolean hapticOn(Context ctx) {
        return sp(ctx).getBoolean(HAPTIC, true);
    }

    public static void setHapticOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(HAPTIC, on).apply();
        NativeData.setHapticEnabled(on);
    }

    /** 启动时把开关灌进 NativeData（静态字段，进程重建会丢）。 */
    public static void applyHaptic(Context ctx) {
        NativeData.setHapticEnabled(hapticOn(ctx));
    }

    /** 币种符号：0 = $，1 = ¥。默认 $（内核计价本来就是美元）。 */
    public static int currencyMode(Context ctx) {
        return sp(ctx).getInt(CURRENCY, 0);
    }

    public static void setCurrencyMode(Context ctx, int mode) {
        sp(ctx).edit().putInt(CURRENCY, mode).apply();
        NativeData.setCurrency(mode == 1 ? "¥" : "$");
    }

    /** 启动时把持久化的币种灌进 NativeData（那边是静态字段，进程重建会丢）。 */
    public static void applyCurrency(Context ctx) {
        NativeData.setCurrency(currencyMode(ctx) == 1 ? "¥" : "$");
    }

    public static int themeMode(Context ctx) {
        int m = sp(ctx).getInt(THEME_MODE, 0);
        return m < 0 || m > 2 ? 0 : m;
    }

    public static void setThemeMode(Context ctx, int m) {
        sp(ctx).edit().putInt(THEME_MODE, m < 0 || m > 2 ? 0 : m).apply();
    }

    /**
     * 界面风格下标，具体有几套由 {@link M3#THEMES} 决定。
     *
     * <p>默认值取「玻璃」而不是下标 0：老用户升级上来必须保持原来的样子，
     * 不能因为我们把「原版」摆到第一位，就自作主张换了别人的界面。
     */
    public static int themeStyle(Context ctx) {
        int i = sp(ctx).getInt(THEME_STYLE, M3.DEFAULT_THEME);
        return i < 0 || i >= M3.THEMES.length ? M3.DEFAULT_THEME : i;
    }

    public static void setThemeStyle(Context ctx, int i) {
        int v = i < 0 || i >= M3.THEMES.length ? M3.DEFAULT_THEME : i;
        sp(ctx).edit().putInt(THEME_STYLE, v).apply();
    }

    /** 是否启用极简模式（独立四页界面）。改动后需重启 App 生效。 */
    public static boolean minimalMode(Context ctx) {
        return sp(ctx).getBoolean(MINIMAL_MODE, false);
    }

    public static void setMinimalMode(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(MINIMAL_MODE, on).apply();
    }

    /** MCP 技能服务是否开启。 */
    public static boolean skillMcpEnabled(Context ctx) {
        return sp(ctx).getBoolean(SKILL_MCP_ENABLED, false);
    }

    public static void setSkillMcpEnabled(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(SKILL_MCP_ENABLED, on).apply();
    }

    /** MCP 服务访问 token（首次取用时生成 32 位十六进制）。 */
    public static synchronized String skillMcpToken(Context ctx) {
        String t = sp(ctx).getString(SKILL_MCP_TOKEN, "");
        if (t == null || t.length() < 16) {
            t = java.util.UUID.randomUUID().toString().replace("-", "");
            sp(ctx).edit().putString(SKILL_MCP_TOKEN, t).apply();
        }
        return t;
    }

    /** 脱敏总闸：true=正常（各子开关自己说话），false=已整体关闭。默认 true。 */
    public static boolean maskMaster(Context ctx) {
        return sp(ctx).getBoolean(MASK_MASTER, true);
    }

    public static void setMaskMaster(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(MASK_MASTER, on).apply();
    }

    /** 关闸前的子开关快照。 */
    public static String maskSnapshot(Context ctx) {
        return sp(ctx).getString(MASK_SNAPSHOT, "");
    }

    public static void setMaskSnapshot(Context ctx, String json) {
        sp(ctx).edit().putString(MASK_SNAPSHOT, json).apply();
    }

    /** 上次发「设为无限制」提醒的时间（毫秒），控制提醒频率。 */
    public static final String FREEZE_NUDGE_AT = "freeze_nudge_at";
    /** 退到后台的时间（毫秒）：用它判断这次后台是不是长到会被冻结。 */
    public static final String FREEZE_LEFT_AT = "freeze_left_at";

    /** 壳导入的本地插件文件夹名清单（下次导入时清已移除的残留）。 */
    public static final String IMPORTED_PLUGINS = "imported_plugins";

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 3425;

    private Prefs() {
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** 账号页供应商卡片的自定义顺序（逗号分隔的 provider id）。空=按默认顺序。 */
    public static String providerOrder(Context ctx) {
        return sp(ctx).getString("providerOrder", "");
    }

    public static void setProviderOrder(Context ctx, String order) {
        sp(ctx).edit().putString("providerOrder", order == null ? "" : order).apply();
    }

    public static String host(Context ctx) {
        return sp(ctx).getString(HOST, DEFAULT_HOST);
    }

    public static int port(Context ctx) {
        try {
            int p = Integer.parseInt(sp(ctx).getString(PORT, String.valueOf(DEFAULT_PORT)));
            if (p > 0 && p < 65536) {
                return p;
            }
        } catch (Exception ignored) {
        }
        return DEFAULT_PORT;
    }

    /** The address the gateway binds. 0.0.0.0 when LAN is on, so a computer
     *  on the same Wi-Fi can reach the phone's magpie too. */
    public static String bindHost(Context ctx) {
        return lan(ctx) ? "0.0.0.0" : DEFAULT_HOST;
    }

    /** The address the WebView talks to. Always loopback: the page and the
     *  gateway are in the same process's network namespace. */
    /** The address the WebView reaches magpie on. LAN mode binds magpie on
     *  0.0.0.0 so other devices on the Wi-Fi can open it, but 0.0.0.0 is a
     *  bind address, not a destination — the phone itself always goes
     *  through loopback. */
    public static String browserHost(Context ctx) {
        String h = host(ctx);
        if (h == null || h.isEmpty() || h.equals("0.0.0.0") || h.equals("::")) {
            return DEFAULT_HOST;
        }
        return h;
    }

    public static boolean lan(Context ctx) {
        return sp(ctx).getBoolean(LAN, false);
    }

    /** 0=从不；其余值为后台释放 WebView 的分钟数。默认 10 分钟。 */
    public static int webReleaseMinutes(Context ctx) {
        int m = sp(ctx).getInt(WEB_RELEASE_MINUTES, 5);
        return m >= 1 && m <= 1440 ? m : 0;
    }

    /**
     * 把释放时间强制改成本版的默认值，**只做一次**。
     *
     * <p>为什么需要：上一版起 WebView 从主界面降级成「打开控制后台」，
     * 释放时间的语义变了；老用户存着的 10/15/30 分钟是旧界面时代的设置，
     * 继续沿用会让新版看起来没生效（比如存了 1 分钟，网页界面刚退就被销毁）。
     *
     * <p>用独立的迁移标记，所以**不会**每次启动都覆盖用户后来手动改的值。
     */
    public static void migrateWebReleaseOnce(Context ctx, int minutes) {
        if (sp(ctx).getBoolean(WEB_RELEASE_MIGRATED, false)) {
            return;
        }
        sp(ctx).edit()
                .putBoolean(WEB_RELEASE_MIGRATED, true)
                .putInt(WEB_RELEASE_MINUTES, minutes)
                .apply();
    }

    public static void setWebReleaseMinutes(Context ctx, int minutes) {
        int m = minutes >= 1 && minutes <= 1440 ? minutes : 0;
        sp(ctx).edit().putInt(WEB_RELEASE_MINUTES, m).apply();
    }

    /** 数字单位：0=英文（K/M/B），1=中文（万/亿）。 */
    public static int unitMode(Context ctx) {
        return sp(ctx).getInt(UNIT_MODE, 0) == 1 ? 1 : 0;
    }

    // ------------------------------------------------------------------
    // 后台冻结提醒（FreezeGuard）
    // ------------------------------------------------------------------

    public static long freezeNudgeAt(Context ctx) {
        return sp(ctx).getLong(FREEZE_NUDGE_AT, 0);
    }

    public static void setFreezeNudgeAt(Context ctx, long at) {
        sp(ctx).edit().putLong(FREEZE_NUDGE_AT, at).apply();
    }

    public static long freezeLeftAt(Context ctx) {
        return sp(ctx).getLong(FREEZE_LEFT_AT, 0);
    }

    public static void setFreezeLeftAt(Context ctx, long at) {
        sp(ctx).edit().putLong(FREEZE_LEFT_AT, at).apply();
    }

    public static void setUnitMode(Context ctx, int mode) {
        sp(ctx).edit().putInt(UNIT_MODE, mode == 1 ? 1 : 0).apply();
    }

    public static boolean backgroundGuideDismissed(Context ctx) {
        return sp(ctx).getBoolean(BACKGROUND_GUIDE_DISMISSED, false);
    }

    public static void setBackgroundGuideDismissed(Context ctx, boolean dismissed) {
        sp(ctx).edit().putBoolean(BACKGROUND_GUIDE_DISMISSED, dismissed).apply();
    }

    public static boolean backgroundGuideSeen(Context ctx) {
        return sp(ctx).getBoolean(BACKGROUND_GUIDE_SEEN, false);
    }

    public static void setBackgroundGuideSeen(Context ctx, boolean seen) {
        sp(ctx).edit().putBoolean(BACKGROUND_GUIDE_SEEN, seen).apply();
    }

    public static boolean stableChannel(Context ctx) {
        return sp(ctx).getBoolean(STABLE_CHANNEL, false);
    }

    public static void setStableChannel(Context ctx, boolean stable) {
        sp(ctx).edit().putBoolean(STABLE_CHANNEL, stable).apply();
    }

    /** 壳（APK）更新是否走稳定版；默认稳定。 */
    public static boolean shellStableChannel(Context ctx) {
        return sp(ctx).getBoolean(SHELL_STABLE_CHANNEL, true);
    }

    public static void setShellStableChannel(Context ctx, boolean stable) {
        sp(ctx).edit().putBoolean(SHELL_STABLE_CHANNEL, stable).apply();
    }

    public static boolean autostart(Context ctx) {
        return sp(ctx).getBoolean(AUTOSTART, true);
    }

    public static String updateFeed(Context ctx) {
        return sp(ctx).getString(UPDATE_FEED, "");
    }

    /** 壳装上（或更新到）的二进制版本，记在最前面，读一次省一次 exec。 */
    public static String installedVersion(Context ctx) {
        return sp(ctx).getString(INSTALLED_VERSION, "");
    }

    /** 记下刚装好的版本，同时把 Assets 释放逻辑认的大小改掉 —— 否则
     *  GatewayService 下次启动会以为二进制被换过，从 APK 里把旧的一份又
     *  解压出来，把刚下载的新版冲掉。 */
    public static void noteInstalled(Context ctx, String version, long size) {
        sp(ctx).edit()
                .putString(INSTALLED_VERSION, version == null ? "" : version)
                .putLong("bin_size", size)
                .apply();
    }

    public static long lastCheck(Context ctx) {
        return sp(ctx).getLong(LAST_CHECK, 0);
    }

    public static void noteChecked(Context ctx, String latest) {
        sp(ctx).edit()
                .putLong(LAST_CHECK, System.currentTimeMillis())
                .putString(KNOWN_LATEST, latest == null ? "" : latest)
                .apply();
    }

    public static String knownLatest(Context ctx) {
        return sp(ctx).getString(KNOWN_LATEST, "");
    }

    // ------------------------------------------------------------------
    // 壳更新（APK）
    // ------------------------------------------------------------------

    public static boolean shellAutoCheck(Context ctx) {
        return sp(ctx).getBoolean(SHELL_AUTO_CHECK, true);
    }

    public static void setShellAutoCheck(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(SHELL_AUTO_CHECK, on).apply();
    }

    public static long shellLastCheck(Context ctx) {
        return sp(ctx).getLong(SHELL_LAST_CHECK, 0);
    }

    public static void noteShellChecked(Context ctx, String latest) {
        sp(ctx).edit()
                .putLong(SHELL_LAST_CHECK, System.currentTimeMillis())
                .putString(SHELL_KNOWN_LATEST, latest == null ? "" : latest)
                .apply();
    }

    public static String shellKnownLatest(Context ctx) {
        return sp(ctx).getString(SHELL_KNOWN_LATEST, "");
    }

    /** 当前壳更新镜像前缀；空串表示 GitHub 官方直连。 */
    public static String shellMirror(Context ctx) {
        return sp(ctx).getString(SHELL_MIRROR, "");
    }

    public static void setShellMirror(Context ctx, String prefix) {
        String p = prefix == null ? "" : prefix.trim();
        // 只接受 https：更新包是要装到设备上的可执行内容，明文源等于把
        // 安装权交给同网段任何人。非 https 直接存空，等于直连官方源。
        if (!p.isEmpty()
                && !p.toLowerCase(java.util.Locale.US).startsWith("https://")) {
            p = "";
        }
        sp(ctx).edit().putString(SHELL_MIRROR, p).apply();
    }

    /** 用户手动添加的镜像前缀。 */
    public static Set<String> shellCustomMirrors(Context ctx) {
        return sp(ctx).getStringSet(SHELL_CUSTOM_MIRRORS, new HashSet<String>());
    }

    public static void addShellCustomMirror(Context ctx, String prefix) {
        if (prefix == null || prefix.trim().isEmpty()) {
            return;
        }
        Set<String> s = new HashSet<>(shellCustomMirrors(ctx));
        s.add(prefix.trim());
        sp(ctx).edit().putStringSet(SHELL_CUSTOM_MIRRORS, s).apply();
    }

    public static void removeShellCustomMirror(Context ctx, String prefix) {
        Set<String> s = new HashSet<>(shellCustomMirrors(ctx));
        s.remove(prefix);
        sp(ctx).edit().putStringSet(SHELL_CUSTOM_MIRRORS, s).apply();
    }

    /** 壳导入过的本地插件文件夹名。 */
    public static Set<String> importedPlugins(Context ctx) {
        return sp(ctx).getStringSet(IMPORTED_PLUGINS, new HashSet<String>());
    }

    public static void addImportedPlugin(Context ctx, String name) {
        Set<String> s = new HashSet<>(importedPlugins(ctx));
        s.add(name);
        sp(ctx).edit().putStringSet(IMPORTED_PLUGINS, s).apply();
    }

    public static void removeImportedPlugin(Context ctx, String name) {
        Set<String> s = new HashSet<>(importedPlugins(ctx));
        s.remove(name);
        sp(ctx).edit().putStringSet(IMPORTED_PLUGINS, s).apply();
    }

    // ------------------------------------------------------------------
    // 菜单自定义：用户在「设置 → 自定义菜单」里勾的那些项
    // ------------------------------------------------------------------

    private static final String MENU_EXTRA = "menu_extra";

    /** 已经勾上要显示在菜单里的额外项（key 见 MenuAllSheet）。 */
    public static Set<String> menuExtra(Context ctx) {
        return new HashSet<>(sp(ctx).getStringSet(MENU_EXTRA, new HashSet<String>()));
    }

    /**
     * 用户有没有真的去「自定义菜单」里保存过。
     *
     * <p>为什么要单独记：集合本身为空有两种含义 ——「从没选过」和「主动全部取消」。
     * 只看集合空就回退默认值的话，用户把「关于/新手引导」都取消掉之后，一保存
     * 又被塞回来，等于取消不掉。
     */
    public static boolean menuExtraChosen(Context ctx) {
        return sp(ctx).getBoolean("menu_extra_chosen", false);
    }

    public static void setMenuExtra(Context ctx, Set<String> keys) {
        sp(ctx).edit()
                .putStringSet(MENU_EXTRA, new HashSet<>(keys))
                .putBoolean("menu_extra_chosen", true)
                .apply();
    }

    /** 是否已经把 magpie 自带的自动更新关掉（只做一次）。 */
    public static boolean updatesManaged(Context ctx) {
        return sp(ctx).getBoolean("updates_managed", false);
    }

    public static void setUpdatesManaged(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("updates_managed", on).apply();
    }

    /** 莫奈取色：从系统壁纸里取强调色（Android 12+ 才有）。 */
    // ------------------------------------------------------------------
    // 悬浮球（保活）
    // ------------------------------------------------------------------

    /** 图标模式：0=自身图标 1=自定义图片 2=透明。 */
    public static final int BALL_ICON_DEFAULT = 0;
    public static final int BALL_ICON_CUSTOM = 1;
    public static final int BALL_ICON_TRANSPARENT = 2;

    // ------------------------------------------------------------------
    // 运行健康（被杀 / 冻结检测）
    // ------------------------------------------------------------------

    /**
     * 网关掉线弹层（被系统清掉 / 回到前台没在运行）。
     *
     * <p>{@link #keepAliveTipOn} 是保活中心里的总开关；
     * 「今天点过知道了」记在 {@code keepalive_tip_day}（yyyyMMdd）。两者任一命中就不弹。
     */
    public static boolean keepAliveTipOn(Context ctx) {
        return sp(ctx).getBoolean("keepalive_tip_on", true);
    }

    public static void setKeepAliveTipOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("keepalive_tip_on", on).apply();
    }

    public static String keepAliveTipDismissDay(Context ctx) {
        return sp(ctx).getString("keepalive_tip_day", "");
    }

    public static void setKeepAliveTipDismissDay(Context ctx, String day) {
        sp(ctx).edit().putString("keepalive_tip_day", day).apply();
    }

    /** 今天还弹不弹：总开关关掉、或今天已点过「知道了」，都算不弹。 */
    public static boolean keepAliveTipMutedToday(Context ctx) {
        if (!keepAliveTipOn(ctx)) {
            return true;
        }
        return keepAliveTipDay().equals(keepAliveTipDismissDay(ctx));
    }

    public static String keepAliveTipDay() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    /** 上一次会话是否「正常结束」（onDestroy 走过）。false = 上次多半被系统回收了。 */
    public static boolean runCleanExit(Context ctx) {
        return sp(ctx).getBoolean("run_clean_exit", true);
    }

    public static void setRunCleanExit(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("run_clean_exit", v).apply();
    }

    /** 上次退到后台的时间（onStop 记录），用来算后台存活了多久。 */
    public static long runLastStopAt(Context ctx) {
        return sp(ctx).getLong("run_last_stop", 0);
    }

    public static void setRunLastStopAt(Context ctx, long v) {
        sp(ctx).edit().putLong("run_last_stop", v).apply();
    }

    /** 上次弹「被系统清掉」提示的时间（6 小时节流）。 */
    public static long runKillNoticeAt(Context ctx) {
        return sp(ctx).getLong("run_kill_notice", 0);
    }

    public static void setRunKillNoticeAt(Context ctx, long v) {
        sp(ctx).edit().putLong("run_kill_notice", v).apply();
    }

    /** 上次弹「疑似被冻结」提示的时间。 */
    public static long runFreezeNoticeAt(Context ctx) {
        return sp(ctx).getLong("run_freeze_notice", 0);
    }

    public static void setRunFreezeNoticeAt(Context ctx, long v) {
        sp(ctx).edit().putLong("run_freeze_notice", v).apply();
    }

    /** 上一次会话结束时是否正常（启动时判定并存下，供诊断展示；不会被本次会话的中间态干扰）。 */
    public static boolean runLastExitClean(Context ctx) {
        return sp(ctx).getBoolean("run_last_exit_clean", true);
    }

    public static void setRunLastExitClean(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("run_last_exit_clean", v).apply();
    }

    /** 退到后台那一刻的进程内存（KB，Debug.getPss）。被杀后用它说明「当时多大」。 */
    public static long runLastStopMemKb(Context ctx) {
        return sp(ctx).getLong("run_last_stop_mem", 0);
    }

    public static void setRunLastStopMemKb(Context ctx, long kb) {
        sp(ctx).edit().putLong("run_last_stop_mem", kb).apply();
    }

    /** 异常退出记录（每行一条，最新的在前，最多保留 15 条）。 */
    public static String runAbnormalLog(Context ctx) {
        return sp(ctx).getString("run_abnormal_log", "");
    }

    public static void appendRunAbnormal(Context ctx, String line) {
        if (line == null || line.isEmpty()) {
            return;
        }
        String old = runAbnormalLog(ctx);
        String merged = old.isEmpty() ? line : (line + "\n" + old);
        String[] parts = merged.split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length && i < 15; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(parts[i]);
        }
        sp(ctx).edit().putString("run_abnormal_log", sb.toString()).apply();
    }

    public static void clearRunAbnormal(Context ctx) {
        sp(ctx).edit().remove("run_abnormal_log").apply();
    }

    // ------------------------------------------------------------------
    // 保活统计（后台保活中心展示）
    // ------------------------------------------------------------------

    /** 用户是否开启过「Root 档位 B · 独立守护」。开着就每次启动 App 自动把它拉回来。 */
    /** 是否已经问过一次通知权限（Android 13+），避免每次启动都弹。 */
    public static boolean notifAsked(Context ctx) {
        return sp(ctx).getBoolean("notif_asked", false);
    }

    public static void setNotifAsked(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("notif_asked", v).apply();
    }

    public static boolean kaWatcherOn(Context ctx) {
        return sp(ctx).getBoolean("ka_watcher_on", false);
    }

    public static void setKaWatcherOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("ka_watcher_on", on).apply();
    }

    public static int kaRestartCount(Context ctx) {
        return sp(ctx).getInt("ka_restart_count", 0);
    }

    public static void bumpKaRestart(Context ctx) {
        sp(ctx).edit().putInt("ka_restart_count", kaRestartCount(ctx) + 1).apply();
    }

    public static int kaFailCount(Context ctx) {
        return sp(ctx).getInt("ka_fail_count", 0);
    }

    public static void bumpKaFail(Context ctx) {
        sp(ctx).edit().putInt("ka_fail_count", kaFailCount(ctx) + 1).apply();
    }

    public static long kaLastProbeAt(Context ctx) {
        return sp(ctx).getLong("ka_last_probe", 0);
    }

    public static boolean kaLastProbeOk(Context ctx) {
        return sp(ctx).getBoolean("ka_last_probe_ok", false);
    }

    public static void setKaProbe(Context ctx, boolean ok) {
        sp(ctx).edit().putLong("ka_last_probe", System.currentTimeMillis())
                .putBoolean("ka_last_probe_ok", ok).apply();
    }

    public static boolean ballEnabled(Context ctx) {
        return sp(ctx).getBoolean("ball_enabled", false);
    }

    public static void setBallEnabled(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("ball_enabled", on).apply();
    }

    /** 保活小窗口单独开关（跟悬浮球独立）。 */
    public static boolean keepAliveEnabled(Context ctx) {
        return sp(ctx).getBoolean("keepalive_enabled", false);
    }

    public static void setKeepAliveEnabled(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("keepalive_enabled", on).apply();
    }

    public static int ballIconMode(Context ctx) {
        int m = sp(ctx).getInt("ball_icon_mode", BALL_ICON_DEFAULT);
        return m >= 0 && m <= 2 ? m : BALL_ICON_DEFAULT;
    }

    public static void setBallIconMode(Context ctx, int mode) {
        sp(ctx).edit().putInt("ball_icon_mode", mode).apply();
    }

    public static String ballIconPath(Context ctx) {
        return sp(ctx).getString("ball_icon_path", "");
    }

    public static void setBallIconPath(Context ctx, String path) {
        sp(ctx).edit().putString("ball_icon_path", path == null ? "" : path).apply();
    }

    /** 悬浮球直径（dp），默认 40，范围 24-96。 */
    public static int ballSizeDp(Context ctx) {
        int v = sp(ctx).getInt("ball_size_dp", 40);
        return v >= 24 && v <= 96 ? v : 40;
    }

    public static void setBallSizeDp(Context ctx, int dp) {
        sp(ctx).edit().putInt("ball_size_dp", Math.max(24, Math.min(96, dp))).apply();
    }

    /** 保活窗口边长（dp），默认 1，范围 1-16。 */
    public static int ballKeepAliveDp(Context ctx) {
        int v = sp(ctx).getInt("ball_keep_dp", 1);
        return v >= 1 && v <= 16 ? v : 1;
    }

    public static void setBallKeepAliveDp(Context ctx, int dp) {
        sp(ctx).edit().putInt("ball_keep_dp", Math.max(1, Math.min(16, dp))).apply();
    }

    /** 悬浮球默认位置（屏幕左上角起算的像素坐标）。 */
    public static final int BALL_DEFAULT_X = 0;
    public static final int BALL_DEFAULT_Y = 400;

    public static int ballX(Context ctx) {
        return sp(ctx).getInt("ball_x", BALL_DEFAULT_X);
    }

    public static int ballY(Context ctx) {
        return sp(ctx).getInt("ball_y", BALL_DEFAULT_Y);
    }

    /** 把悬浮球位置复位到默认。 */
    /**
     * 是否允许把悬浮球拖到屏幕外（含状态栏里）。
     *
     * <p>默认允许 —— 这是原有的行为，很多人就是靠把它停在屏幕边缘外沿少挡内容。
     * 关掉之后拖动会被夹在可视区域内，永远不会「拖出去够不着」。
     */
    public static boolean ballAllowOffscreen(Context ctx) {
        return sp(ctx).getBoolean("ball_allow_offscreen", true);
    }

    public static void setBallAllowOffscreen(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("ball_allow_offscreen", on).apply();
    }

    public static void resetBallPos(Context ctx) {
        setBallPos(ctx, BALL_DEFAULT_X, BALL_DEFAULT_Y);
    }

    public static void setBallPos(Context ctx, int x, int y) {
        sp(ctx).edit().putInt("ball_x", x).putInt("ball_y", y).apply();
    }

    // ------------------------------------------------------------------
    // 息屏省电（实验室）
    // ------------------------------------------------------------------

    /** 息屏闲置后释放 CPU 唤醒锁（默认关）。 */
    public static boolean wakeSaverEnabled(Context ctx) {
        return sp(ctx).getBoolean("wake_saver", false);
    }

    public static void setWakeSaverEnabled(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("wake_saver", on).apply();
    }

    /** 闲置多少分钟后释放（默认 10，范围 1-240）。 */
    public static int wakeSaverMinutes(Context ctx) {
        int m = sp(ctx).getInt("wake_saver_minutes", 10);
        return m >= 1 && m <= 240 ? m : 10;
    }

    public static void setWakeSaverMinutes(Context ctx, int m) {
        sp(ctx).edit().putInt("wake_saver_minutes", Math.max(1, Math.min(240, m))).apply();
    }

    public static boolean monet(Context ctx) {
        return sp(ctx).getBoolean("monet", false);
    }

    public static void setMonet(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("monet", on).apply();
    }

    /** 用户手动指定的兼容 bun 路径（Android 11 及以下用）。 */
    public static String bunCompatPath(Context ctx) {
        String v = sp(ctx).getString("bunCompatPath", "");
        return v == null ? "" : v;
    }

    public static void setBunCompatPath(Context ctx, String path) {
        sp(ctx).edit().putString("bunCompatPath", path == null ? "" : path).apply();
    }

    /** 签到站任务执行记录（JSON 数组字符串）。 */
    public static String wbLog(Context ctx) {
        String v = sp(ctx).getString("wbLog", "");
        return v == null ? "" : v;
    }

    public static void setWbLog(Context ctx, String json) {
        sp(ctx).edit().putString("wbLog", json == null ? "" : json).apply();
    }

    /**
     * 自动任务「今日已全部成功」的日期（yyyyMMdd）。
     *
     * <p>一轮自动任务全部成功后写入；当天后续的 onLaunch/onResume 不再发任何
     * 检查请求（之前每 30 分钟都要对每个账号查 3~4 个接口）。
     */
    public static String wbAutoDay(Context ctx) {
        String v = sp(ctx).getString("wbAutoDay", "");
        return v == null ? "" : v;
    }

    public static void setWbAutoDay(Context ctx, String day) {
        sp(ctx).edit().putString("wbAutoDay", day == null ? "" : day).apply();
    }

    /** 上次自动执行的时间戳（毫秒），用于避免回前台时频繁重复跑。 */
    public static long wbLastRun(Context ctx) {
        return sp(ctx).getLong("wbLastRun", 0L);
    }

    public static void setWbLastRun(Context ctx, long ts) {
        sp(ctx).edit().putLong("wbLastRun", ts).apply();
    }

    /**
     * 「自动对话」的单独开关（默认关）。
     *
     * <p>2026-12-20 实测：自动对话走 /console/chat/completions，发完约 1 分钟
     * WorkBuddy 以 invalid_grant: refresh token revoked 把账号踢下线。
     * 这个开关打开后，「自动签到跑哪些」里的「自动对话」才能勾。
     */
    public static boolean wbAutoChat(Context ctx) {
        return sp(ctx).getBoolean("wbAutoChat", false);
    }

    public static void setWbAutoChat(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("wbAutoChat", v).apply();
    }

    /** 签到站快照缓存（JSON：{day, snaps:[...]}，当天有效）。 */
    public static String wbCenterCache(Context ctx) {
        String v = sp(ctx).getString("wbCenterCache", "");
        return v == null ? "" : v;
    }

    public static void setWbCenterCache(Context ctx, String s) {
        sp(ctx).edit().putString("wbCenterCache", s == null ? "" : s).apply();
    }

    /** 自动任务「首次见到该账号」的日期表（JSON 对象：key -> yyyyMMdd）。 */
    public static String wbAutoFirstSeen(Context ctx) {
        String v = sp(ctx).getString("wbAutoFirstSeen", "");
        return v == null ? "" : v;
    }

    public static void setWbAutoFirstSeen(Context ctx, String json) {
        sp(ctx).edit().putString("wbAutoFirstSeen", json == null ? "" : json).apply();
    }

    /** 签到站模式：true=自动（进页面就跑一轮），false=手动。 */
    public static boolean wbAuto(Context ctx) {
        return sp(ctx).getBoolean("wbAuto", false);
    }

    public static void setWbAuto(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("wbAuto", v).apply();
    }

    /**
     * 自动签到要跑哪几项。
     *
     * <p>键：{@code 签到 / 对话 / 旅行 / 盲盒 / 连登 / 抽奖}。
     * 从没设置过时返回「当前的自动行为」—— 前五项全开、连登关闭
     * （连登兑换以前只能手动点，不该因为升级就悄悄开始消耗连签）。
     */
    public static Set<String> wbAutoTasks(Context ctx) {
        Set<String> saved = sp(ctx).getStringSet("wbAutoTasks", null);
        if (saved == null) {
            Set<String> d = new HashSet<>();
            d.add("签到");
            d.add("对话");
            d.add("旅行");
            d.add("盲盒");
            d.add("抽奖");
            return d;
        }
        return new HashSet<>(saved);
    }

    /** 是否已经让用户选过自动任务（用来决定第一次切自动要不要弹勾选）。 */
    public static boolean wbAutoTasksChosen(Context ctx) {
        return sp(ctx).getStringSet("wbAutoTasks", null) != null;
    }

    public static void setWbAutoTasks(Context ctx, Set<String> keys) {
        sp(ctx).edit().putStringSet("wbAutoTasks",
                keys == null ? new HashSet<String>() : new HashSet<>(keys)).apply();
    }

    /** 签到站当前选中的 WorkBuddy 账号键（workbuddy / workbuddy#xxx）。 */
    public static String wbAccount(Context ctx) {
        // 默认「全部账号」：一进来就是汇总视图
        String v = sp(ctx).getString("wbAccount", "ALL");
        return v == null || v.isEmpty() ? "ALL" : v;
    }

    public static void setWbAccount(Context ctx, String key) {
        sp(ctx).edit().putString("wbAccount", key == null ? "" : key).apply();
    }

    /** 新手引导（气泡式）是否已看过。 */
    public static boolean featureGuideSeen(Context ctx) {
        return sp(ctx).getBoolean("featureGuideSeen", false);
    }

    public static void setFeatureGuideSeen(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("featureGuideSeen", v).apply();
    }

    /** 时区自愈是否已执行过（写过就不再碰）。 */
    public static boolean tzFixed(Context ctx) {
        return sp(ctx).getBoolean("tzFixed", false);
    }

    public static void setTzFixed(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("tzFixed", v).apply();
    }

    // ---- 顶栏元素开关（位掩码）----
    /** 1=网关地址 2=插件 4=局域网 8=控制后台 16=精简网关(地址显示「网关」)。默认 7=地址+插件+局域网 */
    public static final int TOP_ADDR = 1, TOP_PLUGIN = 2, TOP_LAN = 4,
            TOP_CONSOLE = 8, TOP_COMPACT = 16;

    /**
     * 顶栏元素位掩码。
     *
     * <p>默认：精简网关（只显示「网关」两个字）+ 插件 + 局域网。
     *
     * <p>**老用户也要迁移**：以前默认是 {@code 地址+插件+局域网 = 7}，只改默认值
     * 对已经存过 mask 的人无效（他们看到的还是完整的 127.0.0.1:3425）。
     * 所以这里做一次性迁移：只把「恰好等于旧默认值 7」的迁成新默认，
     * 用户自己调过的其它组合一律不动。迁移后用 topbarMigrated 打标记，
     * 之后就算用户手动设回 7 也不会再被覆盖。
     */
    public static int topbarMask(Context ctx) {
        android.content.SharedPreferences p = sp(ctx);
        int stored = p.getInt("topbarMask", -1);
        if (stored < 0) {
            return TOP_COMPACT | TOP_PLUGIN | TOP_LAN;   // 从没设过
        }
        boolean migrated = p.getBoolean("topbarMigrated", false);
        if (!migrated) {
            // 旧版本允许「网关地址」和「精简网关」同时开着（两个开关语义重叠），
            // 结果 mask 里 ADDR|COMPACT 都有，顶栏显示的是完整地址（用户实测）。
            // 迁移规则：只要开着精简，就去掉地址位；只有地址没有精简的，也换成精简。
            int next = stored;
            if ((next & TOP_COMPACT) != 0) {
                next &= ~TOP_ADDR;
            } else if ((next & TOP_ADDR) != 0) {
                next = (next & ~TOP_ADDR) | TOP_COMPACT;
            }
            if (next != stored) {
                p.edit().putInt("topbarMask", next)
                        .putBoolean("topbarMigrated", true).apply();
            } else {
                p.edit().putBoolean("topbarMigrated", true).apply();
            }
            return next;
        }
        return stored;
    }

    public static boolean topbarOn(Context ctx, int bit) {
        return (topbarMask(ctx) & bit) != 0;
    }

    /**
     * 顶栏标题（那个「Magpie」英文）是否显示。
     *
     * <p>单独一个布尔而不是位掩码：默认必须是「显示」，而老用户存的 mask 里
     * 没有这一位，用掩码就得再写一次迁移。布尔默认 true 直接生效。
     */
    public static boolean topbarTitleOn(Context ctx) {
        return sp(ctx).getBoolean("topbarTitle", true);
    }

    public static void setTopbarTitleOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("topbarTitle", on).apply();
    }

    /** 顶栏有效胶囊数：网关(ADDR/COMPACT)只算 1 个。 */
    public static int topbarVisibleCount(int mask) {
        int n = 0;
        if ((mask & (TOP_ADDR | TOP_COMPACT)) != 0) {
            n++;
        }
        if ((mask & TOP_PLUGIN) != 0) {
            n++;
        }
        if ((mask & TOP_LAN) != 0) {
            n++;
        }
        if ((mask & TOP_CONSOLE) != 0) {
            n++;
        }
        return n;
    }

    /** 写入前收敛：ADDR/COMPACT 互斥；最多 4 个胶囊（放不下由 TopBarView 降级）。 */
    private static int sanitizeTopbarMask(int mask) {
        // ADDR / COMPACT 互斥：同时存在时只保留 COMPACT
        if ((mask & TOP_ADDR) != 0 && (mask & TOP_COMPACT) != 0) {
            mask &= ~TOP_ADDR;
        }
        int out = 0;
        int n = 0;
        if ((mask & (TOP_ADDR | TOP_COMPACT)) != 0) {
            out |= (mask & TOP_COMPACT) != 0 ? TOP_COMPACT : TOP_ADDR;
            n++;
        }
        if ((mask & TOP_PLUGIN) != 0 && n < 4) {
            out |= TOP_PLUGIN;
            n++;
        }
        if ((mask & TOP_LAN) != 0 && n < 4) {
            out |= TOP_LAN;
            n++;
        }
        if ((mask & TOP_CONSOLE) != 0 && n < 4) {
            out |= TOP_CONSOLE;
            n++;
        }
        return out;
    }

    public static void setTopbarMask(Context ctx, int mask) {
        // 收敛掩码（ADDR/COMPACT 互斥、最多 4 个）；放不下由组件降级处理
        int clean = sanitizeTopbarMask(mask);
        // 打上迁移标记：用户手动设过之后，别再被默认值迁移覆盖
        sp(ctx).edit().putInt("topbarMask", clean)
                .putBoolean("topbarMigrated", true).apply();
    }

    public static void toggleTopbar(Context ctx, int bit) {
        setTopbarMask(ctx, topbarMask(ctx) ^ bit);
    }

    // ---- 布局/字体档位：0=自适应(默认) 1=小 2=适中 3=大 ----
    public static int layoutMode(Context ctx) {
        int i = sp(ctx).getInt("uiLayoutMode", 0);
        return Math.max(0, Math.min(3, i));
    }

    public static void setLayoutMode(Context ctx, int i) {
        sp(ctx).edit().putInt("uiLayoutMode", Math.max(0, Math.min(3, i))).apply();
    }

    // ---- 界面字号档位（0=跟随系统，1..4 为额外倍率） ----
    /** 用户选的界面字号档位倍率；跟随系统时返回 1.0。 */
    public static float textScaleMul(Context ctx) {
        int i = sp(ctx).getInt("uiTextScale", 0);
        if (i <= 0) {
            return 1f;
        }
        float[] m = {1f, 0.92f, 1.08f, 1.18f, 1.28f};
        return m[Math.min(i, m.length - 1)];
    }

    public static int textScaleIndex(Context ctx) {
        int i = sp(ctx).getInt("uiTextScale", 0);
        return Math.max(0, Math.min(4, i));
    }

    public static void setTextScaleIndex(Context ctx, int i) {
        sp(ctx).edit().putInt("uiTextScale", Math.max(0, Math.min(4, i))).apply();
    }

    /** 主题种子色索引（0..7，对应 M3.SEEDS）。 */
    public static int seed(Context ctx) {
        int i = sp(ctx).getInt("seed", 0);
        return Math.max(0, Math.min(M3.SEEDS.length - 1, i));
    }

    public static void setSeed(Context ctx, int i) {
        sp(ctx).edit().putInt("seed", Math.max(0, Math.min(M3.SEEDS.length - 1, i))).apply();
    }

    /** The key the Web UI asks for. Generated once and kept, so the WebView
     *  can be pointed at {@code /?k=…} without scraping magpie's stdout. */
    public static synchronized String webKey(Context ctx) {
        // 已固定（locked 有效）就永远用它，不因任何重置而变。
        String locked = sp(ctx).getString(WEBKEY_LOCKED, "");
        if (locked != null && locked.length() >= 8) {
            return locked;
        }
        String k = sp(ctx).getString(WEBKEY, null);
        if (k == null || k.length() < 8) {
            k = newKey();
            // commit：同步落盘，防止进程被杀丢 key（key 不同步的源头之一）
            sp(ctx).edit().putString(WEBKEY, k).commit();
        }
        return k;
    }

    /**
     * 用 magpie 实际打印的 key 覆盖本地（同步落盘，必须成功）。
     * 若用户此前「固定」过 key，也一并更新锁定值——真实 key 才是权威，避免继续 401。
     */
    public static synchronized void setWebKey(Context ctx, String key) {
        if (key == null || key.length() < 8) {
            return;
        }
        android.content.SharedPreferences.Editor e = sp(ctx).edit().putString(WEBKEY, key);
        String locked = sp(ctx).getString(WEBKEY_LOCKED, "");
        if (locked != null && locked.length() >= 8) {
            e.putString(WEBKEY_LOCKED, key);
        }
        e.commit(); // 同步落盘
    }

    /** 当前固定的 key（没固定返回 ""）。 */
    public static synchronized String webKeyLocked(Context ctx) {
        String v = sp(ctx).getString(WEBKEY_LOCKED, "");
        return v == null ? "" : v;
    }

    /** 固定当前 key：把当前 webKey 写入 locked，并确保 WEBKEY 也是它。返回固定后的值。 */
    public static synchronized String lockWebKey(Context ctx) {
        String cur = webKey(ctx); // 现有：读 WEBKEY，空/短则生成
        sp(ctx).edit().putString(WEBKEY_LOCKED, cur).putString(WEBKEY, cur).apply();
        return cur;
    }

    /** 是否已固定 key。 */
    public static boolean isWebKeyLocked(Context ctx) {
        return !webKeyLocked(ctx).isEmpty();
    }

    /**
     * 「上次清扫时的版本指纹」：版本号 + 内核二进制的大小/时间。
     *
     * <p>变了就说明刚升级过 App 或换过内核，启动前要做一次无条件清扫。
     * 存成字符串，比较起来简单，也不需要迁移。
     */
    public static String lastSweepKey(Context ctx) {
        return sp(ctx).getString("last_sweep_key", "");
    }

    public static void setLastSweepKey(Context ctx, String key) {
        sp(ctx).edit().putString("last_sweep_key", key == null ? "" : key).commit();
    }

    public static void setHost(Context ctx, String h) {
        if (h != null && !h.trim().isEmpty()) {
            sp(ctx).edit().putString(HOST, h.trim()).apply();
        }
    }

    /** 控制后台最后停留的完整 URL（含 ?k=，仅 http/https 内部页）。 */
    public static String lastWebUrl(Context ctx) {
        String v = sp(ctx).getString("last_web_url", "");
        return v == null ? "" : v;
    }

    public static void setLastWebUrl(Context ctx, String url) {
        if (url == null) {
            return;
        }
        String u = url.trim();
        if (u.isEmpty() || u.length() > 2000) {
            return;
        }
        String low = u.toLowerCase(java.util.Locale.US);
        if (!low.startsWith("http://") && !low.startsWith("https://")) {
            return; // 只存 http(s)，别存 javascript:/data:
        }
        sp(ctx).edit().putString("last_web_url", u).apply();
    }

    public static void setPort(Context ctx, String p) {
        try {
            int v = Integer.parseInt(p.trim());
            // 端口下限 1024：<1024 是特权端口，普通 App 绑定会 EACCES 空转重试。
            if (v >= 1024 && v < 65536) {
                sp(ctx).edit().putString(PORT, String.valueOf(v)).apply();
            }
        } catch (Exception ignored) {
        }
    }

    public static void setLan(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(LAN, on).apply();
    }

    /** 是否从系统「最近任务/多任务」里隐藏（防手滑划掉）。 */
    public static boolean hideFromRecents(Context ctx) {
        return sp(ctx).getBoolean("hide_recents", false);
    }

    public static void setHideFromRecents(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("hide_recents", on).apply();
    }

    /** 端口冲突的 Toast 是否已提示过（每个 App 进程提示一次）。 */
    public static boolean portConflictToastShown(Context ctx) {
        return sp(ctx).getBoolean("port_conflict_toast", false);
    }

    public static void setPortConflictToastShown(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("port_conflict_toast", on).apply();
    }

    /** 用户已「知道了」的冲突端口（同端口不再显示横幅；换端口后重新提示）。默认 0。 */
    public static int portConflictDismissedPort(Context ctx) {
        return sp(ctx).getInt("port_conflict_dismissed", 0);
    }

    public static void setPortConflictDismissedPort(Context ctx, int port) {
        sp(ctx).edit().putInt("port_conflict_dismissed", port).apply();
    }

    /** 静音音频保活（MediaSession + 静态 AudioTrack）。默认关闭（增强手段，用户主动开）。 */
    public static boolean silentAudio(Context ctx) {
        return sp(ctx).getBoolean("silent_audio_keepalive", false);
    }

    public static void setSilentAudio(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("silent_audio_keepalive", on).apply();
    }

    /** 无障碍防冻结通道（不读屏）。默认关闭，需用户去系统无障碍设置里手动勾选。 */
    public static boolean a11yKeepAlive(Context ctx) {
        return sp(ctx).getBoolean("accessibility_keepalive", false);
    }

    public static void setA11yKeepAlive(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("accessibility_keepalive", on).apply();
    }

    /** 免 root 自动恢复：JobScheduler 定时自检（默认关）。 */
    public static boolean autoReviveJob(Context ctx) {
        return sp(ctx).getBoolean("auto_revive_job", true);   // 默认开启：定时自检并自动重启
    }

    public static void setAutoReviveJob(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("auto_revive_job", on).apply();
    }

    /** 免 root 自动恢复：AlarmManager 精确唤醒（默认关）。 */
    public static boolean autoReviveAlarm(Context ctx) {
        return sp(ctx).getBoolean("auto_revive_alarm", true);   // 默认开启：精确唤醒更准时
    }

    public static void setAutoReviveAlarm(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("auto_revive_alarm", on).apply();
    }

    /** 内核有新版时是否弹提示（toast）。默认开。 */
    public static boolean kernelUpdateTip(Context ctx) {
        return sp(ctx).getBoolean("kernel_update_tip", true);
    }

    public static void setKernelUpdateTip(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("kernel_update_tip", on).apply();
    }

    public static void setAutostart(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean(AUTOSTART, on).apply();
    }

    public static void setUpdateFeed(Context ctx, String url) {
        if (url == null || url.trim().isEmpty()) {
            sp(ctx).edit().remove(UPDATE_FEED).apply();
        } else {
            sp(ctx).edit().putString(UPDATE_FEED, url.trim()).apply();
        }
    }

    /** magpie's own key format: 16 random bytes, hex — see
     *  gui.webKey/gui.NewWebKey in the Go source. */
    private static String newKey() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder(32);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xf, 16));
            sb.append(Character.forDigit(x & 0xf, 16));
        }
        return sb.toString();
    }
}
