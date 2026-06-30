import { ref, computed } from 'vue';
import { useZkTreeStore } from '@/stores/zkTree';
import { useConnectionStore } from '@/stores/connection';
import { storeToRefs } from 'pinia';
import type { ZkTreeNode } from '@/types';

/**
 * ZK 树操作组合式函数
 * 封装树 store 操作，自动绑定当前活跃连接
 */
export function useZkTree() {
  const treeStore = useZkTreeStore();
  const connStore = useConnectionStore();
  const { activeConnId } = storeToRefs(connStore);

  /** 当前连接的树数据 */
  const currentTree = computed(() => {
    if (!activeConnId.value) return null;
    return treeStore.getTree(activeConnId.value);
  });

  /** 当前连接的根节点 */
  const rootNodes = computed(() => currentTree.value?.rootNodes ?? []);

  /** 当前选中的节点 */
  const selectedNode = computed(() => currentTree.value?.selectedNode ?? null);

  /** 当前选中节点的数据 */
  const selectedNodeData = computed(
    () => currentTree.value?.selectedNodeData ?? null,
  );

  /** 树加载状态 */
  const treeLoading = computed(() => currentTree.value?.loading ?? false);

  /** 数据加载状态 */
  const dataLoading = computed(() => currentTree.value?.dataLoading ?? false);

  /** 当前连接是否处于编辑模式 */
  const { isEditing } = storeToRefs(treeStore);

  /** 最近访问节点列表（按当前连接隔离） */
  const recentNodes = computed(() => {
    if (!activeConnId.value) return [];
    return treeStore.getRecentNodes(activeConnId.value);
  });

  /** 创建节点父路径（null 表示不显示创建表单） */
  const createParentPath = computed(() => treeStore.createParentPath);

  /** 上一级加载中 */
  const loading = ref(false);

  /** 确保连接已初始化 */
  function ensureConnId(): string | null {
    if (!activeConnId.value) return null;
    return activeConnId.value;
  }

  /** 加载根节点 */
  async function loadRoot(): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    loading.value = true;
    try {
      await treeStore.loadRootNodes(connId);
    } finally {
      loading.value = false;
    }
  }

  /** 懒加载子节点 */
  async function expandNode(node: ZkTreeNode): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    if (node.expanded) {
      treeStore.toggleNode(node);
      return;
    }
    await treeStore.loadChildren(connId, node);
  }

  /** 选中节点 */
  async function selectNode(node: ZkTreeNode): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.selectNode(connId, node);
  }

  /** 获取面包屑路径 */
  function getPathSegments(node: ZkTreeNode): { name: string; path: string }[] {
    return treeStore.getPathSegments(node);
  }

  /** 刷新节点 */
  async function refreshNode(node: ZkTreeNode): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.refreshNode(connId, node);
  }

  /** 刷新节点数据 + 子节点列表 */
  async function refreshNodeData(): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    const tree = treeStore.getTree(connId);
    const node = tree.selectedNode;
    if (node) {
      await treeStore.refreshNode(connId, node);
    }
    await treeStore.refreshNodeData(connId);
  }

  /** 创建节点 */
  async function createNode(
    parentPath: string,
    name: string,
    data: string,
    mode: 'PERSISTENT' | 'EPHEMERAL',
  ): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.createNodeUnder(connId, parentPath, name, data, mode);
  }

  /** 更新节点数据 */
  async function updateNodeData(path: string, data: string): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.updateNodeDataAction(connId, path, data);
  }

  /** 删除节点 */
  async function deleteNode(
    path: string,
    recursive: boolean = false,
  ): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.deleteNodeAction(connId, path, recursive);
  }

  return {
    // 响应式状态
    rootNodes,
    selectedNode,
    selectedNodeData,
    treeLoading,
    dataLoading,
    loading,
    // 操作
    loadRoot,
    expandNode,
    selectNode,
    getPathSegments,
    refreshNode,
    refreshNodeData,
    createNode,
    updateNodeData,
    deleteNode,
    isEditing,
    recentNodes,
    createParentPath,
  };
}
