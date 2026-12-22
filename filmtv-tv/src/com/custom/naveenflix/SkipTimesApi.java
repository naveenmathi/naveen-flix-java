package com.custom.naveenflix;

import android.text.TextUtils;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side intro/recap/credits skip timestamp resolver (placeholder endpoints in showcase).
 * Primary: Skip-segments v2 (movies & TV). Fallback: Skip-segments v1 (/segments).
 */
public final class SkipTimesApi {
    private static final String TAG = "NaveenFlix";
    private static final ConcurrentHashMap<String, SkipSegments> CACHE = new ConcurrentHashMap<>();

    public static final class Segment {
        public final long startMs;
        public final long endMs; // -1 means until end of video

        public Segment(long startMs, long endMs) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = endMs;
        }
    }

    public static final class SkipSegments {
        public Segment intro;
        public Segment recap;
        public Segment credits;

        public boolean isEmpty() {
            return intro == null && recap == null && credits == null;
        }
    }

    public interface Callback {
        void onResult(SkipSegments segments);
    }

    private SkipTimesApi() {}

    public static void fetchAsync(final String imdbId, final boolean isSeries, final int season, final int episode, final Callback cb) {
        if (cb == null || TextUtils.isEmpty(imdbId)) return;
        final String key = imdbId.trim().toLowerCase(java.util.Locale.US) + ":" + (isSeries ? (season + ":" + episode) : "movie");
        SkipSegments cached = CACHE.get(key);
        if (cached != null) {
            cb.onResult(cached);
            return;
        }
        new Thread(() -> {
            SkipSegments result = new SkipSegments();
            // 1. Primary: Skip-segments v2 (movies & TV)
            try {
                String q = "imdb_id=" + URLEncoder.encode(imdbId.trim(), "UTF-8");
                if (isSeries && season > 0 && episode > 0) {
                    q += "&season=" + season + "&episode=" + episode;
                }
                JSONObject json = httpGetJson("https://skip-segments.example.com/v2/media?" + q);
                if (json != null) {
                    result.intro = parseArrayFirst(json.optJSONArray("intro"));
                    result.credits = parseArrayFirst(json.optJSONArray("credits"));
                    result.recap = parseArrayFirst(json.optJSONArray("recap"));
                }
            } catch (Throwable ignored) {}

            // 2. Fallback: Skip-segments v1 (/segments)
            if (isSeries && season > 0 && episode > 0 && (result.intro == null || result.credits == null || result.recap == null)) {
                try {
                    String url = "https://skip-segments.example.com/segments?imdb_id="
                            + URLEncoder.encode(imdbId.trim(), "UTF-8")
                            + "&season=" + season + "&episode=" + episode;
                    JSONObject json = httpGetJson(url);
                    if (json != null) {
                        if (result.intro == null) result.intro = parseObject(json.optJSONObject("intro"));
                        if (result.recap == null) result.recap = parseObject(json.optJSONObject("recap"));
                        if (result.credits == null) result.credits = parseObject(json.optJSONObject("outro"));
                    }
                } catch (Throwable ignored) {}
            }

            CACHE.put(key, result);
            if (!result.isEmpty()) {
                Log.i(TAG, "SKIP_TIMES " + key
                        + " intro=" + fmtSeg(result.intro)
                        + " recap=" + fmtSeg(result.recap)
                        + " credits=" + fmtSeg(result.credits));
            }
            cb.onResult(result);
        }).start();
    }

    private static String fmtSeg(Segment s) {
        return s == null ? "none" : (s.startMs + ".." + s.endMs);
    }

    private static Segment parseArrayFirst(JSONArray arr) {
        if (arr == null || arr.length() == 0) return null;
        return parseObject(arr.optJSONObject(0));
    }

    private static Segment parseObject(JSONObject obj) {
        if (obj == null) return null;
        long start = obj.isNull("start_ms") ? 0L : obj.optLong("start_ms", 0L);
        long end = obj.isNull("end_ms") ? -1L : obj.optLong("end_ms", -1L);
        if (end != -1L && end <= start) return null;
        return new Segment(start, end);
    }

    private static JSONObject httpGetJson(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        Ipv4SslSocketFactory.apply(conn);
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(5000);
        conn.setRequestProperty("User-Agent", "NaveenFlix/1.52");
        conn.setRequestProperty("Accept", "application/json");
        int code = conn.getResponseCode();
        if (code != 200) return null;
        try (InputStream is = conn.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return new JSONObject(new String(bos.toByteArray(), "UTF-8"));
        }
    }
}
