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
        String home = System.getProperty("user.home");
        File dir = new File(home, ".zk-console");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        this.configFile = new File(dir, "connections.json");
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

    /** 保存最近访问 */
    public void saveRecent(String key, List<RecentNode> nodes) {
        File file = new File(configFile.getParent(), "recent-" + key + ".json");
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(file, nodes);
        } catch (IOException e) {
            log.error("保存最近访问失败: {}", key, e);
        }
    }

    /** 加载最近访问 */
    public List<RecentNode> loadRecent(String key) {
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
