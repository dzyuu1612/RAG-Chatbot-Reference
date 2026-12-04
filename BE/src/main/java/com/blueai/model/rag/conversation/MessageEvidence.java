package com.blueai.model.rag.conversation;

import com.blueai.view.rag.chat.ConversationContextSourceResponse;
import com.blueai.view.rag.chat.RagSourceResponse;

import java.util.List;

/** Immutable evidence snapshot captured when an answer is generated. */
public record MessageEvidence(
        List<RagSourceResponse> sources,
        List<ConversationContextSourceResponse> contextSources,
        AnswerOrigin origin
) {
    public MessageEvidence {
        sources = sources == null ? List.of() : List.copyOf(sources);
        contextSources = contextSources == null ? List.of() : List.copyOf(contextSources);
    }

    /** Legacy evidence has no origin: never infer a scripted answer from its content. */
    public MessageEvidence(List<RagSourceResponse> sources, List<ConversationContextSourceResponse> contextSources) {
        this(sources, contextSources, null);
    }
}
