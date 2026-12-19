package com.magpie.android;

import android.app.Activity;
import android.net.Uri;
import android.widget.Toast;

/** 打开外部链接前的安全提示（只针对明文 http，不拦 https）。 */
final class Warn {

    private Warn() {
    }

    /** 这个地址是不是明文 http（且不是本机回环）。 */
    static boolean cleartext(String url) {
        if (url == null) {
            return false;
        }
        String u = url.trim().toLowerCase(java.util.Locale.US);
        if (!u.startsWith("http://")) {
            return false;
        }
        String host = "";
        try {
            host = Uri.parse(url).getHost();
        } catch (Throwable ignored) {
        }
        if (host == null) {
            return true;
        }
        return !(host.equals("127.0.0.1") || host.equals("localhost")
                || host.equals("::1") || host.equals("0.0.0.0"));
    }

    /**
     * 打开外部链接；明文 http 先提示一句再打开。
     *
     * <p>为什么要提示：NSC 为了局域网后台没法收紧（见 network_security_config.xml），
     * 所以「用户点了一个 http 链接」这件事至少要让用户知道 —— 同网段任何人都能
     * 改那个页面返回的内容。
     */
    static void open(Activity act, String url) {
        if (cleartext(url)) {
            Toast.makeText(act, "注意：这是一个 http 明文链接，内容可能被同一网络的人篡改",
                    Toast.LENGTH_LONG).show();
        }
        try {
            act.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(act, "打不开链接：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
