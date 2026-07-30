import axios, { type AxiosInstance, type AxiosError } from 'axios';

/** 创建 Axios 实例，配置基础 URL */
const apiClient: AxiosInstance = axios.create({
  baseURL: '/api',
  timeout: 15000,
  headers: {
    'Content-Type': 'application/json',
  },
});

/** 请求拦截器 — 可在此处添加 token 等 */
apiClient.interceptors.request.use(
  (config) => config,
  (error: AxiosError) => Promise.reject(error),
);

/** 响应拦截器 — 统一错误处理 */
apiClient.interceptors.response.use(
  (response) => response,
  (error: AxiosError) => {
    const message =
      (error.response?.data as { message?: string })?.message ??
      error.message ??
      '请求失败';
    if (!axios.isCancel(error)) {
      console.error(`[API Error] ${message}`);
    }
    return Promise.reject(error);
  },
);

export default apiClient;
