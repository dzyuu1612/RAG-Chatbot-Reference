package com.blueai.rag.chat.service;

import java.util.Map;

/** Registry shared by detection and output. Stored locale strings remain backward compatible. */
public final class ReplyLanguages {
    private static final Map<String, String> NAMES = Map.of(
            "vi", "Vietnamese", "en", "English", "zh-CN", "Simplified Chinese", "zh-TW", "Traditional Chinese",
            "ko-KR", "Korean", "ja-JP", "Japanese", "fr-FR", "French", "ru-RU", "Russian", "th-TH", "Thai");
    private ReplyLanguages() { }

    public static boolean chineseEnabled() {
        return !"false".equalsIgnoreCase(System.getProperty("blueai.chat.chinese-enabled",
                System.getenv().getOrDefault("APP_CHAT_CHINESE_ENABLED", "true")));
    }

    public static String canonical(String code) {
        if ("ko".equals(code)) code = "ko-KR";
        if ("ja".equals(code)) code = "ja-JP";
        if ("fr".equals(code)) code = "fr-FR";
        if ("ru".equals(code)) code = "ru-RU";
        if ("th".equals(code)) code = "th-TH";
        if ("zh-HK".equals(code)) code = "zh-TW";
        if ("zh-TW".equals(code) && !traditionalChineseEnabled()) return "vi";
        if ("th-TH".equals(code) && !thaiEnabled()) return "vi";
        if ("ru-RU".equals(code) && !russianEnabled()) return "vi";
        if ("fr-FR".equals(code) && !frenchEnabled()) return "vi";
        if ("ja-JP".equals(code) && !japaneseEnabled()) return "vi";
        if ("ko-KR".equals(code) && !koreanEnabled()) return "vi";
        if ("zh-CN".equals(code) && !chineseEnabled()) return "vi";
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

    public static boolean traditionalChineseEnabled() {
        return "true".equalsIgnoreCase(System.getProperty("blueai.chat.traditional-chinese-enabled",
                System.getenv().getOrDefault("APP_CHAT_TRADITIONAL_CHINESE_ENABLED", "false")));
    }
}
