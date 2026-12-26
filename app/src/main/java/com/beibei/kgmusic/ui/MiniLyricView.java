package com.beibei.kgmusic.ui;

import android.content.Context;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.beibei.kgmusic.net.LrcParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 小播放条里的单行歌词。
 *
 * 相比原来的 TextView：
 * - 字号按条高自适应（52dp 的条约 15sp，64dp 的条约 18sp），把中间那段高度用满；
 * - 已唱部分做卡拉OK 渐变推进，未唱保持暗色；
 * - 播放时本地插值 + 40ms 一帧，进度不再依赖 500ms 广播，逐字才顺。
 *
 * 安卓4.4 兼容：只用 Canvas 文字绘制，无阴影、无位图、无离屏缓存。
 */
public final class MiniLyricView extends View {

    private final List<LrcParser.Line> lines = new ArrayList<LrcParser.Line>();
    private final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);

    private String placeholder = "♪ 暂无歌词";
    private int accent = 0xFFE11D48;

    private boolean playing;
    private long posBase;
    private long posAt;
    private long durationMs;

    private int curIdx = -1;
    private float curProgress;
    private int curChars;
    private String curText = "";

    private boolean frameScheduled;
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            frameScheduled = false;
            if (!playing || !isShown()) {
                return;
            }
            invalidate();
            scheduleFrame();
        }
    };

    public MiniLyricView(Context context) {
        super(context);
        init();
    }

    public MiniLyricView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setSubpixelText(true);
    }

    // ---------- 对外接口 ----------

    public void setLines(List<LrcParser.Line> data) {
        lines.clear();
        if (data != null) {
            lines.addAll(data);
        }
        curIdx = -1;
        curText = "";
        invalidate();
        if (playing) {
            scheduleFrame();
        }
    }

    public void setPlaceholder(String text) {
        placeholder = TextUtils.isEmpty(text) ? "" : text;
        invalidate();
    }

    public void setAccentColor(int color) {
        accent = color;
        invalidate();
    }

    public void setDurationMs(long ms) {
        durationMs = ms;
    }

    public void setPlaying(boolean value) {
        if (playing == value) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        posBase = positionNow();
        posAt = now;
        playing = value;
        if (value) {
            scheduleFrame();
        } else {
            frameScheduled = false;
            removeCallbacks(frameTick);
            invalidate();
        }
    }

    /** 外部 500ms 心跳校时；帧间靠本地插值。 */
    public void setProgress(long ms) {
        posBase = ms < 0 ? 0 : ms;
        posAt = SystemClock.uptimeMillis();
        if (!playing) {
            invalidate();
        }
    }

    // ---------- 帧调度 ----------

    private void scheduleFrame() {
        if (frameScheduled || !playing || !isShown()) {
            return;
        }
        frameScheduled = true;
        postDelayed(frameTick, 40L);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (playing) {
            scheduleFrame();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        frameScheduled = false;
        removeCallbacks(frameTick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            frameScheduled = false;
            removeCallbacks(frameTick);
        } else if (playing) {
            scheduleFrame();
        }
    }

    private long positionNow() {
        return playing ? posBase + (SystemClock.uptimeMillis() - posAt) : posBase;
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    // ---------- 绘制 ----------

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) {
            return;
        }
        long now = SystemClock.uptimeMillis();

        if (lines.isEmpty()) {
            paint.setTextSize(sp(12f));
            paint.setFakeBoldText(false);
            paint.setShader(null);
            paint.setColor(0xFF6B7688);
            canvas.drawText(placeholder, w / 2f, h / 2f + sp(4f), paint);
            return;
        }

        updateIndex(positionNow());

        // 字号按条高自适应，超宽再按比例缩，最低 11sp；还放不下就截断
        float size = h * 0.30f;
        float minSize = sp(11f);
        float maxSize = sp(20f);
        if (size > maxSize) {
            size = maxSize;
        }
        if (size < minSize) {
            size = minSize;
        }
        float availW = w - sp(4f);
        paint.setTextSize(size);
        String text = curText;
        float tw = paint.measureText(text);
        if (tw > availW && tw > 0f) {
            float scaled = size * availW / tw;
            if (scaled >= minSize) {
                size = scaled;
                paint.setTextSize(size);
            } else {
                paint.setTextSize(minSize);
                // 按测量宽度截到能放下为止，末尾补省略号
                text = ellipsize(text, availW);
                tw = paint.measureText(text);
            }
        }

        float baseline = h / 2f + size * 0.36f;
        float frac = curChars > 0 ? curProgress : 0f;
        if (frac > 1f) {
            frac = 1f;
        }
        LyricPainter.drawKaraoke(canvas, paint, text, w / 2f, baseline, frac, accent, size, now);
    }

    private String ellipsize(String text, float availW) {
        if (paint.measureText(text) <= availW) {
            return text;
        }
        String suffix = "…";
        int lo = 0;
        int hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (paint.measureText(text.substring(0, mid) + suffix) <= availW) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo <= 0 ? suffix : text.substring(0, lo) + suffix;
    }

    private void updateIndex(long pos) {
        if (lines.isEmpty()) {
            curIdx = -1;
            curText = "";
            curProgress = 0f;
            return;
        }
        int idx = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timeMs <= pos) {
                idx = i;
            } else {
                break;
            }
        }
        LrcParser.Line line = lines.get(idx);
        String text = line.text == null ? "" : line.text.trim();
        if (text.length() == 0) {
            text = "♪";
        }
        long start = line.timeMs;
        long end;
        if (idx + 1 < lines.size()) {
            end = lines.get(idx + 1).timeMs;
        } else if (durationMs > start) {
            end = durationMs;
        } else {
            end = start + 4000L;
        }
        curIdx = idx;
        curText = text;
        curChars = text.length();
        curProgress = end > start ? (float) (pos - start) / (float) (end - start) : 0f;
        if (curProgress < 0f) {
            curProgress = 0f;
        }
        if (curProgress > 1f) {
            curProgress = 1f;
        }
    }
}
