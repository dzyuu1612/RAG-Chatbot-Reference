package com.blueai.view.rag.conversation;

import com.blueai.model.rag.conversation.ConversationMessage;
import com.blueai.model.rag.conversation.MessageRole;
import com.blueai.model.rag.conversation.MessageEvidence;

import java.time.Instant;
import java.util.List;

public record ConversationMessageResponse(
        String id, MessageRole role, String content, Instant createdAt, MessageEvidence evidence,
        com.blueai.model.rag.conversation.AnswerStatus answerStatus
) {

    public ConversationMessageResponse {
        answerStatus = answerStatus == null ? com.blueai.model.rag.conversation.AnswerStatus.ANSWERED : answerStatus;
        if (role == MessageRole.ASSISTANT)
            content = com.blueai.view.studio.PublicAnswerText.toPlainText(content);
    }

    public ConversationMessageResponse(String id, MessageRole role, String content, Instant createdAt, MessageEvidence evidence) {
        this(id, role, content, createdAt, evidence, com.blueai.model.rag.conversation.AnswerStatus.ANSWERED);
    }

    public static ConversationMessageResponse from(ConversationMessage message) {
        return new ConversationMessageResponse(
                message.getId(),
                message.getRole(),
                message.getContent(),
                message.getCreatedAt(),
                message.getEvidence(), message.getAnswerStatus()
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
                new MessageEvidence(List.of(), evidence.contextSources(), evidence.origin()),
                answerStatus
        );
    }
}
