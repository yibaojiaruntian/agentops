package com.ecut.agentops.web;

/** 业务异常：携带错误码，由 GlobalExceptionHandler 统一转换为响应体。 */
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
