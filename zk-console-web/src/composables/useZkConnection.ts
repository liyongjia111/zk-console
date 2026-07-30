import { ref, reactive, onMounted } from 'vue';
import { useConnectionStore } from '@/stores/connection';
import { useZkTreeStore } from '@/stores/zkTree';
import { storeToRefs } from 'pinia';
import * as connApi from '@/api/connection';
import type { ConnectionConfig } from '@/types';

/**
 * 连接管理组合式函数
 * 封装连接 store 的常用操作，提供便捷的响应式引用
 */
export function useZkConnection() {
  const store = useConnectionStore();
  const { connections, activeConnId, activeConnection, loading } =
    storeToRefs(store);

  /** 已保存的历史连接配置 */
  const savedConfigs = ref<ConnectionConfig[]>([]);

  /** 加载历史配置 */
  onMounted(async () => {
    try {
      savedConfigs.value = await connApi.loadConfig();
    } catch {
      // 静默
    }
  });

  /** 新建连接对话框状态 */
  const showAddDialog = ref(false);
  const addForm = reactive({
    address: '',
    name: '',
    connectionTimeout: 15000,
    sessionTimeout: 60000,
  });
  const addError = ref('');

  /** 打开新建连接对话框 */
  function openAddDialog(): void {
    addForm.address = '';
    addForm.name = '';
    addForm.connectionTimeout = 15000;
    addForm.sessionTimeout = 60000;
    addError.value = '';
    showAddDialog.value = true;
  }

  /** 关闭新建连接对话框 */
  function closeAddDialog(): void {
    showAddDialog.value = false;
  }

  /** 解析 address:port 格式 */
  function parseAddress(input: string): { host: string; port: number } | null {
    const trimmed = input.trim();
    const lastColon = trimmed.lastIndexOf(':');
    if (lastColon === -1) return null;
    const host = trimmed.substring(0, lastColon);
    const portStr = trimmed.substring(lastColon + 1);
    const port = parseInt(portStr, 10);
    if (!host || isNaN(port) || port < 1 || port > 65535) return null;
    return { host, port };
  }

  /** 从历史记录填充表单 */
  function fillFromConfig(cfg: ConnectionConfig): void {
    addForm.address = `${cfg.address}:${cfg.port}`;
    addForm.name = cfg.name;
  }

  /** 提交新建连接 */
  async function submitAddConnection(): Promise<void> {
    addError.value = '';

    const parsed = parseAddress(addForm.address);
    if (!parsed) {
      addError.value = '格式错误，示例: localhost:2181';
      return;
    }

    const name = addForm.name.trim() || addForm.address.trim();

    try {
      await store.addConnection(
        parsed.host,
        parsed.port,
        name,
        addForm.connectionTimeout,
        addForm.sessionTimeout,
      );
      closeAddDialog();
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '连接失败';
      addError.value = msg;
    }
  }

  /** 移除连接（断开 + 清理树数据） */
  async function disconnect(connId: string): Promise<void> {
    const treeStore = useZkTreeStore();
    try {
      await treeStore.flushRecent(connId);
      await store.removeConnection(connId);
    } catch {
      // 保留标签和树状态，允许用户重试，具体错误已由 API 层记录。
    } finally {
      if (!store.connections.some((connection) => connection.id === connId)) {
        treeStore.clearTree(connId);
      }
    }
  }

  /** 重连前刷新最近访问，旧连接释放后清理其树缓存。 */
  async function reconnect(connId: string): Promise<void> {
    const treeStore = useZkTreeStore();
    await treeStore.flushRecent(connId);
    try {
      await store.reconnect(connId);
    } catch {
      // 新连接失败时 store 会恢复为断开标签。
    } finally {
      const oldConnection = store.connections.find((connection) => connection.id === connId);
      if (!oldConnection || oldConnection.status === 'disconnected') {
        treeStore.clearTree(connId);
      }
    }
  }

  return {
    // 响应式状态
    connections,
    activeConnId,
    activeConnection,
    loading,
    showAddDialog,
    addForm,
    addError,
    savedConfigs,
    // 操作
    openAddDialog,
    closeAddDialog,
    submitAddConnection,
    fillFromConfig,
    setActive: store.setActiveConnection,
    disconnect,
    reconnect,
  };
}
