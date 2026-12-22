// 分享批量操作:批量撤销(单请求 DELETE /api/shares?ids=…)与批量复制链接。
// 从 BrowseView.vue 拆出,避免巨型组件继续膨胀(行数守卫 ≤2500)。
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { sharesDeleteBatch } from '@/api/modules/shares'
import type { AggRow } from './agg'

/** 批量撤销分享:一次请求提交全部 id,确认后执行;完成后回调刷新列表/计数。 */
export async function batchRevokeShares(rows: AggRow[], onDone: () => Promise<void> | void): Promise<void> {
  if (!rows.length) return
  const ok = await askConfirm({
    title: `撤销 ${rows.length} 个分享`,
    text: `撤销后这 ${rows.length} 个链接立即失效,已发出的二维码与口令一并作废。`,
    confirmText: '全部撤销',
  })
  if (!ok) return
  try {
    await sharesDeleteBatch(rows.map((r) => r.key))
    toast(`已撤销 ${rows.length} 个分享`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '批量撤销失败', 'err')
  }
  await onDone()
}

/** 批量复制选中分享的完整链接(每行一个)。 */
export async function batchCopyShareLinks(rows: AggRow[], origin: string): Promise<void> {
  const withUrl = rows.filter((r) => r.url)
  if (!withUrl.length) {
    toast('选中的分享暂无可用链接', 'err')
    return
  }
  const text = withUrl.map((r) => `${origin}${r.url}`).join('\n')
  try {
    await navigator.clipboard.writeText(text)
    toast(`已复制 ${withUrl.length} 条分享链接`, 'ok')
  } catch {
    toast('复制失败，请检查剪贴板权限', 'err')
  }
}