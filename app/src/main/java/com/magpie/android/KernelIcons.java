package com.magpie.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.caverock.androidsvg.SVG;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 内核图标加载器：完全按 magpie 网页端 {@code app.js icon()} 的口径解析
 * {@code icon} 字段，图标从内核 HTTP 接口实时取，不再依赖壳里手写的
 * name→drawable 映射（{@link ProviderIcons}）。
 *
 * <p>解析规则（与网页端一一对应）：
 * <ul>
 *   <li>空 / {@code generic} → 画网页端同一个六边形占位图标</li>
 *   <li>{@code file:<name>} 用户上传的图 → {@code GET /api/icons/<name>}（内核返回原始图）</li>
 *   <li>含 {@code :} 或 {@code /} 的其它值 → 同网页端，按 generic 处理</li>
 *   <li>以内置名结尾的 {@code -color} 或网页 PNG 名单里的名字 → {@code /icons/<name>.svg|.png}，原色显示</li>
 *   <li>其余内置名 → {@code /icons/<name>.svg}，按网页端 CSS mask 的口径单色着色</li>
 * </ul>
 *
 * <p>SVG 由随包的 AndroidSVG 解析成位图；取过的原始字节落盘缓存，位图有内存
 * LRU 缓存，列表反复重建不会重复请求。
 */
final class KernelIcons {

    private static final String TAG = "MagpieIcons";

    /** 网页端 app.js 里 pngIcons 集合（这些内置图标只有 PNG，其余是 SVG）。 */
    private static final Set<String> PNG_ICONS = new HashSet<>(Arrays.asList(
            "aigocode", "crush", "zcode", "alma", "hanako", "cindy", "lody", "typesafe",
            "atomcode", "snow", "mlx-serve", "gpustack", "mothx", "zoo-code",
            "kimi-code-desktop", "catpaw", "openbot", "avibe", "kun", "nowledge-mem",
            "orca", "pi-desktop", "popagent", "hindsight", "copilot-app"));

    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private static final LruCache<String, Bitmap> MEM =
            new LruCache<String, Bitmap>(8 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value == null ? 0 : value.getByteCount();
                }
            };

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "magpie-icons");
        t.setDaemon(true);
        return t;
    });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private KernelIcons() {
    }

    /**
     * 常用 agent/订阅 id → 核心 icon 名（核心源码里逐个查证）。
     * 只在 providers 快照没带 icon 字段时兜底用。
     */
    static String agentFallbackIcon(String id) {
        if (id == null) return "";
        switch (id) {
            case "claude": return "claudecode-color";
            case "codex": return "codex-color";
            case "chatgpt-api": return "openai";
            case "cursor": return "cursor";
            case "grok": return "grok";
            case "copilot": return "githubcopilot";
            case "zcode": return "zcode";
            case "workbuddy": return "workbuddy-color";
            case "workbuddy-ai": return "workbuddy-color";
            case "commandcode-plan": return "commandcode";
            case "qoder": return "qoder";
            case "qoder-cn": return "qoder";
            case "devin": return "devin";
            case "zed": return "zed";
            case "factory": return "factory";
            case "mimo-app": return "mimocode";
            case "kiro": return "kiro-color";
            case "gemini": return "geminicli-color";
            case "antigravity": return "antigravity-color";
            default: return "";
        }
    }

    /**
     * 通用图标块：首字母垫底 + 内核图标异步加载（加载成功/兜底后隐藏首字母）。
     * 与供应商管理页 iconTile 同一套，主页账号卡片、添加供应商、实时面板共用。
     */
    static View tile(Context ctx, Ui ui, String icon, String name, int sizeDp) {
        int px = ui.dp(sizeDp);
        FrameLayout box = new FrameLayout(ctx);
        box.setLayoutParams(new LinearLayout.LayoutParams(px, px));

        TextView letter = ui.text(ProviderIcons.initial(name),
                Math.max(9f, sizeDp * 0.42f), M3.ON_PRIMARY_CONTAINER, true);
        letter.setGravity(Gravity.CENTER);
        letter.setBackground(ui.round(ui.col(M3.PRIMARY_CONTAINER), sizeDp / 2f));
        box.addView(letter, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadInto(ctx, iv, icon, ui.dp(Math.max(48, sizeDp + 14)),
                ui.col(M3.ON_SURFACE_VARIANT), letter);
        return box;
    }

    // ------------------------------------------------------------------
    // 对外：把图标绑到 ImageView 上（异步 / 内存缓存命中即同步）
    // ------------------------------------------------------------------

    /**
     * 给 ImageView 装上内核图标。{@code letter} 是加载期间垫底的首字母块，
     * 拿到图（或兜底 generic）后隐藏。
     */
    static void loadInto(final Context ctx, final ImageView iv, final String icon,
                         final int sizePx, final int monoColor, final View letter) {
        final String name = icon == null ? "" : icon.trim();
        final String key = memKey(name, sizePx, monoColor);
        Bitmap cached = MEM.get(key);
        if (cached != null) {
            iv.setImageBitmap(cached);
            if (letter != null) {
                letter.setVisibility(View.GONE);
            }
            return;
        }
        iv.setTag(key);
        final Context app = ctx.getApplicationContext();
        POOL.execute(() -> {
            Bitmap bm = bitmap(app, name, sizePx, monoColor);
            if (bm == null) {
                bm = generic(app, sizePx, monoColor);
            }
            if (bm == null) {
                return;
            }
            MEM.put(key, bm);
            final Bitmap out = bm;
            MAIN.post(() -> {
                if (key.equals(iv.getTag())) {
                    iv.setImageBitmap(out);
                    if (letter != null) {
                        letter.setVisibility(View.GONE);
                    }
                }
            });
        });
    }

    // ------------------------------------------------------------------
    // 解析与加载
    // ------------------------------------------------------------------

    private static String memKey(String name, int sizePx, int monoColor) {
        return name + "|" + sizePx + "|" + monoColor;
    }

    /**
     * 取这个 icon 名的位图；失败返回 null（调用方兜底 generic）。
     * 会在后台线程里同步网络/磁盘 IO，不要在主线程调。
     */
    private static Bitmap bitmap(Context ctx, String name, int sizePx, int monoColor) {
        if (name == null || name.isEmpty() || "generic".equals(name)) {
            return generic(ctx, sizePx, monoColor);
        }
        boolean mono = true;
        String path;
        if (name.startsWith("file:")) {
            mono = false;
            path = "/api/icons/" + enc(name.substring(5));
        } else if (name.indexOf(':') >= 0 || name.indexOf('/') >= 0) {
            // 网页端：带 : 或 / 的值一律画 generic，不发起加载
            return generic(ctx, sizePx, monoColor);
        } else {
            if (name.endsWith("-color")) {
                mono = false;
                path = "/icons/" + enc(name) + ".svg";
            } else if (PNG_ICONS.contains(name)) {
                mono = false;
                path = "/icons/" + enc(name) + ".png";
            } else {
                path = "/icons/" + enc(name) + ".svg";
            }
        }
        byte[] raw = fetch(ctx, path);
        if (raw == null) {
            return null;
        }
        Bitmap bm = decode(raw, path, sizePx);
        if (bm == null) {
            return null;
        }
        if (mono) {
            bm = tint(bm, monoColor);
        }
        return bm;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }

    /** 取内核资源：先查磁盘缓存，没有就带 web key cookie 请求 HTTP 并写缓存。 */
    private static byte[] fetch(Context ctx, String path) {
        File dir = new File(ctx.getCacheDir(), "kernel-icons");
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        File cacheFile = new File(dir, md5(path) + ".bin");
        if (cacheFile.isFile() && cacheFile.length() > 0 && cacheFile.length() <= MAX_BYTES) {
            try {
                return readAll(new FileInputStream(cacheFile));
            } catch (Throwable ignored) {
            }
        }
        HttpURLConnection c = null;
        try {
            URL u = new URL(MagpieApi.base(ctx) + path);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("Cookie", MagpieApi.cookie(ctx));
            c.setRequestProperty("User-Agent", "magpie-android");
            int code = c.getResponseCode();
            if (code != 200) {
                return null;
            }
            byte[] raw = readAll(c.getInputStream());
            if (raw == null || raw.length == 0 || raw.length > MAX_BYTES) {
                return null;
            }
            try {
                File tmp = new File(dir, md5(path) + ".tmp");
                FileOutputStream o = new FileOutputStream(tmp);
                try {
                    o.write(raw);
                } finally {
                    o.close();
                }
                if (!tmp.renameTo(cacheFile)) {
                    tmp.delete();
                }
            } catch (Throwable ignored) {
            }
            return raw;
        } catch (Throwable t) {
            Log.d(TAG, "fetch " + path + " failed: " + t);
            return null;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > MAX_BYTES) {
                    return null;
                }
            }
        } finally {
            in.close();
        }
        return bos.toByteArray();
    }

    private static Bitmap decode(byte[] raw, String path, int sizePx) {
        boolean svg = path.toLowerCase().endsWith(".svg");
        if (!svg) {
            String head = "";
            try {
                head = new String(raw, 0, Math.min(raw.length, 128), "UTF-8").trim();
            } catch (Throwable ignored) {
            }
            if (!head.startsWith("<")) {
                Bitmap bm = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                if (bm != null) {
                    return fitIcon(bm, sizePx);
                }
            }
        }
        return svgBitmap(raw, sizePx);
    }

    /** SVG → 位图（AndroidSVG），裁掉透明留白后铺满方形画布。 */
    private static Bitmap svgBitmap(byte[] raw, int sizePx) {
        try {
            // 先按 2 倍（至少 96px）渲染，裁边放大时不糊
            int render = Math.min(512, Math.max(sizePx * 2, 96));
            SVG svg = SVG.getFromInputStream(new ByteArrayInputStream(raw));
            svg.setDocumentWidth(render);
            svg.setDocumentHeight(render);
            Bitmap bm = Bitmap.createBitmap(render, render, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            svg.renderToCanvas(c);
            return fitIcon(bm, sizePx);
        } catch (Throwable t) {
            Log.d(TAG, "svg render failed: " + t);
            return null;
        }
    }

    /**
     * 裁掉透明边并等比铺满方形画布：核心的 SVG 自带留白各不相同，
     * 不裁的话有的图标会显得比其他小很多（真机反馈）。
     */
    private static Bitmap fitIcon(Bitmap src, int sizePx) {
        if (src == null || sizePx <= 0) return src;
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            if (w <= 0 || h <= 0) return src;
            int minX = w, minY = h, maxX = -1, maxY = -1;
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                src.getPixels(row, 0, w, 0, y, w, 1);
                for (int x = 0; x < w; x++) {
                    if ((row[x] >>> 24) > 12) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            if (maxX < minX || maxY < minY) {
                return scaleDown(src, sizePx * 2);
            }
            int cw = maxX - minX + 1;
            int ch = maxY - minY + 1;
            // 本来就是满幅（四周无留白）的图：只缩放到目标尺寸，不放大
            boolean padded = cw < w - 2 || ch < h - 2;
            Bitmap crop = (cw == w && ch == h) ? src
                    : Bitmap.createBitmap(src, minX, minY, cw, ch);
            if (crop != src) src.recycle();
            if (!padded && Math.max(cw, ch) <= sizePx) {
                return crop;
            }
            float scale = (float) sizePx / Math.max(cw, ch);
            int nw = Math.max(1, Math.round(cw * scale));
            int nh = Math.max(1, Math.round(ch * scale));
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            int left = (sizePx - nw) / 2;
            int top = (sizePx - nh) / 2;
            c.drawBitmap(crop, null,
                    new RectF(left, top, left + nw, top + nh), p);
            crop.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    private static Bitmap scaleDown(Bitmap src, int maxSide) {
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int m = Math.max(w, h);
            if (m <= maxSide || m <= 0) {
                return src;
            }
            float s = (float) maxSide / m;
            int nw = Math.max(1, Math.round(w * s));
            int nh = Math.max(1, Math.round(h * s));
            Bitmap out = Bitmap.createScaledBitmap(src, nw, nh, true);
            if (out != src) {
                src.recycle();
            }
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /** 单色着色（网页端 CSS mask 的效果：图标整体染成文字色）。 */
    private static Bitmap tint(Bitmap src, int color) {
        try {
            Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                    Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
            c.drawBitmap(src, 0, 0, p);
            src.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /** 网页端 app.js 的 generic 六边形占位图标。 */
    private static Bitmap generic(Context ctx, int sizePx, int color) {
        try {
            Bitmap bm = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            // 网页端 svg(..., 16, 1.4)：16 单位网格、1.4 描边
            c.scale(sizePx / 16f, sizePx / 16f);
            p.setStrokeWidth(1.4f);
            p.setColor(color);
            Path path = new Path();
            path.moveTo(8f, 2.2f);
            path.lineTo(13.2f, 5.1f);
            path.lineTo(13.2f, 10.9f);
            path.lineTo(8f, 13.8f);
            path.lineTo(2.8f, 10.9f);
            path.lineTo(2.8f, 5.1f);
            path.close();
            path.moveTo(8f, 8f);
            path.lineTo(8f, 13.8f);
            path.moveTo(2.8f, 5.1f);
            path.lineTo(8f, 8f);
            path.lineTo(13.2f, 5.1f);
            c.drawPath(path, p);
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                sb.append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(s.hashCode());
        }
    }
}
