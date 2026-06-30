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
  const { data } = await apiClient.post<ApiResponse<CreateConnectionResponse>>(
    '/connections',
    req,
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
