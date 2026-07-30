<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { ComponentPublicInstance } from 'vue';
import { useVirtualizer } from '@tanstack/vue-virtual';
import { useZkTree } from '@/composables/useZkTree';
import type { ZkTreeNode } from '@/types';

const props = defineProps<{
  node: ZkTreeNode;
  depth: number;
}>();

const emit = defineEmits<{
  (e: 'nodeclick', node: ZkTreeNode): void;
  (e: 'nodecontextmenu', node: ZkTreeNode, event: MouseEvent): void;
}>();

const { expandNode, loadMoreChildren, selectedNode } = useZkTree();

/** 虚拟滚动阈值：子节点超过此数量时启用虚拟列表 */
const VIRTUAL_THRESHOLD = 200;

/** 是否为本节点子列表启用虚拟滚动 */
const useVirtual = computed(() => {
  return (props.node.childrenTotal ?? 0) > VIRTUAL_THRESHOLD;
});

/** 是否为叶子节点 */
const isLeaf = computed(() => !props.node.hasChildren && !props.node.hasMoreChildren);

/** 是否选中 */
const isSelected = computed(
  () => selectedNode.value?.path === props.node.path,
);

/** 左侧缩进 */
const leftPadding = computed(() => `${props.depth * 16 + 8}px`);

// ============================================================
// 虚拟滚动
// ============================================================

const virtualParentRef = ref<HTMLElement | null>(null);
const virtualItems = computed(() => props.node.children || []);
let suppressAutoLoadUntil = 0;

const virtualizer = useVirtualizer(
  computed(() => ({
    count: virtualItems.value.length + (props.node.hasMoreChildren ? 1 : 0),
    getScrollElement: () => virtualParentRef.value,
    estimateSize: () => 26,
    overscan: 10,
  })),
);

/** 将展开后的真实行高反馈给虚拟列表，避免固定 26px 导致后续节点覆盖 */
function measureVirtualRow(element: Element | ComponentPublicInstance | null): void {
  if (element === null || element instanceof Element) {
    virtualizer.value.measureElement(element);
  }
}

/** 按虚拟列表的真实测量结果定位节点 */
function handleScrollToIndex(event: CustomEvent<number>): void {
  const index = event.detail;
  if (Number.isInteger(index) && index >= 0) {
    // 定位到直接解析出的节点时，不把程序化滚动误判为用户翻页。
    suppressAutoLoadUntil = performance.now() + 500;
    virtualizer.value.scrollToIndex(index, { align: 'center' });
  }
}

// 滚动接近底部时自动加载下一页
watch(
  () => virtualizer.value.range?.endIndex,
  (endIndex) => {
    if (endIndex == null) return;
    if (performance.now() < suppressAutoLoadUntil) return;
    const items = virtualItems.value;
    if (endIndex >= items.length - 10 && props.node.hasMoreChildren) {
      loadMoreChildren(props.node);
    }
  },
);

// ============================================================
// 事件处理
// ============================================================

async function handleToggle(event: MouseEvent): Promise<void> {
  event.stopPropagation();
  if (isLeaf.value) return;
  await expandNode(props.node);
}

function handleClick(): void {
  emit('nodeclick', props.node);
}

function handleContextMenu(event: MouseEvent): void {
  event.stopPropagation();
  emit('nodecontextmenu', props.node, event);
}
</script>

<template>
  <div class="tree-item-wrapper">
    <!-- 当前节点行 -->
    <div
      class="tree-item"
      :class="{
        'tree-item--selected': isSelected,
        'tree-item--leaf': isLeaf,
      }"
      :style="{ paddingLeft: leftPadding }"
      @click="handleClick"
      @contextmenu="handleContextMenu"
    >
      <!-- 展开/折叠图标 -->
      <span class="tree-item__toggle" @click="handleToggle">
        <svg
          v-if="!isLeaf && node.loading"
          class="tree-item__spin"
          width="10" height="10" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="2.5"
        >
          <circle cx="12" cy="12" r="10" stroke-dasharray="32" />
        </svg>
        <svg
          v-else-if="!isLeaf"
          width="10" height="10" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="2"
          class="tree-item__chevron"
          :class="{ 'tree-item__chevron--open': node.expanded }"
        >
          <polyline points="9 18 15 12 9 6" />
        </svg>
        <span v-else class="tree-item__toggle--empty" />
      </span>

      <!-- 节点图标 -->
      <span class="tree-item__icon">
        <svg v-if="node.path === '/'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M3 12L12 3l9 9" /><path d="M9 21V12h6v9" />
        </svg>
        <svg v-else-if="node.expanded" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
        </svg>
        <svg v-else width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z" /><polyline points="13 2 13 9 20 9" />
        </svg>
      </span>

      <!-- 节点名称 -->
      <span class="tree-item__name" :title="node.path">{{ node.name || '/' }}</span>

      <!-- 子节点数量 -->
      <span v-if="node.childrenTotal && node.childrenTotal > 0" class="tree-item__count">
        {{ node.childrenTotal }}
      </span>
      <span v-else-if="node.stat?.numChildren && node.stat.numChildren > 0" class="tree-item__count">
        {{ node.stat.numChildren }}
      </span>
    </div>

    <!-- ====== 虚拟滚动子列表（大量节点时） ====== -->
    <div
      v-if="node.expanded && useVirtual"
      ref="virtualParentRef"
      class="tree-item__virtual-container"
      @zk-scroll-to-index="handleScrollToIndex"
    >
      <div
        class="tree-item__virtual-inner"
        :style="{ height: virtualizer.getTotalSize() + 'px' }"
      >
        <div
          v-for="virtualRow in virtualizer.getVirtualItems()"
          :key="String(virtualRow.key)"
          class="tree-item__virtual-row"
          :data-index="virtualRow.index"
          :ref="measureVirtualRow"
          :style="{
            position: 'absolute',
            top: 0,
            left: 0,
            width: '100%',
            transform: `translateY(${virtualRow.start}px)`,
          }"
        >
          <!-- 正常子节点 -->
          <TreeItem
            v-if="virtualRow.index < virtualItems.length"
            :node="virtualItems[virtualRow.index]"
            :depth="depth + 1"
            @nodeclick="(n: ZkTreeNode) => emit('nodeclick', n)"
            @nodecontextmenu="(n: ZkTreeNode, e: MouseEvent) => emit('nodecontextmenu', n, e)"
          />
          <!-- 加载更多指示器 -->
          <div v-else class="tree-item__loading-more">
            <span v-if="node.loading" class="tree-item__loading-spinner" />
            <span v-else class="tree-item__loading-text">
              {{ node.childrenOffset?.toLocaleString() }} / {{ node.childrenTotal?.toLocaleString() }}
            </span>
          </div>
        </div>
      </div>
    </div>

    <!-- ====== 普通子列表（少量节点时） ====== -->
    <div
      v-else-if="node.expanded && node.children && node.children.length > 0"
      class="tree-item__children"
    >
      <TreeItem
        v-for="child in node.children"
        :key="child.path"
        :node="child"
        :depth="depth + 1"
        @nodeclick="(n: ZkTreeNode) => emit('nodeclick', n)"
        @nodecontextmenu="(n: ZkTreeNode, e: MouseEvent) => emit('nodecontextmenu', n, e)"
      />
    </div>
  </div>
</template>

<style scoped>
.tree-item-wrapper {
  user-select: none;
}

.tree-item {
  display: flex;
  align-items: center;
  height: 26px;
  padding-right: var(--space-2);
  cursor: pointer;
  transition: background var(--transition-fast);
  gap: 4px;
  border-left: 2px solid transparent;
}

.tree-item:hover {
  background: var(--bg-hover);
}

.tree-item--selected {
  background: var(--accent-dim);
  border-left-color: var(--accent-primary);
}

.tree-item--selected:hover {
  background: var(--accent-dim);
}

.tree-item__toggle {
  width: 16px;
  height: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--text-muted);
  cursor: pointer;
}

.tree-item__toggle--empty {
  width: 6px;
}

.tree-item__chevron {
  transition: transform var(--transition-normal);
}

.tree-item__chevron--open {
  transform: rotate(90deg);
}

.tree-item__spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

.tree-item__icon {
  width: 16px;
  height: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--accent-primary);
}

.tree-item--leaf .tree-item__icon {
  color: var(--text-muted);
}

.tree-item__name {
  font-family: var(--font-mono);
  font-size: var(--text-sm);
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
  min-width: 0;
}

.tree-item--selected .tree-item__name {
  color: var(--accent-primary);
}

.tree-item__count {
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--text-muted);
  background: var(--bg-elevated);
  padding: 0 4px;
  border-radius: var(--radius-sm);
  flex-shrink: 0;
}

.tree-item__children {
  overflow: hidden;
}

/* ====== 虚拟滚动容器 ====== */
.tree-item__virtual-container {
  max-height: 400px;
  overflow-y: auto;
  border-left: 1px solid var(--border-default);
  margin-left: 8px;
}

.tree-item__virtual-inner {
  position: relative;
  width: 100%;
}

.tree-item__virtual-row {
  box-sizing: border-box;
}

.tree-item__loading-more {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 26px;
  padding-left: 8px;
  font-size: var(--text-xs);
  color: var(--text-muted);
  font-family: var(--font-mono);
}

.tree-item__loading-text {
  opacity: 0.7;
}

.tree-item__loading-spinner {
  width: 12px;
  height: 12px;
  border: 2px solid var(--border-default);
  border-top-color: var(--accent-primary);
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}
</style>
