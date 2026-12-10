package com.magpie.android;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 一条「凹槽」底：圆角矩形填充 + 顶部一条内阴影。
 *
 * <p>设计稿 magpie-fi.html 的 .timebar 靠这一行做出凹进去的手感：
 * <pre>box-shadow: inset 0 1px 2px rgba(15,23,42,.07);</pre>
 * Android 的 GradientDrawable 没有 inset 阴影，用 layer-list 又切不出圆角内的
 * 渐变（子层不会被父层的圆角裁掉），所以这里自己画：先把画布裁成圆角矩形，
 * 再在顶部铺一条从深到透明的竖向渐变。裁切保证阴影不会溢出圆角。
 */
final class InsetTrackDrawable extends Drawable {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private final float inset;
    private final int shadowColor;

    private final RectF rect = new RectF();
    private final Path clip = new Path();
    private Shader shader;
    private float shaderTop = Float.NaN;
    private float shaderBottom = Float.NaN;

    /**
     * @param fillColor   凹槽底色（设计稿 #E7EBF2）
     * @param shadowColor 内阴影起始色（设计稿 rgba(15,23,42,.07)）
     * @param radiusDp    圆角（设计稿 16）
     * @param insetDp     内阴影高度（设计稿 2px 模糊 ≈ 3dp）
     */
    InsetTrackDrawable(int fillColor, int shadowColor, float radiusDp, float insetDp,
                       float density) {
        fill.setColor(fillColor);
        fill.setStyle(Paint.Style.FILL);
        shade.setStyle(Paint.Style.FILL);
        this.shadowColor = shadowColor;
        this.radius = radiusDp * density;
        this.inset = Math.max(1f, insetDp * density);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        rect.set(b);
        clip.reset();
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(rect, fill);

        // 顶部内阴影：从 shadowColor 渐隐到全透明，只覆盖最上面 inset 那一小条。
        float top = b.top;
        float bottom = Math.min(b.bottom, top + inset);
        if (bottom > top) {
            if (shader == null || top != shaderTop || bottom != shaderBottom) {
                shader = new LinearGradient(0f, top, 0f, bottom,
                        shadowColor, shadowColor & 0x00FFFFFF, Shader.TileMode.CLAMP);
                shaderTop = top;
                shaderBottom = bottom;
            }
            shade.setShader(shader);
            canvas.drawRect(rect, shade);
        }
        canvas.restoreToCount(save);
    }

    @Override
    public void setAlpha(int alpha) {
        fill.setAlpha(alpha);
        shade.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        fill.setColorFilter(cf);
        shade.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}