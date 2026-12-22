package com.custom.naveenflix;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pluggable metadata and P2P stream aggregation client (example endpoints in showcase).
 * Also includes a pre-flight bandwidth tester to predict buffer-free playback.
 */
public final class TorrentioApi {
    private static final String TAG = "P2pStreamApi";
    private static final String METADATA_BASE = "https://metadata.example.com/catalog";
    private static final String STREAM_INDEX_BASE = "https://p2p-provider.example.com/stream";
    private static final String SPEED_TEST_URL = "https://speed-test.example.com/__down?bytes=1500000";

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<String, String> IMDB_CACHE = new ConcurrentHashMap<>();

    private static volatile double lastMeasuredSpeedMbps = -1.0;
    private static volatile long lastSpeedTestTimestamp = 0L;

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(Exception error);
    }

    private TorrentioApi() {}

    /**
     * Cleans titles by removing year parentheticals, season/series designations,
     * volume/part markers, and trailing separators.
     * Examples:
     * "Doctor Who - Season 1" -> "Doctor Who"
     * "Doctor Who (2005) - Season 1" -> "Doctor Who"
     * "Friends - Season 10" -> "Friends"
     * "The Eminence in Shadow 2nd Season" -> "The Eminence in Shadow"
     */
    public static String cleanTitle(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        // 1. Remove 4-digit years in parentheses/brackets e.g. (2005) or [2021]
        s = s.replaceAll("(?i)\\s*[\\[\\(](?:19\\d{2}|20\\d{2})[\\]\\)]", " ");
        // 2. Remove Season / Series / Cour / Part / Volume suffixes
        s = s.replaceAll("(?i)\\s*[-–:]*\\s*(?:complete\\s+)?(?:season|series|s)\\s*\\d+.*$", "");
        s = s.replaceAll("(?i)\\s*[-–:]*\\s*\\d+(?:st|nd|rd|th)\\s+(?:season|series).*$", "");
        s = s.replaceAll("(?i)\\s*[-–:]*\\s*(?:the\\s+)?final\\s+season.*$", "");
        s = s.replaceAll("(?i)\\s*[-–:]*\\s*(?:part|cour|volume|vol)\\s*\\d+.*$", "");
        s = s.replaceAll("(?i)\\s*[\\[\\(]\\s*season\\s*\\d+\\s*[\\]\\)].*$", "");
        // 3. Remove trailing/leading punctuation
        s = s.replaceAll("^[\\s\\-–:.,/]+|[\\s\\-–:.,/]+$", "").trim();
        return TextUtils.isEmpty(s) ? raw.trim() : s;
    }

    public static String extractYearFromTitle(String raw) {
        if (raw == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[\\[\\(](19\\d{2}|20\\d{2})[\\]\\)]").matcher(raw);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    /**
     * Resolves an IMDb ID (e.g. "tt15398776") from movie/series title and optional year.
     */
    public static void resolveImdbId(final String title, final String year, final boolean isSeries, final Callback<String> callback) {
        if (TextUtils.isEmpty(title)) {
            if (callback != null) callback.onError(new IllegalArgumentException("Empty title"));
            return;
        }

        // Check if title is already an IMDb ID
        final String trimmed = title.trim();
        if (trimmed.startsWith("tt") && trimmed.length() >= 7 && TextUtils.isDigitsOnly(trimmed.substring(2))) {
            if (callback != null) callback.onSuccess(trimmed);
            return;
        }

        final String cleanedTitle = cleanTitle(trimmed);
        final String effYear = (year != null && !year.trim().isEmpty()) ? year.trim() : extractYearFromTitle(trimmed);

        final String cacheKey = (isSeries ? "series:" : "movie:") + cleanedTitle.toLowerCase(Locale.ROOT) + ":" + effYear;
        String cached = IMDB_CACHE.get(cacheKey);
        if (cached != null) {
            if (callback != null) callback.onSuccess(cached);
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                String type = isSeries ? "series" : "movie";
                String bestId = queryMetadataCatalog(cleanedTitle, effYear, type);

                // If not found with cleaned title and type, try fallback with trimmed title if different
                if (bestId == null && !cleanedTitle.equalsIgnoreCase(trimmed)) {
                    bestId = queryMetadataCatalog(trimmed, effYear, type);
                }

                // If still not found, try opposite type (e.g. movie for series or series for movie, for mini-series/specials)
                if (bestId == null) {
                    bestId = queryMetadataCatalog(cleanedTitle, effYear, isSeries ? "movie" : "series");
                }

                if (bestId != null) {
                    IMDB_CACHE.put(cacheKey, bestId);
                    final String res = bestId;
                    MAIN_HANDLER.post(() -> {
                        if (callback != null) callback.onSuccess(res);
                    });
                } else {
                    throw new Exception("No IMDb ID found for: " + trimmed);
                }
            } catch (final Exception e) {
                Log.w(TAG, "Metadata resolution error", e);
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onError(e);
                });
            }
        });
    }

    private static String queryMetadataCatalog(String searchTitle, String targetYear, String type) {
        if (TextUtils.isEmpty(searchTitle)) return null;
        try {
            String encoded = URLEncoder.encode(searchTitle, "UTF-8");
            String urlStr = METADATA_BASE + "/" + type + "/top/search=" + encoded + ".json";

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "NaveenFlix/1.0");

            if (conn.getResponseCode() != 200) {
                return null;
            }

            String jsonStr = readStream(conn.getInputStream());
            JSONObject root = new JSONObject(jsonStr);
            JSONArray metas = root.optJSONArray("metas");
            if (metas == null || metas.length() == 0) return null;

            String bestId = null;
            int bestScore = Integer.MIN_VALUE;

            for (int i = 0; i < metas.length(); i++) {
                JSONObject m = metas.getJSONObject(i);
                String imdbId = m.optString("imdb_id", m.optString("id", ""));
                if (TextUtils.isEmpty(imdbId)) continue;

                String mName = m.optString("name", "").trim();
                String mYear = m.optString("releaseInfo", m.optString("year", "")).trim();

                int score = 100 - i; // Position bias in top search results

                // Exact name match bonus
                if (mName.equalsIgnoreCase(searchTitle)) {
                    score += 500;
                } else if (mName.toLowerCase(Locale.ROOT).startsWith(searchTitle.toLowerCase(Locale.ROOT))) {
                    score += 200;
                }

                // Target year evaluation
                if (!TextUtils.isEmpty(targetYear)) {
                    if (mYear.contains(targetYear)) {
                        score += 500;
                    } else {
                        score -= 150;
                    }
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestId = imdbId;
                }
            }

            return bestId;
        } catch (Exception e) {
            Log.w(TAG, "Metadata search failed for " + searchTitle, e);
            return null;
        }
    }

    public static class EpisodeMetadata {
        public final int season;
        public final int episode;
        public final String title;
        public final String thumbnail;
        public final String overview;
        public final String released;

        public EpisodeMetadata(int season, int episode, String title, String thumbnail, String overview, String released) {
            this.season = season;
            this.episode = episode;
            this.title = title;
            this.thumbnail = thumbnail;
            this.overview = overview;
            this.released = released;
        }
    }

    private static final Map<String, Map<Integer, EpisodeMetadata>> EP_META_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, List<EpisodeMetadata>> SPECIALS_CACHE = new ConcurrentHashMap<>();

    /**
     * Fetches series episode metadata (titles, thumbnails, overviews) from configured metadata provider.
     */
    public static void fetchEpisodeMetadata(final String imdbId, final int season, final Callback<Map<Integer, EpisodeMetadata>> callback) {
        if (TextUtils.isEmpty(imdbId)) {
            if (callback != null) callback.onError(new IllegalArgumentException("Empty IMDb ID"));
            return;
        }

        final int sNum = season >= 0 ? season : 1;
        final String cacheKey = imdbId + ":" + sNum;
        Map<Integer, EpisodeMetadata> cached = EP_META_CACHE.get(cacheKey);
        if (cached != null) {
            if (callback != null) callback.onSuccess(cached);
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                String urlStr = "https://metadata.example.com/meta/series/" + imdbId.trim() + ".json";
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("User-Agent", "NaveenFlix/1.0");

                if (conn.getResponseCode() != 200) {
                    throw new Exception("Metadata HTTP " + conn.getResponseCode());
                }

                String jsonStr = readStream(conn.getInputStream());
                JSONObject root = new JSONObject(jsonStr);
                JSONObject meta = root.optJSONObject("meta");
                Map<Integer, EpisodeMetadata> map = new LinkedHashMap<>();

                if (meta != null) {
                    JSONArray videos = meta.optJSONArray("videos");
                    if (videos != null) {
                        for (int i = 0; i < videos.length(); i++) {
                            JSONObject v = videos.getJSONObject(i);
                            int vSeason = v.optInt("season", 1);
                            int vEp = v.optInt("episode", v.optInt("number", 0));
                            if (vSeason == sNum && vEp > 0) {
                                String vTitle = v.optString("name", v.optString("title", "Episode " + vEp));
                                String vThumb = v.optString("thumbnail", "");
                                if (TextUtils.isEmpty(vThumb)) {
                                    vThumb = "https://images.example.com/" + imdbId.trim() + "/" + sNum + "/" + vEp + "/w780.jpg";
                                }
                                String vOverview = v.optString("overview", "");
                                if (TextUtils.isEmpty(vOverview)) {
                                    vOverview = v.optString("description", "");
                                }
                                String vReleased = v.optString("released", "");
                                map.put(vEp, new EpisodeMetadata(vSeason, vEp, vTitle, vThumb, vOverview, vReleased));
                            }
                        }
                    }
                }

                EP_META_CACHE.put(cacheKey, map);
                final Map<Integer, EpisodeMetadata> res = map;
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onSuccess(res);
                });
            } catch (final Exception e) {
                Log.w(TAG, "fetchEpisodeMetadata error for " + imdbId, e);
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onError(e);
                });
            }
        });
    }

    /**
     * Fetches Season 0 (Specials) episodes metadata from configured metadata provider.
     */
    public static void fetchSpecials(final String imdbId, final Callback<List<EpisodeMetadata>> callback) {
        if (TextUtils.isEmpty(imdbId)) {
            if (callback != null) callback.onError(new IllegalArgumentException("Empty IMDb ID"));
            return;
        }

        final String cacheKey = imdbId + ":specials";
        List<EpisodeMetadata> cached = SPECIALS_CACHE.get(cacheKey);
        if (cached != null) {
            if (callback != null) callback.onSuccess(cached);
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                String urlStr = "https://metadata.example.com/meta/series/" + imdbId.trim() + ".json";
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("User-Agent", "NaveenFlix/1.0");

                if (conn.getResponseCode() != 200) {
                    throw new Exception("Metadata HTTP " + conn.getResponseCode());
                }

                String jsonStr = readStream(conn.getInputStream());
                JSONObject root = new JSONObject(jsonStr);
                JSONObject meta = root.optJSONObject("meta");
                List<EpisodeMetadata> list = new ArrayList<>();

                if (meta != null) {
                    JSONArray videos = meta.optJSONArray("videos");
                    if (videos != null) {
                        for (int i = 0; i < videos.length(); i++) {
                            JSONObject v = videos.getJSONObject(i);
                            int vSeason = v.optInt("season", 1);
                            int vEp = v.optInt("episode", v.optInt("number", 0));
                            if (vSeason == 0 && vEp > 0) {
                                String vTitle = v.optString("name", v.optString("title", "Special " + vEp));
                                String vThumb = v.optString("thumbnail", "");
                                if (TextUtils.isEmpty(vThumb)) {
                                    vThumb = "https://images.example.com/" + imdbId.trim() + "/0/" + vEp + "/w780.jpg";
                                }
                                String vOverview = v.optString("overview", "");
                                if (TextUtils.isEmpty(vOverview)) {
                                    vOverview = v.optString("description", "");
                                }
                                String vReleased = v.optString("released", "");
                                list.add(new EpisodeMetadata(0, vEp, vTitle, vThumb, vOverview, vReleased));
                            }
                        }
                    }
                }

                Collections.sort(list, (a, b) -> Integer.compare(a.episode, b.episode));
                SPECIALS_CACHE.put(cacheKey, list);
                final List<EpisodeMetadata> res = list;
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onSuccess(res);
                });
            } catch (final Exception e) {
                Log.w(TAG, "fetchSpecials error for " + imdbId, e);
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onError(e);
                });
            }
        });
    }

    /**
     * Fetches P2P stream options from configured aggregator endpoint.
     */
    public static void fetchStreams(final String imdbId, final int season, final int episode, final boolean isSeries, final Callback<List<TorrentStreamItem>> callback) {
        if (TextUtils.isEmpty(imdbId)) {
            if (callback != null) callback.onError(new IllegalArgumentException("Empty IMDb ID"));
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                String path;
                if (isSeries) {
                    int s = season >= 0 ? season : 1;
                    int e = episode > 0 ? episode : 1;
                    path = "series/" + imdbId + ":" + s + ":" + e + ".json";
                } else {
                    path = "movie/" + imdbId + ".json";
                }

                String urlStr = STREAM_INDEX_BASE + "/" + path;
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(25000);
                conn.setReadTimeout(25000);
                conn.setRequestProperty("User-Agent", "NaveenFlix/1.0");

                if (conn.getResponseCode() != 200) {
                    throw new Exception("P2P Aggregator HTTP " + conn.getResponseCode());
                }

                String jsonStr = readStream(conn.getInputStream());
                JSONObject root = new JSONObject(jsonStr);
                JSONArray streamsArr = root.optJSONArray("streams");

                List<TorrentStreamItem> list = new ArrayList<>();
                if (streamsArr != null) {
                    for (int i = 0; i < streamsArr.length(); i++) {
                        JSONObject sObj = streamsArr.getJSONObject(i);
                        TorrentStreamItem item = TorrentStreamItem.fromJson(sObj);
                        if (item != null && !TextUtils.isEmpty(item.infoHash)) {
                            list.add(item);
                        }
                    }
                }

                // Sort: items with higher seeds first, then by quality
                Collections.sort(list, (a, b) -> {
                    if (a.seeds != b.seeds) return Integer.compare(b.seeds, a.seeds);
                    return Long.compare(b.sizeBytes, a.sizeBytes);
                });

                final List<TorrentStreamItem> res = list;
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onSuccess(res);
                });
            } catch (final Exception e) {
                Log.w(TAG, "Stream aggregator fetch error", e);
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onError(e);
                });
            }
        });
    }

    /**
     * Measures download speed by pulling a lightweight 1.5MB sample payload.
     * Caches result for 60 seconds to avoid unnecessary bandwidth consumption.
     */
    public static void measureSpeedMbps(final Callback<Double> callback) {
        long now = System.currentTimeMillis();
        if (lastMeasuredSpeedMbps > 0 && (now - lastSpeedTestTimestamp < 60_000L)) {
            if (callback != null) callback.onSuccess(lastMeasuredSpeedMbps);
            return;
        }

        EXECUTOR.execute(() -> {
            try {
                long start = System.currentTimeMillis();
                HttpURLConnection conn = (HttpURLConnection) new URL(SPEED_TEST_URL).openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent", "NaveenFlix/1.0");

                InputStream in = conn.getInputStream();
                byte[] buf = new byte[8192];
                long totalBytes = 0;
                int read;
                while ((read = in.read(buf)) != -1) {
                    totalBytes += read;
                }
                in.close();

                long elapsedMs = System.currentTimeMillis() - start;
                if (elapsedMs < 10) elapsedMs = 10;

                double mbps = (totalBytes * 8.0) / (elapsedMs * 1000.0);
                lastMeasuredSpeedMbps = mbps;
                lastSpeedTestTimestamp = System.currentTimeMillis();

                final double res = mbps;
                MAIN_HANDLER.post(() -> {
                    if (callback != null) callback.onSuccess(res);
                });
            } catch (final Exception e) {
                MAIN_HANDLER.post(() -> {
                    // Fallback to default estimated 25 Mbps if speed test fails
                    if (callback != null) callback.onSuccess(lastMeasuredSpeedMbps > 0 ? lastMeasuredSpeedMbps : 25.0);
                });
            }
        });
    }

    public static double getLastMeasuredSpeedMbps() {
        return lastMeasuredSpeedMbps > 0 ? lastMeasuredSpeedMbps : 25.0;
    }

    private static String readStream(InputStream in) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        return sb.toString();
    }
}
