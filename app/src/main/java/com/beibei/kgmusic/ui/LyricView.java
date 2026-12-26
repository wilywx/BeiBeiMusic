package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.beibei.kgmusic.net.LrcParser;

import java.util.List;

/**
 * 居中滚动歌词（v2）：
 *
 * 旧版用「绝对滚动量 scroll = index * lineH」算位置，一旦目标行变化就要缓动追赶，
 * 屏幕上会看到当前行长时间偏离中线（实测偏 2~3 行）。这里改成
 * **浮点行号锚定**：永远以视觉行号 visualIndex 为基准画，
 * 当前行在收敛完成后必然落在控件垂直中线，不需要靠滚动量纠偏。
 */
public final class LyricView extends View {

    private static final int COL_ACTIVE = 0xFFF1F5F9;
    private static final int COL_NORMAL = 0xFF8C97A8;
    private static final int COL_DIM = 0xFF4E586A;
    private static final int COL_PLACEHOLDER = 0xFF5A6478;

    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private List<LrcParser.Line> lines;
    private int currentIndex = -1;
    private float visualIndex = -1f;   // 屏幕上的浮点行号（缓动中间态）
    private String placeholder = "暂无歌词";
    private float lastLineHeight = -1f;

    private OnSeekListener seekListener;

    public interface OnSeekListener {
        void onSeek(long timeMs);
    }

    public LyricView(Context context) {
        super(context);
        init();
    }

    public LyricView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setSubpixelText(true);
    }

    public void setOnSeekListener(OnSeekListener l) {
        this.seekListener = l;
    }

    public void setLines(List<LrcParser.Line> data) {
        this.lines = data;
        this.currentIndex = data == null || data.isEmpty() ? -1 : 0;
        this.visualIndex = data == null || data.isEmpty() ? -1f : 0f;
        invalidate();
    }

    public void setPlaceholder(String text) {
        this.placeholder = text == null ? "暂无歌词" : text;
        invalidate();
    }

    /** 跟随播放进度定位当前行。 */
    public void setProgress(long positionMs) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        int idx = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timeMs <= positionMs) {
                idx = i;
            } else {
                break;
            }
        }
        if (idx != currentIndex) {
            currentIndex = idx;
            invalidate();
        }
    }

    /** 进度 tick 驱动重绘（缓动需要每帧推进）。 */
    public void tick() {
        invalidate();
    }

    private float baseSizePx() {
        return getResources().getDisplayMetrics().scaledDensity * 15f;
    }

    private float lineHeightPx() {
        return baseSizePx() * 1.9f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cx = w / 2f;
        float cy = h / 2f;

        if (lines == null || lines.isEmpty()) {
            paint.setTextSize(getResources().getDisplayMetrics().scaledDensity * 14f);
            paint.setColor(COL_PLACEHOLDER);
            paint.setFakeBoldText(false);
            canvas.drawText(placeholder, cx, cy + paint.getTextSize() * 0.35f, paint);
            return;
        }

        float lineH = lineHeightPx();
        lastLineHeight = lineH;
        float baseSize = baseSizePx();

        // 浮点行号缓动：跳到远处（切歌/拖进度）直接归位，邻行切换才做动画
        if (visualIndex < 0f) {
            visualIndex = currentIndex;
        }
        float diff = currentIndex - visualIndex;
        if (Math.abs(diff) > 3.5f) {
            visualIndex = currentIndex;
        } else if (Math.abs(diff) > 0.004f) {
            visualIndex += diff * 0.22f;
            postInvalidateDelayed(16);
        } else {
            visualIndex = currentIndex;
        }

        int from = Math.max(0, (int) Math.floor(visualIndex) - 7);
        int to = Math.min(lines.size() - 1, (int) Math.ceil(visualIndex) + 7);

        for (int i = from; i <= to; i++) {
            String text = lines.get(i).text;
            if (TextUtils.isEmpty(text)) {
                continue;
            }
            int dist = Math.abs(i - currentIndex);
            boolean active = dist == 0;

            paint.setTextSize(active ? baseSize * 1.12f : baseSize);
            paint.setFakeBoldText(active);
            if (active) {
                paint.setColor(COL_ACTIVE);
            } else if (dist == 1) {
                paint.setColor(COL_NORMAL);
            } else {
                paint.setColor(COL_DIM);
            }
            float baseline = cy + (i - visualIndex) * lineH + paint.getTextSize() * 0.35f;
            if (baseline < -lineH || baseline > h + lineH) {
                continue;
            }
            canvas.drawText(text, cx, baseline, paint);
        }
        paint.setFakeBoldText(false);

        // 上下渐隐，避免文字硬贴边
        float fadeH = Math.min(h * 0.18f, lineH * 2.4f);
        fadePaint.setShader(new LinearGradient(0, 0, 0, fadeH,
                0xEE0B0E14, 0x000B0E14, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, fadeH, fadePaint);
        fadePaint.setShader(new LinearGradient(0, h - fadeH, 0, h,
                0x000B0E14, 0xEE0B0E14, Shader.TileMode.CLAMP));
        canvas.drawRect(0, h - fadeH, w, h, fadePaint);
        fadePaint.setShader(null);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (lines == null || lines.isEmpty() || lastLineHeight <= 0) {
            return super.onTouchEvent(event);
        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float cy = getHeight() / 2f;
            float anchor = visualIndex < 0f ? 0f : visualIndex;
            int idx = Math.round((event.getY() - cy) / lastLineHeight + anchor);
            if (idx >= 0 && idx < lines.size() && seekListener != null) {
                seekListener.onSeek(lines.get(idx).timeMs);
            }
            return true;
        }
        return true;
    }
}
