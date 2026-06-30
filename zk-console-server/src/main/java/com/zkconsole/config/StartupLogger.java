package com.zkconsole.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.File;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 启动环境信息输出
 */
@Component
public class StartupLogger {

    private static final Logger log = LoggerFactory.getLogger(StartupLogger.class);

    @Value("${server.port:2188}")
    private int port;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        String host = "unknown";
        String localIp = "";
        try { host = InetAddress.getLocalHost().getHostName(); } catch (Exception ignored) {}

        // 获取本机非回环 IPv4 地址
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (iface.isLoopback() || !iface.isUp()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof java.net.Inet4Address) {
                        localIp = addr.getHostAddress();
                        break;
                    }
                }
                if (!localIp.isEmpty()) break;
            }
        } catch (Exception ignored) {}

        log.info("========================================");
        log.info("  ZooKeeper 管控台 已启动");
        log.info("  访问地址: http://localhost:{}", port);
        if (!localIp.isEmpty()) {
            log.info("  局域网址: http://{}:{}", localIp, port);
        }
        log.info("  主机: {}", host);
        log.info("  Java: {} ({})", System.getProperty("java.version"), System.getProperty("java.vendor"));
        log.info("  OS:   {} {} ({})", System.getProperty("os.name"), System.getProperty("os.version"), System.getProperty("os.arch"));
        log.info("  工作目录: {}", new File("").getAbsolutePath());
        log.info("  日志目录: {}", new File("logs").getAbsolutePath());
        log.info("  配置文件: {}", new File(System.getProperty("user.home"), ".zk-console").getAbsolutePath());
        log.info("========================================");
    }
}
