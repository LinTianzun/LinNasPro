// 保险箱会话:vt 令牌(localStorage,服务端 TTL 管理)+ 状态。
import { defineStore } from 'pinia'
import * as vaultApi from '@/api/modules/vault'
import type { VaultTask } from '@/api/modules/vault'
import { PollBackoff } from '@/lib/poll'

const LS_VT = 'linnas_vault_token'
const LS_EXPIRES = 'linnas_vault_expires'

/** 保险箱后台任务类型:页内进度条对所有类型共用同一个展示槽位。 */
export const VAULT_TASK_KINDS = ['import', 'export', 'move', 'copy'] as const

/** 保险箱后台任务的中文标签(如「导出保险箱(3 项)」)。 */
export function vaultTaskLabel(kind: string, count: number): string {
  const name =
    kind === 'export' ? '导出保险箱' : kind === 'move' ? '移动保险箱' : kind === 'copy' ? '复制保险箱' : '移入保险箱'
  return `${name}(${count} 项)`
}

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
    /** 当前 vt 的服务端过期时间(unix 秒),页头据此显示会话倒计时。 */
    expiresAt: Number(localStorage.getItem(LS_EXPIRES) ?? 0) || 0,
    /** 保险箱内是否仍有旧明文/旧容器;解锁后后台检查一次,页头据此显示「加密旧文件」。 */
    legacyFiles: 0,
    // 移入保险箱的后台任务(异步导入):保险箱页底部进度条据此渲染。
    importTask: null as null | { id: string; label: string; total: number; done: number; state: string; error: string[] },
    // 轮询定时器:接续挂载时复用,避免多个定时器叠加
    importTimer: null as null | ReturnType<typeof setTimeout>,
    /**
     * 接续检查的延迟定时器(与 importTimer 区分:只用于页面重新挂载后的 400ms 探测)。
     */
    attachTimer: null as null | ReturnType<typeof setTimeout>,
    /** 最近一次 refreshStatus 成功时间(毫秒),快速切页时复用,避免重复打接口。 */
    lastStatusAt: 0,
  }),
  getters: {
    unlocked: (s) => s.vt !== '' && !tokenExpired(),
  },
  actions: {
    async refreshStatus(force = false) {
      this.checkExpiry()
      if (!force && this.probed && this.lastStatusAt && Date.now() - this.lastStatusAt < 1500) return
      try {
        const st = await vaultApi.vaultStatus(this.vt)
        this.lastStatusAt = Date.now()
        this.exists = st.exists
        this.probed = true
        // 服务端返回 expires 说明令牌有效且已滑动续期,同步到本地。
        if (st.unlocked && st.expires && this.vt) {
          localStorage.setItem(LS_EXPIRES, String(st.expires))
          this.expiresAt = st.expires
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
      this.lastStatusAt = 0
      localStorage.setItem(LS_VT, r.token)
      localStorage.setItem(LS_EXPIRES, String(r.expires))
      this.expiresAt = r.expires
    },
    async lock() {
      try {
        await vaultApi.vaultLock()
      } catch {
        /* 忽略 */
      }
      this.vt = ''
      this.expiresAt = 0
      this.legacyFiles = 0
      this.lastStatusAt = 0
      localStorage.removeItem(LS_VT)
      localStorage.removeItem(LS_EXPIRES)
    },
    /** 令牌失效(401 / 过期)时清空 */
    invalidate() {
      this.vt = ''
      this.expiresAt = 0
      this.legacyFiles = 0
      this.lastStatusAt = 0
      localStorage.removeItem(LS_VT)
      localStorage.removeItem(LS_EXPIRES)
    },
    /** 轮询异步导入任务直到终态;每 700ms 刷新一次 importTask(底部进度条据此渲染)。
     *  返回终态任务快照;任务被清理/令牌失效时返回 null。 */
    async startImportPoll(taskId: string, label: string): Promise<VaultTask | null> {
      const vt = this.vt
      this.importTask = { id: taskId, label, total: 0, done: 0, state: 'pending', error: [] }
      let last: VaultTask | null = null
      const backoff = new PollBackoff(700)
      let ok = true
      for (let i = 0; i < 2400; i++) {
        // T-07/P-3:页面隐藏拉长到 3s(最大等待仍 ~28 分钟);连续失败指数退避,
        // 回到前台立即恢复快节奏刷新进度条。
        const hidden = document.visibilityState === 'hidden'
        const delay = backoff.next(hidden, ok)
        if (i > 0) await new Promise((r) => setTimeout(r, delay))
        ok = true
        let t: VaultTask | null = null
        try {
          const r = await vaultApi.vaultTasksList(vt)
          t = (r.tasks ?? []).find((x) => x.id === taskId) ?? null
        } catch {
          ok = false
          break
        }
        if (!t) break
        last = t
        this.importTask = {
          id: t.id,
          label,
          total: t.totalBytes ?? 0,
          done: t.doneBytes ?? 0,
          state: t.state,
          error: t.errors ?? [],
        }
        if (t.state === 'done' || t.state === 'failed' || t.state === 'canceled') {
          if (this.importTimer) clearTimeout(this.importTimer)
          this.importTimer = null
          break
        }
      }
      return last
    },
    stopImportPoll() {
      if (this.importTimer) clearTimeout(this.importTimer)
      this.importTimer = null
      this.importTask = null
    },
    /** 接续:页面(重新)打开时从服务端拉任务列表,挂上最近一个未结束的保险箱任务并继续轮询。
     *  服务端任务本来就落盘,进程重启后 running 已恢复为 pending 自动续跑。 */
    attachImportTask() {
      if (this.importTask || !this.vt || this.importTimer || this.attachTimer) return
      const vt = this.vt
      this.attachTimer = setTimeout(async () => {
        this.attachTimer = null
        try {
          const r = await vaultApi.vaultTasksList(vt)
          const t = (r.tasks ?? []).find(
            (x) => (VAULT_TASK_KINDS as readonly string[]).includes(x.kind) && ['pending', 'running', 'paused'].includes(x.state),
          )
          if (!t) return
          void this.startImportPoll(t.id, vaultTaskLabel(t.kind, t.items?.length ?? 0))
        } catch {
          /* 令牌失效等:不挂 */
        }
      }, 400)
    },
    /** 组件卸载时取消尚未触发的接续探测,避免频繁切页叠加请求。 */
    detachImportTask() {
      if (this.attachTimer) clearTimeout(this.attachTimer)
      this.attachTimer = null
    },
    /** 暂停任务:乐观更新状态,轮询继续(服务端条目边界停下)。 */
    async pauseImport() {
      const t = this.importTask
      if (!t) return
      try {
        await vaultApi.vaultTaskPause(this.vt, t.id)
        t.state = 'paused'
      } catch {
        /* 失败时下次轮询会纠正 */
      }
    },
    /** 继续任务:服务端放回待处理并唤醒队列,轮询继续。 */
    async resumeImport() {
      const t = this.importTask
      if (!t) return
      try {
        await vaultApi.vaultTaskResume(this.vt, t.id)
        t.state = 'pending'
      } catch {
        /* 失败时下次轮询会纠正 */
      }
    },
  },
})
