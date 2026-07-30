import apiClient from './index';
import type {
  ApiResponse,
  NodeListResponse,
  NodeDataResponse,
  CreateNodeResponse,
  SuccessResponse,
  CreateNodeRequest,
  UpdateNodeDataRequest,
  ZkTreeNode,
} from '@/types';

/** 获取子节点列表（支持分页） */
export async function getChildren(
  connectionId: string,
  path: string = '/',
  recursive: boolean = false,
  offset: number = 0,
  limit: number = 200,
  after?: string | null,
): Promise<NodeListResponse> {
  const { data } = await apiClient.get<ApiResponse<NodeListResponse>>(
    `/connections/${connectionId}/nodes`,
    { params: { path, recursive, offset, limit, after: after ?? undefined } },
  );
  return data.data;
}

/** 获取节点数据 */
export async function getNodeData(
  connectionId: string,
  path: string,
): Promise<NodeDataResponse> {
  const { data } = await apiClient.get<ApiResponse<NodeDataResponse>>(
    `/connections/${connectionId}/nodes/data`,
    { params: { path } },
  );
  return data.data;
}

/** 获取单个节点的轻量元数据，用于大目录下直接定位。 */
export async function getNodeMetadata(
  connectionId: string,
  path: string,
): Promise<ZkTreeNode> {
  const { data } = await apiClient.get<ApiResponse<ZkTreeNode>>(
    `/connections/${connectionId}/nodes/metadata`,
    { params: { path } },
  );
  return data.data;
}

/** 创建节点 */
export async function createNode(
  connectionId: string,
  parentPath: string,
  req: CreateNodeRequest,
): Promise<CreateNodeResponse> {
  const { data } = await apiClient.post<ApiResponse<CreateNodeResponse>>(
    `/connections/${connectionId}/nodes`,
    req,
    { params: { parentPath } },
  );
  return data.data;
}

/** 更新节点数据 */
export async function updateNodeData(
  connectionId: string,
  path: string,
  req: UpdateNodeDataRequest,
): Promise<SuccessResponse> {
  const { data } = await apiClient.put<ApiResponse<null>>(
    `/connections/${connectionId}/nodes/data`,
    req,
    { params: { path } },
  );
  return { success: data.success };
}

/** 删除节点 */
export async function deleteNode(
  connectionId: string,
  path: string,
  recursive: boolean = false,
): Promise<SuccessResponse> {
  const { data } = await apiClient.delete<ApiResponse<null>>(
    `/connections/${connectionId}/nodes`,
    { params: { path, recursive } },
  );
  return { success: data.success };
}

/** 加载最近访问 */
export async function loadRecent(connectionId: string): Promise<{name: string; path: string}[]> {
  const { data } = await apiClient.get<ApiResponse<{name: string; path: string}[]>>(
    `/connections/${connectionId}/recent`,
  );
  return data.data;
}

/** 保存最近访问 */
export async function saveRecent(connectionId: string, nodes: {name: string; path: string}[]): Promise<void> {
  await apiClient.post(`/connections/${connectionId}/recent`, nodes);
}

/** 搜索节点 */
export async function searchNodes(
  connectionId: string,
  q: string,
  path = '/',
  maxDepth = 5,
  maxResults = 50,
  signal?: AbortSignal,
): Promise<{ name: string; path: string; hasChildren: boolean }[]> {
  const { data } = await apiClient.get<ApiResponse<{ name: string; path: string; hasChildren: boolean }[]>>(
    `/connections/${connectionId}/nodes/search`,
    { params: { q, path, maxDepth, maxResults }, signal },
  );
  return data.data;
}
