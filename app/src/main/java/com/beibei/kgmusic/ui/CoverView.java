package com.beibei.kgmusic.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.ImageView;

import com.beibei.kgmusic.R;

/**
 * API17 没有 clipToOutline，圆角封面必须自己裁：
 * 用 BitmapShader + 中心裁剪矩阵，直接往圆角矩形里画。
 *
 * 无图时画占位（深底 + 音符），避免出现「白卡」。
 */
public final class CoverView extends ImageView {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF ringRect = new RectF();
    private final Matrix matrix = new Matrix();
    private final Path notePath = new Path();

    private float radius;
    private boolean circle;
    private boolean square;
    /** 自适应正方形：取可用宽高的较小值，并夹在 maxSize 以内。 */
    private boolean fit;
    private int maxSize;
    private String placeholderText;

    public CoverView(Context ctx) {
        super(ctx);
        init(ctx, null, 0);
    }

    public CoverView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx, attrs, 0);
    }

    public CoverView(Context ctx, AttributeSet attrs, int defStyle) {
        super(ctx, attrs, defStyle);
        init(ctx, attrs, defStyle);
    }

    private void init(Context ctx, AttributeSet attrs, int defStyle) {
        radius = ctx.getResources().getDimension(R.dimen.cover_radius);
        if (attrs != null) {
            TypedArray a = ctx.obtainStyledAttributes(attrs, R.styleable.CoverView, defStyle, 0);
            radius = a.getDimension(R.styleable.CoverView_ka_radius, radius);
            circle = a.getBoolean(R.styleable.CoverView_ka_circle, false);
            square = a.getBoolean(R.styleable.CoverView_ka_square, false);
            fit = a.getBoolean(R.styleable.CoverView_ka_fit, false);
            maxSize = (int) a.getDimension(R.styleable.CoverView_ka_maxSize, 0f);
            a.recycle();
        }
        bgPaint.setColor(0xFF1B2334);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(0xFFE11D48);
        ringPaint.setStrokeWidth(dp(2));
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /**
     * 父容器（列表项/卡片）处于遥控器焦点态时，子 View 拿到的是 state_focused，
     * 但 isFocused() 为 false，所以直接查 drawable 状态。
     */
    private boolean inFocusState() {
        int[] st = getDrawableState();
        for (int s : st) {
            if (s == android.R.attr.state_focused || s == android.R.attr.state_selected) {
                return true;
            }
        }
        return false;
    }

    private void drawFocusRing(Canvas canvas, float r) {
        float inset = dp(1);
        ringRect.set(inset, inset, getWidth() - inset, getHeight() - inset);
        float rr = Math.max(2f, r - inset);
        canvas.drawRoundRect(ringRect, rr, rr, ringPaint);
    }

    public void setRadiusPx(float r) {
        this.radius = r;
        invalidate();
    }

    /** 无图时显示的文字占位（头像用首字，歌单用音符）。 */
    public void setPlaceholderText(String text) {
        this.placeholderText = text;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (square) {
            int w = getMeasuredWidth();
            if (w > 0) {
                setMeasuredDimension(w, w);
            }
        } else if (fit) {
            // 高度不够时自动缩小，横屏手机（高度仅 300~360dp）才不会把控制行挤出屏幕
            int s = Math.min(getMeasuredWidth(), getMeasuredHeight());
            if (maxSize > 0 && s > maxSize) {
                s = maxSize;
            }
            if (s > 0) {
                setMeasuredDimension(s, s);
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        rect.set(0, 0, w, h);
        float r = circle ? Math.min(w, h) / 2f : radius;

        Bitmap bmp = null;
        Drawable d = getDrawable();
        if (d instanceof BitmapDrawable) {
            bmp = ((BitmapDrawable) d).getBitmap();
        }
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() <= 0) {
            drawPlaceholder(canvas, r);
            return;
        }

        // centerCrop：按较大比例铺满，再居中
        float sx = w / (float) bmp.getWidth();
        float sy = h / (float) bmp.getHeight();
        float scale = Math.max(sx, sy);
        matrix.reset();
        matrix.postScale(scale, scale);
        matrix.postTranslate((w - bmp.getWidth() * scale) / 2f,
                (h - bmp.getHeight() * scale) / 2f);

        BitmapShader shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setShader(null);
    }

    private void drawPlaceholder(Canvas canvas, float r) {
        canvas.drawRoundRect(rect, r, r, bgPaint);
        float cx = rect.width() / 2f;
        float cy = rect.height() / 2f;
        if (placeholderText != null && placeholderText.length() > 0) {
            // 文字占位：头像首字 / 首字母，沙金色，比灰色小人图标干净
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(0xFFD6A57E);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTextSize(Math.min(rect.width(), rect.height()) * 0.44f);
            tp.setFakeBoldText(true);
            canvas.drawText(placeholderText.substring(0, 1), cx, cy + tp.getTextSize() * 0.35f, tp);
            return;
        }
        float s = Math.min(rect.width(), rect.height()) * 0.20f;
        notePath.reset();
        // 符头
        notePath.addCircle(cx - s * 0.55f, cy + s * 0.85f, s * 0.52f, Path.Direction.CW);
        // 符干
        notePath.addRect(cx - s * 0.10f, cy - s * 0.95f, cx + s * 0.10f, cy + s * 0.95f,
                Path.Direction.CW);
        // 符尾
        notePath.addRect(cx + s * 0.10f, cy - s * 0.95f, cx + s * 0.72f, cy - s * 0.52f,
                Path.Direction.CW);
        bgPaint.setColor(0xFF2B3546);
        canvas.drawPath(notePath, bgPaint);
        bgPaint.setColor(0xFF1B2334);
    }
}
