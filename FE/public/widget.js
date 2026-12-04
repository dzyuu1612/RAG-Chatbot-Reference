(() => {
  const script = document.currentScript;
  if (!script || script.dataset.blueAiMounted === 'true') return;
  script.dataset.blueAiMounted = 'true';

  const botKey = script.dataset.botKey;
  if (!botKey) {
    console.error('[BlueAI Widget] Missing data-bot-key.');
    return;
  }

  const apiBase = (script.dataset.apiBase || new URL(script.src || window.location.href, window.location.href).origin).replace(/\/$/, '');
  const rawColor = (script.dataset.primaryColor || '#1e4fd8').trim();
  const primaryColor = /^#[0-9a-fA-F]{3,8}$/.test(rawColor) ? rawColor : '#1e4fd8';
  const title = script.dataset.title || 'Trợ lý BlueAI';
  const sanitizeText = (value, maxLen = 160) => (typeof value === 'string' ? value.trim().slice(0, maxLen) : '');
  const initialCustomerAttrs = {
    externalId: sanitizeText(script.dataset.customerExternalId, 120),
    fullName: sanitizeText(script.dataset.customerName, 120),
    email: sanitizeText(script.dataset.customerEmail, 160),
    phone: sanitizeText(script.dataset.customerPhone, 40),
    company: sanitizeText(script.dataset.customerCompany, 160),
    country: sanitizeText(script.dataset.customerCountry, 80),
  };
  const resolveSourceUrl = () => {
    try {
      const currentUrl = new URL(window.location.href);
      currentUrl.username = '';
      currentUrl.password = '';
      return currentUrl.toString().slice(0, 2000);
    } catch {
      return typeof window.location?.href === 'string' ? window.location.href.slice(0, 2000) : '';
    }
  };
  const mount = document.createElement('div');
  mount.setAttribute('data-blueai-widget', botKey);
  document.body.appendChild(mount);
  const root = mount.attachShadow({ mode: 'open' });

  const style = document.createElement('style');
  style.textContent = `
    :host { --blueai-primary: ${primaryColor}; color: #0f172a; font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif; }
    * { box-sizing: border-box; }
    button, input { font: inherit; }
    .launcher { position: fixed; right: 22px; bottom: 22px; z-index: 2147483000; width: 58px; height: 58px; border: 0; border-radius: 20px; color: white; background: var(--blueai-primary); box-shadow: 0 18px 45px rgba(15, 23, 42, .28); cursor: pointer; display: grid; place-items: center; transition: transform .2s ease; }
    .launcher:hover { transform: translateY(-2px); }
    .launcher svg { width: 27px; height: 27px; }
    .panel { position: fixed; right: 22px; bottom: 92px; z-index: 2147483000; width: min(390px, calc(100vw - 24px)); height: min(620px, calc(100vh - 118px)); overflow: hidden; border: 1px solid #dbe4f0; border-radius: 24px; background: white; box-shadow: 0 24px 70px rgba(15, 23, 42, .25); display: none; flex-direction: column; }
    .panel.open { display: flex; animation: blueai-in .18s ease-out; }
    @keyframes blueai-in { from { opacity: 0; transform: translateY(10px) scale(.98); } }
    .header { order: 1; display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 16px 18px; color: white; background: linear-gradient(135deg, var(--blueai-primary), #0891b2); }
    .header-actions { display: flex; align-items: center; gap: 4px; }
    .identity { display: flex; align-items: center; gap: 11px; min-width: 0; }
    .avatar { width: 38px; height: 38px; flex: 0 0 auto; border-radius: 14px; background: rgba(255,255,255,.18); display: grid; place-items: center; font-weight: 900; }
    .name { margin: 0; font-size: 14px; font-weight: 800; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .status { margin: 2px 0 0; font-size: 11px; opacity: .8; }
    .contact-toggle { border: 0; border-radius: 10px; background: rgba(255,255,255,.14); color: white; height: 32px; padding: 0 9px; cursor: pointer; font-size: 11px; font-weight: 700; display: inline-flex; align-items: center; gap: 5px; }
    .contact-toggle:hover { background: rgba(255,255,255,.24); }
    .contact-toggle svg { width: 14px; height: 14px; }
    .close { border: 0; border-radius: 10px; background: transparent; color: white; width: 34px; height: 34px; cursor: pointer; font-size: 24px; line-height: 1; }
    .close:hover { background: rgba(255,255,255,.14); }
    .messages { order: 2; flex: 1; overflow: auto; padding: 18px 14px; background: #f8fafc; }
    .row { display: flex; margin: 0 0 12px; }
    .row.user { justify-content: flex-end; }
    .bubble { max-width: 84%; padding: 10px 13px; border-radius: 16px; background: white; border: 1px solid #e2e8f0; box-shadow: 0 3px 12px rgba(15,23,42,.04); font-size: 13px; line-height: 1.55; white-space: pre-wrap; overflow-wrap: anywhere; }
    .row.user .bubble { color: white; border-color: transparent; background: var(--blueai-primary); border-bottom-right-radius: 5px; }
    .row.assistant .bubble { border-bottom-left-radius: 5px; }
    .contact-drawer { order: 4; display: none; grid-template-columns: 1fr 1fr; gap: 6px; padding: 10px 12px; border-top: 1px solid #e2e8f0; background: #f1f5f9; }
    .contact-drawer.open { display: grid; }
    .contact-field { width: 100%; min-width: 0; border: 1px solid #cbd5e1; border-radius: 10px; padding: 7px 9px; font-size: 12px; color: #0f172a; background: white; outline: none; }
    .contact-field:focus { border-color: var(--blueai-primary); }
    .composer { order: 5; display: flex; align-items: end; gap: 8px; padding: 12px; border-top: 1px solid #e2e8f0; background: white; }
    .input { flex: 1; min-width: 0; border: 1px solid #cbd5e1; border-radius: 14px; padding: 10px 12px; color: #0f172a; background: white; outline: none; }
    .input:focus { border-color: var(--blueai-primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--blueai-primary) 16%, transparent); }
    .send { width: 41px; height: 41px; flex: 0 0 auto; border: 0; border-radius: 13px; color: white; background: var(--blueai-primary); cursor: pointer; display: grid; place-items: center; }
    .send:disabled { opacity: .45; cursor: wait; }
    .send svg { width: 18px; height: 18px; }
    .notice { order: 3; padding: 8px 12px; background: #fff7ed; color: #9a3412; border-top: 1px solid #fed7aa; font-size: 11px; display: none; }
    .notice.visible { display: block; }
    @media (max-width: 520px) { .panel { right: 12px; bottom: 82px; height: calc(100vh - 96px); } .launcher { right: 14px; bottom: 14px; } }
    @media (prefers-reduced-motion: reduce) { .panel.open { animation: none; } .launcher { transition: none; } }
  `;
  root.appendChild(style);

  const icon = (path) => {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    const shape = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    shape.setAttribute('d', path);
    svg.appendChild(shape);
    return svg;
  };

  const launcher = document.createElement('button');
  launcher.type = 'button';
  launcher.className = 'launcher';
  launcher.setAttribute('aria-label', `Mở ${title}`);
  launcher.appendChild(icon('M21 15a4 4 0 0 1-4 4H8l-5 3V7a4 4 0 0 1 4-4h10a4 4 0 0 1 4 4z'));
  root.appendChild(launcher);

  const panel = document.createElement('section');
  panel.className = 'panel';
  panel.setAttribute('role', 'dialog');
  panel.setAttribute('aria-label', title);
  root.appendChild(panel);

  const header = document.createElement('header');
  header.className = 'header';
  const identity = document.createElement('div');
  identity.className = 'identity';
  const avatar = document.createElement('div');
  avatar.className = 'avatar';
  avatar.textContent = 'b';
  const identityText = document.createElement('div');
  const name = document.createElement('p');
  name.className = 'name';
  name.textContent = title;
  const status = document.createElement('p');
  status.className = 'status';
  status.textContent = 'Sẵn sàng hỗ trợ';
  identityText.append(name, status);
  identity.append(avatar, identityText);
  const headerActions = document.createElement('div');
  headerActions.className = 'header-actions';
  const contactToggle = document.createElement('button');
  contactToggle.type = 'button';
  contactToggle.className = 'contact-toggle';
  contactToggle.setAttribute('aria-label', 'Thông tin liên hệ');
  contactToggle.setAttribute('aria-expanded', 'false');
  contactToggle.appendChild(icon('M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2 M12 3a4 4 0 1 0 0 8 4 4 0 0 0 0-8z'));
  const contactToggleLabel = document.createElement('span');
  contactToggleLabel.textContent = 'Liên hệ';
  contactToggle.appendChild(contactToggleLabel);
  const close = document.createElement('button');
  close.type = 'button';
  close.className = 'close';
  close.setAttribute('aria-label', 'Đóng trợ lý');
  close.textContent = '×';
  headerActions.append(contactToggle, close);
  header.append(identity, headerActions);
  panel.appendChild(header);

  const messages = document.createElement('div');
  messages.className = 'messages';
  messages.setAttribute('aria-live', 'polite');
  panel.appendChild(messages);

  const notice = document.createElement('div');
  notice.className = 'notice';
  panel.appendChild(notice);

  const form = document.createElement('form');
  form.className = 'composer';
  const input = document.createElement('input');
  input.className = 'input';
  input.type = 'text';
  input.maxLength = 2000;
  input.placeholder = 'Nhập câu hỏi…';
  input.setAttribute('aria-label', 'Tin nhắn');
  const send = document.createElement('button');
  send.className = 'send';
  send.type = 'submit';
  send.setAttribute('aria-label', 'Gửi tin nhắn');
  send.appendChild(icon('m22 2-7 20-4-9-9-4Z M22 2 11 13'));
  form.append(input, send);
  panel.appendChild(form);

  // Append optional inline contact fields AFTER form so `shadow.querySelector('input')`
  // always resolves to the primary chat composer input for backward compatibility.
  const contactDrawer = document.createElement('div');
  contactDrawer.className = 'contact-drawer';
  contactDrawer.setAttribute('aria-label', 'Thông tin liên hệ của bạn');
  const createContactField = (fieldKey, placeholder, label, initialValue, type = 'text', maxLen = 160) => {
    const field = document.createElement('input');
    field.type = type;
    field.className = 'contact-field';
    field.dataset.contactField = fieldKey;
    field.maxLength = maxLen;
    field.placeholder = placeholder;
    field.setAttribute('aria-label', label);
    field.value = initialValue;
    return field;
  };
  const contactNameInput = createContactField('fullName', 'Họ và tên', 'Họ và tên', initialCustomerAttrs.fullName, 'text', 120);
  const contactEmailInput = createContactField('email', 'Email liên hệ', 'Email liên hệ', initialCustomerAttrs.email, 'email', 160);
  const contactPhoneInput = createContactField('phone', 'Số điện thoại', 'Số điện thoại', initialCustomerAttrs.phone, 'tel', 40);
  const contactCompanyInput = createContactField('company', 'Công ty / Tổ chức', 'Công ty', initialCustomerAttrs.company, 'text', 160);
  contactDrawer.append(contactNameInput, contactEmailInput, contactPhoneInput, contactCompanyInput);
  if (script.dataset.collectContact === 'true') {
    contactDrawer.classList.add('open');
    contactToggle.setAttribute('aria-expanded', 'true');
  }
  contactToggle.addEventListener('click', () => {
    const isOpen = contactDrawer.classList.toggle('open');
    contactToggle.setAttribute('aria-expanded', String(isOpen));
  });
  panel.appendChild(contactDrawer);

  const buildCustomerContext = () => {
    const externalId = initialCustomerAttrs.externalId;
    const fullName = sanitizeText(contactNameInput.value, 120) || initialCustomerAttrs.fullName;
    const email = sanitizeText(contactEmailInput.value, 160) || initialCustomerAttrs.email;
    const phone = sanitizeText(contactPhoneInput.value, 40) || initialCustomerAttrs.phone;
    const company = sanitizeText(contactCompanyInput.value, 160) || initialCustomerAttrs.company;
    const country = initialCustomerAttrs.country;

    const context = {};
    if (externalId) context.externalId = externalId;
    if (fullName) {
      context.fullName = fullName;
      context.name = fullName;
    }
    if (email) context.email = email;
    if (phone) context.phone = phone;
    if (company) context.company = company;
    if (country) context.country = country;
    return Object.keys(context).length > 0 ? context : undefined;
  };

  const buildWidgetMetadata = () => {
    const metadata = {};
    const sourceUrl = resolveSourceUrl();
    if (sourceUrl) metadata.sourceUrl = sourceUrl;
    const customerContext = buildCustomerContext();
    if (customerContext) metadata.customerContext = customerContext;
    return metadata;
  };

  const COMPOSITION_END_GUARD_MS = 50;
  let initialized = false;
  let sessionId;
  let accessToken;
  let busy = false;
  let composing = false;
  let compositionEndedAt = Number.NEGATIVE_INFINITY;

  input.addEventListener('compositionstart', () => {
    composing = true;
    compositionEndedAt = Number.NEGATIVE_INFINITY;
  });
  input.addEventListener('compositionend', () => {
    composing = false;
    // Safari/WebKit can emit Enter with isComposing=false immediately after compositionend.
    compositionEndedAt = Date.now();
  });
  input.addEventListener('keydown', (event) => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    const recentlyEnded = Date.now() - compositionEndedAt < COMPOSITION_END_GUARD_MS;
    if (event.shiftKey || composing || recentlyEnded || event.isComposing || event.keyCode === 229 || event.repeat) return;
    form.requestSubmit();
  });

  const addMessage = (role, text) => {
    const row = document.createElement('div');
    row.className = `row ${role}`;
    const bubble = document.createElement('div');
    bubble.className = 'bubble';
    bubble.textContent = text;
    row.appendChild(bubble);
    messages.appendChild(row);
    messages.scrollTop = messages.scrollHeight;
  };

  const showError = (message) => {
    notice.textContent = message;
    notice.classList.add('visible');
  };

  const resetSession = () => {
    initialized = false;
    sessionId = undefined;
    accessToken = undefined;
  };

  const readRetryAfterSeconds = (response) => {
    const retryAfter = Number.parseInt(response.headers.get('Retry-After') || '60', 10);
    return Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter : 60;
  };

  const errorWithLanguage = (message, contentLanguage) => {
    const error = new Error(message);
    error.contentLanguage = contentLanguage;
    return error;
  };

  const sessionExpiredMessage = (thaiInput, russianInput, contentLanguage, reconnectError) => {
    if (thaiInput || contentLanguage === 'th-TH') {
      return 'เซสชันแชตหมดอายุ กรุณาส่งข้อความอีกครั้งเพื่อเริ่มแชตใหม่';
    }
    if (russianInput || contentLanguage === 'ru-RU') {
      return 'Сеанс чата истёк. Отправьте сообщение ещё раз, чтобы начать новый чат.';
    }
    if (contentLanguage === 'fr-FR') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'fr-FR') {
        return `La session de chat a expiré. ${reconnectError.message}`;
      }
      return 'La session de chat a expiré. Veuillez renvoyer votre message pour démarrer une nouvelle session.';
    }
    if (reconnectError instanceof Error && reconnectError.message) {
      return `Phiên chat đã hết hạn. ${reconnectError.message}`;
    }
    return 'Phiên chat đã hết hạn. Vui lòng gửi lại tin nhắn để bắt đầu phiên mới.';
  };

  const openSession = async (announceWelcome = true) => {
    status.textContent = 'Đang kết nối…';
    notice.classList.remove('visible');
    const sessionMetadata = buildWidgetMetadata();
    const response = await fetch(`${apiBase}/api/v1/widget/${encodeURIComponent(botKey)}/sessions`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(sessionMetadata),
    });
    const sessionLanguage = response.headers.get('Content-Language');
    if (response.status === 429) {
      const seconds = readRetryAfterSeconds(response);
      const message = sessionLanguage === 'fr-FR'
        ? `Trop de requêtes. Veuillez réessayer dans ${seconds} seconde${seconds > 1 ? 's' : ''}.`
        : sessionLanguage === 'ru-RU' ? `Слишком много запросов. Повторите попытку через ${seconds} сек.`
        : sessionLanguage === 'th-TH' ? `คุณส่งคำขอเร็วเกินไป กรุณาลองอีกครั้งใน ${seconds} วินาที`
        : `Bạn đang gửi yêu cầu quá nhanh. Vui lòng thử lại sau ${seconds} giây.`;
      throw errorWithLanguage(message, sessionLanguage);
    }
    if (!response.ok) {
      const message = sessionLanguage === 'fr-FR'
        ? 'Le chatbot n’est pas encore publié ou est temporairement indisponible.'
        : sessionLanguage === 'ru-RU' ? 'Чат-бот ещё не опубликован или временно недоступен.'
        : sessionLanguage === 'th-TH' ? 'แชตบอทยังไม่เปิดใช้งานหรือไม่พร้อมให้บริการชั่วคราว'
        : 'Chatbot chưa được phát hành hoặc tạm thời không khả dụng.';
      throw errorWithLanguage(message, sessionLanguage);
    }
    const session = await response.json();
    sessionId = session.sessionId;
    accessToken = session.accessToken;
    initialized = true;
    status.textContent = 'Sẵn sàng hỗ trợ';
    if (announceWelcome && session.welcome && session.welcome.message) addMessage('assistant', session.welcome.message);
  };

  const initialize = async () => {
    if (initialized || busy) return;
    busy = true;
    send.disabled = true;
    try {
      await openSession(messages.children.length === 0);
    } catch (error) {
      resetSession();
      status.textContent = 'Không thể kết nối';
      showError(error instanceof Error ? error.message : 'Không thể khởi tạo phiên chat.');
    } finally {
      busy = false;
      send.disabled = false;
    }
  };

  launcher.addEventListener('click', () => {
    panel.classList.toggle('open');
    const open = panel.classList.contains('open');
    launcher.setAttribute('aria-label', open ? `Đóng ${title}` : `Mở ${title}`);
    if (open) {
      void initialize();
      window.setTimeout(() => input.focus(), 0);
    }
  });
  close.addEventListener('click', () => {
    panel.classList.remove('open');
    launcher.focus();
  });

  // A failed network read does not prove that the server did not process the
  // request. Retry once with the same requestId so the backend can safely
  // return its idempotent result instead of spending another LLM call.
  const sendRuntimeMessage = async (requestId, message) => {
    const url = `${apiBase}/api/v1/runtime/sessions/${encodeURIComponent(sessionId)}/messages`;
    const metadata = buildWidgetMetadata();
    const options = {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Widget-Token': accessToken },
      body: JSON.stringify({ requestId, message, ...metadata }),
    };
    try {
      return await fetch(url, options);
    } catch (firstError) {
      if (!(firstError instanceof TypeError)) throw firstError;
      await new Promise((resolve) => window.setTimeout(resolve, 500));
      return fetch(url, options);
    }
  };

  const createRequestId = () => (
    window.crypto && window.crypto.randomUUID
      ? window.crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(16).slice(2)}`
  );

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const draft = input.value;
    const message = draft.trim();
    if (!message || busy) return;
    if (!initialized) await initialize();
    if (!initialized || !sessionId || !accessToken) return;

    busy = true;
    send.disabled = true;
    notice.classList.remove('visible');
    status.textContent = 'Đang trả lời…';
    try {
      let response = await sendRuntimeMessage(createRequestId(), message);
      const thaiInput = /[\u0E01-\u0E5B]/u.test(message);
      const russianInput = /\p{Script=Cyrillic}/u.test(message);
      const initialLanguage = response.headers.get('Content-Language');
      if (response.status === 401 || response.status === 410) {
        resetSession();
        try {
          await openSession(false);
        } catch (reconnectError) {
          const reconnectLanguage = (reconnectError && typeof reconnectError === 'object' ? reconnectError.contentLanguage : undefined)
            || initialLanguage;
          throw new Error(sessionExpiredMessage(thaiInput, russianInput, reconnectLanguage, reconnectError));
        }
        status.textContent = 'Đang trả lời…';
        response = await sendRuntimeMessage(createRequestId(), message);
      }
      if (!response.ok && response.status === 429) {
        const seconds = readRetryAfterSeconds(response);
        const contentLanguage = response.headers.get('Content-Language');
        if (contentLanguage === 'th-TH') {
          throw new Error(`ถึงขีดจำกัดการส่งข้อความ กรุณาลองอีกครั้งใน ${seconds} วินาที`);
        }
        if (contentLanguage === 'ru-RU') {
          throw new Error(`Достигнут лимит запросов. Повторите попытку через ${seconds} сек.`);
        }
        if (contentLanguage === 'fr-FR') {
          throw new Error(`Limite d’envoi atteinte. Veuillez réessayer dans ${seconds} seconde${seconds > 1 ? 's' : ''}.`);
        }
        throw new Error(`Bạn đang gửi tin nhắn quá nhanh. Vui lòng thử lại sau ${seconds} giây.`);
      }
      if (response.status === 401 || response.status === 410) {
        resetSession();
        const contentLanguage = response.headers.get('Content-Language') || initialLanguage;
        throw new Error(sessionExpiredMessage(thaiInput, russianInput, contentLanguage));
      }
      if (!response.ok) {
        const contentLanguage = response.headers.get('Content-Language');
        if (contentLanguage === 'th-TH') {
          throw new Error('ส่งข้อความไม่ได้ กรุณาลองอีกครั้งในภายหลัง');
        }
        if (contentLanguage === 'ru-RU') {
          throw new Error('Не удалось отправить сообщение. Попробуйте позже.');
        }
        if (contentLanguage === 'fr-FR') {
          throw new Error('Impossible d’envoyer le message. Veuillez réessayer plus tard.');
        }
        throw new Error('Không thể gửi tin nhắn.');
      }
      const payload = await response.json();
      if (input.value === draft) input.value = '';
      addMessage('user', message);
      addMessage('assistant', payload.result.message);
      status.textContent = 'Sẵn sàng hỗ trợ';
    } catch (error) {
      status.textContent = 'Có lỗi kết nối';
      showError(error instanceof Error ? error.message : 'Không thể gửi tin nhắn.');
    } finally {
      busy = false;
      send.disabled = false;
      input.focus();
    }
  });
})();
