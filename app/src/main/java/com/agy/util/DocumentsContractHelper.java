package com.agy.util;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;

/**
 * Resolves Storage Access Framework (SAF) tree URIs to real filesystem paths.
 */
public final class DocumentsContractHelper {

    private static final String TAG = "DocumentsContractHelper";
    private static final String DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents";

    private DocumentsContractHelper() {
    }

    public static String resolveTreeUriToPath(Context context, Uri treeUri) {
        if (treeUri == null) {
            return null;
        }
        try {
            String documentId = DocumentsContract.getTreeDocumentId(treeUri);
            if (documentId == null) {
                return null;
            }
            String baseStorage = Environment.getExternalStorageDirectory().getAbsolutePath();

            // Direct raw filesystem path (e.g., "raw:/storage/emulated/0/Download/foo")
            if (documentId.startsWith("raw:")) {
                String rawPath = documentId.substring("raw:".length());
                return rawPath.isEmpty() ? baseStorage : rawPath;
            }

            // Virtual Downloads root or numeric/msd IDs under Downloads provider (Issue #41)
            if (DOWNLOADS_AUTHORITY.equals(treeUri.getAuthority())) {
                if ("downloads".equals(documentId)) {
                    return Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS).getAbsolutePath();
                }
                if (documentId.startsWith("msd:") || documentId.startsWith("msf:") || isDigits(documentId)) {
                    String resolved = resolveDownloadsDisplayName(context, treeUri, documentId);
                    if (resolved != null) {
                        return resolved;
                    }
                    return Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS).getAbsolutePath();
                }
            }

            // Format is often "primary:Documents/my-project" or "<volume-uuid>:folder"
            if (documentId.startsWith("primary:")) {
                String subPath = documentId.substring("primary:".length());
                if (subPath.startsWith("/")) {
                    subPath = subPath.substring(1);
                }
                return subPath.isEmpty() ? baseStorage : new File(baseStorage, subPath).getAbsolutePath();
            }

            String[] parts = documentId.split(":", 2);
            if (parts.length > 1) {
                String volume = parts[0];
                String subPath = parts[1];
                if (subPath.startsWith("/")) {
                    subPath = subPath.substring(1);
                }
                if ("primary".equalsIgnoreCase(volume)) {
                    return subPath.isEmpty() ? baseStorage : new File(baseStorage, subPath).getAbsolutePath();
                }
                if ("home".equalsIgnoreCase(volume)) {
                    File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
                    return subPath.isEmpty() ? docs.getAbsolutePath() : new File(docs, subPath).getAbsolutePath();
                }
                File external = new File("/storage/" + volume + "/" + subPath);
                if (external.exists()) {
                    return external.getAbsolutePath();
                }
                File fallback = subPath.isEmpty() ? new File(baseStorage) : new File(baseStorage, subPath);
                return fallback.exists() ? fallback.getAbsolutePath() : external.getAbsolutePath();
            }

            String cleanDocId = documentId.startsWith("/") ? documentId.substring(1) : documentId;
            if (cleanDocId.isEmpty()) {
                return baseStorage;
            }
            File direct = new File(baseStorage, cleanDocId);
            if (direct.exists()) {
                return direct.getAbsolutePath();
            }
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "Error resolving tree uri to path: " + treeUri, t);
            return null;
        }
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String resolveDownloadsDisplayName(Context context, Uri treeUri, String docId) {
        if (context == null) {
            return null;
        }
        Cursor cursor = null;
        try {
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            cursor = context.getContentResolver().query(
                    docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) {
                    File downloadsDir = Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS);
                    File candidate = new File(downloadsDir, name);
                    if (candidate.exists()) {
                        return candidate.getAbsolutePath();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return null;
    }
}
