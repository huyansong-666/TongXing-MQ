package com.minimq.common.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * 拉取消息响应。
 */
public class PullResponse {

    public List<MessageVO> messages = new ArrayList<>();
    public int count;

    public static PullResponse of(List<MessageVO> messages) {
        PullResponse response = new PullResponse();
        response.messages = messages == null ? new ArrayList<>() : messages;
        response.count = response.messages.size();
        return response;
    }
}
