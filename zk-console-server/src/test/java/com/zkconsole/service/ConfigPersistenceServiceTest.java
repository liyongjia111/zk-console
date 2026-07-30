package com.zkconsole.service;

import com.zkconsole.model.RecentNode;
import com.zkconsole.model.ConnectionConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigPersistenceServiceTest {

    @TempDir
    Path configDirectory;

    @Test
    void 最近访问应通过临时文件原子替换且不残留临时文件() throws Exception {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        List<RecentNode> expected = List.of(
                new RecentNode("alpha", "/alpha"),
                new RecentNode("beta", "/beta")
        );

        service.saveRecent("127.0.0.1_2181", expected);

        assertEquals(expected, service.loadRecent("127.0.0.1_2181"));
        try (var files = Files.list(configDirectory)) {
            assertEquals(
                    List.of("recent-127.0.0.1_2181.json"),
                    files.map(path -> path.getFileName().toString()).sorted().toList()
            );
        }
    }

    @Test
    void 同一持久化服务的并发保存结果应始终是完整列表() throws Exception {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        List<RecentNode> first = createRecentNodes("first");
        List<RecentNode> second = createRecentNodes("second");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<?> firstSave = executor.submit(() -> saveAfterStart(service, start, first));
            Future<?> secondSave = executor.submit(() -> saveAfterStart(service, start, second));
            start.countDown();
            firstSave.get();
            secondSave.get();
        } finally {
            executor.shutdownNow();
        }

        List<RecentNode> actual = service.loadRecent("shared");
        assertTrue(
                actual.equals(first) || actual.equals(second),
                "并发保存后必须得到任一完整快照"
        );
    }

    @Test
    void 连接配置也应通过原子文件保存() throws Exception {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        List<ConnectionConfig> expected = List.of(
                new ConnectionConfig("127.0.0.1", 2181, "本地")
        );

        service.save(expected);

        assertEquals(expected, service.load());
        try (var files = Files.list(configDirectory)) {
            assertEquals(
                    List.of("connections.json"),
                    files.map(path -> path.getFileName().toString()).sorted().toList()
            );
        }
    }

    @Test
    void 新摘要键不存在时应迁移旧版最近访问文件() {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        List<RecentNode> expected = List.of(new RecentNode("node", "/node"));
        String newKey = "a".repeat(64);

        service.saveRecent("127.0.0.1_2181", expected);
        List<RecentNode> migrated = service.loadRecent(newKey, "127.0.0.1_2181");

        assertAll(
                () -> assertEquals(expected, migrated),
                () -> assertEquals(expected, service.loadRecent(newKey))
        );
    }

    @Test
    void 超大连接配置文件应在反序列化前拒绝() throws Exception {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        Files.writeString(configDirectory.resolve("connections.json"), " ".repeat(1_000_001));

        assertThrows(UncheckedIOException.class, service::load);
    }

    @Test
    void 最近访问保存数量应受持久化层上限约束() {
        ConfigPersistenceService service = new ConfigPersistenceService(configDirectory);
        List<RecentNode> oversized = IntStream.range(0, 31)
                .mapToObj(index -> new RecentNode("node-" + index, "/node-" + index))
                .toList();

        assertThrows(
                IllegalArgumentException.class,
                () -> service.saveRecent("oversized", oversized)
        );
    }

    private List<RecentNode> createRecentNodes(String prefix) {
        return IntStream.range(0, 30)
                .mapToObj(index -> new RecentNode(prefix + index, "/" + prefix + index))
                .toList();
    }

    private void saveAfterStart(
            ConfigPersistenceService service,
            CountDownLatch start,
            List<RecentNode> nodes
    ) {
        try {
            start.await();
            service.saveRecent("shared", nodes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
