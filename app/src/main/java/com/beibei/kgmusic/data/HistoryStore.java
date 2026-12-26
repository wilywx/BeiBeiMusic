package com.beibei.kgmusic.data;

import android.content.Context;
import android.text.TextUtils;

import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** 播放历史（本地存最近 200 条）。 */
public final class HistoryStore {

    private static final int MAX = 200;
    private static File file;

    private HistoryStore() {
    }

    private static void ensure(Context ctx) {
        if (file == null) {
            file = new File(ctx.getApplicationContext().getFilesDir(), "history.json");
        }
    }

    public static void add(Context ctx, Song song) {
        if (song == null || TextUtils.isEmpty(song.hash)) {
            return;
        }
        ensure(ctx);
        List<Song> list = load(ctx);
        // 去重：同一首歌只保留最新一条
        List<Song> next = new ArrayList<Song>(list.size());
        for (Song s : list) {
            if (!song.hash.equals(s.hash)) {
                next.add(s);
            }
        }
        next.add(0, song);
        while (next.size() > MAX) {
            next.remove(next.size() - 1);
        }
        save(next);
        KLog.d("HistoryStore", "历史记录 " + next.size() + " 条，最新: " + song.title);
    }

    public static List<Song> load(Context ctx) {
        ensure(ctx);
        List<Song> out = new ArrayList<Song>();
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
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Song s = new Song();
                s.hash = o.optString("hash");
                s.albumAudioId = o.optString("albumAudioId");
                s.albumId = o.optString("albumId");
                s.title = o.optString("title");
                s.artist = o.optString("artist");
                s.albumName = o.optString("albumName");
                s.coverUrl = o.optString("coverUrl");
                s.durationMs = o.optLong("durationMs");
                s.source = o.optString("source", "");
                s.preview = o.optBoolean("preview", false);
                if (!TextUtils.isEmpty(s.hash)) {
                    out.add(s);
                }
            }
        } catch (Exception e) {
            KLog.w("HistoryStore", "历史读取失败: " + e);
        }
        return out;
    }

    private static void save(List<Song> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Song s : list) {
                JSONObject o = new JSONObject();
                o.put("hash", s.hash);
                o.put("albumAudioId", s.albumAudioId);
                o.put("albumId", s.albumId);
                o.put("title", s.title);
                o.put("artist", s.artist);
                o.put("albumName", s.albumName);
                o.put("coverUrl", s.coverUrl);
                o.put("durationMs", s.durationMs);
                o.put("source", s.effectiveSource());
                o.put("preview", s.preview);
                arr.put(o);
            }
            FileOutputStream out = new FileOutputStream(file);
            out.write(arr.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            KLog.w("HistoryStore", "历史保存失败: " + e);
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
}
