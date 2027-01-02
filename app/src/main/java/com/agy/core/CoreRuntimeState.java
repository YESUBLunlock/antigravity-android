package com.agy.core;

import com.agy.runtime.RuntimeConfig;

/** Cross-component state shared by the service, the bridge and the UI. */
public final class CoreRuntimeState {

    private CoreRuntimeState() {
    }

    /** Published once the core answers on its loopback port. */
    public static volatile String serverUrl = null;
    public static volatile int httpsPort = RuntimeConfig.DEFAULT_HTTPS_PORT;
    public static volatile String csrfToken = null;

    /** Fail-closed startup error, surfaced to the UI instead of a hung splash. */
    public static volatile String lastError = null;
    /** True while an unexpected exit is being auto-restarted (transient, not fatal). */
    public static volatile boolean restarting = false;
    /** Bumped on every successful ready; the UI reloads the app when it changes. */
    public static volatile int readyGeneration = 0;

    /** True while CoreInstaller is unpacking or verifying runtime/web assets. */
    public static volatile boolean installing = false;
    /** Optional short phase label while installing (e.g. "extracting"). */
    public static volatile String installPhase = "";
    /** True once the WebView UI reports first paint (onUiReady / dismissSplash). */
    public static volatile boolean uiReady = false;
    /** Service & activity lifecycle state for smart WakeLock and idle shutdown. */
    public static volatile boolean serviceRunning = false;
    public static volatile boolean intentionalStop = false;
    public static volatile boolean uiInForeground = false;
    public static volatile boolean wakeLockHeld = false;
    public static volatile long lastAgentActivityMs = 0L;

    /** Loopback URL of CustomApiProxyServer when active, null otherwise. */
    public static volatile String customApiProxyUrl = null;
    /** Per-boot capability token for CustomApiProxyServer's local agent control endpoints. */
    public static volatile String customApiControlToken = null;

    /** Real-time core PID & Remote Control V2 state tracked directly from core log stream (zero disk polling). */
    public static volatile int corePid = 0;
    public static volatile boolean remoteTunnelConnected = false;
    public static volatile boolean remoteTunnelConnecting = false;
    public static volatile boolean remoteWebRtcActive = false;
    public static volatile long lastRemotePeerActivityMs = 0L;
}
