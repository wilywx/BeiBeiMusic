package com.beibei.kgmusic.util;

import android.content.Context;

import com.beibei.kgmusic.data.Prefs;

/**
 * 全局界面缩放（设置页 DPI 档位）。
 *
 * 用 createConfigurationContext 覆盖 densityDpi，API 17 起可用，正好是本项目最低版本。
 * 基准 dpi 只在 Application 启动时采一次，避免 Activity 重建时反复乘系数导致越变越大。
 * 100% 档直接返回原 Context，不给系统默认行为添任何兼容性风险。
 */
public final class DpiUtil {

    private static int sBaseDensityDpi = 0;

    private DpiUtil() {
    }

    /** Application.onCreate 里调一次，记录系统原始 densityDpi。 */
    public static void init(Context ctx) {
        if (sBaseDensityDpi <= 0) {
            try {
                sBaseDensityDpi = ctx.getResources().getDisplayMetrics().densityDpi;
            } catch (Throwable t) {
                sBaseDensityDpi = 0;
            }
        }
    }

    /** @return 包了一层缩放配置的 Context；失败或 100% 档原样返回。 */
    public static Context wrap(Context base, int scaleIdx) {
        if (base == null || scaleIdx <= 0
                || scaleIdx >= Prefs.UI_SCALE_PERCENTS.length) {
            return base;
        }
        int baseDpi = sBaseDensityDpi;
        if (baseDpi <= 0) {
            try {
                baseDpi = base.getResources().getDisplayMetrics().densityDpi;
            } catch (Throwable t) {
                return base;
            }
        }
        try {
            android.content.res.Configuration c = new android.content.res.Configuration(
                    base.getResources().getConfiguration());
            int target = Math.round(baseDpi * Prefs.UI_SCALE_PERCENTS[scaleIdx] / 100f);
            c.densityDpi = target;
            KLog.i("DpiUtil", "界面缩放 " + Prefs.UI_SCALE_PERCENTS[scaleIdx]
                    + "% densityDpi " + baseDpi + " -> " + target);
            return base.createConfigurationContext(c);
        } catch (Throwable t) {
            KLog.w("DpiUtil", "界面缩放失败，沿用系统默认 " + t);
            return base;
        }
    }
}
