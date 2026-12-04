package com.blueai.view.rag.conversation;

import com.blueai.model.rag.conversation.Conversation;
import com.blueai.model.rag.conversation.ConversationContextMode;

import java.util.List;

public record ConversationContextSettingsResponse(
        ConversationContextMode mode,
        List<ConversationLinkResponse> links
) {
    public static ConversationContextSettingsResponse from(
            Conversation conversation,
            List<ConversationLinkResponse> links
    ) {
        return new ConversationContextSettingsResponse(conversation.getContextMode(), links);
    }
}
