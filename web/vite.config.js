import { defineConfig, loadEnv } from 'vite';
import { fileURLToPath } from 'node:url';
function localCameraConfig(raw) {
  if (!raw) return null;
  const url = new URL(raw);
  if (url.protocol !== 'http:' || !['localhost','127.0.0.1','[::1]'].includes(url.hostname) || url.username || url.password || url.hash) {
    throw new Error('GREMTECH_CENSORED_STREAM_URL debe ser una URL HTTP de loopback sin credenciales.');
  }
  return url;
}
function localCameraOnly() {
  const install = server => { server.middlewares.use((req, res, next) => {
    const route = req.url?.split('?')[0];
    if (!route?.startsWith('/camera-stream')) return next();
    const localHost = /^(localhost|127\.0\.0\.1|\[::1\])(?::\d+)?$/i.test(req.headers.host || '');
    if (route !== '/camera-stream' || req.method !== 'GET' || !localHost || req.headers['sec-fetch-site'] === 'cross-site') {
      res.writeHead(403).end('Acceso local requerido');
      return;
    }
    const ip = req.socket.remoteAddress;
    if (!['127.0.0.1','::1','::ffff:127.0.0.1'].includes(ip)) {
      res.writeHead(403).end('Acceso local requerido');
      return;
    }
    next();
  }); };
  return { name: 'local-camera-only', configureServer: install, configurePreviewServer: install };
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const backend = process.env.GREMTECH_BACKEND_URL || env.GREMTECH_BACKEND_URL || 'http://127.0.0.1:8080';
  const camera = localCameraConfig(process.env.GREMTECH_CENSORED_STREAM_URL || env.GREMTECH_CENSORED_STREAM_URL);
  const cameraProxy = camera ? { '/camera-stream': {
    target: camera.origin, changeOrigin: true,
    rewrite: () => camera.pathname + camera.search,
    configure: proxy => proxy.on('proxyReq', request => {
      request.removeHeader('cookie');
      request.removeHeader('authorization');
    })
  } } : {};
  return {
    plugins: [localCameraOnly()],
    define: { __CENSORED_STREAM_CONFIGURED__: JSON.stringify(Boolean(camera)) },
    preview: { proxy: cameraProxy },
    server: {
      port: 5173,
      proxy: {
        ...cameraProxy,
        '/api': { target: backend, changeOrigin: true },
        '/ws': { target: backend.replace(/^http/, 'ws'), ws: true }
      },
      fs: { allow: [fileURLToPath(new URL('..', import.meta.url))] }
    }
  };
});
