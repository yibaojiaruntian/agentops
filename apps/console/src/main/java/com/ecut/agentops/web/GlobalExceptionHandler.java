package com.ecut.agentops.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 统一异常处理：所有错误都以 {code, message, data} 返回。 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(NoResourceFoundException e) {
        ErrorCode c = ErrorCode.VALIDATION_NOT_FOUND;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, c.defaultMessage()));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> notFound(NotFoundException e) {
        ErrorCode c = ErrorCode.VALIDATION_NOT_FOUND;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, e.getMessage()));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> business(BusinessException e) {
        ErrorCode c = e.getErrorCode();
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> badRequest(IllegalArgumentException e) {
        ErrorCode c = ErrorCode.VALIDATION_BAD_REQUEST;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, e.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> internal(Exception e) {
        // 未预期的异常必须留痕：否则线上只剩一个 50001，根因无从追溯。
        log.error("未处理的系统异常", e);
        ErrorCode c = ErrorCode.SYSTEM_INTERNAL_ERROR;
        return ResponseEntity.status(c.httpStatus()).body(ApiResponse.error(c, c.defaultMessage()));
    }
}
