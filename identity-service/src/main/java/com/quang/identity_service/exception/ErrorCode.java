package com.quang.identity_service.exception;

import org.springframework.http.HttpStatus;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Getter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
public enum ErrorCode {
    USER_EXIT(1001, "User exit", HttpStatus.NOT_FOUND),
    UNCATEGORIZE_EXCEPTION(9999, "Uncategorize_Exception", HttpStatus.INTERNAL_SERVER_ERROR),
    USENAME_IVALID(1002, "Name must be at least 3 character long", HttpStatus.BAD_REQUEST),
    INVALID_PASSWORD(1003, "Invalid Password", HttpStatus.BAD_REQUEST),
    USER_NOT_EXIT(1004, "User Not Exit", HttpStatus.BAD_REQUEST),
    UNAUTHENTICATED(1005, "Unauthenticated", HttpStatus.UNAUTHORIZED), // 401
    UNAUTHORIZED(1007, "Unauthorized", HttpStatus.FORBIDDEN), // 403
    DOB_IS_VALID(1008, "Dob is valid {min}", HttpStatus.BAD_REQUEST),
    INVALID_DATE_RANGE(1009,"End date must be after start date", HttpStatus.BAD_REQUEST),
    INVALID_START_DATE(1010,"Start date must be at least tomorrow (T+1)", HttpStatus.BAD_REQUEST),
    LEAVE_REQUEST_NOT_EXISTED(1011,"Leave request not existed", HttpStatus.NOT_FOUND),
    LEAVE_REQUEST_ALREADY_PROCESSED(1012,"Leave request already processed", HttpStatus.BAD_REQUEST),
    CANNOT_APPROVE_OWN_REQUEST(1013,"You cannot approve your own leave request", HttpStatus.FORBIDDEN),
    INVALID_PAGE_SIZE(1106, "Page size must be one of: 25, 50, 100", HttpStatus.BAD_REQUEST),
    INVALID_PAGE_NUMBER(1107, "Page number must be greater than 0", HttpStatus.BAD_REQUEST),
    YEAR_ALREADY_GENERATED(1201, "Weekend calendar for this year already exists", HttpStatus.CONFLICT),
    INVALID_YEAR(1205, "Invalid year", HttpStatus.BAD_REQUEST),
    INVALID_REQUEST_IDS(1206,"Invalid request IDs", HttpStatus.BAD_REQUEST),
    DUPLICATE_ACTION(1207, "Duplicate action", HttpStatus.BAD_REQUEST),
    INVALID_SCHEDULE_CONFIG(1208, "Invalid schedule configuration", HttpStatus.BAD_REQUEST),
    JOB_SCHEDULE_NOT_EXISTED(1209, "Job schedule not existed", HttpStatus.NOT_FOUND),
    CONTRACT_EXISTED(1010, "Contract already exists", HttpStatus.CONFLICT),
    TEMPLATE_FILE_EXITED(1020,"Template file exited", HttpStatus.CONFLICT),
    FILE_EMPTY(1021,"File empty",HttpStatus.BAD_REQUEST),
    FILE_TOO_LARGE(1022,"File too large",HttpStatus.BAD_REQUEST),
    FILE_READ_FAILED(1023,"File read failed",HttpStatus.BAD_REQUEST),
    ACCESS_DENIED(1024,"Access Denied: Direct access is forbidden. Requests must" +
            " originate from trusted API Gateway.",HttpStatus.FORBIDDEN),
    ;
    int code;
    String message;
    HttpStatus httpStatus;
}
