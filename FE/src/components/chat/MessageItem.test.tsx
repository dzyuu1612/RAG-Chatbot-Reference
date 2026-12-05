// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi } from '../../api/blueAiApi';
import { useAppStore } from '../../store/useAppStore';
import { MessageItem } from './MessageItem';

vi.mock('../../store/useAppStore', () => ({ useAppStore: vi.fn() }));

let host: HTMLDivElement;
let root: Root;
const copyMock = vi.fn().mockResolvedValue(undefined);
const showToastMock = vi.fn();
const sendMessageMock = vi.fn();

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  copyMock.mockClear();
  showToastMock.mockReset();
  sendMessageMock.mockReset();
  Object.defineProperty(navigator, 'clipboard', {
    configurable: true,
    value: { writeText: copyMock },
  });
  vi.mocked(useAppStore).mockReturnValue({
    showToast: showToastMock,
    sendMessage: sendMessageMock,
    sessions: [],
  } as unknown as ReturnType<typeof useAppStore>);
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

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
}

describe('MessageItem CSAT feedback, safe links, and SKU copy chips', () => {
  it('initializes feedback from message.feedback and toggles cleanly in standalone mode without store', async () => {
    const apiSpy = vi.spyOn(blueAiApi, 'submitMessageFeedback').mockResolvedValue({
      id: 'm1',
      role: 'ASSISTANT',
      content: 'ok',
      createdAt: '2026-12-05T10:00:00Z',
    });

    await act(async () => root.render(
      <MessageItem
        message={{
          id: 'm1',
          sender: 'assistant',
          content: 'Gói eSIM Nhật Bản 7 ngày.',
          timestamp: '10:00',
          feedback: 'up',
        }}
      />,
    ));

    const upButton = host.querySelector<HTMLButtonElement>('button[title="Hữu ích"]')!;
    const downButton = host.querySelector<HTMLButtonElement>('button[title="Chưa đúng"]')!;
    expect(upButton.getAttribute('aria-pressed')).toBe('true');
    expect(downButton.getAttribute('aria-pressed')).toBe('false');

    // Toggle off
    await act(async () => upButton.click());
    expect(upButton.getAttribute('aria-pressed')).toBe('false');
    expect(apiSpy).not.toHaveBeenCalled();

    // Switch to down
    await act(async () => downButton.click());
    expect(downButton.getAttribute('aria-pressed')).toBe('true');
    expect(showToastMock).toHaveBeenCalledWith('Đã ghi nhận phản hồi để cải thiện', 'info');
  });

  it('persists feedback via store submitMessageFeedback and reverts on failure', async () => {
    const submitFeedback = vi.fn().mockResolvedValueOnce(true).mockResolvedValueOnce(false);
    vi.mocked(useAppStore).mockReturnValue({
      showToast: showToastMock,
      sendMessage: sendMessageMock,
      submitMessageFeedback: submitFeedback,
      sessions: [
        {
          id: 'conv-1',
          conversationId: 'conv-1',
          title: 'CSKH',
          role: 'employee',
          category: 'today',
          updatedAt: '',
          messages: [{ id: 'm2', sender: 'assistant', content: 'Trả lời', timestamp: '10:01' }],
        },
      ],
    } as unknown as ReturnType<typeof useAppStore>);

    await act(async () => root.render(
      <MessageItem
        conversationId="conv-1"
        message={{
          id: 'm2',
          sender: 'assistant',
          content: 'Trả lời tư vấn eSIM.',
          timestamp: '10:01',
        }}
      />,
    ));

    const upButton = host.querySelector<HTMLButtonElement>('button[title="Hữu ích"]')!;
    const downButton = host.querySelector<HTMLButtonElement>('button[title="Chưa đúng"]')!;

    await act(async () => upButton.click());
    await flush();
    expect(submitFeedback).toHaveBeenNthCalledWith(1, 'conv-1', 'm2', 'up');
    expect(upButton.getAttribute('aria-pressed')).toBe('true');

    // Second click returns false -> reverts back to 'up'
    await act(async () => downButton.click());
    await flush();
    expect(submitFeedback).toHaveBeenNthCalledWith(2, 'conv-1', 'm2', 'down');
    expect(upButton.getAttribute('aria-pressed')).toBe('true');
    expect(downButton.getAttribute('aria-pressed')).toBe('false');
  });

  it('renders https:// links safely clickable with rel="noopener noreferrer" and keeps unsafe links inert', async () => {
    const content = 'Xem thêm tại https://vietnam.travel/esim/. Tránh http://insecure.example hoặc javascript:alert(1).';
    await act(async () => root.render(
      <MessageItem
        message={{
          id: 'm3',
          sender: 'assistant',
          content,
          timestamp: '10:02',
        }}
      />,
    ));

    const links = Array.from(host.querySelectorAll('a'));
    expect(links).toHaveLength(1);
    expect(links[0].getAttribute('href')).toBe('https://vietnam.travel/esim/');
    expect(links[0].getAttribute('target')).toBe('_blank');
    expect(links[0].getAttribute('rel')).toBe('noopener noreferrer');
    expect(host.textContent).toContain('Xem thêm tại https://vietnam.travel/esim/.');
    expect(host.innerHTML).not.toContain('href="javascript:');
  });

  it('keeps RTL BiDi isolation intact when https:// links and SKUs appear in Arabic replies', async () => {
    const rtlContent = 'تفضل بزيارة https://blueconnect.vn/esim?plan=jp للباقة BLU-ESIM-04-SOUTH -7D-3072-5A665956.';
    await act(async () => root.render(
      <MessageItem
        message={{
          id: 'm4',
          sender: 'assistant',
          content: rtlContent,
          timestamp: '10:03',
        }}
      />,
    ));

    const body = host.querySelector('.bidi-plaintext.whitespace-pre-wrap.text-slate-800')!;
    expect(body.getAttribute('dir')).toBe('auto');
    expect(body.textContent).toBe(rtlContent);
    const link = body.querySelector('bdi[dir="ltr"] a')!;
    expect(link.getAttribute('href')).toBe('https://blueconnect.vn/esim?plan=jp');
    expect(link.getAttribute('rel')).toBe('noopener noreferrer');

    const skuButton = host.querySelector<HTMLButtonElement>('button[aria-label="Sao chép mã SKU BLU-ESIM-04-SOUTH-7D-3072-5A665956"]')!;
    expect(skuButton).not.toBeNull();
    await act(async () => skuButton.click());
    expect(copyMock).toHaveBeenCalledWith('BLU-ESIM-04-SOUTH-7D-3072-5A665956');
  });

  it('renders deduplicated 1-click Copy chips for BLU-ESIM-* SKUs and copies on click', async () => {
    await act(async () => root.render(
      <MessageItem
        message={{
          id: 'm5',
          sender: 'assistant',
          content: 'Gợi ý gói BLU-ESIM-JP-7D-UNL-1234ABCD và BLU-ESIM-JP-15D-10240-ABCD5678 (lặp lại BLU-ESIM-JP-7D-UNL-1234ABCD).',
          timestamp: '10:04',
        }}
      />,
    ));

    const skuButtons = Array.from(host.querySelectorAll<HTMLButtonElement>('[aria-label="Sao chép nhanh mã SKU"] button'));
    expect(skuButtons).toHaveLength(2);
    expect(skuButtons.map(btn => btn.getAttribute('aria-label'))).toEqual([
      'Sao chép mã SKU BLU-ESIM-JP-7D-UNL-1234ABCD',
      'Sao chép mã SKU BLU-ESIM-JP-15D-10240-ABCD5678',
    ]);

    await act(async () => skuButtons[1].click());
    expect(copyMock).toHaveBeenCalledWith('BLU-ESIM-JP-15D-10240-ABCD5678');
    expect(skuButtons[1].textContent).toContain('Đã chép');
  });
});
