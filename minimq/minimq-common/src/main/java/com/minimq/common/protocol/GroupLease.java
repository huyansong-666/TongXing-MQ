package com.minimq.common.protocol;

import java.util.List;

public record GroupLease(String generation, List<Integer> queues) {
    public record Beat(String group, String topic, String memberId) {}
}
