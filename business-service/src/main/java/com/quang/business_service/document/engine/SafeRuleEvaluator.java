package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

// Bộ kiểm tra & đánh giá rule khai báo an toàn (JSON AST):
// Hỗ trợ EQ, NE, NEQ, GT, GTE, LT, LTE, EXISTS, NOT_EXISTS, EMPTY, NOT_EMPTY, IN, NOT_IN, CONTAINS, IS_NULL, IS_NOT_NULL, AND, OR, NOT.
// Có kiểm tra xung đột (conflict) cùng priority trước khi publish. Không dùng SpEL / ScriptEngine / reflection.
@Component
public class SafeRuleEvaluator {

    private static final int MAX_NESTING_DEPTH = 5;
    private static final Pattern SAFE_FIELD_PATH = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*$");
    private static final Set<String> LOGICAL_OPS = Set.of("AND", "OR", "NOT");
    private static final Set<String> COMPARE_OPS = Set.of(
            "EQ", "NE", "NEQ", "GT", "GTE", "LT", "LTE",
            "EXISTS", "NOT_EXISTS", "EMPTY", "NOT_EMPTY",
            "IS_NULL", "IS_NOT_NULL", "IN", "NOT_IN", "CONTAINS");
    private static final Set<String> VALID_SCHEMA_TYPES = Set.of("STRING", "NUMBER", "BOOLEAN", "DATE", "ARRAY", "OBJECT");
    private static final Set<String> VALID_FORMAT_TYPES = Set.of("VND", "DATE", "PERCENT", "NUMBER");

    // Kiểm tra toàn bộ cấu hình template trước khi publish (schemaVersion, dataSchema, fieldMappings, formattingConfig, imageAssets, clauses, rules, conflicts)
    public void validateTemplateConfig(Map<String, Object> config) {
        if (config == null || config.isEmpty()) return;
        validateDataSchema(config.get("dataSchema"));
        validateFieldMappings(config.get("fieldMappings"));
        validateFormattingConfig(config.get("formattingConfig"));
        ImageAssetResolver.validateImageAssetsConfig(config.get("imageAssets"));
        validateRuleConfig(config);
    }

    @SuppressWarnings("unchecked")
    public void validateRuleConfig(Map<String, Object> ruleConfig) {
        if (ruleConfig == null || ruleConfig.isEmpty()) return;

        Map<String, String> declaredClauses = extractDeclaredClauses(ruleConfig.get("clauses"));
        Object rawRules = ruleConfig.get("rules");
        if (rawRules == null) return;
        if (!(rawRules instanceof List<?> rulesList)) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }

        Set<String> seenIds = new HashSet<>();
        List<Map<String, Object>> parsedRules = new ArrayList<>();
        for (Object item : rulesList) {
            if (!(item instanceof Map<?, ?> ruleMap)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            Object idObj = ruleMap.get("id");
            if (idObj == null || idObj.toString().isBlank() || !seenIds.add(idObj.toString().trim())) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            if (ruleMap.get("priority") != null && !(ruleMap.get("priority") instanceof Number)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            LocalDate from = parseDateStrict(ruleMap.get("effectiveFrom"));
            LocalDate to = parseDateStrict(ruleMap.get("effectiveTo"));
            if (from != null && to != null && from.isAfter(to)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            Object condObj = ruleMap.get("condition");
            if (condObj != null) {
                validateConditionNode(condObj, 0);
            }
            if (ruleMap.get("enableClauses") instanceof List<?> clauseList) {
                for (Object c : clauseList) {
                    if (c == null || !declaredClauses.containsKey(c.toString().trim())) {
                        throw new Appexception(ErrorCode.VALIDATION_ERROR);
                    }
                }
            }
            parsedRules.add((Map<String, Object>) ruleMap);
        }

        // Kiểm tra conflict: cấm 2 rule cùng priority và có thời gian hiệu lực giao nhau ghi đè cùng biến hoặc cùng layoutCode
        validateNoSamePriorityConflicts(parsedRules);
    }

    @SuppressWarnings("unchecked")
    public RuleEvaluationResult evaluateRules(
            Map<String, Object> context,
            Map<String, Object> ruleConfig,
            LocalDate asOfDate) {
        validateRuleConfig(ruleConfig);

        Map<String, Object> derived = new LinkedHashMap<>();
        Set<String> enabledSections = new LinkedHashSet<>();
        Set<String> enabledClauses = new LinkedHashSet<>();
        List<String> matchedRuleIds = new ArrayList<>();
        String winningLayout = null;

        if (ruleConfig == null || !(ruleConfig.get("rules") instanceof List<?> rawRules)) {
            return RuleEvaluationResult.builder()
                    .enabledSectionCodes(List.of())
                    .enabledClauseCodes(List.of())
                    .matchedRuleIds(List.of())
                    .derivedVariables(Map.of())
                    .build();
        }

        Map<String, String> declaredClauses = extractDeclaredClauses(ruleConfig.get("clauses"));
        LocalDate evalDate = asOfDate != null ? asOfDate : LocalDate.now();
        List<Map<String, Object>> sortedRules = new ArrayList<>();
        for (Object item : rawRules) {
            sortedRules.add((Map<String, Object>) item);
        }
        // Sắp xếp deterministic theo (priority ASC, id ASC) để rule priority cao hơn chạy sau và thắng rõ ràng
        sortedRules.sort(Comparator
                .comparingInt((Map<String, Object> r) -> parseInt(r.get("priority"), 0))
                .thenComparing(r -> String.valueOf(r.get("id"))));

        for (Map<String, Object> rule : sortedRules) {
            if (!isEffectiveOn(rule, evalDate)) continue;
            Object cond = rule.get("condition");
            boolean matched = cond == null || evaluateCondition(cond, context);
            if (!matched) continue;
            matchedRuleIds.add(String.valueOf(rule.get("id")).trim());

            if (rule.get("layoutCode") != null && !rule.get("layoutCode").toString().isBlank()) {
                winningLayout = rule.get("layoutCode").toString().trim();
            }
            if (rule.get("enableSections") instanceof List<?> sections) {
                for (Object s : sections) {
                    if (s != null) enabledSections.add(s.toString().trim());
                }
            }
            if (rule.get("disableSections") instanceof List<?> disabled) {
                for (Object s : disabled) {
                    if (s != null) enabledSections.remove(s.toString().trim());
                }
            }
            if (rule.get("enableClauses") instanceof List<?> clauses) {
                for (Object c : clauses) {
                    if (c == null) continue;
                    String code = c.toString().trim();
                    String text = declaredClauses.get(code);
                    if (text != null) {
                        enabledClauses.add(code);
                        String key = code.toLowerCase(Locale.ROOT);
                        derived.put("clause_" + key, text);
                        derived.put("has_clause_" + key, true);
                    }
                }
            }
            if (rule.get("setVariables") instanceof Map<?, ?> vars) {
                vars.forEach((k, v) -> derived.put(String.valueOf(k), v));
            }
        }

        return RuleEvaluationResult.builder()
                .layoutCode(winningLayout)
                .enabledSectionCodes(new ArrayList<>(enabledSections))
                .enabledClauseCodes(new ArrayList<>(enabledClauses))
                .matchedRuleIds(matchedRuleIds)
                .derivedVariables(derived)
                .build();
    }

    private void validateNoSamePriorityConflicts(List<Map<String, Object>> rules) {
        for (int i = 0; i < rules.size(); i++) {
            Map<String, Object> a = rules.get(i);
            int prioA = parseInt(a.get("priority"), 0);
            LocalDate fromA = parseDateStrict(a.get("effectiveFrom"));
            LocalDate toA = parseDateStrict(a.get("effectiveTo"));
            for (int j = i + 1; j < rules.size(); j++) {
                Map<String, Object> b = rules.get(j);
                int prioB = parseInt(b.get("priority"), 0);
                if (prioA != prioB) continue;

                LocalDate fromB = parseDateStrict(b.get("effectiveFrom"));
                LocalDate toB = parseDateStrict(b.get("effectiveTo"));
                if (!dateRangesOverlap(fromA, toA, fromB, toB)) continue;

                // Xung đột layoutCode cùng priority
                if (a.get("layoutCode") != null && b.get("layoutCode") != null
                        && !a.get("layoutCode").toString().equals(b.get("layoutCode").toString())) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
                // Xung đột setVariables cùng key cùng priority
                if (a.get("setVariables") instanceof Map<?, ?> varsA && b.get("setVariables") instanceof Map<?, ?> varsB) {
                    for (Object key : varsA.keySet()) {
                        if (varsB.containsKey(key) && !Objects.equals(varsA.get(key), varsB.get(key))) {
                            throw new Appexception(ErrorCode.VALIDATION_ERROR);
                        }
                    }
                }
                // Xung đột enableSections vs disableSections cùng priority
                if (hasSectionToggleConflict(a.get("enableSections"), b.get("disableSections"))
                        || hasSectionToggleConflict(b.get("enableSections"), a.get("disableSections"))) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
            }
        }
    }

    private boolean hasSectionToggleConflict(Object enabledObj, Object disabledObj) {
        if (!(enabledObj instanceof List<?> enabled) || !(disabledObj instanceof List<?> disabled)) return false;
        Set<String> enabledSet = new HashSet<>();
        for (Object s : enabled) {
            if (s != null) enabledSet.add(s.toString().trim());
        }
        for (Object s : disabled) {
            if (s != null && enabledSet.contains(s.toString().trim())) return true;
        }
        return false;
    }

    private boolean dateRangesOverlap(LocalDate fromA, LocalDate toA, LocalDate fromB, LocalDate toB) {
        LocalDate startA = fromA != null ? fromA : LocalDate.MIN;
        LocalDate endA = toA != null ? toA : LocalDate.MAX;
        LocalDate startB = fromB != null ? fromB : LocalDate.MIN;
        LocalDate endB = toB != null ? toB : LocalDate.MAX;
        return !startA.isAfter(endB) && !startB.isAfter(endA);
    }

    private void validateDataSchema(Object schemaObj) {
        if (schemaObj == null) return;
        if (!(schemaObj instanceof Map<?, ?> schema)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
        if (schema.get("requiredFields") instanceof List<?> req) {
            for (Object f : req) {
                if (f == null || !SAFE_FIELD_PATH.matcher(f.toString().trim()).matches()) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
            }
        }
        if (schema.get("fieldTypes") instanceof Map<?, ?> types) {
            for (Map.Entry<?, ?> e : types.entrySet()) {
                String path = String.valueOf(e.getKey()).trim();
                String type = String.valueOf(e.getValue()).trim().toUpperCase(Locale.ROOT);
                if (!SAFE_FIELD_PATH.matcher(path).matches() || !VALID_SCHEMA_TYPES.contains(type)) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
            }
        }
    }

    private void validateFieldMappings(Object mappingsObj) {
        if (mappingsObj == null) return;
        if (!(mappingsObj instanceof Map<?, ?> mappings)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
        for (Map.Entry<?, ?> e : mappings.entrySet()) {
            if (!SAFE_FIELD_PATH.matcher(String.valueOf(e.getKey()).trim()).matches()) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            Object v = e.getValue();
            if (v instanceof String s && !SAFE_FIELD_PATH.matcher(s.trim()).matches()) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            } else if (v instanceof Map<?, ?> m) {
                if (m.get("source") != null && !SAFE_FIELD_PATH.matcher(m.get("source").toString().trim()).matches()) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
                Object fb = m.get("fallbackSource");
                if (fb instanceof String s && !SAFE_FIELD_PATH.matcher(s.trim()).matches()) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                } else if (fb instanceof List<?> fbList) {
                    for (Object item : fbList) {
                        if (item == null || !SAFE_FIELD_PATH.matcher(item.toString().trim()).matches()) {
                            throw new Appexception(ErrorCode.VALIDATION_ERROR);
                        }
                    }
                }
            }
        }
    }

    private void validateFormattingConfig(Object fmtObj) {
        if (fmtObj == null) return;
        if (!(fmtObj instanceof Map<?, ?> fmt)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
        for (Map.Entry<?, ?> e : fmt.entrySet()) {
            if (!SAFE_FIELD_PATH.matcher(String.valueOf(e.getKey()).trim()).matches()) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            if (!(e.getValue() instanceof Map<?, ?> spec)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
            String type = spec.get("type") != null ? spec.get("type").toString().trim().toUpperCase(Locale.ROOT) : "";
            if (!VALID_FORMAT_TYPES.contains(type)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
    }

    private Map<String, String> extractDeclaredClauses(Object raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) return out;
        if (!(raw instanceof Map<?, ?> map)) throw new Appexception(ErrorCode.VALIDATION_ERROR);
        map.forEach((k, v) -> {
            if (k == null || v == null) throw new Appexception(ErrorCode.VALIDATION_ERROR);
            out.put(k.toString().trim(), v.toString());
        });
        return out;
    }

    private void validateConditionNode(Object nodeObj, int depth) {
        if (depth > MAX_NESTING_DEPTH || !(nodeObj instanceof Map<?, ?> node)) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        String op = node.get("op") != null ? node.get("op").toString().trim().toUpperCase(Locale.ROOT) : "";
        if (LOGICAL_OPS.contains(op)) {
            if ("NOT".equals(op)) {
                Object child = node.get("child");
                if (child == null) throw new Appexception(ErrorCode.VALIDATION_ERROR);
                validateConditionNode(child, depth + 1);
            } else {
                Object childrenObj = node.get("children");
                if (!(childrenObj instanceof List<?> children) || children.isEmpty()) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
                for (Object child : children) {
                    validateConditionNode(child, depth + 1);
                }
            }
            return;
        }
        if (!COMPARE_OPS.contains(op)) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        String field = node.get("field") != null ? node.get("field").toString().trim() : "";
        if (!SAFE_FIELD_PATH.matcher(field).matches()) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        if (("IN".equals(op) || "NOT_IN".equals(op)) && !(node.get("value") instanceof Collection<?>)) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        if (("GT".equals(op) || "GTE".equals(op) || "LT".equals(op) || "LTE".equals(op)) && node.get("value") == null) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
    }

    @SuppressWarnings("unchecked")
    private boolean evaluateCondition(Object nodeObj, Map<String, Object> context) {
        Map<String, Object> node = (Map<String, Object>) nodeObj;
        String op = node.get("op").toString().trim().toUpperCase(Locale.ROOT);
        if ("AND".equals(op)) {
            for (Object child : (List<?>) node.get("children")) {
                if (!evaluateCondition(child, context)) return false;
            }
            return true;
        }
        if ("OR".equals(op)) {
            for (Object child : (List<?>) node.get("children")) {
                if (evaluateCondition(child, context)) return true;
            }
            return false;
        }
        if ("NOT".equals(op)) {
            return !evaluateCondition(node.get("child"), context);
        }

        String fieldPath = node.get("field").toString().trim();
        boolean exists = pathExists(context, fieldPath);
        Object actual = GenericDocumentDataResolver.resolvePath(context, fieldPath);
        Object expected = node.get("value");

        return switch (op) {
            case "EXISTS" -> exists && actual != null;
            case "NOT_EXISTS" -> !exists || actual == null;
            case "EMPTY" -> isEmptyValue(actual);
            case "NOT_EMPTY" -> !isEmptyValue(actual);
            case "IS_NULL" -> actual == null || (actual instanceof String s && s.isBlank());
            case "IS_NOT_NULL" -> actual != null && !(actual instanceof String s && s.isBlank());
            case "EQ" -> equalsNormalized(actual, expected);
            case "NE", "NEQ" -> !equalsNormalized(actual, expected);
            case "GT" -> compareValues(actual, expected) > 0;
            case "GTE" -> compareValues(actual, expected) >= 0;
            case "LT" -> compareValues(actual, expected) < 0;
            case "LTE" -> compareValues(actual, expected) <= 0;
            case "IN" -> evaluateIn(actual, expected);
            case "NOT_IN" -> !evaluateIn(actual, expected);
            case "CONTAINS" -> evaluateContains(actual, expected);
            default -> false;
        };
    }

    private boolean pathExists(Map<String, Object> context, String path) {
        if (context == null) return false;
        if (context.containsKey(path)) return true;
        String[] parts = path.split("\\.");
        Object current = context;
        for (int i = 0; i < parts.length; i++) {
            if (current instanceof Map<?, ?> map) {
                if (!map.containsKey(parts[i])) return false;
                current = map.get(parts[i]);
            } else {
                return false;
            }
        }
        return true;
    }

    private boolean isEmptyValue(Object val) {
        if (val == null) return true;
        if (val instanceof String s) return s.isBlank();
        if (val instanceof Collection<?> c) return c.isEmpty();
        if (val instanceof Map<?, ?> m) return m.isEmpty();
        return false;
    }

    private boolean equalsNormalized(Object actual, Object expected) {
        if (actual == null || expected == null) return actual == expected;
        BigDecimal aNum = toBigDecimal(actual);
        BigDecimal eNum = toBigDecimal(expected);
        if (aNum != null && eNum != null) return aNum.compareTo(eNum) == 0;
        LocalDate aDate = toLocalDate(actual);
        LocalDate eDate = toLocalDate(expected);
        if (aDate != null && eDate != null) return aDate.isEqual(eDate);
        return actual.toString().trim().equalsIgnoreCase(expected.toString().trim());
    }

    private int compareValues(Object actual, Object expected) {
        if (actual == null || expected == null) return -1;
        BigDecimal aNum = toBigDecimal(actual);
        BigDecimal eNum = toBigDecimal(expected);
        if (aNum != null && eNum != null) return aNum.compareTo(eNum);
        LocalDate aDate = toLocalDate(actual);
        LocalDate eDate = toLocalDate(expected);
        if (aDate != null && eDate != null) return aDate.compareTo(eDate);
        return actual.toString().compareToIgnoreCase(expected.toString());
    }

    private boolean evaluateIn(Object actual, Object expected) {
        if (actual == null || !(expected instanceof Collection<?> col)) return false;
        for (Object item : col) {
            if (equalsNormalized(actual, item)) return true;
        }
        return false;
    }

    private boolean evaluateContains(Object actual, Object expected) {
        if (actual == null || expected == null) return false;
        if (actual instanceof Collection<?> col) {
            for (Object item : col) {
                if (equalsNormalized(item, expected)) return true;
            }
            return false;
        }
        return actual.toString().toLowerCase(Locale.ROOT)
                .contains(expected.toString().toLowerCase(Locale.ROOT));
    }

    private boolean isEffectiveOn(Map<String, Object> rule, LocalDate evalDate) {
        LocalDate from = parseDateStrict(rule.get("effectiveFrom"));
        LocalDate to = parseDateStrict(rule.get("effectiveTo"));
        if (from != null && evalDate.isBefore(from)) return false;
        return to == null || !evalDate.isAfter(to);
    }

    private LocalDate parseDateStrict(Object raw) {
        if (raw == null || raw.toString().isBlank()) return null;
        if (raw instanceof LocalDate ld) return ld;
        try {
            return LocalDate.parse(raw.toString().trim());
        } catch (DateTimeParseException ex) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
    }

    private LocalDate toLocalDate(Object val) {
        if (val instanceof LocalDate ld) return ld;
        if (val instanceof String s && s.length() == 10) {
            try {
                return LocalDate.parse(s.trim());
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private BigDecimal toBigDecimal(Object val) {
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (val instanceof String s) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private int parseInt(Object val, int fallback) {
        if (val instanceof Number n) return n.intValue();
        if (val != null) {
            try {
                return Integer.parseInt(val.toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }
}
