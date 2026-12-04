package com.blueai.model.rag.context;

import com.blueai.model.rag.memory.UserMemory;

import java.util.List;

public record ResolvedConversationContext(
        String retrievalQuery,
        List<ConversationHistoryMessage> recentHistory,
        String conversationSummary,
        List<UserMemory> memories,
        List<ConversationContextFragment> relatedContexts,
        List<ConversationContextSource> sources,
        boolean contextRecall
) {
}
