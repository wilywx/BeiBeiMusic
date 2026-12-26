package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.FavStore;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.ImageLoader;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.KwDirect;
import com.beibei.kgmusic.net.LrcParser;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.player.MusicService;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** 播放页：单套布局横竖自适应（左右两栏，窄屏封面自动缩小），歌词居中滚动，队列/模式/收藏。 */
public final class PlayerActivity extends ScaledActivity {

    /** 冷启动「有现场回播放页」的标记：首页已 finish，栈里只剩播放页，返回必须重建首页。 */
    static final String EXTRA_SOLO_TASK = "solo_task";

    private View playerRoot;
    private AmbientBgView ambientBg;
    private ImageView cover;
    private TextView title;
    private TextView artist;
    private TextView album;
    private TextView albumDot;
    private TextView timeCur;
    private TextView timeTotal;
    private SeekBarLite seek;
    private ImageButton btnBack;
    private ImageButton btnPlay;
    private ImageButton btnPrev;
    private ImageButton btnNext;
    private ImageButton btnMode;
    private ImageButton btnFav;
    private ImageButton btnQueue;
    private TextView playerError;
    private TextView playerHeader;
    private LyricFxView lyricView;
    private FrameLayoutHost lyricHost;
    private View portraitGroup;
    private View landscapeGroup;
    /** 当前可见组（bindControls 按它的作用域找按钮，避免绑到隐藏组的实例上）。 */
    private View controlGroup;
    private boolean landscapeMode;
    private String lastTitle = "";
    private String lastFavKey = "";

    private final Handler ui = new Handler();

    /** 最近一次广播来的播放位置 + 收到时刻，用于本地插值（不用等 500ms 心跳）。 */
    private long lastPosMs;
    private long lastPosAt;
    /** 连续快进还没提交的目标位置；-1 表示没有待提交的跳转。 */
    private long pendingSeekMs = -1L;
    private Toast seekToast;

    private static final long SEEK_COMMIT_DELAY = 320L;

    /** 本地进度循环（500ms）：直接读服务静态 positionMs，不再靠全局广播喂进度。
     *  广播只处理真状态变化（切歌/播放暂停/报错），避免 2 次/秒的隐式广播
     *  周期性压 system_server，把桌面 MediaController 的逐帧 IPC 挤卡。 */
    private final Runnable posTicker = new Runnable() {
        @Override
        public void run() {
            if (MusicService.isPlaying && MusicService.durationMs > 0) {
                long pos = Math.max(0L, MusicService.positionMs);
                lastPosMs = pos;
                lastPosAt = SystemClock.uptimeMillis();
                if (pendingSeekMs < 0 && !seek.isDragging()) {
                    seek.setFraction((float) pos / MusicService.durationMs);
                }
                timeCur.setText(formatTime(pos));
                if (lyricView != null) {
                    lyricView.setProgress(pos);
                }
            }
            ui.postDelayed(this, 500);
        }
    };

    private final Runnable seekCommit = new Runnable() {
        @Override
        public void run() {
            if (pendingSeekMs < 0) {
                return;
            }
            long target = pendingSeekMs;
            pendingSeekMs = -1L;
            startService(new Intent(PlayerActivity.this, MusicService.class)
                    .setAction(MusicService.ACTION_SEEK)
                    .putExtra(MusicService.EXTRA_POSITION, target));
        }
    };

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!MusicService.STATE_CHANGED.equals(intent.getAction())) {
                return;
            }
            if (intent.hasExtra("error")) {
                if (playerError != null) {
                    playerError.setText(intent.getStringExtra("error"));
                    playerError.setVisibility(View.VISIBLE);
                }
                return;
            }
            if (playerError != null) {
                playerError.setVisibility(View.GONE);
            }
            boolean playing = intent.getBooleanExtra("playing", false);
            btnPlay.setImageResource(playing
                    ? R.drawable.ic_pause : R.drawable.ic_play);
            long pos = intent.getLongExtra("positionMs", 0L);
            long dur = intent.getLongExtra("durationMs", 0L);
            lastPosMs = pos;
            lastPosAt = SystemClock.uptimeMillis();
            if (pendingSeekMs < 0 && !seek.isDragging()) {
                seek.setFraction(dur > 0 ? (float) pos / dur : 0f);
            }
            timeCur.setText(formatTime(pos));
            timeTotal.setText(formatTime(dur));
            String titleStr = intent.getStringExtra("title");
            title.setText(titleStr);
            refreshHeader();
            artist.setText(displayArtist(intent.getStringExtra("artist")));
            setAlbumText(intent.getStringExtra("album"));
            // 切歌后歌词必须跟着换（旧版只在 onStart 拉一次，按下一首后歌词一直是上一首的）
            if (!TextUtils.equals(titleStr, lastTitle)) {
                lastTitle = titleStr;
                loadLyric();
            }
            // 切歌后收藏按钮必须按新歌重算（否则上一首已收藏，下一首仍亮着红心）
            Song curSong = MusicService.currentSong;
            String favKey = curSong == null ? "" : (curSong.hash + "|" + curSong.source);
            if (!TextUtils.equals(favKey, lastFavKey)) {
                lastFavKey = favKey;
                refreshFav();
            }
            // 列表封面已改为按行懒加载：coverUrl 可能还没查过，这里统一兜底现查
            loadCoverFor(MusicService.currentSong, intent.getStringExtra("cover"));
            if (lyricView != null) {
                lyricView.setDurationMs(dur);
                lyricView.setPlaying(playing);
                lyricView.setProgress(pos);
            }
            if (ambientBg != null) {
                ambientBg.setPlaying(playing);
            }
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        // 设置页改了主题色/氛围开关后返回，重读开关即时生效
        if (ambientBg != null) {
            ambientBg.refreshOptions();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        playerRoot = findViewById(R.id.player_root);
        ambientBg = (AmbientBgView) findViewById(R.id.ambient_bg);
        portraitGroup = findViewById(R.id.group_portrait);
        landscapeGroup = findViewById(R.id.group_landscape);
        applyOrientation();
        bindViews();
        // 进页面先按实际播放态设按钮图标，不等第一个广播（续播时广播可能晚到）
        btnPlay.setImageResource(MusicService.isPlaying
                ? R.drawable.ic_pause : R.drawable.ic_play);

        if (MusicService.currentSong != null) {
            lastTitle = MusicService.currentSong.title;
            title.setText(MusicService.currentSong.title);
            artist.setText(displayArtist(MusicService.currentSong));
            setAlbumText(MusicService.currentSong.albumName);
            refreshHeader();
        } else {
            setAlbumText(null);
        }
        // 进页面先把进度条和时间摆到位，不用等第一个 500ms 广播
        lastPosMs = Math.max(0L, MusicService.positionMs);
        lastPosAt = SystemClock.uptimeMillis();
        if (MusicService.durationMs > 0) {
            seek.setFraction((float) lastPosMs / MusicService.durationMs);
        }
        timeCur.setText(formatTime(lastPosMs));
        timeTotal.setText(formatTime(MusicService.durationMs));

        bindControls();
        refreshFav();
        refreshMode();

        // 遥控器进播放页：焦点直接落到进度条（左右=快退/快进，OK=播放/暂停）
        seek.post(new Runnable() {
            @Override
            public void run() {
                seek.requestFocus();
            }
        });
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        // configChanges 吃掉重建：旋转后切组 + 重绑视图 + 重绑监听（横屏组的按钮
        // 只有在重绑后才有点击事件）+ 从静态状态补数据
        super.onConfigurationChanged(newConfig);
        applyOrientation();
        bindViews();
        bindControls();
        refreshStaticState();
    }

    /** 按方向切竖屏组/横屏组的显隐。 */
    private void applyOrientation() {
        landscapeMode = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        portraitGroup.setVisibility(landscapeMode ? View.GONE : View.VISIBLE);
        landscapeGroup.setVisibility(landscapeMode ? View.VISIBLE : View.GONE);
    }

    /**
     * 从当前可见组里重新绑定全部视图引用（两组 ID 相同、各有一套实例）。
     * 歌词实例只创建一次，随组切换移栽；监听每次重绑（实例换了）。
     */
    private void bindViews() {
        View g = landscapeMode ? landscapeGroup : portraitGroup;
        controlGroup = g;
        cover = (ImageView) g.findViewById(R.id.player_cover);
        title = (TextView) g.findViewById(R.id.player_title);
        artist = (TextView) g.findViewById(R.id.player_artist);
        album = (TextView) g.findViewById(R.id.player_album);
        albumDot = (TextView) g.findViewById(R.id.player_album_dot);
        timeCur = (TextView) g.findViewById(R.id.time_cur);
        timeTotal = (TextView) g.findViewById(R.id.time_total);
        seek = (SeekBarLite) g.findViewById(R.id.seek_bar);
        btnBack = (ImageButton) g.findViewById(R.id.btn_back);
        btnPlay = (ImageButton) g.findViewById(R.id.btn_play);
        btnPrev = (ImageButton) g.findViewById(R.id.btn_prev);
        btnNext = (ImageButton) g.findViewById(R.id.btn_next);
        btnMode = (ImageButton) g.findViewById(R.id.btn_mode);
        btnFav = (ImageButton) g.findViewById(R.id.btn_fav);
        btnQueue = (ImageButton) g.findViewById(R.id.btn_queue);
        playerError = (TextView) g.findViewById(R.id.player_error);
        playerHeader = (TextView) g.findViewById(R.id.player_header);

        FrameLayout host = (FrameLayout) g.findViewById(R.id.lyric_host);
        if (lyricHost == null || lyricHost.getParent() != host) {
            if (lyricHost != null && lyricHost.getParent() != null) {
                ((ViewGroup) lyricHost.getParent()).removeView(lyricHost);
            }
            if (lyricHost == null) {
                lyricHost = new FrameLayoutHost(this);
                lyricView = new LyricFxView(this);
                // 粒子/波浪已搬到全屏 AmbientBgView，歌词区不再画，避免局部重影
                lyricView.setFullFx(false);
                lyricView.setOnSeekListener(new LyricFxView.OnSeekListener() {
                    @Override
                    public void onSeek(long timeMs) {
                        startService(new Intent(PlayerActivity.this, MusicService.class)
                                .setAction(MusicService.ACTION_SEEK)
                                .putExtra(MusicService.EXTRA_POSITION, timeMs));
                    }
                });
                lyricHost.addView(lyricView);
            }
            host.addView(lyricHost);
        }
        // 歌词状态跟着服务走
        lyricView.setPlaying(MusicService.isPlaying);
        if (ambientBg != null) {
            ambientBg.setPlaying(MusicService.isPlaying);
        }
        lyricView.setProgress(MusicService.positionMs);
        lyricView.setDurationMs(MusicService.durationMs);
    }

    /** 旋转/重绑后把静态播放状态补回新视图（标题/进度/时间/歌词）。 */
    private void refreshStaticState() {
        if (MusicService.currentSong != null) {
            title.setText(MusicService.currentSong.title);
            artist.setText(displayArtist(MusicService.currentSong));
            setAlbumText(MusicService.currentSong.albumName);
        }
        refreshHeader();
        lastPosMs = Math.max(0L, MusicService.positionMs);
        lastPosAt = SystemClock.uptimeMillis();
        if (MusicService.durationMs > 0) {
            seek.setFraction((float) lastPosMs / MusicService.durationMs);
        }
        timeCur.setText(formatTime(lastPosMs));
        timeTotal.setText(formatTime(MusicService.durationMs));
        refreshFav();
        refreshMode();
        // 旋转后重绑的按钮引用必须按实际播放态刷图标
        btnPlay.setImageResource(MusicService.isPlaying
                ? R.drawable.ic_pause : R.drawable.ic_play);
        // 旋转后封面引用变了，重新加载（coverUrl 为空时按 rid 现查兜底）
        if (MusicService.currentSong != null) {
            loadCoverFor(MusicService.currentSong, null);
        }
        seek.post(new Runnable() {
            @Override
            public void run() {
                seek.requestFocus();
            }
        });
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(seekCommit);
        if (seekToast != null) {
            seekToast.cancel();
            seekToast = null;
        }
        super.onDestroy();
    }

    private void bindControls() {
        // 注意：必须走 controlGroup（当前可见组）的作用域查找。Activity 级 findViewById
        // 永远返回 XML 里排前面的竖屏组实例——横屏时会把监听绑到隐藏按钮上，横屏按钮点不动。
        ((ImageButton) controlGroup.findViewById(R.id.btn_back)).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleBack();
            }
        });
        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(PlayerActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_PLAY_PAUSE));
            }
        });
        // 长按播放键：定时播放快捷设置（15/30/45/60 分钟 + 取消）
        btnPlay.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showSleepQuickDialog();
                return true;
            }
        });
        btnPrev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(PlayerActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_PREV));
            }
        });
        btnNext.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(PlayerActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_NEXT));
            }
        });
        btnMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int next = (MusicService.mode + 1) % 3;
                MusicService.mode = next;
                refreshMode();
                startService(new Intent(PlayerActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_MODE)
                        .putExtra(MusicService.EXTRA_MODE, next));
                Toast.makeText(PlayerActivity.this, modeLabel(next), Toast.LENGTH_SHORT).show();
            }
        });
        btnFav.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Song song = MusicService.currentSong;
                if (song == null) {
                    return;
                }
                FavStore.toggle(PlayerActivity.this, song);
                refreshFav();
                KLog.d("Player", "收藏切换 " + song.title);
            }
        });
        if (btnQueue != null) {
            btnQueue.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    SongListActivity.showQueue(PlayerActivity.this,
                            MusicService.queue, MusicService.currentIndex);
                }
            });
        }
        seek.setOnSeekListener(new SeekBarLite.OnSeekListener() {
            @Override
            public void onSeek(float fraction) {
                long dur = MusicService.durationMs;
                if (dur <= 0) {
                    return;
                }
                long target = (long) (dur * fraction);
                timeCur.setText(formatTime(target));
                lastPosMs = target;
                lastPosAt = SystemClock.uptimeMillis();
                startService(new Intent(PlayerActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_SEEK)
                        .putExtra(MusicService.EXTRA_POSITION, target));
            }
        });

        // 歌手 / 专辑：点一下进搜索，并直接落到对应页签（歌手→歌手页签，专辑→专辑页签）
        artist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSearch(primaryArtist(), 1);
            }
        });
        album.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSearch(album.getText() == null ? "" : album.getText().toString(), 2);
            }
        });
    }

    /** 专辑名为空时把「·」和专辑一起隐藏，别留一个孤零零的点。 */
    private void setAlbumText(String name) {
        String v = name == null ? "" : name.trim();
        boolean has = !TextUtils.isEmpty(v);
        album.setText(has ? v : "");
        album.setVisibility(has ? View.VISIBLE : View.GONE);
        if (albumDot != null) {
            albumDot.setVisibility(has ? View.VISIBLE : View.GONE);
        }
    }

    /** 多歌手用「、」拼在一起，取第一个去搜才有结果。 */
    private String primaryArtist() {
        String raw = artist.getText() == null ? "" : artist.getText().toString().trim();
        if (raw.isEmpty()) {
            return "";
        }
        String[] parts = raw.split("[、,，/&]");
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) {
                return t;
            }
        }
        return raw;
    }

    private void openSearch(String kw, int tab) {
        if (TextUtils.isEmpty(kw)) {
            Toast.makeText(this, "没有可搜索的关键词", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, SearchActivity.class);
        i.putExtra(SearchActivity.EXTRA_KEYWORD, kw);
        i.putExtra(SearchActivity.EXTRA_TAB, tab);
        startActivity(i);
    }

    // ---------- 遥控：焦点在进度条上时左右 = 快退 / 快进 ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (seek != null && seek.hasFocus()) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                // 必须连 UP 一起吃掉，否则 SeekBar 自己还会再跳一下
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    nudge(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                // 进度条上按确认键 = 播放/暂停
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    startService(new Intent(PlayerActivity.this, MusicService.class)
                            .setAction(MusicService.ACTION_PLAY_PAUSE));
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private long positionEstimate() {
        if (MusicService.isPlaying) {
            return lastPosMs + (SystemClock.uptimeMillis() - lastPosAt);
        }
        return lastPosMs;
    }

    /** 连按同方向会累加，停手 320ms 才真正提交一次 seek，避免连按把服务刷爆。 */
    private void nudge(int dir) {
        long dur = MusicService.durationMs;
        if (dur <= 1000) {
            return;
        }
        int stepSec = Prefs.getSeekStepSec();
        long base = pendingSeekMs >= 0 ? pendingSeekMs : positionEstimate();
        long target = base + dir * stepSec * 1000L;
        if (target < 0) {
            target = 0;
        }
        long max = Math.max(0, dur - 800);
        if (target > max) {
            target = max;
        }
        pendingSeekMs = target;
        seek.setFraction((float) target / dur);
        timeCur.setText(formatTime(target));
        showSeekHint(dir, stepSec, target);
        ui.removeCallbacks(seekCommit);
        ui.postDelayed(seekCommit, SEEK_COMMIT_DELAY);
    }

    private void showSeekHint(int dir, int stepSec, long target) {
        String text = (dir > 0 ? "快进 " : "快退 ") + stepSec + "s   " + formatTime(target);
        if (seekToast == null) {
            seekToast = Toast.makeText(this, text, Toast.LENGTH_SHORT);
            seekToast.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0,
                    (int) (getResources().getDisplayMetrics().density * 64));
        } else {
            seekToast.cancel();
            seekToast.setText(text);
        }
        seekToast.show();
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /** 返回：栈里还有来源页（首页/列表/搜索/队列）→ finish 原路退回；
     *  栈里只剩播放页（冷启动有现场，首页已 finish）→ backToHome() 重建首页。 */
    private void handleBack() {
        if (getIntent().getBooleanExtra(EXTRA_SOLO_TASK, false) || isTaskRoot()) {
            backToHome();
        } else {
            finish();
        }
    }

    /** 返回：从播放页回首页（首页实例可能已被 V5.43 finish，重新拉起）。
     * 带标记：首页 onCreate 的「有现场回播放页」跳转必须跳过——否则返回→首页→又跳回
     * 播放页死循环（歌还在播，首页每次都判定"有现场"）。 */
    private void backToHome() {
        Intent i = new Intent(this, TvHomeActivity.class);
        i.putExtra(TvHomeActivity.EXTRA_FROM_PLAYER, true);
        // CLEAR_TOP：清掉首页以下所有页（列表/播放页），不再累积孤儿首页；
        // SINGLE_TOP：复用栈里已有的首页实例——布局/图片全在内存里，返回瞬间就位，
        // 不重新 inflate、不重载图片。双击返回也回到桌面而不是露底下的列表。
        i.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    /** 长按播放键的定时播放快捷面板：15/30/45/60 分钟，有定时时首项「取消定时」。 */
    private void showSleepQuickDialog() {
        final boolean active = MusicService.sleepActive();
        final String[] items;
        if (active) {
            items = new String[]{"取消定时（剩余 " + formatTime(MusicService.sleepRemainingMs()) + "）",
                    "15 分钟后暂停", "30 分钟后暂停", "45 分钟后暂停", "60 分钟后暂停"};
        } else {
            items = new String[]{"15 分钟后暂停", "30 分钟后暂停", "45 分钟后暂停", "60 分钟后暂停"};
        }
        new AlertDialog.Builder(this)
                .setTitle(active ? "定时播放进行中" : "定时播放")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (active && which == 0) {
                            startService(new Intent(PlayerActivity.this, MusicService.class)
                                    .setAction(MusicService.ACTION_SLEEP_CANCEL));
                            Toast.makeText(PlayerActivity.this, "定时播放已取消",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        startService(new Intent(PlayerActivity.this, MusicService.class)
                                .setAction(MusicService.ACTION_SLEEP_START)
                                .putExtra(MusicService.EXTRA_MINUTES, 15 + which * 15));
                        Toast.makeText(PlayerActivity.this,
                                "定时播放：" + (15 + which * 15) + " 分钟后暂停",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /**
     * 顶栏只留「下一曲《歌名》」：仅顺序模式显示（队列顺序必然准确）；
     * 随机/单曲模式顶栏空白。文案极短，静态 TextView + ellipsize 兜底即可。
     */
    private void refreshHeader() {
        String text = "";
        int size = MusicService.queue.size();
        if (size > 1 && MusicService.mode == MusicService.MODE_LIST
                && MusicService.currentIndex >= 0 && MusicService.currentIndex < size) {
            int nextIdx = (MusicService.currentIndex + 1) % size;
            text = "下一曲《" + MusicService.queue.get(nextIdx).title + "》";
        }
        if (playerHeader != null
                && !text.equals(playerHeader.getText().toString())) {
            playerHeader.setText(text);
        }
    }

    private void refreshFav() {
        Song song = MusicService.currentSong;
        if (song != null) {
            btnFav.setImageResource(FavStore.isFav(this, song)
                    ? R.drawable.ic_fav_on : R.drawable.ic_fav);
        }
    }

    private void refreshMode() {
        int m = MusicService.mode;
        btnMode.setImageResource(m == MusicService.MODE_ONE
                ? R.drawable.ic_mode_one : m == MusicService.MODE_SHUFFLE
                ? R.drawable.ic_mode_shuffle : R.drawable.ic_mode_list);
    }

    private static String modeLabel(int m) {
        if (m == MusicService.MODE_ONE) {
            return "单曲循环";
        }
        if (m == MusicService.MODE_SHUFFLE) {
            return "随机播放";
        }
        return "列表循环";
    }

    /** 播放页歌手行：汽水试听曲追加「（试听）」标记，避免用户以为歌被截断。
     *  广播路径的 artist 已由 MusicService 标好，这里原样返回避免重复。 */
    private static String displayArtist(String artist) {
        return artist == null ? "" : artist;
    }

    private static String displayArtist(Song s) {
        if (s == null) {
            return "";
        }
        return s.preview ? (s.artist + "（试听）") : s.artist;
    }

    /** 统一封面加载：song.coverUrl 为空（列表按行懒加载没预取到）时按 rid 现查，防止播放页空白。 */
    private void loadCoverFor(final Song song, final String fallbackUrl) {
        String url = (song != null && !TextUtils.isEmpty(song.coverUrl))
                ? song.coverUrl : fallbackUrl;
        if (!TextUtils.isEmpty(url) && !KwDirect.isLowResCover(url)) {
            showCover(url);
            return;
        }
        final String lowResFallback = url;
        if (song == null || !Song.SRC_KW.equals(song.effectiveSource())) {
            if (!TextUtils.isEmpty(lowResFallback)) {
                showCover(lowResFallback);
            }
            return;
        }
        final String tag = song.hash;
        KwDirect.resolveCover(song, 400, new KwDirect.CoverCb() {
            @Override
            public void onCover(String resolved) {
                if (TextUtils.isEmpty(resolved)) {
                    if (!TextUtils.isEmpty(lowResFallback)) {
                        showCover(lowResFallback);
                    }
                    return;
                }
                song.coverUrl = resolved;
                Song cur = MusicService.currentSong;
                if (cur == null || tag.equals(cur.hash)) {
                    showCover(resolved);
                }
            }
        });
    }

    private void showCover(String url) {
        ImageLoader.get().load(url, 400, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(Bitmap bmp) {
                if (bmp == null) {
                    return;
                }
                cover.setImageBitmap(bmp);
                if (ambientBg != null) {
                    ambientBg.setCover(bmp);
                }
                applyAccent(bmp);
            }
        });
    }

    /**
     * 封面取色 → 主题色接线：歌词高亮、进度条/聚焦描边、轨道底色、按钮底色、氛围底渐变。
     * 取色结果存 MusicService.accentColor，首页小播放器歌词共用同一色。
     * 两个开关：主题色自动换（Prefs.isAccentAuto），氛围背景（Prefs.isAtmosBg）。
     */
    private void applyAccent(Bitmap coverBmp) {
        int accent = MusicService.DEFAULT_ACCENT;
        if (Prefs.isAccentAuto() && coverBmp != null && !coverBmp.isRecycled()) {
            accent = ImageLoader.extractAccentColor(coverBmp, MusicService.DEFAULT_ACCENT);
        }
        MusicService.accentColor = accent;
        if (lyricView != null) {
            lyricView.setAccentColor(accent);
        }
        if (seek != null) {
            seek.setAccentColor(accent);
            seek.setPageColor(darken(accent, 0.12f));
        }
        // 次级按钮：默认无背景，聚焦时玫红描边圆（遥控器焦点色全局统一）
        ImageButton[] secBtns = {btnBack, btnPrev, btnNext, btnMode, btnFav, btnQueue};
        int ringStroke = 0xB2E11D48;
        for (ImageButton b : secBtns) {
            if (b == null) {
                continue;
            }
            b.setBackgroundDrawable(secBtnDrawable(ringStroke));
        }
        // 播放按钮：accent 实心圆，聚焦时亮色描边外圈
        if (btnPlay != null) {
            btnPlay.setBackgroundDrawable(playBtnDrawable(accent));
        }
        // 全屏氛围底（Muriel 式四层光晕 + 粒子波浪），开关在 AmbientBgView 内部读。
        if (ambientBg != null) {
            ambientBg.setAccent(accent);
        }
    }

    /** 次级按钮背景：默认透明，聚焦时 accent 色描边圆。 */
    private StateListDrawable secBtnDrawable(int strokeFocus) {
        StateListDrawable sld = new StateListDrawable();
        GradientDrawable gdFocus = new GradientDrawable();
        gdFocus.setShape(GradientDrawable.OVAL);
        gdFocus.setColor(Color.TRANSPARENT);
        gdFocus.setStroke(dp(2), strokeFocus);
        sld.addState(new int[] {android.R.attr.state_focused}, gdFocus);
        sld.addState(new int[] {android.R.attr.state_selected}, gdFocus);
        GradientDrawable gdNormal = new GradientDrawable();
        gdNormal.setShape(GradientDrawable.OVAL);
        gdNormal.setColor(Color.TRANSPARENT);
        sld.addState(new int[] {}, gdNormal);
        return sld;
    }

    /** 播放按钮背景：默认 accent 实心圆（跟主题色），聚焦时玫红描边外圈（全局焦点色统一）。 */
    private StateListDrawable playBtnDrawable(int accent) {
        int bright = 0xFFE11D48;
        StateListDrawable sld = new StateListDrawable();
        GradientDrawable gdFocus = new GradientDrawable();
        gdFocus.setShape(GradientDrawable.OVAL);
        gdFocus.setColor(accent);
        gdFocus.setStroke(dp(2), bright);
        sld.addState(new int[] {android.R.attr.state_focused}, gdFocus);
        sld.addState(new int[] {android.R.attr.state_selected}, gdFocus);
        GradientDrawable gdNormal = new GradientDrawable();
        gdNormal.setShape(GradientDrawable.OVAL);
        gdNormal.setColor(accent);
        sld.addState(new int[] {}, gdNormal);
        return sld;
    }

    /** 所有按钮底色换主题色，带遥控器焦点态（聚焦/选中时亮色描边+更实底色）。 */
    private void tintButtons(int accent) {
        ImageButton[] btns = {btnBack, btnPrev, btnNext, btnMode, btnFav, btnQueue, btnPlay};
        for (ImageButton b : btns) {
            if (b == null) {
                continue;
            }
            boolean isMain = (b == btnPlay);
            b.setBackgroundDrawable(accentBtnDrawable(accent, isMain));
        }
    }

    /** 主题色按钮背景（StateListDrawable：聚焦/选中时亮色描边，遥控器焦点可见）。 */
    private StateListDrawable accentBtnDrawable(int accent, boolean isMain) {
        int r = Color.red(accent), g = Color.green(accent), bl = Color.blue(accent);
        int fillNormal = Color.argb(isMain ? 100 : 40, r, g, bl);
        int fillFocus = Color.argb(isMain ? 160 : 80, r, g, bl);
        int strokeNormal = Color.argb(120, r, g, bl);
        int strokeFocus = Color.argb(255, r, g, bl);

        StateListDrawable sld = new StateListDrawable();
        // 聚焦态：亮色描边 2dp + 更实底色
        GradientDrawable gdFocus = new GradientDrawable();
        gdFocus.setShape(GradientDrawable.OVAL);
        gdFocus.setColor(fillFocus);
        gdFocus.setStroke(dp(2), strokeFocus);
        sld.addState(new int[] {android.R.attr.state_focused}, gdFocus);
        sld.addState(new int[] {android.R.attr.state_selected}, gdFocus);
        // 按下态
        GradientDrawable gdPress = new GradientDrawable();
        gdPress.setShape(GradientDrawable.OVAL);
        gdPress.setColor(fillFocus);
        gdPress.setStroke(dp(1), strokeFocus);
        sld.addState(new int[] {android.R.attr.state_pressed}, gdPress);
        // 默认态
        GradientDrawable gdNormal = new GradientDrawable();
        gdNormal.setShape(GradientDrawable.OVAL);
        gdNormal.setColor(fillNormal);
        gdNormal.setStroke(dp(1), strokeNormal);
        sld.addState(new int[] {}, gdNormal);
        return sld;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 主色压暗成氛围底色：HSV 明度按比例压，保持色相氛围。 */
    private static int darken(int color, float brightness) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = Math.max(0.03f, hsv[2] * brightness);
        hsv[1] = Math.min(1f, hsv[1] * 0.9f);
        return Color.HSVToColor(hsv);
    }

    /** 直接设定 HSV 明度（氛围底渐变用），保持色相和饱和度。 */
    private static int adjustV(int color, float v) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = v;
        return Color.HSVToColor(hsv);
    }

    private static String formatTime(long ms) {
        long total = ms / 1000L;
        if (total < 0) {
            return "00:00";
        }
        return String.format("%02d:%02d", total / 60L, total % 60L);
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(stateReceiver, new IntentFilter(MusicService.STATE_CHANGED));
        ui.removeCallbacks(posTicker);
        ui.post(posTicker);
        // 从搜索/列表回来可能已经换歌了，先把当前状态刷一遍
        if (MusicService.durationMs > 0) {
            lastPosMs = Math.max(0L, MusicService.positionMs);
            lastPosAt = SystemClock.uptimeMillis();
            seek.setFraction((float) lastPosMs / MusicService.durationMs);
            timeCur.setText(formatTime(lastPosMs));
            timeTotal.setText(formatTime(MusicService.durationMs));
        }
        if (MusicService.currentSong != null) {
            artist.setText(displayArtist(MusicService.currentSong));
            setAlbumText(MusicService.currentSong.albumName);
            // 显式加载封面（Bug A 修复）：封面原来只靠播放广播刷新——暂停后没有任何
            // 广播，重进播放页封面没人刷 → 空白；点播放心跳恢复才出现。
            // onStart 直接从 currentSong 请求，暂停态/首次进页/旋转全程自愈。
            loadCoverFor(MusicService.currentSong, null);
        }
        loadLyric();
        if (lyricView != null) {
            lyricView.setBaseSp(Prefs.getLyricBaseSp());
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(stateReceiver);
    }

    /** 歌词两步走：/search/lyric 拿 id+accesskey → /lyric 取内容。搜不到静默跳过。 */
    private void loadLyric() {
        final Song song = MusicService.currentSong;
        if (song == null) {
            lyricView.setPlaceholder("暂无歌词");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String songSrc = song.effectiveSource();
                    JSONArray cands = new KgApi(songSrc).searchLyric(song.hash, song.title,
                            song.durationMs / 1000L);
                    String content = "";
                    if (cands.length() > 0) {
                        JSONObject c = cands.optJSONObject(0);
                        JSONObject l = new KgApi(songSrc).lyric(
                                JsonStr(c, "id"), JsonStr(c, "accesskey"));
                        content = JsonStr(l, "decodedContent");
                        if (TextUtils.isEmpty(content)) {
                            content = JsonStr(l, "content");
                        }
                        if (TextUtils.isEmpty(content)) {
                            content = JsonStr(l, "rawContent");
                        }
                    }
                    final String raw = content;
                    // ★V5.62 协同歌词：把整份 LRC 推给贝贝桌面（自行解析准词）
                    if (!TextUtils.isEmpty(raw)) MusicService.publishSharedLrc(raw);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            List<LrcParser.Line> lines = LrcParser.parse(raw);
                            // 开头的「歌名 - 歌手」标题行 + 「作词:/作曲:/统筹企划:」制作信息段，
                            // 一起剃掉（只剃开头，正文一个字都不碰）
                            String songName = song.title == null ? "" : song.title;
                            lines = stripLeadingJunk(lines,
                                    songName.replaceAll("[（(].*?[)）]", "").replace(" ", ""));
                            if (lines.isEmpty()) {
                                lyricView.setLines(null);
                                lyricView.setPlaceholder("暂无歌词");
                            } else {
                                lyricView.setLines(lines);
                            }
                            KLog.d("Player", "歌词 " + lines.size() + " 行");
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Player", "歌词加载失败（静默） " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            lyricView.setLines(null);
                            lyricView.setPlaceholder("暂无歌词");
                        }
                    });
                }
            }
        }).start();
    }

    private static String JsonStr(JSONObject o, String key) {
        if (o == null) {
            return "";
        }
        try {
            String v = o.optString(key);
            // org.json 对 JSON null 返回字符串 "null"，统一当空
            if (v == null || v.isEmpty() || "null".equals(v)) {
                return "";
            }
            return v;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 只剃开头的制作信息段：作词/作曲/编曲/制作人/统筹企划… 一律是「关键词 + 冒号 + 人名」的短行。
     * 旧版按 contains 关键字在整首前 10 秒里删行，会误伤正文，也漏掉半角冒号的「曲:」和「统筹/企划:」。
     */
    private static final String[] CREDIT_WORDS = {
            "作词", "作曲", "编曲", "制作", "统筹", "企划", "监制", "混音", "母带", "出品",
            "录音", "演唱", "原唱", "填词", "谱曲", "和声", "吉他", "贝斯", "鼓", "词", "曲"
    };

    private static boolean isCreditLine(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return true;
        }
        if (t.length() > 60) {
            return false;   // 制作信息行都很短，长行一定是歌词
        }
        int c1 = t.indexOf(':');
        int c2 = t.indexOf('：');
        int colon = c1 < 0 ? c2 : (c2 < 0 ? c1 : Math.min(c1, c2));
        if (colon <= 0) {
            return false;
        }
        String head = t.substring(0, colon);
        for (String kw : CREDIT_WORDS) {
            if (head.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 「标签：内容」形态的制作信息行：弦乐：国际首席爱乐乐团 / 录音棚：Rss录音棚 /
     * 混音工程师 Mixing & Mastering Engineer: 钟焕楷 …
     * 特征：冒号在行首 1~24 字内，冒号后内容很短，整行没有句读标点。
     */
    private static boolean looksLikeCredit(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return true;
        }
        if (t.length() > 80) {
            return false;   // 再长就不像署名行了
        }
        int c1 = t.indexOf(':');
        int c2 = t.indexOf('：');
        int colon = c1 < 0 ? c2 : (c2 < 0 ? c1 : Math.min(c1, c2));
        if (colon <= 0 || colon > 26) {
            return false;
        }
        String value = t.substring(colon + 1).trim();
        return !value.isEmpty() && value.length() <= 60
                && t.indexOf('。') < 0 && t.indexOf('，') < 0
                && t.indexOf('？') < 0 && t.indexOf('！') < 0;
    }

    /** LRC 头部常见版权/来源模板行，不是歌词。 */
    private static final String[] BOILER = {
            "著作权", "翻录", "未经许可", "未经授权", "歌词制作", "制作发行",
            "www.", "http", "qq.com", "kugou", "酷狗"
    };

    private static boolean isBoilerplate(String t) {
        if (t == null || t.isEmpty()) {
            return false;
        }
        String low = t.toLowerCase(java.util.Locale.ROOT);
        if (low.startsWith("「") && low.contains("许可")) {
            return true;
        }
        for (String kw : BOILER) {
            if (low.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static String lineText(LrcParser.Line ln) {
        return ln == null || ln.text == null ? "" : ln.text.trim();
    }

    /**
     * 剃掉开头的非歌词行：标题行（含歌名）、制作信息段、空行。
     * 制作信息段不一定带「作词/作曲」这类关键词（常见「弦乐：」「录音棚：」），
     * 所以先探测「开头连续多行都是 标签：内容 形态」→ 判定为制作信息块，整段剃掉；
     * 否则只按关键词剃零散几行。正文一个字都不碰。
     */
    private static List<LrcParser.Line> stripLeadingJunk(List<LrcParser.Line> lines, String songBase) {
        if (lines.isEmpty()) {
            return lines;
        }
        // 探测：开头 6 行里至少 3 行是「标签：内容」→ 认为是制作信息块
        int probe = Math.min(6, lines.size());
        int hits = 0;
        for (int i = 0; i < probe; i++) {
            if (looksLikeCredit(lineText(lines.get(i)))) {
                hits++;
            }
        }
        boolean creditBlock = probe >= 3 && hits >= 3;

        int limit = creditBlock ? 30 : 12;
        for (int i = 0; i < limit && i < lines.size(); ) {
            String t = lineText(lines.get(i));
            boolean drop = isCreditLine(t) || isBoilerplate(t)
                    || (creditBlock && looksLikeCredit(t));
            if (!drop && i < 6 && songBase != null && songBase.length() >= 2) {
                String head = t.replace(" ", "");
                // 「我的心太乱 - 周传雄 (Steve Chou)」这类标题行：含歌名且不比歌名长太多
                if (head.contains(songBase) && head.length() <= songBase.length() + 14) {
                    drop = true;
                }
            }
            if (!drop) {
                break;
            }
            lines.remove(i);
        }

        // 很多歌把「混音/母带/出品」放在最后，同样剃掉（要求至少连续 2 行，避免误伤正文末句）
        int end = lines.size();
        while (end > 0 && looksLikeCredit(lineText(lines.get(end - 1)))) {
            end--;
        }
        int tail = lines.size() - end;
        if (tail >= 2 && tail <= 40 && end >= 4) {
            while (lines.size() > end) {
                lines.remove(lines.size() - 1);
            }
        }
        return lines;
    }

    /** lyric_host 的透明包装（FrameLayout 子类占位）。 */
    private static final class FrameLayoutHost extends android.widget.FrameLayout {
        FrameLayoutHost(Context ctx) {
            super(ctx);
        }
    }
}
