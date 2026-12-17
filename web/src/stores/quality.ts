// 「视频画质增强」前端状态:可用档位 / 当前档位 / 滤镜预览参数 / loading。
//
// 说明:
//   - 播放器打开视频时默认从 original(原画直出、不带 profile)起播,不自动套用 defaultProfile(见 §5.1);
//     管理员把 defaultProfile 改成别的档位只影响「未显式指定档位」的客户端(如 Android 首查)。
//   - 滤镜预览参数只存在于内存,不改档位、不写服务端、不落盘(纯 CSS 预览,§5.3)。
//   - 档位加载失败不阻断播放:profiles 为空时播放器仍按 original 直出。
import { defineStore } from 'pinia'
import { qualityAvailable, type PublicQualityProfile, type QualityClient } from '@/api/modules/quality'
import {
  FILTER_DEFAULTS,
  buildStreamSrc,
  clampFilterValue,
  paramsToCss,
  type FilterKind,
  type FilterParams,
} from '@/lib/qualityFilters'

export const ORIGINAL_PROFILE_ID = 'original'

/** 同一时刻只允许一个在途加载:PlayerModal 与筛选面板可能同时触发。 */
let pendingLoad: Promise<void> | null = null
let pendingClient: QualityClient = 'pc'
let loadSeq = 0

function freshFilters(): Record<FilterKind, number> {
  return { ...FILTER_DEFAULTS }
}

export const useQualityStore = defineStore('quality', {
  state: () => ({
    /** 服务端返回的可用档位(已按角色/clients/启用/依赖过滤)。 */
    profiles: [] as PublicQualityProfile[],
    /** 服务端下发的默认档位(种子为 original)。 */
    defaultProfile: ORIGINAL_PROFILE_ID,
    /** 当前播放档位;打开新视频时复位为 original。 */
    currentProfileId: ORIGINAL_PROFILE_ID,
    /** 滤镜预览参数(仅本网页 CSS 预览,不写服务端)。 */
    previewFilters: freshFilters() as Record<FilterKind, number>,
    loading: false,
    loaded: false,
    /** AI 超分是否可用(§6.3)。P0 不做 AI 超分(Q8):除非服务端明确下发可用的 AI 档,否则恒 false。 */
    superResAvailable: false,
    /** 最近一次加载失败的用户提示;加载失败不影响原画播放。 */
    error: '',
  }),
  getters: {
    /** 可勾选的档位(available !== false)。 */
    selectableProfiles(state): PublicQualityProfile[] {
      return state.profiles.filter((p) => p.available !== false)
    },
    currentProfile(state): PublicQualityProfile | null {
      return state.profiles.find((p) => p.id === state.currentProfileId) ?? null
    },
    /** 当前档位的服务端 note(菜单/状态提示用)。 */
    currentNote(): string {
      return this.currentProfile?.note ?? ''
    },
    /** 当前预览参数映射出的 CSS filter 字符串(空串 = 无滤镜)。 */
    previewCss(state): string {
      return paramsToCss(state.previewFilters)
    },
    /** 是否有任何非中性预览参数(「重置」按钮置灰判断)。 */
    hasPreview(state): boolean {
      return (Object.keys(FILTER_DEFAULTS) as FilterKind[]).some(
        (k) => state.previewFilters[k] !== FILTER_DEFAULTS[k],
      )
    },
  },
  actions: {
    /** 拉取可用档位;并发调用共享同一个在途请求,失败不抛出(只记录 error)。 */
    load(client: QualityClient = 'pc'): Promise<void> {
      if (pendingLoad && pendingClient === client) return pendingLoad
      const seq = ++loadSeq
      pendingClient = client
      this.loading = true
      this.error = ''
      const p = (async () => {
        try {
          const r = await qualityAvailable(client)
          // 乱序响应保护:旧请求晚到时不得覆盖新列表。
          if (seq !== loadSeq) return
          this.profiles = Array.isArray(r.profiles) ? r.profiles : []
          this.defaultProfile = r.defaultProfile || ORIGINAL_PROFILE_ID
          this.loaded = true
          this.superResAvailable = this.profiles.some(
            (p) => p.superRes?.mode === 'ai' && p.available !== false,
          )
          // 当前档位失效(被禁用/删除/不适用)时回退:优先原画,其次第一个可用档。
          const stillOk = this.profiles.some((p) => p.id === this.currentProfileId && p.available !== false)
          if (!stillOk) {
            const fallback =
              this.profiles.find((p) => p.id === ORIGINAL_PROFILE_ID && p.available !== false) ??
              this.profiles.find((p) => p.available !== false)
            this.currentProfileId = fallback?.id ?? ORIGINAL_PROFILE_ID
          }
        } catch (e) {
          this.error = e instanceof Error ? e.message : '读取画质档位失败'
        } finally {
          if (seq !== loadSeq) return
          this.loading = false
          pendingLoad = null
        }
      })()
      pendingLoad = p
      return p
    },

    /** 已加载过就跳过(用于播放器打开时的一次性拉取);失败后下次调用会重试。 */
    async ensureLoaded(client: QualityClient = 'pc'): Promise<void> {
      if (this.loaded) return
      await this.load(client)
    },

    /** 切档:只允许切到服务端声明可用的档位;不存在/不可用返回 false 且不改状态。 */
    setProfile(id: string): boolean {
      const p = this.profiles.find((it) => it.id === id)
      if (!p || p.available === false) return false
      this.currentProfileId = id
      return true
    },

    /** 新视频/关窗时复位:回到原画,清空 CSS 预览参数。 */
    resetForNewVideo(): void {
      this.currentProfileId = ORIGINAL_PROFILE_ID
      this.previewFilters = freshFilters()
    },

    setPreviewFilter(kind: FilterKind, value: number): void {
      this.previewFilters[kind] = clampFilterValue(kind, value)
    },

    setPreviewParams(params: FilterParams): void {
      for (const kind of Object.keys(params) as FilterKind[]) {
        const v = params[kind]
        if (typeof v === 'number') this.previewFilters[kind] = clampFilterValue(kind, v)
      }
    },

    resetPreviewFilters(): void {
      this.previewFilters = freshFilters()
    },

    /** 当前档位下的视频流地址(original 省略 profile)。 */
    streamSrc(vpath: string, profileId?: string, t?: number): string {
      return buildStreamSrc(vpath, profileId ?? this.currentProfileId, t === undefined ? {} : { t })
    },
  },
})
