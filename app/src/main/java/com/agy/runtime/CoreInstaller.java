package com.agy.runtime;

import android.content.Context;
import android.util.Log;

import com.agy.core.CoreRuntimeState;
import com.agy.install.EnvInstaller;
import com.agy.util.AssetUnpacker;
import com.agy.util.FileModeUtil;

import java.io.File;
import java.io.IOException;

/** Phase 1: extract + verify the core runtime and the web UI (fail-closed). */
public final class CoreInstaller {

    private static final String TAG = "CoreInstaller";

    /**
     * Global lock serializing runtime extraction/verification and dynamic bridge
     * generation in {@code runtime/bin} so background {@code EnvInstallThread}
     * cannot overwrite shims (e.g. {@code bin/chrome}) mid-verification.
     */
    public static final Object RUNTIME_LOCK = new Object();

    private CoreInstaller() {
    }

    public static void installCore(RuntimeManager rm) {
        synchronized (RUNTIME_LOCK) {
            CoreRuntimeState.installing = true;
            try {
                installCoreLocked(rm);
            } finally {
                CoreRuntimeState.installPhase = "";
                CoreRuntimeState.installing = false;
            }
        }
    }

    static boolean supportsArm64(String[] abis) {
        if (abis == null) {
            return false;
        }
        for (String abi : abis) {
            if ("arm64-v8a".equals(abi)) {
                return true;
            }
        }
        return false;
    }

    private static void assertArm64Supported() {
        String[] abis = android.os.Build.SUPPORTED_ABIS;
        if (!supportsArm64(abis)) {
            throw new IllegalStateException(
                    "Unsupported device architecture: Antigravity for Android requires a 64-bit ARM64 (arm64-v8a) Android OS. Supported ABIs on this device: "
                            + java.util.Arrays.toString(abis));
        }
    }

    private static void installCoreLocked(RuntimeManager rm) {
        assertArm64Supported();
        Context ctx = rm.appContext();
        File runtimeDir = rm.getRuntimeDir();
        String expectedHash = getAssetManifestHash(ctx);
        boolean upToDate = isRuntimeUpToDate(rm, expectedHash);
        boolean webExtracted = isWebExtracted(rm);
        if (!upToDate || !webExtracted) {
            CoreRuntimeState.installPhase = "extracting";
        }

        Thread webThread = null;
        final java.util.concurrent.atomic.AtomicReference<IOException> webError =
                new java.util.concurrent.atomic.AtomicReference<>(null);
        if (!upToDate && !webExtracted) {
            final File webDir = rm.getWebDir();
            webThread = new Thread(() -> {
                try {
                    AssetUnpacker.unpackTree(ctx, RuntimePaths.WEB_ASSET, webDir);
                    writeMarker(webDir, RuntimePaths.WEB_MARKER);
                } catch (IOException e) {
                    webError.set(e);
                }
            }, "AgyWebUnpackThread");
            webThread.start();
        }

        if (!upToDate) {
            Log.i(TAG, "extracting assets/runtime (first launch or runtime update)");
            java.util.Map<String, String> runtimeHashes;
            try {
                wipe(rm, runtimeDir);
                runtimeHashes = AssetUnpacker.unpackTreeWithHashes(
                        ctx, RuntimePaths.RUNTIME_ASSET, runtimeDir);
            } catch (IOException e) {
                awaitWebThread(webThread);
                throw new IllegalStateException(
                        "cannot unpack assets/runtime into " + runtimeDir
                                + ": " + AssetUnpacker.describeIoError(e, runtimeDir), e);
            }
            FileModeUtil.recursiveSetReadableExecutable(rm.getBinDir());
            FileModeUtil.recursiveSetReadableExecutable(rm.getLibDir());
            String manifestError = ManifestVerifier.verifyError(ctx, runtimeDir, runtimeHashes);
            if (manifestError != null) {
                awaitWebThread(webThread);
                throw new IllegalStateException(
                        "runtime integrity check failed: " + manifestError);
            }
            writeMarker(rm.getRuntimeDir(), RuntimePaths.RUNTIME_MARKER, expectedHash);
        } else {
            Log.i(TAG, "runtime up to date (manifest hash matched); skipping extract");
        }

        if (webThread != null) {
            awaitWebThread(webThread);
            IOException we = webError.get();
            if (we != null) {
                throw new IllegalStateException(
                        "cannot unpack assets/web into " + rm.getWebDir()
                                + ": " + AssetUnpacker.describeIoError(we, rm.getWebDir()), we);
            }
        } else if (!webExtracted) {
            try {
                AssetUnpacker.unpackTree(ctx, RuntimePaths.WEB_ASSET, rm.getWebDir());
                writeMarker(rm.getWebDir(), RuntimePaths.WEB_MARKER);
            } catch (IOException e) {
                throw new IllegalStateException(
                        "cannot unpack assets/web into " + rm.getWebDir()
                                + ": " + AssetUnpacker.describeIoError(e, rm.getWebDir()), e);
            }
        }
        CoreRuntimeState.installPhase = "";
        // Ensure rish_shizuku.dex and rish_agy.dex are always read-only (Android 14-16 ART
        // Safer DCL aborts with SIGABRT if any dynamically loaded dex file is writable).
        for (String dexName : new String[]{"rish_shizuku.dex", "rish_agy.dex"}) {
            File rishDex = new File(rm.getBinDir(), dexName);
            if (rishDex.isFile()) {
                FileModeUtil.setReadOnly(rishDex);
            }
        }
        // Exec bits are set once at extraction (and on every generated bridge), so
        // no recursive chmod is needed on a warm launch.
        rm.writeNetworkConfig();
        rm.startNetworkMonitor();
        OnboardingSeeder.seed(ctx, rm.getAppDataDir(), rm.getProjectsDir());
        com.agy.bridge.EngineBridge.protectAndroidNativePlugins(rm.getGeminiDir());
        com.agy.bridge.EngineBridge.normalizeExistingPlugins(
                rm.getGeminiDir(), ctx.getFilesDir().getAbsolutePath());
        com.agy.bridge.EngineBridge.repairPluginCliWrappers(
                rm.getGeminiDir(), ctx.getFilesDir());
        com.agy.bridge.EngineBridge.pruneDanglingBinSymlinks(rm.getAppDataDir());
        // Always ensure fallback shells and open-url shims are installed
        // in runtime/bin immediately regardless of whether the bionic prefix is extracted.
        ShellBridgeInstaller.installFallbackBridges(rm.getBinDir(), ctx);
        ShellBridgeInstaller.installOpenUrlShims(rm.getBinDir(), ctx);
        // If the env prefix survived a previous launch, its bridges are cheap to
        // (re)write now. A fresh env install rewrites them when it finishes.
        if (EnvInstaller.isInstalled(ctx)) {
            ShellBridgeInstaller.install(rm);
        }
    }

    private static void awaitWebThread(Thread webThread) {
        if (webThread == null) {
            return;
        }
        boolean interrupted = false;
        while (true) {
            try {
                webThread.join();
                break;
            } catch (InterruptedException ie) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isRuntimeUpToDate(RuntimeManager rm, String expectedHash) {
        if (expectedHash == null || expectedHash.isEmpty()) {
            return false;
        }
        File marker = new File(rm.getRuntimeDir(), RuntimePaths.RUNTIME_MARKER);
        File core = new File(rm.getBinDir(), RuntimePaths.CORE_NAME);
        File loader = new File(rm.getBinDir(), RuntimePaths.LOADER_NAME);
        File lseCompat = new File(rm.getLibDir(), "liblse_compat.so");
        if (!marker.isFile() || !core.isFile() || !loader.isFile() || !lseCompat.isFile()) {
            return false;
        }
        try {
            String actual = com.agy.util.IoUtil.readAll(new java.io.FileInputStream(marker), "UTF-8").trim();
            return expectedHash.equals(actual);
        } catch (Exception e) {
            return false;
        }
    }

    private static String getAssetManifestHash(Context ctx) {
        try (java.io.InputStream in = ctx.getAssets().open(RuntimePaths.MANIFEST_ASSET)) {
            return com.agy.util.Sha256.of(in);
        } catch (Exception e) {
            Log.w(TAG, "cannot hash asset manifest: " + e.getMessage());
            return "";
        }
    }

    private static boolean isWebExtracted(RuntimeManager rm) {
        File marker = new File(rm.getWebDir(), RuntimePaths.WEB_MARKER);
        if (!marker.isFile() || !new File(rm.getWebDir(), "main.js").isFile()) {
            return false;
        }
        try {
            long lastUpdate = rm.appContext().getPackageManager()
                    .getPackageInfo(rm.appContext().getPackageName(), 0).lastUpdateTime;
            if (marker.lastModified() < lastUpdate) {
                Log.i(TAG, "APK updated; refreshing assets/web");
                return false;
            }
        } catch (Exception ignored) {
        }
        return true;
    }

    private static void writeMarker(File dir, String name) {
        writeMarker(dir, name, "1");
    }

    private static void writeMarker(File dir, String name, String content) {
        try {
            com.agy.util.AtomicFileWriter.writeText(new File(dir, name), content + "\n");
        } catch (Exception e) {
            Log.w(TAG, "cannot write marker " + name + ": " + e.getMessage());
        }
    }

    private static void wipe(RuntimeManager rm, File dir) throws IOException {
        assertSafeToWipe(rm, dir);
        if (!dir.exists()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                wipe(rm, child);
            }
        }
        if (!dir.delete()) {
            throw new IOException("cannot delete " + dir);
        }
    }

    /**
     * Hard safety net: only regenerable state may be wiped. Refuses the app
     * files dir itself, the {@code $HOME/.gemini} user data, any ancestor of it,
     * and anything outside {@code getFilesDir()}.
     */
    private static void assertSafeToWipe(RuntimeManager rm, File dir) throws IOException {
        File files = rm.appContext().getFilesDir();
        String filesPath = files.getCanonicalPath();
        String geminiPath = new File(files, RuntimePaths.GEMINI_DIR).getCanonicalPath();
        String target = dir.getCanonicalPath();
        if (!target.startsWith(filesPath + File.separator)) {
            throw new IOException("refusing to wipe outside filesDir: " + dir);
        }
        if (target.equals(geminiPath)
                || target.startsWith(geminiPath + File.separator)
                || geminiPath.startsWith(target + File.separator)) {
            throw new IOException("refusing to wipe user data under .gemini: " + dir);
        }
    }
}
