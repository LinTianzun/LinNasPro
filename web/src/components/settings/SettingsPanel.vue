<script setup lang="ts">
// 系统设置面板:由左侧导航驱动,一项一页(view 即导航 key)。
//
// 设计取向:
// 1) 一个视图只放与它相关的东西,不再出现「点了回收站却看到一整条长页面」;
// 2) 维护动作跟着设置走(清理跟着回收站、刷新索引跟着索引、清设备跟着设备),
//    用户不用再记住「这个按钮在维护页」;
// 3) 保存只有一个入口(SettingsView 底部 sticky 条),面板内不再重复摆保存按钮;
// 4) 只读信息尽量给到「能看懂」的程度:阈值有示意条、备份有健康状态、系统信息可一键复制。
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import SettingsSection from './SettingsSection.vue'
import LibRules from './LibRules.vue'
import UsersPanel from './UsersPanel.vue'
import { DEFAULT_MAX_FILE_MB, maxFileMBFromServer, normalizeMaxFileMB } from './fileCapRules'
import {
  settingsInfo, settingsUpdate, wolList, wolAdd, wolDelete, wolSend, maintenanceCleanup, devicesClear,
  serverTls, serverTlsCertUrl, serverTlsTrust,
  type SettingsInfo, type WolHost, type ServerTls, type ServerTlsTrustResult,
} from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { useLocalTaskStore } from '@/stores/localTasks'
import { useUploadStore } from '@/stores/upload'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'
import {
  cleanupSpace,
  getSpaceDropDir,
  getSpaceStatus,
  listSpaceDropDirs,
  setSpaceDropDir,
  spacePeers as fetchSpacePeers,
  type SpaceDropDirEntry,
  type SpacePeerDevice,
  type SpaceStatus,
} from '@/api/modules/space'
import {
  clearConvDropDirs,
  loadPrefs,
  resetSpaceLocalState,
  savePrefs,
} from '@/features/space/spaceLocalState'
import {
  getBackupStatus, runBackup, verifyBackup,
  type BackupStatus, type BackupVerifyResult,
} from '@/api/modules/backup'
import { fmtDateTime, fmtInt, fmtSize } from '@/lib/format'
import { certFileName, detectPlatform, trustSteps } from '@/lib/tlsGuide'
import { dupScan, indexRefresh, patrolStart } from '@/api/modules/storage'
import { SIZE_META, THEME_META, useUiStore, type UiSize } from '@/stores/ui'
import { askConfirm } from '@/lib/confirm'

withDefaults(
  defineProps<{
    /** 当前视图 = 左侧导航项的 key;一项一页,面板只渲染这一个视图 */
    view?: string
  }>(),
  { view: 'general' },
)
const emit = defineEmits<{ (e: 'dirty', v: boolean): void; (e: 'saving', v: boolean): void }>()

const auth = useAuthStore()
const app = useAppStore()
const ui = useUiStore()

const info = ref<SettingsInfo | null>(null)
const serverName = ref('')
const token = ref('')
const idleLock = ref(10080)
const trashDays = ref(30)
// 回收站容量上限(MB);0 = 不限制。老配置里没有该字段,按 0(不限制)展示。
const trashMaxMB = ref(0)
const cacheMB = ref(2048)
// 传输:并发与限速(服务端全局,双端可改)。0 = 不限速;0 并发表示用默认值 3。
const maxUploads = ref(3)
const maxDownloads = ref(3)
const uploadLimitKBps = ref(0)
const downloadLimitKBps = ref(0)
const throttleDuringPlayback = ref(true)
const refreshSec = ref(600)
const warnPct = ref(10)
const critPct = ref(3)
const spaceQuotaMB = ref(10240)
const spaceMaxFileMB = ref(5120)
const spaceRetentionDays = ref(0)
// 全局单文件上传上限(MB);0 = 不限制。新装默认 10 GB,升级的老配置没有该字段按 0 展示。
const maxFileMB = ref(DEFAULT_MAX_FILE_MB)
const spaceState = ref<SpaceStatus | null>(null)
const spaceCleaning = ref(false)
/** 对话空间设置：落盘目录（账号级）+ 在线设备 + 本机偏好，与对话空间页保持同一口径。 */
const spaceDropDir = ref('Chat/my_device')
const spaceDropDirDefault = ref('Chat/my_device')
const spaceDropPickerOpen = ref(false)
const spaceDropBrowsePath = ref('')
const spaceDropDirs = ref<SpaceDropDirEntry[]>([])
const spaceDropLoading = ref(false)
const spaceDropSaving = ref(false)
const spaceDevices = ref<SpacePeerDevice[]>([])
const spaceShowSystem = ref(loadPrefs().showSystem !== false)
const saving = ref(false)

const backupEnabled = ref(false)
const backupTarget = ref('')
const backupIntervalHours = ref(24)
const backupKeep = ref(7)
const backupPassword = ref('')
const clearBackupPassword = ref(false)
const backupState = ref<BackupStatus | null>(null)
const backupRunning = ref(false)
const localTasks = useLocalTaskStore()
const uploadStore = useUploadStore()
const backupVerifying = ref(false)
const verifyReport = ref<BackupVerifyResult | null>(null)
let backupPoll: number | null = null
const backupHealthLabel = computed(() => {
  switch (backupState.value?.health) {
    case 'ok':
      return '正常'
    case 'stale':
      return '超过预期未成功'
    case 'failed':
      return '最近一次失败'
    case 'unconfigured':
      return '未设置目标目录'
    case 'disabled':
      return '未启用'
    default:
      return '等待首次运行'
  }
})

const hosts = ref<WolHost[]>([])
const wolName = ref('')
const wolMac = ref('')

/** 主题按明暗分两排展示,10 个色卡平铺容易让人找不着北。 */
const THEME_GROUPS = [
  { label: '深色', items: THEME_META.filter((t) => t.dark) },
  { label: '浅色', items: THEME_META.filter((t) => !t.dark) },
]

async function loadSettings() {
  try {
    const s = await settingsInfo()
    info.value = s
    serverName.value = s.serverName
    idleLock.value = s.idleLockMinutes
    trashDays.value = s.trashRetentionDays
    trashMaxMB.value = s.trashMaxMB ?? 0
    cacheMB.value = s.transcodeCacheMB
    maxUploads.value = s.maxUploads ?? 3
    maxDownloads.value = s.maxDownloads ?? 3
    uploadLimitKBps.value = s.uploadLimitKBps ?? 0
    downloadLimitKBps.value = s.downloadLimitKBps ?? 0
    throttleDuringPlayback.value = s.throttleDuringPlayback ?? true
    refreshSec.value = s.indexRefreshSeconds
    warnPct.value = s.spaceWarnPercent
    critPct.value = s.spaceCriticalPercent
    spaceQuotaMB.value = s.spaceQuotaMB ?? 10240
    spaceMaxFileMB.value = s.spaceMaxFileMB ?? 5120
    spaceRetentionDays.value = s.spaceRetentionDays ?? 0
    maxFileMB.value = maxFileMBFromServer(s.maxFileMB)
    backupEnabled.value = s.backupEnabled ?? false
    backupTarget.value = s.backupTarget ?? ''
    backupIntervalHours.value = s.backupIntervalHours ?? 24
    backupKeep.value = s.backupKeep ?? 7
    backupPassword.value = ''
    clearBackupPassword.value = false
    verifyReport.value = null
    token.value = ''
    const [w, space, backup, drop, peers] = await Promise.all([
      wolList(),
      getSpaceStatus().catch(() => null),
      getBackupStatus().catch(() => null),
      getSpaceDropDir().catch(() => null),
      fetchSpacePeers().catch(() => null),
    ])
    hosts.value = w?.hosts ?? []
    spaceState.value = space
    if (drop) {
      spaceDropDir.value = drop.dir || drop.default || 'Chat/my_device'
      spaceDropDirDefault.value = drop.default || 'Chat/my_device'
    }
    spaceDevices.value = peers?.accounts.find((a) => a.self)?.devices ?? []
    backupState.value = backup
    backupRunning.value = backup?.running ?? false
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取设置失败', 'err')
  }
}

onMounted(() => { void loadSettings(); void loadTls() })

const tls = ref<ServerTls | null>(null)
const tlsLoading = ref(false)

async function loadTls() {
  tlsLoading.value = true
  try {
    tls.value = await serverTls()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取 HTTPS/TLS 状态失败', 'err')
  } finally {
    tlsLoading.value = false
  }
}

function fmtNotAfter(rfc3339: string): string {
  if (!rfc3339) return '—'
  const d = new Date(rfc3339)
  if (Number.isNaN(d.getTime())) return rfc3339
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

async function copyTlsFingerprint() {
  if (!tls.value?.fingerprintColon) return
  try {
    await navigator.clipboard.writeText(tls.value.fingerprintColon)
    toast('证书指纹已复制', 'ok')
  } catch {
    toast('复制失败,请手动选择文本', 'err')
  }
}

// ---- 证书信任引导:浏览器不认自签证书时,下载证书并导入系统信任库 ----

/** 服务端返回的信任结果(成功 / 需手动操作 / 执行失败)。 */
const tlsTrust = ref<ServerTlsTrustResult | null>(null)
const tlsTrustBusy = ref(false)
const tlsTrustError = ref('')

/**
 * 手动操作步骤。
 * 优先用「当前这台浏览器」的本地步骤 —— 服务端返回的 steps 描述的是「跑服务端的
 * 那台电脑」,而浏览器很可能在手机或另一台 PC 上;本地步骤为空时才回退服务端 steps。
 */
const tlsTrustSteps = computed<string[]>(() => {
  const res = tlsTrust.value
  if (!res || res.ok) return []
  const local = trustSteps(detectPlatform(navigator.userAgent))
  return local.length ? local : (res.steps ?? [])
})

/** 下载自签证书(PEM):公开接口,不需要带 X-Token,直接 <a download>。 */
function downloadTlsCert() {
  const a = document.createElement('a')
  a.href = serverTlsCertUrl()
  a.download = certFileName()
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  toast(`证书已开始下载(${certFileName()})`, 'ok')
}

/** 让服务端把证书装进本机信任库(仅管理员;Windows 本机可用)。 */
async function trustTlsCert() {
  tlsTrustBusy.value = true
  tlsTrustError.value = ''
  tlsTrust.value = null
  try {
    const res = await serverTlsTrust()
    tlsTrust.value = res
    // supported=false 是「这台机器不支持自动安装」,不算错误,走手动步骤;
    // supported=true 但 ok=false 是「本机执行失败」,要把失败原因摆出来。
    if (!res.ok && res.supported) {
      tlsTrustError.value = res.message || '自动信任失败,请按下面的步骤手动操作'
    }
  } catch (e) {
    tlsTrustError.value = e instanceof Error ? e.message : '信任证书失败,请稍后重试'
  } finally {
    tlsTrustBusy.value = false
  }
}

const dirty = computed(() =>
  info.value !== null &&
  (serverName.value !== info.value.serverName ||
    idleLock.value !== info.value.idleLockMinutes ||
    trashDays.value !== info.value.trashRetentionDays ||
    trashMaxMB.value !== (info.value.trashMaxMB ?? 0) ||
    cacheMB.value !== info.value.transcodeCacheMB ||
    maxUploads.value !== (info.value.maxUploads ?? 3) ||
    maxDownloads.value !== (info.value.maxDownloads ?? 3) ||
    uploadLimitKBps.value !== (info.value.uploadLimitKBps ?? 0) ||
    downloadLimitKBps.value !== (info.value.downloadLimitKBps ?? 0) ||
    throttleDuringPlayback.value !== (info.value.throttleDuringPlayback ?? true) ||
    refreshSec.value !== info.value.indexRefreshSeconds ||
    warnPct.value !== info.value.spaceWarnPercent ||
    critPct.value !== info.value.spaceCriticalPercent ||
    spaceQuotaMB.value !== (info.value.spaceQuotaMB ?? 10240) ||
    spaceMaxFileMB.value !== (info.value.spaceMaxFileMB ?? 5120) ||
    spaceRetentionDays.value !== (info.value.spaceRetentionDays ?? 0) ||
    normalizeMaxFileMB(maxFileMB.value) !== maxFileMBFromServer(info.value.maxFileMB) ||
    backupEnabled.value !== (info.value.backupEnabled ?? false) ||
    backupTarget.value !== (info.value.backupTarget ?? '') ||
    backupIntervalHours.value !== (info.value.backupIntervalHours ?? 24) ||
    backupKeep.value !== (info.value.backupKeep ?? 7) ||
    backupPassword.value !== '' ||
    clearBackupPassword.value ||
    token.value !== ''),
)

async function save() {
  saving.value = true
  try {
    const patch: Record<string, unknown> = {
      serverName: serverName.value,
      idleLockMinutes: idleLock.value,
      trashRetentionDays: trashDays.value,
      trashMaxMB: trashMaxMB.value,
      transcodeCacheMB: cacheMB.value,
      maxUploads: maxUploads.value,
      maxDownloads: maxDownloads.value,
      uploadLimitKBps: uploadLimitKBps.value,
      downloadLimitKBps: downloadLimitKBps.value,
      throttleDuringPlayback: throttleDuringPlayback.value,
      indexRefreshSeconds: refreshSec.value,
      spaceWarnPercent: warnPct.value,
      spaceCriticalPercent: critPct.value,
      spaceQuotaMB: spaceQuotaMB.value,
      spaceMaxFileMB: spaceMaxFileMB.value,
      spaceRetentionDays: spaceRetentionDays.value,
      maxFileMB: normalizeMaxFileMB(maxFileMB.value),
      backupEnabled: backupEnabled.value,
      backupTarget: backupTarget.value.trim(),
      backupIntervalHours: backupIntervalHours.value,
      backupKeep: backupKeep.value,
    }
    if (token.value.trim()) patch.token = token.value.trim()
    if (backupPassword.value.trim()) patch.backupPassword = backupPassword.value.trim()
    if (clearBackupPassword.value) patch.clearBackupPassword = true
    await settingsUpdate(patch)
    // 传输并发改完立即生效:把新的 maxUploads 推给上传执行器,排队任务按新上限起跑。
    uploadStore.setMaxUploads(maxUploads.value)
    toast('设置已保存(口令修改立即生效)', 'ok')
    token.value = ''
    backupPassword.value = ''
    clearBackupPassword.value = false
    info.value = await settingsInfo()
    spaceState.value = await getSpaceStatus().catch(() => null)
    backupState.value = await getBackupStatus().catch(() => null)
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    saving.value = false
  }
}

watch(dirty, (v) => emit('dirty', v), { immediate: true })
watch(saving, (v) => emit('saving', v), { immediate: true })

defineExpose({ save, dirty, saving })

/* ---------- 通知阈值的示意条 ---------- */

const clampPct = (v: number) => Math.min(100, Math.max(0, Number.isFinite(v) ? v : 0))
const critW = computed(() => clampPct(critPct.value))
const warnW = computed(() => clampPct(warnPct.value))
const warnSegW = computed(() => Math.max(0, warnW.value - critW.value))
const okW = computed(() => Math.max(0, 100 - warnW.value))
const thresholdInverted = computed(() => critPct.value >= warnPct.value)

/* ---------- 网络唤醒 ---------- */

async function addWol() {
  const name = wolName.value.trim()
  const mac = wolMac.value.trim()
  if (!name || !mac) return
  try {
    await wolAdd(name, mac)
    wolName.value = ''
    wolMac.value = ''
    hosts.value = (await wolList())?.hosts ?? []
    toast('已添加主机', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  }
}

async function delWol(h: WolHost) {
  try {
    await wolDelete(h.id)
    hosts.value = (await wolList())?.hosts ?? []
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

async function wake(h: WolHost) {
  try {
    await wolSend(h.mac)
    toast(`已发送唤醒包到 ${h.name}`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '唤醒失败', 'err')
  }
}

/* ---------- 维护动作(按归属分到各自的视图) ---------- */

const maintBusy = ref<Record<string, boolean>>({})

interface MaintAction {
  key: string
  /** 归属视图:动作放在它影响的那项设置旁边,而不是堆进一个「维护」页 */
  where: 'index' | 'trash' | 'devices'
  title: string
  desc: string
  action: string
  icon: string
  danger?: boolean
  run: () => void
}

const MAINT: MaintAction[] = [
  {
    key: 'cleanup',
    where: 'trash',
    title: '立即清理',
    desc: '按保留天数清理回收站、淘汰超限的转码缓存、清理过期保险箱会话',
    action: '执行',
    icon: 'trash',
    danger: true,
    run: () => void runMaint('cleanup', () => maintenanceCleanup().then(() => undefined), '维护清理已完成'),
  },
  {
    key: 'index',
    where: 'index',
    title: '刷新索引',
    desc: '登记一次全量索引刷新任务,完成后搜索与统计同步更新',
    action: '刷新',
    icon: 'refresh',
    run: () => void runMaint('index', () => indexRefresh().then(() => undefined), '已提交索引刷新任务'),
  },
  {
    key: 'patrol-quick',
    where: 'index',
    title: '快速巡检',
    desc: '检查存储库目录结构、索引对账与权限异常,约 1 分钟',
    action: '巡检',
    icon: 'shield',
    run: () => void runMaint('patrol-quick', () => patrolStart('quick').then(() => undefined), '已启动快速巡检'),
  },
  {
    key: 'patrol-deep',
    where: 'index',
    title: '深度巡检',
    desc: '逐个存储库校验文件可见性与索引一致性,耗时较长,建议空闲时执行',
    action: '巡检',
    icon: 'shield',
    run: () => void runMaint('patrol-deep', () => patrolStart('deep').then(() => undefined), '已启动深度巡检'),
  },
  {
    key: 'dup',
    where: 'index',
    title: '重复文件扫描',
    desc: '按内容哈希找出重复文件并给出可释放空间,结果在「存储空间 · 重复文件」查看',
    action: '扫描',
    icon: 'copy',
    run: () => void runMaint('dup', () => dupScan().then(() => undefined), '已启动重复文件扫描'),
  },
  {
    key: 'devices',
    where: 'devices',
    title: '清理设备记录',
    desc: '清空已记住的手机配对与设备列表,不影响账号与媒体文件',
    action: '清理',
    icon: 'smartphone',
    danger: true,
    run: async () => {
      if (!await askConfirm('确定清空记住的设备记录?已配对的手机需要重新扫码。')) return
      void runMaint('devices', () => devicesClear().then(() => undefined), '设备记录已清空')
    },
  },
]

const maintIn = (where: MaintAction['where']) => MAINT.filter((m) => m.where === where)

async function runMaint(key: string, fn: () => Promise<unknown>, okMsg: string) {
  if (maintBusy.value[key]) return
  maintBusy.value = { ...maintBusy.value, [key]: true }
  try {
    await fn()
    toast(okMsg, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  } finally {
    maintBusy.value = { ...maintBusy.value, [key]: false }
  }
}

/* ---------- 对话空间 ---------- */

/** 打开落盘目录选择器：与对话空间页共用同一套后端浏览接口。 */
async function openSpaceDropPicker() {
  spaceDropPickerOpen.value = true
  await browseSpaceDropDir('')
}

async function browseSpaceDropDir(path: string) {
  spaceDropLoading.value = true
  try {
    const r = await listSpaceDropDirs(path)
    spaceDropBrowsePath.value = r.path || ''
    spaceDropDirs.value = r.dirs ?? []
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取落盘目录失败', 'err')
    spaceDropDirs.value = []
  } finally {
    spaceDropLoading.value = false
  }
}

/** 保存账号级落盘目录，并清掉各会话的本地覆盖，避免设置页与对话空间页显示不一致。 */
async function saveSpaceDropDir(dir: string) {
  if (spaceDropSaving.value) return
  spaceDropSaving.value = true
  try {
    const r = await setSpaceDropDir(dir.trim() || spaceDropDirDefault.value)
    spaceDropDir.value = r.dir
    clearConvDropDirs()
    spaceDropPickerOpen.value = false
    toast('附件落盘目录已更新', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存落盘目录失败', 'err')
  } finally {
    spaceDropSaving.value = false
  }
}

function toggleSpaceSystem(): void {
  spaceShowSystem.value = !spaceShowSystem.value
  savePrefs({ showSystem: spaceShowSystem.value })
}

function resetSpacePrefs(): void {
  resetSpaceLocalState()
  spaceShowSystem.value = true
  toast('已重置本机对话空间偏好、归档与落盘覆盖', 'ok')
}

async function cleanupConversation() {
  if (spaceCleaning.value) return
  if (!await askConfirm('永久删除当前账号的全部对话消息和附件?此操作不进入回收站,且无法撤销。')) return
  spaceCleaning.value = true
  try {
    const result = await cleanupSpace(true)
    spaceState.value = result.status
    app.spaceUnread = result.status.unread
    toast(`已删除 ${result.deletedMessages} 条消息,释放 ${fmtSize(result.freedBytes)}`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '清理对话空间失败', 'err')
  } finally {
    spaceCleaning.value = false
  }
}

function setSize(s: UiSize) {
  ui.setSize(s)
}

function fmtTime(ts: number): string {
  if (!ts) return '—'
  return fmtDateTime(ts)
}

/** 把版本 / 平台 / 目录拼成一段可粘贴的文本,反馈缺陷时直接附上。 */
/** 保险箱可能有多根(主根 + 各存储库的 .linNasVault),诊断信息里逐个列出。 */
const vaultDirsText = computed(() => {
  const roots = info.value?.vaultRoots
  if (!roots?.length) return ''
  return roots.map(r => `${r.id ? r.name : '默认保险箱'}:${r.dir}`).join(' / ')
})

const diagnostics = computed(() => {  const s = info.value
  if (!s) return ''
  return [
    `LinNasPro ${s.version}`,
    `平台 ${s.goos}/${s.goarch}`,
    `端口 ${s.port}`,
    `数据目录 ${s.dataDir}`,
    `保险箱目录 ${vaultDirsText.value || s.vaultDir}`,
    `ffmpeg ${s.ffmpeg ? '可用' : '未安装'}`,
    `多用户 ${s.multiUser ? `是(${s.userCount})` : '否'}`,
  ].join('\n')
})

async function copyDiagnostics() {
  if (!diagnostics.value) return
  try {
    await navigator.clipboard.writeText(diagnostics.value)
    toast('诊断信息已复制', 'ok')
  } catch {
    toast('复制失败,请手动选择文本', 'err')
  }
}

/* ---------- 备份 ---------- */

async function refreshBackupStatus() {
  try {
    backupState.value = await getBackupStatus()
    backupRunning.value = backupState.value.running
    // 存储备份是长任务:登记到任务中心汇总展示(启停仍在本页)。
    if (backupRunning.value) {
      localTasks.upsert({ id: 'backup', kind: 'backup', title: '存储备份', detail: backupState.value.target || '' })
    } else {
      localTasks.remove('backup')
    }
  } catch {
    // 轮询失败时保留上次状态，下一次继续尝试。
  }
}

function stopBackupPoll() {
  if (backupPoll !== null) {
    window.clearInterval(backupPoll)
    backupPoll = null
  }
}

function startBackupPoll() {
  stopBackupPoll()
  let ticks = 0
  backupPoll = window.setInterval(async () => {
    if (document.hidden) return // 页面切走时暂停备份进度轮询,回来由 visibilitychange 补一次
    ticks++
    await refreshBackupStatus()
    if (!backupRunning.value || ticks > 300) stopBackupPoll()
  }, 2000)
}

async function backupNow() {
  if (backupRunning.value) return
  try {
    await runBackup()
    backupRunning.value = true
    toast('已开始备份，完成后可在本页查看结果', 'ok')
    startBackupPoll()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动备份失败', 'err')
  }
}

async function verifyLatest() {
  if (backupVerifying.value) return
  backupVerifying.value = true
  verifyReport.value = null
  try {
    const report = await verifyBackup()
    verifyReport.value = report
    toast(report.ok ? `校验通过:${report.files} 个文件` : '校验发现问题，请查看明细', report.ok ? 'ok' : 'err')
  } catch (e) {
    toast(e instanceof Error ? e.message : '校验失败', 'err')
  } finally {
    backupVerifying.value = false
  }
}

function clearPassword() {
  clearBackupPassword.value = true
  backupPassword.value = ''
}

onUnmounted(() => {
  stopBackupPoll()
  // 关窗后没人再轮询,残留登记会变成永远「进行中」的假任务。
  localTasks.remove('backup')
})
</script>

<template>
  <div class="set__panel" :key="view">
    <!-- 基础信息 -->
    <div v-if="view === 'general'" class="set__form">
      <SettingsSection id="set-general" title="服务器名称" desc="显示在标题栏、品牌区与扫码说明里;改名后各端刷新即可看到。">
        <LnField label="服务器名称" hint="例如「客厅的 NAS」">
          <LnInput v-model="serverName" placeholder="例如:林知雨的NAS" />
        </LnField>
        <div class="set__preview">
          <span class="set__preview-dot" />
          <span class="set__preview-nm">{{ serverName.trim() || 'LinNasPro' }}</span>
          <span class="set__preview-tag">标题栏预览</span>
        </div>
      </SettingsSection>
    </div>

    <!-- 外观 -->
    <div v-if="view === 'appearance'" class="set__form">
      <SettingsSection
        id="set-appearance"
        title="主题"
        desc="与 Android 客户端同源(design/tokens.json → tokens.css / colors.xml);切换即时生效,只影响本机浏览器。"
      >
        <div v-for="grp in THEME_GROUPS" :key="grp.label" class="set__theme-group">
          <p class="set__sub">{{ grp.label }}</p>
          <div class="set__themes">
            <button
              v-for="t in grp.items"
              :key="t.id"
              type="button"
              class="set__theme"
              :class="{ 'set__theme--on': ui.choice === t.id }"
              :aria-pressed="ui.choice === t.id"
              @click="ui.setChoice(t.id)"
            >
              <span class="set__theme-sw" :style="{ background: `linear-gradient(120deg, ${t.swatch}, ${t.accent})` }" />
              <span class="set__theme-nm">{{ t.label }}</span>
              <LnIcon v-if="ui.choice === t.id" name="check" :size="14" class="set__theme-ck" />
            </button>
          </div>
        </div>
        <div class="set__theme-sys">
          <span>跟随系统(深色自动切墨蓝 / 浅色自动切云白)</span>
          <button
            type="button"
            class="set__seg-btn"
            :class="{ 'set__seg-btn--on': ui.choice === 'system' }"
            @click="ui.setChoice('system')"
          >{{ ui.choice === 'system' ? '已启用' : '启用' }}</button>
        </div>
      </SettingsSection>

      <SettingsSection id="set-appearance-size" title="界面大小" desc="同时作用于字号、按钮与间距;只影响本机浏览器,不影响其他设备。">
        <div class="set__seg">
          <button
            v-for="s in SIZE_META"
            :key="s.id"
            type="button"
            class="set__seg-btn"
            :class="{ 'set__seg-btn--on': ui.size === s.id }"
            :aria-pressed="ui.size === s.id"
            @click="setSize(s.id)"
          >
            {{ s.label }}
          </button>
        </div>
        <p class="set__note">觉得字小就选「大」,控件与行高会一起放大,不用调浏览器缩放。</p>
      </SettingsSection>
    </div>

    <!-- 账号与安全 -->
    <div v-if="view === 'security'" class="set__form">
      <SettingsSection id="set-security" title="访问口令" desc="口令留空表示不修改;修改后旧口令立即失效。">
        <LnField v-if="!info?.multiUser" label="访问口令" hint="留空保持不变;修改后旧口令立即失效">
          <LnInput v-model="token" type="password" placeholder="不修改则留空" />
        </LnField>
        <div v-else class="set__kv">
          <span>口令管理</span>
          <span>已启用多用户,请在「用户与权限」里管理各账号</span>
        </div>
        <div class="set__kv">
          <span>当前状态</span>
          <span :class="{ 'set__bad': !info?.tokenSet && !info?.multiUser }">
            {{ info?.tokenSet ? '已设置口令' : '未设置(局域网内可直接访问)' }}
          </span>
        </div>
        <!-- 全局口令有 90 天硬上限(N-08):到期后服务端不再接受这把口令,
             管理员必须重新设一次。把「什么时候设的 / 什么时候到期」摆出来,
             别等被 401 了才知道有这回事。 -->
        <div v-if="info?.tokenSet && !info?.multiUser" class="set__kv">
          <span>口令签发时间</span>
          <span>{{ info.tokenSetAt ? fmtDateTime(info.tokenSetAt) : '未知(升级前设置,建议重新设置一次)' }}</span>
        </div>
        <div v-if="info?.tokenSet && !info?.multiUser && info.tokenExpiresAt" class="set__kv">
          <span>口令有效期至</span>
          <span :class="{ 'set__bad': info.tokenExpired }">
            {{ fmtDateTime(info.tokenExpiresAt) }}{{ info.tokenExpired ? '（已过期,请重新设置）' : '' }}
          </span>
        </div>
      </SettingsSection>

      <SettingsSection id="set-security-idle" title="闲置锁定" desc="超过该时长没有操作时需要重新登录;填 0 表示不自动锁定。">
        <div class="set__grid set__grid--num">
          <LnField label="闲置锁定(分钟)"><LnInput v-model.number="idleLock" /></LnField>
        </div>
      </SettingsSection>
    </div>

    <!-- 存储库与索引 -->
    <div v-if="view === 'index'" class="set__form">
      <SettingsSection id="set-libs" title="存储库与隐藏规则" desc="每个存储库一张卡:完全隐藏的路径既不显示也不索引;仅媒体库隐藏的路径仍可搜索、只是不进媒体库。改动保存后立即生效。">
        <LibRules />
      </SettingsSection>

      <SettingsSection id="set-index" title="索引对账" desc="服务端每隔该间隔核对一次索引与实际文件;调大更省 CPU,调小发现漏索引更快。">
        <div class="set__grid set__grid--num">
          <LnField label="索引对账间隔(秒)"><LnInput v-model.number="refreshSec" /></LnField>
        </div>
        <div class="set__kv">
          <span>已索引文件</span>
          <span>{{ info?.index?.fileCount == null ? '—' : `${fmtInt(info.index.fileCount)} 个` }}</span>
        </div>
      </SettingsSection>

      <SettingsSection id="set-index-actions" title="索引维护" desc="动作点下即执行,不需要保存设置;耗时任务会登记到任务中心。">
        <div class="set__maint">
          <div v-for="m in maintIn('index')" :key="m.key" class="set__maint-row">
            <div class="set__maint-main">
              <span class="set__maint-t">{{ m.title }}</span>
              <span class="set__maint-d">{{ m.desc }}</span>
            </div>
            <LnBtn
              :variant="m.danger ? 'danger' : 'tonal'"
              size="sm"
              :icon="m.icon"
              :loading="!!maintBusy[m.key]"
              :data-testid="`maint-${m.key}`"
              @click="m.run"
            >
              {{ m.action }}
            </LnBtn>
          </div>
        </div>
      </SettingsSection>
    </div>

    <!-- 回收站与清理 -->
    <div v-if="view === 'trash'" class="set__form">
      <SettingsSection id="set-trash" title="回收站保留" desc="超过保留天数的回收站内容会被后台清理;删除的文件在此之前都能恢复。容量上限按「最旧优先」淘汰,最新一项始终保留;填 0 表示不限制。">
        <div class="set__grid set__grid--num">
          <LnField label="回收站保留(天)"><LnInput v-model.number="trashDays" /></LnField>
          <LnField label="容量上限(MB)"><LnInput v-model.number="trashMaxMB" /></LnField>
        </div>
        <p class="set__note">
          当前回收站占用 <strong>{{ fmtSize(info?.trashUsedBytes ?? 0) }}</strong>
          <template v-if="trashMaxMB > 0">／上限 {{ fmtSize(trashMaxMB * 1024 * 1024) }}</template>
          <template v-else>（未设上限）</template>
        </p>
      </SettingsSection>

      <SettingsSection id="set-trash-actions" title="清理动作" desc="只清理由系统产生或已过保留期的数据;执行前会先弹确认框。" danger>
        <div class="set__maint">
          <div v-for="m in maintIn('trash')" :key="m.key" class="set__maint-row">
            <div class="set__maint-main">
              <span class="set__maint-t">{{ m.title }}</span>
              <span class="set__maint-d">{{ m.desc }}</span>
            </div>
            <LnBtn
              :variant="m.danger ? 'danger' : 'tonal'"
              size="sm"
              :icon="m.icon"
              :loading="!!maintBusy[m.key]"
              :data-testid="`maint-${m.key}`"
              @click="m.run"
            >
              {{ m.action }}
            </LnBtn>
          </div>
        </div>
      </SettingsSection>
    </div>

    <!-- 缩略图与转码 -->
    <div v-if="view === 'transcode'" class="set__form">
      <SettingsSection id="set-transcode" title="转码缓存" desc="转码缓存超出上限时按最久未用淘汰;删掉不影响原文件。">
        <div class="set__grid set__grid--num">
          <LnField label="转码缓存上限(MB)"><LnInput v-model.number="cacheMB" /></LnField>
        </div>
        <div class="set__kv">
          <span>ffmpeg</span>
          <span :class="{ 'set__bad': !info?.ffmpeg }">
            {{ info?.ffmpeg ? '可用(老格式可实时转码)' : '未安装(老格式无法转码)' }}
          </span>
        </div>
      </SettingsSection>
    </div>

    <!-- 传输与限速 -->
    <div v-if="view === 'transfer'" class="set__form">
      <SettingsSection
        id="set-transfer"
        title="传输并发与限速"
        desc="服务端全局设置,Web 与 Android 改的是同一份;改完立即生效、不用重启。带宽是 NAS 的物理资源,在这里限才管得住所有客户端。"
      >
        <div class="set__grid set__grid--num">
          <LnField label="同时上传数" hint="1–16,默认 3">
            <LnInput v-model.number="maxUploads" :disabled="!auth.isAdmin" data-testid="max-uploads" />
          </LnField>
          <LnField label="同时下载数" hint="1–16,默认 3">
            <LnInput v-model.number="maxDownloads" :disabled="!auth.isAdmin" data-testid="max-downloads" />
          </LnField>
          <LnField label="上传限速(KB/s)" hint="0 = 不限速">
            <LnInput v-model.number="uploadLimitKBps" :disabled="!auth.isAdmin" data-testid="upload-limit" />
          </LnField>
          <LnField label="下载限速(KB/s)" hint="0 = 不限速">
            <LnInput v-model.number="downloadLimitKBps" :disabled="!auth.isAdmin" data-testid="download-limit" />
          </LnField>
        </div>
        <label class="set__check">
          <input
            v-model="throttleDuringPlayback"
            type="checkbox"
            role="switch"
            :aria-checked="throttleDuringPlayback"
            :disabled="!auth.isAdmin"
            data-testid="throttle-playback"
          />
          <span>播放视频时自动降速(把上传/下载压到设定值的 30%,未设限速时按 2MB/s 兜底)</span>
        </label>
        <p class="set__note">
          提示:并发越高越吃路由器和机械盘;限速填 0 表示不限制。正在播放/转码的流不受限速影响,只影响同时进行的其它传输。
        </p>
      </SettingsSection>
    </div>

    <!-- 设备与分享 -->
    <div v-if="view === 'devices'" class="set__form">
      <SettingsSection id="set-devices" title="已登记设备" desc="手机扫码配对后会记在这里,用于免密连接与推送。" danger>
        <div class="set__maint">
          <div v-for="m in maintIn('devices')" :key="m.key" class="set__maint-row">
            <div class="set__maint-main">
              <span class="set__maint-t">{{ m.title }}</span>
              <span class="set__maint-d">{{ m.desc }}</span>
            </div>
            <LnBtn
              :variant="m.danger ? 'danger' : 'tonal'"
              size="sm"
              :icon="m.icon"
              :loading="!!maintBusy[m.key]"
              :data-testid="`maint-${m.key}`"
              @click="m.run"
            >
              {{ m.action }}
            </LnBtn>
          </div>
        </div>
      </SettingsSection>
    </div>

    <!-- 网络与唤醒 -->
    <div v-if="view === 'wol'" class="set__form">
      <SettingsSection
        id="set-wol"
        title="Wake-on-LAN 主机"
        desc="记录 MAC 地址后可在局域网内远程开机;需要目标机主板与网卡已开启 WoL,且与本机处于同一广播域。"
      >
        <div class="set__wol">
          <div v-for="h in hosts" :key="h.id" class="set__wol-row">
            <span class="set__wol-name">{{ h.name }}</span>
            <span class="set__wol-mac">{{ h.mac }}</span>
            <LnBtn variant="primary" size="sm" @click="wake(h)">唤醒</LnBtn>
            <LnBtn variant="danger" size="sm" icon="trash" @click="delWol(h)">删除</LnBtn>
          </div>
          <p v-if="hosts.length === 0" class="set__dim">还没有主机记录,在下面添加一台即可。</p>
        </div>
        <div class="set__grid set__grid--add">
          <LnField label="名称"><LnInput v-model="wolName" placeholder="例如:台式机" /></LnField>
          <LnField label="MAC 地址"><LnInput v-model="wolMac" placeholder="aa:bb:cc:dd:ee:ff" @enter="addWol" /></LnField>
          <LnBtn variant="tonal" size="sm" icon="plus" @click="addWol">添加</LnBtn>
        </div>
      </SettingsSection>
    </div>

    <!-- 通知 -->
    <div v-if="view === 'notify'" class="set__form">
      <SettingsSection id="set-notify" title="空间告警" desc="剩余空间低于阈值时,总览与存储空间页会用颜色提示。">
        <div class="set__grid">
          <LnField label="空间告警阈值(%)"><LnInput v-model.number="warnPct" /></LnField>
          <LnField label="空间危急阈值(%)"><LnInput v-model.number="critPct" /></LnField>
        </div>
        <p v-if="thresholdInverted" class="set__bad">危急阈值应小于告警阈值,否则告警来不及先触发。</p>
        <div class="set__bar" role="img" aria-label="剩余空间阈值示意">
          <span class="set__bar-seg set__bar-seg--crit" :style="{ width: `${critW}%` }" />
          <span class="set__bar-seg set__bar-seg--warn" :style="{ width: `${warnSegW}%` }" />
          <span class="set__bar-seg set__bar-seg--ok" :style="{ width: `${okW}%` }" />
        </div>
        <div class="set__bar-legend">
          <span><i class="set__dot set__dot--crit" />危急 &lt; {{ critPct }}%</span>
          <span><i class="set__dot set__dot--warn" />告警 &lt; {{ warnPct }}%</span>
          <span><i class="set__dot set__dot--ok" />正常</span>
        </div>
      </SettingsSection>
    </div>

    <!-- 对话空间 -->
    <div v-if="view === 'space'" class="set__form">
      <SettingsSection id="set-space" title="当前账号占用" desc="只统计当前登录账号的对话数据;附件包含已发送与待发送。">
        <template v-if="spaceState">
          <div class="set__kv"><span>当前账号消息</span><span>{{ fmtInt(spaceState.messageCount) }} 条</span></div>
          <div class="set__kv">
            <span>附件占用 / 配额</span>
            <span>{{ fmtSize(spaceState.attachmentBytes) }} / {{ fmtSize(spaceState.quotaBytes) }}</span>
          </div>
          <div class="set__kv"><span>本机未读</span><span>{{ spaceState.unread }}</span></div>
        </template>
        <p v-else class="set__dim">正在读取当前账号的对话占用…</p>
      </SettingsSection>

      <SettingsSection
        id="set-space-drop"
        title="附件落盘目录与本机偏好"
        desc="落盘目录按账号设置；本机偏好只影响这台设备，不改动服务端消息。"
      >
        <div class="set__kv" data-testid="space-drop-dir-row">
          <span>当前落盘目录</span>
          <span><code>/Storage/{{ spaceDropDir }}/</code></span>
        </div>
        <div class="set__foot">
          <span class="set__dim">发送的图片 / 文件会另存一份到该目录，Windows 资源管理器可见。</span>
          <LnBtn size="sm" variant="tonal" icon="folder" data-testid="space-drop-dir-pick" @click="openSpaceDropPicker">
            选择目录
          </LnBtn>
        </div>
        <div class="set__foot set-space-pref">
          <span class="set__dim">折叠系统 / 撤回提示（本机）</span>
          <span role="button" tabindex="0" class="set-space-toggle" :class="{ on: spaceShowSystem }" :aria-pressed="spaceShowSystem" data-testid="space-system-toggle" @click="toggleSpaceSystem" @keydown.enter.prevent="toggleSpaceSystem">
            <i></i>{{ spaceShowSystem ? '显示' : '折叠' }}
          </span>
        </div>
        <div class="set__foot">
          <span class="set__dim">重置本机偏好、归档与落盘覆盖（不影响服务端消息）</span>
          <LnBtn size="sm" variant="ghost" icon="rotate" data-testid="space-reset-local" @click="resetSpacePrefs">重置本机设置</LnBtn>
        </div>
      </SettingsSection>

      <SettingsSection id="set-space-devices" title="在线互通设备" desc="与对话空间抽屉同源，按设备心跳实时判定在线状态。">
        <div v-if="spaceDevices.length === 0" class="set__dim">正在读取本账号设备…</div>
        <div v-for="d in spaceDevices" :key="d.id" class="set__kv" data-testid="space-device-row">
          <span>
            <i class="set__dot" :class="d.online ? 'set__dot--ok' : 'set__dot--crit'"></i>
            {{ d.name }} <em class="set-space-device-kind">{{ d.platform || '设备' }}</em>
          </span>
          <span>{{ d.online ? '在线' : '离线' }}</span>
        </div>
      </SettingsSection>

      <SettingsSection id="set-space-policy" title="配额与保留期" desc="保留期由服务端后台执行;到期消息与附件一并清理,不会影响其他账号。">
        <div class="set__grid">
          <LnField label="每账号附件配额(MB)" hint="包含已发送和待发送附件">
            <LnInput v-model.number="spaceQuotaMB" :disabled="!auth.isAdmin" />
          </LnField>
          <LnField label="单附件上限(MB)" hint="上传初始化与分块都会校验">
            <LnInput v-model.number="spaceMaxFileMB" :disabled="!auth.isAdmin" />
          </LnField>
          <LnField label="全局单文件上限(MB)" hint="0 = 不限制;对所有账号的普通文件上传生效,上传初始化与落盘复核都会校验">
            <LnInput v-model.number="maxFileMB" :disabled="!auth.isAdmin" data-testid="max-file-mb" />
          </LnField>
          <LnField label="消息保留(天)" hint="0 表示不自动删除">
            <LnInput v-model.number="spaceRetentionDays" :disabled="!auth.isAdmin" />
          </LnField>
        </div>
        <p v-if="!auth.isAdmin" class="set__note">只读账号不能修改配额与上限。</p>
      </SettingsSection>

      <SettingsSection
        id="set-space-danger"
        title="清空当前账号对话"
        desc="会删除当前账号的全部消息与附件,不可恢复;其他账号不受影响。"
        danger
      >
        <div class="set__foot">
          <span class="set__dim">删除前会再确认一次</span>
          <LnBtn
            v-if="!auth.isViewer"
            variant="danger"
            size="sm"
            icon="trash"
            :loading="spaceCleaning"
            data-testid="space-cleanup"
            @click="cleanupConversation"
          >
            清空当前账号对话
          </LnBtn>
          <span v-else class="set__dim">只读账号不能清理对话</span>
        </div>
      </SettingsSection>

      <!-- 落盘目录选择器：与对话空间页同一套接口，支持逐层浏览与直接使用当前目录 -->
      <LnModal
        :model-value="spaceDropPickerOpen"
        title="选择附件落盘目录"
        width="460px"
        @update:model-value="spaceDropPickerOpen = $event"
      >
        <div class="set-space-pick">
          <div class="set-space-pick__nav">
            <span role="button" tabindex="0" class="set-space-pick__crumb" @click="browseSpaceDropDir('')">根目录</span>
            <template v-for="(seg, i) in (spaceDropBrowsePath ? spaceDropBrowsePath.split('/') : [])" :key="seg">
              <span class="set-space-pick__sep">/</span>
              <span role="button" tabindex="0" class="set-space-pick__crumb" @click="browseSpaceDropDir(spaceDropBrowsePath.split('/').slice(0, i + 1).join('/'))">{{ seg }}</span>
            </template>
          </div>
          <div v-if="spaceDropLoading" class="set__dim">正在读取目录…</div>
          <div v-else-if="spaceDropDirs.length === 0" class="set__dim">这里还没有子目录，可直接使用当前目录。</div>
          <div v-else class="set-space-pick__list">
            <div
              v-for="d in spaceDropDirs"
              :key="d.path"
              class="set-space-pick__row"
              :class="{ on: spaceDropDir === d.path }"
              role="button"
              tabindex="0"
              @click="spaceDropDir = d.path"
              @keydown.enter.prevent="spaceDropDir = d.path"
              @dblclick="browseSpaceDropDir(d.path)"
            >
              <LnIcon name="folder" :size="15" />
              <span>{{ d.name }}</span>
              <span v-if="spaceDropDir === d.path" class="set-space-pick__cur">已选</span>
              <span role="button" tabindex="0" class="set-space-pick__go" title="进入子目录" @click.stop="browseSpaceDropDir(d.path)" @keydown.enter.stop.prevent="browseSpaceDropDir(d.path)">
                <LnIcon name="chevron-right" :size="14" />
              </span>
            </div>
          </div>
          <p class="set__note">新建子目录请到「对话空间」输入区的落盘路径选择器里操作，设置页与对话空间共用同一目录配置。</p>
        </div>
        <template #footer>
          <LnBtn variant="ghost" @click="spaceDropPickerOpen = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="spaceDropSaving" data-testid="space-drop-dir-save" @click="saveSpaceDropDir(spaceDropDir)">使用此目录</LnBtn>
        </template>
      </LnModal>
    </div>

    <!-- 异地备份 -->
    <div v-if="view === 'backup'" class="set__form">
      <SettingsSection
        id="set-backup"
        title="定时备份"
        desc="只备份应用状态(配置、索引、用户、分享、日志);媒体与保险箱实际文件需另行备份。"
      >
        <label class="set__check">
          <input
            v-model="backupEnabled"
            type="checkbox"
            role="switch"
            :aria-checked="backupEnabled"
            :disabled="!auth.isAdmin"
            data-testid="backup-enabled"
          />
          <span>启用定时自动备份</span>
        </label>
        <LnField label="备份目标目录" hint="本机绝对路径或 UNC 共享,建议放在与数据盘不同的物理磁盘">
          <LnInput v-model="backupTarget" :disabled="!auth.isAdmin" placeholder="D:\LinNasPro-backups" />
        </LnField>
        <div class="set__grid">
          <LnField label="间隔(小时)" hint="1–168">
            <LnInput v-model.number="backupIntervalHours" :disabled="!auth.isAdmin" />
          </LnField>
          <LnField label="保留份数" hint="1–60,超出后删除最旧归档">
            <LnInput v-model.number="backupKeep" :disabled="!auth.isAdmin" />
          </LnField>
        </div>
        <LnField
          :label="backupState?.hasPassword ? '更换加密口令' : '加密口令(可留空)'"
          hint="AES-256-GCM;留空表示不加密。修改口令不会改变已有归档的加密方式"
        >
          <LnInput v-model="backupPassword" type="password" :disabled="!auth.isAdmin" placeholder="留空保持不变" />
        </LnField>
      </SettingsSection>

      <SettingsSection
        v-if="backupState?.hasPassword && auth.isAdmin"
        id="set-backup-danger"
        title="清除备份口令"
        desc="清除后新归档不再加密(已有归档仍是加密的);忘记口令将无法恢复旧归档。"
        danger
      >
        <div class="set__foot">
          <span class="set__dim">当前归档使用口令加密</span>
          <LnBtn variant="danger" size="sm" data-testid="backup-clear-password" @click="clearPassword">
            清除口令(后续归档不加密)
          </LnBtn>
        </div>
      </SettingsSection>

      <SettingsSection id="set-backup-status" title="最近备份与恢复演练">
        <template v-if="backupState">
          <div class="set__kv">
            <span>最近备份</span>
            <span>
              {{ backupState.lastRun ? `${fmtTime(backupState.lastRun.finishedAt)} · ${backupState.lastRun.ok ? '成功' : '失败'}` : '尚未运行' }}
            </span>
          </div>
          <div v-if="backupState.lastRun && !backupState.lastRun.ok" class="set__kv">
            <span>失败原因</span><span>{{ backupState.lastRun.error }}</span>
          </div>
          <div class="set__kv">
            <span>健康状态</span>
            <span :class="{ 'set__bad': backupState.health === 'failed' || backupState.health === 'stale' || backupState.health === 'unconfigured' }">
              {{ backupHealthLabel }}
            </span>
          </div>
          <div class="set__kv">
            <span>最近成功</span>
            <span>{{ backupState.lastSuccessAt ? fmtTime(backupState.lastSuccessAt) : '尚无成功记录' }}</span>
          </div>
          <div class="set__kv">
            <span>归档 / 占用</span>
            <span>{{ backupState.archiveCount }} 份 / {{ fmtSize(backupState.archiveBytes) }}</span>
          </div>
          <div class="set__kv">
            <span>下次计划</span>
            <span>{{ backupState.nextRunAt ? fmtTime(backupState.nextRunAt) : (backupState.enabled ? '等待首次调度' : '未启用') }}</span>
          </div>
        </template>
        <p v-else class="set__dim">正在读取备份状态…</p>

        <div v-if="verifyReport" class="set__report">
          <div class="set__kv"><span>恢复演练</span><span>{{ verifyReport.ok ? '通过' : '发现问题' }}</span></div>
          <div class="set__kv"><span>归档</span><span>{{ verifyReport.file }}</span></div>
          <div class="set__kv">
            <span>文件 / 大小</span>
            <span>{{ verifyReport.files }} 个 / {{ fmtSize(verifyReport.bytes) }}</span>
          </div>
          <ul v-if="verifyReport.mismatches.length" class="set__mismatch">
            <li v-for="m in verifyReport.mismatches" :key="m">{{ m }}</li>
          </ul>
        </div>

        <div class="set__foot">
          <span class="set__dim">{{ backupRunning ? '备份进行中…' : '恢复演练只解密校验,不覆盖当前数据' }}</span>
          <LnBtn
            v-if="auth.isAdmin"
            variant="tonal"
            size="sm"
            :loading="backupVerifying"
            :disabled="!backupState || backupState.archiveCount === 0"
            @click="verifyLatest"
          >
            恢复演练
          </LnBtn>
          <LnBtn
            v-if="auth.isAdmin"
            variant="primary"
            size="sm"
            :loading="backupRunning"
            :disabled="backupRunning || !backupTarget.trim()"
            @click="backupNow"
          >
            立即备份
          </LnBtn>
        </div>
      </SettingsSection>
    </div>

    <!-- 系统信息 -->
    <div v-if="view === 'system'" class="set__form">
      <SettingsSection id="set-system" title="运行信息" desc="只读信息;排查问题或反馈缺陷时请附上版本与数据目录。">
        <template v-if="info">
          <div class="set__kv"><span>版本</span><span>{{ info.version }}</span></div>
          <div class="set__kv"><span>运行平台</span><span>{{ info.goos }}/{{ info.goarch }}</span></div>
          <div class="set__kv"><span>数据目录</span><span>{{ info.dataDir }}</span></div>
          <div class="set__kv set__kv--stack">
            <span>保险箱目录</span>
            <span class="set__dirs">
              <template v-if="info.vaultRoots?.length">
                <span v-for="r in info.vaultRoots" :key="r.id || 'root'" class="set__dir">
                  <span class="set__dir-name">{{ r.id ? r.name : '默认保险箱' }}</span>
                  <span class="set__dir-path">{{ r.dir }}</span>
                </span>
              </template>
              <span v-else class="set__dir-path">{{ info.vaultDir }}</span>
            </span>
          </div>
          <div class="set__kv"><span>服务端口</span><span>{{ info.port }}</span></div>
          <div class="set__kv"><span>ffmpeg</span><span>{{ info.ffmpeg ? '可用(转码已启用)' : '未安装(老格式无法转码)' }}</span></div>
          <div class="set__kv"><span>索引文件数</span><span>{{ info.index?.fileCount == null ? '—' : fmtInt(info.index.fileCount) }}</span></div>
          <div class="set__kv"><span>多用户模式</span><span>{{ info.multiUser ? `是(${info.userCount} 个用户)` : '否' }}</span></div>
          <div class="set__kv"><span>访问口令</span><span>{{ info.tokenSet ? '已设置' : '未设置(局域网开放)' }}</span></div>
        </template>
        <p v-else class="set__dim">正在读取系统信息…</p>
        <div class="set__foot">
          <span class="set__dim">反馈缺陷时附上这段信息最省事</span>
          <LnBtn variant="tonal" size="sm" icon="copy" :disabled="!info" @click="copyDiagnostics">
            复制诊断信息
          </LnBtn>
        </div>
      </SettingsSection>
    </div>

    <!-- HTTPS/TLS -->
    <div v-else-if="view === 'tls'" class="set__form">
      <SettingsSection id="set-tls" title="HTTPS/TLS 状态" desc="启用 HTTPS 后浏览器与 App 走加密连接;核对指纹可防中间人。">
        <template v-if="tls">
          <div class="set__kv"><span>状态</span>
            <span :class="tls.enabled ? 'set__ok' : 'set__dim'">{{ tls.enabled ? `已启用(${tls.scheme}:// 端口 ${tls.port})` : '未启用(仅 HTTP)' }}</span>
          </div>
          <div class="set__kv"><span>主机</span><span>{{ tls.hosts.join('、') || '—' }}</span></div>
          <div class="set__kv"><span>证书到期</span><span>{{ fmtNotAfter(tls.notAfter) }}</span></div>
          <div class="set__row">
            <div class="set__fp">
              <p class="set__fplabel">证书指纹(SHA-256)</p>
              <code class="set__fpval">{{ tls.fingerprintColon || tls.fingerprint || '—' }}</code>
            </div>
            <LnBtn variant="tonal" size="sm" icon="copy" :disabled="!tls.fingerprintColon" @click="copyTlsFingerprint">复制指纹</LnBtn>
          </div>
          <p class="set__hint">App 首次连接 HTTPS 时会提示核对指纹;把上面这段指镜像给 App 端即可人工比对,确认证书没有被中间人替换。</p>
        </template>
        <p v-else class="set__dim">正在读取 HTTPS/TLS 状态…</p>
        <div class="set__foot">
          <span class="set__dim">指纹用于 App 端 TOFU 证书校验</span>
          <LnBtn variant="tonal" size="sm" :loading="tlsLoading" @click="loadTls">刷新</LnBtn>
        </div>

        <!-- 证书信任引导:浏览器不认自签证书时会直接拦页面,这里给出下载 + 导入信任库的路径 -->
        <div class="set__trust">
          <p class="set__sub">证书信任引导</p>
          <p class="set__hint">
            HTTPS 已启用,但浏览器不信任自签证书时会拦截页面并提示「不安全」。
            在这里下载证书并导入本机信任库,浏览器才会正常放行。
          </p>
          <div class="set__row">
            <LnBtn variant="tonal" size="sm" icon="download" @click="downloadTlsCert">下载证书</LnBtn>
            <LnBtn
              v-if="auth.isAdmin"
              variant="primary"
              size="sm"
              icon="shield"
              :loading="tlsTrustBusy"
              @click="trustTlsCert"
            >
              信任到本机
            </LnBtn>
            <span v-else class="set__dim">需要在本机安装证书,请联系管理员在服务器电脑上操作</span>
          </div>
          <p v-if="tlsTrust?.ok" class="set__ok">
            已把证书装进本机信任库{{ tlsTrust.store ? `(${tlsTrust.store})` : '' }};如浏览器仍拦截,请重启浏览器。
          </p>
          <p v-else-if="tlsTrustError" class="set__bad">{{ tlsTrustError }}</p>
          <p v-else-if="tlsTrust && !tlsTrust.ok && !tlsTrust.supported" class="set__hint">
            {{ tlsTrust.message || '该平台无法自动安装证书,请按下面步骤手动操作。' }}
          </p>
          <ol v-if="tlsTrustSteps.length" class="set__steps">
            <li v-for="(step, i) in tlsTrustSteps" :key="i">{{ step }}</li>
          </ol>
        </div>
      </SettingsSection>
    </div>

    <!-- 用户管理 -->
    <div v-if="view === 'users'" class="set__users">
      <UsersPanel />
    </div>
  </div>
</template>

<style scoped>
.set__panel { display: flex; flex-direction: column; gap: var(--sp-4); }

/* ---------- HTTPS/TLS ---------- */
.set__row { display: flex; align-items: center; gap: var(--sp-3); }
.set__fp { flex: 1; min-width: 0; }
.set__fplabel { margin: 0 0 4px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.set__fpval {
  display: block; padding: 8px 10px; border-radius: var(--radius-sm);
  background: var(--l-surface-high); font-family: ui-monospace, Consolas, monospace;
  font-size: var(--fs-xs); word-break: break-all; color: var(--l-text);
}
.set__ok { color: var(--l-success); font-weight: 600; }
.set__hint { margin: 8px 0 0; font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.6; }

/* ---------- 主题 ---------- */
.set__theme-group + .set__theme-group { margin-top: var(--sp-3); }
.set__sub {
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--l-text-dim);
}
.set__themes {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: var(--sp-2);
}
.set__theme {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.set__theme:hover { border-color: var(--l-primary); transform: translateY(-1px); }
.set__theme--on {
  border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
}
.set__theme-sw {
  display: block;
  height: 34px;
  border-radius: var(--radius-sm);
}
.set__theme-nm { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); }
.set__theme-ck { position: absolute; top: 8px; right: 8px; color: var(--l-primary); }
.set__theme-sys {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-top: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.set__theme-sys .set__seg-btn { padding: 4px 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); font-size: var(--fs-caption); cursor: pointer; }
.set__theme-sys .set__seg-btn--on { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); }

/* ---------- 基础信息预览 ---------- */
.set__preview {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) dashed var(--l-outline);
  background: var(--l-surface-high);
}
.set__preview-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--l-primary); flex: none; }
.set__preview-nm {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.set__preview-tag { margin-left: auto; flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }

/* ---------- 阈值示意条 ---------- */
.set__bar {
  display: flex;
  height: 10px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-ink);
}
.set__bar-seg { display: block; height: 100%; transition: width var(--dur) var(--ease); }
.set__bar-seg--crit { background: var(--l-danger, #e5534b); }
.set__bar-seg--warn { background: #d99a2b; background: color-mix(in srgb, var(--l-danger, #e5534b) 45%, var(--l-success, #2ea36b)); }
.set__bar-seg--ok { background: var(--l-success, #2ea36b); }
.set__bar-legend {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.set__bar-legend > span { display: inline-flex; align-items: center; gap: 5px; }
.set__dot { width: 8px; height: 8px; border-radius: 2px; flex: none; }
.set__dot--crit { background: var(--l-danger, #e5534b); }
.set__dot--warn { background: #d99a2b; background: color-mix(in srgb, var(--l-danger, #e5534b) 45%, var(--l-success, #2ea36b)); }
.set__dot--ok { background: var(--l-success, #2ea36b); }

/* ---------- 维护动作 ---------- */
.set__maint { display: flex; flex-direction: column; gap: var(--sp-2); }
.set__maint-row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  transition: background var(--dur-fast) var(--ease);
}
.set__maint-row:hover { background: var(--l-surface-high); }
.set__maint-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.set__maint-t { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.set__maint-d { font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.55; }

/* ---------- 通用表单 ---------- */
.set__form { display: flex; flex-direction: column; gap: var(--sp-4); }
.set__seg {
  display: flex;
  padding: 3px;
  gap: 2px;
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  border: var(--stroke) solid var(--l-outline);
  align-self: flex-start;
}
.set__seg-btn {
  min-width: 64px;
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  cursor: pointer;
  transition: background var(--dur) var(--ease), color var(--dur) var(--ease);
}
.set__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.set__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--sp-3);
  align-items: end;
}
.set__grid--add { grid-template-columns: 1fr 1.2fr auto; }
/* 单个数字字段不该被拉成一整行 —— 输入框比内容长太多会显得空 */
.set__grid--num { grid-template-columns: minmax(0, 220px); }
.set__foot { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; }
.set__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
/* 对话空间设置：落盘目录 / 在线设备 / 本机偏好 */
.set-space-pref { margin-top: var(--sp-1); }
.set-space-toggle { display: inline-flex; align-items: center; gap: 5px; padding: 2px 9px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); color: var(--l-text-dim); font-size: var(--fs-caption); cursor: pointer; }
.set-space-toggle i { width: 7px; height: 7px; border-radius: 50%; background: var(--l-outline); }
.set-space-toggle.on { color: var(--l-success); border-color: var(--l-success); }
.set-space-toggle.on i { background: var(--l-success); }
.set-space-device-kind { font-style: normal; color: var(--l-text-dim); margin-left: 4px; }
.set-space-pick { display: flex; flex-direction: column; gap: var(--sp-2); }
.set-space-pick__nav { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; font-size: var(--fs-xs); color: var(--l-text-dim); }
.set-space-pick__crumb { cursor: pointer; color: var(--l-primary); }
.set-space-pick__sep { color: var(--l-text-dim); }
.set-space-pick__list { display: flex; flex-direction: column; gap: 3px; max-height: 260px; overflow-y: auto; }
.set-space-pick__row { display: flex; align-items: center; gap: 8px; padding: 7px 9px; border-radius: var(--radius-md); border: var(--stroke) solid transparent; color: var(--l-text); font-size: var(--fs-sm); cursor: pointer; }
.set-space-pick__row:hover { background: var(--l-surface-high); }
.set-space-pick__row.on { border-color: var(--l-primary); background: var(--l-surface-high); }
.set-space-pick__cur { margin-left: auto; font-size: var(--fs-caption); color: var(--l-primary); }
.set-space-pick__go { display: inline-grid; place-items: center; padding: 2px; border-radius: var(--radius-xs); color: var(--l-text-dim); cursor: pointer; }
.set-space-pick__go:hover { color: var(--l-primary); background: var(--l-surface); }
.set__note { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.55; }
/* 字段行:标签 13.5px/500 + 右侧值,行距 14px,相邻行用极细描边分隔 */
.set__kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: 7px 0;
  font-size: var(--fs-sm);
  line-height: 1.5;
}
.set__kv + .set__kv {
  border-top: var(--stroke) solid var(--l-outline);
  border-top: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
}
.set__kv > span:first-child {
  flex: none;
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--l-text-dim);
}
.set__kv > span:last-child { text-align: right; word-break: break-all; }
/* 值是多行列表时(如保险箱多根目录)顶部对齐,名称与路径分两行显示 */
.set__kv--stack { align-items: flex-start; }
.set__dirs { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.set__dir { display: flex; flex-direction: column; align-items: flex-end; }
.set__dir-name { font-size: var(--fs-caption); color: var(--l-text-dim); }
.set__dir-path { font-family: monospace); font-size: var(--fs-caption); }

.set__wol { display: flex; flex-direction: column; gap: var(--sp-2); }
.set__wol-row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.set__wol-name { flex: 1; min-width: 0; font-size: var(--fs-sm); }
.set__wol-mac { font-size: var(--fs-caption); color: var(--l-text-dim); font-family: monospace; }
/* 用户管理是唯一没套 SettingsSection 的视图,补上和其他分节一致的卡片底色与描边,
 * 否则列表行直接浮在页面白底上,看起来像"忘了做背景"。 */
.set__users {
  min-height: 300px;
  padding: var(--sp-5);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  scroll-margin-top: calc(var(--header-h) + var(--sp-4));
}

.set__check {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--touch-target);
  font-size: var(--fs-sm);
  flex-wrap: wrap;
  cursor: pointer;
}
.set__check input:not([role='switch']) { width: 18px; height: 18px; accent-color: var(--l-primary); }
/* 开关:自绘轨道 + 圆点滑块,选中态用主色,过渡 150ms */
.set__check input[role='switch'] {
  appearance: none;
  -webkit-appearance: none;
  position: relative;
  width: 38px;
  height: 21px;
  flex: none;
  margin: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.set__check input[role='switch']::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  background: var(--l-text-dim);
  box-shadow: var(--sh-ink-2);
  transition: transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.set__check input[role='switch']:checked {
  background: var(--l-primary);
  border-color: var(--l-primary);
}
.set__check input[role='switch']:checked::after {
  background: var(--l-on-primary);
  transform: translateX(17px);
}
.set__check input[role='switch']:disabled { opacity: 0.45; cursor: not-allowed; }
.set__report {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.set__bad { color: var(--l-danger, #e5534b); }
.set__mismatch {
  margin: 0;
  padding-left: var(--sp-4);
  font-size: var(--fs-caption);
  color: var(--l-danger, #e5534b);
  word-break: break-all;
}

/* ---------- 统一字段行:标签 + 说明(灰 12px)+ 控件 ---------- */
.set__panel :deep(.ln-field) {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 6px 0;
}
/* 只有上下叠放的字段之间才加分隔线;网格里的并排字段不加 */
.set__panel :deep(.set__sec-body > .ln-field + .ln-field) {
  border-top: var(--stroke) solid var(--l-outline);
  border-top: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
}
.set__panel :deep(.ln-field__label) {
  order: 0;
  font-size: var(--fs-sm);
  font-weight: 500;
  letter-spacing: 0.005em;
  color: var(--l-text);
}
.set__panel :deep(.ln-field__hint) {
  order: 1;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.5;
}
.set__panel :deep(.ln-field > :not(.ln-field__label):not(.ln-field__hint)) {
  order: 2;
  margin-top: 2px;
}
/* 设置页输入控件统一 --icon-hit-sm 高 / 10px 圆角,聚焦用主色描边 + 3px 光环 */
.set__panel :deep(.ln-input__el) {
  min-height: var(--icon-hit-sm);
  padding-top: 0;
  padding-bottom: 0;
  border-radius: var(--radius-sm);
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.set__panel :deep(.ln-input__el:focus) {
  box-shadow: var(--sh-ring-primary);
}

@media (max-width: 900px) {
  .set__themes { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .set__grid--add { grid-template-columns: minmax(0, 1fr); }
  .set__maint-row { flex-wrap: wrap; }
}

/* ---------- 证书信任引导 ---------- */
.set__trust {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding-top: var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
}
.set__trust .set__sub { margin: 0; }
.set__steps {
  margin: 0;
  padding-left: var(--sp-4);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.7;
}
.set__steps li + li { margin-top: 2px; }
</style>
