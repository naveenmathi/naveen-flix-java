package com.custom.naveenflix;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local SQLite store for watched movies/episodes, per-episode resume positions, and recent dashboard history.
 */
public final class WatchHistoryDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "naveenflix_history.db";
    private static final int DB_VERSION = 1;
    private static WatchHistoryDb instance;

    public static class WatchEntry {
        public int vodId;
        public String title;
        public String pic;
        public String year;
        public String score;
        public String lang;
        public int audioType;
        public int epIndex;
        public String epTitle;
        public long positionMs;
        public long durationMs;
        public long updatedAt;
        public boolean isTorrent = false;
        public String streamUrl = "";
        public String torrentItemJson = "";
        public String subPath = "";
        public String subName = "";
        public String subSourceUrl = "";
    }

    public static class EpProgress {
        public int vodId;
        public int epIndex;
        public long positionMs;
        public long durationMs;
        public long updatedAt;
    }

    public static synchronized WatchHistoryDb get(Context ctx) {
        if (instance == null) {
            instance = new WatchHistoryDb(ctx.getApplicationContext());
        }
        return instance;
    }

    private WatchHistoryDb(Context ctx) {
        super(ctx, DB_NAME, null, 3);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS watch_history ("
                + "vod_id INTEGER PRIMARY KEY,"
                + "title TEXT,"
                + "pic TEXT,"
                + "year TEXT,"
                + "score TEXT,"
                + "lang TEXT,"
                + "audio_type INTEGER DEFAULT 0,"
                + "ep_index INTEGER DEFAULT 0,"
                + "ep_title TEXT,"
                + "position_ms INTEGER DEFAULT 0,"
                + "duration_ms INTEGER DEFAULT 0,"
                + "updated_at INTEGER DEFAULT 0,"
                + "is_torrent INTEGER DEFAULT 0,"
                + "stream_url TEXT,"
                + "torrent_item_json TEXT,"
                + "sub_path TEXT,"
                + "sub_name TEXT,"
                + "sub_source_url TEXT"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS episode_progress ("
                + "vod_id INTEGER NOT NULL,"
                + "ep_index INTEGER NOT NULL,"
                + "position_ms INTEGER DEFAULT 0,"
                + "duration_ms INTEGER DEFAULT 0,"
                + "updated_at INTEGER DEFAULT 0,"
                + "PRIMARY KEY (vod_id, ep_index)"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN is_torrent INTEGER DEFAULT 0"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN stream_url TEXT"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN torrent_item_json TEXT"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN sub_path TEXT"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN sub_name TEXT"); } catch (Throwable ignored) {}
        try { db.execSQL("ALTER TABLE watch_history ADD COLUMN sub_source_url TEXT"); } catch (Throwable ignored) {}
    }

    public synchronized void clearAll() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("watch_history", null, null);
            db.delete("episode_progress", null, null);
        } catch (Throwable ignored) {}
    }

    public synchronized void saveProgress(
            int vodId,
            String title,
            String pic,
            String year,
            String score,
            String lang,
            int audioType,
            int epIndex,
            String epTitle,
            long positionMs,
            long durationMs) {
        saveProgress(vodId, title, pic, year, score, lang, audioType, epIndex, epTitle, positionMs, durationMs, false, "", "", "", "");
    }

    public synchronized void saveProgress(
            int vodId,
            String title,
            String pic,
            String year,
            String score,
            String lang,
            int audioType,
            int epIndex,
            String epTitle,
            long positionMs,
            long durationMs,
            boolean isTorrent,
            String streamUrl,
            String torrentItemJson,
            String subPath,
            String subName) {
        if (vodId <= 0) return;
        long now = System.currentTimeMillis();
        long clampedPos = Math.max(0L, positionMs);
        long clampedDur = Math.max(0L, durationMs);
        SQLiteDatabase db = getWritableDatabase();

        ContentValues epCv = new ContentValues();
        epCv.put("vod_id", vodId);
        epCv.put("ep_index", epIndex);
        epCv.put("position_ms", clampedPos);
        epCv.put("duration_ms", clampedDur);
        epCv.put("updated_at", now);
        db.insertWithOnConflict("episode_progress", null, epCv, SQLiteDatabase.CONFLICT_REPLACE);

        ContentValues cv = new ContentValues();
        cv.put("vod_id", vodId);
        cv.put("title", title != null ? title : "");
        cv.put("pic", pic != null ? pic : "");
        cv.put("year", year != null ? year : "");
        cv.put("score", score != null ? score : "");
        cv.put("lang", lang != null ? lang : "");
        cv.put("audio_type", audioType);
        cv.put("ep_index", epIndex);
        cv.put("ep_title", epTitle != null ? epTitle : "");
        cv.put("position_ms", clampedPos);
        cv.put("duration_ms", clampedDur);
        cv.put("updated_at", now);
        cv.put("is_torrent", isTorrent ? 1 : 0);
        cv.put("stream_url", streamUrl != null ? streamUrl : "");
        cv.put("torrent_item_json", torrentItemJson != null ? torrentItemJson : "");
        if (!TextUtils.isEmpty(subPath)) {
            cv.put("sub_path", subPath);
            cv.put("sub_name", subName != null ? subName : "");
        }
        db.insertWithOnConflict("watch_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        pruneToCaps(db);
    }

    private void pruneToCaps(SQLiteDatabase db) {
        try {
            db.execSQL("DELETE FROM watch_history WHERE vod_id NOT IN (SELECT vod_id FROM watch_history ORDER BY updated_at DESC LIMIT 100)");
            db.execSQL("DELETE FROM episode_progress WHERE vod_id NOT IN (SELECT vod_id FROM watch_history)");
            db.execSQL("DELETE FROM episode_progress WHERE (vod_id || ':' || ep_index) NOT IN (SELECT vod_id || ':' || ep_index FROM episode_progress ORDER BY updated_at DESC LIMIT 500)");
        } catch (Throwable ignored) {}
    }

    public synchronized void deleteVodHistory(int vodId) {
        if (vodId <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        String[] args = new String[]{String.valueOf(vodId)};
        db.delete("watch_history", "vod_id=?", args);
        db.delete("episode_progress", "vod_id=?", args);
    }

    public synchronized void updateSubtitleSource(int vodId, String subName, String subSourceUrl) {
        if (vodId <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("sub_name", subName != null ? subName : "");
        cv.put("sub_source_url", subSourceUrl != null ? subSourceUrl : "");
        cv.put("updated_at", System.currentTimeMillis());
        db.update("watch_history", cv, "vod_id=?", new String[]{String.valueOf(vodId)});
    }

    public synchronized List<EpProgress> getEpisodeProgressForVod(int vodId) {
        List<EpProgress> list = new ArrayList<EpProgress>();
        if (vodId <= 0) return list;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT vod_id, ep_index, position_ms, duration_ms, updated_at FROM episode_progress WHERE vod_id=?",
                new String[]{String.valueOf(vodId)})) {
            while (c.moveToNext()) {
                EpProgress p = new EpProgress();
                p.vodId = c.getInt(0);
                p.epIndex = c.getInt(1);
                p.positionMs = c.getLong(2);
                p.durationMs = c.getLong(3);
                p.updatedAt = c.getLong(4);
                list.add(p);
            }
        }
        return list;
    }

    public synchronized void mergeFromCloud(org.json.JSONArray whArr, org.json.JSONArray epArr) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (whArr != null) {
                for (int i = 0; i < whArr.length(); i++) {
                    org.json.JSONObject o = whArr.optJSONObject(i);
                    if (o == null) continue;
                    int vodId = o.optInt("vodId", 0);
                    if (vodId <= 0) continue;
                    long cloudUpd = o.optLong("updatedAt", 0L);

                    long localUpd = 0L;
                    try (Cursor c = db.rawQuery("SELECT updated_at FROM watch_history WHERE vod_id=? LIMIT 1",
                            new String[]{String.valueOf(vodId)})) {
                        if (c.moveToFirst()) localUpd = c.getLong(0);
                    }
                    if (cloudUpd < localUpd) continue;

                    ContentValues cv = new ContentValues();
                    cv.put("vod_id", vodId);
                    cv.put("title", o.optString("title", ""));
                    cv.put("pic", o.optString("pic", ""));
                    cv.put("year", o.optString("year", ""));
                    cv.put("score", o.optString("score", ""));
                    cv.put("lang", o.optString("lang", ""));
                    cv.put("audio_type", o.optInt("audioType", 0));
                    cv.put("ep_index", o.optInt("epIndex", 0));
                    cv.put("ep_title", o.optString("epTitle", ""));
                    cv.put("position_ms", Math.max(0L, o.optLong("positionMs", 0L)));
                    cv.put("duration_ms", Math.max(0L, o.optLong("durationMs", 0L)));
                    cv.put("is_torrent", o.optBoolean("isTorrent", false) ? 1 : 0);
                    cv.put("stream_url", o.optString("streamUrl", ""));
                    cv.put("torrent_item_json", o.optString("torrentItemJson", ""));
                    cv.put("sub_name", o.optString("subName", ""));
                    cv.put("sub_source_url", o.optString("subSourceUrl", ""));
                    cv.put("updated_at", cloudUpd);
                    db.insertWithOnConflict("watch_history", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            if (epArr != null) {
                for (int i = 0; i < epArr.length(); i++) {
                    org.json.JSONObject o = epArr.optJSONObject(i);
                    if (o == null) continue;
                    int vodId = o.optInt("vodId", 0);
                    int epIdx = o.optInt("epIndex", -1);
                    if (vodId <= 0 || epIdx < 0) continue;
                    long cloudUpd = o.optLong("updatedAt", 0L);

                    long localUpd = 0L;
                    try (Cursor c = db.rawQuery("SELECT updated_at FROM episode_progress WHERE vod_id=? AND ep_index=? LIMIT 1",
                            new String[]{String.valueOf(vodId), String.valueOf(epIdx)})) {
                        if (c.moveToFirst()) localUpd = c.getLong(0);
                    }
                    if (cloudUpd < localUpd) continue;

                    ContentValues cv = new ContentValues();
                    cv.put("vod_id", vodId);
                    cv.put("ep_index", epIdx);
                    cv.put("position_ms", Math.max(0L, o.optLong("positionMs", 0L)));
                    cv.put("duration_ms", Math.max(0L, o.optLong("durationMs", 0L)));
                    cv.put("updated_at", cloudUpd);
                    db.insertWithOnConflict("episode_progress", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            pruneToCaps(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized WatchEntry getLatestForVod(int vodId) {
        if (vodId <= 0) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT * FROM watch_history WHERE vod_id=? LIMIT 1",
                new String[]{String.valueOf(vodId)})) {
            if (c.moveToFirst()) {
                return readEntry(c);
            }
        }
        return null;
    }

    public synchronized WatchEntry getLatestForVod(int vodId, int epIndex) {
        if (vodId <= 0) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT * FROM watch_history WHERE vod_id=? AND ep_index=? LIMIT 1",
                new String[]{String.valueOf(vodId), String.valueOf(epIndex)})) {
            if (c.moveToFirst()) {
                return readEntry(c);
            }
        }
        return getLatestForVod(vodId);
    }

    public synchronized long getEpisodePosition(int vodId, int epIndex) {
        if (vodId <= 0) return 0L;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT position_ms, duration_ms FROM episode_progress WHERE vod_id=? AND ep_index=? LIMIT 1",
                new String[]{String.valueOf(vodId), String.valueOf(epIndex)})) {
            if (c.moveToFirst()) {
                long pos = c.getLong(0);
                long dur = c.getLong(1);
                if (dur > 0 && pos >= dur - 10000L) {
                    return 0L;
                }
                return pos >= 3000L ? pos : 0L;
            }
        }
        return 0L;
    }

    public synchronized List<WatchEntry> getRecentHistory(int limit) {
        List<WatchEntry> out = new ArrayList<WatchEntry>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT * FROM watch_history ORDER BY updated_at DESC LIMIT ?",
                new String[]{String.valueOf(Math.max(1, limit))})) {
            while (c.moveToNext()) {
                out.add(readEntry(c));
            }
        }
        return out;
    }

    public synchronized List<FilmApi.VodItem> getRecentHistoryAsVodItems(int limit) {
        List<WatchEntry> entries = getRecentHistory(limit);
        List<FilmApi.VodItem> items = new ArrayList<FilmApi.VodItem>(entries.size());
        for (WatchEntry e : entries) {
            String sub;
            String posText = e.positionMs >= 3000L ? formatDuration(e.positionMs) : "Watched";
            if (!TextUtils.isEmpty(e.epTitle)) {
                sub = "Ep " + e.epTitle + " \u00b7 " + posText;
            } else if (e.durationMs > 0 && e.positionMs >= 3000L) {
                sub = posText + " / " + formatDuration(e.durationMs);
            } else {
                sub = posText;
            }
            items.add(FilmApi.VodItem.history(
                    e.vodId, e.title, e.pic, e.year, e.score, e.lang, sub, e.positionMs, e.durationMs));
        }
        return items;
    }

    public static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private static WatchEntry readEntry(Cursor c) {
        WatchEntry e = new WatchEntry();
        int idxVodId = c.getColumnIndex("vod_id");
        int idxTitle = c.getColumnIndex("title");
        int idxPic = c.getColumnIndex("pic");
        int idxYear = c.getColumnIndex("year");
        int idxScore = c.getColumnIndex("score");
        int idxLang = c.getColumnIndex("lang");
        int idxAudioType = c.getColumnIndex("audio_type");
        int idxEpIndex = c.getColumnIndex("ep_index");
        int idxEpTitle = c.getColumnIndex("ep_title");
        int idxPos = c.getColumnIndex("position_ms");
        int idxDur = c.getColumnIndex("duration_ms");
        int idxUpd = c.getColumnIndex("updated_at");
        int idxTorr = c.getColumnIndex("is_torrent");
        int idxStreamUrl = c.getColumnIndex("stream_url");
        int idxTorrJson = c.getColumnIndex("torrent_item_json");
        int idxSubPath = c.getColumnIndex("sub_path");
        int idxSubName = c.getColumnIndex("sub_name");
        int idxSubSource = c.getColumnIndex("sub_source_url");

        if (idxVodId >= 0) e.vodId = c.getInt(idxVodId);
        if (idxTitle >= 0) e.title = c.getString(idxTitle);
        if (idxPic >= 0) e.pic = c.getString(idxPic);
        if (idxYear >= 0) e.year = c.getString(idxYear);
        if (idxScore >= 0) e.score = c.getString(idxScore);
        if (idxLang >= 0) e.lang = c.getString(idxLang);
        if (idxAudioType >= 0) e.audioType = c.getInt(idxAudioType);
        if (idxEpIndex >= 0) e.epIndex = c.getInt(idxEpIndex);
        if (idxEpTitle >= 0) e.epTitle = c.getString(idxEpTitle);
        if (idxPos >= 0) e.positionMs = c.getLong(idxPos);
        if (idxDur >= 0) e.durationMs = c.getLong(idxDur);
        if (idxUpd >= 0) e.updatedAt = c.getLong(idxUpd);
        if (idxTorr >= 0) e.isTorrent = (c.getInt(idxTorr) == 1);
        if (idxStreamUrl >= 0) e.streamUrl = c.getString(idxStreamUrl);
        if (idxTorrJson >= 0) e.torrentItemJson = c.getString(idxTorrJson);
        if (idxSubPath >= 0) e.subPath = c.getString(idxSubPath);
        if (idxSubName >= 0) e.subName = c.getString(idxSubName);
        if (idxSubSource >= 0) e.subSourceUrl = c.getString(idxSubSource);
        return e;
    }
}
