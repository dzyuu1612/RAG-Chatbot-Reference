import { describe, expect, it } from 'vitest';
import { BlueAiApiError, conversationMessageToChatMessage, ragAnswerToChatMessage, type ConversationMessageResponse, type RagAnswerResponse } from './blueAiApi';
import { chatErrorToMessage } from './chatErrors';

const upstream = 'Provider failed: API_KEY=private https://internal.example/v1 model=private-model';

describe('chat request errors', () => {
  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language'],
    ['REPLY_TRANSLATION_FAILED', 502, 'language'],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota'],
    ['AI_PROVIDER_RATE_LIMITED', 429, 'quota'],
    ['AI_PROJECT_RATE_LIMITED', 429, 'quota'],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota'],
    ['RAG_RATE_LIMITED', 429, 'quota'],
    ['SESSION_TURN_LIMIT', 429, 'quota'],
    ['UNAUTHORIZED', 401, 'access'],
    ['FORBIDDEN', 403, 'access'],
    ['CONVERSATION_NOT_FOUND', 404, 'access'],
    ['API_UNREACHABLE', 0, 'network'],
    ['LLM_REQUEST_FAILED', 502, 'service'],
    ['RAG_RETRIEVAL_FAILED', 502, 'service'],
    ['RAG_RETRIEVER_NOT_CONFIGURED', 503, 'service'],
    ['PRODUCT_UPSTREAM_FAILED', 502, 'service'],
    ['PRODUCT_CATALOG_NOT_CONFIGURED', 503, 'service'],
    ['UNKNOWN_FAILURE', 500, 'service'],
  ] as const)('categorizes %s without forwarding upstream messages', (code, status, category) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, 30));
    expect(message.error).toEqual({ category, code });
    expect(message.confidence).toBeUndefined();
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
    expect(message.content).toMatch(/vui lòng|hãy/i);
  });

  it('retains cooldown guidance and distinguishes oversized requests', () => {
    expect(chatErrorToMessage(new BlueAiApiError(upstream, 429, 'RAG_RATE_LIMITED', 30)).content).toContain('30 giây');
    expect(chatErrorToMessage(new BlueAiApiError(upstream, 413, 'AI_REQUEST_TOO_LARGE')).content).toContain('rút ngắn');
    expect(chatErrorToMessage(new BlueAiApiError(upstream, 429, 'SESSION_TURN_LIMIT')).content).toContain('hội thoại mới');
  });

  it('uses Russian for a localized 429 and still suppresses upstream details', () => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, 429, 'RAG_RATE_LIMITED', 17, 'ru-RU'));
    expect(message.content).toContain('через 17 сек.');
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY/);
    expect(message.error).toEqual({ category: 'quota', code: 'RAG_RATE_LIMITED' });
  });

  it('uses Thai for a localized 429 and suppresses the upstream error', () => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, 429, 'RAG_RATE_LIMITED', 17, 'th-TH'));
    expect(message.content).toContain('17 วินาที');
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY/);
    expect(message.error).toEqual({ category: 'quota', code: 'RAG_RATE_LIMITED' });
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /français/i],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /trop long/i],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /limite de messages/i],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /quota d’utilisation/i],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 secondes/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /patienter/i],
    ['API_UNREACHABLE', 0, 'network', undefined, /Connexion impossible/i],
    ['UNAUTHORIZED', 401, 'access', undefined, /session a expiré/i],
    ['FORBIDDEN', 403, 'access', undefined, /autre conversation/i],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /temporairement indisponible/i],
  ] as const)('localizes French %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'fr-FR'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /español/i],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /demasiado largo/i],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /límite de mensajes/i],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /cuota de uso de IA/i],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 segundo\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 segundos\./],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /Espera un momento/i],
    ['API_UNREACHABLE', 0, 'network', undefined, /No se pudo conectar/i],
    ['UNAUTHORIZED', 401, 'access', undefined, /sesión ha expirado/i],
    ['FORBIDDEN', 403, 'access', undefined, /otra conversación/i],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /otra conversación/i],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /temporalmente/i],
  ] as const)('localizes Spanish %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'es-ES'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /português/i],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /demasiado longa/i],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /limite de mensagens/i],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /quota de utilização de IA/i],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 segundo\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 segundos\./],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /Aguarde um momento/i],
    ['API_UNREACHABLE', 0, 'network', undefined, /Não foi possível ligar/i],
    ['UNAUTHORIZED', 401, 'access', undefined, /sessão expirou/i],
    ['FORBIDDEN', 403, 'access', undefined, /outra conversa/i],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /outra conversa/i],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /temporariamente indisponível/i],
  ] as const)('localizes Portuguese %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'pt-PT'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /Deutsch/i],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /zu lang/i],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /Nachrichtenlimit/i],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /KI-Nutzungskontingent/i],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 Sekunde\b/],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 Sekunden\b/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /warten Sie einen Moment/i],
    ['API_UNREACHABLE', 0, 'network', undefined, /Internetverbindung/i],
    ['UNAUTHORIZED', 401, 'access', undefined, /Sitzung ist abgelaufen/i],
    ['FORBIDDEN', 403, 'access', undefined, /andere Unterhaltung/i],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /andere Unterhaltung/i],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /vorübergehend nicht verfügbar/i],
  ] as const)('localizes German %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'de-DE'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /italiano/i],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /troppo lungo/i],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /limite di messaggi/i],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /quota di utilizzo/i],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 secondo\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 secondi\./],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /Attenda un momento/i],
    ['API_UNREACHABLE', 0, 'network', undefined, /connessione Internet/i],
    ['UNAUTHORIZED', 401, 'access', undefined, /sessione è scaduta/i],
    ['FORBIDDEN', 403, 'access', undefined, /altra conversazione/i],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /altra conversazione/i],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /temporaneamente non disponibile/i],
  ] as const)('localizes Italian %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'it-IT'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /繁體中文/],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /過長/],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /上限/],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /額度/],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 秒/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /稍候再試/],
    ['API_UNREACHABLE', 0, 'network', undefined, /網路連線/],
    ['UNAUTHORIZED', 401, 'access', undefined, /工作階段已過期/],
    ['FORBIDDEN', 403, 'access', undefined, /無法存取此對話/],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /無法存取此對話/],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /暫時無法使用/],
  ] as const)('localizes Traditional Chinese %s (%i) without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'zh-TW'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it('distinguishes 401 session expiry from 403/404 access errors in Russian and Thai', () => {
    const ru401 = chatErrorToMessage(new BlueAiApiError(upstream, 401, 'UNAUTHORIZED', undefined, 'ru-RU'));
    const ru403 = chatErrorToMessage(new BlueAiApiError(upstream, 403, 'FORBIDDEN', undefined, 'ru-RU'));
    expect(ru401.content).not.toBe(ru403.content);
    expect(ru401.content).toContain('Сеанс истёк');
    expect(ru403.content).not.toContain('Сеанс истёк');
    expect(ru401.content).not.toMatch(/private|internal\.example|API_KEY/);

    const th401 = chatErrorToMessage(new BlueAiApiError(upstream, 401, 'UNAUTHORIZED', undefined, 'th-TH'));
    const th404 = chatErrorToMessage(new BlueAiApiError(upstream, 404, 'CONVERSATION_NOT_FOUND', undefined, 'th-TH'));
    expect(th401.content).not.toBe(th404.content);
    expect(th401.content).toContain('เซสชันหมดอายุ');
    expect(th404.content).not.toContain('เซสชันหมดอายุ');
    expect(th401.content).not.toMatch(/private|internal\.example|API_KEY/);
  });

  it.each([
    ['zh-TW', 'RAG_RATE_LIMITED', 23, /23 秒/],
    ['zh-TW', 'WIDGET_RATE_LIMITED', 23, /23 秒/],
    ['es-ES', 'RAG_RATE_LIMITED', 23, /23 segundos/],
    ['es-ES', 'WIDGET_RATE_LIMITED', 23, /23 segundos/],
    ['pt-PT', 'RAG_RATE_LIMITED', 23, /23 segundos/],
    ['pt-PT', 'WIDGET_RATE_LIMITED', 23, /23 segundos/],
    ['de-DE', 'RAG_RATE_LIMITED', 23, /23 Sekunden/],
    ['de-DE', 'WIDGET_RATE_LIMITED', 23, /23 Sekunden/],
    ['it-IT', 'RAG_RATE_LIMITED', 23, /23 secondi/],
    ['it-IT', 'WIDGET_RATE_LIMITED', 23, /23 secondi/],
    ['fr-FR', 'RAG_RATE_LIMITED', 23, /23 secondes/],
    ['fr-FR', 'WIDGET_RATE_LIMITED', 23, /23 secondes/],
    ['ru-RU', 'RAG_RATE_LIMITED', 23, /через 23 сек\./],
    ['ru-RU', 'WIDGET_RATE_LIMITED', 23, /через 23 сек\./],
    ['th-TH', 'RAG_RATE_LIMITED', 23, /23 วินาที/],
    ['th-TH', 'WIDGET_RATE_LIMITED', 23, /23 วินาที/],
    ['hi-IN', 'RAG_RATE_LIMITED', 23, /23 सेकंड/],
    ['hi-IN', 'WIDGET_RATE_LIMITED', 23, /23 सेकंड/],
    ['lo-LA', 'RAG_RATE_LIMITED', 23, /23 ວິນາທີ/],
    ['lo-LA', 'WIDGET_RATE_LIMITED', 23, /23 ວິນາທີ/],
    ['km-KH', 'RAG_RATE_LIMITED', 23, /23 វិនាទី/],
    ['km-KH', 'WIDGET_RATE_LIMITED', 23, /23 វិនាទី/],
    ['ar-SA', 'RAG_RATE_LIMITED', 23, /23 ثانية/],
    ['ar-SA', 'WIDGET_RATE_LIMITED', 23, /23 ثانية/],
    ['vi', 'RAG_RATE_LIMITED', 23, /23 giây/],
    ['en', 'RAG_RATE_LIMITED', 23, /23 giây/],
    ['zh-CN', 'RAG_RATE_LIMITED', 23, /23 giây/],
    ['ko-KR', 'RAG_RATE_LIMITED', 23, /23 giây/],
    ['ja-JP', 'RAG_RATE_LIMITED', 23, /23 giây/],
    ['vi', 'WIDGET_RATE_LIMITED', 23, /23 giây/],
  ] as const)('preserves HTTP 429 code and Retry-After seconds for %s (%s)', (contentLanguage, code, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, 429, code, retryAfter, contentLanguage));
    expect(message.error).toEqual({ category: 'quota', code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
  });

  it.each(['vi', 'en', 'zh-CN', 'ko-KR', 'ja-JP'] as const)('preserves existing shared error-handling fallback across %s', (contentLanguage) => {
    const languageErr = chatErrorToMessage(new BlueAiApiError(upstream, 502, 'LLM_RESPONSE_LANGUAGE_MISMATCH', undefined, contentLanguage));
    const access401 = chatErrorToMessage(new BlueAiApiError(upstream, 401, 'UNAUTHORIZED', undefined, contentLanguage));
    const access403 = chatErrorToMessage(new BlueAiApiError(upstream, 403, 'FORBIDDEN', undefined, contentLanguage));
    const serviceErr = chatErrorToMessage(new BlueAiApiError(upstream, 502, 'LLM_REQUEST_FAILED', undefined, contentLanguage));

    expect(languageErr.error).toEqual({ category: 'language', code: 'LLM_RESPONSE_LANGUAGE_MISMATCH' });
    expect(languageErr.content).toContain('Chưa thể tạo phản hồi đúng ngôn ngữ');
    expect(access401.content).toContain('Phiên đăng nhập đã hết hạn');
    expect(access403.content).toContain('Không thể truy cập hội thoại này');
    expect(serviceErr.error).toEqual({ category: 'service', code: 'LLM_REQUEST_FAILED' });
    expect(serviceErr.content).toContain('Dịch vụ tạm thời chưa thể trả lời');
  });

  it('handles fetch rejection and unknown thrown values without exposing details', () => {
    expect(chatErrorToMessage(new TypeError(upstream)).error?.category).toBe('network');
    expect(chatErrorToMessage(upstream).error?.category).toBe('service');
    expect(chatErrorToMessage(new BlueAiApiError(upstream, 500, upstream)).error?.code).toBeUndefined();
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /हिंदी/],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /आपका संदेश बहुत लंबा/],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /संदेशों की सीमा/],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /AI उपयोग सीमा/],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 सेकंड/],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 सेकंड/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /थोड़ा इंतज़ार/],
    ['API_UNREACHABLE', 0, 'network', undefined, /इंटरनेट कनेक्शन/],
    ['UNAUTHORIZED', 401, 'access', undefined, /आपका सत्र समाप्त/],
    ['FORBIDDEN', 403, 'access', undefined, /दूसरी बातचीत/],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /दूसरी बातचीत/],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /अस्थायी रूप से उपलब्ध नहीं/],
  ] as const)('localizes Hindi %s (%i) politely with आप without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'hi-IN'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toMatch(/तुम|तू/);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /ພາສາລາວ/],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /ຍາວເກີນໄປ/],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /ຂີດຈຳກັດຂໍ້ຄວາມ/],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /ໂຄວຕາ AI/],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 ວິນາທີ/],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 ວິນາທີ/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /ກະລຸນາລໍຖ້າ/],
    ['API_UNREACHABLE', 0, 'network', undefined, /ອິນເຕີເນັດຂອງທ່ານ/],
    ['UNAUTHORIZED', 401, 'access', undefined, /ເຊສຊັນຂອງທ່ານໝົດອາຍຸ/],
    ['FORBIDDEN', 403, 'access', undefined, /ການສົນທະນາອື່ນ/],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /ການສົນທະນາອື່ນ/],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /ບໍລິການຂັດຂ້ອງຊົ່ວຄາວ/],
  ] as const)('localizes Lao %s (%i) with ZERO Thai chars and without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'lo-LA'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toMatch(/[\u0E00-\u0E7F]/);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /ភាសាខ្មែរ/],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /លោកអ្នកវែងពេក/],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /ដែនកំណត់សារ/],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /កូតាប្រើប្រាស់ AI/],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /1 វិនាទី/],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /17 វិនាទី/],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /សូមរង់ចាំ/],
    ['API_UNREACHABLE', 0, 'network', undefined, /អ៊ីនធឺណិតរបស់លោកអ្នក/],
    ['UNAUTHORIZED', 401, 'access', undefined, /សម័យប្រើប្រាស់/],
    ['FORBIDDEN', 403, 'access', undefined, /ការសន្ទនាផ្សេង/],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /ការសន្ទនាផ្សេង/],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /បណ្តោះអាសន្ន/],
  ] as const)('localizes Khmer %s (%i) politely with សូម/លោកអ្នក without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'km-KH'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });

  it.each([
    ['LLM_RESPONSE_LANGUAGE_MISMATCH', 502, 'language', undefined, /العربية/],
    ['AI_REQUEST_TOO_LARGE', 413, 'quota', undefined, /طويلة جداً/],
    ['SESSION_TURN_LIMIT', 429, 'quota', undefined, /الحد الأقصى للرسائل/],
    ['AI_TOKEN_QUOTA_EXHAUSTED', 429, 'quota', undefined, /حصة استخدام/],
    ['RAG_RATE_LIMITED', 429, 'quota', 1, /بعد ثانية واحدة\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 2, /بعد ثانيتين\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 5, /بعد 5 ثوانٍ\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 10, /بعد 10 ثوانٍ\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 11, /بعد 11 ثانية\./],
    ['RAG_RATE_LIMITED', 429, 'quota', 17, /بعد 17 ثانية\./],
    ['RAG_RATE_LIMITED', 429, 'quota', undefined, /الانتظار قليلاً/],
    ['API_UNREACHABLE', 0, 'network', undefined, /اتصال الإنترنت/],
    ['UNAUTHORIZED', 401, 'access', undefined, /صلاحية جلستك/],
    ['FORBIDDEN', 403, 'access', undefined, /محادثة أخرى/],
    ['CONVERSATION_NOT_FOUND', 404, 'access', undefined, /محادثة أخرى/],
    ['LLM_REQUEST_FAILED', 502, 'service', undefined, /غير متوفرة مؤقتاً/],
  ] as const)('localizes Arabic %s (%i) in MSA with 1/2/3-10/11+ plurals without forwarding upstream details', (code, status, category, retryAfter, pattern) => {
    const message = chatErrorToMessage(new BlueAiApiError(upstream, status, code, retryAfter, 'ar-SA'));
    expect(message.error).toEqual({ category, code });
    expect(message.content).toMatch(pattern);
    expect(message.content).not.toContain(upstream);
    expect(message.content).not.toContain(code);
    expect(message.content).not.toMatch(/private|internal\.example|API_KEY|model=/);
  });
});

function answerFixture(answerStatus?: ConversationMessageResponse['answerStatus']): RagAnswerResponse {
  return {
    userMessage: { id: 'u', role: 'USER', content: '你好 — Chính sách hoàn tiền?', createdAt: '2026-11-28T10:00:00Z' },
    assistantMessage: { id: 'a', role: 'ASSISTANT', content: '暂时无法生成准确回答，请稍后重试。', createdAt: '2026-11-28T10:00:01Z', answerStatus },
    sources: [],
  };
}

describe('answer status provenance', () => {
  it('maps a localized safe fallback to a service error without inventing a technical code', () => {
    const message = ragAnswerToChatMessage(answerFixture('SAFE_FALLBACK'));
    expect(message.error).toEqual({ category: 'service' });
    expect(message.confidence).toBeUndefined();
    expect(message.content).toBe('暂时无法生成准确回答，请稍后重试。');
    expect(message.citations).toBeUndefined();
    expect(message.toolsUsed).toBeUndefined();
  });

  it.each(['SAFE_FALLBACK', 'NEEDS_DETAILS', 'INSUFFICIENT_EVIDENCE', 'ANSWERED'] as const)('preserves top-level %s after history reload without changing evidence JSON', status => {
    const fresh = answerFixture(status);
    expect(conversationMessageToChatMessage(fresh.assistantMessage)).toEqual(ragAnswerToChatMessage(fresh));
    fresh.assistantMessage.evidence = { sources: [] };
    expect(conversationMessageToChatMessage(fresh.assistantMessage)).toEqual(ragAnswerToChatMessage(fresh));
    expect(fresh.assistantMessage.evidence).toEqual({ sources: [] });
  });

  it('reserves insufficient-evidence status for actual knowledge gaps', () => {
    const message = ragAnswerToChatMessage(answerFixture('INSUFFICIENT_EVIDENCE'));
    expect(message.confidence).toBe('danger');
    expect(message.error).toBeUndefined();
  });

  it('treats a clarification as neutral without an out-of-knowledge warning', () => {
    const message = ragAnswerToChatMessage(answerFixture('NEEDS_DETAILS'));
    expect(message.confidence).toBeUndefined();
    expect(message.error).toBeUndefined();
    expect(message.citations).toBeUndefined();
  });

  it('preserves legacy and verified product answer mapping', () => {
    expect(ragAnswerToChatMessage(answerFixture()).confidence).toBe('ungrounded');
    expect(conversationMessageToChatMessage(answerFixture().assistantMessage).confidence).toBeUndefined();
    const product = answerFixture('ANSWERED');
    product.sources = [{ documentId: 'product:JP-7D', filename: 'Japan', chunkId: 'JP-7D', excerpt: '80000 VND', sourceType: 'PRODUCT_CATALOG' }];
    expect(ragAnswerToChatMessage(product).confidence).toBe('confirmed');
    expect(ragAnswerToChatMessage(product).citations?.[0].section).toBe('SKU JP-7D');
  });

  it.each([undefined, null, '', 'FUTURE_STATUS'])('keeps legacy history behavior for absent or unknown status %s', status => {
    // API payloads can contain values introduced by a newer server.
    const fresh = answerFixture(status as ConversationMessageResponse['answerStatus']);
    const legacy = answerFixture();
    expect(conversationMessageToChatMessage(fresh.assistantMessage)).toEqual(conversationMessageToChatMessage(legacy.assistantMessage));
    expect(ragAnswerToChatMessage(fresh)).toEqual(ragAnswerToChatMessage(legacy));
    fresh.assistantMessage.evidence = { sources: [] };
    legacy.assistantMessage.evidence = { sources: [] };
    expect(conversationMessageToChatMessage(fresh.assistantMessage)).toEqual(conversationMessageToChatMessage(legacy.assistantMessage));
  });
});
