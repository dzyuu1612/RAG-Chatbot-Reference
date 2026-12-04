package com.blueai.view.rag.conversation;

import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationContextMode;

import java.time.Instant;

public record ConversationResponse(
        String id,
        String title,
        ConversationContextMode contextMode,
        Instant createdAt,
        Instant updatedAt
) {

    public static ConversationResponse from(Conversation conversation) {
        return new ConversationResponse(
                conversation.getId(),
                conversation.getTitle(),
                conversation.getContextMode(),
                conversation.getCreatedAt(),
                conversation.getUpdatedAt()
        );
    }
}
