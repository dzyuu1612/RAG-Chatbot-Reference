package com.blueai.rag.conversation.model;

import com.blueai.rag.chat.dto.ConversationContextSourceResponse;
import com.blueai.rag.chat.dto.RagSourceResponse;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** Immutable evidence snapshot captured when an answer is generated. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MessageEvidence(
        List<RagSourceResponse> sources,
        List<ConversationContextSourceResponse> contextSources,
        AnswerOrigin origin,
        String feedback
) {
    public MessageEvidence {
        sources = sources == null ? List.of() : List.copyOf(sources);
        contextSources = contextSources == null ? List.of() : List.copyOf(contextSources);
    }

    /** Legacy evidence has no origin: never infer a scripted answer from its content. */
    public MessageEvidence(List<RagSourceResponse> sources, List<ConversationContextSourceResponse> contextSources) {
        this(sources, contextSources, null, null);
    }

    public MessageEvidence(List<RagSourceResponse> sources, List<ConversationContextSourceResponse> contextSources, AnswerOrigin origin) {
        this(sources, contextSources, origin, null);
    }

    public MessageEvidence withFeedback(String value) {
        return new MessageEvidence(sources, contextSources, origin, value);
    }
}
