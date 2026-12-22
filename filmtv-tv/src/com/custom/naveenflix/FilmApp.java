package com.custom.naveenflix;

import android.app.Application;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.text.TextUtils;
import java.util.UUID;

/**
 * Application state holding device identity and local proxy lifecycle.
 * Upstream API and CDN signing secrets are kept strictly on the backend server.
 */
public class FilmApp extends Application {
    private static final String PREFS = "naveenflix_prefs";

    private static FilmApp instance;
    private String deviceId;

    public static FilmApp get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        System.setProperty("java.net.preferIPv4Stack", "true");
        System.setProperty("java.net.preferIPv6Addresses", "false");
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(Ipv4SslSocketFactory.get());
        instance = this;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        deviceId = sp.getString("device_id", "");
        if (TextUtils.isEmpty(deviceId)) {
            String aid = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
            deviceId = !TextUtils.isEmpty(aid) ? aid : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            sp.edit().putString("device_id", deviceId).apply();
        }

        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            private int startedCount = 0;

            @Override public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {}

            @Override
            public void onActivityStarted(android.app.Activity a) {
                startedCount++;
            }

            @Override public void onActivityResumed(android.app.Activity a) {}
            @Override public void onActivityPaused(android.app.Activity a) {}

            @Override
            public void onActivityStopped(android.app.Activity a) {
                startedCount--;
                if (startedCount <= 0) {
                    startedCount = 0;
                    TorrServerManager.get().stopEngineIfNotDownloading();
                }
            }

            @Override public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
            @Override public void onActivityDestroyed(android.app.Activity a) {}
        });
    }

    public String getDevId() {
        return deviceId;
    }

    public int getProxyPort() {
        return LocalRangeProxy.get().ensureStarted();
    }
}
