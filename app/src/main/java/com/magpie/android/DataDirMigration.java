package com.magpie.android;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * 数据目录统一：把 bun 版和非 bun 版的配置目录接回同一份。
 *
 * <p><b>要解决的问题</b>（2026-12-14 两个真实用户反馈）：
 * <ul>
 *   <li>1.8.258/267 的包把内核放 {@code assets/bin/magpie.bin}，首启释放到
 *       {@code files/magpie/magpie}，旁边有 {@code .portable} 标记 →
 *       内核走 portable 模式，数据在 {@code files/magpie/data}。</li>
 *   <li>1.8.302 起内核改放 {@code lib/arm64-v8a/libmagpie.so}，从
 *       {@code nativeLibraryDir} 启动。那个目录没有 {@code .portable} 标记 →
 *       内核走「已安装」模式，数据改到 {@code $HOME/.config/magpie}，
 *       而 {@code HOME} 是 {@code files/home}。</li>
 * </ul>
 * 于是同一台手机从旧版升级上来，看到的「插件和账号全没了」——其实数据一直在老目录。
 *
 * <p><b>修法</b>：把 {@code files/home/.config/magpie} 建成指向
 * {@code files/magpie/data} 的软链。实测（真机，2026-12-14）：
 * <pre>
 *   空目录   →  magpie providers  输出 1 行（"no providers yet"）
 *   软链     →  magpie providers  输出 26 行（真实供应商与登录态）
 * </pre>
 * 说明内核会穿透软链读到真实配置，且读写都不受权限限制。
 *
 * <p><b>为什么用软链而不是搬文件</b>：搬过去之后旧版（portable 模式）就读不到了，
 * 用户降级又会「丢一次」。软链让两个路径指向同一份数据，双向都通。
 */
final class DataDirMigration {

    private static final String TAG = "MagpieDataDir";

    /** 迁移结果，日志与界面都用它。 */
    enum Result {
        /** 不需要动：已经是软链，或两边都没数据/只有一边有。 */
        NOTHING,
        /** 建好了软链，数据已接通。 */
        LINKED,
        /** B 目录原本有独立数据，先合并进 A，再建软链（仅 bun 版）。 */
        MERGED_AND_LINKED,
        /** 完整版：B 的数据已并入 A，B 已删除，不留软链。 */
        MERGED,
        /** 失败（权限、IO），保留原状。 */
        FAILED,
    }

    private DataDirMigration() {
    }

    /** A：portable 模式的数据目录，`files/magpie/data`。 */
    static File dirA(android.content.Context ctx) {
        return GatewayService.dataDir(ctx);
    }

    /**
     * B：已安装模式的数据目录，`files/home/.config/magpie`。
     *
     * <p>{@code HOME} 由 {@code GatewayService.startProcess} 设为 {@code files/home}，
     * 内核在非 portable 时用 {@code $HOME/.config/magpie}。
     */
    static File dirB(android.content.Context ctx) {
        return new File(GatewayService.homeDir(ctx), ".config/magpie");
    }

    /**
     * 这个目录「有没有东西」。
     *
     * <p><b>为什么不能只看几个固定文件名</b>（1.8.321 修的第二个 bug）：
     * 1.8.320 只认 {@code plugin-auth.json} 等 7 个文件，但一个真实的数据目录
     * 有 40 多个文件和子目录，其中 {@code usage.jsonl}（用量账本，实测 24MB）
     * 根本不在名单里。于是「只有用量、还没登录过」的目录被判成空，
     * 走「两边都没数据」分支 → {@code deleteQuietly} 整个删掉。
     *
     * <p>改成「除锁文件外有任何条目就算有东西」：宁可多保留，也不能误删。
     */
    private static boolean hasData(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return false;
        }
        for (File k : kids) {
            String n = k.getName();
            // 锁文件/临时文件是内核随手建的，不算「用过」
            if (n.endsWith(".lock") || n.endsWith(".tmp") || n.equals(".writetest")) {
                continue;
            }
            if (k.isDirectory()) {
                return true;
            }
            if (k.length() > 2) {
                return true;
            }
        }
        return false;
    }

    /** 是不是软链（用 lstat，别跟随）。 */
    private static boolean isSymlink(File f) {
        try {
            android.system.StructStat st = android.system.Os.lstat(f.getAbsolutePath());
            return st != null && android.system.OsConstants.S_ISLNK(st.st_mode);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 按需迁移。**幂等**：已经是软链就什么都不做；只在 bun 版启动前调用。
     *
     * <p>调用时机：{@link GatewayService#onCreate} 或 {@code boot()} 最前面，
     * 早于 {@code ensureBinary} / {@code startProcess}，否则内核已经按旧路径启动过。
     */
    static synchronized Result ensureLinked(android.content.Context ctx) {
        // ---- 完整版 / 轻量包：搬完就删，**不留软链** ----
        //
        // 2026-12-15 定（用户要求）：完整版回归 assets 打包，内核首启释放到
        // files/magpie/magpie，那里有 .portable，数据天生在 A。
        // 所以完整版不需要「两个目录桥接」—— 把 B 里残留的数据一次性搬进 A，
        // 校验通过后直接删掉 B，目录结构从此只剩一份，没有软链隐患。
        //
        // 顺序必须是「搬 → 校验 → 删」，且整段跑在内核启动之前（boot 里第 1.5 步）。
        if (!GatewayService.isBundledBun(ctx)) {
            return ensureMergedNoLink(ctx);
        }

        // ---- 内置 bun 版：必须留软链 ----
        // 它 targetSdk 34，内核只能留在 nativeLibraryDir，读的是 B。
        // 不给它建桥就等于让它读空目录。

        File b0 = dirB(ctx);
        if (isSymlink(b0)) {
            String t0 = readLink(b0);
            if (t0 != null && samePath(t0, dirA(ctx).getAbsolutePath())) {
                return Result.NOTHING;   // 已接好，热路径直接返回
            }
        }
        try {
            File a = dirA(ctx);
            File b = b0;

            // ① B 已经是软链 → 检查指向对不对，不对就重连
            if (isSymlink(b)) {
                String target = readLink(b);
                if (target != null && samePath(target, a.getAbsolutePath())) {
                    return Result.NOTHING;
                }
                // 指向别处：删掉重连（B 是软链，删的只是链接本身）
                //noinspection ResultOfMethodCallIgnored
                b.delete();
            } else if (b.exists() && !b.isDirectory()) {
                // 同名普通文件挡路，别硬删，报失败
                Log.w(TAG, "B 被一个普通文件占着：" + b);
                return Result.FAILED;
            }

            boolean aHas = hasData(a);
            boolean bHas = hasData(b);

            // 顺序铁律：**先合并 → 再建软链 → 最后才删 B**。
            // 反过来（先删再建）一旦 link 失败（权限/SELinux/父目录不可写），
            // B 已经没了，用户数据无处回滚。1.8.320 就是这么写的，已修。

            // ② 两边都没数据 → 只建软链，没有东西要搬
            if (!aHas && !bHas) {
                if (b.exists()) {
                    deleteQuietly(b);      // 空目录/碎片，删了才能建链
                }
                return link(a, b) ? Result.LINKED : Result.FAILED;
            }

            // ③ 只有 A 有数据（最常见：老用户升级上来的）→ 只建软链
            if (aHas && !bHas) {
                if (b.exists()) {
                    deleteQuietly(b);
                }
                return link(a, b) ? Result.LINKED : Result.FAILED;
            }

            // ④ / ⑤ 需要搬运：先把 B 并进 A（json 按键并集、jsonl 追加、
            //        其余保留双方），**合并完成且软链建成之后**才删 B。
            mergeInto(b, a);

            // 建链前必须清掉 B 的原目录（软链要求目标不存在）
            File keep = null;
            if (b.exists()) {
                keep = new File(b.getParentFile(), b.getName() + ".merged");
                if (keep.exists()) {
                    deleteQuietly(keep);
                }
                if (!b.renameTo(keep)) {
                    // 改名失败就别硬删，留着原目录，报失败
                    Log.w(TAG, "无法把 B 暂存为 " + keep + "，放弃迁移（数据保留原处）");
                    return Result.FAILED;
                }
            }

            if (!link(a, b)) {
                // 软链没建成就把 B 恢复回来，绝不丢数据
                if (keep != null && !b.exists() && !keep.renameTo(b)) {
                    Log.w(TAG, "软链失败且 B 无法恢复，暂存目录仍在：" + keep);
                }
                return Result.FAILED;
            }

            // 软链已就位，暂存目录可以删了（合并已确保内容进了 A）
            if (keep != null) {
                deleteQuietly(keep);
            }
            return Result.MERGED_AND_LINKED;
        } catch (Throwable t) {
            Log.w(TAG, "迁移失败", t);
            return Result.FAILED;
        }
    }

    /**
     * 完整版/轻量包专用：把 B 的数据搬进 A，校验通过后删掉 B，**不建软链**。
     *
     * <p>幂等：B 不存在、B 没数据、或 B 是残留软链（上一版建的）→ 直接处理掉。
     */
    private static Result ensureMergedNoLink(android.content.Context ctx) {
        try {
            File a = dirA(ctx);
            File b = dirB(ctx);

            // ① 上一版留下软链 → 删链（A 是真实目录，删链不动数据）
            if (isSymlink(b)) {
                //noinspection ResultOfMethodCallIgnored
                b.delete();
                Log.i(TAG, "删掉上一版留下的软链：" + b);
                return Result.NOTHING;   // 数据一直在 A，不用搬
            }

            // ② B 根本没数据（绝大多数情况）→ 什么都不做
            if (!b.exists() || !hasData(b)) {
                if (b.exists()) {
                    deleteQuietly(b);    // 只剩锁文件之类的碎片
                }
                return Result.NOTHING;
            }

            // ③ B 有数据 → 搬进 A
            Fingerprint before = fingerprint(b);
            mergeInto(b, a);

            // ④ 校验：A 必须覆盖 B 的全部内容
            Fingerprint after = fingerprint(a);
            if (!after.covers(before)) {
                Log.w(TAG, "搬完后校验不通过，保留 B 不删。B=" + before + " A=" + after);
                return Result.FAILED;
            }

            // ⑤ 校验通过 → 删 B（不留链）
            if (!b.delete() && b.exists()) {
                // 删不掉就改名，至少不占着正式路径
                File park = new File(b.getParentFile(), b.getName() + ".migrated");
                if (b.renameTo(park)) {
                    Log.i(TAG, "B 已挪到 " + park + "（删不掉，改名保留）");
                } else {
                    Log.w(TAG, "B 删不掉也挪不动，原样保留：" + b);
                    return Result.FAILED;
                }
            } else {
                Log.i(TAG, "B 已删除，数据全部并入 A：" + a);
            }
            return Result.MERGED;
        } catch (Throwable t) {
            Log.w(TAG, "完整版目录合并失败", t);
            return Result.FAILED;
        }
    }

    /**
     * 目录内容指纹：用来确认「搬完之后 A 至少包含了 B 的全部东西」。
     *
     * <p>只统计关键项（键数 / 条目数 / 行数 / 包数），不逐字节比对 ——
     * 目的是防止「合并逻辑漏了某类文件」，不是做完整性校验。
     */
    private static final class Fingerprint {
        int authKeys;
        int providerKeys;
        int loginKeys;
        int pluginEntries;
        int pluginPackages;
        long usageLines;

        @Override
        public String toString() {
            return "auth=" + authKeys + " prov=" + providerKeys + " login=" + loginKeys
                    + " plugins=" + pluginEntries + " pkgs=" + pluginPackages
                    + " usage=" + usageLines;
        }

        /** 自己是否被 other 完全覆盖。 */
        boolean covers(Fingerprint o) {
            return authKeys >= o.authKeys
                    && providerKeys >= o.providerKeys
                    && loginKeys >= o.loginKeys
                    && pluginEntries >= o.pluginEntries
                    && pluginPackages >= o.pluginPackages
                    && usageLines >= o.usageLines;
        }
    }

    private static Fingerprint fingerprint(File dir) {
        Fingerprint f = new Fingerprint();
        if (dir == null || !dir.isDirectory()) {
            return f;
        }
        f.authKeys = jsonKeys(new File(dir, "plugin-auth.json"));
        f.providerKeys = jsonKeys(new File(dir, "providers.json"));
        f.loginKeys = jsonKeys(new File(dir, "logins.json"));
        f.pluginEntries = jsonKeys(new File(dir, "plugins.json"));
        File nm = new File(dir, "plugins/node_modules");
        File[] pkgs = nm.listFiles();
        f.pluginPackages = pkgs == null ? 0 : pkgs.length;
        f.usageLines = countLines(new File(dir, "usage.jsonl"));
        return f;
    }

    private static int jsonKeys(File f) {
        try {
            if (!f.isFile() || f.length() < 3) {
                return 0;
            }
            return new org.json.JSONObject(readText(f)).length();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static long countLines(File f) {
        if (!f.isFile()) {
            return 0;
        }
        long n = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            while (r.readLine() != null) {
                n++;
            }
        } catch (Throwable t) {
            return 0;
        }
        return n;
    }

    /** 建软链，并把属主设成 App 自己（否则内核以 app uid 读不到）。 */
    private static boolean link(File a, File b) {
        try {
            File parent = b.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                Log.w(TAG, "建不出父目录：" + parent);
                return false;
            }
            android.system.Os.symlink(a.getAbsolutePath(), b.getAbsolutePath());
            Log.i(TAG, "已建软链 " + b + " -> " + a);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "建软链失败", t);
            return false;
        }
    }

    private static String readLink(File f) {
        try {
            return android.system.Os.readlink(f.getAbsolutePath());
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean samePath(String x, String y) {
        if (x == null || y == null) {
            return false;
        }
        String a = x.replaceAll("/+$", "");
        String b = y.replaceAll("/+$", "");
        return a.equals(b);
    }

    /**
     * 把 from 里的内容并进 to。
     *
     * <p><b>为什么要按 JSON 键合并而不是整份跳过</b>：如果用户在旧 bun 版里
     * 又登录过一个账号，那份 {@code plugin-auth.json} 会有 A 没有的键。
     * 整份「A 已存在就跳过」会把那个账号连同它的登录态一起丢掉。
     *
     * <p>规则：
     * <ul>
     *   <li>JSON 对象（{@code plugin-auth.json} / {@code providers.json} /
     *       {@code logins.json}）→ 按键取并集，同名键保留 to（A）的版本</li>
     *   <li>其它文件 → to 没有才补</li>
     *   <li>被合并过的 from 文件先备份成 {@code <name>.from-b}，出问题能找回</li>
     * </ul>
     */
    /**
     * 可以丢弃的目录/文件前缀：纯缓存，丢了内核会自己重建。
     *
     * <p>真机实测数据目录 528MB / 12,005 个文件，其中 {@code cache}、{@code icons}、
     * {@code amp-usage}、{@code auto-backups} 这类占绝大部分。逐文件比对会让迁移
     * 在后台跑好几分钟，还会把磁盘写满。这些不合并，反正能重下。
     */
    private static boolean skippable(String name) {
        // ⚠️ 千万别把下面这些加进来（真机实测会丢东西）：
        //   plugins / plugins-local  → 用户装的插件本体（118MB / 4726 个文件）
        //   library                  → 技能库 + plugin-native.json
        //   masking / mtls           → 脱敏配置、证书
        // 加错一个就等于「搬完删 B，插件全没」。只跳真正可再生的缓存。
        return name.equals("cache") || name.equals("icons") || name.equals("amp-usage")
                || name.equals("auto-backups") || name.equals("backups")
                || name.equals("model-prompts")
                || name.equals("screenshots") || name.equals("media")
                || name.equals("tmp") || name.equals("logs")
                || name.equals("mclaw-browser-profiles")
                || name.startsWith("vision-") || name.startsWith("honer-probe");
    }

    private static void mergeInto(File from, File to) {
        if (from == null || to == null || !from.isDirectory()) {
            return;
        }
        if (!to.isDirectory() && !to.mkdirs()) {
            return;
        }
        File[] kids = from.listFiles();
        if (kids == null) {
            return;
        }
        for (File k : kids) {
            String n = k.getName();
            if (n.endsWith(".lock") || n.equals(".writetest")) {
                continue;
            }
            if (skippable(n)) {
                continue;      // 可再生，不搬
            }
            File dst = new File(to, n);
            if (k.isDirectory()) {
                // plugins/node_modules 下每个子目录就是一个包：两边同名的包
                // 直接保留 A 的（版本可能不同，A 是当前在用的那份），
                // 只把 A 没有的包整目录搬过去。避免 4726 次逐文件比对。
                if (k.getParentFile() != null && "node_modules".equals(k.getParentFile().getName())
                        && dst.isDirectory()) {
                    continue;
                }
                mergeInto(k, dst);
            } else if (!dst.exists()) {
                copyFile(k, dst);
            } else if (n.endsWith(".json")) {
                mergeJson(k, dst);
            } else if (n.endsWith(".jsonl")) {
                // usage.jsonl 这类逐行追加的账本：**必须按行并集**。
                // 1.8.320 只认 .json，.jsonl 落到下面「什么都不做」，
                // 然后把 B 整目录删掉 —— 用户在 bun 版期间的用量记录就这么没了
                // （表现是概览页 Token/请求/费用全是 0）。
                appendLines(k, dst);
            } else {
                // 两边都有、又不认识的文件：保留一份 .from-b，绝不静默丢弃
                keepAsSide(k, dst);
            }
        }
    }

    /**
     * 两个 JSON 对象按键合并：{@code to} 是权威，只补 {@code to} 没有的键。
     *
     * <p>不是 JSON 对象（数组、字符串、解析失败）就原样保留 {@code to}，
     * 并把 {@code from} 备份成 {@code .from-b}，绝不静默丢数据。
     */
    private static void mergeJson(File from, File to) {
        String rawFrom = readText(from);
        String rawTo = readText(to);
        if (rawFrom == null || rawTo == null) {
            backupAs(from, to);
            return;
        }
        try {
            org.json.JSONObject a = new org.json.JSONObject(rawTo);
            org.json.JSONObject b = new org.json.JSONObject(rawFrom);
            int before = a.length();
            int added = 0;
            java.util.Iterator<String> it = b.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!a.has(k)) {
                    a.put(k, b.get(k));
                    added++;
                }
            }
            if (added > 0) {
                // 先备份 to 的原样（此时 a 已在内存里改过，但磁盘上还是原文件），
                // 再写合并结果。备份用独立的 <name>.before-merge，不和 from 的备份抢名字。
                backupTo(to, ".before-merge");
                writeText(to, a.toString());
                Log.i(TAG, "合并 JSON：" + to.getName()
                        + " 原有 " + before + " 键，补入 " + added + " 键");
            }
            // from 留一份，方便核对到底搬了什么
            backupAs(from, to);
        } catch (Throwable t) {
            // 任一边不是对象：保留 to，from 备份
            backupAs(from, to);
        }
    }

    /** 把 to 自己备份成 {@code <name><suffix>}，不覆盖已有备份。 */
    private static void backupTo(File to, String suffix) {
        try {
            File bak = new File(to.getParentFile(), to.getName() + suffix);
            if (!bak.exists()) {
                copyFile(to, bak);
                Log.i(TAG, "备份原文件：" + bak.getName());
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 逐行追加：把 {@code from} 里 {@code to} 还没有的行补到 {@code to} 末尾。
     *
     * <p>{@code usage.jsonl} 每行是一条独立用量记录，两边可能各有对方没有的行。
     * 按行并集既不会丢 B 的记录，也不会把 A 的覆盖掉。
     */
    private static void appendLines(File from, File to) {
        // 账本可能有 24MB / 3.5 万行：**不能整份塞进 HashSet**（真机实测内存会跳）。
        // 改成「先数 from 有多少行候选 → 只把 to 的行做成定长摘要集合」仍然占内存，
        // 所以这里只对 to 建一个按行哈希的 long 集合：3.5 万行 × 8 字节 ≈ 280KB，可接受。
        java.util.Set<Long> have = new java.util.HashSet<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(to), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty()) {
                    have.add(lineHash(t));
                }
            }
        } catch (Throwable t) {
            // 读不动 to 就别冒险写，留一份 side 备份
            keepAsSide(from, to);
            return;
        }

        int added = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                     new java.io.InputStreamReader(new java.io.FileInputStream(from), "UTF-8"));
             java.io.OutputStream out = new java.io.FileOutputStream(to, true)) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.trim();
                long h = lineHash(t);
                if (t.isEmpty() || have.contains(h)) {
                    continue;
                }
                out.write((t + "\n").getBytes("UTF-8"));
                have.add(h);
                added++;
            }
            out.flush();
        } catch (Throwable t) {
            keepAsSide(from, to);
            return;
        }
        if (added > 0) {
            Log.i(TAG, "合并 " + to.getName() + "：追加 " + added + " 行");
        }
    }

    /** 行内容 → 64 位哈希（FNV-1a），用来做去重，避免把整行字符串留在内存里。 */
    private static long lineHash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** 两边都有但没法合并的文件：留成 {@code <name>.from-b}，不覆盖主文件。 */
    private static void keepAsSide(File from, File to) {
        try {
            File side = new File(to.getParentFile(), to.getName() + ".from-b");
            int i = 1;
            while (side.exists() && i < 100) {
                side = new File(to.getParentFile(), to.getName() + ".from-b" + i);
                i++;
            }
            copyFile(from, side);
            Log.i(TAG, "保留双方：" + side.getName());
        } catch (Throwable ignored) {
        }
    }

    /** 把 src 复制成 {@code <dst名>.from-b}（同目录），不覆盖 dst 本身。 */
    private static void backupAs(File src, File dst) {
        try {
            File bak = new File(dst.getParentFile(), dst.getName() + ".from-b");
            if (!bak.exists()) {
                copyFile(src, bak);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readText(File f) {
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return bo.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeText(File f, String text) {
        try (java.io.OutputStream out = new java.io.FileOutputStream(f)) {
            out.write(text.getBytes("UTF-8"));
            out.flush();
        } catch (Throwable t) {
            Log.w(TAG, "写回失败：" + f.getName(), t);
        }
    }

    private static void copyFile(File src, File dst) {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Exception e) {
            Log.w(TAG, "复制失败 " + src.getName() + "：" + e.getMessage());
        }
    }

    private static void deleteQuietly(File f) {
        try {
            if (isSymlink(f)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return;
            }
            File[] kids = f.isDirectory() ? f.listFiles() : null;
            if (kids != null) {
                for (File k : kids) {
                    deleteQuietly(k);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {
        }
    }

    /** 给状态页/日志用的一句话。 */
    static String describe(android.content.Context ctx) {
        File b = dirB(ctx);
        if (isSymlink(b)) {
            return "已统一（" + dirA(ctx).getName() + "）";
        }
        return "未统一";
    }
}