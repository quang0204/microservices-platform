package com.quang.business_service.document.engine;

import java.util.Map;

public interface DataResolver {
    boolean supports(String documentTypeCode);

    ResolvedBusinessData resolve(String documentTypeCode, String businessRefId, String ownerUserId, Map<String, Object> rawInput);

    default ResolvedBusinessData resolve(
            String documentTypeCode,
            String businessRefId,
            String ownerUserId,
            Map<String, Object> rawInput,
            Map<String, Object> templateConfig) {
        return resolve(documentTypeCode, businessRefId, ownerUserId, rawInput);
    }
}
