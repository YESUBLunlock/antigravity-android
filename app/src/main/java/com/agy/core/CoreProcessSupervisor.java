package com.agy.core;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;

import com.agy.runtime.RuntimeConfig;
import com.agy.runtime.RuntimeManager;
import com.agy.runtime.RuntimePaths;
import com.agy.util.CoreUrl;
import com.agy.util.ErrorText;
import com.agy.util.ProcessUtils;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Supervises the core for its whole life. One pass = install, launch, wait for
 * ready, then block until exit. Intentional stops end the loop; an unexpected
 * exit is auto-restarted with exponential backoff up to MAX_RESTARTS, the
 * budget refilling after SUSTAINED_READY_MS of uptime.
 */
public final class CoreProcessSupervisor {

    private static final String TAG = "CoreProcessSupervisor";
    /** Serializes teardown and startup across supervisor instances so two cores never contend on the same port. */
    private static final Object LAUNCH_LOCK = new Object();

    private final Context appContext;
    private final RuntimeManager runtime;
    private final OpenUrlWatcher openUrlWatcher;

    private volatile Process process;
    private volatile boolean stopping = false;
    private Thread worker;

    public CoreProcessSupervisor(Context context, RuntimeManager runtime,
                                 OpenUrlWatcher openUrlWatcher) {
        this.appContext = context.getApplicationContext();
        this.runtime = runtime;
        this.openUrlWatcher = openUrlWatcher;
    }

    public void start() {
        stopping = false;
        worker = new Thread(this::runCore, "CoreServerThread");
        worker.start();
    }

    public void stop() {
        stopping = true;
        final Process proc = process;
        if (proc != null) {
            try {
                proc.destroy();
            } catch (Throwable ignored) {
            }
            Thread reaper = new Thread(
                    () -> ProcessUtils.terminateAndWait(proc, 450L, 450L),
                    "CoreStopReaper");
            reaper.setDaemon(true);
            reaper.start();
        }
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void runCore() {
        synchronized (LAUNCH_LOCK) {
            runCoreLocked();
        }
    }

    private static final int MAX_BIND_CONFLICT_RETRIES = 3;

    private void runCoreLocked() {
        int attempt = 0;
        int bindConflictRetries = 0;
        Set<Integer> conflictedPorts = new HashSet<>();
        while (!stopping) {
            Writer log = CoreLogWriter.open(appContext.getFilesDir());
            try {
                CoreRuntimeState.lastError = null;
                CoreRuntimeState.restarting = false;
                CoreRuntimeState.corePid = 0;
                CoreRuntimeState.remoteTunnelConnected = false;
                CoreRuntimeState.remoteTunnelConnecting = false;
                CoreRuntimeState.remoteWebRtcActive = false;
                int preferredPort = RuntimeConfig.httpsPort(appContext);
                int chosenPort = preparePortBeforeLaunch(preferredPort, conflictedPorts, log);
                if (stopping) {
                    break;
                }
                runtime.setHttpsPort(chosenPort);
                CoreRuntimeState.httpsPort = chosenPort;
                Process proc = CoreLauncher.launch(runtime, appContext.getFilesDir());
                process = proc;

                final Writer streamWriter = log;
                Thread streamer = new Thread(() -> streamLog(proc, streamWriter), "CoreStreamThread");
                streamer.setDaemon(true);
                streamer.start();

                if (!waitForReady(proc, chosenPort, log)) {
                    if (stopping) {
                        break;
                    }
                    if (bindConflictRetries < MAX_BIND_CONFLICT_RETRIES
                            && isBindConflictError(CoreRuntimeState.lastError)) {
                        bindConflictRetries++;
                        conflictedPorts.add(chosenPort);
                        Log.w(TAG, "bind conflict on port " + chosenPort
                                + "; retrying on another loopback port ("
                                + bindConflictRetries + "/" + MAX_BIND_CONFLICT_RETRIES + ")");
                        CoreLogWriter.writeLine(log, "bind conflict on port " + chosenPort
                                + "; retrying on another loopback port ("
                                + bindConflictRetries + "/" + MAX_BIND_CONFLICT_RETRIES + ")");
                        destroy(proc);
                        CoreLogWriter.closeQuietly(log);
                        log = null;
                        continue;
                    }
                    // Ready timeout / launch death is fatal: no blind auto-restart.
                    if (CoreRuntimeState.lastError == null) {
                        CoreRuntimeState.lastError =
                                "core did not become ready within " + CoreReadyProbe.READY_TIMEOUT_MS + "ms";
                        CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                    }
                    destroy(proc);
                    break;
                }

                bindConflictRetries = 0;
                conflictedPorts.clear();

                long readyAt = System.currentTimeMillis();
                try {
                    proc.waitFor();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                if (stopping) {
                    break;
                }

                int code = ProcessUtils.exitCode(proc);
                if (System.currentTimeMillis() - readyAt >= CoreRestartPolicy.SUSTAINED_READY_MS) {
                    attempt = 0;
                }
                CoreRuntimeState.serverUrl = null;
                CoreRuntimeState.corePid = 0;
                CoreRuntimeState.remoteTunnelConnected = false;
                CoreRuntimeState.remoteTunnelConnecting = false;
                CoreRuntimeState.remoteWebRtcActive = false;
                attempt++;
                if (code == 159 && attempt >= 2 && disableRemoteControlOnSeccompCrash(appContext.getFilesDir(), log)) {
                    Log.w(TAG, "auto-disabled remoteControlEnabled after repeated SIGSYS (code 159) to prevent crash loop");
                }
                String tail = getLastLinesFromLog(appContext.getFilesDir(), 15);
                if (attempt > CoreRestartPolicy.MAX_RESTARTS) {
                    CoreRuntimeState.restarting = false;
                    CoreRuntimeState.lastError = "core crashed " + CoreRestartPolicy.MAX_RESTARTS
                            + " times; giving up (last exit code " + code + ")"
                            + (tail.isEmpty() ? "" : "\n--- core.log tail ---\n" + tail);
                    CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                    break;
                }
                long delay = CoreRestartPolicy.delayFor(attempt);
                CoreRuntimeState.restarting = true;
                CoreRuntimeState.lastError = "core exited unexpectedly (code " + code
                        + "); restarting in " + (delay / 1000) + "s (attempt "
                        + attempt + "/" + CoreRestartPolicy.MAX_RESTARTS + ")"
                        + (tail.isEmpty() ? "" : "\n--- core.log tail ---\n" + tail);
                Log.w(TAG, CoreRuntimeState.lastError);
                CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                CoreLogWriter.closeQuietly(log);
                log = null;
                sleepInterruptible(delay);
            } catch (Exception e) {
                if (stopping) {
                    break;
                }
                Log.e(TAG, "core start failed", e);
                CoreRuntimeState.lastError = ErrorText.describe(e);
                CoreLogWriter.writeLine(log, "core start failed: " + CoreRuntimeState.lastError);
                // install/launch failure: fail-closed, user retries from the splash.
                break;
            } finally {
                CoreLogWriter.closeQuietly(log);
            }
        }
    }

    private boolean waitForReady(Process proc, int port, Writer log) {
        long start = System.currentTimeMillis();
        String csrf = runtime.getCsrfToken();
        while (System.currentTimeMillis() - start < CoreReadyProbe.READY_TIMEOUT_MS) {
            if (stopping) {
                return false;
            }
            if (!ProcessUtils.isAlive(proc)) {
                int code = ProcessUtils.exitCode(proc);
                ProcessUtils.sleep(200);
                String lastLogs = getLastLinesFromLog(appContext.getFilesDir(), 10);
                CoreRuntimeState.lastError = "core process exited before it became ready (exit code " + code + ")"
                        + (lastLogs.isEmpty() ? "" : "\n--- core.log tail ---\n" + lastLogs);
                CoreLogWriter.writeLine(log, CoreRuntimeState.lastError);
                return false;
            }
            if (CoreReadyProbe.probeOnce(port)) {
                // Settle briefly and verify our newly spawned process is still alive
                // and owning the port (prevents false-ready against a dying socket).
                ProcessUtils.sleep(80);
                if (!ProcessUtils.isAlive(proc) || !CoreReadyProbe.isPortOpen(port, 200)) {
                    continue;
                }
                CoreRuntimeState.lastError = null;
                CoreRuntimeState.restarting = false;
                CoreRuntimeState.readyGeneration++;
                CoreRuntimeState.serverUrl = CoreUrl.startUrl(port, csrf);
                String safeUrl = CoreUrl.startUrl(port);
                Log.i(TAG, "core ready: " + safeUrl);
                CoreLogWriter.writeLine(log, "core ready: " + safeUrl);
                return true;
            }
        }
        return false;
    }

    private void streamLog(Process proc, Writer log) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(proc.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                Log.d(TAG, line);
                CoreLogWriter.writeLine(log, line);
                inspectStreamTelemetry(line);
                openUrlWatcher.handleStreamLine(line);
            }
        } catch (Exception e) {
            if (!stopping) {
                Log.w(TAG, "log stream ended", e);
            }
        }
    }

    /**
     * Tracks core PID, Remote Control V2 / WebRTC tunnel state, and active agent
     * turns directly from the live stdout/stderr stream with zero disk I/O.
     */
    private static void inspectStreamTelemetry(String line) {
        if (line == null || line.isEmpty()) {
            return;
        }
        if (CoreRuntimeState.corePid <= 0) {
            int pidIdx = line.indexOf("Starting language server process with pid ");
            if (pidIdx >= 0) {
                String rest = line.substring(pidIdx + "Starting language server process with pid ".length()).trim();
                int end = 0;
                while (end < rest.length() && Character.isDigit(rest.charAt(end))) {
                    end++;
                }
                if (end > 0) {
                    try {
                        CoreRuntimeState.corePid = Integer.parseInt(rest.substring(0, end));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (line.contains("Connection status: Connected")) {
            CoreRuntimeState.remoteTunnelConnected = true;
            CoreRuntimeState.remoteTunnelConnecting = false;
        } else if (line.contains("TransportMultiplexer upgraded to authenticated WebRTC DataChannel")) {
            CoreRuntimeState.remoteTunnelConnected = true;
            CoreRuntimeState.remoteTunnelConnecting = false;
            CoreRuntimeState.remoteWebRtcActive = true;
            CoreRuntimeState.lastRemotePeerActivityMs = System.currentTimeMillis();
            if (!CoreRuntimeState.wakeLockHeld) {
                CoreServerService.notifyPowerStateChanged();
            }
        } else if (line.contains("TransportMultiplexer detached the WebRTC DataChannel")) {
            CoreRuntimeState.remoteWebRtcActive = false;
        } else if (line.contains("Starting V2 remote control connection")) {
            CoreRuntimeState.remoteTunnelConnecting = true;
        } else if (line.contains("Staying disconnected:")
                || line.contains("Remote control disabled, stopping connection")
                || line.contains("Connection loop exited:")
                || line.contains("WebChannel OnClose callback triggered")) {
            CoreRuntimeState.remoteTunnelConnected = false;
            CoreRuntimeState.remoteTunnelConnecting = false;
            CoreRuntimeState.remoteWebRtcActive = false;
        }

        if (line.contains("SEND_USER_CASCADE_MESSAGE")
                || line.contains(":streamGenerateContent")
                || line.contains(":generateContent")) {
            long now = System.currentTimeMillis();
            CoreRuntimeState.lastAgentActivityMs = now;
            if (CoreRuntimeState.remoteWebRtcActive) {
                CoreRuntimeState.lastRemotePeerActivityMs = now;
            }
            if (!CoreRuntimeState.wakeLockHeld) {
                CoreServerService.notifyPowerStateChanged();
            }
        }
    }

    private void sleepInterruptible(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!stopping) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return;
            }
            ProcessUtils.sleep(Math.min(left, 250));
        }
    }

    private static void destroy(Process proc) {
        if (proc != null) {
            ProcessUtils.terminateAndWait(proc, 500L, 500L);
        }
    }

    /** Returns true when a core startup error indicates a loopback TCP bind collision. */
    public static boolean isBindConflictError(String error) {
        if (error == null || error.isEmpty()) {
            return false;
        }
        String lower = error.toLowerCase(Locale.US);
        return lower.contains("address already in use")
                || lower.contains("eaddrinuse")
                || lower.contains("bind:");
    }

    /**
     * Reaps any orphaned same-UID {@code liblanguage_server.so} process holding
     * {@code preferredPort} (or launched from this profile's filesDir), waits briefly
     * if a stale same-UID process was reaped, and selects a free loopback port so
     * concurrent Android user profiles (Dual Apps, Work Profile, Multiple Users)
     * never collide on 127.0.0.1.
     */
    private int preparePortBeforeLaunch(int preferredPort, Set<Integer> excludedPorts, Writer log) {
        boolean preferredExcluded = excludedPorts != null && excludedPorts.contains(preferredPort);
        List<Integer> stalePids = findSameUidCorePids(preferredPort);
        if (!stalePids.isEmpty()) {
            Log.w(TAG, "reaping stale same-UID core process(es) before launch: " + stalePids);
            CoreLogWriter.writeLine(log, "reaping stale core process(es) on port " + preferredPort + ": " + stalePids);
            signalPids(stalePids, OsConstants.SIGTERM);
            waitForPidsExit(stalePids, 450L);
            List<Integer> survivors = findSameUidCorePids(preferredPort);
            if (!survivors.isEmpty()) {
                signalPids(survivors, OsConstants.SIGKILL);
                waitForPidsExit(survivors, 450L);
            }
        }
        if (!preferredExcluded) {
            if (!stalePids.isEmpty()) {
                if (!CoreReadyProbe.isPortBindable(preferredPort)) {
                    Log.w(TAG, "port " + preferredPort + " still busy after reaping stale core; waiting for socket release");
                    long deadline = System.currentTimeMillis() + 2500L;
                    while (!stopping && System.currentTimeMillis() < deadline) {
                        List<Integer> holders = findSameUidCorePids(preferredPort);
                        if (!holders.isEmpty()) {
                            signalPids(holders, OsConstants.SIGKILL);
                        }
                        if (CoreReadyProbe.isPortBindable(preferredPort)) {
                            break;
                        }
                        ProcessUtils.sleep(60);
                    }
                }
            } else if (!CoreReadyProbe.isPortBindable(preferredPort)) {
                // No same-UID core owns the port (likely another Android user profile or app):
                // pause once briefly instead of stalling for 2.5s before selecting a free port.
                ProcessUtils.sleep(120);
            }
        }
        int chosen = CoreReadyProbe.findFreeLoopbackPort(preferredPort, excludedPorts);
        if (chosen != preferredPort) {
            String msg = "preferred port " + preferredPort
                    + " is busy (likely another user profile/app); using loopback port " + chosen;
            Log.i(TAG, msg);
            CoreLogWriter.writeLine(log, msg);
        }
        return chosen;
    }

    private List<Integer> findSameUidCorePids(int port) {
        List<Integer> result = new ArrayList<>();
        try {
            int myUid = Os.getuid();
            int myPid = Os.getpid();
            String portStr = String.valueOf(port);
            String filesPath = appContext.getFilesDir().getAbsolutePath();
            File procDir = new File("/proc");
            String[] entries = procDir.list();
            if (entries == null) {
                return result;
            }
            for (String entry : entries) {
                if (entry == null || entry.isEmpty() || !Character.isDigit(entry.charAt(0))) {
                    continue;
                }
                int pid;
                try {
                    pid = Integer.parseInt(entry);
                } catch (NumberFormatException nfe) {
                    continue;
                }
                if (pid <= 1 || pid == myPid) {
                    continue;
                }
                File pidDir = new File(procDir, entry);
                try {
                    StructStat st = Os.stat(pidDir.getAbsolutePath());
                    if (st == null || st.st_uid != myUid) {
                        continue;
                    }
                } catch (Throwable ignored) {
                    continue;
                }
                String cmdline = readProcCmdline(new File(pidDir, "cmdline"));
                if (cmdline.isEmpty() || !cmdline.contains(RuntimePaths.CORE_NAME)) {
                    continue;
                }
                if (cmdline.contains(filesPath)
                        || cmdline.contains("--https_server_port " + portStr + " ")
                        || cmdline.endsWith("--https_server_port " + portStr)) {
                    result.add(pid);
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static String readProcCmdline(File cmdlineFile) {
        try (FileInputStream fis = new FileInputStream(cmdlineFile);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = fis.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    if (buf[i] == 0) {
                        buf[i] = ' ';
                    }
                }
                bos.write(buf, 0, n);
                if (bos.size() >= 8192) {
                    break;
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void signalPids(List<Integer> pids, int sig) {
        for (Integer pid : pids) {
            if (pid != null && pid > 1) {
                try {
                    Os.kill(pid, sig);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void waitForPidsExit(List<Integer> pids, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            boolean anyAlive = false;
            for (Integer pid : pids) {
                if (pid != null && new File("/proc/" + pid).exists()) {
                    anyAlive = true;
                    break;
                }
            }
            if (!anyAlive) {
                return;
            }
            ProcessUtils.sleep(35);
        }
    }

    private static boolean disableRemoteControlOnSeccompCrash(File filesDir, Writer log) {
        try {
            File cfg = new File(filesDir, ".gemini/config/config.json");
            if (!cfg.isFile() || cfg.length() == 0) {
                return false;
            }
            String raw;
            try (FileInputStream fis = new FileInputStream(cfg)) {
                raw = com.agy.util.IoUtil.readAll(fis, "UTF-8").trim();
            }
            if (raw.isEmpty()) {
                return false;
            }
            org.json.JSONObject root = new org.json.JSONObject(raw);
            org.json.JSONObject us = root.optJSONObject("userSettings");
            if (us != null && us.optBoolean("remoteControlEnabled", false)) {
                us.put("remoteControlEnabled", false);
                com.agy.util.AtomicFileWriter.writeText(cfg, root.toString(2) + "\n");
                CoreLogWriter.writeLine(log,
                        "[safety] disabled remoteControlEnabled after SIGSYS (159) to recover startup");
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String getLastLinesFromLog(java.io.File filesDir, int maxLines) {
        java.io.File logFile = new java.io.File(filesDir, "logs/core.log");
        if (!logFile.isFile()) {
            return "";
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (BufferedReader br = new BufferedReader(new java.io.FileReader(logFile))) {
            String l;
            while ((l = br.readLine()) != null) {
                lines.add(l);
                if (lines.size() > maxLines) {
                    lines.remove(0);
                }
            }
        } catch (Exception ignored) {
        }
        return String.join("\n", lines);
    }
}
