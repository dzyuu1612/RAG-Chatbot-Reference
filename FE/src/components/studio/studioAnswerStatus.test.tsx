// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi, BlueAiApiError, type StudioRuntimeResponse } from '../../api/blueAiApi';
import { StudioPreviewFallbackBadge } from './StudioPreviewFallbackBadge';
import { TryItOutPanel } from './TryItOutPanel';

const quotaState = vi.hoisted(() => ({ blocked: false, seconds: 0, aiError: '', refresh: vi.fn() }));
vi.mock('../chat/ChatQuotaContext', () => ({
  useSharedChatQuota: () => quotaState,
}));

let host: HTMLDivElement;
let root: Root;
const originalScroll = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollIntoView');

function preview(answerStatus?: StudioRuntimeResponse['answerStatus']): StudioRuntimeResponse {
  return { message: '请稍后重试。', answerStatus, recognizedEntities: {}, context: { variables: {} }, fallback: true };
}

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  quotaState.blocked = false;
  quotaState.seconds = 0;
  Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', { configurable: true, value: vi.fn() });
  vi.spyOn(blueAiApi, 'listConversations').mockResolvedValue([]);
  vi.spyOn(blueAiApi, 'previewStudioBot').mockResolvedValue(preview('ANSWERED'));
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

async function showAndSubmit() {
  await act(async () => root.render(<TryItOutPanel botId="test-bot" botName="Test" blueAiCoreEnabled onClose={() => {}} />));
  const input = host.querySelector<HTMLInputElement>('form input')!;
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, '你好 — câu hỏi tiếng Việt');
    input.dispatchEvent(new Event('input', { bubbles: true }));
  });
  input.focus();
  await act(async () => { input.form!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })); });
  return input;
}

describe('preview answer statuses', () => {
  it.each([
    ['SAFE_FALLBACK', 'Lỗi dịch vụ'],
    ['NEEDS_DETAILS', 'Cần thêm thông tin'],
    ['INSUFFICIENT_EVIDENCE', 'Chưa đủ căn cứ xác thực'],
  ] as const)('labels %s explicitly without the legacy fallback badge', (answerStatus, label) => {
    const html = renderToStaticMarkup(<StudioPreviewFallbackBadge answerStatus={answerStatus} fallback />);
    expect(html).toContain(label);
    expect(html).not.toContain('Dự phòng');
  });

  it('preserves legacy badges and lets ANSWERED override the old fallback flag', () => {
    expect(renderToStaticMarkup(<StudioPreviewFallbackBadge fallback />)).toContain('Dự phòng');
    expect(renderToStaticMarkup(<StudioPreviewFallbackBadge answerStatus="ANSWERED" fallback />)).toBe('');
  });

  it('preserves draft and keyboard focus after a safe fallback', async () => {
    vi.mocked(blueAiApi.previewStudioBot).mockResolvedValueOnce(preview('SAFE_FALLBACK'));
    const input = await showAndSubmit();
    expect(input.value).toBe('你好 — câu hỏi tiếng Việt');
    expect(document.activeElement).toBe(input);
    expect(host.querySelector('[role="status"]')?.textContent).toContain('Lỗi dịch vụ');
    expect(host.textContent).not.toContain('Chưa đủ căn cứ xác thực');
  });

  it('uses a generic recoverable message for technical API errors', async () => {
    vi.mocked(blueAiApi.previewStudioBot).mockRejectedValueOnce(new BlueAiApiError('Provider API_KEY=secret https://internal.example', 502, 'PRODUCT_UPSTREAM_FAILED'));
    const input = await showAndSubmit();
    expect(input.value).toBe('你好 — câu hỏi tiếng Việt');
    expect(document.activeElement).toBe(input);
    expect(host.querySelector('[role="status"]')?.textContent).toContain('Vui lòng thử lại');
    expect(host.textContent).not.toMatch(/API_KEY|secret|internal\.example|PRODUCT_UPSTREAM_FAILED/);
  });

  it('filters blank and whitespace-only entries out of history before POST /preview', async () => {
    await act(async () => root.render(<TryItOutPanel botId="test-bot" botName="Test" blueAiCoreEnabled welcomeMessage="   " onClose={() => {}} />));
    const input = host.querySelector<HTMLInputElement>('form input')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, 'Xin chào');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => { input.form!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })); });
    expect(blueAiApi.previewStudioBot).toHaveBeenCalledWith('test-bot', 'Xin chào', undefined, {
      conversationId: undefined,
      history: [],
    });
  });

  it('avoids duplicate rate-limit banners when quota.blocked is already shown', async () => {
    vi.mocked(blueAiApi.previewStudioBot).mockImplementationOnce(async () => {
      quotaState.blocked = true;
      quotaState.seconds = 45;
      throw new BlueAiApiError('Too many requests', 429, 'RAG_RATE_LIMITED', 45);
    });
    await showAndSubmit();
    const statuses = host.querySelectorAll('[role="status"]');
    expect(statuses).toHaveLength(1);
    expect(statuses[0].textContent).toContain('45 giây');
  });

  it.each([
    'AI_TOKEN_QUOTA_EXHAUSTED',
    'AI_PROJECT_RATE_LIMITED',
    'AI_PROVIDER_RATE_LIMITED',
    'RATE_LIMIT_EXCEEDED',
    'RAG_RATE_LIMITED',
  ])('recognizes %s as rate-limited to avoid duplicate banners when quota.blocked is true', async (code) => {
    vi.mocked(blueAiApi.previewStudioBot).mockImplementationOnce(async () => {
      quotaState.blocked = true;
      quotaState.seconds = 15;
      throw new BlueAiApiError('Limited', 429, code, 15);
    });
    await showAndSubmit();
    const statuses = host.querySelectorAll('[role="status"]');
    expect(statuses).toHaveLength(1);
    expect(statuses[0].textContent).toContain('15 giây');
  });

  it('guards against concurrent double-submit in TryItOutPanel until request finishes', async () => {
    let resolvePreview!: (value: StudioRuntimeResponse) => void;
    const previewSpy = vi.mocked(blueAiApi.previewStudioBot).mockImplementationOnce(
      () => new Promise(resolve => { resolvePreview = resolve; }),
    );
    await act(async () => root.render(<TryItOutPanel botId="test-bot" botName="Test" blueAiCoreEnabled onClose={() => {}} />));
    const input = host.querySelector<HTMLInputElement>('form input')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, 'Xin chào');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => {
      input.form!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
      input.form!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    });
    expect(previewSpy).toHaveBeenCalledTimes(1);
    await act(async () => {
      resolvePreview(preview('ANSWERED'));
    });
    expect(host.querySelector<HTMLButtonElement>('form button[type="submit"]')!.disabled).toBe(true); // input cleared
  });
});
