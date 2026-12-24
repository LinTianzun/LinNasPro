// 「系统设置」左侧分组导航的数据与搜索(纯逻辑,便于单测)。
//
// 设计取向:13 个分组 = 13 个独立视图,key 就是视图 id,导航与正文严格一一对应。
// 这样点「回收站」只会看到回收站,不会出现「点了 A 却落在一条长页面中间」的错位。
// 关键字里刻意放了口语词(开机、密码、转码),搜索才像搜索。

export interface SettingsNavItem {
  /** 唯一标识,同时作为面板视图 id */
  key: string
  label: string
  desc: string
  /** 导航项与面板标题共用的小图标(见 lib/icons.ts) */
  icon: string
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
        icon: 'server',
        keywords: ['服务器名称', '名称', '品牌', 'serverName', '通用', '标题栏'],
      },
      {
        key: 'appearance',
        label: '外观与可访问性',
        desc: '主题、深色模式与界面密度',
        icon: 'sun',
        keywords: ['主题', '深色', '浅色', '跟随系统', '字号', '密度', '外观', '可访问性', '界面', '大小'],
      },
    ],
  },
  {
    title: '存储',
    items: [
      {
        key: 'index',
        label: '存储库与索引',
        desc: '索引对账、排除规则与扫描状态',
        icon: 'folder',
        keywords: ['索引', '对账', '扫描', '刷新', '间隔', 'index', '存储库', '巡检', '重复文件', '排除', '隐藏', '媒体库', '规则', 'exclude', 'mediaHide'],
      },
      {
        key: 'trash',
        label: '回收站与清理',
        desc: '回收站保留天数',
        icon: 'trash',
        keywords: ['回收站', '保留', '天数', '清理', '删除'],
      },
      {
        key: 'transcode',
        label: '缩略图与转码',
        desc: '转码缓存上限',
        icon: 'film',
        keywords: ['缩略图', '转码', '缓存', 'ffmpeg', 'transcode'],
      },
      {
        key: 'quality',
        label: '画质增强',
        desc: '清晰度档位、滤镜白名单与超分开关',
        icon: 'video',
        keywords: ['画质', '清晰度', '档位', '滤镜', '锐化', '超分', 'quality', 'profile', '码率'],
        adminOnly: true,
      },
      {
        key: 'tools',
        label: '外置工具',
        desc: '播放器「更多」面板里的外部播放器与抓屏后处理',
        icon: 'link',
        keywords: [
          '外置工具',
          '工具',
          '播放器',
          '外部播放器',
          '深链',
          'deeplink',
          '抓屏',
          '后处理',
          '小黄鸭',
          'mpv',
          'potplayer',
          'mpc',
          '预设',
          'preset',
          'tools',
        ],
        adminOnly: true,
      },
    ],
  },
  {
    title: '访问',
    items: [
      {
        key: 'transfer',
        label: '传输与限速',
        desc: '上传下载并发与带宽限制',
        icon: 'upload',
        keywords: ['上传', '下载', '限速', '带宽', '并发', '速度', '传输', '限流', '占用', '卡顿'],
      },
      {
        key: 'security',
        label: '账号与安全',
        desc: '访问口令与闲置锁定',
        icon: 'shield',
        keywords: ['口令', '密码', '闲置', '锁定', 'token', '安全', '登录'],
      },
      {
        key: 'devices',
        label: '设备与分享',
        desc: '已登记设备与清理',
        icon: 'smartphone',
        keywords: ['设备', '分享', '链接', '清理', '配对', '登录'],
      },
      {
        key: 'wol',
        label: '网络与唤醒',
        desc: 'Wake-on-LAN 主机记录',
        icon: 'wifi',
        keywords: ['网络', '唤醒', 'wol', 'mac', '网卡', '开机', '远程'],
      },
      {
        key: 'tls',
        label: 'HTTPS/TLS',
        desc: 'HTTPS 证书状态与指纹',
        icon: 'lock',
        keywords: ['https', 'tls', 'ssl', '证书', '指纹', '加密', '远程'],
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
        icon: 'chat',
        keywords: ['对话', '消息', '聊天', '未读', '附件', '配额', '保留'],
      },
      {
        key: 'notify',
        label: '通知',
        desc: '空间告警与危急阈值',
        icon: 'bell',
        keywords: ['通知', '告警', '阈值', '百分比', '空间', '提醒'],
      },
      {
        key: 'backup',
        label: '备份与维护',
        desc: '异地备份与恢复演练',
        icon: 'archive',
        keywords: ['备份', '归档', '维护', '校验', '恢复', 'backup', '演练'],
      },
      {
        key: 'system',
        label: '系统信息',
        desc: '检查更新、版本、数据目录与运行平台',
        icon: 'info',
        keywords: ['版本', '更新', '升级', '检查更新', 'github', 'release', '系统信息', '数据目录', '端口', '平台', 'ffmpeg', '关于', '诊断'],
      },
      {
        key: 'feedback',
        label: '反馈与建议',
        desc: '提交反馈到 GitHub Issues，管理员可配置通道',
        icon: 'chat',
        keywords: ['反馈', '建议', '意见', 'bug', '缺陷', '问题', 'issue', 'github', '反馈通道', '提交'],
      },
      {
        key: 'users',
        label: '用户与权限',
        desc: '账号、角色与禁用',
        icon: 'users',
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
    [it.label, it.desc, ...it.keywords].some((field) => field.toLowerCase().includes(q)),
  )
}

/** 按 key 找条目(用于从地址栏 / 快捷入口直达某个分组)。 */
export function findSettingsNavItem(key: string, isAdmin: boolean): SettingsNavItem | null {
  return visibleSettingsNav(isAdmin).flatMap((g) => g.items).find((it) => it.key === key) ?? null
}

/** 条目所属分组标题(面板顶部面包屑用)。 */
export function settingsNavGroupOf(key: string, isAdmin: boolean): string {
  return visibleSettingsNav(isAdmin).find((g) => g.items.some((it) => it.key === key))?.title ?? ''
}
