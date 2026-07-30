import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import { resolve } from 'path';

const backendUrl = process.env.ZK_CONSOLE_BACKEND_URL || 'http://127.0.0.1:2188';
const proxyOrigin = process.env.ZK_CONSOLE_PROXY_ORIGIN;

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': resolve(__dirname, 'src'),
    },
  },
  server: {
    port: 3000,
    proxy: {
      '/api': {
        target: backendUrl,
        changeOrigin: true,
        headers: proxyOrigin ? { Origin: proxyOrigin } : undefined,
      },
      '/ws': {
        target: backendUrl.replace(/^http/, 'ws'),
        ws: true,
        changeOrigin: false,
        headers: proxyOrigin ? { Origin: proxyOrigin } : undefined,
      },
    },
  },
});
