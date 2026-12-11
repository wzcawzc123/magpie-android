package com.magpie.android;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

/**
 * Material 3 色彩令牌。
 *
 * <p>八套固定色板由 Material Color Utilities 的 {@code SchemeTonalSpot}
 * (SPEC 2025, contrast 0) 生成：主色沿用种子色的色相，饱和度中等；
 * 次级、三级各自降饱和 / 偏 60° 色相，中性色只留极低的彩度。
 * 生成脚本不进 App，运行时只查表 —— 手机上没有色彩空间换算的负担。
 */
final class M3 {

    static final int PRIMARY = 0;
    static final int ON_PRIMARY = 1;
    static final int PRIMARY_CONTAINER = 2;
    static final int ON_PRIMARY_CONTAINER = 3;
    static final int SECONDARY = 4;
    static final int ON_SECONDARY = 5;
    static final int SECONDARY_CONTAINER = 6;
    static final int ON_SECONDARY_CONTAINER = 7;
    static final int TERTIARY = 8;
    static final int ON_TERTIARY = 9;
    static final int TERTIARY_CONTAINER = 10;
    static final int ON_TERTIARY_CONTAINER = 11;
    static final int ERROR = 12;
    static final int ON_ERROR = 13;
    static final int ERROR_CONTAINER = 14;
    static final int ON_ERROR_CONTAINER = 15;
    static final int SURFACE = 16;
    static final int ON_SURFACE = 17;
    static final int SURFACE_VARIANT = 18;
    static final int ON_SURFACE_VARIANT = 19;
    static final int OUTLINE = 20;
    static final int OUTLINE_VARIANT = 21;
    static final int SURFACE_DIM = 22;
    static final int SURFACE_BRIGHT = 23;
    static final int SURFACE_CONTAINER_LOWEST = 24;
    static final int SURFACE_CONTAINER_LOW = 25;
    static final int SURFACE_CONTAINER = 26;
    static final int SURFACE_CONTAINER_HIGH = 27;
    static final int SURFACE_CONTAINER_HIGHEST = 28;
    static final int INVERSE_SURFACE = 29;
    static final int INVERSE_ON_SURFACE = 30;
    static final int INVERSE_PRIMARY = 31;
    static final int SCRIM = 32;
    /** 余量预警黄（<20%）；余量充足用 TERTIARY 绿，耗尽用 ERROR 红。 */
    static final int QUOTA_WARN = 33;
    static final int COUNT = 34;

    static final String[] ROLE_NAMES = {"primary", "onPrimary", "primaryContainer", "onPrimaryContainer", "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer", "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer", "error", "onError", "errorContainer", "onErrorContainer", "surface", "onSurface", "surfaceVariant", "onSurfaceVariant", "outline", "outlineVariant", "surfaceDim", "surfaceBright", "surfaceContainerLowest", "surfaceContainerLow", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest", "inverseSurface", "inverseOnSurface", "inversePrimary", "scrim", "quotaWarn"};

    /** 种子色：设为「跟随系统」以外的风格。最后一个是设计稿配色。 */
    static final String[] SEED_NAMES = {"经典", "紧凑"};
    static final int[] SEEDS = {0xFF3498DB, 0xFF5DADE2};

    static final int[][] LIGHT = {
        // 青绿·设计稿（浅色·柔化）
        {0xFF3498DB, 0xFFFFFFFF, 0xFFD6EAF8, 0xFF1B4F72, 0xFF5D6D7E, 0xFFFFFFFF, 0xFFD5DBDB, 0xFF2E3B47, 0xFF27AE60, 0xFFFFFFFF, 0xFFD5F5E3, 0xFF1E8449, 0xFFE74C3C, 0xFFFFFFFF, 0xFFFDEDEC, 0xFF943126, 0xFFF4F5F7, 0xFF222222, 0xFFDDE1E7, 0xFF444444, 0xFFAEB6BF, 0xFFDDE1E7, 0xFFE1E4E8, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF7F8FA, 0xFFEEF0F3, 0xFFE7EAEE, 0xFF222222, 0xFFF4F5F7, 0xFF85C1E9, 0xFF000000, 0xFFF39C12},
        // 紧凑（浅色）: 描边更淡、底色更冷
        {0xFF3498DB, 0xFFFFFFFF, 0xFFD6EAF8, 0xFF1B4F72, 0xFF5D6D7E, 0xFFFFFFFF,
                0xFFE4E8ED, 0xFF2E3B47, 0xFF27AE60, 0xFFFFFFFF, 0xFFD5F5E3, 0xFF1E8449,
                0xFFE74C3C, 0xFFFFFFFF, 0xFFFDEDEC, 0xFF943126, 0xFFF7F8FA, 0xFF1C1E21,
                0xFFE4E8ED, 0xFF4A4F57, 0xFFB3BAC2, 0xFFDCE0E5, 0xFFEDEFF2, 0xFFFFFFFF,
                0xFFFFFFFF, 0xFFFFFFFF, 0xFFF9FAFB, 0xFFF1F3F5, 0xFFEAEDF0, 0xFF1C1E21,
                0xFFF7F8FA, 0xFF85C1E9, 0xFF000000, 0xFFF39C12},
        // 仪器（浅色，本主题固定暗色用不到，留一份同构色板）
        {0xFF1F6F4A, 0xFFFFFFFF, 0xFFDCF0E4, 0xFF0B3B26, 0xFF55606B, 0xFFFFFFFF,
                0xFFE6EBEF, 0xFF22303A, 0xFF1F8A54, 0xFFFFFFFF, 0xFFDCF0E4, 0xFF0B3B26,
                0xFFC0392B, 0xFFFFFFFF, 0xFFF8E2DF, 0xFF7A1D14, 0xFFFCFCFC, 0xFF14181C,
                0xFFE6EBEF, 0xFF3E4750, 0xFFB8C0C8, 0xFFDFE4E9, 0xFFF2F4F6, 0xFFFFFFFF,
                0xFFFFFFFF, 0xFFFFFFFF, 0xFFFCFCFC, 0xFFF3F5F7, 0xFFEBEEF1, 0xFF14181C,
                0xFFFCFCFC, 0xFF8FC7A8, 0xFF000000, 0xFFC98A18},
        // 墨·Paper（浅色）: 暖灰绿底 + 白卡，无描边，深绿强调（找正规会话 spec.md §2，WCAG 修正版）
        {0xFF0B7A5A, 0xFFFFFFFF, 0xFFE7F2EE, 0xFF0B3B2C, 0xFF5F6A65, 0xFFFFFFFF,
                0xFFEDF1EE, 0xFF0E1211, 0xFF0B7A5A, 0xFFFFFFFF, 0xFFE7F2EE, 0xFF0B3B2C,
                0xFFC23B2E, 0xFFFFFFFF, 0xFFF8E2DF, 0xFF7A1D14, 0xFFF4F6F4, 0xFF0E1211,
                0xFFEDF1EE, 0xFF5F6A65, 0xFF8A948F, 0xFFE3E8E4, 0xFFE2E6E3, 0xFFFFFFFF,
                0xFFFFFFFF, 0xFFFFFFFF, 0xFFF7F9F7, 0xFFEDF1EE, 0xFFE3E8E4, 0xFF0E1211,
                0xFFF4F6F4, 0xFF0B7A5A, 0xFF000000, 0xFF96600F},
        // 天光（浅色）: 冷调浅灰蓝底 #F2F4F8 + 纯白卡 + 亮蓝强调 #2E7CF6,
        // 深海军蓝文字 #0D1526。取自设计稿 magpie-fi.html 的 :root 变量。
        {0xFF2E7CF6, 0xFFFFFFFF, 0xFFE2ECFF, 0xFF1F5FD0, 0xFF5B7FC4, 0xFFFFFFFF,
                0xFFEEF3FD, 0xFF3D4A61, 0xFF0F9F6E, 0xFFFFFFFF, 0xFFE3F7EE, 0xFF0B6B4A,
                0xFFDC3B30, 0xFFFFFFFF, 0xFFFCE8E6, 0xFF8C1D18, 0xFFFFFFFF, 0xFF0D1526,
                0xFFE7EBF2, 0xFF46536B, 0xFF8B98AB, 0xFFDFE5EE, 0xFFE4E8EF, 0xFFFFFFFF,
                0xFFFFFFFF, 0xFFFBFCFE, 0xFFF7F9FC, 0xFFF2F4F8, 0xFFE9EDF4, 0xFF0D1526,
                0xFFF2F4F8, 0xFF9CC0FF, 0xFF000000, 0xFFE8A33D},
    };

    static final int[][] DARK = {
        // 青绿·设计稿（深色）
        {0xFF5DADE2, 0xFF0B141B, 0xFF1B3A52, 0xFFD6EAF8, 0xFF85929E, 0xFF0B141B, 0xFF2C343C, 0xFFD5DBDB, 0xFF2ECC71, 0xFF0B141B, 0xFF1D4D34, 0xFFD5F5E3, 0xFFE74C3C, 0xFF0B141B, 0xFF4A2327, 0xFFFDEDEC, 0xFF17191C, 0xFFEAECEE, 0xFF2A2E33, 0xFFA6AFB8, 0xFF5D6670, 0xFF3A3F45, 0xFF101214, 0xFF22262B, 0xFF101214, 0xFF1B1E22, 0xFF202329, 0xFF262A30, 0xFF2C3138, 0xFFEAECEE, 0xFF17191C, 0xFF5DADE2, 0xFF000000, 0xFFF5B041},
        // 紧凑（深色）: 页面 #0D1014 / 卡片 #1A1F26 / 卡内块 #20262E，三档拉开
        {0xFF5DADE2, 0xFF0A1420, 0xFF1B3A52, 0xFFD6EAF8, 0xFF85929E, 0xFF0A1420,
                0xFF262D36, 0xFFD5DBDB, 0xFF3FB950, 0xFF07130A, 0xFF1D4D34, 0xFFD5F5E3,
                0xFFF85149, 0xFF1A0708, 0xFF4A2327, 0xFFFDEDEC, 0xFF0D1014, 0xFFE8EAED,
                0xFF262D36, 0xFF9AA4AF, 0xFF525B66, 0xFF2A3037, 0xFF08090C, 0xFF1E242B,
                0xFF0A0C10, 0xFF1A1F26, 0xFF20262E, 0xFF262D36, 0xFF2C343D, 0xFFE8EAED,
                0xFF0D1014, 0xFF5DADE2, 0xFF000000, 0xFFD29922},
        // 仪器（深色）: Mint Aperture —— 近黑画布 #0D0D0D / 炭灰面板 #222322→#191A19 /
        // 白 9% 发丝线 / 薄荷绿 #62E6A4 只用于「状态」/ 银色 #EBEBE9 只用于主键
        {0xFF62E6A4, 0xFF07160F, 0xFF1B3A2B, 0xFF9BF0C6, 0xFF929390, 0xFF0D0D0D,
                0xFF222322, 0xFFF3F3F1, 0xFFEBEBE9, 0xFF0D0D0D, 0xFF2A2B29, 0xFFEBEBE9,
                0xFFF2B755, 0xFF241A06, 0xFF3A2C12, 0xFFF7D9A4, 0xFF0D0D0D, 0xFFF3F3F1,
                0xFF191A19, 0xFF929390, 0xFF5C5D5A, 0xFF2E2F2D, 0xFF0A0A0A, 0xFF222322,
                0xFF141514, 0xFF191A19, 0xFF1E1F1E, 0xFF222322, 0xFF2A2B29, 0xFFF3F3F1,
                0xFF0D0D0D, 0xFF3FC583, 0xFF000000, 0xFFF2B755},
        // 墨·Ink（深色）: 深墨 #0A0C0D 底 / #121618 卡 / 单一信号色 #35E1A3，数据优先（spec.md §2，a11y 修正版）
        {0xFF35E1A3, 0xFF0A0C0D, 0xFF17322B, 0xFFECF2EF, 0xFF98A29D, 0xFF0A0C0D,
                0xFF1A1F22, 0xFFECF2EF, 0xFF35E1A3, 0xFF0A0C0D, 0xFF17322B, 0xFFECF2EF,
                0xFFFF6E60, 0xFF0A0C0D, 0xFF3A1A16, 0xFFF7DADA, 0xFF0A0C0D, 0xFFECF2EF,
                0xFF1A1F22, 0xFF98A29D, 0xFF3A424A, 0xFF232A2D, 0xFF07090A, 0xFF121618,
                0xFF0E1113, 0xFF121618, 0xFF161B1F, 0xFF1A1F22, 0xFF20262B, 0xFFECF2EF,
                0xFF0A0C0D, 0xFF127F58, 0xFF000000, 0xFFF5B85C},
        // 天光（深色）: 深海军蓝底 #0E1520，卡片比页面亮两档，亮蓝 #7FB0FF 作强调。
        {0xFF7FB0FF, 0xFF062044, 0xFF1B3A6B, 0xFFD7E6FF, 0xFF93A8C9, 0xFF0B1220,
                0xFF232E3F, 0xFFD2DCEA, 0xFF35D39A, 0xFF04281B, 0xFF0F3D2C, 0xFFC8F2E0,
                0xFFFF8A80, 0xFF3A0A06, 0xFF4A1F1B, 0xFFFFDAD5, 0xFF0E1520, 0xFFE8EEF7,
                0xFF232E3C, 0xFF9FB0C4, 0xFF65758A, 0xFF2A3644, 0xFF0A1017, 0xFF1A2431,
                0xFF0A1017, 0xFF131C28, 0xFF18222F, 0xFF1D2836, 0xFF24303F, 0xFFE8EEF7,
                0xFF0E1520, 0xFF2E7CF6, 0xFF000000, 0xFFF0B65A},
    };


    /**
     * 一套界面风格：令牌表之外的手感参数。
     *
     * <p>为什么和颜色分开：颜色是「查表」，风格是「几何」。用户想要的不只是
     * 换个色，还要圆角、阴影、字号、有没有分割线一起跟着变，所以两样装在
     * 一个 Theme 里，切的时候一次全换。
     */
    static final class Style {
        /** 卡片圆角（dp）。 */
        final float cardRadius;
        /** 卡内小块的圆角（dp）。 */
        final float innerRadius;
        /** 描边宽度（dp）。 */
        final float borderWidth;
        /** true=主色低透明描边（发光感），false=中性发丝线。 */
        final boolean accentBorder;
        /** 卡片悬浮高度（dp），0 = 不悬浮。 */
        final int elevationDp;
        /** 大数字字号（sp）。 */
        final float bigNum;
        /** true=数字用等宽字体（tnum），跳数字时不抖。 */
        final boolean monoNum;
        /** true=四宫格并成一整张卡，false=四张独立卡。 */
        final boolean mergedGrid;
        /**
         * true=分段控件用「统一轨道 + 白色滑块」样式（时间筛选条、供应商/模型筛选条）。
         *
         * <p>false 时维持原来的样子：每项一颗独立描边胶囊，选中项填主色。
         * 天光主题按设计稿 magpie-fi.html 的 .timebar / .filterbar 走轨道式。
         */
        final boolean segTrack;
        /** true=卡片画一圈发丝描边；false=完全不画边，只靠填充色和阴影分开。 */
        final boolean cardBorder;
        /**
         * true=「仪器盘」版式（Mint Aperture）：炭灰渐变面板 + 白 9% 发丝边 + 无阴影，
         * 小号宽字距标签、等宽数字、薄荷绿只做状态色。
         * 概览页在这个开关下换掉「四张同构大数字卡」，改成一块主读数 + 一组小读数。
         */
        final boolean console;

        Style(float cardRadius, float innerRadius, float borderWidth, boolean accentBorder,
              int elevationDp, float bigNum, boolean monoNum, boolean mergedGrid,
              boolean segTrack, boolean cardBorder, boolean console) {
            this.cardRadius = cardRadius;
            this.innerRadius = innerRadius;
            this.borderWidth = borderWidth;
            this.accentBorder = accentBorder;
            this.elevationDp = elevationDp;
            this.bigNum = bigNum;
            this.monoNum = monoNum;
            this.mergedGrid = mergedGrid;
            this.segTrack = segTrack;
            this.cardBorder = cardBorder;
            this.console = console;
        }
    }

    /** 一套完整主题：深浅两套令牌 + 一份风格参数。 */
    static final class Theme {
        final String key;
        final String name;
        final String desc;
        final int[] light;
        final int[] dark;
        final Style style;
        /** true=固定暗色：无视「明暗」设置，永远用 dark 色板（终端、墨这类暗色系设计）。 */
        final boolean fixedDark;

        Theme(String key, String name, String desc, int[] light, int[] dark, Style style,
              boolean fixedDark) {
            this.key = key;
            this.name = name;
            this.desc = desc;
            this.light = light;
            this.dark = dark;
            this.style = style;
            this.fixedDark = fixedDark;
        }
    }

    /** 玻璃：四张独立卡、主色发光描边、大圆角、柔和阴影。 */
    // accentBorder=true 决定「四张独立小卡」的布局（Ui.design = accentBorder），
    // borderWidth=0 让 cardBg 走发丝边分支（不再是主色发光描边）。
    // 两者必须分开：之前为了改描边把 accentBorder 一起设成 false，
    // 结果玻璃主题退化成「一整张大卡」，和原版主题长得一样。
    static final Style STYLE_GLASS = new Style(22f, 16f, 0f, true, 2, 30f, false, false, false, true, false);
    /** 原版：一整张大卡 + 分割线，就是最早那版的样子。 */
    static final Style STYLE_ORIGINAL = new Style(20f, 14f, 1f, false, 0, 28f, true, true, false, true, false);
    /**
     * 仪器：Mint Aperture 的仪器盘版式。16dp 面板圆角、10dp 内块圆角、1dp 白 9% 发丝边、
     * 无阴影（厚度全靠那道边）；数字等宽，主读数放到 46sp 且用细字重。
     */
    static final Style STYLE_INSTRUMENT = new Style(16f, 10f, 1f, false, 0, 46f, true, true, false, true, true);
    /**
     * 墨：深墨底 + 单一信号色，数据优先（「找正规」会话的 Ink &amp; Signal 方案）。
     * 卡片 16dp 圆角、无阴影；描边压到最暗的发丝线（#232A2D 压 #121618，
     * 对比度 1.25，视觉上等于无描边，但保留 1dp 让主题选择行的选中态有边）。
     * 数字全部等宽 + tnum。
     */
    static final Style STYLE_INK = new Style(16f, 12f, 1f, false, 0, 27f, true, false, false, true, false);

    /**
     * 天光：冷调浅灰蓝底 + 纯白圆角卡 + 亮蓝强调，取自设计稿 magpie-fi.html。
     *
     * <p>和「玻璃」的区别在数字与配色，不在结构：两者都 accentBorder=true（四张独立卡）。
     * 「玻璃」用的是柔和的青蓝 #3498DB、灰色文字 #222、不等宽数字 30sp；
     * 天光换成更亮的 #2E7CF6、深海军蓝 #0D1526、等宽 tabular 数字 34sp，
     * 数字块更醒目（设计稿 .stat__v 就是 34px + font-variant-numeric: tabular-nums）。
     * borderWidth=0 + cardBorder=false 让它完全不画边；elevation=0 也不上 Android 的
     * elevation 阴影——设计稿 .card 的 box-shadow 只有 0.03 透明度、几乎看不见，
     * 而 elevation 出来的是四周一圈硬灰晕，比设计稿重得多。
     * 天光的分层完全靠「#F2F4F8 页面底 + 纯白卡片」这一个明度差，和设计稿一致。
     */
    static final Style STYLE_DAYLIGHT = new Style(22f, 14f, 0f, true, 0, 34f, true, false, true, false, false);

    /**
     * 可选主题。下标存在 Prefs.THEME_STYLE 里，切换后整页重建。
     *
     * <p>第一位即默认：玻璃 = 改动前的原样，老用户升级不会被换皮。
     * 「原版」是更早那版一整张大卡的布局，摆在第二位方便对比。
     */
    static final Theme[] THEMES = {
            new Theme("glass", "玻璃", "四张独立卡 · 主色发光描边 · 大圆角 · 柔和阴影",
                    LIGHT[0], DARK[0], STYLE_GLASS, false),
            new Theme("original", "原版", "一整张大卡 · 分割线分组 · 等宽数字 · 无阴影",
                    LIGHT[1], DARK[1], STYLE_ORIGINAL, false),
            new Theme("instrument", "仪器", "近黑画布 · 炭灰发丝面板 · 等宽读数 · 薄荷绿只作状态色",
                    LIGHT[2], DARK[2], STYLE_INSTRUMENT, true),
            new Theme("ink", "墨", "深墨底 · 单一信号色 · 等宽数字 · 无描边 · 固定暗色",
                    LIGHT[3], DARK[3], STYLE_INK, true),
            new Theme("daylight", "天光", "凹槽式分段 · 纯白无阴影卡 · 亮蓝强调 · 中性胶囊",
                    LIGHT[4], DARK[4], STYLE_DAYLIGHT, false),
    };

    /**
     * 默认主题：天光（THEMES[4]，2026-12-11 用户定）。
     *
     * <p>为什么改成天光：浅色冷调 + 亮蓝强调，是最中性的一套，新用户第一眼
     * 不会被「玻璃」那种发光描边吓到，也不会像「仪器/墨」那样默认深色。
     *
     * <p>只影响「从没选过主题」的用户（prefs 里没有 theme_style 键）和非法值。
     * 已经明确选过主题的老用户不会被换皮 —— 他们的值存在 prefs 里，走不到这个常量。
     */
    static final int DEFAULT_THEME = 4;

    /** 当前主题下标，越界退回默认那套。 */
    static int themeIndex(Context ctx) {
        int i = Prefs.themeStyle(ctx);
        return i < 0 || i >= THEMES.length ? DEFAULT_THEME : i;
    }

    static void setThemeIndex(Context ctx, int i) {
        Prefs.setThemeStyle(ctx, i < 0 || i >= THEMES.length ? DEFAULT_THEME : i);
    }

    static Theme theme(Context ctx) {
        return THEMES[themeIndex(ctx)];
    }

    static Style style(Context ctx) {
        return theme(ctx).style;
    }

    private M3() {
    }

    /**
     * 当前主题是不是「带主色描边」那一类。
     *
     * <p>以前这是个写死 {@code true} 的开关，页面里 31 处 {@code ui.design}
     * 靠它分叉（四张独立卡 vs 一整张卡）。现在它跟随主题走：只有「玻璃」
     * 是 true，原版和仪器都是 false —— 所以那 31 处一行都不用改，
     * 切主题就自动换布局。
     */
    static boolean design(Context ctx) {
        return style(ctx).accentBorder;
    }

    /**
     * 当前是否深色：优先看用户设的主题模式。
     * 0=跟随系统，1=深色，2=浅色。
     */
    /**
     * 页面底色（给没有 Ui 实例的 Activity 用）。
     *
     * <p>浅色取 {@code SURFACE_CONTAINER_LOW}（比纯白低一档），卡片再用纯白，
     * 层次靠明度而不是描边；深色直接取 {@code SURFACE}。
     */
    static int pageBg(Context ctx, int[] c) {
        if (dark(ctx)) {
            return c[SURFACE];
        }
        return c[SURFACE_CONTAINER_HIGH];
    }

    static boolean dark(Context ctx) {
        int mode = Prefs.themeMode(ctx);
        if (mode == 1) {
            return true;
        }
        if (mode == 2) {
            return false;
        }
        return (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 当前生效的令牌表：按主题取那一套，再按深/浅色分。固定暗色主题无视明暗设置。 */
    static int[] current(Context ctx) {
        Theme t = theme(ctx);
        return (t.fixedDark || dark(ctx)) ? t.dark : t.light;
    }

    /** 种子色圆点的显示色：深色模式略微提亮，否则原色。 */
    static int seedColor(Context ctx, int index) {
        int base = SEEDS[Math.max(0, Math.min(SEEDS.length - 1, index))];
        if (!dark(ctx)) {
            return base;
        }
        return Color.rgb(
                Math.round(Color.red(base) + (255 - Color.red(base)) * 0.18f),
                Math.round(Color.green(base) + (255 - Color.green(base)) * 0.18f),
                Math.round(Color.blue(base) + (255 - Color.blue(base)) * 0.18f));
    }

    /** 选中的种子色圆点上，勾的对比色。 */
    static int onSeed(Context ctx, int index) {
        int color = seedColor(ctx, index);
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255.0;
        return lum > 0.55 ? 0xFF1B1B1B : 0xFFFFFFFF;
    }

    /** 按主题下标取令牌表；浅色/深色各一份，越界退回第 0 套。固定暗色主题恒取 dark。 */
    static int[] of(Context ctx, int index) {
        int i = Math.max(0, Math.min(THEMES.length - 1, index));
        Theme t = THEMES[i];
        return (t.fixedDark || dark(ctx)) ? t.dark : t.light;
    }

    /**
     * 莫奈取色：Android 12 起系统自己就按 Material You（TonalSpot）出了
     * accent1/2/3 与 neutral1/2 五条色阶，直接按色调取就等价于一套
     * 系统算好的方案，不用在手机上重算 HCT。
     */
    static int[] fromSystem(Context ctx) {
        boolean dk = dark(ctx);
        int[] out = new int[COUNT];
        int[] fill = {0};
        String[] a1 = {"system_accent1_%d", "system_accent2_%d", "system_accent3_%d"};
        // primary / secondary / tertiary 三组
        int[][] groups = {{PRIMARY, ON_PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER},
                {SECONDARY, ON_SECONDARY, SECONDARY_CONTAINER, ON_SECONDARY_CONTAINER},
                {TERTIARY, ON_TERTIARY, TERTIARY_CONTAINER, ON_TERTIARY_CONTAINER}};
        int[] tones = dk ? new int[]{80, 20, 30, 90} : new int[]{40, 100, 90, 10};
        for (int g = 0; g < 3; g++) {
            for (int k = 0; k < 4; k++) {
                int c = sys(ctx, a1[g].replace("%d", String.valueOf(tones[k])));
                if (c == 0) {
                    return null; // 系统没给这套色阶（Android 11 及以下）
                }
                out[groups[g][k]] = c;
            }
        }
        int[] tonesSurface = dk ? new int[]{6, 90, 80, 60, 30, 12, 17, 22, 24, 4, 10}
                : new int[]{99, 10, 30, 50, 80, 96, 94, 92, 90, 100, 87};
        int[] roles = {SURFACE, ON_SURFACE, ON_SURFACE_VARIANT, OUTLINE, OUTLINE_VARIANT,
                SURFACE_CONTAINER_LOW, SURFACE_CONTAINER, SURFACE_CONTAINER_HIGH,
                SURFACE_CONTAINER_HIGHEST, SURFACE_CONTAINER_LOWEST, SURFACE_DIM};
        for (int k = 0; k < roles.length; k++) {
            int c = sys(ctx, (k == 2 || k == 3 || k == 4 ? "system_neutral2_%d" : "system_neutral1_%d")
                    .replace("%d", String.valueOf(tonesSurface[k])));
            if (c == 0) {
                return null;
            }
            out[roles[k]] = c;
        }
        out[SURFACE_VARIANT] = out[SURFACE_CONTAINER_HIGH];
        out[SURFACE_BRIGHT] = sys(ctx, (dk ? "system_neutral1_24" : "system_neutral1_98"));
        out[INVERSE_SURFACE] = out[ON_SURFACE];
        out[INVERSE_ON_SURFACE] = out[SURFACE];
        out[INVERSE_PRIMARY] = sys(ctx, (dk ? "system_accent1_40" : "system_accent1_80"));
        out[ERROR] = sys(ctx, (dk ? "system_error_80" : "system_error_40"));
        out[ON_ERROR] = sys(ctx, (dk ? "system_error_20" : "system_error_100"));
        out[ERROR_CONTAINER] = sys(ctx, (dk ? "system_error_30" : "system_error_90"));
        out[ON_ERROR_CONTAINER] = sys(ctx, (dk ? "system_error_90" : "system_error_10"));
        out[SCRIM] = 0xFF000000;
        out[QUOTA_WARN] = dk ? 0xFFF5B041 : 0xFFF39C12;
        fill[0]++;
        return out;
    }

    private static int sys(Context ctx, String name) {
        int id = ctx.getResources().getIdentifier(name, "color", "android");
        if (id == 0) {
            return 0;
        }
        try {
            return ctx.getResources().getColor(id);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 文字压在某个底色上时，挑对比度更高的那个前景令牌。 */
    static int on(int color) {
        double lum = (0.299 * android.graphics.Color.red(color)
                + 0.587 * android.graphics.Color.green(color)
                + 0.114 * android.graphics.Color.blue(color)) / 255.0;
        return lum < 0.5 ? 0xFFFFFFFF : 0xFF000000;
    }
}
