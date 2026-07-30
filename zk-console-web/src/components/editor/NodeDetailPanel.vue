<script setup lang="ts">
import { ref, computed, watch, defineAsyncComponent, onBeforeUnmount } from 'vue';
import { useZkTree } from '@/composables/useZkTree';
import NodeMeta from './NodeMeta.vue';
import CreateNodeForm from './CreateNodeForm.vue';
import { useZkTreeStore } from '@/stores/zkTree';

const NodeDataEditor = defineAsyncComponent(() => import('./NodeDataEditor.vue'));

const {
  selectedNode,
  selectedNodeData,
  dataLoading,
  isEditing,
  createParentPath,
  updateNodeData,
  refreshNodeData,
  deleteNode,
  loadRoot,
  locateInTree,
} = useZkTree();

const store = useZkTreeStore();

/** 编辑器数据副本 */
const editorData = ref('');
/** 保存状态 */
const saving = ref(false);
const saveError = ref('');
/** JSON 在编辑器中是否已格式化 */
const editorFormatted = ref(false);
/** 删除确认：是否递归 */
const deleteRecursive = ref(false);
/** JSON 校验错误（格式语法问题） */
const jsonError = ref('');
let validationTimer: ReturnType<typeof setTimeout> | null = null;

/** 校验 JSON 语法，返回错误信息（含行列号） */
function validateJson(json: string): string {
  if (!isJsonLike.value) return '';
  if (!json.trim()) return '';
  try {
    JSON.parse(json);
    return '';
  } catch (e: unknown) {
    const msg = e instanceof Error ? e.message : String(e);
    // 提取 position 并转换为行列号
    const posMatch = msg.match(/position\s+(\d+)/i);
    if (posMatch) {
      const pos = parseInt(posMatch[1], 10);
      const before = json.substring(0, pos);
      const line = before.split('\n').length;
      const lastNewline = before.lastIndexOf('\n');
      const col = pos - (lastNewline >= 0 ? lastNewline + 1 : 0) + 1;
      return `JSON 语法错误: ${msg}（第 ${line} 行，第 ${col} 列）`;
    }
    return `JSON 语法错误: ${msg}`;
  }
}

/** 只读模式下展示的格式化后的数据 */
const displayData = computed(() => {
  const raw = selectedNodeData.value?.data ?? '';
  if (!isJsonLike.value) return raw;
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
});

/** 编辑器中数据是否被修改 */
const isDirty = computed(
  () => editorData.value !== (selectedNodeData.value?.data ?? ''),
);

/** 是否为 text 格式且内容像 JSON */
const isJsonLike = computed(() => {
  if (selectedNodeData.value?.format !== 'text') return false;
  const raw = selectedNodeData.value?.data ?? '';
  if (!raw.trim().startsWith('{') && !raw.trim().startsWith('[')) return false;
  try {
    JSON.parse(raw);
    return true;
  } catch {
    return false;
  }
});

/** 进入编辑模式 */
function enterEdit(): void {
  editorData.value = selectedNodeData.value?.data ?? '';
  editorFormatted.value = false;
  saveError.value = '';
  isEditing.value = true;
}

/** 取消编辑 */
function cancelEdit(): void {
  if (isDirty.value) {
    if (!confirm('已修改内容尚未保存，确定丢弃修改？')) return;
  }
  isEditing.value = false;
  editorData.value = '';
}

/** 编辑器中的格式化/压缩切换 */
function handleFormatToggle(): void {
  try {
    if (editorFormatted.value) {
      const parsed = JSON.parse(editorData.value);
      editorData.value = JSON.stringify(parsed);
      editorFormatted.value = false;
    } else {
      const parsed = JSON.parse(editorData.value);
      editorData.value = JSON.stringify(parsed, null, 2);
      editorFormatted.value = true;
    }
    jsonError.value = '';
  } catch (e: unknown) {
    jsonError.value = validateJson(editorData.value);
  }
}

/** 编辑器内容变化时实时校验 */
function onEditorChange(val: string): void {
  editorData.value = val;
  if (validationTimer) clearTimeout(validationTimer);
  jsonError.value = '';
  if (isJsonLike.value) {
    validationTimer = setTimeout(() => {
      if (editorData.value === val) {
        jsonError.value = validateJson(val);
      }
    }, 250);
  }
}

/** 监听选中节点变化，更新状态 */
watch(
  [selectedNode, selectedNodeData],
  () => {
    if (validationTimer) {
      clearTimeout(validationTimer);
      validationTimer = null;
    }
    editorData.value = '';
    editorFormatted.value = false;
    saveError.value = '';
    useZkTreeStore().createParentPath = null;
    isEditing.value = false;
  },
);

onBeforeUnmount(() => {
  if (validationTimer) clearTimeout(validationTimer);
});

/** 保存数据 */
async function handleSave(): Promise<void> {
  if (!selectedNode.value || !isDirty.value) return;
  await doSave();
}

/** 强制保存（不检查是否修改，用于触发 ZK 通知） */
async function handleForceSave(): Promise<void> {
  if (!selectedNode.value) return;
  await doSave();
}

async function doSave(): Promise<void> {
  // JSON 校验
  const err = validateJson(editorData.value);
  if (err) {
    saveError.value = err;
    jsonError.value = err;
    return;
  }
  saving.value = true;
  saveError.value = '';
  jsonError.value = '';

  try {
    const format = selectedNodeData.value?.format === 'base64' ? 'base64' : 'text';
    await updateNodeData(selectedNode.value!.path, editorData.value, format);
    await refreshNodeData();
    isEditing.value = false;
  } catch (err: unknown) {
    saveError.value =
      err instanceof Error ? err.message : '保存失败';
  } finally {
    saving.value = false;
  }
}

/** 触发删除确认 */
function handleDeleteClick(): void {
  if (!selectedNode.value) return;
  useZkTreeStore().pendingDelete = {
    path: selectedNode.value.path,
    name: selectedNode.value.name || selectedNode.value.path,
    numChildren: selectedNodeData.value?.stat?.numChildren ?? 0,
  };
  deleteRecursive.value = false;
}

/** 确认删除 */
async function confirmDelete(): Promise<void> {
  const target = useZkTreeStore().pendingDelete;
  if (!target) return;
  try {
    await deleteNode(target.path, deleteRecursive.value);
    useZkTreeStore().pendingDelete = null;
    loadRoot();
  } catch (err: unknown) {
    alert(err instanceof Error ? err.message : '删除失败');
  }
}

/** 取消删除 */
function cancelDelete(): void {
  useZkTreeStore().pendingDelete = null;
}

/** 创建节点完成 */
async function handleCreateDone(): Promise<void> {
  useZkTreeStore().createParentPath = null;
  await loadRoot();
}

/** 切换创建表单 */
function toggleCreateForm(): void {
  const store = useZkTreeStore();
  store.createParentPath = store.createParentPath ? null : selectedNode.value?.path ?? null;
}
</script>

<template>
  <div class="detail-panel">
    <!-- 空状态 -->
    <div v-if="!selectedNode" class="detail-panel__empty">
      <div class="detail-panel__empty-icon">
        <svg width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1" opacity="0.3">
          <path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z" />
        </svg>
      </div>
      <p class="detail-panel__empty-text">选择左侧树节点查看详情</p>
    </div>

    <!-- 节点详情 -->
    <template v-else>
      <!-- 头部 -->
      <div class="detail-panel__header">
        <span class="detail-panel__title">节点详情</span>
        <div class="detail-panel__actions">
          <button
            class="detail-panel__action-btn"
            data-tooltip="新建子节点"
            @click="toggleCreateForm"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <line x1="12" y1="5" x2="12" y2="19" />
              <line x1="5" y1="12" x2="19" y2="12" />
            </svg>
          </button>
          <button
            v-if="!isEditing"
            class="detail-panel__action-btn"
            data-tooltip="编辑"
            @click="enterEdit"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
              <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
            </svg>
          </button>
          <button
            class="detail-panel__action-btn"
            data-tooltip="刷新"
            @click="refreshNodeData"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <polyline points="23 4 23 10 17 10" />
              <polyline points="1 20 1 14 7 14" />
              <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15" />
            </svg>
          </button>
          <button
            class="detail-panel__action-btn"
            data-tooltip="在树中定位"
            @click="locateInTree"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <circle cx="12" cy="12" r="10" />
              <circle cx="12" cy="12" r="6" />
              <circle cx="12" cy="12" r="2" />
            </svg>
          </button>
          <button
            class="detail-panel__action-btn detail-panel__action-btn--danger"
            data-tooltip="删除节点"
            @click="handleDeleteClick"
          >
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <polyline points="3 6 5 6 21 6" />
              <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
            </svg>
          </button>
        </div>
      </div>

      <!-- 路径 -->
      <div class="detail-panel__node-path">
        <code>{{ selectedNode.path }}</code>
      </div>

      <!-- 新建表单 -->
      <CreateNodeForm
        v-if="createParentPath"
        :parent-path="createParentPath"
        @done="handleCreateDone"
        @cancel="useZkTreeStore().createParentPath = null"
      />

      <!-- 加载中 -->
      <div v-if="dataLoading" class="detail-panel__loading">加载中…</div>

      <template v-else-if="selectedNodeData">
        <!-- === 只读模式 === -->
        <template v-if="!isEditing">
          <div class="detail-panel__editor-section">
            <div class="detail-panel__editor-header">
              <span class="detail-panel__section-title">数据</span>
              <span class="detail-panel__format">
                {{ selectedNodeData.format || 'text' }}
              </span>
              <span
                v-if="isJsonLike"
                class="detail-panel__format-indicator"
              >已格式化展示</span>
              <button
                class="detail-panel__edit-btn"
                @click="enterEdit"
              >
                编辑
              </button>
            </div>
            <pre class="detail-panel__readonly-data"><code>{{ displayData }}</code></pre>
          </div>
          <NodeMeta :stat="selectedNodeData.stat" />
        </template>

        <!-- === 编辑模式 === -->
        <template v-else>
          <div class="detail-panel__editor-section">
            <div class="detail-panel__editor-header">
              <span class="detail-panel__section-title">数据</span>
              <span class="detail-panel__format">
                {{ selectedNodeData.format || 'text' }}
              </span>
              <button
                v-if="isJsonLike"
                class="detail-panel__format-btn"
                @click="handleFormatToggle"
              >
                {{ editorFormatted ? '压缩' : '格式化' }}
              </button>
              <span v-if="isDirty" class="detail-panel__dirty-mark">已修改</span>
            </div>
            <NodeDataEditor
              :model-value="editorData"
              :format="isJsonLike ? 'json' : selectedNodeData.format"
              @update:model-value="onEditorChange"
            />
            <div class="detail-panel__editor-footer">
              <div class="detail-panel__editor-messages">
                <p v-if="jsonError" class="detail-panel__json-error">{{ jsonError }}</p>
                <p v-if="saveError && !jsonError" class="detail-panel__save-error">
                  {{ saveError }}
                </p>
              </div>
              <button class="btn btn--secondary" @click="cancelEdit">
                取消
              </button>
              <button
                class="btn btn--force"
                :disabled="saving || !!jsonError"
                @click="handleForceSave"
              >
                强制保存
              </button>
              <button
                class="btn btn--primary"
                :disabled="!isDirty || saving || !!jsonError"
                @click="handleSave"
              >
                {{ saving ? '保存中…' : '保存' }}
              </button>
            </div>
          </div>
          <NodeMeta :stat="selectedNodeData.stat" />
        </template>
      </template>
    </template>

    <!-- 删除确认弹窗 -->
    <Teleport to="body">
      <div v-if="store.pendingDelete" class="confirm-overlay" @click.self="cancelDelete">
        <div class="confirm-dialog">
          <div class="confirm-dialog__header">确认删除</div>
          <div class="confirm-dialog__body">
            <p>确定删除节点 <code>{{ store.pendingDelete.path }}</code>？</p>
            <p v-if="store.pendingDelete.numChildren > 0" class="confirm-dialog__warn">
              该节点包含 {{ store.pendingDelete.numChildren }} 个子节点
            </p>
            <label v-if="store.pendingDelete.numChildren > 0" class="confirm-dialog__check">
              <input v-model="deleteRecursive" type="checkbox" />
              递归删除所有子节点
            </label>
          </div>
          <div class="confirm-dialog__footer">
            <button class="btn btn--secondary" @click="cancelDelete">取消</button>
            <button class="btn btn--danger" @click="confirmDelete">确认删除</button>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.detail-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: var(--bg-primary);
  overflow: hidden;
}

/* === 空状态 === */
.detail-panel__empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-3);
}

.detail-panel__empty-icon {
  color: var(--text-muted);
}

.detail-panel__empty-text {
  font-size: var(--text-sm);
  color: var(--text-muted);
}

/* === 头部 === */
.detail-panel__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-2) var(--space-3);
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.detail-panel__title {
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--text-primary);
}

.detail-panel__actions {
  display: flex;
  gap: var(--space-1);
}

.detail-panel__action-btn {
  width: 24px;
  height: 24px;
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

.detail-panel__action-btn:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}

.detail-panel__action-btn--danger:hover {
  color: var(--color-error);
  background: rgba(201, 42, 42, 0.15);
}

/* === 节点路径 === */
.detail-panel__node-path {
  padding: var(--space-1) var(--space-3);
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.detail-panel__node-path code {
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--accent-primary);
}

/* === 加载 === */
.detail-panel__loading {
  padding: var(--space-4);
  font-size: var(--text-sm);
  color: var(--text-muted);
  text-align: center;
}

/* === 只读数据展示 === */
.detail-panel__readonly-data {
  flex: 1;
  margin: 0;
  padding: var(--space-3);
  overflow: auto;
  font-family: var(--font-mono);
  font-size: var(--text-sm);
  line-height: 1.6;
  color: var(--text-primary);
  white-space: pre;
  background: var(--bg-primary);
  border: none;
}

.detail-panel__edit-btn {
  font-size: var(--text-xs);
  color: var(--accent-primary);
  background: transparent;
  border: 1px solid var(--accent-primary);
  border-radius: var(--radius-sm);
  padding: 0 var(--space-2);
  height: 20px;
  cursor: pointer;
  transition: background var(--transition-fast), color var(--transition-fast);
}

.detail-panel__edit-btn:hover {
  background: var(--accent-primary);
  color: var(--bg-primary);
}

/* === 编辑器区域 === */
.detail-panel__editor-section {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}

.detail-panel__editor-header {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  background: var(--bg-surface);
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.detail-panel__section-title {
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--text-primary);
}

.detail-panel__format {
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--text-muted);
  background: var(--bg-elevated);
  padding: 1px 6px;
  border-radius: var(--radius-sm);
}

.detail-panel__format-btn {
  font-size: var(--text-xs);
  color: var(--accent-primary);
  background: transparent;
  border: 1px solid var(--accent-primary);
  border-radius: var(--radius-sm);
  padding: 0 var(--space-2);
  height: 20px;
  cursor: pointer;
  transition: background var(--transition-fast), color var(--transition-fast);
}

.detail-panel__format-btn:hover {
  background: var(--accent-primary);
  color: var(--bg-primary);
}

.detail-panel__dirty-mark {
  font-size: var(--text-xs);
  color: var(--color-warning);
  margin-left: auto;
}

.detail-panel__format-indicator {
  font-size: 10px;
  color: var(--text-muted);
  background: var(--bg-elevated);
  padding: 0 4px;
  border-radius: var(--radius-sm);
}

.detail-panel__editor-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: var(--space-2) var(--space-3);
  background: var(--bg-surface);
  border-top: 1px solid var(--border-default);
  flex-shrink: 0;
  gap: var(--space-2);
}

.detail-panel__editor-messages {
  flex: 1;
  min-width: 0;
  margin-right: auto;
}

.detail-panel__json-error {
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--color-error);
  margin: 0;
  word-break: break-all;
}

.detail-panel__save-error {
  font-size: var(--text-xs);
  color: var(--color-error);
  margin: 0;
}

.btn {
  padding: var(--space-1) var(--space-4);
  height: 26px;
  font-size: var(--text-xs);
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

.btn--primary:hover:not(:disabled) {
  background: var(--accent-hover);
}

.btn--primary:disabled {
  opacity: 0.4;
  cursor: not-allowed;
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

.btn--force {
  background: transparent;
  color: var(--color-warning);
  border: 1px solid var(--color-warning);
}

.btn--force:hover:not(:disabled) {
  background: var(--color-warning);
  color: var(--bg-primary);
}

.btn--force:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
</style>

<style>
/* 删除确认弹窗（Teleport 到 body，非 scoped） */
.confirm-overlay {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.6);
  z-index: 1000;
}

.confirm-dialog {
  width: 380px;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-lg);
  overflow: hidden;
}

.confirm-dialog__header {
  padding: var(--space-3) var(--space-4);
  font-size: var(--text-md);
  font-weight: 600;
  color: var(--color-error);
  border-bottom: 1px solid var(--border-default);
}

.confirm-dialog__body {
  padding: var(--space-4);
}

.confirm-dialog__body p {
  margin: 0 0 var(--space-2);
  font-size: var(--text-sm);
  color: var(--text-primary);
}

.confirm-dialog__body code {
  font-family: var(--font-mono);
  color: var(--accent-primary);
}

.confirm-dialog__warn {
  color: var(--color-warning) !important;
  font-size: var(--text-xs) !important;
}

.confirm-dialog__check {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-sm);
  color: var(--text-secondary);
  cursor: pointer;
  margin-top: var(--space-3) !important;
}

.confirm-dialog__footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border-top: 1px solid var(--border-default);
}

.btn--danger {
  background: var(--color-error);
  color: #fff;
}

.btn--danger:hover {
  background: #a02222;
}
</style>
