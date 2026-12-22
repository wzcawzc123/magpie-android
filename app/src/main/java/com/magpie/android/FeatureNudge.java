package com.magpie.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;

/**
 * 「升级后介绍新功能」的自动气泡提示。
 *
 * <p>和新手引导（{@link FeatureGuide}，从菜单手动打开）的区别：这里是**自动**的 ——
 * 用户升级到新版本后，第一次打开 App 就针对本版新增的功能弹一个气泡，指向那个控件，
 * 点「知道了」或点空白处即算看过，之后不再弹。
 *
 * <p><b>发版纪律（用户 2026-12-12 明确要求）</b>：以后每加一个新功能，
 * 都要在 {@link #ALL} 里加一条 —— 指到那个功能的入口控件、写清怎么用。
 * 不加就等于老用户永远不知道有这个功能。
 *
 * <p>显示规则：
 * <ul>
 *   <li>首次安装（从没记过）不弹 —— 新用户走新手引导就行，不需要「新功能」提示</li>
 *   <li>只弹 {@code code} 落在 (上次记录, 当前版本] 区间里的，多条只取最新一条</li>
 *   <li>弹完 / 跳过都把当前版本记下来，本版不再弹</li>
 * </ul>
 */
final class FeatureNudge {

    private static final String PREF = "feature_nudge";
    private static final String KEY = "shownCode";

    /** 怎么拿到要高亮的那个控件（延迟到显示时才取，因为此时才布局好）。 */
    private interface Target {
        View get(NativeHome host);
    }

    private static final class Nudge {
        /** 引入这个功能的 versionCode。 */
        final int code;
        final String title;
        final String desc;
        final Target target;

        Nudge(int code, String title, String desc, Target target) {
            this.code = code;
            this.title = title;
            this.desc = desc;
            this.target = target;
        }
    }

    /**
     * 所有「新功能」提示。**每加一个新功能就在末尾追加一条。**
     */
    private static final Nudge[] ALL = {
            new Nudge(18279,
                    "长按底栏，直接呼出菜单",
                    "不用先点右上角的 ⋮：在这条底栏上按住约 0.3 秒，"
                            + "就能弹出菜单（打开控制后台 / 设置 / 备份 / 关于），松手也不会误切页签。",
                    NativeHome::guideTabBar),
            new Nudge(18281,
                    "新增「运行条件」体检",
                    "设置 → 网关 → 运行条件：按你的手机品牌，逐项列出还差哪些后台权限没给，"
                            + "能一键跳到系统的对应设置页。后台老是被杀时先看这里。",
                    NativeHome::guideMenu),
            new Nudge(18283,
                    "新增「后台保活中心」",
                    "设置 → 网关 → 后台保活中心：静音音频/无障碍/悬浮球一键开，Root 三档白名单与独立守护，"
                            + "还会实测通知、电池白名单、后台流量、精确闹钟还差哪个。",
                    NativeHome::guideMenu),
    };

    private FeatureNudge() {
    }

    /** App 起来后调一次（界面布局完成之后）。 */
    static void maybeShow(final NativeHome host) {
        final int code = versionCode(host);
        if (code <= 0) {
            return;
        }
        final SharedPreferences sp = host.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        final int shown = sp.getInt(KEY, 0);
        if (shown <= 0) {
            // 首次安装：不弹「新功能」，交给新手引导
            sp.edit().putInt(KEY, code).apply();
            return;
        }
        if (shown >= code) {
            return;
        }
        Nudge pick = null;
        for (Nudge n : ALL) {
            if (n.code > shown && n.code <= code) {
                pick = n;   // 多条只取最新一条，避免一次弹好几个
            }
        }
        if (pick == null) {
            sp.edit().putInt(KEY, code).apply();
            return;
        }
        final Nudge n = pick;
        // 等底栏等控件真正布局完（此时才有宽高可以画高亮圈）
        host.uiHandlerPostDelayed(() -> {
            if (host.isFinishing() || host.isDestroyed()) {
                return;
            }
            FeatureGuide.showTip(host, host.ui, n.target.get(host), n.title, n.desc,
                    () -> sp.edit().putInt(KEY, code).apply());
        }, 1400);
    }

    private static int versionCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }
}
