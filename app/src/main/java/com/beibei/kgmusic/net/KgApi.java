package com.beibei.kgmusic.net;

import android.text.TextUtils;

import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 全部业务接口（KW + KG 二合一统一路由）：
 * - 全部音源纯本地直连（无远程 PHP / 无第三方代理）：
 *   KW=KwDirect、KG=KgDirect、汽水=QishuiDirect、网易云=WyDirect
 * - 登录 / 自动签到 / VIP 详情接口固定走 KG 直连
 */
public final class KgApi {

    /**
     * 显式音源覆盖：null = 跟随设置里的当前音源（默认）。
     * 传具体音源时所有分支判断按它走，用于「按 song.source 取流/歌词」与「搜索页临时切源」。
     */
    private final String sourceOverride;

    public KgApi() {
        this(null);
    }

    public KgApi(String source) {
        sourceOverride = TextUtils.isEmpty(source) ? null : source;
    }

    private String src() {
        return sourceOverride != null ? sourceOverride : Prefs.getMusicSource();
    }

    private boolean isKg() {
        return Song.SRC_KG.equals(src());
    }

    private boolean isQishui() {
        return Song.SRC_QISHUI.equals(src());
    }

    private boolean isNetease() {
        return Song.SRC_NETEASE.equals(src());
    }

    private boolean isKw() {
        return Song.SRC_KW.equals(src());
    }

    // ================= KG 直连（KgDirect）路由 =================

    private static final KgDirect DIRECT = new KgDirect();
    private static final QishuiDirect QISHUI = new QishuiDirect();
    private static final WyDirect WY = new WyDirect();
    private static volatile boolean sDirectInited;

    /** 汽水匿名源热搜兜底词（汽水无热词接口，给搜索页一组固定可点词）。 */
    private static final String[][] QISHUI_HOT = {
            {"周杰伦", "热门"}, {"林俊杰", "热门"}, {"陈奕迅", "热门"}, {"邓紫棋", "热门"},
            {"薛之谦", "热门"}, {"许嵩", "热门"}, {"毛不易", "热门"}, {"张杰", "热门"},
            {"刘德华", "热门"}, {"张学友", "热门"}
    };

    /** 每次直连调用前把 Prefs 的登录态同步进 KgDirect；首次挂上落盘回调。 */
    private static void syncDirect() {
        if (!sDirectInited) {
            synchronized (KgApi.class) {
                if (!sDirectInited) {
                    KgDirect.setCredentialSink(new KgDirect.CredentialSink() {
                        public void onCredentialUpdated(String token, String t1, String userId) {
                            Prefs.setToken(token);
                            Prefs.setT1(t1);
                            Prefs.setUserId(userId);
                        }
                    });
                    sDirectInited = true;
                }
            }
        }
        KgDirect.setCredential(Prefs.getToken(), Prefs.getT1(), Prefs.getUserId());
    }

    private static KgClient.KgException err(Throwable e) {
        return new KgClient.KgException(e == null ? "网络错误" : e.getMessage(), true);
    }

    // ================= KG 登录 =================

    public JSONObject qrKey() throws KgClient.KgException {
        syncDirect();
        return DIRECT.qrKey();
    }

    public JSONObject qrCheck(String key) throws KgClient.KgException {
        syncDirect();
        return DIRECT.qrCheck(key);
    }

    public JSONObject captchaSent(String mobile) throws KgClient.KgException {
        syncDirect();
        return DIRECT.captchaSent(mobile);
    }

    public JSONObject loginCellphone(String mobile, String code, String userId)
            throws KgClient.KgException {
        syncDirect();
        return DIRECT.loginCellphone(mobile, code, userId);
    }

    public JSONObject loginToken(String token, String userId) throws KgClient.KgException {
        syncDirect();
        return DIRECT.loginToken(token, userId);
    }

    /** 登录响应落盘（含 sessionId/t1/token/userid/昵称），由调用方执行。 */
    public static boolean looksLoggedIn(JSONObject resp) {
        return resp != null && !TextUtils.isEmpty(Json.str(resp, "token"));
    }

    // ================= KG 签到 / 时长上报 =================

    public JSONObject signIn() throws KgClient.KgException {
        syncDirect();
        return DIRECT.signIn();
    }

    public JSONObject signUpgrade() throws KgClient.KgException {
        syncDirect();
        return DIRECT.signUpgrade();
    }

    public void reportListenTime() throws KgClient.KgException {
        syncDirect();
        DIRECT.reportListenTime();
    }

    // ================= 内容（按音源路由） =================

    public List<Song> recommendSongs() throws KgClient.KgException {
        if (isNetease()) {
            if (WyDirect.isLoggedIn()) {
                return WY.dailyRecommendSongs();
            }
            // 未登录：每日推荐需要 cookie，先用「推荐新歌」兜底，首页第一行不至于是空的
            return WY.newsongs(24);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.recommendSongs();
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            // 飙升榜前 150 按日期种子洗牌取 20，同一天固定
            List<Song> out = KwDirect.dailyRecommend();
            // 首页卡片一次性展示 20 首，才走小批量预取；列表页一律按行懒加载
            KwDirect.prefetchCovers(out);
            return out;
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Song> search(String keywords, int page, int pagesize, String type)
            throws KgClient.KgException {
        if (isNetease()) {
            if ("playlist".equals(type)) {
                return new ArrayList<Song>();
            }
            return WY.searchSongs(keywords, pagesize > 50 ? 50 : pagesize);
        }
        if (isQishui()) {
            if ("playlist".equals(type)) {
                return new ArrayList<Song>();
            }
            return QISHUI.search(keywords, page, pagesize);
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.search(keywords, page, pagesize, type);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            if ("playlist".equals(type)) {
                return new ArrayList<Song>();
            }
            return KwDirect.searchSongs(keywords, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<String[]> searchHot() throws KgClient.KgException {
        if (isNetease()) {
            try {
                List<String[]> hot = WY.searchHot();
                if (hot != null && !hot.isEmpty()) {
                    return hot;
                }
            } catch (Exception e) {
                KLog.w("KgApi", "网易云热搜失败，用兜底词: " + e.getMessage());
            }
            List<String[]> out = new ArrayList<String[]>();
            for (String[] w : QISHUI_HOT) {
                out.add(new String[] { w[0], w[1] });
            }
            return out;
        }
        if (isQishui()) {
            List<String[]> out = new ArrayList<String[]>();
            for (String[] w : QISHUI_HOT) {
                out.add(new String[] { w[0], w[1] });
            }
            return out;
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.searchHot();
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        List<String[]> out = new ArrayList<String[]>();
        try {
            List<String> words = KwDirect.hotWords();
            for (String w : words) {
                out.add(new String[] { w, "" });
            }
        } catch (Exception e) {
        }
        if (out.isEmpty()) {
            out.add(new String[] { "周杰伦", "热门" });
            out.add(new String[] { "邓紫棋", "热门" });
            out.add(new String[] { "陈奕迅", "热门" });
            out.add(new String[] { "周深", "热门" });
        }
        return out;
    }

    /** 单曲 / 歌手合并搜索（KW 本地直连两路并发；其它音源仅单曲）。 */
    public List<SearchHit> searchMerged(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        try {
            if (isKg() || isQishui() || isNetease()) {
                List<Song> songs = search(keywords, page, pagesize, "song");
                List<SearchHit> out = new ArrayList<SearchHit>();
                for (Song s : songs) {
                    SearchHit h = new SearchHit();
                    h.kind = SearchHit.KIND_SONG;
                    h.title = s.title;
                    h.subtitle = s.artist;
                    h.coverUrl = s.coverUrl;
                    h.song = s;
                    out.add(h);
                }
                return out;
            }
            return KwDirect.searchMerged(keywords, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    /** 歌手搜索：独立页签，点开看歌手曲目。 */
    public List<SearchHit> searchArtists(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        try {
            if (isNetease()) {
                List<SearchHit> out = new ArrayList<SearchHit>();
                for (WyDirect.HitLite a : WY.searchArtists(keywords, pagesize > 0 ? Math.min(pagesize, 30) : 30)) {
                    SearchHit h = new SearchHit();
                    h.kind = SearchHit.KIND_ARTIST;
                    h.id = a.id;
                    h.title = a.name;
                    h.subtitle = a.subtitle;
                    h.badge = "歌手";
                    h.coverUrl = a.coverUrl;
                    out.add(h);
                }
                return out;
            }
            if (isQishui()) {
                return new ArrayList<SearchHit>();
            }
            if (isKg()) {
                syncDirect();
                return DIRECT.searchArtists(keywords, page, pagesize);
            }
            return KwDirect.searchArtists(keywords, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    /** 专辑搜索：独立页签，点开看专辑曲目。 */
    public List<SearchHit> searchAlbums(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        try {
            if (isNetease()) {
                List<SearchHit> out = new ArrayList<SearchHit>();
                for (WyDirect.HitLite a : WY.searchAlbums(keywords, pagesize > 0 ? Math.min(pagesize, 30) : 30)) {
                    SearchHit h = new SearchHit();
                    h.kind = SearchHit.KIND_ALBUM;
                    h.id = a.id;
                    h.title = a.name;
                    h.subtitle = a.subtitle;
                    h.artist = a.subtitle;
                    h.badge = "专辑";
                    h.coverUrl = a.coverUrl;
                    out.add(h);
                }
                return out;
            }
            if (isQishui()) {
                return new ArrayList<SearchHit>();
            }
            if (isKg()) {
                syncDirect();
                return DIRECT.searchAlbums(keywords, page, pagesize);
            }
            return KwDirect.searchAlbums(keywords, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    /** 歌单搜索：与单曲/歌手/专辑分开，独立页签。 */
    public List<Playlist> searchPlaylists(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        if (isNetease()) {
            List<Playlist> out = new ArrayList<Playlist>();
            for (WyDirect.PlaylistLite pl : WY.searchPlaylists(keywords,
                    pagesize > 0 ? Math.min(pagesize, 30) : 30)) {
                out.add(toPlaylist(pl));
            }
            return out;
        }
        if (isQishui()) {
            return new ArrayList<Playlist>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.searchPlaylists(keywords, page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        if (isKg()) {
            return new ArrayList<Playlist>();
        }
        try {
            return KwDirect.searchPlaylists(keywords, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Playlist> topPlaylists(int page, int pagesize) throws KgClient.KgException {
        if (isNetease()) {
            return recommendPlaylists();
        }
        if (isQishui()) {
            return new ArrayList<Playlist>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.topPlaylists(page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            return KwDirect.searchPlaylists("热门", page, Math.min(pagesize, 30));
        } catch (Exception e) {
            throw err(e);
        }
    }

    /** 推荐歌单（KW 本地直连用实时热搜词搜歌单；KG 走 topPlaylists）。 */
    public List<Playlist> recommendPlaylists() throws KgClient.KgException {
        if (isNetease()) {
            List<Playlist> out = new ArrayList<Playlist>();
            for (WyDirect.PlaylistLite pl : WY.personalizedPlaylists(30)) {
                out.add(toPlaylist(pl));
            }
            return out;
        }
        if (isQishui()) {
            return new ArrayList<Playlist>();
        }
        if (isKg()) {
            return topPlaylists(1, 30);
        }
        try {
            return KwDirect.recommendPlaylists();
        } catch (Exception e) {
            throw err(e);
        }
    }

    /** VIP 歌单（KW 本地直连走 carSongList；KG 走 topPlaylists）。 */
    public List<Playlist> vipPlaylists(int page, int pagesize) throws KgClient.KgException {
        if (isNetease()) {
            List<Playlist> out = new ArrayList<Playlist>();
            for (WyDirect.PlaylistLite pl : WY.highQualityPlaylists(
                    pagesize > 0 ? Math.min(pagesize, 50) : 24)) {
                out.add(toPlaylist(pl));
            }
            return out;
        }
        if (isQishui()) {
            return new ArrayList<Playlist>();
        }
        if (isKg()) {
            return topPlaylists(page, pagesize);
        }
        try {
            return KwDirect.vipPlaylists(page, Math.min(pagesize, 30));
        } catch (Exception e) {
            throw err(e);
        }
    }

    public JSONObject playlistDetail(String gcid) throws KgClient.KgException {
        if (isNetease()) {
            // 网易云列表页直接走 playlistTracksPage，不需要独立详情
            return new JSONObject();
        }
        if (isQishui()) {
            return new JSONObject();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.playlistDetail(gcid);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            JSONObject root = KwDirect.playlist(gcid, 1, 1);
            JSONObject info = new JSONObject();
            info.put("name", root.optString("title", ""));
            info.put("count", root.optInt("total", 0));
            info.put("pic", root.optString("pic", ""));
            JSONObject wrap = new JSONObject();
            wrap.put("info", info);
            return wrap;
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Song> playlistTracks(String gcid, int page, int pagesize)
            throws KgClient.KgException {
        return playlistTracksPage(gcid, page, pagesize).songs;
    }

    public TrackPage playlistTracksPage(String gcid, int page, int pagesize)
            throws KgClient.KgException {
        if (isNetease()) {
            TrackPage tp = new TrackPage();
            if (page <= 1) {
                // 一次给全（上限 500 首），hasMore=false；汽水/酷狗才是滚动分页
                tp.songs = WY.playlistSongs(gcid, 500);
                tp.total = tp.songs.size();
                tp.hasMore = false;
            }
            return tp;
        }
        if (isQishui()) {
            return new TrackPage();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.playlistTracksPage(gcid, page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            JSONObject root = KwDirect.playlist(gcid, page, pagesize);
            TrackPage tp = new TrackPage();
            tp.songs = KwDirect.playlistSongs(gcid, page, pagesize);
            tp.total = root.optInt("total", tp.songs.size());
            tp.hasMore = page * pagesize < tp.total;
            return tp;
        } catch (Exception e) {
            throw err(e);
        }
    }

    public static final class TrackPage {
        public List<Song> songs = new ArrayList<Song>();
        public boolean hasMore;
        public int total;
    }
    /** 我的歌单（仅 KG 音源且已登录时拉取云端歌单，酷狗直连）。 */
    public List<Playlist> myPlaylists() throws KgClient.KgException {
        List<Playlist> out = new ArrayList<Playlist>();
        if (isNetease()) {
            if (!WyDirect.isLoggedIn()) {
                return out;
            }
            for (WyDirect.PlaylistLite pl : WY.userPlaylists()) {
                out.add(toPlaylist(pl));
            }
            return out;
        }
        if (!isKg() || !Prefs.isLoggedIn()) {
            return out;
        }
        syncDirect();
        try {
            return DIRECT.myPlaylists();
        } catch (KgClient.KgException e) {
            KLog.w("KgApi", "我的歌单不可用(直连): " + e.getMessage());
            return out;
        }
    }

    public List<Rank> rankList() throws KgClient.KgException {
        if (isNetease()) {
            List<Rank> out = new ArrayList<Rank>();
            for (WyDirect.RankLite r : WY.topLists()) {
                Rank k = new Rank();
                try {
                    k.rankId = Integer.parseInt(r.id);
                } catch (Exception e) {
                    continue;
                }
                k.name = r.name;
                k.coverUrl = r.coverUrl;
                out.add(k);
            }
            return out;
        }
        if (isQishui()) {
            return new ArrayList<Rank>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.rankList();
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        final List<Rank> out = new ArrayList<Rank>();
        for (int i = 0; i < KwDirect.RANKS.length; i++) {
            Rank r = new Rank();
            r.rankId = KwDirect.RANKS[i][0];
            r.name = KwDirect.RANK_NAMES[i];
            out.add(r);
        }
        // 29 个榜单封面并发拉：固定 8 线程，避免一次打太多被限流；超时就先返回已有封面
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(out.size());
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(8, new java.util.concurrent.ThreadFactory() {
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "rank-cover");
                        t.setDaemon(true);
                        return t;
                    }
                });
        for (final Rank r : out) {
            pool.execute(new Runnable() {
                public void run() {
                    try {
                        JSONObject d = KwDirect.bang(r.rankId, 1, 1);
                        String pic = d.optString("v9_pic2", "");
                        if (pic.length() > 0) {
                            r.coverUrl = Song.cover400(
                                    pic.replace("/albumcover/120/", "/albumcover/400/"));
                        }
                    } catch (Exception ignored) {
                    } finally {
                        latch.countDown();
                    }
                }
            });
        }
        try {
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        pool.shutdownNow();
        return out;
    }

    public List<Song> rankSongs(int rankId, int page, int pagesize)
            throws KgClient.KgException {
        if (isNetease()) {
            if (page > 1) {
                return new ArrayList<Song>();
            }
            return WY.playlistSongs(String.valueOf(rankId),
                    pagesize > 0 ? Math.min(pagesize, 500) : 100);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.rankSongs(rankId, page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            return KwDirect.bangSongs(rankId, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Song> topSongs(int type, int page) throws KgClient.KgException {
        if (isNetease()) {
            return new ArrayList<Song>();
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.topSongs(type, page);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            return KwDirect.bangSongs(17, page, 30);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Song> albumSongs(String albumId, int page, int pagesize)
            throws KgClient.KgException {
        if (isNetease()) {
            return page > 1 ? new ArrayList<Song>() : WY.albumSongs(albumId);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.albumSongs(albumId, page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        return albumSongs(albumId, "", page, pagesize);
    }

    public List<Song> albumSongs(String albumId, String albumName, int page, int pagesize)
            throws KgClient.KgException {
        if (isNetease()) {
            return page > 1 ? new ArrayList<Song>() : WY.albumSongs(albumId);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.albumSongs(albumId, albumName, page, pagesize);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            return KwDirect.albumSongs(albumId, albumName);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public List<Song> artistAudios(String artistId, int page, int pagesize, int sort)
            throws KgClient.KgException {
        if (isNetease()) {
            if (page > 1) {
                return new ArrayList<Song>();
            }
            return WY.artistTopSongs(artistId);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.artistAudios(artistId, page, pagesize, sort);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        return artistAudios(artistId, "", page, pagesize, sort);
    }

    public List<Song> artistAudios(String artistId, String artistName, int page,
                                   int pagesize, int sort) throws KgClient.KgException {
        if (isNetease()) {
            if (page > 1) {
                return new ArrayList<Song>();
            }
            return WY.artistTopSongs(artistId);
        }
        if (isQishui()) {
            return new ArrayList<Song>();
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.artistAudios(artistId, artistName, page, pagesize, sort);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            return KwDirect.artistSongs(artistId, artistName, page, pagesize);
        } catch (Exception e) {
            throw err(e);
        }
    }

    public String[] songUrls(String hash, String quality, String albumId, String albumAudioId)
            throws KgClient.KgException {
        if (isNetease()) {
            String[] urls = WY.songUrls(hash, quality);
            if (urls == null || urls.length == 0) {
                return null;
            }
            return urls;
        }
        if (isQishui()) {
            QishuiDirect.Resolved r = QISHUI.resolve(hash);
            if (r == null || TextUtils.isEmpty(r.url)) {
                return null;
            }
            // 4.x 车机对 CDN 证书链可能不信任：https 失败时让播放层回退 http 再试一次
            if (r.url.startsWith("https://")) {
                return new String[] { r.url, "http://" + r.url.substring(8) };
            }
            return new String[] { r.url };
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.songUrls(hash, quality, albumId, albumAudioId);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            String url = KwDirect.songUrl(hash, quality);
            if (TextUtils.isEmpty(url)) return null;
            return new String[] { url };
        } catch (Exception e) {
            throw err(e);
        }
    }

    public JSONArray searchLyric(String hash, String keywords, long durationSec)
            throws KgClient.KgException {
        if (isNetease()) {
            JSONArray out = new JSONArray();
            JSONObject c = new JSONObject();
            try {
                c.put("id", hash == null ? "" : hash);
                c.put("accesskey", "");
                c.put("songname", keywords == null ? "" : keywords);
                out.put(c);
            } catch (JSONException ignored) {
            }
            return out;
        }
        if (isQishui()) {
            JSONArray out = new JSONArray();
            JSONObject c = new JSONObject();
            try {
                c.put("id", hash == null ? "" : hash);
                c.put("accesskey", "");
                c.put("songname", keywords == null ? "" : keywords);
                out.put(c);
            } catch (JSONException ignored) {
            }
            return out;
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.searchLyric(hash, keywords, durationSec);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        JSONArray out = new JSONArray();
        JSONObject c = new JSONObject();
        try {
            c.put("id", hash);
            c.put("accesskey", "");
            c.put("songname", keywords);
            out.put(c);
        } catch (JSONException ignored) {
        }
        return out;
    }

    public JSONObject lyric(String id, String accesskey) throws KgClient.KgException {
        if (isNetease()) {
            String lrc = WY.lyrics(id);
            JSONObject o = new JSONObject();
            try {
                o.put("content", lrc == null ? "" : lrc);
                o.put("decodedContent", lrc == null ? "" : lrc);
            } catch (JSONException ignored) {
            }
            return o;
        }
        if (isQishui()) {
            String krc = QISHUI.lyric(id);
            String lrc = TextUtils.isEmpty(krc) ? "" : QishuiDirect.krcToLrc(krc);
            JSONObject o = new JSONObject();
            try {
                o.put("content", lrc);
                o.put("decodedContent", lrc);
                o.put("rawContent", krc == null ? "" : krc);
            } catch (JSONException ignored) {
            }
            return o;
        }
        if (isKg()) {
            syncDirect();
            try {
                return DIRECT.lyric(id, accesskey);
            } catch (KgClient.KgException e) {
                throw e;
            }
        }
        try {
            JSONObject o = new JSONObject();
            String lrc = KwDirect.lyric(id);
            o.put("content", lrc);
            o.put("decodedContent", lrc);
            return o;
        } catch (Exception e) {
            throw err(e);
        }
    }

    // ================= KG 歌单写操作 =================

    public JSONObject playlistCreate(String name) throws KgClient.KgException {
        syncDirect();
        return DIRECT.playlistCreate(name);
    }

    public JSONObject playlistAdd(String name, String gcid) throws KgClient.KgException {
        syncDirect();
        return DIRECT.playlistAdd(name, gcid);
    }

    public JSONObject playlistDel(int listId) throws KgClient.KgException {
        syncDirect();
        return DIRECT.playlistDel(listId);
    }

    public JSONObject playlistTracksAdd(String listId, List<Song> songs)
            throws KgClient.KgException {
        syncDirect();
        return DIRECT.playlistTracksAdd(listId, songs);
    }

    // ================= KG 用户 =================

    public JSONObject userVipDetail() throws KgClient.KgException {
        if (isNetease()) {
            return new JSONObject();
        }
        syncDirect();
        return DIRECT.userVipDetail();
    }

    // ================= 内部 =================

    private static Playlist toPlaylist(WyDirect.PlaylistLite pl) {
        Playlist p = new Playlist();
        p.source = Song.SRC_NETEASE;
        p.gcid = pl.id;
        p.specialId = pl.id;
        p.name = pl.name;
        p.coverUrl = pl.coverUrl;
        p.nickname = pl.nickname;
        p.intro = pl.description;
        p.trackCount = pl.trackCount;
        return p;
    }

    // ---------- 轻量模型 ----------

    public static final class Playlist implements java.io.Serializable {
        /** 固定序列化 UID：歌单快照走 Intent / 落盘，跨版本保持兼容。 */
        private static final long serialVersionUID = 1L;

        public String specialId = "";
        public String gcid = "";
        public String name = "";
        public String nickname = "";
        public String intro = "";
        public String coverUrl = "";
        public long playCount = 0L;
        public long collectCount = 0L;
        public int trackCount = 0;
        /** 来源音源：kw / kg；空 = 老收藏没记录（按 gcid 形态推断：32 位 hex=酷狗，否则酷我）。 */
        public String source = "";

        /** 歌单该用哪个音源拉曲目/封面：显式 source 优先，老数据按 gcid 形态推断。 */
        public String effectiveSource() {
            if (source != null && source.length() > 0) {
                return source;
            }
            // 酷我歌单 gcid = 纯数字 specialid；酷狗是 global_collection_id 形如 collection_3_xxx_1_0
            String g = gcid == null ? "" : gcid.trim();
            if (g.length() > 0 && Song.isDigits(g)) {
                return Song.SRC_KW;
            }
            return Song.SRC_KG;
        }
    }

    public static final class Rank {
        public int rankId = 0;
        public String name = "";
        public String coverUrl = "";
    }

    /** 搜索结果统一条目：单曲 / 歌手 / 专辑 / 歌单。 */
    public static final class SearchHit {
        public static final int KIND_SONG = 0;
        public static final int KIND_ARTIST = 1;
        public static final int KIND_ALBUM = 2;
        public static final int KIND_PLAYLIST = 3;

        public int kind = KIND_SONG;
        public String title = "";
        public String subtitle = "";
        public String badge = "";
        public String coverUrl = "";
        public String query = "";
        /** 歌手/专辑的酷我数字 ID，用于拉真实曲目。 */
        public String id = "";
        /** 专辑歌手名，用于消歧。 */
        public String artist = "";
        public Song song;
        public Playlist playlist;
    }
}
