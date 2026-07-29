import { defineStore } from 'pinia';
import { ref } from 'vue';
import { isAxiosError } from 'axios';
import type { ZkTreeNode, ZkNodeData } from '@/types';
import * as zkApi from '@/api/zkNode';

/** 每个连接的树数据 */
interface ConnectionTreeData {
  rootNodes: ZkTreeNode[];
  selectedNode: ZkTreeNode | null;
  selectedNodeData: ZkNodeData | null;
  loading: boolean;
  dataLoading: boolean;
  dataRequestId: number;
}

export const useZkTreeStore = defineStore('zkTree', () => {
  /** 按 connectionId 存储的树数据 */
  const treeMap = ref<Record<string, ConnectionTreeData>>({});

  /** 全局编辑状态：是否有节点处于编辑模式 */
  const isEditing = ref(false);

  /** 最近访问节点列表（按 connectionId 隔离，去重，最近在前，最多 15 条） */
  const recentNodesMap = ref<Record<string, { name: string; path: string }[]>>({});
  const MAX_RECENT = 30;

  /** 触发的创建节点父路径（非 null 时右侧面板显示创建表单） */
  const createParentPath = ref<string | null>(null);

  /** 等待确认的删除目标 */
  const pendingDelete = ref<{ path: string; name: string; numChildren: number } | null>(null);

  /** 记录节点访问 */
  function trackRecent(connId: string, name: string, path: string): void {
    const list = recentNodesMap.value[connId] || [];
    const filtered = list.filter((n) => n.path !== path);
    filtered.unshift({ name, path });
    if (filtered.length > MAX_RECENT) {
      filtered.length = MAX_RECENT;
    }
    recentNodesMap.value[connId] = filtered;
    saveRecentToBackend(connId);
  }

  /** 获取指定连接的最近访问列表 */
  function getRecentNodes(connId: string): { name: string; path: string }[] {
    return recentNodesMap.value[connId] || [];
  }

  /** 从后端加载最近访问并合并 */
  async function loadRecentFromBackend(connId: string): Promise<void> {
    try {
      const remote = await zkApi.loadRecent(connId);
      if (remote.length > 0) {
        const existing = recentNodesMap.value[connId] || [];
        // 合并：远程在前，去重，限 30
        const merged = [...remote];
        for (const item of existing) {
          if (!merged.find((m) => m.path === item.path)) {
            merged.push(item);
          }
        }
        if (merged.length > MAX_RECENT) merged.length = MAX_RECENT;
        recentNodesMap.value[connId] = merged;
      }
    } catch {
      // 加载失败忽略
    }
  }

  /** 保存最近访问到后端（防抖 1 秒） */
  let saveTimer: ReturnType<typeof setTimeout> | null = null;
  function saveRecentToBackend(connId: string): void {
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(async () => {
      try {
        const nodes = recentNodesMap.value[connId] || [];
        await zkApi.saveRecent(connId, nodes);
      } catch {
        // 保存失败忽略
      }
    }, 1000);
  }

  /** 获取或创建连接的树数据 */
  function ensureTree(connId: string): ConnectionTreeData {
    if (!treeMap.value[connId]) {
      treeMap.value[connId] = {
        rootNodes: [],
        selectedNode: null,
        selectedNodeData: null,
        loading: false,
        dataLoading: false,
        dataRequestId: 0,
      };
    }
    return treeMap.value[connId];
  }

  /** 判断请求是否因节点不存在而失败 */
  function isNodeNotFoundError(error: unknown): boolean {
    return isAxiosError(error) && error.response?.status === 404;
  }

  /** 判断节点路径是否等于或位于指定路径之下 */
  function isSameOrDescendant(path: string, parentPath: string): boolean {
    if (parentPath === '/') {
      return path.startsWith('/');
    }
    return path === parentPath || path.startsWith(`${parentPath}/`);
  }

  /** 清理已不存在节点的本地选择和最近访问状态 */
  function clearMissingNodeState(
    connId: string,
    tree: ConnectionTreeData,
    missingPath: string,
  ): void {
    if (tree.selectedNode && isSameOrDescendant(tree.selectedNode.path, missingPath)) {
      tree.selectedNode = null;
      tree.selectedNodeData = null;
      tree.dataLoading = false;
      tree.dataRequestId += 1;
    }

    const recentNodes = recentNodesMap.value[connId] || [];
    const filtered = recentNodes.filter((node) => !isSameOrDescendant(node.path, missingPath));
    if (filtered.length !== recentNodes.length) {
      recentNodesMap.value[connId] = filtered;
      saveRecentToBackend(connId);
    }
  }

  /** 节点已被外部删除时清理状态并重新加载树 */
  async function recoverMissingNode(
    connId: string,
    tree: ConnectionTreeData,
    missingPath: string,
  ): Promise<void> {
    clearMissingNodeState(connId, tree, missingPath);
    await loadRootNodes(connId);
  }

  /** 获取指定连接当前的树数据 */
  function getTree(connId: string): ConnectionTreeData {
    return ensureTree(connId);
  }

  /** 加载根节点 */
  async function loadRootNodes(connId: string): Promise<void> {
    const tree = ensureTree(connId);
    tree.loading = true;
    try {
      const res = await zkApi.getChildren(connId, '/', false);
      tree.rootNodes = res.nodes
        .map((n) => ({
          ...n,
          expanded: false,
          loading: false,
          children: [],
        }));
    } finally {
      tree.loading = false;
    }
  }

  /** 虚拟滚动阈值：超过此数量的子节点启用分页加载 */
  const VIRTUAL_PAGE_SIZE = 200;

  /** 懒加载子节点（首次展开，加载第一页） */
  async function loadChildren(connId: string, node: ZkTreeNode): Promise<void> {
    const tree = ensureTree(connId);
    node.loading = true;
    try {
      const res = await zkApi.getChildren(connId, node.path, false, 0, VIRTUAL_PAGE_SIZE);
      node.children = res.nodes
        .map((n) => ({
          ...n,
          expanded: false,
          loading: false,
          children: [],
        }));
      // 分页状态
      node.childrenTotal = res.total;
      node.childrenOffset = res.nodes.length;
      node.hasMoreChildren = res.total > res.nodes.length;
      node.expanded = true;
    } catch (error: unknown) {
      if (isNodeNotFoundError(error)) {
        // 终止 expandToPath 中针对旧节点的分页循环
        node.hasMoreChildren = false;
        await recoverMissingNode(connId, tree, node.path);
        return;
      }
      throw error;
    } finally {
      node.loading = false;
    }
  }

  /** 加载更多子节点（滚动触发） */
  async function loadMoreChildren(connId: string, node: ZkTreeNode): Promise<void> {
    if (!node.hasMoreChildren || node.loading) return;
    const tree = ensureTree(connId);
    node.loading = true;
    try {
      const offset = node.childrenOffset ?? 0;
      const res = await zkApi.getChildren(connId, node.path, false, offset, VIRTUAL_PAGE_SIZE);
      const newNodes = res.nodes.map((n) => ({
        ...n,
        expanded: false,
        loading: false,
        children: [],
      }));
      node.children = [...(node.children || []), ...newNodes];
      node.childrenOffset = offset + res.nodes.length;
      node.hasMoreChildren = (node.childrenOffset ?? 0) < res.total;
    } catch (error: unknown) {
      if (isNodeNotFoundError(error)) {
        // 终止 expandToPath 中针对旧节点的分页循环
        node.hasMoreChildren = false;
        await recoverMissingNode(connId, tree, node.path);
        return;
      }
      throw error;
    } finally {
      node.loading = false;
    }
  }

  /** 切换节点展开/折叠 */
  function toggleNode(node: ZkTreeNode): void {
    node.expanded = !node.expanded;
  }

  /** 选中节点并加载其数据 */
  async function selectNode(connId: string, node: ZkTreeNode): Promise<void> {
    const tree = ensureTree(connId);
    const requestId = ++tree.dataRequestId;
    tree.selectedNode = node;
    tree.selectedNodeData = null;
    tree.dataLoading = true;

    try {
      const res = await zkApi.getNodeData(connId, node.path);
      // 用户可能已切换节点，迟到响应不得覆盖当前选择
      if (requestId !== tree.dataRequestId || tree.selectedNode?.path !== node.path) return;
      tree.selectedNodeData = res;
      trackRecent(connId, node.name || '/', node.path);
      // 展开树到该节点
      await expandToPath(connId, node.path);
    } catch (error: unknown) {
      if (requestId !== tree.dataRequestId) return;
      if (isNodeNotFoundError(error)) {
        await recoverMissingNode(connId, tree, node.path);
        return;
      }
      throw error;
    } finally {
      if (requestId === tree.dataRequestId) {
        tree.dataLoading = false;
      }
    }
  }

  /** 在左侧树中定位当前选中节点（展开路径 + 确保目标节点已分页加载） */
  async function locateInTree(connId: string): Promise<void> {
    const tree = getTree(connId);
    const node = tree.selectedNode;
    if (!node) return;
    await expandToPath(connId, node.path);
    // expandToPath 内部已处理分页加载，确保目标节点在 children 中
  }

  /** 展开树的父节点链到指定路径（含分页自动加载） */
  async function expandToPath(connId: string, targetPath: string): Promise<void> {
    if (targetPath === '/') return;
    const parts = targetPath.split('/').filter(Boolean);
    if (parts.length === 0) return;

    const tree = ensureTree(connId);
    let currentNodes = tree.rootNodes;
    let accumulatedPath = '';

    for (const part of parts) {
      accumulatedPath += '/' + part;

      // 先找到匹配的子节点
      let found = currentNodes.find((n) => n.path === accumulatedPath);
      if (!found) {
        // 可能未加载，先加载父节点的 children
        const parentPath = accumulatedPath.substring(0, accumulatedPath.lastIndexOf('/')) || '/';
        if (parentPath === '/') {
          if (tree.rootNodes.length === 0) {
            await loadRootNodes(connId);
            currentNodes = tree.rootNodes;
          }
        } else {
          const parentNode = findNodeByPath(tree.rootNodes, parentPath);
          if (parentNode) {
            // 如果父节点有分页且目标可能不在首屏，逐页加载直到找到
            if (parentNode.hasMoreChildren) {
              while (parentNode.hasMoreChildren) {
                const existing = (parentNode.children || []).find((n) => n.path === accumulatedPath);
                if (existing) { found = existing; break; }
                const previousOffset = parentNode.childrenOffset ?? 0;
                await loadMoreChildren(connId, parentNode);
                // 并发请求尚未完成或服务端未推进分页时退出，避免空转
                if (parentNode.loading || (parentNode.childrenOffset ?? 0) <= previousOffset) {
                  break;
                }
              }
            }
            // 404 恢复会重载整棵树，不得继续操作已被替换的旧节点对象
            if (findNodeByPath(tree.rootNodes, parentPath) !== parentNode) {
              return;
            }
            if (!found && !parentNode.expanded && !parentNode.loading) {
              await loadChildren(connId, parentNode);
            }
            currentNodes = parentNode.children || [];
          }
        }
        if (!found) {
          found = currentNodes.find((n) => n.path === accumulatedPath);
        }
        if (!found) break; // 路径不存在
      }

      // 展开该节点
      if (found.hasChildren && !found.expanded) {
        await loadChildren(connId, found);
      }
      found.expanded = true;
      currentNodes = found.children || [];
    }
  }

  /** 在节点树中递归查找指定路径的节点 */
  function findNodeByPath(nodes: ZkTreeNode[], path: string): ZkTreeNode | null {
    for (const node of nodes) {
      if (node.path === path) return node;
      if (node.children && node.children.length > 0) {
        const found = findNodeByPath(node.children, path);
        if (found) return found;
      }
    }
    return null;
  }

  /** 获取节点详情路径（面包屑） */
  function getPathSegments(node: ZkTreeNode): { name: string; path: string }[] {
    if (!node || node.path === '/') {
      return [{ name: '/', path: '/' }];
    }

    const parts = node.path.split('/').filter(Boolean);
    const segments: { name: string; path: string }[] = [{ name: '/', path: '/' }];

    let current = '';
    for (const part of parts) {
      current += `/${part}`;
      segments.push({ name: part, path: current });
    }

    return segments;
  }

  /** 刷新指定节点 */
  async function refreshNode(connId: string, node: ZkTreeNode): Promise<void> {
    const tree = ensureTree(connId);
    node.loading = true;
    try {
      const res = await zkApi.getChildren(connId, node.path, false);
      // 更新 stat
      if (res.nodes.length > 0 && res.nodes[0]) {
        // 根节点的 stat 从 API 可能不返回单独的，这里用子节点列表表示刷新
      }
      if (node.expanded) {
        node.children = res.nodes
          .map((n) => ({
            ...n,
            expanded: false,
            loading: false,
            children: [],
          }));
      }
      node.hasChildren = res.nodes.length > 0;
    } catch (error: unknown) {
      if (isNodeNotFoundError(error)) {
        // 恢复该连接的树；仅当当前选择属于失效子树时才会被清理
        await recoverMissingNode(connId, tree, node.path);
        return;
      }
      throw error;
    } finally {
      node.loading = false;
    }
  }

  /** 刷新当前数据 */
  async function refreshNodeData(connId: string): Promise<void> {
    const tree = getTree(connId);
    const node = tree.selectedNode;
    if (!node) return;

    const requestId = ++tree.dataRequestId;
    tree.dataLoading = true;
    try {
      const res = await zkApi.getNodeData(connId, node.path);
      if (requestId !== tree.dataRequestId || tree.selectedNode?.path !== node.path) return;
      tree.selectedNodeData = res;
    } catch (error: unknown) {
      if (requestId !== tree.dataRequestId) return;
      if (isNodeNotFoundError(error)) {
        await recoverMissingNode(connId, tree, node.path);
        return;
      }
      throw error;
    } finally {
      if (requestId === tree.dataRequestId) {
        tree.dataLoading = false;
      }
    }
  }

  /** 创建节点 */
  async function createNodeUnder(
    connId: string,
    parentPath: string,
    name: string,
    data: string,
    mode: 'PERSISTENT' | 'EPHEMERAL',
  ): Promise<void> {
    await zkApi.createNode(connId, parentPath, { name, data, mode });
  }

  /** 更新节点数据 */
  async function updateNodeDataAction(
    connId: string,
    path: string,
    data: string,
  ): Promise<void> {
    await zkApi.updateNodeData(connId, path, { data });
  }

  /** 删除节点 */
  async function deleteNodeAction(
    connId: string,
    path: string,
    recursive: boolean = false,
  ): Promise<void> {
    await zkApi.deleteNode(connId, path, recursive);
    clearMissingNodeState(connId, ensureTree(connId), path);
  }

  /** 清理指定连接的树数据 */
  function clearTree(connId: string): void {
    delete treeMap.value[connId];
  }

  return {
    treeMap,
    isEditing,
    recentNodesMap,
    getRecentNodes,
    loadRecentFromBackend,
    createParentPath,
    pendingDelete,
    ensureTree,
    getTree,
    loadRootNodes,
    loadChildren,
    loadMoreChildren,
    toggleNode,
    selectNode,
    locateInTree,
    getPathSegments,
    refreshNode,
    refreshNodeData,
    createNodeUnder,
    updateNodeDataAction,
    deleteNodeAction,
    clearTree,
  };
});
