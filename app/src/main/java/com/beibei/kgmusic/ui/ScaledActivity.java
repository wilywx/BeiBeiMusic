package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;

import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.util.DpiUtil;

/**
 * 所有界面的统一基类：按设置页 DPI 档位覆盖 densityDpi。
 * 设置页改档后返回时，onResume 检测到档位变化就重建界面，立刻生效。
 */
public abstract class ScaledActivity extends Activity {

    private int appliedScaleIdx = -1;

    @Override
    protected void attachBaseContext(Context newBase) {
        appliedScaleIdx = Prefs.getUiScaleIdx();
        super.attachBaseContext(DpiUtil.wrap(newBase, appliedScaleIdx));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (appliedScaleIdx >= 0 && Prefs.getUiScaleIdx() != appliedScaleIdx) {
            recreate();
        }
    }
}
