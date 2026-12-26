package com.beibei.kgmusic;

import android.app.Application;

import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.WyDirect;
import com.beibei.kgmusic.util.DpiUtil;

/** 全局入口：保证 Prefs / DPI 基准在任何 Activity/Service 之前初始化。 */
public final class KaApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        DpiUtil.init(this);
        WyDirect.init(this);
    }
}
