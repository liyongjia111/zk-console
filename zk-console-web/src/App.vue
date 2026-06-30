<script setup lang="ts">
import { watch, onMounted } from 'vue';
import { useConnectionStore } from '@/stores/connection';
import { useZkTreeStore } from '@/stores/zkTree';
import * as connApi from '@/api/connection';
import ConnectionBar from '@/components/connection/ConnectionBar.vue';
import TreeNodePanel from '@/components/tree/TreeNodePanel.vue';
import NodeDetailPanel from '@/components/editor/NodeDetailPanel.vue';

const connStore = useConnectionStore();
const treeStore = useZkTreeStore();

/** 启动时自动加载已保存的连接配置并尝试连接 */
onMounted(async () => {
  try {
    const configs = await connApi.loadConfig();
    // 先建立所有连接，再启动 WebSocket
    for (const cfg of configs) {
      try {
        await connStore.addConnection(cfg.address, cfg.port, cfg.name);
      } catch (e) {
        console.warn(`自动连接失败: ${cfg.address}:${cfg.port}`, e);
        connStore.addSavedConnection(cfg.address, cfg.port, cfg.name);
      }
    }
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
    if (newId) {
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
      <TreeNodePanel class="main-panel__tree" />
      <div class="main-panel__divider" />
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
  width: var(--tree-width);
  min-width: var(--min-tree-width);
  max-width: var(--max-tree-width);
  overflow: hidden;
}

.main-panel__divider {
  width: 1px;
  background: var(--border-default);
  flex-shrink: 0;
  cursor: col-resize;
  transition: background var(--transition-fast);
}

.main-panel__divider:hover {
  background: var(--accent-primary);
}

.main-panel__detail {
  flex: 1;
  min-width: 0;
  overflow: hidden;
}
</style>
