package com.beibei.kgmusic.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.beibei.kgmusic.R;
import com.beibei.kgmusic.data.SearchHistoryStore;
import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.util.KLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 搜索页（遥控优先）。
 *
 * 上一版的问题：根布局自己是焦点候选、进场硬抢 EditText 并拉键盘，遥控一进来就陷在输入框里
 * 左右移光标、上下不动；热词接口一失败页面就只剩输入框，遥控等于死路。
 *
 * 现在的规则：
 * - 进场焦点给「第一个热词」，遥控左右选词、OK 直接出结果，全流程不需要键盘；
 * - 热词接口失败时用内置兜底词，永远有路可走；
 * - 输入框只在「焦点停在它上面按 OK」时才弹键盘，方向键用来把焦点移出去（左→返回、右→搜索、下→热词）；
 * - 带 EXTRA_KEYWORD 进来（点歌手/专辑名）时自动执行一次搜索，直接落到结果页。
 */
public final class SearchActivity extends ScaledActivity {

    /** 点歌手/专辑名跳过来时带的关键词。 */
    public static final String EXTRA_KEYWORD = "keyword";
    /** 结果页默认落哪个页签：0 单曲 / 1 歌手 / 2 专辑 / 3 歌单。 */
    public static final String EXTRA_TAB = "searchTab";

    private EditText input;
    private LinearLayout hotBox;
    private TextView hotTitle;
    private ImageButton backBtn;
    private View searchBtn;
    private View histHeader;
    private LinearLayout histBox;
    private View histClear;
    /** 从播放页点歌手/专辑进来时指定的默认结果页签。 */
    private int presetTab;

    /** 接口失败时的兜底词，保证遥控永远有可选项。 */
    private static final String[] FALLBACK_HOT = {
            "许嵩", "周杰伦", "陈奕迅", "林俊杰", "经典老歌", "粤语金曲", "纯音乐", "抖音热歌"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);

        input = (EditText) findViewById(R.id.search_input);
        hotBox = (LinearLayout) findViewById(R.id.hot_box);
        hotTitle = (TextView) findViewById(R.id.hot_title);
        backBtn = (ImageButton) findViewById(R.id.btn_back);
        searchBtn = findViewById(R.id.btn_search);
        histHeader = findViewById(R.id.hist_header);
        histBox = (LinearLayout) findViewById(R.id.hist_box);
        histClear = findViewById(R.id.btn_hist_clear);

        histClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SearchHistoryStore.clear(SearchActivity.this);
                renderHistory();
                // 按钮随区块一起隐藏，焦点不能挂在不可见控件上
                focusFirstEntry();
            }
        });

        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doSearch(input.getText().toString(), true);
            }
        });

        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_NULL) {
                    doSearch(v.getText().toString(), true);
                    return true;
                }
                return false;
            }
        });

        String preset = getIntent().getStringExtra(EXTRA_KEYWORD);
        presetTab = getIntent().getIntExtra(EXTRA_TAB, 0);
        if (!TextUtils.isEmpty(preset)) {
            input.setText(preset);
            input.setSelection(input.getText().length());
        }

        loadHot();

        if (!TextUtils.isEmpty(preset)) {
            // 从「歌手 / 专辑」点进来：已经有关键词，直接出结果；这是导航不是搜索，不记历史
            doSearch(preset, false);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从结果页返回时刷新：刚搜的词已置顶
        renderHistory();
    }

    /** 有历史先落历史第一项，没有就落热词第一项。 */
    private void focusFirstEntry() {
        if (focusFirstIn(histBox)) {
            return;
        }
        if (focusFirstIn(hotBox)) {
            return;
        }
        searchBtn.requestFocus();
    }

    private boolean focusFirstIn(LinearLayout box) {
        if (box == null || box.getVisibility() != View.VISIBLE) {
            return false;
        }
        for (int i = 0; i < box.getChildCount(); i++) {
            View row = box.getChildAt(i);
            if (row instanceof LinearLayout) {
                LinearLayout r = (LinearLayout) row;
                for (int j = 0; j < r.getChildCount(); j++) {
                    View chip = r.getChildAt(j);
                    if (chip != null && chip.isFocusable()
                            && chip.getVisibility() == View.VISIBLE) {
                        chip.requestFocus();
                        return true;
                    }
                }
            }
        }
        return false;
    }


    private void showKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        } catch (Exception e) {
            KLog.w("Search", "拉起键盘失败 " + e);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // 焦点在输入框上时，方向键用来「离开输入框」而不是移光标 —— 遥控器上光标移动毫无意义
        if (input != null && input.hasFocus() && event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    backBtn.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    searchBtn.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    focusFirstEntry();
                    return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    backBtn.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    showKeyboard();
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void doSearch(String raw, boolean record) {
        final String kw = raw == null ? "" : raw.trim();
        if (TextUtils.isEmpty(kw)) {
            Toast.makeText(this, "请输入关键词，或选一个热词", Toast.LENGTH_SHORT).show();
            focusFirstEntry();
            return;
        }
        if (record) {
            SearchHistoryStore.add(this, kw);
        }
        try {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Exception e) {
            KLog.w("Search", "收起键盘失败 " + e);
        }
        // 不 finish，返回还能回到搜索页改词
        SongListActivity.startSearch(this, kw, presetTab);
        // 从播放页点歌手/专辑进来（带 EXTRA_KEYWORD）：结果页按返回直接回播放页，
        // 搜索页自己退掉，栈里不留它。手动搜索（无 keyword）不受影响。
        if (getIntent().hasExtra(EXTRA_KEYWORD)) {
            finish();
        }
    }

    // ---------- 搜索历史 ----------

    private void renderHistory() {
        histBox.removeAllViews();
        List<String> hist = SearchHistoryStore.list(this);
        if (hist.isEmpty()) {
            histHeader.setVisibility(View.GONE);
            histBox.setVisibility(View.GONE);
            return;
        }
        histHeader.setVisibility(View.VISIBLE);
        histBox.setVisibility(View.VISIBLE);
        layoutChips(histBox, hist);
    }

    /** 把词表按宽度自动折行排成 chip 墙。 */
    private void layoutChips(LinearLayout box, List<String> words) {
        final int maxW = getResources().getDisplayMetrics().widthPixels
                - dp(16) * 2 - dp(16);
        LinearLayout row = null;
        int used = 0;
        for (final String word : words) {
            if (TextUtils.isEmpty(word)) {
                continue;
            }
            TextView chip = buildChip(word);
            chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int w = chip.getMeasuredWidth() + dp(8);
            if (row == null || used + w > maxW) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                row.setLayoutParams(rlp);
                box.addView(row);
                used = 0;
            }
            row.addView(chip);
            used += w;
        }
    }

    // ---------- 热门搜索 ----------

    private void loadHot() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<String[]> list = new KgApi().searchHot();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            renderHot(list);
                        }
                    });
                } catch (final Exception e) {
                    KLog.w("Search", "热搜失败 " + e);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            renderFallback();
                        }
                    });
                }
            }
        }).start();
    }

    /** 热搜拉不到：用内置词顶上，别让遥控无处可去。 */
    private void renderFallback() {
        List<String[]> list = new ArrayList<String[]>();
        for (String w : FALLBACK_HOT) {
            list.add(new String[]{w});
        }
        renderHot(list);
        hotTitle.setText("热门搜索（离线推荐）");
    }

    /** 把热词按两行内能放下就放一行算宽度，自动折行排成 chip 墙。 */
    private void renderHot(List<String[]> list) {
        hotBox.removeAllViews();
        if (list == null || list.isEmpty()) {
            renderFallback();
            return;
        }
        if (hotTitle.getText().length() == 0) {
            hotTitle.setText("热门搜索");
        }
        List<String> words = new ArrayList<String>();
        for (String[] kw : list) {
            words.add(kw[0]);
        }
        layoutChips(hotBox, words);
        // 渲染完把焦点送到第一个热词：遥控/无键盘环境立刻可用。
        // 但用户如果正在输入框里打字（触摸进来的），别把焦点抢走。
        hotBox.post(new Runnable() {
            @Override
            public void run() {
                View focused = getCurrentFocus();
                if (focused instanceof EditText) {
                    return;
                }
                focusFirstEntry();
            }
        });
    }

    private TextView buildChip(final String word) {
        TextView chip = new TextView(this);
        chip.setText(word);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.text_sm));
        // text_link 是 ColorStateList：聚焦变白。getColor(int) 在 4.4 上读不了 color selector
        chip.setTextColor(getResources().getColorStateList(R.color.text_link));
        chip.setGravity(android.view.Gravity.CENTER);
        int padH = dp(14);
        int padV = dp(9);
        chip.setPadding(padH, padV, padH, padV);
        chip.setBackgroundResource(R.drawable.bg_hot_chip);
        chip.setSingleLine(true);
        chip.setFocusable(true);
        chip.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                input.setText(word);
                input.setSelection(input.getText().length());
                doSearch(word, true);
            }
        });
        return chip;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
