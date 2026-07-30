<script setup lang="ts">
import { useZkTree } from '@/composables/useZkTree';
import { useZkTreeStore } from '@/stores/zkTree';
import { useConnectionStore } from '@/stores/connection';
import ContextMenu from './ContextMenu.vue';
import TreeItem from './TreeItem.vue';
import type { ZkTreeNode, ContextMenuPosition, ContextMenuItem } from '@/types';
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue';
import { searchNodes } from '@/api/zkNode';

const {
  rootNodes,
  hasMoreRoot,
  rootLoadingMore,
  treeLoading,
  selectedNode,
  isEditing,
  recentNodes,
  loadMoreRoot,
  selectNode,
  refreshNode,
  getPathSegments,
  locateInTree,
} =
  useZkTree();
const connStore = useConnectionStore();
const treeStore = useZkTreeStore();

/** 刷新当前连接（重新连接） */
const reconnecting = ref(false);
async function handleReconnect(): Promise<void> {
  const connectionId = connStore.activeConnId;
  if (!connectionId) return;
  reconnecting.value = true;
  try {
    await treeStore.flushRecent(connectionId);
    await connStore.reconnect(connectionId);
  } catch {
    // 连接标签会保留为错误或断开状态，允许继续重试。
  } finally {
    const oldConnection = connStore.connections.find((connection) => connection.id === connectionId);
    if (!oldConnection || oldConnection.status === 'disconnected') {
      treeStore.clearTree(connectionId);
    }
    reconnecting.value = false;
  }
}

/** 搜索状态 */
const searchQuery = ref('');
const searchResults = ref<{ name: string; path: string; hasChildren: boolean }[]>([]);
const searching = ref(false);
const showSearchResults = ref(false);
let searchTimer: ReturnType<typeof setTimeout> | null = null;
let searchRequestId = 0;
let searchAbortController: AbortController | null = null;

/** 防抖搜索（300ms） */
function onSearchInput(): void {
  if (searchTimer) clearTimeout(searchTimer);
  searchAbortController?.abort();
  searchAbortController = null;
  const requestId = ++searchRequestId;
  const q = searchQuery.value.trim();
  if (!q) {
    searchResults.value = [];
    showSearchResults.value = false;
    searching.value = false;
    return;
  }
  searchTimer = setTimeout(async () => {
    searchTimer = null;
    const connectionId = connStore.activeConnId;
    if (!connectionId || searchQuery.value.trim() !== q) return;
    const rootPath = selectedNode.value?.path || '/';
    const abortController = new AbortController();
    searchAbortController = abortController;
    searching.value = true;
    try {
      const results = await searchNodes(
        connectionId,
        q,
        rootPath,
        5,
        50,
        abortController.signal,
      );
      if (requestId !== searchRequestId
          || connStore.activeConnId !== connectionId
          || searchQuery.value.trim() !== q
          || (selectedNode.value?.path || '/') !== rootPath) {
        return;
      }
      searchResults.value = results;
      showSearchResults.value = true;
    } catch {
      if (requestId === searchRequestId) {
        searchResults.value = [];
      }
    } finally {
      if (searchAbortController === abortController) {
        searchAbortController = null;
      }
      if (requestId === searchRequestId) {
        searching.value = false;
      }
    }
  }, 300);
}

/** 点击搜索结果 → 展示详情 + 左侧树定位 */
async function handleSearchResultClick(item: { name: string; path: string }): Promise<void> {
  showSearchResults.value = false;
  searchQuery.value = '';
  if (isEditing.value && selectedNode.value?.path !== item.path) {
    if (!confirm('正在修改内容，确认丢弃修改并切换到该节点？')) return;
  }
  await selectNode({
    name: item.name,
    path: item.path,
    hasChildren: false,
    stat: null as never,
  } as ZkTreeNode);
  // 在左侧树中展开路径并滚动到对应节点
  await locateInTree();
}

/** 搜索框失焦延迟关闭下拉 */
function onSearchBlur(): void {
  window.setTimeout(() => { showSearchResults.value = false; }, 150);
}

/** 右键菜单状态 */
const contextMenuVisible = ref(false);
const contextMenuPosition = ref<ContextMenuPosition>({ x: 0, y: 0 });
const contextMenuNode = ref<ZkTreeNode | null>(null);

/** 右键菜单项 */
const contextMenuItems = ref<ContextMenuItem[]>([]);

/** 上次点击的树区域右键事件（用于空白区域右键） */
function handleTreeAreaContextMenu(event: MouseEvent): void {
  // 创建虚拟根节点用于上下文菜单
  const rootNode: ZkTreeNode = {
    name: '/',
    path: '/',
    hasChildren: rootNodes.value.length > 0,
    stat: null as never,
  };
  handleNodeContextMenu(rootNode, event);
}

/** 最近访问列表是否展开 */
const showRecentList = ref(false);

/** 点击外部关闭最近访问下拉 */
function onDocClick(e: MouseEvent): void {
  if (!showRecentList.value) return;
  const wrap = (e.target as HTMLElement).closest('.tree-panel__recent-wrap');
  if (!wrap) showRecentList.value = false;
}

onMounted(() => document.addEventListener('mousedown', onDocClick, true));
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocClick, true);
  if (searchTimer) clearTimeout(searchTimer);
  searchAbortController?.abort();
  searchAbortController = null;
  searchRequestId += 1;
});

/** 当前路径面包屑 */
const pathSegments = computed(() => {
  if (selectedNode.value) return getPathSegments(selectedNode.value);
  return [{ name: '/', path: '/' }];
});

/** 监听活跃连接变化 */
watch(
  () => connStore.activeConnId,
  () => {
    if (searchTimer) clearTimeout(searchTimer);
    searchAbortController?.abort();
    searchAbortController = null;
    searchRequestId += 1;
    searchQuery.value = '';
    searchResults.value = [];
    showSearchResults.value = false;
    searching.value = false;
  },
);

/** 面包屑点击 — 切换到对应路径的节点 */
function handleBreadcrumbClick(seg: { name: string; path: string }): void {
  if (selectedNode.value?.path === seg.path) return;
  if (isEditing.value) {
    if (!confirm('正在修改内容，确认丢弃修改并切换到该节点？')) return;
  }
  selectNode({
    name: seg.name,
    path: seg.path,
    hasChildren: false,
    stat: null as never,
  } as ZkTreeNode);
}

/** 点击最近访问条目 — 跳转到该节点 */
function handleRecentClick(item: { name: string; path: string }): void {
  showRecentList.value = false;
  handleBreadcrumbClick(item);
}

/** 树节点点击 — 编辑模式下提示确认 */
function handleNodeClick(node: ZkTreeNode): void {
  if (isEditing.value && selectedNode.value?.path !== node.path) {
    if (!confirm('正在修改内容，确认丢弃修改并切换到该节点？')) return;
  }
  selectNode(node);
}

/** 处理树节点右键 */
function handleNodeContextMenu(node: ZkTreeNode, event: MouseEvent): void {
  event.preventDefault();
  event.stopPropagation();

  contextMenuNode.value = node;
  contextMenuPosition.value = { x: event.clientX, y: event.clientY };

  contextMenuItems.value = [
    { label: '新建子节点', action: 'create' },
    {
      label: '删除节点',
      action: 'delete',
      disabled: node.path === '/',
    },
    { label: '复制路径', action: 'copyPath' },
    { label: '', action: '', divider: true },
    { label: '刷新', action: 'refresh' },
  ];

  contextMenuVisible.value = true;
}

/** 菜单项操作 */
async function handleMenuAction(action: string): Promise<void> {
  contextMenuVisible.value = false;

  const node = contextMenuNode.value;
  if (!node) return;

  switch (action) {
    case 'create': {
      // 通知右侧面板显示创建表单
      useZkTreeStore().createParentPath = node.path;
      break;
    }
    case 'delete': {
      useZkTreeStore().pendingDelete = {
        path: node.path,
        name: node.name,
        numChildren: node.stat?.numChildren ?? 0,
      };
      break;
    }
    case 'copyPath': {
      try {
        await navigator.clipboard.writeText(node.path);
      } catch {
        // 降级方案
        const textarea = document.createElement('textarea');
        textarea.value = node.path;
        document.body.appendChild(textarea);
        textarea.select();
        document.execCommand('copy');
        document.body.removeChild(textarea);
      }
      break;
    }
    case 'refresh': {
      await refreshNode(node);
      break;
    }
  }
}

defineExpose({
  handleNodeContextMenu,
});
</script>

<template>
  <div class="tree-panel">
    <!-- 头部：面包屑 + 历史 -->
    <div class="tree-panel__path">
      <div class="breadcrumb">
        <template v-for="(seg, idx) in pathSegments" :key="seg.path">
          <span class="breadcrumb__sep" v-if="idx > 0">/</span>
          <span
            class="breadcrumb__item"
            :class="{ 'breadcrumb__item--active': seg.path === selectedNode?.path }"
            @click="handleBreadcrumbClick(seg)"
          >{{ seg.name }}</span>
        </template>
      </div>
      <div class="tree-panel__recent-wrap">
        <button
          class="tree-panel__recent-btn"
          data-tooltip="刷新连接"
          :disabled="reconnecting"
          @click.stop="handleReconnect"
        >
          <svg
            width="14" height="14" viewBox="0 0 24 24"
            fill="none" stroke="currentColor" stroke-width="2"
            :class="{ 'tree-panel__spin-icon': reconnecting }"
          >
            <polyline points="23 4 23 10 17 10" />
            <polyline points="1 20 1 14 7 14" />
            <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15" />
          </svg>
        </button>
        <button
          class="tree-panel__recent-btn"
          data-tooltip="最近访问"
          @click.stop="showRecentList = !showRecentList"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <circle cx="12" cy="12" r="10" />
            <polyline points="12 6 12 12 16 14" />
          </svg>
        </button>
        <!-- 下拉列表 -->
        <div v-if="showRecentList && recentNodes.length > 0" class="recent-dropdown">
          <div class="recent-dropdown__header">最近访问</div>
          <button
            v-for="item in recentNodes"
            :key="item.path"
            class="recent-dropdown__item"
            @click="handleRecentClick(item)"
          >
            <span class="recent-dropdown__name">{{ item.name }}</span>
            <span class="recent-dropdown__path">{{ item.path }}</span>
          </button>
        </div>
      </div>
    </div>

    <!-- 搜索栏 -->
    <div class="tree-panel__search">
      <input
        v-model="searchQuery"
        class="tree-panel__search-input"
        :placeholder="`在 ${selectedNode?.path || '/'} 下搜索…`"
        @input="onSearchInput"
        @focus="searchResults.length > 0 && (showSearchResults = true)"
        @blur="onSearchBlur"
      />
      <span v-if="searching" class="tree-panel__search-spinner" />
      <!-- 搜索结果下拉 -->
      <div v-if="showSearchResults && searchResults.length > 0" class="tree-panel__search-results">
        <button
          v-for="item in searchResults"
          :key="item.path"
          class="tree-panel__search-item"
          @click="handleSearchResultClick(item)"
        >
          <span class="tree-panel__search-name">{{ item.name }}</span>
          <span class="tree-panel__search-path">{{ item.path }}</span>
        </button>
      </div>
    </div>

    <!-- 树内容 -->
    <div class="tree-panel__content" @contextmenu="handleTreeAreaContextMenu">
      <div v-if="treeLoading" class="tree-panel__loading">加载中…</div>
      <div v-else-if="rootNodes.length === 0" class="tree-panel__empty">
        暂无连接
      </div>
      <div v-else class="tree-panel__tree">
        <TreeItem
          v-for="node in rootNodes"
          :key="node.path"
          :node="node"
          :depth="0"
          @nodeclick="handleNodeClick"
          @nodecontextmenu="handleNodeContextMenu"
        />
        <button
          v-if="hasMoreRoot"
          class="tree-panel__load-more-root"
          :disabled="rootLoadingMore"
          @click.stop="loadMoreRoot"
        >
          {{ rootLoadingMore ? '加载中…' : '加载更多根节点' }}
        </button>
      </div>
    </div>

    <!-- 右键菜单 -->
    <Teleport to="body">
      <ContextMenu
        :visible="contextMenuVisible"
        :position="contextMenuPosition"
        :items="contextMenuItems"
        @action="handleMenuAction"
        @close="contextMenuVisible = false"
      />
    </Teleport>
  </div>
</template>

<style scoped>
.tree-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--bg-primary);
}

.tree-panel__path {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  border-bottom: 1px solid var(--border-default);
  background: var(--bg-surface);
  flex-shrink: 0;
}

.breadcrumb {
  display: flex;
  align-items: center;
  flex: 1;
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--text-secondary);
  overflow-x: auto;
  white-space: nowrap;
}

.breadcrumb__sep {
  margin: 0 2px;
  color: var(--text-muted);
}

.breadcrumb__item {
  padding: 1px var(--space-1);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background var(--transition-fast), color var(--transition-fast);
}

.breadcrumb__item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.breadcrumb__item--active {
  color: var(--accent-primary);
  cursor: default;
}

.breadcrumb__item--active:hover {
  background: transparent;
  color: var(--accent-primary);
}

/* === 搜索 === */
.tree-panel__search {
  position: relative;
  padding: var(--space-1) var(--space-2);
  border-bottom: 1px solid var(--border-default);
}

.tree-panel__search-input {
  width: 100%;
  padding: var(--space-1) var(--space-2);
  height: 26px;
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--text-primary);
  background: var(--bg-surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  outline: none;
  transition: border-color var(--transition-fast);
}

.tree-panel__search-input:focus {
  border-color: var(--accent-primary);
}

.tree-panel__search-input::placeholder {
  color: var(--text-muted);
}

.tree-panel__search-spinner {
  position: absolute;
  right: var(--space-3);
  top: 50%;
  transform: translateY(-50%);
  width: 12px;
  height: 12px;
  border: 2px solid var(--border-default);
  border-top-color: var(--accent-primary);
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

@keyframes spin {
  to { transform: translateY(-50%) rotate(360deg); }
}

.tree-panel__search-results {
  position: absolute;
  left: var(--space-2);
  right: var(--space-2);
  top: 100%;
  max-height: 340px;
  overflow-y: auto;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  z-index: 50;
  min-width: 320px;
}

.tree-panel__search-item {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  width: 100%;
  padding: var(--space-1) var(--space-3);
  font-size: var(--text-sm);
  color: var(--text-primary);
  background: transparent;
  border: none;
  cursor: pointer;
  text-align: left;
  justify-content: flex-start;
  transition: background var(--transition-fast);
}

.tree-panel__search-item:hover {
  background: var(--bg-hover);
}

.tree-panel__search-name {
  font-family: var(--font-mono);
  color: var(--accent-primary);
  flex-shrink: 0;
  white-space: nowrap;
}

.tree-panel__search-path {
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--text-muted);
  word-break: break-all;
}

.tree-panel__content {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
}

.tree-panel__loading,
.tree-panel__empty {
  padding: var(--space-4);
  font-size: var(--text-sm);
  color: var(--text-muted);
  text-align: center;
}

.tree-panel__tree {
  padding: var(--space-1) 0;
}

.tree-panel__load-more-root {
  display: block;
  width: calc(100% - var(--space-4));
  margin: var(--space-2);
  padding: var(--space-2);
  color: var(--accent-primary);
  background: var(--bg-surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.tree-panel__load-more-root:hover:not(:disabled) {
  background: var(--bg-hover);
}

.tree-panel__load-more-root:disabled {
  opacity: 0.6;
  cursor: wait;
}

/* === 最近访问 === */
.tree-panel__recent-wrap {
  position: relative;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 2px;
}

.tree-panel__recent-btn {
  width: 22px;
  height: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background var(--transition-fast);
}

.tree-panel__recent-btn:hover {
  color: var(--accent-primary);
  background: var(--bg-hover);
}

.tree-panel__recent-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.tree-panel__spin-icon {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.recent-dropdown {
  position: absolute;
  right: 0;
  top: 100%;
  margin-top: 4px;
  width: 420px;
  max-height: 420px;
  overflow-y: auto;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  z-index: 50;
  animation: ctxMenuFadeIn 100ms ease;
}

.recent-dropdown__header {
  padding: var(--space-1) var(--space-3);
  font-size: var(--text-xs);
  font-weight: 600;
  color: var(--text-muted);
  border-bottom: 1px solid var(--border-default);
}

.recent-dropdown__item {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  width: 100%;
  padding: var(--space-1) var(--space-3);
  font-size: var(--text-sm);
  color: var(--text-primary);
  background: transparent;
  border: none;
  cursor: pointer;
  text-align: left;
  justify-content: flex-start;
  transition: background var(--transition-fast);
}

.recent-dropdown__item:hover {
  background: var(--bg-hover);
}

.recent-dropdown__name {
  font-family: var(--font-mono);
  color: var(--accent-primary);
  flex-shrink: 0;
}

.recent-dropdown__path {
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--text-muted);
  word-break: break-all;
}
</style>
