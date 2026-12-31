/**
 * core/permissions-bridge.js - mounts the "Permissions" settings section
 * inside Settings -> Application (#agy-settings-permissions-section) beneath
 * #agy-settings-power-section, backed by com.agy.ui.permissions.AppPermissionManager.
 *
 * Uses data-no-i18n="0" (preserving Arabic RTL while avoiding redundant WeakMap
 * DOM rewrites) and provides native 6-language copy (EN, ES, AR, ZH-CN, ZH-TW, RU).
 */

var PERM_ORDER = [
  'storage',
  'notifications',
  'battery',
  'install_packages',
  'microphone',
  'camera',
  'root',
  'shizuku'
];

var PERM_UI_TEXT = {
  en: {
    sectionTitle: 'Permissions',
    overviewTitle: 'App Permissions & Privileges',
    overviewDesc: 'Grant or review Android storage, background, notification, media, and elevated shell permissions anytime.',
    grantAll: 'Grant All',
    allStandardDone: 'Standard Granted',
    openGuide: 'Permission Guide',
    systemSettings: 'System Settings',
    grant: 'Grant',
    granted: '✓ Granted',
    checking: 'Checking…',
    shellRoot: 'Shell: Root',
    shellShizuku: 'Shell: Shizuku',
    shellStandard: 'Shell: Standard',
    items: {
      storage: ['All Files Access', 'Read and edit projects, repositories, and files in shared device storage.'],
      notifications: ['Notifications', 'Keep the local engine service visible and receive agent alerts and update notices.'],
      battery: ['Unrestricted Background', 'Prevent Android from freezing the local engine or killing background agent tasks.'],
      install_packages: ['Install Unknown Apps', 'Allow seamless in-app OTA updates and installing APKs built on this device.'],
      microphone: ['Microphone', 'Enable Live Voice Mode and voice dictation in chat.'],
      camera: ['Camera', 'Capture photos or control the device flashlight when requested.'],
      root: ['Root Access (su)', 'Magisk / KernelSU / APatch: highest shell privilege for system diagnostics and silent updates.'],
      shizuku: ['Shizuku / Sui', 'ADB-level shell (uid=2000) without Root for APK installs, logs, and Android/data access.']
    }
  },
  es: {
    sectionTitle: 'Permisos',
    overviewTitle: 'Permisos y privilegios',
    overviewDesc: 'Concede o revisa en cualquier momento los permisos de almacenamiento, segundo plano, notificaciones, multimedia y shell.',
    grantAll: 'Conceder todos',
    allStandardDone: 'Estándar listos',
    openGuide: 'Guía de permisos',
    systemSettings: 'Ajustes del sistema',
    grant: 'Conceder',
    granted: '✓ Listo',
    checking: 'Comprobando…',
    shellRoot: 'Shell: Root',
    shellShizuku: 'Shell: Shizuku',
    shellStandard: 'Shell: Estándar',
    items: {
      storage: ['Acceso a todos los archivos', 'Leer y editar proyectos, repositorios y archivos en el almacenamiento compartido.'],
      notifications: ['Notificaciones', 'Mantener visible el servicio local y recibir alertas del agente y avisos de actualización.'],
      battery: ['Sin optimización de batería', 'Evitar que Android congele el motor local o cierre tareas del agente en segundo plano.'],
      install_packages: ['Instalar apps desconocidas', 'Permitir actualizaciones OTA dentro de la app e instalar APKs compilados aquí.'],
      microphone: ['Micrófono', 'Activar el modo de voz en vivo y el dictado por voz en el chat.'],
      camera: ['Cámara', 'Capturar fotos o controlar la linterna del dispositivo cuando se solicite.'],
      root: ['Acceso Root (su)', 'Magisk / KernelSU / APatch: máximo privilegio de shell para diagnóstico y actualizaciones silenciosas.'],
      shizuku: ['Shizuku / Sui', 'Shell nivel ADB (uid=2000) sin Root para instalar APKs, ver logs y acceder a Android/data.']
    }
  },
  ru: {
    sectionTitle: 'Разрешения',
    overviewTitle: 'Разрешения и привилегии',
    overviewDesc: 'Управляйте правами доступа к файлам, фоновой работе, уведомлениям, медиа и привилегированной оболочке в любое время.',
    grantAll: 'Выдать все',
    allStandardDone: 'Основные выданы',
    openGuide: 'Экран разрешений',
    systemSettings: 'Системные настройки',
    grant: 'Выдать',
    granted: '✓ Выдано',
    checking: 'Проверка…',
    shellRoot: 'Режим: Root',
    shellShizuku: 'Режим: Shizuku',
    shellStandard: 'Режим: Обычный',
    items: {
      storage: ['Доступ ко всем файлам', 'Чтение и редактирование проектов, репозиториев и файлов в общей памяти.'],
      notifications: ['Уведомления', 'Отображение фоновой службы движка, оповещений агента и уведомлений об обновлениях.'],
      battery: ['Работа без ограничений батареи', 'Защита локального движка и фоновых задач агента от принудительной остановки системой.'],
      install_packages: ['Установка неизвестных приложений', 'Обновление приложения внутри него и установка собранных APK-файлов.'],
      microphone: ['Микрофон', 'Голосовой режим в реальном времени и голосовой ввод в чате.'],
      camera: ['Камера', 'Съёмка фото и управление фонариком устройства по запросу.'],
      root: ['Root-доступ (su)', 'Magisk / KernelSU / APatch: максимальные права для системных задач и тихих обновлений.'],
      shizuku: ['Shizuku / Sui', 'Права уровня ADB (uid=2000) без Root для установки APK, логов и доступа к Android/data.']
    }
  },
  ar: {
    sectionTitle: 'الأذونات',
    overviewTitle: 'أذونات وصلاحيات التطبيق',
    overviewDesc: 'امنح أو راجع أذونات التخزين، الخلفية، الإشعارات، الوسائط وصلاحيات الشل المتقدمة في أي وقت.',
    grantAll: 'منح الكل',
    allStandardDone: 'الأساسية ممنوحة',
    openGuide: 'صفحة الأذونات',
    systemSettings: 'إعدادات النظام',
    grant: 'منح',
    granted: '✓ ممنوح',
    checking: 'جارٍ الفحص…',
    shellRoot: 'الوضع: Root',
    shellShizuku: 'الوضع: Shizuku',
    shellStandard: 'الوضع: قياسي',
    items: {
      storage: ['الوصول إلى جميع الملفات', 'قراءة وتعديل المشاريع والمستودعات والملفات في وحدة التخزين المشتركة.'],
      notifications: ['الإشعارات', 'إبقاء خدمة المحرك المحلي مرئية واستقبال تنبيهات الوكيل وإشعارات التحديث.'],
      battery: ['تجاهل تحسين البطارية', 'منع Android من تجميد المحرك المحلي أو إيقاف مهام الوكيل في الخلفية.'],
      install_packages: ['تثبيت التطبيقات غير المعروفة', 'السماح بالتحديثات المباشرة داخل التطبيق وتثبيت ملفات APK المبنية محليًا.'],
      microphone: ['الميكروفون', 'تفعيل وضع الصوت المباشر والإملاء الصوتي في المحادثة.'],
      camera: ['الكاميرا', 'التقاط الصور أو التحكم في مصباح الجهاز عند الطلب.'],
      root: ['صلاحية Root (su)', 'Magisk / KernelSU / APatch: أعلى صلاحيات الشل للتشخيص والتحديث الصامت.'],
      shizuku: ['Shizuku / Sui', 'صلاحية ADB (uid=2000) بدون Root لتثبيت APK وقراءة السجلات والوصول إلى Android/data.']
    }
  },
  'zh-cn': {
    sectionTitle: '权限管理',
    overviewTitle: '应用权限与提权状态',
    overviewDesc: '随时查看并授予本地文件访问、后台保活、通知、语音媒体以及 Root / Shizuku 高级权限。',
    grantAll: '一键授予',
    allStandardDone: '常规权限已授予',
    openGuide: '权限引导页',
    systemSettings: '系统设置',
    grant: '授予',
    granted: '✓ 已授予',
    checking: '检测中…',
    shellRoot: '提权：Root',
    shellShizuku: '提权：Shizuku',
    shellStandard: '提权：标准模式',
    items: {
      storage: ['所有文件访问权限', '读取和编辑共享存储中的项目、代码仓库与本地文件。'],
      notifications: ['通知权限', '保持本地引擎前台服务通知，接收代理提醒与版本更新推送。'],
      battery: ['忽略电池优化', '防止系统在后台冻结本地引擎或查杀定时守护任务。'],
      install_packages: ['安装未知应用', '支持应用内一键更新升级，以及安装本地编译生成的 APK。'],
      microphone: ['麦克风权限', '用于实时语音模式与聊天语音听写输入。'],
      camera: ['相机权限', '用于拍照上传视觉素材或控制设备手电筒。'],
      root: ['Root 超级用户权限 (su)', 'Magisk / KernelSU / APatch：最高级 Shell 权限，支持深度系统操作与静默更新。'],
      shizuku: ['Shizuku / Sui 权限', '免 Root 获取 ADB 级权限（uid=2000），支持安装 APK、查看日志与访问 Android/data。']
    }
  },
  'zh-tw': {
    sectionTitle: '權限管理',
    overviewTitle: '應用程式權限與提權狀態',
    overviewDesc: '隨時檢視並授予本機檔案存取、背景保活、通知、語音媒體以及 Root / Shizuku 進階權限。',
    grantAll: '一鍵授予',
    allStandardDone: '常規權限已授予',
    openGuide: '權限引導頁',
    systemSettings: '系統設定',
    grant: '授予',
    granted: '✓ 已授予',
    checking: '偵測中…',
    shellRoot: '提權：Root',
    shellShizuku: '提權：Shizuku',
    shellStandard: '提權：標準模式',
    items: {
      storage: ['所有檔案存取權限', '讀取與編輯共享儲存空間中的專案、程式碼倉庫與本機檔案。'],
      notifications: ['通知權限', '維持本機引擎前景服務通知，接收代理提醒與版本更新通知。'],
      battery: ['忽略電池最佳化', '防止系統在背景凍結本機引擎或中止定時守護任務。'],
      install_packages: ['安裝未知應用程式', '支援應用內一鍵更新升級，以及安裝本機編譯產生的 APK。'],
      microphone: ['麥克風權限', '用於即時語音模式與聊天語音聽寫輸入。'],
      camera: ['相機權限', '用於拍照上傳視覺素材或控制裝置手電筒。'],
      root: ['Root 超級使用者權限 (su)', 'Magisk / KernelSU / APatch：最高級 Shell 權限，支援深度系統操作與靜默更新。'],
      shizuku: ['Shizuku / Sui 權限', '免 Root 取得 ADB 級權限（uid=2000），支援安裝 APK、檢視日誌與存取 Android/data。']
    }
  }
};

var lastPermissionsState = {
  grantedCount: 0,
  totalCount: 8,
  standardGrantedCount: 0,
  standardTotalCount: 6,
  privilegeMode: 'standard',
  items: []
};

function getPermissionsCopy() {
  var lang = 'en';
  try {
    if (window.__agUiI18n && typeof window.__agUiI18n.getResolvedLang === 'function') {
      lang = window.__agUiI18n.getResolvedLang() || 'en';
    } else if (typeof window.__AG_RESOLVED_LANG__ === 'string' && window.__AG_RESOLVED_LANG__) {
      lang = window.__AG_RESOLVED_LANG__;
    } else if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      lang = window.Android.getResolvedAppLanguage() || 'en';
    }
  } catch (e) {}
  return PERM_UI_TEXT[lang] || PERM_UI_TEXT.en;
}

function setPermRawText(el, text) {
  if (el && el.textContent !== text) {
    el.textContent = text;
  }
}

function readNativePermissionsState() {
  try {
    if (window.Android && typeof window.Android.getPermissionsStateJson === 'function') {
      var raw = window.Android.getPermissionsStateJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object' && Array.isArray(parsed.items)) {
          lastPermissionsState = parsed;
        }
      }
    }
  } catch (e) {
    warn('permissions.getState', e);
  }
  return lastPermissionsState;
}

function createPermissionItemRow(id) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';

  var left = document.createElement('div');
  left.className = 'flex-1 min-w-[160px] flex flex-col gap-0.5';

  var titleEl = document.createElement('span');
  titleEl.id = 'agy-perm-title-' + id;

  var descEl = document.createElement('span');
  descEl.id = 'agy-perm-desc-' + id;
  descEl.className = 'text-xs text-muted-foreground';

  left.appendChild(titleEl);
  left.appendChild(descEl);

  var right = document.createElement('div');
  right.className = 'shrink-0';

  var btn = document.createElement('button');
  btn.id = 'agy-perm-btn-' + id;
  btn.type = 'button';
  btn.setAttribute('data-testid', 'agy-perm-btn-' + id);
  btn.addEventListener('click', function() {
    try {
      if (window.Android && typeof window.Android.requestPermission === 'function') {
        window.Android.requestPermission(id);
      }
    } catch (e) {
      warn('permissions.request.' + id, e);
    }
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsPermissionsSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var powerSec = document.getElementById('agy-settings-power-section');
  var toolbarSec = document.getElementById('agy-settings-toolbar-section');
  var backupSec = document.getElementById('agy-settings-backup-section');
  var sec = document.getElementById('agy-settings-permissions-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-permissions-section';
    sec.setAttribute('data-no-i18n', '0');
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-permissions-h3';
    h3.className = 'm-0 font-medium';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    // Top overview & quick action bar
    var topRow = document.createElement('div');
    topRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2.5';

    var topInfo = document.createElement('div');
    topInfo.className = 'flex flex-col gap-0.5';

    var titleLine = document.createElement('div');
    titleLine.className = 'flex items-center gap-1.5 flex-wrap';

    var overTitle = document.createElement('span');
    overTitle.id = 'agy-perm-overview-title';

    var countBadge = document.createElement('span');
    countBadge.id = 'agy-perm-count-badge';
    countBadge.className = 'text-[10px] font-semibold leading-none bg-secondary text-secondary-foreground px-1.5 py-0.5 rounded-full select-none border border-border';

    var privBadge = document.createElement('span');
    privBadge.id = 'agy-perm-priv-badge';
    privBadge.className = 'text-[10px] font-semibold leading-none px-1.5 py-0.5 rounded-full select-none';

    titleLine.appendChild(overTitle);
    titleLine.appendChild(countBadge);
    titleLine.appendChild(privBadge);

    var overDesc = document.createElement('span');
    overDesc.id = 'agy-perm-overview-desc';
    overDesc.className = 'text-sm text-muted-foreground';

    topInfo.appendChild(titleLine);
    topInfo.appendChild(overDesc);

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center gap-2 flex-wrap';

    var grantAllBtn = document.createElement('button');
    grantAllBtn.id = 'agy-perm-grant-all-btn';
    grantAllBtn.type = 'button';
    grantAllBtn.setAttribute('data-testid', 'agy-perm-grant-all-btn');
    grantAllBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.requestAllPermissions === 'function') {
          window.Android.requestAllPermissions();
        }
      } catch (e) {
        warn('permissions.grantAll', e);
      }
    });

    var guideBtn = document.createElement('button');
    guideBtn.id = 'agy-perm-open-guide-btn';
    guideBtn.type = 'button';
    guideBtn.setAttribute('data-testid', 'agy-perm-open-guide-btn');
    guideBtn.className = 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-secondary text-secondary-foreground hover:text-foreground border-none cursor-pointer';
    guideBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.openPermissionSetup === 'function') {
          window.Android.openPermissionSetup();
        }
      } catch (e) {
        warn('permissions.openGuide', e);
      }
    });

    var sysBtn = document.createElement('button');
    sysBtn.id = 'agy-perm-sys-settings-btn';
    sysBtn.type = 'button';
    sysBtn.setAttribute('data-testid', 'agy-perm-sys-settings-btn');
    sysBtn.className = 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-secondary text-secondary-foreground hover:text-foreground border-none cursor-pointer';
    sysBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.openAppSettings === 'function') {
          window.Android.openAppSettings();
        }
      } catch (e) {
        warn('permissions.openAppSettings', e);
      }
    });

    btnGroup.appendChild(grantAllBtn);
    btnGroup.appendChild(guideBtn);
    btnGroup.appendChild(sysBtn);
    topRow.appendChild(topInfo);
    topRow.appendChild(btnGroup);
    card.appendChild(topRow);

    for (var i = 0; i < PERM_ORDER.length; i++) {
      card.appendChild(createPermissionItemRow(PERM_ORDER[i]));
    }

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (powerSec && powerSec.parentElement === container)
    ? powerSec
    : ((toolbarSec && toolbarSec.parentElement === container)
      ? toolbarSec
      : ((backupSec && backupSec.parentElement === container) ? backupSec : null));
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = readNativePermissionsState();
  var copy = getPermissionsCopy();
  var light = typeof isLightThemeActive === 'function' ? isLightThemeActive() : false;

  setPermRawText(document.getElementById('agy-settings-permissions-h3'), copy.sectionTitle);
  setPermRawText(document.getElementById('agy-perm-overview-title'), copy.overviewTitle);
  setPermRawText(document.getElementById('agy-perm-overview-desc'), copy.overviewDesc);
  setPermRawText(document.getElementById('agy-perm-count-badge'), (Number(st.grantedCount) || 0) + ' / ' + (Number(st.totalCount) || 8));

  var privBadgeEl = document.getElementById('agy-perm-priv-badge');
  if (privBadgeEl) {
    var mode = st.privilegeMode || 'standard';
    var privTxt = mode === 'root' ? copy.shellRoot : (mode === 'shizuku' ? copy.shellShizuku : copy.shellStandard);
    setPermRawText(privBadgeEl, privTxt);
    var elevated = mode === 'root' || mode === 'shizuku';
    setCssIfChanged(privBadgeEl, elevated
      ? (light
        ? 'background:color-mix(in srgb,var(--success) 16%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 38%,transparent);'
        : 'background:color-mix(in srgb,var(--success) 16%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 38%,transparent);')
      : (light
        ? 'background:var(--muted);color:var(--muted-foreground);border:1px solid var(--border);'
        : 'background:var(--muted);color:var(--muted-foreground);border:1px solid var(--border);'));
  }

  var allStdDone = (Number(st.standardGrantedCount) || 0) >= (Number(st.standardTotalCount) || 6);
  var grantAllEl = document.getElementById('agy-perm-grant-all-btn');
  if (grantAllEl) {
    setPermRawText(grantAllEl, allStdDone ? copy.allStandardDone : copy.grantAll);
    if (allStdDone) {
      setClassIfChanged(grantAllEl, 'h-8 px-2.5 rounded-lg text-base gap-1.5 cursor-pointer');
      setCssIfChanged(grantAllEl, light
        ? 'background:color-mix(in srgb,var(--success) 14%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 35%,transparent);'
        : 'background:color-mix(in srgb,var(--success) 14%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 35%,transparent);');
    } else {
      setClassIfChanged(grantAllEl, 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-primary text-primary-foreground hover:opacity-90 shadow-sm border-none cursor-pointer');
      setCssIfChanged(grantAllEl, '');
    }
  }
  setPermRawText(document.getElementById('agy-perm-open-guide-btn'), copy.openGuide);
  setPermRawText(document.getElementById('agy-perm-sys-settings-btn'), copy.systemSettings);

  var itemMap = {};
  if (Array.isArray(st.items)) {
    for (var j = 0; j < st.items.length; j++) {
      if (st.items[j] && st.items[j].id) {
        itemMap[st.items[j].id] = st.items[j];
      }
    }
  }

  for (var k = 0; k < PERM_ORDER.length; k++) {
    var id = PERM_ORDER[k];
    var pair = (copy.items && copy.items[id]) || [id, ''];
    setPermRawText(document.getElementById('agy-perm-title-' + id), pair[0]);
    setPermRawText(document.getElementById('agy-perm-desc-' + id), pair[1]);

    var btnEl = document.getElementById('agy-perm-btn-' + id);
    if (!btnEl) continue;
    var info = itemMap[id] || { granted: false, busy: false };

    if (info.busy) {
      if (btnEl.disabled !== true) btnEl.disabled = true;
      setPermRawText(btnEl, copy.checking);
      setClassIfChanged(btnEl, 'h-8 px-2.5 rounded-lg text-base gap-1.5 cursor-default');
      setCssIfChanged(btnEl, light
        ? 'background:color-mix(in srgb,var(--primary) 14%,transparent);color:var(--primary);border:1px solid color-mix(in srgb,var(--primary) 35%,transparent);min-width:74px;'
        : 'background:color-mix(in srgb,var(--primary) 14%,transparent);color:var(--primary);border:1px solid color-mix(in srgb,var(--primary) 35%,transparent);min-width:74px;');
    } else if (info.granted) {
      if (btnEl.disabled !== true) btnEl.disabled = true;
      setPermRawText(btnEl, copy.granted);
      setClassIfChanged(btnEl, 'h-8 px-2.5 rounded-lg text-base gap-1.5 cursor-default');
      setCssIfChanged(btnEl, light
        ? 'background:color-mix(in srgb,var(--success) 14%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 35%,transparent);min-width:74px;'
        : 'background:color-mix(in srgb,var(--success) 14%,transparent);color:var(--success);border:1px solid color-mix(in srgb,var(--success) 35%,transparent);min-width:74px;');
    } else {
      if (btnEl.disabled !== false) btnEl.disabled = false;
      setPermRawText(btnEl, copy.grant);
      setClassIfChanged(btnEl, 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-primary text-primary-foreground hover:opacity-90 shadow-sm border-none cursor-pointer');
      setCssIfChanged(btnEl, 'min-width:74px;');
    }
  }
}

readNativePermissionsState();

window.__agOnPermissionsStateChanged = function(nextState) {
  try {
    var parsed = typeof nextState === 'string' ? JSON.parse(nextState) : nextState;
    if (parsed && typeof parsed === 'object' && Array.isArray(parsed.items)) {
      lastPermissionsState = parsed;
    } else {
      readNativePermissionsState();
    }
    scheduleUpdaterDomSync();
  } catch (e) {
    warn('permissions.onStateChanged', e);
  }
};

if (typeof window !== 'undefined') {
  window.addEventListener('agy:lang-changed', function() {
    scheduleUpdaterDomSync();
  });
}
