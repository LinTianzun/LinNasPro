// 文件浏览页的静默同步:轮询退避 + 上传完成即时刷新 + 可见性生命周期。
// 失败不推翻列表、也不弹整页错误;回前台立刻重试。
import { onBeforeUnmount, onMounted, watch } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import { useUploadStore } from '@/stores/upload'

export function useBrowseSync(getAnyDialogOpen: () => boolean) {
  const store = useBrowseStore()
  const up = useUploadStore()

  const SYNC_MS = 10000
  const SYNC_BACKOFF = [8000, 16000, 32000]
  let syncTimer: number | undefined
  let uploadSyncTimer: number | undefined
  let syncFailures = 0
  const seenUploadDone = new Set<string>()

  function scheduleSync(delay: number) {
    if (syncTimer !== undefined) window.clearTimeout(syncTimer)
    syncTimer = window.setTimeout(() => {
      syncTimer = undefined
      if (document.visibilityState === 'visible') silentRefresh()
      else scheduleSync(SYNC_MS)
    }, delay)
  }

  function silentRefresh() {
    if (!store.path || getAnyDialogOpen()) {
      scheduleSync(SYNC_MS)
      return
    }
    void store.refresh({ silent: true }).then(() => {
      if (store.syncError) {
        const i = Math.min(syncFailures, SYNC_BACKOFF.length - 1)
        syncFailures++
        scheduleSync(SYNC_BACKOFF[i])
      } else {
        syncFailures = 0
        scheduleSync(SYNC_MS)
      }
    })
  }

  function retrySync() {
    syncFailures = 0
    silentRefresh()
  }

  function scheduleUploadRefresh() {
    if (uploadSyncTimer !== undefined) return
    uploadSyncTimer = window.setTimeout(() => {
      uploadSyncTimer = undefined
      silentRefresh()
    }, 300)
  }

  watch(
    () => up.tasks,
    (tasks) => {
      let hit = false
      for (const t of tasks) {
        if (t.status === 'done' && t.dir === store.path && !seenUploadDone.has(t.id)) {
          seenUploadDone.add(t.id)
          hit = true
        }
      }
      if (hit) scheduleUploadRefresh()
    },
  )

  function onVisibilityChange() {
    if (document.visibilityState !== 'visible') return
    // 后台期间排着的定时器直接作废,回前台立刻刷一次。
    if (syncTimer !== undefined) {
      window.clearTimeout(syncTimer)
      syncTimer = undefined
    }
    silentRefresh()
  }

  /** 挂载即起轮询;卸载时清干净定时器与监听(由调用方在同一批钩子里组合其它初始化)。 */
  function startSync() {
    scheduleSync(SYNC_MS)
    document.addEventListener('visibilitychange', onVisibilityChange)
  }
  function stopSync() {
    if (syncTimer !== undefined) window.clearTimeout(syncTimer)
    if (uploadSyncTimer !== undefined) window.clearTimeout(uploadSyncTimer)
    document.removeEventListener('visibilitychange', onVisibilityChange)
  }
  onMounted(startSync)
  onBeforeUnmount(stopSync)

  return { retrySync, scheduleUploadRefresh }
}
