// 服务端信息与连接状态(health 轮询)、存储库列表。
import { defineStore } from 'pinia'
import {
  health, libs, notifications, ackAlerts,
  type HealthInfo, type Library, type NotificationItem,
} from '@/api/modules/system'
import { getSpaceStatus, markSpaceRead as postSpaceRead } from '@/api/modules/space'

export type ConnState = 'checking' | 'ok' | 'down'

// 轮询节奏:健康状态 30s(页面隐藏时跳过)、对话空间未读 30s、
// 通知中心 60s。对话空间页自己走 SSE,连接期间由 spaceLive 关掉这条轮询。
const HEALTH_MS = 30000
const SPACE_MS = 30000
const NOTIFY_MS = 60000

let pollTimer: number | null = null
let spacePollTimer: number | null = null
let notifyPollTimer: number | null = null

// 轮询请求的 in-flight 控制:同类接口同一时刻只允许一个请求,避免上次未返回
// 就叠加下一次;stopPolling 会 abort 进行中的请求,页面离开后不再占用连接。
let healthReq: AbortController | null = null
let spaceReq: AbortController | null = null
let notifyReq: AbortController | null = null

// 标签页标题的「服务器名」基础段:router.afterEach 会基于 document.title 重算
// `${页面标题} · ${base}`,健康轮询只在服务器名真正变化时更新这个 base,
// 否则 30s 轮询会把 afterEach 写好的「页面 · base」覆盖回服务器名(N-W-6)。
let lastTitleBase = ''

function clearPollTimers() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
  if (spacePollTimer !== null) {
    window.clearInterval(spacePollTimer)
    spacePollTimer = null
  }
  if (notifyPollTimer !== null) {
    window.clearInterval(notifyPollTimer)
    notifyPollTimer = null
  }
}

function abortInFlight() {
  healthReq?.abort()
  healthReq = null
  spaceReq?.abort()
  spaceReq = null
  notifyReq?.abort()
  notifyReq = null
}

function refreshNow() {
  const app = useAppStore()
  void app.refreshHealth()
  void app.refreshSpaceUnread()
  void app.refreshNotifications()
}

function onVisibilityChange() {
  if (document.hidden) {
    // 页面不可见时不继续拉对话空间 / 通知;切回来立即补一次。
    spaceReq?.abort()
    spaceReq = null
    notifyReq?.abort()
    notifyReq = null
    return
  }
  refreshNow()
}

function onOnline() {
  // 网络恢复后立即刷新,不用等下一个轮询周期。
  refreshNow()
}

export const useAppStore = defineStore('app', {
  state: () => ({
    serverName: 'LinNasPro',
    version: '',
    conn: 'checking' as ConnState,
    libs: [] as Library[],
    libsLoading: false,
    spaceUnread: 0,
    /** 对话空间页的 SSE 是否已连上;连上后关闭 30s 的未读轮询,改由 SSE 事件驱动。 */
    spaceLive: false,
    notifications: [] as NotificationItem[],
    notifyUnread: 0,
  }),
  getters: {
    enabledLibs: (s) => s.libs.filter((l) => l.enabled),
  },
  actions: {
    async refreshHealth() {
      if (healthReq) return
      const ctrl = new AbortController()
      healthReq = ctrl
      this.conn = 'checking'
      try {
        const h: HealthInfo = await health(ctrl.signal)
        this.serverName = h.name || 'LinNasPro'
        this.version = h.version
        this.conn = 'ok'
        // 只在服务器名变化时改写标题 base 段:router.afterEach 写的「页面 · base」
        // 会被 30s 轮询覆盖,导致停留超 30s 标签页标题跳回服务器名(N-W-6)。
        const base = h.name ? `${h.name} · LinNasPro` : 'LinNasPro'
        if (base !== lastTitleBase) {
          lastTitleBase = base
          document.title = base
        }
      } catch {
        // 主动 abort(页面离开)不算服务不可达。
        if (!ctrl.signal.aborted) this.conn = 'down'
      } finally {
        if (healthReq === ctrl) healthReq = null
      }
    },
    /** 对话空间页 SSE 连上/断开时调用:连上后关闭未读轮询,断开后恢复。 */
    setSpaceLive(on: boolean) {
      this.spaceLive = on
    },
    async refreshSpaceUnread() {
      if (spaceReq) return
      const ctrl = new AbortController()
      spaceReq = ctrl
      try {
        const status = await getSpaceStatus(ctrl.signal)
        this.spaceUnread = status.unread
      } catch {
        /* 未读角标失败不打断其他页面,下一轮自动重试 */
      } finally {
        if (spaceReq === ctrl) spaceReq = null
      }
    },
    async readSpace(seq: number) {
      const status = await postSpaceRead(seq)
      this.spaceUnread = status.unread
    },
    /** 刷新通知中心聚合数据(上传/备份/索引/磁盘告警)。force=true 时中止在途请求立即重拉。 */
    async refreshNotifications(force = false) {
      if (notifyReq) {
        if (!force) return
        notifyReq.abort()
      }
      const ctrl = new AbortController()
      notifyReq = ctrl
      try {
        const r = await notifications(ctrl.signal)
        this.notifications = r.items ?? []
        this.notifyUnread = r.unread ?? 0
      } catch {
        /* 通知轮询失败不打断其它功能 */
      } finally {
        if (notifyReq === ctrl) notifyReq = null
      }
    },
    /** 标记全部告警已读,并刷新通知列表。 */
    async ackAllNotifications() {
      try {
        const r = await ackAlerts(true)
        this.notifyUnread = r.unread
        await this.refreshNotifications(true)
      } catch {
        /* 忽略 */
      }
    },
    async refreshLibs() {
      this.libsLoading = true
      try {
        this.libs = await libs()
      } catch {
        /* 401/网络错误由 client 统一处理 */
      } finally {
        this.libsLoading = false
      }
    },
    startPolling(intervalMs = HEALTH_MS) {
      // 只重设定时器与监听器,不 abort 页面刚发起的首次刷新。
      clearPollTimers()
      window.removeEventListener('visibilitychange', onVisibilityChange)
      window.removeEventListener('online', onOnline)
      pollTimer = window.setInterval(() => {
        // 后台标签页不探健康:切回时 onVisibilityChange 会立即补一次
        if (!document.hidden) void this.refreshHealth()
      }, intervalMs)
      spacePollTimer = window.setInterval(() => {
        // SSE 在线时不再轮询未读,避免「事件 + 轮询」两条通道重复拉取
        if (!document.hidden && !this.spaceLive) void this.refreshSpaceUnread()
      }, SPACE_MS)
      notifyPollTimer = window.setInterval(() => {
        if (!document.hidden) void this.refreshNotifications()
      }, NOTIFY_MS)
      window.addEventListener('visibilitychange', onVisibilityChange)
      window.addEventListener('online', onOnline)
    },
    stopPolling() {
      clearPollTimers()
      window.removeEventListener('visibilitychange', onVisibilityChange)
      window.removeEventListener('online', onOnline)
      abortInFlight()
    },
  },
})
