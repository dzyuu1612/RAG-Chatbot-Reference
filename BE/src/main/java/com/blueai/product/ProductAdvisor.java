package com.blueai.product;

import com.blueai.rag.chat.dto.RagSourceResponse;
import com.blueai.rag.chat.service.LlmChatMessage;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Product intent is resolved once. All customer wording uses this immutable, customer-safe snapshot. */
@Service
public class ProductAdvisor {
    public enum Status { NONE, NEEDS_DETAILS, MATCHES, NO_MATCHES, UNAVAILABLE, STALE }
    public enum Detail { COUNTRY, DAYS, CALENDAR_MONTH, BUDGET_CURRENCY, MULTIPLE_DURATIONS, SUPPORT_FOLLOWUP, DATE_RANGE, INVALID_DATES, SHORTER_VALIDITY }
    public record RequestInfo(Set<String> countries, Integer days, ProductTravelDates.Range dates) {
        public RequestInfo { countries=Set.copyOf(countries); }
        static RequestInfo empty() { return new RequestInfo(Set.of(),null,null); }
    }
    public record Grounding(String context, List<RagSourceResponse> sources, Status status,
                            List<ProductFacts> facts, Set<Detail> details, RequestInfo request) {
        public Grounding {
            context = context == null ? "" : context;
            sources = List.copyOf(sources);
            facts = List.copyOf(facts);
            details = Set.copyOf(details);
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
        public Set<String> factNames() {
            Set<String> names = new LinkedHashSet<>();
            facts.forEach(fact -> { names.add(fact.sku()); names.add(fact.name()); });
            return Collections.unmodifiableSet(names);
        }
    }
    private record Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
                         String sku, Set<Detail> details, ProductTravelDates.Range dates) {
        RequestInfo info() { return new RequestInfo(countries,days,dates); }
    }
    private record CountryMatch(int start, int end, String code) { }
    private static final Pattern SKU = Pattern.compile("(?i)(?<![a-z0-9])(?:(?:SKU\\s*[:=]?\\s*)?BLU-ESIM-[a-z0-9 ._-]{1,140}-[a-f0-9]{8}(?![a-z0-9])|(?:BLU-ESIM|ESIM|SIM|TOPUP)-[a-z0-9-]+|SKU\\s*[:=]?\\s*[a-z0-9][a-z0-9_-]{1,159})");
    private static final Pattern DAYS = Pattern.compile("(?<![\\d.\\-])(\\d{1,4})\\s*(?:ngay|days?|天|日)(?![a-z])");
    private static final Pattern WEEKS = Pattern.compile("(?<![\\d.\\-])(?:(\\d{1,3})\\s*(?:weeks?\\b|tuan\\b|(?:个|個)?(?:周|週|星期))|\\b(?:one|a)\\s+week\\b|\\bmot\\s+tuan\\b|一(?:个|個)?(?:周|週|星期))(?![a-z\\d半])");
    private static final Pattern MONTH = Pattern.compile("(?:\\b(?:one|a|1)\\s+(?:calendar\\s+)?month\\b|\\b(?:mot|1)\\s*thang\\b|(?:一个|一個|一|1)个?月)");
    private static final Pattern SUPPORT = Pattern.compile("\\b(?:install(?:ation)?|activate|activation|troubleshoot(?:ing)?|refund|qr|signal|error|setup)\\b|cai dat|kich hoat|khong hoat dong|khong ket noi|mat song|hoan tien|安装|安裝|激活|啟用|故障|无法|無法|没信号|沒有信號|退款|排查|设置|設定");
    private static final Pattern PRODUCT = Pattern.compile("esim|e-sim|\\b(?:sim|plans?|packages?|products?|goi|san pham)\\b|套餐|产品|產品");
    private static final Pattern SALES = Pattern.compile("\\b(?:list|recommend|offer|provide|sell|buy|purchase|support|available|availability|which|what|price|prices|cost|budget|under|cheaper|cheapest|duration|validity|travel|suitable|plans|packages|products)\\b|how much|how long|tu van|danh sach|goi nao|nhung goi|cac goi|bao nhieu|bao lau|thoi han|ngan sach|duoi|phu hop|co ho tro|co ban|muon mua|gia\\b|推荐|推薦|哪些|提供|支持|购买|購買|套餐|价格|價格|价钱|價錢|预算|預算|有效期|旅行|旅游|旅遊");
    private static final Pattern RECOMMEND = Pattern.compile("\\b(?:recommend|travel|suitable|cheaper|cheapest)\\b|tu van|phu hop|du lich|推荐|推薦|适合|適合|旅行|旅游|旅遊");
    private static final Pattern BUDGET_MARKER = Pattern.compile("\\b(?:under|budget|maximum|max)\\b|duoi|toi da|ngan sach|预算|預算|低于|低於|不超过|不超過");
    private static final Pattern BUDGET = Pattern.compile("(?:under|budget|maximum|max|duoi|toi da|ngan sach|预算|預算|低于|低於|不超过|不超過)\\s*(?:(?:la|is)\\s*|[:：]\\s*)?(vnd|usd|eur|gbp|cny|jpy|\\$|€|¥)?\\s*(\\d+(?:[.,]\\d+)*)(?:\\s*(k|nghin|ngan|trieu|million))?\\s*(vnd|usd|eur|gbp|cny|jpy|dong|đ|dollars?)?");
    private static final Map<String,String> COUNTRIES = countries();
    private final ProductCatalogService catalog;
    private final ObjectMapper mapper;
    public ProductAdvisor(ProductCatalogService catalog, ObjectMapper mapper) { this.catalog = catalog; this.mapper = mapper; }

    public String context(String question, List<LlmChatMessage> history) { return grounding(question, history).context(); }
    public Grounding grounding(String question, List<LlmChatMessage> history) { return resolve(question, history, false); }
    public Grounding groundingForPublic(String question, List<LlmChatMessage> history) { return resolve(question, history, true); }

    private Grounding resolve(String question, List<LlmChatMessage> history, boolean publicAccess) {
        Query query = query(question == null ? "" : question, history == null ? List.of() : history);
        if (!query.intent()) return result(Status.NONE, List.of(), Set.of());
        // Installing the optional catalogue must not disable existing approved-KB answers.
        if (!catalog.integrationConfigured() || (publicAccess && !catalog.publicAdviceEnabled()))
            return result(catalog.requiresVerifiedCatalog() ? Status.UNAVAILABLE : Status.NONE, List.of(), Set.of());
        ProductCatalogService.AdviceSnapshot snapshot;
        try { snapshot = catalog.adviceSnapshot(query.countries(), query.days(), query.budget(), query.sku()); }
        catch (DataAccessException | com.blueai.auth.exception.ApiException unavailable) {
            return result(Status.UNAVAILABLE, List.of(), Set.of());
        }
        if (snapshot.availability() == ProductCatalogService.Availability.UNAVAILABLE)
            return result(Status.UNAVAILABLE, List.of(), Set.of());
        if (snapshot.availability() == ProductCatalogService.Availability.STALE)
            return result(Status.STALE, List.of(), Set.of());
        if (query.details().stream().anyMatch(detail -> detail != Detail.SUPPORT_FOLLOWUP && detail != Detail.DATE_RANGE))
            return result(Status.NEEDS_DETAILS, List.of(), query.details(),query.info());
        List<ProductFacts> verified = snapshot.facts().stream().filter(ProductQuality::eligible).toList();
        if(verified.isEmpty() && !snapshot.shorterPlans().isEmpty()) {
            Set<Detail> details=new HashSet<>(query.details());details.add(Detail.SHORTER_VALIDITY);
            return result(Status.NEEDS_DETAILS,snapshot.shorterPlans(),details,query.info());
        }
        return result(query.details().contains(Detail.DATE_RANGE) ? Status.NEEDS_DETAILS : verified.isEmpty() ? Status.NO_MATCHES : Status.MATCHES, verified, query.details(),query.info());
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
        boolean active,month,invalidDates,requiresDuration;
        Set<String> countries=Set.of();
        List<Integer> durations=List.of();
        ProductTravelDates.Range dates;
        String budgetText="";
    }
    private Query query(String question, List<LlmChatMessage> history) {
        String current = ProductCatalogService.normalize(question);
        var skuMatch = SKU.matcher(question);
        String sku = skuMatch.find() ? skuMatch.group().replaceFirst("(?i)^SKU\\s*[:=]?\\s*", "") : null;
        boolean mixed = SUPPORT.matcher(current).find() && PRODUCT.matcher(current).find()
                && Pattern.compile("recommend|advise|purchase|buy|available|list|tu van|danh sach|muon mua|cac goi|推荐|推薦|购买|購買|哪些").matcher(current).find();
        TripContext trip=new TripContext();boolean intent=false;
        List<String> turns=new ArrayList<>(history.stream().filter(item->"user".equals(item.role())).map(LlmChatMessage::content).toList());
        turns.add(question);
        // Replay only customer facts, never old assistant refusals or other conversations' summaries.
        for(String turn:turns) {
            String text=ProductCatalogService.normalize(turn);
            var dateInput=ProductTravelDates.parse(turn);
            String durationText=ProductCatalogService.normalize(dateInput.durationText());
            List<Integer> durations=durationValues(durationText);
            boolean month=MONTH.matcher(durationText).find();
            Set<String> destinations=countryCodes(turn);
            boolean support=SUPPORT.matcher(text).find();
            boolean sales=PRODUCT.matcher(text).find() && (SALES.matcher(text).find()||!durations.isEmpty()||month);
            boolean purchaseWithSupport=support && sales && Pattern.compile("recommend|advise|purchase|buy|available|list|tu van|muon mua|推荐|推薦|购买|購買|哪些").matcher(text).find();
            boolean followup=trip.active && (dateInput.mentioned()||!durations.isEmpty()||month||!destinations.isEmpty()
                    || BUDGET_MARKER.matcher(text).find()||SALES.matcher(text).find()
                    || Pattern.compile("more details|tell me more|chi tiet|详细|详情|英语|中文|越南语|answer in|tra loi bang").matcher(text).find());
            intent=(!support||purchaseWithSupport) && (sales||followup);
            if(!intent) {
                if(!text.matches("(?:ok|okay|好的|谢谢|cam on|duoc roi)[.!。 ]*"))trip=new TripContext();
                continue;
            }
            if(sales && !destinations.isEmpty() && !trip.countries.isEmpty() && !trip.countries.equals(destinations))trip=new TripContext();
            trip.active=true;
            trip.requiresDuration|=RECOMMEND.matcher(text).find()||month||dateInput.mentioned()||!durations.isEmpty();
            if(!destinations.isEmpty())trip.countries=destinations;
            if(!durations.isEmpty()) {
                trip.durations=durations;trip.dates=null;trip.month=false;trip.invalidDates=false;
            } else if(dateInput.mentioned()) {
                trip.durations=List.of();trip.dates=dateInput.range();trip.month=false;trip.invalidDates=dateInput.invalid();
            } else if(month) {
                trip.durations=List.of();trip.dates=null;trip.month=true;trip.invalidDates=false;
            }
            if(BUDGET_MARKER.matcher(text).find())trip.budgetText=text;
        }
        if(sku!=null) {
            // An exact identifier is a fresh lookup; never attach old trip or budget constraints.
            trip=new TripContext();trip.active=true;intent=true;
            trip.countries=countryCodes(question.substring(0,skuMatch.start())+" "+question.substring(skuMatch.end()));
            if(BUDGET_MARKER.matcher(current).find())trip.budgetText=current;
        }
        if (!intent) return new Query(false, Set.of(), null, null, null, Set.of(),null);
        Set<Detail> details = EnumSet.noneOf(Detail.class);
        if (mixed) details.add(Detail.SUPPORT_FOLLOWUP);
        Set<String> countries=trip.countries;
        if (countries.isEmpty() && sku == null) details.add(Detail.COUNTRY);
        List<Integer> durations=trip.durations;
        Integer days = durations.size() == 1 ? durations.getFirst() : null;
        if (durations.size() > 1) details.add(Detail.MULTIPLE_DURATIONS);
        if(trip.invalidDates)details.add(Detail.INVALID_DATES);
        if(trip.dates!=null) { days=trip.dates.minimumDays();details.add(Detail.DATE_RANGE); }
        else if (trip.month && days == null) details.add(Detail.CALENDAR_MONTH);
        else if (days == null && sku == null && trip.requiresDuration) details.add(Detail.DAYS);
        if (days != null && (days < 1 || days > 3650)) { details.add(Detail.DAYS); days = null; }
        ProductCatalogService.Budget budget = null;
        String budgetInput=trip.budgetText;
        var budgetMatch = BUDGET.matcher(budgetInput);
        if (BUDGET_MARKER.matcher(budgetInput).find()) {
            if (!budgetMatch.find()) details.add(Detail.BUDGET_CURRENCY);
            else {
                String prefix = budgetMatch.group(1), suffix = budgetMatch.group(4);
                String currency = suffix == null ? prefix : suffix;
                if ("dong".equals(currency) || "đ".equals(currency)) currency = "vnd";
                if (currency == null || !currency.matches("vnd|usd|eur|gbp|cny|jpy")
                        || (prefix != null && !prefix.equals(currency))) details.add(Detail.BUDGET_CURRENCY);
                else try {
                    String number = budgetMatch.group(2);
                    if (number.matches("\\d{1,3}(,\\d{3})+(\\.\\d{1,4})?")) number = number.replace(",", "");
                    else if (number.matches("\\d{1,3}(\\.\\d{3})+(,\\d{1,4})?")) number = number.replace(".", "").replace(',', '.');
                    else number = number.replace(',', '.');
                    BigDecimal amount = new BigDecimal(number);
                    String multiplier = budgetMatch.group(3);
                    if (multiplier != null) amount = amount.multiply(BigDecimal.valueOf(Set.of("trieu","million").contains(multiplier) ? 1_000_000 : 1000));
                    budget = new ProductCatalogService.Budget(amount, currency.toUpperCase(Locale.ROOT));
                } catch (NumberFormatException invalid) { details.add(Detail.BUDGET_CURRENCY); }
            }
        }
        return new Query(true, Set.copyOf(countries), days, budget, sku, Set.copyOf(details),trip.dates);
    }

    private static List<Integer> durationValues(String text) {
        List<Integer> result = new ArrayList<>();
        var matcher = DAYS.matcher(text);
        while (matcher.find()) { int days = Integer.parseInt(matcher.group(1)); if (!result.contains(days)) result.add(days); }
        var weeks = WEEKS.matcher(text);
        while (weeks.find()) result.add((weeks.group(1) == null ? 1 : Integer.parseInt(weeks.group(1))) * 7);
        if (text.contains("三十一天")) result.add(31);
        else if (text.contains("三十天")) result.add(30);
        return List.copyOf(new LinkedHashSet<>(result));
    }

    private Set<String> countryCodes(String text) {
        String normalized = ProductCatalogService.normalize(text);
        List<CountryMatch> matches = new ArrayList<>();
        COUNTRIES.forEach((name,code) -> {
            String left = name.codePointAt(0) < 128 ? "(?<![a-z])" : "";
            String right = name.codePointBefore(name.length()) < 128 ? "(?![a-z])" : "";
            var matcher = Pattern.compile(left + Pattern.quote(name) + right).matcher(normalized);
            while (matcher.find()) matches.add(new CountryMatch(matcher.start(), matcher.end(), code));
        });
        var codes = Pattern.compile("(?<![A-Za-z])[A-Z]{2}(?![A-Za-z])").matcher(text);
        Set<String> valid = Set.of(Locale.getISOCountries());
        while (codes.find()) if (!"AI".equals(codes.group()) && valid.contains(codes.group())
                && !("GB".equals(codes.group()) && text.substring(0,codes.start()).matches("(?s).*\\d\\s*$")))
            matches.add(new CountryMatch(codes.start(), codes.end(), codes.group()));
        matches.sort(Comparator.comparingInt((CountryMatch match) -> match.end() - match.start()).reversed());
        List<CountryMatch> accepted = new ArrayList<>();
        Set<String> result = new TreeSet<>();
        if(Pattern.compile("(?iu)(?<!\\p{L})(?:Mỹ|Hoa Kỳ)(?!\\p{L})").matcher(text).find())result.add("US");
        for (CountryMatch match : matches) if (accepted.stream().noneMatch(other -> match.start() < other.end() && other.start() < match.end())) {
            accepted.add(match); result.add(match.code());
        }
        return Collections.unmodifiableSet(result);
    }
    private static Map<String,String> countries() {
        Map<String,String> countries = new LinkedHashMap<>();
        for (String code : Locale.getISOCountries()) {
            Locale country = new Locale.Builder().setRegion(code).build();
            for (Locale language : List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"), Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE))
                countries.put(ProductCatalogService.normalize(country.getDisplayCountry(language)), code);
        }
        countries.putAll(Map.of("di nhat","JP","nhat ban","JP","han quoc","KR","trung quoc","CN","dai loan","TW",
                "thai lan","TH","hong kong","HK","viet nam","VN","vietnam","VN"));
        countries.put("台湾","TW"); countries.put("香港","HK"); countries.put("韩国","KR");
        countries.put("usa","US");
        return Map.copyOf(countries);
    }
}
