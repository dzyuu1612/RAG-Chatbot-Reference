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

function formatArabicSeconds(seconds: number): string {
  if (seconds === 1) return 'ثانية واحدة';
  if (seconds === 2) return 'ثانيتين';
  if (seconds >= 3 && seconds <= 10) return `${seconds} ثوانٍ`;
  return `${seconds} ثانية`;
}

function localizedErrorMessages(
  contentLanguage: unknown,
  code: string | undefined,
  status: number | undefined,
  seconds: number | undefined,
): Record<ChatError['category'], string> {
  switch (contentLanguage) {
    case 'zh-TW':
      return {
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
      };
    case 'th-TH':
      return {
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
      };
    case 'ru-RU':
      return {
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
      };
    case 'es-ES':
      return {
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
      };
    case 'pt-PT':
      return {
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
      };
    case 'de-DE':
      return {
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
      };
    case 'it-IT':
      return {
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
      };
    case 'fr-FR':
      return {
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
      };
    case 'hi-IN':
      return {
        language: 'अभी हिंदी में उत्तर नहीं दिया जा सकता। कृपया कुछ समय बाद फिर प्रयास करें या सहायता टीम से संपर्क करें।',
        quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
          ? 'आपका संदेश बहुत लंबा है। कृपया इसे छोटा करें या नई बातचीत शुरू करके फिर से भेजें।'
          : code === 'SESSION_TURN_LIMIT'
          ? 'इस बातचीत में संदेशों की सीमा पूरी हो गई है। जारी रखने के लिए कृपया नई बातचीत शुरू करें।'
          : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
          ? 'AI उपयोग सीमा पूरी हो गई है। कृपया कोटा रीसेट होने तक प्रतीक्षा करें और फिर प्रयास करें।'
          : seconds
          ? `संदेश भेजने की सीमा पूरी हो गई है। कृपया ${seconds} सेकंड बाद फिर प्रयास करें।`
          : 'संदेश भेजने की सीमा पूरी हो गई है। कृपया थोड़ा इंतज़ार करें और फिर प्रयास करें।',
        network: 'सेवा से कनेक्ट नहीं हो सका। कृपया अपना इंटरनेट कनेक्शन जांचें और फिर प्रयास करें।',
        access: status === 401
          ? 'आपका सत्र समाप्त हो गया है। जारी रखने के लिए कृपया फिर से लॉग इन करें।'
          : 'इस बातचीत को खोला नहीं जा सकता। कृपया कोई दूसरी बातचीत खोलें या सहायता टीम से संपर्क करें।',
        service: 'सेवा अस्थायी रूप से उपलब्ध नहीं है। कृपया बाद में फिर प्रयास करें या सहायता टीम से संपर्क करें।',
      };
    case 'lo-LA':
      return {
        language: 'ຍັງບໍ່ສາມາດຕອບເປັນພາສາລາວໄດ້ໃນຂະນະນີ້. ກະລຸນາລອງໃໝ່ອີກຄັ້ງ ຫຼື ຕິດຕໍ່ຝ່າຍບໍລິການລູກຄ້າ.',
        quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
          ? 'ຂໍ້ຄວາມຂອງທ່ານຍາວເກີນໄປ. ກະລຸນາຫຍໍ້ຂໍ້ຄວາມ ຫຼື ເລີ່ມການສົນທະນາໃໝ່.'
          : code === 'SESSION_TURN_LIMIT'
          ? 'ການສົນທະນານີ້ຮອດຂີດຈຳກັດຂໍ້ຄວາມແລ້ວ. ກະລຸນາເລີ່ມການສົນທະນາໃໝ່ເພື່ອດຳເນີນການຕໍ່.'
          : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
          ? 'ໃຊ້ໂຄວຕາ AI ຄົບແລ້ວ. ກະລຸນາລໍຖ້າໃຫ້ໂຄວຕາເລີ່ມຮອບໃໝ່ ແລ້ວລອງອີກຄັ້ງ.'
          : seconds
          ? `ຮອດຂີດຈຳກັດການສົ່ງຂໍ້ຄວາມແລ້ວ. ກະລຸນາລອງໃໝ່ໃນອີກ ${seconds} ວິນາທີ.`
          : 'ຮອດຂີດຈຳກັດການສົ່ງຂໍ້ຄວາມແລ້ວ. ກະລຸນາລໍຖ້າຈັກໜ່ອຍ ແລ້ວລອງໃໝ່.',
        network: 'ບໍ່ສາມາດເຊື່ອມຕໍ່ກັບບໍລິການໄດ້. ກະລຸນາກວດສອບການເຊື່ອມຕໍ່ອິນເຕີເນັດຂອງທ່ານ ແລ້ວລອງໃໝ່.',
        access: status === 401
          ? 'ເຊສຊັນຂອງທ່ານໝົດອາຍຸແລ້ວ. ກະລຸນາເຂົ້າສູ່ລະບົບໃໝ່ອີກຄັ້ງເພື່ອດຳເນີນການຕໍ່.'
          : 'ບໍ່ສາມາດເຂົ້າເຖິງການສົນທະນານີ້ໄດ້. ກະລຸນາເປີດການສົນທະນາອື່ນ ຫຼື ຕິດຕໍ່ຝ່າຍບໍລິການລູກຄ້າ.',
        service: 'ບໍລິການຂັດຂ້ອງຊົ່ວຄາວ. ກະລຸນາລອງໃໝ່ໃນພາຍຫຼັງ ຫຼື ຕິດຕໍ່ຝ່າຍບໍລິການລູກຄ້າ.',
      };
    case 'km-KH':
      return {
        language: 'មិនអាចឆ្លើយតបជាភាសាខ្មែរបានទេនៅពេលនេះ។ សូមព្យាយាមម្តងទៀតនៅពេលក្រោយ ឬទាក់ទងផ្នែកគាំទ្រអតិថិជន។',
        quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
          ? 'សាររបស់លោកអ្នកវែងពេក។ សូមកាត់បន្ថយខ្លឹមសារ ឬចាប់ផ្តើមការសន្ទនាថ្មី។'
          : code === 'SESSION_TURN_LIMIT'
          ? 'ការសន្ទនានេះបានដល់ដែនកំណត់សារហើយ។ សូមចាប់ផ្តើមការសន្ទនាថ្មីដើម្បីបន្ត។'
          : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
          ? 'កូតាប្រើប្រាស់ AI ត្រូវបានប្រើអស់ហើយ។ សូមរង់ចាំការកំណត់កូតាឡើងវិញ រួចព្យាយាមម្តងទៀត។'
          : seconds
          ? `បានដល់ដែនកំណត់នៃការផ្ញើសារហើយ។ សូមព្យាយាមម្តងទៀតក្នុងរយៈពេល ${seconds} វិនាទី។`
          : 'បានដល់ដែនកំណត់នៃការផ្ញើសារហើយ។ សូមរង់ចាំមួយភ្លែត រួចព្យាយាមម្តងទៀត។',
        network: 'មិនអាចភ្ជាប់ទៅសេវាកម្មបានទេ។ សូមពិនិត្យការភ្ជាប់អ៊ីនធឺណិតរបស់លោកអ្នក រួចព្យាយាមម្តងទៀត។',
        access: status === 401
          ? 'សម័យប្រើប្រាស់របស់លោកអ្នកបានផុតកំណត់ហើយ។ សូមចូលគណនីម្តងទៀតដើម្បីបន្ត។'
          : 'មិនអាចចូលប្រើការសន្ទនានេះបានទេ។ សូមបើកការសន្ទនាផ្សេង ឬទាក់ទងផ្នែកគាំទ្រអតិថិជន។',
        service: 'សេវាកម្មមិនអាចប្រើប្រាស់បានជាបណ្តោះអាសន្ន។ សូមព្យាយាមម្តងទៀតនៅពេលក្រោយ ឬទាក់ទងផ្នែកគាំទ្រអតិថិជន។',
      };
    case 'ar-SA':
      return {
        language: 'تعذّر الرد باللغة العربية في الوقت الحالي. يُرجى المحاولة لاحقاً أو التواصل مع الدعم.',
        quota: code === 'AI_REQUEST_TOO_LARGE' || status === 413
          ? 'رسالتك طويلة جداً. يُرجى اختصارها أو بدء محادثة جديدة.'
          : code === 'SESSION_TURN_LIMIT'
          ? 'وصلت هذه المحادثة إلى الحد الأقصى للرسائل. يُرجى بدء محادثة جديدة للمتابعة.'
          : code === 'AI_TOKEN_QUOTA_EXHAUSTED'
          ? 'تم استنفاد حصة استخدام الذكاء الاصطناعي. يُرجى الانتظار حتى إعادة تعيين الحصة ثم المحاولة مجدداً.'
          : seconds
          ? `تم الوصول إلى حد الإرسال. يُرجى المحاولة مجدداً بعد ${formatArabicSeconds(seconds)}.`
          : 'تم الوصول إلى حد الإرسال. يُرجى الانتظار قليلاً ثم المحاولة مجدداً.',
        network: 'تعذّر الاتصال بالخدمة. يُرجى التحقق من اتصال الإنترنت ثم المحاولة مجدداً.',
        access: status === 401
          ? 'انتهت صلاحية جلستك. يُرجى تسجيل الدخول مجدداً للمتابعة.'
          : 'لا يمكن الوصول إلى هذه المحادثة. يُرجى فتح محادثة أخرى أو التواصل مع الدعم.',
        service: 'الخدمة غير متوفرة مؤقتاً. يُرجى المحاولة لاحقاً أو التواصل مع الدعم.',
      };
    default:
      return {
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
  }
}

export function chatErrorToMessage(error: unknown): ChatMessage {
  const details = error instanceof Error ? error as Error & { code?: unknown; status?: unknown; retryAfterSeconds?: unknown; contentLanguage?: unknown } : undefined;
  const code = typeof details?.code === 'string' ? details.code : undefined;
  const status = typeof details?.status === 'number' ? details.status : error instanceof TypeError ? 0 : undefined;
  const metadata = chatErrorMetadata(code, status);
  const seconds = typeof details?.retryAfterSeconds === 'number' && Number.isFinite(details.retryAfterSeconds)
    && details.retryAfterSeconds > 0 ? Math.ceil(details.retryAfterSeconds) : undefined;
  const messages = localizedErrorMessages(details?.contentLanguage, code, status, seconds);
  return {
    id: `error-${crypto.randomUUID()}`,
    sender: 'system',
    // Never forward Error.message: even known API codes may contain upstream configuration.
    content: messages[metadata.category],
    timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    error: metadata,
  };
}
