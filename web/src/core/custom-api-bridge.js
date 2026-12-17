// Custom API / Relay settings section mounted in Settings -> Application.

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

function styleCustomApiSwitch(btn, on) {
  if (!btn) return;
  btn.setAttribute('aria-checked', on ? 'true' : 'false');
  btn.setAttribute('data-state', on ? 'checked' : 'unchecked');
  btn.style.backgroundColor = on ? 'var(--primary, #2563eb)' : 'rgba(128,128,128,0.35)';
  var thumb = btn.firstElementChild;
  if (thumb) {
    thumb.style.transform = on ? 'translateX(18px)' : 'translateX(2px)';
  }
}

function renderSettingsCustomApiSection() {
  if (typeof document === 'undefined') return;
  var anchor = document.getElementById('agy-application-settings-anchor');
  if (!anchor) return;
  var container = anchor.parentElement;
  if (!container) return;

  var sec = document.getElementById('agy-settings-custom-api-section');
  var powerSec = document.getElementById('agy-settings-power-section');
  var isNew = !sec;

  if (isNew) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-custom-api-section';
    sec.className = 'flex flex-col gap-3';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex items-center justify-between gap-2';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-custom-api-h3';
    h3.className = 'text-xs font-medium text-muted-foreground tracking-wider uppercase';
    h3.textContent = 'Custom API / Relay';
    hdrWrap.appendChild(h3);

    var badge = document.createElement('span');
    badge.id = 'agy-custom-api-status-badge';
    badge.className = 'text-[11px] text-muted-foreground';
    hdrWrap.appendChild(badge);

    var card = document.createElement('div');
    card.className = 'flex flex-col border border-border rounded-lg divide-y divide-border overflow-hidden';

    // Row 1: Enable toggle
    var enableRow = document.createElement('div');
    enableRow.className = 'flex items-center justify-between gap-4 p-3.5';
    var enableLeft = document.createElement('div');
    enableLeft.className = 'flex flex-col gap-1 min-w-0';
    var enableTitle = document.createElement('span');
    enableTitle.className = 'text-sm font-medium text-foreground';
    enableTitle.textContent = 'Enable Custom API Endpoint';
    var enableDesc = document.createElement('span');
    enableDesc.className = 'text-xs text-muted-foreground leading-relaxed';
    enableDesc.textContent = 'Route model requests through your own API relay or provider (OpenAI, Claude, Gemini, Responses).';
    enableLeft.appendChild(enableTitle);
    enableLeft.appendChild(enableDesc);

    var toggleBtn = document.createElement('button');
    toggleBtn.id = 'agy-custom-api-enable-toggle';
    toggleBtn.type = 'button';
    toggleBtn.setAttribute('role', 'switch');
    toggleBtn.className = 'relative inline-flex h-5 w-9 shrink-0 cursor-pointer items-center rounded-full transition-colors';
    var thumb = document.createElement('span');
    thumb.className = 'pointer-events-none block h-4 w-4 rounded-full bg-white shadow transition-transform';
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
    protoRow.className = 'flex items-center justify-between gap-4 p-3.5';
    var protoLeft = document.createElement('div');
    protoLeft.className = 'flex flex-col gap-1 min-w-0';
    var protoTitle = document.createElement('span');
    protoTitle.className = 'text-sm font-medium text-foreground';
    protoTitle.textContent = 'API Protocol';
    var protoDesc = document.createElement('span');
    protoDesc.className = 'text-xs text-muted-foreground leading-relaxed';
    protoDesc.textContent = 'Auto-detects from URL or translates Gemini requests to OpenAI Chat, OpenAI Responses, or Anthropic.';
    protoLeft.appendChild(protoTitle);
    protoLeft.appendChild(protoDesc);

    var protoSel = document.createElement('select');
    protoSel.id = 'agy-custom-api-protocol';
    protoSel.className = 'px-2.5 py-1.5 rounded-md text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    var opts = [
      { v: 'auto', t: 'Auto-Detect' },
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
    protoRow.appendChild(protoLeft);
    protoRow.appendChild(protoSel);
    card.appendChild(protoRow);

    // Helper for input rows
    function makeInputRow(id, label, placeholder, desc, inputType) {
      var row = document.createElement('div');
      row.className = 'flex flex-col gap-1.5 p-3.5';
      var lbl = document.createElement('label');
      lbl.htmlFor = id;
      lbl.className = 'text-sm font-medium text-foreground';
      lbl.textContent = label;
      var inp = document.createElement('input');
      inp.id = id;
      inp.type = inputType || 'text';
      inp.placeholder = placeholder;
      inp.autocomplete = 'off';
      inp.spellcheck = false;
      inp.className = 'w-full px-3 py-2 rounded-md text-xs bg-background text-foreground border border-border focus:outline-none focus:ring-1 focus:ring-primary';
      inp.addEventListener('input', function() {
        sec.setAttribute('data-dirty', '1');
      });
      var d = document.createElement('span');
      d.id = id + '-desc';
      d.className = 'text-xs text-muted-foreground leading-relaxed';
      d.textContent = desc;
      row.appendChild(lbl);
      row.appendChild(inp);
      row.appendChild(d);
      return row;
    }

    card.appendChild(makeInputRow(
      'agy-custom-api-base-url',
      'API Base URL',
      'https://your-relay.example.com/v1',
      'Accepts root domain, /v1, /v1beta, or full endpoint URL.',
      'url'
    ));

    card.appendChild(makeInputRow(
      'agy-custom-api-key',
      'API Key (Optional)',
      'sk-... (leave blank to keep existing or use built-in key)',
      'Stored locally on device and forwarded to your relay.',
      'password'
    ));

    card.appendChild(makeInputRow(
      'agy-custom-api-model',
      'Model Override (Optional)',
      'e.g. gpt-4o, claude-sonnet-4-20250514, deepseek-chat',
      'Leave blank to forward the model selected in Antigravity as-is.',
      'text'
    ));

    // Row 6: Actions
    var actRow = document.createElement('div');
    actRow.className = 'flex items-center justify-between gap-3 p-3.5';
    var msgEl = document.createElement('span');
    msgEl.id = 'agy-custom-api-feedback';
    msgEl.className = 'text-xs text-muted-foreground truncate';
    msgEl.textContent = 'Changes apply after relaunching the local engine.';

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center gap-2 shrink-0';

    var resetBtn = document.createElement('button');
    resetBtn.id = 'agy-custom-api-reset-btn';
    resetBtn.type = 'button';
    resetBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
    resetBtn.textContent = 'Reset';
    resetBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.resetCustomApiSettings === 'function') {
          window.Android.resetCustomApiSettings();
        }
        sec.removeAttribute('data-dirty');
        msgEl.textContent = 'Reset to default. Relaunching engine...';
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
    saveBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-primary text-primary-foreground hover:opacity-90 cursor-pointer';
    saveBtn.textContent = 'Save & Relaunch';
    saveBtn.addEventListener('click', function() {
      try {
        var enabled = toggleBtn.getAttribute('aria-checked') === 'true';
        var protocol = protoSel.value || 'auto';
        var baseUrl = (document.getElementById('agy-custom-api-base-url').value || '').trim();
        var apiKeyInput = (document.getElementById('agy-custom-api-key').value || '').trim();
        var modelOverride = (document.getElementById('agy-custom-api-model').value || '').trim();
        var keepExistingKey = apiKeyInput.length === 0;
        if (enabled && !baseUrl) {
          msgEl.textContent = 'Please enter an API Base URL first.';
          return;
        }
        if (window.Android && typeof window.Android.setCustomApiSettings === 'function') {
          window.Android.setCustomApiSettings(enabled, protocol, baseUrl, apiKeyInput, keepExistingKey, modelOverride);
        }
        sec.removeAttribute('data-dirty');
        document.getElementById('agy-custom-api-key').value = '';
        msgEl.textContent = 'Saved. Relaunching engine...';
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
  }

  var prevAnchor = (powerSec && powerSec.parentElement === container) ? powerSec : anchor;
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = readNativeCustomApiSettings();
  var badgeEl = document.getElementById('agy-custom-api-status-badge');
  if (badgeEl) {
    var statusText = st.enabled
      ? ('Active: ' + st.resolvedProtocol.toUpperCase() + (st.proxyActive ? ' (Local Proxy)' : ' (Direct)'))
      : 'Default (Google Official)';
    setTextIfChanged(badgeEl, statusText);
  }

  // Only sync form values when user is not actively editing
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
        ? ('Saved key: ' + st.apiKeyPreview + ' (leave blank to keep, or enter a new key to replace).')
        : 'Stored locally on device and forwarded to your relay.');
    }
  }
}
