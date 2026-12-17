package com.agy.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * Persists user-configured Custom API / relay settings:
 * - enabled: whether custom API routing is active.
 * - protocol: "auto", "gemini", "openai", "openai_responses", or "anthropic".
 * - baseUrl: relay or provider endpoint URL.
 * - apiKey: optional API key (also forwarded as GEMINI_API_KEY / GOOGLE_API_KEY).
 * - modelOverride: optional model ID override sent to upstream.
 */
public final class CustomApiPrefs {

    public static final String DEFAULT_API_SERVER_URL = "https://generativelanguage.googleapis.com";
    public static final String DEFAULT_CLOUD_CODE_ENDPOINT = "https://daily-cloudcode-pa.googleapis.com";

    public static final String PROTOCOL_AUTO = "auto";
    public static final String PROTOCOL_GEMINI = "gemini";
    public static final String PROTOCOL_OPENAI = "openai";
    public static final String PROTOCOL_OPENAI_RESPONSES = "openai_responses";
    public static final String PROTOCOL_ANTHROPIC = "anthropic";

    private static final String PREFS_NAME = "agy_custom_api_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PROTOCOL = "protocol";
    private static final String KEY_BASE_URL = "base_url";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_MODEL_OVERRIDE = "model_override";

    private CustomApiPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        if (context == null) return false;
        try {
            return prefs(context).getBoolean(KEY_ENABLED, false) && !getBaseUrl(context).isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String getProtocol(Context context) {
        if (context == null) return PROTOCOL_AUTO;
        try {
            return normalizeProtocol(prefs(context).getString(KEY_PROTOCOL, PROTOCOL_AUTO));
        } catch (Throwable ignored) {
            return PROTOCOL_AUTO;
        }
    }

    public static String getBaseUrl(Context context) {
        if (context == null) return "";
        try {
            return normalizeBaseUrl(prefs(context).getString(KEY_BASE_URL, ""));
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String getApiKey(Context context) {
        if (context == null) return "";
        try {
            String raw = prefs(context).getString(KEY_API_KEY, "");
            return raw == null ? "" : raw.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String getModelOverride(Context context) {
        if (context == null) return "";
        try {
            String raw = prefs(context).getString(KEY_MODEL_OVERRIDE, "");
            return raw == null ? "" : raw.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String normalizeProtocol(String protocol) {
        if (protocol == null) return PROTOCOL_AUTO;
        String p = protocol.trim().toLowerCase(Locale.US);
        if (PROTOCOL_GEMINI.equals(p)) return PROTOCOL_GEMINI;
        if (PROTOCOL_OPENAI.equals(p) || "openai_chat".equals(p)) return PROTOCOL_OPENAI;
        if (PROTOCOL_OPENAI_RESPONSES.equals(p) || "responses".equals(p)) return PROTOCOL_OPENAI_RESPONSES;
        if (PROTOCOL_ANTHROPIC.equals(p) || "claude".equals(p)) return PROTOCOL_ANTHROPIC;
        return PROTOCOL_AUTO;
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.isEmpty()) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    /**
     * Resolves "auto" into a concrete protocol based on URL heuristics.
     * Bare relay domains default to OpenAI Chat Completions, which is the
     * universal protocol supported by One-API, New-API, OpenRouter, DeepSeek,
     * Ollama, vLLM, LiteLLM, etc.
     */
    public static String resolveProtocol(String protocol, String baseUrl) {
        String p = normalizeProtocol(protocol);
        if (!PROTOCOL_AUTO.equals(p)) {
            return p;
        }
        String u = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.US);
        if (u.contains("/messages") || u.contains("anthropic.com")) {
            return PROTOCOL_ANTHROPIC;
        }
        if (u.contains("/responses")) {
            return PROTOCOL_OPENAI_RESPONSES;
        }
        if (u.contains("generativelanguage.googleapis.com")
                || u.contains("aiplatform.googleapis.com")
                || u.contains("/v1beta")
                || u.contains("/v1alpha")
                || u.contains("/gemini")) {
            return PROTOCOL_GEMINI;
        }
        return PROTOCOL_OPENAI;
    }

    /**
     * Whether the local loopback translation proxy must be started for the
     * current configuration. Direct Gemini pass-through without model override
     * skips the proxy for zero latency overhead.
     */
    public static boolean needsProxy(Context context) {
        return isEnabled(context);
    }

    public static String resolveEffectiveCloudCodeEndpoint(Context context, String proxyUrl) {
        if (isEnabled(context) && proxyUrl != null && !proxyUrl.isEmpty()) {
            return proxyUrl;
        }
        return DEFAULT_CLOUD_CODE_ENDPOINT;
    }

    /**
     * Returns the URL passed to language_server's --api_server_url and
     * GOOGLE_GEMINI_BASE_URL.
     */
    public static String resolveEffectiveApiServerUrl(Context context, String proxyUrl) {
        if (!isEnabled(context)) {
            return DEFAULT_API_SERVER_URL;
        }
        if (needsProxy(context) && proxyUrl != null && !proxyUrl.isEmpty()) {
            return proxyUrl;
        }
        String baseUrl = getBaseUrl(context);
        return baseUrl.isEmpty() ? DEFAULT_API_SERVER_URL : baseUrl;
    }

    public static void save(Context context, boolean enabled, String protocol,
                            String baseUrl, String apiKey, String modelOverride) {
        if (context == null) return;
        try {
            String cleanUrl = normalizeBaseUrl(baseUrl);
            boolean effEnabled = enabled && !cleanUrl.isEmpty();
            prefs(context).edit()
                    .putBoolean(KEY_ENABLED, effEnabled)
                    .putString(KEY_PROTOCOL, normalizeProtocol(protocol))
                    .putString(KEY_BASE_URL, cleanUrl)
                    .putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim())
                    .putString(KEY_MODEL_OVERRIDE, modelOverride == null ? "" : modelOverride.trim())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void setModelOverride(Context context, String modelOverride) {
        if (context == null) return;
        try {
            prefs(context).edit()
                    .putString(KEY_MODEL_OVERRIDE, modelOverride == null ? "" : modelOverride.trim())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void reset(Context context) {
        if (context == null) return;
        try {
            prefs(context).edit().clear().apply();
        } catch (Throwable ignored) {
        }
    }
}
