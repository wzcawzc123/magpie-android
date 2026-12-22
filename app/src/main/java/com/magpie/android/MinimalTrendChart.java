package com.magpie.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/**
 * 极简模式的趋势折线：平滑曲线 + 淡色面积 + 极淡横向基准线，无坐标轴。
 */
final class MinimalTrendChart extends View {

    private float[] values = new float[0];
    private String[] labels = new String[0];
    private int accent;
    private int accentAlpha;
    private int grid;
    private int textColor;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path area = new Path();
    private final float density;

    MinimalTrendChart(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.2f * density);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, 1f * density));
        textPaint.setTextSize(10f * density);
    }

    void style(int accent, int grid, int textColor, int accentAlpha) {
        this.accent = accent;
        this.accentAlpha = accentAlpha;
        this.grid = grid;
        this.textColor = textColor;
        line.setColor(accent);
        gridPaint.setColor(grid);
        textPaint.setColor(textColor);
        invalidate();
    }

    void setData(float[] v, String[] l) {
        values = v == null ? new float[0] : v;
        labels = l == null ? new String[0] : l;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int h = Math.round(132 * density);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float padL = 4 * density, padR = 4 * density;
        float padT = 10 * density, padB = 18 * density;
        float cw = w - padL - padR, ch = h - padT - padB;
        if (cw <= 0 || ch <= 0) {
            return;
        }
        // 三条横向基准线
        for (int i = 0; i < 3; i++) {
            float y = padT + ch * i / 2f;
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
        }
        if (values.length == 0) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("暂无数据", w / 2f, padT + ch / 2f, textPaint);
            return;
        }
        float max = 1;
        for (float v : values) {
            max = Math.max(max, v);
        }
        max *= 1.15f;
        int n = values.length;
        float step = n > 1 ? cw / (n - 1) : 0;
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = padL + step * i;
            ys[i] = padT + ch * (1f - values[i] / max);
        }
        path.reset();
        path.moveTo(xs[0], ys[0]);
        for (int i = 1; i < n; i++) {
            float mx = (xs[i - 1] + xs[i]) / 2f;
            path.cubicTo(mx, ys[i - 1], mx, ys[i], xs[i], ys[i]);
        }
        area.reset();
        area.addPath(path);
        area.lineTo(xs[n - 1], padT + ch);
        area.lineTo(xs[0], padT + ch);
        area.close();
        fill.setShader(new LinearGradient(0, padT, 0, padT + ch,
                (accent & 0x00FFFFFF) | (Math.min(60, Math.max(0, accentAlpha)) << 24),
                (accent & 0x00FFFFFF) | 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawPath(area, fill);
        canvas.drawPath(path, line);

        // 极淡的 X 轴标签：最多显示首/中/尾
        if (labels.length == n && n > 0) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(labels[0], padL, h - 3 * density, textPaint);
            if (n > 4) {
                int midI = n / 2;
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(labels[midI], xs[midI], h - 3 * density, textPaint);
            }
            if (n > 1) {
                textPaint.setTextAlign(Paint.Align.RIGHT);
                canvas.drawText(labels[n - 1], w - padR, h - 3 * density, textPaint);
            }
        }
    }
}
