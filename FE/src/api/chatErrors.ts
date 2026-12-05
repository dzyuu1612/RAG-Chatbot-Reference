import type { ChatError, ChatMessage } from '../types';

export function chatErrorMetadata(code?: string, status?: number): ChatError {
  // Codes are data, never upstream text, URLs, configuration or stack traces.
  const safeCode = code && /^[A-Z][A-Z0-9_]{0,79}$/.test(code) ? code : undefined;
  const category: ChatError['category'] =
    status === 401 || status === 403 || status === 404 ? 'access'
      : safeCode === 'LLM_RESPONSE_LANGUAGE_MISMATCH' || safeCode === 'REPLY_TRANSLATION_FAILED' ? 'language'
      : status === 429 || status === 413 || safeCode === 'SESSION_TURN_LIMIT'
        || ['AI_TOKEN_QUOTA_EXHAUSTED', 'AI_PROJECT_RATE_LIMITED', 'AI_PROVIDER_RATE_LIMITED', 'AI_REQUEST_TOO_LARGE', 'RAG_RATE_LIMITED'].includes(safeCode || '') ? 'quota'
      : status === 0 || safeCode === 'API_UNREACHABLE' ? 'network'
      : 'service';
  return { category, ...(safeCode ? { code: safeCode } : {}) };
}

export function chatErrorToMessage(error: unknown): ChatMessage {
  const details = error instanceof Error ? error as Error & { code?: unknown; status?: unknown; retryAfterSeconds?: unknown; contentLanguage?: unknown } : undefined;
  const code = typeof details?.code === 'string' ? details.code : undefined;
  const status = typeof details?.status === 'number' ? details.status : error instanceof TypeError ? 0 : undefined;
  const metadata = chatErrorMetadata(code, status);
  const seconds = typeof details?.retryAfterSeconds === 'number' && Number.isFinite(details.retryAfterSeconds)
    && details.retryAfterSeconds > 0 ? Math.ceil(details.retryAfterSeconds) : undefined;
  const messages: Record<ChatError['category'], string> = details?.contentLanguage === 'zh-TW' ? {
    language: '目前無法以繁體中文回覆，請稍後再試或聯絡客服。',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? '訊息內容過長，請精簡內容或開啟新對話後再試。'
      : code === 'SESSION_TURN_LIMIT'
      ? '此對話已達訊息數量上限，請開啟新對話以繼續。'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'AI 使用額度已達上限，請等待額度重置後再試。'
      : seconds
      ? `傳送頻率過高，請於 ${seconds} 秒後再試。`
      : '傳送頻率過高，請稍候再試。',
    network: '無法連線至服務，請檢查網路連線後再試。',
    access: status === 401
      ? '登入工作階段已過期，請重新登入後繼續。'
      : '無法存取此對話，請開啟其他對話或聯絡客服。',
    service: '服務暫時無法使用，請稍後再試或聯絡客服。',
  } : details?.contentLanguage === 'th-TH' ? {
    language: 'ยังไม่สามารถตอบเป็นภาษาไทยได้ กรุณาลองใหม่หรือติดต่อฝ่ายบริการลูกค้า',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'ข้อความยาวเกินไป กรุณาย่อข้อความหรือเริ่มแชตใหม่'
      : code === 'SESSION_TURN_LIMIT'
      ? 'แชตนี้มีข้อความครบตามจำนวนสูงสุด กรุณาเริ่มแชตใหม่'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'ใช้โควตา AI ครบแล้ว กรุณารอให้โควตาเริ่มรอบใหม่'
      : seconds
      ? `ถึงขีดจำกัดการส่งข้อความ กรุณาลองอีกครั้งใน ${seconds} วินาที`
      : 'ถึงขีดจำกัดการส่งข้อความ กรุณารอสักครู่แล้วลองใหม่',
    network: 'เชื่อมต่อไม่ได้ กรุณาตรวจสอบอินเทอร์เน็ตแล้วลองใหม่',
    access: status === 401
      ? 'เซสชันหมดอายุแล้ว กรุณาเข้าสู่ระบบอีกครั้งเพื่อดำเนินการต่อ'
      : 'ไม่สามารถเข้าถึงแชตนี้ได้ กรุณาเปิดแชตอื่นหรือติดต่อฝ่ายบริการลูกค้า',
    service: 'บริการขัดข้องชั่วคราว กรุณาลองใหม่ในภายหลังหรือติดต่อฝ่ายบริการลูกค้า',
  } : details?.contentLanguage === 'ru-RU' ? {
    language: 'Не удалось подготовить ответ на нужном языке. Попробуйте позже или обратитесь в службу поддержки.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Запрос слишком длинный. Сократите его или начните новый чат.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Достигнут лимит сообщений. Начните новый чат, чтобы продолжить.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'Лимит использования ИИ исчерпан. Повторите запрос после обновления лимита.'
      : seconds
      ? `Достигнут лимит запросов. Повторите попытку через ${seconds} сек.`
      : 'Достигнут лимит запросов. Подождите немного и попробуйте снова.',
    network: 'Не удалось подключиться. Проверьте интернет и попробуйте снова.',
    access: status === 401
      ? 'Сеанс истёк. Войдите снова, чтобы продолжить.'
      : 'Не удалось открыть чат. Откройте другой чат или обратитесь в службу поддержки.',
    service: 'Сервис временно недоступен. Попробуйте позже или обратитесь в службу поддержки.',
  } : details?.contentLanguage === 'es-ES' ? {
    language: 'No fue posible responder en español en este momento. Inténtalo de nuevo o contacta con soporte.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Tu mensaje es demasiado largo. Acórtalo o inicia una nueva conversación.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Esta conversación alcanzó el límite de mensajes. Inicia una nueva conversación para continuar.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'Se agotó la cuota de uso de IA. Espera a que se restablezca e inténtalo de nuevo.'
      : seconds
      ? `Se alcanzó el límite de envíos. Inténtalo de nuevo en ${seconds} segundo${seconds > 1 ? 's' : ''}.`
      : 'Se alcanzó el límite de envíos. Espera un momento e inténtalo de nuevo.',
    network: 'No se pudo conectar con el servicio. Revisa tu conexión a internet e inténtalo de nuevo.',
    access: status === 401
      ? 'Tu sesión ha expirado. Vuelve a iniciar sesión para continuar.'
      : 'No se puede acceder a esta conversación. Abre otra conversación o contacta con soporte.',
    service: 'El servicio no está disponible temporalmente. Inténtalo de nuevo más tarde o contacta con soporte.',
  } : details?.contentLanguage === 'pt-PT' ? {
    language: 'Não foi possível responder em português neste momento. Tente novamente ou contacte o suporte.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'A sua mensagem é demasiado longa. Encurte-a ou inicie uma nova conversa.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Esta conversa atingiu o limite de mensagens. Inicie uma nova conversa para continuar.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'A quota de utilização de IA foi esgotada. Aguarde pela reposição da quota e tente novamente.'
      : seconds
      ? `Limite de envios atingido. Tente novamente dentro de ${seconds} segundo${seconds > 1 ? 's' : ''}.`
      : 'Limite de envios atingido. Aguarde um momento e tente novamente.',
    network: 'Não foi possível ligar ao serviço. Verifique a sua ligação à internet e tente novamente.',
    access: status === 401
      ? 'A sua sessão expirou. Inicie sessão novamente para continuar.'
      : 'Não é possível aceder a esta conversa. Abra outra conversa ou contacte o suporte.',
    service: 'O serviço está temporariamente indisponível. Tente novamente mais tarde ou contacte o suporte.',
  } : details?.contentLanguage === 'de-DE' ? {
    language: 'Eine Antwort auf Deutsch ist derzeit leider nicht möglich. Bitte versuchen Sie es erneut oder wenden Sie sich an den Support.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Ihre Nachricht ist zu lang. Bitte kürzen Sie Ihre Nachricht oder starten Sie eine neue Unterhaltung.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Diese Unterhaltung hat das Nachrichtenlimit erreicht. Bitte starten Sie eine neue Unterhaltung, um fortzufahren.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'Das KI-Nutzungskontingent ist erschöpft. Bitte warten Sie, bis das Kontingent zurückgesetzt wird, und versuchen Sie es erneut.'
      : seconds
      ? `Das Sendelimit wurde erreicht. Bitte versuchen Sie es in ${seconds} Sekunde${seconds > 1 ? 'n' : ''} erneut.`
      : 'Das Sendelimit wurde erreicht. Bitte warten Sie einen Moment und versuchen Sie es erneut.',
    network: 'Verbindung zum Dienst fehlgeschlagen. Bitte überprüfen Sie Ihre Internetverbindung und versuchen Sie es erneut.',
    access: status === 401
      ? 'Ihre Sitzung ist abgelaufen. Bitte melden Sie sich erneut an, um fortzufahren.'
      : 'Auf diese Unterhaltung kann nicht zugegriffen werden. Bitte öffnen Sie eine andere Unterhaltung oder wenden Sie sich an den Support.',
    service: 'Der Dienst ist vorübergehend nicht verfügbar. Bitte versuchen Sie es später erneut oder wenden Sie sich an den Support.',
  } : details?.contentLanguage === 'it-IT' ? {
    language: 'Al momento non è possibile rispondere in italiano. Riprovi tra poco o contatti l’assistenza.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Il messaggio è troppo lungo. La preghiamo di accorciarlo o di avviare una nuova conversazione.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Questa conversazione ha raggiunto il limite di messaggi. Avvii una nuova conversazione per continuare.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'La quota di utilizzo dell’IA è esaurita. Attenda il ripristino della quota e riprovi.'
      : seconds
      ? `Limite di invio raggiunto. Riprovi tra ${seconds} second${seconds > 1 ? 'i' : 'o'}.`
      : 'Limite di invio raggiunto. Attenda un momento e riprovi.',
    network: 'Impossibile connettersi al servizio. Verifichi la connessione Internet e riprovi.',
    access: status === 401
      ? 'La sessione è scaduta. Effettui nuovamente l’accesso per continuare.'
      : 'Impossibile accedere a questa conversazione. Apra un’altra conversazione o contatti l’assistenza.',
    service: 'Il servizio è temporaneamente non disponibile. Riprovi più tardi o contatti l’assistenza.',
  } : details?.contentLanguage === 'fr-FR' ? {
    language: 'Impossible de répondre en français pour le moment. Veuillez réessayer ou contacter le support.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Votre message est trop long. Veuillez le raccourcir ou démarrer une nouvelle conversation.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Cette conversation a atteint la limite de messages. Veuillez démarrer une nouvelle conversation pour continuer.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'Le quota d’utilisation de l’IA est épuisé. Veuillez patienter jusqu’au renouvellement du quota.'
      : seconds
      ? `Limite d’envoi atteinte. Veuillez réessayer dans ${seconds} seconde${seconds > 1 ? 's' : ''}.`
      : 'Limite d’envoi atteinte. Veuillez patienter un instant avant de réessayer.',
    network: 'Connexion impossible. Vérifiez votre connexion Internet puis réessayez.',
    access: status === 401
      ? 'Votre session a expiré. Veuillez vous reconnecter pour continuer.'
      : 'Impossible d’accéder à cette conversation. Veuillez ouvrir une autre conversation ou contacter le support.',
    service: 'Le service est temporairement indisponible. Veuillez réessayer plus tard ou contacter le support.',
  } : {
    language: 'Chưa thể tạo phản hồi đúng ngôn ngữ. Vui lòng thử lại hoặc liên hệ hỗ trợ.',
    quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
      ? 'Câu hỏi hoặc ngữ cảnh quá dài. Hãy rút ngắn câu hỏi hoặc tạo hội thoại mới rồi gửi lại.'
      : code === 'SESSION_TURN_LIMIT'
      ? 'Hội thoại đã đạt giới hạn tin nhắn. Hãy tạo hội thoại mới để tiếp tục.'
      : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
      ? 'Đã đạt hạn mức sử dụng AI. Vui lòng chờ hạn mức được làm mới rồi gửi lại.'
      : `Đã đạt giới hạn gửi câu hỏi. Vui lòng ${seconds ? `chờ ${seconds} giây` : 'chờ một lúc'} rồi gửi lại.`,
    network: 'Không thể kết nối dịch vụ. Hãy kiểm tra kết nối mạng rồi gửi lại câu hỏi.',
    access: status === 401
      ? 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục.'
      : 'Không thể truy cập hội thoại này. Hãy mở hội thoại khác hoặc liên hệ quản trị viên để kiểm tra quyền truy cập.',
    service: 'Dịch vụ tạm thời chưa thể trả lời. Vui lòng thử lại sau hoặc liên hệ hỗ trợ nếu lỗi tiếp diễn.',
  };
  return {
    id: `error-${crypto.randomUUID()}`,
    sender: 'system',
    // Never forward Error.message: even known API codes may contain upstream configuration.
    content: messages[metadata.category],
    timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    error: metadata,
  };
}
