package com.quang.business_service.document.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class GenerateDocumentRequest {
    @NotBlank
    String documentTypeCode;

    @NotBlank
    String businessRefId;

    @NotBlank
    String ownerUserId;

    @NotEmpty
    Map<String, Object> payload;
}
