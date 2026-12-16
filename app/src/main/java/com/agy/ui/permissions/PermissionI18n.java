package com.agy.ui.permissions;

import android.content.Context;

import com.agy.i18n.AppLanguageManager;
import com.agy.shell.ShizukuBridge;

/**
 * Multi-language strings (EN, ES, AR, ZH-CN, ZH-TW, RU) for the native
 * Permissions Setup screen, backed by {@link AppLanguageManager}.
 */
public final class PermissionI18n {

    private PermissionI18n() {
    }

    public static String pageTitle(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Permissions",
                "Permisos",
                "الأذونات",
                "权限授予",
                "權限授予",
                "Разрешения");
    }

    public static String pageSubtitle(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Grant the permissions Antigravity can use on this device for local files, background tasks, voice, updates, and elevated shell tools. You can adjust them anytime in Settings.",
                "Concede los permisos que Antigravity puede usar en este dispositivo para archivos locales, tareas en segundo plano, voz, actualizaciones y herramientas de shell. Puedes cambiarlos en Ajustes.",
                "امنح الأذونات التي يمكن لـ Antigravity استخدامها للملفات المحلية، المهام بالخلفية، الصوت، التحديثات وأدوات الشل. يمكنك تعديلها لاحقًا من الإعدادات.",
                "建议尽量授予本机可用的权限，以解锁本地文件访问、后台运行、语音、应用内更新及高级 Shell 提权能力。之后可随时在设置中调整。",
                "建議盡量授予本機可用的權限，以解鎖本機檔案存取、背景執行、語音、應用內更新及進階 Shell 提權能力。之後可隨時在設定中調整。",
                "Выдайте доступные на этом устройстве разрешения для локальных файлов, фоновой работы, голоса, обновлений и привилегированной оболочки. Их можно изменить позже в настройках.");
    }

    public static String progressSummary(Context ctx, int granted, int total) {
        return AppLanguageManager.tr(ctx,
                granted + " / " + total + " granted",
                granted + " / " + total + " concedidos",
                granted + " / " + total + " ممنوح",
                "已授予 " + granted + " / " + total,
                "已授予 " + granted + " / " + total,
                "Выдано " + granted + " из " + total);
    }

    public static String privilegeBadge(Context ctx, String mode) {
        if (ShizukuBridge.MODE_ROOT.equals(mode)) {
            return AppLanguageManager.tr(ctx,
                    "Shell: Root",
                    "Shell: Root",
                    "الوضع: Root",
                    "提权：Root",
                    "提權：Root",
                    "Режим: Root");
        }
        if (ShizukuBridge.MODE_SHIZUKU.equals(mode)) {
            return AppLanguageManager.tr(ctx,
                    "Shell: Shizuku",
                    "Shell: Shizuku",
                    "الوضع: Shizuku",
                    "提权：Shizuku",
                    "提權：Shizuku",
                    "Режим: Shizuku");
        }
        return AppLanguageManager.tr(ctx,
                "Shell: Standard",
                "Shell: Estándar",
                "الوضع: قياسي",
                "提权：标准模式",
                "提權：標準模式",
                "Режим: Обычный");
    }

    public static String sectionCore(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Core & System",
                "Núcleo y sistema",
                "الأساسية والنظام",
                "核心与系统权限",
                "核心與系統權限",
                "Основные и системные");
    }

    public static String sectionMedia(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Voice & Media",
                "Voz y multimedia",
                "الصوت والوسائط",
                "语音与媒体权限",
                "語音與媒體權限",
                "Голос и медиа");
    }

    public static String sectionElevated(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Elevated Shell (Optional)",
                "Shell privilegiado (Opcional)",
                "صلاحيات متقدمة (اختياري)",
                "高级提权（可选）",
                "進階提權（可選）",
                "Повышенные привилегии (необязательно)");
    }

    public static String permTitle(Context ctx, String id) {
        if (AppPermissionManager.PERM_STORAGE.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "All Files Access",
                    "Acceso a todos los archivos",
                    "الوصول إلى جميع الملفات",
                    "所有文件访问权限",
                    "所有檔案存取權限",
                    "Доступ ко всем файлам");
        }
        if (AppPermissionManager.PERM_NOTIFICATIONS.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Notifications",
                    "Notificaciones",
                    "الإشعارات",
                    "通知权限",
                    "通知權限",
                    "Уведомления");
        }
        if (AppPermissionManager.PERM_BATTERY.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Unrestricted Background",
                    "Sin optimización de batería",
                    "تجاهل تحسين البطارية",
                    "忽略电池优化",
                    "忽略電池最佳化",
                    "Работа без ограничений батареи");
        }
        if (AppPermissionManager.PERM_INSTALL_PACKAGES.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Install Unknown Apps",
                    "Instalar apps desconocidas",
                    "تثبيت التطبيقات غير المعروفة",
                    "安装未知应用",
                    "安裝未知應用程式",
                    "Установка неизвестных приложений");
        }
        if (AppPermissionManager.PERM_MICROPHONE.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Microphone",
                    "Micrófono",
                    "الميكروفون",
                    "麦克风权限",
                    "麥克風權限",
                    "Микрофон");
        }
        if (AppPermissionManager.PERM_CAMERA.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Camera",
                    "Cámara",
                    "الكاميرا",
                    "相机权限",
                    "相機權限",
                    "Камера");
        }
        if (AppPermissionManager.PERM_ROOT.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Root Access (su)",
                    "Acceso Root (su)",
                    "صلاحية Root (su)",
                    "Root 超级用户权限 (su)",
                    "Root 超級使用者權限 (su)",
                    "Root-доступ (su)");
        }
        if (AppPermissionManager.PERM_SHIZUKU.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Shizuku / Sui",
                    "Shizuku / Sui",
                    "Shizuku / Sui",
                    "Shizuku / Sui 权限",
                    "Shizuku / Sui 權限",
                    "Shizuku / Sui");
        }
        return id;
    }

    public static String permDesc(Context ctx, String id) {
        if (AppPermissionManager.PERM_STORAGE.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Read and edit projects, repositories, and files in shared device storage.",
                    "Leer y editar proyectos, repositorios y archivos en el almacenamiento compartido.",
                    "قراءة وتعديل المشاريع والمستودعات والملفات في وحدة التخزين المشتركة.",
                    "读取和编辑共享存储中的项目、代码仓库与本地文件。",
                    "讀取與編輯共享儲存空間中的專案、程式碼倉庫與本機檔案。",
                    "Чтение и редактирование проектов, репозиториев и файлов в общей памяти.");
        }
        if (AppPermissionManager.PERM_NOTIFICATIONS.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Keep the local engine service visible and receive agent alerts and update notices.",
                    "Mantener visible el servicio local y recibir alertas del agente y avisos de actualización.",
                    "إبقاء خدمة المحرك المحلي مرئية واستقبال تنبيهات الوكيل وإشعارات التحديث.",
                    "保持本地引擎前台服务通知，接收代理提醒与版本更新推送。",
                    "維持本機引擎前景服務通知，接收代理提醒與版本更新通知。",
                    "Отображение фоновой службы движка, оповещений агента и уведомлений об обновлениях.");
        }
        if (AppPermissionManager.PERM_BATTERY.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Prevent Android from freezing the local engine or killing background agent tasks.",
                    "Evitar que Android congele el motor local o cierre tareas del agente en segundo plano.",
                    "منع Android من تجميد المحرك المحلي أو إيقاف مهام الوكيل في الخلفية.",
                    "防止系统在后台冻结本地引擎或查杀定时守护任务。",
                    "防止系統在背景凍結本機引擎或中止定時守護任務。",
                    "Защита локального движка и фоновых задач агента от принудительной остановки системой.");
        }
        if (AppPermissionManager.PERM_INSTALL_PACKAGES.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Allow seamless in-app OTA updates and installing APKs built on this device.",
                    "Permitir actualizaciones OTA dentro de la app e instalar APKs compilados aquí.",
                    "السماح بالتحديثات المباشرة داخل التطبيق وتثبيت ملفات APK المبنية محليًا.",
                    "支持应用内一键更新升级，以及安装本地编译生成的 APK。",
                    "支援應用內一鍵更新升級，以及安裝本機編譯產生的 APK。",
                    "Обновление приложения внутри него и установка собранных APK-файлов.");
        }
        if (AppPermissionManager.PERM_MICROPHONE.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Enable Live Voice Mode and voice dictation in chat.",
                    "Activar el modo de voz en vivo y el dictado por voz en el chat.",
                    "تفعيل وضع الصوت المباشر والإملاء الصوتي في المحادثة.",
                    "用于实时语音模式与聊天语音听写输入。",
                    "用於即時語音模式與聊天語音聽寫輸入。",
                    "Голосовой режим в реальном времени и голосовой ввод в чате.");
        }
        if (AppPermissionManager.PERM_CAMERA.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Capture photos or control the device flashlight when requested.",
                    "Capturar fotos o controlar la linterna del dispositivo cuando se solicite.",
                    "التقاط الصور أو التحكم في مصباح الجهاز عند الطلب.",
                    "用于拍照上传视觉素材或控制设备手电筒。",
                    "用於拍照上傳視覺素材或控制裝置手電筒。",
                    "Съёмка фото и управление фонариком устройства по запросу.");
        }
        if (AppPermissionManager.PERM_ROOT.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "Magisk / KernelSU / APatch: highest shell privilege for system diagnostics and silent updates.",
                    "Magisk / KernelSU / APatch: máximo privilegio de shell para diagnóstico y actualizaciones silenciosas.",
                    "Magisk / KernelSU / APatch: أعلى صلاحيات الشل للتشخيص والتحديث الصامت.",
                    "Magisk / KernelSU / APatch：最高级 Shell 权限，支持深度系统操作与静默更新。",
                    "Magisk / KernelSU / APatch：最高級 Shell 權限，支援深度系統操作與靜默更新。",
                    "Magisk / KernelSU / APatch: максимальные права для системных задач и тихих обновлений.");
        }
        if (AppPermissionManager.PERM_SHIZUKU.equals(id)) {
            return AppLanguageManager.tr(ctx,
                    "ADB-level shell (uid=2000) without Root for APK installs, logs, and Android/data access.",
                    "Shell nivel ADB (uid=2000) sin Root para instalar APKs, ver logs y acceder a Android/data.",
                    "صلاحية ADB (uid=2000) بدون Root لتثبيت APK وقراءة السجلات والوصول إلى Android/data.",
                    "免 Root 获取 ADB 级权限（uid=2000），支持安装 APK、查看日志与访问 Android/data。",
                    "免 Root 取得 ADB 級權限（uid=2000），支援安裝 APK、檢視日誌與存取 Android/data。",
                    "Права уровня ADB (uid=2000) без Root для установки APK, логов и доступа к Android/data.");
        }
        return "";
    }

    public static String statusGranted(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Granted",
                "Concedido",
                "ممنوح",
                "已授予",
                "已授予",
                "Выдано");
    }

    public static String statusNotGranted(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Not granted",
                "No concedido",
                "غير ممنوح",
                "未授予",
                "未授予",
                "Не выдано");
    }

    public static String statusChecking(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Checking…",
                "Comprobando…",
                "جارٍ الفحص…",
                "检测中…",
                "偵測中…",
                "Проверка…");
    }

    public static String btnGrant(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Grant",
                "Conceder",
                "منح",
                "授予",
                "授予",
                "Выдать");
    }

    public static String btnGranted(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "✓ Granted",
                "✓ Listo",
                "✓ ممنوح",
                "✓ 已授予",
                "✓ 已授予",
                "✓ Выдано");
    }

    public static String btnGrantAll(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Grant All Available Permissions",
                "Conceder todos los permisos",
                "منح جميع الأذونات المتاحة",
                "一键授予可用权限",
                "一鍵授予可用權限",
                "Выдать все доступные разрешения");
    }

    public static String btnAllStandardGranted(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "All Standard Permissions Granted",
                "Permisos estándar concedidos",
                "تم منح جميع الأذونات الأساسية",
                "所有常规权限已授予",
                "所有常規權限已授予",
                "Все стандартные разрешения выданы");
    }

    public static String btnOpenSystemSettings(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Open System App Settings",
                "Abrir ajustes del sistema",
                "فتح إعدادات التطبيق في النظام",
                "打开系统应用详情设置",
                "開啟系統應用程式詳情設定",
                "Открыть системные настройки приложения");
    }

    public static String btnEnterApp(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Enter Antigravity",
                "Entrar a Antigravity",
                "الدخول إلى Antigravity",
                "进入软件",
                "進入軟體",
                "Войти в приложение");
    }

    public static String btnDone(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Done",
                "Listo",
                "تم",
                "完成",
                "完成",
                "Готово");
    }

    public static String langDialogTitle(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "App Language",
                "Idioma de la aplicación",
                "لغة التطبيق",
                "应用语言",
                "應用程式語言",
                "Язык приложения");
    }

    public static String langAutoLabel(Context ctx) {
        return AppLanguageManager.tr(ctx,
                "Auto (System)",
                "Automático (Sistema)",
                "تلقائي (النظام)",
                "自动（跟随系统）",
                "自動（跟隨系統）",
                "Авто (система)");
    }

    public static String currentLangBadge(Context ctx) {
        String resolved = AppLanguageManager.resolveLanguage(ctx);
        if ("zh-cn".equals(resolved)) return "简体中文";
        if ("zh-tw".equals(resolved)) return "繁體中文";
        if ("es".equals(resolved)) return "Español";
        if ("ru".equals(resolved)) return "Русский";
        if ("ar".equals(resolved)) return "العربية";
        return "English";
    }
}
