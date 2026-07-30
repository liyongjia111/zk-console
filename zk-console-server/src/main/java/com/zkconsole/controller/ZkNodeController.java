package com.zkconsole.controller;

import com.zkconsole.model.*;
import com.zkconsole.service.ZkConnectionService;
import com.zkconsole.service.ZkNodeService;
import org.apache.curator.framework.CuratorFramework;
import org.springframework.web.bind.annotation.*;

/**
 * ZooKeeper 节点操作控制器
 */
@RestController
@RequestMapping("/api/connections/{connectionId}/nodes")
public class ZkNodeController {

    private final ZkConnectionService zkConnectionService;
    private final ZkNodeService zkNodeService;

    public ZkNodeController(ZkConnectionService zkConnectionService, ZkNodeService zkNodeService) {
        this.zkConnectionService = zkConnectionService;
        this.zkNodeService = zkNodeService;
    }

    /**
     * 获取子节点列表（支持分页）
     */
    @GetMapping
    public ApiResponse<ChildrenResult> getChildren(
            @PathVariable String connectionId,
            @RequestParam(defaultValue = "/") String path,
            @RequestParam(defaultValue = "false") boolean recursive,
            @RequestParam(defaultValue = "-1") int offset,
            @RequestParam(defaultValue = "-1") int limit,
            @RequestParam(required = false) String after) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        ChildrenResult result = zkNodeService.getChildren(
                curator,
                path,
                recursive,
                offset,
                limit,
                after
        );
        return ApiResponse.success(result);
    }

    /**
     * 获取节点数据
     */
    @GetMapping("/data")
    public ApiResponse<NodeDataResult> getData(
            @PathVariable String connectionId,
            @RequestParam String path) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        NodeDataResult result = zkNodeService.getData(curator, path);
        return ApiResponse.success(result);
    }

    /**
     * 创建节点
     */
    @PostMapping
    public ApiResponse<CreateNodeResponse> createNode(
            @PathVariable String connectionId,
            @RequestParam String parentPath,
            @RequestBody CreateNodeRequest request) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        String fullPath = zkNodeService.createNode(curator, parentPath, request);

        CreateNodeResponse response = CreateNodeResponse.builder()
                .success(true)
                .path(fullPath)
                .build();

        return ApiResponse.success(response);
    }

    /**
     * 更新节点数据
     */
    @PutMapping("/data")
    public ApiResponse<Void> updateData(
            @PathVariable String connectionId,
            @RequestParam String path,
            @RequestBody UpdateDataRequest request) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        zkNodeService.updateData(curator, path, request);
        return ApiResponse.success();
    }

    /**
     * 删除节点
     */
    @DeleteMapping
    public ApiResponse<Void> deleteNode(
            @PathVariable String connectionId,
            @RequestParam String path,
            @RequestParam(defaultValue = "false") boolean recursive) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        zkNodeService.deleteNode(curator, path, recursive);
        return ApiResponse.success();
    }

    /** 搜索节点（限深限量，可指定起始路径） */
    @GetMapping("/search")
    public ApiResponse<java.util.List<ZkNodeVO>> search(
            @PathVariable String connectionId,
            @RequestParam String q,
            @RequestParam(defaultValue = "/") String path,
            @RequestParam(defaultValue = "5") int maxDepth,
            @RequestParam(defaultValue = "50") int maxResults) throws Exception {

        CuratorFramework curator = zkConnectionService.getConnection(connectionId);
        java.util.List<ZkNodeVO> results = new java.util.ArrayList<>();
        searchRecursive(curator, path, q.toLowerCase(), 0, maxDepth, maxResults, results);
        return ApiResponse.success(results);
    }

    private void searchRecursive(CuratorFramework curator, String path, String query,
                                  int depth, int maxDepth, int maxResults,
                                  java.util.List<ZkNodeVO> results) throws Exception {
        if (depth > maxDepth || results.size() >= maxResults) return;

        java.util.List<String> children;
        try {
            children = curator.getChildren().forPath(path);
        } catch (Exception e) {
            return;
        }

        for (String name : children) {
            if (results.size() >= maxResults) return;
            String childPath = path.endsWith("/") ? path + name : path + "/" + name;
            if (name.toLowerCase().contains(query) || childPath.toLowerCase().contains(query)) {
                var stat = curator.checkExists().forPath(childPath);
                results.add(ZkNodeVO.builder()
                        .name(name).path(childPath)
                        .hasChildren(stat != null && stat.getNumChildren() > 0)
                        .stat(null).build());
            }
            if (depth < maxDepth) {
                searchRecursive(curator, childPath, query, depth + 1, maxDepth, maxResults, results);
            }
        }
    }
}
