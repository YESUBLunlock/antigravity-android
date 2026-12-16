package com.agy.ui.webview;

import android.util.Log;

import com.agy.bridge.AndroidBridge;
import com.agy.theme.ThemeColors;
import com.agy.theme.ThemeManager;

import org.json.JSONObject;

/**
 * Injects the Android host bridge globals, native SAF directory picker, and
 * lightweight mobile/lifecycle shims into the live HTML served by core 2.41.1+
 * without overwriting the core's own __APP_CONFIG__ or CSP policy.
 */
public final class AppHtmlInjector {

    private static final String TAG = "WebViewHost";
    private static final String SHIM_PREFIX = "/__agy_android__/";

    private AppHtmlInjector() {
    }

    public static String inject(String html, AndroidBridge bridge, ThemeManager theme) {
        if (html == null || bridge == null) {
            return html;
        }
        String boot;
        try {
            JSONObject androidCfg = new JSONObject(bridge.getConfig());
            JSONObject endpoints = new JSONObject();
            String base = bridge.getEngineBaseUrl();
            endpoints.put("core", base);
            endpoints.put("core_http", base);
            endpoints.put("enginePort", bridge.getEnginePort());

            String hostTheme = theme != null && theme.mode() == ThemeColors.MODE_DARK ? "dark"
                    : (theme != null && theme.mode() == ThemeColors.MODE_LIGHT ? "light" : "system");
            String resolvedTheme = theme != null ? theme.getTheme() : "light";

            boot = "<script>(function(){"
                    + "var _ac=" + androidCfg.toString() + ";"
                    + "window.__APP_CONFIG__=window.__APP_CONFIG__||{};"
                    + "for(var _k in _ac){if(Object.prototype.hasOwnProperty.call(_ac,_k)&&window.__APP_CONFIG__[_k]===undefined){window.__APP_CONFIG__[_k]=_ac[_k];}}"
                    + "window.__AG_ENDPOINTS__=" + endpoints.toString() + ";"
                    + "window.__AG_HOST_THEME__=" + JSONObject.quote(hostTheme) + ";"
                    + "window.__AG_RESOLVED_THEME__=" + JSONObject.quote(resolvedTheme) + ";"
                    + "window.__AG_NATIVE_BRIDGE_TOKEN__=" + JSONObject.quote(bridge.getBlobBridgeToken()) + ";"
                    + "window.AndroidBridge=window.Android;"
                    + "window.dialog={showOpenDialog:function(){return new Promise(function(resolve){"
                    + "window.__onDirectoryPicked=function(path){resolve(path);};"
                    + "if(window.Android&&typeof window.Android.openDirectoryPicker==='function'){"
                    + "window.Android.openDirectoryPicker();}else{resolve(null);}});}};"
                    + "})();</script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/startup_ready.js\"></script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/web_optimizations.js\"></script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/touch_model_menu.js\"></script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/theme_sync.js\"></script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/resume_stream_recovery.js\"></script>\n"
                    + "<script src=\"" + SHIM_PREFIX + "patches/desktop_mode.js\"></script>\n";
        } catch (Exception e) {
            Log.w(TAG, "config injection failed", e);
            return html;
        }

        // Insert right before </head> so core's own <script>window.__APP_CONFIG__=...
        // has already run and we merge into it cleanly without clobbering core fields.
        int headClose = html.indexOf("</head>");
        if (headClose >= 0) {
            return html.substring(0, headClose) + "\n" + boot + html.substring(headClose);
        }
        int headOpen = html.indexOf("<head>");
        if (headOpen >= 0) {
            int at = headOpen + "<head>".length();
            return html.substring(0, at) + "\n" + boot + html.substring(at);
        }
        return boot + html;
    }
}
