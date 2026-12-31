// Loaded into the official React bundle by patch_main.py. Keep provider IDs separate
// from the native enum used by the core for tool formatting and plan/execute mode.
const agyPicker = (() => {
  const listeners = new Set();
  let catalog;
  const cache = new WeakMap();
  // The enum is used locally for Gemini tool formatting only, never as a catalog entry.
  const offlineBase = { value: J.Model.GOOGLE_GEMINI_2_5_PRO };
  function read() {
    const empty = { models: [], planners: [], executor: '' };
    if (!window.Android?.customApiRoute) return empty;
    try {
      const s = JSON.parse(window.Android.getCustomApiSettingsJson());
      if (!s.enabled || !s.proxyActive) return empty;
      const clean = modelId => String(modelId || '').trim().replace(/^models\//, '');
      const ids = [s.modelOverride, s.orchestratorModel, s.executorModel, ...(s.catalog || [])];
      const list = values => [...new Set(values.map(clean).filter(Boolean))];
      return { models: list(ids), planners: list([s.orchestratorModel, ...ids]), executor: clean(s.executorModel) };
    } catch (_) { return empty; }
  }
  function snapshot() { return catalog || (catalog = read()); }
  function subscribe(fn) { listeners.add(fn); return () => listeners.delete(fn); }
  window.addEventListener('agy-custom-models', () => {
    catalog = read();
    for (const fn of listeners) fn();
  });
  function useCatalog() { return I.useSyncExternalStore(subscribe, snapshot, snapshot); }
  function label(modelId, planner) { return (planner ? 'Orchestrator · ' : '') + modelId + ' (Custom API)'; }
  function option(modelId, base, planner) {
    // Redux selectors must return the same reference across unrelated state updates.
    if (!cache.has(base)) cache.set(base, new Map());
    const rows = cache.get(base), key = label(modelId, planner);
    if (!rows.has(key)) rows.set(key, { label: key, value: base.value, isCustom: true, agyModel: modelId,
      agyPlanner: planner, modelId: planner ? base.modelId : undefined });
    return rows.get(key);
  }
  function baseModel(options) {
    const available = options.find(m => !m.disabled && !m.isCustom && !uX(m) && m.value);
    return available || (options.length === 0 ? offlineBase : undefined);
  }
  function resolve(options, selection) {
    if (!selection?.customLabel?.endsWith(' (Custom API)')) return;
    const data = snapshot();
    for (const planner of [false, true]) {
      const modelId = data.models.find(modelId => selection.customLabel === label(modelId, planner));
      if (!modelId) continue;
      const base = planner ? GOc(options) : baseModel(options);
      if (base) return option(modelId, base, planner);
    }
  }
  function Rows({ planner, base, selected, pick }) {
    const data = useCatalog();
    const ids = planner ? data.planners : data.models;
    if (!base || base.disabled || !ids.length) return null;
    return I.createElement('div', null,
      I.createElement('div', { className: 'group flex select-none items-center justify-between gap-1 p-1 pl-2 text-sm font-medium' },
        I.createElement('span', { className: 'opacity-50' }, 'Custom API')),
      I.createElement('div', { className: 'flex flex-col gap-px' },
        ids.map(modelId => I.createElement('div', { key: modelId, className: 'group relative' },
          I.createElement(SM, { 'data-testid': planner ? 'orchestrator-picker-row' : 'model-selector-custom-item',
            'data-model-label': label(modelId, planner), selected: selected?.agyModel === modelId && selected.agyPlanner === planner,
            indicatorPlacement: 'leading',
            onClick: () => pick(option(modelId, base, planner)) },
            I.createElement(zX, { reserveSlot: true }),
            I.createElement('span', { 'data-testid': 'model-selector-row-label', className: 'flex items-center gap-1.5 min-w-0' },
              I.createElement('span', { className: 'min-w-0 overflow-x-clip text-ellipsis whitespace-nowrap supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))] text-sm text-left', title: modelId }, modelId)))))));
  }
  function ChatRows() {
    const { modelOptions, selectedModel, setSelectedModel, bestOfNConfig, agyLocal } = BX();
    if (!agyLocal || bestOfNConfig?.isBestOfNEnabled) return null;
    return I.createElement(Rows, { planner: false, base: baseModel(modelOptions), selected: selectedModel, pick: setSelectedModel });
  }
  function PlannerRows({ base }) {
    const { selectedModel, setSelectedModel, bestOfNConfig, agyLocal, orchestratorExecutors } = BX();
    if (!agyLocal || bestOfNConfig?.isBestOfNEnabled || !orchestratorExecutors.length) return null;
    return I.createElement(Rows, { planner: true, base, selected: selectedModel, pick: setSelectedModel });
  }
  function attach(config, choice, models = []) {
    if (!choice?.agyModel) return config;
    const data = snapshot();
    if (!data.models.includes(choice.agyModel)) throw Error('Select a current Custom API model');
    if (choice.agyPlanner && !config.plannerConfig?.planExecuteConfig?.executionModel) {
      throw Error('Orchestrator is unavailable for this conversation');
    }
    const executor = choice.agyPlanner ? data.executor || choice.agyModel : '';
    const execution = config.plannerConfig?.planExecuteConfig?.executionModel;
    const executorId = execution ? models.find(m => m.value === execution)?.modelId : '';
    const handle = window.Android.customApiRoute(choice.agyModel, executor, executorId || '');
    if (!handle) throw Error('Custom API unavailable. Save and restart.');
    const copy = id(N.CascadeConfigSchema, config);
    const planner = copy.plannerConfig;
    const sections = planner.promptSectionCustomizationConfig ||= Bc(N.PromptSectionCustomizationConfigSchema, {});
    sections.appendPromptSections.push(Bc(N.PromptSectionSchema, { content: handle }));
    return copy;
  }
  return { useCatalog, resolve, ChatRows, PlannerRows, attach };
})();
