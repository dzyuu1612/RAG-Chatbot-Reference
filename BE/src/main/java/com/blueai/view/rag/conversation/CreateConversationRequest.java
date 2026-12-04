package com.blueai.view.rag.conversation;

import jakarta.validation.constraints.Size;

public record CreateConversationRequest(@Size(max = 150) String title) {
}
