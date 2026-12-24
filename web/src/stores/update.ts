// 后台更新检查：进入应用后延迟静默检查一次，之后每 6 小时或窗口重新聚焦（距上次 > 1 小时）再查；
// 顶栏据此显示「发现新版本」徽标，点击跳到「系统设置 → 系统信息 → 检查更新」。
import { computed, reactive } from 'vue'
import { serverUpdate, type ServerUpdateInfo } from '@/api/modules/system'
import { lsGet, lsSet } from '@/lib/safeStorage'

const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000
const FOCUS_MIN_GAP_MS = 60 * 60 * 1000
const FIRST_DELAY_MS = 6000
const HISTORY_KEY = 'linnas_update_history'
const MAX_HISTORY = 20

export type UpdateHistoryAction = 'check' | 'download' | 'apply' | 'rollback' | 'cleanup'

export interface UpdateHistoryEntry {
  id: string
  time: number
  action: UpdateHistoryAction
  ok: boolean
  /** 涉及的版本号（如 2.0.76），无则省略 */
  version?: string
  /** 简短结果说明；失败时写原因 */
  detail?: string
}

function loadHistory(): UpdateHistoryEntry[] {
  try {
    const raw = lsGet(HISTORY_KEY)
    if (!raw) return []
    const arr = JSON.parse(raw) as unknown
    if (!Array.isArray(arr)) return []
    return arr
      .filter((x): x is UpdateHistoryEntry => !!x && typeof x === 'object' && typeof (x as UpdateHistoryEntry).action === 'string')
      .slice(0, MAX_HISTORY)
  } catch {
    return []
  }
}

const state = reactive({
  info: null as ServerUpdateInfo | null,
  checking: false,
  lastCheckedAt: 0,
  /** 最近的更新操作记录（检查/下载/应用/回滚/清理），新的在前，持久化在本地。 */
  history: loadHistory(),
})

/** 追加一条更新记录（最多保留 20 条）；同步持久化。 */
function recordUpdateHistory(entry: Omit<UpdateHistoryEntry, 'id' | 'time'> & { time?: number }) {
  const full: UpdateHistoryEntry = {
    id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    time: entry.time ?? Date.now(),
    action: entry.action,
    ok: entry.ok,
    ...(entry.version ? { version: entry.version } : {}),
    ...(entry.detail ? { detail: entry.detail } : {}),
  }
  state.history = [full, ...state.history].slice(0, MAX_HISTORY)
  lsSet(HISTORY_KEY, JSON.stringify(state.history))
}

function clearUpdateHistory() {
  state.history = []
  lsSet(HISTORY_KEY, JSON.stringify([]))
}

let started = false
let firstTimer: number | null = null
let intervalTimer: number | null = null
let focusBound = false

function channel(): 'stable' | 'beta' {
  return lsGet('linnas_update_beta') === '1' ? 'beta' : 'stable'
}

async function check(force = false): Promise<ServerUpdateInfo | null> {
  if (state.checking) return state.info
  state.checking = true
  try {
    const res = await serverUpdate(force, channel())
    state.lastCheckedAt = Date.now()
    // 只有确实发现可升级版本才挂顶栏徽标；失败/无更新时静默，不打扰用户。
    state.info = res && res.hasUpdate && res.source !== 'none' ? res : null
    return res
  } catch {
    // 后台检查失败静默处理，不弹错误也不影响离线状态展示。
    return null
  } finally {
    state.checking = false
  }
}

function onVisible() {
  if (document.visibilityState !== 'visible') return
  if (Date.now() - state.lastCheckedAt < FOCUS_MIN_GAP_MS) return
  void check(false)
}

function start() {
  if (started) return
  started = true
  firstTimer = window.setTimeout(() => {
    firstTimer = null
    void check(false)
  }, FIRST_DELAY_MS)
  intervalTimer = window.setInterval(() => void check(false), CHECK_INTERVAL_MS)
  if (!focusBound) {
    document.addEventListener('visibilitychange', onVisible)
    focusBound = true
  }
}

function stop() {
  started = false
  if (firstTimer !== null) {
    window.clearTimeout(firstTimer)
    firstTimer = null
  }
  if (intervalTimer !== null) {
    window.clearInterval(intervalTimer)
    intervalTimer = null
  }
  if (focusBound) {
    document.removeEventListener('visibilitychange', onVisible)
    focusBound = false
  }
}

/** 手动刷新徽标状态（检查更新面板拿到新结果后可同步写回）。 */
function setInfo(info: ServerUpdateInfo | null) {
  state.info = info && info.hasUpdate && info.source !== 'none' ? info : null
  state.lastCheckedAt = Date.now()
}

const hasUpdate = computed(() => !!state.info?.hasUpdate)
const latestVersion = computed(() => state.info?.latestVersion || '')
/** 最近一次「应用更新 / 回滚」的结果（跨刷新保留，用于在面板上展示上次结果）。 */
const lastUpdateResult = computed(
  () => state.history.find((e) => e.action === 'apply' || e.action === 'rollback') || null,
)

export function useUpdateStore() {
  return {
    state,
    hasUpdate,
    latestVersion,
    lastUpdateResult,
    check,
    start,
    stop,
    setInfo,
    recordUpdateHistory,
    clearUpdateHistory,
  }
}