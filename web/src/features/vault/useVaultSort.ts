// 保险箱目录/平铺清单的排序偏好与纯排序逻辑(个人偏好按浏览器持久化,不跨账号共享)。
import { ref, watch } from 'vue'
import { lsGet, lsSet } from '@/lib/safeStorage'

export type VaultSortKey = 'name' | 'mtime' | 'size'
export interface VaultSort {
  key: VaultSortKey
  /** 是否降序(名称默认 A→Z,时间/大小默认大→小)。 */
  desc: boolean
}

const LS_SORT = 'linnas_vault_sort_v1'
const KEYS: VaultSortKey[] = ['name', 'mtime', 'size']

function load(): VaultSort {
  const raw = lsGet(LS_SORT, '')
  if (raw) {
    const i = raw.indexOf(':')
    const key = raw.slice(0, i) as VaultSortKey
    const desc = raw.slice(i + 1) === 'desc'
    if (KEYS.includes(key)) return { key, desc }
  }
  return { key: 'name', desc: false }
}

export function useVaultSort() {
  const sort = ref<VaultSort>(load())
  watch(sort, (v) => lsSet(LS_SORT, `${v.key}:${v.desc ? 'desc' : 'asc'}`), { deep: true })
  return { sort }
}

/**
 * 目录永远排在文件前面;同一组内按所选字段比较,方向由 desc 控制。
 * 结果复制返回,不改原数组;相等时回落到名称,保证列表稳定不抖。
 */
export function sortVaultEntries<T extends { isDir: boolean; name: string; modTime: number; size: number }>(
  list: readonly T[],
  sort: VaultSort,
): T[] {
  const collator = new Intl.Collator('zh-Hans-CN', { numeric: true, sensitivity: 'base' })
  const sign = sort.desc ? -1 : 1
  const primary = (a: T, b: T): number => {
    if (sort.key === 'mtime') return (a.modTime || 0) - (b.modTime || 0)
    if (sort.key === 'size') return (a.size || 0) - (b.size || 0)
    return collator.compare(a.name, b.name)
  }
  return list.slice().sort((a, b) => {
    if (a.isDir !== b.isDir) return a.isDir ? -1 : 1
    return primary(a, b) * sign || collator.compare(a.name, b.name)
  })
}

/** 切换字段时给出符合直觉的默认方向(名称升序,时间/大小降序)。 */
// 注:sortVaultEntries 的 desc 通过 sign 乘法作用于主比较;名称降序是 Z→A。
export function defaultDesc(key: VaultSortKey): boolean {
  return key !== 'name'
}