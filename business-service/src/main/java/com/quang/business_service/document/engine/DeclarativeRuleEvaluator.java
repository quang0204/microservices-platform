package com.quang.business_service.document.engine;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

// Rule Evaluator thuần khai báo JSON (DECLARATIVE_V1) — dùng cho mọi loại hợp đồng mới không cần code Java riêng
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DeclarativeRuleEvaluator implements DocumentRuleEvaluator {

    public static final String KEY = "DECLARATIVE_V1";

    SafeRuleEvaluator safeRuleEvaluator;

    @Override
    public String implementationKey() {
        return KEY;
    }

    @Override
    public RuleEvaluationResult evaluate(ResolvedBusinessData data, Map<String, Object> ruleConfig) {
        Map<String, Object> context = new LinkedHashMap<>();
        if (data.getNormalizedFields() != null) {
            context.putAll(data.getNormalizedFields());
        }
        if (data.getTables() != null) {
            context.putAll(data.getTables());
        }
        LocalDate asOf = resolveEffectiveDate(context);
        return safeRuleEvaluator.evaluateRules(context, ruleConfig, asOf);
    }

    private LocalDate resolveEffectiveDate(Map<String, Object> context) {
        for (String key : new String[]{"effectiveDate", "effective_date_iso"}) {
            Object val = context.get(key);
            if (val instanceof LocalDate ld) return ld;
            if (val instanceof String s && s.trim().length() == 10) {
                try {
                    return LocalDate.parse(s.trim());
                } catch (Exception ignored) {
                }
            }
        }
        return LocalDate.now();
    }
}
