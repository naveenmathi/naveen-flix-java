package com.custom.naveenflix;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TelemetryManager {
    private static final String TAG = "NaveenFlix";
    private static final String PREFS = "naveenflix_telemetry";
    private static final String KEY_QUEUE = "pending_reports_v1";
    private static final String KEY_FAIL_COUNT = "failure_count";
    private static final long TTL_MS = 14L * 24L * 60L * 60L * 1000L;
    private static final TelemetryManager INSTANCE = new TelemetryManager();

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private long sessionStartElapsedMs = 0L;

    private TelemetryManager() {}

    public static TelemetryManager get() {
        return INSTANCE;
    }

    public synchronized void markAppForeground() {
        if (sessionStartElapsedMs <= 0L) {
            sessionStartElapsedMs = SystemClock.elapsedRealtime();
        }
    }

    public void reportVideoLoadFailure(final Context ctx, final String title, final int vodId,
                                       final int epIndex, final String streamInfo, final String reason) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        exec.execute(() -> {
            try {
                SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                int failCount = sp.getInt(KEY_FAIL_COUNT, 0) + 1;
                sp.edit().putInt(KEY_FAIL_COUNT, failCount).apply();

                JSONObject dump = buildBaseMeta(appCtx);
                dump.put("eventType", "load_failure");
                dump.put("title", title != null ? title : "");
                dump.put("vodId", vodId);
                dump.put("epIndex", epIndex);
                dump.put("streamInfo", sanitizeText(streamInfo != null ? streamInfo : ""));
                dump.put("reason", reason != null ? reason : "timeout");
                dump.put("logs", sanitizeText(collectRecentLogs()));

                JSONObject rec = new JSONObject();
                rec.put("ts", System.currentTimeMillis());
                rec.put("eventType", "load_failure");
                rec.put("title", title != null ? title : "");
                rec.put("usageSeconds", consumeUsageSecondsLocked());
                rec.put("failureCount", failCount);
                rec.put("osVersion", dump.optString("osVersion", ""));
                rec.put("appVersion", dump.optString("appVersion", ""));
                rec.put("deviceModel", dump.optString("deviceModel", ""));
                rec.put("errorDump", dump);

                enqueueAndFlushLocked(appCtx, rec);
                Log.w(TAG, "TELEMETRY_LOAD_FAILURE queued title=" + title + " reason=" + reason);
            } catch (Throwable t) {
                Log.w(TAG, "Telemetry failure report err=" + t.getMessage());
            }
        });
    }

    public void flushUsageAndSync(final Context ctx, final boolean recordUsageSession) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        exec.execute(() -> {
            try {
                long usageSec = recordUsageSession ? consumeUsageSecondsLocked() : 0L;
                SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                int failCount = sp.getInt(KEY_FAIL_COUNT, 0);
                JSONObject rec = null;
                if (usageSec >= 5L || failCount > 0) {
                    JSONObject dump = buildBaseMeta(appCtx);
                    dump.put("eventType", "usage");
                    dump.put("usageSeconds", usageSec);
                    dump.put("failureCount", failCount);
                    rec = new JSONObject();
                    rec.put("ts", System.currentTimeMillis());
                    rec.put("eventType", "usage");
                    rec.put("title", "");
                    rec.put("usageSeconds", usageSec);
                    rec.put("failureCount", failCount);
                    rec.put("osVersion", dump.optString("osVersion", ""));
                    rec.put("appVersion", dump.optString("appVersion", ""));
                    rec.put("deviceModel", dump.optString("deviceModel", ""));
                    rec.put("errorDump", dump);
                }
                enqueueAndFlushLocked(appCtx, rec);
            } catch (Throwable ignored) {}
        });
    }

    private synchronized long consumeUsageSecondsLocked() {
        long now = SystemClock.elapsedRealtime();
        if (sessionStartElapsedMs <= 0L) {
            sessionStartElapsedMs = now;
            return 0L;
        }
        long sec = Math.max(0L, (now - sessionStartElapsedMs) / 1000L);
        sessionStartElapsedMs = now;
        return sec;
    }

    private synchronized void enqueueAndFlushLocked(Context ctx, JSONObject newRec) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long cutoff = System.currentTimeMillis() - TTL_MS;
        JSONArray queue = new JSONArray();
        try {
            JSONArray old = new JSONArray(sp.getString(KEY_QUEUE, "[]"));
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.optJSONObject(i);
                if (o != null && o.optLong("ts", 0L) >= cutoff) {
                    queue.put(o);
                }
            }
        } catch (Throwable ignored) {}

        if (newRec != null) {
            queue.put(newRec);
        }
        while (queue.length() > 50) {
            JSONArray trimmed = new JSONArray();
            for (int i = 1; i < queue.length(); i++) trimmed.put(queue.opt(i));
            queue = trimmed;
        }
        sp.edit().putString(KEY_QUEUE, queue.toString()).apply();

        if (queue.length() == 0 || !BackendApiClient.get().isApproved(ctx)) return;
        try {
            BackendApiClient.get().postTelemetry(ctx, queue);
            sp.edit().putString(KEY_QUEUE, "[]").putInt(KEY_FAIL_COUNT, 0).apply();
            Log.i(TAG, "TELEMETRY_SYNCED count=" + queue.length());
        } catch (Throwable t) {
            Log.w(TAG, "TELEMETRY_SYNC_DEFERRED err=" + t.getMessage());
        }
    }

    private static JSONObject buildBaseMeta(Context ctx) {
        JSONObject o = new JSONObject();
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
            o.put("timeUtc", sdf.format(new Date()));
            BackendApiClient.AuthUser ui = BackendApiClient.get().getCurrentUser(ctx);
            o.put("userId", ui != null ? ui.id : "");
            o.put("userEmail", ui != null ? ui.email : "");
            o.put("userName", ui != null ? ui.name : "");
            o.put("osVersion", "Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
            o.put("deviceModel", Build.MANUFACTURER + " " + Build.MODEL);
            o.put("isTv", UiHelper.isTv(ctx));
            String appVer = "";
            try {
                PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
                appVer = pi.versionName + " (" + AppConfigManager.getCurrentVersionCode(ctx) + ")";
            } catch (Throwable ignored) {}
            o.put("appVersion", appVer);
            o.put("preferredLang", BackendApiClient.get().getPreferredLanguage(ctx));
            o.put("network", getNetworkInfo(ctx));
        } catch (Throwable ignored) {}
        return o;
    }

    private static String getNetworkInfo(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "unknown";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network net = cm.getActiveNetwork();
                if (net == null) return "offline";
                NetworkCapabilities nc = cm.getNetworkCapabilities(net);
                String type = "other";
                if (nc != null) {
                    if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) type = "wifi";
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) type = "cellular";
                    else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) type = "ethernet";
                }
                LinkProperties lp = cm.getLinkProperties(net);
                StringBuilder dns = new StringBuilder();
                if (lp != null && lp.getDnsServers() != null) {
                    for (InetAddress a : lp.getDnsServers()) {
                        if (dns.length() > 0) dns.append(",");
                        dns.append(a.getHostAddress());
                    }
                }
                return type + (dns.length() > 0 ? (" dns=[" + dns + "]") : "");
            }
        } catch (Throwable ignored) {}
        return "unknown";
    }

    private static String sanitizeText(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String s = raw.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._-]+", "$1[REDACTED]");
        s = s.replaceAll("(?i)([?&](?:token|sig|sign|key|auth|pass|secret|cookie)=)[^&\\s]+", "$1[REDACTED]");
        s = s.replaceAll("(?i)(Authorization\\s*[:=]\\s*)[^\\r\\n]+", "$1[REDACTED]");
        return s;
    }

    private static String collectRecentLogs() {
        StringBuilder sb = new StringBuilder();
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{
                    "logcat", "-d", "-t", "100",
                    "NaveenFlix:I", "LocalRangeProxy:W", "BackendApiClient:W", "MediaPlayer:E", "AndroidRuntime:E", "*:S"
            });
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sb.length() + line.length() > 24000) break;
                    sb.append(line).append('\n');
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
        return TextUtils.isEmpty(sb.toString()) ? "" : sb.toString();
    }
}
