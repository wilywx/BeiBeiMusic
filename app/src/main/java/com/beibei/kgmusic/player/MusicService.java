package com.beibei.kgmusic.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.RemoteControlClient;
import android.media.session.MediaSession;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.text.TextUtils;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.ui.PlayerActivity;
import com.beibei.kgmusic.util.KLog;

import java.io.File;
import java.util.List;
import java.util.Random;

/**
 * 后台播放服务（API17 兼容）：
 * - MediaPlayer + 音频焦点
 * - 前台通知（API26+ 走 NotificationChannel，API17 直接 Notification.Builder）
 * - RemoteControlClient：锁屏展示 + 耳机线控（API17 方案，不用 MediaSession）
 * - CDN 数组降级：320 → 128
 * - 每 60s 上报听歌时长（签到前置条件），切歌/暂停也补报
 */
public final class MusicService extends Service {

    public static final String ACTION_PLAY = "com.beibei.kgmusic.PLAY";
    public static final String ACTION_PLAY_PAUSE = "com.beibei.kgmusic.PLAY_PAUSE";
    public static final String ACTION_STOP = "com.beibei.kgmusic.STOP";
    public static final String ACTION_NEXT = "com.beibei.kgmusic.NEXT";
    public static final String ACTION_PREV = "com.beibei.kgmusic.PREV";
    public static final String ACTION_SEEK = "com.beibei.kgmusic.SEEK";
    public static final String ACTION_SLEEP_START = "com.beibei.kgmusic.SLEEP_START";
    public static final String ACTION_SLEEP_CANCEL = "com.beibei.kgmusic.SLEEP_CANCEL";
    /** 恢复上次播放现场并自动播放（不推进度，从上次位置继续）。 */
    public static final String ACTION_RESTORE = "com.beibei.kgmusic.RESTORE";
    public static final String ACTION_MODE = "com.beibei.kgmusic.MODE";
    /** 悬浮歌词配置变化：重建控制器 / 刷新视图。 */
    public static final String ACTION_FLOAT_CONFIG = "com.beibei.kgmusic.FLOAT_CONFIG";
    /** 悬浮位置复位：清坐标回默认右下角。 */
    public static final String ACTION_FLOAT_RESET_POS = "com.beibei.kgmusic.FLOAT_RESET_POS";

    public static final String EXTRA_QUEUE = "queue";
    public static final String EXTRA_INDEX = "index";
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_MINUTES = "minutes";

    public static final int MODE_LIST = 0;
    public static final int MODE_ONE = 1;
    public static final int MODE_SHUFFLE = 2;

    public static final String STATE_CHANGED = "com.beibei.kgmusic.STATE";

    // ---------- 静态状态：Activity 重建（旋转）后可直接读取 ----------
    public static volatile List<Song> queue = new java.util.ArrayList<Song>();
    public static volatile int currentIndex = -1;
    public static volatile boolean isPlaying = false;
    public static volatile long positionMs = 0L;
    public static volatile long durationMs = 0L;
    public static volatile int mode = MODE_LIST;
    public static volatile Song currentSong = null;
    public static volatile String lastError = "";
    /** ★V5.62 协同歌词：整份 LRC 原文，推送给贝贝桌面（MediaMetadata 固定 key）。切歌清空。 */
    public static volatile String sharedLrc = "";
    public static final String LRC_PUSH_KEY = "com.beibei.lyric.lrc";
    private static volatile MusicService sInstance = null;
    /** 悬浮歌词：当前行 / 下一行（由服务后台解析，切歌时更新）。 */
    public static volatile String floatLyricNow = "";
    public static volatile String floatLyricNext = "";
    /** 封面取色出的主题色（首页小播放器歌词 + 播放页歌词/进度条/氛围底共用）。 */
    public static volatile int accentColor = 0xFFE11D48;
    /** 取色兜底主色（CarLite 同款玫瑰红）。 */
    public static final int DEFAULT_ACCENT = 0xFFE11D48;
    /** 定时播放：结束绝对时刻（SystemClock.elapsedRealtime 基准）；0 = 未开启。 */
    public static volatile long sleepEndAt = 0L;

    /** 定时是否进行中。 */
    public static boolean sleepActive() {
        return sleepEndAt > 0L;
    }

    /** 剩余毫秒（未开启返回 0）。 */
    public static long sleepRemainingMs() {
        if (sleepEndAt <= 0L) {
            return 0L;
        }
        long left = sleepEndAt - android.os.SystemClock.elapsedRealtime();
        return left > 0L ? left : 0L;
    }

    private static final int NOTIF_ID = 1;
    private static final long REPORT_INTERVAL_MS = 60_000L;

    private final Handler handler = new Handler();
    private final Random random = new Random();

    private MediaPlayer player;
    private AudioManager audioManager;
    private RemoteControlClient rcc;
    private ComponentName mediaButtonReceiver;

    private String[] cdnUrls;
    private int urlTry;
    private int fetchQuality = 320;
    /** 切歌空窗（释放旧 MP → 取链 → 新 MP prepared / 焦点就绪）：期间会话与通知保持播放态。 */
    private boolean isPreparing;
    /** 本次取链完成后是否立即出声（空窗期 UI / 会话按播放态上报）。 */
    private boolean pendingStart = true;
    /** 播放请求序号，防旧取链/焦点重试回灌到新歌。 */
    private volatile int playRequestSeq = 0;
    private boolean pausedByFocusLoss;
    /** 导航/语音播报抢焦点时只压低音量、不暂停；焦点归还后恢复。 */
    private boolean duckedByFocus;
    private static final float DUCK_VOLUME = 0.18f;

    /** 导航悬浮歌词控制器（设置关闭时不创建，零开销）。 */
    private FloatingLyricController floatLyric;

    /** API21+ 系统会话（系统播放栏识别的就是它）；4.x 保持 RCC。 */
    private android.media.session.MediaSession mediaSession;
    private android.media.session.MediaSession.Token mediaSessionToken;
    /** 通知/会话共用的封面缓存：播放中每秒刷新通知，封面只在 URL 变化时解码一次。 */
    private Bitmap notifCover;
    private String notifCoverUrl;

    /** 恢复现场时待 seek 的位置，prepared 后一次性应用，避免边播边跳。 */
    private long pendingSeekMs = -1L;
    /** 上次落盘时间：进度每 5 秒写一次，不是每 500ms 都写文件。 */
    private long lastPersistMs = 0L;
    /** 上次通知刷新时间：API21+ 进度条每秒刷一次。 */
    private long lastNotifMs = 0L;
    /** 整个进程只自动恢复一次（两个 Activity 都会调用入口方法）。 */
    private static boolean restoreOnce;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private final Runnable reportTick = new Runnable() {
        @Override
        public void run() {
            reportListenTime();
            if (isPlaying) {
                handler.postDelayed(this, REPORT_INTERVAL_MS);
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener =
            new AudioManager.OnAudioFocusChangeListener() {
                @Override
                public void onAudioFocusChange(int focus) {
                    KLog.d("MusicService", "音频焦点变化 " + focus);
                    if (focus == AudioManager.AUDIOFOCUS_LOSS) {
                        // 永久失去（别的音乐 app 抢焦点）：真暂停
                        pausedByFocusLoss = false;
                        duckedByFocus = false;
                        applyPlayerVolume();
                        pauseInternal(false);
                    } else if (focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        // 短暂失去且不允许 duck（来电/录音）：暂停，回来再续
                        if (isPlaying) {
                            pausedByFocusLoss = true;
                            pauseInternal(false);
                        }
                    } else if (focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                        // 导航/语音播报（高德就是这类）：只压音量、不停播
                        if (isPlaying) {
                            duckedByFocus = true;
                            applyPlayerVolume();
                            KLog.i("MusicService", "导航 duck：音量降至 " + DUCK_VOLUME);
                        }
                    } else if (focus == AudioManager.AUDIOFOCUS_GAIN) {
                        if (duckedByFocus) {
                            duckedByFocus = false;
                            applyPlayerVolume();
                            KLog.i("MusicService", "导航结束：音量恢复");
                        }
                        if (pausedByFocusLoss) {
                            pausedByFocusLoss = false;
                            resumeInternal();
                        }
                    }
                }
            };

    /** 蓝牙/耳机断开 → 系统广播音频要改走扬声器，此时自动暂停（受设置开关控制）。 */
    private final BroadcastReceiver becomingNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!Prefs.isPauseOnBtDisconnect()) {
                return;
            }
            KLog.i("MusicService", "音频输出断开（蓝牙/耳机），自动暂停");
            pausedByFocusLoss = false;
            duckedByFocus = false;
            pauseInternal(true);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        PrefsHolder.init(this);
        if (Prefs.isFloatLyric()) {
            try {
                floatLyric = new FloatingLyricController(this);
            } catch (Throwable t) {
                KLog.w("MusicService", "悬浮歌词初始化失败（静默） " + t);
            }
        }
        // 服务级常驻部分唤醒锁：覆盖「释放旧 MP → 取链 → 新 MP prepared」整个切歌空窗。
        // 只靠 MediaPlayer.setWakeMode 会在旧 MP release 时一同释放，澎湃/车机熄屏后
        // 判定「无活跃音频 + 无唤醒锁」直接冻结线程，导致下一首永远不响。
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BeibeiMusicKG::Playback");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Exception e) {
            KLog.w("MusicService", "常驻唤醒锁获取失败 " + e);
        }
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        player = new MediaPlayer();
        player.setAudioStreamType(AudioManager.STREAM_MUSIC);
        player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK); // 双保险
        player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mp) {
                onPreparedInternal();
            }
        });
        player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mp) {
                onCompletionInternal();
            }
        });
        player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mp, int what, int extra) {
                KLog.w("MusicService", "MediaPlayer 错误 what=" + what + " extra=" + extra);
                tryNextCdnOrFail();
                return true;
            }
        });
        registerRemoteControl();
        if (Build.VERSION.SDK_INT >= 21) {
            createMediaSession();
        }
        // 蓝牙/耳机断开自动暂停（动态注册，跟随服务生命周期）
        try {
            registerReceiver(becomingNoisyReceiver,
                    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        } catch (Throwable t) {
            KLog.w("MusicService", "音频断开接收器注册失败（静默） " + t);
        }
        KLog.i("MusicService", "服务创建");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_STICKY;
        }
        String action = intent.getAction();
        KLog.d("MusicService", "onStartCommand " + action);
        if (ACTION_RESTORE.equals(action)) {
            PlaybackStore.Snapshot snap = PlaybackStore.load(this);
            if (snap == null) {
                KLog.i("MusicService", "没有可恢复的播放现场");
                return START_STICKY;
            }
            queue = snap.queue;
            currentIndex = snap.index;
            mode = snap.mode;
            positionMs = snap.positionMs;
            pendingSeekMs = snap.positionMs;
            KLog.i("MusicService", "恢复现场 index=" + currentIndex + " pos=" + positionMs
                    + " size=" + queue.size());
            playCurrent();
        } else if (ACTION_PLAY.equals(action)) {
            List<Song> q = (List<Song>) intent.getSerializableExtra(EXTRA_QUEUE);
            int idx = intent.getIntExtra(EXTRA_INDEX, -1);
            if (q != null && !q.isEmpty()) {
                queue = q;
            }
            if (queue.isEmpty()) {
                broadcastError("队列为空");
                return START_STICKY;
            }
            // 必须无条件采纳点击位置：旧逻辑只在 currentIndex 越界时才用 idx，
            // 结果队列里点任何一首都会停在上次播过的那一首上。
            pendingSeekMs = -1L; // 手动点歌从头播，不继承恢复现场的进度
            if (idx >= 0 && idx < queue.size()) {
                currentIndex = idx;
            } else if (currentIndex < 0 || currentIndex >= queue.size()) {
                currentIndex = 0;
            }
            playCurrent();
        } else if (ACTION_PLAY_PAUSE.equals(action)) {
            if (isPlaying) {
                pauseInternal(true);
            } else {
                resumeInternal();
            }
        } else if (ACTION_STOP.equals(action)) {
            stopSelf();
        } else if (ACTION_NEXT.equals(action)) {
            next(true);
        } else if (ACTION_PREV.equals(action)) {
            previous();
        } else if (ACTION_SEEK.equals(action)) {
            seekTo(intent.getLongExtra(EXTRA_POSITION, 0L));
        } else if (ACTION_MODE.equals(action)) {
            mode = intent.getIntExtra(EXTRA_MODE, mode);
            KLog.d("MusicService", "模式 -> " + mode);
            broadcastState();
        } else if (ACTION_SLEEP_START.equals(action)) {
            startSleep(intent.getIntExtra(EXTRA_MINUTES, 30));
        } else if (ACTION_SLEEP_CANCEL.equals(action)) {
            cancelSleep();
        } else if (ACTION_FLOAT_CONFIG.equals(action)) {
            syncFloatLyricController();
        } else if (ACTION_FLOAT_RESET_POS.equals(action)) {
            // 控制器不存在时也要清 Prefs，下次创建自然落默认位置
            if (floatLyric != null) {
                floatLyric.resetPosition();
            } else {
                Prefs.resetFloatPos();
            }
        }
        return START_STICKY;
    }

    // ---------- 播放控制 ----------

    private void playCurrent() {
        if (currentIndex < 0 || currentIndex >= queue.size()) {
            broadcastError("队列为空");
            return;
        }
        Song song = queue.get(currentIndex);
        currentSong = song;
        sharedLrc = "";   // ★V5.62 切歌清空，避免上一首的推送歌词串给下一首
        loadFloatLyric(song);
        if (pendingSeekMs <= 0L) {
            positionMs = 0L;
        }
        // 切歌空窗保持播放态：常驻唤醒锁 + STATE_PLAYING + ongoing 通知，
        // 否则车机/桌面会把取流空窗判成「后台空转」冻结线程或误停播放。
        playRequestSeq++;
        isPreparing = true;
        pendingStart = true;
        cdnUrls = null;
        urlTry = 0;
        fetchQuality = 320;
        updateNotification();
        persistState();
        fetchAndPlay(song, 320, playRequestSeq);
    }

    /** 设置页改了悬浮歌词配置：开→建控制器，关→销毁。 */
    private void syncFloatLyricController() {
        try {
            if (Prefs.isFloatLyric()) {
                if (floatLyric == null) {
                    floatLyric = new FloatingLyricController(this);
                } else {
                    floatLyric.rebuild();
                }
            } else if (floatLyric != null) {
                floatLyric.destroy();
                floatLyric = null;
            }
            broadcastState();
        } catch (Throwable t) {
            KLog.w("MusicService", "悬浮歌词同步失败 " + t);
        }
    }

    /** 后台解析歌词供悬浮条用（播放页自己那套不动，互不干扰）。 */
    private void loadFloatLyric(final Song song) {
        floatLyricNow = "";
        floatLyricNext = "";
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<com.beibei.kgmusic.net.LrcParser.Line> lines =
                        FloatLyricLoader.load(song);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        floatLyricLines = lines;
                        updateFloatLyricLines();
                        broadcastState();
                    }
                });
            }
        }).start();
    }

    /** 按当前进度算两行歌词；1 行模式只填 now。 */
    private void updateFloatLyricLines() {
        if (floatLyricLines == null || floatLyricLines.isEmpty()) {
            floatLyricNow = "";
            floatLyricNext = "";
            return;
        }
        int idx = 0;
        for (int i = 0; i < floatLyricLines.size(); i++) {
            if (floatLyricLines.get(i).timeMs <= positionMs) {
                idx = i;
            } else {
                break;
            }
        }
        floatLyricNow = lineText(floatLyricLines.get(idx));
        floatLyricNext = idx + 1 < floatLyricLines.size()
                ? lineText(floatLyricLines.get(idx + 1)) : "";
    }

    private static String lineText(com.beibei.kgmusic.net.LrcParser.Line ln) {
        return ln == null || ln.text == null ? "" : ln.text.trim();
    }

    private volatile java.util.List<com.beibei.kgmusic.net.LrcParser.Line> floatLyricLines;

    /** 取流 + 播放：先 320，全 CDN 失败降级 128，再失败报错。 */
    private void fetchAndPlay(final Song song, final int quality, final int seq) {
        isPreparing = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 封面解码挪到后台线程：通知路径原来在主线程同步下载（NetworkOnMainThreadException
                // 被 catch 吞掉 → 静默 null → 无 largeIcon）。直接解码并填缓存，解码完顺手刷新
                // 一次通知带图（coverForNotif 是只读的，主线程永远不触发解码）。
                notifCoverUrl = song.coverUrl;
                notifCover = decodeCover(song.coverUrl);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (seq == playRequestSeq) {
                            updateNotification();
                        }
                    }
                });
                try {
                    // 按歌曲自身来源取流（本机收藏/搜索跨源点歌时，当前全局音源可能与歌曲来源不同）
                    final String[] urls = new KgApi(song.effectiveSource()).songUrls(song.hash,
                            String.valueOf(quality), song.albumId, song.albumAudioId);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != playRequestSeq) {
                                return;
                            }
                            if (urls != null && urls.length > 0) {
                                cdnUrls = urls;
                                urlTry = 0;
                                openAndPrepare(urls[0], seq);
                            } else if (quality == 320) {
                                KLog.w("MusicService", "320 失败，降级 128");
                                fetchAndPlay(song, 128, seq);
                            } else {
                                broadcastError("无法获取播放地址（可能无版权或未登录）");
                            }
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (seq != playRequestSeq) {
                                return;
                            }
                            // 20028 = 会话失效，提示重登
                            String msg = e.getMessage();
                            if (msg != null && msg.indexOf("验证") >= 0) {
                                msg = "登录已失效，请重新登录";
                            } else if (msg == null || msg.isEmpty()) {
                                msg = "无法获取播放地址（可能无版权或未登录）";
                            }
                            broadcastError(msg);
                        }
                    });
                }
            }
        }).start();
    }

    private void openAndPrepare(String url, int seq) {
        try {
            player.reset();
            player.setDataSource(url);
            player.prepareAsync();
            KLog.d("MusicService", "准备播放 " + url);
        } catch (Exception e) {
            KLog.w("MusicService", "setDataSource 失败: " + e);
            if (seq == playRequestSeq) {
                tryNextCdnOrFail();
            }
        }
    }

    private void onPreparedInternal() {
        durationMs = player.getDuration();
        tryStartWithFocus(currentSong, playRequestSeq, 0);
    }

    /** 音频焦点失败延时 600ms 重试最多 3 次；常驻唤醒锁保证这段时间线程不被冻结。 */
    private void tryStartWithFocus(final Song song, final int seq, final int attempt) {
        if (seq != playRequestSeq || player == null) {
            return;
        }
        if (!requestFocus()) {
            if (attempt < 3) {
                KLog.w("MusicService", "音频焦点未获取到，600ms 后重试 ("
                        + (attempt + 1) + "/3)");
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (seq == playRequestSeq && isPreparing) {
                            tryStartWithFocus(song, seq, attempt + 1);
                        }
                    }
                }, 600L);
            } else {
                String msg = "音频焦点被占用，暂时无法播放："
                        + (song == null ? "" : song.title);
                KLog.w("MusicService", msg);
                isPreparing = false;
                isPlaying = false;
                broadcastError(msg);
            }
            return;
        }
        isPreparing = false;
        // 恢复现场：先跳到上次位置再开声，避免从头播一小段再跳
        if (pendingSeekMs > 0L) {
            try {
                player.seekTo((int) pendingSeekMs);
                positionMs = pendingSeekMs;
            } catch (Exception e) {
                KLog.w("MusicService", "恢复进度失败 " + e);
                positionMs = 0L;
            }
            pendingSeekMs = -1L;
        }
        player.start();
        applyPlayerVolume(); // reset() 把音量还原成 1.0，导航期间切歌要保持 duck
        isPlaying = true;
        acquireLocks();
        updateNotification();
        updateRemoteMetadata();
        broadcastState();
        reportListenTime();
        handler.removeCallbacks(reportTick);
        handler.postDelayed(reportTick, REPORT_INTERVAL_MS);
        handler.post(progressTicker);
        KLog.i("MusicService", "开始播放: " + (currentSong == null ? "" : currentSong.title)
                + " 时长 " + durationMs);
    }

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (isPlaying && player != null) {
                try {
                    positionMs = player.getCurrentPosition();
                } catch (Exception e) {
                    positionMs = 0L;
                }
                // 悬浮歌词行随进度推进（轻量：线性找行，几百行足够）
                if (floatLyricLines != null && !floatLyricLines.isEmpty()) {
                    updateFloatLyricLines();
                }
                // 每 5 秒落一次盘，进程被杀最多丢 5 秒进度；不是每 500ms 都写文件
                long now = System.currentTimeMillis();
                if (now - lastPersistMs > 5000L) {
                    persistState();
                }
                // API21+ 通知进度条读的是 MediaSession playbackState：轻量 setPlaybackState
                // 即可，不重建通知对象（重建=序列化整个 Notification 重投，高德运行时
                // 内存紧时这 1Hz 尖峰会被放大成感知卡顿）。1 秒一跳，通知栏进度条
                // 粗粒度无感。4.x RCC 自带进度，什么都不做。
                if (Build.VERSION.SDK_INT >= 21 && now - lastNotifMs > 1000L) {
                    lastNotifMs = now;
                    updateRemoteMetadata();
                }
            }
            // 进度心跳只更新 positionMs / floatLyricNow/Next 静态字段（进程内读，零成本）。
            // 不再每 500ms 发全局 STATE 广播：隐式广播每次都让 system_server 跨进程解析
            // 接收方，2 次/秒的尖峰会把桌面 MediaController 的逐帧 IPC 挤卡。广播只留给
            // 真状态变化（切歌/播放暂停/报错），那些本来就是事件驱动。
            if (isPlaying) {
                handler.postDelayed(this, 500);
            }
        }
    };

    /** 按当前 duck 状态设置播放器音量；player.reset() 会把音量还原成 1.0，切歌后必须重设。 */
    private void applyPlayerVolume() {
        if (player == null) {
            return;
        }
        try {
            float v = duckedByFocus ? DUCK_VOLUME : 1.0f;
            player.setVolume(v, v);
        } catch (Exception e) {
            KLog.w("MusicService", "设置音量失败 " + e);
        }
    }

    private void pauseInternal(boolean userAction) {
        if (isPreparing) {
            return; // 切歌空窗不打断取流，新歌 prepared 后再响应暂停
        }
        if (player != null && isPlaying) {
            try {
                player.pause();
                isPlaying = false;
                handler.removeCallbacks(progressTicker);
                persistState();
                reportListenTime(); // 暂停补报
                updateNotification();
                updateRemotePlayState();
                broadcastState();
                KLog.d("MusicService", "暂停");
            } catch (Exception e) {
                KLog.w("MusicService", "暂停失败 " + e);
            }
        }
    }

    // ---------- 定时播放（睡眠定时：到点暂停，不清队列；切歌/手动暂停不打断） ----------

    private android.os.CountDownTimer sleepTimer;

    /** 开启/重设定时播放：[minutes] 分钟后暂停播放，队列保留。到点只暂停不停止服务。 */
    private void startSleep(final int minutes) {
        cancelSleepTimerInternal();
        long ms = Math.max(60_000L, Math.min(600 * 60_000L, minutes * 60_000L));
        sleepEndAt = android.os.SystemClock.elapsedRealtime() + ms;
        sleepTimer = new android.os.CountDownTimer(ms, 1_000L) {
            @Override
            public void onTick(long millisUntilFinished) {
                // 剩余时间由 UI 轮询 sleepRemainingMs 显示
            }

            @Override
            public void onFinish() {
                sleepTimer = null;
                sleepEndAt = 0L;
                if (isPlaying) {
                    pauseInternal(false);
                    updateNotification();
                    broadcastState();
                    KLog.i("MusicService", "定时播放已到，播放已暂停");
                } else {
                    broadcastState();
                    KLog.i("MusicService", "定时播放已到（当前未播放）");
                }
            }
        };
        sleepTimer.start();
        KLog.i("MusicService", "定时播放：" + minutes + " 分钟后暂停");
    }

    /** 取消定时播放。 */
    private void cancelSleep() {
        cancelSleepTimerInternal();
        broadcastState();
        KLog.i("MusicService", "定时播放已取消");
    }

    private void cancelSleepTimerInternal() {
        if (sleepTimer != null) {
            sleepTimer.cancel();
            sleepTimer = null;
        }
        sleepEndAt = 0L;
    }

    private void resumeInternal() {
        if (player != null && !isPlaying && !isPreparing && currentIndex >= 0) {
            if (requestFocus()) {
                player.start();
                applyPlayerVolume(); // duck 态下手动恢复也保持低音量
                isPlaying = true;
                acquireLocks();
                updateNotification();
                updateRemotePlayState();
                broadcastState();
                handler.post(progressTicker);
                KLog.d("MusicService", "恢复播放");
            }
        }
    }

    private void onCompletionInternal() {
        KLog.d("MusicService", "播放完成");
        reportListenTime();
        next(mode == MODE_ONE);
    }

    private void next(boolean sameSongIfOne) {
        if (queue.isEmpty()) {
            return;
        }
        if (mode == MODE_ONE && sameSongIfOne) {
            playCurrent();
            return;
        }
        pendingSeekMs = -1L;
        int nextIndex;
        if (mode == MODE_SHUFFLE) {
            if (queue.size() == 1) {
                nextIndex = 0;
            } else {
                nextIndex = random.nextInt(queue.size());
                while (nextIndex == currentIndex) {
                    nextIndex = random.nextInt(queue.size());
                }
            }
        } else {
            nextIndex = (currentIndex + 1) % queue.size();
        }
        currentIndex = nextIndex;
        playCurrent();
    }

    private void previous() {
        if (queue.isEmpty()) {
            return;
        }
        pendingSeekMs = -1L;
        currentIndex = (currentIndex - 1 + queue.size()) % queue.size();
        playCurrent();
    }

    private void seekTo(long ms) {
        if (player != null) {
            try {
                player.seekTo((int) ms);
                positionMs = ms;
                persistState();
                broadcastState();
                if (Build.VERSION.SDK_INT >= 21) {
                    updateMediaSession(); // 进度条/播放栏跟着跳
                }
            } catch (Exception e) {
                KLog.w("MusicService", "seek 失败 " + e);
            }
        }
    }

    /** 把当前队列/序号/进度/模式写盘，供下次启动续播。 */
    private void persistState() {
        lastPersistMs = System.currentTimeMillis();
        long pos = positionMs;
        if (player != null && isPlaying) {
            try {
                pos = player.getCurrentPosition();
                positionMs = pos;
            } catch (Exception ignored) {
            }
        }
        PlaybackStore.save(this, queue, currentIndex, pos, mode);
    }

    /**
     * 应用启动入口：设置项开启且没有在播时，恢复上次队列并自动播放。
     * 同一进程只执行一次（横竖屏两个 Activity 都会调）。
     */
    public static void restoreIfEnabled(Context ctx) {
        if (ctx == null) {
            return;
        }
        Prefs.init(ctx);
        if (restoreOnce) {
            return;
        }
        restoreOnce = true;
        if (!Prefs.isResumePlay()) {
            return;
        }
        if (currentSong != null || !queue.isEmpty()) {
            return; // 已经在播或服务已在跑，不打断
        }
        if (PlaybackStore.load(ctx) == null) {
            return;
        }
        Intent i = new Intent(ctx, MusicService.class);
        i.setAction(ACTION_RESTORE);
        ctx.startService(i);
    }

    /** 当前 CDN 失败换下一个；全挂走降级/报错。 */
    private void tryNextCdnOrFail() {
        if (cdnUrls != null && urlTry + 1 < cdnUrls.length) {
            urlTry++;
            openAndPrepare(cdnUrls[urlTry], playRequestSeq);
            return;
        }
        if (fetchQuality == 320) {
            fetchQuality = 128;
            fetchAndPlay(currentSong, 128, playRequestSeq);
            return;
        }
        broadcastError("播放失败（网络或版权问题）");
    }

    private boolean requestFocus() {
        try {
            int r = audioManager.requestAudioFocus(focusListener,
                    AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception e) {
            KLog.w("MusicService", "焦点请求失败 " + e);
            return false; // 走延时重试，不再静默硬播
        }
    }

    // ---------- 通知栏 ----------

    private void updateNotification() {
        // 防弹衣：通知层任何异常都不许杀死播放流程（安卓 4 旧 API 差异多）
        try {
            updateNotificationInternal();
        } catch (Throwable t) {
            KLog.w("MusicService", "通知刷新失败（不影响播放）: " + t);
        }
    }

    private void updateNotificationInternal() {
        Song song = currentSong;
        boolean playing = isPlaying || (isPreparing && pendingStart);
        Notification n = buildNotification(song, playing);
        if (Build.VERSION.SDK_INT >= 21) {
            updateMediaSession(); // 通知与会话状态一起刷（播放栏信息/进度同步）
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("playback", "播放中",
                    NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        startForeground(NOTIF_ID, n);
        nm.notify(NOTIF_ID, n);
    }

    private Notification buildNotification(Song song, boolean playing) {
        try {
            return buildNotificationInternal(song, playing);
        } catch (Throwable t) {
            KLog.w("MusicService", "通知构建失败: " + t);
            // 兜底：最小通知（连兜底都失败就用系统默认）
            return new Notification.Builder(this)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setContentTitle(song == null ? getString(R.string.app_name) : song.title)
                    .getNotification();
        }
    }

    private Notification buildNotificationInternal(Song song, boolean playing) {
        Resources r = getResources();
        Intent open = new Intent(this, PlayerActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = new Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(song == null ? getString(R.string.app_name) : song.title)
                .setContentText(song == null ? "" : song.artist)
                .setContentIntent(openPi)
                .setOngoing(playing)
                .setWhen(0);
        // 专辑封面进通知大图位：贝贝桌面等第三方读通知专辑图走 largeIcon，
        // 不会去查 MediaSession 的 metadata——只喂会话不喂通知等于没喂。
        if (song != null) {
            Bitmap cover = coverForNotif(song.coverUrl);
            if (cover != null) {
                b.setLargeIcon(cover);
            }
            // 标准 metadata 补进通知 extras：桌面/锁屏按 android.media.metadata.*
            // 取值（含 ALBUM_ART_URI 封面 URL 兜底），对齐贝贝音乐 CarLite 的输出。
            // ★key 用字符串字面量：MediaMetadata 类是 API21+ 才有，API17 机顶盒上
            //   执行到常量引用就 NoClassDefFoundError → 服务崩 → 播放器全零。
            // ★addExtras(Bundle) 本身是 API19 方法：API17/18（安卓 4.2/4.3）盒子上
            //   NoSuchMethodError → 服务崩。4.2/4.3 桌面读 largeIcon 就够，extras 跳过。
            if (Build.VERSION.SDK_INT >= 19) {
                android.os.Bundle ex = new android.os.Bundle();
                ex.putString("android.media.metadata.TITLE", song.title);
                ex.putString("android.media.metadata.ARTIST", song.artist);
                ex.putString("android.media.metadata.ALBUM",
                        song.albumName == null ? "" : song.albumName);
                if (durationMs > 0) {
                    ex.putLong("android.media.metadata.DURATION", durationMs);
                }
                if (song.coverUrl != null && !song.coverUrl.isEmpty()) {
                    ex.putString("android.media.metadata.ALBUM_ART_URI", song.coverUrl);
                }
                b.addExtras(ex);
            }
        }

        // setVisibility 是 API 21 才有；4.x（API 16~19）上调用会抛 NoSuchMethodError
        // 直接杀掉进程（Error 抓不住）。锁屏可见性只在新版本设置，旧系统默认即为 public。
        if (Build.VERSION.SDK_INT >= 21 && Build.VERSION.SDK_INT < 26) {
            b = b.setVisibility(Notification.VISIBILITY_PUBLIC);
        }

        b.addAction(R.drawable.ic_prev, "上一首", prevIntent());
        b.addAction(R.drawable.ic_pause, playing ? "暂停" : "播放", playPauseIntent(playing));
        b.addAction(R.drawable.ic_next, "下一首", nextIntent());

        if (Build.VERSION.SDK_INT >= 21) {
            // 标准媒体通知：MediaStyle 三个控制键常驻紧凑区 + 进度条（每秒随进度刷新）
            Notification.MediaStyle style = new Notification.MediaStyle()
                    .setShowActionsInCompactView(0, 1, 2);
            // 绑定会话：通知与系统播放栏从此联动（没有它播放栏检测不到音乐）
            if (mediaSessionToken != null) {
                style.setMediaSession(mediaSessionToken);
            }
            b.setStyle(style);
            // 锁屏公开可见（4.x 上 setVisibility 会抛 NoSuchMethodError，所以只在 21+ 调）
            b = b.setVisibility(Notification.VISIBILITY_PUBLIC);
            if (playing && durationMs > 0) {
                b.setProgress((int) (durationMs / 1000), (int) (positionMs / 1000), false);
            }
        }
        return b.getNotification();
    }

    private PendingIntent servicePending(String action, int req) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(this, req, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent prevIntent() {
        return servicePending(ACTION_PREV, 3);
    }

    private PendingIntent nextIntent() {
        return servicePending(ACTION_NEXT, 4);
    }

    private PendingIntent playPauseIntent(boolean playing) {
        return servicePending(ACTION_PLAY_PAUSE, 5);
    }

    // ---------- RemoteControlClient（API17 锁屏 + 线控） ----------

    private void registerRemoteControl() {
        // API21+ 走 MediaStyle 通知 + MediaButtonReceiver 耳机线控；
        // RCC 是 4.x 锁屏方案，新系统上注册反而会和系统媒体通知打架，跳过
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                mediaButtonReceiver = new ComponentName(this, MediaButtonReceiver.class);
                audioManager.registerMediaButtonEventReceiver(mediaButtonReceiver);
                KLog.d("MusicService", "API21+：耳机线控已注册（走 MediaStyle 通知，无 RCC）");
            } catch (Exception e) {
                KLog.w("MusicService", "耳机线控注册失败（不影响播放）: " + e);
            }
            return;
        }
        try {
            mediaButtonReceiver = new ComponentName(this, MediaButtonReceiver.class);
            Intent btnIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
            btnIntent.setComponent(mediaButtonReceiver);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, btnIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            rcc = new RemoteControlClient(pi);
            rcc.setTransportControlFlags(
                    RemoteControlClient.FLAG_KEY_MEDIA_PLAY_PAUSE
                            | RemoteControlClient.FLAG_KEY_MEDIA_PREVIOUS
                            | RemoteControlClient.FLAG_KEY_MEDIA_NEXT
                            | RemoteControlClient.FLAG_KEY_MEDIA_STOP);
            audioManager.registerMediaButtonEventReceiver(mediaButtonReceiver);
            audioManager.registerRemoteControlClient(rcc);
            KLog.d("MusicService", "RemoteControlClient 已注册");
        } catch (Exception e) {
            KLog.w("MusicService", "RemoteControlClient 注册失败（不影响播放）: " + e);
        }
    }

    // ---------- MediaSession（API21+：系统播放栏/媒体控制靠它识别） ----------

    /** 建会话并激活：播放栏从此认我们是"正在播放的音乐 App"。 */
    private void createMediaSession() {
        try {
            mediaSession = new MediaSession(this, "kamusic");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    startService(new Intent(MusicService.this, MusicService.class)
                            .setAction(ACTION_PLAY_PAUSE));
                }

                @Override
                public void onPause() {
                    startService(new Intent(MusicService.this, MusicService.class)
                            .setAction(ACTION_PLAY_PAUSE));
                }

                @Override
                public void onSkipToNext() {
                    next(true);
                }

                @Override
                public void onSkipToPrevious() {
                    previous();
                }

                @Override
                public void onSeekTo(long pos) {
                    seekTo(pos);
                }
            });
            mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                    | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            // 耳机线控走会话（比广播注册更标准）
            Intent btn = new Intent(this, MediaButtonReceiver.class);
            btn.setAction(Intent.ACTION_MEDIA_BUTTON);
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, btn,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            mediaSession.setMediaButtonReceiver(pi);
            mediaSession.setActive(true);
            mediaSessionToken = mediaSession.getSessionToken();
            KLog.d("MusicService", "MediaSession 已激活（系统播放栏可识别）");
        } catch (Throwable t) {
            KLog.w("MusicService", "MediaSession 创建失败（不影响播放）: " + t);
            mediaSession = null;
        }
    }

    /** 同步元数据 + 播放状态到会话：切歌/播放暂停/进度都调（updateNotification 里带）。 */
    /** ★V5.62 播放页拿到准确歌词后调用：写入共享 LRC 并刷新会话 metadata 推给桌面。 */
    public static void publishSharedLrc(String lrc) {
        sharedLrc = lrc == null ? "" : lrc;
        MusicService s = sInstance;
        if (s != null) {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    try { s.updateMediaSession(); } catch (Throwable ignore) { }
                }
            });
        }
    }

    private void updateMediaSession() {
        if (Build.VERSION.SDK_INT < 21 || mediaSession == null || currentSong == null) {
            return;
        }
        try {
            android.media.MediaMetadata.Builder b = new android.media.MediaMetadata.Builder();
            b.putString(android.media.MediaMetadata.METADATA_KEY_TITLE, currentSong.title);
            b.putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, currentSong.artist);
            b.putString(android.media.MediaMetadata.METADATA_KEY_ALBUM, currentSong.albumName);
            if (durationMs > 0) {
                b.putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, durationMs);
            }
            // ★V5.62 协同歌词：把整份 LRC 原文塞进会话 metadata，贝贝桌面优先采用这份准词。
            if (!TextUtils.isEmpty(sharedLrc)) {
                b.putString(LRC_PUSH_KEY, sharedLrc);
            }
            Bitmap cover = coverForNotif(currentSong.coverUrl);
            if (cover != null) {
                // ★key 修正：桌面读的是 METADATA_KEY_ALBUM_ART（ALBUM_ART），不是 ARTWORK——
                // key 不匹配会话这条路必读不到。ARTWORK 兼容旧读取方一并保留。
                b.putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, cover);
                b.putBitmap("android.media.metadata.ARTWORK", cover);
            }
            mediaSession.setMetadata(b.build());

            long actions = android.media.session.PlaybackState.ACTION_PLAY
                    | android.media.session.PlaybackState.ACTION_PAUSE
                    | android.media.session.PlaybackState.ACTION_PLAY_PAUSE
                    | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
                    | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | android.media.session.PlaybackState.ACTION_SEEK_TO;
            int state;
            if (isPlaying || (isPreparing && pendingStart)) {
                state = android.media.session.PlaybackState.STATE_PLAYING;
            } else if (isPreparing) {
                state = android.media.session.PlaybackState.STATE_BUFFERING;
            } else {
                state = android.media.session.PlaybackState.STATE_PAUSED;
            }
            android.media.session.PlaybackState.Builder pb =
                    new android.media.session.PlaybackState.Builder()
                            .setActions(actions)
                            .setState(state, positionMs, 1.0f);
            mediaSession.setPlaybackState(pb.build());
        } catch (Throwable t) {
            KLog.w("MusicService", "MediaSession 同步失败 " + t);
        }
    }

    private void updateRemoteMetadata() {
        // addEditableKey 是 API 19；4.2(17) 上调用抛 NoSuchMethodError 杀进程，直接跳过元数据
        if (Build.VERSION.SDK_INT < 19) {
            return;
        }
        if (rcc == null || currentSong == null) {
            return;
        }
        try {
            RemoteControlClient.MetadataEditor editor = rcc.editMetadata(true);
            editor.addEditableKey(MediaMetadataRetriever.METADATA_KEY_TITLE);
            editor.addEditableKey(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            editor.addEditableKey(MediaMetadataRetriever.METADATA_KEY_ALBUM);
            editor.putString(MediaMetadataRetriever.METADATA_KEY_TITLE, currentSong.title);
            editor.putString(MediaMetadataRetriever.METADATA_KEY_ARTIST, currentSong.artist);
            editor.putString(MediaMetadataRetriever.METADATA_KEY_ALBUM, currentSong.albumName);
            Bitmap cover = coverForNotif(currentSong.coverUrl);
            if (cover != null) {
                editor.addEditableKey(RemoteControlClient.MetadataEditor.BITMAP_KEY_ARTWORK);
                editor.putBitmap(RemoteControlClient.MetadataEditor.BITMAP_KEY_ARTWORK, cover);
            }
            editor.apply();
        } catch (Exception e) {
            KLog.w("MusicService", "RCC 元数据失败 " + e);
        }
    }

    private void updateRemotePlayState() {
        // setPlaybackState 是 API 18；4.2(17) 上跳过
        if (Build.VERSION.SDK_INT < 18) {
            return;
        }
        if (rcc == null) {
            return;
        }
        try {
            int state = isPlaying
                    ? RemoteControlClient.PLAYSTATE_PLAYING
                    : RemoteControlClient.PLAYSTATE_PAUSED;
            rcc.setPlaybackState(state, positionMs, 1.0f);
        } catch (Exception e) {
            KLog.w("MusicService", "RCC 状态失败 " + e);
        }
    }

    /**
     * 封面解码缓存（只读缓存，绝不触发解码）：
     * URL 没变 → 返回缓存；未命中 → 返回 null（解码只允许在 fetchAndPlay 的后台线程跑——
     * 主线程同步解码会抛 NetworkOnMainThreadException 被吞 → 静默无封面。
     * 缓存未命中的那一轮通知先不带图，后台解码完成后 handler.post 刷新通知带图。
     */
    private Bitmap coverForNotif(String url) {
        if (TextUtils.equals(url, notifCoverUrl)) {
            return notifCover;
        }
        return null;
    }

    private Bitmap decodeCover(String url) {
        if (TextUtils.isEmpty(url)) {
            KLog.d("MusicService", "decodeCover: url 为空 → null");
            return null;
        }
        try {
            java.net.URL u = new java.net.URL(url);
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
            // 通知大图同理：HTTPS 封面（汽水等）在老系统需强开 TLS1.2
            com.beibei.kgmusic.net.ImageLoader.enableTls12(c);
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            // CDN 防盗链：无 UA 的裸请求直接拒（ImageLoader 一直带着这个头所以 UI 正常）
            c.setRequestProperty("User-Agent", "KA-Music-Android41/1.0");
            byte[] data = readAll(c.getInputStream());
            c.disconnect();
            if (data == null || data.length == 0) {
                KLog.w("MusicService", "decodeCover: 响应为空 " + url);
                return null;
            }
            // 按目标尺寸采样（通知 largeIcon 目标 ~512px）：原 inSampleSize=4 硬编码，
            // 原图小于 400px 时会解出小图，桌面拉伸发虚
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
                sample *= 2;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (bmp == null) {
                KLog.w("MusicService", "decodeCover: 解码失败 " + url);
                return null;
            }
            KLog.d("MusicService", "decodeCover ok " + bmp.getWidth() + "x" + bmp.getHeight()
                    + " sample=" + sample);
            return bmp;
        } catch (Exception e) {
            KLog.w("MusicService", "decodeCover 异常 " + url + " " + e);
            return null;
        }
    }

    private static byte[] readAll(java.io.InputStream is) throws Exception {
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = is.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
        }
        is.close();
        return buf.toByteArray();
    }

    // ---------- 听歌时长上报（签到前置条件） ----------

    private void reportListenTime() {
        if (!Prefs.isKgSource() || !Prefs.isLoggedIn()) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    new KgApi().reportListenTime();
                } catch (Exception e) {
                    KLog.w("MusicService", "时长上报失败 " + e);
                }
            }
        }).start();
    }

    // ---------- 锁 ----------

    private void acquireLocks() {
        // wakeLock 已在 onCreate 常驻持有，覆盖整个服务生命周期（含切歌空窗）
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "kamusic:wifi");
            }
            if (!wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Exception e) {
            KLog.w("MusicService", "锁获取失败 " + e);
        }
    }

    private void releaseLocks() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception e) {
            KLog.w("MusicService", "锁释放失败 " + e);
        }
    }

    // ---------- 状态广播 ----------

    private void broadcastState() {
        Intent i = new Intent(STATE_CHANGED);
        i.putExtra("playing", isPlaying);
        i.putExtra("index", currentIndex);
        i.putExtra("size", queue.size());
        i.putExtra("mode", mode);
        i.putExtra("sleepEndAt", sleepEndAt);
        i.putExtra("positionMs", positionMs);
        i.putExtra("durationMs", durationMs);
        i.putExtra("lyricNow", floatLyricNow);
        i.putExtra("lyricNext", floatLyricNext);
        if (currentSong != null) {
            i.putExtra("title", currentSong.title);
            i.putExtra("artist", currentSong.preview
                    ? (currentSong.artist + "（试听）") : currentSong.artist);
            i.putExtra("album", currentSong.albumName);
            i.putExtra("cover", currentSong.coverUrl);
        }
        sendBroadcast(i);
    }

    private void broadcastError(String msg) {
        lastError = msg;
        isPreparing = false;
        isPlaying = false;
        updateNotification();
        KLog.e("MusicService", "播放错误: " + msg, null);
        Intent i = new Intent(STATE_CHANGED);
        i.putExtra("error", msg);
        sendBroadcast(i);
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        cancelSleepTimerInternal();
        try {
            unregisterReceiver(becomingNoisyReceiver);
        } catch (Throwable ignored) {
        }
        if (floatLyric != null) {
            floatLyric.destroy();
            floatLyric = null;
        }
        handler.removeCallbacksAndMessages(null);
        // 先落盘再释放播放器：service 被系统回收后也能续播
        persistState();
        reportListenTime();
        try {
            if (Build.VERSION.SDK_INT >= 21 && mediaSession != null) {
                mediaSession.setActive(false);
                mediaSession.release();
                mediaSession = null;
                mediaSessionToken = null;
                KLog.i("MusicService", "MediaSession 已释放");
            }
        } catch (Exception e) {
            KLog.w("MusicService", "MediaSession 释放失败 " + e);
        }
        try {
            if (player != null) {
                player.release();
                player = null;
            }
        } catch (Exception e) {
            KLog.w("MusicService", "release 失败 " + e);
        }
        try {
            if (rcc != null && audioManager != null) {
                audioManager.unregisterRemoteControlClient(rcc);
            }
            if (mediaButtonReceiver != null && audioManager != null) {
                audioManager.unregisterMediaButtonEventReceiver(mediaButtonReceiver);
            }
        } catch (Exception e) {
            KLog.w("MusicService", "RCC 注销失败 " + e);
        }
        try {
            audioManager.abandonAudioFocus(focusListener);
        } catch (Exception ignored) {
        }
        releaseLocks();
        isPreparing = false;
        isPlaying = false;
        stopForeground(true);
        KLog.i("MusicService", "服务销毁");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Prefs 早初始化的桥（服务先于 Activity 启动时也能读配置）。 */
    private static final class PrefsHolder {
        static android.content.SharedPreferences prefs;

        static void init(Context ctx) {
            if (prefs == null) {
                prefs = ctx.getApplicationContext()
                        .getSharedPreferences("kamusic_prefs", Context.MODE_PRIVATE);
            }
        }
    }
}
