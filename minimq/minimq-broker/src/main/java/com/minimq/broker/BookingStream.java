package com.minimq.broker;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.LoggerFactory;

/** One durable stream for booking events. MySQL serializes leadership and commit metadata. */
public final class BookingStream implements AutoCloseable {
    public record Settings(String jdbc,String user,String password,String node,String url,String secret) {
        public Settings {
            if(!Set.of("a","b","c").contains(node) || secret==null || secret.isBlank())
                throw new IllegalArgumentException("Invalid booking stream settings");
            URI.create(url);
        }
        static Settings environment(){
            var e=System.getenv();
            return e.containsKey("MQ_JDBC") ? new Settings(e.get("MQ_JDBC"),e.get("MQ_USER"),e.get("MQ_PASSWORD"),
                e.get("MQ_NODE"),e.get("MQ_URL"),e.get("MQ_SECRET")) : null;
        }
    }
    private static final org.slf4j.Logger log=LoggerFactory.getLogger(BookingStream.class);
    private final Settings cfg;
    private final Path dir;
    private final String session=UUID.randomUUID().toString();
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build();
    private long repaired;
    private volatile boolean closed;

    BookingStream(Settings cfg,Path data,HttpServer server) throws IOException {
        this.cfg=cfg.url.endsWith(":0") ? new Settings(cfg.jdbc,cfg.user,cfg.password,cfg.node,
            cfg.url.substring(0,cfg.url.length()-1)+server.getAddress().getPort(),cfg.secret) : cfg;
        dir=Files.createDirectories(data.resolve("booking"));
        server.createContext("/booking/",this::handle);
    }
    void start(){timer.scheduleWithFixedDelay(this::tick,0,600,TimeUnit.MILLISECONDS);}
    private Connection db() throws SQLException {
        return DriverManager.getConnection(cfg.jdbc,cfg.user,cfg.password);
    }
    private static PreparedStatement bind(Connection c,String sql,Object... args)throws SQLException{
        var p=c.prepareStatement(sql);
        for(int i=0;i<args.length;i++) p.setObject(i+1,args[i]);
        return p;
    }
    private static int update(Connection c,String sql,Object... args)throws SQLException{
        try(var p=bind(c,sql,args)){return p.executeUpdate();}
    }
    private void tick(){
        try(var c=db()){
            update(c,"""
                INSERT INTO mq_members(node,endpoint,owner,expires) VALUES(?,?,?,NOW(3)+INTERVAL 3 SECOND)
                ON DUPLICATE KEY UPDATE endpoint=?,owner=?,expires=NOW(3)+INTERVAL 3 SECOND
                """,cfg.node,cfg.url,session,cfg.url,session);
            update(c,"""
                UPDATE mq_stream SET epoch=epoch+IF(owner=? AND expires>NOW(3),0,1),
                  owner=?,endpoint=?,expires=NOW(3)+INTERVAL 3 SECOND
                WHERE id=1 AND (owner=? OR expires<=NOW(3))
                """,session,session,cfg.url,session);
            repair(c);
        } catch(Exception e){if(!closed) log.warn("booking heartbeat or recovery: {}",e.toString());}
    }
    private List<String> peers(Connection c)throws SQLException {
        List<String> urls=new ArrayList<>();
        try(var p=bind(c,"SELECT endpoint FROM mq_members WHERE expires>NOW(3) AND node<>? AND endpoint<>?",cfg.node,cfg.url);
            var rows=p.executeQuery()){
            while(rows.next())urls.add(rows.getString(1));
        }
        return urls;
    }
    private static String digest(byte[] data)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    private synchronized void store(String hash,byte[] data)throws Exception{
        if(!digest(data).equals(hash))throw new IOException("invalid payload");
        Path tmp=Files.createTempFile(dir,"pending-",".tmp");
        try {
            try(var out=FileChannel.open(tmp,StandardOpenOption.WRITE)){
                var buf=ByteBuffer.wrap(data);
                while(buf.hasRemaining())out.write(buf);
                out.force(true);
            }
            Files.move(tmp,dir.resolve(hash),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally {Files.deleteIfExists(tmp);}
    }
    private HttpResponse<byte[]> remote(String url,String hash,byte[] body)throws Exception{
        var b=HttpRequest.newBuilder(URI.create(url+"/booking/blob/"+hash))
            .header("X-Booking-Key",cfg.secret).timeout(Duration.ofMillis(850));
        if(body!=null)b.PUT(HttpRequest.BodyPublishers.ofByteArray(body));
        return http.send(b.build(),HttpResponse.BodyHandlers.ofByteArray());
    }
    private byte[] load(Connection c,String hash)throws Exception{
        Path f=dir.resolve(hash);
        if(Files.isRegularFile(f)){
            byte[] data=Files.readAllBytes(f);
            if(digest(data).equals(hash))return data;
        }
        for(String url:peers(c)){
            try {
                var r=remote(url,hash,null);
                if(r.statusCode()==200){store(hash,r.body());return r.body();}
            } catch(IOException ignored){}
        }
        throw new IOException("missing replica");
    }
    private void repair(Connection c)throws Exception{
        try(var p=bind(c,"SELECT seq,hash FROM mq_commits WHERE seq>? ORDER BY seq LIMIT 32",repaired);
            var rows=p.executeQuery()){
            while(rows.next()){
                load(c,rows.getString(2));
                repaired=rows.getLong(1);
            }
        }
    }
    private record State(long epoch,long high,long ack){}
    private State leader(Connection c)throws SQLException {
        try(var p=bind(c,"SELECT epoch,high_water,consumed FROM mq_stream WHERE id=1 AND owner=? AND expires>NOW(3)",session);
            var r=p.executeQuery()){
            if(closed || !r.next())throw new SQLException("leadership lost");
            return new State(r.getLong(1),r.getLong(2),r.getLong(3));
        }
    }
    private void append(Connection c,byte[] data)throws Exception{
        long term=leader(c).epoch;
        String hash=digest(data);
        store(hash,data);
        boolean quorum=false;
        for(String url:peers(c)){
            try {
                if(remote(url,hash,data).statusCode()==200){quorum=true;break;}
            } catch(IOException ignored){}
        }
        if(!quorum)throw new IOException("no majority");
        c.setAutoCommit(false);
        try {
            try(var lock=bind(c,"SELECT id FROM mq_stream WHERE id=1 FOR UPDATE");var r=lock.executeQuery()){r.next();}
            State s=leader(c);
            if(s.epoch!=term)throw new SQLException("stale epoch");
            try(var p=bind(c,"SELECT seq FROM mq_commits WHERE hash=?",hash);var r=p.executeQuery()){
                if(r.next()){c.rollback();return;}
            }
            update(c,"INSERT INTO mq_commits(seq,hash) VALUES(?,?)",s.high+1,hash);
            if(update(c,"UPDATE mq_stream SET high_water=? WHERE id=1 AND epoch=? AND owner=? AND expires>NOW(3)",
                s.high+1,term,session)!=1)throw new SQLException("lease expired");
            c.commit();
        }catch(Exception e){c.rollback();throw e;}
    }
    private void handle(HttpExchange x)throws IOException{
        int status=200;
        byte[] body=new byte[0];
        String path=x.getRequestURI().getPath().substring("/booking/".length());
        String method=x.getRequestMethod();
        try{
            if(!cfg.secret.equals(x.getRequestHeaders().getFirst("X-Booking-Key")))status=403;
            else if(path.matches("blob/[a-f0-9]{64}")){
                String hash=path.substring(5);
                if(method.equals("PUT")) store(hash,read(x));
                else if(method.equals("GET")) body=Files.readAllBytes(dir.resolve(hash));
                else status=405;
            } else try(var c=db()){
                if(path.equals("append") && method.equals("POST"))append(c,read(x));
                else if(path.equals("next") && method.equals("GET")){
                    State s=leader(c);
                    if(s.ack>=s.high)status=204;
                    else try(var p=bind(c,"SELECT hash FROM mq_commits WHERE seq=?",s.ack+1);var r=p.executeQuery()){
                        if(!r.next())throw new IOException("broken commit index");
                        body=load(c,r.getString(1));
                        x.getResponseHeaders().set("X-Receipt",s.epoch+"/"+(s.ack+1));
                    }
                } else if(path.matches("ack/[0-9]+/[0-9]+") && method.equals("POST")){
                    var fields=path.split("/");
                    long seq=Long.parseLong(fields[2]);
                    if(update(c,"""
                        UPDATE mq_stream SET consumed=? WHERE id=1 AND epoch=? AND owner=?
                        AND expires>NOW(3) AND consumed=? AND high_water>=?
                        """,seq,Long.parseLong(fields[1]),session,seq-1,seq)!=1)status=409;
                } else status=404;
            }
        } catch(Exception e){status=503;log.debug("booking request failed",e);}
        try(x){
            x.sendResponseHeaders(status,body.length==0?-1:body.length);
            if(body.length>0)x.getResponseBody().write(body);
        }
    }
    private static byte[] read(HttpExchange x)throws IOException{
        byte[] data=x.getRequestBody().readNBytes(65537);
        if(data.length==0 || data.length>65536)throw new IOException("invalid message size");
        return data;
    }
    public void close(){
        closed=true;
        timer.shutdownNow();
        http.shutdownNow();
    }
}
