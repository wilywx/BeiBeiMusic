package com.beibei.kgmusic.util;

/** 统一日志出口：logcat 里按 TAG 前缀过滤，方便雷电模拟器排错。 */
public final class KLog {
    private KLog() {
    }

    public static void d(String tag, String msg) {
        android.util.Log.d("KAM|" + tag, msg);
    }

    public static void i(String tag, String msg) {
        android.util.Log.i("KAM|" + tag, msg);
    }

    public static void w(String tag, String msg) {
        android.util.Log.w("KAM|" + tag, msg);
    }

    public static void e(String tag, String msg, Throwable t) {
        android.util.Log.e("KAM|" + tag, msg, t);
    }

    public static void e(String tag, String msg) {
        android.util.Log.e("KAM|" + tag, msg, null);
    }
}
