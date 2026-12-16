import * as st from '@/api/modules/storage'
import { toast } from '@/stores/toast'

export function useStorageLibMgmt(deps: { load: () => Promise<void> }) {
const libMenuId = ref('')
function libMenuItems() {
  return [
    { key: 'browse', label: '浏览文件', icon: 'folder' },
    { key: 'settings', label: '存储库设置', icon: 'settings' },
    { key: 'remove', label: '移除存储库', icon: 'trash', danger: true }
  ]
}
function onLibMenu(
  l: { id: string; name: string; path: string; readOnly: boolean; enabled: boolean },
  key: string
) {
  if (key === 'browse') router.push(`/browse?lib=${l.id}`)
  else if (key === 'settings') openRename(l)
  else if (key === 'remove') void removeLibrary(l)
}

// 添加存储库:选服务器目录 → 自定义库名
const addPickOpen = ref(false)
const addNameOpen = ref(false)
const addPath = ref('')
const addName = ref('')
const addBusy = ref(false)

function openAddLib() {
  addPickOpen.value = true
}
function onAddPathPicked(p: string) {
  addPath.value = p
  addPickOpen.value = false
  addName.value = p.split(/[\\/]/).filter(Boolean).pop() ?? ''
  addNameOpen.value = true
}
async function confirmAddLib() {
  const path = addPath.value.trim()
  if (!path || addBusy.value) return
  addBusy.value = true
  try {
    await apiAddLib(
      addName.value.trim() || path.split(/[\\/]/).filter(Boolean).pop() || '新目录',
      path
    )
    addNameOpen.value = false
    addPath.value = ''
    addName.value = ''
    toast('存储库已添加', 'ok')
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  } finally {
    addBusy.value = false
  }
}

// 存储库设置:库名 / 目录 / 只读
const renameOpen = ref(false)
const renameTarget = ref<{
  id: string
  name: string
  path: string
  readOnly: boolean
  enabled: boolean
} | null>(null)
const renameName = ref('')
const renamePath = ref('')
const renameReadOnly = ref(false)
const settingsPickOpen = ref(false)
const renameBusy = ref(false)

function openRename(l: {
  id: string
  name: string
  path: string
  readOnly: boolean
  enabled: boolean
}) {
  renameTarget.value = {
    id: l.id,
    name: l.name,
    path: l.path,
    readOnly: l.readOnly,
    enabled: l.enabled
  }
  renameName.value = l.name
  renamePath.value = l.path
  renameReadOnly.value = l.readOnly
  renameOpen.value = true
}
function onSettingsPathPicked(p: string) {
  renamePath.value = p
  settingsPickOpen.value = false
}
async function confirmRename() {
  const t = renameTarget.value
  const name = renameName.value.trim()
  if (!t || !name || renameBusy.value) return
  renameBusy.value = true
  try {
    await apiUpdateLib(t.id, {
      name,
      path: renamePath.value.trim() || t.path,
      readOnly: renameReadOnly.value,
      enabled: t.enabled
    })
    renameOpen.value = false
    toast('存储库设置已更新', 'ok')
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

async function removeLibrary(l: { id: string; name: string }) {
  if (!(await askConfirm(`移除存储库「${l.name}」?\n仅从列表取消注册,不会删除磁盘上的任何文件。`)))
    return
  try {
    await apiRemoveLib(l.id)
    toast('存储库已移除', 'ok')
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

/** 概览统计:总容量 / 已用 / 可用 / 文件数。 */

  return {
    libMenuId, libMenuItems, onLibMenu,
    addPickOpen, addNameOpen, addPath, addName, addBusy,
    openAddLib, onAddPathPicked, confirmAddLib,
    renameOpen, renameTarget, renameName, renamePath, renameReadOnly, settingsPickOpen, renameBusy,
    openRename, onSettingsPathPicked, confirmRename,
    removeLibrary,
  }
}
