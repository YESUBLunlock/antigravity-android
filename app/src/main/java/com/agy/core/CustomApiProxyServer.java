package com.agy.core;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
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
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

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
    private static final int MAX_REQUEST_BODY_BYTES = 64 * 1024 * 1024;
    private static final int MAX_CONTROL_BODY_BYTES = 64 * 1024;
    private static final int MAX_HEADER_LINE_BYTES = 64 * 1024;
    private static final String CONTROL_PREFIX = "/_agy/custom-api/";
    private static final String CONTROL_TOKEN_HEADER = "x-agy-custom-api-token";

    private final Context appContext;
    private final String controlToken;
    private final byte[] controlTokenBytes;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ServerSocket serverSocket;
    private ExecutorService executor;
    private volatile int boundPort = -1;
    private byte[] cachedAvailableModelsBytes;
    private String cachedAvailableModelsCacheKey = "";
    private long cachedAvailableModelsExpiresAt = 0L;

    public CustomApiProxyServer(Context context) {
        this.appContext = context.getApplicationContext();
        this.controlToken = generateControlToken();
        this.controlTokenBytes = this.controlToken.getBytes(StandardCharsets.UTF_8);
    }

    private static String generateControlToken() {
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[raw.length * 2];
        for (int i = 0; i < raw.length; i++) {
            int v = raw[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public String getControlToken() {
        return controlToken;
    }

    private boolean isAuthorizedControl(Map<String, String> headers) {
        if (headers == null) return false;
        String supplied = headers.get(CONTROL_TOKEN_HEADER);
        if (supplied == null || supplied.isEmpty()) return false;
        return MessageDigest.isEqual(controlTokenBytes, supplied.getBytes(StandardCharsets.UTF_8));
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
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 65536);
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

        if ("OPTIONS".equals(method)) {
            writeHeaders(out, 204, "No Content", "text/plain", -1, false);
            out.flush();
            return;
        }

        // Local authenticated agent control plane. Never forward /_agy/* upstream.
        if (path.startsWith("/_agy/")) {
            handleControlEndpoint(method, path, headers, bodyBytes, out);
            return;
        }

        // Only explicit Custom API selections use the relay. Keep the official catalog intact.
        boolean isV1Internal = path.startsWith("/v1internal:");
        if ("/v1internal:fetchAvailableModels".equals(path)) {
            handleFetchAvailableModels(method, path, query, headers, bodyBytes, out);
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
            forwardOfficial(method, path, query, headers, bodyBytes, true, out);
            return;
        }

        // Token counting fallback (both /v1beta/...:countTokens and /v1internal:countTokens)
        if ("POST".equals(method) && path.endsWith(":countTokens")) {
            DecodedBody decoded;
            try {
                decoded = decodeRequestBody(bodyBytes, headers);
            } catch (IOException gzEx) {
                sendJsonError(out, 400, "Invalid or unsupported Content-Encoding");
                return;
            }
            int estTokens = estimateTokensFromRequestBody(decoded.bytes);
            JSONObject resp = new JSONObject();
            try {
                resp.put("totalTokens", estTokens);
            } catch (Exception ignored) {
            }
            sendJson(out, 200, resp.toString());
            return;
        }

        if (!isV1InternalGen && !("POST".equals(method) && (path.endsWith(":generateContent")
                || path.endsWith(":streamGenerateContent") || path.endsWith(":generateChat")
                || path.endsWith(":streamGenerateChat")))) {
            forwardOfficial(method, path, query, headers, bodyBytes, false, out);
            return;
        }

        DecodedBody decoded;
        try {
            decoded = decodeRequestBody(bodyBytes, headers);
        } catch (IOException gzEx) {
            sendJsonError(out, 400, "Invalid or unsupported Content-Encoding");
            return;
        }
        Map<String, String> officialHeaders = decoded.staleEncodingHeader ? stripContentEncoding(headers) : headers;

        // Fast zero-parse passthrough for official Google requests: avoids allocating
        // multi-megabyte Strings and JSONObject DOMs for large image/video payloads
        // when no local Custom API route handle is present. Preserve valid compressed
        // bodyBytes and Content-Encoding: gzip header; strip stale header on plain JSON.
        if (!containsAscii(decoded.bytes, "agy-route:")) {
            forwardOfficial(method, path, query, officialHeaders, bodyBytes, false, out);
            return;
        }

        // Parse request JSON (unwrap Cloud Code {"model":..., "request":{...}} envelope if v1internal)
        JSONObject outerReq;
        try {
            String rawJson = decoded.bytes.length > 0
                    ? new String(decoded.bytes, StandardCharsets.UTF_8)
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

        CustomApiRoutes route;
        try {
            route = CustomApiRoutes.take(geminiReq);
        } catch (Exception invalid) {
            Log.w(TAG, "409 Custom API route rejected path=" + path + " reason=" + formatError(invalid));
            sendJsonError(out, 409, "Custom API selection expired. Please select the model again.");
            return;
        }
        if (route == null) {
            forwardOfficial(method, path, query, officialHeaders, bodyBytes, false, out);
            return;
        }
        JSONObject provider = CustomApiPrefs.snapshotProvider(appContext, route.providerId);
        if (provider == null) {
            sendJsonError(out, 503, "Custom API provider is unavailable");
            return;
        }
        if (route.subagentOverride && !CustomApiPrefs.providerAllowsModel(appContext, route.providerId, route.model)) {
            Log.w(TAG, "503 Subagent custom API model unavailable provider=" + route.providerId + " model=" + route.model);
            sendJsonError(out, 503, "Custom API model is unavailable for the selected provider");
            return;
        }
        boolean isOrchestrator = route.nativeExecutor || !route.executor.isEmpty();
        boolean execute = false;
        if (isOrchestrator) {
            // A child agent may inherit the route but use a different carrier enum.
            // Skip phase selection when both authorized destinations are identical.
            String executorSource = provider.optString("executorSource", "custom");
            String configured = provider.optString("executorModel", "").trim();
            boolean sameTarget = !route.nativeExecutor && !route.plannerId.isEmpty()
                    && !route.model.isEmpty() && route.model.equals(route.executor)
                    && "custom".equals(executorSource)
                    && (configured.isEmpty() || configured.equals(route.model))
                    && CustomApiPrefs.providerAllowsModel(appContext, route.providerId, route.model);
            int phase = sameTarget ? PHASE_PLANNER : requestPhase(route, requestedModel, outerReq, geminiReq);
            if (phase == PHASE_UNMATCHED) {
                if (route.nativeExecutor && "native".equals(executorSource)) {
                    // Child subagent or auxiliary worker explicitly requesting another native model
                    // while native execution is authorized: strip marker and forward officially.
                    Log.i(TAG, "Orchestrator child/auxiliary model=" + requestedModel
                            + " (planner=" + route.plannerId + ", executor=" + route.executorId
                            + "); forwarding to official native endpoint");
                    forwardOfficial(method, path, query, stripContentEncoding(headers), outerReq.toString().getBytes(StandardCharsets.UTF_8), false, out);
                    return;
                } else if (!route.nativeExecutor && "custom".equals(executorSource)
                        && !route.executor.isEmpty()
                        && CustomApiPrefs.providerAllowsModel(appContext, route.providerId, route.executor)) {
                    // Pure custom dual-model Orchestrator: route child subagents to the authorized
                    // custom executor model without leaking traffic to Google.
                    Log.i(TAG, "Orchestrator child/auxiliary model=" + requestedModel
                            + " (planner=" + route.plannerId + ", executor=" + route.executorId
                            + "); routing to custom executor=" + route.executor);
                    phase = PHASE_EXECUTOR;
                } else {
                    phase = PHASE_CONFLICT;
                }
            }
            if (phase < 0) {
                Log.w(TAG, "409 Orchestrator phase conflict path=" + path + " requested=" + requestedModel
                        + " planner=" + route.plannerId + " executor=" + route.executorId
                        + " nativeExec=" + route.nativeExecutor);
                sendJsonError(out, 409, "Cannot distinguish planner and executor for this request. Check the model pair or use the same Custom API model for both.");
                return;
            }
            execute = phase == PHASE_EXECUTOR;
            if (route.nativeExecutor && execute) {
                // take() removed the local marker from the original request (including wrapped requests).
                forwardOfficial(method, path, query, stripContentEncoding(headers), outerReq.toString().getBytes(StandardCharsets.UTF_8), false, out);
                return;
            }
        }
        String baseUrl = provider.optString("baseUrl", "");
        String apiKey = provider.optString("apiKey", "");
        String effectiveModel = execute ? route.executor : route.model;
        try {
            clarifyCustomIdentity(geminiReq, effectiveModel);
        } catch (org.json.JSONException invalid) {
            sendJsonError(out, 400, "Malformed custom system instruction");
            return;
        }
        String protocol = CustomApiPrefs.resolveProtocol(provider.optString("protocol", CustomApiPrefs.PROTOCOL_AUTO), baseUrl, effectiveModel);
        String configuredThinking = !route.thinkingLevel.isEmpty() ? route.thinkingLevel
                : provider.optString("thinkingLevel", CustomApiPrefs.THINKING_AUTO);
        String thinkingLevel = resolveEffectiveThinkingLevel(configuredThinking, geminiReq, effectiveModel);

        boolean isStream = path.contains(":streamGenerateContent")
                || path.contains(":streamGenerateChat")
                || hasQueryParam(query, "alt", "sse");

        Log.i(TAG, "routing " + path + " -> protocol=" + protocol + " model=" + effectiveModel
                + " thinking=" + thinkingLevel + " orch=" + isOrchestrator
                + " stream=" + isStream + " v1internal=" + isV1InternalGen);

        if (CustomApiPrefs.PROTOCOL_CHATGPT.equals(protocol)) {
            handleChatGpt(geminiReq, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else if (CustomApiPrefs.PROTOCOL_GEMINI.equals(protocol)) {
            handleGeminiFromV1Internal(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else if (CustomApiPrefs.PROTOCOL_ANTHROPIC.equals(protocol)) {
            handleAnthropic(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else if (isDedicatedOpenAiImageModel(effectiveModel)) {
            handleOpenAiImages(geminiReq, baseUrl, apiKey, effectiveModel, isStream, isV1InternalGen, out);
        } else if (CustomApiPrefs.PROTOCOL_OPENAI_RESPONSES.equals(protocol)) {
            handleOpenAiResponses(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        } else {
            handleOpenAiChat(geminiReq, baseUrl, apiKey, effectiveModel, thinkingLevel, isStream, isV1InternalGen, out);
        }
    }

    // -------------------------------------------------------------------------
    // 0. Authenticated local agent control plane (/_agy/custom-api/*)
    // -------------------------------------------------------------------------

    private void handleControlEndpoint(String method, String path, Map<String, String> headers,
                                       byte[] bodyBytes, OutputStream out) throws IOException {
        if (!isAuthorizedControl(headers)) {
            sendJsonError(out, 403, "Unauthorized custom API control request");
            return;
        }
        if ((CONTROL_PREFIX + "models").equals(path)) {
            if (!"GET".equals(method)) {
                sendJsonError(out, 405, "Method not allowed");
                return;
            }
            try {
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("proxyActive", true);
                resp.put("providers", CustomApiPrefs.getEnabledProvidersForAgent(appContext));
                sendJson(out, 200, resp.toString());
            } catch (Exception e) {
                sendJsonError(out, 500, "Failed to build custom model catalog");
            }
            return;
        }
        if ((CONTROL_PREFIX + "subagent-route").equals(path)) {
            if (!"POST".equals(method)) {
                sendJsonError(out, 405, "Method not allowed");
                return;
            }
            DecodedBody decoded;
            try {
                decoded = decodeRequestBody(bodyBytes, headers, MAX_CONTROL_BODY_BYTES);
            } catch (IOException ex) {
                sendJsonError(out, 400, "Invalid control request body");
                return;
            }
            if (decoded.bytes.length > MAX_CONTROL_BODY_BYTES) {
                sendJsonError(out, 400, "Control request body too large");
                return;
            }
            JSONObject req;
            try {
                String raw = decoded.bytes.length > 0 ? new String(decoded.bytes, StandardCharsets.UTF_8) : "{}";
                req = new JSONObject(raw);
            } catch (Exception e) {
                sendJsonError(out, 400, "Invalid JSON body");
                return;
            }
            String providerId = req.optString("providerId", "").trim();
            String model = req.optString("model", "").trim();
            if (model.isEmpty()) {
                sendJsonError(out, 400, "Missing required field: model");
                return;
            }
            String rawThinking = req.has("thinkingLevel") && !req.isNull("thinkingLevel")
                    ? req.optString("thinkingLevel", "").trim() : "";
            String cleanThinking = "";
            if (!rawThinking.isEmpty()) {
                if (!CustomApiPrefs.isValidThinkingLevel(rawThinking)) {
                    sendJsonError(out, 400, "Invalid thinkingLevel (expected auto, off, minimal, low, medium, high, or xhigh)");
                    return;
                }
                cleanThinking = CustomApiPrefs.normalizeThinkingLevel(rawThinking);
            }

            JSONObject provider;
            if (!providerId.isEmpty()) {
                provider = CustomApiPrefs.snapshotProvider(appContext, providerId);
                if (provider == null) {
                    sendJsonError(out, 404, "Custom API provider not found or disabled");
                    return;
                }
                if (!CustomApiPrefs.providerAllowsModel(appContext, providerId, model)) {
                    sendJsonError(out, 403, "Model is not enabled for the specified provider");
                    return;
                }
            } else {
                List<JSONObject> matches = CustomApiPrefs.findEnabledProvidersAllowingModel(appContext, model);
                if (matches.isEmpty()) {
                    sendJsonError(out, 404, "Model not found in any enabled custom API provider");
                    return;
                }
                if (matches.size() > 1) {
                    try {
                        JSONObject err = new JSONObject();
                        JSONObject inner = new JSONObject();
                        inner.put("code", 409);
                        inner.put("message", "Model matches multiple enabled providers; specify providerId");
                        inner.put("status", "INVALID_ARGUMENT");
                        JSONArray candidates = new JSONArray();
                        for (JSONObject m : matches) {
                            candidates.put(new JSONObject()
                                    .put("id", m.optString("id", ""))
                                    .put("name", m.optString("name", "")));
                        }
                        inner.put("matchingProviders", candidates);
                        err.put("error", inner);
                        sendJson(out, 409, err.toString());
                    } catch (Exception e) {
                        sendJsonError(out, 409, "Model matches multiple enabled providers; specify providerId");
                    }
                    return;
                }
                provider = matches.get(0);
                providerId = provider.optString("id", "");
            }

            String marker = CustomApiRoutes.registerSubagent(model, providerId, cleanThinking);
            if (marker == null || marker.isEmpty()) {
                sendJsonError(out, 500, "Failed to register subagent route");
                return;
            }
            try {
                String protocol = provider.optString("protocol", CustomApiPrefs.PROTOCOL_AUTO);
                String baseUrl = provider.optString("baseUrl", "");
                String effectiveThinking = !cleanThinking.isEmpty()
                        ? cleanThinking
                        : provider.optString("thinkingLevel", CustomApiPrefs.THINKING_AUTO);
                JSONObject resp = new JSONObject();
                resp.put("ok", true);
                resp.put("providerId", providerId);
                resp.put("providerName", provider.optString("name", ""));
                resp.put("protocol", protocol);
                resp.put("resolvedProtocol", CustomApiPrefs.resolveProtocol(protocol, baseUrl, model));
                resp.put("model", model);
                resp.put("thinkingLevel", effectiveThinking);
                resp.put("marker", marker);
                resp.put("usage", "Include marker verbatim in define_subagent.SystemPrompt before calling invoke_subagent.");
                sendJson(out, 200, resp.toString());
            } catch (Exception e) {
                sendJsonError(out, 500, "Failed to format subagent route response");
            }
            return;
        }
        sendJsonError(out, 404, "Unknown custom API control endpoint");
    }

    // -------------------------------------------------------------------------
    // 1. Native model catalog and official API passthrough
    // -------------------------------------------------------------------------

    private synchronized void handleFetchAvailableModels(String method, String path, String query,
                                            Map<String, String> headers, byte[] bodyBytes, OutputStream out) throws IOException {
        long now = System.currentTimeMillis();
        String cacheKey;
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String value : new String[]{headers.getOrDefault("authorization", ""),
                    headers.getOrDefault("x-goog-api-key", ""), query}) {
                hash.update(value.getBytes(StandardCharsets.UTF_8));
                hash.update((byte) 0);
            }
            cacheKey = java.util.Arrays.toString(hash.digest(bodyBytes));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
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
            HttpURLConnection conn = openConnection(targetUrl, method, true);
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
            sendJsonError(out, 503, "Model catalog unavailable. Refresh models and retry.");
            return;
        }

        if (code == 200 && respBytes.length > 0) {
            try {
                JSONObject models = new JSONObject(new String(respBytes, StandardCharsets.UTF_8)).optJSONObject("models");
                if (models != null && models.length() > 0) {
                    cachedAvailableModelsBytes = respBytes;
                    cachedAvailableModelsCacheKey = cacheKey;
                    cachedAvailableModelsExpiresAt = System.currentTimeMillis() + MODELS_CACHE_TTL_MS;
                }
            } catch (org.json.JSONException invalid) {
                // Pass the original response through, but never cache malformed data.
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

    static final class DecodedBody {
        final byte[] bytes;
        final boolean wasGzip;
        final boolean staleEncodingHeader;

        DecodedBody(byte[] bytes, boolean wasGzip, boolean staleEncodingHeader) {
            this.bytes = bytes;
            this.wasGzip = wasGzip;
            this.staleEncodingHeader = staleEncodingHeader;
        }
    }

    static DecodedBody decodeRequestBody(byte[] raw, Map<String, String> headers) throws IOException {
        return decodeRequestBody(raw, headers, MAX_REQUEST_BODY_BYTES);
    }

    static DecodedBody decodeRequestBody(byte[] raw, Map<String, String> headers, int maxDecompressedBytes) throws IOException {
        String enc = headers != null ? headers.get("content-encoding") : null;
        if (enc == null || enc.trim().isEmpty()) {
            return new DecodedBody(raw != null ? raw : new byte[0], false, false);
        }
        String[] rawTokens = enc.split(",");
        List<String> tokens = new ArrayList<>();
        for (String tok : rawTokens) {
            String t = tok.trim().toLowerCase(Locale.US);
            if (!t.isEmpty()) tokens.add(t);
        }
        if (tokens.isEmpty() || (tokens.size() == 1 && "identity".equals(tokens.get(0)))) {
            return new DecodedBody(raw != null ? raw : new byte[0], false, false);
        }
        if (tokens.size() != 1 || !"gzip".equals(tokens.get(0))) {
            throw new IOException("Unsupported Content-Encoding");
        }
        if (raw == null || raw.length == 0) {
            return new DecodedBody(new byte[0], false, true);
        }
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B) {
            try (GZIPInputStream gzin = new GZIPInputStream(new java.io.ByteArrayInputStream(raw), 16384)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(raw.length * 3, 262144));
                byte[] buf = new byte[16384];
                int total = 0;
                int n;
                while ((n = gzin.read(buf)) != -1) {
                    total += n;
                    if (total > maxDecompressedBytes) {
                        throw new IOException("Decompressed gzip request body exceeds limit");
                    }
                    out.write(buf, 0, n);
                }
                return new DecodedBody(out.toByteArray(), true, false);
            }
        }
        if (looksLikePlainJson(raw)) {
            return new DecodedBody(raw, false, true);
        }
        throw new IOException("Malformed gzip request body");
    }

    private static boolean looksLikePlainJson(byte[] raw) {
        if (raw == null) return false;
        for (int i = 0; i < raw.length; i++) {
            int b = raw[i] & 0xFF;
            if (b == ' ' || b == '\t' || b == '\r' || b == '\n') continue;
            return b == '{' || b == '[';
        }
        return false;
    }

    static byte[] maybeGunzipRequestBody(byte[] raw, Map<String, String> headers) throws IOException {
        return decodeRequestBody(raw, headers).bytes;
    }

    static Map<String, String> stripContentEncoding(Map<String, String> headers) {
        if (headers == null || !headers.containsKey("content-encoding")) {
            return headers;
        }
        Map<String, String> copy = new LinkedHashMap<>(headers);
        copy.remove("content-encoding");
        return copy;
    }

    static boolean containsAscii(byte[] haystack, String needle) {
        if (haystack == null || needle == null) return false;
        int m = needle.length();
        if (m == 0) return true;
        int n = haystack.length;
        if (m > n) return false;
        byte first = (byte) needle.charAt(0);
        int limit = n - m;
        for (int i = 0; i <= limit; i++) {
            if (haystack[i] != first) continue;
            int j = 1;
            while (j < m && haystack[i + j] == (byte) needle.charAt(j)) {
                j++;
            }
            if (j == m) return true;
        }
        return false;
    }

    private static int estimateTokensFromRequestBody(byte[] bodyBytes) {
        if (bodyBytes == null || bodyBytes.length == 0) return 1;
        int n = bodyBytes.length;
        int asciiChars = 0;
        int cjkChars = 0;
        int otherChars = 0;
        int mediaBlobTokens = 0;
        boolean mayHaveInlineData = n > 1024 && containsAscii(bodyBytes, "\"data\"");
        for (int i = 0; i < n; i++) {
            if (mayHaveInlineData && bodyBytes[i] == '"' && i + 6 < n
                    && bodyBytes[i + 1] == 'd' && bodyBytes[i + 2] == 'a'
                    && bodyBytes[i + 3] == 't' && bodyBytes[i + 4] == 'a'
                    && bodyBytes[i + 5] == '"') {
                int j = i + 6;
                while (j < n && (bodyBytes[j] == ' ' || bodyBytes[j] == '\t' || bodyBytes[j] == '\n' || bodyBytes[j] == '\r')) {
                    j++;
                }
                if (j < n && bodyBytes[j] == ':') {
                    j++;
                    while (j < n && (bodyBytes[j] == ' ' || bodyBytes[j] == '\t' || bodyBytes[j] == '\n' || bodyBytes[j] == '\r')) {
                        j++;
                    }
                    if (j < n && bodyBytes[j] == '"') {
                        int valStart = j + 1;
                        int valEnd = valStart;
                        boolean allBase64 = true;
                        while (valEnd < n && bodyBytes[valEnd] != '"') {
                            int b = bodyBytes[valEnd] & 0xFF;
                            if (b == '\\') {
                                allBase64 = false;
                                break;
                            }
                            if (!((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z')
                                    || (b >= '0' && b <= '9') || b == '+' || b == '/'
                                    || b == '=' || b == '-' || b == '_' || b == '\r' || b == '\n')) {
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
            int b = bodyBytes[i] & 0xFF;
            if (b < 0x80) {
                asciiChars++;
            } else if ((b & 0xE0) == 0xC0) {
                otherChars++;
                i += 1;
            } else if ((b & 0xF0) == 0xE0) {
                if (b >= 0xE3 && b <= 0xEF) cjkChars++;
                else otherChars++;
                i += 2;
            } else if ((b & 0xF8) == 0xF0) {
                otherChars++;
                i += 3;
            }
        }
        // JSON envelope punctuation/keys inflate raw ASCII by ~15%
        double est = (asciiChars * 0.85) / 4.0 + (cjkChars / 1.5) + (otherChars / 2.5) + mediaBlobTokens;
        return Math.max(1, (int) Math.round(est));
    }

    private void forwardOfficial(String method, String path, String query, Map<String, String> headers,
                                 byte[] bodyBytes, boolean controlPlane, OutputStream out) throws IOException {
        String origin = path.startsWith("/v1internal:") ? CustomApiPrefs.DEFAULT_CLOUD_CODE_ENDPOINT
                : CustomApiPrefs.DEFAULT_API_SERVER_URL;
        String targetUrl = origin + path + (query.isEmpty() ? "" : "?" + query);
        HttpURLConnection conn = openConnection(targetUrl, method, true);
        if (controlPlane) {
            conn.setConnectTimeout(CONTROL_PLANE_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(CONTROL_PLANE_READ_TIMEOUT_MS);
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            String k = e.getKey();
            if ("host".equals(k) || "content-length".equals(k) || "transfer-encoding".equals(k)
                    || "connection".equals(k) || "accept-encoding".equals(k)) {
                continue;
            }
            conn.setRequestProperty(k, e.getValue());
        }
        long t0Ns = System.nanoTime();
        long uploadMs = 0L;
        if (bodyBytes.length > 0 && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bodyBytes.length);
            try (OutputStream cos = conn.getOutputStream()) {
                cos.write(bodyBytes);
            }
            uploadMs = (System.nanoTime() - t0Ns) / 1_000_000L;
        }
        int code = conn.getResponseCode();
        long headersMs = (System.nanoTime() - t0Ns) / 1_000_000L;
        long firstDataMs = -1L;
        String ct = conn.getContentType();
        if (ct == null || ct.isEmpty()) ct = "application/json; charset=utf-8";
        boolean sse = ct.toLowerCase(Locale.US).contains("text/event-stream");
        try (InputStream respIn = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
            if (sse || (code < 400 && path.contains(":streamGenerate"))) {
                writeHeaders(out, code, statusText(code), ct, -1, true);
                if (respIn != null) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = respIn.read(buf)) != -1) {
                        if (firstDataMs < 0 && n > 0) {
                            firstDataMs = (System.nanoTime() - t0Ns) / 1_000_000L;
                        }
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } else {
                byte[] respBytes = respIn != null ? readAllBytes(respIn) : new byte[0];
                if (respBytes.length > 0) {
                    firstDataMs = (System.nanoTime() - t0Ns) / 1_000_000L;
                }
                writeHeaders(out, code, statusText(code), ct, respBytes.length, false);
                out.write(respBytes);
                out.flush();
            }
        }
        if (!controlPlane) {
            long totalMs = (System.nanoTime() - t0Ns) / 1_000_000L;
            Log.i(TAG, "Official " + path + " reqBytes=" + bodyBytes.length
                    + " uploadMs=" + uploadMs + " headersMs=" + headersMs
                    + " firstDataMs=" + firstDataMs
                    + " code=" + code + " totalMs=" + totalMs);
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

    private static boolean matchesSlot(String model, String id, String key, int value) {
        if (model.isEmpty()) return false;
        String bareId = id.startsWith("models/") ? id.substring(7) : id;
        return model.equals(bareId) || (value > 0 && model.equals(Integer.toString(value)))
                || (!key.isEmpty() && (model.equals(key) || model.equals("MODEL_" + key)));
    }

    private static final int PHASE_CONFLICT = -1;
    private static final int PHASE_PLANNER = 0;
    private static final int PHASE_EXECUTOR = 1;
    private static final int PHASE_UNMATCHED = 2;

    // 0 planner, 1 executor, 2 unmatched non-empty child/auxiliary model, -1 conflicting or missing model.
    // Never infer a role from prompt text.
    private static int requestPhase(CustomApiRoutes route, String requested, JSONObject outer, JSONObject inner) {
        String model = requested == null ? "" : requested.trim();
        if (model.startsWith("models/")) model = model.substring(7);
        boolean plan = matchesSlot(model, route.plannerId, route.plannerKey, route.plannerValue);
        boolean exec = matchesSlot(model, route.executorId, route.executorKey, route.executorValue);
        String nested = "";
        if (inner != outer && !inner.isNull("model")) {
            nested = inner.optString("model", "").trim();
            if (nested.startsWith("models/")) nested = nested.substring(7);
            plan |= matchesSlot(nested, route.plannerId, route.plannerKey, route.plannerValue);
            exec |= matchesSlot(nested, route.executorId, route.executorKey, route.executorValue);
        }
        for (JSONObject envelope : new JSONObject[]{outer, inner}) {
            String type = envelope.optString("requestType", envelope.optString("request_type", "")).toLowerCase(Locale.US);
            plan |= type.equals("planner") || type.equals("orchestrator_planner");
            exec |= type.equals("executor") || type.equals("orchestrator_executor");
        }
        if (plan && exec) return PHASE_CONFLICT;
        if (exec) return PHASE_EXECUTOR;
        if (plan || route.plannerId.isEmpty()) return PHASE_PLANNER;
        if (!model.isEmpty() || !nested.isEmpty()) return PHASE_UNMATCHED;
        return PHASE_CONFLICT;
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
                    Object rawLevel = tc.has("thinkingLevel") ? tc.opt("thinkingLevel") : tc.opt("thinking_level");
                    String nativeLevel = normalizeGeminiThinkingLevel(rawLevel);
                    if (!nativeLevel.isEmpty()) {
                        return nativeLevel;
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
            normalizeGeminiEnumNumbersForRelay(geminiReq);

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
                        Object rawObj = tc.has("thinkingLevel") ? tc.opt("thinkingLevel") : tc.opt("thinking_level");
                        String rawLvl = normalizeGeminiThinkingLevel(rawObj);
                        if (!rawLvl.isEmpty() || tc.has("thinkingLevel") || tc.has("thinking_level")) {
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
                        Object rawObj = tc.has("thinkingLevel") ? tc.opt("thinkingLevel") : tc.opt("thinking_level");
                        String rawLvl = normalizeGeminiThinkingLevel(rawObj);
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
                    StringBuilder rawCapture = new StringBuilder();
                    int emittedFrames = 0;
                    String line;
                    while ((line = reader.readLine()) != null) {
                        appendRawCapture(rawCapture, line);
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
                            emittedFrames++;
                        }
                    }
                    if (emittedFrames == 0) {
                        tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                                "Unexpected Gemini stream response", "no valid SSE data frames", rawCapture.toString()));
                        return;
                    }
                    out.flush();
                } else {
                    String respStr = readStreamAsString(respIn).trim();
                    JSONObject resp = parseUpstreamJsonObject("Gemini", respStr);
                    boolean alreadyWrapped = resp.has("response") && resp.optJSONObject("response") != null;
                    sendJson(out, 200, (wrapV1Internal && !alreadyWrapped)
                            ? wrapResponseIfNeeded(resp, true).toString()
                            : resp.toString());
                }
            } catch (UpstreamFormatException ufe) {
                Log.w(TAG, "Gemini unexpected upstream response: " + ufe.getMessage());
                if (!headersWritten) {
                    sendJsonError(out, 502, ufe.getMessage());
                } else {
                    tryWriteSseError(out, 502, ufe.getMessage());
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

    // OpenAI Chat Completions
    private void handleOpenAiChat(JSONObject geminiReq, String baseUrl, String apiKey,
                                  String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            JSONObject payload = buildOpenAiChatRequest(geminiReq, model, thinkingLevel, isStream);
            if (isOfficialOpenAiBaseUrl(baseUrl)) {
                payload.put("prompt_cache_key", computeOpenAiPromptCacheKey(model, extractSystemInstruction(geminiReq), geminiReq));
            }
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
            String err = null;
            if (code >= 400) {
                err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                if (isImageEndpointRequiredError(code, err)) {
                    Log.i(TAG, "OpenAI Chat HTTP " + code + " indicated dedicated image endpoint for model="
                            + model + "; falling back to OpenAI Images API");
                    handleOpenAiImages(geminiReq, baseUrl, apiKey, model, isStream, wrapV1Internal, out);
                    return;
                }
                if (isResponsesEndpointRequiredError(code, err)) {
                    Log.i(TAG, "OpenAI Chat HTTP " + code + " indicated Responses API endpoint for model="
                            + model + "; falling back to OpenAI Responses API");
                    handleOpenAiResponses(geminiReq, baseUrl, apiKey, model, thinkingLevel, isStream, wrapV1Internal, out);
                    return;
                }
                if (code == 400) {
                    List<String> stripped = stripOpenAiChatCompatFields(payload);
                    if (!stripped.isEmpty()) {
                        Log.w(TAG, "OpenAI Chat HTTP 400 model=" + model + "; retrying once without " + stripped);
                        reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                        conn = postWithRetry(endpoint, reqHeaders, reqBytes, "OpenAI Chat", model);
                        code = conn.getResponseCode();
                        err = null;
                        if (code >= 400) {
                            err = readStreamAsString(conn.getErrorStream());
                            conn.disconnect();
                            if (isImageEndpointRequiredError(code, err)) {
                                handleOpenAiImages(geminiReq, baseUrl, apiKey, model, isStream, wrapV1Internal, out);
                                return;
                            }
                            if (isResponsesEndpointRequiredError(code, err)) {
                                handleOpenAiResponses(geminiReq, baseUrl, apiKey, model, thinkingLevel, isStream, wrapV1Internal, out);
                                return;
                            }
                        }
                    }
                }
            }
            if (code >= 400) {
                JSONArray msgsArr = payload.optJSONArray("messages");
                JSONArray toolsArr = payload.optJSONArray("tools");
                Log.w(TAG, "OpenAI Chat HTTP " + code + " model=" + model
                        + " msgs=" + (msgsArr != null ? msgsArr.length() : 0)
                        + " tools=" + (toolsArr != null ? toolsArr.length() : 0)
                        + " toolChoice=" + payload.has("tool_choice")
                        + " effort=" + payload.optString("reasoning_effort", "-")
                        + " stream=" + isStream);
                sendJsonError(out, code, "Upstream OpenAI error (" + code + "): " + err);
                return;
            }

            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    headersWritten = true;
                    streamOpenAiChatToGemini(respIn, wrapV1Internal, out);
                } else {
                    String respStr = readStreamAsString(respIn);
                    JSONObject oai = parseUpstreamJsonObject("OpenAI Chat", respStr);
                    JSONObject geminiResp = openAiChatResponseToGemini(oai);
                    sendJson(out, 200, wrapResponseIfNeeded(geminiResp, wrapV1Internal).toString());
                }
            }
        } catch (UpstreamFormatException ufe) {
            Log.w(TAG, "OpenAI chat unexpected upstream response model=" + model);
            if (!headersWritten) {
                sendJsonError(out, 502, ufe.getMessage());
            } else {
                tryWriteSseError(out, 502, ufe.getMessage());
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
        Map<String, String> normalizedCallIds = new HashMap<>();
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
                    List<ToolImageAttachment> toolImageAttachments = new ArrayList<>();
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
                            String callId = normalizeToolCallId(fc.optString("id", "").trim(),
                                    normalizedCallIds, "call", i, p, name, canonicalArgs);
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
                            String rawFrId = fr.optString("id", "").trim();
                            String mappedFrId = rawFrId.isEmpty() ? ""
                                    : normalizeToolCallId(rawFrId, normalizedCallIds, "call", i, p, name, "");
                            String callId = consumeCallId(pendingCallIdsByName, name,
                                    mappedFrId, "call", i, p);
                            FunctionResponsePayload payload = extractFunctionResponsePayload(fr);
                            JSONObject tm = new JSONObject();
                            tm.put("role", "tool");
                            tm.put("tool_call_id", callId);
                            tm.put("content", !payload.text.isEmpty()
                                    ? payload.text
                                    : "[tool returned image(s); see attached user message]");
                            toolResultMsgs.add(tm);
                            if (!payload.images.isEmpty()) {
                                toolImageAttachments.add(new ToolImageAttachment(name, callId, payload.images));
                            }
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
                    if (!toolImageAttachments.isEmpty()) {
                        JSONArray attachParts = new JSONArray();
                        appendChatToolImageParts(toolImageAttachments, attachParts);
                        JSONObject imgMsg = new JSONObject();
                        imgMsg.put("role", "user");
                        imgMsg.put("content", attachParts);
                        messages.put(imgMsg);
                    }
                } else {
                    JSONArray contentParts = new JSONArray();
                    boolean hasMedia = false;
                    StringBuilder textBuf = new StringBuilder();
                    List<JSONObject> toolResultMsgs = new ArrayList<>();
                    List<ToolImageAttachment> toolImageAttachments = new ArrayList<>();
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
                            StringBuilder mediaText = new StringBuilder();
                            List<InlineImage> mediaImages = new ArrayList<>();
                            collectInlineMediaPart(inline, mediaText, mediaImages);
                            for (InlineImage img : mediaImages) {
                                hasMedia = true;
                                JSONObject imgUrl = new JSONObject();
                                imgUrl.put("url", img.toDataUrl());
                                JSONObject ip = new JSONObject();
                                ip.put("type", "image_url");
                                ip.put("image_url", imgUrl);
                                contentParts.put(ip);
                            }
                            if (mediaText.length() > 0) {
                                String t = mediaText.toString();
                                textBuf.append(t);
                                JSONObject tp = new JSONObject();
                                tp.put("type", "text");
                                tp.put("text", t);
                                contentParts.put(tp);
                            }
                        }
                        JSONObject fileData = part.optJSONObject("fileData");
                        if (fileData == null) fileData = part.optJSONObject("file_data");
                        if (fileData != null) {
                            StringBuilder mediaText = new StringBuilder();
                            List<InlineImage> mediaImages = new ArrayList<>();
                            collectFileDataMediaPart(fileData, mediaText, mediaImages);
                            for (InlineImage img : mediaImages) {
                                hasMedia = true;
                                JSONObject imgUrl = new JSONObject();
                                imgUrl.put("url", img.toDataUrl());
                                JSONObject ip = new JSONObject();
                                ip.put("type", "image_url");
                                ip.put("image_url", imgUrl);
                                contentParts.put(ip);
                            }
                            if (mediaText.length() > 0) {
                                String t = mediaText.toString();
                                textBuf.append(t);
                                JSONObject tp = new JSONObject();
                                tp.put("type", "text");
                                tp.put("text", t);
                                contentParts.put(tp);
                            }
                        }
                        JSONObject fr = part.optJSONObject("functionResponse");
                        if (fr == null) fr = part.optJSONObject("function_response");
                        if (fr != null) {
                            String name = fr.optString("name", "tool");
                            String rawFrId = fr.optString("id", "").trim();
                            String mappedFrId = rawFrId.isEmpty() ? ""
                                    : normalizeToolCallId(rawFrId, normalizedCallIds, "call", i, p, name, "");
                            String callId = consumeCallId(pendingCallIdsByName, name,
                                    mappedFrId, "call", i, p);
                            FunctionResponsePayload payload = extractFunctionResponsePayload(fr);
                            JSONObject tm = new JSONObject();
                            tm.put("role", "tool");
                            tm.put("tool_call_id", callId);
                            tm.put("content", !payload.text.isEmpty()
                                    ? payload.text
                                    : "[tool returned image(s); see attached user message]");
                            toolResultMsgs.add(tm);
                            if (!payload.images.isEmpty()) {
                                toolImageAttachments.add(new ToolImageAttachment(name, callId, payload.images));
                            }
                        }
                    }
                    for (JSONObject tm : toolResultMsgs) {
                        messages.put(tm);
                    }
                    if (!toolImageAttachments.isEmpty()) {
                        JSONArray mergedParts = new JSONArray();
                        appendChatToolImageParts(toolImageAttachments, mergedParts);
                        for (int cp = 0; cp < contentParts.length(); cp++) {
                            mergedParts.put(contentParts.get(cp));
                        }
                        JSONObject msg = new JSONObject();
                        msg.put("role", "user");
                        msg.put("content", mergedParts);
                        messages.put(msg);
                    } else if (hasMedia) {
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
        req.put("messages", sanitizeOpenAiChatMessages(messages));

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

    private static String chatText(JSONObject message) {
        Object value = message.opt("content");
        if (value instanceof String) return (String) value;
        StringBuilder text = new StringBuilder();
        if (value instanceof JSONArray) {
            JSONArray parts = (JSONArray) value;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                String type = part.optString("type");
                if (("text".equals(type) || "output_text".equals(type)) && part.opt("text") instanceof String)
                    text.append(part.optString("text"));
            }
        }
        return text.toString();
    }

    private static JSONArray chatCalls(JSONObject message) throws Exception {
        JSONArray calls = message.optJSONArray("tool_calls");
        JSONObject legacy = message.optJSONObject("function_call");
        if ((calls == null || calls.length() == 0) && legacy != null)
            return new JSONArray().put(new JSONObject().put("function", legacy));
        return calls;
    }

    private static final int MAX_UNEXPECTED_BODY_CHARS = 4096;

    private static final class UpstreamFormatException extends IOException {
        UpstreamFormatException(String message) {
            super(message);
        }
    }

    static String clipUnexpectedBody(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.length() <= MAX_UNEXPECTED_BODY_CHARS) return trimmed;
        return trimmed.substring(0, MAX_UNEXPECTED_BODY_CHARS)
                + "\n...[truncated, total " + trimmed.length() + " chars]";
    }

    static String formatUnexpectedUpstreamError(String label, String detail, String rawBody) {
        StringBuilder sb = new StringBuilder();
        sb.append(label);
        if (detail != null && !detail.isEmpty()) {
            sb.append(" (").append(detail).append(")");
        }
        String clipped = clipUnexpectedBody(rawBody);
        if (!clipped.isEmpty()) {
            sb.append("\nRaw upstream response:\n").append(clipped);
        }
        return sb.toString();
    }

    private static void appendRawCapture(StringBuilder capture, String line) {
        if (capture == null || line == null || capture.length() >= MAX_UNEXPECTED_BODY_CHARS + 64) return;
        if (capture.length() > 0) capture.append('\n');
        int remaining = (MAX_UNEXPECTED_BODY_CHARS + 64) - capture.length();
        if (line.length() <= remaining) capture.append(line);
        else capture.append(line, 0, remaining);
    }

    private static JSONObject parseUpstreamJsonObject(String protocolLabel, String respStr) throws IOException {
        try {
            return new JSONObject(respStr == null ? "" : respStr.trim());
        } catch (Exception e) {
            throw new UpstreamFormatException(formatUnexpectedUpstreamError(
                    "Unexpected " + protocolLabel + " response", "non-JSON HTTP 200", respStr));
        }
    }

    private static boolean hasSubstantiveGeminiParts(JSONArray parts) {
        if (parts == null) return false;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null) continue;
            if (part.has("functionCall") || part.has("inlineData") || part.has("inline_data")) return true;
            if (!part.optBoolean("thought", false) && !part.optString("text", "").trim().isEmpty()) return true;
        }
        return false;
    }

    private static String emptyChatError(String finish, boolean reasoning) {
        String reason = finish == null ? "missing" : finish.matches("stop|length|content_filter|tool_calls|function_call") ? finish : "other";
        return "OpenAI Chat returned no text or tool calls (finish=" + reason + ", reasoning=" + reasoning + ")";
    }

    static void streamOpenAiChatToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        Map<Integer, ToolCallAcc> toolAcc = new LinkedHashMap<>();
        StringBuilder rawCapture = new StringBuilder();
        String lastFinishReason = null;
        JSONObject lastUsage = null;
        boolean hasText = false, hasReasoning = false, sawData = false;
        String line;
        while ((line = reader.readLine()) != null) {
            appendRawCapture(rawCapture, line);
            // Some relays ignore stream=true and return a single JSON completion or error object.
            if (!sawData && line.trim().startsWith("{")) {
                StringBuilder body = new StringBuilder(line);
                while ((line = reader.readLine()) != null) {
                    body.append('\n').append(line);
                    appendRawCapture(rawCapture, line);
                }
                String bodyStr = body.toString();
                JSONObject obj;
                try {
                    obj = new JSONObject(bodyStr);
                } catch (Exception badJson) {
                    tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                            "Unexpected OpenAI Chat response", "malformed JSON", bodyStr));
                    return;
                }
                if (obj.has("error") && !obj.isNull("error")) {
                    JSONObject errObj = obj.optJSONObject("error");
                    String errMsg = errObj != null ? errObj.optString("message", obj.optString("error")) : obj.optString("error");
                    tryWriteSseError(out, 502, "Upstream OpenAI error: " + errMsg);
                    return;
                }
                try {
                    JSONObject result = openAiChatResponseToGemini(obj);
                    writeSseEvent(out, wrapResponseIfNeeded(result, wrapV1Internal));
                    out.flush();
                } catch (IOException emptyOrUnexpected) {
                    tryWriteSseError(out, 502, emptyOrUnexpected.getMessage());
                }
                return;
            }
            if (!line.startsWith("data:")) continue;
            sawData = true;
            String data = line.substring(5).trim();
            if ("[DONE]".equals(data)) break;
            if (data.isEmpty()) continue;
            JSONObject chunk;
            try {
                chunk = new JSONObject(data);
            } catch (Exception ignored) {
                Log.w(TAG, "Skipping non-JSON OpenAI Chat SSE frame");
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
            if (delta == null) delta = choice.optJSONObject("message");
            if (delta == null) continue;

            JSONArray outParts = new JSONArray();
            String reasoning = delta.optString("reasoning_content", delta.optString("reasoning", ""));
            if (!reasoning.isEmpty() && !"null".equals(reasoning)) {
                JSONObject tp = new JSONObject();
                tp.put("text", reasoning);
                tp.put("thought", true);
                hasReasoning = true;
                outParts.put(tp);
            }
            String content = chatText(delta);
            if (!content.isEmpty()) {
                JSONObject tp = new JSONObject();
                if (!content.trim().isEmpty()) hasText = true;
                tp.put("text", content);
                outParts.put(tp);
            }
            JSONArray tcs = chatCalls(delta);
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
        if (!hasText && finalParts.length() == 0) {
            String error = formatUnexpectedUpstreamError(
                    emptyChatError(lastFinishReason, hasReasoning), null, rawCapture.toString());
            Log.w(TAG, emptyChatError(lastFinishReason, hasReasoning));
            tryWriteSseError(out, 502, error);
            return;
        }
        String mappedFinish = mapOpenAiFinishReason(lastFinishReason);
        JSONObject usageMeta = mapOpenAiUsage(lastUsage);
        if (finalParts.length() > 0 || mappedFinish != null || usageMeta != null) {
            writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(finalParts, mappedFinish != null ? mappedFinish : "STOP", usageMeta), wrapV1Internal));
        }
        out.flush();
    }

    static JSONObject openAiChatResponseToGemini(JSONObject oai) throws Exception {
        if (oai.has("error") && !oai.isNull("error")) {
            JSONObject errObj = oai.optJSONObject("error");
            String errMsg = errObj != null ? errObj.optString("message", oai.optString("error")) : oai.optString("error");
            throw new IOException("Upstream OpenAI error: " + errMsg);
        }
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
                    String content = chatText(msg);
                    if (!content.isEmpty()) {
                        JSONObject tp = new JSONObject();
                        tp.put("text", content);
                        parts.put(tp);
                    }
                    JSONArray tcs = chatCalls(msg);
                    if (tcs != null) {
                        for (int i = 0; i < tcs.length(); i++) {
                            JSONObject tc = tcs.optJSONObject(i);
                            if (tc == null) continue;
                            JSONObject fn = tc.optJSONObject("function");
                            if (fn != null && !fn.isNull("name") && !fn.optString("name").trim().isEmpty()) {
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
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (part.has("functionCall") || (!part.optBoolean("thought") && !part.optString("text").trim().isEmpty()))
                return buildGeminiChunk(parts, finishReason, mapOpenAiUsage(oai.optJSONObject("usage")));
        }
        JSONObject first = choices == null ? null : choices.optJSONObject(0);
        throw new UpstreamFormatException(formatUnexpectedUpstreamError(
                emptyChatError(first == null ? null : first.optString("finish_reason", null),
                        parts.length() > 0 && parts.getJSONObject(0).optBoolean("thought")),
                null, oai.toString()));
    }

    // -------------------------------------------------------------------------
    // 3. OpenAI Responses API (/v1/responses)
    // -------------------------------------------------------------------------

    // Worker threads only. Neither endpoint nor credentials come from the relay profile.
    private static HttpURLConnection openChatGpt(Context context, boolean inference) throws IOException {
        String token;
        try {
            token = ChatGptOAuth.accessToken(context);
        } catch (Exception authFailure) {
            throw new IOException("ChatGPT sign-in required");
        }
        if (token == null || !token.matches("[A-Za-z0-9._~+/-]+=*")) {
            throw new IOException("ChatGPT sign-in required");
        }
        HttpURLConnection conn = openConnection(CustomApiPrefs.CHATGPT_URL + (inference ? "/responses" : "/models"),
                inference ? "POST" : "GET", false);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", inference ? "text/event-stream" : "application/json");
        return conn;
    }

    public static String fetchChatGptModelsJson(android.content.Context context) throws Exception {
        HttpURLConnection conn = openChatGpt(context, false);
        try {
            conn.setReadTimeout(15_000);
            int status = conn.getResponseCode();
            JSONArray ids = new JSONArray();
            JSONObject labels = new JSONObject();
            if (status == 200) {
                try (InputStream in = conn.getInputStream()) {
                    JSONArray models = new JSONObject(readStreamAsString(in)).getJSONArray("models");
                    for (int i = 0; i < models.length(); i++) {
                        JSONObject m = models.optJSONObject(i);
                        if (m == null || !"list".equals(m.optString("visibility")) || m.isNull("slug")) continue;
                        String slug = m.optString("slug").trim();
                        if (slug.isEmpty() || labels.has(slug)) continue;
                        ids.put(slug);
                        labels.put(slug, m.optString("display_name", slug));
                    }
                }
            }
            return new JSONObject().put("fetching", false).put("baseUrl", CustomApiPrefs.CHATGPT_URL)
                    .put("models", ids).put("displayNames", labels).put("ok", ids.length() > 0)
                    .put("error", status != 200 ? "HTTP " + status : ids.length() == 0 ? "No models returned" : "")
                    .toString();
        } catch (Exception failure) {
            throw new IOException("ChatGPT model fetch failed");
        } finally {
            conn.disconnect();
        }
    }

    static JSONObject buildChatGptRequest(JSONObject geminiReq, String model, String thinkingLevel) throws Exception {
        return buildChatGptRequest(geminiReq, model, thinkingLevel, true);
    }

    static JSONObject buildChatGptRequest(JSONObject geminiReq, String model, String thinkingLevel,
                                          boolean includeReasoningSummary) throws Exception {
        JSONObject req = buildOpenAiResponsesRequest(geminiReq, model, thinkingLevel, true);
        req.put("store", false);
        req.remove("temperature");
        req.remove("max_output_tokens");
        if (includeReasoningSummary) {
            JSONObject reasoning = req.optJSONObject("reasoning");
            if (reasoning != null && !reasoning.has("summary")) {
                reasoning.put("summary", "auto");
            }
        }
        // SIWC supports client function/custom tools via additional_tools; hosted built-in tools
        // such as image_generation are unsupported on the ChatGPT OAuth route and must not be
        // placed in additional_tools or mutated with strict=false.
        JSONArray tools = (JSONArray) req.remove("tools");
        if (tools != null) {
            JSONArray clientTools = new JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                String toolType = tool.optString("type", "");
                if ("function".equals(toolType)) {
                    tool.put("strict", false);
                    clientTools.put(tool);
                } else if ("custom".equals(toolType)) {
                    clientTools.put(tool);
                }
            }
            if (clientTools.length() > 0) {
                JSONArray history = req.getJSONArray("input");
                JSONArray input = new JSONArray().put(new JSONObject().put("type", "additional_tools")
                        .put("role", "developer").put("tools", clientTools));
                for (int i = 0; i < history.length(); i++) input.put(history.get(i));
                req.put("input", sanitizeResponsesInput(input));
            } else {
                req.remove("tool_choice");
            }
        }
        return req;
    }

    static boolean isUnsupportedReasoningSummaryError(String errBody) {
        if (errBody == null || errBody.isEmpty()) return false;
        String lower = errBody.toLowerCase(Locale.US);
        if (!lower.contains("summary")) return false;
        return lower.contains("reasoning.summary")
                || lower.contains("unsupported")
                || lower.contains("unknown")
                || lower.contains("unrecognized")
                || lower.contains("invalid")
                || lower.contains("not supported")
                || lower.contains("additional properties")
                || lower.contains("extra_forbidden")
                || lower.contains("unexpected");
    }

    private void handleChatGpt(JSONObject request, String model, String thinking, boolean stream,
                               boolean wrap, OutputStream out) throws IOException {
        HttpURLConnection conn = null;
        boolean started = false;
        boolean shouldDisconnect = false;
        try {
            long t0Ns = System.nanoTime();
            long uploadMs = 0L;
            long headersMs = 0L;
            int status = 0;
            byte[] body = new byte[0];
            for (int attempt = 0; attempt < 2; attempt++) {
                boolean includeSummary = (attempt == 0);
                JSONObject reqObj = buildChatGptRequest(request, model, thinking, includeSummary);
                JSONObject reasoningObj = reqObj.optJSONObject("reasoning");
                boolean hasSummary = reasoningObj != null && reasoningObj.has("summary");
                body = reqObj.toString().getBytes(StandardCharsets.UTF_8);
                t0Ns = System.nanoTime();
                conn = openChatGpt(appContext, true);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(body.length);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream upstream = conn.getOutputStream()) {
                    upstream.write(body);
                }
                uploadMs = (System.nanoTime() - t0Ns) / 1_000_000L;
                status = conn.getResponseCode();
                headersMs = (System.nanoTime() - t0Ns) / 1_000_000L;
                if (status == 400 && attempt == 0 && hasSummary) {
                    String errPreview = readStreamPreview(conn.getErrorStream(), 8192);
                    if (isUnsupportedReasoningSummaryError(errPreview)) {
                        Log.w(TAG, "ChatGPT HTTP 400 rejected reasoning.summary; retrying once without summary model=" + model);
                        conn.disconnect();
                        conn = null;
                        continue;
                    }
                }
                break;
            }
            if (status != 200) {
                shouldDisconnect = true;
                long totalMs = (System.nanoTime() - t0Ns) / 1_000_000L;
                Log.i(TAG, "ChatGPT model=" + model + " reqBytes=" + body.length
                        + " uploadMs=" + uploadMs + " headersMs=" + headersMs
                        + " status=" + status + " totalMs=" + totalMs);
                sendJsonError(out, status >= 400 && status <= 599 ? status : 502, "ChatGPT HTTP " + status);
                return;
            }
            long[] timingsNs = new long[]{t0Ns, -1L, -1L};
            try (InputStream in = conn.getInputStream()) {
                if (stream) {
                    writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
                    started = true;
                }
                readChatGptStream(in, stream, wrap, out, timingsNs);
            }
            long firstDataMs = timingsNs[1] >= 0 ? (timingsNs[1] - t0Ns) / 1_000_000L : -1L;
            long firstTextMs = timingsNs[2] >= 0 ? (timingsNs[2] - t0Ns) / 1_000_000L : -1L;
            long totalMs = (System.nanoTime() - t0Ns) / 1_000_000L;
            Log.i(TAG, "ChatGPT model=" + model + " reqBytes=" + body.length
                    + " uploadMs=" + uploadMs + " headersMs=" + headersMs
                    + " firstDataMs=" + firstDataMs + " firstTextMs=" + firstTextMs
                    + " status=" + status + " totalMs=" + totalMs);
        } catch (Exception failure) {
            shouldDisconnect = true;
            String message = "ChatGPT request failed before response.completed";
            if (started) tryWriteSseError(out, 502, message);
            else if ("ChatGPT sign-in required".equals(failure.getMessage())) sendJsonError(out, 401, failure.getMessage());
            else sendJsonError(out, 502, message);
        } finally {
            if (conn != null && shouldDisconnect) conn.disconnect();
        }
    }

    // SIWC always streams upstream. Flush text/thinking deltas immediately as each SSE
    // event arrives (low TTFT), while holding tool calls and final items until
    // response.completed so a late quota error never triggers local execution of a failed turn.
    static void readChatGptStream(InputStream in, boolean stream, boolean wrap, OutputStream out) throws Exception {
        readChatGptStream(in, stream, wrap, out, null);
    }

    static void readChatGptStream(InputStream in, boolean stream, boolean wrap, OutputStream out,
                                  long[] timingsNs) throws Exception {
        ResponsesStreamState state = new ResponsesStreamState();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        StringBuilder data = new StringBuilder();
        while (true) {
            String line = reader.readLine();
            boolean eof = (line == null);
            if (!eof && !line.isEmpty() && timingsNs != null && timingsNs.length >= 2 && timingsNs[1] < 0) {
                timingsNs[1] = System.nanoTime();
            }
            JSONObject event = null;
            if (!eof) {
                if (line.startsWith("data:")) {
                    String chunk = line.substring(5).trim();
                    if (chunk.isEmpty()) continue;
                    if ("[DONE]".equals(chunk)) {
                        if (data.length() > 0) {
                            event = parseJsonObjectOrNull(data.toString());
                            data.setLength(0);
                            if (event != null && handleChatGptStreamEvent(event, state, stream, wrap, out, timingsNs)) {
                                return;
                            }
                        }
                        break;
                    }
                    if (data.length() > 0 && looksCompleteJsonObject(data) && chunk.startsWith("{")) {
                        event = parseJsonObjectOrNull(data.toString());
                        data.setLength(0);
                        data.append(chunk);
                    } else {
                        if (data.length() > 0) data.append('\n');
                        data.append(chunk);
                        continue;
                    }
                } else if (line.isEmpty()) {
                    if (data.length() == 0) continue;
                    event = parseJsonObjectOrNull(data.toString());
                    data.setLength(0);
                } else {
                    continue;
                }
            } else {
                if (data.length() == 0) break;
                event = parseJsonObjectOrNull(data.toString());
                data.setLength(0);
            }
            if (event != null && handleChatGptStreamEvent(event, state, stream, wrap, out, timingsNs)) {
                return;
            }
            if (eof) break;
        }
        throw new IOException("Missing response.completed");
    }

    private static boolean handleChatGptStreamEvent(JSONObject event, ResponsesStreamState state,
                                                    boolean stream, boolean wrap, OutputStream out,
                                                    long[] timingsNs) throws Exception {
        String type = event.optString("type", "");
        int outputIndex = event.has("output_index") ? event.optInt("output_index", -1) : -1;
        int textIndex = outputIndex >= 0 ? outputIndex : 0;
        JSONObject response = event.optJSONObject("response");
        if ("response.failed".equals(type) || "response.incomplete".equals(type) || "error".equals(type)) {
            JSONObject error = response != null ? response.optJSONObject("error") : event.optJSONObject("error");
            String code = (error != null ? error : event).optString("code");
            int status = 502;
            String message = "ChatGPT " + type;
            if ("subscription_sharing_usage_limit_exceeded".equals(code)) {
                status = 429;
                message = code + ": https://chatgpt.com/settings/usage";
            } else if ("subscription_sharing_usage_unavailable".equals(code)) {
                status = 503;
                message = code + ": try again later";
            }
            if (stream) tryWriteSseError(out, status, message);
            else sendJsonError(out, status, message);
            return true;
        }
        if ("response.output_text.delta".equals(type) || "response.reasoning_summary_text.delta".equals(type)) {
            boolean thought = type.startsWith("response.reasoning");
            String delta = event.optString("delta", "");
            if (!delta.isEmpty() && timingsNs != null && timingsNs.length >= 3 && timingsNs[2] < 0) {
                timingsNs[2] = System.nanoTime();
            }
            if (!thought && !delta.isEmpty()) {
                state.recordTextDelta(textIndex, event.optString("item_id", ""), delta, !stream);
            }
            if (stream && !delta.isEmpty()) {
                JSONObject part = new JSONObject().put("text", delta);
                if (thought) part.put("thought", true);
                writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(new JSONArray().put(part), null, null), wrap));
            }
        } else if ("response.refusal.delta".equals(type)) {
            String delta = event.optString("delta", "");
            if (!delta.isEmpty()) {
                state.recordRefusalDelta(textIndex, event.optString("item_id", ""), delta, !stream);
                if (stream) {
                    JSONObject part = new JSONObject().put("text", delta);
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(new JSONArray().put(part), null, null), wrap));
                }
            }
        } else if ("response.image_generation_call.partial_image".equals(type)
                || "response.image_generation_call.in_progress".equals(type)
                || "response.image_generation_call.generating".equals(type)) {
            // Ignore non-final image generation progress/partial frames.
        } else if ("response.output_item.added".equals(type)) {
            state.recordItemAdded(outputIndex, event.optJSONObject("item"));
        } else if ("response.function_call_arguments.delta".equals(type)) {
            state.recordFunctionArgDelta(outputIndex, event.optString("item_id", ""), event.optString("delta", ""));
        } else if ("response.function_call_arguments.done".equals(type)) {
            state.recordFunctionArgDone(outputIndex, event.optString("item_id", ""), event.optString("arguments", ""));
        } else if ("response.output_item.done".equals(type)) {
            JSONObject item = state.hydrateItem(outputIndex, event.optJSONObject("item"));
            if (item != null) {
                state.recordDoneItem(outputIndex, item);
            }
        } else if ("response.completed".equals(type)) {
            if (response == null) response = new JSONObject();
            JSONArray finalParts = state.collectFinalParts(response, stream);
            JSONObject result = wrapResponseIfNeeded(
                    buildGeminiChunk(finalParts, mapResponsesFinishReason(response),
                            mapOpenAiUsage(response.optJSONObject("usage"))),
                    wrap);
            if (stream) writeSseEvent(out, result);
            else sendJson(out, 200, result.toString());
            return true;
        }
        return false;
    }

    private void handleOpenAiResponses(JSONObject geminiReq, String baseUrl, String apiKey,
                                       String model, String thinkingLevel, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            JSONObject payload = buildOpenAiResponsesRequest(geminiReq, model, thinkingLevel, isStream);
            boolean officialOpenAi = isOfficialOpenAiBaseUrl(baseUrl);
            if (officialOpenAi) {
                payload.put("prompt_cache_key", computeOpenAiPromptCacheKey(model, extractSystemInstruction(geminiReq), geminiReq));
            }
            boolean summaryAdded = false;
            if (officialOpenAi) {
                JSONObject reasoning = payload.optJSONObject("reasoning");
                if (reasoning != null && !reasoning.has("summary")) {
                    reasoning.put("summary", "auto");
                    summaryAdded = true;
                }
            }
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
            String err = null;
            if (code == 400 && summaryAdded) {
                err = readStreamPreview(conn.getErrorStream(), 8192);
                if (isUnsupportedReasoningSummaryError(err)) {
                    conn.disconnect();
                    JSONObject reasoning = payload.optJSONObject("reasoning");
                    if (reasoning != null) reasoning.remove("summary");
                    Log.w(TAG, "OpenAI Responses HTTP 400 rejected reasoning.summary; retrying once without summary model=" + model);
                    reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                    conn = postWithRetry(endpoint, reqHeaders, reqBytes, "OpenAI Responses", model);
                    code = conn.getResponseCode();
                    err = null;
                }
            }
            if (code >= 400) {
                if (err == null) err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                if (isImageEndpointRequiredError(code, err)) {
                    Log.i(TAG, "OpenAI Responses HTTP " + code + " indicated dedicated image endpoint for model="
                            + model + "; falling back to OpenAI Images API");
                    handleOpenAiImages(geminiReq, baseUrl, apiKey, model, isStream, wrapV1Internal, out);
                    return;
                }
                if (code == 400) {
                    List<String> stripped = stripOpenAiResponsesCompatFields(payload);
                    if (!stripped.isEmpty()) {
                        Log.w(TAG, "OpenAI Responses HTTP 400 model=" + model + "; retrying once without " + stripped);
                        reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                        conn = postWithRetry(endpoint, reqHeaders, reqBytes, "OpenAI Responses", model);
                        code = conn.getResponseCode();
                        err = null;
                        if (code >= 400) {
                            err = readStreamAsString(conn.getErrorStream());
                            conn.disconnect();
                            if (isImageEndpointRequiredError(code, err)) {
                                handleOpenAiImages(geminiReq, baseUrl, apiKey, model, isStream, wrapV1Internal, out);
                                return;
                            }
                        }
                    }
                }
            }
            if (code >= 400) {
                sendJsonError(out, code, "Upstream Responses API error (" + code + "): " + err);
                return;
            }
            try (InputStream respIn = conn.getInputStream()) {
                if (isStream) {
                    headersWritten = true;
                    streamOpenAiResponsesToGemini(respIn, wrapV1Internal, out);
                } else {
                    String respStr = readStreamAsString(respIn);
                    JSONObject resp = parseUpstreamJsonObject("OpenAI Responses", respStr);
                    sendJson(out, 200, wrapResponseIfNeeded(openAiResponsesToGemini(resp), wrapV1Internal).toString());
                }
            }
        } catch (UpstreamFormatException ufe) {
            Log.w(TAG, "OpenAI Responses unexpected upstream response model=" + model);
            if (!headersWritten) {
                sendJsonError(out, 502, ufe.getMessage());
            } else {
                tryWriteSseError(out, 502, ufe.getMessage());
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
        Map<String, String> normalizedCallIds = new HashMap<>();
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
                        StringBuilder mediaText = new StringBuilder();
                        List<InlineImage> mediaImages = new ArrayList<>();
                        collectInlineMediaPart(inline, mediaText, mediaImages);
                        if (!isAssistant) {
                            for (InlineImage img : mediaImages) {
                                hasMedia = true;
                                JSONObject ip = new JSONObject();
                                ip.put("type", "input_image");
                                ip.put("image_url", img.toDataUrl());
                                mediaContent.put(ip);
                            }
                        } else if (!mediaImages.isEmpty()) {
                            for (InlineImage img : mediaImages) {
                                if (mediaText.length() > 0) mediaText.append('\n');
                                mediaText.append("[assistant inline ").append(img.mimeType).append(" image]");
                            }
                        }
                        if (mediaText.length() > 0) {
                            String decoded = mediaText.toString();
                            textBuf.append(decoded);
                            JSONObject tp = new JSONObject();
                            tp.put("type", isAssistant ? "output_text" : "input_text");
                            tp.put("text", decoded);
                            mediaContent.put(tp);
                        }
                    }
                    JSONObject fileData = part.optJSONObject("fileData");
                    if (fileData == null) fileData = part.optJSONObject("file_data");
                    if (fileData != null) {
                        StringBuilder mediaText = new StringBuilder();
                        List<InlineImage> mediaImages = new ArrayList<>();
                        collectFileDataMediaPart(fileData, mediaText, mediaImages);
                        if (!isAssistant) {
                            for (InlineImage img : mediaImages) {
                                hasMedia = true;
                                JSONObject ip = new JSONObject();
                                ip.put("type", "input_image");
                                ip.put("image_url", img.toDataUrl());
                                mediaContent.put(ip);
                            }
                        }
                        if (mediaText.length() > 0) {
                            String decoded = mediaText.toString();
                            textBuf.append(decoded);
                            JSONObject tp = new JSONObject();
                            tp.put("type", isAssistant ? "output_text" : "input_text");
                            tp.put("text", decoded);
                            mediaContent.put(tp);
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
                        String callId = normalizeToolCallId(fc.optString("id", "").trim(),
                                normalizedCallIds, "call", i, p, name, canonicalArgs);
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
                        String rawFrId = fr.optString("id", "").trim();
                        String mappedFrId = rawFrId.isEmpty() ? ""
                                : normalizeToolCallId(rawFrId, normalizedCallIds, "call", i, p, name, "");
                        String callId = consumeCallId(pendingCallIdsByName, name,
                                mappedFrId, "call", i, p);
                        FunctionResponsePayload payload = extractFunctionResponsePayload(fr);
                        JSONObject outItem = new JSONObject();
                        outItem.put("type", "function_call_output");
                        outItem.put("call_id", callId);
                        if (payload.images.isEmpty()) {
                            outItem.put("output", payload.text);
                        } else {
                            JSONArray outParts = new JSONArray();
                            if (!payload.text.isEmpty()) {
                                outParts.put(new JSONObject().put("type", "input_text").put("text", payload.text));
                            }
                            for (InlineImage img : payload.images) {
                                outParts.put(new JSONObject().put("type", "input_image").put("image_url", img.toDataUrl()));
                            }
                            outItem.put("output", outParts);
                        }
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
        req.put("input", sanitizeResponsesInput(input));

        // Tools
        JSONArray tools = geminiReq.optJSONArray("tools");
        JSONArray respTools = new JSONArray();
        if (tools != null) {
            for (int i = 0; i < tools.length(); i++) {
                JSONObject tool = tools.optJSONObject(i);
                if (tool == null) continue;
                if ("image_generation".equals(tool.optString("type", ""))) {
                    respTools.put(buildResponsesImageGenerationTool(tool));
                }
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

    private static JSONObject buildResponsesImageGenerationTool(JSONObject tool) throws Exception {
        JSONObject out = new JSONObject();
        out.put("type", "image_generation");
        String[] stringFields = new String[]{
                "model", "quality", "size", "output_format", "background",
                "moderation", "input_fidelity", "action"
        };
        for (String field : stringFields) {
            if (tool.has(field) && !tool.isNull(field)) {
                String v = tool.optString(field, "").trim();
                if (!v.isEmpty()) out.put(field, v);
            }
        }
        String[] intFields = new String[]{"output_compression", "partial_images"};
        for (String field : intFields) {
            Object raw = tool.opt(field);
            if (raw instanceof Number) {
                out.put(field, ((Number) raw).intValue());
            }
        }
        return out;
    }

    static void streamOpenAiResponsesToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        ResponsesStreamState state = new ResponsesStreamState();
        JSONObject usageMeta = null;
        String finishReason = "STOP";
        JSONObject terminalResp = null;
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        StringBuilder data = new StringBuilder();
        StringBuilder rawCapture = new StringBuilder();
        boolean sawData = false;
        boolean emittedSubstantive = false;
        String line;
        while (true) {
            line = reader.readLine();
            boolean eof = (line == null);
            JSONObject ev = null;
            if (!eof) {
                appendRawCapture(rawCapture, line);
                if (!sawData && line.trim().startsWith("{")) {
                    StringBuilder body = new StringBuilder(line);
                    while ((line = reader.readLine()) != null) {
                        body.append('\n').append(line);
                        appendRawCapture(rawCapture, line);
                    }
                    String bodyStr = body.toString();
                    JSONObject obj;
                    try {
                        obj = new JSONObject(bodyStr);
                    } catch (Exception badJson) {
                        tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                                "Unexpected OpenAI Responses response", "malformed JSON", bodyStr));
                        return;
                    }
                    try {
                        JSONObject converted = openAiResponsesToGemini(obj);
                        writeSseEvent(out, wrapResponseIfNeeded(converted, wrapV1Internal));
                        out.flush();
                    } catch (IOException err) {
                        tryWriteSseError(out, 502, err.getMessage());
                    }
                    return;
                }
                if (line.startsWith("data:")) {
                    sawData = true;
                    String chunk = line.substring(5).trim();
                    if (chunk.isEmpty()) continue;
                    if ("[DONE]".equals(chunk)) {
                        if (data.length() > 0) {
                            ev = parseJsonObjectOrNull(data.toString());
                            data.setLength(0);
                            if (ev != null) {
                                StreamStepResult r = handleOpenAiResponsesStreamEvent(ev, state, wrapV1Internal, out);
                                if (r.aborted) return;
                                if (r.emittedSubstantive) emittedSubstantive = true;
                                if (r.terminalResponse != null) terminalResp = r.terminalResponse;
                                if (r.finishReason != null) finishReason = r.finishReason;
                                if (r.usageMeta != null) usageMeta = r.usageMeta;
                            }
                        }
                        break;
                    }
                    if (data.length() > 0 && looksCompleteJsonObject(data) && chunk.startsWith("{")) {
                        ev = parseJsonObjectOrNull(data.toString());
                        data.setLength(0);
                        data.append(chunk);
                    } else {
                        if (data.length() > 0) data.append('\n');
                        data.append(chunk);
                        continue;
                    }
                } else if (line.isEmpty()) {
                    if (data.length() == 0) continue;
                    ev = parseJsonObjectOrNull(data.toString());
                    data.setLength(0);
                } else {
                    continue;
                }
            } else {
                if (data.length() == 0) break;
                ev = parseJsonObjectOrNull(data.toString());
                data.setLength(0);
            }
            if (ev != null) {
                StreamStepResult r = handleOpenAiResponsesStreamEvent(ev, state, wrapV1Internal, out);
                if (r.aborted) return;
                if (r.emittedSubstantive) emittedSubstantive = true;
                if (r.terminalResponse != null) {
                    terminalResp = r.terminalResponse;
                    if (r.finishReason != null) finishReason = r.finishReason;
                    if (r.usageMeta != null) usageMeta = r.usageMeta;
                    break;
                }
                if (r.finishReason != null) finishReason = r.finishReason;
                if (r.usageMeta != null) usageMeta = r.usageMeta;
            }
            if (eof) break;
        }
        JSONArray remainingParts = state.collectFinalParts(terminalResp, true);
        if (!emittedSubstantive && !hasSubstantiveGeminiParts(remainingParts)) {
            tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                    "Unexpected OpenAI Responses stream", "no text, tool calls, or images", rawCapture.toString()));
            return;
        }
        writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(remainingParts, finishReason, usageMeta), wrapV1Internal));
        out.flush();
    }

    private static final class StreamStepResult {
        boolean aborted;
        boolean emittedSubstantive;
        JSONObject terminalResponse;
        String finishReason;
        JSONObject usageMeta;
    }

    private static StreamStepResult handleOpenAiResponsesStreamEvent(
            JSONObject ev, ResponsesStreamState state, boolean wrapV1Internal, OutputStream out) throws Exception {
        StreamStepResult step = new StreamStepResult();
        String type = ev.optString("type", "");
        int outputIndex = ev.has("output_index") ? ev.optInt("output_index", -1) : -1;
        int textIndex = outputIndex >= 0 ? outputIndex : 0;
        if ("error".equals(type) || "response.failed".equals(type)) {
            String errMsg = extractResponsesErrorMessage(ev, ev.toString());
            Log.w(TAG, "OpenAI Responses stream error event (" + type + "): " + errMsg);
            tryWriteSseError(out, 502, "Upstream Responses stream error: " + errMsg);
            step.aborted = true;
            return step;
        } else if ("response.output_text.delta".equals(type)) {
            String delta = ev.optString("delta", "");
            if (!delta.isEmpty()) {
                state.recordTextDelta(textIndex, ev.optString("item_id", ""), delta, false);
                if (!delta.trim().isEmpty()) step.emittedSubstantive = true;
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("text", delta));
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
        } else if ("response.refusal.delta".equals(type)) {
            String delta = ev.optString("delta", "");
            if (!delta.isEmpty()) {
                state.recordRefusalDelta(textIndex, ev.optString("item_id", ""), delta, false);
                if (!delta.trim().isEmpty()) step.emittedSubstantive = true;
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("text", delta));
                writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
            }
        } else if ("response.image_generation_call.partial_image".equals(type)
                || "response.image_generation_call.in_progress".equals(type)
                || "response.image_generation_call.generating".equals(type)) {
            // Ignore partial image previews; final image arrives on output_item.done / response.completed.
        } else if ("response.output_item.added".equals(type)) {
            state.recordItemAdded(outputIndex, ev.optJSONObject("item"));
        } else if ("response.function_call_arguments.delta".equals(type)) {
            state.recordFunctionArgDelta(outputIndex, ev.optString("item_id", ""), ev.optString("delta", ""));
        } else if ("response.function_call_arguments.done".equals(type)) {
            state.recordFunctionArgDone(outputIndex, ev.optString("item_id", ""), ev.optString("arguments", ""));
        } else if ("response.output_item.done".equals(type)) {
            JSONObject item = state.hydrateItem(outputIndex, ev.optJSONObject("item"));
            if (item != null && !state.isItemEmitted(item, outputIndex)) {
                boolean includeText = !state.wasTextStreamed(item, outputIndex);
                boolean includeRefusal = !state.wasRefusalStreamed(item, outputIndex);
                JSONArray parts = new JSONArray();
                appendResponsesItemParts(item, parts, includeText, includeRefusal);
                state.markItemEmitted(item, outputIndex);
                if (parts.length() > 0) {
                    if (hasSubstantiveGeminiParts(parts)) step.emittedSubstantive = true;
                    writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(parts, null, null), wrapV1Internal));
                }
            }
        } else if ("response.completed".equals(type) || "response.incomplete".equals(type)) {
            JSONObject resp = ev.optJSONObject("response");
            if (resp != null) {
                step.terminalResponse = resp;
                step.finishReason = mapResponsesFinishReason(resp);
                if (resp.has("usage")) {
                    step.usageMeta = mapOpenAiUsage(resp.optJSONObject("usage"));
                }
            }
        }
        return step;
    }

    static JSONObject openAiResponsesToGemini(JSONObject resp) throws Exception {
        if (resp != null && resp.has("error") && !resp.isNull("error")) {
            throw new UpstreamFormatException(formatUnexpectedUpstreamError(
                    "Upstream OpenAI Responses error", extractResponsesErrorMessage(resp, ""), resp.toString()));
        }
        JSONArray parts = new JSONArray();
        JSONArray output = resp != null ? resp.optJSONArray("output") : null;
        if (output != null) {
            for (int i = 0; i < output.length(); i++) {
                appendResponsesItemParts(output.optJSONObject(i), parts, true, true);
            }
        } else if (resp != null && resp.has("output_text")) {
            JSONObject p = new JSONObject();
            p.put("text", resp.optString("output_text", ""));
            parts.put(p);
        }
        if (!hasSubstantiveGeminiParts(parts)) {
            throw new UpstreamFormatException(formatUnexpectedUpstreamError(
                    "Unexpected OpenAI Responses payload", "no text, tool calls, or images",
                    resp != null ? resp.toString() : ""));
        }
        return buildGeminiChunk(parts, mapResponsesFinishReason(resp),
                resp != null ? mapOpenAiUsage(resp.optJSONObject("usage")) : null);
    }

    private static void appendResponsesItemParts(JSONObject item, JSONArray parts,
                                                 boolean includeMessageText, boolean includeRefusal) throws Exception {
        if (item == null) return;
        String type = item.optString("type", "");
        if ("message".equals(type)) {
            JSONArray content = item.optJSONArray("content");
            if (content != null) {
                for (int j = 0; j < content.length(); j++) {
                    JSONObject c = content.optJSONObject(j);
                    if (c == null) continue;
                    String ctype = c.optString("type", "");
                    if ("refusal".equals(ctype) || (!c.has("text") && c.has("refusal"))) {
                        if (includeRefusal) {
                            String refusal = c.optString("refusal", "");
                            if (!refusal.isEmpty()) {
                                parts.put(new JSONObject().put("text", refusal));
                            }
                        }
                    } else if ("output_image".equals(ctype) || "image".equals(ctype) || "image_url".equals(ctype)) {
                        InlineImage img = extractResponsesOutputImage(c);
                        if (img != null) {
                            parts.put(makeGeminiInlineDataPart(img.mimeType, img.base64Data));
                        }
                    } else if (c.has("text")) {
                        if (includeMessageText) {
                            String t = c.optString("text", "");
                            if (!t.isEmpty()) {
                                parts.put(new JSONObject().put("text", t));
                            }
                        }
                    }
                }
            }
        } else if ("image_generation_call".equals(type)) {
            String status = item.optString("status", "").trim().toLowerCase(Locale.US);
            if ("in_progress".equals(status) || "generating".equals(status) || "failed".equals(status)) {
                return;
            }
            InlineImage img = extractImageGenerationCallResult(item);
            if (img != null) {
                parts.put(makeGeminiInlineDataPart(img.mimeType, img.base64Data));
            }
        } else if ("function_call".equals(type)) {
            parts.put(makeGeminiFunctionCallPart(
                    item.optString("name", "tool"),
                    item.optString("arguments", "{}"),
                    item.optString("call_id", "")));
        } else if ("refusal".equals(type)) {
            if (includeRefusal) {
                String refusal = item.optString("refusal", "");
                if (!refusal.isEmpty()) {
                    parts.put(new JSONObject().put("text", refusal));
                }
            }
        }
        // Hosted server-side tool items (web_search_call, file_search_call, code_interpreter_call,
        // computer_call, mcp_call, mcp_list_tools, reasoning, etc.) are intentionally not mapped to functionCall.
    }

    private static InlineImage extractImageGenerationCallResult(JSONObject item) {
        if (item == null) return null;
        String rawResult = item.optString("result", "").trim();
        if (rawResult.isEmpty()) return null;
        if (rawResult.regionMatches(true, 0, "data:", 0, 5)) {
            return parseSupportedImageDataUri(rawResult);
        }
        String cleaned = cleanBase64(rawResult);
        if (cleaned == null) return null;
        String mime = mapImageOutputFormatToMime(item.optString("output_format", item.optString("format", "png")));
        return new InlineImage(mime, cleaned);
    }

    private static InlineImage extractResponsesOutputImage(JSONObject block) {
        if (block == null) return null;
        Object imgUrlObj = block.opt("image_url");
        if (imgUrlObj instanceof String) {
            InlineImage img = parseSupportedImageDataUri((String) imgUrlObj);
            if (img != null) return img;
        } else if (imgUrlObj instanceof JSONObject) {
            InlineImage img = parseSupportedImageDataUri(((JSONObject) imgUrlObj).optString("url", ""));
            if (img != null) return img;
        }
        String raw = block.optString("result", block.optString("b64_json", block.optString("data", ""))).trim();
        if (raw.isEmpty()) return null;
        if (raw.regionMatches(true, 0, "data:", 0, 5)) {
            return parseSupportedImageDataUri(raw);
        }
        String cleaned = cleanBase64(raw);
        if (cleaned == null) return null;
        String mimeHint = block.optString("mime_type",
                block.optString("mimeType", block.optString("output_format", "png")));
        return new InlineImage(mapImageOutputFormatToMime(mimeHint), cleaned);
    }

    private static String mapImageOutputFormatToMime(String outputFormat) {
        if (outputFormat == null) return "image/png";
        String fmt = outputFormat.trim().toLowerCase(Locale.US);
        if (fmt.isEmpty() || "png".equals(fmt)) return "image/png";
        if ("jpeg".equals(fmt) || "jpg".equals(fmt)) return "image/jpeg";
        if ("webp".equals(fmt)) return "image/webp";
        if ("gif".equals(fmt)) return "image/gif";
        if (fmt.startsWith("image/")) {
            return isSupportedImageMime(fmt) ? ("image/jpg".equals(fmt) ? "image/jpeg" : fmt) : "image/png";
        }
        return "image/png";
    }

    private static JSONObject makeGeminiInlineDataPart(String mimeType, String base64Data) throws Exception {
        JSONObject inline = new JSONObject();
        inline.put("mimeType", mimeType);
        inline.put("data", base64Data);
        JSONObject part = new JSONObject();
        part.put("inlineData", inline);
        return part;
    }

    private static boolean looksCompleteJsonObject(CharSequence buf) {
        int start = 0;
        int end = buf.length() - 1;
        while (start <= end && Character.isWhitespace(buf.charAt(start))) start++;
        while (end >= start && Character.isWhitespace(buf.charAt(end))) end--;
        return start < end && buf.charAt(start) == '{' && buf.charAt(end) == '}';
    }

    private static JSONObject parseJsonObjectOrNull(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "[DONE]".equals(trimmed)) return null;
        try {
            return new JSONObject(trimmed);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static final class IndexedResponsesItem {
        final int outputIndex;
        final JSONObject item;
        IndexedResponsesItem(int outputIndex, JSONObject item) {
            this.outputIndex = outputIndex;
            this.item = item;
        }
    }

    private static final class ResponsesStreamState {
        final List<IndexedResponsesItem> doneItems = new ArrayList<>();
        final Map<String, JSONObject> pendingFnByKey = new LinkedHashMap<>();
        final Map<Integer, String> pendingFnKeyByIndex = new HashMap<>();
        final Map<String, StringBuilder> fnArgDeltas = new HashMap<>();
        final Map<String, String> fnArgDone = new HashMap<>();
        final Map<Integer, StringBuilder> textByIndex = new java.util.TreeMap<>();
        final Set<Integer> streamedTextIndices = new HashSet<>();
        final Set<String> streamedTextItemIds = new HashSet<>();
        final Map<Integer, StringBuilder> refusalByIndex = new java.util.TreeMap<>();
        final Set<Integer> streamedRefusalIndices = new HashSet<>();
        final Set<String> streamedRefusalItemIds = new HashSet<>();
        final Set<String> emittedKeys = new HashSet<>();

        void recordTextDelta(int outputIndex, String itemId, String delta, boolean bufferText) {
            streamedTextIndices.add(outputIndex);
            if (itemId != null && !itemId.isEmpty()) streamedTextItemIds.add(itemId);
            if (bufferText) {
                textByIndex.computeIfAbsent(outputIndex, k -> new StringBuilder()).append(delta);
            }
        }

        void recordRefusalDelta(int outputIndex, String itemId, String delta, boolean bufferRefusal) {
            streamedRefusalIndices.add(outputIndex);
            if (itemId != null && !itemId.isEmpty()) streamedRefusalItemIds.add(itemId);
            if (bufferRefusal) {
                refusalByIndex.computeIfAbsent(outputIndex, k -> new StringBuilder()).append(delta);
            }
        }

        private String fnKey(int outputIndex, String itemId) {
            if (itemId != null && !itemId.isEmpty()) return "id:" + itemId;
            if (outputIndex >= 0) {
                String existing = pendingFnKeyByIndex.get(outputIndex);
                if (existing != null) return existing;
                return "idx:" + outputIndex;
            }
            return "idx:0";
        }

        void recordItemAdded(int outputIndex, JSONObject item) {
            if (item == null || !"function_call".equals(item.optString("type", ""))) return;
            String itemId = item.optString("id", "").trim();
            String key = fnKey(outputIndex, itemId);
            pendingFnByKey.put(key, item);
            if (outputIndex >= 0) pendingFnKeyByIndex.put(outputIndex, key);
        }

        void recordFunctionArgDelta(int outputIndex, String itemId, String delta) {
            if (delta == null || delta.isEmpty()) return;
            String key = fnKey(outputIndex, itemId);
            fnArgDeltas.computeIfAbsent(key, k -> new StringBuilder()).append(delta);
            if (outputIndex >= 0 && !pendingFnKeyByIndex.containsKey(outputIndex)) {
                pendingFnKeyByIndex.put(outputIndex, key);
            }
        }

        void recordFunctionArgDone(int outputIndex, String itemId, String arguments) {
            if (arguments == null) return;
            String key = fnKey(outputIndex, itemId);
            fnArgDone.put(key, arguments);
            if (outputIndex >= 0 && !pendingFnKeyByIndex.containsKey(outputIndex)) {
                pendingFnKeyByIndex.put(outputIndex, key);
            }
        }

        JSONObject hydrateItem(int outputIndex, JSONObject item) throws Exception {
            if (item == null) return null;
            if (!"function_call".equals(item.optString("type", ""))) return item;
            String existingArgs = item.optString("arguments", "");
            if (!existingArgs.trim().isEmpty()) return item;
            String itemId = item.optString("id", "").trim();
            String args = lookupAccumulatedArgs(outputIndex, itemId);
            if (args == null || args.isEmpty()) return item;
            JSONObject copy = new JSONObject(item.toString());
            copy.put("arguments", args);
            return copy;
        }

        private String lookupAccumulatedArgs(int outputIndex, String itemId) {
            String keyById = (itemId != null && !itemId.isEmpty()) ? ("id:" + itemId) : null;
            if (keyById != null) {
                if (fnArgDone.containsKey(keyById)) return fnArgDone.get(keyById);
                StringBuilder sb = fnArgDeltas.get(keyById);
                if (sb != null && sb.length() > 0) return sb.toString();
            }
            if (outputIndex >= 0) {
                String mapped = pendingFnKeyByIndex.get(outputIndex);
                if (mapped != null) {
                    if (fnArgDone.containsKey(mapped)) return fnArgDone.get(mapped);
                    StringBuilder sb = fnArgDeltas.get(mapped);
                    if (sb != null && sb.length() > 0) return sb.toString();
                }
                String idxKey = "idx:" + outputIndex;
                if (fnArgDone.containsKey(idxKey)) return fnArgDone.get(idxKey);
                StringBuilder sb = fnArgDeltas.get(idxKey);
                if (sb != null && sb.length() > 0) return sb.toString();
            }
            return null;
        }

        void recordDoneItem(int outputIndex, JSONObject item) {
            if (item == null) return;
            List<String> keys = dedupKeysFor(item, outputIndex);
            for (int i = 0; i < doneItems.size(); i++) {
                IndexedResponsesItem prev = doneItems.get(i);
                List<String> prevKeys = dedupKeysFor(prev.item, prev.outputIndex);
                for (String k : keys) {
                    if (prevKeys.contains(k)) {
                        doneItems.set(i, new IndexedResponsesItem(outputIndex >= 0 ? outputIndex : prev.outputIndex, item));
                        return;
                    }
                }
            }
            doneItems.add(new IndexedResponsesItem(outputIndex, item));
        }

        private static List<String> dedupKeysFor(JSONObject item, int outputIndex) {
            List<String> keys = new ArrayList<>();
            if (item == null) return keys;
            String type = item.optString("type", "");
            String id = item.optString("id", "").trim();
            if (!id.isEmpty()) keys.add("id:" + id);
            if ("function_call".equals(type)) {
                String callId = item.optString("call_id", "").trim();
                if (!callId.isEmpty()) keys.add("call:" + callId);
            }
            if (keys.isEmpty() && outputIndex >= 0) {
                keys.add("idx:" + outputIndex + ":" + type);
            }
            return keys;
        }

        boolean isItemEmitted(JSONObject item, int outputIndex) {
            for (String k : dedupKeysFor(item, outputIndex)) {
                if (emittedKeys.contains(k)) return true;
            }
            return false;
        }

        void markItemEmitted(JSONObject item, int outputIndex) {
            emittedKeys.addAll(dedupKeysFor(item, outputIndex));
        }

        boolean wasTextStreamed(JSONObject item, int outputIndex) {
            if (item == null || !"message".equals(item.optString("type", ""))) return false;
            String id = item.optString("id", "").trim();
            if (!id.isEmpty() && streamedTextItemIds.contains(id)) return true;
            if (outputIndex >= 0 && streamedTextIndices.contains(outputIndex)) return true;
            return outputIndex < 0 && !streamedTextIndices.isEmpty() && streamedTextItemIds.isEmpty();
        }

        boolean wasRefusalStreamed(JSONObject item, int outputIndex) {
            if (item == null) return false;
            String id = item.optString("id", "").trim();
            if (!id.isEmpty() && streamedRefusalItemIds.contains(id)) return true;
            if (outputIndex >= 0 && streamedRefusalIndices.contains(outputIndex)) return true;
            return outputIndex < 0 && !streamedRefusalIndices.isEmpty() && streamedRefusalItemIds.isEmpty();
        }

        JSONArray collectFinalParts(JSONObject terminalResp, boolean streamedToClient) throws Exception {
            JSONArray parts = new JSONArray();
            Set<Integer> coveredMessageIndices = new HashSet<>();
            JSONArray fullOutput = terminalResp != null ? terminalResp.optJSONArray("output") : null;
            if (fullOutput != null) {
                for (int i = 0; i < fullOutput.length(); i++) {
                    JSONObject rawItem = fullOutput.optJSONObject(i);
                    JSONObject item = hydrateItem(i, rawItem);
                    if (item == null) continue;
                    if ("message".equals(item.optString("type", ""))) {
                        coveredMessageIndices.add(i);
                    }
                    if (isItemEmitted(item, i)) continue;
                    boolean includeText = !streamedToClient || !wasTextStreamed(item, i);
                    boolean includeRefusal = !streamedToClient || !wasRefusalStreamed(item, i);
                    appendResponsesItemParts(item, parts, includeText, includeRefusal);
                    markItemEmitted(item, i);
                }
            }
            for (IndexedResponsesItem done : doneItems) {
                JSONObject item = hydrateItem(done.outputIndex, done.item);
                if (item == null) continue;
                if ("message".equals(item.optString("type", "")) && done.outputIndex >= 0) {
                    coveredMessageIndices.add(done.outputIndex);
                }
                if (isItemEmitted(item, done.outputIndex)) continue;
                boolean includeText = !streamedToClient || !wasTextStreamed(item, done.outputIndex);
                boolean includeRefusal = !streamedToClient || !wasRefusalStreamed(item, done.outputIndex);
                appendResponsesItemParts(item, parts, includeText, includeRefusal);
                markItemEmitted(item, done.outputIndex);
            }
            for (Map.Entry<String, JSONObject> entry : pendingFnByKey.entrySet()) {
                int idx = -1;
                for (Map.Entry<Integer, String> idxEntry : pendingFnKeyByIndex.entrySet()) {
                    if (entry.getKey().equals(idxEntry.getValue())) {
                        idx = idxEntry.getKey();
                        break;
                    }
                }
                JSONObject item = hydrateItem(idx, entry.getValue());
                if (item == null || isItemEmitted(item, idx)) continue;
                appendResponsesItemParts(item, parts, false, false);
                markItemEmitted(item, idx);
            }
            if (!streamedToClient) {
                for (Map.Entry<Integer, StringBuilder> entry : textByIndex.entrySet()) {
                    if (!coveredMessageIndices.contains(entry.getKey()) && entry.getValue().length() > 0) {
                        parts.put(new JSONObject().put("text", entry.getValue().toString()));
                    }
                }
                for (Map.Entry<Integer, StringBuilder> entry : refusalByIndex.entrySet()) {
                    if (!coveredMessageIndices.contains(entry.getKey()) && entry.getValue().length() > 0) {
                        parts.put(new JSONObject().put("text", entry.getValue().toString()));
                    }
                }
            }
            if (parts.length() == 0 && !streamedToClient && terminalResp != null
                    && (fullOutput == null || fullOutput.length() == 0)
                    && terminalResp.has("output_text")) {
                String ot = terminalResp.optString("output_text", "");
                if (!ot.isEmpty()) {
                    parts.put(new JSONObject().put("text", ot));
                }
            }
            return parts;
        }
    }

    // -------------------------------------------------------------------------
    // 3b. OpenAI Images API (/v1/images/generations & /v1/images/edits)
    // -------------------------------------------------------------------------

    static boolean isDedicatedOpenAiImageModel(String model) {
        if (model == null) return false;
        String m = model.trim().toLowerCase(Locale.US);
        if (m.isEmpty()) return false;
        int slash = m.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < m.length()) {
            m = m.substring(slash + 1);
        }
        if (m.startsWith("gpt-image") || m.startsWith("chatgpt-image")
                || m.startsWith("dall-e") || m.startsWith("dalle")
                || m.equals("flux") || m.startsWith("flux-") || m.startsWith("flux.") || m.startsWith("flux_")
                || m.startsWith("imagen-") || m.startsWith("imagen_")
                || m.startsWith("seedream") || m.startsWith("cogview") || m.startsWith("kolors")
                || m.startsWith("recraft") || m.startsWith("ideogram") || m.startsWith("qwen-image")
                || m.startsWith("wanx") || m.startsWith("sdxl") || m.startsWith("stable-diffusion")
                || m.startsWith("midjourney") || m.startsWith("mj-") || m.startsWith("mj_")
                || m.startsWith("grok-2-image") || m.startsWith("grok-imagine")) {
            return true;
        }
        return false;
    }

    static boolean isImageEndpointRequiredError(int httpCode, String errBody) {
        if (httpCode != 400 && httpCode != 404 && httpCode != 405) return false;
        if (errBody == null || errBody.isEmpty()) return false;
        String lower = errBody.toLowerCase(Locale.US);
        return lower.contains("marketplace_per_request_unsupported_endpoint")
                || lower.contains("/images/generations")
                || lower.contains("/images/edits")
                || lower.contains("only supported in v1/images")
                || lower.contains("use the images api")
                || errBody.contains("生图模型只能通过图片接口");
    }

    static boolean isResponsesEndpointRequiredError(int httpCode, String errBody) {
        if (httpCode != 400 && httpCode != 404 && httpCode != 405) return false;
        if (errBody == null || errBody.isEmpty()) return false;
        String lower = errBody.toLowerCase(Locale.US);
        return lower.contains("only supported in v1/responses")
                || lower.contains("use the responses api")
                || lower.contains("use /v1/responses")
                || (lower.contains("not a chat model") && lower.contains("responses"));
    }

    static List<String> stripOpenAiChatCompatFields(JSONObject payload) {
        List<String> stripped = new ArrayList<>();
        if (payload == null) return stripped;
        for (String key : new String[]{"reasoning_effort", "max_completion_tokens", "max_tokens",
                "stream_options", "prompt_cache_key"}) {
            if (payload.has(key)) {
                payload.remove(key);
                stripped.add(key);
            }
        }
        if (payload.has("tool_choice")) {
            Object tc = payload.opt("tool_choice");
            if (!"auto".equals(tc) && !"none".equals(tc)) {
                payload.remove("tool_choice");
                stripped.add("tool_choice");
            }
        }
        return stripped;
    }

    static List<String> stripOpenAiResponsesCompatFields(JSONObject payload) {
        List<String> stripped = new ArrayList<>();
        if (payload == null) return stripped;
        for (String key : new String[]{"reasoning", "max_output_tokens", "prompt_cache_key"}) {
            if (payload.has(key)) {
                payload.remove(key);
                stripped.add(key);
            }
        }
        if (payload.has("tool_choice")) {
            Object tc = payload.opt("tool_choice");
            if (!"auto".equals(tc) && !"none".equals(tc)) {
                payload.remove("tool_choice");
                stripped.add("tool_choice");
            }
        }
        return stripped;
    }

    private static String normalizeToolCallId(String rawId, Map<String, String> aliasMap,
                                              String prefix, int turnIndex, int partIndex,
                                              String name, String canonicalArgs) {
        if (rawId == null || rawId.isEmpty()) {
            return deterministicCallId(prefix, turnIndex, partIndex, name, canonicalArgs);
        }
        if (rawId.length() <= 40) {
            return rawId;
        }
        String existing = aliasMap.get(rawId);
        if (existing != null) {
            return existing;
        }
        String shortened = deterministicCallId(prefix, 0, 0, "id", rawId);
        aliasMap.put(rawId, shortened);
        return shortened;
    }

    /**
     * Repairs OpenAI Chat Completions message invariants that cause HTTP 400 in long
     * tool-calling sessions (e.g. step 200+): keeps all tool results immediately
     * contiguous after their assistant tool_calls, synthesizes placeholders for
     * cancelled/unanswered tool calls, converts orphaned tool results after context
     * compaction into user context notes, and drops empty non-tool assistant turns.
     */
    static JSONArray sanitizeOpenAiChatMessages(JSONArray rawMessages) throws Exception {
        JSONArray out = new JSONArray();
        if (rawMessages == null || rawMessages.length() == 0) return out;
        java.util.LinkedHashSet<String> pendingToolIds = new java.util.LinkedHashSet<>();
        List<JSONObject> deferred = new ArrayList<>();

        for (int i = 0; i < rawMessages.length(); i++) {
            JSONObject msg = rawMessages.optJSONObject(i);
            if (msg == null) continue;
            String role = msg.optString("role", "");

            if ("tool".equals(role)) {
                String callId = msg.optString("tool_call_id", "").trim();
                if (!callId.isEmpty() && pendingToolIds.remove(callId)) {
                    out.put(msg);
                    if (pendingToolIds.isEmpty() && !deferred.isEmpty()) {
                        for (JSONObject d : deferred) out.put(d);
                        deferred.clear();
                    }
                } else {
                    String content = msg.optString("content", "");
                    JSONObject note = new JSONObject();
                    note.put("role", "user");
                    note.put("content", "[previous tool output]: " + (content.isEmpty() ? "(empty)" : content));
                    if (!pendingToolIds.isEmpty()) {
                        deferred.add(note);
                    } else {
                        out.put(note);
                    }
                }
                continue;
            }

            if (!pendingToolIds.isEmpty()) {
                if ("user".equals(role) && hasUpcomingMatchingToolResult(rawMessages, i + 1, pendingToolIds)) {
                    deferred.add(msg);
                    continue;
                }
                flushMissingChatToolResults(out, pendingToolIds);
                for (JSONObject d : deferred) out.put(d);
                deferred.clear();
            }

            if ("assistant".equals(role)) {
                JSONArray tcs = msg.optJSONArray("tool_calls");
                boolean hasTools = tcs != null && tcs.length() > 0;
                Object c = msg.opt("content");
                boolean hasContent = (c instanceof String && !((String) c).isEmpty())
                        || (c instanceof JSONArray && ((JSONArray) c).length() > 0);
                if (!hasTools && !hasContent && rawMessages.length() > 1) {
                    continue;
                }
                if (hasTools) {
                    for (int t = 0; t < tcs.length(); t++) {
                        JSONObject tc = tcs.optJSONObject(t);
                        String id = tc != null ? tc.optString("id", "").trim() : "";
                        if (!id.isEmpty()) pendingToolIds.add(id);
                    }
                }
            }
            out.put(msg);
        }

        if (!pendingToolIds.isEmpty()) {
            flushMissingChatToolResults(out, pendingToolIds);
        }
        for (JSONObject d : deferred) out.put(d);
        return out;
    }

    private static boolean hasUpcomingMatchingToolResult(JSONArray msgs, int startIdx, Set<String> pendingToolIds) {
        for (int j = startIdx; j < msgs.length(); j++) {
            JSONObject next = msgs.optJSONObject(j);
            if (next == null) continue;
            String r = next.optString("role", "");
            if ("assistant".equals(r) || "system".equals(r)) return false;
            if ("tool".equals(r) && pendingToolIds.contains(next.optString("tool_call_id", "").trim())) {
                return true;
            }
        }
        return false;
    }

    private static void flushMissingChatToolResults(JSONArray out, Set<String> pendingToolIds) throws Exception {
        for (String missingId : pendingToolIds) {
            JSONObject stub = new JSONObject();
            stub.put("role", "tool");
            stub.put("tool_call_id", missingId);
            stub.put("content", "[no tool output]");
            out.put(stub);
        }
        pendingToolIds.clear();
    }

    static JSONArray sanitizeResponsesInput(JSONArray rawInput) throws Exception {
        JSONArray out = new JSONArray();
        if (rawInput == null || rawInput.length() == 0) return out;
        java.util.LinkedHashSet<String> pendingCallIds = new java.util.LinkedHashSet<>();
        for (int i = 0; i < rawInput.length(); i++) {
            JSONObject item = rawInput.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type", "");
            if ("function_call".equals(type)) {
                String callId = item.optString("call_id", "").trim();
                if (!callId.isEmpty()) pendingCallIds.add(callId);
                out.put(item);
                continue;
            }
            if ("function_call_output".equals(type)) {
                String callId = item.optString("call_id", "").trim();
                if (!callId.isEmpty() && pendingCallIds.remove(callId)) {
                    out.put(item);
                } else {
                    Object rawOut = item.opt("output");
                    String text = rawOut instanceof String ? (String) rawOut : String.valueOf(rawOut);
                    JSONObject note = new JSONObject();
                    note.put("role", "user");
                    note.put("content", "[previous tool output]: " + (text.isEmpty() ? "(empty)" : text));
                    out.put(note);
                }
                continue;
            }
            String role = item.optString("role", "");
            if (!pendingCallIds.isEmpty() && "assistant".equals(role)) {
                flushMissingResponsesOutputs(out, pendingCallIds);
            }
            out.put(item);
        }
        if (!pendingCallIds.isEmpty()) {
            flushMissingResponsesOutputs(out, pendingCallIds);
        }
        return out;
    }

    private static void flushMissingResponsesOutputs(JSONArray out, Set<String> pendingCallIds) throws Exception {
        for (String missingId : pendingCallIds) {
            JSONObject stub = new JSONObject();
            stub.put("type", "function_call_output");
            stub.put("call_id", missingId);
            stub.put("output", "[no tool output]");
            out.put(stub);
        }
        pendingCallIds.clear();
    }

    static boolean isOfficialOpenAiBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) return false;
        try {
            URL url = new URL(CustomApiPrefs.normalizeBaseUrl(baseUrl));
            return "api.openai.com".equalsIgnoreCase(url.getHost());
        } catch (Exception ignored) {
            return false;
        }
    }

    static String computeOpenAiPromptCacheKey(String model, String systemText, JSONObject geminiReq) {
        StringBuilder seed = new StringBuilder();
        seed.append(model != null ? model : "").append('\0');
        seed.append(systemText != null ? systemText : "").append('\0');
        JSONArray contents = geminiReq != null ? geminiReq.optJSONArray("contents") : null;
        if (contents != null) {
            for (int i = 0; i < contents.length(); i++) {
                JSONObject item = contents.optJSONObject(i);
                if (item == null) continue;
                String role = item.optString("role", "user");
                if ("model".equals(role) || "assistant".equals(role)) continue;
                JSONArray parts = item.optJSONArray("parts");
                if (parts == null) continue;
                StringBuilder firstUser = new StringBuilder();
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null || part.optBoolean("thought", false)) continue;
                    String t = part.optString("text", "");
                    if (!t.isEmpty()) firstUser.append(t);
                }
                if (firstUser.length() > 0) {
                    String clean = extractCleanImagePrompt(firstUser.toString());
                    seed.append(clean.length() > 512 ? clean.substring(0, 512) : clean);
                    break;
                }
            }
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(seed.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("agy-");
            for (int i = 0; i < 16 && i < digest.length; i++) {
                hex.append(String.format(Locale.US, "%02x", digest[i] & 0xff));
            }
            return hex.toString();
        } catch (Exception e) {
            return "agy-" + Integer.toHexString(seed.toString().hashCode());
        }
    }

    private static final class OpenAiImageRequestInput {
        final String prompt;
        final List<InlineImage> images;
        OpenAiImageRequestInput(String prompt, List<InlineImage> images) {
            this.prompt = prompt;
            this.images = images;
        }
    }

    static String extractCleanImagePrompt(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        int reqStart = s.lastIndexOf("<USER_REQUEST>");
        int reqEnd = reqStart >= 0 ? s.indexOf("</USER_REQUEST>", reqStart + "<USER_REQUEST>".length()) : -1;
        if (reqStart >= 0 && reqEnd > reqStart) {
            s = s.substring(reqStart + "<USER_REQUEST>".length(), reqEnd).trim();
        }
        int metaStart = s.indexOf("<ADDITIONAL_METADATA>");
        if (metaStart >= 0) {
            int metaEnd = s.indexOf("</ADDITIONAL_METADATA>", metaStart);
            if (metaEnd >= 0) {
                s = (s.substring(0, metaStart) + s.substring(metaEnd + "</ADDITIONAL_METADATA>".length())).trim();
            } else {
                s = s.substring(0, metaStart).trim();
            }
        }
        return s.trim();
    }

    private static OpenAiImageRequestInput extractOpenAiImageRequestInput(JSONObject geminiReq) {
        String prompt = "";
        List<InlineImage> images = new ArrayList<>();
        JSONArray contents = geminiReq != null ? geminiReq.optJSONArray("contents") : null;
        if (contents != null) {
            for (int i = contents.length() - 1; i >= 0; i--) {
                JSONObject item = contents.optJSONObject(i);
                if (item == null) continue;
                String role = item.optString("role", "user");
                if ("model".equals(role) || "assistant".equals(role)) continue;
                JSONArray parts = item.optJSONArray("parts");
                if (parts == null) continue;
                StringBuilder turnText = new StringBuilder();
                List<InlineImage> turnImages = new ArrayList<>();
                for (int p = 0; p < parts.length(); p++) {
                    JSONObject part = parts.optJSONObject(p);
                    if (part == null || part.optBoolean("thought", false)) continue;
                    if (part.has("functionResponse") || part.has("function_response")) continue;
                    String t = part.optString("text", "");
                    if (!t.isEmpty()) {
                        appendTextLine(turnText, t);
                    }
                    JSONObject inline = part.optJSONObject("inlineData");
                    if (inline == null) inline = part.optJSONObject("inline_data");
                    if (inline != null) {
                        StringBuilder unused = new StringBuilder();
                        collectInlineMediaPart(inline, unused, turnImages);
                    }
                    JSONObject fileData = part.optJSONObject("fileData");
                    if (fileData == null) fileData = part.optJSONObject("file_data");
                    if (fileData != null) {
                        StringBuilder unused = new StringBuilder();
                        collectFileDataMediaPart(fileData, unused, turnImages);
                    }
                }
                String clean = extractCleanImagePrompt(turnText.toString());
                if (!clean.isEmpty() || !turnImages.isEmpty()) {
                    prompt = clean;
                    images = turnImages;
                    break;
                }
            }
        }
        if (prompt.isEmpty() && !images.isEmpty()) {
            prompt = "Edit this image";
        }
        return new OpenAiImageRequestInput(prompt, images);
    }

    static JSONObject buildOpenAiImageGenerationRequest(JSONObject geminiReq, String model) throws Exception {
        OpenAiImageRequestInput input = extractOpenAiImageRequestInput(geminiReq);
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("prompt", input.prompt);
        req.put("n", 1);
        return req;
    }

    private static String imageExtensionForMime(String mime) {
        if (mime == null) return "png";
        String m = mime.trim().toLowerCase(Locale.US);
        if (m.contains("jpeg") || m.contains("jpg")) return "jpg";
        if (m.contains("webp")) return "webp";
        if (m.contains("gif")) return "gif";
        return "png";
    }

    static byte[] buildOpenAiImageEditMultipartBody(String boundary, String model, String prompt,
                                                    List<InlineImage> images) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeMultipartField(body, boundary, "model", model);
        writeMultipartField(body, boundary, "prompt", prompt);
        writeMultipartField(body, boundary, "n", "1");
        String fieldName = images.size() > 1 ? "image[]" : "image";
        for (int i = 0; i < images.size(); i++) {
            InlineImage img = images.get(i);
            byte[] rawBytes = Base64.decode(img.base64Data, Base64.DEFAULT);
            String ext = imageExtensionForMime(img.mimeType);
            StringBuilder partHeader = new StringBuilder();
            partHeader.append("--").append(boundary).append("\r\n");
            partHeader.append("Content-Disposition: form-data; name=\"").append(fieldName)
                    .append("\"; filename=\"image_").append(i).append('.').append(ext).append("\"\r\n");
            partHeader.append("Content-Type: ").append(img.mimeType).append("\r\n\r\n");
            body.write(partHeader.toString().getBytes(StandardCharsets.UTF_8));
            body.write(rawBytes);
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    private static void writeMultipartField(ByteArrayOutputStream body, String boundary,
                                            String name, String value) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Disposition: form-data; name=\"").append(name).append("\"\r\n\r\n");
        sb.append(value != null ? value : "").append("\r\n");
        body.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static File saveGeneratedImageFile(File outputDir, String mimeType, String base64Data, int index) {
        if (outputDir == null || base64Data == null || base64Data.isEmpty()) return null;
        try {
            if (!outputDir.exists() && !outputDir.mkdirs()) return null;
            byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
            if (bytes == null || bytes.length == 0) return null;
            String ext = imageExtensionForMime(mimeType);
            File outFile = new File(outputDir, "img_" + System.currentTimeMillis() + "_" + index + "." + ext);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(bytes);
            }
            pruneOldGeneratedImages(outputDir, 100);
            return outFile;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void pruneOldGeneratedImages(File outputDir, int maxFiles) {
        File[] files = outputDir.listFiles();
        if (files == null || files.length <= maxFiles) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int toDelete = files.length - maxFiles;
        for (int i = 0; i < toDelete; i++) {
            // Best-effort cleanup of oldest cached generated images.
            files[i].delete();
        }
    }

    static JSONObject openAiImagesResponseToGemini(JSONObject resp, File outputDir) throws Exception {
        JSONArray parts = new JSONArray();
        StringBuilder md = new StringBuilder();
        String defaultFormat = resp != null ? resp.optString("output_format", "png") : "png";
        JSONArray data = resp != null ? resp.optJSONArray("data") : null;
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String b64 = item.optString("b64_json",
                        item.optString("base64", item.optString("image_base64", ""))).trim();
                if (!b64.isEmpty()) {
                    InlineImage img;
                    if (b64.regionMatches(true, 0, "data:", 0, 5)) {
                        img = parseSupportedImageDataUri(b64);
                    } else {
                        String cleaned = cleanBase64(b64);
                        String fmt = item.optString("mime_type",
                                item.optString("mimeType", item.optString("output_format", defaultFormat)));
                        img = cleaned != null ? new InlineImage(mapImageOutputFormatToMime(fmt), cleaned) : null;
                    }
                    if (img != null) {
                        parts.put(makeGeminiInlineDataPart(img.mimeType, img.base64Data));
                        File saved = saveGeneratedImageFile(outputDir, img.mimeType, img.base64Data, i);
                        if (md.length() > 0) md.append("\n\n");
                        if (saved != null) {
                            md.append("![Generated Image](").append(saved.getAbsolutePath()).append(")");
                        } else {
                            md.append("[Generated image (").append(img.mimeType).append(")]");
                        }
                    }
                } else {
                    String url = item.optString("url", "").trim();
                    if (url.startsWith("https://") || url.startsWith("http://")) {
                        if (md.length() > 0) md.append("\n\n");
                        md.append("![Generated Image](").append(url).append(")");
                    }
                }
                String revised = item.optString("revised_prompt", "").trim();
                if (!revised.isEmpty()) {
                    if (md.length() > 0) md.append("\n\n");
                    md.append("> Revised prompt: ").append(revised);
                }
            }
        }
        if (md.length() > 0) {
            parts.put(new JSONObject().put("text", md.toString()));
        }
        if (parts.length() == 0) {
            throw new IOException("Upstream OpenAI Images API returned no image data");
        }
        return buildGeminiChunk(parts, "STOP", resp != null ? mapOpenAiUsage(resp.optJSONObject("usage")) : null);
    }

    private void handleOpenAiImages(JSONObject geminiReq, String baseUrl, String apiKey,
                                    String model, boolean isStream, boolean wrapV1Internal, OutputStream out) throws IOException {
        boolean headersWritten = false;
        try {
            OpenAiImageRequestInput input = extractOpenAiImageRequestInput(geminiReq);
            if (input.prompt.isEmpty() && input.images.isEmpty()) {
                sendJsonError(out, 400, "Image generation requires a non-empty prompt");
                return;
            }
            boolean isEdit = !input.images.isEmpty();
            String endpoint = resolveOpenAiEndpoint(baseUrl, isEdit ? "/images/edits" : "/images/generations");
            Map<String, String> reqHeaders = new LinkedHashMap<>();
            byte[] reqBytes;
            if (isEdit) {
                String boundary = "----AgyImgBoundary" + System.nanoTime();
                reqHeaders.put("Content-Type", "multipart/form-data; boundary=" + boundary);
                reqBytes = buildOpenAiImageEditMultipartBody(boundary, model, input.prompt, input.images);
            } else {
                reqHeaders.put("Content-Type", "application/json; charset=utf-8");
                JSONObject payload = new JSONObject();
                payload.put("model", model);
                payload.put("prompt", input.prompt);
                payload.put("n", 1);
                reqBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            }
            if (!apiKey.isEmpty()) {
                reqHeaders.put("Authorization", formatBearer(apiKey));
                reqHeaders.put("api-key", stripBearer(apiKey));
            }
            HttpURLConnection conn = postWithRetry(endpoint, reqHeaders, reqBytes,
                    isEdit ? "OpenAI Images Edit" : "OpenAI Images Generation", model);
            int code = conn.getResponseCode();
            if (code >= 400) {
                String err = readStreamAsString(conn.getErrorStream());
                conn.disconnect();
                sendJsonError(out, code, "Upstream OpenAI Images error (" + code + "): " + err);
                return;
            }
            String respStr;
            try (InputStream respIn = conn.getInputStream()) {
                respStr = readStreamAsString(respIn);
            }
            JSONObject resp = new JSONObject(respStr);
            File outputDir = (appContext != null && appContext.getFilesDir() != null)
                    ? new File(appContext.getFilesDir(), ".gemini/antigravity-app/generated-images")
                    : null;
            JSONObject geminiResp = wrapResponseIfNeeded(openAiImagesResponseToGemini(resp, outputDir), wrapV1Internal);
            if (isStream) {
                writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
                headersWritten = true;
                writeSseEvent(out, geminiResp);
                out.flush();
            } else {
                sendJson(out, 200, geminiResp.toString());
            }
        } catch (Exception e) {
            Log.e(TAG, "OpenAI images proxy failed: " + formatError(e), e);
            if (!headersWritten) {
                sendJsonError(out, 502, "Proxy error (OpenAI Images): " + formatError(e));
            } else {
                tryWriteSseError(out, 502, "Proxy stream error (OpenAI Images): " + formatError(e));
            }
        }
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
                    JSONObject resp = parseUpstreamJsonObject("Anthropic", respStr);
                    sendJson(out, 200, wrapResponseIfNeeded(anthropicResponseToGemini(resp), wrapV1Internal).toString());
                }
            }
        } catch (UpstreamFormatException ufe) {
            Log.w(TAG, "Anthropic unexpected upstream response model=" + model);
            if (!headersWritten) {
                sendJsonError(out, 502, ufe.getMessage());
            } else {
                tryWriteSseError(out, 502, ufe.getMessage());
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
        req.put("messages", sanitizeOpenAiChatMessages(messages));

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

    private static final class InlineImage {
        final String mimeType;
        final String base64Data;
        InlineImage(String mimeType, String base64Data) {
            this.mimeType = mimeType;
            this.base64Data = base64Data;
        }
        String toDataUrl() {
            return "data:" + mimeType + ";base64," + base64Data;
        }
    }

    private static final class ToolImageAttachment {
        final String toolName;
        final String callId;
        final List<InlineImage> images;
        ToolImageAttachment(String toolName, String callId, List<InlineImage> images) {
            this.toolName = toolName;
            this.callId = callId;
            this.images = images;
        }
    }

    private static final class FunctionResponsePayload {
        final String text;
        final List<InlineImage> images;
        FunctionResponsePayload(String text, List<InlineImage> images) {
            this.text = text;
            this.images = images;
        }
    }

    private static boolean isSupportedImageMime(String mime) {
        if (mime == null) return false;
        String m = mime.trim().toLowerCase(Locale.US);
        int semi = m.indexOf(';');
        if (semi >= 0) m = m.substring(0, semi).trim();
        return "image/png".equals(m) || "image/jpeg".equals(m) || "image/jpg".equals(m)
                || "image/webp".equals(m) || "image/gif".equals(m);
    }

    private static String cleanBase64(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean hasDataChar = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\r' || c == '\n') continue;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '-' || c == '_') {
                hasDataChar = true;
                sb.append(c);
            } else if (c == '=') {
                sb.append(c);
            } else {
                return null;
            }
        }
        if (!hasDataChar || sb.length() < 4) return null;
        return sb.toString();
    }

    private static InlineImage parseSupportedImageDataUri(String uri) {
        if (uri == null) return null;
        String trimmed = uri.trim();
        if (!trimmed.regionMatches(true, 0, "data:", 0, 5)) return null;
        int comma = trimmed.indexOf(',');
        if (comma < 0) return null;
        String meta = trimmed.substring(5, comma).trim();
        int b64Idx = meta.toLowerCase(Locale.US).indexOf(";base64");
        if (b64Idx < 0) return null;
        String mime = meta.substring(0, b64Idx).trim();
        if (!isSupportedImageMime(mime)) return null;
        String cleaned = cleanBase64(trimmed.substring(comma + 1));
        if (cleaned == null) return null;
        return new InlineImage(mime, cleaned);
    }

    private static void appendTextLine(StringBuilder out, String text) {
        if (text == null || text.isEmpty()) return;
        if (out.length() > 0) out.append('\n');
        out.append(text);
    }

    private static void collectInlineMediaPart(JSONObject inline, StringBuilder textOut, List<InlineImage> images) {
        if (inline == null) return;
        String mime = inline.optString("mimeType", inline.optString("mime_type", "")).trim();
        String rawData = inline.optString("data", "");
        if (mime.toLowerCase(Locale.US).startsWith("image/")) {
            if (!isSupportedImageMime(mime)) {
                appendTextLine(textOut, "[unsupported inline " + mime + " data]");
                return;
            }
            String cleaned = cleanBase64(rawData);
            if (cleaned == null) {
                appendTextLine(textOut, "[invalid inline " + mime + " data]");
                return;
            }
            images.add(new InlineImage(mime, cleaned));
            return;
        }
        String decoded = decodeInlineText(inline);
        if (!decoded.isEmpty()) {
            appendTextLine(textOut, decoded);
        } else if (!rawData.trim().isEmpty() && !mime.isEmpty()) {
            appendTextLine(textOut, "[inline " + mime + " data]");
        }
    }

    private static void collectFileDataMediaPart(JSONObject fileData, StringBuilder textOut, List<InlineImage> images) {
        if (fileData == null) return;
        String mime = fileData.optString("mimeType", fileData.optString("mime_type", "")).trim();
        String uri = fileData.optString("fileUri", fileData.optString("file_uri", "")).trim();
        if (uri.regionMatches(true, 0, "data:", 0, 5)) {
            InlineImage parsed = parseSupportedImageDataUri(uri);
            if (parsed != null) {
                images.add(parsed);
            } else {
                String label = !mime.isEmpty() ? mime : "data-uri";
                appendTextLine(textOut, "[unsupported or invalid inline " + label + " data]");
            }
            return;
        }
        appendTextLine(textOut, !mime.isEmpty() ? ("[unsupported file_data " + mime + "]") : "[unsupported file_data]");
    }

    private static void collectFunctionResponsePartsArray(JSONArray frParts, StringBuilder textOut, List<InlineImage> images) {
        if (frParts == null) return;
        for (int k = 0; k < frParts.length(); k++) {
            JSONObject fp = frParts.optJSONObject(k);
            if (fp == null) continue;
            String t = fp.optString("text", "");
            if (!t.isEmpty()) {
                appendTextLine(textOut, t);
            }
            JSONObject inline = fp.optJSONObject("inlineData");
            if (inline == null) inline = fp.optJSONObject("inline_data");
            if (inline != null) {
                collectInlineMediaPart(inline, textOut, images);
            }
            JSONObject fileData = fp.optJSONObject("fileData");
            if (fileData == null) fileData = fp.optJSONObject("file_data");
            if (fileData != null) {
                collectFileDataMediaPart(fileData, textOut, images);
            }
        }
    }

    private static void appendChatToolImageParts(List<ToolImageAttachment> attachments, JSONArray targetParts)
            throws Exception {
        for (ToolImageAttachment att : attachments) {
            String label = "Attached image output from tool " + att.toolName
                    + (att.callId != null && !att.callId.isEmpty() ? " (" + att.callId + ")" : "") + ":";
            targetParts.put(new JSONObject().put("type", "text").put("text", label));
            for (InlineImage img : att.images) {
                JSONObject imgUrl = new JSONObject();
                imgUrl.put("url", img.toDataUrl());
                JSONObject ip = new JSONObject();
                ip.put("type", "image_url");
                ip.put("image_url", imgUrl);
                targetParts.put(ip);
            }
        }
    }

    /**
     * Extracts text/JSON content and supported inline images from a Gemini FunctionResponse,
     * preserving original base64/MIME without dumping image base64 into prompt text.
     */
    private static FunctionResponsePayload extractFunctionResponsePayload(JSONObject fr) {
        if (fr == null) return new FunctionResponsePayload("{}", new ArrayList<>());
        List<InlineImage> images = new ArrayList<>();
        StringBuilder extra = new StringBuilder();
        String base = "";
        Object respObj = fr.opt("response");
        if (respObj instanceof JSONObject) {
            JSONObject respJson = (JSONObject) respObj;
            JSONObject nestedInline = respJson.optJSONObject("inlineData");
            if (nestedInline == null) nestedInline = respJson.optJSONObject("inline_data");
            JSONObject nestedFile = respJson.optJSONObject("fileData");
            if (nestedFile == null) nestedFile = respJson.optJSONObject("file_data");
            JSONArray nestedParts = respJson.optJSONArray("parts");
            if (nestedInline != null || nestedFile != null || nestedParts != null) {
                JSONObject stripped = new JSONObject();
                Iterator<String> keys = respJson.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if ("inlineData".equals(k) || "inline_data".equals(k)
                            || "fileData".equals(k) || "file_data".equals(k)
                            || "parts".equals(k)) {
                        continue;
                    }
                    try {
                        stripped.put(k, respJson.opt(k));
                    } catch (Exception ignored) {
                    }
                }
                if (stripped.length() > 0) {
                    base = canonicalJsonString(stripped);
                }
                if (nestedInline != null) collectInlineMediaPart(nestedInline, extra, images);
                if (nestedFile != null) collectFileDataMediaPart(nestedFile, extra, images);
                if (nestedParts != null) collectFunctionResponsePartsArray(nestedParts, extra, images);
            } else {
                String s = canonicalJsonString(respObj);
                if (!s.isEmpty() && !"{}".equals(s)) {
                    base = s;
                }
            }
        } else if (respObj != null && respObj != JSONObject.NULL) {
            String s = canonicalJsonString(respObj);
            if (!s.isEmpty() && !"{}".equals(s)) {
                base = s;
            }
        }

        collectFunctionResponsePartsArray(fr.optJSONArray("parts"), extra, images);
        JSONObject directInline = fr.optJSONObject("inlineData");
        if (directInline == null) directInline = fr.optJSONObject("inline_data");
        if (directInline != null) {
            collectInlineMediaPart(directInline, extra, images);
        }
        JSONObject directFile = fr.optJSONObject("fileData");
        if (directFile == null) directFile = fr.optJSONObject("file_data");
        if (directFile != null) {
            collectFileDataMediaPart(directFile, extra, images);
        }

        String text;
        if (base.isEmpty() && extra.length() == 0) {
            if (!images.isEmpty()) {
                text = "";
            } else {
                text = respObj != null ? canonicalJsonString(respObj) : "{}";
            }
        } else if (base.isEmpty()) {
            text = extra.toString();
        } else if (extra.length() == 0) {
            text = base;
        } else {
            text = base + "\n" + extra.toString();
        }
        return new FunctionResponsePayload(text, images);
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
            HttpURLConnection conn = openConnection(url, "POST", false);
            if (attempt > 0) {
                // Force a fresh socket on retry to bypass dead pooled keep-alive connections.
                conn.setRequestProperty("Connection", "close");
            }
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            long t0Ns = System.nanoTime();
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
                        + " headersMs=" + ((System.nanoTime() - t0Ns) / 1_000_000L));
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

    static void streamAnthropicToGemini(InputStream in, boolean wrapV1Internal, OutputStream out) throws Exception {
        writeHeaders(out, 200, "OK", "text/event-stream; charset=utf-8", -1, true);
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1024);
        Map<Integer, ToolCallAcc> toolAcc = new LinkedHashMap<>();
        StringBuilder rawCapture = new StringBuilder();
        int inputTokens = 0;
        int cacheCreationTokens = 0;
        int cacheReadTokens = 0;
        int outputTokens = 0;
        boolean sawData = false;
        boolean emittedSubstantive = false;
        String finishReason = "STOP";
        String line;
        while ((line = reader.readLine()) != null) {
            appendRawCapture(rawCapture, line);
            if (!sawData && line.trim().startsWith("{")) {
                StringBuilder body = new StringBuilder(line);
                while ((line = reader.readLine()) != null) {
                    body.append('\n').append(line);
                    appendRawCapture(rawCapture, line);
                }
                String bodyStr = body.toString();
                JSONObject obj;
                try {
                    obj = new JSONObject(bodyStr);
                } catch (Exception badJson) {
                    tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                            "Unexpected Anthropic response", "malformed JSON", bodyStr));
                    return;
                }
                try {
                    JSONObject converted = anthropicResponseToGemini(obj);
                    writeSseEvent(out, wrapResponseIfNeeded(converted, wrapV1Internal));
                    out.flush();
                } catch (IOException err) {
                    tryWriteSseError(out, 502, err.getMessage());
                }
                return;
            }
            if (!line.startsWith("data:")) continue;
            sawData = true;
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
                        if (!text.trim().isEmpty()) emittedSubstantive = true;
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
                    emittedSubstantive = true;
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
            } else if ("message_stop".equals(type)) {
                break;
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
                emittedSubstantive = true;
                writeSseEvent(out, wrapResponseIfNeeded(buildGeminiChunk(pendingParts, null, null), wrapV1Internal));
            }
        }
        if (!emittedSubstantive) {
            tryWriteSseError(out, 502, formatUnexpectedUpstreamError(
                    "Unexpected Anthropic stream", "no text or tool calls", rawCapture.toString()));
            return;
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
        if (resp != null && ("error".equals(resp.optString("type", "")) || (resp.has("error") && !resp.isNull("error")))) {
            JSONObject errObj = resp.optJSONObject("error");
            String msg = errObj != null ? errObj.optString("message", resp.optString("error", "")) : resp.optString("error", "");
            throw new UpstreamFormatException(formatUnexpectedUpstreamError("Upstream Anthropic error", msg, resp.toString()));
        }
        JSONArray parts = new JSONArray();
        JSONArray content = resp != null ? resp.optJSONArray("content") : null;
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
        if (!hasSubstantiveGeminiParts(parts)) {
            throw new UpstreamFormatException(formatUnexpectedUpstreamError(
                    "Unexpected Anthropic response", "no text or tool calls",
                    resp != null ? resp.toString() : ""));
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

    public static String fetchUpstreamModelsJson(String protocol, String rawBaseUrl, String apiKey) {
        JSONObject out = new JSONObject();
        try {
            if (CustomApiPrefs.PROTOCOL_CHATGPT.equals(CustomApiPrefs.normalizeProtocol(protocol))) {
                return out.put("fetching", false).put("ok", false).put("baseUrl", CustomApiPrefs.CHATGPT_URL)
                        .put("models", new JSONArray()).put("error", "ChatGPT sign-in required").toString();
            }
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
                        HttpURLConnection conn = openConnection(url, "GET", false);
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
                        HttpURLConnection conn = openConnection(url, "GET", false);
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
                        HttpURLConnection conn = openConnection(url, "GET", false);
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

    // -------------------------------------------------------------------------
    // Shared conversion & HTTP helpers
    // -------------------------------------------------------------------------

    private static final class ToolCallAcc {
        String id = "";
        String name = "";
        final StringBuilder args = new StringBuilder();
    }

    private static final java.util.regex.Pattern HOST_IDENTITY_BLOCK = java.util.regex.Pattern.compile(
            "(<identity>\\s*)You are Antigravity, a powerful agentic AI assistant designed by the Google Deepmind team\\.");

    // Only after official requests and native execution have branched off.
    static void clarifyCustomIdentity(JSONObject request, String model) throws org.json.JSONException {
        JSONObject system = request.optJSONObject("systemInstruction");
        if (system == null) system = request.optJSONObject("system_instruction");
        if (system == null) return;
        JSONArray parts = system.optJSONArray("parts");
        if (parts == null || parts.length() == 0) return;
        String note = "Antigravity is the host application. Google DeepMind identifies the host developer, "
                + "not necessarily the model provider. Do not infer that you are Gemini from host or skill instructions. "
                + "When asked about your model, distinguish the requested API model ID from the actual backend, "
                + "which may be unknown.";
        if (model != null && model.matches("[a-zA-Z0-9][a-zA-Z0-9._:/+-]{0,159}"))
            note += " Requested API model ID: `" + model + "`.";
        String host = "You are Antigravity, a powerful agentic AI assistant designed by the Google Deepmind team.";
        boolean hasNote = false;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || !(part.opt("text") instanceof String)) continue;
            String text = part.getString("text");
            if (text.equals(note)) {
                hasNote = true;
                continue;
            }
            if (text.trim().equals(host)) {
                part.put("text", "You are an AI assistant running in Antigravity.");
            } else if (text.contains(host)) {
                String replaced = HOST_IDENTITY_BLOCK.matcher(text)
                        .replaceFirst("$1You are an AI assistant running in Antigravity.");
                if (!replaced.equals(text)) {
                    part.put("text", replaced);
                }
            }
        }
        if (!hasNote) {
            parts.put(new JSONObject().put("text", note));
        }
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

    private static String normalizeGeminiThinkingLevel(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return "";
        if (raw instanceof Number) {
            switch (((Number) raw).intValue()) {
                case 1: return CustomApiPrefs.THINKING_LOW;
                case 2: return CustomApiPrefs.THINKING_MEDIUM;
                case 3: return CustomApiPrefs.THINKING_HIGH;
                case 4: return CustomApiPrefs.THINKING_MINIMAL;
                case 5:
                case 6:
                case 7: return CustomApiPrefs.THINKING_XHIGH;
                default: return "";
            }
        }
        String v = String.valueOf(raw).trim().toLowerCase(Locale.US);
        if (v.isEmpty()) return "";
        switch (v) {
            case "0": return "";
            case "1": return CustomApiPrefs.THINKING_LOW;
            case "2": return CustomApiPrefs.THINKING_MEDIUM;
            case "3": return CustomApiPrefs.THINKING_HIGH;
            case "4": return CustomApiPrefs.THINKING_MINIMAL;
            case "5":
            case "6":
            case "7": return CustomApiPrefs.THINKING_XHIGH;
            default: break;
        }
        if (v.startsWith("thinking_level_")) v = v.substring("thinking_level_".length());
        if ("extra_high".equals(v) || "extra-high".equals(v) || "max".equals(v)) return CustomApiPrefs.THINKING_XHIGH;
        if ("unspecified".equals(v) || "auto".equals(v)) return "";
        String norm = CustomApiPrefs.normalizeThinkingLevel(v);
        return CustomApiPrefs.THINKING_AUTO.equals(norm) ? "" : norm;
    }

    private static String normalizeFunctionCallingMode(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return "";
        if (raw instanceof Number) {
            switch (((Number) raw).intValue()) {
                case 1: return "AUTO";
                case 2: return "ANY";
                case 3: return "NONE";
                case 4: return "COMPOSITIONAL";
                case 5: return "VALIDATED";
                default: return "";
            }
        }
        String m = String.valueOf(raw).trim().toUpperCase(Locale.US);
        switch (m) {
            case "0":
            case "MODE_UNSPECIFIED": return "";
            case "1": return "AUTO";
            case "2": return "ANY";
            case "3": return "NONE";
            case "4": return "COMPOSITIONAL";
            case "5": return "VALIDATED";
            default: return m;
        }
    }

    private static void normalizeGeminiEnumNumbersForRelay(JSONObject geminiReq) throws Exception {
        if (geminiReq == null) return;
        JSONArray tools = geminiReq.optJSONArray("tools");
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
                    JSONObject params = decl.optJSONObject("parameters");
                    if (params != null) {
                        decl.put("parameters", normalizeSchemaTypes(params, true));
                    }
                }
            }
        }
        JSONObject fcc = extractFunctionCallingConfig(geminiReq);
        if (fcc != null && fcc.has("mode") && fcc.opt("mode") instanceof Number) {
            String mode = normalizeFunctionCallingMode(fcc.opt("mode"));
            if (mode.isEmpty()) fcc.remove("mode");
            else fcc.put("mode", mode);
        }
        JSONObject genCfg = geminiReq.optJSONObject("generationConfig");
        if (genCfg == null) genCfg = geminiReq.optJSONObject("generation_config");
        if (genCfg != null) {
            JSONObject rs = genCfg.optJSONObject("responseSchema");
            if (rs != null) genCfg.put("responseSchema", normalizeSchemaTypes(rs, true));
            JSONObject rsSnake = genCfg.optJSONObject("response_schema");
            if (rsSnake != null) genCfg.put("response_schema", normalizeSchemaTypes(rsSnake, true));
        }
    }

    private static Object mapGeminiToolChoiceForOpenAi(JSONObject geminiReq, boolean responsesApi) throws Exception {
        JSONObject fcc = extractFunctionCallingConfig(geminiReq);
        if (fcc == null) return null;
        String mode = normalizeFunctionCallingMode(fcc.opt("mode"));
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
        String mode = normalizeFunctionCallingMode(fcc.opt("mode"));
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

    private static String normalizeSchemaTypeToken(Object raw, boolean uppercase) {
        if (raw == null || raw == JSONObject.NULL) return null;
        String mapped = null;
        if (raw instanceof Number) {
            switch (((Number) raw).intValue()) {
                case 1: mapped = "string"; break;
                case 2: mapped = "number"; break;
                case 3: mapped = "integer"; break;
                case 4: mapped = "boolean"; break;
                case 5: mapped = "array"; break;
                case 6: mapped = "object"; break;
                case 7: mapped = "null"; break;
                default: return null;
            }
        } else if (raw instanceof String) {
            String lower = ((String) raw).trim().toLowerCase(Locale.US);
            if (lower.isEmpty() || "type_unspecified".equals(lower) || "0".equals(lower)) return null;
            switch (lower) {
                case "1": mapped = "string"; break;
                case "2": mapped = "number"; break;
                case "3": mapped = "integer"; break;
                case "4": mapped = "boolean"; break;
                case "5": mapped = "array"; break;
                case "6": mapped = "object"; break;
                case "7": mapped = "null"; break;
                default: mapped = lower; break;
            }
        } else {
            return null;
        }
        return uppercase ? mapped.toUpperCase(Locale.US) : mapped;
    }

    private static JSONObject normalizeSchemaTypes(JSONObject schema) throws Exception {
        return normalizeSchemaTypes(schema, false);
    }

    private static JSONObject normalizeSchemaTypes(JSONObject schema, boolean uppercaseTypes) throws Exception {
        JSONObject copy = new JSONObject();
        TreeSet<String> sortedKeys = new TreeSet<>();
        Iterator<String> keys = schema.keys();
        while (keys.hasNext()) {
            sortedKeys.add(keys.next());
        }
        for (String k : sortedKeys) {
            if (!uppercaseTypes && ("nullable".equals(k) || "propertyOrdering".equals(k)
                    || "property_ordering".equals(k) || "behavior".equals(k))) {
                continue;
            }
            Object v = schema.opt(k);
            String intKey = (v instanceof String || v instanceof Number) ? canonicalSchemaIntegerKeyword(k) : null;
            if ("type".equals(k) && (v instanceof String || v instanceof Number)) {
                // Core v2.43.10 sets protojson.MarshalOptions{UseEnumNumbers: true} when
                // ThinkingLevel > 4 (e.g. XHigh / Orchestrator), emitting Schema.Type as 1..7.
                String normType = normalizeSchemaTypeToken(v, uppercaseTypes);
                if (normType != null) {
                    copy.put(k, normType);
                }
            } else if ("type".equals(k) && v instanceof JSONArray) {
                JSONArray typeArr = (JSONArray) v;
                JSONArray lowerArr = new JSONArray();
                for (int i = 0; i < typeArr.length(); i++) {
                    Object elem = typeArr.opt(i);
                    if (elem instanceof String || elem instanceof Number) {
                        String normType = normalizeSchemaTypeToken(elem, uppercaseTypes);
                        if (normType != null) {
                            lowerArr.put(normType);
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
            } else if ("default".equals(k) || "const".equals(k) || "enum".equals(k) || "examples".equals(k)) {
                // Preserve literal JSON values untouched instead of rewriting nested keys like "type": 1.
                if (v instanceof JSONObject) {
                    copy.put(k, canonicalJsonObject((JSONObject) v));
                } else if (v instanceof JSONArray) {
                    copy.put(k, canonicalJsonArray((JSONArray) v));
                } else {
                    copy.put(k, v);
                }
            } else if (v instanceof JSONObject) {
                copy.put(k, normalizeSchemaTypes((JSONObject) v, uppercaseTypes));
            } else if (v instanceof JSONArray) {
                String outKey = "any_of".equals(k) ? "anyOf"
                        : "one_of".equals(k) ? "oneOf"
                        : "all_of".equals(k) ? "allOf" : k;
                JSONArray arr = (JSONArray) v;
                JSONArray arrCopy = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    Object elem = arr.opt(i);
                    arrCopy.put(elem instanceof JSONObject ? normalizeSchemaTypes((JSONObject) elem, uppercaseTypes) : elem);
                }
                copy.put(outKey, arrCopy);
            } else {
                copy.put(k, v);
            }
        }
        if (copy.opt("type") instanceof String && "array".equalsIgnoreCase(copy.optString("type")) && !copy.has("items")) {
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
        String[] known = new String[]{"/chat/completions", "/responses", "/messages", "/images/generations", "/images/edits"};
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

    private static HttpURLConnection openConnection(String urlStr, String method, boolean followRedirects) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(followRedirects);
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
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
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
            byte[] copyBuf = new byte[65536];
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
        byte[] exact = new byte[len];
        int offset = 0;
        while (offset < len) {
            int n = in.read(exact, offset, Math.min(65536, len - offset));
            if (n == -1) {
                throw new IOException("Unexpected EOF in request body (read " + offset + "/" + len + ")");
            }
            offset += n;
        }
        return exact;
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
