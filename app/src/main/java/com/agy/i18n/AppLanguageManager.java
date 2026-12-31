package com.agy.i18n;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Persists and resolves the user's UI language preference across both the
 * upstream 31-locale Web UI (30 Google i18n bundles + Arabic via dict-ar.js)
 * and native Android overlays/notifications (7 native language buckets).
 */
public final class AppLanguageManager {

    private static final String PREFS_NAME = "agy_i18n_prefs";
    private static final String KEY_LANG_MODE = "app_language";

    private static final Map<String, String> UPSTREAM_CANONICAL;
    static {
        Map<String, String> m = new HashMap<>();
        String[] codes = {
            "ar", "bn", "cs", "de", "en", "es", "es-419", "fi", "fil", "fr",
            "hi", "id", "it", "ja", "kk", "ko", "ms", "nl", "pl", "pt-BR",
            "ro", "ru", "si", "sv", "th", "tr", "uk", "uz", "vi", "zh-CN", "zh-TW"
        };
        for (String c : codes) {
            m.put(c.toLowerCase(Locale.US), c);
        }
        UPSTREAM_CANONICAL = Collections.unmodifiableMap(m);
    }

    private AppLanguageManager() {
    }

    public static String normalizeMode(String mode) {
        if (mode == null) {
            return "auto";
        }
        String m = mode.trim().toLowerCase(Locale.US).replace('_', '-');
        if (m.isEmpty() || "auto".equals(m)) {
            return "auto";
        }
        if (UPSTREAM_CANONICAL.containsKey(m)) {
            return m;
        }
        if ("zh-hk".equals(m) || "zh-mo".equals(m) || m.contains("hant")) {
            return "zh-tw";
        }
        if (m.startsWith("zh")) {
            return "zh-cn";
        }
        if (m.startsWith("pt")) {
            return "pt-br";
        }
        if (m.startsWith("tl")) {
            return "fil";
        }
        if (m.startsWith("es-")) {
            return "es-es".equals(m) ? "es" : "es-419";
        }
        int dash = m.indexOf('-');
        if (dash > 0) {
            String base = m.substring(0, dash);
            if (UPSTREAM_CANONICAL.containsKey(base)) {
                return base;
            }
        }
        return "auto";
    }

    public static String getMode(Context context) {
        if (context == null) {
            return "auto";
        }
        try {
            SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return normalizeMode(sp.getString(KEY_LANG_MODE, "auto"));
        } catch (Throwable ignored) {
            return "auto";
        }
    }

    public static boolean setMode(Context context, String mode) {
        if (context == null) {
            return false;
        }
        String clean = normalizeMode(mode);
        try {
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LANG_MODE, clean)
                    .apply();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Returns the canonical upstream locale identifier (e.g. "pt-BR", "zh-CN",
     * "zh-TW", "es-419", "fr", "ar", "en") for window.__APP_CONFIG__.locale.
     */
    public static String resolveUpstreamLocale(Context context) {
        String mode = getMode(context);
        if (!"auto".equals(mode)) {
            String canonical = UPSTREAM_CANONICAL.get(mode);
            if (canonical != null) {
                return canonical;
            }
        }
        try {
            Locale loc = Locale.getDefault();
            String sys = loc.getLanguage();
            if (sys != null) {
                String lower = sys.trim().toLowerCase(Locale.US);
                String country = loc.getCountry() != null ? loc.getCountry().trim().toUpperCase(Locale.US) : "";
                if (lower.startsWith("zh")) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        String script = loc.getScript();
                        if (script != null && "hant".equalsIgnoreCase(script.trim())) {
                            return "zh-TW";
                        }
                        if (script != null && "hans".equalsIgnoreCase(script.trim())) {
                            return "zh-CN";
                        }
                    }
                    if ("TW".equals(country) || "HK".equals(country) || "MO".equals(country)) {
                        return "zh-TW";
                    }
                    return "zh-CN";
                }
                if (lower.startsWith("pt")) {
                    return "pt-BR";
                }
                if (lower.startsWith("es")) {
                    return (country.isEmpty() || "ES".equals(country)) ? "es" : "es-419";
                }
                if ("tl".equals(lower)) {
                    return "fil";
                }
                String exact = UPSTREAM_CANONICAL.get(lower);
                if (exact != null) {
                    return exact;
                }
            }
        } catch (Throwable ignored) {
        }
        return "en";
    }

    /**
     * Resolves to one of the 7 native Android translation buckets:
     * "en", "es", "pt-br", "ru", "ar", "zh-cn", "zh-tw".
     */
    public static String resolveLanguage(Context context) {
        String upstream = resolveUpstreamLocale(context).toLowerCase(Locale.US);
        if ("ar".equals(upstream)) {
            return "ar";
        }
        if ("es".equals(upstream) || upstream.startsWith("es-")) {
            return "es";
        }
        if ("pt-br".equals(upstream) || upstream.startsWith("pt")) {
            return "pt-br";
        }
        if ("ru".equals(upstream)) {
            return "ru";
        }
        if ("zh-tw".equals(upstream)) {
            return "zh-tw";
        }
        if ("zh-cn".equals(upstream) || upstream.startsWith("zh")) {
            return "zh-cn";
        }
        return "en";
    }

    public static boolean isRtl(Context context) {
        return "ar".equals(resolveLanguage(context));
    }

    public static String tr(Context context, String en, String es, String ar) {
        return tr(context, en, es, ar, en, en, en, en);
    }

    public static String tr(Context context, String en, String es, String ar, String zhCn, String zhTw) {
        return tr(context, en, es, ar, zhCn, zhTw, en, en);
    }

    public static String tr(Context context, String en, String es, String ar,
                            String zhCn, String zhTw, String ru) {
        return tr(context, en, es, ar, zhCn, zhTw, ru, en);
    }

    public static String tr(Context context, String en, String es, String ar,
                            String zhCn, String zhTw, String ru, String ptBr) {
        String lang = resolveLanguage(context);
        if ("ar".equals(lang)) {
            return ar;
        }
        if ("es".equals(lang)) {
            return es;
        }
        if ("pt-br".equals(lang)) {
            return ptBr != null ? ptBr : en;
        }
        if ("ru".equals(lang)) {
            return ru != null ? ru : en;
        }
        if ("zh-tw".equals(lang)) {
            return zhTw != null ? zhTw : en;
        }
        if ("zh-cn".equals(lang)) {
            return zhCn != null ? zhCn : en;
        }
        return en;
    }
}
