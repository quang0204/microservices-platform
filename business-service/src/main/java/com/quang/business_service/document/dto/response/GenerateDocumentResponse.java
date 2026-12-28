package com.quang.business_service.document.dto.response;

import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class GenerateDocumentResponse {
    String documentId;
    String documentNo;
    DocumentBusinessStatus businessStatus;
    ProcessingStatus processingStatus;
    String errorCode;
    String errorMessage;
    LocalDateTime createdAt;
    LocalDateTime updatedAt;
}
