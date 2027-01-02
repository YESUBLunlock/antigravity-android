package com.agy.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline regression tests for:
 *  - Authenticated local Custom API control plane (/_agy/custom-api/models & /subagent-route)
 *  - Sanitized enabled model catalog (zero API keys, zero URL paths, zero disabled providers)
 *  - Subagent custom route overrides across Native, Single-Model, Hybrid Orchestrator, and Dual Custom Orchestrator sessions
 *  - Fail-closed conflict, expiry, and revocation enforcement
 */
public final class CustomApiSubagentRoutingTest {
    private static final List<MockConn> CONNS = new ArrayList<>();

    static final class MockConn extends HttpURLConnection {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final Map<String, String> headers = new LinkedHashMap<>();

        MockConn(URL u) {
            super(u);
            CONNS.add(this);
        }

        @Override
        public void setRequestProperty(String k, String v) {
            headers.put(k, v);
        }

        @Override
        public String getRequestProperty(String k) {
            return headers.get(k);
        }

        @Override
        public void connect() { }

        @Override
        public void disconnect() { }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public OutputStream getOutputStream() {
            return bytes;
        }

        @Override
        public int getResponseCode() {
            return 200;
        }

        @Override
        public String getContentType() {
            return "application/json";
        }

        @Override
        public InputStream getInputStream() {
            String host = getURL().getHost();
            if ("claude.example".equals(host)) {
                return new ByteArrayInputStream(
                        "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"ok\"}],\"stop_reason\":\"end_turn\"}"
                                .getBytes(StandardCharsets.UTF_8));
            }
            return new ByteArrayInputStream(
                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}"
                            .getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Method dispatch;
    private static CustomApiProxyServer proxy;

    private static final class HttpResult {
        final int status;
        final String raw;
        final String body;

        HttpResult(String raw) {
            this.raw = raw;
            int sep = raw.indexOf("\r\n\r\n");
            String head = sep >= 0 ? raw.substring(0, sep) : raw;
            this.body = sep >= 0 ? raw.substring(sep + 4) : "";
            String firstLine = head.split("\r\n")[0];
            String[] parts = firstLine.split(" ");
            this.status = parts.length >= 2 ? Integer.parseInt(parts[1]) : 0;
        }
    }

    private static HttpResult callControl(String method, String path, String token, String jsonBody) throws Exception {
        CONNS.clear();
        Map<String, String> headers = new LinkedHashMap<>();
        if (token != null) headers.put("x-agy-custom-api-token", token);
        byte[] body = jsonBody == null ? new byte[0] : jsonBody.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        dispatch.invoke(proxy, method, path, headers, body, out);
        return new HttpResult(out.toString(StandardCharsets.UTF_8));
    }

    private static HttpResult invokeGen(String systemText, String userText, String requested, String carrierThinking, boolean direct)
            throws Exception {
        JSONObject req = new JSONObject();
        if (systemText != null) {
            req.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", systemText))));
        }
        req.put("contents", new JSONArray().put(new JSONObject()
                .put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", userText != null ? userText : "hi")))));
        if (carrierThinking != null) {
            req.put("generationConfig", new JSONObject().put("thinkingConfig",
                    new JSONObject().put("thinkingLevel", carrierThinking)));
        }
        String path = direct ? "/v1beta/models/" + requested + ":generateContent" : "/v1internal:generateContent";
        String payload = direct ? req.toString() : new JSONObject().put("model", requested).put("request", req).toString();
        CONNS.clear();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        dispatch.invoke(proxy, "POST", path, Map.of("authorization", "Bearer native-test"),
                payload.getBytes(StandardCharsets.UTF_8), out);
        return new HttpResult(out.toString(StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(proto -> new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new MockConn(url);
            }
        });

        Context ctx = new Context();
        CustomApiPrefs.reset(ctx);
        CustomApiRoutes.clear();
        proxy = new CustomApiProxyServer(ctx);
        dispatch = CustomApiProxyServer.class.getDeclaredMethod(
                "dispatch", String.class, String.class, Map.class, byte[].class, OutputStream.class);
        dispatch.setAccessible(true);

        String token = proxy.getControlToken();
        assert token != null && token.length() == 48 : "Expected 48-char hex control token";

        // Provider 1 (enabled, dual custom orchestrator, has 3 models including shared-model)
        String p1Id = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "OpenAI Relay")
                .put("enabled", true)
                .put("protocol", "openai")
                .put("baseUrl", "https://relay1.example/secret-prefix/v1")
                .put("apiKey", "sk-secret-relay1-key")
                .put("thinkingLevel", "auto")
                .put("modelOverride", "gpt-5.4")
                .put("orchestratorModel", "gpt-5.4-plan")
                .put("executorSource", "custom")
                .put("executorModel", "gpt-5.4-fast")
                .put("catalog", new JSONArray().put("gpt-5.4-deep").put("shared-model"))
                .toString()).getString("id");

        // Provider 2 (enabled, Anthropic protocol, shares "shared-model" and has unique "claude-sonnet-4-6")
        String p2Id = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "Claude Relay")
                .put("enabled", true)
                .put("protocol", "anthropic")
                .put("baseUrl", "https://claude.example/private-path")
                .put("apiKey", "sk-ant-secret-key")
                .put("thinkingLevel", "low")
                .put("modelOverride", "claude-sonnet-4-6")
                .put("executorSource", "native")
                .put("nativeExecutorId", "gemini-4-hydrogen")
                .put("catalog", new JSONArray().put("claude-opus-4-6").put("shared-model"))
                .toString()).getString("id");

        // Provider 3 (DISABLED: must never appear in catalog or be routable)
        String p3Id = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "Disabled Secret Provider")
                .put("enabled", false)
                .put("protocol", "openai")
                .put("baseUrl", "https://disabled.example/v1")
                .put("apiKey", "sk-disabled-secret")
                .put("modelOverride", "disabled-only-model")
                .toString()).getString("id");

        // 1. Control plane auth & method enforcement (never forwards /_agy/* upstream)
        HttpResult noAuth = callControl("GET", "/_agy/custom-api/models", null, null);
        assert noAuth.status == 403 && CONNS.isEmpty() : noAuth.raw;

        HttpResult badAuth = callControl("GET", "/_agy/custom-api/models", "0000", null);
        assert badAuth.status == 403 && CONNS.isEmpty() : badAuth.raw;

        HttpResult wrongMethod1 = callControl("POST", "/_agy/custom-api/models", token, "{}");
        assert wrongMethod1.status == 405 && CONNS.isEmpty() : wrongMethod1.raw;

        HttpResult wrongMethod2 = callControl("GET", "/_agy/custom-api/subagent-route", token, null);
        assert wrongMethod2.status == 405 && CONNS.isEmpty() : wrongMethod2.raw;

        HttpResult unknownPath = callControl("GET", "/_agy/custom-api/nope", token, null);
        assert unknownPath.status == 404 && CONNS.isEmpty() : unknownPath.raw;

        // 2. Sanitized catalog check (zero secrets, zero URL paths, zero disabled providers)
        HttpResult listRes = callControl("GET", "/_agy/custom-api/models", token, null);
        assert listRes.status == 200 && CONNS.isEmpty() : listRes.raw;
        assert !listRes.body.contains("sk-secret-relay1-key") : listRes.body;
        assert !listRes.body.contains("sk-ant-secret-key") : listRes.body;
        assert !listRes.body.contains("sk-disabled-secret") : listRes.body;
        assert !listRes.body.contains("secret-prefix") : listRes.body;
        assert !listRes.body.contains("private-path") : listRes.body;
        assert !listRes.body.contains("Disabled Secret Provider") : listRes.body;
        assert !listRes.body.contains("disabled-only-model") : listRes.body;
        JSONObject listJson = new JSONObject(listRes.body);
        assert listJson.getBoolean("ok") && listJson.getBoolean("proxyActive");
        JSONArray providers = listJson.getJSONArray("providers");
        assert providers.length() == 2 : providers.toString();
        assert "relay1.example".equals(providers.getJSONObject(0).getString("host"));
        assert !providers.getJSONObject(0).has("apiKey") && !providers.getJSONObject(0).has("baseUrl");
        assert providers.getJSONObject(0).getJSONArray("models").length() == 5 : providers.getJSONObject(0).toString();

        // 3. Subagent route registration & validation
        HttpResult missingModel = callControl("POST", "/_agy/custom-api/subagent-route", token, "{}");
        assert missingModel.status == 400 && CONNS.isEmpty() : missingModel.raw;

        HttpResult badThinking = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p1Id).put("model", "gpt-5.4-deep").put("thinkingLevel", "ultra").toString());
        assert badThinking.status == 400 && CONNS.isEmpty() : badThinking.raw;

        HttpResult disabledProv = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p3Id).put("model", "disabled-only-model").toString());
        assert disabledProv.status == 404 && CONNS.isEmpty() : disabledProv.raw;

        HttpResult unlistedModel = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p1Id).put("model", "nonexistent-model").toString());
        assert unlistedModel.status == 403 && CONNS.isEmpty() : unlistedModel.raw;

        HttpResult ambiguousModel = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("model", "shared-model").toString());
        assert ambiguousModel.status == 409 && CONNS.isEmpty() : ambiguousModel.raw;
        assert new JSONObject(ambiguousModel.body).getJSONObject("error").getJSONArray("matchingProviders").length() == 2;

        // Disambiguate shared-model with explicit providerId
        HttpResult disambigRes = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p2Id).put("model", "shared-model").put("thinkingLevel", "high").toString());
        assert disambigRes.status == 200 && CONNS.isEmpty() : disambigRes.raw;

        // Unique model without providerId resolves automatically
        HttpResult deepRes = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("model", "gpt-5.4-deep").toString());
        assert deepRes.status == 200 && CONNS.isEmpty() : deepRes.raw;
        String deepMarker = new JSONObject(deepRes.body).getString("marker");
        assert deepMarker.matches("\\[\\[agy-route:[0-9a-f-]{36}\\]\\]") : deepMarker;

        // Deduplicated registration returns the exact same marker
        HttpResult deepRes2 = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p1Id).put("model", "gpt-5.4-deep").toString());
        assert deepMarker.equals(new JSONObject(deepRes2.body).getString("marker"));

        HttpResult claudeRes = callControl("POST", "/_agy/custom-api/subagent-route", token,
                new JSONObject().put("providerId", p2Id).put("model", "claude-sonnet-4-6").put("thinkingLevel", "high").toString());
        assert claudeRes.status == 200 : claudeRes.raw;
        String claudeMarker = new JSONObject(claudeRes.body).getString("marker");

        // Register parent session routes (Single, Dual Custom Orchestrator, Hybrid Orchestrator)
        String singleParent = CustomApiRoutes.register("gpt-5.4", p1Id, "", "", "low");
        String dualParent = CustomApiRoutes.register("gpt-5.4-plan", p1Id, "gpt-5.4-fast", "gemini-4-hydrogen", "low",
                false, "gemini-4-neon", "NEON", "HYDROGEN", 101, 102);
        String hybridParent = CustomApiRoutes.register("claude-opus-4-6", p2Id, "", "gemini-4-hydrogen", "low",
                true, "gemini-4-neon", "NEON", "HYDROGEN", 101, 102);

        for (boolean direct : new boolean[]{false, true}) {
            // 4A. Native Google session -> subagent with deepMarker routes to Provider 1 gpt-5.4-deep
            //     and inherits carrier HIGH thinking because Provider 1 is auto and subagent omitted thinkingLevel
            HttpResult rNativeSub = invokeGen(deepMarker + "\nYou are a deep analyst.", "solve", "gemini-4-hydrogen", "HIGH", direct);
            assert rNativeSub.status == 200 && CONNS.size() == 1 : rNativeSub.raw;
            assert "relay1.example".equals(CONNS.get(0).getURL().getHost()) : CONNS.get(0).getURL();
            JSONObject sentDeep = new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8));
            assert "gpt-5.4-deep".equals(sentDeep.getString("model")) : sentDeep.toString();
            assert "high".equals(sentDeep.optString("reasoning_effort", "")) : sentDeep.toString();
            assert !sentDeep.toString().contains("agy-route:") : sentDeep.toString();
            assert sentDeep.toString().contains("Requested API model ID: `gpt-5.4-deep`") : sentDeep.toString();

            // 4B. Native parent turn whose contents[] mention the subagent marker (e.g. define_subagent tool args)
            //     MUST stay on Official Google!
            HttpResult rNativeParent = invokeGen("Normal native system prompt",
                    "define_subagent SystemPrompt=" + deepMarker, "gemini-4-neon", null, direct);
            assert rNativeParent.status == 200 && CONNS.size() == 1 : rNativeParent.raw;
            assert CONNS.get(0).getURL().getHost().endsWith("googleapis.com") : CONNS.get(0).getURL();

            // 4C. Custom Single-Model parent + subagent override across DIFFERENT provider (Claude Relay, high thinking)
            HttpResult rSingleOverride = invokeGen("Parent sys " + singleParent + "\nChild sys " + claudeMarker,
                    "review", "gemini-4-hydrogen", "LOW", direct);
            assert rSingleOverride.status == 200 && CONNS.size() == 1 : rSingleOverride.raw;
            assert "claude.example".equals(CONNS.get(0).getURL().getHost()) : CONNS.get(0).getURL();
            JSONObject sentClaude = new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8));
            assert "claude-sonnet-4-6".equals(sentClaude.getString("model")) : sentClaude.toString();
            assert sentClaude.has("thinking") : sentClaude.toString();
            assert !sentClaude.toString().contains("agy-route:") : sentClaude.toString();

            // 4D. Pure Custom Dual-Model Orchestrator parent + 3rd custom model subagent override (NO 409, NOT forced to gpt-5.4-fast!)
            HttpResult rDualOverride = invokeGen("Orch sys " + dualParent + "\nSubagent " + deepMarker,
                    "audit", "gemini-3-flash", "MEDIUM", direct);
            assert rDualOverride.status == 200 && CONNS.size() == 1 : rDualOverride.raw;
            assert "relay1.example".equals(CONNS.get(0).getURL().getHost());
            JSONObject sentDualSub = new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8));
            assert "gpt-5.4-deep".equals(sentDualSub.getString("model")) : sentDualSub.toString();
            assert "medium".equals(sentDualSub.optString("reasoning_effort", "")) : sentDualSub.toString();
            assert !sentDualSub.toString().contains("agy-route:") : sentDualSub.toString();

            // 4E. Hybrid Orchestrator parent:
            //     - without subagent marker -> native Google
            HttpResult rHybridNative = invokeGen("Orch sys " + hybridParent, "lookup", "gemini-3-flash", null, direct);
            assert rHybridNative.status == 200 && CONNS.size() == 1 : rHybridNative.raw;
            assert CONNS.get(0).getURL().getHost().endsWith("googleapis.com") : CONNS.get(0).getURL();
            //     - with subagent marker -> custom provider 1 gpt-5.4-deep
            HttpResult rHybridCustomSub = invokeGen("Orch sys " + hybridParent + "\nSub " + deepMarker,
                    "deep work", "gemini-3-flash", "LOW", direct);
            assert rHybridCustomSub.status == 200 && CONNS.size() == 1 : rHybridCustomSub.raw;
            assert "relay1.example".equals(CONNS.get(0).getURL().getHost());
            assert "gpt-5.4-deep".equals(new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8)).getString("model"));

            // 4F. Fail-closed conflict checks: two conflicting subagent markers -> 409, zero upstream calls!
            HttpResult rConflictSub = invokeGen(deepMarker + " " + claudeMarker, "hi", "gemini-4-hydrogen", null, direct);
            assert rConflictSub.status == 409 && CONNS.isEmpty() : rConflictSub.raw;

            // Unknown/forged marker alongside valid subagent marker -> 409, zero upstream calls!
            HttpResult rForged = invokeGen(deepMarker + " [[agy-route:11111111-1111-1111-1111-111111111111]]",
                    "hi", "gemini-4-hydrogen", null, direct);
            assert rForged.status == 409 && CONNS.isEmpty() : rForged.raw;
        }

        // 5. Catalog removal invalidates subagent override at dispatch time (503 fail-closed)
        assert CustomApiPrefs.updateCatalog(ctx, p1Id, "https://relay1.example/secret-prefix/v1",
                "sk-secret-relay1-key", "openai", new JSONArray().put("shared-model"));
        HttpResult rRemovedModel = invokeGen(deepMarker, "hi", "gemini-4-hydrogen", null, false);
        assert rRemovedModel.status == 503 && CONNS.isEmpty() : rRemovedModel.raw;

        // 6. Provider deletion unregisters routes (409 fail-closed, never falls back to Google)
        assert CustomApiPrefs.deleteProvider(ctx, p2Id).getBoolean("ok");
        HttpResult rDeleted = invokeGen(claudeMarker, "hi", "gemini-4-hydrogen", null, false);
        assert (rDeleted.status == 409 || rDeleted.status == 503) && CONNS.isEmpty() : rDeleted.raw;

        System.out.println("PASS CustomApiSubagentRoutingTest: auth, sanitized catalog, disambiguation, multi-mode subagent override, thinking modulation, and fail-closed revocation");
    }
}
