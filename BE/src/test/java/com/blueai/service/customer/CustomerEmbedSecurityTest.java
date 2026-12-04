package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.Customer;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.service.studio.WidgetRateLimiter;
import com.blueai.view.customer.CustomerEmbedCollectRequest;
import com.blueai.view.customer.CustomerEmbedCollectResponse;
import com.blueai.view.customer.CustomerView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerEmbedSecurityTest {

    private CustomerKeyService keyService;
    private CustomerOriginValidator originValidator;
    private CustomerService customerService;
    private CustomerAttributeExtractorService extractorService;
    private CustomerJsonCodec jsonCodec;
    private WidgetRateLimiter rateLimiter;
    private CustomerIngestionKey activeKey;

    @BeforeEach
    void setUp() {
        keyService = mock(CustomerKeyService.class);
        originValidator = new CustomerOriginValidator();
        customerService = mock(CustomerService.class);
        extractorService = new CustomerAttributeExtractorService();
        jsonCodec = new CustomerJsonCodec(new ObjectMapper());
        rateLimiter = mock(WidgetRateLimiter.class);

        activeKey = new CustomerIngestionKey(
                "owner-embed-1",
                "Landing Embed",
                "bai_cust_1234",
                "0".repeat(64),
                "cemb_public_test_1",
                "https://partner.example.com",
                true
        );
        when(keyService.requireActiveEmbedKey("cemb_public_test_1")).thenReturn(activeKey);
    }

    @Test
    void rejectsEmbedCollectWithoutConsentWhenRequireConsentIsEnabled() {
        CustomerEmbedService strictEmbedService = new CustomerEmbedService(
                keyService,
                originValidator,
                customerService,
                extractorService,
                jsonCodec,
                rateLimiter,
                120,
                true
        );

        CustomerEmbedCollectRequest missingConsent = new CustomerEmbedCollectRequest(
                null, "Trần Văn Nam", "nam@partner.example.com", "0901234567",
                "Partner Co", "VN", "Tư vấn gói eSIM", null,
                "https://partner.example.com/form", List.of(), Map.of(), null,
                null, null, null
        );
        assertThatThrownBy(() -> strictEmbedService.collect(
                "cemb_public_test_1",
                "https://partner.example.com",
                "https://partner.example.com/form",
                missingConsent
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getCode()).isEqualTo("CONSENT_REQUIRED");
                });

        CustomerEmbedCollectRequest falseConsent = new CustomerEmbedCollectRequest(
                null, "Trần Văn Nam", "nam@partner.example.com", "0901234567",
                "Partner Co", "VN", "Tư vấn gói eSIM", null,
                "https://partner.example.com/form", List.of(), Map.of(), null,
                false, "EMBED_FORM", null
        );
        assertThatThrownBy(() -> strictEmbedService.collect(
                "cemb_public_test_1",
                "https://partner.example.com",
                "https://partner.example.com/form",
                falseConsent
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("CONSENT_REQUIRED"));

        verify(customerService, never()).upsertCustomer(any());
    }

    @Test
    void propagatesConsentGivenAndEmbedFormConsentSourceAndLogsEmbedProfileView() {
        CustomerEmbedService strictEmbedService = new CustomerEmbedService(
                keyService,
                originValidator,
                customerService,
                extractorService,
                jsonCodec,
                rateLimiter,
                120,
                true
        );

        Customer saved = new Customer("owner-embed-1", CustomerSourceChannel.CUSTOMER_EMBED);
        saved.setConsentGiven(true);
        saved.setConsentSource("EMBED_FORM");
        CustomerView savedView = mock(CustomerView.class);
        when(customerService.upsertCustomer(any())).thenReturn(new CustomerService.UpsertResult(saved, savedView, true));

        CustomerEmbedCollectRequest consented = new CustomerEmbedCollectRequest(
                "EXT-77", "Trần Văn Nam", "nam@partner.example.com", "0901234567",
                "Partner Co", "VN", "Tư vấn gói eSIM", null,
                "https://partner.example.com/form", List.of("pdpa"), Map.of(), null,
                true, null, null
        );
        CustomerEmbedCollectResponse resp = strictEmbedService.collect(
                "cemb_public_test_1",
                "https://partner.example.com",
                "https://partner.example.com/form",
                consented
        );

        assertThat(resp.accepted()).isTrue();
        ArgumentCaptor<CustomerService.CaptureCommand> cmdCaptor = ArgumentCaptor.forClass(CustomerService.CaptureCommand.class);
        verify(customerService).upsertCustomer(cmdCaptor.capture());
        assertThat(cmdCaptor.getValue().consentGiven()).isTrue();
        assertThat(cmdCaptor.getValue().consentSource()).isEqualTo("EMBED_FORM");

        when(customerService.getByExternalId(
                "owner-embed-1",
                "EXT-77",
                CustomerPiiAuditService.ACTION_EMBED_VIEW_PROFILE,
                "CUSTOMER_EMBED",
                "198.51.100.42"
        )).thenReturn(savedView);

        CustomerView profile = strictEmbedService.getProfile(
                "cemb_public_test_1",
                "EXT-77",
                "vtok1.signed",
                "https://partner.example.com",
                "198.51.100.42"
        );
        assertThat(profile).isSameAs(savedView);
        verify(keyService).verifyEmbedViewerToken(activeKey, "EXT-77", "vtok1.signed");
        verify(customerService).getByExternalId(
                "owner-embed-1",
                "EXT-77",
                CustomerPiiAuditService.ACTION_EMBED_VIEW_PROFILE,
                "CUSTOMER_EMBED",
                "198.51.100.42"
        );
    }
}
