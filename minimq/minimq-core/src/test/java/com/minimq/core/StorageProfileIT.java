package com.minimq.core;

import com.minimq.common.model.Message;
import com.minimq.common.protocol.CreateTopicRequest;
import com.minimq.core.config.BrokerConfig;
import com.minimq.core.store.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Run explicitly via Maven -Dtest=StorageProfileIT. Never uses existing topic data. */
class StorageProfileIT {
    @TempDir Path tmp;
    static final int SIZE = 128, COUNT = 100_000, QUERIES = 2_500, ROUNDS = 5;
    static final long SEGMENT = 64L << 20;
    static final String KEY = "key-0001";
    static final int RECORD = SIZE + KEY.length() + RecordCodec.FIXED_HEADER_SIZE;
    static final int[] GAPS = {RECORD, 4096, 16384};
    static final Path OUT = Path.of("target", "profile");
    static PrintWriter csv(String name, String heading) throws IOException {
        var w = new PrintWriter(Files.newBufferedWriter(OUT.resolve(name + ".csv")));
        w.println(heading);
        return w;
    }
    static long pct(long[] sorted, int n, int p) {return sorted[(int)Math.ceil(n*p/100.0)-1];}
    @Test void runProfile() throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("runtime.txt"), "os=" + System.getProperty("os.name")
                + " " + System.getProperty("os.arch") + "\njava=" + System.getProperty("java.version")
                + "\nprocessors=" + Runtime.getRuntime().availableProcessors()
                + "\nheapBytes=" + Runtime.getRuntime().maxMemory() + "\n");
        try (var out = csv("produce","round,mode,count,elapsed_ns,msg_per_s,p50_ns,p99_ns,final_flush_ns")) {
            for(int r=0;r<=ROUNDS;r++) for(int i=0;i<2;i++)
                writeRound(out,r, ((r+i)%2==0 ? "ASYNC":"SYNC"));
        }
        try (var out = csv("lookup","round,interval_bytes,records,queries,p50_ns,p99_ns,entries,entry_bytes,mapped_bytes,checks")) {
            // Test exactly the same queries in each configuration; rotate execution order.
            for(int gap:GAPS) build(gap);
            for(int r=0;r<=ROUNDS;r++) {
                int[] targets=new Random(1218L+r).ints(QUERIES,0,COUNT).toArray();
                for(int i=0;i<GAPS.length;i++) readRound(out,r,GAPS[(r+i)%GAPS.length],targets);
            }
        }
        try(var out=csv("recovery","round,damage,log_bytes,extra_bytes,restored_records,valid_bytes,elapsed_ns,checked_bodies")) {
            for(int r=1;r<=ROUNDS;r++) recoverRound(out,r);
        }
    }

    void writeRound(PrintWriter out,int r,String mode) throws Exception {
        BrokerConfig c=new BrokerConfig();
        c.flushMode=mode;
        c.flushIntervalMs=500;
        c.dataDir=tmp.resolve(mode+r).toString();
        try(var broker=new MiniMQBroker(c)) {
            var topic=new CreateTopicRequest();
            topic.topic="perf"; topic.queueCount=1; topic.retentionHours=24;
            broker.createTopic(topic);
            var m=new Message("perf",KEY,new byte[SIZE]).queue(0);
            long[] ns=new long[3_000_000];
            int n=0;
            long begin=System.nanoTime(), end=begin+(r==0 ? 1_000_000_000L : 3_000_000_000L), t;
            do {
                long start=System.nanoTime();
                var result=broker.produce(m);
                t=System.nanoTime();
                if(result.offset!=n || result.queueId!=0) fail("offset mismatch");
                if(n==ns.length) throw new IllegalStateException("sample capacity exceeded");
                ns[n++]=t-start;
            } while(t<end);
            long duration=t-begin;
            long f=System.nanoTime(); broker.flush(); long flush=System.nanoTime()-f;
            Arrays.sort(ns,0,n);
            if(r!=0) {
                out.printf(Locale.ROOT,"%d,%s,%d,%d,%.2f,%d,%d,%d%n",r,mode,n,duration,n*1e9/duration,
                        pct(ns,n,50),pct(ns,n,99),flush);
                out.flush();
                System.out.printf(Locale.ROOT,"PROFILE write r%d %s %.0f msg/s%n",r,mode,n*1e9/duration);
            }
        }
    }
    Path dir(int gap) {return tmp.resolve("gap"+gap);}
    Path file(int gap, String suffix) {return dir(gap).resolve("00000000000000000000."+suffix);}
    static byte[] payload(int i) {return ByteBuffer.allocate(SIZE).putInt(i).array();}
    void build(int gap) throws Exception {
        try(var seg=new LogSegment(dir(gap),0,SEGMENT,gap)){
            for(int i=0;i<COUNT;i++) seg.append(new MessageRecord(i,1_700_000_000_000L+i,0,KEY,payload(i)));
            assertEquals((long)COUNT*RECORD,seg.wrotePosition());
        }
    }
    // Inspect the populated .index prefix, not the mmap file's preallocated capacity.
    int countEntries(int gap) throws Exception {
        int stride=(gap+RECORD-1)/RECORD;
        int count=0;
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file(gap,"index"))))) {
            for(int i=0;i<COUNT;i+=stride) {
                assertEquals(i,in.readLong()); assertEquals(i*RECORD,in.readInt());
                assertEquals(1_700_000_000_000L+i,in.readLong()); count++;
            }
            assertEquals(0L,in.readLong()); assertEquals(0,in.readInt()); assertEquals(0L,in.readLong());
        }
        return count;
    }
    void readRound(PrintWriter out,int r,int gap,int[] targets) throws Exception {
        long[] ns=new long[targets.length];
        try(var seg=new LogSegment(dir(gap),0,SEGMENT,gap)){
            assertEquals(COUNT,seg.recover().messageCount);
            for(int i=0;i<targets.length;i++) {
                int offset=targets[i];
                long t=System.nanoTime();
                var batch=seg.read(offset,1,4096);
                ns[i]=System.nanoTime()-t;
                assertEquals(1,batch.size()); assertEquals(offset,batch.getFirst().offset);
                assertArrayEquals(payload(offset),batch.getFirst().body);
            }
        }
        Arrays.sort(ns);
        int entries=countEntries(gap);
        if(r!=0) {
            out.printf(Locale.ROOT,"%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",r,gap,COUNT,ns.length,
                  pct(ns,ns.length,50),pct(ns,ns.length,99),entries,entries*SparseIndex.ENTRY_SIZE,
                  Files.size(file(gap,"index")),ns.length);
            out.flush();
            System.out.printf("PROFILE lookup r%d gap=%d entries=%d%n",r,gap,entries);
        }
    }
    void recoverRound(PrintWriter out,int r) throws Exception {
        Path original=file(4096,"log");
        long expected=(long)RECORD*COUNT;
        assertEquals(expected,Files.size(original));
        var next=RecordCodec.encode(new MessageRecord(COUNT,1_700_000_000_000L+COUNT,0,KEY,payload(COUNT)));
        byte[] tail=Arrays.copyOf(next.array(),r%2==1 ? RECORD/2:RECORD);
        if(r%2==0) tail[tail.length-1]^=1;
        Files.write(original,tail,StandardOpenOption.APPEND);
        try(var seg=new LogSegment(dir(4096),0,SEGMENT,4096)){
            long start=System.nanoTime();
            var res=seg.recover();
            long elapsed=System.nanoTime()-start;
            assertEquals(COUNT,res.messageCount); assertEquals(COUNT-1,res.lastOffset);
            assertEquals(expected,res.validBytes); assertEquals(expected,Files.size(original));
            int pos=0;
            while(pos<COUNT){
                var batch=seg.read(pos,512,1<<20);
                assertFalse(batch.isEmpty());
                for(var m:batch){assertEquals(pos,m.offset); assertArrayEquals(payload(pos),m.body); pos++;}
            }
            assertEquals(COUNT,pos);
            out.printf(Locale.ROOT,"%d,%s,%d,%d,%d,%d,%d,%d%n",r,r%2==1?"partial":"crc",
                expected,tail.length,res.messageCount,res.validBytes,elapsed,pos);
            out.flush();
            System.out.println("PROFILE recover r"+r+" verified="+pos);
        }
    }
}
