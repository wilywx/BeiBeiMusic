package com.beibei.kgmusic.data;

import android.content.Context;
import android.text.TextUtils;

import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 收藏（本地缓存标记 + 可同步到酷狗歌单）。 */
public final class FavStore {

    private static File file;

    private FavStore() {
    }

    private static void ensure(Context ctx) {
        if (file == null) {
            file = new File(ctx.getApplicationContext().getFilesDir(), "favorites.json");
        }
    }

    public static boolean isFav(Context ctx, String hash) {
        if (TextUtils.isEmpty(hash)) {
            return false;
        }
        ensure(ctx);
        for (JSONObject o : loadEntries(ctx)) {
            if (hash.equals(optHash(o))) {
                return true;
            }
        }
        return false;
    }

    public static void toggle(Context ctx, Song song) {
        if (song == null || TextUtils.isEmpty(song.hash)) {
            return;
        }
        ensure(ctx);
        List<JSONObject> list = new ArrayList<JSONObject>(loadEntries(ctx));
        boolean removed = false;
        for (int i = 0; i < list.size(); i++) {
            if (song.hash.equals(optHash(list.get(i)))) {
                list.remove(i);
                removed = true;
                break;
            }
        }
        boolean nowFav;
        if (removed) {
            nowFav = false;
        } else {
            nowFav = true;
            list.add(0, songToJson(song));
        }
        saveEntries(list);
        KLog.d("FavStore", (nowFav ? "收藏 " : "取消收藏 ") + song.title);
    }

    public static List<Song> favSongs(Context ctx) {
        // 完整快照（收藏时直接落盘名字/时长/封面），老格式（裸 hash）兜底撞历史
        ensure(ctx);
        List<Song> out = new ArrayList<Song>();
        for (JSONObject o : loadEntries(ctx)) {
            Song s = jsonToSong(ctx, o);
            if (s != null) {
                out.add(s);
            }
        }
        return out;
    }

    /** JSON 条目 -> Song；缺名字的老 hash 条目撞历史记录，撞不到留 hash。 */
    private static Song jsonToSong(Context ctx, JSONObject o) {
        String hash = optHash(o);
        if (TextUtils.isEmpty(hash)) {
            return null;
        }
        Song s = new Song();
        s.hash = hash;
        s.albumAudioId = o.optString("albumAudioId", "");
        s.albumId = o.optString("albumId", "");
        s.title = o.optString("name", "");
        s.artist = o.optString("artist", "");
        s.albumName = o.optString("album", "");
        s.durationMs = o.optLong("durationMs", 0L);
        s.coverUrl = o.optString("coverUrl", "");
        // 来源音源/试听标记：新收藏直接带上；老的为空，播放时按 hash 形态推断
        s.source = o.optString("source", "");
        s.preview = o.optBoolean("preview", false);
        if (TextUtils.isEmpty(s.title)) {
            // 老格式兜底：收藏时没存名字，回历史记录里撞完整对象
            for (Song h : HistoryStore.load(ctx)) {
                if (hash.equals(h.hash)) {
                    return h;
                }
            }
        }
        return s;
    }

    private static JSONObject songToJson(Song s) {
        JSONObject o = new JSONObject();
        try {
            o.put("hash", s.hash);
            o.put("albumAudioId", s.albumAudioId == null ? "" : s.albumAudioId);
            o.put("albumId", s.albumId == null ? "" : s.albumId);
            o.put("name", s.title == null ? "" : s.title);
            o.put("artist", s.artist == null ? "" : s.artist);
            o.put("album", s.albumName == null ? "" : s.albumName);
            o.put("durationMs", s.durationMs);
            o.put("coverUrl", s.coverUrl == null ? "" : s.coverUrl);
            o.put("source", s.effectiveSource());
            o.put("preview", s.preview);
        } catch (Exception e) {
            KLog.w("FavStore", "快照序列化失败 " + e);
        }
        return o;
    }

    private static String optHash(JSONObject o) {
        if (o == null) {
            return "";
        }
        return o.optString("hash", "");
    }

    /** 读收藏条目：兼容老格式（字符串数组 = 裸 hash）与新格式（对象数组 = 完整快照）。 */
    private static List<JSONObject> loadEntries(Context ctx) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        ensure(ctx);
        if (!file.exists()) {
            return out;
        }
        try {
            byte[] data = readFile(file);
            if (data == null || data.length == 0) {
                return out;
            }
            JSONArray arr = new JSONArray(new String(data, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                if (item instanceof JSONObject) {
                    out.add((JSONObject) item);
                } else {
                    // 老格式：裸 hash 字符串，包成对象走兜底
                    JSONObject o = new JSONObject();
                    try {
                        o.put("hash", String.valueOf(item));
                    } catch (Exception e) {
                        KLog.w("FavStore", "老条目解析失败 " + e);
                    }
                    out.add(o);
                }
            }
        } catch (Exception e) {
            KLog.w("FavStore", "收藏读取失败: " + e);
        }
        return out;
    }

    private static void saveEntries(List<JSONObject> list) {
        try {
            JSONArray arr = new JSONArray();
            for (JSONObject o : list) {
                arr.put(o);
            }
            java.io.FileOutputStream out = new java.io.FileOutputStream(file);
            out.write(arr.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            KLog.w("FavStore", "收藏保存失败: " + e);
        }
    }

    private static byte[] readFile(File f) throws Exception {
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
        }
        in.close();
        return buf.toByteArray();
    }

    /** 供 PlayerActivity 判断当前歌是否已收藏。 */
    public static boolean isFav(Context ctx, Song song) {
        return song != null && isFav(ctx, song.hash);
    }
}
