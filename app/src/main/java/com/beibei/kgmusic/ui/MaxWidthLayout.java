package com.beibei.kgmusic.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

import com.beibei.kgmusic.R;

/**
 * 限宽容器：车机横屏 1024 宽时，表单/设置项铺满整行会变成"条幅"，
 * 很难看。这里把内容宽度夹到一个上限，配合 layout_gravity=center_horizontal 居中。
 *
 * 手机竖屏（360dp 宽）时上限不生效，自然铺满。
 */
public final class MaxWidthLayout extends LinearLayout {

    private int maxWidth = Integer.MAX_VALUE;

    public MaxWidthLayout(Context ctx) {
        super(ctx);
        init(ctx, null, 0);
    }

    public MaxWidthLayout(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx, attrs, 0);
    }

    public MaxWidthLayout(Context ctx, AttributeSet attrs, int defStyle) {
        super(ctx, attrs, defStyle);
        init(ctx, attrs, defStyle);
    }

    private void init(Context ctx, AttributeSet attrs, int defStyle) {
        if (attrs != null) {
            TypedArray a = ctx.obtainStyledAttributes(attrs, R.styleable.MaxWidthLayout, defStyle, 0);
            maxWidth = a.getDimensionPixelSize(R.styleable.MaxWidthLayout_ka_maxWidth, Integer.MAX_VALUE);
            a.recycle();
        }
    }

    public void setMaxWidth(int px) {
        this.maxWidth = px;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int mode = View.MeasureSpec.getMode(widthMeasureSpec);
        int size = View.MeasureSpec.getSize(widthMeasureSpec);
        if (mode != View.MeasureSpec.UNSPECIFIED && size > maxWidth) {
            widthMeasureSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
