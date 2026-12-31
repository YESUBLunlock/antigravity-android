package com.agy.core;

import com.agy.runtime.RuntimeConfig;
import com.agy.util.ProcessUtils;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;

/** One-shot TCP probe and loopback bindability check for the core's port. */
public final class CoreReadyProbe {

    public static final long READY_TIMEOUT_MS = 45000;
    /** Re-probe gap while the core boots; the port usually answers within ~1s. */
    private static final long RETRY_SLEEP_MS = 60;
    private static final int FALLBACK_RANGE_MIN = RuntimeConfig.SECONDARY_PROFILE_PORT_BASE_RELEASE;
    private static final int FALLBACK_RANGE_MAX = 47999;
    private static final int FALLBACK_PROBE_COUNT = 32;
    private static final int EPHEMERAL_PROBE_COUNT = 8;

    private CoreReadyProbe() {
    }

    public static boolean isPortOpen(int port, int connectTimeoutMs) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), connectTimeoutMs);
            return true;
        } catch (Exception notOpen) {
            return false;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** Returns true when 127.0.0.1:port is neither accepting connections nor bound by another socket. */
    public static boolean isPortBindable(int port) {
        if (port <= 0 || port > 65535) {
            return false;
        }
        if (isPortOpen(port, 80)) {
            return false;
        }
        try (ServerSocket ss = new ServerSocket()) {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 1);
            return true;
        } catch (Throwable busy) {
            return false;
        }
    }

    /**
     * Returns {@code preferredPort} if allowed and bindable; otherwise probes deterministic
     * fallback ports outside reserved range 45157..45199, then falls back to an ephemeral port.
     */
    public static int findFreeLoopbackPort(int preferredPort, Set<Integer> excludedPorts) {
        if (isAllowedPort(preferredPort, excludedPorts) && isPortBindable(preferredPort)) {
            return preferredPort;
        }
        int span = FALLBACK_RANGE_MAX - FALLBACK_RANGE_MIN + 1;
        int start = Math.max(preferredPort + 1, FALLBACK_RANGE_MIN);
        if (start > FALLBACK_RANGE_MAX) {
            start = FALLBACK_RANGE_MIN;
        }
        for (int i = 0; i < FALLBACK_PROBE_COUNT; i++) {
            int offset = ((start - FALLBACK_RANGE_MIN) + i) % span;
            int cand = FALLBACK_RANGE_MIN + offset;
            if (RuntimeConfig.isReservedPort(cand) || !isAllowedPort(cand, excludedPorts)) {
                continue;
            }
            if (isPortBindable(cand)) {
                return cand;
            }
        }
        for (int i = 0; i < EPHEMERAL_PROBE_COUNT; i++) {
            try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                int port = ss.getLocalPort();
                if (isAllowedPort(port, excludedPorts) && !RuntimeConfig.isReservedPort(port)) {
                    return port;
                }
            } catch (Throwable ignored) {
            }
        }
        return preferredPort;
    }

    private static boolean isAllowedPort(int port, Set<Integer> excludedPorts) {
        return port > 0 && port <= 65535 && (excludedPorts == null || !excludedPorts.contains(port));
    }

    public static boolean probeOnce(int port) {
        if (isPortOpen(port, 200)) {
            return true;
        }
        ProcessUtils.sleep(RETRY_SLEEP_MS);
        return false;
    }
}
