package com.agy.shell;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight Root ({@code su}) probe and command runner supporting Magisk,
 * KernelSU, APatch, and standard Android {@code su} binaries.
 *
 * Probing runs off the main thread once at startup so the app tries {@code su}
 * first, then falls back cleanly to Shizuku/Sui or standard app permissions.
 */
public final class RootShellClient {

    private static final String TAG = "RootShellClient";

    private static final String[] SU_CANDIDATES = new String[]{
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/debug_ramdisk/su",
            "/magisk/.core/bin/su",
            "/vendor/bin/su"
    };

    private static volatile boolean probed = false;
    private static volatile boolean rootGranted = false;
    private static volatile String resolvedSuPath = null;

    private RootShellClient() {
    }

    public static final class ExecResult {
        public final int exitCode;
        public final String output;
        public final boolean transportAvailable;

        public ExecResult(int exitCode, String output, boolean transportAvailable) {
            this.exitCode = exitCode;
            this.output = output != null ? output : "";
            this.transportAvailable = transportAvailable;
        }
    }

    /** Returns the resolved {@code su} path if a candidate binary exists on disk, or null. */
    public static String findSuBinary() {
        String cached = resolvedSuPath;
        if (cached != null) {
            return cached;
        }
        for (String path : SU_CANDIDATES) {
            File f = new File(path);
            if (f.isFile() && f.canExecute()) {
                return path;
            }
        }
        // Check PATH entries (e.g. /apex/... or custom root manager bind mounts)
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isEmpty()) {
            for (String dir : pathEnv.split(":")) {
                if (dir == null || dir.isEmpty()) continue;
                File f = new File(dir, "su");
                if (f.isFile() && f.canExecute()) {
                    return f.getAbsolutePath();
                }
            }
        }
        return null;
    }

    public static boolean isProbed() {
        return probed;
    }

    public static boolean hasSuBinary() {
        return findSuBinary() != null;
    }

    public static boolean isRootAvailable() {
        return rootGranted && resolvedSuPath != null;
    }

    /**
     * Synchronously probes {@code su -c id} with a bounded timeout.
     * Must only be called on a background thread.
     */
    public static synchronized boolean probeSync(Context context, long timeoutMs) {
        return probeSync(context, timeoutMs, false);
    }

    /**
     * Synchronously probes {@code su -c id}, optionally bypassing the cached
     * startup result when triggered explicitly by the user from Permissions UI.
     */
    public static synchronized boolean probeSync(Context context, long timeoutMs, boolean forceReprobe) {
        if (!forceReprobe && probed) {
            return rootGranted;
        }
        if (forceReprobe) {
            resolvedSuPath = null;
        }
        String suPath = findSuBinary();
        if (suPath == null) {
            // Last-ditch PATH lookup via bare "su" in case KernelSU hides path from stat()
            suPath = "su";
        }
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(suPath, "-c", "id");
            pb.redirectErrorStream(true);
            cleanEnv(pb);
            if (context != null) {
                pb.directory(context.getApplicationContext().getFilesDir());
            }
            p = pb.start();
            final Process proc = p;
            final StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        out.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "RootProbeReader");
            reader.setDaemon(true);
            reader.start();

            boolean finished = p.waitFor(Math.max(1000L, timeoutMs), TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                Log.i(TAG, "su probe timed out after " + timeoutMs + "ms");
                rootGranted = false;
                probed = true;
                return false;
            }
            reader.join(500L);
            int code = p.exitValue();
            String text = out.toString();
            if (code == 0 && text.contains("uid=0")) {
                resolvedSuPath = suPath;
                rootGranted = true;
                probed = true;
                Log.i(TAG, "Root access granted via " + suPath);
                return true;
            }
            Log.i(TAG, "su unavailable or denied (exit=" + code + ")");
        } catch (Throwable t) {
            Log.d(TAG, "su probe failed: " + t.getMessage());
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
        rootGranted = false;
        probed = true;
        return false;
    }

    /** Executes {@code cmd} via {@code su -c}. */
    public static ExecResult exec(Context context, String cmd) {
        if (!isRootAvailable()) {
            return new ExecResult(-1, "", false);
        }
        if (cmd == null || cmd.trim().isEmpty()) {
            return new ExecResult(1, "error: empty command", true);
        }
        String suPath = resolvedSuPath;
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(suPath, "-c", cmd);
            pb.redirectErrorStream(true);
            cleanEnv(pb);
            if (context != null) {
                pb.directory(context.getApplicationContext().getFilesDir());
            }
            p = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            int code = p.waitFor();
            return new ExecResult(code, out.toString().trim(), true);
        } catch (Throwable t) {
            return new ExecResult(-1, "error: " + t.getMessage(), false);
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Streams {@code srcFile} into {@code remotePath} using {@code su}. Returns written byte count or -1. */
    public static long streamFileAsRoot(Context context, File srcFile, String remotePath) {
        if (!isRootAvailable() || srcFile == null || !srcFile.isFile()) {
            return -1L;
        }
        String streamCmd = "rm -f " + remotePath
                + " && cat > " + remotePath
                + " && chmod 644 " + remotePath
                + " && wc -c < " + remotePath;
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(resolvedSuPath, "-c", streamCmd);
            pb.redirectErrorStream(true);
            cleanEnv(pb);
            if (context != null) {
                pb.directory(context.getApplicationContext().getFilesDir());
            }
            p = pb.start();
            try (InputStream fis = new BufferedInputStream(new FileInputStream(srcFile), 65536);
                 OutputStream pos = new BufferedOutputStream(p.getOutputStream(), 65536)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    pos.write(buf, 0, n);
                }
                pos.flush();
            }
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line.trim());
                }
            }
            int code = p.waitFor();
            if (code != 0) {
                return -1L;
            }
            String digits = out.toString().replaceAll("[^0-9]", "");
            return digits.isEmpty() ? -1L : Long.parseLong(digits);
        } catch (Throwable t) {
            Log.w(TAG, "streamFileAsRoot failed: " + t.getMessage());
            return -1L;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void cleanEnv(ProcessBuilder pb) {
        Map<String, String> env = pb.environment();
        env.remove("LD_LIBRARY_PATH");
        env.remove("LD_PRELOAD");
    }
}
