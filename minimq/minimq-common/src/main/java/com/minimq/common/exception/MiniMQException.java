package com.minimq.common.exception;

/**
 * MiniMQ 统一业务异常。
 */
public class MiniMQException extends RuntimeException {

    private final ErrorCode errorCode;

    public MiniMQException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public MiniMQException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public MiniMQException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
