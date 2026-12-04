// @vitest-environment jsdom
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { CustomerApi } from '../../models/customer/customerApi';
import type { CustomerView } from '../../models/customer/customerTypes';
import { useCustomerController, type CustomerController } from './useCustomerController';

function sampleCustomer(id: string, overrides: Partial<CustomerView> = {}): CustomerView {
  return {
    id,
    externalId: `EXT-${id}`,
    fullName: `Khách hàng ${id}`,
    email: `${id}@example.vn`,
    phone: '+84901112233',
    company: 'Bluecom',
    country: 'VN',
    leadStatus: 'NEW',
    sourceChannel: 'WIDGET_CHAT',
    tags: ['vip'],
    customAttributes: { plan: 'Enterprise' },
    messageCount: 3,
    lastMessagePreview: 'Cần tư vấn gói doanh nghiệp',
    createdAt: '2026-12-04T08:00:00Z',
    updatedAt: '2026-12-04T08:30:00Z',
    ...overrides,
  };
}

function makeMockApi(): CustomerApi {
  return {
    listCustomers: vi.fn().mockResolvedValue({
      items: [sampleCustomer('c1'), sampleCustomer('c2', { leadStatus: 'QUALIFIED', sourceChannel: 'CUSTOMER_EMBED' })],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    }),
    getCustomerStats: vi.fn().mockResolvedValue({
      totalCustomers: 2,
      fromWidgetChat: 1,
      fromExternalSystems: 0,
      fromWebsiteEmbed: 1,
      qualifiedLeads: 1,
      withVerifiedContact: 2,
    }),
    getCustomerDetail: vi.fn().mockResolvedValue({
      customer: sampleCustomer('c1'),
      interactions: [
        {
          id: 'i1',
          channel: 'WIDGET_CHAT',
          sessionId: 'sess-1',
          role: 'user',
          content: 'Xin chào, tôi là Khách hàng c1, email c1@example.vn',
          extractedFields: { email: 'c1@example.vn' },
          createdAt: '2026-12-04T08:15:00Z',
        },
      ],
    }),
    createCustomer: vi.fn().mockImplementation(async payload => sampleCustomer('c3', {
      fullName: payload.fullName ?? 'Mới',
      sourceChannel: payload.sourceChannel ?? 'MANUAL',
    })),
    updateCustomer: vi.fn().mockImplementation(async (id, payload) => sampleCustomer(id, {
      leadStatus: payload.leadStatus ?? 'QUALIFIED',
      fullName: payload.fullName ?? `Khách hàng ${id}`,
    })),
    deleteCustomer: vi.fn().mockResolvedValue(undefined),
    purgeCustomer: vi.fn().mockImplementation(async (id: string) => ({
      customerId: id,
      purged: true,
      purgedInteractions: 1,
      auditLogId: 'audit-purge-1',
      purgedAt: '2026-12-04T09:10:00Z',
    })),
    getCustomerPiiAudit: vi.fn().mockResolvedValue([
      {
        id: 'audit-1',
        ownerId: 'owner-1',
        actorUserId: 'owner-1',
        customerId: 'c1',
        action: 'VIEW_PROFILE',
        channel: 'ADMIN_API',
        createdAt: '2026-12-04T08:20:00Z',
      },
    ]),
    listWorkspacePiiAudit: vi.fn().mockResolvedValue([]),
    listIngestionKeys: vi.fn().mockResolvedValue([
      {
        id: 'k1',
        name: 'Website Chính',
        keyPrefix: 'ck_live_abcd',
        embedPublicKey: 'emb_pub_1',
        allowedOrigins: 'https://bluecom.vn',
        allowEmbedRead: true,
        active: true,
        createdAt: '2026-12-04T07:00:00Z',
      },
    ]),
    createIngestionKey: vi.fn().mockImplementation(async payload => ({
      key: {
        id: 'k2',
        name: payload.name,
        keyPrefix: 'ck_live_xy99',
        embedPublicKey: 'emb_pub_2',
        allowedOrigins: payload.allowedOrigins ?? null,
        allowEmbedRead: payload.allowEmbedRead,
        active: true,
        createdAt: '2026-12-04T09:00:00Z',
      },
      rawApiKey: 'ck_live_xy99_one_time_secret',
    })),
    deleteIngestionKey: vi.fn().mockResolvedValue(undefined),
    createViewerToken: vi.fn().mockImplementation(async (_keyId, payload) => ({
      embedPublicKey: 'emb_pub_1',
      externalId: payload.externalId,
      viewerToken: `vtok1.${payload.externalId}.hmac`,
      expiresAt: '2026-12-04T09:05:00Z',
    })),
  };
}

let host: HTMLDivElement;
let root: Root;
let latest!: CustomerController;

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
}

function Harness({ api, onNotify }: { api: CustomerApi; onNotify?: (m: string, t?: 'success' | 'info' | 'warning') => void }) {
  latest = useCustomerController({ api, onNotify });
  return null;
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

describe('useCustomerController', () => {
  it('hydrates customer list, stats, and ingestion keys on mount and resets page when filters change', async () => {
    const api = makeMockApi();
    await act(async () => {
      root.render(<Harness api={api} />);
    });
    await flush();

    expect(latest.customers).toHaveLength(2);
    expect(latest.stats?.totalCustomers).toBe(2);
    expect(latest.keys).toHaveLength(1);

    await act(async () => {
      latest.setPage(2);
    });
    await flush();
    expect(api.listCustomers).toHaveBeenLastCalledWith(expect.objectContaining({ page: 2 }));

    await act(async () => {
      latest.setSearchQuery('bluecom');
    });
    await flush();
    expect(latest.filters.page).toBe(0);
    expect(api.listCustomers).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'bluecom', page: 0 }));

    await act(async () => {
      latest.setLeadStatusFilter('QUALIFIED');
      latest.setSourceChannelFilter('CUSTOMER_EMBED');
    });
    await flush();
    expect(api.listCustomers).toHaveBeenLastCalledWith(expect.objectContaining({
      q: 'bluecom',
      leadStatus: 'QUALIFIED',
      sourceChannel: 'CUSTOMER_EMBED',
      page: 0,
    }));
  });

  it('loads 360 detail, updates leadStatus inline, and closes drawer when customer is deleted', async () => {
    const api = makeMockApi();
    const onNotify = vi.fn();
    await act(async () => {
      root.render(<Harness api={api} onNotify={onNotify} />);
    });
    await flush();

    await act(async () => {
      await latest.selectCustomer('c1');
    });
    expect(latest.selectedDetail?.customer.id).toBe('c1');
    expect(latest.selectedDetail?.interactions).toHaveLength(1);
    expect(latest.selectedPiiAudit).toHaveLength(1);
    expect(latest.selectedPiiAudit[0].action).toBe('VIEW_PROFILE');

    await act(async () => {
      await latest.updateCustomerLeadStatus('c1', 'CONVERTED');
    });
    expect(api.updateCustomer).toHaveBeenCalledWith('c1', { leadStatus: 'CONVERTED' });
    expect(latest.selectedDetail?.customer.leadStatus).toBe('CONVERTED');

    await act(async () => {
      await latest.deleteCustomer('c1');
    });
    expect(api.deleteCustomer).toHaveBeenCalledWith('c1');
    expect(latest.selectedCustomerId).toBeNull();
    expect(latest.selectedDetail).toBeNull();
    expect(onNotify).toHaveBeenCalledWith('Đã xóa hồ sơ khách hàng.', 'success');
  });

  it('manages one-time rawApiKey banner during ingestion key creation and revocation', async () => {
    const api = makeMockApi();
    await act(async () => {
      root.render(<Harness api={api} />);
    });
    await flush();

    await act(async () => {
      await latest.createIngestionKey({
        name: 'Partner ERP',
        allowedOrigins: 'https://erp.partner.vn',
        allowEmbedRead: true,
      });
    });

    expect(latest.newlyCreatedKey?.rawApiKey).toBe('ck_live_xy99_one_time_secret');
    expect(latest.keys.map(k => k.id)).toEqual(['k2', 'k1']);

    await act(async () => {
      latest.dismissCreatedKeyBanner();
    });
    expect(latest.newlyCreatedKey).toBeNull();

    await act(async () => {
      await latest.createViewerToken('k1', { externalId: 'CUS-888', ttlSeconds: 300 });
    });
    expect(api.createViewerToken).toHaveBeenCalledWith('k1', { externalId: 'CUS-888', ttlSeconds: 300 });
    expect(latest.mintedViewerToken?.viewerToken).toBe('vtok1.CUS-888.hmac');

    await act(async () => {
      await latest.revokeIngestionKey('k2');
    });
    expect(api.deleteIngestionKey).toHaveBeenCalledWith('k2');
    expect(latest.keys.map(k => k.id)).toEqual(['k1']);
  });

  it('executes GDPR purgeCustomer, clears drawer, and refreshes list', async () => {
    const api = makeMockApi();
    const onNotify = vi.fn();
    await act(async () => {
      root.render(<Harness api={api} onNotify={onNotify} />);
    });
    await flush();

    await act(async () => {
      await latest.selectCustomer('c1');
    });
    expect(latest.selectedCustomerId).toBe('c1');

    await act(async () => {
      await latest.purgeCustomer('c1');
    });
    expect(api.purgeCustomer).toHaveBeenCalledWith('c1');
    expect(latest.selectedCustomerId).toBeNull();
    expect(latest.selectedDetail).toBeNull();
    expect(onNotify).toHaveBeenCalledWith(
      'Đã xóa vĩnh viễn dữ liệu cá nhân theo quyền được lãng quên (PDPA/GDPR).',
      'success',
    );
  });
});
