// 二级聚合范围(我的收藏 / 合集 / 分享 / 回收站)共用的数据形状与动作描述。
// 这四类范围后端接口不同,但前端统一折算成 AggRow 后走同一套卡片/详情渲染。

export type AggScope = 'favorites' | 'collections' | 'shares' | 'trash'

export interface AggRow {
  /** 稳定 key(不同范围含义不同:vpath / 合集 id / 分享 id / 回收站条目 id) */
  key: string
  name: string
  isDir: boolean
  size?: number
  /** 时间(收藏/回收站用秒级时间戳) */
  time?: number
  /** 服务端详情页已有的类型字段;列表接口暂无,批 0 先预留可选位。 */
  kind?: string
  /** 失效标记:收藏来自 Q3 列表字段;合集表示条目全部由服务端 enrich 后统计出的失效数。 */
  missing?: boolean
  /** 合集行内含失效条目的数量(列表角标 "N 项失效";>0 时展示,不影响整卡灰阶)。 */
  missingCount?: number
  /** 所在存储库 id(用于「定位到所在库」) */
  lib?: string
  libName?: string
  /** 库内相对路径(以 / 开头,用于「定位到所在库」) */
  path?: string
  /** 次要说明文案(合集项数 / 分享访问量 / 回收站来源目录等) */
  sub?: string
  /** 合集封面图片的虚拟路径(仅 collections 范围;只存引用,不是条目) */
  cover?: string
  /** 原始虚拟路径(收藏 / 回收站;定位后用来高亮命中的条目) */
  vpath?: string
  /** 分享链接(仅 shares 范围,「复制链接」用) */
  url?: string
  /** 「统计」弹窗里的键值行(合集 / 分享范围) */
  stats?: { label: string; value: string }[]
  /** 「复制清单」的内容行(合集范围:条目虚拟路径) */
  lines?: string[]
  /** 合集条目(含目录标记名/失效位;卡片封面拼贴与详情预览用) */
  collEntries?: { vpath: string; isDir: boolean; name?: string; missing?: boolean }[]
  /** 条目数(收藏夹 / 合集卡片等聚合行用) */
  count?: number
  /** 收藏夹行标记(key 为 `favfolder:<id>`):详情面板按「收藏夹」展示,不套用收藏条目的动作。 */
  favFolder?: boolean
  /** 合集行标记:详情面板按「合集」展示(类型 / 包含项数 / 更新时间与预览拼贴)。 */
  collection?: boolean
  /** 卡片右上角的小徽标(分享:公开 / 口令 / 一次性 / 已失效) */
  chips?: string[]
  /** 卡片内联的键值行(分享:链接 / 有效期 / 下载 / 访问) */
  fields?: { label: string; value: string }[]
  /** 分享专属元信息(仅 shares 范围):详情面板按分享专属版式展示链接/统计/有效期。 */
  share?: AggShareMeta
}

/** 分享链接的专属元信息(由 shares 列表行折算而来,供详情面板与卡片使用)。 */
export interface AggShareMeta {
  id: string
  url: string
  isDir: boolean
  vpath: string
  /** 自定义分享码(为空表示用 id)。 */
  code?: string
  hasPassword: boolean
  allowDownload: boolean
  oneTime: boolean
  maxDownloads: number
  downloads: number
  /** -1 = 不限次数 */
  remaining: number
  /** 0 = 永久有效(Unix 秒) */
  expiresAt: number
  expired: boolean
  disabled: boolean
  visits: number
  lastVisitAt: number
  createdAt: number
  /** 分享页自定义品牌与封面(均为可选)。 */
  brandTitle?: string
  brandTagline?: string
  coverVPath?: string
}

/** 聚合行可执行的动作。视图层只负责渲染与转发,执行逻辑留在视图。 */
export interface AggAction {
  key: string
  label: string
  icon?: string
  /** 破坏性操作(红色) */
  danger?: boolean
  /** 菜单分组标题(「操作」/「危险」);详情面板不展示分组。 */
  group?: string
}

/** 取父目录;根目录仍返回 "/"。 */
export function parentPath(p: string): string {
  const clean = `/${p.replace(/\\/g, '/')}`.replace(/\/{2,}/g, '/').replace(/\/$/, '')
  const i = clean.lastIndexOf('/')
  return i <= 0 ? '/' : clean.slice(0, i)
}

/** 行「所在目录」:目录行取自身,文件行取父目录。 */
export function dirOfRow(row: AggRow): string {
  const p = row.path || '/'
  return row.isDir ? p : parentPath(p)
}

/** 把 /libN/a/b 这样的原始路径规范成库内路径 /a/b(便于和浏览视图的 path 对齐)。 */
export function pathInLib(origPath: string, libId: string): string {
  const p = `/${origPath.replace(/\\/g, '/')}`.replace(/\/{2,}/g, '/')
  const prefix = `/${libId}`
  if (p === prefix || p === `${prefix}/`) return '/'
  if (p.startsWith(`${prefix}/`)) return p.slice(prefix.length)
  return p
}

/** 不同聚合范围里一行能做什么:菜单与详情面板共用这一份描述,避免两处漂移。 */
export function aggActionList(scope: AggScope, row: AggRow): AggAction[] {
  switch (scope) {
    case 'favorites':
      // 收藏夹行不是收藏条目:没有 vpath,不能「取消收藏」,由详情面板的主按钮「打开收藏夹」下钻。
      if (row.favFolder) return []
      return [
        // 收藏本身已带 lib/path,可直接定位;后端异常缺 lib 时不显示该动作。
        ...(row.lib ? [{ key: 'locate', label: '定位到所在库', icon: 'folder' }] : []),
        { key: 'unfav', label: '取消收藏', icon: 'star', danger: true },
      ]
    case 'trash':
      return [
        { key: 'restore', label: '恢复', icon: 'refresh' },
        // 原目录可能已被删掉,定位只做尽力而为,失败时提示。
        ...(row.lib ? [{ key: 'locate', label: '定位到原目录', icon: 'folder' }] : []),
        { key: 'purge', label: '彻底删除', icon: 'trash', danger: true },
      ]
    case 'collections':
      // 合集补齐全套闭环:打开 / 合集管理 / 重命名 与 统计·复制·撤销 同源,
      // 不再出现「改个名字还得绕去详情弹窗」的断点。
      return [
        { key: 'open', label: '打开合集', icon: 'folder', group: '操作' },
        { key: 'manage', label: '合集管理', icon: 'settings', group: '操作' },
        { key: 'rename', label: '重命名', icon: 'edit', group: '操作' },
        { key: 'cover', label: '更换封面', icon: 'image', group: '操作' },
        { key: 'stats', label: '统计', icon: 'chart', group: '操作' },
        { key: 'copy', label: '复制清单', icon: 'copy', group: '操作' },
        { key: 'revoke', label: '撤销合集', icon: 'trash', danger: true, group: '危险' },
      ]
    case 'shares':
      // 分享闭环:打开分享页 / 复制链接 / 二维码 / 改分享码 / 访问统计 / 撤销分享。
      // 链接是最常用的复制对象,没有 url 时(后端未返回)退化为复制名称。
      return [
        ...(row.url ? [{ key: 'open', label: '打开分享页', icon: 'globe', group: '操作' }] : []),
        { key: 'copy', label: row.url ? '复制链接' : '复制名称', icon: 'copy', group: '操作' },
        { key: 'qr', label: '二维码', icon: 'grid', group: '操作' },
        { key: 'edit', label: '编辑分享', icon: 'edit', group: '操作' },
        { key: 'editlink', label: '改分享码', icon: 'key', group: '操作' },
        { key: 'brand', label: '品牌与封面', icon: 'image', group: '操作' },
        { key: 'stats', label: '访问统计', icon: 'chart', group: '操作' },
        { key: 'revoke', label: '撤销分享', icon: 'x', danger: true, group: '危险' },
      ]
  }
}
