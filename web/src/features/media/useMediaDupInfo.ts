// 媒体库的「重复照片」与「媒体信息」两个弹窗:从 MediaView 拆出的第 4 批(2026-12-17,纯重构)。
// 扫描轮询与信息弹窗的状态在这里;父组件把筛选用的 lib 传进来,模板照常绑定。
import { computed, ref } from 'vue'
import type { Ref } from 'vue'
import type { IndexHit } from '@/api/modules/media'
import { info as fileInfo, type InfoResult } from '@/api/modules/files'
import { dupScan, dupStatus, type DupStatus } from '@/api/modules/storage'
import { toast } from '@/stores/toast'

export function useMediaDupInfo(deps: { lib: Ref<string> }) {
  const { lib } = deps

  // ---- 重复照片 ----
  const dupOpen = ref(false)
  const dupBusy = ref(false)
  const dup = ref<DupStatus | null>(null)
  let dupTimer = 0
  const dupGroups = computed(() => (dup.value?.groups ?? []).filter((g) => Array.isArray(g.files) && g.files.length > 0))
  const dupPct = computed(() => {
    const p = dup.value?.progress
    if (!p || !p.total) return 0
    return Math.min(100, Math.round((p.done / p.total) * 100))
  })
  const dupWaste = computed(() =>
    dupGroups.value.reduce((sum, g) => sum + g.size * (g.files.length - 1), 0),
  )

  async function openDuplicates() {
    dupOpen.value = true
    dupBusy.value = true
    try {
      await dupScan({ kind: 'image', minSizeMB: 0, lib: lib.value || undefined })
      await pollDup()
    } catch (e) {
      toast(e instanceof Error ? e.message : '重复照片扫描失败', 'err')
    } finally {
      dupBusy.value = false
    }
  }

  async function pollDup() {
    try {
      dup.value = await dupStatus()
      if (dup.value.scanning) {
        dupTimer = window.setTimeout(() => void pollDup(), 1200)
      }
    } catch {
      /* 轮询失败下次重试 */
    }
  }

  // ---- 媒体信息 ----
  const infoOpen = ref(false)
  const infoBusy = ref(false)
  const infoData = ref<InfoResult | null>(null)

  async function showInfo(h: IndexHit) {
    infoOpen.value = true
    infoBusy.value = true
    infoData.value = null
    try {
      infoData.value = await fileInfo(h.path)
    } catch (e) {
      toast(e instanceof Error ? e.message : '读取媒体信息失败', 'err')
    } finally {
      infoBusy.value = false
    }
  }

  function disposeDupInfo() {
    window.clearTimeout(dupTimer)
  }

  return {
    dupOpen, dupBusy, dup, dupGroups, dupPct, dupWaste, openDuplicates, pollDup,
    infoOpen, infoBusy, infoData, showInfo, disposeDupInfo,
  }
}
