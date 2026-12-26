package com.beibei.kgmusic.data;

import android.content.Context;
import android.text.TextUtils;

import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** 搜索历史：trim 去重、最新在前、上限 20 条，落盘 search_history.json。 */
public final class SearchHistoryStore {

    private static final int MAX = 20;
    private static File file;

    private SearchHistoryStore() {
    }

    private static void ensure(Context ctx) {
        if (file == null) {
            file = new File(ctx.getApplicationContext().getFilesDir(), "search_history.json");
        }
    }

    public static List<String> list(Context ctx) {
        ensure(ctx);
        List<String> out = new ArrayList<String>();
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
                String w = arr.optString(i, "");
                if (!TextUtils.isEmpty(w)) {
                    out.add(w);
                }
            }
        } catch (Exception e) {
            KLog.w("SearchHis", "读取失败 " + e);
        }
        return out;
    }

    /** 记录一次搜索：已存在则移到最前，超出上限截断，返回最新列表。 */
    public static void add(Context ctx, String raw) {
        if (raw == null) {
            return;
        }
        String kw = raw.trim();
        if (kw.length() == 0) {
            return;
        }
        ensure(ctx);
        List<String> list = list(ctx);
        for (int i = 0; i < list.size(); i++) {
            if (kw.equals(list.get(i))) {
                list.remove(i);
                break;
            }
        }
        list.add(0, kw);
        while (list.size() > MAX) {
            list.remove(list.size() - 1);
        }
        try {
            JSONArray arr = new JSONArray();
            for (String w : list) {
                arr.put(w);
            }
            FileOutputStream out = new FileOutputStream(file);
            out.write(arr.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception e) {
            KLog.w("SearchHis", "保存失败 " + e);
        }
    }

    public static void clear(Context ctx) {
        ensure(ctx);
        try {
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        } catch (Exception e) {
            KLog.w("SearchHis", "清空失败 " + e);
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
