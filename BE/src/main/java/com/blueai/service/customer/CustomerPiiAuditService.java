package com.blueai.service.customer;

import com.blueai.model.customer.CustomerPiiAuditLog;
import com.blueai.repository.customer.CustomerPiiAuditLogRepository;
import com.blueai.view.customer.CustomerPiiAuditLogView;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class CustomerPiiAuditService {

    public static final String ACTION_VIEW_PROFILE = "VIEW_PROFILE";
    public static final String ACTION_EMBED_VIEW_PROFILE = "EMBED_VIEW_PROFILE";
    public static final String ACTION_EXTERNAL_VIEW_PROFILE = "EXTERNAL_VIEW_PROFILE";
    public static final String ACTION_LIST_CUSTOMERS = "LIST_CUSTOMERS";
    public static final String ACTION_MINT_VIEWER_TOKEN = "MINT_VIEWER_TOKEN";
    public static final String ACTION_ERASURE_PURGE = "ERASURE_PURGE";
    public static final String ACTION_RETENTION_PURGE = "RETENTION_PURGE";

    private final CustomerPiiAuditLogRepository auditRepository;

    public CustomerPiiAuditService(CustomerPiiAuditLogRepository auditRepository) {
        this.auditRepository = auditRepository;
    }

    @Transactional
    public CustomerPiiAuditLog logEvent(
            String ownerId,
            String actorUserId,
            String customerId,
            String action,
            String channel,
            String ipAddress,
            String detail
    ) {
        CustomerPiiAuditLog entry = new CustomerPiiAuditLog(
                trimToNull(ownerId, 36),
                trimToNull(actorUserId, 36),
                trimToNull(customerId, 36),
                sanitizeToken(action, "UNKNOWN", 48),
                sanitizeToken(channel, "INTERNAL", 48),
                trimToNull(ipAddress, 64),
                trimToNull(detail, 512),
                Instant.now()
        );
        return auditRepository.saveAndFlush(entry);
    }

    @Transactional(readOnly = true)
    public List<CustomerPiiAuditLogView> listForCustomer(String ownerId, String customerId, int limit) {
        int safeLimit = Math.min(200, Math.max(1, limit));
        return auditRepository.findByOwnerIdAndCustomerIdOrderByCreatedAtDescIdDesc(
                        ownerId,
                        customerId,
                        PageRequest.of(0, safeLimit)
                )
                .stream()
                .map(CustomerPiiAuditLogView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CustomerPiiAuditLogView> listForOwner(String ownerId, int limit) {
        int safeLimit = Math.min(200, Math.max(1, limit));
        return auditRepository.findByOwnerIdOrderByCreatedAtDescIdDesc(
                        ownerId,
                        PageRequest.of(0, safeLimit)
                )
                .stream()
                .map(CustomerPiiAuditLogView::from)
                .toList();
    }

    private static String sanitizeToken(String raw, String fallback, int maxLen) {
        String cleaned = trimToNull(raw, maxLen);
        return cleaned != null ? cleaned : fallback;
    }

    private static String trimToNull(String raw, int maxLen) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
