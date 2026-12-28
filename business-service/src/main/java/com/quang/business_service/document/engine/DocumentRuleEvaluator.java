package com.quang.business_service.document.engine;

import java.util.Map;

// Java Rule Evaluator có version bằng implementationKey (không eval code tự do từ DB)
public interface DocumentRuleEvaluator {
    String implementationKey();

    RuleEvaluationResult evaluate(ResolvedBusinessData data, Map<String, Object> ruleConfig);
}
