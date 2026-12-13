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

    /** 守护脚本版本：改了脚本就 +1，App 启动时据此把老版本的守护重启成新的。 */
    static final int SCRIPT_VER = 8;

    private KeepAliveRoot() {
    }

    static File scriptVer(Context ctx) {
        return new File(ctx.getFilesDir(), "keepalive-watcher.ver");
    }

    /**
     * App 启动时调：如果守护在跑，但脚本是旧版本（比如刚升级过 App），
     * 自动重启一次，换成新脚本。否则用户升级完旧守护还在跑，改动全不生效。
     */
    static void ensureCurrent(final Context ctx) {
        if (!watcherRunning(ctx)) {
            // 没在跑：如果用户开过这个档位（App 重启 / 手机重启后守护会丢），自动拉回来。
            // detect() 会调 su，必须离开主线程，否则启动时卡一下甚至弹授权框冻住界面。
            if (Prefs.kaWatcherOn(ctx)) {
                new Thread(() -> {
                    if (!detect(ctx).isEmpty()) {
                        startWatcher(ctx, (ok, msg) -> {
                        });
                    }
                }, "magpie-watcher-restore").start();
            }
            return;
        }
        int ver = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new java.io.FileInputStream(scriptVer(ctx)), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            ver = line == null ? 0 : Integer.parseInt(line.trim());
        } catch (Throwable ignored) {
        }
        if (ver == SCRIPT_VER) {
            return;
        }
        stopWatcher(ctx, (ok, m) -> startWatcher(ctx, (ok2, m2) -> {
        }));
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

    /** 守护尝试拉活的日志（排查「为什么没自动起来」）。 */
    static File watcherLog(Context ctx) {
        return new File(ctx.getFilesDir(), "keepalive-watcher.log");
    }

    /** 守护每轮写一次心跳（时间戳）。App 用它判断守护是否活着——
     *  比看 /proc/<pid> 靠谱：普通 App 读别的 uid 的 /proc 目录常被 SELinux 拦掉。 */
    static File heartbeat(Context ctx) {
        return new File(ctx.getFilesDir(), "keepalive-watcher.beat");
    }

    /** 用户手动停止网关时写的标记；守护看到它就不拉活，避免和用户对着干。 */
    static File offMarker(Context ctx) {
        return new File(ctx.getFilesDir(), "gateway.off");
    }

    private static File watcherPid(Context ctx) {
        return new File(ctx.getFilesDir(), "keepalive-watcher.pid");
    }

    static boolean watcherRunning(Context ctx) {
        // 以「心跳是否新鲜」为准：45 秒一轮，90 秒内有过心跳就算活着
        File beat = heartbeat(ctx);
        if (!beat.exists()) {
            return false;
        }
        long age = System.currentTimeMillis() - beat.lastModified();
        return age >= 0 && age < 120_000L;
    }

    /**
     * 起一个脱离 App cgroup 的守护循环：网关进程不在就用 am 把前台服务拉起来。
     * 用 setsid 让它脱离当前会话，App 被杀也还在（这正是「独立守护」的意义）。
     */
    static void startWatcher(final Context ctx, final Result cb) {
        if (watcherRunning(ctx)) {
            cb.done(true, "守护已在运行");
            return;
        }
        final String p = pkg(ctx);
        final File pidFile = watcherPid(ctx);
        // 用户主动点「启动守护」= 明确要它活：清掉之前的「主动停止」标记
        try {
            offMarker(ctx).delete();
        } catch (Throwable ignored) {
        }
        Prefs.setKaWatcherOn(ctx, true);
        new Thread(() -> {
            // 先干掉可能残留的旧守护，避免多份循环抢着拉
            execSu("for x in $(pgrep -f 'keepalive-watcher[.]pid' 2>/dev/null); do kill $x 2>/dev/null; done", 5000);
            String script =
                    "setsid sh -c '"
                            + "echo $$ > " + pidFile.getAbsolutePath() + "; "
                            + "BEAT=" + heartbeat(ctx).getAbsolutePath() + "; "
                            + "OFF=" + offMarker(ctx).getAbsolutePath() + "; "
                            + "while true; do "
                            + "  date +%s > \"$BEAT\" 2>/dev/null; "
                            + "  LOG=" + watcherLog(ctx).getAbsolutePath() + "; "
                            // 用户手动「停止网关」时不要跟用户对着干：看到 off 标记就什么都不做
                            + "  if [ ! -f \"$OFF\" ]; then "
                            + "    pid=$(pidof magpie 2>/dev/null); "
                            + "    if [ -z \"$pid\" ]; then "
                            + "      pid=$(grep -l -a magpie /proc/[0-9]*/cmdline 2>/dev/null | head -n1 | cut -d/ -f3); "
                            + "    fi; "
                            + "    if [ -z \"$pid\" ]; then "
                            + "      echo \"$(date) restart\" >> \"$LOG\" 2>/dev/null; "
                            + "      am start-foreground-service -a com.magpie.android.action.WATCHER "
                            + "        -n " + p + "/.GatewayService >> \"$LOG\" 2>&1; "
                            + "    else "
                            // 进程还在但状态是 T/t = 被 SIGSTOP 冻住：直接解冻
                            + "      stt=$(cut -d\" \" -f3 /proc/$pid/stat 2>/dev/null); "
                            + "      case \"$stt\" in T|t) "
                            + "        echo \"$(date +%T) unfreeze $pid\" >> \"$LOG\" 2>/dev/null; "
                            + "        kill -CONT $pid 2>/dev/null;; esac; "
                            + "    fi; "
                            + "  fi; "
                            + "  sleep 20; "
                            + "done' >/dev/null 2>&1 &";
            try {
                java.nio.file.Files.write(scriptVer(ctx).toPath(),
                        String.valueOf(SCRIPT_VER).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
            }
            String out = execSu(script + "\nsleep 2\necho STARTED", 9000);
            boolean ok = watcherRunning(ctx);
            cb.done(ok, ok ? "守护已启动（每 45 秒检查一次）"
                    : "启动失败" + (out == null ? "" : "：" + out.trim()));
        }).start();
    }

    static void stopWatcher(final Context ctx, final Result cb) {
        final File pidFile = watcherPid(ctx);
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new java.io.FileInputStream(pidFile), StandardCharsets.UTF_8))) {
                String pid = r.readLine();
                if (pid != null && !pid.trim().isEmpty()) {
                    sb.append("kill ").append(pid.trim()).append(" 2>/dev/null;");
                }
            } catch (Throwable ignored) {
            }
            sb.append("rm -f ").append(pidFile.getAbsolutePath()).append(";");
            sb.append("rm -f ").append(heartbeat(ctx).getAbsolutePath()).append(";");
            sb.insert(0, "for x in $(pgrep -f 'keepalive-watcher[.]pid' 2>/dev/null); do kill $x 2>/dev/null; done; ");
            execSu(sb.toString(), 8000);
            pidFile.delete();
            heartbeat(ctx).delete();
            Prefs.setKaWatcherOn(ctx, false);
            cb.done(true, "守护已停止");
        }).start();
    }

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
