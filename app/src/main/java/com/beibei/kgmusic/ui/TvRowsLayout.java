package com.beibei.kgmusic.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/**
 * 四行信息流的宿主容器：让当前获得焦点的那一行**最后绘制**。
 *
 * 焦点卡片放大后必然向下（向上）溢出本行约 9dp。LinearLayout 默认按子 View 顺序绘制，
 * 后一行会盖在前一行溢出部分上面，表现就是"选中卡片的标题被切一半"。
 * 只改绘制顺序（不改布局顺序），被放大的那一行永远在最上层。
 */
public final class TvRowsLayout extends LinearLayout {

    private int focusIndex = -1;

    public TvRowsLayout(Context ctx) {
        super(ctx);
        init();
    }

    public TvRowsLayout(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        setChildrenDrawingOrderEnabled(true);
    }

    /** 传 -1 表示没有某一行处于焦点。 */
    public void setFocusIndex(int index) {
        if (focusIndex == index) {
            return;
        }
        focusIndex = index;
        invalidate();
    }

    @Override
    protected int getChildDrawingOrder(int childCount, int i) {
        if (focusIndex < 0 || focusIndex >= childCount) {
            return i;
        }
        int last = childCount - 1;
        if (i == last) {
            return focusIndex;
        }
        if (i >= focusIndex) {
            return i + 1;
        }
        return i;
    }
}
