package com.beibei.kgmusic.net;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一歌曲模型：把五个接口的五套字段全部归一化。
 *
 * 转换规则（照交接文档）：
 * - 封面 {size} 占位符统一替换成 400
 * - 时长统一毫秒（注意各接口单位不同：Duration/time_length 是秒，timelen/timelength 是毫秒）
 * - hash 为空的行直接丢弃（取不到播放地址）
 * - 歌手多个用「、」拼接
 */
public final class Song implements java.io.Serializable {

    /** 固定序列化 UID：PlaybackStore 落盘的旧现场升级后仍能读回。 */
    private static final long serialVersionUID = 1L;

    public String hash = "";            // 音频 hash，取流必需
    public String albumAudioId = "";    // 音频 ID（album_audio_id / mixsongid）
    public String albumId = "";         // 专辑 ID
    public String title = "";           // 歌名
    public String artist = "";          // 歌手，「、」拼接
    public String albumName = "";       // 专辑名
    public String coverUrl = "";        // 封面（已替换 {size}=400）
    public long durationMs = 0L;         // 时长统一毫秒
    public String extName = "mp3";
    /** 汽水音乐：仅 29~60 秒试听片段（SVIP / 无完整流），列表与播放页需标「试听」。 */
    public boolean preview = false;
    /** 来源音源：kw / kg / qishui / netease；空串 = 老数据没记录（按 hash 形态推断）。 */
    public String source = "";
    /** 音源取值（与 Prefs.SOURCE_* 一致）。 */
    public static final String SRC_KW = "kw";
    public static final String SRC_KG = "kg";
    public static final String SRC_QISHUI = "qishui";
    public static final String SRC_NETEASE = "netease";

    /**
     * 这首歌的取流/歌词/封面走哪个音源：显式 source 优先；老数据（收藏/历史/队列没存来源）按 hash 形态推断：
     * 32 位十六进制 = 酷狗 hash，17 位以上纯数字 = 汽水 trackId，其余（酷我 rid）默认酷我。
     */
    public String effectiveSource() {
        if (!TextUtils.isEmpty(source)) {
            return source;
        }
        String h = hash == null ? "" : hash.trim();
        if (h.length() == 32 && isHex(h)) {
            return SRC_KG;
        }
        if (h.length() >= 17 && isDigits(h)) {
            return SRC_QISHUI;
        }
        return SRC_KW;
    }

    /** 只带数字而不全是数字/长度不对的都按酷我处理。 */
    static boolean isDigits(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    static boolean isHex(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    public String durationText() {
        long total = durationMs / 1000L;
        if (total < 0) {
            return "00:00";
        }
        long m = total / 60L;
        long s = total % 60L;
        return String.format("%02d:%02d", m, s);
    }

    // ---------- 通用工具 ----------

    static String cover400(String url) {
        if (TextUtils.isEmpty(url)) {
            return "";
        }
        String u = url.replace("{size}", "400");
        // 酷我部分接口直接下发 150 缩略图，统一提到 400，避免电视大屏放大发糊
        if (u.contains("/150/") || u.contains("_150.jpg") || u.contains("size=150")) {
            u = u.replace("/150/", "/400/")
                 .replace("_150.jpg", "_400.jpg")
                 .replace("size=150", "size=400");
        }
        return u;
    }

    /** 去掉 FileName 开头的「歌手 - 」前缀。 */
    static String stripArtistPrefix(String fileName) {
        if (TextUtils.isEmpty(fileName)) {
            return "";
        }
        String t = fileName.trim();
        int dash = t.indexOf(" - ");
        if (dash > 0 && dash < 24) {
            return t.substring(dash + 3).trim();
        }
        return t;
    }

    static String joinNonEmpty(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!TextUtils.isEmpty(p)) {
                if (sb.length() > 0) {
                    sb.append("、");
                }
                sb.append(p);
            }
        }
        return sb.toString();
    }

    static String joinArray(JSONArray arr, String key) {
        if (arr == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String v = Json.str(o, key);
            if (!TextUtils.isEmpty(v)) {
                if (sb.length() > 0) {
                    sb.append("、");
                }
                sb.append(v);
            }
        }
        return sb.toString();
    }

    private static void fill(Song s, String hash, String albumAudioId, String albumId,
                             String title, String artist, String albumName,
                             String cover, long durationMs) {
        s.hash = hash == null ? "" : hash;
        if (TextUtils.isEmpty(s.hash)) {
            return; // hash 为空的歌直接丢弃，不进列表
        }
        s.albumAudioId = albumAudioId == null ? "" : albumAudioId;
        s.albumId = albumId == null ? "" : albumId;
        s.title = title == null ? "" : title;
        s.artist = artist == null ? "" : artist;
        s.albumName = albumName == null ? "" : albumName;
        s.coverUrl = cover400(cover);
        s.durationMs = durationMs;
    }

    // ---------- 1. /search（酷狗大驼峰原始字段） ----------

    public static List<Song> fromSearch(JSONArray arr) {
        List<Song> out = new ArrayList<Song>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Song s = new Song();
            fill(s,
                    Json.str(o, "FileHash"),
                    Json.str(o, "MixSongID"),
                    Json.str(o, "AlbumID"),
                    Json.str(o, "OriSongName", "SongName"),
                    Json.str(o, "SingerName"),
                    Json.str(o, "AlbumName"),
                    Json.str(o, "Image"),
                    Json.lng(o, "Duration") * 1000L);
            if (!TextUtils.isEmpty(s.hash)) {
                out.add(s);
            }
        }
        return out;
    }

    // ---------- 2. /recommend/songs ----------

    public static List<Song> fromRecommend(JSONArray arr) {
        List<Song> out = new ArrayList<Song>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Song s = new Song();
            fill(s,
                    Json.str(o, "hash"),
                    Json.str(o, "mixsongid", "MixSongID"),
                    Json.str(o, "album_id", "AlbumID"),
                    Json.str(o, "songname", "filename", "FileName"),
                    Json.str(o, "author_name", "author"),
                    Json.str(o, "album_name", "albumname"),
                    Json.str(o, "sizable_cover", "cover"),
                    Json.lng(o, "time_length") * 1000L);
            if (!TextUtils.isEmpty(s.hash)) {
                out.add(s);
            }
        }
        return out;
    }

    // ---------- 3. /playlist/track/all ----------

    public static List<Song> fromPlaylistTrack(JSONArray arr) {
        List<Song> out = new ArrayList<Song>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject albumInfo = Json.obj(o, "albuminfo", "album_info");
            Song s = new Song();
            fill(s,
                    Json.str(o, "hash"),
                    Json.str(o, "mixsongid", "MixSongID"),
                    Json.str(o, "album_id", "AlbumID"),
                    Json.str(o, "name", "songname"),
                    joinArray(Json.arr(o, "singerinfo"), "name"),
                    Json.str(albumInfo, "name", "albumname"),
                    Json.str(o, "cover", Json.str(albumInfo, "cover")),
                    Json.lng(o, "timelen", "timelength", "duration")); // 已是毫秒
            if (!TextUtils.isEmpty(s.hash)) {
                out.add(s);
            }
        }
        return out;
    }

    // ---------- 4. /rank/audio、/artist/audios ----------

    public static List<Song> fromRankOrArtist(JSONArray arr) {
        List<Song> out = new ArrayList<Song>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject deprecated = Json.obj(o, "deprecated");
            JSONObject albumInfo = Json.obj(o, "album_info", "albuminfo");
            JSONObject audioInfo = Json.obj(o, "audio_info");
            long ms = Json.lng(o, "timelength", "timelen");
            if (ms <= 0) {
                ms = Json.lng(deprecated, "duration");
            }
            if (ms <= 0) {
                ms = Json.lng(audioInfo, "duration");
            }
            // 该接口的 hash 不在顶层：多在 deprecated.hash / audio_info.hash_128
            // 旧版只读顶层，导致 /rank/audio 全部解析成 0 首（榜单点进去是空的）
            String hash = Json.str(o, "hash", "FileHash", "hash_128");
            if (TextUtils.isEmpty(hash)) {
                hash = Json.str(deprecated, "hash");
            }
            if (TextUtils.isEmpty(hash)) {
                hash = Json.str(audioInfo, "hash", "hash_128", "hash_320");
            }
            String author = joinNonEmpty(joinArray(Json.arr(o, "authors"), "author_name"),
                    joinArray(Json.arr(o, "authors"), "authorName"));
            if (TextUtils.isEmpty(author)) {
                author = Json.str(o, "author_name");
            }
            String albumName = Json.str(albumInfo, "album_name", "name");
            if (TextUtils.isEmpty(albumName)) {
                albumName = Json.str(o, "album_name");
            }
            String cover = Json.str(albumInfo, "sizable_cover", "cover");
            if (TextUtils.isEmpty(cover)) {
                cover = Json.str(Json.obj(o, "trans_param"), "union_cover");
            }
            Song s = new Song();
            fill(s,
                    hash,
                    Json.str(o, "album_audio_id", "mixsongid", "MixSongID"),
                    Json.str(o, "album_id", "AlbumID"),
                    Json.str(o, "songname", "audio_name", "name"),
                    author,
                    albumName,
                    cover,
                    ms);
            if (!TextUtils.isEmpty(s.hash)) {
                out.add(s);
            }
        }
        return out;
    }

    // ---------- 5. /album/songs ----------

    public static List<Song> fromAlbumTrack(JSONArray arr) {
        List<Song> out = new ArrayList<Song>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) {
                continue;
            }
            JSONObject base = Json.obj(o, "base");
            JSONObject audioInfo = Json.obj(o, "audio_info");
            JSONObject albumInfo = Json.obj(o, "album_info", "albuminfo");
            long ms = Json.lng(audioInfo, "duration");
            if (ms <= 0) {
                ms = Json.lng(o, "timelength");
            }
            Song s = new Song();
            fill(s,
                    Json.str(audioInfo, "hash", Json.str(o, "hash")),
                    Json.str(audioInfo, "mixSongId", "mixsongid", Json.str(o, "mixsongid")),
                    Json.str(base, "album_id", Json.str(o, "album_id")),
                    Json.str(base, "audio_name", Json.str(o, "name")),
                    joinNonEmpty(Json.str(base, "author_name"),
                            Json.str(o, "author_name"),
                            joinArray(Json.arr(o, "authors"), "author_name")),
                    Json.str(base, "album_name", Json.str(albumInfo, "name")),
                    Json.str(albumInfo, "cover", Json.str(o, "cover")),
                    ms); // 毫秒
            if (!TextUtils.isEmpty(s.hash)) {
                out.add(s);
            }
        }
        return out;
    }
}
