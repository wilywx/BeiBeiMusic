package com.beibei.kgmusic.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import com.beibei.kgmusic.net.Song;

import java.util.ArrayList;
import java.util.List;

/**
 * 全局配置 + 登录凭据（SharedPreferences）。
 * sessionId 是主凭据；token 备用；t1 辅助风控。三者登录后落盘。
 */
public final class Prefs {

    private static final String SP_NAME = "kamusic_prefs";
    private static final String KEY_MUSIC_SOURCE = "music_source";
    private static final String KEY_SESSION = "session_id";
    private static final String KEY_T1 = "t1";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_USERID = "userid";
    private static final String KEY_NICKNAME = "nickname";
    private static final String KEY_AVATAR = "avatar";
    private static final String KEY_VIP_TS = "vip_expire_ts";
    private static final String KEY_AUTOSIGN = "auto_sign";
    private static final String KEY_RESUME_PLAY = "resume_play";
    private static final String KEY_EXIT_ON_DOUBLE_BACK = "exit_on_double_back";
    private static final String KEY_PAUSE_ON_BT_DISCONNECT = "pause_on_bt_disconnect";
    private static final String KEY_LYRIC_FULL_FX = "lyric_full_fx2";
    private static final String KEY_SEEK_STEP = "seek_step_sec";
    private static final String KEY_SIGN_DATE = "sign_date";
    private static final String KEY_REAL_LOGIN = "real_login";

    public static final String SOURCE_KW = "kw";
    public static final String SOURCE_KG = "kg";
    public static final String SOURCE_QISHUI = "qishui";
    public static final String SOURCE_NETEASE = "netease";


    private static SharedPreferences sp;

    private Prefs() {
    }

    public static void init(Context ctx) {
        if (sp == null) {
            sp = ctx.getApplicationContext().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences p() {
        if (sp == null) {
            throw new IllegalStateException("Prefs 未初始化");
        }
        return sp;
    }

    // ---------- 登录凭据 ----------

    public static String getSessionId() {
        String v = p().getString(KEY_SESSION, "");
        return TextUtils.isEmpty(v) ? null : v;
    }

    public static void setSessionId(String v) {
        p().edit().putString(KEY_SESSION, v == null ? "" : v).apply();
    }

    public static String getT1() {
        String v = p().getString(KEY_T1, "");
        return TextUtils.isEmpty(v) ? null : v;
    }

    public static void setT1(String v) {
        p().edit().putString(KEY_T1, v == null ? "" : v).apply();
    }

    public static String getToken() {
        String v = p().getString(KEY_TOKEN, "");
        return TextUtils.isEmpty(v) ? null : v;
    }

    public static void setToken(String v) {
        p().edit().putString(KEY_TOKEN, v == null ? "" : v).apply();
    }

    public static String getUserId() {
        return p().getString(KEY_USERID, "");
    }

    public static void setUserId(String v) {
        p().edit().putString(KEY_USERID, v == null ? "" : v).apply();
    }

    public static String getNickname() {
        return p().getString(KEY_NICKNAME, "");
    }

    public static void setNickname(String v) {
        p().edit().putString(KEY_NICKNAME, v == null ? "" : v).apply();
    }

    public static String getAvatar() {
        return p().getString(KEY_AVATAR, "");
    }

    public static void setAvatar(String v) {
        p().edit().putString(KEY_AVATAR, v == null ? "" : v).apply();
    }

    public static long getVipExpireTs() {
        return p().getLong(KEY_VIP_TS, 0L);
    }

    public static void setVipExpireTs(long ts) {
        p().edit().putLong(KEY_VIP_TS, ts).apply();
    }

    public static boolean isLoggedIn() {
        // 显式登录标记：guest 会话（公开接口自动捕获）不算登录
        return p().getBoolean(KEY_REAL_LOGIN, false);
    }

    public static void markRealLogin() {
        p().edit().putBoolean(KEY_REAL_LOGIN, true).apply();
    }

    public static void clearCredentials() {
        p().edit()
                .remove(KEY_SESSION)
                .remove(KEY_T1)
                .remove(KEY_TOKEN)
                .remove(KEY_USERID)
                .remove(KEY_NICKNAME)
                .remove(KEY_AVATAR)
                .remove(KEY_VIP_TS)
                .remove(KEY_REAL_LOGIN)
                .apply();
    }

    // ---------- 配置项 ----------

    /** 当前音源：SOURCE_KW（默认，免登录）/ SOURCE_KG（酷狗，需登录）/ SOURCE_QISHUI（汽水，匿名补充源）/ SOURCE_NETEASE（网易云，匿名可用+登录全功能） */
    public static String getMusicSource() {
        String s = p().getString(KEY_MUSIC_SOURCE, SOURCE_KW);
        if (SOURCE_KG.equals(s)) {
            return SOURCE_KG;
        }
        if (SOURCE_QISHUI.equals(s)) {
            return SOURCE_QISHUI;
        }
        if (SOURCE_NETEASE.equals(s)) {
            return SOURCE_NETEASE;
        }
        return SOURCE_KW;
    }

    public static void setMusicSource(String source) {
        String normalized = SOURCE_KW;
        if (SOURCE_KG.equals(source)) {
            normalized = SOURCE_KG;
        } else if (SOURCE_QISHUI.equals(source)) {
            normalized = SOURCE_QISHUI;
        } else if (SOURCE_NETEASE.equals(source)) {
            normalized = SOURCE_NETEASE;
        }
        p().edit().putString(KEY_MUSIC_SOURCE, normalized).apply();
    }

    public static boolean isKgSource() {
        return SOURCE_KG.equals(getMusicSource());
    }

    public static boolean isQishuiSource() {
        return SOURCE_QISHUI.equals(getMusicSource());
    }

    public static boolean isNeteaseSource() {
        return SOURCE_NETEASE.equals(getMusicSource());
    }

    public static boolean isKwSource() {
        return SOURCE_KW.equals(getMusicSource());
    }

    public static String getMusicSourceLabel() {
        if (isKgSource()) {
            return "酷狗（需登陆，自动签VIP）";
        }
        if (isQishuiSource()) {
            return "汽水（免登陆，场景模式）";
        }
        if (isNeteaseSource()) {
            return "网易云（登录同步歌单）";
        }
        return "酷我（免登陆）";
    }

    public static boolean isAutoSign() {
        return p().getBoolean(KEY_AUTOSIGN, true);
    }

    public static void setAutoSign(boolean v) {
        p().edit().putBoolean(KEY_AUTOSIGN, v).apply();
    }

    /** 启动时是否恢复上次播放的队列与进度并自动播放，默认开。 */
    public static boolean isResumePlay() {
        return p().getBoolean(KEY_RESUME_PLAY, true);
    }

    public static void setResumePlay(boolean v) {
        p().edit().putBoolean(KEY_RESUME_PLAY, v).apply();
    }

    /** 双击返回是否真退出（停播放+清栈），默认开；关则只最小化到后台继续播。 */
    public static boolean isExitOnDoubleBack() {
        return p().getBoolean(KEY_EXIT_ON_DOUBLE_BACK, true);
    }

    public static void setExitOnDoubleBack(boolean v) {
        p().edit().putBoolean(KEY_EXIT_ON_DOUBLE_BACK, v).apply();
    }

    /** 蓝牙/耳机断开（音频改走扬声器）时自动暂停播放，默认开。 */
    public static boolean isPauseOnBtDisconnect() {
        return p().getBoolean(KEY_PAUSE_ON_BT_DISCONNECT, true);
    }

    public static void setPauseOnBtDisconnect(boolean v) {
        p().edit().putBoolean(KEY_PAUSE_ON_BT_DISCONNECT, v).apply();
    }

    /** 大屏播放页歌词是否开「星尘音浪」背景特效，默认开（关掉更省电，老车机可选）。 */
    public static boolean isLyricFullFx() {
        return p().getBoolean(KEY_LYRIC_FULL_FX, true);
    }

    public static void setLyricFullFx(boolean v) {
        p().edit().putBoolean(KEY_LYRIC_FULL_FX, v).apply();
    }

    /** 遥控器在进度条上按左右时快退/快进的秒数，默认 10 秒。 */
    public static final int[] SEEK_STEPS = {5, 10, 15, 30};

    // 歌词字号档位：横屏电视上默认 16sp 偏小，可调 13/16/19/22/25（等差 3sp）
    private static final String KEY_LYRIC_SIZE = "lyric_size_idx";
    public static final int[] LYRIC_BASE_SPS = {13, 16, 19, 22, 25};

    // 界面缩放：不改系统 DPI，只在 App 内部把 density 放大。
    // 档 0 = 100% 跟随系统；4 档放大，上限 160% 防止卡片挤出屏幕。
    private static final String KEY_UI_SCALE = "ui_scale_idx";
    public static final int[] UI_SCALE_PERCENTS = {100, 115, 130, 145, 160};

    // 导航悬浮歌词（高德全屏时看歌词 + 暂停/下一曲）
    private static final String KEY_FLOAT_LYRIC_ON = "float_lyric_on";
    private static final String KEY_FLOAT_STYLE = "float_style_idx";
    private static final String KEY_FLOAT_LINES = "float_lines";
    private static final String KEY_FLOAT_ALPHA = "float_alpha_idx";
    private static final String KEY_FLOAT_X = "float_x";
    private static final String KEY_FLOAT_Y = "float_y";
    private static final String KEY_FLOAT_WIDTH = "float_width_idx";
    /** V5.69：宽度直接存 dp，支持任意数值；旧 idx 自动迁移。 */
    private static final String KEY_FLOAT_WIDTH_DP = "float_width_dp";
    private static final String KEY_FLOAT_CONTROLS = "float_controls";
    private static final String KEY_FLOAT_TEXT_COLOR = "float_text_color_idx";
    private static final String KEY_FLOAT_BTN_COLOR = "float_btn_color_idx";
    private static final String KEY_FLOAT_HEIGHT = "float_height_idx";
    private static final String KEY_FLOAT_WIDTH_MODE = "float_width_mode";
    /** V5.69：歌词中段留白避摄像头。V5.73 起直接存 dp，支持自定义；旧档位索引自动迁移。 */
    private static final String KEY_FLOAT_CAM_GAP = "float_cam_gap";
    private static final String KEY_FLOAT_CAM_GAP_DP = "float_cam_gap_dp";
    public static final int[] FLOAT_WIDTHS = {120, 160, 200, 240, 280, 320, 360};
    public static final String[] FLOAT_STYLES = {"深色磨砂", "深色实心", "浅色卡片", "极简描边",
            "全透明"};
    public static final int[] FLOAT_ALPHAS = {60, 80, 95};
    public static final String[] FLOAT_TEXT_COLORS = {"跟随外观", "纯白", "暖白", "沙金", "浅青",
            "玫红"};
    public static final int[] FLOAT_TEXT_COLOR_VALUES = {0, 0xFFFFFFFF, 0xFFFFF2DC,
            0xFFD6A57E, 0xFF9FE3E0, 0xFFE11D48};
    public static final String[] FLOAT_BTN_COLORS = {"跟随外观", "纯白", "沙金", "浅青", "玫红",
            "封面主题色"};
    public static final int[] FLOAT_BTN_COLOR_VALUES = {0, 0xFFFFFFFF, 0xFFD6A57E, 0xFF9FE3E0,
            0xFFE11D48, -1};
    /** 自动 = 有控制按钮 52dp / 无按钮 32dp（灵动岛式细条），可手动覆盖。 */
    public static final String[] FLOAT_HEIGHTS = {"自动", "紧凑", "标准", "宽松"};
    public static final int[] FLOAT_HEIGHT_DP = {0, 32, 40, 52};
    public static final String[] FLOAT_WIDTH_MODES = {"固定宽度", "随歌词自适应"};
    /** 中间留白预设档（dp），另有自定义任意值；0 = 不避让。 */
    public static final int[] FLOAT_CAM_GAPS = {0, 8, 16, 24, 32, 48, 64, 88};

    public static int getLyricSizeIdx() {
        int v = p().getInt(KEY_LYRIC_SIZE, 1);
        return v >= 0 && v < LYRIC_BASE_SPS.length ? v : 1;
    }

    public static float getLyricBaseSp() {
        return LYRIC_BASE_SPS[getLyricSizeIdx()];
    }

    public static void setLyricSizeIdx(int idx) {
        p().edit().putInt(KEY_LYRIC_SIZE, idx).apply();
    }

    /** 在 13/15/17/19sp 里轮换到下一档。 */
    public static int nextLyricSizeIdx() {
        return (getLyricSizeIdx() + 1) % LYRIC_BASE_SPS.length;
    }

    public static int getUiScaleIdx() {
        int v = p().getInt(KEY_UI_SCALE, 0);
        return v >= 0 && v < UI_SCALE_PERCENTS.length ? v : 0;
    }

    public static void setUiScaleIdx(int idx) {
        p().edit().putInt(KEY_UI_SCALE, idx).apply();
    }

    /** 轮换到下一档；到顶后回到 100%（系统默认）。 */
    public static int nextUiScaleIdx() {
        return (getUiScaleIdx() + 1) % UI_SCALE_PERCENTS.length;
    }

    // ---------- 悬浮歌词 ----------
    public static boolean isFloatLyric() {
        return p().getBoolean(KEY_FLOAT_LYRIC_ON, false);
    }

    public static void setFloatLyric(boolean v) {
        p().edit().putBoolean(KEY_FLOAT_LYRIC_ON, v).apply();
    }

    public static int getFloatStyle() {
        int v = p().getInt(KEY_FLOAT_STYLE, 0);
        return v >= 0 && v < FLOAT_STYLES.length ? v : 0;
    }

    public static void setFloatStyle(int v) {
        p().edit().putInt(KEY_FLOAT_STYLE, v).apply();
    }

    /** 1 = 一行（默认），2 = 两行（当前 + 下一行）。 */
    public static int getFloatLines() {
        int v = p().getInt(KEY_FLOAT_LINES, 2);
        return v == 2 ? 2 : 1;
    }

    public static void setFloatLines(int v) {
        p().edit().putInt(KEY_FLOAT_LINES, v == 2 ? 2 : 1).apply();
    }

    public static int getFloatAlphaIdx() {
        int v = p().getInt(KEY_FLOAT_ALPHA, 1);
        return v >= 0 && v < FLOAT_ALPHAS.length ? v : 1;
    }

    public static void setFloatAlphaIdx(int v) {
        p().edit().putInt(KEY_FLOAT_ALPHA, v).apply();
    }

    /** 未拖动过返回 -1，控制器据此用默认位置。 */
    public static int getFloatX() {
        return p().getInt(KEY_FLOAT_X, -1);
    }

    public static int getFloatY() {
        return p().getInt(KEY_FLOAT_Y, -1);
    }

    public static void setFloatPos(int x, int y) {
        p().edit().putInt(KEY_FLOAT_X, x).putInt(KEY_FLOAT_Y, y).apply();
    }

    /** 悬浮位置复位：删掉坐标，下次显示回默认右下角。 */
    public static void resetFloatPos() {
        p().edit().remove(KEY_FLOAT_X).remove(KEY_FLOAT_Y).apply();
    }

    /** 是否存过悬浮坐标。不能用 <0 判断"没拖过"——拖到状态栏时 y 就是负数。 */
    public static boolean hasFloatPos() {
        return p().contains(KEY_FLOAT_X) && p().contains(KEY_FLOAT_Y);
    }

    /** 悬浮条宽度（dp），默认 280，可自定义 80~600；旧档位索引自动迁移一次。 */
    public static int getFloatWidthDp() {
        if (p().contains(KEY_FLOAT_WIDTH_DP)) {
            int v = p().getInt(KEY_FLOAT_WIDTH_DP, 280);
            return v >= 80 && v <= 600 ? v : 280;
        }
        int oldIdx = p().getInt(KEY_FLOAT_WIDTH, 1);
        int[] legacy = {240, 280, 320, 360};
        int v = oldIdx >= 0 && oldIdx < legacy.length ? legacy[oldIdx] : 280;
        p().edit().putInt(KEY_FLOAT_WIDTH_DP, v).apply();
        return v;
    }

    public static void setFloatWidthDp(int v) {
        p().edit().putInt(KEY_FLOAT_WIDTH_DP, v >= 80 && v <= 600 ? v : 280).apply();
    }

    /** 点行轮换到下一预设档；到顶或非预设值回到最小档。 */
    public static int nextFloatWidthDp() {
        int cur = getFloatWidthDp();
        for (int w : FLOAT_WIDTHS) {
            if (w > cur) {
                return w;
            }
        }
        return FLOAT_WIDTHS[0];
    }

    /** 控制按钮（暂停/下一曲）显示与否，默认开；关掉后只剩歌词，更接近灵动岛。 */
    public static boolean hasFloatControls() {
        return p().getBoolean(KEY_FLOAT_CONTROLS, true);
    }

    public static void setFloatControls(boolean v) {
        p().edit().putBoolean(KEY_FLOAT_CONTROLS, v).apply();
    }

    public static int getFloatTextColorIdx() {
        int v = p().getInt(KEY_FLOAT_TEXT_COLOR, 0);
        return v >= 0 && v < FLOAT_TEXT_COLORS.length ? v : 0;
    }

    public static void setFloatTextColorIdx(int v) {
        p().edit().putInt(KEY_FLOAT_TEXT_COLOR, v).apply();
    }

    public static int getFloatBtnColorIdx() {
        int v = p().getInt(KEY_FLOAT_BTN_COLOR, 0);
        return v >= 0 && v < FLOAT_BTN_COLORS.length ? v : 0;
    }

    public static void setFloatBtnColorIdx(int v) {
        p().edit().putInt(KEY_FLOAT_BTN_COLOR, v).apply();
    }

    public static int getFloatHeightIdx() {
        int v = p().getInt(KEY_FLOAT_HEIGHT, 0);
        return v >= 0 && v < FLOAT_HEIGHTS.length ? v : 0;
    }

    public static void setFloatHeightIdx(int v) {
        p().edit().putInt(KEY_FLOAT_HEIGHT, v).apply();
    }

    /** 0 = 固定宽档；1 = 随歌词自适应（短句收紧，长句撑到上限再跑马灯）。 */
    public static int getFloatWidthMode() {
        int v = p().getInt(KEY_FLOAT_WIDTH_MODE, 0);
        return v == 1 ? 1 : 0;
    }

    public static void setFloatWidthMode(int v) {
        p().edit().putInt(KEY_FLOAT_WIDTH_MODE, v == 1 ? 1 : 0).apply();
    }

    /** 中间留白（dp），默认 0（不避让），可自定义 0~200；旧档位索引自动迁移一次。 */
    public static int getFloatCamGapDp() {
        if (p().contains(KEY_FLOAT_CAM_GAP_DP)) {
            int v = p().getInt(KEY_FLOAT_CAM_GAP_DP, 0);
            return v >= 0 && v <= 200 ? v : 0;
        }
        int oldIdx = p().getInt(KEY_FLOAT_CAM_GAP, 0);
        int[] legacy = {0, 16, 32, 48, 64, 88};
        int v = oldIdx >= 0 && oldIdx < legacy.length ? legacy[oldIdx] : 0;
        p().edit().putInt(KEY_FLOAT_CAM_GAP_DP, v).apply();
        return v;
    }

    public static void setFloatCamGapDp(int v) {
        p().edit().putInt(KEY_FLOAT_CAM_GAP_DP, v >= 0 && v <= 200 ? v : 0).apply();
    }

    /** 点行轮换到下一预设档；到顶或非预设值回到 0。 */
    public static int nextFloatCamGapDp() {
        int cur = getFloatCamGapDp();
        for (int g : FLOAT_CAM_GAPS) {
            if (g > cur) {
                return g;
            }
        }
        return FLOAT_CAM_GAPS[0];
    }

    // 封面取色主题色开关
    private static final String KEY_ACCENT_AUTO = "accent_auto_on";
    private static final String KEY_ATMOS_BG = "atmos_bg_on";
    private static final String KEY_COVER_BG = "cover_bg_on";
    /** 主题色自动换（跟封面取色），默认开。 */
    public static boolean isAccentAuto() {
        return p().getBoolean(KEY_ACCENT_AUTO, true);
    }
    public static void setAccentAuto(boolean v) {
        p().edit().putBoolean(KEY_ACCENT_AUTO, v).apply();
    }
    /** 大播放器氛围背景，默认开。 */
    public static boolean isAtmosBg() {
        return p().getBoolean(KEY_ATMOS_BG, true);
    }
    public static void setAtmosBg(boolean v) {
        p().edit().putBoolean(KEY_ATMOS_BG, v).apply();
    }

    /** 大播放器封面背景（专辑图淡淡放大铺满全屏），默认开。 */
    public static boolean isCoverBg() {
        return p().getBoolean(KEY_COVER_BG, true);
    }

    public static void setCoverBg(boolean v) {
        p().edit().putBoolean(KEY_COVER_BG, v).apply();
    }

    public static int getSeekStepSec() {
        int v = p().getInt(KEY_SEEK_STEP, 10);
        for (int s : SEEK_STEPS) {
            if (s == v) {
                return v;
            }
        }
        return 10;
    }

    public static void setSeekStepSec(int sec) {
        p().edit().putInt(KEY_SEEK_STEP, sec).apply();
    }

    /** 在 5/10/15/30 里轮换到下一档。 */
    public static int nextSeekStepSec() {
        int cur = getSeekStepSec();
        for (int i = 0; i < SEEK_STEPS.length; i++) {
            if (SEEK_STEPS[i] == cur) {
                return SEEK_STEPS[(i + 1) % SEEK_STEPS.length];
            }
        }
        return 10;
    }

    // ---------- 签到去重 ----------

    /** 本地 signDate（yyyy-MM-dd），同一天不重复签到。 */
    public static String getSignDate() {
        return p().getString(KEY_SIGN_DATE, "");
    }

    public static void setSignDate(String date) {
        p().edit().putString(KEY_SIGN_DATE, date).apply();
    }

    public static String today() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(new java.util.Date());
    }

    public static boolean signedToday() {
        return today().equals(getSignDate());
    }

    // ---------- 登录态导出 / 导入 ----------
    // 一串可复制文本：KGKG1:<base64(json)>。包含全部鉴权字段，换设备直接粘贴复用。
    private static final String CRED_PREFIX = "KGKG1:";

    public static String exportCredential() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("v", 1);
            o.put("sid", nullToEmpty(getSessionId()));
            o.put("t1", nullToEmpty(getT1()));
            o.put("tk", nullToEmpty(getToken()));
            o.put("uid", getUserId());
            o.put("nick", getNickname());
            byte[] raw = o.toString().getBytes("UTF-8");
            return CRED_PREFIX + android.util.Base64.encodeToString(
                    raw, android.util.Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** @return true 表示格式正确并已写入；false 表示串无效。 */
    public static boolean importCredential(String text) {
        if (text == null) {
            return false;
        }
        String s = text.trim();
        if (!s.startsWith(CRED_PREFIX)) {
            return false;
        }
        try {
            String b64 = s.substring(CRED_PREFIX.length()).trim();
            byte[] raw = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP);
            org.json.JSONObject o = new org.json.JSONObject(new String(raw, "UTF-8"));
            String sid = o.optString("sid", "");
            String uid = o.optString("uid", "");
            if (sid.isEmpty() || uid.isEmpty()) {
                return false;
            }
            setSessionId(sid);
            setT1(o.optString("t1", ""));
            setToken(o.optString("tk", ""));
            setUserId(uid);
            String nick = o.optString("nick", "");
            setNickname(nick.isEmpty() ? "酷狗用户" : nick);
            markRealLogin();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }

    public static void markSignedToday() {
        setSignDate(today());
    }
}
