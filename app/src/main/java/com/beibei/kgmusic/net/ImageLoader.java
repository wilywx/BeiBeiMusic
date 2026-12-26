package com.beibei.kgmusic.net;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import com.beibei.kgmusic.util.KLog;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 极简低内存图片加载器（移植自贝贝音乐）：
 * - 硬上限 2.5MB LruCache
 * - 固定 2 线程池
 * - inSampleSize 二次降采样 + RGB_565
 * - 封面 URL 已由服务端定尺（{size}=400），这里只做解码降采样
 */
public final class ImageLoader {

    private static final int MAX_CACHE_BYTES = 2500 * 1024;
    private static final int THREADS = 2;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(THREADS);
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            // getAllocationByteCount 是 API 19；4.2(17) 上用 getRowBytes*getHeight 回退
            if (Build.VERSION.SDK_INT >= 19) {
                return value.getAllocationByteCount();
            }
            return value.getRowBytes() * value.getHeight();
        }
    };

    private static ImageLoader instance;

    public static synchronized ImageLoader get() {
        if (instance == null) {
            instance = new ImageLoader();
        }
        return instance;
    }

    /** targetPx：目标边长（小图 64~96，大封面 256~400）。 */
    public void load(final String rawUrl, final int targetPx, final LoadCallback cb) {
        if (rawUrl == null || rawUrl.isEmpty()) {
            cb.onLoaded(null);
            return;
        }
        final String cacheKey = rawUrl + "@" + targetPx;
        Bitmap cached = cache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            cb.onLoaded(cached);
            return;
        }
        executor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = downloadAndDecode(rawUrl, targetPx);
                if (bmp != null) {
                    cache.put(cacheKey, bmp);
                }
                final Bitmap result = bmp;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onLoaded(result);
                    }
                });
            }
        });
    }

    public void clearCache() {
        cache.evictAll();
    }

    public int cacheUsageKb() {
        return cache.size() / 1024;
    }

    /**
     * 从已解码封面上采样 12×12 网格提取柔和氛围主色（零额外位图分配）。
     * 照搬 CarLite：过滤黑白灰、偏向有饱和度的色块，HSV 钳制饱和度/明度，
     * 输出鲜艳但不刺眼的主色；取不到返回兜底色。
     */
    public static int extractAccentColor(Bitmap bmp, int fallback) {
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() < 4 || bmp.getHeight() < 4) {
            return fallback;
        }
        long rSum = 0, gSum = 0, bSum = 0, count = 0;
        int stepX = Math.max(1, bmp.getWidth() / 12);
        int stepY = Math.max(1, bmp.getHeight() / 12);
        for (int y = stepY; y < bmp.getHeight() - stepY; y += stepY) {
            for (int x = stepX; x < bmp.getWidth() - stepX; x += stepX) {
                int c = bmp.getPixel(x, y);
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                // 过滤纯黑与纯白，偏向有饱和度的色块
                if (max > 45 && min < 225 && (max - min) > 22) {
                    rSum += r;
                    gSum += g;
                    bSum += b;
                    count++;
                }
            }
        }
        if (count == 0) {
            return fallback;
        }
        float[] hsv = new float[3];
        Color.RGBToHSV((int) (rSum / count), (int) (gSum / count), (int) (bSum / count), hsv);
        hsv[1] = Math.max(0.45f, Math.min(0.85f, hsv[1]));
        hsv[2] = Math.max(0.55f, Math.min(0.90f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    /**
     * HTTPS 建连前强开 TLS1.1/1.2（对照 KgClient / QishuiDirect 同一套包装）。
     * Android 4.x（API17~19）默认只开 TLS1.0，现代 CDN（如汽水 douyinpic）直接拒绝握手；
     * 新系统不受影响。非 HTTPS 连接原样返回。
     */
    public static void enableTls12(URLConnection raw) {
        if (!(raw instanceof HttpsURLConnection)) {
            return;
        }
        final HttpsURLConnection https = (HttpsURLConnection) raw;
        try {
            final SSLSocketFactory base = https.getSSLSocketFactory();
            https.setSSLSocketFactory(new SSLSocketFactory() {
                @Override
                public Socket createSocket(Socket s, String host, int port, boolean autoClose)
                        throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(s, host, port, autoClose);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(String host, int port) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
                        throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port, localHost, localPort);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(InetAddress host, int port) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(host, port);
                    enable(socket);
                    return socket;
                }

                @Override
                public Socket createSocket(InetAddress address, int port, InetAddress localAddress,
                                           int localPort) throws IOException {
                    SSLSocket socket = (SSLSocket) base.createSocket(address, port, localAddress, localPort);
                    enable(socket);
                    return socket;
                }

                @Override
                public String[] getDefaultCipherSuites() {
                    return base.getDefaultCipherSuites();
                }

                @Override
                public String[] getSupportedCipherSuites() {
                    return base.getSupportedCipherSuites();
                }

                private void enable(SSLSocket socket) {
                    try {
                        socket.setEnabledProtocols(new String[] { "TLSv1.1", "TLSv1.2" });
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            KLog.w("ImageLoader", "TLS1.2 包装失败（不影响新系统）: " + t);
        }
    }

    private Bitmap downloadAndDecode(String urlStr, int targetPx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            // 老系统（API17~19）默认只开 TLS1.0，HTTPS 封面（汽水 douyinpic CDN 等）握手直接失败，
            // 表现为「全部没有封面图」；建连前强开 TLS1.1/1.2（保留证书校验）。
            enableTls12(conn);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "KA-Music-Android41/1.0");
            if (conn.getResponseCode() != 200) {
                return null;
            }
            byte[] bytes = readAll(conn.getInputStream());
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > targetPx * 2
                    || bounds.outHeight / sample > targetPx * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Throwable t) {
            KLog.w("ImageLoader", "图片加载失败 " + urlStr + " : " + t);
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static byte[] readAll(java.io.InputStream is) throws Exception {
        if (is == null) {
            return null;
        }
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = is.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
        }
        is.close();
        return buf.toByteArray();
    }

    public interface LoadCallback {
        void onLoaded(Bitmap bmp);
    }
}
