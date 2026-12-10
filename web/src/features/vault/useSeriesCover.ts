// 保险箱系列的封面管理:「从保险箱里选 / 从电脑选 / 从系列里挑一张图」三条来源,
// 封面弹窗浏览(目录导航)、外链封面输入、设封面与恢复自动封面。
// 系列数据(vaultSeries* API)与替换函数由调用方注入;缩略图列表用 coverCandidates 一次拉好。
import { ref } from 'vue'
import type { ComputedRef } from 'vue'
import { vaultLs, vaultUpload } from '@/api/modules/vault'
import { vaultSeriesSetCover } from '@/api/modules/vault'
import { vaultThumbUrl } from '@/api/modules/vault'
import { toast } from '@/stores/toast'
import { coverCandidates, pickerRows, seriesAbsPath, isCoverMedia } from '@/lib/vaultSeriesPick'
import type { VaultEntry, VaultSeriesItem } from '@/api/modules/vault'

export function useSeriesCover(deps: {
  vault: { vt: string | null }
  currentSeriesFor: (id: string) => VaultSeriesItem | undefined
  /** 用服务端返回的系列替换列表里的同 id 项(没有就插到最前面)。 */
  replaceSeries: (next: VaultSeriesItem) => void
  /** 扁平清单(封面候选按路径查表)。 */
  knownByPath: ComputedRef<Map<string, string>>
  /** 目录浏览后刷新当前目录列表。 */
  load: () => void | Promise<void>
  /** 扁平清单是否已加载(电脑上传封面后决定要不要刷新)。 */
  flatLoaded: () => boolean
  /** 扁平清单刷新(电脑上传封面后保险箱条目变了)。 */
  loadFlat: () => void | Promise<void>
  /** 当前浏览目录(封面弹窗切「保险箱里选」时从它开始)。 */
  path: { value: string }
  scope: { value: string }
}) {
  const coverSource = ref<'series' | 'vault'>('series')
  const coverBrowseDir = ref('')
  const coverBrowseRows = ref<VaultEntry[]>([])
  const coverBrowseLoading = ref(false)
  const coverPickOpen = ref(false)
  const coverPickLoading = ref(false)
  const coverPickList = ref<{ path: string; thumb: string }[]>([])
  const coverPickMark = ref('')
  const coverUrl = ref('')
  const coverFileInput = ref<HTMLInputElement | null>(null)

  function errText(e: unknown, fallback: string): string {
    return e instanceof Error ? e.message : fallback
  }
  /** 用服务端返回的系列替换列表里的同 id 项(封面更新后显示跟上)。 */
  function replaceSeries(next: VaultSeriesItem): void {
    deps.replaceSeries(next)
  }

  /** 封面弹窗切到「保险箱里选」时,从当前目录开始浏览。 */
  async function openCoverFromVault() {
    coverSource.value = 'vault'
    coverBrowseDir.value = deps.path.value
    await loadCoverBrowse()
  }

  function coverBrowseEnter(name: string) {
    coverBrowseDir.value = coverBrowseDir.value ? `${coverBrowseDir.value}/${name}` : name
    void loadCoverBrowse()
  }

  function coverBrowseUp() {
    const i = coverBrowseDir.value.lastIndexOf('/')
    coverBrowseDir.value = i < 0 ? '' : coverBrowseDir.value.slice(0, i)
    void loadCoverBrowse()
  }

  /** 从保险箱里选到的图片:直接作为该系列的封面。 */
  async function pickVaultCover(p: string) {
    const it = deps.currentSeriesFor(coverPickMark.value)
    if (!it || !deps.vault.vt) return
    try {
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, `@${seriesAbsPath(p)}`, '')
      replaceSeries(next)
      coverPickOpen.value = false
      toast('封面已更新', 'ok')
    } catch (e) {
      toast(errText(e, '设置封面失败'), 'err')
    }
  }

  /** 从电脑选图片:上传进保险箱(当前目录)后再设为封面。 */
  async function onCoverFileChosen(ev: Event) {
    const input = ev.target as HTMLInputElement
    const file = input.files?.[0]
    input.value = ''
    const it = deps.currentSeriesFor(coverPickMark.value)
    if (!file || !it || !deps.vault.vt) return
    if (!/^image\//i.test(file.type)) {
      toast('请选择图片文件', 'err')
      return
    }
    try {
      // 从电脑选的封面写进服务端的封面专用文件夹,不混进保险箱里当前浏览的目录。
      const up = await vaultUpload(deps.vault.vt, '', file.name, file, undefined, 'cover')
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, `@${seriesAbsPath(up.path)}`, '')
      replaceSeries(next)
      coverPickOpen.value = false
      if (deps.path.value && deps.scope.value === 'dir') void deps.load()
      if (deps.flatLoaded()) void deps.loadFlat()
    } catch (err) {
      toast(errText(err, '上传失败'), 'err')
    }
  }

  async function loadCoverBrowse() {
    if (!deps.vault.vt) return
    coverBrowseLoading.value = true
    try {
      const list = await vaultLs(deps.vault.vt, coverBrowseDir.value)
      coverBrowseRows.value = pickerRows(list, isCoverMedia)
    } catch {
      coverBrowseRows.value = []
    } finally {
      coverBrowseLoading.value = false
    }
  }

  /** 从系列里选封面:选中即关弹窗。 */
  async function pickSeriesCover(c: { path: string }) {
    const it = deps.currentSeriesFor(coverPickMark.value)
    if (!it || !deps.vault.vt) return
    try {
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, `@${seriesAbsPath(c.path)}`, '')
      replaceSeries(next)
      coverPickOpen.value = false
      toast('封面已更新', 'ok')
    } catch (e) {
      toast(errText(e, '设置封面失败'), 'err')
    }
  }

  /** 用输入框里的外链做封面。 */
  async function applyCoverUrl() {
    const it = deps.currentSeriesFor(coverPickMark.value)
    const url = coverUrl.value.trim()
    if (!it || !deps.vault.vt || !/^https?:\/\//i.test(url)) return
    try {
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, url, '')
      replaceSeries(next)
      coverUrl.value = ''
      toast('封面已更新', 'ok')
    } catch (e) {
      toast(errText(e, '设置封面失败'), 'err')
    }
  }

  /** 打开「从系列里挑一张图」:一次性把候选条目的缩略图列表拉出来。 */
  async function openCoverPick(it: VaultSeriesItem) {
    coverSource.value = 'series'
    coverPickMark.value = it.id
    coverPickList.value = []
    coverPickOpen.value = true
    const known = deps.knownByPath.value
    const cands = coverCandidates(it.paths, known, 60)
    coverPickLoading.value = true
    try {
      coverPickList.value = cands.map((c) => ({ path: c.path, thumb: vaultThumbUrl(deps.vault.vt ?? '', c.path) }))
    } finally {
      coverPickLoading.value = false
    }
  }

  /** 设封面:cover 传 "@/保险箱路径" 或 http(s);color 为调色板名。 */
  async function setSeriesCover(it: VaultSeriesItem, cover: string, color: string) {
    if (!deps.vault.vt) return
    try {
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, cover, color)
      replaceSeries(next)
      coverPickOpen.value = false
      toast('封面已更新', 'ok')
    } catch (e) {
      toast(errText(e, '设置封面失败'), 'err')
    }
  }

  /** 恢复自动封面(清掉自定义封面)。 */
  async function resetSeriesCover(it: VaultSeriesItem) {
    if (!deps.vault.vt) return
    try {
      const next = await vaultSeriesSetCover(deps.vault.vt, it.id, '', '')
      replaceSeries(next)
      toast('已恢复自动封面', 'ok')
    } catch (e) {
      toast(errText(e, '设置封面失败'), 'err')
    }
  }

  return {
    coverSource, coverBrowseDir, coverBrowseRows, coverBrowseLoading,
    coverPickOpen, coverPickLoading, coverPickList, coverPickMark, coverUrl, coverFileInput,
    openCoverFromVault, coverBrowseEnter, coverBrowseUp, pickVaultCover, onCoverFileChosen, setSeriesCover,
    loadCoverBrowse, pickSeriesCover, applyCoverUrl, openCoverPick, resetSeriesCover,
  }
}
