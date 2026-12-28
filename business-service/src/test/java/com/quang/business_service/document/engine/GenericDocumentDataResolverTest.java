package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

// Module A Unit Tests: GenericDocumentDataResolver (schema, nested, mappings, null, formatting, collections, immutability)
class GenericDocumentDataResolverTest {

    private final GenericDocumentDataResolver resolver = new GenericDocumentDataResolver();

    @Test
    void resolvesNestedDataMappingsFormattingAndCollectionsWithoutMutatingRawInput() {
        Map<String, Object> templateConfig = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of(
                        "requiredFields", List.of("account.holderName", "creditLimit", "effectiveDate"),
                        "fieldTypes", Map.of(
                                "account.holderName", "STRING",
                                "creditLimit", "NUMBER",
                                "interestRate", "NUMBER",
                                "effectiveDate", "DATE",
                                "isVip", "BOOLEAN",
                                "securities", "ARRAY")),
                "fieldMappings", Map.of(
                        "holder_name", "account.holderName",
                        "optional_alias", Map.of("source", "account.missingField", "defaultValue", "N/A")),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words"),
                        "effectiveDate", Map.of("type", "DATE", "targetField", "effective_date_vn"),
                        "interestRate", Map.of("type", "PERCENT", "targetField", "interest_rate_pct"),
                        "maintenanceRatio", Map.of("type", "NUMBER", "targetField", "maintenance_ratio_fmt")),
                "collections", Map.of(
                        "securities", Map.of("source", "securities", "indexField", "row_no", "asTable", true),
                        "appendices", Map.of("source", "appendices", "indexField", "idx", "asTable", false)));

        Map<String, Object> rawAccount = new LinkedHashMap<>();
        rawAccount.put("holderName", "Trịnh Văn Quang");
        rawAccount.put("accountNo", "012C998877");
        Map<String, Object> rawInput = new LinkedHashMap<>();
        rawInput.put("account", rawAccount);
        rawInput.put("creditLimit", 2000000000L);
        rawInput.put("interestRate", 10.5);
        rawInput.put("maintenanceRatio", 135.5);
        rawInput.put("effectiveDate", "2026-12-21");
        rawInput.put("isVip", true);
        rawInput.put("nullableNote", null);
        rawInput.put("securities", List.of(
                Map.of("symbol", "VNM", "marginRate", "50%"),
                Map.of("symbol", "FPT", "marginRate", "50%")));
        rawInput.put("appendices", List.of());

        ResolvedBusinessData resolved = resolver.resolve("MARGIN_CONTRACT", "MRG-01", "u1", rawInput, templateConfig);

        // Raw input không bị thay đổi
        assertFalse(rawInput.containsKey("credit_limit_vnd"));
        assertFalse(rawInput.containsKey("holder_name"));

        // Mappings, formatting, nested data & null handling
        assertEquals("Trịnh Văn Quang", resolved.getNormalizedFields().get("holder_name"));
        assertEquals("N/A", resolved.getNormalizedFields().get("optional_alias"));
        assertEquals("2.000.000.000 VNĐ", resolved.getNormalizedFields().get("credit_limit_vnd"));
        assertEquals("Hai tỷ đồng", resolved.getNormalizedFields().get("credit_limit_words"));
        assertEquals("21/12/2026", resolved.getNormalizedFields().get("effective_date_vn"));
        assertEquals("10.5%", resolved.getNormalizedFields().get("interest_rate_pct"));
        assertEquals("135,5", resolved.getNormalizedFields().get("maintenance_ratio_fmt"));
        assertNull(resolved.getNormalizedFields().get("nullableNote"));

        // Table rows & custom indexField + empty collection
        assertEquals(2, resolved.getTables().get("securities").size());
        assertEquals("1", resolved.getTables().get("securities").get(0).get("row_no"));
        assertEquals("FPT", resolved.getTables().get("securities").get(1).get("symbol"));
        assertEquals(0, resolved.getNormalizedFields().get("appendices_count"));
        assertEquals(List.of(), resolved.getNormalizedFields().get("appendices"));
    }

    @Test
    void rejectsMissingRequiredFieldAndInvalidFieldType() {
        Map<String, Object> config = Map.of(
                "dataSchema", Map.of(
                        "requiredFields", List.of("account.holderName", "creditLimit"),
                        "fieldTypes", Map.of("creditLimit", "NUMBER", "effectiveDate", "DATE")));

        // Thiếu required field lồng nhau
        Map<String, Object> missingReq = Map.of("account", Map.of(), "creditLimit", 1000000);
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> resolver.resolve("MARGIN_CONTRACT", "R1", "u1", missingReq, config)).getErrorCode());

        // Sai kiểu dữ liệu NUMBER
        Map<String, Object> badType = Map.of("account", Map.of("holderName", "A"), "creditLimit", "not-a-number");
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> resolver.resolve("MARGIN_CONTRACT", "R2", "u1", badType, config)).getErrorCode());

        // Sai kiểu dữ liệu DATE
        Map<String, Object> badDate = Map.of("account", Map.of("holderName", "A"), "creditLimit", 5000000, "effectiveDate", "21-12-2026");
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> resolver.resolve("MARGIN_CONTRACT", "R3", "u1", badDate, config)).getErrorCode());
    }

    @Test
    void supportsNestedTargetMappingFallbackSourceCountFieldAndFormattingDefaultValue() {
        Map<String, Object> config = Map.of(
                "fieldMappings", Map.of(
                        "customer.full_name", Map.of("source", "customer.fullName", "fallbackSource", List.of("customerName", "legacyName"), "defaultValue", ""),
                        "customer.id_number", Map.of("source", "customer.idNumber", "defaultValue", "N/A"),
                        "product_name", Map.of("source", "productName", "fallbackSource", "productCode", "defaultValue", "DEFAULT_PROD")),
                "formattingConfig", Map.of(
                        "annualPremium", Map.of("type", "VND", "targetField", "annual_premium_formatted", "defaultValue", 0)),
                "collections", Map.of(
                        "beneficiaries", Map.of("source", "beneficiaries", "indexField", "stt", "countField", "beneficiary_count", "asTable", true),
                        "appendices", Map.of("source", "appendices", "indexField", "idx", "countField", "appendix_count", "asTable", false)));

        Map<String, Object> rawCustomer = new LinkedHashMap<>();
        rawCustomer.put("fullName", "   ");
        Map<String, Object> rawInput = new LinkedHashMap<>();
        rawInput.put("customer", rawCustomer);
        rawInput.put("customerName", "Nguyễn Văn Fallback");
        rawInput.put("productCode", "LIFE_CARE");
        rawInput.put("annualPremium", null);
        rawInput.put("beneficiaries", List.of(Map.of("full_name", "Trần Thị B")));
        rawInput.put("appendices", List.of());

        ResolvedBusinessData resolved = resolver.resolve("INSURANCE_CONTRACT", "INS-01", "u1", rawInput, config);
        Map<String, Object> fields = resolved.getNormalizedFields();

        // Không tạo key phẳng "customer.full_name" ở root, mà ghi đúng vào nested Map customer
        assertFalse(fields.containsKey("customer.full_name"));
        assertFalse(rawCustomer.containsKey("full_name")); // rawInput không bị biến đổi
        @SuppressWarnings("unchecked")
        Map<String, Object> customerMap = (Map<String, Object>) fields.get("customer");
        assertEquals("Nguyễn Văn Fallback", customerMap.get("full_name"));
        assertEquals("N/A", customerMap.get("id_number"));

        // fallbackSource cho product_name và formatting defaultValue cho annualPremium null
        assertEquals("LIFE_CARE", fields.get("product_name"));
        assertEquals("0 VNĐ", fields.get("annual_premium_formatted"));

        // countField cấu hình tùy biến (số ít) thay vì hardcode targetKey + "_count"
        assertEquals(1, fields.get("beneficiary_count"));
        assertEquals(0, fields.get("appendix_count"));
        assertEquals("1", resolved.getTables().get("beneficiaries").get(0).get("stt"));
    }
}
