// 文件浏览页的「移入保险箱」:行菜单触发,未解锁先弹密码框,解锁后导入。
// 大目录导入走后台任务(vaultImportAsync + startImportPoll),进度在保险箱页显示。
import { ref } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import { useVaultStore } from '@/stores/vault'
import { toast } from '@/stores/toast'
import { vaultImport, vaultImportAsync } from '@/api/modules/vault'

export function useBrowseVaultImport(deps: {
  store: ReturnType<typeof useBrowseStore>
  vaultStore: ReturnType<typeof useVaultStore>
  toast: typeof toast
}) {
  const vaultImportOpen = ref(false)
  const vaultImportPw = ref('')
  const vaultImportBusy = ref(false)
  const vaultImportList = ref<string[]>([])

  async function startVaultImport(vpaths: string[]) {
    if (vpaths.length === 0) return
    vaultImportList.value = vpaths
    await deps.vaultStore.refreshStatus()
    if (!deps.vaultStore.exists) {
      deps.toast('还没有创建保险箱,请先到「保险箱」页创建', 'err')
      return
    }
    if (deps.vaultStore.unlocked) {
      await doVaultImport()
      return
    }
    vaultImportPw.value = ''
    vaultImportOpen.value = true
  }

  async function doVaultImport() {
    vaultImportBusy.value = true
    try {
      if (!deps.vaultStore.unlocked) await deps.vaultStore.unlock(vaultImportPw.value)
      // 大目录导入改为后台任务:立即返回 taskId,进度在保险箱页底部进度条显示,
      // 不再卡住浏览页;页面切到保险箱即可看到实时进度。
      let count = 0
      let errors: string[] = []
      const r = await vaultImportAsync(deps.vaultStore.vt, vaultImportList.value, '')
      if (r.async && r.taskId) {
        const t = await deps.vaultStore.startImportPoll(r.taskId, `移入保险箱(${vaultImportList.value.length} 项)`)
        count = t?.items?.length ?? r.count
        errors = t?.errors ?? []
      } else {
        const res = await vaultImport(deps.vaultStore.vt, vaultImportList.value, '')
        count = res.count
        errors = res.errors
      }
      if (errors.length) deps.toast(errors[0], 'err')
      else deps.toast(`已移入保险箱:${count} 项`, 'ok')
      vaultImportOpen.value = false
      vaultImportPw.value = ''
      deps.store.clearSelection()
      await deps.store.refresh()
    } catch (e) {
      deps.toast(e instanceof Error ? e.message : '移入保险箱失败', 'err')
    } finally {
      vaultImportBusy.value = false
    }
  }

  return { vaultImportOpen, vaultImportPw, vaultImportBusy, vaultImportList, startVaultImport, doVaultImport }
}
