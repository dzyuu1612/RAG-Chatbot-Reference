// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const widgetSource = readFileSync(resolve('public/widget.js'), 'utf8');

describe('widget.js sourceUrl, customerContext, inline contact fields, and HubCore credential isolation', () => {
  let mount: HTMLElement | null = null;
  let fetchMock: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    window.sessionStorage.clear();
    document.documentElement.lang = '';
    window.history.replaceState({}, '', '/enterprise/pricing?plan=pro');
    fetchMock = vi.fn().mockImplementation(async (url: string) =>
      new Response(
        JSON.stringify(
          /\/sessions(\?|$)/.test(String(url))
            ? { sessionId: 'sess-ctx-1', accessToken: 'widget-tok-1', welcome: { message: 'Xin chào quý khách!' } }
            : { result: { message: 'Đã nhận thông tin tư vấn.' } },
        ),
        { status: 200 },
      ),
    );
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    mount?.remove();
    mount = null;
    document.querySelectorAll('[data-blueai-widget]').forEach(el => el.remove());
    window.sessionStorage.clear();
    document.documentElement.lang = '';
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('forwards sourceUrl and optional data-customer-* attributes in session and message payloads while ignoring any HubCore attributes', async () => {
    const script = document.createElement('script');
    script.dataset.botKey = 'bot-ctx-test';
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.lang = 'vi';
    script.dataset.customerExternalId = 'CRM-8842';
    script.dataset.customerName = 'Trần Thị Minh';
    script.dataset.customerEmail = 'minh.tran@acme.vn';
    script.dataset.customerPhone = '0912345678';
    script.dataset.customerCompany = 'ACME Vietnam';
    script.dataset.customerCountry = 'VN';
    // Even if a misconfigured page adds HubCore attributes on <script>, widget.js must NEVER forward them.
    script.dataset.hubcoreUrl = 'https://secret-hubcore.internal';
    script.dataset.hubcoreApiKey = 'hc_secret_should_never_leak';

    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);
    new Function(widgetSource)();

    mount = document.querySelector<HTMLElement>('[data-blueai-widget="bot-ctx-test"]')!;
    const shadow = mount.shadowRoot!;
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();

    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Sẵn sàng hỗ trợ'));

    // Session creation request includes sourceUrl + customerContext
    const sessionCall = fetchMock.mock.calls.find(([url]) => /\/sessions(\?|$)/.test(String(url)))!;
    const sessionBody = JSON.parse(sessionCall[1].body as string);
    expect(sessionBody.sourceUrl).toContain('/enterprise/pricing?plan=pro');
    expect(sessionBody.customerContext).toEqual({
      externalId: 'CRM-8842',
      fullName: 'Trần Thị Minh',
      name: 'Trần Thị Minh',
      email: 'minh.tran@acme.vn',
      phone: '0912345678',
      company: 'ACME Vietnam',
      country: 'VN',
    });

    // Primary composer remains textarea.input
    const chatInput = shadow.querySelector<HTMLTextAreaElement>('textarea.input')!;
    expect(chatInput).not.toBeNull();
    chatInput.value = 'Cho tôi xin báo giá gói doanh nghiệp';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();

    const messageCalls = () => fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/messages'));
    await vi.waitFor(() => expect(messageCalls()).toHaveLength(1));

    const rawMessageBody = messageCalls()[0][1].body as string;
    const parsedMessageBody = JSON.parse(rawMessageBody);
    expect(parsedMessageBody).toMatchObject({
      message: 'Cho tôi xin báo giá gói doanh nghiệp',
      customerContext: {
        externalId: 'CRM-8842',
        fullName: 'Trần Thị Minh',
        email: 'minh.tran@acme.vn',
        phone: '0912345678',
        company: 'ACME Vietnam',
        country: 'VN',
      },
    });
    expect(parsedMessageBody.sourceUrl).toContain('/enterprise/pricing?plan=pro');

    // Verify HubCore URL / API key never appear in widget source, DOM, or network payloads
    expect(widgetSource).not.toMatch(/hubCoreApiKey|hubcoreApiKey|X-Api-Key/i);
    expect(rawMessageBody).not.toContain('secret-hubcore.internal');
    expect(rawMessageBody).not.toContain('hc_secret_should_never_leak');
    expect(shadow.innerHTML).not.toContain('hc_secret_should_never_leak');
  });

  it('omits customerContext when no attributes or inline contact fields are filled, and includes inline contact edits when entered', async () => {
    const script = document.createElement('script');
    script.dataset.botKey = 'bot-inline-contact';
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.lang = 'vi';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);
    new Function(widgetSource)();

    mount = document.querySelector<HTMLElement>('[data-blueai-widget="bot-inline-contact"]')!;
    const shadow = mount.shadowRoot!;
    shadow.querySelector<HTMLButtonElement>('.launcher')!.click();
    await vi.waitFor(() => expect(shadow.querySelector('.status')!.textContent).toBe('Sẵn sàng hỗ trợ'));

    const initialSessionBody = JSON.parse(fetchMock.mock.calls[0][1].body as string);
    expect(initialSessionBody.sourceUrl).toBeTruthy();
    expect(initialSessionBody.customerContext).toBeUndefined();

    // Visitor opens inline contact drawer and fills contact fields
    const toggleBtn = shadow.querySelector<HTMLButtonElement>('.contact-toggle')!;
    expect(toggleBtn.getAttribute('aria-label')).toBe('Thông tin liên hệ');
    toggleBtn.click();
    expect(shadow.querySelector('.contact-drawer')!.classList.contains('open')).toBe(true);

    shadow.querySelector<HTMLInputElement>('[data-contact-field="fullName"]')!.value = 'Lê Hoàng Nam';
    shadow.querySelector<HTMLInputElement>('[data-contact-field="email"]')!.value = 'nam.le@startup.io';
    shadow.querySelector<HTMLInputElement>('[data-contact-field="phone"]')!.value = '0988777666';

    const chatInput = shadow.querySelector<HTMLTextAreaElement>('textarea.input')!;
    chatInput.value = 'Tư vấn gói châu Á';
    shadow.querySelector<HTMLButtonElement>('.send')!.click();

    const messageCalls = () => fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/messages'));
    await vi.waitFor(() => expect(messageCalls()).toHaveLength(1));

    const sentPayload = JSON.parse(messageCalls()[0][1].body as string);
    expect(sentPayload.customerContext).toEqual({
      fullName: 'Lê Hoàng Nam',
      name: 'Lê Hoàng Nam',
      email: 'nam.le@startup.io',
      phone: '0988777666',
    });
  });

  it.each([
    ['vi', 'Liên hệ', 'Thông tin liên hệ', 'Họ và tên'],
    ['en', 'Contact', 'Contact information', 'Full name'],
    ['ja-JP', '連絡先', '連絡先情報', 'お名前'],
    ['ar-SA', 'تواصل', 'معلومات التواصل', 'الاسم الكامل'],
  ] as const)('localizes contact toggle and drawer placeholders for %s', (locale, btnText, ariaLabel, namePlaceholder) => {
    const script = document.createElement('script');
    script.dataset.botKey = `bot-contact-lang-${locale}`;
    script.dataset.apiBase = 'https://blueai.example.test';
    script.dataset.lang = locale;
    script.dataset.collectContact = 'true';
    vi.spyOn(document, 'currentScript', 'get').mockReturnValue(script);
    new Function(widgetSource)();

    mount = document.querySelector<HTMLElement>(`[data-blueai-widget="bot-contact-lang-${locale}"]`)!;
    const shadow = mount.shadowRoot!;
    const toggleBtn = shadow.querySelector<HTMLButtonElement>('.contact-toggle')!;
    expect(toggleBtn.textContent).toContain(btnText);
    expect(toggleBtn.getAttribute('aria-label')).toBe(ariaLabel);
    expect(shadow.querySelector<HTMLInputElement>('[data-contact-field="fullName"]')!.placeholder).toBe(namePlaceholder);
  });
});
