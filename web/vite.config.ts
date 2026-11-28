/// <reference types="vitest/config" />
import { resolve } from 'node:path'
import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

// LinNasPro Web 管理端(Vue 3 + Vite + TS)。
// - dev:`npm run dev`,/api 代理到正在运行的服务端(默认 52780),旧 UI 不受影响。
// - build:输出到 web/dist(常规产物);`npm run build:embed` 仅在 P5 切换时
//   输出到 server/ui/dist 供 go:embed(会清空并覆盖旧 UI,谨慎使用)。
export default defineConfig({
  plugins: [vue()],
  // 服务端把 UI 挂在 /ui/ 路径下(http.StripPrefix),构建产物必须以 /ui/ 为基准
  base: '/ui/',
  resolve: {
    alias: {
      '@': resolve(process.cwd(), 'src'),
    },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    target: 'es2020',
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:52780',
        changeOrigin: true,
      },
    },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
})
