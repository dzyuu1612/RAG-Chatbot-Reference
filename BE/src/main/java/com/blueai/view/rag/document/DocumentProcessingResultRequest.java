package com.blueai.view.rag.document;

import com.blueai.model.rag.document.DocumentStatus;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;

public record DocumentProcessingResultRequest(
        @NotBlank String attemptId,
        @NotNull DocumentStatus status,
        @Min(0) Integer producedChunkCount,
        @Size(max = 1_000) String failureReason
) {
}
