// 聚合卡片封面:`thumbUrl` 生成 + IntersectionObserver 视口内懒加载 + onerror 回退图标。
// 关键事实(方案 §4.4):服务端 media.go 对目录返回 404、对非 image/video 返回 415、
// 没有 ffmpeg 返回 503,所以文档/目录绝不能拼 URL,且所有 <img> 都要有 onerror 回退。
// 分享/回收站的 vpath / origPath 可能已失效,由调用方传 enabled=false 强制走状态色 + 图标。
//
// R10 文件夹拼贴(Q4 硬约束):真实文件夹进入视口后才发一次 ls(vpath, {limit:12})
// 挑 4 个子项(合集列表已不用缩略图;合集 collEntries 仍可直接传入,零额外 ls);所有请求经同一个
// visible / failed 生命周期,模块级 URL 缓存(含 sessionStorage 持久化)保证
// 「一次性加载、不重复发」,卡片重建/来回切 scope 后仍能恢复拼贴。
import {
  computed,
  onBeforeUnmount,
  onMounted,
  ref,
  toValue,
  type ComputedRef,
  type MaybeRefOrGetter,
  type Ref,
} from 'vue'
import { ls, thumbUrl, type LsEntry } from '@/api/modules/files'
import { fileKind } from '@/lib/format'
import { COLLAGE_BUDGET, COLLAGE_CONCURRENCY, createBudget, createLimiter } from './coverLimiter'

/** 允许尝试拼贴封面的范围:收藏 / 合集。分享 / 回收站只做状态色 + 图标回退。 */
/** 允许封面拼贴的 scope;合集列表只用图标(用户要求合集列表不放缩略图)。 */
export const COVERABLE_SCOPES = ['favorites'] as const
export type CoverScope = (typeof COVERABLE_SCOPES)[number]

/** 文件夹拼贴时 ls 子项上限:挑 4 张足够,取 12 项留足筛选余量。 */
export const FOLDER_COLLAGE_LIMIT = 12

/**
 * 模块级拼贴缓存:同一文件夹只 ls 一次,且卡片销毁/离开 scope 再回来时
 * 能直接恢复 URL(只记「已加载」的 Set 会在组件重建后留下空拼贴)。
 * key 含宽度,避免不同 thumb 宽度的调用方互相顶替。
 */
const FOLDER_COLLAGE_CACHE_KEY = 'linnaspro:collage-cache:v1'

/** 从 sessionStorage 恢复缓存;隐私模式 / SSR / jsdom 下退化为纯内存。 */
function readFolderCollageCache(): Map<string, string[]> {
  try {
    if (typeof sessionStorage === 'undefined') return new Map<string, string[]>()
    const raw = sessionStorage.getItem(FOLDER_COLLAGE_CACHE_KEY)
    if (!raw) return new Map<string, string[]>()
    const parsed: unknown = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return new Map<string, string[]>()
    const cache = new Map<string, string[]>()
    for (const [key, value] of Object.entries(parsed)) {
      if (Array.isArray(value)) cache.set(key, value.filter((v): v is string => typeof v === 'string'))
    }
    return cache
  } catch {
    return new Map<string, string[]>()
  }
}

/** 落盘缓存;失败(隐私模式 / 配额满)时仍保留内存缓存,不影响渲染。 */
function saveFolderCollageCache(): void {
  try {
    if (typeof sessionStorage === 'undefined') return
    const obj: Record<string, string[]> = {}
    for (const [key, value] of folderCollageCache) obj[key] = value
    sessionStorage.setItem(FOLDER_COLLAGE_CACHE_KEY, JSON.stringify(obj))
  } catch {
    // 静默降级为仅内存缓存。
  }
}

const folderCollageCache = readFolderCollageCache()

// 模块级请求治理:并发上限 + 单次进入页面的拼贴预算,缓存命中不算预算。
// 一屏几十张目录卡同时进视口时,没这道闸会瞬间发出同样多的 ls。
const collageLimiter = createLimiter(COLLAGE_CONCURRENCY)
const collageBudget = createBudget(COLLAGE_BUDGET)

/** 切换范围时重置首屏预算:新范围的第一屏同样可以拼贴 12 张。 */
export function resetCollageBudget(): void {
  collageBudget.reset()
}

/** 缓存键:文件夹 vpath + 缩略图宽度。 */
function folderCacheKey(vpath: string, width: number): string {
  return `${vpath}|${width}`
}

/** 纯函数:按文件名判断能否取缩略图(只有图片/视频可以;文档/压缩包/音频一律回退)。 */
export function isThumbableName(name: string): boolean {
  const kind = fileKind(name)
  return kind === 'image' || kind === 'video'
}

/** 纯函数:从虚拟路径末段取文件名再判断。空路径/目录路径都不可拼贴。 */
export function isThumbablePath(vpath: string): boolean {
  const name = vpath.split('/').filter(Boolean).pop() ?? ''
  return !!name && isThumbableName(name)
}

/** 纯函数:生成缩略图 URL;不可拼贴时返回空串(视图据此渲染图标而不是空框)。 */
export function coverUrlOf(vpath: string, width = 320): string {
  return vpath && isThumbablePath(vpath) ? thumbUrl(vpath, width) : ''
}

/** ls 子项的最小形状(便于单测构造,不强依赖 LsEntry 全字段)。 */
export interface CollageChildLike {
  name: string
  isDir: boolean
}

/**
 * 纯函数:从目录 ls 结果里挑最多 4 个可缩略图子项并生成 URL。
 * 过滤目录/非图视频、按文件名去重(同名子项只取一次),顺序保持稳定。
 */
export function pickCollageChildren(
  entries: readonly CollageChildLike[],
  parent: string,
  width = 320,
): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  const base = parent.replace(/\/+$/, '')
  for (const e of entries) {
    if (e.isDir || !e.name || seen.has(e.name) || !isThumbableName(e.name)) continue
    seen.add(e.name)
    const url = coverUrlOf(`${base}/${e.name}`, width)
    if (!url) continue
    out.push(url)
    if (out.length >= 4) break
  }
  return out
}

/** 纯函数:过滤掉生成失败(404/415/503)与空串的 URL,最多保留 4 张。 */
export function filterFailedUrls(urls: readonly string[], failed: ReadonlySet<string>): string[] {
  return urls.filter((u) => !!u && !failed.has(u)).slice(0, 4)
}

export interface UseCoverOptions {
  /** 卡片主虚拟路径(收藏/合集的 vpath;回收站可能为空,空串自动回退)。 */
  vpath: MaybeRefOrGetter<string>
  /** 是否目录行。目录行走子项拼贴,不直接取自身缩略图(服务端目录返回 404)。 */
  isDir?: MaybeRefOrGetter<boolean>
  /** 已知子项 vpath(合集 collEntries 现成可用,免去一次 ls)。 */
  children?: MaybeRefOrGetter<readonly string[]>
  /** 是否允许生成 URL。分享/回收站传 false,零请求、纯图标回退。 */
  enabled?: MaybeRefOrGetter<boolean>
  /** 缩略图宽度,默认 320(与 files.ts:thumbUrl 默认一致)。 */
  width?: number
  /** 目录 ls 子项上限,默认 FOLDER_COLLAGE_LIMIT(12)。 */
  folderLimit?: number
}

export interface UseCoverReturn {
  /** 绑到卡片thumb容器,用于 IntersectionObserver 观察。 */
  root: Ref<HTMLElement | null>
  /** 是否进入过视口。false 时不渲染 <img>,从源头避免 N 个并发请求。 */
  visible: Ref<boolean>
  /** 加载失败(404/415/503)的 URL 集合;命中后永久回退图标。 */
  failed: Ref<Set<string>>
  /** 主封面 URL(第一个未失败的URL);不可拼贴或已失败时为空串。 */
  url: ComputedRef<string>
  /** 拼贴候选(最多 4 个未失败URL),供文件夹/合集 2×2 拼贴使用。 */
  collage: ComputedRef<string[]>
  /** 是否应渲染 2×2 拼贴(目录行且至少有一张可用子图)。 */
  isCollage: ComputedRef<boolean>
  /** <img @error> 回调:把失败 URL 记入集合。 */
  onError: (url: string) => void
}

/**
 * 封面状态机。默认 visible=true 以兼容 SSR / jsdom / 无 IntersectionObserver 环境;
 * 浏览器里挂载后先置 false,进入视口才置 true,并立即断开观察(只加载一次)。
 */
export function useCover(options: UseCoverOptions): UseCoverReturn {
  const width = options.width ?? 320
  const folderLimit = options.folderLimit ?? FOLDER_COLLAGE_LIMIT
  const root = ref<HTMLElement | null>(null)
  const visible = ref(true)
  const failed = ref<Set<string>>(new Set())
  const folderChildren = ref<string[]>([])
  let observer: IntersectionObserver | undefined

  const allowed = computed(() => toValue(options.enabled ?? true))
  const isDir = computed(() => toValue(options.isDir ?? false))

  /** 视口内才发的一次性 ls;合集已有 children 时直接跳过,零额外请求。 */
  async function maybeLoadFolder(): Promise<void> {
    if (!allowed.value || !isDir.value) return
    if (toValue(options.children ?? []).length > 0) return
    const vp = toValue(options.vpath)
    if (!vp) return
    const key = folderCacheKey(vp, width)
    const cached = folderCollageCache.get(key)
    if (cached) {
      // 已 ls 过:恢复 URL,不重复发请求(离开 scope 再回来走这里)。
      folderChildren.value = cached
      return
    }
    // 首屏预算:超过 12 张的卡直接回退图标,不再发 ls。
    if (!collageBudget.trySpend()) return
    // 先占位,防止同屏多张卡/快速往返并发时重复 ls。
    folderCollageCache.set(key, [])
    saveFolderCollageCache()
    try {
      // 并发闸门:同一时刻最多 4 个 ls 在飞,其余排队。
      const res: LsEntry[] = (await collageLimiter.run(() => ls(vp, { limit: folderLimit }))).entries ?? []
      const urls = pickCollageChildren(res, vp, width)
      folderChildren.value = urls
      folderCollageCache.set(key, urls)
      saveFolderCollageCache()
    } catch {
      // 列目录失败(路径失效/权限)→ 空拼贴,由卡片回退文件夹图标。
      folderChildren.value = []
    }
  }

  onMounted(() => {
    if (!root.value || typeof IntersectionObserver === 'undefined') {
      // 无 IO 环境(SSR / jsdom):保持旧的「立即可见」行为。
      void maybeLoadFolder()
      return
    }
    visible.value = false
    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue
          visible.value = true
          void maybeLoadFolder()
          observer?.disconnect()
          observer = undefined
          break
        }
      },
      { rootMargin: '80px' },
    )
    observer.observe(root.value)
  })

  onBeforeUnmount(() => {
    observer?.disconnect()
    observer = undefined
  })

  const urls = computed(() => {
    if (!allowed.value) return []
    const vp = toValue(options.vpath)
    if (isDir.value) {
      // 目录行有两类来源,切勿混为一谈再统一转换:
      //   1) 合集 collEntries 传进来的是原始 vpath → 需要 coverUrlOf 拼 URL;
      //   2) ls 发现的 folderChildren 已是 pickCollageChildren 拼好的完整
      //      /api/thumb?... URL → 再过 coverUrlOf 会把 "thumb?w=..&vpath=.."
      //      当成文件名,扩展名解析成 "jpg&w=320" 而被全部过滤掉。
      const known = toValue(options.children ?? [])
      if (known.length) return known.map((p) => coverUrlOf(p, width)).filter((u): u is string => !!u)
      return folderChildren.value.filter((u): u is string => !!u)
    }
    const children = toValue(options.children ?? [])
    return [vp, ...children]
      .map((p) => coverUrlOf(p, width))
      .filter((u): u is string => !!u)
  })
  const collage = computed(() => filterFailedUrls(urls.value, failed.value))
  const url = computed(() => collage.value[0] ?? '')
  const isCollage = computed(() => isDir.value && collage.value.length > 0)

  function onError(u: string): void {
    if (failed.value.has(u)) return
    const next = new Set(failed.value)
    next.add(u)
    failed.value = next
  }

  return { root, visible, failed, url, collage, isCollage, onError }
}
