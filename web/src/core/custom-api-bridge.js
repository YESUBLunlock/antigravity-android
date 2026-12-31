/**
 * core/custom-api-bridge.js - Fuses Custom API / relay settings directly into
 * official Settings -> Models alongside API Keys & Orchestrator Settings.
 *
 * - Official Gemini API Key (BYOK) works natively with zero proxy overhead when
 *   Custom API is disabled.
 * - When enabled, supports Gemini Native (/v1beta zero-reparse passthrough),
 *   OpenAI Chat, OpenAI Responses, and Anthropic Messages relays.
 * - Orchestrator fields follow Antigravity's native Planner + Executor model
 *   architecture rather than injecting a detached model-picker extension.
 */

function customApiLang() {
  try {
    var l = (window.__AG_RESOLVED_LANG__ || window.__AG_LANG__ || (navigator && navigator.language) || 'en').toLowerCase();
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

function readNativeCustomApiSettings() {
  var fallback = {
    enabled: false,
    protocol: 'auto',
    resolvedProtocol: 'openai',
    baseUrl: '',
    hasApiKey: false,
    apiKeyPreview: '',
    modelOverride: '',
    thinkingLevel: 'auto',
    orchestratorModel: '',
    executorModel: '',
    proxyActive: false,
    effectiveEndpoint: ''
  };
  try {
    if (window.Android && typeof window.Android.getCustomApiSettingsJson === 'function') {
      var raw = window.Android.getCustomApiSettingsJson();
      if (raw && typeof raw === 'string') {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          return {
            enabled: !!parsed.enabled,
            protocol: String(parsed.protocol || 'auto'),
            resolvedProtocol: String(parsed.resolvedProtocol || 'openai'),
            baseUrl: String(parsed.baseUrl || ''),
            hasApiKey: !!parsed.hasApiKey,
            apiKeyPreview: String(parsed.apiKeyPreview || ''),
            modelOverride: String(parsed.modelOverride || ''),
            thinkingLevel: String(parsed.thinkingLevel || 'auto'),
            orchestratorModel: String(parsed.orchestratorModel || ''),
            executorModel: String(parsed.executorModel || ''),
            proxyActive: !!parsed.proxyActive,
            effectiveEndpoint: String(parsed.effectiveEndpoint || '')
          };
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
      if (raw && typeof raw === 'string') {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') return parsed;
      }
    }
  } catch (e) {}
  return { fetching: false, ok: false, models: [] };
}

function styleCustomApiSwitch(btn, on) {
  if (!btn) return;
  btn.setAttribute('aria-checked', on ? 'true' : 'false');
  btn.style.cssText = 'position:relative;display:inline-flex;align-items:center;width:40px;height:22px;border-radius:9999px;border:none;padding:2px;cursor:pointer;flex-shrink:0;transition:background-color 150ms ease;background-color:'
    + (on ? '#3b82f6' : 'rgba(148,163,184,0.35)') + ';';
  var thumb = btn.firstChild;
  if (thumb && thumb.style) {
    thumb.style.cssText = 'display:block;width:18px;height:18px;border-radius:9999px;background:#ffffff;box-shadow:0 1px 2px rgba(0,0,0,0.28);transition:transform 150ms ease;transform:translateX('
      + (on ? '18px' : '0px') + ');';
  }
}

function protectCustomApiInput(el, sec) {
  if (!el || !sec) return;
  el.addEventListener('focus', function() {
    sec.setAttribute('data-focused', '1');
  });
  el.addEventListener('blur', function() {
    setTimeout(function() {
      var active = document.activeElement;
      if (!active || !sec.contains(active)) {
        sec.setAttribute('data-focused', '0');
      }
    }, 120);
  });
  el.addEventListener('input', function() {
    sec.setAttribute('data-dirty', '1');
  });
}

var customApiModelPollTimer = null;

function populateModelDatalistAndSelect(models, currentVal) {
  var sel = document.getElementById('agy-custom-api-model-select');
  var dl = document.getElementById('agy-custom-api-models-datalist');
  if (dl) {
    while (dl.firstChild) dl.removeChild(dl.firstChild);
    if (Array.isArray(models)) {
      for (var d = 0; d < models.length; d++) {
        var optD = document.createElement('option');
        optD.value = String(models[d] || '').trim();
        if (optD.value) dl.appendChild(optD);
      }
    }
  }
  if (!sel) return;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && document.activeElement === sel) return;

  var prev = currentVal !== undefined
    ? String(currentVal || '')
    : (document.getElementById('agy-custom-api-model') ? document.getElementById('agy-custom-api-model').value : '');

  while (sel.firstChild) sel.removeChild(sel.firstChild);

  var defOpt = document.createElement('option');
  defOpt.value = '';
  defOpt.textContent = (models && models.length > 0)
    ? customApiT('— Keep default / Select fetched model (' + models.length + ') —', '— 不覆盖 / 从已获取模型中选择 (' + models.length + ') —', '— 不覆蓋 / 從已取得模型中選擇 (' + models.length + ') —')
    : customApiT('— Tap "Fetch Models" to load list —', '— 点击“获取模型”自动拉取列表 —', '— 點擊「取得模型」自動拉取列表 —');
  sel.appendChild(defOpt);

  var foundPrev = false;
  if (Array.isArray(models)) {
    for (var i = 0; i < models.length; i++) {
      var id = String(models[i] || '').trim();
      if (!id) continue;
      var o = document.createElement('option');
      o.value = id;
      o.textContent = id;
      if (id === prev) foundPrev = true;
      sel.appendChild(o);
    }
  }
  sel.value = foundPrev ? prev : '';
}

function triggerCustomApiModelFetch() {
  var urlEl = document.getElementById('agy-custom-api-base-url');
  var protoEl = document.getElementById('agy-custom-api-protocol');
  var keyEl = document.getElementById('agy-custom-api-key');
  var fetchBtn = document.getElementById('agy-custom-api-fetch-btn');
  var modelDesc = document.getElementById('agy-custom-api-model-desc');
  var baseUrl = urlEl ? String(urlEl.value || '').trim() : '';
  if (!baseUrl) {
    if (modelDesc) {
      modelDesc.textContent = customApiT('Enter API Base URL first, then fetch models.', '请先填写 API Base URL 再获取模型列表。', '請先填寫 API Base URL 再取得模型列表。');
    }
    return;
  }
  var protocol = protoEl ? String(protoEl.value || 'auto') : 'auto';
  var apiKey = keyEl ? String(keyEl.value || '').trim() : '';
  var st = readNativeCustomApiSettings();
  var keepExistingKey = (apiKey === '' && st.hasApiKey);
  if (!window.Android || typeof window.Android.fetchCustomApiModels !== 'function') return;

  if (fetchBtn) {
    fetchBtn.disabled = true;
    fetchBtn.textContent = customApiT('Fetching...', '获取中...', '取得中...');
  }
  if (modelDesc) {
    modelDesc.textContent = customApiT('Fetching available models from relay...', '正在从接口拉取可用模型列表...', '正在從介面拉取可用模型列表...');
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
    if (!res.fetching || ticks > 60) {
      clearInterval(customApiModelPollTimer);
      customApiModelPollTimer = null;
      var btn = document.getElementById('agy-custom-api-fetch-btn');
      if (btn) {
        btn.disabled = false;
        btn.textContent = customApiT('Fetch Models', '获取模型', '取得模型');
      }
      var desc = document.getElementById('agy-custom-api-model-desc');
      if (res.ok && Array.isArray(res.models) && res.models.length > 0) {
        populateModelDatalistAndSelect(res.models);
        if (desc) {
          desc.textContent = customApiT(
            'Loaded ' + res.models.length + ' models (' + (res.protocol || protocol) + '). Select below or type any model ID.',
            '已拉取 ' + res.models.length + ' 个模型（' + (res.protocol || protocol) + '），可直接选择或手动输入。',
            '已拉取 ' + res.models.length + ' 個模型（' + (res.protocol || protocol) + '），可直接選擇或手動輸入。'
          );
        }
      } else {
        populateModelDatalistAndSelect([]);
        if (desc) {
          desc.textContent = customApiT(
            'Fetch failed: ' + (res.error || 'empty list') + ' (you can still type a model ID manually).',
            '拉取失败：' + (res.error || '列表为空') + '（仍可手动输入模型 ID）。',
            '拉取失敗：' + (res.error || '列表為空') + '（仍可手動輸入模型 ID）。'
          );
        }
      }
    }
  }, 250);
}

function findModelsSettingsMount() {
  if (typeof document === 'undefined') return null;
  var quota = document.getElementById('models-quota')
    || document.querySelector('[data-testid="models-quota-section"]');
  if (quota) {
    var target = quota;
    if (target.parentElement
        && target.parentElement.childElementCount === 1
        && String(target.parentElement.className || '').indexOf('w-full') >= 0) {
      target = target.parentElement;
    }
    if (target.parentElement) {
      return { container: target.parentElement, beforeNode: target };
    }
  }
  var plan = document.getElementById('models-plan');
  if (plan) {
    var cur = plan.parentElement;
    for (var i = 0; cur && i < 4; i++) {
      if (cur.parentElement && cur.parentElement.childElementCount >= 2) {
        return { container: cur.parentElement, beforeNode: null };
      }
      cur = cur.parentElement;
    }
  }
  return null;
}

function saveCustomApiForm(relaunchAfter) {
  var sec = document.getElementById('agy-settings-custom-api-section');
  var toggleBtn = document.getElementById('agy-custom-api-enable-toggle');
  var protoSel = document.getElementById('agy-custom-api-protocol');
  var urlInp = document.getElementById('agy-custom-api-base-url');
  var keyInp = document.getElementById('agy-custom-api-key');
  var modelInp = document.getElementById('agy-custom-api-model');
  var thinkSel = document.getElementById('agy-custom-api-thinking');
  var plannerInp = document.getElementById('agy-custom-api-planner');
  var executorInp = document.getElementById('agy-custom-api-executor');
  var note = document.getElementById('agy-custom-api-note');
  if (!sec || !toggleBtn || !protoSel || !urlInp || !keyInp || !modelInp) return;

  var nextEnabled = toggleBtn.getAttribute('aria-checked') === 'true';
  var nextProto = protoSel.value || 'auto';
  var nextUrl = (urlInp.value || '').trim();
  var rawKey = (keyInp.value || '').trim();
  var stNow = readNativeCustomApiSettings();
  var keepKey = (rawKey === '' && stNow.hasApiKey);
  var nextModel = (modelInp.value || '').trim();
  var nextThink = thinkSel ? (thinkSel.value || 'auto') : 'auto';
  var nextPlanner = plannerInp ? (plannerInp.value || '').trim() : '';
  var nextExecutor = executorInp ? (executorInp.value || '').trim() : '';

  if (nextEnabled && !nextUrl) {
    if (note) {
      note.textContent = customApiT(
        'Please enter a valid API Base URL before enabling Custom API (or disable it to use official Gemini API Key above).',
        '启用自定义 API 前请先填写有效的 API Base URL（若使用官方 Gemini API Key，关闭此开关直接用上方原生入口即可）。',
        '啟用自訂 API 前請先填寫有效的 API Base URL（若使用官方 Gemini API Key，關閉此開關直接用上方原生入口即可）。'
      );
    }
    return;
  }

  try {
    if (window.Android && typeof window.Android.setCustomApiSettings === 'function') {
      window.Android.setCustomApiSettings(nextEnabled, nextProto, nextUrl, rawKey, keepKey, nextModel);
    }
    if (window.Android && typeof window.Android.setCustomApiThinkingLevel === 'function') {
      window.Android.setCustomApiThinkingLevel(nextThink);
    }
    if (window.Android && typeof window.Android.setCustomApiOrchestratorModels === 'function') {
      window.Android.setCustomApiOrchestratorModels(nextPlanner, nextExecutor);
    }
    keyInp.value = '';
    sec.setAttribute('data-dirty', '0');
    sec.setAttribute('data-toggle-touched', '0');
    sec.setAttribute('data-focused', '0');
    renderSettingsCustomApiSection();

    if (relaunchAfter && window.Android && typeof window.Android.relaunchApp === 'function') {
      if (note) {
        note.textContent = customApiT('Saved. Restarting app to apply...', '已保存，正在重启应用以生效...', '已儲存，正在重啟應用程式以生效...');
      }
      setTimeout(function() {
        try { window.Android.relaunchApp(); } catch (e) {}
      }, 150);
    } else if (note) {
      note.textContent = customApiT(
        'Saved. Tap "Save & Restart" if you toggled Custom API on/off or changed the endpoint.',
        '已保存。切换开关或修改地址后，点击“保存并重启”即可立即生效。',
        '已儲存。切換開關或修改位址後，點擊「儲存並重啟」即可立即生效。'
      );
    }
  } catch (e) {
    warn('customApi.save', e);
  }
}

function renderSettingsCustomApiSection() {
  if (typeof document === 'undefined') return;
  var mount = findModelsSettingsMount();
  if (!mount || !mount.container) return;

  var container = mount.container;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && sec.parentElement === container) {
    var active = document.activeElement;
    if ((active && sec.contains(active)) || sec.getAttribute('data-focused') === '1') {
      return;
    }
  }

  var isNew = !sec;
  if (isNew) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-custom-api-section';
    sec.className = 'space-y-2 w-full';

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

    var subtitle = document.createElement('p');
    subtitle.id = 'agy-settings-custom-api-subtitle';
    subtitle.className = 'm-0 text-sm text-muted-foreground';
    hdrWrap.appendChild(subtitle);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    var fieldStyle = 'box-sizing:border-box;width:100%;padding:8px 10px;border-radius:8px;font-size:13px;line-height:1.4;outline:none;';

    var datalist = document.createElement('datalist');
    datalist.id = 'agy-custom-api-models-datalist';
    sec.appendChild(datalist);

    // Row 1: Enable Custom API / Relay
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

    // Row 2: Protocol
    var protoRow = document.createElement('div');
    protoRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var protoTitle = document.createElement('span');
    protoTitle.id = 'agy-custom-api-proto-title';
    var protoSel = document.createElement('select');
    protoSel.id = 'agy-custom-api-protocol';
    protoSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    protoSel.style.cssText = fieldStyle;
    var opts = [
      { v: 'auto', t: 'Auto-Detect / 自动识别' },
      { v: 'gemini', t: 'Gemini Native (/v1beta 直通)' },
      { v: 'openai', t: 'OpenAI Chat (/v1/chat/completions)' },
      { v: 'openai_responses', t: 'OpenAI Responses (/v1/responses)' },
      { v: 'anthropic', t: 'Anthropic Messages (/v1/messages)' }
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
    var protoDesc = document.createElement('span');
    protoDesc.id = 'agy-custom-api-proto-desc';
    protoDesc.className = 'text-sm text-muted-foreground';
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

    // Row 4: API Key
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

    // Row 5: Main Model + Fetch Models
    var modelRow = document.createElement('div');
    modelRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var modelTop = document.createElement('div');
    modelTop.className = 'flex items-center justify-between gap-2';
    var modelLbl = document.createElement('label');
    modelLbl.id = 'agy-custom-api-model-label';
    modelLbl.htmlFor = 'agy-custom-api-model';
    var fetchBtn = document.createElement('button');
    fetchBtn.id = 'agy-custom-api-fetch-btn';
    fetchBtn.type = 'button';
    fetchBtn.className = 'px-2.5 py-0.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    fetchBtn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      triggerCustomApiModelFetch();
    });
    modelTop.appendChild(modelLbl);
    modelTop.appendChild(fetchBtn);

    var modelSel = document.createElement('select');
    modelSel.id = 'agy-custom-api-model-select';
    modelSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    modelSel.style.cssText = fieldStyle;
    modelSel.addEventListener('change', function() {
      var mInp = document.getElementById('agy-custom-api-model');
      if (mInp && modelSel.value) {
        mInp.value = modelSel.value;
        sec.setAttribute('data-dirty', '1');
      }
    });

    var modelInp = document.createElement('input');
    modelInp.id = 'agy-custom-api-model';
    modelInp.type = 'text';
    modelInp.setAttribute('list', 'agy-custom-api-models-datalist');
    modelInp.placeholder = 'gemini-2.5-pro / deepseek-reasoner / claude-sonnet-4-5';
    modelInp.autocomplete = 'off';
    modelInp.spellcheck = false;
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

    // Row 6: Thinking Depth
    var thinkRow = document.createElement('div');
    thinkRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var thinkLbl = document.createElement('label');
    thinkLbl.id = 'agy-custom-api-thinking-label';
    thinkLbl.htmlFor = 'agy-custom-api-thinking';
    var thinkSel = document.createElement('select');
    thinkSel.id = 'agy-custom-api-thinking';
    thinkSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    thinkSel.style.cssText = fieldStyle;
    var thinkOpts = [
      { v: 'auto', t: customApiT('Auto (Follow Native Level)', '跟随原生思考强度（推荐）', '跟隨原生思考強度（推薦）') },
      { v: 'off', t: customApiT('Off (Fastest TTFT)', '关闭思考（首字最快）', '關閉思考（首字最快）') },
      { v: 'minimal', t: customApiT('Minimal (1K budget)', '极简（1K 预算）', '極簡（1K 預算）') },
      { v: 'low', t: customApiT('Low (2K budget)', '低（2K 预算）', '低（2K 預算）') },
      { v: 'medium', t: customApiT('Medium (8K budget)', '中（8K 预算）', '中（8K 預算）') },
      { v: 'high', t: customApiT('High (16K budget)', '高（16K 预算）', '高（16K 預算）') },
      { v: 'xhigh', t: customApiT('XHigh (32K budget)', '超高（32K 预算）', '超高（32K 預算）') }
    ];
    for (var ti = 0; ti < thinkOpts.length; ti++) {
      var to = document.createElement('option');
      to.value = thinkOpts[ti].v;
      to.textContent = thinkOpts[ti].t;
      thinkSel.appendChild(to);
    }
    thinkSel.addEventListener('change', function() {
      sec.setAttribute('data-dirty', '1');
    });
    var thinkDesc = document.createElement('span');
    thinkDesc.id = 'agy-custom-api-thinking-desc';
    thinkDesc.className = 'text-sm text-muted-foreground';
    thinkRow.appendChild(thinkLbl);
    thinkRow.appendChild(thinkSel);
    thinkRow.appendChild(thinkDesc);
    card.appendChild(thinkRow);

    // Row 7: Orchestrator (Planner + Executor) Model Overrides
    var orchRow = document.createElement('div');
    orchRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var orchTitle = document.createElement('span');
    orchTitle.id = 'agy-custom-api-orch-title';
    var orchDesc = document.createElement('span');
    orchDesc.id = 'agy-custom-api-orch-desc';
    orchDesc.className = 'text-sm text-muted-foreground';

    var plannerLbl = document.createElement('label');
    plannerLbl.id = 'agy-custom-api-planner-label';
    plannerLbl.htmlFor = 'agy-custom-api-planner';
    plannerLbl.className = 'text-xs text-muted-foreground';
    var plannerInp = document.createElement('input');
    plannerInp.id = 'agy-custom-api-planner';
    plannerInp.type = 'text';
    plannerInp.setAttribute('list', 'agy-custom-api-models-datalist');
    plannerInp.placeholder = customApiT('Optional: stronger model for planning (blank = main model)', '可选：规划与审查用的大模型（留空跟随主模型）', '可選：規劃與審查用的大模型（留空跟隨主模型）');
    plannerInp.autocomplete = 'off';
    plannerInp.spellcheck = false;
    plannerInp.className = 'bg-secondary text-secondary-foreground border border-border';
    plannerInp.style.cssText = fieldStyle;
    protectCustomApiInput(plannerInp, sec);

    var executorLbl = document.createElement('label');
    executorLbl.id = 'agy-custom-api-executor-label';
    executorLbl.htmlFor = 'agy-custom-api-executor';
    executorLbl.className = 'text-xs text-muted-foreground';
    var executorInp = document.createElement('input');
    executorInp.id = 'agy-custom-api-executor';
    executorInp.type = 'text';
    executorInp.setAttribute('list', 'agy-custom-api-models-datalist');
    executorInp.placeholder = customApiT('Optional: faster model for execution (blank = main model)', '可选：搜索与编辑代码用的快模型（留空跟随主模型）', '可選：搜尋與編輯程式碼用的快模型（留空跟隨主模型）');
    executorInp.autocomplete = 'off';
    executorInp.spellcheck = false;
    executorInp.className = 'bg-secondary text-secondary-foreground border border-border';
    executorInp.style.cssText = fieldStyle;
    protectCustomApiInput(executorInp, sec);

    orchRow.appendChild(orchTitle);
    orchRow.appendChild(orchDesc);
    orchRow.appendChild(plannerLbl);
    orchRow.appendChild(plannerInp);
    orchRow.appendChild(executorLbl);
    orchRow.appendChild(executorInp);
    card.appendChild(orchRow);

    // Row 8: Actions (Save / Save & Restart / Reset)
    var actRow = document.createElement('div');
    actRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var btnRow = document.createElement('div');
    btnRow.className = 'flex items-center gap-2 flex-wrap';

    var saveRestartBtn = document.createElement('button');
    saveRestartBtn.id = 'agy-custom-api-save-restart-btn';
    saveRestartBtn.type = 'button';
    saveRestartBtn.style.cssText = 'background:#3b82f6;color:#ffffff;border:none;border-radius:9999px;padding:6px 14px;font-size:12px;font-weight:600;cursor:pointer;';
    saveRestartBtn.addEventListener('click', function() { saveCustomApiForm(true); });

    var saveBtn = document.createElement('button');
    saveBtn.id = 'agy-custom-api-save-btn';
    saveBtn.type = 'button';
    saveBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer';
    saveBtn.addEventListener('click', function() { saveCustomApiForm(false); });

    var resetBtn = document.createElement('button');
    resetBtn.id = 'agy-custom-api-reset-btn';
    resetBtn.type = 'button';
    resetBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer';
    resetBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.resetCustomApiSettings === 'function') {
          window.Android.resetCustomApiSettings();
        }
        sec.setAttribute('data-dirty', '0');
        sec.setAttribute('data-toggle-touched', '0');
        sec.setAttribute('data-focused', '0');
        populateModelDatalistAndSelect([], '');
        renderSettingsCustomApiSection();
        var noteEl = document.getElementById('agy-custom-api-note');
        if (noteEl) {
          noteEl.textContent = customApiT(
            'Reset to official defaults. Restart app to apply.',
            '已恢复官方默认配置，重启应用后生效。',
            '已恢復官方預設配置，重啟應用程式後生效。'
          );
        }
      } catch (e) {
        warn('customApi.reset', e);
      }
    });

    btnRow.appendChild(saveRestartBtn);
    btnRow.appendChild(saveBtn);
    btnRow.appendChild(resetBtn);

    var note = document.createElement('span');
    note.id = 'agy-custom-api-note';
    note.className = 'text-xs text-muted-foreground';

    actRow.appendChild(btnRow);
    actRow.appendChild(note);
    card.appendChild(actRow);

    sec.appendChild(hdrWrap);
    sec.appendChild(card);

    container.insertBefore(sec, mount.beforeNode || null);
  } else if (sec.parentElement !== container) {
    container.insertBefore(sec, mount.beforeNode || null);
  }

  // Sync labels & persisted values
  var st = readNativeCustomApiSettings();
  var dirty = sec.getAttribute('data-dirty') === '1';

  var h3El = document.getElementById('agy-settings-custom-api-h3');
  if (h3El) h3El.textContent = customApiT('Custom API & Relay', '自定义 API 与中转站', '自訂 API 與中轉站');

  var subEl = document.getElementById('agy-settings-custom-api-subtitle');
  if (subEl) {
    subEl.textContent = customApiT(
      'Use official Gemini API Key above for zero-proxy direct access, or enable a third-party Gemini / OpenAI / DeepSeek / Claude relay here.',
      '使用官方 Gemini API Key 时直接用上方原生入口（零代理延迟）；需要对接第三方 Gemini / OpenAI / DeepSeek / Claude 中转站时在此开启。',
      '使用官方 Gemini API Key 時直接用上方原生入口（零代理延遲）；需要對接第三方 Gemini / OpenAI / DeepSeek / Claude 中轉站時在此開啟。'
    );
  }

  var badgeEl = document.getElementById('agy-custom-api-status-badge');
  if (badgeEl) {
    if (st.enabled && st.baseUrl) {
      badgeEl.textContent = customApiT('Active · ', '已启用 · ', '已啟用 · ') + String(st.resolvedProtocol || st.protocol).toUpperCase();
    } else {
      badgeEl.textContent = customApiT('Off (Official)', '未启用（官方直连）', '未啟用（官方直連）');
    }
  }

  var enableTitleEl = document.getElementById('agy-custom-api-enable-title');
  if (enableTitleEl) enableTitleEl.textContent = customApiT('Enable Custom API Relay', '启用自定义 API 中转', '啟用自訂 API 中轉');
  var enableDescEl = document.getElementById('agy-custom-api-enable-desc');
  if (enableDescEl) {
    enableDescEl.textContent = customApiT(
      'Routes model requests to your custom relay endpoint. Gemini protocol uses raw zero-reparse streaming.',
      '开启后将模型请求路由至自定义中转站；同协议 Gemini 走原始字节直通流，减少首字延迟。',
      '開啟後將模型請求路由至自訂中轉站；同協議 Gemini 走原始位元組直通流，減少首字延遲。'
    );
  }

  var protoTitleEl = document.getElementById('agy-custom-api-proto-title');
  if (protoTitleEl) protoTitleEl.textContent = customApiT('API Protocol', '接口协议', '介面協議');
  var protoDescEl = document.getElementById('agy-custom-api-proto-desc');
  if (protoDescEl) {
    protoDescEl.textContent = customApiT(
      'Auto detects protocol from URL and model name. Pick Gemini Native for /v1beta relays.',
      '默认按 URL 和模型名自动识别；Gemini 中转站可直接选 Gemini Native (/v1beta 直通)。',
      '預設依 URL 與模型名自動識別；Gemini 中轉站可直接選 Gemini Native (/v1beta 直通)。'
    );
  }

  var urlLblEl = document.getElementById('agy-custom-api-base-url-label');
  if (urlLblEl) urlLblEl.textContent = customApiT('API Base URL', 'API Base URL', 'API Base URL');
  var urlDescEl = document.getElementById('agy-custom-api-base-url-desc');
  if (urlDescEl) {
    urlDescEl.textContent = customApiT(
      'Relay root URL (e.g. https://api.deepseek.com or https://your-relay.com/v1).',
      '填写中转站地址（如 https://api.deepseek.com 或 https://your-relay.com/v1）。',
      '填寫中轉站位址（如 https://api.deepseek.com 或 https://your-relay.com/v1）。'
    );
  }

  var keyLblEl = document.getElementById('agy-custom-api-key-label');
  if (keyLblEl) keyLblEl.textContent = customApiT('API Key', 'API Key', 'API Key');
  var keyVisEl = document.getElementById('agy-custom-api-key-vis-btn');
  var keyInpEl = document.getElementById('agy-custom-api-key');
  if (keyVisEl && keyInpEl) {
    keyVisEl.textContent = keyInpEl.type === 'text'
      ? customApiT('Hide', '隐藏', '隱藏')
      : customApiT('Show', '显示', '顯示');
  }
  var keyDescEl = document.getElementById('agy-custom-api-key-desc');
  if (keyDescEl) {
    keyDescEl.textContent = st.hasApiKey
      ? customApiT('Saved key: ' + st.apiKeyPreview + ' (leave blank to keep).', '已保存密钥：' + st.apiKeyPreview + '（留空则保持不变）。', '已儲存金鑰：' + st.apiKeyPreview + '（留空則保持不變）。')
      : customApiT('Stored locally on this device only.', '仅保存在本机，不会上传到第三方。', '僅儲存在本機，不會上傳至第三方。');
  }

  var modelLblEl = document.getElementById('agy-custom-api-model-label');
  if (modelLblEl) modelLblEl.textContent = customApiT('Model Override', '主模型 ID', '主模型 ID');
  var fetchBtnEl = document.getElementById('agy-custom-api-fetch-btn');
  if (fetchBtnEl && !fetchBtnEl.disabled) {
    fetchBtnEl.textContent = customApiT('Fetch Models', '获取模型', '取得模型');
  }
  var modelDescEl = document.getElementById('agy-custom-api-model-desc');
  if (modelDescEl && !modelDescEl.textContent) {
    modelDescEl.textContent = customApiT(
      'Optional. Overrides the model ID sent to your relay.',
      '可选，指定发送给中转站的模型 ID；留空则沿用原请求模型名。',
      '可選，指定傳送給中轉站的模型 ID；留空則沿用原請求模型名。'
    );
  }

  var thinkLblEl = document.getElementById('agy-custom-api-thinking-label');
  if (thinkLblEl) thinkLblEl.textContent = customApiT('Thinking Effort', '思考深度', '思考深度');
  var thinkDescEl = document.getElementById('agy-custom-api-thinking-desc');
  if (thinkDescEl) {
    thinkDescEl.textContent = customApiT(
      'Auto keeps the client native thinking config (recommended for Gemini). Set Off for fastest first token.',
      '“跟随原生”保留客户端自带思考配置（同协议 Gemini 推荐）；选“关闭”可获得最快首字速度。',
      '「跟隨原生」保留用戶端自帶思考配置（同協議 Gemini 推薦）；選「關閉」可獲得最快首字速度。'
    );
  }

  var orchTitleEl = document.getElementById('agy-custom-api-orch-title');
  if (orchTitleEl) orchTitleEl.textContent = customApiT('Orchestrator Role Models (Optional)', '编排器角色模型（可选）', '編排器角色模型（可選）');
  var orchDescEl = document.getElementById('agy-custom-api-orch-desc');
  if (orchDescEl) {
    orchDescEl.textContent = customApiT(
      'Matches native Orchestrator: pair a stronger Planner model with a faster Executor model (leave blank to use Main Model).',
      '对齐官方编排器双模型分工：规划模型负责方案与审查，执行模型负责搜索与改代码（留空则跟随主模型）。',
      '對齊官方編排器雙模型分工：規劃模型負責方案與審查，執行模型負責搜尋與改程式碼（留空則跟隨主模型）。'
    );
  }
  var plannerLblEl = document.getElementById('agy-custom-api-planner-label');
  if (plannerLblEl) plannerLblEl.textContent = customApiT('Orchestrator Model (Planner)', '编排器模型（规划 / Planner）', '編排器模型（規劃 / Planner）');
  var executorLblEl = document.getElementById('agy-custom-api-executor-label');
  if (executorLblEl) executorLblEl.textContent = customApiT('Executor Model', '执行器模型（执行 / Executor）', '執行器模型（執行 / Executor）');

  var saveRestartBtnEl = document.getElementById('agy-custom-api-save-restart-btn');
  if (saveRestartBtnEl) saveRestartBtnEl.textContent = customApiT('Save & Restart', '保存并重启', '儲存並重啟');
  var saveBtnEl = document.getElementById('agy-custom-api-save-btn');
  if (saveBtnEl) saveBtnEl.textContent = customApiT('Save Only', '仅保存', '僅儲存');
  var resetBtnEl = document.getElementById('agy-custom-api-reset-btn');
  if (resetBtnEl) resetBtnEl.textContent = customApiT('Reset', '恢复默认', '恢復預設');

  if (!dirty) {
    styleCustomApiSwitch(document.getElementById('agy-custom-api-enable-toggle'), st.enabled);
    var pSel = document.getElementById('agy-custom-api-protocol');
    if (pSel) pSel.value = st.protocol || 'auto';
    var uInp = document.getElementById('agy-custom-api-base-url');
    if (uInp) uInp.value = st.baseUrl || '';
    var mInp = document.getElementById('agy-custom-api-model');
    if (mInp) mInp.value = st.modelOverride || '';
    var tSel = document.getElementById('agy-custom-api-thinking');
    if (tSel) tSel.value = st.thinkingLevel || 'auto';
    var plInp = document.getElementById('agy-custom-api-planner');
    if (plInp) plInp.value = st.orchestratorModel || '';
    var exInp = document.getElementById('agy-custom-api-executor');
    if (exInp) exInp.value = st.executorModel || '';

    var cachedModels = readNativeCustomApiModels();
    if (cachedModels && cachedModels.ok && Array.isArray(cachedModels.models) && cachedModels.models.length > 0) {
      populateModelDatalistAndSelect(cachedModels.models, st.modelOverride || '');
    } else {
      populateModelDatalistAndSelect([], st.modelOverride || '');
    }
  }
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
      try {
        renderSettingsCustomApiSection();
      } catch (e) {
        warn('customApi.render', e);
      }
    }, 100);
  }
  try {
    var obs = new MutationObserver(function(mutations) {
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
          if (document.getElementById('models-quota') || document.querySelector('[data-testid="models-quota-section"]')) {
            scheduleRender();
            return;
          }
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