import { describe, expect, it, vi } from 'vitest';
import { BlueAiHttpClient } from '../api/httpClient';
import { createCustomerApi } from './customerApi';
import {
  buildCustomerEmbedSnippet,
  buildExternalCustomerApiExamples,
  customAttributesToEntries,
  entriesToCustomAttributes,
  isSafeHttpUrl,
  parseTagsInput,
  type CustomerView,
} from './customerTypes';

function makeSampleCustomer(overrides: Partial<CustomerView> = {}): CustomerView {
  return {
    id: 'cust-1',
    externalId: 'EXT-001',
    fullName: 'Lê Hoàng Nam',
    email: 'nam.le@bluecom.vn',
    phone: '+84909111222',
    company: 'Bluecom Corp',
    country: 'VN',
    leadStatus: 'QUALIFIED',
    sourceChannel: 'WIDGET_CHAT',
    sourceBotId: 'bot-sales',
    sourceSessionId: 'sess-123',
    sourceUrl: 'https://bluecom.vn/pricing',
    interestsSummary: 'Gói AI Enterprise cho 100 nhân sự',
    tags: ['enterprise', 'priority'],
    customAttributes: { planInterest: 'Pro', seats: 100 },
    notes: 'Khách cần báo giá trước thứ 6',
    messageCount: 6,
    lastMessagePreview: 'Vui lòng gửi báo giá qua email nam.le@bluecom.vn',
    lastInteractionAt: '2026-12-04T10:00:00Z',
    createdAt: '2026-12-04T09:00:00Z',
    updatedAt: '2026-12-04T10:00:00Z',
    ...overrides,
  };
}

describe('customerApi model transport', () => {
  it('builds filtered query string in listCustomers and omits blank filters', async () => {
    const authorizedRequest = vi.fn().mockResolvedValue({
      items: [makeSampleCustomer()],
      page: 1,
      size: 20,
      totalElements: 1,
      totalPages: 1,
    });
    const mockClient = { authorizedRequest } as unknown as BlueAiHttpClient;
    const api = createCustomerApi(mockClient);

    const page = await api.listCustomers({
      q: '  nam.le  ',
      leadStatus: 'QUALIFIED',
      sourceChannel: '   ',
      page: 1,
      size: 20,
    });

    expect(authorizedRequest).toHaveBeenCalledWith(
      '/api/v1/customers?q=nam.le&leadStatus=QUALIFIED&page=1&size=20',
      { method: 'GET' },
    );
    expect(page.items).toHaveLength(1);
    expect(page.items[0].fullName).toBe('Lê Hoàng Nam');
  });

  it('calls clean base endpoint when listCustomers receives no active filters', async () => {
    const authorizedRequest = vi.fn().mockResolvedValue({
      items: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
    });
    const api = createCustomerApi({ authorizedRequest } as unknown as BlueAiHttpClient);

    await api.listCustomers({});
    expect(authorizedRequest).toHaveBeenCalledWith('/api/v1/customers', { method: 'GET' });
  });

  it('executes stats, detail, create, update, and delete customer endpoints with URI encoding', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/api/v1/customers/stats')) {
        return new Response(JSON.stringify({
          totalCustomers: 42,
          fromWidgetChat: 18,
          fromExternalSystems: 12,
          fromWebsiteEmbed: 8,
          qualifiedLeads: 15,
          withVerifiedContact: 35,
        }), { status: 200 });
      }
      if (url.includes('/api/v1/customers/cust%2Fspecial') && init?.method === 'GET') {
        return new Response(JSON.stringify({
          customer: makeSampleCustomer({ id: 'cust/special' }),
          interactions: [
            {
              id: 'int-1',
              channel: 'WIDGET_CHAT',
              sessionId: 'sess-123',
              role: 'user',
              content: 'Email của tôi là nam.le@bluecom.vn',
              extractedFields: { email: 'nam.le@bluecom.vn' },
              createdAt: '2026-12-04T09:30:00Z',
            },
          ],
        }), { status: 200 });
      }
      if (url.endsWith('/api/v1/customers') && init?.method === 'POST') {
        const body = JSON.parse(String(init.body));
        return new Response(JSON.stringify(makeSampleCustomer({ id: 'cust-new', fullName: body.fullName })), { status: 201 });
      }
      if (url.includes('/api/v1/customers/cust%2Fspecial') && init?.method === 'PUT') {
        const body = JSON.parse(String(init.body));
        return new Response(JSON.stringify(makeSampleCustomer({ id: 'cust/special', leadStatus: body.leadStatus })), { status: 200 });
      }
      if (url.includes('/api/v1/customers/cust%2Fspecial') && init?.method === 'DELETE') {
        return new Response(null, { status: 204 });
      }
      throw new Error(`Unexpected request: ${init?.method} ${url}`);
    });

    const httpClient = new BlueAiHttpClient({
      baseUrl: 'https://api.blueai.test',
      accessToken: 'jwt-test-token',
      sessionMode: 'token',
      fetchImpl: fetchMock as typeof fetch,
    });
    const api = createCustomerApi(httpClient);

    const stats = await api.getCustomerStats();
    expect(stats.totalCustomers).toBe(42);
    expect(stats.fromWebsiteEmbed).toBe(8);

    const detail = await api.getCustomerDetail('cust/special');
    expect(detail.customer.id).toBe('cust/special');
    expect(detail.interactions[0].extractedFields.email).toBe('nam.le@bluecom.vn');

    const created = await api.createCustomer({ fullName: 'Phạm Thu Hà', sourceChannel: 'MANUAL' });
    expect(created.fullName).toBe('Phạm Thu Hà');

    const updated = await api.updateCustomer('cust/special', { leadStatus: 'CONVERTED' });
    expect(updated.leadStatus).toBe('CONVERTED');

    await api.deleteCustomer('cust/special');
    expect(fetchMock).toHaveBeenCalledTimes(5);
  });

  it('executes GDPR purge and PII audit endpoints with URI encoding', async () => {
    const authorizedRequest = vi.fn()
      .mockResolvedValueOnce({
        customerId: 'cust/special',
        purged: true,
        purgedInteractions: 3,
        auditLogId: 'audit-99',
        purgedAt: '2026-12-05T00:00:00Z',
      })
      .mockResolvedValueOnce([
        {
          id: 'audit-99',
          ownerId: 'owner-1',
          actorUserId: 'admin-1',
          customerId: 'cust/special',
          action: 'ERASURE_PURGE',
          channel: 'ADMIN_API',
          createdAt: '2026-12-05T00:00:00Z',
        },
      ]);
    const api = createCustomerApi({ authorizedRequest } as unknown as BlueAiHttpClient);

    const purged = await api.purgeCustomer('cust/special');
    expect(purged.purged).toBe(true);
    expect(authorizedRequest).toHaveBeenNthCalledWith(1, '/api/v1/customers/cust%2Fspecial/purge', {
      method: 'DELETE',
    });

    const audit = await api.getCustomerPiiAudit('cust/special', 25);
    expect(audit).toHaveLength(1);
    expect(audit[0].action).toBe('ERASURE_PURGE');
    expect(authorizedRequest).toHaveBeenNthCalledWith(2, '/api/v1/customers/cust%2Fspecial/pii-audit?limit=25', {
      method: 'GET',
    });
  });

  it('manages ingestion and embed keys lifecycle', async () => {
    const authorizedRequest = vi.fn()
      .mockResolvedValueOnce([
        {
          id: 'key-1',
          name: 'Landing Page',
          keyPrefix: 'bc_live_12ab',
          embedPublicKey: 'emb_pub_999',
          allowedOrigins: 'https://landing.vn',
          allowEmbedRead: true,
          active: true,
          createdAt: '2026-12-04T08:00:00Z',
        },
      ])
      .mockResolvedValueOnce({
        key: {
          id: 'key-2',
          name: 'CRM Sync',
          keyPrefix: 'bc_live_98xy',
          embedPublicKey: 'emb_pub_888',
          allowedOrigins: 'https://crm.vn',
          allowEmbedRead: false,
          active: true,
          createdAt: '2026-12-04T09:00:00Z',
        },
        rawApiKey: 'bc_live_98xy_secret_once',
      })
      .mockResolvedValueOnce(undefined)
      .mockResolvedValueOnce({
        embedPublicKey: 'emb_pub_999',
        externalId: 'CUS-501',
        viewerToken: 'vtok1.payload.sig',
        expiresAt: '2026-12-04T09:05:00Z',
      });

    const api = createCustomerApi({ authorizedRequest } as unknown as BlueAiHttpClient);

    const keys = await api.listIngestionKeys();
    expect(keys).toHaveLength(1);
    expect(keys[0].embedPublicKey).toBe('emb_pub_999');

    const created = await api.createIngestionKey({
      name: 'CRM Sync',
      allowedOrigins: 'https://crm.vn',
      allowEmbedRead: false,
    });
    expect(created.rawApiKey).toBe('bc_live_98xy_secret_once');
    expect(authorizedRequest).toHaveBeenNthCalledWith(2, '/api/v1/customers/keys', {
      method: 'POST',
      body: JSON.stringify({
        name: 'CRM Sync',
        allowedOrigins: 'https://crm.vn',
        allowEmbedRead: false,
      }),
    });

    await api.deleteIngestionKey('key/2');
    expect(authorizedRequest).toHaveBeenNthCalledWith(3, '/api/v1/customers/keys/key%2F2', {
      method: 'DELETE',
    });

    const minted = await api.createViewerToken('key/1', { externalId: 'CUS-501', ttlSeconds: 300 });
    expect(minted.viewerToken).toBe('vtok1.payload.sig');
    expect(authorizedRequest).toHaveBeenNthCalledWith(4, '/api/v1/customers/keys/key%2F1/viewer-token', {
      method: 'POST',
      body: JSON.stringify({ externalId: 'CUS-501', ttlSeconds: 300 }),
    });
  });
});

describe('customer domain helpers & snippet generators', () => {
  it('normalizes tags and custom attributes cleanly', () => {
    expect(parseTagsInput(' VIP, esim , vip,  b2b  ')).toEqual(['VIP', 'esim', 'b2b']);

    const entries = customAttributesToEntries({ tier: 'Gold', seats: 50, meta: { region: 'APAC' } });
    expect(entries).toEqual([
      { key: 'tier', value: 'Gold' },
      { key: 'seats', value: '50' },
      { key: 'meta', value: '{"region":"APAC"}' },
    ]);

    expect(entriesToCustomAttributes([
      { key: ' department ', value: ' Sales ' },
      { key: '   ', value: 'ignored' },
    ])).toEqual({ department: 'Sales' });
  });

  it('generates escaped embed snippets for both capture and profile modes and external API curl examples', () => {
    const captureSnippet = buildCustomerEmbedSnippet({
      baseUrl: 'https://app.blueai.vn/',
      embedPublicKey: 'emb_123"<script>',
      mode: 'capture',
      primaryColor: '#0f766e',
      requireConsent: true,
    });
    expect(captureSnippet).toContain('src="https://app.blueai.vn/customer-embed.js"');
    expect(captureSnippet).toContain('data-mode="capture"');
    expect(captureSnippet).toContain('data-require-consent="true"');
    expect(captureSnippet).toContain('data-embed-key="emb_123&quot;&lt;script&gt;"');
    expect(captureSnippet).not.toContain('<script><script>');

    const profileSnippet = buildCustomerEmbedSnippet({
      baseUrl: 'https://app.blueai.vn',
      embedPublicKey: 'emb_profile_1',
      mode: 'profile',
      externalId: 'CUS-777',
      viewerToken: 'vtok1.scoped_token_1',
    });
    expect(profileSnippet).toContain('data-mode="profile"');
    expect(profileSnippet).toContain('data-external-id="CUS-777"');
    expect(profileSnippet).toContain('data-viewer-token="vtok1.scoped_token_1"');
    expect(profileSnippet).not.toContain('data-api-token');

    const curls = buildExternalCustomerApiExamples('https://app.blueai.vn/', 'ck_live_demo');
    expect(curls.upsertSingleCurl).toContain('POST "https://app.blueai.vn/api/v1/external/customers"');
    expect(curls.upsertBatchCurl).toContain('POST "https://app.blueai.vn/api/v1/external/customers/batch"');
    expect(curls.getByExternalIdCurl).toContain('GET "https://app.blueai.vn/api/v1/external/customers/CRM-88421"');
    expect(curls.mintViewerTokenCurl).toContain(
      'POST "https://app.blueai.vn/api/v1/external/customers/CRM-88421/viewer-token"',
    );
    expect(curls.upsertSingleCurl).toContain('X-Customer-Api-Key: ck_live_demo');

    expect(isSafeHttpUrl('https://partner.vn/page')).toBe(true);
    expect(isSafeHttpUrl('javascript:alert(1)')).toBe(false);
  });
});
