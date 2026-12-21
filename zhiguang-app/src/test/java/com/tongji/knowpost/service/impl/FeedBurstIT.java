package com.tongji.knowpost.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.cache.config.CacheConfig;
import com.tongji.cache.config.CacheProperties;
import com.tongji.cache.hotkey.HotKeyDetector;
import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.api.dto.FeedPageResponse;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostFeedRow;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.*;
import java.io.PrintWriter;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationHandler;

/**
 * A coordinated burst against the real feed service and its Caffeine cache.
 * Test doubles for the mapper, counter service and Redis. This measures call
 * counts, not database latency or end-to-end throughput. One item per page.
 */
class FeedBurstIT {
    static final int USERS=64;
    @Test void checkColdBursts() throws Exception {
        var dir=Files.createDirectories(Path.of("target","profile"));
        try(var out=new PrintWriter(Files.newBufferedWriter(dir.resolve("feed.csv")))) {
            out.println("round,requests,distinct_pages,initial_misses,mapper_calls,valid_responses");
            for(int r=1;r<=5;r++) for(int pages:new int[]{1,4}) burst(out,r,pages);
        }
    }
    @SuppressWarnings("unchecked")
    static <T> T fake(Class<T> type, InvocationHandler handler) {
        return (T)Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},handler);
    }

    @SuppressWarnings("unchecked")
    void burst(PrintWriter out,int r,int pages) throws Exception {
        var kv=new ConcurrentHashMap<String,String>();
        var ids=new ConcurrentHashMap<String,List<String>>();
        var entered=new AtomicInteger();
        var misses=new AtomicInteger();
        var barrier=new CyclicBarrier(USERS);
        var calls=new AtomicIntegerArray(pages);
        ListOperations<String,String> lists=fake(ListOperations.class,(p,m,a)->{
            String key=(String)a[0];
            return switch(m.getName()){
                case "range" -> {
                    // Capture all initial misses before anyone may proceed to load data.
                    var found=ids.getOrDefault(key,List.of());
                    if(entered.incrementAndGet()<=USERS){
                        if(found.isEmpty()) misses.incrementAndGet();
                        barrier.await(20,TimeUnit.SECONDS);
                    }
                    yield found;
                }
                case "leftPushAll" -> {
                    Collection<String> newIds=(Collection<String>)a[1];
                    assertEquals(1,newIds.size());
                    ids.put(key,List.copyOf(newIds));
                    yield 1L;
                }
                default -> throw new UnsupportedOperationException(m.getName());
            };
        });
        ValueOperations<String,String> values=fake(ValueOperations.class,(p,m,a)->switch(m.getName()){
            case "set" -> {kv.put((String)a[0],(String)a[1]);yield null;}
            case "get" -> kv.get(a[0]);
            case "multiGet" -> ((Collection<String>)a[0]).stream().map(kv::get).toList();
            default -> throw new UnsupportedOperationException(m.getName());
        });
        SetOperations<String,String> sets=fake(SetOperations.class,(p,m,a)->{
            if(m.getName().equals("add"))return 1L;
            throw new UnsupportedOperationException(m.getName());
        });
        var redis=new StringRedisTemplate(){
            @Override public ListOperations<String,String> opsForList(){return lists;}
            @Override public SetOperations<String,String> opsForSet(){return sets;}
            @Override public ValueOperations<String,String> opsForValue(){return values;}
            @Override public Long getExpire(String key){return 120L;}
            @Override public Boolean expire(String key,Duration duration){return true;}
        };
        var counters=fake(CounterService.class,(p,m,a)->{
            if(m.getName().equals("getCounts"))return Map.of("like",0L,"fav",0L);
            throw new UnsupportedOperationException(m.getName());
        });
        var mapper=fake(KnowPostMapper.class,(p,m,a)->{
            if(!m.getName().equals("listFeedPublic")) throw new UnsupportedOperationException(m.getName());
            assertEquals(2,a[0]);
            int offset=(int)a[1];
            calls.incrementAndGet(offset);
            var row=new KnowPostFeedRow();
            row.setId(1001L+offset);
            row.setTitle("page-"+(offset+1));
            return List.of(row);
        });
        var properties=new CacheProperties();
        var config=new CacheConfig();
        var service=new KnowPostFeedServiceImpl(mapper,redis,new ObjectMapper(),counters,
                config.feedPublicCache(properties),config.feedMineCache(properties),new HotKeyDetector(properties));
        int ok=0;
        var futures=new ArrayList<Future<FeedPageResponse>>();
        try(var pool=Executors.newFixedThreadPool(USERS)){
            for(int i=0;i<USERS;i++) {
                final int page=i%pages+1;
                futures.add(pool.submit(()->service.getPublicFeed(page,1,null)));
            }
            for(int i=0;i<USERS;i++) {
                var page=futures.get(i).get(30,TimeUnit.SECONDS);
                int expected=i%pages+1;
                assertEquals(expected,page.page());
                assertEquals(1,page.items().size());
                assertEquals(String.valueOf(1000+expected),page.items().getFirst().id());
                assertEquals("page-"+expected,page.items().getFirst().title());
                ok++;
            }
        }
        int total=0;
        for(int i=0;i<pages;i++) total+=calls.get(i);
        out.printf("%d,%d,%d,%d,%d,%d%n",r,USERS,pages,misses.get(),total,ok);
        out.flush();
        System.out.printf("PROFILE feed r%d pages=%d calls=%d ok=%d%n",r,pages,total,ok);
        assertEquals(USERS,misses.get());
        for(int i=0;i<pages;i++) assertEquals(1,calls.get(i));
    }
}
