/// <reference types="vitest/config" />
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

// LinNasPro Web 管理端(Vue 3 + Vite + TS)。
// - dev:`npm run dev`,/api 代理到正在运行的服务端(默认 52780),旧 UI 不受影响。
// - build:输出到 web/dist(常规产物);`npm run build:embed` 仅在 P5 切换时
//   输出到 server/ui/dist 供 go:embed(会清空并覆盖旧 UI,谨慎使用)。
const pkg = JSON.parse(
  readFileSync(resolve(process.cwd(), 'package.json'), 'utf8'),
) as { version: string }

export default defineConfig({
  plugins: [vue()],
  // 构建期注入 Web 管理端版本号,避免页面里手写版本导致与 package.json 漂移
  define: {
    __WEB_VERSION__: JSON.stringify(pkg.version),
  },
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
    coverage: {
      provider: 'v8',
      reporter: ['text', 'html', 'lcovonly'],
      // 阈值只对 src/lib 主战场设——这里是所有纯逻辑单测的归宿
      // src/api 虽有模块级单测,但 admin.ts、vault.ts 等薄封装 0% 拉低整体
      // .vue 组件靠 Playwright E2E 覆盖,不在 Vitest 阈值范围内
      include: ['src/lib/**'],
      exclude: ['**/*.vue', '**/*.spec.ts', '**/node_modules/**', 'e2e/**'],
      thresholds: {
        lines: 70,      // 当前 lib 实际 72.16%
        functions: 80,  // 当前 lib 实际 90.47%
        branches: 75,   // 当前 lib 实际 87.21%
      },
    },
  },
})
