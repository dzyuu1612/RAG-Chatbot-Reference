// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const widgetSource = readFileSync(resolve('public/widget.js'), 'utf8');
const indexHtml = readFileSync(resolve('index.html'), 'utf8');
const themeInitSource = readFileSync(resolve('public/theme-init.js'), 'utf8');
const nginxConf = readFileSync(resolve('nginx.conf'), 'utf8');

function mountWidget(attrs: Record<string, string> = {}) {
  const script = document.createElement('script');
  script.dataset.botKey = attrs.botKey ?? 'ux-widget';
  script.dataset.apiBase = attrs.apiBase ?? 'https://example.test';
  if (attrs.lang !== undefined) script.dataset.lang = attrs.lang;
  if (attrs.title !== undefined) script.dataset.title = attrs.title;
  if (attrs.position !== undefined) script.dataset.position = attrs.position;
  vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);
  new Function(widgetSource)();
  const mount = document.querySelector<HTMLElement>(`[data-blueai-widget="${script.dataset.botKey}"]`)!;
  const shadow = mount.shadowRoot!;
  return { script, mount, shadow };
}

beforeEach(() => {
  window.sessionStorage.clear();
  document.documentElement.lang = '';
});

afterEach(() => {
  document.querySelectorAll('[data-blueai-widget]').forEach((el) => el.remove());
  window.sessionStorage.clear();
  document.documentElement.lang = '';
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('standalone widget UX, 18-lang chrome, persistence, copy & CSP', () => {
  it('contains zero innerHTML in widget.js and uses textarea, 100dvh, safe-area-inset-bottom, and data-position="left"', () => {
    expect(widgetSource).not.toContain('innerHTML');

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
      sessionId: 'sess-left',
      accessToken: 'tok-left',
    }), { status: 201 })));

    const { mount, shadow } = mountWidget({ botKey: 'left-bot', position: 'left', lang: 'en' });
    expect(mount.dataset.position).toBe('left');
    expect(shadow.querySelector('input')).toBeNull();
    const textarea = shadow.querySelector('textarea')!;
    expect(textarea).not.toBeNull();
    expect(textarea.getAttribute('rows')).toBe('1');

    const launcher = shadow.querySelector<HTMLButtonElement>('.launcher')!;
    const panel = shadow.querySelector<HTMLElement>('.panel')!;
    expect(launcher.classList.contains('pos-left')).toBe(true);
    expect(panel.classList.contains('pos-left')).toBe(true);

    const css = shadow.querySelector('style')!.textContent!;
    expect(css).toContain('left: 22px; right: auto;');
    expect(css).toContain('calc(100dvh - 118px)');
    expect(css).toContain('env(safe-area-inset-bottom');
  });

  it('appends optimistic user bubble, clears composer, shows 3-dot .typing bubble, and removes it on reply or error', async () => {
    let resolveMessage!: (res: Response) => void;
    const deferredMessage = new Promise<Response>((resolve) => {
      resolveMessage = resolve;
    });

    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        return new Response(JSON.stringify({
          sessionId: 'sess-opt',
          accessToken: 'tok-opt',
          welcome: { message: 'Hello traveler!' },
        }), { status: 201, headers: { 'Content-Language': 'en' } });
      }
      return deferredMessage;
    });
    vi.stubGlobal('fetch', fetchMock);

    const { shadow } = mountWidget({ botKey: 'opt-bot', lang: 'en' });
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Ready'));

    const input = shadow.querySelector('textarea')!;
    input.value = 'Best 7-day eSIM?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();

    // Wait for submit handler microtask past !initialized check.
    await vi.waitFor(() => expect(shadow.querySelectorAll('.row.user .bubble')).toHaveLength(1));
    expect(shadow.querySelector('.row.user .bubble')!.textContent).toBe('Best 7-day eSIM?');
    expect(input.value).toBe('');
    expect(shadow.querySelector('.bubble.typing')).not.toBeNull();
    expect(shadow.querySelectorAll('.bubble.typing .typing-dot')).toHaveLength(3);
    expect(shadow.querySelectorAll('.starter-chip')).toHaveLength(0);
    expect(shadow.querySelector('.status')!.textContent).toBe('Replying…');

    resolveMessage(new Response(JSON.stringify({
      requestId: 'req-1',
      result: { message: 'Try BLU-ESIM-VN-7D-1234ABCD' },
    }), { status: 200, headers: { 'Content-Language': 'en' } }));

    await vi.waitFor(() => expect(shadow.querySelectorAll('.row.assistant:not(.typing-row)')).toHaveLength(2));
    expect(shadow.querySelector('.bubble.typing')).toBeNull();
    expect(shadow.querySelector('.status')!.textContent).toBe('Ready');

    // Now test error rollback: typing bubble removed, optimistic bubble rolled back, draft restored.
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 500, headers: { 'Content-Language': 'en' } }));
    input.value = 'Will rollback';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.notice')!.classList.contains('visible')).toBe(true));
    expect(shadow.querySelector('.bubble.typing')).toBeNull();
    expect(shadow.querySelectorAll('.row.user')).toHaveLength(1);
    expect(input.value).toBe('Will rollback');
  });

  it('normalizes locale variants, passes ?lang=, syncs mid-chat Content-Language, and respects explicit data-title', async () => {
    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        return new Response(JSON.stringify({
          sessionId: 'sess-lang',
          accessToken: 'tok-lang',
          welcome: { message: '歡迎！' },
        }), { status: 201, headers: { 'Content-Language': 'zh-TW' } });
      }
      return new Response(JSON.stringify({
        requestId: 'req-ja',
        result: { message: 'はい、ございます。' },
      }), { status: 200, headers: { 'Content-Language': 'ja-JP' } });
    });
    vi.stubGlobal('fetch', fetchMock);

    // zh-HK -> zh-TW
    const { shadow } = mountWidget({ botKey: 'lang-bot', lang: 'zh-HK' });
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('準備就緒'));
    expect(fetchMock.mock.calls[0][0]).toContain('/sessions?lang=zh-TW');
    expect(shadow.querySelector('.name')!.textContent).toBe('BlueAI 助理');
    expect(shadow.querySelectorAll('.starter-chip')).toHaveLength(3);

    // Mid-chat Content-Language switch to ja-JP updates chrome dynamically
    const input = shadow.querySelector('textarea')!;
    input.value = '日本7日間のeSIMは？';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('対応可能'));
    expect(shadow.querySelector('.name')!.textContent).toBe('BlueAI アシスタント');
    expect(shadow.querySelector('textarea')!.placeholder).toBe('質問を入力…');
    expect(shadow.querySelector('.new-chat')!.textContent).toBe('新しいチャット');

    // Explicit data-title must NOT be overwritten when Content-Language changes
    const { shadow: titledShadow } = mountWidget({
      botKey: 'titled-bot',
      lang: 'es-419',
      title: 'Custom Concierge',
    });
    titledShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes('lang=es-ES'))).toBe(true));
    expect(titledShadow.querySelector('.name')!.textContent).toBe('Custom Concierge');

    // pt-BR -> pt-PT, ar-EG -> ar-SA
    const { shadow: ptShadow } = mountWidget({ botKey: 'pt-bot', lang: 'pt-BR' });
    ptShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes('lang=pt-PT'))).toBe(true));

    const { shadow: arShadow } = mountWidget({ botKey: 'ar-bot', lang: 'ar-EG' });
    arShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).includes('lang=ar-SA'))).toBe(true));

    // Falls back to document.documentElement.lang then navigator.language
    document.documentElement.lang = 'fr-CA';
    const { shadow: docLangShadow } = mountWidget({ botKey: 'doc-lang-bot' });
    expect(docLangShadow.querySelector('.name')!.textContent).toBe('Assistant BlueAI');
  });

  it.each([
    ['vi', 'Trợ lý BlueAI', 'Sẵn sàng hỗ trợ'],
    ['en', 'BlueAI Assistant', 'Ready'],
    ['fr-FR', 'Assistant BlueAI', 'Prêt'],
    ['ja-JP', 'BlueAI アシスタント', '対応可能'],
    ['ko-KR', 'BlueAI 어시스턴트', '준비됨'],
    ['ru-RU', 'Ассистент BlueAI', 'Готов к ответу'],
    ['zh-TW', 'BlueAI 助理', '準備就緒'],
    ['zh-CN', 'BlueAI 助手', '已就绪'],
    ['es-ES', 'Asistente BlueAI', 'Listo'],
    ['pt-PT', 'Assistente BlueAI', 'Pronto'],
    ['de-DE', 'BlueAI Assistent', 'Bereit'],
    ['it-IT', 'Assistente BlueAI', 'Pronto'],
    ['th-TH', 'ผู้ช่วย BlueAI', 'พร้อมให้บริการ'],
    ['hi-IN', 'BlueAI सहायक', 'तैयार'],
    ['lo-LA', 'ຜູ້ຊ່ວຍ BlueAI', 'ພ້ອມໃຫ້ບໍລິການ'],
    ['km-KH', 'ជំនួយការ BlueAI', 'រួចរាល់'],
    ['ar-SA', 'مساعد BlueAI', 'جاهز'],
  ] as const)('localizes UI chrome and 3 starter chips for %s', async (locale, expectedTitle, expectedReady) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({
      sessionId: `s-${locale}`,
      accessToken: 'tok',
      welcome: { message: 'Welcome' },
    }), { status: 201, headers: { 'Content-Language': locale } })));

    const { shadow } = mountWidget({ botKey: `chrome-${locale}`, lang: locale });
    expect(shadow.querySelector('.name')!.textContent).toBe(expectedTitle);
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe(expectedReady));
    expect(shadow.querySelectorAll('.starter-chip')).toHaveLength(3);
  });

  it.each([
    ['en', 'Too many requests', 'not published yet', 'Message limit reached', 'Unable to send message', 'Chat session expired'],
    ['ja-JP', 'リクエストが多すぎます', 'まだ公開されていない', '送信制限に達しました', 'メッセージを送信できませんでした', 'チャットセッションの有効期限'],
    ['ko-KR', '요청이 너무 많습니다', '아직 게시되지 않았거나', '전송 한도에 도달했습니다', '메시지를 전송할 수 없습니다', '채팅 세션이 만료되었습니다'],
    ['zh-CN', '请求次数过多', '尚未发布', '发送频率过高', '无法发送消息', '对话会话已过期'],
  ] as const)('covers all 5 localized error branches for %s', async (locale, open429, open503, msg429, msg502, expired) => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    // 1. openSession 429
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 429, headers: { 'Content-Language': locale, 'Retry-After': '9' } }));
    const w1 = mountWidget({ botKey: `err1-${locale}`, lang: locale });
    w1.shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(w1.shadow.querySelector('.notice')!.textContent).toContain(open429));

    // 2. openSession 503
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503, headers: { 'Content-Language': locale } }));
    const w2 = mountWidget({ botKey: `err2-${locale}`, lang: locale });
    w2.shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(w2.shadow.querySelector('.notice')!.textContent).toContain(open503));

    // 3. message 429, 502, and 410->503
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ sessionId: 's', accessToken: 't' }), { status: 201, headers: { 'Content-Language': locale } }));
    const w3 = mountWidget({ botKey: `err3-${locale}`, lang: locale });
    w3.shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(w3.shadow.querySelectorAll('.starter-chip')).toHaveLength(3));
    const input = w3.shadow.querySelector('textarea')!;

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 429, headers: { 'Content-Language': locale, 'Retry-After': '12' } }));
    input.value = 'test';
    w3.shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(w3.shadow.querySelector('.notice')!.textContent).toContain(msg429));
    await vi.advanceTimersByTimeAsync(12_000);
    expect(w3.shadow.querySelector<HTMLButtonElement>('.send')!.disabled).toBe(false);

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 502, headers: { 'Content-Language': locale } }));
    w3.shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(w3.shadow.querySelector('.notice')!.textContent).toContain(msg502));

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 410, headers: { 'Content-Language': locale } }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503, headers: { 'Content-Language': locale } }));
    w3.shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(w3.shadow.querySelector('.notice')!.textContent).toContain(expired));
  });

  it('renders safe clickable links, 1-click copy pills with BiDi isolation, and posts CSAT feedback', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } });

    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        return new Response(JSON.stringify({
          sessionId: 'sess-links',
          accessToken: 'tok-links',
          welcome: { message: 'Welcome!' },
        }), { status: 201, headers: { 'Content-Language': 'en' } });
      }
      if (url.endsWith('/feedback')) {
        return new Response(JSON.stringify({ ok: true }), { status: 200 });
      }
      return new Response(JSON.stringify({
        requestId: 'req-42',
        result: {
          message: 'Visit https://vietnam.travel/esim/ or email mailto:support@blueai.vn or call tel:+84123456789. SKU: BLU-ESIM-VN-7D-ABCDEF12 and dial *#06# <img onerror=alert(1)>',
        },
      }), { status: 200, headers: { 'Content-Language': 'en' } });
    });
    vi.stubGlobal('fetch', fetchMock);

    const { shadow } = mountWidget({ botKey: 'link-bot', lang: 'en' });
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Ready'));

    // Click first starter chip
    shadow.querySelector<HTMLButtonElement>('.starter-chip')!.click();
    await vi.waitFor(() => expect(shadow.querySelectorAll('.row.assistant')).toHaveLength(2));

    const assistantRows = shadow.querySelectorAll('.row.assistant');
    // Welcome row has no feedback buttons; second assistant row has links, copy pills & feedback
    expect(assistantRows[0].querySelectorAll('.feedback-btn')).toHaveLength(0);

    const replyRow = assistantRows[1];
    const links = Array.from(replyRow.querySelectorAll<HTMLAnchorElement>('.bubble a'));
    expect(links.map((a) => a.href)).toEqual([
      'https://vietnam.travel/esim/',
      'mailto:support@blueai.vn',
      'tel:+84123456789',
    ]);
    expect(links.every((a) => a.target === '_blank' && a.rel === 'noopener noreferrer')).toBe(true);
    expect(replyRow.querySelectorAll('img')).toHaveLength(0);

    const copyPills = Array.from(replyRow.querySelectorAll<HTMLButtonElement>('.copy-pill'));
    expect(copyPills.map((p) => p.dataset.copyValue)).toEqual(['BLU-ESIM-VN-7D-ABCDEF12', '*#06#']);
    expect(copyPills.every((p) => {
      const code = p.querySelector<HTMLElement>('.copy-code')!;
      return code.getAttribute('dir') === 'ltr' && code.style.unicodeBidi === 'isolate';
    })).toBe(true);

    copyPills[0].click();
    expect(writeText).toHaveBeenCalledWith('BLU-ESIM-VN-7D-ABCDEF12');
    expect(copyPills[0].querySelector('.copy-label')!.textContent).toBe('Copied');

    const upBtn = replyRow.querySelector<HTMLButtonElement>('.feedback-btn[data-rating="up"]')!;
    upBtn.click();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u).endsWith('/feedback'))).toBe(true));
    const feedbackCall = fetchMock.mock.calls.find(([u]) => String(u).endsWith('/feedback'))!;
    expect(feedbackCall[0]).toBe('https://example.test/api/v1/runtime/sessions/sess-links/feedback');
    expect((feedbackCall[1] as RequestInit).headers).toMatchObject({ 'X-Widget-Token': 'tok-links' });
    expect(JSON.parse(String((feedbackCall[1] as RequestInit).body))).toEqual({ requestId: 'req-42', rating: 'up' });
    expect(upBtn.classList.contains('active')).toBe(true);
  });

  it('persists session in sessionStorage, restores transcript without reopening session, and resets on New chat', async () => {
    let sessionCount = 0;
    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        sessionCount += 1;
        return new Response(JSON.stringify({
          sessionId: `sess-${sessionCount}`,
          accessToken: `tok-${sessionCount}`,
          welcome: { message: `Welcome #${sessionCount}` },
        }), { status: 201, headers: { 'Content-Language': 'en' } });
      }
      return new Response(JSON.stringify({
        requestId: 'req-persist',
        result: { message: 'Persisted reply' },
      }), { status: 200, headers: { 'Content-Language': 'en' } });
    });
    vi.stubGlobal('fetch', fetchMock);

    const first = mountWidget({ botKey: 'persist-bot', lang: 'en' });
    first.shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(first.shadow.querySelector('.status')!.textContent).toBe('Ready'));

    const input = first.shadow.querySelector('textarea')!;
    input.value = 'Remember me';
    first.shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(first.shadow.textContent).toContain('Persisted reply'));

    const stored = JSON.parse(window.sessionStorage.getItem('blueai_widget_v1_persist-bot')!);
    expect(stored).toMatchObject({
      sessionId: 'sess-1',
      accessToken: 'tok-1',
      activeLang: 'en',
    });
    expect(stored.entries).toHaveLength(3);

    // Simulate reload: remove old DOM mount and mount a new widget instance
    first.mount.remove();
    const restored = mountWidget({ botKey: 'persist-bot' });
    expect(restored.shadow.textContent).toContain('Welcome #1');
    expect(restored.shadow.textContent).toContain('Remember me');
    expect(restored.shadow.textContent).toContain('Persisted reply');
    restored.shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    expect(sessionCount).toBe(1);

    // Click New chat -> clears storage & starts fresh session
    restored.shadow.querySelector<HTMLButtonElement>('.new-chat')!.click();
    await vi.waitFor(() => expect(restored.shadow.textContent).toContain('Welcome #2'));
    expect(restored.shadow.textContent).not.toContain('Persisted reply');
    expect(sessionCount).toBe(2);
    const updatedStore = JSON.parse(window.sessionStorage.getItem('blueai_widget_v1_persist-bot')!);
    expect(updatedStore.sessionId).toBe('sess-2');
  });

  it('extracts inline theme script from index.html into /theme-init.js and caches /widget.js in nginx.conf', () => {
    expect(indexHtml).toContain('<script src="/theme-init.js"></script>');
    expect(indexHtml).not.toMatch(/<script>\s*\(\(\)\s*=>/);
    expect(themeInitSource).toContain("localStorage.getItem('blueai-theme')");
    expect(nginxConf).toMatch(/location\s*=\s*\/widget\.js\s*\{[\s\S]*Cache-Control\s+"public, max-age=300, stale-while-revalidate=3600";/);
  });

  it('hides idle textarea vertical scrollbar until scrollHeight exceeds 112px and resets when cleared or submitted', async () => {
    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        return new Response(JSON.stringify({
          sessionId: 'sess-scroll',
          accessToken: 'tok-scroll',
          welcome: { message: 'Ready' },
        }), { status: 201, headers: { 'Content-Language': 'en' } });
      }
      return new Response(JSON.stringify({
        requestId: 'req-scroll',
        result: { message: 'Received' },
      }), { status: 200, headers: { 'Content-Language': 'en' } });
    });
    vi.stubGlobal('fetch', fetchMock);

    const { shadow } = mountWidget({ botKey: 'scroll-bot', lang: 'en' });
    const css = shadow.querySelector('style')!.textContent!;
    expect(css).toMatch(/\.input\s*\{[^}]*overflow-y:\s*hidden;\s*scrollbar-width:\s*thin;/);
    expect(css).not.toMatch(/\.input\s*\{[^}]*overflow-y:\s*auto;/);

    const textarea = shadow.querySelector<HTMLTextAreaElement>('textarea.input')!;
    expect(textarea.style.overflowY).toBe('hidden');

    let mockScrollHeight = 41;
    Object.defineProperty(textarea, 'scrollHeight', {
      configurable: true,
      get: () => (textarea.value === '' ? 41 : mockScrollHeight),
    });

    // At or below 112px: overflowY remains hidden
    textarea.value = 'Line 1\nLine 2';
    mockScrollHeight = 84;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    expect(textarea.style.height).toBe('84px');
    expect(textarea.style.overflowY).toBe('hidden');

    mockScrollHeight = 112;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    expect(textarea.style.height).toBe('112px');
    expect(textarea.style.overflowY).toBe('hidden');

    // Above 112px: caps height at 112px and switches overflowY to auto
    mockScrollHeight = 160;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    expect(textarea.style.height).toBe('112px');
    expect(textarea.style.overflowY).toBe('auto');

    // When cleared via input: returns to hidden
    textarea.value = '';
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    expect(textarea.style.height).toBe('41px');
    expect(textarea.style.overflowY).toBe('hidden');

    // Open session, type overflowing text, and submit: resets overflowY to hidden
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Ready'));

    textarea.value = 'Long message exceeding max composer height';
    mockScrollHeight = 160;
    textarea.dispatchEvent(new Event('input', { bubbles: true }));
    expect(textarea.style.overflowY).toBe('auto');
    expect(textarea.style.height).toBe('112px');

    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(textarea.value).toBe(''));
    expect(textarea.style.height).toBe('41px');
    expect(textarea.style.overflowY).toBe('hidden');
  });

  it('enforces 429 Retry-After / payload / fallback cooldown countdown, cleans up timer on unmount, and reuses pending requestId', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const fetchMock = vi.fn().mockImplementation(async (url: string) => {
      if (url.includes('/sessions?')) {
        return new Response(JSON.stringify({ sessionId: 'sess-cd', accessToken: 'tok-cd' }), {
          status: 201,
          headers: { 'Content-Language': 'en' },
        });
      }
      return new Response(JSON.stringify({ result: { message: 'OK' } }), {
        status: 200,
        headers: { 'Content-Language': 'en' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const { mount, shadow } = mountWidget({ botKey: 'cooldown-bot', lang: 'en' });
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Ready'));

    const sendBtn = shadow.querySelector<HTMLButtonElement>('.send')!;
    const input = shadow.querySelector<HTMLTextAreaElement>('textarea')!;
    const notice = shadow.querySelector<HTMLElement>('.notice')!;

    // 1. 429 with JSON body retryAfterSeconds (no Retry-After header) disables send and counts down
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ code: 'AI_TOKEN_QUOTA_EXHAUSTED', retryAfterSeconds: 4 }), {
      status: 429,
      headers: { 'Content-Language': 'en' },
    }));
    input.value = 'Check cooldown';
    sendBtn.click();
    await vi.waitFor(() => expect(notice.textContent).toContain('4 seconds'));
    expect(sendBtn.disabled).toBe(true);

    // Clicking or pressing Enter during cooldown must not send
    sendBtn.click();
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    expect(fetchMock.mock.calls.filter(([u]) => String(u).endsWith('/messages'))).toHaveLength(1);
    const firstRequestId = JSON.parse(String(fetchMock.mock.calls[1][1]?.body)).requestId;

    await vi.advanceTimersByTimeAsync(2000);
    expect(sendBtn.disabled).toBe(true);
    expect(notice.textContent).toContain('2 seconds');

    await vi.advanceTimersByTimeAsync(2000);
    expect(sendBtn.disabled).toBe(false);
    expect(notice.classList.contains('visible')).toBe(false);

    // 2. Retrying the exact same draft after 429 -> 502 reuses the same pending requestId
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 502, headers: { 'Content-Language': 'en' } }));
    sendBtn.click();
    await vi.waitFor(() => expect(notice.textContent).toContain('Unable to send message'));
    const secondRequestId = JSON.parse(String(fetchMock.mock.calls[2][1]?.body)).requestId;
    expect(secondRequestId).toBe(firstRequestId);

    // 3. Succeeding on retry reuses requestId, then clears it for the next message
    sendBtn.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('OK'));
    const thirdRequestId = JSON.parse(String(fetchMock.mock.calls[3][1]?.body)).requestId;
    expect(thirdRequestId).toBe(firstRequestId);

    // 4. Missing Retry-After & retryAfterSeconds falls back to 15s and resets requestId when user edits text
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ code: 'RATE_LIMIT_EXCEEDED' }), {
      status: 429,
      headers: { 'Content-Language': 'en' },
    }));
    input.value = 'Fallback 15s';
    sendBtn.click();
    await vi.waitFor(() => expect(notice.textContent).toContain('15 seconds'));
    const fourthRequestId = JSON.parse(String(fetchMock.mock.calls[4][1]?.body)).requestId;
    expect(fourthRequestId).not.toBe(firstRequestId);

    // Editing text resets pendingRequestId; unmounting clears the cooldown interval
    input.value = 'Edited draft';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await vi.advanceTimersByTimeAsync(15_000);
    expect(sendBtn.disabled).toBe(false);
    sendBtn.click();
    await vi.waitFor(() => expect(sendBtn.disabled).toBe(false));
    expect(fetchMock.mock.calls.filter(([u]) => String(u).endsWith('/messages'))).toHaveLength(5);
    const fifthRequestId = JSON.parse(String(fetchMock.mock.calls[5][1]?.body)).requestId;
    expect(fifthRequestId).not.toBe(fourthRequestId);

    // Trigger 429 again and unmount -> timer must be cancelled cleanly
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 429, headers: { 'Retry-After': '10', 'Content-Language': 'en' } }));
    input.value = 'Unmount cleanup';
    sendBtn.click();
    await vi.waitFor(() => expect(notice.textContent).toContain('10 seconds'));
    expect(sendBtn.disabled).toBe(true);
    expect(vi.getTimerCount()).toBeGreaterThan(0);
    mount.remove();
    await Promise.resolve();
    expect(vi.getTimerCount()).toBe(0);
  });
});
