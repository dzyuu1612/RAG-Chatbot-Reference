package com.blueai.product.locale;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductQuantities;
import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded Traditional Chinese (zh-TW / zh-HK) sales input adapters feeding shared catalogue constraints. */
public final class TraditionalChineseSalesInput {
    public static final String UNCONFIRMED_MONEY = "__blueai_unconfirmed_tc_money__";

    private static final Pattern NON_DESTINATION_PHRASES = Pattern.compile(
            "(?i)(?<![a-z])(?:nt|hk)\\$"
                    + "|越南盾|越盾|新加坡幣|新加坡元|新幣|澳大利亞元|澳大利亞幣|澳幣|澳洲元|加拿大元|加拿大幣|紐西蘭元|紐西蘭幣|瑞士法郎|泰國銖|泰銖"
                    + "|(?:臺灣|台灣|香港|澳門)?(?:繁體|正體|簡體)?(?:中文|華語|國語|廣東話|粵語)"
                    + "|(?:越南|日|韓|英|法|俄|泰|德|西班牙|義大利|葡萄牙)(?:語|文)"
                    + "|(?:台灣|臺灣|香港|澳門|中國|日本|韓國|越南|泰國|美國|英國|法國|德國|加拿大|澳洲|紐西蘭|新加坡)人");

    private static final Pattern NT_DOLLAR = Pattern.compile("(?<![a-z])nt\\$\\s*");
    private static final Pattern HK_DOLLAR = Pattern.compile("(?<![a-z])hk\\$\\s*");
    private static final Pattern CURRENCY_WORDS = Pattern.compile(
            "新台幣|新臺幣|台幣|臺幣|港幣|港元|越南盾|越盾|美金|美元|歐元|日幣|日圓|韓幣|韓元|韓圜|人民幣");

    private static final String CURRENCY_CODES = "twd|hkd|vnd|usd|eur|jpy|krw|cny";
    private static final String CHINESE_DIGITS = "零〇一二兩两三四五六七八九十百";
    private static final String MONEY_NUM_CHARS = "0-9.," + CHINESE_DIGITS + "萬万千百\\s";
    private static final String MONEY_NUM_END = "0-9" + CHINESE_DIGITS + "萬万千百";
    private static final String MONEY_PREFIX_CTX = "(?:(?:" + CURRENCY_CODES + "|預算|预算|不超過|不超过|低於|低于|上限|budget|under|max|maximum|at\\s+most|no\\s+more\\s+than)\\s*[:：]?\\s*|[$€¥]\\s*)";
    private static final Pattern MONEY_SUFFIX_CTX = Pattern.compile("^\\s*(?:" + CURRENCY_CODES + "|以內|以内|以下)");
    private static final Pattern MONEY_PREFIX_PATTERN = Pattern.compile(MONEY_PREFIX_CTX + "$");
    private static final Pattern MONEY_EXPRESSION = Pattern.compile(
            "(?<![a-z0-9." + CHINESE_DIGITS + "萬万千百])"
                    + "(?=[0-9" + CHINESE_DIGITS + "])"
                    + "(?=[" + MONEY_NUM_CHARS + "]*[萬万千百])"
                    + "[" + MONEY_NUM_CHARS + "]*[" + MONEY_NUM_END + "]"
                    + "(?!" + "\\s*(?:人|天|日|週|周|月|年|張|张|個|个|gb|mb|tb|days?|weeks?|months?|people))");
    private static final Pattern COMPOSITE_MONEY = Pattern.compile(
            "(?=[0-9" + CHINESE_DIGITS + "]+(?:[萬万]|千|百))"
                    + "(?:([0-9" + CHINESE_DIGITS + "]+)[萬万])?"
                    + "(?:([0-9" + CHINESE_DIGITS + "]+)千)?"
                    + "(?:([0-9" + CHINESE_DIGITS + "]+)百)?"
                    + "([0-9" + CHINESE_DIGITS + "]+)?");
    private static final Pattern DECIMAL_MONEY = Pattern.compile("(\\d+\\.\\d+)([萬万]|千|百)");

    private TraditionalChineseSalesInput() { }

    public static String destinationText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // Mask currency suffixes, language names, and nationality phrases with spaces
        // so character offsets remain aligned for exclusion rules.
        var matcher = NON_DESTINATION_PHRASES.matcher(text);
        return matcher.replaceAll(m -> " ".repeat(m.group().length()));
    }

    public static String money(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String normalized = ProductCatalogService.normalize(text);
        if (normalized.contains(ThaiSalesInput.UNCONFIRMED_CURRENCY)
                || normalized.contains(RussianSalesInput.UNCONFIRMED_CURRENCY)
                || normalized.contains(JapaneseSalesInput.UNCONFIRMED_MONEY)) {
            return text;
        }
        boolean hasChineseCurrency = CURRENCY_WORDS.matcher(normalized).find();
        String replaced = NT_DOLLAR.matcher(normalized).replaceAll(" twd ");
        replaced = HK_DOLLAR.matcher(replaced).replaceAll(" hkd ");
        replaced = CURRENCY_WORDS.matcher(replaced).replaceAll(m -> " " + mapCurrency(m.group()) + " ");
        if (!hasChineseCurrency && replaced.indexOf('萬') < 0 && !replaced.contains("twd") && !replaced.contains("hkd")
                && !replaced.contains("以內")) {
            return text;
        }
        var expr = MONEY_EXPRESSION.matcher(replaced);
        StringBuilder expanded = new StringBuilder();
        while (expr.find()) {
            String rawMatch = expr.group();
            boolean hasTraditionalWan = rawMatch.indexOf('萬') >= 0;
            String before = replaced.substring(0, expr.start());
            String after = replaced.substring(expr.end());
            boolean hasMoneyContext = MONEY_SUFFIX_CTX.matcher(after).find()
                    || MONEY_PREFIX_PATTERN.matcher(before).find()
                    || (before.isBlank() && after.matches("[.!。\\s]*"));
            if (!hasMoneyContext || (!hasTraditionalWan && !hasChineseCurrency)) {
                expr.appendReplacement(expanded, Matcher.quoteReplacement(rawMatch));
                continue;
            }
            String compact = rawMatch.replaceAll("\\s+", "");
            String expandedValue = expandComposite(compact);
            expr.appendReplacement(expanded, Matcher.quoteReplacement(expandedValue == null ? " " + UNCONFIRMED_MONEY + " " : " " + expandedValue + " "));
        }
        expr.appendTail(expanded);
        return expanded.toString().replaceAll("\\h+", " ").strip();
    }

    private static String mapCurrency(String token) {
        return switch (token) {
            case "新台幣", "新臺幣", "台幣", "臺幣" -> "twd";
            case "港幣", "港元" -> "hkd";
            case "越南盾", "越盾" -> "vnd";
            case "美金", "美元" -> "usd";
            case "歐元" -> "eur";
            case "日幣", "日圓" -> "jpy";
            case "韓幣", "韓元", "韓圜" -> "krw";
            case "人民幣" -> "cny";
            default -> token;
        };
    }

    private static String expandComposite(String compact) {
        var composite = COMPOSITE_MONEY.matcher(compact);
        if (composite.matches()) {
            BigDecimal total = BigDecimal.ZERO;
            int lastScale = 0;
            int[] scales = {10000, 1000, 100, 1};
            for (int i = 1; i <= 4; i++) {
                String group = composite.group(i);
                if (group == null) {
                    continue;
                }
                BigDecimal part = parsePart(group);
                if (part == null) {
                    return null;
                }
                int bound = i == 4 ? lastScale : lastScale > 0 ? 10 : 0;
                if (part.precision() > 30 || (bound > 0 && part.compareTo(BigDecimal.valueOf(bound)) >= 0)) {
                    return null;
                }
                total = total.add(part.multiply(BigDecimal.valueOf(scales[i - 1])));
                lastScale = scales[i - 1];
            }
            return total.stripTrailingZeros().toPlainString();
        }
        var decimal = DECIMAL_MONEY.matcher(compact);
        if (decimal.matches()) {
            int scale = switch (decimal.group(2)) {
                case "萬", "万" -> 10000;
                case "千" -> 1000;
                default -> 100;
            };
            return new BigDecimal(decimal.group(1)).multiply(BigDecimal.valueOf(scale))
                    .stripTrailingZeros().toPlainString();
        }
        return null;
    }

    private static BigDecimal parsePart(String token) {
        if (token.matches("\\d+")) {
            return new BigDecimal(token);
        }
        if (token.matches("[零〇一二兩两三四五六七八九]+")) {
            StringBuilder digits = new StringBuilder();
            for (char ch : token.toCharArray()) {
                int val = switch (ch) {
                    case '零', '〇' -> 0;
                    case '一' -> 1;
                    case '二', '兩', '两' -> 2;
                    case '三' -> 3;
                    case '四' -> 4;
                    case '五' -> 5;
                    case '六' -> 6;
                    case '七' -> 7;
                    case '八' -> 8;
                    case '九' -> 9;
                    default -> -1;
                };
                if (val < 0) {
                    return null;
                }
                digits.append(val);
            }
            return new BigDecimal(digits.toString());
        }
        Integer chinese = ProductQuantities.number(token.replace('两', '兩'));
        return chinese == null ? null : BigDecimal.valueOf(chinese);
    }
}
