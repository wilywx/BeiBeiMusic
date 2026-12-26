package com.beibei.kgmusic.data;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 汽水场景模式封面缓存：sceneId → 封面 URL。
 * 汽水 /feed/mode/ 只给场景 id 和名字、不配封面；首页首次拉取该场景曲目流时
 * 取第一首有封面的歌当场景卡片封面，落盘后下次启动直接用，不再重复请求。
 */
public final class SceneCoverStore {

    private static final String SP = "scene_covers";
    private static final String PREFIX = "s";

    private SceneCoverStore() {
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** 取已缓存封面 URL；没有返回空串。 */
    public static String get(Context ctx, int sceneId) {
        if (ctx == null || sceneId <= 0) {
            return "";
        }
        try {
            String v = sp(ctx).getString(PREFIX + sceneId, "");
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 写入封面 URL（仅第一次需要；已有则覆盖）。 */
    public static void put(Context ctx, int sceneId, String url) {
        if (ctx == null || sceneId <= 0 || url == null || url.length() == 0) {
            return;
        }
        try {
            sp(ctx).edit().putString(PREFIX + sceneId, url).apply();
        } catch (Throwable ignored) {
        }
    }
}
