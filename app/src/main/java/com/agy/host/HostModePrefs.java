package com.agy.host;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import com.agy.util.AtomicFileWriter;
import com.agy.util.IoUtil;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;

/**
 * Persists Companion Host Mode state (headless native dashboard without WebView)
 * and synchronizes {@code userSettings.remoteControlEnabled} and
 * {@code userSettings.remoteControlHostname} inside {@code ~/.gemini/config/config.json}.
 */
public final class HostModePrefs {

    private static final String TAG = "HostModePrefs";
    private static final String PREFS_NAME = "agy_host_mode_prefs";
    private static final String KEY_COMPANION_HOST_MODE = "companion_host_mode";

    public static final String OFFICIAL_ANDROID_APP_PKG = "com.google.android.apps.antigravity";

    private HostModePrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isCompanionHostMode(Context context) {
        if (context == null) return false;
        try {
            return prefs(context).getBoolean(KEY_COMPANION_HOST_MODE, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void setCompanionHostMode(Context context, boolean enabled, boolean syncRemoteSetting) {
        setCompanionHostMode(context, enabled, syncRemoteSetting, null);
    }

    public static void setCompanionHostMode(Context context, boolean enabled,
                                            boolean syncRemoteSetting, String optionalHostname) {
        if (context == null) return;
        try {
            prefs(context).edit().putBoolean(KEY_COMPANION_HOST_MODE, enabled).apply();
        } catch (Throwable ignored) {
        }
        if (syncRemoteSetting) {
            updateRemoteControlConfig(context, enabled, optionalHostname);
        } else if (optionalHostname != null && !optionalHostname.trim().isEmpty()) {
            setRemoteControlHostname(context, optionalHostname);
        }
    }

    private static void updateRemoteControlConfig(Context context, boolean enabled, String optionalHostname) {
        if (context == null) return;
        try {
            File cfg = configJsonFile(context);
            File parent = cfg.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONObject root = readConfigRoot(context);
            JSONObject us = root.optJSONObject("userSettings");
            if (us == null) {
                us = new JSONObject();
                root.put("userSettings", us);
            }
            us.put("remoteControlEnabled", enabled);
            String cleanName = sanitizeHostname(optionalHostname);
            if (!cleanName.isEmpty()) {
                us.put("remoteControlHostname", cleanName);
            } else if (us.optString("remoteControlHostname", "").trim().isEmpty()) {
                us.put("remoteControlHostname", defaultHostname());
            }
            AtomicFileWriter.writeText(cfg, root.toString(2) + "\n");
        } catch (Throwable t) {
            Log.w(TAG, "updateRemoteControlConfig failed: " + t.getMessage());
        }
    }

    public static File configJsonFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), ".gemini/config/config.json");
    }

    public static JSONObject readConfigRoot(Context context) {
        File cfg = configJsonFile(context);
        if (cfg.isFile() && cfg.length() > 0) {
            try (FileInputStream in = new FileInputStream(cfg)) {
                String raw = IoUtil.readAll(in, "UTF-8").trim();
                if (!raw.isEmpty()) {
                    return new JSONObject(raw);
                }
            } catch (Throwable ignored) {
            }
        }
        return new JSONObject();
    }

    public static boolean isRemoteControlEnabled(Context context) {
        if (context == null) return false;
        try {
            JSONObject root = readConfigRoot(context);
            JSONObject us = root.optJSONObject("userSettings");
            return us != null && us.optBoolean("remoteControlEnabled", false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String getRemoteControlHostname(Context context) {
        if (context == null) return defaultHostname();
        try {
            JSONObject root = readConfigRoot(context);
            JSONObject us = root.optJSONObject("userSettings");
            if (us != null) {
                String name = sanitizeHostname(us.optString("remoteControlHostname", ""));
                if (!name.isEmpty()) {
                    return name;
                }
            }
        } catch (Throwable ignored) {
        }
        return defaultHostname();
    }

    public static boolean setRemoteControlEnabled(Context context, boolean enabled) {
        if (context == null) return false;
        try {
            File cfg = configJsonFile(context);
            File parent = cfg.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONObject root = readConfigRoot(context);
            JSONObject us = root.optJSONObject("userSettings");
            if (us == null) {
                us = new JSONObject();
                root.put("userSettings", us);
            }
            us.put("remoteControlEnabled", enabled);
            if (us.optString("remoteControlHostname", "").trim().isEmpty()) {
                us.put("remoteControlHostname", defaultHostname());
            }
            AtomicFileWriter.writeText(cfg, root.toString(2) + "\n");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "setRemoteControlEnabled failed: " + t.getMessage());
            return false;
        }
    }

    public static String setRemoteControlHostname(Context context, String rawHostname) {
        String clean = sanitizeHostname(rawHostname);
        if (clean.isEmpty()) {
            clean = defaultHostname();
        }
        if (context == null) return clean;
        try {
            File cfg = configJsonFile(context);
            File parent = cfg.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONObject root = readConfigRoot(context);
            JSONObject us = root.optJSONObject("userSettings");
            if (us == null) {
                us = new JSONObject();
                root.put("userSettings", us);
            }
            us.put("remoteControlHostname", clean);
            AtomicFileWriter.writeText(cfg, root.toString(2) + "\n");
        } catch (Throwable t) {
            Log.w(TAG, "setRemoteControlHostname failed: " + t.getMessage());
        }
        return clean;
    }

    public static String sanitizeHostname(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        String trimmed = raw.trim();
        for (int i = 0; i < trimmed.length() && sb.length() < 48; i++) {
            char c = trimmed.charAt(i);
            if (c >= 0x20 && c != 0x7F && c != '"' && c != '\\') {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    public static String defaultHostname() {
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        if (!model.isEmpty()) {
            String slug = model.toLowerCase(Locale.US)
                    .replaceAll("[^a-z0-9]+", "-")
                    .replaceAll("(^-+|-+$)", "");
            if (!slug.isEmpty()) {
                return slug + "-android";
            }
        }
        return "android-local-host";
    }
}
