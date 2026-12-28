package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class RuleEngineRegistry {

    Map<String, DocumentRuleEvaluator> evaluators;

    public RuleEngineRegistry(List<DocumentRuleEvaluator> evaluatorList) {
        this.evaluators = evaluatorList.stream()
                .collect(Collectors.toUnmodifiableMap(DocumentRuleEvaluator::implementationKey, Function.identity()));
    }

    public DocumentRuleEvaluator resolve(String implementationKey) {
        DocumentRuleEvaluator evaluator = evaluators.get(implementationKey);
        if (evaluator == null) {
            throw new Appexception(ErrorCode.DOC_RULE_NOT_FOUND);
        }
        return evaluator;
    }
}
