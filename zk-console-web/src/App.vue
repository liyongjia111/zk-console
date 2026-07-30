<script setup lang="ts">
import { watch, onMounted, ref, onBeforeUnmount } from 'vue';
import { useConnectionStore } from '@/stores/connection';
import { useZkTreeStore } from '@/stores/zkTree';
import * as connApi from '@/api/connection';
import ConnectionBar from '@/components/connection/ConnectionBar.vue';
import TreeNodePanel from '@/components/tree/TreeNodePanel.vue';
import NodeDetailPanel from '@/components/editor/NodeDetailPanel.vue';

const connStore = useConnectionStore();
const treeStore = useZkTreeStore();
const AUTO_CONNECT_CONCURRENCY = 4;

// ============================================================
// 分割条拖拽
// ============================================================

const MIN_WIDTH = 240;
const MAX_WIDTH = 600;

/** 从 localStorage 恢复或使用默认值 */
function loadTreeWidth(): number {
  const saved = localStorage.getItem('zk-tree-width');
  if (saved) {
    const v = parseInt(saved, 10);
    if (!isNaN(v) && v >= MIN_WIDTH && v <= MAX_WIDTH) return v;
  }
  return 360; // 默认值
}

const treeWidth = ref(loadTreeWidth());
const dragging = ref(false);

function onDividerMousedown(e: MouseEvent): void {
  e.preventDefault();
  dragging.value = true;
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';
}

function onMouseMove(e: MouseEvent): void {
  if (!dragging.value) return;
  const newWidth = Math.min(MAX_WIDTH, Math.max(MIN_WIDTH, e.clientX));
  treeWidth.value = newWidth;
}

function onMouseUp(): void {
  if (!dragging.value) return;
  dragging.value = false;
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
  localStorage.setItem('zk-tree-width', String(treeWidth.value));
}

onMounted(() => {
  document.addEventListener('mousemove', onMouseMove);
  document.addEventListener('mouseup', onMouseUp);
});

onBeforeUnmount(() => {
  document.removeEventListener('mousemove', onMouseMove);
  document.removeEventListener('mouseup', onMouseUp);
});

// ============================================================
// 连接管理
// ============================================================

/** 启动时自动加载已保存的连接配置并尝试连接 */
onMounted(async () => {
  try {
    const configs = await connApi.loadConfig();
    // 使用固定并发恢复连接，避免多个离线地址按超时时间串行阻塞启动。
    let nextConfigIndex = 0;
    const workerCount = Math.min(AUTO_CONNECT_CONCURRENCY, configs.length);
    await Promise.all(Array.from({ length: workerCount }, async () => {
      while (nextConfigIndex < configs.length) {
        const cfg = configs[nextConfigIndex++];
        try {
          const connectionId = await connStore.addConnection(
            cfg.address,
            cfg.port,
            cfg.name,
            undefined,
            undefined,
            false,
          );
          // 首个成功连接立即可用，其余自动连接完成时不反复触发整棵根树加载。
          if (!connStore.activeConnId && !connectionId.startsWith('temp-')) {
            connStore.setActiveConnection(connectionId);
          }
        } catch (e) {
          console.warn(`自动连接失败: ${cfg.address}:${cfg.port}`, e);
          connStore.addSavedConnection(cfg.address, cfg.port, cfg.name);
        }
      }
    }));
  } catch {
    // 加载配置失败则静默跳过
  }

  // 所有连接就绪后启动 WebSocket
  connStore.startHealthCheck();
});

/** 当活跃连接变化时加载根节点 + 最近访问 */
watch(
  () => connStore.activeConnId,
  (newId) => {
    const connection = connStore.connections.find((item) => item.id === newId);
    if (newId && connection && connection.status !== 'disconnected') {
      treeStore.loadRootNodes(newId);
      treeStore.loadRecentFromBackend(newId);
    }
  },
  { immediate: true },
);
</script>

<template>
  <div class="app-shell">
    <ConnectionBar />
    <div class="main-panel">
      <TreeNodePanel class="main-panel__tree" :style="{ width: treeWidth + 'px' }" />
      <div
        class="main-panel__divider"
        :class="{ 'main-panel__divider--active': dragging }"
        @mousedown="onDividerMousedown"
      />
      <NodeDetailPanel class="main-panel__detail" />
    </div>
  </div>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--bg-primary);
}

.main-panel {
  flex: 1;
  display: flex;
  overflow: hidden;
  min-height: 0;
}

.main-panel__tree {
  flex-shrink: 0;
  overflow: hidden;
}

.main-panel__divider {
  width: 3px;
  background: var(--border-default);
  flex-shrink: 0;
  cursor: col-resize;
  transition: background var(--transition-fast);
}

.main-panel__divider:hover,
.main-panel__divider--active {
  background: var(--accent-primary);
}

.main-panel__detail {
  flex: 1;
  min-width: 0;
  overflow: hidden;
}
</style>
