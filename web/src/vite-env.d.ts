/// <reference types="vite/client" />

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  // 宽松 shim:仅供非 vue-tsc 工具识别;vue-tsc 会按 SFC 真实类型解析。
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const component: DefineComponent<Record<string, unknown>, Record<string, unknown>, any>
  export default component
}

/** 构建期由 vite define 注入的 Web 管理端版本号(取自 package.json)。 */
declare const __WEB_VERSION__: string
