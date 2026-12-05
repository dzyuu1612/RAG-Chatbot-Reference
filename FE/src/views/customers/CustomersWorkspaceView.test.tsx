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
const chatWidgetSource = readFileSync(resolve('public/widget.js'), 'utf8');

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
    consentGiven: true,
    consentAt: '2026-12-04T10:00:00Z',
    consentSource: 'EMBED_FORM',
    retentionExpiresAt: '2027-12-04T10:00:00Z',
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
    purgeCustomer: vi.fn().mockImplementation(async (id: string) => ({
      customerId: id,
      purged: true,
      purgedInteractions: 1,
      auditLogId: 'audit-purge-99',
      purgedAt: '2026-12-04T12:10:00Z',
    })),
    getCustomerPiiAudit: vi.fn().mockResolvedValue([
      {
        id: 'audit-view-1',
        ownerId: 'u1',
        actorUserId: 'u1',
        customerId: 'cust-1',
        action: 'VIEW_PROFILE',
        channel: 'ADMIN_API',
        detail: 'Viewed Customer 360 profile',
        createdAt: '2026-12-04T11:05:00Z',
      },
    ]),
    listWorkspacePiiAudit: vi.fn().mockResolvedValue([]),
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
    createViewerToken: vi.fn().mockImplementation(async (_keyId, payload) => ({
      embedPublicKey: 'emb_b2b_public_01',
      externalId: payload.externalId,
      viewerToken: `vtok1.${payload.externalId}.signed_hmac`,
      expiresAt: '2026-12-04T12:05:00Z',
    })),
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
    document.querySelectorAll('[data-blueai-customer-embed], [data-blueai-widget]').forEach(node => node.remove());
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
    expect(host.textContent).toContain('Đã đồng ý PDPA');
    expect(host.textContent).toContain('Tuân thủ PDPA / Nghị định 13 & GDPR');
    expect(host.textContent).toContain('Nhật ký truy cập & xử lý PII');
    expect(host.textContent).toContain('VIEW_PROFILE');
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
    expect(snippetEl.textContent).toContain('data-require-consent="true"');

    // Switch snippet mode to profile -> uses data-viewer-token, never data-api-token
    const profileModeBtn = Array.from(host.querySelectorAll('button')).find(b =>
      b.textContent?.includes('2. Thẻ Hồ sơ Khách hàng (profile)'),
    )!;
    await act(async () => {
      profileModeBtn.click();
    });
    expect(snippetEl.textContent).toContain('data-mode="profile"');
    expect(snippetEl.textContent).toContain('data-external-id="CUS-1001"');
    expect(snippetEl.textContent).toContain('data-viewer-token=');
    expect(snippetEl.textContent).not.toContain('data-api-token');

    // Interactive 5-minute Viewer Token generator calls POST /api/v1/customers/keys/{keyId}/viewer-token
    const mintBtn = Array.from(host.querySelectorAll('button')).find(b =>
      b.textContent?.includes('Tạo Viewer Token ngắn hạn (5 phút)'),
    )!;
    expect(mintBtn).toBeDefined();
    await act(async () => {
      mintBtn.click();
    });
    await flush();

    expect(api.createViewerToken).toHaveBeenCalledWith('key-1', {
      externalId: 'CUS-1001',
      ttlSeconds: 300,
    });
    expect(snippetEl.textContent).toContain('data-viewer-token="vtok1.CUS-1001.signed_hmac"');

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

    // Verify all 4 external REST API endpoints (including partner backend viewer-token minting) are documented
    expect(host.textContent).toContain('/api/v1/external/customers');
    expect(host.textContent).toContain('/api/v1/external/customers/batch');
    expect(host.textContent).toContain('/api/v1/external/customers/{externalId}');
    expect(host.textContent).toContain('/api/v1/external/customers/{externalId}/viewer-token');
    expect(host.textContent).toContain('X-Customer-Api-Key');
  });
});

describe('FE/public/customer-embed.js & FE/public/widget.js security hardening', () => {
  it('submits lead capture form with NO token headers even if legacy attributes are present', async () => {
    const script = document.createElement('script');
    script.dataset.embedKey = 'emb_capture_test';
    script.dataset.mode = 'capture';
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.primaryColor = '#0f766e';
    script.dataset.apiToken = 'bai_cust_legacy_should_never_be_sent';
    script.dataset.viewerToken = 'vtok1.should_not_send_on_capture';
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
    expect(calledInit.headers).toEqual({ 'Content-Type': 'application/json' });
    expect(JSON.parse(calledInit.body)).toMatchObject({
      fullName: 'Đặng Quốc Khánh',
      email: 'khanh.dang@partner.vn',
    });
    await vi.waitFor(() =>
      expect(shadow.querySelector('.notice.success')?.textContent).toContain('Đã ghi nhận thông tin thành công'),
    );
  });

  it('enforces PDPA consent checkbox when data-require-consent="true" and sends consentGiven + EMBED_FORM', async () => {
    const updatedEmbedSource = readFileSync(resolve('public/customer-embed.js'), 'utf8');
    const script = document.createElement('script');
    script.dataset.embedKey = 'emb_pdpa_consent_test';
    script.dataset.mode = 'capture';
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.requireConsent = 'true';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);

    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ id: 'c-pdpa' }), { status: 200 }),
    );
    vi.stubGlobal('fetch', fetchMock);

    new Function(updatedEmbedSource)();

    const mount = document.querySelector<HTMLElement>('[data-blueai-customer-embed="emb_pdpa_consent_test"]')!;
    const shadow = mount.shadowRoot!;
    shadow.querySelector<HTMLInputElement>('input[name="fullName"]')!.value = 'Phạm Hồng Nhung';
    shadow.querySelector<HTMLInputElement>('input[name="email"]')!.value = 'nhung.pham@pdpa.vn';

    // Submit without checking consent -> blocked locally with PDPA notice
    shadow.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    expect(fetchMock).not.toHaveBeenCalled();
    expect(shadow.querySelector('.notice.error')?.textContent).toContain('PDPA');

    // Check PDPA consent and submit -> sends consentGiven: true, consentSource: "EMBED_FORM"
    const consentBox = shadow.querySelector<HTMLInputElement>('input[name="consentGiven"]')!;
    consentBox.checked = true;
    shadow.querySelector('form')!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));

    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [, init] = fetchMock.mock.calls[0];
    expect(JSON.parse(init.body)).toMatchObject({
      fullName: 'Phạm Hồng Nhung',
      email: 'nhung.pham@pdpa.vn',
      consentGiven: true,
      consentSource: 'EMBED_FORM',
    });
  });

  it('loads customer profile in profile mode with X-Embed-Viewer-Token header only and neutralizes untrusted XSS strings', async () => {
    const script = document.createElement('script');
    script.dataset.embedKey = 'emb_profile_test';
    script.dataset.mode = 'profile';
    script.dataset.externalId = 'CUS-XSS-99';
    script.dataset.viewerToken = 'vtok1.scoped_payload.hmac_sig';
    script.dataset.apiToken = 'bai_cust_legacy_ignored';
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
    expect(calledInit.headers['X-Embed-Viewer-Token']).toBe('vtok1.scoped_payload.hmac_sig');
    expect(calledInit.headers['X-Customer-Api-Key']).toBeUndefined();
    expect(calledInit.headers['Authorization']).toBeUndefined();

    // Verify XSS string is rendered strictly as literal text, with zero injected <img> or <script> tags
    expect(shadow.textContent).toContain(xssPayload);
    expect(shadow.querySelector('img')).toBeNull();
    expect(shadow.querySelector('script')).toBeNull();
  });

  it('rejects CSS-injection primaryColor in FE/public/widget.js while allowing valid hex colors', () => {
    const maliciousScript = document.createElement('script');
    maliciousScript.dataset.botKey = 'bot-css-injection-test';
    maliciousScript.dataset.primaryColor = '#ff0000; } .panel { display: flex; background: url(https://evil.example/leak)';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(maliciousScript);

    new Function(chatWidgetSource)();

    const maliciousMount = document.querySelector<HTMLElement>('[data-blueai-widget="bot-css-injection-test"]')!;
    const maliciousCss = maliciousMount.shadowRoot!.querySelector('style')!.textContent!;
    expect(maliciousCss).toContain('--blueai-primary: #1e4fd8;');
    expect(maliciousCss).not.toContain('evil.example');

    const validScript = document.createElement('script');
    validScript.dataset.botKey = 'bot-valid-hex-test';
    validScript.dataset.primaryColor = '#0f766e';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(validScript);

    new Function(chatWidgetSource)();

    const validMount = document.querySelector<HTMLElement>('[data-blueai-widget="bot-valid-hex-test"]')!;
    const validCss = validMount.shadowRoot!.querySelector('style')!.textContent!;
    expect(validCss).toContain('--blueai-primary: #0f766e;');
  });
});
