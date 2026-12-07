<script setup lang="ts">
// 隐私保险箱:未初始化 → 设置密码;已锁 → 解锁;已解锁 → 浏览 / 上传 / 新建 / 预览 / 移动 / 复制 / 重命名 / 删除 / 导入导出 / 改密 / 上锁。
// 媒体预览复用站内播放器与看图组件(不再新开标签页)。
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import Breadcrumb from '@/features/browse/Breadcrumb.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import VaultDetail from './VaultDetail.vue'
// 系列的权威数据在服务端;这里只保留「旧版本地数据迁移」用到的解析函数
import { parseSeries, planSeriesMigration, SERIES_KEY } from '@/lib/vaultSeries'
import { useVaultStore } from '@/stores/vault'
import { useAuthStore } from '@/stores/auth'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import {
  vaultLs,
  vaultSetup,
  vaultMkdir,
  vaultDelete,
  vaultUpload,
  vaultExport,
  vaultMigrate,
  vaultRawUrl,
  vaultThumbUrl,
  vaultChangePassword,
  vaultRename,
  vaultMove,
  vaultCopy,
  vaultInfo,
  vaultZipUrl,
  vaultSeriesList,
  vaultSeriesCreate,
  vaultSeriesRename,
  vaultSeriesDelete,
  vaultSeriesAdd,
  vaultSeriesRemove,
  type VaultEntry,
  type VaultInfo,
  type VaultMigratePlan,
  type VaultSeriesItem,
} from '@/api/modules/vault'
import { vaultImportAsync } from '@/api/modules/vault'
import * as filesApi from '@/api/modules/files'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import { useHotkeys } from '@/lib/hotkeys'
import { vaultCrumbPath, vaultRelFromCrumb } from '@/lib/vaultPath'

const vault = useVaultStore()
const auth = useAuthStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()

type ViewMode = 'list' | 'grid'
const LS_VIEW = 'linnas_vault_view'
function loadView(): ViewMode {
  try {
    return localStorage.getItem(LS_VIEW) === 'grid' ? 'grid' : 'list'
  } catch {
    return 'list'
  }
}

const path = ref('') // 相对保险箱根(""=根)
const entries = ref<VaultEntry[]>([])
const loading = ref(false)
const error = ref('')
const view = ref<ViewMode>(loadView())
const thumbFailed = ref(new Set<string>())

function setView(v: ViewMode) {
  view.value = v
  try {
    localStorage.setItem(LS_VIEW, v)
  } catch {
    /* 忽略存储失败 */
  }
}

const entriesSizeText = computed(() => fmtSize(entries.value.reduce((sum, e) => sum + (e.size || 0), 0)))

// ---------------- 系列视图（范围 / 按类型） ----------------
type VScope = 'dir' | 'all' | 'series' | `s:${string}` | `k:${string}`
const scope = ref<VScope>('dir') // 默认目录浏览:进来就是当前目录,与「我的文件」一致
const flat = ref<VaultEntry[]>([])
const flatLoading = ref(false)
const sel = ref('')

const KIND_TABS: { k: string; label: string; icon: string }[] = [
  { k: 'video', label: '视频', icon: 'video' },
  { k: 'image', label: '图片', icon: 'image' },
  { k: 'doc', label: '文档', icon: 'file' },
  { k: 'archive', label: '压缩包', icon: 'archive' },
  { k: 'other', label: '其他', icon: 'file' },
]

/** 深度 ≤5、最多 2000 项;每批并发 4 个目录,避免逐个 await 把解锁后的统计拖成十几秒。 */
async function walkVault(from = ''): Promise<VaultEntry[]> {
  const out: VaultEntry[] = []
  const queue: { path: string; depth: number }[] = [{ path: from, depth: 0 }]
  while (queue.length && out.length < 2000) {
    const batch = queue.splice(0, 4)
    const got = await Promise.all(
      batch.map(async (job) => {
        try {
          return { job, list: await vaultLs(vault.vt, job.path) }
        } catch {
          return { job, list: [] as VaultEntry[] }
        }
      }),
    )
    for (const { job, list } of got) {
      for (const e of list) {
        out.push(e)
        if (e.isDir && job.depth + 1 <= 5) queue.push({ path: e.path, depth: job.depth + 1 })
        if (out.length >= 2000) break
      }
    }
  }
  return out
}

async function loadFlat() {
  if (!vault.unlocked || flatLoading.value) return
  flatLoading.value = true
  try {
    flat.value = await walkVault('')
  } finally {
    flatLoading.value = false
  }
}

const kindCounts = computed<Record<string, number>>(() => {
  const m: Record<string, number> = {}
  for (const e of flat.value) {
    if (e.isDir) continue
    const k = fileKind(e.name)
    const key = ['video', 'image', 'doc', 'archive'].includes(k) ? k : 'other'
    m[key] = (m[key] || 0) + 1
  }
  return m
})

const dirCount = computed(() => flat.value.filter((e) => e.isDir).length)

function relDir(pth: string): string {
  const i = pth.lastIndexOf('/')
  return i <= 0 ? '根目录' : pth.slice(0, i)
}

const displayEntries = computed<VaultEntry[]>(() => {
  if (scope.value === 'dir') return entries.value
  const list = flat.value
  let out: VaultEntry[]
  if (scope.value === 'all') out = list.slice()
  else if (scope.value === 'series') out = []
  else if (String(scope.value).startsWith('s:')) {
    const cur = series.value.find((it) => it.id === String(scope.value).slice(2))
    if (!cur) return []
    const map = new Map(list.map((e) => [e.path, e]))
    // 保持加入顺序;已不存在的条目静默跳过
    return cur.paths.map((p) => map.get(p)).filter((e): e is VaultEntry => !!e)
  }
  else {
    const k = String(scope.value).slice(2)
    out = list.filter((e) => {
      if (e.isDir) return false
      const kk = fileKind(e.name)
      if (k === 'other') return !['video', 'image', 'doc', 'archive'].includes(kk)
      return kk === k
    })
  }
  return out.sort((a, b) => (a.isDir === b.isDir ? a.name.localeCompare(b.name) : a.isDir ? -1 : 1))
})


function setScope(v: VScope) {
  scope.value = v
  sel.value = ''
  if (v !== 'dir' && !flat.value.length) void loadFlat()
}

function pickRow(e: VaultEntry) {
  sel.value = e.path
}

/** 导入进度百分比:总量未知时走不确定量动画,完成后满格。 */
const importPct = computed(() => {
  const t = vault.importTask
  if (!t) return 0
  if (t.total > 0) return Math.min(100, Math.round((t.done / t.total) * 100))
  return t.state === 'done' ? 100 : 8
})

/** 详情面板当前条目:随范围/目录变化自动失效为 null */
const selEntry = computed(() => displayEntries.value.find((e) => e.path === sel.value) ?? null)
const selThumb = computed(() => {
  const e = selEntry.value
  return e && thumbable(e) ? vaultThumbUrl(vault.vt, e.path) : ''
})

/** 常驻面板:未选中时展示当前范围的摘要 */
const detailSummary = computed(() => {
  const rows = displayEntries.value
  const dirs = rows.filter((e) => e.isDir).length
  const files = rows.length - dirs
  const bytes = rows.reduce((a, e) => a + (e.isDir ? 0 : e.size), 0)
  const where =
    scope.value === 'dir'
      ? path.value
        ? `/${path.value}`
        : '/'
      : scope.value === 'all'
        ? '全部文件'
        : scope.value === 'series'
          ? '我的系列'
          : String(scope.value).startsWith('s:')
            ? series.value.find((it) => it.id === String(scope.value).slice(2))?.name ?? '系列'
            : `${KIND_TABS.find((t) => t.k === String(scope.value).slice(2))?.label ?? '按类型'}`
  return { label: where, where, dirs, files, bytes }
})

/** 面板额外动作:普通视图「加入系列」,系列视图「从系列移除」 */
const detailExtra = computed(() => {
  if (String(scope.value).startsWith('s:')) return [{ key: 'unseries', label: '从系列移除', icon: 'x' }]
  return [{ key: 'series', label: '加入系列', icon: 'film' }]
})

// ---------------- 我的系列(服务端保存,按账号同步;旧的本地数据自动迁移一次) ----------------
const series = ref<VaultSeriesItem[]>([])
const seriesOpen = ref(false)
const seriesMode = ref<'create' | 'add' | 'rename'>('create')
const seriesName = ref('')
const seriesEditId = ref('')
const seriesTarget = ref<VaultEntry | null>(null)
const seriesId = ref('')
const seriesBusy = ref(false)
const currentSeries = computed(() => series.value.find((s) => s.id === seriesId.value))
const seriesTitle = computed(() =>
  seriesMode.value === 'rename' ? '重命名系列' : seriesMode.value === 'add' ? '加入系列' : '新建系列',
)

/** 名称规则与服务端一致:非空、不超长(40 字)、同账号内不重名(改自己可排除)。 */
function seriesNameOk(name: string, excludeId = ''): boolean {
  const n = name.trim()
  if (!n || Array.from(n).length > 40) return false
  return !series.value.some((it) => it.id !== excludeId && it.name === n)
}

async function loadSeries() {
  if (!vault.vt) {
    series.value = []
    return
  }
  try {
    const r = await vaultSeriesList(vault.vt)
    series.value = r.items ?? []
    await migrateLocalSeries()
  } catch {
    series.value = []
  }
}

/**
 * 老版本把系列存在 localStorage。这里做一次性迁移:
 * 按名称与服务端已有系列合并(同名只补缺失路径),全部步骤成功后才清本地副本。
 * 任何一步失败都保留 localStorage,下次解锁再重试 —— 避免旧数据静默丢失。
 */
async function migrateLocalSeries() {
  if (!vault.vt) return
  let local: ReturnType<typeof parseSeries> = []
  try {
    local = parseSeries(localStorage.getItem(SERIES_KEY))
  } catch {
    return
  }
  if (!local.length) return

  let remote: VaultSeriesItem[] = []
  try {
    remote = (await vaultSeriesList(vault.vt)).items ?? []
  } catch {
    return // 拉取失败时也不动本地数据
  }

  const steps = planSeriesMigration(local, remote)
  let failed = 0
  for (const step of steps) {
    if (step.kind === 'skip') continue
    try {
      if (step.kind === 'create') {
        const created = await vaultSeriesCreate(vault.vt, step.name)
        if (step.paths.length) await vaultSeriesAdd(vault.vt, created.id, step.paths)
      } else if (step.id) {
        await vaultSeriesAdd(vault.vt, step.id, step.paths)
      }
    } catch {
      failed++
    }
  }

  // 只有全部迁移成功才刷新列表并清本地副本。
  if (failed) return
  try {
    series.value = ((await vaultSeriesList(vault.vt)).items) ?? []
  } catch {
    return
  }
  try {
    localStorage.removeItem(SERIES_KEY)
  } catch {
    /* 忽略存储失败 */
  }
}

function openCreateSeries() {
  seriesMode.value = 'create'
  seriesTarget.value = null
  seriesEditId.value = ''
  seriesName.value = ''
  seriesOpen.value = true
}

function openAddSeries(e: VaultEntry) {
  seriesMode.value = 'add'
  seriesTarget.value = e
  seriesEditId.value = ''
  seriesName.value = ''
  seriesOpen.value = true
}

function openRenameSeries(it: VaultSeriesItem) {
  seriesMode.value = 'rename'
  seriesTarget.value = null
  seriesEditId.value = it.id
  seriesName.value = it.name
  seriesOpen.value = true
}

/** 用一个服务端返回的系列替换列表里的同 id 项(没有就插入到最前面)。 */
function replaceSeries(next: VaultSeriesItem) {
  const idx = series.value.findIndex((it) => it.id === next.id)
  if (idx >= 0) series.value.splice(idx, 1, next)
  else series.value.unshift(next)
}

async function submitSeries() {
  if (!vault.vt) return
  const name = seriesName.value.trim()
  const exclude = seriesMode.value === 'rename' ? seriesEditId.value : ''
  if (!seriesNameOk(name, exclude)) {
    toast('系列名不能为空、超长或与其它系列重名', 'err')
    return
  }
  seriesBusy.value = true
  try {
    if (seriesMode.value === 'rename') {
      const next = await vaultSeriesRename(vault.vt, seriesEditId.value, name)
      replaceSeries(next)
      seriesOpen.value = false
      toast(`已重命名为「${name}」`, 'ok')
      return
    }
    let created = await vaultSeriesCreate(vault.vt, name)
    const target = seriesTarget.value
    if (seriesMode.value === 'add' && target) {
      created = await vaultSeriesAdd(vault.vt, created.id, [target.path])
    }
    replaceSeries(created)
    seriesOpen.value = false
    if (seriesMode.value === 'add' && target) {
      toast(`已创建系列「${name}」并加入 1 项`, 'ok')
      await openSeries(created.id)
    } else {
      toast(`已创建系列「${name}」`, 'ok')
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  } finally {
    seriesBusy.value = false
  }
}

async function addToSeries(id: string) {
  const e = seriesTarget.value
  if (!e || !vault.vt) return
  try {
    const next = await vaultSeriesAdd(vault.vt, id, [e.path])
    replaceSeries(next)
    seriesOpen.value = false
    toast(`已加入「${next.name}」`, 'ok')
  } catch (err) {
    toast(err instanceof Error ? err.message : '加入失败', 'err')
  }
}

async function removeFromSeries(e: VaultEntry) {
  if (!seriesId.value || !vault.vt) return
  try {
    const next = await vaultSeriesRemove(vault.vt, seriesId.value, [e.path])
    replaceSeries(next)
    sel.value = ''
    toast('已从系列移除', 'ok')
  } catch (err) {
    toast(err instanceof Error ? err.message : '移除失败', 'err')
  }
}

function openSeries(id: string) {
  seriesId.value = id
  scope.value = `s:${id}`
  sel.value = ''
  cursor.value = -1
  if (!flat.value.length) void loadFlat()
}

function backToSeries() {
  scope.value = 'series'
  seriesId.value = ''
  sel.value = ''
  cursor.value = -1
}

async function removeSeries(it: VaultSeriesItem) {
  if (!vault.vt) return
  const ok = await askConfirm({
    title: `删除系列「${it.name}」?`,
    text: '只删除这个系列,保险箱里的文件不会受影响。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    await vaultSeriesDelete(vault.vt, it.id)
    series.value = series.value.filter((x) => x.id !== it.id)
    if (seriesId.value === it.id) backToSeries()
    toast('已删除系列', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

/** 面板动作直接复用行菜单:设好 menuFor 再走一次 menuSelect。 */
function onDetailAction(key: string) {
  const e = selEntry.value
  if (!e) return
  if (key === 'series') {
    openAddSeries(e)
    return
  }
  if (key === 'unseries') {
    removeFromSeries(e)
    return
  }
  menuFor.value = e
  menuSelect(key)
}

// 解锁状态只在这里响应一次:解锁后同时载入目录与扁平清单,锁定/失效时清空全部状态。
watch(
  () => vault.unlocked,
  (on) => {
    if (on) {
      void load()
      // 全量清单后台扫(不阻塞解锁),侧边「按类型」数字统计解锁后即可见;
      // 切到「全部文件 / 系列 / 按类型」时若还没扫完会直接 await 同一份结果。
      void loadFlat()
    } else {
      entries.value = []
      flat.value = []
      sel.value = ''
      path.value = ''
      seriesId.value = ''
      if (String(scope.value).startsWith('s:')) scope.value = 'series'
    }
  },
  { immediate: true },
)

const thumbable = (e: VaultEntry) => !e.isDir && ['video', 'image'].includes(fileKind(e.name)) && !thumbFailed.value.has(e.path)

// 初始化 / 解锁 / 改密表单
const pw = ref('')
const pw2 = ref('')
const busy = ref(false)
const pwErr = ref('')
const showPw = ref(false)
const chpwOpen = ref(false)
const oldPw = ref('')
const newPw = ref('')

// 操作
const mkdirOpen = ref(false)
const mkdirName = ref('')
const delConfirm = ref<VaultEntry | null>(null)
const pickOpen = ref(false)
const exportItem = ref<VaultEntry | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const migrateOpen = ref(false)
const migratePlan = ref<VaultMigratePlan | null>(null)
const migrating = ref(false)

onMounted(async () => {
  loadSeries()
  await vault.refreshStatus()
  if (vault.unlocked) {
    await load()
    vault.attachImportTask()
  }
})

// 注意:一级文件夹的相对路径是 "a"(无前导斜杠),必须拼成 /v/a;
// 之前写成 `/v${path}`,会得到 /va,面包屑因此识别不到保险箱里的文件夹。
const crumbPath = computed(() => vaultCrumbPath(path.value))

async function load() {
  loading.value = true
  error.value = ''
  try {
    entries.value = await vaultLs(vault.vt, path.value)
  } catch (e) {
    const msg = e instanceof Error ? e.message : '读取失败'
    if ((e as { status?: number }).status === 401) {
      vault.invalidate()
      toast('保险箱会话已过期,请重新解锁', 'err')
    } else {
      error.value = msg
    }
    entries.value = []
  } finally {
    loading.value = false
  }
}

function joinRel(name: string): string {
  return path.value ? `${path.value.replace(/\/$/, '')}/${name}` : name
}

/** 拖拽移动:拖动中的条目路径 + 当前悬停的目标文件夹 */
const dragPath = ref('')
const dropTarget = ref('')

function vItem(e: VaultEntry) {
  return {
    path: e.path,
    name: e.name,
    src: vaultRawUrl(vault.vt, e.path),
    download: vaultRawUrl(vault.vt, e.path, true),
    thumb: vaultThumbUrl(vault.vt, e.path, 160),
  }
}

function enter(e: VaultEntry) {
  if (e.isDir) {
    scope.value = 'dir'
    path.value = e.path
    sel.value = ''
    void load()
    return
  }
  const kind = fileKind(e.name)
  if (kind === 'video') {
    const list = entries.value.filter((x) => !x.isDir && fileKind(x.name) === 'video').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    player.play(list, Math.max(0, idx), 'video')
    return
  }
  if (kind === 'image') {
    const list = entries.value.filter((x) => !x.isDir && fileKind(x.name) === 'image').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    viewer.show(list, Math.max(0, idx))
    return
  }
  // 其他类型(含音频):直接下载
  location.href = vaultRawUrl(vault.vt, e.path, true)
}

function onDragStart(e: VaultEntry, ev: DragEvent) {
  dragPath.value = e.path
  ev.dataTransfer?.setData('text/plain', e.path)
  if (ev.dataTransfer) ev.dataTransfer.effectAllowed = 'move'
}

function onDragEnd() {
  dragPath.value = ''
  dropTarget.value = ''
}

async function onDropFolder(target: VaultEntry, ev: DragEvent) {
  ev.preventDefault()
  const src = dragPath.value || ev.dataTransfer?.getData('text/plain') || ''
  dropTarget.value = ''
  dragPath.value = ''
  if (!src || src === target.path) return
  if (src.startsWith(target.path + '/')) {
    toast('不能移动到自身内部', 'err')
    return
  }
  try {
    const r = await vaultMove(vault.vt, [src], target.path)
    if (r.errors.length) toast(r.errors[0], 'err')
    else toast('已移动', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '移动失败', 'err')
  }
}

function goSeg(seg: string) {
  // 面包屑给的是 /v/... 虚拟路径;保险箱接口要的是相对根路径。
  path.value = vaultRelFromCrumb(seg)
  void load()
}

// ---------- 初始化 / 解锁 ----------
async function doSetup() {
  if (pw.value.length < 4) {
    pwErr.value = '密码至少 4 位'
    return
  }
  if (pw.value !== pw2.value) {
    pwErr.value = '两次输入的密码不一致'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultSetup(pw.value)
    toast('保险箱已创建,请解锁', 'ok')
    pw.value = ''
    pw2.value = ''
    await vault.refreshStatus()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '创建失败'
  } finally {
    busy.value = false
  }
}

async function doUnlock() {
  busy.value = true
  pwErr.value = ''
  try {
    await vault.unlock(pw.value)
    pw.value = ''
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '解锁失败'
  } finally {
    busy.value = false
  }
}

async function doChpw() {
  if (newPw.value.length < 4) {
    pwErr.value = '新密码至少 4 位'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultChangePassword(oldPw.value, newPw.value)
    toast('密码已修改,请重新解锁', 'ok')
    chpwOpen.value = false
    oldPw.value = ''
    newPw.value = ''
    await vault.lock()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '修改失败'
  } finally {
    busy.value = false
  }
}

// ---------- 操作 ----------
async function startMigrate() {
  try {
    const r = (await vaultMigrate(vault.vt, false)) as VaultMigratePlan
    if (!r.files) {
      toast('没有需要加密的文件', 'ok')
      return
    }
    migratePlan.value = r
    migrateOpen.value = true
  } catch (e) {
    toast(e instanceof Error ? e.message : '扫描失败', 'err')
  }
}

async function doMigrate() {
  migrating.value = true
  try {
    const r = (await vaultMigrate(vault.vt, true)) as { migrated: number; failed: number; errors: string[] }
    if (r.failed) toast(`已加密 ${r.migrated} 个,失败 ${r.failed} 个:${r.errors[0] ?? ''}`, 'err')
    else toast(`已加密 ${r.migrated} 个文件`, 'ok')
    migrateOpen.value = false
    migratePlan.value = null
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加密失败', 'err')
  } finally {
    migrating.value = false
  }
}

async function doMkdir() {
  const name = mkdirName.value.trim()
  if (!name) return
  try {
    await vaultMkdir(vault.vt, joinRel(name))
    mkdirOpen.value = false
    mkdirName.value = ''
    toast('已创建文件夹', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  }
}

async function doDelete() {
  const e = delConfirm.value
  delConfirm.value = null
  if (!e) return
  try {
    await vaultDelete(vault.vt, e.path)
    toast('已删除', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '删除失败', 'err')
  }
}

// ---------- 从存储库导入加密 ----------
const importOpen = ref(false)
const importPickOpen = ref(false)
const importSrc = ref('')
const importDest = ref('')
const importEntries = ref<{ name: string; isDir: boolean; size: number }[]>([])
const importChosen = ref<string[]>([])
const importLoading = ref(false)
const importBusy = ref(false)
const importAll = computed(() => importEntries.value.length > 0 && importChosen.value.length === importEntries.value.length)

function openImportFromLib() {
  importSrc.value = ''
  importDest.value = ''
  importEntries.value = []
  importChosen.value = []
  importOpen.value = true
}

async function onImportSrcChosen(vpath: string) {
  importPickOpen.value = false
  importSrc.value = vpath
  importLoading.value = true
  try {
    const r = await filesApi.ls(vpath)
    importEntries.value = r.entries.map((e) => ({ name: e.name, isDir: e.isDir, size: e.size }))
    importChosen.value = importEntries.value.filter((e) => !e.isDir).map((e) => e.name)
  } catch {
    importEntries.value = []
    toast('目录读取失败', 'err')
  } finally {
    importLoading.value = false
  }
}

function toggleImportAll() {
  importChosen.value = importAll.value ? [] : importEntries.value.map((e) => e.name)
}

async function startImportFromLib() {
  if (!importChosen.value.length) return
  importBusy.value = true
  try {
    const chosen = importEntries.value.filter((e) => importChosen.value.includes(e.name))
    const vpaths = chosen.map((e) => `${importSrc.value}/${e.name}`)
    const r = await vaultImportAsync(vault.vt, vpaths, importDest.value.trim().replace(/^\/+/, ''))
    if (r.async && r.taskId) {
      importOpen.value = false
      await vault.startImportPoll(r.taskId, `导入加密(${vpaths.length} 项)`)
      toast(`已提交导入 ${vpaths.length} 项`, 'ok')
    } else {
      toast(`已导入 ${r.count} 项`, 'ok')
      importOpen.value = false
      await load()
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '导入失败', 'err')
  } finally {
    importBusy.value = false
  }
}

function pickFiles() {
  fileInput.value?.click()
}
async function onFilesChosen(ev: Event) {
  const input = ev.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (files.length === 0) return
  let ok = 0
  for (const f of files) {
    try {
      await vaultUpload(vault.vt, path.value, f.name, f)
      ok++
    } catch (e) {
      toast(`${f.name}:${e instanceof Error ? e.message : '上传失败'}`, 'err')
    }
  }
  if (ok > 0) toast(`已上传 ${ok} 个文件`, 'ok')
  await load()
}

async function exportEntry(e: VaultEntry) {
  // 导出:选目标库目录(FolderPickModal 复用)
  exportItem.value = e
  pickOpen.value = true
}

async function onExportConfirm(dest: string) {
  const e = exportItem.value
  pickOpen.value = false
  if (!e) return
  try {
    const r = await vaultExport(vault.vt, [e.path], [e.name], dest)
    if (r.errors.length === 0) toast(`已导出到 ${dest}`, 'ok')
    else toast(`导出失败:${r.errors[0] ?? ''}`, 'err')
  } catch (err) {
    toast(err instanceof Error ? err.message : '导出失败', 'err')
  }
}

// ---------- 行菜单 / 重命名 / 详情 / 移动复制 ----------
const menuFor = ref<VaultEntry | null>(null)
const menuOpen = ref(false)
const menuPos = ref({ x: 0, y: 0 })
function openMenu(e: VaultEntry, ev: MouseEvent) {
  menuPos.value = { x: Math.min(ev.clientX, window.innerWidth - 170), y: Math.min(ev.clientY, window.innerHeight - 280) }
  menuFor.value = e
  menuOpen.value = true
}

const renameOpen = ref(false)
const renameValue = ref('')
async function doRename() {
  const e = menuFor.value
  const name = renameValue.value.trim()
  if (!e || !name) return
  try {
    await vaultRename(vault.vt, e.path, name)
    renameOpen.value = false
    toast('已重命名', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '重命名失败', 'err')
  }
}

const infoOpen = ref(false)
const infoData = ref<VaultInfo | null>(null)
async function openInfo(e: VaultEntry) {
  infoOpen.value = true
  infoData.value = null
  try {
    infoData.value = await vaultInfo(vault.vt, e.path)
  } catch {
    infoData.value = null
  }
}

const pickMode = ref<'move' | 'copy' | null>(null)
const pickPaths = ref<string[]>([])
const pickDir = ref('')
const pickDirs = ref<VaultEntry[]>([])
const pickLoading = ref(false)
const pickOpenVault = ref(false)

async function openPicker(mode: 'move' | 'copy', e: VaultEntry) {
  pickMode.value = mode
  pickPaths.value = [e.path]
  pickDir.value = ''
  pickOpenVault.value = true
  await loadPickDirs()
}
async function loadPickDirs() {
  pickLoading.value = true
  try {
    const all = await vaultLs(vault.vt, pickDir.value)
    pickDirs.value = all.filter((x) => x.isDir)
  } catch {
    pickDirs.value = []
  } finally {
    pickLoading.value = false
  }
}
function pickEnter(d: VaultEntry) {
  pickDir.value = d.path
  void loadPickDirs()
}
function pickUp() {
  pickDir.value = pickDir.value.includes('/') ? pickDir.value.slice(0, pickDir.value.lastIndexOf('/')) : ''
  void loadPickDirs()
}
async function confirmPick() {
  if (!pickMode.value || pickPaths.value.length === 0) return
  try {
    const fn = pickMode.value === 'move' ? vaultMove : vaultCopy
    const r = await fn(vault.vt, pickPaths.value, pickDir.value)
    if (r.errors.length) toast(r.errors[0], 'err')
    else toast(pickMode.value === 'move' ? '已移动' : '已复制', 'ok')
    pickOpenVault.value = false
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '操作失败', 'err')
  }
}

function menuSelect(key: string) {
  const e = menuFor.value
  menuOpen.value = false
  if (!e) return
  switch (key) {
    case 'open':
      enter(e)
      break
    case 'download':
      if (!e.isDir) location.href = vaultRawUrl(vault.vt, e.path, true)
      break
    case 'zip':
      location.href = vaultZipUrl(vault.vt, [e.path], e.name)
      break
    case 'rename':
      renameValue.value = e.name
      renameOpen.value = true
      break
    case 'move':
      void openPicker('move', e)
      break
    case 'copy':
      void openPicker('copy', e)
      break
    case 'export':
      if (!e.isDir) exportEntry(e)
      break
    case 'series':
      openAddSeries(e)
      break
    case 'unseries':
      removeFromSeries(e)
      break
    case 'info':
      void openInfo(e)
      break
    case 'delete':
      delConfirm.value = e
      break
  }
}

// ---------- 键盘导航(↑↓/Enter/空格/Delete/Backspace/u/n/m/l/e/d) ----------
const cursor = ref(-1)

const vaultNavEnabled = computed(
  () =>
    vault.unlocked && !loading.value && entries.value.length > 0 &&
    !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
    !chpwOpen.value && !migrateOpen.value && !seriesOpen.value && delConfirm.value === null && !menuOpen.value &&
    !player.open && !viewer.open,
)

/** 键盘导航的作用集合:目录浏览用 entries,其它范围用 displayEntries */
const navEntries = computed(() => (scope.value === 'dir' ? entries.value : displayEntries.value))

function moveVaultCursor(delta: number) {
  const list = navEntries.value
  if (list.length === 0) return
  const base = cursor.value < 0 ? (delta > 0 ? -1 : 0) : cursor.value
  cursor.value = Math.max(0, Math.min(base + delta, list.length - 1))
  void nextTick(() => {
    document.querySelector('.vault .is-cursor')?.scrollIntoView({ block: 'nearest' })
  })
}

function vaultCursorEntry(): VaultEntry | null {
  return navEntries.value[cursor.value] ?? null
}

function vaultGoUp() {
  if (!path.value) return
  path.value = path.value.includes('/') ? path.value.slice(0, path.value.lastIndexOf('/')) : ''
  void load()
}

useHotkeys(
  () => ({
    ArrowDown: () => moveVaultCursor(1),
    ArrowUp: () => moveVaultCursor(-1),
    Home: () => moveVaultCursor(-entries.value.length),
    End: () => moveVaultCursor(entries.value.length),
    Enter: () => {
      const e = vaultCursorEntry()
      if (e) enter(e)
    },
    space: () => {
      const e = vaultCursorEntry()
      if (e) enter(e)
    },
    Delete: () => {
      const e = vaultCursorEntry()
      if (e) delConfirm.value = e
    },
    Backspace: () => {
      const e = vaultCursorEntry()
      if (e) delConfirm.value = e
    },
    u: () => vaultGoUp(),
    n: () => {
      mkdirOpen.value = true
    },
    m: () => {
      const e = vaultCursorEntry()
      if (e) void openPicker('move', e)
    },
    l: () => vault.lock(),
    e: () => {
      const e = vaultCursorEntry()
      if (e && !e.isDir) void exportEntry(e)
    },
    d: () => {
      const e = vaultCursorEntry()
      if (e) void openInfo(e)
    },
  }),
  { enabled: () => vaultNavEnabled.value },
)
</script>

<template>
  <div class="vault">
    <!-- 状态一:未初始化 -->
    <div v-if="vault.probed && !vault.exists" class="vl">
      <div class="vl__glow" />
      <div class="vl__card">
        <span class="vl__badge"><LnIcon name="lock" :size="26" /></span>
        <h2 class="vl__title">创建隐私保险箱</h2>
        <div class="vl__lbl">设置口令</div>
        <div class="vl__field">
          <input
            v-model="pw"
            class="vl__input"
            :type="showPw ? 'text' : 'password'"
            placeholder="至少 4 位"
            aria-label="设置口令"
            autocomplete="new-password"
            @keyup.enter="doSetup"
          >
          <button class="vl__eye" type="button" @click="showPw = !showPw">{{ showPw ? '隐藏' : '显示' }}</button>
        </div>
        <div class="vl__lbl vl__lbl--gap">确认口令</div>
        <div class="vl__field">
          <input
            v-model="pw2"
            class="vl__input"
            :type="showPw ? 'text' : 'password'"
            placeholder="再输一次"
            aria-label="确认口令"
            autocomplete="new-password"
            @keyup.enter="doSetup"
          >
        </div>
        <p v-if="pwErr" class="vl__err">{{ pwErr }}</p>
        <button class="vl__submit" type="button" :disabled="busy" @click="doSetup">
          <LnIcon name="lock" :size="16" />{{ busy ? '创建中…' : '创建保险箱' }}
        </button>
        <div class="vl__tips">
          <span><LnIcon name="shield" :size="13" />密钥只存本机，忘记口令无法找回</span>
          <span><LnIcon name="users" :size="13" />仅当前账号可见</span>
        </div>
      </div>
    </div>

    <!-- 状态二:已锁 -->
    <div v-else-if="vault.exists && !vault.unlocked" class="vl">
      <div class="vl__glow" />
      <div class="vl__card">
        <span class="vl__badge"><LnIcon name="lock" :size="26" /></span>
        <h2 class="vl__title">隐私保险箱</h2>
        <div class="vl__lbl">访问口令</div>
        <div class="vl__field">
          <input
            v-model="pw"
            class="vl__input"
            :type="showPw ? 'text' : 'password'"
            placeholder="输入保险箱口令"
            aria-label="保险箱密码"
            autocomplete="current-password"
            @keyup.enter="doUnlock"
          >
          <button class="vl__eye" type="button" @click="showPw = !showPw">{{ showPw ? '隐藏' : '显示' }}</button>
        </div>
        <p v-if="pwErr" class="vl__err">{{ pwErr }}</p>
        <button class="vl__submit" type="button" :disabled="busy" @click="doUnlock">
          <LnIcon name="unlock" :size="16" />{{ busy ? '解锁中…' : '解锁保险箱' }}
        </button>
        <div class="vl__foot"><span>忘记口令？</span><span class="vl__muted">需本机管理员重置（会清空保险箱内容）</span></div>
        <div class="vl__tips">
          <span><LnIcon name="shield" :size="13" />连续 5 次失败锁定 10 分钟</span>
          <span><LnIcon name="users" :size="13" />当前登录：{{ auth.username || '本机账号' }}</span>
        </div>
      </div>
    </div>

    <!-- 状态三:已解锁 -->
    <template v-else>
      <div class="vhead">
        <div class="vhead__main">
          <h1 class="vhead__h1">隐私保险箱</h1>
        </div>
        <div class="vhead__acts">
          <LnBtn variant="tonal" size="sm" icon="lock" title="把保险箱里的旧明文文件加密" @click="startMigrate">加密旧文件</LnBtn>
          <LnBtn variant="tonal" size="sm" icon="key" @click="chpwOpen = true">改密</LnBtn>
          <LnBtn variant="primary" size="sm" icon="lock" @click="vault.lock()">锁定</LnBtn>
        </div>
      </div>

      <div class="vault__panel">
      <aside class="vsr">
        <p class="vsr__title">范围</p>
        <button
          class="vsr__item"
          data-testid="vault-scope-dir"
          :class="{ 'vsr__item--on': scope === 'dir' }"
          type="button"
          @click="setScope('dir')"
        >
          <LnIcon name="folder" :size="15" /><span class="vsr__nm">目录浏览</span>
          <span class="vsr__count">{{ dirCount }}</span>
        </button>
        <button
          class="vsr__item"
          data-testid="vault-scope-all"
          :class="{ 'vsr__item--on': scope === 'all' }"
          type="button"
          @click="setScope('all')"
        >
          <LnIcon name="lock" :size="15" /><span class="vsr__nm">全部文件</span>
          <span class="vsr__count" :title="`共 ${entriesSizeText}`">{{ flat.length }}</span>
        </button>
        <button
          class="vsr__item"
          data-testid="vault-scope-series"
          :class="{ 'vsr__item--on': scope === 'series' }"
          type="button"
          @click="setScope('series')"
        >
          <LnIcon name="film" :size="15" /><span class="vsr__nm">我的系列</span>
          <span class="vsr__count">{{ series.length }}</span>
        </button>
        <div class="vsr__divider" />
        <p class="vsr__title">按类型</p>
        <button
          v-for="t in KIND_TABS"
          :key="t.k"
          class="vsr__item vsr__item--sub"
          :class="{ 'vsr__item--on': scope === `k:${t.k}` }"
          type="button"
          @click="setScope(`k:${t.k}`)"
        >
          <LnIcon :name="t.icon" :size="15" /><span class="vsr__nm">{{ t.label }}</span>
          <span class="vsr__count">{{ kindCounts[t.k] || 0 }}</span>
        </button>
      </aside>
      <div class="vault__bar">
        <Breadcrumb :path="crumbPath" :lib-name="'保险箱'" @navigate="goSeg" />
        <div v-if="scope === 'series'" class="vault__scopechip" data-testid="series-list-head">
          <LnIcon name="film" :size="14" />我的系列 · {{ series.length }} 个
        </div>
        <div v-else-if="currentSeries" class="vault__scopechip" data-testid="series-head">
          <LnIcon name="film" :size="14" />{{ currentSeries.name }}
          <button class="vault__chiplink" type="button" data-testid="series-back" @click="backToSeries">返回系列列表</button>
        </div>
        <div class="vault__ops">
          <div class="vault__seg">
            <button class="vault__seg-btn" data-testid="vault-view-list" :class="{ 'vault__seg-btn--on': view === 'list' }" type="button" title="列表" @click="setView('list')"><LnIcon name="list" :size="15" /></button>
            <button class="vault__seg-btn" data-testid="vault-view-grid" :class="{ 'vault__seg-btn--on': view === 'grid' }" type="button" title="网格" @click="setView('grid')"><LnIcon name="grid" :size="15" /></button>
          </div>
          <LnBtn variant="tonal" size="sm" icon="folder-plus" @click="mkdirOpen = true">新建文件夹</LnBtn>
          <LnBtn variant="tonal" size="sm" icon="folder-plus" @click="openImportFromLib">导入加密</LnBtn>
          <LnBtn variant="primary" size="sm" icon="upload" @click="pickFiles">上传加密</LnBtn>
          <input ref="fileInput" type="file" multiple hidden @change="onFilesChosen">
        </div>
      </div>

        <div class="vault__body">
        <div v-if="error" class="vault__error">{{ error }}</div>
        <LnSpinner v-if="loading" class="vault__loading" />
        <div v-else-if="scope === 'series'" class="vslist" data-testid="series-list">
          <div v-for="it in series" :key="it.id" class="vsitem" data-testid="series-item">
            <span class="vsitem__ic"><LnIcon name="film" :size="16" /></span>
            <span class="vsitem__nm" :title="it.name">{{ it.name }}</span>
            <span class="vsitem__count">{{ it.paths.length }} 项</span>
            <span class="vsitem__acts">
              <button class="vsitem__btn" type="button" data-testid="series-open" @click="openSeries(it.id)">打开</button>
              <button class="vsitem__btn" type="button" data-testid="series-rename" @click="openRenameSeries(it)">重命名</button>
              <button class="vsitem__btn vsitem__btn--danger" type="button" data-testid="series-delete" @click="removeSeries(it)">删除</button>
            </span>
          </div>
          <LnEmptyState
            v-if="!series.length"
            compact
            icon="film"
            class="vsempty"
            data-testid="series-empty"
            title="还没有系列"
            hint="选中条目后在详情面板点「加入系列」,或先新建一个空系列再陆续加入。"
          />
          <div class="vslist__foot">
            <LnBtn variant="tonal" size="sm" icon="plus" data-testid="series-create" @click="openCreateSeries">新建系列</LnBtn>
          </div>
        </div>
        <LnEmptyState v-else-if="displayEntries.length === 0" icon="lock" :title="String(scope).startsWith('s:') ? '这个系列还是空的' : '这里还没有内容'" hint="上传文件,或切换到「目录浏览」新建文件夹" />

        <div v-else-if="view === 'list'" class="vault__list">
          <div
            v-for="e in displayEntries"
            :key="e.path"
            class="vrow"
            :class="{ 'vrow--drop': dropTarget === e.path, 'is-cursor': displayEntries.indexOf(e) === cursor, 'vrow--on': sel === e.path }"
            draggable="true"
            @dragstart="onDragStart(e, $event)"
            @dragend="onDragEnd"
            @dragover.prevent="e.isDir && (dropTarget = e.path)"
            @dragleave="dropTarget = dropTarget === e.path ? '' : dropTarget"
            @drop="e.isDir && onDropFolder(e, $event)"
            @click="pickRow(e)" @dblclick="enter(e)"
          >
            <span v-if="thumbable(e)" class="vrow__thumb">
              <img :src="vaultThumbUrl(vault.vt, e.path)" loading="lazy" decoding="async" alt="" @error="thumbFailed.add(e.path)">
            </span>
            <span v-else class="vrow__ic"><LnIcon :name="fileIcon(e.name, e.isDir)" :size="17" /></span>
            <span class="vrow__name">{{ e.name }}</span>
            <span v-if="scope !== 'dir'" class="vrow__dir">{{ relDir(e.path) }}</span>
            <span class="vrow__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }} · {{ fmtTime(e.modTime) }}</span>
            <button class="vrow__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
              <LnIcon name="list" :size="15" />
            </button>
          </div>
        </div>

        <!-- 网格视图:正方形缩略图卡片 -->
        <div v-else class="vault__grid">
          <div
            v-for="e in displayEntries"
            :key="e.path"
            class="vcard"
            :class="{ 'vcard--drop': dropTarget === e.path, 'is-cursor': displayEntries.indexOf(e) === cursor, 'vcard--on': sel === e.path }"
            draggable="true"
            @dragstart="onDragStart(e, $event)"
            @dragend="onDragEnd"
            @dragover.prevent="e.isDir && (dropTarget = e.path)"
            @dragleave="dropTarget = dropTarget === e.path ? '' : dropTarget"
            @drop="e.isDir && onDropFolder(e, $event)"
            @click="pickRow(e)" @dblclick="enter(e)"
          >
            <div class="vcard__thumb">
              <img v-if="thumbable(e)" :src="vaultThumbUrl(vault.vt, e.path)" loading="lazy" decoding="async" alt="" @error="thumbFailed.add(e.path)">
              <LnIcon v-else :name="fileIcon(e.name, e.isDir)" :size="32" />
              <button class="vcard__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
                <LnIcon name="list" :size="15" />
              </button>
            </div>
            <div class="vcard__label">
              <span class="vcard__name" :title="e.name">{{ e.name }}</span>
              <span class="vcard__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }}</span>
            </div>
          </div>
        </div>
        </div>
        <VaultDetail
          class="vault__detail"
          :entry="selEntry"
          :dir-path="scope === 'dir' ? path : ''"
          :thumb="selThumb"
          :extra="detailExtra"
          :summary="detailSummary"
          @close="sel = ''"
          @action="onDetailAction"
        />
      </div>

      <!-- 行菜单 -->
      <Teleport to="body">
        <div v-if="menuOpen" class="vault__mask" @click="menuOpen = false">
          <div class="vault__menu" :style="{ left: `${menuPos.x}px`, top: `${menuPos.y}px` }">
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('open')">
              <LnIcon name="play" :size="15" />打开
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('download')">
              <LnIcon name="download" :size="15" />下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('zip')">
              <LnIcon name="archive" :size="15" />打包下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('rename')">
              <LnIcon name="edit" :size="15" />重命名
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('move')">
              <LnIcon name="move" :size="15" />移动到…
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('copy')">
              <LnIcon name="copy" :size="15" />复制到…
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('export')">
              <LnIcon name="download" :size="15" />导出到存储库
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('info')">
              <LnIcon name="info" :size="15" />详情
            </button>
            <button v-if="!String(scope).startsWith('s:')" class="vault__menu-item" type="button" @click.stop="menuSelect('series')">
              <LnIcon name="film" :size="15" />加入系列
            </button>
            <button v-else class="vault__menu-item" type="button" @click.stop="menuSelect('unseries')">
              <LnIcon name="x" :size="15" />从系列移除
            </button>
            <button class="vault__menu-item vault__menu-item--danger" type="button" @click.stop="menuSelect('delete')">
              <LnIcon name="trash" :size="15" />删除
            </button>
          </div>
        </div>
      </Teleport>
    </template>

    <!-- 新建 / 加入 / 重命名系列 -->
    <LnModal v-model="seriesOpen" :title="seriesTitle" width="440px">
      <div class="serm" data-testid="series-modal">
        <LnField label="系列名称">
          <LnInput v-model="seriesName" placeholder="例如:春节全家福" @enter="submitSeries" />
        </LnField>
        <div v-if="seriesMode === 'add' && series.length" class="serm__pick">
          <p class="serm__tip">或加入已有系列:</p>
          <button v-for="it in series" :key="it.id" class="serm__item" type="button" data-testid="series-pick" @click="addToSeries(it.id)">
            <span class="serm__nm">{{ it.name }}</span><span class="serm__count">{{ it.paths.length }} 项</span>
          </button>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="seriesOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!seriesName.trim()" @click="submitSeries">
          {{ seriesMode === 'rename' ? '保存' : seriesMode === 'add' ? '创建并加入' : '创建' }}
        </LnBtn>
      </template>
    </LnModal>

    <!-- 新建文件夹 -->
    <LnModal v-model="mkdirOpen" title="新建文件夹" width="380px">
      <LnField label="名称">
        <LnInput v-model="mkdirName" placeholder="输入文件夹名称" @enter="doMkdir" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="mkdirOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!mkdirName.trim()" @click="doMkdir">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 删除确认 -->
    <LnModal :model-value="delConfirm !== null" title="确认删除" width="400px" @update:model-value="delConfirm = null">
      <p class="vault__confirm">将<b>彻底删除</b>保险箱中的「{{ delConfirm?.name }}」,不可恢复。确定?</p>
      <template #footer>
        <LnBtn variant="ghost" @click="delConfirm = null">取消</LnBtn>
        <LnBtn variant="danger" @click="doDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 重命名 -->
    <LnModal v-model="renameOpen" title="重命名" width="380px">
      <LnField label="名称">
        <LnInput v-model="renameValue" placeholder="输入新名称" @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim()" @click="doRename">确定</LnBtn>
      </template>
    </LnModal>

    <!-- 详情 -->
    <LnModal v-model="infoOpen" title="详情" width="420px">
      <div v-if="infoData" class="vault__info">
        <div><span>名称</span><b>{{ infoData.name }}</b></div>
        <div><span>路径</span><b>/{{ infoData.path }}</b></div>
        <div><span>类型</span><b>{{ infoData.isDir ? '文件夹' : infoData.kind }}</b></div>
        <div><span>大小</span><b>{{ fmtSize(infoData.size) }}</b></div>
        <div v-if="infoData.isDir"><span>文件数</span><b>{{ infoData.fileCount ?? 0 }}</b></div>
        <div><span>修改时间</span><b>{{ fmtTime(infoData.modTime) }}</b></div>
        <div><span>存储</span><b>{{ infoData.encrypted ? '加密容器 (.lvault)' : '旧明文' }}</b></div>
      </div>
      <LnSpinner v-else />
      <template #footer>
        <LnBtn variant="primary" @click="infoOpen = false">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 移动 / 复制到保险箱内的文件夹 -->
    <LnModal v-model="pickOpenVault" :title="pickMode === 'move' ? '移动到…' : '复制到…'" width="440px">
      <div class="vault__pickbar">
        <LnBtn variant="ghost" size="sm" icon="prev" :disabled="!pickDir" @click="pickUp">上一级</LnBtn>
        <span class="vault__pickpath">{{ pickDir ? `/${pickDir}` : '/ (保险箱根目录)' }}</span>
      </div>
      <div class="vault__picklist">
        <LnSpinner v-if="pickLoading" />
        <p v-else-if="pickDirs.length === 0" class="vault__confirm">当前目录下没有子文件夹,可直接确认操作。</p>
        <button v-for="d in pickDirs" :key="d.path" class="vault__pickitem" type="button" @click="pickEnter(d)">
          <LnIcon name="folder" :size="15" />
          <span>{{ d.name }}</span>
          <LnIcon name="next" :size="13" />
        </button>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="pickOpenVault = false">取消</LnBtn>
        <LnBtn variant="primary" @click="confirmPick">{{ pickMode === 'move' ? '移动到这里' : '复制到这里' }}</LnBtn>
      </template>
    </LnModal>

    <!-- 改密 -->
    <LnModal v-model="chpwOpen" title="修改保险箱密码" width="380px">
      <div class="vault__form">
        <LnField label="当前密码">
          <LnInput v-model="oldPw" type="password" />
        </LnField>
        <LnField label="新密码">
          <LnInput v-model="newPw" type="password" placeholder="至少 4 位" />
        </LnField>
        <p v-if="pwErr" class="vault__err">{{ pwErr }}</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="chpwOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" @click="doChpw">修改</LnBtn>
      </template>
    </LnModal>

    <!-- 加密旧文件 -->
    <LnModal v-model="migrateOpen" title="加密现有文件" width="420px">
      <p class="vault__confirm">
        将把保险箱中的 <b>{{ migratePlan?.files ?? 0 }}</b> 个文件(共 {{ fmtSize(migratePlan?.bytes ?? 0) }})加密为 .lvault 容器。
        其中旧明文 {{ migratePlan?.plaintext ?? 0 }} 个、旧容器 {{ migratePlan?.legacyContainers ?? 0 }} 个。
        <br><br>迁移会删除旧文件,过程中请不要关闭服务。确定继续?
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="migrateOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="migrating" @click="doMigrate">开始加密</LnBtn>
      </template>
    </LnModal>

    <!-- 导出目标选择 -->
    <FolderPickModal :open="pickOpen" @update:open="pickOpen = $event" @confirm="onExportConfirm" />

    <!-- 从存储库导入:选源目录 + 勾选文件 + 目标文件夹 -->
    <LnModal v-model="importOpen" title="从存储库导入加密" width="560px">
      <div class="vault__importpick">
        <LnBtn variant="ghost" size="sm" icon="folder" @click="importPickOpen = true">选择源文件夹</LnBtn>
        <span class="vault__importpick-path">{{ importSrc ? `已选:${importSrc}` : '未选择源文件夹' }}</span>
      </div>
      <LnField label="导入到保险箱(相对路径,留空=根目录)">
        <LnInput v-model="importDest" placeholder="例如:电影/2026" />
      </LnField>
      <div v-if="importLoading" class="vault__loading-inline"><LnSpinner /></div>
      <template v-else-if="importEntries.length">
        <div class="vault__importbar vault__importbar--check">
          <label class="vault__importall">
            <input type="checkbox" :checked="importAll" @change="toggleImportAll" />
            全选({{ importEntries.length }} 项)
          </label>
          <span class="vault__importbar-num">{{ importChosen.length }} 项已选</span>
        </div>
        <div class="vault__importlist">
          <label v-for="e in importEntries" :key="e.name" class="vault__importitem">
            <input v-model="importChosen" type="checkbox" :value="e.name" />
            <LnIcon :name="e.isDir ? 'folder' : fileIcon(e.name, false)" :size="15" />
            <span class="vault__importitem-nm">{{ e.name }}</span>
            <span class="vault__importitem-meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }}</span>
          </label>
        </div>
      </template>
      <p v-else class="vault__confirm">选择源文件夹后,在这里勾选要导入的文件或文件夹。</p>
      <template #footer>
        <LnBtn variant="ghost" @click="importOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!importChosen.length || importBusy" @click="startImportFromLib">
          {{ importBusy ? '导入中…' : `导入 ${importChosen.length} 项` }}
        </LnBtn>
      </template>
    </LnModal>
    <FolderPickModal :open="importPickOpen" @update:open="importPickOpen = $event" @confirm="onImportSrcChosen" />

    <!-- 页内底部任务区:高度与顶部操作栏一致,进度条 + 暂停/继续(浏览页发起,切回本页自动接续) -->
    <div v-if="vault.importTask" class="vault__foot" data-testid="vault-import-progress" role="status">
      <span class="vault__foot-label">{{ vault.importTask.label }}</span>
      <div class="vault__foot-track">
        <div
          class="vault__foot-fill"
          :class="{ 'is-done': vault.importTask.state === 'done', 'is-paused': vault.importTask.state === 'paused' }"
          :style="{ width: `${importPct}%` }"
        />
      </div>
      <span class="vault__foot-num">
        {{ vault.importTask.done }}/{{ vault.importTask.total || '?' }}
        <template v-if="vault.importTask.state === 'failed'"> · 失败</template>
        <template v-if="vault.importTask.state === 'paused'"> · 已暂停</template>
      </span>
      <LnBtn
        v-if="vault.importTask.state === 'running' || vault.importTask.state === 'pending'"
        variant="ghost"
        size="sm"
        icon="pause"
        @click="vault.pauseImport()"
      >暂停</LnBtn>
      <LnBtn
        v-else-if="vault.importTask.state === 'paused'"
        variant="primary"
        size="sm"
        icon="play"
        @click="vault.resumeImport()"
      >继续</LnBtn>
    </div>
  </div>
</template>

<style scoped>
/* 键盘光标 */
.is-cursor {
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  border-radius: var(--radius-md);
}
/* 未初始化 / 已锁:玻璃卡片(对齐原型 v9 的 .vl) */
.vl {
  position: relative; display: grid; place-items: center;
  padding: var(--sp-6) var(--sp-4) var(--sp-8);
  /* 撑满内容区剩余高度并垂直居中:之前减去固定 150px,在宽屏 / 高窗口下卡片会偏上 */
  flex: 1 1 auto;
  min-height: min(720px, calc(100vh - var(--header-h) - 96px));
}
.vl__glow {
  position: absolute; inset: 0; pointer-events: none;
  background:
    radial-gradient(52% 46% at 50% 0%, color-mix(in srgb, var(--l-primary) 16%, transparent) 0%, transparent 72%),
    radial-gradient(38% 34% at 14% 88%, color-mix(in srgb, var(--l-mint) 14%, transparent) 0%, transparent 70%);
}
.vl__card {
  position: relative; width: 100%; max-width: 412px;
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: 20px;
  padding: 30px 28px 22px; text-align: center;
  box-shadow: 0 18px 48px rgb(15 23 42 / 10%), 0 2px 6px rgb(15 23 42 / 4%);
}
.vl__badge {
  width: 62px; height: 62px; margin: 0 auto 16px; border-radius: 20px;
  display: grid; place-items: center; color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(140deg, color-mix(in srgb, var(--l-primary) 20%, transparent), color-mix(in srgb, var(--l-primary) 7%, transparent));
  border: 1px solid var(--l-primary); /* fallback: color-mix 不支持时 */
  border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 22%, transparent);
}
.vl__title { font-size: var(--fs-xl); font-weight: 700; letter-spacing: -0.01em; }
.vl__desc { font-size: var(--fs-caption); line-height: 1.75; color: var(--l-text-dim); margin: 8px auto 20px; max-width: 320px; }
.vl__lbl { display: block; text-align: left; font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim); margin: 0 0 6px 2px; letter-spacing: 0.02em; }
.vl__lbl--gap { margin-top: 12px; }
.vl__field {
  display: flex; align-items: center; gap: 8px; height: 46px; padding: 0 10px 0 14px;
  background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); transition: 0.16s;
}
.vl__field:focus-within {
  background: var(--l-surface); border-color: var(--l-primary);
  box-shadow: 0 0 0 3px rgb(40 91 200 / 0.15);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-primary) 15%, transparent);
}
.vl__input {
  flex: 1; min-width: 0; border: none; background: none; outline: none;
  font-family: inherit; font-size: 14px; color: var(--l-text); letter-spacing: 0.22em;
}
.vl__eye {
  flex: none; border: none; background: none; cursor: pointer; white-space: nowrap;
  color: var(--l-text-dim); font: inherit; font-size: var(--fs-xs); font-weight: 600;
  padding: 4px 8px; border-radius: var(--radius-sm);
}
.vl__eye:hover { color: var(--l-primary); background: var(--l-surface); background: color-mix(in srgb, var(--l-surface-high) 70%, var(--l-surface)); }
.vl__err { margin: 10px 0 0; text-align: left; font-size: var(--fs-xs); color: var(--l-danger); }
.vl__submit {
  display: flex; align-items: center; justify-content: center; gap: 8px;
  width: 100%; height: 46px; margin-top: 14px; border: 0; border-radius: var(--radius-md); cursor: pointer;
  font: inherit; font-size: var(--fs-sm); font-weight: 600; color: var(--l-on-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 68%, #8b5cf6));
  box-shadow: 0 8px 20px rgb(40 91 200 / 0.30);
  box-shadow: 0 8px 20px color-mix(in srgb, var(--l-primary) 30%, transparent);
}
.vl__submit:hover { filter: brightness(1.06); }
.vl__submit:disabled { opacity: 0.6; cursor: not-allowed; filter: none; }
.vl__foot {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  margin-top: 16px; padding-top: 14px; border-top: var(--stroke) solid var(--l-outline);
  font-size: 11px; color: var(--l-text-dim);
}
.vl__muted { font-size: 11px; color: var(--l-text-dim); text-align: right; }
.vl__tips {
  display: flex; flex-wrap: wrap; justify-content: center; gap: 6px 18px;
  margin: 16px auto 0; padding-top: 14px;
  border-top: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border-top: 1px dashed color-mix(in srgb, var(--l-outline) 80%, transparent);
}
.vl__tips span { display: inline-flex; align-items: center; gap: 5px; font-size: 11px; color: var(--l-text-dim); white-space: nowrap; }

.vault__panel {
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr) 280px;
  grid-template-rows: auto minmax(0, 1fr);
  align-items: stretch;
  padding: 0;
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); box-shadow: var(--card-shadow);
  overflow: hidden;
  flex: 1 1 auto;
  min-height: 0;
}
.vault__panel .vault__bar { padding: var(--sp-2) var(--sp-3); border-bottom: var(--stroke) solid var(--l-outline); }
.vault__importbar { display: flex; align-items: center; gap: var(--sp-3); font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__importbar--check { padding: var(--sp-1) 0 var(--sp-2); }
.vault__importall { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; font-size: var(--fs-xs); color: var(--l-text); }
.vault__importlist { max-height: 320px; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.vault__importitem {
  display: flex; align-items: center; gap: var(--sp-2);
  min-height: 34px; padding: 0 var(--sp-2);
  border-radius: var(--radius-sm); cursor: pointer;
  font-size: var(--fs-sm); color: var(--l-text);
}
.vault__importitem:hover { background: var(--l-surface-high); }
.vault__importitem-nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__importitem-meta { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.vault__importpick { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-3); }
.vault__importpick-path { font-size: var(--fs-xs); color: var(--l-text-dim); word-break: break-all; }
.vault__loading-inline { padding: var(--sp-4) 0; }

/* 页内底部任务区:与顶部操作栏同高,进度条 + 暂停/继续 */
.vault__panel { grid-template-rows: auto minmax(0, 1fr) auto; }
.vault__foot {
  grid-column: 2; grid-row: 3;
  display: flex; align-items: center; gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  font-size: var(--fs-xs); color: var(--l-text-dim);
}
.vault__foot-label { flex: none; font-weight: 600; color: var(--l-text); }
.vault__foot-track { flex: 1; height: 6px; border-radius: var(--radius-pill); background: var(--l-outline); overflow: hidden; }
.vault__foot-fill {
  height: 100%; border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width 500ms var(--ease, ease);
}
.vault__foot-fill.is-done { background: #22c55e; }
.vault__foot-fill.is-paused { background: var(--l-text-dim); }
.vault__foot-num { flex: none; font-variant-numeric: tabular-nums; }
.vault__body {
  grid-column: 2;
  grid-row: 2; padding: var(--sp-2) var(--sp-3) var(--sp-3); min-height: 0; overflow: auto; }
.vault__scopechip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: calc(var(--touch-target) - 10px);
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  font-size: var(--fs-xs);
  color: var(--l-ink-2);
  white-space: nowrap;
}
.vault__chiplink {
  margin-left: 4px;
  border: 0;
  background: none;
  color: var(--l-primary);
  font-size: var(--fs-xs);
  cursor: pointer;
}
.vslist {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
  min-height: 0;
  overflow: auto;
}
.vsitem {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.vsitem__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-ink-2);
  flex: none;
}
.vsitem__nm {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 600;
  font-size: var(--fs-sm);
}
.vsitem__count {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-ink-3);
}
.vsitem__acts {
  display: flex;
  gap: 4px;
  flex: none;
}
.vsitem__btn {
  height: 28px;
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-ink-2);
  font-size: var(--fs-xs);
  cursor: pointer;
}
.vsitem__btn:hover {
  border-color: var(--l-primary);
  color: var(--l-primary);
}
.vsitem__btn--danger:hover {
  border-color: var(--l-danger);
  color: var(--l-danger);
}
.vsempty {
  padding: var(--sp-4);
  border: var(--stroke) dashed var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-ink-3);
  font-size: var(--fs-sm);
}
.vslist__foot {
  padding-top: var(--sp-2);
}
.serm {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.serm__pick {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.serm__tip {
  margin: 0;
  font-size: var(--fs-xs);
  color: var(--l-ink-3);
}
.serm__item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  font-size: var(--fs-sm);
  color: var(--l-ink);
  cursor: pointer;
}
.serm__item:hover {
  border-color: var(--l-primary);
}
.serm__count {
  font-size: var(--fs-xs);
  color: var(--l-ink-3);
}
.vault__detail {
  grid-column: 3;
  grid-row: 1 / -1;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  border-left: var(--stroke) solid var(--l-outline);
}
.vault__panel .vault__list { gap: 0; }
.vault__panel .vrow { border-radius: var(--radius-md); padding-left: var(--sp-2); padding-right: var(--sp-2); }


/* 已解锁:页头(对齐原型 v9 的 .head) */
.vhead { display: flex; align-items: flex-end; gap: var(--sp-3); flex-wrap: wrap; }
.vhead__main { min-width: 0; flex: 1; }
.vhead__crumb { display: flex; align-items: center; gap: 4px; font-size: var(--fs-xs); color: var(--l-text-dim); }
.vhead__h1 { margin: 2px 0 0; font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.vhead__sub { margin: 4px 0 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.vhead__acts { display: flex; align-items: center; gap: var(--sp-2); }
@media (max-width: 1180px) {
  /* 窄屏:详情面板常驻但收窄,不遮挡左栏与内容 */
  .vault__panel { grid-template-columns: 168px minmax(0, 1fr) 232px; }
}
@media (max-width: 900px) {
  .vault__panel { grid-template-columns: 140px minmax(0, 1fr) 208px; }
}
@media (max-width: 760px) {
  .vl { min-height: 0; padding: var(--sp-4) 0; }
  .vl__card { padding: 24px 20px 18px; }
  .vhead__acts { width: 100%; }
}

.vault {
  display: flex; flex-direction: column; gap: var(--sp-3); flex: 1 1 auto; min-height: 0;
  /* 点阵底纹:让单张卡片落在一个"页面"上,而不是漂在空白里 */
  border-radius: var(--radius-lg);
  background-image:
    radial-gradient(circle, var(--l-outline) 1px, transparent 1px);
  background-size: 18px 18px;
  background-position: -1px -1px;
  padding: var(--sp-4);
  margin: calc(-1 * var(--sp-2));
}
.vault__form {
  width: min(320px, 100%);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  text-align: left;
}
.vault__err { font-size: var(--fs-sm); color: var(--l-danger); }
.vault__bar {
  grid-column: 2;
  grid-row: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.vault__ops { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.vault__seg { display: inline-flex; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; }
.vault__seg-btn { width: 34px; height: 30px; display: inline-flex; align-items: center; justify-content: center; color: var(--l-text-dim); }
.vault__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.vault__error { font-size: var(--fs-sm); color: var(--l-danger); }
.vault__loading { align-self: center; margin: var(--sp-8) 0; }
.vault__list { display: flex; flex-direction: column; gap: 2px; }
.vrow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 46px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: pointer;
}
.vrow:hover { background: var(--l-surface-high); }
.vrow__thumb { width: 40px; height: 40px; flex: none; border-radius: var(--radius-sm); overflow: hidden; background: var(--l-surface-high); }
.vrow__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.vrow__ic { color: var(--l-text-dim); display: inline-flex; flex: none; width: 40px; justify-content: center; }
.vrow__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.vrow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.vrow__more {
  flex: none;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.vrow__more:hover { color: var(--l-text); background: var(--l-outline); }

/* 网格:与「我的文件」FileGrid/FileEntry 同一套规格(列宽/比例/hover/标签) */
.vault__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: var(--sp-3); }
.vcard {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.vcard:hover {
  border-color: var(--l-primary);
  box-shadow: 0 6px 18px -6px rgb(15 23 42 / 0.40);
  box-shadow: 0 6px 18px -6px color-mix(in srgb, var(--l-ink) 40%, transparent);
}
.vcard__thumb { position: relative; aspect-ratio: 16 / 10; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.vcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.vcard__more {
  position: absolute;
  top: 6px;
  right: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border-radius: 7px;
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 82%, transparent);
  color: var(--l-text-dim);
}
.vcard__label { padding: var(--sp-2) var(--sp-2) var(--sp-3); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.vcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }

.vault__mask { position: fixed; inset: 0; z-index: 1100; }
.vault__menu {
  position: fixed;
  min-width: 160px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  box-shadow: 0 8px 28px rgb(15 23 42 / 0.40);
  box-shadow: 0 8px 28px color-mix(in srgb, var(--l-ink) 40%, transparent);
}
.vault__menu-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: 36px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__menu-item:hover { background: var(--l-surface-high); }
.vault__menu-item--danger { color: var(--l-danger); }
.vault__confirm { font-size: var(--fs-sm); color: var(--l-text-dim); }
.vault__confirm b { color: var(--l-danger); }

/* 拖拽移动高亮 */
.vrow--drop,
.vcard--drop {
  border-color: var(--l-primary) !important;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}

/* 详情 */
.vault__info { display: flex; flex-direction: column; gap: var(--sp-2); }
.vault__info > div { display: flex; gap: var(--sp-3); font-size: var(--fs-sm); }
.vault__info span { flex: none; width: 72px; color: var(--l-text-dim); }
.vault__info b { font-weight: 500; word-break: break-all; }

/* 移动到 / 复制到 文件夹选择 */
.vault__pickbar { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-2); }
.vault__pickpath { font-size: var(--fs-sm); color: var(--l-text-dim); word-break: break-all; }
.vault__picklist { max-height: 260px; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.vault__pickitem {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 38px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__pickitem span { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__pickitem:hover { background: var(--l-surface-high); }

/* ---- 左范围栏（系列视图） ---- */
.vsr {
  grid-column: 1;
  grid-row: 1 / span 2;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-2);
  border-right: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
  overflow-y: auto;
}
.vsr__title {
  margin: 6px 0 4px;
  padding: 0 8px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--l-text-dim);
}
.vsr__item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: calc(var(--touch-target) - 8px);
  padding: 0 8px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.vsr__item:hover { background: var(--l-surface-high); }
.vsr__item--on {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface));
  color: var(--l-primary);
  font-weight: 600;
}
.vsr__item--sub { padding-left: 22px; }
.vsr__nm { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vsr__count { flex: none; font-size: 10.5px; color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.vsr__divider { height: var(--stroke); background: var(--l-outline); margin: 6px; }

/* 系列行：类型列与选中/双击语义 */
.vrow { cursor: pointer; }
.vrow--on { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)); }
.vrow__dir {
  flex: 0 0 auto;
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: 10.5px;
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .vhead__h1 { font-size: var(--fs-xl); }
}
</style>
