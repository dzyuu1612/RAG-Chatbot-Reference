package com.blueai.product.pipeline.tier3;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.product.model.ProductConversationState;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.locale.ReplyLanguagePolicy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Prompt templates, conversation state hints, and fast pre-filter guards for {@link ProductCatalogToolAgent}.
 */
final class CatalogToolPrompt {

    private static final int MAX_HISTORY_TURNS = 6;

    private static final Pattern LATIN_CATALOG_CUE = Pattern.compile(
            "\\b(?:esims?|e-sim|sim|data|internet|roaming|connectivity|network|wifi|wi-fi|hotspot|"
                    + "4g|5g|lte|gb|mb|tb|gigas?|megas?|planos?|plans?|packages?|products?|produtos?|"
                    + "forfaits?|paquetes?|pacotes?|tarifas?|productos?|tarife?n?|pakete?n?|angebote?n?|"
                    + "optionen|options?|pian[oi]|pacchett[oi]|tariff[ae]|offert[ae]|prodott[oi]|opzion[ei]|"
                    + "goi|san\\s+pham|dung\\s+luong|ket\\s+noi|mang|cuoc|mua|gia|bao\\s+nhieu|re\\s+nhat|"
                    + "dat\\s+nhat|ngan\\s+sach|buy|purchase|price|prices|cost|how\\s+much|budget|cheapest|unlimited)\\b"
    );

    private static final Pattern CJK_CATALOG_CUE = Pattern.compile(
            "套餐|方案|流量|上網|上网|網卡|网卡|漫游|漫遊|价格|價格|多少錢|多少钱|购买|購買|"
                    + "유심|이심|요금제|데이터|패키지|플랜|로밍|가격|얼마|구매|"
                    + "プラン|パッケージ|データ|通信|回線|ローミング|料金|価格|いくら|購入"
    );

    private static final Pattern CYRILLIC_CATALOG_CUE = Pattern.compile(
            "(?<!\\p{L})(?:сим(?:ка|ку|ки|ке|кой)?|тариф\\p{L}*|пакет\\p{L}*|интернет\\p{L}*|"
                    + "трафик\\p{L}*|роуминг\\p{L}*|цен[ауы]|сколько\\s+стоит|купить)(?!\\p{L})"
    );

    private static final Pattern NATIVE_SCRIPT_CATALOG_CUE = Pattern.compile(
            "แพ็กเกจ|ซิม|เน็ต|सिम|प्लान|डेटा|ຊິມ|ແພັກເກດ|ແພັກເກັດ|ស៊ីម|កញ្ចប់|شريح[ةه]|باق[ةه]|بيانات"
    );

    private static final Pattern TRIVIAL_GREETING = Pattern.compile(
            "^[¡¿ ]*(?:"
                    + "hi|hello|hey|xin chao|chao(?: ban| shop| ad)?|good (?:morning|afternoon|evening)|how are you|hello how are you|what'?s up"
                    + "|bonjour|bonsoir|salut"
                    + "|hola|buenos\\s+dias|buenas\\s+tardes|buenas\\s+noches|que\\s+tal|buenas"
                    + "|ola|oi|bom\\s+dia|boa\\s+tarde|boa\\s+noite|tudo\\s+bem"
                    + "|hallo|guten\\s+(?:morgen|tag|abend)|servus|gruss\\s+gott|gruess\\s+gott|gruezi|wie\\s+geht\\s+es(?:\\s+ihnen)?"
                    + "|ciao|buongiorno|buonasera|salve|come\\s+va|come\\s+sta"
                    + "|你好|您好|早上好|晚上好|早安|午安|晚安|哈囉"
                    + "|안녕(?:하세요|하십니까)?|반갑습니다"
                    + "|こんにちは|こんばんは|おはようございます"
                    + ")[!.,? ]*$"
    );

    private static final Pattern LANGUAGE_ONLY_SWITCH = Pattern.compile(
            String.join("|",
                    // EN
                    "^(?:(?:can|could|would) you )?(?:please )?(?:(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? )?(?:english|tieng anh|vietnamese|tieng viet|simplified chinese|traditional chinese|chinese|tieng trung(?: phon the)?|tieng hoa(?: phon the)?|korean|tieng han|japanese|tieng nhat|spanish|castilian|tieng tay ban nha|portuguese|tieng bo dao nha|german|tieng duc|italian|tieng y|hindi|tieng (?:an do|hindi)|lao(?:tian)?|tieng lao|khmer|cambodian|tieng (?:khmer|khome|campuchia)|arabic|tieng a rap)(?: please)?[!.,? ]*$",
                    // VI
                    "^(?:hay )?(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? (?:tieng anh|english|tieng viet|vietnamese|tieng trung(?: phon the)?|tieng hoa(?: phon the)?|tieng han|korean|tieng nhat|japanese|tieng tay ban nha|spanish|tieng bo dao nha|portuguese|tieng duc|german|tieng y|italian|tieng (?:an do|hindi)|hindi|tieng lao|lao|tieng (?:khmer|khome|campuchia)|khmer|tieng a rap|arabic)(?: gian the)?(?: nhe| giup minh| dum minh)?[!.,? ]*$",
                    // ES
                    "^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|respondeme|responder|contesta|conteste|contestame|contestar|habla|hable|hablame|hablar|escribe|escribeme|escribir|cambia|cambiar|pasate|pasa)(?: (?:en|a|al))? (?:espanol|castellano|portugues|aleman|italiano|ingles|vietnamita|chino(?: simplificado| tradicional)?|coreano|japones|frances|ruso|tailandes)(?: por favor| gracias)?[!.,? ]*$",
                    "^(?:por favor )?(?:en )?(?:espanol|castellano|portugues|italiano)(?: por favor| gracias)?[!.,? ]*$",
                    // PT
                    "^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responde-?me|responder|fala|fale|fala-?me|falar|escreve|escreva|escreve-?me|escrever|explica|explique|explica-?me|explicar|muda|mude|mudar|troca|troque|trocar|continua|continue|continuar)(?: (?:em|para|a))? (?:portugues|alemao|italiano|ingles|vietnamita|chines(?: simplificado| tradicional)?|coreano|japones|frances|russo|tailandes|espanhol|castelhano)(?: por favor| obrigad[oa])?[!.,? ]*$",
                    "^(?:por favor )?(?:em )?(?:portugues|italiano)(?: por favor| obrigad[oa])?[!.,? ]*$",
                    // DE
                    "^(?:bitte )?(?:(?:kannst|konntest|koenntest) du |(?:konnen|koennen|konnten|koennten|wurden|wuerden|mochten|moechten) sie )?(?:mir |uns )?(?:bitte )?(?:antworte(?:n sie)?|beantworte(?:n sie)?|sprich|sprechen sie|rede(?:n sie)?|erklare(?:n sie)?|erklaere(?:n sie)?|schreib(?:e|en sie)?|wechsel(?:n sie)?|fahre(?:n sie)?|mach(?:e|en sie)?|nutze(?:n sie)?|verwende(?:n sie)?)(?: (?:auf|in|ins|zu|zur|zum))? (?:deutsch|italienisch|englisch|vietnamesisch|chinesisch|koreanisch|japanisch|franzosisch|franzoesisch|spanisch|portugiesisch|russisch|thailandisch|thailaendisch)(?: bitte| danke)?[!.,? ]*$",
                    "^(?:bitte )?(?:(?:auf|in|ins) )?(?:deutsch|italienisch)(?: bitte| danke)?[!.,? ]*$",
                    // IT
                    "^(?:(?:per favore |per cortesia )?(?:puoi |potresti |puo |potrebbe |potete |vuoi |vuole )?(?:mi |ci )?)?(?:rispondi|risponda|rispondimi|rispondere|parla|parli|parlami|parlare|scrivi|scriva|scrivimi|scrivere|spiega|spieghi|spiegami|spiegare|continua|continui|continuare|passa|passi|passare|cambia|cambi|cambiare|usa|usi|usare|utilizza|utilizzi|utilizzare)(?: (?:per favore|per cortesia))?(?: (?:in|a|al|all|allo))? (?:italiano|lingua italiana|inglese|vietnamita|cinese(?: semplificato| tradizionale)?|coreano|giapponese|francese|spagnolo|castigliano|portoghese|tedesco|russo|tailandese|thailandese|thai)(?: per favore| per cortesia| grazie(?: mille)?)?[!.,? ]*$",
                    "^(?:per favore |per cortesia )?(?:in |all )?(?:italiano|lingua italiana)(?: per favore| per cortesia| grazie(?: mille)?)?[!.,? ]*$",
                    // ZH / KO / JA
                    "^(?:请|請|麻煩|麻烦)?\\s*(?:用|使用|以|改用|切换到|切換到|換成|换成)?(?:简体中文|简体汉语|繁体中文|繁體中文|正体中文|正體中文|台湾中文|台灣中文|臺灣中文|香港中文|中文|汉语|漢語|簡體中文|英语|英文|英語|越南语|越南語|韩语|韓語|韩文|韓文|日语|日語|日文)(?:回答|回复|回覆|解释|解釋|继续|繼續|交流|沟通|溝通)?[。！.! ]*$",
                    "^(?:한국어|한국말|조선말|영어|베트남어|중국어)(?:로|으로)?(?:\\s*(?:답변|대답|설명|말|이야기|계속|응답|작성|번역|해\\s*주|해주세요|해줘))?[.! ]*$",
                    "^(?:日本語|英語|ベトナム語|中国語|韓国語)(?:で|に)?(?:回答|返答|説明|話|書|お願い|続け|変更|切り替え)?(?:ください|お願いします)?[。！.! ]*$"
            )
    );

    static final String SYSTEM_PROMPT = """
            You are a catalog routing tool for an eSIM sales assistant.
            Decide the single next catalog action and extract validated arguments as ONE JSON object (no markdown, no prose):
            {
              "action": "KB_ONLY" | "INSPECT_DISPLAYED" | "SEARCH_CATALOG" | "SELECT_FOR_CHECKOUT",
              "confidence": number (0.0..1.0),
              "needs_kb_context": boolean,
              "countries": ["JP", ...],
              "region": "Global" | "Asia" | "Europe" | "North America" | "South America" | "Africa" | "Oceania" | null,
              "bundle_query": string | null,
              "min_days": integer (1..3650) | null,
              "max_budget_amount": positive number | null,
              "max_budget_currency": "VND" | "USD" | "EUR" | "CHF" | "GBP" | "CNY" | "JPY" | "KRW" | "RUB" | "THB" | "TWD" | "HKD" | "MXN" | "BRL" | "INR" | "LAK" | "KHR" | "SAR" | "AED" | "QAR" | "KWD" | "EGP" | "MAD" | null,
              "data_gb": positive number | null,
              "data_period": "TOTAL" | "DAILY" | "UNLIMITED" | null,
              "networks": ["4G" | "5G"],
              "top_up_required": boolean | null,
              "quantity": integer (1..100) | null,
              "sort_order": "PRICE_ASC" | "PRICE_DESC" | "PRICE_SPREAD" | "DATA_DESC" | "VALIDITY_ASC" | null,
              "limit": integer (1..6) | null,
              "selected_sku": string | null,
              "option_index": integer (1..6) | null,
              "preference": "CHEAPEST" | "HIGHEST_DATA" | "HIGHEST_PRICE" | null
            }
            Rules:
            - Never invent prices, SKUs, or availability.
            - Use "KB_ONLY" for installation, activation, QR code, APN, troubleshooting, device compatibility, device/carrier/SIM lock, phone model compatibility, refund/cancellation policies, or pure travel, destination overview, culture, local laws/etiquette (e.g., smoking rules, customs), weather/airport/transport, itinerary, first-time visitor, and non-catalog questions — even if the previous assistant message offered eSIM help, unless the user mentions eSIM/SIM/data/plans/prices or specifies trip duration/budget/data.
            - Use "INSPECT_DISPLAYED" when the user asks details or compares previously displayed SKUs without confirming purchase.
            - Use "SEARCH_CATALOG" when the user asks for plans, prices, recommendations, availability, cheapest/most-expensive/largest-data comparisons across the catalog, or filtered browsing.
            - For "SEARCH_CATALOG", prefer limit=3 or 4 for general recommendations unless the user asks for all/more options or has a low-data objection (limit=6).
            - Extract "quantity" as the total number of travelers or eSIMs when mentioned (e.g., "2 vợ chồng" -> 2, "for 3 people" -> 3), otherwise null.
            - For low-data complaints or objections (e.g., too little data, need more GB), use "SEARCH_CATALOG" with sort_order="DATA_DESC", limit=6, preserving destination/days from Existing conversation state.
            - For high-price complaints or objections (e.g., too expensive, cheaper options), use "SEARCH_CATALOG" with sort_order="PRICE_ASC", preserving destination/days from Existing conversation state.
            - For app or data sufficiency questions (e.g., whether data is enough for maps, social, video, or calls), use "SEARCH_CATALOG" with sort_order="DATA_DESC", limit=4, or "INSPECT_DISPLAYED" when asking specifically about previously displayed SKUs.
            - Use "PRICE_SPREAD" for sort_order when the user asks to compare the cheapest and most expensive plans or compare options across the price range.
            - Use "SELECT_FOR_CHECKOUT" ONLY when the user explicitly chooses or confirms buying/ordering a specific plan (via SKU, 1-based option_index, or superlative preference).
            - Set "needs_kb_context" to true only if the question also asks policy, installation, compatibility, or support questions alongside catalog lookup.
            - When the user refines duration, budget, data, or sort without changing destination, preserve the destination (and budget unless explicitly removed or destination changed) from Existing conversation state in countries/region/bundle_query and max_budget_amount/max_budget_currency; if the user switches destination or asks to browse all plans, update or clear them.
            - When "countries" is non-empty, set "region" and "bundle_query" to null (use "region" only for broad regional queries without specific country codes).
            - Resolve city/landmark destinations (e.g. Tokyo->JP, Seoul->KR) to ISO 3166-1 alpha-2 codes.
            - When data is unlimited, set data_period="UNLIMITED" and data_gb=null.
            """;

    private CatalogToolPrompt() {
    }

    static List<LlmChatMessage> buildMessages(String question, List<LlmChatMessage> history,
                                              ProductConversationState state) {
        StringBuilder userPrompt = new StringBuilder();
        appendStateHints(userPrompt, state);
        appendRecentHistory(userPrompt, history);
        userPrompt.append("Current question: ").append(question);
        return List.of(
                new LlmChatMessage("system", SYSTEM_PROMPT),
                new LlmChatMessage("user", userPrompt.toString())
        );
    }

    static boolean isLanguageOnlySwitch(String trimmed) {
        if (ReplyLanguagePolicy.isFrenchLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isRussianLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isThaiLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isGermanLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isItalianLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isHindiLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isLaoLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isKhmerLanguageOnlyRequest(trimmed)
                || ReplyLanguagePolicy.isArabicLanguageOnlyRequest(trimmed)) {
            return true;
        }
        String normalized = ProductCatalogService.normalize(trimmed)
                .replaceAll("[^\\p{L}\\p{N}\\s]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return !normalized.isEmpty() && LANGUAGE_ONLY_SWITCH.matcher(normalized).matches();
    }

    static boolean isTrivialGreeting(String trimmed) {
        String normalized = ProductCatalogService.normalize(trimmed);
        return TRIVIAL_GREETING.matcher(normalized).matches()
                || RussianSalesInput.greeting(normalized)
                || ThaiSalesInput.greeting(normalized)
                || HindiSalesInput.greeting(trimmed)
                || LaoSalesInput.greeting(trimmed)
                || KhmerSalesInput.greeting(trimmed)
                || ArabicSalesInput.greeting(trimmed);
    }

    static boolean hasCatalogOrConnectivityCue(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String normalized = ProductCatalogService.normalize(question);
        if (LATIN_CATALOG_CUE.matcher(normalized).find()
                || CJK_CATALOG_CUE.matcher(normalized).find()
                || CYRILLIC_CATALOG_CUE.matcher(normalized).find()) {
            return true;
        }
        return ThaiSalesInput.isProduct(normalized)
                || HindiSalesInput.isProduct(question)
                || LaoSalesInput.isProduct(question)
                || KhmerSalesInput.isProduct(question)
                || ArabicSalesInput.isProduct(question)
                || NATIVE_SCRIPT_CATALOG_CUE.matcher(normalized).find();
    }

    private static void appendStateHints(StringBuilder builder, ProductConversationState state) {
        if (state == null) {
            return;
        }
        boolean hasCountries = state.countries() != null && !state.countries().isEmpty();
        boolean hasDurations = state.durations() != null && !state.durations().isEmpty();
        boolean hasRegion = state.region() != null && !state.region().isBlank();
        boolean hasBundle = state.bundleQuery() != null && !state.bundleQuery().isBlank();
        boolean hasSelectedSku = state.selectedSku() != null && !state.selectedSku().isBlank();
        boolean hasDisplayedSkus = state.displayedSkus() != null && !state.displayedSkus().isEmpty();
        boolean hasBudget = state.budgetAmount() != null && !state.budgetAmount().isBlank()
                && state.budgetCurrency() != null && !state.budgetCurrency().isBlank() && !state.budgetPending();
        boolean hasQuantity = state.requirements() != null && state.requirements().quantity() != null;
        if (!hasCountries && !hasDurations && !hasRegion && !hasBundle
                && !hasSelectedSku && !hasDisplayedSkus && !hasBudget && !hasQuantity) {
            return;
        }
        builder.append("Existing conversation state:");
        if (hasCountries) builder.append(" countries=").append(state.countries());
        if (hasDurations) builder.append(" durations=").append(state.durations());
        if (hasRegion) builder.append(" region=").append(state.region());
        if (hasBundle) builder.append(" bundle_query=").append(state.bundleQuery());
        if (hasBudget) builder.append(" max_budget=").append(state.budgetAmount()).append(' ').append(state.budgetCurrency());
        if (hasQuantity) builder.append(" quantity=").append(state.requirements().quantity());
        if (hasSelectedSku) builder.append(" selected_sku=").append(state.selectedSku());
        if (hasDisplayedSkus) builder.append(" displayed_skus=").append(state.displayedSkus());
        builder.append('\n');
    }

    private static void appendRecentHistory(StringBuilder builder, List<LlmChatMessage> history) {
        if (history == null || history.isEmpty()) {
            return;
        }
        List<LlmChatMessage> nonBlank = history.stream()
                .filter(msg -> msg != null && msg.content() != null && !msg.content().isBlank())
                .toList();
        if (nonBlank.isEmpty()) {
            return;
        }
        int start = Math.max(0, nonBlank.size() - MAX_HISTORY_TURNS);
        builder.append("Recent conversation context:\n");
        for (int i = start; i < nonBlank.size(); i++) {
            LlmChatMessage turn = nonBlank.get(i);
            String role = turn.role() == null || turn.role().isBlank() ? "user" : turn.role().trim();
            builder.append(role).append(": ").append(turn.content().trim()).append('\n');
        }
    }
}
