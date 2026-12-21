// 「视频画质增强」前端状态:可用档位 / 当前档位 / 滤镜预览参数 / loading / 弱网建议。
//
// 说明:
//   - 播放器打开视频时默认从 original(原画直出、不带 profile)起播,不自动套用 defaultProfile(见 §5.1);
//     管理员把 defaultProfile 改成别的档位只影响「未显式指定档位」的客户端(如 Android 首查)。
//   - 用户在本机记住上次选过的档位(task-6):setProfile 成功即持久化,
//     新视频(resetForNewVideo)与首次 load 在仍是原画时回退用记忆档位;
//     服务端已不再提供该档位时静默回到原画。
//   - 弱网只做「建议」:lowProfileSuggestion 供播放器展示 NetworkSuggestBanner,绝不自动切档。
//   - 滤镜预览参数只存在于内存,不改档位、不写服务端、不落盘(纯 CSS 预览,§5.3);
//     暗角没有 CSS filter 等价物,由 previewVignette 单独给遮罩层用。
//   - 档位加载失败不阻断播放:profiles 为空时播放器仍按 original 直出。
import { defineStore } from 'pinia'
import { qualityAvailable, type PublicQualityProfile, type QualityClient } from '@/api/modules/quality'
import {
  FILTER_DEFAULTS,
  buildStreamSrc,
  clampFilterValue,
  isFilterOnlyProfile,
  paramsToCss,
  paramsToVignette,
  presetsFromProfiles,
  type FilterKind,
  type FilterParams,
  type FilterPreset,
} from '@/lib/qualityFilters'
import { isWeakNetworkConnection, pickLowProfile, LOW_DATA_PROFILE_IDS } from '@/lib/networkQuality'
import { lsGet, lsSet } from '@/lib/safeStorage'

export const ORIGINAL_PROFILE_ID = 'original'

/** 本机记忆的上次档位的 localStorage 键。 */
export const PROFILE_MEMORY_KEY = 'linnas.quality.lastProfile'

/** 同一时刻只允许一个在途加载:PlayerModal 与筛选面板可能同时触发。 */
let pendingLoad: Promise<void> | null = null
let pendingClient: QualityClient = 'pc'
let loadSeq = 0

function freshFilters(): Record<FilterKind, number> {
  return { ...FILTER_DEFAULTS }
}

/** 读取本机记忆的档位;不存在或存储不可用时返回空串。 */
function readRememberedProfile(): string {
  return lsGet(PROFILE_MEMORY_KEY, '').trim()
}

/** 写本机记忆;失败静默(存储不可用时只是不记忆)。 */
function rememberProfile(id: string): void {
  if (!id) return
  lsSet(PROFILE_MEMORY_KEY, id)
}

export const useQualityStore = defineStore('quality', {
  state: () => ({
    /** 服务端返回的可用档位(已按角色/clients/启用/依赖过滤)。 */
    profiles: [] as PublicQualityProfile[],
    /** 服务端下发的默认档位(种子为 original)。 */
    defaultProfile: ORIGINAL_PROFILE_ID,
    /** 当前播放档位;打开新视频时复位为记忆档位(无记忆则 original)。 */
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
    /** 清晰度菜单可选项:剔除纯滤镜档(preset-* / filter-*)与不可用项。 */
    clarityProfiles(state): PublicQualityProfile[] {
      return state.profiles.filter((p) => p.available !== false && !isFilterOnlyProfile(p))
    },
    /** 服务端下发的内置滤镜预设(仅带 preset 标记的纯滤镜档);为空时滤镜面板回退本地预设。 */
    filterPresets(state): FilterPreset[] {
      return presetsFromProfiles(state.profiles)
    },
    /** 当前实际生效的清晰度档位 id:若当前是纯滤镜档,清晰度视为原画(保留源分辨率)。 */
    currentClarityProfileId(state): string {
      const hit = state.profiles.find((p) => p.id === state.currentProfileId)
      if (hit && isFilterOnlyProfile(hit)) return ORIGINAL_PROFILE_ID
      return state.currentProfileId
    },
    currentProfile(state): PublicQualityProfile | null {
      return state.profiles.find((p) => p.id === state.currentProfileId) ?? null
    },
    /** 当前档位的服务端 note(菜单/状态提示用)。 */
    currentNote(): string {
      return this.currentProfile?.note ?? ''
    },
    /**
     * 当前档位的展示名:服务端下发的 label;未加载/加载失败时回退档位 id 本身。
     * 不在这里拼中文——档位叫什么由服务端（profiles.json / 种子）唯一决定。
     */
    currentLabel(state): string {
      // 当前是纯滤镜档时,清晰度仍按原画显示:底栏清晰度按钮不该冒出滤镜名。
      const filt = state.profiles.find((p) => p.id === state.currentProfileId)
      const id = filt && isFilterOnlyProfile(filt) ? ORIGINAL_PROFILE_ID : state.currentProfileId
      const hit = state.profiles.find((p) => p.id === id)
      const label = (hit?.label ?? '').trim()
      return label || id
    },
    /** 当前预览参数映射出的 CSS filter 字符串(空串 = 无滤镜)。 */
    previewCss(state): string {
      return paramsToCss(state.previewFilters)
    },
    /** 预览参数里的暗角强度(0–1),给播放器的径向渐变遮罩层用。 */
    previewVignette(state): number {
      return paramsToVignette(state.previewFilters)
    },
    /** 是否有任何非中性预览参数(「重置」按钮置灰判断)。 */
    hasPreview(state): boolean {
      return (Object.keys(FILTER_DEFAULTS) as FilterKind[]).some(
        (k) => state.previewFilters[k] !== FILTER_DEFAULTS[k],
      )
    },
    /**
     * 弱网建议切换的低流量档;不满足条件(未加载/非弱网/已是低流量档/没有可用候选)时为 null。
     * 只用于展示提示,是否切换由用户决定。
     */
    lowProfileSuggestion(state): PublicQualityProfile | null {
      if (!state.loaded) return null
      if (!isWeakNetworkConnection()) return null
      // 弱网建议只挑清晰度档位,不把纯滤镜档当低流量档推荐。
      if (LOW_DATA_PROFILE_IDS.includes(this.currentClarityProfileId)) return null
      const usable = state.profiles.filter((p) => p.available !== false && !isFilterOnlyProfile(p))
      const id = pickLowProfile(usable, this.currentClarityProfileId)
      return id ? (usable.find((p) => p.id === id) ?? null) : null
    },
  },
  actions: {
    /**
     * 拉取可用档位;并发调用共享同一个在途请求,失败不抛出(只记录 error)。
     * force = true 用于刚创建/删除档位后强制刷新:忽略在途旧请求的共享结果并让它作废,
     * 避免服务端刚生成的滤镜档位(filter-*)因命中「滤镜创建前发出的旧请求」而不在列表里。
     */
    load(client: QualityClient = 'pc', force = false): Promise<void> {
      if (!force && pendingLoad && pendingClient === client) return pendingLoad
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
          // 当前档位失效(被禁用/删除/不适用)时回退:
          // 优先本机记忆且仍可用的「清晰度」档位,其次原画,最后第一个可用清晰度档。
          const usable = this.profiles.filter((p) => p.available !== false)
          const clarityUsable = usable.filter((p) => !isFilterOnlyProfile(p))
          const remembered = readRememberedProfile()
          const rememberedOk = remembered !== '' && clarityUsable.some((p) => p.id === remembered)
          const stillOk = usable.some((p) => p.id === this.currentProfileId)
          if (!stillOk) {
            const fallback =
              (rememberedOk ? clarityUsable.find((p) => p.id === remembered) : undefined) ??
              clarityUsable.find((p) => p.id === ORIGINAL_PROFILE_ID) ??
              clarityUsable[0]
            this.currentProfileId = fallback?.id ?? ORIGINAL_PROFILE_ID
          } else if (this.currentProfileId === ORIGINAL_PROFILE_ID && rememberedOk && remembered !== ORIGINAL_PROFILE_ID) {
            // 仍是原画(首次加载)时采用本机记忆的清晰度档位;用户已显式选过的档位不覆盖。
            this.currentProfileId = remembered
          }
        } catch (e) {
          this.error = e instanceof Error ? e.message : '读取画质档位失败'
        } finally {
          if (seq === loadSeq) {
            this.loading = false
            pendingLoad = null
          }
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

    /** 把服务端刚创建的档位(如用户烧录滤镜的 filter-*)写入本地列表,保证当前档位状态与菜单高亮一致。 */
    upsertProfile(profile: PublicQualityProfile): void {
      const idx = this.profiles.findIndex((p) => p.id === profile.id)
      if (idx >= 0) this.profiles.splice(idx, 1, profile)
      else this.profiles.push(profile)
    },

    /** 切档:只允许切到服务端声明可用的档位;不存在/不可用返回 false 且不改状态。成功即持久化。 */
    setProfile(id: string): boolean {
      const p = this.profiles.find((it) => it.id === id)
      if (!p || p.available === false) return false
      this.currentProfileId = id
      // 纯滤镜档不写入清晰度记忆,避免下一集/下次启动把滤镜当默认清晰度套上。
      if (!isFilterOnlyProfile(p)) rememberProfile(id)
      return true
    },

    /**
     * 深链/分享链接里带入的档位:校验白名单与可用性后切档并持久化。
     * 不存在、不可用或空值时返回 false 且不改状态(调用方应静默回退原画)。
     */
    applyDeepLinkProfile(id: string): boolean {
      const target = (id || '').trim()
      if (!target) return false
      return this.setProfile(target)
    },

    /** 新视频/关窗时复位:回到本机记忆的可用档位(无记忆/不可用则原画),清空 CSS 预览参数。 */
    resetForNewVideo(): void {
      const remembered = readRememberedProfile()
      const hit =
        remembered !== ''
          ? this.profiles.find(
              (p) => p.id === remembered && p.available !== false && !isFilterOnlyProfile(p),
            )
          : undefined
      this.currentProfileId = hit?.id ?? ORIGINAL_PROFILE_ID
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
