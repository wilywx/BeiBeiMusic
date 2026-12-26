package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.beibei.kgmusic.net.LrcParser;

import java.util.ArrayList;
import java.util.List;

/**
 * 特效歌词（从「贝贝音乐」LyricFxView 移植到 Java / API17）。
 *
 * 效果：
 * - 排版：当前句大字加粗，邻句小字，显示行数按可用高度自适应（1~4 行）；
 * - 流动：邻句沿正弦左右漂移，当前句轻微呼吸；
 * - 波浪：邻句上下起伏，离当前句越远摆幅越大；
 * - 卡拉OK：LRC 只有整行时间，按整行时间比例换算成逐字进度，已唱部分渐变高亮；
 * - 星尘音浪（可选）：底部起伏音浪线 + 上升星尘光点。
 *
 * 安卓4.4 的适配取舍：
 * - 不用 setShadowLayer（每帧重算模糊，弱 GPU 直接掉帧），发光靠渐变里的高亮白带；
 * - 帧间隔 40ms（25fps），不在播放或不可见时立刻停帧，CPU 归零；
 * - 星尘音浪默认关闭，设置里可开（老车机 CPU 吃不住）。
 */
public final class LyricFxView extends View {

    public interface OnSeekListener {
        void onSeek(long timeMs);
    }

    private static final class Row {
        String text = "";
        boolean isCur;
        float px;
        int slot;
        float baseline;
        float h;
        int chars;
        int charsBefore;
    }

    private final List<LrcParser.Line> lines = new ArrayList<LrcParser.Line>();
    private final List<Row> rows = new ArrayList<Row>();

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = LyricPainter.newPaint();
    private final Paint linePaint = LyricPainter.newPaint();
    private final Path wavePath = new Path();

    private int accent = 0xFFE11D48;
    private long durationMs;
    private float baseSp = 15f; // 默认 15sp，由 Prefs.getLyricBaseSp() 覆盖
    private boolean fullFx;

    private long posBase;
    private long posAt;
    private boolean playing;

    /** 动效时钟：只在播放时推进，暂停后画面彻底静止，不会因为外部心跳一顿一顿。 */
    private long fxClock;
    private long fxAt;

    private int curIdx = -1;
    private float curProgress;
    private int totalCurChars;

    private int layoutWidth;
    private int layoutHeight;
    private int layoutIndex = -2;

    private String placeholder = "暂无歌词 · 静享纯粹音乐";
    private OnSeekListener seekListener;

    /** 触摸定位用：最近一次排版的行高与当前行中线。 */
    private float lastLineH;
    private float lastCenterY;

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

    public LyricFxView(Context context) {
        super(context);
        init();
    }

    public LyricFxView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        baseSp = com.beibei.kgmusic.data.Prefs.getLyricBaseSp();
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setSubpixelText(true);
        linePaint.setStyle(Paint.Style.STROKE);
    }

    /** 运行时改字号（设置页调档后调用；布局索引失效重画）。 */
    public void setBaseSp(float sp) {
        if (this.baseSp != sp) {
            this.baseSp = sp;
            layoutIndex = -2; // 强制重新测量布局
            invalidate();
        }
    }

    // ---------- 对外接口 ----------

    public void setOnSeekListener(OnSeekListener l) {
        this.seekListener = l;
    }

    public void setLines(List<LrcParser.Line> data) {
        lines.clear();
        if (data != null) {
            lines.addAll(data);
        }
        curIdx = -1;
        layoutIndex = -2;
        invalidate();
        if (playing) {
            scheduleFrame();
        }
    }

    public void setPlaceholder(String text) {
        placeholder = TextUtils.isEmpty(text) ? "暂无歌词" : text;
        invalidate();
    }

    public void setAccentColor(int color) {
        accent = color;
        layoutIndex = -2;
        invalidate();
    }

    public void setDurationMs(long ms) {
        durationMs = ms;
    }

    public void setFullFx(boolean on) {
        fullFx = on;
        invalidate();
    }

    /** 播放/暂停切换：冻结插值与动效相位，避免切瞬间跳字、跳动画。 */
    public void setPlaying(boolean value) {
        if (playing == value) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (playing) {
            fxClock = fxNow();
        }
        posBase = positionNow();
        posAt = now;
        playing = value;
        if (value) {
            fxAt = now;
            scheduleFrame();
        } else {
            frameScheduled = false;
            removeCallbacks(frameTick);
            invalidate();
        }
    }

    /** 外部 500ms 心跳只用来校时；帧间靠本地插值，画面才不会一顿一顿。 */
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

    private long fxNow() {
        return playing ? fxClock + (SystemClock.uptimeMillis() - fxAt) : fxClock;
    }

    private long positionNow() {
        return playing ? posBase + (SystemClock.uptimeMillis() - posAt) : posBase;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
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
        long now = fxNow();

        if (lines.isEmpty()) {
            textPaint.setTextSize(sp(16f));
            textPaint.setColor(0xFF64748B);
            textPaint.setFakeBoldText(false);
            textPaint.setShader(null);
            textPaint.setTypeface(Typeface.DEFAULT);
            canvas.drawText(placeholder, w / 2f, h / 2f + sp(6f), textPaint);
            return;
        }

        updateIndex(positionNow());
        if ((int) w != layoutWidth || (int) h != layoutHeight || curIdx != layoutIndex) {
            buildRows(w, h);
            layoutWidth = (int) w;
            layoutHeight = (int) h;
            layoutIndex = curIdx;
        }

        if (fullFx) {
            drawBackgroundFx(canvas, w, h, now);
        }

        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float slotF = r.slot;
            float drift = r.isCur ? 0f : (float) Math.sin(now / 700f + slotF) * dp(6f);
            float wave = (float) (Math.sin(now / 900f + slotF * 0.8f) * dp(4.5f) * Math.abs(slotF))
                    + (r.isCur ? (float) Math.sin(now / 420f) * dp(2.5f) : 0f);
            int alpha = r.isCur ? 255 : Math.max(56, 172 - (int) (Math.abs(r.slot) * 46));
            drawRow(canvas, r, w / 2f + drift, r.baseline + wave, now, alpha);
        }
    }

    /** 当前时间 → 当前行下标 + 行内进度（0..1）。 */
    private void updateIndex(long pos) {
        if (lines.isEmpty()) {
            curIdx = -1;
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
        curIdx = idx;
        long start = lines.get(idx).timeMs;
        long end;
        if (idx + 1 < lines.size()) {
            end = lines.get(idx + 1).timeMs;
        } else if (durationMs > 0) {
            end = durationMs;
        } else {
            end = start + 4000L;
        }
        curProgress = end > start ? (float) (pos - start) / (float) (end - start) : 0f;
        if (curProgress < 0f) {
            curProgress = 0f;
        }
        if (curProgress > 1f) {
            curProgress = 1f;
        }
    }

    /** 按当前行算好上下若干视觉行（含长句折两行），绘制阶段只做平移/换色。 */
    private void buildRows(float w, float h) {
        rows.clear();
        totalCurChars = 0;
        if (curIdx < 0 || curIdx >= lines.size()) {
            return;
        }
        float availW = w - dp(28f);
        if (availW <= 0f) {
            return;
        }

        float curPx = sp(baseSp + 8f);
        float nbPx = sp(baseSp + 0.5f);
        float cy = h * 0.48f;
        lastCenterY = cy;

        float hCur = curPx * 1.95f;
        float hNb = nbPx * 1.95f;
        float sideRoom = Math.min(cy, h - cy) - hCur / 2f;
        int sideSlots = hNb > 0f ? (int) (sideRoom / hNb) : 2;
        if (sideSlots < 1) {
            sideSlots = 1;
        }
        if (sideSlots > 4) {
            sideSlots = 4;
        }

        textPaint.setTextSize(curPx);
        for (int slot = -sideSlots; slot <= sideSlots; slot++) {
            int i = curIdx + slot;
            if (i < 0 || i >= lines.size()) {
                continue;
            }
            String text = lines.get(i).text == null ? "" : lines.get(i).text.trim();
            if (text.length() == 0) {
                continue;
            }
            boolean isCur = slot == 0;
            float px = isCur ? curPx : nbPx;
            textPaint.setTextSize(px);
            List<String> parts = splitText(text, availW);
            for (int k = 0; k < parts.size(); k++) {
                Row r = new Row();
                r.text = parts.get(k);
                r.isCur = isCur;
                r.px = parts.size() > 1 ? px * 0.94f : px;
                r.slot = slot;
                r.chars = r.text.length();
                r.h = parts.size() > 1 ? px * 1.52f : px * 1.95f;
                rows.add(r);
            }
        }
        if (rows.isEmpty()) {
            return;
        }

        // 卡拉OK 进度按当前行总字数分配（折行后两段共用同一个进度）
        int offset = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.isCur) {
                r.charsBefore = offset;
                offset += r.chars;
            }
        }
        totalCurChars = offset;

        float totalH = 0f;
        for (int i = 0; i < rows.size(); i++) {
            totalH += rows.get(i).h;
        }
        float maxH = h * 0.96f;
        while (totalH > maxH && rows.size() > 1) {
            int maxAbsSlot = 0;
            for (int i = 0; i < rows.size(); i++) {
                maxAbsSlot = Math.max(maxAbsSlot, Math.abs(rows.get(i).slot));
            }
            Row removed = null;
            for (int i = 0; i < rows.size(); i++) {
                if (Math.abs(rows.get(i).slot) == maxAbsSlot) {
                    removed = rows.remove(i);
                    break;
                }
            }
            if (removed == null) {
                break;
            }
            totalH -= removed.h;
        }

        float top = cy - totalH / 2f;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            r.baseline = top + r.h * 0.76f;
            top += r.h;
        }
        lastLineH = hNb;
    }

    /** 超宽折两行（按显示宽度找最接近中点的断点）。 */
    private List<String> splitText(String text, float availW) {
        List<String> one = new ArrayList<String>(1);
        one.add(text);
        if (text.length() <= 1) {
            return one;
        }
        float full = textPaint.measureText(text);
        if (full <= availW) {
            return one;
        }
        float half = full / 2f;
        float acc = 0f;
        int best = text.length() / 2;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 1; i < text.length(); i++) {
            acc += textPaint.measureText(text.substring(i - 1, i));
            float d = Math.abs(acc - half);
            if (d < bestDiff) {
                bestDiff = d;
                best = i;
            }
        }
        if (best <= 0 || best >= text.length()) {
            return one;
        }
        List<String> two = new ArrayList<String>(2);
        two.add(text.substring(0, best));
        two.add(text.substring(best));
        return two;
    }

    private void drawRow(Canvas canvas, Row r, float x, float y, long t, int alpha) {
        if (!r.isCur) {
            textPaint.setShader(null);
            textPaint.setTypeface(Typeface.DEFAULT);
            textPaint.setTextSize(r.px);
            textPaint.setFakeBoldText(false);
            textPaint.setAlpha(alpha);
            textPaint.setColor(LyricPainter.COL_NEIGHBOR);
            canvas.drawText(r.text, x, y, textPaint);
            textPaint.setAlpha(255);
            return;
        }
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textPaint.setAlpha(alpha);
        float frac = LyricPainter.charFraction(curProgress, totalCurChars, r.charsBefore, r.chars);
        LyricPainter.drawKaraoke(canvas, textPaint, r.text, x, y, frac, accent, r.px, t);
        textPaint.setAlpha(255);
    }

    /** 星尘音浪：底部起伏发光音浪线 + 上升星尘光点（纯矢量，无位图）。 */
    private void drawBackgroundFx(Canvas canvas, float w, float h, long t) {
        int faint = LyricPainter.withAlpha(accent, 70);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < 18; i++) {
            float seed = i * 137.51f;
            float sx = w * ((float) Math.sin(seed) * 0.5f + 0.5f);
            float phase = ((t / (2600f + i * 71f)) + i * 0.37f) % 1f;
            float sy = h - phase * h;
            float rr = (1.2f + (i % 3) * 0.45f) * density;
            dotPaint.setStyle(Paint.Style.FILL);
            int a = (int) (105 * (1f - phase));
            dotPaint.setColor(i % 3 == 0
                    ? LyricPainter.withAlpha(LyricPainter.secondary(accent), a)
                    : LyricPainter.withAlpha(accent, a));
            canvas.drawCircle(sx, sy, rr, dotPaint);
        }

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2f));
        linePaint.setColor(faint);
        float baseY = h - dp(10f);
        wavePath.reset();
        wavePath.moveTo(0f, baseY);
        float step = dp(8f);
        float vx = 0f;
        while (vx <= w) {
            float ph = vx / Math.max(1f, w) * 6.28f;
            wavePath.lineTo(vx, baseY + (float) Math.sin(ph + t / 500.0) * dp(5f));
            vx += step;
        }
        canvas.drawPath(wavePath, linePaint);
    }

    // ---------- 触摸定位（点歌词跳转，保留旧 LyricView 的能力） ----------

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (lines.isEmpty() || lastLineH <= 0f || seekListener == null) {
            return super.onTouchEvent(event);
        }
        if (event.getAction() == MotionEvent.ACTION_UP) {
            int offset = Math.round((event.getY() - lastCenterY) / lastLineH);
            int idx = curIdx + offset;
            if (idx >= 0 && idx < lines.size()) {
                seekListener.onSeek(lines.get(idx).timeMs);
            }
            return true;
        }
        return true;
    }
}
