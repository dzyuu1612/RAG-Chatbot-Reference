package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.JapaneseSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.product.locale.TraditionalChineseSalesInput;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Deterministic country, ISO-3166 alpha-2, Vietnamese diacritic-safe, and shorthand destination matching.
 * Package-private collaborator for {@link ProductQueryParser}.
 */
public final class ProductCountryMatcher {

    public record CountryInput(Set<String> included, Set<String> excluded) { }

    private record CountryMatch(int start, int end, String code) { }

    private static final Set<String> DIACRITIC_SENSITIVE_VI_COUNTRIES = Set.of(
            "bi", "ao", "phap", "duc", "lao", "nga", "sip", "sec"
    );

    private static final Map<String, String> COUNTRIES = countries();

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

    private static final Pattern US_VIETNAMESE = Pattern.compile("(?iu)(?<!\\p{L})(?:Mỹ|Hoa Kỳ)(?!\\p{L})");
    private static final Pattern ISO_TWO_LETTER = Pattern.compile("(?<![A-Za-z])[A-Z]{2}(?![A-Za-z])");
    private static final Pattern NEGATIVE_CLAUSE_SPLIT = Pattern.compile(
            "[,;.!?،؛؟।॥។៕，。；！？]|\\b(?:but|only|nhung|chi|ma|mais|seulement|uniquement|pero|sino|solo|solamente|unicamente|mas|apenas|somente|aber|sondern|nur|soltanto)\\b|(?<!\\p{L})(?:но|только)(?!\\p{L})|(?<![\\p{L}\\p{M}])(?:लेकिन|पर|मगर|सिर्फ\u093C?|केवल|لكن|ولكن|بل|فقط)(?![\\p{L}\\p{M}])|(?<!ตั้ง|แม้)แต่|แค่|เฉพาะ|ແຕ່|ພຽງແຕ່|ប៉ុន្តែ|តែប៉ុណ្ណោះ|而是|但是|只去|只到|只要去");
    private static final Pattern NEGATIVE_PREFIX = Pattern.compile(
            "\\b(?:not(?!\\s+only)|except|excluding|without|khong|tru|pas|non(?!\\s+(?:solo|soltanto))|sans|sauf|hors|excepte|sin|excepto|exceto|salvo|excluyendo|excluindo|excluida|excluido|sem|nicht(?!\\s+nur)|ohne|ausser|statt|anstatt|ausgenommen|senza|tranne|eccetto|esclus[oaie])\\b"
                    + "|instead of|rather than|au lieu (?:de|du|des|d['’])|en (?:lugar|vez) de|em vez d[eao]s?|no lugar d[eao]s?|invece\\s+di|al\\s+posto\\s+di|thay vi|不去|不去往|不要去|不是|而不是|除了|不包括|不含"
                    + "|\\bno(?:\\s+(?:quiero|voy|vamos|ire|iria|necesito|busco|es))?(?:\\s+(?:ir|viajar|volar))?(?:\\s+(?:a|en|para|de))?\\s*$");
    private static final Pattern NEGATIVE_PORTUGUESE_NAO = Pattern.compile(
            "\\bnao(?:\\s+(?:quero|vou|vamos|irei|iria|preciso|procuro|e))?(?:\\s+(?:ir|viajar|voar))?(?:\\s+(?:a|ao|aos|as|o|os|em|no|na|nos|nas|para|de|do|da))?\\s*$");
    private static final Pattern VIETNAMESE_NAO_GUARD = Pattern.compile("(?iu)\\bnào\\b|[ăđươĂĐƯƠ]|\\bở\\b");
    private static final Pattern NEGATIVE_RUSSIAN_PREFIX = Pattern.compile(
            "(?<!\\p{L})(?:не(?:\\s+(?:хочу|буду|надо|нужна|нужен|поеду|еду|лечу|планирую))?(?:\\s+(?:в|во|на|для))?|кроме|без|вместо|за\\s+исключением)\\s*$");
    private static final Pattern NEGATIVE_KOREAN_SUFFIX = Pattern.compile(
            "^\\s*(?:에는|에서는|은|는|이|가|을|를|에|으로|로)?\\s*(?:말고|제외|아니라|아니고|빼고|대신|안\\s*(?:가|갈)|가지\\s*않)");
    private static final Pattern NEGATIVE_JAPANESE_SUFFIX = Pattern.compile(
            "^\\s*(?:には|へは|に|へ|は)?\\s*(?:行かない|行きません|ではなく|じゃなく|ではない|ではありません|以外|を除)");
    private static final Pattern NEGATIVE_HINDI_PREFIX = Pattern.compile(
            "(?<![\\p{L}\\p{M}])(?:बिना|के\\s+बजाय|के\\s+अलावा|नहीं\\s+जाना)(?:\\s+(?:के|को))?\\s*$");
    private static final Pattern NEGATIVE_HINDI_SUFFIX = Pattern.compile(
            "^\\s*(?:के\\s+(?:बजाय|अलावा)|छोड\u093Cकर|सिवाय|नहीं(?:\\s+जा\\s+रहा|\\s+जाना)?)(?![\\p{L}\\p{M}\\p{N}])");
    private static final Pattern NEGATIVE_LAO_PREFIX = Pattern.compile(
            "(?:ບໍ່ໄດ້ໄປ|ບໍ່ເອົາ|ບໍ່ແມ່ນ|ບໍ່ລວມ|ບໍ່ໄປ|ຍົກເວັ້ນ)\\s*$");
    private static final Pattern NEGATIVE_KHMER_PREFIX = Pattern.compile(
            "(?:មិនបានទៅ|មិនយក|មិនមែន|មិនរួមបញ្ចូល|មិនទៅ|លើកលែងតែ)\\s*$");
    private static final Pattern NEGATIVE_ARABIC_PREFIX = Pattern.compile(
            "(?<![\\p{L}\\p{M}])(?:لا\\s+اريد|ليس\\s+الي|ليست\\s+الي|عدا|ما\\s+عدا|باستثناء|بدون|غير|دون)\\s*(?:[وفبلك])?\\s*$");

    private ProductCountryMatcher() {
    }

    public static Set<String> countryCodes(String text) {
        return countryInput(text, false, false).included();
    }

    public static CountryInput countryInput(String text) {
        return countryInput(text, false, false);
    }

    public static CountryInput countryInput(String text, boolean shorthandAllowed, boolean countrySlot) {
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        String base = Normalizer.normalize(
                ArabicSalesInput.maskLanguageMentions(
                        KhmerSalesInput.maskLanguageMentions(
                                LaoSalesInput.maskLanguageMentions(
                                        HindiSalesInput.maskLanguageMentions(
                                                RussianSalesInput.destination(JapaneseSalesInput.destinationText(
                                                        ThaiSalesInput.destinations(TraditionalChineseSalesInput.destinationText(
                                                                ItalianSalesInput.maskLanguageMentions(
                                                                        GermanSalesInput.maskLanguageMentions(
                                                                                PortugueseSalesInput.maskLanguageMentions(
                                                                                        SpanishSalesInput.maskLanguageMentions(nfkc)))))))))))),
                Normalizer.Form.NFC)
                .replace("\u0e4d\u0e32", "ำ")
                .replace("\u0ecd\u0eb2", "\u0eb3");
        StringBuilder foldedBuilder = new StringBuilder(base.length());
        List<Integer> startMap = new ArrayList<>(base.length() + 8);
        List<Integer> endMap = new ArrayList<>(base.length() + 8);
        for (int i = 0; i < base.length(); ) {
            int cp = base.codePointAt(i);
            int next = i + Character.charCount(cp);
            while (next < base.length()) {
                int ncp = base.codePointAt(next);
                int type = Character.getType(ncp);
                if (type == Character.NON_SPACING_MARK
                        || type == Character.COMBINING_SPACING_MARK
                        || type == Character.ENCLOSING_MARK) {
                    next += Character.charCount(ncp);
                } else {
                    break;
                }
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
        COUNTRIES.forEach((name, code) -> {
            if (name.isEmpty()) return;
            Character.UnicodeScript script = Character.UnicodeScript.of(name.codePointAt(0));
            boolean cyrillic = script == Character.UnicodeScript.CYRILLIC;
            boolean thai = script == Character.UnicodeScript.THAI;
            boolean devanagari = script == Character.UnicodeScript.DEVANAGARI;
            boolean lao = script == Character.UnicodeScript.LAO;
            boolean khmer = script == Character.UnicodeScript.KHMER;
            boolean arabic = script == Character.UnicodeScript.ARABIC;
            if (cyrillic && !com.blueai.rag.chat.service.ReplyLanguages.russianEnabled()) return;
            if (thai && !com.blueai.rag.chat.service.ReplyLanguages.thaiEnabled()) return;
            if (devanagari && !com.blueai.rag.chat.service.ReplyLanguages.hindiEnabled()) return;
            if (lao && !com.blueai.rag.chat.service.ReplyLanguages.laoEnabled()) return;
            if (khmer && !com.blueai.rag.chat.service.ReplyLanguages.khmerEnabled()) return;
            if (arabic && !com.blueai.rag.chat.service.ReplyLanguages.arabicEnabled()) return;
            String left = cyrillic ? "(?<!\\p{L})"
                    : thai ? "(?<!ภาษา)"
                    : devanagari ? "(?<![\\p{L}\\p{M}])"
                    : lao ? "(?<!ພາສາ)"
                    : khmer ? "(?<!ភាសា)"
                    : arabic ? "(?:^|(?<=[^\\p{L}\\p{M}]|[وفبلك]))"
                    : name.codePointAt(0) < 128 ? "(?<![a-z])" : "";
            String right = cyrillic ? "(?!\\p{L})"
                    : (devanagari || arabic) ? "(?![\\p{L}\\p{M}])"
                    : name.codePointBefore(name.length()) < 128 ? "(?![a-z])" : "";
            var matcher = Pattern.compile(left + Pattern.quote(name) + right).matcher(folded);
            while (matcher.find()) {
                if (isGuardedNonLatinPlace(folded, matcher.start(), matcher.end(), name, devanagari, lao, khmer, arabic)) {
                    continue;
                }
                matches.add(new CountryMatch(startMap.get(matcher.start()), endMap.get(matcher.end() - 1), code));
            }
        });
        var us = US_VIETNAMESE.matcher(base);
        while (us.find()) {
            String beforeNorm = ProductCatalogService.normalize(base.substring(0, us.start()));
            String afterNorm = ProductCatalogService.normalize(base.substring(us.end()));
            if (!afterNorm.matches("(?s)^\\s+(?:pham|thuat|vien|nhan|mieu|vi|man)(?![a-z]).*")
                    && !beforeNorm.matches("(?s).*\\b(?:tham|hoan|tieng|chau|bac|nam)\\s+$")) {
                matches.add(new CountryMatch(us.start(), us.end(), "US"));
            }
        }
        addVietnameseDiacriticSafeMatches(base, folded, shorthandAllowed, countrySlot, matches);
        if (shorthandAllowed) {
            addShorthandMatches(base, folded, countrySlot, matches);
        }
        addIsoCodeMatches(base, countrySlot, matches);

        List<CountryMatch> accepted = new ArrayList<>();
        Set<String> result = new TreeSet<>();
        matches.sort(Comparator.comparingInt((CountryMatch match) -> match.end() - match.start()).reversed());
        Set<String> excluded = new TreeSet<>();
        for (CountryMatch match : matches) {
            if (accepted.stream().noneMatch(other -> match.start() < other.end() && other.start() < match.end())) {
                accepted.add(match);
                String rawBefore = base.substring(0, Math.min(match.start(), base.length()));
                String[] rawClauses = NEGATIVE_CLAUSE_SPLIT.split(rawBefore, -1);
                String rawClause = rawClauses.length == 0 ? "" : rawClauses[rawClauses.length - 1];
                String before = ProductCatalogService.normalize(rawBefore);
                String[] clauses = NEGATIVE_CLAUSE_SPLIT.split(before.replaceAll("\\b(?:not\\s+only|pas\\s+seulement|no\\s+solo|no\\s+solamente|nao\\s+(?:so|apenas|somente)|nicht\\s+nur|non\\s+solo|non\\s+soltanto)\\b", ""), -1);
                String clause = clauses.length == 0 ? "" : clauses[clauses.length - 1];
                boolean negative = NEGATIVE_PREFIX.matcher(clause).find()
                        || (!VIETNAMESE_NAO_GUARD.matcher(rawClause).find() && NEGATIVE_PORTUGUESE_NAO.matcher(clause).find())
                        || RussianSalesInput.enabled(clause) && NEGATIVE_RUSSIAN_PREFIX.matcher(clause).find()
                        || HindiSalesInput.enabled(rawClause) && NEGATIVE_HINDI_PREFIX.matcher(rawClause).find()
                        || LaoSalesInput.enabled(clause) && NEGATIVE_LAO_PREFIX.matcher(clause).find()
                        || KhmerSalesInput.enabled(clause) && NEGATIVE_KHMER_PREFIX.matcher(clause).find()
                        || ArabicSalesInput.enabled(clause) && NEGATIVE_ARABIC_PREFIX.matcher(clause).find();
                String afterRaw = base.substring(Math.min(match.end(), base.length()));
                String after = ProductCatalogService.normalize(afterRaw);
                negative |= NEGATIVE_KOREAN_SUFFIX.matcher(after).find();
                negative |= NEGATIVE_JAPANESE_SUFFIX.matcher(after).find();
                negative |= HindiSalesInput.enabled(afterRaw) && NEGATIVE_HINDI_SUFFIX.matcher(afterRaw).find();
                if (negative) excluded.add(match.code());
                else result.add(match.code());
            }
        }
        result.removeAll(excluded);
        return new CountryInput(Set.copyOf(result), Set.copyOf(excluded));
    }

    private static void addIsoCodeMatches(String base, boolean countrySlot, List<CountryMatch> matches) {
        var codes = ISO_TWO_LETTER.matcher(base);
        Set<String> valid = Set.of(Locale.getISOCountries());
        List<int[]> gbCandidates = new ArrayList<>();
        List<int[]> myCandidates = new ArrayList<>();
        List<CountryMatch> contextualIsoCandidates = new ArrayList<>();
        while (codes.find()) {
            String code = codes.group();
            if ("MY".equals(code)) {
                myCandidates.add(new int[]{codes.start(), codes.end()});
                continue;
            }
            if (EXCLUDED_ISO_WORDS.contains(code) || !valid.contains(code)) continue;
            if ("GB".equals(code)) gbCandidates.add(new int[]{codes.start(), codes.end()});
            else if (COMMON_ISO_COUNTRIES.contains(code)) matches.add(new CountryMatch(codes.start(), codes.end(), code));
            else contextualIsoCandidates.add(new CountryMatch(codes.start(), codes.end(), code));
        }
        for (int[] myIso : myCandidates) {
            int start = myIso[0], end = myIso[1];
            String beforeNorm = ProductCatalogService.normalize(base.substring(0, start));
            String afterNorm = ProductCatalogService.normalize(base.substring(end));
            boolean followedByEnglishNoun = afterNorm.matches("(?s)^\\s*(?:esim|sim|trip|plan|plans|order|phone|budget|data|flight|country|destination|travel|vacation|holiday|family|wife|husband|son|daughter|friend|friends)\\b.*");
            boolean followedByDuration = afterNorm.matches("(?s)^\\s*\\d{1,4}\\s*(?:(?:ngay|days?|d)(?![a-z0-9\\-'])|tuan|thang|weeks?|months?|天|日|일(?!본)|날).*")
                    && !afterNorm.matches("(?s)^\\s*\\d{1,4}\\s*(?:day|days)\\s+trip\\b.*");
            if (!followedByEnglishNoun && (countrySlot || followedByDuration || hasIsoCountryContext(beforeNorm, start, end, matches))) {
                matches.add(new CountryMatch(start, end, "MY"));
            }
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
    }

    private static boolean hasIsoCountryContext(String beforeNorm, int start, int end, List<CountryMatch> matches) {
        return beforeNorm.matches("(?s).*(?:country|destination|pais|destino|land|reiseziel|paese|destinazione|quoc gia|nuoc|diem den|travel(?:ing|ling)?\\s+to|visit(?:ing)?|viaj(?:o|ar|ando)?\\s+(?:a|para)|voy\\s+a|vou\\s+(?:a|ao|para)|ir\\s+(?:a|ao|para)|go(?:ing)?\\s+to|fly(?:ing)?\\s+to|trip\\s+to|viagem\\s+(?:a|ao|para)|urlaub\\s+in|reise\\s+(?:nach|in)|viaggio\\s+(?:in|a)|vado\\s+(?:in|a)|andare\\s+(?:in|a)|esim\\s+(?:for|in|para|en|em|fur|fuer|per)|\\b(?:di|den|sang|toi|tai|o|for|in|para|en|em|no|na|ao|hacia|nach|fur|fuer|per)|के\\s+लिए|जाने\\s+के\\s+लिए|ໄປ|ເດີນທາງໄປ|ទៅ|ធ្វើដំណើរទៅ|الي|ل|في|السفر\\s+الي)\\s*(?:(?:o|a|os|as|die|der|das|il|lo|la|i|gli|le|l['’])\\s+)?[:\\-]?\\s*$")
                || matches.stream().anyMatch(other -> other.end() <= start || end <= other.start());
    }

    private static boolean isGuardedNonLatinPlace(String text, int start, int end, String name,
                                                  boolean devanagari, boolean lao, boolean khmer, boolean arabic) {
        String before = text.substring(0, start);
        String after = text.substring(end);
        if (devanagari) {
            if (after.matches("(?s)^\\s*(?:भाषा|रुपये|रुपए|रुपया|डॉलर).*")) return true;
            return "अमेरिका".equals(name) && before.matches("(?s).*(?:उत्तरी|दक्षिण|लैटिन|मध्य)\\s*$");
        }
        if (lao) {
            if ("ລາວ".equals(name)) {
                return before.matches("(?s).*(?:ຄົນ|ຊິມ|ເບີ|ເວລາ|ພາສາ|ຊາວ|ເງິນ|ສັນຊາດ)\\s*$") || after.startsWith("ໆ");
            }
            if (Set.of("ໄທ", "ຫວຽດນາມ", "ຈີນ", "ຍີ່ປຸ່ນ", "ເກົາຫຼີ", "ອັງກິດ", "ຝຣັ່ງ").contains(name)) {
                return before.matches("(?s).*(?:ພາສາ|ຕົວ|ຄົນ|ຊາວ|ອັກສອນ|ເງິນ|ສັນຊາດ)\\s*$");
            }
            return ("ອາເມຣິກາ".equals(name) || "ອາເມລິກາ".equals(name)) && after.matches("(?s)^(?:ເໜືອ|ໃຕ້|ກາງ|ລາຕິນ).*");
        }
        if (khmer) {
            if ("កម្ពុជា".equals(name)) {
                return before.matches("(?s).*(?:ជនជាតិ|មនុស្ស|ស៊ីម|លេខ|ម៉ោង|ភាសា|ប្រជាជន|លុយ|សញ្ជាតិ)\\s*$");
            }
            if (Set.of("ថៃ", "វៀតណាម", "ចិន", "ជប៉ុន", "កូរ៉េ", "ឡាវ", "អង់គ្លេស", "បារាំង").contains(name)) {
                return before.matches("(?s).*(?:ភាសា|អក្សរ|ជនជាតិ|ប្រជាជន|លុយ|សញ្ជាតិ)\\s*$");
            }
            return "អាមេរិក".equals(name) && after.matches("(?s)^(?:ខាងជើង|ខាងត្បូង|កណ្តាល|កណ្ដាល|ឡាទីន).*");
        }
        if (arabic) {
            if ("قطر".equals(name)) {
                return before.matches("(?s).*نصف\\s+$") || after.matches("(?s)^\\s+(?:الدائرة|الدائره|الإطار|الاطار).*");
            }
            if ("عمان".equals(name)) {
                return before.matches("(?s).*ريال\\s+$");
            }
            if ("امريكا".equals(name)) {
                return after.matches("(?s)^\\s+(?:الجنوبية|الجنوبيه|الشمالية|الشماليه|الوسطى|الوسطي|اللاتينية|اللاتينيه).*");
            }
        }
        return false;
    }

    private static boolean standaloneVnToken(String folded, String token) {
        return folded.strip().matches(Pattern.quote(token) + "(?:[,\\s]+(?:\\d+\\s*(?:ngay|tuan|thang)|nhe|a))?[.!? ]*");
    }

    private static boolean explicitVnCountryContext(String before, boolean countrySlot, String folded, String token) {
        return (countrySlot && standaloneVnToken(folded, token))
                || before.matches("(?s).*\\b(?:di|den|sang|toi|tai|o|ve|nuoc|quoc gia|esim|sim|goi|du lich|tu van|cho|cua)\\s+$");
    }

    private static void addVietnameseDiacriticSafeMatches(String base, String folded, boolean shorthandAllowed, boolean countrySlot, List<CountryMatch> matches) {
        // Preserve exact Vietnamese diacritics for short single-syllable countries so words like "thiết bị", "giải pháp", "SIM ảo" never collide.
        var bi = Pattern.compile("(?iu)(?<!\\p{L})(bỉ|bi)(?!\\p{L})").matcher(base);
        while (bi.find()) {
            String token = bi.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, bi.start()));
            String after = ProductCatalogService.normalize(base.substring(bi.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:thiet|chuan|trang|khinh|ky|thuong|hoan|tu|de|tieng|bi)\\s+$")
                    || after.matches("(?s)^\\s+(?:loi|khoa|mat|huy|chan|ngat|cham|tre|sai|thieu|het|tat|ngung|tu|oi|nho|bang)(?![a-z]).*");
            boolean allowed = "bỉ".equals(token)
                    ? !before.matches("(?s).*\\b(?:tieng|khinh|ky)\\s+$") && !after.matches("(?s)^\\s+(?:oi|nho|bang)(?![a-z]).*")
                    : !blockedCompound && ((countrySlot && standaloneVnToken(folded, "bi"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|quoc gia|esim|sim|goi|du lich)\\s+$"));
            if (allowed) matches.add(new CountryMatch(bi.start(), bi.end(), "BE"));
        }
        var ao = Pattern.compile("(?iu)(?<!\\p{L})(áo|ao)(?!\\p{L})").matcher(base);
        while (ao.find()) {
            String token = ao.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, ao.start()));
            String after = ProductCatalogService.normalize(base.substring(ao.end()));
            boolean clothingContext = before.matches("(?s).*\\b(?:quan|mac|cai|chiec|khoac|so mi|thun|dai|mua|giap|goi|tam|lot|phao|len|gio|tieng)\\s+$")
                    || after.matches("(?s)^\\s+(?:quan|khoac|thun|dai|mua|so mi|len|gio|phao|tam|lot)(?![a-z]).*");
            boolean allowed = "áo".equals(token)
                    ? !clothingContext
                    : !clothingContext && ((countrySlot && standaloneVnToken(folded, "ao"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|quoc gia|du lich)\\s+$"));
            if (allowed) matches.add(new CountryMatch(ao.start(), ao.end(), "AT"));
        }
        var phap = Pattern.compile("(?iu)(?<!\\p{L})(pháp|phap)(?!\\p{L})").matcher(base);
        while (phap.find()) {
            String token = phap.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, phap.start()));
            String after = ProductCatalogService.normalize(base.substring(phap.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:giai|phuong|bien|cu|hop|luat|hien|tu|hanh|phien|thu|vo|dao|niem|thuat|khac|tieng|ngon ngu|ban|dich|tra loi|noi|viet|hoc|sach)\\s+$")
                    || after.matches("(?s)^\\s+(?:ly|luat|nhan|lenh|che|dinh|quy|tac|tri|y|su|mon|bao|van|ngu|dien)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("pháp".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "phap"));
            if (allowed) matches.add(new CountryMatch(phap.start(), phap.end(), "FR"));
        }
        var duc = Pattern.compile("(?iu)(?<!\\p{L})(đức|duc)(?!\\p{L})").matcher(base);
        while (duc.find()) {
            String token = duc.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, duc.start()));
            String after = ProductCatalogService.normalize(base.substring(duc.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:dao|phuc|cong|thu|my|linh|tieng|ngon ngu|ban|dich|tra loi)\\s+$")
                    || after.matches("(?s)^\\s+(?:hanh|tinh|tin|me|do|chua|tri|tai)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("đức".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "duc"));
            if (allowed) matches.add(new CountryMatch(duc.start(), duc.end(), "DE"));
        }
        var lao = Pattern.compile("(?iu)(?<!\\p{L})(lào|lao)(?!\\p{L})").matcher(base);
        while (lao.find()) {
            String token = lao.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, lao.start()));
            String after = ProductCatalogService.normalize(base.substring(lao.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:cong|thu|cu|benh|tieng|ho)\\s+$")
                    || after.matches("(?s)^\\s+(?:cai|dong|dao|luc|nhao|xao)(?![a-z]).*");
            boolean allowed = !blockedCompound && ("lào".equals(token) || explicitVnCountryContext(before, countrySlot, folded, "lao"));
            if (allowed) matches.add(new CountryMatch(lao.start(), lao.end(), "LA"));
        }
        var nga = Pattern.compile("(?iu)(?<!\\p{L})nga(?!\\p{L})").matcher(base);
        while (nga.find()) {
            String before = ProductCatalogService.normalize(base.substring(0, nga.start()));
            String after = ProductCatalogService.normalize(base.substring(nga.end()));
            boolean blockedCompound = before.matches("(?s).*\\b(?:thien|hang|nguyet|tieng|ngon ngu|ban|dich|tra loi|nha|ben|phia|ve|qua|chi|anh|co|bac|em|ban|ong|ba|me)\\s+$")
                    || after.matches("(?s)^\\s+(?:tu|ba|nam|sau|my|vo|nhau|re|duong)(?![a-z]).*");
            boolean allowed = !blockedCompound && (shorthandAllowed || explicitVnCountryContext(before, countrySlot, folded, "nga"));
            if (allowed) matches.add(new CountryMatch(nga.start(), nga.end(), "RU"));
        }
        var sip = Pattern.compile("(?iu)(?<!\\p{L})(síp|sip)(?!\\p{L})").matcher(base);
        while (sip.find()) {
            String token = sip.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, sip.start()));
            boolean allowed = "síp".equals(token)
                    ? !before.matches("(?s).*\\b(?:tieng|tau|quan|do)\\s+$")
                    : (countrySlot && standaloneVnToken(folded, "sip"))
                            || before.matches("(?s).*\\b(?:di|den|sang|toi|nuoc|dao|quoc gia|esim|sim|goi|du lich)\\s+$");
            if (allowed) matches.add(new CountryMatch(sip.start(), sip.end(), "CY"));
        }
        var sec = Pattern.compile("(?iu)(?<!\\p{L})(séc|sec)(?!\\p{L})").matcher(base);
        while (sec.find()) {
            String token = sec.group(1).toLowerCase(Locale.ROOT);
            String before = ProductCatalogService.normalize(base.substring(0, sec.start()));
            boolean allowed = "séc".equals(token)
                    ? !before.matches("(?s).*\\b(?:to|ky|ngan hang|thanh toan|tieng)\\s+$")
                    : (countrySlot && standaloneVnToken(folded, "sec"))
                            || before.matches("(?s).*\\b(?:cong hoa|di|den|sang|toi|nuoc|quoc gia|esim|sim|goi|du lich)\\s+$");
            if (allowed) matches.add(new CountryMatch(sec.start(), sec.end(), "CZ"));
        }
        // Keep Portuguese "Omã" (OM) distinct from German "Oma" (grandmother).
        var oma = Pattern.compile("(?iu)(?<!\\p{L})omã(?!\\p{L})").matcher(base);
        while (oma.find()) {
            matches.add(new CountryMatch(oma.start(), oma.end(), "OM"));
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
                    && !before.matches("(?s).*\\b(?:answer|reply|respond|speak|write|talk|explain|translate|switch|change)\\s+(?:(?:to|in)\\s+)?$")
                    && !before.matches("(?s).*\\bin\\s+$")
                    && !after.matches("(?s)^\\s+(?:do|binh|qua|tu|y|hoa|cuc|duong|nguyen|lan|language|version|translation|text|script)(?![a-z]).*")) {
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

    private static Map<String, String> countries() {
        Map<String, String> countries = new LinkedHashMap<>();
        Locale thaiLocale = Locale.forLanguageTag("th-TH");
        Locale hindiLocale = Locale.forLanguageTag("hi-IN");
        Locale laoLocale = Locale.forLanguageTag("lo-LA");
        Locale khmerLocale = Locale.forLanguageTag("km-KH");
        Locale arabicLocale = Locale.forLanguageTag("ar-SA");
        for (String code : Locale.getISOCountries()) {
            Locale country = new Locale.Builder().setRegion(code).build();
            for (Locale language : List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"), Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE, Locale.KOREAN, Locale.JAPAN, Locale.FRENCH, Locale.GERMAN, Locale.ITALIAN, Locale.forLanguageTag("es-ES"), Locale.forLanguageTag("pt-PT"), Locale.forLanguageTag("ru"), thaiLocale, hindiLocale, laoLocale, khmerLocale, arabicLocale)) {
                String normalized = ProductCatalogService.normalize(country.getDisplayCountry(language));
                if (language.equals(thaiLocale) && ThaiSalesInput.PLACES.containsKey(normalized)) {
                    continue;
                }
                if (!DIACRITIC_SENSITIVE_VI_COUNTRIES.contains(normalized) && !"oma".equals(normalized)) {
                    countries.put(normalized, code);
                    if (language.equals(arabicLocale)) {
                        addArabicCountryVariants(countries, normalized, code);
                    }
                }
            }
        }
        countries.putAll(Map.of("di nhat", "JP", "nhat ban", "JP", "han quoc", "KR", "trung quoc", "CN", "dai loan", "TW",
                "thai lan", "TH", "hong kong", "HK", "viet nam", "VN", "vietnam", "VN"));
        countries.put("корея", "KR");
        countries.put("южная корея", "KR");
        countries.put("coree", "KR");
        countries.put("corea", "KR");
        countries.put("corea del sur", "KR");
        countries.put("espana", "ES");
        countries.put("estados unidos", "US");
        countries.put("ee uu", "US");
        countries.put("ee. uu.", "US");
        countries.put("eeuu", "US");
        countries.put("japon", "JP");
        countries.put("tailandia", "TH");
        countries.put("alemania", "DE");
        countries.put("francia", "FR");
        countries.put("reino unido", "GB");
        countries.put("inglaterra", "GB");
        countries.put("gran bretana", "GB");
        countries.put("escocia", "GB");
        countries.put("italia", "IT");
        countries.put("suiza", "CH");
        countries.put("paises bajos", "NL");
        countries.put("holanda", "NL");
        countries.put("nueva zelanda", "NZ");
        countries.put("nueva zelandia", "NZ");
        countries.put("taiwan", "TW");
        countries.put("singapur", "SG");
        countries.put("malasia", "MY");
        countries.put("filipinas", "PH");
        countries.put("camboya", "KH");
        countries.put("laos", "LA");
        countries.put("indonesia", "ID");
        countries.put("australia", "AU");
        countries.put("canada", "CA");
        countries.put("china", "CN");
        countries.put("vietnam", "VN");
        countries.put("hong kong", "HK");
        countries.put("macao", "MO");
        countries.put("brasil", "BR");
        countries.put("portugal", "PT");
        countries.put("india", "IN");
        countries.put("turquia", "TR");
        countries.put("grecia", "GR");
        countries.put("mexico", "MX");
        countries.put("mejico", "MX");
        countries.put("emiratos arabes unidos", "AE");
        countries.put("emiratos arabes", "AE");
        countries.put("republica checa", "CZ");
        countries.put("chequia", "CZ");
        countries.put("eua", "US");
        countries.put("japao", "JP");
        countries.put("coreia", "KR");
        countries.put("coreia do sul", "KR");
        countries.put("tailandia", "TH");
        countries.put("franca", "FR");
        countries.put("gra-bretanha", "GB");
        countries.put("gra bretanha", "GB");
        countries.put("suica", "CH");
        countries.put("nova zelandia", "NZ");
        countries.put("cingapura", "SG");
        countries.put("vietna", "VN");
        countries.put("vietname", "VN");
        countries.put("macau", "MO");
        countries.put("emirados arabes unidos", "AE");
        countries.put("emirados arabes", "AE");
        countries.put("republica tcheca", "CZ");
        countries.put("egito", "EG");
        countries.put("africa do sul", "ZA");
        countries.put("suecia", "SE");
        countries.put("polonia", "PL");
        countries.put("espanha", "ES");
        countries.put("rusia", "RU");
        countries.put("egipto", "EG");
        countries.put("sudafrica", "ZA");
        countries.put("arabia saudita", "SA");
        countries.put("arabia saudi", "SA");
        countries.put("belgica", "BE");
        countries.put("austria", "AT");
        countries.put("suecia", "SE");
        countries.put("dinamarca", "DK");
        countries.put("noruega", "NO");
        countries.put("finlandia", "FI");
        countries.put("polonia", "PL");
        countries.put("irlanda", "IE");
        countries.put("deutschland", "DE");
        countries.put("osterreich", "AT");
        countries.put("oesterreich", "AT");
        countries.put("schweiz", "CH");
        countries.put("frankreich", "FR");
        countries.put("spanien", "ES");
        countries.put("italien", "IT");
        countries.put("vereinigtes konigreich", "GB");
        countries.put("vereinigtes koenigreich", "GB");
        countries.put("grossbritannien", "GB");
        countries.put("vereinigte staaten", "US");
        countries.put("niederlande", "NL");
        countries.put("belgien", "BE");
        countries.put("neuseeland", "NZ");
        countries.put("australien", "AU");
        countries.put("kanada", "CA");
        countries.put("mexiko", "MX");
        countries.put("brasilien", "BR");
        countries.put("sudkorea", "KR");
        countries.put("suedkorea", "KR");
        countries.put("korea", "KR");
        countries.put("hongkong", "HK");
        countries.put("singapur", "SG");
        countries.put("indonesien", "ID");
        countries.put("philippinen", "PH");
        countries.put("kambodscha", "KH");
        countries.put("indien", "IN");
        countries.put("turkei", "TR");
        countries.put("tuerkei", "TR");
        countries.put("griechenland", "GR");
        countries.put("russland", "RU");
        countries.put("polen", "PL");
        countries.put("schweden", "SE");
        countries.put("norwegen", "NO");
        countries.put("danemark", "DK");
        countries.put("daenemark", "DK");
        countries.put("finnland", "FI");
        countries.put("irland", "IE");
        countries.put("tschechien", "CZ");
        countries.put("ungarn", "HU");
        countries.put("kroatien", "HR");
        countries.put("agypten", "EG");
        countries.put("aegypten", "EG");
        countries.put("sudafrika", "ZA");
        countries.put("suedafrika", "ZA");
        countries.put("vereinigte arabische emirate", "AE");
        countries.put("vae", "AE");
        countries.put("saudi arabien", "SA");
        countries.put("italia", "IT");
        countries.put("giappone", "JP");
        countries.put("corea del sud", "KR");
        countries.put("corea", "KR");
        countries.put("cina", "CN");
        countries.put("tailandia", "TH");
        countries.put("thailandia", "TH");
        countries.put("singapore", "SG");
        countries.put("malesia", "MY");
        countries.put("filippine", "PH");
        countries.put("cambogia", "KH");
        countries.put("nuova zelanda", "NZ");
        countries.put("francia", "FR");
        countries.put("germania", "DE");
        countries.put("spagna", "ES");
        countries.put("portogallo", "PT");
        countries.put("svizzera", "CH");
        countries.put("austria", "AT");
        countries.put("regno unito", "GB");
        countries.put("inghilterra", "GB");
        countries.put("gran bretagna", "GB");
        countries.put("scozia", "GB");
        countries.put("stati uniti", "US");
        countries.put("paesi bassi", "NL");
        countries.put("olanda", "NL");
        countries.put("belgio", "BE");
        countries.put("grecia", "GR");
        countries.put("turchia", "TR");
        countries.put("russia", "RU");
        countries.put("polonia", "PL");
        countries.put("svezia", "SE");
        countries.put("norvegia", "NO");
        countries.put("danimarca", "DK");
        countries.put("finlandia", "FI");
        countries.put("irlanda", "IE");
        countries.put("repubblica ceca", "CZ");
        countries.put("cechia", "CZ");
        countries.put("ungheria", "HU");
        countries.put("croazia", "HR");
        countries.put("egitto", "EG");
        countries.put("sudafrica", "ZA");
        countries.put("emirati arabi uniti", "AE");
        countries.put("emirati arabi", "AE");
        countries.put("arabia saudita", "SA");
        countries.put("messico", "MX");
        countries.put("brasile", "BR");
        countries.put("macao", "MO");
        countries.put("сша", "US");
        countries.put("соединенные штаты", "US");
        countries.put("оаэ", "AE");
        countries.put("гонконг", "HK");
        countries.put("ตุรกี", "TR");
        countries.put("台湾", "TW");
        countries.put("臺灣", "TW");
        countries.put("台灣", "TW");
        countries.put("香港", "HK");
        countries.put("韩国", "KR");
        countries.put("南韓", "KR");
        countries.put("韓國", "KR");
        countries.put("紐西蘭", "NZ");
        countries.put("澳洲", "AU");
        countries.put("義大利", "IT");
        countries.put("荷蘭", "NL");
        countries.put("星加坡", "SG");
        countries.put("中國大陸", "CN");
        countries.put("大陸", "CN");
        countries.put("usa", "US");
        countries.put("アメリカ", "US");
        countries.put("米国", "US");
        countries.put("イギリス", "GB");
        countries.put("韓国", "KR");
        countries.put("한국", "KR");
        addColloquialIndicMekongArabicAliases(countries);
        return Map.copyOf(countries);
    }

    private static void addArabicCountryVariants(Map<String, String> countries, String normalized, String code) {
        if (normalized == null || normalized.isEmpty()) return;
        countries.put(normalized, code);
        String taMarbutaFolded = normalized.replace('\u0629', '\u0647');
        if (!taMarbutaFolded.equals(normalized)) {
            countries.put(taMarbutaFolded, code);
        }
        if (normalized.startsWith("ال") && normalized.length() > 2) {
            countries.put("ل" + normalized.substring(1), code);
            if (!taMarbutaFolded.equals(normalized)) {
                countries.put("ل" + taMarbutaFolded.substring(1), code);
            }
        }
    }

    private static void addColloquialIndicMekongArabicAliases(Map<String, String> countries) {
        Map<String, String> enToIso = Map.ofEntries(
                Map.entry("vietnam", "VN"),
                Map.entry("japan", "JP"),
                Map.entry("south korea", "KR"),
                Map.entry("china", "CN"),
                Map.entry("united states", "US"),
                Map.entry("thailand", "TH"),
                Map.entry("taiwan", "TW"),
                Map.entry("hong kong", "HK"),
                Map.entry("singapore", "SG"),
                Map.entry("malaysia", "MY"),
                Map.entry("indonesia", "ID"),
                Map.entry("india", "IN"),
                Map.entry("philippines", "PH"),
                Map.entry("cambodia", "KH"),
                Map.entry("laos", "LA"),
                Map.entry("australia", "AU"),
                Map.entry("new zealand", "NZ"),
                Map.entry("canada", "CA"),
                Map.entry("france", "FR"),
                Map.entry("germany", "DE"),
                Map.entry("united kingdom", "GB"),
                Map.entry("spain", "ES"),
                Map.entry("italy", "IT"),
                Map.entry("switzerland", "CH"),
                Map.entry("russia", "RU"),
                Map.entry("united arab emirates", "AE"),
                Map.entry("turkey", "TR"),
                Map.entry("netherlands", "NL"),
                Map.entry("brazil", "BR"),
                Map.entry("egypt", "EG"),
                Map.entry("portugal", "PT"),
                Map.entry("greece", "GR"),
                Map.entry("austria", "AT"),
                Map.entry("belgium", "BE"),
                Map.entry("saudi arabia", "SA"),
                Map.entry("qatar", "QA"),
                Map.entry("kuwait", "KW"),
                Map.entry("morocco", "MA"),
                Map.entry("bahrain", "BH"),
                Map.entry("oman", "OM"),
                Map.entry("jordan", "JO")
        );
        HindiSalesInput.PLACES.forEach((k, v) -> {
            String iso = enToIso.get(v);
            if (iso != null) countries.put(ProductCatalogService.normalize(k), iso);
        });
        LaoSalesInput.PLACES.forEach((k, v) -> {
            String iso = enToIso.get(v);
            if (iso != null) countries.put(ProductCatalogService.normalize(k), iso);
        });
        KhmerSalesInput.PLACES.forEach((k, v) -> {
            String iso = enToIso.get(v);
            if (iso != null) countries.put(ProductCatalogService.normalize(k), iso);
        });
        ArabicSalesInput.PLACES.forEach((k, v) -> {
            String iso = enToIso.get(v);
            if (iso != null) addArabicCountryVariants(countries, ProductCatalogService.normalize(k), iso);
        });
        for (String explicit : List.of(
                "اليابان:JP", "أمريكا:US", "بريطانيا:GB", "الإمارات:AE", "فيتنام:VN",
                "السعودية:SA", "المملكة العربية السعودية:SA", "الإمارات العربية المتحدة:AE",
                "الولايات المتحدة:US", "المملكة المتحدة:GB", "سنغافورة:SG",
                "كوريا الجنوبية:KR", "سلطنة عمان:OM",
                "لليابان:JP", "للإمارات:AE", "للامارات:AE", "للسعودية:SA",
                "للولايات المتحدة:US", "للمملكة المتحدة:GB", "للصين:CN", "للهند:IN",
                "للفلبين:PH", "لألمانيا:DE", "لالمانيا:DE", "لفيتنام:VN", "لتايوان:TW", "لكوريا:KR")) {
            int colon = explicit.indexOf(':');
            addArabicCountryVariants(countries, ProductCatalogService.normalize(explicit.substring(0, colon)), explicit.substring(colon + 1));
        }
    }
}
