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
     * 获取子节点列表
     *
     * @param curator   CuratorFramework 实例
     * @param path      父节点路径，默认 "/"
     * @param recursive 是否递归获取所有子节点
     * @return 子节点结果
     */
    public ChildrenResult getChildren(CuratorFramework curator, String path, boolean recursive) throws Exception {
        List<String> childNames = curator.getChildren().forPath(path);

        List<ZkNodeVO> nodes = new ArrayList<>();
        for (String name : childNames) {
            String childPath = path.endsWith("/") ? path + name : path + "/" + name;
            Stat stat = curator.checkExists().forPath(childPath);
            boolean hasChildren = stat != null && stat.getNumChildren() > 0;

            ZkNodeVO node = ZkNodeVO.builder()
                    .name(name)
                    .path(childPath)
                    .hasChildren(hasChildren)
                    .stat(stat != null ? toNodeStatVO(stat) : null)
                    .build();

            nodes.add(node);
        }

        if (recursive) {
            // 递归获取更深层子节点
            nodes = expandRecursive(curator, nodes);
        }

        return ChildrenResult.builder()
                .path(path)
                .nodes(nodes)
                .build();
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

        String data;
        String format;

        try {
            data = new String(rawData, StandardCharsets.UTF_8);
            // 检查是否为有效的 UTF-8 可打印文本
            if (isPrintableText(data)) {
                format = "text";
            } else {
                data = Base64.getEncoder().encodeToString(rawData);
                format = "base64";
            }
        } catch (Exception e) {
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
