package com.blueai.service.rag.context;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A deterministic relevance scorer for the first release. It deliberately
 * avoids silently shipping an ungoverned vector index over private history.
 */
@Component
public class ContextRelevanceRanker {

    public static final int MAX_AUTO_PREFERENCE_MEMORIES = 10;
    public static final int MAX_MEMORY_VALUE_CHARACTERS = 500;

    private static final Pattern SPECIAL_CHATML_TOKENS = Pattern.compile("<\\|[^|>]{0,80}\\|>|<\\||\\|>");
    private static final Pattern XML_DELIMITER_BREAKOUTS = Pattern.compile(
            "(?i)</?(?:hubcore_[a-z0-9_-]*|system|developer|assistant|instructions?|prompt|context|user_memory)\\s*/?>"
    );
    private static final Pattern LLAMA_INST_DELIMITERS = Pattern.compile("(?i)\\[/?INST\\]|<</?SYS>>");
    private static final Pattern ROLE_SPOOFING_PREFIXES = Pattern.compile(
            "(?im)(?:^|[\\r\\n]+)\\s*(?:system|developer|assistant|tool|instructions?)\\s*:|\\bsystem\\s*:(?=\\s)"
    );
    private static final Pattern BIDI_AND_CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]|[\\u202A-\\u202E\\u2066-\\u2069]");

    private static final Pattern NAMED_SUBJECT = Pattern.compile(
            "(?:^| )(?:khach(?: hang)?|customer|client|cong ty) ([a-z][a-z0-9]{2,})(?= |$)"
    );
    private static final Set<String> GENERIC_SUBJECTS = Set.of(
            "hang", "can", "cu", "moi", "truoc", "nay", "kia", "has", "have", "needs", "need", "with", "the", "sales"
    );

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "anh", "ban", "cai", "cua", "cho", "co", "da", "day", "de", "do", "duoc",
            "em", "hay", "khong", "la", "lam", "minh", "mot", "nao", "nhung", "noi", "roi",
            "sao", "se", "the", "thi", "thong", "tin", "toan", "toi", "trong", "va", "ve", "voi", "vua", "y"
    );
    private static final Pattern LATIN_ACCENTS = Pattern.compile("(?<=\\p{IsLatin})\\p{M}+");
    private static final Pattern LATIN_SUBTOKEN = Pattern.compile("[\\p{IsLatin}\\p{N}]{2,}");
    private static final Set<String> FOLLOW_UP_MARKERS = Set.of(
            "cai do", "cai nay", "con cai do", "giai thich lai", "noi ro hon", "chi tiet hon",
            "vi du", "tiep tuc", "phuong an do", "goi do", "buoc do", "nhu vay", "vay", "the con", "con do", "y nay",
            "tell me more", "explain again", "more details", "that plan", "this plan", "that step", "continue",
            "もっと詳しく", "詳しく教え", "それについて", "そのプラン", "その手順", "このプラン", "続き", "もう一度説明", "具体的には",
            "더 자세히", "자세히 알려", "그 요금제", "그 플랜", "그 상품", "그 단계", "이 요금제", "계속", "다시 설명", "구체적으로",
            "详细说", "更详细", "那个套餐", "这个套餐", "那个方案", "那一步", "继续", "再解释", "具体怎么", "还有吗"
    );
    private static final Set<String> CONTEXT_RECALL_MARKERS = Set.of(
            "con nho", "ban nho", "nho lai", "nhac lai", "da noi", "da cung cap", "toi da cung cap",
            "minh da cung cap", "truoc do", "hoi thoai truoc", "context", "ngu canh", "ghi nho",
            "tom tat co hoi", "noi dung toi da cung cap", "noi dung minh da cung cap",
            "what did i tell you", "what did i say", "i told you", "remember", "previous conversation", "summarize",
            "覚えていますか", "覚えてますか", "思い出し", "さっき言った", "前に伝えた", "以前の会話", "これまでの会話", "要約して",
            "기억해", "기억하나요", "기억하시나요", "아까 말한", "전에 말한", "이전 대화", "지금까지 대화", "요약해", "정리해",
            "还记得", "记得吗", "刚才说", "之前说", "前面提", "我告诉你", "我提供", "之前的对话", "总结一下", "回顾一下", "上下文"
    );
    // A mixed request must still retrieve documents. Context never establishes
    // company policy or troubleshooting procedures, even if mentioned earlier.
    private static final Set<String> DOCUMENT_INTENT_MARKERS = Set.of(
            "knowledge base", "kho tri thuc", "tai lieu", "dan nguon", "chinh sach",
            "quy trinh", "huong dan", "cach", "xu ly", "hoan tien", "dieu kien",
            "apn", "data roaming", "bao hanh", "bang gia", "chiet khau", "so sanh",
            // Advice and a new follow-up question need evidence even when the
            // same message also asks us to recall facts. Product/device names
            // alone are not markers: recalling a recorded eSIM or lock status
            // must remain possible without unrelated document retrieval.
            "tu van", "de xuat", "khuyen nghi", "nen chon", "nen dung", "thi sao",
            "co dung duoc", "co ho tro", "recommend", "advise", "advice",
            "how to", "troubleshoot", "compare", "refund", "policy", "price", "installation", "activation", "coverage",
            "ポリシー", "返金", "おすすめ", "比較", "インストール", "設定", "トラブル",
            "정책", "환불", "추천", "비교", "설치", "설정", "활성화",
            "政策", "退款", "退货", "推荐", "比较", "安装", "激活", "故障"
    );

    public double score(String query, String candidate) {
        Set<String> queryTerms = meaningfulTerms(query);
        if (queryTerms.isEmpty() || candidate == null || candidate.isBlank()) return 0;
        Set<String> candidateTerms = meaningfulTerms(candidate);
        long overlap = queryTerms.stream().filter(candidateTerms::contains).count();
        if (overlap == 0) return 0;

        String normalizedQuery = normalize(query);
        String normalizedCandidate = normalize(candidate);
        double coverage = (double) overlap / queryTerms.size();
        double phraseBonus = normalizedQuery.length() > 8 && normalizedCandidate.contains(normalizedQuery) ? 0.25 : 0;
        // A verbose or multilingual question must not dilute an explicit
        // customer name below the relevance threshold. Match whole tokens;
        // never grant the bonus for generic "customer needs/khách cần" text.
        Matcher subjects = NAMED_SUBJECT.matcher(normalizedQuery);
        double subjectBonus = 0;
        while (subjects.find()) {
            String subject = subjects.group(1);
            if (!STOP_WORDS.contains(subject) && !GENERIC_SUBJECTS.contains(subject)
                    && candidateTerms.contains(subject)) {
                subjectBonus = 0.35;
                break;
            }
        }
        return Math.min(1, coverage + phraseBonus + subjectBonus);
    }

    public boolean isFollowUpQuestion(String question) {
        String normalized = normalize(question);
        return normalized.length() <= 180 && (FOLLOW_UP_MARKERS.stream().anyMatch(normalized::contains)
                || CONTEXT_RECALL_MARKERS.stream().anyMatch(normalized::contains));
    }

    public boolean isContextRecallQuestion(String question) {
        String normalized = normalize(question);
        if (DOCUMENT_INTENT_MARKERS.stream().anyMatch(marker -> containsPhrase(normalized, marker))) {
            return false;
        }
        boolean mentionsContext = CONTEXT_RECALL_MARKERS.stream()
                .anyMatch(marker -> containsPhrase(normalized, marker));
        boolean requestsRecordedFacts = Set.of(
                "nho", "nhac lai", "tom tat", "da cung cap", "da noi", "ma co hoi",
                "so luong", "khach hang", "han bao gia", "dinh dang", "nhom sales",
                "what did i tell you", "what did i say", "remember", "summarize", "i told you",
                "覚えていますか", "覚えてますか", "思い出し", "さっき言った", "前に伝えた", "要約して", "伝えた", "教えた",
                "기억해", "기억하나요", "기억하시나요", "아까 말한", "전에 말한", "요약해", "정리해", "말한", "알려준",
                "还记得", "记得吗", "刚才说", "之前说", "我告诉你", "我提供", "总结一下", "回顾一下", "提过"
        ).stream().anyMatch(marker -> containsPhrase(normalized, marker));
        return mentionsContext && requestsRecordedFacts;
    }

    private boolean containsPhrase(String text, String phrase) {
        if (containsCjk(phrase)) {
            return text.contains(phrase);
        }
        return (" " + text + " ").contains(" " + phrase + " ");
    }

    public boolean isPreferenceKey(String key) {
        String normalized = normalize(key).replace(' ', '-');
        return normalized.contains("language") || normalized.contains("ngon-ngu")
                || normalized.contains("tone") || normalized.contains("format")
                || normalized.contains("style") || normalized.contains("preference");
    }

    public String sanitizeMemoryContent(String rawValue) {
        return sanitizeMemoryValue(rawValue, MAX_MEMORY_VALUE_CHARACTERS);
    }

    public static String sanitizeMemoryValue(String rawValue, int maxCharacters) {
        if (rawValue == null || rawValue.isBlank() || maxCharacters <= 0) {
            return "";
        }
        String cleaned = BIDI_AND_CONTROL_CHARS.matcher(rawValue).replaceAll(" ");
        cleaned = SPECIAL_CHATML_TOKENS.matcher(cleaned).replaceAll(" ");
        cleaned = XML_DELIMITER_BREAKOUTS.matcher(cleaned).replaceAll(" ");
        cleaned = LLAMA_INST_DELIMITERS.matcher(cleaned).replaceAll(" ");
        cleaned = ROLE_SPOOFING_PREFIXES.matcher(cleaned).replaceAll(" ");
        cleaned = cleaned.replace('\t', ' ')
                .replaceAll("[ ]{2,}", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
        if (cleaned.length() <= maxCharacters) {
            return cleaned;
        }
        if (maxCharacters <= 3) {
            return cleaned.substring(0, maxCharacters);
        }
        return cleaned.substring(0, maxCharacters - 3).trim() + "...";
    }

    private Set<String> meaningfulTerms(String value) {
        Set<String> terms = new HashSet<>();
        for (String token : normalize(value).split(" ")) {
            if (token.isEmpty()) continue;
            if (token.length() >= 2 && !STOP_WORDS.contains(token)) {
                terms.add(token);
            }
            if (containsCjk(token)) {
                Matcher latin = LATIN_SUBTOKEN.matcher(token);
                while (latin.find()) {
                    String part = latin.group();
                    if (!STOP_WORDS.contains(part)) {
                        terms.add(part);
                    }
                }
                addCjkBigrams(token, terms);
            }
        }
        return terms;
    }

    private static void addCjkBigrams(String token, Set<String> terms) {
        int[] codePoints = token.codePoints().toArray();
        for (int i = 0; i + 1 < codePoints.length; i++) {
            if (isCjkCodePoint(codePoints[i]) && isCjkCodePoint(codePoints[i + 1])) {
                terms.add(new String(codePoints, i, 2));
            }
        }
    }

    private static boolean containsCjk(String text) {
        return text.codePoints().anyMatch(ContextRelevanceRanker::isCjkCodePoint);
    }

    private static boolean isCjkCodePoint(int codePoint) {
        return switch (Character.UnicodeScript.of(codePoint)) {
            case HAN, HIRAGANA, KATAKANA, HANGUL -> true;
            default -> false;
        };
    }

    private String normalize(String value) {
        String nfkc = Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC);
        String stripped = LATIN_ACCENTS.matcher(Normalizer.normalize(nfkc, Normalizer.Form.NFD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT)
                .replace('đ', 'd');
        return Normalizer.normalize(stripped, Normalizer.Form.NFC)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }
}
