package com.blueai.model.rag.conversation;

import com.blueai.view.rag.chat.ConversationContextSourceResponse;
import com.blueai.view.rag.chat.RagSourceResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageEvidenceConverterTest {
    private final MessageEvidenceConverter converter = new MessageEvidenceConverter();

    @Test
    void readsLegacyJsonWithoutInventingAnswerOrigin() {
        MessageEvidence legacy = converter.convertToEntityAttribute("{\"sources\":[],\"contextSources\":[]}");
        assertThat(legacy.sources()).isEmpty();
        assertThat(legacy.contextSources()).isEmpty();
        assertThat(legacy.origin()).isNull();
    }

    @Test
    void roundTripsAllServerAnswerOrigins() {
        for (AnswerOrigin origin : AnswerOrigin.values()) {
            MessageEvidence evidence = new MessageEvidence(List.of(), List.of(), origin);
            assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(evidence)))
                    .isEqualTo(evidence);
        }
    }

    @Test
    void roundTripsUnicodeEvidenceAndKeepsLegacyRowsReadable() {
        MessageEvidence evidence = new MessageEvidence(
                List.of(new RagSourceResponse("doc", "Kiến thức.csv", "chunk", 0.8,
                        "Bật chuyển vùng dữ liệu", "ENTERPRISE", "APPROVED")),
                List.of(new ConversationContextSourceResponse("USER_MEMORY", null, "Ghi nhớ", "style")));
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(evidence))).isEqualTo(evidence);
        assertThat(converter.convertToEntityAttribute(null)).isNull();
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
    }

    @Test
    void rejectsMalformedEvidenceWithoutLeakingItsContents() {
        assertThatThrownBy(() -> converter.convertToEntityAttribute("private broken evidence"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Stored message evidence is invalid.");
    }

    @Test
    void userMessagesCannotCarryTrustedEvidence() {
        ConversationMessage message = new ConversationMessage(null, MessageRole.USER, "claim",
                new MessageEvidence(List.of(), List.of()));
        assertThat(message.getEvidence()).isNull();
    }
}
