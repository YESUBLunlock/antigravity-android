package com.agy.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

/**
 * Offline regression tests for GPT / ChatGPT OAuth / OpenAI Responses / OpenAI Chat
 * image generation and multimodal tool-calling compatibility.
 */
public final class GptToolImageCompatTest {

    // Fixed 1x1 transparent PNG base64 fixture (no real user media or credentials).
    private static final String PNG_B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=";
    private static final String JPEG_B64 = "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAgGBgcGBQg=";
    private static final String WEBP_B64 = "UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAfQ//73v/+BiOh/AAA=";

    public static void main(String[] args) throws Exception {
        testFunctionDeclarationAndParallelCallIdMatching();
        testMultimodalFunctionResponseRoundTrip();
        testResponsesImageAndToolOutputConversion();
        testResponsesAndChatGptSseStreaming();
        testBuiltInImageGenerationToolAndChatGptAdditionalTools();
        testDedicatedOpenAiImagesApiAndFallback();
        testOpenAiPromptCacheKeyStability();
        testChatGptIncrementalStreamingAndFastPassthroughHelpers();
        testMaybeGunzipRequestBodyAndReasoningSummary();
        testQualifiedSummaryRetryAndTerminalStreams();
        System.out.println("PASS GptToolImageCompatTest: schemas, multimodal functionResponse, image_generation_call, SSE dedup/EOF, additional_tools, images API, prompt_cache_key, incremental TTFT, gzip/coding, reasoning.summary, terminal streams");
    }

    private static void testFunctionDeclarationAndParallelCallIdMatching() throws Exception {
        JSONObject req = new JSONObject("{"
                + "\"contents\":["
                + "  {\"role\":\"user\",\"parts\":[{\"text\":\"Generate two variants\"}]},"
                + "  {\"role\":\"model\",\"parts\":["
                + "    {\"functionCall\":{\"name\":\"generate_image\",\"args\":{\"prompt\":\"red cat\",\"options\":{\"size\":\"1024x1024\"}}}},"
                + "    {\"functionCall\":{\"name\":\"generate_image\",\"args\":{\"prompt\":\"blue dog\",\"options\":{\"size\":\"1024x1536\"}}}}"
                + "  ]},"
                + "  {\"role\":\"user\",\"parts\":["
                + "    {\"functionResponse\":{\"name\":\"generate_image\",\"response\":{\"status\":\"ok\",\"index\":1}}},"
                + "    {\"functionResponse\":{\"name\":\"generate_image\",\"response\":{\"status\":\"ok\",\"index\":2}}}"
                + "  ]}"
                + "],"
                + "\"tools\":[{\"functionDeclarations\":[{"
                + "  \"name\":\"generate_image\","
                + "  \"description\":\"Generate an image\","
                + "  \"parameters\":{"
                + "    \"type\":6,"
                + "    \"required\":[\"prompt\"],"
                + "    \"properties\":{"
                + "      \"prompt\":{\"type\":1},"
                + "      \"options\":{\"type\":6,\"properties\":{\"size\":{\"type\":1},\"count\":{\"type\":3}}}"
                + "    }"
                + "  }"
                + "}]}]"
                + "}");

        // Responses API
        JSONObject resp = CustomApiProxyServer.buildOpenAiResponsesRequest(req, "gpt-test", "high", true);
        JSONObject params = resp.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters");
        assert "object".equals(params.getString("type")) : params;
        assert "integer".equals(params.getJSONObject("properties").getJSONObject("options")
                .getJSONObject("properties").getJSONObject("count").getString("type")) : params;

        JSONArray input = resp.getJSONArray("input");
        List<String> callIds = new ArrayList<>();
        List<String> outputIds = new ArrayList<>();
        for (int i = 0; i < input.length(); i++) {
            JSONObject item = input.getJSONObject(i);
            if ("function_call".equals(item.optString("type"))) {
                callIds.add(item.getString("call_id"));
            } else if ("function_call_output".equals(item.optString("type"))) {
                outputIds.add(item.getString("call_id"));
                // Text-only functionResponse must remain a plain string output.
                assert item.get("output") instanceof String : item;
            }
        }
        assert callIds.size() == 2 && outputIds.size() == 2 : input;
        assert !callIds.get(0).equals(callIds.get(1)) : callIds;
        assert callIds.equals(outputIds) : "FIFO call_id mismatch: " + callIds + " vs " + outputIds;

        // ChatGPT OAuth wraps client function in additional_tools with strict=false
        JSONObject chatGpt = CustomApiProxyServer.buildChatGptRequest(req, "gpt-test", "high");
        assert !chatGpt.has("tools") : chatGpt;
        JSONObject addTools = chatGpt.getJSONArray("input").getJSONObject(0);
        assert "additional_tools".equals(addTools.getString("type")) : addTools;
        assert "developer".equals(addTools.getString("role")) : addTools;
        JSONObject fnDecl = addTools.getJSONArray("tools").getJSONObject(0);
        assert "function".equals(fnDecl.getString("type")) && !fnDecl.getBoolean("strict") : fnDecl;
        assert "generate_image".equals(fnDecl.getString("name")) : fnDecl;

        // OpenAI Chat Completions: text-only functionResponses do NOT emit an extra user message
        JSONObject chat = CustomApiProxyServer.buildOpenAiChatRequest(req, "gpt-test", "high", true);
        JSONArray msgs = chat.getJSONArray("messages");
        // user, assistant(tool_calls), tool#1, tool#2 (no extra trailing user msg)
        assert msgs.length() == 4 : msgs;
        assert "tool".equals(msgs.getJSONObject(2).getString("role")) : msgs;
        assert "tool".equals(msgs.getJSONObject(3).getString("role")) : msgs;
        assert msgs.getJSONObject(2).getString("tool_call_id").equals(callIds.get(0)) : msgs;
        assert msgs.getJSONObject(3).getString("tool_call_id").equals(callIds.get(1)) : msgs;
    }

    private static void testMultimodalFunctionResponseRoundTrip() throws Exception {
        JSONObject req = new JSONObject("{"
                + "\"contents\":["
                + "  {\"role\":\"user\",\"parts\":[{\"text\":\"Draw a cat and check screenshot\"}]},"
                + "  {\"role\":\"model\",\"parts\":["
                + "    {\"functionCall\":{\"id\":\"call_img_1\",\"name\":\"generate_image\",\"args\":{\"prompt\":\"cat\"}}},"
                + "    {\"functionCall\":{\"id\":\"call_img_2\",\"name\":\"take_screenshot\",\"args\":{\"screen\":1}}},"
                + "    {\"functionResponse\":{"
                + "      \"id\":\"call_img_1\","
                + "      \"name\":\"generate_image\","
                + "      \"response\":{\"saved\":true,\"inlineData\":{\"mimeType\":\"image/jpeg\",\"data\":\"" + JPEG_B64 + "\"}},"
                + "      \"parts\":["
                + "        {\"text\":\"Rendered variant A\"},"
                + "        {\"inlineData\":{\"mimeType\":\"image/png\",\"data\":\"" + PNG_B64 + "\"}}"
                + "      ]"
                + "    }},"
                + "    {\"function_response\":{"
                + "      \"id\":\"call_img_2\","
                + "      \"name\":\"take_screenshot\","
                + "      \"response\":{\"ok\":true},"
                + "      \"parts\":["
                + "        {\"inline_data\":{\"mime_type\":\"image/webp\",\"data\":\"" + WEBP_B64 + "\"}},"
                + "        {\"inline_data\":{\"mime_type\":\"image/svg+xml\",\"data\":\"PHN2Zz48L3N2Zz4=\"}},"
                + "        {\"inline_data\":{\"mime_type\":\"image/png\",\"data\":\"not valid base64!!!\"}},"
                + "        {\"file_data\":{\"mime_type\":\"image/png\",\"file_uri\":\"file:///storage/emulated/0/secret.png\"}}"
                + "      ]"
                + "    }}"
                + "  ]}"
                + "]}");

        // 1. Responses API & ChatGPT OAuth: function_call_output.output becomes multimodal array
        JSONObject resp = CustomApiProxyServer.buildOpenAiResponsesRequest(req, "gpt-test", "auto", true);
        JSONArray input = resp.getJSONArray("input");
        JSONObject out1 = null;
        JSONObject out2 = null;
        for (int i = 0; i < input.length(); i++) {
            JSONObject item = input.getJSONObject(i);
            if ("function_call_output".equals(item.optString("type"))) {
                if ("call_img_1".equals(item.optString("call_id"))) out1 = item;
                if ("call_img_2".equals(item.optString("call_id"))) out2 = item;
            }
        }
        assert out1 != null && out2 != null : input;
        JSONArray out1Arr = out1.getJSONArray("output");
        assert out1Arr.length() == 3 : out1Arr; // input_text + jpeg + png
        assert "input_text".equals(out1Arr.getJSONObject(0).getString("type")) : out1Arr;
        String out1Text = out1Arr.getJSONObject(0).getString("text");
        assert out1Text.contains("\"saved\":true") && out1Text.contains("Rendered variant A") : out1Text;
        assert !out1Text.contains(JPEG_B64) && !out1Text.contains(PNG_B64) : "Raw image base64 leaked into text: " + out1Text;
        assert ("data:image/jpeg;base64," + JPEG_B64).equals(out1Arr.getJSONObject(1).getString("image_url")) : out1Arr;
        assert ("data:image/png;base64," + PNG_B64).equals(out1Arr.getJSONObject(2).getString("image_url")) : out1Arr;

        JSONArray out2Arr = out2.getJSONArray("output");
        assert out2Arr.length() == 2 : out2Arr; // input_text (with markers) + webp
        String out2Text = out2Arr.getJSONObject(0).getString("text");
        assert out2Text.contains("[unsupported inline image/svg+xml data]") : out2Text;
        assert out2Text.contains("[invalid inline image/png data]") : out2Text;
        assert out2Text.contains("[unsupported file_data image/png]") : out2Text;
        assert !out2Text.contains("secret.png") : "Local file path leaked: " + out2Text;
        assert !out2Text.contains("PHN2Zz4") : "Unsupported image base64 leaked into text: " + out2Text;
        assert ("data:image/webp;base64," + WEBP_B64).equals(out2Arr.getJSONObject(1).getString("image_url")) : out2Arr;

        // Verify ChatGPT OAuth inherits exact multimodal function_call_output
        JSONObject chatGpt = CustomApiProxyServer.buildChatGptRequest(req, "gpt-test", "auto");
        JSONArray cgInput = chatGpt.getJSONArray("input");
        String cgPngUrl = null, cgWebpUrl = null;
        for (int i = 0; i < cgInput.length(); i++) {
            JSONObject item = cgInput.getJSONObject(i);
            if ("function_call_output".equals(item.optString("type"))) {
                JSONArray arr = item.getJSONArray("output");
                for (int j = 0; j < arr.length(); j++) {
                    String u = arr.getJSONObject(j).optString("image_url", "");
                    if (u.startsWith("data:image/png;base64,")) cgPngUrl = u;
                    if (u.startsWith("data:image/webp;base64,")) cgWebpUrl = u;
                }
            }
        }
        assert ("data:image/png;base64," + PNG_B64).equals(cgPngUrl) : chatGpt;
        assert ("data:image/webp;base64," + WEBP_B64).equals(cgWebpUrl) : chatGpt;

        // 2. OpenAI Chat Completions: all role="tool" messages stay contiguous after tool_calls,
        //    followed by a single role="user" message with image_url attachments.
        JSONObject chat = CustomApiProxyServer.buildOpenAiChatRequest(req, "gpt-test", "auto", true);
        JSONArray msgs = chat.getJSONArray("messages");
        // user, assistant(tool_calls), tool(call_img_1), tool(call_img_2), user(image attachments)
        assert msgs.length() == 5 : msgs;
        assert "assistant".equals(msgs.getJSONObject(1).getString("role")) : msgs;
        assert "tool".equals(msgs.getJSONObject(2).getString("role")) : msgs;
        assert "call_img_1".equals(msgs.getJSONObject(2).getString("tool_call_id")) : msgs;
        assert "tool".equals(msgs.getJSONObject(3).getString("role")) : msgs;
        assert "call_img_2".equals(msgs.getJSONObject(3).getString("tool_call_id")) : msgs;
        assert !msgs.getJSONObject(2).getString("content").contains(PNG_B64) : msgs;
        JSONObject attachUser = msgs.getJSONObject(4);
        assert "user".equals(attachUser.getString("role")) : attachUser;
        JSONArray attachParts = attachUser.getJSONArray("content");
        List<String> attachTexts = new ArrayList<>();
        List<String> attachUrls = new ArrayList<>();
        for (int i = 0; i < attachParts.length(); i++) {
            JSONObject part = attachParts.getJSONObject(i);
            if ("text".equals(part.optString("type"))) attachTexts.add(part.getString("text"));
            if ("image_url".equals(part.optString("type"))) attachUrls.add(part.getJSONObject("image_url").getString("url"));
        }
        String joinedLabels = String.join("\n", attachTexts);
        assert joinedLabels.contains("call_img_1") && joinedLabels.contains("call_img_2") : attachParts;
        assert attachUrls.contains("data:image/jpeg;base64," + JPEG_B64) : attachUrls;
        assert attachUrls.contains("data:image/png;base64," + PNG_B64) : attachUrls;
        assert attachUrls.contains("data:image/webp;base64," + WEBP_B64) : attachUrls;
    }

    private static void testResponsesImageAndToolOutputConversion() throws Exception {
        // 1. Pure image_generation_call (default PNG format)
        JSONObject pureImgResp = new JSONObject("{"
                + "\"status\":\"completed\","
                + "\"output\":[{"
                + "  \"id\":\"ig_1\",\"type\":\"image_generation_call\",\"status\":\"completed\","
                + "  \"result\":\"" + PNG_B64 + "\""
                + "}]"
                + "}");
        JSONArray pureParts = CustomApiProxyServer.openAiResponsesToGemini(pureImgResp)
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        assert pureParts.length() == 1 : pureParts;
        assert !pureParts.getJSONObject(0).has("functionCall") : pureParts;
        assert "image/png".equals(pureParts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType")) : pureParts;
        assert PNG_B64.equals(pureParts.getJSONObject(0).getJSONObject("inlineData").getString("data")) : pureParts;

        // 2. Multi-image (PNG + JPEG + WebP) + text + message output_image + refusal + hosted server tools ignored
        JSONObject mixedResp = new JSONObject("{"
                + "\"status\":\"completed\","
                + "\"output\":["
                + "  {\"id\":\"ws_1\",\"type\":\"web_search_call\",\"status\":\"completed\"},"
                + "  {\"id\":\"ci_1\",\"type\":\"code_interpreter_call\",\"status\":\"completed\"},"
                + "  {\"id\":\"ig_prog\",\"type\":\"image_generation_call\",\"status\":\"in_progress\",\"result\":\"" + PNG_B64 + "\"},"
                + "  {\"id\":\"ig_png\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"png\",\"result\":\"" + PNG_B64 + "\"},"
                + "  {\"id\":\"ig_jpg\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"jpeg\",\"result\":\"" + JPEG_B64 + "\"},"
                + "  {\"id\":\"ig_webp\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"webp\",\"result\":\"" + WEBP_B64 + "\"},"
                + "  {\"id\":\"msg_1\",\"type\":\"message\",\"content\":["
                + "    {\"type\":\"output_text\",\"text\":\"Here are your images.\"},"
                + "    {\"type\":\"refusal\",\"refusal\":\"Note: minor policy caveat.\"}"
                + "  ]}"
                + "]"
                + "}");
        JSONArray parts = CustomApiProxyServer.openAiResponsesToGemini(mixedResp)
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        assert parts.length() == 5 : parts;
        for (int i = 0; i < parts.length(); i++) {
            assert !parts.getJSONObject(i).has("functionCall") : "Unexpected functionCall: " + parts;
        }
        assert "image/png".equals(parts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType")) : parts;
        assert "image/jpeg".equals(parts.getJSONObject(1).getJSONObject("inlineData").getString("mimeType")) : parts;
        assert "image/webp".equals(parts.getJSONObject(2).getJSONObject("inlineData").getString("mimeType")) : parts;
        assert "Here are your images.".equals(parts.getJSONObject(3).getString("text")) : parts;
        assert "Note: minor policy caveat.".equals(parts.getJSONObject(4).getString("text")) : parts;
    }

    private static void testResponsesAndChatGptSseStreaming() throws Exception {
        // Case A: completed-only output (no output_item.done), NO trailing blank line before EOF, CRLF endings
        String completedOnlySse = "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\","
                + "\"output\":["
                + "  {\"id\":\"msg_c1\",\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Done\"}]},"
                + "  {\"id\":\"ig_c1\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"webp\",\"result\":\"" + WEBP_B64 + "\"},"
                + "  {\"id\":\"fc_c1\",\"type\":\"function_call\",\"call_id\":\"call_c1\",\"name\":\"save_file\",\"arguments\":\"{\\\"name\\\":\\\"a.webp\\\"}\"}"
                + "]}}\r\n";

        String respSseA = runResponsesStream(completedOnlySse);
        assert countOccurrences(respSseA, "\"Done\"") == 1 : respSseA;
        assert countOccurrences(respSseA, WEBP_B64) == 1 : respSseA;
        assert countOccurrences(respSseA, "\"save_file\"") == 1 : respSseA;

        for (boolean streamMode : new boolean[]{true, false}) {
            String cgA = runChatGptStream(completedOnlySse, streamMode);
            assert countOccurrences(cgA, "\"Done\"") == 1 : cgA;
            assert countOccurrences(cgA, WEBP_B64) == 1 : cgA;
            assert countOccurrences(cgA, "\"save_file\"") == 1 : cgA;
        }

        // Case B: partial_image frames + text deltas + output_item.done + response.completed with shifted index
        // -> partial images ignored, text not duplicated, function & final image emitted exactly once each!
        String dupSse = ""
                + "data: keepalive\n\n"
                + "data: {\"type\":\"response.output_text.delta\",\"output_index\":0,\"item_id\":\"msg_b\",\"delta\":\"Hel\"}\n\n"
                + "data: {\"type\":\"response.output_text.delta\",\"output_index\":0,\"item_id\":\"msg_b\",\"delta\":\"lo\"}\n\n"
                + "data: {\"type\":\"response.image_generation_call.partial_image\",\"output_index\":1,\"item_id\":\"ig_b\",\"partial_image_index\":0,\"partial_image_b64\":\"" + JPEG_B64 + "\"}\n\n"
                + "data: {\"type\":\"response.image_generation_call.partial_image\",\"output_index\":1,\"item_id\":\"ig_b\",\"partial_image_index\":1,\"partial_image_b64\":\"" + JPEG_B64 + "\"}\n\n"
                + "data: {\"type\":\"response.output_item.done\",\"output_index\":0,\"item\":{\"id\":\"msg_b\",\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"}]}}\n\n"
                + "data: {\"type\":\"response.output_item.done\",\"output_index\":2,\"item\":{\"id\":\"ig_b\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"png\",\"result\":\"" + PNG_B64 + "\"}}\n\n"
                + "data: {\"type\":\"response.output_item.done\",\"output_index\":3,\"item\":{\"id\":\"fc_b\",\"type\":\"function_call\",\"call_id\":\"call_b\",\"name\":\"generate_image\",\"arguments\":\"{\\\"prompt\\\":\\\"sun\\\"}\"}}\n\n"
                + "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":["
                + "  {\"id\":\"msg_b\",\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"}]},"
                + "  {\"id\":\"ig_b\",\"type\":\"image_generation_call\",\"status\":\"completed\",\"output_format\":\"png\",\"result\":\"" + PNG_B64 + "\"},"
                + "  {\"id\":\"fc_b\",\"type\":\"function_call\",\"call_id\":\"call_b\",\"name\":\"generate_image\",\"arguments\":\"{\\\"prompt\\\":\\\"sun\\\"}\"}"
                + "]}}\n\n"
                + "data: [DONE]\n\n";

        String respSseB = runResponsesStream(dupSse);
        assert countOccurrences(respSseB, "\"Hel\"") == 1 && countOccurrences(respSseB, "\"lo\"") == 1 : respSseB;
        assert countOccurrences(respSseB, "\"Hello\"") == 0 : "Streamed text duplicated in final item: " + respSseB;
        assert countOccurrences(respSseB, JPEG_B64) == 0 : "Partial image leaked: " + respSseB;
        assert countOccurrences(respSseB, PNG_B64) == 1 : "Final image count != 1: " + respSseB;
        assert countOccurrences(respSseB, "\"generate_image\"") == 1 : "Function call duplicated: " + respSseB;

        String cgSseB = runChatGptStream(dupSse, true);
        assert countOccurrences(cgSseB, "\"Hello\"") == 0 : "ChatGPT streamed text duplicated: " + cgSseB;
        assert countOccurrences(cgSseB, JPEG_B64) == 0 : "ChatGPT partial image leaked: " + cgSseB;
        assert countOccurrences(cgSseB, PNG_B64) == 1 : "ChatGPT final image count != 1: " + cgSseB;
        assert countOccurrences(cgSseB, "\"generate_image\"") == 1 : "ChatGPT function duplicated: " + cgSseB;

        // Case C: function_call_arguments.delta accumulated, NEVER emitted on partial delta, emitted once at completion
        String argDeltaSse = ""
                + "data: {\"type\":\"response.output_item.added\",\"output_index\":0,\"item\":{\"id\":\"fc_d\",\"type\":\"function_call\",\"call_id\":\"call_d\",\"name\":\"generate_image\",\"arguments\":\"\"}}\n\n"
                + "data: {\"type\":\"response.function_call_arguments.delta\",\"output_index\":0,\"item_id\":\"fc_d\",\"delta\":\"{\\\"prompt\\\":\\\"star\"}\n\n"
                + "data: {\"type\":\"response.function_call_arguments.delta\",\"output_index\":0,\"item_id\":\"fc_d\",\"delta\":\"ry sky\\\"}\"}\n\n"
                + "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\n\n";

        String respSseC = runResponsesStream(argDeltaSse);
        assert countOccurrences(respSseC, "\"generate_image\"") == 1 : respSseC;
        assert respSseC.contains("starry sky") : respSseC;

        String cgSseC = runChatGptStream(argDeltaSse, true);
        assert countOccurrences(cgSseC, "\"generate_image\"") == 1 : cgSseC;
        assert cgSseC.contains("starry sky") : cgSseC;

        // Case D: SIWC late quota failure after output_item.done must NOT emit functionCall
        String lateQuotaFailSse = ""
                + "data: {\"type\":\"response.output_item.done\",\"output_index\":0,\"item\":{\"id\":\"fc_q\",\"type\":\"function_call\",\"call_id\":\"call_q\",\"name\":\"run_command\",\"arguments\":\"{}\"}}\n\n"
                + "data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}}\n\n";
        String cgFail = runChatGptStream(lateQuotaFailSse, true);
        assert cgFail.contains("429") : cgFail;
        assert !cgFail.contains("run_command") : "Late quota failure leaked tool call: " + cgFail;
    }

    private static void testBuiltInImageGenerationToolAndChatGptAdditionalTools() throws Exception {
        JSONObject req = new JSONObject("{"
                + "\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"Make a logo\"}]}],"
                + "\"toolConfig\":{\"functionCallingConfig\":{\"mode\":\"ANY\",\"allowedFunctionNames\":[\"save_image\"]}},"
                + "\"tools\":["
                + "  {\"type\":\"image_generation\",\"model\":\"gpt-image-1\",\"size\":\"1024x1024\",\"quality\":\"high\",\"output_format\":\"webp\",\"partial_images\":2,\"unsupported_flag\":true},"
                + "  {\"functionDeclarations\":[{\"name\":\"save_image\",\"description\":\"Save image\",\"parameters\":{\"type\":\"OBJECT\",\"properties\":{\"path\":{\"type\":\"STRING\"}}}}]}"
                + "]"
                + "}");

        // Responses API preserves built-in image_generation (allowed fields only, no strict) + function tool
        JSONObject resp = CustomApiProxyServer.buildOpenAiResponsesRequest(req, "gpt-test", "medium", true);
        JSONArray respTools = resp.getJSONArray("tools");
        assert respTools.length() == 2 : respTools;
        JSONObject imgTool = respTools.getJSONObject(0);
        assert "image_generation".equals(imgTool.getString("type")) : imgTool;
        assert "webp".equals(imgTool.getString("output_format")) : imgTool;
        assert imgTool.getInt("partial_images") == 2 : imgTool;
        assert !imgTool.has("unsupported_flag") && !imgTool.has("strict") : imgTool;
        JSONObject fnTool = respTools.getJSONObject(1);
        assert "function".equals(fnTool.getString("type")) && "save_image".equals(fnTool.getString("name")) : fnTool;
        assert "save_image".equals(resp.getJSONObject("tool_choice").getString("name")) : resp;

        // ChatGPT OAuth: only client function goes into additional_tools (with strict=false);
        // unsupported hosted image_generation is excluded from additional_tools and top-level tools.
        JSONObject cg = CustomApiProxyServer.buildChatGptRequest(req, "gpt-test", "medium");
        assert !cg.has("tools") : cg;
        JSONObject addTools = cg.getJSONArray("input").getJSONObject(0);
        assert "additional_tools".equals(addTools.getString("type")) : addTools;
        JSONArray cgTools = addTools.getJSONArray("tools");
        assert cgTools.length() == 1 : cgTools;
        assert "function".equals(cgTools.getJSONObject(0).getString("type")) : cgTools;
        assert !cgTools.getJSONObject(0).getBoolean("strict") : cgTools;
        assert "save_image".equals(cg.getJSONObject("tool_choice").getString("name")) : cg;

        // ChatGPT OAuth with ONLY unsupported image_generation tool -> no additional_tools and no dangling tool_choice
        JSONObject imgOnlyReq = new JSONObject("{"
                + "\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"Draw\"}]}],"
                + "\"toolConfig\":{\"functionCallingConfig\":{\"mode\":\"ANY\"}},"
                + "\"tools\":[{\"type\":\"image_generation\",\"output_format\":\"png\"}]"
                + "}");
        JSONObject cgImgOnly = CustomApiProxyServer.buildChatGptRequest(imgOnlyReq, "gpt-test", "auto");
        assert !cgImgOnly.has("tools") && !cgImgOnly.has("tool_choice") : cgImgOnly;
        assert !"additional_tools".equals(cgImgOnly.getJSONArray("input").getJSONObject(0).optString("type")) : cgImgOnly;
    }

    private static void testDedicatedOpenAiImagesApiAndFallback() throws Exception {
        // 1. Model detection (positive and negative)
        for (String m : new String[]{"gpt-image-1", "openai/gpt-image-1.5", "dall-e-3", "flux-pro", "seedream-3.0", "qwen-image", "imagen-3.0"}) {
            assert CustomApiProxyServer.isDedicatedOpenAiImageModel(m) : "Expected image model: " + m;
        }
        for (String m : new String[]{"gpt-6.3-astra", "gpt-4o", "o3-mini", "claude-sonnet-4-5", "gemini-2.5-pro", "qwen-vl-max"}) {
            assert !CustomApiProxyServer.isDedicatedOpenAiImageModel(m) : "Misclassified chat model: " + m;
        }

        // 2. Fallback error detection (exact relay marketplace error + generic variants)
        String relayErr = "{\"error\":{\"message\":\"该模型不支持当前接口。解决方案：生图模型请改用 /v1/images/generations（生成图片）或 /v1/images/edits（编辑图片）调用\",\"code\":\"marketplace_per_request_unsupported_endpoint\"}}";
        assert CustomApiProxyServer.isImageEndpointRequiredError(400, relayErr);
        assert CustomApiProxyServer.isImageEndpointRequiredError(404, "This model is only supported in v1/images/generations");
        assert !CustomApiProxyServer.isImageEndpointRequiredError(429, relayErr);
        assert !CustomApiProxyServer.isImageEndpointRequiredError(400, "{\"error\":{\"message\":\"Invalid schema for function\"}}");

        // 3. Endpoint resolution
        assert "https://relay.example.com/v1/images/generations".equals(
                CustomApiProxyServer.resolveOpenAiEndpoint("https://relay.example.com/v1/chat/completions", "/images/generations"));
        assert "https://relay.example.com/v1/images/edits".equals(
                CustomApiProxyServer.resolveOpenAiEndpoint("https://relay.example.com/v1/images/generations", "/images/edits"));

        // 4. Clean prompt extraction (unwraps <USER_REQUEST> and strips <ADDITIONAL_METADATA>)
        JSONObject genReq = new JSONObject("{"
                + "\"contents\":[{"
                + "  \"role\":\"user\","
                + "  \"parts\":[{\"text\":\"<USER_REQUEST>\\nDraw a snowy mountain cabin\\n</USER_REQUEST>\\n<ADDITIONAL_METADATA>\\nThe current local time is: 2027-01-01\\n</ADDITIONAL_METADATA>\"}]"
                + "}]}");
        JSONObject imgPayload = CustomApiProxyServer.buildOpenAiImageGenerationRequest(genReq, "gpt-image-1");
        assert "gpt-image-1".equals(imgPayload.getString("model")) : imgPayload;
        assert "Draw a snowy mountain cabin".equals(imgPayload.getString("prompt")) : imgPayload;
        assert imgPayload.getInt("n") == 1 : imgPayload;
        assert !imgPayload.has("response_format") : imgPayload;

        // 5. Response conversion: b64_json saves file + emits inlineData & Markdown path
        File tmpDir = Files.createTempDirectory("agy-img-test-").toFile();
        try {
            JSONObject b64Resp = new JSONObject("{"
                    + "\"output_format\":\"png\","
                    + "\"data\":[{\"b64_json\":\"" + PNG_B64 + "\",\"revised_prompt\":\"A crisp snowy cabin\"}],"
                    + "\"usage\":{\"input_tokens\":12,\"output_tokens\":100,\"total_tokens\":112}"
                    + "}");
            JSONObject gemB64 = CustomApiProxyServer.openAiImagesResponseToGemini(b64Resp, tmpDir);
            JSONArray parts = gemB64.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            assert parts.length() == 2 : parts;
            assert "image/png".equals(parts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType")) : parts;
            assert PNG_B64.equals(parts.getJSONObject(0).getJSONObject("inlineData").getString("data")) : parts;
            String md = parts.getJSONObject(1).getString("text");
            assert md.contains("![Generated Image](" + tmpDir.getAbsolutePath()) : md;
            assert md.contains("Revised prompt: A crisp snowy cabin") : md;
            File[] savedFiles = tmpDir.listFiles();
            assert savedFiles != null && savedFiles.length == 1 && savedFiles[0].length() > 0;
            assert gemB64.getJSONObject("usageMetadata").getInt("totalTokenCount") == 112 : gemB64;

            // 6. Response conversion: url emits Markdown image link
            JSONObject urlResp = new JSONObject("{\"data\":[{\"url\":\"https://cdn.example.com/out.png\",\"revised_prompt\":\"Mountain view\"}]}");
            JSONObject gemUrl = CustomApiProxyServer.openAiImagesResponseToGemini(urlResp, tmpDir);
            JSONArray urlParts = gemUrl.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            assert urlParts.length() == 1 : urlParts;
            String urlMd = urlParts.getJSONObject(0).getString("text");
            assert urlMd.contains("![Generated Image](https://cdn.example.com/out.png)") : urlMd;
            assert urlMd.contains("Mountain view") : urlMd;
        } finally {
            File[] files = tmpDir.listFiles();
            if (files != null) for (File f : files) f.delete();
            tmpDir.delete();
        }
    }

    private static void testOpenAiPromptCacheKeyStability() throws Exception {
        assert CustomApiProxyServer.isOfficialOpenAiBaseUrl("https://api.openai.com/v1");
        assert CustomApiProxyServer.isOfficialOpenAiBaseUrl("https://api.openai.com/v1/responses");
        assert !CustomApiProxyServer.isOfficialOpenAiBaseUrl("https://relay.example.com/v1");

        JSONObject turn1 = new JSONObject("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"<USER_REQUEST>Build an app</USER_REQUEST><ADDITIONAL_METADATA>t=1</ADDITIONAL_METADATA>\"}]}]}");
        JSONObject turn2 = new JSONObject("{\"contents\":["
                + "{\"role\":\"user\",\"parts\":[{\"text\":\"<USER_REQUEST>Build an app</USER_REQUEST><ADDITIONAL_METADATA>t=1</ADDITIONAL_METADATA>\"}]},"
                + "{\"role\":\"model\",\"parts\":[{\"text\":\"Sure!\"}]},"
                + "{\"role\":\"user\",\"parts\":[{\"text\":\"<USER_REQUEST>Add tests</USER_REQUEST><ADDITIONAL_METADATA>t=2</ADDITIONAL_METADATA>\"}]}"
                + "]}");
        JSONObject otherConv = new JSONObject("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"<USER_REQUEST>Different chat</USER_REQUEST>\"}]}]}");

        String k1 = CustomApiProxyServer.computeOpenAiPromptCacheKey("gpt-5", "sys prompt", turn1);
        String k2 = CustomApiProxyServer.computeOpenAiPromptCacheKey("gpt-5", "sys prompt", turn2);
        String k3 = CustomApiProxyServer.computeOpenAiPromptCacheKey("gpt-5", "sys prompt", otherConv);
        assert k1.startsWith("agy-") && k1.length() == 36 : k1;
        assert k1.equals(k2) : "Cache key changed between turns: " + k1 + " vs " + k2;
        assert !k1.equals(k3) : "Different conversations collided: " + k1;
    }

    private static void testChatGptIncrementalStreamingAndFastPassthroughHelpers() throws Exception {
        // 1. Prove readChatGptStream flushes the first delta BEFORE response.completed or EOF!
        PipedOutputStream upstream = new PipedOutputStream();
        PipedInputStream upstreamIn = new PipedInputStream(upstream, 8192);
        CountDownLatch firstChunkFlushed = new CountDownLatch(1);
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        OutputStream spyOut = new OutputStream() {
            @Override
            public void write(int b) {
                captured.write(b);
            }
            @Override
            public void write(byte[] b, int off, int len) {
                captured.write(b, off, len);
                if (captured.toString(StandardCharsets.UTF_8).contains("FIRST_TOKEN")) {
                    firstChunkFlushed.countDown();
                }
            }
        };
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread readerThread = new Thread(() -> {
            try {
                CustomApiProxyServer.readChatGptStream(upstreamIn, true, false, spyOut);
            } catch (Throwable t) {
                err.set(t);
            }
        });
        readerThread.start();

        // Send only the first delta and keep the pipe OPEN (no response.completed, no EOF!)
        upstream.write("data: {\"type\":\"response.output_text.delta\",\"output_index\":0,\"delta\":\"FIRST_TOKEN\"}\n\n"
                .getBytes(StandardCharsets.UTF_8));
        upstream.flush();
        assert firstChunkFlushed.await(3, TimeUnit.SECONDS)
                : "readChatGptStream buffered until EOF instead of streaming first token immediately!";

        // Now complete the turn cleanly
        upstream.write("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\n\n"
                .getBytes(StandardCharsets.UTF_8));
        upstream.flush();
        upstream.close();
        readerThread.join(3000);
        assert !readerThread.isAlive() : "reader thread hung";
        assert err.get() == null : "unexpected stream error: " + err.get();
        String all = captured.toString(StandardCharsets.UTF_8);
        assert countOccurrences(all, "FIRST_TOKEN") == 1 : all;

        // 2. Verify zero-parse ASCII marker detection helper
        assert CustomApiProxyServer.containsAscii("{\"text\":\"[[agy-route:123]]\"}".getBytes(StandardCharsets.UTF_8), "agy-route:");
        assert !CustomApiProxyServer.containsAscii("{\"inlineData\":{\"mimeType\":\"video/mp4\",\"data\":\"AAAA\"}}".getBytes(StandardCharsets.UTF_8), "agy-route:");
    }

    private static void testMaybeGunzipRequestBodyAndReasoningSummary() throws Exception {
        byte[] plain = "{\"systemInstruction\":{\"parts\":[{\"text\":\"[[agy-route:abc-123]]\"}]}}".getBytes(StandardCharsets.UTF_8);
        Map<String, String> noEnc = new HashMap<>();
        assert CustomApiProxyServer.maybeGunzipRequestBody(plain, noEnc) == plain
                : "Uncompressed body should pass through with same reference";

        Map<String, String> gzipHdr = new HashMap<>();
        gzipHdr.put("content-encoding", "gzip");
        // Plain JSON without gzip magic must NOT be passed to GZIPInputStream
        assert CustomApiProxyServer.maybeGunzipRequestBody(plain, gzipHdr) == plain
                : "Plain JSON without gzip magic should pass through unchanged";

        // Valid gzip payload must decompress cleanly and reveal agy-route:
        ByteArrayOutputStream gzBuf = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(gzBuf)) {
            gzos.write(plain);
        }
        byte[] gzBytes = gzBuf.toByteArray();
        assert !CustomApiProxyServer.containsAscii(gzBytes, "agy-route:")
                : "Compressed fixture should hide plaintext marker";
        byte[] inflated = CustomApiProxyServer.maybeGunzipRequestBody(gzBytes, gzipHdr);
        assert CustomApiProxyServer.containsAscii(inflated, "agy-route:")
                : "Decompressed body must reveal agy-route: marker";
        assert new String(inflated, StandardCharsets.UTF_8).equals(new String(plain, StandardCharsets.UTF_8));

        // Verify ChatGPT reasoning.summary toggle
        JSONObject req = new JSONObject("{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"hi\"}]}]}");
        JSONObject withSummary = CustomApiProxyServer.buildChatGptRequest(req, "gpt-6.3-astra", "medium");
        assert withSummary.optJSONObject("reasoning") != null
                && "auto".equals(withSummary.optJSONObject("reasoning").optString("summary"))
                : "Expected reasoning.summary=auto on default buildChatGptRequest: " + withSummary;

        JSONObject withoutSummary = CustomApiProxyServer.buildChatGptRequest(req, "gpt-6.3-astra", "medium", false);
        assert withoutSummary.optJSONObject("reasoning") != null
                && !withoutSummary.optJSONObject("reasoning").has("summary")
                : "Expected reasoning.summary omitted when disabled: " + withoutSummary;
    }

    private static void testQualifiedSummaryRetryAndTerminalStreams() throws Exception {
        // 1. reasoning.summary retry qualification (never blind retry unrelated 400s)
        assert CustomApiProxyServer.isUnsupportedReasoningSummaryError(
                "{\"error\":{\"message\":\"Unsupported parameter: 'reasoning.summary'\",\"code\":\"unsupported_parameter\"}}");
        assert CustomApiProxyServer.isUnsupportedReasoningSummaryError(
                "{\"error\":{\"message\":\"Invalid value for reasoning summary\",\"param\":\"reasoning.summary\"}}");
        assert !CustomApiProxyServer.isUnsupportedReasoningSummaryError(
                "{\"error\":{\"code\":\"marketplace_per_request_unsupported_endpoint\",\"message\":\"use images endpoint\"}}");
        assert !CustomApiProxyServer.isUnsupportedReasoningSummaryError(
                "{\"error\":{\"message\":\"Invalid prompt: message content required\"}}");
        assert !CustomApiProxyServer.isUnsupportedReasoningSummaryError("");

        // 2. Strict Content-Encoding / gzip fail-closed & stale header checks
        byte[] plain = "{\"systemInstruction\":{\"parts\":[{\"text\":\"[[agy-route:abc]]\"}]}}".getBytes(StandardCharsets.UTF_8);
        Map<String, String> gzHdr = new HashMap<>();
        gzHdr.put("content-encoding", "gzip");
        CustomApiProxyServer.DecodedBody staleJson = CustomApiProxyServer.decodeRequestBody(plain, gzHdr);
        assert !staleJson.wasGzip && staleJson.staleEncodingHeader : "Plain JSON under gzip header must mark stale";
        assert !CustomApiProxyServer.stripContentEncoding(gzHdr).containsKey("content-encoding");

        // Valid gzip + small cap enforcement
        ByteArrayOutputStream gzBuf = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(gzBuf)) {
            gzos.write(plain);
        }
        byte[] gzBytes = gzBuf.toByteArray();
        CustomApiProxyServer.DecodedBody okGz = CustomApiProxyServer.decodeRequestBody(gzBytes, gzHdr, 4096);
        assert okGz.wasGzip && !okGz.staleEncodingHeader;
        boolean hitCap = false;
        try {
            CustomApiProxyServer.decodeRequestBody(gzBytes, gzHdr, 16);
        } catch (IOException expected) {
            hitCap = true;
        }
        assert hitCap : "Gzip decompression must enforce maxDecompressedBytes cap";

        // Corrupt/truncated gzip with 1F 8B magic must fail closed
        byte[] corruptGz = new byte[]{(byte) 0x1F, (byte) 0x8B, 0x08, 0x00, 0x01, 0x02};
        boolean failedCorrupt = false;
        try {
            CustomApiProxyServer.decodeRequestBody(corruptGz, gzHdr);
        } catch (IOException expected) {
            failedCorrupt = true;
        }
        assert failedCorrupt : "Corrupt gzip must fail closed with IOException";

        // Non-JSON garbage with gzip header must fail closed
        boolean failedGarbage = false;
        try {
            CustomApiProxyServer.decodeRequestBody("NOT_JSON_OR_GZIP".getBytes(StandardCharsets.UTF_8), gzHdr);
        } catch (IOException expected) {
            failedGarbage = true;
        }
        assert failedGarbage : "Non-JSON garbage under gzip header must fail closed";

        // Unsupported coding chains must fail closed
        for (String badEnc : new String[]{"br", "deflate", "gzip, br", "gzip, gzip"}) {
            Map<String, String> badHdr = new HashMap<>();
            badHdr.put("content-encoding", badEnc);
            boolean rejected = false;
            try {
                CustomApiProxyServer.decodeRequestBody(plain, badHdr);
            } catch (IOException expected) {
                rejected = true;
            }
            assert rejected : "Must reject unsupported Content-Encoding: " + badEnc;
        }

        // 3. Open-pipe termination BEFORE EOF: streamOpenAiResponsesToGemini
        PipedOutputStream rUp = new PipedOutputStream();
        PipedInputStream rIn = new PipedInputStream(rUp, 8192);
        ByteArrayOutputStream rOut = new ByteArrayOutputStream();
        AtomicReference<Throwable> rErr = new AtomicReference<>();
        Thread rThread = new Thread(() -> {
            try {
                CustomApiProxyServer.streamOpenAiResponsesToGemini(rIn, false, rOut);
            } catch (Throwable t) {
                rErr.set(t);
            }
        });
        rThread.start();
        try {
            rUp.write(("data: {\"type\":\"response.output_text.delta\",\"output_index\":0,\"delta\":\"HI\"}\n\n"
                    + "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[],"
                    + "\"usage\":{\"input_tokens\":5,\"output_tokens\":2,\"total_tokens\":7}}}\n\n")
                    .getBytes(StandardCharsets.UTF_8));
            rUp.flush();
            // Do NOT close rUp yet — prove stream completes on response.completed before EOF
            rThread.join(3000);
            assert !rThread.isAlive() : "streamOpenAiResponsesToGemini hung waiting for EOF after response.completed";
            assert rErr.get() == null : "Responses open-pipe error: " + rErr.get();
            String rText = rOut.toString(StandardCharsets.UTF_8);
            assert countOccurrences(rText, "\"HI\"") == 1 : rText;
            assert rText.contains("\"totalTokenCount\":7") : rText;
        } finally {
            try { rUp.close(); } catch (Throwable ignored) {}
            try { rIn.close(); } catch (Throwable ignored) {}
            rThread.join(1000);
        }

        // 4. Open-pipe termination BEFORE EOF: streamAnthropicToGemini on message_stop
        PipedOutputStream aUp = new PipedOutputStream();
        PipedInputStream aIn = new PipedInputStream(aUp, 8192);
        ByteArrayOutputStream aOut = new ByteArrayOutputStream();
        AtomicReference<Throwable> aErr = new AtomicReference<>();
        Thread aThread = new Thread(() -> {
            try {
                CustomApiProxyServer.streamAnthropicToGemini(aIn, false, aOut);
            } catch (Throwable t) {
                aErr.set(t);
            }
        });
        aThread.start();
        try {
            aUp.write(("data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":9}}}\n\n"
                    + "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"YO\"}}\n\n"
                    + "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"ping\"}}\n\n"
                    + "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"k\\\":\\\"v\\\"}\"}}\n\n")
                    .getBytes(StandardCharsets.UTF_8));
            aUp.flush();
            // Partial tool_use must NOT have been flushed before content_block_stop
            Thread.sleep(80);
            assert !aOut.toString(StandardCharsets.UTF_8).contains("\"ping\"")
                    : "Incomplete Anthropic tool_use flushed before content_block_stop!";
            aUp.write(("data: {\"type\":\"content_block_stop\",\"index\":1}\n\n"
                    + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":4}}\n\n"
                    + "data: {\"type\":\"message_stop\"}\n\n").getBytes(StandardCharsets.UTF_8));
            aUp.flush();
            // Do NOT close aUp yet — prove stream completes on message_stop before EOF
            aThread.join(3000);
            assert !aThread.isAlive() : "streamAnthropicToGemini hung waiting for EOF after message_stop";
            assert aErr.get() == null : "Anthropic open-pipe error: " + aErr.get();
            String aText = aOut.toString(StandardCharsets.UTF_8);
            assert countOccurrences(aText, "\"YO\"") == 1 : aText;
            assert countOccurrences(aText, "\"ping\"") == 1 : aText;
            assert aText.contains("\"totalTokenCount\":13") : aText;
        } finally {
            try { aUp.close(); } catch (Throwable ignored) {}
            try { aIn.close(); } catch (Throwable ignored) {}
            aThread.join(1000);
        }
    }

    private static String runResponsesStream(String sse) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CustomApiProxyServer.streamOpenAiResponsesToGemini(
                new ByteArrayInputStream(sse.getBytes(StandardCharsets.UTF_8)), false, out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String runChatGptStream(String sse, boolean stream) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CustomApiProxyServer.readChatGptStream(
                new ByteArrayInputStream(sse.getBytes(StandardCharsets.UTF_8)), stream, false, out);
        return out.toString(StandardCharsets.UTF_8);
    }

    private static int countOccurrences(String haystack, String needle) {
        String normalized = haystack.replace("\\/", "/");
        int count = 0;
        int idx = 0;
        while ((idx = normalized.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
