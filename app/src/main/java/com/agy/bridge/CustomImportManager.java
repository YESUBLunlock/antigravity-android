package com.agy.bridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.webkit.WebView;

import com.agy.i18n.AppLanguageManager;
import com.agy.runtime.RuntimeManager;
import com.agy.util.AtomicFileWriter;
import com.agy.util.FileModeUtil;
import com.agy.util.IoUtil;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Safely imports user-supplied local custom plugins (.zip) and skills
 * (.zip or SKILL.md) via Android's document picker into
 * {@code ~/.gemini/config/plugins/<name>} and {@code ~/.gemini/config/skills/<name>}
 * (Issue #52).
 *
 * <p>Enforces canonical ZIP path traversal checks, entry/byte quotas,
 * explicit user confirmation (with security warning when scripts/MCP configs
 * are present), atomic backup+swap, and {@code local-custom} marketplace
 * registration so upstream marketplace checks never overwrite user plugins.
 */
public final class CustomImportManager {

    private static final String TAG = "CustomImportManager";
    public static final int REQUEST_IMPORT_CUSTOM_PLUGIN = 1006;
    public static final int REQUEST_IMPORT_CUSTOM_SKILL = 1007;

    public static final String LOCAL_CUSTOM_MARKETPLACE = "local-custom";

    private static final int MAX_ZIP_ENTRIES = 5_000;
    private static final long MAX_UNCOMPRESSED_BYTES = 128L * 1024L * 1024L;
    private static final int MAX_SKILL_MD_BYTES = 2 * 1024 * 1024;
    private static final int HOOK_TIMEOUT_SEC = 20;
    private static final int MAX_HOOK_LOG_BYTES = 16 * 1024;

    private static final Pattern FRONTMATTER_NAME_PATTERN = Pattern.compile(
            "(?m)^name\\s*:\\s*[\"']?([^\"'\\r\\n#]+?)[\"']?\\s*(?:#.*)?$");

    private static CustomImportManager instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WeakReference<WebView> webViewRef = new WeakReference<>(null);

    public static final class StagedPlugin {
        public final String safeName;
        public final String version;
        public final String displayName;
        public final File stagingRoot;
        public final File contentDir;
        public final boolean hasExecutableOrMcp;
        public final boolean hasInstallScript;
        public final boolean alreadyExists;
        public final int fileCount;

        StagedPlugin(String safeName, String version, String displayName,
                     File stagingRoot, File contentDir,
                     boolean hasExecutableOrMcp, boolean hasInstallScript,
                     boolean alreadyExists, int fileCount) {
            this.safeName = safeName;
            this.version = version;
            this.displayName = displayName;
            this.stagingRoot = stagingRoot;
            this.contentDir = contentDir;
            this.hasExecutableOrMcp = hasExecutableOrMcp;
            this.hasInstallScript = hasInstallScript;
            this.alreadyExists = alreadyExists;
            this.fileCount = fileCount;
        }
    }

    public static final class StagedSkill {
        public final String safeName;
        public final File stagingRoot;
        public final File contentDir;
        public final boolean alreadyExists;
        public final int fileCount;

        StagedSkill(String safeName, File stagingRoot, File contentDir,
                    boolean alreadyExists, int fileCount) {
            this.safeName = safeName;
            this.stagingRoot = stagingRoot;
            this.contentDir = contentDir;
            this.alreadyExists = alreadyExists;
            this.fileCount = fileCount;
        }
    }

    private CustomImportManager(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static synchronized CustomImportManager getInstance(Context context) {
        if (instance == null) {
            instance = new CustomImportManager(context);
        }
        return instance;
    }

    public void attachWebView(WebView webView) {
        this.webViewRef = new WeakReference<>(webView);
    }

    public void requestImportPlugin(Activity activity) {
        if (activity == null) {
            return;
        }
        mainHandler.post(() -> launchPicker(
                activity,
                REQUEST_IMPORT_CUSTOM_PLUGIN,
                new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"},
                AppLanguageManager.tr(
                        activity,
                        "Select Plugin Archive (.zip)",
                        "Seleccionar archivo de plugin (.zip)",
                        "اختر أرشيف الإضافة (.zip)",
                        "选择插件压缩包 (.zip)",
                        "選擇外掛壓縮檔 (.zip)",
                        "Выберите архив плагина (.zip)",
                        "Selecionar arquivo de plugin (.zip)")));
    }

    public void requestImportSkill(Activity activity) {
        if (activity == null) {
            return;
        }
        mainHandler.post(() -> launchPicker(
                activity,
                REQUEST_IMPORT_CUSTOM_SKILL,
                new String[]{"application/zip", "application/x-zip-compressed", "text/markdown", "text/plain", "application/octet-stream"},
                AppLanguageManager.tr(
                        activity,
                        "Select Skill (.zip or SKILL.md)",
                        "Seleccionar skill (.zip o SKILL.md)",
                        "اختر المهارة (.zip أو SKILL.md)",
                        "选择技能 (.zip 或 SKILL.md)",
                        "選擇技能 (.zip 或 SKILL.md)",
                        "Выберите навык (.zip или SKILL.md)",
                        "Selecionar skill (.zip ou SKILL.md)")));
    }

    private void launchPicker(Activity activity, int requestCode, String[] mimeTypes, String title) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (Throwable t) {
            Log.w(TAG, "ACTION_OPEN_DOCUMENT unavailable, falling back to GET_CONTENT: " + t.getMessage());
            try {
                Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                fallback.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
                activity.startActivityForResult(Intent.createChooser(fallback, title), requestCode);
            } catch (Throwable t2) {
                emitResult(requestCode == REQUEST_IMPORT_CUSTOM_PLUGIN ? "plugin" : "skill",
                        false, "", "", "Unable to open file picker: " + t2.getMessage());
            }
        }
    }

    public void handlePluginUri(Activity activity, Uri uri) {
        if (activity == null || uri == null) {
            return;
        }
        new Thread(() -> {
            StagedPlugin staged = null;
            try {
                RuntimeManager rm = new RuntimeManager(appContext);
                File geminiDir = rm.getGeminiDir();
                File filesDir = appContext.getFilesDir();
                String displayName = queryDisplayName(activity, uri, "custom-plugin.zip");
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Cannot read selected file");
                    }
                    staged = stagePluginFromZip(in, displayName, geminiDir, filesDir);
                }
                final StagedPlugin ready = staged;
                mainHandler.post(() -> showPluginConfirmDialog(activity, ready, geminiDir, filesDir));
            } catch (Throwable t) {
                if (staged != null) {
                    cleanupStaging(new File(new RuntimeManager(appContext).getGeminiDir(), "config/plugins"), staged.stagingRoot);
                }
                emitResult("plugin", false, "", "",
                        t.getMessage() != null ? t.getMessage() : "Plugin import failed");
            }
        }, "CustomPluginImport").start();
    }

    public void handleSkillUri(Activity activity, Uri uri) {
        if (activity == null || uri == null) {
            return;
        }
        new Thread(() -> {
            StagedSkill staged = null;
            try {
                RuntimeManager rm = new RuntimeManager(appContext);
                File geminiDir = rm.getGeminiDir();
                String displayName = queryDisplayName(activity, uri, "SKILL.md");
                String mime = activity.getContentResolver().getType(uri);
                boolean isZip = isZipCandidate(displayName, mime, activity, uri);
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new IOException("Cannot read selected file");
                    }
                    staged = stageSkillFromStream(in, displayName, isZip, geminiDir);
                }
                final StagedSkill ready = staged;
                if (ready.alreadyExists) {
                    mainHandler.post(() -> showSkillReplaceDialog(activity, ready, geminiDir));
                } else {
                    commitStagedSkill(ready, geminiDir);
                    emitResult("skill", true, ready.safeName, "",
                            AppLanguageManager.tr(
                                    activity,
                                    "Imported skill '" + ready.safeName + "'",
                                    "Skill '" + ready.safeName + "' importada",
                                    "تم استيراد المهارة '" + ready.safeName + "'",
                                    "已导入技能 '" + ready.safeName + "'",
                                    "已匯入技能 '" + ready.safeName + "'",
                                    "Навык '" + ready.safeName + "' импортирован",
                                    "Skill '" + ready.safeName + "' importada"));
                }
            } catch (Throwable t) {
                if (staged != null) {
                    cleanupStaging(new File(new RuntimeManager(appContext).getGeminiDir(), "config/skills"), staged.stagingRoot);
                }
                emitResult("skill", false, "", "",
                        t.getMessage() != null ? t.getMessage() : "Skill import failed");
            }
        }, "CustomSkillImport").start();
    }

    private void showPluginConfirmDialog(Activity activity, StagedPlugin staged, File geminiDir, File filesDir) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            cleanupStaging(new File(geminiDir, "config/plugins"), staged.stagingRoot);
            return;
        }
        StringBuilder msg = new StringBuilder();
        msg.append(AppLanguageManager.tr(
                activity,
                "Install custom plugin '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ", " + staged.fileCount + " files) into ~/.gemini/config/plugins?",
                "¿Instalar el plugin personalizado '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ", " + staged.fileCount + " archivos) en ~/.gemini/config/plugins?",
                "هل تريد تثبيت الإضافة المخصصة '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ") في ~/.gemini/config/plugins؟",
                "要将自定义插件 '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ") 安装到 ~/.gemini/config/plugins 吗？",
                "要將自訂外掛 '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ") 安裝到 ~/.gemini/config/plugins 嗎？",
                "Установить пользовательский плагин '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ") в ~/.gemini/config/plugins?",
                "Instalar o plugin personalizado '" + staged.displayName + "' (" + staged.safeName + " v" + staged.version + ") em ~/.gemini/config/plugins?"));
        if (staged.alreadyExists) {
            msg.append("\n\n").append(AppLanguageManager.tr(
                    activity,
                    "An existing plugin with this name will be replaced.",
                    "Se reemplazará el plugin existente con este nombre.",
                    "سيتم استبدال الإضافة الحالية التي تحمل هذا الاسم.",
                    "现有的同名插件将被替换。",
                    "現有的同名外掛將被取代。",
                    "Существующий плагин с таким именем будет заменён.",
                    "O plugin existente com este nome será substituído."));
        }
        if (staged.hasExecutableOrMcp) {
            msg.append("\n\n").append(AppLanguageManager.tr(
                    activity,
                    "Warning: This unreviewed package contains scripts or MCP server config. Only install plugins from sources you trust.",
                    "Advertencia: Este paquete no revisado contiene scripts o configuración de servidor MCP. Instala únicamente plugins de fuentes de confianza.",
                    "تحذير: تحتوي هذه الحزمة غير المراجعة على نصوص برمجية أو إعدادات خادم MCP. ثبّت فقط الإضافات من مصادر موثوقة.",
                    "警告：此未经审核的压缩包包含脚本或 MCP 服务器配置。请仅安装来自可信来源的插件。",
                    "警告：此未經審核的壓縮檔包含指令碼或 MCP 伺服器設定。請僅安裝來自可信來源的外掛。",
                    "Внимание: этот непроверенный пакет содержит скрипты или конфигурацию MCP-сервера. Устанавливайте плагины только из надёжных источников.",
                    "Aviso: este pacote não revisado contém scripts ou configuração de servidor MCP. Instale apenas plugins de fontes confiáveis."));
        }

        File pluginsDir = new File(geminiDir, "config/plugins");
        new AlertDialog.Builder(activity)
                .setTitle(AppLanguageManager.tr(
                        activity,
                        "Import Custom Plugin",
                        "Importar plugin personalizado",
                        "استيراد إضافة مخصصة",
                        "导入自定义插件",
                        "匯入自訂外掛",
                        "Импорт пользовательского плагина",
                        "Importar plugin personalizado"))
                .setMessage(msg.toString())
                .setPositiveButton(AppLanguageManager.tr(
                        activity, "Install", "Instalar", "تثبيت", "安装", "安裝", "Установить", "Instalar"),
                        (d, w) -> new Thread(() -> {
                            try {
                                commitStagedPlugin(staged, geminiDir, filesDir, staged.hasInstallScript);
                                emitResult("plugin", true, staged.safeName, staged.version,
                                        AppLanguageManager.tr(
                                                activity,
                                                "Imported plugin '" + staged.safeName + "'",
                                                "Plugin '" + staged.safeName + "' importado",
                                                "تم استيراد الإضافة '" + staged.safeName + "'",
                                                "已导入插件 '" + staged.safeName + "'",
                                                "已匯入外掛 '" + staged.safeName + "'",
                                                "Плагин '" + staged.safeName + "' импортирован",
                                                "Plugin '" + staged.safeName + "' importado"));
                            } catch (Throwable t) {
                                cleanupStaging(pluginsDir, staged.stagingRoot);
                                emitResult("plugin", false, staged.safeName, staged.version,
                                        t.getMessage() != null ? t.getMessage() : "Plugin install failed");
                            }
                        }, "CustomPluginCommit").start())
                .setNegativeButton(AppLanguageManager.tr(
                        activity, "Cancel", "Cancelar", "إلغاء", "取消", "取消", "Отмена", "Cancelar"),
                        (d, w) -> cleanupStaging(pluginsDir, staged.stagingRoot))
                .setOnCancelListener(d -> cleanupStaging(pluginsDir, staged.stagingRoot))
                .show();
    }

    private void showSkillReplaceDialog(Activity activity, StagedSkill staged, File geminiDir) {
        File skillsDir = new File(geminiDir, "config/skills");
        if (activity.isFinishing() || activity.isDestroyed()) {
            cleanupStaging(skillsDir, staged.stagingRoot);
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(AppLanguageManager.tr(
                        activity,
                        "Replace Existing Skill?",
                        "¿Reemplazar skill existente?",
                        "هل تريد استبدال المهارة الحالية؟",
                        "替换现有技能？",
                        "取代現有技能？",
                        "Заменить существующий навык?",
                        "Substituir skill existente?"))
                .setMessage(AppLanguageManager.tr(
                        activity,
                        "A personal skill named '" + staged.safeName + "' already exists. Replace it?",
                        "Ya existe una skill personal llamada '" + staged.safeName + "'. ¿Reemplazarla?",
                        "توجد مهارة شخصية باسم '" + staged.safeName + "' بالفعل. هل تريد استبدالها؟",
                        "已存在名为 '" + staged.safeName + "' 的个人技能。是否替换？",
                        "已存在名為 '" + staged.safeName + "' 的個人技能。是否取代？",
                        "Личный навык '" + staged.safeName + "' уже существует. Заменить его?",
                        "Já existe uma skill pessoal chamada '" + staged.safeName + "'. Substituí-la?"))
                .setPositiveButton(AppLanguageManager.tr(
                        activity, "Replace", "Reemplazar", "استبدال", "替换", "取代", "Заменить", "Substituir"),
                        (d, w) -> new Thread(() -> {
                            try {
                                commitStagedSkill(staged, geminiDir);
                                emitResult("skill", true, staged.safeName, "",
                                        AppLanguageManager.tr(
                                                activity,
                                                "Replaced skill '" + staged.safeName + "'",
                                                "Skill '" + staged.safeName + "' reemplazada",
                                                "تم استبدال المهارة '" + staged.safeName + "'",
                                                "已替换技能 '" + staged.safeName + "'",
                                                "已取代技能 '" + staged.safeName + "'",
                                                "Навык '" + staged.safeName + "' заменён",
                                                "Skill '" + staged.safeName + "' substituída"));
                            } catch (Throwable t) {
                                cleanupStaging(skillsDir, staged.stagingRoot);
                                emitResult("skill", false, staged.safeName, "",
                                        t.getMessage() != null ? t.getMessage() : "Skill install failed");
                            }
                        }, "CustomSkillCommit").start())
                .setNegativeButton(AppLanguageManager.tr(
                        activity, "Cancel", "Cancelar", "إلغاء", "取消", "取消", "Отмена", "Cancelar"),
                        (d, w) -> cleanupStaging(skillsDir, staged.stagingRoot))
                .setOnCancelListener(d -> cleanupStaging(skillsDir, staged.stagingRoot))
                .show();
    }

    private void emitResult(String kind, boolean ok, String name, String version, String message) {
        mainHandler.post(() -> {
            WebView wv = webViewRef.get();
            if (wv == null) {
                return;
            }
            try {
                JSONObject obj = new JSONObject();
                obj.put("ok", ok);
                obj.put("kind", kind);
                obj.put("name", name != null ? name : "");
                obj.put("version", version != null ? version : "");
                obj.put("message", message != null ? message : "");
                wv.evaluateJavascript(
                        "window.__agOnCustomImportResult&&window.__agOnCustomImportResult("
                                + obj.toString() + ");",
                        null);
            } catch (Throwable ignored) {
            }
        });
    }

    private static String queryDisplayName(Activity activity, Uri uri, String fallback) {
        Cursor c = null;
        try {
            c = activity.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.trim().isEmpty()) {
                        return n.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
        String seg = uri.getLastPathSegment();
        if (seg != null && !seg.trim().isEmpty()) {
            int slash = seg.lastIndexOf('/');
            return slash >= 0 ? seg.substring(slash + 1) : seg;
        }
        return fallback;
    }

    private static boolean isZipCandidate(String displayName, String mime, Activity activity, Uri uri) {
        String low = displayName != null ? displayName.toLowerCase(Locale.US) : "";
        if (low.endsWith(".zip")) {
            return true;
        }
        if (low.endsWith(".md") || low.endsWith(".markdown")) {
            return false;
        }
        if (mime != null && mime.toLowerCase(Locale.US).contains("zip")) {
            return true;
        }
        try (InputStream probe = activity.getContentResolver().openInputStream(uri)) {
            if (probe != null) {
                byte[] magic = new byte[4];
                int n = probe.read(magic);
                return n >= 2 && magic[0] == 'P' && magic[1] == 'K';
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static String sanitizeCustomName(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        String low = s.toLowerCase(Locale.US);
        if (low.endsWith(".zip")) {
            s = s.substring(0, s.length() - 4);
        } else if (low.endsWith(".markdown")) {
            s = s.substring(0, s.length() - 9);
        } else if (low.endsWith(".md")) {
            s = s.substring(0, s.length() - 3);
        }
        s = s.trim().toLowerCase(Locale.US);
        if (s.contains("..")) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '.') {
                sb.append(ch);
            } else if (ch == ' ' || ch == '/' || ch == '\\') {
                sb.append('-');
            }
        }
        String out = sb.toString().replaceAll("-{2,}", "-").replaceAll("^[-._]+|[-._]+$", "");
        if (out.isEmpty() || out.contains("..") || ".".equals(out) || "..".equals(out)) {
            return null;
        }
        if (out.length() > 120) {
            out = out.substring(0, 120).replaceAll("[-._]+$", "");
        }
        return EngineBridge.validatePluginName(out);
    }

    public static String extractFrontmatterName(String markdown) {
        if (markdown == null || markdown.isEmpty()) {
            return null;
        }
        String normalized = markdown.replace("\r\n", "\n");
        if (!normalized.startsWith("---\n")) {
            return null;
        }
        int end = normalized.indexOf("\n---", 4);
        if (end < 0) {
            return null;
        }
        String fm = normalized.substring(4, end);
        Matcher m = FRONTMATTER_NAME_PATTERN.matcher(fm);
        if (m.find()) {
            return m.group(1).trim();
        }
        return null;
    }

    public static int extractZipSafely(InputStream in, File stagingDir,
                                       int maxEntries, long maxBytes) throws IOException {
        if (!stagingDir.exists() && !stagingDir.mkdirs() && !stagingDir.isDirectory()) {
            throw new IOException("Cannot create staging directory");
        }
        String canonicalStaging = stagingDir.getCanonicalPath();
        int extractedFiles = 0;
        int entryCount = 0;
        long totalBytes = 0L;
        byte[] buf = new byte[16384];

        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName();
                if (entryName == null || entryName.isEmpty()) {
                    zis.closeEntry();
                    continue;
                }
                if (entryName.indexOf('\0') >= 0) {
                    throw new SecurityException("Archive contains invalid NUL byte in entry name");
                }
                if (entryName.startsWith("/") || entryName.startsWith("\\")
                        || entryName.matches("^[A-Za-z]:.*")) {
                    throw new SecurityException("Archive contains absolute path entry: " + entryName);
                }
                if (entryName.startsWith("__MACOSX/") || "__MACOSX".equals(entryName)) {
                    zis.closeEntry();
                    continue;
                }
                entryCount++;
                if (entryCount > maxEntries) {
                    throw new IOException("Archive exceeds entry quota (" + maxEntries + ")");
                }
                File outFile = new File(stagingDir, entryName);
                String canonicalOut = outFile.getCanonicalPath();
                if (!canonicalOut.startsWith(canonicalStaging + File.separator)
                        && !canonicalOut.equals(canonicalStaging)) {
                    throw new SecurityException("Archive contains path traversal entry: " + entryName);
                }
                if (entry.isDirectory()) {
                    if (!outFile.exists() && !outFile.mkdirs()) {
                        throw new IOException("Cannot create directory " + entryName);
                    }
                } else {
                    File parent = outFile.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IOException("Cannot create parent directory for " + entryName);
                    }
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            totalBytes += n;
                            if (totalBytes > maxBytes) {
                                throw new IOException("Archive exceeds size quota");
                            }
                            fos.write(buf, 0, n);
                        }
                    }
                    extractedFiles++;
                }
                zis.closeEntry();
            }
        }
        return extractedFiles;
    }

    public static File unwrapSingleRootDirectory(File stagingDir) {
        if (stagingDir == null || !stagingDir.isDirectory()) {
            return stagingDir;
        }
        File[] children = stagingDir.listFiles();
        if (children == null) {
            return stagingDir;
        }
        List<File> meaningful = new ArrayList<>();
        for (File c : children) {
            String n = c.getName();
            if ("__MACOSX".equals(n) || ".DS_Store".equals(n)) {
                continue;
            }
            meaningful.add(c);
        }
        if (meaningful.size() == 1 && meaningful.get(0).isDirectory() && !isSymlink(meaningful.get(0))) {
            return meaningful.get(0);
        }
        return stagingDir;
    }

    public static StagedPlugin stagePluginFromZip(InputStream zipStream, String displayName,
                                                  File geminiDir, File filesDir) throws IOException {
        File configDir = new File(geminiDir, "config");
        File pluginsDir = new File(configDir, "plugins");
        if (!pluginsDir.exists() && !pluginsDir.mkdirs() && !pluginsDir.isDirectory()) {
            throw new IOException("Cannot create plugins directory");
        }
        long stamp = System.currentTimeMillis();
        File stagingRoot = resolveSafeChild(pluginsDir, ".import-plugin-" + stamp);
        deleteRecursiveSafe(pluginsDir, stagingRoot);
        int fileCount;
        try {
            fileCount = extractZipSafely(zipStream, stagingRoot, MAX_ZIP_ENTRIES, MAX_UNCOMPRESSED_BYTES);
            if (fileCount == 0) {
                throw new IOException("Selected archive is empty");
            }
            File contentDir = unwrapSingleRootDirectory(stagingRoot);
            File pluginJsonFile = new File(contentDir, "plugin.json");
            File mcpCfgFile = new File(contentDir, "mcp_config.json");
            File skillsSub = new File(contentDir, "skills");
            File rulesSub = new File(contentDir, "rules");
            File agentsSub = new File(contentDir, "agents");
            if (!pluginJsonFile.isFile() && !mcpCfgFile.isFile()
                    && !skillsSub.isDirectory() && !rulesSub.isDirectory() && !agentsSub.isDirectory()) {
                throw new IOException("Invalid plugin archive: expected plugin.json, mcp_config.json, skills/, rules/, or agents/");
            }

            JSONObject pj = pluginJsonFile.isFile() ? readJsonObject(pluginJsonFile) : new JSONObject();
            String pjName = pj.optString("name", "").trim();
            String pjDisplay = pj.optString("displayName", "").trim();
            String version = pj.optString("version", "").trim();
            if (version.isEmpty()) {
                version = "1.0.0";
            }

            String safeName = sanitizeCustomName(pjName);
            if (safeName == null && !contentDir.equals(stagingRoot)) {
                safeName = sanitizeCustomName(contentDir.getName());
            }
            if (safeName == null) {
                safeName = sanitizeCustomName(displayName);
            }
            if (safeName == null) {
                throw new IOException("Cannot determine valid plugin name");
            }

            boolean hasInstallScript = new File(contentDir, "install-plugin.sh").isFile();
            boolean hasExecutableOrMcp = hasInstallScript || mcpCfgFile.isFile()
                    || new File(contentDir, "mcp").isDirectory()
                    || new File(contentDir, "scripts").isDirectory()
                    || new File(contentDir, "bin").isDirectory();
            File targetDir = resolveSafeChild(pluginsDir, safeName);
            String label = !pjDisplay.isEmpty() ? pjDisplay : (!pjName.isEmpty() ? pjName : safeName);
            return new StagedPlugin(safeName, version, label, stagingRoot, contentDir,
                    hasExecutableOrMcp, hasInstallScript, targetDir.exists(), fileCount);
        } catch (IOException | RuntimeException e) {
            cleanupStaging(pluginsDir, stagingRoot);
            throw e;
        }
    }

    public static void commitStagedPlugin(StagedPlugin staged, File geminiDir, File filesDir,
                                          boolean runInstallHook) throws IOException {
        File configDir = new File(geminiDir, "config");
        File pluginsDir = new File(configDir, "plugins");
        File targetDir = resolveSafeChild(pluginsDir, staged.safeName);
        File backupDir = null;
        long stamp = System.currentTimeMillis();
        try {
            if (targetDir.exists()) {
                backupDir = resolveSafeChild(pluginsDir, ".backup-import-" + staged.safeName + "-" + stamp);
                deleteRecursiveSafe(pluginsDir, backupDir);
                if (!targetDir.renameTo(backupDir)) {
                    throw new IOException("Cannot back up existing plugin directory");
                }
            }
            if (!staged.contentDir.renameTo(targetDir)) {
                if (backupDir != null && backupDir.exists()) {
                    backupDir.renameTo(targetDir);
                }
                throw new IOException("Cannot activate imported plugin directory");
            }
            if (backupDir != null && backupDir.exists()) {
                deleteRecursiveSafe(pluginsDir, backupDir);
                backupDir = null;
            }
            cleanupStaging(pluginsDir, staged.stagingRoot);

            String homePath = filesDir.getAbsolutePath();
            EngineBridge.normalizeExistingPlugins(geminiDir, homePath);
            if (runInstallHook) {
                runInstallHookIfPresent(targetDir, geminiDir, filesDir);
            }
            EngineBridge.repairPluginCliWrappers(geminiDir, filesDir);

            File cfgFile = new File(configDir, "config.json");
            JSONObject root = readJsonObject(cfgFile);
            JSONObject plugins = root.optJSONObject("plugins");
            if (plugins == null) {
                plugins = new JSONObject();
                root.put("plugins", plugins);
            }
            JSONObject entry = plugins.optJSONObject(staged.safeName);
            if (entry == null) {
                entry = new JSONObject();
                plugins.put(staged.safeName, entry);
            }
            entry.put("enabled", true);
            entry.remove("disabled");
            JSONObject from = new JSONObject();
            from.put("id", LOCAL_CUSTOM_MARKETPLACE + "/plugin/" + staged.safeName);
            from.put("marketplace", LOCAL_CUSTOM_MARKETPLACE);
            from.put("version", staged.version);
            entry.put("installedFrom", from);
            AtomicFileWriter.writeText(cfgFile, root.toString(2) + "\n");
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception e) {
            throw new IOException("Failed to register imported plugin: " + e.getMessage(), e);
        }
    }

    private static void runInstallHookIfPresent(File targetDir, File geminiDir, File filesDir) throws IOException {
        File installSh = new File(targetDir, "install-plugin.sh");
        if (!installSh.isFile() || isSymlink(installSh)) {
            return;
        }
        FileModeUtil.setExec(installSh);
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", installSh.getAbsolutePath());
            pb.directory(targetDir);
            pb.redirectErrorStream(true);
            Map<String, String> env = pb.environment();
            env.put("HOME", filesDir.getAbsolutePath());
            env.put("PREFIX", new File(filesDir, "usr").getAbsolutePath());
            env.put("ANTIGRAVITY_APP_DATA_DIR", new File(geminiDir, "antigravity-app").getAbsolutePath());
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
            }, "CustomPluginHookDrain");
            drain.setDaemon(true);
            drain.start();
            boolean finished = p.waitFor(HOOK_TIMEOUT_SEC, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                drain.join(500);
                throw new IOException("Plugin install-plugin.sh timed out");
            }
            drain.join(1000);
            int exit = p.exitValue();
            if (exit != 0) {
                String tail = new String(logCapture.toByteArray(), StandardCharsets.UTF_8).trim();
                throw new IOException("Plugin install-plugin.sh failed (exit " + exit + ")"
                        + (tail.isEmpty() ? "" : ": " + tail));
            }
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception e) {
            if (p != null) {
                p.destroyForcibly();
            }
            throw new IOException("Plugin install-plugin.sh error: " + e.getMessage(), e);
        }
    }

    public static StagedSkill stageSkillFromStream(InputStream in, String displayName,
                                                   boolean isZip, File geminiDir) throws IOException {
        File configDir = new File(geminiDir, "config");
        File skillsDir = new File(configDir, "skills");
        if (!skillsDir.exists() && !skillsDir.mkdirs() && !skillsDir.isDirectory()) {
            throw new IOException("Cannot create skills directory");
        }
        long stamp = System.currentTimeMillis();
        File stagingRoot = resolveSafeChild(skillsDir, ".import-skill-" + stamp);
        deleteRecursiveSafe(skillsDir, stagingRoot);
        try {
            if (isZip) {
                int fileCount = extractZipSafely(in, stagingRoot, MAX_ZIP_ENTRIES, MAX_UNCOMPRESSED_BYTES);
                if (fileCount == 0) {
                    throw new IOException("Selected skill archive is empty");
                }
                File contentDir = unwrapSingleRootDirectory(stagingRoot);
                File skillMd = findSkillMdIgnoreCase(contentDir);
                if (skillMd == null) {
                    throw new IOException("Invalid skill archive: missing SKILL.md at root");
                }
                if (!"SKILL.md".equals(skillMd.getName())) {
                    File canonicalMd = new File(contentDir, "SKILL.md");
                    if (!skillMd.renameTo(canonicalMd)) {
                        throw new IOException("Cannot normalize " + skillMd.getName() + " to SKILL.md");
                    }
                    skillMd = canonicalMd;
                }
                String md = readFileUtf8(skillMd, MAX_SKILL_MD_BYTES);
                String safeName = sanitizeCustomName(extractFrontmatterName(md));
                if (safeName == null && !contentDir.equals(stagingRoot)) {
                    safeName = sanitizeCustomName(contentDir.getName());
                }
                if (safeName == null) {
                    safeName = sanitizeCustomName(displayName);
                }
                if (safeName == null) {
                    safeName = "custom-skill-" + stamp;
                }
                File targetDir = resolveSafeChild(skillsDir, safeName);
                return new StagedSkill(safeName, stagingRoot, contentDir, targetDir.exists(), fileCount);
            } else {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_SKILL_MD_BYTES) {
                        throw new IOException("SKILL.md exceeds 2 MB limit");
                    }
                    baos.write(buf, 0, n);
                }
                String md = new String(baos.toByteArray(), StandardCharsets.UTF_8);
                if (md.trim().isEmpty()) {
                    throw new IOException("Selected markdown file is empty");
                }
                if (!stagingRoot.mkdirs() && !stagingRoot.isDirectory()) {
                    throw new IOException("Cannot create skill staging directory");
                }
                AtomicFileWriter.writeText(new File(stagingRoot, "SKILL.md"), md);
                String safeName = sanitizeCustomName(extractFrontmatterName(md));
                if (safeName == null && displayName != null && !"skill.md".equalsIgnoreCase(displayName.trim())) {
                    safeName = sanitizeCustomName(displayName);
                }
                if (safeName == null) {
                    safeName = "custom-skill-" + stamp;
                }
                File targetDir = resolveSafeChild(skillsDir, safeName);
                return new StagedSkill(safeName, stagingRoot, stagingRoot, targetDir.exists(), 1);
            }
        } catch (IOException | RuntimeException e) {
            cleanupStaging(skillsDir, stagingRoot);
            throw e;
        }
    }

    public static void commitStagedSkill(StagedSkill staged, File geminiDir) throws IOException {
        File skillsDir = new File(geminiDir, "config/skills");
        File targetDir = resolveSafeChild(skillsDir, staged.safeName);
        File backupDir = null;
        long stamp = System.currentTimeMillis();
        if (targetDir.exists()) {
            backupDir = resolveSafeChild(skillsDir, ".backup-import-" + staged.safeName + "-" + stamp);
            deleteRecursiveSafe(skillsDir, backupDir);
            if (!targetDir.renameTo(backupDir)) {
                throw new IOException("Cannot back up existing skill directory");
            }
        }
        if (!staged.contentDir.renameTo(targetDir)) {
            if (backupDir != null && backupDir.exists()) {
                backupDir.renameTo(targetDir);
            }
            throw new IOException("Cannot activate imported skill directory");
        }
        if (backupDir != null && backupDir.exists()) {
            deleteRecursiveSafe(skillsDir, backupDir);
        }
        if (!staged.contentDir.equals(staged.stagingRoot)) {
            cleanupStaging(skillsDir, staged.stagingRoot);
        }
    }

    private static File findSkillMdIgnoreCase(File dir) {
        File exact = new File(dir, "SKILL.md");
        if (exact.isFile() && !isSymlink(exact)) {
            return exact;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return null;
        }
        for (File c : children) {
            if (c.isFile() && !isSymlink(c) && "skill.md".equalsIgnoreCase(c.getName())) {
                return c;
            }
        }
        return null;
    }

    private static String readFileUtf8(File f, int maxBytes) throws IOException {
        if (f.length() > maxBytes) {
            throw new IOException(f.getName() + " exceeds size limit");
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            return IoUtil.readAll(fis, "UTF-8");
        }
    }

    private static JSONObject readJsonObject(File f) {
        if (f == null || !f.isFile() || f.length() == 0) {
            return new JSONObject();
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            String txt = IoUtil.readAll(fis, "UTF-8").trim();
            return txt.isEmpty() ? new JSONObject() : new JSONObject(txt);
        } catch (Exception ignored) {
            return new JSONObject();
        }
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

    private static File resolveSafeChild(File rootDir, String childName) throws IOException {
        if (!rootDir.exists() && !rootDir.mkdirs() && !rootDir.isDirectory()) {
            throw new IOException("Cannot create root directory " + rootDir);
        }
        File canonicalRoot = rootDir.getCanonicalFile();
        File candidate = new File(canonicalRoot, childName);
        if (isSymlink(candidate)) {
            throw new SecurityException("Refusing symlink directory: " + childName);
        }
        File canonicalCandidate = candidate.getCanonicalFile();
        if (!canonicalRoot.equals(canonicalCandidate.getParentFile())
                || canonicalRoot.equals(canonicalCandidate)) {
            throw new SecurityException("Path escapes root directory: " + childName);
        }
        return candidate;
    }

    private static void cleanupStaging(File rootDir, File stagingDir) {
        if (stagingDir == null || !stagingDir.exists()) {
            return;
        }
        try {
            deleteRecursiveSafe(rootDir, stagingDir);
        } catch (Exception ignored) {
        }
    }

    private static void deleteRecursiveSafe(File rootDir, File target) throws IOException {
        if (target == null || !target.exists()) {
            return;
        }
        File canonicalRoot = rootDir.getCanonicalFile();
        File canonicalTarget = target.getCanonicalFile();
        if (!canonicalTarget.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
            throw new SecurityException("Refusing recursive delete outside root");
        }
        if (isSymlink(target)) {
            target.delete();
            return;
        }
        File[] children = target.listFiles();
        if (children != null) {
            for (File c : children) {
                deleteRecursiveSafe(rootDir, c);
            }
        }
        target.delete();
    }
}
