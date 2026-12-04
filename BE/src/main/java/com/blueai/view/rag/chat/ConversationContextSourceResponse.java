package com.blueai.view.rag.chat;

import com.blueai.model.rag.context.ConversationContextSource;

public record ConversationContextSourceResponse(
        String type,
        String conversationId,
        String title,
        String memoryKey
) {
    public static ConversationContextSourceResponse from(ConversationContextSource source) {
        return new ConversationContextSourceResponse(
                source.type().name(),
                source.conversationId(),
                source.title(),
                source.memoryKey()
        );
    }
}
