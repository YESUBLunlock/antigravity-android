"use strict";
const fs = require('node:fs');
const assert = require('node:assert/strict');

const bundlePath = process.argv[2] || (process.env.D ? process.env.D + '/web/main.js' : null);
assert(bundlePath && fs.existsSync(bundlePath), 'Patched bundle path required');
const bundle = fs.readFileSync(bundlePath, 'utf8');

// 1. Verify exact unique UsageRows injection inside model-selector-view-usage popover, keeping native fPc & hidePlanAndUsage intact.
const expectedUsagePatch = 'I.createElement(RM,{side:"right",align:"start",className:"w-80 max-h-80 overflow-y-auto"},I.createElement(fPc,{upgrade:c}),I.createElement(agyPicker.UsageRows,null))';
assert.equal(bundle.split(expectedUsagePatch).length - 1, 1, 'Expected exact single UsageRows injection');
assert.equal(bundle.split('agyPicker.UsageRows').length - 1, 1, 'Expected exact single agyPicker.UsageRows reference');
assert(bundle.includes('var {userStatus:d,hidePlanAndUsage:f'), 'Native hidePlanAndUsage gate must stay intact');

// 2. Extract agyPicker from the patched bundle and run offline UI simulation.
const ex = (a, b) => {
  const i = bundle.indexOf(a);
  const j = bundle.indexOf(b, i);
  assert(i >= 0 && j > i, 'Missing snippet: ' + a);
  return bundle.slice(i, j);
};

let settings = {
  proxyActive: true,
  providers: [
    { id: 'cg1', name: 'ChatGPT A', enabled: true, protocol: 'chatgpt', baseUrl: 'https://api.openai.com/v1', hasApiKey: false, catalog: [] },
    { id: 'cg2', name: 'ChatGPT B', enabled: true, protocol: 'chatgpt', baseUrl: 'https://api.openai.com/v1', hasApiKey: false, catalog: [] },
    { id: 'relay1', name: 'NewAPI Relay', enabled: true, protocol: 'openai', baseUrl: 'https://relay.example/v1', hasApiKey: true, catalog: [] },
    { id: 'oai1', name: 'Official OpenAI', enabled: true, protocol: 'openai', baseUrl: 'https://api.openai.com/v1', hasApiKey: true, catalog: [] },
    { id: 'off1', name: 'Disabled Relay', enabled: false, protocol: 'openai', baseUrl: 'https://disabled.example/v1', hasApiKey: true, catalog: [] }
  ]
};

let chatGptStatus = { state: 'signed_in', email: 'user@example.com' };
const fetchCalls = [];
const fetchResponses = new Map();
let reqCounter = 0;

const listeners = new Map();
const window = {
  __AG_LANG__: 'zh-CN',
  __AG_RESOLVED_LANG__: 'zh-CN',
  localStorage: { getItem: () => null, setItem: () => {} },
  addEventListener: (k, fn) => {
    if (!listeners.has(k)) listeners.set(k, new Set());
    listeners.get(k).add(fn);
  },
  removeEventListener: (k, fn) => listeners.get(k)?.delete(fn),
  dispatchEvent: () => {},
  Android: {
    getCustomApiSettingsJson: () => JSON.stringify(settings),
    customApiRoute: () => 'marker',
    chatGptAuth: (op) => {
      assert.equal(op, 'status');
      return JSON.stringify(chatGptStatus);
    },
    fetchCustomApiUsage: (providerId) => {
      fetchCalls.push(providerId);
      const rid = 'req-' + (++reqCounter);
      return rid;
    },
    getCustomApiUsageJson: (rid) => JSON.stringify(fetchResponses.get(rid) || { fetching: true, ok: false })
  }
};

// Minimal deterministic React hook runtime for UsageRows.
let hookIdx = 0;
let stateSlots = [];
let refSlots = [];
let pendingEffects = [];
let cleanups = [];
const I = {
  Fragment: Symbol('Fragment'),
  createElement: (type, props, ...children) => ({ type, props: props || {}, children: children.flat() }),
  useSyncExternalStore: (sub, get) => get(),
  useState: (init) => {
    const idx = hookIdx++;
    if (!(idx in stateSlots)) stateSlots[idx] = typeof init === 'function' ? init() : init;
    const setter = (next) => {
      stateSlots[idx] = typeof next === 'function' ? next(stateSlots[idx]) : next;
    };
    return [stateSlots[idx], setter];
  },
  useRef: (init) => {
    const idx = hookIdx++;
    if (!(idx in refSlots)) refSlots[idx] = { current: init };
    return refSlots[idx];
  },
  useEffect: (fn) => {
    pendingEffects.push(fn);
  }
};

const J = { Model: { GOOGLE_GEMINI_2_5_PRO: 246, UNSPECIFIED: 0 } };
const N = { CascadeConfigSchema: 'cfg' };
const id = (schema, c) => structuredClone(c);
const agyPicker = eval(ex('const agyPicker = ', 'function Chb(') + ';agyPicker');

// Verify attach() strips stale [[agy-route:...]] markers when switching back to a native model,
// and returns the original config reference untouched when no stale marker is present.
const cleanNativeCfg = { plannerConfig: { planModel: 246 } };
assert.equal(agyPicker.attach(cleanNativeCfg, { value: 246, label: 'Gemini' }), cleanNativeCfg);
const staleRouteCfg = {
  plannerConfig: {
    planModel: 246,
    promptSectionCustomizationConfig: {
      appendPromptSections: [
        { content: 'keep-me' },
        { content: '[[agy-route:12345678-1234-1234-1234-123456789abc]]' }
      ]
    }
  }
};
const cleaned = agyPicker.attach(staleRouteCfg, { value: 246, label: 'Gemini' });
assert.notEqual(cleaned, staleRouteCfg);
assert.deepEqual(cleaned.plannerConfig.promptSectionCustomizationConfig.appendPromptSections, [{ content: 'keep-me' }]);
assert.equal(staleRouteCfg.plannerConfig.promptSectionCustomizationConfig.appendPromptSections.length, 2, 'must not mutate original');

function renderUsage() {
  hookIdx = 0;
  pendingEffects = [];
  const tree = agyPicker.UsageRows();
  while (pendingEffects.length) {
    const eff = pendingEffects.shift();
    const cleanup = eff();
    if (typeof cleanup === 'function') cleanups.push(cleanup);
  }
  return tree;
}

function findNodes(node, pred) {
  if (!node || typeof node !== 'object') return [];
  if (Array.isArray(node)) return node.flatMap((c) => findNodes(c, pred));
  const out = pred(node) ? [node] : [];
  if (node.children) out.push(...findNodes(node.children, pred));
  return out;
}

function collectText(node) {
  if (node == null || typeof node === 'boolean') return '';
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(collectText).join('');
  if (typeof node === 'object' && node.children) return collectText(node.children);
  return '';
}

async function wait(ms) {
  await new Promise((resolve) => setTimeout(resolve, ms));
}

(async () => {
  // Initial mount: zero auto-fetches for third-party providers!
  let tree = renderUsage();
  tree = renderUsage(); // flush state updates from mount effects
  assert.equal(fetchCalls.length, 0, 'Must NOT auto-fetch New API usage before user clicks');

  // Shared ChatGPT OAuth deduplicated into 1 row with official link when signed in
  const cgRows = findNodes(tree, (n) => n.props?.['data-testid'] === 'agy-usage-chatgpt-row');
  assert.equal(cgRows.length, 1, 'Multiple ChatGPT providers must deduplicate into one shared row');
  const cgLinks = findNodes(cgRows[0], (n) => n.props?.['data-testid'] === 'agy-usage-chatgpt-link');
  assert.equal(cgLinks.length, 1);
  assert.equal(cgLinks[0].props.href, 'https://chatgpt.com/settings/usage');
  assert(collectText(cgRows[0]).includes('user@example.com'));

  // Enabled third-party providers (even with empty catalog!) shown; disabled excluded; official OpenAI has no query button
  const providerRows = findNodes(tree, (n) => n.props?.['data-testid'] === 'agy-usage-provider-row');
  assert.equal(providerRows.length, 2, 'Expected relay1 + oai1 only (disabled excluded)');
  const relayRow = providerRows.find((r) => r.props['data-provider-id'] === 'relay1');
  const oaiRow = providerRows.find((r) => r.props['data-provider-id'] === 'oai1');
  assert(relayRow && oaiRow);
  assert.equal(findNodes(oaiRow, (n) => n.props?.['data-testid'] === 'agy-usage-query-btn').length, 0);
  const queryBtns = findNodes(relayRow, (n) => n.props?.['data-testid'] === 'agy-usage-query-btn');
  assert.equal(queryBtns.length, 1);
  assert(collectText(queryBtns[0]).includes('New API'));

  // Click triggers query with ONLY providerId, stops propagation, renders USD via quotaPerUnit
  let stopped = false;
  fetchResponses.set('req-1', {
    fetching: false,
    ok: true,
    source: 'newapi',
    unit: 'quota',
    quotaPerUnit: 500000,
    unlimitedToken: true,
    tokenUsed: 250000,
    accountAvailable: 1250000,
    accountUsed: 500000
  });
  queryBtns[0].props.onClick({ stopPropagation: () => { stopped = true; } });
  assert.equal(stopped, true);
  assert.deepEqual(fetchCalls, ['relay1']);

  await wait(160);
  tree = renderUsage();
  const relayAfter = findNodes(tree, (n) => n.props?.['data-provider-id'] === 'relay1')[0];
  const tokenLine = collectText(findNodes(relayAfter, (n) => n.props?.['data-testid'] === 'agy-usage-token-line')[0]);
  const accountLine = collectText(findNodes(relayAfter, (n) => n.props?.['data-testid'] === 'agy-usage-account-line')[0]);
  assert(accountLine.includes('$2.50') && accountLine.includes('$1.00'), accountLine);
  assert(tokenLine.includes('无限') && tokenLine.includes('$0.50'), tokenLine);
  assert(!accountLine.includes('无限'), 'Must not claim account is unlimited');
  assert(collectText(relayAfter).includes('换算 USD'), collectText(relayAfter));

  // Limited token without quotaPerUnit falls back cleanly to raw quota units
  fetchResponses.set('req-2', {
    fetching: false,
    ok: true,
    source: 'newapi',
    unit: 'quota',
    unlimitedToken: false,
    tokenAvailable: 12000,
    tokenUsed: 3000
  });
  findNodes(relayAfter, (n) => n.props?.['data-testid'] === 'agy-usage-query-btn')[0].props.onClick({ stopPropagation: () => {} });
  await wait(160);
  tree = renderUsage();
  const relayRaw = findNodes(tree, (n) => n.props?.['data-provider-id'] === 'relay1')[0];
  const rawTokenLine = collectText(findNodes(relayRaw, (n) => n.props?.['data-testid'] === 'agy-usage-token-line')[0]);
  assert(rawTokenLine.includes('12,000') && rawTokenLine.includes('3,000'), rawTokenLine);
  assert(collectText(relayRaw).includes('原始站点额度单位'), collectText(relayRaw));

  // Error response shows explicit error and NEVER shows 0 as balance
  fetchResponses.set('req-3', { fetching: false, ok: false, source: 'newapi', errorCode: 'unsupported' });
  findNodes(relayRaw, (n) => n.props?.['data-testid'] === 'agy-usage-query-btn')[0].props.onClick({ stopPropagation: () => {} });
  await wait(160);
  tree = renderUsage();
  const relayErr = findNodes(tree, (n) => n.props?.['data-provider-id'] === 'relay1')[0];
  assert.equal(findNodes(relayErr, (n) => n.props?.['data-testid'] === 'agy-usage-token-line').length, 0);
  const errText = collectText(findNodes(relayErr, (n) => n.props?.['data-testid'] === 'agy-usage-error-line')[0]);
  assert(errText.includes('不支持 New API'), errText);

  // Signed-out ChatGPT hides official usage link and prompts sign-in
  for (const fn of cleanups) fn();
  cleanups = [];
  stateSlots = [];
  refSlots = [];
  chatGptStatus = { state: 'signed_out' };
  tree = renderUsage();
  tree = renderUsage();
  const cgSignedOut = findNodes(tree, (n) => n.props?.['data-testid'] === 'agy-usage-chatgpt-row')[0];
  assert.equal(findNodes(cgSignedOut, (n) => n.props?.['data-testid'] === 'agy-usage-chatgpt-link').length, 0);
  assert(collectText(cgSignedOut).includes('登录 ChatGPT'), collectText(cgSignedOut));

  for (const fn of cleanups) fn();
  console.log('PASS usage-panel-test: unique patch, no auto-fetch, ChatGPT dedup/link, New API token+account separation, error handling');
})();
