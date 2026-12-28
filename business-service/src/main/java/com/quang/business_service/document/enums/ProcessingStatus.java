package com.quang.business_service.document.enums;

public enum ProcessingStatus {
    QUEUED,
    DATA_RESOLVING,
    RULE_EVALUATING,
    DOCX_GENERATING,
    DOCX_STORED,
    PDF_CONVERTING,
    PDF_VALIDATING,
    COMPLETED,
    FAILED_DATA,
    FAILED_RULE,
    FAILED_DOCX,
    FAILED_CONVERSION,
    FAILED_VALIDATION
}
