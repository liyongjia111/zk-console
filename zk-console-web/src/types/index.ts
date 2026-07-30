/** 连接状态 */
export type ConnectionStatus = 'connected' | 'disconnected' | 'connecting' | 'error';

/** 连接配置 */
export interface Connection {
  id: string;
  name: string;
  address: string;
  port: number;
  status: ConnectionStatus;
  connectedAt: string | null;
  error?: string;
}

/** 节点模式 */
export type NodeMode = 'PERSISTENT' | 'EPHEMERAL';

/** ZK 节点元数据（stat） */
export interface ZkNodeStat {
  czxid: string;
  mzxid: string;
  ctime: number;
  mtime: number;
  version: number;
  cversion: number;
  aversion: number;
  ephemeralOwner: string;
  dataLength: number;
  numChildren: number;
  pzxid: string;
}

/** ZK 树节点 */
export interface ZkTreeNode {
  name: string;
  path: string;
  hasChildren: boolean;
  stat: ZkNodeStat;
  children?: ZkTreeNode[];
  expanded?: boolean;
  loading?: boolean;
  /** 分页：子节点总数 */
  childrenTotal?: number;
  /** 分页：当前已加载偏移 */
  childrenOffset?: number;
  /** 分页：上一页返回的名称游标 */
  childrenCursor?: string | null;
  /** 分页：是否有更多子节点待加载 */
  hasMoreChildren?: boolean;
}

/** 节点数据 */
export interface ZkNodeData {
  path: string;
  data: string;
  format: string;
  stat: ZkNodeStat;
}

/** 数据格式枚举 */
export type DataFormat = 'json' | 'text' | 'xml' | 'binary';

/** === API 请求/响应类型 === */

/** 创建连接请求 */
export interface CreateConnectionRequest {
  address: string;
  port: number;
  name?: string;
  connectionTimeoutMs?: number;
  sessionTimeoutMs?: number;
}

/** 后端统一响应包装 */
export interface ApiResponse<T> {
  success: boolean;
  message?: string;
  data: T;
}

/** 创建连接响应（解包后） */
export interface CreateConnectionResponse {
  connectionId: string;
  address: string;
  port: number;
  name: string;
  status: ConnectionStatus;
  connectedAt: string;
}

/** 连接列表响应 = ConnectionVO 数组 */
export type ConnectionListResponse = CreateConnectionResponse[];

/** 节点列表响应（解包后） */
export interface NodeListResponse {
  path: string;
  nodes: ZkTreeNode[];
  /** 子节点总数（用于分页） */
  total: number;
  /** 当前页偏移 */
  offset: number;
  /** 每页大小 */
  limit: number;
  /** 下一页名称游标；无后续数据时为 null */
  nextCursor?: string | null;
  /** 是否仍有后续子节点 */
  hasMore?: boolean;
}

/** 节点数据响应（解包后） */
export interface NodeDataResponse {
  path: string;
  data: string;
  format: string;
  stat: ZkNodeStat;
}

/** 创建节点响应（解包后） */
export interface CreateNodeResponse {
  success: boolean;
  path: string;
}

/** 通用成功响应 */
export interface SuccessResponse {
  success: boolean;
}

/** 创建节点请求 */
export interface CreateNodeRequest {
  name: string;
  data: string;
  mode: NodeMode;
}

/** 更新节点数据请求 */
export interface UpdateNodeDataRequest {
  data: string;
  format: 'text' | 'base64';
}

/** 右键菜单项 */
export interface ContextMenuItem {
  label: string;
  action: string;
  disabled?: boolean;
  divider?: boolean;
}

/** 右键菜单位置 */
export interface ContextMenuPosition {
  x: number;
  y: number;
}

/** 持久化连接配置 */
export interface ConnectionConfig {
  address: string;
  port: number;
  name: string;
}

/** 连接健康状态 */
export interface ConnectionHealth {
  state: string;
  alive: boolean;
}
