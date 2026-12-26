package com.beibei.kgmusic.net;


import android.util.Base64;

import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 酷我直连客户端（纯 Java，无服务器依赖）。
 * 身份为长安 CS75 车机渠道包；mobi.s 通道免登录即可拿 320k / 无损。
 */
public final class KwDirect {

    static final String PACKAGE_NAME = "cn.kuwo.kwmusiccar.coexist";
    static final String PACKAGE_SIGN = "6a8ce6628aa0fb6a57e4b1227c93cc7cfecfd5dd";
    static final String USER = "457358150793";
    static final String PROD = "kwplayerhd_ar_4.3.0.9";
    static final String SOURCE = "kwplayerhd_ar_4.3.0.9_ChangAn-CS75.apk";
    static final String VIPVER = "4.3.0.9";
    static final String UA = "kwplayerhd_ar_4.3.0.9";
    static final String H5_UA = "Mozilla/5.0 (Linux; Android 13) Chrome/120 Mobile Safari/537.36";

    /**
     * 排行榜清单：2026-12-25 扫了 1-400 号段共 274 个有效榜，按接口 pub 更新时间筛出
     * 当天仍在更新的活跃榜；已剔除 2018 年就停更的百度双榜和 MV 类榜单。
     * 顺序：综合 → 语种 → 曲风 → 场景 → 影视/综艺/儿童 → 国际。
     */
    static final int[][] RANKS = new int[][] {
        // 综合
        { 93, 0 }, { 16, 0 }, { 17, 0 }, { 145, 0 }, { 104, 0 },
        { 284, 0 }, { 187, 0 }, { 151, 0 },
        // 语种
        { 22, 0 }, { 182, 0 }, { 183, 0 }, { 184, 0 },
        // 曲风
        { 278, 0 }, { 242, 0 }, { 329, 0 }, { 26, 0 }, { 185, 0 },
        // 场景
        { 296, 0 }, { 328, 0 }, { 255, 0 }, { 297, 0 }, { 283, 0 },
        // 影视 / 综艺 / 儿童
        { 64, 0 }, { 154, 0 }, { 69, 0 },
        // 国际
        { 12, 0 }, { 15, 0 }, { 265, 0 }, { 286, 0 }
    };
    static final String[] RANK_NAMES = new String[] {
        "酷我飙升榜", "酷我热歌榜", "酷我新歌榜", "酷我畅销榜", "酷我先锋榜",
        "酷我热评榜", "流行趋势榜", "腾讯音乐人原创榜",
        "酷我欧美榜", "酷我粤语榜", "酷我日语榜", "酷我韩语榜",
        "古风音乐榜", "酷我电音榜", "酷我说唱榜", "酷我经典榜", "最强翻唱榜",
        "车载嗨曲榜", "车载歌曲榜", "KTV热歌榜", "跑步健身榜", "枕边轻音乐榜",
        "酷我影视榜", "酷我综艺榜", "儿童歌曲榜",
        "Billboard Hot 100", "日本ORICON榜", "韩国Genie榜", "KKbox风云榜"
    };

    // ------------------------------------------------------------- HTTP
    static String get(String url, String ua) throws Exception {
        return get(url, ua, 8000, 12000);
    }

    static String get(String url, String ua, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(connectMs);
        conn.setReadTimeout(readMs);
        conn.setRequestProperty("User-Agent", ua == null ? UA : ua);
        conn.setRequestProperty("Connection", "close");
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String out = in == null ? "" : read(in);
        conn.disconnect();
        return out;
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    // ------------------------------------------------------------- mobi.s
    private static String identity() {
        return "user=" + USER + "&prod=" + PROD + "&corp=kuwo&vipver=" + VIPVER
            + "&source=" + SOURCE + "&packageName=" + PACKAGE_NAME + "&packageSign=" + PACKAGE_SIGN;
    }

    static byte[] mobiBytes(String params) throws Exception {
        byte[] cipher = KuwoDes.encrypt(identity() + params);
        // 必须用 android.util.Base64：java.util.Base64 是 API26+，minSdk17 车机直接 NoClassDefFoundError
        String q = Base64.encodeToString(cipher, Base64.NO_WRAP);
        HttpURLConnection conn = (HttpURLConnection) new URL(
                "http://mobi.kuwo.cn/mobi.s?f=kuwo&q=" + q).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Connection", "close");
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        byte[] out = in == null ? new byte[0] : readBytes(in);
        conn.disconnect();
        if (code >= 400) {
            throw new java.io.IOException("酷我 mobi.s HTTP " + code);
        }
        // AD09 = 服务端不认渠道身份（packageName / packageSign 不匹配）
        if (out.length == 4 && "AD09".equals(new String(out, "US-ASCII"))) {
            throw new java.io.IOException("酷我身份校验失败(AD09)");
        }
        return out;
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    static String mobi(String params) throws Exception {
        return new String(mobiBytes(params), "UTF-8");
    }

    static Map<String, String> kv(String text) {
        Map<String, String> out = new HashMap<String, String>();
        for (String line : text.split("\\r?\\n")) {
            int p = line.indexOf('=');
            if (p > 0) {
                out.put(line.substring(0, p).trim(), line.substring(p + 1).trim());
            }
        }
        return out;
    }

    // ------------------------------------------------------------- 封面
    /** 按 rid 查封面 URL：返回 url 表示有效，"" 表示该曲没有封面，null 表示网络失败（可重试）。 */
    private static String coverLookup(int rid, int size) {
        String u = "http://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic"
                 + "&pictype=url&size=" + size + "&rid=" + rid;
        try {
            // 封面是锦上添花，超时收短，别让个别慢图拖住队列
            String body = get(u, UA, 4000, 6000).trim();
            if (body.startsWith("http")) return body;
            return "";
        } catch (Exception e) {
            return null;
        }
    }

    /** 封面补齐回调：支持多个页面同时注册，避免后打开的页面覆盖前一个的回调。 */
    public interface UiRefresh {
        void onCoversReady();
    }
    private static final java.util.concurrent.CopyOnWriteArrayList<UiRefresh> REFRESHES =
            new java.util.concurrent.CopyOnWriteArrayList<UiRefresh>();

    public static void registerUiRefresh(UiRefresh cb) {
        if (cb != null) REFRESHES.addIfAbsent(cb);
    }

    public static void unregisterUiRefresh(UiRefresh cb) {
        if (cb != null) REFRESHES.remove(cb);
    }

    // ---------- 列表封面懒加载：行真正显示时才按 rid 查 URL，全局 2 线程限流 + 缓存 ----------
    /** 封面 URL 缓存："size:rid" -> url（"" 表示已确认无图，避免反复请求）。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> COVER_URLS =
            new java.util.concurrent.ConcurrentHashMap<String, String>();
    /** 正在查询的 key -> 等待回调：同一首歌被多行同时绑定只发一次请求。 */
    private static final HashMap<String, List<CoverCb>> COVER_WAITING =
            new HashMap<String, List<CoverCb>>();
    /** 固定 2 线程队列：查完一屏再查下一屏，滑到哪查到哪，不再一次轰 100 个请求。 */
    private static final java.util.concurrent.ExecutorService COVER_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(2,
                    new java.util.concurrent.ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "kw-cover-query");
                            t.setDaemon(true);
                            t.setPriority(Thread.MIN_PRIORITY);
                            return t;
                        }
                    });
    private static final android.os.Handler COVER_MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** 按需解析封面回调（主线程回调；url 为空串表示暂无/无图）。 */
    public interface CoverCb {
        void onCover(String url);
    }

    /** 判断是否是 150 缩略图 URL（电视大屏当主封面会发糊）。 */
    public static boolean isLowResCover(String url) {
        if (url == null) {
            return false;
        }
        return url.contains("/150/") || url.contains("_150.jpg")
                || url.contains("size=150");
    }

    /** 列表缩略图用 150。 */
    public static void resolveCover(final Song s, final CoverCb cb) {
        resolveCover(s, 150, cb);
    }

    /** 播放页 / 首页大图用 400。 */
    public static void resolveCover(final Song s, final int size, final CoverCb cb) {
        if (s == null) {
            postCover(cb, "");
            return;
        }
        String existing = s.coverUrl;
        if (existing != null && existing.length() > 0
                && !(size >= 400 && isLowResCover(existing))) {
            postCover(cb, existing);
            return;
        }
        final int rid = parseRid(s.hash);
        if (rid <= 0) {
            postCover(cb, "");
            return;
        }
        final String key = size + ":" + rid;
        final String cached = COVER_URLS.get(key);
        if (cached != null) {
            if (cached.length() > 0) s.coverUrl = cached;
            postCover(cb, cached);
            return;
        }
        boolean start = false;
        synchronized (COVER_WAITING) {
            List<CoverCb> wait = COVER_WAITING.get(key);
            if (wait == null) {
                wait = new ArrayList<CoverCb>(2);
                COVER_WAITING.put(key, wait);
                start = true;
            }
            if (cb != null) wait.add(cb);
        }
        if (start) {
            COVER_POOL.execute(new Runnable() {
                public void run() {
                    String url = coverLookup(rid, size);
                    if (url != null) {
                        COVER_URLS.put(key, url);
                    }
                    List<CoverCb> wait;
                    synchronized (COVER_WAITING) {
                        wait = COVER_WAITING.remove(key);
                    }
                    if (wait == null) return;
                    final String out = url == null ? "" : url;
                    for (final CoverCb c : wait) {
                        COVER_MAIN.post(new Runnable() {
                            public void run() {
                                c.onCover(out);
                            }
                        });
                    }
                }
            });
        }
    }

    private static void postCover(final CoverCb cb, final String url) {
        if (cb == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            cb.onCover(url);
        } else {
            COVER_MAIN.post(new Runnable() {
                public void run() {
                    cb.onCover(url);
                }
            });
        }
    }

    /** 小批量预取封面（只给首页推荐那 20 首用）：走同一限流池/缓存，全部完成后通知页面刷新。 */
    public static void prefetchCovers(final List<Song> songs) {
        if (songs == null || songs.isEmpty()) return;
        final java.util.concurrent.atomic.AtomicInteger remain =
                new java.util.concurrent.atomic.AtomicInteger(songs.size());
        for (int i = 0; i < songs.size(); i++) {
            final Song s = songs.get(i);
            resolveCover(s, 400, new CoverCb() {
                public void onCover(String url) {
                    if (url != null && url.length() > 0) s.coverUrl = url;
                    if (remain.decrementAndGet() == 0) {
                        for (UiRefresh cb : REFRESHES) cb.onCoversReady();
                    }
                }
            });
        }
    }

    private static int parseRid(String s) {
        if (s == null) {
            return 0;
        }
        int p = s.indexOf('_');
        String num = p >= 0 ? s.substring(p + 1) : s;
        try {
            return Integer.parseInt(num.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------- 统一歌曲构造
    static Song song(String rid, String name, String artist, String album,
                     String albumId, int durationSec, String cover) {
        Song s = new Song();
        s.hash = rid == null ? "" : rid;
        s.albumAudioId = s.hash;
        s.albumId = albumId == null ? "" : albumId;
        s.title = name == null ? "" : name;
        s.artist = artist == null ? "" : artist;
        s.albumName = album == null ? "" : album;
        s.coverUrl = Song.cover400(cover);
        s.durationMs = durationSec * 1000L;
        return s;
    }

    private static String str(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (v != null && v.length() > 0 && !"null".equals(v) && !"0".equals(v)) {
                return v;
            }
        }
        return "";
    }

    private static int intd(String s) {
        try {
            return Integer.parseInt(s == null ? "0" : s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------- 搜索
    static JSONArray searchRaw(String kw, int page, int size, String ft) throws Exception {
        // 与原版车机包完全对齐：uid=appuid、ver=VERSION_NAME、vipver=versionCode
        String query = "client=kt&all=" + enc(kw)
            + "&pn=" + Math.max(page - 1, 0) + "&rn=" + size
            + "&uid=2977785087&ver=kwplayerhd_ar_4.3.0.9"
            + "&ft=" + ft + "&cluster=0&strategy=2012&encoding=utf8&rformat=json"
            + "&vermerge=1&mobi=1&iscar=1&presell=1&vipver=4309";
        String[] hosts = new String[] {
            "http://search.kuwo.cn/r.s?", "https://search.kuwo.cn/r.s?",
            "http://mobi.kuwo.cn/r.s?"
        };
        Exception last = null;
        String lastBody = "";
        for (int i = 0; i < hosts.length; i++) {
            try {
                String body = get(hosts[i] + query, UA).trim();
                lastBody = body;
                try {
                    JSONArray a = new JSONObject(body).optJSONArray("abslist");
                    if (a != null && a.length() > 0) return a;
                } catch (Exception e) {
                    JSONArray a = new JSONObject(body.replace('\'', '"')).optJSONArray("abslist");
                    if (a != null && a.length() > 0) return a;
                }
                KLog.w("KwDirect", "搜索通道 " + hosts[i] + " 无结果: "
                        + body.substring(0, Math.min(160, body.length())));
            } catch (Exception e) {
                last = e;
                KLog.w("KwDirect", "搜索通道 " + hosts[i] + " 失败: " + e);
            }
        }
        if (last != null) throw last;
        if (lastBody.length() > 0) {
            KLog.w("KwDirect", "搜索三通道均空，关键词=" + kw + "，末次响应: "
                    + lastBody.substring(0, Math.min(160, lastBody.length())));
        }
        return new JSONArray();
    }

    static List<Song> searchSongs(String kw, int page, int size) throws Exception {
        JSONArray arr = searchRaw(kw, page, size, "music");
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String rid = str(o, "DC_TARGETID", "MUSICRID");
            if (rid.startsWith("MUSIC_")) {
                rid = rid.substring(6);
            }
            if (rid.length() == 0) {
                continue;
            }
            out.add(song(rid, str(o, "SONGNAME", "NAME"), str(o, "ARTIST", "FARTIST"),
                str(o, "ALBUM"), str(o, "ALBUMID"), intd(str(o, "DURATION")), ""));
        }
        return out;
    }

    static List<KgApi.Playlist> searchPlaylists(String kw, int page, int size) throws Exception {
        JSONArray arr = searchRaw(kw, page, size, "playlist");
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            KgApi.Playlist p = new KgApi.Playlist();
            p.specialId = str(o, "playlistid", "DC_TARGETID");
            p.gcid = p.specialId;
            p.name = str(o, "name");
            p.nickname = str(o, "nickname");
            p.playCount = intd(str(o, "playcnt"));
            p.trackCount = intd(str(o, "songnum"));
            p.intro = str(o, "intro");
            p.coverUrl = Song.cover400(str(o, "hts_pic", "pic"));
            if (p.specialId.length() > 0) {
                out.add(p);
            }
        }
        return out;
    }

    // ------------------------------------------------------------- 热搜词
    /** 原车机 getHotWordsUrl：mobi.s type=hot_words&kset=dp，纯文本一行一个热词。 */
    static List<String> hotWords() throws Exception {
        String body = mobi("&type=hot_words&kset=dp&uid=2977785087");
        List<String> out = new ArrayList<String>();
        for (String line : body.split("\\r?\\n")) {
            String w = line.trim();
            if (w.length() > 0 && !out.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    // ------------------------------------------------------------- 合并搜索（单曲/歌手/专辑）
    /** 宽松取字段：服务端 artist 的 desc 里有裸引号，JSONObject 会直接解析失败。 */
    private static String field(String chunk, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"" + key + "\":\"([^\"]*)\"").matcher(chunk);
        return m.find() ? unescape(m.group(1)) : "";
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'u' && i + 5 < s.length()) {
                    try {
                        sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                        i += 5;
                        continue;
                    } catch (Exception ignored) {
                    }
                } else if (n == 'n') {
                    sb.append('\n');
                    i++;
                    continue;
                } else if (n == 'r') {
                    sb.append('\r');
                    i++;
                    continue;
                } else if (n == 't') {
                    sb.append('\t');
                    i++;
                    continue;
                } else if (n == '/') {
                    sb.append('/');
                    i++;
                    continue;
                } else {
                    sb.append(n);
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String searchBody(String kw, int page, int size, String ft) throws Exception {
        String query = "client=kt&all=" + enc(kw) + "&pn=" + Math.max(page - 1, 0)
            + "&rn=" + size + "&uid=2977785087&ver=kwplayerhd_ar_4.3.0.9"
            + "&ft=" + ft + "&cluster=0&strategy=2012&encoding=utf8&rformat=json"
            + "&vermerge=1&mobi=1&iscar=1&presell=1&vipver=4309";
        String[] hosts = new String[] {
            "http://search.kuwo.cn/r.s?", "https://search.kuwo.cn/r.s?",
            "http://mobi.kuwo.cn/r.s?"
        };
        Exception last = null;
        for (int i = 0; i < hosts.length; i++) {
            try {
                String body = get(hosts[i] + query, UA, 5000, 9000).trim();
                if (body.length() > 0
                        && (body.contains("\"abslist\"") || body.contains("\"albumlist\""))) {
                    return body;
                }
            } catch (Exception e) {
                last = e;
            }
        }
        if (last != null) throw last;
        return "";
    }

    /** 歌手搜索：保留 ARTISTID，点击可直接拉该歌手曲目。 */
    static List<KgApi.SearchHit> searchArtists(String kw, int page, int size) throws Exception {
        String body = searchBody(kw, page, size, "artist");
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        int p = body.indexOf("\"abslist\"");
        if (p < 0) return out;
        String base = field(body.substring(0, p), "BASEPICPATH");
        if (base.length() == 0) base = "http://img1.kuwo.cn/star/starheads/";
        String[] chunks = body.substring(p).split("\\},\\{");
        for (String c : chunks) {
            String name = field(c, "ARTIST");
            if (name.length() == 0) continue;
            KgApi.SearchHit h = new KgApi.SearchHit();
            h.kind = KgApi.SearchHit.KIND_ARTIST;
            h.title = name;
            h.subtitle = "歌手";
            String cnt = field(c, "SONGNUM");
            if (cnt.length() > 0) h.subtitle += " · " + cnt + " 首歌曲";
            h.badge = "歌手";
            h.coverUrl = base + field(c, "PICPATH");
            h.query = name;
            h.id = field(c, "ARTISTID");
            out.add(h);
            if (out.size() >= size) break;
        }
        return out;
    }

    /** 专辑搜索：独立页签，保留 albumid / artist，点击拉真实专辑曲目。 */
    static List<KgApi.SearchHit> searchAlbums(String kw, int page, int size) throws Exception {
        String body = searchBody(kw, page, size, "album");
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        int p = body.indexOf("\"albumlist\"");
        if (p < 0) return out;
        String[] chunks = body.substring(p).split("\\},\\{");
        for (String c : chunks) {
            String name = field(c, "name");
            if (name.length() == 0) continue;
            KgApi.SearchHit h = new KgApi.SearchHit();
            h.kind = KgApi.SearchHit.KIND_ALBUM;
            h.title = name;
            String artist = field(c, "artist");
            h.artist = artist;
            String cnt = field(c, "musiccnt");
            h.subtitle = "专辑" + (artist.length() > 0 ? " · " + artist : "")
                    + (cnt.length() > 0 ? " · " + cnt + " 首" : "");
            h.badge = "专辑";
            String img = field(c, "img");
            if (img.length() == 0) img = field(c, "hts_img");
            h.coverUrl = Song.cover400(img.replace("/240/", "/400/"));
            h.query = name;
            h.id = field(c, "albumid");
            out.add(h);
            if (out.size() >= size) break;
        }
        return out;
    }

    /** 专辑曲目：按专辑名搜单曲，再用 ALBUMID 精确过滤（实测 12/12 完整）。 */
    static List<Song> albumSongs(String albumId, String albumName) throws Exception {
        List<Song> out = new ArrayList<Song>();
        String kw = albumName == null ? "" : albumName.trim();
        if (kw.length() == 0) return out;
        JSONArray arr = searchRaw(kw, 1, 100, "music");
        if (arr == null) return out;
        List<Song> byName = new ArrayList<Song>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Song s = songFromSearch(o);
            if (s == null) continue;
            if (albumId != null && albumId.length() > 0 && albumId.equals(o.optString("ALBUMID", ""))) {
                out.add(s);
            } else if (kw.equals(s.albumName)) {
                byName.add(s);
            }
        }
        // 没有 albumid 或 ID 对不上时退回专辑名精确匹配
        if (out.isEmpty()) out = byName;
        return out;
    }

    /** 歌手曲目：按歌手名搜单曲，再用 ARTISTID 精确过滤，支持分页。 */
    static List<Song> artistSongs(String artistId, String artistName, int page, int size) throws Exception {
        List<Song> out = new ArrayList<Song>();
        String kw = artistName == null ? "" : artistName.trim();
        if (kw.length() == 0) return out;
        int rn = Math.max(size, 100);
        JSONArray arr = searchRaw(kw, page, rn, "music");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String aid = o.optString("ARTISTID", "");
            if (artistId != null && artistId.length() > 0 && !artistId.equals(aid)) continue;
            Song s = songFromSearch(o);
            if (s != null) out.add(s);
        }
        return out;
    }

    private static Song songFromSearch(JSONObject o) {
        String rid = str(o, "DC_TARGETID", "MUSICRID");
        if (rid.startsWith("MUSIC_")) rid = rid.substring(6);
        if (rid.length() == 0) return null;
        return song(rid, str(o, "SONGNAME", "NAME"), str(o, "ARTIST", "FARTIST"),
                str(o, "ALBUM"), str(o, "ALBUMID"), intd(str(o, "DURATION")), "");
    }

    /**
     * 单曲 / 歌手合并搜索：两路并发，顺序为歌手 → 单曲，任一路失败不影响另一路。
     * 专辑已独立成页签（searchAlbums）。
     */
    static List<KgApi.SearchHit> searchMerged(final String kw, int page, final int size) throws Exception {
        final int pn = Math.max(page - 1, 0);
        final int nArtist = 3;
        final int nSong = Math.max(size - nArtist, 10);
        final List<KgApi.SearchHit> artists = new ArrayList<KgApi.SearchHit>();
        final List<KgApi.SearchHit> songs = new ArrayList<KgApi.SearchHit>();
        Thread ta = new Thread(new Runnable() {
            public void run() {
                try {
                    artists.addAll(searchArtists(kw, pn + 1, nArtist));
                } catch (Exception e) {
                    KLog.w("KwDirect", "歌手搜索失败 " + e);
                }
            }
        }, "kw-artist");
        Thread ts = new Thread(new Runnable() {
            public void run() {
                try {
                    JSONArray arr = searchRaw(kw, pn + 1, nSong, "music");
                    if (arr == null) return;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        Song s = songFromSearch(o);
                        if (s == null) continue;
                        KgApi.SearchHit h = new KgApi.SearchHit();
                        h.kind = KgApi.SearchHit.KIND_SONG;
                        h.title = s.title;
                        h.subtitle = s.artist;
                        h.coverUrl = s.coverUrl;
                        h.song = s;
                        songs.add(h);
                    }
                } catch (Exception e) {
                    KLog.w("KwDirect", "单曲搜索失败 " + e);
                }
            }
        }, "kw-song");
        ta.start();
        ts.start();
        ta.join(6000);
        ts.join(6000);
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        out.addAll(artists);
        out.addAll(songs);
        return out;
    }

    // ------------------------------------------------------------- 推荐歌单 / VIP歌单
    /**
     * 推荐歌单：取 mobi.s 实时热搜词，并行用 search.kuwo.cn?ft=playlist 搜歌单，
     * 再按热词轮询各取前 3 条去重凑 12 条——内容每天跟着热搜词走。
     * 原 mobi.s type=recommend 车机接口内容停在 2023 年且混入 banner 广告位，已弃用。
     */
    @SuppressWarnings("unchecked")
    static List<KgApi.Playlist> recommendPlaylists() throws Exception {
        List<String> hot;
        try {
            hot = hotWords();
        } catch (Exception e) {
            hot = new ArrayList<String>();
        }
        final List<String> words = new ArrayList<String>();
        for (int i = 0; i < hot.size() && words.size() < 12; i++) {
            String t = hot.get(i) == null ? "" : hot.get(i).trim();
            if (t.length() >= 2 && t.length() <= 12 && !words.contains(t)) {
                words.add(t);
            }
        }
        if (words.isEmpty()) {
            words.add("热门");
        }
        final int n = words.size();
        final Object[] buckets = new Object[n];
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(Math.min(4, n),
                        new java.util.concurrent.ThreadFactory() {
                            @Override
                            public Thread newThread(Runnable r) {
                                Thread t = new Thread(r, "kw-rec-playlist");
                                t.setDaemon(true);
                                t.setPriority(Thread.MIN_PRIORITY);
                                return t;
                            }
                        });
        for (int i = 0; i < n; i++) {
            final int idx = i;
            pool.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        buckets[idx] = searchPlaylists(words.get(idx), 1, 3);
                    } catch (Exception e) {
                        KLog.w("KwDirect", "热搜歌单失败 " + words.get(idx) + ": " + e);
                    }
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(8, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        pool.shutdownNow();

        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (int rank = 0; rank < 3 && out.size() < 12; rank++) {
            for (int i = 0; i < n && out.size() < 12; i++) {
                List<KgApi.Playlist> b = (List<KgApi.Playlist>) buckets[i];
                if (b == null || rank >= b.size()) {
                    continue;
                }
                KgApi.Playlist p = b.get(rank);
                if (p.specialId != null && p.specialId.length() > 0 && seen.add(p.specialId)) {
                    out.add(p);
                }
            }
        }
        if (out.isEmpty()) {
            out = searchPlaylists("热门", 1, 12);
        }
        KLog.w("KwDirect", "热搜词推荐歌单 " + out.size() + " 条，热词 " + n + " 个");
        return out;
    }

    /** VIP歌单：v20 原车机 OnlineUrlUtils 的明文 carSongList 接口，免登录免签名。 */
    static List<KgApi.Playlist> vipPlaylists(int page, int size) throws Exception {
        String url = "http://vip1.kuwo.cn/vip_adv/v2/vipzone/carSongList?type=hot&page="
            + page + "&pageSize=" + size;
        JSONObject root = new JSONObject(get(url, UA, 6000, 10000));
        JSONObject data = root.optJSONObject("data");
        JSONArray arr = data == null ? null : data.optJSONArray("list");
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String sid = str(o, "sid");
            if (sid.length() == 0) {
                continue;
            }
            KgApi.Playlist p = new KgApi.Playlist();
            p.specialId = sid;
            p.gcid = sid;
            p.name = str(o, "title");
            p.intro = str(o, "tag");
            p.playCount = o.optLong("playNum", 0L);
            String pic = str(o, "pic");
            // 接口默认下发 _150.jpg，改 400 提清晰度
            p.coverUrl = Song.cover400(pic.replace("_150.jpg", "_400.jpg"));
            out.add(p);
        }
        KLog.w("KwDirect", "VIP歌单解析 " + out.size() + " 条");
        return out;
    }

    // ------------------------------------------------------------- 播放地址
    static String songUrl(String rid, String quality) throws Exception {
        String fmt = "mp3";
        String br = "320kmp3";
        if ("flac".equals(quality) || "740".equals(quality) || "999".equals(quality)
                || "2000".equals(quality)) {
            fmt = "flac";
            br = "2000kflac";
        } else if (quality != null && quality.startsWith("48")) {
            fmt = "aac";
            br = "48kaac";
        } else if (quality != null && quality.startsWith("128")) {
            br = "128kmp3";
        }
        String params = "&type=convert_url2&br=" + br + "&format=" + fmt
            + "&sig=0&rid=" + parseRid(rid) + "&priority=bitrate&loginUid=0&network=WIFI";
        String url = kv(mobi(params)).get("url");
        if (url == null || url.length() == 0) {
            return null;
        }
        return url;
    }

    // ------------------------------------------------------------- 歌词
    /** 原版车机的歌词通道：mobi.s type=lyric → zlib + base64 + XOR "yeelion"。 */
    static String lyric(String rid) {
        int id = parseRid(rid);
        if (id <= 0) {
            return "";
        }
        try {
            String params = "&type=lyric&songname=&artist=&filename=&duration=0"
                + "&req=2&lrcx=1&rid=" + id + "&encode=utf8";
            byte[] raw = mobiBytes(params);
            if (raw.length == 0) return "";
            int headEnd = indexOf(raw, new byte[] { 13, 10, 13, 10 }); // \r\n\r\n
            if (headEnd < 0) return "";
            String head = new String(raw, 0, headEnd, "US-ASCII");
            if (head.indexOf("TP=none") >= 0) return "";
            byte[] body = new byte[raw.length - headEnd - 4];
            System.arraycopy(raw, headEnd + 4, body, 0, body.length);

            // zlib 解压（java.util.zip.Inflater 默认就是 zlib 头）
            java.util.zip.Inflater inf = new java.util.zip.Inflater();
            inf.setInput(body);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n <= 0) break;
                bos.write(buf, 0, n);
            }
            inf.end();
            String b64 = new String(bos.toByteArray(), "UTF-8").trim();
            byte[] enc = Base64.decode(b64, Base64.DEFAULT);

            // XOR 循环密钥 "yeelion"（来自 Base64Coder.b）
            byte[] key = "yeelion".getBytes("US-ASCII");
            for (int i = 0; i < enc.length; i++) {
                enc[i] = (byte) (enc[i] ^ key[i % key.length]);
            }
            String lrc = new String(enc, "UTF-8");
            // 去掉 <...> 内的逐字时间戳标记，还原标准 LRC
            lrc = lrc.replaceAll("<[^>]*>", "");
            return lrc;
        } catch (Exception e) {
            KLog.w("KwDirect", "歌词解码失败 rid=" + rid + " " + e);
            return "";
        }
    }

    private static int indexOf(byte[] data, byte[] needle) {
        outer:
        for (int i = 0; i <= data.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    // ------------------------------------------------------------- 歌单
    static JSONObject playlist(String pid, int page, int size) throws Exception {
        String url = "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + enc(pid)
            + "&pn=" + Math.max(page - 1, 0) + "&rn=" + size
            + "&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1"
            + "&vipver=MUSIC_9.1.1.2_W1&newver=1";
        return new JSONObject(get(url, UA));
    }

    static List<Song> playlistSongs(String pid, int page, int size) throws Exception {
        JSONObject root = playlist(pid, page, size);
        JSONArray arr = root.optJSONArray("musiclist");
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            out.add(song(o.optString("id", ""), str(o, "displaysongname", "name"),
                str(o, "displayartistname", "artist"), str(o, "displayalbumname", "album"),
                o.optString("albumid", ""), intd(o.optString("duration", "0")),
                str(o, "albumpic", "musicPic")));
        }
        return out;
    }

    // ------------------------------------------------------------- 榜单
    static JSONObject bang(int rankId, int page, int size) throws Exception {
        String url = "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn="
            + Math.max(page - 1, 0) + "&rn=" + size + "&type=bang&data=content&id=" + rankId;
        return new JSONObject(get(url, UA));
    }

    // ------------------------------------------------------------- 每日推荐

    private static String dailyKey = "";
    private static List<Song> dailyCache;

    /**
     * 每日推荐：飙升榜前 150 首按当天日期做种子洗牌，取前 20。
     * 同一天结果与顺序固定（缓存到内存、跨天失效），跨天自动重洗。
     */
    static List<Song> dailyRecommend() throws Exception {
        String key = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
        if (dailyCache != null && key.equals(dailyKey)) {
            return new ArrayList<Song>(dailyCache);
        }
        List<Song> pool = bangSongs(93, 1, 150);
        if (pool.isEmpty()) {
            return pool;
        }
        java.util.Collections.shuffle(pool, new java.util.Random(Long.parseLong(key)));
        List<Song> picked = new ArrayList<Song>(pool.subList(0, Math.min(20, pool.size())));
        dailyKey = key;
        dailyCache = new ArrayList<Song>(picked);
        return picked;
    }

    static List<Song> bangSongs(int rankId, int page, int size) throws Exception {
        JSONArray arr = bang(rankId, page, size).optJSONArray("musiclist");
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            int dur = intd(str(o, "song_duration", "duration"));
            out.add(song(o.optString("id", ""), str(o, "name"), str(o, "artist"),
                str(o, "album"), o.optString("albumid", ""), dur, str(o, "musicPic")));
        }
        return out;
    }

    private KwDirect() {}
}
