// 保险箱系列的挑选 / 封面 / 排序纯逻辑(与 VaultView 解耦,便于单测)。
// 约定:保险箱内路径不带前导斜杠(如 "家庭/春节.jpg"),系列接口返回的也同口径。

/** 带前导斜杠的服务端系列路径 → 保险箱内相对路径(去一层前导斜杠,保留内部结构)。 */
export function seriesRelPath(p: string): string {
  return p.replace(/^\/+/, '')
}

/** 保险箱内相对路径 → 服务端系列路径。 */
export function seriesAbsPath(rel: string): string {
  const r = rel.replace(/^\/+/, '')
  return r ? `/${r}` : ''
}

/** 候选条目:属于当前范围的图片/视频,用于「自动封面 = 第一张媒体」。 */
export interface CoverCandidate {
  path: string
  name: string
}

const IMAGE_EXT = /\.(jpe?g|png|gif|webp|bmp|avif|heic|heif)$/i
const VIDEO_EXT = /\.(mp4|m4v|mov|mkv|webm|avi|wmv|flv|ts|m2ts|3gp)$/i

export function isCoverMedia(name: string): boolean {
  return IMAGE_EXT.test(name) || VIDEO_EXT.test(name)
}

/**
 * 系列封面候选:按系列内的排列顺序取前 N 个图片/视频。
 * `known` 是「当前页已加载到的条目」(path → 文件名);路径不在 known 里(例如超深目录没扫描到)
 * 时按文件名后缀再判一次,避免整屏都是文件夹图标。
 */
export function coverCandidates(paths: string[], known: ReadonlyMap<string, string>, limit = 40): CoverCandidate[] {
  const out: CoverCandidate[] = []
  for (const p of paths) {
    if (out.length >= limit) break
    const name = known.get(p) ?? p.slice(p.lastIndexOf('/') + 1)
    if (isCoverMedia(name)) out.push({ path: p, name })
  }
  return out
}

/** 候选清单:目录里只留下「能当封面的文件」与文件夹,并按「文件夹在前、再按名称」排序。 */
export function pickerRows<T extends { name: string; isDir: boolean }>(entries: T[], accept?: (name: string) => boolean): T[] {
  return entries
    .filter((e) => e.isDir || !accept || accept(e.name))
    .sort((a, b) => (a.isDir === b.isDir ? a.name.localeCompare(b.name, 'zh') : a.isDir ? -1 : 1))
}

/** 封面候选的去重:同一个系列里可能既直接加入文件、又加入了包含它的文件夹。 */
export function uniquePaths(paths: string[]): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  for (const p of paths) {
    if (seen.has(p)) continue
    seen.add(p)
    out.push(p)
  }
  return out
}

/**
 * 系列封面显示策略:
 * 1) cover 以 http(s) 开头 → 直接用外链;
 * 2) cover 以 @ 开头 → 保险箱内文件,交给缩略图 URL;
 * 3) cover 为空但有 color → 纯色;
 * 4) 都没有 → 自动:第一张媒体缩略图,再不行纯色 + 首字。
 */
export type SeriesCoverKind = 'url' | 'vault' | 'color' | 'auto' | 'initial'

export interface SeriesCoverPlan {
  kind: SeriesCoverKind
  /** url/vault 时的图片地址;auto 时为缩略图地址(可能为空) */
  src: string
  /** color/initial 时的底色名 */
  color: string
  /** initial 时显示的文字(系列名首字) */
  initial: string
}

export interface SeriesCoverInput {
  name: string
  cover?: string
  color?: string
  /** 自动封面候选的缩略图地址(auto 模式下用) */
  autoThumb?: string
  /** 保险箱内路径 → 缩略图地址 */
  thumbOf: (rel: string) => string
}

export function planSeriesCover(input: SeriesCoverInput): SeriesCoverPlan {
  const cover = (input.cover ?? '').trim()
  if (/^https?:\/\//i.test(cover)) {
    return { kind: 'url', src: cover, color: '', initial: '' }
  }
  if (cover.startsWith('@')) {
    const rel = seriesRelPath(cover.slice(1))
    if (rel) return { kind: 'vault', src: input.thumbOf(rel), color: '', initial: '' }
  }
  const color = (input.color ?? '').trim()
  if (color) return { kind: 'color', src: '', color, initial: '' }
  if (input.autoThumb) return { kind: 'auto', src: input.autoThumb, color: '', initial: '' }
  const ch = Array.from(input.name.trim())[0] ?? '系'
  return { kind: 'initial', src: '', color: '', initial: ch.toUpperCase() }
}

/** 纯色封面色板名(与 tokens.css 的主题色同名,客户端映射成实际颜色)。 */
export const SERIES_COLORS = [
  'primary',
  'mint',
  'amber',
  'rose',
  'violet',
  'sky',
  'slate',
] as const

/**
 * 拖拽重排:把 order 里 from 位置的条目挪到 to 位置,返回新数组(不修改入参)。
 * 越界返回原数组副本。
 */
export function moveItem<T>(list: T[], from: number, to: number): T[] {
  const out = list.slice()
  if (from < 0 || from >= out.length || to < 0 || to >= out.length || from === to) return out
  const [it] = out.splice(from, 1)
  out.splice(to, 0, it)
  return out
}

/** 系列内搜索:名字 / 所在目录都要能命中;空查询返回全部。 */
export interface SearchableEntry {
  name: string
  path: string
}

export function filterSeriesEntries<T extends SearchableEntry>(list: T[], query: string): T[] {
  const q = query.trim().toLocaleLowerCase()
  if (!q) return list
  return list.filter((e) => {
    const dir = e.path.slice(0, Math.max(0, e.path.lastIndexOf('/')))
    return e.name.toLocaleLowerCase().includes(q) || dir.toLocaleLowerCase().includes(q)
  })
}

/** 保险箱内的路径族:「/a/b/」记录文件夹,展开后条目是「/a/b/x」——前缀判断要同时认结尾带/不带/。 */
export function seriesPathCovers(record: string, path: string): boolean {
  if (record === path) return true
  const dir = record.endsWith('/') ? record : record + '/'
  return path.startsWith(dir)
}
