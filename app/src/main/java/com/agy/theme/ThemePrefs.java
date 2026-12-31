package com.agy.theme;

import android.content.Context;

/** Persists theme mode and the independent Android UI style. */
public final class ThemePrefs {

    private static final String PREFS = "agy_prefs";
    private static final String KEY_MODE = "theme_mode_v3";
    private static final String KEY_UI_STYLE = "ui_style_v1";

    private ThemePrefs() {
    }

    public static int load(Context appContext) {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_MODE, ThemeColors.MODE_SYSTEM);
    }

    public static void save(Context appContext, int mode) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_MODE, mode).apply();
    }

    public static String normalizeUiStyle(String value) {
        return "upstream".equals(value) || "repo".equals(value) ? value : "official";
    }

    public static String loadUiStyle(Context appContext) {
        return normalizeUiStyle(appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_UI_STYLE, "official"));
    }

    public static void saveUiStyle(Context appContext, String value) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_UI_STYLE, normalizeUiStyle(value)).apply();
    }
}
