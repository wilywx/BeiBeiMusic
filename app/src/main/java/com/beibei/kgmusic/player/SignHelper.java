package com.beibei.kgmusic.player;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.Json;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONObject;

/**
 * 自动签到触发器（登录态就绪即领，替代 9:00 闹钟方案）。
 *
 * 规则极简，不重复领取靠唯一的判定记录：
 * - 今日已领（Prefs.signedToday 落盘标记）→ 直接返回，当天所有触发点全部跳过；
 * - 领取成功（含服务端 code==0 && status!=0 的自愈分支）→ 落盘标记；
 * - 失败（131001 时长未满等）→ 不标记，下次冷启动再试，不在本会话内重试。
 *
 * 触发点只有一个：TvHomeActivity.onCreate（未登录跳转检查之后）。
 * 登录成功路径（扫码/短信/多账号）最终都落地到 TvHomeActivity，自然被覆盖。
 *
 * 提示与手动领取（doSign）完全一致：Toast + 签到卡片文案刷新，回调在主线程执行。
 */
public final class SignHelper {

    /** 领取结束回调（主线程）：success + 文案。 */
    public interface SignResult {
        void onResult(boolean success, String msg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private SignHelper() {
    }

    /** 登录 + 开关 + 今日未领 → 后台尝试领取一次，结果回主线程提示。 */
    public static void trySign(final Context ctx, final SignResult cb) {
        if (!Prefs.isKgSource()) {
            KLog.i("SignHelper", "当前为 KW 音源，跳过酷狗自动领取");
            return;
        }
        if (!Prefs.isLoggedIn()) {

            KLog.i("SignHelper", "未登录，跳过自动领取");
            return;
        }
        if (!Prefs.isAutoSign()) {
            KLog.i("SignHelper", "自动签到开关已关，跳过");
            return;
        }
        if (Prefs.signedToday()) {
            KLog.i("SignHelper", "今日已领（判定记录命中），跳过自动领取");
            return;
        }
        KLog.i("SignHelper", "登录态就绪，触发自动领取今日 VIP");
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean success = false;
                String msg = "签到未成功";
                try {
                    JSONObject r = new KgApi().signIn();
                    int code = Json.errCode(r);
                    long adVip = Json.lng(r, "ad_vip_num");
                    long hours = Json.lng(r, "recharge_hours");
                    int status = Json.integer(r, "status");
                    KLog.i("SignHelper", "签到响应 code=" + code + " ad_vip_num=" + adVip
                            + " recharge_hours=" + hours + " status=" + status);

                    if (adVip > 0) {
                        Prefs.markSignedToday();
                        success = true;
                        msg = "签到成功，领到 " + adVip + " 天 VIP";
                    } else if (hours > 0) {
                        Prefs.markSignedToday();
                        success = true;
                        msg = "签到成功，升级奖励 " + hours + " 小时";
                    } else if (code == 0 && status != 0) {
                        Prefs.markSignedToday();
                        success = true;
                        msg = "已领取今日 VIP";
                    } else if (code == 131001) {
                        msg = "今日暂不可领（131001：多为已签到或听歌时长未满）";
                        KLog.i("SignHelper", "131001：不标记，下次冷启动再试");
                    } else {
                        msg = "签到未成功（" + code + "）";
                        KLog.w("SignHelper", "签到失败 code=" + code + " " + Json.errText(r));
                    }
                } catch (Throwable t) {
                    msg = "签到未成功（异常）";
                    KLog.w("SignHelper", "签到异常 " + t);
                }
                final boolean ok = success;
                final String fm = msg;
                KLog.i("SignHelper", "自动领取结束 success=" + success + " msg=" + msg);
                if (cb != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(ok, fm);
                        }
                    });
                }
            }
        }).start();
    }
}
