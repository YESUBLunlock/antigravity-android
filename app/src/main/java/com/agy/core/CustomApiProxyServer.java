package com.agy.core;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local loopback HTTP proxy that translates Gemini REST/SSE requests from
 * Antigravity's language_server into OpenAI Chat Completions, OpenAI Responses,
 * Anthropic Messages, or Gemini-compatible relay endpoints.
 */
public final class CustomApiProxyServer {

    private static final String TAG = "CustomApiProxy";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 300_000;
    private static final int CONTROL_PLANE_CONNECT_TIMEOUT_MS = 3_500;
    private static final int CONTROL_PLANE_READ_TIMEOUT_MS = 8_000;
    private static final long MODELS_CACHE_TTL_MS = 5 * 60_000L;
    private static final long MODELS_FALLBACK_TTL_MS = 60_000L;
    private static final int MAX_REQUEST_BODY_BYTES = 64 * 1024 * 1024;
    private static final int MAX_HEADER_LINE_BYTES = 64 * 1024;

    private final Context appContext;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private ExecutorService executor;
    private volatile int boundPort = -1;
    private volatile byte[] cachedAvailableModelsBytes;
    private volatile String cachedAvailableModelsCacheKey = "";
    private volatile long cachedAvailableModelsExpiresAt = 0L;

    public CustomApiProxyServer(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public synchronized String start() {
        if (running.get() && boundPort > 0) {
            return getBaseUrl();
        }
        try {
            serverSocket = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
            boundPort = serverSocket.getLocalPort();
            running.set(true);
            executor = Executors.newCachedThreadPool();
            Thread acceptThread = new Thread(this::acceptLoop, "AgyCustomApiProxy");
            acceptThread.setDaemon(true);
            acceptThread.start();
            Log.i(TAG, "started on " + getBaseUrl());
            return getBaseUrl();
        } catch (IOException e) {
            Log.e(TAG, "failed to start custom API proxy", e);
            stop();
            return null;
        }
    }

    public String getBaseUrl() {
        return boundPort > 0 ? "http://127.0.0.1:" + boundPort : null;
    }

    public synchronized void stop() {
        running.set(false);
        boundPort = -1;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            serverSocket = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket client = serverSocket.accept();
                if (executor != null && !executor.isShutdown()) {
                    executor.execute(() -> handleClient(client));
                } else {
                    client.close();
                }
            } catch (IOException e) {
                if (running.get()) {
                    Log.w(TAG, "accept error", e);
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(READ_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            int firstSpace = requestLine.indexOf(' ');
            if (firstSpace <= 0) {
                sendJsonError(out, 400, "Malformed HTTP request line");
                return;
            }
            String method = requestLine.substring(0, firstSpace).trim().toUpperCase(Locale.US);
            String rest = requestLine.substring(firstSpace + 1).trim();
            int lastSpace = rest.lastIndexOf(' ');
            String fullTarget = lastSpace > 0 ? rest.substring(0, lastSpace).trim() : rest;
            if (fullTarget.isEmpty()) {
                sendJsonError(out, 400, "Malformed HTTP request target");
                return;
            }
            if (fullTarget.regionMatches(true, 0, "http://", 0, 7)
                    || fullTarget.regionMatches(true, 0, "https://", 0, 8)) {
                int schemeEnd = fullTarget.indexOf("://");
                int pathStart = fullTarget.indexOf('/', schemeEnd + 3);
                fullTarget = pathStart >= 0 ? fullTarget.substring(pathStart) : "/";
            }

            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    headers.put(line.substring(0, idx).trim().toLowerCase(Locale.US),
                            line.substring(idx + 1).trim());
                }
            }

            byte[] bodyBytes;
            try {
                bodyBytes = readRequestBody(in, headers);
            } catch (IOException bodyEx) {
                sendJsonError(out, 400, "Invalid HTTP request body: " + formatError(bodyEx));
                return;
            }
            dispatch(method, fullTarget, headers, bodyBytes, out);
        } catch (Throwable t) {
            Log.w(TAG, "client handling error: " + formatError(t));
        }
    }

    private void dispatch(String method, String fullTarget, Map<String, String> headers,
                          byte[] bodyBytes, OutputStream out) throws IOException {
        String path = fullTarget;
        String query = "";
        int qIdx = fullTarget.indexOf('?');
        if (qIdx >= 0) {
            path = fullTarget.substring(0, qIdx);
            query = fullTarget.substring(qIdx + 1);
        }

        String baseUrl = CustomApiPrefs.getBaseUrl(appContext);
        String configuredProtocol = CustomApiPrefs.getProtocol(appContext);
        String apiKey = resolveApiKey(headers, query);
        String modelOverride = CustomApiPrefs.getModelOverride(appContext);
        String protocol = CustomApiPrefs.resolveProtocol(configuredProtocol, baseUrl, modelOverride);

        if ("OPTIONS".equals(method)) {
            writeHeaders(out, 204, "No Content", "text/plain", -1, false);
            out.flush();
            return;
        }

        if (baseUrl.isEmpty()) {
            sendJsonError(out, 503, "Custom API base URL is not configured");
            return;
        }

        // Cloud Code internal control-plane endpoints (auth/user info) pass through to Google,
        // while /v1internal:fetchAvailableModels is patched to reflect Custom API availability,
        // and ALL LLM generation endpoints are strictly intercepted and routed to the user's Custom API & model.
        boolean isV1Internal = path.startsWith("/v1internal:");
        if ("/v1internal:fetchAvailableModels".equals(path)) {
            handleFetchAvailableModels(method, path, query, headers, bodyBytes, modelOverride, baseUrl, protocol, out);
            return;
        }
        boolean isV1InternalGen = "/v1internal:streamGenerateContent".equals(path)
                || "/v1internal:generateContent".equals(path)
                || "/v1internal:streamGenerateChat".equals(path)
                || "/v1internal:generateChat".equals(path);
        if (isV1Internal && !isV1InternalGen && !"/v1internal:countTokens".equals(path)) {
            if (isNonEssentialTelemetryPath(path)) {
                sendJson(out, 200, "{}");
                return;
            }
            forwardCloudCodeControlPlane(method, path, query, headers, bodyBytes, out);
            return;
        }

        // Token counting fallback (both /v1beta/...:countTokens and /v1internal:countTokens)
        if ("POST".equals(method) && path.endsWith(":countTokens")) {
            int estTokens = estimateTokensFromRequestBody(bodyBytes);
            JSONObject resp = new JSONObject();
            try {
                resp.put("totalTokens", estTokens);
            } catch (Exception ignored) {
            }
            sendJson(out, 200, resp.toString());
            return;
        }

        // Model list & model info endpoints
        if ("GET".equals(method) && isModelsEndpoint(path)) {
            handleModelsList(protocol, baseUrl, apiKey, modelOverride, path, out);
            return;
        }

        // Direct Gemini passthrough for non-v1internal paths when protocol is Gemini
        if (!isV1InternalGen && CustomApiPrefs.PROTOCOL_GEMINI.equals(protocol)) {
            forwardGeminiPassthrough(method, path, query, headers, bodyBytes, baseUrl, apiKey, modelOverride, out);
            return;
        }

        // Parse request JSON (unwrap Cloud Code {"model":..., "request":{...}} envelope if v1internal)
        JSONObject outerReq;
        try {
            String rawJson = bodyBytes.length > 0
                    ? new String(bodyBytes, StandardCharsets.UTF_8)
                    : "{}";
            outerReq = new JSONObject(rawJson);
        } catch (Exception e) {
            sendJsonError(out, 400, "Invalid JSON body: " + e.getMessage());
            return;
        }

        JSONObject geminiReq = outerReq;
        String requestedModel = extractModelFromGeminiPath(path);
        if (isV1InternalGen) {
            String envModel = outerReq.optString("model", "");
            if (!envModel.isEmpty()) {
                requestedModel = envModel.startsWith("models/") ? envModel.substring("models/".length()) : envModel;
            }
            if (outerReq.has("request") && !outerReq.isNull("request")) {
                JSONObject inner = outerReq.optJSONObject("request");
                if (inner == null) {
                    sendJsonError(out, 400, "Invalid v1internal request envelope");
                    return;
                }
                geminiReq = inner;
            }
        }

        boolean isOrchestrator = isOrchestratorRequest(requestedModel, outerReq, geminiReq);
        boolean isExecutor = !isOrchestrator && isExecutorRequest(requestedModel, outerReq, geminiReq);
        String configuredThinking = CustomApiPrefs.getThinkingLevel(appContext);
        String thinkingLevel = resolveEffectiveThinkingLevel(configuredThinking, geminiReq, requestedModel);
        String effectiveModel = !modelOverride.isEmpty() ? modelOverride : requestedModel;

        if (isOrchestrator) {
            String plannerModel = CustomApiPrefs.getOrchestratorModel(appContext);
            if (!plannerModel.isEmpty() && !isStaleOfficialPlaceholderForRelay(plannerModel, configuredProtocol, baseUrl)) {
                effectiveModel = plannerModel;
            }
        } else if (isExecutor) {
            String executorModel = CustomApiPrefs.getExecutorModel(appContext);
            if (!executorModel.isEmpty() && !isStaleOfficialPlaceholderForRelay(executorModel, configuredProtocol, baseUrl)) {
                effectiveModel = executorModel;
            }
        }

        if (effectiveModel.startsWith("models/")) {
            effectiveModel = effectiveModel.substring("models/".length()).trim();
        }
        if (effectiveModel.isEmpty()) {
            effectiveModel = CustomApiPrefs.PROTOCOL_GEMINI.equals(protocol) ? "gemini-2.5-pro" : "gpt-4o";
        }
        protocol = CustomApiPrefs.resolveProtocol(configuredProtocol, baseUrl, effectiveModel);

        boolean isStream = path.contains(":streamGenerateContent")
                || path.contains(":streamGenerateChat")
                || hasQueryParam(query, "alt", "sse");

        Log.i(TAG, "routing " + path + " -> protocol=" + protocol + " model=" + effectiveModel
                + " thinking=" + thinkingLevel + " orch=" + isOrchestrator
                + " stream=" + isStream + " v1internal=" + isV1InternalGen);

        if (CustomApiPrefs.PROTOCOL_GEMINI.equals(protocol)) {
            handleGeminiFromV1Internal(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else if (CustomApiPrefs.PROTOCOL_ANTHROPIC.equals(protocol)) {
            handleAnthropic(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else if (CustomApiPrefs.PROTOCOL_OPENAI_RESPONSES.equals(protocol)) {
            handleOpenAiResponses(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else {
            handleOpenAiChat(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        }
    }

    // -------------------------------------------------------------------------
    // 1. Gemini Passthrough (with optional Model Override & API Key injection)
    // -------------------------------------------------------------------------

    private void handleFetchAvailableModels(String method, String path, String query,
                                            Map<String, String> headers, byte[] bodyBytes,
                                            String modelOverride, String baseUrl, String protocol, OutputStream out) throws IOException {
        long now = System.currentTimeMillis();
        String safeOverride = modelOverride == null ? "" : modelOverride;
        String cacheKey = safeOverride + "|" + (baseUrl == null ? "" : baseUrl) + "|" + (protocol == null ? "" : protocol);
        byte[] cached = cachedAvailableModelsBytes;
        if (cached != null && now < cachedAvailableModelsExpiresAt && cacheKey.equals(cachedAvailableModelsCacheKey)) {
            writeHeaders(out, 200, "OK", "application/json; charset=utf-8", cached.length, false);
            out.write(cached);
            out.flush();
            return;
        }

        String targetUrl = CustomApiPrefs.DEFAULT_CLOUD_CODE_ENDPOINT + path
                + (query == null || query.isEmpty() ? "" : "?" + query);
        int code;
        String ct;
        byte[] respBytes;
        try {
            HttpURLConnection conn = openConnection(targetUrl, method);
            conn.setConnectTimeout(CONTROL_PLANE_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(CONTROL_PLANE_READ_TIMEOUT_MS);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                String k = e.getKey();
                if ("host".equals(k) || "content-length".equals(k) || "transfer-encoding".equals(k)
                        || "connection".equals(k) || "accept-encoding".equals(k)) {
                    continue;
                }
                conn.setRequestProperty(k, e.getValue());
            }
            if (bodyBytes.length > 0 && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
                conn.setDoOutput(true);
                try (OutputStream cos = conn.getOutputStream()) {
                    cos.write(bodyBytes);
                }
            }
            code = conn.getResponseCode();
            ct = conn.getContentType();
            if (ct == null || ct.isEmpty()) ct = "application/json; charset=utf-8";
            try (InputStream respIn = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
                respBytes = respIn != null ? readAllBytes(respIn) : new byte[0];
            }
            if (code >= 400) {
                conn.disconnect();
            }
        } catch (IOException ioEx) {
            Log.w(TAG, "fetchAvailableModels upstream unreachable, using local fallback: " + ioEx.getMessage());
            byte[] fallback = buildLocalAvailableModelsFallback(safeOverride);
            cachedAvailableModelsBytes = fallback;
            cachedAvailableModelsCacheKey = cacheKey;
            cachedAvailableModelsExpiresAt = System.currentTimeMillis() + MODELS_FALLBACK_TTL_MS;
            writeHeaders(out, 200, "OK", "application/json; charset=utf-8", fallback.length, false);
            out.write(fallback);
            out.flush();
            return;
        }

        if (code == 200 && respBytes.length > 0) {
            try {
                JSONObject root = new JSONObject(new String(respBytes, StandardCharsets.UTF_8));
                JSONObject modelsObj = root.optJSONObject("models");
                if (modelsObj != null) {
                    String defId = root.optString("defaultAgentModelId", "");
                    Iterator<String> it = modelsObj.keys();
                    boolean labeledDefault = false;
                    JSONObject firstInfo = null;
                    while (it.hasNext()) {
                        String mid = it.next();
                        JSONObject info = modelsObj.optJSONObject(mid);
                        if (info == null) continue;
                        if (firstInfo == null) firstInfo = info;
                        info.put("disabled", false);
                        JSONObject quota = info.optJSONObject("quotaInfo");
                        if (quota == null) {
                            quota = new JSONObject();
                            info.put("quotaInfo", quota);
                        }
                        quota.put("remainingFraction", 1.0);
                        if (!safeOverride.isEmpty() && ((!defId.isEmpty() && defId.equals(mid)) || (!labeledDefault && defId.isEmpty()))) {
                            info.put("displayName", safeOverride + " (Custom API)");
                            info.put("tagTitle", "Custom API");
                            labeledDefault = true;
                        }
                    }
                    if (!safeOverride.isEmpty() && !labeledDefault && firstInfo != null) {
                        firstInfo.put("displayName", safeOverride + " (Custom API)");
                        firstInfo.put("tagTitle", "Custom API");
                    }
                }
                byte[] modified = root.toString().getBytes(StandardCharsets.UTF_8);
                cachedAvailableModelsBytes = modified;
                cachedAvailableModelsCacheKey = cacheKey;
                cachedAvailableModelsExpiresAt = System.currentTimeMillis() + MODELS_CACHE_TTL_MS;
                writeHeaders(out, 200, "OK", "application/json; charset=utf-8", modified.length, false);
                out.write(modified);
                out.flush();
                return;
            } catch (Exception ex) {
                Log.w(TAG, "fetchAvailableModels rewrite skipped: " + ex.getMessage());
            }
        }
        if (code >= 400 && respBytes.length == 0) {
            sendJsonError(out, code, "Upstream Cloud Code HTTP " + code);
            return;
        }
        writeHeaders(out, code, statusText(code), ct, respBytes.length, false);
        out.write(respBytes);
        out.flush();
    }

    private static byte[] buildLocalAvailableModelsFallback(String modelOverride) {
        try {
            String modelId = (modelOverride != null && !modelOverride.isEmpty()) ? modelOverride : "gemini-2.5-pro";
            JSONObject quota = new JSONObject();
            quota.put("remainingFraction", 1.0);
            JSONObject info = new JSONObject();
            info.put("displayName", modelId + " (Custom API)");
            info.put("tagTitle", "Custom API");
            info.put("disabled", false);
            info.put("quotaInfo", quota);
            JSONObject models = new JSONObject();
            models.put(modelId, info);
            JSONObject root = new JSONObject();
            root.put("models", models);
            root.put("defaultAgentModelId", modelId);
            return root.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "{\"models\":{}}".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static int estimateTokensFromRequestBody(byte[] bodyBytes) {
        if (bodyBytes == null || bodyBytes.length == 0) return 1;
        String text = new String(bodyBytes, StandardCharsets.UTF_8);
        int asciiChars = 0;
        int cjkChars = 0;
        int otherChars = 0;
        int mediaBlobTokens = 0;
        int n = text.length();
        boolean mayHaveInlineData = n > 1024 && text.contains("\"data\"");
        for (int i = 0; i < n; i++) {
            if (mayHaveInlineData && text.charAt(i) == '"' && text.startsWith("\"data\"", i)) {
                int j = i + 6;
                while (j < n && (text.charAt(j) == ' ' || text.charAt(j) == '\t' || text.charAt(j) == '\n' || text.charAt(j) == '\r')) {
                    j++;
                }
                if (j < n && text.charAt(j) == ':') {
                    j++;
                    while (j < n && (text.charAt(j) == ' ' || text.charAt(j) == '\t' || text.charAt(j) == '\n' || text.charAt(j) == '\r')) {
                        j++;
                    }
                    if (j < n && text.charAt(j) == '"') {
                        int valStart = j + 1;
                        int valEnd = valStart;
                        boolean allBase64 = true;
                        while (valEnd < n && text.charAt(valEnd) != '"') {
                            char ch = text.charAt(valEnd);
                            if (ch == '\\') {
                                allBase64 = false;
                                break;
                            }
                            if (!((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                                    || (ch >= '0' && ch <= '9') || ch == '+' || ch == '/'
                                    || ch == '=' || ch == '-' || ch == '_' || ch == '\r' || ch == '\n')) {
                                allBase64 = false;
                                break;
                            }
                            valEnd++;
                        }
                        if (allBase64 && valEnd < n && (valEnd - valStart) >= 512) {
                            mediaBlobTokens += 512;
                            i = valEnd;
                            continue;
                        }
                    }
                }
            }
            char c = text.charAt(i);
            if (c < 128) {
                asciiChars++;
            } else if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)
                    || (c >= 0x3000 && c <= 0x303F) || (c >= 0xFF00 && c <= 0xFFEF)) {
                cjkChars++;
            } else {
                otherChars++;
            }
        }
        // JSON envelope punctuation/keys inflate raw ASCII by ~15%
        double est = (asciiChars * 0.85) / 4.0 + (cjkChars / 1.5) + (otherChars / 2.5) + mediaBlobTokens;
        return Math.max(1, (int) Math.round(est));
    }

    private void forwardCloudCodeControlPlane(String method, String path, String query,
                                              Map<String, String> headers, byte[] bodyBytes,
                                              OutputStream out) throws IOException {
        String targetUrl = CustomApiPrefs.DEFAULT_CLOUD_CODE_ENDPOINT + path
                + (query == null || query.isEmpty() ? "" : "?" + query);
        HttpURLConnection conn = openConnection(targetUrl, method);
        conn.setConnectTimeout(CONTROL_PLANE_CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(CONTROL_PLANE_READ_TIMEOUT_MS);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String k = e.getKey();
            if ("host".equals(k) || "content-length".equals(k) || "transfer-encoding".equals(k)
                    || "connection".equals(k) || "accept-encoding".equals(k)) {
                continue;
            }
            conn.setRequestProperty(k, e.getValue());
        }
        if (bodyBytes.length > 0 && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
            conn.setDoOutput(true);
            try (OutputStream cos = conn.getOutputStream()) {
                cos.write(bodyBytes);
            }
        }
        int code = conn.getResponseCode();
        String ct = conn.getContentType();
        if (ct == null || ct.isEmpty()) ct = "application/json; charset=utf-8";
        boolean sse = ct.toLowerCase(Locale.US).contains("text/event-stream");
        try (InputStream respIn = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
            if (sse) {
                writeHeaders(out, code, statusText(code), ct, -1, true);
                if (respIn != null) {
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = respIn.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } else {
                byte[] respBytes = respIn != null ? readAllBytes(respIn) : new byte[0];
                writeHeaders(out, code, statusText(code), ct, respBytes.length, false);
                out.write(respBytes);
                out.flush();
            }
        }
        if (code >= 400) {
            conn.disconnect();
        }
    }

    private static boolean isNonEssentialTelemetryPath(String path) {
        if (path == null) return false;
        String p = path.toLowerCase(Locale.US);
        return p.startsWith("/v1internal:record")
                || p.startsWith("/v1internal:log")
                || p.startsWith("/v1internal:report");
    }

    private static boolean isOrchestratorRequest(String requestedModel, JSONObject outerReq, JSONObject geminiReq) {
        String rm = requestedModel == null ? "" : requestedModel.toLowerCase(Locale.US);
        if (rm.contains("orchestrator") || rm.contains("planner")) return true;
        String reqType = outerReq != null ? outerReq.optString("requestType", "").toLowerCase(Locale.US) : "";
        if (reqType.contains("orchestrator") || reqType.contains("planner")) return true;
        String sys = extractSystemInstruction(geminiReq);
        if (!sys.isEmpty()) {
            String head = sys.length() > 400 ? sys.substring(0, 400).toLowerCase(Locale.US) : sys.toLowerCase(Locale.US);
            if (head.contains("you are an orchestrator") || head.contains("orchestrator agent")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExecutorRequest(String requestedModel, JSONObject outerReq, JSONObject geminiReq) {
        String rm = requestedModel == null ? "" : requestedModel.toLowerCase(Locale.US);
        if (rm.contains("executor") || rm.contains("subagent") || rm.contains("worker")) return true;
        String reqType = outerReq != null ? outerReq.optString("requestType", "").toLowerCase(Locale.US) : "";
        if (reqType.contains("executor") || reqType.contains("subagent") || reqType.contains("worker")) return true;
        String sys = extractSystemInstruction(geminiReq);
        if (!sys.isEmpty()) {
            String head = sys.length() > 400 ? sys.substring(0, 400).toLowerCase(Locale.US) : sys.toLowerCase(Locale.US);
            if (head.contains("you are an executor") || head.contains("executor agent")) {
                return true;
            }
        }
        return false;
    }

    private static String resolveEffectiveThinkingLevel(String configuredLevel, JSONObject geminiReq, String requestedModel) {
        String norm = CustomApiPrefs.normalizeThinkingLevel(configuredLevel);
        if (!CustomApiPrefs.THINKING_AUTO.equals(norm)) {
            return norm;
        }
        // In Auto mode, respect the native client's thinkingConfig / model suffix
        // instead of silently dropping it when translating to OpenAI/Anthropic/Gemini relays.
        if (geminiReq != null) {
            JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
            if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");
            if (genCfg != null) {
                JSONObject tc = genCfg.optJSONObject("thinkingConfig");
                if (tc == null) tc = genCfg.optJSONObject("thinking_config");
                if (tc != null) {
                    String nativeLevel = tc.optString("thinkingLevel", tc.optString("thinking_level", "")).trim();
                    if (!nativeLevel.isEmpty()) {
                        return CustomApiPrefs.normalizeThinkingLevel(nativeLevel);
                    }
                    if (tc.has("thinkingBudget") || tc.has("thinking_budget")) {
                        int b = tc.has("thinkingBudget") ? tc.optInt("thinkingBudget", -1) : tc.optInt("thinking_budget", -1);
                        if (b == 0) return CustomApiPrefs.THINKING_OFF;
                        if (b > 0 && b <= 1536) return CustomApiPrefs.THINKING_MINIMAL;
                        if (b > 1536 && b <= 4096) return CustomApiPrefs.THINKING_LOW;
                        if (b > 4096 && b <= 12288) return CustomApiPrefs.THINKING_MEDIUM;
                        if (b > 12288 && b <= 24576) return CustomApiPrefs.THINKING_HIGH;
                        if (b > 24576) return CustomApiPrefs.THINKING_XHIGH;
                    }
                    if (tc.has("includeThoughts") && !tc.optBoolean("includeThoughts", true)) {
                        return CustomApiPrefs.THINKING_OFF;
                    }
                }
            }
        }
        if (requestedModel != null && !requestedModel.isEmpty()) {
            String rm = requestedModel.toLowerCase(Locale.US);
            if (rm.contains("xhigh") || rm.contains("extra-high") || rm.contains("max-thinking")) return CustomApiPrefs.THINKING_XHIGH;
            if (rm.endsWith("-high") || rm.contains("(high)")) return CustomApiPrefs.THINKING_HIGH;
            if (rm.endsWith("-medium") || rm.contains("(medium)")) return CustomApiPrefs.THINKING_MEDIUM;
            if (rm.endsWith("-low") || rm.contains("(low)")) return CustomApiPrefs.THINKING_LOW;
            if (rm.endsWith("-minimal") || rm.contains("(minimal)")) return CustomApiPrefs.THINKING_MINIMAL;
        }
        return CustomApiPrefs.THINKING_AUTO;
    }

    private static int thinkingBudgetForLevel(String level) {
        String l = CustomApiPrefs.normalizeThinkingLevel(level);
        if (CustomApiPrefs.THINKING_AUTO.equals(l)) return -1;
        if (CustomApiPrefs.THINKING_OFF.equals(l)) return 0;
        if (CustomApiPrefs.THINKING_MINIMAL.equals(l)) return 1024;
        if (CustomApiPrefs.THINKING_LOW.equals(l)) return 2048;
        if (CustomApiPrefs.THINKING_MEDIUM.equals(l)) return 8192;
        if (CustomApiPrefs.THINKING_HIGH.equals(l)) return 16384;
        if (CustomApiPrefs.THINKING_XHIGH.equals(l)) return 32768;
        return 8192;
    }

    private static boolean isStaleOfficialPlaceholderForRelay(String candidateModel, String configuredProtocol, String baseUrl) {
        if (candidateModel == null || candidateModel.isEmpty()) return false;
        String m = candidateModel.toLowerCase(Locale.US);
        boolean isInternalPlaceholder = m.startsWith("gemini-4-") || m.contains("placeholder");
        if (!isInternalPlaceholder) return false;
        String u = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.US);
        return !u.contains("googleapis.com") && !CustomApiPrefs.PROTOCOL_GEMINI.equals(configuredProtocol);
    }

    private static boolean isOpenAiReasoningModel(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        if (m.contains("gpt-5-chat") || m.contains("gpt-6-chat") || m.contains("gpt-7-chat")) return false;
        return m.matches(".*(^|[-_/])(o1|o3|o4|gpt-5|gpt-6|gpt-7|codex|reasoning|astra|sol)($|[-_./:]).*");
    }

    private static boolean isDeepSeekReasonerModel(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return m.contains("deepseek-reasoner") || m.contains("deepseek-r1")
                || m.matches(".*(^|[-_/])r1($|[-_.0-9]).*");
    }

    private static boolean supportsAnthropicThinking(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        if (m.contains("claude-3-5") || m.contains("claude-3.5") || m.contains("claude-3-opus")
                || m.contains("claude-3-sonnet") || m.contains("claude-3-haiku")) {
            return false;
        }
        return m.contains("claude-3-7") || m.contains("claude-3.7")
                || m.contains("claude-sonnet-4") || m.contains("claude-opus-4")
                || m.contains("claude-haiku-4") || m.contains("claude-4")
                || (m.contains("claude") && m.contains("thinking"));
    }

    private static boolean isGemini3Model(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return m.contains("gemini-3") || m.contains("gemini3");
    }

    private static boolean isGemini25Model(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return m.contains("gemini-2.5") || m.contains("gemini-2-5");
    }

    private static boolean supportsGeminiThinking(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return isGemini25Model(m) || isGemini3Model(m)
                || (m.contains("gemini") && m.contains("thinking"));
    }

    private static boolean supportsOpenAiReasoningEffort(String model) {
        if (model == null) return false;
        // DeepSeek Reasoner natively thinks and many relays reject reasoning_effort with 400.
        if (isDeepSeekReasonerModel(model)) return false;
        if (isOpenAiReasoningModel(model)) return true;
        String m = model.toLowerCase(Locale.US);
        return supportsGeminiThinking(m) || supportsAnthropicThinking(m)
                || m.contains("grok-3-mini") || m.contains("qwq") || m.contains("qwen3")
                || m.contains("thinking");
    }

    /**
     * Maps normalized thinking level to a relay-safe OpenAI reasoning_effort value
     * tailored to the target model family. Returns null when the field must be omitted.
     */
    private static String mapOpenAiReasoningEffort(String model, String level) {
        if (!supportsOpenAiReasoningEffort(model)) return null;
        String norm = CustomApiPrefs.normalizeThinkingLevel(level);
        if (CustomApiPrefs.THINKING_AUTO.equals(norm) || CustomApiPrefs.THINKING_OFF.equals(norm)) {
            return null;
        }
        String m = model.toLowerCase(Locale.US);
        if (m.contains("grok-3-mini")) {
            return (CustomApiPrefs.THINKING_MINIMAL.equals(norm) || CustomApiPrefs.THINKING_LOW.equals(norm))
                    ? "low" : "high";
        }
        if (CustomApiPrefs.THINKING_MINIMAL.equals(norm)) {
            if (m.contains("gpt-5") && !m.contains("gpt-5-chat")) {
                return "minimal";
            }
            return "low";
        }
        if (CustomApiPrefs.THINKING_XHIGH.equals(norm)) {
            // Most OpenAI-compatible relays strictly validate effort in {low, medium, high}.
            return "high";
        }
        return norm;
    }

    private static String mapGemini3ThinkingLevel(String model, String level) {
        String norm = CustomApiPrefs.normalizeThinkingLevel(level);
        boolean isPro = model != null && model.toLowerCase(Locale.US).contains("pro");
        if (CustomApiPrefs.THINKING_OFF.equals(norm) || CustomApiPrefs.THINKING_MINIMAL.equals(norm)) {
            return isPro ? "LOW" : "MINIMAL";
        }
        if (CustomApiPrefs.THINKING_LOW.equals(norm)) return "LOW";
        if (CustomApiPrefs.THINKING_MEDIUM.equals(norm)) return "MEDIUM";
        if (CustomApiPrefs.THINKING_HIGH.equals(norm) || CustomApiPrefs.THINKING_XHIGH.equals(norm)) return "HIGH";
        return null;
    }

    private void handleGeminiFromV1Internal(JSONObject geminiReq, String baseUrl, String apiKey,
                                            String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            // Strip Google-internal cachedContent handles when routing to third-party relays
            // so relays do not 404 or reject requests.
            String lowerBase = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.US);
            if (!lowerBase.contains("googleapis.com")) {
                geminiReq.remove("cachedContent");
                geminiReq.remove("cached_content");
            }

            JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
            if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");

            if (!supportsGeminiThinking(model)) {
                // Non-thinking Gemini models (e.g. 2.0-flash, 1.5-pro) reject thinkingConfig with 400.
                if (genCfg != null) {
                    genCfg.remove("thinkingConfig");
                    genCfg.remove("thinking_config");
                }
            } else {
                if (genCfg == null) {
                    genCfg = new JSONObject();
                    geminiReq.put("generationConfig", genCfg);
                }
                JSONObject tc = genCfg.optJSONObject("thinkingConfig");
                if (tc == null) tc = genCfg.optJSONObject("thinking_config");
                String normLevel = CustomApiPrefs.normalizeThinkingLevel(thinkingLevel);

                if (isGemini3Model(model)) {
                    // Gemini 3 uses thinkingLevel and rejects simultaneous thinkingBudget + thinkingLevel.
                    String g3Level = mapGemini3ThinkingLevel(model, normLevel);
                    if (g3Level != null) {
                        if (tc == null) {
                            tc = new JSONObject();
                            genCfg.put("thinkingConfig", tc);
                        }
                        tc.remove("thinkingBudget");
                        tc.remove("thinking_budget");
                        tc.remove("thinking_level");
                        tc.put("thinkingLevel", g3Level);
                        if (CustomApiPrefs.THINKING_OFF.equals(normLevel)) {
                            tc.put("includeThoughts", false);
                        } else {
                            tc.put("includeThoughts", true);
                        }
                    } else if (tc != null) {
                        String rawLvl = tc.optString("thinkingLevel", tc.optString("thinking_level", "")).trim();
                        if (!rawLvl.isEmpty()) {
                            tc.remove("thinkingBudget");
                            tc.remove("thinking_budget");
                            tc.remove("thinking_level");
                            String mappedRaw = mapGemini3ThinkingLevel(model, rawLvl);
                            if (mappedRaw != null) {
                                tc.put("thinkingLevel", mappedRaw);
                            } else {
                                tc.remove("thinkingLevel");
                            }
                        }
                    }
                } else {
                    // Gemini 2.5 uses numeric thinkingBudget and rejects thinkingLevel string.
                    int budget = thinkingBudgetForLevel(normLevel);
                    if (budget >= 0) {
                        if (tc == null) {
                            tc = new JSONObject();
                            genCfg.put("thinkingConfig", tc);
                        }
                        tc.remove("thinkingLevel");
                        tc.remove("thinking_level");
                        tc.remove("thinking_budget");
                        boolean is25Pro = model != null && model.toLowerCase(Locale.US).contains("2.5-pro");
                        int effBudget = budget > 24576 ? 24576 : budget;
                        if (effBudget == 0 && is25Pro) {
                            // gemini-2.5-pro rejects thinkingBudget=0 (minimum is 128).
                            effBudget = 128;
                        }
                        tc.put("thinkingBudget", effBudget);
                        if (effBudget > 0) {
                            tc.put("includeThoughts", true);
                        } else {
                            tc.remove("includeThoughts");
                        }
                    } else if (tc != null && (tc.has("thinkingLevel") || tc.has("thinking_level"))) {
                        String rawLvl = tc.optString("thinkingLevel", tc.optString("thinking_level", ""));
                        tc.remove("thinkingLevel");
                        tc.remove("thinking_level");
                        int derived = thinkingBudgetForLevel(rawLvl);
                        if (derived >= 0) {
                            tc.put("thinkingBudget", Math.min(24576, derived));
                        }
                    }
                }
            }
            String geminiPath = "/v1beta/models/" + model + (isStream ? ":streamGenerateContent" : ":generateContent");
            String query = isStream ? "alt=sse" : "";
            String targetUrl = joinGeminiUrl(baseUrl, geminiPath, query);
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            reqHeaders.put("Content-Type", "application/json; charset=utf-8");
            if (!apiKey.isEmpty()) {
                String cleanKey = stripBearer(apiKey);
                if (lowerBase.contains("googleapis.com")) {
                    if (cleanKey.startsWith("ya29.")) {
                        reqHeaders.put("Authorization", formatBearer(cleanKey));
                    } else {
                        reqHeaders.put("x-goog-api-key", cleanKey);
                    }
                } else {
                    reqHeaders.put("x-goog-api-key", cleanKey);
                    reqHeaders.put("Authorization", formatBearer(cleanKey));
                }
            }
            byte[] reqBytes = geminiReq.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = postWithRetry(targetUrl, reqHeaders, reqBytes, "Gemini", model);
            int code = conn.getResponseCode();
            if (code >= 400) {
                String err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                sendJsonError(out, code, "Upstream Gemini error (" + code + "): " + err);
                return;
            }
            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
                    headersWritten = true;
                    BufferedReader reader = new BufferedReader(new InputStreamReader(respIn, StandardCharsets.UTF_8), 1024);
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("data:")) continue;
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        if (data.startsWith("{")) {
                            boolean alreadyWrapped = data.startsWith("{\"response\"") || data.startsWith("{\"error\"");
                            String payloadStr = (wrapV1Internal && !alreadyWrapped)
                                    ? ("{\"response\":" + data + "}")
                                    : data;
                            byte[] frame = ("data: " + payloadStr + "\n\n").getBytes(StandardCharsets.UTF_8);
                            out.write(frame);
                            out.flush();
                        }
                    }
                    out.flush();
                } else {
                    String respStr = readStreamAsString(respIn).trim();
                    JSONObject resp = new JSONObject(respStr);
                    boolean alreadyWrapped = resp.has("response") && resp.optJSONObject("response") != null;
                    sendJson(out, 200, (wrapV1Internal && !alreadyWrapped)
                            ? wrapResponseIfNeeded(resp, true).toString()
                            : resp.toString());
                }
            } catch (Exception streamEx) {
                Log.e(TAG, "Gemini stream read error: " + formatError(streamEx), streamEx);
                conn.disconnect();
                if (!headersWritten) {
                    sendJsonError(out, 502, "Proxy error (Gemini): " + formatError(streamEx));
                } else {
                    tryWriteSseError(out, 502, "Proxy stream error (Gemini): " + formatError(streamEx));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Gemini v1internal proxy failed: " + formatError(e), e);
            if (!headersWritten) {
                sendJsonError(out, 502, "Proxy error (Gemini): " + formatError(e));
            } else {
                tryWriteSseError(out, 502, "Proxy error (Gemini): " + formatError(e));
            }
        }
    }

    private static JSONObject wrapResponseIfNeeded(JSONObject geminiChunk, boolean wrapV1Internal)
            throws Exception {
        if (!wrapV1Internal) return geminiChunk;
        JSONObject wrapped = new JSONObject();
        wrapped.put("response", geminiChunk);
        return wrapped;
    }

    private void forwardGeminiPassthrough(String method, String path, String query,
                                          Map<String, String> headers, byte[] bodyBytes,
                                          String baseUrl, String apiKey, String modelOverride,
                                          OutputStream out) throws IOException {
        String effectivePath = path;
        if (!modelOverride.isEmpty()) {
            String requestedModel = extractModelFromGeminiPath(path);
            if (!requestedModel.isEmpty()) {
                String cleanOverride = modelOverride.startsWith("models/")
                        ? modelOverride.substring("models/".length()).trim()
                        : modelOverride;
                String needle = "/models/" + requestedModel;
                int pos = path.indexOf(needle);
                if (pos >= 0 && !cleanOverride.isEmpty()) {
                    effectivePath = path.substring(0, pos) + "/models/" + cleanOverride + path.substring(pos + needle.length());
                }
            }
        }
        String targetUrl = joinGeminiUrl(baseUrl, effectivePath, query);
        String lowerBase = baseUrl == null ? "" : baseUrl.toLowerCase(Locale.US);
        HttpURLConnection conn = openConnection(targetUrl, method);
        conn.setRequestProperty("Content-Type",
                headers.getOrDefault("content-type", "application/json; charset=utf-8"));
        if (!apiKey.isEmpty()) {
            String cleanKey = stripBearer(apiKey);
            if (lowerBase.contains("googleapis.com")) {
                if (cleanKey.startsWith("ya29.")) {
                    conn.setRequestProperty("Authorization", formatBearer(cleanKey));
                } else {
                    conn.setRequestProperty("x-goog-api-key", cleanKey);
                }
            } else {
                conn.setRequestProperty("x-goog-api-key", cleanKey);
                conn.setRequestProperty("Authorization", formatBearer(cleanKey));
            }
        } else {
            String auth = headers.get("authorization");
            if (auth != null && !auth.isEmpty()) {
                conn.setRequestProperty("Authorization", auth);
            }
        }
        String accept = headers.get("accept");
        if (accept != null && !accept.isEmpty()) {
            conn.setRequestProperty("Accept", accept);
        }
        if (bodyBytes.length > 0 && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
            conn.setDoOutput(true);
            try (OutputStream cos = conn.getOutputStream()) {
                cos.write(bodyBytes);
            }
        }
        int code = conn.getResponseCode();
        String ct = conn.getContentType();
        if (ct == null || ct.isEmpty()) ct = "application/json; charset=utf-8";
        boolean sse = ct.toLowerCase(Locale.US).contains("text/event-stream");
        try (InputStream respIn = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
            if (sse) {
                writeHeaders(out, code, statusText(code), ct, -1, true);
                if (respIn != null) {
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = respIn.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } else {
                byte[] respBytes = respIn != null ? readAllBytes(respIn) : new byte[0];
                if (code >= 400 && respBytes.length == 0) {
                    sendJsonError(out, code, "Upstream Gemini HTTP " + code);
                } else {
                    writeHeaders(out, code, statusText(code), ct, respBytes.length, false);
                    out.write(respBytes);
                    out.flush();
                }
            }
        }
        if (code >= 400) {
            conn.disconnect();
        }
    }

    // -------------------------------------------------------------------------
    // 2. OpenAI Chat Completions (/v1/chat/completions)
    // -------------------------------------------------------------------------

    private void handleOpenAiChat(JSONObject geminiReq, String baseUrl, String apiKey,
                                  String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            JSONObject payload = buildOpenAiChatRequest(geminiReq, model, thinkingLevel, isStream);
            String endpoint = resolveOpenAiEndpoint(baseUrl, "/chat/completions");
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            reqHeaders.put("Content-Type", "application/json; charset=utf-8");
            if (!apiKey.isEmpty()) {
                reqHeaders.put("Authorization", formatBearer(apiKey));
                reqHeaders.put("api-key", stripBearer(apiKey));
            }
            byte[] reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = postWithRetry(endpoint, reqHeaders, reqBytes, "OpenAI Chat", model);
            int code = conn.getResponseCode();
            if (code >= 400) {
                String err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                sendJsonError(out, code, "Upstream OpenAI error (" + code + "): " + err);
                return;
            }

            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    headersWritten = true;
                    streamOpenAiChatToGemini(respIn, wrapV1Internal, out);
                } else {
                    String respStr = readStreamAsString(respIn);
                    JSONObject oai = new JSONObject(respStr);
                    JSONObject geminiResp = openAiChatResponseToGemini(oai);
                    sendJson(out, 200, wrapResponseIfNeeded(geminiResp, wrapV1Internal).toString());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "OpenAI chat proxy failed: " + formatError(e), e);
            if (!headersWritten) {
                sendJsonError(out, 502, "Proxy error (OpenAI): " + formatError(e));
            } else {
                tryWriteSseError(out, 502, "Proxy stream error (OpenAI): " + formatError(e));
            }
        }
    }

    static JSONObject buildOpenAiChatRequest(JSONObject geminiReq, String model, String thinkingLevel, boolean isStream)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("stream", isStream);
        String mappedEffort = mapOpenAiReasoningEffort(model, thinkingLevel);
        if (mappedEffort != null) {
            req.put("reasoning_effort", mappedEffort);
        }
        if (isStream) {
            JSONObject streamOpts = new JSONObject();
            streamOpts.put("include_usage", true);
            req.put("stream_options", streamOpts);
        }

        JSONArray messages = new JSONArray();
        String systemText = extractSystemInstruction(geminiReq);
        if (!systemText.isEmpty()) {
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemText);
            messages.put(sysMsg);
        }

        Map<String, Deque<String>> pendingCallIdsByName = new HashMap<>();
        JSONArray contents = geminiReq.optJSONArray("contents");
        if (contents != null) {
            for (int i = 0; i < contents.length(); i++) {
                JSONObject item = contents.optJSONObject(i);
                if (item == null) continue;
                String role = item.optString("role", "user");
                JSONArray parts = item.optJSONArray("parts");
                if (parts == null) continue;

                if ("model".equals(role) || "assistant".equals(role)) {
                    StringBuilder textBuf = new StringBuilder();
                    JSONArray toolCalls = new JSONArray();
                    List<JSONObject> toolResultMsgs = new ArrayList<>();
                    for (int p = 0; p < parts.length(); p++) {
                        JSONObject part = parts.optJSONObject(p);
                        if (part == null) continue;
                        if (part.optBoolean("thought", false)) continue;
                        if (part.has("text")) {
                            textBuf.append(part.optString("text", ""));
                        }
                        JSONObject fc = part.optJSONObject("functionCall");
                        if (fc == null) fc = part.optJSONObject("function_call");
                        if (fc != null) {
                            String name = fc.optString("name", "tool");
                            Object argsObj = fc.opt("args");
                            String canonicalArgs = argsObj != null ? canonicalJsonString(argsObj) : "{}";
                            String callId = fc.optString("id", "").trim();
                            if (callId.isEmpty()) {
                                callId = deterministicCallId("call", i, p, name, canonicalArgs);
                            }
                            enqueueCallId(pendingCallIdsByName, name, callId);
                            JSONObject fn = new JSONObject();
                            fn.put("name", name);
                            fn.put("arguments", canonicalArgs);
                            JSONObject tc = new JSONObject();
                            tc.put("id", callId);
                            tc.put("type", "function");
                            tc.put("function", fn);
                            toolCalls.put(tc);
                        }
                        // Gemini 4 / Antigravity CCPA emits functionResponse inside role="model"
                        // content blocks; always convert them to standard OpenAI role="tool" messages!
                        JSONObject fr = part.optJSONObject("functionResponse");
                        if (fr == null) fr = part.optJSONObject("function_response");
                        if (fr != null) {
                            String name = fr.optString("name", "tool");
                            String callId = consumeCallId(pendingCallIdsByName, name,
                                    fr.optString("id", "").trim(), "call", i, p);
                            JSONObject tm = new JSONObject();
                            tm.put("role", "tool");
                            tm.put("tool_call_id", callId);
                            tm.put("content", extractFunctionResponseContent(fr));
                            toolResultMsgs.add(tm);
                        }
                    }
                    if (textBuf.length() > 0 || toolCalls.length() > 0 || toolResultMsgs.isEmpty()) {
                        JSONObject msg = new JSONObject();
                        msg.put("role", "assistant");
                        if (textBuf.length() > 0) {
                            msg.put("content", textBuf.toString());
                        } else if (toolCalls.length() == 0) {
                            msg.put("content", "");
                        }
                        if (toolCalls.length() > 0) {
                            msg.put("tool_calls", toolCalls);
                        }
                        messages.put(msg);
                    }
                    for (JSONObject tm : toolResultMsgs) {
                        messages.put(tm);
                    }
                } else {
                    JSONArray contentParts = new JSONArray();
                    boolean hasMedia = false;
                    StringBuilder textBuf = new StringBuilder();
                    List<JSONObject> toolResultMsgs = new ArrayList<>();
                    for (int p = 0; p < parts.length(); p++) {
                        JSONObject part = parts.optJSONObject(p);
                        if (part == null) continue;
                        if (part.has("text")) {
                            String t = part.optString("text", "");
                            if (!t.isEmpty()) {
                                textBuf.append(t);
                                JSONObject tp = new JSONObject();
                                tp.put("type", "text");
                                tp.put("text", t);
                                contentParts.put(tp);
                            }
                        }
                        JSONObject inline = part.optJSONObject("inlineData");
                        if (inline == null) inline = part.optJSONObject("inline_data");
                        if (inline != null) {
                            String mime = inline.optString("mimeType", inline.optString("mime_type", "image/png"));
                            String data = inline.optString("data", "");
                            if (!data.isEmpty() && mime.startsWith("image/")) {
                                hasMedia = true;
                                JSONObject imgUrl = new JSONObject();
                                imgUrl.put("url", "data:" + mime + ";base64," + data);
                                JSONObject ip = new JSONObject();
                                ip.put("type", "image_url");
                                ip.put("image_url", imgUrl);
                                contentParts.put(ip);
                            } else {
                                String decoded = decodeInlineText(inline);
                                if (!decoded.isEmpty()) {
                                    textBuf.append(decoded);
                                    JSONObject tp = new JSONObject();
                                    tp.put("type", "text");
                                    tp.put("text", decoded);
                                    contentParts.put(tp);
                                }
                            }
                        }
                        JSONObject fr = part.optJSONObject("functionResponse");
                        if (fr == null) fr = part.optJSONObject("function_response");
                        if (fr != null) {
                            String name = fr.optString("name", "tool");
                            String callId = consumeCallId(pendingCallIdsByName, name,
                                    fr.optString("id", "").trim(), "call", i, p);
                            JSONObject tm = new JSONObject();
                            tm.put("role", "tool");
                            tm.put("tool_call_id", callId);
                            tm.put("content", extractFunctionResponseContent(fr));
                            toolResultMsgs.add(tm);
                        }
                    }
                    for (JSONObject tm : toolResultMsgs) {
                        messages.put(tm);
                    }
                    if (hasMedia) {
                        JSONObject msg = new JSONObject();
                        msg.put("role", "user");
                        msg.put("content", contentParts);
                        messages.put(msg);
                    } else if (textBuf.length() > 0 || toolResultMsgs.isEmpty()) {
                        JSONObject msg = new JSONObject();
                        msg.put("role", "user");
                        msg.put("content", textBuf.toString());
                        messages.put(msg);
                    }
                }
            }
        }
        req.put("messages", messages);

        JSONArray oaiTools = convertGeminiToolsToOpenAi(geminiReq.optJSONArray("tools"));
        if (oaiTools.length() > 0) {
            req.put("tools", oaiTools);
            Object toolChoice = mapGeminiToolChoiceForOpenAi(geminiReq, false);
            if (toolChoice != null) {
                req.put("tool_choice", toolChoice);
            }
        }

        JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
        if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");
        // Reasoning-style OpenAI models (o1/o3/o4/gpt-5*) reject sampling params and
        // require max_completion_tokens instead of max_tokens; strip them up front
        // so requests do not fail (and the orchestrator does not stall on 400s).
        boolean oaiReasoning = isOpenAiReasoningModel(model);
        boolean dsReasoner = isDeepSeekReasonerModel(model);
        if (genCfg != null && !oaiReasoning && !dsReasoner) {
            if (genCfg.has("temperature")) req.put("temperature", genCfg.optDouble("temperature"));
            if (genCfg.has("topP")) req.put("top_p", genCfg.optDouble("topP"));
            if (genCfg.has("maxOutputTokens")) req.put("max_tokens", genCfg.optInt("maxOutputTokens"));
            JSONArray stop = genCfg.optJSONArray("stopSequences");
            if (stop != null && stop.length() > 0) req.put("stop", stop);
        } else if (genCfg != null && oaiReasoning) {
            if (genCfg.has("maxOutputTokens")) req.put("max_completion_tokens", genCfg.optInt("maxOutputTokens"));
        } else if (genCfg != null && dsReasoner) {
            if (genCfg.has("maxOutputTokens")) req.put("max_tokens", genCfg.optInt("maxOutputTokens"));
        }
        return req;
    }

    private void streamOpenAiChatToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        Map<Integer, ToolCallAcc> toolAcc = new LinkedHashMap<>();
        String lastFinishReason = null;
        JSONObject lastUsage = null;
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty() || "[DONE]".equals(data)) continue;
            JSONObject chunk;
            try {
                chunk = new JSONObject(data);
            } catch (Exception ignored) {
                continue;
            }
            if (chunk.has("error") && !chunk.isNull("error")) {
                JSONObject errObj = chunk.optJSONObject("error");
                String errMsg = errObj != null ? errObj.optString("message", data) : chunk.optString("error", data);
                Log.w(TAG, "OpenAI Chat stream error event: " + errMsg);
                tryWriteSseError(out, 502, "Upstream OpenAI stream error: " + errMsg);
                return;
            }
            if (chunk.has("usage") && !chunk.isNull("usage")) {
                lastUsage = chunk.optJSONObject("usage");
            }
            JSONArray choices = chunk.optJSONArray("choices");
            if (choices == null || choices.length() == 0) continue;
            JSONObject choice = choices.optJSONObject(0);
            if (choice == null) continue;
            String fr = choice.optString("finish_reason", "");
            if (!fr.isEmpty() && !"null".equals(fr)) {
                lastFinishReason = fr;
            }
            JSONObject delta = choice.optJSONObject("delta");
            if (delta == null) continue;

            JSONArray outParts = new JSONArray();
            String reasoning = delta.optString("reasoning_content", delta.optString("reasoning", ""));
            if (!reasoning.isEmpty() && !"null".equals(reasoning)) {
                JSONObject tp = new JSONObject();
                tp.put("text", reasoning);
                tp.put("thought", true);
                outParts.put(tp);
            }
            String content = delta.optString("content", "");
            if (!content.isEmpty() && !"null".equals(content)) {
                JSONObject tp = new JSONObject();
                tp.put("text", content);
                outParts.put(tp);
            }
            JSONArray tcs = delta.optJSONArray("tool_calls");
            if (tcs != null) {
                for (int i = 0; i < tcs.length(); i++) {
                    JSONObject tc = tcs.optJSONObject(i);
                    if (tc == null) continue;
                    int idx = tc.optInt("index", i);
                    ToolCallAcc acc = toolAcc.computeIfAbsent(idx, k -> new ToolCallAcc());
                    if (!tc.optString("id", "").isEmpty()) acc.id = tc.optString("id");
                    JSONObject fn = tc.optJSONObject("function");
                    if (fn != null) {
                        if (!fn.optString("name", "").isEmpty()) acc.name = fn.optString("name");
                        if (!fn.optString("arguments", "").isEmpty()) acc.args.append(fn.optString("arguments"));
                    }
                }
            }
            if (outParts.length() > 0) {
                writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(outParts, null, null), wrapV1Internal));
            }
        }

        // Flush accumulated tool calls & final finishReason / usage
        JSONArray finalParts = new JSONArray();
        for (ToolCallAcc acc : toolAcc.values()) {
            if (acc.name == null || acc.name.isEmpty()) continue;
            finalParts.put(makeGeminiFunctionCallPart(acc.name, acc.args.toString(), acc.id));
        }
        String mappedFinish = mapOpenAiFinishReason(lastFinishReason);
        JSONObject usageMeta = mapOpenAiUsage(lastUsage);
        if (finalParts.length() > 0 || mappedFinish != null || usageMeta != null) {
            writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(finalParts, mappedFinish != null ? mappedFinish : "STOP", usageMeta), wrapV1Internal));
        }
        out.flush();
    }

    static JSONObject openAiChatResponseToGemini(JSONObject oai) throws Exception {
        JSONArray parts = new JSONArray();
        String finishReason = "STOP";
        JSONArray choices = oai.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            JSONObject choice = choices.optJSONObject(0);
            if (choice != null) {
                String mappedFr = mapOpenAiFinishReason(choice.optString("finish_reason", "stop"));
                finishReason = mappedFr != null ? mappedFr : "STOP";
                JSONObject msg = choice.optJSONObject("message");
                if (msg != null) {
                    String reasoning = msg.optString("reasoning_content", msg.optString("reasoning", ""));
                    if (!reasoning.isEmpty() && !"null".equals(reasoning)) {
                        JSONObject tp = new JSONObject();
                        tp.put("text", reasoning);
                        tp.put("thought", true);
                        parts.put(tp);
                    }
                    String content = msg.optString("content", "");
                    if (!content.isEmpty() && !"null".equals(content)) {
                        JSONObject tp = new JSONObject();
                        tp.put("text", content);
                        parts.put(tp);
                    }
                    JSONArray tcs = msg.optJSONArray("tool_calls");
                    if (tcs != null) {
                        for (int i = 0; i < tcs.length(); i++) {
                            JSONObject tc = tcs.optJSONObject(i);
                            if (tc == null) continue;
                            JSONObject fn = tc.optJSONObject("function");
                            if (fn != null) {
                                parts.put(makeGeminiFunctionCallPart(
                                        fn.optString("name", "tool"),
                                        fn.optString("arguments", "{}"),
                                        tc.optString("id", "")));
                            }
                        }
                    }
                }
            }
        }
        return buildGeminiChunk(parts, finishReason, mapOpenAiUsage(oai.optJSONObject("usage")));
    }

    // -------------------------------------------------------------------------
    // 3. OpenAI Responses API (/v1/responses)
    // -------------------------------------------------------------------------

    private void handleOpenAiResponses(JSONObject geminiReq, String baseUrl, String apiKey,
                                       String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            JSONObject payload = buildOpenAiResponsesRequest(geminiReq, model, thinkingLevel, isStream);
            String endpoint = resolveOpenAiEndpoint(baseUrl, "/responses");
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            reqHeaders.put("Content-Type", "application/json; charset=utf-8");
            if (!apiKey.isEmpty()) {
                reqHeaders.put("Authorization", formatBearer(apiKey));
                reqHeaders.put("api-key", stripBearer(apiKey));
            }
            byte[] reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = postWithRetry(endpoint, reqHeaders, reqBytes, "OpenAI Responses", model);
            int code = conn.getResponseCode();
            if (code >= 400) {
                String err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                sendJsonError(out, code, "Upstream Responses API error (" + code + "): " + err);
                return;
            }
            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    headersWritten = true;
                    streamOpenAiResponsesToGemini(respIn, wrapV1Internal, out);
                } else {
                    String respStr = readStreamAsString(respIn);
                    JSONObject resp = new JSONObject(respStr);
                    sendJson(out, 200, wrapResponseIfNeeded(openAiResponsesToGemini(resp), wrapV1Internal).toString());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "OpenAI Responses proxy failed: " + formatError(e), e);
            if (!headersWritten) {
                sendJsonError(out, 502, "Proxy error (OpenAI Responses): " + formatError(e));
            } else {
                tryWriteSseError(out, 502, "Proxy stream error (OpenAI Responses): " + formatError(e));
            }
        }
    }

    static JSONObject buildOpenAiResponsesRequest(JSONObject geminiReq, String model, String thinkingLevel, boolean isStream)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("stream", isStream);
        String mappedEffort = mapOpenAiReasoningEffort(model, thinkingLevel);
        if (mappedEffort != null) {
            JSONObject reasoning = new JSONObject();
            reasoning.put("effort", mappedEffort);
            req.put("reasoning", reasoning);
        }

        String sys = extractSystemInstruction(geminiReq);
        if (!sys.isEmpty()) {
            req.put("instructions", sys);
        }

        JSONArray input = new JSONArray();
        Map<String, Deque<String>> pendingCallIdsByName = new HashMap<>();
        JSONArray contents = geminiReq.optJSONArray("contents");
        if (contents != null) {
            for (int i = 0; i < contents.length(); i++) {
                JSONObject item = contents.optJSONObject(i);
                if (item == null) continue;
                String role = item.optString("role", "user");
                boolean isAssistant = "model".equals(role) || "assistant".equals(role);
                JSONArray parts = item.optJSONArray("parts");
                if (parts == null) continue;
                StringBuilder textBuf = new StringBuilder();
                JSONArray mediaContent = new JSONArray();
                boolean hasMedia = false;
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null || part.optBoolean("thought", false)) continue;
                    if (part.has("text")) {
                        String t = part.optString("text", "");
                        if (!t.isEmpty()) {
                            textBuf.append(t);
                            JSONObject tp = new JSONObject();
                            tp.put("type", isAssistant ? "output_text" : "input_text");
                            tp.put("text", t);
                            mediaContent.put(tp);
                        }
                    }
                    JSONObject inline = part.optJSONObject("inlineData");
                    if (inline == null) inline = part.optJSONObject("inline_data");
                    if (inline != null) {
                        String mime = inline.optString("mimeType", inline.optString("mime_type", "image/png"));
                        String data = inline.optString("data", "");
                        if (!data.isEmpty() && mime.startsWith("image/") && !isAssistant) {
                            hasMedia = true;
                            JSONObject ip = new JSONObject();
                            ip.put("type", "input_image");
                            ip.put("image_url", "data:" + mime + ";base64," + data);
                            mediaContent.put(ip);
                        } else {
                            String decoded = decodeInlineText(inline);
                            if (!decoded.isEmpty()) {
                                textBuf.append(decoded);
                                JSONObject tp = new JSONObject();
                                tp.put("type", isAssistant ? "output_text" : "input_text");
                                tp.put("text", decoded);
                                mediaContent.put(tp);
                            }
                        }
                    }
                    JSONObject fc = part.optJSONObject("functionCall");
                    if (fc == null) fc = part.optJSONObject("function_call");
                    if (fc != null) {
                        if (hasMedia || textBuf.length() > 0) {
                            JSONObject msg = new JSONObject();
                            msg.put("role", isAssistant ? "assistant" : "user");
                            msg.put("content", hasMedia ? mediaContent : textBuf.toString());
                            input.put(msg);
                            textBuf.setLength(0);
                            mediaContent = new JSONArray();
                            hasMedia = false;
                        }
                        String name = fc.optString("name", "tool");
                        Object args = fc.opt("args");
                        String canonicalArgs = args != null ? canonicalJsonString(args) : "{}";
                        String callId = fc.optString("id", "").trim();
                        if (callId.isEmpty()) {
                            callId = deterministicCallId("call", i, p, name, canonicalArgs);
                        }
                        enqueueCallId(pendingCallIdsByName, name, callId);
                        JSONObject callItem = new JSONObject();
                        callItem.put("type", "function_call");
                        callItem.put("call_id", callId);
                        callItem.put("name", name);
                        callItem.put("arguments", canonicalArgs);
                        input.put(callItem);
                    }
                    JSONObject fr = part.optJSONObject("functionResponse");
                    if (fr == null) fr = part.optJSONObject("function_response");
                    if (fr != null) {
                        if (hasMedia || textBuf.length() > 0) {
                            JSONObject msg = new JSONObject();
                            msg.put("role", isAssistant ? "assistant" : "user");
                            msg.put("content", hasMedia ? mediaContent : textBuf.toString());
                            input.put(msg);
                            textBuf.setLength(0);
                            mediaContent = new JSONArray();
                            hasMedia = false;
                        }
                        String name = fr.optString("name", "tool");
                        String callId = consumeCallId(pendingCallIdsByName, name,
                                fr.optString("id", "").trim(), "call", i, p);
                        JSONObject outItem = new JSONObject();
                        outItem.put("type", "function_call_output");
                        outItem.put("call_id", callId);
                        outItem.put("output", extractFunctionResponseContent(fr));
                        input.put(outItem);
                    }
                }
                if (hasMedia || textBuf.length() > 0) {
                    JSONObject msg = new JSONObject();
                    msg.put("role", isAssistant ? "assistant" : "user");
                    msg.put("content", hasMedia ? mediaContent : textBuf.toString());
                    input.put(msg);
                }
            }
        }
        req.put("input", input);

        // Tools
        JSONArray tools = geminiReq.optJSONArray("tools");
        JSONArray respTools = new JSONArray();
        if (tools != null) {
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                JSONArray decls = tool.optJSONArray("functionDeclarations");
                if (decls == null) decls = tool.optJSONArray("function_declarations");
                if (decls == null) continue;
                for (int j = 0; j < decls.length(); j++) {
                    JSONObject decl = decls.optJSONObject(j);
                    if (decl == null) continue;
                    JSONObject t = new JSONObject();
                    t.put("type", "function");
                    t.put("name", decl.optString("name", "tool"));
                    if (decl.has("description")) t.put("description", decl.optString("description"));
                    t.put("parameters", extractToolParameters(decl));
                    respTools.put(t);
                }
            }
        }
        if (respTools.length() > 0) {
            req.put("tools", respTools);
            Object toolChoice = mapGeminiToolChoiceForOpenAi(geminiReq, true);
            if (toolChoice != null) {
                req.put("tool_choice", toolChoice);
            }
        }

        JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
        if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");
        if (genCfg != null) {
            if (genCfg.has("temperature") && !isOpenAiReasoningModel(model) && !isDeepSeekReasonerModel(model)) {
                req.put("temperature", genCfg.optDouble("temperature"));
            }
            if (genCfg.has("maxOutputTokens")) req.put("max_output_tokens", genCfg.optInt("maxOutputTokens"));
        }
        return req;
    }

    private void streamOpenAiResponsesToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        JSONObject usageMeta = null;
        String finishReason = "STOP";
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty() || "[DONE]".equals(data)) continue;
            JSONObject ev;
            try {
                ev = new JSONObject(data);
            } catch (Exception ignored) {
                continue;
            }
            String type = ev.optString("type", "");
            if ("error".equals(type) || "response.failed".equals(type)) {
                String errMsg = extractResponsesErrorMessage(ev, data);
                Log.w(TAG, "OpenAI Responses stream error event (" + type + "): " + errMsg);
                tryWriteSseError(out, 502, "Upstream Responses stream error: " + errMsg);
                return;
            } else if ("response.output_text.delta".equals(type)) {
                String delta = ev.optString("delta", "");
                if (!delta.isEmpty()) {
                    JSONArray parts = new JSONArray();
                    JSONObject p = new JSONObject();
                    p.put("text", delta);
                    parts.put(p);
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                }
            } else if ("response.reasoning_summary_text.delta".equals(type)) {
                String delta = ev.optString("delta", "");
                if (!delta.isEmpty()) {
                    JSONArray parts = new JSONArray();
                    JSONObject p = new JSONObject();
                    p.put("text", delta);
                    p.put("thought", true);
                    parts.put(p);
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                }
            } else if ("response.output_item.done".equals(type)) {
                JSONObject item = ev.optJSONObject("item");
                if (item != null && "function_call".equals(item.optString("type"))) {
                    JSONArray parts = new JSONArray();
                    parts.put(makeGeminiFunctionCallPart(
                            item.optString("name", "tool"),
                            item.optString("arguments", "{}"),
                            item.optString("call_id", "")));
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                }
            } else if ("response.completed".equals(type) || "response.incomplete".equals(type)) {
                JSONObject resp = ev.optJSONObject("response");
                if (resp != null) {
                    finishReason = mapResponsesFinishReason(resp);
                    if (resp.has("usage")) {
                        usageMeta = mapOpenAiUsage(resp.optJSONObject("usage"));
                    }
                }
            }
        }
        writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(new JSONArray(), finishReason, usageMeta), wrapV1Internal));
        out.flush();
    }

    static JSONObject openAiResponsesToGemini(JSONObject resp) throws Exception {
        JSONArray parts = new JSONArray();
        JSONArray output = resp.optJSONArray("output");
        if (output != null) {
            for (int i = 0; i < output.length(); i++) {
                JSONObject item = output.optJSONObject(i);
                if (item == null) continue;
                String type = item.optString("type", "");
                if ("message".equals(type)) {
                    JSONArray content = item.optJSONArray("content");
                    if (content != null) {
                        for (int j = 0; j < content.length(); j++) {
                            JSONObject c = content.optJSONObject(j);
                            if (c != null && c.has("text")) {
                                JSONObject p = new JSONObject();
                                p.put("text", c.optString("text", ""));
                                parts.put(p);
                            }
                        }
                    }
                } else if ("function_call".equals(type)) {
                    parts.put(makeGeminiFunctionCallPart(
                            item.optString("name", "tool"),
                            item.optString("arguments", "{}"),
                            item.optString("call_id", "")));
                }
            }
        } else if (resp.has("output_text")) {
            JSONObject p = new JSONObject();
            p.put("text", resp.optString("output_text", ""));
            parts.put(p);
        }
        return buildGeminiChunk(parts, mapResponsesFinishReason(resp), mapOpenAiUsage(resp.optJSONObject("usage")));
    }

    // -------------------------------------------------------------------------
    // 4. Anthropic Messages API (/v1/messages)
    // -------------------------------------------------------------------------

    private void handleAnthropic(JSONObject geminiReq, String baseUrl, String apiKey,
                                 String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            JSONObject payload = buildAnthropicRequest(geminiReq, model, thinkingLevel, isStream);
            String endpoint = resolveAnthropicEndpoint(baseUrl);
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            reqHeaders.put("Content-Type", "application/json; charset=utf-8");
            reqHeaders.put("anthropic-version", "2023-06-01");
            reqHeaders.put("anthropic-beta", "prompt-caching-2024-07-31");
            if (!apiKey.isEmpty()) {
                reqHeaders.put("x-api-key", stripBearer(apiKey));
            }
            byte[] reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection conn = postWithRetry(endpoint, reqHeaders, reqBytes, "Anthropic", model);
            int code = conn.getResponseCode();
            if (code >= 400) {
                String err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                sendJsonError(out, code, "Upstream Anthropic error (" + code + "): " + err);
                return;
            }
            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    headersWritten = true;
                    streamAnthropicToGemini(respIn, wrapV1Internal, out);
                } else {
                    String respStr = readStreamAsString(respIn);
                    JSONObject resp = new JSONObject(respStr);
                    sendJson(out, 200, wrapResponseIfNeeded(anthropicResponseToGemini(resp), wrapV1Internal).toString());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Anthropic proxy failed: " + formatError(e), e);
            if (!headersWritten) {
                sendJsonError(out, 502, "Proxy error (Anthropic): " + formatError(e));
            } else {
                tryWriteSseError(out, 502, "Proxy stream error (Anthropic): " + formatError(e));
            }
        }
    }

    static JSONObject buildAnthropicRequest(JSONObject geminiReq, String model, String thinkingLevel, boolean isStream)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("stream", isStream);
        int maxTokens = 8192;
        JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
        if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");
        if (genCfg != null) {
            if (genCfg.has("maxOutputTokens")) {
                maxTokens = Math.max(1, genCfg.optInt("maxOutputTokens", 8192));
            }
            if (genCfg.has("temperature")) req.put("temperature", genCfg.optDouble("temperature"));
            if (genCfg.has("topP")) req.put("top_p", genCfg.optDouble("topP"));
            JSONArray stop = genCfg.optJSONArray("stopSequences");
            if (stop != null && stop.length() > 0) req.put("stop_sequences", stop);
        }
        int budget = thinkingBudgetForLevel(thinkingLevel);
        if (budget > 0 && supportsAnthropicThinking(model)) {
            int safeBudget = Math.max(1024, Math.min(32768, budget));
            JSONObject thinking = new JSONObject();
            thinking.put("type", "enabled");
            thinking.put("budget_tokens", safeBudget);
            req.put("thinking", thinking);
            maxTokens = Math.min(64000, Math.max(maxTokens, safeBudget + 4096));
            req.remove("temperature");
            req.remove("top_p");
        }
        req.put("max_tokens", maxTokens);

        String sys = extractSystemInstruction(geminiReq);
        if (!sys.isEmpty()) {
            if (sys.length() >= 256) {
                JSONArray sysBlocks = new JSONArray();
                JSONObject sb = new JSONObject();
                sb.put("type", "text");
                sb.put("text", sys);
                sb.put("cache_control", makeEphemeralCacheControl());
                sysBlocks.put(sb);
                req.put("system", sysBlocks);
            } else {
                req.put("system", sys);
            }
        }

        JSONArray messages = new JSONArray();
        Map<String, Deque<String>> pendingCallIdsByName = new HashMap<>();
        JSONArray contents = geminiReq.optJSONArray("contents");
        if (contents != null) {
            for (int i = 0; i < contents.length(); i++) {
                JSONObject item = contents.optJSONObject(i);
                if (item == null) continue;
                String role = "model".equals(item.optString("role", "user")) ? "assistant" : "user";
                JSONArray parts = item.optJSONArray("parts");
                if (parts == null) continue;
                JSONArray primaryBlocks = new JSONArray();
                JSONArray toolResultBlocks = new JSONArray();
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null || part.optBoolean("thought", false)) continue;
                    if (part.has("text")) {
                        String t = part.optString("text", "");
                        if (!t.isEmpty()) {
                            JSONObject tb = new JSONObject();
                            tb.put("type", "text");
                            tb.put("text", t);
                            primaryBlocks.put(tb);
                        }
                    }
                    JSONObject inline = part.optJSONObject("inlineData");
                    if (inline == null) inline = part.optJSONObject("inline_data");
                    if (inline != null) {
                        String mime = inline.optString("mimeType", inline.optString("mime_type", "image/png"));
                        String data = inline.optString("data", "");
                        if (!data.isEmpty() && mime.startsWith("image/")) {
                            JSONObject src = new JSONObject();
                            src.put("type", "base64");
                            src.put("media_type", mime);
                            src.put("data", data);
                            JSONObject ib = new JSONObject();
                            ib.put("type", "image");
                            ib.put("source", src);
                            primaryBlocks.put(ib);
                        } else {
                            String decoded = decodeInlineText(inline);
                            if (!decoded.isEmpty()) {
                                JSONObject tb = new JSONObject();
                                tb.put("type", "text");
                                tb.put("text", decoded);
                                primaryBlocks.put(tb);
                            }
                        }
                    }
                    JSONObject fc = part.optJSONObject("functionCall");
                    if (fc == null) fc = part.optJSONObject("function_call");
                    if (fc != null) {
                        String name = fc.optString("name", "tool");
                        JSONObject args = fc.optJSONObject("args");
                        JSONObject canonicalArgsObj = args != null ? canonicalJsonObject(args) : new JSONObject();
                        String callId = fc.optString("id", "").trim();
                        if (callId.isEmpty()) {
                            callId = deterministicCallId("toolu", i, p, name, canonicalArgsObj.toString());
                        }
                        enqueueCallId(pendingCallIdsByName, name, callId);
                        JSONObject tu = new JSONObject();
                        tu.put("type", "tool_use");
                        tu.put("id", callId);
                        tu.put("name", name);
                        tu.put("input", canonicalArgsObj);
                        primaryBlocks.put(tu);
                    }
                    // Anthropic strictly requires tool_result blocks inside role="user",
                    // even when Gemini 4 CCPA wraps functionResponse in role="model".
                    JSONObject fr = part.optJSONObject("functionResponse");
                    if (fr == null) fr = part.optJSONObject("function_response");
                    if (fr != null) {
                        String name = fr.optString("name", "tool");
                        String callId = consumeCallId(pendingCallIdsByName, name,
                                fr.optString("id", "").trim(), "toolu", i, p);
                        JSONObject tr = new JSONObject();
                        tr.put("type", "tool_result");
                        tr.put("tool_use_id", callId);
                        tr.put("content", extractFunctionResponseContent(fr));
                        toolResultBlocks.put(tr);
                    }
                }
                if ("assistant".equals(role)) {
                    if (primaryBlocks.length() > 0) {
                        appendAnthropicMessage(messages, "assistant", primaryBlocks);
                    }
                    if (toolResultBlocks.length() > 0) {
                        appendAnthropicMessage(messages, "user", toolResultBlocks);
                    }
                } else {
                    if (toolResultBlocks.length() > 0) {
                        appendAnthropicMessage(messages, "user", toolResultBlocks);
                    }
                    if (primaryBlocks.length() > 0) {
                        appendAnthropicMessage(messages, "user", primaryBlocks);
                    }
                }
            }
        }
        if (messages.length() >= 2) {
            JSONObject prevMsg = messages.optJSONObject(messages.length() - 2);
            if (prevMsg != null) {
                JSONArray prevContent = prevMsg.optJSONArray("content");
                if (prevContent != null) {
                    for (int idx = prevContent.length() - 1; idx >= 0; idx--) {
                        JSONObject blk = prevContent.optJSONObject(idx);
                        if (blk == null) continue;
                        if ("text".equals(blk.optString("type")) && blk.optString("text", "").isEmpty()) {
                            continue;
                        }
                        blk.put("cache_control", makeEphemeralCacheControl());
                        break;
                    }
                }
            }
        }
        req.put("messages", messages);

        JSONArray tools = geminiReq.optJSONArray("tools");
        JSONArray claudeTools = new JSONArray();
        if (tools != null) {
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                JSONArray decls = tool.optJSONArray("functionDeclarations");
                if (decls == null) decls = tool.optJSONArray("function_declarations");
                if (decls == null) continue;
                for (int j = 0; j < decls.length(); j++) {
                    JSONObject decl = decls.optJSONObject(j);
                    if (decl == null) continue;
                    JSONObject ct = new JSONObject();
                    ct.put("name", decl.optString("name", "tool"));
                    if (decl.has("description")) ct.put("description", decl.optString("description"));
                    ct.put("input_schema", extractToolParameters(decl));
                    claudeTools.put(ct);
                }
            }
        }
        if (claudeTools.length() > 0) {
            JSONObject lastTool = claudeTools.optJSONObject(claudeTools.length() - 1);
            if (lastTool != null) {
                lastTool.put("cache_control", makeEphemeralCacheControl());
            }
            req.put("tools", claudeTools);
            JSONObject toolChoice = mapGeminiToolChoiceForAnthropic(geminiReq, req.has("thinking"));
            if (toolChoice != null) {
                req.put("tool_choice", toolChoice);
            }
        }
        return req;
    }

    private static void appendAnthropicMessage(JSONArray messages, String role, JSONArray blocks) throws Exception {
        if (blocks == null || blocks.length() == 0) return;
        if (messages.length() > 0) {
            JSONObject prev = messages.optJSONObject(messages.length() - 1);
            if (prev != null && role.equals(prev.optString("role"))) {
                JSONArray prevBlocks = prev.optJSONArray("content");
                if (prevBlocks != null) {
                    for (int b = 0; b < blocks.length(); b++) {
                        prevBlocks.put(blocks.opt(b));
                    }
                    return;
                }
            }
        }
        JSONObject msg = new JSONObject();
        msg.put("role", role);
        msg.put("content", blocks);
        messages.put(msg);
    }

    /**
     * Extracts text/JSON content from a Gemini FunctionResponse, combining both
     * response (Struct) and multimodal parts (FunctionResponsePart.inlineData / text).
     */
    private static String extractFunctionResponseContent(JSONObject fr) {
        if (fr == null) return "{}";
        String base = "";
        Object respObj = fr.opt("response");
        if (respObj != null && respObj != JSONObject.NULL) {
            String s = canonicalJsonString(respObj);
            if (!s.isEmpty() && !"{}".equals(s)) {
                base = s;
            }
        }
        StringBuilder extra = new StringBuilder();
        JSONArray frParts = fr.optJSONArray("parts");
        if (frParts != null) {
            for (int k = 0; k < frParts.length(); k++) {
                JSONObject fp = frParts.optJSONObject(k);
                if (fp == null) continue;
                String t = fp.optString("text", "");
                if (!t.isEmpty()) {
                    if (extra.length() > 0) extra.append('\n');
                    extra.append(t);
                }
                JSONObject inline = fp.optJSONObject("inlineData");
                if (inline == null) inline = fp.optJSONObject("inline_data");
                if (inline != null) {
                    String decoded = decodeInlineText(inline);
                    if (!decoded.isEmpty()) {
                        if (extra.length() > 0) extra.append('\n');
                        extra.append(decoded);
                    } else {
                        String mime = inline.optString("mimeType", inline.optString("mime_type", ""));
                        String data = inline.optString("data", "");
                        if (!data.isEmpty() && !mime.isEmpty()) {
                            if (extra.length() > 0) extra.append('\n');
                            extra.append("[inline ").append(mime).append(" data]");
                        }
                    }
                }
            }
        }
        if (base.isEmpty() && extra.length() == 0) {
            return respObj != null ? canonicalJsonString(respObj) : "{}";
        }
        if (base.isEmpty()) return extra.toString();
        if (extra.length() == 0) return base;
        return base + "\n" + extra.toString();
    }

    private static String decodeInlineText(JSONObject inline) {
        if (inline == null) return "";
        String mime = inline.optString("mimeType", inline.optString("mime_type", "")).toLowerCase(Locale.US);
        String data = inline.optString("data", "");
        if (data.isEmpty()) return "";
        if (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") || mime.contains("yaml")) {
            try {
                byte[] decoded = Base64.decode(data, Base64.DEFAULT);
                return new String(decoded, StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                return "";
            }
        }
        return "";
    }

    private static String formatError(Throwable t) {
        if (t == null) return "unknown error";
        String msg = t.getMessage();
        String cls = t.getClass().getSimpleName();
        return (msg != null && !msg.isEmpty()) ? (cls + ": " + msg) : cls;
    }

    /**
     * Executes an upstream JSON POST with automatic recovery from stale Keep-Alive
     * sockets (EOFException/SocketException when setFixedLengthStreamingMode is used)
     * and one fast retry on transient 502/503/504 overload errors before streaming starts.
     */
    private static HttpURLConnection postWithRetry(String url, Map<String, String> headers,
                                                   byte[] reqBytes, String label, String model) throws IOException {
        IOException lastIo = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection conn = openConnection(url, "POST");
            if (attempt > 0) {
                // Force a fresh socket on retry to bypass dead pooled keep-alive connections.
                conn.setRequestProperty("Connection", "close");
            }
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            long t0 = System.currentTimeMillis();
            boolean bodyWritten = false;
            try {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(reqBytes.length);
                try (OutputStream cos = conn.getOutputStream()) {
                    cos.write(reqBytes);
                }
                bodyWritten = true;
                int code = conn.getResponseCode();
                Log.i(TAG, label + " model=" + model + " attempt=" + (attempt + 1)
                        + " reqBytes=" + reqBytes.length + " code=" + code
                        + " headersMs=" + (System.currentTimeMillis() - t0));
                if (attempt == 0 && (code == 502 || code == 503 || code == 504)) {
                    String errPreview = readStreamPreview(conn.getErrorStream(), 4096);
                    conn.disconnect();
                    Log.w(TAG, label + " transient HTTP " + code + ", retrying once: "
                            + (errPreview.length() > 160 ? errPreview.substring(0, 160) : errPreview));
                    try {
                        Thread.sleep(1500L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted during retry", ie);
                    }
                    continue;
                }
                return conn;
            } catch (IOException ioEx) {
                lastIo = ioEx;
                conn.disconnect();
                Log.w(TAG, label + " transport error on attempt " + (attempt + 1) + ": " + formatError(ioEx));
                // Do not retry after request body was already sent if upstream timed out waiting
                // for generation, as that would duplicate non-idempotent LLM requests & billing.
                boolean retryable = !bodyWritten || !(ioEx instanceof java.net.SocketTimeoutException);
                if (attempt == 0 && retryable) {
                    continue;
                }
                throw ioEx;
            }
        }
        throw lastIo != null ? lastIo : new IOException("Upstream POST failed");
    }

    private static JSONObject makeEphemeralCacheControl() throws Exception {
        JSONObject cc = new JSONObject();
        cc.put("type", "ephemeral");
        return cc;
    }

    private void streamAnthropicToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        Map<Integer, ToolCallAcc> toolAcc = new LinkedHashMap<>();
        int inputTokens = 0;
        int cacheCreationTokens = 0;
        int cacheReadTokens = 0;
        int outputTokens = 0;
        String finishReason = "STOP";
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            String data = line.substring(5).trim();
            if (data.isEmpty()) continue;
            JSONObject ev;
            try {
                ev = new JSONObject(data);
            } catch (Exception ignored) {
                continue;
            }
            String type = ev.optString("type", "");
            if ("error".equals(type)) {
                JSONObject errObj = ev.optJSONObject("error");
                String errMsg = errObj != null ? errObj.optString("message", data) : data;
                Log.w(TAG, "Anthropic stream error event: " + errMsg);
                tryWriteSseError(out, 502, "Upstream Anthropic stream error: " + errMsg);
                return;
            } else if ("message_start".equals(type)) {
                JSONObject msg = ev.optJSONObject("message");
                if (msg != null && msg.has("usage")) {
                    JSONObject u = msg.optJSONObject("usage");
                    if (u != null) {
                        inputTokens = u.optInt("input_tokens", 0);
                        cacheCreationTokens = u.optInt("cache_creation_input_tokens", 0);
                        cacheReadTokens = u.optInt("cache_read_input_tokens", 0);
                    }
                }
            } else if ("content_block_start".equals(type)) {
                int idx = ev.optInt("index", 0);
                JSONObject block = ev.optJSONObject("content_block");
                if (block != null && "tool_use".equals(block.optString("type"))) {
                    ToolCallAcc acc = new ToolCallAcc();
                    acc.id = block.optString("id", "");
                    acc.name = block.optString("name", "tool");
                    toolAcc.put(idx, acc);
                }
            } else if ("content_block_delta".equals(type)) {
                int idx = ev.optInt("index", 0);
                JSONObject delta = ev.optJSONObject("delta");
                if (delta == null) continue;
                String dt = delta.optString("type", "");
                if ("text_delta".equals(dt)) {
                    String text = delta.optString("text", "");
                    if (!text.isEmpty()) {
                        JSONArray parts = new JSONArray();
                        JSONObject p = new JSONObject();
                        p.put("text", text);
                        parts.put(p);
                        writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                    }
                } else if ("thinking_delta".equals(dt)) {
                    String thinking = delta.optString("thinking", "");
                    if (!thinking.isEmpty()) {
                        JSONArray parts = new JSONArray();
                        JSONObject p = new JSONObject();
                        p.put("text", thinking);
                        p.put("thought", true);
                        parts.put(p);
                        writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                    }
                } else if ("input_json_delta".equals(dt)) {
                    ToolCallAcc acc = toolAcc.get(idx);
                    if (acc != null) {
                        acc.args.append(delta.optString("partial_json", ""));
                    }
                }
            } else if ("content_block_stop".equals(type)) {
                int idx = ev.optInt("index", 0);
                ToolCallAcc acc = toolAcc.remove(idx);
                if (acc != null && acc.name != null && !acc.name.isEmpty()) {
                    JSONArray parts = new JSONArray();
                    parts.put(makeGeminiFunctionCallPart(acc.name, acc.args.toString(), acc.id));
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                }
            } else if ("message_delta".equals(type)) {
                JSONObject delta = ev.optJSONObject("delta");
                if (delta != null) {
                    String sr = delta.optString("stop_reason", "");
                    if ("max_tokens".equals(sr)) {
                        finishReason = "MAX_TOKENS";
                    } else if ("refusal".equals(sr)) {
                        finishReason = "SAFETY";
                    }
                }
                JSONObject usage = ev.optJSONObject("usage");
                if (usage != null) {
                    outputTokens = usage.optInt("output_tokens", outputTokens);
                    if (usage.has("input_tokens") && usage.optInt("input_tokens", 0) > inputTokens) {
                        inputTokens = usage.optInt("input_tokens", inputTokens);
                    }
                    if (usage.has("cache_creation_input_tokens")) {
                        cacheCreationTokens = Math.max(cacheCreationTokens, usage.optInt("cache_creation_input_tokens", 0));
                    }
                    if (usage.has("cache_read_input_tokens")) {
                        cacheReadTokens = Math.max(cacheReadTokens, usage.optInt("cache_read_input_tokens", 0));
                    }
                }
            }
        }
        // Flush any tool_use blocks if upstream closed cleanly without content_block_stop
        if (!toolAcc.isEmpty()) {
            JSONArray pendingParts = new JSONArray();
            for (ToolCallAcc acc : toolAcc.values()) {
                if (acc.name == null || acc.name.isEmpty()) continue;
                pendingParts.put(makeGeminiFunctionCallPart(acc.name, acc.args.toString(), acc.id));
            }
            if (pendingParts.length() > 0) {
                writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(pendingParts, null, null), wrapV1Internal));
            }
        }
        Log.i(TAG, "Anthropic usage in=" + inputTokens + " cacheCreate=" + cacheCreationTokens
                + " cacheRead=" + cacheReadTokens + " out=" + outputTokens);
        int totalInput = computeAnthropicPromptTokens(inputTokens, cacheCreationTokens, cacheReadTokens);
        JSONObject usageMeta = new JSONObject();
        usageMeta.put("promptTokenCount", totalInput);
        usageMeta.put("candidatesTokenCount", outputTokens);
        usageMeta.put("totalTokenCount", totalInput + outputTokens);
        if (cacheReadTokens > 0) {
            usageMeta.put("cachedContentTokenCount", cacheReadTokens);
        }
        writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(new JSONArray(), finishReason, usageMeta), wrapV1Internal));
        out.flush();
    }

    static JSONObject anthropicResponseToGemini(JSONObject resp) throws Exception {
        JSONArray parts = new JSONArray();
        JSONArray content = resp.optJSONArray("content");
        if (content != null) {
            for (int i = 0; i < content.length(); i++) {
                JSONObject b = content.optJSONObject(i);
                if (b == null) continue;
                String t = b.optString("type", "");
                if ("text".equals(t)) {
                    JSONObject p = new JSONObject();
                    p.put("text", b.optString("text", ""));
                    parts.put(p);
                } else if ("thinking".equals(t)) {
                    JSONObject p = new JSONObject();
                    p.put("text", b.optString("thinking", ""));
                    p.put("thought", true);
                    parts.put(p);
                } else if ("tool_use".equals(t)) {
                    Object input = b.opt("input");
                    parts.put(makeGeminiFunctionCallPart(
                            b.optString("name", "tool"),
                            input != null ? input.toString() : "{}",
                            b.optString("id", "")));
                }
            }
        }
        String sr = resp.optString("stop_reason", "");
        String fr = "max_tokens".equals(sr) ? "MAX_TOKENS" : ("refusal".equals(sr) ? "SAFETY" : "STOP");
        JSONObject usageMeta = null;
        JSONObject usage = resp.optJSONObject("usage");
        if (usage != null) {
            int rawIn = usage.optInt("input_tokens", 0);
            int cacheCreate = usage.optInt("cache_creation_input_tokens", 0);
            int cachedTok = usage.optInt("cache_read_input_tokens", 0);
            int inTok = computeAnthropicPromptTokens(rawIn, cacheCreate, cachedTok);
            int outTok = usage.optInt("output_tokens", 0);
            usageMeta = new JSONObject();
            usageMeta.put("promptTokenCount", inTok);
            usageMeta.put("candidatesTokenCount", outTok);
            usageMeta.put("totalTokenCount", inTok + outTok);
            if (cachedTok > 0) {
                usageMeta.put("cachedContentTokenCount", cachedTok);
            }
        }
        return buildGeminiChunk(parts, fr, usageMeta);
    }

    // -------------------------------------------------------------------------
    // Models discovery
    // -------------------------------------------------------------------------

    private void handleModelsList(String protocol, String baseUrl, String apiKey,
                                  String modelOverride, String path, OutputStream out) throws IOException {
        try {
            String singleModel = extractModelFromGeminiPath(path);
            if (!singleModel.isEmpty()) {
                sendJson(out, 200, makeGeminiModelEntry(!modelOverride.isEmpty() ? modelOverride : singleModel).toString());
                return;
            }
            JSONArray models = new JSONArray();
            if (!modelOverride.isEmpty()) {
                models.put(makeGeminiModelEntry(modelOverride));
            } else {
                try {
                    JSONObject fetched = new JSONObject(fetchUpstreamModelsJson(protocol, baseUrl, apiKey));
                    JSONArray fetchedModels = fetched.optJSONArray("models");
                    if (fetchedModels != null) {
                        for (int i = 0; i < fetchedModels.length(); i++) {
                            String id = fetchedModels.optString(i, "").trim();
                            if (!id.isEmpty()) {
                                models.put(makeGeminiModelEntry(id));
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (models.length() == 0) {
                if (CustomApiPrefs.PROTOCOL_ANTHROPIC.equals(protocol)) {
                    models.put(makeGeminiModelEntry("claude-sonnet-4-20250514"));
                } else if (CustomApiPrefs.PROTOCOL_OPENAI.equals(protocol)
                        || CustomApiPrefs.PROTOCOL_OPENAI_RESPONSES.equals(protocol)) {
                    models.put(makeGeminiModelEntry("gpt-4o"));
                } else {
                    models.put(makeGeminiModelEntry("gemini-2.5-pro"));
                    models.put(makeGeminiModelEntry("gemini-2.5-flash"));
                }
            }
            JSONObject resp = new JSONObject();
            resp.put("models", models);
            sendJson(out, 200, resp.toString());
        } catch (Exception e) {
            sendJsonError(out, 500, "Failed to list models: " + e.getMessage());
        }
    }

    /**
     * Queries the configured relay/provider for available model IDs across
     * OpenAI (/v1/models), Anthropic (/v1/models), and Gemini (/v1beta/models),
     * with automatic cross-protocol fallback.
     */
    public static String fetchUpstreamModelsJson(String protocol, String rawBaseUrl, String apiKey) {
        JSONObject out = new JSONObject();
        try {
            String baseUrl = CustomApiPrefs.normalizeBaseUrl(rawBaseUrl);
            out.put("fetching", false);
            out.put("baseUrl", baseUrl);
            if (baseUrl.isEmpty()) {
                out.put("ok", false);
                out.put("error", "Empty base URL");
                out.put("models", new JSONArray());
                return out.toString();
            }
            String resolved = CustomApiPrefs.resolveProtocol(protocol, baseUrl);
            java.util.TreeSet<String> ids = new java.util.TreeSet<>();
            String lastErr = "";

            List<String> attempts = new ArrayList<>();
            if (CustomApiPrefs.PROTOCOL_GEMINI.equals(resolved)) {
                attempts.add("gemini");
                attempts.add("openai");
            } else if (CustomApiPrefs.PROTOCOL_ANTHROPIC.equals(resolved)) {
                attempts.add("anthropic");
                attempts.add("openai");
            } else {
                attempts.add("openai");
                attempts.add("gemini");
                attempts.add("anthropic");
            }

            for (String mode : attempts) {
                try {
                    if ("gemini".equals(mode)) {
                        String url = joinGeminiUrl(baseUrl, "/v1beta/models", "");
                        HttpURLConnection conn = openConnection(url, "GET");
                        conn.setConnectTimeout(10_000);
                        conn.setReadTimeout(15_000);
                        if (apiKey != null && !apiKey.isEmpty()) {
                            String ck = stripBearer(apiKey);
                            if (baseUrl.toLowerCase(Locale.US).contains("googleapis.com")) {
                                if (ck.startsWith("ya29.")) {
                                    conn.setRequestProperty("Authorization", formatBearer(ck));
                                } else {
                                    conn.setRequestProperty("x-goog-api-key", ck);
                                }
                            } else {
                                conn.setRequestProperty("x-goog-api-key", ck);
                                conn.setRequestProperty("Authorization", formatBearer(ck));
                            }
                        }
                        int code = conn.getResponseCode();
                        if (code == 200) {
                            JSONObject raw = new JSONObject(readStreamAsString(conn.getInputStream()));
                            JSONArray arr = raw.optJSONArray("models");
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    JSONObject m = arr.optJSONObject(i);
                                    if (m == null) continue;
                                    String name = m.optString("name", "");
                                    if (name.startsWith("models/")) name = name.substring("models/".length());
                                    if (!name.isEmpty()) ids.add(name);
                                }
                            }
                        } else {
                            lastErr = "HTTP " + code;
                        }
                        conn.disconnect();
                    } else if ("anthropic".equals(mode)) {
                        String clean = stripKnownEndpointSuffix(baseUrl);
                        String lower = clean.toLowerCase(Locale.US);
                        String url;
                        if (lower.matches(".*/v\\d+([a-z0-9]*)?$")) {
                            url = clean + "/models";
                        } else {
                            url = clean + "/v1/models";
                        }
                        HttpURLConnection conn = openConnection(url, "GET");
                        conn.setConnectTimeout(10_000);
                        conn.setReadTimeout(15_000);
                        conn.setRequestProperty("anthropic-version", "2023-06-01");
                        if (apiKey != null && !apiKey.isEmpty()) {
                            String ck = stripBearer(apiKey);
                            conn.setRequestProperty("x-api-key", ck);
                            conn.setRequestProperty("Authorization", formatBearer(ck));
                        }
                        int code = conn.getResponseCode();
                        if (code == 200) {
                            JSONObject raw = new JSONObject(readStreamAsString(conn.getInputStream()));
                            JSONArray arr = raw.optJSONArray("data");
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    JSONObject m = arr.optJSONObject(i);
                                    if (m != null && !m.optString("id", "").isEmpty()) {
                                        ids.add(m.optString("id"));
                                    }
                                }
                            }
                        } else {
                            lastErr = "HTTP " + code;
                        }
                        conn.disconnect();
                    } else {
                        String url = resolveOpenAiEndpoint(baseUrl, "/models");
                        HttpURLConnection conn = openConnection(url, "GET");
                        conn.setConnectTimeout(10_000);
                        conn.setReadTimeout(15_000);
                        if (apiKey != null && !apiKey.isEmpty()) {
                            conn.setRequestProperty("Authorization", formatBearer(apiKey));
                            conn.setRequestProperty("api-key", stripBearer(apiKey));
                        }
                        int code = conn.getResponseCode();
                        if (code == 200) {
                            JSONObject raw = new JSONObject(readStreamAsString(conn.getInputStream()));
                            JSONArray arr = raw.optJSONArray("data");
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    JSONObject m = arr.optJSONObject(i);
                                    if (m != null && !m.optString("id", "").isEmpty()) {
                                        ids.add(m.optString("id"));
                                    }
                                }
                            }
                        } else {
                            lastErr = "HTTP " + code;
                        }
                        conn.disconnect();
                    }
                    if (!ids.isEmpty()) break;
                } catch (Throwable t) {
                    lastErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                }
            }

            JSONArray modelArr = new JSONArray();
            for (String id : ids) modelArr.put(id);
            out.put("ok", modelArr.length() > 0);
            out.put("models", modelArr);
            out.put("error", modelArr.length() > 0 ? "" : (lastErr.isEmpty() ? "No models returned" : lastErr));
            return out.toString();
        } catch (Throwable t) {
            return "{\"fetching\":false,\"ok\":false,\"models\":[],\"error\":\"Fetch failed\"}";
        }
    }

    private static JSONObject makeGeminiModelEntry(String id) throws Exception {
        JSONObject m = new JSONObject();
        m.put("name", id.startsWith("models/") ? id : "models/" + id);
        m.put("displayName", id);
        JSONArray methods = new JSONArray();
        methods.put("generateContent");
        methods.put("streamGenerateContent");
        m.put("supportedGenerationMethods", methods);
        return m;
    }

    // -------------------------------------------------------------------------
    // Shared conversion & HTTP helpers
    // -------------------------------------------------------------------------

    private static final class ToolCallAcc {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }

    private static String extractSystemInstruction(JSONObject geminiReq) {
        JSONObject sys = geminiReq.optJSONObject("systemInstruction");
        if (sys == null) sys = geminiReq.optJSONObject("system_instruction");
        if (sys == null) return "";
        JSONArray parts = sys.optJSONArray("parts");
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject p = parts.optJSONObject(i);
            if (p != null && p.has("text")) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(p.optString("text", ""));
            }
        }
        return sb.toString();
    }

    private static JSONArray convertGeminiToolsToOpenAi(JSONArray tools) throws Exception {
        JSONArray out = new JSONArray();
        if (tools == null) return out;
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            if (tool == null) continue;
            JSONArray decls = tool.optJSONArray("functionDeclarations");
            if (decls == null) decls = tool.optJSONArray("function_declarations");
            if (decls == null) continue;
            for (int j = 0; j < decls.length(); j++) {
                JSONObject decl = decls.optJSONObject(j);
                if (decl == null) continue;
                JSONObject fn = new JSONObject();
                fn.put("name", decl.optString("name", "tool"));
                if (decl.has("description")) fn.put("description", decl.optString("description"));
                fn.put("parameters", extractToolParameters(decl));
                JSONObject wrapper = new JSONObject();
                wrapper.put("type", "function");
                wrapper.put("function", fn);
                out.put(wrapper);
            }
        }
        return out;
    }

    private static JSONObject extractToolParameters(JSONObject decl) throws Exception {
        if (decl == null) return defaultEmptySchema();
        JSONObject params = decl.optJSONObject("parameters");
        if (params == null) params = decl.optJSONObject("parametersJsonSchema");
        if (params == null) params = decl.optJSONObject("parameters_json_schema");
        if (params == null) return defaultEmptySchema();
        JSONObject normalized = normalizeSchemaTypes(params);
        if (!normalized.has("type")) {
            normalized.put("type", "object");
        }
        if ("object".equals(normalized.optString("type")) && !normalized.has("properties")) {
            normalized.put("properties", new JSONObject());
        }
        return normalized;
    }

    private static JSONObject extractFunctionCallingConfig(JSONObject geminiReq) {
        if (geminiReq == null) return null;
        JSONObject toolCfg = geminiReq.optJSONObject("toolConfig");
        if (toolCfg == null) toolCfg = geminiReq.optJSONObject("tool_config");
        if (toolCfg == null) return null;
        JSONObject fcc = toolCfg.optJSONObject("functionCallingConfig");
        if (fcc == null) fcc = toolCfg.optJSONObject("function_calling_config");
        return fcc;
    }

    private static Object mapGeminiToolChoiceForOpenAi(JSONObject geminiReq, boolean responsesApi) throws Exception {
        JSONObject fcc = extractFunctionCallingConfig(geminiReq);
        if (fcc == null) return null;
        String mode = fcc.optString("mode", "").trim().toUpperCase(Locale.US);
        if ("NONE".equals(mode)) {
            return "none";
        }
        if ("ANY".equals(mode)) {
            JSONArray allowed = fcc.optJSONArray("allowedFunctionNames");
            if (allowed == null) allowed = fcc.optJSONArray("allowed_function_names");
            if (allowed != null && allowed.length() == 1) {
                String fnName = allowed.optString(0, "").trim();
                if (!fnName.isEmpty()) {
                    JSONObject tc = new JSONObject();
                    tc.put("type", "function");
                    if (responsesApi) {
                        tc.put("name", fnName);
                    } else {
                        JSONObject fn = new JSONObject();
                        fn.put("name", fnName);
                        tc.put("function", fn);
                    }
                    return tc;
                }
            }
            return "required";
        }
        return null;
    }

    private static JSONObject mapGeminiToolChoiceForAnthropic(JSONObject geminiReq, boolean thinkingEnabled) throws Exception {
        JSONObject fcc = extractFunctionCallingConfig(geminiReq);
        if (fcc == null) return null;
        String mode = fcc.optString("mode", "").trim().toUpperCase(Locale.US);
        if ("NONE".equals(mode)) {
            JSONObject tc = new JSONObject();
            tc.put("type", "none");
            return tc;
        }
        // Anthropic rejects forced tool_choice ("any" / "tool") when extended thinking is enabled.
        if ("ANY".equals(mode) && !thinkingEnabled) {
            JSONArray allowed = fcc.optJSONArray("allowedFunctionNames");
            if (allowed == null) allowed = fcc.optJSONArray("allowed_function_names");
            if (allowed != null && allowed.length() == 1) {
                String fnName = allowed.optString(0, "").trim();
                if (!fnName.isEmpty()) {
                    JSONObject tc = new JSONObject();
                    tc.put("type", "tool");
                    tc.put("name", fnName);
                    return tc;
                }
            }
            JSONObject tc = new JSONObject();
            tc.put("type", "any");
            return tc;
        }
        return null;
    }

    private static String mapResponsesFinishReason(JSONObject resp) {
        if (resp == null) return "STOP";
        String status = resp.optString("status", "");
        if ("incomplete".equals(status)) {
            JSONObject details = resp.optJSONObject("incomplete_details");
            String reason = details != null ? details.optString("reason", "") : "";
            if ("max_output_tokens".equals(reason)) return "MAX_TOKENS";
            if ("content_filter".equals(reason)) return "SAFETY";
        }
        return "STOP";
    }

    private static String extractResponsesErrorMessage(JSONObject ev, String fallback) {
        if (ev == null) return fallback;
        JSONObject err = ev.optJSONObject("error");
        if (err != null && !err.optString("message", "").isEmpty()) {
            return err.optString("message");
        }
        JSONObject resp = ev.optJSONObject("response");
        if (resp != null) {
            JSONObject rErr = resp.optJSONObject("error");
            if (rErr != null && !rErr.optString("message", "").isEmpty()) {
                return rErr.optString("message");
            }
        }
        String msg = ev.optString("message", "");
        return !msg.isEmpty() ? msg : fallback;
    }

    private static JSONObject defaultEmptySchema() throws Exception {
        JSONObject s = new JSONObject();
        s.put("type", "object");
        s.put("properties", new JSONObject());
        return s;
    }

    private static int computeAnthropicPromptTokens(int inputTokens, int cacheCreationTokens, int cacheReadTokens) {
        // Official Anthropic API reports input_tokens as uncached tokens only, while
        // some relays already include cache_read_input_tokens inside input_tokens.
        // Avoid double-counting cache reads when input_tokens already covers them.
        if (cacheReadTokens > 0 && cacheCreationTokens == 0 && inputTokens > cacheReadTokens) {
            return inputTokens;
        }
        return inputTokens + cacheCreationTokens + cacheReadTokens;
    }

    private static void enqueueCallId(Map<String, Deque<String>> pending, String name, String callId) {
        Deque<String> q = pending.get(name);
        if (q == null) {
            q = new ArrayDeque<>();
            pending.put(name, q);
        }
        q.addLast(callId);
    }

    private static String consumeCallId(Map<String, Deque<String>> pending, String name, String explicitId,
                                        String fallbackPrefix, int turnIndex, int partIndex) {
        Deque<String> q = pending.get(name);
        if (explicitId != null && !explicitId.isEmpty()) {
            if (q != null) {
                q.removeFirstOccurrence(explicitId);
            }
            return explicitId;
        }
        if (q != null && !q.isEmpty()) {
            return q.removeFirst();
        }
        return deterministicCallId(fallbackPrefix, turnIndex, partIndex, name, "");
    }

    /**
     * Generates a deterministic tool call ID from turn position, tool name, and
     * canonical arguments so repeated requests keep byte-identical prefixes and
     * hit upstream Prompt Prefix Caching instead of re-billing history as fresh input.
     */
    private static String deterministicCallId(String prefix, int turnIndex, int partIndex, String name, String canonicalArgs) {
        String seed = turnIndex + ":" + partIndex + ":" + name + ":" + (canonicalArgs == null ? "" : canonicalArgs);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(prefix.length() + 13);
            hex.append(prefix).append('_');
            for (int i = 0; i < 6; i++) {
                hex.append(String.format(Locale.US, "%02x", digest[i] & 0xFF));
            }
            return hex.toString();
        } catch (Exception e) {
            return prefix + "_" + Integer.toHexString(seed.hashCode()) + "_" + turnIndex + "_" + partIndex;
        }
    }

    private static JSONObject canonicalJsonObject(JSONObject src) throws Exception {
        JSONObject out = new JSONObject();
        TreeSet<String> sortedKeys = new TreeSet<>();
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            sortedKeys.add(keys.next());
        }
        for (String k : sortedKeys) {
            Object v = src.opt(k);
            if (v instanceof JSONObject) {
                out.put(k, canonicalJsonObject((JSONObject) v));
            } else if (v instanceof JSONArray) {
                out.put(k, canonicalJsonArray((JSONArray) v));
            } else {
                out.put(k, v);
            }
        }
        return out;
    }

    private static JSONArray canonicalJsonArray(JSONArray src) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 0; i < src.length(); i++) {
            Object v = src.opt(i);
            if (v instanceof JSONObject) {
                out.put(canonicalJsonObject((JSONObject) v));
            } else if (v instanceof JSONArray) {
                out.put(canonicalJsonArray((JSONArray) v));
            } else {
                out.put(v);
            }
        }
        return out;
    }

    private static String canonicalJsonString(Object obj) {
        if (obj == null) return "{}";
        try {
            if (obj instanceof JSONObject) {
                return canonicalJsonObject((JSONObject) obj).toString();
            }
            if (obj instanceof JSONArray) {
                return canonicalJsonArray((JSONArray) obj).toString();
            }
        } catch (Exception ignored) {
        }
        return obj.toString();
    }

    private static String canonicalSchemaIntegerKeyword(String k) {
        if ("minItems".equals(k) || "min_items".equals(k)) return "minItems";
        if ("maxItems".equals(k) || "max_items".equals(k)) return "maxItems";
        if ("minLength".equals(k) || "min_length".equals(k)) return "minLength";
        if ("maxLength".equals(k) || "max_length".equals(k)) return "maxLength";
        if ("minProperties".equals(k) || "min_properties".equals(k)) return "minProperties";
        if ("maxProperties".equals(k) || "max_properties".equals(k)) return "maxProperties";
        return null;
    }

    private static JSONObject normalizeSchemaTypes(JSONObject schema) throws Exception {
        JSONObject copy = new JSONObject();
        TreeSet<String> sortedKeys = new TreeSet<>();
        Iterator<String> keys = schema.keys();
        while (keys.hasNext()) {
            sortedKeys.add(keys.next());
        }
        for (String k : sortedKeys) {
            Object v = schema.opt(k);
            String intKey = (v instanceof String || v instanceof Number) ? canonicalSchemaIntegerKeyword(k) : null;
            if ("type".equals(k) && v instanceof String) {
                String lower = ((String) v).toLowerCase(Locale.US);
                if (!"type_unspecified".equals(lower)) {
                    copy.put(k, lower);
                }
            } else if ("type".equals(k) && v instanceof JSONArray) {
                JSONArray typeArr = (JSONArray) v;
                JSONArray lowerArr = new JSONArray();
                for (int i = 0; i < typeArr.length(); i++) {
                    Object elem = typeArr.opt(i);
                    if (elem instanceof String) {
                        String lower = ((String) elem).toLowerCase(Locale.US);
                        if (!"type_unspecified".equals(lower)) {
                            lowerArr.put(lower);
                        }
                    } else {
                        lowerArr.put(elem);
                    }
                }
                if (lowerArr.length() > 0) {
                    copy.put(k, lowerArr);
                }
            } else if (intKey != null) {
                // Proto3 JSON encodes int64 schema bounds (minItems/maxLength/etc.) as strings;
                // OpenAI & JSON Schema validators reject stringified integers with HTTP 400.
                if (v instanceof String) {
                    try {
                        copy.put(intKey, Long.parseLong(((String) v).trim()));
                    } catch (NumberFormatException ignored) {
                        copy.put(intKey, v);
                    }
                } else {
                    copy.put(intKey, ((Number) v).longValue());
                }
            } else if (v instanceof JSONObject) {
                copy.put(k, normalizeSchemaTypes((JSONObject) v));
            } else if (v instanceof JSONArray) {
                String outKey = "any_of".equals(k) ? "anyOf" : k;
                JSONArray arr = (JSONArray) v;
                JSONArray arrCopy = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    Object elem = arr.opt(i);
                    arrCopy.put(elem instanceof JSONObject ? normalizeSchemaTypes((JSONObject) elem) : elem);
                }
                copy.put(outKey, arrCopy);
            } else {
                copy.put(k, v);
            }
        }
        if (copy.opt("type") instanceof String && "array".equals(copy.optString("type")) && !copy.has("items")) {
            copy.put("items", new JSONObject());
        }
        return copy;
    }

    private static JSONObject makeGeminiFunctionCallPart(String name, String rawArgs, String id)
            throws Exception {
        JSONObject argsObj;
        try {
            argsObj = (rawArgs != null && !rawArgs.trim().isEmpty())
                    ? new JSONObject(rawArgs) : new JSONObject();
        } catch (Exception e) {
            Log.w(TAG, "Non-object tool arguments for '" + name + "', wrapping as raw: " + formatError(e));
            argsObj = new JSONObject();
            argsObj.put("raw", rawArgs != null ? rawArgs : "");
        }
        JSONObject fc = new JSONObject();
        fc.put("name", name);
        fc.put("args", argsObj);
        if (id != null && !id.isEmpty()) {
            fc.put("id", id);
        }
        JSONObject part = new JSONObject();
        part.put("functionCall", fc);
        return part;
    }

    private static JSONObject buildGeminiChunk(JSONArray parts, String finishReason, JSONObject usageMeta)
            throws Exception {
        JSONObject content = new JSONObject();
        content.put("role", "model");
        content.put("parts", parts);
        JSONObject candidate = new JSONObject();
        candidate.put("index", 0);
        candidate.put("content", content);
        if (finishReason != null && !finishReason.isEmpty()) {
            candidate.put("finishReason", finishReason);
        }
        JSONArray candidates = new JSONArray();
        candidates.put(candidate);
        JSONObject root = new JSONObject();
        root.put("candidates", candidates);
        if (usageMeta != null) {
            root.put("usageMetadata", usageMeta);
        }
        return root;
    }

    private static String mapOpenAiFinishReason(String reason) {
        if (reason == null || reason.isEmpty() || "null".equals(reason)) return null;
        if ("length".equals(reason)) return "MAX_TOKENS";
        if ("content_filter".equals(reason)) return "SAFETY";
        return "STOP";
    }

    private static JSONObject mapOpenAiUsage(JSONObject usage) throws Exception {
        if (usage == null) return null;
        int prompt = usage.optInt("prompt_tokens", usage.optInt("input_tokens", 0));
        int comp = usage.optInt("completion_tokens", usage.optInt("output_tokens", 0));
        int total = usage.optInt("total_tokens", prompt + comp);
        int cached = usage.optInt("prompt_cache_hit_tokens", usage.optInt("cache_read_input_tokens", 0));
        JSONObject pDetails = usage.optJSONObject("prompt_tokens_details");
        if (pDetails == null) pDetails = usage.optJSONObject("input_tokens_details");
        if (pDetails != null && pDetails.has("cached_tokens")) {
            cached = pDetails.optInt("cached_tokens", cached);
        }
        JSONObject u = new JSONObject();
        u.put("promptTokenCount", prompt);
        u.put("candidatesTokenCount", comp);
        u.put("totalTokenCount", total);
        if (cached > 0) {
            u.put("cachedContentTokenCount", cached);
        }
        return u;
    }

    private String resolveApiKey(Map<String, String> headers, String query) {
        String configured = CustomApiPrefs.getApiKey(appContext);
        if (!configured.isEmpty()) return configured;
        String goog = headers.get("x-goog-api-key");
        if (goog != null && !goog.isEmpty()) return goog;
        String auth = headers.get("authorization");
        if (auth != null && !auth.isEmpty()) {
            return auth.startsWith("Bearer ") ? auth.substring(7).trim() : auth.trim();
        }
        if (query != null && !query.isEmpty()) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && "key".equals(pair.substring(0, eq))) {
                    try {
                        return URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    } catch (Exception ignored) {
                        return pair.substring(eq + 1);
                    }
                }
            }
        }
        return "";
    }

    private static String stripBearer(String key) {
        if (key == null) return "";
        String k = key.trim();
        if (k.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return k.substring(7).trim();
        }
        return k;
    }

    private static String formatBearer(String key) {
        return "Bearer " + stripBearer(key);
    }

    private static boolean hasQueryParam(String query, String key, String expectedValue) {
        if (query == null || query.isEmpty()) return false;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equalsIgnoreCase(pair.substring(0, eq).trim())) {
                String val = pair.substring(eq + 1).trim();
                try {
                    val = URLDecoder.decode(val, "UTF-8");
                } catch (Exception ignored) {
                }
                if (expectedValue.equalsIgnoreCase(val)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String stripKnownEndpointSuffix(String cleanUrl) {
        String u = cleanUrl;
        String lower = u.toLowerCase(Locale.US);
        String[] known = new String[]{"/chat/completions", "/responses", "/messages"};
        for (String suf : known) {
            if (lower.endsWith(suf)) {
                u = u.substring(0, u.length() - suf.length());
                break;
            }
        }
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    static String resolveOpenAiEndpoint(String baseUrl, String suffix) {
        String clean = CustomApiPrefs.normalizeBaseUrl(baseUrl);
        String lower = clean.toLowerCase(Locale.US);
        if (lower.endsWith(suffix) || lower.contains(suffix + "?")) {
            return clean;
        }
        clean = stripKnownEndpointSuffix(clean);
        lower = clean.toLowerCase(Locale.US);
        if (lower.matches(".*/v\\d+([a-z0-9]*)?$") || lower.endsWith("/openai")) {
            return clean + suffix;
        }
        return clean + "/v1" + suffix;
    }

    static String resolveAnthropicEndpoint(String baseUrl) {
        String clean = CustomApiPrefs.normalizeBaseUrl(baseUrl);
        String lower = clean.toLowerCase(Locale.US);
        if (lower.endsWith("/messages") || lower.contains("/messages?")) {
            return clean;
        }
        clean = stripKnownEndpointSuffix(clean);
        lower = clean.toLowerCase(Locale.US);
        if (lower.matches(".*/v\\d+([a-z0-9]*)?$")) {
            return clean + "/messages";
        }
        return clean + "/v1/messages";
    }

    private static String joinGeminiUrl(String baseUrl, String path, String query) {
        String clean = stripKnownEndpointSuffix(CustomApiPrefs.normalizeBaseUrl(baseUrl));
        String p = path;
        if (clean.endsWith("/v1beta") && p.startsWith("/v1beta")) {
            p = p.substring("/v1beta".length());
        } else if (clean.endsWith("/v1") && p.startsWith("/v1beta")) {
            clean = clean.substring(0, clean.length() - "/v1".length());
        } else if (clean.endsWith("/v1") && p.startsWith("/v1/")) {
            p = p.substring("/v1".length());
        }
        return clean + p + (query == null || query.isEmpty() ? "" : "?" + query);
    }

    private static boolean isModelsEndpoint(String path) {
        if (path.endsWith("/models") || path.endsWith("/models/")) return true;
        int idx = path.indexOf("/models/");
        if (idx >= 0 && !path.contains(":")) {
            String rest = path.substring(idx + "/models/".length());
            return !rest.isEmpty() && !rest.contains("/");
        }
        return false;
    }

    static String extractModelFromGeminiPath(String path) {
        if (path == null) return "";
        int idx = path.indexOf("/models/");
        if (idx < 0) return "";
        String rest = path.substring(idx + "/models/".length());
        int colon = rest.indexOf(':');
        if (colon >= 0) rest = rest.substring(0, colon);
        int slash = rest.indexOf('/');
        if (slash >= 0) rest = rest.substring(0, slash);
        return rest.trim();
    }

    private static HttpURLConnection openConnection(String urlStr, String method) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setRequestProperty("Connection", "keep-alive");
        return conn;
    }

    private static void writeSseEvent(OutputStream out, JSONObject payload) throws IOException {
        byte[] bytes = ("data: " + payload.toString() + "\n\n").getBytes(StandardCharsets.UTF_8);
        out.write(bytes);
        out.flush();
    }

    private static void tryWriteSseError(OutputStream out, int code, String message) {
        try {
            JSONObject err = new JSONObject();
            JSONObject inner = new JSONObject();
            inner.put("code", code);
            inner.put("message", message != null ? message : "Unknown stream error");
            inner.put("status", code >= 500 ? "INTERNAL" : "INVALID_ARGUMENT");
            err.put("error", inner);
            writeSseEvent(out, err);
        } catch (Throwable ignored) {
        }
    }

    private static void sendJson(OutputStream out, int code, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        writeHeaders(out, code, statusText(code), "application/json; charset=utf-8", bytes.length, false);
        out.write(bytes);
        out.flush();
    }

    private static void sendJsonError(OutputStream out, int code, String message) throws IOException {
        JSONObject err = new JSONObject();
        JSONObject inner = new JSONObject();
        try {
            inner.put("code", code);
            inner.put("message", message != null ? message : "Unknown error");
            inner.put("status", code >= 500 ? "INTERNAL" : "INVALID_ARGUMENT");
            err.put("error", inner);
        } catch (Exception ignored) {
        }
        sendJson(out, code, err.toString());
    }

    private static void writeHeaders(OutputStream out, int code, String reason, String contentType,
                                     int contentLength, boolean sse) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        sb.append("Content-Type: ").append(contentType).append("\r\n");
        sb.append("Connection: close\r\n");
        if (sse) {
            sb.append("Cache-Control: no-cache\r\n");
            sb.append("X-Accel-Buffering: no\r\n");
        } else if (contentLength >= 0) {
            sb.append("Content-Length: ").append(contentLength).append("\r\n");
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static String statusText(int code) {
        switch (code) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 429: return "Too Many Requests";
            case 502: return "Bad Gateway";
            case 503: return "Service Unavailable";
            default: return code >= 500 ? "Internal Server Error" : "Error";
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int prev = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] arr = buf.toByteArray();
                int len = arr.length;
                if (len > 0 && arr[len - 1] == '\r') len--;
                return new String(arr, 0, len, StandardCharsets.US_ASCII);
            }
            if (buf.size() >= MAX_HEADER_LINE_BYTES) {
                throw new IOException("HTTP header line too long");
            }
            buf.write(b);
            prev = b;
        }
        if (buf.size() == 0 && prev == -1) return null;
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readRequestBody(InputStream in, Map<String, String> headers) throws IOException {
        String te = headers.get("transfer-encoding");
        if (te != null && te.toLowerCase(Locale.US).contains("chunked")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] copyBuf = new byte[8192];
            while (true) {
                String sizeLine = readLine(in);
                if (sizeLine == null) {
                    throw new IOException("Unexpected EOF reading chunk size");
                }
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                String trimmed = sizeLine.trim();
                if (trimmed.isEmpty()) continue;
                int chunkSize;
                try {
                    chunkSize = Integer.parseInt(trimmed, 16);
                } catch (NumberFormatException nfe) {
                    throw new IOException("Invalid chunk size: " + trimmed, nfe);
                }
                if (chunkSize < 0) {
                    throw new IOException("Negative chunk size: " + chunkSize);
                }
                if (chunkSize == 0) {
                    String trailer;
                    while ((trailer = readLine(in)) != null && !trailer.isEmpty()) {
                        // consume optional trailers
                    }
                    break;
                }
                if (out.size() + (long) chunkSize > MAX_REQUEST_BODY_BYTES) {
                    throw new IOException("Chunked request body exceeds limit");
                }
                int remaining = chunkSize;
                while (remaining > 0) {
                    int n = in.read(copyBuf, 0, Math.min(copyBuf.length, remaining));
                    if (n == -1) {
                        throw new IOException("Unexpected EOF in chunked request body");
                    }
                    out.write(copyBuf, 0, n);
                    remaining -= n;
                }
                readLine(in);
            }
            return out.toByteArray();
        }
        String cl = headers.get("content-length");
        if (cl == null) return new byte[0];
        int len;
        try {
            len = Integer.parseInt(cl.trim());
        } catch (NumberFormatException nfe) {
            throw new IOException("Invalid Content-Length: " + cl, nfe);
        }
        if (len < 0) {
            throw new IOException("Negative Content-Length: " + len);
        }
        if (len == 0) return new byte[0];
        if (len > MAX_REQUEST_BODY_BYTES) {
            throw new IOException("Content-Length exceeds limit: " + len);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(len, 65536));
        byte[] copyBuf = new byte[8192];
        int remaining = len;
        while (remaining > 0) {
            int n = in.read(copyBuf, 0, Math.min(copyBuf.length, remaining));
            if (n == -1) {
                throw new IOException("Unexpected EOF in request body (read " + (len - remaining) + "/" + len + ")");
            }
            out.write(copyBuf, 0, n);
            remaining -= n;
        }
        return out.toByteArray();
    }

    private static String readStreamPreview(InputStream in, int maxBytes) throws IOException {
        if (in == null || maxBytes <= 0) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 4096));
        byte[] buf = new byte[Math.min(maxBytes, 4096)];
        int remaining = maxBytes;
        int n;
        while (remaining > 0 && (n = in.read(buf, 0, Math.min(buf.length, remaining))) != -1) {
            out.write(buf, 0, n);
            remaining -= n;
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static String readStreamAsString(InputStream in) throws IOException {
        if (in == null) return "";
        return new String(readAllBytes(in), StandardCharsets.UTF_8);
    }
}
