package com.magpie.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import android.graphics.drawable.GradientDrawable;

/**
 * 「版本更新后弹窗说明更新内容」。
 *
 * <p>实现：本版更新说明写死在 {@link #NOTES}（按 versionCode 索引）；
 * 首次启动（NativeHome onCreate）时比较当前 versionCode 和 prefs 里记的
 * 「上次弹过的 versionCode」，升级过（更大）就弹一次，弹完记下。
 * 降级/重装不弹（code 更小或相等）。用户点「不再显示」也记下，本版不再弹。
 *
 * <p>发新版时只要往 {@link #NOTES} 里加一条新 versionCode 的说明即可。
 */
final class WhatsNew {

    private static final String PREF = "whatsnew";
    private static final String KEY_SHOWN = "shownCode";

    private WhatsNew() {
    }

    /**
     * 每版的更新说明。key = versionCode。
     * <p>发版纪律：新版本的说明要在构建前就加进来（改这里的同事改
     * app/build.gradle 的 versionCode）。
     */
    private static final android.util.SparseArray<String[]> NOTES = new android.util.SparseArray<>();

    static {
        // 发版纪律：**每版只写本版改动**，不要复制上一版的清单再改版本号。
        // 以前就是这么干的，结果每次升级弹出来的内容一模一样（用户反馈）。
        // 用户从很老的版本跳上来时，maybeShow 会把中间所有版本的说明合并显示，
        // 所以每版保持简短反而更有用。

        // 18278 / 1.8.278 —— 未单独发布，说明并入 18279 一起展示
        NOTES.put(18278, new String[]{
                "改进",
                "• 实时输出那行整体右移 4dp；呼吸圆点外面加了定宽盒子，放大到 1.5 倍也不会再压到「实时输出」文字",
        });

        // 18309 / 1.8.309
        NOTES.put(18309, new String[]{
                "修复（完整版 / 轻量包专属）",
                "• 修「更新之后供应商登录和插件全没了」：上一版把「内核一律用安装包自带的」写成了对所有包生效，完整版用户自己更新过的内核不会被采用、还会被顶回包里那个旧版本 —— 旧内核读到的是旧配置，看起来就像数据丢了。现在完整版和轻量包恢复**和以前完全一样**的逻辑：已安装内核优先，你在「检查更新」里下的新内核立刻生效",
                "• 「不能单独升级内核」这条限制现在只对内置 bun 版生效（完整版 / 轻量包可以正常更新内核）",
                "• 新增「从系统备份还原（.bak）」（备份与恢复里）：内核降级把供应商/登录/插件写成空之后，一键把 magpie 覆盖前的原样还原回来。还原前会自动打一份当前状态备份，失败可回滚",
        });

        // 18308 / 1.8.308
        NOTES.put(18308, new String[]{
                "修复（会崩）",
                "• 修「用着用着突然闪退回桌面」：签到站面板开着时，后台自动签到任务在跑，这时把面板关掉，任务回来会往已经不存在的控件上写文字 → 空指针崩掉整个 App。现在这类后台回调都先确认面板还在，不在就直接跳过（日志记录时间 2026-12-13 03:40）",
        });

        // 18307 / 1.8.307
        NOTES.put(18307, new String[]{
                "改进",
                "• 概览数字更简洁：费用不再带「≈」前缀；金额到三位数（$100 以上）不显示小数，请求数量到两位数（10 以上）不显示小数（27.01K → 27K）",
        });

        // 18306 / 1.8.306
        NOTES.put(18306, new String[]{
                "改进",
                "• 概览「输出速度」卡改成两行同样粗体的大读数：上「实际平均峰值」、下「理论峰值」，两行格式完全一致（数字和 token/秒 是同一段粗体文本）",
                "• 实际平均峰值 = 全程平均（含思考、工具调用、首字等待）；理论峰值 = 纯生成阶段的速度中位数，和 magpie 网页口径一致。以前只显示一个数，常被误以为「App 比网页慢一倍」",
        });

        // 18303 / 1.8.303
        NOTES.put(18303, new String[]{
                "修复",
                "• 1.8.301 里「理论峰值」只在仪器盘主题下出现，设计稿主题（默认天光就是这套）看不到 —— 现在设计稿的「输出速度」卡也会显示：主数字是实际峰值，副文一行写「实际峰值 XX · 理论峰值 XXX」",
        });

        // 18301 / 1.8.301
        NOTES.put(18301, new String[]{
                "改进",
                "• 概览「输出速度」现在同时给两个数，并标明各自含义：**实际峰值**（全程平均，含思考/工具等待/首字等待，和以前那个数一样）与**理论峰值**（纯生成阶段的速度中位数，和 magpie 网页显示一致）。以前只给前者，常被误以为「App 比网页慢一倍」",
        });

        // 18300 / 1.8.300
        NOTES.put(18300, new String[]{
                "重要",
                "• 内置 bun 版的内核现在随安装包更新，不再支持单独升级内核：内核打包在 libmagpie.so 里、安装在系统 lib 目录，才能在高版本 Android 上正常执行；换回手机私有目录反而跑不起来。点「检查更新」里的内核更新会直接提示这一条，不会让你下完再失败",
                "• 目标 SDK 提升到 Android 14（API 34）：高版本 Android 对内置于 lib 目录的可执行文件更友好，后台保活也更宽松。实在锁不住后台的机器，建议下载内置 bun 版",
                "• 内置版一律使用包内内核，不再读手机私有目录里旧版本留下的内核文件（那是「覆盖升级后后台进不去」的直接原因）",
                "• 前台服务按 Android 14 要求声明类型（specialUse），通知权限在首次启动时申请一次",
        });

        // 18299 / 1.8.299
        NOTES.put(18299, new String[]{
                "修复（老用户升级后后台进不去）",
                "• 从旧版本（如 1.8.231）直接覆盖安装时，手机私有目录里留着那个旧内核；它所在的路径在 Android 10+ 上无法执行，导致新版本明明带了能跑的内核却一直去启动旧文件 —— 表现为「后台进不去」。现在一律优先用 APK 自带的 libmagpie.so",
                "• 保留一个例外：如果你在 App 内「检查更新」里下载过内核，且那个文件确认可执行，仍然用你的，不会被顶掉",
                "• 「检查更新」里显示的本机内核版本，现在和实际运行的内核一致（以前可能显示的是那个已经不用的旧文件）",
        });

        // 18298 / 1.8.298
        NOTES.put(18298, new String[]{
                "修复",
                "• 内核改为打进 lib/arm64-v8a/libmagpie.so（原来放 assets/bin/magpie.bin，首启要拷贝 98MB 到 app 私有目录才能 exec）。现在安装时系统直接解到 nativeLibraryDir，那里 exec 永远允许，不受 Android 10+ 对 app 数据目录的 W^X 限制——Android 14/16 上内核读不到、起不来的问题就是这条路解决的",
                "• 内核查找优先级：已安装内核（你自己在「检查更新」里拉的新版）> APK 自带的 libmagpie.so > 旧的 assets 种子，不会覆盖你更新的内核",
        });

        // 18297 / 1.8.297
        NOTES.put(18297, new String[]{
                "重要",
                "• 目标 SDK 从 Android 9（API 28）提升到 Android 14（API 34）。这是为 Android 14+ 做的适配：前台服务必须声明类型（specialUse），动态注册广播必须带导出标志，通知权限要主动申请",
                "• 前台服务改用带类型的方式启动，避免 Android 14 上抛 MissingForegroundServiceTypeException 导致网关起不来",
                "• Android 13+ 首次启动会请求通知权限（只问一次）：没有可见的常驻通知，系统更容易冻结网关",
                "• 编译平台切到 android-34（构建脚本新增 TARGET_SDK，默认 34，可用 TARGET_SDK=28 退回旧行为）",
        });

        // 18296 / 1.8.296
        NOTES.put(18296, new String[]{
                "修复（保活功能自检发现的问题）",
                "• 严重：在「后台保活中心」里点实验室的「一键设为无限制」会直接崩溃（嵌入模式下拿了空数组下标）—— 已改成不需要父对话框",
                "• 严重：「自动恢复」定时/闹钟自检会把用户手动停止的网关又拉起来，表现为「这软件停不掉」—— 现在先看 gateway.off 标记，用户主动停的就不动",
                "• 启动时检测 root 放在主线程调 su，可能卡启动甚至冻界面 —— 移到后台线程",
                "• 回到前台时如果网关正在启动中，会误报「可能被冻结」—— 已排除启动中/已就绪状态",
                "• 保活中心三格统计的宽度参数被覆盖，「异常停滞」那格宽度不正 —— 已修",
                "• 保活中心点「启动/停止守护」后立刻重建页面可能读到旧心跳，导致按钮文字不变 —— 改为等 400ms",
                "• 保活中心的异步回调（自检、白名单、守护启停）在页面已关闭后仍会改 UI / 弹提示 —— 统一加了页面存活判断",
        });

        // 18295 / 1.8.295
        NOTES.put(18295, new String[]{
                "改进",
                "• 独立守护的解冻动作也写进 keepalive-watcher.log（以前只记重启），这样「到底是谁把网关救回来的」能直接查",
        });

        // 18294 / 1.8.294
        NOTES.put(18294, new String[]{
                "改进",
                "• 独立守护的检查间隔从 45 秒缩到 20 秒：实测「杀内核」3 秒内拉起、「冻结」2 秒内解冻，现在最坏也只要 20 秒",
        });

        // 18293 / 1.8.293
        NOTES.put(18293, new String[]{
                "修复",
                "• 档位 B「独立守护」现在会记住开关：App 重启 / 手机重启后自动把守护拉回来（以前只有当场点才生效，重进 App 就没了）",
                "• 清理守护的命令还会误伤自己所在的 shell（pgrep 匹配到了自己的命令行），已改成按 pid 文件名匹配，只杀真正的守护进程",
        });

        // 18292 / 1.8.292
        NOTES.put(18292, new String[]{
                "修复",
                "• 停止/重启守护时的清理命令会连自己所在的 shell 一起杀掉（pgrep 匹配到命令自身），已改用括号写法避开；顺带保证只留一个守护，不会越点越多",
        });

        // 18291 / 1.8.291
        NOTES.put(18291, new String[]{
                "调整",
                "• 去掉「强行停止后用透明 Activity 复活」的激进兜底：强停是用户明确要它停，不该硬拉。守护现在只做「进程被杀后 am 重启服务」，被系统清理/内存回收时仍然有效",
        });

        // 18290 / 1.8.290
        NOTES.put(18290, new String[]{
                "修复",
                "• 升级后旧的「独立守护」不会自己换成新脚本，导致强停兜底不生效（日志里只有 restart、没有 activity-fallback）—— 现在 App 启动会自动检测脚本版本并重启守护",
                "改进",
                "• 「精确唤醒（更准时，略耗电）」也改成默认开启",
        });

        // 18288 / 1.8.288
        NOTES.put(18288, new String[]{
                "改进",
                "• 「自动恢复（定时自检并自动重启）」改成默认开启：新装/升级后不用手动开，每 15 分钟自检一次",
                "修复",
                "• 档位 B 点「停止守护 / 启动守护」后按钮文字不刷新 —— 现在操作完自动重建页面，状态立刻正确",
                "• 点「启动守护」会清掉之前的「主动停止」标记，避免守护明明开了却不干活",
                "• 守护每次尝试拉活都写进 keepalive-watcher.log，方便查「为什么没自动起来」",
        });

        // 18287 / 1.8.287
        NOTES.put(18287, new String[]{
                "新增",
                "• 菜单固定新增「后台保活中心」（打开控制后台 / 赞赏作者 / 设置 / 后台保活中心，四项固定不可去掉）：网关被杀是最高频问题，这一页要随手够得到",
                "修复",
                "• Root 档位 B「独立守护」判定改为心跳：之前明明启动了却报「启动失败」，是因为普通 App 读不到 root 进程的 /proc；现在守护每 45 秒写一次心跳，App 按心跳判断是否在跑",
        });

        // 18285 / 1.8.285
        NOTES.put(18285, new String[]{
                "修复",
                "• Root 档位 B「独立守护」修好三处：① 手动「停止网关」后守护不再把你刚停的网关又拉起来（先看 gateway.off 标记）② 进程被 SIGSTOP 冻住时用 kill -CONT 解冻（原来只查进程在不在，救不了冻结）③ pidof 不可用时用 /proc 兜底找进程，检查间隔降到 45 秒",
        });

        // 18284 / 1.8.284
        NOTES.put(18284, new String[]{
                "改进",
                "• 「保活策略实验室」整个并进「后台保活中心」：当前状态、息屏省电、防冻结（静音音频 / 无障碍）、自动恢复、adb/Shizuku 命令、一键设为无限制，现在都在保活中心一页里，不用再单独开一个弹窗",
                "• 设置 → 保活 → 保活策略实验室 也直接跳进保活中心",
        });

        // 18283 / 1.8.283
        NOTES.put(18283, new String[]{
                "新增",
                "• 后台保活中心（设置 → 网关）：一页管所有保活。防冻结三通道（静音音频 / 无障碍 / 悬浮球）开关、Root 三档（系统白名单 · 独立守护 · 开机模块）、系统权限实测（通知 / 电池白名单 / 后台限制 / 后台流量 / 精确闹钟）、本地网关状态与自检统计",
                "• 下拉状态栏新增「magpie 网关」快捷磁贴：一键启停网关",
                "• 被杀/冻结弹窗的「去检查」现在直接进后台保活中心",
        });

        // 18282 / 1.8.282
        NOTES.put(18282, new String[]{
                "改进",
                "• 错误诊断包里新增「运行状态」一段：上次退出是否正常、当前/后台时内存、电池优化是否豁免、省电模式、系统后台限制、通知是否开启，以及最近 15 次异常退出记录（时间 · 版本 · 当时内存 · 后台存活多久）。用户再报「老被杀」，看诊断包就能定位是内存回收、被冻结还是崩溃",
        });

        // 18281 / 1.8.281
        NOTES.put(18281, new String[]{
                "新增",
                "• 设置 → 网关 → 运行条件：识别你的手机品牌，逐项检查后台保活差什么 —— 电池优化豁免、通知权限、系统后台限制、省电模式、网关状态、悬浮球，能查的直接查，查不到的（自启动/关联启动）按品牌给出具体路径 + 「去设置」一键跳转",
                "• 被杀/被冻结检测：下次启动如果发现上次没正常结束，会弹一个说明（不是崩溃），列出你这台手机该开哪几项；回到前台发现网关没响应但进程还在，会提示可能被冻结",
                "• 同一类提示 6 小时内只弹一次，不骚扰",
        });

        // 18280 / 1.8.280
        NOTES.put(18280, new String[]{
                "新增",
                "• 升级后自动介绍本版新功能：第一次打开会弹一个气泡指向新功能的位置，点「知道了」或点空白处即关，之后不再弹（本次指向新加的「长按底栏」）",
                "• 以后每加一个新功能，都会自动提示一次，不用等你自己发现",
                "修复",
                "• 修「更新说明每次安装都一样」：以前每一版都把同一份累积清单换个版本号，所以内容从没变过；现在每版只列本版的改动",
        });

        // 18279 / 1.8.279
        NOTES.put(18279, new String[]{
                "新增",
                "• 长按底栏约 0.3 秒直接呼出菜单（打开控制后台 / 设置 / 备份 / 关于），不用先点右上角的 ⋮",
                "• 新手引导新增「长按底栏呼出菜单」一步",
        });
    }

    /**
     * 首页 onCreate 时调：升级过来就弹一次。
     *
     * @return true 弹了（或正在弹），false 无需弹
     */
    static boolean maybeShow(NativeHome host) {
        int code = versionCode(host);
        if (code <= 0) {
            return false;
        }
        SharedPreferences sp = host.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        int shown = sp.getInt(KEY_SHOWN, 0);
        // 只在「升级」时弹：首装（shown==0 且已有多版历史）不弹旧说明，
        // 降级不弹，重装同版不弹
        if (shown >= code) {
            return false;
        }
        // 首装用户（从未记过）不弹——他们没有「升级」的概念
        if (shown == 0) {
            sp.edit().putInt(KEY_SHOWN, code).apply();
            return false;
        }
        // 跨版本聚合：把「上一个已发布正式版 + 1」到当前 code 的所有说明合并。
        // 比如 GitHub 正式版只到 1.1（code 110），用户手机从 110 直接升到 160，
        // 就把 111~160 的说明全部列出——不然中间几版的更新用户永远看不到。
        StringBuilder merged = new StringBuilder();
        boolean any = false;
        for (int c = shown + 1; c <= code; c++) {
            String[] part = NOTES.get(c);
            if (part == null) {
                continue;
            }
            if (any) {
                merged.append("\n");
            }
            for (String line : part) {
                merged.append(line).append('\n');
            }
            any = true;
        }
        if (!any) {
            // 中间没有任何说明（跳版太远）也不弹
            sp.edit().putInt(KEY_SHOWN, code).apply();
            return false;
        }
        String[] notes = merged.toString().split("\n");
        {
            String[] trimmed = new String[notes.length - (notes.length > 0 && notes[notes.length-1].isEmpty() ? 1 : 0)];
            System.arraycopy(notes, 0, trimmed, 0, trimmed.length);
            notes = trimmed;
        }

        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (host.getResources().getDisplayMetrics().density * 18);
        box.setPadding(pad, host.ui.dp(4), pad, host.ui.dp(4));

        TextView ver = host.ui.text("已更新到 " + versionName(host), 16,
                M3.ON_SURFACE, true);
        ver.setPadding(0, 0, 0, host.ui.dp(6));
        box.addView(ver);

        ScrollView sc = new ScrollView(host);
        LinearLayout list = host.ui.column();
        int sectionColor = host.ui.col(M3.PRIMARY);
        for (String line : notes) {
            boolean isSection = line.startsWith("•") == false;
            TextView t = new TextView(host);
            t.setText(line);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Ui.spPxOf(host, isSection ? 13 : 13.5f));
            t.setTextColor(isSection ? sectionColor : host.ui.col(M3.ON_SURFACE));
            t.setTypeface(null, isSection ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            t.setLineSpacing(host.ui.dp(2), 1f);
            t.setPadding(0, host.ui.dp(isSection ? 8 : 2), 0, 0);
            if (!isSection) {
                t.setPadding(host.ui.dp(6), 0, 0, 0);
            }
            list.addView(t);
        }
        sc.addView(list);
        box.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, host.ui.dp(320)));

        AlertDialog dlg = new AlertDialog.Builder(host)
                .setTitle("更新说明")
                .setView(box)
                .setPositiveButton("开始使用", null)
                .setCancelable(true)
                .create();
        host.styleDialogPublic(dlg);
        dlg.show();
        sp.edit().putInt(KEY_SHOWN, code).apply();
        return true;
    }

    private static int versionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    private static String versionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }
}
