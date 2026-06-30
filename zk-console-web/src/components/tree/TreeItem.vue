<script setup lang="ts">
import { computed } from 'vue';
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

const { expandNode, selectedNode } = useZkTree();

/** 是否为叶子节点 */
const isLeaf = computed(() => !props.node.hasChildren);

/** 是否选中 */
const isSelected = computed(
  () => selectedNode.value?.path === props.node.path,
);

/** 左侧缩进 */
const leftPadding = computed(() => `${props.depth * 16 + 8}px`);

/** 处理展开/折叠 */
async function handleToggle(event: MouseEvent): Promise<void> {
  event.stopPropagation();
  if (isLeaf.value) return;
  await expandNode(props.node);
}

/** 处理点击 — 发射带节点引用的事件 */
function handleClick(): void {
  emit('nodeclick', props.node);
}

/** 处理右键 — 发射带节点引用和原始事件的事件 */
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
          width="10"
          height="10"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2.5"
        >
          <circle cx="12" cy="12" r="10" stroke-dasharray="32" />
        </svg>
        <svg
          v-else-if="!isLeaf"
          width="10"
          height="10"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
          class="tree-item__chevron"
          :class="{ 'tree-item__chevron--open': node.expanded }"
        >
          <polyline points="9 18 15 12 9 6" />
        </svg>
        <span v-else class="tree-item__toggle--empty" />
      </span>

      <!-- 节点图标 -->
      <span class="tree-item__icon">
        <svg
          v-if="node.path === '/'"
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
        >
          <path d="M3 12L12 3l9 9" />
          <path d="M9 21V12h6v9" />
        </svg>
        <svg
          v-else-if="node.expanded"
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
        >
          <path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
        </svg>
        <svg
          v-else
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
        >
          <path d="M13 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z" />
          <polyline points="13 2 13 9 20 9" />
        </svg>
      </span>

      <!-- 节点名称 -->
      <span class="tree-item__name" :title="node.path">{{ node.name || '/' }}</span>

      <!-- 子节点数量 -->
      <span v-if="node.stat?.numChildren > 0" class="tree-item__count">
        {{ node.stat.numChildren }}
      </span>
    </div>

    <!-- 子节点（动画展开） -->
    <div
      v-if="node.expanded && node.children && node.children.length > 0"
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
  from {
    transform: rotate(0deg);
  }
  to {
    transform: rotate(360deg);
  }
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
</style>
