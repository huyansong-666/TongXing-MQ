package com.tongji.search.index;

import com.sun.net.httpserver.HttpServer;
import com.tongji.config.ElasticsearchConfig;
import com.tongji.config.EsProperties;
import com.tongji.search.service.impl.SearchServiceImpl;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class SearchWireTest {
    @Test void sendsVersionEightHeadersAndDistinguishesOutageFromEmptyHits() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var headers=new AtomicReference<String>();
        var responseCode=new java.util.concurrent.atomic.AtomicInteger(200);
        server.createContext("/zhiguang_content_public_v2/_search", x -> {
            try(x){
                x.getRequestBody().readAllBytes();
                headers.set(x.getRequestHeaders().getFirst("Accept")+"|"+x.getRequestHeaders().getFirst("Content-Type"));
                x.getResponseHeaders().set("X-Elastic-Product","Elasticsearch");
                x.getResponseHeaders().set("Content-Type","application/json");
                String response=responseCode.get()==200 ? """
                    {"took":1,"timed_out":false,"_shards":{"total":1,"successful":1,"failed":0},
                     "hits":{"total":{"value":0,"relation":"eq"},"hits":[]}}
                    """ : """
                    {"error":{"type":"illegal_argument_exception","reason":"incompatible header"},"status":400}
                    """;
                var bytes=response.getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(responseCode.get(),bytes.length);
                x.getResponseBody().write(bytes);
            }
        });
        server.start();
        var config=new EsProperties();
        config.setUris(List.of("http://127.0.0.1:"+server.getAddress().getPort()));
        var client=new ElasticsearchConfig(config).elasticsearchClient();
        try {
            var service=new SearchServiceImpl(client,null);
            assertTrue(service.search("MiniMQ",10,null,null,null).items().isEmpty());
            assertEquals(2,headers.get().split("compatible-with=8",-1).length-1,headers.get());
            responseCode.set(400);
            var failure=assertThrows(ResponseStatusException.class,()->service.search("MiniMQ",10,null,null,null));
            assertEquals(503,failure.getStatusCode().value());
        } finally {
            client._transport().close();
            server.stop(0);
        }
    }
}
