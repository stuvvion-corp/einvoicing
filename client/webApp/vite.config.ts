import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { fileURLToPath, URL } from 'node:url';

export default defineConfig({
  root: '.',
  plugins: [react(), tailwindcss()],
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  // 8080: Management. El backend de facturación no admite CORS (OPTIONS denegado): la web se sirve en su mismo origen.
  // En desarrollo, Vite reenvía /api al backend local (SERVER_PORT=8083).
  server: { port: 8093, strictPort: true, proxy: { '/api': 'http://localhost:8083' } },
});