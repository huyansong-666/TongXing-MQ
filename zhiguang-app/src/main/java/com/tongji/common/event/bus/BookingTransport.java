package com.tongji.common.event.bus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.outing.OutingService;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name="booking.ha",havingValue="true")
public class BookingTransport {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ObjectProvider<OutingService> outings;
    private final ObjectProvider<MiniMQEventPublisher> publisher;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
    @Value("${booking.secret}") private String secret;

    private String leader(boolean hasWork){
        var urls=db.query("SELECT endpoint FROM mq_stream WHERE id=1 AND expires>NOW(3)"+
            (hasWork?" AND high_water>consumed":""),(r,n)->r.getString(1));
        return urls.isEmpty()?null:urls.getFirst();
    }
    private HttpResponse<String> call(String url,String path,String body)throws Exception{
        var b=HttpRequest.newBuilder(URI.create(url+"/booking/"+path))
            .timeout(Duration.ofSeconds(4)).header("X-Booking-Key",secret);
        if(body!=null)b.POST(HttpRequest.BodyPublishers.ofString(body));
        var r=http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        if(r.statusCode()/100!=2)throw new java.io.IOException("booking "+path+" HTTP "+r.statusCode());
        return r;
    }
    void append(String payload){
        try {
            String url=leader(false);
            if(url==null)throw new IllegalStateException("leader unavailable");
            call(url,"append",payload);
        }catch(Exception e){
            if(e instanceof InterruptedException)Thread.currentThread().interrupt();
            throw new IllegalStateException("booking append failed",e);
        }
    }
    @Scheduled(fixedDelay=250)
    public void receive(){
        try {
            String url=leader(true);
            if(url==null)return;
            for(int i=0;i<16;i++){
                var r=call(url,"next",null);
                if(r.statusCode()==204)return;
                var event=json.readValue(r.body(),OutingService.Reservation.class);
                outings.getObject().receive(event);
                // The DB expiry sweep remains available if a normal delayed queue is down.
                publisher.getObject().sendDelayed(OutingService.EXPIRY,event.ticket(),r.body(),
                    Math.max(0,event.deadline()-System.currentTimeMillis()));
                call(url,"ack/"+r.headers().firstValue("X-Receipt").orElseThrow(),"");
            }
        }catch(Exception e){
            if(e instanceof InterruptedException)Thread.currentThread().interrupt();
            log.debug("报名消息等待重新投递",e);
        }
    }
    @jakarta.annotation.PreDestroy
    public void close(){http.shutdownNow();}
}
