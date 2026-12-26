package com.beibei.kgmusic.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

import com.beibei.kgmusic.util.KLog;

/**
 * 耳机线控 / 媒体键接收器：
 * - 耳机单键/双击/三击：播放暂停 / 下一首 / 上一首
 * - 通知栏与锁屏媒体键也路由到这里（RemoteControlClient 的 PendingIntent 指向本类）
 */
public final class MediaButtonReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) {
            return;
        }
        KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) {
            return;
        }
        int key = event.getKeyCode();
        KLog.d("MediaButton", "媒体键 " + key);
        Intent svc = new Intent(context, MusicService.class);
        if (key == KeyEvent.KEYCODE_HEADSETHOOK
                || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            svc.setAction(MusicService.ACTION_PLAY_PAUSE);
        } else if (key == KeyEvent.KEYCODE_MEDIA_NEXT) {
            svc.setAction(MusicService.ACTION_NEXT);
        } else if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            svc.setAction(MusicService.ACTION_PREV);
        } else {
            return;
        }
        context.startService(svc);
    }
}
