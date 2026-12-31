package com.agy.core;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * Persists user-configured Custom API / relay settings:
 * - enabled: whether custom API routing is active.
 * - protocol: "auto", "gemini", "openai", "openai_responses", or "anthropic".
 * - baseUrl: relay or provider endpoint URL.
 * - apiKey: relay-only API key.
 * - modelOverride: manually pinned model in the Custom API picker.
 */
public final class CustomApiPrefs {

    public static final String DEFAULT_API_SERVER_URL = "https://generativelanguage.googleapis.com";
    public static final String DEFAULT_CLOUD_CODE_ENDPOINT = "https://daily-cloudcode-pa.googleapis.com";

    public static final String PROTOCOL_AUTO = "auto";
    public static final String PROTOCOL_GEMINI = "gemini";
    public static final String PROTOCOL_OPENAI = "openai";
    public static final String PROTOCOL_OPENAI_RESPONSES = "openai_responses";
    public static final String PROTOCOL_ANTHROPIC = "anthropic";

    public static final String THINKING_AUTO = "auto";
    public static final String THINKING_OFF = "off";
    public static final String THINKING_MINIMAL = "minimal";
    public static final String THINKING_LOW = "low";
    public static final String THINKING_MEDIUM = "medium";
    public static final String THINKING_HIGH = "high";
    public static final String THINKING_XHIGH = "xhigh";

    public static final String ORCHESTRATOR_MODE_CUSTOM_API = "custom_api";
    public static final String ORCHESTRATOR_MODE_SUBSCRIPTION = "subscription";

    private static final String PREFS_NAME = "agy_custom_api_prefs";
    private static final String KEY_CATALOG = "model_catalog";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PROTOCOL = "protocol";
    private static final String KEY_BASE_URL = "base_url";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_MODEL_OVERRIDE = "model_override";
    private static final String KEY_THINKING_LEVEL = "thinking_level";
    private static final String KEY_ORCHESTRATOR_MODE = "orchestrator_mode";
    private static final String KEY_ORCHESTRATOR_MODEL = "orchestrator_model";
    private static final String KEY_EXECUTOR_MODEL = "executor_model";
    private static final String KEY_ORCHESTRATOR_THINKING = "orchestrator_thinking";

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
        String lower = u.toLowerCase(Locale.US);
        if (lower.startsWith("http://")) {
            u = "http://" + u.substring(7);
        } else if (lower.startsWith("https://")) {
            u = "https://" + u.substring(8);
        } else {
            u = "https://" + u;
        }
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        if ("http:".equals(u) || "https:".equals(u)) {
            return "";
        }
        return u;
    }

    /**
     * Resolves "auto" into a concrete protocol based on URL heuristics.
     * Bare relay domains default to OpenAI Chat Completions, which is the
     * universal protocol supported by One-API, New-API, OpenRouter, DeepSeek,
     * Ollama, vLLM, LiteLLM, etc.
     */
    public static String normalizeThinkingLevel(String level) {
        if (level == null) return THINKING_AUTO;
        String v = level.trim().toLowerCase(Locale.US);
        if (v.isEmpty() || THINKING_AUTO.equals(v) || "default".equals(v)) return THINKING_AUTO;
        if (THINKING_OFF.equals(v) || "none".equals(v) || "disabled".equals(v)) return THINKING_OFF;
        if (THINKING_MINIMAL.equals(v) || "min".equals(v)) return THINKING_MINIMAL;
        if (THINKING_LOW.equals(v)) return THINKING_LOW;
        if (THINKING_MEDIUM.equals(v) || "med".equals(v)) return THINKING_MEDIUM;
        if (THINKING_HIGH.equals(v)) return THINKING_HIGH;
        if (THINKING_XHIGH.equals(v) || "max".equals(v) || "extra_high".equals(v) || "very_high".equals(v)
                || "x-high".equals(v) || "extra-high".equals(v) || "very-high".equals(v) || "x_high".equals(v)) {
            return THINKING_XHIGH;
        }
        return THINKING_AUTO;
    }

    public static String normalizeOrchestratorMode(String mode) {
        if (mode == null) return ORCHESTRATOR_MODE_CUSTOM_API;
        String v = mode.trim().toLowerCase(Locale.US);
        if (ORCHESTRATOR_MODE_SUBSCRIPTION.equals(v) || "official".equals(v)) {
            return ORCHESTRATOR_MODE_SUBSCRIPTION;
        }
        return ORCHESTRATOR_MODE_CUSTOM_API;
    }

    public static String getThinkingLevel(Context context) {
        if (context == null) return THINKING_AUTO;
        try {
            return normalizeThinkingLevel(prefs(context).getString(KEY_THINKING_LEVEL, THINKING_AUTO));
        } catch (Throwable ignored) {
            return THINKING_AUTO;
        }
    }

    public static void setThinkingLevel(Context context, String level) {
        if (context == null) return;
        try {
            prefs(context).edit().putString(KEY_THINKING_LEVEL, normalizeThinkingLevel(level)).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void setProtocol(Context context, String protocol) {
        if (context == null) return;
        try {
            prefs(context).edit().putString(KEY_PROTOCOL, normalizeProtocol(protocol)).apply();
        } catch (Throwable ignored) {
        }
    }

    public static String getOrchestratorMode(Context context) {
        if (context == null) return ORCHESTRATOR_MODE_CUSTOM_API;
        try {
            return normalizeOrchestratorMode(prefs(context).getString(KEY_ORCHESTRATOR_MODE, ORCHESTRATOR_MODE_CUSTOM_API));
        } catch (Throwable ignored) {
            return ORCHESTRATOR_MODE_CUSTOM_API;
        }
    }

    public static String getOrchestratorModel(Context context) {
        if (context == null) return "";
        try {
            String raw = prefs(context).getString(KEY_ORCHESTRATOR_MODEL, "");
            return raw == null ? "" : raw.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String getExecutorModel(Context context) {
        if (context == null) return "";
        try {
            String raw = prefs(context).getString(KEY_EXECUTOR_MODEL, "");
            return raw == null ? "" : raw.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void setOrchestratorModels(Context context, String plannerModel, String executorModel) {
        if (context == null) return;
        try {
            prefs(context).edit()
                    .putString(KEY_ORCHESTRATOR_MODEL, plannerModel == null ? "" : plannerModel.trim())
                    .putString(KEY_EXECUTOR_MODEL, executorModel == null ? "" : executorModel.trim())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static String getOrchestratorThinking(Context context) {
        if (context == null) return THINKING_AUTO;
        try {
            return normalizeThinkingLevel(prefs(context).getString(KEY_ORCHESTRATOR_THINKING, THINKING_AUTO));
        } catch (Throwable ignored) {
            return THINKING_AUTO;
        }
    }

    public static void setOrchestratorConfig(Context context, String mode, String model, String thinking) {
        if (context == null) return;
        try {
            prefs(context).edit()
                    .putString(KEY_ORCHESTRATOR_MODE, normalizeOrchestratorMode(mode))
                    .putString(KEY_ORCHESTRATOR_MODEL, model == null ? "" : model.trim())
                    .putString(KEY_ORCHESTRATOR_THINKING, normalizeThinkingLevel(thinking))
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static String resolveProtocol(String protocol, String baseUrl) {
        return resolveProtocol(protocol, baseUrl, "");
    }

    public static String resolveProtocol(String protocol, String baseUrl, String model) {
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
        if (u.contains("/chat/completions")) {
            return PROTOCOL_OPENAI;
        }
        if (u.contains("generativelanguage.googleapis.com")
                || u.contains("aiplatform.googleapis.com")
                || u.contains("/v1beta")
                || u.contains("/v1alpha")
                || u.contains("/gemini")) {
            return PROTOCOL_GEMINI;
        }
        String m = model == null ? "" : model.trim().toLowerCase(Locale.US);
        if (m.contains("claude")) {
            return PROTOCOL_ANTHROPIC;
        }
        if (m.contains("gemini")) {
            return PROTOCOL_GEMINI;
        }
        // Keep generic OpenAI-family models (including gpt-5/gpt-6/o1/o3/o4/codex)
        // on /v1/chat/completions in Auto mode because many third-party relays stall
        // or time out on /v1/responses with tools. Users can still pick Responses explicitly.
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
        // Never send native requests directly to a relay if proxy startup failed.
        return DEFAULT_API_SERVER_URL;
    }

    public static String getCatalog(Context context) {
        return prefs(context).getString(KEY_CATALOG, "[]");
    }

    public static void setCatalog(Context context, String models) {
        prefs(context).edit().putString(KEY_CATALOG, models).apply();
    }

    public static void save(Context context, boolean enabled, String protocol,
                            String baseUrl, String apiKey, String modelOverride) {
        if (context == null) return;
        try {
            String cleanUrl = normalizeBaseUrl(baseUrl);
            boolean effEnabled = enabled && !cleanUrl.isEmpty();
            SharedPreferences.Editor editor = prefs(context).edit();
            if (!cleanUrl.equals(getBaseUrl(context)) || !normalizeProtocol(protocol).equals(getProtocol(context))
                    || !getApiKey(context).equals(apiKey == null ? "" : apiKey.trim())) {
                editor.remove(KEY_CATALOG);
                CustomApiRoutes.clear();
            }
            if (!effEnabled) CustomApiRoutes.clear();
            editor.putBoolean(KEY_ENABLED, effEnabled)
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
            CustomApiRoutes.clear();
            prefs(context).edit().clear().apply();
        } catch (Throwable ignored) {
        }
    }
}
