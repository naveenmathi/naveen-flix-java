package com.custom.naveenflix;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.text.TextUtils;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Manages configurable download storage directory across internal and external USB/SD volumes.
 */
public final class DownloadConfig {
    private static final String PREFS_NAME = "naveenflix_prefs";
    private static final String KEY_DOWNLOAD_DIR = "download_dir_path";

    private DownloadConfig() {}

    public static File getDownloadDir(Context context) {
        if (context == null) {
            return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NaveenFlix");
        }
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String customPath = sp.getString(KEY_DOWNLOAD_DIR, null);
        if (!TextUtils.isEmpty(customPath)) {
            File custom = new File(customPath);
            if (custom.exists() || custom.mkdirs()) {
                return custom;
            }
        }
        File def = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NaveenFlix");
        if (!def.exists()) def.mkdirs();
        return def;
    }

    public static void setDownloadDir(Context context, String path) {
        if (context == null || TextUtils.isEmpty(path)) return;
        File dir = new File(path);
        if (!dir.exists()) dir.mkdirs();
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DOWNLOAD_DIR, dir.getAbsolutePath())
                .apply();
    }

    public static List<File> getAvailableStorageLocations(Context context) {
        List<File> list = new ArrayList<>();
        // Default 1: Downloads/NaveenFlix
        File def1 = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "NaveenFlix");
        list.add(def1);

        // Default 2: Movies/NaveenFlix
        File def2 = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "NaveenFlix");
        list.add(def2);

        // External storage volumes (SD cards, USB drives)
        try {
            File[] extDirs = context.getExternalFilesDirs(null);
            if (extDirs != null) {
                for (File f : extDirs) {
                    if (f != null) {
                        File vol = f;
                        while (vol != null && vol.getParentFile() != null 
                                && !vol.getParentFile().getAbsolutePath().equals("/storage") 
                                && !vol.getParentFile().getAbsolutePath().equals("/mnt")) {
                            vol = vol.getParentFile();
                        }
                        if (vol != null && !vol.getAbsolutePath().contains("emulated")) {
                            File usbNf = new File(vol, "NaveenFlix");
                            if (!list.contains(usbNf)) list.add(usbNf);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Check /storage directly for mounted drives
        try {
            File storageRoot = new File("/storage");
            if (storageRoot.exists() && storageRoot.isDirectory()) {
                File[] subs = storageRoot.listFiles();
                if (subs != null) {
                    for (File s : subs) {
                        if (s.isDirectory() && !s.getName().equals("emulated") && !s.getName().equals("self")) {
                            File cand = new File(s, "NaveenFlix");
                            if (!list.contains(cand)) list.add(cand);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        return list;
    }
}
