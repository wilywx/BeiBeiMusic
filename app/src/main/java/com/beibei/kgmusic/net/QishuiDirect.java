package com.beibei.kgmusic.net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 汽水音乐（字节 Luna Open SDK 车机版 / BYD 渠道）匿名只读直连客户端。
 *
 * 定位：四源合一的「补充源」，不是对等完整源：
 * - 能力只有：按关键词搜歌（分页）、45 个场景模式（首页宫格 /feed/mode/ + /feed/song-tab/）、
 *   按 track id 出流（seo_track + GetPlayInfo，免费整曲 / SVIP 29~60s 试听）、明文 KRC 歌词。
 * - 没有：榜单 / 歌手页 / 专辑页 / 歌单 / 用户登录。全部匿名，不需要 ticket / 风签。
 * - 播放覆盖率：抽样 1473 首约 50.2% 免费整曲，且搜索结果前排多为翻唱；SVIP 条目（payment_type==3）
 *   只能出 29~60s 试听，列表必须用 Item.svip / Item.preview 标出来，不能当整曲播。
 *
 * 实现要点（全部依据 2026-12-26 实测，另见本机复测）：
 * 1. client_token 不硬编码：每次冷启动 GET client/token/get 实取；任意接口 err_no==28001008 时
 *    清空重取一次再重发。28035006 是漏拼公共查询参数（HTTP 500），不是 token 失效。
 * 2. 搜索结果条目路径：data.result_groups[].data[].entity.track；翻页字段在
 *    data.result_groups[].has_more / next_cursor（cursor 传已取条数的数字串，如 "0"→"20"→"40"）。
 * 3. 搜索/场景条目里歌手在 track.related_info.artist_links[].name（display_info 里没有歌手！），
 *    专辑在 related_info.album_link.name，封面在 display_info.cover_url：
 *    urls[0] + uri + "~" + template_prefix + "-resize:600:600.jpg"。
 * 4. 已知 id 出流只能走 seo_track（/media/mget/ 与 /playlist/detail/ 的 track_entity 都没有
 *    player_info；/search/ 按歌名匹配 id 不可靠，会播错曲）：
 *    GET https://beta-luna.douyin.com/luna/h5/seo_track?track_id=<id>&device_platform=web
 *      → track_player.url_player_info（AWS4 签名 GetPlayInfo URL）
 *    GET 该 URL → Result.Data.PlayInfoList[].MainPlayUrl（明文 m4a）与 Quality / Bitrate / Duration。
 * 5. 音频 URL 1 小时过期（GetPlayInfo 的 expire_at 写 24h 是假象），缓存上限 ≤45 分钟，播放前现取。
 *    URL 不绑 IP；4.x 车机若 https 握手失败，播放层把 MainPlayUrl 的 https:// 换成 http:// 重试即可。
 * 6. 歌词：seo_track 顶层 lyric.content 是明文 KRC（type="krc"，非 base64、非加密），
 *    行格式 [行起始ms,行时长ms]<字偏移ms,字时长ms,0>字...；提供 parseKrc / krcToLrc 转标准 LRC。
 * 7. /feed/song-tab/ 翻页：played_media 传 [{"media_id":"<id>","media_type":"track"}] 数组
 *    （传字符串或 {"id":...} 会 28001007），is_first_request=false，保持同一 scene_mode_id。
 * 8. 仅用 API 17 可用能力：无 java.util.Base64 / StandardCharsets / java.time / lambda / try-with-resources，
 *    HTTPS 用包装 SSLSocketFactory 显式开 TLS1.1/1.2（保留证书校验）。
 */
public final class QishuiDirect {

    // ==================== 常量 ====================

    private static final Charset UTF8 = Charset.forName("UTF-8");

    /** 车机版 UA（播放 GetPlayInfo / 音频 CDN 也建议带同一个）。 */
    public static final String UA = "LunaOpenSDK/1.0.10";

    private static final String HOST_OPEN = "https://open.qishui.com";
    private static final String HOST_API = "https://open.douyin.com";
    private static final String HOST_H5 = "https://beta-luna.douyin.com";

    private static final String PATH_TOKEN = "/api/luna/v1/platform/client/token/get/";
    private static final String PATH_API = "/api/luna/v1/platform";

    private static final String DEFAULT_COVER_TPL = "tplv-b829550vbb";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 15000;

    /** 每页固定 20 条（cursor 为已取条数偏移）。 */
    public static final int SEARCH_PAGE_SIZE = 20;

    // ==================== 客户端令牌（static，进程内共享） ====================

    private static final Object TOKEN_LOCK = new Object();
    private static volatile String sClientToken;

    /** 强制丢弃缓存令牌，下次请求重新拉取（本地空闲/诊断/测试用）。 */
    public static void resetClientToken() {
        synchronized (TOKEN_LOCK) {
            sClientToken = null;
        }
    }

    // ==================== 轻量模型 ====================

    /** 列表条目：Song 供现有列表/播放页复用，另带汽水特有的会员/试听标记。 */
    public static final class Item {
        public Song song = new Song();
        /** commerce_info.payment_type == 3（SVIP）。 */
        public boolean svip;
        /** player_info.full.video_model_info.url_player_info 非空（有可直接出流的完整/试听地址）。 */
        public boolean hasFull;
        /** 只能出试听片（SVIP 或没有完整流）。 */
        public boolean preview;

        public String trackId() {
            return song == null ? "" : song.hash;
        }
    }

    /** 搜索结果页。 */
    public static final class Page {
        public List<Item> items = new ArrayList<Item>();
        public boolean hasMore;
        public String nextCursor = "";
    }

    /** 场景模式（首页宫格入口）。 */
    public static final class SceneMode {
        public int id;
        public String name = "";
        public String subQueueType = "";
    }

    /** /feed/song-tab/ 一页。 */
    public static final class FeedPage {
        public List<Item> items = new ArrayList<Item>();
        public boolean hasMore;
    }

    /** GetPlayInfo 里的一档码率。 */
    public static final class Rate {
        public String quality = "";
        public int br;
        public String url = "";
    }

    /** seo_track + GetPlayInfo 解析后的完整播放信息。 */
    public static final class Resolved {
        public String trackId = "";
        public String name = "";
        public String artist = "";
        public String albumName = "";
        public String coverUrl = "";
        /** 明文 KRC 原文（可能为空）。 */
        public String lyricKrc = "";
        /** seo_track.track.duration（毫秒，声明时长）。 */
        public long declaredMs;
        /** GetPlayInfo 实际给出的音频时长（毫秒）。 */
        public long durationMs;
        /** 试听片（SVIP 29~60s，或实际时长远小于声明时长）。 */
        public boolean preview;
        /** 默认出流地址（优先 higher≈128k，其次 medium，最后第一档）。 */
        public String url = "";
        public String quality = "";
        public List<Rate> rates = new ArrayList<Rate>();
    }

    /** KRC 逐字块。 */
    public static final class KrcWord {
        public long offsetMs;
        public long durationMs;
        public String text = "";
    }

    /** KRC 一行（含逐字时间，可用于逐字高亮；整行文本拼在 text）。 */
    public static final class KrcLine {
        public long startMs;
        public long durationMs;
        public String text = "";
        public List<KrcWord> words = new ArrayList<KrcWord>();
    }

    // ==================== 对外接口 ====================

    /**
     * 关键词搜歌（按页聚合，语义对齐 KgApi.search(keywords,page,pagesize)）。
     * 每页内部按 20 条一页向汽水要，最多聚合到 pagesize 条；返回的 Song.hash = 汽水 track id。
     */
    public List<Song> search(String keywords, int page, int pagesize) throws KgClient.KgException {
        int ps = pagesize <= 0 ? SEARCH_PAGE_SIZE : pagesize;
        int p = page <= 0 ? 1 : page;
        String cursor = String.valueOf((p - 1) * ps);
        List<Song> out = new ArrayList<Song>(ps);
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        int guard = 0;
        while (out.size() < ps && guard < 15) {
            guard++;
            Page pg = searchPage(keywords, cursor);
            if (pg.items.isEmpty()) {
                break;
            }
            for (int i = 0; i < pg.items.size() && out.size() < ps; i++) {
                Item it = pg.items.get(i);
                if (it != null && it.song != null && !isEmpty(it.song.hash) && seen.add(it.song.hash)) {
                    out.add(it.song);
                }
            }
            if (!pg.hasMore || isEmpty(pg.nextCursor) || pg.nextCursor.equals(cursor)) {
                break;
            }
            cursor = pg.nextCursor;
        }
        return out;
    }

    /**
     * 搜索结果（单次/连续翻页，带 SVIP/试听标记）。
     *
     * @param cursor 首页传 "0" 或 null；翻页传上一页 Page.nextCursor
     */
    public Page searchPage(String keywords, String cursor) throws KgClient.KgException {
        Page page = new Page();
        String q = keywords == null ? "" : keywords.trim();
        if (q.length() == 0) {
            return page;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("q", q);
            body.put("cursor", isEmpty(cursor) ? "0" : cursor);
            body.put("search_method", "input");
            body.put("search_type", "track");
            body.put("search_scene", "normal");
            body.put("scene_name", "search");
            body.put("ab_param", "");
        } catch (JSONException e) {
            throw new KgClient.KgException("参数构造失败", false);
        }
        JSONObject root = platformPost("/search/", body);
        JSONObject data = root.optJSONObject("data");
        JSONArray groups = data == null ? null : data.optJSONArray("result_groups");
        if (groups == null) {
            return page;
        }
        for (int g = 0; g < groups.length(); g++) {
            JSONObject group = groups.optJSONObject(g);
            if (group == null) {
                continue;
            }
            if (group.optBoolean("has_more", false)) {
                page.hasMore = true;
            }
            String nc = strOf(group, "next_cursor");
            if (!isEmpty(nc)) {
                page.nextCursor = nc;
            }
            JSONArray arr = group.optJSONArray("data");
            if (arr == null) {
                continue;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                JSONObject entity = item == null ? null : item.optJSONObject("entity");
                if (entity == null) {
                    continue;
                }
                Item qi = fromTrack(entity.optJSONObject("track"), strOf(entity, "id"));
                if (qi != null) {
                    page.items.add(qi);
                }
            }
        }
        if (!page.hasMore) {
            page.nextCursor = "";
        }
        return page;
    }

    /** 45 个场景模式（首页宫格）。 */
    public List<SceneMode> sceneModes() throws KgClient.KgException {
        JSONObject root = platformPost("/feed/mode/", new JSONObject());
        JSONObject data = root.optJSONObject("data");
        JSONArray blocks = data == null ? null : data.optJSONArray("feed_mode_block");
        Map<Integer, SceneMode> out = new LinkedHashMap<Integer, SceneMode>();
        if (blocks != null) {
            for (int b = 0; b < blocks.length(); b++) {
                JSONObject block = blocks.optJSONObject(b);
                JSONArray modes = block == null ? null : block.optJSONArray("feed_mode");
                if (modes == null) {
                    continue;
                }
                for (int i = 0; i < modes.length(); i++) {
                    JSONObject m = modes.optJSONObject(i);
                    JSONObject entity = m == null ? null : m.optJSONObject("entity");
                    JSONObject fm = entity == null ? null : entity.optJSONObject("feed_mode");
                    if (fm == null) {
                        continue;
                    }
                    JSONObject scene = fm.optJSONObject("scene_mode");
                    int id = scene == null ? 0 : integerOf(scene, "scene_mode_id");
                    if (id <= 0) {
                        id = integerOf(m, "id");
                    }
                    if (id <= 0 || out.containsKey(Integer.valueOf(id))) {
                        continue;
                    }
                    SceneMode sm = new SceneMode();
                    sm.id = id;
                    sm.name = strOf(fm, "text");
                    sm.subQueueType = scene == null ? "" : strOf(scene, "sub_queue_type");
                    if (isEmpty(sm.name)) {
                        sm.name = "场景" + id;
                    }
                    out.put(Integer.valueOf(id), sm);
                }
            }
        }
        return new ArrayList<SceneMode>(out.values());
    }

    /**
     * 场景模式内容流（/feed/song-tab/）。
     *
     * @param sceneModeId  来自 sceneModes().id
     * @param playedIds    之前已经拉过的 media_id（首页/翻页时传入；首次传 null）
     * @param firstRequest 是否该场景第一页
     * @param count        期望条数（实测 20 正常）
     */
    public FeedPage feedScene(int sceneModeId, List<String> playedIds, boolean firstRequest, int count)
            throws KgClient.KgException {
        FeedPage fp = new FeedPage();
        if (sceneModeId <= 0) {
            return fp;
        }
        int cnt = count <= 0 ? 20 : count;
        int reqNo = firstRequest ? 1 : 2;
        JSONObject body = new JSONObject();
        try {
            JSONObject pref = new JSONObject();
            pref.put("scene_mode_id", sceneModeId);
            pref.put("scene_mode_select_time", JSONObject.NULL);
            pref.put("preference_mode", JSONObject.NULL);
            pref.put("total_request_count", reqNo);
            pref.put("preference_mode_request_count", 1);
            pref.put("current_mode_request_count", reqNo);

            JSONArray pm = new JSONArray();
            if (!firstRequest && playedIds != null) {
                for (int i = 0; i < playedIds.size(); i++) {
                    String id = playedIds.get(i);
                    if (isEmpty(id)) {
                        continue;
                    }
                    JSONObject e = new JSONObject();
                    e.put("media_id", id);
                    e.put("media_type", "track");
                    pm.put(e);
                }
            }
            body.put("played_media", pm);
            body.put("is_first_request", firstRequest);
            body.put("with_client_cache", false);
            body.put("is_did_first_request", true);
            body.put("count", cnt);
            body.put("feed_preference", pref);
        } catch (JSONException e) {
            throw new KgClient.KgException("参数构造失败", false);
        }
        JSONObject root = platformPost("/feed/song-tab/", body);
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            return fp;
        }
        fp.hasMore = data.optBoolean("has_more", false);
        JSONArray items = data.optJSONArray("items");
        if (items == null) {
            return fp;
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            JSONObject entity = item == null ? null : item.optJSONObject("entity");
            JSONObject media = entity == null ? null : entity.optJSONObject("media");
            if (media == null) {
                continue;
            }
            Item qi = fromTrack(media.optJSONObject("track_entity"), strOf(media, "media_id"));
            if (qi != null) {
                fp.items.add(qi);
            }
        }
        return fp;
    }

    /**
     * 已知 track id 出流 + 歌词 + 元数据（2 个 HTTP：seo_track → GetPlayInfo）。
     * 播放前现取；URL 1 小时过期，调用方缓存 ≤45 分钟。
     *
     * @throws KgClient.KgException 无音源 / 网络失败 / 接口报错
     */
    public Resolved resolve(String trackId) throws KgClient.KgException {
        String id = trackId == null ? "" : trackId.trim();
        if (id.length() == 0) {
            throw new KgClient.KgException("缺少歌曲ID", false);
        }
        JSONObject root = fetchSeoTrack(id);

        JSONObject player = root.optJSONObject("track_player");
        String playInfoUrl = player == null ? "" : strOf(player, "url_player_info");
        if (isEmpty(playInfoUrl)) {
            throw new KgClient.KgException("该歌曲暂无可用音源", false);
        }

        Resolved out = new Resolved();
        out.trackId = id;
        JSONObject lyric = root.optJSONObject("lyric");
        out.lyricKrc = lyric == null ? "" : strOf(lyric, "content");

        boolean vipOnly = false;
        JSONObject st = root.optJSONObject("seo_track");
        JSONObject track = st == null ? null : st.optJSONObject("track");
        if (track != null) {
            out.name = strOf(track, "name");
            out.declaredMs = lngOf(track, "duration");
            JSONArray artists = track.optJSONArray("artists");
            out.artist = joinArtistNames(artists);
            JSONObject album = track.optJSONObject("album");
            if (album != null) {
                out.albumName = strOf(album, "name");
                out.coverUrl = coverUrl(album.optJSONObject("url_cover"));
            }
            JSONObject label = track.optJSONObject("label_info");
            if (label != null) {
                vipOnly = label.optBoolean("only_vip_playable", false);
            }
        }

        // GetPlayInfo
        JSONObject pj = parse(request("GET", playInfoUrl, null, null));
        JSONObject result = pj.optJSONObject("Result");
        JSONObject data = result == null ? null : result.optJSONObject("Data");
        JSONArray list = data == null ? null : data.optJSONArray("PlayInfoList");
        if (list == null || list.length() == 0) {
            throw new KgClient.KgException("该歌曲暂无可用音源", false);
        }
        double durSec = 0d;
        try {
            durSec = data.optDouble("Duration", 0d);
        } catch (Throwable ignored) {
        }
        if (!(durSec > 0d)) {
            durSec = 0d;
        }
        out.durationMs = durSec > 0d ? Math.round(durSec * 1000d) : 0L;

        Rate higher = null;
        Rate medium = null;
        Rate highest = null;
        Rate first = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject it = list.optJSONObject(i);
            if (it == null) {
                continue;
            }
            String u = strOf(it, "MainPlayUrl");
            if (isEmpty(u)) {
                continue;
            }
            Rate r = new Rate();
            r.quality = strOf(it, "Quality");
            r.br = integerOf(it, "Bitrate");
            r.url = u;
            out.rates.add(r);
            if (first == null) {
                first = r;
            }
            if ("higher".equals(r.quality)) {
                higher = r;
            } else if ("medium".equals(r.quality)) {
                medium = r;
            } else if ("highest".equals(r.quality)) {
                highest = r;
            }
        }
        if (out.rates.isEmpty() || first == null) {
            throw new KgClient.KgException("该歌曲暂无可用音源", false);
        }
        // 车机默认取 higher（约 128k）省流量；没有就 medium；再没有用第一档
        Rate pick = higher != null ? higher : (medium != null ? medium : first);
        out.url = pick.url;
        out.quality = pick.quality;
        out.preview = vipOnly || isTruncated(out.declaredMs, out.durationMs);
        return out;
    }

    /** 只取歌词（明文 KRC 原文；无歌词返回空串）。 */
    public String lyric(String trackId) throws KgClient.KgException {
        String id = trackId == null ? "" : trackId.trim();
        if (id.length() == 0) {
            return "";
        }
        JSONObject root = fetchSeoTrack(id);
        JSONObject lyric = root.optJSONObject("lyric");
        return lyric == null ? "" : strOf(lyric, "content");
    }

    // ==================== KRC 解析（静态工具） ====================

    private static final java.util.regex.Pattern KRC_LINE =
            java.util.regex.Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    private static final java.util.regex.Pattern KRC_WORD =
            java.util.regex.Pattern.compile("<(\\d+),(\\d+),\\d+>([^<]*)");

    /**
     * 解析明文 KRC（行格式 [行起始ms,行时长ms]&lt;字偏移ms,字时长ms,0&gt;字...）。
     * 非法/元信息行自动跳过；空文本行丢弃。
     */
    public static List<KrcLine> parseKrc(String content) {
        List<KrcLine> out = new ArrayList<KrcLine>();
        if (content == null || content.length() == 0) {
            return out;
        }
        String raw = content.replace("\r", "");
        String[] lines = raw.split("\n");
        for (int li = 0; li < lines.length; li++) {
            String line = lines[li] == null ? "" : lines[li].trim();
            if (line.length() == 0) {
                continue;
            }
            java.util.regex.Matcher m = KRC_LINE.matcher(line);
            if (!m.find()) {
                continue;
            }
            KrcLine kl = new KrcLine();
            kl.startMs = parseLong(m.group(1));
            kl.durationMs = parseLong(m.group(2));
            String body = m.group(3) == null ? "" : m.group(3);
            StringBuilder text = new StringBuilder();
            java.util.regex.Matcher w = KRC_WORD.matcher(body);
            while (w.find()) {
                KrcWord kw = new KrcWord();
                kw.offsetMs = parseLong(w.group(1));
                kw.durationMs = parseLong(w.group(2));
                kw.text = w.group(3) == null ? "" : w.group(3);
                kl.words.add(kw);
                text.append(kw.text);
            }
            kl.text = text.toString();
            if (kl.text.trim().length() == 0) {
                continue;
            }
            out.add(kl);
        }
        return out;
    }

    /**
     * KRC 转标准 LRC（[mm:ss.xx]整行文本），可直接喂 LrcParser.parse / PlayerActivity 现有歌词链路。
     * 逐字高亮需要字级时间时改用 parseKrc。
     */
    public static String krcToLrc(String krc) {
        List<KrcLine> lines = parseKrc(krc);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            KrcLine l = lines.get(i);
            long ms = l.startMs < 0 ? 0L : l.startMs;
            long min = ms / 60000L;
            long sec = (ms % 60000L) / 1000L;
            long cs = (ms % 1000L) / 10L;
            sb.append('[');
            if (min < 10L) {
                sb.append('0');
            }
            sb.append(min).append(':');
            if (sec < 10L) {
                sb.append('0');
            }
            sb.append(sec).append('.');
            if (cs < 10L) {
                sb.append('0');
            }
            sb.append(cs).append(']').append(l.text).append('\n');
        }
        return sb.toString();
    }

    // ==================== 内部：列表条目映射 ====================

    private static Item fromTrack(JSONObject track, String fallbackId) {
        if (track == null) {
            return null;
        }
        JSONObject base = track.optJSONObject("base_info");
        if (base == null) {
            return null;
        }
        String id = strOf(base, "id");
        if (isEmpty(id)) {
            id = fallbackId == null ? "" : fallbackId;
        }
        if (isEmpty(id)) {
            return null;
        }
        Song s = new Song();
        s.hash = id;
        s.albumAudioId = id;
        s.source = Song.SRC_QISHUI;
        s.title = strOf(base, "name");
        s.durationMs = lngOf(base, "duration_ms");
        s.extName = "m4a";

        JSONObject rel = track.optJSONObject("related_info");
        if (rel != null) {
            JSONObject album = rel.optJSONObject("album_link");
            if (album != null) {
                s.albumName = strOf(album, "name");
                s.albumId = strOf(album, "id");
            }
            s.artist = joinArtistNames(rel.optJSONArray("artist_links"));
        }

        JSONObject disp = track.optJSONObject("display_info");
        if (disp != null) {
            s.coverUrl = coverUrl(disp.optJSONObject("cover_url"));
        }

        Item qi = new Item();
        qi.song = s;

        JSONObject ci = track.optJSONObject("commerce_info");
        int pay = ci == null ? 0 : integerOf(ci, "payment_type");
        qi.svip = pay == 3;

        JSONObject pi = track.optJSONObject("player_info");
        JSONObject full = pi == null ? null : pi.optJSONObject("full");
        JSONObject vm = full == null ? null : full.optJSONObject("video_model_info");
        String urlInfo = vm == null ? "" : strOf(vm, "url_player_info");
        qi.hasFull = !isEmpty(urlInfo);
        qi.preview = qi.svip || !qi.hasFull;
        s.preview = qi.preview;
        return qi;
    }

    private static String joinArtistNames(JSONArray artists) {
        if (artists == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject a = artists.optJSONObject(i);
            if (a == null) {
                continue;
            }
            String name = strOf(a, "name");
            if (isEmpty(name)) {
                name = strOf(a, "simple_display_name");
            }
            if (isEmpty(name)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('、');
            }
            sb.append(name);
        }
        return sb.toString();
    }

    /** 汽水封面对象 → 可直接给 ImageLoader 的 600x600 图 URL。 */
    private static String coverUrl(JSONObject c) {
        if (c == null) {
            return "";
        }
        String uri = strOf(c, "uri");
        String base = "";
        JSONArray urls = c.optJSONArray("urls");
        if (urls != null && urls.length() > 0) {
            base = urls.optString(0, "");
        }
        if (isEmpty(base)) {
            base = "https://p3-luna.douyinpic.com/img/";
        }
        if (isEmpty(uri)) {
            // urls[0] 已是完整地址时直接返回
            return base.startsWith("http") && !base.endsWith("/") ? base : "";
        }
        if (!base.endsWith("/")) {
            base = base + "/";
        }
        String tpl = strOf(c, "template_prefix");
        if (isEmpty(tpl)) {
            tpl = DEFAULT_COVER_TPL;
        }
        String tplName = tpl.startsWith("tplv-") ? tpl : "tplv-" + tpl;
        return base + uri + "~" + tplName + "-resize:600:600.jpg";
    }

    /** 实际出流时长明显短于声明时长 → 判定试听片（29~60s）。 */
    static boolean isTruncated(long declaredMs, long durationMs) {
        if (durationMs <= 0 || declaredMs <= 0) {
            return false;
        }
        return durationMs * 10L < declaredMs * 8L; // duration < 80% declared
    }

    // ==================== 内部：接口请求 ====================

    private JSONObject fetchSeoTrack(String id) throws KgClient.KgException {
        String url = HOST_H5 + "/luna/h5/seo_track?track_id=" + enc(id) + "&device_platform=web";
        JSONObject root = parse(request("GET", url, null, null));
        JSONObject tp = root.optJSONObject("track_player");
        if (tp == null || isEmpty(strOf(tp, "url_player_info"))) {
            // 错误 id 只返回 {status_code,status_info}，无 track_player
            throw new KgClient.KgException("该歌曲暂无可用音源", false);
        }
        return root;
    }

    /** 带 client_token 的 POST；遇 28001008 自动清 token 重取并重发一次。 */
    private JSONObject platformPost(String path, JSONObject body) throws KgClient.KgException {
        boolean retried = false;
        while (true) {
            String token = clientToken();
            String url = HOST_API + PATH_API + path + "?" + commonQuery();
            Raw raw = request("POST", url, body == null ? "{}" : body.toString(), token);
            JSONObject o = parse(raw);
            int err = integerOf(o, "err_no");
            if (err == 28001008 && !retried) {
                retried = true;
                resetClientToken();
                continue;
            }
            if (err != 0) {
                throw new KgClient.KgException(apiErrMsg(o, err), false);
            }
            return o;
        }
    }

    private static String apiErrMsg(JSONObject o, int err) {
        String msg = strOf(o, "err_msg");
        if (isEmpty(msg)) {
            msg = strOf(o, "status_info");
        }
        if (isEmpty(msg)) {
            msg = strOf(o, "message");
        }
        if (isEmpty(msg)) {
            return "汽水接口异常(" + err + ")";
        }
        return msg + "(" + err + ")";
    }

    private static String clientToken() throws KgClient.KgException {
        String t = sClientToken;
        if (!isEmpty(t)) {
            return t;
        }
        synchronized (TOKEN_LOCK) {
            if (!isEmpty(sClientToken)) {
                return sClientToken;
            }
            sClientToken = fetchClientToken();
            return sClientToken;
        }
    }

    private static String fetchClientToken() throws KgClient.KgException {
        String url = HOST_OPEN + PATH_TOKEN + "?trigger_type=cold_start&" + commonQuery();
        JSONObject o = parse(request("GET", url, null, null));
        String tok = strOf(o, "client_token");
        if (isEmpty(tok)) {
            int err = integerOf(o, "err_no");
            String msg = strOf(o, "err_msg");
            throw new KgClient.KgException(
                    isEmpty(msg) ? "获取客户端令牌失败" + (err != 0 ? "(" + err + ")" : "") : msg, false);
        }
        return tok;
    }

    /** 公共查询参数（顺序无关，服务端都能认）。 */
    private static String commonQuery() {
        StringBuilder sb = new StringBuilder(512);
        addQ(sb, "aid", "765213");
        addQ(sb, "app_id", "765213");
        addQ(sb, "app_name", "byte_autoservice_lite");
        addQ(sb, "version_code", "100010");
        addQ(sb, "version_name", "1.0.10");
        addQ(sb, "channel", "bydSong");
        addQ(sb, "sdk_aid", "753999");
        addQ(sb, "caller_name", "luna_open_sdk");
        addQ(sb, "sdk_version_code", "100000100");
        addQ(sb, "sdk_version_name", "0.0.1");
        addQ(sb, "sdk_channel", "Test");
        addQ(sb, "vehicle_type", "BYD");
        addQ(sb, "device_brand", "BYD");
        addQ(sb, "device_type", "BYD");
        addQ(sb, "device_platform", "android");
        addQ(sb, "resolution", "1920x720");
        addQ(sb, "os_version", "12");
        addQ(sb, "ac", "wifi");
        addQ(sb, "device_id", "1270651532221750165");
        addQ(sb, "did", "1270651532221750165");
        addQ(sb, "iid", "1270651532221750165");
        addQ(sb, "vehicle_id", "qishui-1270651532221750165");
        addQ(sb, "_timestamp", String.valueOf(System.currentTimeMillis() / 1000L));
        addQ(sb, "_nonce", String.valueOf(100000 + RANDOM.nextInt(900000000)));
        return sb.toString();
    }

    private static final java.util.Random RANDOM = new java.util.Random();

    private static void addQ(StringBuilder sb, String k, String v) {
        if (sb.length() > 0) {
            sb.append('&');
        }
        sb.append(enc(k)).append('=').append(enc(v == null ? "" : v));
    }

    // ==================== 内部：HTTP ====================

    private static final class Raw {
        int code;
        byte[] body;
    }

    /**
     * @param accessToken access-token 头；null 不发送（client_token 接口与 seo_track 用）
     */
    private static Raw request(String method, String url, String body, String accessToken)
            throws KgClient.KgException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            if (conn instanceof HttpsURLConnection) {
                enableTls12((HttpsURLConnection) conn);
            }
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            if (!isEmpty(accessToken)) {
                conn.setRequestProperty("access-token", accessToken);
            }
            conn.setRequestProperty("Connection", "close");
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                byte[] bytes = body.getBytes(UTF8);
                conn.setFixedLengthStreamingMode(bytes.length);
                OutputStream os = conn.getOutputStream();
                os.write(bytes);
                os.flush();
                os.close();
            } else if ("POST".equals(method)) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(0);
                OutputStream os = conn.getOutputStream();
                os.close();
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String enc = conn.getContentEncoding();
            if (in != null && enc != null && enc.toLowerCase(Locale.US).indexOf("gzip") >= 0) {
                in = new GZIPInputStream(in);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                in.close();
            }
            Raw raw = new Raw();
            raw.code = code;
            raw.body = bos.toByteArray();
            return raw;
        } catch (Exception e) {
            throw new KgClient.KgException(friendly(e), true);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static JSONObject parse(Raw raw) throws KgClient.KgException {
        String text = raw.body == null ? "" : new String(raw.body, UTF8);
        if (text.length() == 0) {
            throw new KgClient.KgException(
                    raw.code >= 500 ? "服务器繁忙(" + raw.code + ")" : "服务器返回为空", true);
        }
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            if (raw.code >= 500) {
                throw new KgClient.KgException("服务器繁忙(" + raw.code + ")", true);
            }
            throw new KgClient.KgException("响应解析失败", false);
        }
    }

    private static String friendly(Throwable t) {
        String name = t == null ? "" : t.getClass().getSimpleName();
        if (name.contains("Timeout")) {
            return "连接超时，请检查网络后重试";
        }
        if (name.contains("SSL") || name.contains("Handshake") || name.contains("CertPath")) {
            return "网络加密握手失败，当前网络环境可能不支持 HTTPS";
        }
        if (name.contains("UnknownHost") || name.contains("ConnectException")) {
            return "无法连接服务器，请检查网络";
        }
        return "网络异常，请检查网络后重试";
    }

    /** API17 默认只开 TLS1.0，用包装 SSLSocketFactory 显式开 TLS1.1/1.2（保留证书校验）。 */
    private static void enableTls12(final HttpsURLConnection https) {
        try {
            final SSLSocketFactory base = https.getSSLSocketFactory();
            https.setSSLSocketFactory(new SSLSocketFactory() {
                @Override
                public Socket createSocket(Socket s, String host, int port, boolean autoClose)
                        throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(s, host, port, autoClose);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(String host, int port) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
                        throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port, localHost, localPort);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(InetAddress host, int port) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(InetAddress address, int port, InetAddress localAddress,
                                           int localPort) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(address, port, localAddress, localPort);
                    enable(socket);
                    return socket;
                }

                @Override
                public String[] getDefaultCipherSuites() {
                    return base.getDefaultCipherSuites();
                }

                @Override
                public String[] getSupportedCipherSuites() {
                    return base.getSupportedCipherSuites();
                }

                private void enable(SSLSocket socket) {
                    try {
                        socket.setEnabledProtocols(new String[] { "TLSv1.1", "TLSv1.2" });
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    // ==================== 内部：杂项 ====================

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    private static long parseLong(String s) {
        if (s == null || s.length() == 0) {
            return 0L;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** org.json 的 optString 对数字会转字符串，这里显式兼容 Number/字符串/null。 */
    private static String strOf(JSONObject o, String key) {
        if (o == null || key == null) {
            return "";
        }
        try {
            Object v = o.opt(key);
            if (v == null || v == JSONObject.NULL) {
                return "";
            }
            if (v instanceof String) {
                String s = (String) v;
                return "null".equals(s) ? "" : s;
            }
            if (v instanceof Number || v instanceof Boolean) {
                return String.valueOf(v);
            }
            return "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static long lngOf(JSONObject o, String key) {
        if (o == null || key == null) {
            return 0L;
        }
        try {
            Object v = o.opt(key);
            if (v instanceof Number) {
                return ((Number) v).longValue();
            }
            if (v instanceof String) {
                return Long.parseLong(((String) v).trim());
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static int integerOf(JSONObject o, String key) {
        return (int) lngOf(o, key);
    }

    private static boolean isEmpty(String s) {
        return s == null || s.length() == 0;
    }
}
