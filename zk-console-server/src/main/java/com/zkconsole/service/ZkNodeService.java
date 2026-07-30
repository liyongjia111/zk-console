package com.zkconsole.service;

import com.zkconsole.model.*;
import org.apache.curator.framework.CuratorFramework;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.data.Stat;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

/**
 * ZooKeeper 节点操作服务
 * 所有操作通过 Curator API 完成
 */
@Service
public class ZkNodeService {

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
        List<String> childNames = curator.getChildren().forPath(path);
        // 分页前完成大小写无关的全局排序，保证不同分页拼接后顺序稳定
        childNames.sort(NODE_NAME_COMPARATOR);
        int total = childNames.size();

        // 新客户端使用名称游标；旧客户端继续使用 offset，保持接口兼容
        int effectiveOffset = offset >= 0 ? offset : 0;
        int effectiveLimit = limit > 0 ? limit : total;
        int fromIndex = after != null
                ? findFirstNameAfter(childNames, after)
                : Math.min(effectiveOffset, total);
        int toIndex = (int) Math.min((long) fromIndex + effectiveLimit, total);
        List<String> pageNames = childNames.subList(fromIndex, toIndex);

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
            nodes = expandRecursive(curator, nodes);
        }

        boolean hasMore = toIndex < total;
        String nextCursor = hasMore && !pageNames.isEmpty()
                ? pageNames.get(pageNames.size() - 1)
                : null;

        return ChildrenResult.builder()
                .path(path)
                .nodes(nodes)
                .total(total)
                .offset(fromIndex)
                .limit(effectiveLimit)
                .nextCursor(nextCursor)
                .hasMore(hasMore)
                .build();
    }

    /**
     * 二分查找排序列表中严格位于游标之后的第一个节点。
     */
    private int findFirstNameAfter(List<String> childNames, String after) {
        int low = 0;
        int high = childNames.size();
        while (low < high) {
            int middle = low + (high - low) / 2;
            if (NODE_NAME_COMPARATOR.compare(childNames.get(middle), after) <= 0) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /**
     * 递归展开所有子节点
     */
    private List<ZkNodeVO> expandRecursive(CuratorFramework curator, List<ZkNodeVO> nodes) throws Exception {
        List<ZkNodeVO> result = new ArrayList<>();
        for (ZkNodeVO node : nodes) {
            result.add(node);
            if (node.isHasChildren()) {
                List<String> childNames = curator.getChildren().forPath(node.getPath());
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
                result.addAll(expandRecursive(curator, childNodes));
            }
        }
        return result;
    }

    /**
     * 获取节点数据
     *
     * @param curator CuratorFramework 实例
     * @param path    节点路径
     * @return 节点数据结果
     */
    public NodeDataResult getData(CuratorFramework curator, String path) throws Exception {
        Stat stat = new Stat();
        byte[] rawData = curator.getData().storingStatIn(stat).forPath(path);
        // ZooKeeper 允许节点数据为 null，统一按空内容展示，避免文本和 Base64 转换空指针
        if (rawData == null) {
            rawData = new byte[0];
        }

        String data;
        String format;

        data = new String(rawData, StandardCharsets.UTF_8);
        // 检查是否为有效的 UTF-8 可打印文本
        if (isPrintableText(data)) {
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
        String fullPath = parentPath.endsWith("/")
                ? parentPath + request.getName()
                : parentPath + "/" + request.getName();

        CreateMode mode = resolveCreateMode(request.getMode());
        byte[] data = request.getData() != null
                ? request.getData().getBytes(StandardCharsets.UTF_8)
                : new byte[0];

        curator.create()
                .creatingParentsIfNeeded()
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
        byte[] data = request.getData() != null
                ? request.getData().getBytes(StandardCharsets.UTF_8)
                : new byte[0];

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
        return CreateMode.PERSISTENT;
    }

    /**
     * 检查字符串是否为可打印文本（非二进制）
     */
    private boolean isPrintableText(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                return false;
            }
        }
        return true;
    }
}
