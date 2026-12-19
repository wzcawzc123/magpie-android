package com.magpie.android;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 页面级 GET 响应缓存：key = 对 path（含 query）做 MD5，存在 getCacheDir()/page-cache/。
 * 由 {@link MagpieApi#get} 成功后自动写入，{@link MagpieApi#cached} 供页面「先缓存后刷新」读取。
 */
final class PageCache {

    private PageCache() {
    }

    private static File dir(Context ctx) {
        File d = new File(ctx.getCacheDir(), "page-cache");
        if (!d.isDirectory()) {
            d.mkdirs();
        }
        return d;
    }

    private static String fileName(String key) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest((key == null ? "" : key).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (byte x : b) {
                sb.append(Character.forDigit((x >> 4) & 0xf, 16));
                sb.append(Character.forDigit(x & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "k" + Integer.toHexString((key == null ? "" : key).hashCode());
        }
    }

    /**
     * 缓存的有效期。
     *
     * <p>原来完全没有 TTL：几天前的数据会一直当成「上次的缓存」显示，
     * 而且界面不会标年龄，用户以为是新的。
     */
    private static final long TTL_MS = 6L * 60 * 60 * 1000;

    static String get(Context ctx, String key) {
        try {
            File f = new File(dir(ctx), fileName(key));
            if (!f.isFile() || f.length() <= 0 || f.length() > 8 * 1024 * 1024) {
                return null;
            }
            if (System.currentTimeMillis() - f.lastModified() > TTL_MS) {
                // 太旧了就当没有：宁可显示「正在读取」，也别拿一周前的账当现状
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return null;
            }
            InputStream in = new FileInputStream(f);
            try {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
                return out.toString("UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    static void put(Context ctx, String key, String json) {
        if (json == null) {
            return;
        }
        // 含密钥/令牌的响应不落盘：cacheDir 虽然是私有的，但 root 设备、
        // 备份、以及任何读到这个目录的东西都能拿到明文（S22）。
        // 判断方式很便宜：脱敏后内容和原文不一样，就说明里面确实有凭据。
        try {
            if (!Redact.text(json).equals(json)) {
                AppTrace.add("cache", "跳过落盘（含凭据）: " + key);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            File f = new File(dir(ctx), fileName(key));
            // tmp 名带唯一后缀：并发写同一个 key 时不会互相截断
            File tmp = new File(f.getAbsolutePath() + "."
                    + Thread.currentThread().getId() + "." + System.nanoTime() + ".tmp");
            OutputStream out = new FileOutputStream(tmp);
            try {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
