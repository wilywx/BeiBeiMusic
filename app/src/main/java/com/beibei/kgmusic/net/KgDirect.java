package com.beibei.kgmusic.net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 酷狗概念版（lite，appid 3116）App 端直连客户端，不依赖任何第三方代理（hoilai 等）。
 *
 * 与 KgApi 现有 KG 分支方法契约一一对应（同名同参同返回类型），接入时只需把 KgApi 的
 * KG 分支从 KgClient 切到 KgDirect 即可；KW 相关逻辑不受影响。
 *
 * 实现要点（均已在 2026-12-26 Go/No-Go 6/6 及全接口实测通过）：
 * 1. 固定设备参数：GUID / DEV / MAC / MID 固定（服务端下发的取流 URL 含 ap3116_us<uid>_）
 * 2. Android 签名：signature = MD5(盐 + 排序后的 k=v 串 + body + 盐)，lite 盐见 SALT
 * 3. 登录态：token / t1 / userid 由外部注入（setCredential），请求自动带 query + Cookie；
 *    遇到 20017/20018（登录信息失效）自动调 /v5/login_by_token 刷新 t1/token 并重试一次
 * 4. /login/token 的 p3 固定用 P3_KEY/P3_IV；params/pk/secu_params 用随机 key 派生；
 *    新 t1 在响应顶层 data.t1（160 位），secu_params 解密只含 {"token":"..."}
 * 5. 取流 /v5/url 必须带 signature，且 hash 与 signKey 都用小写
 * 6. 20028 风控开关：命中后 lastErrorCode=20028；autoDisableOn20028 为 true 时把 enabled 置 false，
 *    纯直连版不再回落 hoilai：autoDisableOn20028 默认 false
 * 7. 仅用 API 17 可用能力：自实现 Base64、AES/CBC/PKCS5Padding、BigInteger raw RSA / PKCS#1 v1.5、
 *    TLSv1.2 显式启用；不使用 java.util.Base64 / RSA OAEP / java.time
 *
 * 未覆盖：reportListenTime() 对应 CSCC 听歌时长上报（RSA/AES/GZIP 多段报文），留待第二阶段；
 *         签到 131001（时长未满）依赖该上报。
 */
public final class KgDirect {

    // ==================== 常量（lite 概念版） ====================

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static final int APPID = 3116;
    private static final int CLIENTVER = 11440;
    /** lite Android 签名盐 */
    private static final String SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA";
    /** Web 签名盐（扫码 key / check 用） */
    private static final String WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt";
    /** signKey 盐（lite） */
    private static final String SIGN_KEY_SALT = "185672dd44712f60bb1736df5a377e82";
    /** 固定设备参数：不随机，保证跨端/跨次请求指纹一致 */
    private static final String GUID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String GUID_HEX = md5Hex(GUID);
    private static final String MID = new BigInteger(md5Hex(GUID_HEX), 16).toString(10);
    private static final String DEV = "BEIBEIAP01";
    private static final String MAC = "02:00:00:00:00:00";
    private static final String UA = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi";
    private static final String LOGIN_UA = "Android16-1070-11440-130-0-LOGIN-wifi";
    /**
     * 概念版 RSA 公钥（SPKI DER Base64，1024-bit）。用于登录 pk 与歌单删除的 p 字段。
     */
    private static final String LITE_PUB_B64 =
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01r"
            + "BbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFV"
            + "xtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6if"
            + "SioBszvb3QiwIDAQAB";

    /** login_by_token 的 p3 固定 key/iv（错误地用随机 key 会 20018） */
    private static final String P3_KEY = "c24f74ca2820225badc01946dba4fdf7";
    private static final String P3_IV = "adc01946dba4fdf7";
    private static final String T1_KEY = "5e4ef500e9597fe004bd09a46d8add98";
    private static final String T1_IV = "04bd09a46d8add98";
    private static final String T2_KEY = "fd14b35e3f81af3817a20ae7adae7020";
    private static final String T2_IV = "17a20ae7adae7020";

    private static final String HOST_GATEWAY = "https://gateway.kugou.com";
    private static final String HOST_OPENAPI = "https://openapi.kugou.com";
    private static final String HOST_LOGIN = "http://login.user.kugou.com";
    private static final String HOST_LOGIN_RETRY = "https://loginserviceretry.kugou.com";
    private static final String HOST_LOGIN_USER = "https://login-user.kugou.com";
    private static final String HOST_LYRICS = "https://lyrics.kugou.com";
    private static final String HOST_VIP = "https://kugouvip.kugou.com";

    // ==================== 开关（20028 兜底） ====================

    /**
     * 直连开关（纯直连版恒为 true，无代理回落）。
     * 命中 20028 且 autoDisableOn20028=true 时会被自动置 false。
     */
    public static volatile boolean enabled = true;
    /** 纯直连模式：20028 不再自动关闭直连（无 hoilai 代理可回落） */
    public static volatile boolean autoDisableOn20028 = false;
    /** 最近一次业务错误码（用于诊断，尤其是 20028） */
    public static volatile int lastErrorCode = 0;

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean v) {
        enabled = v;
    }

    // ==================== 登录态注入 ====================

    /** t1/token 刷新后的落盘回调（由接入方写入 Prefs） */
    public interface CredentialSink {
        void onCredentialUpdated(String token, String t1, String userId);
    }

    private static volatile String mToken = "";
    private static volatile String mT1 = "";
    private static volatile String mUserId = "";
    private static volatile CredentialSink mSink;
    private static final Object REFRESH_LOCK = new Object();

    /** 注入登录态（App 启动/登录成功/导入登录码后调用，可重复覆盖） */
    public static void setCredential(String token, String t1, String userId) {
        mToken = nz(token);
        mT1 = nz(t1);
        mUserId = nz(userId);
    }

    public static void setCredentialSink(CredentialSink sink) {
        mSink = sink;
    }

    public static String getToken() {
        return mToken;
    }

    public static String getT1() {
        return mT1;
    }

    public static String getUserId() {
        return mUserId;
    }

    // ==================== 登录 ====================

    /** 二维码 key（返回体扁平化：qrcode / qrcode_img 在顶层） */
    public JSONObject qrKey() throws KgClient.KgException {
        long nowSec = System.currentTimeMillis() / 1000;
        Map<String, String> q = defaults(nowSec);
        q.put("appid", "1001");
        q.put("type", "1");
        q.put("plat", "4");
        q.put("qrcode_txt", "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=" + APPID + "&");
        q.put("srcappid", "2919");
        q.put("signature", webSign(q, ""));
        Raw raw = http("GET", HOST_LOGIN_USER + "/v2/qrcode", q, null, null, null);
        JSONObject body = parseObj(raw);
        JSONObject data = body.optJSONObject("data");
        if (data != null) {
            putIfMissing(data, "status", body.opt("status"));
            return data;
        }
        return body;
    }

    /** 扫码状态轮询（data 扁平化：status=0/1/2/4，4 时带 token/userid/nickname） */
    public JSONObject qrCheck(String key) throws KgClient.KgException {
        Map<String, String> q = defaults(System.currentTimeMillis() / 1000);
        q.put("plat", "4");
        q.put("appid", String.valueOf(APPID));
        q.put("srcappid", "2919");
        q.put("qrcode", key == null ? "" : key);
        q.put("dev", DEV);
        q.put("signature", webSign(q, ""));
        Raw raw = http("GET", HOST_LOGIN_USER + "/v2/get_userinfo_qrcode", q, null, null, null);
        JSONObject body = parseObj(raw);
        JSONObject data = body.optJSONObject("data");
        if (data != null) {
            putIfMissing(data, "status", body.opt("status"));
            return data;
        }
        return body;
    }

    /** 发送短信验证码 */
    public JSONObject captchaSent(String mobile) throws KgClient.KgException {
        String body = "{\"businessid\":5,\"mobile\":\"" + jesc(mobile == null ? "" : mobile) + "\",\"plat\":3}";
        return doAndroid("POST", HOST_LOGIN, "/v7/send_mobile_code", null, body, null, null,
                "application/json", UA);
    }

    /** 手机号验证码登录（返回扁平化：token / t1 / userid / nickname；多账号时带 requiresUserSelection） */
    public JSONObject loginCellphone(String mobile, String code, String userId)
            throws KgClient.KgException {
        String m = mobile == null ? "" : mobile;
        String c = code == null ? "" : code;
        long now = System.currentTimeMillis();
        String[] enc = aesAuto("{\"mobile\":\"" + jesc(m) + "\",\"code\":\"" + jesc(c) + "\"}");
        String masked = m.length() >= 11
                ? m.substring(0, 2) + "*****" + m.substring(10, 11) : m;
        String te1 = aesEncHex("|" + now, T1_KEY, T1_IV);
        String te2 = aesEncHex(GUID_HEX + "|0f607264fc6318a92b9e13c65db7cd3c|" + MAC + "|" + DEV
                + "|" + now, T2_KEY, T2_IV);
        String key32 = md5Hex(enc[1]);
        String pk = rsaRawEncHex("{\"clienttime_ms\":" + now + ",\"key\":\"" + enc[1] + "\"}")
                .toUpperCase(Locale.US);
        StringBuilder b = new StringBuilder();
        b.append("{\"plat\":1,\"support_multi\":1,\"t1\":\"").append(te1)
                .append("\",\"t2\":\"").append(te2)
                .append("\",\"clienttime_ms\":").append(now)
                .append(",\"mobile\":\"").append(jesc(masked))
                .append("\",\"key\":\"").append(signParamsKey(String.valueOf(now)))
                .append("\",\"pk\":\"").append(pk)
                .append("\",\"params\":\"").append(enc[0]).append("\"");
        if (!isEmpty(userId)) {
            b.append(",\"userid\":\"").append(jesc(userId)).append("\"");
        }
        b.append(",\"dfid\":\"-\",\"dev\":\"").append(DEV).append("\",\"gitversion\":\"5f0b7c4\"}");
        String body = b.toString();
        Map<String, String> h = new HashMap<String, String>();
        h.put("support-calm", "1");
        h.put("Content-Type", "application/json");
        Map<String, String> q = defaults(now / 1000);
        q.put("signature", androidSign(q, body));
        Raw raw = http("POST", HOST_LOGIN_RETRY + "/v7/login_by_verifycode", q, body, h, LOGIN_UA);
        JSONObject r = parseObj(raw);
        JSONObject out = flattenData(r);
        if ((int) lng(r, "status") == 1) {
            JSONObject data = r.optJSONObject("data");
            String token = data == null ? "" : nz(data.optString("token", ""));
            String secu = data == null ? "" : nz(data.optString("secu_params", ""));
            if (!isEmpty(secu)) {
                try {
                    String plain = aesDecHex(secu, key32, key32.substring(16));
                    if (plain.trim().startsWith("{")) {
                        JSONObject dec = new JSONObject(plain);
                        Iterator<String> it = dec.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            out.put(k, dec.opt(k));
                        }
                        String dt = dec.optString("token", "");
                        if (!isEmpty(dt)) token = dt;
                    } else if (isEmpty(token)) {
                        token = plain.trim();
                    }
                } catch (Exception ignored) {
                }
            }
            if (isEmpty(token) && data != null) {
                token = nz(data.optString("token", ""));
            }
            if (!isEmpty(token)) {
                putQuiet(out, "token", token);
            }
            if (data != null) {
                String nt1 = nz(data.optString("t1", ""));
                if (!isEmpty(nt1)) {
                    putQuiet(out, "t1", nt1);
                }
                String nuid = nz(data.optString("userid", ""));
                if (!isEmpty(nuid)) {
                    putQuiet(out, "userid", nuid);
                }
            }
            if (!isEmpty(userId) && isEmpty(str(out, "userid"))) {
                putQuiet(out, "userid", userId);
            }
            // 多账号：Kugou 若返回 accounts 列表，转成 LoginActivity 期望的协议
            JSONArray accounts = data == null ? null : data.optJSONArray("accounts");
            if (accounts != null && accounts.length() > 0 && isEmpty(token)) {
                JSONArray arr = new JSONArray();
                for (int i = 0; i < accounts.length(); i++) {
                    JSONObject a = accounts.optJSONObject(i);
                    if (a == null) {
                        continue;
                    }
                    JSONObject o = new JSONObject();
                    try {
                        o.put("userId", str(a, "userid", "userId", "uid"));
                        o.put("nickname", str(a, "nickname", "name"));
                    } catch (JSONException ignored) {
                    }
                    arr.put(o);
                }
                putQuiet(out, "requiresUserSelection", Boolean.TRUE);
                putQuiet(out, "accounts", arr);
            }
        }
        return out;
    }

    /**
     * 用 token 换正式会话（并刷新 t1）。成功后会同步更新内存登录态并触发 CredentialSink。
     * 返回体顶层带 token / t1 / userid / nickname 等字段。
     */
    public JSONObject loginToken(String token, String userId) throws KgClient.KgException {
        if (isEmpty(token)) {
            throw new KgClient.KgException("token 为空", false);
        }
        synchronized (REFRESH_LOCK) {
            String oldT1 = token.equals(mToken) ? mT1 : "";
            String uid = isEmpty(userId) ? mUserId : userId;
            return loginByTokenRaw(token, oldT1, uid);
        }
    }

    /** 与 KgApi.looksLoggedIn 同义：返回体顶层有非空 token 即视为登录态有效 */
    public static boolean looksLoggedIn(JSONObject resp) {
        return resp != null && !isEmpty(nz(resp.optString("token", "")));
    }

    /**
     * t1 过期/登录信息失效时自动刷新：用当前 token 调 /v5/login_by_token 换新 t1/token。
     * 返回刷新后的扁平会话对象；失败抛 KgException。
     */
    public JSONObject refreshSession() throws KgClient.KgException {
        synchronized (REFRESH_LOCK) {
            if (isEmpty(mToken) || isEmpty(mUserId)) {
                throw new KgClient.KgException("未登录，无法刷新登录态", false);
            }
            return loginByTokenRaw(mToken, mT1, mUserId);
        }
    }

    private JSONObject loginByTokenRaw(String token, String oldT1, String uid)
            throws KgClient.KgException {
        long now = System.currentTimeMillis();
        String nowSec = String.valueOf(now / 1000);
        String[] ep = aesAuto("{}");
        String epKey = ep[1];
        String key32 = md5Hex(epKey);
        String iv16 = key32.substring(16);
        // p3 固定 key/iv；params/pk/secu_params 用随机 key（key32/iv16）
        String p3 = aesEncHex("{\"clienttime\":" + nowSec + ",\"token\":\"" + jesc(token) + "\"}",
                P3_KEY, P3_IV);
        String pk = rsaRawEncHex("{\"clienttime_ms\":" + now + ",\"key\":\"" + epKey + "\"}");
        String te1 = aesEncHex((oldT1 == null ? "" : oldT1) + "|" + now, T1_KEY, T1_IV);
        String te2 = aesEncHex(GUID_HEX + "|0f607264fc6318a92b9e13c65db7cd3c|" + MAC + "|" + DEV
                + "|" + now, T2_KEY, T2_IV);
        String body = "{\"dfid\":\"-\",\"p3\":\"" + p3 + "\",\"plat\":1,\"t1\":\"" + te1
                + "\",\"t2\":\"" + te2 + "\",\"t3\":\"MCwwLDAsMCwwLDAsMCwwLDA=\",\"pk\":\""
                + pk + "\",\"params\":\"" + ep[0] + "\",\"userid\":\"" + jesc(uid)
                + "\",\"clienttime_ms\":" + now + ",\"dev\":\"" + DEV + "\"}";
        Map<String, String> q = defaults(now / 1000);
        q.put("token", token);
        q.put("userid", uid);
        q.put("signature", androidSign(q, body));
        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", "application/json");
        Raw raw = http("POST", HOST_LOGIN + "/v5/login_by_token", q, body, h, null);
        JSONObject r = parseObj(raw);
        if ((int) lng(r, "status") != 1) {
            throw new KgClient.KgException("登录态刷新失败(" + errCodeOf(r) + ")", false);
        }
        JSONObject data = r.optJSONObject("data");
        if (data == null) {
            data = new JSONObject();
        }
        String newToken = "";
        String secu = nz(data.optString("secu_params", ""));
        if (!isEmpty(secu)) {
            try {
                String plain = aesDecHex(secu, key32, iv16);
                if (plain.trim().startsWith("{")) {
                    JSONObject dec = new JSONObject(plain);
                    String t = dec.optString("token", "");
                    if (!isEmpty(t)) {
                        newToken = t;
                    }
                } else if (!isEmpty(plain)) {
                    newToken = plain.trim();
                }
            } catch (Exception ignored) {
            }
        }
        if (isEmpty(newToken)) {
            newToken = nz(data.optString("token", ""));
        }
        if (isEmpty(newToken)) {
            newToken = token;
        }
        // 新 t1 在响应顶层 data.t1（160 位），不在 secu_params 里
        String newT1 = nz(data.optString("t1", ""));
        String newUid = nz(data.optString("userid", ""));
        if (isEmpty(newUid)) {
            newUid = uid;
        }
        mToken = newToken;
        mT1 = newT1;
        mUserId = newUid;
        CredentialSink sink = mSink;
        if (sink != null) {
            try {
                sink.onCredentialUpdated(newToken, newT1, newUid);
            } catch (Throwable ignored) {
            }
        }
        JSONObject out = flattenData(r);
        putQuiet(out, "token", newToken);
        putQuiet(out, "t1", newT1);
        putQuiet(out, "userid", newUid);
        return out;
    }

    // ==================== 签到 / 时长 ====================

    /** 领取每日 VIP（领一天）；参数按 KgApi 现有契约，返回扁平结果（ad_vip_num / recharge_hours / error_code 等） */
    public JSONObject signIn() throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("source_id", "90139");
        p.put("receive_day", todayCst());
        JSONObject r = callAndroid("POST", HOST_GATEWAY, "/youth/v1/recharge/receive_vip_listen_song",
                p, null, null, null, "application/x-www-form-urlencoded", null);
        return flattenData(r);
    }

    /** 升级 VIP 奖励（听歌时长升级），返回扁平结果 */
    public JSONObject signUpgrade() throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("kugouid", isEmpty(mUserId) ? "0" : mUserId);
        p.put("ad_type", "1");
        JSONObject r = callAndroid("POST", HOST_GATEWAY, "/youth/v1/listen_song/upgrade_vip_reward",
                p, null, null, null, "application/x-www-form-urlencoded", null);
        return flattenData(r);
    }

    /**
     * 听歌时长上报：KG 这一版暂为空实现。CSCC 上报协议（RSA/AES/GZIP + 多段报文）留待第二阶段，
     * 签到 131001（听歌时长未满）依赖该上报，接入后签到即可自然通过。
     */
    public void reportListenTime() throws KgClient.KgException {
    }

    // ==================== 内容（18 个读接口） ====================

    /** 每日推荐歌曲 */
    public List<Song> recommendSongs() throws KgClient.KgException {
        String body = "{\"platform\":\"android\",\"userid\":" + userIdJsonLiteral() + "}";
        JSONObject r = callAndroid("POST", HOST_GATEWAY, "/everyday_song_recommend", null, body,
                "everydayrec.service.kugou.com", null, "application/json", null);
        JSONObject data = r.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("song_list");
        return songsFromRecommend(list);
    }

    /** 单曲搜索（type 为空/song 走 /v2/search/song；其他类型走 /v1/search/{type}，字段不匹配时返回空列表） */
    public List<Song> search(String keywords, int page, int pagesize, String type)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("keyword", keywords == null ? "" : keywords);
        p.put("page", String.valueOf(page));
        p.put("pagesize", String.valueOf(pagesize));
        p.put("platform", "AndroidFilter");
        p.put("iscorrection", "1");
        JSONObject r;
        if ("album".equals(type) || "author".equals(type) || "special".equals(type)
                || "mv".equals(type) || "lyric".equals(type)) {
            p.put("albumhide", "0");
            p.put("nocollect", "0");
            r = apiGet(HOST_GATEWAY, "/v1/search/" + type, p, "complexsearch.kugou.com", null);
        } else {
            p.put("privilegefilter", "0");
            p.put("area_code", "1");
            p.put("dopicfull", "1");
            p.put("clientver", "201");
            r = apiGet(HOST_GATEWAY, "/v2/search/song", p, "complexsearch.kugou.com", null);
        }
        if ((int) lng(r, "status") != 1) {
            return new ArrayList<Song>();
        }
        JSONObject data = r.optJSONObject("data");
        JSONArray lists = data == null ? null : data.optJSONArray("lists");
        return songsFromSearch(lists);
    }

    /** 热搜（按分组展开：[keyword, reason]） */
    public List<String[]> searchHot() throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("navid", "1");
        p.put("plat", "2");
        JSONObject r = apiGet(HOST_GATEWAY, "/api/v3/search/hot_tab", p, "msearch.kugou.com", null);
        List<String[]> out = new ArrayList<String[]>();
        JSONObject data = r.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("list");
        if (list == null) {
            return out;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject group = list.optJSONObject(i);
            if (group == null) {
                continue;
            }
            JSONArray kws = group.optJSONArray("keywords");
            if (kws == null) {
                continue;
            }
            for (int j = 0; j < kws.length(); j++) {
                JSONObject kw = kws.optJSONObject(j);
                if (kw == null) {
                    continue;
                }
                String word = str(kw, "keyword");
                if (!isEmpty(word)) {
                    out.add(new String[] { word, str(kw, "reason") });
                }
            }
        }
        return out;
    }

    /** 单曲 + 歌手合并搜索（KG 仅单曲，与 KgApi 现有行为一致） */
    public List<KgApi.SearchHit> searchMerged(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        List<Song> songs = search(keywords, page, pagesize, "song");
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        for (Song s : songs) {
            KgApi.SearchHit h = new KgApi.SearchHit();
            h.kind = KgApi.SearchHit.KIND_SONG;
            h.title = s.title;
            h.subtitle = s.artist;
            h.coverUrl = s.coverUrl;
            h.song = s;
            out.add(h);
        }
        return out;
    }

    /** 歌手搜索（独立页签，id 可直接喂 artistAudios） */
    public List<KgApi.SearchHit> searchArtists(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("keyword", keywords == null ? "" : keywords);
        p.put("page", String.valueOf(page));
        p.put("pagesize", String.valueOf(pagesize));
        p.put("platform", "AndroidFilter");
        p.put("iscorrection", "1");
        p.put("albumhide", "0");
        p.put("nocollect", "0");
        JSONObject r = apiGet(HOST_GATEWAY, "/v1/search/author", p, "complexsearch.kugou.com", null);
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        JSONObject data = r.optJSONObject("data");
        JSONArray lists = data == null ? null : data.optJSONArray("lists");
        if (lists != null) {
            for (int i = 0; i < lists.length(); i++) {
                JSONObject o = lists.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String id = str(o, "AuthorId");
                String name = str(o, "AuthorName");
                if (isEmpty(id) || isEmpty(name) || !seen.add(id)) {
                    continue;
                }
                KgApi.SearchHit h = new KgApi.SearchHit();
                h.kind = KgApi.SearchHit.KIND_ARTIST;
                h.id = id;
                h.title = name;
                h.subtitle = "歌手";
                h.badge = "歌手";
                h.coverUrl = Song.cover400(str(o, "Avatar"));
                out.add(h);
            }
        }
        if (!out.isEmpty()) {
            return out;
        }
        // 兜底：与 KgApi 原逻辑一致，从单曲结果 Singers 去重聚合
        return artistsFromSongSearch(keywords, page, Math.max(pagesize, 50));
    }

    /** 专辑搜索（独立页签，id 可直接喂 albumSongs） */
    public List<KgApi.SearchHit> searchAlbums(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("keyword", keywords == null ? "" : keywords);
        p.put("page", String.valueOf(page));
        p.put("pagesize", String.valueOf(pagesize));
        p.put("platform", "AndroidFilter");
        p.put("iscorrection", "1");
        p.put("category", "1");
        p.put("sorttype", "0");
        p.put("searchsong", "0");
        p.put("clientver", "201");
        JSONObject r = apiGet(HOST_GATEWAY, "/v1/search/album", p, "complexsearch.kugou.com", null);
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        JSONObject data = r.optJSONObject("data");
        JSONArray lists = data == null ? null : data.optJSONArray("lists");
        if (lists == null) {
            return out;
        }
        for (int i = 0; i < lists.length(); i++) {
            JSONObject o = lists.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = str(o, "albumid");
            String name = str(o, "albumname");
            if (isEmpty(id) || isEmpty(name) || !seen.add(id)) {
                continue;
            }
            KgApi.SearchHit h = new KgApi.SearchHit();
            h.kind = KgApi.SearchHit.KIND_ALBUM;
            h.id = id;
            h.title = name;
            h.subtitle = str(o, "singer");
            h.badge = "专辑";
            String img = str(o, "img").replace("/240/", "/400/");
            h.coverUrl = Song.cover400(img);
            out.add(h);
        }
        return out;
    }

    /** 歌单搜索（/v1/search/special）：gid 即 global_collection_id，可直接喂 playlistTracksPage */
    public List<KgApi.Playlist> searchPlaylists(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("keyword", keywords == null ? "" : keywords);
        p.put("page", String.valueOf(page));
        p.put("pagesize", String.valueOf(pagesize));
        p.put("platform", "AndroidFilter");
        p.put("iscorrection", "1");
        p.put("albumhide", "0");
        p.put("nocollect", "0");
        p.put("clientver", "201");
        JSONObject r = apiGet(HOST_GATEWAY, "/v1/search/special", p, "complexsearch.kugou.com", null);
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        JSONObject data = r.optJSONObject("data");
        JSONArray lists = data == null ? null : data.optJSONArray("lists");
        if (lists == null) {
            return out;
        }
        for (int i = 0; i < lists.length(); i++) {
            JSONObject o = lists.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String gid = str(o, "gid", "global_collection_id");
            String name = str(o, "specialname", "name");
            if (isEmpty(gid) || isEmpty(name)) {
                continue;
            }
            KgApi.Playlist pl = new KgApi.Playlist();
            pl.specialId = str(o, "specialid");
            pl.gcid = gid;
            pl.name = name;
            pl.nickname = str(o, "nickname");
            pl.intro = str(o, "intro");
            pl.trackCount = (int) lng(o, "song_count", "songcount", "count");
            pl.playCount = lng(o, "total_play_count", "play_count", "playcount");
            pl.collectCount = lng(o, "collect_count", "collectcount");
            pl.coverUrl = Song.cover400(str(o, "img", "flexible_cover", "cover"));
            out.add(pl);
        }
        return out;
    }

    /** 热门歌单 */
    public List<KgApi.Playlist> topPlaylists(int page, int pagesize)
            throws KgClient.KgException {
        long ct = System.currentTimeMillis() / 1000;
        String ctStr = String.valueOf(ct);
        String body = "{\"appid\":" + APPID + ",\"mid\":\"" + MID + "\",\"clientver\":" + CLIENTVER
                + ",\"platform\":\"android\",\"clienttime\":\"" + ctStr
                + "\",\"userid\":" + userIdJsonLiteral() + ",\"module_id\":1,\"page\":" + page
                + ",\"pagesize\":" + pagesize + ",\"key\":\"" + signParamsKey(ctStr)
                + "\",\"special_recommend\":{\"withtag\":1,\"withsong\":1,\"sort\":1,\"ugc\":1,"
                + "\"is_selected\":0,\"withrecommend\":1,\"area_code\":1,\"categoryid\":0},"
                + "\"req_multi\":1,\"retrun_min\":5,\"return_special_falg\":1}";
        JSONObject r = callAndroid("POST", HOST_GATEWAY, "/v2/special_recommend", null, body,
                "specialrec.service.kugou.com", null, "application/json", null);
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        JSONObject data = r.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("special_list");
        if (list == null) {
            return out;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            if (o == null) {
                continue;
            }
            KgApi.Playlist p = new KgApi.Playlist();
            p.specialId = str(o, "specialid");
            p.gcid = str(o, "global_collection_id");
            p.name = str(o, "specialname", "name");
            p.nickname = str(o, "nickname");
            p.playCount = lng(o, "play_count");
            p.collectCount = lng(o, "collectcount");
            p.intro = str(o, "intro");
            p.coverUrl = Song.cover400(str(o, "flexible_cover", "cover"));
            out.add(p);
        }
        return out;
    }

    /** 推荐歌单（与 KgApi 现有 KG 行为一致：热门歌单首页） */
    public List<KgApi.Playlist> recommendPlaylists() throws KgClient.KgException {
        return topPlaylists(1, 30);
    }

    /** VIP 歌单（与 KgApi 现有 KG 行为一致：热门歌单） */
    public List<KgApi.Playlist> vipPlaylists(int page, int pagesize) throws KgClient.KgException {
        return topPlaylists(page, pagesize);
    }

    /** 歌单详情（返回原始体，并把 data[0] 同步一份到顶层 info） */
    public JSONObject playlistDetail(String gcid) throws KgClient.KgException {
        String body = "{\"data\":[{\"global_collection_id\":\"" + jesc(gcid == null ? "" : gcid)
                + "\"}],\"userid\":" + (isEmpty(mUserId) ? "0" : userIdJsonLiteral())
                + ",\"token\":\"" + jesc(mToken) + "\"}";
        JSONObject r = apiPost(HOST_GATEWAY, "/v3/get_list_info", null, body,
                "pubsongs.kugou.com", null, "application/json");
        JSONArray data = r.optJSONArray("data");
        if (data != null && data.length() > 0) {
            JSONObject first = data.optJSONObject(0);
            if (first != null && !r.has("info")) {
                putQuiet(r, "info", first);
            }
        }
        return r;
    }

    /** 歌单曲目列表 */
    public List<Song> playlistTracks(String gcid, int page, int pagesize)
            throws KgClient.KgException {
        return playlistTracksPage(gcid, page, pagesize).songs;
    }

    /** 歌单曲目分页（songs + hasMore + total） */
    public KgApi.TrackPage playlistTracksPage(String gcid, int page, int pagesize)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("area_code", "1");
        p.put("begin_idx", String.valueOf((page - 1) * pagesize));
        p.put("plat", "1");
        p.put("type", "1");
        p.put("mode", "1");
        p.put("personal_switch", "1");
        p.put("extend_fields", "abtags,hot_cmt,popularization");
        p.put("pagesize", String.valueOf(pagesize));
        p.put("global_collection_id", gcid == null ? "" : gcid);
        JSONObject r = apiGet(HOST_GATEWAY, "/pubsongs/v2/get_other_list_file_nofilt", p, null, null);
        KgApi.TrackPage tp = new KgApi.TrackPage();
        JSONObject data = r.optJSONObject("data");
        JSONArray songs = data == null ? null : data.optJSONArray("songs");
        tp.songs = songsFromPlaylistTrack(songs);
        int raw = songs == null ? 0 : songs.length();
        tp.hasMore = raw >= pagesize;
        tp.total = data == null ? 0 : integer(data, "count");
        return tp;
    }

    /** 我的歌单（失败返回空列表，与 KgApi 现有行为一致） */
    public List<KgApi.Playlist> myPlaylists() throws KgClient.KgException {
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        if (isEmpty(mToken) || isEmpty(mUserId)) {
            return out;
        }
        try {
            Map<String, String> p = new HashMap<String, String>();
            p.put("plat", "1");
            p.put("userid", mUserId);
            p.put("token", mToken);
            String body = "{\"userid\":\"" + jesc(mUserId) + "\",\"token\":\"" + jesc(mToken)
                    + "\",\"total_ver\":979,\"type\":2,\"page\":1,\"pagesize\":100}";
            JSONObject r = apiPost(HOST_GATEWAY, "/v7/get_all_list", p, body,
                    "cloudlist.service.kugou.com", null, "application/json");
            JSONObject data = r.optJSONObject("data");
            JSONArray info = data == null ? null : data.optJSONArray("info");
            if (info == null) {
                return out;
            }
            for (int i = 0; i < info.length(); i++) {
                JSONObject o = info.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                KgApi.Playlist pl = new KgApi.Playlist();
                pl.specialId = str(o, "listid");
                String cg = str(o, "list_create_gid");
                pl.gcid = isEmpty(cg) ? str(o, "global_collection_id") : cg;
                pl.name = str(o, "name");
                pl.trackCount = integer(o, "count");
                pl.coverUrl = Song.cover400(str(o, "pic", "cover"));
                out.add(pl);
            }
        } catch (KgClient.KgException e) {
            return out;
        }
        return out;
    }

    /** 排行榜列表 */
    public List<KgApi.Rank> rankList() throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("plat", "2");
        p.put("withsong", "1");
        p.put("parentid", "0");
        JSONObject r = apiGet(HOST_GATEWAY, "/ocean/v6/rank/list", p, null, null);
        List<KgApi.Rank> out = new ArrayList<KgApi.Rank>();
        JSONObject data = r.optJSONObject("data");
        JSONArray info = data == null ? null : data.optJSONArray("info");
        if (info == null) {
            return out;
        }
        for (int i = 0; i < info.length(); i++) {
            JSONObject o = info.optJSONObject(i);
            if (o == null) {
                continue;
            }
            KgApi.Rank rk = new KgApi.Rank();
            rk.rankId = integer(o, "rankid");
            rk.name = str(o, "rankname");
            rk.coverUrl = Song.cover400(str(o, "img_9", "img", "cover"));
            out.add(rk);
        }
        return out;
    }

    /** 榜单歌曲 */
    public List<Song> rankSongs(int rankId, int page, int pagesize)
            throws KgClient.KgException {
        String body = "{\"show_portrait_mv\":1,\"show_type_total\":1,\"filter_original_remarks\":1,"
                + "\"area_code\":1,\"pagesize\":" + pagesize + ",\"rank_cid\":0,\"type\":1,"
                + "\"page\":" + page + ",\"rank_id\":" + rankId + "}";
        JSONObject r = apiPost(HOST_GATEWAY, "/openapi/kmr/v2/rank/audio", null, body,
                null, "369", "application/json");
        JSONObject data = r.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("songlist");
        if (list == null) {
            list = r.optJSONArray("songlist");
        }
        return songsFromRankOrArtist(list);
    }

    /**
     * 新歌速递。type 兼容两套取值：
     * 新歌速递 rank_id 原值（0/21608/28/24045/24047）直接透传；
     * Tab 序号 1/2/3/4 映射为 华语/欧美/韩国/日本（服务端无 rank_id=1..4，会报 30003）。
     */
    public List<Song> topSongs(int type, int page) throws KgClient.KgException {
        int rankId = type;
        if (type == 1) {
            rankId = 21608;
        } else if (type == 2) {
            rankId = 28;
        } else if (type == 3) {
            rankId = 24045;
        } else if (type == 4) {
            rankId = 24047;
        }
        String body = "{\"show_video\":1,\"filter_original_remarks\":1,\"user_id\":"
                + userIdJsonLiteral() + ",\"page\":" + page
                + ",\"pagesize\":100,\"rank_id\":" + rankId + ",\"area_code\":\"1\"}";
        JSONObject r = apiPost(HOST_GATEWAY, "/musicadservice/container/v1/newsong_publish",
                null, body, null, null, "application/json");
        JSONArray arr = r.optJSONArray("data");
        if (arr == null) {
            JSONObject d = r.optJSONObject("data");
            if (d != null) {
                arr = d.optJSONArray("songlist");
                if (arr == null) {
                    arr = d.optJSONArray("songs");
                }
                if (arr == null) {
                    arr = d.optJSONArray("list");
                }
            }
        }
        return songsFromRankOrArtist(arr);
    }

    /** 专辑曲目 */
    public List<Song> albumSongs(String albumId, int page, int pagesize)
            throws KgClient.KgException {
        return albumSongs(albumId, "", page, pagesize);
    }

    /** 专辑曲目（albumName 仅保留签名兼容，直连不使用） */
    public List<Song> albumSongs(String albumId, String albumName, int page, int pagesize)
            throws KgClient.KgException {
        // 实测 /v1/album_audio/lite 的 pagesize > 50 直接返回空列表（60/80/100 全 0 条），
        // 而列表页统一按 100 一页请求 —— 按 50 分页补齐，避免整张专辑点开显示「暂无内容」。
        if (pagesize <= ALBUM_MAX_PAGE) {
            return albumSongsRaw(albumId, page, pagesize);
        }
        List<Song> out = new ArrayList<Song>();
        int need = pagesize;
        int p = page;
        while (need > 0) {
            int take = Math.min(ALBUM_MAX_PAGE, need);
            List<Song> part = albumSongsRaw(albumId, p, take);
            if (part.isEmpty()) {
                break;
            }
            out.addAll(part);
            need -= part.size();
            if (part.size() < take) {
                break;
            }
            p++;
        }
        return out;
    }

    private static final int ALBUM_MAX_PAGE = 50;

    private List<Song> albumSongsRaw(String albumId, int page, int pagesize)
            throws KgClient.KgException {
        String body = "{\"album_id\":\"" + jesc(albumId == null ? "" : albumId)
                + "\",\"is_buy\":\"\",\"page\":" + page + ",\"pagesize\":" + pagesize + "}";
        JSONObject r = apiPost(HOST_GATEWAY, "/v1/album_audio/lite", null, body,
                "openapi.kugou.com", "255", "application/json");
        JSONArray arr = null;
        Object d = r.opt("data");
        if (d instanceof JSONArray) {
            arr = (JSONArray) d;
        } else if (d instanceof JSONObject) {
            JSONObject dj = (JSONObject) d;
            arr = dj.optJSONArray("songs");
            if (arr == null) {
                arr = dj.optJSONArray("list");
            }
        }
        if (arr == null) {
            arr = r.optJSONArray("songs");
        }
        return songsFromAlbumTrack(arr);
    }

    /** 歌手曲目（sort：1 最热 / 其他 最新） */
    public List<Song> artistAudios(String artistId, int page, int pagesize, int sort)
            throws KgClient.KgException {
        return artistAudios(artistId, "", page, pagesize, sort);
    }

    /** 歌手曲目（artistName 仅保留签名兼容，直连不使用） */
    public List<Song> artistAudios(String artistId, String artistName, int page,
                                   int pagesize, int sort) throws KgClient.KgException {
        long ct = System.currentTimeMillis() / 1000;
        int sortVal = sort == 1 ? 1 : 2;
        String body = "{\"appid\":" + APPID + ",\"clientver\":" + CLIENTVER + ",\"mid\":\"" + MID
                + "\",\"clienttime\":" + ct + ",\"key\":\"" + signParamsKey(String.valueOf(ct))
                + "\",\"author_id\":\"" + jesc(artistId == null ? "" : artistId)
                + "\",\"pagesize\":" + pagesize + ",\"page\":" + page
                + ",\"sort\":" + sortVal + ",\"area_code\":\"all\"}";
        JSONObject r = apiPost(HOST_OPENAPI, "/kmr/v1/audio_group/author",
                null, body, "openapi.kugou.com", "220", "application/json");
        return songsFromRankOrArtist(r.optJSONArray("data"));
    }

    /** 取流（lite /v5/url）：带 signature、hash 小写、signKey；返回主 url 列表，失败返回 null */
    public String[] songUrls(String hash, String quality, String albumId, String albumAudioId)
            throws KgClient.KgException {
        if (!isEnabled()) {
            throw new KgClient.KgException("直连已关闭，请切换备用通道", false);
        }
        String h = hash == null ? "" : hash.toLowerCase(Locale.US);
        String qStr = isEmpty(quality) ? "128" : quality;
        Map<String, String> p = new HashMap<String, String>();
        p.put("album_id", numOrZero(albumId));
        p.put("area_code", "1");
        p.put("hash", h);
        p.put("ssa_flag", "is_fromtrack");
        p.put("version", "11430");
        p.put("page_id", "967177915");
        p.put("quality", qStr);
        p.put("album_audio_id", numOrZero(albumAudioId));
        p.put("behavior", "play");
        p.put("pid", "411");
        p.put("cmd", "26");
        p.put("pidversion", "3001");
        p.put("IsFreePart", "0");
        p.put("ppage_id", "356753938,823673182,967485191");
        p.put("cdnBackup", "1");
        p.put("module", "");
        p.put("clientver", "11430");
        // encryptKey=true：签名前注入 key，hash 必须小写
        p.put("key", signKey(h, MID, isEmpty(mUserId) ? "0" : mUserId));
        JSONObject r = callAndroid("GET", HOST_GATEWAY, "/v5/url", p, null,
                "trackercdn.kugou.com", null, null, null);
        int code = errCodeOf(r);
        if (code == 20028) {
            lastErrorCode = 20028;
            if (autoDisableOn20028) {
                enabled = false;
            }
            throw new KgClient.KgException("当前网络触发酷狗验证(20028)，直连已停用", false);
        }
        if ((int) lng(r, "status") != 1) {
            lastErrorCode = code;
            return null;
        }
        JSONArray arr = r.optJSONArray("url");
        List<String> out = new ArrayList<String>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String u = arr.optString(i, "");
                if (!isEmpty(u) && !"null".equals(u)) {
                    out.add(u);
                }
            }
        } else {
            String single = str(r, "url");
            if (!isEmpty(single)) {
                out.add(single);
            }
        }
        if (out.isEmpty()) {
            return null;
        }
        return out.toArray(new String[out.size()]);
    }

    /** 歌词候选搜索（返回 candidates 数组，元素含 id / accesskey） */
    public JSONArray searchLyric(String hash, String keywords, long durationSec)
            throws KgClient.KgException {
        Map<String, String> q = new LinkedHashMap<String, String>();
        q.put("album_audio_id", "0");
        q.put("appid", String.valueOf(APPID));
        q.put("clientver", String.valueOf(CLIENTVER));
        q.put("duration", String.valueOf(durationSec));
        q.put("hash", hash == null ? "" : hash);
        q.put("keyword", keywords == null ? "" : keywords);
        q.put("lrctxt", "1");
        q.put("man", "no");
        // 上游 search_lyric 写的是 notSign（拼写错误，request.js 实际只认 notSignature），
        // 所以该接口仍然要签名：clearDefaultParams=true → 只签这 8 个参数，不带默认参数
        q.put("signature", androidSign(q, ""));
        Raw raw = http("GET", HOST_LYRICS + "/v1/search", q, null, null, null);
        JSONObject r = parseObj(raw);
        JSONArray cands = r.optJSONArray("candidates");
        return cands == null ? new JSONArray() : cands;
    }

    /** 歌词正文（LRC 已解码，返回体含 content / decodedContent / rawContent） */
    public JSONObject lyric(String id, String accesskey) throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("ver", "1");
        p.put("client", "android");
        p.put("id", id == null ? "" : id);
        p.put("accesskey", accesskey == null ? "" : accesskey);
        p.put("fmt", "lrc");
        p.put("charset", "utf8");
        JSONObject r = apiGet(HOST_LYRICS, "/download", p, null, null);
        String b64 = str(r, "content");
        String lrc = "";
        if (!isEmpty(b64)) {
            try {
                lrc = new String(b64Dec(b64), UTF8);
            } catch (Exception ignored) {
            }
        }
        JSONObject out = new JSONObject();
        putQuiet(out, "status", r.opt("status"));
        if (r.has("error_code")) {
            putQuiet(out, "error_code", r.opt("error_code"));
        }
        putQuiet(out, "content", lrc);
        putQuiet(out, "decodedContent", lrc);
        putQuiet(out, "decodeContent", lrc);
        putQuiet(out, "rawContent", b64);
        return out;
    }

    /** 用户 VIP 详情（扁平化：busi_vip / vip_end_time 等字段在顶层，兼容 SettingsActivity.parseVipExpire） */
    public JSONObject userVipDetail() throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("busi_type", "concept");
        JSONObject r = apiGet(HOST_VIP, "/v1/get_union_vip", p, null, null);
        return flattenData(r);
    }

    // ==================== 歌单写操作 ====================

    /** 新建歌单 */
    public JSONObject playlistCreate(String name) throws KgClient.KgException {
        return addList(name, "", true);
    }

    /** 收藏歌单（gcid 为空时退化为新建） */
    public JSONObject playlistAdd(String name, String gcid) throws KgClient.KgException {
        return addList(name, gcid == null ? "" : gcid, isEmpty(gcid));
    }

    private JSONObject addList(String name, String gcid, boolean create) throws KgClient.KgException {
        long nowSec = System.currentTimeMillis() / 1000;
        Map<String, String> p = new HashMap<String, String>();
        p.put("last_time", String.valueOf(nowSec));
        p.put("last_area", "gztx");
        p.put("userid", isEmpty(mUserId) ? "0" : mUserId);
        p.put("token", mToken == null ? "" : mToken);
        StringBuilder b = new StringBuilder();
        b.append("{\"userid\":\"").append(jesc(mUserId)).append("\",\"token\":\"")
                .append(jesc(mToken)).append("\",\"total_ver\":0,\"name\":\"")
                .append(jesc(name == null ? "" : name))
                .append("\",\"type\":0,\"source\":1,\"is_pri\":0");
        if (!create && !isEmpty(gcid)) {
            String[] parts = gcid.split("_");
            if (parts.length >= 4) {
                b.append(",\"list_create_userid\":").append(longOrZero(parts[2]))
                        .append(",\"list_create_listid\":").append(longOrZero(parts[3]));
            }
        }
        b.append(",\"list_create_gid\":\"").append(jesc(gcid)).append("\",\"from_shupinmv\":0}");
        JSONObject r = apiPost(HOST_GATEWAY, "/cloudlist.service/v5/add_list", p, b.toString(),
                null, null, "application/json");
        return flattenData(r);
    }

    /** 取消收藏歌单（cloudlist 加密协议：AES-CBC + RSA PKCS#1 v1.5 + 密文响应） */
    public JSONObject playlistDel(int listId) throws KgClient.KgException {
        long nowSec = System.currentTimeMillis() / 1000;
        String ct = String.valueOf(nowSec);
        String uid = isEmpty(mUserId) ? "0" : mUserId;
        String aesSeed = randomLower(6);
        String md = md5Hex(aesSeed);
        String aesKey = md.substring(0, 16);
        String aesIv = md.substring(16, 32);
        String plain = "{\"listid\":" + listId + ",\"total_ver\":0,\"type\":1}";
        String cipherB64 = b64Enc(aesEncryptBytes(plain.getBytes(UTF8), aesKey, aesIv));
        String portrait = "{\"aes\":\"" + aesSeed + "\",\"uid\":\"" + jesc(uid)
                + "\",\"token\":\"" + jesc(mToken) + "\"}";
        String pField = rsaPkcs1EncHex(portrait).toUpperCase(Locale.US);
        Map<String, String> q = defaults(nowSec);
        q.put("clienttime", ct);
        q.put("key", signParamsKey(ct));
        q.put("last_area", "gztx");
        q.put("clientver", String.valueOf(CLIENTVER));
        q.put("appid", String.valueOf(APPID));
        q.put("last_time", ct);
        q.put("p", pField);
        q.put("signature", androidSign(q, cipherB64));
        Map<String, String> h = new HashMap<String, String>();
        h.put("x-router", "cloudlist.service.kugou.com");
        h.put("Content-Type", "application/x-www-form-urlencoded");
        Raw raw = http("POST", HOST_GATEWAY + "/v2/delete_list", q, cipherB64, h, null);
        byte[] body = raw.body == null ? new byte[0] : raw.body;
        // 正常响应为原始 AES 密文字节
        try {
            byte[] dec = aesDecryptBytes(body, aesKey, aesIv);
            String text = new String(dec, UTF8).trim();
            if (text.startsWith("{")) {
                return flattenData(new JSONObject(text));
            }
        } catch (Exception ignored) {
        }
        // 兜底：服务端若直接返回 JSON 文本
        try {
            return flattenData(new JSONObject(new String(body, UTF8)));
        } catch (Exception e) {
            throw new KgClient.KgException("取消收藏响应解析失败", false);
        }
    }

    /** 向歌单添加歌曲 */
    public JSONObject playlistTracksAdd(String listId, List<Song> songs)
            throws KgClient.KgException {
        if (songs == null) {
            songs = new ArrayList<Song>();
        }
        long nowSec = System.currentTimeMillis() / 1000;
        String ct = String.valueOf(nowSec);
        StringBuilder arr = new StringBuilder();
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            if (s == null) {
                continue;
            }
            if (arr.length() > 0) {
                arr.append(',');
            }
            arr.append("{\"number\":1,\"name\":\"").append(jesc(s.title))
                    .append("\",\"hash\":\"").append(jesc(s.hash))
                    .append("\",\"size\":0,\"sort\":0,\"timelen\":0,\"bitrate\":0,\"album_id\":")
                    .append(longOrZero(s.albumId))
                    .append(",\"mixsongid\":").append(longOrZero(s.albumAudioId)).append("}");
        }
        String body = "{\"userid\":\"" + jesc(mUserId) + "\",\"token\":\"" + jesc(mToken)
                + "\",\"listid\":\"" + jesc(listId == null ? "" : listId)
                + "\",\"list_ver\":0,\"type\":0,\"slow_upload\":1,\"scene\":\"false;null\",\"data\":["
                + arr + "]}";
        Map<String, String> p = new HashMap<String, String>();
        p.put("last_time", ct);
        p.put("last_area", "gztx");
        p.put("userid", isEmpty(mUserId) ? "0" : mUserId);
        p.put("token", mToken == null ? "" : mToken);
        JSONObject r = apiPost(HOST_GATEWAY, "/cloudlist.service/v6/add_song", p, body,
                null, null, "application/json");
        return flattenData(r);
    }

    // ==================== 请求封装 ====================

    private static final class Raw {
        int code;
        byte[] body;
    }

    private JSONObject apiGet(String baseUrl, String path, Map<String, String> params,
                              String xRouter, String kgTid) throws KgClient.KgException {
        return callAndroid("GET", baseUrl, path, params, null, xRouter, kgTid, null, null);
    }

    private JSONObject apiPost(String baseUrl, String path, Map<String, String> params,
                               String body, String xRouter, String kgTid, String contentType)
            throws KgClient.KgException {
        return callAndroid("POST", baseUrl, path, params, body, xRouter, kgTid, contentType, null);
    }

    /** 带登录态失效自动刷新（20017/20018 → 刷新 t1/token 后重试一次） */
    private JSONObject callAndroid(String method, String baseUrl, String path,
                                   Map<String, String> modParams, String body,
                                   String xRouter, String kgTid, String contentType, String ua)
            throws KgClient.KgException {
        JSONObject r = doAndroid(method, baseUrl, path, modParams, body, xRouter, kgTid, contentType, ua);
        if (isTokenExpired(r) && !isEmpty(mToken) && !isEmpty(mUserId)) {
            try {
                refreshSession();
                r = doAndroid(method, baseUrl, path, modParams, body, xRouter, kgTid, contentType, ua);
            } catch (KgClient.KgException ignored) {
                // 刷新失败则保留原始响应，由调用方按业务错误抛出
            }
        }
        return r;
    }

    private JSONObject doAndroid(String method, String baseUrl, String path,
                                 Map<String, String> modParams, String body,
                                 String xRouter, String kgTid, String contentType, String ua)
            throws KgClient.KgException {
        long nowSec = System.currentTimeMillis() / 1000;
        Map<String, String> q = defaults(nowSec);
        if (modParams != null) {
            q.putAll(modParams);
        }
        String signBody = body == null ? "" : body;
        q.put("signature", androidSign(q, signBody));
        Map<String, String> h = new HashMap<String, String>();
        if (!isEmpty(xRouter)) {
            h.put("x-router", xRouter);
        }
        if (!isEmpty(kgTid)) {
            h.put("kg-tid", kgTid);
        }
        if (!isEmpty(contentType)) {
            h.put("Content-Type", contentType);
        }
        Raw raw;
        if ("GET".equals(method)) {
            raw = http("GET", baseUrl + path, q, null, h, ua);
        } else {
            raw = http("POST", baseUrl + path, q, body, h, ua);
        }
        return parseObj(raw);
    }

    private static Map<String, String> defaults(long nowSec) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("dfid", "-");
        m.put("mid", MID);
        m.put("uuid", "-");
        m.put("appid", String.valueOf(APPID));
        m.put("clientver", String.valueOf(CLIENTVER));
        m.put("clienttime", String.valueOf(nowSec));
        if (!isEmpty(mToken)) {
            m.put("token", mToken);
        }
        if (!isEmpty(mUserId) && !"0".equals(mUserId)) {
            m.put("userid", mUserId);
        }
        return m;
    }

    private static Raw http(String method, String url, Map<String, String> query, String body,
                            Map<String, String> extraHeaders, String userAgent)
            throws KgClient.KgException {
        HttpURLConnection conn = null;
        try {
            StringBuilder sb = new StringBuilder(url);
            if (query != null && !query.isEmpty()) {
                sb.append(url.indexOf('?') >= 0 ? '&' : '?');
                boolean first = true;
                for (Map.Entry<String, String> e : query.entrySet()) {
                    if (!first) {
                        sb.append('&');
                    }
                    first = false;
                    sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                            .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8")
                                    .replace("+", "%20"));
                }
            }
            conn = (HttpURLConnection) new URL(sb.toString()).openConnection();
            if (conn instanceof HttpsURLConnection) {
                enableTls12((HttpsURLConnection) conn);
            }
            conn.setRequestMethod(method);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", userAgent == null ? UA : userAgent);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            String dfid = query != null && query.containsKey("dfid") ? query.get("dfid") : "-";
            String ct = query != null && query.containsKey("clienttime")
                    ? query.get("clienttime") : String.valueOf(System.currentTimeMillis() / 1000);
            conn.setRequestProperty("dfid", dfid);
            conn.setRequestProperty("mid", MID);
            conn.setRequestProperty("clienttime", ct);
            conn.setRequestProperty("kg-rc", "1");
            conn.setRequestProperty("kg-thash", "5d816a0");
            conn.setRequestProperty("kg-rec", "1");
            conn.setRequestProperty("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F");
            boolean hasCt = false;
            boolean hasCookie = false;
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                    if ("Content-Type".equalsIgnoreCase(e.getKey())) {
                        hasCt = true;
                    }
                    if ("Cookie".equalsIgnoreCase(e.getKey())) {
                        hasCookie = true;
                    }
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (!hasCookie && !isEmpty(mToken) && !isEmpty(mUserId)) {
                String ck = "token=" + mToken + "; userid=" + mUserId;
                if (!isEmpty(mT1)) {
                    ck += "; t1=" + mT1;
                }
                conn.setRequestProperty("Cookie", ck);
            }
            conn.setRequestProperty("Connection", "close");
            if (body != null) {
                conn.setDoOutput(true);
                if (!hasCt) {
                    conn.setRequestProperty("Content-Type", "application/json");
                }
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

    private static JSONObject parseObj(Raw raw) throws KgClient.KgException {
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

    /** API17 默认只开 TLS1.0，用包装 SSLSocketFactory 显式开 TLS1.1/1.2（保留证书校验） */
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

    // ==================== 映射 ====================

    private List<KgApi.SearchHit> artistsFromSongSearch(String keywords, int page, int pagesize)
            throws KgClient.KgException {
        Map<String, String> p = new HashMap<String, String>();
        p.put("keyword", keywords == null ? "" : keywords);
        p.put("page", String.valueOf(page));
        p.put("pagesize", String.valueOf(pagesize));
        p.put("platform", "AndroidFilter");
        p.put("iscorrection", "1");
        p.put("privilegefilter", "0");
        p.put("area_code", "1");
        p.put("dopicfull", "1");
        p.put("clientver", "201");
        JSONObject r = apiGet(HOST_GATEWAY, "/v2/search/song", p, "complexsearch.kugou.com", null);
        List<KgApi.SearchHit> out = new ArrayList<KgApi.SearchHit>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        JSONObject data = r.optJSONObject("data");
        JSONArray arr = data == null ? null : data.optJSONArray("lists");
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONArray singers = o.optJSONArray("Singers");
            if (singers == null) {
                continue;
            }
            for (int k = 0; k < singers.length(); k++) {
                JSONObject sg = singers.optJSONObject(k);
                if (sg == null) {
                    continue;
                }
                String id = str(sg, "id");
                String name = str(sg, "name");
                if (isEmpty(id) || isEmpty(name) || !seen.add(id)) {
                    continue;
                }
                KgApi.SearchHit h = new KgApi.SearchHit();
                h.kind = KgApi.SearchHit.KIND_ARTIST;
                h.id = id;
                h.title = name;
                h.subtitle = "歌手";
                h.badge = "歌手";
                h.coverUrl = Song.cover400(str(sg, "avatar"));
                out.add(h);
            }
        }
        return out;
    }

    private static List<Song> songsFromSearch(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Song s = song(str(o, "FileHash"), str(o, "MixSongID"), str(o, "AlbumID"),
                    str(o, "OriSongName", "SongName"), str(o, "SingerName"), str(o, "AlbumName"),
                    str(o, "Image"), lng(o, "Duration") * 1000L);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<Song> songsFromRecommend(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Song s = song(str(o, "hash"), str(o, "mixsongid", "MixSongID"),
                    str(o, "album_id", "AlbumID"), str(o, "songname", "filename", "FileName"),
                    str(o, "author_name", "author"), str(o, "album_name", "albumname"),
                    str(o, "sizable_cover", "cover"), lng(o, "time_length") * 1000L);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<Song> songsFromPlaylistTrack(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject albumInfo = o.optJSONObject("albuminfo");
            if (albumInfo == null) {
                albumInfo = o.optJSONObject("album_info");
            }
            Song s = song(str(o, "hash"), str(o, "mixsongid", "MixSongID"),
                    str(o, "album_id", "AlbumID"), str(o, "name", "songname"),
                    joinArray(o.optJSONArray("singerinfo"), "name"),
                    str(albumInfo, "name", "albumname"),
                    firstNonEmpty(str(o, "cover"), str(albumInfo, "cover")),
                    lng(o, "timelen", "timelength", "duration"));
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<Song> songsFromRankOrArtist(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject deprecated = o.optJSONObject("deprecated");
            JSONObject albumInfo = o.optJSONObject("album_info");
            if (albumInfo == null) {
                albumInfo = o.optJSONObject("albuminfo");
            }
            JSONObject audioInfo = o.optJSONObject("audio_info");
            long ms = lng(o, "timelength", "timelen");
            if (ms <= 0) {
                ms = lng(deprecated, "duration");
            }
            if (ms <= 0) {
                ms = lng(audioInfo, "duration");
            }
            String hash = str(o, "hash", "FileHash", "hash_128");
            if (isEmpty(hash)) {
                hash = str(deprecated, "hash");
            }
            if (isEmpty(hash)) {
                hash = str(audioInfo, "hash", "hash_128", "hash_320");
            }
            JSONArray authors = o.optJSONArray("authors");
            String author = firstNonEmpty(joinArray(authors, "author_name"),
                    joinArray(authors, "authorName"));
            if (isEmpty(author)) {
                author = str(o, "author_name");
            }
            String albumName = str(albumInfo, "album_name", "name");
            if (isEmpty(albumName)) {
                albumName = str(o, "album_name");
            }
            String cover = str(albumInfo, "sizable_cover", "cover");
            if (isEmpty(cover)) {
                cover = str(o.optJSONObject("trans_param"), "union_cover");
            }
            Song s = song(hash, str(o, "album_audio_id", "mixsongid", "MixSongID"),
                    str(o, "album_id", "AlbumID"), str(o, "songname", "audio_name", "name"),
                    author, albumName, cover, ms);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<Song> songsFromAlbumTrack(JSONArray arr) {
        List<Song> out = new ArrayList<Song>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject base = o.optJSONObject("base");
            JSONObject audioInfo = o.optJSONObject("audio_info");
            JSONObject albumInfo = o.optJSONObject("album_info");
            if (albumInfo == null) {
                albumInfo = o.optJSONObject("albuminfo");
            }
            long ms = lng(audioInfo, "duration");
            if (ms <= 0) {
                ms = lng(o, "timelength");
            }
            String hash = firstNonEmpty(str(audioInfo, "hash"), str(o, "hash"));
            // 实测 lite 的 audio_info 无 mixsongid，album_audio_id 在 base 里
            String albumAudioId = firstNonEmpty(str(audioInfo, "mixSongId", "mixsongid"),
                    str(base, "album_audio_id"), str(o, "mixsongid"));
            Song s = song(hash, albumAudioId, str(base, "album_id", str(o, "album_id")),
                    str(base, "audio_name", str(o, "name")),
                    joinNonEmpty(str(base, "author_name"), str(o, "author_name"),
                            joinArray(o.optJSONArray("authors"), "author_name")),
                    str(base, "album_name", str(albumInfo, "name", "album_name")),
                    firstNonEmpty(str(albumInfo, "cover"), str(o, "cover")), ms);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static Song song(String hash, String albumAudioId, String albumId, String title,
                             String artist, String albumName, String cover, long durationMs) {
        if (isEmpty(hash)) {
            return null;
        }
        Song s = new Song();
        s.hash = hash;
        s.albumAudioId = nz(albumAudioId);
        s.albumId = nz(albumId);
        s.title = nz(title);
        s.artist = nz(artist);
        s.albumName = nz(albumName);
        s.coverUrl = Song.cover400(nz(cover));
        s.durationMs = durationMs > 0 ? durationMs : 0L;
        return s;
    }

    // ==================== 签名 ====================

    private static String sortedKv(Map<String, String> m) {
        List<String> keys = new ArrayList<String>(m.keySet());
        Collections.sort(keys);
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            sb.append(k).append('=').append(m.get(k));
        }
        return sb.toString();
    }

    private static String androidSign(Map<String, String> params, String body) {
        return md5Hex(SALT + sortedKv(params) + (body == null ? "" : body) + SALT);
    }

    private static String webSign(Map<String, String> params, String data) {
        return md5Hex(WEB_SALT + sortedKv(params) + (data == null ? "" : data) + WEB_SALT);
    }

    private static String signKey(String hashLower, String mid, String uid) {
        return md5Hex(hashLower + SIGN_KEY_SALT + APPID + mid + (isEmpty(uid) ? "0" : uid));
    }

    private static String signParamsKey(String data) {
        return md5Hex(APPID + SALT + CLIENTVER + data);
    }

    // ==================== 加密 / 编码（API 17 兼容） ====================

    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private static String b64Enc(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i += 3) {
            int b = (data[i] & 0xff) << 16;
            if (i + 1 < data.length) {
                b |= (data[i + 1] & 0xff) << 8;
            }
            if (i + 2 < data.length) {
                b |= data[i + 2] & 0xff;
            }
            sb.append(B64[(b >> 18) & 63]).append(B64[(b >> 12) & 63]);
            sb.append(i + 1 < data.length ? B64[(b >> 6) & 63] : '=');
            sb.append(i + 2 < data.length ? B64[b & 63] : '=');
        }
        return sb.toString();
    }

    private static byte[] b64Dec(String s) {
        s = s.replaceAll("\\s", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') {
                break;
            }
            int v = -1;
            for (int j = 0; j < 64; j++) {
                if (B64[j] == c) {
                    v = j;
                    break;
                }
            }
            if (v < 0) {
                continue;
            }
            acc = (acc << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static String md5Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(UTF8));
            return hex(d);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 0xf, 16));
            sb.append(Character.forDigit(x & 0xf, 16));
        }
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return b;
    }

    private static byte[] aesEncryptBytes(byte[] data, String key, String iv) {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.getBytes(UTF8), "AES"),
                    new IvParameterSpec(iv.getBytes(UTF8)));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] aesDecryptBytes(byte[] data, String key, String iv) {
        try {
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key.getBytes(UTF8), "AES"),
                    new IvParameterSpec(iv.getBytes(UTF8)));
            return c.doFinal(data);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String aesEncHex(String text, String key, String iv) {
        return hex(aesEncryptBytes(text.getBytes(UTF8), key, iv));
    }

    private static String aesDecHex(String hex, String key, String iv) {
        return new String(aesDecryptBytes(unhex(hex), key, iv), UTF8);
    }

    /** 生成与 cryptoAesEncrypt({}) 等价的 [密文hex, 16位随机 key]；key32=md5(key), iv=key32[16:] */
    private static String[] aesAuto(String text) {
        String tempKey = randomLower(16);
        String key32 = md5Hex(tempKey);
        String iv16 = key32.substring(16);
        return new String[] { aesEncHex(text, key32, iv16), tempKey };
    }

    private static String randomLower(int len) {
        final String pool = "1234567890abcdefghijklmnopqrstuvwxyz";
        SecureRandom rnd = new SecureRandom();
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(pool.charAt(rnd.nextInt(pool.length())));
        }
        return sb.toString();
    }

    // ---- RSA（1024-bit 公钥）：raw m^e mod n 与 PKCS#1 v1.5 ----

    private static BigInteger sRsaN;
    private static BigInteger sRsaE;
    private static int sRsaKeyLen;
    private static final SecureRandom RSA_RND = new SecureRandom();

    private static synchronized void initRsa() {
        if (sRsaN != null) {
            return;
        }
        byte[] der = b64Dec(LITE_PUB_B64);
        int[] p = new int[] { 0 };
        if (der[p[0]++] != 0x30) {
            throw new IllegalStateException("bad SPKI");
        }
        readLen(der, p);
        p[0] = skipTlv(der, p[0]);
        if (der[p[0]++] != 0x03) {
            throw new IllegalStateException("bad BIT STRING");
        }
        readLen(der, p);
        p[0]++;
        if (der[p[0]++] != 0x30) {
            throw new IllegalStateException("bad RSAPublicKey");
        }
        readLen(der, p);
        if (der[p[0]++] != 0x02) {
            throw new IllegalStateException("bad modulus");
        }
        int nLen = readLen(der, p);
        BigInteger n = new BigInteger(1, copy(der, p[0], nLen));
        p[0] += nLen;
        if (der[p[0]++] != 0x02) {
            throw new IllegalStateException("bad exponent");
        }
        int eLen = readLen(der, p);
        BigInteger e = new BigInteger(1, copy(der, p[0], eLen));
        sRsaKeyLen = (n.bitLength() + 7) / 8;
        sRsaE = e;
        sRsaN = n;
    }

    private static int readLen(byte[] d, int[] p) {
        int v = d[p[0]++] & 0xff;
        if (v < 0x80) {
            return v;
        }
        int n = v & 0x7f;
        int len = 0;
        for (int i = 0; i < n; i++) {
            len = (len << 8) | (d[p[0]++] & 0xff);
        }
        return len;
    }

    private static int skipTlv(byte[] d, int start) {
        int[] p = new int[] { start };
        p[0]++;
        int len = readLen(d, p);
        return p[0] + len;
    }

    private static byte[] copy(byte[] d, int off, int len) {
        byte[] r = new byte[len];
        System.arraycopy(d, off, r, 0, len);
        return r;
    }

    /** raw RSA：明文置高位、低位补零（与上游 rsaRawEncrypt 一致） */
    private static String rsaRawEncHex(String text) {
        initRsa();
        byte[] msg = text.getBytes(UTF8);
        if (msg.length > sRsaKeyLen) {
            throw new IllegalArgumentException("RSA input too long");
        }
        byte[] padded = new byte[sRsaKeyLen];
        System.arraycopy(msg, 0, padded, 0, msg.length);
        BigInteger m = new BigInteger(1, padded);
        return padHex(m.modPow(sRsaE, sRsaN), sRsaKeyLen * 2);
    }

    /** RSAES-PKCS1-v1_5（标准 00 02 PS 00 M 布局） */
    private static String rsaPkcs1EncHex(String text) {
        initRsa();
        byte[] msg = text.getBytes(UTF8);
        if (msg.length > sRsaKeyLen - 11) {
            throw new IllegalArgumentException("RSA input too long");
        }
        byte[] block = new byte[sRsaKeyLen];
        block[0] = 0x00;
        block[1] = 0x02;
        int psLen = sRsaKeyLen - 3 - msg.length;
        for (int i = 0; i < psLen; i++) {
            int b;
            do {
                b = RSA_RND.nextInt(256);
            } while (b == 0);
            block[2 + i] = (byte) b;
        }
        block[2 + psLen] = 0x00;
        System.arraycopy(msg, 0, block, 3 + psLen, msg.length);
        BigInteger m = new BigInteger(1, block);
        return padHex(m.modPow(sRsaE, sRsaN), sRsaKeyLen * 2);
    }

    private static String padHex(BigInteger v, int len) {
        String s = v.toString(16);
        StringBuilder sb = new StringBuilder();
        for (int i = s.length(); i < len; i++) {
            sb.append('0');
        }
        return sb.append(s).toString();
    }

    // ==================== 小工具 ====================

    private static String todayCst() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    private static String userIdJsonLiteral() {
        return isEmpty(mUserId) ? "0" : "\"" + jesc(mUserId) + "\"";
    }

    private static String jesc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                default:
                    if (c < 0x20) {
                        String h = Integer.toHexString(c);
                        sb.append("\\u");
                        for (int k = h.length(); k < 4; k++) {
                            sb.append('0');
                        }
                        sb.append(h);
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null || "null".equals(s) ? "" : s;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.length() == 0 || "null".equals(s);
    }

    private static String firstNonEmpty(String... v) {
        if (v == null) {
            return "";
        }
        for (String s : v) {
            if (!isEmpty(s)) {
                return s;
            }
        }
        return "";
    }

    private static String joinNonEmpty(String... parts) {
        StringBuilder sb = new StringBuilder();
        if (parts == null) {
            return "";
        }
        for (String p : parts) {
            if (!isEmpty(p)) {
                if (sb.length() > 0) {
                    sb.append("、");
                }
                sb.append(p);
            }
        }
        return sb.toString();
    }

    private static String joinArray(JSONArray arr, String... keys) {
        if (arr == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String v = str(o, keys);
            if (!isEmpty(v)) {
                if (sb.length() > 0) {
                    sb.append("、");
                }
                sb.append(v);
            }
        }
        return sb.toString();
    }

    private static String str(JSONObject o, String... keys) {
        if (o == null || keys == null) {
            return "";
        }
        for (String k : keys) {
            if (isEmpty(k)) {
                continue;
            }
            String v = o.optString(k, "");
            if (!isEmpty(v)) {
                return v;
            }
        }
        return "";
    }

    private static long lng(JSONObject o, String... keys) {
        if (o == null || keys == null) {
            return 0L;
        }
        for (String k : keys) {
            if (isEmpty(k)) {
                continue;
            }
            Object v = o.opt(k);
            if (v instanceof Number) {
                return ((Number) v).longValue();
            }
            if (v instanceof String) {
                String s = ((String) v).trim();
                if (s.length() == 0 || "null".equals(s)) {
                    continue;
                }
                try {
                    return Long.parseLong(s);
                } catch (NumberFormatException ignored) {
                    try {
                        return (long) Double.parseDouble(s);
                    } catch (NumberFormatException ignored2) {
                    }
                }
            }
        }
        return 0L;
    }

    private static int integer(JSONObject o, String... keys) {
        return (int) lng(o, keys);
    }

    private static int errCodeOf(JSONObject o) {
        if (o == null) {
            return 0;
        }
        String[] keys = new String[] { "error_code", "errcode", "errorCode", "code" };
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof Number) {
                return ((Number) v).intValue();
            }
            if (v instanceof String) {
                try {
                    return Integer.parseInt(((String) v).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 0;
    }

    private static boolean isTokenExpired(JSONObject r) {
        int c = errCodeOf(r);
        return c == 20017 || c == 20018;
    }

    private static String numOrZero(String v) {
        if (isEmpty(v)) {
            return "0";
        }
        try {
            return String.valueOf(Long.parseLong(v.trim()));
        } catch (Exception e) {
            return "0";
        }
    }

    private static String longOrZero(String v) {
        return numOrZero(v);
    }

    private static void putQuiet(JSONObject o, String k, Object v) {
        try {
            o.put(k, v == null ? JSONObject.NULL : v);
        } catch (JSONException ignored) {
        }
    }

    private static void putIfMissing(JSONObject o, String k, Object v) {
        if (o == null || o.has(k) || v == null) {
            return;
        }
        putQuiet(o, k, v);
    }

    /** body 顶层字段 + data 对象字段扁平化（data 优先）；适配 KgApi 现有解析方式 */
    private static JSONObject flattenData(JSONObject body) {
        JSONObject out = new JSONObject();
        if (body == null) {
            return out;
        }
        try {
            JSONObject data = body.optJSONObject("data");
            if (data != null) {
                Iterator<String> it = data.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    out.put(k, data.opt(k));
                }
            }
            Iterator<String> it2 = body.keys();
            while (it2.hasNext()) {
                String k = it2.next();
                if ("data".equals(k)) {
                    continue;
                }
                if (!out.has(k)) {
                    out.put(k, body.opt(k));
                }
            }
        } catch (JSONException ignored) {
        }
        return out;
    }
}
