package com.minimq.client;

import com.minimq.common.protocol.MessageVO;

/**
 * 消费回调。抛出任何异常都会被 SDK 转成 NACK，交给 Broker 的重试 / 死信机制处理。
 */
@FunctionalInterface
public interface MessageListener {

    void onMessage(MessageVO message) throws Exception;
}
