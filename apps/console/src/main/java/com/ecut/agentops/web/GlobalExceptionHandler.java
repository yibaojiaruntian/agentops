package com.ecut.agentops.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(NoResourceFoundException e) {
        ErrorCode c = ErrorCode.VALIDATION_NOT_FOUND;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, c.defaultMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> badRequest(IllegalArgumentException e) {
        ErrorCode c = ErrorCode.VALIDATION_BAD_REQUEST;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, e.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> internal(Exception e) {
        ErrorCode c = ErrorCode.SYSTEM_INTERNAL_ERROR;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, c.defaultMessage()));
    }
}
