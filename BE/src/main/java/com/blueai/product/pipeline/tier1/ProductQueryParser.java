package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductConversationState;
import com.blueai.product.model.ProductDataRequirement;
import com.blueai.product.model.ProductSalesFlow;
import com.blueai.product.model.ProductSalesRequirements;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.rag.chat.service.LlmChatMessage;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import static com.blueai.product.pipeline.tier1.ProductIntentPatterns.*;

/**
 * Deterministic query parser and multi-turn trip state builder for {@link ProductAdvisor}.
 * Extracts SKU, destination countries, canonical regions, named bundles, durations, dates,
 * budgets, data requirements, and sales/support/browse intent without model calls.
 */
public final class ProductQueryParser {

    public record Query(
            boolean intent,
            Set<String> countries,
            Integer days,
            ProductCatalogService.Budget budget,
            String sku,
            Set<ProductAdvisor.Detail> details,
            ProductTravelDates.Range dates,
            ProductDataRequirement data,
            ProductConversationState continuation,
            List<String> comparisonSkus,
            boolean ordinalSelected,
            String region,
            String bundleQuery,
            boolean orderSelection,
            ProductSelection.Preference selectionPreference,
            ProductSelection.PriceChoice priceChoice
    ) {
        public Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
              String sku, Set<ProductAdvisor.Detail> details, ProductTravelDates.Range dates,
              ProductDataRequirement data, ProductConversationState continuation,
              List<String> comparisonSkus, boolean ordinalSelected, String region, String bundleQuery) {
            this(intent, countries, days, budget, sku, details, dates, data, continuation,
                    comparisonSkus, ordinalSelected, region, bundleQuery,
                    false, ProductSelection.Preference.NONE, null);
        }

        public Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
              String sku, Set<ProductAdvisor.Detail> details, ProductTravelDates.Range dates,
              ProductDataRequirement data, ProductConversationState continuation, List<String> comparisonSkus,
              boolean ordinalSelected, String region, String bundleQuery, boolean orderSelection,
              ProductSelection.Preference selectionPreference) {
            this(intent, countries, days, budget, sku, details, dates, data, continuation,
                    comparisonSkus, ordinalSelected, region, bundleQuery, orderSelection, selectionPreference, null);
        }

        public Query {
            selectionPreference = selectionPreference == null ? ProductSelection.Preference.NONE : selectionPreference;
        }

        public ProductAdvisor.RequestInfo info() {
            return new ProductAdvisor.RequestInfo(countries, days, dates);
        }
    }

    public static final class TripContext {
        public boolean active, month, invalidDates, requiresDuration, selectionInvalid, dataPending, durationAmbiguous, browseEnd;
        public Set<String> countries = Set.of();
        public List<Integer> durations = List.of();
        public ProductTravelDates.Range dates;
        public LocalDate departure, returnDate;
        public ProductBudgetInput.State budget = new ProductBudgetInput.State();
        public ProductDataRequirement data;
        public ProductSalesRequirements requirements = ProductSalesRequirements.empty();
        public ProductSalesFlow flow = ProductSalesFlow.advice();
        public String sku, region, bundleQuery;
        public Map<String, String> displayedQuoteSignatures = Map.of();

        public ProductConversationState save(List<String> displayed) {
            return !active ? null : new ProductConversationState(
                    1, countries, durations, month, requiresDuration, durationAmbiguous, invalidDates,
                    departure == null ? null : departure.toString(),
                    returnDate == null ? null : returnDate.toString(),
                    budget.amount == null ? null : budget.amount.toPlainString(),
                    budget.currency, budget.pending, data, dataPending, sku, selectionInvalid,
                    displayed, requirements, flow, region, bundleQuery, displayedQuoteSignatures
            );
        }

        public static TripContext load(ProductConversationState state) {
            TripContext trip = new TripContext();
            if (state == null || state.version() != 1) return trip;
            try {
                trip.active = true;
                trip.countries = state.countries();
                trip.durations = state.durations();
                trip.month = state.calendarMonth();
                trip.requiresDuration = state.requiresDuration();
                trip.flow = state.flow() == null ? ProductSalesFlow.advice() : state.flow();
                trip.requirements = state.requirements() == null ? ProductSalesRequirements.empty() : state.requirements();
                trip.durationAmbiguous = state.durationAmbiguous();
                trip.invalidDates = state.invalidDates();
                trip.departure = state.departureDate() == null ? null : LocalDate.parse(state.departureDate());
                trip.returnDate = state.returnDate() == null ? null : LocalDate.parse(state.returnDate());
                if (trip.departure != null && trip.returnDate != null && !trip.invalidDates) {
                    trip.dates = new ProductTravelDates.Range(trip.departure, trip.returnDate);
                    if (trip.dates.elapsedDays() < 0 || trip.dates.elapsedDays() > 3650) {
                        trip.dates = null;
                        trip.invalidDates = true;
                    }
                }
                trip.budget.amount = state.budgetAmount() == null ? null : new BigDecimal(state.budgetAmount());
                trip.budget.currency = state.budgetCurrency();
                trip.budget.pending = state.budgetPending();
                trip.data = state.data();
                trip.dataPending = state.dataPending();
                trip.sku = state.selectedSku();
                trip.selectionInvalid = state.selectionInvalid();
                trip.region = state.region();
                trip.bundleQuery = state.bundleQuery();
                trip.displayedQuoteSignatures = state.displayedQuoteSignatures();
                return trip;
            } catch (IllegalArgumentException | DateTimeException invalid) {
                return new TripContext();
            }
        }
    }


    private static final class ParseState {
        public TripContext trip;
        public boolean intent;
        public List<String> comparisonSkus = List.of();
        public List<String> displayedSkus;
        public boolean lastTurnWasOrdinal;
        public boolean orderSelection;
        public ProductSelection.Preference selectionPreference = ProductSelection.Preference.NONE;
        public ProductSelection.PriceChoice priceChoice;

        public ParseState(TripContext trip, List<String> displayedSkus) {
            this.trip = trip;
            this.displayedSkus = displayedSkus;
        }
    }

    public Query parse(String question, List<LlmChatMessage> history, ProductConversationState saved) {
        String current = ProductCatalogService.normalize(question);
        boolean transaction = TRANSACTION.matcher(current).find() && !NON_TRANSACTION_POLICY.matcher(current).find();
        boolean mixed = isSupportQuery(current) && (ProductCueFilter.hasProductCue(question, current) || isLangProduct(question, current))
                && MIXED_PURCHASE_ACTION.matcher(current).find();
        TripContext initialTrip = TripContext.load(saved);
        if (transaction) {
            return new Query(true, initialTrip.countries, null, null, null, Set.of(ProductAdvisor.Detail.TRANSACTION),
                    null, null, initialTrip.save(List.of()), List.of(), false, initialTrip.region, initialTrip.bundleQuery);
        }
        List<String> initialDisplayed = initialTrip.active ? saved.displayedSkus() : List.of();
        ParseState state = new ParseState(initialTrip, initialDisplayed);
        if (initialTrip.active && history != null && !history.isEmpty()) {
            for (int i = history.size() - 1; i >= 0; i--) {
                LlmChatMessage msg = history.get(i);
                if (msg != null && "assistant".equals(msg.role())) {
                    List<String> refreshed = ProductSelection.extractDisplayedSkus(msg.content(), initialDisplayed);
                    if (!refreshed.isEmpty() && (initialTrip.sku == null || refreshed.size() >= 2)) {
                        state.displayedSkus = refreshed;
                    }
                    break;
                }
            }
        }
        List<LlmChatMessage> turns = new ArrayList<>(initialTrip.active ? List.of() : history);
        turns.add(new LlmChatMessage("user", question));
        // Only customer turns update travel facts. Assistant rows provide SKU choice identity, never authoritative prices.
        for (LlmChatMessage message : turns) {
            if ("assistant".equals(message.role())) {
                if (state.trip.active && !state.lastTurnWasOrdinal) {
                    List<String> offered = ProductSelection.displayedSkus(message.content());
                    if (!offered.isEmpty()) state.displayedSkus = offered;
                }
                state.lastTurnWasOrdinal = false;
                continue;
            }
            if (!"user".equals(message.role())) continue;
            processUserTurn(message.content(), state);
        }
        if (!state.intent) {
            return new Query(false, Set.of(), null, null, null, Set.of(), null, null,
                    state.trip.save(state.displayedSkus), List.of(), false, null, null);
        }
        return buildQuery(current, state, mixed);
    }

    private void processUserTurn(String turn, ParseState state) {
        TripContext trip = state.trip;
        trip.browseEnd = false;
        state.orderSelection = false;
        state.selectionPreference = ProductSelection.Preference.NONE;
        state.priceChoice = null;
        if (com.blueai.rag.chat.locale.ReplyLanguagePolicy.isFrenchLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isRussianLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isThaiLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isGermanLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isItalianLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isHindiLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isLaoLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isKhmerLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.locale.ReplyLanguagePolicy.isArabicLanguageOnlyRequest(turn)) {
            state.intent = false;
            return;
        }
        String text = ProductCatalogService.normalize(turn);
        var dateInput = ProductTravelDates.parse(turn);
        String durationText = ProductQuantities.normalize(dateInput.durationText());
        boolean thaiDate = ThaiSalesInput.mentionsDate(turn);
        boolean nativeDate = HindiSalesInput.mentionsDate(turn) || LaoSalesInput.mentionsDate(turn)
                || KhmerSalesInput.mentionsDate(turn) || ArabicSalesInput.mentionsDate(turn);
        if ((thaiDate || nativeDate) && !dateInput.mentioned()) {
            dateInput = new ProductTravelDates.Input("", null, true, true, null, ProductTravelDates.Endpoint.UNSPECIFIED);
        }
        List<Integer> durations = (thaiDate || dateInput.invalid()) ? List.of() : durationValues(durationText);
        boolean durationAmbiguous = ProductQuantities.ambiguousDuration(durationText)
                || ThaiSalesInput.ambiguousDuration(dateInput.durationText())
                || HindiSalesInput.ambiguousDuration(dateInput.durationText())
                || LaoSalesInput.ambiguousDuration(dateInput.durationText())
                || KhmerSalesInput.ambiguousDuration(dateInput.durationText())
                || ArabicSalesInput.ambiguousDuration(dateInput.durationText());
        if (trip.active && trip.flow.awaiting() == ProductSalesFlow.Slot.DAYS && ProductSalesFlow.unclearDays(text)) {
            durationAmbiguous = true;
        }
        boolean month = MONTH.matcher(durationText).find()
                || Pattern.compile("\\b\\d{1,4}\\s+mois\\b").matcher(text).find();
        Integer ordinal = ProductSelection.ordinal(turn);
        var skuMatch = SKU.matcher(turn);
        String exactSku = skuMatch.find() ? skuMatch.group().replaceFirst("(?i)^SKU\\s*[:=]?\\s*", "") : null;
        ProductSelection.Preference preference = ProductSelection.preference(turn);
        ProductSelection.PriceChoice priceChoice = ProductSelection.priceChoice(turn);
        boolean orderSelected = ProductSelection.isOrderSelection(turn);
        var dataInput = ProductDataRequirement.parse(SKU.matcher(turn).replaceAll(" "));
        boolean browse = ProductSalesFlow.browse(text);
        boolean langProduct = isLangProduct(turn, text);
        boolean salesHint = browse || langProduct || (ProductCueFilter.hasProductCue(turn, text) && (ProductCueFilter.hasSalesCue(turn, text)
                || ProductSalesFlow.wantsAdvice(text) || ProductSalesFlow.availability(text)
                || !durations.isEmpty() || month || dataInput.mentioned()
                || preference != ProductSelection.Preference.NONE
                || extractCanonicalRegion(text) != null || extractNamedBundle(turn, text) != null));
        boolean countrySlot = trip.active && trip.countries.isEmpty()
                && trip.flow.mode() != ProductSalesFlow.Mode.BROWSE && trip.flow.candidateCountry() == null;
        var countries = ProductCountryMatcher.countryInput(turn, trip.active || salesHint, countrySlot);
        Set<String> destinations = countries.included();
        String candidate = destinations.isEmpty() ? ProductSalesFlow.taiwanCandidate(text, trip.active) : null;
        boolean confirming = trip.flow.candidateCountry() != null;
        String candidateBeforeReset = trip.flow.candidateCountry();
        boolean confirmed = confirming && ProductSalesFlow.yes(text);
        boolean denied = confirming && ProductSalesFlow.no(text);
        if (trip.active && (trip.flow.awaiting() == ProductSalesFlow.Slot.DAYS || confirming)
                && durations.isEmpty() && !dateInput.mentioned() && !month) {
            Integer bare = ProductSalesFlow.bareDays(Normalizer.normalize(text, Normalizer.Form.NFKC));
            if (bare != null) durations = List.of(bare);
        }
        boolean hadDisplayedSkusBeforeTurn = !state.displayedSkus.isEmpty();
        boolean comparing = COMPARE.matcher(text).find();
        boolean budgetInput = priceChoice == null && trip.budget.accepts(turn);
        boolean destinationChange = CHANGE_DESTINATION.matcher(text).find() && !ProductSalesFlow.quantityChange(turn);
        boolean requirementsInput = !ProductSalesRequirements.update(
                trip.requirements, turn, shouldCheckBudgetScope(trip, budgetInput, hadDisplayedSkusBeforeTurn))
                .equals(trip.requirements);
        boolean support = isSupportQuery(text);
        boolean next = trip.active && trip.flow.mode() == ProductSalesFlow.Mode.BROWSE && ProductSalesFlow.next(text);
        boolean misplacedNumber = trip.active && trip.flow.awaiting() == ProductSalesFlow.Slot.COUNTRY && ProductQuantities.foldRemainingNativeDigits(text).matches("[0-9０-９]{1,4}");
        String extractedBundle = (destinations.isEmpty() && exactSku == null && !comparing) ? extractNamedBundle(turn, text) : null;
        String extractedRegion = (destinations.isEmpty() && exactSku == null && !comparing && extractedBundle == null) ? extractCanonicalRegion(text) : null;
        boolean regionalOrNamedBundle = destinations.isEmpty() && exactSku == null
                && (extractedBundle != null || extractedRegion != null || REGIONAL_OR_NAMED_BUNDLE.matcher(text).find() || NAMED_BUNDLE.matcher(turn).find());
        boolean langAvailability = ThaiSalesInput.availability(text) || HindiSalesInput.availability(turn)
                || LaoSalesInput.availability(turn) || KhmerSalesInput.availability(turn) || ArabicSalesInput.availability(turn);
        boolean sales = (langProduct || ProductCueFilter.hasProductCue(turn, text)) && (ProductCueFilter.hasSalesCue(turn, text) || ProductSalesFlow.wantsAdvice(text)
                || ProductSalesFlow.availability(text) || langAvailability || langProduct && !destinations.isEmpty() || !durations.isEmpty() || month || dataInput.mentioned()
                || preference != ProductSelection.Preference.NONE
                || extractedBundle != null || extractedRegion != null);
        boolean purchaseWithSupport = support && sales && PURCHASE_WITH_SUPPORT_ACTION.matcher(text).find();
        boolean hasSelectionContext = trip.active && (trip.sku != null || !state.displayedSkus.isEmpty());
        boolean deicticOrBareClose = exactSku == null && ordinal == null && preference == ProductSelection.Preference.NONE
                && !comparing && orderSelected && priceChoice == null
                && (ProductSelection.isDeicticThisPlan(turn) || ProductSelection.isBareOrderClose(turn))
                && !dataInput.mentioned() && !budgetInput && !requirementsInput
                && durations.isEmpty() && !dateInput.mentioned() && !month && destinations.isEmpty() && !regionalOrNamedBundle;
        boolean followup = trip.active && (misplacedNumber || confirmed || denied || candidate != null || regionalOrNamedBundle || next
                || dateInput.mentioned() || !durations.isEmpty() || durationAmbiguous || month || !destinations.isEmpty()
                || !countries.excluded().isEmpty() || budgetInput || dataInput.mentioned() || requirementsInput || comparing
                || destinationChange || ProductCueFilter.hasSalesCue(turn, text) || FOLLOWUP_MORE_DETAILS.matcher(text).find()
                || RussianSalesInput.showListAgain(text) || ThaiSalesInput.asksToListAgain(text)
                || HindiSalesInput.asksToListAgain(turn) || LaoSalesInput.asksToListAgain(turn)
                || KhmerSalesInput.asksToListAgain(turn) || ArabicSalesInput.asksToListAgain(turn)
                || preference != ProductSelection.Preference.NONE
                || priceChoice != null || (deicticOrBareClose && hasSelectionContext));
        state.intent = (!support || purchaseWithSupport) && (sales || followup || browse || candidate != null
                || ordinal != null || exactSku != null || priceChoice != null
                || (trip.active && (ThaiSalesInput.destinationOnly(text) || HindiSalesInput.destinationOnly(turn)
                        || LaoSalesInput.destinationOnly(turn) || KhmerSalesInput.destinationOnly(turn)
                        || ArabicSalesInput.destinationOnly(turn)))
                || preference == ProductSelection.Preference.HIGHEST_PRICE);
        if (!state.intent) {
            if ((!support || trip.flow.awaiting() == ProductSalesFlow.Slot.NONE) && !ProductSalesFlow.acknowledgement(text)) {
                state.trip = new TripContext();
                state.displayedSkus = List.of();
            }
            state.lastTurnWasOrdinal = false;
            return;
        }
        boolean barePurchaseOpening = ProductSalesFlow.wantsAdvice(text) && (langProduct || ProductCueFilter.hasProductCue(turn, text))
                && !browse && !next && !comparing && ordinal == null && exactSku == null
                && preference == ProductSelection.Preference.NONE && !orderSelected
                && destinations.isEmpty() && countries.excluded().isEmpty() && candidate == null
                && !regionalOrNamedBundle && durations.isEmpty() && !durationAmbiguous && !month
                && !dateInput.mentioned() && !budgetInput && !dataInput.mentioned()
                && !requirementsInput && !destinationChange && !ProductSalesFlow.availability(text) && !langAvailability
                && !BARE_PURCHASE_EXCLUSION.matcher(text).find();
        boolean genericRegional = regionalOrNamedBundle && extractedRegion == null && extractedBundle == null
                && GENERIC_REGIONAL_PHRASE.matcher(text).find();
        if (comparing) {
            var codes = SKU.matcher(turn);
            List<String> requested = new ArrayList<>();
            while (codes.find() && requested.size() < 6) requested.add(codes.group().replaceFirst("(?i)^SKU\\s*[:=]?\\s*", ""));
            if (requested.size() >= 2) {
                state.comparisonSkus = List.copyOf(new LinkedHashSet<>(requested));
            } else {
                List<Integer> ordinals = ProductSelection.ordinals(turn);
                if (ordinals.size() >= 2) {
                    List<String> picked = new ArrayList<>();
                    for (int ord : ordinals) {
                        if (ord >= 1 && ord <= state.displayedSkus.size()) {
                            String sku = state.displayedSkus.get(ord - 1);
                            if (!picked.contains(sku)) picked.add(sku);
                        }
                    }
                    state.comparisonSkus = picked.size() >= 2 ? picked.stream().limit(6).toList() : List.of();
                } else {
                    List<String> explicit = ProductSelection.extractDisplayedSkus(turn, state.displayedSkus);
                    state.comparisonSkus = explicit.size() >= 2
                            ? explicit.stream().limit(6).toList()
                            : state.displayedSkus.stream().limit(2).toList();
                }
            }
            exactSku = null;
            trip.sku = null;
            trip.selectionInvalid = false;
            trip.region = null;
            trip.bundleQuery = null;
        } else if (exactSku != null && orderSelected && isQuoteCheckedLang(turn, text) && !state.displayedSkus.isEmpty()) {
            String requested = exactSku;
            trip.sku = state.displayedSkus.stream().filter(sku -> sku.equalsIgnoreCase(requested)).findFirst().orElse(null);
            trip.selectionInvalid = trip.sku == null;
            state.orderSelection = !trip.selectionInvalid;
        } else if (exactSku != null) {
            trip = new TripContext();
            state.trip = trip;
            state.displayedSkus = List.of();
            trip.sku = exactSku;
            state.orderSelection = orderSelected;
            destinations = ProductCountryMatcher.countryCodes(turn.substring(0, skuMatch.start()) + " " + turn.substring(skuMatch.end()));
        } else if (regionalOrNamedBundle && ordinal == null) {
            if (!genericRegional) {
                trip.countries = Set.of();
                trip.region = extractedRegion;
                trip.bundleQuery = boundedBundleQuery(extractedBundle);
            }
            trip.sku = null;
            trip.selectionInvalid = false;
            state.displayedSkus = List.of();
        } else if (barePurchaseOpening && trip.active && (trip.flow.awaiting() == ProductSalesFlow.Slot.NONE
                && (!trip.countries.isEmpty() || trip.region != null || trip.bundleQuery != null)
                || trip.countries.isEmpty() && (!trip.durations.isEmpty() || trip.region != null || trip.bundleQuery != null))) {
            trip = new TripContext();
            state.trip = trip;
            state.displayedSkus = List.of();
        } else if (sales && ordinal == null && !destinations.isEmpty() && !trip.countries.isEmpty() && !trip.countries.equals(destinations)) {
            trip = new TripContext();
            state.trip = trip;
            state.displayedSkus = List.of();
        }
        if (barePurchaseOpening) {
            trip.region = null;
            trip.bundleQuery = null;
        }
        if (browse) {
            Set<String> previous = trip.countries;
            String prevRegion = trip.region;
            String prevBundle = trip.bundleQuery;
            trip = new TripContext();
            state.trip = trip;
            trip.countries = previous;
            trip.region = prevRegion;
            trip.bundleQuery = prevBundle;
            state.displayedSkus = List.of();
        }
        trip.active = true;
        if (confirmed) {
            if (destinations.isEmpty()) destinations = Set.of(candidateBeforeReset);
            trip.flow = trip.flow.candidate(null);
        }
        if (denied) {
            trip.countries = Set.of();
            trip.region = null;
            trip.bundleQuery = null;
            trip.flow = trip.flow.candidate(null);
            state.displayedSkus = List.of();
        }
        if (!destinations.isEmpty()) {
            trip.flow = trip.flow.candidate(null);
            trip.region = null;
            trip.bundleQuery = null;
        } else if (candidate != null) {
            trip.flow = trip.flow.candidate(candidate);
            trip.region = null;
            trip.bundleQuery = null;
        }
        if (browse) {
            trip.flow = trip.flow.mode(ProductSalesFlow.Mode.BROWSE);
        } else if (next) {
            trip.browseEnd = !trip.flow.hasMore() || trip.flow.page() >= 100;
            if (!trip.browseEnd) trip.flow = trip.flow.page(trip.flow.page() + 1);
        } else if (sales || !durations.isEmpty() || month || dateInput.mentioned()
                || preference != ProductSelection.Preference.NONE || orderSelected) {
            trip.flow = trip.flow.mode((ProductSalesFlow.availability(text) || langAvailability) && durations.isEmpty() && !month && !dateInput.mentioned()
                    && preference == ProductSelection.Preference.NONE && !orderSelected
                    ? ProductSalesFlow.Mode.AVAILABILITY
                    : ProductSalesFlow.Mode.ADVICE);
        }
        boolean currentTurnAssertsCapability = ProductSalesRequirements.update(
                ProductSalesRequirements.empty(), turn, false).pending().contains(ProductSalesRequirements.Clarification.CAPABILITIES);
        trip.requirements = ProductSalesRequirements.update(
                trip.requirements, turn, shouldCheckBudgetScope(trip, budgetInput, hadDisplayedSkusBeforeTurn));
        if (!destinations.isEmpty()) {
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, false);
        } else if (destinationChange && !LANG_CHANGE_EXCLUSION.matcher(text).find()) {
            trip.countries = Set.of();
            trip.region = null;
            trip.bundleQuery = null;
            trip.sku = null;
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.DESTINATION, true);
        }
        boolean alternatives = destinations.size() > 1
                && (ALTERNATIVES_OR.matcher(text).find() || RussianSalesInput.alternatives(text)
                || SpanishSalesInput.alternatives(turn, text)
                || PortugueseSalesInput.alternatives(turn, text)
                || GermanSalesInput.alternatives(turn, text)
                || ItalianSalesInput.alternatives(turn, text));
        if (alternatives) trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.ALTERNATIVES, true);
        else if (destinations.size() == 1) trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.ALTERNATIVES, false);

        durations = updateItineraryLegs(turn, trip, durations, durationAmbiguous, dateInput, genericRegional);

        if (exactSku == null) trip.requiresDuration = trip.flow.mode() == ProductSalesFlow.Mode.ADVICE;
        if (!destinations.isEmpty()) {
            trip.countries = destinations;
        } else if (!countries.excluded().isEmpty()) {
            Set<String> remaining = new TreeSet<>(trip.countries);
            remaining.removeAll(countries.excluded());
            trip.countries = Set.copyOf(remaining);
        }
        if (exactSku == null) {
            updateDurationsAndDates(trip, text, durations, durationAmbiguous, dateInput, month,
                    budgetInput, dataInput.mentioned(), !destinations.isEmpty(), ordinal, state);
        }
        if (priceChoice == null && trip.budget.accepts(turn)) trip.budget.apply(turn);
        if (dataInput.mentioned()) {
            trip.data = dataInput.remove() ? null : dataInput.requirement();
            trip.dataPending = dataInput.ambiguous();
        }
        if (ordinal != null && exactSku == null && !comparing) {
            trip.selectionInvalid = ordinal < 1 || ordinal > state.displayedSkus.size();
            trip.sku = trip.selectionInvalid ? null : state.displayedSkus.get(ordinal - 1);
            state.orderSelection = !trip.selectionInvalid && orderSelected;
        } else if (preference != ProductSelection.Preference.NONE && exactSku == null && !comparing) {
            trip.sku = null;
            trip.selectionInvalid = false;
            state.selectionPreference = preference;
            state.orderSelection = orderSelected;
        } else if (deicticOrBareClose && hasSelectionContext) {
            if (trip.sku != null) {
                trip.selectionInvalid = false;
                state.orderSelection = true;
            } else if (state.displayedSkus.size() == 1) {
                trip.sku = state.displayedSkus.getFirst();
                trip.selectionInvalid = false;
                state.orderSelection = true;
            } else if (state.displayedSkus.size() > 1) {
                trip.selectionInvalid = true;
                state.orderSelection = false;
            }
        }
        if (!comparing && (priceChoice != null || preference == ProductSelection.Preference.HIGHEST_PRICE)) {
            state.priceChoice = priceChoice;
            state.selectionPreference = preference;
            state.orderSelection = orderSelected && !trip.selectionInvalid;
        }
        if (state.orderSelection && isQuoteCheckedLang(turn, text) && priceChoice == null
                && preference == ProductSelection.Preference.NONE
                && !(exactSku != null && state.displayedSkus.isEmpty())
                && (trip.sku == null || !trip.displayedQuoteSignatures.containsKey(trip.sku))) {
            trip.sku = null;
            trip.selectionInvalid = true;
            state.orderSelection = false;
        }
        if (state.orderSelection && !trip.selectionInvalid && !currentTurnAssertsCapability
                && trip.requirements.pending().contains(ProductSalesRequirements.Clarification.CAPABILITIES)) {
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.CAPABILITIES, false);
        }
        state.lastTurnWasOrdinal = ordinal != null && exactSku == null && !comparing;
    }

    private static List<Integer> updateItineraryLegs(String turn, TripContext trip, List<Integer> durations,
                                                     boolean durationAmbiguous, ProductTravelDates.Input dateInput,
                                                     boolean genericRegionalFollowup) {
        List<ProductSalesRequirements.TravelLeg> legs = new ArrayList<>();
        for (String leg : LEG_SPLIT.split(turn)) {
            Set<String> places = ProductCountryMatcher.countryInput(leg).included();
            List<Integer> lengths = durationValues(ProductQuantities.normalize(leg));
            if (!places.isEmpty() && lengths.size() == 1 && lengths.getFirst() > 0 && lengths.getFirst() <= 3650) {
                legs.add(new ProductSalesRequirements.TravelLeg(places, lengths.getFirst()));
            }
        }
        if (legs.size() > 1) {
            trip.requirements = trip.requirements.withLegs(legs.stream().limit(8).toList());
            if (!durationAmbiguous && !dateInput.mentioned()) {
                int legTotal = legs.stream().mapToInt(ProductSalesRequirements.TravelLeg::days).sum();
                if (legTotal > 0 && legTotal <= 3650) {
                    return List.of(legTotal);
                }
            }
            return durations;
        }
        int existingSum = trip.requirements.legs().stream().mapToInt(ProductSalesRequirements.TravelLeg::days).sum();
        if (!trip.requirements.pending().contains(ProductSalesRequirements.Clarification.ITINERARY)
                || durations.size() == 1 && durations.getFirst() >= existingSum
                || dateInput.range() != null && dateInput.range().minimumDays() >= existingSum
                || genericRegionalFollowup && trip.durations.size() == 1 && trip.durations.getFirst() >= existingSum) {
            trip.requirements = trip.requirements.pending(ProductSalesRequirements.Clarification.ITINERARY, false);
        }
        return durations;
    }

    private static void updateDurationsAndDates(TripContext trip, String text, List<Integer> durations, boolean durationAmbiguous,
                                                ProductTravelDates.Input dateInput, boolean month, boolean budgetInput,
                                                boolean dataMentioned, boolean hasDestinations, Integer ordinal, ParseState state) {
        if (durationAmbiguous) {
            trip.durations = List.of();
            trip.durationAmbiguous = true;
            trip.dates = null;
            trip.departure = null;
            trip.returnDate = null;
            trip.month = false;
            trip.invalidDates = false;
        } else if (!durations.isEmpty()) {
            trip.durations = durations;
            trip.dates = null;
            trip.departure = null;
            trip.returnDate = null;
            trip.month = false;
            trip.invalidDates = false;
            trip.durationAmbiguous = false;
        } else if (dateInput.mentioned()) {
            trip.durations = List.of();
            trip.month = false;
            trip.invalidDates = dateInput.invalid();
            trip.durationAmbiguous = false;
            if (dateInput.range() != null) {
                trip.departure = dateInput.range().start();
                trip.returnDate = dateInput.range().end();
            } else if (dateInput.single() != null && dateInput.endpoint() == ProductTravelDates.Endpoint.DEPARTURE) {
                trip.departure = dateInput.single();
            } else if (dateInput.single() != null && dateInput.endpoint() == ProductTravelDates.Endpoint.RETURN) {
                trip.returnDate = dateInput.single();
            } else if (dateInput.single() != null && trip.departure != null && trip.returnDate == null) {
                trip.returnDate = dateInput.single();
                trip.invalidDates = false;
            } else if (dateInput.single() != null && trip.returnDate != null && trip.departure == null) {
                trip.departure = dateInput.single();
                trip.invalidDates = false;
            } else {
                trip.departure = null;
                trip.returnDate = null;
            }
            trip.dates = null;
            if (!trip.invalidDates && trip.departure != null && trip.returnDate != null) {
                var range = new ProductTravelDates.Range(trip.departure, trip.returnDate);
                if (range.elapsedDays() < 0 || range.elapsedDays() > 3650) trip.invalidDates = true;
                else trip.dates = range;
            }
        } else if (month) {
            trip.durations = List.of();
            trip.dates = null;
            trip.departure = null;
            trip.returnDate = null;
            trip.month = true;
            trip.invalidDates = false;
            trip.durationAmbiguous = false;
        }
        if (!durations.isEmpty() || dateInput.mentioned() || month || budgetInput || dataMentioned || hasDestinations) {
            trip.sku = null;
            trip.selectionInvalid = false;
            if (ordinal == null) state.displayedSkus = List.of();
        }
        if (ordinal == null && (SHOW_LIST_AGAIN.matcher(text).find() || RussianSalesInput.showListAgain(text) || ThaiSalesInput.asksToListAgain(text)
                || HindiSalesInput.asksToListAgain(text) || LaoSalesInput.asksToListAgain(text)
                || KhmerSalesInput.asksToListAgain(text) || ArabicSalesInput.asksToListAgain(text))) {
            trip.sku = null;
            trip.selectionInvalid = false;
            state.displayedSkus = List.of();
        }
    }

    private static Query buildQuery(String current, ParseState state, boolean mixed) {
        TripContext trip = state.trip;
        Set<ProductAdvisor.Detail> details = EnumSet.noneOf(ProductAdvisor.Detail.class);
        if (mixed) details.add(ProductAdvisor.Detail.SUPPORT_FOLLOWUP);
        Set<String> countries = trip.countries;
        boolean hasRegionOrBundle = trip.region != null || trip.bundleQuery != null;
        if (countries.isEmpty() && !hasRegionOrBundle && trip.sku == null && trip.flow.mode() != ProductSalesFlow.Mode.BROWSE) {
            details.add(ProductAdvisor.Detail.COUNTRY);
        }
        if (trip.flow.candidateCountry() != null) {
            details.remove(ProductAdvisor.Detail.COUNTRY);
            details.add(ProductAdvisor.Detail.CONFIRM_COUNTRY);
            trip.flow = trip.flow.awaiting(ProductSalesFlow.Slot.CONFIRM_COUNTRY);
        }
        List<Integer> durations = trip.durations;
        Integer days = durations.size() == 1 ? durations.getFirst() : null;
        if (durations.size() > 1 || trip.durationAmbiguous) details.add(ProductAdvisor.Detail.MULTIPLE_DURATIONS);
        if (trip.invalidDates) details.add(ProductAdvisor.Detail.INVALID_DATES);
        if (trip.dates != null) {
            days = trip.dates.minimumDays();
            details.add(ProductAdvisor.Detail.DATE_RANGE);
        } else if (!trip.invalidDates && trip.departure != null) {
            details.add(ProductAdvisor.Detail.RETURN_DATE);
        } else if (!trip.invalidDates && trip.returnDate != null) {
            details.add(ProductAdvisor.Detail.DEPARTURE_DATE);
        } else if (trip.month && days == null) {
            details.add(ProductAdvisor.Detail.CALENDAR_MONTH);
        } else if (days == null && trip.sku == null
                && (trip.flow.mode() == ProductSalesFlow.Mode.ADVICE || (trip.flow.mode() == ProductSalesFlow.Mode.AVAILABILITY && countries.isEmpty() && hasRegionOrBundle))) {
            details.add(ProductAdvisor.Detail.DAYS);
        }
        if (days != null && (days < 1 || days > 3650)) {
            details.add(ProductAdvisor.Detail.DAYS);
            days = null;
        }
        if (trip.budget.pending) details.add(ProductAdvisor.Detail.BUDGET_CURRENCY);
        if (trip.selectionInvalid) details.add(ProductAdvisor.Detail.SELECTION);
        if (trip.dataPending) details.add(ProductAdvisor.Detail.DATA_REQUIREMENT);
        for (var pending : trip.requirements.pending()) {
            details.add(switch (pending) {
                case DESTINATION -> ProductAdvisor.Detail.DESTINATION_CHANGE;
                case ITINERARY -> ProductAdvisor.Detail.ITINERARY;
                case ALTERNATIVES -> ProductAdvisor.Detail.ALTERNATIVES;
                case CAPABILITIES -> ProductAdvisor.Detail.CAPABILITIES;
                case BUDGET_SCOPE -> ProductAdvisor.Detail.BUDGET_SCOPE;
                case QUANTITY -> ProductAdvisor.Detail.QUANTITY;
            });
        }
        if (COMPARE.matcher(current).find()) details.add(ProductAdvisor.Detail.COMPARISON);
        if (!state.comparisonSkus.isEmpty()) details.remove(ProductAdvisor.Detail.DAYS);
        if (trip.flow.mode() == ProductSalesFlow.Mode.BROWSE && trip.sku == null && !details.contains(ProductAdvisor.Detail.COMPARISON)) {
            details.add(ProductAdvisor.Detail.BROWSE);
        }
        if (trip.browseEnd) details.add(ProductAdvisor.Detail.BROWSE_END);
        if (trip.flow.mode() == ProductSalesFlow.Mode.AVAILABILITY && days == null && trip.sku == null && !countries.isEmpty()) {
            details.add(ProductAdvisor.Detail.COUNTRY_AVAILABLE);
        }
        boolean hasMissingDetailSlots = details.stream()
                .anyMatch(d -> d != ProductAdvisor.Detail.SUPPORT_FOLLOWUP);
        if (state.orderSelection && !trip.selectionInvalid && !hasMissingDetailSlots) {
            details.add(ProductAdvisor.Detail.ORDER_SELECTION);
        }
        if (!details.contains(ProductAdvisor.Detail.CONFIRM_COUNTRY)) {
            trip.flow = trip.flow.awaiting(
                    details.contains(ProductAdvisor.Detail.COUNTRY) || details.contains(ProductAdvisor.Detail.DESTINATION_CHANGE)
                            ? ProductSalesFlow.Slot.COUNTRY
                            : details.contains(ProductAdvisor.Detail.DAYS) || details.contains(ProductAdvisor.Detail.CALENDAR_MONTH) || details.contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS)
                                    ? ProductSalesFlow.Slot.DAYS
                                    : ProductSalesFlow.Slot.NONE
            );
        }
        return new Query(
                true, Set.copyOf(countries), days, trip.requirements.perUnit(trip.budget.value()),
                trip.sku, Set.copyOf(details), trip.dates, trip.data, trip.save(state.displayedSkus),
                state.comparisonSkus, state.lastTurnWasOrdinal, trip.region, trip.bundleQuery,
                state.orderSelection, state.selectionPreference, state.priceChoice
        );
    }

    private static boolean isLangProduct(String rawTurn, String normalizedText) {
        return ThaiSalesInput.isProduct(normalizedText)
                || HindiSalesInput.isProduct(rawTurn)
                || LaoSalesInput.isProduct(rawTurn)
                || KhmerSalesInput.isProduct(rawTurn)
                || ArabicSalesInput.isProduct(rawTurn);
    }

    private static boolean isQuoteCheckedLang(String rawTurn, String normalizedText) {
        return ThaiSalesInput.enabled(normalizedText)
                || HindiSalesInput.enabled(rawTurn)
                || LaoSalesInput.enabled(rawTurn)
                || KhmerSalesInput.enabled(rawTurn)
                || ArabicSalesInput.enabled(rawTurn);
    }

    private static boolean shouldCheckBudgetScope(
            TripContext trip, boolean budgetInput, boolean hadDisplayedSkusBeforeTurn) {
        if (budgetInput || trip.budget.pending) return true;
        if (trip.budget.amount == null) return false;
        return trip.requirements.pending().contains(ProductSalesRequirements.Clarification.BUDGET_SCOPE)
                || trip.requirements.quantity() == null
                || !hadDisplayedSkusBeforeTurn;
    }

    public static boolean isSupportQuery(String normalizedText) {
        return ThaiSalesInput.support(normalizedText) || RussianSalesInput.isSupport(normalizedText)
                || HindiSalesInput.support(normalizedText) || LaoSalesInput.support(normalizedText)
                || KhmerSalesInput.support(normalizedText) || ArabicSalesInput.support(normalizedText)
                || SUPPORT.matcher(normalizedText).find();
    }

    public static String boundedBundleQuery(String bundleQuery) {
        if (bundleQuery == null || bundleQuery.isBlank()) return null;
        String trimmed = bundleQuery.strip();
        return trimmed.length() <= 64 ? trimmed : trimmed.substring(0, 64).strip();
    }

    private static String extractCanonicalRegion(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) return null;
        String russianRegion = RussianSalesInput.region(normalizedText);
        if (russianRegion != null) return russianRegion;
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

    private static List<Integer> durationValues(String text) {
        List<Integer> result = new ArrayList<>();
        text = text.replaceAll("(?:1日(?:あたり|当たり|につき)?|毎日)\\s*\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)", " ");
        var matcher = DAYS.matcher(text);
        while (matcher.find()) {
            int days = Integer.parseInt(matcher.group(1));
            if (!result.contains(days)) result.add(days);
        }
        var weeks = WEEKS.matcher(text);
        while (weeks.find()) result.add((weeks.group(1) == null ? 1 : Integer.parseInt(weeks.group(1))) * 7);
        if (text.contains("三十一天")) result.add(31);
        else if (text.contains("三十天")) result.add(30);
        return List.copyOf(new LinkedHashSet<>(result));
    }
}
