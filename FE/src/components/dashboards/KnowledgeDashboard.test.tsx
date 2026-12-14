// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi, type DocumentResponse } from '../../api/blueAiApi';
import { useAppStore } from '../../store/useAppStore';
import { KnowledgeDashboard } from './KnowledgeDashboard';

vi.mock('../../store/useAppStore', () => ({ useAppStore: vi.fn() }));

function makeDoc(
  id: string,
  filename: string,
  status: DocumentResponse['status'],
  overrides: Partial<DocumentResponse> = {},
): DocumentResponse {
  return {
    id,
    originalFilename: filename,
    contentType: 'application/pdf',
    sizeBytes: 2048,
    requestedChunkSize: 1000,
    requestedChunkOverlap: 150,
    status,
    createdAt: '2026-12-01T00:00:00Z',
    ...overrides,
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
  vi.useRealTimers();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
}

function rowFor(filename: string): HTMLTableRowElement {
  const row = Array.from(host.querySelectorAll('tbody tr')).find(tr => tr.textContent?.includes(filename));
  if (!row) throw new Error(`Row not found: ${filename}`);
  return row as HTMLTableRowElement;
}

describe('KnowledgeDashboard', () => {
  it('renders failureReason beneath FAILED badge with rate-limit localization and original tooltip', async () => {
    const rateLimited = makeDoc('doc-rate', 'rate-limited.pdf', 'FAILED', {
      failureReason: 'Gemini Embedding API rate limit exceeded (HTTP 429)',
    });
    const otherFailed = makeDoc('doc-other', 'broken.pdf', 'FAILED', {
      failureReason: 'Corrupted PDF header',
    });
    const readyDoc = makeDoc('doc-ready', 'guide.pdf', 'READY', { producedChunkCount: 8 });

    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([rateLimited, otherFailed, readyDoc]);

    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();

    const rateRow = rowFor('rate-limited.pdf');
    const rateReason = rateRow.querySelector('p[title]');
    expect(rateReason).not.toBeNull();
    expect(rateReason?.textContent).toBe('Vượt giới hạn tốc độ Gemini Embedding — vui lòng bấm Thử lại hoặc tách nhỏ tệp.');
    expect(rateReason?.getAttribute('title')).toBe('Gemini Embedding API rate limit exceeded (HTTP 429)');
    expect(rateReason?.className).toContain('text-rose-600');

    const otherRow = rowFor('broken.pdf');
    const otherReason = otherRow.querySelector('p[title]');
    expect(otherReason?.textContent).toBe('Corrupted PDF header');
    expect(otherReason?.getAttribute('title')).toBe('Corrupted PDF header');

    const readyRow = rowFor('guide.pdf');
    expect(readyRow.querySelector('p[title]')).toBeNull();
    expect(readyRow.querySelector('button[aria-label^="Thử lại"]')).toBeNull();
  });

  it('retries a FAILED document with per-row busy guard, toast feedback, and list refresh', async () => {
    const failedDoc = makeDoc('doc-1', 'retry-me.pdf', 'FAILED', { failureReason: 'Rate limit exceeded' });
    const pendingDoc = makeDoc('doc-1', 'retry-me.pdf', 'PENDING_CHUNKING');
    const listSpy = vi.spyOn(blueAiApi, 'listDocuments')
      .mockResolvedValueOnce([failedDoc])
      .mockResolvedValueOnce([pendingDoc]);

    let resolveRetry!: (doc: DocumentResponse) => void;
    const retrySpy = vi.spyOn(blueAiApi, 'retryDocument').mockImplementation(
      () => new Promise(resolve => { resolveRetry = resolve; }),
    );

    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();

    const retryButton = rowFor('retry-me.pdf').querySelector<HTMLButtonElement>('button[aria-label="Thử lại tài liệu retry-me.pdf"]')!;
    const deleteButton = rowFor('retry-me.pdf').querySelector<HTMLButtonElement>('button[aria-label="Xóa tài liệu retry-me.pdf"]')!;
    expect(retryButton).not.toBeNull();
    expect(retryButton.disabled).toBe(false);

    await act(async () => {
      retryButton.click();
    });

    expect(retrySpy).toHaveBeenCalledWith('doc-1');
    expect(retryButton.disabled).toBe(true);
    expect(deleteButton.disabled).toBe(true);

    // Second click while busy should not issue another request.
    await act(async () => {
      retryButton.click();
    });
    expect(retrySpy).toHaveBeenCalledTimes(1);

    await act(async () => {
      resolveRetry(pendingDoc);
    });
    await flush();

    expect(showToast).toHaveBeenCalledWith('Đã đưa tài liệu vào hàng đợi xử lý lại.', 'success');
    expect(listSpy).toHaveBeenCalledTimes(2);
    expect(rowFor('retry-me.pdf').textContent).toContain('PENDING_CHUNKING');
  });

  it('shows warning toast and clears busy state when retry fails', async () => {
    const failedDoc = makeDoc('doc-2', 'fail-retry.pdf', 'FAILED', { failureReason: 'Upstream 500' });
    vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([failedDoc]);
    vi.spyOn(blueAiApi, 'retryDocument').mockRejectedValue(new Error('Không thể đưa tài liệu vào hàng đợi'));

    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();

    const retryButton = rowFor('fail-retry.pdf').querySelector<HTMLButtonElement>('button[aria-label="Thử lại tài liệu fail-retry.pdf"]')!;
    await act(async () => {
      retryButton.click();
    });
    await flush();

    expect(showToast).toHaveBeenCalledWith('Không thể đưa tài liệu vào hàng đợi', 'warning');
    expect(retryButton.disabled).toBe(false);
  });

  it('silently polls every 5s while PROCESSING or PENDING_CHUNKING and stops when READY or unmounted', async () => {
    vi.useFakeTimers();
    const processingDoc = makeDoc('doc-3', 'indexing.pdf', 'PROCESSING');
    const readyDoc = makeDoc('doc-3', 'indexing.pdf', 'READY', { producedChunkCount: 15 });

    const listSpy = vi.spyOn(blueAiApi, 'listDocuments')
      .mockResolvedValueOnce([processingDoc])
      .mockResolvedValueOnce([readyDoc]);

    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();
    expect(listSpy).toHaveBeenCalledTimes(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(4_999);
    });
    expect(listSpy).toHaveBeenCalledTimes(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1);
    });
    // Silent refresh should not flash the loading placeholder while updating.
    expect(host.textContent).not.toContain('Đang tải dữ liệu…');
    expect(listSpy).toHaveBeenCalledTimes(2);
    expect(rowFor('indexing.pdf').textContent).toContain('READY');

    // Once settled to READY, interval is cleared and no further polls run.
    await act(async () => {
      await vi.advanceTimersByTimeAsync(15_000);
    });
    expect(listSpy).toHaveBeenCalledTimes(2);
    expect(vi.getTimerCount()).toBe(0);

    // Unmount also tears down active polling interval cleanly.
    listSpy.mockResolvedValue([makeDoc('doc-4', 'queued.pdf', 'PENDING_CHUNKING')]);
    await act(async () => root.unmount());
    root = createRoot(host);
    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();
    expect(listSpy).toHaveBeenCalledTimes(3);
    expect(vi.getTimerCount()).toBe(1);

    await act(async () => root.unmount());
    expect(vi.getTimerCount()).toBe(0);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10_000);
    });
    expect(listSpy).toHaveBeenCalledTimes(3);
  });

  it('prevents concurrent duplicate document uploads with inFlightRef mutex and resets in finally', async () => {
    let resolveUpload!: (doc: DocumentResponse) => void;
    const pendingDoc = makeDoc('doc-up', 'policy.pdf', 'PENDING_CHUNKING');
    const listSpy = vi.spyOn(blueAiApi, 'listDocuments').mockResolvedValue([]);
    const uploadSpy = vi.spyOn(blueAiApi, 'uploadDocument').mockImplementationOnce(
      () => new Promise(resolve => { resolveUpload = resolve; }),
    );

    await act(async () => root.render(<KnowledgeDashboard />));
    await flush();

    const fileInput = host.querySelector<HTMLInputElement>('input[type="file"]')!;
    const uploadButton = Array.from(host.querySelectorAll('button')).find(btn => btn.textContent?.includes('Tải tài liệu'))!;
    const file = new File(['hello'], 'policy.pdf', { type: 'application/pdf' });
    Object.defineProperty(fileInput, 'files', { configurable: true, value: [file] });

    await act(async () => {
      fileInput.dispatchEvent(new Event('change', { bubbles: true }));
      fileInput.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(uploadSpy).toHaveBeenCalledTimes(1);
    expect(uploadButton.disabled).toBe(true);

    await act(async () => {
      resolveUpload(pendingDoc);
    });
    await flush();
    expect(uploadButton.disabled).toBe(false);
    expect(listSpy).toHaveBeenCalledTimes(2);

    // Unlocks even after upload failure
    uploadSpy.mockRejectedValueOnce(new Error('Upload error'));
    await act(async () => {
      fileInput.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await flush();
    expect(uploadSpy).toHaveBeenCalledTimes(2);
    expect(uploadButton.disabled).toBe(false);
    expect(showToast).toHaveBeenCalledWith('Upload error', 'warning');
  });
});
