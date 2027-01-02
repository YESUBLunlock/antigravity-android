'use strict';

const assert = require('assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const REPO = path.resolve(__dirname, '../..');
const SRC_PATH = path.join(REPO, 'web/src/core/content-safety-card.js');
const MAIN_PATH = path.join(REPO, 'web/main.js');
const BUILT_MAIN_PATH = process.argv[2] || '';

function createMockReact() {
  return {
    createElement(type, props, ...children) {
      return { type, props: props || {}, children };
    },
  };
}

function loadCardModule({ storeTheme = 'dark', bodyClasses = [], windowObj = {} } = {}) {
  const code = fs.readFileSync(SRC_PATH, 'utf8');
  const I = createMockReact();
  const RB = Symbol('theme');
  const Ll = storeTheme === null ? undefined : () => storeTheme;
  const document = {
    documentElement: { lang: windowObj.__docLang || '', classList: { contains: () => false } },
    body: { classList: { contains: cls => bodyClasses.includes(cls) } },
  };
  const win = Object.assign({}, windowObj);
  const sandbox = {
    I,
    Ll,
    RB,
    window: win,
    document,
    navigator: { language: windowObj.__navLang || 'en-US' },
    console,
    Promise,
  };
  vm.createContext(sandbox);
  vm.runInContext(code + '\nthis.__card = agySafetyCard;', sandbox);
  return { card: sandbox.__card, win };
}

function findNodes(tree, predicate, out = []) {
  if (!tree || typeof tree !== 'object') return out;
  if (predicate(tree)) out.push(tree);
  if (Array.isArray(tree.children)) {
    for (const child of tree.children) findNodes(child, predicate, out);
  }
  return out;
}

function collectText(tree) {
  if (tree === null || tree === undefined || typeof tree === 'boolean') return '';
  if (typeof tree === 'string' || typeof tree === 'number') return String(tree);
  if (Array.isArray(tree)) return tree.map(collectText).join('');
  if (typeof tree === 'object' && Array.isArray(tree.children)) return tree.children.map(collectText).join('');
  return '';
}

// 1. Exact Gemini content safety error detection
{
  const { card } = loadCardModule();
  const userStackTrace = [
    'Trajectory ID: eac34ddb-64da-4567-b0cb-b49545d0f7a4',
    'Error ID: eac34ddb-64da-4567-b0cb-b49545d0f7a4-10',
    "Error: agent executor error: generating and executing: A response attempt was blocked by content safety filters: This request was blocked by Gemini's filters. They can occasionally trigger by mistake on safe coding, security, or biology-related queries. Please try rephrasing your prompt. You can [send feedback](https://aistudio.google.com/docs/troubleshooting#file-bug) or read more about [our policies here](https://policies.google.com/terms/generative-ai/use-policy).",
    'Wraps: (4) A response attempt was blocked by content safety filters',
  ].join('\n');

  const hit1 = card.matchError({ userErrorMessage: '', shortError: '', fullError: userStackTrace });
  assert(hit1 && hit1.matched, 'exact user trace must match');
  assert.strictEqual(hit1.url, 'https://policies.google.com/terms/generative-ai/use-policy');

  const hit2 = card.matchError("This request was blocked by Gemini's filters. See https://policies.google.com/terms/generative-ai.");
  assert(hit2 && hit2.matched, 'short Gemini filter message must match');
  assert.strictEqual(hit2.url, 'https://policies.google.com/terms/generative-ai');

  const hit3 = card.matchError({ details: 'finishReason: PROHIBITED_CONTENT' });
  assert(hit3 && hit3.matched, 'finishReason PROHIBITED_CONTENT must match');
  assert.strictEqual(hit3.url, card.DEFAULT_POLICY_URL);

  const hit4 = card.matchError({ message: 'Candidate blocked due to HARM_CATEGORY_DANGEROUS_CONTENT safety filter' });
  assert(hit4 && hit4.matched, 'HARM_CATEGORY + safety context must match');

  const hit5 = card.matchError('blocked by safety filters (see https://evil.example.com/phish)');
  assert(hit5 && hit5.matched, 'blocked by safety filters must match');
  assert.strictEqual(hit5.url, card.DEFAULT_POLICY_URL, 'non-Google URLs must never be used');

  // Negative cases: must NOT match ordinary errors
  const negatives = [
    null,
    undefined,
    '',
    { userErrorMessage: 'Upstream OpenAI error (400): bad_response_status_code' },
    { fullError: 'HTTP 429 Too Many Requests: quota exhausted for model' },
    { fullError: 'HTTP 522 Internal Server Error: connection timed out' },
    { message: 'TypeError: Cannot read properties of undefined (reading BLOCKLIST)' },
    { shortError: 'Upstream OpenAI error (502): Raw upstream response: <html>502 Bad Gateway</html>' },
  ];
  for (const neg of negatives) {
    assert.strictEqual(card.matchError(neg), null, `ordinary error must not match: ${JSON.stringify(neg)}`);
  }
}

// 2. All-language coverage against every locale in web/main.js V5e + variants
{
  const { card } = loadCardModule();
  const mainSrc = fs.readFileSync(MAIN_PATH, 'utf8');
  const m = mainSrc.match(/var V5e="([^"]+)"\.split\(" "\)/);
  assert(m, 'V5e locale list must exist in web/main.js');
  const v5eLocales = m[1].split(' ').concat(['ar']);
  for (const loc of v5eLocales) {
    const c = card.getCopy(loc);
    assert(c && c.removed && c.title && c.body && c.more, `missing copy for locale ${loc}`);
  }

  // Verify approved Variant C copy verbatim
  const zhCN = card.getCopy('zh-CN');
  assert.strictEqual(zhCN.removed, '内容已移除');
  assert.strictEqual(zhCN.title, '无法显示此内容');
  assert.strictEqual(zhCN.body, '出于安全考量，我们会格外谨慎地处理此类敏感请求。');
  assert.strictEqual(zhCN.more, '了解更多');
  assert(!zhCN.rtl);

  const zhTW = card.getCopy('zh-TW');
  assert.strictEqual(zhTW.removed, '內容已移除');
  assert.strictEqual(zhTW.title, '無法顯示此內容');
  assert.strictEqual(zhTW.body, '出於安全考量，我們會格外謹慎地處理此類敏感請求。');
  assert.strictEqual(zhTW.more, '瞭解更多');

  assert.strictEqual(card.getCopy('zh-HK').title, zhTW.title);
  assert.strictEqual(card.getCopy('zh-Hant').title, zhTW.title);
  assert.strictEqual(card.getCopy('zh-SG').title, zhCN.title);
  assert.strictEqual(card.getCopy('zh').title, zhCN.title);

  const en = card.getCopy('en');
  assert.strictEqual(en.removed, 'Content removed');
  assert.strictEqual(en.title, 'Unable to display this content');
  assert.strictEqual(en.body, 'For safety reasons, we take extra care when handling sensitive requests like this.');
  assert.strictEqual(en.more, 'Learn more');

  assert.strictEqual(card.getCopy('ar').rtl, true);
  assert.strictEqual(card.getCopy('he').rtl, true);
  assert.strictEqual(card.getCopy('iw').rtl, true);
  assert.strictEqual(card.getCopy('tl').more, card.getCopy('fil').more);
  assert.strictEqual(card.getCopy('pt').more, card.getCopy('pt-BR').more);
  assert.strictEqual(card.getCopy('es-MX').body, card.getCopy('es-419').body);
  assert.strictEqual(card.getCopy('zz-ZZ').title, en.title);

  // Runtime window locale precedence
  const { card: runtimeCard } = loadCardModule({
    windowObj: { __agUiI18n: { getResolvedLang: () => 'ja' }, __AG_RESOLVED_LANG__: 'en' },
  });
  assert.strictEqual(runtimeCard.getCopy().title, 'このコンテンツを表示できません');
}

// 3. Card rendering: dark/light palette, RTL dir, and Learn more URL handling
{
  const opened = [];
  const { card: darkCard } = loadCardModule({ storeTheme: 'dark', windowObj: { __AG_RESOLVED_LANG__: 'zh-CN' } });
  const darkTree = darkCard.Card({
    url: 'https://policies.google.com/terms/generative-ai/use-policy',
    onOpenUrl: u => opened.push(u),
  });
  assert.strictEqual(darkTree.props['data-testid'], 'agy-content-safety-card');
  assert.strictEqual(darkTree.props.dir, 'ltr');
  const darkText = collectText(darkTree);
  assert(darkText.includes('内容已移除'));
  assert(darkText.includes('无法显示此内容'));
  assert(darkText.includes('出于安全考量，我们会格外谨慎地处理此类敏感请求。'));
  assert(darkText.includes('了解更多'));

  const links = findNodes(darkTree, n => n.props && n.props['data-testid'] === 'agy-content-safety-learn-more');
  assert.strictEqual(links.length, 1);
  assert.strictEqual(links[0].props.href, 'https://policies.google.com/terms/generative-ai/use-policy');
  let prevented = false;
  links[0].props.onClick({ preventDefault: () => { prevented = true; }, stopPropagation: () => {} });
  assert(prevented, 'onOpenUrl click should preventDefault');
  assert.deepStrictEqual(opened, ['https://policies.google.com/terms/generative-ai/use-policy']);

  // Light theme + Android.openUrl fallback + javascript: URL rejection
  const androidOpened = [];
  const { card: lightCard } = loadCardModule({
    storeTheme: 'light',
    windowObj: {
      __AG_RESOLVED_LANG__: 'ar',
      Android: { openUrl: u => androidOpened.push(u) },
    },
  });
  const lightTree = lightCard.Card({ url: 'javascript:alert(1)' });
  assert.strictEqual(lightTree.props.dir, 'rtl');
  const cardBox = findNodes(lightTree, n => n.props?.style?.backgroundColor === '#fef2f2');
  assert.strictEqual(cardBox.length, 1, 'light theme must use #fef2f2 background');
  const lightLinks = findNodes(lightTree, n => n.props && n.props['data-testid'] === 'agy-content-safety-learn-more');
  assert.strictEqual(lightLinks[0].props.href, lightCard.DEFAULT_POLICY_URL, 'javascript: URL must fall back to Google policy');
  lightLinks[0].props.onClick({ preventDefault: () => {}, stopPropagation: () => {} });
  assert.deepStrictEqual(androidOpened, [lightCard.DEFAULT_POLICY_URL]);
}

// 4. Optional built main.js integration verification
if (BUILT_MAIN_PATH) {
  const built = fs.readFileSync(BUILT_MAIN_PATH, 'utf8');
  assert.strictEqual(built.split('const agySafetyCard = ').length - 1, 1, 'agySafetyCard injected once');
  assert(built.includes('agySafetyCard.matchError([f?.error,g])'), 'Qvd hook present');
  assert(built.includes('!c?agySafetyCard.matchError(b):null'), 'Wpd hook present');
  assert(built.includes('if(agySafetyCard.matchError([g,a?.customMessage]))return;'), 'DYd suppresses persistent bottom banner');
  assert(!built.includes('m.agySafetyCard'), 'S$d must not render duplicate persistent bottom safety card');
}

console.log('content-safety-card-test.cjs: ALL PASS');
