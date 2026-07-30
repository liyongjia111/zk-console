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
  const hasMoreRoot = computed(() => currentTree.value?.hasMoreRoot ?? false);
  const rootLoadingMore = computed(() => currentTree.value?.rootLoadingMore ?? false);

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

  /** 加载更多根节点 */
  async function loadMoreRoot(): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.loadMoreRootNodes(connId);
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

  /** 加载更多子节点（分页滚动） */
  async function loadMoreChildren(node: ZkTreeNode): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.loadMoreChildren(connId, node);
  }

  /** 选中节点 */
  async function selectNode(node: ZkTreeNode): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.selectNode(connId, node);
  }

  /** 在树中定位当前选中节点（展开路径 + 分页加载 + 滚动到视窗中央） */
  async function locateInTree(): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    const tree = treeStore.getTree(connId);
    const path = tree.selectedNode?.path;
    if (!path) return;

    await treeStore.locateInTree(connId);

    // 从 store 中找父节点和目标在 children 中的索引
    const parts = path.split('/').filter(Boolean);
    const parentPath = '/' + parts.slice(0, -1).join('/');
    const parentNode = parentPath === '/'
      ? null
      : (() => { for (const r of tree.rootNodes) { const f = findNodeInTree(r, parentPath); if (f) return f; } return null; })();
    const targetIndex = parentNode?.children
      ? parentNode.children.findIndex((n) => n.path === path)
      : tree.rootNodes.findIndex((n) => n.path === path);

    // 1) 如果目标在虚拟滚动容器中，先滚到对应位置让虚拟渲染出该行
    if (targetIndex >= 0 && parentNode) {
      // 找到父节点对应的 DOM，然后找其虚拟容器
      const parentEl = findRenderedNodeName(parentPath);
      const parentTreeItem = parentEl?.closest('.tree-item');
      const virtualContainer = parentTreeItem?.parentElement?.querySelector('.tree-item__virtual-container') as HTMLElement | null;

      if (virtualContainer) {
        // 交给虚拟列表依据动态测量后的真实行高完成定位
        virtualContainer.dispatchEvent(
          new CustomEvent<number>('zk-scroll-to-index', { detail: targetIndex }),
        );
        // 等虚拟滚动渲染
        await new Promise((r) => requestAnimationFrame(r));
        await new Promise((r) => requestAnimationFrame(r));
      }
    }

    // 2) 从 DOM 精确定位并居中
    const el = findRenderedNodeName(path);
    const treeItem = el?.closest('.tree-item') as HTMLElement | null;
    if (!treeItem) return;

    const treeContent = treeItem.closest('.tree-panel__content') as HTMLElement | null;
    if (treeContent) {
      const tcRect = treeContent.getBoundingClientRect();
      const itemRect = treeItem.getBoundingClientRect();
      const itemCenter = (itemRect.top + itemRect.bottom) / 2;
      const tcCenter = (tcRect.top + tcRect.bottom) / 2;
      treeContent.scrollBy({ top: itemCenter - tcCenter, behavior: 'smooth' });
    }
  }

  /** 按属性值比较查找已渲染节点，避免节点路径进入 CSS 选择器。 */
  function findRenderedNodeName(path: string): HTMLElement | null {
    const elements = document.querySelectorAll<HTMLElement>('.tree-item__name[title]');
    for (const element of elements) {
      if (element.getAttribute('title') === path) {
        return element;
      }
    }
    return null;
  }

  /** 递归在树中查找节点 */
  function findNodeInTree(root: ZkTreeNode, targetPath: string): ZkTreeNode | null {
    if (root.path === targetPath) return root;
    if (root.children) {
      for (const child of root.children) {
        const found = findNodeInTree(child, targetPath);
        if (found) return found;
      }
    }
    return null;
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
  async function updateNodeData(
    path: string,
    data: string,
    format: 'text' | 'base64',
  ): Promise<void> {
    const connId = ensureConnId();
    if (!connId) return;
    await treeStore.updateNodeDataAction(connId, path, data, format);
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
    hasMoreRoot,
    rootLoadingMore,
    selectedNode,
    selectedNodeData,
    treeLoading,
    dataLoading,
    loading,
    // 操作
    loadRoot,
    loadMoreRoot,
    expandNode,
    loadMoreChildren,
    selectNode,
    locateInTree,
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
