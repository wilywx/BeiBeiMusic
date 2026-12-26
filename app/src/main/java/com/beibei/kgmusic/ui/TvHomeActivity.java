package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.FavPlaylistStore;
import com.beibei.kgmusic.data.FavStore;
import com.beibei.kgmusic.data.HistoryStore;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.data.SceneCoverStore;
import com.beibei.kgmusic.net.ImageLoader;
import com.beibei.kgmusic.net.Json;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.LrcParser;
import com.beibei.kgmusic.net.QishuiDirect;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.net.WyDirect;
import com.beibei.kgmusic.player.MusicService;
import com.beibei.kgmusic.player.SignAlarm;
import com.beibei.kgmusic.player.SignHelper;
import com.beibei.kgmusic.util.KLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 首页（手机竖屏/横屏、TV 同一套）：五行信息流 + 底部播放浮层（歌词集成其中）。
 * 竖屏手机不再走带底部 dock 的三 Tab 页面，统一到这里。
 *
 * 焦点完全自己算：所有方向键在 Activity.onKeyDown 里拦截并返回 true，
 * 不给 Android 焦点搜索任何机会。行容器 TvRowScrollView 也把方向键透传上来。
 * 这样"按下去不动 / 点不开 / 乱跳"从根上消失。
 */
public final class TvHomeActivity extends ScaledActivity {

    /** backToHome 拉起首页时的标记：从播放页返回的导航，不是冷启动。 */
    static final String EXTRA_FROM_PLAYER = "from_player";

    private static final int Z_SEARCH = 0;
    private static final int Z_ROW_FIRST = 1;
    private static final int Z_ROW_LAST = 5;
    private static final int Z_PLAYER = 6;

    private static final int KIND_SONG = 0;
    private static final int KIND_PLAYLIST = 1;
    private static final int KIND_RANK = 2;
    private static final int KIND_LOGIN = 3;
    private static final int KIND_LOADING = 4;
    private static final int KIND_EMPTY = 5;
    private static final int KIND_SIGN = 6;
    private static final int KIND_FAVORITES = 7;
    private static final int KIND_SCENE = 8;

    /** 记录上次加载首页数据时的音源，设置页切换后返回自动刷新。 */
    private String lastLoadedSource = "";

    // 焦点状态
    private int zone = Z_ROW_FIRST;
    private final int[] lastCol = {-1, -1, -1, -1, -1};
    private int searchIdx = 0;       // 0 搜索 / 1 设置
    private int playerIdx = 1;       // 0 歌曲信息 / 1 播放 / 2 切歌（进入默认播放）
    // 从播放条按上时回到「从哪一行下来的」；启动直接落在播放键时它还是 0，即第一行
    private int lastRowBeforePlayer = 0;

    // 首帧焦点：布局没测量完之前 requestFocus 全是落空的，
    // 所以初始焦点必须等布局完成后再落；用户一旦按过键就不再自动改焦点。
    private boolean initialFocusApplied;
    // 自动续播是异步的（服务拉流几百毫秒），广播也可能因为时序丢掉，
    // 所以再挂一个短轮询：只要"真的在播"且用户还没动过遥控，就把焦点给播放键。
    private final android.os.Handler uiHandler = new android.os.Handler();
    private int autoPlayProbeCount;
    private boolean userNavigated;
    private boolean autoPlayFocusDone;

    // 视图
    private View root;
    // 每日推荐整批歌曲（点歌时整批进播放列表，从点击这首开始）
    private List<Song> recommendSongs = new ArrayList<Song>();
    /** 本地直连封面异步补齐后刷新推荐卡片（榜单同样复用这套回调）。 */
    private com.beibei.kgmusic.net.KwDirect.UiRefresh coverRefresh;
    private View searchBtn;
    private View settingsBtn;
    private TvFlowScrollView flow;
    private TvRowsLayout rowsHost;
    private final TvRow[] rows = new TvRow[5];
    /** 场景封面后台补齐的代次：切源/重新加载首页后旧线程自行退出，避免写回过期卡片。 */
    private int sceneCoverGen;
    private View songInfo;
    private ImageButton playBtn;
    private ImageButton nextBtn;
    private CoverView cover;
    private TextView titleText;
    private TextView artistText;
    private MiniLyricView lyricText;

    // 播放状态 / 歌词
    private String lyricSongKey = "";
    private List<LrcParser.Line> lyricLines;
    private boolean lyricLinesApplied;
    private long lastPosition = -1L;
    private String lastTitle = "";

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!MusicService.STATE_CHANGED.equals(intent.getAction())) {
                return;
            }
            updatePlayer(intent);
            // 自动续播是异步的（服务拉流要几百毫秒），等"真的在放"的广播到了再把焦点给播放键：
            // 用户没动过遥控时，一按就是暂停，不用先按一下"唤醒"。
            if (!autoPlayFocusDone && !userNavigated
                    && intent.getBooleanExtra("playing", false)
                    && !TextUtils.isEmpty(intent.getStringExtra("title"))) {
                autoPlayFocusDone = true;
                if (zone != Z_PLAYER) {
                    zone = Z_PLAYER;
                    playerIdx = 1;
                    applyFocus(false);
                }
            }
        }
    };

    // ---------- 数据模型 ----------

    private static final class TvCard {
        int kind;
        String label;
        String coverUrl;
        Song song;
        KgApi.Playlist playlist;
        KgApi.Rank rank;
        int sceneId;
    }

    private static final class TvRow {
        View root;
        TextView label;
        TvRowScrollView scroll;
        LinearLayout cards;
        String name;
        final List<TvCard> data = new ArrayList<TvCard>();
        final List<View> views = new ArrayList<View>();
        final List<Boolean> imageLoaded = new ArrayList<Boolean>();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        // 启动即续播：有上次现场且设置项开启时恢复队列并从上次位置播（进程内只做一次）
        MusicService.restoreIfEnabled(this);
        // 有播放现场（进程内服务活着、或刚 restoreIfEnabled 从磁盘恢复）→ 直接回播放页，
        // 不重载首页。场景：播放页按主页键退出后重开 App——服务一直在播，重进却停在首页。
        // 从播放页返回的导航（带标记）不跳播放页——否则返回→首页→又跳回播放页死循环。
        // 只有冷启动（无标记）才走「有现场回播放页」。
        boolean fromPlayer = getIntent().getBooleanExtra(EXTRA_FROM_PLAYER, false);
        if (!fromPlayer && MusicService.currentSong != null) {
            KLog.i("TvHome", "有播放现场，直接回播放页");
            startActivity(new Intent(this, PlayerActivity.class)
                    .putExtra(PlayerActivity.EXTRA_SOLO_TASK, true));
            finish();
            return;
        }

        // 竖屏手机也直接进本页：和横屏同一套五行信息流，没有底部三 Tab dock，
        // 「竖屏/横屏两个首页」从此消失（MainActivity 仅作通知打开的兜底入口）。
        setContentView(R.layout.activity_tv_home);
        bindViews();
        buildRows();
        coverRefresh = new com.beibei.kgmusic.net.KwDirect.UiRefresh() {
            @Override
            public void onCoversReady() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing()) {
                            refreshRecommendCards();
                        }
                    }
                });
            }
        };
        com.beibei.kgmusic.net.KwDirect.registerUiRefresh(coverRefresh);
        lastLoadedSource = Prefs.getMusicSource();
        loadAllRows();
        if (Prefs.isKgSource() && Prefs.isLoggedIn()) {
            SignAlarm.maybeSchedule(this);
            SignHelper.trySign(this, new SignHelper.SignResult() {
                @Override
                public void onResult(boolean success, String msg) {
                    if (!isFinishing()) {
                        Toast.makeText(TvHomeActivity.this, msg, Toast.LENGTH_SHORT).show();
                        loadMyPlaylists();
                    }
                }
            });
        }

        // 布局完成后再落初始焦点：onCreate 里 View 还没测量，requestFocus 一定落空，
        // 结果就是首帧没有任何 View 持有焦点 —— 第一次按方向键会被系统拿去跑焦点搜索。
        flow.post(new Runnable() {
            @Override
            public void run() {
                applyInitialFocus();
            }
        });
        uiHandler.postDelayed(autoPlayProbe, 120);
    }

    /** 盯住"自动续播真的开始了"，把焦点落到播放/暂停键：遥控一按就能暂停。 */
    private final Runnable autoPlayProbe = new Runnable() {
        @Override
        public void run() {
            if (autoPlayFocusDone || userNavigated) {
                return;
            }
            if (MusicService.isPlaying) {
                autoPlayFocusDone = true;
                zone = Z_PLAYER;
                playerIdx = 1;
                applyFocus(false);
                return;
            }
            if (++autoPlayProbeCount < 40) { // 最多盯 6 秒
                uiHandler.postDelayed(this, 150);
            }
        }
    };

    /** 首帧焦点：自动续播在响 → 直接给播放/暂停键；否则给每日推荐第一张。 */
    private void applyInitialFocus() {
        if (initialFocusApplied) {
            return;
        }
        initialFocusApplied = true;
        if (!autoPlayFocusDone && !userNavigated) {
            if (MusicService.isPlaying) {
                zone = Z_PLAYER;
                playerIdx = 1;
            } else {
                zone = Z_ROW_FIRST;
            }
        }
        applyFocus(false);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            return;
        }
        // 从别的应用/页面回来时窗口焦点会重新给一次，这里兜住"没有任何 View 持有焦点"的状态。
        if (!initialFocusApplied) {
            applyInitialFocus();
        } else if (getCurrentFocus() == null) {
            applyFocus(false);
        }
    }

    private void bindViews() {
        root = findViewById(R.id.tv_root);
        searchBtn = findViewById(R.id.tv_search);
        settingsBtn = findViewById(R.id.tv_settings);
        flow = (TvFlowScrollView) findViewById(R.id.tv_flow);
        songInfo = findViewById(R.id.tv_song_info);
        playBtn = (ImageButton) findViewById(R.id.tv_play);
        nextBtn = (ImageButton) findViewById(R.id.tv_next);
        cover = (CoverView) findViewById(R.id.tv_cover);
        titleText = (TextView) findViewById(R.id.tv_title);
        artistText = (TextView) findViewById(R.id.tv_artist);
        lyricText = (MiniLyricView) findViewById(R.id.tv_lyric);

        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(TvHomeActivity.this, SearchActivity.class));
            }
        });
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(TvHomeActivity.this, SettingsActivity.class));
            }
        });
        songInfo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(TvHomeActivity.this, PlayerActivity.class));
            }
        });
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(TvHomeActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_PLAY_PAUSE));
            }
        });
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(TvHomeActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_NEXT));
            }
        });
    }

    private void buildRows() {
        LinearLayout host = (LinearLayout) findViewById(R.id.tv_rows);
        if (host instanceof TvRowsLayout) {
            rowsHost = (TvRowsLayout) host;
        }
        String[] names = {"每日推荐", "推荐歌单", "VIP歌单", "排行榜", "我的歌单"};
        for (int i = 0; i < names.length; i++) {
            TvRow r = new TvRow();
            r.name = names[i];
            r.root = getLayoutInflater().inflate(R.layout.item_tv_row, host, false);
            r.label = (TextView) r.root.findViewById(R.id.tv_row_label);
            r.scroll = (TvRowScrollView) r.root.findViewById(R.id.tv_row_scroll);
            r.cards = (LinearLayout) r.root.findViewById(R.id.tv_row_cards);
            r.label.setText(r.name);
            // 数据未到时拿它当焦点落点，必须可聚焦
            r.scroll.setFocusable(true);

            final int rowIdx = i;
            // API23+ 用系统滚动回调；API<23 没有该回调，改在焦点移动滚动行时
            // （ensureColVisible）手动触发 loadVisibleImages——两种路径都只加载
            // 视窗附近的图，不会几十张一起发请求。
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                r.scroll.setOnScrollChangeListener(
                        new android.view.View.OnScrollChangeListener() {
                            @Override
                            public void onScrollChange(View v, int scrollX, int scrollY,
                                                       int oldScrollX, int oldScrollY) {
                                loadVisibleImages(rows[rowIdx]);
                            }
                        });
            }
            host.addView(r.root);
            rows[i] = r;
        }
    }
    // ---------- 数据加载 ----------

    private void loadAllRows() {
        applyRowLabels();
        if (Prefs.isQishuiSource()) {
            // 汽水：前四行平分 45 个场景模式，第五行同样是「我的歌单」（本机收藏 + 收藏歌单，所有音源都显示）
            loadQishuiScenes();
            loadMyPlaylists();
            return;
        }
        if (Prefs.isNeteaseSource()) {
            // 网易云：每日推荐（未登录给新歌）/ 推荐歌单 / 精品歌单 / 排行榜 / 我的歌单
            loadRecommend();
            loadMyPlaylists();
            loadFeaturedPlaylists();
            loadVipPlaylists();
            loadRanks();
            return;
        }
        loadRecommend();
        loadMyPlaylists();
        loadFeaturedPlaylists();
        loadVipPlaylists();
        loadRanks();
    }

    /** 切换音源后回来同一 Activity 实例，行标题要跟着音源重置。 */
    private void applyRowLabels() {
        String[] names;
        if (Prefs.isQishuiSource()) {
            names = new String[] { "场景模式", "场景模式 2", "场景模式 3", "场景模式 4", "我的歌单" };
        } else if (Prefs.isNeteaseSource()) {
            names = new String[] { "每日推荐", "推荐歌单", "精品歌单", "排行榜", "我的歌单" };
        } else {
            names = new String[] { "每日推荐", "推荐歌单", "VIP歌单", "排行榜", "我的歌单" };
        }
        for (int i = 0; i < rows.length && i < names.length; i++) {
            if (rows[i] != null && rows[i].label != null) {
                rows[i].label.setText(names[i]);
            }
        }
    }

    /** 汽水首页：45 个场景模式平均摊到前四行（每行 12/12/12/9），第五行留给「我的歌单」。 */
    private void loadQishuiScenes() {
        final int sceneRows = rows.length - 1;
        sceneCoverGen++;
        for (int i = 0; i < sceneRows; i++) {
            showLoading(rows[i]);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<QishuiDirect.SceneMode> all = new QishuiDirect().sceneModes();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || !Prefs.isQishuiSource()) {
                                return;
                            }
                            int n = all == null ? 0 : all.size();
                            int perRow = n == 0 ? 1 : Math.max(1, (n + sceneRows - 1) / sceneRows);
                            for (int r = 0; r < sceneRows; r++) {
                                List<TvCard> cards = new ArrayList<TvCard>();
                                for (int i = r * perRow; i < n && i < (r + 1) * perRow; i++) {
                                    QishuiDirect.SceneMode m = all.get(i);
                                    if (m == null || TextUtils.isEmpty(m.name)) {
                                        continue;
                                    }
                                    TvCard c = new TvCard();
                                    c.kind = KIND_SCENE;
                                    c.label = m.name;
                                    c.sceneId = m.id;
                                    // 场景本身没有封面：用上次缓存里该场景首首歌的封面
                                    c.coverUrl = SceneCoverStore.get(TvHomeActivity.this, m.id);
                                    cards.add(c);
                                }
                                if (cards.isEmpty()) {
                                    cards = emptyCards(n == 0 && r == 0 ? "暂无场景" : "");
                                }
                                setRowData(rows[r], cards);
                            }
                            KLog.d("TvHome", "汽水场景模式 " + n + " 个");
                            fillSceneCovers(all);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "汽水场景加载失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || !Prefs.isQishuiSource()) {
                                return;
                            }
                            setRowData(rows[0], emptyCards("场景加载失败"));
                            for (int r = 1; r < sceneRows; r++) {
                                setRowData(rows[r], emptyCards(""));
                            }
                        }
                    });
                }
            }
        }).start();
    }

    /**
     * 场景卡片封面补齐：汽水场景接口不配封面。对缓存里还没有封面的场景，
     * 后台拉该场景首屏曲目流（count=1，实测返回约 6 首），取第一首有封面的歌当卡片封面：
     * 立即回填卡片 + 写入 SceneCoverStore，下次启动直接命中缓存不再请求。
     * 两线程并发、按场景顺序派发（第一行先补），切源/重载后由 sceneCoverGen 作废旧线程。
     */
    private void fillSceneCovers(final List<QishuiDirect.SceneMode> all) {
        if (all == null || all.isEmpty()) {
            return;
        }
        final android.content.Context app = getApplicationContext();
        boolean need = false;
        for (int i = 0; i < all.size() && !need; i++) {
            QishuiDirect.SceneMode m = all.get(i);
            if (m != null && m.id > 0 && TextUtils.isEmpty(SceneCoverStore.get(this, m.id))) {
                need = true;
            }
        }
        if (!need) {
            return;
        }
        final int gen = sceneCoverGen;
        final java.util.concurrent.atomic.AtomicInteger next =
                new java.util.concurrent.atomic.AtomicInteger(0);
        for (int t = 0; t < 2; t++) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    QishuiDirect qs = new QishuiDirect();
                    int filled = 0;
                    while (true) {
                        int idx = next.getAndIncrement();
                        if (idx >= all.size()) {
                            break;
                        }
                        if (gen != sceneCoverGen || !Prefs.isQishuiSource()) {
                            return;
                        }
                        QishuiDirect.SceneMode m = all.get(idx);
                        if (m == null || m.id <= 0 || !TextUtils.isEmpty(SceneCoverStore.get(app, m.id))) {
                            continue;
                        }
                        String cover = "";
                        try {
                            QishuiDirect.FeedPage fp = qs.feedScene(m.id, null, true, 1);
                            if (fp != null && fp.items != null) {
                                for (QishuiDirect.Item it : fp.items) {
                                    if (it != null && it.song != null
                                            && !TextUtils.isEmpty(it.song.coverUrl)) {
                                        cover = it.song.coverUrl;
                                        break;
                                    }
                                }
                            }
                        } catch (Exception e) {
                            KLog.w("TvHome", "场景封面拉取失败 " + m.id + " " + m.name + " : " + e);
                        }
                        if (TextUtils.isEmpty(cover)) {
                            continue;
                        }
                        SceneCoverStore.put(app, m.id, cover);
                        filled++;
                        final int sid = m.id;
                        final String url = cover;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || gen != sceneCoverGen || !Prefs.isQishuiSource()) {
                                    return;
                                }
                                applySceneCover(sid, url);
                            }
                        });
                    }
                    if (filled > 0) {
                        KLog.d("TvHome", "场景封面补齐 " + filled + " 个");
                    }
                }
            }).start();
        }
    }

    /** 把新拿到的场景封面贴到对应卡片上（只改封面视图，不重建行、不扰动焦点）。 */
    private void applySceneCover(final int sceneId, final String url) {
        if (TextUtils.isEmpty(url)) {
            return;
        }
        for (int r = 0; r < rows.length; r++) {
            TvRow row = rows[r];
            if (row == null) {
                continue;
            }
            for (int i = 0; i < row.data.size(); i++) {
                TvCard c = row.data.get(i);
                if (c == null || c.kind != KIND_SCENE || c.sceneId != sceneId) {
                    continue;
                }
                c.coverUrl = url;
                if (i >= row.views.size()) {
                    continue;
                }
                final CoverView cv = (CoverView) row.views.get(i).findViewById(R.id.tv_card_cover);
                if (cv == null) {
                    continue;
                }
                ImageLoader.get().load(url, 200, new ImageLoader.LoadCallback() {
                    @Override
                    public void onLoaded(Bitmap bmp) {
                        if (bmp != null && !isFinishing()) {
                            cv.setImageBitmap(bmp);
                        }
                    }
                });
            }
        }
    }

    private void loadRecommend() {
        showLoading(rows[0]);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Song> list = new KgApi().recommendSongs();
                    stampSource(list, Prefs.getMusicSource());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            recommendSongs = list; // 整批留着，点歌时整批进播放列表
                            refreshRecommendCards();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "推荐失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setRowData(rows[0], emptyCards("推荐加载失败"));
                        }
                    });
                }
            }
        }).start();
    }

    /** 推荐行卡片重建：封面异步补齐后调用，沿用最新 s.coverUrl 且保留焦点列。 */
    private void refreshRecommendCards() {
        // 汽水模式前四行是场景模式，不能被旧的推荐数据（或迟到的封面回调）覆盖
        if (recommendSongs == null || Prefs.isQishuiSource()) return;
        List<TvCard> cards = new ArrayList<TvCard>();
        for (Song s : recommendSongs) {
            TvCard c = new TvCard();
            c.kind = KIND_SONG;
            c.label = s.title;
            c.coverUrl = s.coverUrl;
            c.song = s;
            cards.add(c);
        }
        setRowData(rows[0], cards);
    }

    /** 「我的歌单」行末尾卡片：KG 未登录给登录入口，已登录给签到；网易云未登录给登录入口。 */
    private TvCard myPlaylistTailCard() {
        if (Prefs.isNeteaseSource()) {
            if (WyDirect.isLoggedIn()) {
                return null;
            }
            TvCard wy = new TvCard();
            wy.kind = KIND_LOGIN;
            wy.label = "登录网易云";
            return wy;
        }
        if (!Prefs.isKgSource()) {
            return null;
        }
        TvCard c = new TvCard();
        if (!Prefs.isLoggedIn()) {
            c.kind = KIND_LOGIN;
            c.label = "登录酷狗";
        } else {
            c.kind = KIND_SIGN;
            c.label = Prefs.signedToday() ? "已领今日VIP" : "每日签到";
        }
        return c;
    }

    private void loadMyPlaylists() {
        final List<TvCard> baseCards = new ArrayList<TvCard>();
        TvCard fav = new TvCard();
        fav.kind = KIND_FAVORITES;
        fav.label = "本机收藏";
        baseCards.add(fav);

        // 用户在歌单页右上角收藏的本机歌单
        for (KgApi.Playlist p : FavPlaylistStore.list(this)) {
            TvCard c = new TvCard();
            c.kind = KIND_PLAYLIST;
            c.label = p.name;
            c.coverUrl = p.coverUrl;
            c.playlist = p;
            baseCards.add(c);
        }
        List<TvCard> display = new ArrayList<TvCard>(baseCards);
        TvCard tail = myPlaylistTailCard();
        if (tail != null) {
            display.add(tail);
        }
        setRowData(rows[4], display);
        fillMissingPlaylistCovers(rows[4], display);

        // KG 音源已登录时，异步追加酷狗云端歌单
        if (Prefs.isKgSource() && Prefs.isLoggedIn()) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final List<KgApi.Playlist> mine = new KgApi().myPlaylists();
                        if (mine == null || mine.isEmpty()) {
                            return;
                        }
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || !Prefs.isKgSource()) {
                                    return;
                                }
                                List<TvCard> merged = new ArrayList<TvCard>(baseCards);
                                for (KgApi.Playlist p : mine) {
                                    TvCard c = new TvCard();
                                    c.kind = KIND_PLAYLIST;
                                    c.label = p.name;
                                    c.coverUrl = p.coverUrl;
                                    c.playlist = p;
                                    merged.add(c);
                                }
                                TvCard tailCard = myPlaylistTailCard();
                                if (tailCard != null) {
                                    merged.add(tailCard);
                                }
                                setRowData(rows[4], merged);
                                fillMissingPlaylistCovers(rows[4], merged);
                            }
                        });
                    } catch (Exception e) {
                        KLog.w("TvHome", "拉取酷狗我的歌单失败: " + e);
                    }
                }
            }).start();
        } else if (Prefs.isNeteaseSource() && WyDirect.isLoggedIn()) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final List<KgApi.Playlist> mine = new KgApi().myPlaylists();
                        if (mine == null || mine.isEmpty()) {
                            return;
                        }
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || !Prefs.isNeteaseSource()) {
                                    return;
                                }
                                List<TvCard> merged = new ArrayList<TvCard>(baseCards);
                                for (KgApi.Playlist p : mine) {
                                    TvCard c = new TvCard();
                                    c.kind = KIND_PLAYLIST;
                                    c.label = p.name;
                                    c.coverUrl = p.coverUrl;
                                    c.playlist = p;
                                    merged.add(c);
                                }
                                TvCard tailCard = myPlaylistTailCard();
                                if (tailCard != null) {
                                    merged.add(tailCard);
                                }
                                setRowData(rows[4], merged);
                                fillMissingPlaylistCovers(rows[4], merged);
                            }
                        });
                    } catch (Exception e) {
                        KLog.w("TvHome", "拉取网易云我的歌单失败: " + e);
                    }
                }
            }).start();
        }
    }

    /** 封面兜底：服务端没给封面的歌单/本机收藏，取里面第一首有封面的歌曲专辑图。 */
    private void fillMissingPlaylistCovers(final TvRow row, final List<TvCard> cards) {
        if (row == null || cards == null || cards.isEmpty()) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Integer> changed = new ArrayList<Integer>();
                for (int i = 0; i < cards.size(); i++) {
                    final TvCard c = cards.get(i);
                    if (!TextUtils.isEmpty(c.coverUrl)) {
                        continue;
                    }
                    String found = "";
                    if (c.kind == KIND_FAVORITES) {
                        try {
                            for (Song song : FavStore.favSongs(TvHomeActivity.this)) {
                                if (!TextUtils.isEmpty(song.coverUrl)) {
                                    found = song.coverUrl;
                                    break;
                                }
                            }
                        } catch (Throwable t) {
                            KLog.w("TvHome", "本机收藏封面兜底失败 " + t);
                        }
                    } else if (c.kind == KIND_PLAYLIST && c.playlist != null
                            && !TextUtils.isEmpty(c.playlist.gcid)) {
                        try {
                            // 按歌单自身来源音源拉曲目（跨源收藏的酷我/酷狗歌单在汽水音源下也能补封面）
                            KgApi.TrackPage tp = new KgApi(c.playlist.effectiveSource())
                                    .playlistTracksPage(c.playlist.gcid, 1, 10);
                            if (tp != null && tp.songs != null) {
                                for (Song song : tp.songs) {
                                    if (!TextUtils.isEmpty(song.coverUrl)) {
                                        found = song.coverUrl;
                                        break;
                                    }
                                }
                            }
                        } catch (Throwable t) {
                            KLog.w("TvHome", "歌单封面兜底失败 " + t);
                        }
                    } else {
                        continue;
                    }
                    if (!TextUtils.isEmpty(found)) {
                        c.coverUrl = found;
                        changed.add(Integer.valueOf(i));
                    }
                }
                if (changed.isEmpty()) {
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) {
                            return;
                        }
                        for (Integer idx : changed) {
                            int i = idx.intValue();
                            if (i >= row.data.size() || i >= row.imageLoaded.size()
                                    || row.data.get(i) != cards.get(i)) {
                                continue;
                            }
                            row.imageLoaded.set(i, Boolean.FALSE);
                        }
                        loadVisibleImages(row);
                    }
                });
            }
        }).start();
    }

    /** 给一批歌打上来源音源（已有来源的不覆盖），跨源播放/收藏靠它路由。 */
    private static void stampSource(List<Song> list, String src) {
        if (list == null || TextUtils.isEmpty(src)) {
            return;
        }
        for (Song s : list) {
            if (s != null && TextUtils.isEmpty(s.source)) {
                s.source = src;
            }
        }
    }

    private void doKgSign() {
        Toast.makeText(this, "正在签到领取酷狗 VIP…", Toast.LENGTH_SHORT).show();
        SignHelper.trySign(this, new SignHelper.SignResult() {
            @Override
            public void onResult(boolean success, String msg) {
                if (!isFinishing()) {
                    Toast.makeText(TvHomeActivity.this, msg, Toast.LENGTH_LONG).show();
                    loadMyPlaylists();
                }
            }
        });
    }

    /** 把歌单列表转成卡片并刷到指定行；两个歌单行共用。 */
    private void applyPlaylistRow(final int rowIdx, List<KgApi.Playlist> list) {
        List<TvCard> cards = new ArrayList<TvCard>();
        String src = Prefs.getMusicSource();
        for (KgApi.Playlist p : list) {
            if (p != null && TextUtils.isEmpty(p.source)) {
                p.source = src; // 记录来源音源：切到别的音源后点开仍按原源拉曲目
            }
            TvCard c = new TvCard();
            c.kind = KIND_PLAYLIST;
            c.label = p.name;
            c.coverUrl = p.coverUrl;
            c.playlist = p;
            cards.add(c);
        }
        setRowData(rows[rowIdx], cards);
    }

    private void loadFeaturedPlaylists() {
        showLoading(rows[1]);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    KgApi api = new KgApi();
                    List<KgApi.Playlist> list;
                    try {
                        list = api.recommendPlaylists();
                    } catch (Exception e) {
                        KLog.w("TvHome", "官方推荐歌单失败，回退搜索: " + e);
                        list = api.topPlaylists(1, 30);
                    }
                    final List<KgApi.Playlist> data = list;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            applyPlaylistRow(1, data);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "推荐歌单失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setRowData(rows[1], emptyCards("歌单加载失败"));
                        }
                    });
                }
            }
        }).start();
    }

    private void loadVipPlaylists() {
        showLoading(rows[2]);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    KgApi api = new KgApi();
                    List<KgApi.Playlist> list;
                    try {
                        list = api.vipPlaylists(1, 24);
                    } catch (Exception e) {
                        KLog.w("TvHome", "VIP歌单失败，回退搜索: " + e);
                        list = api.topPlaylists(1, 24);
                    }
                    final List<KgApi.Playlist> data = list;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            applyPlaylistRow(2, data);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "VIP歌单失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setRowData(rows[2], emptyCards("VIP歌单加载失败"));
                        }
                    });
                }
            }
        }).start();
    }

    private void loadRanks() {
        showLoading(rows[3]);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<KgApi.Rank> list = new KgApi().rankList();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            List<TvCard> cards = new ArrayList<TvCard>();
                            for (KgApi.Rank r : list) {
                                TvCard c = new TvCard();
                                c.kind = KIND_RANK;
                                c.label = r.name;
                                c.coverUrl = r.coverUrl;
                                c.rank = r;
                                cards.add(c);
                            }
                            setRowData(rows[3], cards);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "排行榜失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setRowData(rows[3], emptyCards("榜单加载失败"));
                        }
                    });
                }
            }
        }).start();
    }

    private List<TvCard> emptyCards(String text) {
        List<TvCard> cards = new ArrayList<TvCard>();
        TvCard c = new TvCard();
        c.kind = KIND_EMPTY;
        c.label = text;
        cards.add(c);
        return cards;
    }

    private void showLoading(TvRow row) {
        setRowData(row, emptyCards("加载中…"));
    }

    /** 兜底封面：服务端不下发封面（自建歌单常见）的卡片用它，缓存一张复用。 */
    private static Bitmap defaultCoverBitmap;

    private static Bitmap defaultCoverBitmap() {
        if (defaultCoverBitmap == null || defaultCoverBitmap.isRecycled()) {
            Bitmap bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setShader(new LinearGradient(0, 0, 200, 200,
                    0xFF2A3444, 0xFF141A26, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, 200, 200, bg);
            Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
            note.setColor(0x66E11D48);
            note.setTextSize(96);
            note.setTextAlign(Paint.Align.CENTER);
            note.setFakeBoldText(true);
            c.drawText("♪", 100, 148, note);
            defaultCoverBitmap = bmp;
        }
        return defaultCoverBitmap;
    }

    private void setRowData(TvRow row, List<TvCard> data) {
        row.data.clear();
        row.data.addAll(data);
        row.cards.removeAllViews();
        row.views.clear();
        row.imageLoaded.clear();

        for (int i = 0; i < row.data.size(); i++) {
            final TvCard card = row.data.get(i);
            View v = getLayoutInflater().inflate(R.layout.item_tv_card, row.cards, false);
            TvCardView cardView = (TvCardView) v.findViewById(R.id.tv_card);
            CoverView coverView = (CoverView) v.findViewById(R.id.tv_card_cover);
            TextView labelView = (TextView) v.findViewById(R.id.tv_card_title);
            labelView.setText(card.label);
            coverView.setPlaceholderText(
                    card.kind == KIND_EMPTY ? "" : (card.label == null ? "" : card.label));
            // 服务端没下发封面（自建歌单常见）：套兜底封面，别只剩占位底图
            if (TextUtils.isEmpty(card.coverUrl)
                    && card.kind != KIND_EMPTY) {
                coverView.setImageBitmap(defaultCoverBitmap());
            }

            cardView.setTag(Integer.valueOf(i));
            cardView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    activateCard(card);
                }
            });

            row.cards.addView(v);
            row.views.add(cardView);
            row.imageLoaded.add(Boolean.FALSE);
        }

        // 数据变化后如果焦点正在本行，重新落到同一列（越界则夹取）
        if (zone >= Z_ROW_FIRST && zone <= Z_ROW_LAST) {
            int r = zone - Z_ROW_FIRST;
            if (r >= 0 && r < rows.length && rows[r] == row) {
                clampAndApplyFocus();
            }
        }
        loadVisibleImages(row);
    }

    /** 图片懒加载：只加载视窗附近的卡片，避免几十张图同时发请求。 */
    private void loadVisibleImages(TvRow row) {
        if (row == null || row.data.isEmpty()) {
            return;
        }
        int cardW = dp(124);
        if (!row.views.isEmpty() && row.views.get(0).getWidth() > 0) {
            cardW = row.views.get(0).getWidth() + 2 * getResources()
                    .getDimensionPixelSize(R.dimen.tv_card_gap_half);
        }
        int scrollX = row.scroll.getScrollX();
        int viewW = row.scroll.getWidth();
        if (viewW <= 0) {
            viewW = dp(900);
        }
        int from = Math.max(0, scrollX / cardW - 1);
        int to = Math.min(row.data.size() - 1, (scrollX + viewW) / cardW + 1);
        for (int i = from; i <= to; i++) {
            if (i >= row.imageLoaded.size() || row.imageLoaded.get(i).booleanValue()) {
                continue;
            }
            TvCard card = row.data.get(i);
            if (TextUtils.isEmpty(card.coverUrl)) {
                row.imageLoaded.set(i, Boolean.TRUE);
                continue;
            }
            row.imageLoaded.set(i, Boolean.TRUE);
            if (i >= row.views.size()) {
                continue;
            }
            final CoverView cv = (CoverView) row.views.get(i).findViewById(R.id.tv_card_cover);
            ImageLoader.get().load(card.coverUrl, 200, new ImageLoader.LoadCallback() {
                @Override
                public void onLoaded(android.graphics.Bitmap bmp) {
                    cv.setImageBitmap(bmp);
                }
            });
        }
    }

    // ---------- 焦点控制 ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean nav = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER;
        if (!nav) {
            return super.dispatchKeyEvent(event);
        }
        // 方向/确定键在 Activity 这一层全部截住，DOWN 和 UP 都吞掉：
        // 1) 子 View 拿不到，播放/暂停按钮的 onClick 不会被 OK 键误触发；遮住
        // 2) 系统焦点搜索不会介入，第一次按键就由我们自己的焦点控制器处理，不会"多点一下才动"。
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            userNavigated = true;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    moveHorizontal(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    moveHorizontal(1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    moveVertical(-1);
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    moveVertical(1);
                    return true;
                default:
                    activateFocused();
                    return true;
            }
        }
        return true;
    }

    private void moveHorizontal(int delta) {
        if (zone == Z_SEARCH) {
            searchIdx = clamp(searchIdx + delta, 0, 1);
        } else if (zone == Z_PLAYER) {
            playerIdx = clamp(playerIdx + delta, 0, 2);
        } else {
            int r = zone - Z_ROW_FIRST;
            TvRow row = rows[r];
            int count = row.data.size();
            if (count == 0) {
                return;
            }
            int col = clamp(colOf(r) + delta, 0, count - 1);
            lastCol[r] = col;
        }
        applyFocus(true);
    }

    private void moveVertical(int delta) {
        if (delta < 0) {
            if (zone == Z_SEARCH) {
                return;
            }
            if (zone == Z_PLAYER) {
                // 回上次离开的那一行，而不是固定跳最后一行（否则来回跳很别扭）
                int back = lastRowBeforePlayer;
                if (back < 0) {
                    back = 0;
                }
                if (back > rows.length - 1) {
                    back = rows.length - 1;
                }
                zone = Z_ROW_FIRST + back;
            } else {
                int r = zone - Z_ROW_FIRST;
                if (r == 0) {
                    zone = Z_SEARCH;
                } else {
                    zone = Z_ROW_FIRST + r - 1;
                }
            }
        } else {
            if (zone == Z_SEARCH) {
                zone = Z_ROW_FIRST;
            } else if (zone == Z_PLAYER) {
                return;
            } else {
                int r = zone - Z_ROW_FIRST;
                if (r == rows.length - 1) {
                    lastRowBeforePlayer = r;
                    zone = Z_PLAYER;
                    playerIdx = 1; // 进入浮层默认播放键
                } else {
                    zone = Z_ROW_FIRST + r + 1;
                }
            }
        }
        applyFocus(true);
    }

    private int colOf(int rowIndex) {
        int col = lastCol[rowIndex];
        int count = rows[rowIndex].data.size();
        if (col < 0 && count > 0) {
            col = 0; // 首次进入落第一个（居中会在数据少时乱跳，且遥控习惯是从头开始）
            lastCol[rowIndex] = col;
        }
        if (count > 0) {
            col = clamp(col, 0, count - 1);
        }
        return col;
    }

    private void clampAndApplyFocus() {
        int r = zone - Z_ROW_FIRST;
        if (r >= 0 && r < rows.length) {
            colOf(r);
        }
        applyFocus(true);
    }

    private long lastBackAt = 0L;

    private void applyFocus(boolean scrollRow) {
        int rowToScroll = -1;
        int col = -1;

        if (zone == Z_SEARCH) {
            // 搜索条现在属于滚动内容的一部分（不置顶），焦点上来时把内容滚回顶部
            if (flow != null && flow.getScrollY() != 0) {
                flow.smoothScrollTo(0, 0);
            }
        } else if (zone >= Z_ROW_FIRST && zone <= Z_ROW_LAST) {
            int r = zone - Z_ROW_FIRST;
            col = colOf(r);
            rowToScroll = r;
        }

        // 视觉焦点完全由 (zone, col, playerIdx) 算出来，一次调用必定生效：
        // 卡片靠放大 + 描边，其余控件靠 setSelected 走 selector 的 state_selected 分支。
        // 不再依赖任何 View 真的拿到系统焦点 —— 这就是"进首页焦点不出现、要按一下才亮"的根治。
        updateSelection();
        updateCardScales();

        // 系统焦点统一钉在根容器上：子 View 全部 focusable=false，
        // 方向键/OK 一律走 Activity.dispatchKeyEvent，不会有按钮抢键、也不会有焦点搜索。
        if (root != null && !root.hasFocus()) {
            root.requestFocus();
        }

        if (rowToScroll >= 0) {
            if (scrollRow) {
                ensureColVisible(rows[rowToScroll], col);
            }
            ensureRowVisible(rowToScroll);
        }
    }

    /** 把当前 zone 同步成控件选中态（selector 里的 state_selected 分支）。 */
    private void updateSelection() {
        setSel(searchBtn, zone == Z_SEARCH && searchIdx == 0);
        setSel(settingsBtn, zone == Z_SEARCH && searchIdx == 1);
        setSel(songInfo, zone == Z_PLAYER && playerIdx == 0);
        setSel(playBtn, zone == Z_PLAYER && playerIdx == 1);
        setSel(nextBtn, zone == Z_PLAYER && playerIdx == 2);
    }

    private void setSel(View v, boolean on) {
        if (v != null && v.isSelected() != on) {
            v.setSelected(on);
        }
    }

    @Override
    protected void onDestroy() {
        com.beibei.kgmusic.net.KwDirect.unregisterUiRefresh(coverRefresh);
        coverRefresh = null;
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 把当前 (行,列) 同步给所有卡片：只有它放大，其余立刻回到原尺寸。 */
    private void updateCardScales() {
        int fr = (zone >= Z_ROW_FIRST && zone <= Z_ROW_LAST) ? zone - Z_ROW_FIRST : -1;
        int fc = fr >= 0 ? colOf(fr) : -1;
        // 焦点行最后绘制：放大溢出本行的那部分不会被下一行盖掉
        if (rowsHost != null) {
            rowsHost.setFocusIndex(fr);
        }
        for (int r = 0; r < rows.length; r++) {
            TvRow row = rows[r];
            if (row == null) {
                continue;
            }
            for (int i = 0; i < row.views.size(); i++) {
                View v = row.views.get(i);
                if (v instanceof TvCardView) {
                    ((TvCardView) v).setCardFocused(r == fr && i == fc);
                }
            }
            // 同一排内：放大的那张也最后绘制，避免被右邻卡（未加载的浅色占位）压住
            if (row.cards instanceof TvRowsLayout) {
                ((TvRowsLayout) row.cards).setFocusIndex(r == fr ? fc : -1);
            }
        }
    }

    /** 换行后把整行滚进可视区（五行总高超过屏幕时才能全看得到）。 */
    private void ensureRowVisible(final int r) {
        if (flow == null || rows[r] == null) {
            return;
        }
        final View rowRoot = rows[r].root;
        flow.post(new Runnable() {
            @Override
            public void run() {
                int vh = flow.getHeight();
                if (vh <= 0 || rowRoot.getHeight() <= 0) {
                    return;
                }
                // tv_rows 上面还有一条随内容滚动的搜索条，计算可视区必须带上它的偏移
                int base = rowsHost != null ? rowsHost.getTop() : 0;
                int top = base + rowRoot.getTop() - dp(6);
                int bottom = base + rowRoot.getTop() + rowRoot.getHeight() + dp(6);
                int sy = flow.getScrollY();
                int target = sy;
                if (top < sy) {
                    target = top;
                } else if (bottom > sy + vh) {
                    target = bottom - vh;
                }
                if (target != sy) {
                    flow.smoothScrollTo(0, Math.max(0, target));
                }
            }
        });
    }

    /** 左右移动时把目标卡片滚进可视区（贴边滚动，不做居中，避免到第一张时来回跳）。 */
    private void ensureColVisible(final TvRow row, final int col) {
        row.scroll.post(new Runnable() {
            @Override
            public void run() {
                if (col < 0 || col >= row.views.size()) {
                    return;
                }
                View v = row.views.get(col);
                int sx = row.scroll.getScrollX();
                int vw = row.scroll.getWidth();
                if (vw <= 0) {
                    return;
                }
                // 卡片放大后左右各溢出约 8dp，留出余量再判断，放大态才不会被裁边
                int pad = dp(10);
                int left = v.getLeft() - pad;
                int right = v.getRight() + pad;
                int target = sx;
                if (left < sx) {
                    target = left;
                } else if (right > sx + vw) {
                    target = right - vw;
                }
                if (target != sx) {
                    row.scroll.smoothScrollTo(Math.max(0, target), 0);
                }
                // API<23 没有滚动回调：焦点移动滚动行后手动触发懒加载（幂等，
                // imageLoaded 标记去重；±1 卡余量吸收 smoothScroll 异步误差）。
                // 安卓 4 机顶盒原来只加载初始视窗约 12 张，滚出去的新卡片永不加载。
                loadVisibleImages(row);
            }
        });
    }

    private void activateFocused() {
        if (zone == Z_SEARCH) {
            if (searchIdx == 0) {
                startActivity(new Intent(this, SearchActivity.class));
            } else {
                startActivity(new Intent(this, SettingsActivity.class));
            }
            return;
        }
        if (zone == Z_PLAYER) {
            if (playerIdx == 0) {
                startActivity(new Intent(this, PlayerActivity.class));
            } else if (playerIdx == 1) {
                startService(new Intent(this, MusicService.class)
                        .setAction(MusicService.ACTION_PLAY_PAUSE));
            } else {
                startService(new Intent(this, MusicService.class)
                        .setAction(MusicService.ACTION_NEXT));
            }
            return;
        }
        int r = zone - Z_ROW_FIRST;
        int col = colOf(r);
        if (col >= 0 && col < rows[r].data.size()) {
            activateCard(rows[r].data.get(col));
        }
    }

    private void activateCard(TvCard card) {
        userNavigated = true;
        switch (card.kind) {
            case KIND_SONG:
                HistoryStore.add(this, card.song);
                // 每日推荐：整批进播放列表，从点击的这首开始播
                int idx = 0;
                if (recommendSongs != null && !recommendSongs.isEmpty()) {
                    for (int i = 0; i < recommendSongs.size(); i++) {
                        if (recommendSongs.get(i).hash.equals(card.song.hash)) {
                            idx = i;
                            break;
                        }
                    }
                }
                Intent i = new Intent(this, MusicService.class);
                i.setAction(MusicService.ACTION_PLAY);
                i.putExtra(MusicService.EXTRA_QUEUE, new ArrayList<Song>(recommendSongs));
                i.putExtra(MusicService.EXTRA_INDEX, idx);
                startService(i);
                startActivity(new Intent(this, PlayerActivity.class));
                break;
            case KIND_PLAYLIST:
                SongListActivity.startPlaylist(this, card.playlist);
                break;
            case KIND_RANK:
                openRank(card.rank);
                break;
            case KIND_FAVORITES:
                // 本机收藏：接上一直没入口的 FavStore 列表页
                SongListActivity.startFavorites(this);
                break;
            case KIND_LOGIN:
                startActivity(new Intent(this, LoginActivity.class));
                break;
            case KIND_SIGN:
                doKgSign();
                break;
            case KIND_SCENE:
                SongListActivity.startScene(this, card.sceneId, card.label);
                break;
            default:
                break;
        }
    }

    private void openRank(final KgApi.Rank rank) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Song> tracks = new KgApi().rankSongs(rank.rankId, 1, 100);
                    stampSource(tracks, Prefs.getMusicSource());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            SongListActivity.startTracks(TvHomeActivity.this, rank.name, tracks);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "榜单曲目失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(TvHomeActivity.this,
                                    e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    // ---------- 播放状态 + 歌词 ----------

    /** 本地进度循环（500ms）：读服务静态 positionMs，歌词卡滚动不再靠全局广播。
     *  广播只处理真状态变化，避免 2 次/秒隐式广播周期性压 system_server 挤卡桌面 IPC。 */
    private final Runnable posTicker = new Runnable() {
        @Override
        public void run() {
            if (MusicService.isPlaying) {
                long pos = Math.max(0L, MusicService.positionMs);
                lastPosition = pos;
                lyricText.setProgress(pos);
            }
            uiHandler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(stateReceiver, new IntentFilter(MusicService.STATE_CHANGED));
        uiHandler.removeCallbacks(posTicker);
        uiHandler.post(posTicker);
        Song s = MusicService.currentSong;
        if (s != null) {
            Intent i = new Intent();
            i.putExtra("playing", MusicService.isPlaying);
            i.putExtra("title", s.title);
            i.putExtra("artist", s.artist);
            i.putExtra("cover", s.coverUrl);
            i.putExtra("positionMs", MusicService.positionMs);
            updatePlayer(i);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        uiHandler.removeCallbacks(posTicker);
        unregisterReceiver(stateReceiver);
    }

    @Override
    protected void onResume() {
        super.onResume();
        String curSource = Prefs.getMusicSource();
        if (!curSource.equals(lastLoadedSource)) {
            lastLoadedSource = curSource;
            loadAllRows();
            Toast.makeText(this, "已切换到" + Prefs.getMusicSourceLabel(),
                    Toast.LENGTH_SHORT).show();
        } else {
            // 登录/设置页返回后刷新「我的歌单」这一行
            loadMyPlaylists();
        }
        applyFocus(false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // 复用实例（播放页 backToHome 带 CLEAR_TOP+SINGLE_TOP 拉起）：复位导航状态，
        // 焦点交给 onResume 的 applyFocus——滚动位置/图片/布局全部原样保留。
        userNavigated = false;
    }

    @Override
    public void onBackPressed() {
        // 双击返回：第一次提示，第二次按设置决定真退出（停播放+清栈）或最小化到后台
        long now = System.currentTimeMillis();
        if (now - lastBackAt > 2000L) {
            lastBackAt = now;
            Toast.makeText(this, Prefs.isExitOnDoubleBack()
                    ? "再按一次返回键，退出应用（停止播放）"
                    : "再按一次返回键，退到后台（继续播放）", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Prefs.isExitOnDoubleBack()) {
            // 真退出：先停服务（停播放/清悬浮歌词/落盘现场），再清掉整个任务栈
            stopService(new Intent(this, MusicService.class));
            finishAffinity();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        // 竖屏/横屏都留在本页（configChanges 已吃掉重建），不再跳回三 Tab 页
        super.onConfigurationChanged(newConfig);
        applyFocus(false);
    }

    /** 首页小播放器封面：加载并取色给小播放器歌词高亮（与播放页共用 accentColor）。 */
    private void loadPlayerCover(String coverUrl) {
        ImageLoader.get().load(coverUrl, 120, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(android.graphics.Bitmap bmp) {
                if (bmp == null) {
                    return;
                }
                cover.setImageBitmap(bmp);
                int accent = ImageLoader.extractAccentColor(bmp, MusicService.DEFAULT_ACCENT);
                MusicService.accentColor = accent;
                if (lyricText != null) {
                    lyricText.setAccentColor(accent);
                }
            }
        });
    }

    private void updatePlayer(Intent intent) {
        if (intent.hasExtra("error")) {
            return;
        }
        boolean playing = intent.getBooleanExtra("playing", false);
        String t = intent.getStringExtra("title");
        String artist = intent.getStringExtra("artist");
        String coverUrl = intent.getStringExtra("cover");
        long pos = intent.getLongExtra("positionMs", 0L);
        lastPosition = pos;

        if (TextUtils.isEmpty(t) && MusicService.currentSong == null) {
            titleText.setText("未在播放");
            artistText.setText("");
            lyricText.setLines(null);
            lyricText.setPlaceholder("♪ 暂无歌词");
            lyricText.setPlaying(false);
            playBtn.setImageResource(R.drawable.ic_play);
            return;
        }
        // 歌名缺失但服务里有当前歌（历史现场恢复的裸 Song）：按「正在播放」显示，
        // 不再误报「未在播放」
        if (TextUtils.isEmpty(t)) {
            t = "正在播放";
        }

        playBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        lyricText.setDurationMs(MusicService.durationMs);
        lyricText.setPlaying(playing);
        lyricText.setProgress(pos);
        titleText.setText(t);
        Song cur = MusicService.currentSong;
        String sub = TextUtils.isEmpty(artist) ? "" : artist;
        if (cur != null && !TextUtils.isEmpty(cur.albumName)) {
            sub = sub.isEmpty() ? cur.albumName : sub + " · " + cur.albumName;
        }
        artistText.setText(sub);

        if (!TextUtils.isEmpty(coverUrl)) {
            loadPlayerCover(coverUrl);
        } else if (cur != null && Song.SRC_KW.equals(cur.effectiveSource())) {
            // 列表封面按行懒加载：队列里的歌 coverUrl 可能为空，按 rid 现查兜底（仅酷我曲目有这接口）
            final String coverTag = cur.hash;
            com.beibei.kgmusic.net.KwDirect.resolveCover(cur, 120,
                    new com.beibei.kgmusic.net.KwDirect.CoverCb() {
                        @Override
                        public void onCover(String resolved) {
                            if (TextUtils.isEmpty(resolved)) {
                                return;
                            }
                            Song now = MusicService.currentSong;
                            if (now == null || coverTag.equals(now.hash)) {
                                loadPlayerCover(resolved);
                            }
                        }
                    });
        }
        if (lyricText != null) {
            lyricText.setAccentColor(MusicService.accentColor);
        }

        String key = t + "|" + (cur == null ? "" : cur.hash);
        if (!key.equals(lyricSongKey)) {
            lyricSongKey = key;
            lyricLines = null;
            lyricLinesApplied = false;
            lyricsText("♪ 歌词加载中…");
            loadLyric(t, cur);
        } else {
            updateLyricLine();
        }
    }

    private void lyricsText(String s) {
        if (lyricText != null) {
            if (!lyricLinesApplied) {
                lyricText.setPlaceholder(s);
            }
        }
    }

    private void loadLyric(final String title, final Song song) {
        if (song == null) {
            lyricsText("♪ 暂无歌词");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String songSrc = song.effectiveSource();
                    org.json.JSONArray cands = new KgApi(songSrc).searchLyric(
                            song.hash, song.title, song.durationMs / 1000L);
                    String content = "";
                    if (cands.length() > 0) {
                        org.json.JSONObject c = cands.optJSONObject(0);
                        org.json.JSONObject l = new KgApi(songSrc).lyric(
                                Json.str(c, "id"), Json.str(c, "accesskey"));
                        content = Json.str(l, "decodedContent");
                        if (TextUtils.isEmpty(content)) {
                            content = Json.str(l, "content");
                        }
                        if (TextUtils.isEmpty(content)) {
                            content = Json.str(l, "rawContent");
                        }
                    }
                    final List<LrcParser.Line> lines = LrcParser.parse(content);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            lyricLines = lines.isEmpty() ? null : lines;
                            updateLyricLine();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("TvHome", "歌词加载失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            lyricsText("♪ 暂无歌词");
                        }
                    });
                }
            }
        }).start();
    }

    private void updateLyricLine() {
        if (lyricText == null) {
            return;
        }
        if (lyricLines == null || lyricLines.isEmpty()) {
            lyricLinesApplied = false;
            lyricText.setLines(null);
            lyricText.setPlaceholder("♪ 暂无歌词");
            return;
        }
        if (!lyricLinesApplied) {
            lyricText.setLines(lyricLines);
            lyricLinesApplied = true;
        }
        lyricText.setProgress(lastPosition);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : v > max ? max : v;
    }
}
