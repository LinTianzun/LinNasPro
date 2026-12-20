// 对话空间:会话内「文件」聚合视图 + 附件保存到存储库。
// 从 SpaceView.vue 拆出的组合式(纯重构,行为不变)。
import { computed, ref, type Ref } from 'vue'
import {
  listSpaceMessages,
  saveSpaceAttachment,
  type SpaceAttachment,
  type SpaceMessage,
} from '@/api/modules/space'
import { attachmentUrl } from './spaceModel'
import { groupSpaceFiles, type SpaceFileGroup } from './spaceFiles'
import { convKey, loadHiddenFiles, saveHiddenFiles } from './spaceLocalState'
import { toast } from '@/stores/toast'

function errText(e: unknown, fallback: string): string {
  return e instanceof Error && e.message ? e.message : fallback
}

export function useSpaceFiles(deps: {
  convParam: (id?: string) => string | undefined
  activeConvId: Ref<string>
}) {
  const { convParam, activeConvId } = deps

  // ---------- 已从落盘列表移除的附件（按会话持久化，可从 toast 撤销） ----------
  const hiddenStore = ref<Record<string, string[]>>(loadHiddenFiles())
  const hiddenIds = computed<Set<string>>(() => new Set(hiddenStore.value[convKey(activeConvId.value)] ?? []))

  function hideAttachment(id: string): void {
    if (!id) return
    const key = convKey(activeConvId.value)
    const cur = hiddenStore.value[key] ?? []
    if (cur.includes(id)) return
    hiddenStore.value = { ...hiddenStore.value, [key]: [...cur, id] }
    saveHiddenFiles(hiddenStore.value)
  }

  function restoreHidden(id: string): void {
    const key = convKey(activeConvId.value)
    const cur = hiddenStore.value[key] ?? []
    if (!cur.includes(id)) return
    hiddenStore.value = { ...hiddenStore.value, [key]: cur.filter((x) => x !== id) }
    saveHiddenFiles(hiddenStore.value)
  }

  // ---------- 会话内「文件」聚合视图 ----------
  const filesOpen = ref(false)
  const filesLoading = ref(false)
  const filesGroups = ref<SpaceFileGroup[]>([])
  /** 缩略图加载失败(如 PDF / 无 ffmpeg)的附件 id,落回类型图标。 */
  const thumbFailed = ref<Record<string, boolean>>({})
  const filesTotal = computed(() => filesGroups.value.reduce((n, g) => n + g.items.length, 0))

  // ---------- 附件保存到存储库 ----------
  const saveTarget = ref<SpaceAttachment | null>(null)
  const saveOpen = ref(false)
  const saving = ref(false)

  function beginSave(a: SpaceAttachment): void {
    saveTarget.value = a
    saveOpen.value = true
  }

  async function onSaveDir(vpath: string): Promise<void> {
    const att = saveTarget.value
    if (!att || saving.value) return
    saving.value = true
    try {
      const r = await saveSpaceAttachment(att.id, vpath)
      toast(`已保存为 ${r.name}`, 'ok')
      saveOpen.value = false
      saveTarget.value = null
    } catch (e) {
      toast(errText(e, '保存失败'), 'err')
    } finally {
      saving.value = false
    }
  }

  /** 分页拉全量消息(向前翻历史),用于「文件」聚合视图,避免只拿到首屏。 */
  async function fetchAllMessagesForFiles(): Promise<SpaceMessage[]> {
    const bySeq = new Map<number, SpaceMessage>()
    let before: number | undefined
    for (let i = 0; i < 500; i += 1) {
      const r = await listSpaceMessages({ before, limit: 200, conv: convParam() })
      const batch = r.messages ?? []
      for (const m of batch) bySeq.set(m.seq, m)
      if (batch.length < 200) break
      const minSeq = batch.reduce((n, m) => Math.min(n, m.seq), Number.POSITIVE_INFINITY)
      if (!Number.isFinite(minSeq) || minSeq <= 1) break
      if (before !== undefined && minSeq >= before) break
      before = minSeq
    }
    return [...bySeq.values()].sort((a, b) => a.seq - b.seq)
  }

  async function openFiles(): Promise<void> {
    filesOpen.value = true
    filesLoading.value = true
    filesGroups.value = []
    thumbFailed.value = {}
    try {
      const grouped = groupSpaceFiles(await fetchAllMessagesForFiles())
      // 已从落盘列表删除的附件不出现在会话文件弹层（删除记录按会话持久化，可撤销）。
      filesGroups.value = grouped
        .map((g) => ({ ...g, items: g.items.filter((it) => !hiddenIds.value.has(it.attachment.id)) }))
        .filter((g) => g.items.length > 0)
    } catch (e) {
      toast(errText(e, '加载文件列表失败'), 'err')
      filesOpen.value = false
    } finally {
      filesLoading.value = false
    }
  }

  function onThumbError(id: string): void {
    thumbFailed.value = { ...thumbFailed.value, [id]: true }
  }

  /** 预览聚合视图里的文件:图片走图片预览,其余在新标签打开(音视频可在线播放)。 */
  function previewFile(a: SpaceAttachment): void {
    window.open(attachmentUrl(a), '_blank', 'noopener')
  }

  return {
    filesOpen,
    filesLoading,
    filesGroups,
    filesTotal,
    hiddenIds,
    hideAttachment,
    restoreHidden,
    thumbFailed,
    saveTarget,
    saveOpen,
    saving,
    beginSave,
    onSaveDir,
    fetchAllMessagesForFiles,
    openFiles,
    onThumbError,
    previewFile,
  }
}
