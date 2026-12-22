package com.magpie.android;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 保活实况探测：只查「这台手机真的能查到」的项，查不到就不显示。
 *
 * <p>为什么重写：上游原来的 {@link PowerLab} 是按小米 / 澎湃OS 写的 ——
 * 读 {@code com.miui.powerkeeper} 数据库的 bgControl、查 MILLET 名单、
 * 看 {@code perf_power_freeze_enable}。这些在 ColorOS 上一个都不存在，
 * 界面上只会出现三行「读不到（需要 root）」，既没用又误导。
 *
 * <p>这里改成按能力探测：先问系统「你支不支持」，支持才读，读到才显示。
 * 覆盖 AOSP 通用项 + ColorOS 专有项，其它 ROM 自动降级成通用子集。
 */
final class KeepAliveProbe {

    /** 一行探测结果。state 语义同 {@link RunConditions}。 */
    static final class Item {
        final String name;
        int state;
        String value;
        /** 读不到时的补充说明（比如需要 root）。 */
        String note;

        Item(String name, int state, String value) {
            this.name = name;
            this.state = state;
            this.value = value;
        }
    }

    private KeepAliveProbe() {
    }

    // ------------------------------------------------------------------
    // ROM 识别
    // ------------------------------------------------------------------

    /** 是不是 ColorOS / realme UI / OxygenOS（都是 OPPO 系）。 */
    static boolean isOplus() {
        String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase();
        if (m.contains("oppo") || m.contains("realme") || m.contains("oneplus")) {
            return true;
        }
        String prop = getProp("ro.build.version.oplusrom");
        return prop != null && !prop.isEmpty();
    }

    /** 有没有 root（su 能拿到 uid 0）。结果会被缓存，避免每次开面板都 fork 一次。 */
    private static Boolean sRoot;
    private static long sRootAt;

    static boolean hasRoot(Context ctx) {
        long now = System.currentTimeMillis();
        if (sRoot != null && now - sRootAt < 60_000L) {
            return sRoot;
        }
        boolean ok = false;
        try {
            Process p = new ProcessBuilder("su", "-c", "id -u")
                    .redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    p.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            ok = line != null && line.trim().equals("0");
            p.waitFor();
        } catch (Throwable ignored) {
        }
        sRoot = ok;
        sRootAt = now;
        return ok;
    }

    // ------------------------------------------------------------------
    // 探测主入口
    // ------------------------------------------------------------------

    /**
     * 跑一遍全部探测。调用方必须在后台线程（里面有 su / exec）。
     *
     * @param deep 是否做需要 root 的深读；false 时只跑无权限项
     */
    static List<Item> run(Context ctx, boolean deep) {
        List<Item> out = new ArrayList<>();
        String pkg = ctx.getPackageName();

        // 1) Doze 白名单：优先用 PowerManager API（App 身份就能查，最准）
        Boolean whitelisted = null;
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && Build.VERSION.SDK_INT >= 23) {
                whitelisted = pm.isIgnoringBatteryOptimizations(pkg);
            }
        } catch (Throwable ignored) {
        }
        if (whitelisted == null) {
            // 老系统兜底：命令行只认「包名精确出现」，避免被别的包名误匹配
            String wl = shell("dumpsys deviceidle whitelist");
            if (wl != null) {
                whitelisted = wl.contains(pkg);
            }
        }
        if (whitelisted != null) {
            out.add(new Item("Doze 电池优化白名单",
                    whitelisted ? RunConditions.OK : RunConditions.WARN,
                    whitelisted ? "已豁免" : "未豁免"));
        }

        // 2) 待机分桶：10=ACTIVE 5=EXEMPTED 都是好状态
        //    注意：App 身份调 am get-standby-bucket 会抛 SecurityException
        //    （实测 ColorOS 上必然如此），所以只在 root 下读，否则整行不显示。
        String bucket = (deep && hasRoot(ctx))
                ? su("am get-standby-bucket " + pkg)
                : null;
        if (bucket != null && bucket.contains("Exception")) {
            bucket = null;
        }
        if (bucket != null && !bucket.trim().isEmpty()) {
            String b = bucket.trim();
            String label;
            int state;
            switch (b) {
                case "10":
                    label = "ACTIVE（10）";
                    state = RunConditions.OK;
                    break;
                case "5":
                    label = "EXEMPTED（5）";
                    state = RunConditions.OK;
                    break;
                case "20":
                    label = "WORKING_SET（20）";
                    state = RunConditions.OK;
                    break;
                case "30":
                    label = "FREQUENT（30）";
                    state = RunConditions.WARN;
                    break;
                case "40":
                    label = "RARE（40）· 易被限制";
                    state = RunConditions.WARN;
                    break;
                case "45":
                    label = "RESTRICTED（45）· 已被限制";
                    state = RunConditions.WARN;
                    break;
                default:
                    label = b;
                    state = RunConditions.UNKNOWN;
                    break;
            }
            out.add(new Item("待机分桶", state, label));
        }

        // 3) AppOps 后台关键项：只有 root 能读到完整值；
        //    App 身份调 cmd appops get 会返回空或被拒，所以非 root 时整块跳过。
        String ops = (deep && hasRoot(ctx)) ? su("cmd appops get " + pkg) : null;
        if (ops != null && ops.contains("Exception")) {
            ops = null;
        }
        if (ops != null && !ops.isEmpty()) {
            addOp(out, ops, "RUN_ANY_IN_BACKGROUND", "后台运行权限");
            addOp(out, ops, "START_FOREGROUND", "前台服务权限");
            addOp(out, ops, "WAKE_LOCK", "唤醒锁权限");
            addOp(out, ops, "BACKGROUND_START_ACTIVITY", "后台启动界面");
        }

        // 4) 进程优先级（oom_adj）：0=前台 100=可见 200=服务 900+=缓存
        String adj = readOomAdj(pkg);
        if (adj != null) {
            int a;
            try {
                a = Integer.parseInt(adj);
            } catch (Throwable t) {
                a = -1;
            }
            String label;
            int state;
            if (a >= 0 && a <= 100) {
                label = adj + "（前台/可见，很好）";
                state = RunConditions.OK;
            } else if (a > 100 && a <= 300) {
                label = adj + "（服务级，正常）";
                state = RunConditions.OK;
            } else if (a > 300 && a < 900) {
                label = adj + "（可被回收，偏低）";
                state = RunConditions.WARN;
            } else if (a >= 900) {
                label = adj + "（缓存态，随时会被杀）";
                state = RunConditions.WARN;
            } else {
                label = adj;
                state = RunConditions.UNKNOWN;
            }
            out.add(new Item("进程优先级 oom_adj", state, label));
        }

        // 5) ColorOS 专有：hans（冻结服务）配置目录是否存在
        if (isOplus()) {
            boolean guardDir = new File("/data/system/magpieguard").exists();
            out.add(new Item("ColorOS 冻结服务（hans）",
                    guardDir ? RunConditions.OK : RunConditions.UNKNOWN,
                    guardDir ? "已由 MagpieGuard 接管豁免" : "未检测到 MagpieGuard 配置"));

            // 应用速冻 / 睡眠待机优化：ColorOS 没有公开 API，root 下也读不到稳定值
            // 应用速冻：ColorOS 17 没暴露 persist.sys.oplus.freeze（实测恒为空），
            // 读不到就整行不显示 —— 摆一行「系统未暴露」既没信息量又像报错。
            if (deep && hasRoot(ctx)) {
                String freeze = getProp("persist.sys.oplus.freeze");
                if (freeze != null && !freeze.isEmpty()) {
                    out.add(new Item("应用速冻属性", RunConditions.UNKNOWN, freeze));
                }
            }
        }

        // 6) 前台服务是否在跑
        boolean ready = GatewayService.isReady();
        boolean alive = GatewayService.isAlive();
        out.add(new Item("网关前台服务",
                ready ? RunConditions.OK : RunConditions.WARN,
                ready ? "运行中" : alive ? "进程在但网关未就绪" : "未运行"));

        return out;
    }

    private static void addOp(List<Item> out, String dump, String op, String label) {
        // 形如 "RUN_ANY_IN_BACKGROUND: allow" 或 "START_FOREGROUND: allow; time=..."
        for (String line : dump.split("\n")) {
            String t = line.trim();
            if (!t.startsWith(op + ":")) {
                continue;
            }
            String v = t.substring(op.length() + 1).trim();
            int semi = v.indexOf(';');
            if (semi > 0) {
                v = v.substring(0, semi).trim();
            }
            int state;
            if ("allow".equals(v)) {
                state = RunConditions.OK;
            } else if ("deny".equals(v) || "ignore".equals(v)) {
                state = RunConditions.WARN;
            } else {
                state = RunConditions.UNKNOWN;
            }
            out.add(new Item(label, state, v));
            return;
        }
    }

    /**
     * 读本 App 主进程的 oom_score_adj。读不到返回 null。
     *
     * <p>三层兜底，从最可靠的开始：
     * <ol>
     *   <li>{@code /proc/self/oom_score_adj} —— App 读自己一定成功，零权限</li>
     *   <li>pidof（root 下可用；普通 shell 身份常被 SELinux 挡）</li>
     *   <li>扫 /proc 的 cmdline（同样只在 root 下有效）</li>
     * </ol>
     *
     * <p>注意别用 {@code ps -o PID,NAME}：Android 的 toybox ps 不认 NAME，
     * 只支持 comm / args 等，写了会直接报错退出（2026-12-22 实测）。
     */
    private static String readOomAdj(String pkg) {
        // 1) 自己读自己：最稳。App 主进程就是当前进程。
        String self = readFile("/proc/self/oom_score_adj");
        if (self != null && !self.trim().isEmpty()) {
            return self.trim();
        }
        // 2) pidof
        String pid = null;
        String out = shell("pidof " + pkg);
        if (out != null && !out.trim().isEmpty()) {
            String[] pids = out.trim().split("\\s+");
            if (pids.length > 0) {
                pid = pids[0];
            }
        }
        // 3) 扫 /proc
        if (pid == null) {
            pid = findPidByProc(pkg);
        }
        if (pid == null) {
            return null;
        }
        String adj = readFile("/proc/" + pid + "/oom_score_adj");
        return adj == null ? null : adj.trim();
    }

    /** 扫 /proc/<pid>/cmdline 找主进程（cmdline 恰好等于包名才算，排除 :xxx 子进程）。 */
    private static String findPidByProc(String pkg) {
        File[] procs = new File("/proc").listFiles();
        if (procs == null) {
            return null;
        }
        for (File d : procs) {
            String name = d.getName();
            if (name.isEmpty() || !Character.isDigit(name.charAt(0))) {
                continue;
            }
            String cmd = readFile("/proc/" + name + "/cmdline");
            if (cmd == null) {
                continue;
            }
            String flat = cmd.replace("\u0000", "").trim();
            if (pkg.equals(flat)) {
                return name;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 底层
    // ------------------------------------------------------------------

    static String getProp(String key) {
        return readProp(key);
    }

    private static String readProp(String key) {
        String v = shell("getprop " + key);
        return v == null ? null : v.trim();
    }

    private static String readFile(String path) {
        try {
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    new java.io.FileInputStream(path), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            r.close();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 普通 shell 执行（App 身份，无 root）。 */
    static String shell(String cmd) {
        return exec(new String[]{"sh", "-c", cmd});
    }

    /** root 执行。没有 root 时返回 null。 */
    static String su(String cmd) {
        return exec(new String[]{"su", "-c", cmd});
    }

    private static String exec(String[] argv) {
        Process p = null;
        try {
            p = new ProcessBuilder(argv).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    p.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
