package com.custom.naveenflix;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background Torrent Downloader for NaveenFlix.
 * Streams files from TorrServer's local HTTP engine directly to the configured
 * download folder (internal storage or USB/SD drive), providing real-time speed,
 * ETA, progress tracking, and cancel support for DownloadsActivity.
 */
public final class TorrentDownloadManager {
    private static final String TAG = "TorrentDownloader";
    private static TorrentDownloadManager instance;

    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_COMPLETED = 0;
    public static final int STATUS_FAILED = 2;
    public static final int STATUS_CANCELLED = 3;

    public static class TorrentDownloadTask {
        public String id;
        public String title;
        public String releaseName;
        public String fileName;
        public File targetFile;
        public String streamUrl;
        public String magnetUrl;
        public long totalBytes;
        public long downloadedBytes;
        public double currentSpeedBps;
        public long etaSeconds;
        public int status;
        public int progressPercent;
        public long startTimeMs;
        public String statusMessage = "Connecting to peers...";
        public String quality = "";
        public volatile boolean cancelRequested = false;
        private HttpURLConnection activeConn;
    }

    private final Map<String, TorrentDownloadTask> activeTasks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TorrentDownloadManager() {}

    public static synchronized TorrentDownloadManager get() {
        if (instance == null) {
            instance = new TorrentDownloadManager();
        }
        return instance;
    }

    public List<TorrentDownloadTask> getActiveDownloads() {
        List<TorrentDownloadTask> list = new ArrayList<>(activeTasks.values());
        Collections.sort(list, (a, b) -> Long.compare(b.startTimeMs, a.startTimeMs));
        return list;
    }

    public TorrentDownloadTask getTask(String id) {
        return activeTasks.get(id);
    }

    public boolean hasActiveDownloads() {
        for (TorrentDownloadTask t : activeTasks.values()) {
            if (t.status == STATUS_RUNNING) return true;
        }
        return false;
    }

    /**
     * Initiates a background torrent download from a TorrServer stream.
     */
    public void startDownload(final Context context,
                              final TorrentStreamItem item,
                              final int season,
                              final int episode,
                              final String epTitle) {
        startDownload(context, "", item, season, episode, epTitle);
    }

    public void startDownload(final Context context,
                              final String contentTitle,
                              final TorrentStreamItem item,
                              final int season,
                              final int episode,
                              final String epTitle) {
        if (context == null || item == null) return;

        final Context appContext = context.getApplicationContext();
        final String taskId = item.infoHash + "_" + (item.fileIdx >= 0 ? item.fileIdx : 0);

        // Prevent duplicate simultaneous downloads for the same file
        TorrentDownloadTask existing = activeTasks.get(taskId);
        if (existing != null && existing.status == STATUS_RUNNING) {
            mainHandler.post(() -> Toast.makeText(appContext, "Download is already running: " + existing.title, Toast.LENGTH_SHORT).show());
            return;
        }

        File targetDir = DownloadConfig.getDownloadDir(appContext);
        String safeName = sanitizeFileName(item.filename, item, season, episode, epTitle);
        File targetFile = new File(targetDir, safeName);

        final TorrentDownloadTask task = new TorrentDownloadTask();
        task.id = taskId;
        task.title = buildDisplayTitle(contentTitle, item, season, episode, epTitle);
        task.releaseName = item.releaseName;
        task.quality = item.quality;
        task.fileName = safeName;
        task.targetFile = targetFile;
        task.magnetUrl = item.magnetUrl;
        task.totalBytes = item.sizeBytes;
        task.downloadedBytes = 0L;
        task.status = STATUS_RUNNING;
        task.statusMessage = "Connecting to TorrServer & peers...";
        task.startTimeMs = System.currentTimeMillis();

        // Put in activeTasks IMMEDIATELY so DownloadsActivity sees it right away!
        activeTasks.put(taskId, task);
        TorrServerManager.get().incrementActiveDownloads();

        mainHandler.post(() -> Toast.makeText(appContext, "Download queued: " + task.title, Toast.LENGTH_SHORT).show());

        executor.execute(() -> {
            TorrServerManager.get().ensureEngineReady(appContext, new TorrServerManager.EngineCallback() {
                @Override
                public void onProgress(String status, int percent) {
                    task.statusMessage = status;
                }

                @Override
                public void onReady(String serverBaseUrl) {
                    task.statusMessage = "Resolving torrent metadata...";
                    TorrServerManager.get().resolveTorrentFile(item, season, episode, epTitle, new TorrServerManager.FileResolveListener() {
                        @Override
                        public void onResolved(int fileId, String resolvedFileName, String streamUrl) {
                            if (!TextUtils.isEmpty(resolvedFileName)) {
                                String updatedSafeName = sanitizeFileName(resolvedFileName, item, season, episode, epTitle);
                                task.fileName = updatedSafeName;
                                task.targetFile = new File(targetDir, updatedSafeName);
                            }
                            task.streamUrl = !TextUtils.isEmpty(streamUrl) ? streamUrl : TorrServerManager.get().buildStreamUrl(item);
                            task.statusMessage = "Downloading...";
                            executor.execute(() -> runDownloadLoop(appContext, task));
                        }

                        @Override
                        public void onTimeoutOrError(String fallbackStreamUrl) {
                            task.streamUrl = !TextUtils.isEmpty(fallbackStreamUrl) ? fallbackStreamUrl : TorrServerManager.get().buildStreamUrl(item);
                            task.statusMessage = "Downloading...";
                            executor.execute(() -> runDownloadLoop(appContext, task));
                        }
                    });
                }

                @Override
                public void onError(String message) {
                    task.status = STATUS_FAILED;
                    task.statusMessage = "TorrServer error: " + message;
                    TorrServerManager.get().decrementActiveDownloads();
                    mainHandler.post(() -> Toast.makeText(appContext, "Torrent engine error: " + message, Toast.LENGTH_SHORT).show());
                }
            });
        });
    }

    private void runDownloadLoop(Context context, TorrentDownloadTask task) {
        InputStream is = null;
        FileOutputStream fos = null;
        try {
            Log.i(TAG, "Starting download loop for: " + task.fileName + " from: " + task.streamUrl);
            URL url = new URL(task.streamUrl);

            int maxAttempts = 4;
            int responseCode = -1;
            long startOffset = 0L;

            for (int attempt = 1; attempt <= maxAttempts && !task.cancelRequested; attempt++) {
                try {
                    task.statusMessage = attempt > 1 ? ("Buffering peers (attempt " + attempt + "/" + maxAttempts + ")...") : "Buffering torrent stream...";
                    if (task.activeConn != null) {
                        try { task.activeConn.disconnect(); } catch (Throwable ignored) {}
                    }
                    task.activeConn = (HttpURLConnection) url.openConnection();
                    task.activeConn.setRequestProperty("User-Agent", "NaveenFlix/1.23");
                    task.activeConn.setConnectTimeout(45000);
                    task.activeConn.setReadTimeout(90000);

                    // Support resume if file already exists partially
                    startOffset = 0L;
                    if (task.targetFile.exists() && task.targetFile.length() > 0) {
                        startOffset = task.targetFile.length();
                        if (task.totalBytes > 0 && startOffset < task.totalBytes) {
                            task.activeConn.setRequestProperty("Range", "bytes=" + startOffset + "-");
                            task.downloadedBytes = startOffset;
                        } else {
                            startOffset = 0L;
                        }
                    }

                    responseCode = task.activeConn.getResponseCode();
                    if (responseCode == 200 || responseCode == 206) {
                        break;
                    } else if (attempt < maxAttempts) {
                        Log.w(TAG, "HTTP " + responseCode + " while connecting, retrying in 3s...");
                        try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                    }
                } catch (IOException ioe) {
                    Log.w(TAG, "Initial connect attempt " + attempt + " failed: " + ioe.getMessage());
                    if (attempt < maxAttempts && !task.cancelRequested) {
                        try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                    } else {
                        throw ioe;
                    }
                }
            }

            if (task.cancelRequested) {
                task.status = STATUS_CANCELLED;
                return;
            }

            if (responseCode != 200 && responseCode != 206) {
                throw new Exception("HTTP error " + responseCode + ": " + (task.activeConn != null ? task.activeConn.getResponseMessage() : "unknown"));
            }

            long contentLength = task.activeConn.getContentLength();
            if (contentLength > 0 && startOffset > 0) {
                task.totalBytes = startOffset + contentLength;
            } else if (contentLength > 0 && task.totalBytes <= 0) {
                task.totalBytes = contentLength;
            }

            task.statusMessage = "Downloading...";
            is = task.activeConn.getInputStream();
            fos = new FileOutputStream(task.targetFile, startOffset > 0);

            byte[] buffer = new byte[64 * 1024]; // 64 KB chunk
            int read;
            long lastCalcTime = System.currentTimeMillis();
            long lastCalcBytes = task.downloadedBytes;

            while (!task.cancelRequested && (read = is.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
                task.downloadedBytes += read;

                long now = System.currentTimeMillis();
                long timeDiff = now - lastCalcTime;
                if (timeDiff >= 1000) {
                    long byteDiff = task.downloadedBytes - lastCalcBytes;
                    task.currentSpeedBps = (double) byteDiff / (timeDiff / 1000.0);
                    lastCalcTime = now;
                    lastCalcBytes = task.downloadedBytes;

                    if (task.totalBytes > 0) {
                        task.progressPercent = (int) Math.min(100, (task.downloadedBytes * 100L) / task.totalBytes);
                        if (task.currentSpeedBps > 1024 && task.totalBytes > task.downloadedBytes) {
                            task.etaSeconds = (long) ((task.totalBytes - task.downloadedBytes) / task.currentSpeedBps);
                        } else {
                            task.etaSeconds = -1L;
                        }
                    }
                }
            }
            fos.flush();

            if (task.cancelRequested) {
                task.status = STATUS_CANCELLED;
                Log.i(TAG, "Download cancelled: " + task.fileName);
                if (task.targetFile.exists()) task.targetFile.delete();
            } else {
                task.status = STATUS_COMPLETED;
                task.progressPercent = 100;
                task.etaSeconds = 0;
                Log.i(TAG, "Download finished successfully: " + task.fileName + " (" + task.downloadedBytes + " bytes)");
                mainHandler.post(() -> Toast.makeText(context, "✅ Download Complete: " + task.fileName, Toast.LENGTH_LONG).show());
            }
        } catch (Exception e) {
            Log.e(TAG, "Download error for " + task.fileName, e);
            if (!task.cancelRequested) {
                task.status = STATUS_FAILED;
                mainHandler.post(() -> Toast.makeText(context, "Download failed: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        } finally {
            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
            try { if (is != null) is.close(); } catch (Throwable ignored) {}
            if (task.activeConn != null) {
                try { task.activeConn.disconnect(); } catch (Throwable ignored) {}
            }
            TorrServerManager.get().decrementActiveDownloads();
            TorrServerManager.get().stopEngineIfNotDownloading();
        }
    }

    public void cancelDownload(String taskId) {
        TorrentDownloadTask task = activeTasks.get(taskId);
        if (task != null) {
            task.cancelRequested = true;
            if (task.activeConn != null) {
                try {
                    new Thread(() -> {
                        try { task.activeConn.disconnect(); } catch (Throwable ignored) {}
                    }).start();
                } catch (Throwable ignored) {}
            }
            activeTasks.remove(taskId);
        }
    }

    private String buildDisplayTitle(String contentTitle, TorrentStreamItem item, int season, int episode, String epTitle) {
        String base = !TextUtils.isEmpty(contentTitle) ? contentTitle : (!TextUtils.isEmpty(item.releaseName) ? item.releaseName : "Video");
        if (season >= 0 && episode > 0) {
            String sPrefix = season == 0 ? ("Special E" + episode) : ("S" + season + ":E" + episode);
            String epLabel = !TextUtils.isEmpty(epTitle) ? (" - " + epTitle) : "";
            return base + " • " + sPrefix + epLabel;
        }
        if (!TextUtils.isEmpty(item.quality)) {
            return base + " [" + item.quality + "]";
        }
        return base;
    }

    private String buildDisplayTitle(TorrentStreamItem item, int season, int episode, String epTitle) {
        return buildDisplayTitle("", item, season, episode, epTitle);
    }

    private String sanitizeFileName(String resolvedFileName, TorrentStreamItem item, int season, int episode, String epTitle) {
        String baseName = !TextUtils.isEmpty(resolvedFileName) ? resolvedFileName : item.filename;
        if (TextUtils.isEmpty(baseName)) {
            baseName = item.releaseName;
        }
        if (TextUtils.isEmpty(baseName)) {
            baseName = "video_" + System.currentTimeMillis();
        }

        // Clean path separators if full path was given
        if (baseName.contains("/")) {
            baseName = baseName.substring(baseName.lastIndexOf('/') + 1);
        }
        if (baseName.contains("\\")) {
            baseName = baseName.substring(baseName.lastIndexOf('\\') + 1);
        }

        // Prepend clean S01E04 label if series
        if (season >= 0 && episode > 0 && !baseName.toLowerCase().matches(".*s\\d{1,2}e\\d{1,2}.*")) {
            String sPrefix = season == 0
                    ? String.format(java.util.Locale.ROOT, "Special_E%02d - ", episode)
                    : String.format(java.util.Locale.ROOT, "S%02dE%02d - ", season, episode);
            baseName = sPrefix + baseName;
        }

        // Ensure safe extension
        if (!baseName.contains(".")) {
            baseName += ".mkv";
        }
        return baseName.replaceAll("[^a-zA-Z0-9._ -]", "_").trim();
    }
}
