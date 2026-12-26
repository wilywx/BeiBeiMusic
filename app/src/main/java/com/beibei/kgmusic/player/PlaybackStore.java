package com.beibei.kgmusic.player;

import android.content.Context;

import com.beibei.kgmusic.net.Song;
import com.beibei.kgmusic.util.KLog;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 上次播放现场（队列 + 序号 + 进度 + 模式）落盘。
 *
 * 用 Java 序列化写文件，不走 SharedPreferences：队列可能上百首，放 SP 会把
 * 整个偏好文件撑大，每次读配置都跟着解析。Song 已经是 Serializable，直接写。
 * 写临时文件再 rename，避免进程被杀时留下半个文件读不出来。
 */
public final class PlaybackStore {

    private static final String FILE_NAME = "last_playback.bin";
    private static final int VERSION = 1;

    public static final class Snapshot {
        public final List<Song> queue;
        public final int index;
        public final long positionMs;
        public final int mode;

        Snapshot(List<Song> queue, int index, long positionMs, int mode) {
            this.queue = queue;
            this.index = index;
            this.positionMs = positionMs;
            this.mode = mode;
        }
    }

    private PlaybackStore() {
    }

    public static void save(Context ctx, List<Song> queue, int index, long positionMs, int mode) {
        if (ctx == null || queue == null || queue.isEmpty()) {
            return;
        }
        File dir = ctx.getFilesDir();
        if (dir == null) {
            return;
        }
        File tmp = new File(dir, FILE_NAME + ".tmp");
        File dst = new File(dir, FILE_NAME);
        ObjectOutputStream out = null;
        try {
            out = new ObjectOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)));
            out.writeInt(VERSION);
            out.writeObject(new ArrayList<Song>(queue));
            out.writeInt(index);
            out.writeLong(positionMs);
            out.writeInt(mode);
            out.flush();
            out.close();
            out = null;
            if (dst.exists() && !dst.delete()) {
                KLog.w("PlaybackStore", "旧现场删除失败");
            }
            if (!tmp.renameTo(dst)) {
                KLog.w("PlaybackStore", "现场重命名失败");
            }
        } catch (Exception e) {
            KLog.w("PlaybackStore", "保存现场失败 " + e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** @return null 表示没有可用现场。 */
    public static Snapshot load(Context ctx) {
        if (ctx == null) {
            return null;
        }
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        if (!f.exists() || f.length() <= 0L) {
            return null;
        }
        ObjectInputStream in = null;
        try {
            in = new ObjectInputStream(new BufferedInputStream(new FileInputStream(f)));
            int version = in.readInt();
            if (version != VERSION) {
                return null;
            }
            Object obj = in.readObject();
            if (!(obj instanceof List)) {
                return null;
            }
            List<?> raw = (List<?>) obj;
            List<Song> queue = new ArrayList<Song>(raw.size());
            for (Object o : raw) {
                if (o instanceof Song) {
                    queue.add((Song) o);
                }
            }
            int index = in.readInt();
            long pos = in.readLong();
            int mode = in.readInt();
            if (queue.isEmpty()) {
                return null;
            }
            if (index < 0 || index >= queue.size()) {
                index = 0;
            }
            if (pos < 0L) {
                pos = 0L;
            }
            return new Snapshot(queue, index, pos, mode);
        } catch (Exception e) {
            KLog.w("PlaybackStore", "读取现场失败 " + e);
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) {
            return;
        }
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        if (f.exists() && !f.delete()) {
            KLog.w("PlaybackStore", "清除现场失败");
        }
    }
}
