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
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 连接配置持久化服务
 * 保存/加载 ~/.zk-console/connections.json
 */
@Service
public class ConfigPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(ConfigPersistenceService.class);
    private static final long MAX_CONFIG_FILE_BYTES = 1_000_000;
    private static final long MAX_RECENT_FILE_BYTES = 512_000;
    private static final int MAX_SAVED_CONNECTIONS = 100;
    private static final int MAX_RECENT_NODES = 30;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final File configFile;

    public ConfigPersistenceService() {
        this(Path.of(System.getProperty("user.home"), ".zk-console"));
    }

    public ConfigPersistenceService(Path configDirectory) {
        try {
            Files.createDirectories(configDirectory);
            setPosixPermissions(
                    configDirectory,
                    Set.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE
                    )
            );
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
    public synchronized void save(List<ConnectionConfig> configs) {
        if (configs == null || configs.size() > MAX_SAVED_CONNECTIONS) {
            throw new IllegalArgumentException("连接配置数量超过安全上限");
        }
        try {
            writeAtomically(configFile.toPath(), configs);
            log.info("已保存 {} 条连接配置", configs.size());
        } catch (IOException e) {
            log.error("保存连接配置失败", e);
            throw new UncheckedIOException("保存连接配置失败", e);
        }
    }

    /** 加载连接配置 */
    public synchronized List<ConnectionConfig> load() {
        if (!configFile.exists()) {
            return new ArrayList<>();
        }
        try {
            validateFileSize(configFile.toPath(), MAX_CONFIG_FILE_BYTES, "连接配置文件");
            List<ConnectionConfig> configs = objectMapper.readValue(configFile,
                    new TypeReference<List<ConnectionConfig>>() {});
            if (configs == null || configs.size() > MAX_SAVED_CONNECTIONS) {
                throw new IOException("连接配置数量超过安全上限");
            }
            log.info("已加载 {} 条连接配置", configs.size());
            return configs;
        } catch (IOException e) {
            log.error("加载连接配置失败", e);
            throw new UncheckedIOException("加载连接配置失败", e);
        }
    }

    /** 串行、原子保存最近访问，避免并发请求互相覆盖出不完整 JSON */
    public synchronized void saveRecent(String key, List<RecentNode> nodes) {
        validateRecentNodesForSave(nodes);
        Path target = recentFile(key);
        try {
            writeAtomically(target, nodes);
        } catch (IOException e) {
            log.error("保存最近访问失败: {}", key, e);
            throw new UncheckedIOException("保存最近访问失败", e);
        }
    }

    /** 加载最近访问 */
    public synchronized List<RecentNode> loadRecent(String key) {
        Path path = recentFile(key);
        File file = path.toFile();
        if (!file.exists()) return new ArrayList<>();
        try {
            validateFileSize(path, MAX_RECENT_FILE_BYTES, "最近访问文件");
            List<RecentNode> nodes = objectMapper.readValue(file,
                    new TypeReference<List<RecentNode>>() {});
            validateLoadedRecentNodes(nodes);
            return nodes;
        } catch (IOException e) {
            log.error("加载最近访问失败: {}", key, e);
            throw new UncheckedIOException("加载最近访问失败", e);
        }
    }

    /** 优先加载新键；首次读取旧键时无损迁移到新文件名。 */
    public synchronized List<RecentNode> loadRecent(String key, String legacyKey) {
        Path current = recentFile(key);
        if (Files.exists(current) || legacyKey == null || legacyKey.equals(key)) {
            return loadRecent(key);
        }
        Path legacy = recentFile(legacyKey);
        if (!Files.exists(legacy)) {
            return new ArrayList<>();
        }
        List<RecentNode> nodes = loadRecent(legacyKey);
        saveRecent(key, nodes);
        return nodes;
    }

    private Path recentFile(String key) {
        if (key == null || !key.matches("[a-zA-Z0-9._-]{1,128}")) {
            throw new IllegalArgumentException("最近访问存储键格式不合法");
        }
        return new File(configFile.getParent(), "recent-" + key + ".json").toPath();
    }

    private void validateFileSize(Path path, long maximumBytes, String label) throws IOException {
        if (Files.size(path) > maximumBytes) {
            throw new IOException(label + "超过安全大小上限");
        }
    }

    private void validateLoadedRecentNodes(List<RecentNode> nodes) throws IOException {
        if (nodes == null || nodes.size() > MAX_RECENT_NODES) {
            throw new IOException("最近访问节点数量超过安全上限");
        }
        for (RecentNode node : nodes) {
            if (node == null || node.getName() == null || node.getPath() == null
                    || node.getName().length() > 255 || node.getPath().length() > 1_024) {
                throw new IOException("最近访问节点内容不合法");
            }
        }
    }

    private void validateRecentNodesForSave(List<RecentNode> nodes) {
        if (nodes == null || nodes.size() > MAX_RECENT_NODES) {
            throw new IllegalArgumentException("最近访问节点数量超过安全上限");
        }
        for (RecentNode node : nodes) {
            if (node == null || node.getName() == null || node.getPath() == null
                    || node.getName().length() > 255 || node.getPath().length() > 1_024) {
                throw new IllegalArgumentException("最近访问节点内容不合法");
            }
        }
    }

    private void writeAtomically(Path target, Object value) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), target.getFileName() + "-", ".tmp");
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), value);
            setPosixPermissions(
                    temporary,
                    Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            );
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
            setPosixPermissions(
                    target,
                    Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            );
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException e) {
                log.warn("清理持久化临时文件失败: {}", temporary, e);
            }
        }
    }

    private void setPosixPermissions(Path path, Set<PosixFilePermission> permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException ignored) {
            // Windows 文件系统不支持 POSIX 权限，依赖用户目录 ACL。
        }
    }
}
