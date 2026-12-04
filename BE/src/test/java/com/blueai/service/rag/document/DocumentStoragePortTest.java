package com.blueai.service.rag.document;

import com.blueai.config.auth.ApiException;
import com.blueai.config.rag.DocumentStorageConfiguration;
import com.blueai.model.auth.User;
import com.blueai.model.auth.UserRole;
import com.blueai.model.rag.document.DocumentStatus;
import com.blueai.model.rag.document.RagDocument;
import com.blueai.repository.auth.UserRepository;
import com.blueai.repository.rag.document.RagDocumentRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentStoragePortTest {

    @TempDir
    Path tempDir;

    private HttpServer mockS3Server;
    private String s3Endpoint;
    private final Map<String, byte[]> bucketObjects = new ConcurrentHashMap<>();
    private final List<String> recordedAuthHeaders = new CopyOnWriteArrayList<>();

    private static final String TEST_BUCKET = "blueai-docs-bucket";
    private static final String TEST_REGION = "ap-southeast-1";
    private static final String TEST_ACCESS_KEY = "AKIAIOSFODNN7EXAMPLE";
    private static final String TEST_SECRET_KEY = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
    private static final Instant FIXED_INSTANT = Instant.parse("2026-12-05T00:30:00Z");

    @BeforeEach
    void startMockS3() throws IOException {
        bucketObjects.clear();
        recordedAuthHeaders.clear();
        mockS3Server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = mockS3Server.getAddress().getPort();
        s3Endpoint = "http://127.0.0.1:" + port;

        mockS3Server.createContext("/", this::handleS3Exchange);
        mockS3Server.start();
    }

    @AfterEach
    void stopMockS3() {
        if (mockS3Server != null) {
            mockS3Server.stop(0);
        }
    }

    @Test
    void localFileAdapterStoresReadsStreamsDeletesAndBlocksPathTraversal() throws Exception {
        LocalFileDocumentStorageAdapter adapter = new LocalFileDocumentStorageAdapter(tempDir.resolve("local-store"));
        byte[] content = "Local storage PDPA document".getBytes(StandardCharsets.UTF_8);

        assertThat(adapter.exists("owner-1/doc-1.txt")).isFalse();
        adapter.store("owner-1/doc-1.txt", content, "text/plain");
        assertThat(adapter.exists("owner-1/doc-1.txt")).isTrue();
        assertThat(adapter.readBytes("owner-1/doc-1.txt")).isEqualTo(content);

        try (InputStream stream = adapter.openStream("owner-1/doc-1.txt")) {
            assertThat(stream.readAllBytes()).isEqualTo(content);
        }

        assertThat(adapter.delete("owner-1/doc-1.txt")).isTrue();
        assertThat(adapter.exists("owner-1/doc-1.txt")).isFalse();

        assertThatThrownBy(() -> adapter.readBytes("owner-1/doc-1.txt"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));

        for (String maliciousKey : List.of("../escape.txt", "owner/../../escape.txt", "/abs/path.txt", "owner\\win.txt")) {
            assertThatThrownBy(() -> adapter.store(maliciousKey, content, "text/plain"))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_STORAGE_PATH"));
        }
    }

    @Test
    void s3CompatibleAdapterSignsAwsSigV4RequestsAndSupportsDocumentServiceLifecycle() throws Exception {
        S3CompatibleDocumentStorageAdapter s3Adapter = new S3CompatibleDocumentStorageAdapter(
                HttpClient.newHttpClient(),
                s3Endpoint,
                TEST_BUCKET,
                TEST_REGION,
                TEST_ACCESS_KEY,
                TEST_SECRET_KEY,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC)
        );

        byte[] data = "Hello S3 SigV4 stateless storage".getBytes(StandardCharsets.UTF_8);
        String key = "owner-s3/doc-900.txt";

        assertThat(s3Adapter.exists(key)).isFalse();
        s3Adapter.store(key, data, "text/plain");
        assertThat(s3Adapter.exists(key)).isTrue();
        assertThat(s3Adapter.readBytes(key)).isEqualTo(data);
        try (InputStream in = s3Adapter.openStream(key)) {
            assertThat(in.readAllBytes()).isEqualTo(data);
        }

        assertThat(recordedAuthHeaders).isNotEmpty();
        assertThat(recordedAuthHeaders.get(0))
                .startsWith("AWS4-HMAC-SHA256 Credential=" + TEST_ACCESS_KEY + "/20261205/" + TEST_REGION + "/s3/aws4_request, ")
                .contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature=");

        // Verify DocumentService upload + worker download + purge work end-to-end over S3 adapter
        User owner = new User("s3owner@example.com", "hash", "S3 Owner", UserRole.USER);
        UserRepository users = mock(UserRepository.class);
        RagDocumentRepository docs = mock(RagDocumentRepository.class);
        when(users.findById(owner.getId())).thenReturn(Optional.of(owner));
        final RagDocument[] capturedDoc = new RagDocument[1];
        when(docs.saveAndFlush(any(RagDocument.class))).thenAnswer(inv -> {
            capturedDoc[0] = inv.getArgument(0);
            return capturedDoc[0];
        });

        DocumentService documentService = new DocumentService(
                users,
                docs,
                s3Adapter,
                tempDir.resolve("s3-stage").toString(),
                1_048_576L,
                Duration.ofMinutes(5),
                3,
                Duration.ofSeconds(10),
                50,
                50_000_000L
        );

        MockMultipartFile upload = new MockMultipartFile(
                "file", "handbook.txt", "text/plain", "Stateless S3 RAG content".getBytes(StandardCharsets.UTF_8)
        );
        var uploaded = documentService.upload(owner.getId(), upload, 500, 50);
        assertThat(uploaded.originalFilename()).isEqualTo("handbook.txt");
        assertThat(s3Adapter.exists(capturedDoc[0].getStorageKey())).isTrue();

        capturedDoc[0].markProcessing();
        when(docs.findClaimedByIdAndAttempt(capturedDoc[0].getId(), DocumentStatus.PROCESSING, capturedDoc[0].getProcessingAttemptId()))
                .thenReturn(Optional.of(capturedDoc[0]));

        var claimedFile = documentService.getClaimedDocumentFile(
                capturedDoc[0].getId(),
                capturedDoc[0].getProcessingAttemptId()
        );
        assertThat(Files.readString(claimedFile.path(), StandardCharsets.UTF_8)).isEqualTo("Stateless S3 RAG content");

        capturedDoc[0].softDelete();
        when(docs.findByIdIncludingDeleted(capturedDoc[0].getId())).thenReturn(Optional.of(capturedDoc[0]));
        documentService.purgeDeletedDocument(capturedDoc[0].getId(), Instant.now().plusSeconds(5));
        assertThat(s3Adapter.exists(capturedDoc[0].getStorageKey())).isFalse();

        // Configuration factory wiring check
        DocumentStorageConfiguration config = new DocumentStorageConfiguration();
        assertThat(config.documentStoragePort("local", tempDir.toString(), "", "", "us-east-1", "", ""))
                .isInstanceOf(LocalFileDocumentStorageAdapter.class);
        assertThat(config.documentStoragePort("s3", tempDir.toString(), s3Endpoint, TEST_BUCKET, TEST_REGION, TEST_ACCESS_KEY, TEST_SECRET_KEY))
                .isInstanceOf(S3CompatibleDocumentStorageAdapter.class);
    }

    private void handleS3Exchange(HttpExchange exchange) throws IOException {
        try {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String amzDate = exchange.getRequestHeaders().getFirst("x-amz-date");
            String payloadHash = exchange.getRequestHeaders().getFirst("x-amz-content-sha256");
            String host = exchange.getRequestHeaders().getFirst("Host");

            if (auth == null || amzDate == null || payloadHash == null || host == null) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }
            recordedAuthHeaders.add(auth);

            String rawPath = exchange.getRequestURI().getRawPath();
            byte[] body = exchange.getRequestBody().readAllBytes();
            String actualBodySha = S3CompatibleDocumentStorageAdapter.sha256Hex(body);
            if (!actualBodySha.equals(payloadHash)) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }

            // Recompute expected AWS SigV4 signature on server side to prove cryptographic validity!
            String canonicalRequest = exchange.getRequestMethod() + "\n"
                    + rawPath + "\n\n"
                    + "host:" + host.toLowerCase() + "\n"
                    + "x-amz-content-sha256:" + payloadHash + "\n"
                    + "x-amz-date:" + amzDate + "\n\n"
                    + "host;x-amz-content-sha256;x-amz-date\n"
                    + payloadHash;
            String dateStamp = amzDate.substring(0, 8);
            String scope = dateStamp + "/" + TEST_REGION + "/s3/aws4_request";
            String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n"
                    + S3CompatibleDocumentStorageAdapter.sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
            byte[] signingKey = S3CompatibleDocumentStorageAdapter.deriveSigningKey(TEST_SECRET_KEY, dateStamp, TEST_REGION, "s3");
            String expectedSig = HexFormat.of().formatHex(S3CompatibleDocumentStorageAdapter.hmacSha256(signingKey, stringToSign));
            if (!auth.endsWith("Signature=" + expectedSig)) {
                exchange.sendResponseHeaders(403, -1);
                return;
            }

            String expectedPrefix = "/" + TEST_BUCKET + "/";
            if (!rawPath.startsWith(expectedPrefix)) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            String objectKey = rawPath.substring(expectedPrefix.length());

            switch (exchange.getRequestMethod()) {
                case "PUT" -> {
                    bucketObjects.put(objectKey, body);
                    exchange.sendResponseHeaders(200, -1);
                }
                case "HEAD" -> {
                    byte[] existing = bucketObjects.get(objectKey);
                    if (existing == null) {
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        exchange.getResponseHeaders().set("Content-Length", Integer.toString(existing.length));
                        exchange.sendResponseHeaders(200, -1);
                    }
                }
                case "GET" -> {
                    byte[] existing = bucketObjects.get(objectKey);
                    if (existing == null) {
                        exchange.sendResponseHeaders(404, -1);
                    } else {
                        exchange.sendResponseHeaders(200, existing.length);
                        try (OutputStream os = exchange.getResponseBody()) {
                            os.write(existing);
                        }
                    }
                }
                case "DELETE" -> {
                    bucketObjects.remove(objectKey);
                    exchange.sendResponseHeaders(204, -1);
                }
                default -> exchange.sendResponseHeaders(405, -1);
            }
        } finally {
            exchange.close();
        }
    }
}
