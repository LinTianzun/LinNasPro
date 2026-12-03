// 保险箱会话:vt 令牌(localStorage,服务端 TTL 管理)+ 状态。
import { defineStore } from 'pinia'
import * as vaultApi from '@/api/modules/vault'

const LS_VT = 'linnas_vault_token'
const LS_EXPIRES = 'linnas_vault_expires'

/** 本地令牌是否已过期(unix 秒)。服务端会滑动续期,但前端以最近一次
 *  status/unlock 拿到的 expires 为准,避免长期打开的页面一直显示已解锁。 */
function tokenExpired(): boolean {
  const exp = Number(localStorage.getItem(LS_EXPIRES) ?? 0)
  return exp > 0 && Math.floor(Date.now() / 1000) >= exp
}

export const useVaultStore = defineStore('vault', {
  state: () => ({
    vt: (() => {
      const t = localStorage.getItem(LS_VT) ?? ''
      if (t && tokenExpired()) {
        localStorage.removeItem(LS_VT)
        localStorage.removeItem(LS_EXPIRES)
        return ''
      }
      return t
    })(),
    exists: false,
    probed: false,
  }),
  getters: {
    unlocked: (s) => s.vt !== '' && !tokenExpired(),
  },
  actions: {
    async refreshStatus() {
      this.checkExpiry()
      try {
        const st = await vaultApi.vaultStatus(this.vt)
        this.exists = st.exists
        this.probed = true
        // 服务端返回 expires 说明令牌有效且已滑动续期,同步到本地。
        if (st.unlocked && st.expires && this.vt) {
          localStorage.setItem(LS_EXPIRES, String(st.expires))
        } else if (!st.unlocked && this.vt) {
          this.invalidate()
        }
      } catch {
        this.probed = true
      }
    },
    /** 页面重新可见时校验令牌:过期则自动锁定,不再拿失效令牌打请求。 */
    checkExpiry() {
      if (this.vt && tokenExpired()) this.invalidate()
    },
    async unlock(password: string): Promise<void> {
      const r = await vaultApi.vaultUnlock(password)
      this.vt = r.token
      localStorage.setItem(LS_VT, r.token)
      localStorage.setItem(LS_EXPIRES, String(r.expires))
    },
    async lock() {
      try {
        await vaultApi.vaultLock()
      } catch {
        /* 忽略 */
      }
      this.vt = ''
      localStorage.removeItem(LS_VT)
      localStorage.removeItem(LS_EXPIRES)
    },
    /** 令牌失效(401 / 过期)时清空 */
    invalidate() {
      this.vt = ''
      localStorage.removeItem(LS_VT)
      localStorage.removeItem(LS_EXPIRES)
    },
  },
})
