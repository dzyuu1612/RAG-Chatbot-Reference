(() => {
  const script = document.currentScript;
  if (!script || script.dataset.blueAiMounted === 'true') return;
  script.dataset.blueAiMounted = 'true';

  const botKey = script.dataset.botKey;
  if (!botKey) {
    console.error('[BlueAI Widget] Missing data-bot-key.');
    return;
  }

  const apiBase = (script.dataset.apiBase || new URL(script.src, window.location.href).origin).replace(/\/$/, '');
  const primaryColor = script.dataset.primaryColor || '#1e4fd8';
  const title = script.dataset.title || 'Trợ lý BlueAI';
  const mount = document.createElement('div');
  mount.setAttribute('data-blueai-widget', botKey);
  document.body.appendChild(mount);
  const root = mount.attachShadow({ mode: 'open' });

  const style = document.createElement('style');
  style.textContent = `
    :host { direction: ltr; --blueai-primary: ${primaryColor}; color: #0f172a; font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans Devanagari", "Nirmala UI", "Noto Sans Lao", "Leelawadee UI", "Noto Sans Khmer", "Khmer OS System", "Noto Sans Arabic", "Geeza Pro", Tahoma, sans-serif; }
    * { box-sizing: border-box; }
    button, input { font: inherit; }
    .launcher { position: fixed; right: 22px; bottom: 22px; z-index: 2147483000; width: 58px; height: 58px; border: 0; border-radius: 20px; color: white; background: var(--blueai-primary); box-shadow: 0 18px 45px rgba(15, 23, 42, .28); cursor: pointer; display: grid; place-items: center; transition: transform .2s ease; }
    .launcher:hover { transform: translateY(-2px); }
    .launcher svg { width: 27px; height: 27px; }
    .panel { position: fixed; right: 22px; bottom: 92px; z-index: 2147483000; width: min(390px, calc(100vw - 24px)); height: min(620px, calc(100vh - 118px)); overflow: hidden; border: 1px solid #dbe4f0; border-radius: 24px; background: white; box-shadow: 0 24px 70px rgba(15, 23, 42, .25); display: none; flex-direction: column; }
    .panel.open { display: flex; animation: blueai-in .18s ease-out; }
    @keyframes blueai-in { from { opacity: 0; transform: translateY(10px) scale(.98); } }
    .header { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 16px 18px; color: white; background: linear-gradient(135deg, var(--blueai-primary), #0891b2); }
    .identity { display: flex; align-items: center; gap: 11px; min-width: 0; }
    .avatar { width: 38px; height: 38px; flex: 0 0 auto; border-radius: 14px; background: rgba(255,255,255,.18); display: grid; place-items: center; font-weight: 900; }
    .name { margin: 0; font-size: 14px; font-weight: 800; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .status { margin: 2px 0 0; font-size: 11px; opacity: .8; }
    .close { border: 0; border-radius: 10px; background: transparent; color: white; width: 34px; height: 34px; cursor: pointer; font-size: 24px; line-height: 1; }
    .close:hover { background: rgba(255,255,255,.14); }
    .messages { flex: 1; overflow: auto; padding: 18px 14px; background: #f8fafc; }
    .row { display: flex; margin: 0 0 12px; }
    .row.user { justify-content: flex-end; }
    .bubble { max-width: 84%; padding: 10px 13px; border-radius: 16px; background: white; border: 1px solid #e2e8f0; box-shadow: 0 3px 12px rgba(15,23,42,.04); font-size: 13px; line-height: 1.7; white-space: pre-wrap; overflow-wrap: anywhere; unicode-bidi: plaintext; text-align: start; font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans Devanagari", "Nirmala UI", "Noto Sans Lao", "Leelawadee UI", "Noto Sans Khmer", "Khmer OS System", "Noto Sans Arabic", "Geeza Pro", Tahoma, sans-serif; }
    .row.user .bubble { color: white; border-color: transparent; background: var(--blueai-primary); border-bottom-right-radius: 5px; }
    .row.assistant .bubble { border-bottom-left-radius: 5px; }
    .composer { display: flex; align-items: end; gap: 8px; padding: 12px; border-top: 1px solid #e2e8f0; background: white; }
    .input { flex: 1; min-width: 0; border: 1px solid #cbd5e1; border-radius: 14px; padding: 10px 12px; color: #0f172a; background: white; outline: none; unicode-bidi: plaintext; text-align: start; }
    .input:focus { border-color: var(--blueai-primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--blueai-primary) 16%, transparent); }
    .send { width: 41px; height: 41px; flex: 0 0 auto; border: 0; border-radius: 13px; color: white; background: var(--blueai-primary); cursor: pointer; display: grid; place-items: center; }
    .send:disabled { opacity: .45; cursor: wait; }
    .send svg { width: 18px; height: 18px; }
    .notice { padding: 8px 12px; background: #fff7ed; color: #9a3412; border-top: 1px solid #fed7aa; font-size: 11px; display: none; unicode-bidi: plaintext; text-align: start; }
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
  const close = document.createElement('button');
  close.type = 'button';
  close.className = 'close';
  close.setAttribute('aria-label', 'Đóng trợ lý');
  close.textContent = '×';
  header.append(identity, close);
  panel.appendChild(header);

  const messages = document.createElement('div');
  messages.className = 'messages';
  messages.setAttribute('aria-live', 'polite');
  panel.appendChild(messages);

  const notice = document.createElement('div');
  notice.className = 'notice';
  notice.setAttribute('dir', 'auto');
  panel.appendChild(notice);

  const form = document.createElement('form');
  form.className = 'composer';
  const input = document.createElement('input');
  input.className = 'input';
  input.setAttribute('dir', 'auto');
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

  const RTL_CHAR_RE = /[\u0590-\u05FF\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]/;
  const LTR_ISLAND_SOURCE = [
    String.raw`https?:\/\/(?:[^\s<>'"،؛؟.,!?;:)]|[.,!?;:)](?=[^\s<>'"،؛؟]))+`,
    String.raw`BLU-ESIM-[A-Za-z0-9 ._-]{1,140}-[A-Fa-f0-9]{8}`,
    String.raw`[*#][0-9*#]{2,}`,
    String.raw`[A-Za-z][A-Za-z0-9+]*(?: [A-Za-z0-9+]+)*(?:\s+>\s+[A-Za-z][A-Za-z0-9+]*(?: [A-Za-z0-9+]+)*)+`,
    String.raw`(?:\d[\d.,\u066B\u066C]*|[\u0660-\u0669][\u0660-\u0669\u066B\u066C.,]*)\s*(?:VND|USD|EUR|GBP|CHF|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|BRL|INR|LAK|KHR|SAR|AED|QAR|KWD|EGP|MAD|₫|\$|€|£|¥|₩|₽|฿|₹|₭|៛)`,
    String.raw`(?:VND|USD|EUR|GBP|CHF|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|BRL|INR|LAK|KHR|\$|€|£|¥|₹|₭|៛)\s*(?:\d[\d.,\u066B\u066C]*|[\u0660-\u0669][\u0660-\u0669\u066B\u066C.,]*)`,
    String.raw`\d+(?:[.,]\d+)?\s*(?:KB|MB|GB|TB|Mbps|kbps)(?:\s*[-–/]\s*\d+(?:[.,]\d+)?\s*(?:KB|MB|GB|TB|Mbps|kbps)?)*`,
    String.raw`\b[A-Z]{2,}(?:-[A-Za-z0-9]{2,})+\b`,
    String.raw`SM-DP\+|Wi-Fi|\b(?:eSIM|APN|EID|QR|ICCID|iOS|Android|iPhone|iPad|LTE|5G|4G|3G|SIM)\b`,
  ].join('|');

  const appendTextWithLtrIslands = (bubble, text) => {
    if (!text) return;
    if (!RTL_CHAR_RE.test(text)) {
      bubble.appendChild(document.createTextNode(text));
      return;
    }
    const regex = new RegExp(LTR_ISLAND_SOURCE, 'g');
    let lastIndex = 0;
    let match;
    while ((match = regex.exec(text)) !== null) {
      if (match.index > lastIndex) {
        bubble.appendChild(document.createTextNode(text.slice(lastIndex, match.index)));
      }
      const span = document.createElement('span');
      span.setAttribute('dir', 'ltr');
      span.style.unicodeBidi = 'isolate';
      span.textContent = match[0];
      bubble.appendChild(span);
      lastIndex = regex.lastIndex;
    }
    if (lastIndex < text.length) {
      bubble.appendChild(document.createTextNode(text.slice(lastIndex)));
    }
  };

  const addMessage = (role, text) => {
    const row = document.createElement('div');
    row.className = `row ${role}`;
    const bubble = document.createElement('div');
    bubble.className = 'bubble';
    bubble.setAttribute('dir', 'auto');
    appendTextWithLtrIslands(bubble, text);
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

  const formatArabicSeconds = (seconds) => {
    if (seconds === 1) return 'ثانية واحدة';
    if (seconds === 2) return 'ثانيتين';
    if (seconds >= 3 && seconds <= 10) return `${seconds} ثوانٍ`;
    return `${seconds} ثانية`;
  };

  const openSessionRateLimitMessage = (contentLanguage, seconds) => {
    switch (contentLanguage) {
      case 'zh-TW': return `請求次數過多，請於 ${seconds} 秒後再試。`;
      case 'es-ES': return `Demasiadas solicitudes. Inténtalo de nuevo en ${seconds} segundo${seconds > 1 ? 's' : ''}.`;
      case 'pt-PT': return `Demasiados pedidos. Tente novamente dentro de ${seconds} segundo${seconds > 1 ? 's' : ''}.`;
      case 'de-DE': return `Zu viele Anfragen. Bitte versuchen Sie es in ${seconds} Sekunde${seconds > 1 ? 'n' : ''} erneut.`;
      case 'it-IT': return `Troppe richieste. Riprovi tra ${seconds} second${seconds > 1 ? 'i' : 'o'}.`;
      case 'fr-FR': return `Trop de requêtes. Veuillez réessayer dans ${seconds} seconde${seconds > 1 ? 's' : ''}.`;
      case 'ru-RU': return `Слишком много запросов. Повторите попытку через ${seconds} сек.`;
      case 'th-TH': return `คุณส่งคำขอเร็วเกินไป กรุณาลองอีกครั้งใน ${seconds} วินาที`;
      case 'hi-IN': return `बहुत अधिक अनुरोध भेजे गए हैं। कृपया ${seconds} सेकंड बाद फिर प्रयास करें।`;
      case 'lo-LA': return `ທ່ານສົ່ງຄຳຂໍໄວເກີນໄປ. ກະລຸນາລອງໃໝ່ໃນອີກ ${seconds} ວິນາທີ.`;
      case 'km-KH': return `សំណើច្រើនពេក។ សូមព្យាយាមម្តងទៀតក្នុងរយៈពេល ${seconds} វិនាទី។`;
      case 'ar-SA': return `طلبات كثيرة جداً. يُرجى المحاولة مجدداً بعد ${formatArabicSeconds(seconds)}.`;
      default: return `Bạn đang gửi yêu cầu quá nhanh. Vui lòng thử lại sau ${seconds} giây.`;
    }
  };

  const openSessionUnavailableMessage = (contentLanguage) => {
    switch (contentLanguage) {
      case 'zh-TW': return '聊天機器人尚未發布或暫時無法使用。';
      case 'es-ES': return 'El chatbot aún no está publicado o no está disponible temporalmente.';
      case 'pt-PT': return 'O chatbot ainda não foi publicado ou está temporariamente indisponível.';
      case 'de-DE': return 'Der Chatbot ist noch nicht veröffentlicht oder vorübergehend nicht verfügbar.';
      case 'it-IT': return 'Il chatbot non è ancora stato pubblicato o è temporaneamente non disponibile.';
      case 'fr-FR': return 'Le chatbot n’est pas encore publié ou est temporairement indisponible.';
      case 'ru-RU': return 'Чат-бот ещё не опубликован или временно недоступен.';
      case 'th-TH': return 'แชตบอทยังไม่เปิดใช้งานหรือไม่พร้อมให้บริการชั่วคราว';
      case 'hi-IN': return 'चैटबॉट अभी प्रकाशित नहीं हुआ है या अस्थायी रूप से उपलब्ध नहीं है।';
      case 'lo-LA': return 'ແຊັດບອດຍັງບໍ່ທັນໄດ້ເຜີຍແຜ່ ຫຼື ບໍ່ພ້ອມໃຫ້ບໍລິການຊົ່ວຄາວ.';
      case 'km-KH': return 'ឆាតបុតមិនទាន់ត្រូវបានផ្សព្វផ្សាយ ឬមិនអាចប្រើប្រាស់បានជាបណ្តោះអាសន្ន។';
      case 'ar-SA': return 'روبوت الدردشة غير منشور بعد أو غير متوفر مؤقتاً.';
      default: return 'Chatbot chưa được phát hành hoặc tạm thời không khả dụng.';
    }
  };

  const messageRateLimitMessage = (contentLanguage, seconds) => {
    switch (contentLanguage) {
      case 'zh-TW': return `傳送頻率過高，請於 ${seconds} 秒後再試。`;
      case 'th-TH': return `ถึงขีดจำกัดการส่งข้อความ กรุณาลองอีกครั้งใน ${seconds} วินาที`;
      case 'ru-RU': return `Достигнут лимит запросов. Повторите попытку через ${seconds} сек.`;
      case 'es-ES': return `Se alcanzó el límite de envíos. Inténtalo de nuevo en ${seconds} segundo${seconds > 1 ? 's' : ''}.`;
      case 'pt-PT': return `Limite de envios atingido. Tente novamente dentro de ${seconds} segundo${seconds > 1 ? 's' : ''}.`;
      case 'de-DE': return `Das Sendelimit wurde erreicht. Bitte versuchen Sie es in ${seconds} Sekunde${seconds > 1 ? 'n' : ''} erneut.`;
      case 'it-IT': return `Limite di invio raggiunto. Riprovi tra ${seconds} second${seconds > 1 ? 'i' : 'o'}.`;
      case 'fr-FR': return `Limite d’envoi atteinte. Veuillez réessayer dans ${seconds} seconde${seconds > 1 ? 's' : ''}.`;
      case 'hi-IN': return `संदेश भेजने की सीमा पूरी हो गई है। कृपया ${seconds} सेकंड बाद फिर प्रयास करें।`;
      case 'lo-LA': return `ທ່ານສົ່ງຂໍ້ຄວາມໄວເກີນໄປ. ກະລຸນາລອງໃໝ່ໃນອີກ ${seconds} ວິນາທີ.`;
      case 'km-KH': return `បានដល់ដែនកំណត់នៃការផ្ញើសារហើយ។ សូមព្យាយាមម្តងទៀតក្នុងរយៈពេល ${seconds} វិនាទី។`;
      case 'ar-SA': return `تم الوصول إلى حد الإرسال. يُرجى المحاولة مجدداً بعد ${formatArabicSeconds(seconds)}.`;
      default: return `Bạn đang gửi tin nhắn quá nhanh. Vui lòng thử lại sau ${seconds} giây.`;
    }
  };

  const messageFailedMessage = (contentLanguage) => {
    switch (contentLanguage) {
      case 'zh-TW': return '無法傳送訊息，請稍後再試。';
      case 'th-TH': return 'ส่งข้อความไม่ได้ กรุณาลองอีกครั้งในภายหลัง';
      case 'ru-RU': return 'Не удалось отправить сообщение. Попробуйте позже.';
      case 'es-ES': return 'No se pudo enviar el mensaje. Inténtalo de nuevo más tarde.';
      case 'pt-PT': return 'Não foi possível enviar a mensagem. Tente novamente mais tarde.';
      case 'de-DE': return 'Die Nachricht konnte nicht gesendet werden. Bitte versuchen Sie es später erneut.';
      case 'it-IT': return 'Impossibile inviare il messaggio. Riprovi più tardi.';
      case 'fr-FR': return 'Impossible d’envoyer le message. Veuillez réessayer plus tard.';
      case 'hi-IN': return 'संदेश नहीं भेजा जा सका। कृपया कुछ समय बाद फिर प्रयास करें।';
      case 'lo-LA': return 'ບໍ່ສາມາດສົ່ງຂໍ້ຄວາມໄດ້. ກະລຸນາລອງໃໝ່ໃນພາຍຫຼັງ.';
      case 'km-KH': return 'មិនអាចផ្ញើសារបានទេ។ សូមព្យាយាមម្តងទៀតនៅពេលក្រោយ។';
      case 'ar-SA': return 'تعذّر إرسال الرسالة. يُرجى المحاولة لاحقاً.';
      default: return 'Không thể gửi tin nhắn.';
    }
  };

  const sessionExpiredMessage = (scriptFlags, contentLanguage, reconnectError) => {
    if (scriptFlags.thaiInput || contentLanguage === 'th-TH') {
      return 'เซสชันแชตหมดอายุ กรุณาส่งข้อความอีกครั้งเพื่อเริ่มแชตใหม่';
    }
    if (scriptFlags.russianInput || contentLanguage === 'ru-RU') {
      return 'Сеанс чата истёк. Отправьте сообщение ещё раз, чтобы начать новый чат.';
    }
    if (scriptFlags.hindiInput || contentLanguage === 'hi-IN') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'hi-IN') {
        return `चैट सत्र समाप्त हो गया है। ${reconnectError.message}`;
      }
      return 'चैट सत्र समाप्त हो गया है। नया सत्र शुरू करने के लिए कृपया अपना संदेश फिर से भेजें।';
    }
    if (scriptFlags.laoInput || contentLanguage === 'lo-LA') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'lo-LA') {
        return `ເຊສຊັນແຊັດໝົດອາຍຸແລ້ວ. ${reconnectError.message}`;
      }
      return 'ເຊສຊັນແຊັດໝົດອາຍຸແລ້ວ. ກະລຸນາສົ່ງຂໍ້ຄວາມຂອງທ່ານອີກຄັ້ງເພື່ອເລີ່ມເຊສຊັນໃໝ່.';
    }
    if (scriptFlags.khmerInput || contentLanguage === 'km-KH') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'km-KH') {
        return `សម័យជជែកបានផុតកំណត់ហើយ។ ${reconnectError.message}`;
      }
      return 'សម័យជជែកបានផុតកំណត់ហើយ។ សូមផ្ញើសាររបស់លោកអ្នកម្តងទៀតដើម្បីចាប់ផ្តើមសម័យថ្មី។';
    }
    if (scriptFlags.arabicInput || contentLanguage === 'ar-SA') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'ar-SA') {
        return `انتهت صلاحية جلسة الدردشة. ${reconnectError.message}`;
      }
      return 'انتهت صلاحية جلسة الدردشة. يُرجى إعادة إرسال رسالتك لبدء جلسة جديدة.';
    }
    if (contentLanguage === 'es-ES') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'es-ES') {
        return `La sesión de chat ha expirado. ${reconnectError.message}`;
      }
      return 'La sesión de chat ha expirado. Vuelve a enviar tu mensaje para iniciar una nueva sesión.';
    }
    if (contentLanguage === 'pt-PT') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'pt-PT') {
        return `A sessão de chat expirou. ${reconnectError.message}`;
      }
      return 'A sessão de chat expirou. Reenvie a sua mensagem para iniciar uma nova sessão.';
    }
    if (contentLanguage === 'de-DE') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'de-DE') {
        return `Die Chat-Sitzung ist abgelaufen. ${reconnectError.message}`;
      }
      return 'Die Chat-Sitzung ist abgelaufen. Bitte senden Sie Ihre Nachricht erneut, um eine neue Sitzung zu starten.';
    }
    if (contentLanguage === 'it-IT') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'it-IT') {
        return `La sessione di chat è scaduta. ${reconnectError.message}`;
      }
      return 'La sessione di chat è scaduta. Invii nuovamente il messaggio per avviare una nuova sessione.';
    }
    if (contentLanguage === 'fr-FR') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'fr-FR') {
        return `La session de chat a expiré. ${reconnectError.message}`;
      }
      return 'La session de chat a expiré. Veuillez renvoyer votre message pour démarrer une nouvelle session.';
    }
    if (contentLanguage === 'zh-TW') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectError.contentLanguage === 'zh-TW') {
        return `對話工作階段已過期。${reconnectError.message}`;
      }
      return '對話工作階段已過期，請重新傳送訊息以開始新對話。';
    }
    if (reconnectError instanceof Error && reconnectError.message) {
      return `Phiên chat đã hết hạn. ${reconnectError.message}`;
    }
    return 'Phiên chat đã hết hạn. Vui lòng gửi lại tin nhắn để bắt đầu phiên mới.';
  };

  const openSession = async (announceWelcome = true) => {
    status.textContent = 'Đang kết nối…';
    notice.classList.remove('visible');
    const response = await fetch(`${apiBase}/api/v1/widget/${encodeURIComponent(botKey)}/sessions`, { method: 'POST' });
    const sessionLanguage = response.headers.get('Content-Language');
    if (response.status === 429) {
      const seconds = readRetryAfterSeconds(response);
      throw errorWithLanguage(openSessionRateLimitMessage(sessionLanguage, seconds), sessionLanguage);
    }
    if (!response.ok) {
      throw errorWithLanguage(openSessionUnavailableMessage(sessionLanguage), sessionLanguage);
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
    const options = {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Widget-Token': accessToken },
      body: JSON.stringify({ requestId, message }),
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
      const hindiInput = /[\u0900-\u097F]/u.test(message);
      const laoInput = /[\u0E80-\u0EFF]/u.test(message);
      const khmerInput = /[\u1780-\u17FF]/u.test(message);
      const arabicInput = /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]/u.test(message);
      const scriptFlags = { thaiInput, russianInput, hindiInput, laoInput, khmerInput, arabicInput };
      const initialLanguage = response.headers.get('Content-Language');
      if (response.status === 401 || response.status === 410) {
        resetSession();
        try {
          await openSession(false);
        } catch (reconnectError) {
          const reconnectLanguage = (reconnectError && typeof reconnectError === 'object' ? reconnectError.contentLanguage : undefined)
            || initialLanguage;
          throw new Error(sessionExpiredMessage(scriptFlags, reconnectLanguage, reconnectError));
        }
        status.textContent = 'Đang trả lời…';
        response = await sendRuntimeMessage(createRequestId(), message);
      }
      if (!response.ok && response.status === 429) {
        const seconds = readRetryAfterSeconds(response);
        const contentLanguage = response.headers.get('Content-Language');
        throw new Error(messageRateLimitMessage(contentLanguage, seconds));
      }
      if (response.status === 401 || response.status === 410) {
        resetSession();
        const contentLanguage = response.headers.get('Content-Language') || initialLanguage;
        throw new Error(sessionExpiredMessage(scriptFlags, contentLanguage));
      }
      if (!response.ok) {
        const contentLanguage = response.headers.get('Content-Language');
        throw new Error(messageFailedMessage(contentLanguage));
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
