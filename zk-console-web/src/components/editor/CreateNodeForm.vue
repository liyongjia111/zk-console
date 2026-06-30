<script setup lang="ts">
import { ref } from 'vue';
import { useZkTree } from '@/composables/useZkTree';

const props = defineProps<{
  parentPath: string;
}>();

const emit = defineEmits<{
  (e: 'done'): void;
  (e: 'cancel'): void;
}>();

const { createNode } = useZkTree();

const nodeName = ref('');
const nodeData = ref('');
const nodeMode = ref<'PERSISTENT' | 'EPHEMERAL'>('PERSISTENT');
const creating = ref(false);
const error = ref('');

/** 提交创建 */
async function handleSubmit(): Promise<void> {
  error.value = '';

  if (!nodeName.value.trim()) {
    error.value = '请输入节点名称';
    return;
  }

  creating.value = true;
  try {
    await createNode(props.parentPath, nodeName.value.trim(), nodeData.value, nodeMode.value);
    emit('done');
  } catch (err: unknown) {
    error.value = err instanceof Error ? err.message : '创建失败';
  } finally {
    creating.value = false;
  }
}
</script>

<template>
  <div class="create-form">
    <div class="create-form__header">
      <span class="create-form__title">新建子节点</span>
      <button class="create-form__close" @click="emit('cancel')">
        <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <line x1="18" y1="6" x2="6" y2="18" />
          <line x1="6" y1="6" x2="18" y2="18" />
        </svg>
      </button>
    </div>

    <div class="create-form__body">
      <label class="form-group">
        <span class="form-group__label">父路径</span>
        <input class="form-input" :value="parentPath" disabled />
      </label>

      <label class="form-group">
        <span class="form-group__label">节点名称</span>
        <input
          v-model="nodeName"
          class="form-input"
          placeholder="my-node"
          @keyup.enter="handleSubmit"
        />
      </label>

      <label class="form-group">
        <span class="form-group__label">节点模式</span>
        <select v-model="nodeMode" class="form-input">
          <option value="PERSISTENT">PERSISTENT（持久）</option>
          <option value="EPHEMERAL">EPHEMERAL（临时）</option>
        </select>
      </label>

      <label class="form-group">
        <span class="form-group__label">初始数据</span>
        <textarea
          v-model="nodeData"
          class="form-textarea"
          rows="4"
          placeholder="节点数据（可选）"
        />
      </label>

      <p v-if="error" class="form-error">{{ error }}</p>
    </div>

    <div class="create-form__footer">
      <button class="btn btn--secondary" @click="emit('cancel')">取消</button>
      <button class="btn btn--primary" :disabled="creating" @click="handleSubmit">
        {{ creating ? '创建中…' : '创建' }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.create-form {
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.create-form__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-2) var(--space-3);
  background: var(--bg-surface);
}

.create-form__title {
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--text-primary);
}

.create-form__close {
  width: 20px;
  height: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-muted);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
}

.create-form__close:hover {
  color: var(--text-primary);
  background: var(--bg-hover);
}

.create-form__body {
  padding: var(--space-3);
}

.create-form__footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  background: var(--bg-surface);
  border-top: 1px solid var(--border-default);
}

/* === 表单 === */
.form-group {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  margin-bottom: var(--space-3);
}

.form-group__label {
  font-size: var(--text-xs);
  color: var(--text-secondary);
}

.form-input {
  padding: var(--space-1) var(--space-2);
  background: var(--bg-primary);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--text-sm);
  font-family: var(--font-mono);
  color: var(--text-primary);
  transition: border-color var(--transition-fast);
}

.form-input:focus {
  border-color: var(--border-focus);
}

.form-input:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.form-textarea {
  padding: var(--space-1) var(--space-2);
  background: var(--bg-primary);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--text-sm);
  font-family: var(--font-mono);
  color: var(--text-primary);
  resize: vertical;
  transition: border-color var(--transition-fast);
}

.form-textarea:focus {
  border-color: var(--border-focus);
}

.form-error {
  font-size: var(--text-xs);
  color: var(--color-error);
}

/* === 按钮 === */
.btn {
  padding: var(--space-1) var(--space-3);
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
</style>
