import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: { port: 5173, strictPort: true, proxy: { '^/api/v2(?:/|\\?|$)': { target: 'http://127.0.0.1:8080', changeOrigin: true }, '/api': { target: 'http://localhost:8080', changeOrigin: true } } },
  resolve: { alias: { '@': new URL('./src', import.meta.url).pathname.replace(/^\/(\w:)/, '$1') } },
  test: { environment: 'node' },
})
