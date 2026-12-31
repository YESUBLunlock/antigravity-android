package com.agy.bridge;

import android.content.Context;
import android.util.Log;
import android.webkit.JavascriptInterface;

import com.agy.oauth.OAuthManager;
import com.agy.runtime.RuntimeManager;
import com.agy.shell.ShizukuBridge;
import com.agy.theme.ThemeManager;
import com.agy.theme.ThemePrefs;
import com.agy.ui.MainActivity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Native JS bridge bound under a per-process randomized name and wrapped as
 * {@code window.Android} exclusively inside the top-level host document
 * ({@code https://127.0.0.1:<enginePort>/}). All privileged methods require a
 * constant-time per-boot capability token held inside the top-level JS closure,
 * isolating subframes and untrusted loopback ports from native execution.
 */
public final class AndroidBridge {

    private static final String TAG = "AndroidBridge";

    private final Context appContext;
    private final ShizukuBridge shizukuBridge;
    private final UiBridge ui = new UiBridge();
    private final ThemeBridge themeBridge;
    private final EngineBridge engine;
    private final EngineConfigJson config;
    private final ExternalUrlBridge external;
    private final ShellBridge shell;
    private final NotificationBridge notification;
    private final String nativeBindingName;
    private final byte[] authTokenBytes;
    private final String authTokenHex;

    public AndroidBridge(Context context, RuntimeManager runtime,
                         ShizukuBridge shizuku, OAuthManager oauth,
                         ThemeManager theme) {
        Context appContext = context.getApplicationContext();
        this.appContext = appContext;
        this.shizukuBridge = shizuku;
        this.themeBridge = new ThemeBridge(theme);
        this.engine = new EngineBridge(runtime);
        this.config = new EngineConfigJson(appContext, runtime, engine, shizuku, themeBridge);
        this.external = new ExternalUrlBridge(appContext, oauth);
        this.shell = new ShellBridge(shizuku);
        this.notification = new NotificationBridge(appContext, shizuku);

        SecureRandom rng = new SecureRandom();
        byte[] suffix = new byte[8];
        byte[] secret = new byte[24];
        rng.nextBytes(suffix);
        rng.nextBytes(secret);
        this.nativeBindingName = "__agy_nb_" + toHex(suffix);
        this.authTokenHex = toHex(secret);
        this.authTokenBytes = this.authTokenHex.getBytes(StandardCharsets.UTF_8);
    }

    private static String toHex(byte[] bytes) {
        char[] hexChars = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hexChars[v >>> 4];
            out[i * 2 + 1] = hexChars[v & 0x0F];
        }
        return new String(out);
    }

    private boolean isAuthorized(String token) {
        if (token == null || token.isEmpty()) {
            Log.w(TAG, "Blocked unauthorized JS bridge call (missing token)");
            return false;
        }
        boolean ok = MessageDigest.isEqual(
                authTokenBytes, token.getBytes(StandardCharsets.UTF_8));
        if (!ok) {
            Log.w(TAG, "Blocked unauthorized JS bridge call (invalid token)");
        }
        return ok;
    }

    public String getNativeBindingName() {
        return nativeBindingName;
    }

    public String getBridgeAuthToken() {
        return authTokenHex;
    }

    /** Host activity, used to dismiss the native splash once the UI has painted. */
    public void setActivity(MainActivity activity) {
        ui.setActivity(activity);
    }

    /** Java-internal getters for host WebView setup (not exposed unauthenticated to JS). */
    public String getCsrfTokenInternal() {
        return engine.getCsrfToken();
    }

    public String getConfigInternal() {
        return config.get();
    }

    @JavascriptInterface
    public void onUiReady(String authToken) {
        if (!isAuthorized(authToken)) return;
        ui.onUiReady();
    }

    @JavascriptInterface
    public void onUiError(String authToken, final String errorMessage) {
        if (!isAuthorized(authToken)) return;
        ui.onUiError(errorMessage);
    }

    @JavascriptInterface
    public boolean setTheme(String authToken, String mode) {
        if (!isAuthorized(authToken)) return false;
        return themeBridge.setTheme(mode);
    }

    @JavascriptInterface
    public boolean setThemeByUser(String authToken, final String mode) {
        if (!isAuthorized(authToken)) return false;
        return themeBridge.setThemeByUser(mode);
    }

    @JavascriptInterface
    public void onVisualThemeChanged(String authToken, String visual) {
        if (!isAuthorized(authToken)) return;
        themeBridge.onVisualThemeChanged(visual);
    }

    @JavascriptInterface
    public String getTheme() {
        return themeBridge.getTheme();
    }

    @JavascriptInterface
    public String getUiStyle() {
        return ThemePrefs.loadUiStyle(appContext);
    }

    @JavascriptInterface
    public boolean setUiStyleAuth(String authToken, String style) {
        if (!isAuthorized(authToken)) return false;
        ThemePrefs.saveUiStyle(appContext, style);
        return true;
    }

    @JavascriptInterface
    public boolean isDesktopMode() {
        return ui.isDesktopMode();
    }

    @JavascriptInterface
    public void setDesktopMode(String authToken, boolean enabled) {
        if (!isAuthorized(authToken)) return;
        ui.setDesktopMode(enabled);
    }

    @JavascriptInterface
    public boolean isEngineReady() {
        return engine.isReady();
    }

    @JavascriptInterface
    public int getEnginePort() {
        return engine.getPort();
    }

    @JavascriptInterface
    public String getEngineBaseUrl() {
        return engine.getBaseUrl();
    }

    @JavascriptInterface
    public String getCsrfTokenAuth(String authToken) {
        if (!isAuthorized(authToken)) return "";
        return engine.getCsrfToken();
    }

    @JavascriptInterface
    public String getConfigAuth(String authToken) {
        if (!isAuthorized(authToken)) return "{}";
        return config.get();
    }

    @JavascriptInterface
    public void openUrlAuth(String authToken, String url) {
        if (!isAuthorized(authToken)) return;
        external.open(url);
    }

    @JavascriptInterface
    public String execAuth(String authToken, String cmd) {
        if (!isAuthorized(authToken)) return "";
        return shell.exec(cmd);
    }

    @JavascriptInterface
    public boolean shizukuAvailableAuth(String authToken) {
        if (!isAuthorized(authToken)) return false;
        return shell.available();
    }

    @JavascriptInterface
    public boolean postNotificationAuth(String authToken, String title, String message, String tag) {
        if (!isAuthorized(authToken)) return false;
        return notification.post(title, message, tag);
    }

    @JavascriptInterface
    public boolean notificationsEnabledAuth(String authToken) {
        return isAuthorized(authToken) && notification.enabled();
    }

    @JavascriptInterface
    public boolean cancelNotificationAuth(String authToken, String tag) {
        return isAuthorized(authToken) && notification.cancel(tag);
    }

    @JavascriptInterface
    public String listNotificationsAuth(String authToken) {
        if (!isAuthorized(authToken)) return "[]";
        return notification.list();
    }

    @JavascriptInterface
    public void saveBlobAuth(String authToken, String base64Data, String filename, String mimeType) {
        if (!isAuthorized(authToken)) return;
        if (MainActivity.activeActivity != null) {
            com.agy.ui.download.FileDownloader.handleBlobData(
                    MainActivity.activeActivity, base64Data, filename, mimeType);
        }
    }

    @JavascriptInterface
    public String installMarketplacePluginAuth(String authToken, String pluginName, String archiveUrl,
                                               String catalogId, String marketplace, String version) {
        if (!isAuthorized(authToken)) {
            return "{\"success\":false,\"message\":\"Unauthorized\"}";
        }
        return engine.installMarketplacePlugin(pluginName, archiveUrl, catalogId, marketplace, version);
    }

    @JavascriptInterface
    public String postProcessInstalledPluginAuth(String authToken, String pluginName) {
        if (!isAuthorized(authToken)) {
            return "{\"success\":false}";
        }
        return engine.postProcessInstalledPlugin(pluginName);
    }

    @JavascriptInterface
    public boolean uninstallMarketplacePluginAuth(String authToken, String pluginName) {
        if (!isAuthorized(authToken)) return false;
        return engine.uninstallMarketplacePlugin(pluginName);
    }

    @JavascriptInterface
    public String getInstalledPluginsJsonAuth(String authToken) {
        if (!isAuthorized(authToken)) return "{}";
        return engine.getInstalledPluginsJson();
    }

    @JavascriptInterface
    public void importCustomPluginAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            CustomImportManager.getInstance(appContext).requestImportPlugin(act);
        }
    }

    @JavascriptInterface
    public void importCustomSkillAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            CustomImportManager.getInstance(appContext).requestImportSkill(act);
        }
    }

    @JavascriptInterface
    public String getMicAccessStatus() {
        try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
                return "granted";
            }
            MainActivity act = MainActivity.activeActivity;
            Context ctx = act != null ? act : appContext;
            if (ctx != null && ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return "granted";
            }
            return "not-determined";
        } catch (Throwable t) {
            return "granted";
        }
    }

    @JavascriptInterface
    public void requestMicAccessAuth(String authToken, final String callbackId) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            act.requestMicAccessFromJs(callbackId);
        }
    }

    @JavascriptInterface
    public String getPermissionsStateJson() {
        try {
            MainActivity act = MainActivity.activeActivity;
            Context ctx = act != null ? act : appContext;
            return com.agy.ui.permissions.AppPermissionManager.getStatusJson(ctx, shizukuBridge);
        } catch (Throwable t) {
            return "{\"grantedCount\":0,\"totalCount\":8,\"standardGrantedCount\":0,\"standardTotalCount\":6,\"privilegeMode\":\"standard\",\"items\":[]}";
        }
    }

    @JavascriptInterface
    public void requestPermissionAuth(String authToken, final String permId) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            act.requestPermissionFromSettings(permId);
        }
    }

    @JavascriptInterface
    public void requestAllPermissionsAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            act.requestAllPermissionsFromSettings();
        }
    }

    @JavascriptInterface
    public void openPermissionSetupAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            act.openPermissionSetupFromSettings();
        }
    }

    @JavascriptInterface
    public boolean voiceStartPlaybackAuth(String authToken, double volume) {
        if (!isAuthorized(authToken)) return false;
        return com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).startPlayback((float) volume);
    }

    @JavascriptInterface
    public void voiceEnqueuePcm24kAuth(String authToken, String base64Pcm) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).enqueuePcm24kBase64(base64Pcm);
    }

    @JavascriptInterface
    public void voiceClearPlaybackAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).clearPlayback();
    }

    @JavascriptInterface
    public void voiceSetVolumeAuth(String authToken, double volume) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).setVolume((float) volume);
    }

    @JavascriptInterface
    public void voiceStopPlaybackAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).stopPlayback();
    }

    @JavascriptInterface
    public boolean voiceStartCaptureAuth(String authToken) {
        if (!isAuthorized(authToken)) return false;
        return com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).startCapture();
    }

    @JavascriptInterface
    public void voiceStopCaptureAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).stopCapture();
    }

    @JavascriptInterface
    public void voiceEndSessionAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).stopAll();
    }

    @JavascriptInterface
    public String voiceGetDiagnosticsJsonAuth(String authToken) {
        if (!isAuthorized(authToken)) return "{}";
        return com.agy.voice.NativeVoiceAudioEngine.getInstance(appContext).getDiagnosticsJson();
    }

    @JavascriptInterface
    public void openAppSettingsAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        try {
            MainActivity act = MainActivity.activeActivity;
            Context ctx = act != null ? act : appContext;
            if (ctx != null) {
                android.content.Intent intent = new android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(android.net.Uri.parse("package:" + ctx.getPackageName()));
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public String getAppVersion() {
        try {
            return com.agy.update.AppUpdateManager.getInstance(appContext).getInstalledVersion();
        } catch (Throwable t) {
            return com.agy.runtime.RuntimeConfig.CORE_VERSION;
        }
    }

    @JavascriptInterface
    public String getUpdateStateJson() {
        try {
            return com.agy.update.AppUpdateManager.getInstance(appContext).getStateJson();
        } catch (Throwable t) {
            return "{\"type\":\"idle\"}";
        }
    }

    @JavascriptInterface
    public void checkForAppUpdatesAuth(String authToken, boolean manual) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.update.AppUpdateManager.getInstance(appContext).checkForUpdates(manual);
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public void applyAppUpdateAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.update.AppUpdateManager.getInstance(appContext).applyUpdate();
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public String getBackupStateJson() {
        try {
            return com.agy.backup.BackupManager.getInstance(appContext).getStateJson();
        } catch (Throwable t) {
            return "{\"type\":\"idle\",\"message\":\"\",\"percent\":0,"
                    + "\"conversations\":true,\"skillsPlugins\":true,\"projects\":true}";
        }
    }

    @JavascriptInterface
    public void setBackupOptionsAuth(String authToken,
                                     boolean conversations,
                                     boolean skillsPlugins,
                                     boolean projects) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.backup.BackupManager.getInstance(appContext)
                    .setOptions(conversations, skillsPlugins, projects);
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public void exportBackupAuth(String authToken,
                                 boolean conversations,
                                 boolean skillsPlugins,
                                 boolean projects) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.backup.BackupManager.getInstance(appContext)
                    .requestExport(MainActivity.activeActivity, conversations, skillsPlugins, projects);
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public void restoreBackupAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.backup.BackupManager.getInstance(appContext)
                    .requestRestore(MainActivity.activeActivity);
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public void refreshBackupStatsAuth(String authToken, boolean force) {
        if (!isAuthorized(authToken)) return;
        try {
            com.agy.backup.BackupManager.getInstance(appContext)
                    .refreshStatsAsync(force);
        } catch (Throwable ignored) {
        }
    }

    @JavascriptInterface
    public String getAppLanguage() {
        return com.agy.i18n.AppLanguageManager.getMode(appContext);
    }

    @JavascriptInterface
    public String getResolvedAppLanguage() {
        return com.agy.i18n.AppLanguageManager.resolveLanguage(appContext);
    }

    @JavascriptInterface
    public boolean setAppLanguageAuth(String authToken, String mode) {
        if (!isAuthorized(authToken)) return false;
        boolean ok = com.agy.i18n.AppLanguageManager.setMode(appContext, mode);
        if (ok) {
            com.agy.core.CoreServerService.refreshNotification();
        }
        return ok;
    }

    @JavascriptInterface
    public String getPowerSettingsJson() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("keepAwakeAlways", com.agy.core.PowerPrefs.isKeepAwakeAlways(appContext));
            o.put("stopOnSwipe", com.agy.core.PowerPrefs.isStopOnSwipe(appContext));
            o.put("idleTimeoutMinutes", com.agy.core.PowerPrefs.getIdleTimeoutMinutes(appContext));
            o.put("wakeLockHeld", com.agy.core.CoreRuntimeState.wakeLockHeld);
            o.put("serviceRunning", com.agy.core.CoreRuntimeState.serviceRunning);
            return o.toString();
        } catch (Throwable t) {
            return "{\"keepAwakeAlways\":false,\"stopOnSwipe\":false,\"idleTimeoutMinutes\":15}";
        }
    }

    @JavascriptInterface
    public boolean setPowerSettingsAuth(String authToken, boolean keepAwakeAlways,
                                        boolean stopOnSwipe, int idleTimeoutMinutes) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.PowerPrefs.save(appContext, keepAwakeAlways, stopOnSwipe, idleTimeoutMinutes);
        com.agy.core.CoreServerService.notifyPowerStateChanged();
        return true;
    }

    @JavascriptInterface
    public void stopCoreAndExitAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.core.CoreServerService.requestStopAndExit(appContext);
    }

    @JavascriptInterface
    public void relaunchAppAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.core.CoreServerService.requestRelaunch(appContext);
    }

    @JavascriptInterface
    public void reportAgentActivityAuth(String authToken) {
        if (!isAuthorized(authToken)) return;
        com.agy.core.CoreRuntimeState.lastAgentActivityMs = System.currentTimeMillis();
        if (!com.agy.core.CoreRuntimeState.wakeLockHeld) {
            com.agy.core.CoreServerService.notifyPowerStateChanged();
        }
    }

    @JavascriptInterface
    public String getCustomApiSettingsJson() {
        try {
            boolean enabled = com.agy.core.CustomApiPrefs.isEnabled(appContext);
            String protocol = com.agy.core.CustomApiPrefs.getProtocol(appContext);
            String baseUrl = com.agy.core.CustomApiPrefs.getBaseUrl(appContext);
            String apiKey = com.agy.core.CustomApiPrefs.getApiKey(appContext);
            String modelOverride = com.agy.core.CustomApiPrefs.getModelOverride(appContext);
            String resolved = com.agy.core.CustomApiPrefs.resolveProtocol(protocol, baseUrl, modelOverride);
            String proxyUrl = com.agy.core.CoreRuntimeState.customApiProxyUrl;
            String effective = com.agy.core.CustomApiPrefs.resolveEffectiveApiServerUrl(appContext, proxyUrl);
            String preview = "";
            if (!apiKey.isEmpty()) {
                preview = apiKey.length() <= 8
                        ? "****"
                        : apiKey.substring(0, 4) + "..." + apiKey.substring(apiKey.length() - 4);
            }
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("enabled", enabled);
            o.put("protocol", protocol);
            o.put("resolvedProtocol", resolved);
            o.put("baseUrl", baseUrl);
            o.put("hasApiKey", !apiKey.isEmpty());
            o.put("apiKeyPreview", preview);
            o.put("modelOverride", modelOverride);
            o.put("catalog", new org.json.JSONArray(com.agy.core.CustomApiPrefs.getCatalog(appContext)));
            o.put("thinkingLevel", com.agy.core.CustomApiPrefs.getThinkingLevel(appContext));
            o.put("orchestratorMode", com.agy.core.CustomApiPrefs.getOrchestratorMode(appContext));
            o.put("orchestratorModel", com.agy.core.CustomApiPrefs.getOrchestratorModel(appContext));
            o.put("executorModel", com.agy.core.CustomApiPrefs.getExecutorModel(appContext));
            o.put("orchestratorThinking", com.agy.core.CustomApiPrefs.getOrchestratorThinking(appContext));
            o.put("proxyActive", proxyUrl != null && !proxyUrl.isEmpty());
            o.put("effectiveEndpoint", effective);
            return o.toString();
        } catch (Throwable t) {
            return "{\"enabled\":false,\"protocol\":\"auto\",\"baseUrl\":\"\"}";
        }
    }

    @JavascriptInterface
    public String customApiRouteAuth(String authToken, String model, String executor, String executorId) {
        if (!isAuthorized(authToken) || !com.agy.core.CustomApiPrefs.isEnabled(appContext)
                || com.agy.core.CoreRuntimeState.customApiProxyUrl == null) return "";
        return com.agy.core.CustomApiRoutes.register(model, executor, executorId);
    }

    // Fetching can precede Save. Associate results with the exact saved relay, not just its URL.
    private String fetchedUrl, fetchedProtocol, fetchedKey, fetchedModels;

    private synchronized void persistMatchingCatalog() {
        if (fetchedModels != null && fetchedUrl.equals(com.agy.core.CustomApiPrefs.getBaseUrl(appContext))
                && fetchedProtocol.equals(com.agy.core.CustomApiPrefs.getProtocol(appContext))
                && fetchedKey.equals(com.agy.core.CustomApiPrefs.getApiKey(appContext))) {
            com.agy.core.CustomApiPrefs.setCatalog(appContext, fetchedModels);
        }
    }

    @JavascriptInterface
    public synchronized boolean setCustomApiSettingsAuth(String authToken, boolean enabled, String protocol,
                                            String baseUrl, String apiKey, boolean keepExistingApiKey,
                                            String modelOverride) {
        if (!isAuthorized(authToken)) return false;
        String finalKey = keepExistingApiKey
                ? com.agy.core.CustomApiPrefs.getApiKey(appContext)
                : (apiKey == null ? "" : apiKey);
        com.agy.core.CustomApiPrefs.save(appContext, enabled, protocol, baseUrl, finalKey, modelOverride);
        persistMatchingCatalog();
        return true;
    }

    @JavascriptInterface
    public boolean setCustomApiModelOverrideAuth(String authToken, String modelOverride) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.CustomApiPrefs.setModelOverride(appContext, modelOverride);
        return true;
    }

    @JavascriptInterface
    public boolean setCustomApiThinkingLevelAuth(String authToken, String thinkingLevel) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.CustomApiPrefs.setThinkingLevel(appContext, thinkingLevel);
        return true;
    }

    @JavascriptInterface
    public boolean setCustomApiProtocolAuth(String authToken, String protocol) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.CustomApiPrefs.setProtocol(appContext, protocol);
        return true;
    }

    @JavascriptInterface
    public boolean setCustomApiOrchestratorAuth(String authToken, String mode, String model, String thinkingLevel) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.CustomApiPrefs.setOrchestratorConfig(appContext, mode, model, thinkingLevel);
        return true;
    }

    @JavascriptInterface
    public boolean setCustomApiOrchestratorModelsAuth(String authToken, String plannerModel, String executorModel) {
        if (!isAuthorized(authToken)) return false;
        com.agy.core.CustomApiPrefs.setOrchestratorModels(appContext, plannerModel, executorModel);
        return true;
    }

    @JavascriptInterface
    public synchronized boolean resetCustomApiSettingsAuth(String authToken) {
        if (!isAuthorized(authToken)) return false;
        fetchedUrl = fetchedProtocol = fetchedKey = fetchedModels = null;
        com.agy.core.CustomApiPrefs.reset(appContext);
        com.agy.core.CoreRuntimeState.customApiModelsJson = null;
        return true;
    }

    @JavascriptInterface
    public String getCustomApiModelsJson() {
        if (com.agy.core.CoreRuntimeState.customApiModelsFetching) {
            return "{\"fetching\":true,\"ok\":false,\"models\":[]}";
        }
        String cached = com.agy.core.CoreRuntimeState.customApiModelsJson;
        return (cached != null && !cached.isEmpty())
                ? cached
                : "{\"fetching\":false,\"ok\":false,\"models\":[]}";
    }

    @JavascriptInterface
    public boolean fetchCustomApiModelsAuth(String authToken, String protocol, String baseUrl,
                                            String apiKey, boolean keepExistingApiKey) {
        if (!isAuthorized(authToken)) return false;
        final String finalKey = keepExistingApiKey
                ? com.agy.core.CustomApiPrefs.getApiKey(appContext)
                : (apiKey == null ? "" : apiKey.trim());
        com.agy.core.CoreRuntimeState.customApiModelsFetching = true;
        Thread t = new Thread(() -> {
            try {
                String result = com.agy.core.CustomApiProxyServer.fetchUpstreamModelsJson(protocol, baseUrl, finalKey);
                org.json.JSONObject parsed = new org.json.JSONObject(result);
                if (parsed.optBoolean("ok")) {
                    synchronized (this) {
                        fetchedUrl = parsed.getString("baseUrl");
                        fetchedProtocol = com.agy.core.CustomApiPrefs.normalizeProtocol(protocol);
                        fetchedKey = finalKey;
                        fetchedModels = parsed.getJSONArray("models").toString();
                        persistMatchingCatalog();
                    }
                }
                com.agy.core.CoreRuntimeState.customApiModelsJson = result;
            } catch (Throwable ex) {
                com.agy.core.CoreRuntimeState.customApiModelsJson =
                        "{\"fetching\":false,\"ok\":false,\"models\":[],\"error\":\"Fetch error\"}";
            } finally {
                com.agy.core.CoreRuntimeState.customApiModelsFetching = false;
            }
        }, "AgyFetchCustomModels");
        t.setDaemon(true);
        t.start();
        return true;
    }

    @JavascriptInterface
    public String getHostModeSettingsJson() {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("hostMode", com.agy.host.HostModePrefs.isCompanionHostMode(appContext));
            o.put("remoteControlEnabled", com.agy.host.HostModePrefs.isRemoteControlEnabled(appContext));
            o.put("hostname", com.agy.host.HostModePrefs.getRemoteControlHostname(appContext));
            boolean officialInstalled = false;
            try {
                android.content.pm.PackageManager pm = appContext.getPackageManager();
                officialInstalled = pm != null
                        && pm.getLaunchIntentForPackage(com.agy.host.HostModePrefs.OFFICIAL_ANDROID_APP_PKG) != null;
            } catch (Throwable ignored) {
            }
            o.put("officialAppInstalled", officialInstalled);
            return o.toString();
        } catch (Throwable t) {
            return "{\"hostMode\":false,\"remoteControlEnabled\":false,\"hostname\":\"android-local-host\",\"officialAppInstalled\":false}";
        }
    }

    @JavascriptInterface
    public String setHostDeviceNameAuth(String authToken, String hostname) {
        if (!isAuthorized(authToken)) return "";
        String saved = com.agy.host.HostModePrefs.setRemoteControlHostname(appContext, hostname);
        com.agy.core.CoreServerService.refreshNotification();
        return saved;
    }

    @JavascriptInterface
    public boolean enterHostModeAuth(String authToken, String hostname) {
        if (!isAuthorized(authToken)) return false;
        MainActivity act = MainActivity.activeActivity;
        if (act != null) {
            act.enterCompanionHostMode(hostname);
            return true;
        }
        if (hostname != null && !hostname.trim().isEmpty()) {
            com.agy.host.HostModePrefs.setCompanionHostMode(appContext, true, true, hostname);
        } else {
            com.agy.host.HostModePrefs.setCompanionHostMode(appContext, true, true);
        }
        com.agy.core.CoreServerService.refreshNotification();
        com.agy.core.CoreServerService.notifyPowerStateChanged();
        return true;
    }
}
