package com.magpie.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/**
 * 装错包检测：bun 版 / 完整版 / 轻量包混装时，提醒用户「数据没丢，只是换了目录」。
 *
 * <p><b>为什么需要它</b>（2026-12-14 真实用户反馈）：三种包的内核启动位置不同，
 * 于是内核读的配置目录也不同 ——
 * <ul>
 *   <li>完整版 / 轻量包：内核在 {@code files/magpie/magpie}，旁边有 {@code .portable}
 *       标记 → 数据在 {@code files/magpie/data}</li>
 *   <li>内置 bun 版：内核在 {@code nativeLibraryDir/libmagpie.so}，那里没有标记
 *       → 内核退回 {@code $HOME/.config/magpie}，即
 *       {@code files/home/.config/magpie}</li>
 * </ul>
 * 用户换包后看到的「账号、插件全没了」，其实是去了另一个目录。换回原来那种包就恢复。
 *
 * <p><b>为什么不在安装时拦</b>：Android 的安装器由系统执行，签名与包名一致就直接覆盖，
 * App 代码没有任何可插手的时机。所以只能退到「首次启动时提示」——
 * 效果一样，且不堵死用户的恢复路径。
 *
 * <p><b>为什么不强制禁止</b>：数据是可找回的（{@link BackupCenter} 的
 * 「从系统备份还原（.bak）」）。真禁用了，用户连恢复入口都进不去。
 */
final class InstallMismatch {

    private InstallMismatch() {
    }

    /** 误装时跳转的发布页。 */
    private static final String RELEASES = "https://github.com/yqing004-boop/magpie-android/releases/latest";

    /** 用户点过「仍然使用」之后不再重复弹。 */
    private static final String PREF = "install_mismatch";
    private static final String KEY_ACK = "acked";

    /**
     * 数据目录 A：完整版 / 轻量包的内核会读这里。
     *
     * <p>{@code files/magpie/data} —— 和 {@link GatewayService#dataDir} 一致。
     */
    static File dataDirA(Context ctx) {
        return GatewayService.dataDir(ctx);
    }

    /**
     * 数据目录 B：内置 bun 版的内核会读这里。
     *
     * <p>{@code files/home/.config/magpie} —— 内核把 {@code HOME} 当成
     * {@code files/home}（见 {@code startProcess} 里的 {@code env.put("HOME",…)}），
     * 没有 portable 标记时走 {@code $HOME/.config/magpie}。
     */
    static File dataDirB(Context ctx) {
        return new File(GatewayService.homeDir(ctx), ".config/magpie");
    }

    /** 这个目录里有没有「真的用过」的痕迹（不是空壳目录）。 */
    private static boolean used(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        String[] marks = {
                "plugin-auth.json", "providers.json", "logins.json", "settings.json",
        };
        for (String m : marks) {
            File f = new File(dir, m);
            if (f.isFile() && f.length() > 2) {
                return true;
            }
        }
        return false;
    }

    /** 当前装的是不是内置 bun 版。 */
    static boolean isBunBuild(Context ctx) {
        return GatewayService.isBundledBun(ctx);
    }

    /** 检测结果的三种形态。 */
    enum Finding {
        /** 没问题：包类型与数据位置一致，或全新安装。 */
        OK,
        /** 装成 bun 版，但旧数据在非 bun 目录 → 提示换回正确版本。 */
        BUN_BUT_DATA_IN_A,
        /** 装成非 bun 版，但旧数据在 bun 目录 → 提示换回 bun 版。 */
        PLAIN_BUT_DATA_IN_B,
    }

    /** 只看数据，不弹界面。 */
    static Finding detect(Context ctx) {
        boolean bun = isBunBuild(ctx);
        boolean a = used(dataDirA(ctx));
        boolean b = used(dataDirB(ctx));
        if (bun) {
            // bun 版只读 B。B 没有、A 有 → 用户是误装的。
            return (!b && a) ? Finding.BUN_BUT_DATA_IN_A : Finding.OK;
        }
        // 非 bun 版只读 A。A 没有、B 有 → 用户误装回了普通版。
        return (!a && b) ? Finding.PLAIN_BUT_DATA_IN_B : Finding.OK;
    }

    /**
     * 启动时调一次：命中误装就弹提示（用户点过「仍然使用」则不再打扰）。
     *
     * @return true = 弹了提示
     */
    static boolean maybeWarn(final Activity act) {
        final Finding f;
        try {
            f = detect(act);
        } catch (Throwable t) {
            return false;
        }
        if (f == Finding.OK) {
            return false;
        }
        if (acked(act, f)) {
            return false;
        }
        show(act, f);
        return true;
    }

    private static String keyOf(Finding f) {
        return KEY_ACK + "_" + f.name();
    }

    private static boolean acked(Context ctx, Finding f) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(keyOf(f), false);
    }

    private static void ack(Context ctx, Finding f) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(keyOf(f), true).apply();
    }

    private static void show(final Activity act, final Finding f) {
        final Ui ui = new Ui(act);
        boolean bunNow = (f == Finding.BUN_BUT_DATA_IN_A);

        LinearLayout box = ui.column();
        int pad = ui.dp(18);
        box.setPadding(pad, ui.dp(4), pad, ui.dp(8));

        TextView title = ui.text(bunNow ? "装错版本了" : "换回 bun 版才能看到数据",
                Ui.SP_SUBTITLE, M3.ON_SURFACE, true);
        box.addView(title);

        String body = bunNow
                ? "你之前用的是完整版或轻量包，现在装的是 bun 版。\n\n"
                        + "两种包的内核启动位置不同，配置目录也跟着不同：\n"
                        + "· 完整版 / 轻量包 → files/magpie/data\n"
                        + "· bun 版 → files/home/.config/magpie\n\n"
                        + "所以看起来「账号和插件都没了」—— 数据其实还在原来的目录里，"
                        + "换回完整版就自动恢复。"
                : "你之前用过 bun 版，现在装的是完整版或轻量包。\n\n"
                        + "bun 版的配置在 files/home/.config/magpie，"
                        + "而当前这个包读的是 files/magpie/data，所以看起来是空的。\n\n"
                        + "装回 bun 版就能看到原来的账号和插件。";
        TextView b = ui.text(body, Ui.SP_BODY, M3.ON_SURFACE_VARIANT, false);
        b.setLineSpacing(ui.dp(3), 1f);
        b.setLayoutParams(ui.matchWrap(10));
        box.addView(b);

        // 当前实际状态：让用户自己看到底哪边有数据
        LinearLayout facts = ui.column();
        facts.setBackground(ui.card(14));
        facts.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        addFact(act, ui, facts, "当前包类型", bunNow ? "内置 bun 版" : "完整版 / 轻量包");
        addFact(act, ui, facts, "files/magpie/data",
                used(dataDirA(act)) ? "有数据" : "空");
        addFact(act, ui, facts, "files/home/.config/magpie",
                used(dataDirB(act)) ? "有数据" : "空");
        LinearLayout.LayoutParams flp = ui.matchWrap(6);
        facts.setLayoutParams(flp);
        box.addView(facts);

        TextView tip = ui.text("不确定的话，先去 菜单 → 备份与恢复 → 立即备份，把当前能看到的配置存一份。",
                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        tip.setLineSpacing(ui.dp(2), 1f);
        tip.setLayoutParams(ui.matchWrap(10));
        box.addView(tip);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(box);

        AlertDialog dlg = new AlertDialog.Builder(act)
                .setView(scroll)
                .setPositiveButton("去下载正确版本", (d, w) -> {
                    ack(act, f);
                    openReleases(act);
                })
                .setNegativeButton("仍然使用", (d, w) -> ack(act, f))
                .setNeutralButton("知道了", (d, w) -> ack(act, f))
                .create();
        if (!act.isFinishing() && !act.isDestroyed()) {
            dlg.show();
        }
    }

    private static void addFact(Context ctx, Ui ui, LinearLayout parent, String k, String v) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView kt = ui.mono(k, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT);
        row.addView(kt, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView vt = ui.text(v, Ui.SP_CAPTION, M3.ON_SURFACE, true);
        row.addView(vt);
        parent.addView(row);
    }

    private static void openReleases(Activity act) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)));
        } catch (Exception e) {
            android.widget.Toast.makeText(act,
                    "打不开浏览器，请手动访问：\n" + RELEASES,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 状态页用的一句话：当前配置目录 + 里面有几个关键文件。
     *
     * <p>让用户能自己判断「数据到底在哪」，比任何弹窗都管用。
     */
    static String statusLine(Context ctx) {
        File a = dataDirA(ctx);
        File b = dataDirB(ctx);
        File live = isBunBuild(ctx) ? b : a;
        String rel = isBunBuild(ctx) ? "files/home/.config/magpie" : "files/magpie/data";
        if (!used(live)) {
            return rel + "（还没登录过）";
        }
        int n = countMarks(live);
        return rel + "（" + n + " 个配置文件）";
    }

    private static int countMarks(File dir) {
        int n = 0;
        for (String m : new String[]{"plugin-auth.json", "providers.json", "logins.json", "settings.json"}) {
            File f = new File(dir, m);
            if (f.isFile() && f.length() > 2) {
                n++;
            }
        }
        return n;
    }
}