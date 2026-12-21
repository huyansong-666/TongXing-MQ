package com.minimq.common.exception;

/**
 * 错误码。约定：0 成功；4xxxx 客户端错误；5xxxx 服务端错误。
 */
public enum ErrorCode {

    SUCCESS(0, "success"),

    BAD_REQUEST(40000, "请求参数错误"),
    OFFSET_OUT_OF_RANGE(40001, "消费位点越界"),
    DELAY_TIME_EXCEEDED(40002, "延迟时间超过上限"),
    TOPIC_ALREADY_EXISTS(40003, "Topic 已存在"),
    INVALID_OPERATION(40004, "非法的操作"),
    UNAUTHORIZED(40100, "未认证或 Token 已过期"),
    FORBIDDEN(40300, "无权限访问"),

    NOT_FOUND(40400, "资源不存在"),
    TOPIC_NOT_FOUND(40401, "Topic 不存在"),
    QUEUE_NOT_FOUND(40402, "队列不存在"),
    MESSAGE_NOT_FOUND(40403, "消息不存在"),
    CONSUMER_GROUP_NOT_FOUND(40404, "消费组不存在"),

    INTERNAL_ERROR(50000, "服务内部错误"),
    PRODUCE_FAILED(50001, "消息写入失败"),
    STORE_ERROR(50002, "存储异常"),
    BROKER_UNAVAILABLE(50300, "Broker 不可用");

    private final int code;
    private final String message;

    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
