// 「系统设置」左侧分组导航的数据与搜索(纯逻辑,便于单测)。
//
// 设计取向:12 个分组对应「用户想找的东西」而不是代码里的页签;
// tab 决定面板切到哪一页,anchor 决定页内滚到哪个小节(id="set-<anchor>")。
// 关键字里刻意放了口语词(开机、密码、天气式提问),搜索才像搜索。

export interface SettingsNavItem {
  key: string
  label: string
  desc: string
  tab: string
  /** 面板内小节锚点:元素 id 为 `set-<anchor>`;省略表示滚到面板顶部 */
  anchor?: string
  keywords: string[]
  adminOnly?: boolean
}

export interface SettingsNavGroup {
  title: string
  items: SettingsNavItem[]
}

export const SETTINGS_NAV: SettingsNavGroup[] = [
  {
    title: '通用',
    items: [
      {
        key: 'general',
        label: '基础信息',
        desc: '服务器名称与品牌文案',
        tab: '常规',
        anchor: 'general',
        keywords: ['服务器名称', '名称', '品牌', 'serverName', '通用', '标题栏'],
      },
      {
        key: 'appearance',
        label: '外观与可访问性',
        desc: '主题、深色模式与界面密度',
        tab: '外观',
        anchor: 'appearance',
        keywords: ['主题', '深色', '浅色', '跟随系统', '字号', '密度', '外观', '可访问性', '界面'],
      },
    ],
  },
  {
    title: '存储',
    items: [
      {
        key: 'index',
        label: '存储库与索引',
        desc: '索引对账间隔与扫描状态',
        tab: '常规',
        anchor: 'index',
        keywords: ['索引', '对账', '扫描', '刷新', '间隔', 'index', '存储库'],
      },
      {
        key: 'trash',
        label: '回收站与清理',
        desc: '回收站保留天数',
        tab: '常规',
        anchor: 'trash',
        keywords: ['回收站', '保留', '天数', '清理'],
      },
      {
        key: 'transcode',
        label: '缩略图与转码',
        desc: '转码缓存上限',
        tab: '常规',
        anchor: 'transcode',
        keywords: ['缩略图', '转码', '缓存', 'ffmpeg', 'transcode'],
      },
    ],
  },
  {
    title: '访问',
    items: [
      {
        key: 'security',
        label: '账号与安全',
        desc: '访问口令与闲置锁定',
        tab: '常规',
        anchor: 'security',
        keywords: ['口令', '密码', '闲置', '锁定', 'token', '安全', '登录'],
      },
      {
        key: 'devices',
        label: '设备与分享',
        desc: '已登记设备与清理',
        tab: '维护',
        anchor: 'maintenance',
        keywords: ['设备', '分享', '链接', '清理', '配对', '登录'],
      },
      {
        key: 'wol',
        label: '网络与唤醒',
        desc: 'Wake-on-LAN 主机记录',
        tab: '网络唤醒',
        anchor: 'wol',
        keywords: ['网络', '唤醒', 'wol', 'mac', '网卡', '开机', '远程'],
      },
    ],
  },
  {
    title: '系统',
    items: [
      {
        key: 'space',
        label: '对话空间',
        desc: '配额、保留期与清空对话',
        tab: '对话空间',
        anchor: 'space',
        keywords: ['对话', '消息', '聊天', '未读', '附件', '配额', '保留'],
      },
      {
        key: 'notify',
        label: '通知',
        desc: '空间告警与危急阈值',
        tab: '常规',
        anchor: 'notify',
        keywords: ['通知', '告警', '阈值', '百分比', '空间', '提醒'],
      },
      {
        key: 'backup',
        label: '备份与维护',
        desc: '异地备份与维护动作',
        tab: '异地备份',
        anchor: 'backup',
        keywords: ['备份', '归档', '维护', '校验', '恢复', 'backup'],
      },
      {
        key: 'system',
        label: '系统信息',
        desc: '版本、数据目录与运行平台',
        tab: '系统信息',
        anchor: 'system',
        keywords: ['版本', '系统信息', '数据目录', '端口', '平台', 'ffmpeg', '关于'],
      },
      {
        key: 'users',
        label: '用户与权限',
        desc: '账号、角色与禁用',
        tab: '用户',
        keywords: ['用户', '权限', '角色', '账号', 'admin', 'viewer', '多用户'],
        adminOnly: true,
      },
    ],
  },
]

/** 非管理员看不到「用户与权限」;其余分组原样保留。 */
export function visibleSettingsNav(isAdmin: boolean): SettingsNavGroup[] {
  if (isAdmin) return SETTINGS_NAV
  return SETTINGS_NAV.map((g) => ({ title: g.title, items: g.items.filter((it) => !it.adminOnly) })).filter(
    (g) => g.items.length > 0,
  )
}

/** 扁平的可搜索条目列表(搜索时不分组展示)。空 query 返回全部可见项。 */
export function searchSettingsNav(query: string, isAdmin: boolean): SettingsNavItem[] {
  const all = visibleSettingsNav(isAdmin).flatMap((g) => g.items)
  const q = query.trim().toLowerCase()
  if (!q) return all
  return all.filter((it) =>
    [it.label, it.desc, it.tab, ...it.keywords].some((field) => field.toLowerCase().includes(q)),
  )
}

/** 按 key 找条目(用于从地址栏 / 快捷入口直达某个分组)。 */
export function findSettingsNavItem(key: string, isAdmin: boolean): SettingsNavItem | null {
  return visibleSettingsNav(isAdmin).flatMap((g) => g.items).find((it) => it.key === key) ?? null
}
