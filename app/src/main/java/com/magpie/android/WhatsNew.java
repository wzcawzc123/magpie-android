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
        // 18258 / 1.8.258
        NOTES.put(18258, new String[]{
                "界面",
                "• 新增第五套主题「天光」：冷调浅灰蓝底 + 纯白卡片 + 亮蓝强调，取自主设计稿",
                "• 时间筛选改成「浅色凹槽 + 白色滑块」，标签写全（今天 / 24 时 / 7 天 / 30 天 / 全部），图标和文字作为一个整体居中",
                "• 供应商 / 模型并成一条白色筛选条，中间一条竖分割线；选了具体值后图标和文字转蓝",
                "• 这套「凹槽时间条 + 整合筛选条」现在所有主题都用，不只是天光；圆角和配色跟随各主题",
                "• 「终端」主题换成「仪器」：近黑画布 + 炭灰发丝面板 + 等宽读数，薄荷绿只留给状态色",
                "• 概览页在仪器主题下重排：一屏只留一个主读数（请求数），Token / 费用 / 命中率降成小读数块，不再四张一样大的数字卡",
                "• 卡片标题改成小号宽字距标签，去掉每张卡头的彩色图标底块",
                "• 网页滚动条隐藏（滚动照常），状态栏图标跟着网页主题明暗自动翻，切主题不再跳色",
                "• 个别机型网页报错右侧安全区导致内容偏左：强制左右 padding 对称，卡片保持居中",
                "• 底栏和系统导航条之间的空白再修：网页自己已经用 env() 留过安全区，壳改成只补差额，不再叠成两份",
                "• 去掉之前压顶部 padding 的那条补丁：它会把 header 顶进状态栏，现在网页自己留、壳只补差额",
                "• 概览页「输出速度」上方新增「实时输出」卡：正在生成的那条回答用哪个模型、当前速度、首字时间、推理强度（medium → high）、已答几秒",
                "• 路由页每条请求补上推理强度档位（网页上那个 medium → high），回答中的徽章也显示已收字节",
                "• 实时输出只在概览页处于前台时读取（长轮询，服务端挂 25 秒才回一次）；退到后台、切走 tab 立刻停，不额外耗电",
                "• 账号页顶部统计卡和下面的供应商卡左右对齐了（之前顶部那张贴边，看起来上宽下小）",
                "• 账号页去掉「全部展开 / 全部收起」按钮；想一键收起还是再点一次底部「账号」tab",
                "• 天光主题下账号页工具栏（刷新模型 / 全部模型 / 添加供应商）改成和筛选条同款的一条白条 + 竖分割线，不再是三颗彩色胶囊",
                "• 路由页不再每 40 秒整页重建：实时数据本来就是长轮询推的，重建只会断连接、重拉历史、画面闪一下",
                "• 长轮询加兜底刹车：正常情况下服务端会把请求挂 25 秒；万一 1.5 秒内就空手回来（网关重启后序号对不上），主动歇 1 秒，不会变成紧密轮询打服务端",
                "• 原生界面底栏支持上滑隐藏、下滑出现（累计 16dp 才动一次，250ms 动画）；滚到顶部一律露出，切页面也先露出来",
                "• 原生界面支持左右滑动切换页面（滑够屏幕宽 12% 才切，到两端不回绕）；横向滚动区、图表、输入框上滑不切页，留给它们自己用",
                "• 卡片去掉描边和阴影，只靠「冷灰底 + 纯白卡」分层，和设计稿一致",
                "• 顶栏「网关 / 插件 / 后台」胶囊换成白底细边框的中性配色（形状和位置不变）",
                "• 天光跟随「明暗」设置，浅色 / 深色两套都做了；入口还是 菜单 → 界面主题",
        });
        // 209 / 1.8.29
        NOTES.put(209, new String[]{
                "界面",
                "• 统一全站排版：新增卡片标题组件（图标底块+标题+说明）、顶部说明横幅（主色容器底+图标）、设置行（标题+说明+右侧控件+细分隔线）、带图标的分组标题",
                "• 省电策略实验室、缓存清理、错误诊断、Marvis 粘贴回调四个页面按新组件重排：说明改横幅、分组标题带图标、收集项改图标列表",
                "• 悬浮球保留「可拖出屏幕外」能力，够不着时用设置页「位置 → 复位」拉回",
        });
        // 208 / 1.8.28
        NOTES.put(208, new String[]{
                "修复",
                "• 悬浮球拖到状态栏/屏幕外后够不着：现在松手会自动夹回屏幕内，并且每次打开「显示悬浮球」都会复位到默认位置",
                "• 悬浮球设置页新增「位置 → 复位」一行，一键拉回默认位置",
        });
        // 207 / 1.8.27
        NOTES.put(207, new String[]{
                "改进",
                "• 悬浮球与保活窗口改为各带独立开关（可以只开其中一个）",
                "• 悬浮球设置页重新设计：顶部说明卡 + 两张能力卡（悬浮球 / 保活窗口），参数行改成「标题+说明+右侧值胶囊」，点胶囊即改",
        });
        // 206 / 1.8.26
        NOTES.put(206, new String[]{
                "新功能",
                "• 新增悬浮球保活（菜单 → 网关 → 悬浮球保活）：实测部分系统设了「无限制」仍会掐断网关，加个悬浮窗后系统判定宽松很多，AI 请求不再中断",
                "• 悬浮球图标可选：自身图标 / 相册图片 / 透明（只剩热区），大小 24-96dp 可调，可随意拖动位置，点击打开 App",
                "• 同时挂一个隐形保活小窗口（默认 1dp，可调到 16dp），个别系统会冻结超小窗口，卡顿时调大一点",
                "• 需要授权「显示在其他应用上层」",
        });
        // 205 / 1.8.25
        NOTES.put(205, new String[]{
                "新功能（实验室）",
                "• 省电策略实验室新增「息屏闲置后释放 CPU 唤醒锁」：开启后，息屏且连续没有 AI 请求超过设定时间（默认 10 分钟，可调 1-240），自动释放唤醒锁让手机深度休眠；一亮屏或新请求进来立刻恢复",
                "• 代价说明：息屏期间第一个请求可能慢一点（等 CPU 唤醒），偶发超时会重试一次。开关在 菜单 → 插件 → 省电策略实验室",
        });
        // 204 / 1.8.24
        NOTES.put(204, new String[]{
                "界面",
                "• 底部导航胶囊改成液态玻璃质感：高通透基础层 + 上亮下暗的渐变高光 + 边缘描边 + 悬浮阴影，页面内容从底下隐约透出",
                "• 图标与胶囊圆角对齐，选中态颜色更清晰",
        });
        // 203 / 1.8.23
        NOTES.put(203, new String[]{
                "修复",
                "• 修复部分矢量图标渲染为空白（路由页签图标消失）——SVG 圆弧命令的标志位连写没被正确拆分，已重写转换器并重新生成全部 47 个图标",
        });
        // 202 / 1.8.22
        NOTES.put(202, new String[]{
                "界面",
                "• 全部图标换成 Lucide 矢量图标（开源 ISC 许可，24×24 统一 2px 描边）：底部五个页签、菜单全部条目都改了。原来的 ♡ ⚙ ⚑ ◉ ≡ ◑ ◇ ⇄ 是系统字符，各手机渲染粗细不齐、看着廉价",
                "• 菜单图标加了圆形底色块，跟卡片风格统一",
        });
        // 200 / 1.8.20
        NOTES.put(200, new String[]{
                "优化",
                "• 网关信息弹窗：没开局域网共享时不再误导性显示「还没有密钥」——本机调用本来就不需要密钥（Authorization 填任意值如 magpie）",
                "• 新增「复制本机调用」按钮：地址+调用说明一键复制，粘到 AI 工具配置里就能用",
        });
        // 199 / 1.8.19
        NOTES.put(199, new String[]{
                "修复",
                "• 概览页滚到底时，「账号额度」等末尾标题会从底部导航胶囊下方露出一条——底部留白加大安全余量（REDMI K90 Pro Max 反馈）",
                "• 支持壳子包（不含内核的轻量安装包）：已有内核的手机直接覆盖装，UI 更新不再重复下 99MB",
        });
        // 198 / 1.8.18
        NOTES.put(198, new String[]{
                "修复",
                "• 文件管理器的关闭/返回按钮改成界面内自绘卡片按钮：不再依赖系统对话框按钮（MIUI 上两次出现消失问题），这次一定显示",
        });
        // 197 / 1.8.17
        NOTES.put(197, new String[]{
                "修复",
                "• 文件管理器的「关闭/返回上级」按钮消失了——上一版去掉占位按钮导致按钮区空白，已修",
                "• 更新弹窗改为跨版本聚合：如果你从更早的版本直接升上来（中间几版没装过），会把中间所有版本的更新说明一起列出",
        });
        // 196 / 1.8.16
        NOTES.put(196, new String[]{
                "新功能",
                "• 缓存清理改勾选式：想清哪些打勾，不清的保留",
                "• 缓存清理支持定时自动清理：默认关，间隔自定义（1-90 天），只清可再生项不碰生成的图",
                "• 缓存扫描范围扩大：AI 生成的图片/视频、识图缓存、插件工作目录、图标缓存都纳入",
                "• 文件管理器「关闭」改两态：根目录显示关闭，子目录显示「返回上级」且真正逐级返回（之前层级会叠着）",
        });
        // 195 / 1.8.15
        NOTES.put(195, new String[]{
                "修复",
                "• 壳读签到开关改为「有效值」：插件层显式值优先（对齐 magpie 自己的 PluginCheckinOn），网页关掉下面那行，壳这边立刻跟着变",
                "• 弹层补齐插件型供应商的签到开关（之前只显示内置四家）",
                "• 供应商卡签到按钮不再因为账号清单读空而消失",
        });
        // 194 / 1.8.14
        NOTES.put(194, new String[]{
                "修复",
                "• 壳的自动签到开关与 magpie 网页后台双向同步：内置四家（WorkBuddy/Trae CN/MiniMax/Qoder）有供应商级和插件层两层开关，现在壳切换时两层一起写，网页那边立刻看到一致状态；网页改任何一层，壳这边 40 秒内同步",
        });
        // 193 / 1.8.13
        NOTES.put(193, new String[]{
                "调整",
                "• 取消页面读取时的「正在读取」浮条：下拉刷新保留它自己的转圈，页面不再叠指示",
                "• 自动签到判定再收紧：账号级开关（网页里把某账号设为「不参与签到」）也算——有一个没开就是未开启",
        });
        // 192 / 1.8.12
        NOTES.put(192, new String[]{
                "调整",
                "• 读取浮条去掉灰色挡条，只剩转圈和「正在读取…」",
                "• 自动签到判定改口径：全部供应商都开启才算「已开启自动签到」，任何一个没开都显示未开启",
                "• 弹层里切换开关后，头部状态点立即同步",
        });
        // 191 / 1.8.11
        NOTES.put(191, new String[]{
                "新功能",
                "• AI 排查弹窗新增「AI排查复制」：一键复制排查话术+链接，粘给 AI 就能自动排查",
                "• 签到状态两态化：头部「自动签到 / 已开启自动签到」、供应商卡「签到 / 已签到」，带红绿状态点",
                "修复",
                "• 读取数据不再整页下拉：改为顶部「转圈+正在读取」浮条，页面内容原地不动",
                "• 修复 WorkBuddy 供应商卡签到按钮不显示（上游 by 字段为空串未匹配）",
        });
        // 190 / 1.8.10：修第四格零宽（签到入口看不见的真因）
        NOTES.put(190, new String[]{
                "修复",
                "• 账号页「签到」入口看不见的 bug：竖排容器里误用了权重布局，宽度被压成 0",
                "• 现在头部卡片右侧能看到主色的「签到」和灰色的「自动签到 ›」了",
        });
        // 189 / 1.8.9
        NOTES.put(189, new String[]{
                "新功能",
                "• 账号页签到：头部「自动签到」入口 + 每家供应商卡片右侧「签到」按钮",
                "• 脱敏页「已开启」胶囊变成一键总开关：点击直接切换密钥脱敏",
                "• 脱敏筛选、文件操作、更新镜像的选择弹窗改成卡片式（带边框底色）",
                "• 版本更新弹窗（就是你现在看到的这个）",
                "• 关于页版本号后面带 code 数字，方便确认装的是哪个版本",
        });
        // 188 / 1.8.8
        NOTES.put(188, new String[]{
                "新功能",
                "• 账号页新增「自动签到」：每家供应商一个开关，打开后 magpie 每天自动签到领积分",
                "• 供应商卡片右侧新增「签到」按钮：今天没签的一键签到，签完变「已签到」",
                "• 版本更新弹窗（就是你现在看到的这个）",
                "内核",
                "• 内核升级到上游 v0.1.4738（官方 Android 构建，落后一年多的更新一次补齐）",
                "样式",
                "• 全部弹窗统一为卡片样式：玻璃白底 + 主色发光描边，按钮改主色描边胶囊",
        });
        // 186 / 1.8.6
        NOTES.put(186, new String[]{
                "新功能",
                "• AI 排查端口：菜单 → 控制台 → AI 排查端口，把地址粘给 AI 软件即可自动排查问题",
                "• 弹窗与按钮全面卡片化",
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
