package com.custom.naveenflix;

import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages the embedded TorrServer streaming & download engine.
 * Ensures the daemon runs locally on port 8090, proxies sequential video chunks
 * to MediaPlayer/VideoView, and handles background torrent/original file downloads.
 */
public final class TorrServerManager {
    private static final String TAG = "TorrServerManager";
    public static final String SERVER_BASE = "http://127.0.0.1:8090";
    private static final TorrServerManager INSTANCE = new TorrServerManager();

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Process serverProcess = null;
    private volatile boolean isStarting = false;
    private final java.util.concurrent.atomic.AtomicInteger activeTorrentDownloads = new java.util.concurrent.atomic.AtomicInteger(0);

    public interface EngineCallback {
        void onProgress(String status, int percent);
        void onReady(String serverBaseUrl);
        void onError(String message);
    }

    private TorrServerManager() {}

    public static TorrServerManager get() {
        return INSTANCE;
    }

    /**
     * Checks if TorrServer is alive and responding on port 8090.
     */
    public boolean isServerAliveSync() {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(SERVER_BASE + "/echo").openConnection();
            conn.setConnectTimeout(1200);
            conn.setReadTimeout(1200);
            int code = conn.getResponseCode();
            return (code == 200);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Ensures the TorrServer engine is initialized, binary downloaded/verified,
     * and running on 127.0.0.1:8090.
     */
    public void ensureEngineReady(final Context context, final EngineCallback callback) {
        executor.execute(() -> {
            if (isServerAliveSync()) {
                configureOptimalTorrSettings(context);
                mainHandler.post(() -> {
                    if (callback != null) callback.onReady(SERVER_BASE);
                });
                return;
            }

            if (isStarting) {
                // Poll until ready
                waitForServer(context, callback);
                return;
            }

            isStarting = true;
            try {
                // Priority 1: Check nativeLibraryDir (packaged in APK with native execution permissions)
                File binFile = new File(context.getApplicationInfo().nativeLibraryDir, "libtorrserver.so");
                if (!binFile.exists() || !binFile.canExecute()) {
                    binFile = new File(context.getFilesDir(), "torrserver");
                    if (!binFile.exists() || binFile.length() < 10_000_000L) {
                        File staged = new File("/data/local/tmp/torrserver");
                        if (staged.exists() && staged.length() >= 10_000_000L) {
                            try {
                                copyFile(staged, binFile);
                            } catch (Exception ignored) {}
                        }
                    }

                    if (!binFile.exists() || binFile.length() < 10_000_000L) {
                        mainHandler.post(() -> {
                            if (callback != null) callback.onProgress("Downloading High-Speed Torrent Engine...", 0);
                        });

                        boolean ok = downloadBinary(context, binFile, callback);
                        if (!ok) {
                            isStarting = false;
                            mainHandler.post(() -> {
                                if (callback != null) callback.onError("Failed to download torrent engine binary");
                            });
                            return;
                        }
                    }
                }

                // Ensure executable permission
                binFile.setExecutable(true, false);
                binFile.setReadable(true, false);

                // Start process
                File dataDir = new File(context.getFilesDir(), "torr_data");
                if (!dataDir.exists()) dataDir.mkdirs();

                mainHandler.post(() -> {
                    if (callback != null) callback.onProgress("Starting Torrent Engine...", 80);
                });

                File cacheDir = new File(context.getExternalFilesDir(null), "torr_cache");
                if (!cacheDir.exists()) cacheDir.mkdirs();

                ProcessBuilder pb = new ProcessBuilder(
                        binFile.getAbsolutePath(),
                        "--path", dataDir.getAbsolutePath(),
                        "--port", "8090",
                        "--torrentsdir", cacheDir.getAbsolutePath(),
                        "--dontkill"
                );
                pb.directory(context.getFilesDir());
                pb.redirectErrorStream(true);
                serverProcess = pb.start();

                // Consume stdout/stderr in background to prevent pipe clogging
                final InputStream processIn = serverProcess.getInputStream();
                executor.execute(() -> {
                    try {
                        BufferedReader r = new BufferedReader(new InputStreamReader(processIn));
                        String line;
                        while ((line = r.readLine()) != null) {
                            Log.d("TorrServerOut", line);
                        }
                    } catch (Exception ignored) {}
                });

                waitForServer(context, callback);
            } catch (final Exception e) {
                isStarting = false;
                Log.e(TAG, "Error launching TorrServer", e);
                mainHandler.post(() -> {
                    if (callback != null) callback.onError("Launch error: " + e.getMessage());
                });
            }
        });
    }

    private void waitForServer(final Context context, final EngineCallback callback) {
        for (int i = 0; i < 20; i++) {
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            if (isServerAliveSync()) {
                isStarting = false;
                configureOptimalTorrSettings(context);
                mainHandler.post(() -> {
                    if (callback != null) callback.onReady(SERVER_BASE);
                });
                return;
            }
        }
        isStarting = false;
        mainHandler.post(() -> {
            if (callback != null) callback.onError("TorrServer did not respond in time");
        });
    }

    private static final String DEFAULT_TRACKERS =
            "udp://tracker.example.com:1337/announce\n" +
            "https://tracker.example.org/announce";

    public void configureOptimalTorrSettings(final Context context) {
        executor.execute(() -> {
            try {
                URL setUrl = new URL(SERVER_BASE + "/settings");
                HttpURLConnection conn = (HttpURLConnection) setUrl.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setDoOutput(true);

                File cacheDir = null;
                long availableBytes = 0L;
                if (context != null) {
                    cacheDir = new File(context.getExternalFilesDir(null), "torr_cache");
                    if (!cacheDir.exists()) cacheDir.mkdirs();
                    try {
                        StatFs sf = new StatFs(cacheDir.getAbsolutePath());
                        availableBytes = sf.getAvailableBytes();
                    } catch (Throwable ignored) {}
                }

                // Cap cache strictly: RAM-only 64MB if <1.5GB free; otherwise <=25% of free space and max 500MB
                long maxAllowedBytes = 500L * 1024L * 1024L;
                boolean useDisk = availableBytes >= (1500L * 1024L * 1024L);
                long cacheSizeBytes = useDisk
                        ? Math.min(maxAllowedBytes, Math.max(64L * 1024L * 1024L, availableBytes / 4L))
                        : (64L * 1024L * 1024L);

                JSONObject root = new JSONObject();
                root.put("action", "set");
                JSONObject sets = new JSONObject();
                sets.put("CacheSize", cacheSizeBytes);
                sets.put("UseDisk", useDisk);

                if (useDisk && cacheDir != null) {
                    sets.put("TorrentsSavePath", cacheDir.getAbsolutePath());
                }

                boolean isTv = context != null && UiHelper.isTv(context);
                sets.put("PreloadCache", 2); // 2% preload: stream starts almost immediately
                sets.put("ResponsiveMode", true); // Fast startup pieces prioritization like Stremio
                sets.put("RemoveCacheOnDrop", true); // Always free disk chunks when stream stops
                sets.put("ReaderReadAHead", 95);
                sets.put("ConnectionsLimit", isTv ? 50 : 120);
                sets.put("DhtConnectionLimit", isTv ? 150 : 350);
                sets.put("EnableDHT", true);
                sets.put("EnableUpload", true);
                sets.put("DisableTCP", false);
                sets.put("DisableUTP", false);
                sets.put("DisableDHT", false);
                sets.put("DisablePEX", false);
                sets.put("DisableUpload", false);
                sets.put("DefaultTrackers", DEFAULT_TRACKERS);
                sets.put("TrackersListURL", "https://trackers.example.com/trackers_best_ip.txt");
                sets.put("RetrackersMode", 1);
                sets.put("TorrentDisconnectTimeout", 60);
                root.put("sets", sets);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(root.toString().getBytes("UTF-8"));
                    os.flush();
                }
                conn.getResponseCode();
                Log.i(TAG, "Applied TorrServer settings: cache=" + (cacheSizeBytes / (1024L * 1024L)) + "MB useDisk=" + useDisk);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to apply optimal TorrServer settings: " + t.getMessage());
            }
        });
    }

    public void clearDiskCache(final Context context) {
        executor.execute(() -> {
            try {
                if (context != null) {
                    File cacheDir = new File(context.getExternalFilesDir(null), "torr_cache");
                    if (cacheDir.exists()) {
                        File[] files = cacheDir.listFiles();
                        if (files != null) {
                            for (File f : files) deleteRecursively(f);
                        }
                    }
                }
                URL dropUrl = new URL(SERVER_BASE + "/torrents");
                HttpURLConnection dropConn = (HttpURLConnection) dropUrl.openConnection();
                dropConn.setRequestMethod("POST");
                dropConn.setRequestProperty("Content-Type", "application/json");
                dropConn.setDoOutput(true);
                JSONObject dropPayload = new JSONObject();
                dropPayload.put("action", "drop");
                dropPayload.put("hash", "all");
                try (OutputStream os = dropConn.getOutputStream()) {
                    os.write(dropPayload.toString().getBytes("UTF-8"));
                    os.flush();
                }
                dropConn.getResponseCode();
            } catch (Throwable ignored) {}
        });
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursively(c);
            }
        }
        f.delete();
    }

    private boolean downloadBinary(Context context, File targetFile, EngineCallback callback) {
        String abi = "arm7";
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            String primary = Build.SUPPORTED_ABIS[0].toLowerCase();
            if (primary.contains("arm64") || primary.contains("aarch64")) {
                abi = "arm64";
            } else if (primary.contains("x86_64")) {
                abi = "amd64";
            } else if (primary.contains("x86")) {
                abi = "386";
            }
        }

        String downloadUrl = "https://releases.example.com/media-engine/latest/engine-android-" + abi;
        Log.i(TAG, "Downloading TorrServer binary from: " + downloadUrl);

        File tmpFile = new File(context.getFilesDir(), "torrserver.tmp");
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(downloadUrl).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);

            int totalLen = conn.getContentLength();
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tmpFile);

            byte[] buf = new byte[32768];
            long downloaded = 0;
            int read;
            long lastPost = 0;

            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                downloaded += read;
                long now = System.currentTimeMillis();
                if (totalLen > 0 && (now - lastPost > 300)) {
                    lastPost = now;
                    final int pct = (int) ((downloaded * 70L) / totalLen);
                    mainHandler.post(() -> {
                        if (callback != null) callback.onProgress("Downloading Engine (" + (pct) + "%)...", pct);
                    });
                }
            }
            out.flush();
            out.close();
            in.close();

            if (tmpFile.length() < 10_000_000L) {
                tmpFile.delete();
                return false;
            }

            if (targetFile.exists()) targetFile.delete();
            return tmpFile.renameTo(targetFile);
        } catch (Exception e) {
            Log.e(TAG, "Download binary failed", e);
            if (tmpFile.exists()) tmpFile.delete();
            return false;
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (InputStream in = new java.io.FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32768];
            int len;
            while ((len = in.read(buf)) > 0) {
                out.write(buf, 0, len);
            }
        }
    }

    public static class TorrentFileInfo {
        public int id;
        public String path;
        public long length;
        public boolean isSubtitle;
        public String lang;
    }

    public interface TorrentFilesCallback {
        void onFiles(List<TorrentFileInfo> files);
    }

    public static String extractSubLang(String path) {
        if (TextUtils.isEmpty(path)) return "Default";
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("eng") || lower.contains("en.")) return "English";
        if (lower.contains("tam") || lower.contains("ta.")) return "Tamil";
        if (lower.contains("tel") || lower.contains("te.")) return "Telugu";
        if (lower.contains("hin") || lower.contains("hi.")) return "Hindi";
        if (lower.contains("spa") || lower.contains("es.")) return "Spanish";
        if (lower.contains("fre") || lower.contains("fra") || lower.contains("fr.")) return "French";
        if (lower.contains("ger") || lower.contains("deu") || lower.contains("de.")) return "German";
        if (lower.contains("ita") || lower.contains("it.")) return "Italian";
        if (lower.contains("por") || lower.contains("pt.")) return "Portuguese";
        if (lower.contains("rus") || lower.contains("ru.")) return "Russian";
        if (lower.contains("ara") || lower.contains("ar.")) return "Arabic";
        if (lower.contains("chi") || lower.contains("zho") || lower.contains("zh.")) return "Chinese";
        if (lower.contains("jpn") || lower.contains("ja.")) return "Japanese";
        if (lower.contains("kor") || lower.contains("ko.")) return "Korean";
        String base = path;
        if (base.contains("/")) base = base.substring(base.lastIndexOf('/') + 1);
        if (base.contains("\\")) base = base.substring(base.lastIndexOf('\\') + 1);
        return base;
    }

    public void fetchTorrentFiles(final String infoHash, final TorrentFilesCallback callback) {
        if (TextUtils.isEmpty(infoHash) || callback == null) return;
        executor.execute(() -> {
            final List<TorrentFileInfo> list = new ArrayList<>();
            try {
                URL getUrl = new URL(SERVER_BASE + "/torrents");
                HttpURLConnection getConn = (HttpURLConnection) getUrl.openConnection();
                getConn.setRequestMethod("POST");
                getConn.setRequestProperty("Content-Type", "application/json");
                getConn.setConnectTimeout(2000);
                getConn.setReadTimeout(2000);
                getConn.setDoOutput(true);

                JSONObject getPayload = new JSONObject();
                getPayload.put("action", "get");
                getPayload.put("hash", infoHash);

                try (OutputStream os = getConn.getOutputStream()) {
                    os.write(getPayload.toString().getBytes("UTF-8"));
                    os.flush();
                }

                if (getConn.getResponseCode() == 200) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(getConn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                    r.close();

                    JSONObject resp = new JSONObject(sb.toString());
                    org.json.JSONArray fStats = resp.optJSONArray("file_stats");
                    if (fStats != null) {
                        for (int i = 0; i < fStats.length(); i++) {
                            JSONObject f = fStats.getJSONObject(i);
                            TorrentFileInfo tfi = new TorrentFileInfo();
                            tfi.id = f.optInt("id", i + 1);
                            tfi.path = f.optString("path", "");
                            tfi.length = f.optLong("length", 0L);
                            String lower = tfi.path.toLowerCase(Locale.ROOT);
                            if (lower.endsWith(".srt") || lower.endsWith(".vtt") || lower.endsWith(".ass") || lower.endsWith(".sub")) {
                                tfi.isSubtitle = true;
                                tfi.lang = extractSubLang(tfi.path);
                                list.add(tfi);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
            mainHandler.post(() -> callback.onFiles(list));
        });
    }

    public interface FileResolveListener {
        void onResolved(int fileId, String fileName, String streamUrl);
        void onTimeoutOrError(String fallbackStreamUrl);
    }

    public void resolveTorrentFile(final TorrentStreamItem item, final int targetSeason, final int targetEpisode, final FileResolveListener listener) {
        resolveTorrentFile(item, targetSeason, targetEpisode, "", listener);
    }

    /**
     * Resolves the exact file inside a multi-file torrent by checking TorrServer's file_stats.
     * Prevents loading mini-anime fillers (e.g. Kage-Jitsu), NCED, NCOP, samples, or wrong episode files.
     */
    public void resolveTorrentFile(final TorrentStreamItem item, final int targetSeason, final int targetEpisode, final String epTitle, final FileResolveListener listener) {
        if (item == null || TextUtils.isEmpty(item.magnetUrl)) {
            if (listener != null) listener.onTimeoutOrError("");
            return;
        }

        final String fallbackUrl = buildStreamUrl(item);

        executor.execute(() -> {
            try {
                // 1. Add torrent to TorrServer with save_to_db: true so chunks persist in cache and swarm starts immediately
                URL addUrl = new URL(SERVER_BASE + "/torrents");
                HttpURLConnection addConn = (HttpURLConnection) addUrl.openConnection();
                addConn.setRequestMethod("POST");
                addConn.setRequestProperty("Content-Type", "application/json");
                addConn.setConnectTimeout(3000);
                addConn.setReadTimeout(3000);
                addConn.setDoOutput(true);

                JSONObject addPayload = new JSONObject();
                addPayload.put("action", "add");
                addPayload.put("link", item.magnetUrl);
                addPayload.put("title", item.releaseName);
                addPayload.put("save_to_db", true);

                try (OutputStream os = addConn.getOutputStream()) {
                    os.write(addPayload.toString().getBytes("UTF-8"));
                    os.flush();
                }
                addConn.getResponseCode();
            } catch (Exception ignored) {}

            // 2. Poll TorrServer for file_stats to find the EXACT episode file
            int matchedId = -1;
            String matchedName = "";

            String targetFn = item.filename != null ? item.filename.trim() : "";
            String fullTitlePath = "";
            if (!TextUtils.isEmpty(item.title)) {
                String[] lines = item.title.split("\n");
                if (lines.length > 1 && !lines[1].trim().startsWith("👤") && !lines[1].trim().startsWith("💾")) {
                    fullTitlePath = lines[1].trim().toLowerCase(Locale.ROOT);
                }
            }

            for (int attempt = 0; attempt < 25; attempt++) {
                try {
                    Thread.sleep(350);

                    URL getUrl = new URL(SERVER_BASE + "/torrents");
                    HttpURLConnection getConn = (HttpURLConnection) getUrl.openConnection();
                    getConn.setRequestMethod("POST");
                    getConn.setRequestProperty("Content-Type", "application/json");
                    getConn.setConnectTimeout(1500);
                    getConn.setReadTimeout(1500);
                    getConn.setDoOutput(true);

                    JSONObject getPayload = new JSONObject();
                    getPayload.put("action", "get");
                    getPayload.put("hash", item.infoHash);

                    try (OutputStream os = getConn.getOutputStream()) {
                        os.write(getPayload.toString().getBytes("UTF-8"));
                        os.flush();
                    }

                    if (getConn.getResponseCode() == 200) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(getConn.getInputStream(), "UTF-8"));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = r.readLine()) != null) sb.append(line);
                        r.close();

                        JSONObject resp = new JSONObject(sb.toString());
                        org.json.JSONArray fStats = resp.optJSONArray("file_stats");
                        if (fStats != null && fStats.length() > 0) {
                            final String cleanTarget = targetFn.toLowerCase(Locale.ROOT);
                            // Priority 0: match against actual episode title keywords (e.g. "Runaway Bride", "Breast Milk")
                            if (!TextUtils.isEmpty(epTitle)) {
                                String cleanTitleStr = epTitle.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").trim();
                                String[] words = cleanTitleStr.split("\\s+");
                                List<String> keyWords = new ArrayList<>();
                                for (String w : words) {
                                    if (w.length() >= 4 && !w.equals("with") && !w.equals("from") && !w.equals("that") && !w.equals("this") && !w.equals("special") && !w.equals("episode")) {
                                        keyWords.add(w);
                                    }
                                }
                                if (!keyWords.isEmpty()) {
                                    for (int i = 0; i < fStats.length(); i++) {
                                        JSONObject f = fStats.getJSONObject(i);
                                        String fPath = f.optString("path", "").toLowerCase(Locale.ROOT);
                                        long fLen = f.optLong("length", 0L);
                                        boolean isVid = fPath.endsWith(".mkv") || fPath.endsWith(".mp4") || fPath.endsWith(".avi") || fPath.endsWith(".ts");
                                        if (!isVid || fLen < 15_000_000L) continue;

                                        boolean allMatch = true;
                                        for (String kw : keyWords) {
                                            if (!fPath.contains(kw)) {
                                                allMatch = false;
                                                break;
                                            }
                                        }
                                        if (allMatch) {
                                            matchedId = f.optInt("id", i + 1);
                                            matchedName = f.optString("path", epTitle);
                                            Log.i(TAG, "Resolved file by episode title keywords [" + epTitle + "] -> file ID " + matchedId + " (" + matchedName + ")");
                                            break;
                                        }
                                    }
                                }
                            }

                            // Priority 1: match full path from stream title or behaviorHints filename
                            if (matchedId == -1) {
                                for (int i = 0; i < fStats.length(); i++) {
                                    JSONObject f = fStats.getJSONObject(i);
                                    String fPath = f.optString("path", "").toLowerCase(Locale.ROOT);
                                    if (!cleanTarget.isEmpty() && (fPath.endsWith(cleanTarget) || fPath.contains(cleanTarget))) {
                                        matchedId = f.optInt("id", i + 1);
                                        matchedName = f.optString("path", item.filename);
                                        break;
                                    }
                                    if (!fullTitlePath.isEmpty() && fPath.contains(fullTitlePath)) {
                                        matchedId = f.optInt("id", i + 1);
                                        matchedName = f.optString("path", fullTitlePath);
                                        break;
                                    }
                                }
                            }

                            // Priority 2: match target episode & season
                            if (matchedId == -1 && targetEpisode > 0) {
                                boolean isSpecial = (targetSeason == 0);
                                int sNum = targetSeason;
                                Pattern pEp1 = null;
                                Pattern pEp2 = null;
                                if (!isSpecial) {
                                    pEp1 = Pattern.compile("(?i)(?:s0*" + sNum + ")?[eE](?:pisode|p)?0*" + targetEpisode + "(?:[^0-9]|$)");
                                    pEp2 = Pattern.compile("(?i)(?:^|[^0-9])0*" + targetEpisode + "(?:v[0-9])?(?:[^0-9]|$)");
                                } else {
                                    pEp1 = Pattern.compile("(?i)(?:s0*0|special|sp)[eE_\\-\\s]?0*" + targetEpisode + "(?:[^0-9]|$)");
                                    pEp2 = Pattern.compile("(?i)(?:special|sp)[\\s_\\-]?0*" + targetEpisode + "(?:[^0-9]|$)");
                                }

                                for (int i = 0; i < fStats.length(); i++) {
                                    JSONObject f = fStats.getJSONObject(i);
                                    String p = f.optString("path", "");
                                    String pLower = p.toLowerCase(Locale.ROOT);
                                    long len = f.optLong("length", 0L);

                                    // Must be video file of reasonable size (> 20 MB)
                                    boolean isVideo = pLower.endsWith(".mkv") || pLower.endsWith(".mp4") || pLower.endsWith(".avi") || pLower.endsWith(".ts") || pLower.endsWith(".m4v") || pLower.endsWith(".webm");
                                    if (!isVideo || len < 20_000_000L) continue;

                                    if (!isSpecial) {
                                        // Strictly skip fillers, spin-offs, extras, samples, NCOP/NCED
                                        if (pLower.contains("kage-jitsu") || pLower.contains("kagejitsu") || pLower.contains("sample") ||
                                            pLower.contains("ncop") || pLower.contains("nced") || pLower.contains("trailer") ||
                                            pLower.contains("preview") || pLower.contains("sp_") || pLower.contains("menu.") ||
                                            pLower.contains("extra") || pLower.contains("ova") || pLower.contains("special")) {
                                            continue;
                                        }

                                        // If multi-season torrent, ensure we don't pick another season
                                        if (sNum == 1 && (pLower.contains("s02") || pLower.contains("s2") || pLower.contains("season 2") || pLower.contains("(s2)"))) {
                                            continue;
                                        }
                                        if (sNum == 2 && (pLower.contains("s01") || pLower.contains("s1") || pLower.contains("season 1") || pLower.contains("(s1)"))) {
                                            continue;
                                        }
                                    } else {
                                        if (pLower.contains("sample") || pLower.contains("ncop") || pLower.contains("nced") || pLower.contains("trailer") || pLower.contains("menu.")) {
                                            continue;
                                        }
                                    }

                                    if ((pEp1 != null && pEp1.matcher(p).find()) || (pEp2 != null && pEp2.matcher(p).find())) {
                                        matchedId = f.optInt("id", i + 1);
                                        matchedName = p;
                                        break;
                                    }

                                    if (isSpecial) {
                                        if (!cleanTarget.isEmpty() && (pLower.contains(cleanTarget) || cleanTarget.contains(pLower))) {
                                            matchedId = f.optInt("id", i + 1);
                                            matchedName = p;
                                            break;
                                        }
                                        if (pLower.contains("runaway") || pLower.contains("bride") || (pLower.contains("christmas") && pLower.contains("invasion"))) {
                                            matchedId = f.optInt("id", i + 1);
                                            matchedName = p;
                                            break;
                                        }
                                    }
                                }
                            }

                            // Third priority: if it's a single video file torrent
                            if (matchedId == -1 && fStats.length() == 1) {
                                JSONObject f = fStats.getJSONObject(0);
                                matchedId = f.optInt("id", 1);
                                matchedName = f.optString("path", "video.mp4");
                            }

                            if (matchedId != -1) {
                                break;
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }

            int resolvedId = matchedId;
            String resolvedName = matchedName;
            if (resolvedId <= 0) {
                if (item.fileIdx >= 0) {
                    resolvedId = item.fileIdx + 1;
                    resolvedName = !TextUtils.isEmpty(item.filename) ? item.filename : item.releaseName;
                } else {
                    resolvedId = 1;
                    resolvedName = !TextUtils.isEmpty(item.filename) ? item.filename : "video.mp4";
                }
            }

            final int finalId = resolvedId;
            final String finalName = resolvedName;

            mainHandler.post(() -> {
                if (listener != null) {
                    if (finalId > 0) {
                        try {
                            String directUrl = buildStreamUrl(item, finalId);
                            listener.onResolved(finalId, finalName, directUrl);
                        } catch (Exception e) {
                            listener.onTimeoutOrError(fallbackUrl);
                        }
                    } else {
                        listener.onTimeoutOrError(fallbackUrl);
                    }
                }
            });
        });
    }

    public static class TorrentStats {
        public int activePeers = 0;
        public int totalPeers = 0;
        public long downloadSpeed = 0L;
        public String status = "";
        public int preloadPercent = 0;
        public long loadedBytes = 0L;
        public long totalBytes = 0L;
    }

    public interface StatsCallback {
        void onStats(TorrentStats stats);
    }

    public void getTorrentStats(final String hash, final StatsCallback callback) {
        if (TextUtils.isEmpty(hash) || callback == null) return;
        executor.execute(() -> {
            try {
                URL url = new URL(SERVER_BASE + "/torrents");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(1500);
                conn.setReadTimeout(1500);
                conn.setDoOutput(true);

                JSONObject payload = new JSONObject();
                payload.put("action", "get");
                payload.put("hash", hash);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes("UTF-8"));
                    os.flush();
                }

                if (conn.getResponseCode() == 200) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) sb.append(line);
                        JSONObject resp = new JSONObject(sb.toString());
                        TorrentStats st = new TorrentStats();
                        st.activePeers = resp.optInt("active_peers", resp.optInt("connected_seeders", 0));
                        st.totalPeers = resp.optInt("total_peers", 0);
                        st.downloadSpeed = resp.optLong("download_speed", 0L);
                        st.status = resp.optString("stat_string", "");
                        st.loadedBytes = resp.optLong("loaded_size", resp.optLong("bytes_read", 0L));
                        st.totalBytes = resp.optLong("torrent_size", 0L);

                        long preloadedBytes = resp.optLong("preloaded_bytes", 0L);
                        long preloadSize = resp.optLong("preload_size", 0L);
                        if (preloadSize > 0) {
                            st.preloadPercent = (int) Math.min(100L, Math.max(0L, (preloadedBytes * 100L) / preloadSize));
                        } else if (st.totalBytes > 0 && st.loadedBytes > 0) {
                            st.preloadPercent = (int) Math.min(100L, Math.max(0L, (st.loadedBytes * 100L) / st.totalBytes));
                        } else if (!TextUtils.isEmpty(st.status)) {
                            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3})%").matcher(st.status);
                            if (m.find()) {
                                try { st.preloadPercent = Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
                            }
                        }

                        mainHandler.post(() -> callback.onStats(st));
                        return;
                    }
                }
            } catch (Throwable ignored) {}
            mainHandler.post(() -> callback.onStats(null));
        });
    }

    /**
     * Constructs the local streaming URL for MediaPlayer / VideoView.
     * Note: Engine file IDs start at 1. Aggregator fileIdx is 0-based.
     * Example: http://127.0.0.1:8090/stream/[slug]?link=magnet:...&index=1&play
     */
    public String buildStreamUrl(TorrentStreamItem item, int fileId) {
        if (item == null || TextUtils.isEmpty(item.magnetUrl)) return "";
        try {
            String encodedMagnet = URLEncoder.encode(item.magnetUrl, "UTF-8");
            String slug = !TextUtils.isEmpty(item.filename) ? item.filename : (!TextUtils.isEmpty(item.releaseName) ? item.releaseName : "video.mp4");
            if (slug.contains("/")) slug = slug.substring(slug.lastIndexOf('/') + 1);
            if (slug.contains("\\")) slug = slug.substring(slug.lastIndexOf('\\') + 1);
            String encodedSlug = URLEncoder.encode(slug, "UTF-8");
            if (fileId > 0) {
                return SERVER_BASE + "/stream/" + encodedSlug + "?link=" + encodedMagnet + "&index=" + fileId + "&play";
            } else {
                return SERVER_BASE + "/stream/" + encodedSlug + "?link=" + encodedMagnet + "&play";
            }
        } catch (Exception e) {
            return SERVER_BASE + "/stream/video.mp4?link=" + item.magnetUrl + "&play";
        }
    }

    public String buildStreamUrl(TorrentStreamItem item) {
        return buildStreamUrl(item, item != null && item.fileIdx >= 0 ? item.fileIdx + 1 : -1);
    }

    /**
     * Initiates a background download of a torrent via TorrServer to /storage/emulated/0/Download/NaveenFlix/
     */
    public void startTorrentDownload(final Context context, final TorrentStreamItem item) {
        if (item == null) return;
        ensureEngineReady(context, new EngineCallback() {
            @Override
            public void onProgress(String status, int percent) {}

            @Override
            public void onReady(String serverBaseUrl) {
                executor.execute(() -> {
                    try {
                        URL url = new URL(SERVER_BASE + "/torrents");
                        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("Content-Type", "application/json");
                        conn.setDoOutput(true);

                        JSONObject payload = new JSONObject();
                        payload.put("action", "add");
                        payload.put("link", item.magnetUrl);
                        payload.put("title", item.releaseName);
                        payload.put("save_to_db", true);

                        OutputStream os = conn.getOutputStream();
                        os.write(payload.toString().getBytes("UTF-8"));
                        os.flush();
                        os.close();

                        int code = conn.getResponseCode();
                        mainHandler.post(() -> {
                            if (code == 200 || code == 201) {
                                Toast.makeText(context, "Torrent Download Added: " + item.releaseName, Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(context, "Download response: HTTP " + code, Toast.LENGTH_SHORT).show();
                            }
                        });
                    } catch (final Exception e) {
                        mainHandler.post(() -> Toast.makeText(context, "Download error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                    }
                });
            }

            @Override
            public void onError(String message) {
                Toast.makeText(context, "Failed to start torrent engine: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    /**
     * Drops the active streaming torrent from memory, peer swarm, and disk cache.
     * Stops background seeding, downloading, and network traffic immediately.
     */
    public void stopCurrentStream() {
        executor.execute(() -> {
            try {
                URL url = new URL(SERVER_BASE + "/torrents");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(800);
                conn.setReadTimeout(800);
                conn.setDoOutput(true);

                JSONObject payload = new JSONObject();
                payload.put("action", "drop");
                payload.put("hash", "all");

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes("UTF-8"));
                    os.flush();
                }
                int code = conn.getResponseCode();
                Log.i(TAG, "Dropped all previous streaming torrents, response=" + code);
            } catch (Exception e) {
                Log.d(TAG, "No torrent stream to drop: " + e.getMessage());
            }
        });
    }

    /**
     * Stops the TorrServer background daemon completely if no active torrent downloads are running.
     * Kills the OS process, closing all BitTorrent peer sockets and freeing TV CPU/RAM.
     */
    public synchronized void stopEngineIfNotDownloading() {
        if (activeTorrentDownloads.get() > 0) {
            Log.i(TAG, "TorrServer kept running for " + activeTorrentDownloads.get() + " active background downloads.");
            return;
        }
        stopEngine();
    }

    public void incrementActiveDownloads() {
        activeTorrentDownloads.incrementAndGet();
    }

    public void decrementActiveDownloads() {
        activeTorrentDownloads.decrementAndGet();
    }

    public synchronized void stopEngine() {
        executor.execute(() -> {
            try {
                stopCurrentStream();
            } catch (Throwable ignored) {}

            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(SERVER_BASE + "/shutdown").openConnection();
                conn.setConnectTimeout(400);
                conn.setReadTimeout(400);
                conn.getResponseCode();
            } catch (Throwable ignored) {}

            synchronized (TorrServerManager.this) {
                if (serverProcess != null) {
                    try {
                        serverProcess.destroy();
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            serverProcess.destroyForcibly();
                        }
                        Log.i(TAG, "Cleanly killed TorrServer background process.");
                    } catch (Throwable t) {
                        Log.w(TAG, "Error destroying TorrServer process", t);
                    }
                    serverProcess = null;
                }
                isStarting = false;
            }
        });
    }

    /**
     * Downloads an original non-torrent stream (direct MP4/HLS) using Android's native DownloadManager.
     */
    public static void startOriginalStreamDownload(Context context, String title, String videoUrl) {
        if (context == null || TextUtils.isEmpty(videoUrl)) {
            Toast.makeText(context, "Invalid download URL", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            DownloadManager dm = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                Toast.makeText(context, "DownloadManager unavailable", Toast.LENGTH_SHORT).show();
                return;
            }

            Uri uri = Uri.parse(videoUrl);
            DownloadManager.Request req = new DownloadManager.Request(uri);

            String safeTitle = (title != null ? title.replaceAll("[^a-zA-Z0-9\\.\\-_ ]", "_") : "Video").trim();
            req.setTitle("NaveenFlix: " + safeTitle);
            req.setDescription("Downloading original high-speed stream");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);

            // Ensure destination directory exists using configurable download folder
            File nfDir = DownloadConfig.getDownloadDir(context);
            if (!nfDir.exists()) nfDir.mkdirs();

            File destFile = new File(nfDir, safeTitle + ".mp4");
            req.setDestinationUri(Uri.fromFile(destFile));
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);

            long downloadId = dm.enqueue(req);
            Toast.makeText(context, "Download started: " + safeTitle + ".mp4", Toast.LENGTH_LONG).show();
            Log.i(TAG, "Download queued with ID: " + downloadId);
        } catch (Exception e) {
            Log.e(TAG, "DownloadManager error", e);
            Toast.makeText(context, "Error starting download: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
