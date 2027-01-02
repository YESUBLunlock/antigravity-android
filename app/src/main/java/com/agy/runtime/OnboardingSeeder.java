package com.agy.runtime;

import android.content.Context;
import android.util.Log;

import com.agy.oauth.OAuthTokenStore;
import com.agy.util.AtomicFileWriter;
import com.agy.util.FileModeUtil;
import com.agy.util.IoUtil;
import com.agy.util.Sha256;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Materializes a fully-onboarded state before the core starts, so the Welcome
 * wizard is skipped. Idempotent and non-destructive: only writes when the
 * target is absent (or a zero-byte stub). For {@code AGENTS.md}, upgrades an
 * existing file only when its exact SHA-256 matches the last bundled template
 * written by this seeder (or a known unmodified historical template), so
 * user-customized rules are never overwritten.
 */
public final class OnboardingSeeder {

    private static final String TAG = "OnboardingSeeder";
    public static final String SEED_TEMPLATE_UUID = "5b21c18a-32a1-46bf-95f3-19a809c25df0";
    // Exact hashes of unmodified upstream and fork templates.
    static final Set<String> KNOWN_BUNDLED_AGENTS_SHA256 = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "f03a614045db9ad74707bd67266b72ffa141816f8c22bb24c2b86dda113ecc77", // v2.43.10-fix1..fix12 (rev 3)
            "d991b5f4b67ad370ad39b19445a3e4897a2efc32fb8b42d1a2434e6b908e5da5", // v2.41.2-fix8
            "b94a2da92d21aeccc1e8c3872090f2b47ca75266e8713d585d42b3a0ac7e25e6", // upstream v2.43.10
            "273cd8227d5cb935e586c343526203458daaf91e084f19b78652cd310801b49d", // v2.43.9
            "e8409a80e323b9a5593a971180447f8a8e56d1f07e67ffaf4e338efbfdd06c6b", // v2.43.8
            "7f03b77e27875eecaf4b8211fe91da264f312014c3d23eeb7f75bbe275bb24e6", // v2.43.7
            "14c4e8693f9ca1b7980addebcfc4105cc7ad61c53439d9515820f80a72db7290", // v2.43.6
            "c0dec468bd2d2c08fece0910285c986644b023116748fad6839bebaabe660fce", // v2.43.5
            "10592d77c4ffe1fe9090822d7729eb076d063eefe1ae7bfea8ab1279e69c6088", // v2.43.4
            "4d569566f3ebd1904a2cdd96a8653e30ba3dbcc32e1128fd51e5bf0771dcecc8", // v2.43.3
            "931e32439e68d598ea3e32b3194965cc7ff858f11208691e488e691cbe2c343e", // v2.43.2
            "a42eec84c1fc9b41e208a4f716513df0d57fb8191672b0033008328678b81f78", // v2.43.1
            "fd884475f5d63221cb3ac1335cb1a95eb5caeb6b12c989e5c290b162004d6b3c", // v2.43.0
            "3c75f74890771d308f2ed9acdbad6fabf6d552b8e37ef5a9ca921725a9b7b346", // v2.42.2
            "e7aef5402f153d1d0feefdd0bc93d76126604dd25e890b8c417893e5c0792d88", // v2.42.1
            "dae693769c65a5c1cc1ca1530dbbfb32072103e07cebc0c652c3309a51ee313e", // v2.42.0
            "1bc47be834036dc530346d7c8f73e5b02fc621d3b91a68a189555a09d380c40d", // v2.41.1
            "f1f825e6bc03fae508997c5d06667fa4ac88e7f3e93145114defecc1cf0ab423", // v2.40.0
            "a89cf532fbf46df176e04b613329be06bdfccf9eea9990d0caa229af02b30807", // v2.39.0
            "80f03a88883e5722ee32ceec7ee5685f35d353c7d21b4faffbe06bb2f236ae5f", // v2.38.0
            "956dd9bd3285615bed7f691d8f819a6b6d6fb8f8e59b793ac6176e2e8aa0d59d", // v2.37.0
            "34d3d69b7fc47dd0ea041b0f5e4567da22391d43a35c59a9a300bb534ba7bc39", // v2.36.0
            "f6a1d0d4d79523a78bfcd7c9787aa14acee517b5dd45eae08ce56c37e503a4fa", // v2.35.3
            "cb21d181c6e6a2495f6da45dd21cb1ff4c755d5fc87738d10fcc8269d9e28c05", // v2.35.2
            "6e99b7acfa3df619a244f6c5505c8bd9e5a742b6de42535f0f85b3771a5d36b4", // v2.34.1
            "c7aed8523a2f8f039a5ef7e20cdeb54e16f655ffa64b2accb0721a194f880d7a", // v2.34.0
            "57f4056e6badc119522b873c9d333badaa21a02bb0f381a23e01742219ec273b", // v2.33.2
            "ef06571aaa129ab0188e445184d06ecba140ae145cd038b30c3a5c0da5602165", // v2.33.1
            "7b9ed3dcfd65829ad4bc5df3ba6981fe056ea40c925d50597168c230575c9881", // v2.33.0
            "89fe0623d666ff5d5ae3d5cf3537d03cca51662e25ee38e238819d0ad49e56e7"  // v2.32.1
    )));

    private OnboardingSeeder() {
    }

    public static void seed(Context appContext, File appData, File projects) {
        try {
            if (!appData.exists() && !appData.mkdirs()) {
                Log.w(TAG, "cannot create " + appData);
                return;
            }
            File jetskiPb = new File(appData, "jetski_state.pbtxt");
            File agyPb = new File(appData, "antigravity_state.pbtxt");
            seedStateFile(appContext, "jetski_state.pbtxt", jetskiPb);
            seedStateFile(appContext, "antigravity_state.pbtxt", agyPb);
            ensureUniqueDeviceInstallationUuid(appContext, appData, jetskiPb, agyPb);
            new File(appData, "plugins").mkdirs();
            new File(appData, "skills").mkdirs();

            // Seed default agent rules (AGENTS.md) and Android runtime settings into ~/.gemini/config/
            File configDir = projects.getParentFile();
            if (configDir != null && (configDir.isDirectory() || configDir.mkdirs())) {
                seedAgentsGuide(appContext, new File(configDir, "AGENTS.md"));
                new File(configDir, "plugins").mkdirs();
                new File(configDir, "skills").mkdirs();
                new File(configDir, "agents").mkdirs();
                new File(configDir, "sidecars").mkdirs();
                seedAndroidRuntimeAndConfig(appContext, configDir);
            }

            // The project store resolves its projects here; without the
            // pseudo-project file it logs project_store_get_file_missing.
            if (!projects.exists() && !projects.mkdirs()) {
                Log.w(TAG, "cannot create " + projects);
                return;
            }
            File outside = new File(projects, "outside-of-project.json");
            if (!outside.isFile()) {
                AtomicFileWriter.writeText(outside, "{}\n");
            }
            if (!isKernelUserNsSupported()) {
                migrateProjectSandboxSettings(projects);
            }
        } catch (Exception e) {
            Log.w(TAG, "onboarding seed failed (continuing): " + e.getMessage());
        }
    }

    private static void seedAndroidRuntimeAndConfig(Context appContext, File configDir) {
        try {
            File filesDir = appContext.getFilesDir();
            File prefixDir = new File(filesDir, "usr");
            File prefixBin = new File(prefixDir, "bin");
            File runtimeBin = new File(filesDir, RuntimePaths.BIN_DIR);
            File pluginsDir = new File(configDir, "plugins");

            // Strip incompatible desktop Electron sidecars inside any existing plugin dirs
            File[] pluginDirs = pluginsDir.listFiles();
            if (pluginDirs != null) {
                for (File pd : pluginDirs) {
                    if (pd.isDirectory()) {
                        deleteRecursive(new File(pd, "sidecars"));
                    }
                }
            }

            File tmpRun = new File(prefixDir, "tmp/run");
            if (tmpRun.isDirectory() || tmpRun.mkdirs()) {
                try {
                    android.system.Os.chmod(tmpRun.getAbsolutePath(), 0700);
                } catch (Throwable ignored) {
                }
            }
            for (String gdir : new String[]{"tmp/ghidra-temp", "tmp/ghidra-cache", "tmp/ghidra-settings"}) {
                new File(prefixDir, gdir).mkdirs();
            }

            // Clean up any residual $PREFIX/Ghidra directory or leftover cached .deb files
            deleteRecursive(new File(prefixDir, "Ghidra"));
            File pkgCache = new File(prefixDir, "var/lib/pkg/cache");
            File[] cachedDebs = pkgCache.listFiles();
            if (cachedDebs != null) {
                for (File cf : cachedDebs) {
                    if (cf.isFile() && cf.getName().endsWith(".deb")) {
                        cf.delete();
                    }
                }
            }

            // If Ghidra 12.1.4 is already extracted on disk, ensure its analyzeHeadless wrappers in both
            // $PREFIX/bin and $HOME/runtime/bin have JDK_JAVA_OPTIONS and dot-free temp dirs configured.
            File ghidraRoot = new File(prefixDir, "opt/ghidra/ghidra_12.1.4_PUBLIC");
            File ghidraSupportHeadless = new File(ghidraRoot, "support/analyzeHeadless");
            if (ghidraSupportHeadless.isFile()) {
                String headlessScript = "#!/system/bin/sh\n"
                        + "export HOME=\"" + filesDir.getAbsolutePath() + "\"\n"
                        + "export PREFIX=\"" + prefixDir.getAbsolutePath() + "\"\n"
                        + "export JAVA_HOME=\"" + new File(prefixDir, "lib/jvm/java-21-openjdk").getAbsolutePath() + "\"\n"
                        + "export LD_LIBRARY_PATH=\"$PREFIX/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}\"\n"
                        + "export PATH=\"$PREFIX/bin:$HOME/runtime/bin:$JAVA_HOME/bin:/system/bin\"\n"
                        + "export TMPDIR=\"${TMPDIR:-$PREFIX/tmp}\"\n"
                        + "export JDK_JAVA_OPTIONS=\"-Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp\"\n"
                        + "mkdir -p \"$TMPDIR/ghidra-temp\" \"$TMPDIR/ghidra-cache\" \"$TMPDIR/ghidra-settings\"\n"
                        + "exec \"$PREFIX/bin/bash\" \"" + ghidraSupportHeadless.getAbsolutePath() + "\" \"$@\"\n";
                for (File dst : new File[]{new File(prefixBin, "analyzeHeadless"), new File(runtimeBin, "analyzeHeadless")}) {
                    if (dst.getParentFile() != null && (dst.getParentFile().isDirectory() || dst.getParentFile().mkdirs())) {
                        dst.delete();
                        AtomicFileWriter.writeText(dst, headlessScript);
                        FileModeUtil.setExec(dst);
                    }
                }
            }

            // Configure ~/.gemini/config/config.json:
            // 1. Clean up legacy pre-seeded disabled craft-anything (.bundled_version) so Craft Anything + Ghidra
            //    is managed cleanly via the 'Built for Android' Marketplace shelf (enabled=true on install).
            // 2. Seed Android-compatible userSettings (enableTerminalSandbox=false & MCP tool grants).
            File configJson = new File(configDir, "config.json");
            JSONObject root = new JSONObject();
            if (configJson.isFile() && configJson.length() > 0) {
                try (InputStream in = new FileInputStream(configJson)) {
                    String existing = IoUtil.readAll(in, "UTF-8").trim();
                    if (!existing.isEmpty()) {
                        root = new JSONObject(existing);
                    }
                } catch (Exception ignored) {
                    root = new JSONObject();
                }
            }
            boolean modified = false;

            File craftTargetDir = new File(pluginsDir, "craft-anything");
            File legacyBundledMarker = new File(craftTargetDir, ".bundled_version");
            if (legacyBundledMarker.isFile()) {
                JSONObject plugins = root.optJSONObject("plugins");
                JSONObject craftEntry = plugins != null ? plugins.optJSONObject("craft-anything") : null;
                boolean userEnabledOrInstalledFromMp = craftEntry != null
                        && (craftEntry.optBoolean("enabled", false) || craftEntry.has("installedFrom"));
                if (!userEnabledOrInstalledFromMp) {
                    deleteRecursive(craftTargetDir);
                    new File(runtimeBin, "craft-anything-cli").delete();
                    new File(runtimeBin, "craft-ghidra-setup").delete();
                    if (plugins != null && plugins.has("craft-anything")) {
                        plugins.remove("craft-anything");
                        modified = true;
                    }
                    Log.i(TAG, "removed legacy disabled bundled craft-anything stub (now managed via Marketplace)");
                } else {
                    legacyBundledMarker.delete();
                    if (craftEntry != null && !craftEntry.has("installedFrom")) {
                        JSONObject from = new JSONObject();
                        from.put("id", "antigravity-android/plugin/craft-anything");
                        from.put("marketplace", "antigravity-android");
                        from.put("version", "0.4.0-r8");
                        craftEntry.put("installedFrom", from);
                        modified = true;
                    }
                }
            }

            JSONObject userSettings = root.optJSONObject("userSettings");
            if (userSettings == null) {
                userSettings = new JSONObject();
                root.put("userSettings", userSettings);
                modified = true;
            }
            boolean userNsSupported = isKernelUserNsSupported();
            if (!userNsSupported) {
                if (!userSettings.has("enableTerminalSandbox") || userSettings.optBoolean("enableTerminalSandbox", true)) {
                    userSettings.put("enableTerminalSandbox", false);
                    modified = true;
                }
                if (!userSettings.has("sandboxEnabledAtV2Migration") || userSettings.optBoolean("sandboxEnabledAtV2Migration", true)) {
                    userSettings.put("sandboxEnabledAtV2Migration", false);
                    modified = true;
                }
                String autoPolicy = userSettings.optString("autoExecutionPolicy", "");
                if (autoPolicy.isEmpty()
                        || "CASCADE_COMMANDS_AUTO_EXECUTION_UNSPECIFIED".equals(autoPolicy)
                        || "CASCADE_COMMANDS_AUTO_EXECUTION_PROCEED_IN_SANDBOX".equals(autoPolicy)
                        || "CASCADE_COMMANDS_AUTO_EXECUTION_AUTO".equals(autoPolicy)) {
                    userSettings.put("autoExecutionPolicy", "CASCADE_COMMANDS_AUTO_EXECUTION_OFF");
                    modified = true;
                }
                String preset = userSettings.optString("permissionPreset", "");
                if (preset.isEmpty()
                        || "AGENT_PERMISSION_PRESET_UNSPECIFIED".equals(preset)
                        || "AGENT_PERMISSION_PRESET_DEFAULT".equals(preset)
                        || "AGENT_PERMISSION_PRESET_AUTO".equals(preset)
                        || "AGENT_PERMISSION_PRESET_VETTED".equals(preset)) {
                    userSettings.put("permissionPreset", "AGENT_PERMISSION_PRESET_REQUEST_REVIEW");
                    modified = true;
                }
            }
            if (!userSettings.has("nonWorkspaceFileAccessPolicy")) {
                userSettings.put("nonWorkspaceFileAccessPolicy", "AGENT_SETTING_POLICY_ALLOW");
                modified = true;
            }
            if (!userSettings.has("permissionGrantsV2Migrated")) {
                userSettings.put("permissionGrantsV2Migrated", true);
                modified = true;
            }
            JSONObject grants = userSettings.optJSONObject("globalPermissionGrants");
            if (grants == null) {
                grants = new JSONObject();
                JSONArray allow = new JSONArray();
                allow.put("mcp(mcp(*))");
                grants.put("allow", allow);
                userSettings.put("globalPermissionGrants", grants);
                modified = true;
            }

            if (modified) {
                AtomicFileWriter.writeText(configJson, root.toString(2) + "\n");
                Log.i(TAG, "updated " + configJson + " (Android sandbox/MCP settings)");
            }
        } catch (Exception e) {
            Log.w(TAG, "seedAndroidRuntimeAndConfig notice: " + e.getMessage());
        }
    }

    private static void seedStateFile(Context appContext, String assetName, File target)
            throws Exception {
        if (target.isFile() && target.length() > 0) {
            if (assetName.endsWith(".pbtxt")) {
                try (InputStream existingIn = new FileInputStream(target)) {
                    String existing = IoUtil.readAll(existingIn, "UTF-8");
                    if (!existing.contains("user_config_migrated:") || !existing.contains("enable_terminal_sandbox:")) {
                        StringBuilder sb = new StringBuilder(existing);
                        if (!existing.endsWith("\n")) {
                            sb.append("\n");
                        }
                        if (!existing.contains("user_config_migrated:")) {
                            sb.append("user_config_migrated: true\n");
                        }
                        if (!existing.contains("enable_terminal_sandbox:")) {
                            sb.append("# user_settings: { enable_terminal_sandbox: false }\n");
                        }
                        AtomicFileWriter.writeText(target, sb.toString());
                        Log.i(TAG, "updated existing state with Android sandbox migration: " + target);
                    }
                } catch (Exception ignored) {
                }
            }
            Log.i(TAG, "state present; left untouched: " + target);
            return;
        }
        try (InputStream in = appContext.getAssets().open(
                RuntimePaths.SEED_ASSET + "/" + assetName)) {
            String content = IoUtil.readAll(in, "UTF-8");
            AtomicFileWriter.writeText(target, content);
        }
        Log.i(TAG, "seeded onboarding state (was missing): " + target);
    }

    private static final String AGENTS_HASH_FILE = ".agents_seed.sha256";
    private static final String[] LEGACY_BUNDLED_AGENTS_SHA256 = new String[]{
            // v2.41.1 (Yhoanes / fix1-fix4)
            "112c6cc851f61867548e1155534fe299073c8e710345dae2265ccae3422e1e9a",
            // v2.5.0 (werdio325-png)
            "3e6ac7d66c26559f30de8ba1766cc785ebc14599c3bb5904ec18cae5f852ff99",
            // v2.41.1-fix5 (pre-rev marker)
            "c4e600c5e7efb3f6a2966a3062a3128dd8ad5e9b908367698af297528aa19e60"
    };

    private static String sha256Normalized(String text) throws Exception {
        String norm = text == null ? "" : text.replace("\r\n", "\n").trim();
        byte[] bytes = norm.getBytes(StandardCharsets.UTF_8);
        return Sha256.of(bytes);
    }

    private static boolean isKnownLegacyBundledAgents(String sha256) {
        if (sha256 == null) {
            return false;
        }
        for (String legacy : LEGACY_BUNDLED_AGENTS_SHA256) {
            if (legacy.equalsIgnoreCase(sha256)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Seeds or upgrades AGENTS.md using SHA-256 tracking:
     * - Missing/empty -> write bundled template and record hash.
     * - Unmodified bundled template (matches last seeded hash or known legacy hash) -> upgrade automatically.
     * - User-customized -> preserve AGENTS.md and write the new template to AGENTS.md.new for reference.
     */
    private static void seedAgentsGuide(Context appContext, File target) throws Exception {
        String fresh;
        try (InputStream seedIn = appContext.getAssets().open(RuntimePaths.SEED_ASSET + "/AGENTS.md")) {
            fresh = IoUtil.readAll(seedIn, "UTF-8");
        }
        String freshSha = sha256Normalized(fresh);
        File hashFile = new File(target.getParentFile(), AGENTS_HASH_FILE);
        File refFile = new File(target.getParentFile(), "AGENTS.md.new");

        if (!target.isFile() || target.length() == 0) {
            AtomicFileWriter.writeText(target, fresh);
            AtomicFileWriter.writeText(hashFile, freshSha + "\n");
            if (refFile.exists()) {
                refFile.delete();
            }
            Log.i(TAG, "seeded AGENTS.md (was missing): " + target);
            return;
        }

        String existing;
        try (InputStream existingIn = new FileInputStream(target)) {
            existing = IoUtil.readAll(existingIn, "UTF-8");
        }
        String existingSha = sha256Normalized(existing);

        if (existingSha.equals(freshSha)) {
            AtomicFileWriter.writeText(hashFile, freshSha + "\n");
            if (refFile.exists()) {
                refFile.delete();
            }
            Log.i(TAG, "AGENTS.md already up to date: " + target);
            return;
        }

        String lastSeededSha = null;
        if (hashFile.isFile()) {
            try (InputStream hIn = new FileInputStream(hashFile)) {
                lastSeededSha = IoUtil.readAll(hIn, "UTF-8").trim();
            } catch (Exception ignored) {
            }
        }

        boolean unmodifiedBundled = (lastSeededSha != null && existingSha.equalsIgnoreCase(lastSeededSha))
                || isKnownLegacyBundledAgents(existingSha)
                || KNOWN_BUNDLED_AGENTS_SHA256.contains(Sha256.of(target));
        if (unmodifiedBundled) {
            AtomicFileWriter.writeText(target, fresh);
            AtomicFileWriter.writeText(hashFile, freshSha + "\n");
            if (refFile.exists()) {
                refFile.delete();
            }
            Log.i(TAG, "upgraded unmodified bundled AGENTS.md: " + target);
            return;
        }

        AtomicFileWriter.writeText(refFile, fresh);
        Log.i(TAG, "AGENTS.md customized by user; kept untouched and wrote reference to " + refFile);
    }

    /**
     * Ensures every device has a unique cryptographic installation_uuid in
     * antigravity_state.pbtxt / jetski_state.pbtxt (used as the Remote Control
     * Host instanceId). If {@code installation_id} already exists on disk (used by
     * composite_token_storage to encrypt the OAuth token), it is preserved verbatim
     * and reused to replace any leftover {@link #SEED_TEMPLATE_UUID} in *.pbtxt so
     * upgraded installs also receive a unique Host ID without invalidating login.
     */
    private static void ensureUniqueDeviceInstallationUuid(Context appContext,
                                                          File appData,
                                                          File jetskiPb,
                                                          File agyPb) {
        try {
            File installIdFile = new File(appData, "installation_id");
            String existingId = null;
            if (installIdFile.isFile() && installIdFile.length() >= 32 && installIdFile.length() <= 64) {
                try (InputStream in = new FileInputStream(installIdFile)) {
                    existingId = IoUtil.readAll(in, "UTF-8").trim();
                } catch (Exception ignored) {
                }
            }
            boolean hasExistingToken = OAuthTokenStore.hasToken(appContext);
            boolean idMissingOrTemplate = existingId == null || existingId.isEmpty()
                    || SEED_TEMPLATE_UUID.equalsIgnoreCase(existingId);

            String agyTxt = readTextQuietly(agyPb);
            String jetskiTxt = readTextQuietly(jetskiPb);
            boolean pbHasTemplate = (agyTxt != null && agyTxt.contains(SEED_TEMPLATE_UUID))
                    || (jetskiTxt != null && jetskiTxt.contains(SEED_TEMPLATE_UUID));

            if (!idMissingOrTemplate && !pbHasTemplate) {
                return;
            }

            String deviceUuid;
            if (!idMissingOrTemplate) {
                deviceUuid = existingId;
            } else {
                deviceUuid = UUID.randomUUID().toString();
                // Only write installation_id when missing (or template while logged out) so we
                // never clobber an active encrypted OAuth token key.
                if (!installIdFile.isFile() || !hasExistingToken) {
                    AtomicFileWriter.writeText(installIdFile, deviceUuid);
                }
            }

            if (agyTxt != null && agyTxt.contains(SEED_TEMPLATE_UUID)) {
                AtomicFileWriter.writeText(agyPb, agyTxt.replace(SEED_TEMPLATE_UUID, deviceUuid));
            }
            if (jetskiTxt != null && jetskiTxt.contains(SEED_TEMPLATE_UUID)) {
                AtomicFileWriter.writeText(jetskiPb, jetskiTxt.replace(SEED_TEMPLATE_UUID, deviceUuid));
            }
            Log.i(TAG, "synchronized unique per-device installation_uuid");
        } catch (Exception e) {
            Log.w(TAG, "ensureUniqueDeviceInstallationUuid notice: " + e.getMessage());
        }
    }

    private static String readTextQuietly(File file) {
        if (file == null || !file.isFile() || file.length() == 0) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            return IoUtil.readAll(in, "UTF-8");
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isKernelUserNsSupported() {
        try {
            File maxUserNs = new File("/proc/sys/user/max_user_namespaces");
            if (!maxUserNs.isFile()) {
                return false;
            }
            try (InputStream in = new FileInputStream(maxUserNs)) {
                String val = IoUtil.readAll(in, "UTF-8").trim();
                return !val.isEmpty() && !"0".equals(val);
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void migrateProjectSandboxSettings(File projectsDir) {
        File[] files = projectsDir.listFiles();
        if (files == null) {
            return;
        }
        for (File pf : files) {
            if (!pf.isFile() || !pf.getName().endsWith(".json") || "outside-of-project.json".equals(pf.getName())) {
                continue;
            }
            try {
                String raw;
                try (InputStream in = new FileInputStream(pf)) {
                    raw = IoUtil.readAll(in, "UTF-8").trim();
                }
                if (raw.isEmpty()) {
                    continue;
                }
                JSONObject proj = new JSONObject(raw);
                JSONObject settings = proj.optJSONObject("settings");
                if (settings == null) {
                    continue;
                }
                boolean changed = false;
                if (settings.optBoolean("sandboxMode", false)) {
                    settings.put("sandboxMode", false);
                    changed = true;
                }
                String autoPolicy = settings.optString("autoExecutionPolicy", "");
                if ("CASCADE_COMMANDS_AUTO_EXECUTION_PROCEED_IN_SANDBOX".equals(autoPolicy)
                        || "CASCADE_COMMANDS_AUTO_EXECUTION_AUTO".equals(autoPolicy)) {
                    settings.put("autoExecutionPolicy", "CASCADE_COMMANDS_AUTO_EXECUTION_OFF");
                    changed = true;
                }
                String preset = settings.optString("permissionPreset", "");
                if ("AGENT_PERMISSION_PRESET_DEFAULT".equals(preset)
                        || "AGENT_PERMISSION_PRESET_AUTO".equals(preset)
                        || "AGENT_PERMISSION_PRESET_VETTED".equals(preset)) {
                    settings.put("permissionPreset", "AGENT_PERMISSION_PRESET_REQUEST_REVIEW");
                    changed = true;
                }
                if (changed) {
                    AtomicFileWriter.writeText(pf, proj.toString(2) + "\n");
                    Log.i(TAG, "migrated project sandbox settings for Android kernel: " + pf.getName());
                }
            } catch (Exception ignored) {
            }
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteRecursive(c);
            }
        }
        f.delete();
    }
}
