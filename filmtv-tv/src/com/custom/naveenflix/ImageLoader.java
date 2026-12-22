package com.custom.naveenflix;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight LIFO thread-pooled poster bitmap loader with bounded LRU cache and stale-view cancellation.
 */
public final class ImageLoader {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = new ThreadPoolExecutor(
            6, 6, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingDeque<Runnable>() {
                @Override
                public boolean offer(Runnable e) {
                    return super.offerFirst(e);
                }
            });
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private static String toTmdbLowResUrl(String url) {
        if (TextUtils.isEmpty(url) || !url.contains("image.tmdb.org/t/p/")) return null;
        if (url.contains("/w780/")) return url.replace("/w780/", "/w185/");
        if (url.contains("/w1280/")) return url.replace("/w1280/", "/w185/");
        if (url.contains("/original/")) return url.replace("/original/", "/w185/");
        if (url.contains("/w500/")) return url.replace("/w500/", "/w185/");
        return null;
    }

    private interface TagCheck {
        boolean isCurrent();
    }

    private static Bitmap fetchBitmap(String targetUrl, int maxWidthPx, TagCheck check) {
        try {
            if (!check.isCurrent()) return null;
            HttpURLConnection c = (HttpURLConnection) new URL(targetUrl).openConnection();
            Ipv4SslSocketFactory.apply(c);
            c.setConnectTimeout(4000);
            c.setReadTimeout(5000);
            c.setRequestProperty("Connection", "close");
            c.setInstanceFollowRedirects(true);
            byte[] data;
            try (InputStream is = c.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (!check.isCurrent()) return null;
                    bos.write(buf, 0, n);
                }
                data = bos.toByteArray();
            }
            if (!check.isCurrent()) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            int sample = 1;
            while (opts.outWidth / sample > Math.max(120, maxWidthPx)) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private ImageLoader() {}

    public static void clearPending(View root) {
        if (root instanceof ImageView) {
            root.setTag(null);
        } else if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clearPending(vg.getChildAt(i));
            }
        }
    }

    public static void load(ImageView iv, String url, int targetWidthPx) {
        View autoLoader = null;
        if (iv != null && iv.getParent() instanceof ViewGroup) {
            View maybe = ((ViewGroup) iv.getParent()).findViewById(android.R.id.progress);
            if (maybe != null) autoLoader = maybe;
        }
        load(iv, url, targetWidthPx, autoLoader);
    }

    public static void load(ImageView iv, String url, int targetWidthPx, final View loader) {
        iv.setTag(url);
        if (TextUtils.isEmpty(url)) {
            if (iv.getDrawable() == null) {
            iv.setImageBitmap(null);
        }
            if (loader != null) loader.setVisibility(View.GONE);
            return;
        }
        Bitmap cached = CACHE.get(url);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            if (loader != null) loader.setVisibility(View.GONE);
            return;
        }
        // Progressive low-res preview for TMDB images so tiles display immediately while high-res downloads
        final String lowResUrl = toTmdbLowResUrl(url);
        if (lowResUrl != null) {
            Bitmap lowCached = CACHE.get(lowResUrl);
            if (lowCached != null && !lowCached.isRecycled()) {
                iv.setImageBitmap(lowCached);
                if (loader != null) loader.setVisibility(View.GONE);
            } else if (iv.getDrawable() == null) {
                if (loader != null) loader.setVisibility(View.VISIBLE);
                POOL.execute(() -> {
                    if (!url.equals(iv.getTag())) return;
                    Bitmap lowBmp = fetchBitmap(lowResUrl, 300, () -> url.equals(iv.getTag()));
                    if (lowBmp != null) {
                        CACHE.put(lowResUrl, lowBmp);
                        MAIN.post(() -> {
                            if (url.equals(iv.getTag()) && CACHE.get(url) == null) {
                                iv.setImageBitmap(lowBmp);
                                if (loader != null) loader.setVisibility(View.GONE);
                            }
                        });
                    }
                });
            } else {
                if (loader != null) loader.setVisibility(View.GONE);
            }
        } else {
            if (iv.getDrawable() == null) {
                if (loader != null) loader.setVisibility(View.VISIBLE);
            } else {
                if (loader != null) loader.setVisibility(View.GONE);
            }
        }
        POOL.execute(() -> {
            if (!url.equals(iv.getTag())) return;
            Throwable lastErr = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    if (!url.equals(iv.getTag())) return;
                    String targetUrl = url;
                    HttpURLConnection c = null;
                    for (int hop = 0; hop < 3; hop++) {
                        c = (HttpURLConnection) new URL(targetUrl).openConnection();
                        Ipv4SslSocketFactory.apply(c);
                        c.setConnectTimeout(8000);
                        c.setReadTimeout(10000);
                        c.setRequestProperty("Connection", "close");
                        c.setInstanceFollowRedirects(true);
                        int code = c.getResponseCode();
                        if (code == 301 || code == 302 || code == 307 || code == 308) {
                            String loc = c.getHeaderField("Location");
                            if (!TextUtils.isEmpty(loc)) {
                                targetUrl = loc;
                                continue;
                            }
                        }
                        break;
                    }
                    byte[] data;
                    try (InputStream is = c.getInputStream()) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = is.read(buf)) != -1) {
                            if (!url.equals(iv.getTag())) return;
                            bos.write(buf, 0, n);
                        }
                        data = bos.toByteArray();
                    }
                    if (!url.equals(iv.getTag())) return;
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                    int sample = 1;
                    while (opts.outWidth / sample > Math.max(180, Math.round(targetWidthPx * 1.25f))) {
                        sample *= 2;
                    }
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                    if (bmp != null) {
                        CACHE.put(url, bmp);
                        MAIN.post(() -> {
                            if (url.equals(iv.getTag())) {
                                iv.setImageBitmap(bmp);
                                if (loader != null) loader.setVisibility(View.GONE);
                            }
                        });
                        return;
                    }
                } catch (Throwable t) {
                    lastErr = t;
                }
            }
            if (url.equals(iv.getTag())) {
                if (lastErr != null) {
                    Log.w("NaveenFlix", "Image load failed: " + url, lastErr);
                }
                if (loader != null) {
                    MAIN.post(() -> {
                        if (url.equals(iv.getTag())) {
                            loader.setVisibility(View.GONE);
                        }
                    });
                }
            }
        });
    }
}
