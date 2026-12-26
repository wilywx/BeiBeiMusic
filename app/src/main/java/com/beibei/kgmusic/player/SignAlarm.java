package com.beibei.kgmusic.player;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.util.KLog;

import java.util.Calendar;

/** 每日签到闹钟（早上 9:00 后），配合 SignReceiver 执行。 */
public final class SignAlarm {

    private static final int REQ = 1001;

    private SignAlarm() {
    }

    public static void schedule(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = pending(ctx);
        am.cancel(pi);
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 9);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis()) {
            c.add(Calendar.DATE, 1);
        }
        long trigger = c.getTimeInMillis();
        if (Build.VERSION.SDK_INT >= 19) {
            am.setExact(AlarmManager.RTC, trigger, pi);
        } else {
            am.set(AlarmManager.RTC, trigger, pi);
        }
        KLog.i("SignAlarm", "签到闹钟已挂 " + c.getTime());
    }

    public static void cancel(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pending(ctx));
        }
    }

    private static PendingIntent pending(Context ctx) {
        Intent i = new Intent(ctx, SignReceiver.class);
        i.setAction(SignReceiver.ACTION_SIGN);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(ctx, REQ, i, flags);
    }

    /** App 启动时调用：仅 KG 音源且开关开着才挂。 */
    public static void maybeSchedule(Context ctx) {
        if (Prefs.isKgSource() && Prefs.isAutoSign() && Prefs.isLoggedIn()) {
            schedule(ctx);
        } else {
            cancel(ctx);
        }
    }
}
