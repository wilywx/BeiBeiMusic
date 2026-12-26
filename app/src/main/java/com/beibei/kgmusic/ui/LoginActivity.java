package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.Prefs;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.KgClient;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.net.WyDirect;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

/** 登录页：扫码（服务端返回 base64 PNG，剥前缀解码）+ 短信验证码 + 多账号选择。 */
public final class LoginActivity extends ScaledActivity {

    private ImageView qrImage;
    private TextView qrTip;
    private TextView btnQrRefresh;
    private RadioButton radioQr;
    private RadioButton radioSms;
    private View qrPanel;
    private View smsPanel;
    private EditText etMobile;
    private EditText etCode;
    private TextView btnSendCode;
    private TextView btnSmsLogin;
    private TextView smsError;
    private TextView loginError;
    private EditText etCredential;
    private TextView btnImportCred;
    private TextView btnWyCookie;
    private View cardCredentialMigrate;

    private final Handler handler = new Handler();
    private String qrKey;
    private boolean polling;
    private int codeCountdown;
    /** 网易云音源：走 WyDirect 扫码 / 粘贴 Cookie，隐藏酷狗扫码短信。 */
    private boolean wyMode;
    private String wyUnikey;
    private boolean wyPolling;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);
        qrImage = (ImageView) findViewById(R.id.qr_image);
        qrTip = (TextView) findViewById(R.id.qr_tip);
        btnQrRefresh = (TextView) findViewById(R.id.btn_qr_refresh);
        radioQr = (RadioButton) findViewById(R.id.radio_qr);
        radioSms = (RadioButton) findViewById(R.id.radio_sms);
        qrPanel = findViewById(R.id.qr_panel);
        smsPanel = findViewById(R.id.sms_panel);
        etMobile = (EditText) findViewById(R.id.et_mobile);
        etCode = (EditText) findViewById(R.id.et_code);
        btnSendCode = (TextView) findViewById(R.id.btn_send_code);
        btnSmsLogin = (TextView) findViewById(R.id.btn_sms_login);
        smsError = (TextView) findViewById(R.id.sms_error);
        loginError = (TextView) findViewById(R.id.login_error);
        etCredential = (EditText) findViewById(R.id.et_credential);
        btnImportCred = (TextView) findViewById(R.id.btn_import_cred);
        btnWyCookie = (TextView) findViewById(R.id.btn_wy_cookie);
        cardCredentialMigrate = findViewById(R.id.card_credential_migrate);

        ((ImageButton) findViewById(R.id.btn_back)).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        radioQr.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                showPanel(isChecked);
            }
        });
        radioSms.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                showPanel(!isChecked);
            }
        });
        btnQrRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (wyMode) {
                    startNeteaseQrLogin();
                } else {
                    startQrLogin();
                }
            }
        });
        btnSendCode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendCode();
            }
        });
        btnSmsLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                smsLogin();
            }
        });
        // 登录态迁移：收口到登录页（设置页不再放迁移 UI），导入成功直接回首页
        btnImportCred.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                importCredential();
            }
        });
        if (btnWyCookie != null) {
            btnWyCookie.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showWyCookieDialog();
                }
            });
        }

        wyMode = Prefs.isNeteaseSource();
        if (wyMode) {
            // 网易云：只留扫码面板 + Cookie 按钮；酷狗的分段切换/短信隐藏
            View tabs = findViewById(R.id.login_tabs);
            if (tabs != null) {
                tabs.setVisibility(View.GONE);
            }
            if (btnWyCookie != null) {
                btnWyCookie.setVisibility(View.VISIBLE);
            }
            // 登录态迁移串（KGKG1:...）是酷狗账号凭据，网易云下整卡隐藏，避免歧义
            if (cardCredentialMigrate != null) {
                cardCredentialMigrate.setVisibility(View.GONE);
            }
            qrTip.setText("使用网易云音乐 App 扫码登录");
            showPanel(true);
            startNeteaseQrLogin();
        } else {
            showPanel(true);
            startQrLogin();
        }
    }

    // ---------- 网易云扫码 / Cookie 登录 ----------

    private void startNeteaseQrLogin() {
        wyPolling = false;
        loginError.setVisibility(View.GONE);
        qrTip.setText("正在获取网易云二维码…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String[] key = new WyDirect().loginQrKey();
                    wyUnikey = key[0];
                    final String content = key[1];
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            Bitmap bmp = encodeQr(content, 480);
                            if (bmp != null) {
                                qrImage.setImageBitmap(bmp);
                            }
                            qrTip.setText("使用网易云音乐 App 扫码登录");
                            wyPolling = true;
                            pollNeteaseQr();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Login", "网易云二维码获取失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            qrTip.setText("二维码获取失败，可点下方按钮刷新或改用 Cookie 登录");
                            showLoginError(e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /** 每 2 秒轮询网易云扫码状态：800 过期 / 801 待扫 / 802 待确认 / 803 成功 / -462·8821 风控。 */
    private void pollNeteaseQr() {
        if (!wyPolling || TextUtils.isEmpty(wyUnikey)) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final WyDirect.QrState st = new WyDirect().checkLoginQr(wyUnikey);
                    int code = st.code;
                    if (code == 800) {
                        wyPolling = false;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                qrTip.setText("二维码已过期，请点刷新二维码");
                            }
                        });
                        return;
                    }
                    if (code == -462 || code == 8821) {
                        wyPolling = false;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                qrTip.setText("扫码触发风控（" + code + "），点刷新再试或改用 Cookie 登录");
                            }
                        });
                        return;
                    }
                    if (code == 803) {
                        wyPolling = false;
                        if (TextUtils.isEmpty(st.cookie)) {
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    qrTip.setText("登录响应缺少 Cookie，请刷新重试或改用 Cookie 登录");
                                }
                            });
                            return;
                        }
                        WyDirect.saveCookie(st.cookie);
                        final WyDirect.Profile p = new WyDirect().fetchProfile();
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (p == null) {
                                    WyDirect.clearCookie();
                                    showLoginError("Cookie 校验失败，请刷新二维码重试");
                                    return;
                                }
                                Toast.makeText(LoginActivity.this,
                                        "登录成功：" + p.nickname, Toast.LENGTH_SHORT).show();
                                startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                                finish();
                            }
                        });
                        return;
                    }
                    if (code == 802) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                qrTip.setText("已扫码，请在手机上确认登录");
                            }
                        });
                    }
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            pollNeteaseQr();
                        }
                    }, 2000L);
                } catch (final Exception e) {
                    KLog.w("Login", "网易云扫码轮询失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showLoginError(e.getMessage());
                        }
                    });
                    wyPolling = false;
                }
            }
        }).start();
    }

    /** zxing 生成二维码位图（纯本地，不依赖网络图片）。 */
    private static Bitmap encodeQr(String content, int size) {
        if (TextUtils.isEmpty(content)) {
            return null;
        }
        try {
            java.util.Map<com.google.zxing.EncodeHintType, Object> hints =
                    new java.util.HashMap<com.google.zxing.EncodeHintType, Object>();
            hints.put(com.google.zxing.EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(com.google.zxing.EncodeHintType.ERROR_CORRECTION,
                    com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M);
            hints.put(com.google.zxing.EncodeHintType.MARGIN, 1);
            com.google.zxing.common.BitMatrix matrix = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(content, com.google.zxing.BarcodeFormat.QR_CODE, size, size, hints);
            int[] pixels = new int[size * size];
            int black = 0xFF000000;
            int white = 0xFFFFFFFF;
            for (int y = 0; y < size; y++) {
                int offset = y * size;
                for (int x = 0; x < size; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? black : white;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, size, 0, 0, size, size);
            return bmp;
        } catch (Throwable t) {
            KLog.w("Login", "二维码生成失败 " + t);
            return null;
        }
    }

    /** 粘贴整段网易云 Cookie（需含 MUSIC_U=）；保存后拉资料校验。 */
    private void showWyCookieDialog() {
        final EditText input = new EditText(this);
        input.setHint("MUSIC_U=...; __csrf=...（整段 Cookie）");
        input.setTextSize(12f);
        input.setSingleLine(false);
        input.setMinLines(4);
        input.setMaxLines(8);
        new android.app.AlertDialog.Builder(this)
                .setTitle("粘贴网易云 Cookie")
                .setMessage("从浏览器/抓包复制整段 Cookie（必须包含 MUSIC_U=）。")
                .setView(input)
                .setPositiveButton("登录", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        doWyCookieLogin(input.getText().toString().trim());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doWyCookieLogin(final String raw) {
        loginError.setVisibility(View.GONE);
        if (TextUtils.isEmpty(raw) || !raw.contains("MUSIC_U=")) {
            showLoginError("Cookie 里缺少 MUSIC_U=（未登录态 Cookie 无法用于登录）");
            return;
        }
        wyPolling = false;
        final String cookie = raw.replace("\u0026", "&").replace(" ", "");
        WyDirect.saveCookie(cookie);
        Toast.makeText(this, "正在校验网易云登录态…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final WyDirect.Profile p = new WyDirect().fetchProfile();
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (p == null) {
                                WyDirect.clearCookie();
                                showLoginError("Cookie 无效或已过期，请重新复制");
                                return;
                            }
                            Toast.makeText(LoginActivity.this,
                                    "登录成功：" + p.nickname, Toast.LENGTH_SHORT).show();
                            startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                            finish();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Login", "网易云 Cookie 校验失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            WyDirect.clearCookie();
                            showLoginError("登录态校验失败：" + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void showPanel(boolean qr) {
        qrPanel.setVisibility(qr ? View.VISIBLE : View.GONE);
        smsPanel.setVisibility(qr ? View.GONE : View.VISIBLE);
        // 切面板后补焦点到当前面板首个控件，遥控器不会停在不可见的旧焦点上
        final View first = qr ? findViewById(R.id.btn_qr_refresh) : etMobile;
        if (first != null) {
            first.post(new Runnable() {
                @Override
                public void run() {
                    first.requestFocus();
                }
            });
        }
    }

    // ---------- 扫码 ----------

    private void startQrLogin() {
        polling = false;
        loginError.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject key = new KgApi().qrKey();
                    qrKey = JsonStr(key, "qrcode");
                    final String img = JsonStr(key, "qrcode_img");
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            Bitmap bmp = decodeQrImage(img);
                            qrImage.setImageBitmap(bmp);
                            qrTip.setText("使用酷狗 App 扫码登录");
                            polling = true;
                            pollQr();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Login", "二维码获取失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showLoginError(e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /** 每 2 秒轮询 /login/qr/check，拿到 token 即换会话。 */
    private void pollQr() {
        if (!polling || TextUtils.isEmpty(qrKey)) {
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject resp = new KgApi().qrCheck(qrKey);
                    int status = JsonInt(resp, "status");
                    String token = JsonStr(resp, "token");
                    if (TextUtils.isEmpty(token)) {
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                pollQr();
                            }
                        }, 2000L);
                        return;
                    }
                    // 拿到 token → /login/token 换正式会话
                    String userId = cleanId(JsonStr(resp, "userid"));
                    JSONObject session = new KgApi().loginToken(token, userId);
                    KLog.i("Login", "登录成功 userid=" + userId);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            saveSession(session, userId, JsonStr(resp, "nickname"));
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            // TvHomeActivity 强制登录跳转时已 finish：这里显式回首页，
                            // 否则登录成功后栈里没人，直接退回桌面
                            startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                            finish();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Login", "轮询失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showLoginError(e.getMessage());
                        }
                    });
                    polling = false;
                }
            }
        }).start();
    }

    /** data:image/png;base64,xxxx → Bitmap。 */
    private static Bitmap decodeQrImage(String dataUrl) {
        if (TextUtils.isEmpty(dataUrl)) {
            return null;
        }
        String b64 = dataUrl;
        int comma = dataUrl.indexOf(',');
        if (comma >= 0) {
            b64 = dataUrl.substring(comma + 1);
        }
        try {
            byte[] bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            KLog.w("Login", "二维码解码失败 " + e);
            return null;
        }
    }

    // ---------- 短信 ----------

    private void sendCode() {
        final String mobile = etMobile.getText().toString().trim();
        if (!TextUtils.isDigitsOnly(mobile) || mobile.length() < 11) {
            Toast.makeText(this, "请输入正确的手机号", Toast.LENGTH_SHORT).show();
            return;
        }
        btnSendCode.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject r = new KgApi().captchaSent(mobile);
                    int code = JsonInt(r, "code");
                    int status = JsonInt(r, "status");
                    KLog.i("Login", "验证码已发送 code=" + code + " status=" + status);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(LoginActivity.this, "验证码已发送", Toast.LENGTH_SHORT).show();
                            startCountdown();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            smsError.setText(e.getMessage());
                            smsError.setVisibility(View.VISIBLE);
                            btnSendCode.setEnabled(true);
                        }
                    });
                }
            }
        }).start();
    }

    private void startCountdown() {
        codeCountdown = 60;
        btnSendCode.setText("重新发送(" + codeCountdown + "s)");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (codeCountdown <= 0) {
                    btnSendCode.setText("发送验证码");
                    btnSendCode.setEnabled(true);
                    return;
                }
                codeCountdown--;
                btnSendCode.setText("重新发送(" + codeCountdown + "s)");
                handler.postDelayed(this, 1000L);
            }
        }, 1000L);
    }

    private void smsLogin() {
        final String mobile = etMobile.getText().toString().trim();
        final String code = etCode.getText().toString().trim();
        if (!TextUtils.isDigitsOnly(mobile) || mobile.length() < 11
                || TextUtils.isEmpty(code)) {
            Toast.makeText(this, "请输入手机号和验证码", Toast.LENGTH_SHORT).show();
            return;
        }
        btnSmsLogin.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject r = new KgApi().loginCellphone(mobile, code, "");
                    // 多账号绑定：弹窗选择
                    if (JsonBool(r, "requiresUserSelection")) {
                        JSONArray accounts = r.optJSONArray("accounts");
                        final String[] ids = new String[accounts.length()];
                        final String[] names = new String[accounts.length()];
                        for (int i = 0; i < accounts.length(); i++) {
                            JSONObject a = accounts.optJSONObject(i);
                            ids[i] = String.valueOf(JsonInt(a, "userId"));
                            names[i] = JsonStr(a, "nickname");
                        }
                        final String fMobile = mobile;
                        final String fCode = code;
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                showAccountPicker(ids, names, fMobile, fCode);
                            }
                        });
                        return;
                    }
                    String token = JsonStr(r, "token");
                    if (TextUtils.isEmpty(token)) {
                        throw new KgClient.KgException(JsonErr(r), false);
                    }
                    String userId = cleanId(JsonStr(r, "userid"));
                    JSONObject session = new KgApi().loginToken(token, userId);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            saveSession(session, userId, JsonStr(r, "nickname"));
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            // TvHomeActivity 强制登录跳转时已 finish：这里显式回首页，
                            // 否则登录成功后栈里没人，直接退回桌面
                            startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                            finish();
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Login", "短信登录失败 " + e);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showLoginError(e.getMessage());
                            btnSmsLogin.setEnabled(true);
                        }
                    });
                }
            }
        }).start();
    }

    /** 多账号选择弹窗：原生 AlertDialog 单选列表。 */
    private void showAccountPicker(final String[] ids, final String[] names,
                                   final String mobile, final String code) {
        final String[] labels = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            labels[i] = names[i];
        }
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this);
        b.setTitle("该手机号绑定多个账号，请选择");
        b.setSingleChoiceItems(labels, 0, new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int which) {
                d.dismiss();
                pickAccount(ids[which], mobile, code);
            }
        });
        b.setNegativeButton("取消", null);
        b.show();
        KLog.d("Login", "多账号选择弹窗 " + names.length + " 个");
    }

    private void pickAccount(String userId, String mobile, String code) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject r = new KgApi().loginCellphone(mobile, code, userId);
                    String token = JsonStr(r, "token");
                    if (TextUtils.isEmpty(token)) {
                        throw new KgClient.KgException(JsonErr(r), false);
                    }
                    JSONObject session = new KgApi().loginToken(token, cleanId(userId));
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            saveSession(session, userId, "");
                            Toast.makeText(LoginActivity.this, "登录成功", Toast.LENGTH_SHORT).show();
                            // TvHomeActivity 强制登录跳转时已 finish：这里显式回首页，
                            // 否则登录成功后栈里没人，直接退回桌面
                            startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                            finish();
                        }
                    });
                } catch (final Exception e) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            showLoginError(e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    // ---------- 登录态迁移（换设备复用） ----------

    /** 导入迁移串：写盘后直接回首页（和登录成功同路径，TvHomeActivity 会刷成已登录态）。 */
    private void importCredential() {
        final String cred = etCredential.getText().toString().trim();
        if (TextUtils.isEmpty(cred)) {
            Toast.makeText(this, "请先粘贴导出的登录态串", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Prefs.importCredential(cred)) {
            Toast.makeText(this, "导入失败：串无效或不完整", Toast.LENGTH_LONG).show();
            return;
        }
        KLog.i("Login", "登录态迁移导入成功");
        handler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(LoginActivity.this, "导入成功，正在返回首页…", Toast.LENGTH_SHORT).show();
                startActivity(new Intent(LoginActivity.this, TvHomeActivity.class));
                finish();
            }
        });
    }

    // ---------- 会话落盘 ----------

    private void saveSession(JSONObject session, String userId, String nickname) {
        Prefs.setToken(JsonStr(session, "token"));
        Prefs.setT1(JsonStr(session, "t1"));
        Prefs.setUserId(userId);
        Prefs.setNickname(TextUtils.isEmpty(nickname) || "null".equals(nickname)
                ? "酷狗用户" : nickname);
        Prefs.setAvatar("");
        Prefs.markRealLogin(); // 显式标记真登录（guest 会话不算）
        // sessionId 由 KgClient 从响应头自动捕获落盘
        String sid = Prefs.getSessionId();
        KLog.i("Login", "会话已保存 sessionId="
                + (sid == null ? "" : sid.substring(0, Math.min(8, sid.length())) + "…"));
    }

    private static String cleanId(String v) {
        if (v == null || v.isEmpty() || "null".equals(v)) {
            return "";
        }
        return v;
    }

    private void showLoginError(String msg) {
        loginError.setText(TextUtils.isEmpty(msg) ? "登录失败" : msg);
        loginError.setVisibility(View.VISIBLE);
    }

    // ---------- 小工具 ----------

    private static String JsonStr(JSONObject o, String key) {
        if (o == null) {
            return "";
        }
        try {
            String v = o.optString(key);
            // org.json 对 JSON null 返回字符串 "null"，统一当空处理
            if (v == null || v.isEmpty() || "null".equals(v)) {
                return "";
            }
            return v;
        } catch (Throwable t) {
            return "";
        }
    }

    private static int JsonInt(JSONObject o, String key) {
        if (o == null) {
            return 0;
        }
        try {
            return o.optInt(key);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean JsonBool(JSONObject o, String key) {
        if (o == null) {
            return false;
        }
        try {
            return o.optBoolean(key);
        } catch (Throwable t) {
            return false;
        }
    }

    private static String JsonErr(JSONObject o) {
        // 酷狗登录接口把错误文案放在 data 字段（如「验证码错误」），
        // 通用 errText 不认这个 key，这里优先取 data 再兜底其它字段。
        String msg = com.beibei.kgmusic.net.Json.str(o, "data", "errmsg", "msg", "message");
        return TextUtils.isEmpty(msg) ? "登录失败" : msg;
    }

    @Override
    protected void onDestroy() {
        polling = false;
        wyPolling = false;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
