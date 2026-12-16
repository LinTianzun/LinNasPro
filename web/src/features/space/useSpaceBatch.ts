import { deleteSpaceMessages, downloadSpaceZip, forwardSpaceMessages } from '@/api/modules/space'
import { collectSeqs, parseZipFilename } from './spaceModel'
import { toast } from '@/stores/toast'

export function useSpaceBatch(deps: { msgs: import("vue").Ref<SpaceMessage[]>, convs: import("vue").Ref<SpaceConversation[]>, selectMode: import("vue").Ref<boolean>, selectedSeqs: import("vue").Ref<number[]> },) {
function enterSelect(seq = 0) {
  selectMode.value = true
  selectedSeqs.value = seq > 0 ? [seq] : []
}

function toggleSelect(seq: number) {
  selectedSeqs.value = toggleSelected(selectedSeqs.value, seq)
  if (!selectedSeqs.value.length) exitSelect()
}

function exitSelect() {
  selectMode.value = false
  selectedSeqs.value = []
}

function copySelected() {
  const list = msgs.value.filter((m) => selectedSeqs.value.includes(m.seq))
  if (!list.length) return
  const n = list.length
  void copyText(joinCopiedMessages(list), n > 1 ? `已复制 ${n} 条消息` : '已复制')
  exitSelect()
}

const batchBusy = ref(false)

function saveBlob(blob: Blob, name: string) {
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
 * 批量下载：把选中消息的所有附件在服务端打成一个 zip，前端用 blob 触发下载。
 * 文件名优先取 Content-Disposition（服务端可给可读名），取不到回落 space-<conv>-<时间>.zip。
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

// ---------- 批量转发 ----------
const forwardOpen = ref(false)
const forwardTargetId = ref('')
const forwarding = ref(false)
/** 目标会话候选：复用现有会话列表（我的设备 / 单聊 / 群聊）。 */
const forwardTargets = computed(() => convs.value)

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
    // 切到目标会话并刷新（转发到当前会话时也刷新一次）。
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

// ---------- 批量删除 ----------
const batchDeleteOpen = ref(false)
const batchDeleting = ref(false)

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
    searchHits.value = searchHits.value.filter((m) => !gone.has(m.seq))
    batchDeleteOpen.value = false
    toast(`已删除 ${seqs.length} 条消息`, 'ok')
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
    enterSelect, toggleSelect, exitSelect, copySelected,
    batchDownloadSelected, openForward, submitForward,
    openBatchDelete, confirmBatchDelete,
  }
}
