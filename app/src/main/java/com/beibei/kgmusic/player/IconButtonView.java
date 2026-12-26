package com.beibei.kgmusic.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** 悬浮歌词条上的圆形图标按钮，纯 Canvas 绘制：暂停/播放、下一曲。 */
final class IconButtonView extends View {

    static final int ICON_PLAY_PAUSE = 1;
    static final int ICON_NEXT = 2;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path triangle = new Path();
    private final RectF rect = new RectF();
    private int iconType;
    private boolean playing;
    private int strokeWidth;

    IconButtonView(Context c, int iconType, int iconColor, int fillColor, int strokeColor,
                   int strokeWidth) {
        super(c);
        this.iconType = iconType;
        this.strokeWidth = strokeWidth;
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(fillColor);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(strokeColor);
        strokePaint.setStrokeWidth(strokeWidth);
        iconPaint.setStyle(Paint.Style.FILL);
        iconPaint.setColor(iconColor);
        setFocusable(false);
        setClickable(true);
    }

    void setPlaying(boolean value) {
        if (playing != value) {
            playing = value;
            invalidate();
        }
    }

    void setColors(int iconColor, int fillColor, int strokeColor) {
        iconPaint.setColor(iconColor);
        fillPaint.setColor(fillColor);
        strokePaint.setColor(strokeColor);
        invalidate();
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float radius = Math.min(cx, cy) - strokeWidth / 2f;
        if (radius <= 0) {
            return;
        }
        canvas.drawCircle(cx, cy, radius, fillPaint);
        if (strokeWidth > 0) {
            canvas.drawCircle(cx, cy, radius - strokeWidth / 2f, strokePaint);
        }
        iconPaint.setAlpha(isPressed() ? 150 : 255);
        float s = Math.min(cx, cy) * 0.95f;
        if (iconType == ICON_NEXT) {
            drawNext(canvas, cx, cy, s);
        } else if (playing) {
            drawPause(canvas, cx, cy, s);
        } else {
            drawPlay(canvas, cx, cy, s);
        }
        iconPaint.setAlpha(255);
    }

    private void drawPause(Canvas canvas, float cx, float cy, float s) {
        float barW = s * 0.27f;
        float gap = s * 0.20f;
        float left = cx - (barW * 2f + gap) / 2f;
        float top = cy - s / 2f;
        float r = barW / 2f;
        rect.set(left, top, left + barW, top + s);
        canvas.drawRoundRect(rect, r, r, iconPaint);
        rect.set(left + barW + gap, top, left + barW * 2f + gap, top + s);
        canvas.drawRoundRect(rect, r, r, iconPaint);
    }

    private void drawPlay(Canvas canvas, float cx, float cy, float s) {
        triangle.reset();
        triangle.moveTo(cx - s * 0.40f, cy - s * 0.50f);
        triangle.lineTo(cx + s * 0.50f, cy);
        triangle.lineTo(cx - s * 0.40f, cy + s * 0.50f);
        triangle.close();
        canvas.drawPath(triangle, iconPaint);
    }

    private void drawNext(Canvas canvas, float cx, float cy, float s) {
        triangle.reset();
        triangle.moveTo(cx - s * 0.52f, cy - s * 0.50f);
        triangle.lineTo(cx + s * 0.18f, cy);
        triangle.lineTo(cx - s * 0.52f, cy + s * 0.50f);
        triangle.close();
        canvas.drawPath(triangle, iconPaint);
        float barW = s * 0.18f;
        rect.set(cx + s * 0.34f, cy - s * 0.50f, cx + s * 0.34f + barW, cy + s * 0.50f);
        canvas.drawRoundRect(rect, barW / 2f, barW / 2f, iconPaint);
    }
}
