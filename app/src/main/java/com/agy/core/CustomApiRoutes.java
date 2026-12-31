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
    final String executor;
    final String executorId;

    private CustomApiRoutes(String model, String executor, String executorId) {
        this.model = model;
        this.executor = executor;
        this.executorId = executorId;
    }

    public static synchronized void clear() {
        routes.clear();
    }

    public static synchronized String register(String model, String executor, String executorId) {
        if (model == null || model.trim().isEmpty()) return "";
        String key = null;
        for (Map.Entry<String, CustomApiRoutes> entry : routes.entrySet()) {
            CustomApiRoutes r = entry.getValue();
            if (r.model.equals(model) && r.executor.equals(executor) && r.executorId.equals(executorId)) {
                key = entry.getKey();
                break;
            }
        }
        if (key == null) {
            key = UUID.randomUUID().toString();
            if (routes.size() >= 1024) routes.remove(routes.keySet().iterator().next());
            routes.put(key, new CustomApiRoutes(model, executor, executorId));
        } else {
            routes.get(key); // refresh access order
        }
        return "[[agy-route:" + key + "]]";
    }

    // The core serializes appended planner sections into Gemini systemInstruction.parts.
    // Remove the routing handle before protocol conversion, caching or upstream transmission.
    static CustomApiRoutes take(JSONObject request) throws Exception {
        JSONObject system = request.optJSONObject("systemInstruction");
        if (system == null) system = request.optJSONObject("system_instruction");
        JSONArray parts = system == null ? null : system.optJSONArray("parts");
        if (parts == null) return null;
        CustomApiRoutes found = null;
        for (int i = parts.length() - 1; i >= 0; --i) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null) continue;
            String text = part.optString("text", "");
            if (!text.contains("[[agy-route:")) continue;
            Matcher matcher = MARKER.matcher(text);
            while (matcher.find()) {
                CustomApiRoutes route;
                synchronized (CustomApiRoutes.class) { route = routes.get(matcher.group(1)); }
                if (route == null || (found != null && route != found)) {
                    throw new IllegalArgumentException("Expired or conflicting custom API selection");
                }
                found = route;
            }
            String clean = matcher.replaceAll("");
            if (clean.trim().isEmpty() && part.length() == 1) parts.remove(i);
            else part.put("text", clean);
        }
        if (found != null && parts.length() == 0) {
            request.remove("systemInstruction");
            request.remove("system_instruction");
        }
        return found;
    }
}
