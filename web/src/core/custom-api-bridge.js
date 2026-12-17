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
