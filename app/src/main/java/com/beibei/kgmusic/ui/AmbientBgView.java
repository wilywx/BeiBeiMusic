package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import com.beibei.kgmusic.data.Prefs;

/**
 * 播放页全屏氛围底：参考 Muriel AmbientBackground 的四层叠加——
 * 斜向底色 + 左上/右下双光晕 + 顶部微光，再叠全屏粒子上飘和底部波浪。
 * 铺在 player_root 最底层，横竖屏共用一套，切歌随封面主色换。
 */
public final class AmbientBgView extends View {

    private final Handler ticker = new Handler();
    private boolean tickScheduled;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            tickScheduled = false;
            if (!attached || !playing) {
                return;
            }
            invalidate();
            scheduleTick();
        }
    };

    /** 只在播放态调度帧；暂停时不再 post，粒子/波浪相位锁住不动。 */
    private void scheduleTick() {
        if (tickScheduled || !attached || !playing) {
            return;
        }
        tickScheduled = true;
        ticker.postDelayed(tick, 45L);
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint coverMask = new Paint();
    private final android.graphics.Rect coverDst = new android.graphics.Rect();
    private final Path wave = new Path();
    /** 专辑封面背景：只持有 ImageLoader 缓存里的同一张引用，不额外占内存、不 recycle。 */
    private android.graphics.Bitmap coverBmp;
    private boolean coverOn = true;

    private LinearGradient base;
    private RadialGradient glowA;
    private RadialGradient glowB;
    private LinearGradient sheen;

    private int accent = 0xFFE11D48;
    private boolean attached;
    private boolean atmosOn = true;
    private boolean fxOn = true;
    private int w;
    private int h;
    private boolean playing;
    private long fxClock;
    private long fxAt;

    public AmbientBgView(Context c, AttributeSet a) {
        super(c, a);
        setWillNotDraw(false);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
        fxAt = SystemClock.uptimeMillis();
        atmosOn = Prefs.isAtmosBg();
        fxOn = Prefs.isLyricFullFx();
        coverOn = Prefs.isCoverBg();
    }

    /** 切歌/旋转后把封面交给背景层。传 null 清掉。 */
    public void setCover(android.graphics.Bitmap bmp) {
        coverBmp = bmp;
        invalidate();
    }

    public void setAccent(int a) {
        accent = a;
        atmosOn = Prefs.isAtmosBg();
        fxOn = Prefs.isLyricFullFx();
        coverOn = Prefs.isCoverBg();
        buildShaders();
        invalidate();
    }

    /** 设置页开关变化后重读开关（切歌回调未必触发时用）。 */
    public void refreshOptions() {
        atmosOn = Prefs.isAtmosBg();
        fxOn = Prefs.isLyricFullFx();
        coverOn = Prefs.isCoverBg();
        invalidate();
    }

    /** 播放/暂停切换：冻结粒子与波浪相位，暂停时特效停在原地不动。 */
    public void setPlaying(boolean value) {
        if (playing == value) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (playing) {
            fxClock = fxNow();
        }
        playing = value;
        if (value) {
            fxAt = now;
            scheduleTick();
        } else {
            tickScheduled = false;
            ticker.removeCallbacks(tick);
            invalidate();
        }
    }

    private long fxNow() {
        return playing ? fxClock + (SystemClock.uptimeMillis() - fxAt) : fxClock;
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
        buildShaders();
    }

    private static int scaleV(int color, float v) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = Math.max(0f, Math.min(1f, hsv[2] * v));
        hsv[1] = Math.max(0f, Math.min(1f, hsv[1] * 0.92f));
        return Color.HSVToColor(hsv);
    }

    private static int withA(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private void buildShaders() {
        if (w <= 0 || h <= 0) {
            return;
        }
        float fW = w;
        float fH = h;
        int dark = scaleV(accent, 0.24f);
        base = new LinearGradient(0f, 0f, fW * 0.35f, fH, dark, 0xFF0B0E14,
                Shader.TileMode.CLAMP);

        float max = Math.max(w, h);
        glowA = new RadialGradient(fW * 0.14f, fH * 0.06f, max * 0.62f,
                new int[] {withA(accent, 0x70), withA(accent, 0x00)},
                new float[] {0f, 1f}, Shader.TileMode.CLAMP);
        glowB = new RadialGradient(fW * 0.92f, fH * 0.96f, max * 0.55f,
                new int[] {withA(accent, 0x52), withA(accent, 0x00)},
                new float[] {0f, 1f}, Shader.TileMode.CLAMP);
        sheen = new LinearGradient(0f, 0f, 0f, fH * 0.28f,
                0x12FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        scheduleTick();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        tickScheduled = false;
        ticker.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (w <= 0 || h <= 0) {
            return;
        }
        if (base == null) {
            buildShaders();
        }
        canvas.drawColor(0xFF0B0E14);
        if (atmosOn) {
            fill.setShader(base);
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(glowA);
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(glowB);
            canvas.drawRect(0f, 0f, w, h, fill);
            fill.setShader(sheen);
            canvas.drawRect(0f, 0f, w, h * 0.28f, fill);
            fill.setShader(null);
        }
        long t = fxNow();
        // 专辑封面淡淡铺底：centerCrop 铺满 + 缓慢呼吸放大（1.00→1.12→1.00，14s 一轮）。
        // 绘制在光晕之上、粒子之下；低 alpha + 暗色遮罩保证歌词文字可读。
        if (coverOn && coverBmp != null && !coverBmp.isRecycled()) {
            float bw = coverBmp.getWidth();
            float bh = coverBmp.getHeight();
            if (bw > 0f && bh > 0f) {
                double phase = (t % 14000L) / 14000.0 * Math.PI * 2.0;
                float breath = 1.06f + 0.06f * (float) Math.cos(phase);
                float scale = Math.max(w / bw, h / bh) * breath;
                int dw = Math.round(bw * scale);
                int dh = Math.round(bh * scale);
                int cx = (w - dw) / 2;
                int cy = (h - dh) / 2;
                coverDst.set(cx, cy, cx + dw, cy + dh);
                coverPaint.setAlpha(70);
                canvas.drawBitmap(coverBmp, null, coverDst, coverPaint);
                // 只压暗封面区域（这里就是全屏），保留下面光晕的层次
                coverMask.setColor(0x8C0B0E14);
                canvas.drawRect(coverDst, coverMask);
            }
        }
        if (fxOn) {
            float density = getResources().getDisplayMetrics().density;
            for (int i = 0; i < 26; i++) {
                float seed = i * 137.51f;
                float sx = w * ((float) Math.sin(seed) * 0.5f + 0.5f);
                float phase = ((t / (2600f + i * 71f)) + i * 0.37f) % 1f;
                float sy = h - phase * h;
                float rr = (1.2f + (i % 3) * 0.45f) * density;
                int a = (int) (100 * (1f - phase));
                dot.setColor(withA(i % 3 == 0 ? accent : Color.WHITE, a));
                canvas.drawCircle(sx, sy, rr, dot);
            }
            line.setColor(withA(accent, 0x46));
            float baseY = h - 10f * density;
            wave.reset();
            wave.moveTo(0f, baseY);
            float step = 8f * density;
            for (float vx = 0f; vx <= w; vx += step) {
                float ph = vx / Math.max(1f, w) * 6.28f;
                wave.lineTo(vx, baseY + (float) Math.sin(ph + t / 500.0) * 5f * density);
            }
            canvas.drawPath(wave, line);
        }
    }
}
