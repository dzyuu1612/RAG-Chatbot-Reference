// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import React, { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { CustomerApi } from '../../models/customer/customerApi';
import type { CustomerView } from '../../models/customer/customerTypes';
import { useAppStore } from '../../models/store/useAppStore';
import { useAuth } from '../../controllers/auth/AuthContext';
import { SidebarRail } from '../layout/SidebarRail';
import { CustomersWorkspaceView } from './CustomersWorkspaceView';

vi.mock('../../models/store/useAppStore', () => ({ useAppStore: vi.fn() }));
vi.mock('../../controllers/auth/AuthContext', () => ({ useAuth: vi.fn() }));

const embedWidgetSource = readFileSync(resolve('public/customer-embed.js'), 'utf8');

function makeCustomer(id: string, overrides: Partial<CustomerView> = {}): CustomerView {
  return {
    id,
    externalId: 'CRM-1001',
    fullName: 'Trần Minh Quân',
    email: 'quan.tran@enterprise.vn',
    phone: '+84912345678',
    company: 'Enterprise VN',
    country: 'VN',
    leadStatus: 'QUALIFIED',
    sourceChannel: 'WIDGET_CHAT',
    sourceBotId: 'bot-enterprise',
    sourceSessionId: 'sess-99',
    sourceUrl: 'https://enterprise.vn/pricing',
    interestsSummary: 'Cần triển khai AI Agent cho 200 tư vấn viên',
    tags: ['enterprise', 'vip'],
    customAttributes: { crmTier: 'Platinum', seats: 200 },
    notes: 'Ưu tiên demo trong tuần này',
    messageCount: 5,
    lastMessagePreview: 'Cho tôi xin bảng giá gói 200 seats',
    lastInteractionAt: '2026-12-04T11:00:00Z',
    createdAt: '2026-12-04T10:00:00Z',
    updatedAt: '2026-12-04T11:00:00Z',
    ...overrides,
  };
}

function makeMockCustomerApi(): CustomerApi {
  return {
    listCustomers: vi.fn().mockResolvedValue({
      items: [
        makeCustomer('cust-1'),
        makeCustomer('cust-2', {
          externalId: 'EMB-2002',
          fullName: 'Phạm Bảo Ngọc',
          email: 'ngoc.pham@partner.vn',
          phone: '+84988776655',
          company: 'Partner Digital',
          leadStatus: 'NEW',
          sourceChannel: 'CUSTOMER_EMBED',
          interestsSummary: 'Đăng ký từ landing page đối tác',
          messageCount: 1,
        }),
      ],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    }),
    getCustomerStats: vi.fn().mockResolvedValue({
      totalCustomers: 28,
      fromWidgetChat: 14,
      fromExternalSystems: 6,
      fromWebsiteEmbed: 8,
      qualifiedLeads: 11,
      withVerifiedContact: 24,
    }),
    getCustomerDetail: vi.fn().mockResolvedValue({
      customer: makeCustomer('cust-1'),
      interactions: [
        {
          id: 'int-101',
          channel: 'WIDGET_CHAT',
          sessionId: 'sess-99',
          role: 'user',
          content: 'Chào bạn, tôi là Quân ở Enterprise VN, email quan.tran@enterprise.vn',
          extractedFields: {
            fullName: 'Trần Minh Quân',
            email: 'quan.tran@enterprise.vn',
            company: 'Enterprise VN',
          },
          createdAt: '2026-12-04T10:15:00Z',
        },
      ],
    }),
    createCustomer: vi.fn().mockImplementation(async payload =>
      makeCustomer('cust-created', {
        fullName: payload.fullName ?? 'Khách mới',
        email: payload.email ?? 'new@company.vn',
        sourceChannel: payload.sourceChannel ?? 'MANUAL',
      }),
    ),
    updateCustomer: vi.fn().mockImplementation(async (id, payload) =>
      makeCustomer(id, {
        leadStatus: payload.leadStatus ?? 'CONVERTED',
      }),
    ),
    deleteCustomer: vi.fn().mockResolvedValue(undefined),
    listIngestionKeys: vi.fn().mockResolvedValue([
      {
        id: 'key-1',
        name: 'Website Đối tác B2B',
        keyPrefix: 'ck_live_1122',
        embedPublicKey: 'emb_b2b_public_01',
        allowedOrigins: 'https://partner.vn',
        allowEmbedRead: true,
        active: true,
        createdAt: '2026-12-04T08:00:00Z',
      },
    ]),
    createIngestionKey: vi.fn().mockImplementation(async payload => ({
      key: {
        id: 'key-2',
        name: payload.name,
        keyPrefix: 'ck_live_9900',
        embedPublicKey: 'emb_crm_public_02',
        allowedOrigins: payload.allowedOrigins ?? '*',
        allowEmbedRead: payload.allowEmbedRead,
        active: true,
        createdAt: '2026-12-04T12:00:00Z',
      },
      rawApiKey: 'ck_live_9900_super_secret_once',
    })),
    deleteIngestionKey: vi.fn().mockResolvedValue(undefined),
  };
}

let host: HTMLDivElement;
let root: Root;
const showToast = vi.fn();
const setActiveRole = vi.fn();

async function flush() {
  await act(async () => {
    await Promise.resolve();
    await Promise.resolve();
    await Promise.resolve();
  });
}

function setNativeInputValue(element: HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement, value: string) {
  const prototype = Object.getPrototypeOf(element);
  const descriptor = Object.getOwnPropertyDescriptor(prototype, 'value');
  descriptor?.set?.call(element, value);
  element.dispatchEvent(new Event(element instanceof HTMLSelectElement ? 'change' : 'input', { bubbles: true }));
}

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  showToast.mockReset();
  setActiveRole.mockReset();
  vi.mocked(useAppStore).mockReturnValue({
    activeRole: 'customers',
    setActiveRole,
    isSidebarCollapsed: false,
    toggleSidebar: vi.fn(),
    sessions: [],
    activeSessionId: '',
    setActiveSessionId: vi.fn(),
    createNewSession: vi.fn(),
    deleteSession: vi.fn(),
    showToast,
  } as unknown as ReturnType<typeof useAppStore>);
  vi.mocked(useAuth).mockReturnValue({
    user: { id: 'u1', email: 'admin@bluecom.vn', fullName: 'Admin BlueAI', role: 'ADMIN', status: 'ACTIVE' },
  } as unknown as ReturnType<typeof useAuth>);

  host = document.createElement('div');
  document.body.append(host);
  root = createRoot(host);
});

afterEach(async () => {
  await act(async () => root.unmount());
  host.remove();
  document.querySelectorAll('[data-blueai-customer-embed]').forEach(node => node.remove());
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe('CustomersWorkspaceView & Sidebar navigation', () => {
  it('renders Khách hàng item in SidebarRail and switches activeRole to customers', async () => {
    await act(async () => {
      root.render(<SidebarRail />);
    });
    const navButton = Array.from(host.querySelectorAll('button')).find(btn => btn.textContent?.includes('Khách hàng'));
    expect(navButton).toBeDefined();
    await act(async () => {
      navButton!.click();
    });
    expect(setActiveRole).toHaveBeenCalledWith('customers');
  });

  it('displays 4 KPI cards, concrete customer columns, filters, and opens 360° drawer with interactions & extracted fields', async () => {
    const api = makeMockCustomerApi();
    await act(async () => {
      root.render(<CustomersWorkspaceView api={api} />);
    });
    await flush();

    expect(host.textContent).toContain('Tổng khách hàng');
    expect(host.textContent).toContain('28');
    expect(host.textContent).toContain('Thu thập từ Chat');
    expect(host.textContent).toContain('14');
    expect(host.textContent).toContain('Từ Web nhúng & Hệ thống ngoài');
    expect(host.textContent).toContain('Khách hàng tiềm năng (Qualified)');
    expect(host.textContent).toContain('Trần Minh Quân');
    expect(host.textContent).toContain('quan.tran@enterprise.vn');
    expect(host.textContent).toContain('Phạm Bảo Ngọc');

    // Open 360° Detail Drawer by clicking customer row
    const firstRow = Array.from(host.querySelectorAll('tbody tr'))[0] as HTMLTableRowElement;
    await act(async () => {
      firstRow.click();
    });
    await flush();

    expect(api.getCustomerDetail).toHaveBeenCalledWith('cust-1');
    expect(host.textContent).toContain('Thông tin Định danh & Liên hệ 360°');
    expect(host.textContent).toContain('crmTier');
    expect(host.textContent).toContain('Platinum');
    expect(host.textContent).toContain('Ưu tiên demo trong tuần này');
    expect(host.textContent).toContain('Lịch sử tin nhắn & dữ liệu trích xuất');
    expect(host.textContent).toContain('email: quan.tran@enterprise.vn');

    // Update lead status inline inside 360° drawer
    const statusSelect = host.querySelector<HTMLSelectElement>('select[aria-label="Cập nhật trạng thái Lead"]')!;
    await act(async () => {
      setNativeInputValue(statusSelect, 'CONVERTED');
    });
    await flush();
    expect(api.updateCustomer).toHaveBeenCalledWith('cust-1', { leadStatus: 'CONVERTED' });
  });

  it('creates a new customer through CustomerFormModal', async () => {
    const api = makeMockCustomerApi();
    await act(async () => {
      root.render(<CustomersWorkspaceView api={api} />);
    });
    await flush();

    const addBtn = Array.from(host.querySelectorAll('button')).find(b => b.textContent?.includes('Thêm khách hàng'))!;
    await act(async () => {
      addBtn.click();
    });

    const nameInput = host.querySelector<HTMLInputElement>('input[placeholder="Nguyễn Minh Châu"]')!;
    const emailInput = host.querySelector<HTMLInputElement>('input[placeholder="khachhang@congty.vn"]')!;
    await act(async () => {
      setNativeInputValue(nameInput, 'Vũ Thanh Tùng');
      setNativeInputValue(emailInput, 'tung.vu@fintech.vn');
    });

    const submitBtn = Array.from(host.querySelectorAll('button')).find(b => b.textContent?.includes('Tạo khách hàng'))!;
    await act(async () => {
      submitBtn.click();
    });
    await flush();

    expect(api.createCustomer).toHaveBeenCalledWith(expect.objectContaining({
      fullName: 'Vũ Thanh Tùng',
      email: 'tung.vu@fintech.vn',
    }));
  });

  it('switches to Tab 2 to create Ingestion/Embed key, show one-time rawApiKey, generate capture & profile embed snippets, and show REST curl docs', async () => {
    const api = makeMockCustomerApi();
    await act(async () => {
      root.render(<CustomersWorkspaceView api={api} />);
    });
    await flush();

    const tab2 = Array.from(host.querySelectorAll<HTMLButtonElement>('button[role="tab"]')).find(b =>
      b.textContent?.includes('Nhúng vào Website khác'),
    )!;
    await act(async () => {
      tab2.click();
    });

    // Verify existing key & capture snippet
    expect(host.textContent).toContain('emb_b2b_public_01');
    const snippetEl = host.querySelector('[data-testid="embed-snippet-code"]')!;
    expect(snippetEl.textContent).toContain('data-mode="capture"');

    // Switch snippet mode to profile
    const profileModeBtn = Array.from(host.querySelectorAll('button')).find(b =>
      b.textContent?.includes('2. Thẻ Hồ sơ Khách hàng (profile)'),
    )!;
    await act(async () => {
      profileModeBtn.click();
    });
    expect(snippetEl.textContent).toContain('data-mode="profile"');
    expect(snippetEl.textContent).toContain('data-external-id="CUS-1001"');
    expect(snippetEl.textContent).toContain('data-api-token=');

    // Create a new ingestion key and verify one-time rawApiKey banner
    const keyNameInput = host.querySelector<HTMLInputElement>(
      'input[placeholder*="Website Landing Page B2B"]',
    )!;
    await act(async () => {
      setNativeInputValue(keyNameInput, 'ERP SAP Connector');
    });
    const createKeyBtn = Array.from(host.querySelectorAll('button')).find(b =>
      b.textContent?.includes('Tạo khóa kết nối'),
    )!;
    await act(async () => {
      createKeyBtn.click();
    });
    await flush();

    expect(api.createIngestionKey).toHaveBeenCalledWith(expect.objectContaining({
      name: 'ERP SAP Connector',
      allowEmbedRead: true,
    }));
    expect(host.querySelector('[data-testid="raw-api-key-value"]')?.textContent).toBe(
      'ck_live_9900_super_secret_once',
    );

    // Verify all 3 external REST API endpoints are documented with X-Customer-Api-Key
    expect(host.textContent).toContain('/api/v1/external/customers');
    expect(host.textContent).toContain('/api/v1/external/customers/batch');
    expect(host.textContent).toContain('/api/v1/external/customers/{externalId}');
    expect(host.textContent).toContain('X-Customer-Api-Key');
  });
});

describe('FE/public/customer-embed.js standalone Shadow-DOM widget', () => {
  it('submits lead capture form to /api/v1/embed/customers/{key}/collect in capture mode', async () => {
    const script = document.createElement('script');
    script.dataset.embedKey = 'emb_capture_test';
    script.dataset.mode = 'capture';
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.primaryColor = '#0f766e';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ id: 'c-new' }), { status: 201 }),
    );
    vi.stubGlobal('fetch', fetchMock);

    new Function(embedWidgetSource)();

    const mount = document.querySelector<HTMLElement>('[data-blueai-customer-embed="emb_capture_test"]')!;
    expect(mount).not.toBeNull();
    const shadow = mount.shadowRoot!;

    const fullNameInput = shadow.querySelector<HTMLInputElement>('input[name="fullName"]')!;
    const emailInput = shadow.querySelector<HTMLInputElement>('input[name="email"]')!;
    fullNameInput.value = 'Đặng Quốc Khánh';
    emailInput.value = 'khanh.dang@partner.vn';

    shadow.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));

    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [calledUrl, calledInit] = fetchMock.mock.calls[0];
    expect(calledUrl).toBe('https://blueai.example.test/api/v1/embed/customers/emb_capture_test/collect');
    expect(calledInit.method).toBe('POST');
    expect(JSON.parse(calledInit.body)).toMatchObject({
      fullName: 'Đặng Quốc Khánh',
      email: 'khanh.dang@partner.vn',
    });
    await vi.waitFor(() =>
      expect(shadow.querySelector('.notice.success')?.textContent).toContain('Đã ghi nhận thông tin thành công'),
    );
  });

  it('loads customer profile in profile mode with token header and neutralizes untrusted XSS strings via textContent', async () => {
    const script = document.createElement('script');
    script.dataset.embedKey = 'emb_profile_test';
    script.dataset.mode = 'profile';
    script.dataset.externalId = 'CUS-XSS-99';
    script.dataset.apiToken = 'secret_embed_token_123';
    script.dataset.apiBase = 'https://blueai.example.test';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);

    const xssPayload = '<img src=x onerror="window.__xss=true"><script>window.__xss=true</script>';
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(
        JSON.stringify({
          fullName: `Khách VIP ${xssPayload}`,
          email: 'vip@partner.vn',
          phone: '+84900001111',
          company: 'Safe Corp',
          country: 'VN',
          leadStatus: 'QUALIFIED',
          sourceChannel: 'EXTERNAL_API',
          messageCount: 9,
          interestsSummary: 'Quan tâm tích hợp CRM',
          tags: ['vip'],
          customAttributes: { note: xssPayload },
        }),
        { status: 200 },
      ),
    );
    vi.stubGlobal('fetch', fetchMock);

    new Function(embedWidgetSource)();

    const mount = document.querySelector<HTMLElement>('[data-blueai-customer-embed="emb_profile_test"]')!;
    const shadow = mount.shadowRoot!;

    await vi.waitFor(() => expect(shadow.textContent).toContain('vip@partner.vn'));
    const [calledUrl, calledInit] = fetchMock.mock.calls[0];
    expect(calledUrl).toBe(
      'https://blueai.example.test/api/v1/embed/customers/emb_profile_test/profile?externalId=CUS-XSS-99',
    );
    expect(calledInit.headers['X-Customer-Api-Key']).toBe('secret_embed_token_123');

    // Verify XSS string is rendered strictly as literal text, with zero injected <img> or <script> tags
    expect(shadow.textContent).toContain(xssPayload);
    expect(shadow.querySelector('img')).toBeNull();
    expect(shadow.querySelector('script')).toBeNull();
  });
});
