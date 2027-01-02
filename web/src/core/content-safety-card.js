// Loaded into the official React bundle by patch_main.py (content safety card).
const agySafetyCard = (() => {
  const DEFAULT_POLICY_URL = 'https://policies.google.com/terms/generative-ai/use-policy';

  const STRONG_PATTERNS = [
    /blocked by content safety filters/i,
    /blocked by gemini'?s filters/i,
    /blocked by safety filters/i,
    /blocked by content filters/i,
    /policies\.google\.com\/terms\/generative-ai\/use-policy/i,
  ];
  const SECONDARY_TOKEN_RE = /\b(?:PROHIBITED_CONTENT|SAFETY_FILTER|HARM_CATEGORY_[A-Z_]+)\b/;
  const SECONDARY_CONTEXT_RE = /\b(?:block(?:ed)?|filter(?:s|ed)?|safety|finish_?reason|policy|violation|cannot|unable)\b/i;
  const REASON_BLOCK_RE = /\b(?:finish_?reason|block_?reason)\b[^a-z0-9]{0,8}(?:SAFETY|PROHIBITED_CONTENT|BLOCKLIST|RECITATION|SPII|IMAGE_SAFETY|IMAGE_PROHIBITED_CONTENT)\b/i;
  const GOOGLE_POLICY_URL_RE = /https:\/\/policies\.google\.com\/[^\s)"'\]<>]+/i;

  const COPY = {
    'en': {
      removed: 'Content removed',
      title: 'Unable to display this content',
      body: 'For safety reasons, we take extra care when handling sensitive requests like this.',
      more: 'Learn more',
    },
    'zh-CN': {
      removed: '内容已移除',
      title: '无法显示此内容',
      body: '出于安全考量，我们会格外谨慎地处理此类敏感请求。',
      more: '了解更多',
    },
    'zh-TW': {
      removed: '內容已移除',
      title: '無法顯示此內容',
      body: '出於安全考量，我們會格外謹慎地處理此類敏感請求。',
      more: '瞭解更多',
    },
    'ar': {
      removed: 'تمت إزالة المحتوى',
      title: 'تعذر عرض هذا المحتوى',
      body: 'لأسباب تتعلق بالسلامة، نتعامل بعناية فائقة مع مثل هذه الطلبات الحساسة.',
      more: 'مزيد من المعلومات',
      rtl: true,
    },
    'he': {
      removed: 'התוכן הוסר',
      title: 'לא ניתן להציג תוכן זה',
      body: 'מטעמי בטיחות, אנו נוקטים זהירות יתרה בטיפול בבקשות רגישות מסוג זה.',
      more: 'מידע נוסף',
      rtl: true,
    },
    'fr': {
      removed: 'Contenu supprimé',
      title: "Impossible d'afficher ce contenu",
      body: 'Pour des raisons de sécurité, nous traitons ce type de demandes sensibles avec une prudence particulière.',
      more: 'En savoir plus',
    },
    'de': {
      removed: 'Inhalt entfernt',
      title: 'Dieser Inhalt kann nicht angezeigt werden',
      body: 'Aus Sicherheitsgründen behandeln wir solche sensiblen Anfragen besonders sorgfältig.',
      more: 'Weitere Informationen',
    },
    'it': {
      removed: 'Contenuto rimosso',
      title: 'Impossibile visualizzare questo contenuto',
      body: 'Per motivi di sicurezza, gestiamo richieste sensibili come questa con particolare cautela.',
      more: 'Scopri di più',
    },
    'vi': {
      removed: 'Nội dung đã bị xóa',
      title: 'Không thể hiển thị nội dung này',
      body: 'Vì lý do an toàn, chúng tôi xử lý các yêu cầu nhạy cảm như thế này một cách đặc biệt thận trọng.',
      more: 'Tìm hiểu thêm',
    },
    'ko': {
      removed: '콘텐츠가 삭제됨',
      title: '이 콘텐츠를 표시할 수 없습니다',
      body: '안전상의 이유로 이러한 민감한 요청은 각별히 신중하게 처리하고 있습니다.',
      more: '자세히 알아보기',
    },
    'ja': {
      removed: 'コンテンツは削除されました',
      title: 'このコンテンツを表示できません',
      body: '安全上の理由から、このような機微なリクエストは特に慎重に取り扱っています。',
      more: '詳細を見る',
    },
    'pt-BR': {
      removed: 'Conteúdo removido',
      title: 'Não é possível exibir este conteúdo',
      body: 'Por motivos de segurança, tratamos solicitações sensíveis como esta com cuidado redobrado.',
      more: 'Saiba mais',
    },
    'es': {
      removed: 'Contenido eliminado',
      title: 'No se puede mostrar este contenido',
      body: 'Por motivos de seguridad, tratamos este tipo de solicitudes sensibles con especial cuidado.',
      more: 'Más información',
    },
    'es-419': {
      removed: 'Contenido eliminado',
      title: 'No se puede mostrar este contenido',
      body: 'Por motivos de seguridad, manejamos este tipo de solicitudes sensibles con especial cuidado.',
      more: 'Más información',
    },
    'ru': {
      removed: 'Контент удалён',
      title: 'Не удаётся отобразить этот контент',
      body: 'Из соображений безопасности мы с особой осторожностью обрабатываем подобные чувствительные запросы.',
      more: 'Подробнее',
    },
    'id': {
      removed: 'Konten dihapus',
      title: 'Tidak dapat menampilkan konten ini',
      body: 'Demi alasan keamanan, kami menangani permintaan sensitif seperti ini dengan sangat hati-hati.',
      more: 'Pelajari lebih lanjut',
    },
    'th': {
      removed: 'เนื้อหาถูกลบแล้ว',
      title: 'ไม่สามารถแสดงเนื้อหานี้ได้',
      body: 'ด้วยเหตุผลด้านความปลอดภัย เราจึงจัดการคำขอที่ละเอียดอ่อนลักษณะนี้ด้วยความระมัดระวังเป็นพิเศษ',
      more: 'ดูเพิ่มเติม',
    },
    'tr': {
      removed: 'İçerik kaldırıldı',
      title: 'Bu içerik görüntülenemiyor',
      body: 'Güvenlik nedenleriyle bu tür hassas isteklere özel bir özen gösteriyoruz.',
      more: 'Daha fazla bilgi',
    },
    'hi': {
      removed: 'सामग्री हटा दी गई',
      title: 'यह सामग्री प्रदर्शित नहीं की जा सकती',
      body: 'सुरक्षा कारणों से, हम इस तरह के संवेदनशील अनुरोधों को विशेष सावधानी के साथ संभालते हैं।',
      more: 'और जानें',
    },
    'bn': {
      removed: 'বিষয়বস্তু সরানো হয়েছে',
      title: 'এই বিষয়বস্তু প্রদর্শন করা যাচ্ছে না',
      body: 'নিরাপত্তার কারণে, আমরা এই ধরনের সংবেদনশীল অনুরোধগুলি বিশেষ সতর্কতার সাথে পরিচালনা করি।',
      more: 'আরও জানুন',
    },
    'pl': {
      removed: 'Treść usunięta',
      title: 'Nie można wyświetlić tej treści',
      body: 'Ze względów bezpieczeństwa podchodzimy do takich wrażliwych zapytań ze szczególną ostrożnością.',
      more: 'Dowiedz się więcej',
    },
    'nl': {
      removed: 'Inhoud verwijderd',
      title: 'Deze inhoud kan niet worden weergegeven',
      body: 'Om veiligheidsredenen gaan we extra zorgvuldig om met dit soort gevoelige verzoeken.',
      more: 'Meer informatie',
    },
    'fil': {
      removed: 'Inalis ang nilalaman',
      title: 'Hindi maipakita ang nilalamang ito',
      body: 'Para sa mga kadahilanang pangkaligtasan, lubos naming iniingatan ang pagproseso ng mga ganitong sensitibong kahilingan.',
      more: 'Matuto pa',
    },
    'uk': {
      removed: 'Вміст видалено',
      title: 'Не вдається відобразити цей вміст',
      body: 'З міркувань безпеки ми особливо обережно обробляємо подібні чутливі запити.',
      more: 'Докладніше',
    },
    'ms': {
      removed: 'Kandungan dialih keluar',
      title: 'Tidak dapat memaparkan kandungan ini',
      body: 'Atas sebab keselamatan, kami mengendalikan permintaan sensitif seperti ini dengan lebih berhati-hati.',
      more: 'Ketahui lebih lanjut',
    },
    'ro': {
      removed: 'Conținut eliminat',
      title: 'Acest conținut nu poate fi afișat',
      body: 'Din motive de siguranță, tratăm solicitările sensibile de acest tip cu o atenție deosebită.',
      more: 'Află mai multe',
    },
    'sv': {
      removed: 'Innehåll borttaget',
      title: 'Det går inte att visa det här innehållet',
      body: 'Av säkerhetsskäl hanterar vi den här typen av känsliga förfrågningar med särskild försiktighet.',
      more: 'Läs mer',
    },
    'si': {
      removed: 'අන්තර්ගතය ඉවත් කරන ලදී',
      title: 'මෙම අන්තර්ගතය පෙන්විය නොහැක',
      body: 'ආරක්ෂක හේතූන් මත, මෙවැනි සංවේදී ඉල්ලීම් අපි විශේෂ සැලකිල්ලකින් හසුරුවන්නෙමු.',
      more: 'තව දැනගන්න',
    },
    'cs': {
      removed: 'Obsah byl odstraněn',
      title: 'Tento obsah nelze zobrazit',
      body: 'Z bezpečnostních důvodů přistupujeme k takovým citlivým požadavkům se zvláštní opatrností.',
      more: 'Další informace',
    },
    'fi': {
      removed: 'Sisältö poistettu',
      title: 'Tätä sisältöä ei voida näyttää',
      body: 'Turvallisuussyistä käsittelemme tällaisia arkaluonteisia pyyntöjä erityisen huolellisesti.',
      more: 'Lue lisää',
    },
    'uz': {
      removed: 'Kontent olib tashlandi',
      title: 'Bu kontentni ko‘rsatib bo‘lmaydi',
      body: 'Xavfsizlik sababli bunday nozik so‘rovlarga alohida ehtiyotkorlik bilan yondashamiz.',
      more: 'Batafsil',
    },
    'kk': {
      removed: 'Мазмұн жойылды',
      title: 'Бұл мазмұнды көрсету мүмкін емес',
      body: 'Қауіпсіздік мақсатында осындай сезімтал сұрауларды ерекше мұқияттылықпен өңдейміз.',
      more: 'Толығырақ',
    },
  };

  function collectErrorText(input, out, depth) {
    if (!input || depth > 4 || out.len > 16384) return;
    if (typeof input === 'string') {
      const trimmed = input.trim();
      if (trimmed) {
        out.parts.push(trimmed);
        out.len += trimmed.length;
      }
      return;
    }
    if (Array.isArray(input)) {
      for (const item of input) collectErrorText(item, out, depth + 1);
      return;
    }
    if (typeof input === 'object') {
      const keys = ['userErrorMessage', 'shortError', 'fullError', 'details', 'message', 'error', 'rpcErrorDetails'];
      for (const key of keys) {
        if (input[key] !== undefined && input[key] !== null) {
          collectErrorText(input[key], out, depth + 1);
        }
      }
    }
  }

  function extractPolicyUrl(text) {
    if (typeof text !== 'string' || !text) return DEFAULT_POLICY_URL;
    const match = GOOGLE_POLICY_URL_RE.exec(text);
    if (!match) return DEFAULT_POLICY_URL;
    const cleaned = match[0].replace(/[.,;:!?)]+$/, '');
    return /^https:\/\/policies\.google\.com\//i.test(cleaned) ? cleaned : DEFAULT_POLICY_URL;
  }

  function matchError(input) {
    const out = { parts: [], len: 0 };
    collectErrorText(input, out, 0);
    if (!out.parts.length) return null;
    const combined = out.parts.join('\n');
    let matched = false;
    for (const re of STRONG_PATTERNS) {
      if (re.test(combined)) {
        matched = true;
        break;
      }
    }
    if (!matched && REASON_BLOCK_RE.test(combined)) {
      matched = true;
    }
    if (!matched && SECONDARY_TOKEN_RE.test(combined) && SECONDARY_CONTEXT_RE.test(combined)) {
      matched = true;
    }
    if (!matched) return null;
    return { matched: true, url: extractPolicyUrl(combined) };
  }

  function resolveLangTag(explicitLang) {
    let raw = explicitLang;
    if (!raw && typeof window !== 'undefined') {
      try {
        raw = (typeof window.__agUiI18n?.getResolvedLang === 'function' ? window.__agUiI18n.getResolvedLang() : '') ||
          window.__AG_RESOLVED_LANG__ ||
          (window.__AG_LANG__ && window.__AG_LANG__ !== 'auto' ? window.__AG_LANG__ : '');
      } catch (_e) {}
    }
    if (!raw && typeof document !== 'undefined') raw = document.documentElement?.lang || '';
    if (!raw && typeof navigator !== 'undefined') raw = navigator.language || '';
    return String(raw || 'en').trim().replace(/_/g, '-');
  }

  function getCopy(explicitLang) {
    const tag = resolveLangTag(explicitLang);
    if (!tag) return COPY['en'];
    const lower = tag.toLowerCase();
    if (lower === 'en-xa') return COPY['en'];
    if (lower.startsWith('zh')) {
      if (/-(?:tw|hk|mo|hant)\b/.test(lower)) return COPY['zh-TW'];
      return COPY['zh-CN'];
    }
    if (lower.startsWith('pt')) return COPY['pt-BR'];
    if (lower === 'es-419' || /^es-(?:mx|ar|co|cl|pe|ve|ec|gt|cu|bo|do|hn|py|sv|ni|cr|pa|uy|pr)\b/.test(lower)) {
      return COPY['es-419'];
    }
    if (lower === 'tl' || lower.startsWith('tl-')) return COPY['fil'];
    if (lower === 'iw' || lower.startsWith('iw-')) return COPY['he'];

    for (const key of Object.keys(COPY)) {
      if (key.toLowerCase() === lower) return COPY[key];
    }
    const base = lower.split('-')[0];
    if (COPY[base]) return COPY[base];
    return COPY['en'];
  }

  function openExternalPolicy(url, onOpenUrl, ev) {
    const safeUrl = /^https:\/\/policies\.google\.com\//i.test(String(url || '')) ? String(url) : DEFAULT_POLICY_URL;
    if (typeof onOpenUrl === 'function') {
      ev?.preventDefault?.();
      ev?.stopPropagation?.();
      try {
        Promise.resolve(onOpenUrl(safeUrl)).catch(() => {});
      } catch (_e) {}
      return;
    }
    if (typeof window !== 'undefined' && window.Android && typeof window.Android.openUrl === 'function') {
      ev?.preventDefault?.();
      ev?.stopPropagation?.();
      try {
        window.Android.openUrl(safeUrl);
      } catch (_e) {}
    }
  }

  function readDarkTheme() {
    if (typeof Ll === 'function' && typeof RB !== 'undefined') {
      const storeTheme = Ll(RB);
      if (storeTheme === 'light') return false;
      if (storeTheme === 'dark') return true;
    }
    if (typeof document !== 'undefined') {
      if (document.body?.classList?.contains('theme-light')) return false;
      if (document.documentElement?.classList?.contains('light')) return false;
    }
    return true;
  }

  function Card({ url, onOpenUrl, className, lang }) {
    const dark = readDarkTheme();
    const copy = getCopy(lang);
    const safeUrl = /^https:\/\/policies\.google\.com\//i.test(String(url || '')) ? String(url) : DEFAULT_POLICY_URL;
    const palette = dark
      ? {
          removed: '#6e6e73',
          bg: '#1d0c0c',
          border: '#5e2424',
          icon: '#f06868',
          title: '#f06868',
          body: '#e06b6b',
          btnBg: '#e5e5e7',
          btnText: '#111113',
        }
      : {
          removed: '#71717a',
          bg: '#fef2f2',
          border: '#fecaca',
          icon: '#dc2626',
          title: '#b91c1c',
          body: '#b91c1c',
          btnBg: '#18181b',
          btnText: '#fafafa',
        };

    return I.createElement(
      'div',
      {
        'data-testid': 'agy-content-safety-card',
        dir: copy.rtl ? 'rtl' : 'ltr',
        className: className ? `w-full py-1 ${className}` : 'w-full py-1',
      },
      I.createElement(
        'div',
        {
          className: 'italic text-[15px] mb-2.5 tracking-wide select-none',
          style: { color: palette.removed },
        },
        copy.removed,
      ),
      I.createElement(
        'div',
        {
          className: 'rounded-2xl px-4 py-4',
          style: {
            backgroundColor: palette.bg,
            border: `1px solid ${palette.border}`,
          },
        },
        I.createElement(
          'div',
          { className: 'flex items-start gap-3' },
          I.createElement(
            'svg',
            {
              className: 'shrink-0 mt-0.5',
              width: 21,
              height: 21,
              viewBox: '0 0 24 24',
              fill: 'none',
              stroke: palette.icon,
              strokeWidth: '1.9',
              strokeLinecap: 'round',
              strokeLinejoin: 'round',
              'aria-hidden': 'true',
            },
            I.createElement('circle', { cx: '12', cy: '12', r: '9.5' }),
            I.createElement('line', { x1: '12', y1: '11', x2: '12', y2: '16' }),
            I.createElement('circle', { cx: '12', cy: '7.8', r: '0.8', fill: palette.icon, stroke: 'none' }),
          ),
          I.createElement(
            'div',
            { className: 'min-w-0 flex-1 space-y-1.5' },
            I.createElement(
              'div',
              {
                className: 'text-[15px] font-medium leading-snug select-text',
                style: { color: palette.title },
              },
              copy.title,
            ),
            I.createElement(
              'div',
              {
                className: 'text-[14px] leading-relaxed select-text',
                style: { color: palette.body },
              },
              copy.body,
            ),
          ),
        ),
        I.createElement(
          'div',
          { className: 'mt-4' },
          I.createElement(
            'a',
            {
              'data-testid': 'agy-content-safety-learn-more',
              href: safeUrl,
              target: '_blank',
              rel: 'noopener noreferrer',
              onClick: ev => openExternalPolicy(safeUrl, onOpenUrl, ev),
              className: 'inline-flex items-center justify-center rounded-full px-5 py-2 text-[14px] font-medium no-underline transition-opacity hover:opacity-85 cursor-pointer',
              style: {
                backgroundColor: palette.btnBg,
                color: palette.btnText,
              },
            },
            copy.more,
          ),
        ),
      ),
    );
  }

  const api = {
    DEFAULT_POLICY_URL,
    COPY,
    matchError,
    extractPolicyUrl,
    getCopy,
    Card,
  };
  if (typeof window !== 'undefined') window.__agSafetyCard = api;
  return api;
})();
