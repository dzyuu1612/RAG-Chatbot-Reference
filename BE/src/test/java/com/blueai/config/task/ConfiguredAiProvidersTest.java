package com.blueai.config.task;

import com.blueai.config.rag.chat.RagChatProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import com.blueai.service.task.ConfiguredAiProviders;

class ConfiguredAiProvidersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void sendsWorkerApiKeyOnlyWhenTargetMatchesTrustedWorkerOriginAndKeyIsNonBlank() throws Exception {
        AtomicReference<String> chatWorkerKey = new AtomicReference<>();
        AtomicReference<String> searchWorkerKey = new AtomicReference<>();
        try (TestServer server = new TestServer(chatWorkerKey, searchWorkerKey)) {
            RagChatProperties rag = properties(server.baseUrl());
            ConfiguredAiProviders provider = new ConfiguredAiProviders(
                    rag,
                    MAPPER,
                    new AiTaskProperties(),
                    null,
                    "worker-secret-123",
                    URI.create(server.baseUrl())
            );

            assertThat(provider.complete("sys", "hi", List.of(), Instant.now().plus(Duration.ofSeconds(3))))
                    .isEqualTo("ok");
            assertThat(provider.search("owner-1", "query", List.of("doc-1"), Instant.now().plus(Duration.ofSeconds(3))))
                    .hasSize(1);
            assertThat(chatWorkerKey.get()).isEqualTo("worker-secret-123");
            assertThat(searchWorkerKey.get()).isEqualTo("worker-secret-123");
        }
    }

    @Test
    void doesNotSendWorkerApiKeyToExternalOriginOrWhenUserInfoPresentOrKeyBlank() throws Exception {
        AtomicReference<String> chatWorkerKey = new AtomicReference<>("sentinel");
        AtomicReference<String> searchWorkerKey = new AtomicReference<>("sentinel");
        try (TestServer server = new TestServer(chatWorkerKey, searchWorkerKey)) {
            RagChatProperties rag = properties(server.baseUrl());

            // Different origin (different port/host)
            ConfiguredAiProviders externalOriginProvider = new ConfiguredAiProviders(
                    rag,
                    MAPPER,
                    new AiTaskProperties(),
                    null,
                    "worker-secret-123",
                    URI.create("https://external-provider.example.com:8443")
            );
            externalOriginProvider.complete("sys", "hi", List.of(), Instant.now().plus(Duration.ofSeconds(3)));
            externalOriginProvider.search("owner-1", "query", List.of("doc-1"), Instant.now().plus(Duration.ofSeconds(3)));
            assertThat(chatWorkerKey.get()).isNull();
            assertThat(searchWorkerKey.get()).isNull();

            // Trusted origin containing userinfo must not receive worker key
            ConfiguredAiProviders userInfoTrustedProvider = new ConfiguredAiProviders(
                    rag,
                    MAPPER,
                    new AiTaskProperties(),
                    null,
                    "worker-secret-123",
                    URI.create("http://attacker@127.0.0.1:" + server.port())
            );
            chatWorkerKey.set("sentinel");
            userInfoTrustedProvider.complete("sys", "hi", List.of(), Instant.now().plus(Duration.ofSeconds(3)));
            assertThat(chatWorkerKey.get()).isNull();

            // Blank worker key must not send header even on matching origin
            ConfiguredAiProviders blankKeyProvider = new ConfiguredAiProviders(
                    rag,
                    MAPPER,
                    new AiTaskProperties(),
                    null,
                    "   ",
                    URI.create(server.baseUrl())
            );
            chatWorkerKey.set("sentinel");
            blankKeyProvider.complete("sys", "hi", List.of(), Instant.now().plus(Duration.ofSeconds(3)));
            assertThat(chatWorkerKey.get()).isNull();

            // Backwards-compatible 3-arg and 4-arg constructors continue to work
            ConfiguredAiProviders legacyThreeArg = new ConfiguredAiProviders(rag, MAPPER, new AiTaskProperties());
            chatWorkerKey.set("sentinel");
            assertThat(legacyThreeArg.complete("sys", "hi", List.of(), Instant.now().plus(Duration.ofSeconds(3))))
                    .isEqualTo("ok");
            assertThat(chatWorkerKey.get()).isNull();
        }
    }

    private static RagChatProperties properties(String baseUrl) {
        RagChatProperties rag = new RagChatProperties();
        rag.setLlmBaseUrl(baseUrl);
        rag.setLlmChatPath("/chat");
        rag.setLlmApiKey("llm-key");
        rag.setLlmModel("test-model");
        rag.setRetrievalBaseUrl(baseUrl);
        rag.setRetrievalSearchPath("/search");
        return rag;
    }

    private static final class TestServer implements AutoCloseable {
        private final HttpServer server;

        TestServer(AtomicReference<String> chatHeader, AtomicReference<String> searchHeader) throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.createContext("/chat", exchange -> {
                chatHeader.set(exchange.getRequestHeaders().getFirst("X-Worker-Api-Key"));
                respond(exchange, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
            });
            server.createContext("/search", exchange -> {
                searchHeader.set(exchange.getRequestHeaders().getFirst("X-Worker-Api-Key"));
                respond(exchange, "{\"matches\":[{\"documentId\":\"doc-1\",\"chunkId\":\"chunk-1\",\"content\":\"fact\",\"filename\":\"guide.pdf\"}]}");
            });
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + port();
        }

        private static void respond(HttpExchange exchange, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
