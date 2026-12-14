package com.blueai.customer.service;

import com.blueai.auth.exception.ApiException;
import com.blueai.customer.model.Customer;
import com.blueai.customer.model.CustomerInteraction;
import com.blueai.customer.model.CustomerLeadStatus;
import com.blueai.customer.model.CustomerSourceChannel;
import com.blueai.customer.repository.CustomerInteractionRepository;
import com.blueai.customer.repository.CustomerRepository;
import com.blueai.customer.service.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import com.blueai.customer.dto.CustomerDetailView;
import com.blueai.customer.dto.CustomerInteractionView;
import com.blueai.customer.dto.CustomerPageView;
import com.blueai.customer.dto.CustomerStatsView;
import com.blueai.customer.dto.CustomerView;
import com.blueai.customer.dto.UpsertCustomerRequest;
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

    public static final int MAX_TAGS = 50;
    private static final Duration INTERACTION_DEDUP_WINDOW = Duration.ofMinutes(5);

    private final CustomerRepository customerRepository;
    private final CustomerInteractionRepository interactionRepository;
    private final CustomerAttributeExtractorService extractorService;
    private final CustomerJsonCodec jsonCodec;

    public CustomerService(
            CustomerRepository customerRepository,
            CustomerInteractionRepository interactionRepository,
            CustomerAttributeExtractorService extractorService,
            CustomerJsonCodec jsonCodec
    ) {
        this.customerRepository = customerRepository;
        this.interactionRepository = interactionRepository;
        this.extractorService = extractorService;
        this.jsonCodec = jsonCodec;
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
            boolean incrementMessageCount
    ) {
    }

    public record UpsertResult(Customer customer, CustomerView view, boolean created) {
    }

    @Transactional(readOnly = true)
    public CustomerPageView listCustomers(
            String ownerId,
            String query,
            CustomerLeadStatus leadStatus,
            CustomerSourceChannel sourceChannel,
            int page,
            int size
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

    @Transactional(readOnly = true)
    public CustomerDetailView getCustomerDetail(String ownerId, String customerId) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
        List<CustomerInteractionView> interactions = interactionRepository
                .findByCustomerIdOrderByCreatedAtAscIdAsc(customer.getId())
                .stream()
                .map(this::toInteractionView)
                .toList();
        return new CustomerDetailView(toView(customer), interactions);
    }

    @Transactional(readOnly = true)
    public CustomerView getByExternalId(String ownerId, String externalId) {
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
        return toView(customer);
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
                false
        ));
        return result.view();
    }

    @Transactional
    public CustomerView updateCustomer(String ownerId, String customerId, UpsertCustomerRequest request) {
        Customer customer = findOwnedCustomer(ownerId, customerId);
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
        if (hasText(command.sourceUrl()) && (created || !unauthenticatedChannel || !hasText(customer.getSourceUrl()))) {
            customer.setSourceUrl(cleanNullable(command.sourceUrl(), 512));
        }
        if (hasText(command.interestsSummary()) && (created || !unauthenticatedChannel || !hasText(customer.getInterestsSummary()))) {
            customer.setInterestsSummary(cleanNullable(command.interestsSummary(), 4000));
        }
        if (hasText(command.notes()) && (created || !unauthenticatedChannel || !hasText(customer.getNotes()))) {
            customer.setNotes(cleanNullable(command.notes(), 4000));
        }

        if (command.tags() != null && !command.tags().isEmpty()) {
            Set<String> mergedTags = new LinkedHashSet<>(jsonCodec.readTags(customer.getTagsJson()));
            mergedTags.addAll(CustomerJsonCodec.normalizeTags(command.tags()));
            List<String> cappedTags = mergedTags.size() > MAX_TAGS
                    ? mergedTags.stream().limit(MAX_TAGS).toList()
                    : new ArrayList<>(mergedTags);
            customer.setTagsJson(jsonCodec.writeTags(cappedTags));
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
            String userContent = command.userMessage().trim();
            List<CustomerInteraction> recentInteractions = created
                    ? List.of()
                    : interactionRepository.findByCustomerIdOrderByCreatedAtAscIdAsc(saved.getId());
            Instant dedupCutoff = now.minus(INTERACTION_DEDUP_WINDOW);
            if (!hasRecentDuplicateInteraction(recentInteractions, channelName, "USER", userContent, dedupCutoff)) {
                interactionRepository.save(new CustomerInteraction(
                        saved.getId(),
                        channelName,
                        cleanNullable(command.sourceSessionId(), 64),
                        "USER",
                        userContent,
                        jsonCodec.writeStringMap(command.extractedFields()),
                        now
                ));
                if (hasText(command.assistantReply())) {
                    String replyContent = command.assistantReply().trim();
                    if (!hasRecentDuplicateInteraction(recentInteractions, channelName, "ASSISTANT", replyContent, dedupCutoff)) {
                        interactionRepository.save(new CustomerInteraction(
                                saved.getId(),
                                channelName,
                                cleanNullable(command.sourceSessionId(), 64),
                                "ASSISTANT",
                                replyContent,
                                null,
                                now.plusMillis(1)
                        ));
                    }
                }
            }
        }

        return new UpsertResult(saved, toView(saved), created);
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

    private static boolean hasRecentDuplicateInteraction(
            List<CustomerInteraction> interactions,
            String channel,
            String role,
            String content,
            Instant cutoff
    ) {
        if (interactions == null || interactions.isEmpty()) {
            return false;
        }
        for (CustomerInteraction interaction : interactions) {
            if (interaction.getCreatedAt() != null
                    && !interaction.getCreatedAt().isBefore(cutoff)
                    && channel.equals(interaction.getChannel())
                    && role.equals(interaction.getRole())
                    && interaction.getContent() != null
                    && content.equals(interaction.getContent().trim())) {
                return true;
            }
        }
        return false;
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
