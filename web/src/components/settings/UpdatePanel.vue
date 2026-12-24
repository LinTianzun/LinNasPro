<script setup lang="ts">
// 系统信息 → 检查更新：本机 release 优先，GitHub Release 兜底；支持抢先通道、断点续传/暂停恢复、
// SHA-256 校验、一键应用并重启、回滚上一版本、清理旧更新包与仓库权限引导。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import SettingsSection from './SettingsSection.vue'
import { askConfirm } from '@/lib/confirm'
import { lsGet, lsSet } from '@/lib/safeStorage'
import { useUpdateStore, type UpdateHistoryAction } from '@/stores/update'
import { fmtSize } from '@/lib/format'
import {
  applyServerUpdate,
  cleanupServerReleases,
  health,
  pickUpdateFileSink,
  rollbackServerUpdate,
  ServerUpdateDownloadSession,
  serverUpdate,
  type ServerUpdateInfo,
  type UpdateFileSink,
} from '@/api/modules/system'

const BETA_KEY = 'linnas_update_beta'
const updateStore = useUpdateStore()

const info = ref<ServerUpdateInfo | null>(null)
const loading = ref(false)
const checking = ref(false)
const checkingHint = ref(false)
const beta = ref(lsGet(BETA_KEY) === '1')
const error = ref('')
const notice = ref('')
const downloading = ref(false)
const paused = ref(false)
const applying = ref(false)
const rollingBack = ref(false)
const cleaning = ref(false)
const restarting = ref(false)
const loaded = ref(0)
const total = ref(0)
const downloadedName = ref('')
let session: ServerUpdateDownloadSession | null = null
let alive = true
// 首次进入静默检查（可命中服务端缓存）；只有手动点「检查更新」才强制刷新 GitHub 缓存。
let firstLoad = true
let restartTimer: number | null = null

const channel = computed<'stable' | 'beta'>(() => (beta.value ? 'beta' : 'stable'))

const sourceLabel = computed(() => {
  switch (info.value?.source) {
    case 'local':
      return '本机 release 目录'
    case 'github':
      return 'GitHub Release'
    case 'none':
      return '未发现更新源'
    default:
      return '—'
  }
})

const sourceTone = computed(() => {
  if (info.value?.source === 'local') return 'local'
  if (info.value?.source === 'github') return 'github'
  return 'none'
})

const headline = computed(() => {
  if (!info.value) return checking.value || loading.value ? '正在检查更新…' : '尚未检查更新'
  if (info.value.hasUpdate) {
    return `发现新版本 v${info.value.latestVersion}${info.value.channel === 'beta' ? '（抢先通道）' : ''}`
  }
  if (info.value.source === 'none' && info.value.message) return '暂时无法检测远程更新'
  return '当前已是最新版本'
})

const subline = computed(() => {
  const v = info.value
  if (!v) {
    return checkingHint.value
      ? '正在比对本地 release 与 GitHub 最新 Release…'
      : '优先读取本机 release 目录，本机没有可用更新时再检测 GitHub。'
  }
  if (v.hasUpdate && v.source === 'local') {
    return '本机已存在更新包，直接走局域网下载，无需访问外网。'
  }
  if (v.hasUpdate && v.source === 'github') {
    return `本机未发现更新包，已从 GitHub 检测到 v${v.latestVersion}。`
  }
  if (v.source === 'none') return '可以稍后重试，或检查服务端外网连接与 GitHub 仓库权限。'
  return `已同步 ${sourceLabel.value} 的版本信息。`
})

const pct = computed(() => {
  if (total.value <= 0) return 0
  return Math.min(100, Math.round((loaded.value / total.value) * 100))
})

const progressText = computed(() => {
  const prefix = paused.value ? '已暂停 · ' : ''
  if (total.value > 0) {
    return `${prefix}${fmtSize(loaded.value)} / ${fmtSize(total.value)}（${pct.value}%）`
  }
  return loaded.value > 0 ? `${prefix}已下载 ${fmtSize(loaded.value)}` : '正在准备下载…'
})

const checkedText = computed(() => {
  const ts = info.value?.checkedAt
  if (!ts) return ''
  const d = new Date(ts * 1000)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `上次检查：${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
})

const signatureLabel = computed(() => {
  switch (info.value?.signatureState) {
    case 'verified':
      return '已验签（Ed25519 签名通过）'
    case 'signed':
      return '已签名（应用时校验签名）'
    case 'missing':
      return '缺少 .sig 签名文件'
    case 'invalid':
      return '签名校验失败'
    case 'unsigned':
      return '未配置发布公钥（SHA-256 校验）'
    default:
      return ''
  }
})

const signatureBad = computed(
  () => info.value?.signatureState === 'missing' || info.value?.signatureState === 'invalid',
)

// 私有仓库 / Token 无权限 / 需要公开仓库时，给出可操作的引导。
const showGuide = computed(() => {
  const v = info.value
  if (!v) return false
  const msg = `${v.message || ''} ${error.value}`.trim()
  if (!msg) return false
  return /Contents|私有仓库|Token|公开仓库|403|Forbidden|无权限|permission/i.test(msg)
})

const repoUrl = computed(() => (info.value?.repo ? `https://github.com/${info.value.repo}/settings` : ''))
const tokenUrl = 'https://github.com/settings/personal-access-tokens'

const restBusy = computed(() => applying.value || rollingBack.value || restarting.value)

const history = computed(() => updateStore.state.history)
const lastResult = computed(() => updateStore.lastUpdateResult.value)

function actionLabel(a: UpdateHistoryAction): string {
  switch (a) {
    case 'check':
      return '检查更新'
    case 'download':
      return '下载更新包'
    case 'apply':
      return '应用更新'
    case 'rollback':
      return '回滚版本'
    case 'cleanup':
      return '清理旧包'
    default:
      return a
  }
}

function fmtWhen(ts: number): string {
  const d = new Date(ts)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function clearHistory() {
  updateStore.clearUpdateHistory()
}

async function check(manual = false) {
  if (loading.value) return
  loading.value = true
  checking.value = true
  checkingHint.value = true
  error.value = ''
  notice.value = ''
  try {
    const res = await serverUpdate(manual || !firstLoad, channel.value)
    if (!alive) return
    info.value = res
    downloadedName.value = ''
    updateStore.setInfo(res)
    if (manual || res.hasUpdate || res.source === 'none') {
      updateStore.recordUpdateHistory({
        action: 'check',
        ok: res.source !== 'none' || !res.message,
        version: res.latestVersion || undefined,
        detail: res.hasUpdate
          ? `发现新版本 v${res.latestVersion}（${sourceLabel.value}）`
          : res.source === 'none'
            ? res.message || '未发现可用更新源'
            : `当前已是最新版本 v${res.currentVersion}`,
      })
    }
  } catch (e) {
    if (!alive) return
    const msg = e instanceof Error && e.message ? e.message : '检查更新失败，请稍后重试'
    error.value = msg
    updateStore.recordUpdateHistory({ action: 'check', ok: false, detail: msg })
  } finally {
    firstLoad = false
    if (alive) {
      loading.value = false
      checking.value = false
      checkingHint.value = false
    }
  }
}

function toggleBeta() {
  if (downloading.value || restBusy.value) return
  beta.value = !beta.value
  lsSet(BETA_KEY, beta.value ? '1' : '0')
  void check(true)
}

function saveBlob(blob: Blob, fileName: string) {
  const href = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = href
  a.download = fileName
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), 15_000)
}

function resetSession(clearProgress = true) {
  session?.cancel()
  session = null
  paused.value = false
  downloading.value = false
  if (clearProgress) {
    loaded.value = 0
    total.value = 0
  }
}

async function runDownload() {
  const v = info.value
  if (!v || !v.hasUpdate || !v.downloadUrl || restBusy.value) return
  if (downloading.value) return
  downloading.value = true
  paused.value = false
  error.value = ''
  notice.value = ''
  if (!session) {
    // 支持 File System Access API 时边收边写用户选择的文件，大包不再整份停留在内存里；
    // 不支持（Firefox / Safari）或选择器不可用时回退到 Blob 下载。暂停后继续沿用同一个写入端。
    let sink: UpdateFileSink | null = null
    try {
      sink = await pickUpdateFileSink(v.fileName || 'linNasPro-server.exe')
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') {
        downloading.value = false
        return
      }
      sink = null
    }
    if (!alive) {
      if (sink) await sink.abort()
      return
    }
    loaded.value = 0
    total.value = v.size && v.size > 0 ? v.size : 0
    session = new ServerUpdateDownloadSession(v.downloadUrl, (l, t, resumed) => {
      if (!alive) return
      loaded.value = l
      if (t > 0) total.value = t
      if (resumed) notice.value = '已从断点继续下载…'
    }, sink)
  }
  try {
    const res = await session.start()
    if (!alive) return
    const expected = (v.sha256 || '').trim().toLowerCase()
    if (expected) {
      if (!res.sha256) {
        await session.abortSink()
        resetSession()
        error.value =
          '当前浏览器环境无法计算 SHA-256，已取消保存以免拿到损坏的安装包。请改用 HTTPS 或 localhost 访问后重试。'
        updateStore.recordUpdateHistory({ action: 'download', ok: false, version: v.latestVersion, detail: error.value })
        return
      }
      if (res.sha256 !== expected) {
        await session.abortSink()
        resetSession()
        error.value = '更新包 SHA-256 校验失败，未保存文件。请重新检查更新后再下载。'
        updateStore.recordUpdateHistory({ action: 'download', ok: false, version: v.latestVersion, detail: error.value })
        return
      }
    }
    const name = v.fileName || res.fileName
    const streamed = !!res.streamed
    if (streamed) {
      try {
        await session.commitSink()
      } catch {
        resetSession()
        error.value = '保存文件失败，请确认所选位置可写并留有足够空间后重试。'
        updateStore.recordUpdateHistory({ action: 'download', ok: false, version: v.latestVersion, detail: error.value })
        return
      }
    }
    downloadedName.value = name
    session = null
    paused.value = false
    downloading.value = false
    if (!streamed) saveBlob(res.blob, name)
    updateStore.recordUpdateHistory({
      action: 'download',
      ok: true,
      version: v.latestVersion,
      detail: `${expected ? 'SHA-256 校验通过，' : ''}${streamed ? '已保存到所选位置' : `已保存 ${name}`}（${fmtSize(res.bytes)}）`,
    })
    const lead = expected ? 'SHA-256 校验通过，' : ''
    const saved = streamed ? '已保存到所选位置' : `已开始保存 ${name}`
    if (v.applySupported) {
      notice.value = `${lead}${saved}。可直接点击「应用到服务端并重启」自动完成升级，或手动替换 exe。`
    } else if (expected) {
      notice.value = `${lead}${saved}。退出托盘中的 LinNasPro，替换旧 exe 后重启即可完成更新。`
    } else {
      notice.value = `${saved}。该更新包未提供校验值，请确认来源可信后替换旧 exe 并重启。`
    }
  } catch (e) {
    if (!alive) return
    if (e instanceof DOMException && e.name === 'AbortError') {
      if (paused.value && session) {
        downloading.value = false
        notice.value = loaded.value > 0
          ? `下载已暂停，已保存 ${fmtSize(loaded.value)}，点击「继续下载」从断点恢复。`
          : '下载已暂停，点击「继续下载」恢复。'
      } else {
        resetSession()
        notice.value = '已取消下载。'
      }
      return
    }
    resetSession()
    error.value = e instanceof Error && e.message ? e.message : '下载失败，请稍后重试'
    updateStore.recordUpdateHistory({ action: 'download', ok: false, version: v.latestVersion, detail: error.value })
  } finally {
    if (alive) downloading.value = false
  }
}

function pauseDownload() {
  if (!session || !downloading.value) return
  // 先标暂停再中止请求：AbortError 回来时才能走「暂停」分支而不是被当作取消清空断点。
  paused.value = true
  session.pause()
}

function resumeDownload() {
  if (!session || downloading.value || !paused.value) return
  void runDownload()
}

function cancelDownload() {
  resetSession()
  notice.value = '已取消下载。'
}

async function waitRestart(prevVersion: string, action: 'apply' | 'rollback') {
  if (restartTimer !== null) window.clearInterval(restartTimer)
  restarting.value = true
  let attempts = 0
  let sawDown = false
  const started = Date.now()
  const tick = async () => {
    attempts++
    try {
      const h = await health()
      const changed = h.version && h.version !== prevVersion
      // 服务端短暂下线后再恢复，或版本号已经变化，都视为重启完成。
      if (changed || (sawDown && attempts >= 2) || Date.now() - started > 12_000) {
        if (restartTimer !== null) {
          window.clearInterval(restartTimer)
          restartTimer = null
        }
        if (!alive) return
        restarting.value = false
        applying.value = false
        rollingBack.value = false
        notice.value = changed
          ? `服务端已重启并升级到 v${h.version}，刷新页面即可使用新版本。`
          : '服务端已重启，刷新页面即可使用。'
        updateStore.recordUpdateHistory({
          action,
          ok: true,
          version: h.version || undefined,
          detail: changed ? `服务端已重启并切换到 v${h.version}` : '服务端已重启',
        })
      }
    } catch {
      sawDown = true
    }
    if (attempts >= 40 && restartTimer !== null) {
      window.clearInterval(restartTimer)
      restartTimer = null
      if (alive) {
        restarting.value = false
        applying.value = false
        rollingBack.value = false
        error.value = '等待服务端重启超时，请稍后手动刷新页面确认版本。'
        updateStore.recordUpdateHistory({ action, ok: false, detail: error.value })
      }
    }
  }
  restartTimer = window.setInterval(() => void tick(), 1500)
}

async function applyUpdate() {
  const v = info.value
  if (!v || !v.hasUpdate || !v.fileName || !v.applySupported || applying.value || restarting.value) return
  const ok = await askConfirm({
    title: '应用到服务端并重启？',
    text: `服务端会校验 SHA-256${v.signatureState === 'unsigned' ? '' : ' 与更新包签名'}，随后退出托盘、备份当前版本并替换为 v${v.latestVersion}。数据目录、配置与媒体库不受影响。`,
    confirmText: '应用并重启',
    danger: false,
  })
  if (!ok) return
  applying.value = true
  error.value = ''
  notice.value = ''
  const prev = v.currentVersion
  try {
    const res = await applyServerUpdate(v.source, v.fileName)
    if (!alive) return
    if (res && res.ok === false) {
      throw new Error(res.message || '应用更新失败，请稍后重试')
    }
    notice.value = res.message || '更新助手已启动，服务端即将重启…'
    await waitRestart(prev, 'apply')
  } catch (e) {
    applying.value = false
    error.value = e instanceof Error && e.message ? e.message : '应用更新失败，请稍后重试'
    updateStore.recordUpdateHistory({ action: 'apply', ok: false, version: v.latestVersion, detail: error.value })
  }
}

async function rollbackUpdate() {
  if (!info.value?.canRollback || restBusy.value) return
  const ok = await askConfirm({
    title: `回滚到 v${info.value.rollbackVersion || '上一版本'}？`,
    text: '服务端会退出托盘，恢复上一次更新前的服务端 exe 并重启。数据目录、配置与媒体库不受影响。',
    confirmText: '回滚并重启',
    danger: false,
  })
  if (!ok) return
  rollingBack.value = true
  error.value = ''
  notice.value = ''
  const prev = info.value.currentVersion
  try {
    const res = await rollbackServerUpdate()
    if (!alive) return
    if (res && res.ok === false) {
      throw new Error(res.message || '回滚失败，请稍后重试')
    }
    notice.value = res.message || '已启动回滚，服务端即将重启…'
    await waitRestart(prev, 'rollback')
  } catch (e) {
    rollingBack.value = false
    error.value = e instanceof Error && e.message ? e.message : '回滚失败，请稍后重试'
    updateStore.recordUpdateHistory({ action: 'rollback', ok: false, version: info.value?.rollbackVersion, detail: error.value })
  }
}

async function cleanupOld() {
  if (cleaning.value || restBusy.value) return
  const ok = await askConfirm({
    title: '清理旧版本地更新包？',
    text: '每个 release 目录只保留最新 2 个服务端版本，更旧的 exe 及其 .sha256/.sig 文件会永久删除；当前正在运行的程序不会被删除。',
    confirmText: '清理旧包',
  })
  if (!ok) return
  cleaning.value = true
  error.value = ''
  try {
    const res = await cleanupServerReleases()
    if (!alive) return
    const msg = res.message || '旧更新包已清理'
    // 先刷新面板（check 会清空提示），再把清理结果写回提示，避免结果被静默吞掉。
    await check(false)
    if (!alive) return
    notice.value = msg
    updateStore.recordUpdateHistory({
      action: 'cleanup',
      ok: res.ok !== false,
      detail: `${msg}${res.removed?.length ? `（删除 ${res.removed.length} 个，释放 ${fmtSize(res.freed || 0)}）` : ''}`,
    })
  } catch (e) {
    if (!alive) return
    error.value = e instanceof Error && e.message ? e.message : '清理失败，请稍后重试'
    updateStore.recordUpdateHistory({ action: 'cleanup', ok: false, detail: error.value })
  } finally {
    if (alive) cleaning.value = false
  }
}

onMounted(() => {
  void check(false)
})

onBeforeUnmount(() => {
  alive = false
  session?.cancel()
  session = null
  if (restartTimer !== null) {
    window.clearInterval(restartTimer)
    restartTimer = null
  }
})
</script>

<template>
  <SettingsSection
    id="set-update"
    title="检查更新"
    desc="优先使用本机 release 目录里的更新包；本机没有可用更新时，再检测 GitHub 最新 Release。"
  >
    <div class="upd" data-testid="update-panel">
      <div class="upd__state" :class="[`upd__state--${sourceTone}`, { 'is-update': info?.hasUpdate }]" role="status">
        <span class="upd__dot" aria-hidden="true" />
        <span class="upd__state-tx">
          <b>{{ headline }}</b>
          <small>{{ subline }}</small>
        </span>
        <span v-if="info" class="upd__badge" :class="`upd__badge--${sourceTone}`">{{ sourceLabel }}</span>
      </div>

      <template v-if="info">
        <div class="upd__kv"><span>当前版本</span><span>v{{ info.currentVersion }}</span></div>
        <div class="upd__kv"><span>最新版本</span><span>v{{ info.latestVersion }}</span></div>
        <div class="upd__kv">
          <span>更新来源</span>
          <span>{{ sourceLabel }}<template v-if="info.repo">（{{ info.repo }}）</template></span>
        </div>
        <div class="upd__kv">
          <span>更新通道</span>
          <span>{{ info.channel === 'beta' ? '抢先版（含预发布）' : '正式版' }}</span>
        </div>
        <div v-if="info.fileName" class="upd__kv">
          <span>安装包</span>
          <span>{{ info.fileName }}<template v-if="info.size"> · {{ fmtSize(info.size) }}</template></span>
        </div>
        <div v-if="info.hasUpdate && signatureLabel" class="upd__kv" :class="{ 'upd__kv--warn': signatureBad }" data-testid="update-signature">
          <span>签名校验</span>
          <span>{{ signatureLabel }}</span>
        </div>
      </template>

      <div v-if="info?.hasUpdate && info.notes" class="upd__notes">
        <p class="upd__notes-title">更新日志</p>
        <div class="upd__notes-body">{{ info.notes }}</div>
      </div>

      <p v-if="info?.message" class="upd__msg" role="status">{{ info.message }}</p>
      <p v-if="error" class="upd__msg upd__msg--err" role="alert">{{ error }}</p>
      <p v-if="notice" class="upd__msg upd__msg--ok" role="status" data-testid="update-notice">{{ notice }}</p>

      <div v-if="lastResult" class="upd__last" :class="{ 'is-err': !lastResult.ok }" data-testid="update-last-result">
        <div class="upd__last-head">
          <span class="upd__last-label">上次更新结果</span>
          <span class="upd__last-state">
            {{ actionLabel(lastResult.action) }}<template v-if="lastResult.version"> v{{ lastResult.version }}</template>
            · {{ lastResult.ok ? '成功' : '失败' }}
          </span>
        </div>
        <p v-if="lastResult.detail" class="upd__last-detail">{{ lastResult.detail }}</p>
        <small class="upd__dim">{{ fmtWhen(lastResult.time) }}</small>
      </div>

      <div v-if="showGuide" class="upd__guide" data-testid="update-permission-guide">
        <p class="upd__guide-title">GitHub 通道权限引导</p>
        <ol class="upd__guide-list">
          <li>把 GitHub 仓库设为公开（推荐）；公开仓库无需 Token 即可匿名读取 Release 与下载资产。</li>
          <li>若需保持私有：给更新 Token 增加 <b>Contents: Read</b> 权限，或单独设置环境变量 <code>LINNAS_UPDATE_TOKEN</code>（只读 Token，不要给发布包内置的反馈 Token 加读权限）。</li>
          <li>本地 <code>release/</code> 目录优先，不依赖 GitHub，离线内网也能更新。</li>
        </ol>
        <p class="upd__guide-links">
          <a v-if="repoUrl" :href="repoUrl" target="_blank" rel="noopener noreferrer">仓库设置</a>
          <a :href="tokenUrl" target="_blank" rel="noopener noreferrer">管理 Token 权限</a>
        </p>
      </div>

      <div v-if="downloading || paused" class="upd__prog" data-testid="update-progress">
        <div class="upd__bar" role="progressbar" :aria-valuenow="total > 0 ? pct : undefined" aria-valuemin="0" aria-valuemax="100">
          <i :class="{ 'is-indeterminate': total <= 0 }" :style="total > 0 ? { width: pct + '%' } : undefined" />
        </div>
        <span class="upd__prog-tx tnum">{{ progressText }}</span>
      </div>

      <p v-if="info?.hasUpdate && info.downloadUrl && !info.applySupported" class="upd__hint">
        更新的是 Windows 服务端 exe（Web 管理端内嵌其中）。下载完成后退出托盘里的 LinNasPro，替换旧 exe 并重启即可；数据目录、配置和媒体库不受影响。
      </p>
      <p v-else-if="info?.hasUpdate && info.applySupported" class="upd__hint">
        更新的是 Windows 服务端 exe（Web 管理端内嵌其中）。可直接「应用到服务端并重启」自动备份当前 exe 并替换；也可下载后手动替换。数据目录、配置和媒体库不受影响。
      </p>
      <p v-else-if="info && !info.hasUpdate && info.htmlUrl" class="upd__hint">
        也可以在 <a :href="info.htmlUrl" target="_blank" rel="noopener noreferrer">GitHub Release</a> 查看完整发布说明。
      </p>

      <div class="upd__foot">
        <span class="upd__dim">{{ checkedText || '检查结果会缓存在服务端，手动检查会立即刷新' }}</span>
        <div class="upd__actions">
          <LnBtn
            variant="ghost"
            size="sm"
            data-testid="update-channel-beta"
            :disabled="checking || downloading || restBusy"
            :title="beta ? '当前包含 GitHub 预发布版本，点击切回正式版' : '当前只检测正式版，点击开启抢先版（含 GitHub prerelease）'"
            @click="toggleBeta"
          >
            {{ beta ? '抢先版：开' : '抢先版：关' }}
          </LnBtn>
          <template v-if="downloading">
            <LnBtn variant="ghost" size="sm" data-testid="update-pause" @click="pauseDownload">暂停下载</LnBtn>
            <LnBtn variant="ghost" size="sm" data-testid="update-cancel" @click="cancelDownload">取消下载</LnBtn>
          </template>
          <template v-else-if="paused">
            <LnBtn variant="primary" size="sm" icon="download" data-testid="update-resume" @click="resumeDownload">继续下载</LnBtn>
            <LnBtn variant="ghost" size="sm" data-testid="update-cancel" @click="cancelDownload">取消下载</LnBtn>
          </template>
          <LnBtn
            variant="tonal"
            size="sm"
            icon="refresh"
            :loading="checking"
            :disabled="downloading || paused || restBusy"
            data-testid="update-check"
            @click="check(true)"
          >
            检查更新
          </LnBtn>
          <LnBtn
            v-if="info?.hasUpdate && info.downloadUrl && !downloading && !paused"
            variant="tonal"
            size="sm"
            icon="download"
            :disabled="restBusy"
            data-testid="update-download"
            @click="runDownload"
          >
            下载新版服务端
          </LnBtn>
          <LnBtn
            v-if="info?.hasUpdate && info.fileName && info.applySupported && !downloading && !paused"
            variant="primary"
            size="sm"
            data-testid="update-apply"
            :loading="applying || restarting"
            :disabled="rollingBack || checking"
            @click="applyUpdate"
          >
            {{ restarting && applying ? '服务端重启中…' : '应用到服务端并重启' }}
          </LnBtn>
          <LnBtn
            v-if="info?.canRollback && !downloading && !paused"
            variant="ghost"
            size="sm"
            icon="refresh"
            data-testid="update-rollback"
            :loading="rollingBack || restarting"
            :disabled="applying || checking"
            @click="rollbackUpdate"
          >
            回滚到 v{{ info.rollbackVersion || '上一版本' }}
          </LnBtn>
          <LnBtn
            v-if="info"
            variant="ghost"
            size="sm"
            data-testid="update-cleanup"
            :loading="cleaning"
            :disabled="downloading || restBusy"
            @click="cleanupOld"
          >
            清理旧更新包
          </LnBtn>
        </div>
      </div>

      <div class="upd__history" data-testid="update-history">
        <div class="upd__history-head">
          <span class="upd__history-title">更新记录</span>
          <LnBtn
            v-if="history.length"
            variant="ghost"
            size="sm"
            data-testid="update-history-clear"
            @click="clearHistory"
          >
            清空记录
          </LnBtn>
        </div>
        <p v-if="!history.length" class="upd__dim">暂无记录。检查更新、下载、应用、回滚与清理都会记录在这里。</p>
        <ul v-else class="upd__history-list">
          <li
            v-for="h in history"
            :key="h.id"
            class="upd__history-item"
            :data-action="h.action"
            :data-ok="h.ok ? '1' : '0'"
          >
            <span class="upd__history-dot" :class="h.ok ? 'is-ok' : 'is-err'" aria-hidden="true" />
            <div class="upd__history-main">
              <div class="upd__history-line">
                <b>{{ actionLabel(h.action) }}<template v-if="h.version"> v{{ h.version }}</template></b>
                <span class="upd__history-state" :class="h.ok ? 'is-ok' : 'is-err'">{{ h.ok ? '成功' : '失败' }}</span>
                <time class="upd__history-time">{{ fmtWhen(h.time) }}</time>
              </div>
              <small v-if="h.detail" class="upd__history-detail">{{ h.detail }}</small>
            </div>
          </li>
        </ul>
      </div>
    </div>
  </SettingsSection>
</template>

<style scoped>
.upd { display: flex; flex-direction: column; gap: var(--sp-2); }
.upd__state {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  min-width: 0;
}
.upd__state.is-update {
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high));
}
.upd__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
  background: var(--l-text-dim);
}
.upd__state--local .upd__dot,
.upd__state--github .upd__dot { background: var(--l-success); }
.upd__state--none .upd__dot { background: var(--l-danger, #e5534b); }
.upd__state-tx { display: flex; flex-direction: column; gap: 3px; min-width: 0; flex: 1; }
.upd__state-tx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); line-height: 1.35; }
.upd__state-tx small { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.45; }
.upd__badge {
  flex: none;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  background: var(--l-surface);
  white-space: nowrap;
}
.upd__badge--local,
.upd__badge--github {
  color: var(--l-primary);
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 35%, var(--l-outline));
}
.upd__kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: 7px 0;
  font-size: var(--fs-sm);
  line-height: 1.5;
}
.upd__kv + .upd__kv {
  border-top: var(--stroke) solid var(--l-outline);
  border-top: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
}
.upd__kv > span:first-child { flex: none; font-weight: 500; color: var(--l-text-dim); }
.upd__kv > span:last-child { text-align: right; word-break: break-word; min-width: 0; }
.upd__kv--warn > span:last-child { color: var(--l-danger, #e5534b); }
.upd__notes {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  background: var(--l-surface);
  min-width: 0;
}
.upd__notes-title { margin: 0 0 6px; font-size: var(--fs-caption); font-weight: 600; color: var(--l-text-dim); }
.upd__notes-body {
  max-height: 190px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--l-text);
}
.upd__msg {
  margin: 0;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--l-text-dim);
  word-break: break-word;
}
.upd__msg--err {
  color: var(--l-danger, #e5534b);
  border-color: var(--l-danger, #e5534b);
  border-color: color-mix(in srgb, var(--l-danger, #e5534b) 35%, var(--l-outline));
}
.upd__msg--ok {
  color: var(--l-success);
  border-color: var(--l-success);
  border-color: color-mix(in srgb, var(--l-success) 35%, var(--l-outline));
}
.upd__guide {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  background: var(--l-surface);
  min-width: 0;
}
.upd__guide-title { margin: 0 0 6px; font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); }
.upd__guide-list { margin: 0; padding-left: 18px; display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-caption); line-height: 1.6; color: var(--l-text-dim); }
.upd__guide-list code {
  padding: 1px 5px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  font-size: var(--fs-xs);
  color: var(--l-text);
}
.upd__guide-links { margin: 8px 0 0; display: flex; flex-wrap: wrap; gap: 12px; font-size: var(--fs-caption); }
.upd__guide-links a { color: var(--l-primary); }
.upd__prog { display: flex; flex-direction: column; gap: 5px; }
.upd__bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.upd__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
  transition: width 160ms ease;
}
.upd__bar i.is-indeterminate { width: 35%; animation: upd-indet 1.1s ease-in-out infinite; }
@keyframes upd-indet {
  from { transform: translateX(-100%); }
  to { transform: translateX(300%); }
}
.upd__prog-tx { font-size: var(--fs-caption); color: var(--l-text-dim); }
.upd__hint { margin: 0; font-size: var(--fs-caption); line-height: 1.55; color: var(--l-text-dim); }
.upd__hint a { color: var(--l-primary); }
.upd__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding-top: 2px;
}
.upd__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.upd__actions { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.upd__last {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 9px 11px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  min-width: 0;
}
.upd__last.is-err {
  border-color: var(--l-danger, #e5534b);
  border-color: color-mix(in srgb, var(--l-danger, #e5534b) 40%, var(--l-outline));
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-danger, #e5534b) 7%, var(--l-surface));
}
.upd__last-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.upd__last-label { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text-dim); }
.upd__last-state { font-size: var(--fs-caption); font-weight: 600; color: var(--l-success); }
.upd__last.is-err .upd__last-state { color: var(--l-danger, #e5534b); }
.upd__last-detail {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--l-text);
  word-break: break-word;
}
.upd__history {
  border-top: var(--stroke) solid var(--l-outline);
  padding-top: var(--sp-2);
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.upd__history-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
}
.upd__history-title { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); }
.upd__history-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  max-height: 230px;
  overflow: auto;
}
.upd__history-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 7px 0;
  border-top: var(--stroke) solid var(--l-outline);
  border-top: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
  min-width: 0;
}
.upd__history-item:first-child { border-top: 0; }
.upd__history-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  margin-top: 6px;
  flex: none;
  background: var(--l-text-dim);
}
.upd__history-dot.is-ok { background: var(--l-success); }
.upd__history-dot.is-err { background: var(--l-danger, #e5534b); }
.upd__history-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.upd__history-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  line-height: 1.45;
  color: var(--l-text);
}
.upd__history-line b { font-weight: 600; }
.upd__history-state { font-size: var(--fs-xs); font-weight: 600; color: var(--l-success); }
.upd__history-state.is-err { color: var(--l-danger, #e5534b); }
.upd__history-time { margin-left: auto; font-size: var(--fs-xs); color: var(--l-text-dim); white-space: nowrap; }
.upd__history-detail {
  font-size: var(--fs-xs);
  line-height: 1.55;
  color: var(--l-text-dim);
  word-break: break-word;
}
@media (max-width: 720px) {
  .upd__state { flex-wrap: wrap; }
  .upd__badge { margin-left: 18px; }
}
@media (prefers-reduced-motion: reduce) {
  .upd__bar i, .upd__bar i.is-indeterminate { transition: none; animation: none; }
}
</style>