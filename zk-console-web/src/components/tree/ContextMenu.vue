<script setup lang="ts">
import type { ContextMenuItem, ContextMenuPosition } from '@/types';
import { ref, watch, nextTick, onMounted, onBeforeUnmount } from 'vue';

const props = defineProps<{
  visible: boolean;
  position: ContextMenuPosition;
  items: ContextMenuItem[];
}>();

const emit = defineEmits<{
  (e: 'action', action: string): void;
  (e: 'close'): void;
}>();

const menuRef = ref<HTMLElement | null>(null);

/** 点击外部关闭 */
function onDocumentClick(event: MouseEvent): void {
  if (!props.visible) return;
  const el = menuRef.value;
  if (el && !el.contains(event.target as Node)) {
    emit('close');
  }
}

onMounted(() => {
  document.addEventListener('mousedown', onDocumentClick, true);
});

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocumentClick, true);
});

/** 菜单调整：防止溢出屏幕 */
const adjustedStyle = ref<Record<string, string>>({});

watch(
  () => [props.visible, props.position],
  async () => {
    if (!props.visible) return;
    await nextTick();

    const el = menuRef.value;
    if (!el) return;

    const rect = el.getBoundingClientRect();
    const vw = window.innerWidth;
    const vh = window.innerHeight;

    let { x, y } = props.position;

    if (x + rect.width > vw) {
      x = vw - rect.width - 8;
    }
    if (y + rect.height > vh) {
      y = vh - rect.height - 8;
    }

    adjustedStyle.value = {
      left: `${x}px`,
      top: `${y}px`,
    };
  },
  { immediate: true },
);

/** 处理菜单项点击 */
function handleClick(item: ContextMenuItem): void {
  if (item.disabled || item.divider) return;
  emit('action', item.action);
}

</script>

<template>
  <div
    v-if="visible"
    ref="menuRef"
    class="context-menu"
    :style="adjustedStyle"
    @click.stop
    @contextmenu.prevent
  >
    <template v-for="(item, idx) in items" :key="idx">
      <div v-if="item.divider" class="context-menu__divider" />
      <button
        v-else
        class="context-menu__item"
        :class="{ 'context-menu__item--disabled': item.disabled }"
        :disabled="item.disabled"
        @click="handleClick(item)"
      >
        <span class="context-menu__label">{{ item.label }}</span>
      </button>
    </template>
  </div>
</template>

<style scoped></style>

<style>
/* Teleport 到 body 的菜单样式（非 scoped 确保生效） */
.context-menu {
  position: fixed;
  z-index: 1000;
  min-width: 160px;
  background: var(--bg-elevated);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-lg);
  padding: var(--space-1);
  animation: ctxMenuFadeIn 100ms ease;
}

@keyframes ctxMenuFadeIn {
  from { opacity: 0; transform: scale(0.96); }
  to { opacity: 1; transform: scale(1); }
}

.context-menu__divider {
  height: 1px;
  background: var(--border-default);
  margin: var(--space-1) 0;
}

.context-menu__item {
  display: flex;
  align-items: center;
  width: 100%;
  padding: var(--space-1) var(--space-2);
  font-size: var(--text-sm);
  color: var(--text-primary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  text-align: left;
  transition: background var(--transition-fast);
}

.context-menu__item:hover:not(:disabled) {
  background: var(--bg-hover);
}

.context-menu__item--disabled {
  color: var(--text-muted);
  cursor: not-allowed;
}

.context-menu__label {
  flex: 1;
}
</style>
