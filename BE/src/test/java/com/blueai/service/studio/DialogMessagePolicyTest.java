package com.blueai.service.studio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.assertj.core.api.Assertions.assertThat;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class DialogMessagePolicyTest {
    @Test
    void recognizesRussianAndThaiGreetings() {
        for (String greeting : java.util.List.of("привет", "здравствуйте", "добрый день", "สวัสดีค่ะ", "สวัสดีครับ", "สวัสดี")) {
            String normalized = DialogRuntimeService.normalize(greeting);
            assertThat(DialogMessagePolicy.isGreetingOnly(normalized))
                    .as("greeting: %s (normalized='%s')", greeting, normalized)
                    .isTrue();
            assertThat(DialogMessagePolicy.isIndependentRequest(greeting, normalized, false)).isFalse();
        }
    }

    @Test
    void routesSubstantiveRussianAndExpandedThaiQuestionsToCoreWithoutTrappingLanguageSwitchesOrSlots() {
        String ruFlag = "blueai.chat.russian-enabled";
        String thFlag = "blueai.chat.thai-enabled";
        String prevRu = System.getProperty(ruFlag);
        String prevTh = System.getProperty(thFlag);
        System.setProperty(ruFlag, "true");
        System.setProperty(thFlag, "true");
        try {
            for (String ruQuestion : java.util.List.of(
                    "Как установить eSIM?",
                    "Нет интернета после установки eSIM",
                    "Сколько стоит eSIM для Японии")) {
                assertThat(DialogMessagePolicy.isIndependentRequest(ruQuestion, DialogRuntimeService.normalize(ruQuestion), false))
                        .as("russian independent request: %s", ruQuestion)
                        .isTrue();
            }
            for (String ruNonQuestion : java.util.List.of("Ответьте по-русски", "Да", "7 дней")) {
                assertThat(DialogMessagePolicy.isIndependentRequest(ruNonQuestion, DialogRuntimeService.normalize(ruNonQuestion), false))
                        .as("russian non-independent: %s", ruNonQuestion)
                        .isFalse();
            }
            for (String thQuestion : java.util.List.of(
                    "ไม่มีเน็ตเลยค่ะ",
                    "เน็ตไม่ขึ้นต้องทำยังไง",
                    "เชื่อมต่อไม่ได้ค่ะ",
                    "รุ่นนี้รองรับไหมคะ")) {
                assertThat(DialogMessagePolicy.isIndependentRequest(thQuestion, DialogRuntimeService.normalize(thQuestion), false))
                        .as("thai independent request: %s", thQuestion)
                        .isTrue();
            }
            assertThat(DialogMessagePolicy.isIndependentRequest("ตอบเป็นภาษาไทยค่ะ", DialogRuntimeService.normalize("ตอบเป็นภาษาไทยค่ะ"), false))
                    .isFalse();
        } finally {
            if (prevRu == null) System.clearProperty(ruFlag); else System.setProperty(ruFlag, prevRu);
            if (prevTh == null) System.clearProperty(thFlag); else System.setProperty(thFlag, prevTh);
        }
    }
}
