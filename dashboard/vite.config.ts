import vue from '@vitejs/plugin-vue';
import { defineConfig, type ProxyOptions } from 'vite';

// Solo para desarrollo: lo compilado lo sirve el propio orquestador.
const target = `http://127.0.0.1:${process.env.ORCHESTRATOR_PORT ?? 5280}`;
const own = new Set(['http://127.0.0.1:5173', 'http://localhost:5173']);

/** El orquestador solo acepta su propio origen: se traduce el de la página de Vite, y ningún otro. */
const proxy: ProxyOptions = {
  target,
  changeOrigin: true,
  ws: true,
  configure(server) {
    for (const event of ['proxyReq', 'proxyReqWs'] as const) {
      server.on(event, (outgoing: { setHeader(name: string, value: string): void }, incoming: { headers: { origin?: string } }) => {
        if (incoming.headers.origin && own.has(incoming.headers.origin)) outgoing.setHeader('origin', target);
      });
    }
  },
};

export default defineConfig({
  plugins: [vue()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: { '/projects': proxy, '/workers': proxy, '/hub': proxy },
  },
});
