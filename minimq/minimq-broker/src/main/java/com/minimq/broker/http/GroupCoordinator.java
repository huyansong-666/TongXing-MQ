package com.minimq.broker.http;

import com.minimq.common.exception.*;
import com.minimq.common.protocol.GroupLease;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Broker-local ownership for its own partitions. A fresh generation also fences pre-restart clients. */
final class GroupCoordinator {
    private record Key(String group,String topic) {}
    private final Map<Key,Members> groups=new ConcurrentHashMap<>();
    private final long timeout;
    GroupCoordinator(long timeout){this.timeout=timeout;}

    private static class Members {
        final TreeMap<String,Long> seen=new TreeMap<>();
        String generation=UUID.randomUUID().toString();
        int count;
        void expire(long now,long ttl){
            if(seen.values().removeIf(t -> now-t>=ttl)) generation=UUID.randomUUID().toString();
        }
        boolean owns(String member,int queue) {
            return queue>=0 && queue<count && seen.containsKey(member)
                && queue%seen.size()==seen.headMap(member).size();
        }
    }
    GroupLease beat(GroupLease.Beat request,int count,long now) {
        String member=request.memberId();
        if(request.group()==null || request.group().isBlank() || member==null || member.isBlank())
            throw new MiniMQException(ErrorCode.BAD_REQUEST,"missing group or member");
        Members g=groups.computeIfAbsent(new Key(request.group(),request.topic()),k->new Members());
        synchronized(g){
            g.expire(now,timeout);
            if(g.seen.put(member,now)==null || g.count!=count) g.generation=UUID.randomUUID().toString();
            g.count=count;
            List<Integer> assigned=new ArrayList<>();
            for(int i=0;i<count;i++) if(g.owns(member,i)) assigned.add(i);
            return new GroupLease(g.generation,assigned);
        }
    }
    <T> T guard(String group,String topic,int queue,String member,String generation,Supplier<T> action) {
        Members g=groups.computeIfAbsent(new Key(group,topic),k->new Members());
        synchronized(g) {
            g.expire(System.nanoTime(),timeout);
            if(member==null && generation==null && g.count==0) return action.get();
            if(!g.generation.equals(generation) || member==null || !g.owns(member,queue))
                throw new MiniMQException(ErrorCode.INVALID_OPERATION,"stale assignment");
            return action.get();
        }
    }
}
