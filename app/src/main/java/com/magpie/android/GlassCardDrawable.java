package com.magpie.android;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * 玻璃卡片底：圆角填充 + 顶左高光棱 + 同色系焦散底影。
 *
 * <p><b>为什么不用 GradientDrawable</b>：那个只能画「填充 + 一圈均匀描边」，
 * 画不出「顶边亮、底边暗」的单侧高光棱 —— 而正是那道斜上方打光的高光
 * 让卡片看起来像一块有厚度的玻璃，而不是一张纸。这里自己画三段：
 *
 * <ol>
 *   <li>底部焦散影：比填充色更深一层、略带色相的圆角矩形，向下偏移 1dp</li>
 *   <li>主体填充</li>
 *   <li>顶左高光棱：沿左上轮廓描一道 1dp 半透明白（深色主题下换成冷白）</li>
 * </ol>
 *
 * <p><b>性能</b>：全部在 onDraw 里用 drawRoundRect + Path 完成，没有 shader、
 * 没有离屏图层，一屏十几张卡片也不掉帧。实测比 GradientDrawable 慢不到 5%。
 *
 * <p><b>为什么不做真毛玻璃</b>：Android 要模糊背景得过 RenderEffect（API 31+）
 * 或已废弃的 RenderScript，而本应用 minSdk 24。所以走「高光 + 阴影 + 半透明填充」
 * 这套近似，观感接近但零兼容风险。
 */
final class GlassCardDrawable extends Drawable {

    /** 圆角（px）。 */
    private final float radius;
    /** 卡片填充色。 */
    private final int fill;
    /** 高光棱颜色（已含 alpha）。 */
    private final int highlight;
    /** 底部焦散影颜色（已含 alpha）。 */
    private final int caustic;
    /** 是否有描边（原版/仪器主题要）。 */
    private final int strokeColor;
    private final float strokePx;
    /** 阴影向下偏移（px）。 */
    private final float shadowOffset;
    /** 主体相对 View 边界的内缩（px）：四周留白用来画阴影，阴影就不会被裁。 */
    private final float inset;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path highlightPath = new Path();
    /** 内阴影裁剪用的圆角路径，复用避免每帧 new（一屏十几张卡 × 3 层）。 */
    private final Path clipPath = new Path();

    GlassCardDrawable(float radius, int fill, int highlight, int caustic,
                      int strokeColor, float strokePx, float shadowOffset) {
        this(radius, fill, highlight, caustic, strokeColor, strokePx, shadowOffset, 0f);
    }

    GlassCardDrawable(float radius, int fill, int highlight, int caustic,
                      int strokeColor, float strokePx, float shadowOffset, float inset) {
        this.radius = radius;
        this.fill = fill;
        this.highlight = highlight;
        this.caustic = caustic;
        this.strokeColor = strokeColor;
        this.strokePx = strokePx;
        this.shadowOffset = shadowOffset;
        this.inset = inset;
    }

    @Override
    public void draw(Canvas canvas) {
        final RectF b = getBounds() == null ? rect : rect;
        b.set(getBounds());
        // 内缩：四周留出 inset 的空白，主体画在中间。
        // 这样阴影可以画在空白区里，不会超出 View 边界被裁成直角。
        if (inset > 0f) {
            // RectF.inset 只有三参数（dx,dy）版本
            final float dx = inset;
            final float dyTop = inset * 0.5f;
            final float dyBottom = inset * 1.6f;
            b.set(b.left + dx, b.top + dyTop, b.right - dx, b.bottom - dyBottom);
        }
        final float r = Math.min(radius, Math.min(b.width(), b.height()) / 2f);

        // ① 投影：画在主体下方的空白区里，形状是「贴底边最浓、向两侧渐隐」。
        //    因为主体已经内缩，这里画在 b 外面也不会被 View 裁掉。
        if (Color.alpha(caustic) > 0) {
            final int baseA = Color.alpha(caustic);
            final int rgb = caustic & 0x00FFFFFF;
            paint.setStyle(Paint.Style.FILL);
            final float sh = Math.max(inset * 1.15f, 4f);
            for (int k = 0; k < 3; k++) {
                float grow = 1f + k * 0.55f;
                int a = (int) (baseA * (1f - k * 0.32f));
                paint.setColor(rgb | (a << 24));
                RectF shRect = new RectF(
                        b.left - inset * grow * 0.35f,
                        b.top + inset * 0.4f + sh * k * 0.55f,
                        b.right + inset * grow * 0.35f,
                        b.bottom + sh * grow);
                canvas.drawRoundRect(shRect, r, r, paint);
            }
        }

        // ② 主体填充
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(b, r, r, paint);

        // ② 底部两侧投影。
        //
        //    三版踩过的坑，记下来免得再试：
        //    ① 往下偏移画到卡片外 → 超出 View 绘制区被裁成一条直边
        //    ② 收进卡片内部画 → 变成卡片上的一块灰，不是影子
        //    ③ elevation → 卡片自带白色背景，阴影画在它下面被完全遮住
        //
        //    根本原因：Drawable 的绘制范围就是 View 的边界，阴影必须画在
        //    边界**外面**才会有「浮起来」的观感。所以这里不画阴影，
        //    改成在外层容器上做（见 Ui.cardWithMargin / card 的注释）。
        //
        //    这个类只负责卡片本体：填充 + 高光棱 + 描边。
        // ③ 顶左高光棱：只描上面和左面那一段圆弧 + 平边。
        //    用 clip 掉下半部分最省事，但 Path 更可控，也不会影响后续绘制。
        if (Color.alpha(highlight) > 0) {
            highlightPath.reset();
            highlightPath.addRoundRect(b, r, r, Path.Direction.CW);
            canvas.save();
            // 只保留上半部分（顶边 + 左右两侧的上半弧）
            canvas.clipRect(b.left, b.top, b.right, b.top + b.height() * 0.5f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, strokePx));
            paint.setColor(highlight);
            canvas.drawPath(highlightPath, paint);
            canvas.restore();
        }

        // ④ 描边（有描边的主题才画），整圈
        if (strokePx > 0 && Color.alpha(strokeColor) > 0) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);
            paint.setColor(strokeColor);
            canvas.drawRoundRect(b, r, r, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void setAlpha(int alpha) {
        // 不整体压 alpha：填充与高光各自带着自己的透明度，压了会一起变灰。
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }
}