package com.minimq.broker;

import com.minimq.client.*;
import com.minimq.client.http.HttpClientWrapper;
import com.minimq.common.constant.MQConstants;
import com.minimq.common.exception.MiniMQException;
import com.minimq.common.model.Message;
import com.minimq.common.protocol.*;
import com.minimq.core.config.BrokerConfig;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ClusterHttpTest {
    @TempDir Path dir;
    final List<BrokerServer> servers=new ArrayList<>();
    final List<MiniMQClientConfig> configs=new ArrayList<>();
    @BeforeEach void start() throws Exception {
        for (int i=0;i<3;i++){
            BrokerConfig c=new BrokerConfig();
            c.httpPort=0;
            c.dataDir=dir.resolve("node"+i).toString();
            var server=new BrokerServer(c);
            servers.add(server);
            server.start();
            var config=MiniMQClientConfig.of("http://127.0.0.1:"+server.port());
            config.coordinated=true;
            configs.add(config);
            try(var admin=new MiniMQAdminClient(config)){
                var create=new CreateTopicRequest();
                create.topic="hike";
                create.queueCount=2;
                admin.createTopic(create);
            }
        }
    }
    @AfterEach void stop(){servers.forEach(BrokerServer::close);}
    @Test void routesAndConsumes() throws Exception {
        var router=new PartitionRouter(String.join(",",configs.stream().map(c->c.brokerUrl).toList()),2);
        Set<PartitionRouter.Route> routes=new HashSet<>();
        var consumers=new ArrayList<MiniMQConsumer>();
        var seen=ConcurrentHashMap.<String>newKeySet();
        try{
            for(var config:configs){
                for(int i=0;i<2;i++){
                    var consumer=new MiniMQConsumer(config,"registration","hike",List.of(),4,150,
                        message->seen.add(message.bodyUtf8()));
                    consumers.add(consumer);
                    consumer.start();
                }
            }
            for(int i=0;i<12;i++){
                String key="trip-"+(i%6);
                var route=router.route(key);
                routes.add(route);
                try(var producer=new MiniMQProducer(configs.get(route.slot()))){
                    var msg=new Message("hike",key,(""+i).getBytes());
                    msg.queueId=route.queueId();
                    var result=producer.send(msg);
                    assertEquals(i/6,result.offset);
                }
            }
            assertEquals(6,routes.size());
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
            while(seen.size()<12 && System.nanoTime()<end) Thread.sleep(50);
            assertEquals(12,seen.size());
        }finally{consumers.forEach(MiniMQConsumer::close);}
    }
    @Test void silentMemberLosesQueues() throws Exception {
        try(var http=new HttpClientWrapper(configs.getFirst().brokerUrl,1000,3000,0,0)){
            String url=MQConstants.API_V1+"/group/heartbeat";
            var a=new GroupLease.Beat("g","hike","a");
            var b=new GroupLease.Beat("g","hike","b");
            http.post(url,a,GroupLease.class);
            var old=http.post(url,b,GroupLease.class);
            assertEquals(List.of(1),old.queues());
            long begin=System.nanoTime();
            GroupLease current;
            do {
                Thread.sleep(500);
                current=http.post(url,a,GroupLease.class);
            } while(current.queues().size()<2 && System.nanoTime()-begin<TimeUnit.SECONDS.toNanos(15));
            assertEquals(List.of(0,1),current.queues());
            assertNotEquals(old.generation(),current.generation());
            var stale=new NackRequest();
            stale.topic="hike";stale.group="g";stale.memberId="b";stale.generation=old.generation();
            stale.queueId=1;stale.offset=0;
            var failure=assertThrows(MiniMQException.class,()->http.post(MQConstants.API_V1+"/nack",stale,NackResponse.class));
            assertEquals(com.minimq.common.exception.ErrorCode.INVALID_OPERATION,failure.getErrorCode());
        }
    }
    @Test void fenceOldAck() {
        try(var http=new HttpClientWrapper(configs.getFirst().brokerUrl,1000,3000,0,0)){
            String url=MQConstants.API_V1+"/group/heartbeat";
            var a=new GroupLease.Beat("g","hike","a");
            var old=http.post(url,a,GroupLease.class);
            var b=http.post(url,new GroupLease.Beat("g","hike","b"),GroupLease.class);
            var current=http.post(url,a,GroupLease.class);
            assertEquals(List.of(0,1),old.queues());
            assertEquals(List.of(0),current.queues());
            assertEquals(List.of(1),b.queues());
            var ack=new AckRequest();
            ack.topic="hike";ack.group="g";ack.memberId="a";ack.generation=old.generation();
            ack.queueId=1;ack.offset=0;
            assertThrows(MiniMQException.class,()->http.post(MQConstants.API_V1+"/ack",ack,AckResponse.class));
            ack.generation=current.generation();
            assertThrows(MiniMQException.class,()->http.post(MQConstants.API_V1+"/ack",ack,AckResponse.class));
        }
    }
}
