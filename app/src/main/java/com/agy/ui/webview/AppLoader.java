package com.agy.ui.webview;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.WebView;

import com.agy.bridge.AndroidBridge;
import com.agy.theme.ThemeColors;
import com.agy.theme.ThemeManager;
import com.agy.util.CoreUrl;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

/**
 * Loads the Hub UI bundled by the active language server (core 2.41.1+) using
 * a short-lived authenticated bootstrap token minted via POST /auth/mint.
 * LocalAssetServer intercepts the main HTML document to inject the lightweight
 * Android host bridge and mobile UI shims without shadowing core assets.
 */
public final class AppLoader {

    private static final String TAG = "WebViewHost";

    private AppLoader() {
    }

    public static void load(Context context, WebView webView, ThemeManager theme,
                            AndroidBridge bridge) {
        final int port = bridge.getEnginePort();
        // Paint the WebView in the persisted theme BEFORE loading so any frame
        // shown under the fading splash matches the in-app background.
        if (theme != null) {
            theme.applyToWebView(webView);
        }
        final String hostTheme;
        if (theme != null && theme.mode() == ThemeColors.MODE_DARK) {
            hostTheme = "dark";
        } else if (theme != null && theme.mode() == ThemeColors.MODE_LIGHT) {
            hostTheme = "light";
        } else {
            hostTheme = "system";
        }
        final String csrfToken = bridge.getCsrfToken();

        new Thread(new Runnable() {
            @Override
            public void run() {
                String origin = CoreUrl.startUrl(port);
                String bootstrap = mintBootstrapToken(origin, csrfToken);
                StringBuilder url = new StringBuilder(origin)
                        .append("?hostTheme=")
                        .append(hostTheme);
                if (bootstrap != null) {
                    url.append("#t=").append(bootstrap);
                }
                final String target = url.toString();
                webView.post(new Runnable() {
                    @Override
                    public void run() {
                        webView.loadUrl(target);
                    }
                });
            }
        }, "CoreUiBootstrap").start();
    }

    /** Mints the short-lived UI bootstrap token required by core 2.41.1+. */
    private static String mintBootstrapToken(String origin, String csrfToken) {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpsURLConnection connection = null;
            try {
                connection = (HttpsURLConnection) new URL(origin + "auth/mint").openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setUseCaches(false);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("x-codeium-csrf-token", csrfToken);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write("{}".getBytes("UTF-8"));
                }
                int code = connection.getResponseCode();
                if (code != 200) {
                    Log.w(TAG, "UI bootstrap endpoint returned HTTP " + code);
                    return null;
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (InputStream input = connection.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    int read;
                    while ((read = input.read(buffer)) != -1 && bytes.size() < 16 * 1024) {
                        bytes.write(buffer, 0, read);
                    }
                }
                String token = new JSONObject(bytes.toString("UTF-8"))
                        .optString("bootstrapToken", "");
                return token.isEmpty() ? null : Uri.encode(token);
            } catch (Exception e) {
                Log.w(TAG, "cannot mint UI bootstrap token (attempt " + (attempt + 1) + ")", e);
                if (attempt < 2) {
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        return null;
    }
}
