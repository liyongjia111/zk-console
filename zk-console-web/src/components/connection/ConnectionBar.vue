<script setup lang="ts">
import { ref } from 'vue';
import { useZkConnection } from '@/composables/useZkConnection';
import { loadConfig, saveConfig } from '@/api/connection';

const {
  connections,
  activeConnId,
  showAddDialog,
  addForm,
  addError,
  savedConfigs,
  openAddDialog,
  closeAddDialog,
  submitAddConnection,
  fillFromConfig,
  setActive,
  disconnect,
  reconnect,
} = useZkConnection();

/** 是否展开高级选项 */
const showAdvanced = ref(false);

/** 重命名状态 */
const renamingId = ref<string | null>(null);
const renameValue = ref('');

function startRename(connId: string, currentName: string): void {
  renamingId.value = connId;
  renameValue.value = currentName;
}

function finishRename(): void {
  if (!renamingId.value) return;
  const conn = connections.value.find((c) => c.id === renamingId.value);
  if (conn && renameValue.value.trim()) {
    conn.name = renameValue.value.trim();
    // 保存到配置并刷新历史列表
    const configs = connections.value
      .filter((c) => c.status === 'connected' || c.status === 'connecting')
      .map((c) => ({ address: c.address, port: c.port, name: c.name }));
    saveConfig(configs).then(() => loadConfig().then((list) => { savedConfigs.value = list; }));
  }
  renamingId.value = null;
}

function cancelRename(): void {
  renamingId.value = null;
}

/** 处理 tab 点击：断开的连接触发重连 */
function handleTabClick(connId: string, status: string): void {
  if (status === 'disconnected') {
    void reconnect(connId);
  } else {
    setActive(connId);
  }
}

/** 状态点颜色 */
function statusColor(status: string): string {
  // 正常状态（Curator: CONNECTED / RECONNECTED / READ_ONLY）
  if (status === 'connected' || status === 'reconnected' || status === 'read_only') {
    return 'var(--status-connected)';
  }
  // 异常状态（Curator: LOST / SUSPENDED）
  if (status === 'error' || status === 'lost' || status === 'suspended') {
    return 'var(--status-error)';
  }
  // 过渡状态
  if (status === 'connecting') {
    return 'var(--status-connecting)';
  }
  return 'var(--status-disconnected)';
}
</script>

<template>
  <div class="conn-bar">
    <button class="conn-bar__add-btn" data-tooltip="新建连接" @click="openAddDialog">
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
        <line x1="12" y1="5" x2="12" y2="19" />
        <line x1="5" y1="12" x2="19" y2="12" />
      </svg>
    </button>
    <div class="conn-bar__tabs">
      <div
        v-for="conn in connections"
        :key="conn.id"
        class="conn-tab"
        :class="{
          'conn-tab--active': conn.id === activeConnId,
          'conn-tab--disconnected': conn.status === 'disconnected',
        }"
        :data-tooltip="`${conn.address}:${conn.port}`"
        role="tab"
        tabindex="0"
        :aria-selected="conn.id === activeConnId"
        @click="handleTabClick(conn.id, conn.status)"
        @keydown.enter.self.prevent="handleTabClick(conn.id, conn.status)"
        @keydown.space.self.prevent="handleTabClick(conn.id, conn.status)"
        @contextmenu.prevent
      >
        <span
          class="conn-tab__status"
          :style="{ backgroundColor: statusColor(conn.status) }"
        />
        <span class="conn-tab__name" v-if="renamingId !== conn.id" @dblclick.stop="startRename(conn.id, conn.name)">{{ conn.name }}</span>
        <input
          v-else
          ref="renameInput"
          v-model="renameValue"
          class="conn-tab__rename-input"
          @keyup.enter="finishRename"
          @keyup.escape="cancelRename"
          @blur="finishRename"
          @click.stop
        />
        <button
          class="conn-tab__close"
          @click.stop="disconnect(conn.id)"
          title="关闭连接"
        >
          <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>
    </div>

    <!-- 新建连接对话框 -->
    <Teleport to="body">
      <div v-if="showAddDialog" class="conn-dialog-overlay" @click.self="closeAddDialog">
        <div class="conn-dialog">
          <div class="conn-dialog__header">
            <span class="conn-dialog__title">新建连接</span>
            <button class="conn-dialog__close" @click="closeAddDialog">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>
          <div class="conn-dialog__body">
            <label class="form-group">
              <span class="form-group__label">地址:端口</span>
              <input
                v-model="addForm.address"
                class="form-input"
                placeholder="localhost:2181"
                @keyup.enter="submitAddConnection"
              />
            </label>
            <label class="form-group">
              <span class="form-group__label">名称</span>
              <input
                v-model="addForm.name"
                class="form-input"
                :placeholder="addForm.address || '默认同地址'"
                @keyup.enter="submitAddConnection"
              />
            </label>
            <p v-if="addError" class="form-error">{{ addError }}</p>

            <!-- 高级选项 -->
            <button class="conn-dialog__advanced-toggle" @click="showAdvanced = !showAdvanced">
              高级设置 {{ showAdvanced ? '▾' : '▸' }}
            </button>
            <div v-if="showAdvanced" class="conn-dialog__advanced">
              <label class="form-group">
                <span class="form-group__label">连接超时 (ms)</span>
                <input v-model.number="addForm.connectionTimeout" class="form-input" type="number" min="1000" step="1000" />
              </label>
              <label class="form-group">
                <span class="form-group__label">会话超时 (ms)</span>
                <input v-model.number="addForm.sessionTimeout" class="form-input" type="number" min="5000" step="5000" />
              </label>
            </div>

            <!-- 历史记录 -->
            <div v-if="savedConfigs.length > 0" class="conn-dialog__saved">
              <div class="conn-dialog__saved-title">历史连接</div>
              <button
                v-for="cfg in savedConfigs"
                :key="`${cfg.address}:${cfg.port}`"
                class="conn-dialog__saved-item"
                @click="fillFromConfig(cfg)"
              >
                <span class="conn-dialog__saved-addr">{{ cfg.address }}:{{ cfg.port }}</span>
                <span v-if="cfg.name !== `${cfg.address}:${cfg.port}`" class="conn-dialog__saved-name">{{ cfg.name }}</span>
              </button>
            </div>
          </div>
          <div class="conn-dialog__footer">
            <button class="btn btn--secondary" @click="closeAddDialog">取消</button>
            <button class="btn btn--primary" @click="submitAddConnection">连接</button>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.conn-bar {
  display: flex;
  align-items: stretch;
  height: var(--header-height);
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.conn-bar__tabs {
  display: flex;
  flex: 1;
  overflow-x: auto;
  overflow-y: hidden;
}

.conn-bar__tabs::-webkit-scrollbar {
  height: 2px;
}

.conn-tab {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  padding: 0 var(--space-4);
  height: 100%;
  font-size: var(--text-sm);
  color: var(--text-secondary);
  border-right: 1px solid var(--border-default);
  border-bottom: 2px solid transparent;
  background: transparent;
  white-space: nowrap;
  cursor: pointer;
  transition: background var(--transition-fast), color var(--transition-fast),
    border-color var(--transition-fast);
  position: relative;
}

.conn-tab:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.conn-tab--active {
  color: var(--text-primary);
  background: var(--bg-primary);
  border-bottom-color: var(--accent-primary);
}

.conn-tab--disconnected {
  opacity: 0.5;
  font-style: italic;
}

.conn-tab__status {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
}

.conn-tab--active .conn-tab__status:not([style]) {
  animation: pulse 2s infinite;
}

@keyframes pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.4;
  }
}

.conn-tab__name {
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
}

.conn-tab__rename-input {
  max-width: 120px;
  padding: 0 var(--space-1);
  height: 18px;
  font-family: var(--font-mono);
  font-size: var(--text-sm);
  color: var(--text-primary);
  background: var(--bg-elevated);
  border: 1px solid var(--accent-primary);
  border-radius: var(--radius-sm);
  outline: none;
}

.conn-tab__close {
  width: 16px;
  height: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-radius: 2px;
  cursor: pointer;
  opacity: 0;
  transition: opacity var(--transition-fast), color var(--transition-fast);
}

.conn-tab:hover .conn-tab__close {
  opacity: 1;
}

.conn-tab__close:hover {
  color: var(--color-error);
  background: rgba(201, 42, 42, 0.15);
}

/* 悬停显示地址 tooltip */
.conn-tab[data-tooltip]:hover::after {
  content: attr(data-tooltip);
  position: absolute;
  bottom: calc(100% + 6px);
  left: 50%;
  transform: translateX(-50%);
  padding: var(--space-1) var(--space-2);
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  font-style: normal;
  color: var(--text-primary);
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  box-shadow: var(--shadow-md);
  white-space: nowrap;
  z-index: 100;
  pointer-events: none;
}

.conn-bar__add-btn {
  flex-shrink: 0;
  width: var(--header-height);
  height: var(--header-height);
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-right: 1px solid var(--border-default);
  cursor: pointer;
  transition: color var(--transition-fast), background var(--transition-fast);
}

.conn-bar__add-btn:hover {
  color: var(--accent-primary);
  background: var(--bg-hover);
}

/* === 表单 === */
.form-group {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  margin-bottom: var(--space-3);
}

.form-group__label {
  font-size: var(--text-sm);
  color: var(--text-secondary);
}

.form-input {
  padding: var(--space-2) var(--space-3);
  background: var(--bg-primary);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--text-sm);
  color: var(--text-primary);
  font-family: var(--font-mono);
  transition: border-color var(--transition-fast);
}

.form-input:focus {
  border-color: var(--border-focus);
}

.form-error {
  font-size: var(--text-sm);
  color: var(--color-error);
  margin-top: var(--space-1);
}

/* === 按钮 === */
.btn {
  padding: var(--space-1) var(--space-4);
  height: 28px;
  font-size: var(--text-sm);
  font-weight: 500;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background var(--transition-fast), color var(--transition-fast);
}

.btn--primary {
  background: var(--accent-primary);
  color: var(--bg-primary);
}

.btn--primary:hover {
  background: var(--accent-hover);
}

.btn--secondary {
  background: transparent;
  color: var(--text-secondary);
  border: 1px solid var(--border-default);
}

.btn--secondary:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}
</style>

<style>
/* Teleport 到 body 的弹窗样式（非 scoped 确保生效） */
.conn-dialog-overlay {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.6);
  z-index: 1000;
}

.conn-dialog {
  width: 380px;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.conn-dialog__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-3) var(--space-4);
  border-bottom: 1px solid var(--border-default);
}

.conn-dialog__title {
  font-size: var(--text-md);
  font-weight: 600;
  color: var(--text-primary);
}

.conn-dialog__close {
  width: 24px;
  height: 24px;
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: color var(--transition-fast), background var(--transition-fast);
}

.conn-dialog__close:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}

.conn-dialog__body {
  padding: var(--space-4);
}

.conn-dialog__footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border-top: 1px solid var(--border-default);
}

.conn-dialog__advanced-toggle {
  width: 100%;
  padding: var(--space-1) 0;
  font-size: var(--text-xs);
  color: var(--text-muted);
  background: transparent;
  border: none;
  cursor: pointer;
  text-align: left;
  transition: color var(--transition-fast);
}

.conn-dialog__advanced-toggle:hover {
  color: var(--text-secondary);
}

.conn-dialog__advanced {
  padding-top: var(--space-2);
  border-top: 1px dashed var(--border-default);
}

.conn-dialog__saved {
  margin-top: var(--space-3);
  padding-top: var(--space-3);
  border-top: 1px solid var(--border-default);
}

.conn-dialog__saved-title {
  font-size: var(--text-xs);
  color: var(--text-muted);
  margin-bottom: var(--space-1);
}

.conn-dialog__saved-item {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  width: 100%;
  padding: var(--space-1) var(--space-2);
  font-size: var(--text-sm);
  color: var(--text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  text-align: left;
  transition: background var(--transition-fast), color var(--transition-fast);
}

.conn-dialog__saved-item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.conn-dialog__saved-addr {
  font-family: var(--font-mono);
  flex-shrink: 0;
}

.conn-dialog__saved-name {
  font-size: var(--text-xs);
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
