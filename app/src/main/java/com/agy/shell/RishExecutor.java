package com.agy.shell;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.Map;

/**
 * Executes shell commands with 3-tier fallback:
 *   1. Root ({@code su}) if granted via {@link RootShellClient}
 *   2. Shizuku / Sui ({@link ShizukuBinderClient} direct Binder IPC, then CLI {@code rish})
 *   3. Standard unprivileged {@code /system/bin/sh} using the app's own permissions
 */
public final class RishExecutor {

    private final Context appContext;
    private final RishLocator locator;

    public RishExecutor(Context context) {
        this.appContext = context.getApplicationContext();
        this.locator = new RishLocator(context);
    }

    /** Runs {@code cmd} via SU -> Shizuku/Sui -> standard shell. Returns combined stdout/stderr. */
    public String exec(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) {
            return "error: empty command";
        }

        // Tier 1: Root (su)
        if (RootShellClient.isRootAvailable()) {
            RootShellClient.ExecResult rootRes = RootShellClient.exec(appContext, cmd);
            if (rootRes.transportAvailable) {
                if (rootRes.exitCode != 0 && rootRes.output.isEmpty()) {
                    return "error: su exited " + rootRes.exitCode;
                }
                return rootRes.output;
            }
        }

        // Tier 2a: Direct Binder IPC to Sui, official Shizuku, or any Shizuku fork
        ShizukuBinderClient.ExecResult direct =
                ShizukuBinderClient.execInProcess(appContext, cmd, 8000L);
        if (!direct.isTransportUnavailable()) {
            if (direct.exitCode != 0 && direct.output.isEmpty()) {
                return "error: rish exited " + direct.exitCode;
            }
            return direct.output;
        }

        // Tier 2b: CLI rish binary (e.g. usr/bin/rish from agy-adb-bridge or runtime/bin/rish)
        File rish = locator.rishBinary();
        if (rish.isFile() && rish.canExecute()) {
            String rishOut = runProcess(
                    new String[]{rish.getAbsolutePath(), "-c", "env -u LD_LIBRARY_PATH " + cmd},
                    true);
            if (rishOut != null) {
                return rishOut;
            }
        }

        // Tier 3: Standard unprivileged /system/bin/sh (app's own available permissions)
        String stdOut = runProcess(new String[]{"/system/bin/sh", "-c", cmd}, false);
        if (stdOut != null) {
            return stdOut;
        }
        return "error: " + (direct.error != null ? direct.error : "shell execution failed");
    }

    private String runProcess(String[] argv, boolean setRishAppId) {
        ProcessBuilder pb = new ProcessBuilder(argv);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.remove("LD_LIBRARY_PATH");
        env.remove("LD_PRELOAD");
        if (setRishAppId) {
            env.put("RISH_APPLICATION_ID", appContext.getPackageName());
            env.put("RISH_NO_STDIN", "1");
            env.put("RISH_TIMEOUT", String.valueOf(ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS / 1000L));
        }
        pb.directory(appContext.getFilesDir());
        Process process = null;
        try {
            process = pb.start();
            // Never hold stdin open for non-interactive exec(cmd)
            try {
                process.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            final Process proc = process;
            final StringBuilder out = new StringBuilder();
            Thread readerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            synchronized (out) {
                                out.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }, "RishExecReader");
            readerThread.setDaemon(true);
            readerThread.start();

            final int[] codeBox = new int[]{-1};
            final boolean[] doneBox = new boolean[]{false};
            Thread waitThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        codeBox[0] = proc.waitFor();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        doneBox[0] = true;
                    }
                }
            }, "RishExecWait");
            waitThread.setDaemon(true);
            waitThread.start();
            waitThread.join(ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS + 2000L);
            if (!doneBox[0]) {
                proc.destroy();
                readerThread.join(250L);
                String partial;
                synchronized (out) {
                    partial = out.toString().trim();
                }
                return partial.isEmpty()
                        ? ("error: rish timed out after " + (ShizukuBinderClient.DEFAULT_IN_PROCESS_TIMEOUT_MS / 1000L) + "s")
                        : partial;
            }
            readerThread.join(2000L);
            int code = codeBox[0];
            String text;
            synchronized (out) {
                text = out.toString().trim();
            }
            if (setRishAppId && code != 0
                    && (text.contains("Shizuku") || text.contains("binder") || text.contains("not found"))) {
                return null;
            }
            if (code != 0 && text.isEmpty()) {
                return "error: shell exited " + code;
            }
            return text;
        } catch (Exception e) {
            return null;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
