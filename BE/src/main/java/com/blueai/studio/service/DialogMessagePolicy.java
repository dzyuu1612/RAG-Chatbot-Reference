package com.blueai.studio.service;

import java.util.regex.Pattern;

/** Bounded lexical routing hints, not a claim of semantic intent recognition. */
final class DialogMessagePolicy {
    private static final Pattern GREETING_ONLY = Pattern.compile(
            "(?:(?:xin )?chao(?: ban|anh|chi|em|moi nguoi)?|hello|hi|hey|good morning|good afternoon|good evening)"
                    + "(?: a|nhe|nha)?|你好|您好|早上好|晚上好|早安|午安|晚安|哈囉|안녕하세요|안녕|안녕하십니까|こんにちは|おはようございます|こんばんは|bonjour|bonsoir|salut"
                    + "|привет|здравствуйте|добрый день|добрый вечер|доброе утро|สวัสดี(?:\\s*(?:ครับ|ค่ะ|คะ|จ้า|จ๊ะ))?"
                    + "|hola|buenos dias|buenas tardes|buenas noches|que tal|buenas"
                    + "|ola|oi|bom dia|boa tarde|boa noite|tudo bem"
                    + "|hallo|guten morgen|guten tag|guten abend|servus|gruss gott|gruess gott|gruezi|grueezi"
                    + "|ciao|buongiorno|buonasera|salve");
    private static final Pattern QUESTION_CUE = Pattern.compile(
            "(?:^| )(?:gi|nao|tai sao|vi sao|bao nhieu|ra sao|the nao|khi nao)(?: |$)"
                    + "|(?:^| )co .+ khong(?: |$)|(?:^| )duoc khong(?: |$)"
                    + "|(?:^| )(?:how|what|why|where|when|which|can|could|does|is|are|should|comment|pourquoi|combien|quel|quelle|quels|quelles"
                    + "|como|que|por que|donde|cuando|cuanto|cual|cuales|puedo|puede|puedes"
                    + "|porque|onde|quando|quanto|quantos|quantas|qual|quais|posso|podemos|pode"
                    + "|wie|warum|wieso|wo|wann|welche|welcher|welches|welchen|wieviel|kann|konnen|koennen|kannst|konnte|koennte|funktioniert|gibt es|kosten|kostet|was (?:ist|sind|kostet|kosten)"
                    + "|come|perche|dove|quale|quali|quanti|quante|puo|puoi|potrebbe|potete|funziona|costa|costano|c e|ci sono)(?: |$)");
    private static final Pattern REQUEST_CUE = Pattern.compile(
            "(?:^| )(?:toi can|toi muon|cho toi|giup toi|minh can|minh muon|i need|i want|help me|please help|i can t|i cannot|not working"
                    + "|necesito|quiero|ayuda|no funciona|sin senal|sin internet|sin red"
                    + "|preciso|quero|nao funciona|sem sinal|sem internet|sem rede|nao tenho"
                    + "|ich brauche|ich mochte|ich moechte|brauche hilfe|bitte helfen|funktioniert nicht|kein netz|kein empfang|kein signal|kein internet"
                    + "|ho bisogno|vorrei|voglio|aiuto|non funziona|nessun segnale|senza segnale|senza internet|senza rete|nessuna rete|non ho)(?: |$)");

    private DialogMessagePolicy() { }

    static boolean isGreetingOnly(String normalized) {
        return GREETING_ONLY.matcher(normalized).matches();
    }

    static boolean isIndependentRequest(String message, String normalized, boolean hasRecognizedEntity) {
        if (com.blueai.rag.chat.service.ReplyLanguagePolicy.isFrenchLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isGermanLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isItalianLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isRussianLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isThaiLanguageOnlyRequest(message)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(message)) return false;
        int words = normalized.isBlank() ? 0 : normalized.split(" ").length;
        long han = normalized.codePoints().filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN).count();
        boolean chineseRequest = han >= 4 && !isGreetingOnly(normalized)
                && (message.contains("？") || message.contains("?")
                || normalized.matches(".*(?:如何|怎么|为什么|什么|多少|请问|无法|不能|没有网络|安装|激活|退款|我想|我需要|请帮"
                + "|怎麼|為什麼|什麼|請問|無法|沒有網路|沒有訊號|安裝|啟用|開通|請幫|怎麼買|漫遊|吃到飽|設定).*"));
        // Short slot replies and ambiguous acknowledgements stay in Dialog.
        // An unmatched substantive question must not be trapped by that state.
        long hangul=normalized.codePoints().filter(cp -> Character.UnicodeScript.of(cp)==Character.UnicodeScript.HANGUL).count();
        boolean koreanRequest=hangul>=4&&!isGreetingOnly(normalized)
                && Pattern.compile("어떻게|왜|무엇|얼마|언제|어디|설치|활성화|환불|연결.*안|신호|추천|구매|알려\\s*주|도와\\s*주").matcher(normalized).find();
        boolean japaneseRequest=normalized.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)==Character.UnicodeScript.HIRAGANA
                ||Character.UnicodeScript.of(cp)==Character.UnicodeScript.KATAKANA) && !isGreetingOnly(normalized)
                &&Pattern.compile("どう|なぜ|何|いつ|どこ|教えて|ください|インストール|使えない|圏外|おすすめ|購入|返金").matcher(normalized).find();
        boolean russianRequest = com.blueai.rag.chat.service.ReplyLanguages.russianEnabled()
                && normalized.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.CYRILLIC)
                && !isGreetingOnly(normalized)
                && ((words >= 3 && message.contains("?"))
                || Pattern.compile("(?:^| )(?:как|почему|зачем|что|где|когда|сколько|можно|нужно|хочу|подскажите|помогите|установить|активировать|настроить|подключить|работает|не работает|нет сети|нет сигнала|нет интернета|роуминг|возврат|совместим|посоветуйте|какой|какие)(?: |$)").matcher(normalized).find());
        boolean thaiRequest = com.blueai.rag.chat.service.ReplyLanguages.thaiEnabled()
                && com.blueai.rag.chat.service.ThaiLanguage.hasScript(message)
                && !isGreetingOnly(normalized)
                && Pattern.compile("อย่างไร|ยังไง|ทำไม|เมื่อไหร่|เท่าไหร่|ติดตั้ง|เปิดใช้งาน|โรมมิ่ง|ใช้งานไม่ได้|ไม่มีสัญญาณ|ไม่มีเน็ต|เน็ตไม่ขึ้น|เชื่อมต่อไม่ได้|รองรับไหม|ขอคำแนะนำ")
                        .matcher(com.blueai.rag.chat.service.ThaiLanguage.text(message)).find();
        return chineseRequest || koreanRequest || japaneseRequest || russianRequest || thaiRequest
                || (words >= 4 && (message.contains("?") || QUESTION_CUE.matcher(normalized).find()))
                || (words >= 4 && !hasRecognizedEntity && REQUEST_CUE.matcher(normalized).find());
    }
}
