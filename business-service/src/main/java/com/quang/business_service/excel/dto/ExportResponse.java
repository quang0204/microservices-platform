package com.quang.business_service.excel.dto;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Data;
import lombok.experimental.FieldDefaults;

@Data
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ExportResponse {
    String Id;
    long expiresInSeconds;
}
