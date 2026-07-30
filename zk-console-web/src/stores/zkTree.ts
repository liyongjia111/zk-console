import { defineStore } from 'pinia';
import { ref } from 'vue';
import { isAxiosError } from 'axios';
import type { ZkTreeNode, ZkNodeData } from '@/types';
import * as zkApi from '@/api/zkNode';
import { useConnectionStore } from '@/stores/connection';

/** 每个连接的树数据 */
interface ConnectionTreeData {
  rootNodes: ZkTreeNode[];
  rootTotal: number;
  rootCursor: string | null;
  hasMoreRoot: boolean;
  rootLoadingMore: boolean;
  rootRequestId: number;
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

  /** 最近访问节点列表（按 address+port 稳定键隔离，去重，最近在前） */
  const recentNodesMap = ref<Record<string, { name: string; path: string }[]>>({});
  const MAX_RECENT = 30;
  const recentKeyByConnectionId = new Map<string, string>();

  /** 同一 ZooKeeper 地址的多个连接共享一个前端持久化键 */
  function recentStateKey(address: string, port: number): string {
    return JSON.stringify([address, port]);
  }

  /** 在连接断开后仍可通过缓存键完成资源清理 */
  function resolveRecentStateKey(connId: string): string {
    const connection = useConnectionStore().connections.find((item) => item.id === connId);
    if (connection) {
      const key = recentStateKey(connection.address, connection.port);
      recentKeyByConnectionId.set(connId, key);
      return key;
    }
    return recentKeyByConnectionId.get(connId) ?? `connection:${connId}`;
  }

  /** 触发的创建节点父路径（非 null 时右侧面板显示创建表单） */
  const createParentPath = ref<string | null>(null);

  /** 等待确认的删除目标 */
  const pendingDelete = ref<{ path: string; name: string; numChildren: number } | null>(null);

  /** 记录节点访问 */
  function trackRecent(connId: string, name: string, path: string): void {
    const stateKey = resolveRecentStateKey(connId);
    const list = recentNodesMap.value[stateKey] || [];
    const filtered = list.filter((n) => n.path !== path);
    filtered.unshift({ name, path });
    if (filtered.length > MAX_RECENT) {
      filtered.length = MAX_RECENT;
    }
    recentNodesMap.value[stateKey] = filtered;
    saveRecentToBackend(connId, stateKey);
  }

  /** 获取指定连接的最近访问列表 */
  function getRecentNodes(connId: string): { name: string; path: string }[] {
    return recentNodesMap.value[resolveRecentStateKey(connId)] || [];
  }

  /** 从后端加载最近访问并合并 */
  async function loadRecentFromBackend(connId: string): Promise<void> {
    const stateKey = resolveRecentStateKey(connId);
    try {
      const remote = await zkApi.loadRecent(connId);
      if (remote.length > 0) {
        const existing = recentNodesMap.value[stateKey] || [];
        // 合并：远程在前，去重，限 30
        const merged = [...remote];
        for (const item of existing) {
          if (!merged.find((m) => m.path === item.path)) {
            merged.push(item);
          }
        }
        if (merged.length > MAX_RECENT) merged.length = MAX_RECENT;
        recentNodesMap.value[stateKey] = merged;
      }
    } catch {
      // 加载失败忽略
    }
  }

  /** 保存最近访问到后端（同一地址和端口共享串行队列，并防抖 1 秒） */
  const saveTimers = new Map<string, ReturnType<typeof setTimeout>>();
  const saveQueues = new Map<string, Promise<void>>();

  /** 同一稳定键的保存请求严格串行，后发快照不会被迟到请求覆盖 */
  function enqueueRecentSave(
    connId: string,
    stateKey: string,
    nodes: { name: string; path: string }[],
  ): Promise<void> {
    const previousSave = saveQueues.get(stateKey) ?? Promise.resolve();
    const currentSave = previousSave
      .then(() => zkApi.saveRecent(connId, nodes))
      .catch(() => {
        // 保存失败忽略
      });
    saveQueues.set(stateKey, currentSave);
    void currentSave.finally(() => {
      if (saveQueues.get(stateKey) === currentSave) {
        saveQueues.delete(stateKey);
      }
    });
    return currentSave;
  }

  function saveRecentToBackend(connId: string, stateKey = resolveRecentStateKey(connId)): void {
    const existingTimer = saveTimers.get(stateKey);
    if (existingTimer) clearTimeout(existingTimer);
    const timer = setTimeout(() => {
      saveTimers.delete(stateKey);
      const nodes = [...(recentNodesMap.value[stateKey] || [])];
      void enqueueRecentSave(connId, stateKey, nodes);
    }, 1000);
    saveTimers.set(stateKey, timer);
  }

  /** 断开连接前刷新防抖任务，确保后端仍能解析稳定持久化键 */
  async function flushRecent(connId: string): Promise<void> {
    const stateKey = resolveRecentStateKey(connId);
    const timer = saveTimers.get(stateKey);
    if (timer) {
      clearTimeout(timer);
      saveTimers.delete(stateKey);
      const nodes = [...(recentNodesMap.value[stateKey] || [])];
      await enqueueRecentSave(connId, stateKey, nodes);
      return;
    }
    await (saveQueues.get(stateKey) ?? Promise.resolve());
  }

  /** 获取或创建连接的树数据 */
  function ensureTree(connId: string): ConnectionTreeData {
    if (!treeMap.value[connId]) {
      treeMap.value[connId] = {
        rootNodes: [],
        rootTotal: 0,
        rootCursor: null,
        hasMoreRoot: false,
        rootLoadingMore: false,
        rootRequestId: 0,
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

  /** 与后端一致：忽略大小写排序，仅大小写不同时小写排在大写前。 */
  function compareNodeNames(left: string, right: string): number {
    const leftFolded = left.toLowerCase();
    const rightFolded = right.toLowerCase();
    if (leftFolded !== rightFolded) {
      return leftFolded < rightFolded ? -1 : 1;
    }
    if (left === right) return 0;
    return right < left ? -1 : 1;
  }

  /** 将直接定位得到的节点插入已排序列表，不改变服务端分页游标。 */
  function insertResolvedNode(nodes: ZkTreeNode[], node: ZkTreeNode): ZkTreeNode {
    const existing = nodes.find((item) => item.path === node.path);
    if (existing) return existing;

    const resolved: ZkTreeNode = {
      ...node,
      expanded: false,
      loading: false,
      children: [],
    };
    let low = 0;
    let high = nodes.length;
    while (low < high) {
      const middle = Math.floor((low + high) / 2);
      if (compareNodeNames(nodes[middle].name, resolved.name) <= 0) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    nodes.splice(low, 0, resolved);
    return resolved;
  }

  /** 线性合并两个有序页，并去掉直接定位节点与后续分页结果的重复项。 */
  function mergeSortedNodes(existing: ZkTreeNode[], incoming: ZkTreeNode[]): ZkTreeNode[] {
    const merged: ZkTreeNode[] = [];
    let left = 0;
    let right = 0;
    while (left < existing.length || right < incoming.length) {
      if (left >= existing.length) {
        merged.push(incoming[right++]);
        continue;
      }
      if (right >= incoming.length) {
        merged.push(existing[left++]);
        continue;
      }
      const current = existing[left];
      const next = incoming[right];
      if (current.path === next.path) {
        merged.push(current);
        left += 1;
        right += 1;
      } else if (compareNodeNames(current.name, next.name) <= 0) {
        merged.push(current);
        left += 1;
      } else {
        merged.push(next);
        right += 1;
      }
    }
    return merged;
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

    const stateKey = resolveRecentStateKey(connId);
    const recentNodes = recentNodesMap.value[stateKey] || [];
    const filtered = recentNodes.filter((node) => !isSameOrDescendant(node.path, missingPath));
    if (filtered.length !== recentNodes.length) {
      recentNodesMap.value[stateKey] = filtered;
      saveRecentToBackend(connId, stateKey);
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
    const requestId = ++tree.rootRequestId;
    tree.loading = true;
    tree.rootLoadingMore = false;
    try {
      const res = await zkApi.getChildren(connId, '/', false, 0, VIRTUAL_PAGE_SIZE);
      if (requestId !== tree.rootRequestId) return;
      tree.rootNodes = res.nodes
        .map((n) => ({
          ...n,
          expanded: false,
          loading: false,
          children: [],
        }));
      tree.rootTotal = res.total;
      tree.rootCursor = res.nextCursor
        ?? (res.nodes.length > 0 ? res.nodes[res.nodes.length - 1].name : null);
      tree.hasMoreRoot = res.hasMore ?? (res.nodes.length < res.total);
    } finally {
      if (requestId === tree.rootRequestId) {
        tree.loading = false;
      }
    }
  }

  /** 虚拟滚动阈值：超过此数量的子节点启用分页加载 */
  const VIRTUAL_PAGE_SIZE = 200;

  /** 分页加载更多根节点，避免一次请求触发大量 ZooKeeper 状态查询。 */
  async function loadMoreRootNodes(connId: string): Promise<void> {
    const tree = ensureTree(connId);
    if (!tree.hasMoreRoot || tree.rootLoadingMore) return;
    const requestId = tree.rootRequestId;
    tree.rootLoadingMore = true;
    try {
      const offset = tree.rootNodes.length;
      const res = await zkApi.getChildren(
        connId,
        '/',
        false,
        offset,
        VIRTUAL_PAGE_SIZE,
        tree.rootCursor,
      );
      if (requestId !== tree.rootRequestId) return;
      const newNodes = res.nodes
        .map((node) => ({
          ...node,
          expanded: false,
          loading: false,
          children: [],
        }));
      tree.rootNodes = mergeSortedNodes(tree.rootNodes, newNodes);
      tree.rootTotal = res.total;
      tree.rootCursor = res.nextCursor
        ?? (res.nodes.length > 0 ? res.nodes[res.nodes.length - 1].name : tree.rootCursor);
      tree.hasMoreRoot = res.hasMore ?? (tree.rootNodes.length < res.total);
    } finally {
      if (requestId === tree.rootRequestId) {
        tree.rootLoadingMore = false;
      }
    }
  }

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
      node.childrenCursor = res.nextCursor !== undefined
        ? res.nextCursor
        : (res.nodes.length > 0 ? res.nodes[res.nodes.length - 1].name : null);
      node.hasMoreChildren = res.hasMore ?? (res.total > res.nodes.length);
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
      const res = await zkApi.getChildren(
        connId,
        node.path,
        false,
        offset,
        VIRTUAL_PAGE_SIZE,
        node.childrenCursor,
      );
      const newNodes = res.nodes.map((n) => ({
        ...n,
        expanded: false,
        loading: false,
        children: [],
      }));
      node.children = mergeSortedNodes(node.children || [], newNodes);
      node.childrenOffset = offset + res.nodes.length;
      node.childrenTotal = res.total;
      node.childrenCursor = res.nextCursor !== undefined
        ? res.nextCursor
        : (res.nodes.length > 0 ? res.nodes[res.nodes.length - 1].name : null);
      node.hasMoreChildren = res.hasMore
        ?? ((node.childrenOffset ?? 0) < res.total);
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

      // 先查找已加载节点；未命中时直接按路径读取元数据，避免逐页扫描全部前序兄弟节点。
      let found = currentNodes.find((n) => n.path === accumulatedPath);
      if (!found) {
        try {
          const metadata = await zkApi.getNodeMetadata(connId, accumulatedPath);
          found = insertResolvedNode(currentNodes, metadata);
        } catch (error: unknown) {
          if (isNodeNotFoundError(error)) {
            await recoverMissingNode(connId, tree, accumulatedPath);
            return;
          }
          throw error;
        }
      }

      // 展开该节点
      if (found.hasChildren && !found.expanded) {
        await loadChildren(connId, found);
      }
      found.expanded = true;
      currentNodes = found.children || [];
    }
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
        node.childrenTotal = res.total;
        node.childrenOffset = res.nodes.length;
        node.childrenCursor = res.nextCursor
          ?? (res.nodes.length > 0 ? res.nodes[res.nodes.length - 1].name : null);
        node.hasMoreChildren = res.hasMore ?? (res.nodes.length < res.total);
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
    format: 'text' | 'base64',
  ): Promise<void> {
    await zkApi.updateNodeData(connId, path, { data, format });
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
    const stateKey = recentKeyByConnectionId.get(connId);
    recentKeyByConnectionId.delete(connId);
    if (!stateKey) return;

    const stillUsed = useConnectionStore().connections.some(
      (connection) => recentStateKey(connection.address, connection.port) === stateKey,
    );
    if (!stillUsed) {
      const timer = saveTimers.get(stateKey);
      if (timer) clearTimeout(timer);
      saveTimers.delete(stateKey);
      saveQueues.delete(stateKey);
      delete recentNodesMap.value[stateKey];
    }
  }

  return {
    treeMap,
    isEditing,
    recentNodesMap,
    getRecentNodes,
    loadRecentFromBackend,
    flushRecent,
    createParentPath,
    pendingDelete,
    ensureTree,
    getTree,
    loadRootNodes,
    loadMoreRootNodes,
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
