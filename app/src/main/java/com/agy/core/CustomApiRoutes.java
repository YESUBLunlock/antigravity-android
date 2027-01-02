package com.agy.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local, opaque routing handles. Never interpret model names or user text as routing commands. */
public final class CustomApiRoutes {
    private static final Pattern MARKER = Pattern.compile("\\[\\[agy-route:([0-9a-f-]{36})\\]\\]");
    private static final Map<String, CustomApiRoutes> routes = new LinkedHashMap<>(16, .75f, true);
    final String model;
    final String providerId;
    final String executor;
    final String executorId;
    final String thinkingLevel;
    final boolean nativeExecutor;
    final String plannerId;
    final String plannerKey;
    final String executorKey;
    final int plannerValue;
    final int executorValue;
    final boolean subagentOverride;

    private CustomApiRoutes(String model, String providerId, String executor, String executorId, String thinkingLevel,
                            boolean nativeExecutor, String plannerId, String plannerKey, String executorKey,
                            int plannerValue, int executorValue, boolean subagentOverride) {
        this.nativeExecutor = nativeExecutor;
        this.plannerId = plannerId;
        this.plannerKey = plannerKey;
        this.executorKey = executorKey;
        this.plannerValue = plannerValue;
        this.executorValue = executorValue;
        this.subagentOverride = subagentOverride;
        this.model = model;
        this.thinkingLevel = thinkingLevel == null ? "" : thinkingLevel;
        this.providerId = providerId == null ? "" : providerId;
        this.executor = executor == null ? "" : executor;
        this.executorId = executorId == null ? "" : executorId;
    }

    public static synchronized void clear() { routes.clear(); }

    public static synchronized void unregisterProvider(String providerId) {
        if (providerId == null) return;
        routes.values().removeIf(route -> providerId.equals(route.providerId));
    }

    public static synchronized String register(String model, String executor, String executorId) {
        return register(model, "legacy", executor, executorId);
    }

    public static synchronized String register(String model, String providerId, String executor, String executorId) {
        return register(model, providerId, executor, executorId, "");
    }

    public static synchronized String register(String model, String providerId, String executor, String executorId, String thinkingLevel) {
        return register(model, providerId, executor, executorId, thinkingLevel, false, "", "", "", 0, 0);
    }

    public static synchronized String registerSubagent(String model, String providerId, String thinkingLevel) {
        return registerInternal(model, providerId, "", "", thinkingLevel, false, "", "", "", 0, 0, true);
    }

    public static synchronized String register(String model, String providerId, String executor, String executorId,
            String thinkingLevel, boolean nativeExecutor, String plannerId, String plannerKey, String executorKey,
            int plannerValue, int executorValue) {
        return registerInternal(model, providerId, executor, executorId, thinkingLevel,
                nativeExecutor, plannerId, plannerKey, executorKey, plannerValue, executorValue, false);
    }

    private static synchronized String registerInternal(String model, String providerId, String executor, String executorId,
            String thinkingLevel, boolean nativeExecutor, String plannerId, String plannerKey, String executorKey,
            int plannerValue, int executorValue, boolean subagentOverride) {
        String cleanThinking = thinkingLevel == null || thinkingLevel.trim().isEmpty()
                ? "" : CustomApiPrefs.normalizeThinkingLevel(thinkingLevel);
        if (model == null || model.trim().isEmpty() || providerId == null || providerId.trim().isEmpty()) return "";
        String cleanModel = model.trim();
        String cleanProvider = providerId.trim();
        String cleanExecutor = executor == null ? "" : executor.trim();
        String cleanExecutorId = executorId == null ? "" : executorId.trim();
        if (nativeExecutor && (!cleanExecutor.isEmpty() || cleanExecutorId.isEmpty() || plannerId.isEmpty())) return "";
        if (!plannerId.isEmpty() && (cleanExecutorId.isEmpty() || plannerId.equals(cleanExecutorId)
                || plannerValue <= 0 || executorValue <= 0 || plannerValue == executorValue)) return "";
        String key = null;
        for (Map.Entry<String, CustomApiRoutes> entry : routes.entrySet()) {
            CustomApiRoutes r = entry.getValue();
            if (r.model.equals(cleanModel) && r.providerId.equals(cleanProvider)
                    && r.nativeExecutor == nativeExecutor && r.plannerId.equals(plannerId)
                    && r.plannerKey.equals(plannerKey) && r.executorKey.equals(executorKey)
                    && r.plannerValue == plannerValue && r.executorValue == executorValue
                    && r.subagentOverride == subagentOverride
                    && r.thinkingLevel.equals(cleanThinking) && r.executor.equals(cleanExecutor) && r.executorId.equals(cleanExecutorId)) { key = entry.getKey(); break; }
        }
        if (key == null) {
            key = UUID.randomUUID().toString();
            if (routes.size() >= 1024) routes.remove(routes.keySet().iterator().next());
            routes.put(key, new CustomApiRoutes(cleanModel, cleanProvider, cleanExecutor, cleanExecutorId, cleanThinking,
                    nativeExecutor, plannerId, plannerKey, executorKey, plannerValue, executorValue, subagentOverride));
        } else routes.get(key);
        return "[[agy-route:" + key + "]]";
    }

    static CustomApiRoutes take(JSONObject request) throws Exception {
        JSONObject system = request.optJSONObject("systemInstruction");
        if (system == null) system = request.optJSONObject("system_instruction");
        JSONArray parts = system == null ? null : system.optJSONArray("parts");
        if (parts == null) return null;
        CustomApiRoutes sessionRoute = null;
        CustomApiRoutes subagentRoute = null;
        for (int i = parts.length() - 1; i >= 0; --i) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null) continue;
            String text = part.optString("text", "");
            if (!text.contains("[[agy-route:")) continue;
            Matcher matcher = MARKER.matcher(text);
            while (matcher.find()) {
                CustomApiRoutes route;
                synchronized (CustomApiRoutes.class) { route = routes.get(matcher.group(1)); }
                if (route == null) {
                    throw new IllegalArgumentException("Expired or conflicting custom API selection");
                }
                if (route.subagentOverride) {
                    if (subagentRoute != null && subagentRoute != route) {
                        throw new IllegalArgumentException("Conflicting subagent custom API selection");
                    }
                    subagentRoute = route;
                } else {
                    if (sessionRoute != null && sessionRoute != route) {
                        throw new IllegalArgumentException("Expired or conflicting custom API selection");
                    }
                    sessionRoute = route;
                }
            }
            String clean = matcher.replaceAll("");
            if (clean.trim().isEmpty() && part.length() == 1) parts.remove(i);
            else part.put("text", clean);
        }
        CustomApiRoutes effective = subagentRoute != null ? subagentRoute : sessionRoute;
        if (effective != null && parts.length() == 0) {
            request.remove("systemInstruction"); request.remove("system_instruction");
        }
        return effective;
    }
}
