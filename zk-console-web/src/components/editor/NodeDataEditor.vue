<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, watch, nextTick } from 'vue';
import { EditorView, basicSetup } from 'codemirror';
import { EditorState, type Extension } from '@codemirror/state';
import { json } from '@codemirror/lang-json';
import { oneDark } from '@codemirror/theme-one-dark';

const props = defineProps<{
  modelValue: string;
  format: string;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void;
}>();

const editorContainer = ref<HTMLElement | null>(null);
let editorView: EditorView | null = null;
/** 是否在程序化更新中，防止循环 */
let isInternalUpdate = false;
/** 跳过编辑器刚刚主动发出的同值回写，避免每次输入再次复制全文。 */
let lastEmittedValue: string | null = null;

/** 判断格式并返回对应的扩展 */
function getExtensions(): Extension[] {
  const extensions: Extension[] = [
    basicSetup,
    oneDark,
    EditorView.theme({
      '&': {
        backgroundColor: 'var(--bg-primary)',
        color: 'var(--text-primary)',
        fontSize: '12px',
        fontFamily: 'var(--font-mono)',
      },
      '.cm-scroller': {
        fontFamily: 'var(--font-mono)',
        lineHeight: '1.6',
      },
      '.cm-gutters': {
        backgroundColor: 'var(--bg-surface)',
        color: 'var(--text-muted)',
        border: 'none',
      },
      '.cm-activeLineGutter': {
        backgroundColor: 'var(--bg-hover)',
      },
      '.cm-activeLine': {
        backgroundColor: 'transparent',
      },
      '.cm-cursor': {
        borderLeftColor: 'var(--accent-primary)',
      },
      '.cm-selectionBackground, ::selection': {
        backgroundColor: 'var(--accent-dim) !important',
      },
      '.cm-matchingBracket': {
        backgroundColor: 'var(--bg-hover)',
      },
    }),
    EditorView.lineWrapping,
    EditorView.updateListener.of((update) => {
      if (update.docChanged && !isInternalUpdate) {
        const value = update.state.doc.toString();
        lastEmittedValue = value;
        emit('update:modelValue', value);
      }
    }),
  ];

  if (props.format === 'json') {
    extensions.push(json());
  }

  return extensions;
}

/** 初始化编辑器 */
function initEditor(): void {
  if (!editorContainer.value) return;

  const state = EditorState.create({
    doc: props.modelValue,
    extensions: getExtensions(),
  });

  editorView = new EditorView({
    state,
    parent: editorContainer.value,
  });
}

/** 销毁编辑器 */
function destroyEditor(): void {
  editorView?.destroy();
  editorView = null;
}

/** 外部更新编辑器内容 */
function setEditorContent(value: string): void {
  if (!editorView) return;

  const current = editorView.state.doc.toString();
  if (current === value) return;

  isInternalUpdate = true;
  try {
    editorView.dispatch({
      changes: {
        from: 0,
        to: editorView.state.doc.length,
        insert: value,
      },
    });
  } finally {
    isInternalUpdate = false;
  }
}

/** 监听 modelValue 变化 */
watch(
  () => props.modelValue,
  (newVal) => {
    if (newVal === lastEmittedValue) {
      lastEmittedValue = null;
      return;
    }
    lastEmittedValue = null;
    setEditorContent(newVal);
  },
);

/** 监听 format 变化重新创建编辑器 */
watch(
  () => props.format,
  () => {
    destroyEditor();
    nextTick(() => initEditor());
  },
);

onMounted(() => {
  nextTick(() => initEditor());
});

onBeforeUnmount(() => {
  destroyEditor();
});
</script>

<template>
  <div ref="editorContainer" class="cm-editor-wrapper" />
</template>

<style scoped>
.cm-editor-wrapper {
  flex: 1;
  overflow: auto;
  min-height: 0;
}
</style>
