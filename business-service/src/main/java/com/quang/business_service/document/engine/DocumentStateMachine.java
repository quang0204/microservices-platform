package com.quang.business_service.document.engine;

import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ErrorCategory;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.quang.business_service.document.enums.DocumentBusinessStatus.*;
import static com.quang.business_service.document.enums.ProcessingStatus.*;

// Kiểm soát riêng 2 vòng đời: trạng thái nghiệp vụ (DocumentBusinessStatus) và trạng thái xử lý kỹ thuật (ProcessingStatus)
@Component
public class DocumentStateMachine {

    private static final Map<DocumentBusinessStatus, Set<DocumentBusinessStatus>> ALLOWED_BUSINESS =
            new EnumMap<>(DocumentBusinessStatus.class);
    private static final Map<ProcessingStatus, Set<ProcessingStatus>> ALLOWED_PROCESSING =
            new EnumMap<>(ProcessingStatus.class);

    static {
        ALLOWED_BUSINESS.put(PENDING_PROCESSING, EnumSet.of(READY_FOR_APPROVAL, APPROVED, CANCELLED));
        ALLOWED_BUSINESS.put(READY_FOR_APPROVAL, EnumSet.of(APPROVED, REJECTED));
        ALLOWED_BUSINESS.put(APPROVED, EnumSet.of(RELEASED));
        ALLOWED_BUSINESS.put(RELEASED, EnumSet.noneOf(DocumentBusinessStatus.class));
        ALLOWED_BUSINESS.put(REJECTED, EnumSet.noneOf(DocumentBusinessStatus.class));
        ALLOWED_BUSINESS.put(CANCELLED, EnumSet.noneOf(DocumentBusinessStatus.class));

        ALLOWED_PROCESSING.put(QUEUED, EnumSet.of(DATA_RESOLVING));
        ALLOWED_PROCESSING.put(DATA_RESOLVING, EnumSet.of(RULE_EVALUATING, FAILED_DATA));
        ALLOWED_PROCESSING.put(RULE_EVALUATING, EnumSet.of(DOCX_GENERATING, FAILED_RULE));
        ALLOWED_PROCESSING.put(DOCX_GENERATING, EnumSet.of(DOCX_STORED, FAILED_DOCX));
        ALLOWED_PROCESSING.put(DOCX_STORED, EnumSet.of(PDF_CONVERTING));
        ALLOWED_PROCESSING.put(PDF_CONVERTING, EnumSet.of(PDF_VALIDATING, FAILED_CONVERSION));
        ALLOWED_PROCESSING.put(PDF_VALIDATING, EnumSet.of(COMPLETED, FAILED_VALIDATION));
        ALLOWED_PROCESSING.put(COMPLETED, EnumSet.noneOf(ProcessingStatus.class));
        ALLOWED_PROCESSING.put(FAILED_DATA, EnumSet.of(QUEUED, DATA_RESOLVING));
        ALLOWED_PROCESSING.put(FAILED_RULE, EnumSet.of(QUEUED, DATA_RESOLVING, RULE_EVALUATING));
        ALLOWED_PROCESSING.put(FAILED_DOCX, EnumSet.of(QUEUED, DATA_RESOLVING, DOCX_GENERATING));
        ALLOWED_PROCESSING.put(FAILED_CONVERSION, EnumSet.of(PDF_CONVERTING));
        ALLOWED_PROCESSING.put(FAILED_VALIDATION, EnumSet.of(PDF_CONVERTING));
    }

    public boolean canTransitionBusiness(DocumentBusinessStatus from, DocumentBusinessStatus to) {
        return from != null && to != null && ALLOWED_BUSINESS.getOrDefault(from, Set.of()).contains(to);
    }

    public void assertBusinessTransition(DocumentBusinessStatus from, DocumentBusinessStatus to) {
        if (!canTransitionBusiness(from, to)) {
            throw new Appexception(ErrorCode.DOC_INVALID_TRANSITION);
        }
    }

    public boolean canTransitionProcessing(ProcessingStatus from, ProcessingStatus to) {
        return from != null && to != null && ALLOWED_PROCESSING.getOrDefault(from, Set.of()).contains(to);
    }

    public void assertProcessingTransition(ProcessingStatus from, ProcessingStatus to) {
        if (!canTransitionProcessing(from, to)) {
            throw new Appexception(ErrorCode.DOC_INVALID_TRANSITION);
        }
    }

    // Phân loại 4 nhóm lỗi: TRANSIENT (retry backoff), BUSINESS_ERROR, CONFIGURATION_ERROR, TECHNICAL_PERMANENT_ERROR
    public ErrorCategory classifyError(Exception ex) {
        if (ex instanceof Appexception ae) {
            return switch (ae.getErrorCode()) {
                case DOC_STORAGE_ERROR, DOC_PDF_CONVERSION_FAILED -> ErrorCategory.TRANSIENT;
                case VALIDATION_ERROR, DOC_NOT_FOUND, DOC_INVALID_TRANSITION,
                     DOC_IDEMPOTENCY_CONFLICT, DOC_APPROVAL_SELF_FORBIDDEN, DOC_NOT_RELEASED -> ErrorCategory.BUSINESS_ERROR;
                case DOC_TYPE_NOT_FOUND, DOC_TEMPLATE_NOT_FOUND, DOC_RULE_NOT_FOUND,
                     DOC_FRAGMENT_NOT_FOUND, DOC_LAYOUT_NOT_FOUND, DOC_ARTIFACT_NOT_FOUND -> ErrorCategory.CONFIGURATION_ERROR;
                default -> ErrorCategory.TECHNICAL_PERMANENT_ERROR;
            };
        }
        if (ex instanceof IllegalArgumentException) {
            return ErrorCategory.BUSINESS_ERROR;
        }
        return ErrorCategory.TRANSIENT;
    }

    public boolean isTransientFailure(Exception ex) {
        return classifyError(ex) == ErrorCategory.TRANSIENT;
    }
}
