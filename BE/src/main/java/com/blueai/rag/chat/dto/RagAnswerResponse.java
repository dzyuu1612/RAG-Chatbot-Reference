package com.blueai.rag.chat.dto;

import com.blueai.rag.conversation.dto.ConversationMessageResponse;

import java.util.List;

public record RagAnswerResponse(
        ConversationMessageResponse userMessage,
        ConversationMessageResponse assistantMessage,
        List<RagSourceResponse> sources,
        List<ConversationContextSourceResponse> contextSources
) {
    public RagAnswerResponse withoutDocumentSources() {
        return new RagAnswerResponse(
                userMessage == null ? null : userMessage.withoutDocumentSources(),
                assistantMessage == null ? null : assistantMessage.withoutDocumentSources(),
                List.of(),
                contextSources
        );
    }
}
