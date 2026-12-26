package com.beibei.kgmusic.net;

import android.content.Context;
import android.content.SharedPreferences;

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
import java.util.Random;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 网易云音乐直连客户端（第四音源 WY）：从贝贝音乐 V1.15 的 Kotlin 版 NcmClient 移植为纯 Java，
 * 去掉 Kotlin/AndroidX 依赖，只保留 KWKG 需要的只读能力 + 扫码登录。
 *
 * 协议与实测要点（2026-12-26 本机复测）：
 * 1. eapi：AES-128-ECB + MD5 摘要，路径 /eapi/ 算签名时换成 /api/；
 *    payload 原样 JSON 参与 md5，所以字段顺序不影响校验。取流走 interface3，其余走 interface。
 * 2. 扫码登录（PC 客户端 eapi + type=3，打 interfacepc）：先 unikey 再轮询 client/login；
 *    803 时从 Set-Cookie 里取 MUSIC_U / __csrf 拼成整条 Cookie 持久化。
 * 3. 取流两轮：先带登录 cookie，再免登录。每档候选 URL 都必须先过 stagefright UA 探活——
 *    签名链接对 stagefright 系列 UA 一律 403，而系统 MediaPlayer 只能发这个 UA，
 *    不预检就会永久停在「正在缓冲」。免登录链接无签名，探活 200/206 才交给播放器。
 * 4. 搜索/歌手/专辑/歌单/歌词/榜单/精品歌单/推荐歌单/新歌都能匿名使用；
 *    每日推荐与「我的歌单」需要登录 cookie。歌单详情先拿 tracks，缺的用 trackIds 分批
 *    （每批 150）走 /eapi/v3/song/detail 补齐，避免大歌单一次解析超大 JSON。
 * 5. 仅用 API 17 可用能力：无 java.util.Base64 / StandardCharsets / lambda / java.time；
 *    HTTPS 用包装 SSLSocketFactory 显式开 TLS1.1/1.2（保留证书校验）。
 * 6. 登录态与设备指纹存独立 SharedPreferences(kamusic_wy)；未 init（桌面冒烟）时退化为内存态。
 */
public final class WyDirect {

    // ==================== 常量 ====================

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Random RANDOM = new Random();

    private static final String SP_NAME = "kamusic_wy";
    private static final String K_COOKIE = "cookie";
    private static final String K_DEVICE = "device_id";
    private static final String K_NMTID = "nmtid";
    private static final String K_UID = "uid";
    private static final String K_NICK = "nickname";
    private static final String K_AVATAR = "avatar";

    // 设备指纹：对齐旧版（弥音 PC 客户端形态），不用 "pyncm!" 之类一眼假的值
    private static final int FP_DEVICE_LEN = 52;
    private static final int FP_NMTID_LEN = 32;
    private static final String FP_APPVER = "3.0.18.203152";
    private static final String FP_OSVER = "Microsoft-Windows-10-Professional-build-22631-64bit";
    private static final String FP_VERSIONCODE = "3001800";
    private static final String FP_CHANNEL = "netease";

    private static final String BASE_URL = "https://music.163.com";
    private static final String API_URL = "https://interface.music.163.com";
    private static final String INTERFACE3_URL = "https://interface3.music.163.com";
    private static final String INTERFACE_PC_URL = "https://interfacepc.music.163.com";

    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String PC_UA =
            "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 Chrome/91.0.4472.164 NeteaseMusicDesktop/3.1.29.205117";
    /** 系统 MediaPlayer 实际发出的 UA 形态；探活必须与播放器一致。 */
    private static final String PLAYER_UA = "stagefright/1.2 (Linux;Android 9)";

    // PC 扫码协议固定头（对齐旧版 QrLoginProtocol）
    private static final String PC_OSVER = "Microsoft-Windows-10-Professional-build-19045-64bit";
    private static final String PC_APPVER = "3.1.17.204416";
    private static final String PC_VERSIONCODE = "140";
    private static final String PC_RESOLUTION = "1920x1080";
    private static final String PC_CHANNEL = "netease";
    private static final String QR_PREFIX = "https://music.163.com/login?codekey=";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 15000;

    // ==================== 登录态 / 设备指纹（静态，跨实例共享） ====================

    private static SharedPreferences prefs;
    private static volatile String cookie = "";
    private static volatile long myUid = 0L;
    private static volatile String nickname = "";
    private static volatile String avatar = "";
    private static volatile String sDeviceId = "";
    private static volatile String sNmtid = "";

    public WyDirect() {
    }

    /** 在 KaApp.onCreate 里调一次；未调用时（桌面冒烟）使用内存态。 */
    public static void init(Context ctx) {
        if (prefs != null || ctx == null) {
            return;
        }
        try {
            prefs = ctx.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
            cookie = prefs.getString(K_COOKIE, "");
            myUid = prefs.getLong(K_UID, 0L);
            nickname = prefs.getString(K_NICK, "");
            avatar = prefs.getString(K_AVATAR, "");
            sDeviceId = prefs.getString(K_DEVICE, "");
            sNmtid = prefs.getString(K_NMTID, "");
        } catch (Throwable ignored) {
        }
    }

    public static boolean isLoggedIn() {
        return cookie != null && cookie.contains("MUSIC_U=");
    }

    public static String cookie() {
        return cookie == null ? "" : cookie;
    }

    public static long uid() {
        return myUid;
    }

    public static String nickname() {
        return nickname == null ? "" : nickname;
    }

    public static String avatar() {
        return avatar == null ? "" : avatar;
    }

    public static void saveCookie(String newCookie) {
        cookie = newCookie == null ? "" : newCookie.trim();
        if (prefs != null) {
            prefs.edit().putString(K_COOKIE, cookie).apply();
        }
    }

    public static void clearCookie() {
        cookie = "";
        myUid = 0L;
        nickname = "";
        avatar = "";
        if (prefs != null) {
            prefs.edit().remove(K_COOKIE).remove(K_UID).remove(K_NICK).remove(K_AVATAR).apply();
        }
    }

    private static void saveProfile(long uid, String nick, String av) {
        myUid = uid;
        nickname = nick == null ? "" : nick;
        avatar = av == null ? "" : av;
        if (prefs != null) {
            prefs.edit().putLong(K_UID, myUid).putString(K_NICK, nickname)
                    .putString(K_AVATAR, avatar).apply();
        }
    }

    /** 52 位大写随机十六进制 deviceId（持久化，刷新指纹时才换）。 */
    private static String getDeviceId() {
        String saved = sDeviceId;
        if (saved != null && saved.length() == FP_DEVICE_LEN && isHex(saved, true)) {
            return saved;
        }
        String id = randomHex(FP_DEVICE_LEN, true);
        sDeviceId = id;
        if (prefs != null) {
            prefs.edit().putString(K_DEVICE, id).apply();
        }
        return id;
    }

    /** 32 位小写 nmtid，随 deviceId 一起生成。 */
    private static String getNmtid() {
        String saved = sNmtid;
        if (saved != null && saved.length() == FP_NMTID_LEN && isHex(saved, false)) {
            return saved;
        }
        String id = randomHex(FP_NMTID_LEN, false);
        sNmtid = id;
        if (prefs != null) {
            prefs.edit().putString(K_NMTID, id).apply();
        }
        return id;
    }

    private static String randomHex(int len, boolean upper) {
        String chars = upper ? "0123456789ABCDEF" : "0123456789abcdef";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(chars.charAt(RANDOM.nextInt(16)));
        }
        return sb.toString();
    }

    private static boolean isHex(String s, boolean upper) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex || (upper && c >= 'a' && c <= 'f')) {
                return false;
            }
        }
        return true;
    }

    /** 取流反复 403 / 扫码被风控时刷新一套新指纹；返回新 deviceId 前 8 位。 */
    public static String refreshDeviceFingerprint() {
        String id = randomHex(FP_DEVICE_LEN, true);
        String nm = randomHex(FP_NMTID_LEN, false);
        sDeviceId = id;
        sNmtid = nm;
        if (prefs != null) {
            prefs.edit().putString(K_DEVICE, id).putString(K_NMTID, nm).apply();
        }
        return id.substring(0, 8);
    }

    public static String deviceIdShort() {
        return getDeviceId().substring(0, 8);
    }

    private static String deviceFingerprintCookie() {
        return "os=pc; appver=" + FP_APPVER + "; channel=" + FP_CHANNEL + "; osver=" + FP_OSVER
                + "; deviceId=" + getDeviceId() + "; NMTID=" + getNmtid();
    }

    /** 登录 cookie + 指纹合并；overrideBase 为 null 用全局 cookie，空串表示强制免登录。 */
    private static String mergedCookie(String overrideBase) {
        String base = overrideBase != null ? overrideBase : cookie;
        String fp = deviceFingerprintCookie();
        if (isEmpty(base)) {
            return fp;
        }
        return base + "; " + fp;
    }

    // ==================== 扫码登录 ====================

    /** @return {unikey, 二维码内容}；失败抛 KgException。 */
    public String[] loginQrKey() throws KgClient.KgException {
        JSONObject fields = new JSONObject();
        try {
            fields.put("type", 3);
        } catch (JSONException ignored) {
        }
        Raw raw = eapiPostPcRaw("/api/login/qrcode/unikey", fields);
        JSONObject j = parseObj(raw);
        if (j.optInt("code", -1) != 200) {
            throw new KgClient.KgException("获取网易云二维码失败(" + j.optInt("code", -1) + ")", false);
        }
        String unikey = optStr(j, "unikey");
        if (isEmpty(unikey)) {
            throw new KgClient.KgException("获取网易云二维码失败：响应无 unikey", false);
        }
        return new String[] { unikey, QR_PREFIX + unikey };
    }

    public static final class QrState {
        /** 800 过期 / 801 待扫码 / 802 待确认 / 803 登录成功 / -462·8821 风控 / -1 请求失败 */
        public int code = -1;
        /** 仅 803 时有值：整条 Cookie（含 MUSIC_U 与 __csrf）。 */
        public String cookie = "";
    }

    public QrState checkLoginQr(String unikey) {
        QrState st = new QrState();
        if (isEmpty(unikey)) {
            return st;
        }
        try {
            JSONObject fields = new JSONObject();
            fields.put("key", unikey);
            fields.put("type", 3);
            Raw raw = eapiPostPcRaw("/api/login/qrcode/client/login", fields);
            String text = raw.body == null ? "" : new String(raw.body, UTF8);
            JSONObject j = new JSONObject(text);
            st.code = j.optInt("code", -1);
            if (st.code == 803) {
                st.cookie = extractSessionCookie(raw.setCookies);
            }
        } catch (Throwable ignored) {
        }
        return st;
    }

    /** 从 Set-Cookie 头里拼出整条 Cookie；没有 MUSIC_U 返回空串。 */
    private static String extractSessionCookie(List<String> setCookies) {
        if (setCookies == null || setCookies.isEmpty()) {
            return "";
        }
        LinkedHashMap<String, String> jar = new LinkedHashMap<String, String>();
        Pattern combined = Pattern.compile(",\\s*(?=[A-Za-z0-9_\\-]+=)");
        for (String header : setCookies) {
            if (header == null) {
                continue;
            }
            String[] lines = combined.split(header);
            for (String line : lines) {
                String[] parts = line.split(";");
                for (String part : parts) {
                    String kv = part.trim();
                    int eq = kv.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String name = kv.substring(0, eq).trim();
                    String value = kv.substring(eq + 1).trim();
                    if (name.length() == 0 || value.length() == 0) {
                        continue;
                    }
                    jar.put(name, value);
                }
            }
        }
        if (isEmpty(jar.get("MUSIC_U"))) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    public static final class Profile {
        public long uid;
        public String nickname = "";
        public String avatarUrl = "";
    }

    /** 拉当前账号资料并写回内存/落盘；未登录返回 null。 */
    public Profile fetchProfile() throws KgClient.KgException {
        if (!isLoggedIn()) {
            return null;
        }
        JSONObject j = eapiPost("/eapi/w/nuser/account/get", new JSONObject(), false, null);
        JSONObject account = j.optJSONObject("account");
        JSONObject profile = j.optJSONObject("profile");
        long uid = profile != null ? profile.optLong("userId", 0L) : 0L;
        if (uid <= 0L && account != null) {
            uid = account.optLong("id", 0L);
        }
        if (uid <= 0L) {
            return null;
        }
        String nick = profile != null ? optStr(profile, "nickname") : "";
        if (isEmpty(nick) && account != null) {
            nick = optStr(account, "userName");
        }
        String av = profile != null ? optStr(profile, "avatarUrl") : "";
        if (isEmpty(av) && account != null) {
            av = optStr(account, "avatarUrl");
        }
        Profile p = new Profile();
        p.uid = uid;
        p.nickname = isEmpty(nick) ? "网易云用户" : nick;
        p.avatarUrl = av;
        saveProfile(p.uid, p.nickname, p.avatarUrl);
        return p;
    }

    // ==================== 轻量模型 ====================

    public static final class PlaylistLite {
        public String id = "";
        public String name = "";
        public String coverUrl = "";
        public String nickname = "";
        public String description = "";
        public int trackCount = 0;
    }

    public static final class HitLite {
        public String id = "";
        public String name = "";
        public String subtitle = "";
        public String coverUrl = "";
    }

    public static final class RankLite {
        public String id = "";
        public String name = "";
        public String coverUrl = "";
        public String updateFrequency = "";
        public int trackCount = 0;
    }

    // ==================== 搜索 ====================

    public List<Song> searchSongs(String keyword, int limit) throws KgClient.KgException {
        List<Song> out = new ArrayList<Song>();
        if (isEmpty(keyword)) {
            return out;
        }
        JSONObject j = cloudSearch(keyword, "1", clamp(limit, 1, 50));
        JSONArray arr = pathArr(j, "result", "songs");
        return parseV3Array(arr);
    }

    public List<HitLite> searchArtists(String keyword, int limit) throws KgClient.KgException {
        List<HitLite> out = new ArrayList<HitLite>();
        if (isEmpty(keyword)) {
            return out;
        }
        JSONObject j = cloudSearch(keyword, "100", clamp(limit, 1, 30));
        JSONArray arr = pathArr(j, "result", "artists");
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = optStr(o, "id");
            String name = optStr(o, "name");
            if (isEmpty(id) || isEmpty(name)) {
                continue;
            }
            HitLite h = new HitLite();
            h.id = id;
            h.name = name;
            h.subtitle = "歌手";
            h.coverUrl = optStr(o, "picUrl");
            out.add(h);
        }
        return out;
    }

    public List<HitLite> searchAlbums(String keyword, int limit) throws KgClient.KgException {
        List<HitLite> out = new ArrayList<HitLite>();
        if (isEmpty(keyword)) {
            return out;
        }
        JSONObject j = cloudSearch(keyword, "10", clamp(limit, 1, 30));
        JSONArray arr = pathArr(j, "result", "albums");
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = optStr(o, "id");
            String name = optStr(o, "name");
            if (isEmpty(id) || isEmpty(name)) {
                continue;
            }
            HitLite h = new HitLite();
            h.id = id;
            h.name = name;
            JSONObject artist = o.optJSONObject("artist");
            String an = artist != null ? optStr(artist, "name") : "";
            h.subtitle = isEmpty(an) ? "专辑" : an;
            h.coverUrl = optStr(o, "picUrl");
            out.add(h);
        }
        return out;
    }

    public List<PlaylistLite> searchPlaylists(String keyword, int limit) throws KgClient.KgException {
        List<PlaylistLite> out = new ArrayList<PlaylistLite>();
        if (isEmpty(keyword)) {
            return out;
        }
        JSONObject j = cloudSearch(keyword, "1000", clamp(limit, 1, 30));
        JSONArray arr = pathArr(j, "result", "playlists");
        return parsePlaylistArray(arr);
    }

    private JSONObject cloudSearch(String keyword, String type, int limit) throws KgClient.KgException {
        LinkedHashMap<String, String> form = new LinkedHashMap<String, String>();
        form.put("s", keyword.trim());
        form.put("type", type);
        form.put("limit", String.valueOf(limit));
        return formPostJson(BASE_URL + "/api/cloudsearch/pc", form, null);
    }

    /** 热搜词：匿名 GET /api/hotsearchlist/get → data[].searchWord。 */
    public List<String[]> searchHot() throws KgClient.KgException {
        List<String[]> out = new ArrayList<String[]>();
        JSONObject j = getJson(BASE_URL + "/api/hotsearchlist/get", false);
        JSONArray arr = j.optJSONArray("data");
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length() && out.size() < 14; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String word = optStr(o, "searchWord");
            if (isEmpty(word)) {
                continue;
            }
            String reason = optStr(o, "content");
            out.add(new String[] { word, isEmpty(reason) ? "网易热搜" : reason });
        }
        return out;
    }

    // ==================== 首页内容：每日推荐 / 新歌 / 歌单 / 榜单 ====================

    /** 每日推荐：需登录；未登录返回空列表。 */
    public List<Song> dailyRecommendSongs() throws KgClient.KgException {
        if (!isLoggedIn()) {
            return new ArrayList<Song>();
        }
        JSONObject j = eapiPost("/eapi/v2/discovery/recommend/songs", new JSONObject(), false, null);
        JSONArray arr = j.optJSONArray("recommend");
        if (arr == null) {
            arr = j.optJSONArray("data");
        }
        if (arr == null) {
            JSONObject data = j.optJSONObject("data");
            if (data != null) {
                arr = data.optJSONArray("dailySongs");
                if (arr == null) {
                    arr = data.optJSONArray("songs");
                }
            }
        }
        return parseV3Array(arr);
    }

    /** 推荐新歌（匿名可用，未登录时当首页「每日推荐」兜底）。 */
    public List<Song> newsongs(int limit) throws KgClient.KgException {
        JSONObject j = getJson(BASE_URL + "/api/personalized/newsong?limit=" + clamp(limit, 1, 50), false);
        JSONArray arr = j.optJSONArray("result");
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject nested = item.optJSONObject("song");
            Song s = parseLegacySong(nested != null ? nested : item);
            if (s == null) {
                continue;
            }
            if (isEmpty(s.coverUrl)) {
                s.coverUrl = optStr(item, "picUrl");
            }
            out.add(s);
        }
        return out;
    }

    /** 推荐歌单：匿名可用（带登录 cookie 会返回空，所以强制不带 Cookie）。 */
    public List<PlaylistLite> personalizedPlaylists(int limit) throws KgClient.KgException {
        JSONObject j = getJson(BASE_URL + "/api/personalized/playlist?limit=" + clamp(limit, 1, 50), false);
        return parsePlaylistArray(j.optJSONArray("result"));
    }

    /** 精品歌单（对应首页「精品歌单」一行）。 */
    public List<PlaylistLite> highQualityPlaylists(int limit) throws KgClient.KgException {
        String url = BASE_URL + "/api/playlist/highquality/list?limit=" + clamp(limit, 1, 50)
                + "&cat=" + enc("全部");
        JSONObject j = getJson(url, false);
        return parsePlaylistArray(j.optJSONArray("playlists"));
    }

    /** 当前账号歌单（含「我喜欢的音乐」与收藏的歌单；需登录）。 */
    public List<PlaylistLite> userPlaylists() throws KgClient.KgException {
        if (!isLoggedIn()) {
            return new ArrayList<PlaylistLite>();
        }
        long uid = myUid;
        if (uid <= 0L) {
            Profile p = fetchProfile();
            uid = p == null ? 0L : p.uid;
        }
        if (uid <= 0L) {
            return new ArrayList<PlaylistLite>();
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("uid", String.valueOf(uid));
            payload.put("limit", "100");
            payload.put("offset", "0");
            payload.put("includeVideo", "false");
        } catch (JSONException ignored) {
        }
        JSONObject j = eapiPost("/eapi/user/playlist", payload, false, null);
        return parsePlaylistArray(j.optJSONArray("playlist"));
    }

    /** 所有榜单（飙升榜/新歌榜/热歌榜/原创榜 + 更多）。 */
    public List<RankLite> topLists() throws KgClient.KgException {
        JSONObject j = getJson(BASE_URL + "/api/toplist", false);
        return parseRankArray(j.optJSONArray("list"));
    }

    /** 拆出来便于验证：榜单条目字段映射（id/name/coverImgUrl/updateFrequency/trackCount）。 */
    public static List<RankLite> parseRankArray(JSONArray arr) {
        List<RankLite> out = new ArrayList<RankLite>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = optStr(o, "id");
            String name = optStr(o, "name");
            if (isEmpty(id) || isEmpty(name)) {
                continue;
            }
            RankLite r = new RankLite();
            r.id = id;
            r.name = name;
            r.coverUrl = optStr(o, "coverImgUrl");
            r.updateFrequency = optStr(o, "updateFrequency");
            r.trackCount = o.optInt("trackCount", 0);
            out.add(r);
        }
        return out;
    }

    private List<PlaylistLite> parsePlaylistArray(JSONArray arr) {
        List<PlaylistLite> out = new ArrayList<PlaylistLite>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = optStr(o, "id");
            String name = optStr(o, "name");
            if (isEmpty(id) || isEmpty(name)) {
                continue;
            }
            PlaylistLite p = new PlaylistLite();
            p.id = id;
            p.name = name;
            String cover = optStr(o, "coverImgUrl");
            if (isEmpty(cover)) {
                cover = optStr(o, "picUrl");
            }
            if (isEmpty(cover)) {
                cover = optStr(o, "cover");
            }
            p.coverUrl = cover;
            p.trackCount = o.optInt("trackCount", o.optInt("tc", 0));
            JSONObject creator = o.optJSONObject("creator");
            p.nickname = creator != null ? optStr(creator, "nickname") : "";
            p.description = optStr(o, "description");
            out.add(p);
        }
        return out;
    }

    // ==================== 歌单 / 榜单 / 专辑 / 歌手曲目 ====================

    /**
     * 歌单曲目：v6 详情先拿 tracks，再用 trackIds 里缺的 id 分批走 v3 详情补齐。
     * maxTracks 默认 500（车机内存有限，不无限拉）。
     */
    public List<Song> playlistSongs(String playlistId, int maxTracks) throws KgClient.KgException {
        if (isEmpty(playlistId)) {
            return new ArrayList<Song>();
        }
        int cap = maxTracks <= 0 ? 500 : maxTracks;
        JSONObject payload = new JSONObject();
        try {
            payload.put("id", playlistId);
            payload.put("n", String.valueOf(cap));
            payload.put("s", "0");
        } catch (JSONException ignored) {
        }
        JSONObject j = eapiPost("/eapi/v6/playlist/detail", payload, false, null);
        if (j.optInt("code", -1) != 200) {
            return new ArrayList<Song>();
        }
        JSONObject pl = j.optJSONObject("playlist");
        if (pl == null) {
            return new ArrayList<Song>();
        }
        LinkedHashMap<String, Song> map = new LinkedHashMap<String, Song>();
        JSONArray tracks = pl.optJSONArray("tracks");
        if (tracks != null) {
            for (int i = 0; i < tracks.length(); i++) {
                Song s = parseV3Song(tracks.optJSONObject(i));
                if (s != null) {
                    map.put(s.hash, s);
                }
            }
        }
        JSONArray trackIds = pl.optJSONArray("trackIds");
        if (trackIds == null || trackIds.length() == 0) {
            return new ArrayList<Song>(map.values());
        }
        List<String> allIds = new ArrayList<String>();
        int n = Math.min(trackIds.length(), cap);
        for (int i = 0; i < n; i++) {
            JSONObject t = trackIds.optJSONObject(i);
            if (t == null) {
                continue;
            }
            String id = optStr(t, "id");
            if (!isEmpty(id)) {
                allIds.add(id);
            }
        }
        List<String> missing = new ArrayList<String>();
        for (String id : allIds) {
            if (!map.containsKey(id)) {
                missing.add(id);
            }
        }
        for (int start = 0; start < missing.size(); start += 150) {
            List<String> batch = missing.subList(start, Math.min(start + 150, missing.size()));
            for (Song s : fetchSongDetails(batch)) {
                if (s != null) {
                    map.put(s.hash, s);
                }
            }
        }
        List<Song> out = new ArrayList<Song>(allIds.size());
        for (String id : allIds) {
            Song s = map.get(id);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    /** 批量歌曲详情（v3 格式），最多 150 一批。 */
    private List<Song> fetchSongDetails(List<String> ids) throws KgClient.KgException {
        List<Song> out = new ArrayList<Song>();
        if (ids == null || ids.isEmpty()) {
            return out;
        }
        JSONArray c = new JSONArray();
        for (String id : ids) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", Long.parseLong(id));
            } catch (Exception e) {
                continue;
            }
            c.put(o);
        }
        JSONObject payload = new JSONObject();
        try {
            payload.put("c", c.toString());
        } catch (JSONException ignored) {
        }
        JSONObject j = eapiPost("/eapi/v3/song/detail", payload, false, null);
        return parseV3Array(j.optJSONArray("songs"));
    }

    /** 专辑曲目：/api/v1/album/{id}（匿名可用，返回 v3 歌曲字段）。 */
    public List<Song> albumSongs(String albumId) throws KgClient.KgException {
        if (isEmpty(albumId)) {
            return new ArrayList<Song>();
        }
        JSONObject j = getJson(BASE_URL + "/api/v1/album/" + enc(albumId), false);
        return parseV3Array(j.optJSONArray("songs"));
    }

    /** 歌手热门 50 首：POST /api/artist/top/song?id=。 */
    public List<Song> artistTopSongs(String artistId) throws KgClient.KgException {
        if (isEmpty(artistId)) {
            return new ArrayList<Song>();
        }
        LinkedHashMap<String, String> form = new LinkedHashMap<String, String>();
        form.put("id", artistId);
        JSONObject j = formPostJson(BASE_URL + "/api/artist/top/song", form, null);
        return parseV3Array(j.optJSONArray("songs"));
    }

    /** 歌词：/api/song/lyric → lrc.lyric 明文 LRC。 */
    public String lyrics(String songId) throws KgClient.KgException {
        if (isEmpty(songId)) {
            return "";
        }
        LinkedHashMap<String, String> form = new LinkedHashMap<String, String>();
        form.put("id", songId);
        form.put("lv", "-1");
        form.put("tv", "-1");
        form.put("kv", "0");
        JSONObject j = formPostJson(BASE_URL + "/api/song/lyric", form, null);
        JSONObject lrc = j.optJSONObject("lrc");
        return lrc == null ? "" : optStr(lrc, "lyric");
    }

    // ==================== 取流（两轮 + 探活） ====================

    /**
     * 取可播 URL；失败返回 null。
     * 顺序：登录态各档 → 免登录各档；每档 URL 先过 stagefright UA 探活，探不通就换下一个。
     * quality 由播放层传 "320"/"128"：320 走 exhigh→higher→standard，128 直接 standard。
     */
    public String[] songUrls(String songId, String quality) throws KgClient.KgException {
        if (isEmpty(songId)) {
            return null;
        }
        String[] ladder = "128".equals(quality)
                ? new String[] { "standard" }
                : new String[] { "exhigh", "higher", "standard" };
        boolean[] passes = isLoggedIn() ? new boolean[] { true, false } : new boolean[] { false };
        JSONObject header = new JSONObject();
        try {
            header.put("osver", FP_OSVER);
            header.put("deviceId", getDeviceId());
            header.put("os", "pc");
            header.put("appver", FP_APPVER);
            header.put("versioncode", FP_VERSIONCODE);
            header.put("channel", FP_CHANNEL);
            header.put("requestId", System.currentTimeMillis() + "_" + pad4(RANDOM.nextInt(1000)));
        } catch (JSONException ignored) {
        }
        for (boolean withCookie : passes) {
            for (String level : ladder) {
                JSONObject payload = new JSONObject();
                try {
                    payload.put("ids", "[" + songId + "]");
                    payload.put("level", level);
                    payload.put("encodeType", "mp3");
                    payload.put("header", header.toString());
                } catch (JSONException ignored) {
                }
                JSONObject json;
                try {
                    Raw raw = eapiPostRaw("/eapi/song/enhance/player/url/v1", payload, true,
                            withCookie ? null : "");
                    json = parseObj(raw);
                } catch (KgClient.KgException e) {
                    continue;
                }
                JSONArray data = json.optJSONArray("data");
                if (data == null || data.length() == 0) {
                    continue;
                }
                JSONObject item = data.optJSONObject(0);
                if (item == null) {
                    continue;
                }
                if (item.optInt("code", 200) != 200) {
                    continue;
                }
                String url = optStr(item, "url");
                if (isEmpty(url)) {
                    continue;
                }
                String playable = probePlayable(url);
                if (isEmpty(playable)) {
                    continue;
                }
                return new String[] { playable };
            }
        }
        return null;
    }

    /** 模拟系统 MediaPlayer 探活：stagefright UA + Range，先 https 再原始 scheme。 */
    private static String probePlayable(String rawUrl) {
        if (isEmpty(rawUrl)) {
            return null;
        }
        String lower = rawUrl.toLowerCase(Locale.US);
        String httpsUrl = lower.startsWith("http://") ? "https://" + rawUrl.substring(7) : rawUrl;
        String[] cands = httpsUrl.equals(rawUrl) ? new String[] { rawUrl }
                : new String[] { httpsUrl, rawUrl };
        for (String cand : cands) {
            for (int attempt = 0; attempt < 2; attempt++) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(cand).openConnection();
                    if (conn instanceof HttpsURLConnection) {
                        enableTls12((HttpsURLConnection) conn);
                    }
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(4000);
                    conn.setReadTimeout(5000);
                    conn.setRequestProperty("User-Agent", PLAYER_UA);
                    if (attempt == 0) {
                        conn.setRequestProperty("Range", "bytes=0-");
                    }
                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        InputStream in = conn.getInputStream();
                        int first = in.read();
                        try {
                            in.close();
                        } catch (Exception ignored) {
                        }
                        if (first >= 0) {
                            return cand;
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) {
                        conn.disconnect();
                    }
                }
            }
        }
        return null;
    }

    // ==================== JSON 解析 ====================

    private static List<Song> parseV3Array(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            Song s = parseV3Song(arr.optJSONObject(i));
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    /** v3 形态（搜索 / 歌单 / 专辑 / 榜单）：ar[]、al{}、dt；兼容老字段 artists[]/album{}/duration。 */
    private static Song parseV3Song(JSONObject o) {
        if (o == null) {
            return null;
        }
        long id = o.optLong("id", 0L);
        if (id <= 0L) {
            return null;
        }
        JSONArray ar = o.optJSONArray("ar");
        if (ar == null) {
            ar = o.optJSONArray("artists");
        }
        StringBuilder artists = new StringBuilder();
        if (ar != null) {
            for (int i = 0; i < ar.length(); i++) {
                JSONObject a = ar.optJSONObject(i);
                String name = a == null ? "" : optStr(a, "name");
                if (isEmpty(name)) {
                    continue;
                }
                if (artists.length() > 0) {
                    artists.append(" / ");
                }
                artists.append(name);
            }
        }
        JSONObject al = o.optJSONObject("al");
        if (al == null) {
            al = o.optJSONObject("album");
        }
        Song s = new Song();
        s.hash = String.valueOf(id);
        s.title = optStr(o, "name");
        if (isEmpty(s.title)) {
            s.title = "未知歌曲";
        }
        s.artist = artists.length() == 0 ? "未知歌手" : artists.toString();
        s.albumName = al == null ? "" : optStr(al, "name");
        s.coverUrl = al == null ? "" : optStr(al, "picUrl");
        long dt = o.optLong("dt", 0L);
        if (dt <= 0L) {
            dt = o.optLong("duration", 0L);
        }
        if (dt <= 0L) {
            dt = o.optLong("l", 0L);
        }
        s.durationMs = dt;
        long alId = al == null ? 0L : al.optLong("id", 0L);
        if (alId > 0L) {
            s.albumId = String.valueOf(alId);
        }
        s.source = Song.SRC_NETEASE;
        s.extName = "mp3";
        return s;
    }

    /** 老形态歌曲（新歌推荐 result[].song）：artists[]、album{}、duration。 */
    private static Song parseLegacySong(JSONObject o) {
        if (o == null) {
            return null;
        }
        long id = o.optLong("id", 0L);
        if (id <= 0L) {
            return null;
        }
        JSONArray ar = o.optJSONArray("artists");
        if (ar == null) {
            ar = o.optJSONArray("ar");
        }
        StringBuilder artists = new StringBuilder();
        if (ar != null) {
            for (int i = 0; i < ar.length(); i++) {
                JSONObject a = ar.optJSONObject(i);
                String name = a == null ? "" : optStr(a, "name");
                if (isEmpty(name)) {
                    continue;
                }
                if (artists.length() > 0) {
                    artists.append(" / ");
                }
                artists.append(name);
            }
        }
        JSONObject al = o.optJSONObject("album");
        if (al == null) {
            al = o.optJSONObject("al");
        }
        Song s = new Song();
        s.hash = String.valueOf(id);
        s.title = optStr(o, "name");
        if (isEmpty(s.title)) {
            s.title = "未知歌曲";
        }
        s.artist = artists.length() == 0 ? "未知歌手" : artists.toString();
        s.albumName = al == null ? "" : optStr(al, "name");
        s.coverUrl = al == null ? "" : optStr(al, "picUrl");
        long dt = o.optLong("duration", 0L);
        if (dt <= 0L) {
            dt = o.optLong("dt", 0L);
        }
        s.durationMs = dt;
        s.source = Song.SRC_NETEASE;
        s.extName = "mp3";
        return s;
    }

    private static JSONObject pathObj(JSONObject root, String... keys) {
        JSONObject cur = root;
        for (String k : keys) {
            if (cur == null) {
                return null;
            }
            cur = cur.optJSONObject(k);
        }
        return cur;
    }

    private static JSONArray pathArr(JSONObject root, String... keys) {
        JSONObject cur = root;
        for (int i = 0; i < keys.length - 1; i++) {
            if (cur == null) {
                return null;
            }
            cur = cur.optJSONObject(keys[i]);
        }
        return cur == null ? null : cur.optJSONArray(keys[keys.length - 1]);
    }

    private static String optStr(JSONObject o, String key) {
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

    // ==================== 底层 HTTP / 加密 ====================

    private static final class Raw {
        int code;
        byte[] body;
        List<String> setCookies = new ArrayList<String>();
    }

    /** eapi 参数加密：AES-128-ECB + MD5 摘要，返回十六进制串。 */
    private static String eapiEncrypt(String fullUrl, JSONObject payload) throws KgClient.KgException {
        String path;
        try {
            path = new URL(fullUrl).getPath().replace("/eapi/", "/api/");
        } catch (Exception e) {
            throw new KgClient.KgException("地址异常", false);
        }
        String json = payload.toString();
        String signStr = "nobody" + path + "use" + json + "md5forencrypt";
        String digest = md5Hex(signStr);
        String raw = path + "-36cd479b6b5-" + json + "-36cd479b6b5-" + digest;
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec("e82ckenh8dichen8".getBytes(UTF8), "AES"));
            return toHex(cipher.doFinal(raw.getBytes(UTF8)));
        } catch (Exception e) {
            throw new KgClient.KgException("加密失败", false);
        }
    }

    private static String md5Hex(String input) throws KgClient.KgException {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            return toHex(md.digest(input.getBytes(UTF8)));
        } catch (Exception e) {
            throw new KgClient.KgException("摘要失败", false);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private static Raw eapiPostRaw(String path, JSONObject payload, boolean useInterface3,
                                   String cookieOverride) throws KgClient.KgException {
        String full = (useInterface3 ? INTERFACE3_URL : API_URL) + path;
        String enc = eapiEncrypt(full, payload);
        String body;
        try {
            body = "params=" + URLEncoder.encode(enc, "UTF-8");
        } catch (Exception e) {
            throw new KgClient.KgException("参数编码失败", false);
        }
        return executeFormPost(full, body, WEB_UA, "https://music.163.com/",
                mergedCookie(cookieOverride));
    }

    private static JSONObject eapiPost(String path, JSONObject payload, boolean useInterface3,
                                       String cookieOverride) throws KgClient.KgException {
        return parseObj(eapiPostRaw(path, payload, useInterface3, cookieOverride));
    }

    /** 扫码登录专用：打 interfacepc，头里带 PC 客户端字段，cookie 用同样字段拼。 */
    private static Raw eapiPostPcRaw(String path, JSONObject fields) throws KgClient.KgException {
        long now = System.currentTimeMillis();
        JSONObject header = new JSONObject();
        JSONObject payload = new JSONObject();
        try {
            header.put("osver", PC_OSVER);
            header.put("deviceId", getDeviceId());
            header.put("os", "pc");
            header.put("appver", PC_APPVER);
            header.put("versioncode", PC_VERSIONCODE);
            header.put("mobilename", "");
            header.put("buildver", String.valueOf(now / 1000L));
            header.put("resolution", PC_RESOLUTION);
            header.put("__csrf", "");
            header.put("channel", PC_CHANNEL);
            header.put("requestId", now + "_" + pad4(RANDOM.nextInt(1000)));
            java.util.Iterator<String> it = fields.keys();
            while (it.hasNext()) {
                String k = it.next();
                payload.put(k, fields.opt(k));
            }
            payload.put("e_r", false);
            payload.put("header", header);
        } catch (JSONException ignored) {
        }
        String rel = path;
        if (rel.startsWith("/api/")) {
            rel = rel.substring(4);
        }
        String full = INTERFACE_PC_URL + "/eapi" + rel;
        String enc = eapiEncrypt(full, payload);
        String body;
        try {
            body = "params=" + URLEncoder.encode(enc, "UTF-8");
        } catch (Exception e) {
            throw new KgClient.KgException("参数编码失败", false);
        }
        StringBuilder cookieHdr = new StringBuilder();
        java.util.Iterator<String> hit = header.keys();
        while (hit.hasNext()) {
            String k = hit.next();
            if (cookieHdr.length() > 0) {
                cookieHdr.append("; ");
            }
            cookieHdr.append(encodeComponent(k)).append('=')
                    .append(encodeComponent(optStr(header, k)));
        }
        return executeFormPost(full, body, PC_UA, null, cookieHdr.toString());
    }

    private static JSONObject formPostJson(String url, LinkedHashMap<String, String> form,
                                           String cookieOverride) throws KgClient.KgException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        }
        Raw raw = executeFormPost(url, sb.toString(), WEB_UA, "https://music.163.com/",
                mergedCookie(cookieOverride));
        return parseObj(raw);
    }

    private static JSONObject getJson(String url, boolean withCookie) throws KgClient.KgException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            if (conn instanceof HttpsURLConnection) {
                enableTls12((HttpsURLConnection) conn);
            }
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", WEB_UA);
            conn.setRequestProperty("Referer", "https://music.163.com/");
            if (withCookie) {
                conn.setRequestProperty("Cookie", mergedCookie(null));
            }
            conn.setRequestProperty("Connection", "close");
            return parseObj(readResponse(conn));
        } catch (KgClient.KgException e) {
            throw e;
        } catch (Exception e) {
            throw new KgClient.KgException(friendly(e), true);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static Raw executeFormPost(String urlStr, String encodedBody, String ua,
                                       String referer, String cookieHdr) throws KgClient.KgException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            if (conn instanceof HttpsURLConnection) {
                enableTls12((HttpsURLConnection) conn);
            }
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
            conn.setRequestProperty("User-Agent", ua);
            if (!isEmpty(referer)) {
                conn.setRequestProperty("Referer", referer);
            }
            if (!isEmpty(cookieHdr)) {
                conn.setRequestProperty("Cookie", cookieHdr);
            }
            conn.setRequestProperty("Connection", "close");
            byte[] bytes = encodedBody.getBytes(UTF8);
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = conn.getOutputStream();
            os.write(bytes);
            os.flush();
            os.close();
            return readResponse(conn);
        } catch (KgClient.KgException e) {
            throw e;
        } catch (Exception e) {
            throw new KgClient.KgException(friendly(e), true);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static Raw readResponse(HttpURLConnection conn) throws KgClient.KgException {
        Raw raw = new Raw();
        try {
            raw.code = conn.getResponseCode();
            InputStream in = raw.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String enc = conn.getContentEncoding();
            if (in != null && enc != null && enc.toLowerCase(Locale.US).contains("gzip")) {
                in = new GZIPInputStream(in);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            raw.body = bos.toByteArray();
            Map<String, List<String>> headers = conn.getHeaderFields();
            if (headers != null) {
                for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie")
                            && e.getValue() != null) {
                        for (String v : e.getValue()) {
                            if (v != null) {
                                raw.setCookies.add(v);
                            }
                        }
                    }
                }
            }
            return raw;
        } catch (IOException e) {
            throw new KgClient.KgException(friendly(e), true);
        }
    }

    private static JSONObject parseObj(Raw raw) throws KgClient.KgException {
        String text = raw == null || raw.body == null ? "" : new String(raw.body, UTF8);
        if (text.length() == 0) {
            throw new KgClient.KgException(
                    raw != null && raw.code >= 500 ? "网易云服务器繁忙(" + raw.code + ")" : "服务器返回为空", true);
        }
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            throw new KgClient.KgException(raw != null && raw.code >= 500
                    ? "网易云服务器繁忙(" + raw.code + ")" : "响应解析失败", false);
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
            return "无法连接网易云服务器，请检查网络";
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

    // ==================== 杂项 ====================

    private static final String UNRESERVED =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()";

    /** RFC3986 百分号编码（扫码 cookie 头用，空格编成 %20 而不是 +）。 */
    private static String encodeComponent(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        byte[] bytes = value.getBytes(UTF8);
        for (byte b : bytes) {
            int code = b & 0xFF;
            if (code < 0x80 && UNRESERVED.indexOf((char) code) >= 0) {
                sb.append((char) code);
            } else {
                sb.append('%');
                sb.append("0123456789ABCDEF".charAt(code >>> 4));
                sb.append("0123456789ABCDEF".charAt(code & 0x0F));
            }
        }
        return sb.toString();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    private static String pad4(int v) {
        String s = String.valueOf(v);
        while (s.length() < 4) {
            s = "0" + s;
        }
        return s;
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static boolean isEmpty(String s) {
        return s == null || s.length() == 0;
    }
}
