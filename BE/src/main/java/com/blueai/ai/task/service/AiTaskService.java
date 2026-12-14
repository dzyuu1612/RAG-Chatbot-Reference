package com.blueai.ai.task.service;

import com.blueai.ai.task.config.AiTaskProperties;
import com.blueai.ai.task.dto.AiTaskRequestValidator;
import com.blueai.ai.task.exception.AiTaskException;
import com.blueai.ai.task.model.AiClientPrincipal;
import com.blueai.ai.task.provider.AiCompletionProvider;
import com.blueai.ai.task.provider.AiRetrievalProvider;
import com.blueai.ai.task.repository.AiTaskRepository;
import com.blueai.ai.task.repository.IntegrationClientRepository;
import com.blueai.auth.exception.ApiException;
import com.blueai.quota.AiUsageActor;
import com.blueai.rag.document.repository.RagDocumentRepository;
import com.blueai.studio.service.WidgetRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class AiTaskService {
    private static final int TASK_POLL_LIMIT_PER_MINUTE = 120;
    private static final Map<String, Object> NEEDS_EXPIRY_RECOVERY = Map.of("__recover__", Boolean.TRUE);

    private final AiTaskRepository ledger;
    private final IntegrationClientRepository clients;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final JdbcTemplate readJdbc;
    private final WidgetRateLimiter rateLimiter;
    private final AiTaskProperties taskProperties;
    private final AiTaskRecoveryService recovery;
    private final AiTaskPayloadParser parser;
    private final AiTaskExecutionRunner runner;

    public AiTaskService(
            AiTaskRepository ledger,
            IntegrationClientRepository clients,
            com.fasterxml.jackson.databind.ObjectMapper mapper,
            TransactionTemplate tx,
            RagDocumentRepository docs,
            AiCompletionProvider completion,
            AiRetrievalProvider retrieval,
            AiTaskProperties taskProperties,
            AiTaskRecoveryService recovery) {
        this(ledger, clients, mapper, tx, docs, completion, retrieval, taskProperties, recovery,
                resolveJdbcTemplate(tx), null);
    }

    @Autowired
    public AiTaskService(
            AiTaskRepository ledger,
            IntegrationClientRepository clients,
            com.fasterxml.jackson.databind.ObjectMapper mapper,
            TransactionTemplate tx,
            RagDocumentRepository docs,
            AiCompletionProvider completion,
            AiRetrievalProvider retrieval,
            AiTaskProperties taskProperties,
            AiTaskRecoveryService recovery,
            @Autowired(required = false) JdbcTemplate readJdbc,
            @Autowired(required = false) WidgetRateLimiter rateLimiter) {
        this.ledger = ledger;
        this.clients = clients;
        this.tx = tx;
        this.readJdbc = readJdbc != null ? readJdbc : resolveJdbcTemplate(tx);
        this.rateLimiter = rateLimiter;
        this.readTx = buildReadOnlyTemplate(tx);
        this.taskProperties = taskProperties;
        this.recovery = recovery;
        this.parser = new AiTaskPayloadParser(mapper);
        this.runner =
                new AiTaskExecutionRunner(
                        ledger, clients, docs, completion, retrieval, recovery, tx, parser);
    }

    private static TransactionTemplate buildReadOnlyTemplate(TransactionTemplate tx) {
        if (tx == null || tx.getTransactionManager() == null) {
            return null;
        }
        TransactionTemplate template = new TransactionTemplate(tx.getTransactionManager());
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(true);
        return template;
    }

    private static JdbcTemplate resolveJdbcTemplate(TransactionTemplate tx) {
        if (tx == null || tx.getTransactionManager() == null) {
            return null;
        }
        DataSource dataSource = null;
        if (tx.getTransactionManager() instanceof DataSourceTransactionManager dstm) {
            dataSource = dstm.getDataSource();
        } else if (tx.getTransactionManager() instanceof JpaTransactionManager jtm) {
            dataSource = jtm.getDataSource();
        }
        return dataSource == null ? null : new JdbcTemplate(dataSource);
    }

    public ResponseEntity<?> submit(AiClientPrincipal client, String key, JsonNode body) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw AiTaskRequestValidator.bad(
                    "INVALID_IDEMPOTENCY_KEY", "Idempotency-Key must contain 1..128 characters.");
        }
        AiTaskRequestValidator.requireKeys(
                body, Set.of("capability", "input", "configuration", "history", "metadata", "externalContext"));
        AiTaskPayloadParser.Parsed parsed = parser.parse(body);
        String digest = parser.sha(parser.canonical(body));
        String id = UUID.randomUUID().toString();
        Claim claim;
        try {
            claim = tx.execute(status -> claimTask(client, key, digest, id, parsed));
        } catch (DuplicateKeyException collision) {
            claim =
                    tx.execute(
                            status -> {
                                runner.assertActiveClient(client);
                                requireExternalBinding(client, parsed.externalContext());
                                recovery.expireLockedClient(client.clientId());
                                List<Map<String, Object>> existing =
                                        findExistingTask(client.clientId(), key);
                                if (existing.isEmpty()) throw collision;
                                return existingClaim(existing.getFirst(), digest, client);
                            });
        }
        if (claim == null) throw parser.finalizeFailed();
        if (!"NEW".equals(claim.status)) return withExternalContext(client, claimResponse(claim));

        Map<String, Object> result;
        Instant deadline = claim.deadline;
        try (var ignored = AiUsageActor.forOwner(client.ownerId(), "COMPLETION")) {
            // Provider calls deliberately run outside a database transaction.
            result = runner.execute(client, id, parsed, deadline);
            runner.assertTaskAccess(client, parsed);
        } catch (AiTaskException exception) {
            result = runner.failure(id, parsed.capability(), exception.code, exception.getMessage());
        } catch (Exception exception) {
            result =
                    runner.failure(
                            id,
                            parsed.capability(),
                            "AI_PROVIDER_FAILED",
                            "AI provider request failed.");
        }
        result.put("taskId", id);
        String serialized = parser.serializeResult(result);
        Map<String, Object> finalResult = result;
        try {
            Boolean persisted =
                    tx.execute(status -> finalizeTask(client, id, parsed, finalResult, serialized));
            if (persisted == null) throw parser.finalizeFailed();
            if (!persisted) return ResponseEntity.ok(get(client, id));
        } catch (AiTaskException accessChanged) {
            return persistAccessFailure(client, id, parsed, accessChanged);
        } catch (Exception exception) {
            throw parser.finalizeFailed();
        }
        return withExternalContext(client, ResponseEntity.ok(result));
    }

    public Map<String, Object> get(AiClientPrincipal client, String id) {
        if (rateLimiter != null && client != null) {
            try {
                rateLimiter.check(
                        "ai-task-poll:" + client.clientId(),
                        TASK_POLL_LIMIT_PER_MINUTE,
                        Duration.ofMinutes(1),
                        "Integration client task polling rate limit exceeded.",
                        "AI_RATE_LIMITED");
            } catch (ApiException ex) {
                throw new AiTaskException(ex.getStatus(), ex.getCode(), ex.getMessage());
            }
        }
        if (readTx != null && readJdbc != null) {
            Map<String, Object> result = readTx.execute(status -> getReadOnly(client, id));
            if (result != NEEDS_EXPIRY_RECOVERY) {
                return result;
            }
        }
        return tx.execute(status -> getLocked(client, id));
    }

    private Claim claimTask(
            AiClientPrincipal client,
            String key,
            String digest,
            String id,
            AiTaskPayloadParser.Parsed parsed) {
        Map<String, Object> locked = clients.lockRateState(client.clientId());
        if (!Boolean.TRUE.equals(locked.get("active"))
                || locked.get("revoked_at") != null
                || !client.ownerId().equals(locked.get("owner_id"))) {
            throw new AiTaskException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_INTEGRATION_CREDENTIAL",
                    "Integration client is revoked.");
        }
        runner.assertActiveOwner(client);
        runner.assertActiveClient(client);
        requireExternalBinding(client, parsed.externalContext());
        recovery.expireLockedClient(client.clientId());
        List<Map<String, Object>> existing = findExistingTask(client.clientId(), key);
        if (!existing.isEmpty()) return existingClaim(existing.getFirst(), digest, client);

        List<String> capabilities = clients.lockCapabilities(client.clientId());
        if (!capabilities.contains(parsed.capability())) {
            throw new AiTaskException(
                    HttpStatus.FORBIDDEN,
                    "CAPABILITY_NOT_ALLOWED",
                    "This integration client is not allowed to use the requested capability.");
        }
        runner.assertTaskAccess(client, parsed);
        var budget = taskProperties.getDeadline();
        // Capture once, before claim commit: waiting between transactions cannot restart the
        // budget.
        Instant deadline = Instant.now().plus(budget);
        Instant now = recovery.databaseNow();
        Instant window =
                locked.get("rate_window_start") instanceof Timestamp timestamp
                        ? timestamp.toInstant()
                        : null;
        int count = ((Number) locked.get("rate_count")).intValue();
        if (window == null || !window.isAfter(now.minusSeconds(60))) {
            window = now;
            count = 0;
        }
        if (count >= 30) {
            throw new AiTaskException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "AI_RATE_LIMITED",
                    "Integration client task rate limit exceeded.");
        }
        Integer running = ledger.countProcessing(client.clientId());
        if (running != null && running >= 4) {
            throw new AiTaskException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "AI_CONCURRENCY_LIMIT",
                    "Integration client concurrency limit exceeded.");
        }
        // Replays neither consume quota nor trigger a second provider request.
        clients.updateRateWindow(window, count + 1, client.clientId());
        ledger.insertProcessing(
                id,
                client.clientId(),
                key,
                digest,
                parsed.capability(),
                now,
                now.plus(budget).plus(AiTaskRecoveryService.FINALIZATION_GRACE));
        if (!parsed.externalContext().isEmpty()) {
            ledger.saveExternalContext(
                    id, parser.serializeResult(new LinkedHashMap<>(parsed.externalContext())));
        }
        return new Claim(id, "NEW", null, deadline);
    }

    private void requireExternalBinding(AiClientPrincipal client, Map<String, String> context) {
        Map<String, Object> binding = clients.externalBinding(client.clientId());
        Object system = binding.get("external_system");
        if (system == null) {
            if (!context.isEmpty()) {
                throw new AiTaskException(
                        HttpStatus.FORBIDDEN,
                        "EXTERNAL_BINDING_REQUIRED",
                        "This credential has no external company binding.");
            }
            return;
        }
        if (context.isEmpty()) {
            throw AiTaskRequestValidator.bad(
                    "EXTERNAL_CONTEXT_REQUIRED",
                    "An external-company credential requires externalContext on every task.");
        }
        if (!system.equals(context.get("system"))
                || !Objects.equals(binding.get("external_company_id"), context.get("companyId"))) {
            throw new AiTaskException(
                    HttpStatus.FORBIDDEN,
                    "EXTERNAL_COMPANY_MISMATCH",
                    "External context does not match the company assigned to this credential.");
        }
    }

    private ResponseEntity<?> withExternalContext(
            AiClientPrincipal client, ResponseEntity<?> response) {
        if (!(response.getBody() instanceof Map<?, ?> body)) return response;
        Map<String, Object> copy = new LinkedHashMap<>();
        body.forEach((key, value) -> copy.put((String) key, value));
        return ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders())
                .body(withExternalContext(client, copy));
    }

    private Map<String, Object> withExternalContext(
            AiClientPrincipal client, Map<String, Object> body) {
        if (!(body.get("taskId") instanceof String taskId)) return body;
        List<String> saved = ledger.findExternalContext(taskId, client.clientId());
        if (saved.isEmpty()) return body;
        Map<String, Object> copy = new LinkedHashMap<>(body);
        copy.put("externalContext", parser.readTree(saved.getFirst()));
        return copy;
    }

    private List<Map<String, Object>> findExistingTask(String clientId, String key) {
        return ledger.findExistingForUpdate(clientId, key);
    }

    private boolean finalizeTask(
            AiClientPrincipal client,
            String id,
            AiTaskPayloadParser.Parsed parsed,
            Map<String, Object> result,
            String serialized) {
        clients.lockClientId(client.clientId());
        recovery.expireLockedClient(client.clientId());
        String currentStatus = ledger.lockStatus(id, client.clientId());
        if (!"PROCESSING".equals(currentStatus)) return false;
        if (!"FAILED".equals(result.get("status"))) runner.assertTaskAccess(client, parsed);
        Object errorCode =
                result.get("error") instanceof Map<?, ?> error ? error.get("code") : null;
        Instant now = recovery.databaseNow();
        int rows =
                ledger.finalizeProcessing(
                        result.get("status"),
                        serialized,
                        errorCode,
                        now,
                        id,
                        client.clientId(),
                        now);
        // Save evidence only for a successful fenced write, in the same transaction.
        if (rows == 1 && parsed.capability().equals("RAG_ANSWER")) {
            for (String documentId : parsed.documentIds()) {
                ledger.addEvidence(id, documentId);
            }
        }
        return rows == 1;
    }

    private ResponseEntity<?> persistAccessFailure(
            AiClientPrincipal client,
            String id,
            AiTaskPayloadParser.Parsed parsed,
            AiTaskException exception) {
        String message = "Access changed before the result could be returned.";
        Map<String, Object> safeFailure =
                runner.failure(id, parsed.capability(), exception.code, message);
        String serialized = parser.serializeResult(safeFailure);
        try {
            tx.executeWithoutResult(
                    status -> {
                        clients.lockClientId(client.clientId());
                        recovery.expireLockedClient(client.clientId());
                        Instant now = recovery.databaseNow();
                        ledger.failProcessing(
                                serialized, exception.code, now, id, client.clientId(), now);
                    });
        } catch (Exception persistenceFailure) {
            throw parser.finalizeFailed();
        }
        return ResponseEntity.status(exception.status)
                .body(
                        Map.of(
                                "error",
                                Map.of(
                                        "code",
                                        exception.code,
                                        "message",
                                        message,
                                        "traceId",
                                        safeFailure.get("traceId"))));
    }

    private Map<String, Object> getReadOnly(AiClientPrincipal client, String id) {
        assertActiveClientReadOnly(client);
        assertActiveOwnerReadOnly(client);
        List<Map<String, Object>> rows = readJdbc.queryForList(
                "select id,status,capability,response_json,created_at,expires_at from ai_task_ledger where id=? and client_id=?",
                id, client.clientId());
        if (rows.isEmpty()) {
            throw new AiTaskException(HttpStatus.NOT_FOUND, "AI_TASK_NOT_FOUND", "Task was not found.");
        }
        Map<String, Object> row = rows.getFirst();
        if ("PROCESSING".equals(row.get("status"))) {
            Timestamp expiresTs = row.get("expires_at") instanceof Timestamp ts ? ts : null;
            Timestamp dbNow = readJdbc.queryForObject("select current_timestamp(6)", Timestamp.class);
            if (expiresTs == null || dbNow == null || !expiresTs.toInstant().isAfter(dbNow.toInstant())) {
                return NEEDS_EXPIRY_RECOVERY;
            }
            return withExternalContext(
                    client,
                    Map.of(
                            "taskId", id,
                            "status", "PROCESSING",
                            "capability", row.get("capability"),
                            "createdAt", row.get("created_at")));
        }
        return deserializeAndCheckEvidence(client, id, row, true);
    }

    private void assertActiveClientReadOnly(AiClientPrincipal c) {
        List<Map<String, Object>> rows = readJdbc.queryForList(
                "select active,revoked_at,owner_id from ai_integration_clients where id=?",
                c.clientId());
        if (rows.isEmpty()
                || !Boolean.TRUE.equals(rows.getFirst().get("active"))
                || rows.getFirst().get("revoked_at") != null
                || !c.ownerId().equals(rows.getFirst().get("owner_id"))) {
            throw new AiTaskException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_INTEGRATION_CREDENTIAL",
                    "Integration client is revoked.");
        }
    }

    private void assertActiveOwnerReadOnly(AiClientPrincipal c) {
        List<Map<String, Object>> rows = readJdbc.queryForList(
                "select role,status,deleted_at from app_users where id=?",
                c.ownerId());
        if (rows.isEmpty()
                || !"ADMIN".equals(rows.getFirst().get("role"))
                || !"ACTIVE".equals(rows.getFirst().get("status"))
                || rows.getFirst().get("deleted_at") != null) {
            throw new AiTaskException(
                    HttpStatus.FORBIDDEN,
                    "OWNER_INACTIVE",
                    "Integration owner must remain an active administrator.");
        }
    }

    private boolean currentEvidenceAuthorizedReadOnly(AiClientPrincipal c, String taskId) {
        Set<String> ids = new HashSet<>(readJdbc.queryForList(
                "select document_id from ai_task_evidence where task_id=?", String.class, taskId));
        if (ids.isEmpty()) {
            return true;
        }
        for (String docId : ids) {
            List<Map<String, Object>> docs = readJdbc.queryForList(
                    "select status,deleted_at from rag_documents where id=? and owner_id=?",
                    docId, c.ownerId());
            if (docs.isEmpty()
                    || !"READY".equals(docs.getFirst().get("status"))
                    || docs.getFirst().get("deleted_at") != null) {
                return false;
            }
            List<String> grants = readJdbc.queryForList(
                    "select document_id from ai_integration_document_grants where client_id=? and document_id=?",
                    String.class, c.clientId(), docId);
            if (grants.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Object> getLocked(AiClientPrincipal client, String id) {
        runner.assertActiveClient(client);
        runner.assertActiveOwner(client);
        recovery.expireLockedClient(client.clientId());
        List<Map<String, Object>> rows = ledger.findOwnedForUpdate(id, client.clientId());
        if (rows.isEmpty()) {
            throw new AiTaskException(
                    HttpStatus.NOT_FOUND, "AI_TASK_NOT_FOUND", "Task was not found.");
        }
        var row = rows.getFirst();
        if ("PROCESSING".equals(row.get("status"))) {
            return withExternalContext(
                    client,
                    Map.of(
                            "taskId", id,
                            "status", "PROCESSING",
                            "capability", row.get("capability"),
                            "createdAt", row.get("created_at")));
        }
        return deserializeAndCheckEvidence(client, id, row, false);
    }

    private Map<String, Object> deserializeAndCheckEvidence(
            AiClientPrincipal client, String id, Map<String, Object> row, boolean readOnly) {
        try {
            Map<String, Object> value = parser.deserializeResponse((String) row.get("response_json"));
            boolean authorized = readOnly
                    ? currentEvidenceAuthorizedReadOnly(client, id)
                    : runner.currentEvidenceAuthorized(client, id);
            if ("RAG_ANSWER".equals(row.get("capability")) && !authorized) {
                throw new AiTaskException(
                        HttpStatus.GONE,
                        "AI_TASK_EVIDENCE_REVOKED",
                        "Evidence access changed after task completion; saved answer is no longer"
                                + " available.");
            }
            return withExternalContext(client, value);
        } catch (AiTaskException e) {
            throw e;
        } catch (Exception e) {
            throw new AiTaskException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_TASK_RESULT_UNAVAILABLE",
                    "Saved result is unavailable.");
        }
    }

    private Claim existingClaim(Map<String, Object> row, String digest, AiClientPrincipal client) {
        runner.assertActiveClient(client);
        runner.assertActiveOwner(client);
        if (!MessageDigest.isEqual(
                ((String) row.get("request_digest")).getBytes(StandardCharsets.UTF_8),
                digest.getBytes(StandardCharsets.UTF_8))) {
            throw new AiTaskException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT",
                    "Idempotency-Key was already used with a different request.");
        }
        if ("COMPLETED".equals(row.get("status"))
                || "NEEDS_REVIEW".equals(row.get("status"))
                || "NO_MATCH".equals(row.get("status"))
                || "FAILED".equals(row.get("status"))) {
            try {
                Map<String, Object> saved =
                        parser.deserializeResponse((String) row.get("response_json"));
                if ("RAG_ANSWER".equals(saved.get("capability"))
                        && !runner.currentEvidenceAuthorized(client, (String) row.get("id"))) {
                    throw new AiTaskException(
                            HttpStatus.GONE,
                            "AI_TASK_EVIDENCE_REVOKED",
                            "Evidence access changed after task completion; saved answer is no"
                                    + " longer available.");
                }
                return new Claim((String) row.get("id"), (String) row.get("status"), saved, null);
            } catch (AiTaskException e) {
                throw e;
            } catch (Exception e) {
                throw new AiTaskException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "AI_TASK_RESULT_UNAVAILABLE",
                        "Saved result is unavailable.");
            }
        }
        return new Claim((String) row.get("id"), (String) row.get("status"), null, null);
    }

    private ResponseEntity<?> claimResponse(Claim c) {
        return c.saved != null
                ? ResponseEntity.ok(c.saved)
                : ResponseEntity.status(202)
                        .header(HttpHeaders.LOCATION, "/api/v1/ai/tasks/" + c.id)
                        .body(Map.of("taskId", c.id, "status", "PROCESSING"));
    }

    private record Claim(String id, String status, Map<String, Object> saved, Instant deadline) {}
}
