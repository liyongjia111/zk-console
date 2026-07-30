package com.zkconsole.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.zkconsole.service.ConfigPersistenceService;
import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.address=127.0.0.1",
                "zookeeper.default.connection-timeout-ms=5000",
                "zookeeper.default.session-timeout-ms=10000"
        }
)
@Import(ZkHttpIntegrationTest.TestConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ZkHttpIntegrationTest {

    @LocalServerPort
    private int serverPort;

    @Autowired
    private TestRestTemplate restTemplate;

    private TestingServer testingServer;

    @BeforeAll
    void 启动嵌入式ZooKeeper() throws Exception {
        testingServer = new TestingServer(true);
    }

    @AfterAll
    void 关闭嵌入式ZooKeeper() throws IOException {
        if (testingServer != null) {
            testingServer.close();
        }
    }

    @Test
    void 应通过真实HTTP完成连接分页搜索数据更新和删除() {
        String connectionId = connect();
        try {
            createNode(connectionId, "/", "integration-test", "root");
            for (String name : List.of("zulu", "Bravo", "B", "b", "binary", "alpha")) {
                createNode(connectionId, "/integration-test", name, "data-" + name);
            }

            JsonNode firstPage = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .queryParam("path", "/integration-test")
                            .queryParam("limit", 3),
                    null
            );
            assertTrue(firstPage.path("success").asBoolean());
            assertEquals(6, firstPage.path("data").path("total").asInt());
            assertEquals(List.of("alpha", "b", "B"), nodeNames(firstPage));
            assertTrue(firstPage.path("data").path("hasMore").asBoolean());
            assertEquals("B", firstPage.path("data").path("nextCursor").asText());

            JsonNode secondPage = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .queryParam("path", "/integration-test")
                            .queryParam("limit", 10)
                            .queryParam("after", "B"),
                    null
            );
            assertEquals(List.of("binary", "Bravo", "zulu"), nodeNames(secondPage));
            assertFalse(secondPage.path("data").path("hasMore").asBoolean());

            JsonNode search = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .path("/search")
                            .queryParam("path", "/integration-test")
                            .queryParam("q", "bravo")
                            .queryParam("maxDepth", 2)
                            .queryParam("maxResults", 10),
                    null
            );
            assertEquals("Bravo", search.path("data").get(0).path("name").asText());

            JsonNode metadata = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .path("/metadata")
                            .queryParam("path", "/integration-test/Bravo"),
                    null
            );
            assertEquals("Bravo", metadata.path("data").path("name").asText());
            assertEquals("/integration-test/Bravo", metadata.path("data").path("path").asText());

            exchange(
                    HttpMethod.PUT,
                    nodesUrl(connectionId)
                            .path("/data")
                            .queryParam("path", "/integration-test/binary"),
                    Map.of("data", "AP8B", "format", "base64")
            );
            JsonNode binaryData = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .path("/data")
                            .queryParam("path", "/integration-test/binary"),
                    null
            );
            assertEquals("base64", binaryData.path("data").path("format").asText());
            assertEquals("AP8B", binaryData.path("data").path("data").asText());

            exchange(
                    HttpMethod.DELETE,
                    nodesUrl(connectionId).queryParam("path", "/integration-test/zulu"),
                    null
            );
            JsonNode afterDelete = exchange(
                    HttpMethod.GET,
                    nodesUrl(connectionId)
                            .queryParam("path", "/integration-test")
                            .queryParam("limit", 10),
                    null
            );
            assertEquals(5, afterDelete.path("data").path("total").asInt());
            assertFalse(nodeNames(afterDelete).contains("zulu"));
        } finally {
            exchange(
                    HttpMethod.DELETE,
                    nodesUrl(connectionId)
                            .queryParam("path", "/integration-test")
                            .queryParam("recursive", true),
                    null
            );
            exchange(
                    HttpMethod.DELETE,
                    apiUrl("/connections/" + connectionId),
                    null
            );
        }
    }

    @Test
    void API响应应禁止缓存和页面嵌入() {
        ResponseEntity<JsonNode> response = restTemplate.getForEntity(
                apiUrl("/connections").build().encode().toUri(),
                JsonNode.class
        );

        assertTrue(response.getStatusCode().is2xxSuccessful());
        assertEquals("no-store, max-age=0", response.getHeaders().getFirst("Cache-Control"));
        assertEquals("nosniff", response.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("DENY", response.getHeaders().getFirst("X-Frame-Options"));
        assertTrue(response.getHeaders().getFirst("Content-Security-Policy")
                .contains("frame-ancestors 'none'"));
    }

    private String connect() {
        JsonNode response = exchange(
                HttpMethod.POST,
                apiUrl("/connections"),
                Map.of(
                        "address", "127.0.0.1",
                        "port", testingServer.getPort(),
                        "name", "集成测试",
                        "connectionTimeoutMs", 5000,
                        "sessionTimeoutMs", 10000
                )
        );
        assertTrue(response.path("success").asBoolean());
        String connectionId = response.path("data").path("connectionId").asText();
        assertFalse(connectionId.isBlank());
        return connectionId;
    }

    private void createNode(String connectionId, String parentPath, String name, String data) {
        JsonNode response = exchange(
                HttpMethod.POST,
                nodesUrl(connectionId).queryParam("parentPath", parentPath),
                Map.of("name", name, "data", data, "mode", "PERSISTENT")
        );
        assertTrue(response.path("success").asBoolean());
        assertEquals(
                ("/".equals(parentPath) ? "" : parentPath) + "/" + name,
                response.path("data").path("path").asText()
        );
    }

    private List<String> nodeNames(JsonNode response) {
        List<String> names = new ArrayList<>();
        response.path("data").path("nodes").forEach(node -> names.add(node.path("name").asText()));
        return names;
    }

    private UriComponentsBuilder nodesUrl(String connectionId) {
        return apiUrl("/connections/" + connectionId + "/nodes");
    }

    private UriComponentsBuilder apiUrl(String path) {
        return UriComponentsBuilder.fromHttpUrl(
                "http://127.0.0.1:" + serverPort + "/api" + path
        );
    }

    private JsonNode exchange(
            HttpMethod method,
            UriComponentsBuilder uriBuilder,
            Object body
    ) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                uriBuilder.build().encode().toUri(),
                method,
                new HttpEntity<>(body, headers),
                JsonNode.class
        );
        assertTrue(response.getStatusCode().is2xxSuccessful(), response::toString);
        JsonNode result = response.getBody();
        assertNotNull(result);
        return result;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestConfig {

        @Bean
        @Primary
        ConfigPersistenceService 测试配置持久化服务() throws IOException {
            return new ConfigPersistenceService(Files.createTempDirectory("zk-console-integration-"));
        }
    }
}
