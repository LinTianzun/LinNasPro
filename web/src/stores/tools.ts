// 「外置工具生态」前端状态:管理端条目 / 预设库 / 表单 schema + 播放器入口的可用工具。
//
// 说明:
//   - manage(条目/预设/schema)只有 admin 能拉,普通用户拿 403 是正常路径,不当错误弹提示;
//   - available 是任意登录角色都能拉的「当前端可用工具」,excluded[] 只用于**解释**不适用原因;
//   - 并发加载共享在途 Promise + 序号保护:设置页与播放器可能同时触发,旧响应不得覆盖新列表;
//   - 写操作(创建/更新/启停/删除/从预设添加)成功后以服务端返回为准,并让 available 失效重拉,
//     这样播放器「更多」面板不用手动刷新就能看到新条目。
import { defineStore } from 'pinia'
import {
  activateTool,
  createTool,
  deleteTool,
  fromPreset as fromPresetApi,
  getSchema,
  listPresets,
  listTools,
  listToolsAvailable,
  toggleTool,
  updateTool,
  type ActivateResp,
  type AvailableResult,
  type PublicTool,
  type ToolClient,
  type ToolEntry,
  type ToolEntryInput,
  type ToolPreset,
  type ToolsSchemaResponse,
  type ToolsSettings,
} from '@/api/modules/tools'

interface Pending<T> {
  key: string
  p: Promise<T>
}

/** 单调递增的请求序号:防止设置页与播放器并发加载时旧响应回写。 */
let manageSeq = 0
let availableSeq = 0
let pendingManage: Pending<void> | null = null
let pendingAvailable: Pending<void> | null = null

function errText(e: unknown, fallback: string): string {
  return e instanceof Error && e.message ? e.message : fallback
}

export const useToolsStore = defineStore('tools', {
  state: () => ({
    /** 管理端条目(含 command 等敏感字段,仅 admin 接口返回)。 */
    tools: [] as ToolEntry[],
    /** 设置项:受限命令总开关等。 */
    settings: null as ToolsSettings | null,
    /** 内嵌预设库(只读)。 */
    presets: [] as ToolPreset[],
    presetVersion: 0,
    /** 动态表单契约 + 能力标签目录。 */
    schema: null as ToolsSchemaResponse | null,
    /** 当前端可用工具(播放器入口)。 */
    available: [] as PublicTool[],
    /** 不适用但需要解释的条目(服务端文案,前端原样渲染)。 */
    excluded: [] as PublicTool[],
    serverLocal: false,
    /** 最近一次拉取 available 的端。 */
    availableClient: 'pc' as ToolClient,

    manageLoading: false,
    availableLoading: false,
    manageLoaded: false,
    availableLoaded: false,
    saving: false,
    manageError: '',
    availableError: '',
  }),
  getters: {
    /** 已添加来源预设 id(预设库卡片的「已添加」态)。 */
    addedPresetIds(state): Set<string> {
      const ids = new Set<string>()
      for (const t of state.tools) {
        if (t.presetId) ids.add(t.presetId)
      }
      return ids
    },
    enabledCount(state): number {
      return state.tools.filter((t) => t.enabled).length
    },
    /** 表单字段列表:给定激活模式。 */
    fieldsOfMode(state): (mode: string) => ToolsSchemaResponse['schemas'][number]['fields'] {
      return (mode: string) => state.schema?.schemas.find((s) => s.mode === mode)?.fields ?? []
    },
    /** 预设按 riskLevel 之外的稳定顺序(服务端下发顺序)展示,这里只做 id 去重兜底。 */
    presetList(state): ToolPreset[] {
      const seen = new Set<string>()
      return state.presets.filter((p) => {
        if (seen.has(p.id)) return false
        seen.add(p.id)
        return true
      })
    },
  },
  actions: {
    // ---------- 管理端 ----------

    /** 拉取条目 + 预设 + schema;`force` 可跳过缓存。并发调用共享同一个在途请求。 */
    async loadManage(force = false): Promise<void> {
      if (!force && this.manageLoaded) return
      if (pendingManage && (!force || pendingManage.key === 'all')) return pendingManage.p
      const seq = ++manageSeq
      this.manageLoading = true
      this.manageError = ''
      const p = (async () => {
        try {
          const [list, presets, schema] = await Promise.all([listTools(), listPresets(), getSchema()])
          if (seq !== manageSeq) return
          this.tools = Array.isArray(list.tools) ? list.tools : []
          this.settings = list.settings ?? null
          this.presets = Array.isArray(presets.presets) ? presets.presets : []
          this.presetVersion = presets.presetVersion ?? 0
          this.schema = schema
          this.manageLoaded = true
        } catch (e) {
          if (seq !== manageSeq) return
          this.manageError = errText(e, '读取外置工具失败')
        } finally {
          if (seq === manageSeq) {
            this.manageLoading = false
            pendingManage = null
          }
        }
      })()
      pendingManage = { key: 'all', p }
      return p
    },

    /** 写操作统一入口:成功后把返回条目写回列表,并让 available 失效。 */
    async applyWrite(fn: () => Promise<{ tool?: ToolEntry }>, fallback: string): Promise<ToolEntry | null> {
      this.saving = true
      this.manageError = ''
      try {
        const r = await fn()
        if (r?.tool) this.putTool(r.tool)
        this.availableLoaded = false
        return r?.tool ?? null
      } catch (e) {
        this.manageError = errText(e, fallback)
        throw e
      } finally {
        this.saving = false
      }
    },

    putTool(tool: ToolEntry): void {
      const i = this.tools.findIndex((t) => t.id === tool.id)
      if (i >= 0) this.tools.splice(i, 1, tool)
      else this.tools.push(tool)
    },

    create(input: ToolEntryInput): Promise<ToolEntry | null> {
      return this.applyWrite(() => createTool(input), '创建工具失败')
    },

    update(input: ToolEntryInput & { id: string }): Promise<ToolEntry | null> {
      return this.applyWrite(() => updateTool(input), '保存工具失败')
    },

    async remove(id: string): Promise<void> {
      this.saving = true
      this.manageError = ''
      try {
        await deleteTool(id)
        this.tools = this.tools.filter((t) => t.id !== id)
        this.availableLoaded = false
      } catch (e) {
        this.manageError = errText(e, '删除工具失败')
        throw e
      } finally {
        this.saving = false
      }
    },

    /** 启停:乐观更新失败时回滚,避免开关卡在错误状态。 */
    async toggle(id: string, enabled: boolean): Promise<boolean> {
      const t = this.tools.find((it) => it.id === id)
      const before = t?.enabled
      if (t) t.enabled = enabled
      try {
        const r = await toggleTool(id, enabled)
        if (t) t.enabled = typeof r?.enabled === 'boolean' ? r.enabled : enabled
        this.availableLoaded = false
        return true
      } catch (e) {
        if (t && typeof before === 'boolean') t.enabled = before
        this.manageError = errText(e, '切换启用状态失败')
        return false
      }
    },

    /** 从预设一键添加;重复添加由服务端返回 409(presetlib_already_added),错误抛给调用方展示。 */
    fromPreset(presetId: string): Promise<ToolEntry | null> {
      return this.applyWrite(() => fromPresetApi(presetId), '从预设添加失败')
    },

    // ---------- 播放器入口(任意登录角色) ----------

    /** 拉取当前端可用工具;失败只记录 error,不阻断播放器。 */
    async loadAvailable(client: ToolClient = 'pc', force = false): Promise<void> {
      if (!force && this.availableLoaded && this.availableClient === client) return
      if (pendingAvailable && pendingAvailable.key === client) return pendingAvailable.p
      const seq = ++availableSeq
      this.availableLoading = true
      this.availableError = ''
      const p = (async () => {
        try {
          const r: AvailableResult = await listToolsAvailable(client)
          if (seq !== availableSeq) return
          this.available = Array.isArray(r.tools) ? r.tools : []
          this.excluded = Array.isArray(r.excluded) ? r.excluded : []
          this.serverLocal = r.serverLocal === true
          this.availableClient = client
          this.availableLoaded = true
        } catch (e) {
          if (seq !== availableSeq) return
          this.availableError = errText(e, '读取可用工具失败')
        } finally {
          if (seq === availableSeq) {
            this.availableLoading = false
            pendingAvailable = null
          }
        }
      })()
      pendingAvailable = { key: client, p }
      return p
    },

    async ensureAvailable(client: ToolClient = 'pc'): Promise<void> {
      if (this.availableLoaded && this.availableClient === client) return
      await this.loadAvailable(client)
    },

    /** 激活:透传给服务端,按返回的 kind 分派(A 指引 / B 深链 / C 转码流 / C 命令)。 */
    activate(id: string, vpath: string, client: ToolClient = 'pc', presetId?: string): Promise<ActivateResp> {
      return activateTool(id, vpath, client, presetId)
    },
  },
})
