// 保险箱「存储库总览」根卡选中态的纯逻辑,便于单测;VaultView 只负责事件与渲染。
//
// 约定与「我的文件」/内部条目一致:
// - 单击 = 选中该存储库并在右侧详情显示;双击 = 进入该库保险箱;
//   (触摸屏无双击手势,单击即进入,判定见 ./vaultClick 的 shouldOpenOnClick)
// - 方向键在根卡之间移动选中,Enter 进入,空格确认选中。
import type { VaultRootStat } from '@/api/modules/vault'

/** 主根 id 为 ""，统一映射成 'primary' 作为稳定 key（DOM 与目录映射都用它）。 */
export function rootKey(r: Pick<VaultRootStat, 'id'>): string {
  return r.id || 'primary'
}

/** 当前选中的根是否就是这张卡（按 id / primary 比对，避免对象引用变化失效）。 */
export function isRootSelected(
  selected: Pick<VaultRootStat, 'id'> | null | undefined,
  r: Pick<VaultRootStat, 'id'>,
): boolean {
  return !!selected && rootKey(selected) === rootKey(r)
}

/** 按 key 找回根详情（选中态刷新、按 id 取详情都用它）。 */
export function findRootByKey(roots: VaultRootStat[], key: string): VaultRootStat | null {
  return roots.find((r) => rootKey(r) === key) ?? null
}

/**
 * 由 /api/settings 的 vaultRoots(id → dir)建立「库目录绝对路径」映射。
 * /api/vault/roots 只给用量、不含物理路径，根详情的 `dir` 从这里补齐。
 */
export function dirMapOf(
  settingsRoots: { id: string; dir: string }[] | null | undefined,
): Record<string, string> {
  const map: Record<string, string> = {}
  for (const s of settingsRoots ?? []) map[s.id || 'primary'] = s.dir
  return map
}

/**
 * 方向键移动后的根卡光标下标。cur = -1 表示尚未选中任何卡:
 * 向下从第一张开始、向上停在第一张;结果夹在 [0, len-1],空列表返回 -1。
 */
export function moveRootCursor(cur: number, delta: number, len: number): number {
  if (len <= 0) return -1
  const base = cur < 0 ? (delta > 0 ? -1 : 0) : cur
  return Math.max(0, Math.min(base + delta, len - 1))
}
