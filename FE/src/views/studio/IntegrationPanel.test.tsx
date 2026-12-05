// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { StudioBotConfiguration } from '../../models/api/blueAiApi';
import type { HubCoreApi } from '../../models/hubcore/hubCoreApi';
import { IntegrationPanel } from './IntegrationPanel';

let host: HTMLDivElement;
let root: Root;

const stubHubCoreApi: HubCoreApi = {
  getHubCoreConfig: vi.fn().mockResolvedValue({
    botId: 'bot-int-1',
    enabled: false,
    hubCoreUrl: '',
    apiKeyConfigured: false,
    apiKeyHint: '',
    authHeaderName: 'X-Api-Key',
    endpointPath: '/api/v1/context',
    allowedScopes: [],
    allowedFields: [],
    blockedFields: [],
    maxRecords: 10,
    timeoutMs: 3000,
    updatedAt: '2026-12-05T00:00:00Z',
  }),
  saveHubCoreConfig: vi.fn(),
  testHubCorePreview: vi.fn(),
};

function makeConfig(overrides: Partial<StudioBotConfiguration['bot']> = {}): StudioBotConfiguration {
  return {
    bot: {
      id: 'bot-int-1',
      name: 'Integration Bot',
      description: 'Demo',
      locale: 'vi-VN',
      timezone: 'Asia/Ho_Chi_Minh',
      status: 'PUBLISHED',
      publicKey: 'pk-int-1',
      draftRevision: 1,
      publishedReleaseId: 'rel-1',
      updatedAt: '2026-12-05T00:00:00Z',
      ...overrides,
    },
    intents: [],
    entities: [],
    dialogNodes: [],
  };
}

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

describe('IntegrationPanel per-bot origin & widget quota controls', () => {
  it('edits allowedOrigins, widgetRpm, and widgetRpd via optional onBotChange without wildcard recommendation', async () => {
    const onBotChange = vi.fn();
    await act(async () => {
      root.render(
        <IntegrationPanel
          configuration={makeConfig()}
          hubCoreApi={stubHubCoreApi}
          onBotChange={onBotChange}
        />,
      );
    });
    await flush();

    const originsInput = host.querySelector<HTMLTextAreaElement>(
      'textarea[aria-label="Danh sách miền được phép nhúng widget"]',
    )!;
    expect(originsInput.placeholder).toContain('https://congty.com, https://*.congty.com');
    expect(originsInput.placeholder).not.toBe('*');

    await act(async () => {
      const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!;
      setter.call(originsInput, 'https://shop.vn, https://*.shop.vn');
      originsInput.dispatchEvent(new Event('input', { bubbles: true }));
      originsInput.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(onBotChange).toHaveBeenLastCalledWith(
      expect.objectContaining({ allowedOrigins: 'https://shop.vn, https://*.shop.vn' }),
    );

    const rpmInput = host.querySelector<HTMLInputElement>(
      'input[aria-label="Giới hạn tin nhắn widget mỗi phút"]',
    )!;
    await act(async () => {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      setter.call(rpmInput, '45');
      rpmInput.dispatchEvent(new Event('input', { bubbles: true }));
      rpmInput.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(onBotChange).toHaveBeenLastCalledWith(expect.objectContaining({ widgetRpm: 45 }));

    const rpdInput = host.querySelector<HTMLInputElement>(
      'input[aria-label="Giới hạn tin nhắn widget mỗi ngày"]',
    )!;
    await act(async () => {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      setter.call(rpdInput, '1500');
      rpdInput.dispatchEvent(new Event('input', { bubbles: true }));
      rpdInput.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(onBotChange).toHaveBeenLastCalledWith(expect.objectContaining({ widgetRpd: 1500 }));
  });
});
