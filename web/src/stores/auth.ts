// 会话:令牌存储、登录校验、401 兜底。多用户(账号密码)与单用户(全局访问口令)两种模式。
import { defineStore } from 'pinia'
import { ApiError, setAuthBridge } from '@/api/client'
import * as systemApi from '@/api/modules/system'
import * as authApi from '@/api/modules/auth'
import * as adminApi from '@/api/modules/admin'
import * as profileApi from '@/api/modules/profile'
import { useAppStore } from './app'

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
    /** 当前账号仍在使用默认/弱密码,需要提醒修改 */
    mustChangePassword: false,
    /** 个人中心资料:展示名优先于用户名,头像 URL 自带版本破缓存 */
    displayName: '',
    avatarUrl: '',
    avatarVersion: 0,
    /** 首次启动向导是否还需要展示 */
    setupNeeded: false,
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
      this.mustChangePassword = false
      this.displayName = ''
      this.avatarUrl = ''
      this.avatarVersion = 0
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
              this.mustChangePassword = me.mustChangePassword ?? false
              this.displayName = me.displayName ?? ''
              this.avatarUrl = me.avatarUrl ?? ''
              this.avatarVersion = me.avatarVersion ?? 0
              localStorage.setItem(LS_USER, this.username)
              localStorage.setItem(LS_ROLE, this.role)
            } catch (err) {
              // 只有确认凭据失效(401)才清会话。网络抖动 / 超时 / 服务 5xx 时
              // token 依然有效,清掉会把在线用户误踢到登录页;这里只把连接标记为 down,
              // health 轮询恢复后会自动回填 ok。
              if (err instanceof ApiError && err.status === 401) {
                this.clearSession()
              } else if (!(err instanceof ApiError) || err.status === 0 || err.status >= 500) {
                useAppStore().conn = 'down'
              }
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
          await this.refreshSetup()
          this.ready = true
        })()
      }
      return initOnce
    },

    /** 读取首次启动向导状态(公开接口,登录前后都可调用)。 */
    async refreshSetup() {
      try {
        const st = await systemApi.setupStatus()
        this.setupNeeded = st.needsSetup
      } catch {
        /* 服务不可达时保持现状 */
      }
    },

    /** 个人中心改完资料/头像后同步顶栏;强制改密期间接口被拦,静默忽略。 */
    async refreshProfile() {
      if (!this.token) return
      try {
        const p = await profileApi.profileGet()
        this.displayName = p.displayName
        this.avatarUrl = p.avatarUrl
        this.avatarVersion = p.avatarVersion
        this.mustChangePassword = p.mustChangePassword
      } catch {
        /* 密码未改前服务端只放行改密,这里不报错 */
      }
    },

    /** 标记首次启动向导已完成。 */
    async completeSetup() {
      await systemApi.completeSetup()
      this.setupNeeded = false
    },

    /** 修改自己的密码;成功后清除「需改密」提醒。 */
    async changePassword(oldPassword: string, newPassword: string) {
      await adminApi.changeOwnPassword(oldPassword, newPassword)
      this.mustChangePassword = false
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
      this.mustChangePassword = r.mustChangePassword ?? false
      await this.refreshProfile()
      await this.refreshSetup()
    },

    async doLogout() {
      try {
        if (this.token) await authApi.logout()
      } catch {
        /* 忽略登出失败 */
      }
      this.clearSession()
    },

    /** 手动锁定(屏幕罩层,输入密码/口令解锁)。锁定即作废会话:
     *  单用户模式下口令本身就是 token,常驻存储等于锁了个寂寞;
     *  多用户模式同样清掉 token,unlock() 会重新登录换取新会话。 */
    lock() {
      this.locked = true
      this.token = ''
      localStorage.removeItem(LS_TOKEN)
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
      await this.refreshProfile()
      this.locked = false
    },

    handleUnauthorized() {
      this.clearSession()
      // 锁定期间 token 已被 lock() 清掉,后台残留请求的 401 不再把人踢到登录页
      // (罩层还在,unlock() 走重新认证);未锁定才跳登录。
      if (this.locked) return
      const cur = window.location.hash
      if (!cur.startsWith('#/login')) {
        window.location.hash = '#/login?reason=expired'
      }
    },
  },
})
