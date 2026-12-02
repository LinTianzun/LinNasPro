// 归档预览 / 解压弹窗用到的纯逻辑(便于单测)。

/** 是否支持预览 / 解压的归档文件名(ZIP / TAR / TAR.GZ / TGZ / GZ)。 */
export function isArchiveName(name: string): boolean {
  return /\.(zip|tar\.gz|tgz|tar|gz)$/i.test(name.trim())
}

/** 从归档文件名推导默认解压子文件夹名:去掉归档扩展名、替换 Windows 非法字符。 */
export function zipFolderName(fileName: string): string {
  let base = fileName.replace(/\.(tar\.gz|tgz|zip|tar|gz)$/i, '').trim()
  base = base
    // eslint-disable-next-line no-control-regex -- 文件名里必须剔除控制字符
    .replace(/[<>:"/\\|?*\u0000-\u001f]/g, '_')
    .replace(/[. ]+$/g, '')
    .trim()
  if (!base || base === '.' || base === '..') return '解压结果'
  return base.slice(0, 100)
}

/** 归档内目录 + 条目名拼接(单斜杠分隔,去掉首尾斜杠)。 */
export function zipJoin(dir: string, name: string): string {
  const d = dir.replace(/^\/+|\/+$/g, '')
  const n = name.replace(/^\/+/, '')
  return d ? `${d}/${n}` : n
}

/** 归档内目录的上级;根目录返回空串。 */
export function zipParent(dir: string): string {
  const d = dir.replace(/^\/+|\/+$/g, '')
  const i = d.lastIndexOf('/')
  return i < 0 ? '' : d.slice(0, i)
}

/** 条目是否已被选择(自身命中,或被选中的上级目录覆盖)。 */
export function isZipSelected(name: string, selected: Iterable<string>): boolean {
  const clean = name.replace(/\/+$/g, '')
  for (const raw of selected) {
    const sel = raw.replace(/\/+$/g, '')
    if (!sel) continue
    if (clean === sel || clean.startsWith(sel + '/')) return true
  }
  return false
}

/** 切换单个条目的选中状态;选中目录时移除其下已单独勾选的子项。 */
export function toggleZipSelection(selected: Set<string>, name: string): Set<string> {
  const next = new Set(selected)
  if (next.has(name)) {
    next.delete(name)
    return next
  }
  const base = name.replace(/\/+$/g, '')
  for (const sel of [...next]) {
    if (sel.startsWith(base + '/')) next.delete(sel)
  }
  next.add(name)
  return next
}
