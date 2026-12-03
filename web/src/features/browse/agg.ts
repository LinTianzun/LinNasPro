// 二级聚合范围(我的收藏 / 合集 / 分享 / 回收站)共用的数据形状。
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
  /** 所在存储库 id(用于「定位到所在库」) */
  lib?: string
  libName?: string
  /** 库内相对路径(用于「定位到所在库」) */
  path?: string
  /** 次要说明文案(合集项数 / 分享访问量 / 回收站来源目录等) */
  sub?: string
}
