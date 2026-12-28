package com.quang.common.exception;

import com.quang.common.dto.ApiResponse;
import jakarta.validation.ConstraintViolation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.util.Map;
import java.util.Objects;

@ControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
    private static final String MIN_ATTRIBUTES = "min";

    @ExceptionHandler(value = Exception.class)
    ResponseEntity<ApiResponse<?>> handlerRuntimeException(Exception exception) {
        log.error("Loi: ", exception);
        ErrorCode errorCode = ErrorCode.UNCATEGORIZE_EXCEPTION;
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.builder()
                        .code(errorCode.getCode())
                        .message(errorCode.getMessage())
                        .build());
    }

    @ExceptionHandler(value = Appexception.class)
    ResponseEntity<ApiResponse<?>> handlerAppException(Appexception exception) {
        ErrorCode errorCode = exception.getErrorCode();
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.builder()
                        .message(errorCode.getMessage())
                        .code(errorCode.getCode())
                        .build());
    }

    @ExceptionHandler(value = AccessDeniedException.class)
    ResponseEntity<ApiResponse<?>> accessDeniedAppException(AccessDeniedException exception) {
        ErrorCode errorCode = ErrorCode.UNAUTHORIZED;
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.builder()
                        .code(errorCode.getCode())
                        .message(errorCode.getMessage())
                        .build());
    }

    @ExceptionHandler(value = HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<?>> handlerMessageNotReadableException(HttpMessageNotReadableException exception) {
        log.warn("Invalid or unreadable HTTP request body: {}", exception.getMessage());
        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.builder()
                        .code(errorCode.getCode())
                        .message(errorCode.getMessage())
                        .build());
    }

    @ExceptionHandler(value = MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<?>> handlerValidateException(MethodArgumentNotValidException exception) {
        FieldError fieldError = exception.getFieldError();
        ObjectError firstError = fieldError != null
                ? fieldError
                : exception.getBindingResult().getAllErrors().stream().findFirst().orElse(null);

        String rawMessage = firstError != null ? firstError.getDefaultMessage() : null;
        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        boolean matchedEnum = false;

        if (rawMessage != null && !rawMessage.isBlank()) {
            try {
                errorCode = ErrorCode.valueOf(rawMessage.trim());
                matchedEnum = true;
            } catch (IllegalArgumentException ignored) {
                log.debug("Validation message '{}' does not match ErrorCode enum, falling back to VALIDATION_ERROR", rawMessage);
            }
        }

        Map<String, Object> attributes = extractConstraintAttributes(firstError);
        String resolvedMessage;
        if (matchedEnum) {
            resolvedMessage = Objects.nonNull(attributes)
                    ? mapAttributes(errorCode.getMessage(), attributes)
                    : errorCode.getMessage();
        } else {
            resolvedMessage = (rawMessage != null && !rawMessage.isBlank())
                    ? rawMessage
                    : errorCode.getMessage();
        }

        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.builder()
                        .code(errorCode.getCode())
                        .message(resolvedMessage)
                        .build());
    }

    private Map<String, Object> extractConstraintAttributes(ObjectError error) {
        if (error == null) {
            return null;
        }
        try {
            ConstraintViolation<?> violation = error.unwrap(ConstraintViolation.class);
            if (violation != null && violation.getConstraintDescriptor() != null) {
                return violation.getConstraintDescriptor().getAttributes();
            }
        } catch (Exception ignored) {
            // Không phải ObjectError bọc ConstraintViolation (ví dụ class-level custom validator hoặc test binding)
        }
        return null;
    }

    private String mapAttributes(String message, Map<String, Object> attributes) {
        Object minAttr = attributes.get(MIN_ATTRIBUTES);
        if (minAttr == null) {
            return message;
        }
        return message.replace("{" + MIN_ATTRIBUTES + "}", minAttr.toString());
    }
}
