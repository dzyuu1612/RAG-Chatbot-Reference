package com.blueai.customer.service;

import com.blueai.customer.model.Customer;
import com.blueai.customer.model.CustomerIngestionKey;
import com.blueai.customer.model.CustomerInteraction;
import com.blueai.customer.model.CustomerLeadStatus;
import com.blueai.customer.model.CustomerSourceChannel;
import com.blueai.customer.repository.CustomerIngestionKeyRepository;
import com.blueai.customer.repository.CustomerInteractionRepository;
import com.blueai.customer.repository.CustomerRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerServiceEmbedHardeningTest {

    private CustomerRepository customerRepository;
    private CustomerInteractionRepository interactionRepository;
    private CustomerJsonCodec jsonCodec;
    private CustomerService customerService;

    @BeforeEach
    void setUp() {
        customerRepository = mock(CustomerRepository.class);
        interactionRepository = mock(CustomerInteractionRepository.class);
        jsonCodec = new CustomerJsonCodec(new ObjectMapper());
        customerService = new CustomerService(
                customerRepository,
                interactionRepository,
                new CustomerAttributeExtractorService(),
                jsonCodec
        );
        when(customerRepository.saveAndFlush(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void blocksUnauthenticatedOverwriteOfSourceUrlAndInterestsSummaryAndCapsTagsAt50() {
        Customer existing = new Customer("owner-1", CustomerSourceChannel.EXTERNAL_API);
        existing.setEmail("vip@corp.vn");
        existing.setSourceUrl("https://crm.corp.vn/lead/42");
        existing.setInterestsSummary("Enterprise 100-seat contract");
        existing.setTagsJson(jsonCodec.writeTags(List.of("vip", "enterprise")));

        when(customerRepository.findFirstByOwnerIdAndEmailIgnoreCaseOrderByUpdatedAtDesc("owner-1", "vip@corp.vn"))
                .thenReturn(Optional.of(existing));

        List<String> sixtyTags = IntStream.range(1, 61).mapToObj(i -> "tag-" + i).toList();
        var result = customerService.upsertCustomer(new CustomerService.CaptureCommand(
                "owner-1", null, null, "vip@corp.vn", null, null, null,
                CustomerLeadStatus.CONVERTED, CustomerSourceChannel.CUSTOMER_EMBED,
                null, null,
                "https://attacker.site/phish",
                "Spoofed interest overwrite",
                sixtyTags,
                Map.of(), null, null, null, Map.of(), false
        ));

        assertThat(result.view().sourceUrl()).isEqualTo("https://crm.corp.vn/lead/42");
        assertThat(result.view().interestsSummary()).isEqualTo("Enterprise 100-seat contract");
        assertThat(result.view().tags()).hasSize(50);
        assertThat(result.view().tags()).startsWith("vip", "enterprise");
    }

    @Test
    void deduplicatesIdenticalCustomerInteractionWithin5Minutes() {
        Customer existing = new Customer("owner-1", CustomerSourceChannel.CUSTOMER_EMBED);
        existing.setEmail("repeat@corp.vn");
        when(customerRepository.findFirstByOwnerIdAndEmailIgnoreCaseOrderByUpdatedAtDesc("owner-1", "repeat@corp.vn"))
                .thenReturn(Optional.of(existing));

        Instant recent = Instant.now().minusSeconds(60);
        CustomerInteraction prior = new CustomerInteraction(
                existing.getId(), "CUSTOMER_EMBED", "sess-1", "USER", "Need pricing", null, recent);
        when(interactionRepository.findByCustomerIdOrderByCreatedAtAscIdAsc(existing.getId()))
                .thenReturn(List.of(prior));

        customerService.upsertCustomer(new CustomerService.CaptureCommand(
                "owner-1", null, null, "repeat@corp.vn", null, null, null,
                null, CustomerSourceChannel.CUSTOMER_EMBED, null, "sess-1",
                null, null, List.of(), Map.of(), null,
                "Need pricing", "Here is pricing", Map.of(), true
        ));
        verify(interactionRepository, times(0)).save(any(CustomerInteraction.class));

        // Different message is saved normally
        customerService.upsertCustomer(new CustomerService.CaptureCommand(
                "owner-1", null, null, "repeat@corp.vn", null, null, null,
                null, CustomerSourceChannel.CUSTOMER_EMBED, null, "sess-1",
                null, null, List.of(), Map.of(), null,
                "Different question", "Here is answer", Map.of(), true
        ));
        verify(interactionRepository, times(2)).save(any(CustomerInteraction.class));
    }

    @Test
    void debouncesCustomerApiKeyLastUsedAtUpdateWithin60Seconds() {
        CustomerIngestionKeyRepository keyRepo = mock(CustomerIngestionKeyRepository.class);
        CustomerEmbedViewerTokenService tokenService = mock(CustomerEmbedViewerTokenService.class);
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-14T10:00:00Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        CustomerKeyService keyService = new CustomerKeyService(keyRepo, tokenService, clock);

        String rawSecret = "bai_cust_test_secret_value";
        CustomerIngestionKey key = new CustomerIngestionKey(
                "owner-1", "ERP Key", "bai_cust_test",
                CustomerKeyService.sha256Hex(rawSecret), "cemb_pub123", null, false);
        when(keyRepo.findByKeyHashAndActiveTrue(CustomerKeyService.sha256Hex(rawSecret)))
                .thenReturn(Optional.of(key));

        // 1. First auth (lastUsedAt == null) -> updates lastUsedAt
        assertThat(keyService.authenticateApiKey(rawSecret)).isPresent();
        Instant firstUsedAt = key.getLastUsedAt();
        assertThat(firstUsedAt).isEqualTo(now.get());

        // 2. Second auth 30s later -> debounced (lastUsedAt unchanged)
        now.set(now.get().plusSeconds(30));
        assertThat(keyService.authenticateApiKey(rawSecret)).isPresent();
        assertThat(key.getLastUsedAt()).isEqualTo(firstUsedAt);

        // 3. Third auth 61s after firstUsedAt -> updates lastUsedAt
        now.set(firstUsedAt.plusSeconds(61));
        assertThat(keyService.authenticateApiKey(rawSecret)).isPresent();
        assertThat(key.getLastUsedAt()).isEqualTo(now.get());
    }
}
