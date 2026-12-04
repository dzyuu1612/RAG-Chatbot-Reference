package com.blueai.model.rag.context;

import com.blueai.model.rag.conversation.MessageRole;

/** A role/content pair after the context budget has been enforced. */
public record ConversationHistoryMessage(MessageRole role, String content) {
}
