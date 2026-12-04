package com.blueai.view.rag.chat;

import com.blueai.view.rag.conversation.ConversationMessageResponse;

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
