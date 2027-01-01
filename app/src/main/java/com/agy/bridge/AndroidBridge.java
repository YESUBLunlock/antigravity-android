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
    public String getCustomApiSettingsJson(String authToken) {
        if (!isAuthorized(authToken)) return "{\"providers\":[],\"proxyActive\":false,\"enabled\":false}";
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("providers", new org.json.JSONArray(com.agy.core.CustomApiPrefs.getProvidersSanitizedJson(appContext)));
            o.put("proxyActive", com.agy.core.CoreRuntimeState.customApiProxyUrl != null && !com.agy.core.CoreRuntimeState.customApiProxyUrl.isEmpty());
            o.put("enabled", com.agy.core.CustomApiPrefs.isEnabled(appContext));
            return o.toString();
        } catch (Throwable t) {
            return "{\"providers\":[],\"proxyActive\":false,\"enabled\":false}";
        }
    }

    @JavascriptInterface
    public synchronized String customApiRouteAuth(String authToken, String model, String providerId, String executor,
                                                  String executorId, String thinkingLevel, String pairing) {
        if (!isAuthorized(authToken) || com.agy.core.CoreRuntimeState.customApiProxyUrl == null) return "";
        org.json.JSONObject provider = com.agy.core.CustomApiPrefs.snapshotProvider(appContext, String.valueOf(providerId));
        if (provider == null) return "";
        String selected = model == null ? "" : model.trim();
        String exec = executor == null ? "" : executor.trim();
        if (!com.agy.core.CustomApiPrefs.providerAllowsModel(appContext, String.valueOf(providerId), selected)) return "";
        String worker = executorId == null ? "" : executorId.trim();
        if (pairing == null || pairing.isEmpty()) {
            if (!exec.isEmpty() || !worker.isEmpty()) return "";
            return com.agy.core.CustomApiRoutes.register(selected, providerId, "", "", thinkingLevel);
        }
        try {
            org.json.JSONObject pair = new org.json.JSONObject(pairing);
            boolean nativeExecutor = pair.getBoolean("native");
            if (nativeExecutor != "native".equals(provider.optString("executorSource"))) return "";
            String plannerId = pair.getString("plannerId").trim();
            if (worker.isEmpty() || plannerId.isEmpty()) return "";
            if (nativeExecutor) {
                String configured = provider.optString("nativeExecutorId", "");
                if (!exec.isEmpty() || (!configured.isEmpty() && !configured.equals(worker))) return "";
            } else {
                String configured = provider.optString("executorModel", "");
                if (!exec.equals(configured.isEmpty() ? selected : configured)
                        || !com.agy.core.CustomApiPrefs.providerAllowsModel(appContext, providerId, exec)) return "";
            }
            return com.agy.core.CustomApiRoutes.register(selected, providerId, exec, worker, thinkingLevel,
                    nativeExecutor, plannerId, pair.optString("plannerKey", ""), pair.optString("executorKey", ""),
                    pair.getInt("plannerValue"), pair.getInt("executorValue"));
        } catch (org.json.JSONException invalid) {
            return "";
        }
    }

    @JavascriptInterface
    public synchronized String saveCustomApiProviderAuth(String authToken, String providerJson) {
        if (!isAuthorized(authToken)) return "{\"ok\":false}";
        try {
            return com.agy.core.CustomApiPrefs.saveProvider(appContext, String.valueOf(providerJson)).toString();
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
    }

    @JavascriptInterface
    public synchronized String deleteCustomApiProviderAuth(String authToken, String providerId) {
        if (!isAuthorized(authToken)) return "{\"ok\":false}";
        try {
            return com.agy.core.CustomApiPrefs.deleteProvider(appContext, String.valueOf(providerId)).toString();
        } catch (Throwable t) {
            return "{\"ok\":false}";
        }
    }

    @JavascriptInterface
    public synchronized boolean resetCustomApiSettingsAuth(String authToken) {
        if (!isAuthorized(authToken)) return false;
        synchronized (fetchLock) { fetchResults.clear(); }
        chatGptAuth(authToken, "logout");
        com.agy.core.CustomApiPrefs.reset(appContext);
        return true;
    }

    private final Object fetchLock = new Object();
    private final java.util.Map<String, String> fetchResults = new java.util.LinkedHashMap<>();
    private final java.util.concurrent.Semaphore usageFetchSlots = new java.util.concurrent.Semaphore(3);

    private void rememberFetch(String requestId, String value) {
        synchronized (fetchLock) {
            fetchResults.put(requestId, value);
            while (fetchResults.size() > 24) {
                fetchResults.remove(fetchResults.keySet().iterator().next());
            }
        }
    }

    @JavascriptInterface
    public String fetchCustomApiUsageAuth(String authToken, String providerId) {
        if (!isAuthorized(authToken)) return "";
        final String cleanId = providerId == null ? "" : providerId.trim();
        if (cleanId.isEmpty()) return "";
        final String requestId = java.util.UUID.randomUUID().toString();
        if (!usageFetchSlots.tryAcquire()) {
            rememberFetch(requestId, com.agy.core.CustomApiUsage.errorJson("rate_limited"));
            return requestId;
        }
        rememberFetch(requestId, "");
        try {
            Thread t = new Thread(() -> {
                String value;
                try {
                    value = com.agy.core.CustomApiUsage.fetch(appContext, cleanId);
                } catch (Throwable ex) {
                    value = com.agy.core.CustomApiUsage.errorJson("upstream_error");
                } finally {
                    usageFetchSlots.release();
                }
                rememberFetch(requestId, value);
            }, "AgyFetchCustomUsage");
            t.setDaemon(true);
            t.start();
        } catch (Throwable ex) {
            usageFetchSlots.release();
            rememberFetch(requestId, com.agy.core.CustomApiUsage.errorJson("upstream_error"));
        }
        return requestId;
    }

    private volatile long chatGptGeneration;

    @JavascriptInterface
    public synchronized String chatGptAuth(String authToken, String op) {
        if (!isAuthorized(authToken)) return "";
        String result = com.agy.core.ChatGptOAuth.action(appContext, op);
        if ("logout".equals(op)) {
            chatGptGeneration++;
            com.agy.core.CustomApiPrefs.clearChatGptCatalogs(appContext);
        }
        return result;
    }

    @JavascriptInterface
    public String fetchCustomApiModelsAuth(String authToken, String providerJson) {
        if (!isAuthorized(authToken)) return "";
        final String requestId = java.util.UUID.randomUUID().toString();
        final org.json.JSONObject input;
        try { input = new org.json.JSONObject(String.valueOf(providerJson)); } catch (Throwable t) { return ""; }
        final long generation = chatGptGeneration;
        rememberFetch(requestId, "");
        Thread t = new Thread(() -> {
            String value;
            String key = "";
            try {
                String providerId = input.optString("id", "");
                String protocol = com.agy.core.CustomApiPrefs.normalizeProtocol(input.optString("protocol", "auto"));
                boolean oauth = com.agy.core.CustomApiPrefs.PROTOCOL_CHATGPT.equals(protocol);
                String url = oauth ? com.agy.core.CustomApiPrefs.CHATGPT_URL
                        : com.agy.core.CustomApiPrefs.normalizeBaseUrl(input.optString("baseUrl", ""));
                if (!com.agy.core.CustomApiPrefs.validProviderUrl(url)) throw new IllegalArgumentException("Invalid URL");
                org.json.JSONObject saved = providerId.isEmpty() ? null : com.agy.core.CustomApiPrefs.snapshotProviderForFetch(appContext, providerId);
                boolean sameUrl = saved != null && url.equals(saved.optString("baseUrl", ""));
                key = input.has("apiKey") ? input.optString("apiKey", "").trim() : "";
                if (oauth || input.optBoolean("clearApiKey", false)) key = "";
                else if (key.isEmpty() && sameUrl && input.optBoolean("keepExistingApiKey", false)) key = saved.optString("apiKey", "");
                String result = oauth ? com.agy.core.CustomApiProxyServer.fetchChatGptModelsJson(appContext)
                        : com.agy.core.CustomApiProxyServer.fetchUpstreamModelsJson(protocol, url, key);
                org.json.JSONObject parsed = new org.json.JSONObject(result);
                synchronized (this) {
                    if (oauth && generation != chatGptGeneration) throw new IllegalStateException();
                    if (!providerId.isEmpty() && parsed.optBoolean("ok") && sameUrl) {
                        com.agy.core.CustomApiPrefs.updateCatalog(appContext, providerId, url, key, protocol, parsed.optJSONArray("models"));
                    }
                }
                value = result;
            } catch (Throwable ex) {
                value = "{\"fetching\":false,\"ok\":false,\"models\":[],\"error\":\"Fetch failed\"}";
            }
            rememberFetch(requestId, value);
        }, "AgyFetchCustomModels");
        t.setDaemon(true); t.start();
        return requestId;
    }

    @JavascriptInterface
    public String getCustomApiModelsJson(String authToken, String requestId) {
        if (!isAuthorized(authToken)) return "{\"fetching\":false,\"ok\":false,\"models\":[]}";
        String value;
        synchronized (fetchLock) { value = fetchResults.get(requestId); }
        return value == null || value.isEmpty() ? "{\"fetching\":true,\"ok\":false,\"models\":[]}" : value;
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
