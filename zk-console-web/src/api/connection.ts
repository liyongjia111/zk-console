import apiClient from './index';
import type {
  ApiResponse,
  CreateConnectionRequest,
  CreateConnectionResponse,
  ConnectionListResponse,
  SuccessResponse,
  ConnectionConfig,
  ConnectionHealth,
} from '@/types';

/** 创建连接 */
export async function createConnection(
  req: CreateConnectionRequest,
): Promise<CreateConnectionResponse> {
  const connectionTimeout = Math.min(
    60_000,
    Math.max(1_000, req.connectionTimeoutMs ?? 15_000),
  );
  const { data } = await apiClient.post<ApiResponse<CreateConnectionResponse>>(
    '/connections',
    req,
    // HTTP 超时必须略大于后端 ZooKeeper 连接预算，避免后端成功后前端误判失败。
    { timeout: connectionTimeout + 5_000 },
  );
  return data.data;
}

/** 断开连接（删除连接） */
export async function deleteConnection(
  connectionId: string,
): Promise<SuccessResponse> {
  const { data } = await apiClient.delete<ApiResponse<null>>(
    `/connections/${connectionId}`,
  );
  return { success: data.success };
}

/** 获取所有连接 */
export async function getConnections(): Promise<ConnectionListResponse> {
  const { data } = await apiClient.get<ApiResponse<ConnectionListResponse>>('/connections');
  return data.data;
}

/** 加载已保存的连接配置 */
export async function loadConfig(): Promise<ConnectionConfig[]> {
  const { data } = await apiClient.get<ApiResponse<ConnectionConfig[]>>('/connections/config');
  return data.data;
}

/** 保存连接配置 */
export async function saveConfig(configs: ConnectionConfig[]): Promise<void> {
  await apiClient.post('/connections/config', configs);
}

/** 检查连接健康状态 */
export async function checkHealth(connectionId: string): Promise<ConnectionHealth> {
  const { data } = await apiClient.get<ApiResponse<ConnectionHealth>>(
    `/connections/${connectionId}/health`,
  );
  return data.data;
}
