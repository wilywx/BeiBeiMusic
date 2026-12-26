package com.beibei.kgmusic.net;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标准 LRC 解析：[mm:ss.xx]歌词，一行可带多个时间戳。
 *
 * 相比旧版补了三件事（旧版直接把酷狗的歌词解析歪了）：
 * 1. 解析 [offset:±毫秒]，整首按偏移量平移（很多歌词带非零 offset，旧版忽略后整首错位）
 * 2. 丢掉首行「歌手 - 歌名」这类元信息行（酷狗 LRC 的第一行不是歌词）
 * 3. 兼容 [mm:ss]、[mm:ss.x]、[mm:ss.xxx] 三种小数位
 */
public final class LrcParser {

    private static final Pattern TIMESTAMP =
            Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern OFFSET = Pattern.compile("\\[offset:\\s*([+-]?\\d+)\\s*]",
            Pattern.CASE_INSENSITIVE);

    public static final class Line {
        public final long timeMs;
        public final String text;

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public static List<Line> parse(String rawLrc) {
        List<Line> out = new ArrayList<Line>(96);
        if (rawLrc == null || rawLrc.trim().isEmpty()) {
            return out;
        }
        // 去掉 BOM
        String raw = rawLrc.replace("\r", "");
        if (raw.length() > 0 && raw.charAt(0) == '\uFEFF') {
            raw = raw.substring(1);
        }

        long offsetMs = 0L;
        Matcher om = OFFSET.matcher(raw);
        if (om.find()) {
            try {
                offsetMs = Long.parseLong(om.group(1));
            } catch (NumberFormatException ignored) {
            }
        }

        for (String line : raw.split("\n")) {
            String s = line.trim();
            if (s.isEmpty()) {
                continue;
            }
            List<Long> times = new ArrayList<Long>(2);
            Matcher m = TIMESTAMP.matcher(s);
            int idx = 0;
            while (m.find(idx)) {
                long min = parseLong(m.group(1));
                long sec = parseLong(m.group(2));
                String frac = m.group(3);
                long ms = 0L;
                if (frac != null) {
                    // 1 位=百毫秒，2 位=十毫秒，3 位=毫秒
                    long v = parseLong(frac);
                    if (frac.length() == 1) {
                        ms = v * 100L;
                    } else if (frac.length() == 2) {
                        ms = v * 10L;
                    } else {
                        ms = v;
                    }
                }
                times.add(min * 60000L + sec * 1000L + ms);
                idx = m.end();
            }
            if (times.isEmpty()) {
                continue;
            }
            String text = s.substring(idx).trim();
            if (text.isEmpty()) {
                continue;
            }
            for (Long t : times) {
                long v = t + offsetMs;
                if (v < 0) {
                    v = 0;
                }
                out.add(new Line(v, text));
            }
        }

        Collections.sort(out, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });

        // 首行是「歌手 - 歌名」的元信息，不是歌词，去掉
        if (!out.isEmpty()) {
            Line first = out.get(0);
            if (first.timeMs <= 800 && first.text.contains(" - ") && first.text.length() <= 40) {
                out.remove(0);
            }
        }
        return out;
    }

    private static long parseLong(String s) {
        if (s == null || s.isEmpty()) {
            return 0L;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
