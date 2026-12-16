package com.agy.ui.permissions;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import com.agy.shell.RootShellClient;
import com.agy.shell.ShizukuBinderClient;
import com.agy.shell.ShizukuBridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Single source of truth for checking, requesting, and persisting Antigravity's
 * Android runtime, special system, and elevated shell (Root / Shizuku) permissions.
 *
 * Also gates the one-time Permissions Setup screen shown on fresh install and
 * after upgrading to this release ({@link #CURRENT_SETUP_VERSION}).
 */
public final class AppPermissionManager {

    private static final String TAG = "AppPermissionManager";

    public static final String PERM_STORAGE = "storage";
    public static final String PERM_NOTIFICATIONS = "notifications";
    public static final String PERM_BATTERY = "battery";
    public static final String PERM_INSTALL_PACKAGES = "install_packages";
    public static final String PERM_MICROPHONE = "microphone";
    public static final String PERM_CAMERA = "camera";
    public static final String PERM_ROOT = "root";
    public static final String PERM_SHIZUKU = "shizuku";

    public static final String GROUP_CORE = "core";
    public static final String GROUP_MEDIA = "media";
    public static final String GROUP_ELEVATED = "elevated";

    public static final int REQ_RUNTIME_SINGLE = 1041;
    public static final int REQ_RUNTIME_BATCH = 1042;

    private static final String PREFS_NAME = "agy_permission_setup_prefs";
    private static final String KEY_COMPLETED_VERSION = "completed_setup_version";
    private static final String KEY_ASKED_PREFIX = "asked_runtime_";

    /**
     * Bump this version whenever a future release introduces a major permission
     * review that all upgrading users should see once on startup.
     */
    public static final int CURRENT_SETUP_VERSION = 1;

    public static final String[] ALL_PERMISSIONS = new String[]{
            PERM_STORAGE,
            PERM_NOTIFICATIONS,
            PERM_BATTERY,
            PERM_INSTALL_PACKAGES,
            PERM_MICROPHONE,
            PERM_CAMERA,
            PERM_ROOT,
            PERM_SHIZUKU
    };

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile boolean rootBusy = false;
    private static volatile boolean shizukuBusy = false;

    private static final Object QUEUE_LOCK = new Object();
    private static final ArrayDeque<String> grantAllQueue = new ArrayDeque<>();
    private static volatile boolean grantAllActive = false;
    private static volatile boolean waitingForActivityReturn = false;
    private static volatile boolean waitingForAsyncStep = false;

    private AppPermissionManager() {
    }

    public static boolean shouldShowStartupPage(Context context) {
        if (context == null) {
            return false;
        }
        try {
            SharedPreferences sp = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return sp.getInt(KEY_COMPLETED_VERSION, 0) < CURRENT_SETUP_VERSION;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void markStartupPageCompleted(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_COMPLETED_VERSION, CURRENT_SETUP_VERSION)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static boolean isRootBusy() {
        return rootBusy;
    }

    public static boolean isShizukuBusy() {
        return shizukuBusy;
    }

    public static boolean isGrantAllActive() {
        return grantAllActive;
    }

    public static void cancelGrantAllFlow() {
        synchronized (QUEUE_LOCK) {
            grantAllQueue.clear();
            grantAllActive = false;
            waitingForActivityReturn = false;
            waitingForAsyncStep = false;
        }
    }

    public static String getGroup(String id) {
        if (PERM_MICROPHONE.equals(id) || PERM_CAMERA.equals(id)) {
            return GROUP_MEDIA;
        }
        if (PERM_ROOT.equals(id) || PERM_SHIZUKU.equals(id)) {
            return GROUP_ELEVATED;
        }
        return GROUP_CORE;
    }

    public static boolean isOptional(String id) {
        return PERM_ROOT.equals(id) || PERM_SHIZUKU.equals(id);
    }

    public static boolean isBusy(String id) {
        if (PERM_ROOT.equals(id)) {
            return rootBusy;
        }
        if (PERM_SHIZUKU.equals(id)) {
            return shizukuBusy;
        }
        return false;
    }

    public static boolean isGranted(Context context, ShizukuBridge shizuku, String id) {
        if (context == null || id == null) {
            return false;
        }
        Context appCtx = context.getApplicationContext();
        try {
            if (PERM_STORAGE.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    return Environment.isExternalStorageManager();
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return appCtx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                            == PackageManager.PERMISSION_GRANTED
                            && appCtx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            == PackageManager.PERMISSION_GRANTED;
                }
                return true;
            }
            if (PERM_NOTIFICATIONS.equals(id)) {
                boolean enabled = areNotificationsEnabled(appCtx);
                if (Build.VERSION.SDK_INT >= 33) {
                    return enabled && appCtx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                            == PackageManager.PERMISSION_GRANTED;
                }
                return enabled;
            }
            if (PERM_BATTERY.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
                    return pm != null && pm.isIgnoringBatteryOptimizations(appCtx.getPackageName());
                }
                return true;
            }
            if (PERM_INSTALL_PACKAGES.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    return appCtx.getPackageManager().canRequestPackageInstalls();
                }
                return true;
            }
            if (PERM_MICROPHONE.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return appCtx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED;
                }
                return true;
            }
            if (PERM_CAMERA.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return appCtx.checkSelfPermission(Manifest.permission.CAMERA)
                            == PackageManager.PERMISSION_GRANTED;
                }
                return true;
            }
            if (PERM_ROOT.equals(id)) {
                return RootShellClient.isRootAvailable();
            }
            if (PERM_SHIZUKU.equals(id)) {
                return shizuku != null
                        ? shizuku.isShizukuPermissionGranted()
                        : ShizukuBinderClient.isPermissionGrantedNow(appCtx);
            }
        } catch (Throwable t) {
            Log.w(TAG, "isGranted(" + id + ") failed: " + t.getMessage());
        }
        return false;
    }

    private static boolean areNotificationsEnabled(Context context) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm == null || nm.areNotificationsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static int countGranted(Context context, ShizukuBridge shizuku, boolean includeOptional) {
        int count = 0;
        for (String id : ALL_PERMISSIONS) {
            if (!includeOptional && isOptional(id)) {
                continue;
            }
            if (isGranted(context, shizuku, id)) {
                count++;
            }
        }
        return count;
    }

    public static int countTotal(boolean includeOptional) {
        int total = 0;
        for (String id : ALL_PERMISSIONS) {
            if (!includeOptional && isOptional(id)) {
                continue;
            }
            total++;
        }
        return total;
    }

    public static String resolveEffectivePrivilegeMode(Context context, ShizukuBridge shizuku) {
        if (isGranted(context, shizuku, PERM_ROOT)) {
            return ShizukuBridge.MODE_ROOT;
        }
        if (isGranted(context, shizuku, PERM_SHIZUKU)) {
            return ShizukuBridge.MODE_SHIZUKU;
        }
        String mode = ShizukuBridge.getPrivilegeMode();
        if (ShizukuBridge.MODE_ROOT.equals(mode) || ShizukuBridge.MODE_SHIZUKU.equals(mode)) {
            return mode;
        }
        return ShizukuBridge.MODE_STANDARD;
    }

    public static String getStatusJson(Context context, ShizukuBridge shizuku) {
        try {
            JSONObject root = new JSONObject();
            JSONArray items = new JSONArray();
            int grantedTotal = 0;
            int standardGranted = 0;
            int standardTotal = 0;

            boolean rootDetected = RootShellClient.isRootAvailable() || RootShellClient.hasSuBinary();
            boolean shizukuRunning = shizuku != null
                    ? shizuku.isShizukuBinderRunning()
                    : ShizukuBinderClient.hasActiveBinderOrSui(context);

            for (String id : ALL_PERMISSIONS) {
                boolean granted = isGranted(context, shizuku, id);
                boolean opt = isOptional(id);
                if (granted) {
                    grantedTotal++;
                }
                if (!opt) {
                    standardTotal++;
                    if (granted) {
                        standardGranted++;
                    }
                }
                JSONObject item = new JSONObject();
                item.put("id", id);
                item.put("group", getGroup(id));
                item.put("granted", granted);
                item.put("optional", opt);
                item.put("busy", isBusy(id));
                if (PERM_ROOT.equals(id)) {
                    item.put("detected", rootDetected);
                } else if (PERM_SHIZUKU.equals(id)) {
                    item.put("detected", shizukuRunning);
                    item.put("isSui", ShizukuBinderClient.isSui());
                } else {
                    item.put("detected", true);
                }
                items.put(item);
            }

            root.put("grantedCount", grantedTotal);
            root.put("totalCount", ALL_PERMISSIONS.length);
            root.put("standardGrantedCount", standardGranted);
            root.put("standardTotalCount", standardTotal);
            root.put("privilegeMode", resolveEffectivePrivilegeMode(context, shizuku));
            root.put("grantAllActive", grantAllActive);
            root.put("items", items);
            return root.toString();
        } catch (Throwable t) {
            return "{\"grantedCount\":0,\"totalCount\":8,\"standardGrantedCount\":0,\"standardTotalCount\":6,\"privilegeMode\":\"standard\",\"items\":[]}";
        }
    }

    /**
     * Requests a single permission by ID. Cancels any in-flight Grant-All queue
     * so manual taps always respond immediately and predictably.
     */
    public static void requestPermission(Activity activity, ShizukuBridge shizuku,
                                         String id, Runnable onChanged) {
        if (activity == null || id == null) {
            return;
        }
        cancelGrantAllFlow();
        requestPermissionInternal(activity, shizuku, id, onChanged, false);
    }

    /**
     * Starts a guided, non-looping flow to grant all remaining available permissions:
     *   1. Single batched Android runtime permissions prompt (Notifications, Mic, Camera, legacy Storage)
     *   2. One-by-one special permissions (Battery exemption -> All Files Access -> Install Unknown Apps)
     *   3. Optional elevated shell tier ONLY if already present on the device (su binary or active Shizuku)
     */
    public static void startGrantAllFlow(Activity activity, ShizukuBridge shizuku, Runnable onChanged) {
        if (activity == null) {
            return;
        }
        cancelGrantAllFlow();

        List<String> runtimeBatch = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && !isGranted(activity, shizuku, PERM_NOTIFICATIONS)
                && canRequestRuntimeInApp(activity, "android.permission.POST_NOTIFICATIONS")) {
            runtimeBatch.add("android.permission.POST_NOTIFICATIONS");
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!isGranted(activity, shizuku, PERM_MICROPHONE)
                    && canRequestRuntimeInApp(activity, Manifest.permission.RECORD_AUDIO)) {
                runtimeBatch.add(Manifest.permission.RECORD_AUDIO);
            }
            if (!isGranted(activity, shizuku, PERM_CAMERA)
                    && canRequestRuntimeInApp(activity, Manifest.permission.CAMERA)) {
                runtimeBatch.add(Manifest.permission.CAMERA);
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                    && !isGranted(activity, shizuku, PERM_STORAGE)
                    && canRequestRuntimeInApp(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                runtimeBatch.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                runtimeBatch.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }

        synchronized (QUEUE_LOCK) {
            if (!isGranted(activity, shizuku, PERM_BATTERY)) {
                grantAllQueue.addLast(PERM_BATTERY);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    && !isGranted(activity, shizuku, PERM_STORAGE)) {
                grantAllQueue.addLast(PERM_STORAGE);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !isGranted(activity, shizuku, PERM_INSTALL_PACKAGES)) {
                grantAllQueue.addLast(PERM_INSTALL_PACKAGES);
            }
            if (!isGranted(activity, shizuku, PERM_NOTIFICATIONS)
                    && !runtimeBatch.contains("android.permission.POST_NOTIFICATIONS")) {
                grantAllQueue.addLast(PERM_NOTIFICATIONS);
            }
            if (!isGranted(activity, shizuku, PERM_ROOT) && !isGranted(activity, shizuku, PERM_SHIZUKU)) {
                if (RootShellClient.hasSuBinary()) {
                    grantAllQueue.addLast(PERM_ROOT);
                } else if (shizuku != null && shizuku.isShizukuBinderRunning()) {
                    grantAllQueue.addLast(PERM_SHIZUKU);
                }
            }
            grantAllActive = !runtimeBatch.isEmpty() || !grantAllQueue.isEmpty();
            waitingForActivityReturn = false;
            waitingForAsyncStep = false;
        }

        if (!runtimeBatch.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            for (String p : runtimeBatch) {
                markRuntimeAsked(activity, p);
            }
            try {
                activity.requestPermissions(runtimeBatch.toArray(new String[0]), REQ_RUNTIME_BATCH);
                notifyChanged(onChanged);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "Batch runtime permission request failed: " + t.getMessage());
            }
        }

        advanceGrantAllQueue(activity, shizuku, onChanged);
    }

    /** Called by MainActivity.onRequestPermissionsResult for our request codes. */
    public static boolean handlePermissionsResult(Activity activity, ShizukuBridge shizuku,
                                                  int requestCode, Runnable onChanged) {
        if (requestCode != REQ_RUNTIME_SINGLE && requestCode != REQ_RUNTIME_BATCH) {
            return false;
        }
        notifyChanged(onChanged);
        if (requestCode == REQ_RUNTIME_BATCH && grantAllActive) {
            MAIN.postDelayed(() -> advanceGrantAllQueue(activity, shizuku, onChanged), 260L);
        }
        return true;
    }

    /** Called by MainActivity.onResume when returning from external System Settings screens. */
    public static void onHostActivityResumed(Activity activity, ShizukuBridge shizuku, Runnable onChanged) {
        boolean shouldAdvance;
        synchronized (QUEUE_LOCK) {
            shouldAdvance = grantAllActive && waitingForActivityReturn && !waitingForAsyncStep;
            if (shouldAdvance) {
                waitingForActivityReturn = false;
            }
        }
        notifyChanged(onChanged);
        if (shouldAdvance && activity != null) {
            MAIN.postDelayed(() -> advanceGrantAllQueue(activity, shizuku, onChanged), 300L);
        }
    }

    private static void advanceGrantAllQueue(Activity activity, ShizukuBridge shizuku, Runnable onChanged) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            cancelGrantAllFlow();
            return;
        }
        while (true) {
            String nextId;
            synchronized (QUEUE_LOCK) {
                if (!grantAllActive) {
                    return;
                }
                nextId = grantAllQueue.pollFirst();
                if (nextId == null) {
                    grantAllActive = false;
                    waitingForActivityReturn = false;
                    waitingForAsyncStep = false;
                    break;
                }
            }
            if (isGranted(activity, shizuku, nextId)) {
                continue;
            }
            boolean launched = requestPermissionInternal(activity, shizuku, nextId, onChanged, true);
            if (launched) {
                return;
            }
        }
        notifyChanged(onChanged);
    }

    /**
     * Returns true if an external settings screen, dialog, or async request was started.
     */
    private static boolean requestPermissionInternal(Activity activity, ShizukuBridge shizuku,
                                                     String id, Runnable onChanged,
                                                     boolean fromGrantAll) {
        String pkg = activity.getPackageName();
        try {
            if (PERM_STORAGE.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    markWaitingIfQueue(fromGrantAll);
                    try {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        intent.setData(Uri.parse("package:" + pkg));
                        activity.startActivity(intent);
                        return true;
                    } catch (Throwable e) {
                        Intent fallback = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                        activity.startActivity(fallback);
                        return true;
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return requestRuntimeOrSettings(activity,
                            new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE},
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            fromGrantAll, false);
                }
                return false;
            }

            if (PERM_NOTIFICATIONS.equals(id)) {
                if (Build.VERSION.SDK_INT >= 33
                        && canRequestRuntimeInApp(activity, "android.permission.POST_NOTIFICATIONS")) {
                    markRuntimeAsked(activity, "android.permission.POST_NOTIFICATIONS");
                    activity.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},
                            fromGrantAll ? REQ_RUNTIME_BATCH : REQ_RUNTIME_SINGLE);
                    return true;
                }
                markWaitingIfQueue(fromGrantAll);
                openNotificationSettings(activity);
                return true;
            }

            if (PERM_BATTERY.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    markWaitingIfQueue(fromGrantAll);
                    try {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                        intent.setData(Uri.parse("package:" + pkg));
                        activity.startActivity(intent);
                        return true;
                    } catch (Throwable e) {
                        Intent fallback = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                        activity.startActivity(fallback);
                        return true;
                    }
                }
                return false;
            }

            if (PERM_INSTALL_PACKAGES.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    markWaitingIfQueue(fromGrantAll);
                    try {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                        intent.setData(Uri.parse("package:" + pkg));
                        activity.startActivity(intent);
                        return true;
                    } catch (Throwable e) {
                        openAppDetailsSettings(activity);
                        return true;
                    }
                }
                return false;
            }

            if (PERM_MICROPHONE.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return requestRuntimeOrSettings(activity,
                            new String[]{Manifest.permission.RECORD_AUDIO},
                            Manifest.permission.RECORD_AUDIO,
                            fromGrantAll, false);
                }
                return false;
            }

            if (PERM_CAMERA.equals(id)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    return requestRuntimeOrSettings(activity,
                            new String[]{Manifest.permission.CAMERA},
                            Manifest.permission.CAMERA,
                            fromGrantAll, false);
                }
                return false;
            }

            if (PERM_ROOT.equals(id)) {
                if (rootBusy || shizuku == null) {
                    return false;
                }
                rootBusy = true;
                if (fromGrantAll) {
                    synchronized (QUEUE_LOCK) {
                        waitingForAsyncStep = true;
                    }
                }
                notifyChanged(onChanged);
                shizuku.requestRootInteractiveAsync(() -> {
                    rootBusy = false;
                    boolean continueQueue;
                    synchronized (QUEUE_LOCK) {
                        continueQueue = fromGrantAll && grantAllActive;
                        waitingForAsyncStep = false;
                    }
                    notifyChanged(onChanged);
                    if (continueQueue) {
                        MAIN.postDelayed(() -> advanceGrantAllQueue(activity, shizuku, onChanged), 220L);
                    }
                });
                return true;
            }

            if (PERM_SHIZUKU.equals(id)) {
                if (shizukuBusy || shizuku == null) {
                    return false;
                }
                shizukuBusy = true;
                if (fromGrantAll) {
                    synchronized (QUEUE_LOCK) {
                        waitingForAsyncStep = true;
                    }
                }
                notifyChanged(onChanged);
                shizuku.requestShizukuInteractiveAsync(() -> {
                    shizukuBusy = false;
                    boolean continueQueue;
                    synchronized (QUEUE_LOCK) {
                        continueQueue = fromGrantAll && grantAllActive;
                        waitingForAsyncStep = false;
                    }
                    notifyChanged(onChanged);
                    if (continueQueue) {
                        MAIN.postDelayed(() -> advanceGrantAllQueue(activity, shizuku, onChanged), 220L);
                    }
                });
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "requestPermission(" + id + ") failed: " + t.getMessage());
            if (fromGrantAll) {
                synchronized (QUEUE_LOCK) {
                    waitingForActivityReturn = false;
                    waitingForAsyncStep = false;
                }
            }
        }
        return false;
    }

    private static void markWaitingIfQueue(boolean fromGrantAll) {
        if (fromGrantAll) {
            synchronized (QUEUE_LOCK) {
                waitingForActivityReturn = true;
            }
        }
    }

    private static boolean requestRuntimeOrSettings(Activity activity, String[] perms,
                                                    String primaryPerm, boolean fromGrantAll,
                                                    boolean isNotification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && canRequestRuntimeInApp(activity, primaryPerm)) {
            for (String p : perms) {
                markRuntimeAsked(activity, p);
            }
            activity.requestPermissions(perms, fromGrantAll ? REQ_RUNTIME_BATCH : REQ_RUNTIME_SINGLE);
            return true;
        }
        markWaitingIfQueue(fromGrantAll);
        if (isNotification) {
            openNotificationSettings(activity);
        } else {
            openAppDetailsSettings(activity);
        }
        return true;
    }

    private static boolean canRequestRuntimeInApp(Activity activity, String permission) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || activity == null) {
            return false;
        }
        if (!wasRuntimeAsked(activity, permission)) {
            return true;
        }
        try {
            return activity.shouldShowRequestPermissionRationale(permission);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static boolean wasRuntimeAsked(Context context, String permission) {
        try {
            return context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_ASKED_PREFIX + permission, false);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void markRuntimeAsked(Context context, String permission) {
        try {
            context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_ASKED_PREFIX + permission, true)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void openAppDetailsSettings(Context context) {
        if (context == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + context.getPackageName()));
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    public static void openNotificationSettings(Context context) {
        if (context == null) {
            return;
        }
        try {
            Intent intent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
            } else {
                intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + context.getPackageName()));
            }
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Throwable e) {
            openAppDetailsSettings(context);
        }
    }

    private static void notifyChanged(Runnable onChanged) {
        if (onChanged == null) {
            return;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onChanged.run();
        } else {
            MAIN.post(onChanged);
        }
    }
}
