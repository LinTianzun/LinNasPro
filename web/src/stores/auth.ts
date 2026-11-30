// 会话:令牌存储、登录校验、401 兜底。多用户(账号密码)与单用户(全局访问口令)两种模式。
import { defineStore } from 'pinia'
import { setAuthBridge } from '@/api/client'
import * as systemApi from '@/api/modules/system'
import * as authApi from '@/api/modules/auth'

const LS_TOKEN = 'linnas_token'
const LS_USER = 'linnas_user'
const LS_ROLE = 'linnas_role'

function readToken(): string {
  return localStorage.getItem(LS_TOKEN) ?? ''
}

let initOnce: Promise<void> | null = null

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: readToken(),
    username: localStorage.getItem(LS_USER) ?? '',
    role: localStorage.getItem(LS_ROLE) ?? '',
    /** 是否处于手动锁定屏 */
    locked: false,
    ready: false,
    multiUser: false,
    idleLockMinutes: 10080,
  }),
  getters: {
    authed: (s) => s.token !== '',
    isAdmin: (s) => s.role === 'admin',
    isViewer: (s) => s.role === 'viewer',
  },
  actions: {
    /** 供 api client 使用的鉴权桥(避免循环依赖,main.ts 里调用一次) */
    wire() {
      setAuthBridge({
        getToken: () => useAuthStore().token || null,
        onUnauthorized: () => useAuthStore().handleUnauthorized(),
      })
    },

    saveSession(token: string, username: string, role: string) {
      this.token = token
      this.username = username
      this.role = role
      localStorage.setItem(LS_TOKEN, token)
      localStorage.setItem(LS_USER, username)
      localStorage.setItem(LS_ROLE, role)
    },

    clearSession() {
      this.token = ''
      this.username = ''
      this.role = ''
      localStorage.removeItem(LS_TOKEN)
      localStorage.removeItem(LS_USER)
      localStorage.removeItem(LS_ROLE)
    },

    /** 应用启动时校验已存令牌(幂等,路由守卫里调用)。 */
    ensureInit(): Promise<void> {
      if (!initOnce) {
        initOnce = (async () => {
          if (this.token) {
            try {
              const me = await systemApi.authMe()
              // 单用户全局口令模式下 me 的 username 为空也算有效
              this.username = me.username || this.username
              this.role = me.username ? me.role : 'admin'
              this.multiUser = me.multiUser
              this.idleLockMinutes = me.idleLockMinutes ?? 10080
              localStorage.setItem(LS_USER, this.username)
              localStorage.setItem(LS_ROLE, this.role)
            } catch {
              this.clearSession()
            }
          } else {
            try {
              const st = await systemApi.authStatus()
              this.multiUser = st.multiUser
              this.idleLockMinutes = st.idleLockMinutes
            } catch {
              /* 服务不可达,登录页会再探测 */
            }
          }
          this.ready = true
        })()
      }
      return initOnce
    },

    /** 多用户登录;单用户模式 username 传空串(password 即访问口令)。 */
    async doLogin(username: string, password: string): Promise<void> {
      const st = await systemApi.authStatus().catch(() => null)
      if (st) {
        this.multiUser = st.multiUser
        this.idleLockMinutes = st.idleLockMinutes
      }
      if (st && !st.multiUser) {
        // 全局访问口令模式:口令本身就是 token,用 /api/auth/me 验证
        const probe = await fetch('/api/auth/me', { headers: { 'X-Token': password } })
        if (!probe.ok) throw new Error('访问口令不正确')
        this.saveSession(password, '', 'admin')
        return
      }
      const r = await authApi.login(username, password)
      this.saveSession(r.token, r.username, r.role)
    },

    async doLogout() {
      try {
        if (this.token) await authApi.logout()
      } catch {
        /* 忽略登出失败 */
      }
      this.clearSession()
    },

    /** 手动锁定(屏幕罩层,输入密码/口令解锁) */
    lock() {
      this.locked = true
    },
    async unlock(password: string): Promise<void> {
      if (this.multiUser) {
        const r = await authApi.login(this.username, password)
        this.saveSession(r.token, r.username, r.role)
      } else {
        const probe = await fetch('/api/auth/me', { headers: { 'X-Token': password } })
        if (!probe.ok) throw new Error('访问口令不正确')
        this.saveSession(password, '', 'admin')
      }
      this.locked = false
    },

    handleUnauthorized() {
      this.clearSession()
      const cur = window.location.hash
      if (!cur.startsWith('#/login')) {
        window.location.hash = '#/login?reason=expired'
      }
    },
  },
})
