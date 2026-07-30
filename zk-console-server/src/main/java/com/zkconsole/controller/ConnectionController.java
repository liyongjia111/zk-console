package com.zkconsole.controller;

import com.zkconsole.model.*;
import com.zkconsole.service.ConfigPersistenceService;
import com.zkconsole.service.ZkConnectionService;
import org.apache.zookeeper.common.PathUtils;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * 连接管理控制器
 */
@RestController
@RequestMapping("/api/connections")
public class ConnectionController {

    private static final int MAX_RECENT_NODES = 30;

    private final ZkConnectionService zkConnectionService;
    private final ConfigPersistenceService configPersistenceService;

    public ConnectionController(ZkConnectionService zkConnectionService,
                                ConfigPersistenceService configPersistenceService) {
        this.zkConnectionService = zkConnectionService;
        this.configPersistenceService = configPersistenceService;
    }

    /** 连接到 ZooKeeper，同时持久化配置 */
    @PostMapping
    public ApiResponse<ConnectionVO> connect(@RequestBody ConnectRequest request) {
        ConnectionVO vo = zkConnectionService.connect(
                request.getAddress(),
                request.getPort(),
                request.getName(),
                request.getConnectionTimeoutMs(),
                request.getSessionTimeoutMs()
        );
        try {
            // 连接和配置持久化保持一致；落盘失败时不得遗留前端不可见的连接。
            saveConfig();
            return ApiResponse.success(vo);
        } catch (RuntimeException persistenceError) {
            try {
                zkConnectionService.disconnect(vo.getConnectionId());
            } catch (RuntimeException closeError) {
                persistenceError.addSuppressed(closeError);
            }
            throw persistenceError;
        }
    }

    /** 断开 ZooKeeper 连接（不清理持久化配置） */
    @DeleteMapping("/{connectionId}")
    public ApiResponse<Void> disconnect(@PathVariable String connectionId) {
        zkConnectionService.disconnect(connectionId);
        return ApiResponse.success();
    }

    /** 获取所有活跃连接 */
    @GetMapping
    public ApiResponse<List<ConnectionVO>> listConnections() {
        List<ConnectionVO> connections = zkConnectionService.listAll();
        return ApiResponse.success(connections);
    }

    /** 加载已保存的连接配置 */
    @GetMapping("/config")
    public ApiResponse<List<ConnectionConfig>> loadConfig() {
        List<ConnectionConfig> configs = configPersistenceService.load();
        return ApiResponse.success(configs);
    }

    /** 检查连接健康状态 */
    @GetMapping("/{connectionId}/health")
    public ApiResponse<ConnectionHealth> health(@PathVariable String connectionId) {
        try {
            var curator = zkConnectionService.getConnection(connectionId);
            var state = curator.getState();
            boolean alive = curator.getZookeeperClient().isConnected();
            return ApiResponse.success(new ConnectionHealth(state.name(), alive));
        } catch (NoSuchElementException e) {
            return ApiResponse.success(new ConnectionHealth("NOT_FOUND", false));
        } catch (Exception e) {
            return ApiResponse.success(new ConnectionHealth("ERROR", false));
        }
    }

    /** 保存连接配置（按 address+port+name 去重） */
    @PostMapping("/config")
    public ApiResponse<Void> saveConfig() {
        List<ConnectionVO> connections = zkConnectionService.listAll();
        List<ConnectionConfig> configs = connections.stream()
                .map(c -> ConnectionConfig.builder()
                        .address(c.getAddress())
                        .port(c.getPort())
                        .name(c.getName())
                        .build())
                .distinct()
                .toList();
        configPersistenceService.save(configs);
        return ApiResponse.success();
    }

    /** 加载最近访问 */
    @GetMapping("/{connectionId}/recent")
    public ApiResponse<List<RecentNode>> loadRecent(@PathVariable String connectionId) {
        ConnectionVO connection = requireConnectionMeta(connectionId);
        List<RecentNode> nodes = configPersistenceService.loadRecent(
                resolveRecentKey(connection),
                resolveLegacyRecentKey(connection)
        );
        return ApiResponse.success(nodes);
    }

    /** 保存最近访问 */
    @PostMapping("/{connectionId}/recent")
    public ApiResponse<Void> saveRecent(@PathVariable String connectionId,
                                         @RequestBody List<RecentNode> nodes) {
        ConnectionVO connection = requireConnectionMeta(connectionId);
        validateRecentNodes(nodes);
        String key = resolveRecentKey(connection);
        configPersistenceService.saveRecent(key, nodes);
        return ApiResponse.success();
    }

    /** 使用无碰撞的固定长度摘要作为文件键，避免地址清洗后相互覆盖。 */
    private String resolveRecentKey(ConnectionVO connection) {
        String source = connection.getAddress() + "\0" + connection.getPort();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(source.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 Java 运行时不支持 SHA-256", e);
        }
    }

    /** 兼容旧版本 address_port 文件名，读取后由持久化服务迁移。 */
    private String resolveLegacyRecentKey(ConnectionVO connection) {
        String safeAddr = connection.getAddress().replaceAll("[^a-zA-Z0-9.\\-]", "_");
        return safeAddr + "_" + connection.getPort();
    }

    private ConnectionVO requireConnectionMeta(String connectionId) {
        var conn = zkConnectionService.getConnectionMeta(connectionId);
        if (conn == null) {
            throw new NoSuchElementException("连接不存在");
        }
        return conn;
    }

    private void validateRecentNodes(List<RecentNode> nodes) {
        if (nodes == null || nodes.size() > MAX_RECENT_NODES) {
            throw new IllegalArgumentException(
                    "最近访问节点数量不能超过 " + MAX_RECENT_NODES
            );
        }
        for (RecentNode node : nodes) {
            if (node == null || node.getName() == null || node.getPath() == null) {
                throw new IllegalArgumentException("最近访问节点不能为空");
            }
            if (node.getName().length() > 255 || node.getPath().length() > 1_024) {
                throw new IllegalArgumentException("最近访问节点名称或路径过长");
            }
            PathUtils.validatePath(node.getPath());
        }
    }
}
