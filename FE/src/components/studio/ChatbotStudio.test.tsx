// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi, BlueAiApiError, type DocumentResponse, type StudioBotConfiguration } from '../../api/blueAiApi';
import { useAppStore } from '../../store/useAppStore';
import { ChatbotStudio } from './ChatbotStudio';

vi.mock('../../store/useAppStore', () => ({ useAppStore: vi.fn() }));
vi.mock('./ApiKeyPanel', () => ({
  ApiKeyPanel: ({ botId, onLimitChange }: { botId: string; onLimitChange?: (limit: number) => void }) => (
    <button type="button" data-testid={`change-rate-${botId}`} onClick={() => onLimitChange?.(120)}>
      Change API rate
    </button>
  ),
}));

function makeBot(id: string, name: string, status: 'DRAFT' | 'PUBLISHED' = 'PUBLISHED', widgetDocumentIds: string[] = []): StudioBotConfiguration {
  return {
    bot: {
      id,
      name,
      description: 'Desc',
      locale: 'vi-VN',
      timezone: 'Asia/Ho_Chi_Minh',
      blueAiCoreEnabled: true,
      dialogEnabled: true,
      widgetDocumentIds,
      customInstructions: '',
      status,
      publicKey: `pk-${id}`,
      draftRevision: 2,
      publishedReleaseId: status === 'PUBLISHED' ? `rel-${id}` : undefined,
      updatedAt: '2026-12-01T00:00:00Z',
      active: false,
    },
    intents: [{ name: 'greeting', description: '', examples: ['xin chao', 'hello'] }],
    entities: [],
    dialogNodes: [
      {
        name: 'Welcome',
        type: 'WELCOME',
        matchIntent: '',
        matchEntityName: '',
        matchEntityValue: '',
        requiredEntityName: '',
        responseText: 'Xin chào',
        missingEntityPrompt: '',
        nextStep: 'WAIT_FOR_REPLY',
        priority: 0,
      },
      {
        name: 'Fallback',
        type: 'FALLBACK',
        matchIntent: '',
        matchEntityName: '',
        matchEntityValue: '',
        requiredEntityName: '',
        responseText: 'Chưa hiểu',
        missingEntityPrompt: '',
        nextStep: 'WAIT_FOR_REPLY',
        priority: 999,
      },
    ],
    customization: {},
  };
}

function makeDoc(id: string, filename: string, status: DocumentResponse['status'] = 'READY'): DocumentResponse {
  return {
    id,
    originalFilename: filename,
    contentType: 'application/pdf',
    sizeBytes: 100,
    requestedChunkSize: 1000,
    requestedChunkOverlap: 150,
    status,
    createdAt: '2026-12-01T00:00:00Z',
  };
}

let host: HTMLDivElement;
let root: Root;
const showToast = vi.fn();

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  showToast.mockReset();
  vi.mocked(useAppStore).mockReturnValue({ showToast } as unknown as ReturnType<typeof useAppStore>);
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

function buttonByText(text: string): HTMLButtonElement {
  const match = Array.from(host.querySelectorAll('button')).find(btn => btn.textContent?.includes(text));
  if (!match) throw new Error(`Button not found: ${text}`);
  return match;
}

describe('ChatbotStudio behavior', () => {
  it('saves bot configuration before API key settings and avoids partial API key writes on conflict', async () => {
    const bot1 = makeBot('bot-1', 'Bot One');
    const calls: string[] = [];
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockResolvedValue(bot1);
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);
    const saveConfig = vi.spyOn(blueAiApi, 'saveStudioBotConfiguration').mockImplementation(async () => {
      calls.push('config');
      throw new BlueAiApiError('Revision conflict', 409, 'REVISION_CONFLICT');
    });
    const saveApiKey = vi.spyOn(blueAiApi, 'saveStudioApiKeySettings').mockImplementation(async () => {
      calls.push('apikey');
      return { requestsPerMinute: 120, defaultRequestsPerMinute: 60, published: true };
    });

    await act(async () => root.render(<ChatbotStudio />));
    await flush();

    await act(async () => host.querySelector<HTMLButtonElement>('[data-testid="change-rate-bot-1"]')!.click());
    await act(async () => buttonByText('Lưu nháp').click());
    await flush();

    expect(calls).toEqual(['config']);
    expect(saveConfig).toHaveBeenCalledOnce();
    expect(saveApiKey).not.toHaveBeenCalled();
    expect(host.textContent).toContain('Revision conflict');

    // When config save succeeds, config is saved before API key settings.
    calls.length = 0;
    saveConfig.mockImplementationOnce(async () => {
      calls.push('config');
      return { ...bot1, bot: { ...bot1.bot, draftRevision: 3 } };
    });
    await act(async () => buttonByText('Lưu nháp').click());
    await flush();
    expect(calls).toEqual(['config', 'apikey']);
  });

  it('requires publishing before activating when draft has unsaved dirty changes', async () => {
    const bot1 = makeBot('bot-1', 'Bot One', 'PUBLISHED');
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockResolvedValue(bot1);
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);
    const saveConfig = vi.spyOn(blueAiApi, 'saveStudioBotConfiguration').mockResolvedValue(bot1);
    const activateBot = vi.spyOn(blueAiApi, 'activateStudioBot').mockResolvedValue(bot1);

    await act(async () => root.render(<ChatbotStudio />));
    await flush();

    await act(async () => host.querySelector<HTMLButtonElement>('[data-testid="change-rate-bot-1"]')!.click());
    await act(async () => buttonByText('Áp dụng cho Hỏi BlueAI').click());
    await flush();

    expect(saveConfig).not.toHaveBeenCalled();
    expect(activateBot).not.toHaveBeenCalled();
    expect(host.textContent).toContain('Phát hành');
  });

  it('refreshes READY documents when switching bots', async () => {
    const bot1 = makeBot('bot-1', 'Bot One');
    const bot2 = makeBot('bot-2', 'Bot Two');
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot, bot2.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockImplementation(async id => (id === 'bot-2' ? bot2 : bot1));
    const listDocs = vi.spyOn(blueAiApi, 'listDocuments')
      .mockResolvedValueOnce([makeDoc('d1', 'first-ready.pdf', 'READY')])
      .mockResolvedValueOnce([makeDoc('d2', 'refreshed-ready.pdf', 'READY')]);

    await act(async () => root.render(<ChatbotStudio />));
    await flush();
    expect(host.textContent).toContain('first-ready.pdf');

    const select = host.querySelector<HTMLSelectElement>('select[aria-label="Chọn cấu hình BlueAI"]')!;
    await act(async () => {
      select.value = 'bot-2';
      select.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await flush();

    expect(listDocs).toHaveBeenCalledTimes(2);
    expect(host.textContent).toContain('refreshed-ready.pdf');
    expect(host.textContent).not.toContain('first-ready.pdf');
  });

  it('guides user to BlueAI chính tab when publish fails with WIDGET_DOCUMENT_UNAVAILABLE', async () => {
    const bot1 = makeBot('bot-1', 'Bot One', 'DRAFT', ['deleted-doc']);
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockResolvedValue(bot1);
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);
    vi.spyOn(blueAiApi, 'publishStudioBot').mockRejectedValueOnce(
      new BlueAiApiError('Tài liệu widget không còn khả dụng.', 400, 'WIDGET_DOCUMENT_UNAVAILABLE'),
    );

    await act(async () => root.render(<ChatbotStudio />));
    await flush();

    // Switch to intents tab first, then click Phát hành.
    await act(async () => buttonByText('Mục đích (intent)').click());
    expect(host.textContent).toContain('Intent đang chọn');

    await act(async () => buttonByText('Phát hành').click());
    await flush();

    expect(host.textContent).toContain('BlueAI chính');
    expect(host.textContent).toContain('Bỏ tài liệu không còn khả dụng');
  });

  it('renders the 6th Studio Nhật ký & CSKH tab with metrics, filters, language badges, and transcript inspection', async () => {
    const bot1 = makeBot('bot-1', 'eSIM Support Bot');
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockResolvedValue(bot1);
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);
    vi.spyOn(blueAiApi, 'listBotSessions').mockResolvedValue([
      {
        sessionId: 'sess-ok',
        releaseId: 'rel-1',
        replyLanguage: 'ja-JP',
        turnCount: 2,
        fallbackCount: 0,
        positiveFeedbackCount: 1,
        negativeFeedbackCount: 0,
        lastUserMessage: '日本7日間のeSIMプランは？',
        createdAt: '2026-12-05T09:00:00Z',
        updatedAt: '2026-12-05T09:05:00Z',
        expiresAt: '2026-12-05T11:00:00Z',
      },
      {
        sessionId: 'sess-fb',
        releaseId: 'rel-1',
        replyLanguage: 'ar-SA',
        turnCount: 1,
        fallbackCount: 1,
        positiveFeedbackCount: 0,
        negativeFeedbackCount: 1,
        lastUserMessage: 'باقة كوبا 90 يوم',
        createdAt: '2026-12-05T08:00:00Z',
        updatedAt: '2026-12-05T08:01:00Z',
        expiresAt: '2026-12-05T10:00:00Z',
      },
    ]);
    const getDetail = vi.spyOn(blueAiApi, 'getBotSessionDetail').mockImplementation(async (_botId, sessionId) => ({
      sessionId,
      releaseId: 'rel-1',
      replyLanguage: sessionId === 'sess-fb' ? 'ar-SA' : 'ja-JP',
      turnCount: 1,
      fallbackCount: sessionId === 'sess-fb' ? 1 : 0,
      positiveFeedbackCount: sessionId === 'sess-fb' ? 0 : 1,
      negativeFeedbackCount: sessionId === 'sess-fb' ? 1 : 0,
      createdAt: '2026-12-05T08:00:00Z',
      updatedAt: '2026-12-05T09:05:00Z',
      expiresAt: '2026-12-05T11:00:00Z',
      turns: [
        {
          requestId: `req-${sessionId}`,
          userMessage: sessionId === 'sess-fb' ? 'باقة كوبا 90 يوم' : '日本7日間のeSIMプランは？',
          assistantMessage: sessionId === 'sess-fb' ? 'Xin lỗi, chưa có gói phù hợp.' : 'Gợi ý BLU-ESIM-JP-7D-3072-1234ABCD.',
          fallback: sessionId === 'sess-fb',
          answerStatus: sessionId === 'sess-fb' ? 'SAFE_FALLBACK' : 'ANSWERED',
          feedback: sessionId === 'sess-fb' ? 'down' : 'up',
          createdAt: '2026-12-05T09:05:00Z',
        },
      ],
    }));

    await act(async () => root.render(<ChatbotStudio />));
    await flush();

    await act(async () => buttonByText('Nhật ký & CSKH').click());
    await flush();

    expect(host.textContent).toContain('Phiên gần đây');
    expect(host.textContent).toContain('Lượt Fallback');
    expect(host.textContent).toContain('ja-JP');
    expect(host.textContent).toContain('ar-SA');
    expect(host.textContent).toContain('BLU-ESIM-JP-7D-3072-1234ABCD');
    expect(getDetail).toHaveBeenCalledWith('bot-1', 'sess-ok');

    // Filter by Có Fallback
    await act(async () => buttonByText('Có Fallback').click());
    await flush();
    expect(getDetail).toHaveBeenCalledWith('bot-1', 'sess-fb');
    expect(host.textContent).toContain('Xin lỗi, chưa có gói phù hợp.');
    expect(host.textContent).not.toContain('日本7日間のeSIMプランは？');

    // Filter by Đánh giá chưa tốt
    await act(async () => buttonByText('Đánh giá chưa tốt').click());
    await flush();
    expect(host.textContent).toContain('👎 Chưa tốt');

    // Back to Tất cả
    await act(async () => buttonByText('Tất cả').click());
    await flush();
    expect(host.textContent).toContain('日本7日間のeSIMプランは？');
  });

  it('updates live embed snippet with data-lang and data-position and shows Zalo/Telegram and CORS guidance', async () => {
    const bot1 = makeBot('bot-1', 'eSIM Bot');
    vi.spyOn(blueAiApi, 'listStudioBots').mockResolvedValue([bot1.bot]);
    vi.spyOn(blueAiApi, 'getStudioBot').mockResolvedValue(bot1);
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);

    await act(async () => root.render(<ChatbotStudio />));
    await flush();

    await act(async () => buttonByText('Tích hợp').click());
    await flush();

    const langSelect = host.querySelector<HTMLSelectElement>('select[aria-label="Ngôn ngữ widget (data-lang)"]')!;
    // auto + 18 language presets = 19 options
    expect(langSelect.options).toHaveLength(19);

    const snippetEl = host.querySelector('[data-testid="widget-embed-snippet"]')!;
    expect(snippetEl.textContent).toContain('data-position="right"');
    expect(snippetEl.textContent).not.toContain('data-lang=');

    await act(async () => {
      langSelect.value = 'ar-SA';
      langSelect.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await act(async () => buttonByText('Góc trái (left)').click());

    expect(snippetEl.textContent).toContain('data-lang="ar-SA"');
    expect(snippetEl.textContent).toContain('data-position="left"');
    expect(host.textContent).toContain('vietnam.travel/esim/');
    expect(host.textContent).toContain('APP_WIDGET_ALLOWED_ORIGINS');
    expect(host.textContent).toContain('Zalo OA / Telegram API');
  });
});
