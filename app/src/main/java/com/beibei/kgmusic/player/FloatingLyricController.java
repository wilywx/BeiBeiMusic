package com.beibei.kgmusic.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.ui.PlayerActivity;
import com.beibei.kgmusic.util.DpiUtil;
import com.beibei.kgmusic.util.KLog;

/**
 * 导航悬浮歌词（高德全屏时看歌词 + 暂停/下一曲）。
 *
 * 由 MusicService 持有，不单独起服务：生命周期跟播放走，零额外通知。
 * 视图全部代码构建（不引新布局资源），四套外观用 GradientDrawable 画，零 PNG。
 * 窗口 FLAG_NOT_FOCUSABLE：绝不抢高德的遥控焦点，否则导航左右键失灵。
 */
final class FloatingLyricController {

    static final String ACTION_CONFIG = "com.beibei.kgmusic.FLOAT_CONFIG";

    private final Context app;
    private Context themed;
    private WindowManager wm;
    private View root;
    private TextView tvNow;
    /** 摄像头留白 > 0 时：歌词后半段放这里，中间用 spacer 空出来。 */
    private TextView tvNowRight;
    private TextView tvNext;
    private IconButtonView btnPlay;
    private boolean added;
    private boolean hiddenThisSession;
    private String hiddenForTitle;
    private int viewW;
    private int viewH;
    /** 窗口实际坐标（像素，相对屏幕左上）。不依赖 WindowManager 内部 lp 实例，重建/落盘都用它。
     *  用 MIN_VALUE 表示"从未设置"，因为拖到状态栏/屏幕顶部时 y 会是负数，-1 不能当哨兵。 */
    private int curX = Integer.MIN_VALUE;
    private int curY = Integer.MIN_VALUE;
    /** 当前挂载用的 lp 实例（拖动直接改它，不再从 view.getLayoutParams() 回读）。 */
    private WindowManager.LayoutParams curLp;

    private final Handler tapHandler = new Handler();
    private long lastTapAt;
    private Runnable pendingOpen;
    /** 分左右时右段跑马灯的延迟启动任务（仅 camGap>0 使用，单条模式不碰）。 */
    private Runnable pendingMarqueeStart;

    /** 本地歌词循环（500ms）：直接读服务静态 floatLyricNow/Next，不再靠广播喂。
     *  服务 ticker 已在更新这两个字段，这里零成本同步。 */
    private final Runnable lyricTicker = new Runnable() {
        @Override
        public void run() {
            if (root != null) {
                update(MusicService.floatLyricNow, MusicService.floatLyricNext,
                        MusicService.isPlaying,
                        MusicService.currentSong == null ? null : MusicService.currentSong.title);
            }
            tapHandler.postDelayed(this, 500);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (MusicService.STATE_CHANGED.equals(a)) {
                String now = intent.getStringExtra("lyricNow");
                String next = intent.getStringExtra("lyricNext");
                boolean playing = intent.getBooleanExtra("playing", false);
                String title = intent.getStringExtra("title");
                update(now, next, playing, title);
            } else if (ACTION_CONFIG.equals(a)) {
                rebuild();
            }
        }
    };

    FloatingLyricController(Context app) {
        this.app = app;
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        IntentFilter f = new IntentFilter();
        f.addAction(MusicService.STATE_CHANGED);
        f.addAction(ACTION_CONFIG);
        app.registerReceiver(receiver, f);
        rebuild();
        tapHandler.post(lyricTicker);
    }

    void destroy() {
        if (pendingOpen != null) {
            tapHandler.removeCallbacks(pendingOpen);
            pendingOpen = null;
        }
        tapHandler.removeCallbacks(lyricTicker);
        removeView();
        try {
            app.unregisterReceiver(receiver);
        } catch (Throwable ignored) {
        }
    }

    /** 位置复位：清掉落盘坐标和内存坐标，重建窗口回默认右下角。 */
    void resetPosition() {
        Prefs.resetFloatPos();
        curX = Integer.MIN_VALUE;
        curY = Integer.MIN_VALUE;
        rebuild();
    }

    /** 配置变了（开关/外观/行数/透明度/DPI）整块重建。 */
    void rebuild() {
        if (pendingOpen != null) {
            tapHandler.removeCallbacks(pendingOpen);
            pendingOpen = null;
        }
        removeView();
        hiddenThisSession = false;
        hiddenForTitle = null;
        if (!Prefs.isFloatLyric()) {
            return;
        }
        try {
            themed = DpiUtil.wrap(app, Prefs.getUiScaleIdx());
            buildView();
        } catch (Throwable t) {
            KLog.w("FloatLyric", "构建失败（静默关闭） " + t);
            root = null;
        }
    }

    private void removeView() {
        if (added && root != null) {
            try {
                wm.removeView(root);
            } catch (Throwable ignored) {
            }
        }
        if (pendingMarqueeStart != null) {
            tapHandler.removeCallbacks(pendingMarqueeStart);
            pendingMarqueeStart = null;
        }
        added = false;
        root = null;
        curLp = null;
        btnPlay = null;
        tvNow = null;
        tvNowRight = null;
        tvNext = null;
    }

    private int dp(float v) {
        return Math.round(v * themed.getResources().getDisplayMetrics().density);
    }

    private void buildView() {
        int style = Prefs.getFloatStyle();
        int alpha = Prefs.FLOAT_ALPHAS[Prefs.getFloatAlphaIdx()];
        int bgAlpha = Math.round(255f * alpha / 100f);
        boolean controls = Prefs.hasFloatControls();
        btnPlay = null; // 关掉控制按钮后不许留旧引用
        int heightDp = floatHeightDp(controls);
        int radiusDp = Math.min(heightDp / 2, 20); // 胶囊：圆角跟随高度

        LinearLayout box = new LinearLayout(themed);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(radiusDp));
        if (style == 4) {
            // 全透明：无底无描边；透明度档位改作用于文字/按钮
            bg.setColor(Color.TRANSPARENT);
        } else if (style == 2) {
            bg.setColor(Color.argb(bgAlpha, 0xFF, 0xFF, 0xFF));
            bg.setStroke(dp(1), 0x33000000);
        } else if (style == 3) {
            bg.setColor(Color.argb(Math.min(bgAlpha, 90), 0x00, 0x00, 0x00));
            bg.setStroke(dp(1), Color.argb(bgAlpha, 0xFF, 0xFF, 0xFF));
        } else if (style == 1) {
            bg.setColor(Color.argb(bgAlpha, 0x16, 0x16, 0x18));
        } else {
            bg.setColor(Color.argb(bgAlpha, 0x1C, 0x1C, 0x1E));
        }
        box.setBackgroundDrawable(bg);
        // 跑马灯的触发判定用 TextView 矩形宽度，胶囊圆角内侧本可显示文字，
        // 但原来 box 左右各 10dp + lyricArea 右侧 8dp 把矩形边界挤在圆角里头，
        // 短句被误判"超宽"触发滚动，且滚不到圆角末端。收紧到 ~6dp（大于圆角
        // 在文字半高处的水平内缩 ~3.5dp，文字不溢出弧线）。
        int padH = (style == 4) ? dp(2) : dp(5);
        int padV = (style == 4) ? dp(2) : dp(6);
        box.setPadding(padH, padV, padH, padV);
        box.setMinimumHeight(dp(heightDp));

        int textIdx = Prefs.getFloatTextColorIdx();
        int textMain = (textIdx > 0) ? Prefs.FLOAT_TEXT_COLOR_VALUES[textIdx]
                : ((style == 2) ? 0xFF202124 : 0xFFFFFFFF);
        if (style == 4) {
            textMain = scaleAlpha(textMain, bgAlpha);
        }
        int textSub = scaleAlpha(textMain, 176);
        int btnIdx = Prefs.getFloatBtnColorIdx();
        int iconColor;
        if (btnIdx == 5) {
            iconColor = MusicService.accentColor; // 封面主题色
        } else if (btnIdx > 0) {
            iconColor = Prefs.FLOAT_BTN_COLOR_VALUES[btnIdx];
        } else {
            iconColor = (style == 2) ? 0xFF202124 : 0xFFFFFFFF;
        }
        if (style == 4) {
            iconColor = scaleAlpha(iconColor, bgAlpha);
        }
        int btnFill = (style == 4) ? 0x33000000
                : ((style == 2) ? 0x14000000 : 0x2EFFFFFF);
        int btnStroke = (style == 4) ? Color.TRANSPARENT
                : ((style == 2) ? 0x33000000 : Color.argb(bgAlpha, 0xFF, 0xFF, 0xFF));

        LinearLayout lyricArea = new LinearLayout(themed);
        lyricArea.setOrientation(LinearLayout.VERTICAL);
        lyricArea.setPadding(0, dp(2), dp(1), dp(2));
        LinearLayout.LayoutParams lyricLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lyricArea.setLayoutParams(lyricLp);

        int camGapDp = Prefs.getFloatCamGapDp();
        // 摄像头留白：歌词从中间劈两半，中间插 spacer 空出来（如 123456789 → 1234 [空] 56789）
        LinearLayout nowRow = new LinearLayout(themed);
        nowRow.setOrientation(LinearLayout.HORIZONTAL);
        nowRow.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        tvNow = new TextView(themed);
        tvNow.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        tvNow.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        tvNow.setTextColor(textMain);
        if (style == 4) {
            tvNow.setShadowLayer(dp(2), 0f, 0f, 0x99000000); // 全透明底：浅色地图上白字仍可读
        }
        tvNow.setSingleLine(true);
        // 长歌词跑马灯滚动（setSelected 驱动，不依赖窗口焦点）；短歌词静止
        tvNow.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        tvNow.setMarqueeRepeatLimit(-1); // 无限循环：滚到末尾后从头再来，不中途停
        tvNow.setSelected(true);
        nowRow.addView(tvNow);
        if (camGapDp > 0) {
            // 摄像头留白：左半固定不滚动（放不下就末尾截断），右半负责滚动长句
            tvNow.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvNow.setSelected(false);
            // 左半贴中缝右对齐、右半贴中缝左对齐，文字向中间空白靠拢
            tvNow.setGravity(Gravity.RIGHT);
            nowRow.addView(gap(dp(camGapDp)));
            tvNowRight = new TextView(themed);
            tvNowRight.setLayoutParams(new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tvNowRight.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            tvNowRight.setTextColor(textMain);
            if (style == 4) {
                tvNowRight.setShadowLayer(dp(2), 0f, 0f, 0x99000000);
            }
            tvNowRight.setSingleLine(true);
            tvNowRight.setGravity(Gravity.LEFT);
            tvNowRight.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            tvNowRight.setMarqueeRepeatLimit(-1); // 无限循环
            tvNowRight.setSelected(true);
            nowRow.addView(tvNowRight);
        } else {
            tvNowRight = null;
        }
        lyricArea.addView(nowRow);
        tvNext = new TextView(themed);
        tvNext.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f);
        tvNext.setTextColor(textSub);
        if (style == 4) {
            tvNext.setShadowLayer(dp(2), 0f, 0f, 0x99000000);
        }
        tvNext.setSingleLine(true);
        tvNext.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lyricArea.addView(tvNext);
        attachLyricGestures(lyricArea);
        box.addView(lyricArea);

        if (controls) {
            btnPlay = new IconButtonView(themed, IconButtonView.ICON_PLAY_PAUSE,
                    iconColor, btnFill, btnStroke, dp(1));
            btnPlay.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            btnPlay.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    app.startService(new Intent(app, MusicService.class)
                            .setAction(MusicService.ACTION_PLAY_PAUSE));
                }
            });
            box.addView(btnPlay);
            box.addView(gap(dp(6)));
            IconButtonView btnNext = new IconButtonView(themed, IconButtonView.ICON_NEXT,
                    iconColor, btnFill, btnStroke, dp(1));
            btnNext.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            btnNext.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    app.startService(new Intent(app, MusicService.class)
                            .setAction(MusicService.ACTION_NEXT));
                }
            });
            box.addView(btnNext);
        }

        root = box;
        int targetW;
        if (Prefs.getFloatWidthMode() == 0) {
            // 固定宽度：按钮位置钉死在右侧，宽度档位只影响歌词区长短
            targetW = dp(Prefs.getFloatWidthDp());
        } else {
            // 随歌词自适应：短句收紧成胶囊，长句撑到屏宽一半/360dp 上限后再跑马灯
            LinearLayout.LayoutParams lp =
                    (LinearLayout.LayoutParams) lyricArea.getLayoutParams();
            float oldWeight = lp.weight;
            int oldWidth = lp.width;
            lp.width = LinearLayout.LayoutParams.WRAP_CONTENT;
            lp.weight = 0f;
            root.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            wm.getDefaultDisplay().getMetrics(dm);
            int minW = dp(120);
            int maxW = Math.min(dp(360), Math.max(minW, dm.widthPixels / 2));
            targetW = Math.min(maxW, Math.max(minW, root.getMeasuredWidth()));
            lp.width = oldWidth;
            lp.weight = oldWeight;
        }
        root.measure(View.MeasureSpec.makeMeasureSpec(targetW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        viewW = root.getMeasuredWidth();
        viewH = Math.max(root.getMeasuredHeight(), dp(heightDp));
    }

    /** 自动档：有按钮 52dp，无按钮 32dp（灵动岛细条）；手动档覆盖。 */
    private static int floatHeightDp(boolean controls) {
        int h = Prefs.FLOAT_HEIGHT_DP[Prefs.getFloatHeightIdx()];
        return h > 0 ? h : (controls ? 52 : 32);
    }

    /** 按比例缩放颜色 alpha，保留 RGB。 */
    private static int scaleAlpha(int color, int factor255) {
        int a = Color.alpha(color) * factor255 / 255;
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    private View gap(int width) {
        View v = new View(themed);
        v.setLayoutParams(new LinearLayout.LayoutParams(width, dp(1)));
        return v;
    }

    /** 歌词区：点一下跳播放页；拖动改位置并落盘。 */
    private void attachLyricGestures(final View area) {
        area.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            int baseX, baseY;
            boolean moved;
            WindowManager.LayoutParams lp;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int a = e.getAction();
                if (a == MotionEvent.ACTION_DOWN) {
                    startX = (int) e.getRawX();
                    startY = (int) e.getRawY();
                    lp = added ? curLp : null;
                    baseX = curX;
                    baseY = curY;
                    moved = false;
                    return true;
                }
                if (a == MotionEvent.ACTION_MOVE) {
                    int dx = (int) e.getRawX() - startX;
                    int dy = (int) e.getRawY() - startY;
                    if (!moved && Math.abs(dx) + Math.abs(dy) > dp(8)) {
                        moved = true;
                        show(); // 拖动前确保已挂载
                        lp = curLp;
                        baseX = curX;
                        baseY = curY;
                    }
                    if (moved && lp != null) {
                        lp.x = baseX + dx;
                        lp.y = baseY + dy;
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Throwable ignored) {
                        }
                        curX = lp.x;
                        curY = lp.y;
                    }
                    return true;
                }
                if (a == MotionEvent.ACTION_UP) {
                    if (moved) {
                        if (lp != null) {
                            Prefs.setFloatPos(curX, curY);
                        }
                    } else {
                        long now = System.currentTimeMillis();
                        if (now - lastTapAt < 320L) {
                            if (pendingOpen != null) {
                                tapHandler.removeCallbacks(pendingOpen);
                                pendingOpen = null;
                            }
                            lastTapAt = 0L;
                            hiddenThisSession = true;
                            hiddenForTitle = MusicService.currentSong == null ? null
                                    : MusicService.currentSong.title;
                            removeView();
                            Toast.makeText(app, "已隐藏，下一曲重新显示", Toast.LENGTH_SHORT).show();
                        } else {
                            lastTapAt = now;
                            pendingOpen = new Runnable() {
                                @Override
                                public void run() {
                                    pendingOpen = null;
                                    Intent i = new Intent(app, PlayerActivity.class);
                                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    app.startActivity(i);
                                }
                            };
                            tapHandler.postDelayed(pendingOpen, 320L);
                        }
                    }
                    return true;
                }
                return false;
            }
        });
    }

    /** 文字没变就不 setText：TextView 每次 setText 都会把 MARQUEE 滚动进度归零重来，
     *  500ms ticker 无条件 setText 会让跑马灯永远停在开头附近、滚不到末尾。
     *  @return 文字是否真的改了（右段据此决定是否重启延迟滚动）。 */
    private static boolean setTextIfChanged(TextView tv, String s) {
        if (s == null) {
            s = "";
        }
        CharSequence old = tv.getText();
        if (old == null || !old.toString().equals(s)) {
            tv.setText(s);
            return true;
        }
        return false;
    }

    /** 仅分左右模式：右段文字变了才重新排一次延迟启动（约 1 秒），
     *  期间停住不滚；文字没变则不动它，滚动继续。单条歌词模式不调用。 */
    private void scheduleRightMarquee() {
        if (tvNowRight == null) {
            return;
        }
        if (pendingMarqueeStart != null) {
            tapHandler.removeCallbacks(pendingMarqueeStart);
        }
        tvNowRight.setSelected(false); // 先停住，别立刻滚
        pendingMarqueeStart = new Runnable() {
            @Override
            public void run() {
                pendingMarqueeStart = null;
                if (tvNowRight != null) {
                    tvNowRight.setSelected(true); // 1 秒后从头完整滚
                }
            }
        };
        tapHandler.postDelayed(pendingMarqueeStart, 1000L);
    }

    private void update(String now, String next, boolean playing, String title) {
        if (root == null) {
            // 视图被移除过（切歌加载空档 removeView 会置 root=null）：该显示就重建
            // 重新挂载，否则窗口永远回不来（老 bug：点下一曲后歌词消失）。
            if (hiddenThisSession) {
                String t = MusicService.currentSong == null ? null
                        : MusicService.currentSong.title;
                boolean sameSong = hiddenForTitle == null ? t == null
                        : hiddenForTitle.equals(t);
                if (sameSong) {
                    return; // 双击隐藏：同一首歌保持隐藏，下一曲自动恢复
                }
                hiddenThisSession = false;
                hiddenForTitle = null;
            }
            if (MusicService.isPlaying || !TextUtils.isEmpty(now)) {
                rebuild();
                if (root == null) {
                    return; // 重建失败（权限/构建异常）静默放弃
                }
            } else {
                return;
            }
        }
        if (hiddenThisSession) {
            // 下一首歌名变了才重置；同一首歌暂停/继续不会把隐藏的窗弹回来
            String t = MusicService.currentSong == null ? null : MusicService.currentSong.title;
            boolean sameSong = hiddenForTitle == null ? t == null : hiddenForTitle.equals(t);
            if (sameSong) {
                removeView();
                return;
            }
            hiddenThisSession = false;
            hiddenForTitle = null;
        }
        if (!MusicService.isPlaying && TextUtils.isEmpty(now)) {
            removeView();
            return;
        }
        int lines = Prefs.getFloatLines();
        String nowText = TextUtils.isEmpty(now)
                ? (TextUtils.isEmpty(title) ? "♪" : title) : now;
        if (tvNowRight != null) {
            // 摄像头留白：按左半"实际能显示多少字"动态分字，不写死比例。
            // 短句（两边都放得下）→ 均分居中；长句（超出总容量）→ 左边吃满固定、右边滚动。
            // 例：容量5字，4字→左2右2；12字→左5右7（右半超容量跑马灯）。
            int leftW = tvNow.getWidth() > 0 ? tvNow.getWidth() : tvNow.getMeasuredWidth();
            int fit = (leftW > 0 && nowText.length() > 0)
                    ? tvNow.getPaint().breakText(nowText, true, leftW, null) : 0;
            int len = nowText.length();
            int leftLen;
            if (fit <= 0 || len <= fit * 2) {
                leftLen = len / 2; // 两边放得下：居中均分
            } else {
                leftLen = fit;     // 超长：左边吃满可用宽度并固定
            }
            if (leftLen < 0) {
                leftLen = 0;
            } else if (leftLen > len) {
                leftLen = len;
            }
            setTextIfChanged(tvNow, nowText.substring(0, leftLen));
            if (setTextIfChanged(tvNowRight, nowText.substring(leftLen))) {
                scheduleRightMarquee(); // 只有右段文字真变了才重新计时 1 秒
            }
        } else {
            setTextIfChanged(tvNow, nowText);
        }
        tvNext.setVisibility(lines == 2 && !TextUtils.isEmpty(next) ? View.VISIBLE : View.GONE);
        setTextIfChanged(tvNext, next == null ? "" : next);
        if (btnPlay != null) {
            btnPlay.setPlaying(playing);
        }
        show();
    }

    private void show() {
        if (root == null || added) {
            return;
        }
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
        curLp = lp;
        // API26+ 必须用 TYPE_APPLICATION_OVERLAY；常量内联避免触发新类解析
        lp.type = Build.VERSION.SDK_INT >= 26 ? 2038 : 2003;
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        lp.format = android.graphics.PixelFormat.TRANSLUCENT;
        lp.width = viewW;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        wm.getDefaultDisplay().getMetrics(dm);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        // 哨兵是 MIN_VALUE 而不是 -1：拖到状态栏/屏幕顶部时 y 本来就是负数，
        // 用 <0 判"没拖过"会把合法位置当成默认，导致每改一次设置就复位。
        int x, y;
        if (curX != Integer.MIN_VALUE && curY != Integer.MIN_VALUE) {
            x = curX;
            y = curY;
        } else if (Prefs.hasFloatPos()) {
            x = Prefs.getFloatX();
            y = Prefs.getFloatY();
        } else {
            x = Math.max(0, dm.widthPixels - viewW - dp(12));
            y = Math.max(0, dm.heightPixels - viewH - dp(80));
        }
        // 左右钳到屏内；上下允许上探到 -viewH（拖到状态栏/顶部要能保住），
        // 但不允许整块飘出屏幕外
        x = Math.max(0, Math.min(x, Math.max(0, dm.widthPixels - viewW)));
        y = Math.max(-viewH, Math.min(y, Math.max(0, dm.heightPixels - viewH)));
        lp.x = x;
        lp.y = y;
        curX = x;
        curY = y;
        Prefs.setFloatPos(x, y); // 每次显示都同步落盘，改设置/重启坐标不丢
        try {
            wm.addView(root, lp);
            added = true;
        } catch (Throwable t) {
            KLog.w("FloatLyric", "悬浮窗addView失败（权限？） " + t);
        }
    }
}
