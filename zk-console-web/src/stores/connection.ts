import { defineStore } from 'pinia';
import { ref, computed } from 'vue';
import type { Connection, ConnectionStatus } from '@/types';
import * as connApi from '@/api/connection';

let nextId = 1;

/** WebSocket 连接 */
let ws: WebSocket | null = null;
let fallbackTimer: ReturnType<typeof setInterval> | null = null;
let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
let fallbackPollInFlight = false;

/** 轮询兜底：WebSocket 不可用时每 5 秒检查状态 */
function startFallbackPolling(): void {
  if (fallbackTimer) return;
  fallbackTimer = setInterval(() => {
    if (fallbackPollInFlight) return;
    fallbackPollInFlight = true;
    const store = useConnectionStore();
    const connectedConns = store.connections.filter(
      (c) => c.status === 'connected' || c.status === 'connecting' || c.status === 'error',
    );
    void Promise.all(connectedConns.map(async (conn) => {
      try {
        const health = await connApi.checkHealth(conn.id);
        conn.status = health.alive ? 'connected' : 'error';
      } catch {
        // 单个连接失败不影响其余连接
      }
    })).finally(() => {
      fallbackPollInFlight = false;
    });
  }, 5000);
}

function scheduleWebSocketReconnect(): void {
  if (reconnectTimer) return;
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    connectWebSocket();
  }, 5000);
}

/** 建立 WebSocket 连接并监听状态推送 */
function connectWebSocket(): void {
  if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
    return;
  }

  const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const url = `${protocol}//${location.host}/ws/status`;

  try {
    const socket = new WebSocket(url);
    ws = socket;
    socket.onopen = () => {
      if (ws !== socket) return;
      // WebSocket 就绪，停止轮询兜底
      if (fallbackTimer) {
        clearInterval(fallbackTimer);
        fallbackTimer = null;
      }
      fallbackPollInFlight = false;
    };
    socket.onmessage = (event) => {
      if (ws !== socket) return;
      try {
        const remotes: { connectionId: string; status: string }[] = JSON.parse(event.data);
        const store = useConnectionStore();
        for (const remote of remotes) {
          const local = store.connections.find((c) => c.id === remote.connectionId);
          if (local && remote.status) {
            const s = remote.status.toLowerCase();
            // 只接受已知的有效状态值
            if (['connected', 'reconnected', 'read_only', 'connecting', 'error', 'lost', 'suspended'].includes(s)) {
              local.status = (s === 'reconnected' || s === 'read_only' ? 'connected' : s === 'lost' || s === 'suspended' ? 'error' : s) as ConnectionStatus;
            }
          }
        }
      } catch {
        // 解析失败忽略
      }
    };
    socket.onclose = () => {
      if (ws !== socket) return;
      ws = null;
      // WebSocket 断开 → 所有连接标记为 error
      const store = useConnectionStore();
      for (const c of store.connections) {
        if (c.status === 'connected' || c.status === 'connecting') {
          c.status = 'error';
        }
      }
      startFallbackPolling();
      scheduleWebSocketReconnect();
    };
    socket.onerror = () => {
      socket.close();
    };
  } catch {
    // WebSocket 不可用，启动轮询兜底
    startFallbackPolling();
    scheduleWebSocketReconnect();
  }
}

export const useConnectionStore = defineStore('connection', () => {
  /** 所有连接 */
  const connections = ref<Connection[]>([]);
  /** 当前活跃连接 ID */
  const activeConnId = ref<string | null>(null);
  /** 加载中 */
  const loading = ref(false);

  /** 当前活跃连接 */
  const activeConnection = computed<Connection | null>(() => {
    if (!activeConnId.value) return null;
    return connections.value.find((c) => c.id === activeConnId.value) ?? null;
  });

  /** 启动 WebSocket 状态监听 */
  function startHealthCheck(): void {
    connectWebSocket();
  }

  /** 添加连接 */
  async function addConnection(address: string, port: number, name?: string,
                                connectionTimeoutMs?: number, sessionTimeoutMs?: number,
                                activate: boolean = true): Promise<string> {
    const connName = name ?? `${address}:${port}`;

    // 去重：同地址+同名称+非断开状态 → 切换到已有标签
    const duplicate = connections.value.find(
      (c) => c.address === address && c.port === port && c.name === connName && c.status !== 'disconnected',
    );
    if (duplicate) {
      if (activate) {
        activeConnId.value = duplicate.id;
      }
      return duplicate.id;
    }

    // 清理同地址+同名称的已断开标签
    connections.value = connections.value.filter(
      (c) => !(c.address === address && c.port === port && c.name === connName && c.status === 'disconnected'),
    );

    loading.value = true;
    const tempId = `temp-${nextId++}`;

    // 先添加一个临时连接显示 connecting 状态
    const tempConn: Connection = {
      id: tempId,
      name: connName,
      address,
      port,
      status: 'connecting',
      connectedAt: null,
    };
    connections.value.push(tempConn);

    try {
      const res = await connApi.createConnection({
        address, port, name: connName,
        connectionTimeoutMs, sessionTimeoutMs,
      });
      // 替换临时连接
      const idx = connections.value.findIndex((c) => c.id === tempId);
      const newConn: Connection = {
        id: res.connectionId,
        name: res.name,
        address: res.address,
        port: res.port,
        status: 'connected',
        connectedAt: res.connectedAt,
      };
      if (idx !== -1) {
        connections.value.splice(idx, 1, newConn);
      }
      if (activate) {
        activeConnId.value = newConn.id;
      }
      return newConn.id;
    } catch (err) {
      const idx = connections.value.findIndex((c) => c.id === tempId);
      if (idx !== -1) {
        connections.value.splice(idx, 1);
      }
      throw err;
    } finally {
      loading.value = false;
    }
  }

  /** 断开连接 */
  async function removeConnection(connId: string): Promise<void> {
    const conn = connections.value.find((c) => c.id === connId);
    if (!conn) return;

    await connApi.deleteConnection(connId);

    connections.value = connections.value.filter((c) => c.id !== connId);
    if (activeConnId.value === connId) {
      activeConnId.value = connections.value[0]?.id ?? null;
    }
    // 断开后更新配置
    await saveCurrentConfig();
  }

  /** 将当前所有连接保存到后端配置（全部关闭时清空文件） */
  async function saveCurrentConfig(): Promise<void> {
    const configs = connections.value
      .filter((c) => c.status === 'connected' || c.status === 'connecting')
      .map((c) => ({ address: c.address, port: c.port, name: c.name }));
    await connApi.saveConfig(configs);
  }

  /** 添加一条已保存但未连接的记录 */
  function addSavedConnection(address: string, port: number, name: string): void {
    // 去重：同地址+同名称才跳过
    const exists = connections.value.find(
      (c) => c.address === address && c.port === port && c.name === name
    );
    if (exists) return;

    const conn: Connection = {
      id: `saved-${address}-${port}-${name.replace(/[^a-zA-Z0-9\u4e00-\u9fa5]/g, '_')}`,
      name,
      address,
      port,
      status: 'disconnected',
      connectedAt: null,
    };
    connections.value.push(conn);
  }

  /** 重连一个已断开的连接 */
  async function reconnect(connId: string): Promise<void> {
    const conn = connections.value.find((c) => c.id === connId);
    if (!conn) return;

    // 先释放旧 Curator 连接，避免每次重连都遗留后台线程并占用连接槽。
    await connApi.deleteConnection(connId);
    connections.value = connections.value.filter((c) => c.id !== connId);
    if (activeConnId.value === connId) {
      activeConnId.value = null;
    }
    try {
      await addConnection(conn.address, conn.port, conn.name);
    } catch (error) {
      // 新连接失败时保留可重试标签；后端配置仍保留上次成功的地址。
      connections.value.push({ ...conn, status: 'disconnected', connectedAt: null });
      activeConnId.value = conn.id;
      throw error;
    }
  }
  function setActiveConnection(connId: string): void {
    activeConnId.value = connId;
  }

  return {
    connections,
    activeConnId,
    activeConnection,
    loading,
    addConnection,
    addSavedConnection,
    reconnect,
    removeConnection,
    setActiveConnection,
    startHealthCheck,
  };
});
