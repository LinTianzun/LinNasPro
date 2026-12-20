// 对话空间:多选 + 批量动作(复制 / 打包下载 / 转发 / 删除)。
// 从 SpaceView.vue 拆出的组合式(纯重构,行为不变)。
import { computed, ref, watch, type Ref } from 'vue'
import {
  deleteSpaceMessages,
  downloadSpaceZip,
  forwardSpaceMessages,
  type SpaceConversation,
  type SpaceMessage,
} from '@/api/modules/space'
import { joinCopiedMessages } from '@/lib/space'
import { collectSeqs, parseZipFilename, toggleSelected } from './spaceModel'
import { toast } from '@/stores/toast'

function errText(e: unknown, fallback: string): string {
  return e instanceof Error && e.message ? e.message : fallback
}

export function useSpaceBatch(deps: {
  msgs: Ref<SpaceMessage[]>
  convs: Ref<SpaceConversation[]>
  activeConvId: Ref<string>
  convParam: (id?: string) => string | undefined
  selectConv: (id: string) => void
  loadLatest: () => Promise<void>
  copyText: (text: string, ok?: string) => Promise<void>
  /** 批量删除后把命中结果一并摘掉。 */
  dropSearchHits: (seqs: number[]) => void
  /** 删除后刷新侧栏会话预览（最后一条摘要 / 时间）。 */
  onDeleted?: () => void
}) {
  const {
    msgs,
    convs,
    activeConvId,
    convParam,
    selectConv,
    loadLatest,
    copyText,
    dropSearchHits,
  } = deps

  /** 多选复制 */
  const selectMode = ref(false)
  const selectedSeqs = ref<number[]>([])
  /** 批量动作进行中(打包下载等) */
  const batchBusy = ref(false)

  // ---------- 批量转发 ----------
  const forwardOpen = ref(false)
  const forwardTargetId = ref('')
  const forwarding = ref(false)
  /** 目标会话候选:复用现有会话列表(我的设备 / 单聊 / 群聊)。 */
  const forwardTargets = computed(() => convs.value)

  // ---------- 批量删除 ----------
  const batchDeleteOpen = ref(false)
  const batchDeleting = ref(false)

  function enterSelect(seq = 0): void {
    selectMode.value = true
    selectedSeqs.value = seq > 0 ? [seq] : []
  }

  function toggleSelect(seq: number): void {
    selectedSeqs.value = toggleSelected(selectedSeqs.value, seq)
    if (!selectedSeqs.value.length) exitSelect()
  }

  function exitSelect(): void {
    selectMode.value = false
    selectedSeqs.value = []
  }

  function copySelected(): void {
    const list = msgs.value.filter((m) => selectedSeqs.value.includes(m.seq))
    if (!list.length) return
    const n = list.length
    void copyText(joinCopiedMessages(list), n > 1 ? `已复制 ${n} 条消息` : '已复制')
    exitSelect()
  }

  function saveBlob(blob: Blob, name: string): void {
    const href = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = href
    a.download = name || 'attachment'
    document.body.appendChild(a)
    a.click()
    a.remove()
    window.setTimeout(() => URL.revokeObjectURL(href), 1000)
  }

  /**
   * 批量下载:把选中消息的所有附件在服务端打成一个 zip,前端用 blob 触发下载。
   * 文件名优先取 Content-Disposition(服务端可给可读名),取不到回落 space-<conv>-<时间>.zip。
   */
  async function batchDownloadSelected(): Promise<void> {
    if (batchBusy.value) return
    const seqs = collectSeqs(msgs.value, selectedSeqs.value)
    if (!seqs.length) {
      toast('请先选择要下载的消息', 'info')
      return
    }
    batchBusy.value = true
    try {
      const { blob, disposition } = await downloadSpaceZip(convParam(), seqs)
      const name = parseZipFilename(disposition, { conv: convParam() ?? 'self' })
      saveBlob(blob, name)
      toast(`已打包下载 ${seqs.length} 条消息`, 'ok')
      exitSelect()
    } catch (e) {
      toast(errText(e, '打包下载失败'), 'err')
    } finally {
      batchBusy.value = false
    }
  }

  function openForward(): void {
    if (!selectedSeqs.value.length) {
      toast('请先选择要转发的消息', 'info')
      return
    }
    forwardTargetId.value = ''
    forwardOpen.value = true
  }

  async function submitForward(): Promise<void> {
    const to = forwardTargetId.value
    if (!to) {
      toast('请选择目标会话', 'info')
      return
    }
    const seqs = collectSeqs(msgs.value, selectedSeqs.value)
    if (!seqs.length || forwarding.value) return
    forwarding.value = true
    try {
      await forwardSpaceMessages({ fromConv: convParam(), seqs, toConv: convParam(to) })
      toast(`已转发 ${seqs.length} 条消息`, 'ok')
      forwardOpen.value = false
      exitSelect()
      // 切到目标会话并刷新(转发到当前会话时也刷新一次)。
      if (to === activeConvId.value) {
        await loadLatest()
      } else {
        selectConv(to)
      }
    } catch (e) {
      toast(errText(e, '转发失败'), 'err')
    } finally {
      forwarding.value = false
    }
  }

  function openBatchDelete(): void {
    if (!selectedSeqs.value.length) {
      toast('请先选择要删除的消息', 'info')
      return
    }
    batchDeleteOpen.value = true
  }

  async function confirmBatchDelete(): Promise<void> {
    const seqs = collectSeqs(msgs.value, selectedSeqs.value)
    if (!seqs.length || batchDeleting.value) return
    batchDeleting.value = true
    try {
      await deleteSpaceMessages(convParam(), seqs)
      const gone = new Set(seqs)
      msgs.value = msgs.value.filter((m) => !gone.has(m.seq))
      dropSearchHits(seqs)
      batchDeleteOpen.value = false
      toast(`已删除 ${seqs.length} 条消息`, 'ok')
      deps.onDeleted?.()
      exitSelect()
    } catch (e) {
      toast(errText(e, '删除失败'), 'err')
    } finally {
      batchDeleting.value = false
    }
  }

  // 消息被删除 / 重载后,清掉已不存在的选中项。
  watch(msgs, (list) => {
    if (!selectMode.value) return
    const alive = new Set(list.map((m) => m.seq))
    selectedSeqs.value = selectedSeqs.value.filter((s) => alive.has(s))
    if (!selectedSeqs.value.length) exitSelect()
  })

  return {
    selectMode,
    selectedSeqs,
    batchBusy,
    forwardOpen,
    forwardTargetId,
    forwarding,
    forwardTargets,
    batchDeleteOpen,
    batchDeleting,
    enterSelect,
    toggleSelect,
    exitSelect,
    copySelected,
    saveBlob,
    batchDownloadSelected,
    openForward,
    submitForward,
    openBatchDelete,
    confirmBatchDelete,
  }
}
