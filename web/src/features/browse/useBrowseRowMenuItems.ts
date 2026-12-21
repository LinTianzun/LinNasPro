// 行内「更多」菜单项生成:按参考图分组为 传输 / 组织 / 管理 / 危险。
// 纯函数(无 Vue 依赖),便于单测各只读/目录/压缩包分支的分组顺序。
import type { MenuItem } from '@/components/ui/LnMenu.vue'
import type { LsEntry } from '@/api/modules/files'

export interface RowMenuCtx {
  vp: string
  hidden: boolean
  isArchive: boolean
  readonly: boolean
  faved: boolean
}

export function buildRowMenuItems(e: LsEntry, ctx: RowMenuCtx): MenuItem[] {
  const items: MenuItem[] = []
  const add = (group: string, it: Omit<MenuItem, 'group'>) => items.push({ ...it, group })
  // 分组与顺序对齐参考图:传输 / 组织 / 管理 / 危险。
  if (!e.isDir) {
    add('传输', { key: 'download', label: '下载', icon: 'download' })
    if (ctx.isArchive) add('传输', { key: 'unzip', label: '预览 / 解压', icon: 'archive' })
  }
  add('传输', { key: 'zip', label: e.isDir ? '打包下载' : 'Zip 下载', icon: 'archive' })
  add('传输', { key: 'share', label: '分享', icon: 'link' })
  if (!e.isDir) add('传输', { key: 'spaceshare', label: '分享到对话空间', icon: 'chat' })

  add('组织', { key: 'collect', label: '加入合集', icon: 'film' })
  add('组织', { key: 'fav', label: ctx.faved ? '取消收藏' : '加入收藏', icon: ctx.faved ? 'star-fill' : 'star' })
  if (!ctx.readonly) {
    add('组织', { key: 'mediahide', label: ctx.hidden ? '在媒体库展示' : '不在媒体库展示', icon: ctx.hidden ? 'eye' : 'eye-off' })
  }

  if (!ctx.readonly) {
    add('管理', { key: 'rename', label: '重命名', icon: 'edit' })
    add('管理', { key: 'move', label: '移动到…', icon: 'move' })
    add('管理', { key: 'copy', label: '复制到…', icon: 'copy' })
    add('管理', { key: 'vault', label: '移入保险箱', icon: 'lock' })
  }
  add('管理', { key: 'info', label: '详情', icon: 'info' })

  if (!ctx.readonly) {
    add('危险', { key: 'delete', label: '删除', icon: 'trash', danger: true })
  }
  return items
}