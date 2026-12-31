package com.agy.util;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Recursively copies an asset tree onto the filesystem.
 *
 * <p>Prefers direct {@link ZipFile} streaming from the installed APK
 * ({@link ApplicationInfo#sourceDir}) over {@link AssetManager} when a
 * {@link Context} is available: {@code libandroidfw}'s native
 * {@code AssetManager} enforces a 100 MiB compressed asset limit
 * ({@code UNCOMPRESS_DATA_MAX}) on several Android 10/11 ROMs and throws an
 * empty-message {@code IOException("")} from {@code NativeAssetRead} when
 * streaming large binaries such as {@code liblanguage_server.so}.
 */
public final class AssetUnpacker {

    private static final String TAG = "AssetUnpacker";
    private static final int STREAM_BUFFER_BYTES = 256 * 1024;

    private AssetUnpacker() {
    }

    /**
     * Unpacks {@code assets/<assetDir>/...} directly from the installed APK ZIP
     * container(s) into {@code destDir}, falling back to {@link AssetManager}
     * only if no APK path is accessible.
     */
    public static void unpackTree(Context context, String assetDir, File destDir)
            throws IOException {
        unpackTreeInternal(context, assetDir, destDir, null);
    }

    /**
     * Same as {@link #unpackTree(Context, String, File)}, while computing each
     * extracted file's lowercase SHA-256 digest on the fly so callers can verify
     * manifests without re-reading large binaries back from flash storage.
     */
    public static java.util.Map<String, String> unpackTreeWithHashes(
            Context context, String assetDir, File destDir) throws IOException {
        java.util.Map<String, String> hashes = new java.util.HashMap<>();
        unpackTreeInternal(context, assetDir, destDir, hashes);
        return hashes;
    }

    private static void unpackTreeInternal(Context context, String assetDir, File destDir,
                                           java.util.Map<String, String> hashesOut)
            throws IOException {
        if (context == null) {
            throw new IOException("null context unpacking " + assetDir);
        }
        String cleanDir = trimSlashes(assetDir);
        String zipPrefix = "assets/" + cleanDir + "/";
        List<String> apkPaths = collectApkPaths(context);

        if (!destDir.exists() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("cannot create directory " + destDir
                    + " (" + formatFreeSpace(destDir) + ")");
        }

        IOException firstZipError = null;
        int extractedFiles = 0;

        for (String apkPath : apkPaths) {
            File apkFile = new File(apkPath);
            if (!apkFile.isFile()) {
                continue;
            }
            try {
                extractedFiles += unpackFromApkZip(apkFile, zipPrefix, destDir, hashesOut);
            } catch (IOException e) {
                if (firstZipError == null) {
                    firstZipError = e;
                }
                Log.w(TAG, "ZipFile unpack from " + apkPath + " failed: " + describeThrowable(e));
            }
        }

        if (extractedFiles > 0 && firstZipError == null) {
            Log.i(TAG, "unpacked " + extractedFiles + " files from APK zip for assets/" + cleanDir);
            return;
        }
        if (firstZipError != null) {
            throw firstZipError;
        }

        Log.w(TAG, "no entries found via APK ZipFile for " + zipPrefix
                + "; falling back to AssetManager");
        if (hashesOut != null) {
            hashesOut.clear();
        }
        unpackTreeInternal(context.getAssets(), cleanDir, destDir, cleanDir + "/", hashesOut);
    }

    private static int unpackFromApkZip(File apkFile, String zipPrefix, File destDir,
                                        java.util.Map<String, String> hashesOut)
            throws IOException {
        String canonicalDestRoot = destDir.getCanonicalPath() + File.separator;
        int count = 0;
        byte[] buffer = new byte[STREAM_BUFFER_BYTES];
        java.security.MessageDigest digest = hashesOut != null ? newSha256() : null;

        try (ZipFile zipFile = new ZipFile(apkFile)) {
            List<ZipEntry> matching = new ArrayList<>();
            long totalExpectedBytes = 0L;
            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name == null || !name.startsWith(zipPrefix) || entry.isDirectory()) {
                    continue;
                }
                String relPath = name.substring(zipPrefix.length());
                if (relPath.isEmpty()) {
                    continue;
                }
                matching.add(entry);
                long entrySize = entry.getSize();
                if (entrySize > 0L) {
                    totalExpectedBytes += entrySize;
                }
            }

            if (matching.isEmpty()) {
                return 0;
            }

            long usableBytes = destDir.getUsableSpace();
            if (usableBytes > 0L && totalExpectedBytes > 0L && usableBytes < totalExpectedBytes) {
                long freeMb = usableBytes / (1024L * 1024L);
                long reqMb = (totalExpectedBytes / (1024L * 1024L)) + 1L;
                throw new IOException("insufficient storage space: "
                        + freeMb + " MB free, " + reqMb + " MB required");
            }

            for (ZipEntry entry : matching) {
                String entryName = entry.getName();
                String relPath = entryName.substring(zipPrefix.length());
                File target = new File(destDir, relPath);
                String canonicalTarget = target.getCanonicalPath();
                if (!canonicalTarget.startsWith(canonicalDestRoot)) {
                    throw new IOException("blocked zip traversal entry: " + entryName);
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
                    throw new IOException("cannot create parent directory " + parent);
                }
                if (digest != null) {
                    digest.reset();
                }
                long expectedSize = entry.getSize();
                long written = 0L;
                try (InputStream in = zipFile.getInputStream(entry);
                     OutputStream out = new FileOutputStream(target)) {
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                        if (digest != null) {
                            digest.update(buffer, 0, read);
                        }
                        written += read;
                    }
                } catch (IOException ioe) {
                    throw new IOException("failed unpacking " + entryName
                            + " (" + written + "/" + expectedSize + " bytes, "
                            + formatFreeSpace(destDir) + "): "
                            + describeThrowable(ioe), ioe);
                }
                if (expectedSize >= 0L && written != expectedSize) {
                    throw new IOException("incomplete unpack for " + entryName
                            + " (wrote " + written + " of " + expectedSize + " bytes)");
                }
                if (hashesOut != null && digest != null) {
                    hashesOut.put(relPath.replace('\\', '/'), toHex(digest.digest()));
                }
                count++;
            }
        }
        return count;
    }

    private static java.security.MessageDigest newSha256() throws IOException {
        try {
            return java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] hash) {
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static List<String> collectApkPaths(Context context) {
        List<String> paths = new ArrayList<>(4);
        ApplicationInfo info = context.getApplicationInfo();
        if (info != null) {
            if (info.sourceDir != null && !info.sourceDir.isEmpty()) {
                paths.add(info.sourceDir);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
                    && info.splitSourceDirs != null) {
                for (String split : info.splitSourceDirs) {
                    if (split != null && !split.isEmpty() && !paths.contains(split)) {
                        paths.add(split);
                    }
                }
            }
        }
        return paths;
    }

    private static String trimSlashes(String path) {
        if (path == null) {
            return "";
        }
        int start = 0;
        int end = path.length();
        while (start < end && path.charAt(start) == '/') {
            start++;
        }
        while (end > start && path.charAt(end - 1) == '/') {
            end--;
        }
        return path.substring(start, end);
    }

    /**
     * Copies {@code assetDir} into {@code dest}. A leaf asset (no children) is
     * written as a file; a directory is created and recursed. Mirrors the
     * structure-driven walk used by both the runtime and env installers.
     */
    public static void copyTree(AssetManager assets, String assetDir, File dest) throws IOException {
        copyTreeInternal(assets, assetDir, dest, null, null);
    }

    private static void copyTreeInternal(AssetManager assets, String assetDir, File dest,
                                         String rootPrefix, java.util.Map<String, String> hashesOut)
            throws IOException {
        String[] children = assets.list(assetDir);
        if (children == null || children.length == 0) {
            String relPath = (rootPrefix != null && assetDir.startsWith(rootPrefix))
                    ? assetDir.substring(rootPrefix.length()) : null;
            copyFileInternal(assets, assetDir, dest, relPath, hashesOut);
            return;
        }
        if (!dest.isDirectory() && !dest.mkdirs() && !dest.isDirectory()) {
            throw new IOException("cannot create " + dest);
        }
        for (String child : children) {
            copyTreeInternal(assets, assetDir + "/" + child, new File(dest, child),
                    rootPrefix, hashesOut);
        }
    }

    /**
     * Top-level unpack via {@link AssetManager}: refuses an empty/missing asset
     * tree (fail-closed), then delegates to {@link #copyTree}.
     */
    public static void unpackTree(AssetManager assets, String assetDir, File destDir)
            throws IOException {
        String cleanDir = trimSlashes(assetDir);
        unpackTreeInternal(assets, cleanDir, destDir, cleanDir + "/", null);
    }

    private static void unpackTreeInternal(AssetManager assets, String assetDir, File destDir,
                                           String rootPrefix, java.util.Map<String, String> hashesOut)
            throws IOException {
        String[] children = assets.list(assetDir);
        if (children == null || children.length == 0) {
            throw new IOException("asset tree missing or empty: " + assetDir);
        }
        if (!destDir.exists() && !destDir.mkdirs() && !destDir.isDirectory()) {
            throw new IOException("cannot create " + destDir);
        }
        copyTreeInternal(assets, assetDir, destDir, rootPrefix, hashesOut);
    }

    public static void copyFile(AssetManager assets, String assetPath, File dest)
            throws IOException {
        copyFileInternal(assets, assetPath, dest, null, null);
    }

    private static void copyFileInternal(AssetManager assets, String assetPath, File dest,
                                         String relPath, java.util.Map<String, String> hashesOut)
            throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("cannot create " + parent);
        }
        java.security.MessageDigest digest = (hashesOut != null && relPath != null) ? newSha256() : null;
        try (InputStream in = assets.open(assetPath);
             OutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[STREAM_BUFFER_BYTES];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                if (digest != null) {
                    digest.update(buffer, 0, read);
                }
            }
            if (digest != null) {
                hashesOut.put(relPath.replace('\\', '/'), toHex(digest.digest()));
            }
        } catch (IOException ioe) {
            throw new IOException("failed copying asset " + assetPath
                    + " (" + formatFreeSpace(dest) + "): "
                    + describeThrowable(ioe), ioe);
        }
    }

    public static String describeIoError(Throwable t, File targetDir) {
        String detail = describeThrowable(t);
        if (detail.contains(" MB free")) {
            return detail;
        }
        return detail + " (" + formatFreeSpace(targetDir) + ")";
    }

    private static String describeThrowable(Throwable t) {
        if (t == null) {
            return "unknown I/O error";
        }
        String cls = t.getClass().getSimpleName();
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return cls;
        }
        return msg.startsWith(cls) ? msg : (cls + ": " + msg);
    }

    private static String formatFreeSpace(File path) {
        try {
            File probe = path;
            while (probe != null && !probe.exists()) {
                probe = probe.getParentFile();
            }
            if (probe != null) {
                long usable = probe.getUsableSpace();
                if (usable > 0L) {
                    return (usable / (1024L * 1024L)) + " MB free";
                }
            }
        } catch (Throwable ignored) {
        }
        return "free space unknown";
    }
}
