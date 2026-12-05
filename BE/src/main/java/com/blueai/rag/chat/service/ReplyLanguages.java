package com.blueai.rag.chat.service;

import java.util.Map;
import java.util.Set;

/** Registry shared by detection and output. Stored locale strings remain backward compatible. */
public final class ReplyLanguages {
    private static final Set<String> ARABIC_ALIASES = Set.of(
            "ar", "ar-AE", "ar-EG", "ar-QA", "ar-KW", "ar-MA", "ar-BH",
            "ar-OM", "ar-JO", "ar-LB", "ar-IQ", "ar-TN", "ar-DZ", "ar-001");
    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("vi", "Vietnamese"), Map.entry("en", "English"),
            Map.entry("zh-CN", "Simplified Chinese"), Map.entry("zh-TW", "Traditional Chinese"),
            Map.entry("ko-KR", "Korean"), Map.entry("ja-JP", "Japanese"),
            Map.entry("fr-FR", "French"), Map.entry("es-ES", "Spanish"),
            Map.entry("pt-PT", "Portuguese"), Map.entry("de-DE", "German"),
            Map.entry("it-IT", "Italian"),
            Map.entry("ru-RU", "Russian"), Map.entry("th-TH", "Thai"),
            Map.entry("hi-IN", "Hindi"), Map.entry("lo-LA", "Lao"),
            Map.entry("km-KH", "Khmer"), Map.entry("ar-SA", "Arabic"));
    private ReplyLanguages() { }

    public static boolean chineseEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty("blueai.chat.chinese-enabled",
                System.getenv().getOrDefault("APP_CHAT_CHINESE_ENABLED", "true")));
    }

    public static String canonical(String code) {
        if ("ko".equals(code)) code = "ko-KR";
        if ("ja".equals(code)) code = "ja-JP";
        if ("fr".equals(code)) code = "fr-FR";
        if ("es".equals(code) || "es-419".equals(code) || "es-MX".equals(code)) code = "es-ES";
        if ("pt".equals(code) || "pt-BR".equals(code)) code = "pt-PT";
        if ("de".equals(code) || "de-AT".equals(code) || "de-CH".equals(code)) code = "de-DE";
        if ("it".equals(code) || "it-CH".equals(code)) code = "it-IT";
        if ("ru".equals(code)) code = "ru-RU";
        if ("th".equals(code)) code = "th-TH";
        if ("hi".equals(code)) code = "hi-IN";
        if ("lo".equals(code)) code = "lo-LA";
        if ("km".equals(code)) code = "km-KH";
        if (code != null && ARABIC_ALIASES.contains(code)) code = "ar-SA";
        if ("zh-HK".equals(code)) code = "zh-TW";
        if ("zh-TW".equals(code) && !traditionalChineseEnabled()) return "vi";
        if ("th-TH".equals(code) && !thaiEnabled()) return "vi";
        if ("ru-RU".equals(code) && !russianEnabled()) return "vi";
        if ("it-IT".equals(code) && !italianEnabled()) return "vi";
        if ("de-DE".equals(code) && !germanEnabled()) return "vi";
        if ("pt-PT".equals(code) && !portugueseEnabled()) return "vi";
        if ("es-ES".equals(code) && !spanishEnabled()) return "vi";
        if ("fr-FR".equals(code) && !frenchEnabled()) return "vi";
        if ("ja-JP".equals(code) && !japaneseEnabled()) return "vi";
        if ("ko-KR".equals(code) && !koreanEnabled()) return "vi";
        if ("zh-CN".equals(code) && !chineseEnabled()) return "vi";
        if ("hi-IN".equals(code) && !hindiEnabled()) return "vi";
        if ("lo-LA".equals(code) && !laoEnabled()) return "vi";
        if ("km-KH".equals(code) && !khmerEnabled()) return "vi";
        if ("ar-SA".equals(code) && !arabicEnabled()) return "vi";
        return NAMES.containsKey(code == null ? "" : code) ? code : "vi";
    }

    public static boolean koreanEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty("blueai.chat.korean-enabled",
                System.getenv().getOrDefault("APP_CHAT_KOREAN_ENABLED", "true")));
    }

    public static String name(String code) { return NAMES.get(canonical(code)); }

    public static boolean japaneseEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty("blueai.chat.japanese-enabled",
                System.getenv().getOrDefault("APP_CHAT_JAPANESE_ENABLED", "true")));
    }

    public static boolean thaiEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.thai-enabled",
                System.getenv().getOrDefault("APP_CHAT_THAI_ENABLED", "false")));
    }

    public static boolean russianEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.russian-enabled",
                System.getenv().getOrDefault("APP_CHAT_RUSSIAN_ENABLED", "false")));
    }

    public static boolean frenchEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty("blueai.chat.french-enabled",
                System.getenv().getOrDefault("APP_CHAT_FRENCH_ENABLED", "true")));
    }

    public static boolean spanishEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.spanish-enabled",
                System.getenv().getOrDefault("APP_CHAT_SPANISH_ENABLED", "false")));
    }

    public static boolean portugueseEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.portuguese-enabled",
                System.getenv().getOrDefault("APP_CHAT_PORTUGUESE_ENABLED", "false")));
    }

    public static boolean germanEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.german-enabled",
                System.getenv().getOrDefault("APP_CHAT_GERMAN_ENABLED", "false")));
    }

    public static boolean italianEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.italian-enabled",
                System.getenv().getOrDefault("APP_CHAT_ITALIAN_ENABLED", "false")));
    }

    public static boolean traditionalChineseEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.traditional-chinese-enabled",
                System.getenv().getOrDefault("APP_CHAT_TRADITIONAL_CHINESE_ENABLED", "false")));
    }

    public static boolean hindiEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.hindi-enabled",
                System.getenv().getOrDefault("APP_CHAT_HINDI_ENABLED", "false")));
    }

    public static boolean laoEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.lao-enabled",
                System.getenv().getOrDefault("APP_CHAT_LAO_ENABLED", "false")));
    }

    public static boolean khmerEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.khmer-enabled",
                System.getenv().getOrDefault("APP_CHAT_KHMER_ENABLED", "false")));
    }

    public static boolean arabicEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.arabic-enabled",
                System.getenv().getOrDefault("APP_CHAT_ARABIC_ENABLED", "false")));
    }
}
