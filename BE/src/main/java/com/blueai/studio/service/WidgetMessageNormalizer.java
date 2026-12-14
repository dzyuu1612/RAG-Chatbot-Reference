package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalizes widget runtime user messages before persistence/LLM dispatch and
 * computes a canonical form for duplicate-spam detection.
 */
public final class WidgetMessageNormalizer {

    private static final Pattern FORMAT_AND_NON_WHITESPACE_CTRL =
            Pattern.compile("\\p{Cf}|[\\p{Cc}&&[^\\t\\n\\r]]");
    private static final Pattern REPEATED_PUNCTUATION = Pattern.compile("[?!.,…~]{2,}");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[\\s?!.,…~]+$");

    private WidgetMessageNormalizer() {
    }

    /**
     * Applies NFKC normalization (while preserving standard CJK fullwidth
     * sentence punctuation such as {@code ，？}), strips invisible format chars
     * ({@code \p{Cf}}) and non-tab/newline control chars ({@code \p{Cc}}), and trims.
     *
     * @throws ApiException 400 {@code INVALID_REQUEST} if the resulting text is blank
     */
    public static String sanitizeRaw(String message) {
        if (message == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Tin nhắn không được để trống.");
        }
        String normalized = nfkcPreservingCjkPunctuation(message);
        String stripped = FORMAT_AND_NON_WHITESPACE_CTRL.matcher(normalized).replaceAll("").trim();
        if (stripped.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Tin nhắn không được để trống.");
        }
        return stripped;
    }

    /**
     * Canonicalizes a message for duplicate detection so zero-width characters,
     * casing, extra whitespace, and trailing/repeated punctuation cannot bypass
     * duplicate replay protection.
     */
    public static String canonicalForDuplicate(String message) {
        if (message == null) {
            return "";
        }
        String normalized = Normalizer.normalize(message, Normalizer.Form.NFKC);
        String stripped = FORMAT_AND_NON_WHITESPACE_CTRL.matcher(normalized).replaceAll("")
                .toLowerCase(Locale.ROOT);
        String noRepeatedPunct = REPEATED_PUNCTUATION.matcher(stripped).replaceAll("");
        String collapsed = WHITESPACE_RUN.matcher(noRepeatedPunct).replaceAll(" ").trim();
        String withoutTrailing = TRAILING_PUNCTUATION.matcher(collapsed).replaceAll("");
        return WHITESPACE_RUN.matcher(withoutTrailing).replaceAll(" ").trim();
    }

    private static String nfkcPreservingCjkPunctuation(String input) {
        StringBuilder out = new StringBuilder(input.length());
        int start = 0;
        for (int i = 0; i < input.length(); i++) {
            if (isCjkFullwidthPunctuation(input.charAt(i))) {
                if (i > start) {
                    out.append(Normalizer.normalize(input.substring(start, i), Normalizer.Form.NFKC));
                }
                out.append(input.charAt(i));
                start = i + 1;
            }
        }
        if (start < input.length()) {
            out.append(Normalizer.normalize(input.substring(start), Normalizer.Form.NFKC));
        }
        return out.toString();
    }

    private static boolean isCjkFullwidthPunctuation(char ch) {
        return ch == '\uFF01' || ch == '\uFF08' || ch == '\uFF09'
                || ch == '\uFF0C' || ch == '\uFF1A' || ch == '\uFF1B' || ch == '\uFF1F';
    }
}
