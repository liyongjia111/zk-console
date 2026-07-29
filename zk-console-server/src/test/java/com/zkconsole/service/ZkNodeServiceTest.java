package com.zkconsole.service;

import com.zkconsole.model.ChildrenResult;
import com.zkconsole.model.NodeDataResult;
import com.zkconsole.model.ZkNodeVO;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.api.ExistsBuilder;
import org.apache.curator.framework.api.GetDataBuilder;
import org.apache.curator.framework.api.GetChildrenBuilder;
import org.apache.curator.framework.api.WatchPathable;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.data.Stat;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZkNodeServiceTest {

    private final ZkNodeService service = new ZkNodeService();

    @Test
    void 子节点应在分页前按名称忽略大小写排序() throws Exception {
        CuratorFramework curator = mockChildrenCurator(
                List.of("BETA", "bravo", "alpha", "Bravo", "beta", "ALPHA")
        );

        ChildrenResult firstPage = service.getChildren(curator, "/", false, 0, 3);
        ChildrenResult secondPage = service.getChildren(curator, "/", false, 3, 3);
        List<String> actualNames = new ArrayList<>();
        actualNames.addAll(firstPage.getNodes().stream().map(ZkNodeVO::getName).toList());
        actualNames.addAll(secondPage.getNodes().stream().map(ZkNodeVO::getName).toList());

        assertEquals(
                List.of("alpha", "ALPHA", "beta", "BETA", "bravo", "Bravo"),
                actualNames
        );
    }

    @Test
    void null数据应按空文本返回() throws Exception {
        NodeDataResult result = service.getData(mockCurator("/null", null), "/null");

        assertAll(
                () -> assertEquals("/null", result.getPath()),
                () -> assertEquals("", result.getData()),
                () -> assertEquals("text", result.getFormat()),
                () -> assertEquals(0, result.getStat().getDataLength())
        );
    }

    @Test
    void 空字节数组应按空文本返回() throws Exception {
        NodeDataResult result = service.getData(mockCurator("/empty", new byte[0]), "/empty");

        assertAll(
                () -> assertEquals("", result.getData()),
                () -> assertEquals("text", result.getFormat())
        );
    }

    @Test
    void 二进制数据应按Base64返回() throws Exception {
        NodeDataResult result = service.getData(
                mockCurator("/binary", new byte[]{0, 1, 2}),
                "/binary"
        );

        assertAll(
                () -> assertEquals("AAEC", result.getData()),
                () -> assertEquals("base64", result.getFormat())
        );
    }

    @Test
    void 节点不存在异常应保持向上抛出() throws Exception {
        String path = "/missing";
        KeeperException.NoNodeException expected = new KeeperException.NoNodeException(path);
        CuratorFramework curator = mockCuratorThrowing(path, expected);

        KeeperException.NoNodeException actual = assertThrows(
                KeeperException.NoNodeException.class,
                () -> service.getData(curator, path)
        );

        assertSame(expected, actual);
    }

    @SuppressWarnings("unchecked")
    private CuratorFramework mockCurator(String path, byte[] data) throws Exception {
        return mockCurator(path, data, null);
    }

    @SuppressWarnings("unchecked")
    private CuratorFramework mockCuratorThrowing(
            String path,
            KeeperException.NoNodeException exception
    ) throws Exception {
        return mockCurator(path, null, exception);
    }

    @SuppressWarnings("unchecked")
    private CuratorFramework mockCurator(
            String path,
            byte[] data,
            KeeperException.NoNodeException exception
    ) {
        WatchPathable<byte[]> pathable = (WatchPathable<byte[]>) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{WatchPathable.class},
                (proxy, method, args) -> {
                    if ("forPath".equals(method.getName()) && path.equals(args[0])) {
                        if (exception != null) {
                            throw exception;
                        }
                        return data;
                    }
                    return null;
                }
        );
        GetDataBuilder getDataBuilder = (GetDataBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{GetDataBuilder.class},
                (proxy, method, args) ->
                        "storingStatIn".equals(method.getName()) ? pathable : null
        );
        return (CuratorFramework) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{CuratorFramework.class},
                (proxy, method, args) ->
                        "getData".equals(method.getName()) ? getDataBuilder : null
        );
    }

    private CuratorFramework mockChildrenCurator(List<String> childNames) {
        GetChildrenBuilder getChildrenBuilder = (GetChildrenBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{GetChildrenBuilder.class},
                (proxy, method, args) ->
                        "forPath".equals(method.getName()) ? new ArrayList<>(childNames) : null
        );
        ExistsBuilder existsBuilder = (ExistsBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ExistsBuilder.class},
                (proxy, method, args) -> "forPath".equals(method.getName()) ? new Stat() : null
        );
        return (CuratorFramework) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{CuratorFramework.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getChildren" -> getChildrenBuilder;
                    case "checkExists" -> existsBuilder;
                    default -> null;
                }
        );
    }
}
