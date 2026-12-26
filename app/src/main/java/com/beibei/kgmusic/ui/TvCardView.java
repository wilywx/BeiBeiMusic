package com.beibei.kgmusic.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;

import com.beibei.kgmusic.R;

/**
 * TV 首页卡片。
 *
 * 关键设计：**布局尺寸按放大后的尺寸分配**（封面槽位 = cover_tv），
 * 未选中时整体缩到 1/1.14（视觉上正好等于旧「每日推荐」的封面大小），
 * 选中时放大到 1.0，刚好占满自己的盒子。
 *
 * 这样放大永远不会超出布局边界 —— 不会被父容器裁掉，也不会溢出到下一行被盖住。
 * 之前"放大后标题只剩一半"的根因，就是在 1.0 的盒子里再放大 1.14，溢出部分必然出事。
 *
 * API17 没有 elevation，阴影/描边仍然自绘；焦点态由 Activity 显式下发，不依赖系统焦点事件顺序。
 */
public final class TvCardView extends LinearLayout {

    /** 选中态相对未选中态的放大倍数。 */
    private static final float FOCUS_SCALE = 1.14f;
    /** 未选中态 = 1/放大倍数，保证最外层（选中）永远不超出布局盒子。 */
    private static final float BASE_SCALE = 1f / FOCUS_SCALE;
    private static final int ANIM_MS = 140;

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF glowRect = new RectF();

    private final float density;
    private final float radius;

    private boolean focused;

    public TvCardView(Context ctx) {
        this(ctx, null);
    }

    public TvCardView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        density = ctx.getResources().getDisplayMetrics().density;
        radius = ctx.getResources().getDimension(R.dimen.cover_radius);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0xFFE11D48);
        ring.setStrokeWidth(2f * density);
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);
        // 初始就是未选中态，直接落位，避免首帧闪一下大图
        setScaleX(BASE_SCALE);
        setScaleY(BASE_SCALE);
    }

    /** 焦点切换：只在 1/1.14 与 1.0 之间动，两个方向都留在布局盒子里。 */
    public void setCardFocused(boolean on) {
        if (focused == on) {
            return;
        }
        focused = on;
        float target = on ? 1f : BASE_SCALE;
        animate().scaleX(target).scaleY(target)
                .setDuration(ANIM_MS)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        invalidate();
    }

    public boolean isCardFocused() {
        return focused;
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction,
                                  android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        setCardFocused(gainFocus);
    }

    /** 封面区域：卡片第一个子 View 的边界（描边只包封面，不包下面那行标题）。 */
    private boolean coverRect(RectF out) {
        if (getChildCount() == 0) {
            return false;
        }
        View c = getChildAt(0);
        if (c.getWidth() <= 0 || c.getHeight() <= 0) {
            return false;
        }
        out.set(c.getLeft(), c.getTop(), c.getRight(), c.getBottom());
        return true;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (focused && coverRect(rect)) {
            // 发光：三层递减透明度的圆角矩形，模拟 elevation 投影（API17 没有 elevation）。
            // 只铺在封面四周，不做大面积晕染，否则会在标题下方糊出一块灰底。
            for (int i = 3; i >= 1; i--) {
                float e = i * 1.8f * density;
                int alpha = 0x1C * i / 3;
                glow.setColor((alpha << 24) | 0x00E11D48);
                glowRect.set(rect.left - e, rect.top - e, rect.right + e, rect.bottom + e);
                canvas.drawRoundRect(glowRect, radius + e, radius + e, glow);
            }
        }
        super.dispatchDraw(canvas);
        if (focused && coverRect(rect)) {
            float inset = density;
            rect.inset(inset, inset);
            canvas.drawRoundRect(rect, Math.max(2f, radius - inset),
                    Math.max(2f, radius - inset), ring);
        }
    }
}
