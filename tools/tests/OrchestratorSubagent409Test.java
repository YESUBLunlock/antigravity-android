package com.agy.core;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Offline regression tests for Orchestrator subagent & child-model HTTP 409 routing fixes.
 */
public final class OrchestratorSubagent409Test {
    private static final List<MockConn> CONNS = new ArrayList<>();

    static final class MockConn extends HttpURLConnection {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final Map<String, String> headers = new java.util.HashMap<>();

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
            return new ByteArrayInputStream("{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Method dispatch;
    private static CustomApiProxyServer proxy;

    private static String invoke(String marker, String requested, String nestedModel, String requestType, boolean direct)
            throws Exception {
        JSONObject req = new JSONObject();
        req.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", "sys" + marker))));
        req.put("contents", new JSONArray("[{role:'user',parts:[{text:'hi'}]}]"));
        if (nestedModel != null) req.put("model", nestedModel);
        if (requestType != null) req.put("requestType", requestType);
        String path = direct ? "/v1beta/models/" + requested + ":generateContent" : "/v1internal:generateContent";
        String payload = direct ? req.toString() : new JSONObject().put("model", requested).put("request", req).toString();
        CONNS.clear();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        dispatch.invoke(proxy, "POST", path, Map.of("authorization", "Bearer native-test"),
                payload.getBytes(StandardCharsets.UTF_8), out);
        return out.toString(StandardCharsets.UTF_8);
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

        // Provider 1: Mixed Orchestrator (Custom Planner + Native Executor)
        String mixId = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "Mix").put("enabled", true).put("protocol", "openai")
                .put("baseUrl", "https://mix.example/v1").put("apiKey", "mix-key")
                .put("modelOverride", "gpt-plan").put("executorSource", "native")
                .put("nativeExecutorId", "gemini-4-hydrogen").toString()).getString("id");
        String mixed = CustomApiRoutes.register("gpt-plan", mixId, "", "gemini-4-hydrogen", "low",
                true, "gemini-4-neon", "NEON", "HYDROGEN", 101, 102);

        // Provider 2: Dual Custom Orchestrator (Custom Planner A + Custom Executor B)
        String dualId = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "Dual").put("enabled", true).put("protocol", "openai")
                .put("baseUrl", "https://dual.example/v1").put("apiKey", "dual-key")
                .put("modelOverride", "gpt-plan").put("executorSource", "custom")
                .put("executorModel", "gpt-fast").toString()).getString("id");
        String dual = CustomApiRoutes.register("gpt-plan", dualId, "gpt-fast", "gemini-4-hydrogen", "low",
                false, "gemini-4-neon", "NEON", "HYDROGEN", 101, 102);

        // Provider 3: Same-model Custom Orchestrator
        String sameId = CustomApiPrefs.saveProvider(ctx, new JSONObject()
                .put("name", "Same").put("enabled", true).put("protocol", "openai")
                .put("baseUrl", "https://same.example/v1").put("apiKey", "same-key")
                .put("modelOverride", "gpt-only").put("executorSource", "custom")
                .put("executorModel", "").toString()).getString("id");
        String same = CustomApiRoutes.register("gpt-only", sameId, "gpt-only", "gemini-4-hydrogen", "low",
                false, "gemini-4-neon", "NEON", "HYDROGEN", 101, 102);

        for (boolean direct : new boolean[]{false, true}) {
            // 1. Mixed: planner -> custom, executor -> official, flash subagent -> official (stripped marker, no custom key!)
            invoke(mixed, "gemini-4-neon", null, null, direct);
            assert CONNS.size() == 1 && "mix.example".equals(CONNS.get(0).getURL().getHost()) : CONNS;
            assert "gpt-plan".equals(new JSONObject(CONNS.get(0).bytes.toString()).getString("model"));

            invoke(mixed, "gemini-4-hydrogen", null, null, direct);
            assert CONNS.size() == 1 && CONNS.get(0).getURL().getHost().endsWith("googleapis.com");

            String flashRes = invoke(mixed, "gemini-3-flash", null, null, direct);
            assert !flashRes.contains("409") && CONNS.size() == 1 : flashRes;
            assert CONNS.get(0).getURL().getHost().endsWith("googleapis.com") : CONNS.get(0).getURL();
            assert "Bearer native-test".equals(CONNS.get(0).getRequestProperty("authorization"));
            assert CONNS.get(0).getRequestProperty("api-key") == null;
            String sentFlash = CONNS.get(0).bytes.toString();
            assert !sentFlash.contains("agy-route") && !sentFlash.contains("mix-key") : sentFlash;

            // 2. Dual custom: planner -> gpt-plan, executor -> gpt-fast, flash subagent -> gpt-fast (never leaks to Google!)
            invoke(dual, "gemini-4-neon", null, null, direct);
            assert CONNS.size() == 1 && "dual.example".equals(CONNS.get(0).getURL().getHost());
            assert "gpt-plan".equals(new JSONObject(CONNS.get(0).bytes.toString()).getString("model"));

            invoke(dual, "gemini-4-hydrogen", null, null, direct);
            assert CONNS.size() == 1 && "dual.example".equals(CONNS.get(0).getURL().getHost());
            assert "gpt-fast".equals(new JSONObject(CONNS.get(0).bytes.toString()).getString("model"));

            String dualChild = invoke(dual, "gemini-3-flash", null, null, direct);
            assert !dualChild.contains("409") && CONNS.size() == 1 : dualChild;
            assert "dual.example".equals(CONNS.get(0).getURL().getHost()) : CONNS.get(0).getURL();
            assert "gpt-fast".equals(new JSONObject(CONNS.get(0).bytes.toString()).getString("model"));

            // 3. Same-target custom: still routes directly to gpt-only
            invoke(same, "gemini-3-flash", null, null, direct);
            assert CONNS.size() == 1 && "same.example".equals(CONNS.get(0).getURL().getHost());
            assert "gpt-only".equals(new JSONObject(CONNS.get(0).bytes.toString()).getString("model"));

            // 4. Genuine conflicts MUST still fail closed with HTTP 409 and zero upstream requests!
            for (String m : new String[]{mixed, dual}) {
                String conflict1 = invoke(m, "gemini-4-neon", null, "executor", direct);
                assert conflict1.contains("409") && CONNS.isEmpty() : conflict1;
                if (!direct) {
                    String conflict2 = invoke(m, "gemini-4-neon", "models/gemini-4-hydrogen", null, false);
                    assert conflict2.contains("409") && CONNS.isEmpty() : conflict2;
                }
            }
        }

        // 5. Missing/empty model on v1internal MUST still fail closed with HTTP 409!
        for (String m : new String[]{mixed, dual}) {
            String emptyModel = invoke(m, "", null, null, false);
            assert emptyModel.contains("409") && CONNS.isEmpty() : emptyModel;
        }

        // 6. Disabled/deleted provider MUST fail closed with 503 and never fall back to Google
        assert CustomApiPrefs.deleteProvider(ctx, mixId).getBoolean("ok");
        String staleRes = invoke(mixed, "gemini-3-flash", null, null, false);
        assert (staleRes.contains("409") || staleRes.contains("503")) && CONNS.isEmpty() : staleRes;

        System.out.println("PASS OrchestratorSubagent409Test: mixed->official, dual->custom-executor, same->direct, conflicts & empty->409, deleted->fail-closed");
    }
}
