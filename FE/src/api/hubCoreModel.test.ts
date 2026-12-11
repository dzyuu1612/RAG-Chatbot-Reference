import { describe, expect, it, vi } from 'vitest';
import { BlueAiHttpClient } from './httpClient';
import { createHubCoreApi } from './hubCoreApi';
import type {
  HubCoreConfigView,
  HubCoreTestPreviewResponse,
  UpdateHubCoreConfigRequest,
} from '../types/hubCoreTypes';
import {
  formatFieldList,
  formatMaskedKeyHint,
  normalizeAllowedScopes,
  normalizeEndpointPath,
  parseFieldList,
  validateEndpointPath,
  validateHubCoreDraft,
  validateHubCoreUrl,
  validateMaxRecords,
  validateTimeoutMs,
} from './hubCoreValidation';

describe('hubCoreValidation', () => {
  it('accepts valid https URLs and normalizes trailing slashes', () => {
    expect(validateHubCoreUrl('https://hubcore.enterprise.vn/')).toEqual({
      valid: true,
      normalizedUrl: 'https://hubcore.enterprise.vn',
    });
    expect(validateHubCoreUrl('  https://api.hubcore.vn/v2/tenant///  ')).toEqual({
      valid: true,
      normalizedUrl: 'https://api.hubcore.vn/v2/tenant',
    });
  });

  it('allows http://localhost and http://127.0.0.1 in dev mode and rejects them when allowLocalHttp is false', () => {
    expect(validateHubCoreUrl('http://localhost:8090/', { allowLocalHttp: true })).toEqual({
      valid: true,
      normalizedUrl: 'http://localhost:8090',
    });
    expect(validateHubCoreUrl('http://127.0.0.1:9000/hub', { allowLocalHttp: true })).toEqual({
      valid: true,
      normalizedUrl: 'http://127.0.0.1:9000/hub',
    });

    const prodLocal = validateHubCoreUrl('http://localhost:8090', { allowLocalHttp: false });
    expect(prodLocal.valid).toBe(false);
    expect(prodLocal.error).toContain('https://');
  });

  it('rejects plain http on external hosts, SSRF metadata IPs, non-http schemes, embedded userinfo, and query/hash', () => {
    expect(validateHubCoreUrl('', { allowLocalHttp: true }).valid).toBe(false);
    expect(validateHubCoreUrl('not-a-url', { allowLocalHttp: true }).valid).toBe(false);
    expect(validateHubCoreUrl('http://hubcore.enterprise.vn', { allowLocalHttp: true }).valid).toBe(false);
    expect(validateHubCoreUrl('http://169.254.169.254/latest/meta-data', { allowLocalHttp: true }).valid).toBe(false);
    expect(validateHubCoreUrl('ftp://hubcore.enterprise.vn', { allowLocalHttp: true }).valid).toBe(false);

    const withUserInfo = validateHubCoreUrl('https://admin:secret@hubcore.enterprise.vn', { allowLocalHttp: true });
    expect(withUserInfo.valid).toBe(false);
    expect(withUserInfo.error).toContain('username/password');

    const withQuery = validateHubCoreUrl('https://hubcore.enterprise.vn?token=abc', { allowLocalHttp: true });
    expect(withQuery.valid).toBe(false);
  });

  it('normalizes and validates endpoint paths safely', () => {
    expect(normalizeEndpointPath('')).toBe('/api/v1/context');
    expect(normalizeEndpointPath('api/v1/products')).toBe('/api/v1/products');
    expect(validateEndpointPath('/api/v1/context')).toEqual({
      valid: true,
      normalizedPath: '/api/v1/context',
    });
    expect(validateEndpointPath('https://evil.example/steal').valid).toBe(false);
    expect(validateEndpointPath('//evil.example/steal').valid).toBe(false);
    expect(validateEndpointPath('/api/v1/../admin').valid).toBe(false);
    expect(validateEndpointPath('/api/v1/with space').valid).toBe(false);
  });

  it('parses, trims, deduplicates, and formats comma-separated field lists', () => {
    expect(parseFieldList(' id, name, price , name ,, sku \n status; id ')).toEqual([
      'id',
      'name',
      'price',
      'sku',
      'status',
    ]);
    expect(parseFieldList('   ,  , ')).toEqual([]);
    expect(formatFieldList(['costPrice', ' internalMargin ', 'costPrice', 'secret'])).toBe(
      'costPrice, internalMargin, secret',
    );
  });

  it('validates maxRecords (1..100), timeoutMs (500..15000), scopes, and masked key hints', () => {
    expect(validateMaxRecords(1)).toBe(true);
    expect(validateMaxRecords(100)).toBe(true);
    expect(validateMaxRecords(0)).toBe(false);
    expect(validateMaxRecords(101)).toBe(false);
    expect(validateMaxRecords(12.5)).toBe(false);

    expect(validateTimeoutMs(500)).toBe(true);
    expect(validateTimeoutMs(15000)).toBe(true);
    expect(validateTimeoutMs(499)).toBe(false);
    expect(validateTimeoutMs(15001)).toBe(false);
    expect(validateTimeoutMs(Number.NaN)).toBe(false);

    expect(normalizeAllowedScopes(['products', 'invalid_scope', 'pricing', 'products'])).toEqual([
      'products',
      'pricing',
    ]);

    expect(formatMaskedKeyHint(null)).toBe('••••••••');
    expect(formatMaskedKeyHint('9f3a')).toBe('••••9f3a');
    expect(formatMaskedKeyHint('••••9f3a')).toBe('••••9f3a');
  });

  it('allows empty URL when connector is disabled unless requireUrl is set for preview', () => {
    const disabledEmpty = validateHubCoreDraft({
      enabled: false,
      hubCoreUrl: '',
      endpointPath: '/api/v1/context',
      maxRecords: 10,
      timeoutMs: 5000,
    });
    expect(disabledEmpty).toEqual({});

    const previewEmpty = validateHubCoreDraft({
      enabled: false,
      hubCoreUrl: '',
      endpointPath: '/api/v1/context',
      maxRecords: 10,
      timeoutMs: 5000,
      requireUrl: true,
    });
    expect(previewEmpty.hubCoreUrl).toBeTruthy();
  });
});

describe('createHubCoreApi', () => {
  it('calls GET, PUT, and POST Studio HubCore endpoints with URL-encoded botId and Bearer auth', async () => {
    const configResponse: HubCoreConfigView = {
      botId: 'bot/alpha',
      enabled: true,
      hubCoreUrl: 'https://hubcore.blueai.vn',
      apiKeyConfigured: true,
      apiKeyHint: '••••8899',
      authHeaderName: 'X-Api-Key',
      endpointPath: '/api/v1/context',
      allowedScopes: ['products', 'pricing'],
      allowedFields: ['id', 'name', 'price'],
      blockedFields: ['costPrice', 'secret'],
      maxRecords: 15,
      timeoutMs: 4500,
      updatedAt: '2026-12-04T12:00:00Z',
    };

    const previewResponse: HubCoreTestPreviewResponse = {
      reachable: true,
      statusCode: 200,
      latencyMs: 118,
      totalRawRecords: 24,
      returnedRecords: 2,
      strippedFields: ['costPrice', 'internalMargin'],
      filteredDataPreview: [{ id: 'p1', name: 'Gói eSIM Nhật 7 ngày', price: 190000 }],
      message: 'Kết nối HubCore thành công.',
    };

    const fetchImpl = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify(configResponse), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(configResponse), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(previewResponse), { status: 200 }));

    const client = new BlueAiHttpClient({
      baseUrl: 'https://blueai.example',
      accessToken: 'admin-jwt-token',
      fetchImpl,
    });
    const api = createHubCoreApi(client);

    const loaded = await api.getHubCoreConfig('bot/alpha');
    expect(loaded).toEqual(configResponse);
    expect(fetchImpl.mock.calls[0][0]).toBe('https://blueai.example/api/v1/studio/bots/bot%2Falpha/hubcore');
    expect(fetchImpl.mock.calls[0][1].method).toBe('GET');
    expect((fetchImpl.mock.calls[0][1].headers as Headers).get('Authorization')).toBe('Bearer admin-jwt-token');

    const updatePayload: UpdateHubCoreConfigRequest = {
      enabled: true,
      hubCoreUrl: 'https://hubcore.blueai.vn',
      apiKey: 'hc_live_secret_8899',
      authHeaderName: 'X-Api-Key',
      endpointPath: '/api/v1/context',
      allowedScopes: ['products', 'pricing'],
      allowedFields: ['id', 'name', 'price'],
      blockedFields: ['costPrice', 'secret'],
      maxRecords: 15,
      timeoutMs: 4500,
    };

    const saved = await api.saveHubCoreConfig('bot/alpha', updatePayload);
    expect(saved.apiKeyHint).toBe('••••8899');
    expect(fetchImpl.mock.calls[1][0]).toBe('https://blueai.example/api/v1/studio/bots/bot%2Falpha/hubcore');
    expect(fetchImpl.mock.calls[1][1].method).toBe('PUT');
    expect(JSON.parse(fetchImpl.mock.calls[1][1].body as string)).toEqual(updatePayload);

    const preview = await api.testHubCorePreview('bot/alpha', {
      hubCoreUrl: 'https://hubcore.blueai.vn',
      sampleQuery: 'eSIM Nhật Bản',
    });
    expect(preview).toEqual(previewResponse);
    expect(fetchImpl.mock.calls[2][0]).toBe('https://blueai.example/api/v1/studio/bots/bot%2Falpha/hubcore/test-preview');
    expect(fetchImpl.mock.calls[2][1].method).toBe('POST');
    expect(JSON.parse(fetchImpl.mock.calls[2][1].body as string)).toEqual({
      hubCoreUrl: 'https://hubcore.blueai.vn',
      sampleQuery: 'eSIM Nhật Bản',
    });
  });
});
