// 防御式 localStorage 封装(W-05):Safari 隐私模式 / 企业策略禁用存储时,
// 任何 getItem/setItem/removeItem 都可能抛 SecurityError,直接调用会在
// 模块加载或状态初始化时炸掉整个页面。这里统一 try/catch 并回退默认值。
// 与 lib/device.ts 的 localDeviceId、lib/offlineCache.ts 的 defaultStorage 同思路。

function storage(): Storage | null {
  try {
    if (typeof localStorage !== 'undefined' && localStorage) return localStorage
  } catch {
    /* 隐私模式等可能抛异常 */
  }
  return null
}

/** 读取字符串;异常或缺失时返回 fallback。 */
export function lsGet(key: string, fallback = ''): string {
  try {
    return storage()?.getItem(key) ?? fallback
  } catch {
    return fallback
  }
}

/** 写入字符串;失败静默(功能降级,不中断 UI)。 */
export function lsSet(key: string, value: string): void {
  try {
    storage()?.setItem(key, value)
  } catch {
    /* 存储不可用时静默降级 */
  }
}

/** 删除;失败静默。 */
export function lsRemove(key: string): void {
  try {
    storage()?.removeItem(key)
  } catch {
    /* 存储不可用时静默降级 */
  }
}
