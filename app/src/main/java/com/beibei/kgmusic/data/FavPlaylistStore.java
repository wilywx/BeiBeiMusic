package com.beibei.kgmusic.data;

import android.content.Context;
import android.text.TextUtils;

import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** 本地歌单收藏：保存歌单快照（gcid/标题/封面/作者/曲目数），供首页「我的歌单」展示。 */
public final class FavPlaylistStore {

    private static File file;

    private FavPlaylistStore() {
    }

    private static void ensure(Context ctx) {
        if (file == null) {
            file = new File(ctx.getApplicationContext().getFilesDir(), "fav_playlists.json");
        }
    }

    public static boolean isFav(Context ctx, String gcid) {
        if (TextUtils.isEmpty(gcid)) {
            return false;
        }
        ensure(ctx);
        for (JSONObject o : loadEntries()) {
            if (gcid.equals(o.optString("gcid", ""))) {
                return true;
            }
        }
        return false;
    }

    /** 切换收藏，返回切换后的状态。 */
    public static boolean toggle(Context ctx, KgApi.Playlist p) {
        if (p == null || TextUtils.isEmpty(p.gcid)) {
            return false;
        }
        ensure(ctx);
        List<JSONObject> list = loadEntries();
        boolean removed = false;
        for (int i = 0; i < list.size(); i++) {
            if (p.gcid.equals(list.get(i).optString("gcid", ""))) {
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
            list.add(0, toJson(p));
        }
        saveEntries(list);
        KLog.d("FavPlaylist", (nowFav ? "收藏歌单 " : "取消收藏歌单 ") + p.name);
        return nowFav;
    }

    public static List<KgApi.Playlist> list(Context ctx) {
        ensure(ctx);
        List<KgApi.Playlist> out = new ArrayList<KgApi.Playlist>();
        for (JSONObject o : loadEntries()) {
            String gcid = o.optString("gcid", "");
            if (TextUtils.isEmpty(gcid)) {
                continue;
            }
            KgApi.Playlist p = new KgApi.Playlist();
            p.gcid = gcid;
            p.name = o.optString("name", "");
            p.coverUrl = o.optString("coverUrl", "");
            p.nickname = o.optString("nickname", "");
            p.trackCount = o.optInt("trackCount", 0);
            // 来源音源：新格式直接读；老的没存（切换音源前收藏的）按 gcid 形态推断
            p.source = o.optString("source", "");
            p.source = p.effectiveSource();
            out.add(p);
        }
        return out;
    }

    private static JSONObject toJson(KgApi.Playlist p) {
        JSONObject o = new JSONObject();
        try {
            o.put("gcid", p.gcid == null ? "" : p.gcid);
            o.put("name", p.name == null ? "" : p.name);
            o.put("coverUrl", p.coverUrl == null ? "" : p.coverUrl);
            o.put("nickname", p.nickname == null ? "" : p.nickname);
            o.put("trackCount", p.trackCount);
            o.put("source", p.effectiveSource());
        } catch (Exception e) {
            KLog.w("FavPlaylist", "序列化失败 " + e);
        }
        return o;
    }

    private static List<JSONObject> loadEntries() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (file == null || !file.exists()) {
            return out;
        }
        try {
            byte[] data = readFile(file);
            if (data == null || data.length == 0) {
                return out;
            }
            JSONArray arr = new JSONArray(new String(data, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    out.add(o);
                }
            }
        } catch (Exception e) {
            KLog.w("FavPlaylist", "读取失败 " + e);
        }
        return out;
    }

    private static void saveEntries(List<JSONObject> list) {
        try {
            JSONArray arr = new JSONArray();
            for (JSONObject o : list) {
                arr.put(o);
            }
            FileOutputStream out = new FileOutputStream(file);
            out.write(arr.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            KLog.w("FavPlaylist", "保存失败 " + e);
        }
    }

    private static byte[] readFile(File f) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(f);
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
        }
        in.close();
        return buf.toByteArray();
    }
}
