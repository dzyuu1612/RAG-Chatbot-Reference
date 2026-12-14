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
  const explicitTitle = script.dataset.title && script.dataset.title.trim() ? script.dataset.title.trim() : null;
  const position = (script.dataset.position || 'right').trim().toLowerCase() === 'left' ? 'left' : 'right';
  const storageKey = `blueai_widget_v1_${botKey}`;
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

  const normalizeLocale = (raw) => {
    if (!raw || typeof raw !== 'string') return null;
    const cleaned = raw.trim().replace(/_/g, '-');
    if (!cleaned || cleaned.toLowerCase() === 'auto') return null;
    const lower = cleaned.toLowerCase();
    if (lower === 'vi' || lower.startsWith('vi-')) return 'vi';
    if (lower === 'en' || lower.startsWith('en-')) return 'en';
    if (lower === 'zh-tw' || lower === 'zh-hk' || lower === 'zh-mo' || lower.includes('-hant')) return 'zh-TW';
    if (lower === 'zh' || lower.startsWith('zh-')) return 'zh-CN';
    if (lower === 'fr' || lower.startsWith('fr-')) return 'fr-FR';
    if (lower === 'ja' || lower.startsWith('ja-')) return 'ja-JP';
    if (lower === 'ko' || lower.startsWith('ko-')) return 'ko-KR';
    if (lower === 'ru' || lower.startsWith('ru-')) return 'ru-RU';
    if (lower === 'es' || lower.startsWith('es-')) return 'es-ES';
    if (lower === 'pt' || lower.startsWith('pt-')) return 'pt-PT';
    if (lower === 'de' || lower.startsWith('de-')) return 'de-DE';
    if (lower === 'it' || lower.startsWith('it-')) return 'it-IT';
    if (lower === 'th' || lower.startsWith('th-')) return 'th-TH';
    if (lower === 'hi' || lower.startsWith('hi-')) return 'hi-IN';
    if (lower === 'lo' || lower.startsWith('lo-')) return 'lo-LA';
    if (lower === 'km' || lower.startsWith('km-')) return 'km-KH';
    if (lower === 'ar' || lower.startsWith('ar-')) return 'ar-SA';
    return null;
  };

  const UI_STRINGS = {
    vi: {
      defaultTitle: 'Trợ lý BlueAI',
      ready: 'Sẵn sàng hỗ trợ',
      connecting: 'Đang kết nối…',
      replying: 'Đang trả lời…',
      offline: 'Không thể kết nối',
      placeholder: 'Nhập câu hỏi…',
      inputLabel: 'Tin nhắn',
      send: 'Gửi tin nhắn',
      newChat: 'Cuộc trò chuyện mới',
      close: 'Đóng trợ lý',
      openPrefix: 'Mở',
      closePrefix: 'Đóng',
      copy: 'Sao chép',
      copied: 'Đã sao chép',
      helpful: 'Hữu ích',
      notHelpful: 'Chưa hữu ích',
      typing: 'Đang soạn trả lời…',
      initFailed: 'Không thể khởi tạo phiên chat.',
      contactBtn: 'Liên hệ',
      contactAria: 'Thông tin liên hệ',
      contactDrawerAria: 'Thông tin liên hệ của bạn',
      contactName: 'Họ và tên',
      contactEmail: 'Email liên hệ',
      contactPhone: 'Số điện thoại',
      contactCompany: 'Công ty / Tổ chức',
      contactCompanyAria: 'Công ty',
      starters: [
        'Gói eSIM Việt Nam 7 ngày nào phù hợp nhất?',
        'Kiểm tra máy hỗ trợ eSIM bằng *#06#',
        'Cách cài đặt và kích hoạt eSIM trên iPhone',
      ],
    },
    en: {
      defaultTitle: 'BlueAI Assistant',
      ready: 'Ready',
      connecting: 'Connecting…',
      replying: 'Replying…',
      offline: 'Offline',
      placeholder: 'Ask a question…',
      inputLabel: 'Message',
      send: 'Send',
      newChat: 'New chat',
      close: 'Close assistant',
      openPrefix: 'Open',
      closePrefix: 'Close',
      copy: 'Copy',
      copied: 'Copied',
      helpful: 'Helpful',
      notHelpful: 'Not helpful',
      typing: 'Typing…',
      initFailed: 'Unable to start chat session.',
      contactBtn: 'Contact',
      contactAria: 'Contact information',
      contactDrawerAria: 'Your contact information',
      contactName: 'Full name',
      contactEmail: 'Contact email',
      contactPhone: 'Phone number',
      contactCompany: 'Company / Organization',
      contactCompanyAria: 'Company',
      starters: [
        'Best 7-day Vietnam eSIM plans?',
        'Check eSIM compatibility with *#06#',
        'How to install and activate eSIM on iPhone',
      ],
    },
    'fr-FR': {
      defaultTitle: 'Assistant BlueAI',
      ready: 'Prêt',
      connecting: 'Connexion…',
      replying: 'Réponse…',
      offline: 'Hors ligne',
      placeholder: 'Posez votre question…',
      inputLabel: 'Message',
      send: 'Envoyer',
      newChat: 'Nouveau chat',
      close: 'Fermer l’assistant',
      openPrefix: 'Ouvrir',
      closePrefix: 'Fermer',
      copy: 'Copier',
      copied: 'Copié',
      helpful: 'Utile',
      notHelpful: 'Pas utile',
      typing: 'Saisie en cours…',
      initFailed: 'Impossible de démarrer la session.',
      contactBtn: 'Contact',
      contactAria: 'Coordonnées',
      contactDrawerAria: 'Vos coordonnées',
      contactName: 'Nom complet',
      contactEmail: 'E-mail de contact',
      contactPhone: 'Numéro de téléphone',
      contactCompany: 'Entreprise / Organisation',
      contactCompanyAria: 'Entreprise',
      starters: [
        'Quel forfait eSIM Vietnam pour 7 jours ?',
        'Vérifier la compatibilité eSIM (*#06#)',
        'Comment installer une eSIM sur iPhone',
      ],
    },
    'ja-JP': {
      defaultTitle: 'BlueAI アシスタント',
      ready: '対応可能',
      connecting: '接続中…',
      replying: '返信中…',
      offline: 'オフライン',
      placeholder: '質問を入力…',
      inputLabel: 'メッセージ',
      send: '送信',
      newChat: '新しいチャット',
      close: 'アシスタントを閉じる',
      openPrefix: '開く',
      closePrefix: '閉じる',
      copy: 'コピー',
      copied: 'コピー済み',
      helpful: '役に立った',
      notHelpful: '役に立たなかった',
      typing: '入力中…',
      initFailed: 'チャットを開始できませんでした。',
      contactBtn: '連絡先',
      contactAria: '連絡先情報',
      contactDrawerAria: 'お客様の連絡先情報',
      contactName: 'お名前',
      contactEmail: 'メールアドレス',
      contactPhone: '電話番号',
      contactCompany: '会社名・組織名',
      contactCompanyAria: '会社名',
      starters: [
        'ベトナム7日間のおすすめeSIMプランは？',
        '*#06# でeSIM対応端末を確認する方法',
        'iPhoneでのeSIM設定・有効化手順',
      ],
    },
    'ko-KR': {
      defaultTitle: 'BlueAI 어시스턴트',
      ready: '준비됨',
      connecting: '연결 중…',
      replying: '답변 중…',
      offline: '오프라인',
      placeholder: '질문을 입력하세요…',
      inputLabel: '메시지',
      send: '전송',
      newChat: '새 채팅',
      close: '어시스턴트 닫기',
      openPrefix: '열기',
      closePrefix: '닫기',
      copy: '복사',
      copied: '복사됨',
      helpful: '도움이 됨',
      notHelpful: '도움이 안 됨',
      typing: '입력 중…',
      initFailed: '채팅 세션을 시작할 수 없습니다.',
      contactBtn: '연락처',
      contactAria: '연락처 정보',
      contactDrawerAria: '고객 연락처 정보',
      contactName: '성명',
      contactEmail: '이메일',
      contactPhone: '전화번호',
      contactCompany: '회사 / 기관',
      contactCompanyAria: '회사',
      starters: [
        '베트남 7일 추천 eSIM 요금제는 무엇인가요?',
        '*#06# 으로 eSIM 지원 기기 확인하기',
        'iPhone에서 eSIM 설치 및 활성화 방법',
      ],
    },
    'ru-RU': {
      defaultTitle: 'Ассистент BlueAI',
      ready: 'Готов к ответу',
      connecting: 'Подключение…',
      replying: 'Печатает…',
      offline: 'Не в сети',
      placeholder: 'Введите вопрос…',
      inputLabel: 'Сообщение',
      send: 'Отправить',
      newChat: 'Новый чат',
      close: 'Закрыть помощника',
      openPrefix: 'Открыть',
      closePrefix: 'Закрыть',
      copy: 'Копировать',
      copied: 'Скопировано',
      helpful: 'Полезно',
      notHelpful: 'Не полезно',
      typing: 'Печатает…',
      initFailed: 'Не удалось начать чат.',
      contactBtn: 'Контакты',
      contactAria: 'Контактная информация',
      contactDrawerAria: 'Ваша контактная информация',
      contactName: 'Полное имя',
      contactEmail: 'Эл. почта',
      contactPhone: 'Телефон',
      contactCompany: 'Компания / Организация',
      contactCompanyAria: 'Компания',
      starters: [
        'Какой тариф eSIM для Вьетнама на 7 дней выбрать?',
        'Проверить поддержку eSIM через *#06#',
        'Как установить и активировать eSIM на iPhone',
      ],
    },
    'zh-TW': {
      defaultTitle: 'BlueAI 助理',
      ready: '準備就緒',
      connecting: '連線中…',
      replying: '回覆中…',
      offline: '離線',
      placeholder: '請輸入問題…',
      inputLabel: '訊息',
      send: '傳送',
      newChat: '新對話',
      close: '關閉助理',
      openPrefix: '開啟',
      closePrefix: '關閉',
      copy: '複製',
      copied: '已複製',
      helpful: '有幫助',
      notHelpful: '沒有幫助',
      typing: '正在輸入…',
      initFailed: '無法啟動對話工作階段。',
      contactBtn: '聯絡資訊',
      contactAria: '聯絡資訊',
      contactDrawerAria: '您的聯絡資訊',
      contactName: '姓名',
      contactEmail: '聯絡電子郵件',
      contactPhone: '電話號碼',
      contactCompany: '公司 / 機構',
      contactCompanyAria: '公司',
      starters: [
        '推薦哪款越南 7 天 eSIM 方案？',
        '如何用 *#06# 檢查手機是否支援 eSIM',
        '如何在 iPhone 安裝與啟用 eSIM',
      ],
    },
    'zh-CN': {
      defaultTitle: 'BlueAI 助手',
      ready: '已就绪',
      connecting: '正在连接…',
      replying: '正在回复…',
      offline: '离线',
      placeholder: '请输入问题…',
      inputLabel: '消息',
      send: '发送',
      newChat: '新对话',
      close: '关闭助手',
      openPrefix: '打开',
      closePrefix: '关闭',
      copy: '复制',
      copied: '已复制',
      helpful: '有帮助',
      notHelpful: '无帮助',
      typing: '正在输入…',
      initFailed: '无法启动对话会话。',
      contactBtn: '联系信息',
      contactAria: '联系信息',
      contactDrawerAria: '您的联系信息',
      contactName: '姓名',
      contactEmail: '联系邮箱',
      contactPhone: '电话号码',
      contactCompany: '公司 / 机构',
      contactCompanyAria: '公司',
      starters: [
        '推荐哪款越南 7 天 eSIM 套餐？',
        '如何用 *#06# 检查手机是否支持 eSIM',
        '如何在 iPhone 上安装并启用 eSIM',
      ],
    },
    'es-ES': {
      defaultTitle: 'Asistente BlueAI',
      ready: 'Listo',
      connecting: 'Conectando…',
      replying: 'Respondiendo…',
      offline: 'Sin conexión',
      placeholder: 'Escribe tu pregunta…',
      inputLabel: 'Mensaje',
      send: 'Enviar',
      newChat: 'Nuevo chat',
      close: 'Cerrar asistente',
      openPrefix: 'Abrir',
      closePrefix: 'Cerrar',
      copy: 'Copiar',
      copied: 'Copiado',
      helpful: 'Útil',
      notHelpful: 'No útil',
      typing: 'Escribiendo…',
      initFailed: 'No se pudo iniciar la sesión de chat.',
      contactBtn: 'Contacto',
      contactAria: 'Información de contacto',
      contactDrawerAria: 'Tu información de contacto',
      contactName: 'Nombre completo',
      contactEmail: 'Correo electrónico',
      contactPhone: 'Teléfono',
      contactCompany: 'Empresa / Organización',
      contactCompanyAria: 'Empresa',
      starters: [
        '¿Qué plan eSIM para Vietnam de 7 días recomiendas?',
        'Comprobar compatibilidad eSIM con *#06#',
        'Cómo instalar y activar la eSIM en iPhone',
      ],
    },
    'pt-PT': {
      defaultTitle: 'Assistente BlueAI',
      ready: 'Pronto',
      connecting: 'A ligar…',
      replying: 'A responder…',
      offline: 'Offline',
      placeholder: 'Escreva a sua pergunta…',
      inputLabel: 'Mensagem',
      send: 'Enviar',
      newChat: 'Novo chat',
      close: 'Fechar assistente',
      openPrefix: 'Abrir',
      closePrefix: 'Fechar',
      copy: 'Copiar',
      copied: 'Copiado',
      helpful: 'Útil',
      notHelpful: 'Não útil',
      typing: 'A escrever…',
      initFailed: 'Não foi possível iniciar a sessão de chat.',
      contactBtn: 'Contacto',
      contactAria: 'Informações de contacto',
      contactDrawerAria: 'As suas informações de contacto',
      contactName: 'Nome completo',
      contactEmail: 'E-mail de contacto',
      contactPhone: 'Número de telefone',
      contactCompany: 'Empresa / Organização',
      contactCompanyAria: 'Empresa',
      starters: [
        'Qual o melhor plano eSIM para o Vietname de 7 dias?',
        'Verificar compatibilidade eSIM com *#06#',
        'Como instalar e ativar o eSIM no iPhone',
      ],
    },
    'de-DE': {
      defaultTitle: 'BlueAI Assistent',
      ready: 'Bereit',
      connecting: 'Verbinde…',
      replying: 'Antwortet…',
      offline: 'Offline',
      placeholder: 'Frage eingeben…',
      inputLabel: 'Nachricht',
      send: 'Senden',
      newChat: 'Neuer Chat',
      close: 'Assistent schließen',
      openPrefix: 'Öffnen',
      closePrefix: 'Schließen',
      copy: 'Kopieren',
      copied: 'Kopiert',
      helpful: 'Hilfreich',
      notHelpful: 'Nicht hilfreich',
      typing: 'Schreibt…',
      initFailed: 'Chat-Sitzung konnte nicht gestartet werden.',
      contactBtn: 'Kontakt',
      contactAria: 'Kontaktinformationen',
      contactDrawerAria: 'Ihre Kontaktinformationen',
      contactName: 'Vollständiger Name',
      contactEmail: 'Kontakt-E-Mail',
      contactPhone: 'Telefonnummer',
      contactCompany: 'Unternehmen / Organisation',
      contactCompanyAria: 'Unternehmen',
      starters: [
        'Welcher 7-Tage-eSIM-Tarif für Vietnam passt am besten?',
        'eSIM-Kompatibilität mit *#06# prüfen',
        'eSIM auf dem iPhone installieren und aktivieren',
      ],
    },
    'it-IT': {
      defaultTitle: 'Assistente BlueAI',
      ready: 'Pronto',
      connecting: 'Connessione…',
      replying: 'Risposta in corso…',
      offline: 'Offline',
      placeholder: 'Scriva una domanda…',
      inputLabel: 'Messaggio',
      send: 'Invia',
      newChat: 'Nuova chat',
      close: 'Chiudi assistente',
      openPrefix: 'Apri',
      closePrefix: 'Chiudi',
      copy: 'Copia',
      copied: 'Copiato',
      helpful: 'Utile',
      notHelpful: 'Non utile',
      typing: 'Sta scrivendo…',
      initFailed: 'Impossibile avviare la sessione di chat.',
      contactBtn: 'Contatti',
      contactAria: 'Informazioni di contatto',
      contactDrawerAria: 'Le tue informazioni di contatto',
      contactName: 'Nome e cognome',
      contactEmail: 'Email di contatto',
      contactPhone: 'Numero di telefono',
      contactCompany: 'Azienda / Organizzazione',
      contactCompanyAria: 'Azienda',
      starters: [
        'Quale piano eSIM per il Vietnam da 7 giorni consigli?',
        'Verificare la compatibilità eSIM con *#06#',
        'Come installare e attivare la eSIM su iPhone',
      ],
    },
    'th-TH': {
      defaultTitle: 'ผู้ช่วย BlueAI',
      ready: 'พร้อมให้บริการ',
      connecting: 'กำลังเชื่อมต่อ…',
      replying: 'กำลังตอบกลับ…',
      offline: 'ออฟไลน์',
      placeholder: 'พิมพ์คำถาม…',
      inputLabel: 'ข้อความ',
      send: 'ส่ง',
      newChat: 'แชตใหม่',
      close: 'ปิดผู้ช่วย',
      openPrefix: 'เปิด',
      closePrefix: 'ปิด',
      copy: 'คัดลอก',
      copied: 'คัดลอกแล้ว',
      helpful: 'มีประโยชน์',
      notHelpful: 'ไม่มีประโยชน์',
      typing: 'กำลังพิมพ์…',
      initFailed: 'ไม่สามารถเริ่มเซสชันแชตได้',
      contactBtn: 'ติดต่อ',
      contactAria: 'ข้อมูลติดต่อ',
      contactDrawerAria: 'ข้อมูลติดต่อของคุณ',
      contactName: 'ชื่อ-นามสกุล',
      contactEmail: 'อีเมลติดต่อ',
      contactPhone: 'เบอร์โทรศัพท์',
      contactCompany: 'บริษัท / องค์กร',
      contactCompanyAria: 'บริษัท',
      starters: [
        'แนะนำแพ็กเกจ eSIM เวียดนาม 7 วันหน่อยครับ',
        'ตรวจสอบเครื่องรองรับ eSIM ด้วย *#06#',
        'วิธีติดตั้งและเปิดใช้งาน eSIM บน iPhone',
      ],
    },
    'hi-IN': {
      defaultTitle: 'BlueAI सहायक',
      ready: 'तैयार',
      connecting: 'कनेक्ट हो रहा है…',
      replying: 'उत्तर दे रहा है…',
      offline: 'ऑफ़लाइन',
      placeholder: 'अपना प्रश्न लिखें…',
      inputLabel: 'संदेश',
      send: 'भेजें',
      newChat: 'नई चैट',
      close: 'सहायक बंद करें',
      openPrefix: 'खोलें',
      closePrefix: 'बंद करें',
      copy: 'कॉपी करें',
      copied: 'कॉपी हो गया',
      helpful: 'उपयोगी',
      notHelpful: 'अनुपयोगी',
      typing: 'टाइप हो रहा है…',
      initFailed: 'चैट सत्र शुरू नहीं हो सका।',
      contactBtn: 'संपर्क',
      contactAria: 'संपर्क जानकारी',
      contactDrawerAria: 'आपकी संपर्क जानकारी',
      contactName: 'पूरा नाम',
      contactEmail: 'संपर्क ईमेल',
      contactPhone: 'फ़ोन नंबर',
      contactCompany: 'कंपनी / संस्था',
      contactCompanyAria: 'कंपनी',
      starters: [
        'वियतनाम के लिए 7 दिनों का सबसे अच्छा eSIM प्लान कौन सा है?',
        '*#06# से eSIM संगतता कैसे जांचें?',
        'iPhone पर eSIM इंस्टॉल और सक्रिय करने का तरीका',
      ],
    },
    'lo-LA': {
      defaultTitle: 'ຜູ້ຊ່ວຍ BlueAI',
      ready: 'ພ້ອມໃຫ້ບໍລິການ',
      connecting: 'ກຳລັງເຊື່ອມຕໍ່…',
      replying: 'ກຳລັງຕອບກັບ…',
      offline: 'ອອບໄລນ໌',
      placeholder: 'ພິມຄຳຖາມ…',
      inputLabel: 'ຂໍ້ຄວາມ',
      send: 'ສົ່ງ',
      newChat: 'ແຊັດໃໝ່',
      close: 'ປິດຜູ້ຊ່ວຍ',
      openPrefix: 'ເປີດ',
      closePrefix: 'ປິດ',
      copy: 'ສຳເນົາ',
      copied: 'ສຳເນົາແລ້ວ',
      helpful: 'ເປັນປະໂຫຍດ',
      notHelpful: 'ບໍ່ເປັນປະໂຫຍດ',
      typing: 'ກຳລັງພິມ…',
      initFailed: 'ບໍ່ສາມາດເລີ່ມເຊສຊັນແຊັດໄດ້.',
      contactBtn: 'ຕິດຕໍ່',
      contactAria: 'ຂໍ້ມູນຕິດຕໍ່',
      contactDrawerAria: 'ຂໍ້ມູນຕິດຕໍ່ຂອງທ່ານ',
      contactName: 'ຊື່ ແລະ ນາມສະກຸນ',
      contactEmail: 'ອີເມວຕິດຕໍ່',
      contactPhone: 'ເບີໂທລະສັບ',
      contactCompany: 'ບໍລິສັດ / ອົງກອນ',
      contactCompanyAria: 'ບໍລິສັດ',
      starters: [
        'ແນະນຳແພັກເກັດ eSIM ຫວຽດນາມ 7 ມື້ແດ່',
        'ກວດສອບອຸປະກອນຮອງຮັບ eSIM ດ້ວຍ *#06#',
        'ວິທີຕິດຕັ້ງ ແລະ ເປີດໃຊ້ງານ eSIM ໃນ iPhone',
      ],
    },
    'km-KH': {
      defaultTitle: 'ជំនួយការ BlueAI',
      ready: 'រួចរាល់',
      connecting: 'កំពុងភ្ជាប់…',
      replying: 'កំពុងឆ្លើយតប…',
      offline: 'គ្មានអ៊ីនធឺណិត',
      placeholder: 'វាយបញ្ចូលសំណួរ…',
      inputLabel: 'សារ',
      send: 'ផ្ញើ',
      newChat: 'ជជែកថ្មី',
      close: 'បិទជំនួយការ',
      openPrefix: 'បើក',
      closePrefix: 'បិទ',
      copy: 'ចម្លង',
      copied: 'បានចម្លង',
      helpful: 'មានប្រយោជន៍',
      notHelpful: 'មិនមានប្រយោជន៍',
      typing: 'កំពុងវាយ…',
      initFailed: 'មិនអាចចាប់ផ្តើមការសន្ទនាបានទេ។',
      contactBtn: 'ទំនាក់ទំនង',
      contactAria: 'ព័ត៌មានទំនាក់ទំនង',
      contactDrawerAria: 'ព័ត៌មានទំនាក់ទំនងរបស់អ្នក',
      contactName: 'ឈ្មោះពេញ',
      contactEmail: 'អ៊ីមែលទំនាក់ទំនង',
      contactPhone: 'លេខទូរស័ព្ទ',
      contactCompany: 'ក្រុមហ៊ុន / អង្គភាព',
      contactCompanyAria: 'ក្រុមហ៊ុន',
      starters: [
        'តើគម្រោង eSIM វៀតណាម 7 ថ្ងៃណាល្អជាងគេ?',
        'ពិនិត្យមើលឧបករណ៍គាំទ្រ eSIM តាម *#06#',
        'របៀបដំឡើង និងបើកដំណើរការ eSIM លើ iPhone',
      ],
    },
    'ar-SA': {
      defaultTitle: 'مساعد BlueAI',
      ready: 'جاهز',
      connecting: 'جارٍ الاتصال…',
      replying: 'جارٍ الرد…',
      offline: 'غير متصل',
      placeholder: 'اكتب سؤالك…',
      inputLabel: 'الرسالة',
      send: 'إرسال',
      newChat: 'محادثة جديدة',
      close: 'إغلاق المساعد',
      openPrefix: 'فتح',
      closePrefix: 'إغلاق',
      copy: 'نسخ',
      copied: 'تم النسخ',
      helpful: 'مفيد',
      notHelpful: 'غير مفيد',
      typing: 'جارٍ الكتابة…',
      initFailed: 'تعذّر بدء جلسة الدردشة.',
      contactBtn: 'تواصل',
      contactAria: 'معلومات التواصل',
      contactDrawerAria: 'معلومات التواصل الخاصة بك',
      contactName: 'الاسم الكامل',
      contactEmail: 'البريد الإلكتروني',
      contactPhone: 'رقم الهاتف',
      contactCompany: 'الشركة / المؤسسة',
      contactCompanyAria: 'الشركة',
      starters: [
        'ما أفضل باقة eSIM لفيتنام لمدة 7 أيام؟',
        'التحقق من توافق الجهاز مع eSIM عبر *#06#',
        'كيفية تثبيت وتفعيل eSIM على iPhone',
      ],
    },
  };

  let activeLang = normalizeLocale(script.dataset.lang)
    || normalizeLocale(document.documentElement.lang)
    || normalizeLocale(typeof navigator !== 'undefined' ? navigator.language : '')
    || 'vi';

  const t = (key) => {
    const bundle = UI_STRINGS[activeLang] || UI_STRINGS.vi;
    return bundle[key] !== undefined ? bundle[key] : UI_STRINGS.vi[key];
  };
  const getTitle = () => explicitTitle || t('defaultTitle');

  const mount = document.createElement('div');
  mount.setAttribute('data-blueai-widget', botKey);
  mount.dataset.position = position;
  document.body.appendChild(mount);
  const root = mount.attachShadow({ mode: 'open' });

  const style = document.createElement('style');
  style.textContent = `
    :host { direction: ltr; --blueai-primary: ${primaryColor}; color: #0f172a; font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans Devanagari", "Nirmala UI", "Noto Sans Lao", "Leelawadee UI", "Noto Sans Khmer", "Khmer OS System", "Noto Sans Arabic", "Geeza Pro", Tahoma, sans-serif; }
    * { box-sizing: border-box; }
    button, input, textarea { font: inherit; }
    .launcher { position: fixed; right: 22px; left: auto; bottom: 22px; z-index: 2147483000; width: 58px; height: 58px; border: 0; border-radius: 20px; color: white; background: var(--blueai-primary); box-shadow: 0 18px 45px rgba(15, 23, 42, .28); cursor: pointer; display: grid; place-items: center; transition: transform .2s ease; }
    .launcher.pos-left { left: 22px; right: auto; }
    .launcher:hover { transform: translateY(-2px); }
    .launcher svg { width: 27px; height: 27px; }
    .panel { position: fixed; right: 22px; left: auto; bottom: 92px; z-index: 2147483000; width: min(390px, calc(100vw - 24px)); height: min(620px, calc(100vh - 118px)); height: min(620px, calc(100dvh - 118px)); overflow: hidden; border: 1px solid #dbe4f0; border-radius: 24px; background: white; box-shadow: 0 24px 70px rgba(15, 23, 42, .25); display: none; flex-direction: column; }
    .panel.pos-left { left: 22px; right: auto; }
    .panel.open { display: flex; animation: blueai-in .18s ease-out; }
    @keyframes blueai-in { from { opacity: 0; transform: translateY(10px) scale(.98); } }
    .header { order: 1; display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 14px 16px; color: white; background: linear-gradient(135deg, var(--blueai-primary), #0891b2); }
    .identity { display: flex; align-items: center; gap: 10px; min-width: 0; flex: 1; }
    .avatar { width: 38px; height: 38px; flex: 0 0 auto; border-radius: 14px; background: rgba(255,255,255,.18); display: grid; place-items: center; font-weight: 900; }
    .identity-text { min-width: 0; }
    .name { margin: 0; font-size: 14px; font-weight: 800; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .status { margin: 2px 0 0; font-size: 11px; opacity: .86; }
    .header-actions { display: flex; align-items: center; gap: 5px; flex: 0 0 auto; }
    .contact-toggle { border: 1px solid rgba(255,255,255,.28); border-radius: 10px; background: rgba(255,255,255,.14); color: white; height: 28px; padding: 0 8px; cursor: pointer; font-size: 11px; font-weight: 600; display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
    .contact-toggle:hover { background: rgba(255,255,255,.24); }
    .contact-toggle svg { width: 13px; height: 13px; }
    .new-chat { border: 1px solid rgba(255,255,255,.28); border-radius: 10px; background: rgba(255,255,255,.14); color: white; height: 28px; padding: 0 8px; font-size: 11px; font-weight: 600; cursor: pointer; white-space: nowrap; }
    .new-chat:hover { background: rgba(255,255,255,.24); }
    .close { border: 0; border-radius: 10px; background: transparent; color: white; width: 32px; height: 32px; cursor: pointer; font-size: 22px; line-height: 1; display: grid; place-items: center; }
    .close:hover { background: rgba(255,255,255,.14); }
    .messages { order: 2; flex: 1; overflow: auto; padding: 18px 14px; background: #f8fafc; }
    .row { display: flex; margin: 0 0 12px; }
    .row.user { justify-content: flex-end; }
    .row.assistant, .row.typing-row { flex-direction: column; align-items: flex-start; }
    .bubble { max-width: 84%; padding: 10px 13px; border-radius: 16px; background: white; border: 1px solid #e2e8f0; box-shadow: 0 3px 12px rgba(15,23,42,.04); font-size: 13px; line-height: 1.7; white-space: pre-wrap; overflow-wrap: anywhere; unicode-bidi: plaintext; text-align: start; font-family: Inter, ui-sans-serif, system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", "Noto Sans Devanagari", "Nirmala UI", "Noto Sans Lao", "Leelawadee UI", "Noto Sans Khmer", "Khmer OS System", "Noto Sans Arabic", "Geeza Pro", Tahoma, sans-serif; }
    .bubble a { color: #1d4ed8; text-decoration: underline; word-break: break-word; }
    .row.user .bubble { color: white; border-color: transparent; background: var(--blueai-primary); border-bottom-right-radius: 5px; }
    .row.user .bubble a { color: #e0f2fe; }
    .row.assistant .bubble, .row.typing-row .bubble { border-bottom-left-radius: 5px; }
    .bubble.typing { display: inline-flex; align-items: center; gap: 5px; padding: 12px 15px; min-height: 40px; }
    .typing-dot { width: 7px; height: 7px; border-radius: 999px; background: #64748b; opacity: .4; animation: blueai-bounce 1.2s infinite ease-in-out; }
    .typing-dot:nth-child(2) { animation-delay: .18s; }
    .typing-dot:nth-child(3) { animation-delay: .36s; }
    @keyframes blueai-bounce { 0%, 80%, 100% { transform: translateY(0); opacity: .35; } 40% { transform: translateY(-4px); opacity: 1; } }
    .row-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; margin-top: 6px; max-width: 90%; }
    .copy-pills { display: flex; flex-wrap: wrap; gap: 5px; }
    .copy-pill { display: inline-flex; align-items: center; gap: 6px; border: 1px solid #cbd5e1; border-radius: 999px; background: white; color: #0f172a; padding: 3px 9px; font-size: 11px; cursor: pointer; transition: border-color .15s, background .15s; }
    .copy-pill:hover { border-color: var(--blueai-primary); background: #f8fafc; }
    .copy-pill.copied { border-color: #10b981; background: #ecfdf5; color: #065f46; }
    .copy-code { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; font-size: 11px; font-weight: 600; }
    .copy-label { opacity: .78; font-weight: 600; }
    .feedback-bar { display: inline-flex; align-items: center; gap: 4px; }
    .feedback-btn { border: 1px solid #e2e8f0; border-radius: 999px; background: white; color: #475569; padding: 2px 7px; font-size: 11px; line-height: 1.4; cursor: pointer; opacity: .78; transition: opacity .15s, border-color .15s, background .15s; }
    .feedback-btn:hover { opacity: 1; border-color: #94a3b8; }
    .feedback-btn.active { opacity: 1; border-color: var(--blueai-primary); background: #eff6ff; color: #1e3a8a; }
    .starters { display: flex; flex-wrap: wrap; gap: 6px; margin: 4px 0 12px; }
    .starter-chip { border: 1px solid #cbd5e1; border-radius: 14px; background: white; color: #1e293b; padding: 6px 11px; font-size: 12px; line-height: 1.4; cursor: pointer; text-align: start; unicode-bidi: plaintext; transition: border-color .15s, background .15s; }
    .starter-chip:hover { border-color: var(--blueai-primary); background: #eff6ff; }
    .contact-drawer { order: 4; display: none; grid-template-columns: 1fr 1fr; gap: 6px; padding: 10px 12px; border-top: 1px solid #e2e8f0; background: #f1f5f9; }
    .contact-drawer.open { display: grid; }
    .contact-field { width: 100%; min-width: 0; border: 1px solid #cbd5e1; border-radius: 10px; padding: 7px 9px; font-size: 12px; color: #0f172a; background: white; outline: none; unicode-bidi: plaintext; text-align: start; }
    .contact-field:focus { border-color: var(--blueai-primary); }
    .composer { order: 5; display: flex; align-items: flex-end; gap: 8px; padding: 12px; border-top: 1px solid #e2e8f0; background: white; }
    .input { flex: 1; min-width: 0; border: 1px solid #cbd5e1; border-radius: 14px; padding: 9px 12px; color: #0f172a; background: white; outline: none; resize: none; overflow-y: hidden; scrollbar-width: thin; min-height: 41px; max-height: 112px; line-height: 1.45; unicode-bidi: plaintext; text-align: start; }
    .input:focus { border-color: var(--blueai-primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--blueai-primary) 16%, transparent); }
    .send { width: 41px; height: 41px; flex: 0 0 auto; border: 0; border-radius: 13px; color: white; background: var(--blueai-primary); cursor: pointer; display: grid; place-items: center; }
    .send:disabled { opacity: .45; cursor: wait; }
    .send svg { width: 18px; height: 18px; }
    .notice { order: 3; padding: 8px 12px; background: #fff7ed; color: #9a3412; border-top: 1px solid #fed7aa; font-size: 11px; display: none; unicode-bidi: plaintext; text-align: start; }
    .notice.visible { display: block; }
    @media (max-width: 520px) {
      .panel { right: 12px; left: 12px; width: auto; bottom: calc(76px + env(safe-area-inset-bottom, 0px)); height: calc(100vh - 96px - env(safe-area-inset-bottom, 0px)); height: calc(100dvh - 96px - env(safe-area-inset-bottom, 0px)); }
      .panel.pos-left { left: 12px; right: 12px; }
      .launcher { right: 14px; bottom: calc(14px + env(safe-area-inset-bottom, 0px)); }
      .launcher.pos-left { left: 14px; right: auto; }
    }
    @media (prefers-reduced-motion: reduce) { .panel.open { animation: none; } .launcher { transition: none; } .typing-dot { animation: none; opacity: .7; } }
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
  launcher.className = position === 'left' ? 'launcher pos-left' : 'launcher';
  launcher.appendChild(icon('M21 15a4 4 0 0 1-4 4H8l-5 3V7a4 4 0 0 1 4-4h10a4 4 0 0 1 4 4z'));
  root.appendChild(launcher);

  const panel = document.createElement('section');
  panel.className = position === 'left' ? 'panel pos-left' : 'panel';
  panel.setAttribute('role', 'dialog');
  root.appendChild(panel);

  const header = document.createElement('header');
  header.className = 'header';
  const identity = document.createElement('div');
  identity.className = 'identity';
  const avatar = document.createElement('div');
  avatar.className = 'avatar';
  avatar.textContent = 'b';
  const identityText = document.createElement('div');
  identityText.className = 'identity-text';
  const name = document.createElement('p');
  name.className = 'name';
  const status = document.createElement('p');
  status.className = 'status';
  identityText.append(name, status);
  identity.append(avatar, identityText);
  const headerActions = document.createElement('div');
  headerActions.className = 'header-actions';
  const contactToggle = document.createElement('button');
  contactToggle.type = 'button';
  contactToggle.className = 'contact-toggle';
  contactToggle.setAttribute('aria-expanded', 'false');
  contactToggle.appendChild(icon('M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2 M12 3a4 4 0 1 0 0 8 4 4 0 0 0 0-8z'));
  const contactToggleLabel = document.createElement('span');
  contactToggle.appendChild(contactToggleLabel);
  const newChatBtn = document.createElement('button');
  newChatBtn.type = 'button';
  newChatBtn.className = 'new-chat';
  const close = document.createElement('button');
  close.type = 'button';
  close.className = 'close';
  close.textContent = '×';
  headerActions.append(contactToggle, newChatBtn, close);
  header.append(identity, headerActions);
  panel.appendChild(header);

  const messages = document.createElement('div');
  messages.className = 'messages';
  messages.setAttribute('aria-live', 'polite');
  panel.appendChild(messages);

  const startersContainer = document.createElement('div');
  startersContainer.className = 'starters';

  const notice = document.createElement('div');
  notice.className = 'notice';
  notice.setAttribute('dir', 'auto');
  panel.appendChild(notice);

  const form = document.createElement('form');
  form.className = 'composer';
  const input = document.createElement('textarea');
  input.className = 'input';
  input.rows = 1;
  input.setAttribute('dir', 'auto');
  input.maxLength = 2000;
  const send = document.createElement('button');
  send.className = 'send';
  send.type = 'submit';
  send.appendChild(icon('m22 2-7 20-4-9-9-4Z M22 2 11 13'));
  form.append(input, send);
  panel.appendChild(form);

  const contactDrawer = document.createElement('div');
  contactDrawer.className = 'contact-drawer';
  let contactFields = null;
  const createContactField = (fieldKey, placeholder, label, initialValue, type = 'text', maxLen = 160) => {
    const field = document.createElement('input');
    field.type = type;
    field.className = 'contact-field';
    field.dataset.contactField = fieldKey;
    field.setAttribute('dir', 'auto');
    field.maxLength = maxLen;
    field.placeholder = placeholder;
    field.setAttribute('aria-label', label);
    field.value = initialValue;
    return field;
  };
  const syncContactFieldLabels = () => {
    if (!contactFields) return;
    contactFields.fullName.placeholder = t('contactName');
    contactFields.fullName.setAttribute('aria-label', t('contactName'));
    contactFields.email.placeholder = t('contactEmail');
    contactFields.email.setAttribute('aria-label', t('contactEmail'));
    contactFields.phone.placeholder = t('contactPhone');
    contactFields.phone.setAttribute('aria-label', t('contactPhone'));
    contactFields.company.placeholder = t('contactCompany');
    contactFields.company.setAttribute('aria-label', t('contactCompanyAria'));
  };
  const ensureContactFields = () => {
    if (contactFields) return contactFields;
    contactFields = {
      fullName: createContactField('fullName', t('contactName'), t('contactName'), initialCustomerAttrs.fullName, 'text', 120),
      email: createContactField('email', t('contactEmail'), t('contactEmail'), initialCustomerAttrs.email, 'email', 160),
      phone: createContactField('phone', t('contactPhone'), t('contactPhone'), initialCustomerAttrs.phone, 'tel', 40),
      company: createContactField('company', t('contactCompany'), t('contactCompanyAria'), initialCustomerAttrs.company, 'text', 160),
    };
    contactDrawer.append(contactFields.fullName, contactFields.email, contactFields.phone, contactFields.company);
    return contactFields;
  };
  if (script.dataset.collectContact === 'true') {
    ensureContactFields();
    contactDrawer.classList.add('open');
    contactToggle.setAttribute('aria-expanded', 'true');
  }
  contactToggle.addEventListener('click', () => {
    ensureContactFields();
    const isOpen = contactDrawer.classList.toggle('open');
    contactToggle.setAttribute('aria-expanded', String(isOpen));
  });
  panel.appendChild(contactDrawer);

  const buildCustomerContext = () => {
    const externalId = initialCustomerAttrs.externalId;
    const fullName = sanitizeText(contactFields ? contactFields.fullName.value : '', 120) || initialCustomerAttrs.fullName;
    const email = sanitizeText(contactFields ? contactFields.email.value : '', 160) || initialCustomerAttrs.email;
    const phone = sanitizeText(contactFields ? contactFields.phone.value : '', 40) || initialCustomerAttrs.phone;
    const company = sanitizeText(contactFields ? contactFields.company.value : '', 160) || initialCustomerAttrs.company;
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
  let cooldownUntil = 0;
  let cooldownTimer = null;
  let cooldownNoticeFormatter = null;
  let pendingRequestId = null;
  let pendingDraft = null;
  let destroyed = false;
  let mountObserver = null;
  let composing = false;
  let compositionEndedAt = Number.NEGATIVE_INFINITY;
  let statusKey = 'ready';
  let entries = [];

  const isCoolingDown = () => cooldownUntil > Date.now();
  const syncSendDisabled = () => {
    send.disabled = busy || isCoolingDown();
  };
  const clearCooldown = (hideNotice = false) => {
    if (cooldownTimer !== null) {
      window.clearInterval(cooldownTimer);
      cooldownTimer = null;
    }
    cooldownUntil = 0;
    cooldownNoticeFormatter = null;
    syncSendDisabled();
    if (hideNotice) {
      notice.classList.remove('visible');
      notice.textContent = '';
    }
  };
  const destroy = () => {
    if (destroyed) return;
    destroyed = true;
    clearCooldown(false);
    if (mountObserver) {
      mountObserver.disconnect();
      mountObserver = null;
    }
    window.removeEventListener('pagehide', destroy);
  };
  mount.destroy = destroy;
  window.addEventListener('pagehide', destroy);
  if (typeof MutationObserver !== 'undefined' && mount.parentNode) {
    mountObserver = new MutationObserver(() => {
      if (!mount.isConnected) destroy();
    });
    mountObserver.observe(mount.parentNode, { childList: true });
  }

  const setStatus = (nextKey) => {
    statusKey = nextKey;
    status.textContent = t(nextKey);
  };

  const resizeInput = () => {
    input.style.height = 'auto';
    const scrollH = input.scrollHeight || 0;
    const nextHeight = Math.min(scrollH, 112);
    if (nextHeight > 0) {
      input.style.height = `${nextHeight}px`;
    }
    input.style.overflowY = scrollH > 112 ? 'auto' : 'hidden';
  };
  input.addEventListener('input', () => {
    resizeInput();
    pendingRequestId = null;
    pendingDraft = null;
  });

  const persistState = () => {
    try {
      if (!sessionId || !accessToken) return;
      window.sessionStorage.setItem(storageKey, JSON.stringify({
        sessionId,
        accessToken,
        activeLang,
        entries,
      }));
    } catch {}
  };

  const clearPersistedState = () => {
    try {
      window.sessionStorage.removeItem(storageKey);
    } catch {}
  };

  const loadPersistedState = () => {
    try {
      const raw = window.sessionStorage.getItem(storageKey);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object') return null;
      if (typeof parsed.sessionId !== 'string' || typeof parsed.accessToken !== 'string' || !Array.isArray(parsed.entries)) {
        return null;
      }
      return parsed;
    } catch {
      return null;
    }
  };

  const hasUserTurns = () => entries.some((item) => item && item.role === 'user');

  const renderStarters = () => {
    startersContainer.replaceChildren();
    if (hasUserTurns()) {
      startersContainer.remove();
      return;
    }
    const items = t('starters');
    if (!Array.isArray(items) || items.length === 0) return;
    items.slice(0, 3).forEach((label) => {
      const chip = document.createElement('button');
      chip.type = 'button';
      chip.className = 'starter-chip';
      chip.setAttribute('dir', 'auto');
      chip.textContent = label;
      chip.addEventListener('click', () => {
        if (busy || isCoolingDown()) return;
        input.value = label;
        resizeInput();
        form.requestSubmit();
      });
      startersContainer.appendChild(chip);
    });
    if (startersContainer.parentNode !== messages) {
      messages.appendChild(startersContainer);
    }
    messages.scrollTop = messages.scrollHeight;
  };

  const hideStarters = () => {
    startersContainer.remove();
  };

  const applyLocaleChrome = () => {
    const titleText = getTitle();
    name.textContent = titleText;
    panel.setAttribute('aria-label', titleText);
    const open = panel.classList.contains('open');
    launcher.setAttribute('aria-label', `${open ? t('closePrefix') : t('openPrefix')} ${titleText}`);
    status.textContent = t(statusKey);
    input.placeholder = t('placeholder');
    input.setAttribute('aria-label', t('inputLabel'));
    send.setAttribute('aria-label', t('send'));
    contactToggleLabel.textContent = t('contactBtn');
    contactToggle.setAttribute('aria-label', t('contactAria'));
    contactDrawer.setAttribute('aria-label', t('contactDrawerAria'));
    syncContactFieldLabels();
    newChatBtn.textContent = t('newChat');
    newChatBtn.setAttribute('aria-label', t('newChat'));
    close.setAttribute('aria-label', t('close'));

    root.querySelectorAll('.copy-pill').forEach((pill) => {
      if (pill.dataset.copied === 'true') return;
      const label = pill.querySelector('.copy-label');
      if (label) label.textContent = t('copy');
    });
    root.querySelectorAll('.feedback-btn').forEach((btn) => {
      btn.setAttribute('aria-label', btn.dataset.rating === 'down' ? t('notHelpful') : t('helpful'));
    });
    if (!hasUserTurns() && messages.children.length > 0) {
      renderStarters();
    }
  };

  const setActiveLang = (nextLang) => {
    const normalized = normalizeLocale(nextLang);
    if (!normalized || normalized === activeLang) return;
    activeLang = normalized;
    applyLocaleChrome();
    persistState();
  };

  applyLocaleChrome();
  resizeInput();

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
    if (composing || recentlyEnded || event.isComposing || event.keyCode === 229 || event.repeat) return;
    if (event.shiftKey) {
      const start = input.selectionStart ?? input.value.length;
      const end = input.selectionEnd ?? input.value.length;
      input.value = `${input.value.slice(0, start)}\n${input.value.slice(end)}`;
      input.selectionStart = start + 1;
      input.selectionEnd = start + 1;
      pendingRequestId = null;
      pendingDraft = null;
      resizeInput();
      return;
    }
    form.requestSubmit();
  });

  const RTL_CHAR_RE = /[\u0590-\u05FF\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDFF\uFE70-\uFEFF]/;
  const LINK_TOKEN_SOURCE = [
    String.raw`https?:\/\/(?:[^\s<>'"،؛؟.,!?;:)]|[.,!?;:)](?=[^\s<>'"،؛؟]))+`,
    String.raw`mailto:[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}`,
    String.raw`tel:\+?[0-9][0-9().-]{2,}[0-9)]`,
  ].join('|');
  const LTR_ISLAND_SOURCE = [
    LINK_TOKEN_SOURCE,
    String.raw`BLU-ESIM-[A-Za-z0-9 ._-]{1,140}-[A-Fa-f0-9]{8}`,
    String.raw`[*#][0-9*#]{2,}`,
    String.raw`[A-Za-z][A-Za-z0-9+]*(?: [A-Za-z0-9+]+)*(?:\s+>\s+[A-Za-z][A-Za-z0-9+]*(?: [A-Za-z0-9+]+)*)+`,
    String.raw`(?:\d[\d.,\u066B\u066C]*|[\u0660-\u0669][\u0660-\u0669\u066B\u066C.,]*)\s*(?:VND|USD|EUR|GBP|CHF|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|BRL|INR|LAK|KHR|SAR|AED|QAR|KWD|EGP|MAD|₫|\$|€|£|¥|₩|₽|฿|₹|₭|៛)`,
    String.raw`(?:VND|USD|EUR|GBP|CHF|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|BRL|INR|LAK|KHR|\$|€|£|¥|₹|₭|៛)\s*(?:\d[\d.,\u066B\u066C]*|[\u0660-\u0669][\u0660-\u0669\u066B\u066C.,]*)`,
    String.raw`\d+(?:[.,]\d+)?\s*(?:KB|MB|GB|TB|Mbps|kbps)(?:\s*[-–/]\s*\d+(?:[.,]\d+)?\s*(?:KB|MB|GB|TB|Mbps|kbps)?)*`,
    String.raw`\b[A-Z]{2,}(?:-[A-Za-z0-9]{2,})+\b`,
    String.raw`SM-DP\+|Wi-Fi|\b(?:eSIM|APN|EID|QR|ICCID|iOS|Android|iPhone|iPad|LTE|5G|4G|3G|SIM)\b`,
  ].join('|');
  const LINK_EXACT_RE = new RegExp(`^(?:${LINK_TOKEN_SOURCE})$`, 'i');
  const COPY_CODE_RE = /BLU-ESIM-[A-Za-z0-9 ._-]{1,140}-[A-Fa-f0-9]{8}|\*#06#/g;

  const isSafeHref = (href) => {
    try {
      const lower = href.toLowerCase();
      if (lower.startsWith('mailto:') || lower.startsWith('tel:')) return true;
      const parsed = new URL(href);
      return parsed.protocol === 'http:' || parsed.protocol === 'https:';
    } catch {
      return false;
    }
  };

  const createSafeAnchor = (href) => {
    const anchor = document.createElement('a');
    anchor.href = href;
    anchor.target = '_blank';
    anchor.rel = 'noopener noreferrer';
    anchor.textContent = href;
    return anchor;
  };

  const appendTextWithLtrIslands = (bubble, text) => {
    if (!text) return;
    if (!RTL_CHAR_RE.test(text)) {
      const linkRegex = new RegExp(LINK_TOKEN_SOURCE, 'gi');
      let lastIndex = 0;
      let match;
      while ((match = linkRegex.exec(text)) !== null) {
        if (match.index > lastIndex) {
          bubble.appendChild(document.createTextNode(text.slice(lastIndex, match.index)));
        }
        if (isSafeHref(match[0])) {
          bubble.appendChild(createSafeAnchor(match[0]));
        } else {
          bubble.appendChild(document.createTextNode(match[0]));
        }
        lastIndex = linkRegex.lastIndex;
      }
      if (lastIndex < text.length) {
        bubble.appendChild(document.createTextNode(text.slice(lastIndex)));
      }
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
      if (LINK_EXACT_RE.test(match[0]) && isSafeHref(match[0])) {
        span.appendChild(createSafeAnchor(match[0]));
      } else {
        span.textContent = match[0];
      }
      bubble.appendChild(span);
      lastIndex = regex.lastIndex;
    }
    if (lastIndex < text.length) {
      bubble.appendChild(document.createTextNode(text.slice(lastIndex)));
    }
  };

  const extractCopyCodes = (text) => {
    if (!text) return [];
    const seen = new Set();
    const result = [];
    const matches = text.match(COPY_CODE_RE) || [];
    for (const rawCode of matches) {
      const cleanCode = rawCode.startsWith('BLU-ESIM-') ? rawCode.replace(/\s+(?=-)/g, '') : rawCode;
      if (!seen.has(cleanCode)) {
        seen.add(cleanCode);
        result.push(cleanCode);
      }
    }
    return result;
  };

  const createCopyPill = (code) => {
    const pill = document.createElement('button');
    pill.type = 'button';
    pill.className = 'copy-pill';
    pill.dataset.copyValue = code;

    const codeSpan = document.createElement('span');
    codeSpan.className = 'copy-code';
    codeSpan.setAttribute('dir', 'ltr');
    codeSpan.style.unicodeBidi = 'isolate';
    codeSpan.textContent = code;

    const labelSpan = document.createElement('span');
    labelSpan.className = 'copy-label';
    labelSpan.textContent = t('copy');

    pill.append(codeSpan, labelSpan);
    let resetTimer;
    pill.addEventListener('click', () => {
      try {
        if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
          Promise.resolve(navigator.clipboard.writeText(code)).catch(() => {});
        }
      } catch {}
      pill.classList.add('copied');
      pill.dataset.copied = 'true';
      labelSpan.textContent = t('copied');
      if (resetTimer) window.clearTimeout(resetTimer);
      resetTimer = window.setTimeout(() => {
        pill.classList.remove('copied');
        delete pill.dataset.copied;
        labelSpan.textContent = t('copy');
      }, 1800);
    });
    return pill;
  };

  const sendFeedback = async (requestId, rating) => {
    if (!sessionId || !accessToken || !requestId) return false;
    try {
      const res = await fetch(`${apiBase}/api/v1/runtime/sessions/${encodeURIComponent(sessionId)}/feedback`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Widget-Token': accessToken },
        body: JSON.stringify({ requestId, rating }),
      });
      return res.ok;
    } catch {
      return false;
    }
  };

  const createFeedbackBar = (entry) => {
    const bar = document.createElement('div');
    bar.className = 'feedback-bar';

    const syncButtons = () => {
      upBtn.classList.toggle('active', entry.feedback === 'up');
      upBtn.setAttribute('aria-pressed', entry.feedback === 'up' ? 'true' : 'false');
      downBtn.classList.toggle('active', entry.feedback === 'down');
      downBtn.setAttribute('aria-pressed', entry.feedback === 'down' ? 'true' : 'false');
    };

    const handleClick = async (rating) => {
      const previous = entry.feedback ?? null;
      const nextRating = previous === rating ? null : rating;
      entry.feedback = nextRating;
      syncButtons();
      persistState();
      const ok = await sendFeedback(entry.requestId, nextRating);
      if (!ok) {
        entry.feedback = previous;
        syncButtons();
        persistState();
      }
    };

    const upBtn = document.createElement('button');
    upBtn.type = 'button';
    upBtn.className = 'feedback-btn';
    upBtn.dataset.rating = 'up';
    upBtn.textContent = '👍';
    upBtn.setAttribute('aria-label', t('helpful'));
    upBtn.addEventListener('click', () => { void handleClick('up'); });

    const downBtn = document.createElement('button');
    downBtn.type = 'button';
    downBtn.className = 'feedback-btn';
    downBtn.dataset.rating = 'down';
    downBtn.textContent = '👎';
    downBtn.setAttribute('aria-label', t('notHelpful'));
    downBtn.addEventListener('click', () => { void handleClick('down'); });

    syncButtons();
    bar.append(upBtn, downBtn);
    return bar;
  };

  const addMessage = (role, text, options = {}) => {
    const { requestId, feedback = null, persist = true } = options;
    const entry = { role, text, ...(requestId ? { requestId } : {}), ...(feedback ? { feedback } : {}) };
    if (persist) {
      entries.push(entry);
    }

    const row = document.createElement('div');
    row.className = `row ${role}`;
    const bubble = document.createElement('div');
    bubble.className = 'bubble';
    bubble.setAttribute('dir', 'auto');
    appendTextWithLtrIslands(bubble, text);
    row.appendChild(bubble);

    if (role === 'assistant') {
      const copyCodes = extractCopyCodes(text);
      if (copyCodes.length > 0 || requestId) {
        const actions = document.createElement('div');
        actions.className = 'row-actions';
        if (copyCodes.length > 0) {
          const pills = document.createElement('div');
          pills.className = 'copy-pills';
          copyCodes.forEach((code) => pills.appendChild(createCopyPill(code)));
          actions.appendChild(pills);
        }
        if (requestId) {
          actions.appendChild(createFeedbackBar(entry));
        }
        row.appendChild(actions);
      }
    }

    messages.appendChild(row);
    messages.scrollTop = messages.scrollHeight;
    if (persist) {
      persistState();
    }
    return { row, entry };
  };

  const showTypingIndicator = () => {
    const row = document.createElement('div');
    row.className = 'row typing-row';
    const bubble = document.createElement('div');
    bubble.className = 'bubble typing';
    bubble.setAttribute('aria-label', t('typing'));
    for (let i = 0; i < 3; i += 1) {
      const dot = document.createElement('span');
      dot.className = 'typing-dot';
      dot.setAttribute('aria-hidden', 'true');
      bubble.appendChild(dot);
    }
    row.appendChild(bubble);
    messages.appendChild(row);
    messages.scrollTop = messages.scrollHeight;
    return row;
  };

  const showError = (message) => {
    notice.textContent = message;
    notice.classList.add('visible');
  };

  const startCooldown = (seconds, formatNotice) => {
    if (destroyed) return;
    const clampedSeconds = Number.isFinite(seconds) && seconds > 0 ? Math.ceil(seconds) : 15;
    clearCooldown(false);
    cooldownUntil = Date.now() + clampedSeconds * 1000;
    cooldownNoticeFormatter = typeof formatNotice === 'function' ? formatNotice : null;
    syncSendDisabled();
    cooldownTimer = window.setInterval(() => {
      if (destroyed || !mount.isConnected) {
        destroy();
        return;
      }
      const remaining = Math.ceil((cooldownUntil - Date.now()) / 1000);
      if (remaining <= 0 || Date.now() >= cooldownUntil) {
        clearCooldown(true);
        return;
      }
      send.disabled = true;
      if (cooldownNoticeFormatter) {
        showError(cooldownNoticeFormatter(remaining));
      }
    }, 1000);
  };

  const resetSession = () => {
    initialized = false;
    sessionId = undefined;
    accessToken = undefined;
  };

  const readRetryAfterSeconds = async (response) => {
    const header = response.headers.get('Retry-After');
    if (header !== null && header.trim() !== '') {
      const numeric = Number(header);
      if (Number.isFinite(numeric) && numeric > 0) return Math.ceil(numeric);
      const dateMs = Date.parse(header);
      if (Number.isFinite(dateMs)) {
        const diff = Math.ceil((dateMs - Date.now()) / 1000);
        if (diff > 0) return diff;
      }
    }
    try {
      const payload = await response.clone().json();
      const bodyRetry = payload?.retryAfterSeconds ?? payload?.error?.retryAfterSeconds;
      const numericBody = Number(bodyRetry);
      if (bodyRetry !== null && bodyRetry !== undefined && bodyRetry !== '' && Number.isFinite(numericBody) && numericBody > 0) {
        return Math.ceil(numericBody);
      }
    } catch {}
    return 15;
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
    switch (normalizeLocale(contentLanguage) || activeLang) {
      case 'en': return `Too many requests. Please try again in ${seconds} second${seconds > 1 ? 's' : ''}.`;
      case 'ja-JP': return `リクエストが多すぎます。${seconds} 秒後にもう一度お試しください。`;
      case 'ko-KR': return `요청이 너무 많습니다. ${seconds}초 후에 다시 시도해 주세요.`;
      case 'zh-CN': return `请求次数过多，请在 ${seconds} 秒后再试。`;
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
    switch (normalizeLocale(contentLanguage) || activeLang) {
      case 'en': return 'The chatbot is not published yet or is temporarily unavailable.';
      case 'ja-JP': return 'チャットボットはまだ公開されていないか、一時的に利用できません。';
      case 'ko-KR': return '챗봇이 아직 게시되지 않았거나 일시적으로 사용할 수 없습니다.';
      case 'zh-CN': return '聊天机器人尚未发布或暂时不可用。';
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
    switch (normalizeLocale(contentLanguage) || activeLang) {
      case 'en': return `Message limit reached. Please try again in ${seconds} second${seconds > 1 ? 's' : ''}.`;
      case 'ja-JP': return `送信制限に達しました。${seconds} 秒後にもう一度お試しください。`;
      case 'ko-KR': return `전송 한도에 도달했습니다. ${seconds}초 후에 다시 시도해 주세요.`;
      case 'zh-CN': return `发送频率过高，请在 ${seconds} 秒后再试。`;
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
    switch (normalizeLocale(contentLanguage) || activeLang) {
      case 'en': return 'Unable to send message. Please try again later.';
      case 'ja-JP': return 'メッセージを送信できませんでした。しばらくしてからもう一度お試しください。';
      case 'ko-KR': return '메시지를 전송할 수 없습니다. 잠시 후 다시 시도해 주세요.';
      case 'zh-CN': return '无法发送消息，请稍后再试。';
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
    const resolvedLang = normalizeLocale(contentLanguage) || activeLang;
    const reconnectLang = reconnectError && typeof reconnectError === 'object'
      ? normalizeLocale(reconnectError.contentLanguage)
      : null;

    if (scriptFlags.thaiInput || resolvedLang === 'th-TH') {
      return 'เซสชันแชตหมดอายุ กรุณาส่งข้อความอีกครั้งเพื่อเริ่มแชตใหม่';
    }
    if (scriptFlags.russianInput || resolvedLang === 'ru-RU') {
      return 'Сеанс чата истёк. Отправьте сообщение ещё раз, чтобы начать новый чат.';
    }
    if (scriptFlags.hindiInput || resolvedLang === 'hi-IN') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'hi-IN') {
        return `चैट सत्र समाप्त हो गया है। ${reconnectError.message}`;
      }
      return 'चैट सत्र समाप्त हो गया है। नया सत्र शुरू करने के लिए कृपया अपना संदेश फिर से भेजें।';
    }
    if (scriptFlags.laoInput || resolvedLang === 'lo-LA') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'lo-LA') {
        return `ເຊສຊັນແຊັດໝົດອາຍຸແລ້ວ. ${reconnectError.message}`;
      }
      return 'ເຊສຊັນແຊັດໝົດອາຍຸແລ້ວ. ກະລຸນາສົ່ງຂໍ້ຄວາມຂອງທ່ານອີກຄັ້ງເພື່ອເລີ່ມເຊສຊັນໃໝ່.';
    }
    if (scriptFlags.khmerInput || resolvedLang === 'km-KH') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'km-KH') {
        return `សម័យជជែកបានផុតកំណត់ហើយ។ ${reconnectError.message}`;
      }
      return 'សម័យជជែកបានផុតកំណត់ហើយ។ សូមផ្ញើសាររបស់លោកអ្នកម្តងទៀតដើម្បីចាប់ផ្តើមសម័យថ្មី។';
    }
    if (scriptFlags.arabicInput || resolvedLang === 'ar-SA') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'ar-SA') {
        return `انتهت صلاحية جلسة الدردشة. ${reconnectError.message}`;
      }
      return 'انتهت صلاحية جلسة الدردشة. يُرجى إعادة إرسال رسالتك لبدء جلسة جديدة.';
    }
    if (scriptFlags.japaneseInput || resolvedLang === 'ja-JP') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'ja-JP') {
        return `チャットセッションの有効期限が切れました。${reconnectError.message}`;
      }
      return 'チャットセッションの有効期限が切れています。新しいセッションを開始するには、もう一度メッセージを送信してください。';
    }
    if (scriptFlags.koreanInput || resolvedLang === 'ko-KR') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'ko-KR') {
        return `채팅 세션이 만료되었습니다. ${reconnectError.message}`;
      }
      return '채팅 세션이 만료되었습니다. 새 세션을 시작하려면 메시지를 다시 전송해 주세요.';
    }
    if (resolvedLang === 'zh-CN') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'zh-CN') {
        return `对话会话已过期。${reconnectError.message}`;
      }
      return '对话会话已过期，请重新发送消息以开始新对话。';
    }
    if (resolvedLang === 'en') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'en') {
        return `Chat session expired. ${reconnectError.message}`;
      }
      return 'Chat session expired. Please send your message again to start a new session.';
    }
    if (resolvedLang === 'es-ES') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'es-ES') {
        return `La sesión de chat ha expirado. ${reconnectError.message}`;
      }
      return 'La sesión de chat ha expirado. Vuelve a enviar tu mensaje para iniciar una nueva sesión.';
    }
    if (resolvedLang === 'pt-PT') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'pt-PT') {
        return `A sessão de chat expirou. ${reconnectError.message}`;
      }
      return 'A sessão de chat expirou. Reenvie a sua mensagem para iniciar uma nova sessão.';
    }
    if (resolvedLang === 'de-DE') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'de-DE') {
        return `Die Chat-Sitzung ist abgelaufen. ${reconnectError.message}`;
      }
      return 'Die Chat-Sitzung ist abgelaufen. Bitte senden Sie Ihre Nachricht erneut, um eine neue Sitzung zu starten.';
    }
    if (resolvedLang === 'it-IT') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'it-IT') {
        return `La sessione di chat è scaduta. ${reconnectError.message}`;
      }
      return 'La sessione di chat è scaduta. Invii nuovamente il messaggio per avviare una nuova sessione.';
    }
    if (resolvedLang === 'fr-FR') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'fr-FR') {
        return `La session de chat a expiré. ${reconnectError.message}`;
      }
      return 'La session de chat a expiré. Veuillez renvoyer votre message pour démarrer une nouvelle session.';
    }
    if (resolvedLang === 'zh-TW') {
      if (reconnectError instanceof Error && reconnectError.message && reconnectLang === 'zh-TW') {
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
    setStatus('connecting');
    notice.classList.remove('visible');
    const sessionMetadata = buildWidgetMetadata();
    const response = await fetch(
      `${apiBase}/api/v1/widget/${encodeURIComponent(botKey)}/sessions?lang=${encodeURIComponent(activeLang)}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(sessionMetadata),
      },
    );
    const sessionLanguage = response.headers.get('Content-Language');
    if (response.status === 429) {
      const seconds = await readRetryAfterSeconds(response);
      startCooldown(seconds, (remaining) => openSessionRateLimitMessage(sessionLanguage, remaining));
      throw errorWithLanguage(openSessionRateLimitMessage(sessionLanguage, seconds), sessionLanguage);
    }
    if (!response.ok) {
      throw errorWithLanguage(openSessionUnavailableMessage(sessionLanguage), sessionLanguage);
    }
    const session = await response.json();
    sessionId = session.sessionId;
    accessToken = session.accessToken;
    initialized = true;
    if (sessionLanguage) {
      setActiveLang(sessionLanguage);
    }
    setStatus('ready');
    if (announceWelcome && session.welcome && session.welcome.message) {
      addMessage('assistant', session.welcome.message, { persist: true });
    }
    if (!hasUserTurns()) {
      renderStarters();
    }
    persistState();
  };

  const initialize = async () => {
    if (initialized || busy) return;
    busy = true;
    send.disabled = true;
    try {
      await openSession(entries.length === 0 && messages.children.length === 0);
    } catch (error) {
      resetSession();
      setStatus('offline');
      showError(error instanceof Error ? error.message : t('initFailed'));
    } finally {
      busy = false;
      syncSendDisabled();
    }
  };

  const restorePersistedSession = () => {
    const saved = loadPersistedState();
    if (!saved) return;
    sessionId = saved.sessionId;
    accessToken = saved.accessToken;
    initialized = true;
    const savedLang = normalizeLocale(saved.activeLang);
    if (savedLang) {
      activeLang = savedLang;
    }
    entries = [];
    messages.replaceChildren();
    for (const item of saved.entries) {
      if (!item || (item.role !== 'user' && item.role !== 'assistant') || typeof item.text !== 'string') continue;
      addMessage(item.role, item.text, {
        requestId: typeof item.requestId === 'string' ? item.requestId : undefined,
        feedback: item.feedback === 'up' || item.feedback === 'down' ? item.feedback : null,
        persist: true,
      });
    }
    applyLocaleChrome();
    setStatus('ready');
    if (!hasUserTurns()) {
      renderStarters();
    }
  };

  restorePersistedSession();

  launcher.addEventListener('click', () => {
    panel.classList.toggle('open');
    const open = panel.classList.contains('open');
    applyLocaleChrome();
    if (open) {
      void initialize();
      window.setTimeout(() => input.focus(), 0);
    }
  });
  close.addEventListener('click', () => {
    panel.classList.remove('open');
    applyLocaleChrome();
    launcher.focus();
  });
  newChatBtn.addEventListener('click', async () => {
    if (busy) return;
    pendingRequestId = null;
    pendingDraft = null;
    clearPersistedState();
    entries = [];
    messages.replaceChildren();
    notice.classList.remove('visible');
    resetSession();
    await initialize();
    input.focus();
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
    if (!message || busy || isCoolingDown()) return;
    if (!initialized) await initialize();
    if (!initialized || !sessionId || !accessToken || busy || isCoolingDown()) return;

    busy = true;
    send.disabled = true;
    notice.classList.remove('visible');
    setStatus('replying');

    const hadUserTurnsBefore = hasUserTurns();
    hideStarters();
    const optimistic = addMessage('user', message, { persist: true });
    input.value = '';
    resizeInput();
    const typingRow = showTypingIndicator();

    try {
      if (!pendingRequestId || pendingDraft !== message) {
        pendingRequestId = createRequestId();
        pendingDraft = message;
      }
      const requestId = pendingRequestId;
      let response = await sendRuntimeMessage(requestId, message);
      const thaiInput = /[\u0E01-\u0E5B]/u.test(message);
      const russianInput = /\p{Script=Cyrillic}/u.test(message);
      const hindiInput = /[\u0900-\u097F]/u.test(message);
      const laoInput = /[\u0E80-\u0EFF]/u.test(message);
      const khmerInput = /[\u1780-\u17FF]/u.test(message);
      const arabicInput = /[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]/u.test(message);
      const japaneseInput = /[\u3040-\u309F\u30A0-\u30FF]/u.test(message);
      const koreanInput = /[\uAC00-\uD7AF\u1100-\u11FF]/u.test(message);
      const scriptFlags = {
        thaiInput,
        russianInput,
        hindiInput,
        laoInput,
        khmerInput,
        arabicInput,
        japaneseInput,
        koreanInput,
      };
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
        setStatus('replying');
        response = await sendRuntimeMessage(requestId, message);
      }
      if (!response.ok && response.status === 429) {
        const seconds = await readRetryAfterSeconds(response);
        const contentLanguage = response.headers.get('Content-Language');
        startCooldown(seconds, (remaining) => messageRateLimitMessage(contentLanguage, remaining));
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
      const responseLanguage = response.headers.get('Content-Language');
      if (responseLanguage) {
        setActiveLang(responseLanguage);
      }
      const payload = await response.json();
      typingRow.remove();
      pendingRequestId = null;
      pendingDraft = null;
      const replyRequestId = payload?.requestId || payload?.result?.requestId || requestId;
      addMessage('assistant', payload.result.message, { requestId: replyRequestId, persist: true });
      setStatus('ready');
    } catch (error) {
      typingRow.remove();
      optimistic.row.remove();
      const entryIdx = entries.indexOf(optimistic.entry);
      if (entryIdx !== -1) entries.splice(entryIdx, 1);
      persistState();
      if (!hadUserTurnsBefore && !hasUserTurns()) {
        renderStarters();
      }
      if (input.value === '') {
        input.value = draft;
        resizeInput();
      }
      setStatus('offline');
      showError(error instanceof Error ? error.message : messageFailedMessage(activeLang));
    } finally {
      if (typingRow.parentNode) typingRow.remove();
      busy = false;
      syncSendDisabled();
      input.focus();
    }
  });
})();
