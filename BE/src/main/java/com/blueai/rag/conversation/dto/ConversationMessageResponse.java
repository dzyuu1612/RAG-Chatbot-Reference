package com.blueai.rag.conversation.dto;

import com.blueai.rag.conversation.model.ConversationMessage;
import com.blueai.rag.conversation.model.MessageRole;
import com.blueai.rag.conversation.model.MessageEvidence;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

public record ConversationMessageResponse(
        String id, MessageRole role, String content, Instant createdAt, MessageEvidence evidence,
        com.blueai.rag.conversation.model.AnswerStatus answerStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL) String feedback
) {

    public ConversationMessageResponse {
        answerStatus = answerStatus == null ? com.blueai.rag.conversation.model.AnswerStatus.ANSWERED : answerStatus;
        if (role == MessageRole.ASSISTANT)
            content = com.blueai.studio.dto.PublicAnswerText.toPlainText(content);
        if (feedback == null && evidence != null) {
            feedback = evidence.feedback();
        }
    }

    public ConversationMessageResponse(String id, MessageRole role, String content, Instant createdAt, MessageEvidence evidence) {
        this(id, role, content, createdAt, evidence, com.blueai.rag.conversation.model.AnswerStatus.ANSWERED,
                evidence == null ? null : evidence.feedback());
    }

    public ConversationMessageResponse(
            String id, MessageRole role, String content, Instant createdAt, MessageEvidence evidence,
            com.blueai.rag.conversation.model.AnswerStatus answerStatus
    ) {
        this(id, role, content, createdAt, evidence, answerStatus,
                evidence == null ? null : evidence.feedback());
    }

    public static ConversationMessageResponse from(ConversationMessage message) {
        return new ConversationMessageResponse(
                message.getId(),
                message.getRole(),
                message.getContent(),
                message.getCreatedAt(),
                message.getEvidence(),
                message.getAnswerStatus(),
                message.getEvidence() == null ? null : message.getEvidence().feedback()
        );
    }

    public ConversationMessageResponse withoutDocumentSources() {
        if (evidence == null || evidence.sources().isEmpty()) {
            return this;
        }
        return new ConversationMessageResponse(
                id,
                role,
                content,
                createdAt,
                new MessageEvidence(List.of(), evidence.contextSources(), evidence.origin(), evidence.feedback()),
                answerStatus,
                feedback
        );
    }
}
