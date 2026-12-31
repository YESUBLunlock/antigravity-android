package com.agy.bridge;

import android.system.Os;
import android.system.OsConstants;

import com.agy.core.CoreRuntimeState;
import com.agy.runtime.RuntimeManager;
import com.agy.util.CoreUrl;
import com.agy.util.FileModeUtil;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Engine status and Android-native Marketplace plugin installer exposed to the Web UI. */
public final class EngineBridge {

    public static final String ANDROID_MARKETPLACE = "antigravity-android";
    public static final String ANDROID_NATIVE_MARKER = ".android_native.json";

    private static final String ANDROID_PLUGINS_RAW_BASE =
            "https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/plugins/";

    static final Set<String> KNOWN_ANDROID_NATIVE_PLUGINS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "agy-video-studio",
            "peakcut",
            "agy-device-hub",
            "agy-remotion",
            "craft-anything",
            "cli-anything",
            "artex-audit",
            "artex-recon",
            "artex-defense",
            "unity-android",
            "game-studio",
            "github",
            "chrome-devtools-plugin",
            "android-cli-plugin",
            "science",
            "agy-adb-bridge",
            "agy-office-studio"
    )));

    private static final Set<String> UPSTREAM_COLLIDING_ANDROID_PORTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "github",
            "chrome-devtools-plugin",
            "android-cli-plugin",
            "science"
    )));

    private static final Pattern SAFE_PLUGIN_NAME =
            Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$");

    private static final int MAX_ZIP_ENTRIES = 10_000;
    private static final long MAX_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L;
    private static final int HOOK_TIMEOUT_SEC = 20;
    private static final int MAX_HOOK_LOG_BYTES = 16 * 1024;

    private final RuntimeManager runtime;

    public EngineBridge(RuntimeManager runtime) {
        this.runtime = runtime;
    }

    public boolean isReady() {
        return CoreRuntimeState.serverUrl != null;
    }

    public int getPort() {
        int active = CoreRuntimeState.httpsPort;
        return active > 0 ? active : runtime.getHttpsPort();
    }

    public String getBaseUrl() {
        String url = CoreRuntimeState.serverUrl;
        if (url != null) {
            int q = url.indexOf('?');
            return q >= 0 ? url.substring(0, q) : url;
        }
        return CoreUrl.baseUrl(getPort());
    }

    public String getCsrfToken() {
        String token = CoreRuntimeState.csrfToken;
        return token != null ? token : runtime.getCsrfToken();
    }

    static String validatePluginName(String pluginName) {
        if (pluginName == null) {
            return null;
        }
        String trimmed = pluginName.trim();
        if (trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed) || trimmed.contains("..")) {
            return null;
        }
        if (!SAFE_PLUGIN_NAME.matcher(trimmed).matches()) {
            return null;
        }
        return trimmed;
    }

    private static boolean isSymlink(File file) {
        if (file == null) {
            return false;
        }
        try {
            return OsConstants.S_ISLNK(Os.lstat(file.getAbsolutePath()).st_mode);
        } catch (Throwable t) {
            try {
                File parent = file.getParentFile();
                File canonParent = parent != null ? parent.getCanonicalFile() : null;
                File ref = canonParent != null ? new File(canonParent, file.getName()) : file;
                return !ref.getCanonicalFile().equals(ref.getAbsoluteFile());
            } catch (IOException ignored) {
                return false;
            }
        }
    }

    private static File resolveSafePluginChild(File pluginsDir, String childName) throws IOException {
        if (!pluginsDir.exists() && !pluginsDir.mkdirs() && !pluginsDir.isDirectory()) {
            throw new IOException("Cannot create plugins root directory");
        }
        File canonicalRoot = pluginsDir.getCanonicalFile();
        File candidate = new File(canonicalRoot, childName);
        if (isSymlink(candidate)) {
            throw new SecurityException("Refusing symlink plugin directory");
        }
        File canonicalCandidate = candidate.getCanonicalFile();
        if (!canonicalRoot.equals(canonicalCandidate.getParentFile())
                || canonicalRoot.equals(canonicalCandidate)) {
            throw new SecurityException("Plugin path escapes plugins root");
        }
        return candidate;
    }

    static String resolveAndroidOverrideUrl(String safeName, String archiveUrl) {
        if (KNOWN_ANDROID_NATIVE_PLUGINS.contains(safeName)) {
            if (archiveUrl == null || archiveUrl.trim().isEmpty() || archiveUrl.contains("gstatic.com")) {
                return ANDROID_PLUGINS_RAW_BASE + safeName + "/" + safeName + ".zip";
            }
        }
        if (archiveUrl != null && !archiveUrl.trim().isEmpty()) {
            return archiveUrl.trim();
        }
        return "https://www.gstatic.com/antigravity/plugins/" + safeName + "/" + safeName + ".zip";
    }

    static boolean isAndroidNativeInstall(String safeName, String archiveUrl,
                                          String catalogId, String marketplace,
                                          String version, File stagedDir) {
        if (ANDROID_MARKETPLACE.equals(marketplace)) {
            return true;
        }
        if (catalogId != null && catalogId.startsWith(ANDROID_MARKETPLACE + "/")) {
            return true;
        }
        if (archiveUrl != null && archiveUrl.contains("Yhoanes/antigravity-android-plugins")) {
            return true;
        }
        if (version != null && version.trim().toLowerCase(Locale.US).endsWith("-android")) {
            return true;
        }
        if (stagedDir != null && (new File(stagedDir, ANDROID_NATIVE_MARKER).isFile()
                || new File(stagedDir, "install-plugin.sh").isFile())) {
            return true;
        }
        return KNOWN_ANDROID_NATIVE_PLUGINS.contains(safeName);
    }

    public String installMarketplacePlugin(String pluginName, String archiveUrl,
                                           String catalogId, String marketplace, String version) {
        File stagingDir = null;
        File backupDir = null;
        try {
            String safeName = validatePluginName(pluginName);
            if (safeName == null) {
                return "{\"success\":false,\"message\":\"Invalid plugin name\"}";
            }
            String urlStr = resolveAndroidOverrideUrl(safeName, archiveUrl);
            File configDir = new File(runtime.getGeminiDir(), "config");
            File pluginsDir = new File(configDir, "plugins");
            File targetDir = resolveSafePluginChild(pluginsDir, safeName);

            long stamp = System.currentTimeMillis();
            stagingDir = resolveSafePluginChild(pluginsDir, ".staging-" + safeName + "-" + stamp);
            deleteRecursiveSafe(pluginsDir, stagingDir);
            if (!stagingDir.mkdirs() && !stagingDir.isDirectory()) {
                return "{\"success\":false,\"message\":\"Cannot create staging directory\"}";
            }
            String canonicalStaging = stagingDir.getCanonicalPath();

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            int extractedFiles = 0;
            try {
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("Download failed with HTTP " + code);
                }
                try (InputStream in = conn.getInputStream();
                     ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in))) {
                    ZipEntry entry;
                    byte[] buf = new byte[16384];
                    int entryCount = 0;
                    long totalBytes = 0L;
                    while ((entry = zis.getNextEntry()) != null) {
                        entryCount++;
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            throw new IOException("Plugin archive exceeds entry quota");
                        }
                        File outFile = new File(stagingDir, entry.getName());
                        String canonicalOut = outFile.getCanonicalPath();
                        if (!canonicalOut.startsWith(canonicalStaging + File.separator)
                                && !canonicalOut.equals(canonicalStaging)) {
                            zis.closeEntry();
                            continue;
                        }
                        if (entry.isDirectory()) {
                            outFile.mkdirs();
                        } else {
                            File parent = outFile.getParentFile();
                            if (parent != null && !parent.exists()) {
                                parent.mkdirs();
                            }
                            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                int n;
                                while ((n = zis.read(buf)) > 0) {
                                    totalBytes += n;
                                    if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                        throw new IOException("Plugin archive exceeds size quota");
                                    }
                                    fos.write(buf, 0, n);
                                }
                            }
                            extractedFiles++;
                        }
                        zis.closeEntry();
                    }
                }
            } finally {
                conn.disconnect();
            }

            if (extractedFiles == 0) {
                throw new IOException("Downloaded archive was empty or invalid");
            }

            postProcessPluginDir(stagingDir, true);

            String resolvedVersion = (version != null && !version.trim().isEmpty())
                    ? version.trim() : readPluginJsonVersion(stagingDir);
            if (resolvedVersion.isEmpty()) {
                resolvedVersion = "1.0.0";
            }
            boolean androidNative = isAndroidNativeInstall(
                    safeName, urlStr, catalogId, marketplace, resolvedVersion, stagingDir);
            String effectiveMarketplace = androidNative
                    ? ANDROID_MARKETPLACE
                    : (marketplace != null && !marketplace.trim().isEmpty()
                            ? marketplace.trim() : "antigravity-plugins-official");
            String effectiveId = androidNative
                    ? (ANDROID_MARKETPLACE + "/plugin/" + safeName)
                    : (catalogId != null && !catalogId.trim().isEmpty()
                            ? catalogId.trim() : ("antigravity-plugins-official/plugin/" + safeName));
            if (androidNative) {
                writeAndroidNativeMarker(stagingDir, safeName, effectiveId, resolvedVersion, urlStr);
            }

            if (targetDir.exists()) {
                backupDir = resolveSafePluginChild(pluginsDir, ".backup-" + safeName + "-" + stamp);
                deleteRecursiveSafe(pluginsDir, backupDir);
                if (!targetDir.renameTo(backupDir)) {
                    throw new IOException("Cannot stage previous plugin backup");
                }
            }

            if (!stagingDir.renameTo(targetDir)) {
                if (backupDir != null && backupDir.exists()) {
                    backupDir.renameTo(targetDir);
                }
                throw new IOException("Cannot activate staged plugin directory");
            }
            stagingDir = null;

            if (backupDir != null && backupDir.exists()) {
                deleteRecursiveSafe(pluginsDir, backupDir);
                backupDir = null;
            }

            updateConfigJsonOnInstall(configDir, safeName, effectiveId, effectiveMarketplace, resolvedVersion);
            pruneDanglingBinSymlinks(runtime.getAppDataDir());
            org.json.JSONObject ok = new org.json.JSONObject();
            ok.put("success", true);
            ok.put("installDir", safeName);
            return ok.toString();
        } catch (Exception e) {
            if (stagingDir != null && stagingDir.exists()) {
                try {
                    File pluginsDir = new File(new File(runtime.getGeminiDir(), "config"), "plugins");
                    deleteRecursiveSafe(pluginsDir, stagingDir);
                } catch (Exception ignored) {
                }
            }
            try {
                org.json.JSONObject err = new org.json.JSONObject();
                err.put("success", false);
                err.put("message", e.getMessage() != null ? e.getMessage() : "Install failed");
                return err.toString();
            } catch (Exception ignored) {
                return "{\"success\":false,\"message\":\"Install failed\"}";
            }
        }
    }

    /**
     * Applies Android ARM64/Bionic normalization to an already-extracted plugin directory
     * (used both by installMarketplacePlugin and after official language_server installs).
     */
    public String postProcessInstalledPlugin(String pluginName) {
        try {
            String safeName = validatePluginName(pluginName);
            if (safeName == null) {
                return "{\"success\":false}";
            }
            File configDir = new File(runtime.getGeminiDir(), "config");
            File pluginsDir = new File(configDir, "plugins");
            File targetDir = resolveSafePluginChild(pluginsDir, safeName);
            if (!targetDir.isDirectory()) {
                return "{\"success\":false}";
            }
            postProcessPluginDir(targetDir, false);
            pruneDanglingBinSymlinks(runtime.getAppDataDir());
            return "{\"success\":true}";
        } catch (Exception e) {
            return "{\"success\":false}";
        }
    }

    private void postProcessPluginDir(File targetDir, boolean strictHook) throws IOException {
        if (targetDir == null || !targetDir.isDirectory()) return;
        File filesDir = runtime.appContext().getFilesDir();
        String homePath = filesDir.getAbsolutePath();

        // 1. Strip incompatible desktop Electron sidecars (x86_64/macOS binaries)
        File sidecarsDir = new File(targetDir, "sidecars");
        if (sidecarsDir.exists()) {
            deleteSubtreeNoSymlinks(sidecarsDir);
        }

        // 2. Sanitize mcp_config.json (remove dead desktop sidecar servers, fix hardcoded home path)
        File mcpCfg = new File(targetDir, "mcp_config.json");
        if (mcpCfg.isFile()) {
            try {
                org.json.JSONObject root = readJsonObject(mcpCfg);
                org.json.JSONObject servers = root.optJSONObject("mcpServers");
                if (servers != null) {
                    List<String> toRemove = new ArrayList<>();
                    Iterator<String> keys = servers.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        org.json.JSONObject srv = servers.optJSONObject(k);
                        if (srv == null) continue;
                        String srvStr = srv.toString();
                        if (srvStr.contains("sidecars/")) {
                            toRemove.add(k);
                        }
                    }
                    for (String k : toRemove) {
                        servers.remove(k);
                    }
                    if (servers.length() == 0) {
                        mcpCfg.delete();
                    } else {
                        String updated = root.toString(2)
                                .replace("/data/user/0/com.agy/files", homePath) + "\n";
                        com.agy.util.AtomicFileWriter.writeText(mcpCfg, updated);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // 3. Walk files: strip CRLF on scripts & set 0755 on bin/scripts/install-plugin.sh
        normalizePluginFilesRecursive(targetDir, targetDir, homePath);

        // 4. Execute install-plugin.sh if bundled, draining output and enforcing timeout
        File installSh = new File(targetDir, "install-plugin.sh");
        if (installSh.isFile() && !isSymlink(installSh)) {
            FileModeUtil.setExec(installSh);
            Process p = null;
            try {
                ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", installSh.getAbsolutePath());
                pb.directory(targetDir);
                pb.redirectErrorStream(true);
                Map<String, String> env = pb.environment();
                env.put("HOME", homePath);
                env.put("PREFIX", new File(filesDir, "usr").getAbsolutePath());
                env.put("ANTIGRAVITY_APP_DATA_DIR", runtime.getAppDataDir().getAbsolutePath());
                env.remove("LD_PRELOAD");
                env.remove("LD_LIBRARY_PATH");
                p = pb.start();
                final InputStream procOut = p.getInputStream();
                final ByteArrayOutputStream logCapture = new ByteArrayOutputStream();
                Thread drain = new Thread(() -> {
                    byte[] b = new byte[4096];
                    int r;
                    try {
                        while ((r = procOut.read(b)) != -1) {
                            int room = MAX_HOOK_LOG_BYTES - logCapture.size();
                            if (room > 0) {
                                logCapture.write(b, 0, Math.min(r, room));
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }, "PluginHookDrain");
                drain.setDaemon(true);
                drain.start();

                boolean finished = p.waitFor(HOOK_TIMEOUT_SEC, TimeUnit.SECONDS);
                if (!finished) {
                    p.destroyForcibly();
                    drain.join(500);
                    if (strictHook) {
                        throw new IOException("Plugin install hook timed out");
                    }
                    return;
                }
                drain.join(1000);
                int exit = p.exitValue();
                if (exit != 0 && strictHook) {
                    String tail = new String(logCapture.toByteArray(), StandardCharsets.UTF_8).trim();
                    throw new IOException("Plugin install hook failed (exit " + exit + ")"
                            + (tail.isEmpty() ? "" : ": " + tail));
                }
            } catch (IOException ioe) {
                if (strictHook) {
                    throw ioe;
                }
            } catch (Exception e) {
                if (p != null) {
                    p.destroyForcibly();
                }
                if (strictHook) {
                    throw new IOException("Plugin install hook error: " + e.getMessage(), e);
                }
            }
        }
        repairPluginCliWrappers(runtime.getGeminiDir(), filesDir);
    }

    /**
     * Ensures plugin CLI wrappers for {@code github} and {@code android-cli-plugin}
     * live in {@code $PREFIX/bin} (which survives {@code CoreInstaller.wipe(runtimeDir)})
     * instead of {@code $HOME/runtime/bin}, and removes stale duplicates in {@code runtime/bin} (Issue #48).
     */
    public static int repairPluginCliWrappers(File geminiDir, File filesDir) {
        if (geminiDir == null || filesDir == null) {
            return 0;
        }
        String homePath = filesDir.getAbsolutePath();
        File prefixDir = new File(filesDir, "usr");
        String prefixPath = prefixDir.getAbsolutePath();
        File prefixBin = new File(prefixDir, "bin");
        File runtimeBin = new File(filesDir, "runtime/bin");
        File pluginsDir = new File(new File(geminiDir, "config"), "plugins");
        if (!pluginsDir.isDirectory()) {
            return 0;
        }
        int repaired = 0;

        File ghDir = new File(pluginsDir, "github");
        File ghServer = new File(ghDir, "mcp/bin/github-mcp-server");
        File ghSetup = new File(ghDir, "mcp/bin/github-mcp-setup");
        if (ghServer.isFile() && !isSymlink(ghServer)) {
            String serverWrapper = "#!/system/bin/sh\n"
                    + "export HOME=\"" + homePath + "\"\n"
                    + "export PREFIX=\"" + prefixPath + "\"\n"
                    + "export TMPDIR=\"${TMPDIR:-" + prefixPath + "/tmp}\"\n"
                    + "export LD_LIBRARY_PATH=\"" + prefixPath + "/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}\"\n"
                    + "[ -f \"" + prefixPath + "/lib/libagy-go-dns.so\" ] && export LD_PRELOAD=\"" + prefixPath + "/lib/libagy-go-dns.so${LD_PRELOAD:+:$LD_PRELOAD}\"\n"
                    + "[ -f \"" + prefixPath + "/etc/tls/cert.pem\" ] && export SSL_CERT_FILE=\"" + prefixPath + "/etc/tls/cert.pem\"\n"
                    + "if [ -x \"" + prefixPath + "/bin/env\" ]; then\n"
                    + "    exec \"" + prefixPath + "/bin/env\" \"" + ghServer.getAbsolutePath() + "\" \"$@\"\n"
                    + "fi\n"
                    + "exec \"" + ghServer.getAbsolutePath() + "\" \"$@\"\n";
            if (writeWrapperIfChanged(prefixBin, "github-mcp-server", serverWrapper)) {
                repaired++;
            }
            File stale = new File(runtimeBin, "github-mcp-server");
            if (stale.exists() || isSymlink(stale)) {
                stale.delete();
            }
        }
        if (ghSetup.isFile() && !isSymlink(ghSetup)) {
            String setupWrapper = "#!/system/bin/sh\n"
                    + "export HOME=\"" + homePath + "\"\n"
                    + "export PREFIX=\"" + prefixPath + "\"\n"
                    + "exec \"" + ghSetup.getAbsolutePath() + "\" \"$@\"\n";
            if (writeWrapperIfChanged(prefixBin, "github-mcp-setup", setupWrapper)) {
                repaired++;
            }
            File stale = new File(runtimeBin, "github-mcp-setup");
            if (stale.exists() || isSymlink(stale)) {
                stale.delete();
            }
        }

        File androidCliBin = new File(pluginsDir, "android-cli-plugin/mcp/bin/android");
        if (androidCliBin.isFile() && !isSymlink(androidCliBin)) {
            String androidWrapper = "#!/system/bin/sh\n"
                    + "export HOME=\"" + homePath + "\"\n"
                    + "export PREFIX=\"" + prefixPath + "\"\n"
                    + "exec \"" + androidCliBin.getAbsolutePath() + "\" \"$@\"\n";
            if (writeWrapperIfChanged(prefixBin, "android", androidWrapper)) {
                repaired++;
            }
            File stale = new File(runtimeBin, "android");
            if (stale.exists() || isSymlink(stale)) {
                stale.delete();
            }
        }
        return repaired;
    }

    private static boolean writeWrapperIfChanged(File binDir, String name, String content) {
        try {
            if (!binDir.isDirectory() && !binDir.mkdirs()) {
                return false;
            }
            File target = new File(binDir, name);
            if (target.isFile() && !isSymlink(target)) {
                try (FileInputStream fis = new FileInputStream(target)) {
                    String cur = com.agy.util.IoUtil.readAll(fis, "UTF-8");
                    if (content.equals(cur)) {
                        FileModeUtil.setExec(target);
                        return false;
                    }
                } catch (Exception ignored) {
                }
            }
            com.agy.util.AtomicFileWriter.writeText(target, content);
            FileModeUtil.setExec(target);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Normalizes executable launcher scripts across all already-installed plugins on boot
     * so official Go plugin CLIs (e.g. gdrive context-provider probes spawned directly by
     * glibc language_server without LD_PRELOAD) use /system/bin/sh and libagy-go-dns.so.
     */
    public static void normalizeExistingPlugins(File geminiDir, String homePath) {
        if (geminiDir == null || homePath == null || homePath.isEmpty()) {
            return;
        }
        File pluginsDir = new File(new File(geminiDir, "config"), "plugins");
        if (!pluginsDir.isDirectory()) {
            return;
        }
        File[] children = pluginsDir.listFiles();
        if (children == null) {
            return;
        }
        for (File dir : children) {
            if (dir == null || !dir.isDirectory() || isSymlink(dir) || dir.getName().startsWith(".")) {
                continue;
            }
            try {
                normalizePluginFilesRecursive(dir, dir, homePath);
            } catch (Exception ignored) {
            }
        }
    }

    private static String normalizePluginScriptText(String txt, String homePath, String rel) {
        String clean = txt.replace("\r\n", "\n")
                .replace("/data/user/0/com.agy/files", homePath);
        if (!clean.startsWith("#!") || "/install-plugin.sh".equals(rel)) {
            return clean;
        }
        int nl = clean.indexOf('\n');
        String firstLine = (nl >= 0 ? clean.substring(0, nl) : clean).trim();
        String rest = nl >= 0 ? clean.substring(nl + 1) : "";
        boolean isPosixOrBashShebang = "#!/bin/sh".equals(firstLine)
                || firstLine.startsWith("#!/bin/sh ")
                || "#!/usr/bin/env sh".equals(firstLine)
                || "#!/bin/bash".equals(firstLine)
                || firstLine.startsWith("#!/bin/bash ")
                || "#!/usr/bin/env bash".equals(firstLine);
        if (!isPosixOrBashShebang) {
            return clean;
        }
        String newShebang = "#!/system/bin/sh";
        if (firstLine.startsWith("#!/bin/sh ")) {
            newShebang = "#!/system/bin/sh" + firstLine.substring("#!/bin/sh".length());
        }
        if (rest.contains("# agy-bionic-dns")) {
            return newShebang + "\n" + rest;
        }
        String prologue = "# agy-bionic-dns\n"
                + "if [ -z \"${_AGY_GO_DNS:-}\" ] && [ -f \"${HOME:-" + homePath + "}/usr/lib/libagy-go-dns.so\" ]"
                + " && [ -x \"${HOME:-" + homePath + "}/usr/bin/bash\" ]; then\n"
                + "  _H=\"${HOME:-" + homePath + "}\"\n"
                + "  export _AGY_GO_DNS=1 LD_LIBRARY_PATH=\"$_H/usr/lib\""
                + " LD_PRELOAD=\"$_H/usr/lib/libagy-go-dns.so:$_H/usr/lib/libtermux-exec.so\""
                + " SSL_CERT_FILE=\"$_H/usr/etc/tls/cert.pem\" CURL_CA_BUNDLE=\"$_H/usr/etc/tls/cert.pem\""
                + " PATH=\"$_H/usr/bin:$_H/runtime/bin:${PATH:-/system/bin}\"\n"
                + "  exec \"$_H/usr/bin/bash\" \"$0\" \"$@\"\n"
                + "fi\n";
        return newShebang + "\n" + prologue + rest;
    }

    private static void normalizePluginFilesRecursive(File root, File cur, String homePath) {
        File[] children = cur.listFiles();
        if (children == null) return;
        for (File f : children) {
            if (isSymlink(f)) {
                continue;
            }
            if (f.isDirectory()) {
                normalizePluginFilesRecursive(root, f, homePath);
                continue;
            }
            String rel = f.getAbsolutePath().substring(root.getAbsolutePath().length()).replace('\\', '/');
            String name = f.getName();
            boolean inExecDir = rel.contains("/bin/") || rel.contains("/scripts/") || "/install-plugin.sh".equals(rel);
            boolean isScriptExt = name.endsWith(".sh") || name.endsWith(".py") || name.endsWith(".mjs") || name.endsWith(".cjs");
            if ((inExecDir || isScriptExt) && f.length() > 0 && f.length() < 2 * 1024 * 1024) {
                try (FileInputStream fis = new FileInputStream(f)) {
                    byte[] raw = new byte[(int) f.length()];
                    int off = 0;
                    while (off < raw.length) {
                        int n = fis.read(raw, off, raw.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                    // Skip binary ELF files
                    if (!(raw.length >= 4 && raw[0] == 0x7F && raw[1] == 'E' && raw[2] == 'L' && raw[3] == 'F')) {
                        String txt = new String(raw, 0, off, StandardCharsets.UTF_8);
                        String clean = normalizePluginScriptText(txt, homePath, rel);
                        if (!clean.equals(txt)) {
                            com.agy.util.AtomicFileWriter.writeText(f, clean);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (inExecDir || name.endsWith(".sh")) {
                FileModeUtil.setExec(f);
            }
        }
    }

    public boolean uninstallMarketplacePlugin(String pluginName) {
        try {
            String safeName = validatePluginName(pluginName);
            if (safeName == null) {
                return false;
            }
            File configDir = new File(runtime.getGeminiDir(), "config");
            File pluginsDir = new File(configDir, "plugins");
            File targetDir = resolveSafePluginChild(pluginsDir, safeName);
            deleteRecursiveSafe(pluginsDir, targetDir);
            File filesDir = runtime.appContext().getFilesDir();
            File runtimeBin = new File(filesDir, "runtime/bin");
            File prefixBin = new File(filesDir, "usr/bin");
            if ("craft-anything".equals(safeName)) {
                new File(runtimeBin, "craft-anything-cli").delete();
                new File(runtimeBin, "craft-ghidra-setup").delete();
                new File(prefixBin, "craft-anything-cli").delete();
                new File(prefixBin, "craft-ghidra-setup").delete();
            } else if ("agy-video-studio".equals(safeName)) {
                new File(runtimeBin, "agy-video-setup").delete();
                new File(runtimeBin, "agy-video-mcp").delete();
                new File(prefixBin, "agy-video-setup").delete();
                new File(prefixBin, "agy-video-mcp").delete();
            } else if ("github".equals(safeName)) {
                new File(runtimeBin, "github-mcp-server").delete();
                new File(runtimeBin, "github-mcp-setup").delete();
                new File(prefixBin, "github-mcp-server").delete();
                new File(prefixBin, "github-mcp-setup").delete();
            } else if ("android-cli-plugin".equals(safeName)) {
                new File(runtimeBin, "android").delete();
                new File(prefixBin, "android").delete();
            }
            updateConfigJsonOnUninstall(configDir, safeName);
            pruneDanglingBinSymlinks(runtime.getAppDataDir());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Removes dangling symlinks under {@code appDataDir/bin} left behind when
     * plugins are upgraded or replaced (Issue #42).
     */
    public static int pruneDanglingBinSymlinks(File appDataDir) {
        if (appDataDir == null) {
            return 0;
        }
        File binDir = new File(appDataDir, "bin");
        if (!binDir.isDirectory()) {
            return 0;
        }
        File[] children = binDir.listFiles();
        if (children == null) {
            return 0;
        }
        int removed = 0;
        for (File f : children) {
            if (f != null && isSymlink(f) && !f.exists()) {
                if (f.delete()) {
                    removed++;
                }
            }
        }
        return removed;
    }

    private static void deleteRecursiveSafe(File pluginsDir, File target) throws IOException {
        if (target == null || !target.exists()) return;
        File canonicalRoot = pluginsDir.getCanonicalFile();
        File canonicalTarget = target.getCanonicalFile();
        if (!canonicalRoot.equals(canonicalTarget.getParentFile())
                || canonicalRoot.equals(canonicalTarget)) {
            throw new SecurityException("Refusing recursive delete outside plugins root");
        }
        deleteSubtreeNoSymlinks(target);
    }

    private static void deleteSubtreeNoSymlinks(File f) {
        if (f == null || (!f.exists() && !isSymlink(f))) return;
        if (!isSymlink(f) && f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteSubtreeNoSymlinks(c);
                }
            }
        }
        f.delete();
    }

    /**
     * Migrates already-installed Android-ported plugins to the isolated
     * {@code antigravity-android} marketplace namespace and writes a
     * {@code .android_native.json} marker so {@code language_server}'s startup
     * auto-upgrade check (which compares official versions by exact string
     * equality) never overwrites or downgrades them.
     *
     * Colliding upstream slugs (github, chrome-devtools-plugin,
     * android-cli-plugin, science) are only protected when on-disk evidence
     * confirms the Android port is actually installed, so previously downgraded
     * desktop installs remain eligible for restoration via the Marketplace UI.
     */
    public static int protectAndroidNativePlugins(File geminiDir) {
        if (geminiDir == null) {
            return 0;
        }
        File configDir = new File(geminiDir, "config");
        File pluginsDir = new File(configDir, "plugins");
        if (!pluginsDir.isDirectory()) {
            return 0;
        }
        File cfgFile = new File(configDir, "config.json");
        org.json.JSONObject root = readJsonObjectStrict(cfgFile);
        if (root == null) {
            return 0;
        }
        org.json.JSONObject plugins = root.optJSONObject("plugins");
        File[] children = pluginsDir.listFiles();
        if (children == null) {
            return 0;
        }
        boolean configModified = false;
        int migrated = 0;
        for (File dir : children) {
            if (dir == null || !dir.isDirectory() || isSymlink(dir) || dir.getName().startsWith(".")) {
                continue;
            }
            try {
                String safeName = dir.getName();
                File marker = new File(dir, ANDROID_NATIVE_MARKER);
                org.json.JSONObject markerObj = marker.isFile() ? readJsonObject(marker) : null;
                String markerVer = markerObj != null ? markerObj.optString("version", "").trim() : "";
                File installSh = new File(dir, "install-plugin.sh");
                String pjVer = readPluginJsonVersion(dir);
                org.json.JSONObject cfgEntry = plugins != null ? plugins.optJSONObject(safeName) : null;
                org.json.JSONObject from = cfgEntry != null ? cfgEntry.optJSONObject("installedFrom") : null;
                String cfgId = from != null ? from.optString("id", "").trim() : "";
                String cfgMp = from != null ? from.optString("marketplace", "").trim() : "";
                String cfgVer = from != null ? from.optString("version", "").trim() : "";

                boolean isAndroidPortOnDisk = marker.isFile()
                        || installSh.isFile()
                        || pjVer.toLowerCase(Locale.US).endsWith("-android")
                        || cfgVer.toLowerCase(Locale.US).endsWith("-android")
                        || ANDROID_MARKETPLACE.equals(cfgMp)
                        || cfgId.startsWith(ANDROID_MARKETPLACE + "/")
                        || (KNOWN_ANDROID_NATIVE_PLUGINS.contains(safeName)
                                && !UPSTREAM_COLLIDING_ANDROID_PORTS.contains(safeName));
                if (!isAndroidPortOnDisk) {
                    continue;
                }

                String expectedId = ANDROID_MARKETPLACE + "/plugin/" + safeName;
                String bestVer;
                if (pjVer.toLowerCase(Locale.US).endsWith("-android")) {
                    bestVer = pjVer;
                } else if (cfgVer.toLowerCase(Locale.US).endsWith("-android")) {
                    bestVer = cfgVer;
                } else if (!pjVer.isEmpty()) {
                    bestVer = pjVer;
                } else if (!cfgVer.isEmpty()) {
                    bestVer = cfgVer;
                } else if (!markerVer.isEmpty()) {
                    bestVer = markerVer;
                } else {
                    bestVer = "1.0.0";
                }

                if (cfgEntry == null || from == null
                        || !expectedId.equals(cfgId)
                        || !ANDROID_MARKETPLACE.equals(cfgMp)
                        || cfgVer.isEmpty()) {
                    if (plugins == null) {
                        plugins = new org.json.JSONObject();
                        root.put("plugins", plugins);
                    }
                    if (cfgEntry == null) {
                        cfgEntry = new org.json.JSONObject();
                        cfgEntry.put("enabled", true);
                        plugins.put(safeName, cfgEntry);
                    }
                    org.json.JSONObject newFrom = new org.json.JSONObject();
                    newFrom.put("id", expectedId);
                    newFrom.put("marketplace", ANDROID_MARKETPLACE);
                    newFrom.put("version", bestVer);
                    cfgEntry.put("installedFrom", newFrom);
                    configModified = true;
                    migrated++;
                }

                if (!marker.isFile()) {
                    writeAndroidNativeMarker(dir, safeName, expectedId, bestVer, "");
                }
            } catch (Exception ignored) {
            }
        }
        if (configModified) {
            try {
                if (!configDir.isDirectory()) {
                    configDir.mkdirs();
                }
                com.agy.util.AtomicFileWriter.writeText(cfgFile, root.toString(2) + "\n");
            } catch (Exception ignored) {
                return 0;
            }
        }
        return migrated;
    }

    public String getInstalledPluginsJson() {
        return readInstalledPluginsJson(runtime.getGeminiDir());
    }

    static String readInstalledPluginsJson(File geminiDir) {
        org.json.JSONObject out = new org.json.JSONObject();
        if (geminiDir == null) {
            return out.toString();
        }
        File configDir = new File(geminiDir, "config");
        File pluginsDir = new File(configDir, "plugins");
        if (!pluginsDir.isDirectory()) {
            return out.toString();
        }
        File cfgFile = new File(configDir, "config.json");
        org.json.JSONObject root = readJsonObject(cfgFile);
        org.json.JSONObject plugins = root.optJSONObject("plugins");
        File[] children = pluginsDir.listFiles();
        if (children == null) {
            return out.toString();
        }
        for (File dir : children) {
            if (dir == null || !dir.isDirectory() || isSymlink(dir) || dir.getName().startsWith(".")) {
                continue;
            }
            try {
                String safeName = dir.getName();
                File marker = new File(dir, ANDROID_NATIVE_MARKER);
                org.json.JSONObject markerObj = marker.isFile() ? readJsonObject(marker) : null;
                String markerVer = markerObj != null ? markerObj.optString("version", "").trim() : "";
                String pjVer = readPluginJsonVersion(dir);
                org.json.JSONObject cfgEntry = plugins != null ? plugins.optJSONObject(safeName) : null;
                org.json.JSONObject from = cfgEntry != null ? cfgEntry.optJSONObject("installedFrom") : null;
                String cfgId = from != null ? from.optString("id", "").trim() : "";
                String cfgMp = from != null ? from.optString("marketplace", "").trim() : "";
                String cfgVer = from != null ? from.optString("version", "").trim() : "";
                String ver = !cfgVer.isEmpty() ? cfgVer : (!pjVer.isEmpty() ? pjVer : markerVer);
                boolean androidNative = marker.isFile()
                        || ANDROID_MARKETPLACE.equals(cfgMp)
                        || cfgId.startsWith(ANDROID_MARKETPLACE + "/")
                        || new File(dir, "install-plugin.sh").isFile()
                        || pjVer.toLowerCase(Locale.US).endsWith("-android")
                        || cfgVer.toLowerCase(Locale.US).endsWith("-android")
                        || (KNOWN_ANDROID_NATIVE_PLUGINS.contains(safeName)
                                && !UPSTREAM_COLLIDING_ANDROID_PORTS.contains(safeName));

                org.json.JSONObject item = new org.json.JSONObject();
                item.put("id", cfgId);
                item.put("marketplace", cfgMp);
                item.put("version", ver);
                item.put("androidNative", androidNative);
                out.put(safeName, item);
            } catch (Exception ignored) {
            }
        }
        return out.toString();
    }

    static String readPluginJsonVersion(File pluginDir) {
        if (pluginDir == null || !pluginDir.isDirectory()) {
            return "";
        }
        File pj = new File(pluginDir, "plugin.json");
        if (!pj.isFile() || isSymlink(pj)) {
            return "";
        }
        org.json.JSONObject obj = readJsonObjectStrict(pj);
        if (obj == null) {
            return "";
        }
        return obj.optString("version", "").trim();
    }

    private static void writeAndroidNativeMarker(File pluginDir, String safeName,
                                                 String id, String version, String archiveUrl) {
        try {
            org.json.JSONObject m = new org.json.JSONObject();
            m.put("plugin", safeName);
            m.put("id", id);
            m.put("marketplace", ANDROID_MARKETPLACE);
            m.put("version", version != null ? version : "");
            if (archiveUrl != null && !archiveUrl.isEmpty()) {
                m.put("archiveUrl", archiveUrl);
            }
            com.agy.util.AtomicFileWriter.writeText(
                    new File(pluginDir, ANDROID_NATIVE_MARKER), m.toString(2) + "\n");
        } catch (Exception ignored) {
        }
    }

    private static void updateConfigJsonOnInstall(File configDir, String safeName,
                                                  String id, String marketplace, String version) {
        try {
            File cfgFile = new File(configDir, "config.json");
            org.json.JSONObject root = readJsonObject(cfgFile);
            org.json.JSONObject plugins = root.optJSONObject("plugins");
            if (plugins == null) {
                plugins = new org.json.JSONObject();
                root.put("plugins", plugins);
            }
            org.json.JSONObject pObj = plugins.optJSONObject(safeName);
            if (pObj == null) {
                pObj = new org.json.JSONObject();
                plugins.put(safeName, pObj);
            }
            pObj.put("enabled", true);
            pObj.remove("disabled");
            org.json.JSONObject from = new org.json.JSONObject();
            from.put("id", id);
            from.put("marketplace", marketplace);
            from.put("version", version);
            pObj.put("installedFrom", from);
            com.agy.util.AtomicFileWriter.writeText(cfgFile, root.toString(2) + "\n");
        } catch (Exception ignored) {
        }
    }

    private static void updateConfigJsonOnUninstall(File configDir, String safeName) {
        try {
            File cfgFile = new File(configDir, "config.json");
            if (!cfgFile.isFile()) return;
            org.json.JSONObject root = readJsonObject(cfgFile);
            org.json.JSONObject plugins = root.optJSONObject("plugins");
            if (plugins != null && plugins.has(safeName)) {
                plugins.remove(safeName);
                com.agy.util.AtomicFileWriter.writeText(cfgFile, root.toString(2) + "\n");
            }
        } catch (Exception ignored) {
        }
    }

    private static org.json.JSONObject readJsonObject(File f) {
        org.json.JSONObject strict = readJsonObjectStrict(f);
        return strict != null ? strict : new org.json.JSONObject();
    }

    private static org.json.JSONObject readJsonObjectStrict(File f) {
        if (f == null || !f.isFile() || f.length() == 0) {
            return new org.json.JSONObject();
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            String txt = com.agy.util.IoUtil.readAll(fis, "UTF-8").trim();
            if (txt.isEmpty()) {
                return new org.json.JSONObject();
            }
            return new org.json.JSONObject(txt);
        } catch (Exception ignored) {
            return null;
        }
    }
}
