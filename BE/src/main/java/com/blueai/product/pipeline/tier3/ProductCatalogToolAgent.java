package com.blueai.product.pipeline.tier3;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductFacts;
import com.blueai.product.locale.ProductLabels;
import com.blueai.product.catalog.ProductQuality;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.auth.exception.ApiException;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.RagCompletionClient;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Bounded LLM tool-calling agent for product catalog lookup, displayed-option inspection,
 * and checkout selection when deterministic parsing does not resolve the customer's turn.
 * All returned facts, prices, and SKUs come strictly from {@link ProductCatalogService}.
 */
@Service
public class ProductCatalogToolAgent {

    private static final Logger LOG = LoggerFactory.getLogger(ProductCatalogToolAgent.class);

    private static final int MAX_HISTORY_TURNS = 6;
    private static final int MAX_OUTPUT_TOKENS = 1024;
    private static final double MIN_CONFIDENCE = 0.70;
    private static final int MIN_DAYS = 1;
    private static final int MAX_DAYS = 3650;
    private static final int MAX_LIMIT = 6;
    private static final int MAX_BUNDLE_QUERY_LEN = 64;
    private static final int MAX_SKU_LEN = 160;
    private static final BigDecimal MB_PER_GB = BigDecimal.valueOf(1024);
    private static final BigDecimal MAX_DATA_MB = new BigDecimal("1000000000");

    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());
    private static final Set<String> VALID_CURRENCIES = Set.of("VND", "USD", "EUR", "CHF", "GBP", "CNY", "JPY", "KRW", "RUB", "THB", "TWD", "HKD", "MXN", "BRL", "INR", "LAK", "KHR", "SAR", "AED", "QAR", "KWD", "EGP", "MAD");
    private static final Set<String> VALID_NETWORKS = Set.of("4G", "5G");
    private static final Map<String, String> CANONICAL_REGIONS = Map.of(
            "global", "Global",
            "asia", "Asia",
            "europe", "Europe",
            "north america", "North America",
            "south america", "South America",
            "africa", "Africa",
            "oceania", "Oceania"
    );

    private static final Pattern TRIVIAL_GREETING = Pattern.compile(
            "^[¡¿ ]*(?:hi|hello|hey|xin chao|chao(?: ban| shop| ad)?|good (?:morning|afternoon|evening)|how are you|hello how are you|what'?s up|bonjour|bonsoir|salut|hola|buenos\\s+dias|buenas\\s+tardes|buenas\\s+noches|que\\s+tal|buenas|ola|oi|bom\\s+dia|boa\\s+tarde|boa\\s+noite|tudo\\s+bem|hallo|guten\\s+(?:morgen|tag|abend)|servus|gruss\\s+gott|gruess\\s+gott|gruezi|wie\\s+geht\\s+es(?:\\s+ihnen)?|ciao|buongiorno|buonasera|salve|come\\s+va|come\\s+sta|你好|您好|早上好|晚上好|早安|午安|晚安|哈囉|안녕(?:하세요|하십니까)?|반갑습니다|こんにちは|こんばんは|おはようございます)[!.,? ]*$");

    private static final Pattern LANGUAGE_ONLY_SWITCH = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? )?(?:english|tieng anh|vietnamese|tieng viet|simplified chinese|traditional chinese|chinese|tieng trung(?: phon the)?|tieng hoa(?: phon the)?|korean|tieng han|japanese|tieng nhat|spanish|castilian|tieng tay ban nha|portuguese|tieng bo dao nha|german|tieng duc|italian|tieng y|hindi|tieng (?:an do|hindi)|lao(?:tian)?|tieng lao|khmer|cambodian|tieng (?:khmer|khome|campuchia)|arabic|tieng a rap)(?: please)?[!.,? ]*$"
                    + "|^(?:hay )?(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? (?:tieng anh|english|tieng viet|vietnamese|tieng trung(?: phon the)?|tieng hoa(?: phon the)?|tieng han|korean|tieng nhat|japanese|tieng tay ban nha|spanish|tieng bo dao nha|portuguese|tieng duc|german|tieng y|italian|tieng (?:an do|hindi)|hindi|tieng lao|lao|tieng (?:khmer|khome|campuchia)|khmer|tieng a rap|arabic)(?: gian the)?(?: nhe| giup minh| dum minh)?[!.,? ]*$"
                    + "|^(?:(?:por favor )?(?:puedes |podrias |puede |podria )?)?(?:responde|responda|respondeme|responder|contesta|conteste|contestame|contestar|habla|hable|hablame|hablar|escribe|escribeme|escribir|cambia|cambiar|pasate|pasa)(?: (?:en|a|al))? (?:espanol|castellano|portugues|aleman|italiano|ingles|vietnamita|chino(?: simplificado| tradicional)?|coreano|japones|frances|ruso|tailandes)(?: por favor| gracias)?[!.,? ]*$"
                    + "|^(?:por favor )?(?:en )?(?:espanol|castellano|portugues|italiano)(?: por favor| gracias)?[!.,? ]*$"
                    + "|^(?:(?:por favor )?(?:podes |podias |pode |poderia )?)?(?:responde|responda|responde-?me|responder|fala|fale|fala-?me|falar|escreve|escreva|escreve-?me|escrever|explica|explique|explica-?me|explicar|muda|mude|mudar|troca|troque|trocar|continua|continue|continuar)(?: (?:em|para|a))? (?:portugues|alemao|italiano|ingles|vietnamita|chines(?: simplificado| tradicional)?|coreano|japones|frances|russo|tailandes|espanhol|castelhano)(?: por favor| obrigad[oa])?[!.,? ]*$"
                    + "|^(?:por favor )?(?:em )?(?:portugues|italiano)(?: por favor| obrigad[oa])?[!.,? ]*$"
                    + "|^(?:bitte )?(?:(?:kannst|konntest|koenntest) du |(?:konnen|koennen|konnten|koennten|wurden|wuerden|mochten|moechten) sie )?(?:mir |uns )?(?:bitte )?(?:antworte(?:n sie)?|beantworte(?:n sie)?|sprich|sprechen sie|rede(?:n sie)?|erklare(?:n sie)?|erklaere(?:n sie)?|schreib(?:e|en sie)?|wechsel(?:n sie)?|fahre(?:n sie)?|mach(?:e|en sie)?|nutze(?:n sie)?|verwende(?:n sie)?)(?: (?:auf|in|ins|zu|zur|zum))? (?:deutsch|italienisch|englisch|vietnamesisch|chinesisch|koreanisch|japanisch|franzosisch|franzoesisch|spanisch|portugiesisch|russisch|thailandisch|thailaendisch)(?: bitte| danke)?[!.,? ]*$"
                    + "|^(?:bitte )?(?:(?:auf|in|ins) )?(?:deutsch|italienisch)(?: bitte| danke)?[!.,? ]*$"
                    + "|^(?:(?:per favore |per cortesia )?(?:puoi |potresti |puo |potrebbe |potete |vuoi |vuole )?(?:mi |ci )?)?(?:rispondi|risponda|rispondimi|rispondere|parla|parli|parlami|parlare|scrivi|scriva|scrivimi|scrivere|spiega|spieghi|spiegami|spiegare|continua|continui|continuare|passa|passi|passare|cambia|cambi|cambiare|usa|usi|usare|utilizza|utilizzi|utilizzare)(?: (?:per favore|per cortesia))?(?: (?:in|a|al|all|allo))? (?:italiano|lingua italiana|inglese|vietnamita|cinese(?: semplificato| tradizionale)?|coreano|giapponese|francese|spagnolo|castigliano|portoghese|tedesco|russo|tailandese|thailandese|thai)(?: per favore| per cortesia| grazie(?: mille)?)?[!.,? ]*$"
                    + "|^(?:per favore |per cortesia )?(?:in |all )?(?:italiano|lingua italiana)(?: per favore| per cortesia| grazie(?: mille)?)?[!.,? ]*$"
                    + "|^(?:请|請|麻煩|麻烦)?\\s*(?:用|使用|以|改用|切换到|切換到|換成|换成)?(?:简体中文|简体汉语|繁体中文|繁體中文|正体中文|正體中文|台湾中文|台灣中文|臺灣中文|香港中文|中文|汉语|漢語|簡體中文|英语|英文|英語|越南语|越南語|韩语|韓語|韩文|韓文|日语|日語|日文)(?:回答|回复|回覆|解释|解釋|继续|繼續|交流|沟通|溝通)?[。！.! ]*$"
                    + "|^(?:한국어|한국말|조선말|영어|베트남어|중국어)(?:로|으로)?(?:\\s*(?:답변|대답|설명|말|이야기|계속|응답|작성|번역|해\\s*주|해주세요|해줘))?[.! ]*$"
                    + "|^(?:日本語|英語|ベトナム語|中国語|韓国語)(?:で|に)?(?:回答|返答|説明|話|書|お願い|続け|変更|切り替え)?(?:ください|お願いします)?[。！.! ]*$");

    private static final String SYSTEM_PROMPT = """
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
            - Use "KB_ONLY" for installation, activation, QR code, APN, troubleshooting, device compatibility, device/carrier/SIM lock, phone model compatibility, refund/cancellation policies, or pure travel/weather/airport/transport and non-catalog questions.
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

    public enum Outcome { PASS_TO_KB, ORDER_SELECTION, CATALOG_CONSULTATION, DETERMINISTIC }

    public record Resolution(Outcome outcome, ProductAdvisor.Grounding grounding, boolean needsKbContext, String toolSummary) {
        public static Resolution passToKb() {
            return new Resolution(Outcome.PASS_TO_KB, null, false, null);
        }

        public static Resolution orderSelection(ProductAdvisor.Grounding grounding) {
            return new Resolution(Outcome.ORDER_SELECTION, grounding, false, null);
        }

        public static Resolution catalogConsultation(ProductAdvisor.Grounding grounding, boolean needsKbContext) {
            return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, needsKbContext, null);
        }

        public static Resolution deterministic(ProductAdvisor.Grounding grounding) {
            return new Resolution(Outcome.DETERMINISTIC, grounding, false, null);
        }
    }

    private enum Action { KB_ONLY, INSPECT_DISPLAYED, SEARCH_CATALOG, SELECT_FOR_CHECKOUT }

    private enum SelectionPreference { CHEAPEST, HIGHEST_DATA, HIGHEST_PRICE }

    private record ToolPlan(
            Action action,
            boolean needsKbContext,
            Set<String> countries,
            String region,
            String bundleQuery,
            Integer minDays,
            ProductCatalogService.Budget maxBudget,
            ProductDataRequirement data,
            ProductSalesRequirements requirements,
            ProductCatalogService.SortOrder sortOrder,
            int limit,
            String selectedSku,
            Integer optionIndex,
            SelectionPreference preference
    ) { }

    private final ProductCatalogService catalog;
    private final RagCompletionClient completionClient;
    private final ObjectMapper mapper;
    private final ObjectReader strictJsonReader;

    @Autowired
    public ProductCatalogToolAgent(ProductCatalogService catalog, RagCompletionClient completionClient, ObjectMapper mapper) {
        this.catalog = catalog;
        this.completionClient = completionClient;
        this.mapper = mapper;
        this.strictJsonReader = mapper == null ? null : mapper.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    }

    public static String sandboxNotice(ReplyLanguagePolicy.State language) {
        String code = language == null || language.code() == null
                ? "vi"
                : language.code().toLowerCase(Locale.ROOT);
        return ProductLabels.label(code, "reply.sandbox");
    }

    public Resolution resolve(String question, List<LlmChatMessage> history, boolean publicAccess,
                              ProductConversationState originalState) {
        if (!catalog.llmCatalogFallbackEnabled() || !catalog.integrationConfigured()
                || (publicAccess && !catalog.publicAdviceEnabled())) {
            return Resolution.passToKb();
        }
        if (question == null || question.isBlank() || completionClient == null || strictJsonReader == null) {
            return Resolution.passToKb();
        }
        String trimmed = question.trim();
        if (isLanguageOnlySwitch(trimmed) || isTrivialGreeting(trimmed)) {
            return Resolution.passToKb();
        }

        ToolPlan plan;
        try {
            List<LlmChatMessage> messages = buildMessages(trimmed, history, originalState);
            String rawResponse = completionClient.completeJson(messages, MAX_OUTPUT_TOKENS);
            plan = parseAndValidate(rawResponse, trimmed, originalState);
        } catch (ApiException error) {
            if (error.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (error.getCode() != null && error.getCode().startsWith("AI_"))) {
                throw error;
            }
            LOG.warn("ProductCatalogToolAgent API error code={} status={}",
                    error.getCode(), error.getStatus() == null ? 0 : error.getStatus().value());
            return Resolution.passToKb();
        } catch (JsonProcessingException error) {
            LOG.warn("ProductCatalogToolAgent JSON parse error: {}", error.getClass().getSimpleName());
            return Resolution.passToKb();
        } catch (RuntimeException error) {
            LOG.warn("ProductCatalogToolAgent unexpected error: {}", error.getClass().getSimpleName());
            return Resolution.passToKb();
        }

        if (plan == null || plan.action() == Action.KB_ONLY) {
            return Resolution.passToKb();
        }

        try {
            return switch (plan.action()) {
                case INSPECT_DISPLAYED -> executeInspectDisplayed(plan, originalState);
                case SEARCH_CATALOG -> executeSearchCatalog(plan, originalState);
                case SELECT_FOR_CHECKOUT -> executeSelectForCheckout(plan, originalState);
                case KB_ONLY -> Resolution.passToKb();
            };
        } catch (ApiException error) {
            if (error.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    || (error.getCode() != null && error.getCode().startsWith("AI_"))) {
                throw error;
            }
            LOG.warn("ProductCatalogToolAgent catalog lookup failed code={} status={}",
                    error.getCode(), error.getStatus() == null ? 0 : error.getStatus().value());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        } catch (DataAccessException error) {
            LOG.warn("ProductCatalogToolAgent database lookup error: {}", error.getClass().getSimpleName());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        }
    }

    private Resolution executeInspectDisplayed(ToolPlan plan, ProductConversationState originalState) {
        List<String> targetSkus = new ArrayList<>();
        if (originalState != null && !originalState.displayedSkus().isEmpty()) {
            targetSkus.addAll(originalState.displayedSkus());
        } else if (plan.selectedSku() != null) {
            targetSkus.add(plan.selectedSku());
        }
        if (targetSkus.isEmpty()) {
            return Resolution.passToKb();
        }
        List<String> boundedSkus = targetSkus.stream().limit(MAX_LIMIT).toList();
        ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(boundedSkus);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }
        ProductConversationState nextState = buildContinuationState(
                originalState, null, facts, null, null, null, null, null, plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, facts, Set.of(), requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, plan.needsKbContext(),
                "INSPECT_DISPLAYED:" + facts.size());
    }

    private Resolution executeSearchCatalog(ToolPlan plan, ProductConversationState originalState) {
        ProductCatalogService.AdviceSnapshot snapshot = catalog.searchForLlmTool(
                plan.countries(), plan.region(), plan.bundleQuery(), plan.minDays(),
                plan.maxBudget(), plan.data(), plan.requirements(), plan.sortOrder(), plan.limit());
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            ProductConversationState nextState = buildContinuationState(
                    originalState, null, List.of(), plan.countries(), plan.minDays(),
                    plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, nextState));
        }
        ProductConversationState nextState = buildContinuationState(
                originalState, null, facts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, facts, Set.of(), requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, plan.needsKbContext(),
                "SEARCH_CATALOG:" + facts.size());
    }

    private Resolution executeSelectForCheckout(ToolPlan plan, ProductConversationState originalState) {
        List<String> previousDisplayed = originalState == null ? List.of() : originalState.displayedSkus();
        if (!previousDisplayed.isEmpty()) {
            return selectFromDisplayed(plan, originalState, previousDisplayed);
        }
        if (plan.selectedSku() != null) {
            ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(List.of(plan.selectedSku()));
            Resolution unavailable = checkAvailability(snapshot, originalState);
            if (unavailable != null) {
                return unavailable;
            }
            List<ProductFacts> facts = eligibleFacts(snapshot);
            if (facts.size() == 1) {
                return buildOrderSelectionResolution(facts.getFirst(), facts, originalState, plan);
            }
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }

        ProductCatalogService.SortOrder searchSort = plan.preference() == null
                ? plan.sortOrder()
                : switch (plan.preference()) {
                    case CHEAPEST -> ProductCatalogService.SortOrder.PRICE_ASC;
                    case HIGHEST_PRICE -> ProductCatalogService.SortOrder.PRICE_DESC;
                    case HIGHEST_DATA -> ProductCatalogService.SortOrder.DATA_DESC;
                };
        ProductCatalogService.AdviceSnapshot snapshot = catalog.searchForLlmTool(
                plan.countries(), plan.region(), plan.bundleQuery(), plan.minDays(),
                plan.maxBudget(), plan.data(), plan.requirements(), searchSort, MAX_LIMIT);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> facts = eligibleFacts(snapshot);
        if (facts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }
        Optional<ProductFacts> winner = resolveWinnerFromFacts(facts, plan.preference(), null, null);
        if (winner.isPresent()) {
            return buildOrderSelectionResolution(winner.get(), facts, originalState, plan);
        }
        return refreshedConsultation(facts, originalState, plan);
    }

    private Resolution selectFromDisplayed(ToolPlan plan, ProductConversationState originalState,
                                           List<String> previousDisplayed) {
        List<String> boundedDisplayed = previousDisplayed.stream().limit(MAX_LIMIT).toList();
        ProductCatalogService.AdviceSnapshot snapshot = catalog.snapshotBySkus(boundedDisplayed);
        Resolution unavailable = checkAvailability(snapshot, originalState);
        if (unavailable != null) {
            return unavailable;
        }
        List<ProductFacts> displayedFacts = eligibleFacts(snapshot);

        // If user explicitly named a SKU not in displayed options, look it up directly.
        if (plan.selectedSku() != null
                && displayedFacts.stream().noneMatch(f -> f.sku().equalsIgnoreCase(plan.selectedSku()))) {
            ProductCatalogService.AdviceSnapshot directSnapshot = catalog.snapshotBySkus(List.of(plan.selectedSku()));
            Resolution directUnavailable = checkAvailability(directSnapshot, originalState);
            if (directUnavailable != null) {
                return directUnavailable;
            }
            List<ProductFacts> directFacts = eligibleFacts(directSnapshot);
            if (directFacts.size() == 1) {
                return buildOrderSelectionResolution(directFacts.getFirst(), directFacts, originalState, plan);
            }
            return displayedFacts.isEmpty()
                    ? Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState))
                    : refreshedConsultation(displayedFacts, originalState, plan);
        }

        if (displayedFacts.isEmpty()) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.NO_MATCHES, originalState));
        }

        if (hasQuoteSignatureMismatch(originalState, displayedFacts)) {
            return refreshedConsultation(displayedFacts, originalState, plan);
        }
        if (plan.preference() != null && displayedFacts.size() != boundedDisplayed.size()) {
            return refreshedConsultation(displayedFacts, originalState, plan);
        }

        String indexSku = null;
        if (plan.optionIndex() != null) {
            int idx = plan.optionIndex() - 1;
            if (idx < 0 || idx >= boundedDisplayed.size()) {
                return refreshedConsultation(displayedFacts, originalState, plan);
            }
            indexSku = boundedDisplayed.get(idx);
        }

        Optional<ProductFacts> winner = resolveWinnerFromFacts(
                displayedFacts, plan.preference(), plan.selectedSku(), indexSku);
        if (winner.isPresent()) {
            return buildOrderSelectionResolution(winner.get(), displayedFacts, originalState, plan);
        }
        return refreshedConsultation(displayedFacts, originalState, plan);
    }

    private Resolution refreshedConsultation(List<ProductFacts> refreshedFacts,
                                             ProductConversationState originalState,
                                             ToolPlan plan) {
        ProductConversationState nextState = buildContinuationState(
                originalState, null, refreshedFacts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, refreshedFacts, Set.of(ProductAdvisor.Detail.SELECTION),
                requestInfo(nextState), nextState);
        return new Resolution(Outcome.CATALOG_CONSULTATION, grounding, false,
                "SELECT_REFRESH:" + refreshedFacts.size());
    }

    private Resolution buildOrderSelectionResolution(ProductFacts winner, List<ProductFacts> displayedFacts,
                                                     ProductConversationState originalState, ToolPlan plan) {
        List<ProductFacts> stateFacts = displayedFacts.stream().anyMatch(f -> f.sku().equals(winner.sku()))
                ? displayedFacts
                : List.of(winner);
        ProductConversationState nextState = buildContinuationState(
                originalState, winner.sku(), stateFacts, plan.countries(), plan.minDays(),
                plan.region(), plan.bundleQuery(), plan.requirements(), plan.maxBudget());
        ProductAdvisor.Grounding grounding = factsGrounding(
                ProductAdvisor.Status.MATCHES, List.of(winner),
                Set.of(ProductAdvisor.Detail.ORDER_SELECTION), requestInfo(nextState), nextState);
        return new Resolution(Outcome.ORDER_SELECTION, grounding, false,
                "ORDER_SELECTION:" + winner.sku());
    }

    private static boolean hasQuoteSignatureMismatch(ProductConversationState state, List<ProductFacts> facts) {
        if (state == null || state.displayedQuoteSignatures().isEmpty()) {
            return false;
        }
        for (ProductFacts fact : facts) {
            String previousSig = state.displayedQuoteSignatures().get(fact.sku());
            if (previousSig != null && !previousSig.equals(ProductSelection.quoteSignature(fact))) {
                return true;
            }
        }
        return false;
    }

    private static Optional<ProductFacts> resolveWinnerFromFacts(List<ProductFacts> facts,
                                                                 SelectionPreference preference,
                                                                 String selectedSku,
                                                                 String indexSku) {
        if (facts.isEmpty()) {
            return Optional.empty();
        }
        if (selectedSku != null) {
            List<ProductFacts> matching = facts.stream()
                    .filter(f -> f.sku().equalsIgnoreCase(selectedSku))
                    .toList();
            return matching.size() == 1 ? Optional.of(matching.getFirst()) : Optional.empty();
        }
        if (indexSku != null) {
            List<ProductFacts> matching = facts.stream()
                    .filter(f -> f.sku().equalsIgnoreCase(indexSku))
                    .toList();
            return matching.size() == 1 ? Optional.of(matching.getFirst()) : Optional.empty();
        }
        if (preference != null) {
            return resolveUniquePreferenceWinner(facts, preference);
        }
        return facts.size() == 1 ? Optional.of(facts.getFirst()) : Optional.empty();
    }

    private static Optional<ProductFacts> resolveUniquePreferenceWinner(List<ProductFacts> facts,
                                                                        SelectionPreference preference) {
        if (preference == SelectionPreference.CHEAPEST || preference == SelectionPreference.HIGHEST_PRICE) {
            List<ProductFacts> priced = facts.stream()
                    .filter(f -> f.sellingPrice() != null && f.currencyCode() != null)
                    .toList();
            if (priced.isEmpty() || distinctCurrencies(priced).size() != 1) {
                return Optional.empty();
            }
            BigDecimal extreme = preference == SelectionPreference.CHEAPEST
                    ? priced.stream().map(ProductFacts::sellingPrice).min(BigDecimal::compareTo).orElseThrow()
                    : priced.stream().map(ProductFacts::sellingPrice).max(BigDecimal::compareTo).orElseThrow();
            List<ProductFacts> winners = priced.stream()
                    .filter(f -> f.sellingPrice().compareTo(extreme) == 0)
                    .toList();
            return winners.size() == 1 ? Optional.of(winners.getFirst()) : Optional.empty();
        }
        if (preference == SelectionPreference.HIGHEST_DATA) {
            List<ProductFacts> unlimited = facts.stream()
                    .filter(f -> f.data() != null && f.data().unlimited())
                    .toList();
            if (!unlimited.isEmpty()) {
                return unlimited.size() == 1 ? Optional.of(unlimited.getFirst()) : Optional.empty();
            }
            List<ProductFacts> measured = facts.stream()
                    .filter(f -> normalizedMb(f.data()) != null)
                    .toList();
            if (measured.isEmpty()) {
                return Optional.empty();
            }
            BigDecimal maxMb = measured.stream()
                    .map(f -> normalizedMb(f.data()))
                    .max(BigDecimal::compareTo)
                    .orElseThrow();
            List<ProductFacts> winners = measured.stream()
                    .filter(f -> normalizedMb(f.data()).compareTo(maxMb) == 0)
                    .toList();
            return winners.size() == 1 ? Optional.of(winners.getFirst()) : Optional.empty();
        }
        return Optional.empty();
    }

    private static Set<String> distinctCurrencies(List<ProductFacts> facts) {
        Set<String> currencies = new LinkedHashSet<>();
        for (ProductFacts fact : facts) {
            if (fact.currencyCode() != null) {
                currencies.add(fact.currencyCode());
            }
        }
        return currencies;
    }

    private static BigDecimal normalizedMb(ProductFacts.DataAllowance data) {
        if (data == null || data.unlimited() || data.amount() == null || data.unit() == null) {
            return null;
        }
        return switch (data.unit().toUpperCase(Locale.ROOT)) {
            case "MB" -> data.amount();
            case "GB" -> data.amount().multiply(MB_PER_GB);
            case "TB" -> data.amount().multiply(BigDecimal.valueOf(1024L * 1024L));
            default -> null;
        };
    }

    private Resolution checkAvailability(ProductCatalogService.AdviceSnapshot snapshot,
                                         ProductConversationState originalState) {
        if (snapshot == null || snapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.UNAVAILABLE, originalState));
        }
        if (snapshot.availability() == ProductCatalogService.Availability.STALE) {
            return Resolution.deterministic(statusGrounding(ProductAdvisor.Status.STALE, originalState));
        }
        return null;
    }

    private static List<ProductFacts> eligibleFacts(ProductCatalogService.AdviceSnapshot snapshot) {
        return snapshot.facts().stream()
                .filter(ProductQuality::eligible)
                .limit(MAX_LIMIT)
                .toList();
    }

    private ProductAdvisor.Grounding statusGrounding(ProductAdvisor.Status status, ProductConversationState state) {
        String context = status == ProductAdvisor.Status.NONE ? "" : "PRODUCT CATALOGUE: " + status + ".\n";
        return new ProductAdvisor.Grounding(context, List.of(), status, List.of(), Set.of(), requestInfo(state), state);
    }

    private ProductAdvisor.Grounding factsGrounding(ProductAdvisor.Status status,
                                                    List<ProductFacts> facts,
                                                    Set<ProductAdvisor.Detail> details,
                                                    ProductAdvisor.RequestInfo request,
                                                    ProductConversationState continuation) {
        List<ProductFacts> bounded = facts.stream().filter(ProductQuality::eligible).limit(MAX_LIMIT).toList();
        StringBuilder context = new StringBuilder("PRODUCT CATALOGUE: ").append(status).append(".\n");
        List<RagSourceResponse> sources = new ArrayList<>(bounded.size());
        for (ProductFacts fact : bounded) {
            String excerpt = mapper.valueToTree(fact).toString();
            context.append(excerpt).append('\n');
            sources.add(new RagSourceResponse("product:" + fact.sku(), fact.name(), fact.sku(), null,
                    excerpt, "PRODUCT_CATALOG", "SYNCED"));
        }
        return new ProductAdvisor.Grounding(context.toString(), sources, status, bounded, details, request, continuation);
    }

    private static ProductAdvisor.RequestInfo requestInfo(ProductConversationState state) {
        if (state == null) {
            return ProductAdvisor.RequestInfo.empty();
        }
        Integer days = state.durations() == null || state.durations().isEmpty() ? null : state.durations().getFirst();
        return new ProductAdvisor.RequestInfo(state.countries(), days, null);
    }

    private static ProductConversationState buildContinuationState(ProductConversationState original,
                                                                   String selectedSku,
                                                                   List<ProductFacts> displayedFacts,
                                                                   Set<String> planCountries,
                                                                   Integer planMinDays,
                                                                   String planRegion,
                                                                   String planBundleQuery,
                                                                   ProductSalesRequirements planRequirements,
                                                                   ProductCatalogService.Budget planMaxBudget) {
        Set<String> countries = sanitizeCountries(planCountries, original);
        List<Integer> durations = sanitizeDurations(planMinDays, original);
        List<String> displayedSkus = displayedFacts.stream()
                .map(ProductFacts::sku)
                .filter(Objects::nonNull)
                .map(s -> s.length() > MAX_SKU_LEN ? s.substring(0, MAX_SKU_LEN) : s)
                .distinct()
                .limit(MAX_LIMIT)
                .toList();
        Map<String, String> signatures = new LinkedHashMap<>();
        for (ProductFacts fact : displayedFacts) {
            String sig = ProductSelection.quoteSignature(fact);
            if (sig != null && fact.sku() != null) {
                signatures.put(fact.sku(), sig);
            }
        }
        boolean hasPlanCountries = planCountries != null && !planCountries.isEmpty();
        String region = hasPlanCountries ? null : (planRegion != null ? truncate(planRegion, MAX_BUNDLE_QUERY_LEN)
                : (original == null ? null : original.region()));
        String bundleQuery = hasPlanCountries ? null : (planBundleQuery != null ? truncate(planBundleQuery, MAX_BUNDLE_QUERY_LEN)
                : (original == null ? null : original.bundleQuery()));
        ProductSalesRequirements requirements = planRequirements != null ? planRequirements
                : (original == null ? null : original.requirements());
        ProductSalesFlow flow = original == null || original.flow() == null
                ? ProductSalesFlow.advice()
                : original.flow();
        String safeSelectedSku = selectedSku == null ? null : truncate(selectedSku, MAX_SKU_LEN);

        // Persist validated ToolPlan budget (or preserve originalState budget) so follow-up turns retain it.
        String budgetAmount = original == null ? null : original.budgetAmount();
        String budgetCurrency = original == null ? null : original.budgetCurrency();
        boolean budgetPending = original != null && original.budgetPending();
        if (planMaxBudget != null && planMaxBudget.amount() != null && planMaxBudget.currencyCode() != null) {
            String formatted = planMaxBudget.amount().stripTrailingZeros().toPlainString();
            if (formatted.matches("\\d+(?:\\.\\d+)?") && formatted.length() <= 40
                    && VALID_CURRENCIES.contains(planMaxBudget.currencyCode())) {
                budgetAmount = formatted;
                budgetCurrency = planMaxBudget.currencyCode();
                budgetPending = false;
            }
        }

        return new ProductConversationState(
                1,
                countries,
                durations,
                original != null && original.calendarMonth(),
                original != null && original.requiresDuration(),
                original != null && original.durationAmbiguous(),
                original != null && original.invalidDates(),
                original == null ? null : original.departureDate(),
                original == null ? null : original.returnDate(),
                budgetAmount,
                budgetCurrency,
                budgetPending,
                original == null ? null : original.data(),
                original != null && original.dataPending(),
                safeSelectedSku,
                false,
                displayedSkus,
                requirements,
                flow,
                region,
                bundleQuery,
                signatures
        );
    }

    private static Set<String> sanitizeCountries(Set<String> planCountries, ProductConversationState original) {
        if (planCountries != null && !planCountries.isEmpty()) {
            Set<String> valid = new LinkedHashSet<>();
            for (String code : planCountries) {
                if (code != null && code.matches("[A-Z]{2}") && valid.size() < 249) {
                    valid.add(code);
                }
            }
            return valid;
        }
        return original == null ? Set.of() : original.countries();
    }

    private static List<Integer> sanitizeDurations(Integer planMinDays, ProductConversationState original) {
        if (planMinDays != null && planMinDays >= MIN_DAYS && planMinDays <= MAX_DAYS) {
            return List.of(planMinDays);
        }
        return original == null ? List.of() : original.durations();
    }

    private static String truncate(String value, int maxLen) {
        if (value == null) return null;
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private List<LlmChatMessage> buildMessages(String question, List<LlmChatMessage> history,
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

    private void appendStateHints(StringBuilder builder, ProductConversationState state) {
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
        if (!hasCountries && !hasDurations && !hasRegion && !hasBundle && !hasSelectedSku && !hasDisplayedSkus && !hasBudget && !hasQuantity) {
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

    private void appendRecentHistory(StringBuilder builder, List<LlmChatMessage> history) {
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

    private ToolPlan parseAndValidate(String rawResponse, String question, ProductConversationState originalState) throws JsonProcessingException {
        String cleaned = stripCodeFences(rawResponse);
        if (cleaned.isEmpty()) {
            return null;
        }
        JsonNode root = strictJsonReader.readTree(cleaned);
        if (root == null || !root.isObject()) {
            return null;
        }
        Double confidence = parseConfidence(root.path("confidence"));
        if (confidence == null || confidence < MIN_CONFIDENCE) {
            return null;
        }
        Action action = parseAction(root.path("action"));
        if (action == null) {
            return null;
        }
        boolean needsKbContext = root.path("needs_kb_context").asBoolean(false);
        Set<String> countries = parseCountries(root.path("countries"));
        String region = countries.isEmpty() ? parseRegion(root.path("region")) : null;
        String bundleQuery = countries.isEmpty() ? parseText(root.path("bundle_query"), MAX_BUNDLE_QUERY_LEN) : null;
        Integer minDays = parseDays(root.path("min_days"));
        ProductCatalogService.Budget maxBudget = parseBudget(root.path("max_budget_amount"), root.path("max_budget_currency"));
        ProductDataRequirement data = parseData(root.path("data_gb"), root.path("data_period"));
        ProductSalesRequirements requirements = parseRequirements(
                root.path("networks"), root.path("top_up_required"), root.path("quantity"), question, originalState);
        ProductCatalogService.SortOrder sortOrder = parseSortOrder(root.path("sort_order"));
        int limit = parseLimit(root.path("limit"));
        String selectedSku = parseText(root.path("selected_sku"), MAX_SKU_LEN);
        Integer optionIndex = parseOptionIndex(root.path("option_index"));
        SelectionPreference preference = parsePreference(root.path("preference"));

        return new ToolPlan(action, needsKbContext, countries, region, bundleQuery, minDays,
                maxBudget, data, requirements, sortOrder, limit, selectedSku, optionIndex, preference);
    }

    private static String stripCodeFences(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.strip();
        if (trimmed.startsWith("```json\n") || trimmed.startsWith("```json\r\n")
                || trimmed.startsWith("```\n") || trimmed.startsWith("```\r\n")) {
            trimmed = trimmed.substring(trimmed.indexOf('\n') + 1).strip();
            if (trimmed.endsWith("```")) {
                trimmed = trimmed.substring(0, trimmed.length() - 3).strip();
            }
        }
        return trimmed;
    }

    private static Double parseConfidence(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        double value = node.asDouble();
        return Double.isFinite(value) ? Math.min(1.0, value) : null;
    }

    private static Action parseAction(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (Action candidate : Action.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return null;
    }

    private static Set<String> parseCountries(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode element : node) {
            if (element != null && element.isTextual()) {
                String code = element.asText().trim().toUpperCase(Locale.ROOT);
                if (ISO_COUNTRIES.contains(code)) {
                    result.add(code);
                }
            }
        }
        return result;
    }

    private static String parseRegion(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        return CANONICAL_REGIONS.get(node.asText().trim().toLowerCase(Locale.ROOT));
    }

    private static String parseText(JsonNode node, int maxLen) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        return trimmed.isEmpty() ? null : truncate(trimmed, maxLen);
    }

    private static Integer parseDays(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        BigDecimal value = node.decimalValue();
        if (value.stripTrailingZeros().scale() > 0) {
            return null;
        }
        try {
            long days = value.longValueExact();
            return (days >= MIN_DAYS && days <= MAX_DAYS) ? (int) days : null;
        } catch (ArithmeticException ex) {
            return null;
        }
    }

    private static ProductCatalogService.Budget parseBudget(JsonNode amountNode, JsonNode currencyNode) {
        if (amountNode == null || !amountNode.isNumber() || currencyNode == null || !currencyNode.isTextual()) {
            return null;
        }
        BigDecimal amount = amountNode.decimalValue();
        if (amount.signum() <= 0 || amount.precision() > 30) {
            return null;
        }
        String currency = currencyNode.asText().trim().toUpperCase(Locale.ROOT);
        return VALID_CURRENCIES.contains(currency) ? new ProductCatalogService.Budget(amount, currency) : null;
    }

    private static ProductDataRequirement parseData(JsonNode gbNode, JsonNode periodNode) {
        String periodText = (periodNode != null && periodNode.isTextual())
                ? periodNode.asText().trim().toUpperCase(Locale.ROOT)
                : null;
        if ("UNLIMITED".equals(periodText)) {
            return new ProductDataRequirement(null, ProductFacts.DataAllowance.Period.TOTAL,
                    true, ProductDataRequirement.Relation.MINIMUM);
        }
        ProductFacts.DataAllowance.Period period;
        if (periodText == null || periodText.isEmpty() || "TOTAL".equals(periodText)) {
            period = ProductFacts.DataAllowance.Period.TOTAL;
        } else if ("DAILY".equals(periodText)) {
            period = ProductFacts.DataAllowance.Period.DAILY;
        } else {
            return null;
        }
        if (gbNode == null || !gbNode.isNumber()) {
            return null;
        }
        BigDecimal gb = gbNode.decimalValue();
        if (gb.signum() <= 0) {
            return null;
        }
        BigDecimal mb = gb.multiply(MB_PER_GB);
        if (mb.signum() <= 0 || mb.precision() > 30 || mb.compareTo(MAX_DATA_MB) > 0) {
            return null;
        }
        return new ProductDataRequirement(mb, period, false, ProductDataRequirement.Relation.MINIMUM);
    }

    private static ProductSalesRequirements parseRequirements(JsonNode networksNode,
                                                            JsonNode topUpNode,
                                                            JsonNode quantityNode,
                                                            String question,
                                                            ProductConversationState originalState) {
        ProductSalesRequirements base = originalState != null && originalState.requirements() != null
                ? originalState.requirements()
                : ProductSalesRequirements.empty();
        Set<String> networks = new LinkedHashSet<>(base.networks());
        if (networksNode != null && networksNode.isArray()) {
            for (JsonNode element : networksNode) {
                if (element != null && element.isTextual()) {
                    String net = element.asText().trim().toUpperCase(Locale.ROOT);
                    if (VALID_NETWORKS.contains(net)) {
                        networks.add(net);
                    }
                }
            }
        }
        Boolean topUp = (topUpNode != null && topUpNode.isBoolean())
                ? Boolean.valueOf(topUpNode.asBoolean())
                : base.topUpRequired();
        Integer deterministicQty = question == null || question.isBlank()
                ? null
                : ProductSalesRequirements.update(ProductSalesRequirements.empty(), question, false).quantity();
        Integer llmQty = parseQuantity(quantityNode);
        Integer quantity = deterministicQty != null
                ? deterministicQty
                : (llmQty != null ? llmQty : base.quantity());
        if (networks.isEmpty() && topUp == null && quantity == null && originalState == null) {
            return ProductSalesRequirements.empty();
        }
        return new ProductSalesRequirements(topUp, networks, quantity, base.groupBudget(),
                base.pending(), base.legs());
    }

    private static Integer parseQuantity(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return null;
        }
        int val = node.intValue();
        return (val >= 1 && val <= 100) ? val : null;
    }

    private static ProductCatalogService.SortOrder parseSortOrder(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return ProductCatalogService.SortOrder.PRICE_ASC;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (ProductCatalogService.SortOrder candidate : ProductCatalogService.SortOrder.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return ProductCatalogService.SortOrder.PRICE_ASC;
    }

    private static int parseLimit(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return MAX_LIMIT;
        }
        return Math.max(1, Math.min(MAX_LIMIT, node.intValue()));
    }

    private static Integer parseOptionIndex(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            return null;
        }
        int val = node.intValue();
        return (val >= 1 && val <= MAX_LIMIT) ? val : null;
    }

    private static SelectionPreference parsePreference(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String raw = node.asText().trim().toUpperCase(Locale.ROOT);
        for (SelectionPreference candidate : SelectionPreference.values()) {
            if (candidate.name().equals(raw)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isLanguageOnlySwitch(String trimmed) {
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

    private static boolean isTrivialGreeting(String trimmed) {
        String normalized = ProductCatalogService.normalize(trimmed);
        return TRIVIAL_GREETING.matcher(normalized).matches()
                || RussianSalesInput.greeting(normalized)
                || ThaiSalesInput.greeting(normalized)
                || HindiSalesInput.greeting(trimmed)
                || LaoSalesInput.greeting(trimmed)
                || KhmerSalesInput.greeting(trimmed)
                || ArabicSalesInput.greeting(trimmed);
    }
}
