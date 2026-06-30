<script setup lang="ts">
import type { ZkNodeStat } from '@/types';

defineProps<{
  stat: ZkNodeStat;
}>();

/** 格式化时间戳为可读格式 */
function formatTime(ts: number): string {
  if (!ts || ts <= 0) return '—';
  const date = new Date(ts);
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}
</script>

<template>
  <div class="node-meta">
    <div class="node-meta__grid">
      <div class="node-meta__item">
        <span class="node-meta__label">czxid（创建事务ID）</span>
        <span class="node-meta__value">{{ stat.czxid }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">mzxid（修改事务ID）</span>
        <span class="node-meta__value">{{ stat.mzxid }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">创建时间</span>
        <span class="node-meta__value">{{ formatTime(stat.ctime) }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">修改时间</span>
        <span class="node-meta__value">{{ formatTime(stat.mtime) }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">版本</span>
        <span class="node-meta__value">{{ stat.version }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">子节点版本</span>
        <span class="node-meta__value">{{ stat.cversion }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">ACL 版本</span>
        <span class="node-meta__value">{{ stat.aversion }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">临时节点持有者</span>
        <span class="node-meta__value">{{ stat.ephemeralOwner || '—' }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">数据长度</span>
        <span class="node-meta__value">{{ stat.dataLength }} bytes</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">子节点数</span>
        <span class="node-meta__value">{{ stat.numChildren }}</span>
      </div>
      <div class="node-meta__item">
        <span class="node-meta__label">pzxid（子节点变更事务ID）</span>
        <span class="node-meta__value">{{ stat.pzxid }}</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.node-meta {
  padding: var(--space-3);
  border-bottom: 1px solid var(--border-default);
  flex-shrink: 0;
}

.node-meta__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: var(--space-2);
}

.node-meta__item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--space-1) var(--space-2);
  background: var(--bg-surface);
  border-radius: var(--radius-sm);
}

.node-meta__label {
  font-size: 10px;
  color: var(--text-muted);
  text-transform: uppercase;
  letter-spacing: 0.5px;
}

.node-meta__value {
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--text-primary);
  word-break: break-all;
}
</style>
