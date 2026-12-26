package com.beibei.kgmusic.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.beibei.kgmusic.util.KLog;

/** 开机广播占位（签到已改为「登录态就绪即领」，不再依赖闹钟调度）。 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        KLog.i("BootReceiver", "开机（签到自动触发已随 App 启动执行）");
    }
}
