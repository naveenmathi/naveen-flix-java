package com.custom.naveenflix;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.drawable.GradientDrawable;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Downloads Screen for TV and Mobile.
 * Lists all offline downloads from configurable directory and active DownloadManager downloads,
 * with live ETA, download speed calculation, and responsive layout.
 */
public class DownloadsActivity extends Activity {
    private LinearLayout listContainer;
    private TextView tvStorageInfo;
    private TextView tvFolderInfo;
    private TextView tvEmptyState;
    private View loadingBar;

    private static class SpeedSample {
        long lastBytes;
        long lastTimestamp;
        double currentSpeedBps;
    }
    private final Map<Long, SpeedSample> speedMap = new ConcurrentHashMap<>();
    private final Handler autoRefreshHandler = new Handler(Looper.getMainLooper());
    private boolean hasActiveDownloads = false;

    public static class DownloadItem {
        public File file;
        public long downloadManagerId = -1L;
        public String torrentTaskId = null;
        public String title = "";
        public long sizeBytes = 0L;
        public long downloadedBytes = 0L;
        public double speedBps = 0.0;
        public long etaSeconds = -1L;
        public long dateModifiedMs = 0L;
        public int status = 0; // 0=Completed, 1=Running/Paused, 2=Failed
        public int progressPercent = 100;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.applyBrowserOrientation(this);

        boolean tv = UiHelper.isTv(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0A0708"));

        LinearLayout mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        int padH = tv ? UiHelper.dp(this, 36) : UiHelper.dp(this, 16);
        int padV = tv ? UiHelper.dp(this, 24) : UiHelper.dp(this, 16);
        mainLayout.setPadding(padH, padV, padH, padV);

        // Header Row
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnBack = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnBack, PlayerIcons.BACK, 22, Color.WHITE);
        btnBack.setOnClickListener(v -> {
            finish();
            overridePendingTransition(0, 0);
        });
        headerRow.addView(btnBack);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Downloads");
        PlayerIcons.setStartIcon(tvTitle, PlayerIcons.DOWNLOAD, 20, PlayerIcons.ICON_LIGHT_RED);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, tv ? 22 : 18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setPadding(UiHelper.dp(this, 14), 0, 0, 0);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        headerRow.addView(tvTitle, tlp);

        TextView btnFolder = UiHelper.createPillButton(this, "Folder");
        PlayerIcons.setStartIcon(btnFolder, PlayerIcons.FOLDER, 15, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
        btnFolder.setLayoutParams(flp);
        btnFolder.setOnClickListener(v -> showFolderPicker());
        headerRow.addView(btnFolder);

        TextView btnRefresh = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnRefresh, PlayerIcons.REFRESH, 16, Color.WHITE);
        btnRefresh.setOnClickListener(v -> loadDownloads());
        headerRow.addView(btnRefresh);

        mainLayout.addView(headerRow);

        // Subtitle: Current Folder & Storage
        tvFolderInfo = new TextView(this);
        tvFolderInfo.setTextColor(Color.parseColor("#64B5F6"));
        tvFolderInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvFolderInfo.setSingleLine(true);
        tvFolderInfo.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        tvFolderInfo.setPadding(0, UiHelper.dp(this, 6), 0, 0);
        mainLayout.addView(tvFolderInfo);

        tvStorageInfo = new TextView(this);
        tvStorageInfo.setTextColor(Color.parseColor("#8E9EB5"));
        tvStorageInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvStorageInfo.setPadding(0, UiHelper.dp(this, 2), 0, 0);
        mainLayout.addView(tvStorageInfo);

        // Separator
        View sep = new View(this);
        sep.setBackgroundColor(Color.parseColor("#2E323B"));
        LinearLayout.LayoutParams seplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 1));
        seplp.setMargins(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 12));
        mainLayout.addView(sep, seplp);

        // Content Area
        FrameLayout contentFrame = new FrameLayout(this);
        LinearLayout.LayoutParams cflp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentFrame.setLayoutParams(cflp);

        loadingBar = UiHelper.createRedSpinner(this, 44);
        FrameLayout.LayoutParams lbp = new FrameLayout.LayoutParams(UiHelper.dp(this, 44), UiHelper.dp(this, 44), Gravity.CENTER);
        contentFrame.addView(loadingBar, lbp);

        tvEmptyState = new TextView(this);
        tvEmptyState.setText("No downloaded videos yet.\n\nYou can download movies and episodes directly from the details screen or the torrent picker menu.");
        tvEmptyState.setTextColor(Color.parseColor("#8E9EB5"));
        tvEmptyState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvEmptyState.setGravity(Gravity.CENTER);
        tvEmptyState.setVisibility(View.GONE);
        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 40);
        int esW = Math.min(maxW, UiHelper.dp(this, 400));
        FrameLayout.LayoutParams eslp = new FrameLayout.LayoutParams(esW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        contentFrame.addView(tvEmptyState, eslp);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(true);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, 0, 0, UiHelper.dp(this, 30));
        scrollView.addView(listContainer, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        contentFrame.addView(scrollView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mainLayout.addView(contentFrame);

        root.addView(mainLayout, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        loadDownloads();
    }

    private final Runnable periodicCheckTask = new Runnable() {
        @Override
        public void run() {
            if (isFinishing()) return;
            loadDownloadsSilently();
            autoRefreshHandler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        loadDownloads();
        autoRefreshHandler.removeCallbacksAndMessages(null);
        autoRefreshHandler.postDelayed(periodicCheckTask, 1500);
        if (getIntent() != null && getIntent().getBooleanExtra("open_folder_picker", false)) {
            getIntent().removeExtra("open_folder_picker");
            showFolderPicker();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        autoRefreshHandler.removeCallbacksAndMessages(null);
    }

    private void updateStorageStats() {
        try {
            File dlDir = DownloadConfig.getDownloadDir(this);
            tvFolderInfo.setText("Path: " + dlDir.getAbsolutePath());

            long freeBytes = dlDir.getFreeSpace();
            long totalBytes = dlDir.getTotalSpace();
            String freeStr = String.format(Locale.ROOT, "%.1f GB", (double) freeBytes / (1024 * 1024 * 1024));
            String totalStr = String.format(Locale.ROOT, "%.1f GB", (double) totalBytes / (1024 * 1024 * 1024));
            tvStorageInfo.setText(freeStr + " free / " + totalStr);
        } catch (Exception ignored) {
            tvStorageInfo.setText("");
        }
    }

    private void showFolderPicker() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 480));

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);

        TextView tvH = new TextView(this);
        tvH.setText("Configure Download Folder");
        PlayerIcons.setStartIcon(tvH, PlayerIcons.FOLDER, 18, PlayerIcons.ICON_LIGHT_RED);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(17f);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        tvH.setPadding(0, 0, 0, UiHelper.dp(this, 14));
        box.addView(tvH);

        File currentDir = DownloadConfig.getDownloadDir(this);
        TextView tvCurrent = new TextView(this);
        tvCurrent.setText("Active: " + currentDir.getAbsolutePath());
        tvCurrent.setTextColor(Color.parseColor("#81C784"));
        tvCurrent.setTextSize(12f);
        tvCurrent.setPadding(0, 0, 0, UiHelper.dp(this, 14));
        box.addView(tvCurrent);

        List<File> locs = DownloadConfig.getAvailableStorageLocations(this);
        for (final File loc : locs) {
            boolean isSel = loc.getAbsolutePath().equals(currentDir.getAbsolutePath());
            String freeSpaceStr = "";
            try {
                long free = loc.getFreeSpace();
                if (free > 0) {
                    freeSpaceStr = " (" + String.format(Locale.ROOT, "%.1f GB free", (double) free / (1024 * 1024 * 1024)) + ")";
                }
            } catch (Exception ignored) {}

            String label = (isSel ? "✓ " : "  ") + loc.getName() + " [" + loc.getParentFile().getName() + "]" + freeSpaceStr;
            TextView btnLoc = UiHelper.createPillButton(this, label);
            if (isSel) {
                btnLoc.setTextColor(Color.parseColor("#FF483E"));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
            btnLoc.setLayoutParams(lp);
            btnLoc.setOnClickListener(v -> {
                DownloadConfig.setDownloadDir(DownloadsActivity.this, loc.getAbsolutePath());
                Toast.makeText(DownloadsActivity.this, "Download directory set to:\n" + loc.getAbsolutePath(), Toast.LENGTH_LONG).show();
                dlg.dismiss();
                loadDownloads();
            });
            box.addView(btnLoc);
        }

        TextView btnCustom = UiHelper.createPillButton(this, "✏ Enter Custom Path...");
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 14));
        btnCustom.setLayoutParams(clp);
        btnCustom.setOnClickListener(v -> {
            dlg.dismiss();
            showCustomPathDialog();
        });
        box.addView(btnCustom);

        TextView btnClose = UiHelper.createPillButton(this, "Close");
        PlayerIcons.setStartIcon(btnClose, PlayerIcons.CLOSE, 14, Color.WHITE);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeLp.gravity = Gravity.END;
        btnClose.setLayoutParams(closeLp);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        box.addView(btnClose);

        sv.addView(box);
        fl.addView(sv, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private void showCustomPathDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK);
        builder.setTitle("Custom Download Folder");
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(DownloadConfig.getDownloadDir(this).getAbsolutePath());
        input.setSelection(input.getText().length());
        builder.setView(input);

        builder.setPositiveButton("Save", (dialog, which) -> {
            String path = input.getText().toString().trim();
            if (!TextUtils.isEmpty(path)) {
                DownloadConfig.setDownloadDir(DownloadsActivity.this, path);
                Toast.makeText(DownloadsActivity.this, "Download directory set to:\n" + path, Toast.LENGTH_LONG).show();
                loadDownloads();
            }
        });
        builder.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());
        builder.show();
    }

    private void loadDownloads() {
        loadingBar.setVisibility(View.VISIBLE);
        updateStorageStats();

        new Thread(() -> {
            List<DownloadItem> items = new ArrayList<>();
            List<File> scannedDirs = new ArrayList<>();

            // 1. Scan configured download dir
            File cfgDir = DownloadConfig.getDownloadDir(this);
            scannedDirs.add(cfgDir);

            // Also scan default public download dir if different
            File defDir = new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "NaveenFlix");
            if (!scannedDirs.contains(defDir)) scannedDirs.add(defDir);

            for (File dir : scannedDirs) {
                if (dir.exists() && dir.isDirectory()) {
                    File[] files = dir.listFiles();
                    if (files != null) {
                        for (File f : files) {
                            if (f.isFile() && isVideoFile(f.getName())) {
                                DownloadItem item = new DownloadItem();
                                item.file = f;
                                item.title = cleanFileName(f.getName());
                                item.sizeBytes = f.length();
                                item.downloadedBytes = f.length();
                                item.dateModifiedMs = f.lastModified();
                                item.status = 0; // Completed
                                item.progressPercent = 100;
                                items.add(item);
                            }
                        }
                    }
                }
            }

            boolean activeFound = false;

            // 1.5. Query TorrentDownloadManager for active background torrent downloads
            List<TorrentDownloadManager.TorrentDownloadTask> tTasks = TorrentDownloadManager.get().getActiveDownloads();
            if (tTasks != null) {
                for (TorrentDownloadManager.TorrentDownloadTask tTask : tTasks) {
                    if (tTask.status == TorrentDownloadManager.STATUS_RUNNING) {
                        activeFound = true;
                        DownloadItem active = new DownloadItem();
                        active.torrentTaskId = tTask.id;
                        active.file = tTask.targetFile;
                        active.title = tTask.title;
                        active.sizeBytes = tTask.totalBytes;
                        active.downloadedBytes = tTask.downloadedBytes;
                        active.status = 1;
                        active.progressPercent = tTask.progressPercent;
                        active.speedBps = tTask.currentSpeedBps;
                        active.etaSeconds = tTask.etaSeconds;
                        active.dateModifiedMs = tTask.startTimeMs;
                        items.add(0, active);
                    }
                }
            }

            // 2. Query Android DownloadManager for active downloads
            long now = System.currentTimeMillis();
            try {
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    DownloadManager.Query q = new DownloadManager.Query();
                    Cursor c = dm.query(q);
                    if (c != null) {
                        int idIdx = c.getColumnIndex(DownloadManager.COLUMN_ID);
                        int titleIdx = c.getColumnIndex(DownloadManager.COLUMN_TITLE);
                        int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        int bytesDlIdx = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                        int bytesTotalIdx = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);

                        while (c.moveToNext()) {
                            long id = idIdx >= 0 ? c.getLong(idIdx) : -1L;
                            String t = titleIdx >= 0 ? c.getString(titleIdx) : "";
                            int st = statusIdx >= 0 ? c.getInt(statusIdx) : 0;
                            long dlBytes = bytesDlIdx >= 0 ? c.getLong(bytesDlIdx) : 0L;
                            long totalBytes = bytesTotalIdx >= 0 ? c.getLong(bytesTotalIdx) : 0L;

                            if (t != null && t.toLowerCase(Locale.ROOT).contains("naveenflix")) {
                                if (st == DownloadManager.STATUS_RUNNING || st == DownloadManager.STATUS_PAUSED || st == DownloadManager.STATUS_PENDING) {
                                    activeFound = true;
                                    DownloadItem active = new DownloadItem();
                                    active.downloadManagerId = id;
                                    active.title = t.replace("NaveenFlix: ", "").replace("NaveenFlix:", "").trim();
                                    active.sizeBytes = totalBytes > 0 ? totalBytes : dlBytes;
                                    active.downloadedBytes = dlBytes;
                                    active.status = 1;
                                    active.progressPercent = totalBytes > 0 ? (int) ((dlBytes * 100L) / totalBytes) : 0;
                                    active.dateModifiedMs = now;

                                    // Calculate live download speed and ETA
                                    SpeedSample sample = speedMap.get(id);
                                    if (sample == null) {
                                        sample = new SpeedSample();
                                        sample.lastBytes = dlBytes;
                                        sample.lastTimestamp = now;
                                        speedMap.put(id, sample);
                                    } else {
                                        long timeDiff = now - sample.lastTimestamp;
                                        if (timeDiff >= 800) {
                                            long byteDiff = dlBytes - sample.lastBytes;
                                            if (byteDiff >= 0) {
                                                sample.currentSpeedBps = (double) byteDiff / (timeDiff / 1000.0);
                                            }
                                            sample.lastBytes = dlBytes;
                                            sample.lastTimestamp = now;
                                        }
                                    }
                                    active.speedBps = sample.currentSpeedBps;
                                    if (active.speedBps > 1024 && totalBytes > dlBytes) {
                                        active.etaSeconds = (long) ((totalBytes - dlBytes) / active.speedBps);
                                    } else {
                                        active.etaSeconds = -1L;
                                    }

                                    items.add(0, active);
                                }
                            }
                        }
                        c.close();
                    }
                }
            } catch (Exception ignored) {}

            hasActiveDownloads = activeFound;

            // Sort completed items by newest first
            Collections.sort(items, (a, b) -> {
                if (a.status != b.status) return Integer.compare(b.status, a.status);
                return Long.compare(b.dateModifiedMs, a.dateModifiedMs);
            });

            runOnUiThread(() -> {
                loadingBar.setVisibility(View.GONE);
                renderItems(items);

                // Auto-refresh polling if any downloads are in progress
                autoRefreshHandler.removeCallbacksAndMessages(null);
                if (hasActiveDownloads) {
                    autoRefreshHandler.postDelayed(DownloadsActivity.this::loadDownloads, 1200);
                }
            });
        }).start();
    }

    private void loadDownloadsSilently() {
        if (isFinishing()) return;
        new Thread(() -> {
            boolean activeFound = TorrentDownloadManager.get().hasActiveDownloads();
            long now = System.currentTimeMillis();
            try {
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    DownloadManager.Query q = new DownloadManager.Query();
                    Cursor c = dm.query(q);
                    if (c != null) {
                        int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        while (c.moveToNext()) {
                            int st = statusIdx >= 0 ? c.getInt(statusIdx) : 0;
                            if (st == DownloadManager.STATUS_RUNNING || st == DownloadManager.STATUS_PAUSED || st == DownloadManager.STATUS_PENDING) {
                                activeFound = true;
                                break;
                            }
                        }
                        c.close();
                    }
                }
            } catch (Exception ignored) {}

            if (activeFound) {
                runOnUiThread(this::loadDownloads);
            }
        }).start();
    }

    private void renderItems(List<DownloadItem> items) {
        listContainer.removeAllViews();
        if (items.isEmpty()) {
            tvEmptyState.setVisibility(View.VISIBLE);
            return;
        }
        tvEmptyState.setVisibility(View.GONE);

        boolean tv = UiHelper.isTv(this);

        for (final DownloadItem item : items) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 12), UiHelper.dp(this, 16), UiHelper.dp(this, 12));

            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.parseColor("#161113"));
            cardBg.setCornerRadius(UiHelper.dp(this, 10));
            cardBg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E191C"));
            card.setBackground(cardBg);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
            card.setLayoutParams(clp);

            // Row 1: Title + Status Badge
            LinearLayout row1 = new LinearLayout(this);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            row1.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvItemTitle = new TextView(this);
            tvItemTitle.setText(item.title);
            PlayerIcons.setStartIcon(tvItemTitle, PlayerIcons.FILM, 16, PlayerIcons.ICON_LIGHT_RED);
            tvItemTitle.setTextColor(Color.WHITE);
            tvItemTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            tvItemTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvItemTitle.setSingleLine(true);
            tvItemTitle.setEllipsize(TextUtils.TruncateAt.END);
            row1.addView(tvItemTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvStatusBadge = new TextView(this);
            if (item.status == 1) {
                tvStatusBadge.setText(item.progressPercent + "%");
                tvStatusBadge.setTextColor(Color.parseColor("#FFA000"));
            } else {
                tvStatusBadge.setText("Ready to Play Offline");
                tvStatusBadge.setTextColor(Color.parseColor("#4CAF50"));
            }
            tvStatusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tvStatusBadge.setTypeface(Typeface.DEFAULT_BOLD);
            row1.addView(tvStatusBadge);

            card.addView(row1);

            // Row 2: Metadata (Size + Speed + ETA + Date)
            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            row2.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 8));

            TextView tvMeta = new TextView(this);
            if (item.status == 1) {
                String speedStr = formatSpeed(item.speedBps);
                String etaStr = formatEta(item.etaSeconds);
                String dlStr = formatBytes(item.downloadedBytes);
                String totStr = formatBytes(item.sizeBytes);
                tvMeta.setText(speedStr + "   •   ETA: " + etaStr + "   •   " + dlStr + " / " + totStr);
                tvMeta.setTextColor(Color.parseColor("#FFD54F"));
            } else {
                String sizeStr = formatBytes(item.sizeBytes);
                String dateStr = new SimpleDateFormat("MMM dd, yyyy  HH:mm", Locale.getDefault()).format(new Date(item.dateModifiedMs));
                tvMeta.setText(sizeStr + "   •   " + dateStr);
                tvMeta.setTextColor(Color.parseColor("#8E9EB5"));
            }
            tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            row2.addView(tvMeta);

            card.addView(row2);

            // If downloading, show progress bar
            if (item.status == 1) {
                ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(100);
                pb.setProgress(item.progressPercent);
                LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 6));
                pblp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
                card.addView(pb, pblp);
            }

            // Row 3: Action Buttons (Wrapped in HorizontalScrollView for mobile friendly touch & remote)
            HorizontalScrollView actScroll = new HorizontalScrollView(this);
            actScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout actionsRow = new LinearLayout(this);
            actionsRow.setOrientation(LinearLayout.HORIZONTAL);
            actionsRow.setGravity(tv ? Gravity.END : Gravity.CENTER_VERTICAL);

            if (item.status == 0 && item.file != null && item.file.exists()) {
                TextView btnPlay = UiHelper.createPillButton(this, "▶  Play Offline");
                btnPlay.setOnClickListener(v -> playOfflineVideo(item.file, item.title));
                actionsRow.addView(btnPlay);

                TextView btnOpenExt = UiHelper.createPillButton(this, "↗  External Player");
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
                btnOpenExt.setLayoutParams(elp);
                btnOpenExt.setOnClickListener(v -> openExternalPlayer(item.file));
                actionsRow.addView(btnOpenExt);

                TextView btnDelete = UiHelper.createPillButton(this, "Delete");
                PlayerIcons.setStartIcon(btnDelete, PlayerIcons.TRASH, 14, PlayerIcons.ICON_LIGHT_RED);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
                btnDelete.setLayoutParams(dlp);
                btnDelete.setOnClickListener(v -> confirmDelete(item.file));
                actionsRow.addView(btnDelete);
            } else if (item.status == 1) {
                TextView btnCancel = UiHelper.createPillButton(this, "Cancel Download");
        PlayerIcons.setStartIcon(btnCancel, PlayerIcons.CLOSE, 14, PlayerIcons.ICON_LIGHT_RED);
                btnCancel.setOnClickListener(v -> {
                    if (item.torrentTaskId != null) {
                        TorrentDownloadManager.get().cancelDownload(item.torrentTaskId);
                    } else if (item.downloadManagerId > 0) {
                        DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                        if (dm != null) dm.remove(item.downloadManagerId);
                        speedMap.remove(item.downloadManagerId);
                    }
                    loadDownloads();
                });
                actionsRow.addView(btnCancel);
            }

            actScroll.addView(actionsRow);
            card.addView(actScroll);

            // Remote focus highlights
            card.setFocusable(false);
            card.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

            listContainer.addView(card);
        }
    }

    private void playOfflineVideo(File file, String title) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show();
            return;
        }

        Intent it = new Intent(this, PlayerActivity.class);
        ArrayList<String> urls = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        urls.add(file.getAbsolutePath());
        names.add(title + " [Offline]");
        it.putStringArrayListExtra("urls", urls);
        it.putStringArrayListExtra("names", names);
        it.putExtra("index", 0);
        it.putExtra("title", title);
        startActivity(it);
    }

    private void openExternalPlayer(File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            StrictMode.VmPolicy.Builder builder = new StrictMode.VmPolicy.Builder();
            StrictMode.setVmPolicy(builder.build());

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.fromFile(file), "video/*");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(intent, "Play with"));
        } catch (Exception e) {
            Toast.makeText(this, "Unable to open external player: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete(final File file) {
        if (file == null || !file.exists()) return;

        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Delete Download")
                .setMessage("Are you sure you want to delete:\n\n" + file.getName() + "?")
                .setPositiveButton("Delete", (dialog, which) -> {
                    boolean ok = file.delete();
                    if (ok) {
                        Toast.makeText(DownloadsActivity.this, "Deleted: " + file.getName(), Toast.LENGTH_SHORT).show();
                        loadDownloads();
                    } else {
                        Toast.makeText(DownloadsActivity.this, "Failed to delete file", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private boolean isVideoFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi") 
                || lower.endsWith(".mov") || lower.endsWith(".ts") || lower.endsWith(".webm")
                || lower.endsWith(".m4v");
    }

    private String cleanFileName(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base.replace('_', ' ').trim();
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        char pre = "KMGTPE".charAt(exp - 1);
        return String.format(Locale.ROOT, "%.1f %sB", bytes / Math.pow(1024, exp), pre);
    }

    private static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec <= 0) return "0 KB/s";
        if (bytesPerSec < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSec / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
    }

    private static String formatEta(long seconds) {
        if (seconds <= 0) return "--";
        if (seconds < 60) return seconds + "s";
        long mins = seconds / 60;
        long secs = seconds % 60;
        if (mins < 60) return String.format(Locale.ROOT, "%02dm %02ds", mins, secs);
        long hours = mins / 60;
        mins = mins % 60;
        return String.format(Locale.ROOT, "%02dh %02dm", hours, mins);
    }

    @Override
    public void onBackPressed() {
        finish();
        overridePendingTransition(0, 0);
    }
}
