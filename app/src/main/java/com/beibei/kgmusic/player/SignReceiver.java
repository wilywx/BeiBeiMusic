package com.beibei.kgmusic.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.ui.MainActivity;
import com.beibei.kgmusic.util.KLog;

/** 定时签到执行器：拉数据 → 判定文案 → 通知结果。 */
public final class SignReceiver extends BroadcastReceiver {

    public static final String ACTION_SIGN = "com.beibei.kgmusic.SIGN";

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent == null || !ACTION_SIGN.equals(intent.getAction())) {
            return;
        }
        if (!Prefs.isKgSource()) {
            return;
        }
                if (!Prefs.isLoggedIn() || Prefs.signedToday()) {
            KLog.d("SignReceiver", "未登录或今日已签，跳过");
            return;
        }
        KLog.i("SignReceiver", "自动签到触发");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String result;
                try {
                    result = sign(context);
                } catch (Throwable t) {
                    result = "签到未成功（异常）";
                    KLog.w("SignReceiver", "签到异常 " + t);
                }
                notifyResult(context, result);
            }
        }).start();
    }

    public static String sign(final Context context) throws Exception {
        com.beibei.kgmusic.net.KgApi api = new com.beibei.kgmusic.net.KgApi();
        org.json.JSONObject r = api.signIn();
        int code = com.beibei.kgmusic.net.Json.errCode(r);
        long adVip = com.beibei.kgmusic.net.Json.lng(r, "ad_vip_num");
        long hours = com.beibei.kgmusic.net.Json.lng(r, "recharge_hours");
        int status = com.beibei.kgmusic.net.Json.integer(r, "status");
        KLog.d("SignReceiver", "签到响应 ad_vip_num=" + adVip + " recharge_hours=" + hours
                + " code=" + code + " status=" + status);

        if (adVip > 0) {
            Prefs.markSignedToday();
            return "签到成功，领到 " + adVip + " 天 VIP";
        }
        if (hours > 0) {
            Prefs.markSignedToday();
            return "签到成功，升级奖励 " + hours + " 小时";
        }
        if (code == 131001) {
            return "今日暂不可领（131001：多为已签到或听歌时长未满）";
        }
        if (code == 0 && status != 0) {
            Prefs.markSignedToday();
            return "已领取今日 VIP";
        }
        String msg = com.beibei.kgmusic.net.Json.errText(r);
        if (msg.isEmpty()) {
            msg = "签到未成功（" + code + "）";
        }
        return msg;
    }

    /** 供 SignHelper 复用：自动领取成功后弹通知（包级可见）。 */
    static void notifyResult(Context context, String msg) {
        KLog.i("SignReceiver", "签到结果: " + msg);
        Intent open = new Intent(context, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(context)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("每日签到")
                .setContentText(msg)
                .setContentIntent(pi)
                .setAutoCancel(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel("sign", "签到",
                    NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(ch);
        }
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(2, b.getNotification());
    }
}
