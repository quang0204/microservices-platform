package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

// Kiểm thử SafeRuleEvaluator (AND/OR/NOT, nested, priority, effective dates, security validation)
class ConditionalRuleAndResolverTest {

    private final SafeRuleEvaluator evaluator = new SafeRuleEvaluator();

    @Test
    void safeRuleEvaluatorSupportsNestedAndOrNotComparisonsPriorityAndEffectiveDates() {
        Map<String, Object> ruleConfig = Map.of("rules", List.of(
                Map.of(
                        "id", "R_LOW_PRIO",
                        "priority", 10,
                        "effectiveFrom", "2026-01-01",
                        "effectiveTo", "2026-12-31",
                        "condition", Map.of(
                                "op", "AND",
                                "children", List.of(
                                        Map.of("op", "EQ", "field", "customer_type", "value", "CORPORATE"),
                                        Map.of("op", "GTE", "field", "sum_assured_raw", "value", 500000000))),
                        "layoutCode", "STANDARD_CORP",
                        "enableSections", List.of("CORP_BASE"),
                        "setVariables", Map.of("tier", "SILVER")),
                Map.of(
                        "id", "R_HIGH_PRIO_VIP",
                        "priority", 100,
                        "effectiveFrom", "2026-01-01",
                        "effectiveTo", "2026-12-31",
                        "condition", Map.of(
                                "op", "AND",
                                "children", List.of(
                                        Map.of("op", "IN", "field", "product_code", "value", List.of("CORPORATE_GROUP", "HEALTH_PLUS")),
                                        Map.of("op", "NOT", "child", Map.of("op", "IS_NULL", "field", "customer.tax_code")),
                                        Map.of("op", "OR", "children", List.of(
                                                Map.of("op", "GT", "field", "sum_assured_raw", "value", 2000000000),
                                                Map.of("op", "GTE", "field", "benefit_count", "value", 3))))),
                        "layoutCode", "VIP_CORP",
                        "enableSections", List.of("VIP_CONCIERGE"),
                        "setVariables", Map.of("tier", "PLATINUM")),
                Map.of(
                        "id", "R_EXPIRED_2025",
                        "priority", 999,
                        "effectiveFrom", "2025-01-01",
                        "effectiveTo", "2025-12-31",
                        "condition", Map.of("op", "EQ", "field", "customer_type", "value", "CORPORATE"),
                        "setVariables", Map.of("tier", "EXPIRED_SHOULD_NOT_APPLY"))
        ));

        Map<String, Object> ctx = Map.of(
                "customer_type", "CORPORATE",
                "product_code", "CORPORATE_GROUP",
                "sum_assured_raw", new BigDecimal("3000000000"),
                "benefit_count", 2,
                "customer", Map.of("tax_code", "0101234567"));

        RuleEvaluationResult res = evaluator.evaluateRules(ctx, ruleConfig, LocalDate.of(2026, 6, 15));
        assertEquals("VIP_CORP", res.getLayoutCode());
        assertEquals("PLATINUM", res.getDerivedVariables().get("tier"));
        assertTrue(res.getEnabledSectionCodes().containsAll(List.of("CORP_BASE", "VIP_CONCIERGE")));
    }

    @Test
    void validatorRejectsUnsafeFieldExpressionsInvalidOperatorsAndBadDateRanges() {
        // Chặn biểu thức kiểu SpEL / Java code injection trong field path
        Map<String, Object> spelInjection = Map.of("rules", List.of(
                Map.of("id", "R1", "condition", Map.of(
                        "op", "EQ", "field", "T(java.lang.Runtime).getRuntime().exec('calc')", "value", "x"))));
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> evaluator.validateRuleConfig(spelInjection)).getErrorCode());

        // Chặn toán tử không hợp lệ
        Map<String, Object> badOp = Map.of("rules", List.of(
                Map.of("id", "R1", "condition", Map.of("op", "EVAL_JS", "field", "customer_type", "value", "x"))));
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> evaluator.validateRuleConfig(badOp)).getErrorCode());

        // Chặn effectiveFrom > effectiveTo
        Map<String, Object> badDates = Map.of("rules", List.of(
                Map.of("id", "R1", "effectiveFrom", "2026-12-31", "effectiveTo", "2026-01-01")));
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> evaluator.validateRuleConfig(badDates)).getErrorCode());
    }
}
