package com.zkconsole.service;

import com.zkconsole.model.ConnectionVO;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

    @Value("${zookeeper.default.session-timeout-ms:60000}")
    private int sessionTimeoutMs;

    @Value("${zookeeper.default.connection-timeout-ms:15000}")
    private int connectionTimeoutMs;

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
        String connectionId = UUID.randomUUID().toString();
        String connectString = address + ":" + port;
        String connectedAt = ISO_FORMATTER.format(Instant.now());

        int connTimeout = connectionTimeoutMs != null ? connectionTimeoutMs : this.connectionTimeoutMs;
        int sessTimeout = sessionTimeoutMs != null ? sessionTimeoutMs : this.sessionTimeoutMs;

        CuratorFramework curator = CuratorFrameworkFactory.builder()
                .connectString(connectString)
                .sessionTimeoutMs(sessTimeout)
                .connectionTimeoutMs(connTimeout)
                .retryPolicy(new ExponentialBackoffRetry(1000, 3))
                .build();

        curator.start();
        // 阻塞直到连接建立，带超时
        try {
            if (!curator.blockUntilConnected(connTimeout, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                curator.close();
                throw new RuntimeException("连接 ZK 超时: " + connectString);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            curator.close();
            throw new RuntimeException("连接 ZK 被中断: " + connectString, e);
        } catch (Exception e) {
            curator.close();
            throw new RuntimeException("连接 ZK 失败: " + connectString, e);
        }

        connections.put(connectionId, curator);

        ConnectionVO vo = ConnectionVO.builder()
                .connectionId(connectionId)
                .address(address)
                .port(port)
                .name(name != null ? name : connectString)
                .status("CONNECTED")
                .connectedAt(connectedAt)
                .build();

        connectionMetas.put(connectionId, vo);
        return vo;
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
            curator.close();
        }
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
            throw new RuntimeException("连接不存在: " + connectionId);
        }
        return curator;
    }

    /**
     * 获取连接元信息
     */
    public ConnectionVO getConnectionMeta(String connectionId) {
        return connectionMetas.get(connectionId);
    }
}
