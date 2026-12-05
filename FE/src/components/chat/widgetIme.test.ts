// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const source = readFileSync(resolve('public/widget.js'), 'utf8');
let mount: HTMLElement;
let shadow: ShadowRoot;
let input: HTMLInputElement;
let fetchMock: ReturnType<typeof vi.fn>;
const submitted = () => fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/messages'));
const enter = (options: KeyboardEventInit = {}) => {
  const event = new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true, ...options });
  input.dispatchEvent(event);
  return event;
};

beforeEach(async () => {
  const script = document.createElement('script');
  script.dataset.botKey = 'ime-widget';
  script.dataset.apiBase = 'https://example.test';
  vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);
  fetchMock = vi.fn().mockImplementation(async (url: string) => new Response(JSON.stringify(url.endsWith('/sessions')
    ? { sessionId: 'ime-session', accessToken: 'test-token' }
    : { result: { message: '收到' } }), { status: 200 }));
  vi.stubGlobal('fetch', fetchMock);
  new Function(source)();
  mount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget"]')!;
  shadow = mount.shadowRoot!;
  input = shadow.querySelector('input')!;
  shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
  await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Sẵn sàng hỗ trợ'));
});
afterEach(() => {
  mount?.remove();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('standalone widget IME submission', () => {
  it.each([
    ['Chinese', '你', '你好，请问价格？'],
    ['Traditional Chinese', '繁體', '請問有支援台灣的 eSIM 方案嗎？'],
    ['Vietnamese', 'Toi muon hoi gia', 'Tôi muốn hỏi giá.'],
    ['Spanish', 'Cuanto', '¿Cuánto cuesta la eSIM para España?'],
    ['Portuguese', 'Quanto', 'Qual é o preço e cobertura do eSIM em Lisboa?'],
    ['Thai', 'ช่วย', 'ติดตั้ง eSIM บน iPhone ยังไง'],
  ])('confirms %s composition without sending, guards Safari compositionend timing, then sends on the next Enter', async (_language, partial, complete) => {
    vi.useFakeTimers();
    input.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }));
    input.value = partial;
    expect(enter().defaultPrevented).toBe(true);
    expect(submitted()).toHaveLength(0);
    expect(input.value).toBe(partial);
    input.dispatchEvent(new CompositionEvent('compositionend', { bubbles: true, data: complete }));
    input.value = complete;
    // Safari/WebKit may emit Enter right after compositionend with isComposing=false.
    expect(enter().defaultPrevented).toBe(true);
    expect(submitted()).toHaveLength(0);
    vi.advanceTimersByTime(60);
    expect(enter().defaultPrevented).toBe(true);
    vi.useRealTimers();
    await vi.waitFor(() => expect(input.value).toBe(''));
    expect(submitted()).toHaveLength(1);
    expect(JSON.parse(submitted()[0][1].body).message).toBe(complete);
    enter();
    expect(submitted()).toHaveLength(1);
  });

  it.each([{ isComposing: true }, { keyCode: 229 }])('guards native IME confirmation %j', flags => {
    input.value = '你';
    expect(enter(flags).defaultPrevented).toBe(true);
    expect(submitted()).toHaveLength(0);
    expect(input.value).toBe('你');
  });

  it('does not submit Shift+Enter or repeated Enter', () => {
    input.value = '你好';
    expect(enter({ shiftKey: true }).defaultPrevented).toBe(true);
    expect(enter({ repeat: true }).defaultPrevented).toBe(true);
    expect(submitted()).toHaveLength(0);
  });

  it('keeps the explicit send button working after composition', async () => {
    input.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }));
    input.value = '你好 — Tôi muốn hỏi giá.';
    input.dispatchEvent(new CompositionEvent('compositionend', { bubbles: true, data: input.value }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(submitted()).toHaveLength(1));
    expect(JSON.parse(submitted()[0][1].body).message).toBe('你好 — Tôi muốn hỏi giá.');
  });

  it('shows the Russian rate-limit retry time and keeps the draft', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'ru-RU', 'Retry-After': '17' },
    }));
    input.value = 'на 7 дней';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('через 17 сек.'));
    expect(input.value).toBe('на 7 дней');
    expect(submitted()).toHaveLength(1);
  });

  it('shows a Thai retry time and preserves the original draft on HTTP 429', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'th-TH', 'Retry-After': '17' },
    }));
    input.value = '๗ วันค่ะ';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('17 วินาที'));
    expect(input.value).toBe('๗ วันค่ะ');
    expect(submitted()).toHaveLength(1);
  });

  it('keeps a Thai draft and explains a session that could not be renewed', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 410 }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    input.value = 'ขอสั่งซื้อแพ็กเกจแรกค่ะ';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('เซสชันแชตหมดอายุ'));
    expect(input.value).toBe('ขอสั่งซื้อแพ็กเกจแรกค่ะ');
    expect(submitted()).toHaveLength(1);
  });

  it('recognizes Thai Baht, numerals, and leading vowels in \\u0E01-\\u0E5B on 401/410 reconnect failure', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 401 }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    input.value = '฿๑๐๐';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('เซสชันแชตหมดอายุ'));
    expect(input.value).toBe('฿๑๐๐');
  });

  it('shows Russian session-expired guidance for Cyrillic input when 401/410 reconnect fails', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 410 }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    input.value = 'Сколько стоит eSIM?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Сеанс чата истёк'));
    expect(input.value).toBe('Сколько стоит eSIM?');
    expect(submitted()).toHaveLength(1);
  });

  it('handles French Content-Language on 429, !response.ok, and 401/410 reconnect failure', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'fr-FR', 'Retry-After': '19' },
    }));
    input.value = 'Quel forfait pour Paris ?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 secondes'));
    expect(input.value).toBe('Quel forfait pour Paris ?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'fr-FR' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Impossible d’envoyer le message'));
    expect(input.value).toBe('Quel forfait pour Paris ?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'fr-FR' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('La session de chat a expiré'));
    expect(input.value).toBe('Quel forfait pour Paris ?');
  });

  it('handles Spanish Content-Language on 429, !response.ok, 401/410 reconnect failure, and openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'es-ES', 'Retry-After': '19' },
    }));
    input.value = '¿Qué plan eSIM sirve para Madrid?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 segundos'));
    expect(input.value).toBe('¿Qué plan eSIM sirve para Madrid?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'es-ES' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('No se pudo enviar el mensaje. Inténtalo de nuevo más tarde.'));
    expect(input.value).toBe('¿Qué plan eSIM sirve para Madrid?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'es-ES' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('La sesión de chat ha expirado. Vuelve a enviar tu mensaje para iniciar una nueva sesión.'));
    expect(input.value).toBe('¿Qué plan eSIM sirve para Madrid?');
  });

  it('handles Spanish Content-Language on 401 reconnect failure and initial openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 401,
      headers: { 'Content-Language': 'es-ES' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'es-ES', 'Retry-After': '1' },
    }));
    input.value = '¿Qué plan eSIM sirve para Madrid?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('La sesión de chat ha expirado. Demasiadas solicitudes. Inténtalo de nuevo en 1 segundo.'));
    expect(input.value).toBe('¿Qué plan eSIM sirve para Madrid?');

    const freshScript = document.createElement('script');
    freshScript.dataset.botKey = 'ime-widget-es-es-open';
    freshScript.dataset.apiBase = 'https://example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(freshScript);
    new Function(source)();
    const freshMount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget-es-es-open"]')!;
    try {
      const freshShadow = freshMount.shadowRoot!;
      fetchMock.mockResolvedValueOnce(new Response(null, {
        status: 503,
        headers: { 'Content-Language': 'es-ES' },
      }));
      freshShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
      await vi.waitFor(() => expect(freshShadow.querySelector('.notice')!.textContent).toBe('El chatbot aún no está publicado o no está disponible temporalmente.'));
    } finally {
      freshMount.remove();
    }
  });

  it('handles Portuguese Content-Language on 429, !response.ok, and 410 reconnect failure', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'pt-PT', 'Retry-After': '19' },
    }));
    input.value = 'Qual plano eSIM recomenda para Lisboa?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 segundos'));
    expect(input.value).toBe('Qual plano eSIM recomenda para Lisboa?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'pt-PT' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Não foi possível enviar a mensagem. Tente novamente mais tarde.'));
    expect(input.value).toBe('Qual plano eSIM recomenda para Lisboa?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'pt-PT' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('A sessão de chat expirou. Reenvie a sua mensagem para iniciar uma nova sessão.'));
    expect(input.value).toBe('Qual plano eSIM recomenda para Lisboa?');
  });

  it('handles Portuguese Content-Language on 401 reconnect failure and initial openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 401,
      headers: { 'Content-Language': 'pt-PT' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'pt-PT', 'Retry-After': '1' },
    }));
    input.value = 'Qual plano eSIM recomenda para Lisboa?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('A sessão de chat expirou. Demasiados pedidos. Tente novamente dentro de 1 segundo.'));
    expect(input.value).toBe('Qual plano eSIM recomenda para Lisboa?');

    const freshScript = document.createElement('script');
    freshScript.dataset.botKey = 'ime-widget-pt-pt-open';
    freshScript.dataset.apiBase = 'https://example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(freshScript);
    new Function(source)();
    const freshMount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget-pt-pt-open"]')!;
    try {
      const freshShadow = freshMount.shadowRoot!;
      fetchMock.mockResolvedValueOnce(new Response(null, {
        status: 503,
        headers: { 'Content-Language': 'pt-PT' },
      }));
      freshShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
      await vi.waitFor(() => expect(freshShadow.querySelector('.notice')!.textContent).toBe('O chatbot ainda não foi publicado ou está temporariamente indisponível.'));
    } finally {
      freshMount.remove();
    }
  });

  it('handles Traditional Chinese Content-Language on 429, !response.ok, 401/410 reconnect failure, and openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'zh-TW', 'Retry-After': '19' },
    }));
    input.value = '請問台灣 eSIM 價格是多少？';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 秒'));
    expect(input.value).toBe('請問台灣 eSIM 價格是多少？');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'zh-TW' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('無法傳送訊息，請稍後再試。'));
    expect(input.value).toBe('請問台灣 eSIM 價格是多少？');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'zh-TW' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'zh-TW', 'Retry-After': '12' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('對話工作階段已過期。請求次數過多，請於 12 秒後再試。'));
    expect(input.value).toBe('請問台灣 eSIM 價格是多少？');
  });

  it('handles Traditional Chinese Content-Language on 401 reconnect failure and initial openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 401,
      headers: { 'Content-Language': 'zh-TW' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 503,
      headers: { 'Content-Language': 'zh-TW' },
    }));
    input.value = '請問台灣 eSIM 價格是多少？';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('對話工作階段已過期。聊天機器人尚未發布或暫時無法使用。'));
    expect(input.value).toBe('請問台灣 eSIM 價格是多少？');

    const freshScript = document.createElement('script');
    freshScript.dataset.botKey = 'ime-widget-zh-tw-open';
    freshScript.dataset.apiBase = 'https://example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(freshScript);
    new Function(source)();
    const freshMount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget-zh-tw-open"]')!;
    try {
      const freshShadow = freshMount.shadowRoot!;
      fetchMock.mockResolvedValueOnce(new Response(null, {
        status: 503,
        headers: { 'Content-Language': 'zh-TW' },
      }));
      freshShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
      await vi.waitFor(() => expect(freshShadow.querySelector('.notice')!.textContent).toBe('聊天機器人尚未發布或暫時無法使用。'));
    } finally {
      freshMount.remove();
    }
  });

  it('handles German Content-Language on 429 (plural and singular), !response.ok, and 410 reconnect failure', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'de-DE', 'Retry-After': '19' },
    }));
    input.value = 'Welcher eSIM-Tarif gilt für Berlin?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 Sekunden'));
    expect(input.value).toBe('Welcher eSIM-Tarif gilt für Berlin?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'de-DE', 'Retry-After': '1' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('1 Sekunde erneut.'));
    expect(input.value).toBe('Welcher eSIM-Tarif gilt für Berlin?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'de-DE' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Die Nachricht konnte nicht gesendet werden. Bitte versuchen Sie es später erneut.'));
    expect(input.value).toBe('Welcher eSIM-Tarif gilt für Berlin?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'de-DE' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Die Chat-Sitzung ist abgelaufen. Bitte senden Sie Ihre Nachricht erneut, um eine neue Sitzung zu starten.'));
    expect(input.value).toBe('Welcher eSIM-Tarif gilt für Berlin?');
  });

  it('handles German Content-Language on 401 reconnect failure and initial openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 401,
      headers: { 'Content-Language': 'de-DE' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'de-DE', 'Retry-After': '1' },
    }));
    input.value = 'Welcher eSIM-Tarif gilt für Berlin?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Die Chat-Sitzung ist abgelaufen. Zu viele Anfragen. Bitte versuchen Sie es in 1 Sekunde erneut.'));
    expect(input.value).toBe('Welcher eSIM-Tarif gilt für Berlin?');

    const freshScript = document.createElement('script');
    freshScript.dataset.botKey = 'ime-widget-de-de-open';
    freshScript.dataset.apiBase = 'https://example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(freshScript);
    new Function(source)();
    const freshMount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget-de-de-open"]')!;
    try {
      const freshShadow = freshMount.shadowRoot!;
      fetchMock.mockResolvedValueOnce(new Response(null, {
        status: 503,
        headers: { 'Content-Language': 'de-DE' },
      }));
      freshShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
      await vi.waitFor(() => expect(freshShadow.querySelector('.notice')!.textContent).toBe('Der Chatbot ist noch nicht veröffentlicht oder vorübergehend nicht verfügbar.'));
    } finally {
      freshMount.remove();
    }
  });

  it('handles Italian Content-Language on 429 (plural and singular), !response.ok, and 410 reconnect failure', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'it-IT', 'Retry-After': '19' },
    }));
    input.value = 'Quale piano eSIM consiglia per Roma?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('19 secondi'));
    expect(input.value).toBe('Quale piano eSIM consiglia per Roma?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'it-IT', 'Retry-After': '1' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('1 secondo.'));
    expect(input.value).toBe('Quale piano eSIM consiglia per Roma?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 502,
      headers: { 'Content-Language': 'it-IT' },
    }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Impossibile inviare il messaggio. Riprovi più tardi.'));
    expect(input.value).toBe('Quale piano eSIM consiglia per Roma?');

    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 410,
      headers: { 'Content-Language': 'it-IT' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 503 }));
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('La sessione di chat è scaduta. Invii nuovamente il messaggio per avviare una nuova sessione.'));
    expect(input.value).toBe('Quale piano eSIM consiglia per Roma?');
  });

  it('handles Italian Content-Language on 401 reconnect failure and initial openSession errors', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 401,
      headers: { 'Content-Language': 'it-IT' },
    }));
    fetchMock.mockResolvedValueOnce(new Response(null, {
      status: 429,
      headers: { 'Content-Language': 'it-IT', 'Retry-After': '1' },
    }));
    input.value = 'Quale piano eSIM consiglia per Roma?';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('La sessione di chat è scaduta. Troppe richieste. Riprovi tra 1 secondo.'));
    expect(input.value).toBe('Quale piano eSIM consiglia per Roma?');

    const freshScript = document.createElement('script');
    freshScript.dataset.botKey = 'ime-widget-it-it-open';
    freshScript.dataset.apiBase = 'https://example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(freshScript);
    new Function(source)();
    const freshMount = document.querySelector<HTMLElement>('[data-blueai-widget="ime-widget-it-it-open"]')!;
    try {
      const freshShadow = freshMount.shadowRoot!;
      fetchMock.mockResolvedValueOnce(new Response(null, {
        status: 503,
        headers: { 'Content-Language': 'it-IT' },
      }));
      freshShadow.querySelector<HTMLButtonElement>('.launcher')!.click();
      await vi.waitFor(() => expect(freshShadow.querySelector('.notice')!.textContent).toBe('Il chatbot non è ancora stato pubblicato o è temporaneamente non disponibile.'));
    } finally {
      freshMount.remove();
    }
  });

  it.each([
    ['zh-TW', 'WIDGET_RATE_LIMITED', '27', '27 秒'],
    ['es-ES', 'WIDGET_RATE_LIMITED', '27', '27 segundos'],
    ['pt-PT', 'WIDGET_RATE_LIMITED', '27', '27 segundos'],
    ['de-DE', 'WIDGET_RATE_LIMITED', '27', '27 Sekunden'],
    ['it-IT', 'WIDGET_RATE_LIMITED', '27', '27 secondi'],
    ['fr-FR', 'WIDGET_RATE_LIMITED', '27', '27 secondes'],
    ['ru-RU', 'WIDGET_RATE_LIMITED', '27', 'через 27 сек.'],
    ['th-TH', 'WIDGET_RATE_LIMITED', '27', '27 วินาที'],
    ['vi', 'WIDGET_RATE_LIMITED', '27', '27 giây'],
    ['en', 'RAG_RATE_LIMITED', '27', '27 giây'],
    ['zh-CN', 'WIDGET_RATE_LIMITED', '27', '27 giây'],
    ['ko-KR', 'WIDGET_RATE_LIMITED', '27', '27 giây'],
    ['ja-JP', 'WIDGET_RATE_LIMITED', '27', '27 giây'],
  ] as const)('displays expected 429 Retry-After message for %s (%s) while keeping fallback for non-FR/RU/TH locales', async (contentLanguage, code, retryAfter, expectedText) => {
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ code }), {
      status: 429,
      headers: { 'Content-Language': contentLanguage, 'Retry-After': retryAfter },
    }));
    input.value = 'Check 429 parity';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.notice')!.textContent).toContain(expectedText));
    expect(input.value).toBe('Check 429 parity');
  });

  it.each(['vi', 'en', 'zh-CN', 'ko-KR', 'ja-JP'] as const)('preserves existing !response.ok fallback in widget for %s', async (contentLanguage) => {
    fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({ code: 'LLM_REQUEST_FAILED' }), {
      status: 502,
      headers: { 'Content-Language': contentLanguage },
    }));
    input.value = 'Check 502 fallback';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.notice')!.textContent).toBe('Không thể gửi tin nhắn.'));
    expect(input.value).toBe('Check 502 fallback');
  });

  it('auto-reinitializes on HTTP 410 SESSION_EXPIRED without page reload and preserves draft on failure', async () => {
    let sessionSeq = 1;
    let firstMessage = true;
    fetchMock.mockImplementation(async (url: string, init?: RequestInit) => {
      if (url.endsWith('/sessions')) {
        sessionSeq += 1;
        return new Response(JSON.stringify({ sessionId: `session-${sessionSeq}`, accessToken: `token-${sessionSeq}` }), { status: 201 });
      }
      if (firstMessage) {
        firstMessage = false;
        return new Response(JSON.stringify({ code: 'SESSION_EXPIRED' }), { status: 410 });
      }
      return new Response(JSON.stringify({ result: { message: 'Đã khôi phục phiên.' } }), { status: 200 });
    });

    input.value = 'eSIM đi Nhật 7 ngày';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.textContent).toContain('Đã khôi phục phiên.'));
    expect(input.value).toBe('');
    expect(submitted()).toHaveLength(2);
    expect(submitted()[1][0]).toContain('/sessions/session-2/messages');

    // Now test 410 followed by failed session creation: draft must be preserved and no reload prompt shown.
    fetchMock.mockImplementation(async (url: string) => {
      if (url.endsWith('/sessions')) {
        return new Response(JSON.stringify({ code: 'SERVICE_UNAVAILABLE' }), { status: 503 });
      }
      return new Response(JSON.stringify({ code: 'SESSION_EXPIRED' }), { status: 410 });
    });
    input.value = 'Tin nhắn nháp cần giữ';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.notice')!.classList.contains('visible')).toBe(true));
    expect(input.value).toBe('Tin nhắn nháp cần giữ');
    expect(shadow.querySelector('.notice')!.textContent).not.toContain('tải lại trang');
  });

  it('retains typed draft when send fails with 429 or 500 without duplicating user bubbles', async () => {
    fetchMock.mockImplementationOnce(async () => new Response(JSON.stringify({ code: 'RATE_LIMIT_EXCEEDED' }), {
      status: 429,
      headers: { 'Retry-After': '45' },
    }));
    input.value = 'Giữ lại câu hỏi này';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.notice')!.textContent).toContain('45 giây'));
    expect(input.value).toBe('Giữ lại câu hỏi này');
    expect(shadow.querySelectorAll('.row.user')).toHaveLength(0);

    // Retry succeeds cleanly with a single user bubble.
    shadow.querySelector<HTMLButtonElement>('.send')!.click();
    await vi.waitFor(() => expect(shadow.querySelectorAll('.row.user')).toHaveLength(1));
    expect(input.value).toBe('');
  });
});
