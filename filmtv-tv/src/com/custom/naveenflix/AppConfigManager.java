package com.custom.naveenflix;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Fetches remote discovery config (placeholder endpoints in public showcase),
 * caches it locally, routes API calls to the active backend URL, and handles in-app APK updates.
 */
public final class AppConfigManager {
    private static final String TAG = "AppConfigManager";
    private static final String PREFS = "naveenflix_discovery";
    private static final String KEY_CACHED_JSON = "cached_config_json";

    // Static, non-changing discovery endpoints
    private static final String[] CONFIG_URLS = new String[]{
        "https://config.example.com/app/config.json"
    };

    // Fallback backend URL if device starts offline before first config fetch
    private static final String FALLBACK_API_BASE_URL = "https://api.example.com";

    public static class RemoteConfig {
        public int latestVersionCode = 0;
        public String latestVersionName = "";
        public int minSupportedVersionCode = 0;
        public boolean forceUpdate = false;
        public String apkUrl = "";
        public String changelog = "";
        public String apiBaseUrl = FALLBACK_API_BASE_URL;
        public final List<String> apiBackupUrls = new ArrayList<String>();
        public String tamilMvBaseUrl = "https://catalog-provider.example.com";
        public boolean maintenanceMode = false;
        public String noticeMessage = "";
    }

    private static AppConfigManager instance;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private volatile RemoteConfig currentConfig;
    private volatile boolean fetchedThisSession = false;

    private AppConfigManager() {}

    public static synchronized AppConfigManager get() {
        if (instance == null) {
            instance = new AppConfigManager();
        }
        return instance;
    }

    public synchronized RemoteConfig getConfig(Context ctx) {
        if (currentConfig != null) return currentConfig;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cached = sp.getString(KEY_CACHED_JSON, "");
        if (!TextUtils.isEmpty(cached)) {
            try {
                currentConfig = parseConfig(cached);
                return currentConfig;
            } catch (Throwable ignored) {}
        }
        currentConfig = new RemoteConfig();
        return currentConfig;
    }

    public String getApiBaseUrl(Context ctx) {
        RemoteConfig cfg = getConfig(ctx);
        if (!TextUtils.isEmpty(cfg.apiBaseUrl)) {
            return cfg.apiBaseUrl.replaceAll("/+$", "");
        }
        return FALLBACK_API_BASE_URL;
    }

    public interface ConfigCallback {
        void onResult(RemoteConfig cfg, boolean fromNetwork);
    }

    public void refreshAsync(final Context ctx, final boolean forceNetwork, final ConfigCallback callback) {
        final Context appCtx = ctx.getApplicationContext();
        if (fetchedThisSession && !forceNetwork && currentConfig != null) {
            if (callback != null) callback.onResult(currentConfig, false);
            return;
        }
        exec.execute(() -> {
            RemoteConfig fetched = null;
            for (String url : CONFIG_URLS) {
                if (TextUtils.isEmpty(url) || url.contains("YOUR_GITHUB_USER")) continue;
                try {
                    String raw = httpGet(url);
                    if (!TextUtils.isEmpty(raw) && raw.trim().startsWith("{")) {
                        fetched = parseConfig(raw);
                        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                                .edit().putString(KEY_CACHED_JSON, raw).apply();
                        currentConfig = fetched;
                        fetchedThisSession = true;
                        break;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Config fetch failed for " + url + ": " + t.getMessage());
                }
            }
            RemoteConfig finalCfg = fetched != null ? fetched : getConfig(appCtx);
            if (callback != null) {
                callback.onResult(finalCfg, fetched != null);
            }
        });
    }

    private static RemoteConfig parseConfig(String raw) throws Exception {
        JSONObject o = new JSONObject(raw);
        RemoteConfig c = new RemoteConfig();
        c.latestVersionCode = o.optInt("latestVersionCode", 0);
        c.latestVersionName = o.optString("latestVersionName", "");
        c.minSupportedVersionCode = o.optInt("minSupportedVersionCode", 0);
        c.forceUpdate = o.optBoolean("forceUpdate", false);
        c.apkUrl = o.optString("apkUrl", "");
        c.changelog = o.optString("changelog", "");
        String base = o.optString("apiBaseUrl", FALLBACK_API_BASE_URL).trim();
        if (!TextUtils.isEmpty(base)) {
            c.apiBaseUrl = base.replaceAll("/+$", "");
        }
        JSONArray backups = o.optJSONArray("apiBackupUrls");
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i, "").trim();
                if (!TextUtils.isEmpty(b)) c.apiBackupUrls.add(b.replaceAll("/+$", ""));
            }
        }
        String tmv = o.optString("tamilMvBaseUrl", "").trim();
        if (!TextUtils.isEmpty(tmv)) {
            c.tamilMvBaseUrl = tmv.replaceAll("/+$", "");
        }
        c.maintenanceMode = o.optBoolean("maintenanceMode", false);
        c.noticeMessage = o.optString("noticeMessage", "");
        return c;
    }

    public static int getCurrentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public static String getCurrentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return !TextUtils.isEmpty(pi.versionName) ? pi.versionName : "1.0";
        } catch (Throwable ignored) {
            return "1.0";
        }
    }

    public static boolean isUpdateAvailable(Context ctx, RemoteConfig cfg) {
        return cfg != null && cfg.latestVersionCode > getCurrentVersionCode(ctx) && !TextUtils.isEmpty(cfg.apkUrl);
    }

    public static boolean isUpdateMandatory(Context ctx, RemoteConfig cfg) {
        if (cfg == null) return false;
        int cur = getCurrentVersionCode(ctx);
        return isUpdateAvailable(ctx, cfg) && (cfg.forceUpdate || (cfg.minSupportedVersionCode > 0 && cur < cfg.minSupportedVersionCode));
    }

    public static void showUpdateDialog(final Activity activity, final RemoteConfig cfg) {
        if (activity == null || activity.isFinishing() || cfg == null) return;
        final boolean mandatory = isUpdateMandatory(activity, cfg);

        final Dialog dlg = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCancelable(!mandatory);
        dlg.setCanceledOnTouchOutside(!mandatory);

        FrameLayout fl = new FrameLayout(activity);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        if (!mandatory) {
            fl.setOnClickListener(v -> dlg.dismiss());
        }

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(activity, 24), UiHelper.dp(activity, 22), UiHelper.dp(activity, 24), UiHelper.dp(activity, 22));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#140E10"));
        bg.setCornerRadius(UiHelper.dp(activity, 14));
        bg.setStroke(UiHelper.dp(activity, 1), Color.parseColor("#35181C"));
        box.setBackground(bg);
        box.setOnClickListener(v -> {});

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("⬆  Update Available (v" + cfg.latestVersionName + ")");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tvTitle);

        TextView tvMeta = new TextView(activity);
        tvMeta.setText("Installed: v" + getCurrentVersionName(activity) + "  •  New: v" + cfg.latestVersionName);
        tvMeta.setTextColor(Color.parseColor("#FF483E"));
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvMeta.setPadding(0, UiHelper.dp(activity, 4), 0, UiHelper.dp(activity, 12));
        box.addView(tvMeta);

        if (!TextUtils.isEmpty(cfg.changelog)) {
            TextView tvLog = new TextView(activity);
            tvLog.setText(cfg.changelog);
            tvLog.setTextColor(Color.parseColor("#CBD5E1"));
            tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tvLog.setLineSpacing(UiHelper.dp(activity, 3), 1f);
            tvLog.setPadding(0, 0, 0, UiHelper.dp(activity, 16));
            box.addView(tvLog);
        }

        final ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(activity, 6));
        pblp.setMargins(0, 0, 0, UiHelper.dp(activity, 8));
        box.addView(pb, pblp);

        final TextView tvProgress = new TextView(activity);
        tvProgress.setTextColor(Color.parseColor("#94A3B8"));
        tvProgress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvProgress.setVisibility(android.view.View.GONE);
        tvProgress.setPadding(0, 0, 0, UiHelper.dp(activity, 10));
        box.addView(tvProgress);

        final TextView btnUpdate = UiHelper.createPrimaryPlayButton(activity, "Download & Install Update");
        PlayerIcons.setStartIcon(btnUpdate, PlayerIcons.DOWNLOAD, 16, android.graphics.Color.WHITE);
        btnUpdate.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnUpdate.setOnClickListener(v -> {
            btnUpdate.setEnabled(false);
            pb.setVisibility(android.view.View.VISIBLE);
            tvProgress.setVisibility(android.view.View.VISIBLE);
            tvProgress.setText("Downloading APK...");
            downloadAndInstallApk(activity, cfg.apkUrl, pb, tvProgress, btnUpdate);
        });
        box.addView(btnUpdate);

        TextView btnBrowser = UiHelper.createPillButton(activity, "Open Download Link in Browser");
        PlayerIcons.setStartIcon(btnBrowser, PlayerIcons.GLOBE, 16, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, UiHelper.dp(activity, 8), 0, 0);
        btnBrowser.setLayoutParams(blp);
        btnBrowser.setOnClickListener(v -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cfg.apkUrl)));
            } catch (Throwable t) {
                Toast.makeText(activity, "No browser found", Toast.LENGTH_SHORT).show();
            }
        });
        box.addView(btnBrowser);

        if (!mandatory) {
            TextView btnLater = UiHelper.createPillButton(activity, "Later");
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.setMargins(0, UiHelper.dp(activity, 8), 0, 0);
            btnLater.setLayoutParams(llp);
            btnLater.setOnClickListener(v -> dlg.dismiss());
            box.addView(btnLater);
        }

        int maxW = activity.getResources().getDisplayMetrics().widthPixels - UiHelper.dp(activity, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(activity, 430));
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnUpdate.requestFocus();
    }

    private static void downloadAndInstallApk(
            final Activity activity,
            final String apkUrl,
            final ProgressBar pb,
            final TextView tvProgress,
            final TextView btnUpdate) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            tvProgress.setVisibility(android.view.View.VISIBLE);
            tvProgress.setText("Allow 'Install unknown apps' for NaveenFlix, then tap Update again.");
            Toast.makeText(activity, "Allow 'Install unknown apps' for NaveenFlix, then tap Update again", Toast.LENGTH_LONG).show();
            try {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(permIntent);
            } catch (Throwable t) {
                Log.w(TAG, "Cannot open unknown app sources settings", t);
            }
            btnUpdate.setEnabled(true);
            return;
        }
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                File dir = new File(activity.getExternalFilesDir(null), "updates");
                if (!dir.exists()) dir.mkdirs();
                File outFile = new File(dir, "naveenflix-update.apk");
                if (outFile.exists()) outFile.delete();

                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                Ipv4SslSocketFactory.apply(conn);
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 400) {
                    throw new Exception("HTTP " + code);
                }
                long total = conn.getContentLength();
                long downloaded = 0;
                byte[] buf = new byte[32768];
                try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(outFile)) {
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        fos.write(buf, 0, n);
                        downloaded += n;
                        if (total > 0) {
                            final int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            activity.runOnUiThread(() -> {
                                pb.setProgress(pct);
                                tvProgress.setText("Downloading: " + pct + "%");
                            });
                        }
                    }
                    fos.flush();
                }

                activity.runOnUiThread(() -> {
                    tvProgress.setText("Launching installer...");
                    Uri contentUri = ApkFileProvider.getUpdateApkUri(activity, outFile);
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        activity.startActivity(install);
                    } catch (Throwable t) {
                        Toast.makeText(activity, "Allow installing unknown apps or open link in browser", Toast.LENGTH_LONG).show();
                    }
                    btnUpdate.setEnabled(true);
                });
            } catch (final Throwable t) {
                activity.runOnUiThread(() -> {
                    btnUpdate.setEnabled(true);
                    tvProgress.setText("Download failed: " + t.getMessage());
                    Toast.makeText(activity, "Update download failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        Ipv4SslSocketFactory.apply(conn);
        conn.setConnectTimeout(4500);
        conn.setReadTimeout(5500);
        conn.setUseCaches(false);
        conn.setRequestProperty("Cache-Control", "no-cache");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream is = conn.getInputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), "UTF-8");
    }
}
