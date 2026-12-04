// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { HubCoreApi } from '../../models/hubcore/hubCoreApi';
import type { HubCoreConfigView, HubCoreTestPreviewResponse } from '../../models/hubcore/hubCoreTypes';
import { useHubCoreController, type HubCoreController } from './useHubCoreController';

function makeConfig(overrides: Partial<HubCoreConfigView> = {}): HubCoreConfigView {
  return {
    botId: 'bot-1',
    enabled: true,
    hubCoreUrl: 'https://hubcore.blueai.vn',
    apiKeyConfigured: true,
    apiKeyHint: '••••42ef',
    authHeaderName: 'X-Api-Key',
    endpointPath: '/api/v1/context',
    allowedScopes: ['products', 'pricing'],
    allowedFields: ['id', 'name', 'price'],
    blockedFields: ['costPrice', 'internalMargin', 'secret'],
    maxRecords: 12,
    timeoutMs: 4000,
    updatedAt: '2026-12-04T10:00:00Z',
    ...overrides,
  };
}

let host: HTMLDivElement;
let root: Root;
let latest: HubCoreController;

function Harness({ botId, api }: { botId: string; api: HubCoreApi }) {
  latest = useHubCoreController(botId, { api });
  return null;
}

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
  });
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

describe('useHubCoreController', () => {
  it('loads configuration, tracks dirty state, rotates API key without echoing raw secret after save, and clears API key cleanly', async () => {
    const initial = makeConfig({ apiKeyConfigured: true, apiKeyHint: '••••1111' });
    const getHubCoreConfig = vi.fn().mockResolvedValue(initial);
    const saveHubCoreConfig = vi.fn().mockImplementation(async (_botId, payload) => ({
      ...initial,
      hubCoreUrl: payload.hubCoreUrl,
      apiKeyConfigured: payload.clearApiKey ? false : true,
      apiKeyHint: payload.clearApiKey ? null : payload.apiKey ? '••••9999' : initial.apiKeyHint,
      allowedFields: payload.allowedFields,
      blockedFields: payload.blockedFields,
      updatedAt: '2026-12-04T11:00:00Z',
    }));
    const testHubCorePreview = vi.fn();
    const api: HubCoreApi = { getHubCoreConfig, saveHubCoreConfig, testHubCorePreview };

    await act(async () => root.render(<Harness botId="bot-1" api={api} />));
    await flush();

    expect(latest.isLoading).toBe(false);
    expect(latest.isDirty).toBe(false);
    expect(latest.draft.apiKeyInput).toBe('');
    expect(latest.savedConfig?.apiKeyHint).toBe('••••1111');

    // Rotate secret + update fields
    await act(async () => {
      latest.setApiKeyInput('hc_secret_raw_9999');
      latest.setAllowedFieldsText(' id, name , price , stock ');
    });
    expect(latest.isDirty).toBe(true);

    await act(async () => {
      await latest.saveConfig();
    });

    expect(saveHubCoreConfig).toHaveBeenCalledWith('bot-1', expect.objectContaining({
      apiKey: 'hc_secret_raw_9999',
      clearApiKey: false,
      allowedFields: ['id', 'name', 'price', 'stock'],
    }));
    // Raw secret MUST be wiped from draft state after save!
    expect(latest.draft.apiKeyInput).toBe('');
    expect(latest.savedConfig?.apiKeyHint).toBe('••••9999');
    expect(latest.isDirty).toBe(false);

    // Clear saved API key
    await act(async () => {
      latest.requestClearApiKey();
    });
    expect(latest.draft.clearApiKey).toBe(true);
    expect(latest.isDirty).toBe(true);

    await act(async () => {
      await latest.saveConfig();
    });
    expect(saveHubCoreConfig).toHaveBeenLastCalledWith('bot-1', expect.objectContaining({
      clearApiKey: true,
    }));
    expect(saveHubCoreConfig.mock.calls[1][1].apiKey).toBeUndefined();
    expect(latest.savedConfig?.apiKeyConfigured).toBe(false);
    expect(latest.draft.clearApiKey).toBe(false);
    expect(latest.isDirty).toBe(false);
  });

  it('blocks invalid URL / numeric bounds before calling API and executes testHubCorePreview when valid', async () => {
    const initial = makeConfig();
    const previewResponse: HubCoreTestPreviewResponse = {
      reachable: true,
      statusCode: 200,
      latencyMs: 92,
      totalRawRecords: 10,
      returnedRecords: 2,
      strippedFields: ['costPrice'],
      filteredDataPreview: [{ id: 'sku-1', name: 'eSIM Châu Âu', price: 350000 }],
      message: 'OK',
    };
    const api: HubCoreApi = {
      getHubCoreConfig: vi.fn().mockResolvedValue(initial),
      saveHubCoreConfig: vi.fn(),
      testHubCorePreview: vi.fn().mockResolvedValue(previewResponse),
    };

    await act(async () => root.render(<Harness botId="bot-1" api={api} />));
    await flush();

    await act(async () => {
      latest.setHubCoreUrl('http://insecure-remote.example.com');
      latest.setMaxRecordsInput('250');
    });

    let blockedResult: HubCoreTestPreviewResponse | undefined;
    await act(async () => {
      blockedResult = await latest.testPreview();
    });
    expect(blockedResult).toBeUndefined();
    expect(api.testHubCorePreview).not.toHaveBeenCalled();
    expect(latest.validationErrors.hubCoreUrl).toBeTruthy();
    expect(latest.validationErrors.maxRecords).toBeTruthy();

    // Fix inputs and run preview
    await act(async () => {
      latest.setHubCoreUrl('https://hubcore.blueai.vn/');
      latest.setMaxRecordsInput('10');
      latest.setSampleQuery('Báo giá gói doanh nghiệp');
    });

    await act(async () => {
      await latest.testPreview();
    });
    expect(api.testHubCorePreview).toHaveBeenCalledWith('bot-1', expect.objectContaining({
      hubCoreUrl: 'https://hubcore.blueai.vn',
      maxRecords: 10,
      sampleQuery: 'Báo giá gói doanh nghiệp',
    }));
    expect(latest.previewResult).toEqual(previewResponse);
  });

  it('captures load and preview errors gracefully without crashing', async () => {
    const api: HubCoreApi = {
      getHubCoreConfig: vi.fn().mockRejectedValue(new Error('Máy chủ tạm ngưng')),
      saveHubCoreConfig: vi.fn(),
      testHubCorePreview: vi.fn().mockRejectedValue(new Error('HubCore timeout sau 5000ms')),
    };

    await act(async () => root.render(<Harness botId="bot-err" api={api} />));
    await flush();

    expect(latest.loadError).toBe('Máy chủ tạm ngưng');
    expect(latest.draft.blockedFieldsText).toContain('costPrice');

    await act(async () => {
      latest.setHubCoreUrl('https://hubcore.blueai.vn');
    });
    await act(async () => {
      await latest.testPreview();
    });
    expect(latest.previewError).toBe('HubCore timeout sau 5000ms');
  });
});
