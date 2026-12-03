/**
 * 路径跳转(Ctrl+L)的输入解析。
 *
 * 用户可能输入:
 * - `/lib1/家庭影音/2024`(带库的全路径)
 * - `lib1/家庭影音`(省略前导斜杠)
 * - `/家庭影音`(当前库内的相对维度:补上当前库)
 * - `lib1`(直接到库根)
 *
 * 解析只做纯字符串处理,不校验目录是否存在(交给打开时的请求去报错)。
 * 含 `..` 的输入直接判为非法,避免拼出越界路径。
 */
export interface JumpTarget {
  /** 规范化后的库 id,如 `lib1` */
  libId: string
  /** 库内路径,以 `/` 开头,库根为 `/` */
  path: string
}

const LIB_SEG = /^lib(\d+)$/i

/** 解析跳转输入;无法确定库(既没写库,也没有当前库)时返回 null。 */
export function parseJumpPath(input: string, currentLib?: string): JumpTarget | null {
  const raw = (input || '').trim().replace(/\\/g, '/')
  if (!raw) return null
  const segs = raw.split('/').filter((s) => s && s !== '.')
  if (!segs.length) return null
  if (segs.includes('..')) return null

  let libId: string | undefined
  let rest = segs
  const m = LIB_SEG.exec(segs[0])
  if (m) {
    libId = `lib${m[1]}`
    rest = segs.slice(1)
  } else if (currentLib) {
    libId = currentLib
  }
  if (!libId) return null

  return { libId, path: rest.length ? '/' + rest.join('/') : '/' }
}

/** 库 id + 库内路径 → 完整虚拟路径(`/lib1/...`),库根为 `/lib1`。 */
export function jumpVPath(t: JumpTarget): string {
  return t.path === '/' ? `/${t.libId}` : `/${t.libId}${t.path}`
}
