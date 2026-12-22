package com.custom.naveenflix;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONObject;

/**
 * Authenticated HTTP client communicating exclusively with the cloud backend API.
 * Manages JWT access/refresh tokens, Google OAuth ticket exchange, TV QR pairing,
 * catalog queries, cloud sync, and server-side CDN stream signing.
 */
public final class BackendApiClient {
    private static final String PREFS = "naveenflix_auth";
    private static final String KEY_ACCESS = "access_token";
    private static final String KEY_REFRESH = "refresh_token";
    private static final String KEY_USER_ID = "user_id";
    private static final String KEY_EMAIL = "user_email";
    private static final String KEY_NAME = "user_name";
    private static final String KEY_AVATAR = "user_avatar";
    private static final String KEY_STATUS = "user_status";

    public static class AuthUser {
        public String id = "";
        public String email = "";
        public String name = "";
        public String avatarUrl = "";
        public String status = "pending";
    }

    public static class TvPairResult {
        public String code = "";
        public String shortUrl = "";
        public String verifyUrl = "";
        public String qrPngBase64 = "";
        public int expiresInSec = 300;
    }

    public static class SignedStreamResult {
        public String streamType = "mp4";
        public String signedUrl = "";
        public String backupSignedUrl = "";
        public String playlistText = "";
        public final Map<String, String> headers = new HashMap<String, String>();
        public long expiresAt = 0L;
    }

    private static BackendApiClient instance;
    private final Object refreshLock = new Object();
    private volatile long lastStatusCheckMs = 0L;

    private BackendApiClient() {}

    public static synchronized BackendApiClient get() {
        if (instance == null) {
            instance = new BackendApiClient();
        }
        return instance;
    }

    private SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean isLoggedIn(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        return !TextUtils.isEmpty(sp.getString(KEY_ACCESS, ""))
                && !TextUtils.isEmpty(sp.getString(KEY_REFRESH, ""));
    }

    public boolean isApproved(Context ctx) {
        return isLoggedIn(ctx) && "approved".equalsIgnoreCase(prefs(ctx).getString(KEY_STATUS, "pending"));
    }

    public String getUserStatus(Context ctx) {
        return prefs(ctx).getString(KEY_STATUS, "pending");
    }

    public AuthUser getCurrentUser(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        AuthUser u = new AuthUser();
        u.id = sp.getString(KEY_USER_ID, "");
        u.email = sp.getString(KEY_EMAIL, "");
        u.name = sp.getString(KEY_NAME, "");
        u.avatarUrl = sp.getString(KEY_AVATAR, "");
        u.status = sp.getString(KEY_STATUS, "pending");
        return u;
    }

    public void saveSession(Context ctx, JSONObject obj) {
        String access = obj.optString("accessToken", "");
        String refresh = obj.optString("refreshToken", "");
        JSONObject u = obj.optJSONObject("user");
        SharedPreferences sp = prefs(ctx);
        String prevUserId = sp.getString(KEY_USER_ID, "");
        String newUserId = u != null ? u.optString("id", "") : "";
        if (!TextUtils.isEmpty(prevUserId) && !TextUtils.isEmpty(newUserId) && !prevUserId.equals(newUserId)) {
            WatchHistoryDb.get(ctx).clearAll();
            CloudSyncManager.get().resetSyncCursor(ctx);
        }
        SharedPreferences.Editor ed = sp.edit();
        if (!TextUtils.isEmpty(access)) {
            ed.putString(KEY_ACCESS, access);
            lastStatusCheckMs = System.currentTimeMillis();
        }
        if (!TextUtils.isEmpty(refresh)) ed.putString(KEY_REFRESH, refresh);
        if (u != null) {
            ed.putString(KEY_USER_ID, newUserId);
            ed.putString(KEY_EMAIL, u.optString("email", ""));
            ed.putString(KEY_NAME, u.optString("name", ""));
            ed.putString(KEY_AVATAR, u.optString("avatarUrl", ""));
            String st = u.optString("status", "");
            if (!TextUtils.isEmpty(st)) ed.putString(KEY_STATUS, st);
            String lang = u.optString("preferredLanguage", "");
            if (!TextUtils.isEmpty(lang)) ed.putString("preferred_language", lang);
        }
        ed.apply();
    }

    public String getPreferredLanguage(Context ctx) {
        return prefs(ctx).getString("preferred_language", "ta");
    }

    public String setPreferredLanguage(Context ctx, String langCode) throws Exception {
        JSONObject body = new JSONObject();
        body.put("language", langCode);
        JSONObject res = requestJson(ctx, "POST", "/api/user/language", body, true);
        String saved = res.optString("language", langCode);
        prefs(ctx).edit().putString("preferred_language", saved).apply();
        return saved;
    }

    public String fetchAndUpdateUserStatus(Context ctx) throws Exception {
        JSONObject res = requestJson(ctx, "GET", "/api/auth/me?lite=1", null, true);
        saveSession(ctx, res);
        lastStatusCheckMs = System.currentTimeMillis();
        return getUserStatus(ctx);
    }

    public void verifyApprovalAsync(final Activity act, final Runnable beforeRedirect) {
        if (act == null || act.isFinishing()) return;
        long now = System.currentTimeMillis();
        if (now - lastStatusCheckMs < 30_000L) return;
        lastStatusCheckMs = now;
        new Thread(() -> {
            try {
                fetchAndUpdateUserStatus(act);
            } catch (AuthExpiredException e) {
                clearSession(act);
            } catch (Throwable ignored) {
                return;
            }
            if (!isApproved(act)) {
                act.runOnUiThread(() -> {
                    if (act.isFinishing()) return;
                    if (beforeRedirect != null) {
                        try { beforeRedirect.run(); } catch (Throwable ignored) {}
                    }
                    Intent i = new Intent(act, AuthActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    act.startActivity(i);
                    act.finish();
                });
            }
        }).start();
    }

    public void clearSession(Context ctx) {
        prefs(ctx).edit().clear().apply();
        CloudSyncManager.get().resetSyncCursor(ctx);
        WatchHistoryDb.get(ctx).clearAll();
    }

    public String getGoogleLoginStartUrl(Context ctx) {
        String base = AppConfigManager.get().getApiBaseUrl(ctx);
        String devId = FilmApp.get().getDevId();
        String devName = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        int appVer = AppConfigManager.getCurrentVersionCode(ctx);
        try {
            return base + "/api/auth/google/start?platform=phone"
                    + "&deviceId=" + URLEncoder.encode(devId, "UTF-8")
                    + "&deviceName=" + URLEncoder.encode(devName, "UTF-8")
                    + "&appVersion=" + appVer;
        } catch (Exception e) {
            return base + "/api/auth/google/start?platform=phone";
        }
    }

    public void exchangeGoogleTicket(Context ctx, String ticket) throws Exception {
        JSONObject body = new JSONObject();
        body.put("ticket", ticket);
        body.put("deviceId", FilmApp.get().getDevId());
        body.put("deviceName", (Build.MANUFACTURER + " " + Build.MODEL).trim());
        body.put("platform", UiHelper.isTv(ctx) ? "tv" : "phone");
        body.put("appVersion", AppConfigManager.getCurrentVersionCode(ctx));

        JSONObject res = requestJson(ctx, "POST", "/api/auth/google/exchange", body, false);
        saveSession(ctx, res);
    }

    public TvPairResult requestTvPairCode(Context ctx) throws Exception {
        JSONObject body = new JSONObject();
        body.put("deviceId", FilmApp.get().getDevId());
        body.put("deviceName", (Build.MANUFACTURER + " " + Build.MODEL).trim());
        body.put("appVersion", AppConfigManager.getCurrentVersionCode(ctx));

        JSONObject res = requestJson(ctx, "POST", "/api/auth/tv/code", body, false);
        TvPairResult out = new TvPairResult();
        out.code = res.optString("code", "");
        out.shortUrl = res.optString("shortUrl", "");
        out.verifyUrl = res.optString("verifyUrl", "");
        out.qrPngBase64 = res.optString("qrPngBase64", "");
        out.expiresInSec = res.optInt("expiresInSec", 300);
        return out;
    }

    public String pollTvPairCode(Context ctx, String code) throws Exception {
        JSONObject res = requestJson(ctx, "GET", "/api/auth/tv/poll?code=" + URLEncoder.encode(code, "UTF-8"), null, false);
        String status = res.optString("status", "pending");
        if ("authorized".equals(status)) {
            saveSession(ctx, res);
        }
        return status;
    }

    public JSONObject fetchProfileAndDevices(Context ctx) throws Exception {
        return requestJson(ctx, "GET", "/api/auth/me", null, true);
    }

    public void logout(Context ctx, boolean allDevices) {
        try {
            if (allDevices) {
                requestJson(ctx, "POST", "/api/auth/logout-all", new JSONObject(), true);
            } else {
                JSONObject body = new JSONObject();
                body.put("refreshToken", prefs(ctx).getString(KEY_REFRESH, ""));
                requestJson(ctx, "POST", "/api/auth/logout", body, false);
            }
        } catch (Throwable ignored) {}
        clearSession(ctx);
    }

    public JSONObject getChannels(Context ctx) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/channels", null, true);
    }

    public JSONObject getTamilTrending(Context ctx) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/tamil-trending", null, true);
    }

    public JSONObject getTitleImages(Context ctx, String title, String year) throws Exception {
        return getTitleImages(ctx, title, year, "", 0);
    }

    public JSONObject getTitleImages(Context ctx, String title, String year, String mediaType, int tmdbId) throws Exception {
        String q = "?title=" + URLEncoder.encode(title != null ? title : "", "UTF-8")
                + "&year=" + URLEncoder.encode(year != null ? year : "", "UTF-8")
                + (!TextUtils.isEmpty(mediaType) ? ("&mediaType=" + URLEncoder.encode(mediaType, "UTF-8")) : "")
                + (tmdbId > 0 ? ("&tmdbId=" + tmdbId) : "");
        return requestJson(ctx, "GET", "/api/catalog/title-images" + q, null, true);
    }

    public void saveTrailerKey(Context ctx, String title, String year, String mediaType, int tmdbId, String trailerKey) {
        if (ctx == null || TextUtils.isEmpty(title) || TextUtils.isEmpty(trailerKey)) return;
        try {
            JSONObject body = new JSONObject();
            body.put("title", title);
            if (!TextUtils.isEmpty(year)) body.put("year", year);
            if (!TextUtils.isEmpty(mediaType)) body.put("mediaType", mediaType);
            if (tmdbId > 0) body.put("tmdbId", tmdbId);
            body.put("trailerKey", trailerKey);
            requestJson(ctx, "POST", "/api/catalog/title-images", body, true);
        } catch (Throwable ignored) {}
    }

    private final java.util.concurrent.ConcurrentHashMap<String, String> ytTrailerMemCache = new java.util.concurrent.ConcurrentHashMap<>();

    public String resolveYouTubeTrailerFallback(Context ctx, String title, String year, String mediaType, int tmdbId) {
        if (ctx == null || TextUtils.isEmpty(title)) return "";
        String cleanTitle = title
                .replaceAll("(?i)\\s*[-:]\\s*season\\s+\\d+.*$", "")
                .replaceAll("(?i)\\s+season\\s+\\d+.*$", "")
                .replaceAll("(?i)\\s+s\\d{1,2}(?:\\s+e\\d{1,3})?$", "")
                .replaceAll("\\s*\\(\\d{4}\\)\\s*$", "")
                .trim();
        if (TextUtils.isEmpty(cleanTitle)) cleanTitle = title.trim();
        String y = year != null ? year.trim() : "";
        String cacheKey = cleanTitle.toLowerCase(java.util.Locale.US) + ":" + y;
        String memCached = ytTrailerMemCache.get(cacheKey);
        if (memCached != null) {
            return memCached;
        }
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences("yt_trailer_cache", Context.MODE_PRIVATE);
        String cachedVal = sp.getString(cacheKey, null);
        if (cachedVal != null) {
            long ts = sp.getLong(cacheKey + ":ts", 0L);
            if (System.currentTimeMillis() - ts < 86400_000L) {
                ytTrailerMemCache.put(cacheKey, cachedVal);
                return cachedVal;
            }
        }
        String query = !TextUtils.isEmpty(y) ? (cleanTitle + " " + y + " official trailer") : (cleanTitle + " official trailer");
        String found = searchYouTubeHtmlEmbeddable(query);
        if (TextUtils.isEmpty(found) && !TextUtils.isEmpty(y)) {
            found = searchYouTubeHtmlEmbeddable(cleanTitle + " trailer");
        }
        android.util.Log.i("NaveenFlix", "YT_FALLBACK query=" + query + " found=" + found);
        ytTrailerMemCache.put(cacheKey, found);
        sp.edit().putString(cacheKey, found).putLong(cacheKey + ":ts", System.currentTimeMillis()).apply();
        if (!TextUtils.isEmpty(found)) {
            final String keyToSave = found;
            new Thread(() -> saveTrailerKey(ctx.getApplicationContext(), title, y, mediaType, tmdbId, keyToSave)).start();
        }
        return found;
    }

    private String searchYouTubeHtmlEmbeddable(String query) {
        try {
            String url = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            Ipv4SslSocketFactory.apply(conn);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/125.0.0.0 Safari/537.36");
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            if (conn.getResponseCode() != 200) return "";
            java.util.List<String> candidates = new java.util.ArrayList<>();
            java.util.regex.Pattern vidPat = java.util.regex.Pattern.compile("\"videoId\":\"([a-zA-Z0-9_-]{11})\"");
            int totalBytes = 0;
            final int maxBytes = 900 * 1024;
            String tail = "";
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                StringBuilder chunkBuf = new StringBuilder();
                int n;
                while ((n = is.read(buf)) != -1 && totalBytes < maxBytes) {
                    totalBytes += n;
                    chunkBuf.append(new String(buf, 0, n, "UTF-8"));
                    if (chunkBuf.length() >= 65536) {
                        String text = tail + chunkBuf.toString();
                        java.util.regex.Matcher m = vidPat.matcher(text);
                        while (m.find()) {
                            String vid = m.group(1);
                            if (!candidates.contains(vid)) candidates.add(vid);
                            if (candidates.size() >= 6) break;
                        }
                        if (candidates.size() >= 6) break;
                        tail = text.length() > 64 ? text.substring(text.length() - 64) : text;
                        chunkBuf.setLength(0);
                    }
                }
                if (candidates.size() < 6 && chunkBuf.length() > 0) {
                    java.util.regex.Matcher m = vidPat.matcher(tail + chunkBuf.toString());
                    while (m.find()) {
                        String vid = m.group(1);
                        if (!candidates.contains(vid)) candidates.add(vid);
                        if (candidates.size() >= 6) break;
                    }
                }
            }
            for (int i = 0; i < Math.min(5, candidates.size()); i++) {
                String k = candidates.get(i);
                if (isEmbeddableYouTube(k)) return k;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private boolean isEmbeddableYouTube(String key) {
        try {
            String oembed = "https://www.youtube.com/oembed?url="
                    + URLEncoder.encode("https://www.youtube.com/watch?v=" + key, "UTF-8")
                    + "&format=json";
            HttpURLConnection conn = (HttpURLConnection) new URL(oembed).openConnection();
            Ipv4SslSocketFactory.apply(conn);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            return conn.getResponseCode() == 200;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public JSONObject getChannelSections(Context ctx, int channelId, int page) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/channel?id=" + channelId + "&page=" + page, null, true);
    }

    public JSONObject getTopicVideos(Context ctx, int topicId, int page) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/topic?id=" + topicId + "&page=" + page, null, true);
    }

    public JSONObject getHotSearch(Context ctx) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/hot", null, true);
    }

    public JSONObject search(Context ctx, String keyword, int page) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/search?kw=" + URLEncoder.encode(keyword, "UTF-8") + "&page=" + page, null, true);
    }

    public JSONObject getVodDetail(Context ctx, int vodId, int audioType) throws Exception {
        return requestJson(ctx, "GET", "/api/catalog/vod?id=" + vodId + "&audioType=" + audioType, null, true);
    }

    public SignedStreamResult signStream(Context ctx, int vodId, int audioType, int epIndex, boolean useBackup) throws Exception {
        JSONObject body = new JSONObject();
        body.put("vodId", vodId);
        body.put("audioType", audioType);
        body.put("epIndex", epIndex);
        body.put("useBackup", useBackup);

        JSONObject res = requestJson(ctx, "POST", "/api/stream/sign", body, true);
        SignedStreamResult out = new SignedStreamResult();
        out.streamType = res.optString("streamType", "mp4");
        out.signedUrl = res.optString("signedUrl", "");
        out.backupSignedUrl = res.optString("backupSignedUrl", "");
        out.playlistText = res.optString("playlistText", "");
        out.expiresAt = res.optLong("expiresAt", 0L);
        JSONObject hdr = res.optJSONObject("headers");
        if (hdr != null) {
            Iterator<String> keys = hdr.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                out.headers.put(k, hdr.optString(k, ""));
            }
        }
        return out;
    }

    public JSONObject syncPull(Context ctx, long sinceMs) throws Exception {
        return requestJson(ctx, "GET", "/api/sync/pull?since=" + Math.max(0L, sinceMs), null, true);
    }

    public JSONObject syncPush(Context ctx, JSONObject payload) throws Exception {
        return requestJson(ctx, "POST", "/api/sync/push", payload, true);
    }

    public JSONObject postTelemetry(Context ctx, org.json.JSONArray reports) throws Exception {
        JSONObject body = new JSONObject();
        body.put("reports", reports);
        return requestJson(ctx, "POST", "/api/telemetry/report", body, true);
    }

    private JSONObject requestJson(Context ctx, String method, String path, JSONObject body, boolean withAuth) throws Exception {
        String base = AppConfigManager.get().getApiBaseUrl(ctx);
        boolean canRetry = "GET".equalsIgnoreCase(method) || "/api/stream/sign".equals(path);
        int maxAttempts = canRetry ? 3 : 1;
        Exception lastErr = null;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            try {
                return executeOnce(ctx, base + path, method, body, withAuth);
            } catch (AuthExpiredException e) {
                if (withAuth && refreshTokenSync(ctx)) {
                    return executeOnce(ctx, base + path, method, body, true);
                }
                clearSession(ctx);
                throw e;
            } catch (AccessRevokedException e) {
                throw e;
            } catch (IOException e) {
                lastErr = e;
                if (attempt + 1 < maxAttempts) {
                    try { Thread.sleep(attempt == 0 ? 300L : 800L); } catch (InterruptedException ignored) {}
                    continue;
                }
                throw e;
            }
        }
        throw lastErr != null ? lastErr : new IOException("Request failed");
    }

    private boolean refreshTokenSync(Context ctx) {
        synchronized (refreshLock) {
            String refresh = prefs(ctx).getString(KEY_REFRESH, "");
            if (TextUtils.isEmpty(refresh)) return false;
            try {
                JSONObject body = new JSONObject();
                body.put("refreshToken", refresh);
                body.put("deviceId", FilmApp.get().getDevId());
                String base = AppConfigManager.get().getApiBaseUrl(ctx);
                JSONObject res = executeOnce(ctx, base + "/api/auth/refresh", "POST", body, false);
                saveSession(ctx, res);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    public static class AuthExpiredException extends IOException {
        public AuthExpiredException(String msg) { super(msg); }
    }

    public static class AccessRevokedException extends IOException {
        public AccessRevokedException(String msg) { super(msg); }
    }

    private JSONObject executeOnce(Context ctx, String fullUrl, String method, JSONObject body, boolean withAuth) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(fullUrl).openConnection();
        Ipv4SslSocketFactory.apply(conn);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("Accept", "application/json");
        if (withAuth) {
            String tok = prefs(ctx).getString(KEY_ACCESS, "");
            if (TextUtils.isEmpty(tok)) {
                throw new AuthExpiredException("Not signed in");
            }
            conn.setRequestProperty("Authorization", "Bearer " + tok);
        }
        if (body != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.toString().getBytes("UTF-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }

        int code = conn.getResponseCode();
        InputStream is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
        String raw = "";
        if (is != null) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            raw = new String(bos.toByteArray(), "UTF-8").trim();
        }
        if (code == 401) {
            throw new AuthExpiredException("Session expired (HTTP 401)");
        }
        JSONObject json = raw.startsWith("{") ? new JSONObject(raw) : new JSONObject();
        if (code == 403) {
            String errCode = json.optString("code", "");
            if ("ACCOUNT_REJECTED".equals(errCode) || "ACCOUNT_PENDING_APPROVAL".equals(errCode)) {
                String newStatus = "ACCOUNT_REJECTED".equals(errCode) ? "rejected" : "pending";
                prefs(ctx).edit().putString(KEY_STATUS, newStatus).apply();
                throw new AccessRevokedException(json.optString("error", "Access denied"));
            }
        }
        if (code >= 400) {
            String msg = json.optString("error", "HTTP " + code);
            throw new IOException(msg);
        }
        return json;
    }
}
