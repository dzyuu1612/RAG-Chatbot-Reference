package com.blueai.view.rag.conversation;

import java.util.List;

public record ConversationPageResponse(
        List<ConversationResponse> items,
        int page,
        int size,
        long totalItems,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {
}
