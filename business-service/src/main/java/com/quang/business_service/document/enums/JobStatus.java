package com.quang.business_service.document.enums;

public enum JobStatus {
    QUEUED,
    LEASED,
    RUNNING,
    SUCCEEDED,
    RETRY_WAIT,
    DEAD_LETTER
}
