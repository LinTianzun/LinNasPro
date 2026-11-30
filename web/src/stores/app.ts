// 服务端信息与连接状态(health 轮询)、存储库列表。
import { defineStore } from 'pinia'
import {
  health, libs, notifications, ackAlerts,
  type HealthInfo, type Library, type NotificationItem,
} from '@/api/modules/system'
import { getSpaceStatus, markSpaceRead as postSpaceRead } from '@/api/modules/space'

export type ConnState = 'checking' | 'ok' | 'down'

let pollTimer: number | null = null
let spacePollTimer: number | null = null
let notifyPollTimer: number | null = null

export const useAppStore = defineStore('app', {
  state: () => ({
    serverName: 'LinNasPro',
    version: '',
    conn: 'checking' as ConnState,
    libs: [] as Library[],
    libsLoading: false,
    spaceUnread: 0,
    notifications: [] as NotificationItem[],
    notifyUnread: 0,
  }),
  getters: {
    enabledLibs: (s) => s.libs.filter((l) => l.enabled),
  },
  actions: {
    async refreshHealth() {
      this.conn = 'checking'
      try {
        const h: HealthInfo = await health()
        this.serverName = h.name || 'LinNasPro'
        this.version = h.version
        this.conn = 'ok'
        document.title = h.name ? `${h.name} · LinNasPro` : 'LinNasPro'
      } catch {
        this.conn = 'down'
      }
    },
    async refreshSpaceUnread() {
      try {
        const status = await getSpaceStatus()
        this.spaceUnread = status.unread
      } catch {
        /* 未读角标失败不打断其他页面,下一轮自动重试 */
      }
    },
    async readSpace(seq: number) {
      const status = await postSpaceRead(seq)
      this.spaceUnread = status.unread
    },
    /** 刷新通知中心聚合数据(上传/备份/索引/磁盘告警)。 */
    async refreshNotifications() {
      try {
        const r = await notifications()
        this.notifications = r.items ?? []
        this.notifyUnread = r.unread ?? 0
      } catch {
        /* 通知轮询失败不打断其它功能 */
      }
    },
    /** 标记全部告警已读,并刷新通知列表。 */
    async ackAllNotifications() {
      try {
        const r = await ackAlerts(true)
        this.notifyUnread = r.unread
        await this.refreshNotifications()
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
    startPolling(intervalMs = 30000) {
      this.stopPolling()
      pollTimer = window.setInterval(() => {
        void this.refreshHealth()
      }, intervalMs)
      spacePollTimer = window.setInterval(() => {
        if (!document.hidden) void this.refreshSpaceUnread()
      }, 10000)
      notifyPollTimer = window.setInterval(() => {
        if (!document.hidden) void this.refreshNotifications()
      }, 30000)
    },
    stopPolling() {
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
    },
  },
})
