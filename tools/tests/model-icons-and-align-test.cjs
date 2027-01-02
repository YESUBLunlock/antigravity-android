'use strict';

const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

const bundlePath = process.argv[2] || path.join(__dirname, '..', '..', 'web', 'main.js');
const bundle = fs.readFileSync(bundlePath, 'utf8');

function extract(startMarker, endMarker) {
  const i = bundle.indexOf(startMarker);
  const j = bundle.indexOf(endMarker, i);
  assert(i >= 0 && j > i, `Missing slice ${startMarker} -> ${endMarker}`);
  return bundle.slice(i, j);
}

// 1. Verify unique patches in bundle
for (const needle of [
  'agyPicker.orchestratorIcon(d,b,void 0,"Default (Gemini Pro)")',
  'agyPicker.orchestratorIcon(c?.agyPlanner?c:(E?T:K??T),l,void 0,S)||y',
  'L&&(wa=agyPicker.orchestratorIcon(M?.agyPlanner?M:(P?x:R??x),v,void 0,ma)||wa)',
  'I.createElement(RM,{side:"bottom",align:"start",className:"min-w-56 max-w-80 !w-max p-1',
]) {
  const count = bundle.split(needle).length - 1;
  assert.equal(count, 1, `Expected count=1 for ${needle}, got ${count}`);
}

// 2. Verify main.js's own TOc/xX data-URI validator accepts our generated SVG data URIs
const ROc = /^[a-z0-9][a-z0-9.+-]*$/i;
function TOc(a) {
  if (a.slice(0, 11).toLowerCase() !== 'data:image/') return false;
  const b = a.indexOf(',');
  if (b <= 11 || b >= a.length - 1) return false;
  const c = a.slice(11, b);
  if (/\s/.test(c)) return false;
  const parts = c.split(';');
  return !(!ROc.test(parts[0]) || parts.slice(1).some((d) => d.toLowerCase() === 'base64') && /\s/.test(a.slice(b + 1)));
}

const settings = {
  proxyActive: true,
  providers: [
    {
      id: 'cgpt',
      name: 'ChatGPT',
      enabled: true,
      protocol: 'chatgpt',
      baseUrl: 'https://api.openai.com/v1',
      hasApiKey: false,
      modelOverride: 'gpt-5.4',
      thinkingLevel: 'auto',
      orchestratorModel: 'gpt-5.4',
      executorModel: '',
      executorSource: 'native',
      catalog: ['gpt-5.4', 'o3-mini', 'custom-unbranded'],
    },
    {
      id: 'relay',
      name: 'Relay',
      enabled: true,
      protocol: 'auto',
      baseUrl: 'https://relay.example/v1',
      hasApiKey: true,
      modelOverride: 'gpt-6.1sol',
      thinkingLevel: 'auto',
      orchestratorModel: 'claude-sonnet-4-6',
      executorModel: 'gemini-3.1-pro',
      executorSource: 'custom',
      catalog: ['gpt-6.2', 'gpt-6.1sol', 'gpt-6.3-astra', 'gpt-6.1-sol', '6.1sol', 'chatgpt-4o', 'claude-sonnet-4-6', 'gemini-3.1-pro', 'deepseek-v3', 'console-helper'],
    },
  ],
};

const events = {};
const window = {
  addEventListener: (k, v) => { events[k] = v; },
  matchMedia: () => ({ matches: true }),
  localStorage: { getItem: () => null, setItem: () => {} },
  Android: {
    getCustomApiSettingsJson: () => JSON.stringify(settings),
    customApiRoute: () => '[[agy-route:00000000-0000-0000-0000-000000000001]]',
  },
};
const I = {
  useSyncExternalStore: (sub, get) => get(),
  createElement: (type, props, ...children) => (typeof type === 'function' ? type({ ...props, children }) : { type, props, children }),
  useCallback: (f) => f,
  useMemo: (f) => f(),
  useEffect: () => {},
  Fragment: 'fragment',
};
const nativeGeminiIcon = { uri: 'https://example.com/gemini-light.svg', darkUri: 'https://example.com/gemini-dark.svg' };
const nativeClaudeIcon = { uri: 'https://example.com/claude-light.svg', darkUri: 'https://example.com/claude-dark.svg' };
const base = { value: 101, label: 'Gemini 3.1 Pro', modelId: 'gemini-3.1-pro', iconDetails: nativeGeminiIcon };
const claudeNative = { value: 103, label: 'Claude Opus 4.6', modelId: 'claude-opus-4-6', iconDetails: nativeClaudeIcon };
const orch = { value: 102, label: 'Orchestrator', modelId: 'gemini-pro-coordinator' };
const options = [base, claudeNative, orch];

const uX = (x) => x?.modelId === 'gemini-pro-coordinator';
const GOc = (xs) => xs.find((x) => !x.disabled && uX(x));
const yX = (...xs) => xs.find((x) => x && (x.uri || x.darkUri));
const SM = 'row';
const zX = ({ iconDetails, reserveSlot }) => ({ type: 'icon', props: { iconDetails, reserveSlot } });
const mock = (type) => ({ children, ...props }) => ({ type, props, children });
const ZM = mock('submenu'), $M = mock('trigger'), RM = mock('popup'), UM = mock('group'), VM = mock('radio'), OBd = mock('header');
const kX = (val) => ({ none: 'Off', low: 'Low', medium: 'Medium', high: 'High', xhigh: 'XHigh' })[val];
const ctx = {
  agyLocal: true,
  modelOptions: options,
  selectedModel: base,
  setSelectedModel: (m) => { ctx.selectedModel = m; },
  setIsOpen: () => {},
  hideThinkingEffort: false,
  orchestratorExecutors: [base],
};
const BX = () => ctx;
const J = { Model: { UNSPECIFIED: 0, GOOGLE_GEMINI_2_5_PRO: 246 } };
const N = {}, Bc = () => ({}), id = (_, x) => x;

const agyPicker = eval(extract('const agyPicker = ', 'function Chb(') + ';agyPicker');

// 3. Fallback icons work before native icons are captured
const gptBefore = agyPicker.iconFor('gpt-5.4');
assert.ok(gptBefore && TOc(gptBefore.uri) && TOc(gptBefore.darkUri), 'GPT SVG data URI must pass TOc validator');
const gemFallback = agyPicker.iconFor('gemini-2.5-pro');
assert.ok(gemFallback && TOc(gemFallback.uri), 'Gemini fallback SVG must pass TOc');
const claudeFallback = agyPicker.iconFor('claude-sonnet-4-6');
assert.ok(claudeFallback && TOc(claudeFallback.uri), 'Claude fallback SVG must pass TOc');

// 4. Keyword matching rules + no false positives
assert.deepEqual(agyPicker.iconFor('gpt-6.2'), gptBefore);
assert.deepEqual(agyPicker.iconFor('gpt-6.1sol'), gptBefore);
assert.deepEqual(agyPicker.iconFor('6.2'), gptBefore);
assert.deepEqual(agyPicker.iconFor('6.1sol'), gptBefore);
assert.deepEqual(agyPicker.iconFor('o3-mini'), gptBefore);
assert.deepEqual(agyPicker.iconFor('codex-mini'), gptBefore);
assert.deepEqual(agyPicker.iconFor('custom-unbranded', options, 'cgpt'), gptBefore);
assert.equal(agyPicker.iconFor('deepseek-v3', options, 'relay'), undefined);
assert.equal(agyPicker.iconFor('console-helper', options, 'relay'), undefined);

// 5. After capturing native options, Gemini and Claude reuse official native iconDetails
assert.equal(agyPicker.iconFor('gemini-3.1-pro', options), nativeGeminiIcon);
assert.equal(agyPicker.iconFor('claude-sonnet-4-6', options), nativeClaudeIcon);
assert.equal(agyPicker.orchestratorIcon(undefined, undefined, options, 'Default (Gemini Pro)'), nativeGeminiIcon);
assert.equal(agyPicker.orchestratorIcon(claudeNative, undefined, options), nativeClaudeIcon);
assert.equal(agyPicker.orchestratorIcon({ agyPlanner: true, agyModel: 'gpt-6.1sol', agyProviderId: 'relay' }, undefined, options), gptBefore);

// 6. Verify Orchestrator touch rows have icons AND are left-aligned (no indicatorPlacement:'leading')
function collect(node, type) {
  if (!node || typeof node !== 'object') return [];
  if (Array.isArray(node)) return node.flatMap((c) => collect(c, type));
  return [...(node.type === type ? [node] : []), ...collect(node.children, type)];
}

const plannerTree = agyPicker.PlannerRows({ base: orch });
const rows = collect(plannerTree, 'row');
assert.ok(rows.length >= 6, `Expected >=6 planner rows, got ${rows.length}`);
for (const r of rows) {
  assert.notEqual(r.props.indicatorPlacement, 'leading', 'Orchestrator rows must be left-aligned (trailing indicator, no leading gap)');
  assert.ok(String(r.props.className || '').includes('text-left'), 'Orchestrator row must include text-left');
}

const gptRow = rows.find((r) => String(r.props['data-model-label']).includes('GPT-6.1Sol'));
assert.ok(gptRow, 'Missing GPT-6.1Sol display row');
assert.ok(JSON.stringify(gptRow).includes('"GPT-6.1Sol"'), 'Expected GPT-6.1Sol display formatting');
const gptRowIcon = collect(gptRow, 'icon')[0];
assert.equal(gptRowIcon.props.iconDetails, gptBefore);

const astraRow = rows.find((r) => String(r.props['data-model-label']).includes('GPT-6.3-Astra'));
assert.ok(astraRow && JSON.stringify(astraRow).includes('"GPT-6.3-Astra"'), 'Expected GPT-6.3-Astra display formatting');

const solRow = rows.find((r) => String(r.props['data-model-label']).includes('GPT-6.1-Sol'));
assert.ok(solRow && JSON.stringify(solRow).includes('"GPT-6.1-Sol"'), 'Expected GPT-6.1-Sol display formatting');

const bareSolRow = rows.find((r) => String(r.props['data-model-label']) === 'Orchestrator · 6.1Sol (Relay)');
assert.ok(bareSolRow && JSON.stringify(bareSolRow).includes('"6.1Sol"'), 'Expected 6.1Sol display formatting');

const chatGpt4oRow = rows.find((r) => String(r.props['data-model-label']).includes('ChatGPT-4o'));
assert.ok(chatGpt4oRow && JSON.stringify(chatGpt4oRow).includes('"ChatGPT-4o"'), 'Expected ChatGPT-4o display formatting');

const claudeRow = rows.find((r) => String(r.props['data-model-label']).includes('Claude-Sonnet-4-6'));
assert.ok(claudeRow, 'Missing Claude-Sonnet-4-6 display row');
assert.equal(collect(claudeRow, 'icon')[0].props.iconDetails, nativeClaudeIcon);

const geminiRow = rows.find((r) => String(r.props['data-model-label']).includes('Gemini-3.1-Pro'));
assert.ok(geminiRow, 'Missing Gemini-3.1-Pro display row');
assert.equal(collect(geminiRow, 'icon')[0].props.iconDetails, nativeGeminiIcon);

// 7. Selecting a custom option keeps raw agyModel while formatting display label
gptRow.props.onClick();
assert.equal(ctx.selectedModel.agyModel, 'gpt-6.1sol');
assert.ok(ctx.selectedModel.label.includes('GPT-6.1Sol'), ctx.selectedModel.label);
assert.ok(agyPicker.plannerTriggerLabel(ctx.selectedModel).startsWith('GPT-6.1Sol'), agyPicker.plannerTriggerLabel(ctx.selectedModel));
assert.equal(ctx.selectedModel.iconDetails, gptBefore);

console.log('PASS model-icons-and-align-test: GPT/Gemini/Claude keyword icons, native reuse, Orchestrator trigger/row icons, left-aligned layout, GPT-6.3-Astra/Sol display casing');
