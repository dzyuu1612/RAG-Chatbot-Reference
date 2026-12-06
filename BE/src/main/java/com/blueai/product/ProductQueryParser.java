package com.blueai.product;

import com.blueai.rag.chat.service.LlmChatMessage;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic query parser and multi-turn trip state builder for {@link ProductAdvisor}.
 * Extracts SKU, destination countries, canonical regions, named bundles, durations, dates,
 * budgets, data requirements, and sales/support/browse intent without model calls.
 */
final class ProductQueryParser {

    record Query(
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
        Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
              String sku, Set<ProductAdvisor.Detail> details, ProductTravelDates.Range dates,
              ProductDataRequirement data, ProductConversationState continuation,
              List<String> comparisonSkus, boolean ordinalSelected, String region, String bundleQuery) {
            this(intent, countries, days, budget, sku, details, dates, data, continuation,
                    comparisonSkus, ordinalSelected, region, bundleQuery,
                    false, ProductSelection.Preference.NONE, null);
        }

        Query(boolean intent, Set<String> countries, Integer days, ProductCatalogService.Budget budget,
              String sku, Set<ProductAdvisor.Detail> details, ProductTravelDates.Range dates,
              ProductDataRequirement data, ProductConversationState continuation, List<String> comparisonSkus,
              boolean ordinalSelected, String region, String bundleQuery, boolean orderSelection,
              ProductSelection.Preference selectionPreference) {
            this(intent, countries, days, budget, sku, details, dates, data, continuation,
                    comparisonSkus, ordinalSelected, region, bundleQuery, orderSelection, selectionPreference, null);
        }

        Query {
            selectionPreference = selectionPreference == null ? ProductSelection.Preference.NONE : selectionPreference;
        }

        ProductAdvisor.RequestInfo info() {
            return new ProductAdvisor.RequestInfo(countries, days, dates);
        }
    }

    static final class TripContext {
        boolean active, month, invalidDates, requiresDuration, selectionInvalid, dataPending, durationAmbiguous, browseEnd;
        Set<String> countries = Set.of();
        List<Integer> durations = List.of();
        ProductTravelDates.Range dates;
        LocalDate departure, returnDate;
        ProductBudgetInput.State budget = new ProductBudgetInput.State();
        ProductDataRequirement data;
        ProductSalesRequirements requirements = ProductSalesRequirements.empty();
        ProductSalesFlow flow = ProductSalesFlow.advice();
        String sku, region, bundleQuery;
        Map<String, String> displayedQuoteSignatures = Map.of();

        ProductConversationState save(List<String> displayed) {
            return !active ? null : new ProductConversationState(
                    1, countries, durations, month, requiresDuration, durationAmbiguous, invalidDates,
                    departure == null ? null : departure.toString(),
                    returnDate == null ? null : returnDate.toString(),
                    budget.amount == null ? null : budget.amount.toPlainString(),
                    budget.currency, budget.pending, data, dataPending, sku, selectionInvalid,
                    displayed, requirements, flow, region, bundleQuery, displayedQuoteSignatures
            );
        }

        static TripContext load(ProductConversationState state) {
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

    private static final Pattern SKU = Pattern.compile("(?i)(?<![a-z0-9])(?:(?:SKU\\s*[:=]?\\s*)?BLU-ESIM-[a-z0-9 ._-]{1,140}-[a-f0-9]{8}(?![a-z0-9])|SKU\\s*[:=]?\\s*[a-z0-9][a-z0-9_-]{1,159}|[a-z][a-z0-9]{1,31}(?=[a-z0-9-]*\\d)(?:-[a-z0-9]{1,32}){1,6}(?![a-z0-9-]))");
    private static final Pattern COMPARE = Pattern.compile("so sanh|\\b(?:khac gi|khac nhau|so voi|hon gi|compare|compar(?:er|ez|ons|aison|ar|a|emos|acion|acao)|vergleichen|vergleiche|vergleich|confront(?:a|are|o|iamo|azione)|paragon(?:a|are))\\b|比较|比較|비교|比べ|сравн(?:ить|и|ите|ение)|เปรียบเทียบ|เทียบ(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|ให้หน่อย)?|तुलना|ປຽບທຽບ|ທຽບ|ប្រៀបធៀប|قارن|مقارن[ةه]");
    private static final Pattern CHANGE_DESTINATION = Pattern.compile("doi sang|chuyen (?:sang|diem den)|thay diem den|change (?:my )?(?:destination|country)|(?:switch|change|instead) to|\\b(?:changer|changez|modifier|modifiez)\\s+(?:de\\s+|la\\s+|ma\\s+)?(?:destination|pays)\\b|\\b(?:changer|passer|opter)\\s+pour\\b|\\b(?:cambiar|cambia|cambie)\\s+(?:de\\s+|el\\s+|mi\\s+)?(?:destino|pais)\\b|\\bcambio\\s+(?:de\\s+)?(?:destino|pais)\\b|\\ben\\s+(?:lugar|vez)\\s+de\\s+eso\\s+(?:a|para)\\b|\\b(?:mudar|muda|mude|alterar|altera|altere|trocar|troca|troque)\\s+(?:de\\s+|o\\s+|meu\\s+)?(?:destino|pais)\\b|\\bmudanca\\s+(?:de\\s+)?(?:destino|pais)\\b|\\bem\\s+(?:vez|lugar)\\s+disso\\s+(?:a|para)\\b|\\b(?:anderes\\s+land|anderes\\s+reiseziel|(?:das\\s+)?(?:land|reiseziel)\\s+(?:andern|aendern|wechseln)|wechseln\\s+zu|stattdessen\\s+nach)\\b|\\b(?:cambi(?:a|are)|modific(?:a|are))\\s+(?:la\\s+|il\\s+|mia\\s+|mio\\s+)?(?:destinazione|paese|meta)\\b|\\bcambio\\s+(?:di\\s+)?(?:destinazione|paese)\\b|\\bpassa(?:re)?\\s+a\\b|\\binvece\\s+(?:in|a|per)\\b|改去|改到|換成去|改成去|换到|換到|목적지.*변경|行き先.*変更|渡航先.*変更|目的地.*変更|に変更|へ変更|(?:сменить|поменять|изменить)\\s+(?:страну|направление)|другую страну|вместо этого\\s+(?:в|во|на)|เปลี่ยน(?:ประเทศ|ปลายทาง|จุดหมาย)|ไป(?:ประเทศ)?อื่น|เปลี่ยนเป็น|(?:गंतव्य|देश)\\s*बदल(?:ें|ना)|दूसरा\\s*देश|ປ່ຽນ(?:ປະເທດ|ປາຍທາງ)|(?:ប្តូរ|ប្ដូរ)(?:ប្រទេស|គោលដៅ)|(?:تغيير|غير|بدل|تبديل)\\s*(?:الوجه[ةه]|البلد|الدول[ةه])");
    private static final Pattern DAYS = Pattern.compile("(?<![\\d.\\-])(\\d{1,4})\\s*(?:(?:ngay|days?)(?![a-z])|d(?![a-z0-9\\-'])|天|日|일(?!본)|날)");
    private static final Pattern WEEKS = Pattern.compile("(?<![\\d.\\-])(?:(\\d{1,3})\\s*(?:weeks?\\b|tuan\\b|주(?:일)?|(?:个|個)?(?:周|週|星期))|\\b(?:one|a)\\s+week\\b|\\bmot\\s+tuan\\b|一(?:个|個)?(?:周|週|星期))(?![a-z\\d半])");
    private static final Pattern MONTH = Pattern.compile("(?:\\b(?:one|a|\\d{1,4})\\s+(?:calendar\\s+)?months?\\b|\\b(?:mot|1)\\s*thang\\b|(?:一个|一個|一|1)[个個]?月|(?:한|1)\\s*(?:달|개월)|1\\s*(?:か月|ヶ月|カ月))");
    private static final Pattern SUPPORT = Pattern.compile("\\b(?:install(?:ation)?|activate|activation|troubleshoot(?:ing)?|activation|refund|qr|signal|error|setup|installer|activer|depanner|remboursement|panne|erreur|instalar|instalacion|instalacao|activar|activacion|ativar|ativacao|configurar|configuracion|configuracao|ajustes|definicoes|itinerancia|roaming|solucionar|resolver|reembolso|devolucion|devolucao|installieren|installation|aktivieren|aktivierung|einrichten|einrichtung|datenroaming|ruckerstattung|rueckerstattung|erstattung|fehler|installa(?:re|zione)|attiva(?:re|zione)|configura(?:re|zione)|impostazioni|rimborso|errore)\\b|\\b(?:sin\\s+(?:senal|red|conexion|datos)|no\\s+(?:funciona|conecta|tengo\\s+(?:senal|conexion|red))|sem\\s+(?:sinal|rede|ligacao|conexao|dados)|nao\\s+(?:funciona|conecta|liga|tenho\\s+(?:sinal|ligacao|conexao|rede))|kein\\s+(?:netz|signal|empfang)|funktioniert\\s+nicht|senza\\s+(?:segnale|rete|connessione|dati)|non\\s+(?:funziona|si\\s+connette|ho\\s+(?:segnale|rete|connessione))|qr[- ]?code(?:\\s+scannen)?|eid\\s+(?:prufen|pruefen|anzeigen)|codice\\s+qr|scansiona(?:re)?\\s+(?:il\\s+)?(?:codice\\s+)?qr|controlla(?:re)?\\s+(?:l['’]?\\s*)?eid|codigo\\s+qr|escanear\\s+(?:el\\s+)?qr|ler\\s+(?:o\\s+)?qr|digitalizar\\s+(?:o\\s+)?qr|bloqueo\\s+(?:de\\s+)?(?:operador|red|sim)|bloqueio\\s+(?:de\\s+)?(?:operador|rede|sim)|blocco\\s+(?:operatore|sim|rete)|sim[- ]?lock|netlock)\\b|\\b(?:comprobar|verificar|confirmar|revisar|ver|prufen|pruefen|verifica(?:re)?|controlla(?:re)?|conferma(?:re)?)\\s+(?:si\\s+|se\\s+|ob\\s+)?(?:mi\\s+|o\\s+|meu\\s+|mein\\s+|il\\s+mio\\s+)?(?:telefono|telemovel|celular|cellulare|movil|dispositivo|aparelho|handy|gerat|geraet|compatibilidad(?:e)?|compatibilita|kompatibilitat|kompatibilitaet|eid)\\b|\\b(?:mi\\s+|o\\s+meu\\s+|meu\\s+|mein\\s+|il\\s+mio\\s+)?(?:iphone|telefono|telemovel|celular|cellulare|movil|dispositivo|aparelho|handy|gerat|geraet)\\s+(?:es\\s+compatible|e\\s+compativel|e\\s+compatibile|ist\\s+kompatibel|ist\\s+gesperrt|e\\s+bloccato|esta\\s+(?:bloqueado|liberado|desbloqueado)|admite\\s+esim|soporta\\s+esim|suporta\\s+esim|supporta\\s+esim|aceita\\s+esim|unterstutzt\\s+esim|unterstuetzt\\s+esim)\\b|\\b(?:kompatibel|kompatibilitat|kompatibilitaet|compatibil[ei]|compatibilita)\\b|cai dat|kich hoat|khong hoat dong|khong ket noi|mat song|hoan tien|check\\s*(?:thiet bi|may|dien thoai|iphone|samsung|eid|lock|unlock)|kiem tra\\s*(?:thiet bi|may|dien thoai|iphone|samsung|tuong thich|esim|eid|lock|unlock)|(?:thiet bi|may|dien thoai|iphone|samsung).{0,25}(?:co\\s+(?:ho tro|dung duoc|sai duoc|xai duoc|tuong thich)|dung duoc esim)|(?:iphone|dien thoai|may|thiet bi).{0,20}(?:\\block\\b|khoa mang|carrier[- ]?lock|sim[- ]?lock)|khoa mang|carrier[- ]?lock|sim[- ]?lock|(?:my )?(?:iphone|phone|device) is (?:carrier[- ]?|sim[- ]?)?locked|\\b(?:iphone|telephone|appareil)\\s+(?:est\\s+)?verrouill[eé]\\b|有锁|锁机|鎖機|鎖卡|電信鎖|有鎖|컨트리락|캐리어락|simロック|cach\\s*(?:kiem tra|check).{0,25}(?:thiet bi|may|esim|lock|unlock)|\\b(?:compatibilite|telephone (?:est )?compatible|telephone (?:est )?verrouille|pas de reseau|ne fonctionne pas)\\b|\\b(?:check\\s+(?:my\\s+)?(?:device|phone|compatibility|eid)|device\\s+compatibility|is\\s+my\\s+(?:phone|device)\\s+(?:compatible|unlocked|locked)|does\\s+my\\s+(?:phone|device)\\s+support\\s+esim|how\\s+to\\s+check\\s+(?:if\\s+)?(?:my\\s+)?(?:phone|device|esim))\\b|检查设备|检查手机|查询设备|设备兼容|是否支持esim|查看eid|檢查裝置|檢查手機|裝置相容|支援esim|相容性|기기\\s*(?:확인|호환)|단말기\\s*(?:확인|호환)|휴대폰\\s*(?:확인|호환)|esim\\s*지원\\s*(?:기기|여부|확인)|호환\\s*(?:기기|여부|확인)|端末\\s*(?:の)?(?:確認|互換)|機種\\s*(?:確認|対応)|対応機種|esim\\s*(?:対応確認|使えるか確認)|simロック確認|安装|安裝|激活|啟用|開通|故障|无法|無法|沒訊號|沒有信號|沒有訊號|無訊號|無法連線|連不上|没信号|退款|排查|设置|設定|설치|활성화|개통|환불|오류|고장|연결.*안|신호|로밍|문제|インストール|アクティベート|開通|接続でき|使えない|圏外|データローミング|返金|不具合");
    private static final Pattern REGIONAL_OR_NAMED_BUNDLE = Pattern.compile("\\b(?:apac(?:\\s+[a-z0-9]{1,4})?|asean|eu|europe|europa|asia|asien|southeast\\s+asia|sudeste\\s+asiatico|sudostasien|suedostasien|sud[- ]?est\\s+asiatico|north\\s+america|america\\s+(?:del|do)\\s+(?:norte|nord|sul|sur|sud)|nordamerika|nord\\s*america|south\\s+america|sudamerika|suedamerika|sud\\s*america|latin\\s+america|latinoamerica|america\\s+latina|middle\\s+east|oriente\\s+medio|medio\\s+oriente|naher\\s+osten|africa|afrika|oceania|ozeanien|global|globale|worldwide|weltweit|mundial|mondiale|tutto\\s+il\\s+mondo|internacional|internazionale|regional(?:es|is)?|multi[- ]?country|multi[- ]?region|multidestino|multipais|multi[- ]?pais|multipaese|multi[- ]?paese|piu\\s+paesi|mehrlander|mehrlaender|mehrere\\s+lander|mehrere\\s+laender|asie(?:\\s+du\\s+sud[- ]est)?|afrique|amerique\\s+du\\s+(?:nord|sud)|oceanie|mondial(?:e|es)?|multi[- ]?pays)\\b|chau\\s+(?:au|a|my|phi|dai duong)|dong\\s+nam\\s+a|bac\\s+my|nam\\s+my|trung\\s+dong|toan\\s+cau|lien\\s+(?:quoc|tuyen|vung)|khu\\s+vuc|goi\\s+chung|nhieu\\s+(?:nuoc|quoc\\s+gia)|亚太|欧洲|歐洲|亚洲|亞洲|东南亚|東南亞|北美|南美|中东|中東|非洲|大洋洲|全球|多国|多國|区域|區域|아태|유럽|아시아|동남아|북미|남미|중동|아프리카|오세아니아|글로벌|다국가|アジア太平洋|ヨーロッパ|欧州|アジア|東南アジア|北米|南米|中東|アフリカ|オセアニア|グローバル|周遊|複数国|мультистранов\\p{L}*|несколько\\s+стран|ยุโรป|เอเชีย(?:ตะวันออกเฉียงใต้|แปซิฟิก)?|อาเซียน|อเมริกา(?:เหนือ|ใต้)|แอฟริกา|โอเชียเนีย|ทั่วโลก|หลายประเทศ|ग्लोबल|विश्वव्यापी|एशिया|यूरोप|अफ\u093C्रीका|अफ्रीका|ओशिनिया|उत्तरी\\s*अमेरिका|दक्षिण\\s*अमेरिका|कई\\s*देश|मल्टी-?कंट्री|ທົ່ວໂລກ|ອາຊີ|ເອີຣົບ|ອາຟຣິກາ|ໂອເຊອານີ|ຫຼາຍປະເທດ|ទូទាំងពិភពលោក|អាស៊ី|អឺរ៉ុប|អាហ្វ្រិក|អូសេអានី|ប្រទេសច្រើន|عالمي[ةه]?|اوروبا|اسيا|افريقيا|اوقيانوسيا|عد[ةه]\\s*دول|متعدد[ةه]\\s*الدول");
    private static final Pattern GENERIC_REGIONAL_PHRASE = Pattern.compile("\\b(?:regional(?:es|is)?|multi[- ]?country|multi[- ]?region|multipais|multi[- ]?pais|multipaese|multi[- ]?paese|piu\\s+paesi|mehrlander|mehrlaender|mehrere\\s+lander|mehrere\\s+laender|multi[- ]?pays)\\b|lien\\s+(?:quoc|tuyen|vung)|khu\\s+vuc|goi\\s+chung|nhieu\\s+(?:nuoc|quoc\\s+gia)|多国|多國|区域|區域|다국가|周遊|複数国|мультистранов\\p{L}*|несколько\\s+стран|หลายประเทศ|कई\\s*देश|मल्टी-?कंट्री|ຫຼາຍປະເທດ|ប្រទេសច្រើន|عد[ةه]\\s*دول|متعدد[ةه]\\s*الدول");
    private static final Pattern NAMED_BUNDLE = Pattern.compile("\\b(?:gói|goi|package|plan|plano|paquete|pacote|forfait|tarif|paket|piano|pacchetto|tariffa|offerta)\\s+[A-Z]{2,}[A-Z0-9-]*\\s+[A-Z0-9]{1,4}\\b", Pattern.UNICODE_CASE);
    private static final Pattern EXPLICIT_APAC_BUNDLE = Pattern.compile("(?<![A-Za-z0-9])(APAC(?:\\s+|-)([A-Z0-9]{1,4}))(?![A-Za-z0-9-])");
    private static final Pattern HYPHEN_APAC_BUNDLE = Pattern.compile("(?<![a-z0-9])(apac-[a-z0-9]{1,4})(?![a-z0-9-])");
    private static final Pattern NAMED_BUNDLE_CODE = Pattern.compile("(?iu)(?<!\\p{L})(?:gói|goi|package|plan|plano|paquete|pacote|forfait|tarif|paket|piano|pacchetto|tariffa|offerta)\\s+((?-i:[A-Z]{2,}[A-Z0-9-]*(?:\\s+[A-Z0-9]{1,4})?|[A-Z][A-Za-z0-9-]+\\s+[A-Z0-9]{1,4}))(?![A-Za-z0-9-])");
    private static final Pattern TRAILING_UNIT_OR_DURATION = Pattern.compile("(?iu)^\\s*(?:\\d+(?:[.,]\\d+)?\\s*)?(?:ngày|ngay|days?|d[ií]as?|tage?n?|giorn[oi]|tuần|tuan|weeks?|semanas?|wochen?|settiman[ae]|tháng|thang|months?|m[eê]s(?:es)?|monate?n?|mes[ei]|gb|mb|tb|gigas?|megas?|gigabytes?|megabytes?|vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|reais?|franken|franchi|franco|sterlin[ae]|dollar[io]|दिन|हफ\u093C्त|हफ्त|सप्ताह|महीन|माह|जीबी|एमबी|टीबी|रुपये|रुपए|रुपया|ມື້|ວັນ|ອາທິດ|ເດືອນ|ກີບ|ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|ខែ|រៀល|يوم|ايام|اسبوع|اسابيع|شهر|اشهر|جيجا|ميجا|تيرا|ريال|درهم|دينار|جنيه)(?!\\p{L})");
    private static final Set<String> NON_BUNDLE_CODES = Set.of(
            "ESIM", "E-SIM", "SIM", "GB", "MB", "TB", "2G", "3G", "4G", "5G",
            "QR", "EID", "SMS", "FUP", "AI", "SKU", "EU", "APAC", "ASEAN",
            "VND", "USD", "EUR", "CHF", "BRL", "GBP", "CNY", "JPY", "KRW", "MXN",
            "INR", "LAK", "KHR", "SAR", "AED", "QAR", "KWD", "EGP", "MAD"
    );
    private static final List<Map.Entry<String, Pattern>> CANONICAL_REGIONS = List.of(
            Map.entry("North America", Pattern.compile("(?<![a-z])(?:north\\s+america|bac\\s+my|amerique\\s+du\\s+nord|america\\s+(?:del|do)\\s+(?:norte|nord)|norteamerica|nordamerika|nord\\s*america)(?![a-z])|北美洲|北美|북아메리카|북미|北アメリカ|北米|อเมริกาเหนือ|उत्तरी\\s*अमेरिका|उत्तर\\s*अमेरिका|ອາເມຣິກາເໜືອ|ອາເມລິກາເໜືອ|អាមេរិកខាងជើង|امريكا\\s*الشمالي[ةه]")),
            Map.entry("South America", Pattern.compile("(?<![a-z])(?:south\\s+america|nam\\s+my|amerique\\s+du\\s+sud|america\\s+(?:del|do)\\s+(?:sur|sul|sud)|sudamerica|suramerica|sudamerika|suedamerika|sud\\s*america)(?![a-z])|南美洲|南美|남아메리카|남미|南アメリカ|南米|อเมริกาใต้|दक्षिण\\s*अमेरिका|दक्षिणी\\s*अमेरिका|ອາເມຣິກາໃຕ້|ອາເມລິກາໃຕ້|អាមេរិកខាងត្បូង|امريكا\\s*الجنوبي[ةه]")),
            Map.entry("Global", Pattern.compile("(?<![a-z])(?:global|globale|worldwide|weltweit|toan\\s+cau|mondial(?:e|es)?|monde\\s+entier|mundial|internacional|internazionale|tutto\\s+il\\s+mondo|todo\\s+[eo]l?\\s*mundo)(?![a-z])|全球|글로벌|グローバル|ทั่วโลก|รอบโลก|โกลบอล|ग्लोबल|विश्वव्यापी|वैश्विक|ທົ່ວໂລກ|ໂລກ|ទូទាំងពិភពលោក|ពិភពលោក|عالمي[ةه]?|كل\\s*العالم|جميع\\s*دول\\s*العالم")),
            Map.entry("Asia", Pattern.compile("(?<![a-z])(?:southeast\\s+asia|se\\s+asia|dong\\s+nam\\s+a|chau\\s+a|asie(?:\\s+du\\s+sud[- ]est)?|sudeste\\s+asiatico|sudostasien|suedostasien|sud[- ]?est\\s+asiatico|asia|asien|asean|apac)(?![a-z])|东南亚|東南亞|亚洲|亞洲|亚太|亞太|동남아시아|동남아|아시아|아태|東南アジア|アジア太平洋|アジア|เอเชียตะวันออกเฉียงใต้|อาเซียน|เอเชียแปซิฟิก|เอเชีย|दक्षिण\\s*पूर्व\\s*एशिया|एशिया|ອາຊີຕາເວັນອອກສ່ຽງໃຕ້|ອາຊີ|ອາຊຽນ|អាស៊ីអាគ្នេយ៍|អាស៊ី|អាស៊ាន|اسيا|جنوب\\s*شرق\\s*اسيا")),
            Map.entry("Europe", Pattern.compile("(?<![a-z])(?:europe|europa|chau\\s+au|e\\.?u\\.?)(?![a-z])|欧洲|歐洲|유럽|ヨーロッパ|欧州|ยุโรป|यूरोप|ເອີຣົບ|ເອີລົບ|អឺរ៉ុប|اوروبا")),
            Map.entry("Africa", Pattern.compile("(?<![a-z])(?:africa|afrika|chau\\s+phi|afrique)(?![a-z])|非洲|아프리카|アフリカ|แอฟริกา|अफ\u093C्रीका|अफ्रीका|ອາຟຣິກາ|អាហ្វ្រិក|افريقيا")),
            Map.entry("Oceania", Pattern.compile("(?<![a-z])(?:oceania|ozeanien|chau\\s+dai\\s+duong|oceanie)(?![a-z])|大洋洲|오세아니아|オセアニア|โอเชียเนีย|ओशिनिया|ओशियानिया|ໂອເຊອານີ|អូសេអានី|اوقيانوسيا"))
    );
    private static final Pattern PRODUCT = Pattern.compile("esim|e-sim|\\b(?:sim|plans?|planos?|packages?|products?|produtos?|forfaits?|paquetes?|pacotes?|tarifas?|productos?|tarif(?:e|en)?|paket(?:e|en)?|angebot(?:e|en)?|optionen|pian[oi]|pacchett[oi]|tariff[ae]|offert[ae]|prodott[oi]|opzion[ei]|goi|san pham)\\b|(?<!\\p{L})(?:сим(?:ка|ку|ки|ке|кой)?|тариф(?:ы|а|ов|у|е)?|пакет(?:ы|а|ов|у|е)?)(?!\\p{L})|套餐|方案|網卡|上網卡|产品|產品|요금제|유심|이심|상품|패키지|플랜|プラン|商品|パッケージ");
    private static final Pattern SALES = Pattern.compile("\\b(?:list|recommend|offer|provide|sell|buy|purchase|support|available|availability|which|what|price|prices|cost|budget|under|cheaper|cheapest|duration|validity|travel|suitable|plans|packages|products|acheter|voyage|voyager|prix|coute|tarifs?|forfaits?|conseiller|recommander|recommandez|proposez|disponible|combien|lista|listar|recomendar|recomienda|recomiendas|recomiende|recomenda|recomende|ofrec(?:er|en|es)|oferec(?:er|em|e)|vend(?:er|en|es|em|e)|comprar|compro|disponibles?|disponivel|disponiveis|disponibilidad(?:e)?|cual|cuales|qual|quais|que|precio|precos?|cuesta|custam?|costo|custo|coste|presupuesto|orcamento|menos\\s+de|barat[oa]s?|economic[oa]s?|duracion|duracao|validez|validade|viaje|viajar|viajo|viagem|adecuad[oa]|adequad[oa]|paquetes|pacotes|planos|tarifas|cuanto|cuantos|quanto|quantos|necesito|preciso|quiero|quero|busco|procuro|tienen|tienes|tem|temos|auflisten|empfehlen|empfiehl|empfehlung|anbieten|bietet|verkaufen|kaufen|kaufe|bestellen|bestelle|verfugbar|verfuegbar|verfugbarkeit|verfuegbarkeit|welche[rns]?|was|preis(?:e)?|kostet|kosten|unter|gunstiger|guenstiger|gunstigste|guenstigste|billiger|billigste|laufzeit|gultigkeit|gueltigkeit|reise|reisen|geeignet|passend|tarife|pakete|optionen|wieviel|wie\\s+viel|wie\\s+lange|brauche|benotige|benoetige|mochte|moechte|suche|habt\\s+ihr|haben\\s+sie|elenc(?:a|are)|consigli(?:a|ami|ate|are)|raccomand(?:a|i|are)|offr(?:i|e|ite|ire)|vend(?:i|e|ete|ere)|acquist(?:a|i|are)|compr(?:a|o|are)|disponibil[ei]|disponibilita|qual[ei]?|che|prezz[oi]|cost[ao]|costano|meno\\s+di|economic[oaie]|durata|validita|viaggio|viaggiare|adatt[oa]|piani|pacchetti|tariffe|quanti|quante|ho\\s+bisogno|mi\\s+serv(?:e|ono)|vorrei|voglio|cerco|avete)\\b|how much|how long|tu van|danh sach|goi nao|nhung goi|cac goi|bao nhieu|bao lau|thoi han|ngan sach|duoi|phu hop|co ho tro|co ban|muon mua|gia\\b|推荐|推薦|哪些|提供|支持|支援|购买|購買|套餐|方案|价格|價格|价钱|價錢|費用|预算|預算|有效期|天數|上網|旅行|旅游|旅遊|추천|구매|판매|여행|출장|가격|비용|예산|요금제|목록|저렴|유효기간|지원|가능|찾고|찾아|알려|얼마|おすすめ|購入|買|販売|利用可能|使える|料金|価格|予算|旅行|出張|有効期間|一覧|探|見せ|教えて");
    private static final Pattern TRANSACTION = Pattern.compile("thanh toan|huy don|tra (?:cuu )?don|hoan tien (?:ngay|don)|\\b(?:checkout|pay for|order status|cancel (?:my |the )?order|refund (?:my |the )?order|payer|paiement|passer a la caisse|annuler (?:ma |la )?commande|statut de (?:ma |la )?commande|suivi de (?:ma |la )?commande|rembourser (?:ma |la )?commande|demander un remboursement|pagar|pago|pagamento|pasar\\s+por\\s+caja|finalizar\\s+(?:a\\s+)?compra|estado\\s+(?:de\\s+mi\\s+|do\\s+meu\\s+|del\\s+|do\\s+)?pedido|cancelar\\s+(?:mi\\s+|el\\s+|o\\s+meu\\s+|o\\s+)?pedido|reembols(?:ar|o)\\s+(?:mi\\s+|el\\s+|o\\s+meu\\s+|o\\s+)?pedido|solicitar\\s+(?:un|um)?\\s*reembolso|bezahlen|zahlung|zur\\s+kasse|bestellung\\s+(?:aufgeben|bezahlen|stornieren|abbrechen|status)|bestellstatus|bestellung\\s+zuruck(?:erstatten|geben)|ruckerstattung\\s+(?:beantragen|fur\\s+(?:meine|die)\\s+bestellung)|paga(?:re|mento)|andare\\s+alla\\s+cassa|stato\\s+(?:dell['’]|del\\s+mio\\s+)?ordine|annulla(?:re)?\\s+(?:il\\s+mio\\s+|l['’])?ordine|cancella(?:re)?\\s+(?:il\\s+mio\\s+|l['’])?ordine|rimbors(?:o|are)\\s+(?:il\\s+mio\\s+|l['’])?ordine|richiedere\\s+(?:un\\s+)?rimborso)\\b|支付|付款|取消订单|取消訂單|订单状态|訂單狀態|退还.*订单|退還.*訂單|결제|주문\\s*(?:취소|상태)|환불해|注文状況|注文状態|注文をキャンセル|返金して|支払|決済|оплат(?:ить|а)|оформить заказ|статус заказа|отмен(?:ить|а) заказ\\p{L}*|вернуть заказ|возврат (?:средств|денег|заказа)|ชำระเงิน|จ่ายเงิน|ยกเลิกคำสั่งซื้อ|สถานะคำสั่งซื้อ|ขอคืนเงิน(?:คำสั่งซื้อ)?|คืนเงิน(?:คำสั่งซื้อ)?|ऑर्डर\\s*(?:कैंसल|रद्द|स्टेटस)|भुगतान|पेमेंट|ຊຳລະເງິນ|ຈ່າຍເງິນ|ຍົກເລີກຄຳສັ່ງຊື້|ສະຖານະຄຳສັ່ງຊື້|ទូទាត់|បង់ប្រាក់|បោះបង់ការបញ្ជាទិញ|الدفع|دفع\\s*الطلب|حاله\\s*الطلب|الغاء\\s*الطلب|استرداد\\s*(?:المبلغ|الطلب)");
    private static final Pattern NON_TRANSACTION_POLICY = Pattern.compile("chinh sach|huong dan|cach |\\b(?:policy|how|when|conditions|politique|comment|quand|politica|como|cuando|quando|condiciones|condicoes|richtlinie|richtlinien|wie|wann|bedingungen|condizioni)\\b|政策|如何|怎么|怎麼|정책|방법|方法|手順|ポリシー|条件|いつ|どう|(?<!\\p{L})(?:политика|как|когда|условия)(?!\\p{L})|นโยบาย|เงื่อนไข|ยังไง|อย่างไร|เมื่อไหร่|नीति|नियम|कैसे|कब|शर्तें|ນະໂຍບາຍ|ເງື່ອນໄຂ|ແນວໃດ|ເມື່ອໃດ|គោលការណ៍|លក្ខខណ្ឌ|យ៉ាងម៉េច|سياس[ةه]|شروط|كيف|متي");
    private static final Pattern MIXED_PURCHASE_ACTION = Pattern.compile("recommend|advise|purchase|buy|available|list|recomendar|recomienda|recomiendas|recomiende|recomenda|recomende|asesorar|aconselhar|comprar|disponibles?|disponivel|disponiveis|lista|listar|empfehlen|empfiehl|beraten|kaufen|bestellen|verfugbar|verfuegbar|liste|consigli(?:a|ami|ate|are)|raccomand(?:a|i|are)|acquistare|disponibil[ei]|tu van|danh sach|muon mua|cac goi|推荐|推薦|购买|購買|哪些|추천|구매|판매|목록|おすすめ|購入|買|販売|一覧|посоветуй\\p{L}*|порекомендуй\\p{L}*|подбер\\p{L}*|купить|какие|доступн\\p{L}*|список|แนะนำ|อยากซื้อ|ต้องการซื้อ|ซื้อ|ขอซื้อ|มีขาย|มีไหม|รายการ|खरीद|सुझाव|बताएं|उपलब्ध|ຊື້|ແນະນຳ|ມີບໍ່|ទិញ|ណែនាំ|មានទេ|اشتري|شراء|اقترح|رشح|متوفر|متاح|اريد");
    private static final Pattern PURCHASE_WITH_SUPPORT_ACTION = Pattern.compile("recommend|advise|purchase|buy|available|list|recomendar|recomienda|recomiendas|recomiende|recomenda|recomende|asesorar|aconselhar|comprar|disponibles?|disponivel|disponiveis|empfehlen|empfiehl|beraten|kaufen|bestellen|verfugbar|verfuegbar|consigli(?:a|ami|ate|are)|raccomand(?:a|i|are)|acquistare|disponibil[ei]|tu van|muon mua|推荐|推薦|购买|購買|哪些|추천|구매|판매|목록|おすすめ|購入|買|販売|一覧|посоветуй\\p{L}*|порекомендуй\\p{L}*|подбер\\p{L}*|купить|какие|доступн\\p{L}*|список|แนะนำ|อยากซื้อ|ต้องการซื้อ|ซื้อ|ขอซื้อ|มีขาย|มีไหม|รายการ|खरीद|सुझाव|बताएं|उपलब्ध|ຊື້|ແນະນຳ|ມີບໍ່|ទិញ|ណែនាំ|មានទេ|اشتري|شراء|اقترح|رشح|متوفر|متاح|اريد");
    private static final Pattern FOLLOWUP_MORE_DETAILS = Pattern.compile("more details|tell me more|mas detalles|mais detalhes|cuentame mas|dime mas|diz-?me mais|diga-?me mais|mehr\\s+(?:details|informationen|infos)|auf\\s+deutsch|antworten\\s+sie\\s+auf\\s+deutsch|piu\\s+(?:dettagli|informazioni|info)|maggiori\\s+(?:dettagli|informazioni)|dimmi\\s+di\\s+piu|mi\\s+dica\\s+di\\s+piu|in\\s+italiano|rispond[ia]\\s+in\\s+italiano|en espanol|em portugues|responde en|responde em|responda em|chi tiet|详细|详情|詳細|詳情|更多資訊|英语|英語|中文|繁體中文|正體中文|越南语|越南語|answer in|tra loi bang|자세히|상세|더 알려|한국어|영어|중국어|베트남어|日本語|英語|詳しく|詳細|подробн\\p{L}*|детал\\p{L}*|расскажите больше|отвечайте по-|на русском|на английском|विस्तार|और\\s*जानकारी|हिंदी\\s*में|हिन्दी\\s*में|ລາຍລະອຽດ|ຂໍ້ມູນເພີ່ມເຕີມ|ພາສາລາວ|ព័ត៌មានលម្អិត|បន្ថែមទៀត|ភាសាខ្មែរ|تفاصيل\\s*اكثر|مزيد\\s*من\\s*التفاصيل|بالعربي[ةه]|باللغ[ةه]\\s*العربي[ةه]");
    private static final Pattern BARE_PURCHASE_EXCLUSION = Pattern.compile("\\b(?:which|what|cheaper|cheapest|price|prices|cost|cual|cuales|qual|quais|que|mas\\s+barat[oa]|mais\\s+barat[oa]|precio|precos?|cuesta|custam?|cuanto|quanto|welche[rns]?|was|gunstiger|guenstiger|gunstigste|guenstigste|billiger|billigste|preis(?:e)?|kostet|kosten|wieviel|wie\\s+viel|qual[ei]?|che|piu\\s+economic[oaie]|meno\\s+car[oa]|prezz[oi]|cost[ao]|costano)\\b|goi nao|nhung goi|cac goi|re nhat|gia\\b|bao nhieu|哪些|价格|價格|多少钱|多少錢|價錢|最便宜|費用|저렴|가격|얼마|どれ|安い|価格|いくら|сколько\\s+стоит|цен[ауы]|как(?:ой|ая|ие)|дешев\\p{L}*|कौन\\s*सा|कितना|कितने|कीमत|सस्ता|ແພັກເກັດໃດ|ລາຄາ|ເທົ່າໃດ|ຖືກ|កញ្ចប់ណា|តម្លៃ|ប៉ុន្មាន|ថោក|اي\\s*باقه|كم\\s*(?:سعر|السعر)|بكم|اسعار|سعر|ارخص");
    private static final Pattern LANG_CHANGE_EXCLUSION = Pattern.compile("tieng (?:anh|viet|trung|han|bo dao nha|y|an do|hindi|lao|khmer|khome|campuchia|a rap)|english|vietnamese|chinese|korean|spanish|portuguese|portugues|lingua portuguesa|deutsch|englisch|franzosisch|spanisch|portugiesisch|italiano|lingua italiana|italian|italienisch|italien|tedesco|inglese|francese|spagnolo|portoghese|hindi|lao|khmer|cambodian|arabic|中文|繁體中文|正體中文|臺灣中文|台灣中文|香港中文|tieng trung phon the|traditional chinese|英语|英語|한국어|영어|japanese|tieng nhat|日本語|英語|韓国語|中国語|ベトナム語|(?:auf|in|ins)\\s+(?:deutsch|englisch|franzosisch|spanisch|portugiesisch|italienisch|russisch|japanisch|koreanisch|chinesisch|vietnamesisch|thailandisch)|(?:in|all['’]|al)\\s+(?:italiano|lingua\\s+italiana|inglese|francese|spagnolo|portoghese|tedesco|cinese|giapponese|coreano|vietnamita|russo|tailandese|thailandese)|e[nm]\\s+(?:francais|anglais|vietnamien|chinois|coreen|japonais|russe|thai|portugais|italien|espanol|castellano|portugues|italiano|ingles|vietnamita|chino|chines|coreano|japones|frances|ruso|russo|tailandes|espanhol|castelhano)|(?:al|a|para)\\s+(?:espanol|castellano|portugues|italiano|ingles|vietnamita|chino|chines|coreano|japones|frances|ruso|russo|tailandes|espanhol|castelhano)|по-?(?:русски|английски|французски|китайски|корейски|японски|вьетнамски|тайски)|на\\s+(?:русском|английском)|ภาษา(?:ไทย|อังกฤษ|เวียดนาม|จีน|ญี่ปุ่น|เกาหลี|ฝรั่งเศส|รัสเซีย|ลาว|เขมร|ฮินดี|อาหรับ)|(?:हिंदी|हिन्दी|लाओ|खमेर|अरबी)(?:\\s*भाषा)?|ພາສາ(?:ລາວ|ອັງກິດ|ຫວຽດນາມ|ຈີນ|ຍີ່ປຸ່ນ|ເກົາຫຼີ|ຝຣັ່ງ|ຣັດເຊຍ|ໄທ|ຂະເໝນ|ຮິນດີ|ອາຣັບ)|ភាសា(?:ខ្មែរ|អង់គ្លេស|វៀតណាម|ចិន|ជប៉ុន|កូរ៉េ|បារាំង|រុស្ស៊ី|ថៃ|ឡាវ|ហិណ្ឌី|អារ៉ាប់)|(?:اللغ[ةه]\\s+|لغ[ةه]\\s+)?(?:العربي[ةه]|الانجليزي[ةه]|الفرنسي[ةه]|الاسباني[ةه]|الالماني[ةه]|الايطالي[ةه]|البرتغالي[ةه]|الروسي[ةه]|الصيني[ةه]|الياباني[ةه]|الكوري[ةه]|التايلاندي[ةه]|الفيتنامي[ةه]|الهندي[ةه])");
    private static final Pattern ALTERNATIVES_OR = Pattern.compile("\\b(?:or|hoac|ou|oder|oppure)\\b|或者|还是|還是|或|또는|혹은|または|それとも|あるいは|หรือ|(?<![\\p{L}\\p{M}])(?:या|अथवा|او)(?![\\p{L}\\p{M}])|ຫຼື|ຫລື|ឬ");
    private static final Pattern LEG_SPLIT = Pattern.compile("(?iu)\\s*(?:\\brồi\\b|\\broi\\b|\\bthen\\b|\\bluego\\b|\\bdespu[eé]s(?:\\s+de\\s+eso)?\\b|\\ba\\s+continuaci[oó]n\\b|\\bdepois(?:\\s+disso)?\\b|\\bem\\s+seguida\\b|\\bdann\\b|\\bdanach\\b|\\banschl(?:i|ie)ssend\\b|\\bpoi\\b|\\bdopo(?:\\s+ci[oò])?\\b|\\bin\\s+seguito\\b|\\bsuccessivamente\\b|(?<![\\p{L}\\p{M}\\d])(?:và|va|and|et|und)(?![\\p{L}\\p{M}\\d])|(?<!\\d),(?!\\d)|，|、|然后|然後|그다음|그 다음|その後|それから|次に|続いて|(?<!\\p{L})(?:потом|затем|далее|после этого)(?!\\p{L})|(?<![\\p{L}\\p{M}])(?:फिर|उसके\\s+बाद|ثم|بعد\\s+ذلك|وبعدها)(?![\\p{L}\\p{M}])|ແລ້ວ|ຈາກນັ້ນ|ຕໍ່ໄປ|រួច|បន្ទាប់មក)\\s*");
    private static final Pattern SHOW_LIST_AGAIN = Pattern.compile("show.*list|view.*list|list.*again|xem.*(?:danh sach|cac goi)|\\b(?:revoir|montrer|afficher|voir)\\s+(?:a nouveau\\s+|encore\\s+)?(?:la\\s+liste|les\\s+forfaits|les\\s+offres)\\b|(?:la\\s+lista|los\\s+planes|los\\s+paquetes)\\s+(?:de\\s+nuevo|otra\\s+vez)\\b|\\b(?:ver|mostrar|ensena(?:r|me)|muestra(?:me)?)\\s+(?:de\\s+nuevo\\s+|otra\\s+vez\\s+)?(?:la\\s+lista|los\\s+planes|los\\s+paquetes|las\\s+opciones)\\b|(?:a\\s+lista|os\\s+planos|os\\s+pacotes)\\s+(?:novamente|outra\\s+vez)\\b|\\b(?:ver|mostrar|exibir)\\s+(?:novamente\\s+|outra\\s+vez\\s+)?(?:a\\s+lista|os\\s+planos|os\\s+pacotes|as\\s+opcoes)\\b|(?:la\\s+liste|les\\s+forfaits)\\s+(?:a\\s+nouveau|encore)\\b|(?:liste|tarife|pakete|angebote|optionen)\\s+(?:nochmal|noch\\s+einmal|wieder|erneut)|(?:nochmal|noch\\s+einmal|wieder|erneut)\\s+(?:die\\s+)?(?:liste|tarife|pakete|angebote|optionen)\\s*(?:anzeigen|zeigen)?|(?:liste|tarife|pakete)\\s+(?:anzeigen|zeigen)|(?:lista|elenco|piani|pacchetti|tariffe|opzioni)\\s+(?:di\\s+nuovo|nuovamente|ancora)|(?:rivedere|vedere|mostrare|mostra|mostrami)\\s+(?:di\\s+nuovo\\s+|ancora\\s+)?(?:la\\s+lista|l['’]?elenco|i\\s+piani|i\\s+pacchetti|le\\s+tariffe|le\\s+opzioni)|重新.*(?:列表|清單)|显示.*套餐|顯示.*(?:套餐|方案)|再看.*方案|목록.*(?:다시|보여)|다시.*목록|一覧.*(?:もう一度|見せ|表示)|もう一度.*一覧");

    private static final class ParseState {
        TripContext trip;
        boolean intent;
        List<String> comparisonSkus = List.of();
        List<String> displayedSkus;
        boolean lastTurnWasOrdinal;
        boolean orderSelection;
        ProductSelection.Preference selectionPreference = ProductSelection.Preference.NONE;
        ProductSelection.PriceChoice priceChoice;

        ParseState(TripContext trip, List<String> displayedSkus) {
            this.trip = trip;
            this.displayedSkus = displayedSkus;
        }
    }

    Query parse(String question, List<LlmChatMessage> history, ProductConversationState saved) {
        String current = ProductCatalogService.normalize(question);
        boolean transaction = TRANSACTION.matcher(current).find() && !NON_TRANSACTION_POLICY.matcher(current).find();
        boolean mixed = isSupportQuery(current) && (PRODUCT.matcher(current).find() || isLangProduct(question, current))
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
        if (com.blueai.rag.chat.service.ReplyLanguagePolicy.isFrenchLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isRussianLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isThaiLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isSpanishLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isPortugueseLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isGermanLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isItalianLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isTraditionalChineseLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isHindiLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isLaoLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isKhmerLanguageOnlyRequest(turn)
                || com.blueai.rag.chat.service.ReplyLanguagePolicy.isArabicLanguageOnlyRequest(turn)) {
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
        boolean salesHint = browse || langProduct || (PRODUCT.matcher(text).find() && (SALES.matcher(text).find()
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
        boolean sales = (langProduct || PRODUCT.matcher(text).find()) && (SALES.matcher(text).find() || ProductSalesFlow.wantsAdvice(text)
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
                || destinationChange || SALES.matcher(text).find() || FOLLOWUP_MORE_DETAILS.matcher(text).find()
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
        boolean barePurchaseOpening = ProductSalesFlow.wantsAdvice(text) && (langProduct || PRODUCT.matcher(text).find())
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

    static boolean isSupportQuery(String normalizedText) {
        return ThaiSalesInput.support(normalizedText) || RussianSalesInput.isSupport(normalizedText)
                || HindiSalesInput.support(normalizedText) || LaoSalesInput.support(normalizedText)
                || KhmerSalesInput.support(normalizedText) || ArabicSalesInput.support(normalizedText)
                || SUPPORT.matcher(normalizedText).find();
    }

    static String boundedBundleQuery(String bundleQuery) {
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
