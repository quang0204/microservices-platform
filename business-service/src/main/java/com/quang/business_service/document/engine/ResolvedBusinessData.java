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
public class ResolvedBusinessData {
    String documentTypeCode;
    String businessRefId;
    String ownerUserId;
    Map<String, Object> normalizedFields;
    Map<String, List<Map<String, Object>>> tables;
}
