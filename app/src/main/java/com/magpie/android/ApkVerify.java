package com.magpie.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.File;
import java.security.MessageDigest;

/**
 * 安装前校验下载回来的 APK：是不是本应用、版本有没有前进、签名证书是不是同一把。
 *
 * <p>为什么必须有：更新包的地址可能来自第三方镜像、也可能是用户自己填的源
 * （甚至允许 http）。Android 安装器只在「包名相同」时强制同签名，所以
 * 攻击者能做到的是：给一个**不同包名**的恶意包让用户点安装、或者给一个
 * 旧版正版包诱导卸载重装降级。这两件事都能靠安装前预检挡掉。
 *
 * <p>校验项：
 * <ul>
 *   <li>包名 == 本应用包名</li>
 *   <li>versionCode &gt; 当前已装版本的 versionCode</li>
 *   <li>签名证书摘要 == 当前已装应用的签名证书摘要</li>
 * </ul>
 */
final class ApkVerify {

    private ApkVerify() {
    }

    /** 校验结果：ok=false 时 reason 是给用户看的中文原因。 */
    static final class Result {
        final boolean ok;
        final String reason;

        Result(boolean ok, String reason) {
            this.ok = ok;
            this.reason = reason;
        }
    }

    static Result check(Context ctx, File apk) {
        if (apk == null || !apk.isFile() || apk.length() == 0) {
            return new Result(false, "下载的文件不存在或为空");
        }
        final PackageManager pm = ctx.getPackageManager();
        final String self = ctx.getPackageName();
        try {
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo sig = null;
            try {
                sig = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            } catch (Throwable t) {
                return new Result(false, "读不出安装包信息：" + t.getMessage());
            }
            if (sig == null) {
                return new Result(false, "这个文件不是有效的 APK");
            }

            if (!self.equals(sig.packageName)) {
                return new Result(false, "包名不符：这个包是 "
                        + sig.packageName + "，不是本应用（" + self + "）");
            }

            PackageInfo cur = pm.getPackageInfo(self, flags);
            long newCode = versionCode(sig);
            long curCode = versionCode(cur);
            if (newCode <= 0) {
                return new Result(false, "安装包里读不出 versionCode");
            }
            if (newCode <= curCode) {
                return new Result(false, "版本没有前进（包里是 " + newCode
                        + "，当前是 " + curCode + "），拒绝安装以免被降级");
            }

            String a = digest(certs(sig));
            String b = digest(certs(cur));
            if (a.isEmpty() || b.isEmpty()) {
                return new Result(false, "读不出签名证书，无法确认来源");
            }
            if (!a.equals(b)) {
                return new Result(false, "签名证书不一致（包里 " + shortOf(a)
                        + "，本机 " + shortOf(b) + "），不是同一个签名者的包");
            }
            return new Result(true, "");
        } catch (Throwable t) {
            return new Result(false, "校验失败：" + t.getMessage());
        }
    }

    private static long versionCode(PackageInfo pi) {
        if (pi == null) {
            return -1;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return pi.getLongVersionCode();
        }
        return pi.versionCode;
    }

    /** 取签名证书字节数组（兼容 API 28 前后）。 */
    private static byte[][] certs(PackageInfo pi) {
        if (pi == null) {
            return new byte[0][];
        }
        Signature[] arr = null;
        if (Build.VERSION.SDK_INT >= 28) {
            if (pi.signingInfo != null) {
                arr = pi.signingInfo.hasMultipleSigners()
                        ? pi.signingInfo.getApkContentsSigners()
                        : pi.signingInfo.getSigningCertificateHistory();
            }
        }
        if (arr == null) {
            arr = pi.signatures;
        }
        if (arr == null || arr.length == 0) {
            return new byte[0][];
        }
        byte[][] out = new byte[arr.length][];
        for (int i = 0; i < arr.length; i++) {
            out[i] = arr[i] == null ? new byte[0] : arr[i].toByteArray();
        }
        return out;
    }

    private static String digest(byte[][] parts) {
        if (parts.length == 0) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] p : parts) {
                md.update(p);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String shortOf(String hex) {
        return hex.length() > 16 ? hex.substring(0, 16) + "…" : hex;
    }
}
