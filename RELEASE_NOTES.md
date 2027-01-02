# Release Notes

## v2.43.10-fix18 (versionCode 99)

Even the AI can't make up what I updated anymore.

## v2.43.10-fix17 (versionCode 98)

Added a dedicated, full-language Content Safety Filter card that intercepts Gemini / content safety filter blocks and displays a clean localized notice card with a direct Google Generative AI policy link across both standard and region-bypass editions.

### What's Changed

- **Content safety filter detection & localized card UI (`web/src/core/content-safety-card.js`, `web/patch_main.py`):**
  - Added `agySafetyCard` with precise detection of content safety filter rejections (such as `blocked by content safety filters`, `blocked by Gemini's filters`, `policies.google.com/terms/generative-ai/use-policy`, and `finishReason`/`blockReason` safety blocks) while leaving ordinary HTTP/network/quota errors untouched.
  - Replaced raw error text and stack-trace banners across all three conversation error surfaces (`Qvd` inline error messages, `Wpd` non-debug step errors, and `DYd`/`S$d` composer error cards) with the rounded dark/light theme-aware notice card (`内容已移除` / `无法显示此内容` / `出于安全考量，我们会格外谨慎地处理此类敏感请求。`) and a localized **Learn more** (`了解更多`) pill button opening the extracted Google policy URL (defaulting to `https://policies.google.com/terms/generative-ai/use-policy`, strictly validated to `https://policies.google.com/`).
  - Included native translations for all 31+ supported Antigravity locales (`zh-CN`, `zh-TW`, `en`, `ja`, `ko`, `ar` with RTL layout, `de`, `fr`, `es`, `es-419`, `pt-BR`, `ru`, `vi`, `id`, `th`, `tr`, `hi`, `bn`, `pl`, `nl`, `fil`, `uk`, `ms`, `ro`, `sv`, `si`, `cs`, `fi`, `uz`, `kk`, `he`, plus regional tag fallbacks).
- **Offline regression tests:** Added `tools/tests/content-safety-card-test.cjs` covering exact error trace matching, false-positive prevention, policy URL validation, all-locale translations, RTL/dark/light rendering, click handling, and patched `main.js` hook verification.

## v2.43.10-fix16 (versionCode 97)

Refined custom model display name formatting, enabled automatic New API balance refresh inside View Usage, and surfaced unexpected custom LLM upstream responses as directly copyable error messages across both standard and region-bypass editions.

### What's Changed

- **Custom model display-layer casing (`custom-model-picker.js`):** Updated `displayModelName` to format `gpt` strictly as uppercase `GPT` and capitalize model codename segments (e.g., `gpt-6.3-astra` → `GPT-6.3-Astra`, `gpt-6.1-sol` → `GPT-6.1-Sol`, `gpt-6.1sol` → `GPT-6.1Sol`, `chatgpt-4o` → `ChatGPT-4o`) purely in the UI display layer while preserving raw model IDs for API requests and route handles.
- **Auto-refresh New API account balance in View Usage (`custom-model-picker.js`):** Updated `agyPicker.UsageRows` to automatically fetch remaining balance once on popover open for eligible HTTPS third-party API providers with configured API keys (matching official View Usage auto-refresh behavior while keeping manual Refresh and skipping official OpenAI/disabled providers).
- **Copyable error passthrough for unexpected custom LLM responses (`CustomApiProxyServer.java`):** Captured bounded raw upstream response bodies (up to 4 KB) across OpenAI Chat, OpenAI Responses, Anthropic, and Gemini relay paths (both streaming and non-streaming). Non-JSON HTTP 200 replies, malformed JSON, raw HTML/plain-text gateway pages, and empty/unrecognized payloads are now surfaced directly via standard copyable error payloads (`Raw upstream response: ...`) instead of being dropped or hidden.
- **Updated offline regression tests:** Extended `tools/tests/OpenAiCompat400Test.java`, `tools/tests/model-icons-and-align-test.cjs`, and `tools/tests/usage-panel-test.cjs`.

## v2.43.10-fix15 (versionCode 96)

无关紧要的更新

## v2.43.10-fix14 (versionCode 95)

Fixed OpenAI-compatible HTTP 400 request rejections on specific relay models (such as `6.2` and `6.1sol`) and long tool-calling conversations, added keyword-matched brand icons (Gemini / Claude / GPT) across the model selector and Orchestrator, and left-aligned the Orchestrator picker UI across both standard and region-bypass editions.

### What's Changed

- **OpenAI Chat / Responses HTTP 400 recovery & long-conversation tool pairing (`CustomApiProxyServer.java`):**
  - Added bounded single-retry HTTP 400 compatibility fallback in `handleOpenAiChat` and `handleOpenAiResponses`: when an upstream channel rejects optional compatibility-sensitive fields (`reasoning_effort`, `max_completion_tokens`, `max_tokens`, `max_output_tokens`, `stream_options`, `prompt_cache_key`, or forced `tool_choice`), the proxy strips those fields and retries once cleanly; when Chat Completions explicitly reports that `/v1/responses` is required, it automatically falls back to Responses API.
  - Added `sanitizeOpenAiChatMessages` and `sanitizeResponsesInput` to keep `role: "tool"` replies strictly contiguous after `assistant.tool_calls` (deferring interleaved tool-image `role: "user"` attachments until all pending tool replies finish), synthesize placeholder outputs for cancelled/unanswered tool calls, convert compacted orphaned tool outputs into safe `role: "user"` context notes, and drop empty non-tool assistant turns.
  - Added deterministic `<= 40`-character `tool_call_id` normalization (`normalizeToolCallId`) and stripped Gemini-only schema keys (`nullable`, `propertyOrdering`, `property_ordering`, `behavior`) for non-Gemini upstreams.
- **Keyword brand icons (Gemini / Claude / GPT) & Orchestrator icons (`custom-model-picker.js`, `patch_main.py`):**
  - Added theme-aware OpenAI/GPT light & dark SVG icons (`data:image/svg+xml;base64,...`) and automatic reuse of Antigravity's native official Gemini and Claude `iconDetails` (with built-in SVG fallbacks).
  - Applied keyword matching (`gemini`, `claude`, `gpt` / `chatgpt` / `openai` / `codex` / `o1` / `o3` / `o4` / `6.x` / `astra` / `sol`, or ChatGPT OAuth providers) across custom model rows, unbranded native rows, `Default (Gemini Pro)`, the Orchestrator row in the model selector, and the chat composer Orchestrator trigger (dynamically reflecting the selected planner model).
- **Left-aligned Orchestrator picker UI:** Removed the extra leading checkmark gap (`indicatorPlacement: 'leading'`) on custom Orchestrator rows so icons and labels align flush-left with native rows, and switched Settings -> Models Orchestrator popovers (`VPc`) from `align:"end"` to `align:"start"`.
- **Offline regression tests:** Added `tools/tests/OpenAiCompat400Test.java` and `tools/tests/model-icons-and-align-test.cjs` covering 400 compat retries, Responses fallback, `<= 40`-char call IDs, tool-pairing & interleaved image repair, schema sanitization, keyword icon matching, Orchestrator icon binding, and left-aligned layout.

## v2.43.10-fix13 (versionCode 94)

Added a host-controlled sanitized Custom API model catalog and dynamic subagent custom-model routing across both standard and region-bypass editions, allowing lead agents to discover enabled custom models without touching stored credentials and dispatch subagents to any enabled Custom API provider, model, and thinking level.

### What's Changed

- **Authenticated local Custom API control plane (`/_agy/custom-api/*`):** Added a per-boot 192-bit `SecureRandom` capability token in `CustomApiProxyServer` (`CoreRuntimeState.customApiControlToken`, wired by `CoreServerService` and exported to the core via `AGY_CUSTOM_API_URL` and `AGY_CUSTOM_API_TOKEN` in `CoreEnvironment`). Added two strictly local, constant-time-authenticated endpoints (`X-Agy-Custom-Api-Token`, never forwarded upstream):
  - `GET /_agy/custom-api/models`: returns only enabled providers (`CustomApiPrefs.getEnabledProvidersForAgent`) with hostname-only `host`, protocol, allowed `models` list, and orchestrator/thinking metadata—never exposing API keys, OAuth tokens, full URL paths, or disabled providers.
  - `POST /_agy/custom-api/subagent-route`: validates provider enabled status, model allowlist membership, and thinking level (`auto`/`off`/`minimal`/`low`/`medium`/`high`/`xhigh`), supports automatic unique-provider resolution or explicit `providerId` disambiguation (returning HTTP 409 with `matchingProviders` on ambiguity), and issues an opaque in-memory handle (`[[agy-route:<uuid>]]`).
- **Subagent override routing without HTTP 409:** Extended `CustomApiRoutes` with `registerSubagent(...)` (`subagentOverride = true`) so `CustomApiRoutes.take(...)` still scans only `systemInstruction` (never `contents[]`), strips all markers cleanly, and lets a single valid subagent override handle supersede an inherited parent session/orchestrator route across Native, Custom Single-Model, Hybrid Custom+Native Orchestrator, and Pure Custom Dual-Model Orchestrator sessions while keeping conflicting, expired, forged, or revoked handles fail-closed (HTTP 409/503).
- **Bundled `agy-custom-models` CLI helper & agent docs:** Installed `$HOME/runtime/bin/agy-custom-models` in `ShellBridgeInstaller` (supporting `list` and `route --model <id> [--provider <id>] [--thinking <level>] [--marker-only]` via `python3` with a zero-cmdline-secret `curl -K -` fallback). Updated bundled `core/seed/AGENTS.md` and `config/AGENTS.md` to `rev: 4` and added the `rev: 3` SHA-256 to `OnboardingSeeder.KNOWN_BUNDLED_AGENTS_SHA256` for seamless unmodified upgrades.
- **Offline & loopback regression tests:** Added `tools/tests/CustomApiSubagentRoutingTest.java` verifying control-plane auth, sanitized catalog isolation, provider disambiguation, cross-provider/multi-mode subagent overrides, thinking-level propagation, and fail-closed revocation, alongside end-to-end loopback `agy-custom-models` CLI verification for both `python3` and `curl` fallback paths.

## v2.43.10-fix12 (versionCode 93)

Hardened the frontend media/attachment pipeline and local proxy streaming, `Content-Encoding` handling, and latency telemetry across both standard and region-bypass editions.

### What's Changed

- **Frontend media encoding & thumbnail performance:** Extended `e5b` in `web/patch_main.py` with signature-verified JPEG (`/9j/`) and WebP (`UklGR`) fast-paths so compressed images skip canvas re-encoding and quality bloat while mislabeled images still normalize safely. Fast-pathed small thumbnails (`<= 20 KB`) to JPEG `0.65` with white-matte compositing (`destination-over` `#ffffff`) for transparent PNG/WebP, capped `o5a` video thumbnail frame capture to 320px longest edge, and replaced byte-by-byte string concatenation in `zy` with chunked 8192-byte Base64 conversion.
- **Queued compression prompt, sequential decoding & clipboard paste batching:** Updated `web/src/core/image-compress-prompt.js` to queue overlapping prompts instead of cancelling prior selections, run precompression sequentially so Cancel/Original immediately stops decoding remaining images, snapshot file lists when `DataTransfer` is unavailable in `fSb`, and expose `window.__agHandlePastedImage` so `k5b_paste` groups same-tick multi-image pastes into one modal while awaiting delivery and propagating errors.
- **Proxy latency, SSE termination & strict `Content-Encoding` validation:** Updated `CustomApiProxyServer.java` to replace blind HTTP 400 `reasoning.summary` retries on ChatGPT OAuth and official OpenAI Responses with explicit `isUnsupportedReasoningSummaryError` matching (avoiding duplicate POST latency on unrelated 400s), preserve HTTP 200 connection pooling on ChatGPT OAuth, record monotonic `System.nanoTime()` `uploadMs`/`headersMs`/`firstDataMs`/`firstTextMs`/`totalMs` telemetry with larger 64 KB/8 KB buffers, finish SSE immediately on `response.completed`/`response.incomplete` (Responses) and `message_stop` (Anthropic) without waiting for EOF, and validate `Content-Encoding` strictly in `decodeRequestBody` (failing closed with HTTP 400 on unsupported coding chains, corrupt/truncated gzip, or non-JSON garbage while preserving valid gzip official passthrough and stripping stale headers on rewritten/plain-JSON requests).
- **Behavioral offline regression tests:** Expanded `tools/tests/GptToolImageCompatTest.java` (qualified `summary` retry, strict gzip/coding & size cap, and open-pipe Responses/Anthropic terminal stream completion before EOF) and `tools/tests/image-compress-prompt-test.cjs` (VM execution of extracted patched `e5b`, `o5a`, and `zy`, sequential cancel, queued prompts, and same-tick multi-image paste batching).

## v2.43.10-fix11 (versionCode 92)

Added a user-controlled image compression choice dialog at chat attachment selection time and fixed media/streaming first-token latency (TTFT) across official subscription, ChatGPT OAuth, and Custom API relay sessions for both standard and region-bypass editions.

### What's Changed

- **User-controlled image compression prompt on upload:** Added `web/src/core/image-compress-prompt.js` (bundled into `bridge.core.js` via `web/src.manifest`) and an idempotent `fSb` file-selection hook in `web/patch_main.py`. Selecting compressible raster images (PNG/JPEG/WebP/BMP/HEIC/HEIF/AVIF) opens a touch-friendly, theme- and locale-aware modal (zh-CN / zh-TW / en) showing thumbnails, original size, and asynchronously computed compressed size/savings (max 1280px longest edge, JPEG quality 0.82, white matte for transparent PNGs, keeping original when already optimal) with three actions: **Compress & Upload**, **Upload Original**, and **Cancel**. Non-image files and GIFs bypass the prompt immediately, and mixed batches compress only eligible images while preserving other files untouched.
- **ChatGPT OAuth incremental SSE streaming TTFT fix:** Updated `CustomApiProxyServer.readChatGptStream` to process and flush Responses SSE events incrementally as each line arrives instead of buffering the entire stream until EOF, eliminating multi-minute first-token waits while preserving item/call deduplication and error handling.
- **Zero-parse official media passthrough & lower memory pressure:** Added byte-level `containsAscii(bodyBytes, "agy-route:")` fast passthrough for official Google requests (avoiding multi-megabyte `String` and `JSONObject` allocations on large image/video payloads), enabled `setFixedLengthStreamingMode(bodyBytes.length)` on `forwardOfficial`, exact-size reads in `readRequestBody`, and zero-String raw byte scanning in `estimateTokensFromRequestBody`.
- **Offline regression tests:** Added `tools/tests/image-compress-prompt-test.cjs` and extended `tools/tests/GptToolImageCompatTest.java` (including `PipedInputStream` incremental TTFT verification for `readChatGptStream` and `containsAscii`).

## v2.43.10-fix10 (versionCode 91)

Fixed HTTP 409 routing errors when subagents or auxiliary worker requests run under mixed (`executorSource="native"`) or dual-model Custom API Orchestrator configurations across both standard and region-bypass editions.

### What's Changed

- **Subagent & child-model Orchestrator routing fix:** Split `CustomApiProxyServer.requestPhase` so unmatched non-empty child/subagent models (such as `flash`, `flash_lite`, `pro`, or other explicit subagent models inheriting the parent's `[[agy-route:...]]` section) are distinguished from genuine planner/executor conflicts. For mixed routes (`nativeExecutor=true`, e.g. ChatGPT planner + native executor), unmatched child requests strip the route marker and forward cleanly to the official native endpoint without Custom API credentials; for pure custom dual-model routes (`executorSource="custom"`), unmatched child requests route to the provider's authorized `executor` model without leaking traffic to Google. True planner/executor conflicts, empty models, and disabled/deleted providers remain strictly fail-closed with sanitized diagnostic logs.
- **Native model switch marker cleanup:** Updated `agyPicker.attach` in `web/src/core/custom-model-picker.js` to strip any stale `[[agy-route:...]]` prompt section when switching back to a native model without mutating the original config object.
- **Offline regression tests:** Added `tools/tests/OrchestratorSubagent409Test.java` and extended `tools/tests/usage-panel-test.cjs` covering mixed/dual/same-target subagent routing, conflict/empty-model 409 rejection, deleted-provider isolation, and stale marker cleanup.

## v2.43.10-fix9 (versionCode 90)

Added unauthenticated `/api/status` `quota_per_unit` lookup and automatic USD balance conversion for New API quota display in Model Selector -> View Usage across both standard and region-bypass editions.

### What's Changed

- **Automatic New API USD conversion via `GET /api/status`:** After `GET /api/usage/token/` succeeds, `CustomApiUsage` now sends an unauthenticated same-origin HTTPS `GET <prefix>/api/status` request (no `Authorization` header, no redirects, bounded size/timeouts) to read `data.quota_per_unit` and passes it in the whitelisted usage DTO. When `/api/status` is unavailable or omits a valid positive `quota_per_unit`, the panel falls back cleanly to raw site quota units without failing the balance query.
- **USD formatting & account/token display priority:** Updated `agyPicker.UsageRows` to convert quotas with `USD = quota / quota_per_unit` (preserving negative values and 4-decimal precision for small non-zero amounts under `$0.01`). When `unlimited_quota: true`, `data.user_quota` (account remaining/used) is highlighted first above the unlimited token row; when `unlimited_quota: false`, outer token remaining/used is shown first with optional account balance on a separate line.
- **Updated offline regression tests:** Extended `tools/tests/CustomApiUsageTest.java` and `tools/tests/usage-panel-test.cjs` to cover unauthenticated `/api/status`, `quota_per_unit` USD conversion, and raw-unit fallback.

## v2.43.10-fix8 (versionCode 89)

Integrated ChatGPT official usage links and on-demand New API token quota queries into the Model Selector -> View Usage popover for both standard and region-bypass editions.

### What's Changed

- **Model Selector -> View Usage integration:** Added `agyPicker.UsageRows` inside the existing `model-selector-view-usage` popover below native Google usage (preserving native Google usage and `hidePlanAndUsage` visibility gates) with scrollable touch-friendly layout and click-propagation guards.
- **Shared ChatGPT OAuth usage entry:** Deduplicated enabled ChatGPT OAuth providers into a single shared row displaying sign-in status/email and an official `View official usage` link (`https://chatgpt.com/settings/usage`) when signed in, without calling private `backend-api` endpoints or fabricating plan percentages.
- **On-demand New API token balance query (`GET /api/usage/token/`):** Added `CustomApiUsage` and authenticated bridge `fetchCustomApiUsageAuth(authToken, providerId)` (accepting only saved provider IDs, bounded concurrency, strict HTTPS same-origin URL normalization preserving reverse-proxy subpaths, no arbitrary redirects, 64 KB response cap, and whitelisted DTO output without leaking raw error bodies, API keys, or token names). Users trigger queries manually per third-party provider; results keep token quota, `unlimited_quota`, and optional `user_quota` account balance clearly separated in raw site quota units (preserving zero and negative values).
- **Offline Java & Node regression coverage:** Added `tools/tests/CustomApiUsageTest.java` and `tools/tests/usage-panel-test.cjs` verifying URL/redirect guards, DTO whitelisting, provider isolation, unique patch idempotence, and UI behavior.

## v2.43.10-fix7 (versionCode 88)

Added OpenAI Images API (`/v1/images/generations` and `/v1/images/edits`) routing and automatic HTTP 4xx endpoint fallback for dedicated image-generation models, plus `prompt_cache_key` routing for official OpenAI endpoints across both standard and region-bypass editions.

### What's Changed

- **Dedicated image model routing & automatic fallback:** Routed known dedicated OpenAI-compatible image-generation models (`gpt-image-*`, `dall-e-*`, `flux*`, `seedream*`, `qwen-image*`, `imagen-*`, `ideogram*`, `recraft*`, `sdxl*`, etc.) directly to `/v1/images/generations` (JSON) or `/v1/images/edits` (`multipart/form-data` when the latest user turn attaches images). Added automatic fallback from `/v1/chat/completions` and `/v1/responses` whenever an upstream returns HTTP 400/404/405 indicating a dedicated image endpoint (such as `marketplace_per_request_unsupported_endpoint`), covering custom relay model slugs.
- **Clean image prompt extraction & inline chat rendering:** Unwrapped Antigravity's `<USER_REQUEST>` wrapper and stripped `<ADDITIONAL_METADATA>` timestamps before calling image endpoints, preserved `revised_prompt` and `usage` metadata, rendered returned `url` links directly as Markdown images, and persisted `b64_json` outputs into app-private `.gemini/antigravity-app/generated-images/` (bounded to the latest 100 images) alongside both Gemini `inlineData` and Markdown image links so generated images display directly in chat.
- **Official OpenAI `prompt_cache_key`:** Attached a deterministic opaque `prompt_cache_key` (`agy-<32-hex>`) derived from the conversation prefix on official `api.openai.com` Chat Completions and Responses requests to improve multi-turn Prompt Cache hit rates while omitting it on third-party relays and ChatGPT OAuth to avoid unknown-parameter errors.
- **Expanded offline regression tests:** Extended `tools/tests/GptToolImageCompatTest.java` to verify image model detection, `marketplace_per_request_unsupported_endpoint` fallback matching, `/images/generations` & `/images/edits` endpoint resolution, prompt cleanup, `b64_json`/`url` conversion, and `prompt_cache_key` stability across turns.

## v2.43.10-fix6 (versionCode 87)

Added GPT image generation and multimodal tool-calling compatibility across OpenAI Responses, ChatGPT OAuth, and OpenAI Chat Completions proxies for both standard and region-bypass editions.

### What's Changed

- **Multimodal tool output round-trip (`functionResponse` images):** Extracted supported inline images (`image/png`, `image/jpeg`, `image/webp`, `image/gif`, camelCase and snake_case, nested `parts`/`response.inlineData`, and `data:` URI `fileData`) from Gemini `functionResponse` blocks without dumping raw image Base64 into prompt text or leaking local file paths. OpenAI Responses and ChatGPT OAuth now send multimodal `function_call_output.output` arrays (`input_text` + `input_image`), while OpenAI Chat Completions keeps all `role="tool"` messages contiguous after `tool_calls` and appends a follow-up `role="user"` image attachment message only when tool outputs include images.
- **Responses `image_generation_call` & built-in tool handling:** Converted completed `image_generation_call` items (and supported Base64 `message` image blocks) into Gemini `inlineData` parts with `output_format` MIME mapping instead of dropping them or emitting spurious `functionCall` items, surfaced `refusal` blocks as visible text, and ignored hosted server-side tool items (`web_search_call`, `code_interpreter_call`, `file_search_call`, etc.). Preserved explicit `type:"image_generation"` tool config fields on the OpenAI Responses path while keeping ChatGPT OAuth `additional_tools` restricted to supported client `function`/`custom` tools (applying `strict: false` only to `function` tools).
- **Responses & ChatGPT SSE deduplication and EOF hardening:** Ignored non-final `image_generation_call.partial_image` preview frames, accumulated `function_call_arguments.delta`/`.done` without executing partial JSON, deduplicated `response.output_item.done` against `response.completed.output` by stable item ID / `call_id` (preventing duplicate tool calls, images, or streamed text), handled CRLF/keepalive/trailing-event-without-blank-line EOF boundaries, and preserved SIWC late-error protection before `response.completed`.
- **Offline regression suite:** Added standalone Java tests (`tools/tests/GptToolImageCompatTest.java` and `tools/tests/run-gpt-tools-tests.sh`) covering tool schemas, parallel `call_id` matching, multimodal `functionResponse`, `image_generation_call`, SSE deduplication/EOF, and ChatGPT `additional_tools`.

## v2.43.10-fix5 (versionCode 86)

Fixed persistent `3p_login_workspace_scope_denied` loops caused by reusing unverified ChatGPT OAuth client registrations across sign-in attempts for both standard and region-bypass editions.

### What's Changed

- **ChatGPT OAuth unverified registration reset:** Updated `ChatGptOAuth` so normal sign-in no longer reuses a stored `client_id` that lacks a verified `sub` or active `session`; instead it retains the stable `ext_agent_host_id` and starts a fresh dynamic registration so the user can choose an account and workspace in the browser. Verified registrations retain existing reauthorization behavior.
- **No persistence on failed token exchange:** Stopped persisting newly issued `client_id` values when `authorization_code` exchange fails with `invalid_grant`, returning a clear retryable expiration message without writing partial registration state.
- **Updated incomplete-registration UI guidance:** Hid the secondary account-switch button for incomplete registrations in Settings -> Models -> Custom API and updated localized hints (en / zh-CN / zh-TW) to explain that `Continue` will register again and prompt selecting a workspace the account belongs to.

## v2.43.10-fix4 (versionCode 85)

Fixed HTTP 409 routing errors when subagents run under same-model Custom API Orchestrator configurations, and improved browser-side workspace denial recovery for ChatGPT OAuth across both standard and region-bypass editions.

### What's Changed

- **Subagent & same-model Orchestrator routing fix:** Updated `CustomApiProxyServer` so paired Orchestrator requests where planner and executor resolve to the same authorized Custom API model route directly without failing on inherited subagent carrier enums, and added exact matching on nested `request.model` fields for wrapped requests while preserving strict HTTP 409 rejection for ambiguous or conflicting distinct-model pairs.
- **ChatGPT OAuth browser-denial recovery & registration state:** Distinguished initial storage loading from active browser sign-in in `ChatGptOAuth`, exposed unverified-registration state (`incompleteRegistration`) without leaking credentials, and added an explicit browser-denial cancel action in Settings -> Models -> Custom API with localized guidance (en / zh-CN / zh-TW) to stop waiting, prevent retry loops, and guide workspace/account switching.

## v2.43.10-fix3 (versionCode 84)

Fixed Custom API model labels reverting to native Gemini/Neon after sending the first message in a new conversation, and added isolated account/workspace switching with explicit `3p_login_workspace_scope_denied` handling for ChatGPT OAuth across both standard and region-bypass editions.

### What's Changed

- **New-conversation first-send model label fix:** Updated `web/patch_main.py` so optimistic conversation seeding writes `agyPicker.stableLabel(...)` instead of the friendly display label, keeping Custom API chat and Orchestrator selections (including provider, model ID, and thinking effort) intact after the first message is sent and preventing trajectory sync from overwriting them with native Gemini/Neon metadata.
- **ChatGPT OAuth workspace/account switching & denial handling:** Added an explicit `Use another account or workspace` action in Settings -> Models -> Custom API when signed out with an existing registration. Switching starts an isolated dynamic registration that preserves `ext_agent_host_id` and leaves the prior registration intact on cancel or failure. Added allowlisted detection for `3p_login_workspace_scope_denied` in OAuth callbacks and token errors with localized guidance (en / zh-CN / zh-TW) and explicit CSS visibility toggling.

## v2.43.10-fix2 (versionCode 83)

Improved touch selection for third-party Orchestrator models, added a direct ChatGPT OAuth entry in Settings -> Models, tightened OpenAI Chat response/stream parsing, and separated host identity from Custom API models for both standard and region-bypass editions.

### What's Changed

- **Touch Orchestrator picker & catalog refresh:** Split primary selection from thinking-effort selection on coarse-pointer devices in the Orchestrator submenu so third-party models can be selected directly with one tap while keeping the effort submenu on a separate trigger. Added focus/pointer catalog refresh when the proxy becomes active late, and replaced silent hiding with an explicit notice when no eligible native executor is loaded.
- **Direct ChatGPT OAuth button:** Added a top-level `ChatGPT OAuth` button under Settings -> Models -> Custom API that opens an existing ChatGPT provider or creates a new ChatGPT draft and scrolls straight to the sign-in control, with faster initial status polling.
- **OpenAI Chat stream/response parsing & schema safety:** Added fallback handling for relays that return non-SSE single JSON completions or error bodies, SSE `message` frames, array `content` parts, and legacy `function_call` payloads; skip non-JSON SSE keepalive frames; emit an explicit error with finish reason when upstream returns only reasoning or no text/tool calls; preserve literal `default`/`const`/`enum`/`examples` objects during schema normalization; and log sanitized HTTP 4xx request metadata for diagnostics.
- **Custom API model identity separation:** For Custom API requests only (leaving official Google requests and native Orchestrator execution unchanged), replaced the host Google DeepMind identity line inside `<identity>` and appended a note clarifying Antigravity as the host application along with the requested API model ID so third-party models do not infer that they are Gemini from host or skill text.

## v2.43.10-fix1 (versionCode 82)

Added Sign in with ChatGPT OAuth provider support in Custom API and fixed HTTP 400 tool schema errors in Orchestrator and XHigh thinking modes for both standard and region-bypass editions.

### What's Changed

- **ChatGPT OAuth provider (Sign in with ChatGPT):** Added `ChatGPT` as a provider protocol under Settings -> Models using the official open-source OAuth 2.0 + PKCE system-browser flow (`auth.openai.com` dynamic registration, JWKS RS256 ID token verification, Android Keystore AES-GCM encrypted token storage, automatic token refresh, sign-out revocation, and loopback callback outside reserved ports). All ChatGPT providers on a device share one local session, keep credentials isolated from WebView and API-key providers, fetch account-visible models from `https://api.openai.com/v1/models`, and route eligible requests to `https://api.openai.com/v1/responses` with streaming, tool declarations, and thinking effort support.
- **Orchestrator & XHigh Proto3 numeric enum fix:** Core v2.43.10 enables `protojson.MarshalOptions{UseEnumNumbers: true}` whenever `ThinkingLevel > 4` (Orchestrator default carrier and XHigh thinking), serializing `Schema.Type` (`1..7`), `ThinkingLevel` (`1..7`), and `FunctionCallingConfig.Mode` (`1..5`) as integers. `CustomApiProxyServer` now decodes these numeric enums back to valid JSON Schema types, thinking effort levels, and tool-choice modes across OpenAI Chat, OpenAI Responses, ChatGPT, Anthropic, and Gemini relays, resolving upstream HTTP 400 `Invalid schema for function` errors.

## v2.43.10 (versionCode 81)

Android upstream v2.43.10 integrated for both standard and region-bypass editions, with multi-provider Custom API, in-list thinking effort selection, Orchestrator executor routing, and M556/catalog hardening.

### What's Changed

- **Android upstream 2.43.10 (`go1.28-20261211-RC00`):** Updated `language_server` core, Host Mode, official Remote Control, native voice AEC, 31-locale UI, terminal extra keys, media zoom gestures, multi-profile ports, Android 10/11 WebView fixes, and updated dual-edition (`antigravity.apk` and `antigravity-region-bypass.apk`) patch pipeline.
- **Multi-provider Custom API:** Added `+` provider management in Settings -> Models with independent enable toggles, per-provider URL/protocol/key/catalog isolation, saved key privacy (`hasApiKey` only; raw keys are never returned to the frontend), and automatic migration from legacy single-provider settings to `providers_v1`.
- **Model dropdowns & thinking effort in model menus:** Fetched models can now be picked directly from dropdowns for pinned, planner, and executor fields; thinking intensity (`Auto`, `Off`, `Minimal`, `Low`, `Medium`, `High`, `XHigh`) is selectable directly in both chat and Orchestrator model menus and saved per provider/model.
- **Orchestrator executor source & route separation:** Added per-provider executor source selection (`Built-in model` to follow native Orchestrator settings or pick an eligible native executor, or `Current API provider` for a separate or same custom model), backed by exact planner/executor slot matching and strict credential separation between official and relay requests.
- **M556 & model-catalog hardening:** Excluded `MODEL_PLACEHOLDER_M556` from automatic custom formatting/pairing, prevented stale queued model configs from overwriting newly validated selections, and changed failed model-catalog fetches to return retryable HTTP 503 instead of caching an empty catalog.
- **UI alignment & copy cleanup:** Aligned custom model rows and Settings controls to current native menu, switch, and primary-button resources, removed decorative status labels across UI and updater dictionaries, and kept Original and Upstream appearance styles independently of light/dark mode.

## v2.41.2-fix8 (versionCode 80)

Three selectable interface styles added.

### What's Changed

- **Three interface styles:** Settings -> Appearance now switches between Original, Upstream, and This repo. Style is independent from light/dark mode and saved separately.
- **Upstream touch adjustments:** The Upstream style keeps original colors while improving coarse-pointer hit areas, viewport height handling, safe-area spacing, and wide-panel limits.
- **Repository palette:** This repo uses a restrained graphite and teal palette for both dark and light modes and restores the original colors exactly when another style is selected.



## v2.41.2-fix7 (versionCode 79)

Custom API models are now an independent option in both the chat model list and Orchestrator submenu. Official models are preserved and still route directly to Google when selected.

### What's Changed

- **Separate Custom API choices:** Added a Custom API section below the native model list and inside Orchestrator, backed by the saved relay model catalog rather than replacing an official model's name or quota display.
- **Per-request routing:** Added opaque local route handles on each generated request, so separate conversations can use different relay models at the same time without a global model override.
- **Orchestrator roles:** Custom planners can be selected from the Orchestrator submenu; an executor remains individually configurable and follows the selected planner when left blank.
- **Credential and catalog isolation:** Native requests keep Google credentials and the original model catalog, while relay credentials are only sent for explicitly selected custom models.


## v2.41.2-fix6 (versionCode 78)

Fixed tool schema 400 errors (`"1" is not of type "integer"`), tool call ID queue mismatches, mid-stream error swallowing, Gemini/Anthropic model list & header issues, duplicate retry billing on read timeouts, and HTTP request parsing edge cases.

### What's Changed

- **Fixed OpenAI / JSON Schema 400s from Proto3 Tool Schemas:**
  - Converted Proto3 stringified `int64` JSON Schema bounds (`minItems`, `maxItems`, `minLength`, `maxLength`, `minProperties`, `maxProperties`, and snake_case variants) into JSON integers, normalized `type` arrays / `any_of`, stripped `TYPE_UNSPECIFIED`, ensured missing `items` on `array` schemas and root `type: "object"`, and added `parametersJsonSchema` fallback.
  - Mapped explicit Gemini `toolConfig.functionCallingConfig` (`NONE` / `ANY`) to OpenAI Chat, OpenAI Responses, and Anthropic `tool_choice` (automatically omitting forced `tool_choice` when Anthropic extended thinking is active).
- **Fixed Tool Call ID Matching & Multimodal Responses Translation:**
  - Consumed explicitly matched `functionResponse.id` entries from the pending FIFO queue so mixed explicit/generated IDs no longer collide across turns, and replaced constant orphan fallback IDs with unique deterministic IDs.
  - Added `inlineData` support (images and decoded text) and proper text-before-tool ordering in `buildOpenAiResponsesRequest`, preserved binary attachment placeholders in `extractFunctionResponseContent`, and logged non-object tool arguments.
- **Fixed Mid-Stream Error Handling, Retry Safety, and Model Listing:**
  - Propagated upstream SSE `error` / `response.failed` events across OpenAI Chat, OpenAI Responses, Anthropic, and Gemini streams instead of emitting fake `finishReason: "STOP"` completions; flushed unfinished Anthropic `tool_use` blocks on clean EOF and mapped `refusal` / `incomplete` finish reasons.
  - Prevented `postWithRetry` from retrying `SocketTimeoutException` after the request body was already sent (avoiding duplicate generation/billing while retaining stale keep-alive and transient `502`/`503`/`504` recovery) and bounded retry error preview reads.
  - Reused cross-protocol `fetchUpstreamModelsJson` in `handleModelsList` with protocol-aware fallbacks, tightened `isModelsEndpoint`, included `baseUrl` + `protocol` in the `/v1internal:fetchAvailableModels` cache key, and added default-badge fallback labeling.
- **Fixed Gemini Routing, Auth Headers, Thinking Detection, and HTTP Robustness:**
  - Passed `wrapV1Internal` into `handleGeminiFromV1Internal` (avoiding unwanted `{"response":...}` wrapping on standard Gemini paths and preventing double-wrapping), stripped leading `models/` from overrides, and stopped sending `Authorization: Bearer` alongside `x-goog-api-key` for API keys on `googleapis.com` (plus case-insensitive `Bearer` stripping across all protocols).
  - Tightened OpenAI/Anthropic/Gemini reasoning model pattern boundaries, set `includeThoughts: false` for Gemini 3 when thinking is `off`, handled `HTTPS://` / bare scheme in `CustomApiPrefs.normalizeBaseUrl`, added hyphenated `xhigh` aliases, prevented base64 media payloads from inflating `:countTokens` estimates, and hardened chunked / `Content-Length` HTTP request body reading with strict EOF and size checks.

## v2.41.2-fix5 (versionCode 77)

Fixed missing tool results (74-step blind loops & Claude 400s), stale Keep-Alive `Proxy error (OpenAI): null` 502s, `gpt-6*` model compatibility, and Auto-mode `/v1/responses` timeouts.

### What's Changed

- **Fixed Lost Tool Outputs on Gemini 4 / Antigravity CCPA (`role: "model"` `functionResponse`):**
  - Antigravity 2.41.1 (`ccpa.buildRequest`) emits `functionResponse` parts inside `role: "model"` content blocks when a Gemini 4 model is selected in the UI.
  - `buildOpenAiChatRequest` previously ignored `functionResponse` inside `role: "model"` and inserted an empty `assistant` message instead, making models completely blind to `run_command` / `write_file` / `read_file` outputs and causing infinite loops; `buildAnthropicRequest` placed `tool_result` inside `role: "assistant"` causing 400 errors.
  - Both builders now extract `functionResponse` regardless of incoming `role` (emitting standard OpenAI `role: "tool"` and Anthropic `role: "user"` `tool_result`), and also decode `functionResponse.parts` and `text/*` `inlineData` payloads.
- **Fixed `HTTP 502: Proxy error (OpenAI): null` & Transient Overload Errors:**
  - Added `postWithRetry` across all four LLM handlers: automatically retries once on a fresh `Connection: close` socket when Android `HttpURLConnection` hits a dead pooled Keep-Alive connection (`EOFException`), and performs one fast 1.5s retry on transient `502`/`503`/`504` responses before streaming starts.
  - Added `headersWritten` guard so mid-stream errors never inject a second HTTP header into an active SSE stream, and formatted all exceptions with class names instead of `null`.
- **Fixed `gpt-6*` Recognition & Prevented 30s `/v1/responses` Stalls:**
  - Added `gpt-6*` / `gpt-7*` / `astra` / `sol` to OpenAI reasoning model detection (stripping unsupported sampling params and using `max_completion_tokens`).
  - Kept OpenAI-family models on `/v1/chat/completions` in `Auto` protocol mode unless the Base URL explicitly points to `/responses` (avoiding 30s timeouts on relays whose `/v1/responses` tool support hangs).
  - Ignored stale internal placeholder names (`gemini-4-*`) in Orchestrator overrides when routing to third-party relays.

## v2.41.2-fix4 (versionCode 76)

Fixed Prefix Prompt Caching invalidation ("cache billed as fresh input") and added full multi-model thinking-effort compatibility.

### What's Changed

- **Fixed Prompt Cache Miss / "Cache Treated as Input":**
  - Replaced random `UUID.randomUUID()` tool call IDs across OpenAI Chat, OpenAI Responses, and Anthropic builders with deterministic SHA-256 IDs (`deterministicCallId`) plus FIFO queue matching so multi-turn history prefixes stay byte-identical across turns and actually hit upstream Prefix Caching.
  - Sorted JSON keys in tool schemas (`normalizeSchemaTypes`) and tool call/result payloads (`canonicalJson*`) to prevent Go map serialization drift from invalidating caches.
  - Removed misplaced `cache_control` from `buildOpenAiChatRequest`; merged consecutive same-role messages in `buildAnthropicRequest`; added `anthropic-beta: prompt-caching-2024-07-31` for relay compatibility; prevented empty-block `cache_control` 400s and double-counting `cache_read_input_tokens` in usage reporting.
  - Stripped Google-internal `cachedContent` handles when forwarding Gemini requests to third-party relays.
- **Full Thinking Effort Compatibility (Auto / Off / Minimal / Low / Medium / High / XHigh):**
  - In `Auto` mode, reads native `generationConfig.thinkingConfig` (`thinkingLevel` / `thinkingBudget` / `includeThoughts`) and model name suffixes instead of silently dropping them.
  - Gemini 3 uses `thinkingLevel` (`MINIMAL`/`LOW`/`MEDIUM`/`HIGH`, Pro minimum `LOW`) and removes conflicting `thinkingBudget`; Gemini 2.5 uses numeric `thinkingBudget` (`2.5-pro` minimum `128`) and removes conflicting `thinkingLevel`; older Gemini models strip `thinkingConfig`.
  - Claude Extended Thinking (`thinking.budget_tokens`) only sent to Claude 3.7+/4+ models (never Claude 3.5), clamped to `[1024, 32768]` with `max_tokens` auto-adjusted.
  - OpenAI / DeepSeek / Grok / Qwen: maps effort safely per model (`o1`/`o3`/`o4` to `low`/`medium`/`high`, `gpt-5*` supports `minimal`, `grok-3-mini` to `low`/`high`), omits `reasoning_effort` on `deepseek-reasoner`/`r1` and non-reasoning models to avoid 400 errors.

## v2.41.2-fix3 (versionCode 75)

Optimized Custom API token usage, prompt caching, and control-plane latency.

### What's Changed

- **Anthropic Prompt Caching & Accurate Usage Accounting:**
  - Automatically attaches `cache_control: {"type": "ephemeral"}` to large `system` prompts, the last `tool` definition, and the previous history turn in Anthropic requests, cutting repeated input token cost and prefill latency.
  - Sums `cache_creation_input_tokens` and `cache_read_input_tokens` into `promptTokenCount` and reports `cachedContentTokenCount` for both Anthropic and OpenAI/DeepSeek responses.
- **Accurate `:countTokens` Estimation:**
  - Replaced raw `bodyBytes.length / 4` estimation with ASCII/CJK-aware token estimation so Chinese prompts no longer distort context-window compaction triggers.
- **Eliminated Repeated Control-Plane Stalls & Added Latency Diagnostics:**
  - Cached `/v1internal:fetchAvailableModels` responses for 5 minutes and added a local fallback when Google's control-plane endpoint is unreachable, preventing repeated 3.5s–8s timeout stalls.
  - Enabled `setFixedLengthStreamingMode` across all LLM upstream handlers to avoid redundant memory buffering and logged `reqBytes`, `code`, and `headersMs` for quick latency diagnosis.

## v2.41.2-fix2 (versionCode 74)

Fused Custom API configuration into **Settings → Models**, further improved TTFT, and fixed Orchestrator Planner/Executor routing.

## v2.41.2-fix1 (versionCode 73)

Restored the Custom API & Permissions UI entries and optimized proxy latency, protocol formatting, and thinking depth handling for DeepSeek, GPT, Claude, and Gemini relays.

### What's Changed

- **Restored Custom API & Permissions UI:** Re-added `src/core/custom-api-bridge.js` and `src/core/permissions-bridge.js` to `web/src.manifest` so Settings and the fused model picker show Custom API configuration, model list, thinking depth pills, and orchestrator routing.
- **Faster Time-To-First-Token (TTFT):**
  - Disabled upstream gzip buffering (`Accept-Encoding: identity`) and added `X-Accel-Buffering: no` on SSE streams so relays/CDNs flush the first token immediately instead of buffering 4–16 KB.
  - Enabled HTTP Keep-Alive connection reuse (closing streams cleanly instead of tearing down TCP+TLS sockets via `conn.disconnect()` on normal responses).
  - Enabled `TCP_NODELAY` on local loopback sockets and shrunk SSE reader buffer to 1 KB.
  - Reduced control-plane fallback timeout to 5s connect / 10s read so unreachable Google endpoints fail fast.
- **Protocol & Thinking Depth Compatibility (DeepSeek / GPT / Claude / Gemini):**
  - **Claude (Anthropic):** Removed duplicate `thinking` block overwrite that dropped `budget_tokens` and caused 400 errors; cleanly sends `thinking: {type: "enabled", budget_tokens}` and strips `temperature`/`top_p` only when thinking is enabled.
  - **OpenAI & DeepSeek:** Sends `reasoning_effort` only to reasoning-capable models (preventing 400s on `gpt-4o` / `deepseek-chat`); strips incompatible sampling params for both OpenAI reasoning models (`o1`/`o3`/`o4`/`gpt-5*`) and DeepSeek Reasoner (`deepseek-reasoner`/`r1`).
  - **Gemini:** Injects `thinkingConfig` (`thinkingBudget` + `includeThoughts: true`) only on Gemini 2.5+/3+ thinking models so thought tokens stream immediately and older models don't reject the field.

## v2.41.2 (versionCode 72)

Aligned with upstream [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) v2.41.2 and upgraded Custom API / Relay model selection, thinking effort, orchestrator routing, and protocol handling.

### What's Changed

- **Upstream Alignment (v2.41.2):**
  - Port 45157 orphan-core reaper and atomic runtime verification (`CoreProcessSupervisor`, `CoreInstaller` RUNTIME_LOCK), plus splash retry with forced runtime re-extract on integrity failures.
  - Background agent completion notifications (`NotificationBridge` + web `notification-bridge.js`).
  - Touch/tablet Executor & Planner model submenu rework (upstream `touch_model_menu`).
  - Web UI restored to the upstream original (`index.html`, `main.js`, i18n dictionaries).
- **Custom API / Relay Upgrades:**
  - Native Model Picker fusion with thinking effort control and Custom Orchestrator routing.
  - Reasoning-style OpenAI models (`o1` / `o3` / `o4` / `gpt-5*`) strip sampling params and use `max_completion_tokens`.
  - Fixed endpoint protocol routing across OpenAI Chat, OpenAI Responses, Anthropic Messages, and Gemini Native.

## v2.41.1-fix10 (versionCode 71)

Actually, I didn't really fix it in the last version either, so I'm fixing it again in this one haha.

## v2.41.1-fix9 (versionCode 70)

Fixed and upgraded the **Custom API / Relay** integration in **Settings → Application**:
- **Fixed API Key Input & IME Focus Loss:** Anchored the Custom API card after the Permissions section (eliminating DOM re-insertion conflicts with `permissions-bridge.js`), skipped card DOM mutations while any input is focused, blocked global keyboard shortcut interception on inputs, and added a Show/Hide toggle for the API Key field.
- **Fixed Custom API & Model Routing:** Routed both `--api_server_url` and `--cloud_code_endpoint` (`/v1internal:streamGenerateContent`, `/v1internal:generateContent`, `/v1internal:countTokens`) through the custom API dispatcher when enabled so all model requests strictly use the user-configured endpoint and model override instead of falling back to Google's default models, while transparently forwarding non-LLM Cloud Code control-plane calls.
- **UI & Copy Polish + Auto Model List:** Aligned mobile card layout with native Application settings (zh-TW / zh-CN / en), removed redundant proxy protocol status text, and added automatic upstream model list fetching across OpenAI, Anthropic, and Gemini endpoints.

## v2.41.1-fix8 (versionCode 69)

Also fixed in-app updater `GitHub API HTTP 403` rate-limit errors by adding an automatic `releases/latest` web redirect fallback.

Added multi-protocol **Custom API / Relay** support in **Settings → Application → Custom API / Relay** with an in-process local translation proxy (`CustomApiProxyServer`), supporting **Auto-Detect**, **OpenAI Chat Completions (`/v1/chat/completions`)**, **OpenAI Responses (`/v1/responses`)**, **Anthropic Messages (`/v1/messages`)**, and **Gemini Native (`/v1beta`)**, plus optional API Key and Model Override with one-tap Save & Relaunch and Reset.

## v2.41.1-fix7 (versionCode 68)

Fixed the `--region-bypass` edition (`antigravity-region-bypass.apk`) on core `2.41.1`: removed the unscoped `SIG_CLI` regex that corrupted gRPC `buffer.(*Unbounded).Load` and `DocumentCacheState`, and replaced it with a Go `pclntab`-scoped `authclient.checkFreeTierEligibility` bypass alongside `PersonalAuthValidator.Validate` and voice gate patches.

## v2.41.1-fix6 (versionCode 67)

Added a full-screen multi-language Permissions Setup page shown on first launch and once after updating (covering All Files Access, Notifications, Battery Optimization, Install Unknown Apps, Microphone, Camera, Root `su`, and Shizuku/Sui, with one-tap Grant All, language switching, and an Enter Antigravity button at the bottom), and integrated a live Permissions section into Settings → Application to grant permissions or reopen the guide anytime.

## v2.41.1-fix5 (versionCode 66)

Rewrote default `AGENTS.md`: removed hardcoded paths in favor of dynamic `$HOME`/`$PREFIX`/`$TMPDIR`, added dynamic `rish` privilege checks and cross-app UI automation via stdout redirection, added ownership/SELinux/anti-hang safety guardrails, and documented full `agy-daemon`/`agy-notify` commands.

## v2.41.1-fix4 (versionCode 65)

If you have OCD, just click this.

## v2.41.1-fix3 (versionCode 64)

I don't feel like explaining what was updated.

## v2.41.1-fix2 (versionCode 63)

Addressed several intermittent legacy phenomena whose root causes and trigger mechanisms remain not entirely understood even by the developer, leaving the system more stable on some ineffable level.

## v2.41.1-fix1 (versionCode 62)

Android ARM64 port based on official Google Antigravity 2.41.1.

### Downloads

| File | Description |
| :--- | :--- |
| `antigravity.apk` | Standard build with original Google account and region checks (`com.agy`, port 45157) |
| `antigravity-region-bypass.apk` | Region bypass build with account eligibility and voice gate patches (`com.agy`, port 45157) |
| `SHA256SUMS.txt` | SHA-256 checksums for both APK files |

### What's Changed

- **Core 2.41.1 & Fixes:** Aligned with official core 2.41.1. Fixed the region bypass patches for 2.41.1, disabled the incompatible desktop command sandbox on Android, and kept compatibility for Android 7–16 and ARMv8.0-A CPUs.
- **Runtime Tools:** Bundled native Rust `agy-box` (`pkg`, `agy-daemon`, `agy-notify`, `agy-fix-paths`) and the Bionic Go DNS bridge.
- **Plugins & Reverse Engineering:** Bundled Craft Anything (302 MCP tools) and native ARM64 Ghidra 12.1.4 (with `craft-ghidra-setup`), plus the Android plugin marketplace and official plugin OAuth login.
- **UI & Features:** Multi-language interface (English, Chinese, Russian, Spanish, Arabic RTL, and more), Live Voice Chat, custom Gemini API Key support in Settings, Desktop Mode toggle in Appearance settings, PDF viewer, Backup & Restore, and background stream recovery.
- **System Integration:** Universal Sui / Shizuku support, SAF external file access (`DocumentsProvider`), rootless USB-C OTG bridge, WakeLock and idle auto-stop controls, and in-app updates matching the installed edition.
- **In-Place Upgrade:** Signed with the same keystore so you can install directly over older `com.agy` builds without losing logins or local projects.

### Attribution & Disclaimer

Combines work from [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache-2.0) and [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android) (Non-Commercial & Mandatory Attribution / Apache-2.0), using official Linux ARM64 core binaries from [Google Antigravity](https://antigravity.google) (2.41.1). See [LICENSE](LICENSE) and [NOTICE](NOTICE). Unofficial build for personal, educational, and non-commercial use only; provided as-is without warranty.
