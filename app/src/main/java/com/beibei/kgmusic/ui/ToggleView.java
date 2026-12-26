package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * 自绘胶囊开关。
 *
 * API17 上没有 SwitchCompat，系统 CheckBox 换 drawable 只能做出"一个红点"，
 * 用户看不出那是开关还是状态灯。这里自己画：轨道 + 白色滑钮 + 位移动画。
 * 不抢焦点：焦点交给外层行，遥控器 OK 键点行即切换。
 */
public final class ToggleView extends View {

    private static final int TRACK_OFF = 0xFF2A3444;
    private static final int TRACK_ON = 0xFFE11D48;
    private static final int KNOB = 0xFFFFFFFF;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final float trackW;
    private final float trackH;
    private final float pad;

    private boolean checked;
    private float pos;      // 0=关 1=开，动画中间态
    private float target;

    public ToggleView(Context ctx) {
        this(ctx, null);
    }

    public ToggleView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        float d = ctx.getResources().getDisplayMetrics().density;
        trackW = 42f * d;
        trackH = 22f * d;
        pad = 3f * d;
        trackPaint.setStyle(Paint.Style.FILL);
        knobPaint.setStyle(Paint.Style.FILL);
        knobPaint.setColor(KNOB);
        setClickable(false);
        setFocusable(false);
    }

    public boolean isChecked() {
        return checked;
    }

    public void setChecked(boolean value) {
        if (checked == value) {
            return;
        }
        checked = value;
        target = value ? 1f : 0f;
        if (getWidth() == 0) {
            pos = target;   // 还没测量，直接就位，避免首帧动画
        }
        invalidate();
    }

    /** 点击行时调用。 */
    public void toggle() {
        setChecked(!checked);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(Math.round(trackW), Math.round(trackH));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float d = target - pos;
        if (Math.abs(d) > 0.01f) {
            pos += d * 0.3f;
            postInvalidateDelayed(16);
        } else {
            pos = target;
        }

        float r = h / 2f;
        rect.set(0, 0, w, h);
        trackPaint.setColor(blend(TRACK_OFF, TRACK_ON, pos));
        canvas.drawRoundRect(rect, r, r, trackPaint);

        float kr = (h - pad * 2f) / 2f;
        float cx = pad + kr + (w - pad * 2f - kr * 2f) * pos;
        knobPaint.setColor(KNOB);
        knobPaint.setAlpha((int) (200 + 55 * Math.max(pos, 1f - pos)));
        canvas.drawCircle(cx, h / 2f, kr, knobPaint);
    }

    private static int blend(int from, int to, float t) {
        if (t <= 0f) {
            return from;
        }
        if (t >= 1f) {
            return to;
        }
        int a = (int) ((from >>> 24) + (((to >>> 24) - (from >>> 24)) * t));
        int r = (int) (((from >> 16) & 0xFF) + ((((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t));
        int g = (int) (((from >> 8) & 0xFF) + ((((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t));
        int b = (int) ((from & 0xFF) + (((to & 0xFF) - (from & 0xFF)) * t));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
