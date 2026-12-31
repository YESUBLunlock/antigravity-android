/**
 * core/custom-api-bridge.js - provider settings in Settings -> Models.
 * Each provider has its own endpoint, credentials and model list.
 */

function customApiLang() {
  try {
    var l = (window.__agUiI18n && window.__agUiI18n.getResolvedLang && window.__agUiI18n.getResolvedLang()) || window.__AG_RESOLVED_LANG__ || window.__AG_LANG__ || (navigator && navigator.language) || 'en';
    l = String(l).toLowerCase();
    if (l.indexOf('zh-tw') === 0 || l.indexOf('zh-hk') === 0 || l.indexOf('zh-hant') === 0) return 'zh-TW';
    if (l.indexOf('zh') === 0) return 'zh-CN';
  } catch (e) {}
  return 'en';
}

function customApiT(en, zhCn, zhTw) {
  var l = customApiLang();
  if (l === 'zh-TW') return zhTw || zhCn || en;
  if (l === 'zh-CN') return zhCn || en;
  return en;
}

var chatGptBaseUrl = 'https://api.openai.com/v1';
var customApiSelectedId = '';
var customApiDraft = null;
var customApiFetchTimer = null;
var customApiFetchRequestId = '';

function normalizeCustomProvider(p) {
  if (!p || typeof p !== 'object') return null;
  return {
    id: String(p.id || ''), name: String(p.name || ''), enabled: !!p.enabled,
    protocol: String(p.protocol || 'auto'), resolvedProtocol: String(p.resolvedProtocol || ''),
    baseUrl: p.protocol === 'chatgpt' ? chatGptBaseUrl : String(p.baseUrl || ''),
    hasApiKey: p.protocol !== 'chatgpt' && !!p.hasApiKey,
    modelOverride: String(p.modelOverride || ''), thinkingLevel: String(p.thinkingLevel || 'auto'),
    orchestratorModel: String(p.orchestratorModel || ''), executorModel: String(p.executorModel || ''),
    executorSource: p.executorSource === 'native' ? 'native' : 'custom', nativeExecutorId: String(p.nativeExecutorId || ''),
    catalog: Array.isArray(p.catalog) ? p.catalog.map(String).filter(Boolean) : []
  };
}

function readNativeCustomApiSettings() {
  var fallback = { providers: [], proxyActive: false, enabled: false };
  try {
    if (window.Android && typeof window.Android.getCustomApiSettingsJson === 'function') {
      var raw = window.Android.getCustomApiSettingsJson();
      var parsed = raw && typeof raw === 'string' ? JSON.parse(raw) : raw;
      if (parsed && typeof parsed === 'object') {
        var providers = [];
        if (Array.isArray(parsed.providers)) {
          for (var i = 0; i < parsed.providers.length; i++) {
            var p = normalizeCustomProvider(parsed.providers[i]);
            if (p && p.id && p.baseUrl) providers.push(p);
          }
        } else if (parsed.baseUrl) {
          providers.push(normalizeCustomProvider({ id: 'legacy', enabled: parsed.enabled, protocol: parsed.protocol, baseUrl: parsed.baseUrl, hasApiKey: !!parsed.hasApiKey, modelOverride: parsed.modelOverride, thinkingLevel: parsed.thinkingLevel, orchestratorModel: parsed.orchestratorModel, executorModel: parsed.executorModel, catalog: parsed.catalog }));
        }
        return { providers: providers, proxyActive: !!parsed.proxyActive, enabled: !!parsed.enabled };
      }
    }
  } catch (e) { warn('customApi.getSettings', e); }
  return fallback;
}

function cloneCustomProvider(p) {
  return p ? JSON.parse(JSON.stringify(p)) : null;
}

function styleCustomApiSwitch(btn, on) {
  if (!btn) return;
  btn.setAttribute('aria-checked', on ? 'true' : 'false');
  btn.style.cssText = 'position:relative;display:inline-flex;align-items:center;width:44px;height:24px;border-radius:9999px;border:none;padding:0;cursor:pointer;flex-shrink:0;transition:background-color 200ms ease;background-color:'
    + (on ? 'var(--primary)' : 'var(--secondary)') + ';';
  var thumb = btn.firstChild;
  if (thumb && thumb.style) {
    thumb.style.cssText = 'display:block;width:16px;height:16px;border-radius:9999px;background:#ffffff;box-shadow:0 1px 2px rgba(0,0,0,0.28);transition:transform 200ms ease;transform:translateX('
      + (on ? '24px' : '4px') + ');';
  }
}

function protectCustomApiInput(el, sec) {
  if (!el || !sec) return;
  el.addEventListener('focus', function() { sec.setAttribute('data-focused', '1'); });
  el.addEventListener('blur', function() {
    setTimeout(function() {
      var active = document.activeElement;
      if (!active || !sec.contains(active)) sec.setAttribute('data-focused', '0');
    }, 120);
  });
}

function findModelsSettingsMount() {
  if (typeof document === 'undefined') return null;
  return document.getElementById('agy-models-custom-api-anchor');
}

function makeBtn(text, primary, id) {
  var b = document.createElement('button');
  b.type = 'button';
  b.textContent = text;
  if (id) b.id = id;
  b.className = primary
    ? 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-primary text-primary-foreground hover:opacity-90 shadow-sm border-none cursor-pointer'
    : 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-secondary text-secondary-foreground hover:text-foreground border-none cursor-pointer';
  return b;
}

function makeFieldRow(sec, labelText, noteId) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
  var label = document.createElement('span');
  label.textContent = labelText;
  row.appendChild(label);
  return { row: row, label: label };
}

function fillModelSelect(selectEl, models, currentValue) {
  if (!selectEl) return;
  selectEl.textContent = '';
  var placeholder = document.createElement('option');
  placeholder.value = '';
  placeholder.textContent = customApiT('Select fetched model', '从已获取模型中选择', '從已取得模型中選擇');
  selectEl.appendChild(placeholder);
  models.forEach(function(id) {
    var option = document.createElement('option');
    option.value = id;
    var names = customApiDraft && customApiDraft.displayNames;
    option.textContent = names && typeof names[id] === 'string' ? names[id] : id;
    selectEl.appendChild(option);
  });
  selectEl.value = models.indexOf(currentValue) >= 0 ? currentValue : '';
}

function syncAllModelSelects(models) {
  ['model', 'planner', 'executor'].forEach(function(role) {
    var id = 'agy-custom-api-provider-' + role;
    var input = document.getElementById(id);
    fillModelSelect(document.getElementById(id + '-select'), models, input ? input.value : '');
  });
}

function cancelProviderFetch(clearCatalog) {
  if (customApiFetchTimer) clearInterval(customApiFetchTimer);
  customApiFetchTimer = null;
  customApiFetchRequestId = '';
  var btn = document.getElementById('agy-custom-api-provider-fetch-btn');
  if (btn && btn.disabled) {
    btn.disabled = false;
    btn.textContent = customApiT('Fetch models', '获取模型', '取得模型');
  }
  if (!clearCatalog || !customApiDraft) return;
  customApiDraft.catalog = [];
  customApiDraft.displayNames = null;
  syncAllModelSelects([]);
  var note = document.getElementById('agy-custom-api-model-desc');
  if (note) note.textContent = '';
}

function refreshNativeExecutors() {
  var select = document.getElementById('agy-custom-api-native-executor');
  if (!select || !customApiDraft) return;
  var choices = window.__agyNativeExecutors || [];
  var current = customApiDraft.nativeExecutorId;
  select.textContent = '';
  function add(id, name, disabled) {
    var option = document.createElement('option');
    option.value = id;
    option.textContent = name;
    option.disabled = !!disabled;
    option.selected = id === current;
    select.appendChild(option);
  }
  add('', choices.length ? customApiT('Use Orchestrator settings', '跟随编排器设置', '跟隨編排器設定')
    : customApiT('No built-in executors available', '暂无可用的内置执行模型', '暫無可用的內建執行模型'));
  choices.forEach(function(m) { add(m.id, m.label); });
  if (current && !choices.some(function(m) { return current === m.id; })) {
    add(current, current + customApiT(' (unavailable)', '（不可用）', '（無法使用）'), true);
  }
  select.value = current;
}
window.addEventListener('agy-native-executors', refreshNativeExecutors);

function currentEditorProvider(draft) {
  var el = function(id) { return document.getElementById(id); };
  var baseUrl = el('agy-custom-api-provider-base-url');
  var protocol = el('agy-custom-api-provider-protocol')?.value || draft.protocol;
  var chatGpt = protocol === 'chatgpt';
  var keyEl = chatGpt ? null : el('agy-custom-api-provider-key');
  return {
    id: draft ? draft.id : '', name: el('agy-custom-api-provider-name') ? el('agy-custom-api-provider-name').value.trim() : '',
    enabled: el('agy-custom-api-provider-enabled') ? el('agy-custom-api-provider-enabled').getAttribute('aria-checked') === 'true' : !!(draft && draft.enabled),
    protocol: protocol, baseUrl: chatGpt ? chatGptBaseUrl : (baseUrl ? baseUrl.value.trim() : ''),
    apiKey: keyEl ? keyEl.value : undefined,
    keepExistingApiKey: !!(draft && draft.hasApiKey && keyEl && keyEl.value === ''),
    clearApiKey: chatGpt || !!draft.clearApiKey || !!(keyEl && keyEl.getAttribute('data-clear') === '1'),
    modelOverride: el('agy-custom-api-provider-model') ? el('agy-custom-api-provider-model').value.trim() : '',
    thinkingLevel: el('agy-custom-api-provider-thinking') ? el('agy-custom-api-provider-thinking').value : 'auto',
    orchestratorModel: el('agy-custom-api-provider-planner') ? el('agy-custom-api-provider-planner').value.trim() : '',
    executorModel: el('agy-custom-api-provider-executor') ? el('agy-custom-api-provider-executor').value.trim() : '',
    executorSource: draft.executorSource, nativeExecutorId: draft.nativeExecutorId,
    catalog: draft && draft.catalog ? draft.catalog.slice() : []
  };
}

function syncDraftField(draft, field, value) {
  if (!draft) return;
  if (field === 'enabled') draft.enabled = !!value;
  else if (field === 'catalog') return;
  else draft[field] = value;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec) sec.setAttribute('data-dirty', '1');
}

function saveSelectedProvider(relaunchAfter) {
  var sec = document.getElementById('agy-settings-custom-api-section');
  var note = document.getElementById('agy-custom-api-note');
  var draft = customApiDraft;
  if (!draft || !window.Android || typeof window.Android.saveCustomApiProvider !== 'function') return;
  var value = currentEditorProvider(draft);
  if (!value.baseUrl) {
    if (note) note.textContent = customApiT('Enter a URL.', '请填写地址。', '請填寫位址。');
    return;
  }
  var payload = {
    id: value.id, name: value.name, enabled: value.enabled, protocol: value.protocol, baseUrl: value.baseUrl,
    apiKey: value.apiKey, keepExistingApiKey: value.keepExistingApiKey, clearApiKey: value.clearApiKey,
    modelOverride: value.modelOverride, thinkingLevel: value.thinkingLevel,
    orchestratorModel: value.orchestratorModel, executorModel: value.executorModel,
    executorSource: value.executorSource, nativeExecutorId: value.nativeExecutorId,
    catalog: value.catalog
  };
  var raw;
  try { raw = window.Android.saveCustomApiProvider(JSON.stringify(payload)); } catch (e) { warn('customApi.save', e); raw = '{"ok":false}'; }
  var parsed = null;
  try { parsed = raw && typeof raw === 'string' ? JSON.parse(raw) : raw; } catch (e) {}
  if (!parsed || !parsed.ok) {
    if (note) note.textContent = value.protocol === 'chatgpt' ? customApiT('Save failed.', '保存失败。', '儲存失敗。') : customApiT('Save failed. Check the URL and key.', '保存失败，请检查地址和密钥。', '儲存失敗，請檢查位址和金鑰。');
    return;
  }
  cancelProviderFetch();
  customApiSelectedId = String(parsed.id || value.id || '');
  customApiDraft = null;
  window.dispatchEvent(new Event('agy-custom-models'));
  if (sec) sec.setAttribute('data-dirty', '0');
  renderSettingsCustomApiSection(true);
  note = document.getElementById('agy-custom-api-note');
  if (relaunchAfter && window.Android && typeof window.Android.relaunchApp === 'function') {
    if (note) note.textContent = customApiT('Saved. Restarting…', '已保存，正在重启…', '已儲存，正在重啟…');
    setTimeout(function() { try { window.Android.relaunchApp(); } catch (e) {} }, 150);
  } else if (note) {
    note.textContent = customApiT('Saved.', '已保存。', '已儲存。');
  }
}

function selectProvider(id) {
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && sec.getAttribute('data-dirty') === '1' && customApiDraft) {
    if (!window.confirm(customApiT('Discard unsaved changes?', '放弃未保存的修改？', '放棄未儲存的修改？'))) return;
  }
  cancelProviderFetch();
  customApiSelectedId = id || '';
  customApiDraft = null;
  renderSettingsCustomApiSection(true);
}

function addProvider(protocol) {
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && sec.getAttribute('data-dirty') === '1' && customApiDraft) {
    if (!window.confirm(customApiT('Discard unsaved changes?', '放弃未保存的修改？', '放棄未儲存的修改？'))) return;
  }
  cancelProviderFetch();
  customApiSelectedId = '__new__';
  customApiDraft = normalizeCustomProvider({ id: '', name: '', enabled: true, executorSource: window.__agyNativeExecutors?.length ? 'native' : 'custom', protocol: 'auto', baseUrl: '', hasApiKey: false, modelOverride: '', thinkingLevel: 'auto', orchestratorModel: '', executorModel: '', catalog: [] });
  if (protocol === 'chatgpt') {
    customApiDraft.name = 'ChatGPT';
    customApiDraft.protocol = 'chatgpt';
    customApiDraft.baseUrl = chatGptBaseUrl;
  }
  renderSettingsCustomApiSection(true);
}

function fetchCurrentProviderModels() {
  var sec = document.getElementById('agy-settings-custom-api-section');
  var draft = customApiDraft;
  var note = document.getElementById('agy-custom-api-model-desc');
  var btn = document.getElementById('agy-custom-api-provider-fetch-btn');
  var value = currentEditorProvider(draft);
  if (!value.baseUrl || !window.Android || typeof window.Android.fetchCustomApiModels !== 'function') {
    if (note) note.textContent = customApiT('Enter a URL first.', '请先填写地址。', '請先填寫位址。');
    return;
  }
  var payload = { id: value.id, protocol: value.protocol, baseUrl: value.baseUrl, apiKey: value.apiKey, keepExistingApiKey: value.keepExistingApiKey, clearApiKey: value.clearApiKey };
  var requestId = '';
  try { requestId = String(window.Android.fetchCustomApiModels(JSON.stringify(payload)) || ''); } catch (e) { warn('customApi.fetch', e); }
  if (!requestId) return;
  customApiFetchRequestId = requestId;
  if (btn) { btn.disabled = true; btn.textContent = customApiT('Fetching…', '获取中…', '取得中…'); }
  if (note) note.textContent = customApiT('Fetching models…', '正在获取模型…', '正在取得模型…');
  if (customApiFetchTimer) clearInterval(customApiFetchTimer);
  var ticks = 0;
  customApiFetchTimer = setInterval(function() {
    ticks++;
    if (customApiFetchRequestId !== requestId) return;
    var now = currentEditorProvider(draft);
    if (draft !== customApiDraft || !sec.isConnected || now.baseUrl !== value.baseUrl || now.protocol !== value.protocol
        || now.apiKey !== value.apiKey || now.clearApiKey !== value.clearApiKey || now.keepExistingApiKey !== value.keepExistingApiKey) {
      cancelProviderFetch();
      return;
    }
    var raw = '';
    try { raw = window.Android.getCustomApiModelsJson(requestId); } catch (e) {}
    var res = null;
    try { res = raw && typeof raw === 'string' ? JSON.parse(raw) : raw; } catch (e) {}
    if (!res || res.fetching) {
      if (ticks > 80) {
        cancelProviderFetch();
        if (note) note.textContent = customApiT('Fetch timed out.', '获取超时。', '取得逾時。');
      }
      return;
    }
    cancelProviderFetch();
    var modelInput = document.getElementById('agy-custom-api-provider-model');
    var models = Array.isArray(res.models) ? res.models.map(String).filter(Boolean) : [];
    if (res.ok && models.length) {
      draft.catalog = models.slice();
      draft.displayNames = draft.protocol === 'chatgpt' ? res.displayNames : null;
      sec.setAttribute('data-dirty', '1');
      if (modelInput && !modelInput.value) draft.modelOverride = modelInput.value = models[0];
      syncAllModelSelects(models);
      if (note) note.textContent = customApiT(models.length + ' models loaded.', '已获取 ' + models.length + ' 个模型。', '已取得 ' + models.length + ' 個模型。');
    } else if (note) {
      note.textContent = customApiT('Fetch failed. You can enter a model ID manually.', '获取失败，可以手动输入模型 ID。', '取得失敗，可以手動輸入模型 ID。');
    }
  }, 250);
}

function addChatGptAccount(sec, body, fetchBtn) {
  var field = makeFieldRow(sec, customApiT('ChatGPT account · shared on this device', 'ChatGPT 账号 · 本机所有 ChatGPT 配置共用', 'ChatGPT 帳號 · 本機所有 ChatGPT 設定共用'));
  var info = document.createElement('span');
  info.className = 'text-sm text-muted-foreground';
  info.textContent = customApiT('Eligible requests use your ChatGPT plan or credits. Signing out affects all ChatGPT providers.', '符合条件的请求会使用你的 ChatGPT 套餐或点数。退出登录会影响所有 ChatGPT 配置。', '符合條件的請求會使用你的 ChatGPT 方案或點數。登出會影響所有 ChatGPT 設定。');
  var status = document.createElement('span');
  status.setAttribute('role', 'status');
  var action = makeBtn('', true, 'agy-custom-api-chatgpt-auth');
  var usage = document.createElement('a');
  usage.href = 'https://chatgpt.com/settings/usage';
  usage.target = '_blank';
  usage.rel = 'noopener noreferrer';
  usage.textContent = customApiT('Manage usage', '管理用量', '管理用量');
  var switchAccount = makeBtn(customApiT('Use another account or workspace', '使用其他账号或工作区', '使用其他帳號或工作區'), false, 'agy-chatgpt-switch');
  var help = document.createElement('span');
  help.className = 'text-sm text-muted-foreground';
  var browserDenied = makeBtn(customApiT('Workspace access denied in the browser?', '浏览器提示工作区拒绝？', '瀏覽器提示工作區拒絕？'), false, 'agy-chatgpt-browser-denied');
  field.row.append(info, status, action, switchAccount, browserDenied, help, usage);
  body.appendChild(field.row);

  var timer, nextOp;
  function update(op, reportedDenial) {
    clearTimeout(timer);
    if (!field.row.isConnected) return;
    if (op === 'logout') cancelProviderFetch(true);
    var result;
    try { result = JSON.parse(window.Android.chatGptAuth(op)); } catch (_) {}
    var state = result && result.state;
    var signedIn = state === 'signed_in';
    var pending = state === 'pending';
    var signingOut = pending && result.operation === 'logout';
    var loading = pending && result.operation === 'loading';
    var waiting = pending && !loading && !signingOut;
    action.disabled = signingOut || loading;
    var incomplete = !!(result && result.incompleteRegistration && (state === 'signed_out' || state === 'error'));
    var canSwitch = !!(result && result.hasRegistration && !result.incompleteRegistration && (state === 'signed_out' || state === 'error'));
    switchAccount.hidden = !canSwitch;
    switchAccount.style.display = switchAccount.hidden ? 'none' : '';
    browserDenied.hidden = !waiting;
    browserDenied.style.display = waiting ? '' : 'none';
    var denied = (reportedDenial && state === 'signed_out') ||
      (state === 'error' && result.error === '3p_login_workspace_scope_denied');
    var hint = '';
    if (denied) {
      hint = customApiT(
        'This app is restricted to workspace members. Use a member account or contact the app owner or OpenAI Support with the browser request ID.',
        '此应用仅限所属工作区成员使用。请使用成员账号，或携带浏览器中的请求 ID 联系应用所有者或 OpenAI 支持。',
        '此應用程式僅限所屬工作區成員使用。請使用成員帳號，或提供瀏覽器中的請求 ID 給應用程式擁有者或 OpenAI 支援。');
      if (!canSwitch && !incomplete) hint += customApiT(' This was a new sign-in. The app cannot grant access.',
        '本次为新授权，应用无法授予工作区权限。', '本次為新授權，應用程式無法授予工作區權限。');
    }
    if (incomplete) {
      hint += (hint ? ' ' : '') + customApiT(
        'The previous registration did not finish. Continue will register again — pick an account and workspace you belong to (for example, your personal workspace) in the browser.',
        '上次注册未完成，“继续”会重新发起注册，请在浏览器中选择你所属的账号和工作区（例如个人工作区）。',
        '上次註冊未完成，「繼續」會重新發起註冊，請在瀏覽器中選擇你所屬的帳號與工作區（例如個人工作區）。');
    } else if (canSwitch) {
      hint += customApiT(' Continue reuses the registered workspace. For a different one, choose “Use another account or workspace”.',
        '“继续”沿用原工作区。要重新选择，请点“使用其他账号或工作区”。',
        '「繼續」沿用原工作區。要重新選擇，請點「使用其他帳號或工作區」。');
    }
    if (help.textContent !== hint) help.textContent = hint;
    help.hidden = !hint;
    help.style.display = hint ? '' : 'none';
    if (op === 'logout') window.dispatchEvent(new Event('agy-custom-models'));
    nextOp = signedIn ? 'logout' : pending ? 'cancel' : 'login';
    fetchBtn.disabled = !signedIn;
    usage.style.display = signedIn ? '' : 'none';
    var message = signedIn ? customApiT('Using ChatGPT plan', '正在使用 ChatGPT 套餐', '正在使用 ChatGPT 方案')
      : pending ? customApiT('Waiting for browser sign-in…', '等待在浏览器中完成登录…', '等待在瀏覽器中完成登入…')
      : state === 'signed_out' ? customApiT('Signed out', '未登录', '未登入')
      : customApiT('ChatGPT sign-in failed. Try again.', 'ChatGPT 登录失败，请重试。', 'ChatGPT 登入失敗，請重試。');
    if (loading) message = customApiT('Checking account…', '正在检查账号…', '正在檢查帳號…');
    if (signingOut) message = customApiT('Signing out…', '正在退出登录…', '正在登出…');
    if (state === 'error' && result.error) {
      message = result.error.indexOf('Signed out locally') === 0
        ? customApiT(result.error, '已在本机退出，未能确认远端撤销。请在 ChatGPT 设置中断开连接。', '已在本機登出，未能確認遠端撤銷。請在 ChatGPT 設定中中斷連線。')
        : String(result.error);
    }
    if (denied) message = customApiT('Workspace authorization denied', '工作区拒绝了授权', '工作區拒絕了授權');
    if (signedIn && result.email) message += ' · ' + result.email;
    if (status.textContent !== message) status.textContent = message;
    var label = signedIn ? customApiT('Sign out', '退出登录', '登出')
      : pending ? customApiT('Cancel sign-in', '取消登录', '取消登入')
      : customApiT('Continue with ChatGPT', '使用 ChatGPT 继续', '使用 ChatGPT 繼續');
    if (signingOut || loading) label = message;
    if (action.textContent !== label) action.textContent = label;
    action.toggleAttribute('data-oai-siwc-button', nextOp === 'login');
    action.style.cssText = nextOp === 'login' ? 'background:#000;color:#fff;min-height:40px' : '';
    if (pending) timer = setTimeout(function() { update('status'); }, op === 'status' ? 300 : 1000);
    if (signedIn) {
      try {
        if (!localStorage.getItem('agy-chatgpt-plan-notice')) {
          localStorage.setItem('agy-chatgpt-plan-notice', '1');
          window.alert(info.textContent + '\n' + customApiT('Manage usage in ChatGPT settings.', '可在 ChatGPT 设置中管理用量。', '可在 ChatGPT 設定中管理用量。'));
        }
      } catch (_) {}
    }
  }
  browserDenied.addEventListener('click', function() { if (!browserDenied.hidden) update('cancel', true); });
  switchAccount.addEventListener('click', function() { if (!switchAccount.hidden) update('login_new'); });
  action.addEventListener('click', function() { update(nextOp); });
  update('status');
}

function renderSettingsCustomApiSection(force) {
  if (typeof document === 'undefined') return;
  var container = findModelsSettingsMount();
  if (!container) return;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (!force && sec && sec.parentElement === container && sec.querySelector('#agy-custom-api-provider-list')
      && sec.querySelector('#agy-custom-api-provider-body') && (!customApiDraft || sec.querySelector('#agy-custom-api-provider-protocol'))) return;
  cancelProviderFetch();
  var st = readNativeCustomApiSettings();
  var providers = st.providers || [];
  if (!customApiDraft && customApiSelectedId && customApiSelectedId !== '__new__') {
    var selected = providers.filter(function(p) { return p.id === customApiSelectedId; })[0];
    if (selected) customApiDraft = cloneCustomProvider(selected);
  }
  if (!customApiDraft && providers.length === 1) {
    customApiSelectedId = providers[0].id;
    customApiDraft = cloneCustomProvider(providers[0]);
  }
  {
    if (sec) sec.remove();
    sec = document.createElement('div');
    sec.id = 'agy-settings-custom-api-section';
    sec.className = 'space-y-2 w-full';
    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between gap-2';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-custom-api-h3'; h3.className = 'm-0 font-medium';
    h3.textContent = customApiT('Custom API', '自定义 API', '自訂 API');
    var addBtn = document.createElement('button');
    addBtn.id = 'agy-custom-api-add-provider';
    addBtn.type = 'button';
    addBtn.className = 'h-8 min-w-8 px-2 rounded-lg bg-secondary text-secondary-foreground border-none cursor-pointer inline-flex items-center justify-center';
    addBtn.setAttribute('aria-label', customApiT('Add provider', '添加厂商', '新增廠商'));
    addBtn.title = customApiT('Add provider', '添加厂商', '新增廠商');
    addBtn.textContent = '+';
    addBtn.addEventListener('click', function() { addProvider(); });
    hdrRow.appendChild(h3); hdrRow.appendChild(addBtn); hdrWrap.appendChild(hdrRow);
    var subtitle = document.createElement('p');
    subtitle.className = 'm-0 text-sm text-muted-foreground';
    subtitle.textContent = customApiT('Providers are used only when their model is selected below.', '只有选中厂商的模型时，才使用该厂商。', '只有選中廠商的模型時，才使用該廠商。');
    hdrWrap.appendChild(subtitle);
    var oauth = makeBtn(customApiT('ChatGPT OAuth · Sign in / manage', 'ChatGPT OAuth · 登录与管理', 'ChatGPT OAuth · 登入與管理'), false, 'agy-chatgpt-account');
    oauth.className += ' self-start';
    oauth.addEventListener('click', function() {
      var latest = readNativeCustomApiSettings().providers || [];
      var existing = latest.find(function(p) { return p.protocol === 'chatgpt'; });
      if (!customApiDraft || customApiDraft.protocol !== 'chatgpt') {
        if (existing) selectProvider(existing.id);
        else addProvider('chatgpt');
      }
      document.getElementById('agy-custom-api-chatgpt-auth')?.scrollIntoView?.({block: 'center'});
    });
    hdrWrap.appendChild(oauth);
    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';
    var list = document.createElement('div');
    list.id = 'agy-custom-api-provider-list';
    card.appendChild(list);
    var body = document.createElement('div');
    body.id = 'agy-custom-api-provider-body';
    card.appendChild(body);
    sec.appendChild(hdrWrap); sec.appendChild(card);
    container.appendChild(sec);
  }
  if (sec.parentElement !== container) container.appendChild(sec);
  var listEl = document.getElementById('agy-custom-api-provider-list');
  if (listEl) {
    while (listEl.firstChild) listEl.removeChild(listEl.firstChild);
    providers.forEach(function(p) {
      var row = document.createElement('div');
      row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';
      var nameBtn = document.createElement('button');
      nameBtn.type = 'button';
      nameBtn.className = 'min-w-0 flex-1 text-left bg-transparent border-none cursor-pointer p-0';
      nameBtn.textContent = p.name || p.baseUrl;
      nameBtn.setAttribute('data-provider-id', p.id);
      nameBtn.addEventListener('click', function() { selectProvider(p.id); });
      var state = document.createElement('span');
      state.className = 'text-sm text-muted-foreground shrink-0';
      state.textContent = p.enabled ? '' : customApiT('Off', '已关闭', '已關閉');
      row.appendChild(nameBtn); row.appendChild(state); listEl.appendChild(row);
    });
    if (!providers.length) {
      var empty = document.createElement('div');
      empty.className = 'py-2.5 px-3 text-sm text-muted-foreground';
      empty.textContent = customApiT('No providers.', '尚未添加厂商。', '尚未新增廠商。');
      listEl.appendChild(empty);
    }
  }
  var bodyEl = document.getElementById('agy-custom-api-provider-body');
  if (!bodyEl) return;
  while (bodyEl.firstChild) bodyEl.removeChild(bodyEl.firstChild);
  if (!customApiDraft) return;
  var draft = customApiDraft;
  var fieldStyle = 'box-sizing:border-box;width:100%;padding:8px 10px;border-radius:8px;font-size:13px;line-height:1.4;outline:none;';
  var fieldClass = 'bg-secondary text-secondary-foreground border border-border';
  function draftFieldFor(input) {
    var id = input.id || '';
    if (id === 'agy-custom-api-provider-name') return 'name';
    if (id === 'agy-custom-api-provider-protocol') return 'protocol';
    if (id === 'agy-custom-api-provider-base-url') return 'baseUrl';
    if (id === 'agy-custom-api-provider-model') return 'modelOverride';
    if (id === 'agy-custom-api-provider-thinking') return 'thinkingLevel';
    if (id === 'agy-custom-api-provider-planner') return 'orchestratorModel';
    if (id === 'agy-custom-api-provider-executor') return 'executorModel';
    return '';
  }
  function addField(labelText, input) {
    var made = makeFieldRow(sec, labelText);
    input.className = fieldClass; if (input.tagName !== 'SELECT') input.style.cssText = fieldStyle;
    protectCustomApiInput(input, sec);
    function onEdit() {
      sec.setAttribute('data-dirty', '1');
      var field = draftFieldFor(input);
      if ((field === 'baseUrl' || field === 'protocol') && draft[field] !== input.value) cancelProviderFetch(true);
      if (field === 'protocol' && (draft.protocol === 'chatgpt') !== (input.value === 'chatgpt')) {
        // Never reuse an endpoint or credentials across authentication modes.
        if (keyInp) keyInp.value = '';
        draft.hasApiKey = false;
        draft.clearApiKey = true;
        draft.baseUrl = input.value === 'chatgpt' ? chatGptBaseUrl : '';
        draft.protocol = input.value;
        renderSettingsCustomApiSection(true);
        document.getElementById('agy-settings-custom-api-section').setAttribute('data-dirty', '1');
        return;
      }
      if (field) syncDraftField(draft, field, input.value);
    }
    input.addEventListener('input', onEdit);
    input.addEventListener('change', onEdit);
    made.row.appendChild(input); bodyEl.appendChild(made.row); return input;
  }
  var toggleRow = document.createElement('div');
  toggleRow.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';
  var toggleLabel = document.createElement('span');
  toggleLabel.textContent = draft.name || customApiT('New provider', '新厂商', '新廠商');
  var toggleBtn = document.createElement('button');
  toggleBtn.id = 'agy-custom-api-provider-enabled'; toggleBtn.type = 'button'; toggleBtn.setAttribute('role', 'switch');
  toggleBtn.appendChild(document.createElement('span'));
  toggleBtn.addEventListener('click', function() { var on = toggleBtn.getAttribute('aria-checked') !== 'true'; styleCustomApiSwitch(toggleBtn, on); sec.setAttribute('data-dirty', '1'); syncDraftField(customApiDraft, 'enabled', on); });
  toggleRow.appendChild(toggleLabel); toggleRow.appendChild(toggleBtn); bodyEl.appendChild(toggleRow);
  styleCustomApiSwitch(toggleBtn, draft.enabled);
  var nameInp = document.createElement('input'); nameInp.id = 'agy-custom-api-provider-name'; nameInp.type = 'text'; nameInp.value = draft.name || ''; nameInp.placeholder = customApiT('Name', '名称', '名稱'); nameInp.autocomplete = 'off'; nameInp.spellcheck = false; addField(customApiT('Name', '名称', '名稱'), nameInp);
  var protoSel = document.createElement('select'); protoSel.id = 'agy-custom-api-provider-protocol'; protoSel.className = 'bg-secondary text-secondary-foreground border-none cursor-pointer'; protoSel.style.cssText = fieldStyle;
  [['auto', customApiT('Auto', '自动', '自動')], ['gemini', 'Gemini'], ['chatgpt', 'ChatGPT'], ['openai', 'OpenAI Chat'], ['openai_responses', 'OpenAI Responses'], ['anthropic', 'Anthropic']].forEach(function(o) { var opt = document.createElement('option'); opt.value = o[0]; opt.textContent = o[1]; protoSel.appendChild(opt); });
  protoSel.value = draft.protocol || 'auto'; addField(customApiT('Protocol', '协议', '協議'), protoSel);
  var urlInp = document.createElement('input'); urlInp.id = 'agy-custom-api-provider-base-url'; urlInp.type = 'url'; urlInp.value = draft.baseUrl || ''; urlInp.placeholder = 'https://example.com/v1'; urlInp.autocomplete = 'off'; urlInp.spellcheck = false; addField(customApiT('Base URL', '地址', '位址'), urlInp);
  var chatGpt = draft.protocol === 'chatgpt';
  if (chatGpt) {
    urlInp.readOnly = true;
    urlInp.value = chatGptBaseUrl;
  } else {
    var keyRowMade = makeFieldRow(sec, customApiT('API key', 'API 密钥', 'API 金鑰'));
    var keyTop = document.createElement('div'); keyTop.className = 'flex items-center justify-between gap-2';
    var keyLbl = keyRowMade.label;
    var clearBtn = document.createElement('button'); clearBtn.type = 'button'; clearBtn.className = 'h-8 px-2.5 rounded-lg text-base gap-1.5 bg-secondary text-secondary-foreground border-none cursor-pointer'; clearBtn.textContent = customApiT('Clear saved key', '清除已保存密钥', '清除已儲存金鑰');
    var keyInp = document.createElement('input'); keyInp.id = 'agy-custom-api-provider-key'; keyInp.type = 'password'; keyInp.value = ''; keyInp.placeholder = draft.hasApiKey ? customApiT('Saved key — leave blank to keep', '已保存密钥，留空保持', '已儲存金鑰，留空保持') : ''; keyInp.setAttribute('autocomplete', 'new-password'); keyInp.setAttribute('autocapitalize', 'off'); keyInp.setAttribute('autocorrect', 'off'); keyInp.spellcheck = false; keyInp.className = fieldClass; keyInp.style.cssText = fieldStyle; protectCustomApiInput(keyInp, sec);
    keyInp.addEventListener('input', function() { cancelProviderFetch(true); draft.clearApiKey = false; keyInp.removeAttribute('data-clear'); sec.setAttribute('data-dirty', '1'); });
    clearBtn.addEventListener('click', function() { cancelProviderFetch(true); keyInp.value = ''; keyInp.placeholder = ''; keyInp.setAttribute('data-clear', '1'); sec.setAttribute('data-dirty', '1'); draft.hasApiKey = false; draft.clearApiKey = true; });
    keyTop.appendChild(keyLbl); keyTop.appendChild(clearBtn); keyRowMade.row.appendChild(keyTop); keyRowMade.row.appendChild(keyInp); bodyEl.appendChild(keyRowMade.row);
  }
  var modelRowMade = makeFieldRow(sec, customApiT('Pinned model', '置顶模型', '置頂模型'));
  var modelTop = document.createElement('div'); modelTop.className = 'flex items-center justify-between gap-2';
  var modelLbl = modelRowMade.label;
  var fetchBtn = makeBtn(customApiT('Fetch models', '获取模型', '取得模型'), false, 'agy-custom-api-provider-fetch-btn');
  fetchBtn.addEventListener('click', function(ev) { ev.preventDefault(); fetchCurrentProviderModels(); });
  if (chatGpt) addChatGptAccount(sec, bodyEl, fetchBtn);
  modelTop.appendChild(modelLbl); modelTop.appendChild(fetchBtn);
  function addModelSelect(input, field, label) {
    var select = document.createElement('select');
    select.id = input.id + '-select';
    select.setAttribute('aria-label', label);
    select.className = 'bg-secondary text-secondary-foreground border-none cursor-pointer';
    select.style.cssText = fieldStyle;
    select.addEventListener('change', function() {
      if (!select.value) return;
      input.value = select.value;
      syncDraftField(draft, field, input.value);
    });
    input.addEventListener('input', function() {
      select.value = draft.catalog.indexOf(input.value) >= 0 ? input.value : '';
    });
    input.parentNode.insertBefore(select, input);
  }
  var catalog = draft.catalog || [];
  var modelInp = document.createElement('input'); modelInp.id = 'agy-custom-api-provider-model'; modelInp.type = 'text'; modelInp.value = draft.modelOverride || ''; modelInp.autocomplete = 'off'; modelInp.spellcheck = false; modelInp.className = fieldClass; modelInp.style.cssText = fieldStyle; protectCustomApiInput(modelInp, sec);
  modelInp.addEventListener('input', function() { syncDraftField(draft, 'modelOverride', modelInp.value); });
  var modelDesc = document.createElement('span'); modelDesc.id = 'agy-custom-api-model-desc'; modelDesc.className = 'text-sm text-muted-foreground'; modelDesc.textContent = catalog.length ? catalog.length + customApiT(' models loaded.', ' 个模型。', ' 個模型。') : '';
  modelRowMade.row.appendChild(modelTop); modelRowMade.row.appendChild(modelInp); modelRowMade.row.appendChild(modelDesc); bodyEl.appendChild(modelRowMade.row);
  var thinkSel = document.createElement('select'); thinkSel.id = 'agy-custom-api-provider-thinking'; thinkSel.className = 'bg-secondary text-secondary-foreground border-none cursor-pointer'; thinkSel.style.cssText = fieldStyle;
  [['auto', customApiT('Follow native', '跟随原生', '跟隨原生')], ['off', customApiT('Off', '关闭', '關閉')], ['minimal', 'Minimal'], ['low', 'Low'], ['medium', 'Medium'], ['high', 'High'], ['xhigh', 'XHigh']].forEach(function(o) { var opt = document.createElement('option'); opt.value = o[0]; opt.textContent = o[1]; thinkSel.appendChild(opt); });
  thinkSel.value = draft.thinkingLevel || 'auto'; addField(customApiT('Default thinking', '默认思考强度', '預設思考強度'), thinkSel);
  var plannerInp = document.createElement('input'); plannerInp.id = 'agy-custom-api-provider-planner'; plannerInp.type = 'text'; plannerInp.value = draft.orchestratorModel || ''; plannerInp.autocomplete = 'off'; plannerInp.spellcheck = false; addField(customApiT('Planner model', '规划模型', '規劃模型'), plannerInp);
  var source = document.createElement('select');
  source.id = 'agy-custom-api-executor-source';
  source.style.cssText = fieldStyle;
  [['native', customApiT('Built-in models', '内置模型', '內建模型')],
   ['custom', customApiT('Current API provider', '当前 API 厂商', '目前 API 廠商')]].forEach(function(pair) {
    var item = document.createElement('option');
    item.value = pair[0]; item.textContent = pair[1]; item.selected = draft.executorSource === item.value;
    source.appendChild(item);
  });
  addField(customApiT('Executor source', '执行模型来源', '執行模型來源'), source);
  var nativeSelect = document.createElement('select');
  nativeSelect.id = 'agy-custom-api-native-executor';
  nativeSelect.style.cssText = fieldStyle;
  addField(customApiT('Executor model', '执行模型', '執行模型'), nativeSelect);
  nativeSelect.addEventListener('change', function() { syncDraftField(draft, 'nativeExecutorId', nativeSelect.value); });
  refreshNativeExecutors();
  var executorInp = document.createElement('input'); executorInp.id = 'agy-custom-api-provider-executor'; executorInp.type = 'text'; executorInp.value = draft.executorModel || ''; executorInp.autocomplete = 'off'; executorInp.spellcheck = false; addField(customApiT('Executor model (blank uses the same model as the planner)', '执行模型（留空使用规划模型，即同一模型）', '執行模型（留空使用規劃模型，即同一模型）'), executorInp);
  function showExecutorSource() {
    var native = draft.executorSource === 'native';
    nativeSelect.parentNode.style.display = native ? '' : 'none';
    executorInp.parentNode.style.display = native ? 'none' : '';
  }
  source.addEventListener('change', function() {
    syncDraftField(draft, 'executorSource', source.value);
    showExecutorSource();
  });
  showExecutorSource();
  addModelSelect(modelInp, 'modelOverride', modelLbl.textContent);
  addModelSelect(plannerInp, 'orchestratorModel', customApiT('Planner model', '规划模型', '規劃模型'));
  addModelSelect(executorInp, 'executorModel', customApiT('Executor model', '执行模型', '執行模型'));
  syncAllModelSelects(catalog);
  var actRow = document.createElement('div'); actRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
  var btnRow = document.createElement('div'); btnRow.className = 'flex items-center gap-2 flex-wrap';
  var saveRestartBtn = makeBtn(customApiT('Save & Restart', '保存并重启', '儲存並重啟'), true); saveRestartBtn.id = 'agy-custom-api-provider-save-restart-btn'; saveRestartBtn.addEventListener('click', function() { saveSelectedProvider(true); });
  var saveBtn = makeBtn(customApiT('Save', '保存', '儲存'), false); saveBtn.id = 'agy-custom-api-provider-save-btn'; saveBtn.addEventListener('click', function() { saveSelectedProvider(false); });
  var cancelBtn = makeBtn(customApiT('Cancel', '取消', '取消'), false); cancelBtn.id = 'agy-custom-api-provider-cancel-btn'; cancelBtn.addEventListener('click', function() { cancelProviderFetch(); sec.setAttribute('data-dirty', '0'); customApiDraft = null; if (customApiSelectedId === '__new__') customApiSelectedId = ''; renderSettingsCustomApiSection(true); });
  var deleteBtn = null;
  if (draft.id) {
    deleteBtn = makeBtn(customApiT('Delete', '删除', '刪除'), false); deleteBtn.id = 'agy-custom-api-provider-delete-btn';
    deleteBtn.addEventListener('click', function() {
      if (!window.confirm(customApiT('Delete this provider?', '删除这个厂商？', '刪除這家廠商？'))) return;
      var result;
      try {
        result = window.Android.deleteCustomApiProvider(draft.id);
        if (typeof result === 'string') result = JSON.parse(result);
      } catch (e) { result = null; }
      if (!result || !result.ok) {
        note.textContent = customApiT('Delete failed.', '删除失败。', '刪除失敗。');
        return;
      }
      cancelProviderFetch();
      customApiDraft = null; customApiSelectedId = ''; sec.setAttribute('data-dirty', '0');
      window.dispatchEvent(new Event('agy-custom-models'));
      renderSettingsCustomApiSection(true);
    });
  }
  btnRow.appendChild(saveRestartBtn); btnRow.appendChild(saveBtn); btnRow.appendChild(cancelBtn); if (deleteBtn) btnRow.appendChild(deleteBtn);
  var note = document.createElement('span'); note.id = 'agy-custom-api-note'; note.className = 'text-xs text-muted-foreground';
  actRow.appendChild(btnRow); actRow.appendChild(note); bodyEl.appendChild(actRow);
}

(function installCustomApiSettingsObserver() {
  if (typeof window === 'undefined' || window.__AG_CUSTOM_API_SETTINGS_OBS__) return;
  window.__AG_CUSTOM_API_SETTINGS_OBS__ = true;
  var scheduled = false;
  function scheduleRender() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(function() {
      scheduled = false;
      try { renderSettingsCustomApiSection(false); } catch (e) { warn('customApi.render', e); }
    }, 100);
  }
  try {
    var obs = new MutationObserver(function(mutations) {
      var removedMount = false;
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].target.closest && mutations[i].target.closest('#agy-settings-custom-api-section')) continue;
        if (mutations[i].removedNodes && mutations[i].removedNodes.length > 0) {
          for (var j = 0; j < mutations[i].removedNodes.length; j++) {
            var removed = mutations[i].removedNodes[j];
            if (removed && removed.nodeType === 1 && (removed.id === 'agy-settings-custom-api-section' || removed.id === 'agy-models-custom-api-anchor' || removed.querySelector?.('#agy-models-custom-api-anchor'))) removedMount = true;
          }
        }
        if (removedMount || (mutations[i].addedNodes && mutations[i].addedNodes.length > 0)) {
          if (findModelsSettingsMount()) { scheduleRender(); return; }
        }
      }
    });
    function observeSettings() { obs.observe(document.body, { childList: true, subtree: true }); if (findModelsSettingsMount()) scheduleRender(); }
    if (document.body) observeSettings(); else document.addEventListener('DOMContentLoaded', observeSettings);
  } catch (e) {}
})();
