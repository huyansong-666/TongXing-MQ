package com.tongji;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用入口。
 *
 * <p>{@code @EnableScheduling} 原来放在计数模块的一个配置类上（那是个只为装配
 * 消息中间件客户端而存在的类）。消息中间件换成 MiniMQ 后，
 * 计数聚合的 {@code @Scheduled flush} 仍依赖调度器，所以把开关上提到启动类，
 * 避免"删了一个配置类，计数刷写静默失效"。</p>
 */
@SpringBootApplication
@EnableScheduling
public class ZhiGuangApplication {

    public static void main(String[] args) {
        SpringApplication.run(ZhiGuangApplication.class, args);
    }
}

