package com.magpie.android;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 「自定义顶栏」——长按左上角喜鹊图标打开。
 *
 * <p>用户可以自己选顶栏上显示哪些胶囊：网关（完整地址 / 精简两个字）、插件、
 * 局域网、控制后台，以及顶栏左侧那个「Magpie」英文要不要显示。
 *
 * <p>开关用船型开关（{@link Ui#toggle}），与设置页其它开关一致；不再用
 * 「隐藏/显示」按钮。选完立刻生效，不用关面板。
 *
 * <p>胶囊放不下时由 {@link TopBarView} 自己按优先级降级，这里不再限制
 * 「最多显示 3 个」—— 上限交给组件按实际宽度算。
 */
final class TopBarSheet {

    private TopBarSheet() {
    }

    /** 一个开关的读写口：位掩码、独立布尔都能套。 */
    private interface Flag {
        boolean get();

        void set(boolean on);
    }

    static void show(final Activity act, final Ui ui) {
        SheetPanel.show(act, ui, "自定义顶栏",
                "长按左上角的喜鹊图标随时回到这里。打开要显示的项，立刻生效。",
                new SheetPanel.Body() {
                    @Override
                    public void build(LinearLayout list, final Dialog dlg) {
                        final java.util.List<Runnable> refreshers = new java.util.ArrayList<>();

                        list.addView(ui.groupTitle(R.drawable.ic_layout_dashboard, "显示项目"));
                        LinearLayout itemsCard = ui.column();
                        itemsCard.setBackground(ui.card(18));
                        itemsCard.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
                        itemsCard.setLayoutParams(ui.matchWrap(4));
                        list.addView(itemsCard);

                        // 标题（Magpie 英文）放最上面：它是顶栏最左边那一项
                        addRow(act, ui, itemsCard, "Magpie 文字",
                                "顶栏左上角那个 Magpie 英文。关掉只留喜鹊图标和运行状态",
                                new Flag() {
                                    @Override
                                    public boolean get() {
                                        return Prefs.topbarTitleOn(act);
                                    }

                                    @Override
                                    public void set(boolean on) {
                                        Prefs.setTopbarTitleOn(act, on);
                                    }
                                }, refreshers);

                        addRow(act, ui, itemsCard, "网关地址",
                                "显示 127.0.0.1:3425（与下面「精简网关」互斥）",
                                bitFlag(act, Prefs.TOP_ADDR, Prefs.TOP_COMPACT),
                                refreshers);
                        addRow(act, ui, itemsCard, "插件",
                                "打开 magpie 插件页",
                                bitFlag(act, Prefs.TOP_PLUGIN, 0), refreshers);
                        addRow(act, ui, itemsCard, "局域网",
                                "局域网 / 本机 切换",
                                bitFlag(act, Prefs.TOP_LAN, 0), refreshers);
                        addRow(act, ui, itemsCard, "控制后台",
                                "打开完整网页控制台",
                                bitFlag(act, Prefs.TOP_CONSOLE, 0), refreshers);

                        list.addView(ui.groupTitle(R.drawable.ic_file_text, "地址样式"));
                        LinearLayout styleCard = ui.column();
                        styleCard.setBackground(ui.card(18));
                        styleCard.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));
                        styleCard.setLayoutParams(ui.matchWrap(4));
                        list.addView(styleCard);
                        addRow(act, ui, styleCard, "精简网关",
                                "把地址显示成「网关」两个字（与上面「网关地址」互斥）",
                                bitFlag(act, Prefs.TOP_COMPACT, Prefs.TOP_ADDR),
                                refreshers);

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
                                Prefs.setTopbarTitleOn(act, true);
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

    /** 位掩码式开关。exclusiveBit 非 0 时与之互斥（同一个胶囊的两种文案）。 */
    private static Flag bitFlag(final Activity act, final int bit, final int exclusiveBit) {
        return new Flag() {
            @Override
            public boolean get() {
                return Prefs.topbarOn(act, bit);
            }

            @Override
            public void set(boolean on) {
                int mask = Prefs.topbarMask(act);
                if (on) {
                    mask |= bit;
                    if (exclusiveBit != 0) {
                        mask &= ~exclusiveBit;   // 开我 → 关掉互斥那位
                    }
                } else {
                    mask &= ~bit;
                    if (exclusiveBit != 0) {
                        mask |= exclusiveBit;    // 关我 → 把互斥那位打开
                    }
                }
                Prefs.setTopbarMask(act, mask);
            }
        };
    }

    /**
     * 一行开关：标题 + 说明 + 船型开关。
     *
     * <p>不关面板：切换后重建顶栏、并把所有开关状态重刷一遍。
     * 上限由 {@link TopBarView} 按实际宽度降级，这里不再拦「最多几个」。
     */
    private static void addRow(final Activity act, final Ui ui, LinearLayout card,
                               String name, String desc, final Flag flag,
                               final java.util.List<Runnable> refreshers) {
        LinearLayout row = ui.row();
        row.setLayoutParams(ui.matchWrap(10));
        row.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10));

        LinearLayout texts = ui.column();
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(ui.text(name, Ui.SP_BODY_LG, M3.ON_SURFACE, true));
        TextView d = ui.text(desc, Ui.SP_CAPTION, M3.ON_SURFACE_VARIANT, false);
        d.setLineSpacing(ui.dp(1), 1f);
        d.setLayoutParams(ui.matchWrap(2));
        texts.addView(d);
        row.addView(texts);

        final Toggle sw = ui.toggle(flag.get());
        LinearLayout.LayoutParams slp = ui.wrap();
        slp.leftMargin = ui.dp(10);
        row.addView(sw, slp);

        Runnable refresh = () -> {
            boolean on = flag.get();
            if (sw.isChecked() != on) {
                sw.setChecked(on);
            }
        };
        refreshers.add(refresh);

        sw.setOnCheckedChangeListener((btn, checked) -> {
            if (flag.get() == checked) {
                return;   // 程序化回填也会触发，别把状态来回翻
            }
            flag.set(checked);
            if (act instanceof NativeHome) {
                ((NativeHome) act).rebuildHeader();
            }
            for (Runnable r : refreshers) {
                r.run();
            }
        });

        card.addView(row);
    }
}
