package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import com.beibei.kgmusic.data.HistoryStore;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.player.MusicService;

import java.util.List;

/**
 * 三 Tab 首页已退役（竖屏/横屏统一进 TvHomeActivity 四行信息流）。
 * 本页只作通知打开的兜底入口：onCreate 立刻转发到 TvHomeActivity。
 * playQueue 保留为列表页点歌的播放队列入口。
 */
public final class MainActivity extends ScaledActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 启动即续播：有上次现场且设置项开启时恢复队列并从上次位置播（进程内只做一次）
        MusicService.restoreIfEnabled(this);
        startActivity(new Intent(this, TvHomeActivity.class));
        finish();
    }

    /**
     * 播放队列入口（SongListActivity / TvHomeActivity 共用）：
     * 整批进播放列表，从点击的那首开始播，然后进播放页。
     */
    public static void playQueue(Context ctx, List<Song> queue, int index) {
        if (queue == null || queue.isEmpty() || index < 0 || index >= queue.size()) {
            return;
        }
        HistoryStore.add(ctx, queue.get(index));
        Intent i = new Intent(ctx, MusicService.class);
        i.setAction(MusicService.ACTION_PLAY);
        i.putExtra(MusicService.EXTRA_QUEUE, new java.util.ArrayList<Song>(queue));
        i.putExtra(MusicService.EXTRA_INDEX, index);
        ctx.startService(i);
        Intent p = new Intent(ctx, PlayerActivity.class);
        ctx.startActivity(p);
    }
}
