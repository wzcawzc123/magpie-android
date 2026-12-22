package com.magpie.android;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;

/**
 * 复制到剪贴板。敏感内容（密钥、令牌）要打 {@code EXTRA_IS_SENSITIVE} 标记。
 *
 * <p>为什么：Android 12 起系统会据此把剪贴板预览遮起来，并且不让输入法/其它
 * App 无障碍读取；不打标记的话，复制密钥后剪贴板浮层上就是明文，同屏能看到、
 * 无障碍服务也能读到（S23）。
 */
final class Clip {

    private Clip() {
    }

    /** 普通文本。 */
    static void plain(Context ctx, String label, String text) {
        set(ctx, label, text, false);
    }

    /** 敏感文本（密钥/令牌）：能打标记的系统上打标记。 */
    static void sensitive(Context ctx, String label, String text) {
        set(ctx, label, text, true);
    }

    private static void set(Context ctx, String label, String text, boolean sensitive) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                return;
            }
            ClipData clip = ClipData.newPlainText(label == null ? "magpie" : label, text);
            if (sensitive && Build.VERSION.SDK_INT >= 33) {
                PersistableBundle extras = new PersistableBundle();
                // 常量本身是 API 33 才有的，而工程编译用的是较低的 android.jar，
                // 所以直接写它的字符串值（系统认的就是这个键）
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                // 不设 EXTRA_IS_REMOTE: 不是远程内容
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
        } catch (Throwable ignored) {
        }
    }
}
