package com.blueai.product.pipeline.tier2;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductMatchEvaluator;
import com.blueai.product.pipeline.tier1.ProductQueryParser;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.pipeline.tier1.ProductSelection;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.rag.chat.service.LlmChatMessage;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Coordinates optional Zone A / Zone B {@link ProductHybridExtractor} fallback gating
 * and merges validated LLM-extracted slots onto deterministic trip state.
 */
public final class ProductHybridCoordinator {

    private static final Set<ProductAdvisor.Detail> ZONE_B_EXCLUDED_DETAILS = EnumSet.of(
            ProductAdvisor.Detail.TRANSACTION,
            ProductAdvisor.Detail.CAPABILITIES,
            ProductAdvisor.Detail.DATE_RANGE,
            ProductAdvisor.Detail.ITINERARY,
            ProductAdvisor.Detail.ALTERNATIVES,
            ProductAdvisor.Detail.BROWSE,
            ProductAdvisor.Detail.SELECTION,
            ProductAdvisor.Detail.COMPARISON,
            ProductAdvisor.Detail.TOPUP_UNCONFIRMED,
            ProductAdvisor.Detail.CONFIRM_COUNTRY,
            ProductAdvisor.Detail.MULTIPLE_DURATIONS,
            ProductAdvisor.Detail.INVALID_DATES,
            ProductAdvisor.Detail.ORDER_SELECTION
    );

    private static final Pattern TRIVIAL_GREETING = Pattern.compile(
            "^[¡¿ ]*(?:hi|hello|hey|xin chao|chao(?: ban| shop| ad)?|good (?:morning|afternoon|evening)|how are you|hello how are you|what'?s up|bonjour|bonsoir|salut|hola|buenos\\s+dias|buenas\\s+tardes|buenas\\s+noches|que\\s+tal|buenas|ola|oi|bom\\s+dia|boa\\s+tarde|boa\\s+noite|tudo\\s+bem|hallo|guten\\s+(?:morgen|tag|abend)|servus|gruss\\s+gott|gruess\\s+gott|gruezi|wie\\s+geht\\s+es(?:\\s+ihnen)?|ciao|buongiorno|buonasera|salve|come\\s+va|come\\s+sta|你好|您好|早上好|晚上好|早安|午安|晚安|哈囉|안녕(?:하세요|하십니까)?|반갑습니다|こんにちは|こんばんは|おはようございます)[!.,? ]*$");

    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "esim|e-sim|\\b(?:sim|data|wifi|internet|roaming|4g|5g|gb|mb|unlimited|hotspot|plan|plans|package|packages|goi|cuoc|mang|dung luong"
                    + "|voyage|voyager|forfaits?|jours?|semaines?|donnees|partir|pars|acheter|recommandez|voyageur|viaje|viajar|viajo|vacaciones|vuelo|volar|paquetes?|planes|tarifas?|dias?|semanas?|mes(?:es)?|datos|gigas?|megas?|ilimitad[oa]s?|presupuesto|barat[oa]|precio|comprar|necesito|quiero|busco|recomiend(?:a|e|ame)|viagem|viajar|viajo|ferias|voo|voar|pacotes?|planos?|dados|orcamento|preco|preciso|quero|procuro|recomend(?:a|e)|reise|reisen|reiseziel|urlaub|ferien|flug|fliegen|ausland|kaufen|bestellen|brauche|benotige|benoetige|mochte|moechte|suche|empfehlen|empfehlung|preis|kosten|budget|gunstig|guenstig|gunstiger|guenstiger|gunstigste|guenstigste|billig|tarif|tarife|paket|pakete|datenvolumen|daten|unbegrenzt|woche|wochen|monat|monate|tage|tagen|viaggio|viaggi|viaggiare|vacanza|vacanze|volo|volare|estero|acquistare|ordinare|ho\\s+bisogno|mi\\s+serv(?:e|ono)|vorrei|voglio|cerco|consigli(?:a|ami|ate|are)|prezzo|prezzi|costa|costano|economic[oaie]|conveniente|tariffa|tariffe|piano|piani|pacchetto|pacchetti|dati|giga|mega|illimitat[oaie]|settimana|settimane|mese|mesi|giorno|giorni|travel|trip|tour|flight|fly|flying|visit|visiting|going|vacation|holiday|abroad|overseas|buy|purchase|need|want|looking|recommend|suggest|advise|price|cost|budget|cheap|cheaper|cheapest|week|weeks|fortnight|month|days?|di|den|sang|du lich|cong tac|bay|mua|can|muon|tim|tu van|gia|bao nhieu|re|tuan|thang|ngay"
                    + "|tokyo|tokio|toquio|osaka|kyoto|sapporo|fukuoka|nagoya|okinawa|narita|haneda|seoul|seul|busan|incheon|jeju|sydney|sidney|melbourne|brisbane|perth|bangkok|phuket|chiang mai|pattaya|taipei|kaohsiung|taichung|shanghai|beijing|pekin|pequim|peking|guangzhou|shenzhen|chengdu|london|londres|manchester|paris|parigi|lyon|nice|rome|rom|roma|milan|mailand|milano|venice|venedig|venezia|firenze|napoli|torino|bologna|palermo|genova|verona|berlin|berlino|munich|munchen|muenchen|monaco|frankfurt|francoforte|hamburg|koln|koeln|stuttgart|dusseldorf|duesseldorf|leipzig|dresden|hannover|nurnberg|nuernberg|madrid|barcelona|barcellona|amsterdam|zurich|zuerich|zurigo|basel|basilea|bern|berna|lugano|geneva|genf|ginevra|vienna|wien|salzburg|innsbruck|graz|prague|prag|praga|new york|nueva york|nova iorque|nuova york|nyc|los angeles|san francisco|las vegas|chicago|miami|seattle|honolulu|hawaii|bali|jakarta|kuala lumpur|penang|manila|cebu|dubai|abu dhabi|doha|istanbul|estambul|singapur|singapura|cingapura|singapore|toronto|vancouver|montreal|auckland|queenstown|lisboa|lissabon|porto|sao paulo|rio de janeiro|siem reap|phnom penh|vientiane|luang prabang|hanoi|ha noi|ho chi minh|saigon|da nang|nha trang|phu quoc)\\b"
                    + "|套餐|方案|網卡|上網卡|流量|上网|上網|漫游|漫遊|旅游|旅遊|旅行|出差|出国|出國|买|買|购买|購買|推荐|推薦|价格|價格|预算|預算|星期|周|週|月|天|吃到飽|無限流量"
                    + "|요금제|유심|이심|데이터|로밍|와이파이|여행|출장|해외|추천|구매|가격|예산|주|달|일"
                    + "|プラン|データ|ローミング|ギガ|旅行|出張|海外|買|購入|おすすめ|料金|価格|予算|週間|か月|ヶ月|日"
                    + "|東京|大阪|京都|札幌|福岡|沖縄|ソウル|釜山|済州|제주|부산|서울|시드니|멜버른|シドニー|メルボルン|バンコク|台北|高雄|上海|北京|广州|深圳|伦敦|ロンドン|런던|巴黎|パリ|파리|纽约|ニューヨーク|뉴욕|洛杉矶|旧金山|夏威夷|ハワイ|하와이|バリ|발리|巴厘岛|迪拜|ドバイ|두바이");

    private final ProductCatalogService catalog;
    private final ProductMatchEvaluator matchEvaluator;

    public ProductHybridCoordinator(ProductCatalogService catalog, ProductMatchEvaluator matchEvaluator) {
        this.catalog = catalog;
        this.matchEvaluator = matchEvaluator;
    }

    public record HybridResult(ProductAdvisor.Grounding grounding, ProductQueryParser.Query effectiveQuery) { }

    public ProductAdvisor.Grounding applyIfNeeded(ProductHybridExtractor hybridExtractor,
                                           String question,
                                           List<LlmChatMessage> history,
                                           ProductQueryParser.Query query,
                                           ProductAdvisor.Grounding deterministicAnswer,
                                           boolean publicAccess,
                                           ProductConversationState state) {
        return applyIfNeeded(hybridExtractor, question, history, query, deterministicAnswer, publicAccess, state, false);
    }

    public ProductAdvisor.Grounding applyIfNeeded(ProductHybridExtractor hybridExtractor,
                                           String question,
                                           List<LlmChatMessage> history,
                                           ProductQueryParser.Query query,
                                           ProductAdvisor.Grounding deterministicAnswer,
                                           boolean publicAccess,
                                           ProductConversationState state,
                                           boolean skipZoneA) {
        return resolveWithEffectiveQuery(
                hybridExtractor, question, history, query, deterministicAnswer, publicAccess, state, skipZoneA
        ).grounding();
    }

    public HybridResult resolveWithEffectiveQuery(ProductHybridExtractor hybridExtractor,
                                             String question,
                                             List<LlmChatMessage> history,
                                             ProductQueryParser.Query query,
                                             ProductAdvisor.Grounding deterministicAnswer,
                                             boolean publicAccess,
                                             ProductConversationState state,
                                             boolean skipZoneA) {
        if (!shouldInvokeHybridFallback(hybridExtractor, question, query, deterministicAnswer, publicAccess, state, skipZoneA)) {
            return new HybridResult(deterministicAnswer, query);
        }
        ProductConversationState extractorState = deterministicAnswer.continuation() != null
                ? deterministicAnswer.continuation()
                : state;
        Optional<ProductHybridExtractor.ExtractedQuery> extracted = hybridExtractor.extract(question, history, extractorState);
        if (extracted.isEmpty()) {
            return new HybridResult(deterministicAnswer, query);
        }
        return applyHybridExtraction(publicAccess, state, query, deterministicAnswer, extracted.get());
    }

    public boolean shouldInvokeHybridFallback(ProductHybridExtractor hybridExtractor,
                                         String question,
                                         ProductQueryParser.Query query,
                                         ProductAdvisor.Grounding answer,
                                         boolean publicAccess,
                                         ProductConversationState state) {
        return shouldInvokeHybridFallback(hybridExtractor, question, query, answer, publicAccess, state, false);
    }

    public boolean shouldInvokeHybridFallback(ProductHybridExtractor hybridExtractor,
                                         String question,
                                         ProductQueryParser.Query query,
                                         ProductAdvisor.Grounding answer,
                                         boolean publicAccess,
                                         ProductConversationState state,
                                         boolean skipZoneA) {
        if (hybridExtractor == null || !hybridExtractor.isEnabled()) return false;
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled())) return false;
        String trimmed = question.trim();
        if (trimmed.isEmpty() || com.blueai.rag.chat.service.ReplyLanguagePolicy.isFrenchLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isRussianLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isThaiLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isGermanLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isItalianLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isHindiLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isLaoLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isKhmerLanguageOnlyRequest(trimmed)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isArabicLanguageOnlyRequest(trimmed)) return false;
        String normalized = ProductCatalogService.normalize(trimmed);
        if (answer.status() == ProductAdvisor.Status.NONE) {
            if (skipZoneA) return false;
            if (ProductQueryParser.isSupportQuery(normalized)) return false;
            if (TRIVIAL_GREETING.matcher(normalized).matches() || RussianSalesInput.greeting(normalized) || ThaiSalesInput.greeting(normalized)
                    || HindiSalesInput.greeting(trimmed) || LaoSalesInput.greeting(trimmed)
                    || KhmerSalesInput.greeting(trimmed) || ArabicSalesInput.greeting(trimmed)) return false;
            if (ProductSalesFlow.acknowledgement(normalized)
                    && !HYBRID_SIGNAL.matcher(normalized).find()
                    && !ProductSelection.isDeicticThisPlan(trimmed)
                    && !ProductSelection.isOrderSelection(trimmed)
                    && ProductSelection.preference(trimmed) == ProductSelection.Preference.NONE) {
                return false;
            }
            return state != null || answer.continuation() != null || HYBRID_SIGNAL.matcher(normalized).find()
                    || RussianSalesInput.hybridSignal(normalized) || ThaiSalesInput.hybridSignal(normalized)
                    || HindiSalesInput.hybridSignal(trimmed) || LaoSalesInput.hybridSignal(trimmed)
                    || KhmerSalesInput.hybridSignal(trimmed) || ArabicSalesInput.hybridSignal(trimmed);
        }
        if (answer.status() == ProductAdvisor.Status.NEEDS_DETAILS) {
            if (answer.details().contains(ProductAdvisor.Detail.SELECTION)
                    && state != null && !state.displayedSkus().isEmpty()) {
                return answer.details().stream()
                        .noneMatch(detail -> detail != ProductAdvisor.Detail.SELECTION
                                && ZONE_B_EXCLUDED_DETAILS.contains(detail));
            }
            // PR #32: never fall back to hybrid extraction when a deterministic bundle or region query is already present.
            if (query != null && (query.bundleQuery() != null || query.region() != null)) return false;
            boolean missingCountryOrDays = answer.details().contains(ProductAdvisor.Detail.COUNTRY)
                    || answer.details().contains(ProductAdvisor.Detail.DAYS);
            if (!missingCountryOrDays || trimmed.length() <= 15) return false;
            return answer.details().stream().noneMatch(ZONE_B_EXCLUDED_DETAILS::contains);
        }
        return false;
    }

    private HybridResult applyHybridExtraction(boolean publicAccess,
                                             ProductConversationState state,
                                             ProductQueryParser.Query deterministicQuery,
                                             ProductAdvisor.Grounding deterministicAnswer,
                                             ProductHybridExtractor.ExtractedQuery extracted) {
        if (extracted.intent() == ProductHybridExtractor.Intent.SUPPORT) {
            return new HybridResult(
                    matchEvaluator.result(ProductAdvisor.Status.NONE, List.of(), Set.of()).continuing(state),
                    null);
        }
        if (extracted.intent() == ProductHybridExtractor.Intent.OTHER) {
            ProductAdvisor.Grounding g = deterministicAnswer.status() == ProductAdvisor.Status.NONE
                    ? deterministicAnswer
                    : matchEvaluator.result(ProductAdvisor.Status.NONE, List.of(), Set.of()).continuing(state);
            return new HybridResult(g, null);
        }
        ProductQueryParser.TripContext trip = deterministicQuery.intent()
                ? ProductQueryParser.TripContext.load(deterministicQuery.continuation())
                : ProductQueryParser.TripContext.load(state);
        trip.active = true;
        trip.selectionInvalid = false;

        boolean orderIntent = extracted.intent() == ProductHybridExtractor.Intent.ORDER_SELECTION;
        boolean destinationChanged = applyExtractedDestination(trip, extracted);
        applyExtractedConstraints(trip, extracted, orderIntent);

        ProductSalesFlow.Mode mode = switch (extracted.intent()) {
            case BROWSE -> ProductSalesFlow.Mode.BROWSE;
            case AVAILABILITY -> ProductSalesFlow.Mode.AVAILABILITY;
            default -> ProductSalesFlow.Mode.ADVICE;
        };
        trip.flow = trip.flow.mode(mode);
        if (trip.sku == null) {
            trip.requiresDuration = mode == ProductSalesFlow.Mode.ADVICE;
        }

        List<String> displayedSkus = destinationChanged
                ? List.of()
                : (deterministicQuery.continuation() != null
                        ? deterministicQuery.continuation().displayedSkus()
                        : (state != null ? state.displayedSkus() : List.of()));
        ProductSelection.Preference selectionPreference = toSelectionPreference(extracted.selectionPreference());
        if (orderIntent) {
            if (selectionPreference != ProductSelection.Preference.NONE) {
                trip.sku = null;
                trip.selectionInvalid = false;
            } else if (extracted.selectedSku() != null) {
                trip.sku = displayedSkus.stream()
                        .filter(sku -> sku.equalsIgnoreCase(extracted.selectedSku()))
                        .findFirst()
                        .orElse(extracted.selectedSku());
                trip.selectionInvalid = false;
            } else if (extracted.optionIndex() != null) {
                int index = extracted.optionIndex();
                if (index >= 1 && index <= displayedSkus.size()) {
                    trip.sku = displayedSkus.get(index - 1);
                    trip.selectionInvalid = false;
                } else {
                    trip.sku = null;
                    trip.selectionInvalid = true;
                }
            } else if (trip.sku != null) {
                trip.selectionInvalid = false;
            } else if (displayedSkus.size() == 1) {
                trip.sku = displayedSkus.getFirst();
                trip.selectionInvalid = false;
            } else {
                trip.selectionInvalid = true;
            }
        }

        Integer days = trip.durations.size() == 1 ? trip.durations.getFirst()
                : (trip.dates != null ? trip.dates.minimumDays() : null);
        if (days != null && (days < 1 || days > 3650)) days = null;

        Set<ProductAdvisor.Detail> details = buildMergedDetails(deterministicQuery, trip, mode, days);
        if (trip.selectionInvalid) {
            details.add(ProductAdvisor.Detail.SELECTION);
        }
        boolean hasMissingDetailSlots = details.stream().anyMatch(d -> d != ProductAdvisor.Detail.SUPPORT_FOLLOWUP);
        boolean orderSelection = orderIntent && !trip.selectionInvalid && !hasMissingDetailSlots;
        if (orderSelection) {
            details.add(ProductAdvisor.Detail.ORDER_SELECTION);
        }

        ProductQueryParser.Query mergedQuery = new ProductQueryParser.Query(
                true, Set.copyOf(trip.countries), days, trip.requirements.perUnit(trip.budget.value()),
                trip.sku, Set.copyOf(details), trip.dates, trip.data, trip.save(displayedSkus),
                deterministicQuery.comparisonSkus(), deterministicQuery.ordinalSelected(),
                trip.region, trip.bundleQuery, orderSelection, selectionPreference
        );
        return new HybridResult(
                matchEvaluator.finalizeGrounding(mergedQuery, matchEvaluator.evaluate(mergedQuery, publicAccess)),
                mergedQuery);
    }

    private static ProductSelection.Preference toSelectionPreference(ProductHybridExtractor.SelectionPreference pref) {
        if (pref == null) return ProductSelection.Preference.NONE;
        return switch (pref) {
            case CHEAPEST -> ProductSelection.Preference.CHEAPEST;
            case HIGHEST_DATA -> ProductSelection.Preference.HIGHEST_DATA;
            case HIGHEST_PRICE -> ProductSelection.Preference.HIGHEST_PRICE;
            case CURRENT -> ProductSelection.Preference.NONE;
        };
    }

    private static boolean applyExtractedDestination(ProductQueryParser.TripContext trip,
                                                     ProductHybridExtractor.ExtractedQuery extracted) {
        if (!extracted.countries().isEmpty()) {
            Set<String> newCountries = Set.copyOf(extracted.countries());
            boolean sameDestination = trip.countries.equals(newCountries)
                    && trip.region == null && trip.bundleQuery == null;
            trip.countries = newCountries;
            trip.region = null;
            trip.bundleQuery = null;
            if (!sameDestination) {
                resetSelectionForDestination(trip);
                return true;
            }
            return false;
        } else if (extracted.bundleQuery() != null) {
            String newBundle = ProductQueryParser.boundedBundleQuery(
                    ProductCatalogService.normalize(extracted.bundleQuery()).strip());
            boolean sameDestination = trip.countries.isEmpty()
                    && trip.region == null && Objects.equals(trip.bundleQuery, newBundle);
            trip.countries = Set.of();
            trip.bundleQuery = newBundle;
            trip.region = null;
            if (!sameDestination) {
                resetSelectionForDestination(trip);
                return true;
            }
            return false;
        } else if (extracted.region() != null) {
            boolean sameDestination = trip.countries.isEmpty()
                    && trip.bundleQuery == null && Objects.equals(trip.region, extracted.region());
            trip.countries = Set.of();
            trip.region = extracted.region();
            trip.bundleQuery = null;
            if (!sameDestination) {
                resetSelectionForDestination(trip);
                return true;
            }
            return false;
        }
        return false;
    }

    private static void resetSelectionForDestination(ProductQueryParser.TripContext trip) {
        trip.sku = null;
        trip.selectionInvalid = false;
        trip.flow = trip.flow.candidate(null);
        trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, false);
    }

    private static void applyExtractedConstraints(ProductQueryParser.TripContext trip,
                                                  ProductHybridExtractor.ExtractedQuery extracted,
                                                  boolean orderIntent) {
        if (extracted.days() != null) {
            boolean sameDuration = trip.durations.equals(List.of(extracted.days()))
                    && trip.dates == null && !trip.month && !trip.durationAmbiguous;
            trip.durations = List.of(extracted.days());
            trip.durationAmbiguous = false;
            trip.month = false;
            trip.invalidDates = false;
            trip.dates = null;
            trip.departure = null;
            trip.returnDate = null;
            if (!sameDuration && !orderIntent) {
                trip.sku = null;
                trip.selectionInvalid = false;
            }
        }
        if (extracted.budget() != null) {
            trip.budget.amount = extracted.budget().amount();
            trip.budget.currency = extracted.budget().currencyCode();
            trip.budget.pending = false;
        }
        if (extracted.data() != null) {
            trip.data = extracted.data();
            trip.dataPending = false;
        }
        if (!extracted.networks().isEmpty() || extracted.topUpRequired() != null) {
            Set<String> networks = new LinkedHashSet<>(trip.requirements.networks());
            networks.addAll(extracted.networks());
            Boolean topUp = extracted.topUpRequired() != null ? extracted.topUpRequired() : trip.requirements.topUpRequired();
            trip.requirements = new ProductSalesRequirements(
                    topUp, networks, trip.requirements.quantity(), trip.requirements.groupBudget(),
                    trip.requirements.pending(), trip.requirements.legs()
            );
        }
    }

    private static Set<ProductAdvisor.Detail> buildMergedDetails(ProductQueryParser.Query deterministicQuery,
                                                                 ProductQueryParser.TripContext trip,
                                                                 ProductSalesFlow.Mode mode,
                                                                 Integer days) {
        Set<ProductAdvisor.Detail> details = EnumSet.noneOf(ProductAdvisor.Detail.class);
        if (deterministicQuery.intent()) {
            for (ProductAdvisor.Detail detail : deterministicQuery.details()) {
                if (detail != ProductAdvisor.Detail.COUNTRY
                        && detail != ProductAdvisor.Detail.DAYS
                        && detail != ProductAdvisor.Detail.COUNTRY_AVAILABLE
                        && detail != ProductAdvisor.Detail.CONFIRM_COUNTRY
                        && detail != ProductAdvisor.Detail.BROWSE
                        && detail != ProductAdvisor.Detail.SELECTION
                        && detail != ProductAdvisor.Detail.ORDER_SELECTION
                        && !(detail == ProductAdvisor.Detail.BUDGET_CURRENCY && !trip.budget.pending)
                        && !(detail == ProductAdvisor.Detail.CALENDAR_MONTH && !trip.month)
                        && !(detail == ProductAdvisor.Detail.DATA_REQUIREMENT && !trip.dataPending)
                        && !(detail == ProductAdvisor.Detail.DESTINATION_CHANGE
                                && (!trip.countries.isEmpty() || trip.region != null || trip.bundleQuery != null))) {
                    details.add(detail);
                }
            }
        }
        boolean hasDestination = !trip.countries.isEmpty() || trip.region != null || trip.bundleQuery != null;
        if (!hasDestination && trip.sku == null && mode != ProductSalesFlow.Mode.BROWSE) {
            details.add(ProductAdvisor.Detail.COUNTRY);
        }
        if (mode == ProductSalesFlow.Mode.BROWSE && trip.sku == null && !details.contains(ProductAdvisor.Detail.COMPARISON)) {
            details.add(ProductAdvisor.Detail.BROWSE);
        }
        if (mode == ProductSalesFlow.Mode.AVAILABILITY && days == null && trip.sku == null) {
            if (!trip.countries.isEmpty()) details.add(ProductAdvisor.Detail.COUNTRY_AVAILABLE);
            else if (hasDestination) details.add(ProductAdvisor.Detail.DAYS);
        } else if (days == null && trip.sku == null && mode == ProductSalesFlow.Mode.ADVICE && !trip.month) {
            details.add(ProductAdvisor.Detail.DAYS);
        }
        if (!details.contains(ProductAdvisor.Detail.CONFIRM_COUNTRY)) {
            trip.flow = trip.flow.awaiting(
                    details.contains(ProductAdvisor.Detail.COUNTRY) || details.contains(ProductAdvisor.Detail.DESTINATION_CHANGE)
                            ? ProductSalesFlow.Slot.COUNTRY
                            : details.contains(ProductAdvisor.Detail.DAYS)
                                    || details.contains(ProductAdvisor.Detail.CALENDAR_MONTH)
                                    || details.contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS)
                                    || details.contains(ProductAdvisor.Detail.COUNTRY_AVAILABLE)
                                    ? ProductSalesFlow.Slot.DAYS
                                    : ProductSalesFlow.Slot.NONE
            );
        }
        return details;
    }
}
