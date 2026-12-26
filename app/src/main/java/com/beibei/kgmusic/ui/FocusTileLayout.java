package com.beibei.kgmusic.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.LinearLayout;

import com.beibei.kgmusic.R;

/**
 * 可聚焦卡片容器。
 *
 * API17 的坑：焦点描边如果画在 background 上，会被封面 ImageView 盖住；
 * 用 duplicateParentState + 覆盖层 View 又不可靠（父状态变化不会通知子 View 重绘）。
 * 唯一稳的做法是在 dispatchDraw 里、所有子 View 画完之后再描一圈。
 */
public final class FocusTileLayout extends LinearLayout {

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float radius;

    public FocusTileLayout(Context ctx) {
        super(ctx);
        init(ctx, null, 0);
    }

    public FocusTileLayout(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx, attrs, 0);
    }

    public FocusTileLayout(Context ctx, AttributeSet attrs, int defStyle) {
        super(ctx, attrs, defStyle);
        init(ctx, attrs, defStyle);
    }

    private void init(Context ctx, AttributeSet attrs, int defStyle) {
        radius = ctx.getResources().getDimension(R.dimen.cover_radius);
        if (attrs != null) {
            TypedArray a = ctx.obtainStyledAttributes(attrs, R.styleable.CoverView, defStyle, 0);
            radius = a.getDimension(R.styleable.CoverView_ka_radius, radius);
            a.recycle();
        }
        setWillNotDraw(false);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xFFE11D48);
        ring.setStrokeWidth(ctx.getResources().getDisplayMetrics().density * 2f);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (isFocused() || isSelected()) {
            float inset = getResources().getDisplayMetrics().density * 0.5f;
            rect.set(inset, inset, getWidth() - inset, getHeight() - inset);
            float r = Math.max(2f, radius - inset);
            canvas.drawRoundRect(rect, r, r, ring);
        }
    }
}
