package com.magpie.android;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Root 完全保活：三档。
 *
 * <p>思路照搬 All-in 的做法，但只保留能在 magpie 上真正生效的命令：
 * <ul>
 *   <li>档位 A：Doze 白名单 + AppOps 后台全放行 + 待机分桶拉高（零常驻、零额外耗电）</li>
 *   <li>档位 B：脱离 App 进程的独立守护（su 起一个 setsid 循环，网关进程没了就把它拉起来）</li>
 *   <li>档位 C：Magisk / KernelSU / APatch 开机模块（解决重启后自启动被拦）</li>
 * </ul>
 *
 * <p>全部操作只在用户点了按钮后执行；命令写死，不接受外部输入拼接。
 */
final class KeepAliveRoot {

    interface Result {
        void done(boolean ok, String message);
    }


    private KeepAliveRoot() {
    }

    static File scriptVer(Context ctx) {
        return new File(ctx.getFilesDir(), "keepalive-watcher.ver");
    }

    private static String pkg(Context c) {
        return c.getPackageName();
    }

    /** 检测 root：能 `su -c id -u` 拿到 0 就算。返回 root 管理器名，空串 = 没 root。 */
    static String detect(Context ctx) {
        try {
            String out = execSu("id -u", 4000);
            if (out == null || !out.trim().equals("0")) {
                return "";
            }
            String ver = execSu("su -v", 3000);
            String s = (ver == null ? "" : ver).toLowerCase();
            if (s.contains("magisk")) {
                return "magisk";
            }
            if (s.contains("kernelsu") || s.contains("ksu")) {
                return "kernelsu";
            }
            if (s.contains("apatch")) {
                return "apatch";
            }
            return "su";
        } catch (Throwable t) {
            return "";
        }
    }

    interface DetectCb {
        void done(String rootManager);
    }

    /** 后台线程检测 root，回调在主线程由调用方切（这里直接回调，调用方自己 runOnUiThread）。 */
    static void detectAsync(Context ctx, final DetectCb cb) {
        new Thread(() -> cb.done(detect(ctx))).start();
    }

    /** 档位 A：系统级白名单 + 后台放行。 */
    static void applyWhitelist(final Context ctx, final Result cb) {
        final String p = pkg(ctx);
        new Thread(() -> {
            StringBuilder script = new StringBuilder();
            String[] cmds = {
                    "dumpsys deviceidle whitelist +" + p,
                    "cmd appops set " + p + " RUN_IN_BACKGROUND allow",
                    "cmd appops set " + p + " RUN_ANY_IN_BACKGROUND allow",
                    "cmd appops set " + p + " START_FOREGROUND allow",
                    "cmd appops set " + p + " WAKE_LOCK allow",
                    "cmd appops set " + p + " SCHEDULE_EXACT_ALARM allow",
                    "am set-standby-bucket " + p + " active",
            };
            for (String c : cmds) {
                script.append(c).append(" >/dev/null 2>&1 && OK=$((OK+1)) || FAIL=$((FAIL+1));\n");
            }
            // OEM 私有（不保证存在，失败忽略）
            script.append("cmd appops set ").append(p).append(" AUTO_START allow >/dev/null 2>&1 || true;\n");
            script.append("cmd appops set ").append(p).append(" BOOT_COMPLETED allow >/dev/null 2>&1 || true;\n");
            script.append("cmd activity set-bg-restriction-level ").append(p).append(" 0 >/dev/null 2>&1 || true;\n");
            script.append("echo OK=$OK FAIL=$FAIL\n");

            String out = execSu("OK=0; FAIL=0;\n" + script, 15000);
            boolean ok = out != null && out.contains("OK=") && !out.contains("OK=0 ");
            cb.done(ok, out == null ? "执行失败（没有 root 或被拒绝）" : out.trim());
        }).start();
    }

    // ------------------------------------------------------------------
    // 档位 B：独立守护进程
    // ------------------------------------------------------------------

    private static String execSu(String cmd, long timeoutMs) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            });
            reader.start();
            boolean finished = waitFor(proc, timeoutMs);
            if (!finished) {
                try {
                    proc.destroy();
                } catch (Throwable ignored) {
                }
                return null;
            }
            reader.join(800);
            return sb.toString();
        } catch (Throwable t) {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    private static boolean waitFor(Process p, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try {
                p.exitValue();
                return true;
            } catch (IllegalThreadStateException running) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    return false;
                }
            }
        }
        return false;
    }
}
