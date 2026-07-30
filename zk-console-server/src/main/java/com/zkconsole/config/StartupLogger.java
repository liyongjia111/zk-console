package com.zkconsole.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.File;

/**
 * 启动环境信息输出
 */
@Component
public class StartupLogger {

    private static final Logger log = LoggerFactory.getLogger(StartupLogger.class);

    @Value("${server.port:2188}")
    private int port;

    @Value("${server.address:127.0.0.1}")
    private String address;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        log.info("========================================");
        log.info("  ZooKeeper 管控台 已启动");
        log.info("  访问地址: http://{}:{}", address, port);
        log.info("  Java: {} ({})", System.getProperty("java.version"), System.getProperty("java.vendor"));
        log.info("  OS:   {} {} ({})", System.getProperty("os.name"), System.getProperty("os.version"), System.getProperty("os.arch"));
        log.info("  工作目录: {}", new File("").getAbsolutePath());
        log.info("  日志目录: {}", new File("logs").getAbsolutePath());
        log.info("  配置文件: {}", new File(System.getProperty("user.home"), ".zk-console").getAbsolutePath());
        log.info("========================================");
    }
}
