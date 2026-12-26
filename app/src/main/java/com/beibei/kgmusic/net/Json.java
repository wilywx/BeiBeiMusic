package com.beibei.kgmusic.net;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JSON 兜底解析：各接口错误字段不统一（error_code / errcode / error / errmsg / msg / message），
 * 统一在这里收口。
 */
public final class Json {
    private Json() {
    }

    /** 按候选 key 顺序取第一个非空字符串。org.json 的 optString 对 JSON null 返回字符串 "null"，这里统一当空。 */
    public static String str(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            if (TextUtils.isEmpty(k)) continue;
            try {
                String v = o.optString(k);
                if (!TextUtils.isEmpty(v) && !"null".equals(v)) return v;
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    public static long lng(JSONObject o, String... keys) {
        if (o == null) return 0L;
        for (String k : keys) {
            if (TextUtils.isEmpty(k)) continue;
            try {
                Object v = o.opt(k);
                if (v instanceof Number) return ((Number) v).longValue();
                if (v instanceof String) {
                    try {
                        return Long.parseLong(((String) v).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return 0L;
    }

    public static int integer(JSONObject o, String... keys) {
        return (int) lng(o, keys);
    }

    public static JSONObject obj(JSONObject o, String key) {
        if (o == null) return null;
        try {
            return o.optJSONObject(key);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按候选 key 顺序取第一个存在的 JSONObject。 */
    public static JSONObject obj(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            if (TextUtils.isEmpty(k)) continue;
            JSONObject v = obj(o, k);
            if (v != null) return v;
        }
        return null;
    }

    public static JSONArray arr(JSONObject o, String key) {
        if (o == null) return null;
        try {
            return o.optJSONArray(key);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 错误码：error_code / errcode / errorCode / code 兜底。 */
    public static int errCode(JSONObject o) {
        if (o == null) return 0;
        for (String k : new String[]{"error_code", "errcode", "errorCode", "code"}) {
            try {
                Object v = o.opt(k);
                if (v instanceof Number) return ((Number) v).intValue();
                if (v instanceof String) {
                    try {
                        return Integer.parseInt(((String) v).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    /** 错误文案：errmsg / msg / message / error / error_msg 兜底。 */
    public static String errText(JSONObject o) {
        return str(o, "errmsg", "msg", "message", "error", "error_msg", "errorMessage");
    }

    public static JSONObject parse(String body) throws JSONException {
        return new JSONObject(body);
    }

    public static String safeParseLog(String body) {
        return body == null ? "" : body;
    }
}
