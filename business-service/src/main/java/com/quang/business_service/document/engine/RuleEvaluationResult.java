package com.quang.business_service.document.engine;

import lombok.*;
import lombok.experimental.FieldDefaults;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class RuleEvaluationResult {
    String layoutCode;
    List<String> enabledSectionCodes;
    List<String> enabledClauseCodes;
    List<String> matchedRuleIds;
    Map<String, Object> derivedVariables;
}
