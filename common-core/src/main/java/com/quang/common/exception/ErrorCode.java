package com.quang.common.exception;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.FieldDefaults;
import org.springframework.http.HttpStatus;

@Getter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
public enum ErrorCode {
    USER_EXIT(1001, "User exit", HttpStatus.NOT_FOUND),
    UNCATEGORIZE_EXCEPTION(9999, "Uncategorize_Exception", HttpStatus.INTERNAL_SERVER_ERROR),
    USENAME_IVALID(1002, "Name must be at least 3 character long", HttpStatus.BAD_REQUEST),
    INVALID_PASSWORD(1003, "Invalid Password", HttpStatus.BAD_REQUEST),
    USER_NOT_EXIT(1004, "User Not Exit", HttpStatus.BAD_REQUEST),
    UNAUTHENTICATED(1005, "Unauthenticated", HttpStatus.UNAUTHORIZED),
    UNAUTHORIZED(1007, "Unauthorized", HttpStatus.FORBIDDEN),
    DOB_IS_VALID(1008, "Dob is valid {min}", HttpStatus.BAD_REQUEST),
    INVALID_DATE_RANGE(1009, "End date must be after start date", HttpStatus.BAD_REQUEST),
    INVALID_START_DATE(1010, "Start date must be at least tomorrow (T+1)", HttpStatus.BAD_REQUEST),
    LEAVE_REQUEST_NOT_EXISTED(1011, "Leave request not existed", HttpStatus.NOT_FOUND),
    LEAVE_REQUEST_ALREADY_PROCESSED(1012, "Leave request already processed", HttpStatus.BAD_REQUEST),
    CANNOT_APPROVE_OWN_REQUEST(1013, "You cannot approve your own leave request", HttpStatus.FORBIDDEN),
    INVALID_PAGE_SIZE(1106, "Page size must be one of: 25, 50, 100", HttpStatus.BAD_REQUEST),
    INVALID_PAGE_NUMBER(1107, "Page number must be greater than 0", HttpStatus.BAD_REQUEST),
    YEAR_ALREADY_GENERATED(1201, "Weekend calendar for this year already exists", HttpStatus.CONFLICT),
    INVALID_YEAR(1205, "Invalid year", HttpStatus.BAD_REQUEST),
    INVALID_REQUEST_IDS(1206, "Invalid request IDs", HttpStatus.BAD_REQUEST),
    DUPLICATE_ACTION(1207, "Duplicate action", HttpStatus.BAD_REQUEST),
    INVALID_SCHEDULE_CONFIG(1208, "Invalid schedule configuration", HttpStatus.BAD_REQUEST),
    JOB_SCHEDULE_NOT_EXISTED(1209, "Job schedule not existed", HttpStatus.NOT_FOUND),
    CONTRACT_EXISTED(1010, "Contract already exists", HttpStatus.CONFLICT),
    TEMPLATE_FILE_EXITED(1020, "Template file exited", HttpStatus.CONFLICT),
    FILE_EMPTY(1021, "File empty", HttpStatus.BAD_REQUEST),
    FILE_TOO_LARGE(1022, "File too large", HttpStatus.BAD_REQUEST),
    FILE_READ_FAILED(1023, "File read failed", HttpStatus.BAD_REQUEST),
    ACCESS_DENIED(1024, "Access Denied: Direct access is forbidden. Requests must originate from trusted API Gateway.", HttpStatus.FORBIDDEN),
    EMAIL_EXISTED(1301, "Email already registered", HttpStatus.CONFLICT),
    INVALID_EMAIL(1302, "Invalid email address", HttpStatus.BAD_REQUEST),
    OTP_COOLDOWN(1303, "Please wait before requesting another OTP", HttpStatus.TOO_MANY_REQUESTS),
    OTP_INVALID_OR_EXPIRED(1304, "Invalid or expired OTP", HttpStatus.BAD_REQUEST),
    OTP_TOO_MANY_ATTEMPTS(1305, "Too many invalid OTP attempts, please request a new OTP", HttpStatus.TOO_MANY_REQUESTS),
    INVALID_OTP(1306, "OTP must be 6 digits", HttpStatus.BAD_REQUEST),
    EMAIL_SEND_FAILED(1307, "Failed to send verification email", HttpStatus.SERVICE_UNAVAILABLE),
    KEYCLOAK_PROVISION_FAILED(1308, "Failed to create user in identity provider", HttpStatus.BAD_GATEWAY),
    IDENTITY_PROVIDER_CONFIG_ERROR(1309, "Identity provider client configuration error", HttpStatus.INTERNAL_SERVER_ERROR),
    IDENTITY_PROVIDER_UNAVAILABLE(1310, "Identity provider is temporarily unavailable", HttpStatus.SERVICE_UNAVAILABLE),
    FULL_NAME_REQUIRED(1401, "Full name is required", HttpStatus.BAD_REQUEST),
    CONFIRM_PASSWORD_MISMATCH(1402, "Confirm password does not match", HttpStatus.BAD_REQUEST),
    TERMS_NOT_ACCEPTED(1403, "You must accept the terms of service", HttpStatus.BAD_REQUEST),
    EMAIL_NOT_VERIFIED(1404, "Please verify your email address before continuing", HttpStatus.FORBIDDEN),
    CUSTOMER_NOT_FOUND(1405, "Customer profile not found", HttpStatus.NOT_FOUND),
    REGISTRATION_IN_PROGRESS(1406, "Registration is already in progress for this email", HttpStatus.CONFLICT),
    IDEMPOTENCY_KEY_CONFLICT(1407, "Idempotency-Key was already used for a different email", HttpStatus.CONFLICT),
    ACCOUNT_DISABLED(1408, "Your account has been suspended or banned", HttpStatus.FORBIDDEN),
    INVALID_CURRENT_PASSWORD(1409, "Current password is incorrect", HttpStatus.BAD_REQUEST),
    NEW_PASSWORD_SAME_AS_CURRENT(1410, "New password must be different from current password", HttpStatus.BAD_REQUEST),
    PASSWORD_POLICY_VIOLATION(1411, "Password does not meet security policy requirements", HttpStatus.BAD_REQUEST),
    CANNOT_BAN_ADMIN(1412, "Cannot ban an ADMIN account", HttpStatus.FORBIDDEN),
    CANNOT_BAN_SELF(1413, "Cannot ban your own account", HttpStatus.BAD_REQUEST),
    ACCOUNT_NOT_BANNED(1414, "Account is not currently banned or suspended", HttpStatus.BAD_REQUEST),
    TOO_MANY_RESET_REQUESTS(1415, "Please wait before requesting another password reset email", HttpStatus.TOO_MANY_REQUESTS),
    BAN_REASON_REQUIRED(1416, "Ban reason is required", HttpStatus.BAD_REQUEST),
    VALIDATION_ERROR(1417, "Invalid request data", HttpStatus.BAD_REQUEST),
    KEYCLOAK_MANAGED_PASSWORD(1418, "Password for Keycloak-managed accounts must be changed via /api/v1/auth/change-password", HttpStatus.BAD_REQUEST),
    // Document Generation Platform error codes (1500 - 1599)
    DOC_TYPE_NOT_FOUND(1501, "Không tìm thấy loại tài liệu", HttpStatus.NOT_FOUND),
    DOC_TYPE_EXISTED(1502, "Loại tài liệu đã tồn tại", HttpStatus.CONFLICT),
    DOC_TEMPLATE_NOT_FOUND(1503, "Không tìm thấy mẫu hoặc phiên bản mẫu tài liệu", HttpStatus.NOT_FOUND),
    DOC_TEMPLATE_IMMUTABLE(1504, "Phiên bản mẫu, fragment, layout hoặc rule đã phát hành không được phép sửa", HttpStatus.CONFLICT),
    DOC_FRAGMENT_NOT_FOUND(1505, "Không tìm thấy mảnh nội dung (fragment) của tài liệu", HttpStatus.NOT_FOUND),
    DOC_LAYOUT_NOT_FOUND(1506, "Không tìm thấy bố cục (layout) tài liệu", HttpStatus.NOT_FOUND),
    DOC_RULE_NOT_FOUND(1507, "Không tìm thấy phiên bản rule nghiệp vụ", HttpStatus.NOT_FOUND),
    DOC_SECURITY_VIOLATION(1508, "File tải lên vi phạm kiểm tra bảo mật (sai định dạng, chứa macro hoặc ZIP bomb)", HttpStatus.BAD_REQUEST),
    DOC_NOT_FOUND(1509, "Không tìm thấy tài liệu được sinh", HttpStatus.NOT_FOUND),
    DOC_INVALID_TRANSITION(1510, "Chuyển trạng thái vòng đời tài liệu không hợp lệ", HttpStatus.CONFLICT),
    DOC_IDEMPOTENCY_CONFLICT(1511, "Idempotency-Key đã được dùng cho yêu cầu có dữ liệu khác", HttpStatus.CONFLICT),
    DOC_APPROVAL_SELF_FORBIDDEN(1512, "Người tạo (Maker) không được tự phê duyệt hoặc từ chối tài liệu của mình", HttpStatus.FORBIDDEN),
    DOC_NOT_RELEASED(1513, "Tài liệu chưa được phát hành nên khách hàng chưa thể tải xuống", HttpStatus.FORBIDDEN),
    DOC_ARTIFACT_NOT_FOUND(1514, "Không tìm thấy file kết quả (artifact) của tài liệu", HttpStatus.NOT_FOUND),
    DOC_CHECKSUM_MISMATCH(1515, "Kiểm tra toàn vẹn checksum SHA-256 của file thất bại", HttpStatus.INTERNAL_SERVER_ERROR),
    DOC_STORAGE_ERROR(1516, "Thao tác lưu trữ Object Storage (S3) thất bại", HttpStatus.BAD_GATEWAY),
    DOC_RENDER_FAILED(1517, "Sinh file DOCX từ mẫu thất bại", HttpStatus.INTERNAL_SERVER_ERROR),
    DOC_PDF_CONVERSION_FAILED(1518, "Chuyển đổi DOCX sang PDF thất bại", HttpStatus.BAD_GATEWAY),
    DOC_PDF_VALIDATION_FAILED(1519, "File PDF sau khi chuyển đổi không hợp lệ hoặc bị hỏng cấu trúc", HttpStatus.INTERNAL_SERVER_ERROR),
    ;
    int code;
    String message;
    HttpStatus httpStatus;
}
