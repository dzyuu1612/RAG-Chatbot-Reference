package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.Customer;
import com.blueai.model.customer.CustomerInteraction;
import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerPiiAuditLog;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.repository.customer.CustomerInteractionRepository;
import com.blueai.repository.customer.CustomerRepository;
import com.blueai.service.customer.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.view.customer.CustomerDetailView;
import com.blueai.view.customer.CustomerInteractionView;
import com.blueai.view.customer.CustomerPageView;
import com.blueai.view.customer.CustomerPiiAuditLogView;
import com.blueai.view.customer.CustomerPurgeResponse;
import com.blueai.view.customer.CustomerStatsView;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.UpsertCustomerRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class CustomerService {

    private static final int DEFAULT_RETENTION_DAYS = 365;

    private final CustomerRepository customerRepository;
    private final CustomerInteractionRepository interactionRepository;
    private final CustomerAttributeExtractorService extractorService;
    private final CustomerJsonCodec jsonCodec;
    private final CustomerPiiAuditService piiAuditService;
    private final int retentionDays;

    public CustomerService(
            CustomerRepository customerRepository,
            CustomerInteractionRepository interactionRepository,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec
    ) {
        this(customerRepository, interactionRepository, extractorService, jsonCodec, null, DEFAULT_RETENTION_DAYS);
    }

    @Autowired
    public CustomerService(
            CustomerRepository customerRepository,
            CustomerInteractionRepository interactionRepository,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec,
            CustomerPiiAuditService piiAuditService,
            @Value("${app.customers.retention-days:365}") int retentionDays
    ) {
        this.customerRepository = customerRepository;
        this.interactionRepository = interactionRepository;
        this.extractorService = extractorService;
        this.jsonCodec = jsonCodec;
        this.piiAuditService = piiAuditService;
        this.retentionDays = Math.max(1, retentionDays);
    }

    public record CaptureCommand(
            String ownerId,
            String externalId,
            String fullName,
            String email,
            String phone,
            String company,
            String country,
            CustomerLeadStatus requestedLeadStatus,
            CustomerSourceChannel sourceChannel,
            String sourceBotId,
            String sourceSessionId,
            String sourceUrl,
            String interestsSummary,
            List<String> tags,
            Map<String, Object> customAttributes,
            String notes,
            String userMessage,
            String assistantReply,
            Map<String, String> extractedFields,
            boolean incrementMessageCount,
            Boolean consentGiven,
            String consentSource,
            Instant retentionExpiresAt
    ) {
        public CaptureCommand(
                String ownerId,
                String externalId,
                String fullName,
                String email,
                String phone,
                String company,
                String country,
                CustomerLeadStatus requestedLeadStatus,
                CustomerSourceChannel sourceChannel,
                String sourceBotId,
                String sourceSessionId,
                String sourceUrl,
                String interestsSummary,
                List<String> tags,
                Map<String, Object> customAttributes,
                String notes,
                String userMessage,
                String assistantReply,
                Map<String, String> extractedFields,
                boolean incrementMessageCount
        ) {
            this(
                    ownerId,
                    externalId,
                    fullName,
                    email,
                    phone,
                    company,
                    country,
                    requestedLeadStatus,
                    sourceChannel,
                    sourceBotId,
                    sourceSessionId,
                    sourceUrl,
                    interestsSummary,
                    tags,
                    customAttributes,
                    notes,
                    userMessage,
                    assistantReply,
                    extractedFields,
                    incrementMessageCount,
                    null,
                    null,
                    null
            );
        }
    }

    public record UpsertResult(Customer customer, CustomerView view, boolean created) {
    }

    @Transactional
    public CustomerPageView listCustomers(
            String ownerId,
            String query,
            CustomerLeadStatus leadStatus,
            CustomerSourceChannel sourceChannel,
            int page,
            int size
    ) {
        return listCustomers(ownerId, ownerId, query, leadStatus, sourceChannel, page, size, null);
    }

    @Transactional
    public CustomerPageView listCustomers(
            String ownerId,
            String actorUserId,
            String query,
            CustomerLeadStatus leadStatus,
            CustomerSourceChannel sourceChannel,
            int page,
            int size,
            String ipAddress
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        String qPattern = (query == null || query.isBlank())
                ? null
                : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";

        Page<Customer> result = customerRepository.searchCustomers(
                ownerId,
                qPattern,
                leadStatus,
                sourceChannel,
                PageRequest.of(safePage, safeSize)
        );
        List<CustomerView> items = result.getContent().stream().map(this::toView).toList();
        if (piiAuditService != null) {
            piiAuditService.logEvent(
                    ownerId,
                    actorUserId,
                    null,
                    CustomerPiiAuditService.ACTION_LIST_CUSTOMERS,
                    "ADMIN_API",
                    ipAddress,
                    "page=" + safePage + ",size=" + safeSize + ",returned=" + items.size()
            );
        }
        return new CustomerPageView(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public CustomerStatsView getStats(String ownerId) {
        long total = customerRepository.countByOwnerId(ownerId);
        long fromWidget = customerRepository.countByOwnerIdAndSourceChannel(ownerId, CustomerSourceChannel.WIDGET_CHAT);
        long fromExternal = customerRepository.countByOwnerIdAndSourceChannelIn(
                ownerId,
                List.of(CustomerSourceChannel.EXTERNAL_API, CustomerSourceChannel.HUBCORE)
        );
        long fromEmbed = customerRepository.countByOwnerIdAndSourceChannel(ownerId, CustomerSourceChannel.CUSTOMER_EMBED);
        long qualified = customerRepository.countByOwnerIdAndLeadStatus(ownerId, CustomerLeadStatus.QUALIFIED);
        long verifiedContact = customerRepository.countWithVerifiedContact(ownerId);
        return new CustomerStatsView(total, fromWidget, fromExternal, fromEmbed, qualified, verifiedContact);
    }

    @Transactional
    public CustomerDetailView getCustomerDetail(String ownerId, String customerId) {
        return getCustomerDetail(ownerId, ownerId, customerId, null);
    }

    @Transactional
    public CustomerDetailView getCustomerDetail(String ownerId, String actorUserId, String customerId, String ipAddress) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
        List<CustomerInteractionView> interactions = interactionRepository
                .findByCustomerIdOrderByCreatedAtAscIdAsc(customer.getId())
                .stream()
                .map(this::toInteractionView)
                .toList();
        if (piiAuditService != null) {
            piiAuditService.logEvent(
                    ownerId,
                    actorUserId,
                    customer.getId(),
                    CustomerPiiAuditService.ACTION_VIEW_PROFILE,
                    "ADMIN_API",
                    ipAddress,
                    "Viewed Customer 360 profile (" + interactions.size() + " interactions)"
            );
        }
        return new CustomerDetailView(toView(customer), interactions);
    }

    @Transactional
    public CustomerView getByExternalId(String ownerId, String externalId) {
        return getByExternalId(ownerId, externalId, null, null, null);
    }

    @Transactional
    public CustomerView getByExternalId(
            String ownerId,
            String externalId,
            String auditAction,
            String auditChannel,
            String ipAddress
    ) {
        if (!hasText(externalId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EXTERNAL_ID_REQUIRED", "externalId is required.");
        }
        Customer customer = customerRepository
                .findFirstByOwnerIdAndExternalIdOrderByUpdatedAtDesc(ownerId, externalId.trim())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "CUSTOMER_NOT_FOUND",
                        "Customer was not found for the requested externalId."
                ));
        if (piiAuditService != null && hasText(auditAction)) {
            piiAuditService.logEvent(
                    ownerId,
                    null,
                    customer.getId(),
                    auditAction,
                    hasText(auditChannel) ? auditChannel : "EXTERNAL_API",
                    ipAddress,
                    "Read profile for externalId=" + cleanNullable(externalId, 64)
            );
        }
        return toView(customer);
    }

    @Transactional(readOnly = true)
    public List<CustomerPiiAuditLogView> getCustomerPiiAuditLogs(String ownerId, String customerId, int limit) {
        if (piiAuditService == null) {
            findOwnedCustomer(ownerId, customerId);
            return List.of();
        }
        boolean customerExists = customerRepository.findByIdAndOwnerId(customerId, ownerId).isPresent();
        List<CustomerPiiAuditLogView> logs = piiAuditService.listForCustomer(ownerId, customerId, limit);
        if (!customerExists && logs.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND", "Customer was not found.");
        }
        return logs;
    }

    @Transactional(readOnly = true)
    public List<CustomerPiiAuditLogView> listOwnerPiiAuditLogs(String ownerId, int limit) {
        return piiAuditService == null ? List.of() : piiAuditService.listForOwner(ownerId, limit);
    }

    @Transactional
    public CustomerView createCustomer(String ownerId, UpsertCustomerRequest request) {
        String normalizedEmail = validateAndNormalizeEmail(request.email());
        String normalizedPhone = validateAndNormalizePhone(request.phone());
        jsonCodec.validateCustomAttributesSize(request.customAttributes());
        if (!hasText(request.fullName())
                && !hasText(normalizedEmail)
                && !hasText(normalizedPhone)
                && !hasText(request.externalId())
                && !hasText(request.company())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CUSTOMER_PAYLOAD",
                    "At least one customer identity or contact field is required."
            );
        }

        CustomerSourceChannel channel = request.sourceChannel() != null
                ? request.sourceChannel()
                : CustomerSourceChannel.MANUAL;

        UpsertResult result = upsertCustomer(new CaptureCommand(
                ownerId,
                cleanNullable(request.externalId(), 128),
                cleanNullable(request.fullName(), 160),
                normalizedEmail,
                normalizedPhone,
                cleanNullable(request.company(), 160),
                cleanNullable(request.country(), 120),
                request.leadStatus(),
                channel,
                null,
                null,
                cleanNullable(request.sourceUrl(), 512),
                cleanNullable(request.interestsSummary(), 4000),
                request.tags(),
                request.customAttributes(),
                cleanNullable(request.notes(), 4000),
                null,
                null,
                Map.of(),
                false,
                request.consentGiven(),
                request.consentSource(),
                request.retentionExpiresAt()
        ));
        return result.view();
    }

    @Transactional
    public CustomerView updateCustomer(String ownerId, String customerId, UpsertCustomerRequest request) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
        Instant now = Instant.now();
        if (request.externalId() != null) {
            customer.setExternalId(cleanNullable(request.externalId(), 128));
        }
        if (request.fullName() != null) {
            customer.setFullName(cleanNullable(request.fullName(), 160));
        }
        if (request.email() != null) {
            customer.setEmail(request.email().isBlank() ? null : validateAndNormalizeEmail(request.email()));
        }
        if (request.phone() != null) {
            customer.setPhone(request.phone().isBlank() ? null : validateAndNormalizePhone(request.phone()));
        }
        if (request.company() != null) {
            customer.setCompany(cleanNullable(request.company(), 160));
        }
        if (request.country() != null) {
            customer.setCountry(cleanNullable(request.country(), 120));
        }
        if (request.sourceChannel() != null) {
            customer.setSourceChannel(request.sourceChannel());
        }
        if (request.sourceUrl() != null) {
            customer.setSourceUrl(cleanNullable(request.sourceUrl(), 512));
        }
        if (request.interestsSummary() != null) {
            customer.setInterestsSummary(cleanNullable(request.interestsSummary(), 4000));
        }
        if (request.tags() != null) {
            customer.setTagsJson(jsonCodec.writeTags(request.tags()));
        }
        if (request.customAttributes() != null) {
            customer.setCustomAttributesJson(jsonCodec.writeObjectMap(request.customAttributes()));
        }
        if (request.notes() != null) {
            customer.setNotes(cleanNullable(request.notes(), 4000));
        }

        applyConsentAndRetention(
                customer,
                request.consentGiven(),
                request.consentSource(),
                request.retentionExpiresAt(),
                customer.getSourceChannel(),
                false,
                now
        );

        if (request.leadStatus() != null) {
            customer.setLeadStatus(request.leadStatus());
        } else {
            customer.setLeadStatus(extractorService.resolveAutoPromotedLeadStatus(
                    customer.getLeadStatus(),
                    null,
                    customer.getEmail(),
                    customer.getPhone()
            ));
        }
        customer.touch();
        Customer saved = customerRepository.saveAndFlush(customer);
        return toView(saved);
    }

    @Transactional
    public void deleteCustomer(String ownerId, String customerId) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
        interactionRepository.deleteByCustomerId(customer.getId());
        customerRepository.delete(customer);
    }

    @Transactional
    public CustomerPurgeResponse purgeCustomerForErasure(
            String ownerId,
            String actorUserId,
            String customerId,
            String ipAddress
    ) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
        long interactionCount = interactionRepository.countByCustomerId(customer.getId());
        String sourceChannel = customer.getSourceChannel() != null ? customer.getSourceChannel().name() : "UNKNOWN";
        interactionRepository.deleteByCustomerId(customer.getId());
        customerRepository.delete(customer);
        customerRepository.flush();

        Instant purgedAt = Instant.now();
        String auditLogId = null;
        if (piiAuditService != null) {
            CustomerPiiAuditLog tombstone = piiAuditService.logEvent(
                    ownerId,
                    actorUserId,
                    customerId,
                    CustomerPiiAuditService.ACTION_ERASURE_PURGE,
                    "ADMIN_API",
                    ipAddress,
                    "GDPR/PDPA Right-to-Erasure hard purge completed (source=" + sourceChannel
                            + ", purgedInteractions=" + interactionCount + ", piiRedacted=true)"
            );
            auditLogId = tombstone.getId();
        }
        return new CustomerPurgeResponse(customerId, true, interactionCount, auditLogId, purgedAt);
    }

    @Transactional
    public int purgeExpiredCustomers(Instant cutoff, int batchSize) {
        Instant effectiveCutoff = cutoff != null ? cutoff : Instant.now();
        int safeBatchSize = Math.min(1000, Math.max(1, batchSize));
        List<Customer> expired = customerRepository.findByRetentionExpiresAtBeforeOrderByRetentionExpiresAtAsc(
                effectiveCutoff,
                PageRequest.of(0, safeBatchSize)
        );
        int purgedCount = 0;
        for (Customer customer : expired) {
            long interactionCount = interactionRepository.countByCustomerId(customer.getId());
            String customerId = customer.getId();
            String ownerId = customer.getOwnerId();
            Instant expiredAt = customer.getRetentionExpiresAt();
            interactionRepository.deleteByCustomerId(customerId);
            customerRepository.delete(customer);
            if (piiAuditService != null) {
                piiAuditService.logEvent(
                        ownerId,
                        null,
                        customerId,
                        CustomerPiiAuditService.ACTION_RETENTION_PURGE,
                        "RETENTION_SCHEDULER",
                        null,
                        "Automatic PDPA retention expiry purge (expiredAt=" + expiredAt
                                + ", purgedInteractions=" + interactionCount + ")"
                );
            }
            purgedCount++;
        }
        if (purgedCount > 0) {
            customerRepository.flush();
        }
        return purgedCount;
    }

    @Transactional
    public UpsertResult upsertCustomer(CaptureCommand command) {
        boolean unauthenticatedChannel = isUnauthenticatedChannel(command.sourceChannel());
        if (command.sourceChannel() != CustomerSourceChannel.WIDGET_CHAT) {
            jsonCodec.validateCustomAttributesSize(command.customAttributes());
        }

        Optional<Customer> existingOpt = findMatchingCustomer(
                command.ownerId(),
                command.externalId(),
                command.email(),
                command.phone(),
                command.sourceSessionId()
        );

        boolean created = existingOpt.isEmpty();
        Customer customer = existingOpt.orElseGet(() -> new Customer(
                command.ownerId(),
                command.sourceChannel() != null ? command.sourceChannel() : CustomerSourceChannel.MANUAL
        ));

        if (hasText(command.externalId()) && (created || !unauthenticatedChannel || !hasText(customer.getExternalId()))) {
            customer.setExternalId(cleanNullable(command.externalId(), 128));
        }
        if (hasText(command.fullName()) && (created || !unauthenticatedChannel || !hasText(customer.getFullName()))) {
            customer.setFullName(cleanNullable(command.fullName(), 160));
        }
        if (hasText(command.email()) && (created || !unauthenticatedChannel || !hasText(customer.getEmail()))) {
            String normalizedEmail = extractorService.normalizeEmail(command.email());
            if (normalizedEmail != null) {
                customer.setEmail(normalizedEmail);
            }
        }
        if (hasText(command.phone()) && (created || !unauthenticatedChannel || !hasText(customer.getPhone()))) {
            String normalizedPhone = extractorService.normalizePhone(command.phone());
            if (normalizedPhone != null) {
                customer.setPhone(normalizedPhone);
            }
        }
        if (hasText(command.company()) && (created || !unauthenticatedChannel || !hasText(customer.getCompany()))) {
            customer.setCompany(cleanNullable(command.company(), 160));
        }
        if (hasText(command.country()) && (created || !unauthenticatedChannel || !hasText(customer.getCountry()))) {
            customer.setCountry(cleanNullable(command.country(), 120));
        }
        if (created && command.sourceChannel() != null) {
            customer.setSourceChannel(command.sourceChannel());
        }
        if (hasText(command.sourceBotId())) {
            customer.setSourceBotId(cleanNullable(command.sourceBotId(), 36));
        }
        if (hasText(command.sourceSessionId())) {
            customer.setSourceSessionId(cleanNullable(command.sourceSessionId(), 64));
        }
        if (hasText(command.sourceUrl())) {
            customer.setSourceUrl(cleanNullable(command.sourceUrl(), 512));
        }
        if (hasText(command.interestsSummary())) {
            customer.setInterestsSummary(cleanNullable(command.interestsSummary(), 4000));
        }
        if (hasText(command.notes()) && (created || !unauthenticatedChannel || !hasText(customer.getNotes()))) {
            customer.setNotes(cleanNullable(command.notes(), 4000));
        }

        if (command.tags() != null && !command.tags().isEmpty()) {
            Set<String> mergedTags = new LinkedHashSet<>(jsonCodec.readTags(customer.getTagsJson()));
            mergedTags.addAll(CustomerJsonCodec.normalizeTags(command.tags()));
            customer.setTagsJson(jsonCodec.writeTags(new ArrayList<>(mergedTags)));
        }

        if (command.customAttributes() != null && !command.customAttributes().isEmpty()) {
            Map<String, Object> mergedAttrs = new LinkedHashMap<>(jsonCodec.readObjectMap(customer.getCustomAttributesJson()));
            Map<String, Object> incomingAttrs = CustomerJsonCodec.normalizeObjectMap(command.customAttributes());
            if (!created && unauthenticatedChannel) {
                for (Map.Entry<String, Object> entry : incomingAttrs.entrySet()) {
                    mergedAttrs.putIfAbsent(entry.getKey(), entry.getValue());
                }
            } else {
                mergedAttrs.putAll(incomingAttrs);
            }
            if (command.sourceChannel() == CustomerSourceChannel.WIDGET_CHAT) {
                customer.setCustomAttributesJson(jsonCodec.writeObjectMapBounded(mergedAttrs, customer.getCustomAttributesJson()));
            } else {
                customer.setCustomAttributesJson(jsonCodec.writeObjectMap(mergedAttrs));
            }
        }

        CustomerLeadStatus effectiveRequestedStatus = unauthenticatedChannel ? null : command.requestedLeadStatus();
        CustomerLeadStatus nextStatus = extractorService.resolveAutoPromotedLeadStatus(
                created ? CustomerLeadStatus.NEW : customer.getLeadStatus(),
                effectiveRequestedStatus,
                customer.getEmail(),
                customer.getPhone()
        );
        customer.setLeadStatus(nextStatus);

        Instant now = Instant.now();
        applyConsentAndRetention(
                customer,
                command.consentGiven(),
                command.consentSource(),
                command.retentionExpiresAt(),
                command.sourceChannel() != null ? command.sourceChannel() : customer.getSourceChannel(),
                unauthenticatedChannel && !created,
                now
        );

        if (command.incrementMessageCount()) {
            customer.incrementMessageCount();
            customer.setLastInteractionAt(now);
        }
        if (hasText(command.userMessage())) {
            customer.setLastMessagePreview(cleanNullable(command.userMessage(), 500));
            customer.setLastInteractionAt(now);
        }
        customer.touch();

        Customer saved = customerRepository.saveAndFlush(customer);

        if (hasText(command.userMessage())) {
            String channelName = (command.sourceChannel() != null ? command.sourceChannel() : saved.getSourceChannel()).name();
            interactionRepository.save(new CustomerInteraction(
                    saved.getId(),
                    channelName,
                    cleanNullable(command.sourceSessionId(), 64),
                    "USER",
                    command.userMessage().trim(),
                    jsonCodec.writeStringMap(command.extractedFields()),
                    now
            ));
            if (hasText(command.assistantReply())) {
                interactionRepository.save(new CustomerInteraction(
                        saved.getId(),
                        channelName,
                        cleanNullable(command.sourceSessionId(), 64),
                        "ASSISTANT",
                        command.assistantReply().trim(),
                        null,
                        now.plusMillis(1)
                ));
            }
        }

        return new UpsertResult(saved, toView(saved), created);
    }

    private void applyConsentAndRetention(
            Customer customer,
            Boolean consentGiven,
            String consentSource,
            Instant explicitRetentionExpiresAt,
            CustomerSourceChannel channel,
            boolean protectExistingConsentFromUnauthenticatedRevoke,
            Instant now
    ) {
        if (Boolean.TRUE.equals(consentGiven)) {
            if (!customer.isConsentGiven() || customer.getConsentAt() == null) {
                customer.setConsentAt(now);
            }
            customer.setConsentGiven(true);
            String resolvedSource = hasText(consentSource)
                    ? cleanNullable(consentSource, 64)
                    : defaultConsentSource(channel);
            customer.setConsentSource(resolvedSource);
        } else if (Boolean.FALSE.equals(consentGiven) && !protectExistingConsentFromUnauthenticatedRevoke) {
            customer.setConsentGiven(false);
            customer.setConsentAt(null);
            if (hasText(consentSource)) {
                customer.setConsentSource(cleanNullable(consentSource, 64));
            } else {
                customer.setConsentSource(null);
            }
        } else if (hasText(consentSource) && !protectExistingConsentFromUnauthenticatedRevoke) {
            customer.setConsentSource(cleanNullable(consentSource, 64));
        }

        if (explicitRetentionExpiresAt != null && !protectExistingConsentFromUnauthenticatedRevoke) {
            customer.setRetentionExpiresAt(explicitRetentionExpiresAt);
        } else if (customer.getRetentionExpiresAt() == null || !protectExistingConsentFromUnauthenticatedRevoke) {
            customer.setRetentionExpiresAt(now.plus(Duration.ofDays(retentionDays)));
        }
    }

    private static String defaultConsentSource(CustomerSourceChannel channel) {
        if (channel == null) {
            return "MANUAL";
        }
        return switch (channel) {
            case CUSTOMER_EMBED -> "EMBED_FORM";
            case WIDGET_CHAT -> "WIDGET_CHAT";
            case EXTERNAL_API -> "EXTERNAL_API";
            case HUBCORE -> "HUBCORE";
            case MANUAL -> "ADMIN_MANUAL";
        };
    }

    public Optional<Customer> findMatchingCustomer(
            String ownerId,
            String externalId,
            String email,
            String phone,
            String sourceSessionId
    ) {
        if (hasText(externalId)) {
            Optional<Customer> byExternalId = customerRepository
                    .findFirstByOwnerIdAndExternalIdOrderByUpdatedAtDesc(ownerId, externalId.trim());
            if (byExternalId.isPresent()) {
                return byExternalId;
            }
        }
        if (hasText(email)) {
            String normalizedEmail = extractorService.normalizeEmail(email);
            if (normalizedEmail != null) {
                Optional<Customer> byEmail = customerRepository
                        .findFirstByOwnerIdAndEmailIgnoreCaseOrderByUpdatedAtDesc(ownerId, normalizedEmail);
                if (byEmail.isPresent()) {
                    return byEmail;
                }
            }
        }
        if (hasText(phone)) {
            List<String> phoneCandidates = extractorService.phoneLookupCandidates(phone);
            if (!phoneCandidates.isEmpty()) {
                Optional<Customer> byPhone = customerRepository
                        .findFirstByOwnerIdAndPhoneInOrderByUpdatedAtDesc(ownerId, phoneCandidates);
                if (byPhone.isPresent()) {
                    return byPhone;
                }
            }
        }
        if (hasText(sourceSessionId)) {
            return customerRepository.findFirstByOwnerIdAndSourceSessionIdOrderByUpdatedAtDesc(
                    ownerId,
                    sourceSessionId.trim()
            );
        }
        return Optional.empty();
    }

    public CustomerView toView(Customer customer) {
        return new CustomerView(
                customer.getId(),
                customer.getExternalId(),
                customer.getFullName(),
                customer.getEmail(),
                customer.getPhone(),
                customer.getCompany(),
                customer.getCountry(),
                customer.getLeadStatus(),
                customer.getSourceChannel(),
                customer.getSourceBotId(),
                customer.getSourceSessionId(),
                customer.getSourceUrl(),
                customer.getInterestsSummary(),
                jsonCodec.readTags(customer.getTagsJson()),
                jsonCodec.readObjectMap(customer.getCustomAttributesJson()),
                customer.getNotes(),
                customer.getMessageCount(),
                customer.getLastMessagePreview(),
                customer.getLastInteractionAt(),
                customer.isConsentGiven(),
                customer.getConsentAt(),
                customer.getConsentSource(),
                customer.getRetentionExpiresAt(),
                customer.getCreatedAt(),
                customer.getUpdatedAt()
        );
    }

    public CustomerInteractionView toInteractionView(CustomerInteraction interaction) {
        return new CustomerInteractionView(
                interaction.getId(),
                interaction.getChannel(),
                interaction.getSessionId(),
                interaction.getRole(),
                interaction.getContent(),
                jsonCodec.readStringMap(interaction.getExtractedFieldsJson()),
                interaction.getCreatedAt()
        );
    }

    private Customer findOwnedCustomer(String ownerId, String customerId) {
        return customerRepository.findByIdAndOwnerId(customerId, ownerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "CUSTOMER_NOT_FOUND",
                        "Customer was not found."
                ));
    }

    private String validateAndNormalizeEmail(String rawEmail) {
        if (!hasText(rawEmail)) {
            return null;
        }
        String normalized = extractorService.normalizeEmail(rawEmail);
        if (normalized == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_EMAIL", "Invalid email format.");
        }
        return normalized;
    }

    private String validateAndNormalizePhone(String rawPhone) {
        if (!hasText(rawPhone)) {
            return null;
        }
        String normalized = extractorService.normalizePhone(rawPhone);
        if (normalized == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CUSTOMER_PHONE", "Invalid phone number format.");
        }
        return normalized;
    }

    public static Map<String, String> buildExtractedSummaryMap(ExtractedCustomerAttributes extracted) {
        return extracted == null ? Map.of() : extracted.extractedFields();
    }

    private static boolean isUnauthenticatedChannel(CustomerSourceChannel channel) {
        return channel == CustomerSourceChannel.CUSTOMER_EMBED
                || channel == CustomerSourceChannel.WIDGET_CHAT;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String cleanNullable(String value, int maxLen) {
        if (!hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
