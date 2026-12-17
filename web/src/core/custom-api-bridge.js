// Custom API / Relay settings section mounted in Settings -> Application.

function customApiLang() {
  try {
    var l = '';
    if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      l = String(window.Android.getResolvedAppLanguage() || '').toLowerCase();
    } else if (typeof window.__AG_RESOLVED_LANG__ === 'string') {
      l = window.__AG_RESOLVED_LANG__.toLowerCase();
    }
    if (l.indexOf('zh-tw') === 0 || l.indexOf('zh-hk') === 0 || l.indexOf('zh-hant') === 0) return 'zh-tw';
    if (l.indexOf('zh') === 0) return 'zh-cn';
  } catch (e) {}
  return 'en';
}

function customApiT(en, zhCn, zhTw) {
  var l = customApiLang();
  if (l === 'zh-tw') return zhTw;
  if (l === 'zh-cn') return zhCn;
  return en;
}

function readNativeCustomApiSettings() {
  var fallback = {
    enabled: false,
    protocol: 'auto',
    resolvedProtocol: 'openai',
    baseUrl: '',
    hasApiKey: false,
    apiKeyPreview: '',
    modelOverride: '',
    thinkingLevel: 'medium',
    orchestratorMode: 'custom_api',
    orchestratorModel: '',
    orchestratorThinking: 'high',
    proxyActive: false,
    effectiveEndpoint: 'https://generativelanguage.googleapis.com'
  };
  try {
    if (window.Android && typeof window.Android.getCustomApiSettingsJson === 'function') {
      var raw = window.Android.getCustomApiSettingsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          fallback.enabled = !!parsed.enabled;
          fallback.protocol = String(parsed.protocol || 'auto');
          fallback.resolvedProtocol = String(parsed.resolvedProtocol || 'openai');
          fallback.baseUrl = String(parsed.baseUrl || '');
          fallback.hasApiKey = !!parsed.hasApiKey;
          fallback.apiKeyPreview = String(parsed.apiKeyPreview || '');
          fallback.modelOverride = String(parsed.modelOverride || '');
          fallback.thinkingLevel = String(parsed.thinkingLevel || 'medium');
          fallback.orchestratorMode = String(parsed.orchestratorMode || 'custom_api');
          fallback.orchestratorModel = String(parsed.orchestratorModel || '');
          fallback.orchestratorThinking = String(parsed.orchestratorThinking || 'high');
          fallback.proxyActive = !!parsed.proxyActive;
          fallback.effectiveEndpoint = String(parsed.effectiveEndpoint || fallback.effectiveEndpoint);
        }
      }
    }
  } catch (e) {
    warn('customApi.getSettings', e);
  }
  return fallback;
}

function readNativeCustomApiModels() {
  try {
    if (window.Android && typeof window.Android.getCustomApiModelsJson === 'function') {
      var raw = window.Android.getCustomApiModelsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') return parsed;
      }
    }
  } catch (e) {}
  return { fetching: false, ok: false, models: [], error: '', baseUrl: '' };
}

function styleCustomApiSwitch(btn, on) {
  if (!btn) return;
  var state = on ? 'checked' : 'unchecked';
  if (btn.getAttribute('data-state') === state) return;
  btn.setAttribute('aria-checked', on ? 'true' : 'false');
  btn.setAttribute('data-state', state);
  btn.style.cssText = 'position:relative;display:inline-flex;align-items:center;width:40px;height:22px;border-radius:9999px;border:none;cursor:pointer;flex-shrink:0;transition:background-color 150ms ease;background-color:' + (on ? 'var(--primary, #2563eb)' : 'rgba(128,128,128,0.38)') + ';';
  var thumb = btn.firstElementChild;
  if (thumb) {
    thumb.style.cssText = 'display:block;width:18px;height:18px;border-radius:9999px;background:#ffffff;box-shadow:0 1px 2px rgba(0,0,0,0.35);transition:transform 150ms ease;transform:' + (on ? 'translateX(20px)' : 'translateX(2px)') + ';';
  }
}

function protectCustomApiInput(el, sec) {
  if (!el) return;
  var stop = function(ev) {
    ev.stopPropagation();
  };
  el.addEventListener('keydown', stop);
  el.addEventListener('keyup', stop);
  el.addEventListener('keypress', stop);
  el.addEventListener('beforeinput', stop);
  el.addEventListener('paste', stop);
  el.addEventListener('focus', function(ev) {
    ev.stopPropagation();
    if (sec) sec.setAttribute('data-focused', '1');
  });
  el.addEventListener('blur', function() {
    if (sec) sec.removeAttribute('data-focused');
  });
  el.addEventListener('input', function(ev) {
    ev.stopPropagation();
    if (sec) sec.setAttribute('data-dirty', '1');
  });
}

var customApiModelPollTimer = null;
var customApiAutoFetchedUrl = '';

function populateCustomApiModelDropdown(models, currentVal) {
  var sel = document.getElementById('agy-custom-api-model-select');
  if (!sel) return;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && document.activeElement && sec.contains(document.activeElement) && document.activeElement !== sel) {
    // Avoid DOM churn while another input inside the card is actively focused
    return;
  }
  var prev = currentVal !== undefined ? String(currentVal || '') : (document.getElementById('agy-custom-api-model') ? document.getElementById('agy-custom-api-model').value : '');
  while (sel.firstChild) sel.removeChild(sel.firstChild);

  var defOpt = document.createElement('option');
  defOpt.value = '';
  defOpt.textContent = models && models.length > 0
    ? customApiT('— Keep default / Select fetched model (' + models.length + ') —', '— 不覆盖 / 从已获取模型中选择 (' + models.length + ') —', '— 不覆蓋 / 從已取得模型中選擇 (' + models.length + ') —')
    : customApiT('— Tap "Fetch Models" to load list —', '— 点击“获取模型”自动拉取列表 —', '— 點擊「取得模型」自動拉取列表 —');
  sel.appendChild(defOpt);

  var matched = false;
  if (models && models.length > 0) {
    for (var i = 0; i < models.length; i++) {
      var id = String(models[i] || '');
      if (!id) continue;
      var opt = document.createElement('option');
      opt.value = id;
      opt.textContent = id;
      if (id === prev) matched = true;
      sel.appendChild(opt);
    }
  }
  sel.value = matched ? prev : '';
}

function triggerCustomApiModelFetch(isAuto) {
  var urlEl = document.getElementById('agy-custom-api-base-url');
  var protoEl = document.getElementById('agy-custom-api-protocol');
  var keyEl = document.getElementById('agy-custom-api-key');
  var fetchBtn = document.getElementById('agy-custom-api-fetch-btn');
  var modelDesc = document.getElementById('agy-custom-api-model-desc');

  var baseUrl = urlEl ? String(urlEl.value || '').trim() : '';
  if (!baseUrl) {
    if (!isAuto && modelDesc) {
      modelDesc.textContent = customApiT('Enter API Base URL first, then fetch models.', '请先填写 API Base URL 再获取模型列表。', '請先填寫 API Base URL 再取得模型列表。');
    }
    return;
  }
  var protocol = protoEl ? String(protoEl.value || 'auto') : 'auto';
  var apiKey = keyEl ? String(keyEl.value || '').trim() : '';
  var keepExistingKey = apiKey.length === 0;

  if (!window.Android || typeof window.Android.fetchCustomApiModels !== 'function') {
    return;
  }
  customApiAutoFetchedUrl = baseUrl;
  if (fetchBtn) {
    fetchBtn.disabled = true;
    fetchBtn.textContent = customApiT('Fetching...', '获取中...', '取得中...');
  }
  if (modelDesc) {
    modelDesc.textContent = customApiT('Fetching available models from relay...', '正在从接口自动获取可用模型列表...', '正在從介面自動取得可用模型列表...');
  }
  try {
    window.Android.fetchCustomApiModels(protocol, baseUrl, apiKey, keepExistingKey);
  } catch (e) {
    warn('customApi.fetchModels', e);
  }

  if (customApiModelPollTimer) {
    clearInterval(customApiModelPollTimer);
    customApiModelPollTimer = null;
  }
  var ticks = 0;
  customApiModelPollTimer = setInterval(function() {
    ticks++;
    var res = readNativeCustomApiModels();
    if (!res.fetching || ticks > 80) {
      clearInterval(customApiModelPollTimer);
      customApiModelPollTimer = null;
      var btn = document.getElementById('agy-custom-api-fetch-btn');
      if (btn) {
        btn.disabled = false;
        btn.textContent = customApiT('Fetch Models', '获取模型', '取得模型');
      }
      var desc = document.getElementById('agy-custom-api-model-desc');
      if (res.ok && Array.isArray(res.models) && res.models.length > 0) {
        populateCustomApiModelDropdown(res.models);
        if (desc) {
          desc.textContent = customApiT(
            'Loaded ' + res.models.length + ' model(s). Pick from dropdown or type manually.',
            '已自动获取 ' + res.models.length + ' 个模型，可直接从下拉选择或手动输入。',
            '已自動取得 ' + res.models.length + ' 個模型，可直接從下拉選擇或手動輸入。'
          );
        }
      } else {
        populateCustomApiModelDropdown([]);
        if (desc) {
          desc.textContent = customApiT(
            'Could not fetch models: ' + (res.error || 'empty list') + '. You can still type a model ID manually.',
            '自动获取失败：' + (res.error || '列表为空') + '（仍可手动输入模型 ID）。',
            '自動取得失敗：' + (res.error || '列表為空') + '（仍可手動輸入模型 ID）。'
          );
        }
      }
    }
  }, 250);
}

function renderSettingsCustomApiSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var sec = document.getElementById('agy-settings-custom-api-section');
  // Never move or re-sync the section while the user is focused inside it (prevents Android IME dismissal)
  if (sec && sec.parentElement === container) {
    var active = document.activeElement;
    if ((active && sec.contains(active)) || sec.getAttribute('data-focused') === '1') {
      return;
    }
  }

  var permSec = document.getElementById('agy-settings-permissions-section');
  var powerSec = document.getElementById('agy-settings-power-section');
  var isNew = !sec;

  if (isNew) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-custom-api-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between gap-2';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-custom-api-h3';
    h3.className = 'm-0 font-medium';
    hdrRow.appendChild(h3);

    var badge = document.createElement('span');
    badge.id = 'agy-custom-api-status-badge';
    badge.className = 'text-xs text-muted-foreground';
    badge.style.cssText = 'font-size:11px;opacity:0.85;';
    hdrRow.appendChild(badge);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    var fieldStyle = 'box-sizing:border-box;width:100%;padding:8px 10px;border-radius:8px;font-size:13px;line-height:1.4;outline:none;';

    // Row 1: Enable toggle
    var enableRow = document.createElement('div');
    enableRow.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';
    var enableLeft = document.createElement('div');
    enableLeft.className = 'flex-1 min-w-0 flex flex-col gap-0.5';
    var enableTitle = document.createElement('span');
    enableTitle.id = 'agy-custom-api-enable-title';
    var enableDesc = document.createElement('span');
    enableDesc.id = 'agy-custom-api-enable-desc';
    enableDesc.className = 'text-sm text-muted-foreground';
    enableLeft.appendChild(enableTitle);
    enableLeft.appendChild(enableDesc);

    var toggleBtn = document.createElement('button');
    toggleBtn.id = 'agy-custom-api-enable-toggle';
    toggleBtn.type = 'button';
    toggleBtn.setAttribute('role', 'switch');
    var thumb = document.createElement('span');
    toggleBtn.appendChild(thumb);
    toggleBtn.addEventListener('click', function() {
      var next = toggleBtn.getAttribute('aria-checked') !== 'true';
      styleCustomApiSwitch(toggleBtn, next);
      sec.setAttribute('data-dirty', '1');
      sec.setAttribute('data-toggle-touched', '1');
    });
    enableRow.appendChild(enableLeft);
    enableRow.appendChild(toggleBtn);
    card.appendChild(enableRow);

    // Row 2: Protocol selector
    var protoRow = document.createElement('div');
    protoRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var protoTitle = document.createElement('span');
    protoTitle.id = 'agy-custom-api-proto-title';
    var protoDesc = document.createElement('span');
    protoDesc.id = 'agy-custom-api-proto-desc';
    protoDesc.className = 'text-sm text-muted-foreground';
    var protoSel = document.createElement('select');
    protoSel.id = 'agy-custom-api-protocol';
    protoSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    protoSel.style.cssText = fieldStyle;
    var opts = [
      { v: 'auto', t: 'Auto-Detect / 自动识别' },
      { v: 'openai', t: 'OpenAI Chat (/v1/chat/completions)' },
      { v: 'openai_responses', t: 'OpenAI Responses (/v1/responses)' },
      { v: 'anthropic', t: 'Anthropic Messages (/v1/messages)' },
      { v: 'gemini', t: 'Gemini Native (/v1beta)' }
    ];
    for (var i = 0; i < opts.length; i++) {
      var o = document.createElement('option');
      o.value = opts[i].v;
      o.textContent = opts[i].t;
      protoSel.appendChild(o);
    }
    protoSel.addEventListener('change', function() {
      sec.setAttribute('data-dirty', '1');
      try {
        if (window.Android && typeof window.Android.setCustomApiProtocol === 'function') {
          window.Android.setCustomApiProtocol(protoSel.value || 'auto');
        }
      } catch (e) {}
    });
    protoRow.appendChild(protoTitle);
    protoRow.appendChild(protoSel);
    protoRow.appendChild(protoDesc);
    card.appendChild(protoRow);

    // Row 3: Base URL
    var urlRow = document.createElement('div');
    urlRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var urlLbl = document.createElement('label');
    urlLbl.id = 'agy-custom-api-base-url-label';
    urlLbl.htmlFor = 'agy-custom-api-base-url';
    var urlInp = document.createElement('input');
    urlInp.id = 'agy-custom-api-base-url';
    urlInp.type = 'url';
    urlInp.placeholder = 'https://your-relay.example.com/v1';
    urlInp.autocomplete = 'off';
    urlInp.spellcheck = false;
    urlInp.className = 'bg-secondary text-secondary-foreground border border-border';
    urlInp.style.cssText = fieldStyle;
    protectCustomApiInput(urlInp, sec);
    urlInp.addEventListener('input', function() {
      if (urlInp.value && urlInp.value.trim().length > 0 && sec.getAttribute('data-toggle-touched') !== '1') {
        if (toggleBtn.getAttribute('aria-checked') !== 'true') {
          styleCustomApiSwitch(toggleBtn, true);
        }
      }
    });
    var urlDesc = document.createElement('span');
    urlDesc.id = 'agy-custom-api-base-url-desc';
    urlDesc.className = 'text-sm text-muted-foreground';
    urlRow.appendChild(urlLbl);
    urlRow.appendChild(urlInp);
    urlRow.appendChild(urlDesc);
    card.appendChild(urlRow);

    // Row 4: API Key (with show/hide toggle & IME-safe input)
    var keyRow = document.createElement('div');
    keyRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var keyTop = document.createElement('div');
    keyTop.className = 'flex items-center justify-between gap-2';
    var keyLbl = document.createElement('label');
    keyLbl.id = 'agy-custom-api-key-label';
    keyLbl.htmlFor = 'agy-custom-api-key';
    var keyVisBtn = document.createElement('button');
    keyVisBtn.id = 'agy-custom-api-key-vis-btn';
    keyVisBtn.type = 'button';
    keyVisBtn.className = 'px-2.5 py-0.5 rounded-full text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    keyVisBtn.textContent = customApiT('Show', '显示', '顯示');
    keyTop.appendChild(keyLbl);
    keyTop.appendChild(keyVisBtn);

    var keyInp = document.createElement('input');
    keyInp.id = 'agy-custom-api-key';
    keyInp.type = 'password';
    keyInp.placeholder = 'sk-... / AIza...';
    keyInp.setAttribute('autocomplete', 'new-password');
    keyInp.setAttribute('autocapitalize', 'off');
    keyInp.setAttribute('autocorrect', 'off');
    keyInp.spellcheck = false;
    keyInp.className = 'bg-secondary text-secondary-foreground border border-border';
    keyInp.style.cssText = fieldStyle;
    protectCustomApiInput(keyInp, sec);
    keyVisBtn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var show = keyInp.type === 'password';
      keyInp.type = show ? 'text' : 'password';
      keyVisBtn.textContent = show ? customApiT('Hide', '隐藏', '隱藏') : customApiT('Show', '显示', '顯示');
    });

    var keyDesc = document.createElement('span');
    keyDesc.id = 'agy-custom-api-key-desc';
    keyDesc.className = 'text-sm text-muted-foreground';
    keyRow.appendChild(keyTop);
    keyRow.appendChild(keyInp);
    keyRow.appendChild(keyDesc);
    card.appendChild(keyRow);

    // Row 5: Model Override + Auto Fetch Models
    var modelRow = document.createElement('div');
    modelRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var modelTop = document.createElement('div');
    modelTop.className = 'flex items-center justify-between gap-2';
    var modelLbl = document.createElement('label');
    modelLbl.id = 'agy-custom-api-model-label';
    modelLbl.htmlFor = 'agy-custom-api-model';
    var fetchBtn = document.createElement('button');
    fetchBtn.id = 'agy-custom-api-fetch-btn';
    fetchBtn.type = 'button';
    fetchBtn.className = 'px-3 py-1 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    fetchBtn.addEventListener('click', function() {
      triggerCustomApiModelFetch(false);
    });
    modelTop.appendChild(modelLbl);
    modelTop.appendChild(fetchBtn);

    var modelSel = document.createElement('select');
    modelSel.id = 'agy-custom-api-model-select';
    modelSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    modelSel.style.cssText = fieldStyle;
    modelSel.addEventListener('change', function() {
      var mInp = document.getElementById('agy-custom-api-model');
      if (mInp) {
        mInp.value = modelSel.value || '';
      }
      sec.setAttribute('data-dirty', '1');
    });

    var modelInp = document.createElement('input');
    modelInp.id = 'agy-custom-api-model';
    modelInp.type = 'text';
    modelInp.autocomplete = 'off';
    modelInp.spellcheck = false;
    modelInp.placeholder = 'gpt-4o / claude-sonnet-4-20250514 / deepseek-chat';
    modelInp.className = 'bg-secondary text-secondary-foreground border border-border';
    modelInp.style.cssText = fieldStyle;
    protectCustomApiInput(modelInp, sec);

    var modelDesc = document.createElement('span');
    modelDesc.id = 'agy-custom-api-model-desc';
    modelDesc.className = 'text-sm text-muted-foreground';

    modelRow.appendChild(modelTop);
    modelRow.appendChild(modelSel);
    modelRow.appendChild(modelInp);
    modelRow.appendChild(modelDesc);
    card.appendChild(modelRow);

    // Row 6: Feedback + Action Buttons
    var actRow = document.createElement('div');
    actRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2.5';
    var msgEl = document.createElement('span');
    msgEl.id = 'agy-custom-api-feedback';
    msgEl.className = 'text-sm text-muted-foreground';

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center justify-end gap-2';
    btnGroup.style.cssText = 'display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap;';

    var resetBtn = document.createElement('button');
    resetBtn.id = 'agy-custom-api-reset-btn';
    resetBtn.type = 'button';
    resetBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer';
    resetBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.resetCustomApiSettings === 'function') {
          window.Android.resetCustomApiSettings();
        }
        sec.removeAttribute('data-dirty');
        msgEl.textContent = customApiT('Reset to default. Relaunching engine...', '已恢复默认配置，正在重启引擎...', '已恢復預設設定，正在重啟引擎...');
        if (window.Android && typeof window.Android.relaunchApp === 'function') {
          window.Android.relaunchApp();
        }
      } catch (e) {
        warn('customApi.reset', e);
      }
    });

    var saveBtn = document.createElement('button');
    saveBtn.id = 'agy-custom-api-save-btn';
    saveBtn.type = 'button';
    saveBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-primary text-primary-foreground cursor-pointer';
    saveBtn.style.cssText = 'background-color:var(--primary, #2563eb);color:#ffffff;border:none;';
    saveBtn.addEventListener('click', function() {
      try {
        var enabled = toggleBtn.getAttribute('aria-checked') === 'true';
        var protocol = protoSel.value || 'auto';
        var baseUrl = (document.getElementById('agy-custom-api-base-url').value || '').trim();
        var apiKeyInput = (document.getElementById('agy-custom-api-key').value || '').trim();
        var modelOverride = (document.getElementById('agy-custom-api-model').value || '').trim();
        var keepExistingKey = apiKeyInput.length === 0;
        if (enabled && !baseUrl) {
          msgEl.textContent = customApiT('Please enter an API Base URL first.', '请先填写 API Base URL。', '請先填寫 API Base URL。');
          return;
        }
        if (window.Android && typeof window.Android.setCustomApiSettings === 'function') {
          window.Android.setCustomApiSettings(enabled, protocol, baseUrl, apiKeyInput, keepExistingKey, modelOverride);
        }
        sec.removeAttribute('data-dirty');
        document.getElementById('agy-custom-api-key').value = '';
        msgEl.textContent = customApiT('Saved. Relaunching engine...', '已保存，正在重启本地引擎...', '已儲存，正在重啟本地引擎...');
        if (window.Android && typeof window.Android.relaunchApp === 'function') {
          window.Android.relaunchApp();
        }
      } catch (e) {
        warn('customApi.save', e);
      }
    });

    btnGroup.appendChild(resetBtn);
    btnGroup.appendChild(saveBtn);
    actRow.appendChild(msgEl);
    actRow.appendChild(btnGroup);
    card.appendChild(actRow);

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
    populateCustomApiModelDropdown([], '');
  }

  // Mount AFTER permissions section (never competing with permissions-bridge.js for powerSec.nextSibling)
  var prevAnchor = (permSec && permSec.parentElement === container)
    ? permSec
    : ((powerSec && powerSec.parentElement === container) ? powerSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  setTextIfChanged(document.getElementById('agy-settings-custom-api-h3'), customApiT('Custom API / Relay', '自定义 API / 中转站', '自訂 API / 中轉站'));
  setTextIfChanged(document.getElementById('agy-custom-api-enable-title'), customApiT('Enable Custom API Endpoint', '启用自定义 API 接入点', '啟用自訂 API 接入點'));
  setTextIfChanged(document.getElementById('agy-custom-api-enable-desc'), customApiT('Route requests through your own relay or provider (OpenAI, Claude, Gemini, Responses).', '通过自己的中转站或服务商转发请求（兼容 OpenAI、Claude、Gemini、Responses）。', '透過自己的中轉站或服務商轉發請求（相容 OpenAI、Claude、Gemini、Responses）。'));
  setTextIfChanged(document.getElementById('agy-custom-api-proto-title'), customApiT('API Protocol', '接口协议', '介面協定'));
  setTextIfChanged(document.getElementById('agy-custom-api-proto-desc'), customApiT('Auto-detects from URL or translates requests to the selected protocol.', '可根据 URL 自动识别，或手动指定中转站协议进行自动转换。', '可依 URL 自動辨識，或手動指定中轉站協定進行自動轉換。'));
  setTextIfChanged(document.getElementById('agy-custom-api-base-url-label'), customApiT('API Base URL', 'API 接入地址 (Base URL)', 'API 接入網址 (Base URL)'));
  setTextIfChanged(document.getElementById('agy-custom-api-base-url-desc'), customApiT('Accepts root domain, /v1, /v1beta, or full endpoint URL.', '支持根域名、/v1、/v1beta 或完整接口地址。', '支援根網域、/v1、/v1beta 或完整介面網址。'));
  setTextIfChanged(document.getElementById('agy-custom-api-key-label'), customApiT('API Key (Optional)', 'API 密钥 (可选)', 'API 金鑰 (選填)'));
  setTextIfChanged(document.getElementById('agy-custom-api-model-label'), customApiT('Model Override (Optional)', '模型覆盖 (可选)', '模型覆蓋 (選填)'));
  setTextIfChanged(document.getElementById('agy-custom-api-reset-btn'), customApiT('Reset', '恢复默认', '恢復預設'));
  setTextIfChanged(document.getElementById('agy-custom-api-save-btn'), customApiT('Save & Relaunch', '保存并重启引擎', '儲存並重啟引擎'));

  var fetchBtnEl = document.getElementById('agy-custom-api-fetch-btn');
  if (fetchBtnEl && !fetchBtnEl.disabled) {
    setTextIfChanged(fetchBtnEl, customApiT('Fetch Models', '获取模型', '取得模型'));
  }

  var st = readNativeCustomApiSettings();
  var badgeEl = document.getElementById('agy-custom-api-status-badge');
  if (badgeEl) {
    var statusText = st.enabled
      ? customApiT('Enabled', '已启用', '已啟用')
      : customApiT('Default', '官方默认', '官方預設');
    setTextIfChanged(badgeEl, statusText);
  }

  if (sec.getAttribute('data-dirty') !== '1') {
    styleCustomApiSwitch(document.getElementById('agy-custom-api-enable-toggle'), st.enabled);
    var pEl = document.getElementById('agy-custom-api-protocol');
    if (pEl && pEl.value !== st.protocol) pEl.value = st.protocol;
    var uEl = document.getElementById('agy-custom-api-base-url');
    if (uEl && document.activeElement !== uEl && uEl.value !== st.baseUrl) uEl.value = st.baseUrl;
    var mEl = document.getElementById('agy-custom-api-model');
    if (mEl && document.activeElement !== mEl && mEl.value !== st.modelOverride) mEl.value = st.modelOverride;
    var kDesc = document.getElementById('agy-custom-api-key-desc');
    if (kDesc) {
      setTextIfChanged(kDesc, st.hasApiKey
        ? customApiT('Saved: ' + st.apiKeyPreview + ' (leave blank to keep).', '已保存密钥：' + st.apiKeyPreview + '（留空保持不变）。', '已儲存金鑰：' + st.apiKeyPreview + '（留空保持不變）。')
        : customApiT('Stored locally on device and sent to your relay.', '仅保存在本机，自动随请求发送给中转站。', '僅儲存在本機，自動隨請求傳送給中轉站。'));
    }
    var fbEl = document.getElementById('agy-custom-api-feedback');
    if (fbEl && !fbEl.textContent) {
      fbEl.textContent = customApiT('Changes apply after relaunching the local engine.', '修改后点击“保存并重启引擎”生效。', '修改後點擊「儲存並重啟引擎」生效。');
    }
    var cachedModels = readNativeCustomApiModels();
    if (cachedModels.ok && Array.isArray(cachedModels.models) && cachedModels.models.length > 0 && cachedModels.baseUrl === st.baseUrl) {
      populateCustomApiModelDropdown(cachedModels.models, st.modelOverride);
    } else if (st.enabled && st.baseUrl && customApiAutoFetchedUrl !== st.baseUrl && !cachedModels.fetching) {
      triggerCustomApiModelFetch(true);
    }
  }
}


// ---------------------------------------------------------------------------
// Seamless Native Model Picker ("模型" / "Models") Fusion for Custom API
// ---------------------------------------------------------------------------

var customApiPickerAutoFetchUrl = '';
var customApiPickerPollTimer = null;
var customApiExpandedThinkingModel = '';
var customApiOrchestratorExpanded = false;

var SUBSCRIPTION_ORCHESTRATOR_MODELS = [
  'Gemini 4 Neon',
  'Gemini 4 Carbon',
  'Gemini 4 Hydrogen',
  'Claude Opus 5.5',
  'Claude Sonnet 5.5'
];

function thinkingShortLabel(level) {
  var l = String(level || 'medium').toLowerCase();
  if (l === 'off' || l === 'none') return customApiT('Off', '关', '關');
  if (l === 'low') return customApiT('Low', '低', '低');
  if (l === 'high') return customApiT('High', '高', '高');
  return customApiT('Med', '中', '中');
}

function makeProviderIconSvg(modelId) {
  var m = String(modelId || '').toLowerCase();
  var svgNS = 'http://www.w3.org/2000/svg';
  var svg = document.createElementNS(svgNS, 'svg');
  svg.setAttribute('width', '18');
  svg.setAttribute('height', '18');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('fill', 'none');
  svg.style.cssText = 'flex-shrink:0;display:block;';

  if (m.indexOf('claude') >= 0) {
    // Anthropic warm terracotta starburst
    var p1 = document.createElementNS(svgNS, 'path');
    p1.setAttribute('d', 'M12 2v20M2 12h20M4.93 4.93l14.14 14.14M19.07 4.93L4.93 19.07');
    p1.setAttribute('stroke', '#d97757');
    p1.setAttribute('stroke-width', '2.1');
    p1.setAttribute('stroke-linecap', 'round');
    svg.appendChild(p1);
  } else if (m.indexOf('gemini') >= 0) {
    // Gemini 4-point sparkle
    var p2 = document.createElementNS(svgNS, 'path');
    p2.setAttribute('d', 'M12 2C12.8 7.5 16.5 11.2 22 12C16.5 12.8 12.8 16.5 12 22C11.2 16.5 7.5 12.8 2 12C7.5 11.2 11.2 7.5 12 2Z');
    p2.setAttribute('fill', '#60a5fa');
    svg.appendChild(p2);
  } else {
    // Clean geometric API / OpenAI node icon
    var c1 = document.createElementNS(svgNS, 'circle');
    c1.setAttribute('cx', '12');
    c1.setAttribute('cy', '12');
    c1.setAttribute('r', '7.5');
    c1.setAttribute('stroke', '#34d399');
    c1.setAttribute('stroke-width', '2');
    var c2 = document.createElementNS(svgNS, 'circle');
    c2.setAttribute('cx', '12');
    c2.setAttribute('cy', '12');
    c2.setAttribute('r', '2.5');
    c2.setAttribute('fill', '#34d399');
    svg.appendChild(c1);
    svg.appendChild(c2);
  }
  return svg;
}

function isModelPickerHeaderText(txt) {
  var t = String(txt || '').trim();
  return t === '模型' || t === 'Models' || t === 'Model' || t === 'モデル' || t === '모델';
}

function findOpenModelPickerContainer() {
  try {
    var nodes = document.querySelectorAll('div, span, h1, h2, h3, h4, p');
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el.childElementCount > 0) continue;
      if (!isModelPickerHeaderText(el.textContent)) continue;
      var cur = el.parentElement;
      for (var depth = 0; cur && depth < 6; depth++) {
        var txt = cur.textContent || '';
        if (txt.indexOf('Gemini') >= 0 || txt.indexOf('Claude') >= 0 ||
            txt.indexOf('檢視使用量') >= 0 || txt.indexOf('查看用量') >= 0 ||
            txt.indexOf('View Usage') >= 0 || txt.indexOf('View usage') >= 0) {
          var rect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
          if (!rect || (rect.width > 160 && rect.height > 120)) {
            return { container: cur, headerNode: el };
          }
        }
        cur = cur.parentElement;
      }
    }
  } catch (e) {}
  return null;
}

function hookNativePickerRefreshButton(headerBar) {
  if (!headerBar) return;
  try {
    var btns = headerBar.querySelectorAll('button, [role="button"], svg');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (b.getAttribute('data-agy-refresh-hooked') === '1') continue;
      b.setAttribute('data-agy-refresh-hooked', '1');
      b.addEventListener('click', function() {
        var curSt = readNativeCustomApiSettings();
        if (!curSt.enabled || !curSt.baseUrl) return;
        if (window.Android && typeof window.Android.fetchCustomApiModels === 'function') {
          window.Android.fetchCustomApiModels(curSt.protocol || 'auto', curSt.baseUrl, '', true);
          pollPickerCustomModels();
        }
      });
    }
  } catch (e) {}
}

function pollPickerCustomModels() {
  if (customApiPickerPollTimer) {
    clearInterval(customApiPickerPollTimer);
    customApiPickerPollTimer = null;
  }
  var ticks = 0;
  customApiPickerPollTimer = setInterval(function() {
    ticks++;
    var ms = readNativeCustomApiModels();
    if (!ms.fetching || ticks > 60) {
      clearInterval(customApiPickerPollTimer);
      customApiPickerPollTimer = null;
      var wrap = document.getElementById('agy-model-picker-fused-list');
      if (wrap) {
        renderFusedModelPicker(wrap, readNativeCustomApiSettings(), ms);
      }
    }
  }, 250);
}

function makeEffortPillBar(currentLevel, onSelect) {
  var bar = document.createElement('div');
  bar.style.cssText = 'display:flex;align-items:center;gap:6px;padding:4px 16px 10px 42px;';
  var levels = [
    { v: 'off', t: customApiT('Off', '关闭', '關閉') },
    { v: 'low', t: customApiT('Low', '低', '低') },
    { v: 'medium', t: customApiT('Medium', '中', '中') },
    { v: 'high', t: customApiT('High', '高', '高') }
  ];
  var norm = String(currentLevel || 'medium').toLowerCase();
  for (var i = 0; i < levels.length; i++) {
    (function(lv) {
      var active = (lv.v === norm);
      var pill = document.createElement('button');
      pill.type = 'button';
      pill.textContent = lv.t;
      pill.style.cssText = 'padding:4px 10px;border-radius:9999px;font-size:12px;line-height:1.2;cursor:pointer;border:1px solid '
        + (active ? 'rgba(96,165,250,0.75)' : 'rgba(148,163,184,0.28)')
        + ';background:' + (active ? 'rgba(59,130,246,0.22)' : 'transparent')
        + ';color:inherit;font-weight:' + (active ? '600' : '400') + ';';
      pill.addEventListener('click', function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        onSelect(lv.v);
      });
      bar.appendChild(pill);
    })(levels[i]);
  }
  return bar;
}

function renderFusedModelPicker(wrap, st, modelsState) {
  if (!wrap) return;
  while (wrap.firstChild) wrap.removeChild(wrap.firstChild);

  var list = [];
  var seen = {};
  var activeModel = String(st.modelOverride || '').trim();
  if (activeModel) {
    seen[activeModel] = true;
    list.push(activeModel);
  }
  if (modelsState && modelsState.ok && Array.isArray(modelsState.models)) {
    for (var i = 0; i < modelsState.models.length; i++) {
      var id = String(modelsState.models[i] || '').trim();
      if (!id || seen[id]) continue;
      seen[id] = true;
      list.push(id);
    }
  }

  // 1. Custom API model rows fused directly in native row style
  if (list.length === 0) {
    var emptyRow = document.createElement('div');
    emptyRow.style.cssText = 'padding:10px 16px;font-size:13px;opacity:0.65;';
    emptyRow.textContent = modelsState && modelsState.fetching
      ? customApiT('Loading custom API models...', '正在拉取自定义 API 模型...', '正在拉取自訂 API 模型...')
      : customApiT('No models returned from custom API (tap ↻ to retry).', '自定义 API 未返回模型列表（点击右上角刷新重试）。', '自訂 API 未回傳模型列表（點擊右上角重新整理重試）。');
    wrap.appendChild(emptyRow);
  } else {
    var listScroller = document.createElement('div');
    listScroller.style.cssText = 'max-height:260px;overflow-y:auto;';
    for (var j = 0; j < list.length; j++) {
      (function(modelId) {
        var isSelected = activeModel ? (modelId === activeModel) : (j === 0);
        var rowWrap = document.createElement('div');
        rowWrap.style.cssText = 'display:flex;flex-direction:column;';

        var row = document.createElement('div');
        row.setAttribute('role', 'button');
        row.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 16px;cursor:pointer;user-select:none;';

        var left = document.createElement('div');
        left.style.cssText = 'display:flex;align-items:center;gap:10px;min-width:0;flex:1;';
        left.appendChild(makeProviderIconSvg(modelId));

        var nameSpan = document.createElement('span');
        nameSpan.style.cssText = 'font-size:15px;line-height:1.35;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-weight:' + (isSelected ? '500' : '400') + ';';
        nameSpan.textContent = modelId;
        left.appendChild(nameSpan);

        var effBtn = document.createElement('button');
        effBtn.type = 'button';
        effBtn.textContent = thinkingShortLabel(st.thinkingLevel);
        effBtn.style.cssText = 'padding:1px 6px;border-radius:6px;border:none;background:transparent;color:inherit;opacity:0.68;font-size:13px;cursor:pointer;flex-shrink:0;';
        effBtn.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          customApiExpandedThinkingModel = (customApiExpandedThinkingModel === modelId) ? '' : modelId;
          renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
        });
        left.appendChild(effBtn);

        var right = document.createElement('div');
        right.style.cssText = 'display:flex;align-items:center;gap:10px;flex-shrink:0;';
        if (isSelected) {
          var chk = document.createElement('span');
          chk.style.cssText = 'font-size:15px;font-weight:600;opacity:0.95;';
          chk.textContent = '✓';
          right.appendChild(chk);
        }
        var chev = document.createElement('span');
        chev.style.cssText = 'font-size:16px;opacity:0.55;padding:0 2px;cursor:pointer;';
        chev.textContent = (customApiExpandedThinkingModel === modelId) ? '⌄' : '›';
        chev.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          customApiExpandedThinkingModel = (customApiExpandedThinkingModel === modelId) ? '' : modelId;
          renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
        });
        right.appendChild(chev);

        row.appendChild(left);
        row.appendChild(right);

        row.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          try {
            if (window.Android && typeof window.Android.setCustomApiModelOverride === 'function') {
              window.Android.setCustomApiModelOverride(modelId);
            }
            var mInp = document.getElementById('agy-custom-api-model');
            if (mInp) mInp.value = modelId;
            var nextSt = readNativeCustomApiSettings();
            nextSt.modelOverride = modelId;
            renderFusedModelPicker(wrap, nextSt, readNativeCustomApiModels());
          } catch (e) {
            warn('customApi.selectModel', e);
          }
        });

        rowWrap.appendChild(row);

        // Inline Thinking Effort selector when expanded
        if (customApiExpandedThinkingModel === modelId) {
          rowWrap.appendChild(makeEffortPillBar(st.thinkingLevel, function(newLevel) {
            try {
              if (window.Android && typeof window.Android.setCustomApiThinkingLevel === 'function') {
                window.Android.setCustomApiThinkingLevel(newLevel);
              }
              if (window.Android && typeof window.Android.setCustomApiModelOverride === 'function') {
                window.Android.setCustomApiModelOverride(modelId);
              }
              customApiExpandedThinkingModel = '';
              var nextSt = readNativeCustomApiSettings();
              nextSt.modelOverride = modelId;
              nextSt.thinkingLevel = newLevel;
              renderFusedModelPicker(wrap, nextSt, readNativeCustomApiModels());
            } catch (e) {
              warn('customApi.setThinking', e);
            }
          }));
        }

        listScroller.appendChild(rowWrap);
      })(list[j]);
    }
    wrap.appendChild(listScroller);
  }

  // 2. Native-styled Orchestrator row with strict 2-choice (Custom API model vs Subscription model)
  var orchMode = st.orchestratorMode === 'subscription' ? 'subscription' : 'custom_api';
  var orchModel = st.orchestratorModel || (orchMode === 'subscription' ? SUBSCRIPTION_ORCHESTRATOR_MODELS[0] : (activeModel || (list[0] || '')));
  var orchThinking = st.orchestratorThinking || 'high';

  var orchRow = document.createElement('div');
  orchRow.setAttribute('role', 'button');
  orchRow.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 16px 11px 44px;cursor:pointer;user-select:none;';

  var orchLeft = document.createElement('div');
  orchLeft.style.cssText = 'display:flex;align-items:center;gap:8px;min-width:0;flex:1;';
  var orchTitle = document.createElement('span');
  orchTitle.style.cssText = 'font-size:15px;opacity:0.9;white-space:nowrap;';
  orchTitle.textContent = customApiT('Orchestrator', '编排器', '編排器');

  var orchName = document.createElement('span');
  orchName.style.cssText = 'font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';
  orchName.textContent = orchModel || customApiT('Not set', '未选择', '未選擇');

  var orchEff = document.createElement('span');
  orchEff.style.cssText = 'font-size:13px;opacity:0.65;flex-shrink:0;';
  orchEff.textContent = thinkingShortLabel(orchThinking);

  var orchBadge = document.createElement('span');
  orchBadge.style.cssText = 'font-size:11px;padding:1px 6px;border-radius:9999px;border:1px solid rgba(148,163,184,0.32);opacity:0.8;flex-shrink:0;';
  orchBadge.textContent = orchMode === 'subscription'
    ? customApiT('Sub', '订阅', '訂閱')
    : 'API';

  orchLeft.appendChild(orchTitle);
  orchLeft.appendChild(orchName);
  orchLeft.appendChild(orchEff);
  orchLeft.appendChild(orchBadge);

  var orchChev = document.createElement('span');
  orchChev.style.cssText = 'font-size:16px;opacity:0.55;flex-shrink:0;';
  orchChev.textContent = customApiOrchestratorExpanded ? '⌄' : '›';

  orchRow.appendChild(orchLeft);
  orchRow.appendChild(orchChev);
  orchRow.addEventListener('click', function(ev) {
    ev.preventDefault();
    ev.stopPropagation();
    customApiOrchestratorExpanded = !customApiOrchestratorExpanded;
    renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
  });
  wrap.appendChild(orchRow);

  // Expanded Orchestrator 2-choice (二选一) panel
  if (customApiOrchestratorExpanded) {
    var orchPanel = document.createElement('div');
    orchPanel.style.cssText = 'margin:2px 16px 10px 44px;padding:10px;border-radius:10px;border:1px solid rgba(148,163,184,0.22);background:rgba(148,163,184,0.06);display:flex;flex-direction:column;gap:8px;';

    // Strictly 2 mutually exclusive tabs: Custom API Models vs Subscription Models
    var tabBar = document.createElement('div');
    tabBar.style.cssText = 'display:flex;gap:6px;';
    var modes = [
      { id: 'custom_api', label: customApiT('API Models', 'API 内模型', 'API 內模型') },
      { id: 'subscription', label: customApiT('Subscription', '订阅内模型', '訂閱內模型') }
    ];
    for (var mIdx = 0; mIdx < modes.length; mIdx++) {
      (function(md) {
        var active = (orchMode === md.id);
        var tb = document.createElement('button');
        tb.type = 'button';
        tb.textContent = md.label;
        tb.style.cssText = 'flex:1;padding:6px 8px;border-radius:8px;font-size:12px;cursor:pointer;border:1px solid '
          + (active ? 'rgba(96,165,250,0.7)' : 'rgba(148,163,184,0.25)')
          + ';background:' + (active ? 'rgba(59,130,246,0.2)' : 'transparent')
          + ';color:inherit;font-weight:' + (active ? '600' : '400') + ';';
        tb.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          var defModel = md.id === 'subscription'
            ? SUBSCRIPTION_ORCHESTRATOR_MODELS[0]
            : (list[0] || activeModel || '');
          if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
            window.Android.setCustomApiOrchestrator(md.id, defModel, orchThinking);
          }
          var ns = readNativeCustomApiSettings();
          ns.orchestratorMode = md.id;
          ns.orchestratorModel = defModel;
          renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
        });
        tabBar.appendChild(tb);
      })(modes[mIdx]);
    }
    orchPanel.appendChild(tabBar);

    // Candidate models strictly scoped to the selected mode (2选1)
    var candidates = (orchMode === 'subscription') ? SUBSCRIPTION_ORCHESTRATOR_MODELS : list;
    var candWrap = document.createElement('div');
    candWrap.style.cssText = 'display:flex;flex-direction:column;gap:2px;max-height:150px;overflow-y:auto;';
    for (var cIdx = 0; cIdx < candidates.length; cIdx++) {
      (function(cModel) {
        var cSel = (cModel === orchModel);
        var cBtn = document.createElement('button');
        cBtn.type = 'button';
        cBtn.style.cssText = 'display:flex;align-items:center;justify-content:space-between;width:100%;padding:7px 8px;border:none;border-radius:7px;background:'
          + (cSel ? 'rgba(59,130,246,0.16)' : 'transparent')
          + ';color:inherit;font-size:13px;text-align:left;cursor:pointer;';
        var cLbl = document.createElement('span');
        cLbl.style.cssText = 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';
        cLbl.textContent = cModel;
        var cChk = document.createElement('span');
        cChk.style.cssText = 'font-size:13px;font-weight:600;flex-shrink:0;';
        cChk.textContent = cSel ? '✓' : '';
        cBtn.appendChild(cLbl);
        cBtn.appendChild(cChk);
        cBtn.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
            window.Android.setCustomApiOrchestrator(orchMode, cModel, orchThinking);
          }
          var ns = readNativeCustomApiSettings();
          ns.orchestratorMode = orchMode;
          ns.orchestratorModel = cModel;
          renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
        });
        candWrap.appendChild(cBtn);
      })(candidates[cIdx]);
    }
    orchPanel.appendChild(candWrap);

    // Orchestrator thinking effort selector
    var orchEffWrap = makeEffortPillBar(orchThinking, function(newEff) {
      if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
        window.Android.setCustomApiOrchestrator(orchMode, orchModel, newEff);
      }
      var ns = readNativeCustomApiSettings();
      ns.orchestratorThinking = newEff;
      renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
    });
    orchEffWrap.style.padding = '2px 0 0 0';
    orchPanel.appendChild(orchEffWrap);

    wrap.appendChild(orchPanel);
  }

  // Subtle native separator between Custom API models and official subscription models below
  var sep = document.createElement('div');
  sep.style.cssText = 'height:1px;margin:4px 16px;background:rgba(148,163,184,0.18);';
  wrap.appendChild(sep);
}

function injectCustomApiIntoModelPicker() {
  try {
    var st = readNativeCustomApiSettings();
    var existing = document.getElementById('agy-model-picker-fused-list');
    if (!st.enabled || !st.baseUrl) {
      if (existing && existing.parentElement) existing.parentElement.removeChild(existing);
      return;
    }

    var found = findOpenModelPickerContainer();
    if (!found || !found.container) return;

    var container = found.container;
    var headerBar = found.headerNode.parentElement;
    hookNativePickerRefreshButton(headerBar);

    var wrap = container.querySelector('#agy-model-picker-fused-list');
    if (!wrap) {
      wrap = document.createElement('div');
      wrap.id = 'agy-model-picker-fused-list';
      wrap.style.cssText = 'display:flex;flex-direction:column;';
      if (headerBar && headerBar.parentElement && container.contains(headerBar)) {
        headerBar.parentElement.insertBefore(wrap, headerBar.nextSibling);
      } else {
        container.insertBefore(wrap, container.firstChild);
      }
    }

    var modelsState = readNativeCustomApiModels();
    if ((!modelsState.ok || !Array.isArray(modelsState.models) || modelsState.models.length === 0 || modelsState.baseUrl !== st.baseUrl)
        && !modelsState.fetching && customApiPickerAutoFetchUrl !== st.baseUrl) {
      customApiPickerAutoFetchUrl = st.baseUrl;
      if (window.Android && typeof window.Android.fetchCustomApiModels === 'function') {
        window.Android.fetchCustomApiModels(st.protocol || 'auto', st.baseUrl, '', true);
        pollPickerCustomModels();
      }
    }

    renderFusedModelPicker(wrap, st, readNativeCustomApiModels());
  } catch (e) {
    warn('customApi.modelPicker', e);
  }
}

(function installCustomApiModelPickerObserver() {
  if (typeof window === 'undefined' || window.__AG_CUSTOM_API_PICKER_OBS__) return;
  window.__AG_CUSTOM_API_PICKER_OBS__ = true;
  var scheduled = false;
  function scheduleCheck() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(function() {
      scheduled = false;
      injectCustomApiIntoModelPicker();
    }, 150);
  }
  try {
    var obs = new MutationObserver(function(mutations) {
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
          scheduleCheck();
          return;
        }
      }
    });
    if (document.body) {
      obs.observe(document.body, { childList: true, subtree: true });
    } else {
      document.addEventListener('DOMContentLoaded', function() {
        if (document.body) obs.observe(document.body, { childList: true, subtree: true });
      });
    }
  } catch (e) {}
})();
