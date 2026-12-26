package com.beibei.kgmusic.net;

/** 酷我 KuwoDES：自定义 S 盒的 DES，表由 base.apk 的 smali 自动导出。 */
final class KuwoDes {
    private static final int[] IP = new int[] { 57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3, 61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7, 56, 48, 40, 32, 24, 16, 8, 0, 58, 50, 42, 34, 26, 18, 10, 2, 60, 52, 44, 36, 28, 20, 12, 4, 62, 54, 46, 38, 30, 22, 14, 6 };
    private static final int[] E = new int[] { 31, 0, 1, 2, 3, 4, -1, -1, 3, 4, 5, 6, 7, 8, -1, -1, 7, 8, 9, 10, 11, 12, -1, -1, 11, 12, 13, 14, 15, 16, -1, -1, 15, 16, 17, 18, 19, 20, -1, -1, 19, 20, 21, 22, 23, 24, -1, -1, 23, 24, 25, 26, 27, 28, -1, -1, 27, 28, 29, 30, 31, 30, -1, -1 };
    private static final int[] P = new int[] { 15, 6, 19, 20, 28, 11, 27, 16, 0, 14, 22, 25, 4, 17, 30, 9, 1, 7, 23, 13, 31, 26, 2, 8, 18, 12, 29, 5, 21, 10, 3, 24 };
    private static final int[] FP = new int[] { 39, 7, 47, 15, 55, 23, 63, 31, 38, 6, 46, 14, 54, 22, 62, 30, 37, 5, 45, 13, 53, 21, 61, 29, 36, 4, 44, 12, 52, 20, 60, 28, 35, 3, 43, 11, 51, 19, 59, 27, 34, 2, 42, 10, 50, 18, 58, 26, 33, 1, 41, 9, 49, 17, 57, 25, 32, 0, 40, 8, 48, 16, 56, 24 };
    private static final int[] PC1 = new int[] { 56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35, 62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3 };
    private static final int[] PC2 = new int[] { 13, 16, 10, 23, 0, 4, -1, -1, 2, 27, 14, 5, 20, 9, -1, -1, 22, 18, 11, 3, 25, 7, -1, -1, 15, 6, 26, 19, 12, 1, -1, -1, 40, 51, 30, 36, 46, 54, -1, -1, 29, 39, 50, 44, 32, 47, -1, -1, 43, 48, 38, 55, 33, 52, -1, -1, 45, 41, 49, 35, 28, 31, -1, -1 };
    private static final int[] SHIFT = new int[] { 1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1 };
    private static final int[][] SBOX = new int[][] {
        { 14, 4, 3, 15, 2, 13, 5, 3, 13, 14, 6, 9, 11, 2, 0, 5, 4, 1, 10, 12, 15, 6, 9, 10, 1, 8, 12, 7, 8, 11, 7, 0, 0, 15, 10, 5, 14, 4, 9, 10, 7, 8, 12, 3, 13, 1, 3, 6, 15, 12, 6, 11, 2, 9, 5, 0, 4, 2, 11, 14, 1, 7, 8, 13 },
        { 15, 0, 9, 5, 6, 10, 12, 9, 8, 7, 2, 12, 3, 13, 5, 2, 1, 14, 7, 8, 11, 4, 0, 3, 14, 11, 13, 6, 4, 1, 10, 15, 3, 13, 12, 11, 15, 3, 6, 0, 4, 10, 1, 7, 8, 4, 11, 14, 13, 8, 0, 6, 2, 15, 9, 5, 7, 1, 10, 12, 14, 2, 5, 9 },
        { 10, 13, 1, 11, 6, 8, 11, 5, 9, 4, 12, 2, 15, 3, 2, 14, 0, 6, 13, 1, 3, 15, 4, 10, 14, 9, 7, 12, 5, 0, 8, 7, 13, 1, 2, 4, 3, 6, 12, 11, 0, 13, 5, 14, 6, 8, 15, 2, 7, 10, 8, 15, 4, 9, 11, 5, 9, 0, 14, 3, 10, 7, 1, 12 },
        { 7, 10, 1, 15, 0, 12, 11, 5, 14, 9, 8, 3, 9, 7, 4, 8, 13, 6, 2, 1, 6, 11, 12, 2, 3, 0, 5, 14, 10, 13, 15, 4, 13, 3, 4, 9, 6, 10, 1, 12, 11, 0, 2, 5, 0, 13, 14, 2, 8, 15, 7, 4, 15, 1, 10, 7, 5, 6, 12, 11, 3, 8, 9, 14 },
        { 2, 4, 8, 15, 7, 10, 13, 6, 4, 1, 3, 12, 11, 7, 14, 0, 12, 2, 5, 9, 10, 13, 0, 3, 1, 11, 15, 5, 6, 8, 9, 14, 14, 11, 5, 6, 4, 1, 3, 10, 2, 12, 15, 0, 13, 2, 8, 5, 11, 8, 0, 15, 7, 14, 9, 4, 12, 7, 10, 9, 1, 13, 6, 3 },
        { 12, 9, 0, 7, 9, 2, 14, 1, 10, 15, 3, 4, 6, 12, 5, 11, 1, 14, 13, 0, 2, 8, 7, 13, 15, 5, 4, 10, 8, 3, 11, 6, 10, 4, 6, 11, 7, 9, 0, 6, 4, 2, 13, 1, 9, 15, 3, 8, 15, 3, 1, 14, 12, 5, 11, 0, 2, 12, 14, 7, 5, 10, 8, 13 },
        { 4, 1, 3, 10, 15, 12, 5, 0, 2, 11, 9, 6, 8, 7, 6, 9, 11, 4, 12, 15, 0, 3, 10, 5, 14, 13, 7, 8, 13, 14, 1, 2, 13, 6, 14, 9, 4, 1, 2, 14, 11, 13, 5, 0, 1, 10, 8, 3, 0, 11, 3, 5, 9, 4, 15, 2, 7, 8, 12, 15, 10, 7, 6, 12 },
        { 13, 7, 10, 0, 6, 9, 5, 15, 8, 4, 3, 10, 11, 14, 12, 5, 2, 11, 9, 6, 15, 12, 0, 3, 4, 1, 14, 13, 1, 2, 7, 8, 1, 2, 12, 15, 10, 4, 0, 3, 13, 14, 6, 9, 7, 8, 9, 6, 15, 1, 5, 12, 3, 10, 14, 5, 8, 7, 11, 0, 4, 13, 2, 11 },
    };

    private static final long[] ROTMASK = new long[] { 0L, 0x100001L, 0x300003L };
    /** 密钥固定 "ylzsxkwm"，子密钥只算一次；用 ASCII 字面量避免任何平台编码差异。 */
    private static final long[] KEY_SUBS = subkeys(new byte[] {
        0x79, 0x6c, 0x7a, 0x73, 0x78, 0x6b, 0x77, 0x6d
    });

    private static long perm(int[] table, int n, long v) {
        long out = 0L;
        for (int i = 0; i < n; i++) {
            int t = table[i];
            if (t >= 0 && ((v >> t) & 1L) != 0L) {
                out |= (1L << i);
            }
        }
        return out;
    }

    private static long[] subkeys(byte[] key) {
        long k = perm(PC1, 56, le(key));
        long[] subs = new long[16];
        for (int i = 0; i < 16; i++) {
            int sh = SHIFT[i];
            long m = ROTMASK[sh];
            k = (((k & m) << (28 - sh)) | ((k & ~m) >> sh)) & 0xFFFFFFFFFFFFFFL;
            subs[i] = perm(PC2, 64, k);
        }
        return subs;
    }

    private static long le(byte[] b) {
        long v = 0L;
        for (int i = b.length - 1; i >= 0; i--) {
            v = (v << 8) | (b[i] & 0xFFL);
        }
        return v;
    }

    private static byte[] leBytes(long v, int n) {
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) ((v >> (8 * i)) & 0xFFL);
        }
        return out;
    }

    private static byte[] cryptBlock(byte[] block, long[] subs, boolean decrypt) {
        long m = perm(IP, 64, le(block));
        int L = (int) (m & 0xFFFFFFFFL);
        int R = (int) ((m >> 32) & 0xFFFFFFFFL);
        for (int r = 0; r < 16; r++) {
            long sub = decrypt ? subs[15 - r] : subs[r];
            long o = perm(E, 64, R & 0xFFFFFFFFL) ^ sub;
            int r32 = 0;
            for (int j = 7; j >= 0; j--) {
                int idx = (int) ((o >> (8 * j)) & 0xFFL);
                r32 = ((r32 << 4) | (SBOX[j][idx & 0x3F] & 0xF)) & 0xFFFFFFFF;
            }
            int f = (int) perm(P, 32, r32 & 0xFFFFFFFFL);
            int nr = L ^ f;
            L = R;
            R = nr;
        }
        long out = (((long) L) << 32) | (R & 0xFFFFFFFFL);
        return leBytes(perm(FP, 64, out), 8);
    }

    static byte[] encrypt(String data) {
        byte[] raw;
        try {
            raw = data.getBytes("UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            raw = data.getBytes();
        }
        int pad = (8 - (raw.length % 8)) % 8;
        byte[] buf = new byte[raw.length + pad];
        System.arraycopy(raw, 0, buf, 0, raw.length);
        byte[] out = new byte[buf.length];
        for (int i = 0; i < buf.length; i += 8) {
            byte[] c = cryptBlock(java.util.Arrays.copyOfRange(buf, i, i + 8), KEY_SUBS, false);
            System.arraycopy(c, 0, out, i, 8);
        }
        return out;
    }

    private KuwoDes() {}
}
