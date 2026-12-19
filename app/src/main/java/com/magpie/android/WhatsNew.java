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

        // 18323 / 1.8.323
        NOTES.put(18323, new String[]{
                "修复",
                "• 弹层不再出现「上黑下白」两截：设置页和菜单的弹层现在真正铺到状态栏与导航条下面，背景一路铺到屏幕边。之前弹层主题没把系统栏设成透明，系统给了一块深色底",
                "• 状态栏与导航条图标会跟着弹层底色翻黑白，浅色底用深色图标，深色底用浅色图标",
                "• 所有弹层都一并修好（菜单、设置、备份、插件、账号、用量筛选等十七个）",
        });

        // 18322 / 1.8.322
        NOTES.put(18322, new String[]{
                "修复（重要）",
                "• 完整版的内核改回打进安装包的 assets（恢复到 1.8.267 的做法）。这样首次安装时内核就落在应用私有目录，配置目录从一开始就是 files/magpie/data，不会再出现「更新内核后账号与用量消失」",
                "• 装过旧版本、数据已经分到 files/home/.config/magpie 的，升级时会把那边的配置、插件、用量一次性搬进主目录，核对无误后删掉旧目录。搬完不再留软链接，目录结构从此只有一份",
                "• 搬完会核对账号数、插件包数、用量行数，对不上就保留原目录不动，日志里写明原因",
        });

        // 18321 / 1.8.321
        NOTES.put(18321, new String[]{
                "修复（重要）",
                "• 修「升级后概览页 Token、请求数量、费用全是 0」：上一版的目录迁移只合并了 .json 配置，用量账本 usage.jsonl 被静默丢弃了。现在按行取并集，两边的用量记录都会保留",
                "• 迁移改成「先合并 → 再建链接 → 最后才清理旧目录」。上一版是删完再建，万一建链接失败就无处回滚",
                "• 完整版首次安装的内核改为释放到应用私有目录，不再从系统 lib 目录启动。这样完整版和轻量包从第一次启动起配置就在同一处，不会再出现「更新内核后账号与用量消失」",
                "• 两边都有、又不认识的配置文件，统一保留成 .from-b 备份，不再静默跳过",
        });

        // 18320 / 1.8.320
        NOTES.put(18320, new String[]{
                "修复",
                "• 数据目录迁移改成按账号逐个合并：如果之前在 bun 版里登录过新账号，升级时那批账号会补进主目录，不会被覆盖掉。合并前的原文件留成 .before-merge 与 .from-b 两份备份，随时能核对",
        });

        // 18319 / 1.8.319
        NOTES.put(18319, new String[]{
                "修复（重要）",
                "• 修「从 1.8.267 及更早版本升级上来，WorkBuddy 账号和插件授权一个个都不见了」：1.8.302 起内核改从系统 lib 目录启动，那里没有 portable 标记，内核于是把配置目录从 files/magpie/data 换成了 files/home/.config/magpie。老用户升级后看到的「全没了」其实是数据还在原目录。现在首次启动会自动把两个目录接通（软链接），升级后账号和插件直接回来，不需要重新登录",
                "• 同一台手机以后不管装完整版、轻量包还是 bun 版，读的都是同一份配置，不会再来一次「数据消失」",
        });

        // 18318 / 1.8.318
        NOTES.put(18318, new String[]{
                "重要提醒",
                "• **bun 版、完整版、轻量包不能混装**。三种包的内核启动位置不同，配置目录也跟着不同：完整版/轻量包读 files/magpie/data，bun 版读 files/home/.config/magpie。混装后看起来「账号和插件全没了」，其实数据一直在原来的目录，换回正确版本就恢复",
                "新增",
                "• 装错包检测：首次启动时如果发现「当前包类型」和「历史数据所在目录」对不上，会弹窗说明数据在哪、给出去下载正确版本的入口。点过「仍然使用」后不再重复提示",
                "• 后台保活中心的状态页新增「配置目录」一行，直接显示当前读的是哪个目录、里面有几个配置文件",
        });

        // 18317 / 1.8.317
        NOTES.put(18317, new String[]{
                "改进",
                "• 在 magpie 网页里点菜单的「设置 / 后台保活中心 / 运行条件 / 备份与恢复 / 插件 Chrome 登录 / 导入本地插件 / 文件与存储 / 存储分析 / 界面主题 / 赞赏作者」，现在都直接盖在网页上打开，关掉就回到网页，不会再被推回 App 原生界面",
                "• 只有「检查更新 / 更新设置」这类真正要跳页面的项才会切走",
        });

        // 18316 / 1.8.316
        NOTES.put(18316, new String[]{
                "修复",
                "• 修「在 magpie 网页里打开供应商详情/模型设置/插件详情，按返回键直接跳回 App 主界面」：这些二级页面是网页内部的状态，不产生浏览历史，返回键就以为无路可退。现在返回键会先关掉当前页面里的弹层，关完还留在 magpie 网页里；确认没有弹层时才正常后退或退出",
        });

        // 18315 / 1.8.315
        NOTES.put(18315, new String[]{
                "修复（重要）",
                "• 修「回答跑到 1 分钟左右突然断流，报 connection lost mid-reply (ECONNRESET)」：App 内置的本机代理把「建连超时」和「响应超时」搞混了 —— 请求发完后内核在等响应、不再发数据，代理却在 60 秒后认定连接已死，主动半关闭，把正在传的正文掐断。现在建连阶段仍是 60 秒，隧道建立后不再限制，长回答能一直跑完",
                "• 一并修 WebSocket 长连接空闲被误杀（同一个原因）",
        });

        // 18313 / 1.8.313
        NOTES.put(18313, new String[]{
                "新增",
                "• 「实时输出」标题行右侧显示当前并发量：空闲时是「并发：无」，有请求在跑时是「并发：3」；某个请求跑了超过 5 分钟还没结束会标成「并发：3（1 个超时）」，方便发现卡死的请求",
        });

        // 18312 / 1.8.312
        NOTES.put(18312, new String[]{
                "修复",
                "• 修「开了悬浮球，App 被清后台后再进来，开关是开的但球不见了」：悬浮球窗口属于 App 进程，进程一没窗口就跟着没了；以前只有设置面板里会重新显示它，启动时没人恢复。现在打开 App / 回前台都会自动把球放回来",
                "新增",
                "• 悬浮球设置里加了「允许拖到屏幕外」开关（默认开，保持原有行为）。关掉后拖动会被限制在屏幕内，不会出现「拖出去够不着、只能点复位拉回来」",
        });

        // 18311 / 1.8.311
        NOTES.put(18311, new String[]{
                "修复（重要）",
                "• 修「网关显示由更旧的 magpie 提供，点按钮也关不掉」：内核现在打包成 libmagpie.so 从系统 lib 目录启动，而清理规则只认「/data/data/包名」下的路径和「magpie 开头」的文件名，识别不到 libmagpie.so —— 于是旧内核一直占着端口，新内核绑不上，按钮点了也没反应。现在两条规则都补上了安装目录和 libmagpie.so / libmagpiebun.so",
                "• 读不到 /proc/net/tcp 时（Android 10+ 常见）不再干等着：改为按进程名兜底清理旧内核",
        });

        // 18310 / 1.8.310
        NOTES.put(18310, new String[]{
                "加固（防止再出现「数据被清空」这类事故）",
                "• 清理文件的底层函数加了最后一道闸：受保护的关键配置（供应商/登录/插件/设置）即使上层漏判也删不掉",
                "• 「从系统备份还原」补了端口校验：网关没真正停下来就报错退出，避免刚还原的配置又被旧进程写回去",
                "• 「是否内置 bun 版」的判定统一到一处（以前有两份实现，容易跑偏）",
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
        NOTES.put(18366, new String[]{
                "修复",
                "• 安卓 12 以下的机型：App 内的控制后台不再是「桌面版布局缩进手机屏」（底部标签挤成一行、标签被截断）。原因是旧版系统 WebView 遇到缺 initial-scale 的 viewport 会按约 980px 宽布局，媒体查询不命中；现在内页关掉了不需要的 overview 缩放，并把缺失的 initial-scale 补上，外部页面保持原样",
        });
        NOTES.put(18365, new String[]{
                "检查更新有反馈了",
                "• 点「检查 App 更新」立刻弹出转圈提示，不再点完等一两秒没反应（检查要连 CDN、GitHub 页面、镜像好几个地方，慢的时候确实要等一下）",
                "• 结果来得太快时转圈会至少显示 0.4 秒，避免只闪一下就消失",
        });
        NOTES.put(18364, new String[]{
                "检查更新拆开了",
                "• 设置 → 更新与系统 里现在是两行：「检查 App 更新」和「检查内核更新」",
                "• 之前合并成一行，点一次会同时弹两个窗口（一个查 APK、一个查内核），分不清在看哪个；而且两者的更新渠道和失败原因完全不同，混在一起没法判断该换哪个源",
        });
        NOTES.put(18363, new String[]{
                "检查更新",
                "• 修好「挂 VPN 就查不到更新」：那其实是 GitHub 匿名接口按「出口 IP」限流 60 次/小时，VPN 出口是共享 IP，配额早被人用光。现在改为优先读 CDN 上的版本清单、再看 releases 页的重定向，两条都不碰这个限流接口",
                "• 检查失败时不再只说一句错误：会告诉你「上次成功检查是多会儿、当时最新是哪个版本」，至少能判断自己有没有落后",
                "• 403 的提示改成说明真实原因（出口 IP 配额用完，换个节点或换更新源），不再让人以为代理坏了",
        });
        NOTES.put(18362, new String[]{
                "修复与安全",
                "• 签到：插件返回「部分账号失败」时不再报成功；签到面板补签后立刻显示已签，同一家不会被重复签",
                "• 模型：上下文上限填错时直接提示并中止，不会再提交半成品还报「已保存」",
                "• 预设供应商列表：反复展开、切开关之后不会再整段消失",
                "• 插件：导入完成立刻刷新列表（不再靠 1.5 秒定时猜）；npm 搜索结果出现在正确的页面；连点安装/更新不会重复提交",
                "• 镜像开关：读取失败不再被误存成「关」；两个镜像入口状态同步，失败会真的拨回去",
                "• 登录：打开窗口不再被上一轮旧凭据直接关掉；设备码只复制一次（不再反复覆盖剪贴板）；10 分钟无进展自动收尾",
                "• 账号开关：快速连拨不再乱序；失败时「已停用」栏和开关显示一致",
                "• 供应商 id：同一中转地址再加一个不会再撞名",
                "• 性能：账号页详情改为展开时才构建、卡片图标按尺寸采样解码、路由实时区合并刷新、图表不再每帧分配",
                "• 安全：诊断端口换用独立密钥、默认只在本机、执行通道默认关闭（可在 设置 → 诊断 临时开）；备份导出前会明确提示「这是明文，含全部密钥」；发布版不再开启网页调试；构建脚本签名不对会直接失败",
                "• 修复「刷新模型」按钮不存在但提示让用户去点；插件页恢复「内置插件开关」和「更新与下载源」两个入口",
        });
        NOTES.put(18361, new String[]{
                "修复",
                "• 插件登录：最后一题（选地区 / 套餐）的答案不再丢失。之前那一答被丢掉，登录按缺省走或干脆失败",
                "• 添加供应商：预设列表反复展开、切开关之后不会再整段消失（原来大约重画 7 次就没了，只能改搜索词才能恢复）",
                "• 模型抽屉：只改显示名点保存，不会再把你之前设的上下文上限删掉",
                "• 开关：设置失败时不会无限反复发送请求（原来回滚会再次触发监听，接口一直失败就无限乒乓）",
                "• 账号页：点了停用又变回启用、签到完按钮还是「签到」的问题修好了（写操作后的刷新原来会被丢弃）",
                "• 插件：网关刚启动、插件还没加载完时返回空列表，不会再把你本地导入的插件副本全删掉",
                "• 登录：打开登录窗口时不会再被上一轮留下的旧凭据直接关掉，有机会输新账号",
                "• 诊断日志：网页回调地址里的 token 不再原样写进日志（日志可能被导出外发）",
                "• 内置 bun 版和兼容模式：旧内核清扫不会再误杀正在运行的内核，也不再误报「端口被占用」",
                "• 重启手机或覆盖安装后，如果开着「开机自启」会立刻拉起网关，不再等 15 分钟",
                "• 安全：发布版默认关闭 WebView 远程调试；构建脚本在签名不对时会直接失败，不会发出错误签名的包",
        });
        NOTES.put(18360, new String[]{
                "界面与手感",
                "• 全 App 按钮有了统一的按压缩放：点下去会缩小、松手弹回。小按钮缩 13%，大卡片和列表行缩 2% 不显得被捏扁；手指按下的瞬间还会轻震一下（可在 设置 → 控制台 → 触感反馈 里关掉）",
                "• 字号收敛到七档、间距统一到 4 的倍数：之前全项目有 26 种字号和大量 13/19 这类拍脑袋的间距，看着总有毛边",
                "• 卡片加上柔和投影与顶边高光，从灰底上浮起来，不再是一片白卡糊在一起",
                "• 右上角三点改成按钮内的圆形涟漪，不再出现被屏幕切掉半边的灰色大圆",
                "• 修复下拉刷新按在账号卡片上时，卡片会一直灰着不恢复、还缩着不放",
                "• 修复账号页子卡片被两层缩进挤得太短、摘要被截成「500 / 500 积…」",
        });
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
        ver.setPadding(0, 0, 0, host.ui.dp(8));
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
                t.setPadding(host.ui.dp(8), 0, 0, 0);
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
