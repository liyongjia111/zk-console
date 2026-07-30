package com.zkconsole.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zkconsole.model.ConnectionConfig;
import com.zkconsole.model.RecentNode;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 连接配置持久化服务
 * 保存/加载 ~/.zk-console/connections.json
 */
@Service
public class ConfigPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(ConfigPersistenceService.class);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final File configFile;

    public ConfigPersistenceService() {
        this(Path.of(System.getProperty("user.home"), ".zk-console"));
    }

    ConfigPersistenceService(Path configDirectory) {
        try {
            Files.createDirectories(configDirectory);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建连接配置目录: " + configDirectory, e);
        }
        this.configFile = configDirectory.resolve("connections.json").toFile();
    }

    @PostConstruct
    public void init() {
        log.info("连接配置目录: {}", configFile.getParent());
    }

    /** 保存连接配置 */
    public void save(List<ConnectionConfig> configs) {
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(configFile, configs);
            log.info("已保存 {} 条连接配置", configs.size());
        } catch (IOException e) {
            log.error("保存连接配置失败", e);
        }
    }

    /** 加载连接配置 */
    public List<ConnectionConfig> load() {
        if (!configFile.exists()) {
            return new ArrayList<>();
        }
        try {
            List<ConnectionConfig> configs = objectMapper.readValue(configFile,
                    new TypeReference<List<ConnectionConfig>>() {});
            log.info("已加载 {} 条连接配置", configs.size());
            return configs;
        } catch (IOException e) {
            log.error("加载连接配置失败", e);
            return new ArrayList<>();
        }
    }

    /** 串行、原子保存最近访问，避免并发请求互相覆盖出不完整 JSON */
    public synchronized void saveRecent(String key, List<RecentNode> nodes) {
        Path target = new File(configFile.getParent(), "recent-" + key + ".json").toPath();
        Path temporary = null;
        try {
            temporary = Files.createTempFile(target.getParent(), target.getFileName() + "-", ".tmp");
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), nodes);
            try {
                Files.move(
                        temporary,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING
                );
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("保存最近访问失败: {}", key, e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException e) {
                    log.warn("清理最近访问临时文件失败: {}", temporary, e);
                }
            }
        }
    }

    /** 加载最近访问 */
    public synchronized List<RecentNode> loadRecent(String key) {
        File file = new File(configFile.getParent(), "recent-" + key + ".json");
        if (!file.exists()) return new ArrayList<>();
        try {
            return objectMapper.readValue(file,
                    new TypeReference<List<RecentNode>>() {});
        } catch (IOException e) {
            log.error("加载最近访问失败: {}", key, e);
            return new ArrayList<>();
        }
    }
}
