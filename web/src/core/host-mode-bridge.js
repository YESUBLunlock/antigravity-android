/**
 * core/host-mode-bridge.js - mounts the Android-native "Lightweight Host Mode
 * (Unload WebView UI)" switch inside upstream Antigravity's official
 * Settings -> Environments -> Remote Control card (#agy-remote-host-mode-anchor).
 * The duplicate "Companion Host Mode" card and "Host Device Name" input in
 * Settings -> General are intentionally removed now that upstream provides
 * #remote-control-enabled and #remote-control-device-name natively.
 */

var cachedHostSettings = {
  hostMode: false,
  remoteControlEnabled: false,
  hostname: 'android-local-host',
  officialAppInstalled: false
};
var hostModeEntering = false;

function styleHostModeSwitch(btn, checked) {
  if (typeof stylePowerSwitch === 'function') {
    stylePowerSwitch(btn, checked);
    return;
  }
  if (!btn) return;
  var on = !!checked;
  setAttrIfChanged(btn, 'aria-checked', on ? 'true' : 'false');
  setCssIfChanged(btn, [
    'width:44px',
    'height:24px',
    'border-radius:9999px',
    'padding:0',
    'display:inline-flex',
    'align-items:center',
    'direction:ltr',
    'cursor:pointer',
    'flex-shrink:0',
    'transition:background-color 200ms ease',
    on ? 'background:var(--primary);border:1px solid var(--primary)' : 'background:var(--secondary);border:1px solid var(--secondary)'
  ].join(';'));
  var thumb = btn.firstChild;
  if (thumb && thumb.nodeType === 1) {
    setCssIfChanged(thumb, [
      'display:block',
      'width:16px',
      'height:16px',
      'border-radius:9999px',
      'background:#ffffff',
      'box-shadow:0 1px 2px rgba(0,0,0,0.35)',
      'transition:transform 150ms ease',
      on ? 'transform:translateX(24px)' : 'transform:translateX(4px)'
    ].join(';'));
  }
}

function readNativeHostSettings() {
  try {
    if (window.Android && typeof window.Android.getHostModeSettingsJson === 'function') {
      var raw = window.Android.getHostModeSettingsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          cachedHostSettings = {
            hostMode: !!parsed.hostMode,
            remoteControlEnabled: !!parsed.remoteControlEnabled,
            hostname: parsed.hostname ? String(parsed.hostname) : 'android-local-host',
            officialAppInstalled: !!parsed.officialAppInstalled
          };
        }
      }
    }
  } catch (e) {
    warn('hostMode.getSettings', e);
  }
  return cachedHostSettings;
}

function renderSettingsHostModeSection() {
  if (typeof document === 'undefined') return;

  // Clean up legacy duplicate section in Settings -> General if present.
  var legacy = document.getElementById('agy-settings-host-section');
  if (legacy && legacy.parentNode) {
    legacy.parentNode.removeChild(legacy);
  }

  var anchor = document.getElementById('agy-remote-host-mode-anchor');
  if (!anchor) return;

  var row = document.getElementById('agy-remote-host-mode-row');
  if (!row) {
    row = document.createElement('div');
    row.id = 'agy-remote-host-mode-row';
    row.className = 'py-2.5 px-3 w-full bg-transparent border-t border-border flex justify-between gap-4 items-center';

    var left = document.createElement('div');
    left.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';

    var titleEl = document.createElement('span');
    titleEl.id = 'agy-host-enter-title';
    titleEl.textContent = 'Lightweight Host Mode (Unload WebView UI)';

    var descEl = document.createElement('span');
    descEl.id = 'agy-host-enter-desc';
    descEl.className = 'text-sm text-muted-foreground';
    descEl.textContent = 'Close the WebView UI to free RAM while keeping the local engine running in the background for remote connections.';

    left.appendChild(titleEl);
    left.appendChild(descEl);

    var right = document.createElement('div');
    right.className = 'shrink-0';

    var toggle = document.createElement('button');
    toggle.id = 'agy-toggle-host-mode';
    toggle.type = 'button';
    toggle.setAttribute('role', 'switch');
    toggle.setAttribute('data-testid', 'agy-toggle-host-mode');
    toggle.setAttribute('aria-labelledby', 'agy-host-enter-title');

    var thumb = document.createElement('span');
    thumb.setAttribute('aria-hidden', 'true');
    toggle.appendChild(thumb);

    toggle.addEventListener('click', function() {
      if (hostModeEntering) return;
      hostModeEntering = true;
      styleHostModeSwitch(toggle, true);
      setTimeout(function() {
        try {
          if (window.Android && typeof window.Android.enterHostMode === 'function') {
            window.Android.enterHostMode('');
            setTimeout(function() {
              hostModeEntering = false;
              renderSettingsHostModeSection();
            }, 2500);
            return;
          }
        } catch (e) {
          warn('hostMode.enter', e);
        }
        hostModeEntering = false;
        renderSettingsHostModeSection();
      }, 160);
    });

    right.appendChild(toggle);
    row.appendChild(left);
    row.appendChild(right);
    anchor.appendChild(row);
  } else if (row.parentElement !== anchor) {
    anchor.appendChild(row);
  }

  var st = readNativeHostSettings();
  setTextIfChanged(document.getElementById('agy-host-enter-title'), 'Lightweight Host Mode (Unload WebView UI)');
  setTextIfChanged(
    document.getElementById('agy-host-enter-desc'),
    'Close the WebView UI to free RAM while keeping the local engine running in the background for remote connections.'
  );
  styleHostModeSwitch(document.getElementById('agy-toggle-host-mode'), hostModeEntering || st.hostMode);
}
