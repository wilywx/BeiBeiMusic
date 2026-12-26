package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 自绘进度条（替代系统 SeekBar）。
 *
 * 为什么不用原生 SeekBar：
 * - 原生 thumb 是一个方形绘制边界，圆以外的四个角在 4.4 上会被整块刷成页面底色，
 *   在细轨道上看着就是「圆点外面套了个黑方框」；
 * - 原生对 shape thumb 的固有尺寸处理不统一，轨道会被撑到 16dp 高、上下漏两条边；
 * - 原生聚焦态要改 progressDrawable + thumb 两套 selector，还未必生效。
 *
 * 自绘版本：一条 4dp 圆角轨道 + 末端 7dp 圆头，全在一个 Canvas 里画，永不出现方块；
 * 聚焦时轨道加粗到 6dp、圆头放大到 9dp 加白圈，并在整条外面垫一层淡红底，一眼能看出焦点。
 * 触摸拖动仍然可用（按下即预览，抬起提交）。
 */
public final class SeekBarLite extends View {

    public interface OnSeekListener {
        /** 用户抬起 / 点击后提交的目标位置（0..1）。 */
        void onSeek(float fraction);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int trackColor = 0xFF1E2636;
    private int progressColor = 0xFFD6A57E;
    private int accentColor = 0xFFE11D48;
    private int pageColor = 0xFF0B0E14;

    /** 播放进度 0..1 */
    private float fraction;
    /** 拖动中的临时值；非拖动时等于 fraction */
    private float dragFraction;
    private boolean dragging;
    private boolean focusedLook;

    private OnSeekListener listener;

    public SeekBarLite(Context context) {
        super(context);
        init();
    }

    public SeekBarLite(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setFocusable(true);
        setClickable(true);
        trackPaint.setStyle(Paint.Style.FILL);
        progPaint.setStyle(Paint.Style.FILL);
        dotPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        focusBgPaint.setStyle(Paint.Style.FILL);
    }

    public void setAccentColor(int color) {
        accentColor = color;
        progressColor = color;
        trackColor = Color.argb(60, Color.red(color), Color.green(color), Color.blue(color));
        invalidate();
    }

    public void setPageColor(int color) {
        pageColor = color;
    }

    public void setOnSeekListener(OnSeekListener l) {
        this.listener = l;
    }

    /** 外部心跳推进度（拖动中忽略，避免手感和画面打架）。 */
    public void setFraction(float f) {
        if (f < 0f) {
            f = 0f;
        }
        if (f > 1f) {
            f = 1f;
        }
        fraction = f;
        if (!dragging) {
            dragFraction = f;
            invalidate();
        }
    }

    public float getFraction() {
        return fraction;
    }

    /** 拖动中的位置（用于「拖到 02:41」这种预览文案）。 */
    public float getDragFraction() {
        return dragFraction;
    }

    public boolean isDragging() {
        return dragging;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (hMode != MeasureSpec.EXACTLY) {
            h = (int) dp(34);
        }
        setMeasuredDimension(w, h);
    }

    private float dotRadius() {
        return dp(focusedLook ? 9f : 7f);
    }

    private float barHeight() {
        return dp(focusedLook ? 6f : 4f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float r = dotRadius();
        // 左右各留一个圆头半径，圆头才不会在 0% / 100% 处被裁掉
        float left = r + dp(2f);
        float right = w - r - dp(2f);
        float usable = right - left;
        if (usable <= 0) {
            return;
        }
        float cy = h / 2f;
        float bh = barHeight();
        float shown = dragging ? dragFraction : fraction;

        // 聚焦：整条垫一层淡玫红底 + 1dp 描边（遥控器焦点色全局统一）
        if (focusedLook) {
            focusBgPaint.setColor(0x1AE11D48);
            rect.set(dp(1f), cy - dp(14f), w - dp(1f), cy + dp(14f));
            canvas.drawRoundRect(rect, dp(10f), dp(10f), focusBgPaint);
            focusBgPaint.setStyle(Paint.Style.STROKE);
            focusBgPaint.setStrokeWidth(dp(1f));
            focusBgPaint.setColor(0x66E11D48);
            canvas.drawRoundRect(rect, dp(10f), dp(10f), focusBgPaint);
            focusBgPaint.setStyle(Paint.Style.FILL);
        }

        // 轨道
        trackPaint.setColor(trackColor);
        rect.set(left, cy - bh / 2f, right, cy + bh / 2f);
        canvas.drawRoundRect(rect, bh / 2f, bh / 2f, trackPaint);

        // 已播
        float px = left + usable * shown;
        if (px > left + bh) {
            progPaint.setColor(progressColor);
            rect.set(left, cy - bh / 2f, px, cy + bh / 2f);
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, progPaint);
        } else if (px > left) {
            progPaint.setColor(progressColor);
            rect.set(left, cy - bh / 2f, Math.max(px, left + bh), cy + bh / 2f);
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, progPaint);
        }

        // 圆头：聚焦时加白圈，像被点亮
        if (focusedLook) {
            ringPaint.setStrokeWidth(dp(2f));
            ringPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(px, cy, r - dp(1f), ringPaint);
        }
        dotPaint.setColor(progressColor);
        canvas.drawCircle(px, cy, r - (focusedLook ? dp(2f) : 0f), dotPaint);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        focusedLook = gainFocus;
        invalidate();
    }

    /** 供 Activity 手动同步焦点外观（首帧 requestFocus 失败时用）。 */
    public void setFocusedLook(boolean on) {
        if (focusedLook == on) {
            return;
        }
        focusedLook = on;
        invalidate();
    }

    private float fractionAt(float x) {
        float r = dotRadius();
        float left = r + dp(2f);
        float right = getWidth() - r - dp(2f);
        float usable = right - left;
        if (usable <= 0f) {
            return 0f;
        }
        float f = (x - left) / usable;
        return f < 0f ? 0f : (f > 1f ? 1f : f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                dragFraction = fractionAt(event.getX());
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    dragFraction = fractionAt(event.getX());
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    dragFraction = fractionAt(event.getX());
                    if (listener != null) {
                        listener.onSeek(dragFraction);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                dragFraction = fraction;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
