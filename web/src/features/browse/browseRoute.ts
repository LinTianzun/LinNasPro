// 文件浏览的目录深链:?lib=<库>&path=<虚拟路径>。
// 聚合范围用 ?scope=&id=,两者共用同一个 query,所以目录导航只拥有
// lib/path/scope/id 四个键,其余(如 ?play=)原样保留,避免互相踩掉。
import type { LocationQuery } from 'vue-router'

/** 库根路径。 */
export function libRoot(libId: string): string {
  return `/${libId}`
}

/**
 * 把 URL 里的 path 归一到当前库内。
 * 支持三种写法:空(库根)、完整虚拟路径(/lib1/子目录)、相对路径(子目录)。
 * 指向别的库时按相对路径处理,避免跨库路径被写进当前库的深链。
 */
export function normalizeDirPath(libId: string, raw: string): string {
  const root = libRoot(libId)
  const p = String(raw || '').trim()
  if (!p || p === libId || p === root) return root
  const full = p.startsWith('/') ? p : `/${p}`
  if (full === root) return root
  if (full.startsWith(`${root}/`)) return full
  return `${root}/${full.replace(/^\/+/, '')}`
}

/** 目录导航要写回的 query:只改 lib/path/scope/id,其它键保持原样。 */
export function dirQueryOf(current: LocationQuery, libId: string, path: string): LocationQuery {
  const out: LocationQuery = { ...current }
  delete out.scope
  delete out.lib
  delete out.path
  delete out.id
  out.lib = libId
  const p = normalizeDirPath(libId, path)
  // 库根不需要 path,URL 更短;带 path 的库根也视为同一个查询。
  if (p !== libRoot(libId)) out.path = p
  return out
}

/** query 是否等价(只比字符串值,避免数组/顺序造成假差异)。 */
export function sameQuery(a: LocationQuery, b: LocationQuery): boolean {
  const keys = new Set([...Object.keys(a), ...Object.keys(b)])
  for (const key of keys) {
    if (String(a[key] ?? '') !== String(b[key] ?? '')) return false
  }
  return true
}
