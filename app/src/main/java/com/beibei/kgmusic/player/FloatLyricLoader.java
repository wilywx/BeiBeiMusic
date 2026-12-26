package com.beibei.kgmusic.player;

import com.beibei.kgmusic.net.KgApi;
import com.beibei.kgmusic.net.LrcParser;
import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.util.KLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * 悬浮歌词用的轻量歌词加载器（跑在 MusicService 的后台线程）。
 *
 * 播放页那套完整清洗（stripLeadingJunk）是私有的且已稳定，这里不碰它：
 * 悬浮条只需「当前行 + 下一行」两行，做最小清洗即可。解析失败静默返回空，不影响播放。
 */
final class FloatLyricLoader {

    private FloatLyricLoader() {
    }

    /** @return 解析后的歌词行；失败/无歌词返回空列表（非 null）。 */
    static List<LrcParser.Line> load(Song song) {
        java.util.List<LrcParser.Line> empty = new java.util.ArrayList<LrcParser.Line>();
        if (song == null) {
            return empty;
        }
        try {
            // 歌词按歌曲自身来源查（跨源播放收藏/搜索结果时不能跟全局音源走）
            String songSrc = song.effectiveSource();
            JSONArray cands = new KgApi(songSrc).searchLyric(song.hash, song.title,
                    song.durationMs / 1000L);
            if (cands == null || cands.length() == 0) {
                return empty;
            }
            JSONObject c = cands.optJSONObject(0);
            JSONObject l = new KgApi(songSrc).lyric(jsonStr(c, "id"), jsonStr(c, "accesskey"));
            String content = jsonStr(l, "decodedContent");
            if (content.isEmpty()) {
                content = jsonStr(l, "content");
            }
            if (content.isEmpty()) {
                content = jsonStr(l, "rawContent");
            }
            List<LrcParser.Line> lines = LrcParser.parse(content);
            stripMinimal(lines, song.title);
            // ★V5.62 协同歌词：播放页没打开时，服务后台这条是唯一取词路径，也推给桌面。
            if (!content.isEmpty()) MusicService.publishSharedLrc(content);
            return lines;
        } catch (Throwable t) {
            KLog.w("FloatLyric", "加载失败（静默） " + t);
            return empty;
        }
    }

    private static String jsonStr(JSONObject o, String key) {
        if (o == null) {
            return "";
        }
        try {
            String v = o.optString(key);
            return v == null || "null".equals(v) ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 剃开头标题行 + 制作信息行（冒号短行），正文不碰。 */
    private static void stripMinimal(List<LrcParser.Line> lines, String title) {
        String base = title == null ? "" : title.replaceAll("[（(].*?[)）]", "").replace(" ", "");
        for (int i = 0; i < lines.size() && i < 20; ) {
            String t = text(lines.get(i));
            boolean drop = t.isEmpty() || isCredit(t);
            if (!drop && i < 6 && base.length() >= 2) {
                String head = t.replace(" ", "");
                drop = head.contains(base) && head.length() <= base.length() + 14;
            }
            if (!drop) {
                break;
            }
            lines.remove(i);
        }
    }

    private static boolean isCredit(String text) {
        if (text.length() > 60) {
            return false;
        }
        int a = text.indexOf(':');
        int b = text.indexOf('：');
        int colon = a < 0 ? b : (b < 0 ? a : Math.min(a, b));
        if (colon <= 0) {
            return false;
        }
        String head = text.substring(0, colon);
        String[] words = {"作词", "作曲", "编曲", "制作", "统筹", "企划", "监制", "混音",
                "母带", "出品", "录音", "演唱", "原唱", "填词", "谱曲", "和声", "吉他", "贝斯", "词", "曲"};
        for (String w : words) {
            if (head.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String text(LrcParser.Line ln) {
        return ln == null || ln.text == null ? "" : ln.text.trim();
    }
}
