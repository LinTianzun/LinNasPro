// 保险箱的初始化 / 解锁 / 改密 / 旧容器迁移 / 新建文件夹 / 删除(第6批从 VaultView 抽出,纯搬移无行为变更)
import type { Ref } from 'vue'
import { toast } from '@/stores/toast'
import { VAULT_ADMIN_NOTICE, vaultAdminSurfaceAllowed } from '@/lib/vaultAdminGates'
import {
  vaultChangePassword,
  vaultDelete,
  vaultMigrate,
  vaultMkdir,
  vaultSeriesRemove,
  vaultSetup,
  type VaultEntry,
  type VaultMigratePlan,
  type VaultSeriesItem,
} from '@/api/modules/vault'

interface VaultSessionDeps {
  auth: { readonly isAdmin: boolean }
  vault: {
    readonly vt: string
    unlock: (pw: string) => Promise<unknown>
    lock: () => Promise<unknown>
    refreshStatus: () => Promise<unknown>
  }
  pw: Ref<string>
  pw2: Ref<string>
  busy: Ref<boolean>
  pwErr: Ref<string>
  chpwOpen: Ref<boolean>
  oldPw: Ref<string>
  newPw: Ref<string>
  migrateOpen: Ref<boolean>
  migratePlan: Ref<VaultMigratePlan | null>
  migrating: Ref<boolean>
  mkdirOpen: Ref<boolean>
  mkdirName: Ref<string>
  delConfirm: Ref<VaultEntry | null>
  joinRel: (name: string) => string
  load: () => Promise<unknown>
  loadFlat: () => Promise<unknown>
  loadSeries: () => Promise<unknown>
  series: Ref<VaultSeriesItem[]>
  replaceSeries: (next: VaultSeriesItem) => void
}

export function useVaultSession(deps: VaultSessionDeps) {
  const {
    auth,
    vault,
    pw,
    pw2,
    busy,
    pwErr,
    chpwOpen,
    oldPw,
    newPw,
    migrateOpen,
    migratePlan,
    migrating,
    mkdirOpen,
    mkdirName,
    delConfirm,
    joinRel,
    load,
    loadFlat,
    loadSeries,
    series,
    replaceSeries,
  } = deps

  // ---------- 初始化 / 解锁 ----------
  async function doSetup() {
    // 创建保险箱仅管理员可执行;非管理员看不到表单,这里再兜一层早退。
    if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'setup')) {
      pwErr.value = `创建保险箱是管理员专属操作,${VAULT_ADMIN_NOTICE}`
      return
    }
    if (pw.value.length < 4) {
      pwErr.value = '密码至少 4 位'
      return
    }
    if (pw.value !== pw2.value) {
      pwErr.value = '两次输入的密码不一致'
      return
    }
    busy.value = true
    pwErr.value = ''
    try {
      await vaultSetup(pw.value)
      toast('保险箱已创建,请解锁', 'ok')
      pw.value = ''
      pw2.value = ''
      await vault.refreshStatus()
    } catch (e) {
      pwErr.value = e instanceof Error ? e.message : '创建失败'
    } finally {
      busy.value = false
    }
  }

  async function doUnlock() {
    busy.value = true
    pwErr.value = ''
    try {
      await vault.unlock(pw.value)
      pw.value = ''
    } catch (e) {
      pwErr.value = e instanceof Error ? e.message : '解锁失败'
    } finally {
      busy.value = false
    }
  }

  async function doChpw() {
    // 修改保险箱密码仅管理员可执行;非管理员既看不到入口,也点不动。
    if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'chpw')) {
      pwErr.value = `修改保险箱密码是管理员专属操作,${VAULT_ADMIN_NOTICE}`
      return
    }
    if (newPw.value.length < 4) {
      pwErr.value = '新密码至少 4 位'
      return
    }
    busy.value = true
    pwErr.value = ''
    try {
      await vaultChangePassword(oldPw.value, newPw.value)
      toast('密码已修改,请重新解锁', 'ok')
      chpwOpen.value = false
      oldPw.value = ''
      newPw.value = ''
      await vault.lock()
    } catch (e) {
      pwErr.value = e instanceof Error ? e.message : '修改失败'
    } finally {
      busy.value = false
    }
  }

  // ---------- 操作 ----------
  async function startMigrate() {
    // 迁移旧容器仅管理员可执行;非管理员看不到入口,这里再兜一层早退。
    if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate')) {
      toast(`加密旧文件是管理员专属操作,${VAULT_ADMIN_NOTICE}`, 'err')
      return
    }
    try {
      const r = (await vaultMigrate(vault.vt, false)) as VaultMigratePlan
      if (!r.files) {
        toast('没有需要加密的文件', 'ok')
        return
      }
      migratePlan.value = r
      migrateOpen.value = true
    } catch (e) {
      toast(e instanceof Error ? e.message : '扫描失败', 'err')
    }
  }

  async function doMigrate() {
    if (!vaultAdminSurfaceAllowed(auth.isAdmin, 'migrate')) {
      toast(`加密旧文件是管理员专属操作,${VAULT_ADMIN_NOTICE}`, 'err')
      return
    }
    migrating.value = true
    try {
      const r = (await vaultMigrate(vault.vt, true)) as { migrated: number; failed: number; errors: string[] }
      if (r.failed) toast(`已加密 ${r.migrated} 个,失败 ${r.failed} 个:${r.errors[0] ?? ''}`, 'err')
      else toast(`已加密 ${r.migrated} 个文件`, 'ok')
      migrateOpen.value = false
      migratePlan.value = null
      await load()
    } catch (e) {
      toast(e instanceof Error ? e.message : '加密失败', 'err')
    } finally {
      migrating.value = false
    }
  }

  async function doMkdir() {
    const name = mkdirName.value.trim()
    if (!name) return
    try {
      await vaultMkdir(vault.vt, joinRel(name))
      mkdirOpen.value = false
      mkdirName.value = ''
      toast('已创建文件夹', 'ok')
      await load()
    } catch (e) {
      toast(e instanceof Error ? e.message : '创建失败', 'err')
    }
  }

  async function doDelete() {
    const e = delConfirm.value
    delConfirm.value = null
    if (!e) return
    try {
      await vaultDelete(vault.vt, e.path)
      toast('已删除', 'ok')
      // 保险箱里删掉的东西要从「我的系列」的记录里一起摘掉:系列条目是按路径渲染的,
      // 记录还在就会合成一条指向已删文件的空条目,看起来像「删了没刷新」。
      const key = `/${e.path.replace(/^\/+/, '')}`
      for (const it of [...series.value]) {
        const hit = it.paths.filter((p) => {
          const q = `/${p.replace(/^\/+/, '')}`
          return q === key || q === `${key}/` || q.startsWith(`${key}/`) || q === key.replace(/\/+$/, '')
        })
        if (!hit.length) continue
        try {
          replaceSeries(await vaultSeriesRemove(vault.vt, it.id, hit))
        } catch {
          /* 系列同步失败不影响删除本身 */
        }
      }
      // 系列视图的条目来自扁平清单(flat),目录视图来自 load();两边都刷,系列元数据顺带回读,
      // 否则删完这一行还在,只有整页刷新才生效。
      await Promise.all([load(), loadFlat(), loadSeries()])
    } catch (err) {
      toast(err instanceof Error ? err.message : '删除失败', 'err')
    }
  }

  return { doSetup, doUnlock, doChpw, startMigrate, doMigrate, doMkdir, doDelete }
}