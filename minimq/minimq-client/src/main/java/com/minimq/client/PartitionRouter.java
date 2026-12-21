package com.minimq.client;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Ordered broker slots are stable. Never rehash on a temporary outage. */
public final class PartitionRouter {
    private final List<String> slots;
    private final int localQueues;
    private final AtomicInteger next=new AtomicInteger();
    public record Route(int slot,int queueId) {}
    public PartitionRouter(String endpoints,int localQueues){
        this.slots=Arrays.stream(endpoints.split(",",-1)).map(String::trim).toList();
        if(localQueues<1 || slots.stream().anyMatch(String::isEmpty) || new HashSet<>(slots).size()!=slots.size())
            throw new IllegalArgumentException("invalid broker slots or queue count");
        this.localQueues=localQueues;
    }
    public List<String> brokers(){return slots;}
    public Route route(String key){
        int hash=key==null || key.isEmpty()?next.getAndIncrement():key.hashCode();
        int p=Math.floorMod(hash,Math.multiplyExact(slots.size(),localQueues));
        return new Route(p%slots.size(),p/slots.size());
    }
}
