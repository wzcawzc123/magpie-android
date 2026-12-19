package com.magpie.android;

import android.content.Context;
import android.graphics.Canvas;
import android.app.Activity;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * 原生 M3 组件工厂。
 *
 * <p>项目里没有 AndroidX、没有 Material 组件库，所有观感都靠这里现搭：
 * 一块圆角底 + 一组 {@link M3} 令牌。颜色永远从令牌表取，不写死任何色值 ——
 * 换种子色、莫奈取色、深色模式就自动跟着变。
 *
 * 尺寸口径：卡片圆角 20dp、卡内边距 16dp、卡片间距 10dp、正文 14sp。
 */
final class Ui {

    final Context ctx;
    final int[] c;

    // ---- 视觉令牌（4pt 网格 / 字号阶梯 / 圆角），全站统一取值 ----
    static final int GAP_4 = 4, GAP_8 = 8, GAP_12 = 12, GAP_16 = 16, GAP_20 = 20, GAP_24 = 24;
    // ---- 字号阶梯（七档，来源 ui-ux-pro-max 的 12/14/16/18/24/32 模块化尺度，
    // 按中文界面的可读性微调）。全项目只用这几档，禁止再写 11.5 / 13.5 这种
    // 拍脑袋数字 —— 之前统计到 26 种字号，视觉上全是毛边。
    /** 最小辅助信息：时间戳、计数单位、极次要标注。 */
    static final float SP_TINY = 10.5f;
    /** 辅助信息：来源、副标题、行内说明。 */
    static final float SP_CAPTION = 11.5f;
    /** 正文（界面主力）：列表副标题、卡片描述。 */
    static final float SP_BODY = 12.5f;
    /** 正文偏大：卡片标题、按钮文字。 */
    static final float SP_BODY_LG = 14f;
    /** 区块标题。 */
    static final float SP_TITLE = 15.5f;
    /** 页面大标题。 */
    static final float SP_SUBTITLE = 21f;
    /** 数据重点：大数字。 */
    static final float SP_HERO = 30f;
    /** 卡片四周给阴影留的空白（dp）。主体内缩这么多，阴影才有地方画。 */
    static final float SHADOW_INSET_DP = 2.5f;

    static final float R_PILL = 999f, R_CARD = 16f, R_CARD_LG = 20f,
            R_CHIP = 12f, R_SMALL = 8f;

    /** 间距令牌：spGap(8) = 8dp；pad(n)/gap(n) 同义，便于各页统一取值。 */
    int spGap(int n) {
        return dp(n);
    }

    int pad(int n) {
        return dp(n);
    }

    int gap(int n) {
        return dp(n);
    }

    final float density;

    // ---- 自适应缩放（第1层）：屏幕宽度 + 字体缩放双因子 ----
    /** 设计基准宽度（dp）：所有间距/尺寸按它等比缩放。 */
    static final float BASE_W_DP = 360f;
    /** 缩放钳制范围：太小看不清、太大反而挤。 */
    static final float SCALE_MIN = 0.85f, SCALE_MAX = 1.30f;

    /** 屏幕适配因子（随窗口宽度）。 */
    final float uiScale;
    /** 字体因子（系统字体缩放 × 用户档位，钳上限）。 */
    final float textScale;

    /** 字体因子（静态版，给没有 Ui 实例的地方用）。 */
    static float textScaleOf(Context ctx) {
        int m = modeOf(ctx);
        if (m > 0) {
            return FIXED_TEXT[m];
        }
        float fontScale = 1f;
        try {
            android.content.res.Configuration cfg = ctx.getResources().getConfiguration();
            if (cfg.fontScale > 0f) {
                fontScale = cfg.fontScale;
            }
        } catch (Throwable ignored) {
        }
        return clampScale(fontScale * Prefs.textScaleMul(ctx));
    }

    /** 令牌字号 → 实际像素（静态版）。 */
    static float spPxOf(Context ctx, float sp) {
        return sp * ctx.getResources().getDisplayMetrics().density * textScaleOf(ctx);
    }

    /** 固定档位（1=小 2=适中 3=大）：布局因子 / 字体因子。 */
    static final float[] FIXED_UI = {0f, 0.88f, 1.00f, 1.12f};
    static final float[] FIXED_TEXT = {0f, 0.90f, 1.00f, 1.20f};

    /** 固定档位时返回 >0；自适应返回 0。 */
    static int modeOf(Context ctx) {
        int m = Prefs.layoutMode(ctx);
        return (m >= 1 && m <= 3) ? m : 0;
    }

    static float clampScale(float v) {
        if (v < SCALE_MIN) {
            return SCALE_MIN;
        }
        return Math.min(v, SCALE_MAX);
    }

    /**
     * 当前主题的风格参数：圆角、描边、阴影、字号、网格线全从这里取。
     * 页面上任何几何常数都必须读它，别再写死数字，否则切主题会半新半旧。
     */
    final M3.Style style;
    /** 是不是「带主色描边」的主题：卡片换发光描边、大圆角、独立 2×2 网格。 */
    final boolean design;

    Ui(Context ctx) {
        this.ctx = ctx;
        this.c = M3.current(ctx);
        this.density = ctx.getResources().getDisplayMetrics().density;
        float wDp = BASE_W_DP;
        float fontScale = 1f;
        try {
            android.content.res.Configuration cfg = ctx.getResources().getConfiguration();
            if (cfg.screenWidthDp > 0) {
                wDp = cfg.screenWidthDp;
            }
            if (cfg.fontScale > 0f) {
                fontScale = cfg.fontScale;
            }
        } catch (Throwable ignored) {
        }
        int fixedMode = modeOf(ctx);
        if (fixedMode > 0) {
            // 用户固定选了小/适中/大：完全按档位，不再叠加系统字体，避免又一次爆版
            this.uiScale = FIXED_UI[fixedMode];
            this.textScale = FIXED_TEXT[fixedMode];
        } else {
            this.uiScale = clampScale(wDp / BASE_W_DP);
            this.textScale = clampScale(fontScale * Prefs.textScaleMul(ctx));
        }
        this.style = M3.style(ctx);
        this.design = this.style.accentBorder;
    }

    // ------------------------------------------------------------------
    // 尺寸与颜色
    // ------------------------------------------------------------------

    int dp(float v) {
        return Math.round(v * density * uiScale);
    }

    /** 令牌字号 → 实际像素（给直接用 Paint / setTextSize 的地方）。
     *  用 PX 而不是 SP，避开系统再乘一次 fontScale 的双重放大。 */
    float spPx(float sp) {
        return sp * density * textScale;
    }

    /**
     * 固定字号 → 像素：**跟随屏幕尺寸，但不跟随系统字体**。
     *
     * <p>给导航区（顶栏 / 底栏）用。导航栏是框架不是正文，系统字体调到 2 倍时
     * 它跟着放大只会把标题挤掉，所以这里锁住，只保留随屏幕宽度的等比。
     */
    float spPxFixed(float sp) {
        return sp * density * uiScale;
    }

    static float spPxFixedOf(Context ctx, float sp) {
        return sp * ctx.getResources().getDisplayMetrics().density * uiScaleOf(ctx);
    }

    /** 屏幕适配因子（静态版）。 */
    static float uiScaleOf(Context ctx) {
        int m = modeOf(ctx);
        if (m > 0) {
            return FIXED_UI[m];
        }
        float wDp = BASE_W_DP;
        try {
            android.content.res.Configuration cfg = ctx.getResources().getConfiguration();
            if (cfg.screenWidthDp > 0) {
                wDp = cfg.screenWidthDp;
            }
        } catch (Throwable ignored) {
        }
        return clampScale(wDp / BASE_W_DP);
    }

    int col(int role) {
        return c[role];
    }

    // ------------------------------------------------------------------
    // 基础图形
    // ------------------------------------------------------------------

    /**
     * 一个矢量图标（Lucide，24×24、2px 描边），按 M3 role 染色。
     *
     * <p>为什么换掉字符符号：以前菜单/底栏用的是 `♡ ⚙ ⚑ ⌘ ⟳` 这些 Unicode
     * 字符，不同 ROM 字体渲染粗细/大小/基线全不一样，看起来廉价且不齐。
     * Lucide 是 24×24 网格、统一 2px 描边的开源图标集（ISC 许可），跟
     * M3 卡片的视觉语言天然契合。
     *
     * @param resId drawable 资源（res/drawable/ic_*.xml）
     * @param role  M3 颜色角色（染色）
     * @param sizeDp 图标边长（dp）
     */
    android.widget.ImageView icon(int resId, int role, float sizeDp) {
        android.widget.ImageView iv = new android.widget.ImageView(ctx);
        iv.setImageResource(resId);
        iv.setColorFilter(c[role]);
        iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int s = dp(sizeDp);
        iv.setLayoutParams(new android.widget.LinearLayout.LayoutParams(s, s));
        return iv;
    }

    /**
     * 页面底色。
     *
     * <p>浅色主题用 {@code SURFACE_CONTAINER_LOW}（比纯白低 4 个色调），卡片才用纯白，
     * 这样「卡片浮在页面上」靠明度就能看出来，不需要给每张卡片描边。
     * 深色主题相反：{@code SURFACE} 已经够暗，卡片用 {@code SURFACE_CONTAINER_HIGH} 提亮。
     */
    int pageBg() {
        if (M3.dark(ctx)) {
            return c[M3.SURFACE];   // 深色方向正确，保持
        }
        // 浅色：中性 containerHigh(27) 打底（方案B #EEF0F3），不叠主色相，
        // 保持纯净中性灰；白卡 + 15% 发丝线 + 阴影，边界一眼可辨。
        return c[M3.SURFACE_CONTAINER_HIGH];
    }

    /**
     * 卡片底（统一规格）。
     *
     * <p>浅色主题：近白底（SURFACE_CONTAINER_LOWEST）+ 不描边，靠「比页面亮」
     * 形成层次；深色主题：页面本身已经很暗，卡片再亮也没对比，所以用高一档的
     * 容器色 + 一圈极淡描边。两种主题都不堆阴影，避免一屏十几个卡片的投影糊成一片。
     *
     * @param radiusDp 圆角，卡片建议 22、大面板 28
     */
    GradientDrawable card(float radiusDp) {
        int fill = M3.dark(ctx) ? c[M3.SURFACE_CONTAINER_HIGH]
                : c[M3.SURFACE_CONTAINER_LOWEST];
        // 仪器盘：面板是一块「机加工过的边」——上下渐变 #222322→#191A19，
        // 1dp 白 9% 发丝边，无阴影。厚薄全靠那道边，而不是投影。
        if (style.console) {
            GradientDrawable d = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{c[M3.SURFACE_CONTAINER_HIGH], c[M3.SURFACE_CONTAINER_LOW]});
            d.setCornerRadius(dp(style.cardRadius));
            d.setStroke(Math.max(1, dp(1f)), c[M3.OUTLINE_VARIANT]);
            return d;
        }
        // 深色：中性发丝线；浅色：8% 的 on-surface，几乎看不见但保证边缘分开
        int hair = M3.dark(ctx) ? c[M3.OUTLINE_VARIANT]
                : ((c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x26000000);
        return roundStroke(fill, radiusDp, hair, 1);
    }

    /**
     * 给顶栏胶囊套上粉彩色：淡色底 + 左侧同色相图标，文字保持深色保证可读。
     *
     * <p>文字不染色——胶囊里是地址、状态这类要读的内容，染成彩色会牺牲对比度；
     * 色相只放在图标和底上，足够形成识别。
     *
     * @param iconRes 左侧图标（0 = 不加）
     * @param hue     {@link Pastel} 的色相常量
     */
    void pastelPill(android.widget.TextView tv, int iconRes, int hue) {
        // 天光这类设计稿主题：顶栏胶囊只换配色，不动形状和间距（圆角仍是原来的全圆胶囊，
        // padding 由调用方设，这里一律不碰）——原来那三颗是马卡龙紫/绿/黄，
        // 在冷灰蓝底 + 纯白卡这一套里只有一个亮蓝做强调色，糖果色会跳出去打架。
        if (style.console) {
            // 仪器盘：顶栏胶囊跟面板同一套语言——炭灰底 + 白 9% 发丝边 + 次要色文字。
            // 近黑画布上再挂紫/绿/黄糖果色会整块跳出来，和「颜色只留给状态」冲突。
            tv.setBackground(roundStroke(c[M3.SURFACE_CONTAINER_HIGH], 999f,
                    c[M3.OUTLINE_VARIANT], 1f));
            tv.setTextColor(c[M3.ON_SURFACE_VARIANT]);
            if (iconRes != 0) {
                android.graphics.drawable.Drawable d = ctx.getDrawable(iconRes);
                if (d != null) {
                    int s = dp(13);
                    d.setBounds(0, 0, s, s);
                    d.setColorFilter(c[M3.ON_SURFACE_VARIANT], android.graphics.PorterDuff.Mode.SRC_IN);
                    tv.setCompoundDrawables(d, null, null, null);
                    tv.setCompoundDrawablePadding(dp(4));
                }
            }
            return;
        }
        if (style.segTrack) {
            int hair = (c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x0F000000; // ≈6% 发丝边
            tv.setBackground(roundStroke(c[M3.SURFACE_CONTAINER_LOWEST], 999f, hair, 1f));
            tv.setTextColor(c[M3.ON_SURFACE_VARIANT]);
            if (iconRes != 0) {
                android.graphics.drawable.Drawable d = ctx.getDrawable(iconRes);
                if (d != null) {
                    int s = dp(13);
                    d.setBounds(0, 0, s, s);
                    d.setColorFilter(c[M3.ON_SURFACE_VARIANT], android.graphics.PorterDuff.Mode.SRC_IN);
                    tv.setCompoundDrawables(d, null, null, null);
                    tv.setCompoundDrawablePadding(dp(4));
                }
            }
            return;
        }
        tv.setBackground(round(Pastel.fill(ctx, hue, 0x42), 999));
        tv.setTextColor(c[M3.ON_SURFACE]);
        if (iconRes != 0) {
            android.graphics.drawable.Drawable d = ctx.getDrawable(iconRes);
            if (d != null) {
                int s = dp(13);
                d.setBounds(0, 0, s, s);
                d.setColorFilter(Pastel.fgFilter(ctx, hue));
                tv.setCompoundDrawables(d, null, null, null);
                tv.setCompoundDrawablePadding(dp(4));
            }
        }
    }

    /**
     * 柔和纵向渐变填充：顶部提亮 18%、底部压暗 6%。
     *
     * <p>和纯色胶囊的区别在「有厚度感但不刺眼」——参考图里的马卡龙按钮
     * 就是这种极浅的同色渐变，纯色会显得像色块。
     */
    GradientDrawable softFill(int color, float radiusDp) {
        int top = blend(color, 0xFFFFFFFF, 0.18f);
        int bottom = blend(color, 0xFF000000, 0.06f);
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        d.setCornerRadius(dp(radiusDp));
        d.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return d;
    }

    /** 按比例把 a 混向 b（ratio=0 得到 a，1 得到 b），保留 a 的 alpha。 */
    static int blend(int a, int b, float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        int aa = (a >>> 24) & 0xFF;
        int ar = (a >>> 16) & 0xFF, ag = (a >>> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >>> 16) & 0xFF, bg = (b >>> 8) & 0xFF, bb = b & 0xFF;
        int cr = Math.round(ar + (br - ar) * r);
        int cg = Math.round(ag + (bg - ag) * r);
        int cb = Math.round(ab + (bb - ab) * r);
        return (aa << 24) | (cr << 16) | (cg << 8) | cb;
    }

    /**
     * 让弹层的系统栏真透明：系统会在透明的状态栏/导航条底下垫一层「对比度遮罩」，
     * 浅色弹层上看起来就是一条黑边/灰边。系统栏区域由身后的 Activity 绘制，
     * 弹层自己的底色再白也透不出来 —— 必须在弹层自己的 Window 上关掉这层遮罩。
     *
     * <p>只有 Android 10+ 有这个 API，低版本没有遮罩层，跳过即可。
     */
    /**
     * 全站统一的开关（药丸轨道 + ON/OFF 字）。行为和平台 Switch 完全一致，
     * 各处只要把 {@code new android.widget.Switch(act)} 换成这个。
     *
     * <p>关态轨道与描边跟随主题：浅色主题用极浅底，深色主题用稍亮底，
     * 免得深色页面上开关还是一块刺眼的白。
     */
    Toggle toggle(boolean checked) {
        Toggle t = new Toggle(ctx);
        int surfaceVariant = c[M3.SURFACE_VARIANT];
        int outline = c[M3.OUTLINE_VARIANT];
        // 关态整体比卡片略亮一档，才有「凹进去」的感觉，而不是一块白贴纸。
        t.style(surfaceVariant, outline);
        t.setChecked(checked);
        return t;
    }

    /** 分段控件的选中回调。 */
    interface OnSegment {
        void onSegment(int index);
    }

    /**
     * 分段控件：一条浅色轨道，等分的几个标签，选中那格是「白底 + 轻阴影」凸起。
     *
     * <p>为什么不用一排 RadioButton：系统单选是灰色圆圈 + 文字，五六个选项竖排
     * 下来像表单，占地方又不精致；两三个选项时更是浪费一整行高度。
     * 分段控件把「选哪个」压成一行，状态一眼可见。
     *
     * @param labels   等分标签
     * @param selected 当前下标
     * @param onSelect 切换回调（可空）
     */
    LinearLayout segmented(String[] labels, int selected, final OnSegment onSelect) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setBackground(round(c[M3.SURFACE_CONTAINER_HIGHEST], 12));
        box.setPadding(dp(4), dp(4), dp(4), dp(4));

        final TextView[] btns = new TextView[labels.length];
        final int[] cur = {selected};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView b = text(labels[i], 13,
                    idx == cur[0] ? M3.ON_SURFACE : M3.ON_SURFACE_VARIANT, true);
            b.setGravity(Gravity.CENTER);
            // 一律单行：窄格子里宁可省略，也不折成两行把轨撑高。
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setPadding(dp(4), dp(8), dp(4), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            b.setLayoutParams(lp);
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (idx == cur[0]) {
                    return;
                }
                cur[0] = idx;
                refreshSegmented(btns, cur[0]);
                if (onSelect != null) {
                    onSelect.onSegment(idx);
                }
            });
            btns[i] = b;
            box.addView(b);
        }
        refreshSegmented(btns, cur[0]);
        return box;
    }

    /** 重画分段控件的选中态：选中格白底凸起，其余透明。 */
    void refreshSegmented(TextView[] btns, int selected) {
        for (int i = 0; i < btns.length; i++) {
            TextView b = btns[i];
            if (i == selected) {
                b.setBackground(round(c[M3.SURFACE_CONTAINER_LOWEST], 9));
                b.setElevation(dp(1));
                b.setTextColor(col(M3.ON_SURFACE));
            } else {
                b.setBackground(null);
                b.setElevation(0);
                b.setTextColor(col(M3.ON_SURFACE_VARIANT));
            }
        }
    }

    /**
     * 药丸单选列表：一列选项，选中的那条是主色填充 + 白字，未选的是描边胶囊。
     *
     * <p>比 RadioButton 更适合「四五个平级选项」：不用画圈，靠整行的填充色
     * 表达状态，点哪行都是一次大目标点击。
     */
    LinearLayout pillGroup(String[] labels, int selected, final OnSegment onSelect) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        final TextView[] pills = new TextView[labels.length];
        final int[] cur = {selected};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView p = text(labels[i], 14, M3.ON_SURFACE, false);
            p.setGravity(Gravity.CENTER_VERTICAL);
            p.setPadding(dp(20), dp(12), dp(20), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            p.setLayoutParams(lp);
            p.setClickable(true);
            p.setOnClickListener(v -> {
                if (idx == cur[0]) {
                    return;
                }
                cur[0] = idx;
                refreshPills(pills, cur[0]);
                if (onSelect != null) {
                    onSelect.onSegment(idx);
                }
            });
            pills[i] = p;
            box.addView(p);
        }
        refreshPills(pills, cur[0]);
        return box;
    }

    void refreshPills(TextView[] pills, int selected) {
        for (int i = 0; i < pills.length; i++) {
            TextView p = pills[i];
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(26));
            if (i == selected) {
                bg.setColor(col(M3.PRIMARY));
                p.setTextColor(col(M3.ON_PRIMARY));
            } else {
                bg.setColor(0x00000000);
                bg.setStroke(Math.max(1, dp(1)), col(M3.OUTLINE_VARIANT));
                p.setTextColor(col(M3.ON_SURFACE));
            }
            p.setBackground(bg);
        }
    }

    /**
     * 让内容铺到系统栏下面（沉浸式）。
     *
     * <p>和 {@code clearSystemBarContrast} 配套：这里负责「系统栏本身透明」，
     * 那边负责「系统栏不要再叠一层半透明遮罩」。两个都做才真的透。
     */
    static void setupImmersive(Activity act, Ui ui) {
        Window w = act.getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
        w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ 关掉系统栏的对比度遮罩，不然透明系统栏底下会垫一层
            // 半透明的深色/白色，缝就是这么来的。
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // 刘海/挖孔屏也让内容铺到短边下面。
            w.getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
    }

    /** 状态栏高度（px）。 */
    static int statusBarHeight(Activity act) {
        return MainActivity.barHeightOf(act, "status_bar_height");
    }

    /** 导航栏高度（px）。 */
    static int navBarHeight(Activity act) {
        return MainActivity.barHeightOf(act, "navigation_bar_height");
    }

    /** 关掉系统栏对比度遮罩的共用入口（见方法体注释）。 */
    static void clearSystemBarContrast(android.view.Window w) {
        if (w == null) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                w.setStatusBarContrastEnforced(false);
                w.setNavigationBarContrastEnforced(false);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 同心圆角：内层圆角 = 外层圆角 - 内边距（不得小于 0）。
     *
     * <p>来源 app-craft-pro / clear 的硬规矩 {@code R_inner = max(0, R_outer - Pad)}。
     * 卡片里嵌输入框、胶囊、小方块时，如果内外用同一个圆角值，视觉上内层的
     * 弧会比外层「更弯」，边框看起来不平行 —— 这就是所谓的套娃感。
     *
     * @param outerDp 外层圆角
     * @param padDp   外层到内层的间距（一般是内边距，不是外边距）
     */
    static float innerRadius(float outerDp, float padDp) {
        return Math.max(0f, outerDp - padDp);
    }

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    GradientDrawable roundStroke(int color, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable d = round(color, radiusDp);
        d.setStroke(Math.max(1, dp(strokeDp)), strokeColor);
        return d;
    }

    /**
     * 发光描边：设计稿主题下用主色低透明描边（加粗、更亮、有发光感），
     * 其它主题退回普通描边。所有内嵌小卡/菜单/胶囊统一走这里。
     */
    GradientDrawable glowStroke(int color, float radiusDp, int fallbackStroke, float fallbackDp) {
        if (design) {
            int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
            return roundStroke(color, radiusDp, stroke, style.borderWidth);
        }
        return roundStroke(color, radiusDp, fallbackStroke, style.borderWidth > 0
                ? style.borderWidth : fallbackDp);
    }

    /**
     * 弹窗统一底：跟概览页的统计卡一个模子 —— 玻璃白底 + 主色低透明发光
     * 描边 + 24dp 大圆角。所有 AlertDialog 的背景都走这里，保证弹窗和
     * 页面卡片长得像一家人。
     */
    /**
     * 给任意 AlertDialog 套统一白卡外观（静态版，给没有 Ui 实例的工具类用）。
     *
     * <p>幂等：内部用 setOnShowListener，所以必须在 show() 之前调用；
     * 重复调用只会覆盖同一个监听。
     */
    static void style(android.content.Context ctx, android.app.AlertDialog dlg) {
        if (ctx == null || dlg == null) {
            return;
        }
        final Ui ui = new Ui(ctx);
        dlg.setOnShowListener(d -> {
            try {
                if (dlg.getWindow() != null) {
                    dlg.getWindow().setBackgroundDrawable(ui.dialogBg());
                    dlg.getWindow().setDimAmount(0.5f);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * 弹窗底：和卡片同一套（白底 + 15% 发丝边 + div 大圆角）。
     *
     * <p>以前是 SURFACE_CONTAINER_LOW(#F7F8FA) + 中性描边，在浅灰页面底上
     * 几乎和背景同色，弹窗像浮不起来（用户反馈「弹窗和主题不搭」）。
     */
    GradientDrawable dialogBg() {
        int fill = M3.dark(ctx) ? c[M3.SURFACE_CONTAINER_HIGH]
                : c[M3.SURFACE_CONTAINER_LOWEST];
        // 仪器盘：面板是一块「机加工过的边」——上下渐变 #222322→#191A19，
        // 1dp 白 9% 发丝边，无阴影。厚薄全靠那道边，而不是投影。
        if (style.console) {
            GradientDrawable d = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{c[M3.SURFACE_CONTAINER_HIGH], c[M3.SURFACE_CONTAINER_LOW]});
            d.setCornerRadius(dp(style.cardRadius));
            d.setStroke(Math.max(1, dp(1f)), c[M3.OUTLINE_VARIANT]);
            return d;
        }
        int hair = M3.dark(ctx) ? c[M3.OUTLINE_VARIANT]
                : ((c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x26000000);
        return roundStroke(fill, style.cardRadius, hair, 1f);
    }

    /** 弹窗文字按钮统一底：透明底 + 主色细描边胶囊（点起来像一颗卡）。 */
    GradientDrawable dialogBtnBg() {
        int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
        return roundStroke(0x00000000, 999f, stroke, 1.2f);
    }

    /** 给一个可点卡片挂上发光底 + 悬浮阴影。 */
    void glowCard(View v, GradientDrawable bg) {
        v.setBackground(bg);
        if (style.elevationDp > 0) {
            v.setElevation(dp(style.elevationDp * 0.75f));
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                v.setOutlineAmbientShadowColor(0x22000000);
                v.setOutlineSpotShadowColor(0x33000000);
            }
        } else {
            v.setElevation(0);
        }
    }

    /** 卡片底：surface container low + 1dp outline variant 描边。 */
    /**
     * 卡片底：圆角填充 + 顶左高光棱 + 同色焦散底影。
     *
     * <p>返回类型从 {@link GradientDrawable} 放宽到 {@link Drawable}，
     * 因为高光棱需要自己画（GradientDrawable 只能画一圈均匀描边，
     * 做不出「顶边亮底边暗」的单侧入射光）。调用方都是 setBackground()，
     * 不关心具体类型。
     */
    Drawable cardBg() {
        // 卡片填充：浅色主题比页面亮一档（页面 SURFACE_CONTAINER_LOW、卡片 LOWEST
        // = 纯白），深色主题比页面亮一档（页面 SURFACE、卡片 CONTAINER_HIGH）。
        // 这样层次来自明度而不是描边，一屏十几张卡片也不会糊成一片线框。
        int fill = M3.dark(ctx) ? c[M3.SURFACE_CONTAINER_HIGH]
                : c[M3.SURFACE_CONTAINER_LOWEST];
        // 仪器盘：面板是一块「机加工过的边」——上下渐变 #222322→#191A19，
        // 1dp 白 9% 发丝边，无阴影。厚薄全靠那道边，而不是投影。
        if (style.console) {
            GradientDrawable d = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{c[M3.SURFACE_CONTAINER_HIGH], c[M3.SURFACE_CONTAINER_LOW]});
            d.setCornerRadius(dp(style.cardRadius));
            d.setStroke(Math.max(1, dp(1f)), c[M3.OUTLINE_VARIANT]);
            return d;
        }
        // 天光这类「无描边」主题：只靠填充色差 + 阴影把卡片从页面底上分出来，
        // 和设计稿 magpie-fi.html 的 .card 一致（那里只有 box-shadow，没有 border）。
        // 高光棱与焦散影的取值：浅色主题用纯白高光（模拟斜上方打光），
        // 深色主题用极淡冷白（深底上纯白会过曝）；焦散影取同色系最深一档，
        // 8~10% 透明度，太浓会像脏污。
        boolean dark = M3.dark(ctx);
        // 深色主题：卡片比页面亮一档，高光是主要层次来源，用 0x2E（之前 0x18 太淡，
        //   截图里完全看不出边缘）。
        // 浅色主题：卡片是纯白，白高光在纯白上等于没画 —— 浅色的层次交给
        //   下方的三层柔和阴影，高光只留极弱一层（0x1A）当作上边缘的收边。
        int hi = dark ? 0x2EFFFFFF : 0x1AFFFFFF;
        // 焦散影：浅色用带蓝的灰（0x1B2A40）而不是死灰 —— 在暖屏上死灰会发脏。
        int ca = dark ? 0x40000000 : 0x1E1B2A40;
        if (!style.cardBorder) {
            // 天光这类「无描边」主题：原来只靠明度差分层，卡片和背景在最亮
            // 屏幕下会糊在一起。现在加一道顶左高光 + 一层淡焦散影，
            // 不用画边框也能把卡片边缘交代清楚。
            return new GlassCardDrawable(dp(style.cardRadius), fill, hi, ca, 0, 0f,
                    dp(1f), dp(SHADOW_INSET_DP));
        }
        if (style.borderWidth <= 0) {
            // 柔和主题：纯白填充 + 一圈极淡的发丝描边。
            // 为什么还要描边：动态取色的页面底和纯白卡片在不同屏幕/亮度下
            // 对比度差很多，只靠明度会出现「卡片和背景糊一起」（用户实测反馈）。
            // 8% 的 on-surface 几乎看不见线，但能保证边缘始终分得开。
            int hair = (c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x26000000;
            return new GlassCardDrawable(dp(style.cardRadius), fill, hi, ca,
                    hair, Math.max(1f, dp(1f)), dp(1f), dp(SHADOW_INSET_DP));
        }
        if (design) {
            // 玻璃：主色低透明描边，边缘像在发光
            int stroke = (c[M3.PRIMARY] & 0x00FFFFFF) | 0x52000000;
            return new GlassCardDrawable(dp(style.cardRadius), fill, hi, ca,
                    stroke, dp(style.borderWidth), dp(1f), dp(SHADOW_INSET_DP));
        }
        // 其它：中性发丝线
        return new GlassCardDrawable(dp(style.cardRadius), fill, hi, ca,
                c[M3.OUTLINE_VARIANT], dp(style.borderWidth), dp(1f), dp(SHADOW_INSET_DP));
    }

    /** 点得动的卡片：叠一层涟漪。 */
    void clickable(View v, GradientDrawable bg) {
        pressable(v, bg, rippleOn(bg));
    }

    /**
     * 可点元素的统一入口：涟漪（按圆角裁剪）+ 按压缩放。
     *
     * <p>老实现有三个问题，一并修掉：
     * <ol>
     *   <li>涟漪色固定 0x22，浅色主题下几乎看不见 —— 靠 {@link #rippleOn} 按底色调</li>
     *   <li>mask 传 null，涟漪不按圆角裁剪，会溢出到卡片圆角外面</li>
     *   <li>只覆盖了 32 处，全项目 224 处监听大部分没有反馈</li>
     * </ol>
     */
    /**
     * 给整棵视图树里所有「已可点击但没有触摸反馈」的 View 补上按压缩小。
     *
     * <p><b>为什么需要这个</b>：全项目 224 处 setOnClickListener，靠人工逐个
     * 包一层只覆盖了 47 处。剩下的按钮点下去毫无反应 —— 用户的原话是
     * 「像点在一个画上去的图上」。与其一处处改（改了还会漏），不如在 View 树
     * 层面兜一次底：凡是 clickable 且没有 OnTouchListener 的，全部挂缩放。
     *
     * <p><b>不动已有的</b>：已经设过 OnTouchListener 的（拖动、长按菜单、
     * 自定义手势）一律跳过，否则会把人家的监听顶掉。
     *
     * <p>调用时机：页面内容重建之后。遍历一次几百个 View 约 1~2ms，可以接受。
     *
     * @param root 遍历起点，通常是页面根容器
     */
    /**
     * 图标按钮的圆形涟漪背景（有界，不外扩）。
     *
     * <p><b>为什么不用 selectableItemBackgroundBorderless</b>：那是无界的，
     * 涟漪按 View 对角线扩散、会超出边界。贴着屏幕右边缘的按钮（顶栏 ⋮）
     * 就变成一个被切掉大半的灰色大圆，很难看。
     *
     * <p>这里用 OVAL 遮罩把涟漪锁在按钮范围内，颜色取主题 ON_SURFACE
     * 的 12%，和整体配色一致。
     */
    android.graphics.drawable.Drawable iconButtonBg() {
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x00000000);          // 静止时透明

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(0xFFFFFFFF);

        int ripple = (c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x1F000000;
        return new RippleDrawable(ColorStateList.valueOf(ripple), circle, mask);
    }

    void autoPressScale(android.view.View root) {
        if (root == null) {
            return;
        }
        // 只跳过「自己再挂一次」，不能整棵子树一起 return ——
        // 原来这里直接 return，一个已标记的可点容器（卡片、弹层行）会把
        // 后来新增的子按钮全部漏掉：刷新一次之后新加的按钮就没反馈了。
        boolean alreadyMarked = root.getTag(R.id.tag_press_scale) != null;
        if (!alreadyMarked && root.isClickable() && !hasTouchListener(root)) {
            root.setTag(R.id.tag_press_scale, Boolean.TRUE);
            // 按尺寸分档：大块（卡片、列表行、弹层行）缩 2% 就够，
            // 缩 13% 会像被捏扁；小按钮/胶囊才用 13%。
            // 大块也不震 —— 在列表里每按一张卡都震会很烦。
            final int w = root.getWidth();
            final int h = root.getHeight();
            final boolean big = (w > 0 && h > 0 && Math.min(w, h) > dp(72))
                    || root instanceof android.view.ViewGroup;
            if (big) {
                Motion.pressQuiet(root, 0.98f);
            } else {
                Motion.press(root, Motion.PRESS_SCALE, true);
            }
        }
        // 无论自己是否已标记，都要继续往下遍历
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                autoPressScale(g.getChildAt(i));
            }
        }
    }

    /**
     * 兜底：递归清掉子 View 的 pressed 态和残留缩放。
     *
     * <p>任何路径没收到的 UP/CANCEL 都会让 View 停在按下状态（灰色 + 缩小）。
     * 正常情况由 PullToRefresh 补发 CANCEL 解决；这里再加一层，
     * 在刷新完成、页面重建时统一复位，保证不会永久卡住。
     */
    void resetPressState(android.view.View root) {
        if (root == null) {
            return;
        }
        if (root.isPressed()) {
            root.setPressed(false);
        }
        if (root.getScaleX() != 1f || root.getScaleY() != 1f) {
            root.animate().cancel();
            root.setScaleX(1f);
            root.setScaleY(1f);
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                resetPressState(g.getChildAt(i));
            }
        }
    }

    private static boolean traceLogged;

    /** View 有没有设过 OnTouchListener（反射取，公开 API 查不到）。 */
    private static boolean hasTouchListener(android.view.View v) {
        try {
            java.lang.reflect.Field f = android.view.View.class
                    .getDeclaredField("mListenerInfo");
            f.setAccessible(true);
            Object info = f.get(v);
            if (info == null) {
                return false;
            }
            java.lang.reflect.Field t = info.getClass()
                    .getDeclaredField("mOnTouchListener");
            t.setAccessible(true);
            return t.get(info) != null;
        } catch (Throwable t) {
            // 反射失败（字段被改名的 ROM）就当成没有 listener：
            // 宁可重复挂一次缩放，也别让整页按钮都没反馈。
            // 记一次 trace，万一某台机器上出现「原有手势被顶掉」能查到这里。
            if (!traceLogged) {
                traceLogged = true;
                AppTrace.add("ui", "autoPressScale 反射失败，按无 listener 处理: "
                        + t.getClass().getSimpleName());
            }
            return false;
        }
    }

    void pressable(View v, GradientDrawable bg, int rippleColor) {
        if (v == null || bg == null) {
            return;
        }
        // mask 必须和背景同形状，涟漪才会被裁成圆角。用圆角矩形做遮罩。
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(bg.getCornerRadius());
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, mask));
        v.setClickable(true);
        v.setFocusable(true);
        // 打标记：autoPressScale 遍历时会跳过，否则挂两次动画会互相打断
        v.setTag(R.id.tag_press_scale, Boolean.TRUE);
        Motion.press(v);
    }

    /**
     * 按底色挑一个看得见的涟漪色。
     *
     * <p>深底上用白色涟漪、浅底上用深色涟漪 —— 一律 0x22 的 ON_SURFACE
     * 在白卡上根本看不出（这就是「点了没反应」的主要原因之一）。
     *
     * @param bg 目标背景，用来判断深浅；可传 null（按当前主题取默认）
     */
    int rippleOn(GradientDrawable bg) {
        boolean darkBg = M3.dark(ctx);
        int base = darkBg ? 0xFFFFFFFF : (c[M3.ON_SURFACE] & 0x00FFFFFF);
        // 深色主题白涟漪 0x33、浅色主题深涟漪 0x1F —— 都比原来的 0x22 明显
        return base | (darkBg ? 0x33000000 : 0x1F000000);
    }

    /**
     * 把触摸热区撑大，视觉尺寸不变。
     *
     * <p>用于小于 48dp 的图标按钮（无障碍建议的最小可点尺寸）。
     * 用 TouchDelegate 在父容器范围内接管触摸，不改 padding、不改布局。
     */
    void expandTouch(final View v, final int extraDp) {
        if (v == null || extraDp <= 0) {
            return;
        }
        v.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            android.view.ViewParent p = view.getParent();
            if (!(p instanceof View)) {
                return;
            }
            View parent = (View) p;
            int dx = dp(extraDp);
            android.graphics.Rect hit = new android.graphics.Rect();
            view.getHitRect(hit);
            hit.left -= dx;
            hit.right += dx;
            hit.top -= dx;
            hit.bottom += dx;
            parent.setTouchDelegate(new android.view.TouchDelegate(hit, view));
        });
    }

    /**
     * 透明背景的可点元素（顶栏胶囊、底栏 tab、图标按钮）：用系统无边框涟漪。
     *
     * @param withScale 是否同时挂按压缩放。**已经有自己的 OnTouchListener 时
     *                  必须传 false** —— setOnTouchListener 会互相覆盖，
     *                  后设的把前一个顶掉（底栏 tab 的长按监听就是这种）。
     */
    void rippleForeground(View v, boolean withScale) {
        if (v == null) {
            return;
        }
        android.util.TypedValue tv = new android.util.TypedValue();
        if (ctx.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, tv, true)) {
            v.setForeground(ctx.getDrawable(tv.resourceId));
        }
        v.setClickable(true);
        if (withScale) {
            v.setTag(R.id.tag_press_scale, Boolean.TRUE);
            Motion.press(v);
        }
    }

    void rippleForeground(View v) {
        rippleForeground(v, true);
    }

    // ------------------------------------------------------------------
    // 卡片
    // ------------------------------------------------------------------

    LinearLayout card() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(cardBg());
        // 设计稿 panel-padding 是 18pt；其它主题维持 16。
        // 内容内边距 = 设计值 + 背景内缩量（背景主体比 View 小一圈，
        // 内容得跟着往里让，不然会压到阴影区显得贴边）。
        int ins = Math.round(dp(SHADOW_INSET_DP));
        int p = dp(style.console ? 18 : 16) + ins;
        box.setPadding(p, p + ins, p, p + ins * 2);
        // 投影不交给 elevation：卡片自己有白色背景，elevation 的阴影画在
        // 卡片下面会被背景完全遮住（实测加了一点都看不见）。
        // 现在由 GlassCardDrawable 在底部两侧画椭圆投影，见那边的注释。
        box.setElevation(0);
        return box;
    }

    /** 一张卡片，带外边距（左右 14dp、上下 5dp，拼出 10dp 的卡间距）。 */
    LinearLayout cardWithMargin() {
        LinearLayout box = card();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(GAP_16), dp(8), dp(GAP_16), dp(8));
        box.setLayoutParams(lp);
        return box;
    }

    // ------------------------------------------------------------------
    // 统一排版组件（所有设置页/实验室页共用，保证视觉一致）
    // ------------------------------------------------------------------

    /**
     * 带图标的卡片标题：图标底块 + 标题 + 一行说明。
     * 所有页面的卡片头都用这个，别各写各的。
     */
    View cardTitle(int iconRes, String title, String sub) {
        if (style.console) {
            return consoleCardTitle(iconRes, title, sub);
        }
        LinearLayout row = row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout iconBox = new LinearLayout(ctx);
        iconBox.setGravity(android.view.Gravity.CENTER);
        iconBox.setBackground(round(c[M3.SECONDARY_CONTAINER], 12));
        iconBox.addView(icon(iconRes, M3.ON_SECONDARY_CONTAINER, 17));
        // 30dp 而非 32dp：和参考实现对齐，行高 11dp×2 + 30 = 52dp，
        // 一行标题+副标题正好放下，比 32dp 更紧凑，列表整体不显松散。
        row.addView(iconBox, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        row.addView(texts, tlp);
        texts.addView(text(title, 14.5f, M3.ON_SURFACE, true));
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(sub, 11, M3.ON_SURFACE_VARIANT, false);
            s.setLayoutParams(matchWrap(2));
            texts.addView(s);
        }
        return row;
    }

    // ------------------------------------------------------------------
    // 仪器盘构件（Mint Aperture）
    // ------------------------------------------------------------------

    /**
     * 仪器盘的卡片标题：一个小号、宽字距的次要色标签，图标只剩单线。
     *
     * <p>设计稿里这是 Eyebrow（11pt / 700 / +2.4 字距），没有图标底块。
     * 中文没有大小写，「大写宽字距」翻成中文靠的是**小字号 + 中等字重 + 一点字距**，
     * 字距压到 0.06（中文再宽就散架）。
     */
    View consoleCardTitle(int iconRes, String title, String sub) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = row();
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        if (iconRes != 0) {
            android.widget.ImageView ic = icon(iconRes, M3.ON_SURFACE_VARIANT, 13);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(13), dp(13));
            ilp.rightMargin = dp(8);
            head.addView(ic, ilp);
        }
        TextView t = text(title, 11f, M3.ON_SURFACE_VARIANT, false);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        t.setLetterSpacing(0.06f);
        head.addView(t);
        box.addView(head);

        if (sub != null && !sub.isEmpty()) {
            TextView s = text(sub, 10.5f, M3.OUTLINE, false);
            s.setLetterSpacing(0.04f);
            s.setLayoutParams(matchWrap(5));
            box.addView(s);
        }
        return box;
    }

    /** 仪器盘的「标签在上、读数在下」小块：标签宽字距小号，读数等宽。 */
    View readout(String label, String value) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView l = text(label, 10f, M3.ON_SURFACE_VARIANT, false);
        l.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        l.setLetterSpacing(0.06f);
        box.addView(l);

        TextView v = text(value, 15f, M3.ON_SURFACE, false);
        v.setTypeface(android.graphics.Typeface.create("monospace",
                android.graphics.Typeface.NORMAL));
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setLayoutParams(matchWrap(4));
        box.addView(v);
        return box;
    }

    /** 仪器盘的发丝分割线：一行 1dp，色值就是面板边那层白 9%。 */
    View hairline() {
        View v = new View(ctx);
        v.setBackgroundColor(c[M3.OUTLINE_VARIANT]);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        v.setLayoutParams(lp);
        return v;
    }

    /** 页面顶部说明条：primary 容器色底 + 图标 + 说明文字（比灰字醒目又不吵）。 */
    View banner(int iconRes, String text) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = glowStroke(c[M3.PRIMARY_CONTAINER], 18f,
                c[M3.OUTLINE_VARIANT], 1f);
        box.setBackground(bg);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout head = row();
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        if (iconRes != 0) {
            head.addView(icon(iconRes, M3.ON_PRIMARY_CONTAINER, 18));
        }
        TextView t = text(text, 11.5f, M3.ON_PRIMARY_CONTAINER, false);
        t.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (iconRes != 0) {
            tlp.leftMargin = dp(8);
        }
        head.addView(t, tlp);
        box.addView(head);
        return box;
    }

    /**
     * 设置行：左边「标题 + 说明」，右边挂任意 view（开关/值胶囊/按钮）。
     * 行与行之间自带一条细分隔线（最后一行由调用方决定要不要）。
     */
    View settingRow(String label, String sub, View right) {
        LinearLayout row = row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(texts, tlp);
        texts.addView(text(label, 13, c[M3.ON_SURFACE], false));
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(sub, 10.5f, M3.ON_SURFACE_VARIANT, false);
            s.setLineSpacing(dp(1), 1f);
            s.setLayoutParams(matchWrap(2));
            texts.addView(s);
        }
        if (right != null) {
            row.addView(right);
        }
        return row;
    }

    /** 一条细分隔线（设置行之间用）。注意：与页面上带上下边距的 divider() 区分。 */
    View thinDivider() {
        View v = new View(ctx);
        v.setBackgroundColor(c[M3.OUTLINE_VARIANT]);
        v.setAlpha(0.5f);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    /** 可点的值胶囊：显示当前值，点一下改。 */
    TextView valuePill(String s) {
        TextView v = pill(s, M3.SURFACE_CONTAINER_HIGH, M3.ON_SURFACE);
        v.setPadding(dp(12), dp(4), dp(12), dp(4));
        v.setBackground(roundStroke(c[M3.SURFACE_CONTAINER_HIGH], 999f,
                c[M3.OUTLINE_VARIANT], 1f));
        return v;
    }

    /** 一个分组的标题（带图标的彩色小标题）。 */
    View groupTitle(int iconRes, String s) {
        LinearLayout row = row();
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(16), 0, dp(8));
        row.setLayoutParams(lp);
        if (iconRes != 0) {
            row.addView(icon(iconRes, M3.PRIMARY, 15));
            TextView t = text(s, SP_BODY_LG, M3.PRIMARY, true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            row.addView(t, tlp);
        } else {
            row.addView(text(s, SP_BODY_LG, M3.PRIMARY, true));
        }
        return row;
    }

    /** 纯文字区块标题：15sp 加粗 + 统一上/下间距，各页 section header 用它。 */
    TextView sectionHeader(String s) {
        TextView t = text(s, SP_TITLE, c[M3.ON_SURFACE], true);
        t.setLayoutParams(matchWrap(0));
        t.setPadding(0, dp(GAP_16), 0, dp(GAP_8));
        return t;
    }

    /** 一张设置卡（自带内外边距，直接塞内容）。 */
    LinearLayout settingCard() {
        LinearLayout c2 = card();
        LinearLayout.LayoutParams lp = matchWrap(10);
        c2.setLayoutParams(lp);
        c2.setPadding(dp(16), dp(12), dp(16), dp(12));
        return c2;
    }

    /** 卡片标题行：左边标题，右边可选的说明文字。 */
    LinearLayout cardHeader(String title, String trailing) {
        LinearLayout row = row();
        TextView t = text(title, 15, M3.ON_SURFACE, true);
        row.addView(t, weight(1));
        if (trailing != null && !trailing.isEmpty()) {
            TextView s = text(trailing, 12, M3.ON_SURFACE_VARIANT, false);
            row.addView(s);
        }
        return row;
    }

    // ------------------------------------------------------------------
    // 文字
    // ------------------------------------------------------------------

    TextView text(String s, float sp, int role, boolean bold) {
        return textColor(s, sp, c[role], bold);
    }

    /** 导航区专用：字号不跟系统字体（顶栏/底栏）。 */
    TextView textFixed(String s, float sp, int role, boolean bold) {
        return textColor0(s, sp, c[role], bold, true);
    }

    /**
     * 按直接的 ARGB 值造字。
     *
     * <p>{@link #text} 的第三个参数是「令牌下标」，不是颜色值 —— 把算好的颜色
     * 传进去会越界（踩过：闪退在 ArrayIndexOutOfBoundsException）。
     * 任何已经算出来的颜色都走这个方法。
     */
    TextView textColor(String s, float sp, int argb, boolean bold) {
        return textColor0(s, sp, argb, bold, false);
    }

    private TextView textColor0(String s, float sp, int argb, boolean bold, boolean fixed) {
        TextView t = new TextView(ctx);
        t.setText(s == null ? "" : s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, fixed ? spPxFixed(sp) : spPx(sp));
        t.setTextColor(argb);
        // 不要写 setTypeface(t.getTypeface(), BOLD)：getTypeface() 首次返回 null，
        // setTypeface(null, BOLD) 在部分 ROM（含 MIUI）上不会真的加粗，
        // 表现就是「同一行里一个大数字粗、另一个细」（用户实测反馈）。
        // 显式用 DEFAULT_BOLD，保证所有粗体字重一致。
        t.setTypeface(bold
                ? android.graphics.Typeface.DEFAULT_BOLD
                : android.graphics.Typeface.DEFAULT);
        t.setIncludeFontPadding(false);
        return t;
    }

    /**
     * 一个「大数字」TextView：字号和等宽都跟随主题。
     *
     * <p>tnum（tabular numbers）让每个数字占同样宽度，数字跳动时不会左右抖。
     * 只有紧凑主题开，经典主题保持原来的无衬线观感。
     */
    TextView bigNum(String s) {
        TextView t = text(s, style.bigNum, M3.ON_SURFACE, !style.console);
        if (style.console) {
            // 仪器盘的大数字是「刻在表盘上的读数」：细字重、等宽、轻微负字距。
            // 不用 bold——粗体会把它推回普通 SaaS 仪表盘的味道。
            t.setTypeface(android.graphics.Typeface.create("monospace",
                    android.graphics.Typeface.NORMAL));
            t.setLetterSpacing(-0.02f);
        }
        t.setSingleLine(true);
        t.setMaxLines(1);
        // 第3层：长数字自动缩字号，而不是截断成「14.6…」
        try {
            // 用 PX：SP 单位会被系统再乘一次 fontScale，等于放大两次
            int minPx = Math.round(spPx(14f));
            int maxPx = Math.max(minPx + 1, Math.round(spPx(style.bigNum)));
            t.setAutoSizeTextTypeUniformWithConfiguration(
                    minPx, maxPx, 1, TypedValue.COMPLEX_UNIT_PX);
        } catch (Throwable ignored) {
        }
        if (style.monoNum) {
            t.setFontFeatureSettings("tnum");
        }
        return t;
    }

    TextView title(String s) {
        return text(s, 20, M3.ON_SURFACE, true);
    }

    /** 小标题：页面里分组用的那种，全大写风格的灰字。 */
    TextView section(String s) {
        TextView t = text(s, 12, M3.ON_SURFACE_VARIANT, true);
        t.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(20), dp(16), dp(20), dp(4));
        t.setLayoutParams(lp);
        return t;
    }

    TextView mono(String s, float sp, int role) {
        TextView t = text(s, sp, role, false);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        return t;
    }

    // ------------------------------------------------------------------
    // 布局小工具
    // ------------------------------------------------------------------

    LinearLayout row() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    LinearLayout.LayoutParams matchWrap(int topDp) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(topDp);
        return lp;
    }

    View spacer(int hDp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(hDp)));
        return v;
    }

    View divider() {
        View v = new View(ctx);
        v.setBackgroundColor(design ? 0x00000000 : c[M3.OUTLINE_VARIANT]);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.topMargin = dp(GAP_8);
        lp.bottomMargin = dp(GAP_8);
        v.setLayoutParams(lp);
        return v;
    }

    /** 顶栏那种小胶囊标签。 */
    /** 统一动作胶囊：variant 0=主色实心 1=描边次操作 2=选中(主色) ; small 更小内边距/字号。 */
    LinearLayout actionButton(int iconRes, String text, int variant) {
        return actionButton(iconRes, text, variant, false);
    }

    LinearLayout actionButton(int iconRes, String text, int variant, boolean small) {
        return actionButton(iconRes, text, variant, small, -1);
    }

    /**
     * 带色相的动作按钮：variant 0 时用它自己的粉彩色（而不是统一主色）。
     *
     * <p>为什么需要：账号页那三个按钮（刷新/全部模型/全部展开）并排时如果
     * 全是同一个主色，看起来像一块色带；各自一个色相既好看也能靠颜色区分。
     *
     * @param hue {@link Pastel} 色相；-1 = 用原来的主色
     */
    LinearLayout actionButton(int iconRes, String text, int variant, boolean small, int hue) {
        LinearLayout b = new LinearLayout(ctx);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        int px = dp(small ? 10 : 13);
        int py = dp(small ? 6 : 7);
        b.setPadding(px, py, px, py);
        GradientDrawable bg;
        int fg;
        if (variant == 0) {
            // 主操作：浅底 + 主色文字。以前用 SECONDARY_CONTAINER，
            // 浅色主题下是浅灰蓝，看着像禁用态（用户反馈「刷新模型一直灰色」）。
            if (hue >= 0) {
                // 有指定色相：该色相的淡底 + 饱和文字
                bg = round(Pastel.fill(ctx, hue, 0x4A), 999);
                // 必须走 pressable 而不是裸 setBackground —— 之前这里直接
                // setBackground 然后 return，绕过了按压反馈，账号页那排彩色
                // 按钮（刷新模型/全部模型/添加供应商）点了完全没反应。
                pressable(b, bg, rippleOn(bg));
                if (iconRes != 0) {
                    android.widget.ImageView ic = icon(iconRes, M3.ON_SURFACE, small ? 14 : 15);
                    ic.setColorFilter(Pastel.fgFilter(ctx, hue));
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    ilp.rightMargin = dp(4);
                    b.addView(ic, ilp);
                }
                TextView tt = textColor(text, small ? 12f : 12.5f,
                        Pastel.fg(ctx, hue), true);
                tt.setSingleLine(true);
                b.addView(tt);
                return b;
            }
            bg = softFill(c[M3.PRIMARY_CONTAINER], 999);
            fg = M3.ON_PRIMARY_CONTAINER;
        } else if (variant == 2) {
            bg = round(c[M3.PRIMARY], 999);
            fg = M3.ON_PRIMARY;
        } else {
            bg = roundStroke(c[M3.SURFACE_CONTAINER_HIGH], 999, c[M3.OUTLINE_VARIANT], 1f);
            fg = M3.ON_SURFACE;
        }
        clickable(b, bg);
        if (iconRes != 0) {
            android.widget.ImageView ic = icon(iconRes, fg, small ? 14 : 15);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.rightMargin = dp(4);
            b.addView(ic, ilp);
        }
        TextView t = text(text, small ? 12f : 12.5f, fg, true);
        t.setSingleLine(true);
        b.addView(t);
        return b;
    }

    /** 统一禁用/启用动作胶囊（禁用 0.5 透明）。 */
    void setActionEnabled(android.view.View b, boolean enabled) {
        if (b != null) {
            b.setEnabled(enabled);
            b.setAlpha(enabled ? 1f : 0.5f);
        }
    }

    /**
     * 彩色胶囊：底和字都直接给 ARGB（不走令牌）。
     *
     * <p>用于需要色相区分的状态标签（签到、已签到这类），和 Pastel 体系配套。
     */
    TextView pillColor(String s, int bgArgb, int fgArgb) {
        TextView t = textColor(s, 13, fgArgb, true);
        t.setBackground(round(bgArgb, 999));
        int px = dp(16), py = dp(8);
        t.setPadding(px, py, px, py);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /**
     * 可点的胶囊（按钮用法）。标签用法请继续用 {@link #pill}。
     *
     * <p>不无差别给所有 pill 加涟漪：它们一半是「标签/状态徽章」，
     * 点了本来就没反应，加了波纹反而让人以为能点。
     */
    /**
     * 异步按钮的即时状态：点了立刻变「处理中…」并禁用，结束（成功或失败）
     * 一定恢复。
     *
     * <p>解决的是「点了到底生效没」—— 原来刷新模型、保存、检查更新这类按钮
     * 点击后到接口返回之间屏幕毫无变化，用户会连点三四次。
     *
     * <p>用 try/finally 保证恢复：某个分支忘了 return 也不会把按钮永久禁用。
     *
     * @param btn      按钮视图（TextView 才有文字可换）
     * @param busyText 处理中的文字，如「刷新中…」
     * @param task     后台任务，在主线程外执行
     */
    void runWithBusy(final android.view.View btn, final String busyText, final Runnable task) {
        if (btn == null || task == null) {
            return;
        }
        final CharSequence oldText = (btn instanceof TextView)
                ? ((TextView) btn).getText() : null;
        btn.setEnabled(false);
        btn.setAlpha(0.6f);
        if (btn instanceof TextView && busyText != null) {
            ((TextView) btn).setText(busyText);
        }
        final android.app.Activity act = (ctx instanceof android.app.Activity)
                ? (android.app.Activity) ctx : null;
        new Thread(() -> {
            try {
                task.run();
            } finally {
                Runnable restore = () -> {
                    btn.setEnabled(true);
                    btn.setAlpha(1f);
                    if (btn instanceof TextView && oldText != null) {
                        ((TextView) btn).setText(oldText);
                    }
                };
                if (act != null && !act.isFinishing()) {
                    act.runOnUiThread(restore);
                } else {
                    restore.run();
                }
            }
        }, "ui-busy").start();
    }

    TextView pillButton(String s, int bgRole, int fgRole) {
        TextView t = pill(s, bgRole, fgRole);
        // pill 的背景是 GradientDrawable，取出来重建一个带涟漪的
        android.graphics.drawable.Drawable bg = t.getBackground();
        if (bg instanceof GradientDrawable) {
            pressable(t, (GradientDrawable) bg, rippleOn((GradientDrawable) bg));
        } else {
            rippleForeground(t);
        }
        return t;
    }

    TextView pill(String s, int bgRole, int fgRole) {
        // 加大加饱满：字号 13、内边距 16/8（爸爸 2026-11-23 统一胶囊样式）
        TextView t = text(s, 13, fgRole, true);
        t.setBackground(round(c[bgRole], 999));
        int px = dp(16), py = dp(8);
        t.setPadding(px, py, px, py);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** 一个状态圆点。 */
    View dot(int colorRole, int sizeDp) {
        View v = new View(ctx);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(c[colorRole]);
        v.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        v.setLayoutParams(lp);
        return v;
    }

    // ------------------------------------------------------------------
    // 数字块
    // ------------------------------------------------------------------

    /**
     * 一个大数字 + 下面一行小字，用来铺「今日 token / 请求 / 费用」那排。
     * 四列并排时数字会自动缩字号，不会把卡片撑破。
     */
    View stat(String value, String label, int valueRole, float weight) {
        LinearLayout box = column();
        box.setGravity(Gravity.START);
        TextView v = text(value, 19, valueRole, true);
        v.setSingleLine(true);
        v.setMaxLines(1);
        TextView l = text(label, 11, M3.ON_SURFACE_VARIANT, false);
        l.setSingleLine(true);
        l.setLayoutParams(matchWrap(3));
        box.addView(v);
        box.addView(l);
        box.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return box;
    }

    /**
     * 大滑动开关（Material 风格的独立开关，不是 Switch 复合控件）。
     *
     * <p>长 52dp 高 30dp 的胶囊轨道 + 一个 24dp 圆钮，开=主色轨道钮在右，
     * 关=灰轨道钮在左。为什么自绘：系统的 Switch 字号大时轨道会被文字撑开，
     * 放在标题旁边比例也不对；这个小开关就是给「放在一行右侧」用的。
     */
    View toggleSwitch(boolean on) {
        final float R = 15f;          // 轨道半高
        LinearLayout track = new LinearLayout(ctx);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? c[M3.TERTIARY] : c[M3.OUTLINE_VARIANT]);
        bg.setCornerRadius(dp(R));
        track.setBackground(bg);
        int w = dp(52), h = dp(30);
        int pad = dp(3);
        track.setPadding(pad, pad, pad, pad);
        track.setGravity(on ? Gravity.END : Gravity.START);
        track.setClickable(true);
        track.setFocusable(true);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        // 涟漪裁成圆角
        android.graphics.drawable.RippleDrawable ripple = new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, bg);
        track.setBackground(ripple);
        track.setLayoutParams(lp);

        View knob = new View(ctx);
        GradientDrawable kb = new GradientDrawable();
        kb.setColor(0xFFFFFFFF);
        kb.setShape(GradientDrawable.OVAL);
        kb.setColor(on ? 0xFFFFFFFF : 0xFFF2F3F5);
        knob.setBackground(kb);
        knob.setElevation(dp(2));
        track.addView(knob, new LinearLayout.LayoutParams(dp(24), dp(24)));
        return track;
    }

    /** 带底色的数字块（bigStat 的卡片化版本）。 */
    View statTile(String value, String label, int bgRole, int fgRole) {
        LinearLayout box = column();
        box.setBackground(round(c[bgRole], 16));
        int p = dp(12);
        box.setPadding(p, p, p, p);
        TextView v = text(value, 22, fgRole, true);
        v.setSingleLine(true);
        TextView l = text(label, 11, fgRole, false);
        l.setAlpha(0.75f);
        l.setSingleLine(true);
        l.setLayoutParams(matchWrap(2));
        box.addView(v);
        box.addView(l);
        return box;
    }

    // ------------------------------------------------------------------
    // 进度条（额度用）
    // ------------------------------------------------------------------

    /**
     * 一条细进度条。remaining 是「还剩多少」（0..100）。剩余越低越危险，
     * 颜色从主色 → 三级色 → 错误色过渡，一眼能看出哪个账号快没了。
     */
    View quotaBar(double remaining) {
        return quotaBar(remaining, remaining);
    }

    /**
     * 一条细进度条，**进度和颜色分开**。
     *
     * <p>为什么需要两个参数：额度卡上写的是「剩余多少」，条却要画「已用多少」
     * （越满越危险）。只传一个数只能二选一，所以这里把“画多满”和“什么颜色”
     * 拆开：{@code fillPct} 是条的长度（0..100），{@code remainingPct} 只用来
     * 选颜色（快用完了变红）。
     */
    /**
     * 带固定高度的额度条（第三方页面移植过来的调用口径）。
     *
     * <p>heightDp 忽略：这里的条高一直跟着行高走，多传一个高度没有意义。
     * 保留这个重载只是为了不改上游调用点。
     */
    View quotaBar(double fillPct, double remainingPct, float heightDp) {
        return quotaBar(fillPct, remainingPct);
    }

    View quotaBar(double fillPct, double remainingPct) {
        LinearLayout wrapBox = new LinearLayout(ctx);
        wrapBox.setOrientation(LinearLayout.VERTICAL);
        wrapBox.setLayoutParams(matchWrap(8));

        // 只剩 0% 时不留一条空槽，直接给一个红圆点：比「一条灰槽」
        // 更能表达「这条额度已经用完了」。
        if (remainingPct <= 0 && fillPct <= 0) {
            View dot = new View(ctx);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(c[M3.ERROR]);
            dot.setBackground(gd);
            int sz = dp(7);
            wrapBox.addView(dot, new LinearLayout.LayoutParams(sz, sz));
            return wrapBox;
        }
        ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgress((int) Math.round(Math.max(0, Math.min(1, fillPct / 100.0)) * 1000));
        pb.setProgressTintList(ColorStateList.valueOf(quotaColor(remainingPct)));
        // 轨道底交给外层容器画（见下），这里保持透明，否则会盖住边框
        pb.setProgressBackgroundTintList(ColorStateList.valueOf(0x00000000));
        pb.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(7)));

        // 轨道：浅底 + 1dp 发丝边。
        // 只用 SURFACE_CONTAINER_HIGHEST 的话，在白卡上几乎和卡片同色，
        // 看不出「这条进度条到哪儿是满」——加一圈 15% 的描边就有明确的槽位。
        LinearLayout track = new LinearLayout(ctx);
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(5));
        tg.setColor(c[M3.SURFACE_CONTAINER_HIGH]);
        tg.setStroke(Math.max(1, dp(1)),
                (c[M3.ON_SURFACE] & 0x00FFFFFF) | 0x26000000);
        track.setBackground(tg);
        track.setPadding(dp(1), dp(1), dp(1), dp(1));
        track.addView(pb);
        wrapBox.addView(track);
        return wrapBox;
    }

    /**
     * 额度条颜色：按**剩余百分比**分四档。
     *
     * <pre>
     *   ≥75%  深绿（充足）
     *  50~75% 黄绿（还行）
     *  25~50% 琥珀（注意）
     *   1~25% 橙红（快没了）
     *      0  红（已耗尽，条会缩成一个红点）
     * </pre>
     *
     * 为什么中间两档要用 blend 而不是固定色：主题色是动态的，写死的黄/橙
     * 在某些主题下会和绿撞色；从 TERTIARY→QUOTA_WARN→ERROR 之间插值，
     * 任何主题下都能得到连续的「绿→黄→红」过渡。
     */
    int quotaColor(double remaining) {
        if (remaining <= 0) {
            return c[M3.ERROR];              // 耗尽：红
        }
        int green = c[M3.TERTIARY];
        int warn = c[M3.QUOTA_WARN];
        if (remaining < 30) {
            // 1~30%：深黄（比黄更偏橙，和下一档拉开区别）
            return blend(warn, c[M3.ERROR], 0.42f);
        }
        if (remaining < 60) {
            return warn;                     // 30~60%：黄
        }
        return green;                        // 60~100%：绿
    }

    // ------------------------------------------------------------------
    // 横向滑动条（额度卡、排行）
    // ------------------------------------------------------------------

    HorizontalScrollView hScroll(View content) {
        HorizontalScrollView h = new HorizontalScrollView(ctx);
        h.setHorizontalScrollBarEnabled(false);
        h.setClipToPadding(false);
        h.setPadding(dp(16), 0, dp(16), 0);
        // 默认会把焦点交给第一个子 View 并自动滚过去 —— 一排卡片就会自己
        // 滑到中间，看起来像左边被截掉了。整棵子树的焦点一律挡掉。
        h.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        h.setFocusable(false);
        h.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return h;
    }

    // ------------------------------------------------------------------
    // 迷你柱状图
    // ------------------------------------------------------------------

    /**
     * 用量趋势：一根根柱子，高度按最大值归一。
     *
     * <p>自己画比塞 30 个 View 便宜得多，也不怕窄屏。
     */
    static final class BarChart extends View {

        private float[] values = new float[0];
        private String[] labels = new String[0];
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int color, emptyColor, labelColor;
        private boolean showLabels;
        private float density;

        BarChart(Context ctx) {
            super(ctx);
            density = ctx.getResources().getDisplayMetrics().density;
            barPaint.setStyle(Paint.Style.FILL);
            emptyPaint.setStyle(Paint.Style.FILL);
            labelPaint.setTextSize(9f * density);
            labelPaint.setTextAlign(Paint.Align.CENTER);
        }

        void style(int barColor, int empty, int labels2) {
            color = barColor;
            emptyColor = empty;
            labelColor = labels2;
            barPaint.setColor(barColor);
            emptyPaint.setColor(empty);
            labelPaint.setColor(labels2);
        }

        void setData(float[] v, String[] l, boolean withLabels) {
            values = v == null ? new float[0] : v;
            labels = l == null ? new String[0] : l;
            showLabels = withLabels;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            setMeasuredDimension(w, Math.round((showLabels ? 92 : 70) * density));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (values.length == 0) {
                return;
            }
            float w = getWidth();
            float h = getHeight();
            float labelH = showLabels ? 14 * density : 0;
            float chartH = h - labelH;
            float gap = values.length > 24 ? 1f * density : 3f * density;
            float bw = Math.max(2f * density, (w - gap * (values.length - 1)) / values.length);
            float max = 0;
            for (float v : values) {
                max = Math.max(max, v);
            }
            if (max <= 0) {
                max = 1;
            }
            float radius = Math.min(bw / 2f, 4f * density);
            for (int i = 0; i < values.length; i++) {
                float left = i * (bw + gap);
                float ratio = values[i] / max;
                float bh = Math.max(2f * density, ratio * (chartH - 4 * density));
                r.set(left, chartH - bh, left + bw, chartH);
                barPaint.setColor(values[i] > 0 ? color : emptyColor);
                canvas.drawRoundRect(r, radius, radius, barPaint);
            }
            if (showLabels) {
                // 只画首、中、尾三个标签，多了挤成一团
                int[] idx = labels.length == 0 ? new int[0]
                        : new int[]{0, values.length / 2, values.length - 1};
                for (int i : idx) {
                    if (i < 0 || i >= labels.length || labels[i] == null) {
                        continue;
                    }
                    float cx = i * (bw + gap) + bw / 2f;
                    cx = Math.max(16 * density, Math.min(w - 16 * density, cx));
                    canvas.drawText(labels[i], cx, h - 2 * density, labelPaint);
                }
            }
        }
    }

    BarChart barChart() {
        BarChart b = new BarChart(ctx);
        b.style(c[M3.PRIMARY], c[M3.SURFACE_CONTAINER_HIGHEST], c[M3.ON_SURFACE_VARIANT]);
        return b;
    }

    // ------------------------------------------------------------------
    // 渐变面积折线图（设计稿那张）
    // ------------------------------------------------------------------

    /**
     * 平滑曲线 + 向下渐变填充的面积图，左侧带 Y 轴刻度与虚线网格。
     *
     * <p>用三次贝塞尔把相邻点连成平滑曲线（控制点取两点水平中点，
     * 这是最常用也最不容易过冲的做法），下面用 LinearGradient 从强调色
     * 渐隐到透明。
     */
    static final class AreaChart extends View {

        private float[] values = new float[0];
        private String[] labels = new String[0];
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** 复用的坐标数组（按需扩容，不每帧分配）。 */
        private float[] xsCache = new float[0];
        private float[] ysCache = new float[0];
        /** 复用的渐变，只在尺寸或颜色变化时重建。 */
        private android.graphics.LinearGradient fillShader;
        private float shaderW;
        private float shaderH;
        private int shaderColor;
        private final android.graphics.Path line = new android.graphics.Path();
        private final android.graphics.Path area = new android.graphics.Path();
        private int accent, grid, text, surface;
        private float density;
        private int selectedIndex = -1;
        private OnPointTap onPointTap;
        private float downX, downY, touchY;
        private boolean moved;
        private int tooltipIndex = -1;
        private TooltipSource tooltipSource;
        private java.util.function.IntFunction<String> headerForIndex;
        private final android.os.Handler touchHandler =
                new android.os.Handler(android.os.Looper.getMainLooper());
        private Runnable showTooltipRunnable;
        private android.widget.PopupWindow tooltipPopup;
        private android.view.View tooltipView;

        /** 浮层一行：彩色点 + 名称 + 值 + 小字副标题。 */
        public static final class Row {
            public final int color;
            public final String name;
            public final String value;
            public final String sub;

            public Row(int color, String name, String value, String sub) {
                this.color = color;
                this.name = name;
                this.value = value;
                this.sub = sub;
            }
        }

        public interface TooltipSource {
            java.util.List<Row> rowsFor(int index);
        }

        void setTooltipSource(TooltipSource l) {
            this.tooltipSource = l;
            invalidate();
        }

        void setHeaderText(java.util.function.IntFunction<String> headerForIndex) {
            this.headerForIndex = headerForIndex;
            invalidate();
        }

        public interface OnPointTap {
            void onTap(int index);
        }

        void setOnPointTap(OnPointTap l) {
            this.onPointTap = l;
        }

        void setSelectedIndex(int index) {
            this.selectedIndex = index;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    touchY = e.getY();
                    moved = false;
                    // 按住 120ms 才显示浮层；短促轻点不弹
                    showTooltipRunnable = () -> {
                        if (!moved && values.length > 0) {
                            tooltipIndex = nearestIndex(downX);
                            selectedIndex = tooltipIndex;
                            invalidate();
                            showTooltipPopup();
                        }
                    };
                    touchHandler.postDelayed(showTooltipRunnable, 120);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    float slop = android.view.ViewConfiguration.get(getContext())
                            .getScaledTouchSlop();
                    if (Math.abs(e.getX() - downX) > slop
                            || Math.abs(e.getY() - downY) > slop) {
                        moved = true;
                        cancelTooltip();
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                    } else if (tooltipPopup != null && tooltipPopup.isShowing()) {
                        // 按住后左右滑：切换 bucket 并更新浮窗
                        int ni = nearestIndex(e.getX());
                        if (ni >= 0 && ni != tooltipIndex) {
                            tooltipIndex = ni;
                            selectedIndex = ni;
                            touchY = e.getY();
                            invalidate();
                            showTooltipPopup();
                        }
                    }
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    moved = true;
                    cancelTooltip();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    cancelTooltip();
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        private void cancelTooltip() {
            closeTooltipPopup();
            if (showTooltipRunnable != null) {
                touchHandler.removeCallbacks(showTooltipRunnable);
                showTooltipRunnable = null;
            }
            if (tooltipIndex != -1 || selectedIndex != -1) {
                tooltipIndex = -1;
                selectedIndex = -1;
                invalidate();
            }
        }

        private int nearestIndex(float x) {
            int n = values.length;
            if (n <= 0) {
                return -1;
            }
            float padL = 26 * density, padR = 8 * density;
            float cw = getWidth() - padL - padR;
            if (cw <= 0) {
                return -1;
            }
            if (n == 1) {
                return 0;
            }
            float step = cw / (n - 1);
            int idx = Math.round((x - padL) / step);
            return Math.max(0, Math.min(n - 1, idx));
        }

        AreaChart(Context ctx) {
            super(ctx);
            density = ctx.getResources().getDisplayMetrics().density;
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(2f * density);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(1f);
            gridPaint.setPathEffect(new android.graphics.DashPathEffect(
                    new float[]{3f * density, 4f * density}, 0));
            textPaint.setTextSize(9f * density);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            dotPaint.setStyle(Paint.Style.FILL);
        }

        void style(int accentColor, int gridColor, int textColor, int surfaceColor) {
            accent = accentColor;
            grid = gridColor;
            text = textColor;
            surface = surfaceColor;
            linePaint.setColor(accentColor);
            gridPaint.setColor(gridColor);
            textPaint.setColor(textColor);
            dotPaint.setColor(accentColor);
            invalidate();
        }

        void setData(float[] v, String[] l) {
            values = v == null ? new float[0] : v;
            labels = l == null ? new String[0] : l;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec),
                    Math.round(150 * density));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float padL = 26 * density, padR = 8 * density;
            float padT = 10 * density, padB = 18 * density;
            float cw = w - padL - padR, ch = h - padT - padB;
            if (cw <= 0 || ch <= 0) {
                return;
            }

            // ---- Y 轴刻度与虚线网格（0 / 25% / 50% / 75% / 100%）----
            float max = 0;
            for (float v : values) {
                max = Math.max(max, v);
            }
            if (max <= 0) {
                max = 1;
            }
            for (int i = 0; i <= 4; i++) {
                float y = padT + ch * i / 4f;
                canvas.drawLine(padL, y, w - padR, y, gridPaint);
                float val = max * (4 - i) / 4f;
                canvas.drawText(shortNum(val), padL - 4 * density,
                        y + 3 * density, textPaint);
            }

            if (values.length == 0) {
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("暂无数据", w / 2f, padT + ch / 2f, textPaint);
                textPaint.setTextAlign(Paint.Align.RIGHT);
                return;
            }

            // ---- 计算各点坐标 ----
            int n = values.length;
            float step = n > 1 ? cw / (n - 1) : 0;
            // 复用数组：原来每次 onDraw 都 new 两个 float[n]，
            // 选中态拖动 tooltip 时每帧都分配
            if (xsCache.length < n) {
                xsCache = new float[n];
                ysCache = new float[n];
            }
            float[] xs = xsCache;
            float[] ys = ysCache;
            for (int i = 0; i < n; i++) {
                xs[i] = padL + step * i;
                ys[i] = padT + ch * (1f - values[i] / max);
            }

            // ---- 平滑曲线 ----
            line.reset();
            line.moveTo(xs[0], ys[0]);
            for (int i = 1; i < n; i++) {
                float mx = (xs[i - 1] + xs[i]) / 2f;
                line.cubicTo(mx, ys[i - 1], mx, ys[i], xs[i], ys[i]);
            }

            // ---- 面积填充（从曲线到底部）----
            area.reset();
            area.addPath(line);
            area.lineTo(xs[n - 1], padT + ch);
            area.lineTo(xs[0], padT + ch);
            area.close();
            if (fillShader == null || shaderW != w || shaderH != h
                    || shaderColor != accent) {
                fillShader = new android.graphics.LinearGradient(
                        0, padT, 0, padT + ch,
                        (accent & 0x00FFFFFF) | 0x55000000,
                        (accent & 0x00FFFFFF) | 0x00000000,
                        android.graphics.Shader.TileMode.CLAMP);
                shaderW = w;
                shaderH = h;
                shaderColor = accent;
            }
            fillPaint.setShader(fillShader);
            canvas.drawPath(area, fillPaint);
            fillPaint.setShader(null);

            // ---- 曲线 ----
            canvas.drawPath(line, linePaint);

            // ---- 选中态：竖线 + 高亮点 ----
            if (selectedIndex >= 0 && selectedIndex < n) {
                Paint sel = selPaint;
                sel.setStyle(Paint.Style.STROKE);
                sel.setStrokeWidth(1.5f * density);
                sel.setColor((accent & 0x00FFFFFF) | 0x66000000);
                canvas.drawLine(xs[selectedIndex], padT, xs[selectedIndex], padT + ch, sel);
                dotPaint.setColor(accent);
                canvas.drawCircle(xs[selectedIndex], ys[selectedIndex], 4.5f * density, dotPaint);
                dotPaint.setColor(surface);
                canvas.drawCircle(xs[selectedIndex], ys[selectedIndex], 1.8f * density, dotPaint);
                dotPaint.setColor(accent);
            }

            // ---- 末端高亮点 ----
            if (n > 0) {
                canvas.drawCircle(xs[n - 1], ys[n - 1], 3.5f * density, dotPaint);
                dotPaint.setColor(surface);
                canvas.drawCircle(xs[n - 1], ys[n - 1], 1.6f * density, dotPaint);
                dotPaint.setColor(accent);
            }

            // ---- X 轴标签：首 / 中 / 尾 ----
            if (labels.length > 0) {
                textPaint.setTextAlign(Paint.Align.CENTER);
                int[] idx = {0, n / 2, n - 1};
                for (int i : idx) {
                    if (i < 0 || i >= labels.length || labels[i] == null) {
                        continue;
                    }
                    float cx = Math.max(20 * density, Math.min(w - 20 * density, xs[i]));
                    canvas.drawText(labels[i], cx, h - 4 * density, textPaint);
                }
                textPaint.setTextAlign(Paint.Align.RIGHT);
            }
        }

        /** 用 PopupWindow 悬浮显示卡片（可浮到图表外），彻底避开手指。 */
        private void showTooltipPopup() {
            if (tooltipIndex < 0 || tooltipSource == null) {
                return;
            }
            java.util.List<Row> rows;
            try {
                rows = tooltipSource.rowsFor(tooltipIndex);
            } catch (Throwable t) {
                rows = null;
            }
            String header = null;
            try {
                if (headerForIndex != null) {
                    header = headerForIndex.apply(tooltipIndex);
                }
            } catch (Throwable ignored) {
            }
            if (header != null && header.matches("\\d{1,2}")) {
                header = header + ":00";
            }
            if ((rows == null || rows.isEmpty()) && (header == null || header.isEmpty())) {
                return;
            }
            if (rows == null) {
                rows = new java.util.ArrayList<>();
            }
            tooltipView = buildTooltipView(header, rows);
            int wSpec = android.view.View.MeasureSpec.makeMeasureSpec(
                    getWidth() - (int) (8 * density), android.view.View.MeasureSpec.AT_MOST);
            int hSpec = android.view.View.MeasureSpec.makeMeasureSpec(0,
                    android.view.View.MeasureSpec.UNSPECIFIED);
            tooltipView.measure(wSpec, hSpec);
            int cw = tooltipView.getMeasuredWidth();
            int chh = tooltipView.getMeasuredHeight();

            int[] loc = new int[2];
            getLocationOnScreen(loc);
            int n = values.length;
            float padL = 26 * density, padR = 8 * density;
            float cwChart = getWidth() - padL - padR;
            float px = padL + (n > 1 ? cwChart * tooltipIndex / (n - 1f) : cwChart / 2f);
            int screenTouchY = loc[1] + (int) touchY;
            int screenX = loc[0] + (int) px - cw / 2;
            int minX = loc[0] + (int) (4 * density);
            int maxX = loc[0] + getWidth() - cw - (int) (4 * density);
            screenX = Math.max(minX, Math.min(maxX, screenX));
            // y 的边界用「屏幕可见区」，不是图表区域——允许浮窗画到图表外（盖住上方卡片）
            android.graphics.Rect vis = new android.graphics.Rect();
            getWindowVisibleDisplayFrame(vis);
            int topLimit = vis.top + (int) (4 * density);
            int bottomLimit = vis.bottom - (int) (4 * density);
            int y = screenTouchY - chh - (int) (24 * density);
            if (y < topLimit) {
                y = screenTouchY + (int) (24 * density);   // 上方不够 → 放下方
            }
            if (y + chh > bottomLimit) {
                y = bottomLimit - chh;
            }
            if (y < topLimit) {
                y = topLimit;
            }
            if (tooltipPopup == null) {
                tooltipPopup = new android.widget.PopupWindow(tooltipView, cw, chh);
                tooltipPopup.setBackgroundDrawable(null);
                tooltipPopup.setOutsideTouchable(false);
                tooltipPopup.setFocusable(false);
                tooltipPopup.setTouchable(false);
                tooltipPopup.setAnimationStyle(0);
                try {
                    tooltipPopup.setElevation(8 * density);
                } catch (Throwable ignored) {
                }
            } else {
                tooltipPopup.setContentView(tooltipView);
                tooltipPopup.setWidth(cw);
                tooltipPopup.setHeight(chh);
            }
            try {
                if (tooltipPopup.isShowing()) {
                    tooltipPopup.update(screenX, y, cw, chh);
                } else {
                    tooltipPopup.showAtLocation(this,
                            android.view.Gravity.NO_GRAVITY, screenX, y);
                }
            } catch (Throwable ignored) {
            }
        }

        private void closeTooltipPopup() {
            try {
                if (tooltipPopup != null && tooltipPopup.isShowing()) {
                    tooltipPopup.dismiss();
                }
            } catch (Throwable ignored) {
            }
            tooltipPopup = null;
            tooltipView = null;
        }

        @Override
        protected void onDetachedFromWindow() {
            // 长按后 120ms 才弹浮窗；这期间切页/返回的话，延迟任务还在，
            // 会对着已经离开窗口的图表 show —— 先把它撤掉。
            try {
                if (touchHandler != null && showTooltipRunnable != null) {
                    touchHandler.removeCallbacks(showTooltipRunnable);
                }
            } catch (Throwable ignored) {
            }
            closeTooltipPopup();
            super.onDetachedFromWindow();
        }

        /** 构造浮窗卡片视图（时间 / 各模型 / 合计），全用当前 paint 颜色。 */
        private android.view.View buildTooltipView(String header, java.util.List<Row> rows) {
            android.widget.LinearLayout box = new android.widget.LinearLayout(getContext());
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            int pad = (int) (10 * density);
            box.setPadding(pad, pad, pad, pad);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(surface);
            bg.setCornerRadius(10 * density);
            bg.setStroke(Math.max(1, (int) density), grid);
            box.setBackground(bg);

            if (header != null && !header.isEmpty()) {
                android.widget.TextView ht = new android.widget.TextView(getContext());
                ht.setText(header);
                ht.setTextColor(text);
                ht.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11.5f);
                ht.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                ht.setPadding(0, 0, 0, (int) (4 * density));
                box.addView(ht);
            }
            if (rows.isEmpty()) {
                android.widget.TextView et = new android.widget.TextView(getContext());
                et.setText("暂无明细");
                et.setTextColor(text);
                et.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10f);
                box.addView(et);
                return box;
            }
            android.widget.LinearLayout lastRow = null;
            for (Row r : rows) {
                android.widget.LinearLayout row = new android.widget.LinearLayout(getContext());
                row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, (int) (3 * density), 0, (int) (3 * density));

                android.view.View dot = new android.view.View(getContext());
                GradientDrawable dd = new GradientDrawable();
                dd.setShape(GradientDrawable.OVAL);
                dd.setColor(r.color == 0 ? accent : r.color);
                dot.setBackground(dd);
                android.widget.LinearLayout.LayoutParams dlp =
                        new android.widget.LinearLayout.LayoutParams(
                                (int) (8 * density), (int) (8 * density));
                dlp.rightMargin = (int) (7 * density);
                row.addView(dot, dlp);

                android.widget.LinearLayout texts =
                        new android.widget.LinearLayout(getContext());
                texts.setOrientation(android.widget.LinearLayout.VERTICAL);
                android.widget.LinearLayout.LayoutParams tlp =
                        new android.widget.LinearLayout.LayoutParams(
                                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                row.addView(texts, tlp);
                android.widget.TextView nm = new android.widget.TextView(getContext());
                nm.setText(r.name == null ? "" : r.name);
                nm.setTextColor(text);
                nm.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
                texts.addView(nm);
                if (r.sub != null && !r.sub.isEmpty()) {
                    android.widget.TextView sb = new android.widget.TextView(getContext());
                    sb.setText(r.sub);
                    sb.setTextColor(text);
                    sb.setAlpha(0.7f);
                    sb.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9f);
                    texts.addView(sb);
                }
                android.widget.TextView val = new android.widget.TextView(getContext());
                val.setText(r.value == null ? "" : r.value);
                val.setTextColor(accent);
                val.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                val.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 10.5f);
                android.widget.LinearLayout.LayoutParams vlp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                vlp.leftMargin = (int) (10 * density);
                row.addView(val, vlp);
                box.addView(row);
                lastRow = row;
            }
            android.view.View divider = new android.view.View(getContext());
            GradientDrawable dg = new GradientDrawable();
            dg.setColor(grid);
            divider.setBackground(dg);
            android.widget.LinearLayout.LayoutParams dglp =
                    new android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) density));
            dglp.topMargin = (int) (4 * density);
            dglp.bottomMargin = (int) (2 * density);
            box.addView(divider, dglp);
            return box;
        }

        /** 在被按点上方画一张小卡片（圆角 10dp + 底色 + 1dp 描边），左右 clamp 不出界。 */
        private void drawTooltip(Canvas canvas, float px, float py,
                                 float padL, float padR, float padT, float ch, float w,
                                 float touchY, float totalH) {
            java.util.List<Row> rows;
            try {
                rows = tooltipSource.rowsFor(tooltipIndex);
            } catch (Throwable t) {
                rows = null;
            }
            String header = null;
            try {
                if (headerForIndex != null) {
                    header = headerForIndex.apply(tooltipIndex);
                }
            } catch (Throwable ignored) {
            }
            // 按小时：header 只有 "14" 时补成 "14:00"
            if (header != null && header.matches("\\d{1,2}")) {
                header = header + ":00";
            }
            if ((rows == null || rows.isEmpty()) && (header == null || header.isEmpty())) {
                return;
            }
            if (rows == null) {
                rows = new java.util.ArrayList<>();
            }
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(text);
            tp.setTextSize(10.5f * density);
            tp.setTextAlign(Paint.Align.LEFT);
            Paint vp = new Paint(tp);
            vp.setColor(accent);
            vp.setFakeBoldText(true);
            vp.setTextAlign(Paint.Align.RIGHT);
            Paint sp = new Paint(tp);
            sp.setTextSize(8.5f * density);
            sp.setColor(text);
            sp.setAlpha(0xCC);

            int maxRows = Math.min(rows.size(), 7);
            float padIn = 7 * density;
            float rowH = 15 * density;
            float subH = 11 * density;
            float cardW = 0;
            float[] nameW = new float[maxRows];
            float[] subW = new float[maxRows];
            float[] valW = new float[maxRows];
            for (int i = 0; i < maxRows; i++) {
                Row r = rows.get(i);
                nameW[i] = tp.measureText(r.name == null ? "" : r.name);
                subW[i] = r.sub == null ? 0 : sp.measureText(r.sub);
                valW[i] = vp.measureText(r.value == null ? "" : r.value);
                float rw = 8 * density + 6 * density
                        + Math.max(nameW[i], subW[i]) + 12 * density + valW[i];
                cardW = Math.max(cardW, rw);
            }
            if (header != null && !header.isEmpty()) {
                Paint hp = new Paint(tp);
                hp.setFakeBoldText(true);
                hp.setTextSize(11f * density);
                cardW = Math.max(cardW, hp.measureText(header) + 8 * density + 6 * density);
            }
            cardW += padIn * 2;
            float maxW = w - padL - padR;
            cardW = Math.min(cardW, maxW);
            float cardH = padIn * 2;
            if (header != null && !header.isEmpty()) {
                cardH += 16 * density;
            }
            if (rows.isEmpty()) {
                cardH += 15 * density;
            }
            for (int i = 0; i < maxRows; i++) {
                boolean hasSub = rows.get(i).sub != null && !rows.get(i).sub.isEmpty();
                cardH += rowH + (hasSub ? subH : 0);
            }
            float left = px - cardW / 2f;
            left = Math.max(padL, Math.min(w - padR - cardW, left));
            // 手指在上半部 → 卡片画下半部（距底8dp）；在下半部 → 画上半部（距顶8dp）
            float top;
            if (touchY < totalH / 2f) {
                top = totalH - 8 * density - cardH;
                if (top < touchY + 40 * density) {
                    top = touchY + 40 * density;
                }
                top = Math.min(top, totalH - 8 * density - cardH);
            } else {
                top = 8 * density;
                if (top + cardH > touchY - 40 * density) {
                    top = touchY - 40 * density - cardH;
                }
                top = Math.max(top, 8 * density);
            }
            top = Math.max(top, 2 * density);
            android.graphics.RectF rect = new android.graphics.RectF(
                    left, top, left + cardW, top + cardH);
            Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor(surface);
            canvas.drawRoundRect(rect, 10 * density, 10 * density, cardPaint);
            Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(1 * density);
            strokePaint.setColor(grid);
            canvas.drawRoundRect(rect, 10 * density, 10 * density, strokePaint);

            float y = top + padIn + 11 * density;
            if (header != null && !header.isEmpty()) {
                Paint hp = new Paint(tp);
                hp.setFakeBoldText(true);
                hp.setTextSize(11f * density);
                canvas.drawText(header, left + padIn, y, hp);
                y += 16 * density;
            }
            if (rows.isEmpty()) {
                canvas.drawText("暂无明细", left + padIn, y, sp);
            }
            for (int i = 0; i < maxRows; i++) {
                Row r = rows.get(i);
                float x = left + padIn;
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(r.color == 0 ? accent : r.color);
                canvas.drawCircle(x + 4 * density, y - 3.5f * density, 3.5f * density, dot);
                float tx = x + 8 * density + 6 * density;
                canvas.drawText(r.name == null ? "" : r.name, tx, y, tp);
                float rightX = left + cardW - padIn;
                canvas.drawText(r.value == null ? "" : r.value, rightX, y, vp);
                boolean hasSub = r.sub != null && !r.sub.isEmpty();
                if (hasSub) {
                    canvas.drawText(r.sub, tx, y + subH, sp);
                }
                y += rowH + (hasSub ? subH : 0);
            }
        }

        /** Y 轴刻度用的小数字：1234 → 1.2k，1200000 → 1.2M。 */
        private String shortNum(float v) {
            if (v >= 1_000_000) {
                return trim(v / 1_000_000f) + "M";
            }
            if (v >= 1000) {
                return trim(v / 1000f) + "k";
            }
            return String.valueOf(Math.round(v));
        }

        private String trim(float v) {
            if (v >= 100) {
                return String.valueOf(Math.round(v));
            }
            String s = String.format(java.util.Locale.US, "%.1f", v);
            return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
        }
    }

    AreaChart areaChart() {
        AreaChart a = new AreaChart(ctx);
        a.style(c[M3.PRIMARY], c[M3.OUTLINE_VARIANT], c[M3.ON_SURFACE_VARIANT],
                c[M3.SURFACE_CONTAINER_LOW]);
        return a;
    }
}
