package com.minimq.broker;

import com.minimq.broker.http.ApiHandler;
import com.minimq.common.constant.MQConstants;
import com.minimq.core.MiniMQBroker;
import com.minimq.core.config.BrokerConfig;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Broker 进程入口：启动 HTTP 服务（虚拟线程处理请求）+ 消息内核。
 * <p>
 * 启动参数示例：--port=18700 --dataDir=./data/broker --flushMode=ASYNC
 */
public class BrokerServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BrokerServer.class);

    private final BrokerConfig config;
    private final MiniMQBroker broker;
    private final HttpServer httpServer;
    private final ExecutorService executor;
    private final CountDownLatch closeLatch = new CountDownLatch(1);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final BookingStream stream;
    public BrokerServer(BrokerConfig config) throws IOException {
        this(config,BookingStream.Settings.environment());
    }
    public BrokerServer(BrokerConfig config, BookingStream.Settings settings) throws IOException {
        this.config = config;
        this.broker = new MiniMQBroker(config);
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.httpServer = HttpServer.create(new InetSocketAddress(config.httpPort), 256);
        this.httpServer.createContext(MQConstants.API_V1, new ApiHandler(broker));
        this.httpServer.setExecutor(executor);
        stream=settings==null?null:new BookingStream(settings,Path.of(config.dataDir),httpServer);
    }

    public void start() {
        httpServer.start();
        if(stream!=null)stream.start();
        log.info("MiniMQ HTTP 服务已启动: http://127.0.0.1:{}{}", port(), MQConstants.API_V1);
    }

    public int port() {
        return httpServer.getAddress().getPort();
    }

    public BrokerConfig config() {
        return config;
    }

    public MiniMQBroker broker() {
        return broker;
    }

    public void awaitTermination() throws InterruptedException {
        closeLatch.await();
    }

    public static void main(String[] args) throws Exception {
        BrokerConfig config = BrokerConfig.load(args);
        BrokerServer server = new BrokerServer(config);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "minimq-shutdown"));
        server.start();
        printBanner(server);
        server.awaitTermination();
    }

    private static void printBanner(BrokerServer server) {
        String line = "=".repeat(72);
        System.out.println(line);
        System.out.println(" MiniMQ Broker v" + MiniMQBroker.VERSION + "  (自研单机消息队列)");
        System.out.println(" HTTP     : http://127.0.0.1:" + server.port() + MQConstants.API_V1);
        System.out.println(" DataDir  : " + Path.of(server.config().dataDir).toAbsolutePath());
        System.out.println(" FlushMode: " + server.config().flushMode + " (interval="
                + server.config().flushIntervalMs + "ms)");
        System.out.println(" Retry    : maxRetryTimes=" + server.config().maxRetryTimes
                + ", baseDelay=" + server.config().retryBaseDelayMs + "ms");
        System.out.println(" Topics   : " + server.broker().listTopics().stream()
                .map(t -> t.topic + "(" + t.queueCount + "q)").toList());
        System.out.println(line);
        System.out.println(" 按 Ctrl+C 停止");
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        log.info("Broker 正在停止...");
        try {
            if(stream!=null)stream.close();
            httpServer.stop(1);
        } catch (Exception e) {
            log.warn("停止 HTTP 服务异常", e);
        }
        executor.shutdownNow();
        broker.close();
        closeLatch.countDown();
        log.info("Broker 已停止");
    }
}
