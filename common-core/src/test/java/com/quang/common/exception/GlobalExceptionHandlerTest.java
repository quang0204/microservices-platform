package com.quang.common.exception;

import com.quang.common.dto.ApiResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.metadata.ConstraintDescriptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;
    private MethodParameter dummyMethodParameter;

    @SuppressWarnings("unused")
    void dummyMethod(String body) {
    }

    @BeforeEach
    void setUp() throws NoSuchMethodException {
        handler = new GlobalExceptionHandler();
        Method method = GlobalExceptionHandlerTest.class.getDeclaredMethod("dummyMethod", String.class);
        dummyMethodParameter = new MethodParameter(method, 0);
    }

    @Test
    void handlesKnownErrorCodeOnFieldErrorWithConstraintAttributes() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        FieldError fieldError = mock(FieldError.class);
        when(fieldError.getDefaultMessage()).thenReturn("DOB_IS_VALID");

        @SuppressWarnings("unchecked")
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        @SuppressWarnings("unchecked")
        ConstraintDescriptor<jakarta.validation.constraints.Min> descriptor = mock(ConstraintDescriptor.class);
        when(descriptor.getAttributes()).thenReturn(Map.of("min", 18));
        when(violation.getConstraintDescriptor()).thenReturn((ConstraintDescriptor) descriptor);
        when(fieldError.unwrap(ConstraintViolation.class)).thenReturn(violation);

        bindingResult.addError(fieldError);

        ResponseEntity<ApiResponse<?>> response = handler.handlerValidateException(
                new MethodArgumentNotValidException(dummyMethodParameter, bindingResult));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.DOB_IS_VALID.getCode(), response.getBody().getCode());
        assertEquals("Dob is valid 18", response.getBody().getMessage());
    }

    @Test
    void handlesClassLevelObjectErrorWithoutFieldError() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        bindingResult.addError(new ObjectError("req", "CONFIRM_PASSWORD_MISMATCH"));

        ResponseEntity<ApiResponse<?>> response = handler.handlerValidateException(
                new MethodArgumentNotValidException(dummyMethodParameter, bindingResult));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.CONFIRM_PASSWORD_MISMATCH.getCode(), response.getBody().getCode());
        assertEquals(ErrorCode.CONFIRM_PASSWORD_MISMATCH.getMessage(), response.getBody().getMessage());
    }

    @Test
    void handlesNullValidationMessageGracefullyWith400() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        bindingResult.addError(new FieldError("req", "email", null));

        ResponseEntity<ApiResponse<?>> response = handler.handlerValidateException(
                new MethodArgumentNotValidException(dummyMethodParameter, bindingResult));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), response.getBody().getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR.getMessage(), response.getBody().getMessage());
    }

    @Test
    void handlesPlainMessageNotMatchingErrorCodeEnumWith400() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        bindingResult.addError(new FieldError("req", "email", "Email must not be blank"));

        ResponseEntity<ApiResponse<?>> response = handler.handlerValidateException(
                new MethodArgumentNotValidException(dummyMethodParameter, bindingResult));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), response.getBody().getCode());
        assertEquals("Email must not be blank", response.getBody().getMessage());
    }

    @Test
    void handlesUnknownEnumKeyWith400InsteadOf500() {
        BindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "req");
        bindingResult.addError(new FieldError("req", "username", "TOTALLY_UNKNOWN_KEY"));

        ResponseEntity<ApiResponse<?>> response = handler.handlerValidateException(
                new MethodArgumentNotValidException(dummyMethodParameter, bindingResult));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), response.getBody().getCode());
        assertEquals("TOTALLY_UNKNOWN_KEY", response.getBody().getMessage());
    }

    @Test
    void handlesNullOrMalformedRequestBodyWith400AndNoStackTrace() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "Required request body is missing", mock(HttpInputMessage.class));

        ResponseEntity<ApiResponse<?>> response = handler.handlerMessageNotReadableException(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), response.getBody().getCode());
        assertEquals(ErrorCode.VALIDATION_ERROR.getMessage(), response.getBody().getMessage());
    }
}
