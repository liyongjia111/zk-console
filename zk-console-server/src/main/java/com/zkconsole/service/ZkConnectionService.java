package com.zkconsole.service;

import com.zkconsole.model.ConnectionVO;
import jakarta.annotation.PreDestroy;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ZooKeeper 连接管理服务
 * 支持多连接池，通过 UUID 标识每个连接
 */
@Service
public class ZkConnectionService {

    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
                    .withZone(ZoneId.systemDefault());

    /** 连接池：connectionId → CuratorFramework */
    private final Map<String, CuratorFramework> connections = new ConcurrentHashMap<>();

    /** 连接元信息池：connectionId → ConnectionVO */
    private final Map<String, ConnectionVO> connectionMetas = new ConcurrentHashMap<>();

    private final int sessionTimeoutMs;
    private final int connectionTimeoutMs;
    private final int maxConnections;
    private final AtomicInteger activeConnectionCount = new AtomicInteger();

    public ZkConnectionService(
            @Value("${zookeeper.default.session-timeout-ms:60000}") int sessionTimeoutMs,
            @Value("${zookeeper.default.connection-timeout-ms:15000}") int connectionTimeoutMs,
            @Value("${zookeeper.max-connections:20}") int maxConnections
    ) {
        this.sessionTimeoutMs = validateTimeout(
                "默认会话超时",
                sessionTimeoutMs,
                2_000,
                300_000
        );
        this.connectionTimeoutMs = validateTimeout(
                "默认连接超时",
                connectionTimeoutMs,
                1_000,
                60_000
        );
        if (maxConnections < 1 || maxConnections > 100) {
            throw new IllegalArgumentException("最大连接数必须在 1 到 100 之间");
        }
        this.maxConnections = maxConnections;
    }

    /**
     * 连接到 ZooKeeper
     *
     * @param address             ZK 地址
     * @param port                ZK 端口
     * @param name                连接别名
     * @param connectionTimeoutMs 连接超时 (ms)，null 则用默认值
     * @param sessionTimeoutMs    会话超时 (ms)，null 则用默认值
     * @return 连接信息
     */
    public ConnectionVO connect(String address, int port, String name,
                                 Integer connectionTimeoutMs, Integer sessionTimeoutMs) {
        String normalizedAddress = validateAddress(address);
        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("ZooKeeper 端口必须在 1 到 65535 之间");
        }
        String normalizedName = validateName(name);
        int connTimeout = validateTimeout(
                "连接超时",
                connectionTimeoutMs != null ? connectionTimeoutMs : this.connectionTimeoutMs,
                1_000,
                60_000
        );
        int sessTimeout = validateTimeout(
                "会话超时",
                sessionTimeoutMs != null ? sessionTimeoutMs : this.sessionTimeoutMs,
                2_000,
                300_000
        );
        reserveConnectionSlot();

        String connectionId = UUID.randomUUID().toString();
        String connectString = toConnectString(normalizedAddress, port);
        String connectedAt = ISO_FORMATTER.format(Instant.now());
        CuratorFramework curator = null;
        boolean registered = false;

        try {
            curator = CuratorFrameworkFactory.builder()
                    .connectString(connectString)
                    .sessionTimeoutMs(sessTimeout)
                    .connectionTimeoutMs(connTimeout)
                    .retryPolicy(new ExponentialBackoffRetry(1000, 3))
                    .build();
            curator.start();
            if (!curator.blockUntilConnected(connTimeout, TimeUnit.MILLISECONDS)) {
                throw new RuntimeException("连接 ZooKeeper 超时");
            }

            ConnectionVO vo = ConnectionVO.builder()
                    .connectionId(connectionId)
                    .address(normalizedAddress)
                    .port(port)
                    .name(normalizedName != null ? normalizedName : connectString)
                    .status("CONNECTED")
                    .connectedAt(connectedAt)
                    .build();

            connections.put(connectionId, curator);
            connectionMetas.put(connectionId, vo);
            registered = true;
            return vo;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("连接 ZooKeeper 被中断", e);
        } finally {
            if (!registered) {
                connections.remove(connectionId);
                connectionMetas.remove(connectionId);
                try {
                    if (curator != null) {
                        curator.close();
                    }
                } catch (RuntimeException ignored) {
                    // 保留原始连接异常
                } finally {
                    activeConnectionCount.decrementAndGet();
                }
            }
        }
    }

    /**
     * 断开 ZooKeeper 连接
     *
     * @param connectionId 连接 ID
     */
    public void disconnect(String connectionId) {
        CuratorFramework curator = connections.remove(connectionId);
        connectionMetas.remove(connectionId);
        if (curator != null) {
            try {
                curator.close();
            } finally {
                activeConnectionCount.decrementAndGet();
            }
        }
    }

    /** 应用退出时主动释放所有 ZooKeeper 会话和后台线程。 */
    @PreDestroy
    public void closeAll() {
        for (CuratorFramework curator : connections.values()) {
            try {
                curator.close();
            } catch (RuntimeException ignored) {
                // 关闭阶段继续释放其余连接
            }
        }
        connections.clear();
        connectionMetas.clear();
        activeConnectionCount.set(0);
    }

    /**
     * 获取所有连接
     *
     * @return 连接列表
     */
    public List<ConnectionVO> listAll() {
        List<ConnectionVO> result = new ArrayList<>();
        for (Map.Entry<String, CuratorFramework> entry : connections.entrySet()) {
            String id = entry.getKey();
            CuratorFramework curator = entry.getValue();
            ConnectionVO meta = connectionMetas.get(id);
            if (meta != null) {
                // 更新实时状态
                String status = curator.getState().name();
                meta.setStatus(status);
                result.add(meta);
            }
        }
        return result;
    }

    /**
     * 获取指定连接的 CuratorFramework 实例
     *
     * @param connectionId 连接 ID
     * @return CuratorFramework 实例，不存在返回 null
     */
    public CuratorFramework getConnection(String connectionId) {
        CuratorFramework curator = connections.get(connectionId);
        if (curator == null) {
            throw new NoSuchElementException("连接不存在");
        }
        return curator;
    }

    /**
     * 获取连接元信息
     */
    public ConnectionVO getConnectionMeta(String connectionId) {
        return connectionMetas.get(connectionId);
    }

    private void reserveConnectionSlot() {
        while (true) {
            int current = activeConnectionCount.get();
            if (current >= maxConnections) {
                throw new IllegalStateException("连接数已达到安全上限: " + maxConnections);
            }
            if (activeConnectionCount.compareAndSet(current, current + 1)) {
                return;
            }
        }
    }

    private static int validateTimeout(String label, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    label + "必须在 " + minimum + " 到 " + maximum + " 毫秒之间"
            );
        }
        return value;
    }

    private static String validateAddress(String address) {
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("ZooKeeper 地址不能为空");
        }
        String normalized = address.trim();
        if (normalized.length() > 255) {
            throw new IllegalArgumentException("ZooKeeper 地址长度不能超过 255");
        }
        if (normalized.indexOf(',') >= 0
                || normalized.indexOf('/') >= 0
                || normalized.indexOf('\\') >= 0
                || normalized.chars().anyMatch(Character::isWhitespace)
                || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("ZooKeeper 地址格式不合法");
        }
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("ZooKeeper 地址不能为空");
        }
        return normalized;
    }

    private static String validateName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String normalized = name.trim();
        if (normalized.length() > 100 || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("连接名称长度不能超过 100 且不能包含控制字符");
        }
        return normalized;
    }

    private static String toConnectString(String address, int port) {
        return address.indexOf(':') >= 0
                ? "[" + address + "]:" + port
                : address + ":" + port;
    }
}
