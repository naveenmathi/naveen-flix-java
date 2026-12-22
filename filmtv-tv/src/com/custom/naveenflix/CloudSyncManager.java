package com.custom.naveenflix;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Quota-friendly cloud sync coordinator between local WatchHistoryDb / prefs and cloud Postgres.
 * Syncs only when dirty (pause, seek, episode switch, exit, or 150s interval) and pulls on resume.
 */
public final class CloudSyncManager {
    private static final String TAG = "CloudSyncManager";
    private static final String SYNC_PREFS = "naveenflix_sync";
    private static final String KEY_LAST_PULL_MS = "last_pull_ms";
    private static final String KEY_DIRTY_VODS = "dirty_vods";
    private static final String KEY_DELETED_VODS = "deleted_vods";
    private static final String KEY_DIRTY_SETTINGS = "dirty_settings";

    private static CloudSyncManager instance;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private volatile long lastPushAtMs = 0L;
    private volatile long lastPullAttemptMs = 0L;

    private CloudSyncManager() {}

    public static synchronized CloudSyncManager get() {
        if (instance == null) {
            instance = new CloudSyncManager();
        }
        return instance;
    }

    public void markVodDirty(Context ctx, int vodId) {
        if (vodId <= 0) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
        Set<String> set = new HashSet<String>(sp.getStringSet(KEY_DIRTY_VODS, new HashSet<String>()));
        set.add(String.valueOf(vodId));
        Set<String> delSet = new HashSet<String>(sp.getStringSet(KEY_DELETED_VODS, new HashSet<String>()));
        delSet.remove(String.valueOf(vodId));
        sp.edit().putStringSet(KEY_DIRTY_VODS, set).putStringSet(KEY_DELETED_VODS, delSet).apply();
    }

    public void markVodDeleted(Context ctx, int vodId) {
        if (vodId <= 0) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
        Set<String> dirty = new HashSet<String>(sp.getStringSet(KEY_DIRTY_VODS, new HashSet<String>()));
        dirty.remove(String.valueOf(vodId));
        Set<String> delSet = new HashSet<String>(sp.getStringSet(KEY_DELETED_VODS, new HashSet<String>()));
        delSet.add(String.valueOf(vodId));
        sp.edit().putStringSet(KEY_DIRTY_VODS, dirty).putStringSet(KEY_DELETED_VODS, delSet).apply();
        pushIfDirtyAsync(ctx, true);
    }

    public void markSettingsDirty(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_DIRTY_SETTINGS, true).apply();
    }

    public void pushIfDirtyAsync(final Context ctx, final boolean force) {
        final Context appCtx = ctx.getApplicationContext();
        if (!BackendApiClient.get().isLoggedIn(appCtx)) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastPushAtMs < 300_000L) return;

        exec.execute(() -> pushDirtySync(appCtx));
    }

    public void pushDirtySync(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        if (!BackendApiClient.get().isLoggedIn(appCtx)) return;

        SharedPreferences sp = appCtx.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
        Set<String> dirtyVods = new HashSet<String>(sp.getStringSet(KEY_DIRTY_VODS, new HashSet<String>()));
        Set<String> deletedVods = new HashSet<String>(sp.getStringSet(KEY_DELETED_VODS, new HashSet<String>()));
        boolean dirtySettings = sp.getBoolean(KEY_DIRTY_SETTINGS, false);
        if (dirtyVods.isEmpty() && deletedVods.isEmpty() && !dirtySettings) return;

        try {
            JSONObject payload = new JSONObject();
            WatchHistoryDb db = WatchHistoryDb.get(appCtx);

            if (!deletedVods.isEmpty()) {
                JSONArray delArr = new JSONArray();
                for (String vodStr : deletedVods) {
                    try {
                        int vodId = Integer.parseInt(vodStr);
                        if (vodId > 0) delArr.put(vodId);
                    } catch (Throwable ignored) {}
                }
                if (delArr.length() > 0) payload.put("deletedVodIds", delArr);
            }

            if (!dirtyVods.isEmpty()) {
                JSONArray whArr = new JSONArray();
                JSONArray epArr = new JSONArray();
                for (String vodStr : dirtyVods) {
                    int vodId;
                    try {
                        vodId = Integer.parseInt(vodStr);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    WatchHistoryDb.WatchEntry entry = db.getLatestForVod(vodId);
                    if (entry != null) {
                        JSONObject o = new JSONObject();
                        o.put("vodId", entry.vodId);
                        o.put("title", entry.title != null ? entry.title : "");
                        o.put("pic", entry.pic != null ? entry.pic : "");
                        o.put("year", entry.year != null ? entry.year : "");
                        o.put("score", entry.score != null ? entry.score : "");
                        o.put("lang", entry.lang != null ? entry.lang : "");
                        o.put("audioType", entry.audioType);
                        o.put("epIndex", entry.epIndex);
                        o.put("epTitle", entry.epTitle != null ? entry.epTitle : "");
                        o.put("positionMs", entry.positionMs);
                        o.put("durationMs", entry.durationMs);
                        o.put("isTorrent", entry.isTorrent);
                        o.put("streamUrl", entry.isTorrent && entry.streamUrl != null ? entry.streamUrl : "");
                        o.put("torrentItemJson", entry.torrentItemJson != null ? entry.torrentItemJson : "");
                        o.put("subName", entry.subName != null ? entry.subName : "");
                        o.put("subSourceUrl", entry.subSourceUrl != null ? entry.subSourceUrl : "");
                        o.put("updatedAt", entry.updatedAt > 0 ? entry.updatedAt : System.currentTimeMillis());
                        whArr.put(o);
                    }
                    List<WatchHistoryDb.EpProgress> eps = db.getEpisodeProgressForVod(vodId);
                    for (WatchHistoryDb.EpProgress ep : eps) {
                        JSONObject eo = new JSONObject();
                        eo.put("vodId", ep.vodId);
                        eo.put("epIndex", ep.epIndex);
                        eo.put("positionMs", ep.positionMs);
                        eo.put("durationMs", ep.durationMs);
                        eo.put("updatedAt", ep.updatedAt);
                        epArr.put(eo);
                    }
                }
                if (whArr.length() > 0) payload.put("watchHistory", whArr);
                if (epArr.length() > 0) payload.put("episodeProgress", epArr);
            }

            if (dirtySettings) {
                SharedPreferences appPrefs = appCtx.getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE);
                JSONObject sObj = new JSONObject();
                sObj.put("torr_cache_limit_gb", appPrefs.getInt("torr_cache_limit_gb", 2));
                if (appPrefs.contains("bg_playback_enabled")) {
                    sObj.put("bg_playback_enabled", appPrefs.getBoolean("bg_playback_enabled", !UiHelper.isTv(appCtx)));
                }
                JSONObject settingsWrap = new JSONObject();
                settingsWrap.put("data", sObj);
                settingsWrap.put("updatedAt", System.currentTimeMillis());
                payload.put("settings", settingsWrap);
            }

            BackendApiClient.get().syncPush(appCtx, payload);
            lastPushAtMs = System.currentTimeMillis();
            sp.edit()
                    .remove(KEY_DIRTY_VODS)
                    .remove(KEY_DELETED_VODS)
                    .putBoolean(KEY_DIRTY_SETTINGS, false)
                    .apply();
        } catch (Throwable t) {
            Log.w(TAG, "Cloud sync push deferred: " + t.getMessage());
        }
    }

    public interface SyncCallback {
        void onComplete(boolean updated);
    }

    public void pullAndMergeAsync(final Context ctx, final SyncCallback callback) {
        final Context appCtx = ctx.getApplicationContext();
        if (!BackendApiClient.get().isLoggedIn(appCtx)) {
            if (callback != null) callback.onComplete(false);
            return;
        }
        SharedPreferences preSp = appCtx.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
        long preSince = preSp.getLong(KEY_LAST_PULL_MS, 0L);
        long now = System.currentTimeMillis();
        if (preSince > 0L && now - lastPullAttemptMs < 300_000L) {
            if (callback != null) callback.onComplete(false);
            return;
        }
        lastPullAttemptMs = now;
        exec.execute(() -> {
            boolean updated = false;
            try {
                // Flush any pending local changes first so newer local progress isn't lost
                pushDirtySync(appCtx);

                SharedPreferences sp = appCtx.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE);
                long since = sp.getLong(KEY_LAST_PULL_MS, 0L);
                JSONObject res = BackendApiClient.get().syncPull(appCtx, since);
                long serverTime = res.optLong("serverTimeMs", System.currentTimeMillis());

                JSONArray whArr = res.optJSONArray("watchHistory");
                JSONArray epArr = res.optJSONArray("episodeProgress");
                if ((whArr != null && whArr.length() > 0) || (epArr != null && epArr.length() > 0)) {
                    WatchHistoryDb.get(appCtx).mergeFromCloud(whArr, epArr);
                    updated = true;
                }

                JSONObject settingsObj = res.optJSONObject("settings");
                if (settingsObj != null) {
                    JSONObject data = settingsObj.optJSONObject("data");
                    if (data != null) {
                        SharedPreferences.Editor ed = appCtx.getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE).edit();
                        if (data.has("torr_cache_limit_gb")) {
                            ed.putInt("torr_cache_limit_gb", data.optInt("torr_cache_limit_gb", 2));
                        }
                        if (data.has("bg_playback_enabled")) {
                            boolean bg = data.optBoolean("bg_playback_enabled", !UiHelper.isTv(appCtx));
                            ed.putBoolean("bg_playback_enabled", bg);
                            ed.putBoolean("bg_play_enabled", bg);
                        }
                        ed.apply();
                        updated = true;
                    }
                }

                sp.edit().putLong(KEY_LAST_PULL_MS, Math.max(since, serverTime)).apply();
            } catch (Throwable t) {
                Log.w(TAG, "Cloud sync pull skipped: " + t.getMessage());
            }
            if (callback != null) {
                callback.onComplete(updated);
            }
        });
    }

    public void resetSyncCursor(Context ctx) {
        lastPullAttemptMs = 0L;
        ctx.getApplicationContext().getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
                .edit().putLong(KEY_LAST_PULL_MS, 0L).apply();
    }
}
