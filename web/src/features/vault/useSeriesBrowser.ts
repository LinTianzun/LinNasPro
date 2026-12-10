// 保险箱「加到系列」的文件浏览器:从保险箱根目录起浏览、勾选条目,
// 提交时把勾选路径(目录带结尾 /)加进当前系列。
// 目录浏览与勾选状态全在本组合式;提交由 seriesId 提供(打开弹窗时设置)。
import { ref } from 'vue'
import { vaultLs } from '@/api/modules/vault'
import { vaultSeriesAdd } from '@/api/modules/vault'
import { toast } from '@/stores/toast'
import { pickerRows } from '@/lib/vaultSeriesPick'
import type { VaultEntry, VaultSeriesItem } from '@/api/modules/vault'

export function useSeriesBrowser(deps: {
  vault: { vt: string | null }
  /** 当前要加入的系列 id(打开「加到系列」弹窗时设置)。 */
  seriesId: { value: string }
  /** 用服务端返回的系列替换列表里的同 id 项(加入成功后刷新显示)。 */
  replaceSeries: (next: VaultSeriesItem) => void
  errText: (e: unknown, fallback: string) => string
}) {
  const addBrowseOpen = ref(false)
  const addBrowseDir = ref('')
  const addBrowseRows = ref<VaultEntry[]>([])
  const addBrowseLoading = ref(false)
  const addBrowsePicked = ref<Set<string>>(new Set())

  /** 打开「加到系列」的文件浏览器(从保险箱根目录开始)。 */
  function openSeriesBrowser() {
    addBrowseDir.value = ''
    addBrowsePicked.value = new Set()
    addBrowseOpen.value = true
    void loadAddBrowse()
  }

  async function loadAddBrowse() {
    if (!deps.vault.vt) return
    addBrowseLoading.value = true
    try {
      const list = await vaultLs(deps.vault.vt, addBrowseDir.value)
      addBrowseRows.value = pickerRows(list)
    } catch (err) {
      addBrowseRows.value = []
      toast(deps.errText(err, '读取失败'), 'err')
    } finally {
      addBrowseLoading.value = false
    }
  }

  function addBrowseEnter(name: string) {
    addBrowseDir.value = addBrowseDir.value ? `${addBrowseDir.value}/${name}` : name
    void loadAddBrowse()
  }

  function addBrowseUp() {
    const i = addBrowseDir.value.lastIndexOf('/')
    addBrowseDir.value = i < 0 ? '' : addBrowseDir.value.slice(0, i)
    void loadAddBrowse()
  }

  /** 勾选:目录按「目录/」记,文件按完整路径记。 */
  function addBrowseToggle(e: VaultEntry) {
    const key = e.isDir ? `${addBrowseDir.value ? addBrowseDir.value + '/' : ''}${e.name}/` : `${addBrowseDir.value ? addBrowseDir.value + '/' : ''}${e.name}`
    const next = new Set(addBrowsePicked.value)
    if (next.has(key)) next.delete(key)
    else next.add(key)
    addBrowsePicked.value = next
  }

  function addBrowseKey(e: VaultEntry): string {
    return addBrowseDir.value ? `${addBrowseDir.value}/${e.name}${e.isDir ? '/' : ''}` : `${e.name}${e.isDir ? '/' : ''}`
  }

  /** 把勾选的条目加进当前系列(目录带结尾 /,系列里自动展开)。 */
  async function submitAddBrowse() {
    const id = deps.seriesId.value
    if (!deps.vault.vt || !id || !addBrowsePicked.value.size) return
    const paths = [...addBrowsePicked.value]
    try {
      const next = await vaultSeriesAdd(deps.vault.vt, id, paths)
      deps.replaceSeries(next)
      addBrowseOpen.value = false
      toast(`已加入 ${paths.length} 项`, 'ok')
    } catch (err) {
      toast(deps.errText(err, '加入失败'), 'err')
    }
  }

  return {
    addBrowseOpen, addBrowseDir, addBrowseRows, addBrowseLoading, addBrowsePicked,
    openSeriesBrowser, loadAddBrowse, addBrowseEnter, addBrowseUp, addBrowseToggle, addBrowseKey, submitAddBrowse,
  }
}
