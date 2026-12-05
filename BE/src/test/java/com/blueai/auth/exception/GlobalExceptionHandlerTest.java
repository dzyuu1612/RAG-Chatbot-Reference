package com.blueai.auth.exception;

import com.blueai.rag.chat.service.BilingualReplyService;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void russianRateLimitCarriesTheLanguageWithoutChangingTheRetryContract() {
        String key = "blueai.chat.russian-enabled";
        String previous = System.getProperty(key);
        System.setProperty(key, "true");
        try {
            var request = new MockHttpServletRequest("POST", "/api/rag/ask");
            request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "ru");
            var response = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 17L), request);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("ru-RU");
            assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("17");
            assertThat(response.getBody().code()).isEqualTo("RAG_RATE_LIMITED");
            assertThat(response.getBody().message()).contains("Подождите").doesNotContain("original");
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }

    @Test
    void requestBoundChineseLocalizesQuotaErrorsWithoutChangingStatusCodeOrRetryAfter() {
        var request = new MockHttpServletRequest("POST", "/api/rag/ask");
        var previous = RequestContextHolder.getRequestAttributes();
        try {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            BilingualReplyService.bindLanguage(new ReplyLanguagePolicy.State("zh-CN", false));
            assertThat(request.getAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE)).isEqualTo("zh-CN");
            var exception = new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_TOKEN_QUOTA_EXHAUSTED", "Đã hết hạn mức AI.", 73L);
            var response = handler.handleApiException(exception, request);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("73");
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().status()).isEqualTo(429);
            assertThat(response.getBody().code()).isEqualTo(exception.getCode());
            assertThat(response.getBody().message()).isEqualTo("您的 AI 使用额度已用完。请在额度重置后重试。");
            assertThat(response.getBody().path()).isEqualTo("/api/rag/ask");
            assertThat(response.getBody().fieldErrors()).isEmpty();
        } finally {
            RequestContextHolder.setRequestAttributes(previous);
        }
    }

    @Test
    void chineseRuntimeRateLimitsRetainDefaultMinimumAndExplicitRetryAfter() {
        var request = new MockHttpServletRequest();
        request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "zh-CN");
        for (String code : List.of("AI_PROJECT_RATE_LIMITED", "AI_PROVIDER_RATE_LIMITED", "SESSION_TURN_LIMIT", "WIDGET_RATE_LIMITED", "RAG_RATE_LIMITED")) {
            for (Long retryAfter : List.of(-5L, 0L, 1L, 120L)) {
                var response = handler.handleApiException(new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, "original", retryAfter), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo(Long.toString(Math.max(1L, retryAfter)));
                assertThat(response.getBody().code()).isEqualTo(code);
                assertThat(response.getBody().message()).isNotEqualTo("original");
                assertThat(ReplyLanguagePolicy.detect(response.getBody().message())).isEqualTo("zh-CN");
            }
            var defaultRetry = handler.handleApiException(new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, "original"), request);
            assertThat(defaultRetry.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
        }
    }

    @Test
    void chineseNonRateErrorsRetainStatusAndDoNotAddRetryAfter() {
        var request = new MockHttpServletRequest();
        request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "zh-CN");
        for (var entry : Map.of("AI_REQUEST_TOO_LARGE", HttpStatus.PAYLOAD_TOO_LARGE, "REPLY_TRANSLATION_FAILED", HttpStatus.BAD_GATEWAY).entrySet()) {
            var response = handler.handleApiException(new ApiException(entry.getValue(), entry.getKey(), "original", 42L), request);
            assertThat(response.getStatusCode()).isEqualTo(entry.getValue());
            assertThat(response.getHeaders()).doesNotContainKey(HttpHeaders.RETRY_AFTER);
            assertThat(response.getBody().code()).isEqualTo(entry.getKey());
            assertThat(ReplyLanguagePolicy.detect(response.getBody().message())).isEqualTo("zh-CN");
        }
    }

    @Test
    void englishErrorLegacyAndVietnameseOrMissingLanguageArePreserved() {
        var exception = new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_TOKEN_QUOTA_EXHAUSTED", "Đã hết hạn mức AI.", 73L);
        var request = new MockHttpServletRequest();
        assertThat(handler.handleApiException(exception, request).getBody().message()).isEqualTo(exception.getMessage());
        for (Object language : List.of("vi", "sv", 123)) {
            request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, language);
            assertThat(handler.handleApiException(exception, request).getBody().message()).isEqualTo(exception.getMessage());
        }
        request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "en");
        assertThat(handler.handleApiException(exception, request).getBody().message())
                .isEqualTo(BilingualReplyService.englishError(exception.getCode(), exception.getMessage()))
                .isEqualTo("Your AI usage limit has been reached. Please try again after the limit resets.");
        assertThat(BilingualReplyService.localizedError(exception.getCode(), exception.getMessage(), null)).isEqualTo(exception.getMessage());
    }

    @Test
    void unknownErrorsArePreservedInEveryLanguage() {
        for (String language : List.of("vi", "en", "zh-CN")) {
            var request = new MockHttpServletRequest();
            request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, language);
            var exception = new ApiException(HttpStatus.CONFLICT, "CUSTOM_ERROR", "original", 42L);
            var response = handler.handleApiException(exception, request);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getHeaders()).doesNotContainKey(HttpHeaders.RETRY_AFTER);
            assertThat(response.getBody().message()).isEqualTo(exception.getMessage());
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedRateLimitsForFrenchRussianAndThai() {
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        try {
            record LocaleCase(String raw, String canonical, String expectedSnippet) {}
            for (LocaleCase testCase : List.of(
                    new LocaleCase("fr", "fr-FR", "Patientez"),
                    new LocaleCase("fr-FR", "fr-FR", "Patientez"),
                    new LocaleCase("ru", "ru-RU", "Подождите"),
                    new LocaleCase("ru-RU", "ru-RU", "Подождите"),
                    new LocaleCase("th", "th-TH", "กรุณารอ"),
                    new LocaleCase("th-TH", "th-TH", "กรุณารอ"))) {
                for (String code : List.of("RAG_RATE_LIMITED", "WIDGET_RATE_LIMITED")) {
                    var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                    request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, testCase.raw());
                    var response = handler.handleApiException(
                            new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, "original", 29L), request);
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo(testCase.canonical());
                    assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("29");
                    assertThat(response.getBody().code()).isEqualTo(code);
                    assertThat(response.getBody().message()).contains(testCase.expectedSnippet()).doesNotContain("original");
                }
            }

            System.setProperty(ruFlag, "false");
            System.setProperty(thFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "th-TH");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("15");
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForTraditionalChineseWhenEnabled() {
        String twFlag = "blueai.chat.traditional-chinese-enabled";
        String prevTw = System.getProperty(twFlag);
        System.setProperty(twFlag, "true");
        try {
            for (String raw : List.of("zh-TW", "zh-HK")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, raw);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("zh-TW");
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains("過於頻繁").doesNotContain("original");
            }
            System.setProperty(twFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "zh-TW");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevTw == null) System.clearProperty(twFlag); else System.setProperty(twFlag, prevTw);
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForSpanishWhenEnabled() {
        String esFlag = "blueai.chat.spanish-enabled";
        String prevEs = System.getProperty(esFlag);
        System.setProperty(esFlag, "true");
        try {
            for (String raw : List.of("es", "es-419", "es-MX", "es-ES")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, raw);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("es-ES");
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains("demasiado rápido").doesNotContain("original");
            }
            System.setProperty(esFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "es-ES");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevEs == null) System.clearProperty(esFlag); else System.setProperty(esFlag, prevEs);
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForPortugueseWhenEnabled() {
        String ptFlag = "blueai.chat.portuguese-enabled";
        String prevPt = System.getProperty(ptFlag);
        System.setProperty(ptFlag, "true");
        try {
            for (String raw : List.of("pt", "pt-PT", "pt-BR")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, raw);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("pt-PT");
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains("demasiado depressa").doesNotContain("original");
            }
            System.setProperty(ptFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "pt-PT");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevPt == null) System.clearProperty(ptFlag); else System.setProperty(ptFlag, prevPt);
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForGermanWhenEnabled() {
        String deFlag = "blueai.chat.german-enabled";
        String prevDe = System.getProperty(deFlag);
        System.setProperty(deFlag, "true");
        try {
            for (String raw : List.of("de", "de-DE", "de-AT", "de-CH")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, raw);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("de-DE");
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains("zu schnell").doesNotContain("original");
            }
            System.setProperty(deFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "de-DE");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevDe == null) System.clearProperty(deFlag); else System.setProperty(deFlag, prevDe);
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForItalianWhenEnabled() {
        String itFlag = "blueai.chat.italian-enabled";
        String prevIt = System.getProperty(itFlag);
        System.setProperty(itFlag, "true");
        try {
            for (String raw : List.of("it", "it-IT", "it-CH")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, raw);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("it-IT");
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains("troppo velocemente").doesNotContain("original");
            }
            System.setProperty(itFlag, "false");
            var disabledReq = new MockHttpServletRequest("POST", "/api/rag/ask");
            disabledReq.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, "it-IT");
            var disabledRes = handler.handleApiException(
                    new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), disabledReq);
            assertThat(disabledRes.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
            assertThat(disabledRes.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
        } finally {
            if (prevIt == null) System.clearProperty(itFlag); else System.setProperty(itFlag, prevIt);
        }
    }

    @Test
    void emitsContentLanguageAndPreservesRateLimitContractForViEnZhKoJa() {
        for (String locale : List.of("vi", "en", "zh-CN", "ko-KR", "ja-JP")) {
            for (String code : List.of("RAG_RATE_LIMITED", "WIDGET_RATE_LIMITED")) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, locale);
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, code, "original-vi", 42L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo(locale);
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42");
                assertThat(response.getBody().code()).isEqualTo(code);
                if ("vi".equals(locale)) {
                    assertThat(response.getBody().message()).isEqualTo("original-vi");
                } else {
                    assertThat(response.getBody().message()).isNotEqualTo("original-vi");
                }
            }
        }
    }

    @Test
    void emitsContentLanguageAndLocalizedErrorsForHindiLaoKhmerAndArabicWhenEnabled() {
        String hiFlag = "blueai.chat.hindi-enabled";
        String loFlag = "blueai.chat.lao-enabled";
        String kmFlag = "blueai.chat.khmer-enabled";
        String arFlag = "blueai.chat.arabic-enabled";
        String prevHi = System.getProperty(hiFlag);
        String prevLo = System.getProperty(loFlag);
        String prevKm = System.getProperty(kmFlag);
        String prevAr = System.getProperty(arFlag);
        System.setProperty(hiFlag, "true");
        System.setProperty(loFlag, "true");
        System.setProperty(kmFlag, "true");
        System.setProperty(arFlag, "true");
        try {
            record LocaleCase(String raw, String canonical, String expectedSnippet) {}
            for (LocaleCase testCase : List.of(
                    new LocaleCase("hi", "hi-IN", "तेज़ी से"),
                    new LocaleCase("hi-IN", "hi-IN", "तेज़ी से"),
                    new LocaleCase("lo", "lo-LA", "ສົ່ງຂໍ້ຄວາມ"),
                    new LocaleCase("lo-LA", "lo-LA", "ສົ່ງຂໍ້ຄວາມ"),
                    new LocaleCase("km", "km-KH", "ផ្ញើសារ"),
                    new LocaleCase("km-KH", "km-KH", "ផ្ញើសារ"),
                    new LocaleCase("ar", "ar-SA", "بسرعة"),
                    new LocaleCase("ar-SA", "ar-SA", "بسرعة"),
                    new LocaleCase("ar-AE", "ar-SA", "بسرعة"),
                    new LocaleCase("ar-EG", "ar-SA", "بسرعة"),
                    new LocaleCase("ar-001", "ar-SA", "بسرعة"))) {
                var request = new MockHttpServletRequest("POST", "/api/rag/ask");
                request.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, testCase.raw());
                var response = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "original", 21L), request);
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo(testCase.canonical());
                assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("21");
                assertThat(response.getBody().message()).contains(testCase.expectedSnippet()).doesNotContain("original");
            }

            System.setProperty(hiFlag, "false");
            System.setProperty(loFlag, "false");
            System.setProperty(kmFlag, "false");
            System.setProperty(arFlag, "false");
            for (String disabled : List.of("hi-IN", "lo-LA", "km-KH", "ar-SA")) {
                var req = new MockHttpServletRequest("POST", "/api/rag/ask");
                req.setAttribute(BilingualReplyService.LANGUAGE_ATTRIBUTE, disabled);
                var res = handler.handleApiException(
                        new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RAG_RATE_LIMITED", "Quá nhiều yêu cầu.", 15L), req);
                assertThat(res.getHeaders()).doesNotContainKey(HttpHeaders.CONTENT_LANGUAGE);
                assertThat(res.getBody().message()).isEqualTo("Quá nhiều yêu cầu.");
            }
        } finally {
            if (prevHi == null) System.clearProperty(hiFlag); else System.setProperty(hiFlag, prevHi);
            if (prevLo == null) System.clearProperty(loFlag); else System.setProperty(loFlag, prevLo);
            if (prevKm == null) System.clearProperty(kmFlag); else System.setProperty(kmFlag, prevKm);
            if (prevAr == null) System.clearProperty(arFlag); else System.setProperty(arFlag, prevAr);
        }
    }
}
