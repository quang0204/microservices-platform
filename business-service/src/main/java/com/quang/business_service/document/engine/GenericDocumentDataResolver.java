package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

// Generic DataResolver thuần cấu hình: validate schema, mapping, formatting, collections mà không hardcode loại hợp đồng.
// Không tự đăng ký supports(docTypeCode) để tránh silently fallback cho template chưa cấu hình.
@Component
public class GenericDocumentDataResolver implements DataResolver {

    @Override
    public boolean supports(String documentTypeCode) {
        return false;
    }

    @Override
    public ResolvedBusinessData resolve(
            String documentTypeCode, String businessRefId, String ownerUserId, Map<String, Object> rawInput) {
        return resolve(documentTypeCode, businessRefId, ownerUserId, rawInput, Map.of());
    }

    @Override
    @SuppressWarnings("unchecked")
    public ResolvedBusinessData resolve(
            String documentTypeCode,
            String businessRefId,
            String ownerUserId,
            Map<String, Object> rawInput,
            Map<String, Object> templateConfig) {
        if (rawInput == null) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }

        // 1. Validate raw business data theo dataSchema (không làm thay đổi rawInput gốc)
        Map<String, Object> config = templateConfig != null ? templateConfig : Map.of();
        validateAgainstSchema(rawInput, config.get("dataSchema"));

        // 2. Deep-copy nested Map/List sang resolved document data để đảm bảo rawInput bất biến
        Map<String, Object> normalized = deepCopyMap(rawInput);
        normalized.putIfAbsent("business_ref_id", businessRefId);
        normalized.putIfAbsent("owner_user_id", ownerUserId);
        normalized.putIfAbsent("signed_date", DocumentFormatter.formatDate(LocalDate.now()));

        // 3. Áp dụng fieldMappings (targetField -> sourceDotPath hoặc {source, defaultValue})
        applyFieldMappings(rawInput, normalized, config.get("fieldMappings"));

        // 4. Áp dụng formattingConfig (VND, wordsField, DATE, PERCENT, NUMBER)
        applyFormatting(rawInput, normalized, config.get("formattingConfig"));

        // 5. Chuẩn hóa collections / repeating tables (giữ danh sách rỗng là List.of(), đánh indexField)
        Map<String, List<Map<String, Object>>> tables = extractConfiguredTables(rawInput, normalized, config);

        return ResolvedBusinessData.builder()
                .documentTypeCode(documentTypeCode.toUpperCase(Locale.ROOT))
                .businessRefId(businessRefId)
                .ownerUserId(ownerUserId)
                .normalizedFields(Collections.unmodifiableMap(normalized))
                .tables(Collections.unmodifiableMap(tables))
                .build();
    }

    @SuppressWarnings("unchecked")
    private void validateAgainstSchema(Map<String, Object> rawInput, Object dataSchemaObj) {
        if (!(dataSchemaObj instanceof Map<?, ?> schema)) return;

        if (schema.get("requiredFields") instanceof List<?> requiredFields) {
            for (Object f : requiredFields) {
                if (f == null) continue;
                String path = f.toString().trim();
                Object val = resolvePath(rawInput, path);
                if (val == null || (val instanceof String s && s.isBlank())) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
            }
        }

        if (schema.get("fieldTypes") instanceof Map<?, ?> fieldTypes) {
            for (Map.Entry<?, ?> entry : fieldTypes.entrySet()) {
                String path = String.valueOf(entry.getKey()).trim();
                String expectedType = String.valueOf(entry.getValue()).trim().toUpperCase(Locale.ROOT);
                Object val = resolvePath(rawInput, path);
                if (val == null) continue; // Null của field không bắt buộc được cho phép
                if (!matchesType(val, expectedType)) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
            }
        }
    }

    private boolean matchesType(Object val, String expectedType) {
        return switch (expectedType) {
            case "STRING" -> val instanceof String;
            case "NUMBER" -> toBigDecimal(val) != null && !(val instanceof Boolean);
            case "BOOLEAN" -> val instanceof Boolean
                    || (val instanceof String s && ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s)));
            case "DATE" -> toLocalDate(val) != null;
            case "ARRAY" -> val instanceof List<?>;
            case "OBJECT" -> val instanceof Map<?, ?>;
            default -> false;
        };
    }

    private void applyFieldMappings(Map<String, Object> rawInput, Map<String, Object> normalized, Object mappingsObj) {
        if (!(mappingsObj instanceof Map<?, ?> mappings)) return;
        for (Map.Entry<?, ?> entry : mappings.entrySet()) {
            String targetKey = String.valueOf(entry.getKey()).trim();
            Object spec = entry.getValue();
            if (spec instanceof String sourcePath) {
                Object val = resolvePath(rawInput, sourcePath.trim());
                if (val != null) {
                    putPath(normalized, targetKey, deepCopyValue(val));
                }
            } else if (spec instanceof Map<?, ?> specMap) {
                Object val = resolveFirstPresent(rawInput, specMap.get("source"), specMap.get("fallbackSource"));
                if (val != null) {
                    putPath(normalized, targetKey, deepCopyValue(val));
                } else if (specMap.containsKey("defaultValue")) {
                    putPath(normalized, targetKey, deepCopyValue(specMap.get("defaultValue")));
                }
            }
        }
    }

    private Object resolveFirstPresent(Map<String, Object> rawInput, Object primarySource, Object fallbackSource) {
        if (primarySource != null) {
            Object val = resolvePath(rawInput, primarySource.toString().trim());
            if (!isMissingOrBlank(val)) return val;
        }
        if (fallbackSource instanceof String singleFallback) {
            Object val = resolvePath(rawInput, singleFallback.trim());
            if (!isMissingOrBlank(val)) return val;
        } else if (fallbackSource instanceof List<?> fallbackList) {
            for (Object fb : fallbackList) {
                if (fb == null) continue;
                Object val = resolvePath(rawInput, fb.toString().trim());
                if (!isMissingOrBlank(val)) return val;
            }
        }
        return null;
    }

    private boolean isMissingOrBlank(Object val) {
        return val == null || (val instanceof String s && s.isBlank());
    }

    @SuppressWarnings("unchecked")
    private void putPath(Map<String, Object> target, String dotPath, Object value) {
        if (!dotPath.contains(".")) {
            target.put(dotPath, value);
            return;
        }
        String[] parts = dotPath.split("\\.");
        Map<String, Object> current = target;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = current.get(parts[i]);
            if (next instanceof Map<?, ?> existingMap) {
                current = (Map<String, Object>) existingMap;
            } else {
                Map<String, Object> child = new LinkedHashMap<>();
                current.put(parts[i], child);
                current = child;
            }
        }
        current.put(parts[parts.length - 1], value);
    }

    private void applyFormatting(Map<String, Object> rawInput, Map<String, Object> normalized, Object fmtObj) {
        if (!(fmtObj instanceof Map<?, ?> fmtConfig)) return;
        for (Map.Entry<?, ?> entry : fmtConfig.entrySet()) {
            String sourcePath = String.valueOf(entry.getKey()).trim();
            if (!(entry.getValue() instanceof Map<?, ?> spec)) continue;

            String type = spec.get("type") != null ? spec.get("type").toString().trim().toUpperCase(Locale.ROOT) : "";
            String targetField = spec.get("targetField") != null
                    ? spec.get("targetField").toString().trim()
                    : sourcePath.replace('.', '_') + "_formatted";

            Object rawVal = resolvePath(rawInput, sourcePath);
            if (isMissingOrBlank(rawVal) && spec.containsKey("defaultValue")) {
                rawVal = spec.get("defaultValue");
            }
            if (isMissingOrBlank(rawVal)) {
                normalized.put(targetField, "");
                if (spec.get("wordsField") != null) {
                    normalized.put(spec.get("wordsField").toString().trim(), "");
                }
                continue;
            }

            switch (type) {
                case "VND" -> {
                    BigDecimal bd = toBigDecimal(rawVal);
                    if (bd != null) {
                        normalized.put(targetField, DocumentFormatter.formatVnd(bd));
                        if (spec.get("wordsField") != null) {
                            normalized.put(spec.get("wordsField").toString().trim(), DocumentFormatter.amountToVietnameseWords(bd));
                        }
                    }
                }
                case "DATE" -> {
                    LocalDate ld = toLocalDate(rawVal);
                    String pattern = spec.get("format") != null ? spec.get("format").toString().trim() : null;
                    if (ld != null) {
                        normalized.put(targetField, DocumentFormatter.formatDate(ld, pattern));
                    }
                }
                case "PERCENT" -> {
                    BigDecimal bd = toBigDecimal(rawVal);
                    if (bd != null) {
                        normalized.put(targetField, DocumentFormatter.formatPercent(bd));
                    }
                }
                case "NUMBER" -> {
                    BigDecimal bd = toBigDecimal(rawVal);
                    if (bd != null) {
                        normalized.put(targetField, DocumentFormatter.formatNumber(bd));
                    }
                }
                default -> throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
        }
    }

    private Map<String, List<Map<String, Object>>> extractConfiguredTables(
            Map<String, Object> rawInput, Map<String, Object> normalized, Map<String, Object> config) {
        Map<String, List<Map<String, Object>>> tables = new LinkedHashMap<>();
        String defaultIndexField = config.get("indexField") != null && !config.get("indexField").toString().isBlank()
                ? config.get("indexField").toString().trim()
                : "stt";

        if (config.get("tableKeys") instanceof List<?> tableKeys) {
            for (Object keyObj : tableKeys) {
                if (keyObj == null) continue;
                String tableKey = keyObj.toString().trim();
                List<Map<String, Object>> rows = normalizeRows(resolvePath(rawInput, tableKey), defaultIndexField);
                tables.put(tableKey, rows);
                normalized.put(tableKey + "_count", rows.size());
            }
        }

        if (config.get("collections") instanceof Map<?, ?> collections) {
            for (Map.Entry<?, ?> entry : collections.entrySet()) {
                String targetKey = String.valueOf(entry.getKey()).trim();
                if (!(entry.getValue() instanceof Map<?, ?> spec)) continue;
                String sourcePath = spec.get("source") != null ? spec.get("source").toString().trim() : targetKey;
                String indexField = spec.get("indexField") != null ? spec.get("indexField").toString().trim() : defaultIndexField;
                String countField = spec.get("countField") != null && !spec.get("countField").toString().isBlank()
                        ? spec.get("countField").toString().trim()
                        : targetKey + "_count";
                boolean asTable = !Boolean.FALSE.equals(spec.get("asTable"));

                List<Map<String, Object>> rows = normalizeRows(resolvePath(rawInput, sourcePath), indexField);
                if (asTable) {
                    tables.put(targetKey, rows);
                } else {
                    normalized.put(targetKey, rows);
                }
                normalized.put(countField, rows.size());
            }
        }
        return tables;
    }

    private List<Map<String, Object>> normalizeRows(Object rawList, String indexField) {
        if (!(rawList instanceof List<?> list) || list.isEmpty()) return List.of();
        List<Map<String, Object>> rows = new ArrayList<>();
        int idx = 1;
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> row = new LinkedHashMap<>();
                if (indexField != null && !indexField.isBlank()) {
                    row.put(indexField, String.valueOf(idx++));
                }
                map.forEach((k, v) -> row.put(String.valueOf(k), deepCopyValue(v)));
                rows.add(row);
            }
        }
        return rows;
    }

    public static Object resolvePath(Map<String, Object> source, String path) {
        if (source == null || path == null || path.isBlank()) return null;
        if (source.containsKey(path)) return source.get(path);
        String[] parts = path.split("\\.");
        Object current = source;
        for (String part : parts) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else {
                return null;
            }
        }
        return current;
    }

    private Map<String, Object> deepCopyMap(Map<?, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> copy.put(String.valueOf(k), deepCopyValue(v)));
        return copy;
    }

    private Object deepCopyValue(Object val) {
        if (val instanceof Map<?, ?> m) return deepCopyMap(m);
        if (val instanceof List<?> l) {
            List<Object> listCopy = new ArrayList<>(l.size());
            for (Object item : l) listCopy.add(deepCopyValue(item));
            return listCopy;
        }
        return val;
    }

    private BigDecimal toBigDecimal(Object val) {
        if (val instanceof BigDecimal bd) return bd;
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (val instanceof String s && !s.isBlank()) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private LocalDate toLocalDate(Object val) {
        if (val instanceof LocalDate ld) return ld;
        if (val instanceof String s && s.trim().length() == 10) {
            try {
                return LocalDate.parse(s.trim());
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }
}
