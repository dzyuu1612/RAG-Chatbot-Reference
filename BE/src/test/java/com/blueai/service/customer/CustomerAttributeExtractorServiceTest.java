package com.blueai.service.customer;

import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.service.customer.CustomerAttributeExtractorService.ExtractedCustomerAttributes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CustomerAttributeExtractorServiceTest {

    private final CustomerAttributeExtractorService extractor = new CustomerAttributeExtractorService();

    @Test
    void extractsVietnameseContactCompanyDestinationAndInquiry() {
        String message = "Xin chào, tên tôi là Nguyễn Minh Anh, từ công ty TNHH Sao Việt. "
                + "Mình cần tư vấn gói eSIM đi Nhật Bản 10 ngày, email minh.anh@saoviet.vn, sđt 0909 123 456.";

        ExtractedCustomerAttributes result = extractor.extract(message);

        assertThat(result.fullName()).isEqualTo("Nguyễn Minh Anh");
        assertThat(result.company()).isEqualTo("TNHH Sao Việt");
        assertThat(result.email()).isEqualTo("minh.anh@saoviet.vn");
        assertThat(result.phone()).isEqualTo("0909123456");
        assertThat(result.country()).isEqualTo("Japan");
        assertThat(result.interestsSummary()).contains("gói eSIM đi Nhật Bản 10 ngày");
        assertThat(result.hasVerifiedContact()).isTrue();
        assertThat(result.extractedFields()).containsEntry("email", "minh.anh@saoviet.vn");
        assertThat(result.extractedFields()).containsEntry("phone", "0909123456");
    }

    @Test
    void extractsEnglishAttributesAndInternationalE164Phone() {
        String message = "Hi, my name is Sarah Jenkins, working at Globex Solutions. "
                + "We are interested in Enterprise AI chatbot pricing for Singapore, "
                + "my email is Sarah.Jenkins@Globex.io and phone +1 415 555 2671.";

        ExtractedCustomerAttributes result = extractor.extract(message);

        assertThat(result.fullName()).isEqualTo("Sarah Jenkins");
        assertThat(result.company()).isEqualTo("Globex Solutions");
        assertThat(result.email()).isEqualTo("sarah.jenkins@globex.io");
        assertThat(result.phone()).isEqualTo("+14155552671");
        assertThat(result.country()).isEqualTo("Singapore");
        assertThat(result.interestsSummary()).containsIgnoringCase("Enterprise AI chatbot pricing");
    }

    @Test
    void normalizesPlus84AndDomesticVietnamesePhonesWithLookupCandidates() {
        ExtractedCustomerAttributes plus84 = extractor.extract("Mình là Trần Bảo, sđt +84 912.345.678");
        assertThat(plus84.fullName()).isEqualTo("Trần Bảo");
        assertThat(plus84.phone()).isEqualTo("+84912345678");
        assertThat(extractor.phoneLookupCandidates("+84912345678"))
                .contains("+84912345678", "0912345678", "84912345678");
    }

    @Test
    void doesNotFalseMatchDatesOrderYearsPricesOrCommonWords() {
        String message = "I am looking for order status from 2026-12-04 or 15/08/2026 during 2025-2026, "
                + "giá 250.000đ. Mình cần giải pháp cập nhật mỹ phẩm vào chủ nhật.";

        ExtractedCustomerAttributes result = extractor.extract(message);

        assertThat(result.phone()).isNull();
        assertThat(result.email()).isNull();
        assertThat(result.fullName()).isNull();
        assertThat(result.country()).isNull();
        assertThat(result.hasVerifiedContact()).isFalse();
    }

    @Test
    void mergesExplicitCustomerContextAndCustomAttributes() {
        Map<String, Object> context = Map.of(
                "externalId", "crm-user-88",
                "name", "Lê Hoàng Nam",
                "company", "BlueCom JSC",
                "tags", List.of("vip", "enterprise"),
                "planTier", "GOLD",
                "seatCount", 25
        );

        ExtractedCustomerAttributes result = extractor.extract(
                "Cần báo giá tích hợp webhook, email nam.le@bluecom.vn",
                context
        );

        assertThat(result.externalId()).isEqualTo("crm-user-88");
        assertThat(result.fullName()).isEqualTo("Lê Hoàng Nam");
        assertThat(result.company()).isEqualTo("BlueCom JSC");
        assertThat(result.email()).isEqualTo("nam.le@bluecom.vn");
        assertThat(result.tags()).containsExactly("vip", "enterprise");
        assertThat(result.customAttributes())
                .containsEntry("planTier", "GOLD")
                .containsEntry("seatCount", 25);
    }

    @Test
    void autoPromotesNewLeadToQualifiedWhenVerifiedContactPresent() {
        assertThat(extractor.resolveAutoPromotedLeadStatus(
                CustomerLeadStatus.NEW, null, "lead@example.com", null))
                .isEqualTo(CustomerLeadStatus.QUALIFIED);

        assertThat(extractor.resolveAutoPromotedLeadStatus(
                CustomerLeadStatus.NEW, null, null, "0901234567"))
                .isEqualTo(CustomerLeadStatus.QUALIFIED);

        assertThat(extractor.resolveAutoPromotedLeadStatus(
                CustomerLeadStatus.NEW, null, null, null))
                .isEqualTo(CustomerLeadStatus.NEW);

        assertThat(extractor.resolveAutoPromotedLeadStatus(
                CustomerLeadStatus.CONVERTED, null, "lead@example.com", "0901234567"))
                .isEqualTo(CustomerLeadStatus.CONVERTED);
    }
}
