package com.magpie.android;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;

/**
 * iOS 风格的开关（全站唯一）：药丸轨道 + 圆钮 + 轨道里的 ON / OFF 字。
 *
 * <p>样子（对照用户给的参考图）：开 = 蓝色轨道（#4A9DE8 一带，纵向微渐变）、
 * 白色圆钮在右、白色 ON 字在轨道左侧；关 = 白色 / 极浅轨道（跟随主题底色，
 * 细描边 + 轻阴影）、蓝色圆钮在左、蓝色 OFF 字在轨道右侧。蓝色在深浅主题
 * 下都不变，关态轨道才跟主题走。
 *
 * <p>为什么自绘而不是继续用平台 Switch + tint：平台 Switch 的轨道/圆钮
 * 是系统 drawable，画不出「轨道里的 ON / OFF 字」，圆钮也不能一边蓝一边白。
 * 这里继承 {@link CompoundButton}，所以行为和原来那只 Switch 一模一样：
 * 点按自动翻状态、{@link #setChecked} / {@link #isChecked} /
 * {@link #setOnCheckedChangeListener} / {@code setEnabled} / 内容描述都照旧，
 * 各处只换构造，不管行为。
 *
 * <p>尺寸：轨道 54dp × 29dp，圆钮直径 23dp（上下各留 3dp），ON / OFF 字 9sp
 * 粗体。滑动动画 160ms、减速收尾、不带过冲；没贴到窗口时直接落位，不播动画。
 * 带文字时（设置页那两只 XML 开关）：文字画在轨道左侧，轨道贴右，和原来
 * 平台 Switch 的排版一致。
 */
final class ToggleSwitch extends CompoundButton {

    /** 轨道：宽 54dp、高 29dp；圆钮直径 23dp；ON / OFF 字 9sp（介于原版与 0.8 倍之间）。 */
    static final int TRACK_W_DP = 54;
    static final int TRACK_H_DP = 29;
    static final int THUMB_D_DP = 23;
    static final float LABEL_SP = 9f;
    private static final int LABEL_GAP_DP = 11;
    /** 拇指滑动：160ms，减速收尾、不带过冲。 */
    private static final int ANIM_MS = 160;

    /** 开态轨道蓝：参考图里的蓝，上下微渐变（亮 → 基准 → 深）。 */
    private static final int BLUE = 0xFF4A9DE8;
    private static final int BLUE_TOP = 0xFF57AAEF;
    private static final int BLUE_BOTTOM = 0xFF3E93E5;
    private static final int WHITE = 0xFFFFFFFF;
    /** 没拿到 Ui 之前（XML 刚 inflate、还没 paint）的兜底浅色。 */
    private static final int OFF_TRACK_FALLBACK = 0xFFFFFFFF;
    private static final int OFF_BORDER_FALLBACK = 0xFFE1E4E8;

    /** 点击拦截：返回 true 表示这次点击已被接管（先弹窗确认），开关不翻转。 */
    interface ToggleInterceptor {
        boolean onToggleRequest(boolean targetChecked);
    }

    private ToggleInterceptor interceptor;
    private Ui ui;
    private int offTrack = OFF_TRACK_FALLBACK;
    private int offBorder = OFF_BORDER_FALLBACK;

    /** 0 = 全关，1 = 全开；动画就改这一个数。 */
    private float progress;
    private ValueAnimator anim;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF trackInner = new RectF();

    ToggleSwitch(Context ctx, Ui ui, boolean checked) {
        super(ctx);
        init(ui);
        setCheckedInternal(checked, false);
    }

    public ToggleSwitch(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(null);
        readXmlText(ctx, attrs);
        setCheckedInternal(false, false);
    }

    public ToggleSwitch(Context ctx, AttributeSet attrs, int defStyleAttr) {
        super(ctx, attrs, defStyleAttr);
        init(null);
        readXmlText(ctx, attrs);
        setCheckedInternal(false, false);
    }

    private void init(Ui ui) {
        this.ui = ui;
        if (ui != null) {
            readThemeColors();
        }
        // 平台 Switch 自带的 drawable 不要：轨道/圆钮/文字全是自己画的。
        setButtonDrawable((android.graphics.drawable.Drawable) null);
        setBackground(null);
        // 整行可点：不依赖 buttonDrawable（我们把它设成了 null，部分 ROM 上
        // CompoundButton 的点击区会缩成 0），显式保证整行能收到点击。
        setClickable(true);
        setFocusable(true);
        // 不设 OnClickListener：CompoundButton 自带 performClick()->toggle()，
        // 再设一个反而会翻两次（看起来像"点不动"）。
        // 不用投影，走硬件层即可。
        textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** XML 里 android:text / textSize / textColor：设置页那两只开关的标签。 */
    private void readXmlText(Context ctx, AttributeSet attrs) {
        if (attrs == null) {
            return;
        }
        try {
            android.content.res.TypedArray a = ctx.obtainStyledAttributes(attrs,
                    new int[]{android.R.attr.text, android.R.attr.textSize,
                            android.R.attr.textColor});
            CharSequence t = a.getText(0);
            if (t != null) {
                setText(t);
            }
            float ts = a.getDimensionPixelSize(1, -1);
            if (ts > 0) {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ts);
            }
            int tc = a.getColor(2, 0);
            if (tc != 0) {
                setTextColor(tc);
            }
            a.recycle();
        } catch (Exception ignored) {
        }
    }

    void setToggleInterceptor(ToggleInterceptor i) {
        this.interceptor = i;
    }

    @Override
    public boolean performClick() {
        // 先确认后翻转：停用要先选时长，选之前开关纹丝不动，
        // 不能先翻过去再弹回来（用户真机反馈的严重 bug）。
        if (interceptor != null && interceptor.onToggleRequest(!isChecked())) {
            return true;
        }
        return super.performClick();
    }

    /** 主题换了（设置页 paint 时调）：关态轨道/描边跟新主题重读一遍。 */
    void refreshTheme(Ui ui) {
        this.ui = ui;
        readThemeColors();
        invalidate();
    }

    private void readThemeColors() {
        if (ui == null) {
            return;
        }
        try {
            offTrack = ui.col(M3.SURFACE_CONTAINER_LOWEST);
            offBorder = ui.col(M3.OUTLINE_VARIANT);
        } catch (Exception ignored) {
        }
    }

    private int dp(float v) {
        if (ui != null) {
            return ui.dp(v);
        }
        return Math.round(v * getResources().getDisplayMetrics().density
                * Ui.uiScaleOf(getContext()));
    }

    private float labelPx() {
        if (ui != null) {
            return ui.spPxFixed(LABEL_SP);
        }
        return Ui.spPxFixedOf(getContext(), LABEL_SP);
    }

    @Override
    public void setChecked(boolean checked) {
        boolean was = isChecked();
        super.setChecked(checked);
        if (was != checked) {
            animateTo(checked ? 1f : 0f);
        } else {
            progress = checked ? 1f : 0f;
            invalidate();
        }
    }

    /** 构造时 / XML inflate 时：直接落位，不播动画。 */
    private void setCheckedInternal(boolean checked, boolean animate) {
        super.setChecked(checked);
        progress = checked ? 1f : 0f;
        if (animate) {
            animateTo(progress);
        }
    }

    private void animateTo(float target) {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (!isAttachedToWindow()) {
            progress = target;
            invalidate();
            return;
        }
        final float from = progress;
        if (from == target) {
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(from, target);
        anim.setDuration(ANIM_MS);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    // ------------------------------------------------------------------
    // 尺寸：有文字 = 文字 + 间隔 + 轨道；没文字 = 只有轨道。
    // ------------------------------------------------------------------
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int trackW = dp(TRACK_W_DP);
        int trackH = dp(TRACK_H_DP);
        CharSequence label = getText();
        int labelW = 0;
        if (label != null && label.length() > 0) {
            textPaint.setTextSize(getTextSize());
            labelW = (int) Math.ceil(textPaint.measureText(label.toString()))
                    + dp(LABEL_GAP_DP);
        }
        int wantW = labelW + trackW + dp(2);
        int wantH = trackH + dp(2);
        if (label != null && label.length() > 0) {
            wantH = Math.max(wantH, (int) Math.ceil(getTextSize() * 1.4f));
        }
        int w = resolveSize(wantW, widthSpec);
        int h = resolveSize(wantH, heightSpec);
        setMeasuredDimension(w, h);
    }

    // ------------------------------------------------------------------
    // 画：轨道（开=蓝渐变，关=主题浅色+描边+轻阴影）→ ON/OFF 字 → 圆钮。
    // ------------------------------------------------------------------
    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float alpha = isEnabled() ? 1f : 0.45f;
        if (isPressed() && isEnabled()) {
            alpha *= 0.92f;
        }

        int trackW = dp(TRACK_W_DP);
        int trackH = dp(TRACK_H_DP);
        int margin = dp(1);   // 四周留 1dp：描边和抗锯齿不贴视图边缘，圆角才干净
        int trackLeft = w - getPaddingRight() - margin - trackW;
        int trackTop = (h - trackH) / 2;
        trackRect.set(trackLeft, trackTop, trackLeft + trackW, trackTop + trackH);
        float radius = trackH / 2f;

        // ---- 轨道：先画满不透明的关态底，再把开态蓝按 progress 盖上去 ----
        // （两层都半透明会糊成一片，所以关态永远实底、开态只调自己的透明度。）
        trackPaint.setShader(null);
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(offTrack);
        trackPaint.setAlpha((int) (255 * alpha));
        // 不用阴影、也不用 STROKE：stroke 的圆角在抗锯齿下边缘会发虚发毛。
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
        if (progress > 0.01f) {
            trackPaint.setShader(new LinearGradient(0, trackTop, 0, trackTop + trackH,
                    new int[]{BLUE_TOP, BLUE, BLUE_BOTTOM},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            trackPaint.setAlpha((int) (255 * alpha * progress));
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
            trackPaint.setShader(null);
        }
        if (progress < 0.99f) {
            // OFF 线框：画一层「线框色实心圆角」再叠一层「底色实心圆角」内缩 1dp，
            // 得到的是一圈干净的线，边缘是填充边界，抗锯齿整齐、不割裂。
            float bw = Math.max(1f, dp(1));
            int ba = (int) (255 * alpha * (1f - progress));
            trackPaint.setColor(offBorder);
            trackPaint.setAlpha(ba);
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
            trackInner.set(trackRect.left + bw, trackRect.top + bw,
                    trackRect.right - bw, trackRect.bottom - bw);
            trackPaint.setColor(progress > 0.01f ? BLUE : offTrack);
            trackPaint.setAlpha(progress > 0.01f ? (int) (255 * alpha * progress)
                    : (int) (255 * alpha));
            canvas.drawRoundRect(trackInner, Math.max(0f, radius - bw),
                    Math.max(0f, radius - bw), trackPaint);
        }

        // ---- 圆钮 ----
        int thumbD = dp(THUMB_D_DP);
        float thumbR = thumbD / 2f;
        float inset = (trackH - thumbD) / 2f;
        float offCx = trackLeft + inset + thumbR;
        float onCx = trackLeft + trackW - inset - thumbR;
        float cx = offCx + (onCx - offCx) * progress;
        float cy = trackTop + trackH / 2f;
        thumbPaint.setColor(blend(BLUE, WHITE, progress));
        thumbPaint.setAlpha((int) (255 * alpha));
        // 不要任何投影：圆钮也不画阴影，只靠颜色和轨道/描边分层。
        canvas.drawCircle(cx, cy, thumbR, thumbPaint);

        // ---- ON / OFF 字：各占圆钮对面那半边，透明度跟着 progress 走 ----
        textPaint.setTextSize(labelPx());
        float textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f;
        if (progress > 0.01f) {
            textPaint.setColor(WHITE);
            textPaint.setAlpha((int) (255 * alpha * progress));
            float onSlotCx = trackLeft + (onCx - thumbR - trackLeft) / 2f;
            canvas.drawText("ON", onSlotCx, textY, textPaint);
        }
        if (progress < 0.99f) {
            textPaint.setColor(BLUE);
            textPaint.setAlpha((int) (255 * alpha * (1f - progress)));
            float offSlotCx = (offCx + thumbR + trackLeft + trackW) / 2f;
            canvas.drawText("OFF", offSlotCx, textY, textPaint);
        }

        // ---- 左侧文字标签（设置页 XML 开关）：画在轨道左边 ----
        CharSequence label = getText();
        if (label != null && label.length() > 0) {
            textPaint.setColor(getCurrentTextColor());
            textPaint.setAlpha((int) (255 * (isEnabled() ? 1f : 0.45f)));
            textPaint.setTextSize(getTextSize());
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTypeface(getTypeface());
            float labelY = h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f;
            canvas.drawText(label.toString(), getPaddingLeft(), labelY, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
    }

    private static int blend(int from, int to, float t) {
        int a = (int) (android.graphics.Color.alpha(from)
                + (android.graphics.Color.alpha(to) - android.graphics.Color.alpha(from)) * t);
        int r = (int) (android.graphics.Color.red(from)
                + (android.graphics.Color.red(to) - android.graphics.Color.red(from)) * t);
        int g = (int) (android.graphics.Color.green(from)
                + (android.graphics.Color.green(to) - android.graphics.Color.green(from)) * t);
        int b = (int) (android.graphics.Color.blue(from)
                + (android.graphics.Color.blue(to) - android.graphics.Color.blue(from)) * t);
        return android.graphics.Color.argb(a, r, g, b);
    }
}
