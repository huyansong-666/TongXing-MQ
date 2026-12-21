package com.minimq.broker.http;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minimq.common.exception.ErrorCode;
import com.minimq.common.exception.MiniMQException;

import java.io.IOException;

/**
 * Broker 的 JSON 编解码工具（Jackson）。
 */
public final class JsonUtil {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private JsonUtil() {
    }

    public static <T> T read(byte[] body, Class<T> type) {
        try {
            return MAPPER.readValue(body, type);
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.BAD_REQUEST, "invalid json body: " + e.getMessage(), e);
        }
    }

    public static byte[] write(Object value) {
        try {
            return MAPPER.writeValueAsBytes(value);
        } catch (IOException e) {
            throw new MiniMQException(ErrorCode.INTERNAL_ERROR, "json encode failed", e);
        }
    }
}
