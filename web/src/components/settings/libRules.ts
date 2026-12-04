// 存储库「排除 / 媒体隐藏」规则的纯逻辑(便于单测)。
//
// 两类规则都是「相对存储库根目录」的路径,区别是语义:
// - exclude:完全隐藏,既不显示也不索引(搜索结果里也不会出现);
// - mediaHide:仍索引、仍可在文件浏览与搜索中访问,只是不进媒体库列表。
//
// 服务端会再做一次归一化(setMediaHide 会丢掉被祖先覆盖的后代),这里提前处理,
// 让「输入 → 标签」的交互即时可读,也避免用户重复添加同一条规则。

export type RuleKind = 'exclude' | 'mediaHide'

export interface RuleMeta {
  /** 小节标题 */
  title: string
  /** 一句话说明 */
  desc: string
  /** 空列表时的提示 */
  empty: string
  /** 输入框占位 */
  hint: string
  /** 卡片上的计数单位 */
  unit: string
}

export const RULE_META: Record<RuleKind, RuleMeta> = {
  exclude: {
    title: '完全隐藏',
    desc: '既不显示也不索引:文件浏览、搜索、媒体库、统计里都不会出现。',
    empty: '还没有排除规则,整个存储库都会被索引。',
    hint: '相对路径,如 U盘备份 或 临时/下载',
    unit: '条排除规则',
  },
  mediaHide: {
    title: '仅媒体库隐藏',
    desc: '仍然索引、仍可在文件浏览和搜索里访问,只是不出现在媒体库(视频/图片/音乐)。',
    empty: '没有媒体隐藏规则,所有媒体都会进媒体库。',
    hint: '相对路径,如 照片/私密 或 录音',
    unit: '条媒体隐藏规则',
  },
}

/** 归一化:去空白、反斜杠转正斜杠、折叠重复斜杠、去首尾斜杠。 */
export function normalizeRulePath(raw: string): string {
  return String(raw ?? '')
    .trim()
    .replace(/\\/g, '/')
    .replace(/\/{2,}/g, '/')
    .replace(/^\/+|\/+$/g, '')
}

/** 是否是绝对路径(盘符或 UNC)。 */
function isAbsoluteLike(p: string): boolean {
  return /^[a-zA-Z]:/.test(p) || p.startsWith('//')
}

/**
 * 校验一条待添加的规则。
 * @returns error 为空字符串表示通过;value 是规整后的值。
 */
export function validateRule(
  raw: string,
  kind: RuleKind,
  existing: readonly string[],
): { error: string; value: string } {
  const rawTrim = String(raw ?? '').trim()
  const value = normalizeRulePath(rawTrim)
  if (!value) return { error: '', value } // 空输入由调用方忽略,不算错误
  if (isAbsoluteLike(rawTrim)) {
    return { error: '请填相对存储库根目录的路径,不要包含盘符', value }
  }
  const segs = value.split('/')
  if (segs.some((s) => s === '..')) {
    return { error: '路径不能包含 ..(不能跳出存储库)', value }
  }
  if (value.length > 512) return { error: '路径过长(上限 512 字符)', value }
  const low = value.toLowerCase()
  const hit = existing.find((e) => normalizeRulePath(e).toLowerCase() === low)
  if (hit) return { error: kind === 'exclude' ? '这条已在排除列表里' : '这条已在媒体隐藏列表里', value }
  return { error: '', value }
}

/** 添加一条规则(自动去重、去掉被祖先覆盖的后代项)。 */
export function addRule(
  list: readonly string[],
  raw: string,
  kind: RuleKind,
): { list: string[]; error: string; added: string } {
  const { error, value } = validateRule(raw, kind, list)
  if (error) return { list: [...list], error, added: '' }
  if (!value) return { list: [...list], error: '', added: '' }
  return { list: canonicalRules([...list, value]), error: '', added: value }
}

/** 删除一条规则(大小写不敏感)。 */
export function removeRule(list: readonly string[], target: string): string[] {
  const low = normalizeRulePath(target).toLowerCase()
  return list.filter((e) => normalizeRulePath(e).toLowerCase() !== low)
}

/**
 * 规整规则列表:丢弃空值 / 越界值,大小写不敏感去重,并让祖先目录覆盖后代。
 * 与服务端 setMediaHide 的行为保持一致,保证保存后 UI 与服务端显示相同。
 */
export function canonicalRules(list: readonly string[]): string[] {
  const out: string[] = []
  for (const raw of list) {
    const value = normalizeRulePath(raw)
    if (!value || value === '..' || value.startsWith('../') || value.includes('/../')) continue
    if (isAbsoluteLike(value)) continue
    const low = value.toLowerCase()
    if (out.some((e) => e.toLowerCase() === low)) continue
    // 已有祖先覆盖它 → 丢弃。
    if (out.some((e) => low.startsWith(`${e.toLowerCase()}/`))) continue
    // 它覆盖了已有后代 → 删掉后代。
    for (let i = out.length - 1; i >= 0; i -= 1) {
      if (out[i].toLowerCase().startsWith(`${low}/`)) out.splice(i, 1)
    }
    out.push(value)
  }
  return out
}

/** 两份规则是否等价(用于判断卡片是否有未保存改动;忽略顺序与大小写)。 */
export function sameRules(a: readonly string[], b: readonly string[]): boolean {
  const x = canonicalRules(a)
    .map((e) => e.toLowerCase())
    .sort()
  const y = canonicalRules(b)
    .map((e) => e.toLowerCase())
    .sort()
  if (x.length !== y.length) return false
  return x.every((e, i) => e === y[i])
}
