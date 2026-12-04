(() => {
  const script = document.currentScript;
  if (!script || script.dataset.blueAiCustomerMounted === 'true') return;
  script.dataset.blueAiCustomerMounted = 'true';

  const embedKey = (script.dataset.embedKey || '').trim();
  if (!embedKey) {
    console.error('[BlueAI Customer Embed] Missing data-embed-key.');
    return;
  }

  const rawMode = (script.dataset.mode || 'capture').trim().toLowerCase();
  const mode = rawMode === 'profile' ? 'profile' : 'capture';
  const externalId = (script.dataset.externalId || '').trim();
  const viewerToken = (script.dataset.viewerToken || '').trim();
  const rawColor = (script.dataset.primaryColor || '#1e4fd8').trim();
  const primaryColor = /^#[0-9a-fA-F]{3,8}$/.test(rawColor) ? rawColor : '#1e4fd8';
  const customTitle = (script.dataset.title || '').trim();
  const targetSelector = (script.dataset.target || '').trim();
  const requireConsent = (script.dataset.requireConsent || '').trim().toLowerCase() === 'true';

  let fallbackOrigin = '';
  try {
    fallbackOrigin = script.src
      ? new URL(script.src, window.location.href).origin
      : window.location.origin;
  } catch {
    fallbackOrigin = window.location.origin || '';
  }
  const apiBase = (script.dataset.apiBase || fallbackOrigin).replace(/\/+$/, '');

  const mount = document.createElement('div');
  mount.setAttribute('data-blueai-customer-embed', embedKey);
  mount.setAttribute('data-blueai-customer-mode', mode);

  let targetEl = null;
  if (targetSelector) {
    try {
      targetEl = document.querySelector(targetSelector);
    } catch {
      targetEl = null;
    }
  }

  if (targetEl) {
    targetEl.appendChild(mount);
  } else if (script.parentNode && script.parentNode !== document.head) {
    script.parentNode.insertBefore(mount, script.nextSibling);
  } else {
    document.body.appendChild(mount);
  }

  const root = mount.attachShadow({ mode: 'open' });

  const style = document.createElement('style');
  style.textContent = `
    :host {
      --blueai-primary: ${primaryColor};
      display: block;
      color: #0f172a;
      font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif;
    }
    * { box-sizing: border-box; }
    .card {
      width: 100%;
      max-width: 480px;
      border: 1px solid #dbe4f0;
      border-radius: 20px;
      background: #ffffff;
      box-shadow: 0 16px 40px rgba(15, 23, 42, 0.08);
      overflow: hidden;
    }
    .header {
      padding: 16px 20px;
      color: #ffffff;
      background: linear-gradient(135deg, var(--blueai-primary), #0891b2);
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 12px;
    }
    .brand {
      display: flex;
      align-items: center;
      gap: 10px;
      min-width: 0;
    }
    .badge-logo {
      width: 34px;
      height: 34px;
      border-radius: 11px;
      background: rgba(255, 255, 255, 0.2);
      display: grid;
      place-items: center;
      font-weight: 900;
      font-size: 15px;
      flex-shrink: 0;
    }
    .title {
      margin: 0;
      font-size: 15px;
      font-weight: 800;
      line-height: 1.25;
    }
    .subtitle {
      margin: 2px 0 0;
      font-size: 11.5px;
      opacity: 0.88;
    }
    .body {
      padding: 18px 20px;
    }
    .field {
      margin-bottom: 12px;
    }
    .label {
      display: block;
      margin-bottom: 5px;
      font-size: 12px;
      font-weight: 600;
      color: #334155;
    }
    .input, .textarea {
      width: 100%;
      border: 1px solid #cbd5e1;
      border-radius: 12px;
      padding: 9px 12px;
      font: inherit;
      font-size: 13px;
      color: #0f172a;
      background: #ffffff;
      outline: none;
    }
    .input:focus, .textarea:focus {
      border-color: var(--blueai-primary);
      box-shadow: 0 0 0 3px rgba(30, 79, 216, 0.14);
    }
    .textarea {
      resize: vertical;
      min-height: 70px;
    }
    .consent-row {
      display: flex;
      align-items: flex-start;
      gap: 8px;
      margin-bottom: 12px;
      font-size: 12px;
      line-height: 1.45;
      color: #334155;
      cursor: pointer;
    }
    .consent-checkbox {
      margin-top: 2px;
      accent-color: var(--blueai-primary);
      flex-shrink: 0;
    }
    .submit-btn {
      width: 100%;
      border: 0;
      border-radius: 12px;
      padding: 11px 16px;
      font: inherit;
      font-size: 13px;
      font-weight: 700;
      color: #ffffff;
      background: var(--blueai-primary);
      cursor: pointer;
      transition: opacity 0.15s ease;
    }
    .submit-btn:disabled {
      opacity: 0.55;
      cursor: wait;
    }
    .notice {
      margin-bottom: 12px;
      padding: 10px 12px;
      border-radius: 12px;
      font-size: 12px;
      line-height: 1.45;
      display: none;
    }
    .notice.visible { display: block; }
    .notice.error {
      background: #fff1f2;
      color: #be123c;
      border: 1px solid #fecdd3;
    }
    .notice.success {
      background: #ecfdf5;
      color: #047857;
      border: 1px solid #a7f3d0;
    }
    .profile-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 10px;
      margin-top: 12px;
    }
    .kv {
      padding: 9px 11px;
      border-radius: 12px;
      background: #f8fafc;
      border: 1px solid #e2e8f0;
    }
    .kv-label {
      margin: 0;
      font-size: 10.5px;
      font-weight: 600;
      color: #64748b;
      text-transform: uppercase;
    }
    .kv-value {
      margin: 3px 0 0;
      font-size: 12.5px;
      font-weight: 600;
      color: #0f172a;
      overflow-wrap: anywhere;
    }
    .pill-row {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-top: 10px;
    }
    .pill {
      display: inline-flex;
      align-items: center;
      padding: 3px 9px;
      border-radius: 999px;
      font-size: 11px;
      font-weight: 700;
      background: #eff6ff;
      color: #1d4ed8;
      border: 1px solid #bfdbfe;
    }
    .summary-box {
      margin-top: 12px;
      padding: 11px 12px;
      border-radius: 12px;
      background: #f8fafc;
      border: 1px solid #e2e8f0;
      font-size: 12.5px;
      line-height: 1.5;
      color: #1e293b;
    }
  `;
  root.appendChild(style);

  const el = (tag, className, text) => {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
  };

  const card = el('section', 'card');
  card.setAttribute('role', 'region');

  const header = el('header', 'header');
  const brand = el('div', 'brand');
  const logo = el('div', 'badge-logo', 'b');
  const headingWrap = el('div');
  const defaultHeading = mode === 'profile' ? 'Hồ sơ Khách hàng 360°' : 'Để lại thông tin tư vấn';
  const titleEl = el('h3', 'title', customTitle || defaultHeading);
  const subtitleEl = el(
    'p',
    'subtitle',
    mode === 'profile' ? 'Đồng bộ trực tiếp từ BlueAI Customer Hub' : 'Chúng tôi sẽ phản hồi ngay khi nhận được yêu cầu',
  );
  headingWrap.append(titleEl, subtitleEl);
  brand.append(logo, headingWrap);
  header.appendChild(brand);
  card.appendChild(header);

  const body = el('div', 'body');
  const notice = el('div', 'notice');
  notice.setAttribute('role', 'status');
  body.appendChild(notice);
  card.appendChild(body);
  root.appendChild(card);

  const setNotice = (type, message) => {
    notice.className = `notice visible ${type}`;
    notice.textContent = message;
  };

  const clearNotice = () => {
    notice.className = 'notice';
    notice.textContent = '';
  };

  const readErrorMessage = async (response, fallback) => {
    try {
      const data = await response.json();
      if (data && typeof data.message === 'string' && data.message.trim()) return data.message;
      if (data && data.error && typeof data.error.message === 'string') return data.error.message;
    } catch {
      // Ignore non-JSON error bodies.
    }
    return fallback;
  };

  if (mode === 'capture') {
    const form = el('form', 'capture-form');

    const createField = (labelText, name, type, placeholder) => {
      const wrapper = el('div', 'field');
      const label = el('label', 'label', labelText);
      const input = document.createElement(type === 'textarea' ? 'textarea' : 'input');
      input.className = type === 'textarea' ? 'textarea' : 'input';
      input.name = name;
      if (type !== 'textarea') input.type = type;
      input.placeholder = placeholder;
      input.maxLength = type === 'textarea' ? 1000 : 190;
      label.appendChild(input);
      wrapper.appendChild(label);
      return { wrapper, input };
    };

    const fullNameField = createField('Họ và tên', 'fullName', 'text', 'Nguyễn Minh Châu');
    const emailField = createField('Email công việc', 'email', 'email', 'ban@congty.vn');
    const phoneField = createField('Số điện thoại', 'phone', 'tel', '+84 901 234 567');
    const companyField = createField('Công ty / Tổ chức', 'company', 'text', 'Công ty của bạn');
    const interestField = createField('Nhu cầu cần tư vấn', 'interestsSummary', 'textarea', 'Mô tả ngắn gọn nhu cầu của bạn...');

    const consentLabel = el('label', 'consent-row');
    const consentInput = document.createElement('input');
    consentInput.type = 'checkbox';
    consentInput.name = 'consentGiven';
    consentInput.className = 'consent-checkbox';
    const consentText = el(
      'span',
      '',
      requireConsent
        ? 'Tôi đồng ý cho phép lưu trữ và xử lý dữ liệu liên hệ theo chính sách bảo mật (PDPA / Nghị định 13). *'
        : 'Tôi đồng ý cho phép lưu trữ và xử lý dữ liệu liên hệ theo chính sách bảo mật (PDPA / Nghị định 13).',
    );
    consentLabel.append(consentInput, consentText);

    const submitBtn = el('button', 'submit-btn', 'Gửi thông tin');
    submitBtn.type = 'submit';

    form.append(
      fullNameField.wrapper,
      emailField.wrapper,
      phoneField.wrapper,
      companyField.wrapper,
      interestField.wrapper,
      consentLabel,
      submitBtn,
    );
    body.appendChild(form);

    let submitting = false;
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      if (submitting) return;
      clearNotice();

      const fullName = fullNameField.input.value.trim();
      const email = emailField.input.value.trim();
      const phone = phoneField.input.value.trim();
      const company = companyField.input.value.trim();
      const interestsSummary = interestField.input.value.trim();

      if (!fullName && !email && !phone) {
        setNotice('error', 'Vui lòng nhập ít nhất Họ tên, Email hoặc Số điện thoại.');
        return;
      }

      if (requireConsent && !consentInput.checked) {
        setNotice('error', 'Vui lòng xác nhận đồng ý xử lý dữ liệu cá nhân (PDPA) trước khi gửi.');
        return;
      }

      submitting = true;
      submitBtn.disabled = true;

      try {
        const headers = { 'Content-Type': 'application/json' };
        const payload = {
          externalId: externalId || undefined,
          fullName: fullName || undefined,
          email: email || undefined,
          phone: phone || undefined,
          company: company || undefined,
          interestsSummary: interestsSummary || undefined,
          sourceUrl: window.location.href,
          consentGiven: Boolean(consentInput.checked),
          consentSource: 'EMBED_FORM',
        };

        const response = await fetch(
          `${apiBase}/api/v1/embed/customers/${encodeURIComponent(embedKey)}/collect`,
          {
            method: 'POST',
            headers,
            body: JSON.stringify(payload),
          },
        );

        if (!response.ok) {
          const message = await readErrorMessage(response, 'Không thể gửi thông tin lúc này. Vui lòng thử lại.');
          setNotice('error', message);
          return;
        }

        form.reset();
        setNotice('success', 'Đã ghi nhận thông tin thành công! Đội ngũ tư vấn sẽ liên hệ với bạn sớm nhất.');
      } catch {
        setNotice('error', 'Không thể kết nối máy chủ BlueAI. Vui lòng kiểm tra mạng và thử lại.');
      } finally {
        submitting = false;
        submitBtn.disabled = false;
      }
    });
  } else {
    const contentBox = el('div', 'profile-container');
    body.appendChild(contentBox);

    if (!externalId) {
      setNotice('error', 'Thiếu mã khách hàng (data-external-id) để tải thẻ hồ sơ.');
      return;
    }

    const loadingText = el('p', 'subtitle', 'Đang tải thông tin khách hàng...');
    contentBox.appendChild(loadingText);

    const loadProfile = async () => {
      try {
        const headers = { Accept: 'application/json' };
        if (viewerToken) {
          headers['X-Embed-Viewer-Token'] = viewerToken;
        }

        const response = await fetch(
          `${apiBase}/api/v1/embed/customers/${encodeURIComponent(embedKey)}/profile?externalId=${encodeURIComponent(externalId)}`,
          {
            method: 'GET',
            headers,
          },
        );

        contentBox.textContent = '';
        if (!response.ok) {
          const message = await readErrorMessage(response, 'Không thể tải hồ sơ khách hàng hoặc không có quyền truy cập.');
          setNotice('error', message);
          return;
        }

        const rawData = await response.json();
        const customer = rawData && typeof rawData === 'object' && rawData.customer ? rawData.customer : rawData;

        const nameHeading = el(
          'h4',
          'title',
          (customer && (customer.fullName || customer.email || customer.externalId)) || externalId,
        );
        nameHeading.style.color = '#0f172a';
        contentBox.appendChild(nameHeading);

        const pills = el('div', 'pill-row');
        if (customer && customer.leadStatus) {
          pills.appendChild(el('span', 'pill', `Lead: ${customer.leadStatus}`));
        }
        if (customer && customer.sourceChannel) {
          pills.appendChild(el('span', 'pill', `Nguồn: ${customer.sourceChannel}`));
        }
        if (customer && typeof customer.messageCount === 'number') {
          pills.appendChild(el('span', 'pill', `${customer.messageCount} tin nhắn`));
        }
        if (Array.isArray(customer?.tags)) {
          customer.tags.forEach((tag) => {
            pills.appendChild(el('span', 'pill', `#${tag}`));
          });
        }
        contentBox.appendChild(pills);

        const grid = el('div', 'profile-grid');
        const addKv = (label, val) => {
          const box = el('div', 'kv');
          box.append(el('p', 'kv-label', label), el('p', 'kv-value', val || '—'));
          grid.appendChild(box);
        };

        addKv('Email', customer?.email);
        addKv('Điện thoại', customer?.phone);
        addKv('Công ty', customer?.company);
        addKv('Quốc gia', customer?.country);

        if (customer?.customAttributes && typeof customer.customAttributes === 'object') {
          Object.entries(customer.customAttributes).forEach(([k, v]) => {
            const formatted = v === null || v === undefined ? '—' : typeof v === 'object' ? JSON.stringify(v) : String(v);
            addKv(k, formatted);
          });
        }
        contentBox.appendChild(grid);

        const summaryText = customer?.interestsSummary || customer?.lastMessagePreview;
        if (summaryText) {
          const summary = el('div', 'summary-box', `Nhu cầu: ${summaryText}`);
          contentBox.appendChild(summary);
        }
      } catch {
        contentBox.textContent = '';
        setNotice('error', 'Không thể kết nối máy chủ BlueAI để tải hồ sơ khách hàng.');
      }
    };

    void loadProfile();
  }
})();
