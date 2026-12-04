package com.blueai.service.customer;

import com.blueai.model.customer.Customer;
import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerPiiAuditLog;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.repository.customer.CustomerInteractionRepository;
import com.blueai.repository.customer.CustomerPiiAuditLogRepository;
import com.blueai.repository.customer.CustomerRepository;
import com.blueai.view.customer.CustomerDetailView;
import com.blueai.view.customer.CustomerPiiAuditLogView;
import com.blueai.view.customer.CustomerPurgeResponse;
import com.blueai.view.customer.CustomerView;
import com.blueai.view.customer.UpsertCustomerRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerServiceTest {

    private CustomerRepository customerRepository;
    private CustomerInteractionRepository interactionRepository;
    private CustomerPiiAuditLogRepository auditLogRepository;
    private CustomerPiiAuditService piiAuditService;
    private CustomerService customerService;

    private final List<CustomerPiiAuditLog> recordedAuditLogs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        customerRepository = mock(CustomerRepository.class);
        interactionRepository = mock(CustomerInteractionRepository.class);
        auditLogRepository = mock(CustomerPiiAuditLogRepository.class);
        recordedAuditLogs.clear();

        when(auditLogRepository.saveAndFlush(any(CustomerPiiAuditLog.class))).thenAnswer(inv -> {
            CustomerPiiAuditLog log = inv.getArgument(0);
            recordedAuditLogs.add(log);
            return log;
        });
        when(customerRepository.saveAndFlush(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        piiAuditService = new CustomerPiiAuditService(auditLogRepository);
        customerService = new CustomerService(
                customerRepository,
                interactionRepository,
                new CustomerAttributeExtractorService(),
                new CustomerJsonCodec(new ObjectMapper()),
                piiAuditService,
                180
        );
    }

    @Test
    void stampsPdpaConsentAndAutoCalculatesRetentionExpiryOnCreateAndUpdate() {
        Instant before = Instant.now();

        CustomerView created = customerService.createCustomer(
                "owner-1",
                new UpsertCustomerRequest(
                        "EXT-101",
                        "Lê Minh Anh",
                        "minh.anh@enterprise.vn",
                        "0901234567",
                        "Enterprise VN",
                        "VN",
                        CustomerLeadStatus.QUALIFIED,
                        CustomerSourceChannel.MANUAL,
                        "https://enterprise.vn/contact",
                        "Cần tư vấn PDPA",
                        List.of("pdpa", "vip"),
                        Map.of("tier", "Gold"),
                        "Khách đồng ý lưu trữ",
                        true,
                        "WEB_CONSENT_V1",
                        null
                )
        );

        assertThat(created.consentGiven()).isTrue();
        assertThat(created.consentAt()).isNotNull().isAfterOrEqualTo(before);
        assertThat(created.consentSource()).isEqualTo("WEB_CONSENT_V1");
        assertThat(created.retentionExpiresAt())
                .isNotNull()
                .isAfter(before.plus(Duration.ofDays(179)))
                .isBefore(Instant.now().plus(Duration.ofDays(181)));
    }

    @Test
    void logsViewProfileAndErasurePurgeTombstoneWithoutRawPiiLeakage() {
        Customer stored = new Customer("owner-1", CustomerSourceChannel.CUSTOMER_EMBED);
        stored.setFullName("Nguyễn Thị Bích");
        stored.setEmail("bich.nguyen@secret.vn");
        stored.setPhone("0988777666");
        stored.setConsentGiven(true);
        stored.setConsentAt(Instant.now().minusSeconds(600));
        stored.setConsentSource("EMBED_FORM");

        when(customerRepository.findByIdAndOwnerId(stored.getId(), "owner-1")).thenReturn(Optional.of(stored));
        when(interactionRepository.findByCustomerIdOrderByCreatedAtAscIdAsc(stored.getId())).thenReturn(List.of());
        when(interactionRepository.countByCustomerId(stored.getId())).thenReturn(4L);

        CustomerDetailView detail = customerService.getCustomerDetail("owner-1", "admin-user-1", stored.getId(), "203.0.113.10");
        assertThat(detail.customer().consentGiven()).isTrue();
        assertThat(recordedAuditLogs).hasSize(1);
        assertThat(recordedAuditLogs.get(0).getAction()).isEqualTo(CustomerPiiAuditService.ACTION_VIEW_PROFILE);
        assertThat(recordedAuditLogs.get(0).getIpAddress()).isEqualTo("203.0.113.10");

        CustomerPurgeResponse purgeResponse = customerService.purgeCustomerForErasure(
                "owner-1",
                "admin-user-1",
                stored.getId(),
                "203.0.113.10"
        );

        verify(interactionRepository).deleteByCustomerId(stored.getId());
        verify(customerRepository).delete(stored);
        assertThat(purgeResponse.purged()).isTrue();
        assertThat(purgeResponse.purgedInteractions()).isEqualTo(4L);
        assertThat(purgeResponse.auditLogId()).isNotBlank();

        assertThat(recordedAuditLogs).hasSize(2);
        CustomerPiiAuditLog tombstone = recordedAuditLogs.get(1);
        assertThat(tombstone.getAction()).isEqualTo(CustomerPiiAuditService.ACTION_ERASURE_PURGE);
        assertThat(tombstone.getCustomerId()).isEqualTo(stored.getId());
        assertThat(tombstone.getDetail())
                .contains("Right-to-Erasure")
                .doesNotContain("bich.nguyen@secret.vn")
                .doesNotContain("0988777666")
                .doesNotContain("Nguyễn Thị Bích");

        when(customerRepository.findByIdAndOwnerId(stored.getId(), "owner-1")).thenReturn(Optional.empty());
        when(auditLogRepository.findByOwnerIdAndCustomerIdOrderByCreatedAtDescIdDesc(
                eq("owner-1"), eq(stored.getId()), any(Pageable.class)))
                .thenReturn(List.of(tombstone, recordedAuditLogs.get(0)));

        List<CustomerPiiAuditLogView> auditAfterPurge = customerService.getCustomerPiiAuditLogs("owner-1", stored.getId(), 20);
        assertThat(auditAfterPurge).hasSize(2);
        assertThat(auditAfterPurge.get(0).action()).isEqualTo("ERASURE_PURGE");
    }

    @Test
    void retentionSchedulerPurgesExpiredCustomersAndRespectsDisabledFlag() {
        Customer expired = new Customer("owner-1", CustomerSourceChannel.WIDGET_CHAT);
        expired.setFullName("Expired Lead");
        expired.setRetentionExpiresAt(Instant.now().minus(Duration.ofDays(2)));

        when(customerRepository.findByRetentionExpiresAtBeforeOrderByRetentionExpiresAtAsc(any(Instant.class), any(Pageable.class)))
                .thenReturn(List.of(expired));
        when(interactionRepository.countByCustomerId(expired.getId())).thenReturn(2L);

        CustomerRetentionScheduler disabledScheduler = new CustomerRetentionScheduler(customerService, false, 50);
        assertThat(disabledScheduler.runScheduledCleanup()).isZero();
        verify(customerRepository, never()).delete(any());

        CustomerRetentionScheduler enabledScheduler = new CustomerRetentionScheduler(customerService, true, 50);
        int purged = enabledScheduler.runScheduledCleanup();
        assertThat(purged).isEqualTo(1);

        ArgumentCaptor<Customer> deletedCaptor = ArgumentCaptor.forClass(Customer.class);
        verify(customerRepository).delete(deletedCaptor.capture());
        assertThat(deletedCaptor.getValue().getId()).isEqualTo(expired.getId());
        assertThat(recordedAuditLogs).hasSize(1);
        assertThat(recordedAuditLogs.get(0).getAction()).isEqualTo(CustomerPiiAuditService.ACTION_RETENTION_PURGE);
        assertThat(recordedAuditLogs.get(0).getChannel()).isEqualTo("RETENTION_SCHEDULER");
    }
}
