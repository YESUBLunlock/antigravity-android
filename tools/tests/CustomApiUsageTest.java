package com.agy.core;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline unit tests for CustomApiUsage (New API token quota query).
 * Uses only synthetic mock HTTP responses; never accesses real accounts or keys.
 */
public final class CustomApiUsageTest {

    private static final List<MockConn> RECORDED = new ArrayList<>();
    private static MockResponder RESPONDER = url -> new MockResp(200, "{}", null);

    @FunctionalInterface
    interface MockResponder {
        MockResp respond(URL url) throws IOException;
    }

    static final class MockResp {
        final int code;
        final String body;
        final String location;
        MockResp(int code, String body, String location) {
            this.code = code;
            this.body = body;
            this.location = location;
        }
    }

    static final class MockConn extends HttpURLConnection {
        final Map<String, String> reqHeaders = new HashMap<>();
        MockResp resp;
        boolean disconnected;

        MockConn(URL u) {
            super(u);
        }

        @Override
        public void setRequestProperty(String key, String value) {
            reqHeaders.put(key, value);
        }

        @Override
        public String getRequestProperty(String key) {
            return reqHeaders.get(key);
        }

        @Override
        public void connect() throws IOException {
            if (resp == null) resp = RESPONDER.respond(url);
        }

        @Override
        public int getResponseCode() throws IOException {
            connect();
            return resp.code;
        }

        @Override
        public String getHeaderField(String name) {
            if ("Location".equalsIgnoreCase(name) && resp != null) return resp.location;
            return null;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            connect();
            if (resp.code >= 400) throw new IOException("HTTP " + resp.code);
            return new ByteArrayInputStream(resp.body.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public InputStream getErrorStream() {
            return resp != null && resp.body != null
                    ? new ByteArrayInputStream(resp.body.getBytes(StandardCharsets.UTF_8))
                    : null;
        }

        @Override
        public void disconnect() {
            disconnected = true;
        }

        @Override
        public boolean usingProxy() {
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(proto -> new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) {
                MockConn c = new MockConn(u);
                RECORDED.add(c);
                return c;
            }
        });

        testEndpointNormalizationAndValidation();
        testSameOriginNoSlashRedirect();
        testParseWhitelistAndEdgeCases();
        testFetchIsolationRetryAndSanitization();
        System.out.println("PASS CustomApiUsageTest: endpoint, redirect guard, parse whitelist, zero/negative/unlimited/account, fetch isolation");
    }

    private static void testEndpointNormalizationAndValidation() throws Exception {
        assert "https://relay.example/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example"));
        assert "https://relay.example/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/v1"));
        assert "https://relay.example/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/v1/"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1/chat/completions"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1/responses"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1/images/generations"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1/images/edits"));
        assert "https://relay.example/sub/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example/sub/v1/messages"));
        assert "https://relay.example:8443/gw/api/usage/token/".equals(CustomApiUsage.endpoint("https://relay.example:8443/gw/v1"));
        assert "https://relay.example/sub/api/status".equals(CustomApiUsage.statusEndpoint("https://relay.example/sub/v1/chat/completions"));
        assert "https://relay.example/api/status".equals(CustomApiUsage.statusEndpoint("https://relay.example/api/status"));
        assert CustomApiUsage.statusEndpoint("https://api.openai.com/v1") == null;

        assert CustomApiUsage.parseQuotaPerUnit(new JSONObject("{\"success\":true,\"data\":{\"quota_per_unit\":500000}}")).longValue() == 500000L;
        assert CustomApiUsage.parseQuotaPerUnit(new JSONObject("{\"success\":true,\"data\":{\"quota_per_unit\":0}}")) == null;
        assert CustomApiUsage.parseQuotaPerUnit(new JSONObject("{\"success\":true,\"data\":{\"quota_per_unit\":-10}}")) == null;
        assert CustomApiUsage.parseQuotaPerUnit(new JSONObject("{\"success\":true,\"data\":{\"quota_per_unit\":\"500000\"}}")) == null;

        String[] rejected = new String[]{
                null, "", "   ",
                "http://relay.example/v1",
                "https://api.openai.com/v1",
                "https://API.OPENAI.COM/v1/responses",
                "https://user:pass@relay.example/v1",
                "https://relay.example/v1?foo=bar",
                "https://relay.example/v1#frag",
                "https://relay.example/a/../b/v1",
                "https://relay.example/a//b/v1",
                "https://relay.example/a%2fb/v1",
                "https://relay.example/a%2eb/v1",
                "file:///etc/hosts"
        };
        for (String bad : rejected) {
            assert CustomApiUsage.endpoint(bad) == null : "Should reject URL: " + bad;
        }
    }

    private static void testSameOriginNoSlashRedirect() {
        String base = "https://relay.example/sub/api/usage/token/";
        assert CustomApiUsage.isSameOriginNoSlashRedirect(base, "https://relay.example/sub/api/usage/token");
        assert CustomApiUsage.isSameOriginNoSlashRedirect(base, "/sub/api/usage/token");
        assert !CustomApiUsage.isSameOriginNoSlashRedirect(base, "https://evil.example/sub/api/usage/token");
        assert !CustomApiUsage.isSameOriginNoSlashRedirect(base, "http://relay.example/sub/api/usage/token");
        assert !CustomApiUsage.isSameOriginNoSlashRedirect(base, "https://relay.example:8443/sub/api/usage/token");
        assert !CustomApiUsage.isSameOriginNoSlashRedirect(base, "https://relay.example/other");
        assert !CustomApiUsage.isSameOriginNoSlashRedirect(base, "https://relay.example/sub/api/usage/token?x=1");
    }

    private static void testParseWhitelistAndEdgeCases() throws Exception {
        // 1. Standard New API response with token + optional user_quota + fields that must be stripped
        JSONObject full = CustomApiUsage.parse(new JSONObject("{"
                + "\"code\":true,\"message\":\"ok-secret-msg\","
                + "\"data\":{"
                + "  \"object\":\"token_usage\","
                + "  \"name\":\"Private Key Name\","
                + "  \"total_granted\":1000000,"
                + "  \"total_used\":12345,"
                + "  \"total_available\":987655,"
                + "  \"unlimited_quota\":false,"
                + "  \"expires_at\":1800000000,"
                + "  \"model_limits\":{\"gpt-4o\":true},"
                + "  \"user_quota\":{\"total_available\":5000000,\"total_used\":250000}"
                + "}}"));
        assert full.getBoolean("ok") && !full.getBoolean("fetching") : full;
        assert "newapi".equals(full.getString("source")) && "quota".equals(full.getString("unit")) : full;
        assert !full.getBoolean("unlimitedToken") : full;
        assert full.getLong("tokenAvailable") == 987655L : full;
        assert full.getLong("tokenUsed") == 12345L : full;
        assert full.getLong("tokenGranted") == 1000000L : full;
        assert full.getLong("expiresAt") == 1800000000L : full;
        assert full.getLong("accountAvailable") == 5000000L : full;
        assert full.getLong("accountUsed") == 250000L : full;
        assert !full.toString().contains("Private Key Name") && !full.toString().contains("ok-secret-msg")
                && !full.toString().contains("model_limits") : full;

        // 2. Unlimited token with finite account balance (account must NOT be treated as unlimited)
        JSONObject unlimited = CustomApiUsage.parse(new JSONObject("{"
                + "\"success\":true,"
                + "\"data\":{\"object\":\"token_usage\",\"unlimited_quota\":true,\"total_used\":4200,\"user_quota\":{\"total_available\":10000,\"total_used\":8000}}}"));
        assert unlimited.getBoolean("ok") && unlimited.getBoolean("unlimitedToken") : unlimited;
        assert !unlimited.has("tokenAvailable") : "Missing tokenAvailable must not default to 0: " + unlimited;
        assert unlimited.getLong("tokenUsed") == 4200L : unlimited;
        assert unlimited.getLong("accountAvailable") == 10000L : unlimited;

        // 3. Zero and negative balances preserved; expires_at=0 omitted
        JSONObject zeroNeg = CustomApiUsage.parse(new JSONObject("{"
                + "\"code\":true,"
                + "\"data\":{\"total_available\":0,\"total_used\":500,\"unlimited_quota\":false,\"expires_at\":0,\"user_quota\":{\"total_available\":-120}}}"));
        assert zeroNeg.getBoolean("ok") : zeroNeg;
        assert zeroNeg.getLong("tokenAvailable") == 0L : zeroNeg;
        assert zeroNeg.getLong("accountAvailable") == -120L : zeroNeg;
        assert !zeroNeg.has("expiresAt") : zeroNeg;
        assert !zeroNeg.has("accountUsed") : zeroNeg;

        // 4. Malformed / rejected payloads
        String[] badPayloads = new String[]{
                "{\"code\":false,\"data\":{\"total_available\":10}}",
                "{\"code\":true}",
                "{\"code\":true,\"data\":{\"object\":\"other\",\"total_available\":10}}",
                "{\"code\":true,\"data\":{\"total_available\":\"100\"}}",
                "{\"code\":true,\"data\":{\"unlimited_quota\":false}}",
                "{\"code\":true,\"data\":{\"total_available\":10,\"user_quota\":{\"total_available\":\"bad\"}}}"
        };
        for (String bp : badPayloads) {
            JSONObject r = CustomApiUsage.parse(new JSONObject(bp));
            assert !r.getBoolean("ok") : "Should fail parse: " + bp + " -> " + r;
        }
    }

    private static void testFetchIsolationRetryAndSanitization() throws Exception {
        Context ctx = new Context();
        CustomApiPrefs.reset(ctx);

        // Disabled provider -> provider_unavailable, zero HTTP calls
        String disabledId = CustomApiPrefs.saveProvider(ctx, new JSONObject(
                "{name:'Disabled',enabled:false,protocol:'openai',baseUrl:'https://relay.example/v1',apiKey:'sk-1'}").toString()).getString("id");
        RECORDED.clear();
        assert "provider_unavailable".equals(new JSONObject(CustomApiUsage.fetch(ctx, disabledId)).getString("errorCode"));
        assert RECORDED.isEmpty();

        // ChatGPT OAuth provider -> unsupported, zero HTTP calls
        String cgId = CustomApiPrefs.saveProvider(ctx, new JSONObject(
                "{name:'ChatGPT',enabled:true,protocol:'chatgpt',baseUrl:'https://api.openai.com/v1'}").toString()).getString("id");
        RECORDED.clear();
        assert "unsupported".equals(new JSONObject(CustomApiUsage.fetch(ctx, cgId)).getString("errorCode"));
        assert RECORDED.isEmpty();

        // Official api.openai.com provider -> unsupported, zero HTTP calls
        String oaiId = CustomApiPrefs.saveProvider(ctx, new JSONObject(
                "{name:'OpenAI',enabled:true,protocol:'openai',baseUrl:'https://api.openai.com/v1',apiKey:'sk-oai'}").toString()).getString("id");
        RECORDED.clear();
        assert "unsupported".equals(new JSONObject(CustomApiUsage.fetch(ctx, oaiId)).getString("errorCode"));
        assert RECORDED.isEmpty();

        // Missing API key -> missing_api_key, zero HTTP calls
        String noKeyId = CustomApiPrefs.saveProvider(ctx, new JSONObject(
                "{name:'NoKey',enabled:true,protocol:'openai',baseUrl:'https://relay.example/v1',apiKey:''}").toString()).getString("id");
        RECORDED.clear();
        assert "missing_api_key".equals(new JSONObject(CustomApiUsage.fetch(ctx, noKeyId)).getString("errorCode"));
        assert RECORDED.isEmpty();

        // Valid provider with Bearer prefix -> strips duplicate Bearer, handles 404 -> no-slash retry,
        // and fetches unauthenticated /api/status quota_per_unit without sending Authorization header!
        String relayId = CustomApiPrefs.saveProvider(ctx, new JSONObject(
                "{name:'Relay',enabled:true,protocol:'openai',baseUrl:'https://relay.example/proxy/v1/chat/completions',apiKey:'Bearer sk-mock-secret'}").toString()).getString("id");
        RECORDED.clear();
        RESPONDER = u -> {
            if (u.getPath().endsWith("/api/status")) {
                return new MockResp(200, "{\"success\":true,\"data\":{\"quota_per_unit\":500000}}", null);
            }
            return u.getPath().endsWith("/")
                    ? new MockResp(404, "not found", null)
                    : new MockResp(200, "{\"code\":true,\"data\":{\"object\":\"token_usage\",\"total_available\":777,\"total_used\":23,\"unlimited_quota\":false}}", null);
        };
        JSONObject retryRes = new JSONObject(CustomApiUsage.fetch(ctx, relayId));
        assert retryRes.getBoolean("ok") && retryRes.getLong("tokenAvailable") == 777L : retryRes;
        assert retryRes.getLong("quotaPerUnit") == 500000L : retryRes;
        assert RECORDED.size() == 3 : RECORDED.size();
        assert "https://relay.example/proxy/api/usage/token/".equals(RECORDED.get(0).getURL().toString());
        assert "https://relay.example/proxy/api/usage/token".equals(RECORDED.get(1).getURL().toString());
        assert "https://relay.example/proxy/api/status".equals(RECORDED.get(2).getURL().toString());
        assert "Bearer sk-mock-secret".equals(RECORDED.get(0).getRequestProperty("Authorization"));
        assert RECORDED.get(2).getRequestProperty("Authorization") == null : "/api/status must be unauthenticated";
        assert !RECORDED.get(0).getInstanceFollowRedirects() && !RECORDED.get(0).getUseCaches();
        assert RECORDED.get(0).disconnected && RECORDED.get(1).disconnected && RECORDED.get(2).disconnected;

        // Same-origin no-slash 301 redirect retries once and succeeds; /api/status failure is non-fatal
        RECORDED.clear();
        RESPONDER = u -> {
            if (u.getPath().endsWith("/api/status")) return new MockResp(404, "no status", null);
            return u.getPath().endsWith("/")
                    ? new MockResp(301, "", "/proxy/api/usage/token")
                    : new MockResp(200, "{\"code\":true,\"data\":{\"total_available\":100,\"unlimited_quota\":false}}", null);
        };
        JSONObject noStatusRes = new JSONObject(CustomApiUsage.fetch(ctx, relayId));
        assert noStatusRes.getLong("tokenAvailable") == 100L && !noStatusRes.has("quotaPerUnit") : noStatusRes;
        assert RECORDED.size() == 3;

        // Cross-origin 302 redirect is NEVER followed
        RECORDED.clear();
        RESPONDER = u -> new MockResp(302, "", "https://attacker.example/steal");
        JSONObject redir = new JSONObject(CustomApiUsage.fetch(ctx, relayId));
        assert !redir.getBoolean("ok") && "unsupported".equals(redir.getString("errorCode")) : redir;
        assert RECORDED.size() == 1 : "Cross-origin redirect must not retry";

        // 401/403 -> auth_failed, 429 -> rate_limited, 500 -> upstream_error without leaking raw body/secret
        RESPONDER = u -> new MockResp(401, "bad key sk-mock-secret", null);
        String authStr = CustomApiUsage.fetch(ctx, relayId);
        assert "auth_failed".equals(new JSONObject(authStr).getString("errorCode")) && !authStr.contains("sk-mock-secret");

        RESPONDER = u -> new MockResp(429, "slow down", null);
        assert "rate_limited".equals(new JSONObject(CustomApiUsage.fetch(ctx, relayId)).getString("errorCode"));

        RESPONDER = u -> new MockResp(500, "internal trace sk-mock-secret", null);
        String err500 = CustomApiUsage.fetch(ctx, relayId);
        assert "upstream_error".equals(new JSONObject(err500).getString("errorCode")) && !err500.contains("sk-mock-secret") && !err500.contains("internal trace");

        // Oversized (>64KB) response rejected
        StringBuilder huge = new StringBuilder(70000);
        huge.append("{\"code\":true,\"data\":{\"total_available\":1,\"pad\":\"");
        for (int i = 0; i < 66000; i++) huge.append('a');
        huge.append("\"}}");
        RESPONDER = u -> new MockResp(200, huge.toString(), null);
        assert "malformed_response".equals(new JSONObject(CustomApiUsage.fetch(ctx, relayId)).getString("errorCode"));
    }
}
