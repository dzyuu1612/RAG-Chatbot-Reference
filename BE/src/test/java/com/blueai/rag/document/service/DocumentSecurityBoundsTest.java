package com.blueai.rag.document.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.auth.model.User;
import com.blueai.auth.model.UserRole;
import com.blueai.auth.repository.UserRepository;
import com.blueai.rag.document.model.DocumentStatus;
import com.blueai.rag.document.model.RagDocument;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.config.WidgetProtectionProperties;
import com.blueai.studio.service.WidgetProtectionMetrics;
import com.blueai.studio.service.WidgetRateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentSecurityBoundsTest {

    @TempDir
    Path storageDir;

    @Test
    void rejectsChunkOverlapAboveQuarterChunkSizeAndDefaultsSafelyAtMinimumChunkSize() {
        User owner = new User("owner@example.com", "hash", "Owner", UserRole.USER);
        UserRepository users = mock(UserRepository.class);
        RagDocumentRepository documents = mock(RagDocumentRepository.class);
        when(users.findById(owner.getId())).thenReturn(Optional.of(owner));
        when(documents.saveAndFlush(any(RagDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        DocumentService service = new DocumentService(
                users, documents, storageDir.toString(), 20_971_520L, Duration.ofMinutes(10), 3, Duration.ofSeconds(30), 100, 209_715_200L
        );
        MockMultipartFile file = new MockMultipartFile("file", "guide.txt", "text/plain", "safe text".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.upload(owner.getId(), file, 200, 199))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getCode()).isEqualTo("INVALID_CHUNK_OVERLAP");
                });

        assertThatThrownBy(() -> service.upload(owner.getId(), file, 200, 51))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_CHUNK_OVERLAP"));

        var uploaded = service.upload(owner.getId(), file, 200, null);
        assertThat(uploaded.requestedChunkSize()).isEqualTo(200);
        assertThat(uploaded.requestedChunkOverlap()).isEqualTo(50);
    }

    @Test
    void enforcesPerOwnerDocumentCountAndByteQuotasCountingUnpurgedTombstones() throws Exception {
        User owner = new User("quota@example.com", "hash", "Quota User", UserRole.USER);
        UserRepository users = mock(UserRepository.class);
        RagDocumentRepository documents = mock(RagDocumentRepository.class);
        when(users.findById(owner.getId())).thenReturn(Optional.of(owner));

        DocumentService countCapped = new DocumentService(
                users, documents, storageDir.toString(), 20_971_520L, Duration.ofMinutes(10), 3, Duration.ZERO, 2, 10_000L
        );
        MockMultipartFile file = new MockMultipartFile("file", "doc.txt", "text/plain", "123456".getBytes(StandardCharsets.UTF_8));

        when(documents.countUnpurgedByOwnerId(owner.getId())).thenReturn(2L);
        assertThatThrownBy(() -> countCapped.upload(owner.getId(), file, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(apiEx.getCode()).isEqualTo("DOCUMENT_QUOTA_EXCEEDED");
                });

        when(documents.countUnpurgedByOwnerId(owner.getId())).thenReturn(1L);
        when(documents.sumUnpurgedSizeBytesByOwnerId(owner.getId())).thenReturn(9_996L);
        assertThatThrownBy(() -> countCapped.upload(owner.getId(), file, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
                    assertThat(apiEx.getCode()).isEqualTo("DOCUMENT_STORAGE_QUOTA_EXCEEDED");
                });

        verify(documents, never()).saveAndFlush(any());
        try (var paths = Files.walk(storageDir)) {
            assertThat(paths.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void pdfValidatorChecksTrailerWindowEncryptionAndObjectBombs() throws Exception {
        Path valid = storageDir.resolve("valid.pdf");
        Files.writeString(valid, "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF\n", StandardCharsets.ISO_8859_1);
        DocumentContentValidator.validate(valid, ".pdf");

        Path buriedEof = storageDir.resolve("buried.pdf");
        Files.writeString(buriedEof, "%PDF-1.7\n%%EOF\n" + "0".repeat(5000), StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> DocumentContentValidator.validate(buriedEof, ".pdf"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("trailer");

        Path encrypted = storageDir.resolve("encrypted.pdf");
        Files.writeString(encrypted, "%PDF-1.7\n1 0 obj\n<</Encrypt 2 0 R>>\nendobj\n%%EOF\n", StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> DocumentContentValidator.validate(encrypted, ".pdf"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Encrypted");

        Path objectStreamBomb = storageDir.resolve("objstm-bomb.pdf");
        StringBuilder bomb = new StringBuilder("%PDF-1.7\n");
        for (int i = 0; i < 1_002; i++) {
            bomb.append(i).append(" 0 obj <</Type /ObjStm>> endobj\n");
        }
        bomb.append("%%EOF\n");
        Files.writeString(objectStreamBomb, bomb.toString(), StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> DocumentContentValidator.validate(objectStreamBomb, ".pdf"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("object limits");
    }

    @Test
    void uploadEnforcesPerOwnerRateLimitAndLocksOwnerRowBeforeQuotaCheck() {
        User owner = new User("rate-owner@example.com", "hash", "Rate Owner", UserRole.USER);
        User otherOwner = new User("rate-other@example.com", "hash", "Other Owner", UserRole.USER);
        UserRepository users = mock(UserRepository.class);
        RagDocumentRepository documents = mock(RagDocumentRepository.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(users.findById(owner.getId())).thenReturn(Optional.of(owner));
        when(users.findById(otherOwner.getId())).thenReturn(Optional.of(otherOwner));
        when(documents.saveAndFlush(any(RagDocument.class))).thenAnswer(inv -> inv.getArgument(0));

        WidgetRateLimiter rateLimiter = new WidgetRateLimiter(
                null, new WidgetProtectionProperties(), mock(WidgetProtectionMetrics.class));
        DocumentService service = new DocumentService(
                users, documents, storageDir.toString(), 20_971_520L, Duration.ofMinutes(10), 3,
                Duration.ZERO, 100, 209_715_200L, rateLimiter, jdbc
        );
        MockMultipartFile file = new MockMultipartFile("file", "guide.txt", "text/plain",
                "safe text".getBytes(StandardCharsets.UTF_8));

        for (int i = 0; i < 10; i++) {
            service.upload(owner.getId(), file, null, null);
        }

        InOrder order = inOrder(jdbc, documents);
        order.verify(jdbc).queryForList("select id from app_users where id = ? for update", owner.getId());
        order.verify(documents).countUnpurgedByOwnerId(owner.getId());
        verify(jdbc, times(10)).queryForList("select id from app_users where id = ? for update", owner.getId());

        assertThatThrownBy(() -> service.upload(owner.getId(), file, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(apiEx.getCode()).isEqualTo("DOCUMENT_RATE_LIMITED");
                    assertThat(apiEx.getRetryAfterSeconds()).isPositive();
                });

        var otherUpload = service.upload(otherOwner.getId(), file, null, null);
        assertThat(otherUpload.originalFilename()).isEqualTo("guide.txt");
    }

    @Test
    void retryEnforcesPerOwnerRateLimit() throws Exception {
        User owner = new User("retry-rate@example.com", "hash", "Retry Owner", UserRole.USER);
        UserRepository users = mock(UserRepository.class);
        RagDocumentRepository documents = mock(RagDocumentRepository.class);
        when(users.findById(owner.getId())).thenReturn(Optional.of(owner));

        String storageKey = owner.getId() + "/doc-retry.txt";
        Path stored = storageDir.resolve(storageKey);
        Files.createDirectories(stored.getParent());
        Files.writeString(stored, "retryable body", StandardCharsets.UTF_8);

        when(documents.findByIdAndOwner_Id("doc-retry", owner.getId())).thenAnswer(inv -> {
            RagDocument failed = new RagDocument(owner, "doc-retry.txt", storageKey, "text/plain", 14L, 800, 100);
            failed.markProcessing();
            failed.markFailed("transient error", 1, Duration.ZERO);
            assertThat(failed.getStatus()).isEqualTo(DocumentStatus.FAILED);
            return Optional.of(failed);
        });

        WidgetRateLimiter rateLimiter = new WidgetRateLimiter(
                null, new WidgetProtectionProperties(), mock(WidgetProtectionMetrics.class));
        DocumentService service = new DocumentService(
                users, documents, storageDir.toString(), 20_971_520L, Duration.ofMinutes(10), 3,
                Duration.ZERO, 100, 209_715_200L, rateLimiter, null
        );

        for (int i = 0; i < 5; i++) {
            var retried = service.retryFailedDocument(owner.getId(), "doc-retry");
            assertThat(retried.status()).isEqualTo(DocumentStatus.PENDING_CHUNKING);
        }

        assertThatThrownBy(() -> service.retryFailedDocument(owner.getId(), "doc-retry"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(apiEx.getCode()).isEqualTo("DOCUMENT_RATE_LIMITED");
                    assertThat(apiEx.getRetryAfterSeconds()).isPositive();
                });
    }
}
