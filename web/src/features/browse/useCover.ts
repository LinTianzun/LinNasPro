// 聚合卡片封面:`thumbUrl` 生成 + IntersectionObserver 视口内懒加载 + onerror 回退图标。
// 关键事实(方案 §4.4):服务端 media.go 对目录返回 404、对非 image/video 返回 415、
// 没有 ffmpeg 返回 503,所以文档/目录绝不能拼 URL,且所有 <img> 都要有 onerror 回退。
// 分享/回收站的 vpath / origPath 可能已失效,由调用方传 enabled=false 强制走状态色 + 图标。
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
import { thumbUrl } from '@/api/modules/files'
import { fileKind } from '@/lib/format'

/** 允许尝试拼贴封面的范围:收藏 / 合集。分享 / 回收站只做状态色 + 图标回退。 */
export const COVERABLE_SCOPES = ['favorites', 'collections'] as const
export type CoverScope = (typeof COVERABLE_SCOPES)[number]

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

export interface UseCoverOptions {
  /** 卡片主虚拟路径(收藏/合集的 vpath;回收站可能为空,空串自动回退)。 */
  vpath: MaybeRefOrGetter<string>
  /** 目录拼贴的子项 vpath,最多取前 4 个(批 1 文件夹拼贴接入;批 0 只定义接口)。 */
  children?: MaybeRefOrGetter<readonly string[]>
  /** 是否允许生成 URL。分享/回收站传 false,零请求、纯图标回退。 */
  enabled?: MaybeRefOrGetter<boolean>
  /** 缩略图宽度,默认 320(与 files.ts:thumbUrl 默认一致)。 */
  width?: number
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
  /** 拼贴候选(最多 4 个未失败URL),供批 1 文件夹拼贴使用。 */
  collage: ComputedRef<string[]>
  /** <img @error> 回调:把失败 URL 记入集合。 */
  onError: (url: string) => void
}

/**
 * 封面状态机。默认 visible=true 以兼容 SSR / jsdom / 无 IntersectionObserver 环境;
 * 浏览器里挂载后先置 false,进入视口才置 true,并立即断开观察(只加载一次)。
 */
export function useCover(options: UseCoverOptions): UseCoverReturn {
  const width = options.width ?? 320
  const root = ref<HTMLElement | null>(null)
  const visible = ref(true)
  const failed = ref<Set<string>>(new Set())
  let observer: IntersectionObserver | undefined

  onMounted(() => {
    if (!root.value || typeof IntersectionObserver === 'undefined') return
    visible.value = false
    observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue
          visible.value = true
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

  const allowed = computed(() => toValue(options.enabled ?? true))
  const urls = computed(() => {
    if (!allowed.value) return []
    const main = toValue(options.vpath)
    const children = toValue(options.children ?? [])
    return [main, ...children].filter(Boolean).map((p) => coverUrlOf(p, width))
  })
  const url = computed(() => urls.value.find((u) => !failed.value.has(u)) ?? '')
  const collage = computed(() => urls.value.filter((u) => !failed.value.has(u)).slice(0, 4))

  function onError(u: string): void {
    if (failed.value.has(u)) return
    const next = new Set(failed.value)
    next.add(u)
    failed.value = next
  }

  return { root, visible, failed, url, collage, onError }
}
