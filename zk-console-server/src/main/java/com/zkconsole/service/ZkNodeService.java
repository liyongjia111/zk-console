package com.zkconsole.service;

import com.zkconsole.model.*;
import org.apache.curator.framework.CuratorFramework;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.common.PathUtils;
import org.apache.zookeeper.data.Stat;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.PriorityQueue;

/**
 * ZooKeeper 节点操作服务
 * 所有操作通过 Curator API 完成
 */
@Service
public class ZkNodeService {

    public static final int MAX_PAGE_SIZE = 500;
    public static final int MAX_SEARCH_DEPTH = 10;
    public static final int MAX_SEARCH_RESULTS = 200;
    private static final int MAX_SEARCH_VISITED_NODES = 10_000;
    private static final int MAX_SEARCH_SCANNED_PATHS = 500;
    private static final int MAX_RECURSIVE_NODES = 5_000;
    private static final int MAX_RECURSIVE_BRANCHES = 500;
    private static final int MAX_RECURSIVE_DEPTH = 50;
    private static final int MAX_NODE_DATA_BYTES = 1_000_000;

    private static final DateTimeFormatter ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
                    .withZone(ZoneId.systemDefault());

    /**
     * 节点名称比较器：先忽略大小写排序；仅大小写不同时，小写名称排在大写名称前。
     */
    private static final Comparator<String> NODE_NAME_COMPARATOR = (left, right) -> {
        int caseInsensitiveResult = left.compareToIgnoreCase(right);
        return caseInsensitiveResult != 0 ? caseInsensitiveResult : right.compareTo(left);
    };

    /**
     * 获取子节点列表（支持分页）
     *
     * @param curator   CuratorFramework 实例
     * @param path      父节点路径，默认 "/"
     * @param recursive 是否递归获取所有子节点
     * @param offset    分页偏移（从 0 开始，-1 表示不分页）
     * @param limit     每页大小（-1 表示不分页）
     * @return 子节点结果
     */
    public ChildrenResult getChildren(CuratorFramework curator, String path, boolean recursive,
                                       int offset, int limit) throws Exception {
        return getChildren(curator, path, recursive, offset, limit, null);
    }

    /**
     * 获取子节点列表。提供 after 时使用名称游标分页，避免节点增删造成 offset 漂移。
     *
     * @param curator  Curator 客户端
     * @param path     父节点路径
     * @param recursive 是否递归展开
     * @param offset   兼容旧客户端的分页偏移
     * @param limit    每页大小（-1 表示不分页）
     * @param after    上一页最后一个节点名称；null 表示使用 offset
     * @return 子节点结果
     */
    public ChildrenResult getChildren(CuratorFramework curator, String path, boolean recursive,
                                      int offset, int limit, String after) throws Exception {
        validatePath(path);
        if (offset < -1) {
            throw new IllegalArgumentException("分页偏移不能小于 -1");
        }
        if (limit == 0 || limit < -1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("分页大小必须在 1 到 " + MAX_PAGE_SIZE + " 之间");
        }
        if (after != null && after.length() > 255) {
            throw new IllegalArgumentException("分页游标长度不能超过 255");
        }

        List<String> childNames = curator.getChildren().forPath(path);
        int total = childNames.size();

        // 新客户端使用名称游标；旧客户端继续使用 offset，保持接口兼容
        int effectiveOffset = offset >= 0 ? offset : 0;
        int effectiveLimit = limit > 0 ? limit : Math.min(total, MAX_PAGE_SIZE);
        PageSlice page = selectPage(childNames, effectiveOffset, effectiveLimit, after);
        List<String> pageNames = page.names();

        // 构建当前页节点（仅对当前页做 checkExists，避免 O(n) ZK 调用）
        List<ZkNodeVO> nodes = new ArrayList<>();
        for (String name : pageNames) {
            String childPath = path.endsWith("/") ? path + name : path + "/" + name;
            // 轻量检查：仅获取 numChildren 用于展开箭头显示
            Stat stat = curator.checkExists().forPath(childPath);
            boolean hasChildren = stat != null && stat.getNumChildren() > 0;

            ZkNodeVO node = ZkNodeVO.builder()
                    .name(name)
                    .path(childPath)
                    .hasChildren(hasChildren)
                    .stat(null) // stat 详情懒加载（选中节点时再取）
                    .build();
            nodes.add(node);
        }

        if (recursive) {
            nodes = expandRecursive(curator, nodes, 0, new int[]{nodes.size(), 0});
        }

        boolean hasMore = page.hasMore();
        String nextCursor = hasMore && !pageNames.isEmpty()
                ? pageNames.get(pageNames.size() - 1)
                : null;

        return ChildrenResult.builder()
                .path(path)
                .nodes(nodes)
                .total(total)
                .offset(page.fromIndex())
                .limit(effectiveLimit)
                .nextCursor(nextCursor)
                .hasMore(hasMore)
                .build();
    }

    /**
     * 游标分页只保留最小的 limit+1 个候选，避免每一页都对全部子节点做 O(n log n) 排序。
     * 旧 offset 分页仍保留全量排序以维持兼容语义。
     */
    private PageSlice selectPage(List<String> childNames, int offset, int limit, String after) {
        if (limit == 0) {
            return new PageSlice(List.of(), 0, false);
        }
        if (after == null && offset > 0) {
            childNames.sort(NODE_NAME_COMPARATOR);
            int fromIndex = Math.min(offset, childNames.size());
            int toIndex = (int) Math.min((long) fromIndex + limit, childNames.size());
            return new PageSlice(
                    new ArrayList<>(childNames.subList(fromIndex, toIndex)),
                    fromIndex,
                    toIndex < childNames.size()
            );
        }

        PriorityQueue<String> smallest = new PriorityQueue<>(
                limit + 1,
                NODE_NAME_COMPARATOR.reversed()
        );
        int fromIndex = 0;
        for (String name : childNames) {
            if (after != null && NODE_NAME_COMPARATOR.compare(name, after) <= 0) {
                fromIndex += 1;
                continue;
            }
            smallest.offer(name);
            if (smallest.size() > limit + 1) {
                smallest.poll();
            }
        }

        List<String> selected = new ArrayList<>(smallest);
        selected.sort(NODE_NAME_COMPARATOR);
        boolean hasMore = selected.size() > limit;
        if (hasMore) {
            selected.remove(selected.size() - 1);
        }
        return new PageSlice(selected, fromIndex, hasMore);
    }

    /**
     * 递归展开所有子节点
     */
    private List<ZkNodeVO> expandRecursive(
            CuratorFramework curator,
            List<ZkNodeVO> nodes,
            int depth,
            int[] visited
    ) throws Exception {
        List<ZkNodeVO> result = new ArrayList<>();
        for (ZkNodeVO node : nodes) {
            result.add(node);
            if (node.isHasChildren()) {
                if (depth >= MAX_RECURSIVE_DEPTH) {
                    throw new IllegalArgumentException(
                            "递归查询深度超过安全上限: " + MAX_RECURSIVE_DEPTH
                    );
                }
                visited[1] += 1;
                if (visited[1] > MAX_RECURSIVE_BRANCHES) {
                    throw new IllegalArgumentException(
                            "递归查询分支数超过安全上限: " + MAX_RECURSIVE_BRANCHES
                    );
                }
                List<String> childNames = curator.getChildren().forPath(node.getPath());
                if ((long) visited[0] + childNames.size() > MAX_RECURSIVE_NODES) {
                    throw new IllegalArgumentException(
                            "递归查询节点数超过安全上限: " + MAX_RECURSIVE_NODES
                    );
                }
                visited[0] += childNames.size();
                childNames.sort(NODE_NAME_COMPARATOR);
                List<ZkNodeVO> childNodes = new ArrayList<>();
                for (String name : childNames) {
                    String childPath = node.getPath() + "/" + name;
                    Stat stat = curator.checkExists().forPath(childPath);
                    boolean hasChildren = stat != null && stat.getNumChildren() > 0;

                    childNodes.add(ZkNodeVO.builder()
                            .name(name)
                            .path(childPath)
                            .hasChildren(hasChildren)
                            .stat(stat != null ? toNodeStatVO(stat) : null)
                            .build());
                }
                result.addAll(expandRecursive(curator, childNodes, depth + 1, visited));
            }
        }
        return result;
    }

    /** 在固定深度、结果数和遍历预算内搜索节点。 */
    public List<ZkNodeVO> searchNodes(
            CuratorFramework curator,
            String path,
            String query,
            int maxDepth,
            int maxResults
    ) throws Exception {
        validatePath(path);
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("搜索关键词不能为空");
        }
        String normalizedQuery = query.trim();
        if (normalizedQuery.length() > 200) {
            throw new IllegalArgumentException("搜索关键词长度不能超过 200");
        }
        if (maxDepth < 0 || maxDepth > MAX_SEARCH_DEPTH) {
            throw new IllegalArgumentException(
                    "搜索深度必须在 0 到 " + MAX_SEARCH_DEPTH + " 之间"
            );
        }
        if (maxResults < 1 || maxResults > MAX_SEARCH_RESULTS) {
            throw new IllegalArgumentException(
                    "搜索结果数必须在 1 到 " + MAX_SEARCH_RESULTS + " 之间"
            );
        }

        String queryLowerCase = normalizedQuery.toLowerCase(Locale.ROOT);
        List<ZkNodeVO> results = new ArrayList<>();
        Deque<SearchTask> queue = new ArrayDeque<>();
        queue.addLast(new SearchTask(path, 0));
        int visited = 0;
        int scannedPaths = 0;

        while (!queue.isEmpty() && results.size() < maxResults) {
            scannedPaths += 1;
            if (scannedPaths > MAX_SEARCH_SCANNED_PATHS) {
                throw new IllegalArgumentException(
                        "搜索路径数超过安全上限: " + MAX_SEARCH_SCANNED_PATHS
                );
            }
            SearchTask task = queue.removeFirst();
            List<String> childNames;
            try {
                childNames = curator.getChildren().forPath(task.path());
            } catch (KeeperException.NoNodeException e) {
                continue;
            }

            for (String name : childNames) {
                visited += 1;
                if (visited > MAX_SEARCH_VISITED_NODES) {
                    throw new IllegalArgumentException(
                            "搜索遍历节点数超过安全上限: " + MAX_SEARCH_VISITED_NODES
                    );
                }

                String childPath = task.path().endsWith("/")
                        ? task.path() + name
                        : task.path() + "/" + name;
                if (name.toLowerCase(Locale.ROOT).contains(queryLowerCase)
                        || childPath.toLowerCase(Locale.ROOT).contains(queryLowerCase)) {
                    Stat stat = curator.checkExists().forPath(childPath);
                    if (stat != null) {
                        results.add(ZkNodeVO.builder()
                                .name(name)
                                .path(childPath)
                                .hasChildren(stat.getNumChildren() > 0)
                                .stat(null)
                                .build());
                    }
                    if (results.size() >= maxResults) {
                        break;
                    }
                }
                if (task.depth() < maxDepth) {
                    queue.addLast(new SearchTask(childPath, task.depth() + 1));
                }
            }
        }
        results.sort(Comparator.comparing(ZkNodeVO::getPath, NODE_NAME_COMPARATOR));
        return results;
    }

    /** 直接读取单个节点的轻量元数据，供大目录下按路径定位使用。 */
    public ZkNodeVO getNodeMetadata(CuratorFramework curator, String path) throws Exception {
        validatePath(path);
        Stat stat = curator.checkExists().forPath(path);
        if (stat == null) {
            throw new KeeperException.NoNodeException(path);
        }
        String name = "/".equals(path)
                ? "/"
                : path.substring(path.lastIndexOf('/') + 1);
        return ZkNodeVO.builder()
                .name(name)
                .path(path)
                .hasChildren(stat.getNumChildren() > 0)
                .stat(null)
                .build();
    }

    /**
     * 获取节点数据
     *
     * @param curator CuratorFramework 实例
     * @param path    节点路径
     * @return 节点数据结果
     */
    public NodeDataResult getData(CuratorFramework curator, String path) throws Exception {
        validatePath(path);
        Stat stat = new Stat();
        byte[] rawData = curator.getData().storingStatIn(stat).forPath(path);
        // ZooKeeper 允许节点数据为 null，统一按空内容展示，避免文本和 Base64 转换空指针
        if (rawData == null) {
            rawData = new byte[0];
        }

        String data = decodePrintableUtf8(rawData);
        String format;
        if (data != null) {
            format = "text";
        } else {
            data = Base64.getEncoder().encodeToString(rawData);
            format = "base64";
        }

        return NodeDataResult.builder()
                .path(path)
                .data(data)
                .format(format)
                .stat(toNodeStatVO(stat))
                .build();
    }

    /**
     * 创建节点
     *
     * @param curator    CuratorFramework 实例
     * @param parentPath 父节点路径
     * @param request    创建请求
     * @return 创建后的节点完整路径
     */
    public String createNode(CuratorFramework curator, String parentPath, CreateNodeRequest request) throws Exception {
        validatePath(parentPath);
        if (request == null) {
            throw new IllegalArgumentException("创建节点请求不能为空");
        }
        String name = validateNodeName(request.getName());
        String fullPath = parentPath.endsWith("/")
                ? parentPath + name
                : parentPath + "/" + name;
        validatePath(fullPath);

        CreateMode mode = resolveCreateMode(request.getMode());
        byte[] data = encodeTextData(request.getData());

        curator.create()
                .withMode(mode)
                .forPath(fullPath, data);

        return fullPath;
    }

    /**
     * 更新节点数据
     *
     * @param curator CuratorFramework 实例
     * @param path    节点路径
     * @param request 更新请求
     */
    public void updateData(CuratorFramework curator, String path, UpdateDataRequest request) throws Exception {
        validatePath(path);
        if (request == null) {
            throw new IllegalArgumentException("更新节点请求不能为空");
        }
        byte[] data;
        if ("base64".equalsIgnoreCase(request.getFormat())) {
            try {
                data = Base64.getDecoder().decode(request.getData() == null ? "" : request.getData());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Base64 节点数据格式不合法");
            }
            validateDataSize(data);
        } else if (request.getFormat() == null || "text".equalsIgnoreCase(request.getFormat())) {
            data = encodeTextData(request.getData());
        } else {
            throw new IllegalArgumentException("节点数据格式仅支持 text 或 base64");
        }

        curator.setData().forPath(path, data);
    }

    /**
     * 删除节点
     *
     * @param curator   CuratorFramework 实例
     * @param path      节点路径
     * @param recursive 是否递归删除
     */
    public void deleteNode(CuratorFramework curator, String path, boolean recursive) throws Exception {
        validatePath(path);
        if ("/".equals(path)) {
            throw new IllegalArgumentException("禁止删除 ZooKeeper 根节点");
        }
        if (recursive) {
            curator.delete().deletingChildrenIfNeeded().forPath(path);
        } else {
            curator.delete().forPath(path);
        }
    }

    /**
     * 将 Curator Stat 转换为 NodeStatVO
     */
    private NodeStatVO toNodeStatVO(Stat stat) {
        if (stat == null) {
            return null;
        }
        return NodeStatVO.builder()
                .czxid(stat.getCzxid())
                .mzxid(stat.getMzxid())
                .ctime(ISO_FORMATTER.format(Instant.ofEpochMilli(stat.getCtime())))
                .mtime(ISO_FORMATTER.format(Instant.ofEpochMilli(stat.getMtime())))
                .version(stat.getVersion())
                .cversion(stat.getCversion())
                .aversion(stat.getAversion())
                .ephemeralOwner(stat.getEphemeralOwner())
                .dataLength(stat.getDataLength())
                .numChildren(stat.getNumChildren())
                .pzxid(stat.getPzxid())
                .build();
    }

    /**
     * 解析节点创建模式
     */
    private CreateMode resolveCreateMode(String mode) {
        if (mode == null || "PERSISTENT".equalsIgnoreCase(mode)) {
            return CreateMode.PERSISTENT;
        }
        if ("EPHEMERAL".equalsIgnoreCase(mode)) {
            return CreateMode.EPHEMERAL;
        }
        if ("PERSISTENT_SEQUENTIAL".equalsIgnoreCase(mode)) {
            return CreateMode.PERSISTENT_SEQUENTIAL;
        }
        if ("EPHEMERAL_SEQUENTIAL".equalsIgnoreCase(mode)) {
            return CreateMode.EPHEMERAL_SEQUENTIAL;
        }
        throw new IllegalArgumentException("不支持的节点创建模式: " + mode);
    }

    /** 严格解码 UTF-8；包含非法字节或控制字符时按二进制处理。 */
    private String decodePrintableUtf8(byte[] rawData) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(rawData))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
        return isPrintableText(text) ? text : null;
    }

    /** 检查字符串是否为可打印文本（非二进制）。 */
    private boolean isPrintableText(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                return false;
            }
        }
        return true;
    }

    private byte[] encodeTextData(String data) {
        byte[] encoded = data != null ? data.getBytes(StandardCharsets.UTF_8) : new byte[0];
        validateDataSize(encoded);
        return encoded;
    }

    private void validateDataSize(byte[] data) {
        if (data.length > MAX_NODE_DATA_BYTES) {
            throw new IllegalArgumentException(
                    "节点数据不能超过 " + MAX_NODE_DATA_BYTES + " 字节"
            );
        }
    }

    private void validatePath(String path) {
        if (path == null || path.length() > 1_024) {
            throw new IllegalArgumentException("节点路径不能为空且长度不能超过 1024");
        }
        PathUtils.validatePath(path);
    }

    private String validateNodeName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("节点名称不能为空");
        }
        String normalized = name.trim();
        if (normalized.length() > 255
                || normalized.indexOf('/') >= 0
                || ".".equals(normalized)
                || "..".equals(normalized)
                || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("节点名称格式不合法");
        }
        return normalized;
    }

    private record SearchTask(String path, int depth) {
    }

    private record PageSlice(List<String> names, int fromIndex, boolean hasMore) {
    }
}
