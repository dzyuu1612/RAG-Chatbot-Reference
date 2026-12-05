// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { StudioBotConfiguration } from '../../models/api/blueAiApi';
import type { HubCoreApi } from '../../models/hubcore/hubCoreApi';
import type { HubCoreConfigView, HubCoreTestPreviewResponse } from '../../models/hubcore/hubCoreTypes';
import { IntegrationPanel } from '../studio/IntegrationPanel';
import { HubCoreConnectorView } from './HubCoreConnectorView';

function makeSavedConfig(overrides: Partial<HubCoreConfigView> = {}): HubCoreConfigView {
  return {
    botId: 'bot-99',
    enabled: true,
    hubCoreUrl: 'https://hubcore.company.vn',
    apiKeyConfigured: true,
    apiKeyHint: '7a8b',
    authHeaderName: 'X-Api-Key',
    endpointPath: '/api/v1/context',
    allowedScopes: ['products', 'pricing'],
    allowedFields: ['sku', 'name', 'publicPrice'],
    blockedFields: ['costPrice', 'internalMargin', 'secret'],
    maxRecords: 15,
    timeoutMs: 5000,
    updatedAt: '2026-12-04T12:00:00Z',
    ...overrides,
  };
}

let host: HTMLDivElement;
let root: Root;

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
}

function setInputValue(element: HTMLInputElement | HTMLTextAreaElement, value: string) {
  const prototype =
    element instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  const descriptor = Object.getOwnPropertyDescriptor(prototype, 'value');
  descriptor?.set?.call(element, value);
  element.dispatchEvent(new Event('input', { bubbles: true }));
  element.dispatchEvent(new Event('change', { bubbles: true }));
}

function buttonByText(text: string): HTMLButtonElement {
  const match = Array.from(host.querySelectorAll('button')).find(btn => btn.textContent?.includes(text));
  if (!match) throw new Error(`Button not found: ${text}`);
  return match;
}

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('HubCoreConnectorView & IntegrationPanel', () => {
  it('renders masked API key badge, updates governance scopes/fields, saves config without echoing raw key, and renders filtered preview table + JSON', async () => {
    const initial = makeSavedConfig();
    const previewResponse: HubCoreTestPreviewResponse = {
      reachable: true,
      statusCode: 200,
      latencyMs: 134,
      totalRawRecords: 48,
      returnedRecords: 2,
      strippedFields: ['costPrice', 'internalMargin'],
      filteredDataPreview: [
        { sku: 'ESIM-JP-7D', name: 'eSIM Nhật 7 ngày', publicPrice: 195000 },
        { sku: 'ESIM-KR-5D', name: 'eSIM Hàn 5 ngày', publicPrice: 165000 },
      ],
      message: 'Đã lấy và lọc 2 bản ghi mẫu thành công.',
    };

    const api: HubCoreApi = {
      getHubCoreConfig: vi.fn().mockResolvedValue(initial),
      saveHubCoreConfig: vi.fn().mockImplementation(async (_botId, payload) => ({
        ...initial,
        hubCoreUrl: payload.hubCoreUrl,
        authHeaderName: payload.authHeaderName,
        endpointPath: payload.endpointPath,
        allowedScopes: payload.allowedScopes,
        allowedFields: payload.allowedFields,
        blockedFields: payload.blockedFields,
        maxRecords: payload.maxRecords,
        timeoutMs: payload.timeoutMs,
        apiKeyConfigured: payload.clearApiKey ? false : true,
        apiKeyHint: payload.apiKey ? '••••c9d0' : initial.apiKeyHint,
      })),
      testHubCorePreview: vi.fn().mockResolvedValue(previewResponse),
    };

    await act(async () => {
      root.render(<HubCoreConnectorView botId="bot-99" botName="Trợ lý Bán hàng" isPublished api={api} />);
    });
    await flush();

    // Masked hint is formatted with bullets, raw password input stays empty
    const keyBadge = host.querySelector('[data-testid="hubcore-saved-key-badge"]')!;
    expect(keyBadge.textContent).toContain('Đã lưu khoá: ••••7a8b');
    const apiKeyInput = host.querySelector<HTMLInputElement>('#hubcore-apikey-bot-99')!;
    expect(apiKeyInput.value).toBe('');

    // Toggle inventory scope, enter new key, change authHeaderName to Authorization
    const inventoryCheckbox = Array.from(host.querySelectorAll<HTMLInputElement>('input[type="checkbox"]'))
      .find(cb => cb.parentElement?.textContent?.includes('Tồn kho (inventory)'))!;
    expect(inventoryCheckbox.checked).toBe(false);

    await act(async () => {
      inventoryCheckbox.click();
      setInputValue(apiKeyInput, 'hc_super_secret_c9d0');
      const authSelect = host.querySelector<HTMLSelectElement>('#hubcore-auth-header-bot-99')!;
      authSelect.value = 'Authorization';
      authSelect.dispatchEvent(new Event('change', { bubbles: true }));
    });

    await act(async () => {
      buttonByText('Lưu cấu hình HubCore').click();
    });
    await flush();

    expect(api.saveHubCoreConfig).toHaveBeenCalledWith('bot-99', expect.objectContaining({
      authHeaderName: 'Authorization',
      apiKey: 'hc_super_secret_c9d0',
      allowedScopes: ['products', 'pricing', 'inventory'],
    }));
    // Raw secret is never echoed after save
    expect(apiKeyInput.value).toBe('');
    expect(host.textContent).not.toContain('hc_super_secret_c9d0');
    expect(host.querySelector('[data-testid="hubcore-saved-key-badge"]')!.textContent).toContain('••••c9d0');

    // Run Test Connection & Filtered Data Preview
    const queryInput = host.querySelector<HTMLInputElement>('#hubcore-sample-query-bot-99')!;
    await act(async () => {
      setInputValue(queryInput, 'eSIM Nhật');
    });
    await act(async () => {
      buttonByText('Kiểm tra kết nối & Xem trước dữ liệu lọc').click();
    });
    await flush();

    expect(api.testHubCorePreview).toHaveBeenCalledWith('bot-99', expect.objectContaining({
      sampleQuery: 'eSIM Nhật',
    }));
    const previewCard = host.querySelector('[data-testid="hubcore-preview-result"]')!;
    expect(previewCard.textContent).toContain('HTTP 200');
    expect(previewCard.textContent).toContain('134 ms');
    expect(previewCard.textContent).toContain('ESIM-JP-7D');
    expect(host.querySelector('[data-testid="stripped-field-costPrice"]')).toBeTruthy();
    expect(host.querySelector('[data-testid="stripped-field-internalMargin"]')).toBeTruthy();

    // Switch preview to JSON mode
    await act(async () => {
      buttonByText('JSON').click();
    });
    expect(previewCard.querySelector('pre')?.textContent).toContain('"sku": "ESIM-JP-7D"');
  });

  it('integrates cleanly inside Studio IntegrationPanel without exposing HubCore URL or API Key in widget snippet', async () => {
    const botConfig: StudioBotConfiguration = {
      bot: {
        id: 'bot-embed',
        name: 'Bot Website',
        description: '',
        locale: 'vi-VN',
        timezone: 'Asia/Ho_Chi_Minh',
        status: 'PUBLISHED',
        publicKey: 'pub-key-123',
        publishedReleaseId: 'rel-1',
        draftRevision: 3,
        updatedAt: '2026-12-04T12:00:00Z',
      },
      intents: [],
      entities: [],
      dialogNodes: [],
      customization: {},
    };

    const api: HubCoreApi = {
      getHubCoreConfig: vi.fn().mockResolvedValue(
        makeSavedConfig({
          botId: 'bot-embed',
          hubCoreUrl: 'https://internal-hubcore.corp.local',
          apiKeyHint: '••••abcd',
        }),
      ),
      saveHubCoreConfig: vi.fn(),
      testHubCorePreview: vi.fn(),
    };

    await act(async () => {
      root.render(<IntegrationPanel configuration={botConfig} hubCoreApi={api} />);
    });
    await flush();

    const codeBlock = host.querySelector('pre code')!;
    expect(codeBlock.textContent).toContain('data-bot-key="pub-key-123"');
    expect(codeBlock.textContent).not.toContain('internal-hubcore.corp.local');
    expect(codeBlock.textContent).not.toContain('abcd');

    // Toggle optional customer context attributes in embed snippet
    const customerToggle = Array.from(host.querySelectorAll<HTMLInputElement>('input[type="checkbox"]'))
      .find(cb => cb.parentElement?.textContent?.includes('Kèm thuộc tính định danh khách hàng'))!;
    await act(async () => {
      customerToggle.click();
    });
    expect(codeBlock.textContent).toContain('data-customer-external-id=');
    expect(codeBlock.textContent).toContain('data-customer-email=');
    expect(codeBlock.textContent).not.toContain('internal-hubcore.corp.local');
  });

  it('auto-splits pasted full BlueSim URL with static query params into origin and endpointPath with apiKey header', async () => {
    const initial = makeSavedConfig({
      enabled: false,
      hubCoreUrl: '',
      apiKeyConfigured: false,
      apiKeyHint: null,
      endpointPath: '/api/v1/context',
    });
    const api: HubCoreApi = {
      getHubCoreConfig: vi.fn().mockResolvedValue(initial),
      saveHubCoreConfig: vi.fn().mockImplementation(async (_botId, payload) => ({
        ...initial,
        enabled: payload.enabled,
        hubCoreUrl: payload.hubCoreUrl,
        authHeaderName: payload.authHeaderName,
        endpointPath: payload.endpointPath,
        apiKeyConfigured: true,
        apiKeyHint: '••••9988',
      })),
      testHubCorePreview: vi.fn(),
    };

    await act(async () => {
      root.render(<HubCoreConnectorView botId="bot-bluesim" api={api} />);
    });
    await flush();

    const urlInput = host.querySelector<HTMLInputElement>('#hubcore-url-bot-bluesim')!;
    const endpointInput = host.querySelector<HTMLInputElement>('#hubcore-endpoint-bot-bluesim')!;
    const apiKeyInput = host.querySelector<HTMLInputElement>('#hubcore-apikey-bot-bluesim')!;
    const authSelect = host.querySelector<HTMLSelectElement>('#hubcore-auth-header-bot-bluesim')!;

    await act(async () => {
      setInputValue(urlInput, 'https://api.sandbox.bluesim.com.vn/api/open/v1/esim/packages?page=1&size=200');
      setInputValue(apiKeyInput, 'sk_sandbox_bluesim_9988');
      authSelect.value = 'apiKey';
      authSelect.dispatchEvent(new Event('change', { bubbles: true }));
    });

    expect(urlInput.value).toBe('https://api.sandbox.bluesim.com.vn');
    expect(endpointInput.value).toBe('/api/open/v1/esim/packages?page=1&size=200');

    await act(async () => {
      buttonByText('Lưu cấu hình HubCore').click();
    });
    await flush();

    expect(api.saveHubCoreConfig).toHaveBeenCalledWith(
      'bot-bluesim',
      expect.objectContaining({
        hubCoreUrl: 'https://api.sandbox.bluesim.com.vn',
        endpointPath: '/api/open/v1/esim/packages?page=1&size=200',
        authHeaderName: 'apiKey',
        apiKey: 'sk_sandbox_bluesim_9988',
      }),
    );
  });
});
