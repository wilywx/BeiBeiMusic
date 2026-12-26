package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.FavPlaylistStore;
import com.beibei.kgmusic.data.FavStore;
import com.beibei.kgmusic.data.HistoryStore;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.KgClient;
import com.beibei.kgmusic.net.QishuiDirect;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.ui.adapters.SongAdapter;
import com.beibei.kgmusic.util.KLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌曲列表页：搜索结果 / 歌单 / 榜单 / 专辑 / 歌手 / 历史 / 收藏共用。
 * D-pad 上下浏览，焦点高亮由 item_song 的 selector 提供。
 */
public final class SongListActivity extends ScaledActivity {

    private ImageButton btnBack;
    private ImageButton btnFav;
    private ListView list;
    private TextView title;
    private ProgressBar progress;
    private TextView empty;
    private TextView footer;
    private List<Song> songs = new ArrayList<Song>();
    private SongAdapter adapter;
    private View searchTabs;
    private TextView tabAll;
    private TextView tabArtist;
    private TextView tabAlbum;
    private TextView tabPlaylist;
    private int searchTab;   // 0 单曲 / 1 歌手 / 2 专辑 / 3 歌单
    private boolean searchFocusPending = true;
    private static final int[] TAB_IDS = {R.id.tab_all, R.id.tab_artist, R.id.tab_album, R.id.tab_playlist};
    private List<KgApi.SearchHit> searchHits = new ArrayList<KgApi.SearchHit>();
    private SearchHitAdapter hitAdapter;
    private com.beibei.kgmusic.net.KwDirect.UiRefresh coverRefresh;
    private boolean loading;
    /** 搜索请求代次：切页签/切搜索源后旧线程的结果作废。 */
    private int searchGen;
    /** 歌单模式下的分页状态。 */
    private int page;
    private boolean hasMore;
    private boolean firstPageHasMore;
    private boolean loadingMore;

    private static final int PAGE_SIZE = 100;
    /** 汽水场景流每页固定 20（/feed/song-tab count 上限实测 20 稳定）。 */
    private static final int SCENE_PAGE_SIZE = 20;

    // 焦点沿用原版系统 ListView 规则，只用 nextFocus* 把新增页签/收藏按钮串进焦点链
    private boolean isSearchMode;
    private boolean isPlaylistMode;

    // 所有参数走 Intent extras + 实例字段：返回栈里的旧页面不会被后来页面的参数覆盖
    private static final String EX_MODE = "mode";
    private static final String EX_TITLE = "title";
    private static final String EX_KEYWORD = "keyword";
    private static final String EX_SUBKEYWORD = "subKeyword";
    private static final String EX_TRACKS = "tracks";
    private static final String EX_GCID = "gcid";
    private static final String EX_PLAYLIST = "playlist";
    private static final String EX_PARAM = "param";
    private static final String EX_PARAM_ID = "paramId";
    private static final String EX_TAB = "searchTab";
    /** 本页使用的音源（搜索结果页可在页面内临时切换；专辑/歌手页继承搜索时的来源）。 */
    private static final String EX_SOURCE = "src";
    /** 字符串形态的 param（网易云歌手/专辑 ID 可能超出 int 范围）。 */
    private static final String EX_PARAM_STR = "paramStr";

    private String mode = "";
    private String titleText = "";
    private String keyword = "";
    /** 歌手/专辑页的搜索名，与 paramId（数字 ID）配合精确过滤曲目。 */
    private String subKeyword = "";
    private List<Song> presetTracks = new ArrayList<Song>();
    private String gcid = "";
    private KgApi.Playlist playlist;
    private int param;
    private int paramId;
    private String paramStr = "";

    /** 搜索结果页当前搜索源（默认全局音源，可点「酷我/酷狗/汽水」chip 临时切换）。 */
    private String searchSource = "";
    /** 非搜索页（歌单/专辑/歌手/场景）拉数据用的音源。 */
    private String pageSource = "";
    private View searchSources;
    private TextView srcKw;
    private TextView srcKg;
    private TextView srcQs;
    private TextView srcWy;

    private static android.content.Intent buildIntent(Activity ctx, String m, String t, String kw,
                                                      String subKw, List<Song> tracks, String gid,
                                                      KgApi.Playlist pl, int p, int pid) {
        android.content.Intent i = new android.content.Intent(ctx, SongListActivity.class);
        i.putExtra(EX_MODE, m);
        i.putExtra(EX_TITLE, t);
        i.putExtra(EX_KEYWORD, kw);
        i.putExtra(EX_SUBKEYWORD, subKw);
        if (tracks != null) {
            i.putExtra(EX_TRACKS, (java.io.Serializable) new ArrayList<Song>(tracks));
        }
        i.putExtra(EX_GCID, gid);
        if (pl != null) {
            i.putExtra(EX_PLAYLIST, pl);
        }
        i.putExtra(EX_PARAM, p);
        i.putExtra(EX_PARAM_ID, pid);
        return i;
    }

    public static void start(Activity ctx, String title, String keywords) {
        ctx.startActivity(buildIntent(ctx, "list", title, keywords, null, null, null, null, 0, 0));
    }

    /** 搜索结果页：四页签，单曲 / 歌手 / 专辑 / 歌单各自独立。 */
    public static void startSearch(Activity ctx, String keywords) {
        startSearch(ctx, keywords, 0);
    }

    /** tab：0 单曲 / 1 歌手 / 2 专辑 / 3 歌单，用于从播放页点歌手/专辑直接落对应页签。 */
    public static void startSearch(Activity ctx, String keywords, int tab) {
        startSearch(ctx, keywords, tab, null);
    }

    /** 带搜索源：空则跟随设置里的当前音源。 */
    public static void startSearch(Activity ctx, String keywords, int tab, String source) {
        android.content.Intent i = buildIntent(ctx, "search", "搜索：" + keywords, keywords,
                null, null, null, null, 0, 0);
        i.putExtra(EX_TAB, tab);
        if (!TextUtils.isEmpty(source)) {
            i.putExtra(EX_SOURCE, source);
        }
        ctx.startActivity(i);
    }

    public static void startTracks(Activity ctx, String title, List<Song> tracks) {
        ctx.startActivity(buildIntent(ctx, "tracks", title, null, null, tracks, null, null, 0, 0));
    }

    /** 按歌单 gcid 打开：由本页自己分页拉取，失败可点击重试。 */
    public static void startPlaylist(Activity ctx, String title, String gid) {
        ctx.startActivity(buildIntent(ctx, "gcid", title, null, null, null, gid, null, 6, 0));
    }

    /** 带完整歌单快照打开：右上角收藏按钮直接落盘，不用再请求详情。 */
    public static void startPlaylist(Activity ctx, KgApi.Playlist p) {
        android.content.Intent i = buildIntent(ctx, "gcid", p == null ? "歌单" : p.name,
                null, null, null, p == null ? "" : p.gcid, p, 6, 0);
        if (p != null && !TextUtils.isEmpty(p.source)) {
            i.putExtra(EX_SOURCE, p.source);
        }
        ctx.startActivity(i);
    }

    /** 专辑曲目页：albumId 精确过滤，albumName 用于搜索命中。 */
    public static void startAlbum(Activity ctx, String albumId, String title, String albumName) {
        startAlbum(ctx, albumId, title, albumName, null);
    }

    /** 带音源（搜索结果里点进来的专辑按搜索源查，不能跟全局音源走）。 */
    public static void startAlbum(Activity ctx, String albumId, String title, String albumName,
                                  String source) {
        String sub = albumName == null || albumName.length() == 0 ? title : albumName;
        android.content.Intent i = buildIntent(ctx, "album", title, null, sub, null, null, null, 1,
                albumId == null ? 0 : safeId(albumId));
        if (!TextUtils.isEmpty(source)) {
            i.putExtra(EX_SOURCE, source);
        }
        if (albumId != null) {
            i.putExtra(EX_PARAM_STR, albumId);
        }
        ctx.startActivity(i);
    }

    /** 歌手曲目页：artistId 精确过滤，artistName 用于搜索命中。 */
    public static void startArtist(Activity ctx, String artistId, String title, String artistName) {
        startArtist(ctx, artistId, title, artistName, null);
    }

    /** 带音源（搜索结果里点进来的歌手按搜索源查）。 */
    public static void startArtist(Activity ctx, String artistId, String title, String artistName,
                                   String source) {
        String sub = artistName == null || artistName.length() == 0 ? title : artistName;
        android.content.Intent i = buildIntent(ctx, "artist", title, null, sub, null, null, null, 2,
                artistId == null ? 0 : safeId(artistId));
        if (!TextUtils.isEmpty(source)) {
            i.putExtra(EX_SOURCE, source);
        }
        if (artistId != null) {
            i.putExtra(EX_PARAM_STR, artistId);
        }
        ctx.startActivity(i);
    }

    /** 汽水场景模式内容流（/feed/song-tab 翻页，首次不带 played_media，之后带已播 id）。 */
    public static void startScene(Activity ctx, int sceneModeId, String title) {
        android.content.Intent i = buildIntent(ctx, "scene", title == null ? "场景模式" : title,
                null, null, null, null, null, sceneModeId, 0);
        i.putExtra(EX_SOURCE, Song.SRC_QISHUI);
        ctx.startActivity(i);
    }

    private static int safeId(String id) {
        try {
            return Integer.parseInt(id.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    public static void startHistory(Activity ctx) {
        ctx.startActivity(buildIntent(ctx, "history", "最近播放", null, null, null, null, null, 3, 0));
    }

    public static void startFavorites(Activity ctx) {
        ctx.startActivity(buildIntent(ctx, "favorites", "本机收藏", null, null, null, null, null, 4, 0));
    }

    /** 播放队列页（PlayerActivity 队列按钮）。 */
    public static void showQueue(Activity ctx, List<Song> queue, int currentIndex) {
        ctx.startActivity(buildIntent(ctx, "queue", "播放列表", null, null, queue,
                null, null, 5, currentIndex));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        android.content.Intent in = getIntent();
        mode = in.getStringExtra(EX_MODE);
        if (mode == null) mode = "";
        titleText = in.getStringExtra(EX_TITLE);
        keyword = in.getStringExtra(EX_KEYWORD);
        subKeyword = in.getStringExtra(EX_SUBKEYWORD);
        if (subKeyword == null) subKeyword = "";
        presetTracks = (ArrayList<Song>) in.getSerializableExtra(EX_TRACKS);
        if (presetTracks == null) presetTracks = new ArrayList<Song>();
        gcid = in.getStringExtra(EX_GCID);
        if (gcid == null) gcid = "";
        playlist = (KgApi.Playlist) in.getSerializableExtra(EX_PLAYLIST);
        param = in.getIntExtra(EX_PARAM, 0);
        paramId = in.getIntExtra(EX_PARAM_ID, 0);
        String ps = in.getStringExtra(EX_PARAM_STR);
        paramStr = ps == null ? "" : ps;
        // 本页音源：歌单/专辑/歌手/场景由跳转方指定（搜索结果里点进来的沿用搜索源），否则全局音源
        String initSrc = in.getStringExtra(EX_SOURCE);
        if (playlist != null) {
            initSrc = playlist.effectiveSource();
        }
        if (TextUtils.isEmpty(initSrc)) {
            initSrc = Prefs.getMusicSource();
        }
        searchSource = initSrc;
        pageSource = "scene".equals(mode) ? Song.SRC_QISHUI : initSrc;
        setContentView(R.layout.activity_song_list);
        btnBack = (ImageButton) findViewById(R.id.btn_back);
        btnFav = (ImageButton) findViewById(R.id.btn_fav);
        title = (TextView) findViewById(R.id.list_title);
        list = (ListView) findViewById(R.id.song_list);
        progress = (ProgressBar) findViewById(R.id.list_progress);
        empty = (TextView) findViewById(R.id.list_empty);
        title.setText(titleText);

        // 分页页脚：addFooterView 必须在 setAdapter 之前
        footer = new TextView(this);
        footer.setText("加载更多…");
        footer.setTextSize(12f);
        footer.setTextColor(getResources().getColor(R.color.text_dim));
        footer.setGravity(android.view.Gravity.CENTER);
        footer.setPadding(0, dp(12), 0, dp(12));
        footer.setVisibility(View.GONE);
        list.addFooterView(footer, null, false);

        searchTabs = findViewById(R.id.search_tabs);
        tabAll = (TextView) findViewById(R.id.tab_all);
        tabArtist = (TextView) findViewById(R.id.tab_artist);
        tabAlbum = (TextView) findViewById(R.id.tab_album);
        tabPlaylist = (TextView) findViewById(R.id.tab_playlist);
        searchSources = findViewById(R.id.search_sources);
        srcKw = (TextView) findViewById(R.id.src_kw);
        srcKg = (TextView) findViewById(R.id.src_kg);
        srcQs = (TextView) findViewById(R.id.src_qs);
        srcWy = (TextView) findViewById(R.id.src_wy);
        isSearchMode = "search".equals(mode);
        isPlaylistMode = "gcid".equals(mode);
        if (isSearchMode) {
            int initTab = in.getIntExtra(EX_TAB, 0);
            searchTab = initTab < 0 || initTab > 3 ? 0 : initTab;
            updateSearchSourceUi();
        }
        searchSources.setVisibility(isSearchMode ? View.VISIBLE : View.GONE);
        searchTabs.setVisibility(isSearchMode ? View.VISIBLE : View.GONE);
        btnFav.setVisibility(isPlaylistMode ? View.VISIBLE : View.GONE);
        // 只把新增控件接入原版焦点链，不改变列表自身的滚动/焦点规则
        updateFocusChain();
        if (isPlaylistMode) {
            refreshFavIcon();
            btnFav.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggleFavPlaylist();
                }
            });
        }
        if (isSearchMode) {
            updateTabVisuals();
            // 搜索源切换 chip：同一个词临时换源重搜（不写设置里的全局音源）
            srcKw.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchSearchSource(Song.SRC_KW);
                }
            });
            srcKg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchSearchSource(Song.SRC_KG);
                }
            });
            srcQs.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchSearchSource(Song.SRC_QISHUI);
                }
            });
            srcWy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchSearchSource(Song.SRC_NETEASE);
                }
            });
            tabAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(0);
                }
            });
            tabArtist.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(1);
                }
            });
            tabAlbum.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(2);
                }
            });
            tabPlaylist.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(3);
                }
            });
        }

        adapter = new SongAdapter(this, songs, new SongAdapter.OnSongClick() {
            @Override
            public void onSongClick(Song song, int position) {
                MainActivity.playQueue(SongListActivity.this, songs, position);
            }
        });
        if (isSearchMode) {
            hitAdapter = new SearchHitAdapter();
            list.setAdapter(hitAdapter);
        } else {
            list.setAdapter(adapter);
        }
        // 本地直连模式封面异步补齐，补完后刷新列表
        coverRefresh = new com.beibei.kgmusic.net.KwDirect.UiRefresh() {
            @Override
            public void onCoversReady() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!SongListActivity.this.isFinishing()) {
                            if (hitAdapter != null) hitAdapter.notifyDataSetChanged();
                            if (adapter != null) adapter.notifyDataSetChanged();
                        }
                    }
                });
            }
        };
        com.beibei.kgmusic.net.KwDirect.registerUiRefresh(coverRefresh);
        ((ImageButton) findViewById(R.id.btn_back)).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        finish();
                    }
                });
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if ("search".equals(mode)) {
                    if (position >= 0 && position < searchHits.size()) {
                        activateHit(searchHits.get(position));
                    }
                } else {
                    MainActivity.playQueue(SongListActivity.this, songs, position);
                }
            }
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView v, int state) {
            }

            @Override
            public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 2) {
                    loadMore();
                }
            }
        });

        load();
    }

    /** 只把新增页签/收藏按钮/搜索源 chip 接进原版焦点链，列表上下滚动完全交给系统 ListView。 */
    private void updateFocusChain() {
        if (isSearchMode) {
            int chip = activeChipId();
            btnBack.setNextFocusRightId(chip);
            btnBack.setNextFocusDownId(chip);
            tabAll.setNextFocusUpId(chip);
            tabArtist.setNextFocusUpId(chip);
            tabAlbum.setNextFocusUpId(chip);
            tabPlaylist.setNextFocusUpId(chip);
            list.setNextFocusUpId(TAB_IDS[searchTab]);
        } else {
            btnBack.setNextFocusRightId(isPlaylistMode ? R.id.btn_fav : View.NO_ID);
            btnBack.setNextFocusDownId(R.id.song_list);
            list.setNextFocusUpId(R.id.btn_back);
        }
    }

    private int activeChipId() {
        if (Song.SRC_NETEASE.equals(searchSource)) {
            return R.id.src_wy;
        }
        if (Song.SRC_QISHUI.equals(searchSource)) {
            return R.id.src_qs;
        }
        if (Song.SRC_KG.equals(searchSource)) {
            return R.id.src_kg;
        }
        return R.id.src_kw;
    }

    /** 搜索源决定页签可用性（汽水只有单曲）与 chip 高亮。 */
    private void updateSearchSourceUi() {
        boolean qs = Song.SRC_QISHUI.equals(searchSource);
        if (qs && searchTab != 0) {
            searchTab = 0;
        }
        tabArtist.setVisibility(qs ? View.GONE : View.VISIBLE);
        tabAlbum.setVisibility(qs ? View.GONE : View.VISIBLE);
        tabPlaylist.setVisibility(qs ? View.GONE : View.VISIBLE);
        if (srcKw != null) {
            int main = getResources().getColor(R.color.text_main);
            int sub = getResources().getColor(R.color.text_sub);
            boolean kw = Song.SRC_KW.equals(searchSource);
            boolean kg = Song.SRC_KG.equals(searchSource);
            boolean wy = Song.SRC_NETEASE.equals(searchSource);
            srcKw.setActivated(kw);
            srcKg.setActivated(kg);
            srcQs.setActivated(qs);
            if (srcWy != null) {
                srcWy.setActivated(wy);
                srcWy.setTextColor(wy ? main : sub);
            }
            srcKw.setTextColor(kw ? main : sub);
            srcKg.setTextColor(kg ? main : sub);
            srcQs.setTextColor(qs ? main : sub);
        }
    }

    /** 切换搜索源并用同一个关键词重搜。 */
    private void switchSearchSource(String src) {
        if (TextUtils.isEmpty(src) || src.equals(searchSource)) {
            return;
        }
        if (Song.SRC_KG.equals(src) && !Prefs.isLoggedIn()) {
            Toast.makeText(this, "酷狗未登录：请先在设置里登录酷狗账号", Toast.LENGTH_SHORT).show();
            return;
        }
        searchSource = src;
        if (Song.SRC_QISHUI.equals(src)) {
            // 汽水没有歌手/专辑/歌单页签，只能单曲
            searchTab = 0;
        }
        updateSearchSourceUi();
        updateTabVisuals();
        updateFocusChain();
        title.setText("搜索：" + keyword);
        load();
    }

    /** 歌单收藏状态同步到右上角图标。 */
    private void refreshFavIcon() {
        if (btnFav == null) {
            return;
        }
        boolean fav = FavPlaylistStore.isFav(this, gcid);
        btnFav.setImageResource(fav ? R.drawable.ic_fav_on : R.drawable.ic_fav);
    }

    private void toggleFavPlaylist() {
        KgApi.Playlist p = playlist;
        if (p == null) {
            p = new KgApi.Playlist();
            p.gcid = gcid;
            p.name = titleText == null ? "歌单" : titleText;
        }
        if (TextUtils.isEmpty(p.source)) {
            p.source = pageSource; // 记下来源音源，切到别的音源后仍能打开
        }
        boolean nowFav = FavPlaylistStore.toggle(this, p);
        refreshFavIcon();
        Toast.makeText(this, nowFav ? "已收藏到本机歌单" : "已取消收藏", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        // 页面销毁后注销封面回调，避免后台封面线程回调已销毁的 Activity
        com.beibei.kgmusic.net.KwDirect.unregisterUiRefresh(coverRefresh);
        coverRefresh = null;
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void switchTab(int tab) {
        if (tab != searchTab) {
            searchTab = tab;
            updateTabVisuals();
            updateFocusChain();
            load();
        }
    }

    /** state_activated=当前页签，state_focused=遥控器焦点（系统焦点）。 */
    private void updateTabVisuals() {
        tabAll.setActivated(searchTab == 0);
        tabArtist.setActivated(searchTab == 1);
        tabAlbum.setActivated(searchTab == 2);
        tabPlaylist.setActivated(searchTab == 3);
        int main = getResources().getColor(R.color.text_main);
        int sub = getResources().getColor(R.color.text_sub);
        tabAll.setTextColor(searchTab == 0 ? main : sub);
        tabArtist.setTextColor(searchTab == 1 ? main : sub);
        tabAlbum.setTextColor(searchTab == 2 ? main : sub);
        tabPlaylist.setTextColor(searchTab == 3 ? main : sub);
    }

    private void load() {
        if ("search".equals(mode)) {
            loadSearch();
            return;
        }
        if (loading) {
            return;
        }
        loading = true;
        hasMore = false;
        page = 0;
        if (songs.isEmpty()) {
            progress.setVisibility(View.VISIBLE);
        }
        empty.setVisibility(View.GONE);
        empty.setOnClickListener(null);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Song> result = fetch(1);
                    stampSongs(result, sourceForMode());
                    final boolean more = firstPageHasMore;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            songs.clear();
                            songs.addAll(result);
                            adapter.notifyDataSetChanged();
                            progress.setVisibility(View.GONE);
                            footer.setVisibility(View.GONE);
                            page = 1;
                            hasMore = isPagedMode() && more;
                            if (songs.isEmpty()) {
                                showEmpty(false);
                            } else {
                                // 播放列表模式：定位到正在播放的那首，遥控焦点也给到它；
                                // 其他列表：选中首项，方向键可直接上下选歌
                                if ("queue".equals(mode)
                                        && paramId >= 0
                                        && paramId < songs.size()) {
                                    list.setSelection(paramId);
                                } else {
                                    list.setSelection(0);
                                }
                                list.requestFocus();
                            }
                            KLog.d("SongList", mode + " 加载 " + songs.size() + " 首");
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("SongList", "加载失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            progress.setVisibility(View.GONE);
                            if (songs.isEmpty()) {
                                showEmpty(true);
                            } else {
                                Toast.makeText(SongListActivity.this,
                                        e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } finally {
                    loading = false;
                }
            }
        }).start();
    }

    /** 空态：error=true 时是「加载失败，点击重试」，否则是真的没有内容。 */
    private void showEmpty(boolean error) {
        // 列表已有数据时绝不叠空态，避免串页加载把「暂无内容」盖在结果上
        if (isSearchMode ? !searchHits.isEmpty() : !songs.isEmpty()) {
            empty.setVisibility(View.GONE);
            return;
        }
        empty.setVisibility(View.VISIBLE);
        if (error) {
            empty.setText("加载失败，点击重试");
            empty.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    empty.setVisibility(View.GONE);
                    load();
                }
            });
        } else {
            empty.setText("暂无内容");
            empty.setOnClickListener(null);
        }
    }

    /** 搜索结果按当前页签重新拉取；四个页签共用同一 ListView / 适配器。 */
    private void loadSearch() {
        // 每次搜索带代次：切页签/切搜索源后旧请求的结果直接丢弃，不会把旧源结果写回来
        final int tab = searchTab;
        final String src = searchSource;
        final int gen = ++searchGen;
        progress.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        empty.setOnClickListener(null);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<KgApi.SearchHit> result = fetchHits(tab, src);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || gen != searchGen) {
                                return;
                            }
                            searchHits = result;
                            hitAdapter.notifyDataSetChanged();
                            progress.setVisibility(View.GONE);
                            footer.setVisibility(View.GONE);
                            if (searchHits.isEmpty()) {
                                showEmpty(false);
                            } else {
                                list.setSelection(0);
                                if (searchFocusPending) {
                                    searchFocusPending = false;
                                    list.requestFocus();
                                }
                            }
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("SongList", "搜索失败 " + e);
                    final String errMsg = e.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || gen != searchGen) {
                                return;
                            }
                            progress.setVisibility(View.GONE);
                            if (!TextUtils.isEmpty(errMsg)) {
                                Toast.makeText(SongListActivity.this, errMsg,
                                        Toast.LENGTH_SHORT).show();
                            }
                            showEmpty(true);
                        }
                    });
                }
            }
        }).start();
    }

    private List<KgApi.SearchHit> fetchHits(final int tab, final String searchSource)
            throws Exception {
        // 按搜索结果页当前选中的搜索源查（可能临时切到别的源，不一定等于设置里的全局音源）
        KgApi api = new KgApi(searchSource);
        String kw = keyword;
        if (tab == 0) {
            List<Song> songs = api.search(kw, 1, 30, "song");
            stampSongs(songs, searchSource);
            List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
            for (Song s : songs) {
                KgApi.SearchHit h = new KgApi.SearchHit();
                h.kind = KgApi.SearchHit.KIND_SONG;
                h.title = s.title;
                h.subtitle = s.preview ? (s.artist + " · 试听") : s.artist;
                h.coverUrl = s.coverUrl;
                h.song = s;
                out.add(h);
            }
            return out;
        }
        if (tab == 1) {
            return api.searchArtists(kw, 1, 30);
        }
        if (tab == 2) {
            return api.searchAlbums(kw, 1, 30);
        }
        List<KgApi.Playlist> list = api.searchPlaylists(kw, 1, 30);
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        for (KgApi.Playlist p : list) {
            if (p != null && TextUtils.isEmpty(p.source)) {
                p.source = searchSource;
            }
            KgApi.SearchHit h = new KgApi.SearchHit();
            h.kind = KgApi.SearchHit.KIND_PLAYLIST;
            h.title = p.name;
            h.subtitle = "歌单 · " + p.trackCount + " 首" + (p.nickname.length() > 0 ? " · " + p.nickname : "");
            h.badge = "歌单";
            h.coverUrl = p.coverUrl;
            h.playlist = p;
            out.add(h);
        }
        return out;
    }

    private void activateHit(KgApi.SearchHit h) {
        if (h == null) {
            return;
        }
        if (h.kind == KgApi.SearchHit.KIND_SONG && h.song != null) {
            List<Song> queue = new ArrayList<Song>();
            int idx = 0;
            boolean found = false;
            for (KgApi.SearchHit item : searchHits) {
                if (item.kind == KgApi.SearchHit.KIND_SONG && item.song != null) {
                    if (item == h || (!found && item.song.hash.equals(h.song.hash))) {
                        idx = queue.size();
                        found = true;
                    }
                    queue.add(item.song);
                }
            }
            MainActivity.playQueue(SongListActivity.this, queue, idx);
        } else if (h.kind == KgApi.SearchHit.KIND_ARTIST) {
            startArtist(SongListActivity.this, h.id, h.title, h.title, searchSource);
        } else if (h.kind == KgApi.SearchHit.KIND_ALBUM) {
            // 专辑名用于 ft=music 搜索命中，再用 albumid 精确过滤；不要传歌手名
            startAlbum(SongListActivity.this, h.id, h.title, h.title, searchSource);
        } else if (h.kind == KgApi.SearchHit.KIND_PLAYLIST && h.playlist != null) {
            startPlaylist(SongListActivity.this, h.playlist);
        } else if (h.query.length() > 0) {
            startSearch(SongListActivity.this, h.query);
        }
    }

    /** 统一搜索结果行：单曲 / 歌手 / 专辑 / 歌单共用 item_song 布局。 */
    private final class SearchHitAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return searchHits.size();
        }

        @Override
        public KgApi.SearchHit getItem(int position) {
            return searchHits.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder h;
            if (convertView == null) {
                convertView = LayoutInflater.from(SongListActivity.this)
                        .inflate(R.layout.item_song, parent, false);
                h = new ViewHolder();
                h.cover = (ImageView) convertView.findViewById(R.id.song_cover);
                h.title = (TextView) convertView.findViewById(R.id.song_title);
                h.artist = (TextView) convertView.findViewById(R.id.song_artist);
                h.duration = (TextView) convertView.findViewById(R.id.song_duration);
                convertView.setTag(h);
            } else {
                h = (ViewHolder) convertView.getTag();
            }
            final KgApi.SearchHit item = searchHits.get(position);
            h.title.setText(item.title);
            h.artist.setText(item.subtitle);
            h.duration.setText(item.badge.length() > 0
                    ? item.badge : (item.song == null ? "" : item.song.durationText()));
            // 封面同样按行懒加载：单曲走 Song 的 rid 懒查；歌手/专辑/歌单直接用接口给的封面 URL
            if (item.song != null) {
                com.beibei.kgmusic.ui.adapters.SongAdapter.bindCover(h.cover, item.song);
            } else {
                String url = item.coverUrl == null ? "" : item.coverUrl;
                com.beibei.kgmusic.ui.adapters.SongAdapter.bindCoverUrl(
                        h.cover, "hit:" + position + "|" + url, url);
            }
            return convertView;
        }
    }

    private static final class ViewHolder {
        ImageView cover;
        TextView title;
        TextView artist;
        TextView duration;
    }

    private void loadMore() {
        if (!isPagedMode() || loadingMore || loading || !hasMore) {
            return;
        }
        loadingMore = true;
        footer.setText("加载更多…");
        footer.setOnClickListener(null);
        footer.setVisibility(View.VISIBLE);
        final int next = page + 1;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Song> more;
                    final int total;
                    final boolean nextHasMore;
                    if ("scene".equals(mode)) {
                        List<String> played = new ArrayList<String>();
                        for (Song s : songs) {
                            if (s != null && s.hash != null && s.hash.length() > 0) {
                                played.add(s.hash);
                            }
                        }
                        QishuiDirect.FeedPage fp = new QishuiDirect().feedScene(
                                param, played, false, SCENE_PAGE_SIZE);
                        more = new ArrayList<Song>();
                        if (fp != null && fp.items != null) {
                            for (QishuiDirect.Item it : fp.items) {
                                if (it != null && it.song != null) {
                                    more.add(it.song);
                                }
                            }
                        }
                        total = songs.size() + more.size();
                        nextHasMore = fp != null && fp.hasMore && !more.isEmpty() && next < 10;
                    } else if ("artist".equals(mode)) {
                        String aid = Song.SRC_NETEASE.equals(pageSource) && !TextUtils.isEmpty(paramStr)
                                ? paramStr : String.valueOf(paramId);
                        more = new KgApi(pageSource).artistAudios(aid,
                                subKeyword, next, PAGE_SIZE, 1);
                        total = songs.size() + more.size();
                        nextHasMore = more.size() >= 20 && next < 10;
                    } else {
                        KgApi.TrackPage tp = new KgApi(pageSource).playlistTracksPage(
                                gcid, next, PAGE_SIZE);
                        more = tp.songs;
                        total = tp.total;
                        nextHasMore = tp.hasMore;
                    }
                    stampSongs(more, sourceForMode());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            songs.addAll(more);
                            adapter.notifyDataSetChanged();
                            page = next;
                            KLog.d("SongList", "翻页到第 " + next + " 页，累计 " + songs.size()
                                    + " 首 / 总数 " + total);
                            if (!nextHasMore) {
                                hasMore = false;
                                footer.setVisibility(View.GONE);
                            }
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("SongList", "翻页失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            hasMore = true;
                            footer.setText("加载失败，点击重试");
                            footer.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    loadMore();
                                }
                            });
                        }
                    });
                } finally {
                    loadingMore = false;
                }
            }
        }).start();
    }

    private boolean isPagedMode() {
        return "gcid".equals(mode) || "artist".equals(mode) || "scene".equals(mode);
    }

    /** 非搜索页的数据源；搜索页按 searchSource（可临时切换）。 */
    private String sourceForMode() {
        if ("scene".equals(mode)) {
            return Song.SRC_QISHUI;
        }
        if ("gcid".equals(mode) || "album".equals(mode) || "artist".equals(mode)
                || "list".equals(mode)) {
            return pageSource;
        }
        return "";
    }

    /** 给没标来源的歌打上来源音源（播放/歌词按歌曲自身来源路由）。 */
    private static void stampSongs(List<Song> list, String src) {
        if (list == null || TextUtils.isEmpty(src)) {
            return;
        }
        for (Song s : list) {
            if (s != null && TextUtils.isEmpty(s.source)) {
                s.source = src;
            }
        }
    }

    private List<Song> fetch(int p) throws Exception {
        if ("gcid".equals(mode)) {
            KgApi.TrackPage tp = new KgApi(pageSource).playlistTracksPage(gcid, p, PAGE_SIZE);
            firstPageHasMore = tp.hasMore;
            return tp.songs;
        }
        if ("scene".equals(mode)) {
            QishuiDirect.FeedPage fp = new QishuiDirect().feedScene(
                    param, null, true, SCENE_PAGE_SIZE);
            List<Song> out = new ArrayList<Song>();
            if (fp != null && fp.items != null) {
                for (QishuiDirect.Item it : fp.items) {
                    if (it != null && it.song != null) {
                        out.add(it.song);
                    }
                }
            }
            firstPageHasMore = fp != null && fp.hasMore && !out.isEmpty();
            return out;
        }
        if ("list".equals(mode)) {
            return new KgApi(pageSource).search(keyword, 1, 40, "song");
        }
        if ("tracks".equals(mode)) {
            return presetTracks;
        }
        if ("album".equals(mode)) {
            firstPageHasMore = false;
            String aid = Song.SRC_NETEASE.equals(pageSource) && !TextUtils.isEmpty(paramStr)
                    ? paramStr : String.valueOf(paramId);
            return new KgApi(pageSource).albumSongs(aid, subKeyword, 1, 100);
        }
        if ("artist".equals(mode)) {
            String aid = Song.SRC_NETEASE.equals(pageSource) && !TextUtils.isEmpty(paramStr)
                    ? paramStr : String.valueOf(paramId);
            List<Song> list = new KgApi(pageSource).artistAudios(aid,
                    subKeyword, 1, PAGE_SIZE, 1);
            // 网易云歌手只取热门 50 首不分页
            firstPageHasMore = !Song.SRC_NETEASE.equals(pageSource) && list.size() >= 20;
            return list;
        }
        if ("history".equals(mode)) {
            return HistoryStore.load(SongListActivity.this);
        }
        if ("favorites".equals(mode)) {
            return FavStore.favSongs(SongListActivity.this);
        }
        if ("queue".equals(mode)) {
            return presetTracks;
        }
        return new ArrayList<Song>();
    }

}
