// Loaded into the official React bundle by patch_main.py. Provider IDs are kept
// out of user-visible labels and are used only in persisted custom labels.
const agyPicker = (() => {
  const listeners = new Set();
  const EFFORTS = ['auto', 'off', 'minimal', 'low', 'medium', 'high', 'xhigh'];
  const EFFORT_STORAGE_KEY = 'agy.customModelEffort.v1';
  const remembered = Object.create(null);
  try {
    const saved = JSON.parse(window.localStorage.getItem(EFFORT_STORAGE_KEY) || '{}');
    for (const [key, value] of Object.entries(saved)) {
      if (EFFORTS.includes(value)) remembered[key] = value;
    }
  } catch (_) {}
  function cleanThinking(level) {
    const value = String(level || '').trim().toLowerCase();
    return EFFORTS.includes(value) ? value : 'auto';
  }
  function effortLabel(level) {
    const lang = window.__agUiI18n?.getResolvedLang?.() || window.__AG_RESOLVED_LANG__ || window.__AG_LANG__
      || (typeof navigator !== 'undefined' && navigator.language) || 'en';
    const zh = /^zh/i.test(lang), tw = /^zh[-_](tw|hk|hant)/i.test(lang);
    if (level === 'auto') return tw ? '自動' : zh ? '自动' : 'Auto';
    if (level === 'minimal') return 'Minimal';
    const native = typeof kX === 'function' && kX(level === 'off' ? 'none' : level);
    if (native) return native;
    if (level === 'off') return tw ? '關閉' : zh ? '关闭' : 'Off';
    return {low: 'Low', medium: 'Medium', high: 'High', xhigh: 'XHigh'}[level];
  }
  function rememberEffort(providerId, modelId, effort) {
    remembered[providerId + '\0' + modelId] = cleanThinking(effort);
    try { window.localStorage.setItem(EFFORT_STORAGE_KEY, JSON.stringify(remembered)); } catch (_) {}
  }
  function effectiveEffort(provider, modelId, selected, planner) {
    if (selected?.agyProviderId === provider.id && selected.agyModel === modelId && selected.agyPlanner === planner && selected.agyThinking) {
      return cleanThinking(selected.agyThinking);
    }
    return remembered[provider.id + '\0' + modelId] || provider.thinkingLevel;
  }
  let catalog;
  const cache = new WeakMap();
  const offlineBase = { value: J.Model.GOOGLE_GEMINI_2_5_PRO };
  function clean(modelId) { return String(modelId || '').trim().replace(/^models\//, ''); }
  function list(values) { return [...new Set((values || []).map(clean).filter(Boolean))]; }
  function displayName(provider) {
    const name = String(provider.name || '').trim();
    if (name) return name;
    try { return new URL(provider.baseUrl).hostname; } catch (_) { return provider.id || 'Custom API'; }
  }
  function read() {
    const empty = { providers: [], models: [], planners: [] };
    if (!window.Android?.customApiRoute) return empty;
    try {
      const s = JSON.parse(window.Android.getCustomApiSettingsJson());
      if (!s.proxyActive) return empty;
      const source = Array.isArray(s.providers) ? s.providers : [s];
      const providers = [];
      for (const raw of source) {
        if (!raw || !raw.enabled || !raw.baseUrl) continue;
        const id = String(raw.id || '').trim();
        if (!id) continue;
        const native = raw.executorSource === 'native';
        const executor = native ? '' : clean(raw.executorModel);
        const models = list([raw.modelOverride, raw.orchestratorModel, executor, ...(raw.catalog || [])]);
        providers.push({ id, name: displayName(raw), chatGpt: raw.protocol === 'chatgpt', models, thinkingLevel: cleanThinking(raw.thinkingLevel),
          planners: list([raw.orchestratorModel, ...models]),
          executor, native, nativeExecutorId: native ? String(raw.nativeExecutorId || '').trim() : '', modelOverride: clean(raw.modelOverride),
          orchestratorModel: clean(raw.orchestratorModel) });
      }
      return { providers,
        models: providers.flatMap((provider) => provider.models.map((modelId) => ({ providerId: provider.id, modelId }))),
        planners: providers.flatMap((provider) => provider.planners.map((modelId) => ({ providerId: provider.id, modelId }))) };
    } catch (_) { return empty; }
  }
  function NativeExecutors({enabled}) {
    const options = Ll(fC);
    const roles = QOc(enabled);
    I.useEffect(() => {
      const candidates = enabled && GOc(options) && roles?.executors?.length && roles?.orchestrators?.length
        ? vX(options, 'executor', roles).filter(usableSlot) : [];
      window.__agyNativeExecutors = candidates.map(m => ({id: m.modelId, label: m.label || m.modelId}));
      window.dispatchEvent(new Event('agy-native-executors'));
      return () => {
        delete window.__agyNativeExecutors;
        window.dispatchEvent(new Event('agy-native-executors'));
      };
    }, [enabled, options, roles]);
    return null;
  }
  function localText(en, cn, tw) {
    const lang = window.__agUiI18n?.getResolvedLang?.() || window.__AG_RESOLVED_LANG__ || window.__AG_LANG__ || window.navigator?.language || 'en';
    return /^zh[-_](tw|hk|hant)/i.test(lang) ? tw : /^zh/i.test(lang) ? cn : en;
  }
  function executorLabel(provider, modelId) {
    const name = provider.native
      ? provider.nativeExecutorId || localText('Orchestrator settings', '跟随编排器设置', '跟隨編排器設定')
      : provider.executor && provider.executor !== modelId ? provider.executor : localText('Same model', '同一模型', '同一模型');
    return localText('Executor: ', '执行：', '執行：') + name;
  }
  function snapshot() { return catalog || (catalog = read()); }
  function subscribe(fn) { listeners.add(fn); return () => listeners.delete(fn); }
  function refreshCatalog() {
    const next = read();
    if (JSON.stringify(next.providers) === JSON.stringify(catalog?.providers)) return;
    catalog = next;
    for (const fn of listeners) fn();
  }
  window.addEventListener('agy-custom-models', refreshCatalog);
  window.addEventListener('focus', refreshCatalog);
  window.addEventListener('pointerdown', () => { if (!catalog?.models.length) refreshCatalog(); }, true);
  function useCatalog() { return I.useSyncExternalStore(subscribe, snapshot, snapshot); }
  function stableLabel(providerId, modelId, planner, thinking) {
    const suffix = thinking ? ':t=' + cleanThinking(thinking) : '';
    return 'agy:' + providerId + ':' + (planner ? 'planner' : 'chat') + ':' + modelId + suffix + ' (Custom API)';
  }
  function friendlyLabel(provider, modelId, planner, thinking) {
    const t = cleanThinking(thinking);
    const effort = t === 'auto' ? '' : ' · ' + effortLabel(t);
    return (planner ? 'Orchestrator · ' : '') + modelId + effort + ' (' + provider.name + ')';
  }
  function plannerTriggerLabel(choice) {
    return choice?.agyPlanner ? friendlyLabel({name: choice.agyProviderName || 'Custom API'}, choice.agyModel, false, choice.agyThinking) : '';
  }
  function legacyLabel(providerId, modelId, planner) { return providerId === 'legacy' ? (planner ? 'Orchestrator · ' : '') + modelId + ' (Custom API)' : null; }
  function option(provider, modelId, base, planner, thinking) {
    const t = thinking ? cleanThinking(thinking) : '';
    if (!cache.has(base)) cache.set(base, new Map());
    const rows = cache.get(base);
    const key = stableLabel(provider.id, modelId, planner, t);
    const label = friendlyLabel(provider, modelId, planner, t);
    if (rows.get(key)?.agyProviderName !== provider.name || rows.get(key)?.label !== label) rows.set(key, {
      label, value: base.value, isCustom: true, agyThinking: t,
      agyModel: modelId, agyProviderId: provider.id, agyProviderName: provider.name,
      agyPlanner: planner, modelId: planner ? base.modelId : undefined
    });
    return rows.get(key);
  }
  function rejectedKey(value) {
    return value === (J.Model.PLACEHOLDER_M556 ?? 1556) || J.Model[value] === 'PLACEHOLDER_M556';
  }
  function usableSlot(m) {
    return !!m && !m.disabled && !m.isCustom && !uX(m) && Number.isInteger(m.value) && m.value > 0
      && !rejectedKey(m.value) && m.value !== J.Model.GOOGLE_GEMINI_INTERNAL_BYOM;
  }
  function baseModel(options) {
    const usable = options.filter(usableSlot);
    return usable.find(m => !J.Model[m.value]?.startsWith('PLACEHOLDER_')) || usable[0] || offlineBase;
  }
  function planPair(choice, planners, executors, defaultPlan, defaultExec, preference) {
    const provider = snapshot().providers.find(p => p.id === choice.agyProviderId);
    const none = {planner: J.Model.UNSPECIFIED, executor: J.Model.UNSPECIFIED};
    if (!provider) return none;
    const valid = m => usableSlot(m) && !!clean(m.modelId);
    const plans = planners.filter(valid);
    const workers = executors.filter(valid);
    const pinned = provider.nativeExecutorId;
    const candidates = pinned ? workers.filter(m => m.modelId === pinned)
      : [workers.find(m => m.value === preference), workers.find(m => m.value === defaultExec), ...workers];
    if (pinned && candidates.length !== 1) return none;
    for (const worker of candidates) {
      if (!worker) continue;
      const distinct = m => m.value !== worker.value && clean(m.modelId) !== clean(worker.modelId);
      const plan = plans.find(m => m.value === defaultPlan && distinct(m)) || plans.find(distinct);
      if (plan) return {planner: plan.value, executor: worker.value};
    }
    return none;
  }
  function keepFreshModels(current, saved, getLocalModels) {
    const marked = p => p?.promptSectionCustomizationConfig?.appendPromptSections?.some(
      section => /^\[\[agy-route:[0-9a-f-]{36}\]\]$/.test(section.content));
    if (marked(current)) return true;
    if (marked(saved)) throw Error(localText('Reselect the custom model.', '请重新选择自定义模型。', '請重新選擇自訂模型。'));
    if (!current?.planModel || rejectedKey(current.planModel) || rejectedKey(current.planExecuteConfig?.executionModel)) return false;
    if (!rejectedKey(saved.planModel) && !rejectedKey(saved.planExecuteConfig?.executionModel)) return false;
    const models = getLocalModels?.();
    return !!models?.length && !models.some(m => !m.disabled && rejectedKey(m.value));
  }
  function resolve(options, selection) {
    if (!selection?.customLabel?.endsWith(' (Custom API)')) return;
    const data = snapshot();
    for (const planner of [false, true]) {
      for (const provider of data.providers) {
        const ids = planner ? provider.planners : provider.models;
        for (const modelId of ids) {
          const label = selection.customLabel;
          const plain = label === stableLabel(provider.id, modelId, planner) || label === legacyLabel(provider.id, modelId, planner);
          const effort = plain ? '' : EFFORTS.find((t) => label === stableLabel(provider.id, modelId, planner, t));
          if (effort === undefined) continue;
          const base = planner ? GOc(options) : baseModel(options);
          if (base) return option(provider, modelId, base, planner, effort);
        }
      }
    }
  }
  function Rows({ planner, base, selected, pick, hideThinkingEffort, setIsOpen }) {
    const data = useCatalog();
    if (!base || base.disabled) return null;
    const groups = data.providers.filter((provider) => (planner ? provider.planners : provider.models).length);
    if (!groups.length) return null;
    const hasSubmenu = !hideThinkingEffort && typeof ZM === 'function' && typeof $M === 'function'
      && typeof RM === 'function' && typeof UM === 'function' && typeof VM === 'function';
    function pickEffort(provider, modelId, effort) {
      rememberEffort(provider.id, modelId, effort);
      pick(option(provider, modelId, base, planner, effort));
      if (planner && typeof setIsOpen === 'function') setIsOpen(false);
    }
    function modelRow(provider, modelId) {
      const active = selected?.agyModel === modelId && selected?.agyProviderId === provider.id && selected.agyPlanner === planner;
      const current = effectiveEffort(provider, modelId, selected, planner);
      const choose = (effort) => pickEffort(provider, modelId, effort);
      const props = {selected: active, 'data-provider-id': provider.id, 'data-effort': current,
        'data-model-label': friendlyLabel(provider, modelId, planner, current)};
      const icon = I.createElement(zX, {reserveSlot: true});
      const trim = 'supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))]';
      const text = I.createElement('span', {title: modelId,
        className: 'min-w-0 overflow-x-clip text-ellipsis whitespace-nowrap text-sm text-left ' + trim,
        ...(hasSubmenu && !planner ? {'data-testid': 'model-selector-effort-group', 'data-model-base': modelId} : {})}, modelId);
      const label = planner && active ? I.createElement('span', {className: 'flex flex-col min-w-0'}, text,
        I.createElement('span', {className: 'text-xs text-muted-foreground truncate'}, executorLabel(provider, modelId))) : text;
      if (!hasSubmenu) return I.createElement('div', {key: modelId, className: 'group relative'},
        I.createElement(SM, {...props, 'data-testid': planner ? 'orchestrator-picker-row' : 'model-selector-custom-item',
          indicatorPlacement: 'leading', onClick: () => choose(current)}, icon,
          I.createElement('span', {'data-testid': 'model-selector-row-label', className: 'flex items-center gap-1.5 min-w-0'}, label)));
      // Touch users cannot trigger onDesktopClick. Keep the primary action at this level.
      if (planner && window.matchMedia?.('(pointer: coarse)').matches) {
        return I.createElement('div', {key: modelId, className: 'flex items-center gap-1'},
          I.createElement('div', {className: 'flex-1 min-w-0'},
            I.createElement(SM, {...props, 'data-testid': 'orchestrator-picker-row',
              indicatorPlacement: 'leading', onClick: () => choose(current)}, icon,
              I.createElement('span', {'data-testid': 'model-selector-row-label', className: 'flex items-center gap-1.5 min-w-0'}, label))),
          I.createElement(ZM, {title: modelId},
            I.createElement($M, {'data-testid': 'orchestrator-effort-trigger', className: '!w-auto shrink-0 opacity-80'},
              I.createElement('span', {className: 'shrink-0 text-sm ' + trim}, effortLabel(current))),
            I.createElement(RM, {side: 'right', align: 'start', className: 'min-w-40'},
              I.createElement(UM, {value: active ? current : '', onValueChange: choose},
                EFFORTS.map((effort) => I.createElement(VM, {key: effort, value: effort, closeOnClick: true},
                  I.createElement('span', {'data-testid': 'orchestrator-picker-effort',
                    'data-effort': effort}, effortLabel(effort))))))));
      }
      return I.createElement(ZM, {key: modelId, title: modelId},
        I.createElement($M, {...props, 'data-testid': planner ? 'orchestrator-picker-row' : 'model-selector-effort-group-row',
          'data-model-base': modelId, onDesktopClick: () => choose(current)}, icon, label,
          I.createElement('span', {className: 'shrink-0 opacity-70 text-sm ' + trim}, effortLabel(current))),
        I.createElement(RM, {side: 'right', align: 'start', className: planner ? 'min-w-40' : 'min-w-40 max-w-60'},
          !planner && typeof OBd === 'function' ? I.createElement(OBd, {variant: 'submenu'}) : null,
          I.createElement(UM, {value: active ? current : '', onValueChange: choose},
            EFFORTS.map((effort) => I.createElement(VM, {key: effort, value: effort, closeOnClick: true},
              I.createElement('span', {'data-testid': planner ? 'orchestrator-picker-effort' : 'model-selector-effort-option',
                'data-effort': effort}, effortLabel(effort)))))));
    }
    return I.createElement(I.Fragment, null, groups.map((provider) => {
      const ids = planner ? provider.planners : provider.models;
      return I.createElement('div', {key: provider.id},
        I.createElement('div', {className: 'group flex select-none items-center justify-between gap-1 p-1 pl-2 text-sm font-medium'},
          I.createElement('span', {className: 'opacity-50'}, provider.name),
          provider.chatGpt ? I.createElement('a', {className: 'text-xs text-muted-foreground',
            href: 'https://chatgpt.com/settings/usage', target: '_blank', rel: 'noopener noreferrer',
            onClick: e => e.stopPropagation()}, localText('ChatGPT plan usage', 'ChatGPT 套餐用量', 'ChatGPT 方案用量')) : null),
        I.createElement('div', {className: 'flex flex-col gap-px'}, ids.map((modelId) => modelRow(provider, modelId))));
    }));
  }
  function ChatRows() {
    const { modelOptions, selectedModel, setSelectedModel, hideThinkingEffort, setIsOpen, bestOfNConfig, agyLocal } = BX();
    if (!agyLocal || bestOfNConfig?.isBestOfNEnabled) return null;
    return I.createElement(Rows, { planner: false, base: baseModel(modelOptions), selected: selectedModel, pick: setSelectedModel, hideThinkingEffort, setIsOpen });
  }
  function PlannerRows({ base }) {
    const { selectedModel, setSelectedModel, hideThinkingEffort, setIsOpen, bestOfNConfig, agyLocal, orchestratorExecutors } = BX();
    if (!agyLocal || bestOfNConfig?.isBestOfNEnabled) return null;
    if (!orchestratorExecutors?.length) return I.createElement('div', {className:'px-2 py-1 text-sm text-muted-foreground'},
      localText('Custom API: no eligible executor. Refresh models.', '自定义 API：暂无可用执行模型，请刷新模型列表。', '自訂 API：暫無可用執行模型，請重新整理模型清單。'));
    return I.createElement(Rows, { planner: true, base, selected: selectedModel, pick: setSelectedModel, hideThinkingEffort, setIsOpen });
  }
  function attach(config, choice, models = []) {
    if (!choice?.agyModel) {
      const existing = config?.plannerConfig?.promptSectionCustomizationConfig?.appendPromptSections;
      if (!existing?.some(section => /^\[\[agy-route:[0-9a-f-]{36}\]\]$/.test(section.content))) return config;
      const copy = id(N.CascadeConfigSchema, config);
      copy.plannerConfig.promptSectionCustomizationConfig.appendPromptSections =
        copy.plannerConfig.promptSectionCustomizationConfig.appendPromptSections.filter(
          section => !/^\[\[agy-route:[0-9a-f-]{36}\]\]$/.test(section.content));
      return copy;
    }
    const data = snapshot();
    const provider = data.providers.find((item) => item.id === choice.agyProviderId);
    if (!provider || !provider.models.includes(choice.agyModel)) throw Error('Select a current Custom API model');
    const copy = id(N.CascadeConfigSchema, config);
    const planner = copy.plannerConfig ||= Bc(N.CascadePlannerConfigSchema, {});
    planner.customModelInfoOverride = undefined;
    let executor = '', executorId = '', pairing = '';
    if (choice.agyPlanner) {
      const slot = (value) => {
        const matches = models.filter(m => m.value === value && usableSlot(m) && clean(m.modelId));
        return matches.length === 1 ? matches[0] : null;
      };
      const plan = slot(planner.planModel);
      const worker = slot(planner.planExecuteConfig?.executionModel);
      if (!plan || !worker || plan.value === worker.value || clean(plan.modelId) === clean(worker.modelId)
          || (provider.nativeExecutorId && worker.modelId !== provider.nativeExecutorId)) {
        throw Error(localText('Refresh models and reselect the planner and executor.',
          '请刷新模型列表，重新选择规划和执行模型。', '請重新整理模型清單，重新選擇規劃和執行模型。'));
      }
      executorId = worker.modelId;
      executor = provider.native ? '' : provider.executor || choice.agyModel;
      pairing = JSON.stringify({native: provider.native, plannerId: plan.modelId,
        plannerValue: plan.value, executorValue: worker.value,
        plannerKey: J.Model[plan.value], executorKey: J.Model[worker.value]});
    } else {
      planner.planModel = baseModel(models).value;
      planner.planExecuteConfig = undefined;
    }
    const handle = window.Android.customApiRoute(choice.agyModel, choice.agyProviderId, executor, executorId, choice.agyThinking || '', pairing);
    if (!handle) throw Error('Custom API unavailable. Save and restart.');
    const sections = planner.promptSectionCustomizationConfig ||= Bc(N.PromptSectionCustomizationConfigSchema, {});
    sections.appendPromptSections = sections.appendPromptSections.filter(section => !/^\[\[agy-route:[0-9a-f-]{36}\]\]$/.test(section.content));
    sections.appendPromptSections.push(Bc(N.PromptSectionSchema, { content: handle }));
    return copy;
  }
  function readUsageProviders() {
    if (!window.Android?.getCustomApiSettingsJson) return [];
    try {
      const s = JSON.parse(window.Android.getCustomApiSettingsJson());
      const source = Array.isArray(s?.providers) ? s.providers : [s];
      const out = [];
      for (const raw of source) {
        if (!raw || !raw.enabled || !raw.baseUrl) continue;
        const id = String(raw.id || '').trim();
        if (!id) continue;
        const chatGpt = raw.protocol === 'chatgpt';
        let host = '', httpsUrl = false;
        try {
          const parsed = new URL(String(raw.baseUrl));
          host = parsed.hostname.toLowerCase();
          httpsUrl = parsed.protocol === 'https:';
        } catch (_) {}
        out.push({
          id,
          name: displayName(raw),
          chatGpt,
          hasApiKey: !!raw.hasApiKey,
          httpsUrl,
          officialOpenAi: host === 'api.openai.com'
        });
      }
      return out;
    } catch (_) { return []; }
  }
  function formatQuotaNumber(value) {
    if (typeof value !== 'number' || !Number.isFinite(value)) return '';
    try { return value.toLocaleString(); } catch (_) { return String(value); }
  }
  function formatQuotaValue(value, quotaPerUnit) {
    if (typeof value !== 'number' || !Number.isFinite(value)) return '';
    if (typeof quotaPerUnit === 'number' && Number.isFinite(quotaPerUnit) && quotaPerUnit > 0) {
      const usd = value / quotaPerUnit;
      const sign = usd < 0 ? '-' : '';
      const abs = Math.abs(usd);
      return sign + '$' + (abs > 0 && abs < 0.01 ? abs.toFixed(4) : abs.toFixed(2));
    }
    return formatQuotaNumber(value);
  }
  function usageErrorText(code) {
    switch (code) {
      case 'unsupported':
        return localText('Site does not support New API token usage.', '该站点不支持 New API 令牌额度查询。', '該站點不支援 New API 權杖額度查詢。');
      case 'auth_failed':
        return localText('Authentication failed. Check the API key.', '鉴权失败，请检查 API Key。', '驗證失敗，請檢查 API Key。');
      case 'rate_limited':
        return localText('Rate limited. Try again shortly.', '请求过于频繁，请稍后重试。', '請求過於頻繁，請稍後重試。');
      case 'missing_api_key':
        return localText('API key required.', '未配置 API Key。', '未設定 API Key。');
      case 'provider_unavailable':
        return localText('Provider is disabled or unavailable.', '该服务商未启用或不可用。', '該服務商未啟用或不可用。');
      case 'network_error':
        return localText('Network request failed.', '网络请求失败。', '網路請求失敗。');
      case 'timeout':
        return localText('Request timed out.', '查询超时，请重试。', '查詢逾時，請重試。');
      default:
        return localText('Failed to read quota.', '额度查询失败或返回格式不支持。', '額度查詢失敗或回傳格式不支援。');
    }
  }
  function UsageRows() {
    useCatalog();
    const [providers, setProviders] = I.useState(readUsageProviders);
    const [chatGptState, setChatGptState] = I.useState(null);
    const [usageByProvider, setUsageByProvider] = I.useState(() => Object.create(null));
    const mountedRef = I.useRef(true);
    const timersRef = I.useRef(new Set());
    const seqRef = I.useRef(Object.create(null));

    const schedule = (fn, ms) => {
      const id = setTimeout(() => {
        timersRef.current.delete(id);
        if (mountedRef.current) fn();
      }, ms);
      timersRef.current.add(id);
      return id;
    };

    I.useEffect(() => {
      mountedRef.current = true;
      const sync = () => { if (mountedRef.current) setProviders(readUsageProviders()); };
      sync();
      window.addEventListener('agy-custom-models', sync);
      return () => {
        mountedRef.current = false;
        window.removeEventListener('agy-custom-models', sync);
        for (const id of timersRef.current) clearTimeout(id);
        timersRef.current.clear();
      };
    }, []);

    const hasChatGpt = providers.some((p) => p.chatGpt);
    const thirdParty = providers.filter((p) => !p.chatGpt);

    I.useEffect(() => {
      if (!hasChatGpt || !window.Android?.chatGptAuth) {
        setChatGptState(null);
        return;
      }
      let cancelled = false;
      const pollStatus = (retriesLeft) => {
        if (cancelled || !mountedRef.current) return;
        let res = null;
        try { res = JSON.parse(window.Android.chatGptAuth('status')); } catch (_) {}
        setChatGptState(res);
        if (retriesLeft > 0 && res?.state === 'pending' && res?.operation === 'loading') {
          schedule(() => pollStatus(retriesLeft - 1), 400);
        }
      };
      pollStatus(3);
      return () => { cancelled = true; };
    }, [hasChatGpt]);

    if (!hasChatGpt && !thirdParty.length) return null;

    const queryProvider = (providerId) => {
      const fetcher = window.Android?.fetchCustomApiUsage;
      const reader = window.Android?.getCustomApiUsageJson || window.Android?.getCustomApiModelsJson;
      if (typeof fetcher !== 'function' || typeof reader !== 'function') return;
      const seq = (seqRef.current[providerId] || 0) + 1;
      seqRef.current[providerId] = seq;
      setUsageByProvider((prev) => ({ ...prev, [providerId]: { loading: true } }));
      let reqId = '';
      try { reqId = String(fetcher(providerId) || ''); } catch (_) {}
      if (!reqId) {
        setUsageByProvider((prev) => ({ ...prev, [providerId]: { loading: false, ok: false, errorCode: 'provider_unavailable' } }));
        return;
      }
      const deadline = Date.now() + 12000;
      const poll = () => {
        if (!mountedRef.current || seqRef.current[providerId] !== seq) return;
        let parsed = null;
        try { parsed = JSON.parse(reader(reqId)); } catch (_) {}
        if (!parsed || parsed.fetching) {
          if (Date.now() >= deadline) {
            setUsageByProvider((prev) => ({ ...prev, [providerId]: { loading: false, ok: false, errorCode: 'timeout' } }));
            return;
          }
          schedule(poll, 250);
          return;
        }
        setUsageByProvider((prev) => ({ ...prev, [providerId]: { loading: false, ...parsed } }));
      };
      schedule(poll, 120);
    };

    const stop = (e) => e.stopPropagation();
    const signedIn = chatGptState?.state === 'signed_in';
    const chatLoading = chatGptState?.state === 'pending';

    return I.createElement('div', {
      'data-testid': 'agy-custom-usage-section',
      className: 'border-t border-border/60 mt-1 pt-2 px-3 pb-2 flex flex-col gap-2 text-xs',
      onClick: stop,
      onPointerDown: stop
    },
      I.createElement('div', {className: 'text-[11px] font-medium text-muted-foreground'},
        localText('Custom API & ChatGPT', '自定义 API 与 ChatGPT', '自訂 API 與 ChatGPT')),
      hasChatGpt ? I.createElement('div', {
        'data-testid': 'agy-usage-chatgpt-row',
        className: 'rounded-md border border-border/50 bg-secondary/40 px-2.5 py-2 flex flex-col gap-1'
      },
        I.createElement('div', {className: 'flex items-center justify-between gap-2'},
          I.createElement('span', {className: 'font-medium text-foreground truncate'},
            'ChatGPT' + (signedIn && chatGptState?.email ? ' · ' + chatGptState.email : '')),
          signedIn ? I.createElement('a', {
            'data-testid': 'agy-usage-chatgpt-link',
            href: 'https://chatgpt.com/settings/usage',
            target: '_blank',
            rel: 'noopener noreferrer',
            onClick: stop,
            className: 'shrink-0 text-xs font-medium underline underline-offset-2 text-foreground hover:opacity-80 py-0.5'
          }, localText('View official usage ↗', '查看官方额度 ↗', '查看官方額度 ↗')) : null),
        I.createElement('div', {className: 'text-[11px] text-muted-foreground'},
          signedIn
            ? localText('Shared ChatGPT plan limits are shown on the official usage page.',
                'ChatGPT 共享套餐额度请在官方用量页查看。', 'ChatGPT 共享方案額度請於官方用量頁查看。')
            : chatLoading
              ? localText('Checking ChatGPT sign-in status…', '正在检查 ChatGPT 登录状态…', '正在檢查 ChatGPT 登入狀態…')
              : localText('Sign in to ChatGPT in Settings to view official plan usage.',
                  '请先在设置中登录 ChatGPT 后查看官方额度。', '請先在設定中登入 ChatGPT 後查看官方額度。'))) : null,
      thirdParty.map((provider) => {
        const entry = usageByProvider[provider.id];
        const eligible = !provider.officialOpenAi && provider.httpsUrl && provider.hasApiKey;
        const canQuery = eligible && typeof window.Android?.fetchCustomApiUsage === 'function';
        const btnLabel = entry?.loading
          ? localText('Checking…', '查询中…', '查詢中…')
          : entry ? localText('Refresh', '刷新', '重新整理')
            : localText('Check New API usage', '查 New API 额度', '查 New API 額度');
        const hasTokenLine = entry?.ok && (entry.unlimitedToken || typeof entry.tokenAvailable === 'number' || typeof entry.tokenUsed === 'number');
        const hasAccountLine = entry?.ok && (typeof entry.accountAvailable === 'number' || typeof entry.accountUsed === 'number');
        return I.createElement('div', {
          key: provider.id,
          'data-testid': 'agy-usage-provider-row',
          'data-provider-id': provider.id,
          className: 'rounded-md border border-border/50 bg-secondary/40 px-2.5 py-2 flex flex-col gap-1'
        },
          I.createElement('div', {className: 'flex items-center justify-between gap-2'},
            I.createElement('span', {className: 'font-medium text-foreground truncate', title: provider.name}, provider.name),
            canQuery ? I.createElement('button', {
              type: 'button',
              'data-testid': 'agy-usage-query-btn',
              disabled: !!entry?.loading,
              onClick: (e) => { e.stopPropagation(); queryProvider(provider.id); },
              className: 'shrink-0 rounded border border-border bg-background/80 px-2 py-1 min-h-7 text-[11px] font-medium text-foreground hover:bg-accent disabled:opacity-50'
            }, btnLabel) : null),
          !eligible ? I.createElement('div', {className: 'text-[11px] text-muted-foreground'},
            provider.officialOpenAi
              ? localText('Official OpenAI API does not expose a balance endpoint.', '官方 OpenAI API 不提供余额查询接口。', '官方 OpenAI API 不提供餘額查詢介面。')
              : !provider.hasApiKey
                ? localText('API key required to query New API usage.', '配置 API Key 后可查 New API 额度。', '設定 API Key 後可查 New API 額度。')
                : localText('HTTPS URL required for New API usage query.', '仅支持 HTTPS 站点的 New API 额度查询。', '僅支援 HTTPS 站點的 New API 額度查詢。')) : null,
          entry && !entry.loading && entry.ok ? (() => {
            const qpu = typeof entry.quotaPerUnit === 'number' && Number.isFinite(entry.quotaPerUnit) && entry.quotaPerUnit > 0
              ? entry.quotaPerUnit : null;
            const fmt = (v) => formatQuotaValue(v, qpu);
            const accountEl = hasAccountLine ? I.createElement('div', {
              'data-testid': 'agy-usage-account-line',
              className: entry.unlimitedToken ? 'text-foreground' : 'text-muted-foreground'
            }, [
              typeof entry.accountAvailable === 'number'
                ? localText('Account remaining: ', '账户剩余：', '帳戶剩餘：') + fmt(entry.accountAvailable) : '',
              typeof entry.accountUsed === 'number'
                ? localText('Used: ', '已用：', '已用：') + fmt(entry.accountUsed) : ''
            ].filter(Boolean).join(' · ')) : null;
            const tokenEl = hasTokenLine ? I.createElement('div', {
              'data-testid': 'agy-usage-token-line',
              className: entry.unlimitedToken && hasAccountLine ? 'text-muted-foreground' : 'text-foreground'
            }, entry.unlimitedToken
              ? localText('Token quota: Unlimited', '令牌额度：无限', '權杖額度：無限')
                + (typeof entry.tokenUsed === 'number'
                  ? ' · ' + localText('Used: ', '已用：', '已用：') + fmt(entry.tokenUsed) : '')
              : [
                  typeof entry.tokenAvailable === 'number'
                    ? localText('Token remaining: ', '令牌剩余：', '權杖剩餘：') + fmt(entry.tokenAvailable) : '',
                  typeof entry.tokenUsed === 'number'
                    ? localText('Used: ', '已用：', '已用：') + fmt(entry.tokenUsed) : ''
                ].filter(Boolean).join(' · ')) : null;
            return I.createElement('div', {className: 'flex flex-col gap-0.5 text-[11px]'},
              I.createElement('div', {className: 'text-muted-foreground'},
                qpu
                  ? localText('Source: New API (USD via /api/status)', '来源：New API（按 /api/status 换算 USD）', '來源：New API（依 /api/status 換算 USD）')
                  : localText('Source: New API (raw site quota units)', '来源：New API（原始站点额度单位）', '來源：New API（原始站點額度單位）')),
              entry.unlimitedToken ? accountEl : tokenEl,
              entry.unlimitedToken ? tokenEl : accountEl);
          })() : null,
          entry && !entry.loading && entry.ok === false ? I.createElement('div', {
            'data-testid': 'agy-usage-error-line',
            className: 'text-[11px] text-destructive'
          }, usageErrorText(entry.errorCode)) : null);
      }));
  }
  return { NativeExecutors, planPair, keepFreshModels, useCatalog, resolve, ChatRows, PlannerRows, UsageRows, attach, stableLabel, plannerTriggerLabel };
})();
