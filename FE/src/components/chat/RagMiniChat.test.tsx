// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi, type RagAnswerResponse } from '../../api/blueAiApi';
import { RagMiniChat } from './RagMiniChat';

const quotaState = vi.hoisted(() => ({ blocked: false, seconds: 0, aiError: '', refresh: vi.fn() }));
vi.mock('./ChatQuotaContext', () => ({
  useSharedChatQuota: () => quotaState,
}));

let host: HTMLDivElement;
let root: Root;

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  quotaState.blocked = false;
  quotaState.seconds = 0;
  host = document.createElement('div');
  document.body.append(host);
  root = createRoot(host);
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function typeText(input: HTMLInputElement, value: string) {
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  });
}

describe('RagMiniChat double-submit mutex and quota handling', () => {
  it('blocks duplicate submissions while in flight and unlocks in finally', async () => {
    let resolveAsk!: (value: RagAnswerResponse) => void;
    vi.spyOn(blueAiApi, 'createConversation').mockResolvedValue({
      id: 'conv-mini',
      title: 'Mini',
      contextMode: 'CURRENT_CONVERSATION',
      createdAt: '',
      updatedAt: '',
    });
    const askSpy = vi.spyOn(blueAiApi, 'askQuestion').mockImplementation(
      () => new Promise(resolve => { resolveAsk = resolve; }),
    );

    await act(async () => root.render(<RagMiniChat title="Mini" placeholder="Hỏi ngay" conversationTitle="Mini" />));
    const input = host.querySelector<HTMLInputElement>('input')!;
    const sendBtn = host.querySelector<HTMLButtonElement>('button[aria-label="Gửi câu hỏi"]')!;

    await typeText(input, 'Giá eSIM Nhật?');
    await act(async () => {
      sendBtn.click();
      sendBtn.click();
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    });
    expect(askSpy).toHaveBeenCalledTimes(1);

    await act(async () => {
      resolveAsk({
        userMessage: { id: 'u1', role: 'USER', content: 'Giá eSIM Nhật?', createdAt: '' },
        assistantMessage: { id: 'a1', role: 'ASSISTANT', content: 'Từ 150.000đ.', createdAt: '' },
        sources: [],
      });
    });

    await typeText(input, 'Còn gói 7 ngày?');
    askSpy.mockResolvedValueOnce({
      userMessage: { id: 'u2', role: 'USER', content: 'Còn gói 7 ngày?', createdAt: '' },
      assistantMessage: { id: 'a2', role: 'ASSISTANT', content: 'Có gói 7 ngày.', createdAt: '' },
      sources: [],
    });
    await act(async () => {
      host.querySelector<HTMLButtonElement>('button[aria-label="Gửi câu hỏi"]')!.click();
    });
    expect(askSpy).toHaveBeenCalledTimes(2);
  });

  it('disables sending and renders QuotaIndicator when quota.blocked is true', async () => {
    quotaState.blocked = true;
    quotaState.seconds = 25;
    const createSpy = vi.spyOn(blueAiApi, 'createConversation');

    await act(async () => root.render(<RagMiniChat title="Mini" placeholder="Hỏi ngay" conversationTitle="Mini" />));
    const input = host.querySelector<HTMLInputElement>('input')!;
    await typeText(input, 'Blocked question');

    const sendBtn = host.querySelector<HTMLButtonElement>('button[aria-label="Gửi câu hỏi"]')!;
    expect(sendBtn.disabled).toBe(true);
    expect(host.querySelector('[role="status"]')?.textContent).toContain('25 giây');

    await act(async () => {
      input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
    });
    expect(createSpy).not.toHaveBeenCalled();
  });
});
