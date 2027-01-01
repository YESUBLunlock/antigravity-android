package com.agy.core;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Fetches New API token quota usage (GET /api/usage/token/) for saved enabled
 * third-party providers. Never accepts URL/credentials from WebView, never
 * follows arbitrary redirects, and returns only a whitelisted DTO.
 */
public final class CustomApiUsage {
    private static final int CONNECT_TIMEOUT_MS = 6_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int STATUS_CONNECT_TIMEOUT_MS = 4_000;
    private static final int STATUS_READ_TIMEOUT_MS = 5_000;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final String USAGE_PATH = "/api/usage/token/";
    private static final String STATUS_PATH = "/api/status";

    private CustomApiUsage() { }

    public static String fetch(Context context, String providerId) {
        if (context == null || providerId == null || providerId.trim().isEmpty()) {
            return errorJson("provider_unavailable");
        }
        JSONObject provider = CustomApiPrefs.snapshotProvider(context, providerId.trim());
        if (provider == null) {
            return errorJson("provider_unavailable");
        }
        String protocol = CustomApiPrefs.normalizeProtocol(provider.optString("protocol", CustomApiPrefs.PROTOCOL_AUTO));
        if (CustomApiPrefs.PROTOCOL_CHATGPT.equals(protocol)) {
            return errorJson("unsupported");
        }
        String key = stripBearer(provider.optString("apiKey", ""));
        if (key.isEmpty()) {
            return errorJson("missing_api_key");
        }
        String baseUrl = provider.optString("baseUrl", "");
        String target = endpoint(baseUrl);
        if (target == null) {
            return errorJson("unsupported");
        }
        String usageJson = fetchUrl(target, key, true);
        try {
            JSONObject parsed = new JSONObject(usageJson);
            if (parsed.optBoolean("ok", false)) {
                String statusUrl = statusEndpoint(baseUrl);
                Number qpu = statusUrl != null ? fetchQuotaPerUnit(statusUrl) : null;
                if (qpu != null && qpu.doubleValue() > 0) {
                    parsed.put("quotaPerUnit", qpu);
                    return parsed.toString();
                }
            }
        } catch (Throwable ignored) {
        }
        return usageJson;
    }

    static String fetchUrl(String url, String cleanKey, boolean allowNoSlashRetry) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Authorization", "Bearer " + cleanKey);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");

            int status = conn.getResponseCode();
            if (allowNoSlashRetry && url.endsWith("/")) {
                String noSlash = url.substring(0, url.length() - 1);
                boolean retry404 = (status == 404);
                boolean retrySameOriginRedirect = (status == 301 || status == 302 || status == 303
                        || status == 307 || status == 308)
                        && isSameOriginNoSlashRedirect(url, conn.getHeaderField("Location"));
                if (retry404 || retrySameOriginRedirect) {
                    conn.disconnect();
                    conn = null;
                    return fetchUrl(noSlash, cleanKey, false);
                }
            }

            if (status == 401 || status == 403) {
                return errorJson("auth_failed");
            }
            if (status == 429) {
                return errorJson("rate_limited");
            }
            if (status == 404 || status == 405 || status == 501 || (status >= 300 && status < 400)) {
                return errorJson("unsupported");
            }
            if (status != 200) {
                return errorJson("upstream_error", status);
            }

            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readBoundedUtf8(in, MAX_RESPONSE_BYTES);
            }
            if (body == null) {
                return errorJson("malformed_response");
            }
            return parse(new JSONObject(body)).toString();
        } catch (IOException io) {
            return errorJson("network_error");
        } catch (Throwable ex) {
            return errorJson("malformed_response");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * Resolves a strict HTTPS same-origin New API token usage endpoint, preserving
     * reverse-proxy subpaths while stripping known API leaf/version suffixes.
     */
    static String endpoint(String rawBaseUrl) {
        String prefix = originAndPrefix(rawBaseUrl);
        return prefix == null ? null : prefix + USAGE_PATH;
    }

    static String statusEndpoint(String rawBaseUrl) {
        String prefix = originAndPrefix(rawBaseUrl);
        return prefix == null ? null : prefix + STATUS_PATH;
    }

    private static String originAndPrefix(String rawBaseUrl) {
        if (rawBaseUrl == null) return null;
        String trimmed = rawBaseUrl.trim();
        if (trimmed.isEmpty()) return null;
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (Exception ignored) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) return null;
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) return null;
        String lowerHost = host.toLowerCase(Locale.US);
        if ("api.openai.com".equals(lowerHost)) {
            return null;
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null) rawPath = "";
        if (hasAmbiguousPath(rawPath)) {
            return null;
        }
        String prefix = stripKnownApiSuffixes(rawPath);
        int port = uri.getPort();
        String authority = port > 0 ? (host + ":" + port) : host;
        return "https://" + authority + prefix;
    }

    static Number fetchQuotaPerUnit(String statusUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(statusUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(STATUS_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(STATUS_READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            if (conn.getResponseCode() != 200) return null;
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readBoundedUtf8(in, MAX_RESPONSE_BYTES);
            }
            if (body == null) return null;
            return parseQuotaPerUnit(new JSONObject(body));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static Number parseQuotaPerUnit(JSONObject raw) {
        if (raw == null) return null;
        JSONObject data = raw.optJSONObject("data");
        Number n = data != null ? readStrictNumber(data, "quota_per_unit") : null;
        if (n == null && data == null) {
            n = readStrictNumber(raw, "quota_per_unit");
        }
        if (n == null || n.doubleValue() <= 0) return null;
        return n;
    }

    private static boolean hasAmbiguousPath(String rawPath) {
        if (rawPath.isEmpty()) return false;
        String lower = rawPath.toLowerCase(Locale.US);
        if (lower.contains("//") || lower.contains("\\") || lower.contains("%2f")
                || lower.contains("%5c") || lower.contains("%2e")) {
            return true;
        }
        for (int i = 0; i < rawPath.length(); i++) {
            char c = rawPath.charAt(i);
            if (c < 0x20 || c == 0x7f) return true;
        }
        String[] segments = rawPath.split("/");
        for (String seg : segments) {
            if (".".equals(seg) || "..".equals(seg)) {
                return true;
            }
        }
        return false;
    }

    private static String stripKnownApiSuffixes(String rawPath) {
        String p = trimTrailingSlashes(rawPath);
        if (p.isEmpty()) return "";
        String[] leafSuffixes = new String[]{
                "/chat/completions",
                "/responses",
                "/messages",
                "/images/generations",
                "/images/edits",
                "/models",
                "/api/usage/token",
                "/api/status"
        };
        String lower = p.toLowerCase(Locale.US);
        for (String suf : leafSuffixes) {
            if (lower.endsWith(suf)) {
                p = trimTrailingSlashes(p.substring(0, p.length() - suf.length()));
                lower = p.toLowerCase(Locale.US);
                break;
            }
        }
        String[] versionSuffixes = new String[]{"/v1beta", "/v1alpha", "/v1", "/openai"};
        for (String suf : versionSuffixes) {
            if (lower.endsWith(suf)) {
                p = trimTrailingSlashes(p.substring(0, p.length() - suf.length()));
                break;
            }
        }
        return p;
    }

    private static String trimTrailingSlashes(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '/') {
            end--;
        }
        return s.substring(0, end);
    }

    static boolean isSameOriginNoSlashRedirect(String requestUrl, String location) {
        if (requestUrl == null || !requestUrl.endsWith("/") || location == null || location.trim().isEmpty()) {
            return false;
        }
        try {
            URI base = new URI(requestUrl);
            URI loc = base.resolve(location.trim());
            if (!"https".equalsIgnoreCase(loc.getScheme())) return false;
            if (loc.getRawQuery() != null || loc.getRawFragment() != null || loc.getRawUserInfo() != null) {
                return false;
            }
            if (!equalsIgnoreCase(base.getHost(), loc.getHost())) return false;
            if (effectivePort(base) != effectivePort(loc)) return false;
            String basePath = base.getRawPath();
            String locPath = loc.getRawPath();
            if (basePath == null || !basePath.endsWith("/") || locPath == null) return false;
            return locPath.equals(basePath.substring(0, basePath.length() - 1));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() > 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a != null && a.equalsIgnoreCase(b);
    }

    /**
     * Parses a New API GET /api/usage/token/ response into a strict whitelisted DTO.
     * Preserves zero and negative balances, omits missing fields instead of faking 0,
     * and never copies raw messages, keys, or token names.
     */
    static JSONObject parse(JSONObject raw) {
        try {
            if (raw == null) return errorObject("malformed_response", 0);
            Object codeObj = raw.opt("code");
            Object successObj = raw.opt("success");
            boolean codeTrue = (codeObj instanceof Boolean) && (Boolean) codeObj;
            boolean successTrue = (successObj instanceof Boolean) && (Boolean) successObj;
            if (!codeTrue && !successTrue) {
                return errorObject("unsupported", 0);
            }
            JSONObject data = raw.optJSONObject("data");
            if (data == null) {
                return errorObject("malformed_response", 0);
            }
            if (data.has("object") && !data.isNull("object")) {
                Object objVal = data.opt("object");
                if (!(objVal instanceof String) || !"token_usage".equals(objVal)) {
                    return errorObject("unsupported", 0);
                }
            }

            Object unlimitedRaw = data.opt("unlimited_quota");
            if (data.has("unlimited_quota") && !data.isNull("unlimited_quota") && !(unlimitedRaw instanceof Boolean)) {
                return errorObject("malformed_response", 0);
            }
            boolean unlimitedToken = (unlimitedRaw instanceof Boolean) && (Boolean) unlimitedRaw;

            Number tokenAvailable = readStrictNumber(data, "total_available");
            Number tokenUsed = readStrictNumber(data, "total_used");
            Number tokenGranted = readStrictNumber(data, "total_granted");
            Number expiresAt = readStrictNumber(data, "expires_at");
            if (hasInvalidNumericField(data, "total_available")
                    || hasInvalidNumericField(data, "total_used")
                    || hasInvalidNumericField(data, "total_granted")
                    || hasInvalidNumericField(data, "expires_at")) {
                return errorObject("malformed_response", 0);
            }

            if (!unlimitedToken && tokenAvailable == null && tokenUsed == null) {
                return errorObject("malformed_response", 0);
            }

            JSONObject out = new JSONObject();
            out.put("fetching", false);
            out.put("ok", true);
            out.put("source", "newapi");
            out.put("unit", "quota");
            out.put("unlimitedToken", unlimitedToken);
            if (tokenAvailable != null) out.put("tokenAvailable", tokenAvailable);
            if (tokenUsed != null) out.put("tokenUsed", tokenUsed);
            if (tokenGranted != null) out.put("tokenGranted", tokenGranted);
            if (expiresAt != null && expiresAt.longValue() > 0) out.put("expiresAt", expiresAt.longValue());

            JSONObject userQuota = data.optJSONObject("user_quota");
            if (userQuota != null) {
                if (hasInvalidNumericField(userQuota, "total_available")
                        || hasInvalidNumericField(userQuota, "total_used")) {
                    return errorObject("malformed_response", 0);
                }
                Number accountAvailable = readStrictNumber(userQuota, "total_available");
                Number accountUsed = readStrictNumber(userQuota, "total_used");
                if (accountAvailable != null) out.put("accountAvailable", accountAvailable);
                if (accountUsed != null) out.put("accountUsed", accountUsed);
            }
            return out;
        } catch (Throwable ex) {
            return errorObject("malformed_response", 0);
        }
    }

    private static boolean hasInvalidNumericField(JSONObject obj, String key) {
        if (!obj.has(key) || obj.isNull(key)) return false;
        return readStrictNumber(obj, key) == null;
    }

    private static Number readStrictNumber(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null;
        Object v = obj.opt(key);
        if (!(v instanceof Number)) return null;
        double d = ((Number) v).doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) return null;
        if (Math.rint(d) == d && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
            return ((Number) v).longValue();
        }
        return d;
    }

    private static String stripBearer(String raw) {
        if (raw == null) return "";
        String k = raw.trim();
        if (k.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return k.substring(7).trim();
        }
        return k;
    }

    private static String readBoundedUtf8(InputStream in, int maxBytes) throws IOException {
        if (in == null) return null;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(chunk)) != -1) {
            total += n;
            if (total > maxBytes) return null;
            buf.write(chunk, 0, n);
        }
        return buf.toString(StandardCharsets.UTF_8.name());
    }

    public static String errorJson(String errorCode) {
        return errorObject(errorCode, 0).toString();
    }

    static String errorJson(String errorCode, int httpStatus) {
        return errorObject(errorCode, httpStatus).toString();
    }

    private static JSONObject errorObject(String errorCode, int httpStatus) {
        JSONObject out = new JSONObject();
        try {
            out.put("fetching", false);
            out.put("ok", false);
            out.put("source", "newapi");
            out.put("errorCode", errorCode != null ? errorCode : "upstream_error");
            if (httpStatus > 0) out.put("httpStatus", httpStatus);
        } catch (Throwable ignored) {
        }
        return out;
    }
}
