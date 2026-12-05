package com.blueai.service.customer;

import com.blueai.config.auth.ApiException;
import com.blueai.model.customer.Customer;
import com.blueai.model.customer.CustomerIngestionKey;
import com.blueai.model.customer.CustomerSourceChannel;
import com.blueai.repository.customer.CustomerIngestionKeyRepository;
import com.blueai.service.studio.WidgetRateLimiter;
import com.blueai.view.customer.CreateCustomerIngestionKeyRequest;
import com.blueai.view.customer.CustomerEmbedCollectRequest;
import com.blueai.view.customer.CustomerEmbedCollectResponse;
import com.blueai.view.customer.CustomerView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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

    @Test
    void rejectsBlankOrWildcardAllowedOriginsOnEmbedEndpointsWhenStrictModeEnabled() {
        CustomerEmbedService strictOriginService = new CustomerEmbedService(
                keyService,
                originValidator,
                customerService,
                extractorService,
                jsonCodec,
                rateLimiter,
                120,
                true,
                true
        );

        CustomerIngestionKey blankOriginsKey = new CustomerIngestionKey(
                "owner-embed-1", "Blank Origins", "bai_cust_5678", "1".repeat(64),
                "cemb_blank_origins", null, true
        );
        CustomerIngestionKey wildcardOriginsKey = new CustomerIngestionKey(
                "owner-embed-1", "Wildcard Origins", "bai_cust_9999", "2".repeat(64),
                "cemb_wildcard_origins", "https://partner.example.com, *", true
        );
        when(keyService.requireActiveEmbedKey("cemb_blank_origins")).thenReturn(blankOriginsKey);
        when(keyService.requireActiveEmbedKey("cemb_wildcard_origins")).thenReturn(wildcardOriginsKey);

        assertThatThrownBy(() -> strictOriginService.getConfig("cemb_blank_origins", "https://partner.example.com"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getCode()).isEqualTo("EMBED_ORIGIN_ALLOWLIST_REQUIRED");
                });
        assertThatThrownBy(() -> strictOriginService.getProfile(
                "cemb_wildcard_origins", "EXT-1", "vtok1.signed", "https://partner.example.com", "203.0.113.5"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(ex.getCode()).isEqualTo("EMBED_ORIGIN_ALLOWLIST_REQUIRED");
                });

        CustomerIngestionKeyRepository repo = mock(CustomerIngestionKeyRepository.class);
        CustomerKeyService strictKeyService = new CustomerKeyService(
                repo, mock(CustomerEmbedViewerTokenService.class), null, true, Clock.systemUTC()
        );
        assertThatThrownBy(() -> strictKeyService.createKey(
                "owner-1", new CreateCustomerIngestionKeyRequest("Wildcard Key", "*", true)))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo("WILDCARD_ORIGIN_NOT_ALLOWED");
                });
    }

    @Test
    void debouncesTouchLastUsedAtIfStaleWithSixtySecondClockWindow() {
        final Instant[] currentInstant = {Instant.parse("2026-12-05T07:00:00Z")};
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant[0];
            }
        };

        CustomerIngestionKeyRepository repo = mock(CustomerIngestionKeyRepository.class);
        CustomerEmbedViewerTokenService viewerTokenService = mock(CustomerEmbedViewerTokenService.class);
        CustomerKeyService debouncedKeyService = new CustomerKeyService(
                repo, viewerTokenService, null, false, mutableClock
        );

        String rawToken = "bai_cust_secret_token_for_debounce_test";
        CustomerIngestionKey storedKey = new CustomerIngestionKey(
                "owner-1", "S2S Key", "bai_cust_secret_to",
                CustomerKeyService.sha256Hex(rawToken), "cemb_debounce_1", "https://partner.test", true
        );
        ReflectionTestUtils.setField(storedKey, "id", "key-id-debounce-1");
        when(repo.findByKeyHashAndActiveTrue(CustomerKeyService.sha256Hex(rawToken)))
                .thenReturn(Optional.of(storedKey));

        // t = 0s: first authentication touches DB once
        Instant t0 = currentInstant[0];
        assertThat(debouncedKeyService.authenticateApiKey(rawToken)).isPresent();
        verify(repo, times(1)).touchLastUsedAtIfStale(
                eq("key-id-debounce-1"), eq(t0), eq(t0.minusSeconds(60)));
        assertThat(storedKey.getLastUsedAt()).isEqualTo(t0);

        // t = 10s & t = 59s: within 60s window -> zero DB writes
        currentInstant[0] = t0.plusSeconds(10);
        assertThat(debouncedKeyService.authenticateApiKey(rawToken)).isPresent();
        currentInstant[0] = t0.plusSeconds(59);
        debouncedKeyService.verifyEmbedViewerToken(storedKey, "EXT-1", "vtok1.test");
        verify(repo, times(1)).touchLastUsedAtIfStale(any(), any(), any());
        assertThat(storedKey.getLastUsedAt()).isEqualTo(t0);

        // t = 61s: past 60s threshold -> touches DB a second time
        Instant t61 = t0.plus(Duration.ofSeconds(61));
        currentInstant[0] = t61;
        assertThat(debouncedKeyService.authenticateApiKey(rawToken)).isPresent();
        verify(repo, times(2)).touchLastUsedAtIfStale(any(), any(), any());
        assertThat(storedKey.getLastUsedAt()).isEqualTo(t61);
    }
}
