// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { useAppStore } from '../../store/useAppStore';
import { useSharedChatQuota } from './ChatQuotaContext';
import { ChatErrorNotice } from './ChatErrorNotice';
import { ChatWorkspace } from './ChatWorkspace';
import { Composer } from './Composer';
import { MessageItem } from './MessageItem';
import { RagMiniChat } from './RagMiniChat';
import { RichMarkdownRenderer } from './RichMarkdownRenderer';
import { TryItOutPanel } from '../studio/TryItOutPanel';
import { hasRtlScript, renderPlainTextWithLtrIslands } from './bidiText';

const auth = vi.hoisted(() => ({ status: 'authenticated', user: { role: 'ADMIN' } }));
vi.mock('../../auth/AuthContext', () => ({ useAuth: () => auth }));
vi.mock('../../store/useAppStore', () => ({ useAppStore: vi.fn() }));
vi.mock('./ChatQuotaContext', () => ({ useSharedChatQuota: vi.fn() }));

const BIDI_CONTROLS = /[\u200E\u200F\u202A-\u202E\u2066-\u2069]/;

let host: HTMLDivElement;
let root: Root;
const copy = vi.fn().mockResolvedValue(undefined);
const originalScroll = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollIntoView');

function renderIslandsToContainer(text: string): HTMLDivElement {
  const el = document.createElement('div');
  const html = renderToStaticMarkup(<div dir="auto">{renderPlainTextWithLtrIslands(text)}</div>);
  el.innerHTML = html;
  return el;
}

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', { configurable: true, value: vi.fn() });
  Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: copy } });
  copy.mockClear();
  vi.mocked(useAppStore).mockReturnValue({
    showToast: vi.fn(),
    sendMessage: vi.fn(),
    createNewSession: vi.fn(),
    setActiveSessionId: vi.fn(),
    deleteSession: vi.fn(),
    togglePinSession: vi.fn(),
    updateSessionContextMode: vi.fn(),
    sessions: [
      {
        id: 'ar-session',
        title: 'استفسار عن شريحة eSIM',
        isPinned: false,
        messages: [],
      },
    ],
    activeSessionId: 'ar-session',
    streamStatus: 'idle',
    currentStreamActivity: '',
  } as unknown as ReturnType<typeof useAppStore>);
  vi.mocked(useSharedChatQuota).mockReturnValue({
    blocked: false,
    seconds: 0,
    aiError: '',
    aiQuota: undefined,
    aiErrorDetail: '',
    refresh: vi.fn().mockResolvedValue(undefined),
  } as unknown as ReturnType<typeof useSharedChatQuota>);
  host = document.createElement('div');
  document.body.append(host);
  root = createRoot(host);
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  if (originalScroll) Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', originalScroll);
  else delete (HTMLElement.prototype as Partial<HTMLElement>).scrollIntoView;
});

describe('bidiText helpers', () => {
  it('detects RTL scripts and ignores LTR/CJK strings', () => {
    expect(hasRtlScript('مرحبا بكم')).toBe(true);
    expect(hasRtlScript('شالوم שלום')).toBe(true);
    expect(hasRtlScript('Gói eSIM Nhật Bản 10 GB')).toBe(false);
    expect(hasRtlScript('请开启数据漫游 *#06#')).toBe(false);
    expect(hasRtlScript('')).toBe(false);
  });

  it('returns plain string unchanged for LTR and CJK inputs (zero DOM overhead)', () => {
    const samples = [
      'Hướng dẫn kích hoạt BLU-ESIM-04-SOUTH -7D-3072-5A665956 qua *#06# giá 1,183,000 VND',
      '请访问 https://example.com/esim?id=123#top 查看 Settings > Cellular > Add eSIM (500MB-1.5GB)',
    ];
    for (const sample of samples) {
      const rendered = renderPlainTextWithLtrIslands(sample);
      expect(typeof rendered).toBe('string');
      expect(rendered).toBe(sample);
    }
  });

  it('isolates all 6 LTR island classes inside Arabic prose without inserting BiDi control chars', () => {
    const url = 'https://example.com/esim?id=123#top';
    const sku = 'BLU-ESIM-04-SOUTH -7D-3072-5A665956';
    const code = 'JP-SOFTBANK-30D';
    const ussd = '*#06#';
    const priceVnd = '1,183,000 VND';
    const priceUsd = '$19.99';
    const priceSar = '50 SAR';
    const range = '500MB-1.5GB';
    const uiPath = 'Settings > Cellular > Add eSIM';
    const smdp = 'SM-DP+';

    const input = [
      `يرجى زيارة ${url} للتحقق من الباقة ${sku} أو ${code}.`,
      `اطلب ${ussd} للحصول على EID ثم استخدم ${smdp}.`,
      `السعر ${priceVnd} أو ${priceUsd} أو ${priceSar} بسعة ${range}.`,
      `افتح ${uiPath} لتفعيل eSIM على iPhone عبر 5G.`,
    ].join('\n');

    const container = renderIslandsToContainer(input);
    const bdis = Array.from(container.querySelectorAll('bdi')).map(el => ({
      dir: el.getAttribute('dir'),
      className: el.className,
      text: el.textContent,
    }));

    for (const entry of bdis) {
      expect(entry.dir).toBe('ltr');
      expect(entry.className).toContain('bidi-isolate-ltr');
    }

    const texts = bdis.map(b => b.text);
    expect(texts).toContain(url);
    expect(texts).toContain(sku);
    expect(texts).toContain(code);
    expect(texts).toContain(ussd);
    expect(texts).toContain(smdp);
    expect(texts).toContain(priceVnd);
    expect(texts).toContain(priceUsd);
    expect(texts).toContain(priceSar);
    expect(texts).toContain(range);
    expect(texts).toContain(uiPath);
    expect(texts).toContain('EID');
    expect(texts).toContain('eSIM');
    expect(texts).toContain('iPhone');
    expect(texts).toContain('5G');

    expect(container.textContent).toBe(input);
    expect(container.innerHTML).not.toMatch(BIDI_CONTROLS);
  });

  it('isolates Eastern Arabic-Indic price figures with currency codes', () => {
    const input = 'التكلفة الإجمالية ١٬١٨٣٬٠٠٠ VND شاملة الضريبة.';
    const container = renderIslandsToContainer(input);
    const bdis = Array.from(container.querySelectorAll('bdi')).map(el => el.textContent);
    expect(bdis).toEqual(['١٬١٨٣٬٠٠٠ VND']);
    expect(container.textContent).toBe(input);
  });
});

describe('FE RTL/BiDi component integration & copy purity', () => {
  it('renders MessageItem user/assistant bubbles with dir=auto + bidi-plaintext, keeps header LTR, and copies pure text', async () => {
    const arabicBody = 'اطلب *#06# للتحقق من باقة BLU-ESIM-04-SOUTH -7D-3072-5A665956 بسعر 50 SAR.';
    await act(async () => root.render(
      <>
        <MessageItem
          message={{
            id: 'u1',
            sender: 'user',
            timestamp: '10:00',
            content: 'أريد باقة eSIM إلى اليابان',
          }}
        />
        <MessageItem
          message={{
            id: 'a1',
            sender: 'assistant',
            timestamp: '10:01',
            confidence: 'confirmed',
            content: `${arabicBody} [S1]`,
            suggestedFollowUps: ['كيف أفعل شريحة eSIM؟'],
          }}
        />
      </>,
    ));

    const userBubble = host.querySelector('.bg-cobalt-600')!;
    expect(userBubble.getAttribute('dir')).toBe('auto');
    expect(userBubble.className).toContain('bidi-plaintext');
    expect(userBubble.querySelector('bdi[dir="ltr"]')?.textContent).toBe('eSIM');

    const header = host.querySelector('div[dir="ltr"]')!;
    expect(header.textContent).toContain('blueAI');

    const assistantBody = host.querySelector('.bidi-plaintext.whitespace-pre-wrap.text-slate-800')!;
    expect(assistantBody.getAttribute('dir')).toBe('auto');
    expect(assistantBody.className).toContain('bidi-plaintext');
    const islandTexts = Array.from(assistantBody.querySelectorAll('bdi[dir="ltr"]')).map(b => b.textContent);
    expect(islandTexts).toEqual(['*#06#', 'BLU-ESIM-04-SOUTH -7D-3072-5A665956', '50 SAR']);
    expect(assistantBody.textContent).toBe(arabicBody);

    const followUpBtn = Array.from(host.querySelectorAll('button')).find(btn => btn.textContent?.includes('كيف أفعل'))!;
    expect(followUpBtn.getAttribute('dir')).toBe('auto');
    expect(followUpBtn.className).toContain('text-start');

    await act(async () => host.querySelector<HTMLButtonElement>('[title="Sao chép câu trả lời"]')!.click());
    expect(copy).toHaveBeenCalledOnce();
    expect(copy.mock.calls[0][0]).toBe(arabicBody);
    expect(copy.mock.calls[0][0]).not.toMatch(BIDI_CONTROLS);
  });

  it('renders RichMarkdownRenderer RTL blocks, Arabic callouts, tables, and LTR code isolation', () => {
    const markdown = [
      '## خطوات تفعيل eSIM',
      '- اطلب *#06# على جهاز iPhone.',
      '1. افتح Settings > Cellular > Add eSIM.',
      'ملاحظة: تأكد من تفعيل 5G.',
      'تنبيه: السعر 50 SAR غير قابل للاسترداد.',
      '| الباقة | السعة |',
      '| --- | --- |',
      '| **BLU-ESIM-04-SOUTH -7D-3072-5A665956** | 500MB-1.5GB |',
      '',
      '```txt',
      'SM-DP+: rsp.example.com',
      '```',
    ].join('\n');

    const html = renderToStaticMarkup(<RichMarkdownRenderer content={markdown} />);
    const container = document.createElement('div');
    container.innerHTML = html;

    expect(container.querySelector('h3')?.getAttribute('dir')).toBe('auto');
    expect(container.querySelector('table')?.getAttribute('dir')).toBe('auto');
    expect(container.querySelector('table')?.className).toContain('text-start');

    const calloutTexts = Array.from(container.querySelectorAll('.bg-amber-50\\/60')).map(el => ({
      dir: el.getAttribute('dir'),
      text: el.textContent,
    }));
    expect(calloutTexts).toHaveLength(2);
    expect(calloutTexts.every(c => c.dir === 'auto')).toBe(true);
    expect(calloutTexts[0].text).toContain('ملاحظة:');
    expect(calloutTexts[1].text).toContain('تنبيه:');

    const pre = container.querySelector('pre')!;
    const code = pre.querySelector('code')!;
    expect(pre.getAttribute('dir')).toBe('ltr');
    expect(code.getAttribute('dir')).toBe('ltr');
    expect(code.textContent).toBe('SM-DP+: rsp.example.com');

    const tableBdis = Array.from(container.querySelectorAll('table bdi[dir="ltr"]')).map(b => b.textContent);
    expect(tableBdis).toContain('BLU-ESIM-04-SOUTH -7D-3072-5A665956');
    expect(tableBdis).toContain('500MB-1.5GB');
  });

  it('adds dir=auto + bidi-plaintext to Composer, ChatErrorNotice, RagMiniChat, ChatWorkspace, and TryItOutPanel', () => {
    const composerHtml = renderToStaticMarkup(<Composer />);
    expect(composerHtml).toContain('dir="auto"');
    expect(composerHtml).toContain('bidi-plaintext');

    const errHtml = renderToStaticMarkup(
      <ChatErrorNotice error={{ category: 'quota', code: 'RAG_RATE_LIMITED' }} content="يرجى المحاولة بعد 5 ثوانٍ." />,
    );
    const errEl = document.createElement('div');
    errEl.innerHTML = errHtml;
    expect(errEl.querySelector('p[dir="auto"]')?.className).toContain('bidi-plaintext');
    expect(errEl.querySelector('code')?.getAttribute('dir')).toBe('ltr');

    const miniHtml = renderToStaticMarkup(<RagMiniChat title="CSKH" placeholder="اكتب سؤالك" conversationTitle="CSKH" />);
    const miniEl = document.createElement('div');
    miniEl.innerHTML = miniHtml;
    expect(miniEl.querySelector('input')?.getAttribute('dir')).toBe('auto');

    const workspaceHtml = renderToStaticMarkup(<ChatWorkspace />);
    const wsEl = document.createElement('div');
    wsEl.innerHTML = workspaceHtml;
    expect(wsEl.querySelector('h2')?.getAttribute('dir')).toBe('auto');
    expect(wsEl.querySelector('select')?.getAttribute('dir')).toBe('auto');

    const previewHtml = renderToStaticMarkup(
      <TryItOutPanel
        botId="bot-1"
        botName="eSIM Bot"
        blueAiCoreEnabled
        welcomeMessage="مرحبا بك في *#06# eSIM"
        onClose={() => {}}
      />,
    );
    const prevEl = document.createElement('div');
    prevEl.innerHTML = previewHtml;
    expect(prevEl.querySelector('p[dir="auto"]')?.className).toContain('bidi-plaintext');
    expect(prevEl.querySelector('p[dir="auto"] bdi[dir="ltr"]')?.textContent).toBe('*#06#');
    expect(prevEl.querySelector('form input')?.getAttribute('dir')).toBe('auto');
  });
});
