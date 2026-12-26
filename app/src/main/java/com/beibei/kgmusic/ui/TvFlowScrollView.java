package com.beibei.kgmusic.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.ScrollView;

/**
 * 横屏 TV 首页的纵向滚动容器。
 *
 * 四个方向键一律返 false 交给 Activity 自己算焦点：ScrollView 默认会把上下键
 * 吃掉去滚动自己，导致焦点控制器永远收不到按键（表现就是"按下去不动"）。
 * 滚动由焦点控制器在换行时显式调用 smoothScrollTo。
 */
public final class TvFlowScrollView extends ScrollView {

    public TvFlowScrollView(Context ctx) {
        super(ctx);
    }

    public TvFlowScrollView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                return false;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }
}
