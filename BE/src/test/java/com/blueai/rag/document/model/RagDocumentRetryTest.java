package com.blueai.rag.document.model;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RagDocumentRetryTest {

    @Test
    void staleAttemptTokenChangesOnReclaimAndFailureBecomesTerminalAtBound() {
        RagDocument document = new RagDocument(null, "guide.txt", "owner/guide.txt", "text/plain", 10, 800, 100);

        document.markProcessing();
        String firstAttempt = document.getProcessingAttemptId();
        document.markPendingAgain("worker timeout", 3, Duration.ZERO);
        document.markProcessing();
        String secondAttempt = document.getProcessingAttemptId();
        document.markPendingAgain("worker timeout", 3, Duration.ZERO);
        document.markProcessing();
        document.markFailed("permanent parser failure", 3, Duration.ZERO);

        assertThat(firstAttempt).isNotEqualTo(secondAttempt);
        assertThat(document.getAttemptCount()).isEqualTo(3);
        assertThat(document.getProcessingAttemptId()).isNull();
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.FAILED);
    }

    @Test
    void touchProcessingUpdatesLeaseTimestampAndResetForRetryClearsFailureState() {
        RagDocument document = new RagDocument(null, "guide.txt", "owner/guide.txt", "text/plain", 10, 800, 100);

        document.markProcessing();
        Instant initialStartedAt = document.getProcessingStartedAt();
        document.touchProcessing();
        assertThat(document.getProcessingStartedAt()).isNotNull().isAfterOrEqualTo(initialStartedAt);

        document.markFailed("transient rate limit", 1, Duration.ofSeconds(30));
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(document.getAttemptCount()).isEqualTo(1);
        assertThat(document.getFailureReason()).isEqualTo("transient rate limit");
        assertThat(document.getProcessedAt()).isNotNull();

        document.resetForRetry();
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.PENDING_CHUNKING);
        assertThat(document.getAttemptCount()).isZero();
        assertThat(document.getFailureReason()).isNull();
        assertThat(document.getNextAttemptAt()).isNull();
        assertThat(document.getProcessedAt()).isNull();
        assertThat(document.getProducedChunkCount()).isNull();
        assertThat(document.getProcessingStartedAt()).isNull();
        assertThat(document.getProcessingAttemptId()).isNull();
    }
}
