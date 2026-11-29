// 「不在媒体库展示」纯逻辑:根据 app.libs 里的 mediaHide 前缀判断某虚拟路径是否被隐藏。
// 与服务端 media_hide.go 的 mediaHiddenPrefixes / vpathMediaHidden 语义对齐(大小写不敏感)。
import type { Library } from '@/api/modules/system'

export function normalizeRel(s: string): string {
  return s.trim().replace(/\\/g, '/').replace(/^\/+|\/+$/g, '')
}

export function mediaHiddenPrefixes(libs: Library[]): string[] {
  const out: string[] = []
  for (const lib of libs) {
    for (const rel of lib.mediaHide ?? []) {
      const n = normalizeRel(rel)
      if (n) out.push(`/${lib.id}/${n}`)
    }
  }
  return out
}

export function isPathMediaHidden(vpath: string, libs: Library[]): boolean {
  const vp = vpath.replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
  if (!vp) return false
  for (const p of mediaHiddenPrefixes(libs)) {
    const pl = p.replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
    if (!pl) continue
    if (vp === pl || vp.startsWith(pl + '/')) return true
  }
  return false
}
