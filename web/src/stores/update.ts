// 后台更新检查：进入应用后延迟静默检查一次，之后每 6 小时或窗口重新聚焦（距上次 > 1 小时）再查；
// 顶栏据此显示「发现新版本」徽标，点击跳到「系统设置 → 系统信息 → 检查更新」。
import { computed, reactive } from 'vue'
import { serverUpdate, type ServerUpdateInfo } from '@/api/modules/system'
import { lsGet } from '@/lib/safeStorage'

const CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000
const FOCUS_MIN_GAP_MS = 60 * 60 * 1000
const FIRST_DELAY_MS = 6000

const state = reactive({
  info: null as ServerUpdateInfo | null,
  checking: false,
  lastCheckedAt: 0,
})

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

export function useUpdateStore() {
  return { state, hasUpdate, latestVersion, check, start, stop, setInfo }
}