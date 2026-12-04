package com.blueai.view.rag.conversation;

import com.blueai.model.rag.conversation.ConversationContextMode;
import jakarta.validation.constraints.NotNull;

public record ConversationContextSettingsRequest(@NotNull ConversationContextMode mode) {
}
