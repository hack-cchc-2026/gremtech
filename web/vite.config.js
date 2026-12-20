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
function localCameraOnly(bindings) {
  const install = server => { server.middlewares.use((req, res, next) => {
    const route = req.url?.split('?')[0];
    if (!route?.startsWith('/camera-stream') && !route?.startsWith('/area-camera-stream')) return next();
    const localHost = /^(localhost|127\.0\.0\.1|\[::1\])(?::\d+)?$/i.test(req.headers.host || '');
    if (!['/camera-stream','/area-camera-stream'].includes(route) || req.method !== 'GET' || !localHost || req.headers['sec-fetch-site'] === 'cross-site') {
      res.writeHead(403).end('Acceso local requerido');
      return;
    }
    const ip = req.socket.remoteAddress;
    if (!['127.0.0.1','::1','::ffff:127.0.0.1'].includes(ip)) {
      res.writeHead(403).end('Acceso local requerido');
      return;
    }
    const binding = bindings[route] || '';
    const requested = req.headers['x-empresa'] || '';
    if (binding !== requested) {
      res.writeHead(403).end('Fuente de video no asociada a la empresa');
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
  const areaCamera = localCameraConfig(process.env.GREMTECH_AREA_CENSORED_STREAM_URL || env.GREMTECH_AREA_CENSORED_STREAM_URL);
  // Versión publicada: el video censurado llega por el backend (mismo dominio), no por un puerto local.
  const videoEnBackend = (process.env.GREMTECH_VIDEO_EN_BACKEND || env.GREMTECH_VIDEO_EN_BACKEND) === '1';
  const bindings = {
    '/camera-stream': process.env.GREMTECH_CENSORED_EMPRESA || env.GREMTECH_CENSORED_EMPRESA || '',
    '/area-camera-stream': process.env.GREMTECH_AREA_CENSORED_EMPRESA || env.GREMTECH_AREA_CENSORED_EMPRESA || ''
  };
  const streamKind = key => {
    const value = process.env[key] || env[key];
    return ['example', 'camera', 'recorded'].includes(value) ? value : 'unknown';
  };
  const proxyFor = url => ({ target: url.origin, changeOrigin: true,
    rewrite: () => url.pathname + url.search,
    configure: proxy => proxy.on('proxyReq', request => {
      request.removeHeader('cookie');
      request.removeHeader('authorization');
    })
  });
  const cameraProxy = {
    ...(camera ? { '/camera-stream': proxyFor(camera) } : {}),
    ...(areaCamera ? { '/area-camera-stream': proxyFor(areaCamera) } : {})
  };
  return {
    plugins: [localCameraOnly(bindings)],
    define: { __CENSORED_STREAM_CONFIGURED__: JSON.stringify(Boolean(camera) || videoEnBackend),
      __AREA_CENSORED_STREAM_CONFIGURED__: JSON.stringify(Boolean(areaCamera) || videoEnBackend),
      __CENSORED_EMPRESA__: JSON.stringify(bindings['/camera-stream']),
      __AREA_CENSORED_EMPRESA__: JSON.stringify(bindings['/area-camera-stream']),
      __CENSORED_STREAM_KIND__: JSON.stringify(streamKind('GREMTECH_CENSORED_STREAM_KIND')),
      __AREA_CENSORED_STREAM_KIND__: JSON.stringify(streamKind('GREMTECH_AREA_CENSORED_STREAM_KIND')) },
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
