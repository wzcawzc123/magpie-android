package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 「自定义顶栏」——长按左上角喜鹊图标打开。
 *
 * <p>用户可以自己勾选顶栏上显示哪些胶囊：网关地址 / 插件 / 局域网 / 控制后台，
 * 以及「精简网关」（把 127.0.0.1:3425 显示成「网关」两个字）。
 *
 * <p>选完立即重建界面生效。
 */
final class TopBarSheet {

    private TopBarSheet() {
    }

    static void show(final Activity act, final Ui ui) {
        SheetPanel.show(act, ui, "自定义顶栏",
                "长按左上角的喜鹊图标随时回到这里。勾选要显示的项，选完立刻生效。",
                new SheetPanel.Body() {
                    @Override
                    public void build(LinearLayout list, final Dialog dlg) {
                        list.addView(ui.groupTitle(R.drawable.ic_layout_dashboard, "显示项目"));
                        // 每项自己没背景，直接排在弹层底色上看着散。包一层白卡：
                        // 与设置页同一套语言（白底 + 细描边 + 18dp 圆角 + 内缩）。
                        LinearLayout itemsCard = ui.column();
                        itemsCard.setBackground(ui.card(18));
                        itemsCard.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
                        itemsCard.setLayoutParams(ui.matchWrap(4));
                        list.addView(itemsCard);

                        // 所有开关的「刷新按钮外观」回调：切换后统一重刷，
                        // 这样面板不用关掉也能看到每行的最新状态。
                        final java.util.List<Runnable> refreshers = new java.util.ArrayList<>();

                        addToggle(act, ui, itemsCard, dlg, "网关地址",
                                "显示 127.0.0.1:3425（与下面「精简网关」互斥）",
                                Prefs.TOP_ADDR, Prefs.TOP_COMPACT, refreshers);
                        addToggle(act, ui, itemsCard, dlg, "插件",
                                "打开 magpie 插件页", Prefs.TOP_PLUGIN, 0, refreshers);
                        addToggle(act, ui, itemsCard, dlg, "局域网",
                                "局域网 / 本机 切换", Prefs.TOP_LAN, 0, refreshers);
                        addToggle(act, ui, itemsCard, dlg, "控制后台",
                                "打开完整网页控制台", Prefs.TOP_CONSOLE, 0, refreshers);

                        list.addView(ui.groupTitle(R.drawable.ic_file_text, "地址样式"));
                        LinearLayout styleCard = ui.column();
                        styleCard.setBackground(ui.card(18));
                        styleCard.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
                        styleCard.setLayoutParams(ui.matchWrap(4));
                        list.addView(styleCard);
                        addToggle(act, ui, styleCard, dlg, "精简网关",
                                "把地址显示成「网关」两个字（与上面「网关地址」互斥）",
                                Prefs.TOP_COMPACT, Prefs.TOP_ADDR, refreshers);

                        TextView reset = ui.pill("恢复默认（精简网关 + 插件 + 局域网）",
                                M3.SURFACE_CONTAINER_HIGH, M3.ON_SURFACE);
                        reset.setGravity(android.view.Gravity.CENTER);
                        reset.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
                        reset.setLayoutParams(ui.matchWrap(16));
                        reset.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                Prefs.setTopbarMask(act,
                                        Prefs.TOP_COMPACT | Prefs.TOP_PLUGIN | Prefs.TOP_LAN);
                                if (act instanceof NativeHome) {
                                    ((NativeHome) act).rebuildHeader();
                                }
                                for (Runnable r : refreshers) {
                                    r.run();
                                }
                            }
                        });
                        list.addView(reset);

                        // 底部提示：告诉用户下次怎么快速回到这个面板
                        LinearLayout tipRow = ui.row();
                        tipRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
                        tipRow.setPadding(ui.dp(4), ui.dp(20), ui.dp(4), ui.dp(4));
                        tipRow.setLayoutParams(ui.matchWrap(0));
                        tipRow.addView(ui.icon(R.drawable.ic_hand_heart,
                                M3.ON_SURFACE_VARIANT, 14),
                                new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14)));
                        TextView tip = ui.text(
                                "下次想改这里：长按左上角的喜鹊图标即可打开",
                                Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                        tlp.leftMargin = ui.dp(8);
                        tip.setLineSpacing(ui.dp(1), 1f);
                        tipRow.addView(tip, tlp);
                        list.addView(tipRow);
                    }
                });
    }

    private static void addToggle(final Activity act, final Ui ui, LinearLayout list,
                                  final Dialog dlg, String name, String desc, final int bit) {
        addToggle(act, ui, list, dlg, name, desc, bit, 0,
                new java.util.ArrayList<Runnable>());
    }

    /**
     * 带互斥位的开关：打开自己时自动关掉 {@code exclusiveBit}，反之亦然。
     *
     * <p>「网关地址」和「精简网关」控制的是同一个胶囊的两种文案，两个都开时
     * 语义冲突（旧版本会出现「都显示」但顶栏仍是完整地址）。这里做成互斥，
     * 用户点哪个，另一个自动让位。
     */
    private static void addToggle(final Activity act, final Ui ui, LinearLayout list,
                                  final Dialog dlg, String name, String desc,
                                  final int bit, final int exclusiveBit,
                                  final java.util.List<Runnable> refreshers) {
        boolean on = Prefs.topbarOn(act, bit);
        LinearLayout row = ui.row();
        row.setLayoutParams(ui.matchWrap(10));
        row.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));

        LinearLayout texts = ui.column();
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(ui.text(name, Ui.SP_BODY_LG, M3.ON_SURFACE, true));
        TextView d = ui.text(desc, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        d.setLayoutParams(ui.matchWrap(2));
        texts.addView(d);
        row.addView(texts);

        final TextView chip = ui.pill("", M3.PRIMARY_CONTAINER, M3.ON_PRIMARY_CONTAINER);
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));

        // 把「按当前 Prefs 刷新这颗按钮」注册进去，切换任意开关时全部重刷
        Runnable refreshChip = () -> {
            boolean now = Prefs.topbarOn(act, bit);
            chip.setText(now ? "显示" : "隐藏");
            chip.setBackground(ui.round(ui.col(now
                    ? M3.PRIMARY_CONTAINER : M3.SURFACE_CONTAINER_HIGH), 999));
            chip.setTextColor(ui.col(now
                    ? M3.ON_PRIMARY_CONTAINER : M3.ON_SURFACE_VARIANT));
        };
        refreshChip.run();
        refreshers.add(refreshChip);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean willTurnOn = !Prefs.topbarOn(act, bit);
                if (willTurnOn) {
                    int cur = Prefs.topbarMask(act);
                    boolean gatewayBit = bit == Prefs.TOP_ADDR || bit == Prefs.TOP_COMPACT;
                    boolean newSlot = gatewayBit
                            ? (cur & (Prefs.TOP_ADDR | Prefs.TOP_COMPACT)) == 0
                            : (cur & bit) == 0;
                    // 顶栏位宽按「网关胶囊是不是精简形态」分档：
                    // 精简网关只写「网关」两个字，省下的宽度够多放一个按钮；
                    // 显示完整地址时那两个中文字换成 127.0.0.1:3425，宽度翻倍，
                    // 再塞第三个就会被挤成省略号。所以上限跟着形态走。
                    boolean compactOn = Prefs.topbarOn(act, Prefs.TOP_COMPACT);
                    int cap = compactOn ? 3 : 2;
                    if (newSlot && Prefs.topbarVisibleCount(cur) >= cap) {
                        android.widget.Toast.makeText(act,
                                cap == 3
                                        ? "顶栏最多显示 3 个，请先关掉一个"
                                        : "没开精简网关时最多 2 个："
                                        + "网关地址太长，再放第三个会挤成省略号",
                                android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                }
                int mask = Prefs.topbarMask(act) ^ bit;   // 翻转自己
                if (exclusiveBit != 0) {
                    if (willTurnOn) {
                        mask &= ~exclusiveBit;            // 开我 → 关掉互斥那位
                    } else if ((mask & (bit | exclusiveBit)) == 0) {
                        mask |= exclusiveBit;             // 关我 → 把互斥那位打开
                    }
                }
                // 收口放在「互斥」之后：关掉精简网关会顺手把「网关地址」打开
                // （同一颗胶囊换文案），那一步会把数量从 2 顶回 3。
                // 所以必须等互斥处理完，按最终 mask 判断。
                //
                // 名额规则：精简形态只写「网关」两个字，够放 3 个；
                // 完整地址是 127.0.0.1:3425，宽度翻倍，只能放 2 个。
                {
                    boolean compactEnd = (mask & Prefs.TOP_COMPACT) != 0;
                    int capEnd = compactEnd ? 3 : 2;
                    while (Prefs.topbarVisibleCount(mask) > capEnd) {
                        // 谁最不重要：控制后台在网页里也能进，先收它；其次插件。
                        int drop = (mask & Prefs.TOP_CONSOLE) != 0 ? Prefs.TOP_CONSOLE
                                : ((mask & Prefs.TOP_PLUGIN) != 0 ? Prefs.TOP_PLUGIN
                                : ((mask & Prefs.TOP_LAN) != 0 ? Prefs.TOP_LAN : 0));
                        if (drop == 0) {
                            break;   // 只剩网关胶囊，收无可收
                        }
                        mask &= ~drop;
                        android.widget.Toast.makeText(act,
                                "已隐藏「" + (drop == Prefs.TOP_CONSOLE ? "控制后台"
                                        : drop == Prefs.TOP_PLUGIN ? "插件" : "局域网")
                                + "」：完整网关地址更宽，顶栏只能放 2 个",
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                }
                Prefs.setTopbarMask(act, mask);
                // 不关面板、不重建 Activity：只把顶栏和所有开关按钮就地刷新。
                // 用户要求「切换后由自己手动关闭」，这样连点几项也不用反复打开。
                if (act instanceof NativeHome) {
                    ((NativeHome) act).rebuildHeader();
                }
                for (Runnable r : refreshers) {
                    r.run();
                }
            }
        });
        row.addView(chip);
        list.addView(row);
    }
}
