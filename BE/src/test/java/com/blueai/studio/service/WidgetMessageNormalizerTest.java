package com.blueai.studio.service;

import com.blueai.auth.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WidgetMessageNormalizerTest {

    @Test
    void sanitizeRawStripsZeroWidthAndControlCharsAndRejectsBlankResults() {
        assertThat(WidgetMessageNormalizer.sanitizeRaw("  xin\u200B\u200C\u200D\uFEFF chào\u0007\n\tbạn  "))
                .isEqualTo("xin chào\n\tbạn");

        // NFKC normalizes fullwidth ASCII while preserving standard CJK fullwidth punctuation
        assertThat(WidgetMessageNormalizer.sanitizeRaw("ｅＳＩＭ ５Ｇ")).isEqualTo("eSIM 5G");
        assertThat(WidgetMessageNormalizer.sanitizeRaw("你好，请问如何安装eSIM并连接网络？"))
                .isEqualTo("你好，请问如何安装eSIM并连接网络？");

        assertThatThrownBy(() -> WidgetMessageNormalizer.sanitizeRaw("\u200B\u200C\uFEFF\u0000   "))
                .isInstanceOf(ApiException.class)
                .satisfies(err -> {
                    ApiException apiEx = (ApiException) err;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getCode()).isEqualTo("INVALID_REQUEST");
                });
    }

    @Test
    void canonicalForDuplicateNormalizesZeroWidthWhitespaceCaseAndRepeatedOrTrailingPunctuation() {
        String base = WidgetMessageNormalizer.canonicalForDuplicate("Giá gói eSIM 3.5GB là bao nhiêu?");
        assertThat(base).isEqualTo("giá gói esim 3.5gb là bao nhiêu");

        assertThat(WidgetMessageNormalizer.canonicalForDuplicate("  GIÁ\u200B   gói   ｅＳＩＭ 3.5GB là bao nhiêu???!!  "))
                .isEqualTo(base);
        assertThat(WidgetMessageNormalizer.canonicalForDuplicate("giá gói esim 3.5gb là bao nhiêu...~~~"))
                .isEqualTo(base);
    }
}
