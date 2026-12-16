package com.agy.ui.webview;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.WebResourceResponse;

import com.agy.bridge.AndroidBridge;
import com.agy.theme.ThemeManager;
import com.agy.util.MimeTypes;
import com.agy.util.TrustedCoreOrigin;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

/**
 * Intercepts only:
 * 1) `/__agy_android__/*` — serves lightweight Android WebView shims bundled
 *    under `assets/web/generated/`.
 * 2) Main-frame HTML document (`GET /` or `GET /index.html`) — fetches the live
 *    HTML from core 2.41.1+ and injects the Android bridge + shim tags.
 *
 * All core UI bundles (`/main.js`, CSS, Prism, workers, icons) and RPC/streaming
 * requests pass straight through to the active language_server so Android stays
 * on the exact same UI and protocol revision as Desktop.
 */
public final class LocalAssetServer {

    private static final String TAG = "WebViewHost";
    private static final String SHIM_PREFIX = "/__agy_android__/";

    public WebResourceResponse intercept(Context context, Uri uri, String method,
                                         boolean isForMainFrame, AndroidBridge bridge,
                                         ThemeManager theme) {
        if (context == null || uri == null || bridge == null || !"GET".equalsIgnoreCase(method)) {
            return null;
        }
        int enginePort = bridge.getEnginePort();
        if (!TrustedCoreOrigin.matches(uri, enginePort)) {
            return null;
        }
        String path = uri.getPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }

        // 1. Serve lightweight Android shim scripts from APK assets/web/generated/
        if (path.startsWith(SHIM_PREFIX)) {
            return serveShimAsset(context, path.substring(SHIM_PREFIX.length()));
        }

        // 2. Intercept main-frame HTML to inject Android bridge & mobile shims
        if (isForMainFrame && ("/".equals(path) || "/index.html".equals(path))) {
            return serveInjectedCoreHtml(uri, bridge, theme);
        }

        // 3. Pass everything else (main.js, CSS, workers, RPC, /auth) directly to core
        return null;
    }

    private WebResourceResponse serveShimAsset(Context context, String relPath) {
        if (relPath == null || relPath.isEmpty()
                || relPath.contains("..") || relPath.contains("\\") || relPath.startsWith("/")) {
            return null;
        }
        String assetPath = "web/generated/" + relPath;
        try {
            InputStream in = context.getAssets().open(assetPath);
            String mime = MimeTypes.getMimeType(relPath);
            String encoding = MimeTypes.isTextMime(mime) ? "UTF-8" : null;
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-cache");
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, in);
        } catch (Exception e) {
            Log.w(TAG, "shim asset missing: " + assetPath, e);
            return null;
        }
    }

    private WebResourceResponse serveInjectedCoreHtml(Uri uri, AndroidBridge bridge,
                                                      ThemeManager theme) {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL(uri.toString()).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setUseCaches(false);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            int code = connection.getResponseCode();
            if (code != 200) {
                Log.w(TAG, "core index.html returned HTTP " + code + "; falling back");
                return null;
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = in.read(chunk)) != -1 && buf.size() < 512 * 1024) {
                    buf.write(chunk, 0, n);
                }
            }
            String html = buf.toString("UTF-8");
            String injected = AppHtmlInjector.inject(html, bridge, theme);
            byte[] outBytes = injected.getBytes("UTF-8");

            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-cache, no-store, must-revalidate");
            headers.put("Content-Length", String.valueOf(outBytes.length));
            return new WebResourceResponse("text/html", "UTF-8", 200, "OK",
                    headers, new ByteArrayInputStream(outBytes));
        } catch (Exception e) {
            Log.w(TAG, "failed to inject core index.html; letting WebView load directly", e);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
