package com.beibei.kgmusic.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;

/**
 * 歌词绘制公共部分（大屏特效歌词 + 小播放条单行歌词共用）。
 *
 * 只做三件事：颜色工具、卡拉OK 渐变高亮、裁切推进。不含任何状态，
 * 两个视图各持自己的进度与排版，避免以后改效果要改两份。
 */
final class LyricPainter {

    static final int COL_UNLIT = 0xFFC8CDD9;
    static final int COL_NEIGHBOR = 0xFF8B97AC;

    private LyricPainter() {
    }

    static int withAlpha(int color, int alpha) {
        int a = alpha < 0 ? 0 : (alpha > 255 ? 255 : alpha);
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    /** 同色相提亮（去饱和 + 拉高亮度），用作已唱文字的基色。 */
    static int brighten(int color, float v) {
        float[] hsv = new float[3];
        Color.RGBToHSV(Color.red(color), Color.green(color), Color.blue(color), hsv);
        hsv[1] = Math.max(0.25f, Math.min(0.80f, hsv[1] * 0.72f));
        hsv[2] = v;
        return Color.HSVToColor(hsv);
    }

    /** 同色相偏紫的辅助色（星尘点用），保证和封面主色统一。 */
    static int secondary(int color) {
        float[] hsv = new float[3];
        Color.RGBToHSV(Color.red(color), Color.green(color), Color.blue(color), hsv);
        hsv[0] = (hsv[0] + 42f) % 360f;
        hsv[1] = Math.max(0.35f, Math.min(0.85f, hsv[1] * 0.85f));
        hsv[2] = 0.95f;
        return Color.HSVToColor(hsv);
    }

    /**
     * 画一行卡拉OK：先整行暗色，再按 frac 从左往右裁一段「渐变 + 流动光带」的高亮。
     *
     * 注意：安卓4.4 上给文字加 setShadowLayer 会让每帧重新生成模糊，直接掉帧，
     * 所以发光靠渐变里的高亮白带模拟，不用阴影。
     */
    static void drawKaraoke(Canvas canvas, TextPaint paint, String text, float cx, float baseline,
                            float frac, int accent, float textSizePx, long fxNow) {
        paint.setTextSize(textSizePx);
        paint.setShader(null);
        paint.setColor(COL_UNLIT);
        paint.setFakeBoldText(true);
        canvas.drawText(text, cx, baseline, paint);

        if (frac <= 0.002f) {
            paint.setFakeBoldText(false);
            return;
        }

        int bright = brighten(accent, 0.92f);
        paint.setColor(bright);

        float width = paint.measureText(text);
        if (frac < 0.998f) {
            // 横向缓慢流动的渐变：只有这点是在每帧新建对象（约百字节）
            float span = textSizePx * 4.2f;
            float shift = ((fxNow % 3600L) / 3600f - 0.5f) * textSizePx * 2.6f;
            paint.setShader(new LinearGradient(
                    cx - span + shift, 0f, cx + span + shift, 0f,
                    new int[]{bright, withAlpha(0xFFFFFFFF, 235), bright},
                    new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP));
        }

        if (frac >= 0.998f) {
            canvas.drawText(text, cx, baseline, paint);
        } else {
            float left = cx - width / 2f;
            int save = canvas.save();
            canvas.clipRect(left, baseline - textSizePx * 1.5f,
                    left + width * frac, baseline + textSizePx * 0.6f);
            canvas.drawText(text, cx, baseline, paint);
            canvas.restoreToCount(save);
        }
        paint.setShader(null);
        paint.setFakeBoldText(false);
    }

    /** 当前行内的逐字进度：0..1。 */
    static float charFraction(float progress, int totalChars, int charsBefore, int chars) {
        if (totalChars <= 0 || chars <= 0) {
            return 0f;
        }
        float f = (progress * totalChars - charsBefore) / chars;
        return f < 0f ? 0f : (f > 1f ? 1f : f);
    }

    static Paint newPaint() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL);
        return p;
    }
}
