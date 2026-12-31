// Loaded into the official React bundle by patch_main.py. Keep provider IDs separate
// from the native enum used by the core for tool formatting and plan/execute mode.
const agyPicker = (() => {
  const listeners = new Set();
  let catalog;
  const cache = new WeakMap();
  // The enum is used locally for Gemini tool formatting only, never as a catalog entry.
  const offlineBase = { value: I.Model.GOOGLE_GEMINI_2_5_PRO };
  function read() {
    const empty = { models: [], planners: [], executor: '' };
    if (!window.Android?.customApiRoute) return empty;
    try {
      const s = JSON.parse(window.Android.getCustomApiSettingsJson());
      if (!s.enabled || !s.proxyActive) return empty;
      const clean = id => String(id || '').trim().replace(/^models\//, '');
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
  function useCatalog() { return H.useSyncExternalStore(subscribe, snapshot, snapshot); }
  function label(id, planner) { return (planner ? 'Orchestrator · ' : '') + id + ' (Custom API)'; }
  function option(id, base, planner) {
    // Redux selectors must return the same reference across unrelated state updates.
    if (!cache.has(base)) cache.set(base, new Map());
    const rows = cache.get(base), key = label(id, planner);
    if (!rows.has(key)) rows.set(key, { label: key, value: base.value, isCustom: true, agyModel: id,
      agyPlanner: planner, modelId: planner ? base.modelId : undefined });
    return rows.get(key);
  }
  function baseModel(options) {
    const available = options.find(m => !m.disabled && !m.isCustom && !fV(m) && m.value);
    return available || (options.length === 0 ? offlineBase : undefined);
  }
  function resolve(options, selection) {
    if (!selection?.customLabel?.endsWith(' (Custom API)')) return;
    const data = snapshot();
    for (const planner of [false, true]) {
      const id = data.models.find(id => selection.customLabel === label(id, planner));
      if (!id) continue;
      const base = planner ? EGc(options) : baseModel(options);
      if (base) return option(id, base, planner);
    }
  }
  function Rows({ planner, base, selected, pick }) {
    const data = useCatalog();
    const ids = planner ? data.planners : data.models;
    if (!base || base.disabled || !ids.length) return null;
    return H.createElement('div', { 'data-testid': planner ? 'agy-planner-models' : 'agy-chat-models',
      style: { maxHeight: '42dvh', overflowY: 'auto', maxWidth: '75vw' } },
      H.createElement(QK, null),
      H.createElement('div', { className: 'px-2 py-1 text-xs font-medium text-muted-foreground' }, 'Custom API'),
      ids.map(id => H.createElement(MK, { key: id, 'data-testid': planner ? 'orchestrator-picker-row' : 'model-selector-custom-item',
        'data-model-label': label(id, planner), selected: selected?.agyModel === id && selected.agyPlanner === planner,
        onClick: () => pick(option(id, base, planner)) },
        H.createElement('span', { className: 'min-w-0 truncate text-sm text-left', title: id }, id))));
  }
  function ChatRows() {
    const { modelOptions, selectedModel, setSelectedModel, bestOfNConfig, agyLocal } = qV();
    if (!agyLocal || bestOfNConfig?.isBestOfNEnabled) return null;
    return H.createElement(Rows, { planner: false, base: baseModel(modelOptions), selected: selectedModel, pick: setSelectedModel });
  }
  function PlannerRows({ base }) {
    const { selectedModel, setSelectedModel, agyLocal, orchestratorExecutors } = qV();
    if (!agyLocal || !orchestratorExecutors.length) return null;
    return H.createElement(Rows, { planner: true, base, selected: selectedModel, pick: setSelectedModel });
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
    const copy = cd(O.CascadeConfigSchema, config);
    const planner = copy.plannerConfig;
    const sections = planner.promptSectionCustomizationConfig ||= Ac(O.PromptSectionCustomizationConfigSchema, {});
    sections.appendPromptSections.push(Ac(O.PromptSectionSchema, { content: handle }));
    return copy;
  }
  return { useCatalog, resolve, ChatRows, PlannerRows, attach };
})();
