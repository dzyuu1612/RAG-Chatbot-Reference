package com.blueai.product;

import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.regex.Pattern;

/** Product intent is resolved once. All customer wording uses this immutable, customer-safe snapshot. */
@Service
public class ProductAdvisor {
    public enum Status { NONE, NEEDS_DETAILS, MATCHES, NO_MATCHES, UNAVAILABLE, STALE }
    public enum Detail { COUNTRY, DAYS, CALENDAR_MONTH, BUDGET_CURRENCY, MULTIPLE_DURATIONS, SUPPORT_FOLLOWUP, DATE_RANGE, INVALID_DATES, SHORTER_VALIDITY, DEPARTURE_DATE, RETURN_DATE, SELECTION, DATA_REQUIREMENT, DESTINATION_CHANGE, ITINERARY, ALTERNATIVES, CAPABILITIES, BUDGET_SCOPE, QUANTITY, TRANSACTION, COMPARISON, CONFIRM_COUNTRY, COUNTRY_AVAILABLE, BROWSE, BROWSE_MORE, BROWSE_END, TOPUP_UNCONFIRMED }
    public record RequestInfo(Set<String> countries, Integer days, ProductTravelDates.Range dates) {
        public RequestInfo { countries=Set.copyOf(countries); }
        static RequestInfo empty() { return new RequestInfo(Set.of(),null,null); }
    }
    public record Grounding(String context, List<RagSourceResponse> sources, Status status,
                            List<ProductFacts> facts, Set<Detail> details, RequestInfo request,ProductConversationState continuation) {
        public Grounding {
            context = context == null ? "" : context;
            sources = List.copyOf(sources);
            facts = List.copyOf(facts);
            details = Set.copyOf(details);
        }
        public Grounding(String context,List<RagSourceResponse> sources,Status status,List<ProductFacts> facts,Set<Detail> details,RequestInfo request) {
            this(context,sources,status,facts,details,request,null);
        }
        public Grounding(String context,List<RagSourceResponse> sources,Status status,List<ProductFacts> facts,Set<Detail> details) {
            this(context,sources,status,facts,details,RequestInfo.empty());
        }
        /** Compatibility for callers which only supply the legacy prompt/evidence pair. */
        public Grounding(String context, List<RagSourceResponse> sources) {
            this(context, sources, Status.NONE, List.of(), Set.of());
        }
        public Optional<String> deterministicReply(ReplyLanguagePolicy.State language) {
            return ProductReplyRenderer.reply(this, language);
        }
        Grounding continuing(ProductConversationState state) {return new Grounding(context,sources,status,facts,details,request,state);}
        public Set<String> factNames() {
            Set<String> names = new LinkedHashSet<>();
            facts.forEach(fact -> { names.add(fact.sku()); names.add(fact.name()); });
            return Collections.unmodifiableSet(names);
        }
    }
    private record Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
                         String sku, Set<Detail> details, ProductTravelDates.Range dates, ProductDataRequirement data,ProductConversationState continuation,List<String> comparisonSkus,boolean ordinalSelected,String region,String bundleQuery) {
        RequestInfo info() { return new RequestInfo(countries,days,dates); }
    }
    private record CountryMatch(int start, int end, String code) { }
    private static final Pattern SKU = Pattern.compile("(?i)(?<![a-z0-9])(?:(?:SKU\\s*[:=]?\\s*)?BLU-ESIM-[a-z0-9 ._-]{1,140}-[a-f0-9]{8}(?![a-z0-9])|SKU\\s*[:=]?\\s*[a-z0-9][a-z0-9_-]{1,159}|[a-z][a-z0-9]{1,31}(?=[a-z0-9-]*\\d)(?:-[a-z0-9]{1,32}){1,6}(?![a-z0-9-]))");
    private static final Pattern COMPARE=Pattern.compile("so sanh|\\bcompare\\b|比较|比較|비교|比べ");
    private static final Pattern CHANGE_DESTINATION=Pattern.compile("doi sang|chuyen (?:sang|diem den)|thay diem den|change (?:my )?(?:destination|country)|(?:switch|change|instead) to|改去|改到|换到|換到|목적지.*변경|行き先.*変更|渡航先.*変更|目的地.*変更|に変更|へ変更");
    private static final Pattern DAYS = Pattern.compile("(?<![\\d.\\-])(\\d{1,4})\\s*(?:ngay|days?|天|日|일(?!본)|날)(?![a-z])");
    private static final Pattern WEEKS = Pattern.compile("(?<![\\d.\\-])(?:(\\d{1,3})\\s*(?:weeks?\\b|tuan\\b|주(?:일)?|(?:个|個)?(?:周|週|星期))|\\b(?:one|a)\\s+week\\b|\\bmot\\s+tuan\\b|一(?:个|個)?(?:周|週|星期))(?![a-z\\d半])");
    private static final Pattern MONTH = Pattern.compile("(?:\\b(?:one|a|1)\\s+(?:calendar\\s+)?month\\b|\\b(?:mot|1)\\s*thang\\b|(?:一个|一個|一|1)个?月|(?:한|1)\\s*(?:달|개월)|1\\s*(?:か月|ヶ月|カ月))");
    private static final Pattern SUPPORT = Pattern.compile("\\b(?:install(?:ation)?|activate|activation|troubleshoot(?:ing)?|refund|qr|signal|error|setup)\\b|cai dat|kich hoat|khong hoat dong|khong ket noi|mat song|hoan tien|check\\s*(?:thiet bi|may|dien thoai|iphone|samsung|eid|lock|unlock)|kiem tra\\s*(?:thiet bi|may|dien thoai|iphone|samsung|tuong thich|esim|eid|lock|unlock)|(?:thiet bi|may|dien thoai|iphone|samsung).{0,25}(?:co\\s+(?:ho tro|dung duoc|sai duoc|xai duoc|tuong thich)|dung duoc esim)|cach\\s*(?:kiem tra|check).{0,25}(?:thiet bi|may|esim|lock|unlock)|\\b(?:check\\s+(?:my\\s+)?(?:device|phone|compatibility|eid)|device\\s+compatibility|is\\s+my\\s+(?:phone|device)\\s+(?:compatible|unlocked|locked)|does\\s+my\\s+(?:phone|device)\\s+support\\s+esim|how\\s+to\\s+check\\s+(?:if\\s+)?(?:my\\s+)?(?:phone|device|esim))\\b|检查设备|检查手机|查询设备|设备兼容|是否支持esim|查看eid|기기\\s*(?:확인|호환)|단말기\\s*(?:확인|호환)|휴대폰\\s*(?:확인|호환)|esim\\s*지원\\s*(?:기기|여부|확인)|호환\\s*(?:기기|여부|확인)|端末\\s*(?:の)?(?:確認|互換)|機種\\s*(?:確認|対応)|対応機種|esim\\s*(?:対応確認|使えるか確認)|simロック確認|安装|安裝|激活|啟用|故障|无法|無法|没信号|沒有信號|退款|排查|设置|設定|설치|활성화|개통|환불|오류|고장|연결.*안|신호|로밍|문제|インストール|アクティベート|開通|接続でき|使えない|圏外|データローミング|返金|不具合");
    private static final Pattern REGIONAL_OR_NAMED_BUNDLE = Pattern.compile("\\b(?:apac(?:\\s+[a-z0-9]{1,4})?|asean|eu|europe|asia|southeast\\s+asia|north\\s+america|south\\s+america|latin\\s+america|middle\\s+east|africa|oceania|global|worldwide|regional|multi[- ]?country|multi[- ]?region)\\b|chau\\s+(?:au|a|my|phi|dai duong)|dong\\s+nam\\s+a|bac\\s+my|nam\\s+my|trung\\s+dong|toan\\s+cau|lien\\s+(?:quoc|tuyen|vung)|khu\\s+vuc|nhieu\\s+(?:nuoc|quoc\\s+gia)|亚太|欧洲|歐洲|亚洲|亞洲|东南亚|東南亞|北美|南美|中东|中東|非洲|大洋洲|全球|多国|多國|区域|區域|아태|유럽|아시아|동남아|북미|남미|중동|아프리카|오세아니아|글로벌|다국가|アジア太平洋|ヨーロッパ|欧州|アジア|東南アジア|北米|南米|中東|アフリカ|オセ아니아|グローバル|周遊|複数国");
    private static final Pattern NAMED_BUNDLE = Pattern.compile("\\b(?:gói|goi|package|plan)\\s+[A-Z]{2,}[A-Z0-9-]*\\s+[A-Z0-9]{1,4}\\b", Pattern.UNICODE_CASE);
    private static final Pattern EXPLICIT_APAC_BUNDLE = Pattern.compile("(?<![A-Za-z0-9])(APAC(?:\\s+|-)([A-Z0-9]{1,4}))(?![A-Za-z0-9-])");
    private static final Pattern HYPHEN_APAC_BUNDLE = Pattern.compile("(?<![a-z0-9])(apac-[a-z0-9]{1,4})(?![a-z0-9-])");
    private static final Pattern NAMED_BUNDLE_CODE = Pattern.compile("(?iu)(?<!\\p{L})(?:gói|goi|package|plan)\\s+((?-i:[A-Z]{2,}[A-Z0-9-]*(?:\\s+[A-Z0-9]{1,4})?|[A-Z][A-Za-z0-9-]+\\s+[A-Z0-9]{1,4}))(?![A-Za-z0-9-])");
    private static final Pattern TRAILING_UNIT_OR_DURATION = Pattern.compile("(?iu)^\\s*(?:\\d+(?:[.,]\\d+)?\\s*)?(?:ngày|ngay|days?|tuần|tuan|weeks?|tháng|thang|months?|gb|mb|tb|vnd|usd|eur|gbp|cny|jpy|krw)(?!\\p{L})");
    private static final Set<String> NON_BUNDLE_CODES = Set.of(
            "ESIM", "E-SIM", "SIM", "GB", "MB", "TB", "2G", "3G", "4G", "5G",
            "QR", "EID", "SMS", "FUP", "AI", "SKU", "EU", "APAC", "ASEAN",
            "VND", "USD", "EUR", "GBP", "CNY", "JPY", "KRW"
    );
    private static final List<Map.Entry<String, Pattern>> CANONICAL_REGIONS = List.of(
            Map.entry("North America", Pattern.compile("(?<![a-z])(?:north\\s+america|bac\\s+my)(?![a-z])|北美洲|北美|북아메리카|북미|北アメリカ|北米")),
            Map.entry("South America", Pattern.compile("(?<![a-z])(?:south\\s+america|nam\\s+my)(?![a-z])|南美洲|南美|남아메리카|남미|南アメリカ|南米")),
            Map.entry("Global", Pattern.compile("(?<![a-z])(?:global|worldwide|toan\\s+cau)(?![a-z])|全球|글로벌|グローバル")),
            Map.entry("Asia", Pattern.compile("(?<![a-z])(?:southeast\\s+asia|se\\s+asia|dong\\s+nam\\s+a|chau\\s+a|asia|asean|apac)(?![a-z])|东南亚|東南亞|亚洲|亞洲|亚太|亞太|동남아시아|동남아|아시아|아태|東南アジア|アジア太平洋|アジア")),
            Map.entry("Europe", Pattern.compile("(?<![a-z])(?:europe|chau\\s+au|e\\.?u\\.?)(?![a-z])|欧洲|歐洲|유럽|ヨーロッパ|欧州")),
            Map.entry("Africa", Pattern.compile("(?<![a-z])(?:africa|chau\\s+phi)(?![a-z])|非洲|아프리카|アフリカ")),
            Map.entry("Oceania", Pattern.compile("(?<![a-z])(?:oceania|chau\\s+dai\\s+duong)(?![a-z])|大洋洲|오세아니아|オセアニア"))
    );
    private static final Set<Detail> ZONE_B_EXCLUDED_DETAILS = EnumSet.of(
            Detail.TRANSACTION, Detail.CAPABILITIES, Detail.DATE_RANGE, Detail.ITINERARY,
            Detail.ALTERNATIVES, Detail.BROWSE, Detail.SELECTION, Detail.COMPARISON,
            Detail.TOPUP_UNCONFIRMED, Detail.CONFIRM_COUNTRY, Detail.MULTIPLE_DURATIONS, Detail.INVALID_DATES
    );
    private static final Pattern TRIVIAL_GREETING = Pattern.compile("^(?:hi|hello|hey|xin chao|chao(?: ban| shop| ad)?|good (?:morning|afternoon|evening)|how are you|hello how are you|what'?s up|你好|您好|早上好|晚上好|안녕(?:하세요|하십니까)?|반갑습니다|こんにちは|こんばんは|おはようございます)[!.,? ]*$");
    private static final Pattern HYBRID_SIGNAL = Pattern.compile(
            "esim|e-sim|\\b(?:sim|data|wifi|internet|roaming|4g|5g|gb|mb|unlimited|hotspot|plan|plans|package|packages|goi|cuoc|mang|dung luong"
                    + "|travel|trip|tour|flight|fly|flying|visit|visiting|going|vacation|holiday|abroad|overseas|buy|purchase|need|want|looking|recommend|suggest|advise|price|cost|budget|cheap|cheaper|cheapest|week|weeks|fortnight|month|days?|di|den|sang|du lich|cong tac|bay|mua|can|muon|tim|tu van|gia|bao nhieu|re|tuan|thang|ngay"
                    + "|tokyo|osaka|kyoto|sapporo|fukuoka|nagoya|okinawa|narita|haneda|seoul|busan|incheon|jeju|sydney|melbourne|brisbane|perth|bangkok|phuket|chiang mai|pattaya|taipei|kaohsiung|taichung|shanghai|beijing|guangzhou|shenzhen|chengdu|london|manchester|paris|lyon|nice|rome|milan|venice|berlin|munich|frankfurt|madrid|barcelona|amsterdam|zurich|geneva|vienna|prague|new york|nyc|los angeles|san francisco|las vegas|chicago|miami|seattle|honolulu|hawaii|bali|jakarta|kuala lumpur|penang|manila|cebu|dubai|abu dhabi|doha|istanbul|toronto|vancouver|montreal|auckland|queenstown|siem reap|phnom penh|vientiane|luang prabang|hanoi|ha noi|ho chi minh|saigon|da nang|nha trang|phu quoc)\\b"
                    + "|套餐|流量|上网|漫游|旅游|旅行|出差|出国|买|购买|推荐|价格|预算|星期|周|月|天"
                    + "|요금제|유심|이심|데이터|로밍|와이파이|여행|출장|해외|추천|구매|가격|예산|주|달|일"
                    + "|プラン|データ|ローミング|ギガ|旅行|出張|海外|買|購入|おすすめ|料金|価格|予算|週間|か月|ヶ月|日"
                    + "|東京|大阪|京都|札幌|福岡|沖縄|ソウル|釜山|済州|제주|부산|서울|시드니|멜버른|シドニー|メルボルン|バンコク|台北|高雄|上海|北京|广州|深圳|伦敦|ロンドン|런던|巴黎|パリ|파리|纽约|ニューヨーク|뉴욕|洛杉矶|旧金山|夏威夷|ハワイ|하와이|バリ|발리|巴厘岛|迪拜|ドバイ|두바이");
    private static final Pattern PRODUCT = Pattern.compile("esim|e-sim|\\b(?:sim|plans?|packages?|products?|goi|san pham)\\b|套餐|产品|產品|요금제|유심|이심|상품|패키지|플랜|プラン|商品|パッケージ");
    private static final Pattern SALES = Pattern.compile("\\b(?:list|recommend|offer|provide|sell|buy|purchase|support|available|availability|which|what|price|prices|cost|budget|under|cheaper|cheapest|duration|validity|travel|suitable|plans|packages|products)\\b|how much|how long|tu van|danh sach|goi nao|nhung goi|cac goi|bao nhieu|bao lau|thoi han|ngan sach|duoi|phu hop|co ho tro|co ban|muon mua|gia\\b|推荐|推薦|哪些|提供|支持|购买|購買|套餐|价格|價格|价钱|價錢|预算|預算|有效期|旅行|旅游|旅遊|추천|구매|판매|여행|출장|가격|비용|예산|요금제|목록|저렴|유효기간|지원|가능|찾고|찾아|알려|얼마|おすすめ|購入|買|販売|利用可能|使える|料金|価格|予算|旅行|出張|有効期間|一覧|探|見せ|教えて");
    private static final Pattern RECOMMEND = Pattern.compile("\\b(?:recommend|travel|suitable|cheaper|cheapest)\\b|tu van|phu hop|du lich|推荐|推薦|适合|適合|旅行|旅游|旅遊|추천|여행|출장|저렴|찾고|찾아|おすすめ|旅行|出張|安い|探");
    private static final Set<String> DIACRITIC_SENSITIVE_VI_COUNTRIES = Set.of(
            "bi", "ao", "phap", "duc", "lao", "nga", "sip", "sec"
    );
    private static final Map<String,String> COUNTRIES = countries();
    private final ProductCatalogService catalog;
    private final ObjectMapper mapper;
    private ProductHybridExtractor hybridExtractor;
    public ProductAdvisor(ProductCatalogService catalog, ObjectMapper mapper) { this.catalog = catalog; this.mapper = mapper; }

    @Autowired(required = false)
    public void setHybridExtractor(ProductHybridExtractor hybridExtractor) {
        this.hybridExtractor = hybridExtractor;
    }

    public String context(String question, List<LlmChatMessage> history) { return grounding(question, history).context(); }
    public Grounding grounding(String question, List<LlmChatMessage> history) { return resolve(question, history, false); }
    public Grounding groundingForPublic(String question, List<LlmChatMessage> history) { return resolve(question, history, true); }
    public Grounding grounding(String question,List<LlmChatMessage> history,boolean publicAccess,ProductConversationState state) {
        return resolve(question,history,publicAccess,state);
    }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess) {
        return resolve(question,history,publicAccess,null);
    }
    private Grounding resolve(String question,List<LlmChatMessage> history,boolean publicAccess,ProductConversationState state) {
        String safeQuestion = question == null ? "" : question;
        List<LlmChatMessage> safeHistory = history == null ? List.of() : history;
        Query query = query(safeQuestion, safeHistory, state);
        Grounding answer = finalizeGrounding(query, resolve(query, publicAccess));
        if (shouldInvokeHybridFallback(safeQuestion, query, answer, publicAccess, state)) {
            ProductConversationState extractorState = answer.continuation() != null ? answer.continuation() : state;
            Optional<ProductHybridExtractor.ExtractedQuery> extracted = hybridExtractor.extract(safeQuestion, safeHistory, extractorState);
            if (extracted.isPresent()) {
                return applyHybridExtraction(publicAccess, state, query, answer, extracted.get());
            }
        }
        return answer;
    }

    private Grounding finalizeGrounding(Query query, Grounding answer) {
        boolean displayed=answer.status()==Status.MATCHES||answer.status()==Status.NEEDS_DETAILS&&answer.details().contains(Detail.DATE_RANGE)&&!answer.details().contains(Detail.SHORTER_VALIDITY);
        List<String> previousDisplayed=query.continuation()==null?List.of():query.continuation().displayedSkus();
        List<String> skus=query.ordinalSelected()&&!previousDisplayed.isEmpty()
                ? previousDisplayed
                : displayed
                        ? answer.facts().stream().map(ProductFacts::sku).toList()
                        : answer.status()==Status.NONE&&query.continuation()!=null?previousDisplayed:List.of();
        var continuation=query.continuation();
        if(continuation!=null) {
            var flow=continuation.flow();
            if(flow!=null) {
                if(answer.details().contains(Detail.COUNTRY_AVAILABLE))flow=flow.mode(ProductSalesFlow.Mode.ADVICE).awaiting(ProductSalesFlow.Slot.DAYS);
                else if(answer.details().contains(Detail.COUNTRY))flow=flow.awaiting(ProductSalesFlow.Slot.COUNTRY);
                continuation=continuation.withFlow(answer.status()==Status.NONE?flow:flow.more(answer.details().contains(Detail.BROWSE_MORE)));
            }
            continuation=continuation.withDisplayedSkus(skus);
        }
        return answer.continuing(continuation);
    }

    private boolean shouldInvokeHybridFallback(String question, Query query, Grounding answer, boolean publicAccess, ProductConversationState state) {
        if (hybridExtractor == null || !hybridExtractor.isEnabled()) return false;
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled())) return false;
        String trimmed = question.trim();
        if (trimmed.isEmpty()) return false;
        String normalized = ProductCatalogService.normalize(trimmed);
        if (answer.status() == Status.NONE) {
            if (SUPPORT.matcher(normalized).find()) return false;
            if (ProductSalesFlow.acknowledgement(normalized) || TRIVIAL_GREETING.matcher(normalized).matches()) return false;
            return state != null || answer.continuation() != null || HYBRID_SIGNAL.matcher(normalized).find();
        }
        if (answer.status() == Status.NEEDS_DETAILS) {
            if (query != null && (query.bundleQuery() != null || query.region() != null)) return false;
            boolean missingCountryOrDays = answer.details().contains(Detail.COUNTRY) || answer.details().contains(Detail.DAYS);
            if (!missingCountryOrDays || trimmed.length() <= 15) return false;
            return answer.details().stream().noneMatch(ZONE_B_EXCLUDED_DETAILS::contains);
        }
        return false;
    }

    private Grounding applyHybridExtraction(boolean publicAccess,
                                            ProductConversationState state,
                                            Query deterministicQuery,
                                            Grounding deterministicAnswer,
                                            ProductHybridExtractor.ExtractedQuery extracted) {
        if (extracted.intent() == ProductHybridExtractor.Intent.SUPPORT) {
            return result(Status.NONE, List.of(), Set.of()).continuing(state);
        }
        if (extracted.intent() == ProductHybridExtractor.Intent.OTHER) {
            return deterministicAnswer.status() == Status.NONE
                    ? deterministicAnswer
                    : result(Status.NONE, List.of(), Set.of()).continuing(state);
        }
        TripContext trip = deterministicQuery.intent()
                ? TripContext.load(deterministicQuery.continuation())
                : TripContext.load(state);
        trip.active = true;

        if (!extracted.countries().isEmpty()) {
            trip.countries = Set.copyOf(extracted.countries());
            trip.region = null;
            trip.bundleQuery = null;
            trip.sku = null;
            trip.selectionInvalid = false;
            trip.flow = trip.flow.candidate(null);
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, false);
        } else if (extracted.bundleQuery() != null) {
            trip.countries = Set.of();
            trip.bundleQuery = boundedBundleQuery(ProductCatalogService.normalize(extracted.bundleQuery()).strip());
            trip.region = null;
            trip.sku = null;
            trip.selectionInvalid = false;
            trip.flow = trip.flow.candidate(null);
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, false);
        } else if (extracted.region() != null) {
            trip.countries = Set.of();
            trip.region = extracted.region();
            trip.bundleQuery = null;
            trip.sku = null;
            trip.selectionInvalid = false;
            trip.flow = trip.flow.candidate(null);
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, false);
        }

        if (extracted.days() != null) {
            trip.durations = List.of(extracted.days());
            trip.durationAmbiguous = false;
            trip.month = false;
            trip.invalidDates = false;
            trip.dates = null;
            trip.departure = null;
            trip.returnDate = null;
            trip.sku = null;
            trip.selectionInvalid = false;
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

        ProductSalesFlow.Mode mode = switch (extracted.intent()) {
            case BROWSE -> ProductSalesFlow.Mode.BROWSE;
            case AVAILABILITY -> ProductSalesFlow.Mode.AVAILABILITY;
            default -> ProductSalesFlow.Mode.ADVICE;
        };
        trip.flow = trip.flow.mode(mode);
        if (trip.sku == null) {
            trip.requiresDuration = mode == ProductSalesFlow.Mode.ADVICE;
        }

        Integer days = trip.durations.size() == 1 ? trip.durations.getFirst()
                : (trip.dates != null ? trip.dates.minimumDays() : null);
        if (days != null && (days < 1 || days > 3650)) days = null;

        Set<Detail> details = EnumSet.noneOf(Detail.class);
        if (deterministicQuery.intent()) {
            for (Detail detail : deterministicQuery.details()) {
                if (detail != Detail.COUNTRY && detail != Detail.DAYS && detail != Detail.COUNTRY_AVAILABLE
                        && detail != Detail.CONFIRM_COUNTRY && detail != Detail.BROWSE
                        && !(detail == Detail.DESTINATION_CHANGE && (!trip.countries.isEmpty() || trip.region != null || trip.bundleQuery != null))) {
                    details.add(detail);
                }
            }
        }
        boolean hasDestination = !trip.countries.isEmpty() || trip.region != null || trip.bundleQuery != null;
        if (!hasDestination && trip.sku == null && mode != ProductSalesFlow.Mode.BROWSE) {
            details.add(Detail.COUNTRY);
        }
        if (mode == ProductSalesFlow.Mode.BROWSE && trip.sku == null && !details.contains(Detail.COMPARISON)) {
            details.add(Detail.BROWSE);
        }
        if (mode == ProductSalesFlow.Mode.AVAILABILITY && days == null && trip.sku == null) {
            if (!trip.countries.isEmpty()) details.add(Detail.COUNTRY_AVAILABLE);
            else if (hasDestination) details.add(Detail.DAYS);
        } else if (days == null && trip.sku == null && mode == ProductSalesFlow.Mode.ADVICE && !trip.month) {
            details.add(Detail.DAYS);
        }
        if (!details.contains(Detail.CONFIRM_COUNTRY)) {
            trip.flow = trip.flow.awaiting(
                    details.contains(Detail.COUNTRY) || details.contains(Detail.DESTINATION_CHANGE)
                            ? ProductSalesFlow.Slot.COUNTRY
                            : details.contains(Detail.DAYS) || details.contains(Detail.CALENDAR_MONTH) || details.contains(Detail.MULTIPLE_DURATIONS) || details.contains(Detail.COUNTRY_AVAILABLE)
                                    ? ProductSalesFlow.Slot.DAYS
                                    : ProductSalesFlow.Slot.NONE
            );
        }

        List<String> displayedSkus = deterministicQuery.continuation() != null
                ? deterministicQuery.continuation().displayedSkus()
                : (state != null ? state.displayedSkus() : List.of());
        Query mergedQuery = new Query(
                true, Set.copyOf(trip.countries), days, trip.requirements.perUnit(trip.budget.value()),
                trip.sku, Set.copyOf(details), trip.dates, trip.data, trip.save(displayedSkus),
                deterministicQuery.comparisonSkus(), deterministicQuery.ordinalSelected(),
                trip.region, trip.bundleQuery
        );
        return finalizeGrounding(mergedQuery, resolve(mergedQuery, publicAccess));
    }

    private ProductCatalogService.AdviceSnapshot fetchAdviceSnapshot(Query query, ProductSalesRequirements requirements) {
        if (!query.comparisonSkus().isEmpty()) {
            return catalog.comparisonSnapshot(query.comparisonSkus());
        }
        if (query.sku() == null && query.countries().isEmpty()) {
            if (query.bundleQuery() != null) {
                return catalog.adviceSnapshotByBundle(query.bundleQuery(), query.days(), query.budget(), query.data(), requirements);
            }
            if (query.region() != null) {
                return catalog.adviceSnapshotByRegion(query.region(), query.days(), query.budget(), query.data(), requirements);
            }
        }
        if (query.details().contains(Detail.BROWSE)) {
            return catalog.browseSnapshot(query.countries(), query.days(), query.budget(), query.data(), requirements, query.continuation().flow().page());
        }
        if (requirements.filtersCatalogue()) {
            return catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku(), query.data(), requirements);
        }
        return query.data() == null
                ? catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku())
                : catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku(), query.data());
    }

    private Grounding resolve(Query query,boolean publicAccess) {
        if (!query.intent()) return result(Status.NONE, List.of(), Set.of());
        if(query.details().contains(Detail.TRANSACTION))return result(Status.NEEDS_DETAILS,List.of(),Set.of(Detail.TRANSACTION),query.info());
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled()))
            return result(catalog.requiresVerifiedCatalog() ? Status.UNAVAILABLE : Status.NONE, List.of(), Set.of());
        // Missing customer facts are resolved before any product lookup or model call.
        if (query.details().stream().anyMatch(detail -> !Set.of(Detail.SUPPORT_FOLLOWUP,Detail.DATE_RANGE,Detail.COUNTRY_AVAILABLE,Detail.BROWSE).contains(detail)
                &&(detail!=Detail.COMPARISON||query.comparisonSkus().isEmpty())))
            return result(Status.NEEDS_DETAILS, List.of(), query.details(),query.info());
        // Installing the optional catalogue must not disable existing approved-KB answers.
        ProductCatalogService.AdviceSnapshot snapshot;
        ProductSalesRequirements requirements=query.continuation()==null?ProductSalesRequirements.empty():query.continuation().requirements();
        if(requirements==null)requirements=ProductSalesRequirements.empty();
        try { snapshot = fetchAdviceSnapshot(query, requirements); }
        catch (DataAccessException | com.blueai.auth.exception.ApiException unavailable) {
            return result(Status.UNAVAILABLE, List.of(), Set.of());
        }
        if (snapshot == null) {
            snapshot = new ProductCatalogService.AdviceSnapshot(ProductCatalogService.Availability.READY, List.of());
        }
        if (snapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE)
            return result(Status.UNAVAILABLE, List.of(), Set.of());
        if (snapshot.availability() == ProductCatalogService.Availability.STALE)
            return result(Status.STALE, List.of(), Set.of());
        final ProductSalesRequirements verifiedRequirements=requirements;
        List<ProductFacts> verified = snapshot.facts().stream().filter(ProductQuality::eligible)
                .filter(verifiedRequirements::matches)
                .filter(fact->query.comparisonSkus().isEmpty()||query.budget()==null||fact.sellingPrice()!=null
                        &&query.budget().currencyCode().equals(fact.currencyCode())&&fact.sellingPrice().compareTo(query.budget().amount())<=0)
                .filter(fact->query.data()==null||query.data().matches(fact)).toList();
        List<ProductFacts> shorter=snapshot.shorterPlans().stream().filter(ProductQuality::eligible)
                .filter(verifiedRequirements::matches).filter(fact->query.data()==null||query.data().matches(fact)).toList();
        if(!query.comparisonSkus().isEmpty()&&verified.size()!=query.comparisonSkus().size())
            return result(Status.NEEDS_DETAILS,List.of(),Set.of(Detail.COMPARISON),query.info());
        if(query.details().contains(Detail.COUNTRY_AVAILABLE)&&!verified.isEmpty())
            return result(Status.NEEDS_DETAILS,List.of(),Set.of(Detail.COUNTRY_AVAILABLE,Detail.DAYS),query.info());
        if(verified.isEmpty() && !shorter.isEmpty()) {
            Set<Detail> details=new HashSet<>(query.details());details.add(Detail.SHORTER_VALIDITY);
            return result(Status.NEEDS_DETAILS,shorter,details,query.info());
        }
        if(verified.isEmpty() && Boolean.TRUE.equals(verifiedRequirements.topUpRequired()) && query.comparisonSkus().isEmpty()) {
            ProductSalesRequirements withoutTopUp=verifiedRequirements.withoutTopUp();
            try {
                ProductCatalogService.AdviceSnapshot unconfirmedSnapshot = fetchAdviceSnapshot(query, withoutTopUp);
                if(unconfirmedSnapshot != null && unconfirmedSnapshot.availability()==ProductCatalogService.Availability.READY) {
                    boolean hasUnconfirmedTopUp = unconfirmedSnapshot.facts().stream()
                            .filter(ProductQuality::eligible)
                            .filter(withoutTopUp::matches)
                            .filter(fact->query.data()==null||query.data().matches(fact))
                            .anyMatch(fact->fact.conditions()==null||fact.conditions().topUpSupported()==null);
                    if(hasUnconfirmedTopUp) {
                        Set<Detail> details=new HashSet<>(query.details());
                        details.add(Detail.TOPUP_UNCONFIRMED);
                        return result(Status.NEEDS_DETAILS,List.of(),details,query.info());
                    }
                }
            } catch (DataAccessException | com.blueai.auth.exception.ApiException ignored) { }
        }
        if (verified.isEmpty() && shorter.isEmpty() && query.sku() == null && query.countries().isEmpty()
                && (query.region() != null || query.bundleQuery() != null)) {
            boolean hasFilters = query.budget() != null || query.data() != null || verifiedRequirements.filtersCatalogue();
            boolean regionOrBundleKnown = false;
            if (hasFilters) {
                try {
                    ProductCatalogService.AdviceSnapshot probe = query.bundleQuery() != null
                            ? catalog.adviceSnapshotByBundle(query.bundleQuery(), null, null, null, ProductSalesRequirements.empty())
                            : catalog.adviceSnapshotByRegion(query.region(), null, null, null, ProductSalesRequirements.empty());
                    regionOrBundleKnown = probe != null
                            && probe.availability() == ProductCatalogService.Availability.READY
                            && probe.facts().stream().anyMatch(ProductQuality::eligible);
                } catch (DataAccessException | com.blueai.auth.exception.ApiException unavailable) {
                    return result(Status.UNAVAILABLE, List.of(), Set.of());
                }
            }
            if (!regionOrBundleKnown) {
                Set<Detail> fallbackDetails = new HashSet<>(query.details());
                fallbackDetails.remove(Detail.BROWSE);
                fallbackDetails.add(Detail.COUNTRY);
                return result(Status.NEEDS_DETAILS, List.of(), fallbackDetails, query.info());
            }
        }
        Set<Detail> details=new HashSet<>(query.details());
        if(details.contains(Detail.BROWSE)&&verified.size()>6)details.add(Detail.BROWSE_MORE);
        List<ProductFacts> options=verified.stream().limit(details.contains(Detail.BROWSE)||details.contains(Detail.COMPARISON)||query.sku()!=null?6:3).toList();
        return result(details.contains(Detail.DATE_RANGE) ? Status.NEEDS_DETAILS : verified.isEmpty() ? Status.NO_MATCHES : Status.MATCHES, options, details,query.info());
    }

    private Grounding result(Status status, List<ProductFacts> facts, Set<Detail> details) {
        return result(status,facts,details,RequestInfo.empty());
    }
    private Grounding result(Status status, List<ProductFacts> facts, Set<Detail> details,RequestInfo request) {
        List<ProductFacts> bounded = List.copyOf(facts.stream().filter(ProductQuality::eligible).limit(6).toList());
        if (status == Status.NONE) return new Grounding("", List.of(), status, bounded, details);
        StringBuilder context = new StringBuilder("PRODUCT CATALOGUE: ").append(status).append(".\n");
        List<RagSourceResponse> sources = new ArrayList<>();
        for (ProductFacts fact : bounded) {
            String excerpt = mapper.valueToTree(fact).toString();
            context.append(excerpt).append('\n');
            sources.add(new RagSourceResponse("product:" + fact.sku(), fact.name(), fact.sku(), null, excerpt, "PRODUCT_CATALOG", "SYNCED"));
        }
        return new Grounding(context.toString(), sources, status, bounded, details,request);
    }

    private static final class TripContext {
        boolean active,month,invalidDates,requiresDuration,selectionInvalid,dataPending,durationAmbiguous,browseEnd;
        Set<String> countries=Set.of();
        List<Integer> durations=List.of();
        ProductTravelDates.Range dates;
        java.time.LocalDate departure,returnDate;
        ProductBudgetInput.State budget=new ProductBudgetInput.State();
        ProductDataRequirement data;
        ProductSalesRequirements requirements=ProductSalesRequirements.empty();
        ProductSalesFlow flow=ProductSalesFlow.advice();
        String sku,region,bundleQuery;
        ProductConversationState save(List<String> displayed) {
            return !active?null:new ProductConversationState(1,countries,durations,month,requiresDuration,durationAmbiguous,invalidDates,
                    departure==null?null:departure.toString(),returnDate==null?null:returnDate.toString(),
                    budget.amount==null?null:budget.amount.toPlainString(),budget.currency,budget.pending,data,dataPending,sku,selectionInvalid,displayed,requirements,flow,region,bundleQuery);
        }
        static TripContext load(ProductConversationState state) {
            TripContext trip=new TripContext();
            if(state==null||state.version()!=1)return trip;
            try {
                trip.active=true;trip.countries=state.countries();trip.durations=state.durations();trip.month=state.calendarMonth();trip.requiresDuration=state.requiresDuration();
                trip.flow=state.flow()==null?ProductSalesFlow.advice():state.flow();
                trip.requirements=state.requirements()==null?ProductSalesRequirements.empty():state.requirements();
                trip.durationAmbiguous=state.durationAmbiguous();trip.invalidDates=state.invalidDates();
                trip.departure=state.departureDate()==null?null:java.time.LocalDate.parse(state.departureDate());trip.returnDate=state.returnDate()==null?null:java.time.LocalDate.parse(state.returnDate());
                if(trip.departure!=null&&trip.returnDate!=null&&!trip.invalidDates) {
                    trip.dates=new ProductTravelDates.Range(trip.departure,trip.returnDate);
                    if(trip.dates.elapsedDays()<0||trip.dates.elapsedDays()>3650){trip.dates=null;trip.invalidDates=true;}
                }
                trip.budget.amount=state.budgetAmount()==null?null:new java.math.BigDecimal(state.budgetAmount());trip.budget.currency=state.budgetCurrency();trip.budget.pending=state.budgetPending();
                trip.data=state.data();trip.dataPending=state.dataPending();trip.sku=state.selectedSku();trip.selectionInvalid=state.selectionInvalid();
                trip.region=state.region();trip.bundleQuery=state.bundleQuery();
                return trip;
            }catch(IllegalArgumentException|java.time.DateTimeException invalid){return new TripContext();}
        }
    }
    private Query query(String question, List<LlmChatMessage> history) {
        return query(question,history,null);
    }
    private Query query(String question,List<LlmChatMessage> history,ProductConversationState saved) {
        String current = ProductCatalogService.normalize(question);
        boolean transaction=Pattern.compile("thanh toan|huy don|tra (?:cuu )?don|hoan tien (?:ngay|don)|\\b(?:checkout|pay for|order status|cancel (?:my |the )?order|refund (?:my |the )?order)\\b|支付|付款|取消订单|取消訂單|订单状态|訂單狀態|退还.*订单|退還.*訂單|결제|주문\\s*(?:취소|상태)|환불해|注文状況|注文状態|注文をキャンセル|返金して|支払|決済").matcher(current).find()
                &&!Pattern.compile("chinh sach|huong dan|cach |\\b(?:policy|how|when|conditions)\\b|政策|如何|怎么|怎麼|정책|방법|方法|手順|ポリシー|条件|いつ|どう").matcher(current).find();
        boolean mixed = SUPPORT.matcher(current).find() && PRODUCT.matcher(current).find()
                && Pattern.compile("recommend|advise|purchase|buy|available|list|tu van|danh sach|muon mua|cac goi|推荐|推薦|购买|購買|哪些|추천|구매|판매|목록|おすすめ|購入|買|販売|一覧").matcher(current).find();
        TripContext trip=TripContext.load(saved);boolean intent=false;List<String> comparisonSkus=List.of();
        if(transaction)return new Query(true,trip.countries,null,null,null,Set.of(Detail.TRANSACTION),null,null,trip.save(List.of()),List.of(),false,trip.region,trip.bundleQuery);
        List<String> displayedSkus=trip.active?saved.displayedSkus():List.of();
        List<LlmChatMessage> turns=new ArrayList<>(trip.active?List.of():history);
        turns.add(new LlmChatMessage("user",question));
        boolean lastTurnWasOrdinal=false;
        // Only customer turns update travel facts. Assistant rows provide SKU choice identity, never authoritative prices.
        for(LlmChatMessage message:turns) {
            if("assistant".equals(message.role())) {
                if(trip.active&&!lastTurnWasOrdinal) {
                    List<String> offered=ProductSelection.displayedSkus(message.content());
                    if(!offered.isEmpty())displayedSkus=offered;
                }
                lastTurnWasOrdinal=false;
                continue;
            }
            if(!"user".equals(message.role()))continue;
            String turn=message.content();
            trip.browseEnd=false;
            String text=ProductCatalogService.normalize(turn);
            var dateInput=ProductTravelDates.parse(turn);
            String durationText=ProductQuantities.normalize(dateInput.durationText());
            List<Integer> durations=durationValues(durationText);
            boolean durationAmbiguous=ProductQuantities.ambiguousDuration(durationText);
            if(trip.active&&trip.flow.awaiting()==ProductSalesFlow.Slot.DAYS&&ProductSalesFlow.unclearDays(text))durationAmbiguous=true;
            boolean month=MONTH.matcher(durationText).find();
            Integer ordinal=ProductSelection.ordinal(turn);
            var skuMatch=SKU.matcher(turn);
            String exactSku=skuMatch.find()?skuMatch.group().replaceFirst("(?i)^SKU\\s*[:=]?\\s*",""):null;
            String withoutSku=SKU.matcher(turn).replaceAll(" ");
            var dataInput=ProductDataRequirement.parse(withoutSku);
            boolean browse=ProductSalesFlow.browse(text);
            boolean salesHint=browse||(PRODUCT.matcher(text).find()&&(SALES.matcher(text).find()||ProductSalesFlow.wantsAdvice(text)||ProductSalesFlow.availability(text)||!durations.isEmpty()||month||dataInput.mentioned()||extractCanonicalRegion(text)!=null||extractNamedBundle(turn,text)!=null));
            boolean countrySlot=trip.active&&trip.countries.isEmpty()&&trip.flow.mode()!=ProductSalesFlow.Mode.BROWSE&&trip.flow.candidateCountry()==null;
            var countries=countryInput(turn,trip.active||salesHint,countrySlot);
            Set<String> destinations=countries.included();
            String candidate=destinations.isEmpty()?ProductSalesFlow.taiwanCandidate(text,trip.active):null;
            boolean confirming=trip.flow.candidateCountry()!=null;
            String candidateBeforeReset=trip.flow.candidateCountry();
            boolean confirmed=confirming&&ProductSalesFlow.yes(text);
            boolean denied=confirming&&ProductSalesFlow.no(text);
            if(trip.active&&(trip.flow.awaiting()==ProductSalesFlow.Slot.DAYS||confirming)&&durations.isEmpty()
                    &&!dateInput.mentioned()&&!month) {
                Integer bare=ProductSalesFlow.bareDays(java.text.Normalizer.normalize(text,java.text.Normalizer.Form.NFKC));
                if(bare!=null)durations=List.of(bare);
            }
            boolean comparing=COMPARE.matcher(text).find();
            boolean budgetInput=trip.budget.accepts(turn);
            boolean destinationChange=CHANGE_DESTINATION.matcher(text).find()&&!ProductSalesFlow.quantityChange(turn);
            boolean requirementsInput=!ProductSalesRequirements.update(trip.requirements,turn,budgetInput||trip.budget.amount!=null).equals(trip.requirements);
            boolean support=SUPPORT.matcher(text).find();
            boolean next=trip.active&&trip.flow.mode()==ProductSalesFlow.Mode.BROWSE&&ProductSalesFlow.next(text);
            boolean misplacedNumber=trip.active&&trip.flow.awaiting()==ProductSalesFlow.Slot.COUNTRY&&text.matches("[0-9０-９]{1,4}");
            String extractedBundle = (destinations.isEmpty() && exactSku == null && !comparing) ? extractNamedBundle(turn, text) : null;
            String extractedRegion = (destinations.isEmpty() && exactSku == null && !comparing && extractedBundle == null) ? extractCanonicalRegion(text) : null;
            boolean regionalOrNamedBundle = destinations.isEmpty() && exactSku == null
                    && (extractedBundle != null || extractedRegion != null || REGIONAL_OR_NAMED_BUNDLE.matcher(text).find() || NAMED_BUNDLE.matcher(turn).find());
            boolean sales=PRODUCT.matcher(text).find() && (SALES.matcher(text).find()||ProductSalesFlow.wantsAdvice(text)||ProductSalesFlow.availability(text)||!durations.isEmpty()||month||dataInput.mentioned()||extractedBundle!=null||extractedRegion!=null);
            boolean purchaseWithSupport=support && sales && Pattern.compile("recommend|advise|purchase|buy|available|list|tu van|muon mua|推荐|推薦|购买|購買|哪些|추천|구매|판매|목록|おすすめ|購入|買|販売|一覧").matcher(text).find();
            boolean followup=trip.active && (misplacedNumber||confirmed||denied||candidate!=null||regionalOrNamedBundle||next||dateInput.mentioned()||!durations.isEmpty()||durationAmbiguous||month||!destinations.isEmpty()||!countries.excluded().isEmpty()
                    || budgetInput||dataInput.mentioned()||requirementsInput||comparing||destinationChange||SALES.matcher(text).find()
                    || Pattern.compile("more details|tell me more|chi tiet|详细|详情|英语|中文|越南语|answer in|tra loi bang|자세히|상세|더 알려|한국어|영어|중국어|베트남어|日本語|英語|詳しく|詳細").matcher(text).find());
            intent=(!support||purchaseWithSupport) && (sales||followup||browse||candidate!=null||ordinal!=null||exactSku!=null);
            if(!intent) {
                if((!support||trip.flow.awaiting()==ProductSalesFlow.Slot.NONE)&&!ProductSalesFlow.acknowledgement(text)){trip=new TripContext();displayedSkus=List.of();}
                lastTurnWasOrdinal=false;
                continue;
            }
            boolean barePurchaseOpening = ProductSalesFlow.wantsAdvice(text) && PRODUCT.matcher(text).find()
                    && !browse && !next && !comparing && ordinal == null && exactSku == null
                    && destinations.isEmpty() && countries.excluded().isEmpty() && candidate == null
                    && !regionalOrNamedBundle && durations.isEmpty() && !durationAmbiguous && !month
                    && !dateInput.mentioned() && !budgetInput && !dataInput.mentioned()
                    && !requirementsInput && !destinationChange && !ProductSalesFlow.availability(text)
                    && !Pattern.compile("\\b(?:which|what|cheaper|cheapest|price|prices|cost)\\b|goi nao|nhung goi|cac goi|re nhat|gia\\b|bao nhieu|哪些|价格|多少钱|저렴|가격|얼마|どれ|安い|価格|いくら").matcher(text).find();
            if(comparing) {
                var codes=SKU.matcher(turn);List<String> requested=new ArrayList<>();
                while(codes.find()&&requested.size()<6)requested.add(codes.group().replaceFirst("(?i)^SKU\\s*[:=]?\\s*",""));
                comparisonSkus=requested.size()>=2?List.copyOf(new LinkedHashSet<>(requested)):displayedSkus.stream().limit(2).toList();
                exactSku=null;trip.sku=null;trip.selectionInvalid=false;trip.region=null;trip.bundleQuery=null;
            } else if(exactSku!=null) {
                trip=new TripContext();displayedSkus=List.of();trip.sku=exactSku;
                destinations=countryCodes(turn.substring(0,skuMatch.start())+" "+turn.substring(skuMatch.end()));
            } else if(regionalOrNamedBundle && ordinal == null) {
                trip.countries=Set.of();trip.sku=null;trip.selectionInvalid=false;displayedSkus=List.of();
                trip.region=extractedRegion;trip.bundleQuery=boundedBundleQuery(extractedBundle);
            } else if(barePurchaseOpening && trip.active && (trip.flow.awaiting()==ProductSalesFlow.Slot.NONE && (!trip.countries.isEmpty() || trip.region!=null || trip.bundleQuery!=null) || trip.countries.isEmpty() && (!trip.durations.isEmpty() || trip.region!=null || trip.bundleQuery!=null))) {
                trip=new TripContext();displayedSkus=List.of();
            } else if(sales && ordinal==null && !destinations.isEmpty() && !trip.countries.isEmpty() && !trip.countries.equals(destinations)) {
                trip=new TripContext();displayedSkus=List.of();
            }
            if(barePurchaseOpening){trip.region=null;trip.bundleQuery=null;}
            if(browse){Set<String> previous=trip.countries;String prevRegion=trip.region;String prevBundle=trip.bundleQuery;trip=new TripContext();trip.countries=previous;trip.region=prevRegion;trip.bundleQuery=prevBundle;displayedSkus=List.of();}
            trip.active=true;
            if(confirmed){if(destinations.isEmpty())destinations=Set.of(candidateBeforeReset);trip.flow=trip.flow.candidate(null);}
            if(denied){trip.countries=Set.of();trip.region=null;trip.bundleQuery=null;trip.flow=trip.flow.candidate(null);displayedSkus=List.of();}
            if(!destinations.isEmpty()){trip.flow=trip.flow.candidate(null);trip.region=null;trip.bundleQuery=null;}
            else if(candidate!=null){trip.flow=trip.flow.candidate(candidate);trip.region=null;trip.bundleQuery=null;}
            if(browse)trip.flow=trip.flow.mode(ProductSalesFlow.Mode.BROWSE);
            else if(next) {
                trip.browseEnd=!trip.flow.hasMore()||trip.flow.page()>=100;
                if(!trip.browseEnd)trip.flow=trip.flow.page(trip.flow.page()+1);
            }
            else if(sales||!durations.isEmpty()||month||dateInput.mentioned())
                trip.flow=trip.flow.mode(ProductSalesFlow.availability(text)&&durations.isEmpty()&&!month&&!dateInput.mentioned()?ProductSalesFlow.Mode.AVAILABILITY:ProductSalesFlow.Mode.ADVICE);
            trip.requirements=ProductSalesRequirements.update(trip.requirements,turn,budgetInput||trip.budget.amount!=null);
            if(!destinations.isEmpty())trip.requirements=trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION,false);
            else if(destinationChange&&!Pattern.compile("tieng (?:anh|viet|trung|han)|english|vietnamese|chinese|korean|中文|英语|英語|한국어|영어|japanese|tieng nhat|日本語|英語|韓国語|中国語|ベトナム語").matcher(text).find()) {
                trip.countries=Set.of();trip.region=null;trip.bundleQuery=null;trip.sku=null;
                trip.requirements=trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION,true);
            }
            boolean alternatives=destinations.size()>1&&Pattern.compile("\\b(?:or|hoac)\\b|或者|还是|還是|或|또는|혹은|または|それとも|あるいは").matcher(text).find();
            if(alternatives)trip.requirements=trip.requirements.pending(ProductSalesRequirements.Clarification.ALTERNATIVES,true);
            else if(destinations.size()==1)trip.requirements=trip.requirements.pending(ProductSalesRequirements.Clarification.ALTERNATIVES,false);
            List<ProductSalesRequirements.TravelLeg> legs=new ArrayList<>();
            for(String leg:turn.split("(?iu)\\s*(?:\\brồi\\b|\\broi\\b|\\bthen\\b|然后|然後|그다음|그 다음|その後|それから|次に|続いて)\\s*")) {
                Set<String> places=countryInput(leg).included();List<Integer> lengths=durationValues(ProductQuantities.normalize(leg));
                if(!places.isEmpty()&&lengths.size()==1&&lengths.getFirst()>0&&lengths.getFirst()<=3650)
                    legs.add(new ProductSalesRequirements.TravelLeg(places,lengths.getFirst()));
            }
            if(legs.size()>1)trip.requirements=trip.requirements.withLegs(legs.stream().limit(8).toList());
            else if(!trip.requirements.pending().contains(ProductSalesRequirements.Clarification.ITINERARY)
                    ||durations.size()==1&&durations.getFirst()>=trip.requirements.legs().stream().mapToInt(ProductSalesRequirements.TravelLeg::days).sum()
                    ||dateInput.range()!=null&&dateInput.range().minimumDays()>=trip.requirements.legs().stream().mapToInt(ProductSalesRequirements.TravelLeg::days).sum())
                trip.requirements=trip.requirements.pending(ProductSalesRequirements.Clarification.ITINERARY,false);
            if(exactSku==null)trip.requiresDuration=trip.flow.mode()==ProductSalesFlow.Mode.ADVICE;
            if(!destinations.isEmpty())trip.countries=destinations;
            else if(!countries.excluded().isEmpty()) {
                Set<String> remaining=new TreeSet<>(trip.countries);remaining.removeAll(countries.excluded());trip.countries=Set.copyOf(remaining);
            }
            if(exactSku==null) {
                if(durationAmbiguous){trip.durations=List.of();trip.durationAmbiguous=true;trip.dates=null;trip.departure=null;trip.returnDate=null;trip.month=false;trip.invalidDates=false;}
                else if(!durations.isEmpty()) {
                    trip.durations=durations;trip.dates=null;trip.departure=null;trip.returnDate=null;trip.month=false;trip.invalidDates=false;
                    trip.durationAmbiguous=false;
                } else if(dateInput.mentioned()) {
                    trip.durations=List.of();trip.month=false;trip.invalidDates=dateInput.invalid();
                    trip.durationAmbiguous=false;
                    if(dateInput.range()!=null){trip.departure=dateInput.range().start();trip.returnDate=dateInput.range().end();}
                    else if(dateInput.single()!=null&&dateInput.endpoint()==ProductTravelDates.Endpoint.DEPARTURE)trip.departure=dateInput.single();
                    else if(dateInput.single()!=null&&dateInput.endpoint()==ProductTravelDates.Endpoint.RETURN)trip.returnDate=dateInput.single();
                    else if(dateInput.single()!=null&&trip.departure!=null&&trip.returnDate==null){trip.returnDate=dateInput.single();trip.invalidDates=false;}
                    else if(dateInput.single()!=null&&trip.returnDate!=null&&trip.departure==null){trip.departure=dateInput.single();trip.invalidDates=false;}
                    else {trip.departure=null;trip.returnDate=null;}
                    trip.dates=null;
                    if(!trip.invalidDates&&trip.departure!=null&&trip.returnDate!=null) {
                        var range=new ProductTravelDates.Range(trip.departure,trip.returnDate);
                        if(range.elapsedDays()<0||range.elapsedDays()>3650)trip.invalidDates=true;
                        else trip.dates=range;
                    }
                } else if(month) {
                    trip.durations=List.of();trip.dates=null;trip.departure=null;trip.returnDate=null;trip.month=true;trip.invalidDates=false;
                    trip.durationAmbiguous=false;
                }
                if(!durations.isEmpty()||dateInput.mentioned()||month||budgetInput||dataInput.mentioned()||!destinations.isEmpty()) {
                    trip.sku=null;trip.selectionInvalid=false;
                    if(ordinal==null)displayedSkus=List.of();
                }
                if(ordinal==null&&Pattern.compile("show.*list|view.*list|list.*again|xem.*(?:danh sach|cac goi)|重新.*列表|显示.*套餐|목록.*(?:다시|보여)|다시.*목록|一覧.*(?:もう一度|見せ|表示)|もう一度.*一覧").matcher(text).find()) {
                    trip.sku=null;trip.selectionInvalid=false;displayedSkus=List.of();
                }
            }
            if(trip.budget.accepts(turn))trip.budget.apply(turn);
            if(dataInput.mentioned()){trip.data=dataInput.remove()?null:dataInput.requirement();trip.dataPending=dataInput.ambiguous();}
            if(ordinal!=null&&exactSku==null&&!comparing) {
                trip.selectionInvalid=ordinal<1||ordinal>displayedSkus.size();
                trip.sku=trip.selectionInvalid?null:displayedSkus.get(ordinal-1);
            }
            lastTurnWasOrdinal=ordinal!=null&&exactSku==null&&!comparing;
        }
        if (!intent) return new Query(false, Set.of(), null, null, null, Set.of(),null,null,trip.save(displayedSkus),List.of(),false,null,null);
        Set<Detail> details = EnumSet.noneOf(Detail.class);
        if (mixed) details.add(Detail.SUPPORT_FOLLOWUP);
        Set<String> countries=trip.countries;
        boolean hasRegionOrBundle = trip.region != null || trip.bundleQuery != null;
        if (countries.isEmpty() && !hasRegionOrBundle && trip.sku == null && trip.flow.mode()!=ProductSalesFlow.Mode.BROWSE) details.add(Detail.COUNTRY);
        if(trip.flow.candidateCountry()!=null) {
            details.remove(Detail.COUNTRY);details.add(Detail.CONFIRM_COUNTRY);
            trip.flow=trip.flow.awaiting(ProductSalesFlow.Slot.CONFIRM_COUNTRY);
        }
        List<Integer> durations=trip.durations;
        Integer days = durations.size() == 1 ? durations.getFirst() : null;
        if (durations.size() > 1||trip.durationAmbiguous) details.add(Detail.MULTIPLE_DURATIONS);
        if(trip.invalidDates)details.add(Detail.INVALID_DATES);
        if(trip.dates!=null) { days=trip.dates.minimumDays();details.add(Detail.DATE_RANGE); }
        else if(!trip.invalidDates&&trip.departure!=null)details.add(Detail.RETURN_DATE);
        else if(!trip.invalidDates&&trip.returnDate!=null)details.add(Detail.DEPARTURE_DATE);
        else if (trip.month && days == null) details.add(Detail.CALENDAR_MONTH);
        else if (days == null && trip.sku == null && (trip.flow.mode()==ProductSalesFlow.Mode.ADVICE || (trip.flow.mode()==ProductSalesFlow.Mode.AVAILABILITY && countries.isEmpty() && hasRegionOrBundle))) details.add(Detail.DAYS);
        if (days != null && (days < 1 || days > 3650)) { details.add(Detail.DAYS); days = null; }
        if(trip.budget.pending)details.add(Detail.BUDGET_CURRENCY);
        if(trip.selectionInvalid)details.add(Detail.SELECTION);
        if(trip.dataPending)details.add(Detail.DATA_REQUIREMENT);
        for(var pending:trip.requirements.pending())details.add(switch(pending){
            case DESTINATION->Detail.DESTINATION_CHANGE;case ITINERARY->Detail.ITINERARY;case ALTERNATIVES->Detail.ALTERNATIVES;
            case CAPABILITIES->Detail.CAPABILITIES;case BUDGET_SCOPE->Detail.BUDGET_SCOPE;case QUANTITY->Detail.QUANTITY;});
        if(COMPARE.matcher(current).find())details.add(Detail.COMPARISON);
        if(!comparisonSkus.isEmpty())details.remove(Detail.DAYS);
        if(trip.flow.mode()==ProductSalesFlow.Mode.BROWSE&&trip.sku==null&&!details.contains(Detail.COMPARISON))details.add(Detail.BROWSE);
        if(trip.browseEnd)details.add(Detail.BROWSE_END);
        if(trip.flow.mode()==ProductSalesFlow.Mode.AVAILABILITY&&days==null&&trip.sku==null&&!countries.isEmpty())details.add(Detail.COUNTRY_AVAILABLE);
        if(!details.contains(Detail.CONFIRM_COUNTRY))trip.flow=trip.flow.awaiting(details.contains(Detail.COUNTRY)||details.contains(Detail.DESTINATION_CHANGE)?ProductSalesFlow.Slot.COUNTRY
                :details.contains(Detail.DAYS)||details.contains(Detail.CALENDAR_MONTH)||details.contains(Detail.MULTIPLE_DURATIONS)?ProductSalesFlow.Slot.DAYS:ProductSalesFlow.Slot.NONE);
        return new Query(true, Set.copyOf(countries), days, trip.requirements.perUnit(trip.budget.value()), trip.sku, Set.copyOf(details),trip.dates,trip.data,trip.save(displayedSkus),comparisonSkus,lastTurnWasOrdinal,trip.region,trip.bundleQuery);
    }

    private static String extractCanonicalRegion(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) return null;
        for (Map.Entry<String, Pattern> entry : CANONICAL_REGIONS) {
            if (entry.getValue().matcher(normalizedText).find()) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static String extractNamedBundle(String originalTurn, String normalizedText) {
        if (originalTurn == null || originalTurn.isBlank()) return null;
        var apacMatcher = EXPLICIT_APAC_BUNDLE.matcher(originalTurn);
        if (apacMatcher.find()) {
            String tail = originalTurn.substring(apacMatcher.end());
            if (!TRAILING_UNIT_OR_DURATION.matcher(apacMatcher.group(2) + tail).find()) {
                return ProductCatalogService.normalize(apacMatcher.group(1)).replaceAll("\\s+", " ").strip();
            }
        }
        if (normalizedText != null) {
            var hyphenApac = HYPHEN_APAC_BUNDLE.matcher(normalizedText);
            if (hyphenApac.find()) {
                return hyphenApac.group(1);
            }
        }
        var codeMatcher = NAMED_BUNDLE_CODE.matcher(originalTurn);
        if (codeMatcher.find()) {
            String rawCode = codeMatcher.group(1).trim().replaceAll("\\s+", " ");
            String[] parts = rawCode.split(" ");
            if (parts.length > 1) {
                String lastToken = parts[parts.length - 1];
                String tail = originalTurn.substring(codeMatcher.end());
                if (TRAILING_UNIT_OR_DURATION.matcher(lastToken + tail).find()) {
                    rawCode = String.join(" ", Arrays.copyOf(parts, parts.length - 1));
                }
            }
            String upper = rawCode.toUpperCase(Locale.ROOT);
            String normalized = ProductCatalogService.normalize(rawCode).strip();
            if (!normalized.isEmpty()
                    && !NON_BUNDLE_CODES.contains(upper)
                    && !Set.of(Locale.getISOCountries()).contains(upper)
                    && extractCanonicalRegion(normalized) == null) {
                return normalized;
            }
        }
        return null;
    }

    private static String boundedBundleQuery(String bundleQuery) {
        if (bundleQuery == null || bundleQuery.isBlank()) return null;
        String trimmed = bundleQuery.strip();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64).strip();
    }

    private static List<Integer> durationValues(String text) {
        List<Integer> result = new ArrayList<>();
        text=text.replaceAll("(?:1日(?:あたり|当たり|につき)?|毎日)\\s*\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)", " ");
        var matcher = DAYS.matcher(text);
        while (matcher.find()) { int days = Integer.parseInt(matcher.group(1)); if (!result.contains(days)) result.add(days); }
        var weeks = WEEKS.matcher(text);
        while (weeks.find()) result.add((weeks.group(1) == null ? 1 : Integer.parseInt(weeks.group(1))) * 7);
        if (text.contains("三十一天")) result.add(31);
        else if (text.contains("三十天")) result.add(30);
        return List.copyOf(new LinkedHashSet<>(result));
    }

    private static final Set<String> EXCLUDED_ISO_WORDS = Set.of(
            "AI", "AM", "AS", "AT", "BE", "BY", "CD", "CO", "CV", "DM", "DO", "FM", "HR",
            "ID", "IM", "IN", "IO", "IQ", "IS", "IT", "KM", "MD", "ME", "ML", "MM", "MN",
            "MR", "MS", "MY", "NA", "NG", "NO", "OR", "PM", "PR", "PS", "QA", "RE", "SD",
            "SO", "SS", "TG", "TM", "TO", "TV", "UM", "VI", "WF", "YT"
    );
    private static final Set<String> COMMON_ISO_COUNTRIES = Set.of(
            "US", "JP", "KR", "CN", "TW", "HK", "MO", "SG", "TH", "VN", "PH", "AU", "NZ",
            "CA", "FR", "DE", "ES", "NL", "CH", "SE", "DK", "FI", "PL", "CZ", "PT", "GR",
            "TR", "AE", "SA", "MX", "BR", "ZA", "EG", "IL", "UA", "RU", "KH", "LA"
    );
    private Set<String> countryCodes(String text) {
        return countryInput(text, false, false).included();
    }
    private record CountryInput(Set<String> included,Set<String> excluded) { }
    private CountryInput countryInput(String text) {
        return countryInput(text, false, false);
    }
    private CountryInput countryInput(String text, boolean shorthandAllowed, boolean countrySlot) {
        String nfkc = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);
        String base = java.text.Normalizer.normalize(JapaneseSalesInput.destinationText(nfkc), java.text.Normalizer.Form.NFC);
        StringBuilder foldedBuilder = new StringBuilder(base.length());
        List<Integer> startMap = new ArrayList<>(base.length() + 8);
        List<Integer> endMap = new ArrayList<>(base.length() + 8);
        for (int i = 0; i < base.length(); ) {
            int cp = base.codePointAt(i);
            int next = i + Character.charCount(cp);
            while (next < base.length()) {
                int ncp = base.codePointAt(next);
                int type = Character.getType(ncp);
                if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK) {
                    next += Character.charCount(ncp);
                } else break;
            }
            String piece = ProductCatalogService.normalize(base.substring(i, next));
            for (int j = 0; j < piece.length(); j++) {
                startMap.add(i);
                endMap.add(next);
                foldedBuilder.append(piece.charAt(j));
            }
            i = next;
        }
        String folded = foldedBuilder.toString();
        List<CountryMatch> matches = new ArrayList<>();
        COUNTRIES.forEach((name,code) -> {
            if (name.isEmpty()) return;
            String left = name.codePointAt(0) < 128 ? "(?<![a-z])" : "";
            String right = name.codePointBefore(name.length()) < 128 ? "(?![a-z])" : "";
            var matcher = Pattern.compile(left + Pattern.quote(name) + right).matcher(folded);
            while (matcher.find()) {
                matches.add(new CountryMatch(startMap.get(matcher.start()), endMap.get(matcher.end() - 1), code));
            }
        });
        var us=Pattern.compile("(?iu)(?<!\\p{L})(?:Mỹ|Hoa Kỳ)(?!\\p{L})").matcher(base);
        while(us.find()) {
            String beforeNorm=ProductCatalogService.normalize(base.substring(0,us.start()));
            String afterNorm=ProductCatalogService.normalize(base.substring(us.end()));
            if(!afterNorm.matches("(?s)^\\s+(?:pham|thuat|vien|nhan|mieu|vi|man)(?![a-z]).*")
                    &&!beforeNorm.matches("(?s).*\\b(?:tham|hoan|tieng|chau|bac|nam)\\s+$"))
                matches.add(new CountryMatch(us.start(),us.end(),"US"));
        }
        addVietnameseDiacriticSafeMatches(base, folded, shorthandAllowed, countrySlot, matches);
        if (shorthandAllowed) {
            addShorthandMatches(base, folded, countrySlot, matches);
        }
        var codes = Pattern.compile("(?<![A-Za-z])[A-Z]{2}(?![A-Za-z])").matcher(base);
        Set<String> valid = Set.of(Locale.getISOCountries());
        List<int[]> gbCandidates = new ArrayList<>();
        List<CountryMatch> contextualIsoCandidates = new ArrayList<>();
        while (codes.find()) {
            String code = codes.group();
            if (EXCLUDED_ISO_WORDS.contains(code) || !valid.contains(code)) continue;
            if ("GB".equals(code)) gbCandidates.add(new int[]{codes.start(), codes.end()});
            else if (COMMON_ISO_COUNTRIES.contains(code)) matches.add(new CountryMatch(codes.start(), codes.end(), code));
            else contextualIsoCandidates.add(new CountryMatch(codes.start(), codes.end(), code));
        }
        for (int[] gb : gbCandidates) {
            int start = gb[0], end = gb[1];
            String beforeNorm = ProductCatalogService.normalize(base.substring(0, start));
            String afterNorm = ProductCatalogService.normalize(base.substring(end));
            boolean precededByAmount = ProductQuantities.normalize(beforeNorm + " gb").matches("(?s).*\\d\\s+gb$");
            boolean followedByDataWord = afterNorm.matches("(?s)^\\s*(?:or\\s+mb\\b|mb\\b|tb\\b|data\\b|total\\b|daily\\b|per\\s+day|/\\s*(?:day|ngay)|dung\\s+luong\\b).*");
            if (!precededByAmount && !followedByDataWord && hasIsoCountryContext(beforeNorm, start, end, matches)) {
                matches.add(new CountryMatch(start, end, "GB"));
            }
        }
        for (CountryMatch candidateIso : contextualIsoCandidates) {
            String beforeNorm = ProductCatalogService.normalize(base.substring(0, candidateIso.start()));
            if (countrySlot || hasIsoCountryContext(beforeNorm, candidateIso.start(), candidateIso.end(), matches)) {
                matches.add(candidateIso);
            }
        }
        List<CountryMatch> accepted = new ArrayList<>();
        Set<String> result = new TreeSet<>();
        matches.sort(Comparator.comparingInt((CountryMatch match)->match.end()-match.start()).reversed());
        Set<String> excluded=new TreeSet<>();
        for (CountryMatch match : matches) if (accepted.stream().noneMatch(other -> match.start() < other.end() && other.start() < match.end())) {
            accepted.add(match);
            String before=ProductCatalogService.normalize(base.substring(0,Math.min(match.start(),base.length())));
            String[] clauses=before.replaceAll("\\bnot\\s+only\\b","").split("[,;.!?，。；！？]|\\b(?:but|only|nhung|chi|ma)\\b|而是|但是|只去|只到");
            String clause=clauses.length==0?"":clauses[clauses.length-1];
            boolean negative=Pattern.compile("\\b(?:not(?!\\s+only)|except|excluding|without|khong|tru)\\b|instead of|rather than|thay vi|不去|不去往|不是|而不是|除了|不包括").matcher(clause).find();
            String after=ProductCatalogService.normalize(base.substring(Math.min(match.end(),base.length())));
            negative|=Pattern.compile("^\\s*(?:에는|에서는|은|는|이|가|을|를|에|으로|로)?\\s*(?:말고|제외|아니라|아니고|빼고|대신|안\\s*(?:가|갈)|가지\\s*않)").matcher(after).find();
            negative|=Pattern.compile("^\\s*(?:には|へは|に|へ|は)?\\s*(?:行かない|行きません|ではなく|じゃなく|ではない|ではありません|以外|を除)").matcher(after).find();
            if(negative)excluded.add(match.code());else result.add(match.code());
        }
        result.removeAll(excluded);
        return new CountryInput(Set.copyOf(result),Set.copyOf(excluded));
    }
    private static boolean hasIsoCountryContext(String beforeNorm, int start, int end, List<CountryMatch> matches) {
        return beforeNorm.matches("(?s).*(?:country|destination|quoc gia|nuoc|diem den|travel(?:ing|ling)?\\s+to|visit(?:ing)?|go(?:ing)?\\s+to|fly(?:ing)?\\s+to|trip\\s+to|esim\\s+(?:for|in)|\\b(?:di|den|sang|toi|tai|o|for|in))\\s*[:\\-]?\\s*$")
                || matches.stream().anyMatch(other -> other.end() <= start || end <= other.start());
    }
    private static boolean standaloneVnToken(String folded, String token) {
        return folded.strip().matches(Pattern.quote(token) + "(?:[,\\s]+(?:\\d+\\s*(?:ngay|tuan|thang)|nhe|a))?[.!? ]*");
    }
    private static boolean explicitVnCountryContext(String before, boolean countrySlot, String folded, String token) {
        return (countrySlot && standaloneVnToken(folded, token))
                || before.matches("(?s).*\\b(?:di|den|sang|toi|tai|o|ve|nuoc|quoc gia|esim|sim|goi|du lich|tu van|cho|cua)\\s+$");
    }
    private static void addVietnameseDiacriticSafeMatches(String base, String folded, boolean shorthandAllowed, boolean countrySlot, List<CountryMatch> matches) {
        String nfcBase = base;
        // Preserve exact Vietnamese diacritics for short single-syllable countries so words like "thiết bị", "giải pháp", "SIM ảo" never collide.
        var bi = Pattern.compile("(?iu)(?<!\\p{L})(bỉ|bi)(?!\\p{L})").matcher(nfcBase);
        while (bi.find()) {
            String token = bi.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, bi.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(bi.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:thiet|chuan|trang|khinh|ky|thuong|hoan|tu|de|tieng|bi)\\s+$")
                    || after.matches("(?s)^\\s+(?:loi|khoa|mat|huy|chan|ngat|cham|tre|sai|thieu|het|tat|ngung|tu|oi|nho|bang)(?![a-z]).*");
            boolean allowed = "bỉ".equals(token)
                    ? !before.matches("(?s).*\\b(?:tieng|khinh|ky)\\s+$") && !after.matches("(?s)^\\s+(?:oi|nho|bang)(?![a-z]).*")
                    : !blockedCompound && ((countrySlot && standaloneVnToken(folded, "bi"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|quoc gia|esim|sim|goi|du lich)\\s+$"));
            if (allowed) matches.add(new CountryMatch(bi.start(), bi.end(), "BE"));
        }
        var ao = Pattern.compile("(?iu)(?<!\\p{L})(áo|ao)(?!\\p{L})").matcher(nfcBase);
        while (ao.find()) {
            String token = ao.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, ao.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(ao.end()));
            boolean clothingContext = before.matches("(?s).*\\b(?:quan|mac|cai|chiec|khoac|so mi|thun|dai|mua|giap|goi|tam|lot|phao|len|gio|tieng)\\s+$")
                    || after.matches("(?s)^\\s+(?:quan|khoac|thun|dai|mua|so mi|len|gio|phao|tam|lot)(?![a-z]).*");
            boolean allowed = "áo".equals(token)
                    ? !clothingContext
                    : !clothingContext && ((countrySlot && standaloneVnToken(folded, "ao"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|quoc gia|du lich)\\s+$"));
            if (allowed) matches.add(new CountryMatch(ao.start(), ao.end(), "AT"));
        }
        var phap = Pattern.compile("(?iu)(?<!\\p{L})(pháp|phap)(?!\\p{L})").matcher(nfcBase);
        while (phap.find()) {
            String token = phap.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, phap.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(phap.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:giai|phuong|bien|cu|hop|luat|hien|tu|hanh|phien|thu|vo|dao|niem|thuat|khac|tieng|ngon ngu|ban|dich|tra loi|noi|viet|hoc|sach)\\s+$")
                    || after.matches("(?s)^\\s+(?:ly|luat|nhan|lenh|che|dinh|quy|tac|tri|y|su|mon|bao|van|ngu|dien)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("pháp".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "phap"));
            if (allowed) matches.add(new CountryMatch(phap.start(), phap.end(), "FR"));
        }
        var duc = Pattern.compile("(?iu)(?<!\\p{L})(đức|duc)(?!\\p{L})").matcher(nfcBase);
        while (duc.find()) {
            String token = duc.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, duc.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(duc.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:dao|phuc|cong|thu|my|linh|tieng|ngon ngu|ban|dich|tra loi)\\s+$")
                    || after.matches("(?s)^\\s+(?:hanh|tinh|tin|me|do|chua|tri|tai)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("đức".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "duc"));
            if (allowed) matches.add(new CountryMatch(duc.start(), duc.end(), "DE"));
        }
        var lao = Pattern.compile("(?iu)(?<!\\p{L})(lào|lao)(?!\\p{L})").matcher(nfcBase);
        while (lao.find()) {
            String token = lao.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, lao.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(lao.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:cong|thu|cu|benh|tieng|ho)\\s+$")
                    || after.matches("(?s)^\\s+(?:cai|dong|dao|luc|nhao|xao)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("lào".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "lao"));
            if (allowed) matches.add(new CountryMatch(lao.start(), lao.end(), "LA"));
        }
        var nga = Pattern.compile("(?iu)(?<!\\p{L})nga(?!\\p{L})").matcher(nfcBase);
        while (nga.find()) {
            String before = ProductCatalogService.normalize(nfcBase.substring(0, nga.start()));
            String after = ProductCatalogService.normalize(nfcBase.substring(nga.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:thien|hang|nguyet|tieng|ngon ngu|ban|dich|tra loi|nha|ben|phia|ve|qua|chi|anh|co|bac|em|ban|ong|ba|me)\\s+$")
                    || after.matches("(?s)^\\s+(?:tu|ba|nam|sau|my|vo|nhau|re|duong)(?![a-z]).*");
            boolean allowed = !blockedCompound && (shorthandAllowed || explicitVnCountryContext(before, countrySlot, folded, "nga"));
            if (allowed) matches.add(new CountryMatch(nga.start(), nga.end(), "RU"));
        }
        var sip = Pattern.compile("(?iu)(?<!\\p{L})(síp|sip)(?!\\p{L})").matcher(nfcBase);
        while (sip.find()) {
            String token = sip.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, sip.start()));
            boolean allowed = "síp".equals(token)
                    ? !before.matches("(?s).*\\b(?:tieng|tau|quan|do)\\s+$")
                    : (countrySlot && standaloneVnToken(folded, "sip"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|dao|quoc gia|esim|sim|goi|du lich)\\s+$");
            if (allowed) matches.add(new CountryMatch(sip.start(), sip.end(), "CY"));
        }
        var sec = Pattern.compile("(?iu)(?<!\\p{L})(séc|sec)(?!\\p{L})").matcher(nfcBase);
        while (sec.find()) {
            String token = sec.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(nfcBase.substring(0, sec.start()));
            boolean allowed = "séc".equals(token)
                    ? !before.matches("(?s).*\\b(?:to|ky|ngan hang|thanh toan|tieng)\\s+$")
                    : (countrySlot && standaloneVnToken(folded, "sec"))
                            || before.matches("(?s).*\\b(?:cong hoa|di|den|sang|toi|nuoc|quoc gia|esim|sim|goi|du lich)\\s+$");
            if (allowed) matches.add(new CountryMatch(sec.start(), sec.end(), "CZ"));
        }
    }
    private static void addShorthandMatches(String base, String folded, boolean countrySlot, List<CountryMatch> matches) {
        var nhat = Pattern.compile("(?iu)(?<!\\p{L})(?:nhật|nhat)(?!\\p{L})").matcher(base);
        while (nhat.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, nhat.start()));
            String after = ProductCatalogService.normalize(base.substring(nhat.end()));
            if (!before.matches("(?s).*\\b(?:chu|thu|re|tot|cao|nhieu|it|duy|thong|moi|gan|ngan|dai|tieng|ngay)\\s+$")
                    && !after.matches("(?s)^\\s+(?:ky|bao|le|thuc|thiet|dinh|nguyet)(?![a-z]).*")) {
                matches.add(new CountryMatch(nhat.start(), nhat.end(), "JP"));
            }
        }
        var han = Pattern.compile("(?iu)(?<!\\p{L})(?:hàn|han)(?!\\p{L})").matcher(base);
        while (han.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, han.start()));
            String after = ProductCatalogService.normalize(base.substring(han.end()));
            if (!before.matches("(?s).*\\b(?:thoi|gioi|het|ky|gia|co|vo|tieng|tu)\\s+$")
                    && !after.matches("(?s)^\\s+(?:che|muc|dung|gan|the|khi|lam)(?![a-z]).*")) {
                matches.add(new CountryMatch(han.start(), han.end(), "KR"));
            }
        }
        var thai = Pattern.compile("(?iu)(?<!\\p{L})th[áa]i(?!\\p{L})").matcher(base);
        while (thai.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, thai.start()));
            String after = ProductCatalogService.normalize(base.substring(thai.end()));
            if (!before.matches("(?s).*\\b(?:trang|tam|hinh|bien|cuc|benh|tieng|thong|than|uyen)\\s+$")
                    && !after.matches("(?s)^\\s+(?:do|binh|qua|tu|y|hoa|cuc|duong|nguyen|lan)(?![a-z]).*")) {
                matches.add(new CountryMatch(thai.start(), thai.end(), "TH"));
            }
        }
        var trung = Pattern.compile("(?iu)(?<!\\p{L})trung(?!\\p{L})").matcher(base);
        while (trung.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, trung.start()));
            String after = ProductCatalogService.normalize(base.substring(trung.end()));
            if (!before.matches("(?s).*\\b(?:tap|dac|mien|tieng|giua|noi|bo)\\s+$")
                    && !after.matches("(?s)^\\s+(?:tam|binh|gian|thuc|lap|chuyen|hoc|cap|nien|thu|du|uong|bay|quoc)(?![a-z]).*")) {
                matches.add(new CountryMatch(trung.start(), trung.end(), "CN"));
            }
        }
        var sing = Pattern.compile("(?iu)(?<!\\p{L})sing(?!\\p{L})").matcher(base);
        while (sing.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, sing.start()));
            String after = ProductCatalogService.normalize(base.substring(sing.end()));
            if (!before.matches("(?s).*\\b(?:to|can|will|would|could|should|not|don't|do)\\s+$")
                    && !after.matches("(?s)^\\s+(?:a|the|me|for|along|with|songs?)(?![a-z]).*")) {
                matches.add(new CountryMatch(sing.start(), sing.end(), "SG"));
            }
        }
        var uk = Pattern.compile("(?iu)(?<!\\p{L})uk(?!\\p{L})").matcher(base);
        while (uk.find()) {
            String token = base.substring(uk.start(), uk.end());
            if ("UK".equals(token) || !folded.strip().equals("uk") || countrySlot) {
                matches.add(new CountryMatch(uk.start(), uk.end(), "GB"));
            }
        }
        var uc = Pattern.compile("(?iu)(?<!\\p{L})[úu]c(?!\\p{L})").matcher(base);
        while (uc.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, uc.start()));
            String after = ProductCatalogService.normalize(base.substring(uc.end()));
            if (!before.matches("(?s).*\\b(?:tieng)\\s+$")
                    && !after.matches("(?s)^\\s+(?:che)(?![a-z]).*")) {
                matches.add(new CountryMatch(uc.start(), uc.end(), "AU"));
            }
        }
        var my = Pattern.compile("(?iu)(?<!\\p{L})my(?!\\p{L})").matcher(base);
        while (my.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, my.start()));
            String after = ProductCatalogService.normalize(base.substring(my.end()));
            boolean nonCountryWord = after.matches("(?s)^\\s+(?:pham|thuat|vien|nhan|mieu|vi|man|esim|sim|trip|plan|order|phone|budget|data|flight|country|destination)(?![a-z]).*")
                    || before.matches("(?s).*\\b(?:tham|hoan|tieng)\\s+$");
            boolean vnCountryContext = before.matches("(?s).*\\b(?:di|den|sang|tai|o|ve|esim|sim|goi|du lich)\\s+$")
                    || (countrySlot && folded.strip().matches("my(?:[,\\s]+(?:\\d+\\s*(?:ngay|tuan|thang)|nhe|a))?[.! ]*"));
            if (!nonCountryWord && vnCountryContext) {
                matches.add(new CountryMatch(my.start(), my.end(), "US"));
            }
        }
    }
    private static Map<String,String> countries() {
        Map<String,String> countries = new LinkedHashMap<>();
        for (String code : Locale.getISOCountries()) {
            Locale country = new Locale.Builder().setRegion(code).build();
            for (Locale language : List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"), Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, Locale.KOREAN, Locale.JAPAN)) {
                String normalized = ProductCatalogService.normalize(country.getDisplayCountry(language));
                if (!DIACRITIC_SENSITIVE_VI_COUNTRIES.contains(normalized)) {
                    countries.put(normalized, code);
                }
            }
        }
        countries.putAll(Map.of("di nhat","JP","nhat ban","JP","han quoc","KR","trung quoc","CN","dai loan","TW",
                "thai lan","TH","hong kong","HK","viet nam","VN","vietnam","VN"));
        countries.put("台湾","TW"); countries.put("香港","HK"); countries.put("韩国","KR");
        countries.put("usa","US");
        countries.put("アメリカ","US"); countries.put("米国","US"); countries.put("イギリス","GB"); countries.put("韓国","KR");
        countries.put("한국","KR");
        return Map.copyOf(countries);
    }
}
