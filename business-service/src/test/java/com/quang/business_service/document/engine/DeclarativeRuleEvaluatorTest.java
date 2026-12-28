package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

// Module B Unit Tests: DeclarativeRuleEvaluator (all operators, nested AST, priority, conflict rejection, clauses, sections)
class DeclarativeRuleEvaluatorTest {

    private final SafeRuleEvaluator safeRuleEvaluator = new SafeRuleEvaluator();
    private final DeclarativeRuleEvaluator declarativeRule = new DeclarativeRuleEvaluator(safeRuleEvaluator);

    @Test
    void supportsAllOperatorsMultipleMatchingRulesPriorityAndReusableClauses() {
        Map<String, Object> ruleConfig = Map.of(
                "clauses", Map.of(
                        "VIP_MARGIN", "Ưu đãi lãi suất ký quỹ 9.5%/năm cho khách hàng VIP.",
                        "NO_COLLATERAL_NOTE", "Không yêu cầu bổ sung tài sản đảm bảo ngoài danh mục ký quỹ."),
                "rules", List.of(
                        Map.of(
                                "id", "R_BASE",
                                "priority", 10,
                                "effectiveFrom", "2026-01-01",
                                "effectiveTo", "2026-12-31",
                                "condition", Map.of(
                                        "op", "AND",
                                        "children", List.of(
                                                Map.of("op", "EXISTS", "field", "account.holderName"),
                                                Map.of("op", "NOT_EXISTS", "field", "blacklistReason"),
                                                Map.of("op", "NE", "field", "status", "value", "LOCKED"),
                                                Map.of("op", "NOT_EMPTY", "field", "securities"),
                                                Map.of("op", "EMPTY", "field", "warnings"))),
                                "layoutCode", "STANDARD_MARGIN",
                                "enableSections", List.of("BASE_SECTION"),
                                "enableClauses", List.of("NO_COLLATERAL_NOTE"),
                                "setVariables", Map.of("tier_label", "STANDARD")),
                        Map.of(
                                "id", "R_VIP_OVERRIDE",
                                "priority", 100,
                                "effectiveFrom", "2026-01-01",
                                "effectiveTo", "2026-12-31",
                                "condition", Map.of(
                                        "op", "AND",
                                        "children", List.of(
                                                Map.of("op", "NOT_IN", "field", "customerTier", "value", List.of("RESTRICTED", "BLOCKED")),
                                                Map.of("op", "CONTAINS", "field", "account.tags", "value", "VIP"),
                                                Map.of("op", "GT", "field", "creditLimit", "value", 1000000000),
                                                Map.of("op", "LTE", "field", "interestRate", "value", 12.0))),
                                "layoutCode", "VIP_MARGIN_LAYOUT",
                                "enableSections", List.of("VIP_SECTION"),
                                "enableClauses", List.of("VIP_MARGIN"),
                                "setVariables", Map.of("tier_label", "VIP", "is_vip", true))
                ));

        ResolvedBusinessData data = ResolvedBusinessData.builder()
                .documentTypeCode("MARGIN_CONTRACT")
                .normalizedFields(Map.of(
                        "effectiveDate", "2026-06-15",
                        "status", "ACTIVE",
                        "customerTier", "VIP",
                        "creditLimit", 2000000000L,
                        "interestRate", 9.5,
                        "warnings", List.of(),
                        "account", Map.of("holderName", "Nguyễn Văn A", "tags", List.of("VIP", "MARGIN"))))
                .tables(Map.of("securities", List.of(Map.of("symbol", "VNM"))))
                .build();

        RuleEvaluationResult res = declarativeRule.evaluate(data, ruleConfig);
        assertEquals("VIP_MARGIN_LAYOUT", res.getLayoutCode());
        assertEquals("VIP", res.getDerivedVariables().get("tier_label"));
        assertEquals(Boolean.TRUE, res.getDerivedVariables().get("is_vip"));
        assertEquals("Ưu đãi lãi suất ký quỹ 9.5%/năm cho khách hàng VIP.", res.getDerivedVariables().get("clause_vip_margin"));
        assertEquals("Không yêu cầu bổ sung tài sản đảm bảo ngoài danh mục ký quỹ.", res.getDerivedVariables().get("clause_no_collateral_note"));
        assertTrue(res.getEnabledSectionCodes().containsAll(List.of("BASE_SECTION", "VIP_SECTION")));
    }

    @Test
    void rejectsSamePriorityRuleConflictsAndUndeclaredClausesBeforePublish() {
        // 2 rule cùng priority = 50, hiệu lực giao nhau, ghi đè cùng biến tier -> phải bị từ chối
        Map<String, Object> conflicting = Map.of("rules", List.of(
                Map.of("id", "R1", "priority", 50, "effectiveFrom", "2026-01-01", "effectiveTo", "2026-12-31",
                        "setVariables", Map.of("tier", "A")),
                Map.of("id", "R2", "priority", 50, "effectiveFrom", "2026-06-01", "effectiveTo", "2026-12-31",
                        "setVariables", Map.of("tier", "B"))));
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> safeRuleEvaluator.validateTemplateConfig(conflicting)).getErrorCode());

        // enableClauses tham chiếu clause chưa khai báo -> bị từ chối
        Map<String, Object> unknownClause = Map.of("rules", List.of(
                Map.of("id", "R1", "priority", 10, "enableClauses", List.of("MISSING_CLAUSE"))));
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> safeRuleEvaluator.validateTemplateConfig(unknownClause)).getErrorCode());
    }
}
