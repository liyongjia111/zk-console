package com.zkconsole.controller;

import com.zkconsole.model.ConnectionVO;
import com.zkconsole.model.ConnectRequest;
import com.zkconsole.model.RecentNode;
import com.zkconsole.model.ConnectionConfig;
import com.zkconsole.service.ConfigPersistenceService;
import com.zkconsole.service.ZkConnectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionControllerTest {

    @TempDir
    Path configDirectory;

    private StubConnectionService connectionService;
    private ConnectionController controller;

    @BeforeEach
    void setUp() {
        connectionService = new StubConnectionService();
        controller = new ConnectionController(
                connectionService,
                new ConfigPersistenceService(configDirectory)
        );
    }

    @Test
    void 不存在的连接不得创建最近访问文件() {
        assertThrows(
                NoSuchElementException.class,
                () -> controller.saveRecent("missing", List.of())
        );
        assertDirectoryEmpty();
    }

    @Test
    void 最近访问数量必须受服务端上限约束() {
        connectionService.add("conn", connection("127.0.0.1"));
        List<RecentNode> nodes = java.util.stream.IntStream.range(0, 31)
                .mapToObj(index -> new RecentNode("node-" + index, "/node-" + index))
                .toList();

        assertThrows(
                IllegalArgumentException.class,
                () -> controller.saveRecent("conn", nodes)
        );
        assertDirectoryEmpty();
    }

    @Test
    void 旧文件名会碰撞的地址应生成不同摘要键() throws Exception {
        connectionService.add("ipv6", connection("fe80::1"));
        connectionService.add("host", connection("fe80__1"));

        controller.saveRecent("ipv6", List.of());
        controller.saveRecent("host", List.of());

        try (var files = Files.list(configDirectory)) {
            List<String> names = files.map(path -> path.getFileName().toString()).sorted().toList();
            assertEquals(2, names.size());
            assertTrue(names.stream().allMatch(
                    name -> name.matches("recent-[a-f0-9]{64}\\.json")
            ));
        }
    }

    @Test
    void 连接配置落盘失败时应回滚新建连接() {
        connectionService.connectResult = ConnectionVO.builder()
                .connectionId("new-connection")
                .address("127.0.0.1")
                .port(2181)
                .name("本地")
                .status("CONNECTED")
                .build();
        ConfigPersistenceService failingPersistence = new ConfigPersistenceService(configDirectory) {
            @Override
            public synchronized void save(List<ConnectionConfig> configs) {
                throw new UncheckedIOException("模拟落盘失败", new IOException("磁盘不可写"));
            }
        };
        controller = new ConnectionController(connectionService, failingPersistence);
        ConnectRequest request = ConnectRequest.builder()
                .address("127.0.0.1")
                .port(2181)
                .name("本地")
                .build();

        assertThrows(UncheckedIOException.class, () -> controller.connect(request));
        assertEquals("new-connection", connectionService.disconnectedId);
    }

    private ConnectionVO connection(String address) {
        return ConnectionVO.builder()
                .connectionId("conn")
                .address(address)
                .port(2181)
                .name(address)
                .status("CONNECTED")
                .build();
    }

    private void assertDirectoryEmpty() {
        try (var files = Files.list(configDirectory)) {
            assertEquals(0, files.count());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static class StubConnectionService extends ZkConnectionService {
        private final Map<String, ConnectionVO> connections = new HashMap<>();
        private ConnectionVO connectResult;
        private String disconnectedId;

        StubConnectionService() {
            super(60_000, 15_000, 20);
        }

        void add(String id, ConnectionVO connection) {
            connections.put(id, connection);
        }

        @Override
        public ConnectionVO connect(
                String address,
                int port,
                String name,
                Integer connectionTimeoutMs,
                Integer sessionTimeoutMs
        ) {
            return connectResult;
        }

        @Override
        public void disconnect(String connectionId) {
            disconnectedId = connectionId;
        }

        @Override
        public ConnectionVO getConnectionMeta(String connectionId) {
            return connections.get(connectionId);
        }
    }
}
