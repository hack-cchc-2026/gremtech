import { defineConfig, loadEnv } from 'vite';
import { fileURLToPath } from 'node:url';
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const backend = process.env.GREMTECH_BACKEND_URL || env.GREMTECH_BACKEND_URL || 'http://127.0.0.1:8080';
  return {
    server: {
      port: 5173,
      proxy: {
        '/api': { target: backend, changeOrigin: true },
        '/ws': { target: backend.replace(/^http/, 'ws'), ws: true }
      },
      fs: { allow: [fileURLToPath(new URL('..', import.meta.url))] }
    }
  };
});
