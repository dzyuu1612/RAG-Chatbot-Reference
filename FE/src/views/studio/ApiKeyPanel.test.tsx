// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { blueAiApi } from '../../models/api/blueAiApi';
import { ApiKeyPanel } from './ApiKeyPanel';

let host: HTMLDivElement;
let root: Root;

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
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

describe('ApiKeyPanel masked key security', () => {
  it('loads masked key by default, reveals on demand for clipboard copy without DOM exposure, and supports key rotation', async () => {
    const rawKey = 'blueai_live_secret_token_9876';
    const maskedKey = 'bai_pub_****9876';
    const rotatedKey = 'blueai_rotated_secret_token_4321';
    const rotatedMask = 'bai_pub_****4321';

    const getApiKey = vi.spyOn(blueAiApi, 'getStudioApiKey').mockImplementation(async (_botId, options) => {
      if (options?.masked === false) {
        return {
          requestsPerMinute: 30,
          defaultRequestsPerMinute: 30,
          published: true,
          apiKey: rawKey,
          apiKeyMasked: maskedKey,
          publishedRequestsPerMinute: 30,
        };
      }
      return {
        requestsPerMinute: 30,
        defaultRequestsPerMinute: 30,
        published: true,
        apiKey: maskedKey,
        apiKeyMasked: maskedKey,
        publishedRequestsPerMinute: 30,
      };
    });
    const rotateApiKey = vi.spyOn(blueAiApi, 'rotateStudioApiKey').mockResolvedValue({
      requestsPerMinute: 30,
      defaultRequestsPerMinute: 30,
      published: true,
      rotated: true,
      apiKey: rotatedKey,
      apiKeyMasked: rotatedMask,
      publishedRequestsPerMinute: 30,
    });
    const writeText = vi.fn().mockResolvedValue(undefined);
    Object.assign(navigator, { clipboard: { writeText } });

    await act(async () => {
      root.render(<ApiKeyPanel botId="bot-sec-1" releaseId="rel-1" onLimitChange={vi.fn()} />);
    });
    await flush();

    // Default load requests masked key and keeps raw key out of DOM
    expect(getApiKey).toHaveBeenCalledTimes(1);
    expect(getApiKey).toHaveBeenLastCalledWith('bot-sec-1');
    const keyInput = host.querySelector<HTMLInputElement>('input[aria-label="API key của bot"]')!;
    expect(keyInput.value).toBe(maskedKey);
    expect(host.innerHTML).not.toContain(rawKey);

    // Clicking "Sao chép API key" fetches ?masked=false on demand, copies raw key, and keeps input masked
    await act(async () => buttonByText('Sao chép API key').click());
    await flush();
    expect(getApiKey).toHaveBeenCalledTimes(2);
    expect(getApiKey).toHaveBeenLastCalledWith('bot-sec-1', { masked: false });
    expect(writeText).toHaveBeenCalledWith(rawKey);
    expect(keyInput.value).toBe(maskedKey);

    // Clicking "Xoay vòng key" rotates via POST .../rotate and shows the new key once
    await act(async () => buttonByText('Xoay vòng key').click());
    await flush();
    expect(rotateApiKey).toHaveBeenCalledWith('bot-sec-1');
    expect(keyInput.value).toBe(rotatedKey);
    expect(host.textContent).toContain('Đã xoay vòng API key');
  });
});
