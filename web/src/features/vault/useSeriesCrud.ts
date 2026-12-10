// 保险箱「我的系列」的创建 / 加入 / 重命名弹窗:打开三种模式(建/加/改名)与提交。
// 弹窗 refs 与系列列表由调用方持有;提交成功后「加入」模式直接进系列浏览。
import { toast } from '@/stores/toast'
import { vaultSeriesAdd, vaultSeriesCreate, vaultSeriesRename } from '@/api/modules/vault'
import type { VaultEntry, VaultSeriesItem } from '@/api/modules/vault'

export function useSeriesCrud(deps: {
  vault: { vt: string | null }
  series: { value: VaultSeriesItem[] }
  seriesOpen: { value: boolean }
  seriesMode: { value: 'create' | 'add' | 'rename' }
  seriesName: { value: string }
  seriesEditId: { value: string }
  seriesTarget: { value: VaultEntry | VaultEntry[] | null }
  seriesBusy: { value: boolean }
  /** 系列里记录的路径:文件夹带结尾 /,表示「展开其中的文件」;文件就是它自己。 */
  seriesRecordPath: (e: VaultEntry) => string
  /** 用服务端返回的系列替换列表里的同 id 项(没有就插到最前面)。 */
  replaceSeries: (next: VaultSeriesItem) => void
  /** 打开某个系列(「加入」模式提交后直接进入)。 */
  openSeries: (id: string) => void
}) {
  /** 名称规则与服务端一致:非空、不超长(40 字)、同账号内不重名(改自己可排除)。 */
  function seriesNameOk(name: string, excludeId = ''): boolean {
    const n = name.trim()
    if (!n || Array.from(n).length > 40) return false
    return !deps.series.value.some((it) => it.id !== excludeId && it.name === n)
  }

  function openCreateSeries() {
    deps.seriesMode.value = 'create'
    deps.seriesTarget.value = null
    deps.seriesEditId.value = ''
    deps.seriesName.value = ''
    deps.seriesOpen.value = true
  }

  function openAddSeries(e: VaultEntry | VaultEntry[]) {
    deps.seriesMode.value = 'add'
    deps.seriesTarget.value = e
    deps.seriesEditId.value = ''
    deps.seriesName.value = ''
    deps.seriesOpen.value = true
  }

  function openRenameSeries(it: VaultSeriesItem) {
    deps.seriesMode.value = 'rename'
    deps.seriesTarget.value = null
    deps.seriesEditId.value = it.id
    deps.seriesName.value = it.name
    deps.seriesOpen.value = true
  }

  async function submitSeries() {
    if (!deps.vault.vt) return
    const name = deps.seriesName.value.trim()
    const exclude = deps.seriesMode.value === 'rename' ? deps.seriesEditId.value : ''
    if (!seriesNameOk(name, exclude)) {
      toast('系列名不能为空、超长或与其它系列重名', 'err')
      return
    }
    deps.seriesBusy.value = true
    try {
      if (deps.seriesMode.value === 'rename') {
        const next = await vaultSeriesRename(deps.vault.vt, deps.seriesEditId.value, name)
        deps.replaceSeries(next)
        deps.seriesOpen.value = false
        toast(`已重命名为「${name}」`, 'ok')
        return
      }
      let created = await vaultSeriesCreate(deps.vault.vt, name)
      const target = deps.seriesTarget.value
      const targets = Array.isArray(target) ? target : target ? [target] : []
      if (deps.seriesMode.value === 'add' && targets.length) {
        created = await vaultSeriesAdd(deps.vault.vt, created.id, targets.map(deps.seriesRecordPath))
      }
      deps.replaceSeries(created)
      deps.seriesOpen.value = false
      if (deps.seriesMode.value === 'add' && targets.length) {
        toast(`已创建系列「${name}」并加入 ${targets.length} 项`, 'ok')
        await deps.openSeries(created.id)
      } else {
        toast(`已创建系列「${name}」`, 'ok')
      }
    } catch (e) {
      toast(e instanceof Error ? e.message : '操作失败', 'err')
    } finally {
      deps.seriesBusy.value = false
    }
  }

  return { seriesNameOk, openCreateSeries, openAddSeries, openRenameSeries, submitSeries }
}
