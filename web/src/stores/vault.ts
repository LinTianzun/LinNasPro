// 保险箱会话:vt 令牌(localStorage,服务端 TTL 管理)+ 状态。
import { defineStore } from 'pinia'
import * as vaultApi from '@/api/modules/vault'

const LS_VT = 'linnas_vault_token'

export const useVaultStore = defineStore('vault', {
  state: () => ({
    vt: localStorage.getItem(LS_VT) ?? '',
    exists: false,
    probed: false,
  }),
  getters: {
    unlocked: (s) => s.vt !== '',
  },
  actions: {
    async refreshStatus() {
      try {
        const st = await vaultApi.vaultStatus()
        this.exists = st.exists
        this.probed = true
        // 服务端已解锁(例如其它页面解锁过)但本地无令牌的情况少见;令牌只在本地
      } catch {
        this.probed = true
      }
    },
    async unlock(password: string): Promise<void> {
      const r = await vaultApi.vaultUnlock(password)
      this.vt = r.token
      localStorage.setItem(LS_VT, r.token)
    },
    async lock() {
      try {
        await vaultApi.vaultLock()
      } catch {
        /* 忽略 */
      }
      this.vt = ''
      localStorage.removeItem(LS_VT)
    },
    /** 令牌失效(401)时清空 */
    invalidate() {
      this.vt = ''
      localStorage.removeItem(LS_VT)
    },
  },
})
