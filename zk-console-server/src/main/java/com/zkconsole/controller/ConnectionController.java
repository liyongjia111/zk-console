package com.zkconsole.controller;

import com.zkconsole.model.*;
import com.zkconsole.service.ConfigPersistenceService;
import com.zkconsole.service.ZkConnectionService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 连接管理控制器
 */
@RestController
@RequestMapping("/api/connections")
public class ConnectionController {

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
        // 保存到持久化配置
        saveConfig();
        return ApiResponse.success(vo);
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
        } catch (RuntimeException e) {
            return ApiResponse.success(new ConnectionHealth("NOT_FOUND", false));
        } catch (Exception e) {
            return ApiResponse.success(new ConnectionHealth("ERROR", false));
        }
    }

    /** 保存连接配置 */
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
        String key = resolveRecentKey(connectionId);
        List<RecentNode> nodes = configPersistenceService.loadRecent(key);
        return ApiResponse.success(nodes);
    }

    /** 保存最近访问 */
    @PostMapping("/{connectionId}/recent")
    public ApiResponse<Void> saveRecent(@PathVariable String connectionId,
                                         @RequestBody List<RecentNode> nodes) {
        String key = resolveRecentKey(connectionId);
        configPersistenceService.saveRecent(key, nodes);
        return ApiResponse.success();
    }

    /** 根据连接 ID 解析稳定的文件 key（基于 address_port） */
    private String resolveRecentKey(String connectionId) {
        var conn = zkConnectionService.getConnectionMeta(connectionId);
        if (conn == null) return connectionId;
        // 只保留字母数字、点、横线，其余替换为下划线
        // 例如 10.0.0.1 → 10.0.0.1，fe80::1 → fe80__1
        String safeAddr = conn.getAddress().replaceAll("[^a-zA-Z0-9.\\-]", "_");
        return safeAddr + "_" + conn.getPort();
    }
}
