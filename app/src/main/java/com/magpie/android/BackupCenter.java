package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 备份与恢复：把 magpie 的配置打包成 zip，导出到手机，或从 zip 恢复。
 *
 * <p><b>为什么不复用网页里的「导出 / 导入」</b>：那套要一个口令加密文件，走的是
 * 浏览器下载 / 文件选择，在 Android 的 WebView 里拿不到真实路径，点了没反应
 * （用户实测）。这里改成原生实现，不依赖网页那一层。
 *
 * <p><b>打什么</b>：{@code data/} 下除下面这些之外的全部内容 ——
 * <ul>
 *   <li>{@code cache/}（311MB，可重建）</li>
 *   <li>{@code plugins/}（116MB，node_modules，装回来即可）</li>
 *   <li>{@code icons/}（16MB，会重新拉取）</li>
 *   <li>{@code auto-backups/}、{@code backups/}（备份的备份，没必要套娃）</li>
 *   <li>{@code *.lock}、{@code *.tmp}（运行期临时文件，恢复了反而碍事）</li>
 * </ul>
 * 剩下的主要是 routing / masking / 各类 json，约几十 MB。
 *
 * <p><b>恢复前一定先自动备份当前数据</b>，恢复失败能退回去 —— 这类操作不可逆，
 * 不能只靠「用户点确定」。
 */
final class BackupCenter {

    /** 打进备份时排除的顶层目录。 */
    private static final String[] SKIP_DIRS = {
            "cache", "plugins", "icons", "auto-backups", "backups",
    };
    /** 排除的后缀（运行期临时文件）。 */
    private static final String[] SKIP_SUFFIX = {".lock", ".tmp"};

    private static final String MANIFEST = "magpie-backup.json";

    private BackupCenter() {
    }

    // ------------------------------------------------------------------
    // 路径
    // ------------------------------------------------------------------

    static File backupDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "backups");
        if (!d.isDirectory() && !d.mkdirs()) {
            // 建不出来就退回 cacheDir，至少能用
            d = new File(ctx.getCacheDir(), "backups");
            d.mkdirs();
        }
        return d;
    }

    /** magpie 的 data 目录（配置全在这里）：{@code files/magpie/data}。 */
    private static File dataDir(Context ctx) {
        return GatewayService.dataDir(ctx);
    }

    // ------------------------------------------------------------------
    // 备份
    // ------------------------------------------------------------------

    /**
     * 打包一份备份到 {@link #backupDir}。
     *
     * @return 生成的 zip；失败抛 IOException
     */
    static File makeBackup(Context ctx) throws IOException {
        File data = dataDir(ctx);
        if (!data.isDirectory()) {
            throw new IOException("找不到 magpie 的数据目录：" + data);
        }
        File out = new File(backupDir(ctx), "magpie-"
                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".zip");
        int[] count = new int[2];   // [文件数, 跳过数]
        try (ZipOutputStream z = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(out)))) {
            // 清单放最前面：恢复时先读它，能提前判断版本
            z.putNextEntry(new ZipEntry(MANIFEST));
            z.write(manifest(ctx).getBytes("UTF-8"));
            z.closeEntry();
            for (File f : sorted(data.listFiles())) {
                if (skipTop(f)) {
                    continue;
                }
                walk(data, f, z, count);
            }
        } catch (IOException e) {
            out.delete();
            throw e;
        }
        if (count[0] == 0) {
            out.delete();
            throw new IOException("数据目录是空的，没什么可备份");
        }
        return out;
    }

    /** 备份清单：写在 zip 根，恢复时用来判断来源与版本。 */
    private static String manifest(Context ctx) {
        String ver = "?";
        try {
            ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        return "{\"format\":\"magpie-android-backup\",\"version\":1,"
                + "\"app\":\"" + ver + "\","
                + "\"made\":\"" + new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                .format(new Date()) + "\"}\n";
    }

    private static boolean skipTop(File f) {
        String n = f.getName();
        if (f.isDirectory()) {
            for (String s : SKIP_DIRS) {
                if (s.equals(n)) {
                    return true;
                }
            }
            return false;
        }
        for (String s : SKIP_SUFFIX) {
            if (n.endsWith(s)) {
                return true;
            }
        }
        return false;
    }

    private static void walk(File root, File f, ZipOutputStream z, int[] count) {
        try {
            android.system.StructStat st =
                    android.system.Os.lstat(f.getAbsolutePath());
            if (st != null && android.system.OsConstants.S_ISLNK(st.st_mode)) {
                count[1]++;   // 符号链接不跟进
                return;
            }
        } catch (Throwable ignored) {
        }
        if (f.isDirectory()) {
            File[] kids = sorted(f.listFiles());
            for (File k : kids) {
                if (skipTop(k)) {
                    continue;
                }
                walk(root, k, z, count);
            }
            return;
        }
        String rel = rel(root, f);
        if (rel.isEmpty()) {
            return;
        }
        try (InputStream in = new FileInputStream(f)) {
            z.putNextEntry(new ZipEntry(rel));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                z.write(buf, 0, n);
            }
            z.closeEntry();
            count[0]++;
        } catch (Throwable t) {
            count[1]++;
        }
    }

    private static File[] sorted(File[] all) {
        if (all == null) {
            return new File[0];
        }
        Arrays.sort(all);
        return all;
    }

    private static String rel(File root, File f) {
        String base = root.getAbsolutePath();
        String p = f.getAbsolutePath();
        if (!p.startsWith(base)) {
            return "";
        }
        String r = p.substring(base.length());
        while (r.startsWith("/")) {
            r = r.substring(1);
        }
        return r;
    }

    // ------------------------------------------------------------------
    // 列表 / 删除
    // ------------------------------------------------------------------

    /** 本机已有的备份，最新的在前。 */
    static List<File> list(Context ctx) {
        List<File> out = new ArrayList<>();
        File[] all = backupDir(ctx).listFiles();
        if (all == null) {
            return out;
        }
        for (File f : all) {
            if (f.isFile() && f.getName().endsWith(".zip")) {
                out.add(f);
            }
        }
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    static void delete(File f) {
        if (f != null) {
            f.delete();
        }
    }

    // ------------------------------------------------------------------
    // 恢复
    // ------------------------------------------------------------------

    /**
     * 从 zip 恢复。
     *
     * <p>顺序很重要：先给当前数据打一份「恢复前」备份 → 解压覆盖 → 重启网关。
     * 中途失败就把刚写进去的清掉、用「恢复前」那份还原，保证不会留下半套配置。
     *
     * @return 恢复了多少个文件
     */
    static int restore(Context ctx, InputStream zip) throws IOException {
        File data = dataDir(ctx);
        if (!data.isDirectory() && !data.mkdirs()) {
            throw new IOException("数据目录不可写：" + data);
        }

        // ① 先停网关。
        //
        // 不停就写文件有两个后果：magpie 内存里还留着旧配置，退出时会把旧值
        // 写回去，把刚恢复的覆盖掉；而且它可能正在读某个 json，读到半截。
        GatewayService.stop(ctx);
        int gw = GatewayService.gatewayPort(ctx);
        for (int i = 0; i < 40 && GatewayService.portBusy(gw); i++) {
            sleep(150);
        }

        // ② 打一份「恢复前」快照；打不出来就取消，绝不冒险。
        try {
            makeBackup(ctx);
        } catch (Throwable t) {
            GatewayService.restart(ctx);
            throw new IOException("无法先备份当前数据，已取消恢复（避免数据丢失）");
        }

        int n = 0;
        List<File> touched = new ArrayList<>();      // 新写进去的文件
        List<File> backups = new ArrayList<>();      // 同下标的「原文件」备份（null = 原本不存在）
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (name == null || name.isEmpty() || MANIFEST.equals(name)) {
                    continue;
                }
                File out = new File(data, name);
                // 防路径穿越：规范化后必须仍在 data 内
                String base = data.getCanonicalPath();
                String target = out.getCanonicalPath();
                if (!target.equals(base) && !target.startsWith(base + File.separator)) {
                    continue;
                }
                if (e.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    parent.mkdirs();
                }
                // 覆盖前先把原文件挪到 .pre-restore；失败时能原样放回。
                File keep = null;
                if (out.isFile()) {
                    keep = new File(out.getParentFile(), out.getName() + ".pre-restore");
                    if (!out.renameTo(keep)) {
                        keep = null;   // 挪不动就不动它，下面直接覆盖
                    }
                }
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int r;
                    while ((r = zin.read(buf)) > 0) {
                        fos.write(buf, 0, r);
                    }
                }
                touched.add(out);
                backups.add(keep);
                n++;
            }
        } catch (IOException e) {
            // 失败：把写进去的清掉，原文件放回来，尽量退回原状
            for (int i = 0; i < touched.size(); i++) {
                try {
                    touched.get(i).delete();
                } catch (Throwable ignored) {
                }
                File keep = i < backups.size() ? backups.get(i) : null;
                if (keep != null && keep.isFile()) {
                    keep.renameTo(touched.get(i));
                }
            }
            GatewayService.restart(ctx);
            throw e;
        }
        if (n == 0) {
            GatewayService.restart(ctx);
            throw new IOException("这个压缩包里没有可恢复的文件");
        }
        // ③ 成功：清掉 .pre-restore，重启让 magpie 重新读配置
        for (File keep : backups) {
            if (keep != null) {
                keep.delete();
            }
        }
        GatewayService.restart(ctx);
        return n;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // UI
    // ------------------------------------------------------------------

    /** 备份与恢复面板。 */
    /** 记住最近一次进来的 Host：备份完/删完会重开本页，别把入口弄丢。 */
    private static MenuSheet.Host lastHost;

    static void show(final Activity act, final Ui ui) {
        show(act, ui, lastHost);
    }

    /**
     * @param host 返回设置页时要用它分发点击；从菜单直接进来时为 null，
     *             这时返回键就只关掉面板，不再往设置页跳。
     */
    static void show(final Activity act, final Ui ui, final MenuSheet.Host host) {
        if (host != null) {
            lastHost = host;
        }
        final Dialog dialog = new Dialog(act, R.style.Theme_Magpie_Sheet);
        LinearLayout root = ui.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.pageBg());
        float r = ui.dp(28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(ui.dp(16), ui.dp(12), ui.dp(16),
                ui.dp(16) + MainActivity.barHeightOf(act, "navigation_bar_height"));

        FrameLayout handleWrap = new FrameLayout(act);
        handleWrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(24)));
        View handle = new View(act);
        handle.setBackground(ui.round(ui.col(M3.OUTLINE_VARIANT), 2));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ui.dp(32), ui.dp(4));
        hlp.gravity = Gravity.CENTER;
        handleWrap.addView(handle, hlp);
        handleWrap.setOnClickListener(v -> dialog.dismiss());
        root.addView(handleWrap);

        TextView t = ui.text("备份与恢复", Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        t.setPadding(ui.dp(8), ui.dp(2), 0, ui.dp(4));
        root.addView(t);

        TextView hint = ui.text(
                "本机备份是本 App 自己的 zip（只能在手机上恢复）。"
                        + "要让电脑上的 magpie 也能导入，用下面的「导出为 magpie 格式」。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        hint.setLineSpacing(ui.dp(2), 1f);
        LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp2.setMargins(ui.dp(8), 0, ui.dp(8), ui.dp(12));
        root.addView(hint, hlp2);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = ui.column();
        scroll.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = ui.column();
        actions.setBackground(ui.card(18));
        actions.addView(actionRow(act, ui, R.drawable.ic_download, "立即备份",
                "打包到本机，随时可以导出", () -> {
                    dialog.dismiss();
                    doBackup(act, ui, null);
                }));
        actions.addView(divider(act, ui, 16));
        actions.addView(actionRow(act, ui, R.drawable.ic_external_link, "备份并导出到下载目录",
                "打包后直接存到手机「下载」，方便拷到别的设备", () -> {
                    // 导出前必须明说风险：这个 zip 是**明文**的，里面有
                    // 全部供应商 API Key、登录态、局域网密钥。放到公共
                    // 「下载」目录后，任何有存储权限的 App、云同步、
                    // 误发文件都能拿到。
                    new android.app.AlertDialog.Builder(act)
                            .setTitle("这个备份是明文的")
                            .setMessage("zip 里包含全部供应商 API Key、插件登录态和"
                                    + "局域网访问密钥，没有加密。\n\n"
                                    + "导出到「下载」后，任何有存储权限的 App、"
                                    + "云同步服务、或者误发文件的人都能直接读到。\n\n"
                                    + "建议：导出后尽快转移到安全的地方，"
                                    + "或者干脆用「导出为 magpie 格式」（带口令加密）。")
                            .setPositiveButton("我知道，继续导出", (d2, w2) -> {
                                dialog.dismiss();
                                doBackup(act, ui, true);
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }));
        actions.addView(divider(act, ui, 16));
        actions.addView(actionRow(act, ui, R.drawable.ic_folder_open, "从文件恢复",
                "选一个之前导出的 zip，覆盖当前配置（会先自动备份）", () -> {
                    dialog.dismiss();
                    pickAndRestore(act, ui);
                }));
        actions.addView(divider(act, ui, 16));
        actions.addView(actionRow(act, ui, R.drawable.ic_external_link, "导出为 magpie 格式（电脑可导入）",
                "生成 .magpie-backup 文件，在电脑的 magpie → 同步与备份 → 导入 里选它",
                () -> {
                    dialog.dismiss();
                    askMagpieExport(act, ui);
                }));
        actions.addView(divider(act, ui, 16));
        // 内核降级事故（2026-12-13）：旧内核读不懂新配置，启动时把 providers/logins
        // 覆盖成空。magpie 覆盖前会留 *.bak，这个入口把它们一键还原。
        actions.addView(actionRow(act, ui, R.drawable.ic_rotate_cw, "从系统备份还原（.bak）",
                "供应商/登录/插件被清空时用：把 magpie 覆盖前的 .bak 文件还原回来（会先自动备份）",
                () -> {
                    dialog.dismiss();
                    askBakRestore(act, ui);
                }));
        actions.addView(divider(act, ui, 16));
        actions.addView(actionRow(act, ui, R.drawable.ic_folder_open, "从 magpie 格式恢复（电脑导出的文件）",
                "选 .magpie-backup 文件 + 输入它的口令，把电脑上的配置带过来",
                () -> {
                    dialog.dismiss();
                    pickMagpieRestore(act, ui);
                }));
        list.addView(actions);

        List<File> files = list(act);
        TextView gh = ui.text("本机备份 · " + files.size() + " 份", 11.5f, M3.ON_SURFACE_VARIANT, true);
        gh.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.setMargins(ui.dp(8), ui.dp(16), 0, ui.dp(8));
        list.addView(gh, glp);

        if (files.isEmpty()) {
            TextView empty = ui.text("还没有备份。点上面「立即备份」生成一份。",
                    Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
            empty.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
            LinearLayout box = ui.column();
            box.setBackground(ui.card(18));
            box.addView(empty);
            list.addView(box);
        } else {
            LinearLayout box = ui.column();
            box.setBackground(ui.card(18));
            for (int i = 0; i < files.size(); i++) {
                if (i > 0) {
                    box.addView(divider(act, ui, 16));
                }
                box.addView(fileRow(act, ui, dialog, files.get(i)));
            }
            list.addView(box);
        }

        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                return false;
            }
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) {
                d.dismiss();
                if (host != null) {
                    MenuAllSheet.show(act, ui, host);
                }
            }
            return true;
        });

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setGravity(Gravity.BOTTOM);
            int maxH = (int) (act.getResources().getDisplayMetrics().heightPixels * 0.92f);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(maxH, act.getResources().getDisplayMetrics().heightPixels));
        }
        Ui.clearSystemBarContrast(dialog.getWindow());
        dialog.show();
    }

    private static View divider(Activity act, Ui ui, int leftDp) {
        View line = new View(act);
        line.setBackgroundColor(ui.col(M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, ui.dp(1)));
        lp.leftMargin = ui.dp(leftDp);
        line.setLayoutParams(lp);
        return line;
    }

    /**
     * 「从系统备份还原（.bak）」：把 magpie 覆盖前留下的 {@code *.bak} 还原成 {@code *.json}。
     *
     * <p>为什么需要它：内核被降级（2026-12-13 那次）时，旧内核读不懂新配置，启动后
     * 把 {@code providers.json} / {@code logins.json} / {@code plugin-auth.json}
     * 写成空值 —— 用户看到的就是「供应商和插件全没了」。数据文件没删，覆盖前的原样
     * 还在同名 {@code .bak} 里。
     *
     * <p>流程照 {@link #restore} 的安全约定：先停网关（否则 magpie 退出时会把内存里的
     * 空配置再写回来）、先打一份「还原前」快照、逐文件写、失败可回滚、最后重启网关。
     */
    private static void askBakRestore(final Activity act, final Ui ui) {
        final File data = dataDir(act);
        final java.util.List<File> pairs = new java.util.ArrayList<>();
        final java.util.List<File> baks = new java.util.ArrayList<>();
        for (String name : BAK_NAMES) {
            File bak = new File(data, name + ".bak");
            if (bak.isFile() && bak.length() > 2) {
                baks.add(bak);
                pairs.add(new File(data, name));
            }
        }
        if (baks.isEmpty()) {
            Toast.makeText(act, "没有找到可还原的 .bak 文件", Toast.LENGTH_SHORT).show();
            return;
        }

        StringBuilder msg = new StringBuilder();
        msg.append("将把下面这些「覆盖前的原样」还原回来：\n\n");
        for (int i = 0; i < baks.size(); i++) {
            File b = baks.get(i);
            File cur = pairs.get(i);
            msg.append("· ").append(b.getName())
                    .append("  ").append(sizeText(b.length()))
                    .append("（当前 ").append(cur.isFile() ? sizeText(cur.length()) : "无")
                    .append("）\n");
        }
        msg.append("\n还原前会自动打一份当前状态的备份；还原会先停网关，完成后自动重启。是否继续？");

        new android.app.AlertDialog.Builder(act)
                .setTitle("从系统备份还原")
                .setMessage(msg.toString())
                .setPositiveButton("还原", (d, w) -> doBakRestore(act, ui, baks, pairs))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 会被内核覆盖写空的配置文件（覆盖前的原样在 {@code <name>.bak}）。 */
    private static final String[] BAK_NAMES = {
            "providers.json", "logins.json", "plugin-auth.json", "settings.json",
            "plugins.json", "plugins.yml", "caller-keys.json", "plugin-providers.json",
    };

    private static void doBakRestore(final Activity act, final Ui ui,
                                     final java.util.List<File> baks,
                                     final java.util.List<File> targets) {
        Toast.makeText(act, "正在还原…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String err = null;
            int n = 0;
            final java.util.List<File> written = new java.util.ArrayList<>();
            try {
                // ① 停网关（和 restore 一样的理由）
                GatewayService.stop(act);
                int gw = GatewayService.gatewayPort(act);
                boolean freed = !GatewayService.portBusy(gw);
                for (int i = 0; i < 40 && !freed; i++) {
                    sleep(150);
                    freed = !GatewayService.portBusy(gw);
                }
                if (!freed) {
                    // 端口还在被占：此刻写文件会被 magpie 缓存里的旧值覆盖回去，
                    // 还原等于白做。宁可报错让用户手动停止网关，也不要假装成功。
                    throw new IOException("网关端口 " + gw + " 还在被占用，"
                            + "请先在菜单里停止网关再重试");
                }
                // ② 先把当前状态整份备份，失败就放弃
                File safe = makeBackup(act);
                if (safe == null) {
                    throw new IOException("打不出还原前的备份，已取消（不动现有文件）");
                }
                // ③ 逐文件覆盖，每个目标留 .pre-bak 以便失败回滚
                for (int i = 0; i < baks.size(); i++) {
                    File src = baks.get(i);
                    File dst = targets.get(i);
                    File keep = new File(dst.getParentFile(), dst.getName() + ".pre-bak");
                    if (dst.isFile()) {
                        copyTo(dst, keep);
                    }
                    copyTo(src, dst);
                    written.add(dst);
                    n++;
                }
                // ④ 成功后清掉 .pre-bak
                for (File dst : written) {
                    File keep = new File(dst.getParentFile(), dst.getName() + ".pre-bak");
                    //noinspection ResultOfMethodCallIgnored
                    keep.delete();
                }
            } catch (Throwable t) {
                err = t.getClass().getSimpleName()
                        + (t.getMessage() == null ? "" : "：" + t.getMessage());
                // 回滚
                for (File dst : written) {
                    File keep = new File(dst.getParentFile(), dst.getName() + ".pre-bak");
                    if (keep.isFile()) {
                        try {
                            copyTo(keep, dst);
                            //noinspection ResultOfMethodCallIgnored
                            keep.delete();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }
            final String e = err;
            final int count = n;
            act.runOnUiThread(() -> {
                if (act.isFinishing() || (android.os.Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) {
                    return;
                }
                if (e != null) {
                    Toast.makeText(act, "还原失败：" + e, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(act, "已还原 " + count + " 个文件，正在重启网关…", Toast.LENGTH_LONG).show();
                }
                GatewayService.restart(act);
            });
        }, "bak-restore").start();
    }

    private static String sizeText(long n) {
        if (n >= 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0);
        }
        if (n >= 1024) {
            return String.format(java.util.Locale.US, "%.0f KB", n / 1024.0);
        }
        return n + " B";
    }

    private static void copyTo(File src, File dst) throws IOException {
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
            }
            out.flush();
        }
    }

    private static View actionRow(Activity act, Ui ui, int icon, String title,
                                  String sub, Runnable onClick) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        row.setClickable(true);
        row.setFocusable(true);

        android.widget.ImageView ic = ui.icon(icon, M3.ON_SURFACE_VARIANT, 19);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(19), ui.dp(19));
        ilp.rightMargin = ui.dp(16);
        row.addView(ic, ilp);

        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = ui.text(title, Ui.SP_TITLE, M3.ON_SURFACE, false);
        t.setSingleLine(true);
        texts.addView(t);
        TextView s = ui.text(sub, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        s.setLayoutParams(ui.matchWrap(2));
        texts.addView(s);

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /** 一份备份：时间 + 大小，右侧「导出」「删除」。 */
    private static View fileRow(final Activity act, final Ui ui, final Dialog parent,
                                final File f) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12));

        LinearLayout texts = ui.column();
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new Date(f.lastModified()));
        TextView t = ui.text(stamp, Ui.SP_BODY_LG, M3.ON_SURFACE, false);
        t.setSingleLine(true);
        texts.addView(t);
        TextView s = ui.text(human(f.length()), 11.5f, M3.ON_SURFACE_VARIANT, false);
        s.setLayoutParams(ui.matchWrap(2));
        texts.addView(s);

        TextView exp = ui.text("导出", Ui.SP_BODY_LG, M3.PRIMARY, false);
        exp.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        exp.setOnClickListener(v -> exportOne(act, ui, f));
        row.addView(exp, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView del = ui.text("删除", Ui.SP_BODY_LG, M3.ERROR, false);
        del.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        del.setOnClickListener(v -> {
            new android.app.AlertDialog.Builder(act)
                    .setTitle("删除这份备份？")
                    .setMessage(stamp + " · " + human(f.length()) + "\n删掉之后无法找回。")
                    .setPositiveButton("删除", (d, w) -> {
                        delete(f);
                        parent.dismiss();
                        show(act, ui);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
        row.addView(del, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Activity 还能不能安全弹 UI。后台任务回来时先问一句，避免 BadTokenException。 */
    private static boolean alive(Activity act) {
        return act != null && !act.isFinishing()
                && (android.os.Build.VERSION.SDK_INT < 17 || !act.isDestroyed());
    }

    // ------------------------------------------------------------------
    // 动作
    // ------------------------------------------------------------------

    /** 备份；{@code alsoExport} 为 true 时顺带导出到下载目录。 */
    private static void doBackup(final Activity act, final Ui ui, final Boolean alsoExport) {
        final ProgressDialog pd = new ProgressDialog(act);
        pd.setMessage("正在打包配置…");
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            File zip = null;
            String err = null;
            try {
                zip = makeBackup(act);
                if (alsoExport != null && alsoExport) {
                    ExportUtil.saveToDownload(act, zip, zip.getName(), "application/zip");
                }
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final File fz = zip;
            final String fe = err;
            act.runOnUiThread(() -> {
                if (!alive(act)) {
                    return;
                }
                pd.dismiss();
                if (fe != null) {
                    Toast.makeText(act, "备份失败：" + fe, Toast.LENGTH_LONG).show();
                    return;
                }
                String msg = (alsoExport != null && alsoExport)
                        ? "已备份并导出到「下载」：" + fz.getName()
                        : "已备份：" + fz.getName() + "（" + human(fz.length()) + "）";
                Toast.makeText(act, msg, Toast.LENGTH_LONG).show();
                show(act, ui);
            });
        }, "magpie-backup").start();
    }

    private static void exportOne(final Activity act, final Ui ui, final File f) {
        new Thread(() -> {
            String err = null;
            try {
                ExportUtil.saveToDownload(act, f, f.getName(), "application/zip");
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String fe = err;
            act.runOnUiThread(() -> {
                if (!alive(act)) {
                    return;
                }
                Toast.makeText(act,
                        fe == null ? "已导出到「下载」：" + f.getName() : "导出失败：" + fe,
                        Toast.LENGTH_LONG).show();
            });
        }, "magpie-backup-export").start();
    }

    // ------------------------------------------------------------------
    // magpie 原生格式（电脑版能直接导入）
    // ------------------------------------------------------------------

    /**
     * 问口令，然后调 magpie 自己的 {@code /api/backup/export}。
     *
     * <p><b>为什么用它的接口而不是自己拼格式</b>：magpie 的备份文件是一个
     * 口令加密信封（PBKDF2-SHA256 600000 轮 + AEAD，JSON 里带 salt/nonce/data），
     * 自己实现等于逆向一个未公开的私有格式，它一改版就废。手机跑的是同一个
     * magpie 内核，直接让它自己导出最稳。
     */
    private static void askMagpieExport(final Activity act, final Ui ui) {
        LinearLayout box = ui.column();
        int pad = ui.dp(20);
        box.setPadding(pad, ui.dp(8), pad, 0);

        TextView tip = ui.text("给文件设一个口令。电脑上导入时要输同一个口令，忘了就打不开。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(2), 1f);
        box.addView(tip, ui.matchWrap(10));

        final android.widget.EditText p1 = new android.widget.EditText(act);
        p1.setHint("口令");
        p1.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(p1, ui.matchWrap(8));

        final android.widget.EditText p2 = new android.widget.EditText(act);
        p2.setHint("再输一次");
        p2.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(p2, ui.matchWrap(6));

        final android.widget.CheckBox withKeys = new android.widget.CheckBox(act);
        withKeys.setText("包含账号登录与密钥");
        withKeys.setChecked(true);
        box.addView(withKeys, ui.matchWrap(10));

        TextView warn = ui.text("含登录与密钥时，拿到文件和口令的人可以直接用这些账号，口令要设强一点。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        warn.setLineSpacing(ui.dp(2), 1f);
        box.addView(warn);

        new android.app.AlertDialog.Builder(act)
                .setTitle("导出为 magpie 格式")
                .setView(box)
                .setPositiveButton("导出", (d, w) -> {
                    String a = p1.getText() == null ? "" : p1.getText().toString();
                    String b = p2.getText() == null ? "" : p2.getText().toString();
                    if (a.isEmpty()) {
                        Toast.makeText(act, "口令不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!a.equals(b)) {
                        Toast.makeText(act, "两次口令不一致", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    doMagpieExport(act, ui, a, withKeys.isChecked());
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** 真正导出：POST → 拿到路径 → 拷到「下载」→ 删掉家里那份。 */
    private static void doMagpieExport(final Activity act, final Ui ui,
                                       final String pass, final boolean withKeys) {
        final ProgressDialog pd = new ProgressDialog(act);
        pd.setMessage("正在打包…");
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            File saved = null;
            String err = null;
            try {
                org.json.JSONObject body = new org.json.JSONObject();
                body.put("pass", pass);
                body.put("keys", withKeys);
                body.put("library", true);
                body.put("skills", true);
                body.put("mcp", true);
                body.put("memory", true);
                body.put("usage", true);
                body.put("signIns", withKeys);
                body.put("agentFiles", false);
                MagpieApi.Result r = MagpieApi.post(act, "/api/backup/export",
                        body.toString(), MagpieApi.WRITE_MS);
                if (!r.ok()) {
                    throw new IOException("magpie 导出失败：" + r.why());
                }
                org.json.JSONObject o = r.json();
                String path = o == null ? "" : o.optString("path", "");
                if (path.isEmpty()) {
                    throw new IOException("magpie 没有返回文件路径");
                }
                File src = resolveHome(act, path);
                if (!src.isFile()) {
                    throw new IOException("找不到导出的文件：" + path);
                }
                saved = ExportUtil.saveToDownload(act, src, src.getName(),
                        "application/octet-stream");
                // 家里那份只是中转，删掉免得占地方
                if (!saved.getAbsolutePath().equals(src.getAbsolutePath())) {
                    src.delete();
                }
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final File fs = saved;
            final String fe = err;
            act.runOnUiThread(() -> {
                if (!alive(act)) {
                    return;
                }
                pd.dismiss();
                if (fe != null) {
                    Toast.makeText(act, "导出失败：" + fe, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(act,
                            "已导出到「下载」：" + fs.getName()
                                    + "\n在电脑的 magpie → 同步与备份 → 导入 里选它",
                            Toast.LENGTH_LONG).show();
                }
                show(act, ui);
            });
        }, "magpie-export").start();
    }

    // ------------------------------------------------------------------
    // 从 magpie 格式恢复（.magpie-backup）
    // ------------------------------------------------------------------

    /** 让用户选一个 .magpie-backup 文件。 */
    private static void pickMagpieRestore(final Activity act, final Ui ui) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        // .magpie-backup 没有注册 MIME，只能放开全类型，选的时候看文件名
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            pendingUi = ui;
            act.startActivityForResult(i, REQ_MAGPIE_RESTORE);
        } catch (Throwable t) {
            Toast.makeText(act, "打不开文件选择器：" + t, Toast.LENGTH_LONG).show();
        }
    }

    /** 选好文件后问口令，再交给 magpie 的 {@code /api/backup/import}。 */
    private static void handleMagpiePicked(final Activity act, final Uri uri) {
        if (uri == null) {
            return;
        }
        final Ui ui = pendingUi == null ? new Ui(act) : pendingUi;
        LinearLayout box = ui.column();
        int pad = ui.dp(20);
        box.setPadding(pad, ui.dp(8), pad, 0);

        TextView tip = ui.text("输这个文件导出时设的口令。"
                        + "同一个 id 的供应商会被文件里的替换；没带密钥的会保留本机现有的密钥。",
                Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(2), 1f);
        box.addView(tip, ui.matchWrap(10));

        final android.widget.EditText pass = new android.widget.EditText(act);
        pass.setHint("口令");
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pass, ui.matchWrap(8));

        new android.app.AlertDialog.Builder(act)
                .setTitle("从 magpie 格式恢复")
                .setView(box)
                .setPositiveButton("恢复", (d, w) -> {
                    String p = pass.getText() == null ? "" : pass.getText().toString();
                    if (p.isEmpty()) {
                        Toast.makeText(act, "口令不能为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    doMagpieRestore(act, ui, uri, p);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** 读文件 → base64 → POST /api/backup/import → 重启网关。 */
    private static void doMagpieRestore(final Activity act, final Ui ui,
                                        final Uri uri, final String pass) {
        final ProgressDialog pd = new ProgressDialog(act);
        pd.setMessage("正在恢复…");
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            String err = null;
            String summary = null;
            try {
                byte[] bytes = readAll(act, uri);
                if (bytes == null || bytes.length == 0) {
                    throw new IOException("读不到这个文件");
                }
                String b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
                org.json.JSONObject body = new org.json.JSONObject();
                body.put("data", b64);
                body.put("pass", pass);
                // 默认全带：和网页导入的默认勾选一致
                body.put("agents", true);
                body.put("library", true);
                body.put("skills", true);
                body.put("mcp", true);
                body.put("memory", true);
                body.put("usage", true);
                body.put("signIns", true);
                body.put("agentFiles", true);
                MagpieApi.Result r = MagpieApi.post(act, "/api/backup/import",
                        body.toString(), MagpieApi.WRITE_MS);
                if (!r.ok()) {
                    String why = r.why();
                    if (why != null && why.contains("wrong passphrase")) {
                        throw new IOException("口令不对，或文件被改动过");
                    }
                    throw new IOException("magpie 导入失败：" + why);
                }
                org.json.JSONObject o = r.json();
                if (o != null) {
                    summary = "供应商 +" + o.optInt("Added", 0)
                            + " / 替换 " + o.optInt("Replaced", 0)
                            + "，账号 " + o.optInt("Profiles", 0)
                            + "，Agent 设置 " + o.optInt("Agents", 0);
                }
                GatewayService.restart(act);
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final String fe = err;
            final String fs = summary;
            act.runOnUiThread(() -> {
                if (!alive(act)) {
                    return;
                }
                pd.dismiss();
                if (fe != null) {
                    Toast.makeText(act, "恢复失败：" + fe, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(act,
                            (fs == null ? "恢复完成" : fs) + "；网关正在重启",
                            Toast.LENGTH_LONG).show();
                }
                show(act, ui);
            });
        }, "magpie-restore-native").start();
    }

    /** 把 content:// 整个读成 byte[]。 */
    private static byte[] readAll(Context ctx, Uri uri) {
        java.io.InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                return null;
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** magpie 返回的路径可能带 {@code ~/}；展开成真实的 HOME。 */
    private static File resolveHome(Context ctx, String path) {
        String p = path.trim();
        if (p.startsWith("~/")) {
            return new File(GatewayService.homeDir(ctx), p.substring(2));
        }
        if (p.equals("~")) {
            return GatewayService.homeDir(ctx);
        }
        return new File(p);
    }

    /** 让用户选一个 zip 再恢复。 */
    private static void pickAndRestore(final Activity act, final Ui ui) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            act.startActivityForResult(i, REQ_RESTORE);
            pendingUi = ui;
        } catch (Throwable t) {
            Toast.makeText(act, "打不开文件选择器：" + t, Toast.LENGTH_LONG).show();
        }
    }

    static final int REQ_RESTORE = 9307;
    /** 选 .magpie-backup 文件（电脑导出的那种）。 */
    static final int REQ_MAGPIE_RESTORE = 9308;
    private static Ui pendingUi;

    /** 由宿主在 onActivityResult 里调用。 */
    static void onPicked(final Activity act, int requestCode, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQ_MAGPIE_RESTORE) {
            handleMagpiePicked(act, data.getData());
            return;
        }
        if (requestCode != REQ_RESTORE) {
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        final Ui ui = pendingUi == null ? new Ui(act) : pendingUi;
        new android.app.AlertDialog.Builder(act)
                .setTitle("覆盖当前配置？")
                .setMessage("会用这个文件里的内容覆盖现在的供应商、账号、路由、脱敏等配置。\n\n"
                        + "覆盖前会自动备份当前配置，万一不对可以恢复。")
                .setPositiveButton("覆盖恢复", (d, w) -> {
                    final ProgressDialog pd = new ProgressDialog(act);
                    pd.setMessage("正在恢复…");
                    pd.setCancelable(false);
                    pd.show();
                    new Thread(() -> {
                        String err = null;
                        int n = 0;
                        try (InputStream in = act.getContentResolver().openInputStream(uri)) {
                            if (in == null) {
                                throw new IOException("读不到这个文件");
                            }
                            n = restore(act, in);
                        } catch (Throwable t) {
                            err = t.getMessage() == null ? t.toString() : t.getMessage();
                        }
                        final String fe = err;
                        final int fn = n;
                        act.runOnUiThread(() -> {
                            if (!alive(act)) {
                                return;
                            }
                            pd.dismiss();
                            if (fe != null) {
                                Toast.makeText(act, "恢复失败：" + fe, Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(act,
                                        "已恢复 " + fn + " 个文件，网关正在重启",
                                        Toast.LENGTH_LONG).show();
                            }
                            show(act, ui);
                        });
                    }, "magpie-restore").start();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    static String human(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
        }
        return String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0);
    }
}
