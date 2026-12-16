package com.agy.shell;

import android.content.Context;
import android.util.Log;

import com.agy.runtime.RuntimePaths;
import com.agy.util.AtomicFileWriter;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Privileged shell access with automatic 3-tier startup fallback:
 *   1. Root ({@code su}: Magisk / KernelSU / APatch)
 *   2. Shizuku / Sui ({@link ShizukuBinderClient} & {@code rish})
 *   3. Standard unprivileged app permissions
 */
public final class ShizukuBridge {

    private static final String TAG = "ShizukuBridge";

    public static final String MODE_ROOT = "root";
    public static final String MODE_SHIZUKU = "shizuku";
    public static final String MODE_STANDARD = "standard";

    private static final AtomicBoolean BOOTSTRAP_STARTED = new AtomicBoolean(false);
    private static final AtomicBoolean QUIET_PROBE_RUNNING = new AtomicBoolean(false);
    private static volatile String privilegeMode = MODE_STANDARD;

    private final Context appContext;
    private final RishLocator locator;
    private final RishExecutor executor;

    public ShizukuBridge(Context context) {
        this.appContext = context.getApplicationContext();
        this.locator = new RishLocator(context);
        this.executor = new RishExecutor(context);
    }

    public static String getPrivilegeMode() {
        return privilegeMode;
    }

    public boolean isRootAvailable() {
        return RootShellClient.isRootAvailable();
    }

    public boolean isShizukuAvailable() {
        if (ShizukuBinderClient.hasActiveBinderOrSui(appContext)) {
            return true;
        }
        File rish = locator.rishBinary();
        return rish.exists() && rish.canExecute();
    }

    public boolean isShizukuBinderRunning() {
        return ShizukuBinderClient.hasActiveBinderOrSui(appContext);
    }

    public boolean isShizukuPermissionGranted() {
        return ShizukuBinderClient.isPermissionGrantedNow(appContext);
    }

    public boolean isAvailable() {
        return isRootAvailable() || isShizukuAvailable();
    }

    /**
     * Silent non-prompting privilege check for the Permissions UI: detects already-granted
     * Shizuku/Sui binders and re-verifies previously persisted Root without popping new dialogs.
     */
    public void probeExistingPrivilegesQuietlyAsync(final Runnable onComplete) {
        if (!QUIET_PROBE_RUNNING.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String pkg = appContext.getPackageName();
                    android.os.IBinder binder = ShizukuBinderClient.acquireBinder(appContext, pkg, 1200L);
                    boolean shizukuOk = binder != null && binder.pingBinder()
                            && ShizukuBinderClient.ensurePermission(binder, pkg, 0L);

                    boolean rootOk = RootShellClient.isRootAvailable();
                    if (!rootOk && MODE_ROOT.equals(readPersistedPrivilegeMode())) {
                        rootOk = RootShellClient.probeSync(appContext, 3000L, false);
                    }

                    if (rootOk) {
                        privilegeMode = MODE_ROOT;
                        persistPrivilegeMode(MODE_ROOT);
                    } else if (shizukuOk) {
                        privilegeMode = MODE_SHIZUKU;
                        persistPrivilegeMode(MODE_SHIZUKU);
                    }
                } catch (Throwable ignored) {
                } finally {
                    QUIET_PROBE_RUNNING.set(false);
                    if (onComplete != null) {
                        onComplete.run();
                    }
                }
            }
        }, "AgyPrivilegeQuietProbe");
        t.setDaemon(true);
        t.start();
    }

    /** Interactive Root (su) request triggered directly by the user. */
    public void requestRootInteractiveAsync(final Runnable onComplete) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (RootShellClient.probeSync(appContext, 15_000L, true)) {
                        privilegeMode = MODE_ROOT;
                        persistPrivilegeMode(MODE_ROOT);
                        applyBackgroundSurvivabilityTweaksSync(MODE_ROOT);
                    }
                } catch (Throwable e) {
                    Log.d(TAG, "Interactive root request failed: " + e.getMessage());
                } finally {
                    if (onComplete != null) {
                        onComplete.run();
                    }
                }
            }
        }, "AgyRootInteractive");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Interactive Shizuku/Sui authorization triggered directly by the user.
     * Falls back to launching the installed Shizuku manager app if not running or denied.
     */
    public void requestShizukuInteractiveAsync(final Runnable onComplete) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String pkg = appContext.getPackageName();
                    android.os.IBinder binder = ShizukuBinderClient.acquireBinder(appContext, pkg, 2500L);
                    if (binder != null && binder.pingBinder()) {
                        boolean granted = ShizukuBinderClient.ensurePermissionInteractive(binder, pkg, 15_000L);
                        if (granted) {
                            if (!MODE_ROOT.equals(privilegeMode)) {
                                privilegeMode = MODE_SHIZUKU;
                                persistPrivilegeMode(MODE_SHIZUKU);
                            }
                            applyBackgroundSurvivabilityTweaksSync(MODE_SHIZUKU);
                        } else {
                            ShizukuBinderClient.openShizukuManagerApp(appContext);
                        }
                    } else {
                        ShizukuBinderClient.openShizukuManagerApp(appContext);
                    }
                } catch (Throwable e) {
                    Log.d(TAG, "Interactive Shizuku request failed: " + e.getMessage());
                } finally {
                    if (onComplete != null) {
                        onComplete.run();
                    }
                }
            }
        }, "AgyShizukuInteractive");
        t.setDaemon(true);
        t.start();
    }

    private String readPersistedPrivilegeMode() {
        try {
            File f = new File(new File(appContext.getFilesDir(), RuntimePaths.RUNTIME_ASSET), ".privilege_mode");
            if (f.isFile() && f.canRead()) {
                byte[] buf = new byte[64];
                try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                    int n = fis.read(buf);
                    if (n > 0) {
                        return new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8).trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /**
     * Runs {@code cmd} with the highest available privilege tier:
     * Root ({@code su}) -> Shizuku/Sui ({@code rish}) -> standard app shell.
     */
    public String exec(String cmd) {
        return executor.exec(cmd);
    }

    /**
     * One-time background privilege bootstrap at app startup:
     *   1. Try acquiring Root ({@code su -c id}).
     *   2. If unavailable or denied, try Shizuku / Sui Binder permission.
     *   3. If neither is available, stay on standard app permissions cleanly.
     *
     * Persists the resolved tier to {@code runtime/.privilege_mode} so CLI tools
     * such as {@code rish} follow the same priority without re-prompting.
     */
    public void bootstrapPrivilegesAsync() {
        if (!BOOTSTRAP_STARTED.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                String resolved = MODE_STANDARD;
                try {
                    // Tier 1: Root (su)
                    if (RootShellClient.probeSync(appContext, 12_000L)) {
                        resolved = MODE_ROOT;
                        Log.i(TAG, "Startup privilege tier: ROOT (su)");
                    } else {
                        // Tier 2: Shizuku / Sui
                        String pkg = appContext.getPackageName();
                        android.os.IBinder binder = ShizukuBinderClient.acquireBinder(appContext, pkg, 2500L);
                        if (binder != null && binder.pingBinder()
                                && ShizukuBinderClient.ensurePermission(binder, pkg, 10_000L)) {
                            resolved = MODE_SHIZUKU;
                            Log.i(TAG, "Startup privilege tier: SHIZUKU/SUI");
                        } else {
                            // Tier 3: Standard unprivileged app permissions
                            resolved = MODE_STANDARD;
                            Log.i(TAG, "Startup privilege tier: STANDARD (unprivileged)");
                        }
                    }
                } catch (Throwable e) {
                    Log.d(TAG, "Privilege bootstrap fallback to standard: " + e.getMessage());
                    resolved = MODE_STANDARD;
                }

                privilegeMode = resolved;
                persistPrivilegeMode(resolved);

                if (MODE_ROOT.equals(resolved) || MODE_SHIZUKU.equals(resolved)) {
                    applyBackgroundSurvivabilityTweaksSync(resolved);
                }
            }
        }, "AgyPrivilegeBootstrap");
        t.setDaemon(true);
        t.start();
    }

    private void persistPrivilegeMode(String mode) {
        try {
            File rtDir = new File(appContext.getFilesDir(), RuntimePaths.RUNTIME_ASSET);
            if (!rtDir.exists()) {
                rtDir.mkdirs();
            }
            AtomicFileWriter.writeText(new File(rtDir, ".privilege_mode"), mode + "\n");
        } catch (Throwable ignored) {
        }
    }

    /**
     * Triggers the startup privilege bootstrap (SU -> Shizuku -> standard) and applies
     * Doze whitelist + Phantom Process Killer tweaks when elevated privileges are granted.
     */
    public void applyBackgroundSurvivabilityTweaksAsync() {
        if (BOOTSTRAP_STARTED.get()) {
            // Already bootstrapped; if elevated, re-apply tweaks asynchronously.
            final String mode = privilegeMode;
            if (!MODE_ROOT.equals(mode) && !MODE_SHIZUKU.equals(mode)) {
                return;
            }
            Thread t = new Thread(() -> applyBackgroundSurvivabilityTweaksSync(mode), "PrivilegeTweaksThread");
            t.setDaemon(true);
            t.start();
            return;
        }
        bootstrapPrivilegesAsync();
    }

    private void applyBackgroundSurvivabilityTweaksSync(String mode) {
        try {
            String pkg = appContext.getPackageName();
            String cmd = "dumpsys deviceidle whitelist +" + pkg + " >/dev/null 2>&1 || true; "
                    + "cmd appops set " + pkg + " RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true; "
                    + "cmd appops set " + pkg + " RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true; "
                    + "device_config set_sync_disabled_for_tests persistent >/dev/null 2>&1 || true; "
                    + "device_config put activity_manager max_phantom_processes 2147483647 >/dev/null 2>&1 || true; "
                    + "settings put global settings_enable_monitor_phantom_procs false >/dev/null 2>&1 || true";
            String res = exec(cmd);
            if (res != null && res.startsWith("error:")) {
                Log.d(TAG, mode + " survivability tweaks skipped (" + res + ")");
            } else {
                Log.i(TAG, "Applied " + mode + " Doze whitelist & Phantom Process Killer bypass for " + pkg);
            }
        } catch (Throwable e) {
            Log.d(TAG, mode + " survivability tweaks error: " + e.getMessage());
        }
    }
}
