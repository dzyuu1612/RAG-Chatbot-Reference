package com.blueai.service.hubcore;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HubCoreDataFilterServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HubCoreDataFilterService filterService = new HubCoreDataFilterService();

    @Test
    void stripsBlockedAndBuiltinSensitiveFieldsCaseInsensitivelyEvenIfListedInAllowedFields() throws Exception {
        JsonNode payload = objectMapper.readTree("""
                {
                  "items": [
                    {
                      "sku": "ESIM-JP-7D",
                      "name": "Japan Unlimited 7 Days",
                      "sellingPrice": 250000,
                      "costPrice": 110000,
                      "InternalMargin": 0.56,
                      "apiKey": "leak-me-not",
                      "password": "db-password",
                      "supplier": {
                        "vendorName": "TokyoTel",
                        "privateKey": "nested-private-key",
                        "costPrice": 99000
                      }
                    }
                  ]
                }
                """);

        var result = filterService.filter(
                payload,
                List.of(),
                List.of("sku", "name", "sellingPrice", "costPrice", "password", "supplier.vendorName", "supplier.privateKey", "supplier.costPrice"),
                List.of("costprice", "internalmargin"),
                20
        );

        assertThat(result.totalRawRecords()).isEqualTo(1);
        assertThat(result.returnedRecords()).isEqualTo(1);
        assertThat(result.strippedFields()).contains("costPrice", "InternalMargin", "apiKey", "password", "privateKey");

        Map<String, Object> record = result.filteredRecords().getFirst();
        assertThat(record)
                .containsEntry("sku", "ESIM-JP-7D")
                .containsEntry("name", "Japan Unlimited 7 Days")
                .containsEntry("sellingPrice", 250000)
                .doesNotContainKeys("costPrice", "InternalMargin", "apiKey", "password");

        @SuppressWarnings("unchecked")
        Map<String, Object> supplier = (Map<String, Object>) record.get("supplier");
        assertThat(supplier)
                .containsEntry("vendorName", "TokyoTel")
                .doesNotContainKeys("privateKey", "costPrice");
    }

    @Test
    void keepsOnlyAllowedFieldsWhenAllowlistConfiguredAndTruncatesToMaxRecords() throws Exception {
        JsonNode payload = objectMapper.readTree("""
                [
                  {"id": "1", "title": "Plan 1", "price": 100, "internalNote": "n1"},
                  {"id": "2", "title": "Plan 2", "price": 200, "internalNote": "n2"},
                  {"id": "3", "title": "Plan 3", "price": 300, "internalNote": "n3"},
                  {"id": "4", "title": "Plan 4", "price": 400, "internalNote": "n4"}
                ]
                """);

        var result = filterService.filter(
                payload,
                List.of(),
                List.of("id, title", "price"),
                List.of(),
                2
        );

        assertThat(result.totalRawRecords()).isEqualTo(4);
        assertThat(result.returnedRecords()).isEqualTo(2);
        assertThat(result.strippedFields()).containsExactly("internalNote");
        assertThat(result.filteredRecords()).hasSize(2);
        assertThat(result.filteredRecords().get(0)).containsOnlyKeys("id", "title", "price");
        assertThat(result.filteredRecords().get(1)).containsEntry("id", "2");
    }

    @Test
    void extractsScopedContainersAndFiltersByAllowedScopes() throws Exception {
        JsonNode scopedPayload = objectMapper.readTree("""
                {
                  "products": [
                    {"sku": "P-1", "name": "Asia eSIM"}
                  ],
                  "orders": [
                    {"orderId": "ORD-999", "customerSecret": "hidden"}
                  ],
                  "faq": [
                    {"question": "How to activate?", "answer": "Scan QR"}
                  ]
                }
                """);

        var result = filterService.filter(
                scopedPayload,
                List.of("products", "faq"),
                List.of(),
                List.of(),
                10
        );

        assertThat(result.totalRawRecords()).isEqualTo(2);
        assertThat(result.returnedRecords()).isEqualTo(2);
        assertThat(result.filteredRecords().toString())
                .contains("P-1", "How to activate?")
                .doesNotContain("ORD-999");
    }

    @Test
    void supportsPackageListDataResultsAndRecordScopeAttribute() throws Exception {
        JsonNode packageListPayload = objectMapper.readTree("""
                {
                  "packageList": [
                    {"scope": "pricing", "sku": "KR-5D", "price": 180000},
                    {"scope": "orders", "orderId": "ORD-123", "total": 180000}
                  ]
                }
                """);

        var result = filterService.filter(
                packageListPayload,
                List.of("pricing"),
                List.of(),
                List.of(),
                10
        );

        assertThat(result.totalRawRecords()).isEqualTo(1);
        assertThat(result.returnedRecords()).isEqualTo(1);
        assertThat(result.filteredRecords().getFirst()).containsEntry("sku", "KR-5D");
    }

    @Test
    void filtersNestedObjectsAndArraysRecursivelyWithDotPathsAndRedactsUnlistedSubObjects() throws Exception {
        JsonNode payload = objectMapper.readTree("""
                {
                  "items": [
                    {
                      "sku": "ESIM-GLOBAL-30D",
                      "status": "TOP_LEVEL_UNLISTED",
                      "order": {
                        "status": "CONFIRMED",
                        "internalCost": 45000,
                        "items": [
                          {"sku": "ADDON-5GB", "warehouseBin": "BIN-9", "token": "hidden-tok"}
                        ]
                      },
                      "customer": {
                        "tier": "VIP_GOLD",
                        "nationalId": "001099000123"
                      },
                      "wholeSubObject": {
                        "unlistedSecretA": "alpha",
                        "unlistedSecretB": "beta"
                      }
                    }
                  ]
                }
                """);

        var result = filterService.filter(
                payload,
                List.of(),
                List.of("sku", "order.status", "order.items.sku", "customer.tier", "wholeSubObject"),
                List.of(),
                10
        );

        assertThat(result.returnedRecords()).isEqualTo(1);
        Map<String, Object> record = result.filteredRecords().getFirst();
        assertThat(record)
                .containsOnlyKeys("sku", "order", "customer")
                .doesNotContainKeys("status", "wholeSubObject");

        @SuppressWarnings("unchecked")
        Map<String, Object> order = (Map<String, Object>) record.get("order");
        assertThat(order).containsOnlyKeys("status", "items");
        assertThat(order.get("status")).isEqualTo("CONFIRMED");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> orderItems = (List<Map<String, Object>>) order.get("items");
        assertThat(orderItems).hasSize(1);
        assertThat(orderItems.getFirst()).containsOnlyKeys("sku").containsEntry("sku", "ADDON-5GB");

        @SuppressWarnings("unchecked")
        Map<String, Object> customer = (Map<String, Object>) record.get("customer");
        assertThat(customer).containsOnlyKeys("tier").containsEntry("tier", "VIP_GOLD");

        assertThat(result.strippedFields()).contains(
                "status", "internalCost", "warehouseBin", "token", "nationalId", "wholeSubObject", "unlistedSecretA"
        );
    }

    @Test
    void ranksBlueSimEsimPackagesByBilingualDestinationAliasesAndQueryTokensBeforeMaxRecordsTruncation() throws Exception {
        StringBuilder arr = new StringBuilder("{\"data\":{\"packageList\":[");
        // 80 alphabetically-earlier non-matching packages (Afghanistan, Albania, ...)
        for (int i = 1; i <= 80; i++) {
            if (i > 1) arr.append(',');
            arr.append("""
                    {"sku":"BS-AF-%dD","name":"Afghanistan %dGB 7 Days","locationCodes":["AF"],"price":%d}
                    """.formatted(i, (i % 10) + 1, 100000 + i));
        }
        arr.append("""
                ,{"sku":"BS-MY-7D","name":"Malaysia 10GB 7 Days","locationCodes":["MY"],"price":155000}
                ,{"sku":"BS-JP-15D","name":"Japan 10GB 15 Days","locationCodes":["JP"],"price":290000}
                ,{"sku":"BS-JP-7D","name":"Japan Unlimited 7 Days","locationCodes":["JP"],"price":220000}
                ,{"sku":"BS-KR-5D","name":"South Korea 5GB 5 Days","locationCodes":["KR"],"price":175000}
                ,{"sku":"BS-US-10D","name":"United States 15GB 10 Days","locationCodes":["US"],"price":320000}
                """);
        arr.append("]}}");
        JsonNode blueSimCatalog = objectMapper.readTree(arr.toString());

        // 1. Vietnamese Japan query with "không giới hạn" (must rank Japan 7D #1, Japan 15D #2, and NOT false-match Korea via "giới hạn")
        var jpResult = filterService.filter(
                blueSimCatalog,
                List.of(),
                List.of(),
                List.of(),
                2,
                "Tư vấn gói eSIM đi Nhật 7 ngày không giới hạn"
        );
        assertThat(jpResult.totalRawRecords()).isEqualTo(85);
        assertThat(jpResult.returnedRecords()).isEqualTo(2);
        assertThat(jpResult.filteredRecords().get(0)).containsEntry("sku", "BS-JP-7D");
        assertThat(jpResult.filteredRecords().get(1)).containsEntry("sku", "BS-JP-15D");

        // 2. Vietnamese "đi Mỹ" / unaccented "di my" ranks US (NOT Malaysia ISO "MY"!)
        var usAccented = filterService.filter(
                blueSimCatalog, List.of(), List.of(), List.of(), 1, "Cho mình hỏi gói eSIM đi Mỹ"
        );
        assertThat(usAccented.filteredRecords().getFirst()).containsEntry("sku", "BS-US-10D");

        var usUnaccented = filterService.filter(
                blueSimCatalog, List.of(), List.of(), List.of(), 1, "goi esim di my 10 ngay"
        );
        assertThat(usUnaccented.filteredRecords().getFirst()).containsEntry("sku", "BS-US-10D");

        // 3. Vietnamese "đi Mã Lai" / "Malaysia" ranks MY
        var myResult = filterService.filter(
                blueSimCatalog, List.of(), List.of(), List.of(), 1, "Gói cước đi Mã Lai 7 ngày"
        );
        assertThat(myResult.filteredRecords().getFirst()).containsEntry("sku", "BS-MY-7D");

        // 4. Unmatched generic greeting preserves original catalog order (BS-AF-1D, BS-AF-2D)
        var fallbackOrder = filterService.filter(
                blueSimCatalog, List.of(), List.of(), List.of(), 2, "Xin chào shop"
        );
        assertThat(fallbackOrder.filteredRecords().get(0)).containsEntry("sku", "BS-AF-1D");
        assertThat(fallbackOrder.filteredRecords().get(1)).containsEntry("sku", "BS-AF-2D");
    }
}
