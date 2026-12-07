package com.blueai.rag.chat.locale.languages;

import com.blueai.rag.chat.locale.ReplyLanguages;
import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Devanagari script detection, Marathi/Nepali guard, neutral slots, and explicit language requests for Hindi (hi-IN). */
public final class HindiLanguage {
    private static final String WB_START = "(?<![\\p{L}\\p{M}\\p{N}])";
    private static final String WB_END = "(?![\\p{L}\\p{M}\\p{N}])";

    private static final Pattern DEVANAGARI_RUN = Pattern.compile("[\\p{IsDevanagari}]+");
    private static final Pattern NON_DEVANAGARI_OR_SPACE = Pattern.compile("[^\\p{IsDevanagari}\\s]+");
    private static final Pattern WORD_SPLIT = Pattern.compile("[^\\p{L}\\p{M}]+");

    private static final Pattern GREETING = Pattern.compile(
            "^(?:नमस्ते|नमस्कार|सुप्रभात|शुभ\\s*संध्या|प्रणाम)(?:\\s*जी)?[\\p{P}\\s।॥]*$");

    // Marathi-distinctive characters (ळ, ॲ; intentionally does NOT exclude ऑ used in Hindi loanwords like ऑफ़र/ऑनलाइन)
    // and Marathi-distinctive grammatical/lexical cues.
    private static final Pattern MARATHI_CUES = Pattern.compile(
            "[ळॲ]"
                    + "|" + WB_START + "(?:आहे|आहेत|नाही|मला|तुम्ही|तुम्हाला|माझ्या|कसे|किती|कुठे|काय|हवे|हवा|पाहिजे|साठी|मध्ये)" + WB_END
                    + "|\\p{IsDevanagari}{2,}(?:साठी|मध्ये)" + WB_END);

    // Nepali-distinctive verbs, pronouns, and question words (excluding कहाँ when Hindi cues co-occur).
    private static final Pattern NEPALI_EXCLUSIVE_CUES = Pattern.compile(
            WB_START + "(?:छैन|छु|छन्|छ|गर्नुहोस्|गर्न|चाहिन्छ|कति|कसरी|तपाईं|तपाइँ|मलाई|हाम्रो|होइन)" + WB_END);
    private static final Pattern NEPALI_SHARED_CUES = Pattern.compile(
            WB_START + "कहाँ" + WB_END);

    // High-confidence Hindi lexical & grammatical cues (all NFC decomposed).
    private static final Pattern HINDI_CUES = Pattern.compile(
            WB_START + "(?:है|हैं|हूँ|था|थी|थे|होगा|होगी|होंगे|चाहिए|करें|कीजिए|बताएं|बताइए|चुनें|चुनिए|जाएं|जाइए|देखें|देखिए|दें|दीजिए|रखें"
                    + "|के\\s+लिए|नहीं|नही|क्या|कैसे|कितना|कितने|कितनी|कब|कौन|मुझे|हमें|आपको|आपका|आपकी|आपके|आप|मेरा|मेरी|मेरे"
                    + "|हमारा|हमारी|हमारे|यहाँ|वहाँ|मैं|हाँ|हां|जी\\s*हाँ|ठीक\\s*है|धन्यवाद|शुक्रिया|जवाब|हिंदी|हिन्दी|में|और"
                    + "|क्योंकि|इसलिए|ताकि|जब|तब|अगर|यदि|सिर्फ\u093C|केवल|बस|अभी|तुरंत|बहुत|सबसे|सस्ता|सस्ते|सस्ती"
                    + "|महंगा|महंगे|महंगी|ज\u093C्यादा|ज्यादा|कम|अच्छा|अच्छे|अच्छी"
                    + "|पहला|पहली|पहले|दूसरा|दूसरी|दूसरे|तीसरा|तीसरी|तीसरे|चौथा|चौथी|चौथे|पाँचवाँ|छठा"
                    + "|खरीदना|खरीदें|मिलता|मिलती|मिलेगा|मिलेगी|चलेगा|चलेगी|काम\\s*करेगा)" + WB_END);

    private static final String QUANTITY_NUMBER =
            "(?:[0-9]{1,4}(?:[.,][0-9]+)?|एक|दो|तीन|चार|पाँच|पांच|छह|छः|सात|आठ|नौ|दस"
                    + "|ग्यारह|बारह|तेरह|चौदह|पंद्रह|पन्द्रह|सोलह|सत्रह|अठारह|उन्नीस|बीस"
                    + "|इक्कीस|बाईस|तेईस|चौबीस|पच्चीस|छब्बीस|सत्ताईस|अट्ठाईस|उन्तीस|उनतीस|तीस|इकतीस|कुछ|दो[\\s-]तीन)";

    private static final Pattern QUANTITY_SLOT = Pattern.compile(
            "^" + QUANTITY_NUMBER + "\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह|जीबी|एमबी|टीबी|gb|mb|tb)"
                    + "(?:\\s*(?:का|की|के|के\\s+लिए|कृपया|जी))?[\\p{P}\\s।॥]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> NEUTRAL_WORDS = Set.of(
            "हाँ", "हां", "जी", "जी हाँ", "नहीं", "जी नहीं", "ठीक", "ठीक है", "ओके", "अच्छा",
            "धन्यवाद", "शुक्रिया", "आगे", "अगला", "अगला पृष्ठ", "अगला पेज",
            "जापान", "वियतनाम", "थाईलैंड", "कोरिया", "दक्षिण कोरिया", "चीन", "अमेरिका",
            "ताइवान", "सिंगापुर", "मलेशिया", "इंडोनेशिया", "भारत", "तुर्की", "फ्रांस", "फ\u093C्रांस",
            "जर्मनी", "स्पेन", "इटली", "यूके", "ब्रिटेन", "ऑस्ट्रेलिया", "कनाडा", "यूएई", "यूरोप", "एशिया",
            "पहला", "दूसरा", "तीसरा", "चौथा", "पाँचवाँ", "छठा"
    );

    private static final Pattern NEUTRAL_QUANTITY_OR_BUDGET = Pattern.compile(
            "^" + QUANTITY_NUMBER + "\\s*(?:दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह|जीबी|एमबी|टीबी|gb|mb|tb"
                    + "|रुपये|रुपए|रुपया|inr|usd|eur|vnd)(?:\\s*(?:कृपया|जी))?[\\p{P}\\s।॥]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final String TARGET_LANGUAGES =
            "(हिंदी|हिन्दी|अंग्रेजी|अंग्रेज\u093Cी|इंग्लिश|वियतनामी|सरल\\s*चीनी|पारंपरिक\\s*चीनी|चीनी"
                    + "|जापानी|कोरियाई|फ\u093C्रेंच|फ्रेंच|फ\u093C्रांसीसी|फ्रांसीसी|स्पेनिश|स्पैनिश|पुर्तगाली"
                    + "|जर्मन|इतालवी|रूसी|थाई|लाओ|खमेर|अरबी)";

    private static final String HINDI_VERBS =
            "(?:जवाब|उत्तर|बात|लिखें|लिखिए|लिखना|बताएं|बताइए|बोलें|बोलिए|समझाएं|समझाइए|जारी\\s*रखें|बदलें|इस्तेमाल\\s*करें|प्रयोग\\s*करें|दें|दीजिए|करें|कीजिए)";

    private static final String HINDI_POLITE_PREFIX = "(?:(?:कृपया|प्लीज|प्लीज\u093C|जरा|ज\u093Cरा)\\s+)*";
    private static final String HINDI_POLITE_SUFFIX =
            "(?:\\s*(?:दें|दीजिए|करें|कीजिए|रखें|सकते\\s*हैं|क्या))?(?:\\s*(?:कृपया|प्लीज|प्लीज\u093C|जी|धन्यवाद|शुक्रिया))*[.!?।॥\\s]*";

    private static final Pattern HINDI_COMMAND_ONLY = Pattern.compile(
            "^" + HINDI_POLITE_PREFIX + "(?:केवल\\s*)?"
                    + "(?:" + TARGET_LANGUAGES + "(?:\\s*भाषा)?\\s*(?:में|से)\\s*(?:" + HINDI_VERBS + "\\s*)+"
                    + "|(?:" + HINDI_VERBS + "\\s+)+" + TARGET_LANGUAGES + "(?:\\s*भाषा)?(?:\\s*(?:में|से))?"
                    + "|(हिंदी|हिन्दी)(?:\\s*भाषा)?(?:\\s*में)?)"
                    + HINDI_POLITE_SUFFIX + "$");

    private static final Pattern HINDI_COMMAND_PREFIX = Pattern.compile(
            "^" + HINDI_POLITE_PREFIX + "(?:केवल\\s*)?"
                    + "(?:" + TARGET_LANGUAGES + "(?:\\s*भाषा)?\\s*(?:में|से)\\s*(?:" + HINDI_VERBS + "\\s*)+"
                    + "|(?:" + HINDI_VERBS + "\\s+)+" + TARGET_LANGUAGES + "(?:\\s*भाषा)?(?:\\s*(?:में|से))?"
                    + "|(हिंदी|हिन्दी)(?:\\s*भाषा)?\\s*में(?:\\s*(?:कृपया|जी))?(?![\\p{L}\\p{M}\\p{N}]))");

    private static final Pattern LATIN_TO_HINDI_ONLY = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? hindi(?:\\s+(?:please|thanks))?$"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:an do|hindi)(?:\\s+(?:please|nhe|nha|giup minh))?$"
                    + "|^(?:hindi(?:\\s+(?:please|thanks))?|tieng (?:an do|hindi)(?:\\s+(?:please|nhe|nha))?)$");

    private static final Pattern LATIN_TO_HINDI_PREFIX = Pattern.compile(
            "^(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|write|continue|switch)(?: to me| me)?(?: back)?(?: to| in| using)? hindi\\b"
                    + "|^(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:an do|hindi)\\b");

    private static final Pattern HINDI_NEGATION = Pattern.compile(
            WB_START + "(?:नहीं|नही|मत|बिना|छोड\u093Cकर|के\\s+अलावा)" + WB_END);
    private static final Pattern LATIN_NEGATION = Pattern.compile(
            "(?:^| )(?:not|don t|dont|do not|never|no|khong|dung|pas|nein|nicht)(?: |$)");

    private HindiLanguage() { }

    private static final class DevanagariHolder {
        private static final LanguageDetector DETECTOR = LanguageDetectorBuilder
                .fromLanguages(Language.HINDI, Language.MARATHI)
                .withMinimumRelativeDistance(0.0)
                .build();
    }

    /** Normalizes Devanagari text to NFC (keeping Nukta in decomposed base + U+093C form). */
    public static String text(String input) {
        if (input == null) return "";
        return Normalizer.normalize(input, Normalizer.Form.NFC);
    }

    /** Returns true when text contains at least one Devanagari letter (ignoring digits and danda punctuation). */
    public static boolean hasScript(String text) {
        return text != null && text.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.DEVANAGARI && Character.isLetter(cp));
    }

    /** Counts Devanagari letters in the given text. */
    public static long letterCount(String text) {
        if (text == null) return 0;
        return text.codePoints()
                .filter(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.DEVANAGARI && Character.isLetter(cp))
                .count();
    }

    /** Strips Devanagari script runs so remaining Latin/other text can be evaluated independently. */
    public static String withoutScript(String text) {
        if (text == null) return "";
        return DEVANAGARI_RUN.matcher(text).replaceAll(" ");
    }

    /** Returns true if Devanagari text is likely Marathi or Nepali rather than Hindi. */
    public static boolean isOtherDevanagariLanguage(String text) {
        String normalized = text(text);
        if (!hasScript(normalized)) return false;
        if (MARATHI_CUES.matcher(normalized).find() || NEPALI_EXCLUSIVE_CUES.matcher(normalized).find()) {
            return true;
        }
        boolean hasHindiCue = HINDI_CUES.matcher(normalized).find();
        if (NEPALI_SHARED_CUES.matcher(normalized).find() && !hasHindiCue) {
            return true;
        }
        if (hasHindiCue || isGreeting(normalized)) {
            return false;
        }
        long letters = letterCount(normalized);
        long words = devanagariWordCount(normalized);
        if (letters >= 12 || words >= 3) {
            return detectDevanagari(normalized) == Language.MARATHI;
        }
        return false;
    }

    /** Returns true when text is Hindi (greetings, Hindi cues, or Devanagari Lingua without Marathi/Nepali cues). */
    public static boolean isHindi(String text) {
        String normalized = text(text);
        if (!hasScript(normalized) || isOtherDevanagariLanguage(normalized)) {
            return false;
        }
        if (isGreeting(normalized) || HINDI_CUES.matcher(normalized).find()) {
            return true;
        }
        return detectDevanagari(normalized) == Language.HINDI;
    }

    /** Returns true for short 1-2 word pure Hindi Devanagari slots/phrases without sister-language cues. */
    public static boolean isPureHindiDevanagari(String text) {
        String normalized = text(text);
        if (!hasScript(normalized) || isOtherDevanagariLanguage(normalized)) {
            return false;
        }
        long words = devanagariWordCount(normalized);
        return words >= 1 && words <= 2;
    }

    /** Returns true for Hindi greetings such as नमस्ते or नमस्कार. */
    public static boolean isGreeting(String text) {
        String normalized = text(text).strip();
        return !normalized.isEmpty() && GREETING.matcher(normalized).matches();
    }

    /** Returns true for short neutral slots (confirmations, countries, quantities, ordinals) in Devanagari. */
    public static boolean isNeutralSlot(String text) {
        if (text == null) return false;
        String stripped = foldDigits(text(text)).strip();
        if (stripped.isEmpty()) return false;
        String bare = stripped.replaceAll("[\\p{P}\\s।॥]+$", "").replaceAll("\\s+", " ");
        return NEUTRAL_WORDS.contains(bare) || NEUTRAL_QUANTITY_OR_BUDGET.matcher(stripped).matches();
    }

    /** Returns true for standalone quantity/duration/data slots in Hindi. */
    public static boolean isQuantitySlot(String text) {
        if (text == null) return false;
        String stripped = foldDigits(text(text)).strip();
        return !stripped.isEmpty() && QUANTITY_SLOT.matcher(stripped).matches();
    }

    /** Returns target locale if the entire message is an explicit language-switch request (no extra question). */
    public static String request(String input, String latinCommand) {
        String normalized = text(input).strip();
        if (hasNegation(normalized, latinCommand)) {
            return null;
        }
        if (latinCommand != null && LATIN_TO_HINDI_ONLY.matcher(latinCommand.strip()).matches()) {
            return ReplyLanguages.hindiEnabled() ? "hi-IN" : null;
        }
        Matcher match = HINDI_COMMAND_ONLY.matcher(normalized);
        if (match.matches()) {
            String target = match.group(1) != null ? match.group(1)
                    : (match.group(2) != null ? match.group(2) : match.group(3));
            return mapEnabledTarget(target);
        }
        return null;
    }

    /** Returns target locale for an explicit language-switch request (including prefix commands with follow-up text). */
    public static String requestedLanguage(String input) {
        return requestedLanguage(input, latinNormalized(input));
    }

    /** Returns target locale for an explicit language-switch request using both raw input and normalized Latin form. */
    public static String requestedLanguage(String input, String latinCommand) {
        String normalized = text(input).strip();
        if (hasNegation(normalized, latinCommand)) {
            return null;
        }
        String exact = request(normalized, latinCommand);
        if (exact != null) {
            return exact;
        }
        if (latinCommand != null && LATIN_TO_HINDI_PREFIX.matcher(latinCommand.strip()).lookingAt()) {
            return ReplyLanguages.hindiEnabled() ? "hi-IN" : null;
        }
        Matcher match = HINDI_COMMAND_PREFIX.matcher(normalized);
        if (match.lookingAt()) {
            String target = match.group(1) != null ? match.group(1)
                    : (match.group(2) != null ? match.group(2) : match.group(3));
            return mapEnabledTarget(target);
        }
        return null;
    }

    /** Returns true if the entire message is solely a request to switch language to Hindi (or another enabled target). */
    public static boolean isLanguageOnlyRequest(String text) {
        if (text == null || text.isBlank()) return false;
        String requested = request(text, latinNormalized(text));
        return requested != null && requested.equals(ReplyLanguages.canonical(requested));
    }

    private static boolean hasNegation(String normalizedHindi, String latinCommand) {
        if (HINDI_NEGATION.matcher(normalizedHindi).find()) {
            return true;
        }
        return latinCommand != null && LATIN_NEGATION.matcher(latinCommand.toLowerCase(Locale.ROOT)).find();
    }

    private static String latinNormalized(String input) {
        if (input == null) return "";
        return Normalizer.normalize(input, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{IsLatin}\\p{N}\\s]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String mapEnabledTarget(String rawTarget) {
        if (rawTarget == null) return null;
        String compact = rawTarget.replaceAll("\\s+", " ").strip();
        String mapped = switch (compact) {
            case "हिंदी", "हिन्दी" -> "hi-IN";
            case "अंग्रेजी", "अंग्रेज\u093Cी", "इंग्लिश" -> "en";
            case "वियतनामी" -> "vi";
            case "चीनी", "सरल चीनी" -> "zh-CN";
            case "पारंपरिक चीनी" -> "zh-TW";
            case "जापानी" -> "ja-JP";
            case "कोरियाई" -> "ko-KR";
            case "फ\u093C्रेंच", "फ्रेंच", "फ\u093C्रांसीसी", "फ्रांसीसी" -> "fr-FR";
            case "स्पेनिश", "स्पैनिश" -> "es-ES";
            case "पुर्तगाली" -> "pt-PT";
            case "जर्मन" -> "de-DE";
            case "इतालवी" -> "it-IT";
            case "रूसी" -> "ru-RU";
            case "थाई" -> "th-TH";
            case "लाओ" -> "lo-LA";
            case "खमेर" -> "km-KH";
            case "अरबी" -> "ar-SA";
            default -> null;
        };
        if (mapped == null) return null;
        return mapped.equals(ReplyLanguages.canonical(mapped)) ? mapped : null;
    }

    private static long devanagariWordCount(String normalized) {
        return WORD_SPLIT.splitAsStream(normalized)
                .filter(word -> !word.isBlank() && hasScript(word))
                .count();
    }

    private static Language detectDevanagari(String normalized) {
        String limited = normalized.substring(0, Math.min(1000, normalized.length()));
        String sample = NON_DEVANAGARI_OR_SPACE.matcher(limited).replaceAll(" ").trim();
        if (sample.isEmpty()) return Language.UNKNOWN;
        return DevanagariHolder.DETECTOR.detectLanguageOf(sample);
    }

    private static String foldDigits(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            sb.append(ch >= '०' && ch <= '९' ? (char) ('0' + ch - '०') : ch);
        }
        return sb.toString();
    }
}
