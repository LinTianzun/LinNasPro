// 服务端信息与连接状态(health 轮询)、存储库列表。
import { defineStore } from 'pinia'
import { health, libs, type HealthInfo, type Library } from '@/api/modules/system'

export type ConnState = 'checking' | 'ok' | 'down'

let pollTimer: number | null = null

export const useAppStore = defineStore('app', {
  state: () => ({
    serverName: 'LinNasPro',
    version: '',
    conn: 'checking' as ConnState,
    libs: [] as Library[],
    libsLoading: false,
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
    },
    stopPolling() {
      if (pollTimer !== null) {
        window.clearInterval(pollTimer)
        pollTimer = null
      }
    },
  },
})
