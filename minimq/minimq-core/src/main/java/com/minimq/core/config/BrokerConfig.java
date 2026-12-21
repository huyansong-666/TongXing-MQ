package com.minimq.core.config;

/**
 * Broker 配置。支持命令行参数覆盖：--port=18700 --dataDir=./data/broker ...
 */
public class BrokerConfig {

    /** 数据目录 */
    public String dataDir = "./data/broker";
    /** HTTP 端口 */
    public int httpPort = 18700;

    /** 单个日志段文件大小上限 */
    public long maxSegmentBytes = 64L * 1024 * 1024;
    /** 稀疏索引写入间隔：每写入 N 字节消息落一条索引 */
    public int indexIntervalBytes = 4096;
    /** 刷盘模式：ASYNC / SYNC */
    public String flushMode = "ASYNC";
    /** 异步刷盘间隔 */
    public long flushIntervalMs = 500;

    /** 自动创建 Topic 时的默认队列数 */
    public int defaultQueueCount = 4;
    /** 默认消息保留时长（小时） */
    public int defaultRetentionHours = 168;

    /** 消费失败最大重试次数，超过进死信队列 */
    public int maxRetryTimes = 3;
    /** 重试退避基础时间（毫秒），指数退避 */
    public long retryBaseDelayMs = 5000;
    /** 单条消息最大延迟（毫秒） */
    public long maxDelayMs = 24L * 3600 * 1000;
    /** 自动创建 Topic */
    public boolean autoCreateTopic = true;

    /** 过期文件清理间隔 */
    public long cleanupIntervalMs = 60_000;
    /** 长轮询最大挂起时间（服务端保护） */
    public long longPollMaxMs = 10_000;

    public static BrokerConfig load(String[] args) {
        BrokerConfig config = new BrokerConfig();
        if (args == null) {
            return config;
        }
        for (String arg : args) {
            if (arg == null || !arg.startsWith("--")) {
                continue;
            }
            String[] kv = arg.substring(2).split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            String key = kv[0].trim();
            String value = kv[1].trim();
            try {
                switch (key) {
                    case "port", "httpPort" -> config.httpPort = Integer.parseInt(value);
                    case "dataDir" -> config.dataDir = value;
                    case "flushMode" -> config.flushMode = value;
                    case "maxSegmentBytes" -> config.maxSegmentBytes = Long.parseLong(value);
                    case "indexIntervalBytes" -> config.indexIntervalBytes = Integer.parseInt(value);
                    case "defaultQueueCount" -> config.defaultQueueCount = Integer.parseInt(value);
                    case "defaultRetentionHours" -> config.defaultRetentionHours = Integer.parseInt(value);
                    case "maxRetryTimes" -> config.maxRetryTimes = Integer.parseInt(value);
                    case "retryBaseDelayMs" -> config.retryBaseDelayMs = Long.parseLong(value);
                    case "maxDelayMs" -> config.maxDelayMs = Long.parseLong(value);
                    case "autoCreateTopic" -> config.autoCreateTopic = Boolean.parseBoolean(value);
                    case "cleanupIntervalMs" -> config.cleanupIntervalMs = Long.parseLong(value);
                    case "longPollMaxMs" -> config.longPollMaxMs = Long.parseLong(value);
                    default -> System.err.println("[MiniMQ] 未知配置项: " + key);
                }
            } catch (NumberFormatException e) {
                System.err.println("[MiniMQ] 配置项格式错误: " + arg);
            }
        }
        return config;
    }

    public boolean syncFlush() {
        return "SYNC".equalsIgnoreCase(flushMode);
    }
}
