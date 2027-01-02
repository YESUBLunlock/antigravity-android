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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Offline regression tests for OpenAI Chat/Responses HTTP 400 recovery (e.g. gpt-6.2, gpt-6.1sol),
 * tool_call_id length normalization, long-conversation tool pairing repair, and schema sanitization.
 */
public final class OpenAiCompat400Test {
    private static final List<MockConn> CONNS = new ArrayList<>();
    private static final Deque<MockReply> REPLIES = new ArrayDeque<>();

    static final class MockReply {
        final int code;
        final String body;

        MockReply(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    static final class MockConn extends HttpURLConnection {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final Map<String, String> headers = new LinkedHashMap<>();
        final MockReply reply;

        MockConn(URL u) {
            super(u);
            this.reply = REPLIES.isEmpty()
                    ? new MockReply(200, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}")
                    : REPLIES.removeFirst();
            CONNS.add(this);
        }

        @Override public void setRequestProperty(String k, String v) { headers.put(k, v); }
        @Override public String getRequestProperty(String k) { return headers.get(k); }
        @Override public void connect() { }
        @Override public void disconnect() { }
        @Override public boolean usingProxy() { return false; }
        @Override public OutputStream getOutputStream() { return bytes; }
        @Override public int getResponseCode() { return reply.code; }
        @Override public String getContentType() { return "application/json"; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream(reply.body.getBytes(StandardCharsets.UTF_8));
        }
        @Override public InputStream getErrorStream() {
            return new ByteArrayInputStream(reply.body.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(proto -> new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new MockConn(url);
            }
        });

        testSchemaAndLongHistoryRepair();
        testResponsesPairingRepair();
        testOpenAiChat400CompatRetry();
        testOpenAiChat400FallbackToResponses();
        testOpenAiResponses400CompatRetry();
        testUnexpectedUpstreamResponsesAsErrors();

        System.out.println("PASS OpenAiCompat400Test: 400 compat retry (gpt-6.2/6.1sol), Responses fallback, <=40 char call_id, tool pairing & interleaved image repair, schema cleanup, unexpected response passthrough errors");
    }

    private static void testSchemaAndLongHistoryRepair() throws Exception {
        String longId = "call_very_long_identifier_exceeding_forty_characters_1234567890_abcdef";
        assert longId.length() > 40;

        JSONObject geminiReq = new JSONObject();
        geminiReq.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", "sys"))));

        JSONArray contents = new JSONArray();
        // 1. Orphaned functionResponse at start (e.g. after context compaction dropped earlier assistant call)
        contents.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("name", "old_tool").put("id", "orphan_call_1")
                        .put("response", new JSONObject().put("result", "stale"))))));
        // 2. Empty assistant turn (must be dropped)
        contents.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("text", ""))));
        // 3. Assistant turn with two tool_calls (one with >40 char ID, one cancelled/unanswered later)
        contents.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("functionCall", new JSONObject()
                        .put("id", longId).put("name", "screenshot").put("args", new JSONObject())))
                .put(new JSONObject().put("functionCall", new JSONObject()
                        .put("id", "call_second").put("name", "read_file").put("args", new JSONObject())))));
        // 4. First tool response arrives WITH an inline image (which generates a user image attachment!)
        contents.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("id", longId).put("name", "screenshot")
                        .put("response", new JSONObject()
                                .put("result", "captured")
                                .put("inlineData", new JSONObject()
                                        .put("mimeType", "image/png")
                                        .put("data", "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")))))));
        // 5. Second tool response arrives in a SEPARATE turn!
        contents.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("id", "call_second").put("name", "read_file")
                        .put("response", new JSONObject().put("result", "file text"))))));
        // 6. Another assistant tool_call that gets cancelled/unanswered before a new user prompt
        contents.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("functionCall", new JSONObject()
                        .put("id", "call_cancelled").put("name", "run_cmd").put("args", new JSONObject())))));
        contents.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("text", "never mind, continue"))));

        geminiReq.put("contents", contents);

        // Gemini-only schema keywords (nullable, propertyOrdering, behavior) must be stripped
        geminiReq.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations",
                new JSONArray().put(new JSONObject()
                        .put("name", "t1")
                        .put("parameters", new JSONObject()
                                .put("type", "OBJECT")
                                .put("nullable", true)
                                .put("propertyOrdering", new JSONArray().put("a"))
                                .put("behavior", "NON_BLOCKING")
                                .put("properties", new JSONObject()
                                        .put("a", new JSONObject().put("type", "STRING").put("nullable", true))))))));

        JSONObject built = CustomApiProxyServer.buildOpenAiChatRequest(geminiReq, "gpt-6.1sol", "high", false);
        JSONObject params = built.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getJSONObject("parameters");
        assert !params.has("nullable") && !params.has("propertyOrdering") && !params.has("behavior") : params.toString();
        assert !params.getJSONObject("properties").getJSONObject("a").has("nullable") : params.toString();

        JSONArray msgs = built.getJSONArray("messages");
        // Verify invariants across entire sequence:
        //  - Every tool_call_id <= 40 chars
        //  - No orphaned role="tool"
        //  - Every assistant.tool_calls is IMMEDIATELY followed by role="tool" for ALL its IDs before any user/assistant msg
        //  - Empty assistant turn was dropped
        int idx = 0;
        assert "system".equals(msgs.getJSONObject(idx++).getString("role"));
        // Orphaned tool result converted to user note
        assert "user".equals(msgs.getJSONObject(idx).getString("role"));
        assert msgs.getJSONObject(idx++).getString("content").contains("[previous tool output]");
        // Assistant with 2 tool calls
        JSONObject asst1 = msgs.getJSONObject(idx++);
        assert "assistant".equals(asst1.getString("role"));
        JSONArray tcs1 = asst1.getJSONArray("tool_calls");
        assert tcs1.length() == 2;
        String shortId = tcs1.getJSONObject(0).getString("id");
        assert shortId.length() <= 40 && !shortId.equals(longId) : shortId;
        assert "call_second".equals(tcs1.getJSONObject(1).getString("id"));
        // Both tool replies MUST be contiguous BEFORE the deferred user image message!
        JSONObject tool1 = msgs.getJSONObject(idx++);
        assert "tool".equals(tool1.getString("role")) && shortId.equals(tool1.getString("tool_call_id")) : msgs.toString();
        JSONObject tool2 = msgs.getJSONObject(idx++);
        assert "tool".equals(tool2.getString("role")) && "call_second".equals(tool2.getString("tool_call_id")) : msgs.toString();
        // Deferred user image attachment comes right after both tool messages
        JSONObject imgUser = msgs.getJSONObject(idx++);
        assert "user".equals(imgUser.getString("role")) && imgUser.optJSONArray("content") != null : imgUser.toString();
        // Cancelled tool_call gets synthesized role="tool" before user prompt
        JSONObject asst2 = msgs.getJSONObject(idx++);
        assert "assistant".equals(asst2.getString("role")) && asst2.getJSONArray("tool_calls").length() == 1;
        JSONObject synthTool = msgs.getJSONObject(idx++);
        assert "tool".equals(synthTool.getString("role")) && "call_cancelled".equals(synthTool.getString("tool_call_id"));
        JSONObject finalUser = msgs.getJSONObject(idx++);
        assert "user".equals(finalUser.getString("role")) && "never mind, continue".equals(finalUser.getString("content"));
        assert idx == msgs.length() : "Expected " + idx + " messages, got " + msgs.length();
    }

    private static void testResponsesPairingRepair() throws Exception {
        String longId = "resp_call_id_that_is_definitely_longer_than_forty_characters_9876543210";
        JSONObject req = new JSONObject();
        JSONArray contents = new JSONArray();
        // Orphaned output
        contents.put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                .put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("id", "orphan_resp").put("name", "old").put("response", new JSONObject().put("ok", true))))));
        // Unanswered call with >40 char ID
        contents.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("functionCall", new JSONObject()
                        .put("id", longId).put("name", "toolA").put("args", new JSONObject())))));
        contents.put(new JSONObject().put("role", "model").put("parts", new JSONArray()
                .put(new JSONObject().put("text", "continuing"))));
        req.put("contents", contents);

        JSONObject built = CustomApiProxyServer.buildOpenAiResponsesRequest(req, "gpt-6.2", "high", false);
        JSONArray input = built.getJSONArray("input");
        assert "user".equals(input.getJSONObject(0).optString("role")) : input.toString();
        assert "function_call".equals(input.getJSONObject(1).optString("type"));
        String cid = input.getJSONObject(1).getString("call_id");
        assert cid.length() <= 40 : cid;
        assert "function_call_output".equals(input.getJSONObject(2).optString("type"))
                && cid.equals(input.getJSONObject(2).getString("call_id")) : input.toString();
        assert "assistant".equals(input.getJSONObject(3).optString("role"));
    }

    private static void testOpenAiChat400CompatRetry() throws Exception {
        Context ctx = new Context();
        CustomApiPrefs.reset(ctx);
        CustomApiRoutes.clear();
        CustomApiProxyServer proxy = new CustomApiProxyServer(ctx);
        Method handleOpenAiChat = CustomApiProxyServer.class.getDeclaredMethod(
                "handleOpenAiChat", JSONObject.class, String.class, String.class,
                String.class, String.class, boolean.class, boolean.class, OutputStream.class);
        handleOpenAiChat.setAccessible(true);

        JSONObject geminiReq = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", "hi")))))
                .put("generationConfig", new JSONObject().put("maxOutputTokens", 65536))
                .put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations",
                        new JSONArray().put(new JSONObject().put("name", "ping")))))
                .put("toolConfig", new JSONObject().put("functionCallingConfig", new JSONObject().put("mode", "ANY")));

        // 1. First request returns New API generic 400; retry strips reasoning_effort/max_completion_tokens/tool_choice and succeeds!
        CONNS.clear();
        REPLIES.clear();
        REPLIES.add(new MockReply(400, "{\"error\":{\"message\":\"The upstream service rejected the request.\",\"type\":\"upstream_error\",\"code\":\"bad_response_status_code\"}}"));
        REPLIES.add(new MockReply(200, "{\"choices\":[{\"message\":{\"content\":\"recovered\"}}]}"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        handleOpenAiChat.invoke(proxy, geminiReq, "https://relay.example/v1", "sk-test", "gpt-6.1sol", "high", false, false, out);
        String resp1 = out.toString(StandardCharsets.UTF_8);
        assert resp1.contains("200 OK") && resp1.contains("recovered") : resp1;
        assert CONNS.size() == 2 : CONNS.size();
        JSONObject firstBody = new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8));
        JSONObject secondBody = new JSONObject(CONNS.get(1).bytes.toString(StandardCharsets.UTF_8));
        assert firstBody.has("reasoning_effort") && firstBody.has("max_completion_tokens") && firstBody.has("tool_choice") : firstBody.toString();
        assert !secondBody.has("reasoning_effort") && !secondBody.has("max_completion_tokens") && !secondBody.has("tool_choice") : secondBody.toString();

        // 2. If second attempt ALSO returns 400, stops after 1 retry (no infinite loop!)
        CONNS.clear();
        REPLIES.clear();
        REPLIES.add(new MockReply(400, "{\"error\":{\"message\":\"bad 1\"}}"));
        REPLIES.add(new MockReply(400, "{\"error\":{\"message\":\"bad 2\"}}"));
        ByteArrayOutputStream out2 = new ByteArrayOutputStream();
        handleOpenAiChat.invoke(proxy, geminiReq, "https://relay.example/v1", "sk-test", "gpt-6.2", "high", false, false, out2);
        String resp2 = out2.toString(StandardCharsets.UTF_8);
        assert resp2.contains("400 Bad Request") && resp2.contains("bad 2") && CONNS.size() == 2 : resp2;
    }

    private static void testOpenAiChat400FallbackToResponses() throws Exception {
        Context ctx = new Context();
        CustomApiProxyServer proxy = new CustomApiProxyServer(ctx);
        Method handleOpenAiChat = CustomApiProxyServer.class.getDeclaredMethod(
                "handleOpenAiChat", JSONObject.class, String.class, String.class,
                String.class, String.class, boolean.class, boolean.class, OutputStream.class);
        handleOpenAiChat.setAccessible(true);

        JSONObject geminiReq = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", "hi")))));

        CONNS.clear();
        REPLIES.clear();
        REPLIES.add(new MockReply(400, "{\"error\":{\"message\":\"This model is only supported in v1/responses.\"}}"));
        REPLIES.add(new MockReply(200, "{\"id\":\"resp_1\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"via responses\"}]}]}"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        handleOpenAiChat.invoke(proxy, geminiReq, "https://relay.example/v1", "sk-test", "gpt-6.2", "auto", false, false, out);
        String resp = out.toString(StandardCharsets.UTF_8);
        assert resp.contains("200 OK") && resp.contains("via responses") : resp;
        assert CONNS.size() == 2 && CONNS.get(1).getURL().getPath().endsWith("/responses") : CONNS.get(1).getURL();
    }

    private static void testOpenAiResponses400CompatRetry() throws Exception {
        Context ctx = new Context();
        CustomApiProxyServer proxy = new CustomApiProxyServer(ctx);
        Method handleOpenAiResponses = CustomApiProxyServer.class.getDeclaredMethod(
                "handleOpenAiResponses", JSONObject.class, String.class, String.class,
                String.class, String.class, boolean.class, boolean.class, OutputStream.class);
        handleOpenAiResponses.setAccessible(true);

        JSONObject geminiReq = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", "hi")))))
                .put("generationConfig", new JSONObject().put("maxOutputTokens", 65536));

        CONNS.clear();
        REPLIES.clear();
        REPLIES.add(new MockReply(400, "{\"error\":{\"message\":\"The upstream service rejected the request.\"}}"));
        REPLIES.add(new MockReply(200, "{\"id\":\"resp_2\",\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"resp recovered\"}]}]}"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        handleOpenAiResponses.invoke(proxy, geminiReq, "https://relay.example/v1", "sk-test", "gpt-6.1sol", "high", false, false, out);
        String resp = out.toString(StandardCharsets.UTF_8);
        assert resp.contains("200 OK") && resp.contains("resp recovered") && CONNS.size() == 2 : resp;
        JSONObject firstBody = new JSONObject(CONNS.get(0).bytes.toString(StandardCharsets.UTF_8));
        JSONObject secondBody = new JSONObject(CONNS.get(1).bytes.toString(StandardCharsets.UTF_8));
        assert firstBody.has("reasoning") && firstBody.has("max_output_tokens");
        assert !secondBody.has("reasoning") && !secondBody.has("max_output_tokens");
    }

    private static void testUnexpectedUpstreamResponsesAsErrors() throws Exception {
        // 1. OpenAI Chat SSE returning raw HTML -> surfaced in copyable SSE error with raw body
        ByteArrayOutputStream out1 = new ByteArrayOutputStream();
        CustomApiProxyServer.streamOpenAiChatToGemini(
                new ByteArrayInputStream("<html><body>Cloudflare 524 Timeout</body></html>\n".getBytes(StandardCharsets.UTF_8)),
                false, out1);
        String s1 = out1.toString(StandardCharsets.UTF_8);
        assert s1.contains("\"error\"") && s1.contains("Raw upstream response:") && s1.contains("Cloudflare 524 Timeout") : s1;

        // 2. OpenAI Chat SSE returning unexpected JSON object without choices -> surfaced as error with raw JSON
        ByteArrayOutputStream out2 = new ByteArrayOutputStream();
        CustomApiProxyServer.streamOpenAiChatToGemini(
                new ByteArrayInputStream("{\"code\":10001,\"msg\":\"custom relay notice\"}\n".getBytes(StandardCharsets.UTF_8)),
                false, out2);
        String s2 = out2.toString(StandardCharsets.UTF_8);
        assert s2.contains("\"error\"") && s2.contains("Raw upstream response:") && s2.contains("custom relay notice") : s2;

        // 3. OpenAI Responses SSE returning raw non-SSE text -> surfaced as error with raw body
        ByteArrayOutputStream out3 = new ByteArrayOutputStream();
        CustomApiProxyServer.streamOpenAiResponsesToGemini(
                new ByteArrayInputStream("plain text unexpected response from gateway\n".getBytes(StandardCharsets.UTF_8)),
                false, out3);
        String s3 = out3.toString(StandardCharsets.UTF_8);
        assert s3.contains("\"error\"") && s3.contains("Raw upstream response:") && s3.contains("plain text unexpected response") : s3;

        // 4. Anthropic SSE returning raw unexpected HTML -> surfaced as error with raw body
        ByteArrayOutputStream out4 = new ByteArrayOutputStream();
        CustomApiProxyServer.streamAnthropicToGemini(
                new ByteArrayInputStream("<div>Unexpected Anthropic Gateway Error</div>\n".getBytes(StandardCharsets.UTF_8)),
                false, out4);
        String s4 = out4.toString(StandardCharsets.UTF_8);
        assert s4.contains("\"error\"") && s4.contains("Raw upstream response:") && s4.contains("Unexpected Anthropic Gateway Error") : s4;

        // 5. Non-streaming OpenAI Chat HTTP 200 returning non-JSON plain text -> 502 error with raw body
        Context ctx = new Context();
        CustomApiProxyServer proxy = new CustomApiProxyServer(ctx);
        Method handleOpenAiChat = CustomApiProxyServer.class.getDeclaredMethod(
                "handleOpenAiChat", JSONObject.class, String.class, String.class,
                String.class, String.class, boolean.class, boolean.class, OutputStream.class);
        handleOpenAiChat.setAccessible(true);
        CONNS.clear();
        REPLIES.clear();
        REPLIES.add(new MockReply(200, "RAW_GATEWAY_MESSAGE_999"));
        ByteArrayOutputStream out5 = new ByteArrayOutputStream();
        JSONObject req = new JSONObject().put("contents", new JSONArray().put(new JSONObject()
                .put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", "hi")))));
        handleOpenAiChat.invoke(proxy, req, "https://relay.example/v1", "sk-test", "gpt-6.2", "auto", false, false, out5);
        String s5 = out5.toString(StandardCharsets.UTF_8);
        assert s5.contains("502 Bad Gateway") && s5.contains("Raw upstream response:") && s5.contains("RAW_GATEWAY_MESSAGE_999") : s5;
    }
}
