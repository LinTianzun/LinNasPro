// 极简 TTL 缓存:同一接口在短窗口内只打一次,显式失效钩子用于写操作后。
type Entry<T> = { at: number; value: Promise<T> }

const store = new Map<string, Entry<unknown>>()

export function cached<T>(key: string, ttlMs: number, fn: () => Promise<T>): Promise<T> {
  const hit = store.get(key) as Entry<T> | undefined
  if (hit && Date.now() - hit.at < ttlMs) return hit.value
  const value = fn().catch((e: unknown) => {
    store.delete(key)
    throw e
  })
  store.set(key, { at: Date.now(), value })
  return value
}

export function invalidate(key: string): void {
  store.delete(key)
}

export function invalidateByPrefix(prefix: string): void {
  for (const k of [...store.keys()]) if (k.startsWith(prefix)) store.delete(k)
}

/** 测试用:清空所有缓存 */
export function clearTtlCache(): void {
  store.clear()
}
