package com.beibei.kgmusic.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.HorizontalScrollView;

/**
 * TV 首页行容器：不消费任何方向键。
 * 系统 HorizontalScrollView 会把左右键吃掉去自己滚动，导致 Activity 的焦点控制器收不到按键；
 * 这里统一返回 false，把方向键全部交给 Activity 自己算焦点，滚动由焦点控制器显式调用。
 */
public final class TvRowScrollView extends HorizontalScrollView {

    public TvRowScrollView(Context ctx) {
        super(ctx);
    }

    public TvRowScrollView(Context ctx, AttributeSet attrs) {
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
