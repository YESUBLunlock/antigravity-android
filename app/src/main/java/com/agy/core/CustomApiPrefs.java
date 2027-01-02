package com.agy.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Saved relay providers. Each profile owns its endpoint and credentials. */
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
    private static final String KEY_PROVIDERS = "providers_v1";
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
    private static final Object LOCK = new Object();

    public static final String PROTOCOL_CHATGPT = "chatgpt";
    public static final String CHATGPT_URL = "https://api.openai.com/v1";

    private CustomApiPrefs() { }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String normalizeProtocol(String protocol) {
        if (protocol == null) return PROTOCOL_AUTO;
        String p = protocol.trim().toLowerCase(Locale.US);
        if (PROTOCOL_CHATGPT.equals(p)) return PROTOCOL_CHATGPT;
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
        if (lower.startsWith("http://")) u = "http://" + u.substring(7);
        else if (lower.startsWith("https://")) u = "https://" + u.substring(8);
        else if (u.contains("://")) return "";
        else u = "https://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return ("http:".equals(u) || "https:".equals(u)) ? "" : u;
    }

    public static boolean validProviderUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
            if (uri.getHost() == null || uri.getHost().isEmpty()) return false;
            if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) return false;
            return true;
        } catch (Exception ignored) { return false; }
    }

    public static String normalizeThinkingLevel(String level) {
        if (level == null) return THINKING_AUTO;
        String v = level.trim().toLowerCase(Locale.US);
        if (THINKING_OFF.equals(v) || THINKING_MINIMAL.equals(v) || THINKING_LOW.equals(v)
                || THINKING_MEDIUM.equals(v) || THINKING_HIGH.equals(v) || THINKING_XHIGH.equals(v)) return v;
        return THINKING_AUTO;
    }

    public static boolean isValidThinkingLevel(String level) {
        if (level == null) return false;
        String v = level.trim().toLowerCase(Locale.US);
        return THINKING_AUTO.equals(v) || THINKING_OFF.equals(v) || THINKING_MINIMAL.equals(v)
                || THINKING_LOW.equals(v) || THINKING_MEDIUM.equals(v)
                || THINKING_HIGH.equals(v) || THINKING_XHIGH.equals(v);
    }

    public static String normalizeOrchestratorMode(String mode) {
        return ORCHESTRATOR_MODE_SUBSCRIPTION.equals(mode) ? ORCHESTRATOR_MODE_SUBSCRIPTION : ORCHESTRATOR_MODE_CUSTOM_API;
    }

    public static String resolveProtocol(String protocol, String baseUrl) { return resolveProtocol(protocol, baseUrl, ""); }

    public static String resolveProtocol(String protocol, String baseUrl, String model) {
        String p = normalizeProtocol(protocol);
        if (!PROTOCOL_AUTO.equals(p)) return p;
        String u = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.US);
        if (u.contains("/messages") || u.contains("anthropic.com")) return PROTOCOL_ANTHROPIC;
        if (u.contains("/responses")) return PROTOCOL_OPENAI_RESPONSES;
        if (u.contains("/chat/completions")) return PROTOCOL_OPENAI;
        if (u.contains("generativelanguage.googleapis.com") || u.contains("aiplatform.googleapis.com")
                || u.contains("/v1beta") || u.contains("/v1alpha") || u.contains("/gemini")) return PROTOCOL_GEMINI;
        String m = model == null ? "" : model.trim().toLowerCase(Locale.US);
        if (m.contains("claude")) return PROTOCOL_ANTHROPIC;
        if (m.contains("gemini")) return PROTOCOL_GEMINI;
        return PROTOCOL_OPENAI;
    }

    private static String cleanModel(String value) { return value == null ? "" : value.trim(); }
    private static String cleanName(String id, String name, String url) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            try { String host = new URI(url).getHost(); value = host == null ? id : host; }
            catch (Throwable ignored) { value = id; }
        }
        return value.length() > 48 ? value.substring(0, 48) : value;
    }
    private static JSONArray cleanCatalog(Object value) {
        JSONArray out = new JSONArray();
        if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            for (int i = 0; i < arr.length() && out.length() < 512; i++) {
                String id = cleanModel(arr.optString(i, ""));
                if (!id.isEmpty()) out.put(id);
            }
        }
        return out;
    }

    private static void copyExecutorSettings(JSONObject dest, JSONObject src) throws JSONException {
        dest.put("executorSource", "native".equals(src.optString("executorSource")) ? "native" : "custom");
        dest.put("nativeExecutorId", cleanModel(src.optString("nativeExecutorId", "")));
    }

    private static JSONObject newProvider(String id) {
        JSONObject p = new JSONObject();
        try {
            p.put("id", id); p.put("name", ""); p.put("enabled", false); p.put("protocol", PROTOCOL_AUTO);
            p.put("baseUrl", ""); p.put("apiKey", ""); p.put("modelOverride", "");
            p.put("thinkingLevel", THINKING_AUTO); p.put("orchestratorModel", ""); p.put("executorModel", "");
            p.put("executorSource", "custom"); p.put("nativeExecutorId", "");
            p.put("catalog", new JSONArray());
        } catch (JSONException ignored) { }
        return p;
    }

    private static List<JSONObject> readInternal(Context context) {
        List<JSONObject> result = new ArrayList<>();
        if (context == null) return result;
        SharedPreferences sp = prefs(context);
        String raw = sp.getString(KEY_PROVIDERS, null);
        if (raw == null) {
            JSONObject legacy = newProvider("legacy");
            try {
                legacy.put("name", "");
                legacy.put("enabled", sp.getBoolean(KEY_ENABLED, false));
                legacy.put("protocol", normalizeProtocol(sp.getString(KEY_PROTOCOL, PROTOCOL_AUTO)));
                legacy.put("baseUrl", normalizeBaseUrl(sp.getString(KEY_BASE_URL, "")));
                legacy.put("apiKey", cleanModel(sp.getString(KEY_API_KEY, "")));
                legacy.put("modelOverride", cleanModel(sp.getString(KEY_MODEL_OVERRIDE, "")));
                legacy.put("thinkingLevel", normalizeThinkingLevel(sp.getString(KEY_THINKING_LEVEL, THINKING_AUTO)));
                legacy.put("orchestratorModel", cleanModel(sp.getString(KEY_ORCHESTRATOR_MODEL, "")));
                legacy.put("executorModel", cleanModel(sp.getString(KEY_EXECUTOR_MODEL, "")));
                legacy.put("catalog", cleanCatalog(new JSONArray(sp.getString(KEY_CATALOG, "[]"))));
            } catch (Throwable ignored) { return result; }
            boolean hasLegacyData = legacy.optBoolean("enabled", false)
                    || !legacy.optString("baseUrl", "").isEmpty()
                    || !legacy.optString("apiKey", "").isEmpty()
                    || !legacy.optString("modelOverride", "").isEmpty()
                    || !legacy.optString("orchestratorModel", "").isEmpty()
                    || !legacy.optString("executorModel", "").isEmpty()
                    || cleanCatalog(legacy.opt("catalog")).length() > 0;
            if (hasLegacyData) result.add(legacy);
            return result;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject src = arr.optJSONObject(i);
                if (src == null) continue;
                String id = cleanModel(src.optString("id", ""));
                if (id.isEmpty() || !seen.add(id)) continue;
                JSONObject p = newProvider(id);
                p.put("name", cleanName(id, src.optString("name", ""), src.optString("baseUrl", "")));
                p.put("enabled", src.optBoolean("enabled", false));
                p.put("protocol", normalizeProtocol(src.optString("protocol", PROTOCOL_AUTO)));
                boolean oauth = PROTOCOL_CHATGPT.equals(p.optString("protocol"));
                p.put("baseUrl", oauth ? CHATGPT_URL : normalizeBaseUrl(src.optString("baseUrl", "")));
                p.put("apiKey", oauth ? "" : cleanModel(src.optString("apiKey", "")));
                p.put("modelOverride", cleanModel(src.optString("modelOverride", "")));
                p.put("thinkingLevel", normalizeThinkingLevel(src.optString("thinkingLevel", THINKING_AUTO)));
                p.put("orchestratorModel", cleanModel(src.optString("orchestratorModel", "")));
                p.put("executorModel", cleanModel(src.optString("executorModel", "")));
                copyExecutorSettings(p, src);
                p.put("catalog", cleanCatalog(src.opt("catalog")));
                result.add(p);
            }
        } catch (Throwable ignored) { return new ArrayList<>(); }
        return result;
    }

    private static JSONObject findInternal(List<JSONObject> providers, String id) {
        if (id == null) return null;
        for (JSONObject p : providers) if (id.equals(p.optString("id", ""))) return p;
        return null;
    }

    private static void persistInternal(Context context, List<JSONObject> providers) {
        JSONArray arr = new JSONArray();
        for (JSONObject p : providers) arr.put(p);
        SharedPreferences.Editor e = prefs(context).edit();
        e.putString(KEY_PROVIDERS, arr.toString());
        e.remove(KEY_CATALOG).remove(KEY_ENABLED).remove(KEY_PROTOCOL).remove(KEY_BASE_URL).remove(KEY_API_KEY)
                .remove(KEY_MODEL_OVERRIDE).remove(KEY_THINKING_LEVEL).remove(KEY_ORCHESTRATOR_MODE)
                .remove(KEY_ORCHESTRATOR_MODEL).remove(KEY_EXECUTOR_MODEL).remove(KEY_ORCHESTRATOR_THINKING)
                .apply();
    }

    public static String getProvidersSanitizedJson(Context context) {
        JSONArray out = new JSONArray();
        synchronized (LOCK) {
            for (JSONObject p : readInternal(context)) {
                JSONObject pub = new JSONObject();
                try {
                    pub.put("id", p.optString("id", ""));
                    pub.put("name", p.optString("name", ""));
                    pub.put("enabled", p.optBoolean("enabled", false) && !p.optString("baseUrl", "").isEmpty());
                    pub.put("protocol", p.optString("protocol", PROTOCOL_AUTO));
                    pub.put("resolvedProtocol", resolveProtocol(p.optString("protocol", PROTOCOL_AUTO), p.optString("baseUrl", ""), p.optString("modelOverride", "")));
                    pub.put("baseUrl", p.optString("baseUrl", ""));
                    pub.put("hasApiKey", !p.optString("apiKey", "").isEmpty());
                    pub.put("modelOverride", p.optString("modelOverride", ""));
                    pub.put("thinkingLevel", p.optString("thinkingLevel", THINKING_AUTO));
                    pub.put("orchestratorModel", p.optString("orchestratorModel", ""));
                    pub.put("executorModel", p.optString("executorModel", ""));
                    copyExecutorSettings(pub, p);
                    pub.put("catalog", cleanCatalog(p.opt("catalog")));
                } catch (Throwable ignored) { }
                out.put(pub);
            }
        }
        return out.toString();
    }

    private static JSONArray collectAllowedModels(JSONObject p) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        String modelOverride = cleanModel(p.optString("modelOverride", ""));
        if (!modelOverride.isEmpty()) seen.add(modelOverride);
        String orchestratorModel = cleanModel(p.optString("orchestratorModel", ""));
        if (!orchestratorModel.isEmpty()) seen.add(orchestratorModel);
        if (!"native".equals(p.optString("executorSource"))) {
            String executorModel = cleanModel(p.optString("executorModel", ""));
            if (!executorModel.isEmpty()) seen.add(executorModel);
        }
        JSONArray catalog = cleanCatalog(p.opt("catalog"));
        for (int i = 0; i < catalog.length(); i++) {
            String id = cleanModel(catalog.optString(i, ""));
            if (!id.isEmpty()) seen.add(id);
        }
        JSONArray out = new JSONArray();
        for (String id : seen) out.put(id);
        return out;
    }

    private static String extractHostOnly(String baseUrl) {
        if (baseUrl == null || baseUrl.isEmpty()) return "";
        try {
            String host = new URI(baseUrl).getHost();
            return host == null ? "" : host;
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Sanitized catalog of enabled providers and their allowed models for local agent routing.
     * Never exposes API keys, OAuth credentials, full URL paths, or disabled providers.
     */
    public static JSONArray getEnabledProvidersForAgent(Context context) {
        JSONArray out = new JSONArray();
        synchronized (LOCK) {
            for (JSONObject p : readInternal(context)) {
                String baseUrl = p.optString("baseUrl", "");
                if (!p.optBoolean("enabled", false) || baseUrl.isEmpty()) continue;
                JSONObject pub = new JSONObject();
                try {
                    String protocol = p.optString("protocol", PROTOCOL_AUTO);
                    boolean nativeExec = "native".equals(p.optString("executorSource"));
                    pub.put("id", p.optString("id", ""));
                    pub.put("name", p.optString("name", ""));
                    pub.put("protocol", protocol);
                    pub.put("resolvedProtocol", resolveProtocol(protocol, baseUrl, p.optString("modelOverride", "")));
                    pub.put("host", extractHostOnly(baseUrl));
                    pub.put("thinkingLevel", p.optString("thinkingLevel", THINKING_AUTO));
                    pub.put("modelOverride", cleanModel(p.optString("modelOverride", "")));
                    pub.put("orchestratorModel", cleanModel(p.optString("orchestratorModel", "")));
                    pub.put("executorSource", nativeExec ? "native" : "custom");
                    pub.put("executorModel", nativeExec ? "" : cleanModel(p.optString("executorModel", "")));
                    pub.put("nativeExecutorId", nativeExec ? cleanModel(p.optString("nativeExecutorId", "")) : "");
                    pub.put("models", collectAllowedModels(p));
                } catch (Throwable ignored) { }
                out.put(pub);
            }
        }
        return out;
    }

    public static List<JSONObject> findEnabledProvidersAllowingModel(Context context, String model) {
        List<JSONObject> matches = new ArrayList<>();
        String wanted = cleanModel(model);
        if (wanted.isEmpty()) return matches;
        synchronized (LOCK) {
            for (JSONObject p : readInternal(context)) {
                String baseUrl = p.optString("baseUrl", "");
                if (!p.optBoolean("enabled", false) || baseUrl.isEmpty()) continue;
                JSONArray allowed = collectAllowedModels(p);
                for (int i = 0; i < allowed.length(); i++) {
                    if (wanted.equals(allowed.optString(i, ""))) {
                        try { matches.add(new JSONObject(p.toString())); } catch (Throwable ignored) { }
                        break;
                    }
                }
            }
        }
        return matches;
    }

    public static boolean isEnabled(Context context) {
        synchronized (LOCK) {
            for (JSONObject p : readInternal(context)) {
                if (p.optBoolean("enabled", false) && !p.optString("baseUrl", "").isEmpty()) return true;
            }
        }
        return false;
    }

    public static boolean needsProxy(Context context) { return isEnabled(context); }

    public static String resolveEffectiveCloudCodeEndpoint(Context context, String proxyUrl) {
        return isEnabled(context) && proxyUrl != null && !proxyUrl.isEmpty() ? proxyUrl : DEFAULT_CLOUD_CODE_ENDPOINT;
    }

    public static String resolveEffectiveApiServerUrl(Context context, String proxyUrl) {
        return isEnabled(context) && proxyUrl != null && !proxyUrl.isEmpty() ? proxyUrl : DEFAULT_API_SERVER_URL;
    }

    public static JSONObject snapshotProvider(Context context, String id) {
        synchronized (LOCK) {
            JSONObject p = findInternal(readInternal(context), id);
            if (p == null || !p.optBoolean("enabled", false) || p.optString("baseUrl", "").isEmpty()) return null;
            try { return new JSONObject(p.toString()); } catch (Throwable ignored) { return null; }
        }
    }

    /** Exact-provider snapshot for model fetching; ignores the enabled flag. Never use for routed requests. */
    public static JSONObject snapshotProviderForFetch(Context context, String id) {
        synchronized (LOCK) {
            JSONObject p = findInternal(readInternal(context), id);
            if (p == null || p.optString("baseUrl", "").isEmpty()) return null;
            try { return new JSONObject(p.toString()); } catch (Throwable ignored) { return null; }
        }
    }

    public static boolean providerAllowsModel(Context context, String id, String model) {
        synchronized (LOCK) {
            JSONObject p = findInternal(readInternal(context), id);
            if (p == null || !p.optBoolean("enabled", false)) return false;
            String wanted = cleanModel(model);
            if (wanted.isEmpty()) return false;
            if (wanted.equals(cleanModel(p.optString("modelOverride", "")))) return true;
            if (wanted.equals(cleanModel(p.optString("orchestratorModel", "")))) return true;
            if (!"native".equals(p.optString("executorSource"))
                    && wanted.equals(cleanModel(p.optString("executorModel", "")))) return true;
            JSONArray catalog = cleanCatalog(p.opt("catalog"));
            for (int i = 0; i < catalog.length(); i++) if (wanted.equals(catalog.optString(i, ""))) return true;
            return false;
        }
    }

    public static JSONObject saveProvider(Context context, String json) {
        JSONObject result = new JSONObject();
        synchronized (LOCK) {
            try {
                if (context == null || json == null) throw new IllegalArgumentException("Invalid provider");
                JSONObject input = new JSONObject(json);
                String id = cleanModel(input.optString("id", ""));
                List<JSONObject> providers = readInternal(context);
                JSONObject p;
                boolean creating = id.isEmpty();
                if (creating) {
                    id = UUID.randomUUID().toString();
                    p = newProvider(id);
                } else {
                    p = findInternal(providers, id);
                    if (p == null) throw new IllegalArgumentException("Unknown provider");
                }
                String protocol = normalizeProtocol(input.optString("protocol", PROTOCOL_AUTO));
                boolean oauth = PROTOCOL_CHATGPT.equals(protocol);
                String url = oauth ? CHATGPT_URL : normalizeBaseUrl(input.optString("baseUrl", ""));
                if (url.isEmpty() || !validProviderUrl(url)) throw new IllegalArgumentException("Invalid URL");
                String oldUrl = p.optString("baseUrl", "");
                boolean identityChanged = !url.equals(oldUrl) || !protocol.equals(p.optString("protocol", PROTOCOL_AUTO));
                String suppliedKey = input.has("apiKey") ? cleanModel(input.optString("apiKey", "")) : null;
                boolean clearKey = input.optBoolean("clearApiKey", false);
                String key;
                if (oauth || clearKey) key = "";
                else if (suppliedKey != null && !suppliedKey.isEmpty()) key = suppliedKey;
                else if (url.equals(oldUrl)) key = p.optString("apiKey", "");
                else key = "";
                identityChanged |= !key.equals(p.optString("apiKey", ""));
                String name = input.optString("name", "").trim();
                p.put("name", oauth && name.isEmpty() ? "ChatGPT" : cleanName(id, name, url));
                p.put("enabled", input.optBoolean("enabled", false));
                p.put("protocol", protocol);
                p.put("baseUrl", url);
                p.put("apiKey", key);
                p.put("modelOverride", cleanModel(input.optString("modelOverride", "")));
                p.put("thinkingLevel", normalizeThinkingLevel(input.optString("thinkingLevel", THINKING_AUTO)));
                p.put("orchestratorModel", cleanModel(input.optString("orchestratorModel", "")));
                p.put("executorModel", cleanModel(input.optString("executorModel", "")));
                copyExecutorSettings(p, input);
                if (creating) {
                    p.put("catalog", input.has("catalog") ? cleanCatalog(input.opt("catalog")) : new JSONArray());
                } else if (identityChanged) {
                    p.put("catalog", new JSONArray());
                } else if (input.has("catalog")) {
                    p.put("catalog", cleanCatalog(input.opt("catalog")));
                }
                if (creating) providers.add(p);
                persistInternal(context, providers);
                CustomApiRoutes.unregisterProvider(id);
                result.put("ok", true); result.put("id", id);
            } catch (Throwable t) {
                try { result.put("ok", false); result.put("error", "Save failed"); } catch (Throwable ignored) { }
            }
        }
        return result;
    }

    public static JSONObject deleteProvider(Context context, String id) {
        JSONObject result = new JSONObject();
        synchronized (LOCK) {
            try {
                if (context == null || id == null || id.isEmpty()) throw new IllegalArgumentException("Unknown provider");
                List<JSONObject> providers = readInternal(context);
                JSONObject p = findInternal(providers, id);
                if (p == null) throw new IllegalArgumentException("Unknown provider");
                providers.remove(p);
                persistInternal(context, providers);
                CustomApiRoutes.unregisterProvider(id);
                result.put("ok", true); result.put("id", id);
            } catch (Throwable t) {
                try { result.put("ok", false); result.put("error", "Delete failed"); } catch (Throwable ignored) { }
            }
        }
        return result;
    }

    public static void clearChatGptCatalogs(Context context) {
        synchronized (LOCK) {
            List<JSONObject> providers = readInternal(context);
            boolean changed = false;
            for (JSONObject p : providers) {
                if (!PROTOCOL_CHATGPT.equals(p.optString("protocol"))) continue;
                CustomApiRoutes.unregisterProvider(p.optString("id"));
                p.remove("catalog");
                changed = true;
            }
            if (changed) persistInternal(context, providers);
        }
    }

    public static boolean updateCatalog(Context context, String id, String expectedUrl, String expectedKey, String expectedProtocol, JSONArray models) {
        if (context == null || id == null) return false;
        synchronized (LOCK) {
            List<JSONObject> providers = readInternal(context);
            JSONObject p = findInternal(providers, id);
            if (p == null) return false;
            if (!Objects.equals(expectedUrl, p.optString("baseUrl", ""))) return false;
            if (!Objects.equals(expectedKey == null ? "" : expectedKey, p.optString("apiKey", ""))) return false;
            if (!Objects.equals(normalizeProtocol(expectedProtocol), p.optString("protocol", PROTOCOL_AUTO))) return false;
            try { p.put("catalog", cleanCatalog(models)); } catch (Throwable ignored) { return false; }
            persistInternal(context, providers);
            return true;
        }
    }

    /** Legacy callers in native tests and startup: migrated singleton only. */
    public static synchronized void save(Context context, boolean enabled, String protocol, String baseUrl, String apiKey, String modelOverride) {
        JSONObject p = new JSONObject();
        try {
            p.put("id", "legacy"); p.put("enabled", enabled); p.put("protocol", normalizeProtocol(protocol));
            boolean oauth = PROTOCOL_CHATGPT.equals(p.optString("protocol"));
            p.put("baseUrl", oauth ? CHATGPT_URL : normalizeBaseUrl(baseUrl));
            p.put("apiKey", oauth || apiKey == null ? "" : apiKey.trim());
            p.put("modelOverride", modelOverride == null ? "" : modelOverride.trim());
            p.put("catalog", new JSONArray());
            synchronized (LOCK) {
                List<JSONObject> providers = readInternal(context);
                JSONObject old = findInternal(providers, "legacy");
                JSONObject next = old == null ? newProvider("legacy") : old;
                next.put("name", cleanName("legacy", next.optString("name", ""), p.optString("baseUrl", "")));
                next.put("enabled", p.optBoolean("enabled", false) && !p.optString("baseUrl", "").isEmpty());
                next.put("protocol", p.optString("protocol", PROTOCOL_AUTO));
                next.put("baseUrl", p.optString("baseUrl", ""));
                next.put("apiKey", p.optString("apiKey", ""));
                next.put("modelOverride", p.optString("modelOverride", ""));
                if (old == null) providers.add(next);
                persistInternal(context, providers);
            }
            CustomApiRoutes.unregisterProvider("legacy");
        } catch (Throwable ignored) { }
    }

    public static synchronized void reset(Context context) {
        if (context == null) return;
        List<String> ids = new ArrayList<>();
        synchronized (LOCK) {
            for (JSONObject p : readInternal(context)) ids.add(p.optString("id", ""));
            persistInternal(context, new ArrayList<>());
        }
        for (String id : ids) CustomApiRoutes.unregisterProvider(id);
    }
}
