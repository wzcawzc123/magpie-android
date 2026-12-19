package com.magpie.android;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 供应商图标：把 magpie 的 icon 名对到打包进 APK 的 PNG 上。
 *
 * <p>magpie 的图标是 {@code /icons/<name>.svg} 这类静态资源（<b>不是</b>
 * {@code /api/icons/}，那个只服务用户上传的图），Android 原生 ImageView
 * 又解析不了 SVG。所以常用厂商的 SVG 在构建期用 cairosvg 转成 144×144 的
 * PNG，放在 {@code res/drawable-nodpi/pv_*.png}，这里只做名字映射。
 *
 * <p>映射两级：
 * <ol>
 *   <li>先按 icon 名（{@code workbuddy-color}）直接查</li>
 *   <li>查不到就退回 provider id（{@code workbuddy}），再退回 preset id</li>
 * </ol>
 * 都没有就返回 0，调用方画一个首字母圆底。
 */
final class ProviderIcons {

    /** icon 名 → drawable 名。key 一律小写。 */
    private static final Map<String, String> BY_ICON = new HashMap<>();
    /** provider id / preset id → drawable 名。 */
    private static final Map<String, String> BY_ID = new HashMap<>();
    /** drawable 名 → 资源 id 缓存：避免每次渲染都反射 getIdentifier（列表滚动掉帧）。 */
    private static final Map<String, Integer> ID_CACHE = new HashMap<>();

    static {
        BY_ICON.put("workbuddy-color", "pv_workbuddy_color");
        BY_ICON.put("workbuddy", "pv_workbuddy_color");
        BY_ICON.put("antigravity-color", "pv_antigravity_color");
        BY_ICON.put("antigravity", "pv_antigravity_color");
        BY_ICON.put("trae", "pv_trae");
        // 这几个以前缺映射，账号页只能显示首字母：
        // qwenwork 的 icon 是 qoder，zcode / sensenova-color 是各自的品牌图标，
        // generic 是网页里那个立方体占位（所有没专属图标的供应商都用它）。
        BY_ICON.put("qoder", "pv_qoder");
        BY_ICON.put("zcode", "pv_zcode");
        BY_ICON.put("sensenova-color", "pv_sensenova");
        BY_ICON.put("sensenova", "pv_sensenova");
        BY_ICON.put("generic", "pv_generic");
        BY_ICON.put("qwen-color", "pv_qwen_color");
        BY_ICON.put("qwen", "pv_qwen_color");
        BY_ICON.put("openai", "pv_openai");
        BY_ICON.put("anthropic", "pv_anthropic");
        BY_ICON.put("claude-color", "pv_claude_color");
        BY_ICON.put("claude", "pv_claude_color");
        BY_ICON.put("codex-color", "pv_codex_color");
        BY_ICON.put("gemini-color", "pv_gemini_color");
        BY_ICON.put("gemini", "pv_gemini_color");
        BY_ICON.put("deepseek-color", "pv_deepseek_color");
        BY_ICON.put("deepseek", "pv_deepseek_color");
        BY_ICON.put("zhipu-color", "pv_zhipu_color");
        BY_ICON.put("chatglm-color", "pv_chatglm_color");
        BY_ICON.put("moonshot", "pv_moonshot");
        BY_ICON.put("kimi", "pv_kimi");
        BY_ICON.put("openrouter", "pv_openrouter");
        BY_ICON.put("siliconcloud-color", "pv_siliconcloud_color");
        BY_ICON.put("volcengine-color", "pv_volcengine_color");
        BY_ICON.put("baidu-color", "pv_baidu_color");
        BY_ICON.put("tencent-color", "pv_tencent_color");
        BY_ICON.put("xai", "pv_xai");
        BY_ICON.put("mistral-color", "pv_mistral_color");
        BY_ICON.put("groq", "pv_groq");
        BY_ICON.put("together-color", "pv_together_color");
        BY_ICON.put("fireworks-color", "pv_fireworks_color");
        BY_ICON.put("cerebras", "pv_cerebras");
        BY_ICON.put("perplexity-color", "pv_perplexity_color");
        BY_ICON.put("copilot-color", "pv_copilot_color");
        BY_ICON.put("cursor", "pv_cursor");
        BY_ICON.put("windsurf", "pv_windsurf");
        BY_ICON.put("cline", "pv_cline");
        BY_ICON.put("opencode", "pv_opencode");
        BY_ICON.put("zed", "pv_zed");
        BY_ICON.put("ollama", "pv_ollama");
        BY_ICON.put("lmstudio", "pv_lmstudio");

        BY_ID.put("workbuddy", "pv_workbuddy_color");
        BY_ID.put("antigravity", "pv_antigravity_color");
        BY_ID.put("trae-cn", "pv_trae");
        BY_ID.put("trae", "pv_trae");
        BY_ID.put("qwenwork", "pv_qwen_color");
        BY_ID.put("qwen", "pv_qwen_color");
        BY_ID.put("marvis", "pv_tencent_color");
        BY_ID.put("raccoon", "pv_siliconcloud_color");
        BY_ID.put("tianshuapi", "pv_openai");
        BY_ID.put("kimi", "pv_kimi");
        BY_ID.put("moonshot", "pv_moonshot");
        BY_ID.put("deepseek", "pv_deepseek_color");
        BY_ID.put("zhipu", "pv_zhipu_color");
        BY_ID.put("zai", "pv_zhipu_color");
        BY_ID.put("openrouter", "pv_openrouter");
        BY_ID.put("siliconcloud", "pv_siliconcloud_color");
        BY_ID.put("volcengine", "pv_volcengine_color");
        BY_ID.put("openai", "pv_openai");
        BY_ID.put("anthropic", "pv_anthropic");
        BY_ID.put("claude", "pv_claude_color");
        BY_ID.put("claude-code", "pv_claude_color");
        BY_ID.put("codex", "pv_codex_color");
        BY_ID.put("gemini", "pv_gemini_color");
        BY_ID.put("cursor", "pv_cursor");
        BY_ID.put("windsurf", "pv_windsurf");
        BY_ID.put("cline", "pv_cline");
        BY_ID.put("opencode", "pv_opencode");
        BY_ID.put("zed", "pv_zed");
        BY_ID.put("ollama", "pv_ollama");
        BY_ID.put("lmstudio", "pv_lmstudio");
        BY_ID.put("xai", "pv_xai");
        BY_ID.put("mistral", "pv_mistral_color");
        BY_ID.put("groq", "pv_groq");
        BY_ID.put("together", "pv_together_color");
        BY_ID.put("fireworks", "pv_fireworks_color");
        BY_ID.put("cerebras", "pv_cerebras");
        BY_ID.put("perplexity", "pv_perplexity_color");
        BY_ID.put("copilot", "pv_copilot_color");
        BY_ID.put("baidu", "pv_baidu_color");
        BY_ID.put("tencent", "pv_tencent_color");
    }

    private ProviderIcons() {
    }

    /**
     * 一个供应商该用的图标资源 id；没有返回 0。
     *
     * @param icon   providerJSON.icon（magpie 的图标名）
     * @param id     provider id
     * @param preset preset id
     */
    static int of(Context ctx, String icon, String id, String preset) {
        String name = lookup(icon);
        if (name == null) {
            name = lookup(id);
        }
        if (name == null) {
            name = lookup(preset);
        }
        if (name == null) {
            return 0;
        }
        // 缓存 name → resId：列表滚动时不再每次都走 getIdentifier 反射查找（掉帧）。
        Integer cached;
        synchronized (ID_CACHE) {
            cached = ID_CACHE.get(name);
        }
        if (cached != null) {
            return cached;
        }
        int rid;
        try {
            rid = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
        } catch (Exception e) {
            rid = 0;
        }
        synchronized (ID_CACHE) {
            ID_CACHE.put(name, rid);
        }
        return rid;
    }

    static int ofProvider(Context ctx, JSONObject p) {
        return of(ctx,
                NativeData.str(p, "icon", ""),
                NativeData.str(p, "id", ""),
                NativeData.str(p, "preset", ""));
    }

    static int ofPreset(Context ctx, JSONObject pr) {
        return of(ctx,
                NativeData.str(pr, "icon", ""),
                NativeData.str(pr, "id", ""),
                NativeData.str(pr, "id", ""));
    }

    private static String lookup(String key) {
        if (key == null) {
            return null;
        }
        String k = key.trim().toLowerCase(Locale.US);
        if (k.isEmpty()) {
            return null;
        }
        String n = BY_ICON.get(k);
        if (n == null) {
            n = BY_ID.get(k);
        }
        return n;
    }

    // ------------------------------------------------------------------
    // 用户自己上传的供应商图标（magpie 的 icon 形如 file:<hash>.png）
    // ------------------------------------------------------------------

    /**
     * 远程图标的本地缓存目录。
     *
     * <p>为什么不用内存缓存：列表滚动会反复渲染同一批图标，内存里存一份
     * Bitmap 几十个就是几 MB；落盘之后每次解码很快，进程重启也不用重下。
     */
    private static File iconCacheDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "provider-icons");
        if (!d.isDirectory()) {
            d.mkdirs();
        }
        return d;
    }

    /** {@code file:<hash>.<ext>} → {@code <hash>.<ext>}；不是这种格式返回 null。 */
    static String remoteName(String icon) {
        if (icon == null) {
            return null;
        }
        String k = icon.trim();
        if (!k.startsWith("file:")) {
            return null;
        }
        String n = k.substring(5).trim();
        // 只认纯文件名，挡住 ../ 之类
        if (n.isEmpty() || n.contains("/") || n.contains("\\") || n.contains("..")) {
            return null;
        }
        return n;
    }

    /**
     * 取一张已经缓存好的远程图标；没有（或解不出来）返回 null。
     *
     * <p>只解 PNG / JPEG / WebP —— 这几种 BitmapFactory 原生支持。
     * {@code .ico} 和 {@code .svg} 解不了，返回 null 让调用方退回占位图标：
     * ico 是 Windows 图标容器，svg 要专门解析器，为两个供应商引一套解析器不值。
     */
    static android.graphics.drawable.BitmapDrawable cachedRemote(Context ctx, String icon) {
        String name = remoteName(icon);
        if (name == null) {
            return null;
        }
        String lower = name.toLowerCase(Locale.US);
        if (!(lower.endsWith(".png") || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg") || lower.endsWith(".webp"))) {
            return null;
        }
        File f = new File(iconCacheDir(ctx), name);
        if (!f.isFile() || f.length() <= 0) {
            return null;
        }
        // 内存缓存：账号页每轮渲染（缓存渲染 + 网络渲染 + 40 秒自动刷新）
        // 都会问一次，每次都从磁盘全量解码会明显掉帧。
        String key = f.getAbsolutePath() + ":" + f.lastModified() + ":" + f.length();
        android.graphics.Bitmap hit = memoryCache.get(key);
        if (hit != null && !hit.isRecycled()) {
            return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), hit);
        }
        try {
            android.graphics.Bitmap bmp = decodeSampled(f, TARGET_PX);
            if (bmp == null) {
                return null;
            }
            memoryCache.put(key, bmp);
            return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 图标实际显示约 34dp，按 2x~3x 采样到 144px 足够，不必解原图。 */
    private static final int TARGET_PX = 144;

    /** 用户上传图标的内存缓存上限。按 144px RGBA 算，一张约 80KB。 */
    private static final int CACHE_BYTES = 4 * 1024 * 1024;

    /** 单个图标文件的下载上限，超过就不收（防止一个超大图把内存打爆）。 */
    private static final long MAX_ICON_BYTES = 2 * 1024 * 1024;

    private static final android.util.LruCache<String, android.graphics.Bitmap> memoryCache =
            new android.util.LruCache<String, android.graphics.Bitmap>(CACHE_BYTES) {
                @Override
                protected int sizeOf(String k, android.graphics.Bitmap v) {
                    return v == null ? 0 : v.getByteCount();
                }
            };

    /** 按目标尺寸采样解码（先读 bounds，再算 inSampleSize），避免解全尺寸大图。 */
    private static android.graphics.Bitmap decodeSampled(File f, int targetPx) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int w = o.outWidth;
            int h = o.outHeight;
            if (w <= 0 || h <= 0) {
                return null;
            }
            int sample = 1;
            while (Math.max(w, h) / (sample * 2) >= targetPx) {
                sample *= 2;
            }
            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            return android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), d);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 统一入口：优先远程位图，其次内置矢量/PNG，都没有返回 null。 */
    static android.graphics.drawable.Drawable drawable(Context ctx,
                                                       String icon, String id, String preset) {
        android.graphics.drawable.BitmapDrawable bmp = cachedRemote(ctx, icon);
        if (bmp != null) {
            return bmp;
        }
        int res = of(ctx, icon, id, preset);
        if (res != 0) {
            try {
                return ctx.getDrawable(res);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 后台把一批供应商的远程图标下到本地（已缓存的跳过）。
     *
     * <p>调用方在拿到 {@code /api/providers} 之后调一次即可；下完再刷新页面，
     * 用户就能看到自己上传的图标，而不用等下一次进页面。
     */
    static void prefetch(Context ctx, org.json.JSONArray providers) {
        if (providers == null || providers.length() == 0) {
            return;
        }
        final java.util.List<String> todo = new java.util.ArrayList<>();
        File dir = iconCacheDir(ctx);
        for (int i = 0; i < providers.length(); i++) {
            JSONObject p = NativeData.at(providers, i);
            if (p == null) {
                continue;
            }
            String n = remoteName(NativeData.str(p, "icon", ""));
            if (n == null) {
                continue;
            }
            String lower = n.toLowerCase(Locale.US);
            if (!(lower.endsWith(".png") || lower.endsWith(".jpg")
                    || lower.endsWith(".jpeg") || lower.endsWith(".webp"))) {
                continue;   // ico / svg 解不了，不下
            }
            if (!new File(dir, n).isFile()) {
                todo.add(n);
            }
        }
        if (todo.isEmpty()) {
            return;
        }
        final Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            for (String n : todo) {
                downloadIcon(app, n, dir);
            }
        }, "provider-icons");
        t.setDaemon(true);
        t.start();
    }

    /** 从网关的 /api/icons/ 拉一张图标存到本地。失败静默（下次再试）。 */
    private static void downloadIcon(Context ctx, String name, File dir) {
        java.net.HttpURLConnection c = null;
        try {
            java.net.URL url = new java.net.URL("http://"
                    + Prefs.browserHost(ctx) + ":" + GatewayService.webPort(ctx)
                    + "/api/icons/" + java.net.URLEncoder.encode(name, "UTF-8"));
            c = (java.net.HttpURLConnection) url.openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(6000);
            c.setRequestProperty("Cookie",
                    "magpie_web_" + GatewayService.webPort(ctx) + "=" + Prefs.webKey(ctx));
            if (c.getResponseCode() != 200) {
                return;
            }
            File tmp = new File(dir, "." + name + ".tmp");
            long total = 0;
            boolean tooBig = false;
            try (java.io.InputStream in = c.getInputStream();
                 java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) {
                    total += r;
                    if (total > MAX_ICON_BYTES) {
                        // 超过上限：不完整收下，删临时文件
                        tooBig = true;
                        break;
                    }
                    out.write(buf, 0, r);
                }
            }
            if (tooBig) {
                tmp.delete();
                AppTrace.add("icons", "图标超过 " + (MAX_ICON_BYTES / 1024)
                        + "KB 上限，已拒绝: " + name);
                return;
            }
            File dst = new File(dir, name);
            if (!tmp.renameTo(dst)) {
                tmp.delete();
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 首字母兜底：没有图标时画一个字母圆底。 */
    static String initial(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "?";
        }
        String t = name.trim();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                return String.valueOf(Character.toUpperCase(c));
            }
        }
        return t.substring(0, 1).toUpperCase(Locale.US);
    }
}
