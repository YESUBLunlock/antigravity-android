package com.agy.runtime;

import android.content.Context;

import com.agy.BuildConfig;

/** App-level constants sourced from the generated BuildConfig. */
public final class RuntimeConfig {

    public static final int DEFAULT_HTTPS_PORT = BuildConfig.PORT;
    public static final String CORE_VERSION = BuildConfig.CORE_VERSION;
    public static final int MIN_API = BuildConfig.MIN_API;

    private static final int PER_USER_RANGE = 100000;
    public static final int SECONDARY_PROFILE_PORT_BASE_RELEASE = 45200;
    public static final int SECONDARY_PROFILE_PORT_BASE_OTHER = 46200;
    public static final int SECONDARY_PROFILE_PORT_SPAN = 1000;
    private static final int RESERVED_PORT_RANGE_START = 45157;
    private static final int RESERVED_PORT_RANGE_END = 45199;

    private RuntimeConfig() {
    }

    /** Returns the Android user/profile ID derived from the process UID (0 for primary user). */
    public static int currentUserId() {
        try {
            return Math.max(0, android.os.Process.myUid() / PER_USER_RANGE);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * Maps a configured base port to a deterministic loopback port for the given Android user ID.
     * Primary user (0) keeps the base port unchanged; secondary profiles use a dedicated range
     * outside 45157..45199 (release, dev, and UsbOtgBridgeServer).
     */
    public static int portForUserId(int basePort, int userId) {
        if (userId <= 0) {
            return basePort;
        }
        int rangeBase = (basePort == 45157)
                ? SECONDARY_PROFILE_PORT_BASE_RELEASE
                : SECONDARY_PROFILE_PORT_BASE_OTHER;
        return rangeBase + ((userId - 1) % SECONDARY_PROFILE_PORT_SPAN);
    }

    /** True if port falls inside the reserved release/dev/UsbOtgBridgeServer range (45157..45199). */
    public static boolean isReservedPort(int port) {
        return port >= RESERVED_PORT_RANGE_START && port <= RESERVED_PORT_RANGE_END;
    }

    /** The configured base port from res/values/gen.xml, else the BuildConfig default. */
    public static int baseHttpsPort(Context appContext) {
        if (appContext != null) {
            try {
                int resId = appContext.getResources().getIdentifier(
                        "https_server_port", "integer", appContext.getPackageName());
                if (resId != 0) {
                    return appContext.getResources().getInteger(resId);
                }
            } catch (Exception ignored) {
            }
        }
        return DEFAULT_HTTPS_PORT;
    }

    /** The deterministic preferred HTTPS port for the current Android user profile. */
    public static int httpsPort(Context appContext) {
        return portForUserId(baseHttpsPort(appContext), currentUserId());
    }
}
