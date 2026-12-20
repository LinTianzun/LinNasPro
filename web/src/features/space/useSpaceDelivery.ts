// 对话空间:消息生命周期状态。发送中由输入区 loading 展示,落盘成功先标「已落盘」,
// 短暂延迟后标「已同步设备」;服务端消息默认视作已同步。纯前端视图状态,不入库。
import { ref, type Ref } from 'vue'

export type DeliveryStatus = 'saved' | 'synced' | ''

const SYNC_DELAY_MS = 1200

export function useSpaceDelivery(msgs: Ref<{ seq: number }[]>) {
  const statuses = ref<Record<number, DeliveryStatus>>({})
  const timers = new Map<number, number>()

  function statusOf(seq: number): DeliveryStatus {
    if (statuses.value[seq]) return statuses.value[seq]
    return msgs.value.some((m) => m.seq === seq) ? 'synced' : ''
  }

  /** 刚落盘:先给「已落盘」,下一拍补「已同步设备」。 */
  function markSent(seq: number): void {
    statuses.value = { ...statuses.value, [seq]: 'saved' }
    const old = timers.get(seq)
    if (old !== undefined) window.clearTimeout(old)
    timers.set(seq, window.setTimeout(() => {
      timers.delete(seq)
      statuses.value = { ...statuses.value, [seq]: 'synced' }
    }, SYNC_DELAY_MS))
  }

  /** 切换会话 / 清空线程时清掉本机临时状态。 */
  function reset(): void {
    for (const t of timers.values()) window.clearTimeout(t)
    timers.clear()
    statuses.value = {}
  }

  function drop(seq: number): void {
    const t = timers.get(seq)
    if (t !== undefined) window.clearTimeout(t)
    timers.delete(seq)
    if (statuses.value[seq]) {
      const next = { ...statuses.value }
      delete next[seq]
      statuses.value = next
    }
  }

  return { statusOf, markSent, reset, drop }
}
