package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.ImageLoader;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.WyDirect;
import com.beibei.kgmusic.player.MusicService;
import com.beibei.kgmusic.util.KLog;
import com.beibei.kgmusic.player.SignAlarm;
import com.beibei.kgmusic.player.SignHelper;

/** 设置页：账号信息（头像/昵称/VIP/签到）+ 功能开关 + 退出登录（全部本地直连，无远程配置）。 */
public final class SettingsActivity extends ScaledActivity {

    private View rowMusicSource;
    private TextView tvMusicSource;
    private TextView tvAccountSection;
    private ToggleView tgAutoSign;
    private View rowAutoSign;
    private ImageView accountAvatar;
    private TextView accountNickname;
    private TextView accountUserid;
    private View rowAccountVip;
    private TextView accountVip;
    private View rowAccountSign;
    private TextView accountSign;
    private View cardAccounts;
    private View blockKgAccount;
    private View blockWyAccount;
    private View dividerAccounts;
    private ImageView wyAvatar;
    private TextView wyNickname;
    private TextView wyUserid;
    private TextView btnWyLogin;
    private TextView btnWyExport;
    private TextView btnWyLogout;
    private TextView btnWyRefreshFp;
    private TextView btnKgLogin;
    private TextView btnExportCred;
    private TextView btnLogout;
    private ToggleView tgResumePlay;
    private ToggleView tgExitOnBack;
    private ToggleView tgPauseBt;
    private View rowResumePlay;
    private View rowExitOnBack;
    private View rowPauseBt;
    private View rowSeekStep;
    private View rowSleep;
    private View rowLyricSize;
    private TextView tvLyricSize;
    private View rowUiScale;
    private TextView tvUiScale;
    private ToggleView tgFloatLyric;
    private ToggleView tgFloatControls;
    private View rowFloatWidthMode;
    private TextView tvFloatWidthMode;
    private View rowFloatHeight;
    private TextView tvFloatHeight;
    private View rowFloatTextColor;
    private TextView tvFloatTextColor;
    private View rowFloatBtnColor;
    private TextView tvFloatBtnColor;
    private View rowFloatPosPreset;
    private TextView tvFloatPosPreset;
    private View rowFloatCamGap;
    private TextView tvFloatCamGap;
    private View rowFloatCamGapCustom;
    private TextView tvFloatCamGapCustom;
    private ToggleView tgAccentAuto;
    private ToggleView tgAtmosBg;
    private ToggleView tgCoverBg;
    private View rowFloatStyle;
    private TextView tvFloatStyle;
    private View rowFloatLines;
    private TextView tvFloatLines;
    private View rowFloatAlpha;
    private TextView tvFloatAlpha;
    private View rowFloatWidth;
    private TextView tvFloatWidth;
    private View rowFloatWidthCustom;
    private TextView tvFloatWidthCustom;
    private TextView tvSleepStatus;
    private final Handler sleepHandler = new Handler();
    private TextView tvSeekStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        rowMusicSource = findViewById(R.id.row_music_source);
        tvMusicSource = (TextView) findViewById(R.id.tv_music_source);
        tvAccountSection = (TextView) findViewById(R.id.tv_account_section);
        tgAutoSign = (ToggleView) findViewById(R.id.tg_auto_sign);
        rowAutoSign = findViewById(R.id.row_auto_sign);
        accountAvatar = (ImageView) findViewById(R.id.account_avatar);
        accountNickname = (TextView) findViewById(R.id.account_nickname);
        accountUserid = (TextView) findViewById(R.id.account_userid);
        rowAccountVip = findViewById(R.id.row_account_vip);
        accountVip = (TextView) findViewById(R.id.account_vip);
        rowAccountSign = findViewById(R.id.row_account_sign);
        accountSign = (TextView) findViewById(R.id.account_sign);
        btnKgLogin = (TextView) findViewById(R.id.btn_kg_login);
        btnExportCred = (TextView) findViewById(R.id.btn_export_cred);
        btnLogout = (TextView) findViewById(R.id.btn_logout);
        cardAccounts = findViewById(R.id.card_accounts);
        blockKgAccount = findViewById(R.id.block_kg_account);
        blockWyAccount = findViewById(R.id.block_wy_account);
        dividerAccounts = findViewById(R.id.divider_accounts);
        wyAvatar = (ImageView) findViewById(R.id.wy_avatar);
        wyNickname = (TextView) findViewById(R.id.wy_nickname);
        wyUserid = (TextView) findViewById(R.id.wy_userid);
        btnWyLogin = (TextView) findViewById(R.id.btn_wy_login);
        btnWyExport = (TextView) findViewById(R.id.btn_wy_export);
        btnWyLogout = (TextView) findViewById(R.id.btn_wy_logout);
        btnWyRefreshFp = (TextView) findViewById(R.id.btn_wy_refresh_fp);
        tgResumePlay = (ToggleView) findViewById(R.id.tg_resume_play);
        tgExitOnBack = (ToggleView) findViewById(R.id.tg_exit_on_back);
        tgPauseBt = (ToggleView) findViewById(R.id.tg_pause_bt);
        rowResumePlay = findViewById(R.id.row_resume_play);
        rowExitOnBack = findViewById(R.id.row_exit_on_back);
        rowPauseBt = findViewById(R.id.row_pause_bt);
        rowSeekStep = findViewById(R.id.row_seek_step);
        tvSeekStep = (TextView) findViewById(R.id.tv_seek_step);
        rowSleep = findViewById(R.id.row_sleep);
        rowLyricSize = findViewById(R.id.row_lyric_size);
        tvLyricSize = (TextView) findViewById(R.id.tv_lyric_size);
        rowUiScale = findViewById(R.id.row_ui_scale);
        tvUiScale = (TextView) findViewById(R.id.tv_ui_scale);
        tgFloatLyric = (ToggleView) findViewById(R.id.tg_float_lyric);
        tgFloatControls = (ToggleView) findViewById(R.id.tg_float_controls);
        rowFloatWidthMode = findViewById(R.id.row_float_width_mode);
        tvFloatWidthMode = (TextView) findViewById(R.id.tv_float_width_mode);
        rowFloatHeight = findViewById(R.id.row_float_height);
        tvFloatHeight = (TextView) findViewById(R.id.tv_float_height);
        rowFloatTextColor = findViewById(R.id.row_float_text_color);
        tvFloatTextColor = (TextView) findViewById(R.id.tv_float_text_color);
        rowFloatBtnColor = findViewById(R.id.row_float_btn_color);
        tvFloatBtnColor = (TextView) findViewById(R.id.tv_float_btn_color);
        rowFloatPosPreset = findViewById(R.id.row_float_pos_preset);
        tvFloatPosPreset = (TextView) findViewById(R.id.tv_float_pos_preset);
        rowFloatCamGap = findViewById(R.id.row_float_cam_gap);
        tvFloatCamGap = (TextView) findViewById(R.id.tv_float_cam_gap);
        rowFloatCamGapCustom = findViewById(R.id.row_float_cam_gap_custom);
        tvFloatCamGapCustom = (TextView) findViewById(R.id.tv_float_cam_gap_custom);
        tgAccentAuto = (ToggleView) findViewById(R.id.tg_accent_auto);
        tgAtmosBg = (ToggleView) findViewById(R.id.tg_atmos_bg);
        tgCoverBg = (ToggleView) findViewById(R.id.tg_cover_bg);
        rowFloatStyle = findViewById(R.id.row_float_style);
        tvFloatStyle = (TextView) findViewById(R.id.tv_float_style);
        rowFloatLines = findViewById(R.id.row_float_lines);
        tvFloatLines = (TextView) findViewById(R.id.tv_float_lines);
        rowFloatAlpha = findViewById(R.id.row_float_alpha);
        tvFloatAlpha = (TextView) findViewById(R.id.tv_float_alpha);
        rowFloatWidth = findViewById(R.id.row_float_width);
        tvFloatWidth = (TextView) findViewById(R.id.tv_float_width);
        rowFloatWidthCustom = findViewById(R.id.row_float_width_custom);
        tvFloatWidthCustom = (TextView) findViewById(R.id.tv_float_width_custom);
        tvSleepStatus = (TextView) findViewById(R.id.tv_sleep_status);
        updateLyricSizeText();
        rowLyricSize.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 点一下轮换一档，立刻落盘（和快进步长同款模式）
                Prefs.setLyricSizeIdx(Prefs.nextLyricSizeIdx());
                updateLyricSizeText();
            }
        });
        updateUiScaleText();
        rowUiScale.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setUiScaleIdx(Prefs.nextUiScaleIdx());
                updateUiScaleText();
                Toast.makeText(SettingsActivity.this, "界面已缩放至 "
                        + Prefs.UI_SCALE_PERCENTS[Prefs.getUiScaleIdx()]
                        + "%", Toast.LENGTH_SHORT).show();
                // DPI 改变必须重建当前页面才能立刻生效；下一页也会在新密度下创建
                recreate();
            }
        });
        tgFloatLyric.setChecked(Prefs.isFloatLyric());
        tgFloatControls.setChecked(Prefs.hasFloatControls());
        updateFloatTexts();
        findViewById(R.id.row_float_lyric).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgFloatLyric.toggle();
                Prefs.setFloatLyric(tgFloatLyric.isChecked());
                notifyFloatConfig();
            }
        });
        findViewById(R.id.row_float_controls).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgFloatControls.toggle();
                Prefs.setFloatControls(tgFloatControls.isChecked());
                notifyFloatConfig();
            }
        });
        tgAccentAuto.setChecked(Prefs.isAccentAuto());
        findViewById(R.id.row_accent_auto).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgAccentAuto.toggle();
                Prefs.setAccentAuto(tgAccentAuto.isChecked());
                Toast.makeText(SettingsActivity.this,
                        tgAccentAuto.isChecked() ? "主题色跟封面自动换" : "主题色固定玫瑰红",
                        Toast.LENGTH_SHORT).show();
            }
        });
        tgAtmosBg.setChecked(Prefs.isAtmosBg());
        findViewById(R.id.row_atmos_bg).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgAtmosBg.toggle();
                Prefs.setAtmosBg(tgAtmosBg.isChecked());
                Toast.makeText(SettingsActivity.this,
                        tgAtmosBg.isChecked() ? "氛围背景开" : "氛围背景关",
                        Toast.LENGTH_SHORT).show();
            }
        });
        tgCoverBg.setChecked(Prefs.isCoverBg());
        findViewById(R.id.row_cover_bg).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgCoverBg.toggle();
                Prefs.setCoverBg(tgCoverBg.isChecked());
                Toast.makeText(SettingsActivity.this,
                        tgCoverBg.isChecked() ? "封面背景开" : "封面背景关",
                        Toast.LENGTH_SHORT).show();
            }
        });
        rowFloatStyle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatStyle((Prefs.getFloatStyle() + 1) % Prefs.FLOAT_STYLES.length);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatLines.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatLines(Prefs.getFloatLines() == 1 ? 2 : 1);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatAlpha.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatAlphaIdx((Prefs.getFloatAlphaIdx() + 1)
                        % Prefs.FLOAT_ALPHAS.length);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatWidth.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatWidthDp(Prefs.nextFloatWidthDp());
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatWidthCustom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFloatWidthDialog();
            }
        });
        rowFloatWidthMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatWidthMode(Prefs.getFloatWidthMode() == 0 ? 1 : 0);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatHeight.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatHeightIdx((Prefs.getFloatHeightIdx() + 1)
                        % Prefs.FLOAT_HEIGHTS.length);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatTextColor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatTextColorIdx((Prefs.getFloatTextColorIdx() + 1)
                        % Prefs.FLOAT_TEXT_COLORS.length);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatBtnColor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatBtnColorIdx((Prefs.getFloatBtnColorIdx() + 1)
                        % Prefs.FLOAT_BTN_COLORS.length);
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatPosPreset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(SettingsActivity.this, MusicService.class)
                        .setAction(MusicService.ACTION_FLOAT_RESET_POS));
                Toast.makeText(SettingsActivity.this, "悬浮歌词已复位到默认位置",
                        Toast.LENGTH_SHORT).show();
            }
        });
        rowFloatCamGap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setFloatCamGapDp(Prefs.nextFloatCamGapDp());
                updateFloatTexts();
                notifyFloatConfig();
            }
        });
        rowFloatCamGapCustom.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFloatCamGapDialog();
            }
        });
        refreshSleepStatus();
        rowSleep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSleepDialog();
            }
        });
        tgAutoSign.setChecked(Prefs.isAutoSign());
        refreshSourceUi();
        refreshKgAccount();
        tgResumePlay.setChecked(Prefs.isResumePlay());
        tgExitOnBack.setChecked(Prefs.isExitOnDoubleBack());
        tgPauseBt.setChecked(Prefs.isPauseOnBtDisconnect());
        updateSeekStepText();


        // 进页面时焦点给返回键，别让 EditText 抢走（车机上会直接弹输入法）
        findViewById(R.id.btn_back).requestFocus();

        ((ImageButton) findViewById(R.id.btn_back)).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        rowMusicSource.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSourceDialog();
            }
        });
        rowAutoSign.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgAutoSign.toggle();
                Prefs.setAutoSign(tgAutoSign.isChecked());
                SignAlarm.maybeSchedule(SettingsActivity.this);
                Toast.makeText(SettingsActivity.this,
                        tgAutoSign.isChecked() ? "已开启酷狗每日自动签到" : "已关闭酷狗每日自动签到",
                        Toast.LENGTH_SHORT).show();
            }
        });
        btnKgLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, LoginActivity.class));
            }
        });
        btnExportCred.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportKgCred();
            }
        });
        btnLogout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                logoutKg();
            }
        });
        btnWyLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, LoginActivity.class));
            }
        });
        btnWyExport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportWyCookie();
            }
        });
        btnWyLogout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                logoutWy();
            }
        });
        btnWyRefreshFp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmRefreshWyFp();
            }
        });
        // 遥控器焦点落在整行上，OK 键点行即切换；改动即自动保存
        rowResumePlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgResumePlay.toggle();
                saveResumePlay();
            }
        });
        rowExitOnBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgExitOnBack.toggle();
                Prefs.setExitOnDoubleBack(tgExitOnBack.isChecked());
                KLog.i("Settings", "双击返回退出=" + Prefs.isExitOnDoubleBack());
            }
        });
        rowPauseBt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tgPauseBt.toggle();
                Prefs.setPauseOnBtDisconnect(tgPauseBt.isChecked());
                KLog.i("Settings", "蓝牙断开暂停=" + Prefs.isPauseOnBtDisconnect());
            }
        });
        rowSeekStep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 点一下轮换一档，立刻落盘（这一项不用等「保存设置」）
                Prefs.setSeekStepSec(Prefs.nextSeekStepSec());
                updateSeekStepText();
            }
        });
        // 复制作者 QQ（对齐贝贝音乐 CarLite：关于卡片）
        findViewById(R.id.btn_copy_qq).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.text.ClipboardManager cm = (android.text.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                cm.setText("850500451");
                Toast.makeText(SettingsActivity.this, "QQ 号已复制：850500451",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void updateSeekStepText() {
        if (tvSeekStep != null) {
            tvSeekStep.setText(Prefs.getSeekStepSec() + " 秒");
        }
    }


    // ---------- 自动保存（去掉「保存设置」按钮，改动即落盘） ----------

    /** 歌词字号当前档显示。 */
    private void updateLyricSizeText() {
        tvLyricSize.setText(Prefs.getLyricBaseSp() + "sp");
    }

    /** 界面缩放当前档显示。 */
    private void updateUiScaleText() {
        tvUiScale.setText(Prefs.UI_SCALE_PERCENTS[Prefs.getUiScaleIdx()] + "%");
    }

    private void updateFloatTexts() {
        tvFloatStyle.setText(Prefs.FLOAT_STYLES[Prefs.getFloatStyle()]);
        tvFloatLines.setText(Prefs.getFloatLines() == 2 ? "两行" : "一行");
        tvFloatAlpha.setText(Prefs.FLOAT_ALPHAS[Prefs.getFloatAlphaIdx()] + "%");
        int widthDp = Prefs.getFloatWidthDp();
        tvFloatWidth.setText(widthDp + "dp");
        tvFloatWidthCustom.setText(isPresetWidth(widthDp) ? "点此输入" : "当前 " + widthDp + "dp");
        tvFloatWidthMode.setText(Prefs.FLOAT_WIDTH_MODES[Prefs.getFloatWidthMode()]);
        tvFloatHeight.setText(Prefs.FLOAT_HEIGHTS[Prefs.getFloatHeightIdx()]);
        tvFloatTextColor.setText(Prefs.FLOAT_TEXT_COLORS[Prefs.getFloatTextColorIdx()]);
        tvFloatBtnColor.setText(Prefs.FLOAT_BTN_COLORS[Prefs.getFloatBtnColorIdx()]);
        tvFloatPosPreset.setText("点击复位");
        int camGap = Prefs.getFloatCamGapDp();
        tvFloatCamGap.setText(camGap == 0 ? "不避让" : "中空 " + camGap + "dp");
        tvFloatCamGapCustom.setText(isPresetCamGap(camGap)
                ? "点此输入" : "当前 " + camGap + "dp");
    }

    private static boolean isPresetCamGap(int dp) {
        for (int g : Prefs.FLOAT_CAM_GAPS) {
            if (g == dp) {
                return true;
            }
        }
        return false;
    }

    /** 自定义中段留白：弹输入框，0~200dp 任意整数。 */
    private void showFloatCamGapDialog() {
        final EditText input = new EditText(this);
        input.setHint("留白 dp（0~200）");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(Prefs.getFloatCamGapDp()));
        new AlertDialog.Builder(this)
                .setTitle("自定义中间留白")
                .setMessage("歌词从中间断开的空白宽度，单位 dp；改完立即生效。")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        int v;
                        try {
                            v = Integer.parseInt(input.getText().toString().trim());
                        } catch (Exception e) {
                            v = -1;
                        }
                        if (v < 0 || v > 200) {
                            Toast.makeText(SettingsActivity.this,
                                    "请输入 0~200 之间的留白", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Prefs.setFloatCamGapDp(v);
                        updateFloatTexts();
                        notifyFloatConfig();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean isPresetWidth(int dp) {
        for (int w : Prefs.FLOAT_WIDTHS) {
            if (w == dp) {
                return true;
            }
        }
        return false;
    }

    /** 自定义悬浮宽度：弹输入框，80~600dp 任意整数。 */
    private void showFloatWidthDialog() {
        final EditText input = new EditText(this);
        input.setHint("宽度 dp（80~600）");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(Prefs.getFloatWidthDp()));
        new AlertDialog.Builder(this)
                .setTitle("自定义悬浮宽度")
                .setMessage("单位 dp；改完立即生效。")
                .setView(input)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        int v;
                        try {
                            v = Integer.parseInt(input.getText().toString().trim());
                        } catch (Exception e) {
                            v = -1;
                        }
                        if (v < 80 || v > 600) {
                            Toast.makeText(SettingsActivity.this,
                                    "请输入 80~600 之间的宽度", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Prefs.setFloatWidthDp(v);
                        updateFloatTexts();
                        notifyFloatConfig();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 通知播放服务重建/刷新悬浮窗；服务没起就靠下次启动读取 Prefs。 */
    private void notifyFloatConfig() {
        startService(new Intent(this, MusicService.class)
                .setAction(MusicService.ACTION_FLOAT_CONFIG));
    }

    /** 定时播放状态行。 */
    private void refreshSleepStatus() {
        if (MusicService.sleepActive()) {
            tvSleepStatus.setText("倒计时中 · 剩余 " + formatTime(MusicService.sleepRemainingMs()));
            tvSleepStatus.setTextColor(0xFF34D399);
        } else {
            tvSleepStatus.setText("未开启");
            tvSleepStatus.setTextColor(0xFF94A3B8);
        }
    }

    /** 定时播放选择：取消 / 15/30/45/60 分钟 / 自定义（1~600）。 */
    private void showSleepDialog() {
        final boolean active = MusicService.sleepActive();
        final String[] items;
        if (active) {
            items = new String[]{"取消定时", "15 分钟后暂停", "30 分钟后暂停",
                    "45 分钟后暂停", "60 分钟后暂停", "自定义分钟数…"};
        } else {
            items = new String[]{"15 分钟后暂停", "30 分钟后暂停", "45 分钟后暂停",
                    "60 分钟后暂停", "自定义分钟数…"};
        }
        new AlertDialog.Builder(this)
                .setTitle("定时播放")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (active && which == 0) {
                            startService(new android.content.Intent(SettingsActivity.this,
                                    MusicService.class)
                                    .setAction(MusicService.ACTION_SLEEP_CANCEL));
                            refreshSleepStatus();
                            Toast.makeText(SettingsActivity.this, "定时播放已取消",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        // 非取消项：索引 0~3 = 15/30/45/60 分钟，末项 = 自定义
                        showSleepCustomDialog(which == items.length - 1 ? -1 : 15 + which * 15);
                    }
                })
                .show();
    }

    /** 自定义分钟数（-1 = 弹输入框；正数 = 直接设置）。 */
    private void showSleepCustomDialog(final int presetMinutes) {
        if (presetMinutes < 0) {
            final android.widget.EditText input = new android.widget.EditText(this);
            input.setHint("分钟数（1~600）");
            new AlertDialog.Builder(this)
                    .setTitle("自定义定时播放")
                    .setMessage("到点后暂停播放，保留队列。")
                    .setView(input)
                    .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            int m = parseSleepMinutes(input.getText().toString());
                            if (m < 0) {
                                Toast.makeText(SettingsActivity.this,
                                        "请输入 1~600 之间的分钟数", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            sendSleepStart(m);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        sendSleepStart(presetMinutes);
    }

    private int parseSleepMinutes(String text) {
        try {
            int m = Integer.parseInt(text.trim());
            return (m >= 1 && m <= 600) ? m : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void sendSleepStart(final int minutes) {
        startService(new android.content.Intent(SettingsActivity.this,
                MusicService.class)
                .setAction(MusicService.ACTION_SLEEP_START)
                .putExtra(MusicService.EXTRA_MINUTES, minutes));
        refreshSleepStatus();
        Toast.makeText(SettingsActivity.this,
                "定时播放：" + minutes + " 分钟后暂停", Toast.LENGTH_SHORT).show();
    }

    /** MM:SS（剩余时间显示）。 */
    private static String formatTime(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        return String.format("%02d:%02d", totalSec / 60L, totalSec % 60L);
    }

    private void saveResumePlay() {
        Prefs.setResumePlay(tgResumePlay.isChecked());
        KLog.i("Settings", "启动续播=" + Prefs.isResumePlay());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSourceUi();
        refreshKgAccount();
        refreshSleepStatus();
    }

    private void refreshSourceUi() {
        if (tvMusicSource != null) {
            tvMusicSource.setText(Prefs.getMusicSourceLabel());
        }
        // 账号面板按实际登录态显示：登录酷狗/网易云才出现对应块，都没登录整块隐藏
        if (rowAutoSign != null) {
            rowAutoSign.setVisibility(Prefs.isLoggedIn() && Prefs.isKgSource() ? View.VISIBLE : View.GONE);
        }
    }

    private void showSourceDialog() {
        final String[] items = {
                "酷我（免登陆）",
                "酷狗（需登陆，自动签VIP）",
                "汽水（免登陆，场景模式）",
                "网易云（登录同步歌单）"
        };
        int checked = Prefs.isKgSource() ? 1
                : (Prefs.isQishuiSource() ? 2 : (Prefs.isNeteaseSource() ? 3 : 0));
        new AlertDialog.Builder(this)
                .setTitle("选择音源")
                .setSingleChoiceItems(items, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        String target = which == 1 ? Prefs.SOURCE_KG
                                : (which == 2 ? Prefs.SOURCE_QISHUI
                                : (which == 3 ? Prefs.SOURCE_NETEASE : Prefs.SOURCE_KW));
                        if (target.equals(Prefs.getMusicSource())) {
                            return;
                        }
                        Prefs.setMusicSource(target);
                        refreshSourceUi();
                        refreshKgAccount();
                        if (Prefs.isNeteaseSource() && !WyDirect.isLoggedIn()) {
                            Toast.makeText(SettingsActivity.this,
                                    "已切换到网易云音源，登录后解锁每日推荐与我的歌单", Toast.LENGTH_LONG).show();
                            startActivity(new Intent(SettingsActivity.this, LoginActivity.class));
                        } else if (Prefs.isKgSource() && !Prefs.isLoggedIn()) {
                            Toast.makeText(SettingsActivity.this,
                                    "已切换到酷狗音源，请登录账号后使用完整功能", Toast.LENGTH_LONG).show();
                            startActivity(new Intent(SettingsActivity.this, LoginActivity.class));
                        } else {
                            if (Prefs.isKgSource()) {
                                SignAlarm.maybeSchedule(SettingsActivity.this);
                                SignHelper.trySign(SettingsActivity.this, new SignHelper.SignResult() {
                                    @Override
                                    public void onResult(boolean success, String msg) {
                                        Toast.makeText(SettingsActivity.this, msg, Toast.LENGTH_SHORT).show();
                                        refreshAccountSign();
                                    }
                                });
                            } else {
                                SignAlarm.cancel(SettingsActivity.this);
                            }
                            if (Prefs.isQishuiSource()) {
                                Toast.makeText(SettingsActivity.this,
                                        "已切换到汽水音乐：首页为场景模式，搜索支持单曲（SVIP 仅 30~60 秒试听）",
                                        Toast.LENGTH_LONG).show();
                            } else if (Prefs.isNeteaseSource()) {
                                Toast.makeText(SettingsActivity.this,
                                        "已切换到网易云音乐：可免登录搜索/榜单，登录解锁每日推荐与我的歌单",
                                        Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(SettingsActivity.this,
                                        "已切换到" + Prefs.getMusicSourceLabel() + "，返回首页自动刷新",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    
    /** 账号面板统一刷新：已登录哪个平台就显示哪个块，都没登录整块隐藏。 */
    private void refreshKgAccount() {
        boolean kgIn = Prefs.isLoggedIn();
        boolean wyIn = WyDirect.isLoggedIn();
        boolean any = kgIn || wyIn;
        if (tvAccountSection != null) {
            tvAccountSection.setVisibility(any ? View.VISIBLE : View.GONE);
        }
        if (cardAccounts != null) {
            cardAccounts.setVisibility(any ? View.VISIBLE : View.GONE);
        }
        if (blockKgAccount != null) {
            blockKgAccount.setVisibility(kgIn ? View.VISIBLE : View.GONE);
        }
        if (blockWyAccount != null) {
            blockWyAccount.setVisibility(wyIn ? View.VISIBLE : View.GONE);
        }
        if (dividerAccounts != null) {
            dividerAccounts.setVisibility(kgIn && wyIn ? View.VISIBLE : View.GONE);
        }
        if (kgIn) {
            accountNickname.setText(TextUtils.isEmpty(Prefs.getNickname())
                    ? "酷狗用户" : Prefs.getNickname());
            accountUserid.setText("酷狗 · ID: " + Prefs.getUserId());
            rowAccountVip.setVisibility(View.VISIBLE);
            rowAccountSign.setVisibility(View.VISIBLE);
            refreshAccountSign();
            loadAvatar(accountAvatar, Prefs.getAvatar());
            loadVipDetail();
        }
        if (wyIn) {
            wyNickname.setText(TextUtils.isEmpty(WyDirect.nickname())
                    ? "网易云用户" : WyDirect.nickname());
            wyUserid.setText("网易云 · ID: " + WyDirect.uid());
            loadAvatar(wyAvatar, WyDirect.avatar());
            updateWyFpText();
        }
    }

    /** 网易云块底部「刷新设备指纹」按钮文案带当前前 8 位，一眼能看出是否刷新成功。 */
    private void updateWyFpText() {
        if (btnWyRefreshFp != null) {
            btnWyRefreshFp.setText("刷新设备指纹（当前 " + WyDirect.deviceIdShort() + "）");
        }
    }

    private void confirmRefreshWyFp() {
        new AlertDialog.Builder(this)
                .setTitle("刷新设备指纹")
                .setMessage("更换本机网易云的 deviceId 与 NMTID，用于取流 403 或扫码被风控时恢复；不会退出当前账号。")
                .setPositiveButton("刷新", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String id = WyDirect.refreshDeviceFingerprint();
                        updateWyFpText();
                        Toast.makeText(SettingsActivity.this,
                                "设备指纹已刷新：" + id, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 头像异步加载：带 URL tag 防串号，空地址回退默认头像。 */
    private void loadAvatar(final ImageView view, final String avatarUrl) {
        if (view == null) {
            return;
        }
        if (TextUtils.isEmpty(avatarUrl)) {
            view.setTag(null);
            view.setImageResource(R.drawable.ic_avatar);
            return;
        }
        view.setTag(avatarUrl);
        view.setImageResource(R.drawable.ic_avatar);
        final int px = (int) (56 * getResources().getDisplayMetrics().density);
        ImageLoader.get().load(avatarUrl, px, new ImageLoader.LoadCallback() {
            @Override
            public void onLoaded(android.graphics.Bitmap bmp) {
                if (bmp != null && avatarUrl.equals(view.getTag())) {
                    view.setImageBitmap(bmp);
                }
            }
        });
    }

    /** 导出网易云登录 Cookie（整条 MUSIC_U; __csrf 头，可直接粘贴到其他工具）。 */
    private void exportWyCookie() {
        try {
            String c = WyDirect.cookie();
            if (TextUtils.isEmpty(c)) {
                Toast.makeText(this, "未登录网易云账号，无法导出", Toast.LENGTH_SHORT).show();
                return;
            }
            android.text.ClipboardManager cm = (android.text.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setText(c);
            Toast.makeText(this, "网易云 Cookie 已复制到剪贴板", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportKgCred() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("session_id", Prefs.getSessionId() == null ? "" : Prefs.getSessionId());
            o.put("token", Prefs.getToken() == null ? "" : Prefs.getToken());
            o.put("t1", Prefs.getT1() == null ? "" : Prefs.getT1());
            o.put("userid", Prefs.getUserId());
            o.put("nickname", Prefs.getNickname());
            android.text.ClipboardManager cm = (android.text.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            cm.setText(o.toString());
            Toast.makeText(this, "酷狗登录态已复制到剪贴板", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show();
        }
    }

    private void logoutKg() {
        new AlertDialog.Builder(this)
                .setTitle("退出酷狗账号")
                .setMessage("清除本地酷狗登录凭据？其他音源与网易云账号不受影响。")
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Prefs.clearCredentials();
                        SignAlarm.cancel(SettingsActivity.this);
                        refreshKgAccount();
                        Toast.makeText(SettingsActivity.this, "已退出酷狗账号",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void logoutWy() {
        new AlertDialog.Builder(this)
                .setTitle("退出网易云账号")
                .setMessage("清除本地网易云 Cookie？其他音源与本机收藏不受影响。")
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        WyDirect.clearCookie();
                        refreshKgAccount();
                        Toast.makeText(SettingsActivity.this, "已退出网易云账号",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshAccountSign() {
        if (accountSign != null) {
            accountSign.setText(Prefs.signedToday() ? "已领取今日 VIP" : "未领取");
        }
    }

    private void loadVipDetail() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    org.json.JSONObject r = new KgApi().userVipDetail();
                    long ts = parseVipExpire(r);
                    if (ts > 0) {
                        Prefs.setVipExpireTs(ts);
                    }
                    final long finalTs = ts;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (accountVip != null) {
                                accountVip.setText(finalTs > 0
                                        ? "VIP 至 " + new java.text.SimpleDateFormat(
                                                "yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                                                .format(new java.util.Date(finalTs))
                                        : "普通用户");
                            }
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Settings", "VIP 详情失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (accountVip != null) {
                                accountVip.setText("普通用户");
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private static long parseVipExpire(org.json.JSONObject r) {
        if (r == null) {
            return 0L;
        }
        org.json.JSONArray busi = r.optJSONArray("busi_vip");
        if (busi != null) {
            for (int i = 0; i < busi.length(); i++) {
                org.json.JSONObject v = busi.optJSONObject(i);
                if (v == null) {
                    continue;
                }
                boolean isVip = v.optInt("is_vip", 0) == 1;
                String endTime = v.optString("vip_end_time", "");
                if (isVip && endTime != null && !endTime.isEmpty() && !"null".equals(endTime)) {
                    try {
                        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                                java.util.Locale.CHINA).parse(endTime).getTime();
                    } catch (Exception e) {
                        KLog.w("Settings", "vip_end_time 解析失败 " + endTime);
                    }
                }
            }
        }
        return com.beibei.kgmusic.net.Json.lng(r, "vip_expire_time", "expire_time", "vip_end_time");
    }
}
