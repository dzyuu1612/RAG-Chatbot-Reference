package com.blueai.rag.chat.guard;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ChatInputGuardTest {

    @Test
    void sanitizeAppliesNfkcAndStripsFormatAndControlCharsWhileKeepingWhitespace() {
        String raw = " \u200B\uFEFFａｓｄｆ\u0007\t\n１０GB\u200C ";
        assertThat(ChatInputGuard.sanitize(raw)).isEqualTo("asdf\t\n10GB");
        assertThat(ChatInputGuard.sanitize(null)).isNull();
    }

    @Test
    void pureEmojiPunctuationAndZeroWidthOnlyInputsShortCircuit() {
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("😊👍❓")).isTrue();
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("😊\u200B👍")).isTrue();
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("\u200B\u200C\uFEFF")).isTrue();
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("???!!!...")).isTrue();

        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("   \t\n ")).isFalse();
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("10GB")).isFalse();
        assertThat(ChatInputGuard.isPureEmojiOrPunctuation("１０GB")).isFalse();
    }

    @Test
    void detectsZeroWidthFullwidthHomoglyphAndMixedShortTokenGibberish() {
        assertThat(ChatInputGuard.isGibberish("a\u200Bs\u200Bd\u200Bf\u200Bg\u200Bh\u200Bj\u200Bk\u200Bl")).isTrue();
        assertThat(ChatInputGuard.isGibberish("ａｓｄｆｇｈｊｋｌ")).isTrue();
        assertThat(ChatInputGuard.isGibberish("asdfghjkl qwerty zxcvbnm а")).isTrue();
        assertThat(ChatInputGuard.isGibberish("hi asdfghjkl qqqqqq zxcvbnm")).isTrue();
        assertThat(ChatInputGuard.isGibberish("ok qwerty asdfghjkl zxcvbnm")).isTrue();
        assertThat(ChatInputGuard.isGibberish("qqqqqq")).isTrue();
    }

    @Test
    void detectsRepetitiveWordSpamByConsecutiveAndFrequencyThresholds() {
        assertThat(ChatInputGuard.isGibberish("ok ok ok ok ok ok ok ok")).isTrue();
        assertThat(ChatInputGuard.isGibberish("esim esim esim esim esim esim esim esim")).isTrue();
        assertThat(ChatInputGuard.isGibberish("spam a spam b spam spam spam spam spam spam spam spam")).isTrue();
    }

    @Test
    void preservesZeroFalsePositivesOnLegitimateQuestionsSkusAndMultilingualInputs() {
        assertThat(ChatInputGuard.isGibberish("Cho mình hỏi gói eSIM Nhật Bản 7 ngày giá bao nhiêu?")).isFalse();
        assertThat(ChatInputGuard.isGibberish("Tôi muốn mua eSIM đi Pháp và Đức 10 ngày")).isFalse();
        assertThat(ChatInputGuard.isGibberish("What is the property value and cancellation policy?")).isFalse();
        assertThat(ChatInputGuard.isGibberish("BLU-ESIM-JP-7D")).isFalse();
        assertThat(ChatInputGuard.isGibberish("iPhone 15 Pro")).isFalse();
        assertThat(ChatInputGuard.isGibberish("*#06#")).isFalse();
        assertThat(ChatInputGuard.isGibberish("SKU: JP-10GB")).isFalse();
        assertThat(ChatInputGuard.isGibberish("東京のeSIMプランはありますか？")).isFalse();
        assertThat(ChatInputGuard.isGibberish("eSIM в Японию")).isFalse();
        assertThat(ChatInputGuard.isGibberish("10 ГБ")).isFalse();
        assertThat(ChatInputGuard.isGibberish("안녕하세요 eSIM")).isFalse();
        assertThat(ChatInputGuard.isGibberish("Gói Nhật 7 ngày: 1GB 150k, 2GB 250k, 3GB 350k, 5GB 450k, 10GB 650k")).isFalse();
    }

    @Test
    void needsLocaleBeforeQuotaNormalizesZeroWidthAndFullwidthInputs() {
        String ruFlag = "blueai.chat.russian-enabled";
        String prevRu = System.getProperty(ruFlag);
        System.setProperty(ruFlag, "true");
        try {
            assertThat(ChatInputGuard.needsLocaleBeforeQuota("\u200B10 GB\u200B")).isTrue();
            assertThat(ChatInputGuard.needsLocaleBeforeQuota("１０ GB")).isTrue();
        } finally {
            if (prevRu == null) {
                System.clearProperty(ruFlag);
            } else {
                System.setProperty(ruFlag, prevRu);
            }
        }
    }
}
