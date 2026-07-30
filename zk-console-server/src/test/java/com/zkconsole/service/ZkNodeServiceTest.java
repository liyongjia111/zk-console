package com.zkconsole.service;

import com.zkconsole.model.ChildrenResult;
import com.zkconsole.model.CreateNodeRequest;
import com.zkconsole.model.NodeDataResult;
import com.zkconsole.model.UpdateDataRequest;
import com.zkconsole.model.ZkNodeVO;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.api.ExistsBuilder;
import org.apache.curator.framework.api.GetDataBuilder;
import org.apache.curator.framework.api.GetChildrenBuilder;
import org.apache.curator.framework.api.SetDataBuilder;
import org.apache.curator.framework.api.WatchPathable;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.data.Stat;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void 名称游标不应因前序节点新增而返回重复节点() throws Exception {
        ChildrenResult firstPage = service.getChildren(
                mockChildrenCurator(List.of("alpha", "beta", "delta")),
                "/",
                false,
                0,
                2,
                null
        );
        ChildrenResult secondPage = service.getChildren(
                mockChildrenCurator(List.of("aardvark", "alpha", "beta", "delta")),
                "/",
                false,
                2,
                2,
                firstPage.getNextCursor()
        );

        assertAll(
                () -> assertEquals(List.of("alpha", "beta"), nodeNames(firstPage)),
                () -> assertEquals("beta", firstPage.getNextCursor()),
                () -> assertEquals(List.of("delta"), nodeNames(secondPage)),
                () -> assertFalse(secondPage.isHasMore())
        );
    }

    @Test
    void 名称游标不应因前序节点删除而遗漏后续节点() throws Exception {
        ChildrenResult firstPage = service.getChildren(
                mockChildrenCurator(List.of("alpha", "beta", "delta", "echo")),
                "/",
                false,
                0,
                2,
                null
        );
        ChildrenResult secondPage = service.getChildren(
                mockChildrenCurator(List.of("beta", "delta", "echo")),
                "/",
                false,
                2,
                2,
                firstPage.getNextCursor()
        );

        assertEquals(List.of("delta", "echo"), nodeNames(secondPage));
    }

    @Test
    void 名称游标应保留仅大小写不同的相邻节点() throws Exception {
        CuratorFramework curator = mockChildrenCurator(List.of("beta", "ALPHA", "alpha"));

        ChildrenResult firstPage = service.getChildren(curator, "/", false, 0, 1, null);
        ChildrenResult secondPage = service.getChildren(
                curator,
                "/",
                false,
                1,
                1,
                firstPage.getNextCursor()
        );

        assertAll(
                () -> assertEquals(List.of("alpha"), nodeNames(firstPage)),
                () -> assertEquals(List.of("ALPHA"), nodeNames(secondPage))
        );
    }

    @Test
    void 递归子节点也应按名称忽略大小写排序() throws Exception {
        CuratorFramework curator = mockChildrenCurator(Map.of(
                "/", List.of("parent"),
                "/parent", List.of("BETA", "alpha", "ALPHA")
        ));

        ChildrenResult result = service.getChildren(curator, "/", true, 0, -1);

        assertEquals(
                List.of("parent", "alpha", "ALPHA", "BETA"),
                nodeNames(result)
        );
    }

    @Test
    void 递归查询应在处理超大子列表前拒绝() {
        List<String> oversizedChildren = java.util.stream.IntStream.range(0, 5_001)
                .mapToObj(index -> "node-" + index)
                .toList();
        CuratorFramework curator = mockChildrenCurator(Map.of(
                "/", List.of("parent"),
                "/parent", oversizedChildren
        ));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.getChildren(curator, "/", true, 0, -1)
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
    void 非法UTF8字节不应被替换字符伪装成文本() throws Exception {
        NodeDataResult result = service.getData(
                mockCurator("/invalid-utf8", new byte[]{(byte) 0xC3, 0x28}),
                "/invalid-utf8"
        );

        assertAll(
                () -> assertEquals("wyg=", result.getData()),
                () -> assertEquals("base64", result.getFormat())
        );
    }

    @Test
    void Base64数据更新时应还原原始字节() throws Exception {
        AtomicReference<byte[]> written = new AtomicReference<>();

        service.updateData(
                mockSetDataCurator("/binary", written),
                "/binary",
                new UpdateDataRequest("AAEC", "base64")
        );

        assertArrayEquals(new byte[]{0, 1, 2}, written.get());
    }

    @Test
    void 分页大小超过安全上限应在访问ZooKeeper前拒绝() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.getChildren(null, "/", false, 0, ZkNodeService.MAX_PAGE_SIZE + 1)
        );
    }

    @Test
    void 搜索参数超过安全上限应在访问ZooKeeper前拒绝() {
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.searchNodes(null, "/", "node", ZkNodeService.MAX_SEARCH_DEPTH + 1, 10)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.searchNodes(null, "/", "node", 1, ZkNodeService.MAX_SEARCH_RESULTS + 1)
                )
        );
    }

    @Test
    void 应通过一次存在性查询直接返回节点元数据() throws Exception {
        CuratorFramework curator = mockChildrenCurator(Map.of(
                "/parent/child", List.of("grandchild")
        ));

        ZkNodeVO result = service.getNodeMetadata(curator, "/parent/child");

        assertAll(
                () -> assertEquals("child", result.getName()),
                () -> assertEquals("/parent/child", result.getPath()),
                () -> assertTrue(result.isHasChildren())
        );
    }

    @Test
    void 不应允许删除根节点或通过名称创建多级路径() {
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.deleteNode(null, "/", true)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.createNode(
                                null,
                                "/",
                                new CreateNodeRequest("parent/child", "", "PERSISTENT")
                        )
                )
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
        return mockChildrenCurator(Map.of("/", childNames));
    }

    private CuratorFramework mockChildrenCurator(Map<String, List<String>> childrenByPath) {
        GetChildrenBuilder getChildrenBuilder = (GetChildrenBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{GetChildrenBuilder.class},
                (proxy, method, args) -> {
                    if (!"forPath".equals(method.getName())) {
                        return null;
                    }
                    return new ArrayList<>(childrenByPath.getOrDefault(args[0], List.of()));
                }
        );
        ExistsBuilder existsBuilder = (ExistsBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{ExistsBuilder.class},
                (proxy, method, args) -> {
                    if (!"forPath".equals(method.getName())) {
                        return null;
                    }
                    Stat stat = new Stat();
                    stat.setNumChildren(childrenByPath.getOrDefault(args[0], List.of()).size());
                    return stat;
                }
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

    private CuratorFramework mockSetDataCurator(
            String expectedPath,
            AtomicReference<byte[]> written
    ) {
        SetDataBuilder setDataBuilder = (SetDataBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{SetDataBuilder.class},
                (proxy, method, args) -> {
                    if ("forPath".equals(method.getName()) && expectedPath.equals(args[0])) {
                        written.set((byte[]) args[1]);
                        return new Stat();
                    }
                    return null;
                }
        );
        return (CuratorFramework) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{CuratorFramework.class},
                (proxy, method, args) -> "setData".equals(method.getName()) ? setDataBuilder : null
        );
    }

    private List<String> nodeNames(ChildrenResult result) {
        return result.getNodes().stream().map(ZkNodeVO::getName).toList();
    }
}
